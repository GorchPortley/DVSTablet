// TurnTablet - AAudio backend.
//
// Drives an output stream in low-latency mode and, when a capture device
// is selected, an input stream feeding a ring buffer that the output
// callback drains. Two independent streams do drift relative to each
// other; the ring buffer absorbs that, and the timecode tracking loop
// tolerates it because it re-syncs continuously.

#pragma once

#include <aaudio/AAudio.h>

#include <atomic>
#include <string>
#include <vector>

#include "audio_io.h"

namespace tt {

class AAudioDevice : public AudioDevice {
public:
    // Device ids come from Java's AudioManager.getDevices(); 0 means
    // "let Android choose".
    AAudioDevice(int32_t outputDeviceId, int32_t inputDeviceId, unsigned sampleRate);
    ~AAudioDevice() override;

    bool start(AudioCallback* cb) override;
    void stop() override;
    bool running() const override { return running_.load() && !disconnected_.load(); }

    unsigned sampleRate() const override { return sampleRate_; }
    unsigned inputChannels() const override { return inputDeviceId_ >= 0 ? 2u : 0u; }
    unsigned outputChannels() const override { return 2; }

    const char* name() const override { return name_.c_str(); }
    const char* lastError() const override { return error_.c_str(); }

    // Round-trip latency estimate in ms, for the UI.
    double latencyMs() const { return latencyMs_; }

private:
    static aaudio_data_callback_result_t outputCallback(AAudioStream*, void*, void*, int32_t);
    // Route change / unplug: only flags the loss; the stream is never touched here.
    static void errorCallback(AAudioStream*, void* userData, aaudio_result_t);
    static aaudio_data_callback_result_t inputCallback(AAudioStream*, void*, void*, int32_t);

    aaudio_data_callback_result_t onOutput(float* audio, int32_t frames);
    aaudio_data_callback_result_t onInput(const float* audio, int32_t frames);

    bool openOutput();
    bool openInput();

    AAudioStream* out_ = nullptr;
    AAudioStream* in_ = nullptr;

    int32_t outputDeviceId_ = 0;
    int32_t inputDeviceId_ = -1;
    unsigned sampleRate_ = 48000;

    AudioCallback* cb_ = nullptr;
    std::atomic<bool> running_{false};
    std::atomic<bool> disconnected_{false};

    // Single-producer single-consumer float ring for captured audio.
    std::vector<float> ring_;
    std::atomic<size_t> ringWrite_{0};
    std::atomic<size_t> ringRead_{0};
    size_t ringMask_ = 0;

    std::vector<float> scratch_;  // deinterleaved-free staging for input
    std::string name_ = "Android audio";
    std::string error_;
    double latencyMs_ = 0.0;
};

}  // namespace tt
