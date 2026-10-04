// TurnTablet - decoded audio backing store.
//
// Tracks are decoded once (by MediaCodec on the Java side) into a flat
// interleaved 16-bit stereo PCM cache file. We mmap that file so a needle
// drop anywhere in a 10 minute track is a page fault, not a decode, and
// so several loaded decks cost address space rather than heap.

#pragma once

#include <atomic>
#include <cstdint>
#include <cstddef>
#include <string>

namespace tt {

class Track {
public:
    ~Track();

    // Maps the PCM cache file. Returns false if it cannot be opened.
    bool open(const std::string& path, unsigned rate);
    void close();

    bool valid() const { return data_ != nullptr; }
    unsigned rate() const { return rate_; }
    // Length in frames (a frame is one stereo sample pair).
    int64_t frames() const { return frames_; }
    double duration() const { return rate_ ? double(frames_) / rate_ : 0.0; }

    // Returns a pointer to the interleaved stereo pair at `frame`, or
    // nullptr when out of range. Callers must bounds-check via frames().
    const int16_t* at(int64_t frame) const {
        if (frame < 0 || frame >= frames_) return nullptr;
        return data_ + frame * 2;
    }

private:
    int16_t* data_ = nullptr;
    size_t mapLen_ = 0;
    int64_t frames_ = 0;
    unsigned rate_ = 44100;
    int fd_ = -1;
};

}  // namespace tt
