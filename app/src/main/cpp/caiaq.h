// TurnTablet - userspace driver for Native Instruments "caiaq" audio
// hardware (Audio 8 DJ, Audio 4 DJ, Audio 2 DJ, Traktor Audio 2, ...).
//
// These interfaces are not USB Audio Class compliant, so Android's audio
// stack does not see them at all. The protocol is however fully described
// by the Linux kernel's snd-usb-caiaq driver (GPL-2, Daniel Mack and
// Karsten Wiese), and Android hands out a usbdevfs file descriptor for
// any device we have permission for. That is enough to run the whole
// thing from userspace: claim the interface, select alternate setting 1,
// negotiate the sample rate over the EP1 command channel and then stream
// isochronous URBs with the same ioctls libusb uses internally.
//
// Protocol constants and packing follow sound/usb/caiaq/*.c. This file is
// therefore GPL-2.

#pragma once

#include <linux/usbdevice_fs.h>

#include <atomic>
#include <condition_variable>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "audio_io.h"

namespace tt {

// Reported by the device in response to EP1_CMD_GET_DEVICE_INFO.
// Packed, little-endian, 14 bytes.
struct CaiaqSpec {
    uint16_t fwVersion;
    uint8_t hwSubtype;
    uint8_t numErp;
    uint8_t numAnalogIn;
    uint8_t numDigitalIn;
    uint8_t numDigitalOut;
    uint8_t numAnalogAudioOut;
    uint8_t numAnalogAudioIn;
    uint8_t numDigitalAudioOut;
    uint8_t numDigitalAudioIn;
    uint8_t numMidiOut;
    uint8_t numMidiIn;
    uint8_t dataAlignment;
} __attribute__((packed));

// Fixed-capacity byte ring. Single-threaded: only the USB thread
// touches these, so plain counters are correct and much cheaper than
// atomics (which cost an acquire/release per byte at 44.1 kHz).
struct ByteRing {
    std::vector<uint8_t> buf;
    size_t head = 0, tail = 0;
    // Capacity is always a power of two so indexing is `& mask_` rather than
    // `% capacity()` (a library divide call per byte on armeabi-v7a). head and
    // tail are free-running, so their wrap-around stays correct.
    size_t mask_ = 0;

    void init(size_t capacity) {
        size_t cap = 1;
        while (cap < capacity) cap <<= 1;
        buf.assign(cap, 0);
        mask_ = cap - 1;
        head = tail = 0;
    }
    size_t capacity() const { return buf.size(); }
    size_t size() const { return head - tail; }
    size_t space() const { return capacity() - size(); }
    void push(uint8_t v) {
        if (space() == 0) return;
        buf[head & mask_] = v;
        head++;
    }
    uint8_t pop() {
        if (size() == 0) return 0;
        const uint8_t v = buf[tail & mask_];
        tail++;
        return v;
    }
    void clear() { head = tail = 0; }
};

// Diagnostic bypass. When set, encodeOutput synthesises its tone straight
// into the USB packet and sources nothing from the engine, pump() or the
// output rings. It is the bisection for the crackle: if the fault survives
// this, everything upstream of the packet encoder is exonerated.
extern std::atomic<bool> g_rawTone;

class CaiaqDevice : public AudioDevice {
public:
    // `fd` is the descriptor from Android's UsbDeviceConnection. We do not
    // take ownership: Java closes it when the connection is closed.
    // `productId` selects device-specific setup (the Audio 8 DJ needs its
    // control block poking before the inputs go live).
    CaiaqDevice(int fd, unsigned sampleRate, int productId = 0);
    ~CaiaqDevice() override;

    // Forces a data alignment mode instead of trusting the device's
    // report. Call before open(). -1 restores automatic.
    void setAlignmentOverride(int mode) { alignmentOverride_ = mode; }

