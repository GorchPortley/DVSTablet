// TurnTablet - JNI bridge.
//
// One global engine. Everything here is called from the UI thread except
// where noted; the engine's own locking keeps the audio thread safe.

#include <jni.h>
#include <unistd.h>

#include <memory>
#include <mutex>
#include <string>

#include "aaudio_device.h"
#include "analysis.h"
#include "caiaq.h"
#include "decoder.h"
#include "engine.h"
#include "pioneer_djm.h"

namespace {

tt::Engine g_engine;

std::string toStd(JNIEnv* env, jstring s) {
    if (!s) return {};
    const char* c = env->GetStringUTFChars(s, nullptr);
    std::string r = c ? c : "";
    if (c) env->ReleaseStringUTFChars(s, c);
    return r;
}

std::string g_lastError;

// Serialises device start/stop and everything that reads the device or
// g_lastError. Taken only from JNI entry points (UI / IO threads); the audio
// and USB threads never call JNI, so this is never touched on the audio path.
std::mutex g_lifecycle;

// Copies up to `max` ints out of a Java int[]; returns how many.
int copyInts(JNIEnv* env, jintArray arr, int* out, int max) {
    if (!arr) return 0;
    int n = static_cast<int>(env->GetArrayLength(arr));
    if (n > max) n = max;
    if (n > 0) env->GetIntArrayRegion(arr, 0, n, reinterpret_cast<jint*>(out));
    return n;
}

// Counters of whatever device is streaming now, for the probe report.
std::string liveDeviceReport() {
    std::lock_guard<std::mutex> lk(g_lifecycle);
    tt::AudioDevice* d = g_engine.device();
    if (auto* p = dynamic_cast<tt::PioneerDjmDevice*>(d)) return p->diagnostics();
    if (auto* c = dynamic_cast<tt::CaiaqDevice*>(d)) return c->diagnostics();
    return d ? std::string(d->name()) + " (no counters)" : "no device streaming";
}

}  // namespace

