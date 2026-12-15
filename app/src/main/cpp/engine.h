// TurnTablet - engine.
//
// Owns the decks, their timecode decoders and the audio device, and does
// the channel routing between them. In the default "Separate outputs" mode
// there is deliberately no mixer: each deck goes straight out of its own
// stereo pair on the interface so the hardware mixer stays in charge, which
// is the whole point of using a multi-output DJ interface. The optional
// "Internal mixer" mode (mixer.h) is only for controllers with no hardware
// mixer; with it off, render is exactly the separate-outputs path.

#pragma once

#include <atomic>
#include <map>
#include <mutex>
#include <memory>
#include <string>
#include <vector>

#include "audio_io.h"
#include "mixer.h"
#include "player.h"
#include "recorder.h"
#include "timecode.h"
#include "track.h"

namespace tt {

class Engine : public AudioCallback {
public:
    static constexpr int kMaxDecks = 4;

    Engine();
    ~Engine() override;

    void init(unsigned sampleRate, int numDecks);

    // AudioCallback, called on the realtime thread.
    void process(const float* in, unsigned inChannels, float* out, unsigned outChannels,
                 unsigned frames) override;

    // Device lifecycle. Takes ownership.
    bool startDevice(std::unique_ptr<AudioDevice> dev);
    void stopDevice();
    AudioDevice* device() { return device_.get(); }
    // Why the last startDevice() failed; outlives the destroyed device.
    const std::string& lastStartError() const { return lastStartError_; }

    Player& deck(int i) { return decks_[clampDeck(i)]; }
    Timecoder& timecoder(int i) { return timecoders_[clampDeck(i)]; }

    // Loads a decoded PCM cache file onto a deck.
    bool loadTrack(int deck, const std::string& pcmPath, unsigned rate);
    void unloadTrack(int deck);

    // ---- preview (PFL) --------------------------------------------------
    //
    // A third player that auditions a library track on its own output pair,
    // for pre-listening on a spare mixer channel without disturbing either
    // deck. There is no record driving it, so it is always Internal and has
    // its own transport.
    Player& preview() { return preview_; }
    bool loadPreview(const std::string& pcmPath, unsigned rate);
    void unloadPreview();

    /** Output pair the preview is summed into; -1 routes it nowhere. */
    void setPreviewPair(int pair) { previewPair_ = pair; }
    int previewPair() const { return previewPair_; }

    // Which stereo pair on the interface each deck listens to and speaks on.
    void setInputPair(int deck, int pair) { inputPair_[clampDeck(deck)] = pair; }
    void setOutputPair(int deck, int pair) { outputPair_[clampDeck(deck)] = pair; }
    int inputPair(int deck) const { return inputPair_[clampDeck(deck)]; }
    int outputPair(int deck) const { return outputPair_[clampDeck(deck)]; }

    // Swaps the two timecode channels before decoding. The quadrature
    // phase between them is what tells the decoder which way the record
    // is turning, so if the cartridge, cabling or interface presents them
    // the other way round the deck plays backwards. This is wiring
    // dependent, hence a setting rather than something we can infer.
    // Input trim applied to the timecode pair before decoding, as a
    // linear factor. The decoder adapts to any level, but a weak signal
    // carries proportionally more noise into the pitch estimate, and the
    // Audio 8 DJ has no input gain of its own - so this is the only place
    // a quiet cartridge can be brought up.
    void setInputGain(int deck, float gain) {
        inputGain_[clampDeck(deck)] = (gain < 0.05f) ? 0.05f : (gain > 64.0f ? 64.0f : gain);
    }
    float inputGain(int deck) const { return inputGain_[clampDeck(deck)]; }

    void setInputSwap(int deck, bool swap) { inputSwap_[clampDeck(deck)] = swap; }
    bool inputSwap(int deck) const { return inputSwap_[clampDeck(deck)]; }

    // Emits a steady sine on every output pair instead of the decks.
    // Purely a diagnostic: it bypasses the library, decoder and player, so
    // if this tone is clean the audio path out of the interface is good
    // and any noise is coming from further up the chain.
    void setTestTone(bool on, double hz) {
        testToneHz_ = hz;
        testTone_ = on;
    }
    bool testTone() const { return testTone_; }