    // Forces the output byte phase instead of the kernel's value for
    // this alignment. A stereo frame is six bytes, so 0-5 covers every
    // phase; the wrong one splits each sample across two, which sounds
    // like a buzz riding on the track. -1 restores automatic.
    void setOutputOffsetOverride(int bytes) { outOffsetOverride_ = bytes; }

    // Number of output URBs kept in flight ahead of the device.
    //
    // Output is otherwise submitted one URB per input completion, which
    // leaves zero depth: an isochronous OUT endpoint moves one packet per
    // microframe, so if a submission is even slightly late the microframes
    // in between carry nothing and the device drops or repeats. None of
    // our counters can see that - every ioctl succeeded - but a loopback
    // capture shows it plainly. Queueing several URBs ahead lets the USB
    // core schedule their packets back to back with no gaps.
    //
    // 0 restores the old just-in-time behaviour for comparison.
    void setOutputQueueDepth(int urbs) { outQueueDepth_ = urbs; }

    // Output ring cushion, in frames. This is the "buffer size" knob: the
    // slack the engine has to render a block late without the output ring
    // running dry. Bigger is safer and adds latency, exactly as on a PC
    // driver. Call before open().
    void setBufferFrames(unsigned frames) {
        if (frames < 64) frames = 64;
        if (frames > kMaxBufferFrames) frames = kMaxBufferFrames;
        primeFrames_ = frames;
    }

    // Frames handed to the engine per callback - the "period size". Larger
    // blocks cut per-block overhead and make the engine less likely to miss
    // its deadline, at the cost of coarser scratch response.
    void setBlockFrames(unsigned frames) {
        if (frames < 16) frames = 16;
        if (frames > kMaxBlockFrames) frames = kMaxBlockFrames;
        blockFrames_ = frames;
    }

    // Frames of audio carried by one output URB, from the device's own
    // negotiated packet size. Mode 2 spends a quarter of every packet on
    // check bytes; mode 0 spends none.
    int framesPerOutUrb() const {
        if (nStreams_ <= 0 || bpp_ <= 0) return 0;
        const int dataBytes = (spec_.dataAlignment == 2) ? (bpp_ * 3) / 4 : bpp_;
        return kFramesPerUrb * (dataBytes / (nStreams_ * 6));
    }

    // Human-readable dump of what the device negotiated and how the
    // stream is behaving. Surfaced in the setup screen because these are
    // exactly the numbers needed to diagnose a bad stream.
    std::string diagnostics() const;

    // Probes the device and negotiates streaming parameters. Call before
    // start(); on failure lastError() explains why.
    bool open();

    bool start(AudioCallback* cb) override;
    void stop() override;
    bool running() const override { return running_.load(); }

    unsigned sampleRate() const override { return sampleRate_; }
    unsigned inputChannels() const override { return nStreams_ * 2; }
    unsigned outputChannels() const override { return nStreams_ * 2; }

    const char* name() const override { return name_.c_str(); }
    const char* lastError() const override {
        return threadErrorSet_.load(std::memory_order_acquire) ? threadError_ : error_.c_str();
    }

    const CaiaqSpec& spec() const { return spec_; }

    // Count of malformed packets seen. Non-zero means the USB link is
    // struggling, which is worth surfacing in the UI.
    unsigned errorCount() const { return errorCount_.load(); }

    // True once the device has actually delivered audio.
    bool streamingConfirmed() const { return gotAudio_.load(); }

private:
    // EP1 command channel.
    bool sendCommand(uint8_t cmd, const uint8_t* payload, int len);
    // Reads EP1 replies until one with `wantCmd` arrives or we time out.
    bool awaitReply(uint8_t wantCmd, uint8_t* out, int outLen, int* actualLen, int timeoutMs);

    bool setAudioParams(unsigned rate, int depth, int bpp);
    bool configureAudio8Dj();

