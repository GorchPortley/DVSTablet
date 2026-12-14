// TurnTablet - NI caiaq userspace driver.
// Protocol from the Linux snd-usb-caiaq driver, GPL-2. See caiaq.h.

#include "caiaq.h"

#include <android/log.h>
#include <errno.h>
#include <poll.h>
#include <sys/ioctl.h>
#include <pthread.h>
#include <sys/resource.h>
#include <sys/system_properties.h>
#include <time.h>
#include <unistd.h>

#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstring>

#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "TurnTablet", __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "TurnTablet", __VA_ARGS__)

namespace tt {
namespace {

// EP1 command channel opcodes, from caiaq/device.h.
constexpr uint8_t EP1_CMD_GET_DEVICE_INFO = 0x1;
constexpr uint8_t EP1_CMD_READ_IO = 0x4;
constexpr uint8_t EP1_CMD_WRITE_IO = 0x5;
constexpr uint8_t EP1_CMD_AUDIO_PARAMS = 0x9;
constexpr uint8_t EP1_CMD_AUTO_MSG = 0xb;

constexpr int EP1_BUFSIZE = 64;

// Sample-rate and depth codes used by EP1_CMD_AUDIO_PARAMS.
int rateCode(unsigned rate) {
    switch (rate) {
        case 44100: return 0;
        case 48000: return 1;
        case 96000: return 2;
        case 192000: return 3;
        case 88200: return 4;
        default: return -1;
    }
}

// Native Instruments product ids that need the Audio 8 DJ control block.
constexpr int PID_AUDIO8DJ = 0x1978;

// MAKE_CHECKBYTE() from caiaq/audio.c. The low bits carry the stream
// index; the top bit of the pair alternates per group so the device can
// tell it is receiving a coherent, in-order stream.
inline uint8_t makeCheckByte(int stream, int i, int nStreams) {
    return static_cast<uint8_t>((stream << 1) | (~(i / (nStreams * 4)) & 1));
}

}  // namespace

CaiaqDevice::CaiaqDevice(int fd, unsigned sampleRate, int productId)
    : fd_(fd), sampleRate_(sampleRate), productId_(productId) {}

std::string CaiaqDevice::diagnostics() const {
    const unsigned out = framesOut_.load();
    const unsigned under = underruns_.load();
    char buf[768];
    snprintf(buf, sizeof(buf),
             "align %d%s | offsets in %d / out %d%s\n"
             "bpp %d | %d ch | %u Hz | packet avg %.0f B\n"
             "in misaligned %u | device rejecting output %u\n"
             "urb errors %u | no free out urb %u | engine worst %u us\n"
             "out ring %u frames (primed %u) | out queue depth %d\n"
             "out %u frames, %u underran (%.2f%%)\n"
             "OUT GAPS %u frames / %u events | pkt err %u | short %u\n"
             "in gaps %u frames | engine late %u of %u blocks",
             spec_.dataAlignment, alignmentOverride_ >= 0 ? " (forced)" : "", inOffset_, outOffset_,
             outOffsetOverride_ >= 0 ? " (forced)" : "",
             bpp_, nStreams_ * 2, sampleRate_,
             packetCount_.load() ? double(packetLenSum_.load()) / packetCount_.load() : 0.0,
             errorCount_.load(), outputPanic_.load(), urbErrors_.load(), noFreeOutUrb_.load(),
             maxProcessUs_.load(),
             nStreams_ > 0 ? static_cast<unsigned>(outStage_[0].size() / 6) : 0u, primeFrames_,
             outQueueDepth_, out, under,
             out ? 100.0 * under / out : 0.0,
             outGapFrames_.load(), outGapEvents_.load(), outPktErrors_.load(),
             outShortPkts_.load(), inGapFrames_.load(), lateBlocks_.load(),
             totalBlocks_.load());
    return std::string(buf);
}

CaiaqDevice::~CaiaqDevice() {
    stop();
    if (claimed_ && fd_ >= 0) {
        unsigned int iface = 0;
        ioctl(fd_, USBDEVFS_RELEASEINTERFACE, &iface);
        claimed_ = false;
    }
}

bool CaiaqDevice::sendCommand(uint8_t cmd, const uint8_t* payload, int len) {
    uint8_t buf[EP1_BUFSIZE];
    std::memset(buf, 0, sizeof(buf));
    buf[0] = cmd;
    if (payload && len > 0) {
        if (len > EP1_BUFSIZE - 1) len = EP1_BUFSIZE - 1;
        std::memcpy(buf + 1, payload, len);
    } else {
        len = 0;
    }

    usbdevfs_bulktransfer bt{};
    bt.ep = kEpCmdOut;
    bt.len = static_cast<unsigned>(len + 1);
    bt.timeout = 300;
    bt.data = buf;

    const int r = ioctl(fd_, USBDEVFS_BULK, &bt);
    if (r < 0) {
        error_ = std::string("EP1 command write failed: ") + strerror(errno);
        return false;
    }
    return true;
}

bool CaiaqDevice::awaitReply(uint8_t wantCmd, uint8_t* out, int outLen, int* actualLen,
                             int timeoutMs) {
    // The device chatters on EP1 (MIDI, control changes), so read until we
    // see the reply we asked for or run out of patience. The deadline is
    // absolute, so chatter and per-read timeouts cannot stretch it.
    auto nowMs = []() -> int64_t {
        timespec ts{};
        clock_gettime(CLOCK_MONOTONIC, &ts);
        return static_cast<int64_t>(ts.tv_sec) * 1000 + ts.tv_nsec / 1000000;
    };
    const int64_t deadline = nowMs() + std::max(50, timeoutMs);
    for (;;) {
        const int64_t left = deadline - nowMs();
        if (left <= 0) break;
        usbdevfs_bulktransfer bt{};
        bt.ep = kEpCmdIn;
        bt.len = static_cast<unsigned>(outLen);
        bt.timeout = static_cast<unsigned>(std::min<int64_t>(50, std::max<int64_t>(1, left)));
        bt.data = out;

        const int r = ioctl(fd_, USBDEVFS_BULK, &bt);
        if (r < 0) {
            if (errno == ETIMEDOUT) continue;
            error_ = std::string("EP1 reply read failed: ") + strerror(errno);
            return false;
        }
        if (r >= 1 && out[0] == wantCmd) {
            if (actualLen) *actualLen = r;
            return true;
        }
    }
    error_ = "timed out waiting for device reply";
    return false;
}

bool CaiaqDevice::setAudioParams(unsigned rate, int depth, int bpp) {
    const int rc = rateCode(rate);
    if (rc < 0) {
        error_ = "unsupported sample rate";
        return false;
    }

    uint8_t tmp[5];
    tmp[0] = static_cast<uint8_t>(rc);
    tmp[1] = (depth == 16) ? 1 : 2;  // DEPTH_16 / DEPTH_24
    tmp[2] = static_cast<uint8_t>(bpp & 0xff);
    tmp[3] = static_cast<uint8_t>(bpp >> 8);
    tmp[4] = 1;  // packets per microframe

    if (!sendCommand(EP1_CMD_AUDIO_PARAMS, tmp, 5)) return false;

    uint8_t reply[EP1_BUFSIZE];
    int alen = 0;
    if (!awaitReply(EP1_CMD_AUDIO_PARAMS, reply, sizeof(reply), &alen, 1000)) return false;

    if (alen < 2 || reply[1] != 1) {
        error_ = "device rejected the requested audio parameters";
        return false;
    }
    bpp_ = bpp;
    return true;
}

bool CaiaqDevice::configureAudio8Dj() {
    // The Audio 8 DJ keeps its input routing (phono/line) in a control
    // block. Read it, then force the defaults the kernel driver applies so
    // the inputs are actually live.
    uint8_t autoMsg[3] = {1, 0, 0};  // digital, analog, erp
    sendCommand(EP1_CMD_AUTO_MSG, autoMsg, 3);

    if (!sendCommand(EP1_CMD_READ_IO, nullptr, 0)) return false;

    uint8_t reply[EP1_BUFSIZE];
    int alen = 0;
    if (!awaitReply(EP1_CMD_READ_IO, reply, sizeof(reply), &alen, 1000)) {
        // Not fatal - some firmware revisions stay quiet here.
        LOGE("Audio 8 DJ: no control state reply, continuing");
        return true;
    }

    uint8_t state[6];
    std::memset(state, 0, sizeof(state));
    const int copy = std::min<int>(alen - 1, 6);
    if (copy > 0) std::memcpy(state, reply + 1, copy);

    if (state[1] != 2 || state[2] != 3 || state[4] != 2) {
        state[1] = 2;
        state[2] = 3;
        state[4] = 2;
        sendCommand(EP1_CMD_WRITE_IO, state, 6);
    }
    return true;
}

bool CaiaqDevice::open() {
    if (fd_ < 0) {
        error_ = "invalid USB file descriptor";
        return false;
    }

    unsigned int iface = 0;
    if (ioctl(fd_, USBDEVFS_CLAIMINTERFACE, &iface) < 0) {
        error_ = std::string("could not claim interface 0: ") + strerror(errno);
        return false;
    }
    claimed_ = true;

    // Alternate setting 1 is the one carrying the audio endpoints.
    usbdevfs_setinterface si{};
    si.interface = 0;
    si.altsetting = 1;
    if (ioctl(fd_, USBDEVFS_SETINTERFACE, &si) < 0) {
        error_ = std::string("could not select alt setting 1: ") + strerror(errno);
        return false;
    }

    if (!sendCommand(EP1_CMD_GET_DEVICE_INFO, nullptr, 0)) return false;

    uint8_t reply[EP1_BUFSIZE];
    int alen = 0;
    if (!awaitReply(EP1_CMD_GET_DEVICE_INFO, reply, sizeof(reply), &alen, 2000)) return false;

    if (alen < 1 + static_cast<int>(sizeof(CaiaqSpec))) {
        error_ = "short device info reply";
        return false;
    }
    std::memcpy(&spec_, reply + 1, sizeof(CaiaqSpec));

    const int nIn = std::max(spec_.numAnalogAudioIn, spec_.numDigitalAudioIn) / kChannelsPerStream;
    const int nOut =
        std::max(spec_.numAnalogAudioOut, spec_.numDigitalAudioOut) / kChannelsPerStream;
    nStreams_ = std::max(nIn, nOut);

    if (nStreams_ < 1 || nStreams_ > 16) {
        error_ = "device reports an implausible channel count";
        return false;
    }

    if (alignmentOverride_ >= 0) {
        LOGI("caiaq: overriding reported alignment %d with %d", spec_.dataAlignment,
             alignmentOverride_);
        spec_.dataAlignment = static_cast<uint8_t>(alignmentOverride_);
    }

    bytesPerSampleUsb_ = kBytesPerSample + (spec_.dataAlignment >= 2 ? 1 : 0);

    // Byte-stream phase, straight from snd_usb_caiaq_pcm_prepare(). Modes
    // 0 and 2 begin partway through a frame; mode 3 is sample aligned.
    switch (spec_.dataAlignment) {
        case 0:
            inOffset_ = kBytesPerSample + 2;  // 5
            outOffset_ = kBytesPerSample + 1; // 4
            break;
        case 2:
            inOffset_ = kBytesPerSample;      // 3
            outOffset_ = kBytesPerSample + 1; // 4
            break;
        default:
            inOffset_ = 0;
            outOffset_ = 0;
            break;
    }

    if (outOffsetOverride_ >= 0) {
        LOGI("caiaq: forcing output offset %d (kernel value was %d)", outOffsetOverride_,
             outOffset_);
        outOffset_ = outOffsetOverride_;
    }

    int bpp = ((static_cast<int>(sampleRate_) / 8000) + kClockDriftTolerance) *
              bytesPerSampleUsb_ * kChannelsPerStream * nStreams_;
    if (bpp > kBytesPerFrame) bpp = kBytesPerFrame;

    if (productId_ == PID_AUDIO8DJ) {
        if (!configureAudio8Dj()) return false;
    }

    if (!setAudioParams(sampleRate_, 24, bpp)) return false;

    name_ = "NI caiaq (" + std::to_string(nStreams_ * 2) + " in / " +
            std::to_string(nStreams_ * 2) + " out, fw " + std::to_string(spec_.fwVersion) + ")";

    LOGI("caiaq open: %s, alignment %d, bpp %d, %u Hz", name_.c_str(), spec_.dataAlignment, bpp,
         sampleRate_);
    return true;
}

void CaiaqDevice::initUrb(UrbSlot& slot, bool isInput, int index) {
    const size_t hdr = sizeof(usbdevfs_urb) + kFramesPerUrb * sizeof(usbdevfs_iso_packet_desc);
    slot.mem.assign(hdr, 0);
    slot.buffer.assign(kUrbBufferSize, 0);
    slot.isInput = isInput;
    slot.index = index;
    slot.active = false;

    usbdevfs_urb* u = slot.urb();
    u->type = USBDEVFS_URB_TYPE_ISO;
    u->endpoint = isInput ? kEpCapture : kEpPlayback;
    u->flags = USBDEVFS_URB_ISO_ASAP;
    u->buffer = slot.buffer.data();
    u->buffer_length = kUrbBufferSize;
    u->number_of_packets = kFramesPerUrb;
    u->usercontext = &slot;

    for (int f = 0; f < kFramesPerUrb; f++) {
        u->iso_frame_desc[f].length = kBytesPerFrame;
        u->iso_frame_desc[f].actual_length = 0;
        u->iso_frame_desc[f].status = 0;
    }
}

bool CaiaqDevice::submit(UrbSlot& slot) {
    if (ioctl(fd_, USBDEVFS_SUBMITURB, slot.urb()) < 0) {
        if (errno != ENODEV && errno != ESHUTDOWN) {
            LOGE("submit urb failed: %s", strerror(errno));
        }
        return false;
    }
    slot.active = true;
    if (!slot.isInput) {
        outInFlight_++;
        if (outInFlight_ > outFlightMax_) outFlightMax_ = outInFlight_;
    }
    return true;
}

bool CaiaqDevice::start(AudioCallback* cb) {
    if (running_.load()) return true;
    if (nStreams_ == 0) {
        error_ = "device not opened";
        return false;
    }

    cb_ = cb;
    const unsigned channels = static_cast<unsigned>(nStreams_) * 2;

    inFifo_.assign(8192 * channels, 0.0f);
    inFill_ = 0;
    blockIn_.assign(kMaxBlockFrames * channels, 0.0f);
    blockOut_.assign(kMaxBlockFrames * channels, 0.0f);

    for (int s = 0; s < nStreams_; s++) {
        inStage_[s].init(64 * 1024);
        outStage_[s].init(64 * 1024);
    }

    // Prime the output with silence. The device clocks us from its input
    // stream, so the very first packets need something to send before the
    // engine has produced anything, and a small cushion absorbs the
    // burstiness of producing in fixed blocks while consuming per packet.
    for (int s = 0; s < nStreams_; s++) {
        for (unsigned f = 0; f < primeFrames_; f++) {
            for (int c = 0; c < kChannelsPerStream; c++) {
                outStage_[s].push(0);
                outStage_[s].push(0);
                outStage_[s].push(0);
            }
        }
    }

    // Apply the byte-stream phase the device expects. Dropping bytes off
    // the (silent) head of the output shifts everything after it, and
    // pushing dummy bytes onto the head of the input shifts incoming
    // samples onto their real frame boundaries.
    for (int s = 0; s < nStreams_; s++) {
        for (int k = 0; k < outOffset_; k++) outStage_[s].pop();
        for (int k = 0; k < inOffset_; k++) inStage_[s].push(0);
    }
    if (inOffset_ || outOffset_) {
        LOGI("caiaq: alignment %d -> in offset %d, out offset %d", spec_.dataAlignment, inOffset_,
             outOffset_);
    }

    firstPackets_ = 8;
    outPrimed_ = false;
    underruns_.store(0);
    framesOut_.store(0);
    urbErrors_.store(0);
    outputPanic_.store(0);
    maxProcessUs_.store(0);
    noFreeOutUrb_.store(0);
    packetLenSum_.store(0);
    packetCount_.store(0);
    errorCount_.store(0);
    gotAudio_.store(false);
    threadErrorSet_.store(false, std::memory_order_relaxed);
    {
        char prop[PROP_VALUE_MAX] = {};
        statLog_ = __system_property_get("debug.turntablet.caiaqstat", prop) > 0 && prop[0] == '1';
    }
    running_.store(true);
    thread_ = std::thread(&CaiaqDevice::streamThread, this);
    return true;
}

void CaiaqDevice::stop() {
    // Always join: the stream thread clears running_ itself on a USB error
    // (Audio 8 dropped out or lost power) and on exit. Returning early on
    // running_ == false left thread_ joinable, and ~CaiaqDevice's ~thread
    // then called std::terminate (crashes seen 2026-12-13 in nativeStopDevice).
    running_.store(false);
    if (thread_.joinable()) thread_.join();
}

// Splits raw USB packet bytes into one byte stream per stereo stream,
// honouring the device's data alignment, then converts whole samples.
void CaiaqDevice::decodeInput(const uint8_t* buf, int len) {
    const int n = nStreams_;
    auto& rings = inStage_;

    if (spec_.dataAlignment == 3) {
        // Layout: for each stream, for each channel, 3 data bytes then a
        // check byte encoding (stream << 1) | channel.
        int i = 0;
        while (i + n * kChannelsPerStream * 4 <= len) {
            for (int s = 0; s < n; s++) {
                for (int c = 0; c < kChannelsPerStream; c++) {
                    rings[s].push(buf[i]);
                    rings[s].push(buf[i + 1]);
                    rings[s].push(buf[i + 2]);
                    i += 3;
                    const uint8_t expect = static_cast<uint8_t>((s << 1) | c);
                    if (buf[i] != expect && firstPackets_ <= 0) {
                        errorCount_.fetch_add(1, std::memory_order_relaxed);
                    }
                    i++;
                }
            }
        }
    } else if (spec_.dataAlignment == 2) {
        // Groups of (n * 4) bytes, each preceded by n check bytes.
        int i = 0;
        while (i < len) {
            if (i % (n * 4) == 0) {
                for (int s = 0; s < n && i < len; s++, i++) {
                    if (firstPackets_ > 0) continue;
                    // Low bits must match the expected stream/parity: a
                    // mismatch means our read is misaligned. The top bit is
                    // the device complaining about what we are sending it.
                    if ((buf[i] & 0x3f) != makeCheckByte(s, i, n)) {
                        errorCount_.fetch_add(1, std::memory_order_relaxed);
                    }
                    if (buf[i] & 0x80) {
                        outputPanic_.fetch_add(1, std::memory_order_relaxed);
                    }
                }
            }
            for (int s = 0; s < n && i < len; s++, i++) {
                rings[s].push(buf[i]);
            }
        }
    } else {
        // Mode 0: bytes rotate straight through the streams.
        int i = 0;
        while (i < len) {
            for (int s = 0; s < n && i < len; s++, i++) {
                rings[s].push(buf[i]);
            }
        }
    }

    // Drain whole frames (2 channels * 3 bytes) into the float ring the
    // render thread consumes.
    const unsigned channels = static_cast<unsigned>(n) * 2;
    const size_t capFrames = inFifo_.size() / channels;
    // Canary: the input FIFO filling up means pump() has stopped draining
    // it, which silently kills tracking (the timecoders keep re-reading
    // stale frames) and crackles the output. Cheap to check, and it has
    // already caught one regression.
    if (inFill_ >= capFrames && !inputStalled_) {
        inputStalled_ = true;
        LOGE("caiaq: input FIFO full (%zu frames) - render pipeline stalled", inFill_);
    } else if (inFill_ < capFrames / 2) {
        inputStalled_ = false;
    }

    for (;;) {
        bool ready = inFill_ < capFrames;
        for (int s = 0; ready && s < n; s++) {
            if (rings[s].size() < 6) ready = false;
        }
        if (!ready) break;

        float* dst = &inFifo_[inFill_ * channels];
        for (int s = 0; s < n; s++) {
            for (int c = 0; c < kChannelsPerStream; c++) {
                const uint8_t b0 = rings[s].pop();
                const uint8_t b1 = rings[s].pop();
                const uint8_t b2 = rings[s].pop();
                // 24-bit big-endian, left-justified into 32 bits.
                const int32_t v = static_cast<int32_t>((static_cast<uint32_t>(b0) << 24) |
                                                       (static_cast<uint32_t>(b1) << 16) |
                                                       (static_cast<uint32_t>(b2) << 8));
                dst[s * 2 + c] = static_cast<float>(v) / 2147483648.0f;
            }
        }
        inFill_++;
    }

    if (len > 0) gotAudio_.store(true);
}

std::atomic<bool> g_rawTone{false};

void CaiaqDevice::encodeOutput(uint8_t* buf, int len) {
    const int n = nStreams_;
    auto& rings = outStage_;

    unsigned short_ = 0, produced = 0;


    if (spec_.dataAlignment == 3) {
        int i = 0;
        while (i + n * kChannelsPerStream * 4 <= len) {
            for (int s = 0; s < n; s++) {
                for (int c = 0; c < kChannelsPerStream; c++) {
                    // Only ever consume whole 3-byte samples, so a dry ring
                    // yields silence rather than shifting the byte stream
                    // out of alignment for everything that follows.
                    if (rings[s].size() >= 3) {
                        buf[i] = rings[s].pop();
                        buf[i + 1] = rings[s].pop();
                        buf[i + 2] = rings[s].pop();
                    } else {
                        buf[i] = buf[i + 1] = buf[i + 2] = 0;
                        if (s == 0 && c == 0) short_++;
                    }
                    i += 3;
                    buf[i++] = static_cast<uint8_t>((s << 1) | c);
                }
            }
            if (n > 0) produced++;
        }
        // Any tail the loop could not fill as a whole group.
        for (; i < len; i++) buf[i] = 0;
    } else {
        // Modes 0 and 2 rotate raw bytes across the streams. Mode 2 also
        // interleaves a block of check bytes after every second round -
        // omitting them makes the device reject the whole stream (it
        // raises output panic) and sends a third too much audio.
        //
        // Shortfalls are handled a whole 24-bit sample at a time. A byte
        // here is one third of a sample, so dropping a single byte does
        // not merely lose a sample - it shifts every byte after it by
        // one, permanently desynchronising that stream into noise. That
        // is the buzz. Skipping a whole packet instead stays aligned but
        // throws away ten frames for a one-byte shortfall, which is
        // audibly worse. Per sample is the granularity that is both
        // aligned and minimal: at most ~23 us of silence.
        int i = 0;
        int step = 0;  // rotation steps; three make one sample per stream
        bool haveSample = true;
        unsigned dataBytes = 0;
        // Diagnostic substitution. The ring is still drained exactly as
        // normal and every timing path is untouched; only the byte values
        // are replaced, by a sine whose phase is carried across packets in
        // rawSampleIdx_. It is therefore regular by construction. If the
        // crackle survives this, the audio the engine produced is not the
        // cause and the fault lies downstream of this encoder.
        const bool rawOn = g_rawTone.load(std::memory_order_relaxed);
        while (i < len) {
            if (step % kBytesPerSample == 0) {
                haveSample = true;
                for (int s = 0; s < n; s++) {
                    if (rings[s].size() < kBytesPerSample) {
                        haveSample = false;
                        break;
                    }
                }
                if (!haveSample) short_++;
            }
            if (rawOn && haveSample) {
                // Byte phase must be taken from how far the ring has
                // actually been drained, plus the outOffset_ applied at
                // open. step % 3 is NOT the same thing and misaligns every
                // sample by a byte.
                const unsigned long long pos =
                    rawByteIdx_ + static_cast<unsigned long long>(outOffset_);
                const unsigned long long sampleNo = pos / kBytesPerSample;
                rawK_ = static_cast<int>(pos % kBytesPerSample);
                if (sampleNo != rawCachedSampleNo_) {
                    rawCachedSampleNo_ = sampleNo;
                    // Two samples (L, R) per frame, so advance every second.
                    const double t = static_cast<double>(sampleNo / 2);
                    const double ph =
                        2.0 * M_PI * 440.0 * t / static_cast<double>(sampleRate_);
                    const int32_t q = static_cast<int32_t>(0.25 * 8388607.0 * std::sin(ph));
                    rawSb_[0] = static_cast<uint8_t>((q >> 16) & 0xff);
                    rawSb_[1] = static_cast<uint8_t>((q >> 8) & 0xff);
                    rawSb_[2] = static_cast<uint8_t>(q & 0xff);
                }
            }
            for (int s = 0; s < n && i < len; s++, i++) {
                if (haveSample) {
                    const uint8_t v = rings[s].pop();
                    buf[i] = rawOn ? rawSb_[rawK_] : v;
                    dataBytes++;
                } else {
                    buf[i] = 0;
                }
            }
            if (haveSample) rawByteIdx_++;
            step++;
            if (spec_.dataAlignment == 2 && (i % (n * 4)) == (n * kChannelsPerStream)) {
                for (int s = 0; s < n && i < len; s++, i++) {
                    buf[i] = makeCheckByte(s, i, n);
                }
            }
        }
        if (n > 0) produced = dataBytes / (n * 6);
        // short_ already counted one per skipped sample above; two
        // samples make a frame.
        short_ /= 2;
    }

    framesOut_.fetch_add(produced, std::memory_order_relaxed);
    if (short_) underruns_.fetch_add(short_, std::memory_order_relaxed);
}

void CaiaqDevice::encodeSilence(uint8_t* buf, int len) {
    const int n = nStreams_;
    if (n <= 0) return;
    if (spec_.dataAlignment == 3) {
        int i = 0;
        while (i + n * kChannelsPerStream * 4 <= len) {
            for (int s = 0; s < n; s++) {
                for (int c = 0; c < kChannelsPerStream; c++) {
                    buf[i] = buf[i + 1] = buf[i + 2] = 0;
                    i += 3;
                    buf[i++] = static_cast<uint8_t>((s << 1) | c);
                }
            }
        }
        for (; i < len; i++) buf[i] = 0;
        return;
    }
    int i = 0;
    while (i < len) {
        for (int s = 0; s < n && i < len; s++, i++) buf[i] = 0;
        if (spec_.dataAlignment == 2 && (i % (n * 4)) == (n * kChannelsPerStream)) {
            for (int s = 0; s < n && i < len; s++, i++) buf[i] = makeCheckByte(s, i, n);
        }
    }
}

void CaiaqDevice::pump() {
    const unsigned channels = static_cast<unsigned>(nStreams_) * 2;
    auto& rings = outStage_;

    while (inFill_ >= blockFrames_) {
        // Only produce if every stream has room for a whole block.
        bool room = true;
        for (int s = 0; s < nStreams_; s++) {
            if (rings[s].space() < blockFrames_ * 6) {
                room = false;
                break;
            }
        }
        if (!room) break;

        std::memcpy(blockIn_.data(), inFifo_.data(), sizeof(float) * blockFrames_ * channels);
        std::fill(blockOut_.begin(), blockOut_.begin() + blockFrames_ * channels, 0.0f);

        timespec t0{}, t1{};
        clock_gettime(CLOCK_MONOTONIC, &t0);
        cb_->process(blockIn_.data(), channels, blockOut_.data(), channels, blockFrames_);
        clock_gettime(CLOCK_MONOTONIC, &t1);
        const unsigned us = static_cast<unsigned>((t1.tv_sec - t0.tv_sec) * 1000000ll +
                                                  (t1.tv_nsec - t0.tv_nsec) / 1000);
        if (us > maxProcessUs_.load(std::memory_order_relaxed)) {
            maxProcessUs_.store(us, std::memory_order_relaxed);
        }
        totalBlocks_.fetch_add(1, std::memory_order_relaxed);
        // blockFrames_ at the device rate is how much wall-clock time this
        // block represents (726 us for 32 frames at 44.1 kHz). Taking
        // longer than that means the engine cannot keep up in real time,
        // and since it runs inline it holds off the output URB that long.
        if (static_cast<unsigned long long>(us) * sampleRate_ >
            static_cast<unsigned long long>(blockFrames_) * 1000000ull) {
            lateBlocks_.fetch_add(1, std::memory_order_relaxed);
        }

        for (unsigned f = 0; f < blockFrames_; f++) {
            const float* src = &blockOut_[f * channels];
            for (int s = 0; s < nStreams_; s++) {
                for (int c = 0; c < kChannelsPerStream; c++) {
                    float v = src[s * 2 + c];
                    v = std::max(-1.0f, std::min(1.0f, v));
                    const int32_t q = static_cast<int32_t>(v * 8388607.0f);
                    rings[s].push(static_cast<uint8_t>((q >> 16) & 0xff));
                    rings[s].push(static_cast<uint8_t>((q >> 8) & 0xff));
                    rings[s].push(static_cast<uint8_t>(q & 0xff));
                }
            }
        }

        // Consume the block we just rendered. Without this inFill_ never
        // falls, so the same 32 frames are fed to the timecoders forever
        // (tracking dies) and re-emitted on the output (crackle), while
        // inFill_ climbs to capacity and stops new input being drained.
        const size_t remaining = inFill_ - blockFrames_;
        if (remaining > 0) {
            std::memmove(inFifo_.data(), inFifo_.data() + blockFrames_ * channels,
                         sizeof(float) * remaining * channels);
        }
        inFill_ = remaining;
    }
}

void CaiaqDevice::streamThread() {
    // Ask for a high priority; this is best-effort, apps are not normally
    // allowed SCHED_FIFO, but the deep URB queue covers us either way.
    setpriority(PRIO_PROCESS, 0, -19);

    // A nice level is not a real-time guarantee. This thread has to hand
    // packets to the USB controller on a schedule the device sets, and a
    // kernel driver would be doing it from an interrupt handler; here we
    // are an ordinary userspace thread that the scheduler may preempt at
    // any moment. That is the structural disadvantage against a PC, and it
    // is far more likely to be the limit than CPU headroom - the engine
    // renders on time for 99.96% of blocks.
    //
    // Android usually refuses SCHED_FIFO to app threads, so this is
    // best-effort and the result is logged rather than assumed.
    {
        sched_param sp{};
        sp.sched_priority = 2;  // low RT priority; audio convention
        const int rc = pthread_setschedparam(pthread_self(), SCHED_FIFO, &sp);
        if (rc == 0) {
            LOGI("caiaq: stream thread running SCHED_FIFO prio %d", sp.sched_priority);
        } else {
            LOGI("caiaq: SCHED_FIFO denied (%s), running nice -19", strerror(rc));
        }
    }

    inUrbs_.resize(kNUrbs);
    outUrbs_.resize(kNUrbs);
    for (int i = 0; i < kNUrbs; i++) {
        initUrb(inUrbs_[i], true, i);
        initUrb(outUrbs_[i], false, i);
    }

    for (int i = 0; i < kNUrbs; i++) {
        if (!submit(inUrbs_[i])) {
            // error_ belongs to the caller's thread; publish through the
            // fixed buffer + flag that lastError() checks instead.
            snprintf(threadError_, sizeof(threadError_), "could not start isochronous input: %s",
                     strerror(errno));
            threadErrorSet_.store(true, std::memory_order_release);
            LOGE("%s", threadError_);
            running_.store(false);
            break;
        }
    }

    // Prime the OUT endpoint queue with correctly framed silence. This is
    // what stops it reaching zero: an isochronous endpoint with an empty
    // queue transmits nothing and the device repeats the last sample.
    // Measured at 560 starvations/s before this existed.
    if (outQueueDepth_ > 0 && bpp_ > 0) {
        int primed = 0;
        for (int k = 0; k < outQueueDepth_ && k < kNUrbs; k++) {
            UrbSlot& slot = outUrbs_[k];
            if (slot.active) continue;
            usbdevfs_urb* u = slot.urb();
            int off = 0;
            for (int f = 0; f < kFramesPerUrb; f++) {
                u->iso_frame_desc[f].length = static_cast<unsigned>(bpp_);
                u->iso_frame_desc[f].actual_length = 0;
                u->iso_frame_desc[f].status = 0;
                encodeSilence(slot.buffer.data() + off, bpp_);
                off += bpp_;
            }
            u->number_of_packets = kFramesPerUrb;
            u->buffer_length = off;
            if (!submit(slot)) break;
            primed++;
        }
        LOGI("caiaq: primed %d output urbs with silence (%d frames each)", primed,
             framesPerOutUrb());
    }

    while (running_.load()) {
        pollfd pfd{};
        pfd.fd = fd_;
        pfd.events = POLLOUT | POLLERR | POLLHUP;
        const int pr = poll(&pfd, 1, 50);
        if (pr < 0 && errno != EINTR) break;
        if (pfd.revents & (POLLERR | POLLHUP)) break;

        // Periodic dump so the stream can be measured from logcat without
        // anyone having to open the setup sheet on the tablet - reaching in
        // through the UI blind has changed settings by accident before.
        // Off by default so release builds do not write to logd from this
        // thread; `adb shell setprop debug.turntablet.caiaqstat 1` before
        // starting the device turns it on. The counters run either way.
        if (statLog_) {
            timespec now{};
            clock_gettime(CLOCK_MONOTONIC, &now);
            if (lastLogSec_ == 0) lastLogSec_ = now.tv_sec;
            if (now.tv_sec - lastLogSec_ >= 5) {
                lastLogSec_ = now.tv_sec;
                LOGI("caiaqstat outgap %u/%uev outpkterr %u outshort %u ingap %u "
                     "late %u/%u under %u/%u ring %u raw %d | OUTFLIGHT now %d min %d max %d starved %u | urbs in %u out %u | zeropkts %u",
                     outGapFrames_.load(), outGapEvents_.load(), outPktErrors_.load(),
                     outShortPkts_.load(), inGapFrames_.load(), lateBlocks_.load(),
                     totalBlocks_.load(), underruns_.load(), framesOut_.load(),
                     nStreams_ > 0 ? static_cast<unsigned>(outStage_[0].size() / 6) : 0u,
                     g_rawTone.load(std::memory_order_relaxed) ? 1 : 0, outInFlight_,
                     outFlightMin_, outFlightMax_, outStarved_, inDone_, outDone_,
                     outHoldEvents_);
            }
        }

        for (;;) {
            usbdevfs_urb* done = nullptr;
            if (ioctl(fd_, USBDEVFS_REAPURBNDELAY, &done) < 0) {
                if (errno == EAGAIN) break;
                if (errno == EINTR) continue;
                running_.store(false);
                break;
            }
            if (!done) break;

            UrbSlot* slot = static_cast<UrbSlot*>(done->usercontext);
            if (!slot) continue;
            slot->active = false;

            if (!slot->isInput) {
                // Output completion. This was previously skipped outright,
                // which is why every fault on the output path has been
                // invisible for the whole of this investigation.
                const int np = done->number_of_packets;
                for (int f = 0; f < np; f++) {
                    const usbdevfs_iso_packet_desc& d = done->iso_frame_desc[f];
                    if (d.status != 0) {
                        outPktErrors_.fetch_add(1, std::memory_order_relaxed);
                    } else if (d.actual_length != d.length) {
                        outShortPkts_.fetch_add(1, std::memory_order_relaxed);
                    }
                }
                const int sf = done->start_frame & 0x7ff;
                if (lastOutFrame_ >= 0) {
                    const int delta = (sf - lastOutFrame_) & 0x7ff;
                    if (delta > lastOutPackets_) {
                        outGapFrames_.fetch_add(
                            static_cast<unsigned>(delta - lastOutPackets_),
                            std::memory_order_relaxed);
                        outGapEvents_.fetch_add(1, std::memory_order_relaxed);
                    }
                }
                lastOutFrame_ = sf;
                lastOutPackets_ = np;

                outDone_++;
                outInFlight_--;
                if (outInFlight_ < outFlightMin_) outFlightMin_ = outInFlight_;
                if (outInFlight_ <= 0) outStarved_++;
                continue;
            }

            // Decode what arrived, run the engine, and mirror the packet
            // layout back out - the device clocks us via its input stream.
            int totalOut = 0;
            int outPackets = 0;
            for (int f = 0; f < kFramesPerUrb; f++) {
                const usbdevfs_iso_packet_desc& d = done->iso_frame_desc[f];
                if (d.status != 0) {
                    urbErrors_.fetch_add(1, std::memory_order_relaxed);
                    continue;
                }
                const int len = static_cast<int>(d.actual_length);
                if (len <= 0) continue;
                lastPacketLen_.store(len, std::memory_order_relaxed);
                if (pktMin_ == 0 || len < pktMin_) pktMin_ = len;
                if (len > pktMax_) pktMax_ = len;
                packetLenSum_.fetch_add(len, std::memory_order_relaxed);
                packetCount_.fetch_add(1, std::memory_order_relaxed);
                decodeInput(slot->buffer.data() + f * kBytesPerFrame, len);
                totalOut += len;
                outPackets++;
            }

            inDone_++;
            {
                // Control measurement: the input stream should be gapless.
                // If it is and the output is not, the fault is ours.
                const int sf = done->start_frame & 0x7ff;
                if (lastInFrame_ >= 0) {
                    const int delta = (sf - lastInFrame_) & 0x7ff;
                    if (delta > kFramesPerUrb) {
                        inGapFrames_.fetch_add(
                            static_cast<unsigned>(delta - kFramesPerUrb),
                            std::memory_order_relaxed);
                    }
                }
                lastInFrame_ = sf;
            }

            if (firstPackets_ > 0) firstPackets_--;

            pump();

            if (outPackets > 0) {
                UrbSlot* freeOut = nullptr;
                for (int i = 0; i < kNUrbs; i++) {
                    if (!outUrbs_[i].active) {
                        freeOut = &outUrbs_[i];
                        break;
                    }
                }
                if (!freeOut) {
                    noFreeOutUrb_.fetch_add(1, std::memory_order_relaxed);
                }
                if (freeOut) {
                    // Mirror this input URB's packet layout exactly, slot for
                    // slot, INCLUDING its zero-length packets.
                    //
                    // Input and output share the device's clock, so copying
                    // its own cadence is rate-correct by construction - no
                    // assumed packet rate, no credit accumulator, nothing to
                    // tune or drift. Deciding the cadence locally instead only
                    // ever approximates this, and the device answers the
                    // mismatch by repeating samples, which is what the
                    // remaining distortion sounds like.
                    //
                    // Preserving the slots matters as much as the lengths.
                    // Compacting the empty ones out (as this did before) packs
                    // the audio into fewer, earlier microframes and changes the
                    // very timing being mirrored.
                    usbdevfs_urb* ou = freeOut->urb();
                    int idx = 0, offset = 0;
                    for (int f = 0; f < kFramesPerUrb; f++) {
                        const usbdevfs_iso_packet_desc& d = done->iso_frame_desc[f];
                        const int len =
                            (d.status != 0) ? 0 : static_cast<int>(d.actual_length);
                        ou->iso_frame_desc[idx].length = static_cast<unsigned>(len);
                        ou->iso_frame_desc[idx].actual_length = 0;
                        ou->iso_frame_desc[idx].status = 0;
                        if (len > 0) {
                            encodeOutput(freeOut->buffer.data() + offset, len);
                            offset += len;
                        } else {
                            outHoldEvents_++;
                        }
                        idx++;
                    }
                    ou->number_of_packets = idx;
                    ou->buffer_length = offset;
                    if (idx > 0) submit(*freeOut);
                }
            }

            // Reset and requeue the input URB.
            for (int f = 0; f < kFramesPerUrb; f++) {
                done->iso_frame_desc[f].length = kBytesPerFrame;
                done->iso_frame_desc[f].actual_length = 0;
                done->iso_frame_desc[f].status = 0;
            }
            done->number_of_packets = kFramesPerUrb;
            done->buffer_length = kUrbBufferSize;
            if (running_.load()) submit(*slot);
        }

    }

    // Cancel anything still in flight and drain the completion queue so
    // the kernel is not left holding our buffers.
    for (int i = 0; i < kNUrbs; i++) {
        if (inUrbs_[i].active) ioctl(fd_, USBDEVFS_DISCARDURB, inUrbs_[i].urb());
        if (outUrbs_[i].active) ioctl(fd_, USBDEVFS_DISCARDURB, outUrbs_[i].urb());
    }
    for (int drained = 0; drained < kNUrbs * 2; drained++) {
        usbdevfs_urb* done = nullptr;
        if (ioctl(fd_, USBDEVFS_REAPURBNDELAY, &done) < 0) break;
    }

    running_.store(false);
    LOGI("caiaq stream thread exiting");
}

}  // namespace tt
