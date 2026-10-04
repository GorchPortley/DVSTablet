package com.turntablet.dvs

import android.app.Application
import android.content.Context
import android.hardware.usb.UsbDevice
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.turntablet.dvs.audio.AudioDevices
import com.turntablet.dvs.audio.AudioEndpoint
import com.turntablet.dvs.audio.CaiaqDeviceInfo
import com.turntablet.dvs.audio.PcmCache
import com.turntablet.dvs.audio.TrackDecoder
import com.turntablet.dvs.audio.UsbAudio
import androidx.documentfile.provider.DocumentFile
import com.turntablet.dvs.data.AlbumArt
import com.turntablet.dvs.data.Crate
import com.turntablet.dvs.data.Library
import com.turntablet.dvs.data.RekordboxImporter
import com.turntablet.dvs.data.Source
import com.turntablet.dvs.data.Scanner
import com.turntablet.dvs.data.TrackEntry
import com.turntablet.dvs.data.Waveform
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class DeckUi(
    val index: Int,
    val track: TrackEntry? = null,
    val position: Double = 0.0,
    val duration: Double = 0.0,
    val pitch: Double = 0.0,
    val bpm: Double = 0.0,
    val locked: Boolean = false,
    val loaded: Boolean = false,
    val signalDb: Double = -96.0,
    val loopEnabled: Boolean = false,
    val loopIn: Double = 0.0,
    val loopOut: Double = 0.0,
    val mode: Int = NativeEngine.MODE_ABSOLUTE,
    /** Internal-mode transport; meaningless in the vinyl modes. */
    val playing: Boolean = false,
    /** Internal-mode pitch as a ratio, 1.0 being nominal. */
    val internalPitch: Double = 1.0,
    val cues: List<Double> = List(8) { -1.0 },
    val loading: Boolean = false,
    val loadProgress: Float = 0f,
    val waveform: Waveform? = null,
    val scope: FloatArray = FloatArray(0),
    val scopeCount: Int = 0,
)

data class AudioStatus(
    val connected: Boolean = false,
    val name: String = "No audio device",
    val error: String = "",
    val sampleRate: Int = 0,
    val inputChannels: Int = 0,
    val outputChannels: Int = 0,
)

class DjViewModel(app: Application) : AndroidViewModel(app) {

    companion object {
        const val NUM_DECKS = 2
        private const val TAG = "TurnTablet"
        private const val SCOPE_POINTS = 192

        /**
         * The live ViewModel, for the debug-only adb command receiver in
         * src/debug (W-07). Written by init/onCleared; nothing in main reads
         * it and release builds contain no receiver, so it is inert there.
         */
        @Volatile
        var debugHost: DjViewModel? = null
    }

    val library = Library(app)
    private val cache = PcmCache(app)

    /** Where cached album art lives; the library rows read from here. */
    val artDir: java.io.File get() = cache.cacheDir

    var decks by mutableStateOf(List(NUM_DECKS) { DeckUi(it) })
        private set
    var audio by mutableStateOf(AudioStatus())
        private set
    var tracks by mutableStateOf<List<TrackEntry>>(emptyList())
        private set

    // These four are read by refreshLibrary(), which init() kicks off on a
    // background dispatcher - so they must be declared before init runs or
    // their delegates are still null when that coroutine reads them.
    var sources by mutableStateOf<List<Source>>(emptyList())
        private set

    /** null means "everything", otherwise the source tab being shown. */
    var activeSource by mutableStateOf<Source?>(null)
        private set

    // ---- preview (PFL) --------------------------------------------------

    /** Track currently loaded on the preview player, if any. */
    var previewTrack by mutableStateOf<TrackEntry?>(null)
        private set
    var previewPlaying by mutableStateOf(false)
        private set
    var previewPosition by mutableStateOf(0.0)
        private set
    var previewDuration by mutableStateOf(0.0)
        private set

    /**
     * Output pair the preview goes to, or -1 for off. Kept separate from the
     * deck outputs on purpose: the point is to send it to a spare mixer
     * channel and pre-listen there.
     */
    var previewPair by mutableStateOf(-1)
        private set

    var crates by mutableStateOf<List<Crate>>(emptyList())
        private set
    var activeCrate by mutableStateOf<Crate?>(null)
        private set
    var searchTerm by mutableStateOf("")
        private set
    var sortBy by mutableStateOf("artist")
        private set
    var selectedTrack by mutableStateOf<TrackEntry?>(null)
        private set
    var scanStatus by mutableStateOf("")
    private var rescanning = false
    private var purging = false
        private set
    var timecodeFormat by mutableStateOf("serato_2a")
        private set
    var phono by mutableStateOf(false)
        private set
    var timecodeFormats by mutableStateOf<List<Pair<String, String>>>(emptyList())
        private set
    var deckInputPairs by mutableStateOf(List(NUM_DECKS) { it })
        private set
    var deckOutputPairs by mutableStateOf(List(NUM_DECKS) { it })
        private set
    var deckInputSwap by mutableStateOf(List(NUM_DECKS) { false })
        private set
    var testTone by mutableStateOf(false)
        private set
    var diagnostics by mutableStateOf("")
        private set
    /** -1 trusts the device; 0/2/3 force a caiaq data alignment mode. */
    var alignmentOverride by mutableStateOf(-1)
        private set
    /** -1 uses the kernel's value; 0-5 forces the output byte phase. */
    var outOffsetOverride by mutableStateOf(-1)
        private set
    /** Output URBs kept in flight ahead of the device; 0 = just-in-time. */
    var outQueueDepth by mutableStateOf(4)
        private set

    /** Interface sample rate. Re-opens the device. */
    var sampleRate by mutableStateOf(44100)

    /** Output ring cushion in frames - the "buffer size". Re-opens. */
    var bufferFrames by mutableStateOf(768)

    /** Engine period in frames. Re-opens. */
    var blockFrames by mutableStateOf(32)

    /**
     * Input trim per deck, in dB. The Audio 8 DJ has no input gain of its
     * own, so a quiet cartridge can only be lifted here. The decoder adapts
     * to any level, but a weak signal puts proportionally more noise into
     * the pitch estimate, which is audible on the deck as unsteadiness.
     */
    var inputGainDb = mutableStateListOf(0, 0, 0, 0)
        private set