    void streamThread();
    void decodeInput(const uint8_t* buf, int len);
    void encodeOutput(uint8_t* buf, int len);
    // Correctly framed silence, taking nothing from the output ring.
    // Used to prime the endpoint queue: priming from the ring would
    // drain the cushion before the input pipeline has started
    // producing, and since production and consumption run at exactly
    // the same rate thereafter, a cushion lost at startup never
    // comes back.
    void encodeSilence(uint8_t* buf, int len);
    void pump();

    struct UrbSlot {
        std::vector<uint8_t> mem;     // usbdevfs_urb + iso packet descriptors
        std::vector<uint8_t> buffer;  // transfer buffer
        bool isInput = false;
        bool active = false;
        int index = 0;
        usbdevfs_urb* urb() { return reinterpret_cast<usbdevfs_urb*>(mem.data()); }
    };

    void initUrb(UrbSlot& slot, bool isInput, int index);
    bool submit(UrbSlot& slot);

    // From sound/usb/caiaq/audio.c.
    static constexpr int kNUrbs = 32;
    static constexpr int kFramesPerUrb = 8;
    static constexpr int kBytesPerFrame = 512;
    static constexpr int kUrbBufferSize = kFramesPerUrb * kBytesPerFrame;
    static constexpr int kBytesPerSample = 3;
    static constexpr int kChannelsPerStream = 2;
    static constexpr int kClockDriftTolerance = 5;
    static constexpr uint8_t kEpCapture = 0x82;  // iso in
    static constexpr uint8_t kEpPlayback = 0x06; // iso out
    static constexpr uint8_t kEpCmdOut = 0x01;
    static constexpr uint8_t kEpCmdIn = 0x81;
    // Frames handed to the engine at once. Runtime-adjustable via
    // setBlockFrames(); the constant is only the allocation ceiling.
    static constexpr unsigned kMaxBlockFrames = 1024;
    static constexpr unsigned kMaxBufferFrames = 8192;
    // Silence in the output staging ring before streaming starts. This is
    // the cushion the render thread works against: encodeOutput drains it
    // in lockstep with the device while the render thread refills it
    // asynchronously, so it must cover the engine's worst stall plus
    // scheduling jitter. Measured worst-case engine time on a Galaxy Tab
    // A is about 3.7 ms, and thread wake-up on a budget device adds more,
    // so 1024 frames (23 ms) is sized to cover both with margin. This is
    // the dominant contributor to output latency; it can come down once
    // the engine's page-fault stalls are eliminated.
    //
    // NOTE: extra output URBs must use the device's real packet geometry
    // (kFramesPerUrb packets of bpp_ bytes). An earlier attempt invented
    // 192-byte packets where the device uses 320 and turned the output
    // into broadband noise - that was the invented geometry, not the
    // queueing itself. Queueing ahead is in fact required: see
    // outInFlight_ below.
    // Sized to cover the engine's worst block (measured 3.5 ms, ~154
    // frames) on top of whatever the output URB queue holds, since filling
    // that queue draws from here once at startup.
    // Default cushion; setBufferFrames() overrides it before open().
    static constexpr unsigned kDefaultPrimeFrames = 768;

    // Run the engine on a separate thread from the USB I/O.
    //
    // Architecturally this is what you want - slow work must not hold up
    // URB turnaround - but measured on hardware it is currently WORSE
    // than rendering inline (49 glitches/s vs 14), because the output
    // staging ring runs dry faster than the render thread refills it and
    // I have not yet found why. Left in place, switched off, until the
    // ring level can be instrumented properly. Do not enable without
    // re-measuring via the loopback capture.
    static constexpr bool kUseRenderThread = false;

    int fd_ = -1;
    unsigned sampleRate_ = 44100;
    int productId_ = 0;
    int nStreams_ = 0;
    int bpp_ = 0;
    int bytesPerSampleUsb_ = 4;

