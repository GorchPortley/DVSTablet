package com.turntablet.dvs

/**
 * Thin binding to the native DVS engine. Every call here is cheap except
 * [nativeAnalyze], which blocks and must be run off the main thread.
 */
object NativeEngine {
    init { System.loadLibrary("turntable") }

    const val MODE_ABSOLUTE = 0
    const val MODE_RELATIVE = 1
    const val MODE_INTERNAL = 2

    /** Indices into the array filled by [nativeGetDeckState]. */
    const val ST_TRACK_POS = 0
    const val ST_RECORD_POS = 1
    const val ST_PITCH = 2
    const val ST_DURATION = 3
    const val ST_SIGNAL_DB = 4
    const val ST_BPM = 5
    const val ST_LOCKED = 6
    const val ST_LOADED = 7
    const val ST_LOOP_ON = 8
    const val ST_LOOP_IN = 9
    const val ST_LOOP_OUT = 10
    const val ST_MODE = 11
    const val ST_PLAYING = 12
    const val ST_INT_PITCH = 13
    const val ST_ZONES = 14
    const val ST_ZONE_JUMPS = 15
    const val ST_ZONE_LAST = 16
    const val ST_SLIP = 17
    /** Where the track would be under a slip event; -1 with none active. */
    const val ST_SLIP_POS = 18
    const val ST_SIZE = 19

    external fun probe(): Int

    external fun nativeInit(sampleRate: Int, numDecks: Int)

    external fun nativeStartAAudio(outDeviceId: Int, inDeviceId: Int, sampleRate: Int): Boolean
    /** [alignmentOverride] of -1 trusts the device's own report. */
    external fun nativeStartCaiaq(
        fd: Int,
        sampleRate: Int,
        productId: Int,
        alignmentOverride: Int,
        outOffsetOverride: Int,
        outQueueDepth: Int,
        bufferFrames: Int,
        blockFrames: Int,
    ): Boolean
    /**
     * Opens a Pioneer DJM mixer (T-040). [inPairs]/[outPairs] are the decks'
     * engine pairs, turned into mixer routing; [lineInputs] captures each
     * channel's LINE input instead of PHONO.
     */
    external fun nativeStartPioneer(
        fd: Int,
        vendorId: Int,
        productId: Int,
        sampleRate: Int,
        inPairs: IntArray,
        outPairs: IntArray,
        lineInputs: Boolean,
        bufferFrames: Int,
        blockFrames: Int,
    ): Boolean
    /**
     * Re-sends the routing requests to the connected Pioneer mixer without
     * reconnecting (T-050). False if no Pioneer is streaming or a request
     * failed. Control transfers; call off the main thread.
     */
    external fun nativePioneerReroute(
        inPairs: IntArray,
        outPairs: IntArray,
        lineInputs: Boolean,
    ): Boolean
    /** Model name from the native DJM table, or "" if there is no entry. */
    external fun nativePioneerModelName(vendorId: Int, productId: Int): String
    /** Native half of the USB probe report. Blocks about a second; not on the main thread. */
    external fun nativeUsbProbe(
        fd: Int,
        vendorId: Int,
        productId: Int,
        live: Boolean,
        inPairs: IntArray,
        outPairs: IntArray,
        lineInputs: Boolean,
    ): String
    external fun nativeStopDevice()
    external fun nativeDeviceName(): String
    external fun nativeDeviceRunning(): Boolean
    external fun nativeLastError(): String
    external fun nativeSampleRate(): Int
    external fun nativeInputChannels(): Int
    external fun nativeOutputChannels(): Int

    external fun nativeSetTimecodeFormat(name: String, phono: Boolean): Boolean
    /** Flat array of name, description, name, description, ... */
    external fun nativeTimecodeFormats(): Array<String>

    external fun nativeLoadTrack(deck: Int, pcmPath: String, rate: Int): Boolean
    external fun nativeUnloadTrack(deck: Int)

    external fun nativeSetMode(deck: Int, mode: Int)
    /** T-067: needle-drop cue zones in REL mode, for every deck. */
    external fun nativeSetCueZones(on: Boolean)
    /** T-072: quantized hot cue triggers in REL/INT, for every deck. */
    external fun nativeSetQuantize(on: Boolean)
    external fun nativeSetInternalPitch(deck: Int, p: Double)
    external fun nativeCueTo(deck: Int, seconds: Double)
    external fun nativeSetCue(deck: Int, index: Int, seconds: Double)
    external fun nativeClearCue(deck: Int, index: Int)
    external fun nativeGetCue(deck: Int, index: Int): Double
    external fun nativeJumpToCue(deck: Int, index: Int)
    /** T-073: slip mode for one deck (ignored in ABS). */
    external fun nativeSetSlip(deck: Int, on: Boolean)
    /** T-074: master tempo (key lock) for one deck. */
    external fun nativeSetKeyLock(deck: Int, on: Boolean)
    /** T-074: MT quality for every deck, 0 = High (Signalsmith), 1 = Light (WSOLA). */
    external fun nativeSetKeyLockQuality(quality: Int)
    /** T-073: hot cue press-and-hold; with slip on the release returns. */
    external fun nativeHoldCue(deck: Int, index: Int)
    external fun nativeReleaseCue(deck: Int, index: Int)

    external fun nativeSetLoop(deck: Int, inSeconds: Double, outSeconds: Double)

    external fun nativeBeatJump(deck: Int, beats: Double): Boolean

    external fun nativeSetPlaying(deck: Int, on: Boolean)

    // ---- preview (PFL) --------------------------------------------------

    external fun nativeLoadPreview(pcmPath: String, rate: Int): Boolean

    external fun nativeUnloadPreview()

    /** -1 routes the preview nowhere. */
    external fun nativeSetPreviewPair(pair: Int)

