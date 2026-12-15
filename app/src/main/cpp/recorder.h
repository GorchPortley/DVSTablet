// TurnTablet - set recorder (T-075).
//
// Records either one stereo input pair of the interface (DVS mode: the
// hardware mixer's REC/booth out patched into a spare pair) or the internal
// mixer's master (pair 0 of the output, post-fader) to a WAV file.
//
// Real-time split (CLAUDE.md rule 1): the audio thread only calls tap(),
// which copies the block's two channels into a preallocated lock-free SPSC
// ring and nothing else. If the ring is full the block is dropped and
// counted; the audio thread never waits. A writer thread drains the ring,
// converts to 24-bit PCM and does all the file I/O.
//
// File handling: native cannot open a Storage Access Framework document by
// path, so Kotlin creates the file in the user's folder, opens it "rw" and
// hands the descriptor over with ParcelFileDescriptor.detachFd(). From then
// on native owns the fd: it write()s the data sequentially, patches the
// header sizes in place with pwrite() every ~10 s and on stop (so a crash or
// power cut leaves a playable file), and close()s it. At the 4 GB WAV limit
// the writer asks for the next part's fd (wantNext) a minute ahead and
// switches to it when the current part is full.
//
// The ring is allocated on the first start() and then kept for the life of
// the engine: the audio thread may be inside push() at any moment, so it is
// never freed or resized under it (the same rule as Engine::capture_).
//
// The ring and the WAV header helpers are header-only so the host test
// (app/src/test/cpp/recorder_test.cpp) can build them without Android.

#pragma once

#include <atomic>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <thread>
#include <vector>

namespace tt {

// ---- lock-free single-producer / single-consumer ring ------------------
//
// Interleaved stereo float frames. Capacity is a power of two; the read and
// write indices count frames and wrap modulo 2^32, which unsigned
// subtraction handles as long as capacity <= 2^31.
class RecordRing {
public:
    // Control thread, only while nobody produces or consumes.
    void allocate(uint32_t framesPow2) {
        buf_.assign(static_cast<size_t>(framesPow2) * 2, 0.0f);
        mask_ = framesPow2 - 1;
        write_.store(0, std::memory_order_relaxed);
        read_.store(0, std::memory_order_relaxed);
    }
    bool allocated() const { return !buf_.empty(); }
    uint32_t capacity() const { return mask_ + 1; }

    // Producer (audio thread). Copies `frames` frames whose left sample is
    // src[f * stride] and right src[f * stride + 1]. All or nothing: with
    // too little room nothing is written and false is returned.
    bool push(const float* src, unsigned stride, unsigned frames) {
        const uint32_t w = write_.load(std::memory_order_relaxed);
        const uint32_t r = read_.load(std::memory_order_acquire);
        if (capacity() - (w - r) < frames) return false;
        float* b = buf_.data();
        for (unsigned f = 0; f < frames; f++) {
            const uint32_t i = ((w + f) & mask_) * 2;
            b[i] = src[static_cast<size_t>(f) * stride];
            b[i + 1] = src[static_cast<size_t>(f) * stride + 1];
        }
        write_.store(w + frames, std::memory_order_release);
        return true;
    }

