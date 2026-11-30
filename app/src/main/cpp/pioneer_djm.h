// TurnTablet - userspace driver for Pioneer DJ DJM mixers used as the audio
// interface (DJM-750MK2, DJM-750, DJM-250MK2, DJM-450, DJM-900NXS2, DJM-A9,
// DJM-V10).
//
// These mixers are not USB Audio Class compliant: every one is a single
// vendor-specific interface with two asynchronous isochronous endpoints
// carrying interleaved S24_3LE, and the capture endpoint doubles as the
// implicit feedback source for playback. Android's USB audio only handles
// class-compliant stereo, so, as with the NI caiaq hardware, we take the
// usbdevfs descriptor and run the stream ourselves.
//
// Every number in the model table comes from the Linux kernel (GPL-2):
//   sound/usb/quirks-table.h  interface, alt setting, endpoints, channels, rates
//   sound/usb/quirks.c        snd_usb_set_format_quirk / pioneer_djm_set_format_quirk
//                             (the sample-rate request and which endpoint it targets)
//   sound/usb/mixer_quirks.c  snd_djm_* (capture/playback routing option codes)
//   sound/usb/implicit.c      is_pioneer_implicit_fb (capture clocks playback)
// This file is therefore GPL-2 derived, like caiaq.h.
//
// What the kernel does NOT say, and the probe report (usb-probe.txt) exists to
// capture on real hardware: wMaxPacketSize and bInterval (read from the
// descriptors at runtime instead of assumed), which USB outputs beyond the ones
// with a playback control reach which mixer channel, and the A9's power-on
// sample rate (the kernel sends it no rate request).
//
// The table, the routing logic, the descriptor parser and the sample packing
// are plain C++ so the host unit test (app/src/test/cpp) can build them; only
// the device class needs usbdevfs and is Android-only.

#pragma once

#include <cstddef>
#include <cstdint>
#include <string>

