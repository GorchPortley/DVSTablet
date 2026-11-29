// TurnTablet - internal mixer (T-041).
//
// Only used in the "Internal mixer" output mode, for a controller with no
// hardware mixer (DDJ-FLX4 and friends). In the default "Separate outputs"
// mode the engine never calls into this file: each deck goes out of its own
// stereo pair to the hardware mixer, exactly as before.
//
// Threading: every set...() is called from UI/JNI threads. They update the
// parameters under a mutex that only those threads take, compute the gains
// and EQ coefficients there, and publish one Snapshot through a seqlock.
// process() runs on the audio thread: it tries once per block to copy the
// latest snapshot (never waits, never loops) and ramps from the previous
// block's values to it across the block, so nothing zippers. No allocation,
// locks, logging or JNI on that path (CLAUDE.md rule 1).

#pragma once

#include <atomic>
#include <cstdint>
#include <mutex>
#include <vector>

namespace tt {

struct Biquad {
    float b0 = 1.0f, b1 = 0.0f, b2 = 0.0f, a1 = 0.0f, a2 = 0.0f;
};

class Mixer {
public:
    static constexpr int kChannels = 4;
    static constexpr int kBands = 3;  // 0 low, 1 mid, 2 high
    static constexpr unsigned kMaxFrames = 8192;

    // Crossfader assignment per channel.
    static constexpr int kAssignThru = 0;
    static constexpr int kAssignA = 1;
    static constexpr int kAssignB = 2;

    // EQ corner frequencies.
    static constexpr double kLowShelfHz = 100.0;
    static constexpr double kMidPeakHz = 1000.0;
    static constexpr double kMidQ = 0.7;
    static constexpr double kHighShelfHz = 10000.0;
    // EQ knob range: 0.5 is flat, 1.0 is +6 dB, the bottom of the travel
    // is the kill floor.
    static constexpr double kEqMaxDb = 6.0;
    static constexpr double kEqKillDb = -40.0;

    // Off the audio thread only: sizes the scratch buses and recomputes the
    // coefficients for this rate. Resets the filter state.
    void init(unsigned sampleRate);

    // ---- parameters (UI/JNI threads) ------------------------------------
    void setTrim(int ch, float gain);          // linear
    void setEq(int ch, int band, float knob);  // 0..1, 0.5 flat
    void setFader(int ch, float pos);          // 0..1
    void setCue(int ch, bool on);              // PFL
    void setAssign(int ch, int assign);        // kAssign*
    void setCrossfader(float x);               // 0 = A side, 1 = B side
    void setCrossfaderCurve(float c);          // 0 smooth .. 1 sharp cut
    void setChannelCurve(float c);             // 0 smooth .. 1 sharp
    void setMaster(float gain);                // linear
    void setCueMix(float m);                   // 0 cue only .. 1 master only
    void setCueLevel(float gain);              // linear

    // ---- audio thread ---------------------------------------------------
    // `ch[i]` is channel i's interleaved stereo block. Writes the master to
    // output pair 0 and, if there is a second pair, the cue bus to pair 1.
    // `out` must already be zeroed (the engine does that).
    void process(const float* const* ch, int numCh, unsigned frames, float* out,
                 unsigned outChannels);

    // Peak levels since the last call: kChannels channel sends, then
    // master, then cue. Fills up to `n` values and resets them.
    void takePeaks(float* dst, int n);

    // ---- pure helpers (also used by the host unit test) ------------------
    static float faderGain(float pos, float curve);
    // side 0 = A, 1 = B.
    static float crossfaderGain(float x, float curve, int side);
    static double eqKnobToDb(float knob);
    static Biquad lowShelf(double fs, double f0, double db);
    static Biquad highShelf(double fs, double f0, double db);
    static Biquad peaking(double fs, double f0, double q, double db);
    // |H(e^jw)| at frequency f, linear.
    static double magnitude(const Biquad& b, double f, double fs);
    // Never exceeds +-1; transparent below the knee.
    static float softClip(float x);

private:
    struct Params {
        float trim[kChannels] = {1, 1, 1, 1};
        float eq[kChannels][kBands] = {{0.5f, 0.5f, 0.5f}, {0.5f, 0.5f, 0.5f},
                                       {0.5f, 0.5f, 0.5f}, {0.5f, 0.5f, 0.5f}};
        float fader[kChannels] = {1, 1, 1, 1};
        bool cue[kChannels] = {false, false, false, false};
        int assign[kChannels] = {0, 0, 0, 0};
        float xfader = 0.5f;
        float xfCurve = 0.0f;
        float chCurve = 0.0f;
        float master = 1.0f;
        float cueMix = 0.0f;
        float cueLevel = 1.0f;
    };

    // Everything the audio thread needs, already computed.
    struct Snapshot {
        Biquad eq[kChannels][kBands];
        float send[kChannels] = {1, 1, 1, 1};  // to master: trim * fader * xfader
        float pfl[kChannels] = {0, 0, 0, 0};   // to cue: trim if cue is on
        float master = 1.0f;
        float cueMix = 0.0f;
        float cueLevel = 1.0f;
    };

    static int clampCh(int c) { return c < 0 ? 0 : (c >= kChannels ? kChannels - 1 : c); }

    // Rebuilds the snapshot from params_ and publishes it. Caller holds uiMutex_.
    void publishLocked();

    unsigned sampleRate_ = 48000;

    std::mutex uiMutex_;  // never taken by process()
    Params params_;

    // Seqlock-published snapshot: odd sequence means a write is in progress.
    Snapshot shared_;
    std::atomic<uint32_t> seq_{0};

    // Audio-thread state.
    uint32_t lastSeq_ = 0xffffffffu;
    Snapshot staging_, target_, cur_;
    float z_[kChannels][kBands][2][2] = {};  // [ch][band][L/R][state]
    std::vector<float> masterBus_, cueBus_;
    std::atomic<float> peak_[kChannels + 2] = {};
};

}  // namespace tt
