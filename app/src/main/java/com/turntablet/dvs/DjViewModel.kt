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
import com.turntablet.dvs.data.Crate
import com.turntablet.dvs.data.Library
import com.turntablet.dvs.data.RekordboxImporter
import com.turntablet.dvs.data.Source
import com.turntablet.dvs.data.Scanner
import com.turntablet.dvs.data.TrackEntry
import com.turntablet.dvs.data.Waveform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
    }

    val library = Library(app)
    private val cache = PcmCache(app)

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
    private val scopeBufs = Array(NUM_DECKS) { FloatArray(SCOPE_POINTS * 2) }
    private var pollJob: Job? = null
    private var prefetchJob: Job? = null

    init {
        NativeEngine.nativeInit(44100, NUM_DECKS)
        timecodeFormats = NativeEngine.nativeTimecodeFormats().toList()
            .chunked(2).mapNotNull { if (it.size == 2) it[0] to it[1] else null }
        NativeEngine.nativeSetTimecodeFormat(timecodeFormat, phono)
        refreshLibrary()
        refreshCrates()
        refreshSources()
        startPolling()
    }

    // ---- polling --------------------------------------------------------

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            while (true) {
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

    /** Opens a Native Instruments interface, asking for USB permission first. */
    fun connectNativeInstruments(context: Context, device: UsbDevice, rate: Int = sampleRate) {
        lastNiDevice = device
        UsbAudio.requestPermission(context, device) { granted ->
            if (!granted) {
                audio = audio.copy(connected = false, error = "USB permission denied")
                return@requestPermission
            }
            viewModelScope.launch(Dispatchers.IO) {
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
    fun connectAndroidAudio(outId: Int, inId: Int, rate: Int = 48000) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = NativeEngine.nativeStartAAudio(outId, inId, rate)
            withContext(Dispatchers.Main) { refreshAudioStatus(ok) }
        }
    }

    fun disconnectAudio() {
        NativeEngine.nativeStopDevice()
        UsbAudio.closeConnection()
        audio = AudioStatus()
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

    fun refreshLibrary() {
        viewModelScope.launch(Dispatchers.IO) {
            val list = library.browse(searchTerm, sortBy, activeSource?.id, activeCrate?.id)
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
        viewModelScope.launch(Dispatchers.IO) {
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
                purging = false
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
        }
    }

    fun setSearch(term: String) {
        searchTerm = term
        refreshLibrary()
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
        viewModelScope.launch(Dispatchers.IO) {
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
                    r.added == 0 -> "rekordbox: nothing imported"
                    else -> buildString {
                        append("rekordbox: ${r.added} tracks")
                        if (r.withGrid > 0) append(", ${r.withGrid} grids")
                        if (r.withCues > 0) append(", ${r.withCues} cued")
                        if (r.playlists > 0) append(", ${r.playlists} playlists")
                        if (r.missing > 0) {
                            append(", ${r.missing} missing")
                            // Naming where they were missing is far more use
                            // than a bare count when a stick misbehaves.
                            if (r.problems.isNotEmpty()) {
                                append(" (${r.problems.joinToString(", ").take(80)})")
                            }
                        }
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
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) { scanStatus = "Scanning..." }
            val n = Scanner.scanTree(context, treeUri, library) { found, name ->
                viewModelScope.launch(Dispatchers.Main) { scanStatus = "$found: $name" }
            }
            withContext(Dispatchers.Main) {
                scanStatus = "Added $n tracks"
                refreshSources()
                refreshLibrary()
            }
            analyzePending()
        }
    }

    /** Selecting a track starts decoding it, so dropping it on a deck is instant. */
    fun selectTrack(t: TrackEntry?) {
        selectedTrack = t
        if (t == null) return
        prefetchJob?.cancel()
        prefetchJob = viewModelScope.launch(Dispatchers.IO) {
            ensureDecoded(t)
        }
    }

    private fun ensureDecoded(t: TrackEntry, onProgress: ((Float) -> Unit)? = null): TrackEntry? {
        val pcm = cache.pcmFile(t.key)
        var entry = t
        if (!cache.has(t.key)) {
            val decoded = TrackDecoder.decode(
                getApplication(), Uri.parse(t.uri), pcm, onProgress,
            ) ?: return null
            if (decoded.rate != t.rate) {
                entry = t.copy(rate = decoded.rate)
                library.upsertTrack(entry)
            }
            cache.trim(keepKey = t.key)
        } else {
            cache.touch(t.key)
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
        return entry
    }

    /** Analyses anything imported but not yet analysed, one at a time in the background. */
    fun analyzePending() {
        viewModelScope.launch(Dispatchers.IO) {
            val pending = library.unanalyzed()
            for ((i, t) in pending.withIndex()) {
                withContext(Dispatchers.Main) {
                    scanStatus = "Analysing ${i + 1}/${pending.size}: ${t.title}"
                }
                ensureDecoded(t)
            }
            withContext(Dispatchers.Main) {
                scanStatus = if (pending.isEmpty()) "" else "Analysis complete"
                refreshLibrary()
            }
        }
    }

    // ---- deck control ---------------------------------------------------

    fun loadToDeck(deckIndex: Int, t: TrackEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) {
                updateDeck(deckIndex) { it.copy(loading = true, loadProgress = 0f, track = t) }
            }

            val entry = ensureDecoded(t) { p ->
                viewModelScope.launch(Dispatchers.Main) {
                    updateDeck(deckIndex) { it.copy(loadProgress = p) }
                }
            }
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
        d.track?.let { library.setCue(it.id, index, pos) }
        updateDeck(deckIndex) {
            it.copy(cues = it.cues.toMutableList().also { c -> c[index] = pos })
        }
    }

    fun jumpToCue(deckIndex: Int, index: Int) = NativeEngine.nativeJumpToCue(deckIndex, index)

    fun clearCue(deckIndex: Int, index: Int) {
        NativeEngine.nativeClearCue(deckIndex, index)
        decks[deckIndex].track?.let { library.clearCue(it.id, index) }
        updateDeck(deckIndex) {
            it.copy(cues = it.cues.toMutableList().also { c -> c[index] = -1.0 })
        }
    }

    fun recue(deckIndex: Int) = NativeEngine.nativeCueTo(deckIndex, 0.0)

    fun autoLoop(deckIndex: Int, beats: Double) = NativeEngine.nativeAutoLoop(deckIndex, beats)
    fun clearLoop(deckIndex: Int) = NativeEngine.nativeClearLoop(deckIndex)
    fun setLoopEnabled(deckIndex: Int, on: Boolean) =
        NativeEngine.nativeSetLoopEnabled(deckIndex, on)

    // ---- track editing --------------------------------------------------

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
    fun setGridHere(deckIndex: Int) {
        val d = decks[deckIndex]
        val track = d.track ?: return
        if (track.bpm <= 0) return

        // Fold the position back into the first beat period so the anchor
        // stays near the start of the track.
        val beat = 60.0 / track.bpm
        var first = d.position % beat
        if (first < 0) first += beat

        val updated = track.copy(firstBeat = first)
        NativeEngine.nativeSetBeatGrid(deckIndex, updated.bpm, first)
        viewModelScope.launch(Dispatchers.IO) {
            library.updateAnalysis(updated.id, updated.bpm, first, updated.peak, updated.duration)
            withContext(Dispatchers.Main) {
                applyTrackEdit(updated)
                refreshLibrary()
            }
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
        if (track.bpm <= 0) return
        val beat = 60.0 / track.bpm
        var first = (track.firstBeat + seconds) % beat
        if (first < 0) first += beat
        applyGrid(track, track.bpm, first)
    }

    /** Nudges the grid by a fraction of a beat, for musical rather than absolute moves. */
    fun nudgeGridBeats(track: TrackEntry, beats: Double) {
        if (track.bpm <= 0) return
        nudgeGrid(track, beats * 60.0 / track.bpm)
    }

    /** Writes a grid change through to the database and to any deck playing it. */
    private fun applyGrid(track: TrackEntry, bpm: Double, firstBeat: Double) {
        val updated = track.copy(bpm = bpm, firstBeat = firstBeat, analyzed = true)
        // Reach the decks first: the edit should be audible on the next loop,
        // not after a database round trip.
        for (i in decks.indices) {
            if (decks[i].track?.id == track.id) {
                NativeEngine.nativeSetBeatGrid(i, bpm, firstBeat)
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            library.updateAnalysis(updated.id, bpm, firstBeat, updated.peak, updated.duration)
            withContext(Dispatchers.Main) {
                applyTrackEdit(updated)
                refreshLibrary()
            }
        }
    }

    /** Throws away the stored analysis and runs it again. */
    fun reanalyze(track: TrackEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) { scanStatus = "Re-analysing ${track.title}" }
            val pcm = cache.pcmFile(track.key)
            if (!cache.has(track.key)) {
                TrackDecoder.decode(getApplication(), Uri.parse(track.uri), pcm) ?: return@launch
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
        pollJob?.cancel()
        NativeEngine.nativeStopDevice()
        UsbAudio.closeConnection()
        super.onCleared()
    }
}
