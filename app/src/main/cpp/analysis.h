// TurnTablet - offline track analysis.
//
// Runs once per track, off the audio thread, over the decoded PCM cache.
// Produces the beat grid the auto-loop and beat-jump features need, and a
// three-band waveform so the display can be coloured by frequency the way
// DJs expect (bass dark, highs bright).

#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace tt {

struct AnalysisResult {
    double bpm = 0.0;
    double firstBeat = 0.0;  // seconds to the first downbeat of the grid
    double peak = 0.0;       // linear peak, for a normalising gain
    double duration = 0.0;
    uint32_t bucketSamples = 0;
    uint32_t bucketCount = 0;
};

// Analyses the PCM at `pcmPath` (interleaved stereo int16 at `rate`) and
// writes the waveform alongside it at `waveformPath`.
// Returns false only if the PCM could not be read.
bool analyzeTrack(const std::string& pcmPath, unsigned rate, const std::string& waveformPath,
                  AnalysisResult* out);

}  // namespace tt
