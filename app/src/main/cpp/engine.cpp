#include "engine.h"

#include <android/log.h>

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <chrono>
#include <cstring>
#include <mutex>
#include <thread>

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "TurnTablet", __VA_ARGS__)

namespace tt {

Engine::Engine() = default;

Engine::~Engine() { stopDevice(); }

void Engine::init(unsigned sampleRate, int numDecks) {
    sampleRate_ = sampleRate;
    numDecks_ = std::max(1, std::min(kMaxDecks, numDecks));

    // No record drives the preview, so it runs Internal and is stopped
    // until something is loaded onto it.
    preview_.init(sampleRate);
    preview_.setMode(DeckMode::Internal);
    preview_.setPlaying(false);

    for (int i = 0; i < kMaxDecks; i++) {
        decks_[i].init(sampleRate);
        decks_[i].setTimecoder(&timecoders_[i]);
        inputPair_[i] = i;
        outputPair_[i] = i;
    }

    // Generous headroom so the audio thread never needs to resize.
    deckIn_.assign(8192 * 2, 0.0f);
    deckOut_.assign(8192 * 2, 0.0f);
    mixIn_.assign(static_cast<size_t>(kMaxDecks) * 8192 * 2, 0.0f);
    mixer_.init(sampleRate);

    setTimecodeFormat(formatName_, phono_);
}

bool Engine::setTimecodeFormat(const std::string& name, bool phono) {
    const TimecodeDef* def = findTimecodeDef(name);
    if (!def) return false;

    // Serialise setters among themselves (never taken on the audio thread).
    std::lock_guard<std::mutex> lk(tcMutex_);
    TimecodeLut* lut = lutFor(def);
    if (device_) {
        // Streaming: the audio thread owns the timecoders. Wait (here, not
        // there) for any earlier hand-off to be consumed before reusing the slot.
        for (int i = 0; i < 200 && tcPending_.load(std::memory_order_acquire); i++) {
            std::this_thread::sleep_for(std::chrono::milliseconds(1));
        }
        if (tcPending_.load(std::memory_order_acquire)) return false;
        formatName_ = name;
        phono_ = phono;
        pendingTc_ = {def, lut, phono};
        tcPending_.store(true, std::memory_order_release);
    } else {
        formatName_ = name;
        phono_ = phono;
        tcPending_.store(false, std::memory_order_relaxed);
        for (int i = 0; i < kMaxDecks; i++) {
            timecoders_[i].init(def, lut, sampleRate_, phono);
        }
    }
    LOGI("timecode format: %s (phono=%d)", def->desc, phono ? 1 : 0);
    return true;
}

TimecodeLut* Engine::lutFor(const TimecodeDef* def) {
    auto it = luts_.find(def);
    if (it != luts_.end()) return it->second.get();
    auto lut = std::make_unique<TimecodeLut>();
    lut->build(def);
    TimecodeLut* raw = lut.get();
    luts_[def] = std::move(lut);
    return raw;
}

bool Engine::startDevice(std::unique_ptr<AudioDevice> dev) {
    stopDevice();
    lastStartError_.clear();
    if (!dev) return false;

    // The device may have negotiated a different rate than we asked for.
    auto adoptDeviceRate = [this](unsigned rate) {
        sampleRate_ = rate;
        for (int i = 0; i < kMaxDecks; i++) decks_[i].init(sampleRate_);
        preview_.init(sampleRate_);
        preview_.setMode(DeckMode::Internal);
        preview_.setTrack(previewTrack_.get());
        mixer_.init(sampleRate_);
        setTimecodeFormat(formatName_, phono_);
    };
    if (dev->sampleRate() != sampleRate_) adoptDeviceRate(dev->sampleRate());

    device_ = std::move(dev);
    // AAudio only learns the negotiated rate when start() opens the stream.
    // If it differs, stop, re-init at that rate, and start again so the
    // callback never runs against the old rate for long.
    for (int attempt = 0; attempt < 2; attempt++) {
        if (!device_->start(this)) {
            // Keep the reason: the device is destroyed below, and callers read
            // the error after we return.
            const char* why = device_->lastError();
            lastStartError_ = why ? why : "";
            device_.reset();
            return false;
        }
        if (device_->sampleRate() == sampleRate_ || attempt == 1) break;
        device_->stop();
        // Detach while re-initialising so setTimecodeFormat takes its
        // not-streaming path instead of a hand-off nobody would consume.
        std::unique_ptr<AudioDevice> held = std::move(device_);
        adoptDeviceRate(held->sampleRate());
        device_ = std::move(held);
    }
    return true;
}

void Engine::stopDevice() {
    if (device_) {
        device_->stop();
        device_.reset();
    }
}

bool Engine::loadTrack(int deck, const std::string& pcmPath, unsigned rate) {
    const int d = clampDeck(deck);
    auto t = std::make_unique<Track>();
    if (!t->open(pcmPath, rate)) return false;

    // Swap in the new track, then drop the old one. setTrack blocks only
    // this thread; the audio thread try-locks and outputs silence briefly.
    auto old = std::move(tracks_[d]);
    tracks_[d] = std::move(t);
    decks_[d].setTrack(tracks_[d].get());
    return true;
}

bool Engine::loadPreview(const std::string& pcmPath, unsigned rate) {
    auto t = std::make_unique<Track>();
    if (!t->open(pcmPath, rate)) return false;

    // Stop before swapping so the audio thread cannot be mid-read of the
    // track that is about to be dropped.
    preview_.setPlaying(false);
    auto old = std::move(previewTrack_);
    previewTrack_ = std::move(t);
    preview_.setTrack(previewTrack_.get());
    preview_.cueTo(0.0);
    return true;
}

void Engine::unloadPreview() {
    preview_.setPlaying(false);
    preview_.setTrack(nullptr);
    previewTrack_.reset();
}

void Engine::unloadTrack(int deck) {
    const int d = clampDeck(deck);
    decks_[d].setTrack(nullptr);
    tracks_[d].reset();
}

void Engine::process(const float* in, unsigned inChannels, float* out, unsigned outChannels,
                     unsigned frames) {
    // Timecode format / phono change handed over by setTimecodeFormat: the
    // timecoders are only re-initialised here while streaming.
    if (tcPending_.load(std::memory_order_acquire)) {
        const PendingTc p = pendingTc_;
        for (int i = 0; i < kMaxDecks; i++) timecoders_[i].init(p.def, p.lut, sampleRate_, p.phono);
        tcPending_.store(false, std::memory_order_release);
    }

    std::memset(out, 0, sizeof(float) * frames * outChannels);

    if (frames * 2 > deckIn_.size()) return;  // should never happen

    const unsigned inPairs = inChannels / 2;
    const unsigned outPairs = outChannels / 2;

    // Loopback capture, taken raw off the input before any processing.
    // capture_ is allocated once (startCapture) and never resized, so the
    // pair load (acquire) is all the ordering this path needs.
    const int capPair = capturePair_.load(std::memory_order_acquire);
    if (in && capPair >= 0 && !captureReady_.load(std::memory_order_relaxed)) {
        const unsigned pair = static_cast<unsigned>(capPair);
        if (pair < inPairs) {
            size_t fill = captureFill_.load(std::memory_order_relaxed);
            for (unsigned f = 0; f < frames && fill + 2 <= kCaptureFloats; f++) {
                capture_[fill++] = in[f * inChannels + pair * 2];
                capture_[fill++] = in[f * inChannels + pair * 2 + 1];
            }
            captureFill_.store(fill, std::memory_order_relaxed);
            if (fill + 2 > capLimit_.load(std::memory_order_relaxed) ||
                fill + 2 > kCaptureFloats) {
                captureReady_.store(true, std::memory_order_release);
            }
        }
    }

    if (mixerOn_.load(std::memory_order_relaxed)) {
        processMixed(in, inChannels, out, outChannels, frames);
    } else  // Separate outputs: the DVS path, unchanged.
    for (int d = 0; d < numDecks_; d++) {
        // Feed the timecoder from this deck's input pair, if there is one.
        if (in && inPairs > 0) {
            const unsigned pair = static_cast<unsigned>(inputPair_[d]);
            if (pair < inPairs) {
                const unsigned lo = inputSwap_[d] ? 1 : 0;
                const unsigned hi = inputSwap_[d] ? 0 : 1;
                const float g = inputGain_[d];
                for (unsigned f = 0; f < frames; f++) {
                    deckIn_[f * 2] = in[f * inChannels + pair * 2 + lo] * g;
                    deckIn_[f * 2 + 1] = in[f * inChannels + pair * 2 + hi] * g;
                }
                timecoders_[d].submit(deckIn_.data(), frames);
            }
        }

        decks_[d].collect(deckOut_.data(), frames);

        const unsigned pair = static_cast<unsigned>(outputPair_[d]);
        if (pair < outPairs) {
            for (unsigned f = 0; f < frames; f++) {
                out[f * outChannels + pair * 2] += deckOut_[f * 2];
                out[f * outChannels + pair * 2 + 1] += deckOut_[f * 2 + 1];
            }
        }
    }

    // Preview (PFL), summed into its own pair. Kept separate from the deck
    // outputs so it can go to a spare mixer channel for pre-listening.
    if (previewPair_ >= 0 && static_cast<unsigned>(previewPair_) < outPairs) {
        preview_.collect(deckOut_.data(), frames);
        const unsigned pair = static_cast<unsigned>(previewPair_);
        for (unsigned f = 0; f < frames; f++) {
            out[f * outChannels + pair * 2] += deckOut_[f * 2];
            out[f * outChannels + pair * 2 + 1] += deckOut_[f * 2 + 1];
        }
    }

    // Diagnostic tone. Deliberately applied *after* the decks have been
    // rendered, not instead of them: the whole point is to measure the
    // output path while the engine is under its real workload, and
    // skipping the decks would remove exactly the page-fault load that
    // causes the problem being measured. The decks' audio is discarded,
    // leaving a reference signal whose distortion is easy to quantify.
    if (testTone_ && testToneHz_ > 0.0) {
        const double step = 2.0 * M_PI * testToneHz_ / sampleRate_;
        for (unsigned f = 0; f < frames; f++) {
            const float v = static_cast<float>(0.25 * std::sin(testPhase_));
            testPhase_ += step;
            if (testPhase_ > 2.0 * M_PI) testPhase_ -= 2.0 * M_PI;
            for (unsigned p = 0; p < outPairs; p++) {
                out[f * outChannels + p * 2] = v;
                out[f * outChannels + p * 2 + 1] = v;
            }
        }
    } else if (testTone_) {
        // Sample-index ramp. Every sample carries its own sequence number
        // in the top 24 bits, so a capture of the loopback says exactly
        // what happened to each one: dropped, repeated, reordered, or
        // byte-shifted. A sine cannot distinguish those; this can.
        //
        // Left channel counts up, right counts the same value negated, so
        // a channel swap is visible too.
        for (unsigned f = 0; f < frames; f++) {
            const uint32_t idx = rampCounter_ & 0x7fffff;  // 23 bits
            const float v = static_cast<float>(idx) / 8388608.0f;  // 0 .. ~1
            for (unsigned p = 0; p < outPairs; p++) {
                out[f * outChannels + p * 2] = v;
                out[f * outChannels + p * 2 + 1] = -v;
            }
            rampCounter_++;
        }
    }

    // Set recorder (T-075): copies the chosen input pair (raw, as it comes
    // off the interface) or pair 0 of what is about to go out (the internal
    // mixer's master) into its ring. One atomic load while not recording.
    recorder_.tap(in, inChannels, out, outChannels, frames);
}

// Internal-mixer render (T-041). Timecode decoding is the same as the
// separate-outputs path; only where the decks' audio goes differs: each
// deck renders into its own block and the mixer sums them into master/cue.
void Engine::processMixed(const float* in, unsigned inChannels, float* out, unsigned outChannels,
                          unsigned frames) {
    const unsigned inPairs = inChannels / 2;
    const float* blocks[kMaxDecks] = {nullptr, nullptr, nullptr, nullptr};

    for (int d = 0; d < numDecks_; d++) {
        if (in && inPairs > 0) {
            const unsigned pair = static_cast<unsigned>(inputPair_[d]);
            if (pair < inPairs) {
                const unsigned lo = inputSwap_[d] ? 1 : 0;
                const unsigned hi = inputSwap_[d] ? 0 : 1;
                const float g = inputGain_[d];
                for (unsigned f = 0; f < frames; f++) {
                    deckIn_[f * 2] = in[f * inChannels + pair * 2 + lo] * g;
                    deckIn_[f * 2 + 1] = in[f * inChannels + pair * 2 + hi] * g;
                }
                timecoders_[d].submit(deckIn_.data(), frames);
            }
        }

        float* block = mixIn_.data() + static_cast<size_t>(d) * 8192 * 2;
        decks_[d].collect(block, frames);
        blocks[d] = block;
    }

    mixer_.process(blocks, numDecks_, frames, out, outChannels);
}

void Engine::startCapture(int pair, double seconds) {
    std::lock_guard<std::mutex> lk(capMutex_);
    // Allocated once at the largest size and never resized: the audio
    // thread may be inside its copy loop at any moment.
    if (capture_.empty()) capture_.assign(kCaptureFloats, 0.0f);
    capturePair_.store(-1, std::memory_order_release);
    size_t frames = static_cast<size_t>(seconds * sampleRate_);
    if (frames * 2 > kCaptureFloats) frames = kCaptureFloats / 2;
    capLimit_.store(frames * 2, std::memory_order_relaxed);
    captureFill_.store(0, std::memory_order_relaxed);
    captureReady_.store(false);
    capturePair_.store(pair, std::memory_order_release);
    LOGI("capture: pair %d, %zu frames", pair, frames);
}

bool Engine::writeCapture(const std::string& path) {
    const size_t fillN = captureFill_.load(std::memory_order_relaxed);
    if (fillN == 0) return false;
    FILE* fp = fopen(path.c_str(), "wb");
    if (!fp) return false;
    const size_t n = fwrite(capture_.data(), sizeof(float), fillN, fp);
    fclose(fp);
    LOGI("capture: wrote %zu floats to %s", n, path.c_str());
    capturePair_.store(-1, std::memory_order_release);
    return n == fillN;
}

}  // namespace tt
