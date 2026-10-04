// TurnTablet - audio device abstraction.
//
// DVS needs a device that captures the timecode coming off the decks and
// plays the decoded tracks back out, ideally in one clock domain. Two
// backends implement this:
//
//   AAudioDevice - Android's own audio stack. Works with the built-in
//                  output and with any USB Audio Class compliant
//                  interface Android already recognises.
//   CaiaqDevice  - a userspace driver for Native Instruments' "caiaq"
//                  hardware (Audio 8 DJ and friends), which Android does
//                  not recognise on its own.

#pragma once

#include <cstddef>

namespace tt {

// Called from the realtime audio thread. Must not allocate or block.
class AudioCallback {
public:
    virtual ~AudioCallback() = default;
    // `in` is interleaved with `inChannels` channels, or null if the
    // device has no capture side. `out` is interleaved and must be filled.
    virtual void process(const float* in, unsigned inChannels, float* out,
                         unsigned outChannels, unsigned frames) = 0;
};

class AudioDevice {
public:
    virtual ~AudioDevice() = default;

    virtual bool start(AudioCallback* cb) = 0;
    virtual void stop() = 0;
    virtual bool running() const = 0;

    virtual unsigned sampleRate() const = 0;
    virtual unsigned inputChannels() const = 0;
    virtual unsigned outputChannels() const = 0;

    // Human-readable, for the audio setup screen.
    virtual const char* name() const = 0;
    // Last error, or empty. Useful because USB failures are common and
    // the user needs to know which one they hit.
    virtual const char* lastError() const = 0;
};

}  // namespace tt