    // Consumer.
    uint32_t available() const {
        return write_.load(std::memory_order_acquire) - read_.load(std::memory_order_relaxed);
    }
    uint32_t pop(float* dst, uint32_t maxFrames) {
        const uint32_t r = read_.load(std::memory_order_relaxed);
        const uint32_t w = write_.load(std::memory_order_acquire);
        uint32_t n = w - r;
        if (n > maxFrames) n = maxFrames;
        const float* b = buf_.data();
        for (uint32_t f = 0; f < n; f++) {
            const uint32_t i = ((r + f) & mask_) * 2;
            dst[f * 2] = b[i];
            dst[f * 2 + 1] = b[i + 1];
        }
        read_.store(r + n, std::memory_order_release);
        return n;
    }
    // Consumer: forget whatever is queued.
    void discardAll() {
        read_.store(write_.load(std::memory_order_acquire), std::memory_order_release);
    }

private:
    std::vector<float> buf_;
    uint32_t mask_ = 0;
    std::atomic<uint32_t> write_{0};
    std::atomic<uint32_t> read_{0};
};

// ---- WAV helpers ---------------------------------------------------------

constexpr unsigned kWavHeaderBytes = 44;
constexpr unsigned kRecChannels = 2;
constexpr unsigned kRecBits = 24;
constexpr unsigned kRecBlockAlign = kRecChannels * kRecBits / 8;  // 6 bytes per frame

// Largest data chunk a RIFF file can describe (RIFF size = 36 + data must
// fit in 32 bits), rounded down to whole frames.
constexpr uint64_t wavMaxDataBytes(unsigned blockAlign) {
    return ((0xFFFFFFFFull - 36u) / blockAlign) * blockAlign;
}

inline void putLe32(uint8_t* p, uint32_t v) {
    p[0] = static_cast<uint8_t>(v);
    p[1] = static_cast<uint8_t>(v >> 8);
    p[2] = static_cast<uint8_t>(v >> 16);
    p[3] = static_cast<uint8_t>(v >> 24);
}
inline void putLe16(uint8_t* p, uint16_t v) {
    p[0] = static_cast<uint8_t>(v);
    p[1] = static_cast<uint8_t>(v >> 8);
}

// Canonical 44-byte PCM header. `dataBytes` = 0xFFFFFFFF is the streaming
// placeholder (size unknown, read to end of file) that is written first and
// patched with the real size later.
inline void wavHeader(uint8_t* h, unsigned rate, unsigned channels, unsigned bits,
                      uint32_t dataBytes) {
    const unsigned blockAlign = channels * bits / 8;
    const uint32_t riff = dataBytes == 0xFFFFFFFFu ? 0xFFFFFFFFu : 36u + dataBytes;
    std::memcpy(h, "RIFF", 4);
    putLe32(h + 4, riff);
    std::memcpy(h + 8, "WAVEfmt ", 8);
    putLe32(h + 16, 16);
    putLe16(h + 20, 1);  // PCM
    putLe16(h + 22, static_cast<uint16_t>(channels));
    putLe32(h + 24, rate);
    putLe32(h + 28, rate * blockAlign);
    putLe16(h + 32, static_cast<uint16_t>(blockAlign));
    putLe16(h + 34, static_cast<uint16_t>(bits));
    std::memcpy(h + 36, "data", 4);
    putLe32(h + 40, dataBytes);
}

// Float -> 24-bit little-endian PCM, clipped. Returns the peak |x| seen.
inline float floatTo24(const float* in, uint8_t* out, size_t samples) {
    float peak = 0.0f;
    for (size_t i = 0; i < samples; i++) {
        float x = in[i];
        if (!(x == x)) x = 0.0f;  // NaN
        const float a = std::fabs(x);
        if (a > peak) peak = a;
        if (x > 1.0f) x = 1.0f;
        if (x < -1.0f) x = -1.0f;
        long v = std::lrintf(x * 8388607.0f);
        out[i * 3] = static_cast<uint8_t>(v);
        out[i * 3 + 1] = static_cast<uint8_t>(v >> 8);
        out[i * 3 + 2] = static_cast<uint8_t>(v >> 16);
    }
    return peak;
}

// ---- the recorder --------------------------------------------------------

class Recorder {
public:
    static constexpr int kSourceOff = -1;
    // Any other non-negative source is an input pair index.
    static constexpr int kSourceMaster = 100;
    // 2^19 frames: 10.9 s at 48 kHz (5.5 s at 96 kHz), 4 MB of floats.
    static constexpr uint32_t kRingFrames = 1u << 19;

    enum State { kIdle = 0, kRecording = 1, kError = 2 };

    Recorder() = default;
    ~Recorder() { stop(); }
    Recorder(const Recorder&) = delete;
    Recorder& operator=(const Recorder&) = delete;

    // Audio thread. With the recorder off this is one atomic load. Never
    // blocks: a block that does not fit is dropped and counted.
    void tap(const float* in, unsigned inChannels, const float* out, unsigned outChannels,
             unsigned frames) {
        const int src = source_.load(std::memory_order_acquire);
        if (src < 0) return;
        const float* p = nullptr;
        unsigned stride = 0;
        if (src == kSourceMaster) {
            if (out && outChannels >= 2) {
                p = out;
                stride = outChannels;
            }
        } else if (in && static_cast<unsigned>(src) < inChannels / 2) {
            p = in + static_cast<unsigned>(src) * 2;
            stride = inChannels;
        }
        if (!p) return;
        if (!ring_.push(p, stride, frames)) {
            dropped_.fetch_add(frames, std::memory_order_relaxed);
        }
    }

    // Control thread. Takes ownership of fd (closed on failure too).
    bool start(int fd, int source, unsigned sampleRate);
    // Control thread. Drains what is queued, patches the header, closes.
    void stop();
    // Control thread: the next part's fd, after status says wantNext.
    void supplyNextFd(int fd);

    struct Status {
        int state = kIdle;
        int64_t framesWritten = 0;  // all parts
        int64_t droppedFrames = 0;
        int64_t freeBytes = -1;     // on the file's volume; -1 unknown
        int part = 1;
        bool wantNext = false;
        int error = 0;              // errno of the failure, if any
        unsigned sampleRate = 0;
    };
    Status status() const;
    // Peak |sample| written since the last call; resets it.
    float takePeak() { return peak_.exchange(0.0f, std::memory_order_relaxed); }

private:
    void writerLoop();
    bool writeAll(int fd, const uint8_t* p, size_t n);
    void patchHeader();
    void closePart();
    bool openNextPart();

    RecordRing ring_;
    std::atomic<int> source_{kSourceOff};
    std::atomic<uint32_t> dropped_{0};

    std::thread writer_;
    std::atomic<bool> stopReq_{false};
    std::atomic<bool> running_{false};

    // Writer-owned while running.
    int fd_ = -1;
    unsigned rate_ = 48000;
    uint64_t partData_ = 0;
    std::vector<float> chunk_;
    std::vector<uint8_t> pcm_;

    std::atomic<int> nextFd_{-1};
    std::atomic<bool> wantNext_{false};
    std::atomic<int> part_{1};
    std::atomic<int> state_{kIdle};
    std::atomic<int> error_{0};
    std::atomic<long long> written_{0};
    std::atomic<long long> freeBytes_{-1};
    std::atomic<float> peak_{0.0f};
};

}  // namespace tt
