// In-process MP3 and FLAC decoding straight to the PCM cache format.
//
// Android's MediaExtractor/MediaCodec pair costs a few cross-process hops per
// compressed frame, which on the tablet held decoding to roughly 12-25x real
// time: 20-70 s to load a track. Decoding here is a plain loop over the file
// and runs at several hundred times real time. Never called from the audio
// thread - this is the load path only.
#pragma once

#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <functional>

namespace tt {

struct DecodeInfo {
    unsigned rate = 0;       // the file's own sample rate
    uint64_t frames = 0;     // stereo frames written
};

enum class DecodeResult {
    Ok = 0,
    Unsupported = 1,  // not an MP3 or FLAC we recognise: use the platform decoder
    Failed = 2,       // recognised, but could not be decoded or written
    Cancelled = 3,
};

// Called with 0..100; return true to abandon the decode.
using DecodeProgress = std::function<bool(int)>;

// Decodes a whole file held in memory to interleaved stereo 16-bit LE.
DecodeResult decodeMemoryToPcm(const uint8_t* data, size_t size, FILE* out, DecodeInfo* info,
                               const DecodeProgress& progress);

// Maps the file behind `fd` (not closed) and decodes it to `destPath`.
DecodeResult decodeFdToPcm(int fd, const char* destPath, DecodeInfo* info,
                           const DecodeProgress& progress);

}  // namespace tt