namespace tt {
namespace djm {

// mixer_quirks.c: SND_DJM_WINDEX_CAP / _CAPLVL / _PB.
constexpr uint16_t kWIndexCapture = 0x8002;
constexpr uint16_t kWIndexCaptureLevel = 0x8003;
constexpr uint16_t kWIndexPlayback = 0x8016;

// mixer_quirks.c: SND_DJM_CAP_* (low byte of a capture wValue; the high byte
// is the 1-based USB capture pair). Note the DJM-850 swaps LINE and CD/LINE;
// it is not in this table.
constexpr uint8_t kCapLine = 0x00;
constexpr uint8_t kCapCdLine = 0x01;
constexpr uint8_t kCapPhono = 0x03;

// mixer_quirks.c: SND_DJM_PB_* (low byte of a playback wValue; the high byte is
// the 1-based USB playback pair).
constexpr uint8_t kPbCh1 = 0x00;
constexpr uint8_t kPbCh2 = 0x01;
constexpr uint8_t kPbAux = 0x04;

// One kernel snd_djm_ctl: a soft switch with its allowed wValues.
struct Control {
    const char* name;
    uint16_t wIndex;
    // The option the kernel selects when it creates the control
    // (snd_djm_controls_create), already resolved from index to wValue.
    uint16_t defaultValue;
    const uint16_t* options;
    uint8_t nOptions;
};

struct Model {
    uint16_t vid;
    uint16_t pid;
    const char* name;
    uint8_t iface;
    uint8_t altsetting;
    uint8_t epOut;  // playback, iso OUT, async
    uint8_t epIn;   // capture, iso IN, async, implicit feedback source
    uint8_t outChannels;
    uint8_t inChannels;
    uint32_t rates[3];
    uint8_t nRates;
    // wIndex of the UAC SET_CUR sampling-frequency request the kernel sends
    // after selecting the alt setting (pioneer_djm_set_format_quirk). 0 means
    // the kernel sends none for this model.
    uint16_t rateRequestEp;
    // 1-based capture pair that carries mixer channel 1. It is 1 on every
    // model except the A9, whose "Master Input" owns pair 1 so its
    // "Input 1..4" controls are pairs 2..5.
    uint8_t firstChannelPair;
    const Control* controls;
    uint8_t nControls;
    // DJM-850: the mixer's LINE input is capture code 0x01 and CD/LINE is
    // 0x00 (snd_djm_get_label_cap_850), the reverse of every other model.
    bool swapLineCodes;
};

const Model* findModel(uint16_t vid, uint16_t pid);
// All models, for tests and the probe report.
const Model* models(size_t* count);

// The model's control with this wIndex whose options all address `pairNumber`
// (the wValue high byte), or null.
const Control* findControl(const Model& m, uint16_t wIndex, uint8_t pairNumber);
bool controlHasOption(const Control& c, uint16_t wValue);

// `wanted` if the model lists it, else 48000, else the model's first rate.
// Models the kernel sends no rate request get 48000 regardless (every one of
// them lists it), since nothing would tell the mixer otherwise.
unsigned chooseRate(const Model& m, unsigned wanted);

// One vendor control request: SET_FEATURE, OUT|VENDOR|DEVICE, no data stage
// (snd_djm_controls_update).
struct Request {
    uint16_t wIndex;
    uint16_t wValue;
    int deck;  // -1 for a kernel default
};

// Requests to send at connect. First every kernel default, in the kernel's
// order (that is the state Linux leaves the mixer in, known to stream), then
// for each deck:
//   capture: the deck's input pair carries its mixer channel's PHONO input
//            (LINE with `lineInputs`), falling back to the other one where
//            the channel lacks it (the V10's CH2/CH5 have no phono option);
//   playback: the deck's output pair is pointed at the same mixer channel's
//            USB input, where the model has a playback switch offering it.
// Pairs are 0-based as in the engine. A deck whose pair has no control, or
// whose capture pair is not a mixer channel (the A9's pair 1), is skipped.
// Returns how many requests were written (never more than maxOut).
int routingRequests(const Model& m, const int* inPairs, const int* outPairs, int nDecks,
                    bool lineInputs, Request* out, int maxOut);

// ---- descriptors --------------------------------------------------------

struct EndpointInfo {
    uint8_t address = 0;
    uint8_t attributes = 0;
    uint8_t interval = 0;
    uint16_t rawMaxPacket = 0;
    // Bytes per service interval: (wMaxPacketSize & 0x7ff) * (1 + mult).
    int maxPacketBytes() const {
        return (rawMaxPacket & 0x7ff) * (1 + ((rawMaxPacket >> 11) & 3));
    }
    bool isIso() const { return (attributes & 0x03) == 0x01; }
    bool isIn() const { return (address & 0x80) != 0; }
};

// Finds the endpoints of interface `iface`, alternate setting `alt`, in a raw
// descriptor blob (device descriptor followed by configuration descriptors,
// as read() on a usbdevfs fd returns it). Returns false if the alt setting is
// absent. *ifaceClass gets bInterfaceClass.
bool findEndpoints(const uint8_t* desc, size_t len, uint8_t iface, uint8_t alt,
                   EndpointInfo* eps, int maxEps, int* nEps, uint8_t* ifaceClass);

// Human-readable decode of the same blob, every descriptor, with a hex line
// for anything class-specific. For the probe report.
std::string describeDescriptors(const uint8_t* desc, size_t len);

// ---- S24_3LE packing ------------------------------------------------------

constexpr int kBytesPerSample = 3;

inline float s24leToFloat(const uint8_t* p) {
    // Assemble into the top 24 bits, then shift back down: the arithmetic
    // shift sign-extends.
    const int32_t v = static_cast<int32_t>((static_cast<uint32_t>(p[0]) << 8) |
                                           (static_cast<uint32_t>(p[1]) << 16) |
                                           (static_cast<uint32_t>(p[2]) << 24));
    return static_cast<float>(v >> 8) / 8388608.0f;
}

inline void floatToS24le(float v, uint8_t* p) {
    if (v > 1.0f) v = 1.0f;
    if (v < -1.0f) v = -1.0f;
    const int32_t q = static_cast<int32_t>(v * 8388607.0f);
    p[0] = static_cast<uint8_t>(q & 0xff);
    p[1] = static_cast<uint8_t>((q >> 8) & 0xff);
    p[2] = static_cast<uint8_t>((q >> 16) & 0xff);
}

// `frames` interleaved frames of `channels` S24_3LE samples -> floats.
inline void unpackFrames(const uint8_t* src, int frames, int channels, float* dst) {
    const int n = frames * channels;
    for (int i = 0; i < n; i++) dst[i] = s24leToFloat(src + i * kBytesPerSample);
}

inline void packFrames(const float* src, int frames, int channels, uint8_t* dst) {
    const int n = frames * channels;
    for (int i = 0; i < n; i++) floatToS24le(src[i], dst + i * kBytesPerSample);
}

// Implicit feedback: a playback packet carries as many frames as the capture
// packet that clocked it. A capture packet that is not a whole number of
// frames contributes only its whole frames.
inline int outBytesForInPacket(int inLen, int inChannels, int outChannels) {
    if (inLen <= 0 || inChannels <= 0 || outChannels <= 0) return 0;
    return (inLen / (kBytesPerSample * inChannels)) * kBytesPerSample * outChannels;
}

}  // namespace djm
}  // namespace tt