    external fun nativePreviewPlay(on: Boolean)

    external fun nativePreviewCueTo(seconds: Double)

    /** Fills position, duration, playing, loaded. */
    external fun nativeGetPreviewState(out: DoubleArray)

    const val PV_POSITION = 0
    const val PV_DURATION = 1
    const val PV_PLAYING = 2
    const val PV_LOADED = 3
    const val PV_SIZE = 4
    external fun nativeAutoLoop(deck: Int, beats: Double)
    external fun nativeClearLoop(deck: Int)
    external fun nativeSetLoopEnabled(deck: Int, on: Boolean)

    external fun nativeSetBeatGrid(deck: Int, bpm: Double, firstBeat: Double)
    external fun nativeSetInputPair(deck: Int, pair: Int)
    external fun nativeSetOutputPair(deck: Int, pair: Int)

    /** Swaps the timecode channel pair; fixes a deck that tracks backwards. */
    external fun nativeSetInputSwap(deck: Int, swap: Boolean)

    /** Diagnostic sine on all outputs, bypassing the decks entirely. */
    external fun nativeSetTestTone(on: Boolean, hz: Double)

    /** Stream health for the NI interface; empty string for other devices. */
    external fun nativeAudioDiagnostics(): String

    /** Records a raw input pair to memory, for loopback analysis. */
    external fun nativeStartCapture(pair: Int, seconds: Double)
    external fun nativeCaptureReady(): Boolean
    external fun nativeWriteCapture(path: String): Boolean

    external fun nativeGetDeckState(deck: Int, out: DoubleArray)
    external fun nativeGetScope(deck: Int, out: FloatArray): Int

    external fun nativeSetInputGain(deck: Int, gain: Float)

    /** Progress from [nativeDecodeFile]; return true to cancel. Called on the decoding thread. */
    interface DecodeListener {
        fun onProgress(percent: Int): Boolean
    }

    const val DECODE_OK = 0
    const val DECODE_UNSUPPORTED = 1
    const val DECODE_FAILED = 2
    const val DECODE_CANCELLED = 3

    /**
     * Decodes an MP3 or FLAC in-process, far faster than MediaCodec. Blocks.
     * Returns one of the DECODE_ codes; [out] gets sample rate and frames.
     * DECODE_UNSUPPORTED means "not for me" and the caller should fall back.
     */
    external fun nativeDecodeFile(
        fd: Int,
        destPath: String,
        out: LongArray,
        listener: DecodeListener?,
    ): Int

    external fun nativeAnalyze(
        pcmPath: String,
        rate: Int,
        waveformPath: String,
        out: DoubleArray,
    ): Boolean

    // ---- internal mixer (T-041) -----------------------------------------
    // Only used in the "Internal mixer" output mode; off is the separate-
    // outputs DVS path. Channel = deck index; EQ band 0 low, 1 mid, 2 high.

    const val MIX_ASSIGN_THRU = 0
    const val MIX_ASSIGN_A = 1
    const val MIX_ASSIGN_B = 2
    /** Size of the array [nativeMixerTakePeaks] fills: 4 channels, master, cue. */
    const val MIX_PEAKS = 6
    const val MIX_PEAK_MASTER = 4
    const val MIX_PEAK_CUE = 5

    external fun nativeSetMixerEnabled(on: Boolean)
    /** Linear gain. */
    external fun nativeMixerSetTrim(ch: Int, gain: Float)
    /** Knob 0..1, 0.5 flat, 1 = +6 dB, bottom = kill. */
    external fun nativeMixerSetEq(ch: Int, band: Int, knob: Float)
    external fun nativeMixerSetFader(ch: Int, pos: Float)
    external fun nativeMixerSetCue(ch: Int, on: Boolean)
    external fun nativeMixerSetAssign(ch: Int, assign: Int)
    /** 0 = A side, 1 = B side. */
    external fun nativeMixerSetCrossfader(x: Float)
    /** 0 smooth (constant power) .. 1 sharp scratch cut. */
    external fun nativeMixerSetCrossfaderCurve(c: Float)
    external fun nativeMixerSetChannelCurve(c: Float)
    /** Linear gain. */
    external fun nativeMixerSetMaster(gain: Float)
    /** 0 cue only .. 1 master only, on the cue (pair 2) output. */
    external fun nativeMixerSetCueMix(m: Float)
    external fun nativeMixerSetCueLevel(gain: Float)
    /** Peaks since the last call, linear; resets them. */
    external fun nativeMixerTakePeaks(out: FloatArray)

    // ---- set recorder (T-075) ----
    /** Source for [nativeRecordStart]: the internal mixer's master; 0.. is an input pair. */
    const val REC_SOURCE_MASTER = 100
    const val REC_STATE = 0
    const val REC_FRAMES = 1
    const val REC_DROPPED = 2
    const val REC_FREE_BYTES = 3
    const val REC_PART = 4
    const val REC_WANT_NEXT = 5
    const val REC_ERRNO = 6
    const val REC_RATE = 7
    const val REC_STATUS_SIZE = 8
    const val REC_STATE_RECORDING = 1L
    const val REC_STATE_ERROR = 2L

    /** [fd] from ParcelFileDescriptor.detachFd(); native owns and closes it. */
    external fun nativeRecordStart(fd: Int, source: Int): Boolean
    /** The next part's fd, once status says REC_WANT_NEXT. */
    external fun nativeRecordNextPart(fd: Int)
    /** Drains, patches the WAV header and closes. Blocks briefly. */
    external fun nativeRecordStop()
    external fun nativeRecordStatus(out: LongArray)
    /** Peak |sample| recorded since the last call, linear; resets it. */
    external fun nativeRecordTakePeak(): Float
}
