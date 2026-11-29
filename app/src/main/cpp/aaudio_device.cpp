#include "aaudio_device.h"

#include <android/log.h>

#include <algorithm>
#include <cstring>

#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "TurnTablet", __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "TurnTablet", __VA_ARGS__)

namespace tt {

AAudioDevice::AAudioDevice(int32_t outputDeviceId, int32_t inputDeviceId, unsigned sampleRate)
    : outputDeviceId_(outputDeviceId), inputDeviceId_(inputDeviceId), sampleRate_(sampleRate) {
    // Enough for ~250ms of stereo at 48k, rounded to a power of two so the
    // ring index can be masked rather than divided.
    size_t frames = 16384;
    ring_.assign(frames * 2, 0.0f);
    ringMask_ = frames * 2 - 1;
}

AAudioDevice::~AAudioDevice() { stop(); }

bool AAudioDevice::openOutput() {
    AAudioStreamBuilder* b = nullptr;
    if (AAudio_createStreamBuilder(&b) != AAUDIO_OK) {
        error_ = "could not create stream builder";
        return false;
    }

    AAudioStreamBuilder_setDirection(b, AAUDIO_DIRECTION_OUTPUT);
    AAudioStreamBuilder_setFormat(b, AAUDIO_FORMAT_PCM_FLOAT);
    AAudioStreamBuilder_setChannelCount(b, 2);
    AAudioStreamBuilder_setSampleRate(b, static_cast<int32_t>(sampleRate_));
    AAudioStreamBuilder_setPerformanceMode(b, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setSharingMode(b, AAUDIO_SHARING_MODE_EXCLUSIVE);
    AAudioStreamBuilder_setUsage(b, AAUDIO_USAGE_MEDIA);
    if (outputDeviceId_ > 0) AAudioStreamBuilder_setDeviceId(b, outputDeviceId_);
    AAudioStreamBuilder_setDataCallback(b, outputCallback, this);
    AAudioStreamBuilder_setErrorCallback(b, errorCallback, this);

    aaudio_result_t r = AAudioStreamBuilder_openStream(b, &out_);
    if (r != AAUDIO_OK) {
        // Exclusive mode is not always available; shared still works.
        AAudioStreamBuilder_setSharingMode(b, AAUDIO_SHARING_MODE_SHARED);
        r = AAudioStreamBuilder_openStream(b, &out_);
    }
    AAudioStreamBuilder_delete(b);

    if (r != AAUDIO_OK) {
        error_ = std::string("output open failed: ") + AAudio_convertResultToText(r);
        return false;
    }

    sampleRate_ = static_cast<unsigned>(AAudioStream_getSampleRate(out_));

    // A small burst count keeps latency down; too small and we glitch.
    const int32_t burst = AAudioStream_getFramesPerBurst(out_);
    AAudioStream_setBufferSizeInFrames(out_, burst * 2);
    return true;
}

bool AAudioDevice::openInput() {
    if (inputDeviceId_ < 0) return true;  // output-only is a valid setup

    AAudioStreamBuilder* b = nullptr;
    if (AAudio_createStreamBuilder(&b) != AAUDIO_OK) {
        error_ = "could not create input stream builder";
        return false;
    }

    AAudioStreamBuilder_setDirection(b, AAUDIO_DIRECTION_INPUT);
    AAudioStreamBuilder_setFormat(b, AAUDIO_FORMAT_PCM_FLOAT);
    AAudioStreamBuilder_setChannelCount(b, 2);
    AAudioStreamBuilder_setSampleRate(b, static_cast<int32_t>(sampleRate_));
    AAudioStreamBuilder_setPerformanceMode(b, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    // Timecode is a signal, not speech: any processing would destroy it.
    AAudioStreamBuilder_setInputPreset(b, AAUDIO_INPUT_PRESET_UNPROCESSED);
    if (inputDeviceId_ > 0) AAudioStreamBuilder_setDeviceId(b, inputDeviceId_);
    AAudioStreamBuilder_setDataCallback(b, inputCallback, this);
    AAudioStreamBuilder_setErrorCallback(b, errorCallback, this);

    const aaudio_result_t r = AAudioStreamBuilder_openStream(b, &in_);
    AAudioStreamBuilder_delete(b);

    if (r != AAUDIO_OK) {
        error_ = std::string("input open failed: ") + AAudio_convertResultToText(r);
        return false;
    }
    return true;
}

bool AAudioDevice::start(AudioCallback* cb) {
    if (running_.load()) return true;
    cb_ = cb;
    error_.clear();
    disconnected_.store(false);

    if (!openOutput()) return false;
    // Size the staging buffer here so onOutput never allocates.
    scratch_.assign(static_cast<size_t>(AAudioStream_getBufferCapacityInFrames(out_)) * 2, 0.0f);
    if (!openInput()) {
        // Carry on without capture rather than failing outright; the user
        // still gets internal-mode playback and a clear error message.
        LOGE("input unavailable: %s", error_.c_str());
        if (in_) {
            AAudioStream_close(in_);
            in_ = nullptr;
        }
        inputDeviceId_ = -1;
    }

    ringWrite_.store(0);
    ringRead_.store(0);
    std::fill(ring_.begin(), ring_.end(), 0.0f);

    if (in_) {
        const aaudio_result_t r = AAudioStream_requestStart(in_);
        if (r != AAUDIO_OK) {
            error_ = std::string("input start failed: ") + AAudio_convertResultToText(r);
            AAudioStream_close(in_);
            in_ = nullptr;
            inputDeviceId_ = -1;
        }
    }

    const aaudio_result_t r = AAudioStream_requestStart(out_);
    if (r != AAUDIO_OK) {
        error_ = std::string("output start failed: ") + AAudio_convertResultToText(r);
        stop();
        return false;
    }

    const int32_t burst = AAudioStream_getFramesPerBurst(out_);
    latencyMs_ = 1000.0 * (AAudioStream_getBufferSizeInFrames(out_) + burst) / sampleRate_;

    name_ = inputDeviceId_ >= 0 ? "Android audio (in + out)" : "Android audio (out only)";
    running_.store(true);
    LOGI("AAudio started: %u Hz, burst %d, ~%.1f ms", sampleRate_, burst, latencyMs_);
    return true;
}

void AAudioDevice::stop() {
    running_.store(false);
    if (out_) {
        AAudioStream_requestStop(out_);
        AAudioStream_close(out_);
        out_ = nullptr;
    }
    if (in_) {
        AAudioStream_requestStop(in_);
        AAudioStream_close(in_);
        in_ = nullptr;
    }
}

aaudio_data_callback_result_t AAudioDevice::inputCallback(AAudioStream*, void* userData,
                                                          void* audioData, int32_t frames) {
    return static_cast<AAudioDevice*>(userData)->onInput(static_cast<const float*>(audioData),
                                                          frames);
}

aaudio_data_callback_result_t AAudioDevice::onInput(const float* audio, int32_t frames) {
    const size_t n = static_cast<size_t>(frames) * 2;
    size_t w = ringWrite_.load(std::memory_order_relaxed);

    for (size_t i = 0; i < n; i++) {
        ring_[(w + i) & ringMask_] = audio[i];
    }
    ringWrite_.store(w + n, std::memory_order_release);
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

void AAudioDevice::errorCallback(AAudioStream*, void* userData, aaudio_result_t) {
    static_cast<AAudioDevice*>(userData)->disconnected_.store(true);
}

aaudio_data_callback_result_t AAudioDevice::outputCallback(AAudioStream*, void* userData,
                                                            void* audioData, int32_t frames) {
    return static_cast<AAudioDevice*>(userData)->onOutput(static_cast<float*>(audioData), frames);
}

aaudio_data_callback_result_t AAudioDevice::onOutput(float* audio, int32_t frames) {
    if (!cb_) {
        std::memset(audio, 0, sizeof(float) * frames * 2);
        return AAUDIO_CALLBACK_RESULT_CONTINUE;
    }

    const size_t need = static_cast<size_t>(frames) * 2;
    if (scratch_.size() < need) {  // larger than the stream's capacity: never allocate here
        std::memset(audio, 0, sizeof(float) * need);
        return AAUDIO_CALLBACK_RESULT_CONTINUE;
    }

    const float* inPtr = nullptr;
    if (in_) {
        const size_t w = ringWrite_.load(std::memory_order_acquire);
        size_t r = ringRead_.load(std::memory_order_relaxed);

        const size_t available = w - r;
        if (available >= need) {
            // If we have drifted far ahead, skip forward rather than
            // accumulating latency on the timecode path.
            if (available > need * 4) r = w - need * 2;
            for (size_t i = 0; i < need; i++) {
                scratch_[i] = ring_[(r + i) & ringMask_];
            }
            ringRead_.store(r + need, std::memory_order_relaxed);
        } else {
            std::fill(scratch_.begin(), scratch_.begin() + need, 0.0f);
        }
        inPtr = scratch_.data();
    }

    cb_->process(inPtr, inPtr ? 2u : 0u, audio, 2u, static_cast<unsigned>(frames));
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

}  // namespace tt
