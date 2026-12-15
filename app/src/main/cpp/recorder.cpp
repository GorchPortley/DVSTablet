#include "recorder.h"

#include <android/log.h>
#include <errno.h>
#include <sys/statvfs.h>
#include <unistd.h>

#include <chrono>

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "TurnTablet", __VA_ARGS__)

namespace tt {

namespace {
constexpr uint32_t kChunkFrames = 4096;       // ~85 ms at 48 kHz, 24 KB per write
constexpr int kPollMs = 20;
constexpr int kPatchSeconds = 10;
constexpr uint64_t kPartLimit = wavMaxDataBytes(kRecBlockAlign);
}  // namespace

bool Recorder::start(int fd, int source, unsigned sampleRate) {
    stop();
    if (fd < 0 || source < 0) {
        if (fd >= 0) close(fd);
        return false;
    }
    // Allocated once, on the first arm; never freed while the engine lives
    // (the audio thread may be inside push() whenever source_ is on).
    if (!ring_.allocated()) ring_.allocate(kRingFrames);
    chunk_.assign(static_cast<size_t>(kChunkFrames) * 2, 0.0f);
    pcm_.assign(static_cast<size_t>(kChunkFrames) * kRecBlockAlign, 0);

    // source_ is off, so no producer: this thread may act as the consumer.
    ring_.discardAll();
    dropped_.store(0, std::memory_order_relaxed);
    written_.store(0, std::memory_order_relaxed);
    peak_.store(0.0f, std::memory_order_relaxed);
    error_.store(0, std::memory_order_relaxed);
    part_.store(1, std::memory_order_relaxed);
    wantNext_.store(false, std::memory_order_relaxed);
    nextFd_.store(-1, std::memory_order_relaxed);

    fd_ = fd;
    rate_ = sampleRate ? sampleRate : 48000;
    partData_ = 0;
    uint8_t h[kWavHeaderBytes];
    wavHeader(h, rate_, kRecChannels, kRecBits, 0xFFFFFFFFu);
    if (!writeAll(fd_, h, sizeof(h))) {
        close(fd_);
        fd_ = -1;
        state_.store(kError, std::memory_order_relaxed);
        return false;
    }
    struct statvfs sv;
    freeBytes_.store(fstatvfs(fd_, &sv) == 0
                         ? static_cast<long long>(sv.f_bavail) * static_cast<long long>(sv.f_frsize)
                         : -1LL,
                     std::memory_order_relaxed);

    stopReq_.store(false, std::memory_order_relaxed);
    state_.store(kRecording, std::memory_order_relaxed);
    running_.store(true, std::memory_order_relaxed);
    writer_ = std::thread(&Recorder::writerLoop, this);
    source_.store(source, std::memory_order_release);
    LOGI("recorder: start source %d, %u Hz, ring %u frames", source, rate_, ring_.capacity());
    return true;
}

void Recorder::stop() {
    if (!running_.load(std::memory_order_relaxed)) return;
    source_.store(kSourceOff, std::memory_order_release);
    // Let a push that read the old source finish before the final drain.
    std::this_thread::sleep_for(std::chrono::milliseconds(30));
    stopReq_.store(true, std::memory_order_release);
    if (writer_.joinable()) writer_.join();
    running_.store(false, std::memory_order_relaxed);
    const int nf = nextFd_.exchange(-1);
    if (nf >= 0) close(nf);
    if (state_.load() == kRecording) state_.store(kIdle);
    LOGI("recorder: stopped, %lld frames, %u dropped", written_.load(),
         dropped_.load(std::memory_order_relaxed));
}

void Recorder::supplyNextFd(int fd) {
    const int old = nextFd_.exchange(fd);
    if (old >= 0) close(old);
}

Recorder::Status Recorder::status() const {
    Status s;
    s.state = state_.load(std::memory_order_relaxed);
    s.framesWritten = written_.load(std::memory_order_relaxed);
    s.droppedFrames = dropped_.load(std::memory_order_relaxed);
    s.freeBytes = freeBytes_.load(std::memory_order_relaxed);
    s.part = part_.load(std::memory_order_relaxed);
    s.wantNext = wantNext_.load(std::memory_order_relaxed) &&
                 nextFd_.load(std::memory_order_relaxed) < 0;
    s.error = error_.load(std::memory_order_relaxed);
    s.sampleRate = rate_;
    return s;
}

bool Recorder::writeAll(int fd, const uint8_t* p, size_t n) {
    while (n > 0) {
        const ssize_t w = write(fd, p, n);
        if (w < 0) {
            if (errno == EINTR) continue;
            error_.store(errno, std::memory_order_relaxed);
            return false;
        }
        p += w;
        n -= static_cast<size_t>(w);
    }
    return true;
}

// Rewrites the header with the sizes so far and flushes, so everything up
// to here survives a crash or power cut. pwrite() leaves the append offset
// alone. Not fatal if the fd cannot seek: the placeholder still reads to EOF.
void Recorder::patchHeader() {
    if (fd_ < 0) return;
    uint8_t h[kWavHeaderBytes];
    wavHeader(h, rate_, kRecChannels, kRecBits, static_cast<uint32_t>(partData_));
    if (pwrite(fd_, h, sizeof(h), 0) != static_cast<ssize_t>(sizeof(h))) {
        // Leave error_ for real write failures; a pipe just cannot be patched.
    }
    fdatasync(fd_);
    struct statvfs sv;
    if (fstatvfs(fd_, &sv) == 0) {
        freeBytes_.store(static_cast<long long>(sv.f_bavail) * static_cast<long long>(sv.f_frsize),
                         std::memory_order_relaxed);
    }
}

void Recorder::closePart() {
    if (fd_ < 0) return;
    patchHeader();
    close(fd_);
    fd_ = -1;
}

bool Recorder::openNextPart() {
    const int nf = nextFd_.exchange(-1);
    if (nf < 0) return false;
    fd_ = nf;
    partData_ = 0;
    wantNext_.store(false, std::memory_order_relaxed);
    part_.fetch_add(1, std::memory_order_relaxed);
    uint8_t h[kWavHeaderBytes];
    wavHeader(h, rate_, kRecChannels, kRecBits, 0xFFFFFFFFu);
    if (!writeAll(fd_, h, sizeof(h))) {
        close(fd_);
        fd_ = -1;
        state_.store(kError, std::memory_order_relaxed);
        return false;
    }
    LOGI("recorder: part %d", part_.load());
    return true;
}

void Recorder::writerLoop() {
    // Ask for the next part a minute before this one is full.
    const uint64_t askAt = kPartLimit - static_cast<uint64_t>(rate_) * kRecBlockAlign * 60u;
    auto lastPatch = std::chrono::steady_clock::now();
    for (;;) {
        const bool stopping = stopReq_.load(std::memory_order_acquire);
        for (;;) {
            if (state_.load(std::memory_order_relaxed) == kError) {
                ring_.discardAll();  // keep the audio thread from counting drops forever
                break;
            }
            if (fd_ < 0 && !openNextPart()) break;  // waiting for the next part's fd
            const uint64_t roomFrames = (kPartLimit - partData_) / kRecBlockAlign;
            if (roomFrames == 0) {
                closePart();
                continue;
            }
            const uint32_t want =
                roomFrames < kChunkFrames ? static_cast<uint32_t>(roomFrames) : kChunkFrames;
            const uint32_t n = ring_.pop(chunk_.data(), want);
            if (n == 0) break;
            const float pk = floatTo24(chunk_.data(), pcm_.data(), static_cast<size_t>(n) * 2);
            if (pk > peak_.load(std::memory_order_relaxed)) {
                peak_.store(pk, std::memory_order_relaxed);
            }
            if (!writeAll(fd_, pcm_.data(), static_cast<size_t>(n) * kRecBlockAlign)) {
                state_.store(kError, std::memory_order_relaxed);
                break;
            }
            partData_ += static_cast<uint64_t>(n) * kRecBlockAlign;
            written_.fetch_add(n, std::memory_order_relaxed);
            if (partData_ >= askAt) wantNext_.store(true, std::memory_order_relaxed);
        }
        const auto now = std::chrono::steady_clock::now();
        if (now - lastPatch >= std::chrono::seconds(kPatchSeconds)) {
            patchHeader();
            lastPatch = now;
        }
        if (stopping) break;
        std::this_thread::sleep_for(std::chrono::milliseconds(kPollMs));
    }
    closePart();
}

}  // namespace tt
