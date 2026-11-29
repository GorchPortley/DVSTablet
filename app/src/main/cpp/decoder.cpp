#include "decoder.h"

#include <cstring>
#include <vector>

#ifndef _WIN32
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>
#endif

// dr_libs by David Reid: public domain / MIT-0, see the headers. Only the
// memory APIs are used, so stdio and the Ogg-FLAC container are left out.
#define DR_MP3_IMPLEMENTATION
#define DR_MP3_NO_STDIO
#define DR_FLAC_IMPLEMENTATION
#define DR_FLAC_NO_STDIO
#define DR_FLAC_NO_OGG
#if defined(__clang__)
#pragma clang diagnostic push
#pragma clang diagnostic ignored "-Wunused-function"
#pragma clang diagnostic ignored "-Wunused-variable"
#pragma clang diagnostic ignored "-Wunused-but-set-variable"
#endif
#include "third_party/dr_flac.h"
#include "third_party/dr_mp3.h"
#if defined(__clang__)
#pragma clang diagnostic pop
#endif

namespace tt {
namespace {

constexpr size_t kChunkFrames = 8192;

// What Android's software MP3 decoder drops from the start of a stream that
// carries no LAME delay information. See alignMp3().
constexpr unsigned kMp3DecoderDelay = 529;

enum class Kind { Unknown, Mp3, Flac };

// Skips an ID3v2 tag, which may sit in front of either format.
size_t id3v2Size(const uint8_t* d, size_t n) {
    if (n < 10 || d[0] != 'I' || d[1] != 'D' || d[2] != '3') return 0;
    size_t size = (static_cast<size_t>(d[6] & 0x7f) << 21) | (static_cast<size_t>(d[7] & 0x7f) << 14) |
                  (static_cast<size_t>(d[8] & 0x7f) << 7) | static_cast<size_t>(d[9] & 0x7f);
    size += 10;
    if (d[5] & 0x10) size += 10;  // footer
    return size <= n ? size : 0;
}

Kind sniff(const uint8_t* d, size_t n) {
    size_t at = id3v2Size(d, n);
    // Some taggers leave zero padding after the tag.
    while (at < n && at < (1u << 20) && d[at] == 0) ++at;
    if (at + 4 > n) return Kind::Unknown;
    if (std::memcmp(d + at, "fLaC", 4) == 0) return Kind::Flac;
    // MPEG audio frame sync with a real layer. Layer bits 00 are reserved -
    // and are what an ADTS AAC stream has there, which must not come here.
    if (d[at] == 0xff && (d[at + 1] & 0xe0) == 0xe0 && (d[at + 1] & 0x06) != 0) return Kind::Mp3;
    return Kind::Unknown;
}

// Writes `frames` frames of `channels`-channel audio as stereo. Mono is
// doubled; anything past the second channel is dropped, as the platform path
// does - DJ material is stereo and folding channels in changes levels.
bool writeStereo(FILE* out, const int16_t* pcm, size_t frames, unsigned channels,
                 std::vector<int16_t>& scratch) {
    if (frames == 0) return true;
    if (channels == 2) return fwrite(pcm, 4, frames, out) == frames;
    scratch.resize(frames * 2);
    for (size_t i = 0; i < frames; ++i) {
        const int16_t l = pcm[i * channels];
        scratch[i * 2] = l;
        scratch[i * 2 + 1] = channels == 1 ? l : pcm[i * channels + 1];
    }
    return fwrite(scratch.data(), 4, frames, out) == frames;
}

// Makes the output start on the same sample the platform decoder's does, so
// that cue points and beat grids stored against a track decoded before this
// existed still land where they were set.
//
// Android skips the Xing/Info frame, drops its decoder's 529-sample delay,
// and trims the encoder delay the LAME tag declares. dr_mp3 does all three
// when there is a LAME tag (it reports delay + 529). With no LAME tag it
// trims nothing, where Android still drops the 529.
void alignMp3(drmp3* mp3) {
    if (mp3->delayInPCMFrames == 0) mp3->delayInPCMFrames = kMp3DecoderDelay;
}

DecodeResult decodeMp3(const uint8_t* data, size_t size, FILE* out, DecodeInfo* info,
                       const DecodeProgress& progress) {
    drmp3 mp3;
    if (!drmp3_init_memory(&mp3, data, size, nullptr)) return DecodeResult::Unsupported;
    alignMp3(&mp3);
    const unsigned channels = mp3.channels;
    if (channels == 0 || mp3.sampleRate == 0) {
        drmp3_uninit(&mp3);
        return DecodeResult::Unsupported;
    }
    std::vector<int16_t> buf(kChunkFrames * channels);
    std::vector<int16_t> scratch;
    uint64_t frames = 0;
    int lastPct = -1;
    DecodeResult result = DecodeResult::Ok;
    for (;;) {
        const drmp3_uint64 got = drmp3_read_pcm_frames_s16(&mp3, kChunkFrames, buf.data());
        if (got == 0) break;
        if (!writeStereo(out, buf.data(), static_cast<size_t>(got), channels, scratch)) {
            result = DecodeResult::Failed;
            break;
        }
        frames += got;
        // No frame count without a second pass over the file, so progress
        // goes by how far through the bytes the decoder has read.
        const int pct = static_cast<int>(mp3.memory.currentReadPos * 100 / (size ? size : 1));
        if (pct != lastPct) {
            lastPct = pct;
            if (progress && progress(pct)) {
                result = DecodeResult::Cancelled;
                break;
            }
        }
    }
    info->rate = mp3.sampleRate;
    info->frames = frames;
    drmp3_uninit(&mp3);
    if (result == DecodeResult::Ok && frames == 0) return DecodeResult::Unsupported;
    return result;
}

DecodeResult decodeFlac(const uint8_t* data, size_t size, FILE* out, DecodeInfo* info,
                        const DecodeProgress& progress) {
    drflac* flac = drflac_open_memory(data, size, nullptr);
    if (!flac) return DecodeResult::Unsupported;
    const unsigned channels = flac->channels;
    const uint64_t total = flac->totalPCMFrameCount;
    std::vector<int16_t> buf(kChunkFrames * channels);
    std::vector<int16_t> scratch;
    uint64_t frames = 0;
    int lastPct = -1;
    DecodeResult result = DecodeResult::Ok;
    for (;;) {
        const drflac_uint64 got = drflac_read_pcm_frames_s16(flac, kChunkFrames, buf.data());
        if (got == 0) break;
        if (!writeStereo(out, buf.data(), static_cast<size_t>(got), channels, scratch)) {
            result = DecodeResult::Failed;
            break;
        }
        frames += got;
        const int pct = total ? static_cast<int>(frames * 100 / total) : 0;
        if (pct != lastPct) {
            lastPct = pct;
            if (progress && progress(pct)) {
                result = DecodeResult::Cancelled;
                break;
            }
        }
    }
    info->rate = flac->sampleRate;
    info->frames = frames;
    drflac_close(flac);
    if (result == DecodeResult::Ok && frames == 0) return DecodeResult::Unsupported;
    return result;
}

}  // namespace

DecodeResult decodeMemoryToPcm(const uint8_t* data, size_t size, FILE* out, DecodeInfo* info,
                               const DecodeProgress& progress) {
    switch (sniff(data, size)) {
        case Kind::Mp3: return decodeMp3(data, size, out, info, progress);
        case Kind::Flac: return decodeFlac(data, size, out, info, progress);
        default: return DecodeResult::Unsupported;
    }
}

#ifndef _WIN32
DecodeResult decodeFdToPcm(int fd, const char* destPath, DecodeInfo* info,
                           const DecodeProgress& progress) {
    struct stat st {};
    if (fstat(fd, &st) != 0 || !S_ISREG(st.st_mode) || st.st_size < 16) {
        return DecodeResult::Unsupported;
    }
    const size_t size = static_cast<size_t>(st.st_size);
    // A file that will not map (a document provider that only streams, or no
    // address space left for a very long mix in a 32-bit process) is not an
    // error: the platform decoder reads it sequentially instead.
    void* map = mmap(nullptr, size, PROT_READ, MAP_PRIVATE, fd, 0);
    if (map == MAP_FAILED) return DecodeResult::Unsupported;
    madvise(map, size, MADV_SEQUENTIAL);

    const auto* data = static_cast<const uint8_t*>(map);
    DecodeResult result = DecodeResult::Unsupported;
    // Sniff before creating the output, so an unsupported file leaves nothing behind.
    if (sniff(data, size) != Kind::Unknown) {
        FILE* out = fopen(destPath, "wb");
        if (!out) {
            result = DecodeResult::Failed;
        } else {
            setvbuf(out, nullptr, _IOFBF, 1 << 18);
            result = decodeMemoryToPcm(data, size, out, info, progress);
            if (fclose(out) != 0 && result == DecodeResult::Ok) result = DecodeResult::Failed;
            if (result != DecodeResult::Ok) remove(destPath);
        }
    }
    munmap(map, size);
    return result;
}
#endif

}  // namespace tt