    // Selects the control record format for every deck. Building the
    // lookup table takes a moment, so call this off the audio thread.
    bool setTimecodeFormat(const std::string& name, bool phono);
    std::string timecodeFormat() const { return formatName_; }

    unsigned sampleRate() const { return sampleRate_; }
    int numDecks() const { return numDecks_; }

    // Records a raw input pair straight to memory so it can be written
    // out and analysed off-device. With an output looped back into an
    // input this is the only way to actually see what the interface is
    // emitting, rather than inferring it from counters.
    void startCapture(int pair, double seconds);
    bool captureReady() const { return captureReady_.load(); }
    // Writes the captured frames as 32-bit float stereo. Call off the
    // audio thread.
    bool writeCapture(const std::string& path);

    // ---- internal mixer (T-041) ------------------------------------------
    //
    // Off (the default) is the separate-outputs DVS path, untouched. On,
    // the decks are summed by mixer_ into a master on pair 0 and a cue bus
    // on pair 1; the per-deck output pairs are ignored.
    void setMixerEnabled(bool on) { mixerOn_.store(on, std::memory_order_relaxed); }
    bool mixerEnabled() const { return mixerOn_.load(std::memory_order_relaxed); }
    Mixer& mixer() { return mixer_; }

    // ---- set recorder (T-075) --------------------------------------------
    // Tapped at the end of process(): an input pair, or pair 0 of the output
    // (the internal mixer's master). Off by default; off costs one atomic load.
    Recorder& recorder() { return recorder_; }

private:
    // Mixer-mode render of the decks; process() only calls it when on.
    void processMixed(const float* in, unsigned inChannels, float* out, unsigned outChannels,
                      unsigned frames);

    int clampDeck(int i) const { return (i < 0) ? 0 : (i >= kMaxDecks ? kMaxDecks - 1 : i); }

    unsigned sampleRate_ = 44100;
    int numDecks_ = 2;

    Player decks_[kMaxDecks];
    Timecoder timecoders_[kMaxDecks];
    std::unique_ptr<Track> tracks_[kMaxDecks];

    Player preview_;
    std::unique_ptr<Track> previewTrack_;
    int previewPair_ = -1;

    int inputPair_[kMaxDecks] = {0, 1, 2, 3};
    int outputPair_[kMaxDecks] = {0, 1, 2, 3};
    bool inputSwap_[kMaxDecks] = {false, false, false, false};
    float inputGain_[kMaxDecks] = {1.0f, 1.0f, 1.0f, 1.0f};

    bool testTone_ = false;
    double testToneHz_ = 440.0;
    double testPhase_ = 0.0;
    uint32_t rampCounter_ = 0;

    // Loopback capture. The buffer is preallocated so the audio thread
    // only ever memcpys into it.
    // Fixed capacity: 16 s of stereo at 96 kHz. Never reallocated.
    static constexpr size_t kCaptureFloats = 96000u * 16u * 2u;
    std::vector<float> capture_;
    std::atomic<size_t> captureFill_{0};
    std::atomic<size_t> capLimit_{0};
    std::atomic<int> capturePair_{-1};
    std::mutex capMutex_;
    std::atomic<bool> captureReady_{false};

    // LUTs are never freed while the Engine lives: a timecoder on the audio
    // thread may still point at the previous one.
    TimecodeLut* lutFor(const TimecodeDef* def);
    std::map<const TimecodeDef*, std::unique_ptr<TimecodeLut>> luts_;
    struct PendingTc {
        const TimecodeDef* def;
        TimecodeLut* lut;
        bool phono;
    };
    PendingTc pendingTc_{};
    std::atomic<bool> tcPending_{false};
    std::mutex tcMutex_;
    std::string formatName_ = "serato_2a";
    bool phono_ = false;

    std::unique_ptr<AudioDevice> device_;
    std::string lastStartError_;

    // Scratch buffers sized at init; never resized on the audio thread.
    std::vector<float> deckIn_, deckOut_;

    // Internal mixer. mixIn_ holds one block per deck, sized at init.
    Mixer mixer_;
    std::atomic<bool> mixerOn_{false};
    std::vector<float> mixIn_;

    Recorder recorder_;
};

}  // namespace tt