    fun setInputGainDb(deck: Int, db: Int) {
        if (deck !in inputGainDb.indices) return
        inputGainDb[deck] = db
        NativeEngine.nativeSetInputGain(deck, Math.pow(10.0, db / 20.0).toFloat())
    }

    private val stateBuf = DoubleArray(NativeEngine.ST_SIZE)
    private val previewBuf = DoubleArray(NativeEngine.PV_SIZE)
    private val scopeBufs = Array(NUM_DECKS) { FloatArray(SCOPE_POINTS * 2) }
    private var pollJob: Job? = null
    private var prefetchJob: Job? = null
    private var analyzeJob: Job? = null
    private var importJob: Job? = null

    /**
     * Last line of defence for the library jobs: a SQLite or SAF exception
     * (stick pulled mid-import) becomes a status line instead of a crash.
     */
    private fun jobFailed(operation: String) = CoroutineExceptionHandler { _, e ->
        Log.e("TurnTablet", "$operation failed", e)
        viewModelScope.launch(Dispatchers.Main) {
            scanStatus = "$operation failed: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    init {
        NativeEngine.nativeInit(44100, NUM_DECKS)
        timecodeFormats = NativeEngine.nativeTimecodeFormats().toList()
            .chunked(2).mapNotNull { if (it.size == 2) it[0] to it[1] else null }
        NativeEngine.nativeSetTimecodeFormat(timecodeFormat, phono)
        refreshLibrary()
        refreshCrates()
        refreshSources()
        startPolling()
        debugHost = this
    }

    // ---- polling --------------------------------------------------------

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            while (true) {
                NativeEngine.nativeGetPreviewState(previewBuf)
                previewPosition = previewBuf[NativeEngine.PV_POSITION]
                previewDuration = previewBuf[NativeEngine.PV_DURATION]
                previewPlaying = previewBuf[NativeEngine.PV_PLAYING] != 0.0

                val updated = decks.mapIndexed { i, d ->
                    NativeEngine.nativeGetDeckState(i, stateBuf)
                    val n = NativeEngine.nativeGetScope(i, scopeBufs[i])
                    d.copy(
                        position = stateBuf[NativeEngine.ST_TRACK_POS],
                        duration = if (stateBuf[NativeEngine.ST_DURATION] > 0)
                            stateBuf[NativeEngine.ST_DURATION] else d.duration,
                        pitch = stateBuf[NativeEngine.ST_PITCH],
                        bpm = stateBuf[NativeEngine.ST_BPM],
                        locked = stateBuf[NativeEngine.ST_LOCKED] != 0.0,
                        loaded = stateBuf[NativeEngine.ST_LOADED] != 0.0,
                        signalDb = stateBuf[NativeEngine.ST_SIGNAL_DB],
                        playing = stateBuf[NativeEngine.ST_PLAYING] != 0.0,
                        internalPitch = stateBuf[NativeEngine.ST_INT_PITCH],
                        loopEnabled = stateBuf[NativeEngine.ST_LOOP_ON] != 0.0,
                        loopIn = stateBuf[NativeEngine.ST_LOOP_IN],
                        loopOut = stateBuf[NativeEngine.ST_LOOP_OUT],
                        mode = stateBuf[NativeEngine.ST_MODE].toInt(),
                        scope = scopeBufs[i],
                        scopeCount = n,
                    )
                }
                decks = updated
                delay(33) // ~30 Hz is plenty for a display
            }
        }
    }

    // ---- audio device ---------------------------------------------------

    fun niDevices(context: Context): List<CaiaqDeviceInfo> = UsbAudio.findDevices(context)
    fun outputEndpoints(context: Context): List<AudioEndpoint> = AudioDevices.outputs(context)
    fun inputEndpoints(context: Context): List<AudioEndpoint> = AudioDevices.inputs(context)

    private var lastNiDevice: UsbDevice? = null

    /**
     * Forces a caiaq data alignment mode and re-opens the interface.
     * Alignment is negotiated at open time, so it cannot be changed on a
     * live stream. Named `apply...` because a `setAlignmentOverride` would
     * collide with the property's own generated setter.
     */
    fun applyAlignmentOverride(context: Context, mode: Int) {
        alignmentOverride = mode
        lastNiDevice?.let { connectNativeInstruments(context, it) }
    }

    /** Sets the output URB queue depth and re-opens the interface. */
    fun applyOutQueueDepth(context: Context, urbs: Int) {
        outQueueDepth = urbs
        lastNiDevice?.let { connectNativeInstruments(context, it) }
    }

    /** Sets the interface sample rate and re-opens it. */
    fun applySampleRate(context: Context, hz: Int) {
        sampleRate = hz
        lastNiDevice?.let { connectNativeInstruments(context, it) }
    }

    /** Sets the output ring cushion (buffer size) and re-opens. */
    fun applyBufferFrames(context: Context, frames: Int) {
        bufferFrames = frames
        lastNiDevice?.let { connectNativeInstruments(context, it) }
    }

    /** Sets the engine period and re-opens. */
    fun applyBlockFrames(context: Context, frames: Int) {
        blockFrames = frames
        lastNiDevice?.let { connectNativeInstruments(context, it) }
    }

    /** Forces the output byte phase and re-opens the interface. */
    fun applyOutOffsetOverride(context: Context, bytes: Int) {
        outOffsetOverride = bytes
        lastNiDevice?.let { connectNativeInstruments(context, it) }
    }

    /**
     * Every coroutine that starts or stops the audio device (and opens or
     * closes the USB fd it uses) runs here, one at a time, so two connects
     * or a connect and a disconnect can never interleave.
     */
    private val deviceDispatcher = Dispatchers.IO.limitedParallelism(1)

    /** Opens a Native Instruments interface, asking for USB permission first. */
    fun connectNativeInstruments(context: Context, device: UsbDevice, rate: Int = sampleRate) {
        lastNiDevice = device
        UsbAudio.requestPermission(context, device) { granted ->
            if (!granted) {
                audio = audio.copy(connected = false, error = "USB permission denied")
                return@requestPermission
            }
            viewModelScope.launch(deviceDispatcher) {
                // Stop the running stream *before* the old descriptor is
                // closed. openFd() closes any previous connection, and the
                // streaming thread is still issuing ioctls on that fd until
                // it is joined - reconnecting without this crashes the app.
                NativeEngine.nativeStopDevice()

                val fd = UsbAudio.openFd(context, device)
                if (fd < 0) {
                    withContext(Dispatchers.Main) {
                        audio = audio.copy(connected = false, error = "Could not open USB device")
                    }
                    return@launch
                }
                val ok = NativeEngine.nativeStartCaiaq(fd, rate, device.productId, alignmentOverride,
                    outOffsetOverride, outQueueDepth, bufferFrames, blockFrames)
                withContext(Dispatchers.Main) { refreshAudioStatus(ok) }
            }
        }
    }

    /** Falls back to Android's own audio stack (built-in, or a class-compliant interface). */
    fun connectAndroidAudio(outId: Int, inId: Int, rate: Int = 48000, statusNote: String? = null) {
        viewModelScope.launch(deviceDispatcher) {
            val ok = NativeEngine.nativeStartAAudio(outId, inId, rate)
            withContext(Dispatchers.Main) {
                refreshAudioStatus(ok)
                if (statusNote != null) {
                    audio = audio.copy(error = statusNote)
                }
            }
        }
    }

    fun disconnectAudio() {
        viewModelScope.launch(deviceDispatcher) {
            NativeEngine.nativeStopDevice()
            UsbAudio.closeConnection()
            withContext(Dispatchers.Main) { audio = AudioStatus() }
        }
    }

    private fun refreshAudioStatus(ok: Boolean) {
        audio = AudioStatus(
            connected = ok,
            name = if (ok) NativeEngine.nativeDeviceName() else "No audio device",
            error = NativeEngine.nativeLastError(),
            sampleRate = NativeEngine.nativeSampleRate(),
            inputChannels = NativeEngine.nativeInputChannels(),
            outputChannels = NativeEngine.nativeOutputChannels(),
        )
    }

    fun setTimecode(format: String, isPhono: Boolean) {
        viewModelScope.launch(Dispatchers.Default) {
            // Building the lookup table takes a moment, so keep it off the UI thread.
            val ok = NativeEngine.nativeSetTimecodeFormat(format, isPhono)
            if (ok) withContext(Dispatchers.Main) {
                timecodeFormat = format
                phono = isPhono
            }
        }
    }

    fun setInputPair(deck: Int, pair: Int) {
        NativeEngine.nativeSetInputPair(deck, pair)
        deckInputPairs = deckInputPairs.mapIndexed { i, v -> if (i == deck) pair else v }
    }

    fun setOutputPair(deck: Int, pair: Int) {
        NativeEngine.nativeSetOutputPair(deck, pair)
        deckOutputPairs = deckOutputPairs.mapIndexed { i, v -> if (i == deck) pair else v }
    }

    /** Fixes a deck that tracks backwards with the cabling as-is. */
    fun setInputSwap(deck: Int, swap: Boolean) {
        NativeEngine.nativeSetInputSwap(deck, swap)
        deckInputSwap = deckInputSwap.mapIndexed { i, v -> if (i == deck) swap else v }
    }

    /** Ramp diagnostic: hz = 0 selects the sample-index signal. */
    fun enableRampTest(on: Boolean) {
        NativeEngine.nativeSetTestTone(on, -1.0)
        testTone = on
    }

    fun enableTestTone(on: Boolean) {
        NativeEngine.nativeSetTestTone(on, 440.0)
        testTone = on
    }

    /**
     * Captures a raw input pair to a file for off-device analysis. With an
     * output patched back into an input this shows what the interface is
     * actually emitting, which counters alone cannot.
     */
    fun captureLoopback(pair: Int, seconds: Double = 4.0) {
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) { scanStatus = "Capturing input pair ${pair + 1}..." }
            NativeEngine.nativeStartCapture(pair, seconds)

            val deadline = System.currentTimeMillis() + (seconds * 1000).toLong() + 4000
            while (!NativeEngine.nativeCaptureReady() && System.currentTimeMillis() < deadline) {
                delay(100)
            }

            val dir = getApplication<Application>().getExternalFilesDir(null)
            val out = java.io.File(dir, "capture.raw")
            val ok = NativeEngine.nativeWriteCapture(out.absolutePath)
            withContext(Dispatchers.Main) {
                scanStatus = if (ok) "Capture written: ${out.absolutePath}"
                else "Capture failed (no input?)"
            }
        }
    }

    fun refreshDiagnostics() {
        diagnostics = NativeEngine.nativeAudioDiagnostics()
    }

    // ---- library --------------------------------------------------------

    /**
     * Only the newest query may publish: each call cancels the one before, so
     * a slow broad query ("ab") cannot land after a quicker narrow one ("abc").
     * Always called on the main thread.
     */
    private var browseJob: Job? = null

    fun refreshLibrary(debounceMs: Long = 0) {
        browseJob?.cancel()
        browseJob = viewModelScope.launch(Dispatchers.IO) {
            if (debounceMs > 0) delay(debounceMs)
            val list = library.browse(searchTerm, sortBy, activeSource?.id, activeCrate?.id)
            // The query itself cannot be interrupted; drop its result if a
            // newer one has replaced it in the meantime.
            ensureActive()
            withContext(Dispatchers.Main) { tracks = list }
        }
    }

    // ---- sources (imported folders and sticks) --------------------------

    fun refreshSources() {
        viewModelScope.launch(Dispatchers.IO) {
            val list = library.sources()
            withContext(Dispatchers.Main) {
                sources = list
                // A source removed elsewhere must not stay selected.
                if (activeSource != null && list.none { it.id == activeSource?.id }) {
                    activeSource = null
                    refreshLibrary()
                }
            }
        }
    }

    fun selectSource(source: Source?) {
        activeSource = source
        refreshLibrary()
    }

    /**
     * Forgets an imported location and everything that came from it. This is
     * how a friend's stick leaves the library again without taking the
     * tablet's own music with it.
     */
    fun removeSource(source: Source) {
        viewModelScope.launch(Dispatchers.IO) {
            val n = library.deleteSource(source.id)
            val list = library.sources()
            val crateList = library.crates()
            withContext(Dispatchers.Main) {
                sources = list
                crates = crateList
                if (activeSource?.id == source.id) activeSource = null
                scanStatus = "Removed ${source.name}: $n tracks"
                refreshLibrary()
            }
        }
    }

    /**
     * Drops every track whose file can no longer be opened - a stick that has
     * gone, or files deleted from under us. Deliberate rather than automatic,
     * because an unplugged stick is indistinguishable from a deleted one and
     * the rescan must never guess.
     */
    fun purgeUnavailable() {
        if (purging) return
        purging = true
        viewModelScope.launch(Dispatchers.IO + jobFailed("Purge")) {
            try {
                val all = library.allTracks("added")
                val resolver = getApplication<Application>().contentResolver

                // Work out which sources are actually mounted first. A stick that
                // is simply unplugged has every one of its tracks unreadable, and
                // purging those would quietly destroy a whole imported library
                // that comes back the moment it is plugged in again. Skip them,
                // and say so - removing a source is the deliberate way to do that.
                val offline = library.sources().filter { src ->
                    val u = runCatching { Uri.parse(src.uri) }.getOrNull()
                    val root = u?.let {
                        runCatching { DocumentFile.fromTreeUri(getApplication(), it) }.getOrNull()
                    }
                    root == null || !runCatching { root.canRead() }.getOrDefault(false)
                }.map { it.id }.toSet()
                var skipped = 0
                var gone = 0
                for ((i, t) in all.withIndex()) {
                    if (t.sourceId in offline) {
                        skipped++
                        continue
                    }
                    if (i % 20 == 0) {
                        withContext(Dispatchers.Main) {
                            scanStatus = "Checking ${i + 1}/${all.size}..."
                        }
                    }
                    val reachable = runCatching {
                        resolver.openAssetFileDescriptor(Uri.parse(t.uri), "r")?.use { true } ?: false
                    }.getOrDefault(false)
                    if (!reachable) {
                        library.deleteTrack(t.id)
                        gone++
                    }
                }
                val list = library.sources()
                val crateList = library.crates()
                withContext(Dispatchers.Main) {
                    sources = list
                    crates = crateList
                    scanStatus = buildString {
                        append(if (gone == 0) "Nothing missing" else "Purged $gone unavailable")
                        if (skipped > 0) {
                            append(" - skipped $skipped from ${offline.size} offline source")
                            if (offline.size != 1) append("s")
                        }
                    }
                    refreshLibrary()
                }
            } finally {
                // However the pass ends, the button must come back.
                withContext(NonCancellable + Dispatchers.Main) { purging = false }
            }
        }
    }

    fun setSearch(term: String) {
        searchTerm = term
        refreshLibrary(debounceMs = 150)
    }

    fun setSort(sort: String) {
        sortBy = sort
        refreshLibrary()
    }

    /**
     * Picks up files added to known folders since the last look. Called when
     * the library view opens, so tracks dropped on the tablet mid-set appear
     * without a manual re-import. Silent when it finds nothing - the status
     * line is not worth spending on "no changes".
     */
    fun rescanFolders() {
        if (rescanning) return
        rescanning = true
        viewModelScope.launch(Dispatchers.IO) {
            val r = runCatching {
                Scanner.rescanKnownFolders(getApplication(), library) { found, name ->
                    viewModelScope.launch(Dispatchers.Main) { scanStatus = "Found $found: $name" }
                }
            }.getOrDefault(Scanner.RescanResult(0, 0))
            withContext(Dispatchers.Main) {
                rescanning = false
                if (r.added > 0 || r.removed > 0) {
                    scanStatus = buildString {
                        if (r.added > 0) append("Added ${r.added} new track${if (r.added == 1) "" else "s"}")
                        if (r.added > 0 && r.removed > 0) append(", ")
                        if (r.removed > 0) append("removed ${r.removed} missing")
                    }
                    refreshLibrary()
                    if (r.added > 0) analyzePending()
                } else if (scanStatus.startsWith("Found ")) {
                    scanStatus = ""
                }
            }
        }
    }

    /**
     * Imports a rekordbox-formatted USB stick: track list from export.pdb,
     * plus beat grids and cue points from the ANLZ files where the stick has
     * been analysed. Falls back to an ordinary folder scan if the stick turns
     * out not to be a rekordbox export, so pointing at the wrong thing still
     * does something useful.
     */
    fun importRekordbox(context: Context, treeUri: Uri) {
        if (importJob?.isActive == true) return
        importJob = viewModelScope.launch(Dispatchers.IO + jobFailed("rekordbox import")) {
            withContext(Dispatchers.Main) { scanStatus = "Reading rekordbox database..." }
            if (!RekordboxImporter.looksLikeRekordbox(context, treeUri)) {
                withContext(Dispatchers.Main) {
                    scanStatus = "No rekordbox database there - scanning as a plain folder"
                }
                addFolder(context, treeUri)
                return@launch
            }
            val r = RekordboxImporter.import(context, treeUri, library) { done, total, name ->
                viewModelScope.launch(Dispatchers.Main) {
                    scanStatus = "rekordbox $done/$total: $name"
                }
            }
            withContext(Dispatchers.Main) {
                scanStatus = when {
                    r.error != null -> "rekordbox: ${r.error}"
                    r.added == 0 -> "rekordbox: nothing imported" +
                        (if (r.missing > 0) " · ${r.missing} missing files" else "")
                    else -> buildString {
                        append("Imported ${r.added} tracks")
                        val extras = listOfNotNull(
                            "${r.withGrid} grids".takeIf { r.withGrid > 0 },
                            "${r.withCues} cued".takeIf { r.withCues > 0 },
                            "${r.playlists} playlists".takeIf { r.playlists > 0 },
                        )
                        if (extras.isNotEmpty()) append(" (${extras.joinToString(", ")})")
                        append(" · ${r.missing} missing files")
                        // Naming where they were missing is far more use
                        // than a bare count when a stick misbehaves.
                        if (r.missing > 0 && r.problems.isNotEmpty()) {
                            append(" (${r.problems.joinToString(", ").take(80)})")
                        }
                        append(" · ${r.unreadable} unreadable analysis files")
                    }
                }
                refreshLibrary()
                refreshSources()
                refreshCrates()
                // Anything that arrived without a grid still needs our own
                // analysis before its loops will line up.
                analyzePending()
            }
        }
    }

    fun addFolder(context: Context, treeUri: Uri) {
        viewModelScope.launch(Dispatchers.IO + jobFailed("Folder scan")) {
            withContext(Dispatchers.Main) { scanStatus = "Scanning..." }
            val n = Scanner.scanTree(context, treeUri, library) { found, name ->
                viewModelScope.launch(Dispatchers.Main) { scanStatus = "$found: $name" }
            }
            withContext(Dispatchers.Main) {
                scanStatus = "Added $n tracks"
                refreshSources()
                refreshLibrary()
                // On Main like every other caller: analyzeJob is only touched there.
                analyzePending()
            }
        }
    }

    /** Selecting a track starts decoding it, so dropping it on a deck is instant. */
    /**
     * Waveform of the highlighted track, so tempo and grid can be judged in
     * the library instead of loading the track onto a deck to look at it.
     */
    var selectedWaveform by mutableStateOf<Waveform?>(null)
        private set

    /** Where the grid preview's detail window sits, in seconds. */
    var previewAnchor by mutableStateOf(0.0)
        private set

    /**
     * Bumped whenever art is written, so rows that already drew a miss get
     * a chance to look again. Cheaper than holding every bitmap in state.
     */
    var artGeneration by mutableStateOf(0)
        private set

    /**
     * Named `move...` rather than `setPreviewAnchor`, which would collide
     * with the property's own generated setter on the JVM.
     */
    fun movePreviewAnchor(seconds: Double) {
        previewAnchor = seconds.coerceAtLeast(0.0)
    }

    fun selectTrack(t: TrackEntry?) {
        selectedTrack = t
        selectedWaveform = null
        if (t == null) return
        previewAnchor = t.firstBeat
        prefetchJob?.cancel()
        prefetchJob = viewModelScope.launch(Dispatchers.IO) {
            // Show whatever analysis already exists straight away, then
            // decode in the background for the tracks that have none.
            Waveform.load(cache.waveformFile(t.key))?.let { wf ->
                withContext(Dispatchers.Main) {
                    if (selectedTrack?.id == t.id) selectedWaveform = wf
                }
            }
            // Pulling the cover here means browsing fills the art cache in
            // the background, without a scroll ever waiting on a decode.
            // Only bump the generation when art really appeared: every bump
            // makes each visible row re-check its cover.
            val artFile = AlbumArt.file(cache.cacheDir, t.key)
            val hadArt = artFile.exists()
            AlbumArt.ensure(getApplication(), cache.cacheDir, t.key, t.uri)
            if (!hadArt && artFile.length() > 0L) {
                withContext(Dispatchers.Main) { artGeneration++ }
            }
            ensureDecoded(t, isCancelled = { !isActive })
            Waveform.load(cache.waveformFile(t.key))?.let { wf ->
                withContext(Dispatchers.Main) {
                    if (selectedTrack?.id == t.id) selectedWaveform = wf
                }
            }
        }
    }

    fun deleteCrate(crate: Crate) {
        viewModelScope.launch(Dispatchers.IO) {
            library.deleteCrate(crate.id)
            val list = library.crates()
            withContext(Dispatchers.Main) {
                crates = list
                if (activeCrate?.id == crate.id) activeCrate = null
                scanStatus = "Deleted crate ${crate.name}"
                refreshLibrary()
            }
        }
    }

    /**
     * One decode per track key at a time: a second caller (LOAD while the
     * browse prefetch is still running) waits here, then finds the finished
     * file instead of starting another decode.
     */
    private val decodeLocks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()

    private suspend fun ensureDecoded(
        t: TrackEntry,
        onProgress: ((Float) -> Unit)? = null,
        isCancelled: () -> Boolean = { false },
    ): TrackEntry? = decodeLocks.getOrPut(t.key) { Mutex() }.withLock {
        val pcm = cache.pcmFile(t.key)
        var entry = t
        if (!cache.has(t.key)) {
            val decoded = TrackDecoder.decode(
                getApplication(), Uri.parse(t.uri), pcm, onProgress, isCancelled,
            ) ?: return@withLock null
            if (decoded.rate != t.rate) {
                entry = t.copy(rate = decoded.rate)
                library.upsertTrack(entry)
            }
            cache.trim(keepKey = t.key)
        } else {
            cache.touch(t.key)
        }

        val wfFile = cache.waveformFile(entry.key)
        if (entry.analyzed && !wfFile.exists()) {
            // Grid is trusted (rekordbox or user-edited) - rebuild only the waveform.
            val out = DoubleArray(5)
            if (NativeEngine.nativeAnalyze(pcm.absolutePath, entry.rate, wfFile.absolutePath, out)) {
                if (entry.peak <= 0.0) {
                    library.updatePeak(entry.id, out[2])
                    entry = entry.copy(peak = out[2])
                }
            }
        }

        if (!entry.analyzed) {
            val out = DoubleArray(5)
            val ok = NativeEngine.nativeAnalyze(
                pcm.absolutePath, entry.rate, cache.waveformFile(entry.key).absolutePath, out,
            )
            if (ok) {
                library.updateAnalysis(entry.id, out[0], out[1], out[2], out[3])
                entry = entry.copy(bpm = out[0], firstBeat = out[1], peak = out[2], analyzed = true)
            }
        }
        entry
    }

    /** Analyses anything imported but not yet analysed, one at a time in the background. */
    /**
     * Extracts album art for every track that has none cached yet. Runs off
     * the back of the analysis pass, where the user already expects a wait.
     */
    private suspend fun fillArt(tracks: List<TrackEntry>) {
        var found = 0
        for (t in tracks) {
            if (AlbumArt.ensure(getApplication(), cache.cacheDir, t.key, t.uri) != null) found++
        }
        if (found > 0) withContext(Dispatchers.Main) { artGeneration++ }
    }

    fun analyzePending() {
        // A pass is already running: it will not see tracks added after it
        // started, but pressing ANALYSE again once it ends picks them up.
        if (analyzeJob?.isActive == true) return
        analyzeJob = viewModelScope.launch(Dispatchers.IO + jobFailed("Analysis")) {
            val pending = library.unanalyzed()
            for ((i, t) in pending.withIndex()) {
                withContext(Dispatchers.Main) {
                    scanStatus = "Analysing ${i + 1}/${pending.size}: ${t.title}"
                }
                ensureDecoded(t)
            }
            withContext(Dispatchers.Main) { scanStatus = "Fetching album art..." }
            fillArt(library.allTracks("added"))
            withContext(Dispatchers.Main) {
                scanStatus = if (pending.isEmpty()) "" else "Analysis complete"
                refreshLibrary()
            }
        }
    }

    /**
     * Auditions [t] on the preview player. Decodes first if it has to, the
     * same as loading a deck, so a track picked straight off a stick works.
     */
    fun preview(t: TrackEntry) {
        if (previewPair < 0) {
            scanStatus = "Pick a preview output in Setup first"
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val ready = ensureDecoded(t)
            if (ready == null) {
                withContext(Dispatchers.Main) { scanStatus = "Could not decode ${t.title}" }
                return@launch
            }
            val ok = NativeEngine.nativeLoadPreview(cache.pcmFile(ready.key).absolutePath, ready.rate)
            withContext(Dispatchers.Main) {
                if (ok) {
                    previewTrack = ready
                    NativeEngine.nativePreviewPlay(true)
                } else {
                    scanStatus = "Could not preview ${t.title}"
                }
            }
        }
    }

    fun togglePreview() {
        if (previewTrack == null) return
        NativeEngine.nativePreviewPlay(!previewPlaying)
    }

    fun stopPreview() {
        NativeEngine.nativeUnloadPreview()
        previewTrack = null
        previewPlaying = false
        previewPosition = 0.0
        previewDuration = 0.0
    }

    /** Seeks the preview to a fraction of the track. */
    fun seekPreview(fraction: Double) {
        if (previewTrack == null || previewDuration <= 0) return
        NativeEngine.nativePreviewCueTo((fraction.coerceIn(0.0, 1.0)) * previewDuration)
    }

    /**
     * Routes the preview to an output pair, or -1 to turn it off. Named
     * `route...` because `setPreviewPair` would collide with the property's
     * own generated setter on the JVM.
     */
    fun routePreview(pair: Int) {
        previewPair = pair
        NativeEngine.nativeSetPreviewPair(pair)
        if (pair < 0) stopPreview()
    }

    // ---- deck control ---------------------------------------------------

    fun loadToDeck(deckIndex: Int, t: TrackEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) {
                updateDeck(deckIndex) { it.copy(loading = true, loadProgress = 0f, track = t) }
            }

            val entry = ensureDecoded(t, onProgress = { p ->
                viewModelScope.launch(Dispatchers.Main) {
                    updateDeck(deckIndex) { it.copy(loadProgress = p) }
                }
            })
            if (entry == null) {
                withContext(Dispatchers.Main) {
                    updateDeck(deckIndex) { it.copy(loading = false, track = null) }
                    scanStatus = "Could not decode ${t.title}"
                }
                return@launch
            }

            val pcm = cache.pcmFile(entry.key)
            val ok = NativeEngine.nativeLoadTrack(deckIndex, pcm.absolutePath, entry.rate)
            if (ok) {
                NativeEngine.nativeSetBeatGrid(deckIndex, entry.bpm, entry.firstBeat)
                // Restore saved cue points onto the deck.
                val saved = library.cues(entry.id)
                for (i in 0 until 8) NativeEngine.nativeClearCue(deckIndex, i)
                for (c in saved) NativeEngine.nativeSetCue(deckIndex, c.index, c.position)
                val cueList = MutableList(8) { -1.0 }
                for (c in saved) if (c.index in 0..7) cueList[c.index] = c.position
                val wf = Waveform.load(cache.waveformFile(entry.key))

                withContext(Dispatchers.Main) {
                    updateDeck(deckIndex) {
                        it.copy(
                            track = entry, loading = false, loadProgress = 1f,
                            waveform = wf, cues = cueList,
                        )
                    }
                }
            } else {
                withContext(Dispatchers.Main) {
                    updateDeck(deckIndex) { it.copy(loading = false, track = null) }
                    scanStatus = "Could not load ${entry.title}"
                }
            }
        }
    }

    fun unload(deckIndex: Int) {
        NativeEngine.nativeUnloadTrack(deckIndex)
        updateDeck(deckIndex) { DeckUi(deckIndex) }
    }

    fun setMode(deckIndex: Int, mode: Int) {
        NativeEngine.nativeSetMode(deckIndex, mode)
        updateDeck(deckIndex) { it.copy(mode = mode) }
    }

    fun setInternalPitch(deckIndex: Int, pitch: Double) =
        NativeEngine.nativeSetInternalPitch(deckIndex, pitch)

    /**
     * Jumps the deck a number of beats. Does nothing in Absolute mode, where
     * the record decides the position.
     */
    fun beatJump(deckIndex: Int, beats: Double) {
        if (!NativeEngine.nativeBeatJump(deckIndex, beats)) {
            scanStatus = "Beat jump needs REL or INT mode"
        }
    }

    fun setCue(deckIndex: Int, index: Int) {
        val d = decks[deckIndex]
        val pos = d.position
        NativeEngine.nativeSetCue(deckIndex, index, pos)
        updateDeck(deckIndex) {
            it.copy(cues = it.cues.toMutableList().also { c -> c[index] = pos })
        }
        d.track?.let { track ->
            viewModelScope.launch(dbWriter) {
                library.setCue(track.id, index, pos)
            }
        }
    }

    fun jumpToCue(deckIndex: Int, index: Int) = NativeEngine.nativeJumpToCue(deckIndex, index)

    fun clearCue(deckIndex: Int, index: Int) {
        NativeEngine.nativeClearCue(deckIndex, index)
        updateDeck(deckIndex) {
            it.copy(cues = it.cues.toMutableList().also { c -> c[index] = -1.0 })
        }
        decks[deckIndex].track?.let { track ->
            viewModelScope.launch(dbWriter) {
                library.clearCue(track.id, index)
            }
        }
    }

    /**
     * Starts or stops an Internal-mode deck. The vinyl modes take their
     * transport from the record, so this switches to Internal first rather
     * than appearing to do nothing.
     */
    fun togglePlay(deckIndex: Int) {
        val d = decks[deckIndex]
        if (d.track == null) return
        if (d.mode != NativeEngine.MODE_INTERNAL) setMode(deckIndex, NativeEngine.MODE_INTERNAL)
        NativeEngine.nativeSetPlaying(deckIndex, !d.playing)
    }

    /** Internal-mode pitch trim, as a percentage away from nominal. */
    fun nudgeInternalPitch(deckIndex: Int, percent: Double) {
        val d = decks[deckIndex]
        val next = if (percent == 0.0) 1.0 else (d.internalPitch + percent / 100.0)
        NativeEngine.nativeSetInternalPitch(deckIndex, next.coerceIn(0.5, 1.5))
    }

    fun recue(deckIndex: Int) = NativeEngine.nativeCueTo(deckIndex, 0.0)

    fun autoLoop(deckIndex: Int, beats: Double) = NativeEngine.nativeAutoLoop(deckIndex, beats)
    fun clearLoop(deckIndex: Int) = NativeEngine.nativeClearLoop(deckIndex)
    fun setLoopEnabled(deckIndex: Int, on: Boolean) =
        NativeEngine.nativeSetLoopEnabled(deckIndex, on)

    // ---- track editing --------------------------------------------------

    /**
     * Cue and beat-grid writes run here, one at a time and in the order they
     * were issued, so a quick run of edits cannot land in the database out of
     * order. In-memory state is updated on Main before the write is queued.
     */
    private val dbWriter = Dispatchers.IO.limitedParallelism(1)

    /**
     * The freshest in-memory copy of [track]. A UI callback can hold the
     * entry from before the previous edit was applied, and a grid edit
     * computed from that would silently drop the previous one.
     */
    private fun currentTrack(track: TrackEntry): TrackEntry =
        selectedTrack?.takeIf { it.id == track.id }
            ?: decks.firstNotNullOfOrNull { d -> d.track?.takeIf { it.id == track.id } }
            ?: track

    /**
     * Overrides the detected tempo. Analysis gets most tracks right but
     * halves or doubles on sparse intros, so this needs to be correctable
     * by hand - and the correction has to reach any deck already playing it.
     */
    fun setTrackBpm(track: TrackEntry, bpm: Double) {
        if (bpm <= 0 || bpm > 400) return
        val updated = track.copy(bpm = bpm, analyzed = true)
        viewModelScope.launch(Dispatchers.IO) {
            library.upsertTrack(updated)
            library.updateAnalysis(updated.id, bpm, updated.firstBeat, updated.peak, updated.duration)
            withContext(Dispatchers.Main) {
                applyTrackEdit(updated)
                refreshLibrary()
            }
        }
    }

    /** Anchors the beat grid to where the deck is sitting right now. */
    /**
     * Puts the downbeat - the "1" - on wherever the deck is sitting right
     * now, and writes it through immediately so it can be done on the fly.
     *
     * The position is read fresh from the engine rather than taken from the
     * polled UI snapshot: at 170 BPM a beat is 350 ms, so even one poll of
     * staleness is a sizeable fraction of a beat and lands the grid visibly
     * off what was heard.
     */
    fun setGridHere(deckIndex: Int) {
        val d = decks[deckIndex]
        val track = d.track ?: return
        if (track.bpm <= 0) return

        NativeEngine.nativeGetDeckState(deckIndex, stateBuf)
        val livePos = stateBuf[NativeEngine.ST_TRACK_POS]

        val first = foldToBar(livePos, track.bpm)
        val updated = track.copy(firstBeat = first)
        // In-memory state and the engine first (applyTrackEdit pushes the
        // grid to every deck holding the track), then queue the write.
        applyTrackEdit(updated)
        viewModelScope.launch(dbWriter) {
            library.updateAnalysis(updated.id, updated.bpm, first, updated.peak, updated.duration)
            withContext(Dispatchers.Main) { refreshLibrary() }
        }
    }

    /**
     * Shifts the beat grid of [track] by [seconds], negative being earlier.
     *
     * `setGridHere` can only anchor the grid to wherever the platter happens
     * to be, which is as accurate as the hand that stopped it. Loops and
     * auto-loops snap to this grid, so a grid a few milliseconds out makes
     * every loop land slightly early or late. These nudges are the fine
     * adjustment that makes the anchor usable.
     */
    fun nudgeGrid(track: TrackEntry, seconds: Double) {
        val cur = currentTrack(track)
        if (cur.bpm <= 0) return
        applyGrid(cur, cur.bpm, foldToBar(cur.firstBeat + seconds, cur.bpm))
    }

    /**
     * Folds a time back into the first bar.
     *
     * `first_beat` is the seconds to the first **downbeat**, not merely to
     * the first beat. Folding into one beat period - which is what this used
     * to do - keeps the beats lined up but throws the bar phase away, so the
     * "1" ends up wherever counting from the start happens to put it and
     * cannot be placed at all. A bar is assumed to be four beats, which is
     * what the grid display marks and what every track this is used on is
     * in.
     */
    private fun foldToBar(seconds: Double, bpm: Double): Double {
        if (bpm <= 0) return 0.0
        val bar = 4.0 * 60.0 / bpm
        var v = seconds % bar
        if (v < 0) v += bar
        return v
    }

    /** Nudges the grid by a fraction of a beat, for musical rather than absolute moves. */
    fun nudgeGridBeats(track: TrackEntry, beats: Double) {
        val cur = currentTrack(track)
        if (cur.bpm <= 0) return
        nudgeGrid(cur, beats * 60.0 / cur.bpm)
    }

    /** Writes a grid change through to the database and to any deck playing it. */
    private fun applyGrid(track: TrackEntry, bpm: Double, firstBeat: Double) {
        val updated = track.copy(bpm = bpm, firstBeat = firstBeat, analyzed = true)
        // In-memory state and the decks first (applyTrackEdit pushes the grid
        // to the engine): the edit should be audible on the next loop, not
        // after a database round trip, and the next tap must build on it.
        applyTrackEdit(updated)
        // Absolute values, queued in order, so the last tap is the last write.
        viewModelScope.launch(dbWriter) {
            library.updateAnalysis(updated.id, bpm, firstBeat, updated.peak, updated.duration)
            withContext(Dispatchers.Main) { refreshLibrary() }
        }
    }

    // ---- tap tempo ------------------------------------------------------

    /** Live estimate while tapping; 0 when idle. */
    var tapBpm by mutableStateOf(0.0)
        private set

    /** Taps in the current run, for showing progress on the button. */
    var tapCount by mutableStateOf(0)
        private set

    /** The deck the current tap run belongs to; -1 when idle. */
    var tapDeck by mutableStateOf(-1)
        private set

    private val tapTimes = ArrayDeque<Double>()
    private var tapCommitJob: Job? = null

    /** A gap longer than this starts a new measurement rather than skewing one. */
    private val tapResetMs = 2500.0

    /** Quiet time after the last tap before the result is written. */
    private val tapCommitMs = 1800L

    /** Taps needed before the estimate is trusted enough to move the grid. */
    private val tapMinimum = 4

    /**
     * Taps a tempo in by hand, for tracks the analyser reads wrong rather
     * than merely offset.
     *
     * The estimate is the total span divided by the number of intervals, not
     * the last interval: one clumsy tap then costs a fraction of the error it
     * would otherwise, and the value settles as tapping continues. It is
     * pushed to the deck as you go so the grid lines move under the tapping,
     * and only written to the library once the tapping stops - otherwise
     * every tap would cost a database round trip.
     */
    fun tapTempo(deckIndex: Int) {
        val track = decks[deckIndex].track ?: return
        val now = System.nanoTime() / 1_000_000.0

        // The run in progress belongs to the other deck: finish it (commit or
        // revert, as its own quiet timeout would have) before starting fresh,
        // so the two decks' taps never merge into one measurement.
        if (tapDeck != -1 && tapDeck != deckIndex) {
            tapCommitJob?.cancel()
            commitTap(tapDeck)
        }
        tapDeck = deckIndex

        if (tapTimes.isNotEmpty() && now - tapTimes.last() > tapResetMs) tapTimes.clear()
        tapTimes.addLast(now)
        // A rolling window: a tempo drifting over a long tap-in should follow
        // the recent taps rather than average in the first ones forever.
        while (tapTimes.size > 8) tapTimes.removeFirst()
        tapCount = tapTimes.size

        if (tapTimes.size >= 2) {
            val span = tapTimes.last() - tapTimes.first()
            val bpm = if (span > 0) 60_000.0 * (tapTimes.size - 1) / span else 0.0
            if (bpm in 40.0..250.0) {
                tapBpm = bpm
                if (tapTimes.size >= tapMinimum) {
                    NativeEngine.nativeSetBeatGrid(deckIndex, bpm, track.firstBeat)
                }
            }
        }

        tapCommitJob?.cancel()
        tapCommitJob = viewModelScope.launch {
            delay(tapCommitMs)
            commitTap(deckIndex)
        }
    }

    /** Writes the tapped tempo through, or discards a run that was too short. */
    private fun commitTap(deckIndex: Int) {
        val bpm = tapBpm
        val enough = tapTimes.size >= tapMinimum
        tapTimes.clear()
        tapCount = 0
        tapBpm = 0.0
        tapDeck = -1
        val track = decks[deckIndex].track ?: return
        if (!enough || bpm !in 40.0..250.0) {
            // Put the grid back the way it was; a couple of stray taps must
            // not leave the deck on a tempo nobody asked for.
            NativeEngine.nativeSetBeatGrid(deckIndex, track.bpm, track.firstBeat)
            return
        }
        applyGrid(track, bpm, track.firstBeat)
        scanStatus = "Tapped %.2f BPM".format(bpm)
    }

    /** Throws away the stored analysis and runs it again. */
    fun reanalyze(track: TrackEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) { scanStatus = "Re-analysing ${track.title}" }
            val pcm = cache.pcmFile(track.key)
            if (!cache.has(track.key)) {
                // Same per-key lock as ensureDecoded so this cannot decode
                // alongside a prefetch of the same track.
                decodeLocks.getOrPut(track.key) { Mutex() }.withLock {
                    if (!cache.has(track.key)) {
                        TrackDecoder.decode(getApplication(), Uri.parse(track.uri), pcm) ?: return@launch
                    }
                }
            }
            val out = DoubleArray(5)
            val ok = NativeEngine.nativeAnalyze(
                pcm.absolutePath, track.rate, cache.waveformFile(track.key).absolutePath, out,
            )
            if (ok) {
                library.updateAnalysis(track.id, out[0], out[1], out[2], out[3])
                val updated = track.copy(
                    bpm = out[0], firstBeat = out[1], peak = out[2], analyzed = true,
                )
                withContext(Dispatchers.Main) {
                    applyTrackEdit(updated)
                    scanStatus = "%s: %.1f BPM".format(track.title, out[0])
                    refreshLibrary()
                }
            }
        }
    }

    /** Pushes an edited track into any deck currently holding it. */
    private fun applyTrackEdit(updated: TrackEntry) {
        if (selectedTrack?.id == updated.id) selectedTrack = updated
        decks.forEachIndexed { i, d ->
            if (d.track?.id == updated.id) {
                NativeEngine.nativeSetBeatGrid(i, updated.bpm, updated.firstBeat)
                updateDeck(i) { it.copy(track = updated) }
            }
        }
    }

    // ---- crates ---------------------------------------------------------

    fun refreshCrates() {
        viewModelScope.launch(Dispatchers.IO) {
            val list = library.crates()
            withContext(Dispatchers.Main) { crates = list }
        }
    }

    fun createCrate(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            library.createCrate(name.trim())
            val list = library.crates()
            withContext(Dispatchers.Main) { crates = list }
        }
    }

    fun selectCrate(crate: Crate?) {
        activeCrate = crate
        refreshLibrary()
    }

    fun addSelectedToCrate(crate: Crate) {
        val t = selectedTrack ?: return
        viewModelScope.launch(Dispatchers.IO) {
            library.addToCrate(crate.id, t.id)
            val list = library.crates()
            withContext(Dispatchers.Main) {
                crates = list
                scanStatus = "Added ${t.title} to ${crate.name}"
            }
        }
    }

    private fun updateDeck(index: Int, transform: (DeckUi) -> DeckUi) {
        decks = decks.mapIndexed { i, d -> if (i == index) transform(d) else d }
    }

    override fun onCleared() {
        if (debugHost === this) debugHost = null
        pollJob?.cancel()
        NativeEngine.nativeStopDevice()
        UsbAudio.closeConnection()
        super.onCleared()
    }
}