    // Phase of the byte stream relative to a frame boundary, per
    // snd_usb_caiaq_pcm_prepare(). Alignment 0 and 2 do not start a packet
    // on a sample boundary; without compensating, the stereo pair comes
    // out swapped on input and every output sample is misaligned.
    int inOffset_ = 0;
    int outOffset_ = 0;
    // -1 uses whatever the device reports; otherwise forces a mode.
    int alignmentOverride_ = -1;
    int outOffsetOverride_ = -1;
    // Default 0. Queue depth was measured on hardware (loopback, same
    // gain, same build, idle): depth 0 gave 16.5 discontinuities/s and
    // depth 4 gave 18.8 - no benefit. Kept adjustable, not enabled.
    // Output URBs to keep queued at the endpoint.
    //
    // Submitting exactly one per input completion looks balanced on paper
    // but leaves the queue empty between completion bursts: measured on
    // hardware, the OUT endpoint had nothing queued ~560 times a second.
    // An isochronous endpoint with an empty queue transmits nothing for
    // those frames and the device repeats or holds the last sample, which
    // is precisely the crackle a too-small buffer makes in any DJ host.
    // Topping the queue up to a target instead keeps it non-empty.
    int outQueueDepth_ = 4;
    unsigned primeFrames_ = kDefaultPrimeFrames;
    unsigned blockFrames_ = 32;
    bool outPrimed_ = false;

    // Stream health, all written from the streaming thread.
    std::atomic<unsigned> underruns_{0};   // output frames we could not fill
    std::atomic<unsigned> framesOut_{0};
    std::atomic<int> lastPacketLen_{0};
    std::atomic<unsigned> urbErrors_{0};
    // Device-signalled panic: it is rejecting what we send.
    std::atomic<unsigned> outputPanic_{0};
    // Worst-case time inside the engine callback. This runs on the USB
    // thread, so anything that blocks in there (a page fault on the
    // mmap'd PCM cache, for instance) starves the output directly.
    std::atomic<unsigned> maxProcessUs_{0};
    // Times we had no free output URB and therefore sent nothing for a
    // whole input URB - an audible ~1 ms hole we were swallowing.
    std::atomic<unsigned> noFreeOutUrb_{0};
    std::atomic<unsigned long long> packetLenSum_{0};
    std::atomic<unsigned> packetCount_{0};

    CaiaqSpec spec_{};
    std::string name_ = "NI caiaq";
    std::string error_;  // written only by the caller's thread (open/start)
    // Errors raised on the USB thread: written once, then the flag is set.
    char threadError_[128] = {};
    std::atomic<bool> threadErrorSet_{false};
    bool statLog_ = false;  // periodic caiaqstat dump; set in start()

    AudioCallback* cb_ = nullptr;
    std::thread thread_;
    std::atomic<bool> running_{false};
    std::atomic<bool> gotAudio_{false};
    std::atomic<unsigned> errorCount_{0};
    int firstPackets_ = 8;  // grace period before validating check bytes

    std::vector<UrbSlot> inUrbs_, outUrbs_;

    // Staging between USB packet sizes and the engine's block size. These
    // are per-device members, not globals: a second connection attempt
    // must not be able to reallocate buffers under a running thread.
    //
    // Threading: the USB thread produces inStage_/renderIn_ and consumes
    // outStage_; the render thread consumes renderIn_ and produces
    // outStage_. Each ring therefore has exactly one producer and one
    // consumer, which is what ByteRing/FloatRing are built for. The
    // engine (cb_->process) runs ONLY on the render thread, so a page
    // fault or slow render can no longer hold up URB turnaround - the
    // kPrimeFrames cushion in outStage_ rides over the gap instead.
    // Fixed arrays, not vectors: the rings hold atomics and so are
    // neither copyable nor movable, and nStreams_ is validated <= 16.
    static constexpr int kMaxStreams = 16;
    ByteRing inStage_[kMaxStreams], outStage_[kMaxStreams];
    std::vector<float> inFifo_;
    size_t inFill_ = 0;
    std::vector<float> blockIn_, blockOut_;