#ifdef __ANDROID__

#include <linux/usbdevice_fs.h>

#include <atomic>
#include <thread>
#include <vector>

#include "audio_io.h"

namespace tt {

class PioneerDjmDevice : public AudioDevice {
public:
    // `fd` is the descriptor from Android's UsbDeviceConnection; Java owns it.
    PioneerDjmDevice(int fd, uint16_t vid, uint16_t pid, unsigned sampleRate);
    ~PioneerDjmDevice() override;

    // Engine pairs per deck, applied as mixer routing at open().
    void setRouting(const int* inPairs, const int* outPairs, int nDecks, bool lineInputs);

    // Re-sends the routing requests on the live device (T-050). Control
    // transfers on EP0 from the calling thread; the stream is untouched.
    // Returns false if any request failed.
    bool reroute(const int* inPairs, const int* outPairs, int nDecks, bool lineInputs);

    // Output ring cushion and engine period, as on the caiaq driver.
    void setBufferFrames(unsigned frames);
    void setBlockFrames(unsigned frames);

    // Reads the descriptors, claims the interface, selects the alt setting,
    // sets the rate and routing. On failure lastError() says which step.
    bool open();

    bool start(AudioCallback* cb) override;
    void stop() override;
    bool running() const override { return running_.load(); }

    unsigned sampleRate() const override { return sampleRate_; }
    unsigned inputChannels() const override { return model_ ? model_->inChannels : 0; }
    unsigned outputChannels() const override { return model_ ? model_->outChannels : 0; }

    const char* name() const override { return name_.c_str(); }
    const char* lastError() const override;

    // Stream counters for the setup screen and the probe report.
    std::string diagnostics() const;
    // Everything open() checked and sent, one line each, with results.
    const std::string& openLog() const { return log_; }

private:
    struct UrbSlot {
        std::vector<uint8_t> mem;     // usbdevfs_urb + iso packet descriptors
        std::vector<uint8_t> buffer;  // transfer buffer
        bool isInput = false;
        bool active = false;
        usbdevfs_urb* urb() { return reinterpret_cast<usbdevfs_urb*>(mem.data()); }
    };

    void note(const char* fmt, ...) __attribute__((format(printf, 2, 3)));
    int sendRouting(bool logIt);
    int control(uint8_t requestType, uint8_t request, uint16_t wValue, uint16_t wIndex,
                uint8_t* data, uint16_t len);
    void initUrb(UrbSlot& slot, bool isInput);
    bool submit(UrbSlot& slot);
    void streamThread();
    void decodeInput(const uint8_t* buf, int frames);
    void encodeOutput(uint8_t* buf, int frames);
    void pump();