extern "C" {

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeInit(JNIEnv*, jobject,
                                                                       jint sampleRate,
                                                                       jint numDecks) {
    g_engine.init(static_cast<unsigned>(sampleRate), numDecks);
}

JNIEXPORT jint JNICALL Java_com_turntablet_dvs_NativeEngine_probe(JNIEnv*, jobject) { return 42; }

JNIEXPORT jboolean JNICALL Java_com_turntablet_dvs_NativeEngine_nativeStartAAudio(
    JNIEnv*, jobject, jint outDeviceId, jint inDeviceId, jint sampleRate) {
    std::lock_guard<std::mutex> lk(g_lifecycle);
    auto dev = std::make_unique<tt::AAudioDevice>(outDeviceId, inDeviceId,
                                                  static_cast<unsigned>(sampleRate));
    if (!g_engine.startDevice(std::move(dev))) {
        g_lastError = g_engine.lastStartError();
        return JNI_FALSE;
    }
    g_lastError.clear();
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL Java_com_turntablet_dvs_NativeEngine_nativeStartCaiaq(
    JNIEnv*, jobject, jint fd, jint sampleRate, jint productId, jint alignmentOverride,
    jint outOffsetOverride, jint outQueueDepth, jint bufferFrames, jint blockFrames) {
    std::lock_guard<std::mutex> lk(g_lifecycle);
    auto dev = std::make_unique<tt::CaiaqDevice>(fd, static_cast<unsigned>(sampleRate), productId);
    dev->setAlignmentOverride(alignmentOverride);
    dev->setOutputOffsetOverride(outOffsetOverride);
    dev->setOutputQueueDepth(outQueueDepth);
    dev->setBufferFrames(static_cast<unsigned>(bufferFrames));
    dev->setBlockFrames(static_cast<unsigned>(blockFrames));
    if (!dev->open()) {
        g_lastError = dev->lastError();
        return JNI_FALSE;
    }
    if (!g_engine.startDevice(std::move(dev))) {
        g_lastError = g_engine.lastStartError();
        return JNI_FALSE;
    }
    g_lastError.clear();
    return JNI_TRUE;
}

// Pioneer DJM mixer (T-040). The pairs are the engine's per-deck routing,
// turned into mixer routing requests at open.
JNIEXPORT jboolean JNICALL Java_com_turntablet_dvs_NativeEngine_nativeStartPioneer(
    JNIEnv* env, jobject, jint fd, jint vendorId, jint productId, jint sampleRate,
    jintArray inPairs, jintArray outPairs, jboolean lineInputs, jint bufferFrames,
    jint blockFrames) {
    int ins[4] = {0, 1, 2, 3}, outs[4] = {0, 1, 2, 3};
    const int nIn = copyInts(env, inPairs, ins, 4);
    const int nOut = copyInts(env, outPairs, outs, 4);
    std::lock_guard<std::mutex> lk(g_lifecycle);
    auto dev = std::make_unique<tt::PioneerDjmDevice>(fd, static_cast<uint16_t>(vendorId),
                                                      static_cast<uint16_t>(productId),
                                                      static_cast<unsigned>(sampleRate));
    dev->setRouting(ins, outs, nIn < nOut ? nIn : nOut, lineInputs == JNI_TRUE);
    dev->setBufferFrames(static_cast<unsigned>(bufferFrames));
    dev->setBlockFrames(static_cast<unsigned>(blockFrames));
    if (!dev->open()) {
        g_lastError = dev->lastError();
        return JNI_FALSE;
    }
    if (!g_engine.startDevice(std::move(dev))) {
        g_lastError = g_engine.lastStartError();
        return JNI_FALSE;
    }
    g_lastError.clear();
    return JNI_TRUE;
}

// Re-sends mixer routing on the live Pioneer device (T-050). EP0 control
// transfers only; the streaming thread is not involved.
JNIEXPORT jboolean JNICALL Java_com_turntablet_dvs_NativeEngine_nativePioneerReroute(
    JNIEnv* env, jobject, jintArray inPairs, jintArray outPairs, jboolean lineInputs) {
    int ins[4] = {0, 1, 2, 3}, outs[4] = {0, 1, 2, 3};
    const int nIn = copyInts(env, inPairs, ins, 4);
    const int nOut = copyInts(env, outPairs, outs, 4);
    std::lock_guard<std::mutex> lk(g_lifecycle);
    auto* djm = dynamic_cast<tt::PioneerDjmDevice*>(g_engine.device());
    if (!djm || !djm->running()) return JNI_FALSE;
    return djm->reroute(ins, outs, nIn < nOut ? nIn : nOut, lineInputs == JNI_TRUE) ? JNI_TRUE
                                                                                    : JNI_FALSE;
}

// Model name from the DJM table, or "" if this driver has no entry for it.
JNIEXPORT jstring JNICALL Java_com_turntablet_dvs_NativeEngine_nativePioneerModelName(
    JNIEnv* env, jobject, jint vendorId, jint productId) {
    const tt::djm::Model* m =
        tt::djm::findModel(static_cast<uint16_t>(vendorId), static_cast<uint16_t>(productId));
    return env->NewStringUTF(m ? m->name : "");
}

// Probe report for any USB device. Blocking (about a second when it runs a
// trial stream or samples a live one); call from a background thread. `live`
// means `fd` belongs to the device the engine is streaming from right now, so
// it is left alone and its counters are sampled one second apart instead.
JNIEXPORT jstring JNICALL Java_com_turntablet_dvs_NativeEngine_nativeUsbProbe(
    JNIEnv* env, jobject, jint fd, jint vendorId, jint productId, jboolean live,
    jintArray inPairs, jintArray outPairs, jboolean lineInputs) {
    int ins[4] = {0, 1, 2, 3}, outs[4] = {0, 1, 2, 3};
    const int nIn = copyInts(env, inPairs, ins, 4);
    const int nOut = copyInts(env, outPairs, outs, 4);
    std::string r = tt::usbProbeReport(fd, static_cast<uint16_t>(vendorId),
                                       static_cast<uint16_t>(productId), live != JNI_TRUE, ins,
                                       outs, nIn < nOut ? nIn : nOut, lineInputs == JNI_TRUE);
    if (live == JNI_TRUE) {
        r += "--- live device counters ---\n" + liveDeviceReport() + "\n";
        usleep(1000 * 1000);
        r += "--- 1 s later ---\n" + liveDeviceReport() + "\n";
    }
    return env->NewStringUTF(r.c_str());
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeStopDevice(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lk(g_lifecycle);
    g_engine.stopDevice();
}

// True while a device is attached to the engine and its stream is alive.
JNIEXPORT jboolean JNICALL Java_com_turntablet_dvs_NativeEngine_nativeDeviceRunning(JNIEnv*,
                                                                                    jobject) {
    std::lock_guard<std::mutex> lk(g_lifecycle);
    tt::AudioDevice* d = g_engine.device();
    return (d && d->running()) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL Java_com_turntablet_dvs_NativeEngine_nativeDeviceName(JNIEnv* env,
                                                                                jobject) {
    std::lock_guard<std::mutex> lk(g_lifecycle);
    tt::AudioDevice* d = g_engine.device();
    return env->NewStringUTF(d ? d->name() : "");
}

JNIEXPORT jstring JNICALL Java_com_turntablet_dvs_NativeEngine_nativeLastError(JNIEnv* env,
                                                                               jobject) {
    std::lock_guard<std::mutex> lk(g_lifecycle);
    tt::AudioDevice* d = g_engine.device();
    if (d && d->lastError() && d->lastError()[0] != '\0') {
        return env->NewStringUTF(d->lastError());
    }
    return env->NewStringUTF(g_lastError.c_str());
}

JNIEXPORT jint JNICALL Java_com_turntablet_dvs_NativeEngine_nativeSampleRate(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lk(g_lifecycle);
    return static_cast<jint>(g_engine.sampleRate());
}

JNIEXPORT jint JNICALL Java_com_turntablet_dvs_NativeEngine_nativeInputChannels(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lk(g_lifecycle);
    tt::AudioDevice* d = g_engine.device();
    return d ? static_cast<jint>(d->inputChannels()) : 0;
}

JNIEXPORT jint JNICALL Java_com_turntablet_dvs_NativeEngine_nativeOutputChannels(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lk(g_lifecycle);
    tt::AudioDevice* d = g_engine.device();
    return d ? static_cast<jint>(d->outputChannels()) : 0;
}

JNIEXPORT jboolean JNICALL Java_com_turntablet_dvs_NativeEngine_nativeSetTimecodeFormat(
    JNIEnv* env, jobject, jstring name, jboolean phono) {
    std::lock_guard<std::mutex> lk(g_lifecycle);
    return g_engine.setTimecodeFormat(toStd(env, name), phono == JNI_TRUE) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jobjectArray JNICALL
Java_com_turntablet_dvs_NativeEngine_nativeTimecodeFormats(JNIEnv* env, jobject) {
    size_t count = 0;
    const tt::TimecodeDef* defs = tt::timecodeDefs(&count);

    jclass stringClass = env->FindClass("java/lang/String");
    jobjectArray arr = env->NewObjectArray(static_cast<jsize>(count * 2), stringClass, nullptr);
    for (size_t i = 0; i < count; i++) {
        env->SetObjectArrayElement(arr, static_cast<jsize>(i * 2),
                                   env->NewStringUTF(defs[i].name));
        env->SetObjectArrayElement(arr, static_cast<jsize>(i * 2 + 1),
                                   env->NewStringUTF(defs[i].desc));
    }
    return arr;
}

JNIEXPORT jboolean JNICALL Java_com_turntablet_dvs_NativeEngine_nativeLoadTrack(JNIEnv* env,
                                                                                jobject, jint deck,
                                                                                jstring pcmPath,
                                                                                jint rate) {
    std::lock_guard<std::mutex> lk(g_lifecycle);
    return g_engine.loadTrack(deck, toStd(env, pcmPath), static_cast<unsigned>(rate)) ? JNI_TRUE
                                                                                     : JNI_FALSE;
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeUnloadTrack(JNIEnv*, jobject,
                                                                              jint deck) {
    std::lock_guard<std::mutex> lk(g_lifecycle);
    g_engine.unloadTrack(deck);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeSetMode(JNIEnv*, jobject,
                                                                          jint deck, jint mode) {
    g_engine.deck(deck).setMode(static_cast<tt::DeckMode>(mode));
}

// T-067 needle-drop cue zones, one app-wide setting applied to every deck.
JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeSetCueZones(JNIEnv*, jobject,
                                                                              jboolean on) {
    for (int i = 0; i < tt::Engine::kMaxDecks; i++) g_engine.deck(i).setCueZones(on == JNI_TRUE);
}

// T-072 hot cue quantize, one app-wide setting applied to every deck.
JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeSetQuantize(JNIEnv*, jobject,
                                                                              jboolean on) {
    for (int i = 0; i < tt::Engine::kMaxDecks; i++) g_engine.deck(i).setQuantize(on == JNI_TRUE);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeSetInternalPitch(JNIEnv*, jobject,
                                                                                   jint deck,
                                                                                   jdouble p) {
    g_engine.deck(deck).setInternalPitch(p);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeCueTo(JNIEnv*, jobject, jint deck,
                                                                        jdouble seconds) {
    g_engine.deck(deck).cueTo(seconds);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeSetCue(JNIEnv*, jobject,
                                                                         jint deck, jint index,
                                                                         jdouble seconds) {
    g_engine.deck(deck).setCuePoint(index, seconds);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeClearCue(JNIEnv*, jobject,
                                                                           jint deck, jint index) {
    g_engine.deck(deck).clearCuePoint(index);
}

JNIEXPORT jdouble JNICALL Java_com_turntablet_dvs_NativeEngine_nativeGetCue(JNIEnv*, jobject,
                                                                            jint deck,
                                                                            jint index) {
    return g_engine.deck(deck).cuePoint(index);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeJumpToCue(JNIEnv*, jobject,
                                                                            jint deck,
                                                                            jint index) {
    g_engine.deck(deck).jumpToCue(index);
}

// T-073 slip mode, per deck.
JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeSetSlip(JNIEnv*, jobject,
                                                                          jint deck, jboolean on) {
    g_engine.deck(deck).setSlip(on == JNI_TRUE);
}

// T-074 master tempo (key lock), per deck.
JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeSetKeyLock(JNIEnv*, jobject,
                                                                             jint deck,
                                                                             jboolean on) {
    g_engine.deck(deck).setKeyLock(on == JNI_TRUE);
}

// T-074 "MT quality", every deck: 0 = High (Signalsmith), 1 = Light (WSOLA).
JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeSetKeyLockQuality(JNIEnv*,
                                                                                    jobject,
                                                                                    jint quality) {
    const tt::StretchQuality q =
        quality == 1 ? tt::StretchQuality::Light : tt::StretchQuality::High;
    for (int i = 0; i < tt::Engine::kMaxDecks; i++) g_engine.deck(i).setKeyLockQuality(q);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeHoldCue(JNIEnv*, jobject,
                                                                          jint deck, jint index) {
    g_engine.deck(deck).holdCue(index);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeReleaseCue(JNIEnv*, jobject,
                                                                             jint deck,
                                                                             jint index) {
    g_engine.deck(deck).releaseCue(index);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeSetLoop(JNIEnv*, jobject,
                                                                          jint deck, jdouble in,
                                                                          jdouble out) {
    g_engine.deck(deck).setLoop(in, out);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeAutoLoop(JNIEnv*, jobject,
                                                                           jint deck,
                                                                           jdouble beats) {
    g_engine.deck(deck).autoLoop(beats);
}

JNIEXPORT jboolean JNICALL Java_com_turntablet_dvs_NativeEngine_nativeLoadPreview(
    JNIEnv* env, jobject, jstring pcmPath, jint rate) {
    std::lock_guard<std::mutex> lk(g_lifecycle);
    const char* p = env->GetStringUTFChars(pcmPath, nullptr);
    const bool ok = g_engine.loadPreview(p ? p : "", static_cast<unsigned>(rate));
    if (p) env->ReleaseStringUTFChars(pcmPath, p);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeUnloadPreview(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lk(g_lifecycle);
    g_engine.unloadPreview();
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeSetPreviewPair(JNIEnv*, jobject,
                                                                                jint pair) {
    g_engine.setPreviewPair(pair);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativePreviewPlay(JNIEnv*, jobject,
                                                                             jboolean on) {
    g_engine.preview().setPlaying(on == JNI_TRUE);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativePreviewCueTo(JNIEnv*, jobject,
                                                                              jdouble seconds) {
    g_engine.preview().cueTo(seconds);
}

// position, duration, playing, loaded
JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeGetPreviewState(
    JNIEnv* env, jobject, jdoubleArray outArr) {
    constexpr int kPreviewStateSize = 4;
    if (!outArr || env->GetArrayLength(outArr) < kPreviewStateSize) return;
    const tt::DeckState s = g_engine.preview().snapshot();
    jdouble v[kPreviewStateSize];
    v[0] = s.trackPosition;
    v[1] = s.duration;
    v[2] = s.playing ? 1.0 : 0.0;
    v[3] = s.loaded ? 1.0 : 0.0;
    env->SetDoubleArrayRegion(outArr, 0, kPreviewStateSize, v);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeSetPlaying(JNIEnv*, jobject,
                                                                            jint deck,
                                                                            jboolean on) {
    g_engine.deck(deck).setPlaying(on == JNI_TRUE);
}

JNIEXPORT jboolean JNICALL Java_com_turntablet_dvs_NativeEngine_nativeBeatJump(JNIEnv*, jobject,
                                                                              jint deck,
                                                                              jdouble beats) {
    return g_engine.deck(deck).beatJump(beats) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeClearLoop(JNIEnv*, jobject,
                                                                            jint deck) {
    g_engine.deck(deck).clearLoop();
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeSetLoopEnabled(JNIEnv*, jobject,
                                                                                 jint deck,
                                                                                 jboolean on) {
    g_engine.deck(deck).setLoopEnabled(on == JNI_TRUE);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeSetBeatGrid(JNIEnv*, jobject,
                                                                              jint deck,
                                                                              jdouble bpm,
                                                                              jdouble firstBeat) {
    g_engine.deck(deck).setBeatGrid(bpm, firstBeat);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeSetInputPair(JNIEnv*, jobject,
                                                                               jint deck,
                                                                               jint pair) {
    g_engine.setInputPair(deck, pair);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeSetOutputPair(JNIEnv*, jobject,
                                                                                jint deck,
                                                                                jint pair) {
    g_engine.setOutputPair(deck, pair);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeSetInputSwap(JNIEnv*, jobject,
                                                                               jint deck,
                                                                               jboolean swap) {
    g_engine.setInputSwap(deck, swap == JNI_TRUE);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeSetTestTone(JNIEnv*, jobject,
                                                                              jboolean on,
                                                                              jdouble hz) {
    // hz < 0 is the diagnostic sentinel for the packet-level bypass; it
    // deliberately leaves the engine running so the load stays realistic.
    if (hz < 0.0) {
        tt::g_rawTone.store(on == JNI_TRUE);
        return;
    }
    g_engine.setTestTone(on == JNI_TRUE, hz);
}

// Stream health for the setup screen. Empty when the device is not one
// we have counters for.
JNIEXPORT jstring JNICALL Java_com_turntablet_dvs_NativeEngine_nativeAudioDiagnostics(JNIEnv* env,
                                                                                      jobject) {
    std::lock_guard<std::mutex> lk(g_lifecycle);
    tt::AudioDevice* d = g_engine.device();
    if (auto* djm = dynamic_cast<tt::PioneerDjmDevice*>(d)) {
        return env->NewStringUTF(djm->diagnostics().c_str());
    }
    auto* caiaq = dynamic_cast<tt::CaiaqDevice*>(d);
    if (!caiaq) return env->NewStringUTF("");
    return env->NewStringUTF(caiaq->diagnostics().c_str());
}

// Fills a caller-supplied double[12] to avoid allocating on every UI frame.
JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeGetDeckState(JNIEnv* env, jobject,
                                                                               jint deck,
                                                                               jdoubleArray outArr) {
    // Keep this count, the array below, and NativeEngine.ST_SIZE in step.
    // Writing past the end here corrupts the stack rather than failing
    // gracefully, which is exactly how it announced itself.
    constexpr int kStateSize = 19;
    if (!outArr || env->GetArrayLength(outArr) < kStateSize) return;
    const tt::DeckState s = g_engine.deck(deck).snapshot();

    jdouble v[kStateSize];
    v[0] = s.trackPosition;
    v[1] = s.recordPosition;
    v[2] = s.pitch;
    v[3] = s.duration;
    v[4] = s.signalDb;
    v[5] = s.bpm;
    v[6] = s.locked ? 1.0 : 0.0;
    v[7] = s.loaded ? 1.0 : 0.0;
    v[8] = s.loopEnabled ? 1.0 : 0.0;
    v[9] = s.loopIn;
    v[10] = s.loopOut;
    v[11] = static_cast<double>(s.mode);
    v[12] = s.playing ? 1.0 : 0.0;
    v[13] = g_engine.deck(deck).internalPitch();
    v[14] = s.cueZones ? 1.0 : 0.0;
    v[15] = static_cast<double>(s.zoneJumps);
    v[16] = static_cast<double>(s.lastZone);
    v[17] = s.slip ? 1.0 : 0.0;
    v[18] = s.slipPosition;

    env->SetDoubleArrayRegion(outArr, 0, kStateSize, v);
}

// Copies recent stereo scope points; returns how many (x,y) pairs written.
JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeSetInputGain(JNIEnv*, jobject,
                                                                              jint deck,
                                                                              jfloat gain) {
    g_engine.setInputGain(deck, gain);
}

JNIEXPORT jint JNICALL Java_com_turntablet_dvs_NativeEngine_nativeGetScope(JNIEnv* env, jobject,
                                                                           jint deck,
                                                                           jfloatArray outArr) {
    if (!outArr) return 0;
    const jsize cap = env->GetArrayLength(outArr) / 2;
    if (cap <= 0) return 0;

    std::vector<float> tmp(static_cast<size_t>(cap) * 2, 0.0f);
    const size_t n = g_engine.timecoder(deck).copyScope(tmp.data(), static_cast<size_t>(cap));
    if (n > 0) {
        env->SetFloatArrayRegion(outArr, 0, static_cast<jsize>(n * 2), tmp.data());
    }
    return static_cast<jint>(n);
}

// Blocking; call from a background thread. Fills double[5]:
// bpm, firstBeat, peak, duration, bucketCount.
JNIEXPORT jboolean JNICALL Java_com_turntablet_dvs_NativeEngine_nativeAnalyze(
    JNIEnv* env, jobject, jstring pcmPath, jint rate, jstring waveformPath, jdoubleArray outArr) {
    tt::AnalysisResult res;
    const bool ok = tt::analyzeTrack(toStd(env, pcmPath), static_cast<unsigned>(rate),
                                     toStd(env, waveformPath), &res);
    if (ok && outArr && env->GetArrayLength(outArr) >= 5) {
        jdouble v[5] = {res.bpm, res.firstBeat, res.peak, res.duration,
                        static_cast<double>(res.bucketCount)};
        env->SetDoubleArrayRegion(outArr, 0, 5, v);
    }
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeStartCapture(JNIEnv*, jobject,
                                                                               jint pair,
                                                                               jdouble seconds) {
    g_engine.startCapture(pair, seconds);
}

JNIEXPORT jboolean JNICALL Java_com_turntablet_dvs_NativeEngine_nativeCaptureReady(JNIEnv*,
                                                                                   jobject) {
    return g_engine.captureReady() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL Java_com_turntablet_dvs_NativeEngine_nativeWriteCapture(JNIEnv* env,
                                                                                   jobject,
                                                                                   jstring path) {
    return g_engine.writeCapture(toStd(env, path)) ? JNI_TRUE : JNI_FALSE;
}

// Decodes the MP3 or FLAC behind `fd` to stereo 16-bit PCM at `destPath`.
// Blocking; call from a background thread. Returns a tt::DecodeResult as an
// int and, on success, fills long[2] with sample rate and frame count.
// `listener` may be null; its onProgress(int) returning true cancels.
JNIEXPORT jint JNICALL Java_com_turntablet_dvs_NativeEngine_nativeDecodeFile(
    JNIEnv* env, jobject, jint fd, jstring destPath, jlongArray outArr, jobject listener) {
    jmethodID onProgress = nullptr;
    if (listener) {
        jclass cls = env->GetObjectClass(listener);
        onProgress = env->GetMethodID(cls, "onProgress", "(I)Z");
        if (!onProgress) env->ExceptionClear();
    }
    tt::DecodeInfo info;
    const tt::DecodeResult r = tt::decodeFdToPcm(
        fd, toStd(env, destPath).c_str(), &info, [&](int pct) {
            if (!onProgress) return false;
            const bool stop = env->CallBooleanMethod(listener, onProgress, pct) == JNI_TRUE;
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                return true;
            }
            return stop;
        });
    if (r == tt::DecodeResult::Ok && outArr && env->GetArrayLength(outArr) >= 2) {
        jlong v[2] = {static_cast<jlong>(info.rate), static_cast<jlong>(info.frames)};
        env->SetLongArrayRegion(outArr, 0, 2, v);
    }
    return static_cast<jint>(r);
}

// ---- internal mixer (T-041) ---------------------------------------------

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeSetMixerEnabled(JNIEnv*, jobject,
                                                                                  jboolean on) {
    g_engine.setMixerEnabled(on == JNI_TRUE);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeMixerSetTrim(JNIEnv*, jobject,
                                                                               jint ch, jfloat g) {
    g_engine.mixer().setTrim(ch, g);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeMixerSetEq(JNIEnv*, jobject,
                                                                             jint ch, jint band,
                                                                             jfloat knob) {
    g_engine.mixer().setEq(ch, band, knob);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeMixerSetFader(JNIEnv*, jobject,
                                                                                jint ch, jfloat pos) {
    g_engine.mixer().setFader(ch, pos);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeMixerSetCue(JNIEnv*, jobject,
                                                                              jint ch, jboolean on) {
    g_engine.mixer().setCue(ch, on == JNI_TRUE);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeMixerSetAssign(JNIEnv*, jobject,
                                                                                 jint ch, jint a) {
    g_engine.mixer().setAssign(ch, a);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeMixerSetCrossfader(JNIEnv*,
                                                                                     jobject,
                                                                                     jfloat x) {
    g_engine.mixer().setCrossfader(x);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeMixerSetCrossfaderCurve(
    JNIEnv*, jobject, jfloat c) {
    g_engine.mixer().setCrossfaderCurve(c);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeMixerSetChannelCurve(JNIEnv*,
                                                                                       jobject,
                                                                                       jfloat c) {
    g_engine.mixer().setChannelCurve(c);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeMixerSetMaster(JNIEnv*, jobject,
                                                                                 jfloat g) {
    g_engine.mixer().setMaster(g);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeMixerSetCueMix(JNIEnv*, jobject,
                                                                                 jfloat m) {
    g_engine.mixer().setCueMix(m);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeMixerSetCueLevel(JNIEnv*,
                                                                                   jobject,
                                                                                   jfloat g) {
    g_engine.mixer().setCueLevel(g);
}

// Fills up to out.length peaks (channels 0..3, master, cue) and resets them.
JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeMixerTakePeaks(JNIEnv* env,
                                                                                 jobject,
                                                                                 jfloatArray out) {
    if (!out) return;
    float v[tt::Mixer::kChannels + 2] = {};
    const jsize len = env->GetArrayLength(out);
    const jsize n = len < tt::Mixer::kChannels + 2 ? len : tt::Mixer::kChannels + 2;
    g_engine.mixer().takePeaks(v, n);
    env->SetFloatArrayRegion(out, 0, n, v);
}

// ---- set recorder (T-075) ----------------------------------------------
// fd comes from ParcelFileDescriptor.detachFd(); native owns and closes it.

JNIEXPORT jboolean JNICALL Java_com_turntablet_dvs_NativeEngine_nativeRecordStart(JNIEnv*, jobject,
                                                                                 jint fd,
                                                                                 jint source) {
    return g_engine.recorder().start(fd, source, g_engine.sampleRate()) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeRecordNextPart(JNIEnv*, jobject,
                                                                                jint fd) {
    g_engine.recorder().supplyNextFd(fd);
}

JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeRecordStop(JNIEnv*, jobject) {
    g_engine.recorder().stop();
}

// out: state, frames written, frames dropped, free bytes, part, wantNext,
// errno, sample rate (see NativeEngine.REC_*).
JNIEXPORT void JNICALL Java_com_turntablet_dvs_NativeEngine_nativeRecordStatus(JNIEnv* env,
                                                                              jobject,
                                                                              jlongArray out) {
    if (!out) return;
    const tt::Recorder::Status s = g_engine.recorder().status();
    const jlong v[8] = {s.state,          s.framesWritten,     s.droppedFrames, s.freeBytes,
                        s.part,           s.wantNext ? 1 : 0,  s.error,         s.sampleRate};
    const jsize len = env->GetArrayLength(out);
    env->SetLongArrayRegion(out, 0, len < 8 ? len : 8, v);
}

JNIEXPORT jfloat JNICALL Java_com_turntablet_dvs_NativeEngine_nativeRecordTakePeak(JNIEnv*,
                                                                                  jobject) {
    return g_engine.recorder().takePeak();
}

}  // extern "C"