    // Output-path instrumentation.
    //
    // The output URB completion used to be discarded without being looked
    // at, so every counter in this class described the INPUT side only.
    // That matters because USBDEVFS_URB_ISO_ASAP means a late output
    // submission does not fail: the kernel silently reschedules it and the
    // USB frames in between carry nothing at all. The device hears a hole;
    // nothing here could see one. These close that blind spot.
    //
    // Continuity is the real measure. Consecutive OUT urbs must advance the
    // frame counter by exactly the number of packets the previous one
    // carried; any excess is time the endpoint transmitted silence.
    std::atomic<unsigned> outGapFrames_{0};
    std::atomic<unsigned> outGapEvents_{0};
    std::atomic<unsigned> outPktErrors_{0};
    std::atomic<unsigned> outShortPkts_{0};
    std::atomic<unsigned> inGapFrames_{0};
    // Engine blocks that took longer to render than they represent. The
    // engine runs inline on the USB thread, so each one of these delays an
    // output submission by exactly that overrun.
    std::atomic<unsigned> lateBlocks_{0};
    std::atomic<unsigned> totalBlocks_{0};
    int lastOutFrame_ = -1;
    int lastOutPackets_ = 0;
    int lastInFrame_ = -1;
    long lastLogSec_ = 0;
    // Byte position of the substituted tone, counted the same way the
    // ring is drained and seeded with outOffset_ - the byte phase the
    // device expects. Deriving it any other way misaligns every
    // 24-bit sample by a byte, which is noise, not a tone.
    unsigned long long rawByteIdx_ = 0;
    unsigned long long rawCachedSampleNo_ = ~0ull;
    uint8_t rawSb_[3] = {0, 0, 0};
    int rawK_ = 0;
    // Observed isochronous packet length spread. The mode-2 encoder
    // assumes every packet is a whole number of 16-byte groups; if it
    // is not, its framing restarts mid-group at each packet boundary.
    int pktMin_ = 0;
    int pktMax_ = 0;
    // How many output URBs are queued at the endpoint. This is the
    // measurement that matters and the only one that cannot lie:
    // start_frame is never written back on this xHCI path, so the
    // frame-continuity counters above read zero whatever happens.
    // If this ever reaches zero while streaming, the OUT endpoint had
    // nothing to send and the device repeated or held - which is
    // exactly what a too-small buffer sounds like.
    int outInFlight_ = 0;
    int outFlightMin_ = 9999;
    int outFlightMax_ = 0;
    unsigned outStarved_ = 0;
    // Completion rates for each direction. If the OUT endpoint is
    // serviced faster than the IN endpoint delivers, full-size output
    // packets drain the queue faster than the engine can fill it and
    // no queueing strategy can keep it non-empty - the packets have to
    // be smaller instead.
    unsigned inDone_ = 0;
    unsigned outDone_ = 0;
    // Output ring level has no natural restoring force: once the
    // engine is running, production and consumption are the same
    // 44100 frames/s, so whatever the level drains to during startup
    // is where it stays - measured, it stayed at 63 of 768 frames and
    // left nothing to absorb engine jitter.
    //
    // Sending correctly framed silence while the level is low fixes
    // that: the endpoint queue stays full (so it never starves) but
    // nothing is consumed, and the ring refills at the full engine
    // rate. Hysteresis keeps it from chattering at the threshold.
    // Output packet cadence is not decided here at all: each output URB
    // mirrors the packet layout of the input URB that triggered it. See the
    // mirroring comment in streamThread(). Earlier attempts to derive the
    // cadence locally - a fixed packets-per-second constant, then a servo,
    // then a smoothed credit accumulator - all only approximated the
    // device's own timing, and every approximation showed up as repeated
    // samples in the output.
    unsigned outHoldEvents_ = 0;

    bool claimed_ = false;
    bool inputStalled_ = false;
};

}  // namespace tt