    // Same URB geometry as the caiaq driver: 32 deep, 8 packets each.
    static constexpr int kNUrbs = 32;
    static constexpr int kPacketsPerUrb = 8;
    static constexpr unsigned kMaxBlockFrames = 1024;
    static constexpr unsigned kMaxBufferFrames = 8192;
    static constexpr unsigned kRingFrames = 16384;  // power of two
    static constexpr int kMaxDecks = 4;

    int fd_ = -1;
    uint16_t vid_ = 0, pid_ = 0;
    unsigned wantedRate_ = 48000;
    unsigned sampleRate_ = 48000;
    const djm::Model* model_ = nullptr;
    std::string name_ = "Pioneer DJM";
    std::string error_;
    std::string log_;

    int inPairs_[kMaxDecks] = {0, 1, 2, 3};
    int outPairs_[kMaxDecks] = {0, 1, 2, 3};
    int nDecks_ = 2;
    bool lineInputs_ = false;

    int inFrameBytes_ = 0;
    int outFrameBytes_ = 0;
    int inMaxPacket_ = 0;
    int outMaxPacket_ = 0;
    int nominalFramesPerPacket_ = 6;
    int speed_ = 0;
    bool claimed_ = false;

    // Same defaults as the caiaq driver (see caiaq.h for the measurements).
    int outQueueDepth_ = 4;
    unsigned primeFrames_ = 768;
    unsigned blockFrames_ = 32;

    AudioCallback* cb_ = nullptr;
    std::thread thread_;
    std::atomic<bool> running_{false};
    // Set by the streaming thread instead of writing error_ (no allocation
    // there); points at a string literal.
    std::atomic<const char*> streamError_{nullptr};
    std::atomic<int> schedResult_{-1};

    std::vector<UrbSlot> inUrbs_, outUrbs_;

    // Capture side: whole frames as floats, consumed by pump().
    std::vector<float> inFifo_;
    size_t inFill_ = 0;
    std::vector<float> blockIn_, blockOut_;
    // Playback side: packed S24_3LE frames. Only the USB thread touches it.
    std::vector<uint8_t> outRing_;
    size_t outHead_ = 0, outTail_ = 0;  // free-running frame counters

    // Stream health, written by the streaming thread.
    std::atomic<unsigned> framesIn_{0};
    std::atomic<unsigned> framesOut_{0};
    std::atomic<unsigned> underruns_{0};
    std::atomic<unsigned> urbErrors_{0};
    std::atomic<unsigned> partialPackets_{0};  // capture packet not whole frames
    std::atomic<unsigned> clampedPackets_{0};  // playback packet over wMaxPacketSize
    std::atomic<unsigned> inputOverflow_{0};
    std::atomic<unsigned> noFreeOutUrb_{0};
    std::atomic<unsigned> outPktErrors_{0};
    std::atomic<unsigned> outShortPkts_{0};
    std::atomic<unsigned> maxProcessUs_{0};
    std::atomic<unsigned> lateBlocks_{0};
    std::atomic<unsigned> totalBlocks_{0};
    std::atomic<unsigned> inDone_{0};
    std::atomic<unsigned> outDone_{0};
    std::atomic<int> pktMinFrames_{0};
    std::atomic<int> pktMaxFrames_{0};
    std::atomic<int> outFlightMin_{9999};
    std::atomic<int> outFlightMax_{0};
    std::atomic<unsigned> outStarved_{0};
    int outInFlight_ = 0;
};

// The native half of the Setup probe report for any USB device: raw and
// decoded descriptors, bus speed, the matching table entry, and - when
// `trialStream` and the device is in the table - a full open() (every
// control request and its result) plus one second of streaming silence with
// its counters. Blocks for about a second in that case; not for the UI thread.
std::string usbProbeReport(int fd, uint16_t vid, uint16_t pid, bool trialStream,
                           const int* inPairs, const int* outPairs, int nDecks,
                           bool lineInputs);

}  // namespace tt

#endif  // __ANDROID__
