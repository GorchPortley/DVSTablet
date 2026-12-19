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
import com.turntablet.dvs.data.Group
import com.turntablet.dvs.data.CamelotKey
import com.turntablet.dvs.data.Keys
import com.turntablet.dvs.data.Library
import com.turntablet.dvs.data.MemoryPoint
import com.turntablet.dvs.data.PlexApi
import com.turntablet.dvs.data.PlexPrefs
import com.turntablet.dvs.data.PlexServer
import com.turntablet.dvs.data.PlexStore
import com.turntablet.dvs.data.RekordboxImporter
import com.turntablet.dvs.data.Source
import com.turntablet.dvs.data.Scanner
import com.turntablet.dvs.data.Settings
import com.turntablet.dvs.data.TrackEntry
import com.turntablet.dvs.data.Waveform
import com.turntablet.dvs.data.TagCount
import com.turntablet.dvs.data.normaliseTags
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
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
    /** T-067: needle-drop cue zones are on and the deck is in REL. */
    val cueZones: Boolean = false,
    /** T-073: slip is on and the deck is not in ABS (hot cue presses are holds). */
    val slip: Boolean = false,
    /** T-073: where the track would be under an active slip event; -1 with none. */
    val slipPosition: Double = -1.0,
    /** T-082: the track's memory cues and saved loops, in time order. */
    val memory: List<MemoryPoint> = emptyList(),
)

data class AudioStatus(
    val connected: Boolean = false,
    val name: String = "No audio device",
    val error: String = "",
    val sampleRate: Int = 0,
    val inputChannels: Int = 0,
    val outputChannels: Int = 0,
)

/** Everything the Plex sheet shows. */
data class PlexUi(
    val linked: Boolean = false,
    /** The code to type in at plex.tv/link while a sign-in is waiting. */
    val code: String = "",
    val servers: List<PlexServer> = emptyList(),
    val serverName: String = "",
    val connected: Boolean = false,
    /** Hand-typed server address, tried before anything plex.tv advertises. */
    val address: String = "",
    val status: String = "",
    val busy: Boolean = false,
    val offlineCount: Int = 0,
    val offlineBytes: Long = 0,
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

    // T-068: read-only copy of library.db BEFORE it is opened (and maybe upgraded).
    private val preUpgradeGuard = com.turntablet.dvs.data.AutoBackup.preUpgradeSnapshot(app, Settings(app))
    val library = Library(app)
    private val cache = PcmCache(app)
    private val plexPrefs = PlexPrefs(app)
    private val plexThumbs = com.turntablet.dvs.data.PlexThumbs(app)
    private val plexApi = PlexApi(plexPrefs.clientId, plexThumbs)
    private val plexStore = PlexStore(app)
    private val settings = Settings(app)

    init {
        // Plex covers: the thumb paths saved at sync, fetched on demand off the main thread.
        AlbumArt.remote = object : AlbumArt.Remote {
            override fun thumbFor(key: String) = plexThumbs.thumbFor(key)
            override fun fetch(thumb: String): ByteArray? {
                val base = plexPrefs.base.takeIf { it.isNotEmpty() } ?: return null
                val token = plexPrefs.server?.token ?: return null
                return plexApi.photo(base, token, thumb)
            }
        }
    }

    /** USB MIDI controllers (T-039); actions arrive through [ViewModelControls]. */
    val controller = com.turntablet.dvs.control.ControllerHost(
        app, settings, com.turntablet.dvs.control.ViewModelControls(this),
    )

    /** Where cached album art lives; the library rows read from here. */
    val artDir: java.io.File get() = cache.cacheDir

    var decks by mutableStateOf(List(NUM_DECKS) { DeckUi(it) })
        private set
    // ---- harmonic key matching (T-071) ----------------------------------

    /** The deck most recently seen to start playing; the key match follows it. */
    private var keyRefDeck = -1
    private var wasPlaying = BooleanArray(NUM_DECKS)

    /**
     * T-074: per-deck MT (master tempo / key lock), saved. Declared here
     * because the key match below reads it from the first poll: a deck
     * with MT on keeps its original key whatever its pitch.
     */
    var keyLockDecks by mutableStateOf(List(NUM_DECKS) { settings.getBool(Settings.keyLock(it), false) })
        private set

    fun toggleKeyLock(deckIndex: Int) {
        val on = !keyLockDecks[deckIndex]
        keyLockDecks = keyLockDecks.toMutableList().also { it[deckIndex] = on }
        NativeEngine.nativeSetKeyLock(deckIndex, on)
        settings.putBool(Settings.keyLock(deckIndex), on)
    }

    /** T-074 "MT quality", app-wide and saved: false = High (Signalsmith), true = Light (WSOLA). */
    var keyLockLight by mutableStateOf(settings.getBool(Settings.KEY_LOCK_LIGHT, false))
        private set

    /** Named `toggle...`: a `setKeyLockLight` would clash with the property's setter. */
    fun toggleKeyLockQuality() {
        keyLockLight = !keyLockLight
        NativeEngine.nativeSetKeyLockQuality(if (keyLockLight) 1 else 0)
        settings.putBool(Settings.KEY_LOCK_LIGHT, keyLockLight)
    }

    /** T-076 Appearance (ui.APPEARANCE_*): warm dark (default), light, or follow system. Saved. */
    var appearance by mutableStateOf(settings.getInt(Settings.APPEARANCE, 0))
        private set

    /** Named `choose...`: a `setAppearance` would clash with the property's setter. */
    fun chooseAppearance(mode: Int) {
        appearance = mode
        settings.putInt(Settings.APPEARANCE, mode)
    }

    init {
        keyLockDecks.forEachIndexed { i, on -> if (on) NativeEngine.nativeSetKeyLock(i, true) }
        if (keyLockLight) NativeEngine.nativeSetKeyLockQuality(1)
    }

    /** Camelot key of the reference deck, moved by its pitch (unless MT is on), or null. */
    var keyReference by mutableStateOf<CamelotKey?>(null)
        private set

    var keyCamelot by mutableStateOf(settings.getBool("library_key_camelot", true))
        private set

    fun toggleKeyFormat() {
        keyCamelot = !keyCamelot
        settings.putBool("library_key_camelot", keyCamelot)
    }

    private fun deckIsPlaying(d: DeckUi) =
        if (d.mode == NativeEngine.MODE_INTERNAL) d.playing else abs(d.pitch) > 0.1

    // ---- played history (T-069) ------------------------------------------

    /** Start time of the current play session (app start, or the last NEW SESSION). */
    private var historySession = System.currentTimeMillis()

    /** Tracks played for 30 s in this session; the library dims them. */
    var playedIds by mutableStateOf<Set<Long>>(emptySet())
        private set

    /** Play time per track while a HISTORY session is open. */
    var historyTimes by mutableStateOf<Map<Long, Long>>(emptyMap())
        private set

    private val playedSec = DoubleArray(NUM_DECKS)
    private val playedTrack = LongArray(NUM_DECKS) { -1L }
    private val playedLogged = BooleanArray(NUM_DECKS)
    private var playedTickNs = 0L

    /** UI-side only (poll loop): counts seconds each deck has really played its track. */
    private fun updatePlayed(list: List<DeckUi>) {
        val now = System.nanoTime()
        val dt = if (playedTickNs == 0L) 0.0 else ((now - playedTickNs) / 1e9).coerceAtMost(0.25)
        playedTickNs = now
        for (d in list) {
            val id = d.track?.id ?: -1L
            if (id != playedTrack[d.index]) {
                playedTrack[d.index] = id
                playedSec[d.index] = 0.0
                playedLogged[d.index] = false
            }
            if (id < 0 || playedLogged[d.index] || !deckIsPlaying(d)) continue
            playedSec[d.index] += dt
            if (playedSec[d.index] >= 30.0) {
                playedLogged[d.index] = true
                val session = historySession
                val at = System.currentTimeMillis()
                playedIds = playedIds + id
                viewModelScope.launch(Dispatchers.IO) {
                    library.addHistory(id, at, session)
                    if (facet == "history") withContext(Dispatchers.Main) { refreshLibrary() }
                }
            }
        }
    }

    /** NEW SESSION: later plays go under a new history entry and the library dimming starts over. */
    fun newHistorySession() {
        historySession = System.currentTimeMillis()
        playedIds = emptySet()
        scanStatus = "New session started"
    }

    private fun historyLabel(session: Long): String =
        java.text.SimpleDateFormat("EEE d MMM HH:mm", java.util.Locale.getDefault()).format(java.util.Date(session))

    private fun updateKeyReference(list: List<DeckUi>) {
        for (d in list) {
            val p = deckIsPlaying(d)
            if (p && !wasPlaying[d.index]) keyRefDeck = d.index
            wasPlaying[d.index] = p
        }
        var ref = list.getOrNull(keyRefDeck)
        if (ref == null || !deckIsPlaying(ref)) ref = list.firstOrNull { deckIsPlaying(it) }
        val base = ref?.track?.let { Keys.parse(it.musicalKey) }
        val ratio = if (ref == null || keyLockDecks.getOrElse(ref.index) { false }) 1.0
        else if (ref.mode == NativeEngine.MODE_INTERNAL) ref.internalPitch else abs(ref.pitch)
        val next = base?.let { Keys.shift(it, Keys.semitones(ratio)) }
        if (next != keyReference) {
            keyReference = next
            if (searchTerm.contains("key:match", ignoreCase = true)) refreshLibrary()
        }
    }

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
    /** "Unsorted" view (T-055): tracks in none of the user's crates. Exclusive with [activeCrate]. */
    var unsortedView by mutableStateOf(false)
        private set
    var unsortedCount by mutableStateOf(0)
        private set
    /** Saved searches shown as outlined chips after the folders (T-062). */
    var smartCrates by mutableStateOf<List<com.turntablet.dvs.data.SmartCrate>>(emptyList())
        private set
    /** The crate-strip folder that is expanded ("" = none); remembered in Settings. */
    var openCrateFolder by mutableStateOf(settings.getString(Settings.LIBRARY_CRATE_FOLDER, ""))
        private set
    /** After the next browse, select the first row (bulk filing out of Unsorted). */
    private var selectFirstAfterBrowse = false
    var searchTerm by mutableStateOf("")
        private set
    var sortBy by mutableStateOf("artist")
        private set
    var selectedTrack by mutableStateOf<TrackEntry?>(null)
        private set

    /**
     * What the library list is grouped by: "tracks" for the flat list, a
     * column ("artist", "album", "label", "genre"), or "playlist" /
     * "collection" for crates a Plex sync owns.
     */
    var facet by mutableStateOf("tracks")
        private set

    /** The rows of the grouped view - artists, labels, playlists... */
    var groups by mutableStateOf<List<Group>>(emptyList())
        private set

    /** The group that has been opened, or null while the groups themselves are listed. */
    var drill by mutableStateOf<String?>(null)
        private set

    var plex by mutableStateOf(PlexUi())
        private set

    /** Cache keys of the Plex tracks whose files are held on the tablet. */
    var offlineKeys by mutableStateOf<Set<String>>(emptySet())
        private set
    var offlineBusy by mutableStateOf(false)
        private set

    /** ON TABLET: hide Plex tracks that are not held offline (T-047). */
    var onTablet by mutableStateOf(settings.getBool(Settings.LIBRARY_ON_TABLET, false))
        private set

    /** Multi-select mode (T-047): [selection] in tap order, [selectedGroups] the ticked group rows. */
    var selectMode by mutableStateOf(false)
        private set
    var selection by mutableStateOf<List<TrackEntry>>(emptyList())
        private set
    var selectedGroups by mutableStateOf<Set<String>>(emptySet())
        private set
    /** Last filing batch (crate id, newly added track ids) for UNDO (T-056). */
    var lastBatch by mutableStateOf<Pair<Long, List<Long>>?>(null)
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

    /** Which page was showing (false = MIX) and the waveform zoom; both persist. */
    var libraryView by mutableStateOf(false)
        private set
    var zoomSeconds by mutableStateOf(8.0)
        private set

    /** First visible row of the track list when last seen, restored once after launch. */
    var savedScrollIndex = 0
        private set

    /** Saved ids waiting for their lists to load before they can be resolved. */
    private var pendingSourceId = -1L
    private var pendingCrateId = -1L

    /** Named `show...`/`select...`: a `setLibraryView` would clash with the property's setter. */
    fun showLibrary(on: Boolean) {
        libraryView = on
        settings.putBool(Settings.LIBRARY_VIEW, on)
    }

    /**
     * T-083: open control tab per deck in the stacked mix layout, as the
     * tab's ordinal (ui.DeckTab). Kept here so it survives MIX/LIBRARY switches.
     */
    val deckTabs = mutableStateListOf(*IntArray(NUM_DECKS).toTypedArray())

    fun selectDeckTab(deck: Int, tab: Int) {
        if (deck !in 0 until NUM_DECKS) return
        deckTabs[deck] = tab
        settings.putInt(Settings.DECK_TAB + deck, tab)
    }

    fun selectZoom(seconds: Double) {
        zoomSeconds = seconds
        settings.putInt(Settings.ZOOM_SECONDS, seconds.toInt())
    }

    fun rememberLibraryScroll(index: Int) {
        savedScrollIndex = index
        settings.putInt(Settings.LIBRARY_SCROLL, index)
    }

    private fun saveLibraryState() {
        settings.putString(Settings.LIBRARY_FACET, facet)
        settings.putString(Settings.LIBRARY_DRILL, drill ?: "")
        settings.putLong(Settings.LIBRARY_SOURCE_ID, activeSource?.id ?: pendingSourceId)
        settings.putLong(Settings.LIBRARY_CRATE_ID, activeCrate?.id ?: pendingCrateId)
        settings.putBool(Settings.LIBRARY_UNSORTED, unsortedView)
        settings.putString(Settings.LIBRARY_SORT, sortBy)
    }

    fun setInputGainDb(deck: Int, db: Int) {
        if (deck !in inputGainDb.indices) return
        val v = db.coerceIn(-24, 30) // T-087: negative = attenuation
        inputGainDb[deck] = v
        NativeEngine.nativeSetInputGain(deck, Math.pow(10.0, v / 20.0).toFloat())
        settings.putInt(Settings.inputGainDb(deck), v)
    }

    private val stateBuf = DoubleArray(NativeEngine.ST_SIZE)
    private val previewBuf = DoubleArray(NativeEngine.PV_SIZE)
    private val scopeBufs = Array(NUM_DECKS) { FloatArray(SCOPE_POINTS * 2) }
    /** T-067 zone-jump counts already reported; here because the poll starts in init. */
    private val zoneJumpsSeen = IntArray(NUM_DECKS)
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

    /**
     * T-085: one library query at a time. cancel() cannot stop a running
     * query, so on plain Dispatchers.IO repeated calls stacked up whole
     * 12k-row queries in parallel (up to 64 threads); both OOMs died inside
     * an already-cancelled one. Here a cancelled job still waiting never runs.
     * Must be declared BEFORE this init block: init calls refreshLibrary(),
     * and Kotlin initialises properties in source order (declared below, it
     * was still null there and the app crashed on start, 2026-12-15).
     */
    private val browseDispatcher = Dispatchers.IO.limitedParallelism(1)

    /**
     * Library refresh requests, conflated: however many arrive while a query
     * runs, exactly one more runs after it. Before this, each call cancelled
     * the running query and dropped its result, so a burst of calls (start-up
     * restore, Plex/offline/analysis updates) kept the list on "No tracks yet"
     * until the calls stopped. Declared above init, which starts the worker.
     */
    private val browseRequests = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    private var browseDebounceJob: Job? = null
    /** Bumped on the main thread per request; the worker clears [libraryLoading] only when it has caught up. */
    private var browseRequested = 0

    /** True while a library query is queued or running; the empty list then says "Loading". */
    var libraryLoading by mutableStateOf(true)
        private set

    init {
        // Runs every library query, one at a time, for the life of the ViewModel.
        viewModelScope.launch(browseDispatcher) {
            for (r in browseRequests) runBrowse()
        }
    }

    init {
        NativeEngine.nativeInit(44100, NUM_DECKS)
        timecodeFormats = NativeEngine.nativeTimecodeFormats().toList()
            .chunked(2).mapNotNull { if (it.size == 2) it[0] to it[1] else null }
        loadSettings(app)
        refreshLibrary()
        refreshQuickTags()
        refreshCrates()
        refreshSources()
        startPolling()
        controller.start()
        debugHost = this
        plex = PlexUi(
            linked = plexPrefs.userToken.isNotEmpty(),
            serverName = plexPrefs.server?.name ?: "",
            connected = plexPrefs.base.isNotEmpty(),
            address = plexPrefs.address,
        )
        viewModelScope.launch(Dispatchers.IO) { refreshOffline() }
    }

    /**
     * Restores the saved settings into the ViewModel state and the engine,
     * then re-opens the last Native Instruments interface if it is attached
     * and already permitted. Never raises a permission dialog.
     */
    private fun loadSettings(app: Application) {
        val savedFormat = settings.getString(Settings.TIMECODE_FORMAT, timecodeFormat)
        val savedPhono = settings.getBool(Settings.PHONO, phono)
        if (NativeEngine.nativeSetTimecodeFormat(savedFormat, savedPhono)) {
            timecodeFormat = savedFormat
            phono = savedPhono
        } else {
            NativeEngine.nativeSetTimecodeFormat(timecodeFormat, phono)
        }

        for (d in 0 until NUM_DECKS) {
            val inPair = settings.getInt(Settings.inputPair(d), deckInputPairs[d])
            val outPair = settings.getInt(Settings.outputPair(d), deckOutputPairs[d])
            val swap = settings.getBool(Settings.inputSwap(d), deckInputSwap[d])
            NativeEngine.nativeSetInputPair(d, inPair)
            NativeEngine.nativeSetOutputPair(d, outPair)
            NativeEngine.nativeSetInputSwap(d, swap)
            deckInputPairs = deckInputPairs.mapIndexed { i, v -> if (i == d) inPair else v }
            deckOutputPairs = deckOutputPairs.mapIndexed { i, v -> if (i == d) outPair else v }
            deckInputSwap = deckInputSwap.mapIndexed { i, v -> if (i == d) swap else v }
        }
        for (d in inputGainDb.indices) {
            val db = settings.getInt(Settings.inputGainDb(d), 0).coerceIn(-24, 30)
            inputGainDb[d] = db
            NativeEngine.nativeSetInputGain(d, Math.pow(10.0, db / 20.0).toFloat())
        }

        previewPair = settings.getInt(Settings.PREVIEW_PAIR, previewPair)
        NativeEngine.nativeSetPreviewPair(previewPair)

        alignmentOverride = settings.getInt(Settings.ALIGNMENT_OVERRIDE, alignmentOverride)
        outOffsetOverride = settings.getInt(Settings.OUT_OFFSET_OVERRIDE, outOffsetOverride)
        outQueueDepth = settings.getInt(Settings.OUT_QUEUE_DEPTH, outQueueDepth)
        sampleRate = settings.getInt(Settings.SAMPLE_RATE, sampleRate)
        bufferFrames = settings.getInt(Settings.BUFFER_FRAMES, bufferFrames)
        blockFrames = settings.getInt(Settings.BLOCK_FRAMES, blockFrames)

        libraryView = settings.getBool(Settings.LIBRARY_VIEW, false)
        for (i in 0 until NUM_DECKS) deckTabs[i] = settings.getInt(Settings.DECK_TAB + i, 0)
        zoomSeconds = settings.getInt(Settings.ZOOM_SECONDS, 8).toDouble()
        savedScrollIndex = settings.getInt(Settings.LIBRARY_SCROLL, 0)
        facet = settings.getString(Settings.LIBRARY_FACET, facet)
        drill = settings.getString(Settings.LIBRARY_DRILL, "").ifEmpty { null }
        sortBy = settings.getString(Settings.LIBRARY_SORT, sortBy)
        pendingSourceId = settings.getLong(Settings.LIBRARY_SOURCE_ID, -1L)
        pendingCrateId = settings.getLong(Settings.LIBRARY_CRATE_ID, -1L)
        unsortedView = settings.getBool(Settings.LIBRARY_UNSORTED, false)
        if (unsortedView) pendingCrateId = -1L
        // A drilled playlist/collection is only reachable through its crate.
        if ((facet == "playlist" || facet == "collection") && pendingCrateId < 0) drill = null
        // The saved-device auto-connect lives in the last init block: it
        // needs deviceDispatcher and lastNiDevice, declared further down.
    }

    // ---- needle-drop cue zones (T-067) ---------------------------------

    /** App-wide; the engine applies it to decks in REL only. */
    var cueZones by mutableStateOf(false)
        private set

    /** Named `enable...`: a `setCueZones` would clash with the property's setter. */
    fun enableCueZones(on: Boolean) {
        cueZones = on
        NativeEngine.nativeSetCueZones(on)
        settings.putBool(Settings.CUE_ZONES, on)
    }

    /** Reads [stateBuf] just filled for [deck]; reports a new zone jump on the status line. */
    private fun noteZoneJump(deck: Int) {
        val jumps = stateBuf[NativeEngine.ST_ZONE_JUMPS].toInt()
        if (jumps == zoneJumpsSeen[deck]) return
        zoneJumpsSeen[deck] = jumps
        val zone = stateBuf[NativeEngine.ST_ZONE_LAST].toInt() + 1
        scanStatus = "Deck ${deck + 1}: Zone $zone -> cue $zone"
    }

    init {
        if (settings.getBool(Settings.CUE_ZONES, false)) enableCueZones(true)
    }

    // ---- polling --------------------------------------------------------

    private var deviceCheckTick = 0

    /**
     * T-080: false while the activity is stopped (backgrounded, screen off).
     * Compose's frame clock is paused then, and every poll-tick state write
     * was retained until the next frame: ~13 MB of Java heap per 20 s, an
     * OutOfMemoryError after ~15-30 min left idle. Played-time and key
     * tracking keep running; only the display state stops being written.
     */
    var uiStarted = true
        private set

    fun onUiStarted() { uiStarted = true }
    fun onUiStopped() { uiStarted = false }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            while (true) {
                NativeEngine.nativeGetPreviewState(previewBuf)
                if (uiStarted) {
                    previewPosition = previewBuf[NativeEngine.PV_POSITION]
                    previewDuration = previewBuf[NativeEngine.PV_DURATION]
                    previewPlaying = previewBuf[NativeEngine.PV_PLAYING] != 0.0
                }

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
                        cueZones = stateBuf[NativeEngine.ST_ZONES] != 0.0,
                        slip = stateBuf[NativeEngine.ST_SLIP] != 0.0,
                        slipPosition = stateBuf[NativeEngine.ST_SLIP_POS],
                    ).also { noteZoneJump(i) }
                }
                if (uiStarted) decks = updated
                updateKeyReference(updated)
                updatePlayed(updated)
                if (++deviceCheckTick >= 30) { // about once a second
                    deviceCheckTick = 0
                    if (audio.connected && !NativeEngine.nativeDeviceRunning()) {
                        audio = audio.copy(connected = false,
                            error = "Audio interface disconnected - reconnect it")
                    }
                }
                delay(33) // ~30 Hz is plenty for a display
            }
        }
    }

    // ---- audio device ---------------------------------------------------

    fun niDevices(context: Context): List<CaiaqDeviceInfo> = UsbAudio.findDevices(context)
    fun outputEndpoints(context: Context): List<AudioEndpoint> = AudioDevices.outputs(context)
    fun inputEndpoints(context: Context): List<AudioEndpoint> = AudioDevices.inputs(context)

    private var lastNiDevice: UsbDevice? = null
    /** deviceName of the USB interface (NI or Pioneer) that is currently connected. */
    private var activeUsbName: String? = null

    /** The system reported [device] unplugged: stop the stream if it was ours. */
    fun onUsbDetached(device: UsbDevice) {
        if (device.vendorId != UsbAudio.VID_NATIVE_INSTRUMENTS && device.deviceName != activeUsbName) return
        activeUsbName = null
        viewModelScope.launch(deviceDispatcher) {
            NativeEngine.nativeStopDevice()
            UsbAudio.closeConnection()
            withContext(Dispatchers.Main) {
                audio = audio.copy(connected = false,
                    error = "Audio interface disconnected - reconnect it")
            }
        }
    }

    /**
     * Forces a caiaq data alignment mode and re-opens the interface.
     * Alignment is negotiated at open time, so it cannot be changed on a
     * live stream. Named `apply...` because a `setAlignmentOverride` would
     * collide with the property's own generated setter.
     */
    fun applyAlignmentOverride(context: Context, mode: Int) {
        alignmentOverride = mode
        settings.putInt(Settings.ALIGNMENT_OVERRIDE, mode)
        lastNiDevice?.let { connectNativeInstruments(context, it) }
    }

    /** Sets the output URB queue depth and re-opens the interface. */
    fun applyOutQueueDepth(context: Context, urbs: Int) {
        outQueueDepth = urbs
        settings.putInt(Settings.OUT_QUEUE_DEPTH, urbs)
        lastNiDevice?.let { connectNativeInstruments(context, it) }
    }

    /** Sets the interface sample rate and re-opens it. */
    fun applySampleRate(context: Context, hz: Int) {
        sampleRate = hz
        settings.putInt(Settings.SAMPLE_RATE, hz)
        lastNiDevice?.let { connectNativeInstruments(context, it) }
    }

    /** Sets the output ring cushion (buffer size) and re-opens. */
    fun applyBufferFrames(context: Context, frames: Int) {
        bufferFrames = frames
        settings.putInt(Settings.BUFFER_FRAMES, frames)
        lastNiDevice?.let { connectNativeInstruments(context, it) }
    }

    /** Sets the engine period and re-opens. */
    fun applyBlockFrames(context: Context, frames: Int) {
        blockFrames = frames
        settings.putInt(Settings.BLOCK_FRAMES, frames)
        lastNiDevice?.let { connectNativeInstruments(context, it) }
    }

    /** Forces the output byte phase and re-opens the interface. */
    fun applyOutOffsetOverride(context: Context, bytes: Int) {
        outOffsetOverride = bytes
        settings.putInt(Settings.OUT_OFFSET_OVERRIDE, bytes)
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
            settings.putInt(Settings.LAST_NI_PRODUCT_ID, device.productId)
            activeUsbName = device.deviceName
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

    // ---- Pioneer DJM mixers and the USB probe report (T-040) ----

    /** Decks on the mixer's LINE inputs rather than PHONO. Applied when the mixer connects. */
    var pioneerLineInputs by mutableStateOf(false)
    /** Where the last USB probe report was written, or why it was not. */
    var usbProbeStatus by mutableStateOf("")
        private set

    fun pioneerDevices(context: Context) = UsbAudio.findPioneerDevices(context)
    fun usbDevices(context: Context) = UsbAudio.allDevices(context)

    /**
     * Opens a Pioneer DJM mixer as the audio interface. Each deck's routing
     * pairs become mixer routing (capture pair -> that channel's PHONO/LINE,
     * output pair -> that channel's USB input) at connect time.
     */
    fun connectPioneer(context: Context, device: UsbDevice) {
        lastNiDevice = null // the NI re-open hooks must not grab the mixer
        val ins = deckInputPairs.toIntArray()
        val outs = deckOutputPairs.toIntArray()
        val line = pioneerLineInputs
        UsbAudio.requestPermission(context, device) { granted ->
            if (!granted) {
                audio = audio.copy(connected = false, error = "USB permission denied")
                return@requestPermission
            }
            activeUsbName = device.deviceName
            settings.putInt(Settings.LAST_PIONEER_ID, (device.vendorId shl 16) or device.productId)
            viewModelScope.launch(deviceDispatcher) {
                NativeEngine.nativeStopDevice()
                val fd = UsbAudio.openFd(context, device)
                if (fd < 0) {
                    withContext(Dispatchers.Main) {
                        audio = audio.copy(connected = false, error = "Could not open USB device")
                    }
                    return@launch
                }
                val ok = NativeEngine.nativeStartPioneer(fd, device.vendorId, device.productId,
                    sampleRate, ins, outs, line, bufferFrames, blockFrames)
                withContext(Dispatchers.Main) { refreshAudioStatus(ok) }
            }
        }
    }

    /**
     * A USB device was attached: if it is the Pioneer DJM that was connected
     * last time, is in the native table, and permission is already held,
     * reconnect it. Never prompts.
     */
    fun autoConnectPioneer(context: Context, device: UsbDevice) {
        val saved = settings.getInt(Settings.LAST_PIONEER_ID, -1)
        if (saved != ((device.vendorId shl 16) or device.productId)) return
        if (NativeEngine.nativePioneerModelName(device.vendorId, device.productId).isEmpty()) return
        if (!UsbAudio.hasPermission(context, device)) return
        connectPioneer(context, device)
    }

    /** Re-sends the mixer routing after a pair change; a no-op unless a Pioneer is streaming. */
    private fun reroutePioneer() {
        val ins = deckInputPairs.toIntArray()
        val outs = deckOutputPairs.toIntArray()
        val line = pioneerLineInputs
        viewModelScope.launch(deviceDispatcher) { NativeEngine.nativePioneerReroute(ins, outs, line) }
    }

    /** Appends a probe report for [device] to files/usb-probe.txt. */
    fun runUsbProbe(context: Context, device: UsbDevice) {
        val ins = deckInputPairs.toIntArray()
        val outs = deckOutputPairs.toIntArray()
        val line = pioneerLineInputs
        usbProbeStatus = "Probing ${device.productName ?: device.deviceName}..."
        UsbAudio.requestPermission(context, device) { granted ->
            if (!granted) {
                usbProbeStatus = "USB permission denied - the probe needs it"
                return@requestPermission
            }
            viewModelScope.launch(deviceDispatcher) {
                val msg = runCatching {
                    val text = UsbAudio.probe(context, device, ins, outs, line)
                    val dir = getApplication<Application>().getExternalFilesDir(null)
                    val out = java.io.File(dir, "usb-probe.txt")
                    out.appendText(text)
                    "Probe report added to ${out.absolutePath}"
                }.getOrElse { "Probe failed: ${it.message}" }
                withContext(Dispatchers.Main) { usbProbeStatus = msg }
            }
        }
    }

    /** Falls back to Android's own audio stack (built-in, or a class-compliant interface). */
    fun connectAndroidAudio(outId: Int, inId: Int, rate: Int = 48000, statusNote: String? = null) {
        settings.putInt(Settings.LAST_AAUDIO_OUT, outId)
        settings.putInt(Settings.LAST_AAUDIO_IN, inId)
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
                settings.putString(Settings.TIMECODE_FORMAT, format)
                settings.putBool(Settings.PHONO, isPhono)
            }
        }
    }

    fun setInputPair(deck: Int, pair: Int) {
        NativeEngine.nativeSetInputPair(deck, pair)
        deckInputPairs = deckInputPairs.mapIndexed { i, v -> if (i == deck) pair else v }
        settings.putInt(Settings.inputPair(deck), pair)
        reroutePioneer()
    }

    fun setOutputPair(deck: Int, pair: Int) {
        NativeEngine.nativeSetOutputPair(deck, pair)
        deckOutputPairs = deckOutputPairs.mapIndexed { i, v -> if (i == deck) pair else v }
        settings.putInt(Settings.outputPair(deck), pair)
        reroutePioneer()
    }

    /** Fixes a deck that tracks backwards with the cabling as-is. */
    fun setInputSwap(deck: Int, swap: Boolean) {
        NativeEngine.nativeSetInputSwap(deck, swap)
        deckInputSwap = deckInputSwap.mapIndexed { i, v -> if (i == deck) swap else v }
        settings.putBool(Settings.inputSwap(deck), swap)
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
     * Asks for the library list to be re-read. Never cancels a running query:
     * the worker (started in init) runs one more query after it, reading the
     * view as it is then, so the last request always lands. [debounceMs] waits
     * for typing to pause before asking. Call on the main thread.
     */
    fun refreshLibrary(debounceMs: Long = 0) {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            viewModelScope.launch(Dispatchers.Main) { refreshLibrary(debounceMs) }
            return
        }
        saveLibraryState()
        browseRequested++
        libraryLoading = true
        browseDebounceJob?.cancel()
        if (debounceMs > 0) {
            browseDebounceJob = viewModelScope.launch {
                delay(debounceMs)
                browseRequests.trySend(Unit)
            }
        } else {
            browseRequests.trySend(Unit)
        }
    }

    /** What one library query needs, read together on the main thread. */
    private class BrowseView(
        val facet: String,
        val drill: String?,
        val term: String,
        val source: Long?,
        val onTabletKeys: Set<String>?,
        val crate: Crate?,
        val sortBy: String,
        val unsorted: Boolean,
        val keyRef: CamelotKey?,
        val request: Int,
    )

    /** One library query; runs only on the worker in init (browseDispatcher). */
    private suspend fun runBrowse() {
        // Read the view on the main thread: these are snapshot state written
        // there, and init writes them inside the first composition, whose
        // values another thread cannot see until it is applied.
        val v = withContext(Dispatchers.Main) {
            BrowseView(
                facet, drill, searchTerm, activeSource?.id,
                if (onTablet) offlineKeys else null,
                activeCrate, sortBy, unsortedView, keyReference, browseRequested,
            )
        }
        val t0 = android.os.SystemClock.elapsedRealtime()
        try {
            val n = browse(v)
            Log.i(TAG, "library: ${v.facet}${v.drill?.let { "/$it" } ?: ""} -> $n rows in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // The worker must outlive a failed query, or the list never refreshes again.
            Log.e(TAG, "library query failed", e)
            withContext(Dispatchers.Main) {
                scanStatus = "Library query failed: ${e.message ?: e.javaClass.simpleName}"
            }
        }
        withContext(Dispatchers.Main) {
            if (browseRequested == v.request && browseDebounceJob?.isActive != true) libraryLoading = false
        }
    }

    /** Runs [v]'s query and publishes it; returns the number of rows (or groups). */
    private suspend fun browse(v: BrowseView): Int {
        val f = v.facet
        val d = v.drill
        val term = v.term
        val src = v.source
        val only = v.onTabletKeys
        if (f != "tracks" && d == null) {
            // Grouped view: list the artists, labels, playlists...
            val list = when (f) {
                "playlist", "collection" -> {
                    val kind = if (f == "playlist") Crate.KIND_PLEX_PLAYLIST
                    else Crate.KIND_PLEX_COLLECTION
                    val here = if (only != null) library.crateCountsOnTablet(only) else null
                    library.crates().filter {
                        it.kind == kind && (src == null || it.sourceId == src) &&
                            (term.isBlank() || it.name.contains(term.trim(), ignoreCase = true))
                    }.map { Group(it.name, here?.get(it.id) ?: if (here != null) 0 else it.count, it.id) }
                        .filter { here == null || it.count > 0 }
                }
                "history" -> library.historySessions().map { Group(historyLabel(it.id), it.tracks, it.id) }
                else -> library.groups(f, term, src, only)
            }
            withContext(Dispatchers.Main) { groups = list }
            return list.size
        }
        if (f == "history" && d != null) {
            val sid = library.historySessions().firstOrNull { historyLabel(it.id) == d }?.id
            val rows = if (sid == null) emptyList() else library.historyTracks(sid)
            withContext(Dispatchers.Main) {
                tracks = rows.map { it.first }
                historyTimes = rows.associate { it.first.id to it.second }
            }
            return rows.size
        }
        val crate = v.crate
        val field = if (d != null && f in Library.groupColumns) f else null
        // A synced playlist was ordered on purpose, so the default sort
        // inside one is that order rather than by artist.
        val sort = if (v.sortBy == "artist" && crate?.kind == Crate.KIND_PLEX_PLAYLIST) "order" else v.sortBy
        val list = Keys.filterByTerm(term, v.keyRef, library.browse(term, sort, src, crate?.id, field, d, only, v.unsorted))
        // Always published, even if another request came in meanwhile: that
        // one runs next and replaces it. Dropping it is what left the list empty.
        withContext(Dispatchers.Main) {
            tracks = list
            if (historyTimes.isNotEmpty()) historyTimes = emptyMap()
            if (selectFirstAfterBrowse) {
                selectFirstAfterBrowse = false
                if (unsortedView && list.isNotEmpty()) selectTrack(list.first())
            }
        }
        return list.size
    }

    // ---- grouped browsing -------------------------------------------------

    /** Named `select...`: a `setFacet` would clash with the property's own setter. */
    fun selectFacet(f: String) {
        clearSelection()
        pendingCrateId = -1L
        facet = f
        drill = null
        // A synced playlist is only ever reached through its facet, so
        // leaving the facet has to let go of it too.
        if (activeCrate?.kind != Crate.KIND_USER) activeCrate = null
        refreshLibrary()
    }

    fun openGroup(g: Group) {
        clearSelection()
        pendingCrateId = -1L
        drill = g.name
        if (facet == "playlist" || facet == "collection") {
            activeCrate = crates.firstOrNull { it.id == g.id }
            unsortedView = false
        }
        // The search was narrowing the groups. Carried over it would go on
        // to filter the tracks inside, and hide most of a playlist.
        searchTerm = ""
        refreshLibrary()
    }

    fun closeGroup() {
        clearSelection()
        pendingCrateId = -1L
        drill = null
        if (activeCrate?.kind != Crate.KIND_USER) activeCrate = null
        refreshLibrary()
    }

    // ---- sources (imported folders and sticks) --------------------------

    fun refreshSources() {
        viewModelScope.launch(Dispatchers.IO) {
            val list = library.sources()
            withContext(Dispatchers.Main) {
                sources = list
                if (pendingSourceId >= 0) {
                    val saved = list.firstOrNull { it.id == pendingSourceId }
                    pendingSourceId = -1L
                    if (saved != null) {
                        activeSource = saved
                        refreshLibrary()
                    }
                }
                // A source removed elsewhere must not stay selected.
                if (activeSource != null && list.none { it.id == activeSource?.id }) {
                    activeSource = null
                    refreshLibrary()
                }
            }
        }
    }

    fun selectSource(source: Source?) {
        pendingSourceId = -1L
        activeSource = source
        if (unsortedView) refreshCrates()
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
            if (source.kind == Source.KIND_PLEX && list.none { it.kind == Source.KIND_PLEX }) {
                plexStore.clear()
                refreshOffline()
            }
            withContext(Dispatchers.Main) {
                sources = list
                crates = crateList
                if (activeSource?.id == source.id) activeSource = null
                if (activeCrate != null && crateList.none { it.id == activeCrate?.id }) {
                    activeCrate = null
                    drill = null
                }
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
                val keptKeys = plexStore.keys()
                for ((i, t) in all.withIndex()) {
                    // A server being out of reach says nothing about whether
                    // its tracks still exist; the Plex sync prunes those.
                    if (t.isPlex) continue
                    // A copy kept on the tablet keeps the track whatever the stick does (T-089).
                    if (t.key in keptKeys) continue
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

    /** The most used tags, for the quick-tag chips in the track editor. */
    var quickTags by mutableStateOf<List<String>>(emptyList())
        private set

    /** Every tag with its track count, by name (T-086): the library's TAGS list and sort mode's full list. */
    var allTags by mutableStateOf<List<TagCount>>(emptyList())
        private set

    private fun refreshQuickTags() {
        viewModelScope.launch(Dispatchers.IO) {
            val all = library.tagCounts()
            val top = all.sortedWith(compareBy({ -it.count }, { it.tag })).take(8).map { it.tag }
            withContext(Dispatchers.Main) { allTags = all; quickTags = top }
        }
    }

    /** Energy 0-5 for the selected track; tapping the lit level again clears it. */
    fun setSelectedEnergy(level: Int) {
        val t = selectedTrack ?: return
        val value = if (level == t.energy) 0 else level.coerceIn(0, 5)
        selectedTrack = t.copy(energy = value)
        viewModelScope.launch(dbWriter) {
            library.setEnergy(t.id, value)
            withContext(Dispatchers.Main) { refreshLibrary() }
        }
    }

    /** Replaces the selected track's tags; the stored form is normalised. */
    fun setSelectedTags(raw: String) {
        val t = selectedTrack ?: return
        val clean = normaliseTags(raw)
        if (clean == t.tags) return
        selectedTrack = t.copy(tags = clean)
        viewModelScope.launch(dbWriter) {
            library.setTags(t.id, clean)
            withContext(Dispatchers.Main) { refreshLibrary() }
            refreshQuickTags()
        }
    }

    fun selectTrack(t: TrackEntry?) {
        selectedTrack = t
        selectedWaveform = null
        if (t == null) return
        refreshQuickTags()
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
            // Not for Plex: there is no file to read tags from, and handing
            // the retriever a plex:// address can stall it on a network try.
            if (!t.isPlex) AlbumArt.ensure(getApplication(), cache.cacheDir, t.key, t.uri)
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
                lastBatch = null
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

    /**
     * Decodes [t] into [pcm] from wherever its audio lives. A Plex track
     * comes from the copy kept offline if there is one, and is otherwise
     * downloaded whole first: decoding straight off the network would stall
     * mid-track on a poor link, and gives the load bar nothing to show.
     */
    private fun decodeSource(
        t: TrackEntry,
        pcm: java.io.File,
        onProgress: ((Float) -> Unit)? = null,
        isCancelled: () -> Boolean = { false },
    ): com.turntablet.dvs.audio.DecodedPcm? {
        val app = getApplication<Application>()
        val kept = plexStore.file(t)
        // A copy kept on the tablet wins over a stick's file, present or not (T-089).
        if (!t.isPlex && !(kept.exists() && kept.length() > 0)) {
            return TrackDecoder.decode(app, Uri.parse(t.uri), pcm, onProgress, isCancelled)
        }
        if (kept.exists() && kept.length() > 0) {
            return TrackDecoder.decode(app, Uri.fromFile(kept), pcm, onProgress, isCancelled)
        }
        val tmp = java.io.File(app.cacheDir, "plexdl/${t.key}.${PlexApi.extension(t.remote)}")
        try {
            val t0 = System.currentTimeMillis()
            if (!plexFetch(t, tmp, isCancelled) { p -> onProgress?.invoke(p * 0.7f) }) return null
            val t1 = System.currentTimeMillis()
            val mb = tmp.length() / (1024.0 * 1024.0)
            val decoded = TrackDecoder.decode(
                app, Uri.fromFile(tmp), pcm, { p -> onProgress?.invoke(0.7f + 0.3f * p) }, isCancelled,
            )
            // Where the time went, shown after the load: a slow route and a
            // slow decode need different fixes and look identical otherwise.
            val fetchS = (t1 - t0) / 1000.0
            plexNote = "Plex: %.0f MB in %.0f s (%.1f MB/s) via %s, decode %.0f s".format(
                mb, fetchS, if (fetchS > 0) mb / fetchS else 0.0, plexRoute(),
                (System.currentTimeMillis() - t1) / 1000.0,
            )
            Log.i(TAG, plexNote)
            return decoded
        } finally {
            tmp.delete()
        }
    }

    private suspend fun ensureDecoded(
        t: TrackEntry,
        onProgress: ((Float) -> Unit)? = null,
        isCancelled: () -> Boolean = { false },
    ): TrackEntry? = decodeLocks.getOrPut(t.key) { Mutex() }.withLock {
        val pcm = cache.pcmFile(t.key)
        var entry = t
        if (!cache.has(t.key)) {
            val decoded = decodeSource(t, pcm, onProgress, isCancelled)
                ?: return@withLock null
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
            // Art is read out of the file's own tags, which a Plex track
            // does not have on the tablet.
            if (t.isPlex) continue
            if (AlbumArt.ensure(getApplication(), cache.cacheDir, t.key, t.uri) != null) found++
        }
        if (found > 0) withContext(Dispatchers.Main) { artGeneration++ }
    }

    fun analyzePending() {
        // A pass is already running: it will not see tracks added after it
        // started, but pressing ANALYSE again once it ends picks them up.
        if (analyzeJob?.isActive == true) return
        analyzeJob = viewModelScope.launch(Dispatchers.IO + jobFailed("Analysis")) {
            // Analysis needs the audio. For Plex that would mean downloading
            // the entire server library, so only tracks kept offline count.
            val keys = plexStore.keys()
            val pending = library.unanalyzed().filter { !it.isPlex || it.key in keys }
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
    fun preview(t: TrackEntry, startAt: Double = 0.0) {
        if (previewPair < 0) {
            scanStatus = "Pick a preview output in Setup first"
            return
        }
        previewJob?.cancel()
        previewJob = viewModelScope.launch(Dispatchers.IO) {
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
                    val dur = if (ready.duration > 0) ready.duration else t.duration
                    if (startAt > 0.0 && dur > 0) NativeEngine.nativePreviewCueTo(startAt.coerceIn(0.0, 1.0) * dur)
                } else {
                    scanStatus = "Could not preview ${t.title}"
                }
            }
        }
    }

    private var previewJob: Job? = null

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
        settings.putInt(Settings.PREVIEW_PAIR, pair)
        if (pair < 0) stopPreview()
    }

    // ---- deck control ---------------------------------------------------

    private val deckLoadJobs = arrayOfNulls<Job>(NUM_DECKS)

    /**
     * The deck to copy from when [deckIndex] loads [t], or -1. Another deck
     * with the same track loaded (preferring one that is playing) makes the
     * load an instant double, as Serato does.
     */
    private fun doubleSourceFor(deckIndex: Int, t: TrackEntry?): Int {
        val others = decks.filter {
            it.index != deckIndex && it.loaded && !it.loading && it.track != null &&
                (t == null || it.track?.id == t.id)
        }
        return (others.firstOrNull { it.playing } ?: others.firstOrNull())?.index ?: -1
    }

    /** DOUBLE button: loads the other deck's track here at its position. */
    fun instantDouble(deckIndex: Int) {
        val src = doubleSourceFor(deckIndex, null)
        val t = decks.getOrNull(src)?.track ?: return
        loadToDeck(deckIndex, t, src)
    }

    fun loadToDeck(deckIndex: Int, t: TrackEntry) =
        loadToDeck(deckIndex, t, doubleSourceFor(deckIndex, t))

    private fun loadToDeck(deckIndex: Int, t: TrackEntry, doubleFrom: Int) {
        deckLoadJobs.getOrNull(deckIndex)?.cancel()
        val job = viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) {
                updateDeck(deckIndex) { it.copy(loading = true, loadProgress = 0f, track = t) }
            }

            val loadStart = System.currentTimeMillis()
            plexNote = ""
            val entry = ensureDecoded(t, onProgress = { p ->
                viewModelScope.launch(Dispatchers.Main) {
                    updateDeck(deckIndex) { it.copy(loadProgress = p) }
                }
            })
            if (entry != null && plexNote.isNotBlank()) {
                val note = plexNote + ", total %.0f s".format(
                    (System.currentTimeMillis() - loadStart) / 1000.0,
                )
                Log.i(TAG, note)
                withContext(Dispatchers.Main) { scanStatus = note }
            }
            if (entry == null) {
                withContext(Dispatchers.Main) {
                    updateDeck(deckIndex) { it.copy(loading = false, track = null) }
                    scanStatus = if (t.isPlex && !plexStore.file(t).exists()) {
                        "Could not fetch ${t.title} from Plex" +
                            (plexError.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "")
                    } else {
                        "Could not decode ${t.title}"
                    }
                }
                return@launch
            }

            val pcm = cache.pcmFile(entry.key)
            ensureActive() // a superseded load must never reach the engine
            val ok = NativeEngine.nativeLoadTrack(deckIndex, pcm.absolutePath, entry.rate)
            if (ok) {
                NativeEngine.nativeSetBeatGrid(deckIndex, entry.bpm, entry.firstBeat)
                // Restore saved cue points onto the deck.
                val saved = library.cues(entry.id)
                for (i in 0 until 8) NativeEngine.nativeClearCue(deckIndex, i)
                for (c in saved) NativeEngine.nativeSetCue(deckIndex, c.index, c.position)
                val cueList = MutableList(8) { -1.0 }
                for (c in saved) if (c.index in 0..7) cueList[c.index] = c.position
                val memory = library.memoryPoints(entry.id)
                val wf = Waveform.load(cache.waveformFile(entry.key))

                withContext(Dispatchers.Main) {
                    updateDeck(deckIndex) {
                        it.copy(
                            track = entry, loading = false, loadProgress = 1f,
                            waveform = wf, cues = cueList, memory = memory,
                        )
                    }
                    memorySelected = memorySelected.toMutableList().also { it[deckIndex] = -1 }
                    if (doubleFrom >= 0) copyDeckState(doubleFrom, deckIndex)
                }
            } else {
                withContext(Dispatchers.Main) {
                    updateDeck(deckIndex) { it.copy(loading = false, track = null) }
                    scanStatus = "Could not load ${entry.title}"
                }
            }
        }
        if (deckIndex in deckLoadJobs.indices) deckLoadJobs[deckIndex] = job
    }

    /**
     * Instant double: copies position, pitch, play state and loop from [src].
     * The source is read here, right before the cue, so the decks land in
     * phase. In ABS the record decides the position, so nothing is copied.
     */
    private fun copyDeckState(src: Int, dst: Int) {
        if (decks[dst].mode == NativeEngine.MODE_ABSOLUTE) {
            scanStatus = "Instant double: ABS follows the record"
            return
        }
        val st = DoubleArray(NativeEngine.ST_SIZE)
        NativeEngine.nativeGetDeckState(src, st)
        if (st[NativeEngine.ST_LOADED] == 0.0) return
        NativeEngine.nativeCueTo(dst, st[NativeEngine.ST_TRACK_POS])
        if (decks[dst].mode == NativeEngine.MODE_INTERNAL) {
            NativeEngine.nativeSetInternalPitch(dst, st[NativeEngine.ST_INT_PITCH])
            NativeEngine.nativeSetPlaying(dst, st[NativeEngine.ST_PLAYING] != 0.0)
        }
        if (st[NativeEngine.ST_LOOP_ON] != 0.0) {
            NativeEngine.nativeSetLoop(dst, st[NativeEngine.ST_LOOP_IN], st[NativeEngine.ST_LOOP_OUT])
        }
        scanStatus = "Instant double from deck ${src + 1}"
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

    // ---- quantize (T-072) -----------------------------------------------

    /** App-wide Q: cues and manual loops snap to the grid, cue triggers wait for the beat. */
    var quantize by mutableStateOf(false)
        private set

    /** Named `enable...`: a `setQuantize` would clash with the property's setter. */
    fun enableQuantize(on: Boolean) {
        quantize = on
        NativeEngine.nativeSetQuantize(on)
        settings.putBool(Settings.QUANTIZE, on)
    }

    init {
        if (settings.getBool(Settings.QUANTIZE, false)) enableQuantize(true)
    }

    /** [pos] on the nearest beat of the deck's grid with Q on; as is with Q off or no grid. */
    private fun quantized(d: DeckUi, pos: Double): Double {
        val t = d.track ?: return pos
        if (!quantize || t.bpm <= 0.0) return pos
        val beat = 60.0 / t.bpm
        return t.firstBeat + Math.floor((pos - t.firstBeat) / beat + 0.5) * beat
    }

    fun setCue(deckIndex: Int, index: Int) {
        val d = decks[deckIndex]
        val pos = quantized(d, d.position)
        NativeEngine.nativeSetCue(deckIndex, index, pos)
        updateDeck(deckIndex) {
            it.copy(cues = it.cues.toMutableList().also { c -> c[index] = pos })
        }
        d.track?.let { track ->
            viewModelScope.launch(dbWriter) {
                library.setCue(track.id, index, pos)
                refreshCueCount(track.id)
            }
        }
    }

    /** Updates the library row's CUES count after a cue is set or cleared (runs on dbWriter). */
    private suspend fun refreshCueCount(trackId: Long) {
        val n = library.cueCount(trackId)
        withContext(Dispatchers.Main) {
            tracks = tracks.map { if (it.id == trackId && it.cueCount != n) it.copy(cueCount = n) else it }
        }
    }

    fun jumpToCue(deckIndex: Int, index: Int) = NativeEngine.nativeJumpToCue(deckIndex, index)

    // ---- slip (T-073) ---------------------------------------------------

    /** Per-deck SLIP switch as pressed; the engine ignores it in ABS. */
    var slipDecks by mutableStateOf(List(NUM_DECKS) { false })
        private set

    fun toggleSlip(deckIndex: Int) {
        val on = !slipDecks[deckIndex]
        slipDecks = slipDecks.toMutableList().also { it[deckIndex] = on }
        NativeEngine.nativeSetSlip(deckIndex, on)
    }

    /** With slip on, a hot cue press is held: the release returns the track. */
    fun holdCue(deckIndex: Int, index: Int) = NativeEngine.nativeHoldCue(deckIndex, index)
    fun releaseCue(deckIndex: Int, index: Int) = NativeEngine.nativeReleaseCue(deckIndex, index)

    fun clearCue(deckIndex: Int, index: Int) {
        NativeEngine.nativeClearCue(deckIndex, index)
        updateDeck(deckIndex) {
            it.copy(cues = it.cues.toMutableList().also { c -> c[index] = -1.0 })
        }
        decks[deckIndex].track?.let { track ->
            viewModelScope.launch(dbWriter) {
                library.clearCue(track.id, index)
                refreshCueCount(track.id)
            }
        }
    }

    // ---- memory cues and saved loops (T-082) ----------------------------

    /** Per deck, the memory point last called or picked (index into DeckUi.memory); -1 none. */
    var memorySelected by mutableStateOf(List(NUM_DECKS) { -1 })
        private set

    /**
     * Engine cue slot a memory point is held in while SLIP holds it (T-073),
     * per deck; -1 none. Only a free hot cue slot is ever borrowed.
     */
    private val memoryHoldSlot = IntArray(NUM_DECKS) { -1 }

    fun pickMemory(deckIndex: Int, i: Int) {
        if (i !in decks[deckIndex].memory.indices) return
        memorySelected = memorySelected.toMutableList().also { it[deckIndex] = i }
    }

    /**
     * Jumps to [pos] through the engine's hot cue path, so Q (T-072) makes it
     * wait for the beat exactly like a hot cue. No new JNI: the position goes
     * into a hot cue slot (a free one if there is one) for the duration of
     * the call; the engine copies it, and the slot is put back at once.
     */
    private fun memoryJump(deckIndex: Int, pos: Double) {
        if (!quantize) {
            NativeEngine.nativeCueTo(deckIndex, pos)
            return
        }
        val free = decks[deckIndex].cues.indexOfFirst { it < 0 }
        val slot = if (free in 0..7) free else 7
        val old = NativeEngine.nativeGetCue(deckIndex, slot)
        NativeEngine.nativeSetCue(deckIndex, slot, pos)
        NativeEngine.nativeJumpToCue(deckIndex, slot)
        if (old >= 0) NativeEngine.nativeSetCue(deckIndex, slot, old) else NativeEngine.nativeClearCue(deckIndex, slot)
    }

    /**
     * Calls memory point [i] (rekordbox CUE/LOOP CALL): a cue is jumped to; a
     * saved loop is armed, enabled and jumped into at its start.
     */
    fun callMemory(deckIndex: Int, i: Int) {
        val d = decks[deckIndex]
        val p = d.memory.getOrNull(i) ?: return
        memorySelected = memorySelected.toMutableList().also { it[deckIndex] = i }
        if (p.isLoop) NativeEngine.nativeSetLoop(deckIndex, p.time, p.loopEnd!!)
        memoryJump(deckIndex, p.time)
    }

    /**
     * With SLIP on (DeckUi.slip), a memory cue press is held like a hot cue:
     * down jumps, up returns the track. Borrows a free hot cue slot for the
     * hold; with all eight in use it falls back to an ordinary call.
     */
    fun holdMemory(deckIndex: Int, i: Int) {
        val d = decks[deckIndex]
        val p = d.memory.getOrNull(i) ?: return
        val slot = d.cues.indexOfFirst { it < 0 }
        if (p.isLoop || slot !in 0..7) { callMemory(deckIndex, i); return }
        memorySelected = memorySelected.toMutableList().also { it[deckIndex] = i }
        memoryHoldSlot[deckIndex] = slot
        NativeEngine.nativeSetCue(deckIndex, slot, p.time)
        NativeEngine.nativeHoldCue(deckIndex, slot)
    }

    fun releaseMemory(deckIndex: Int) {
        val slot = memoryHoldSlot[deckIndex]
        if (slot < 0) return
        memoryHoldSlot[deckIndex] = -1
        NativeEngine.nativeReleaseCue(deckIndex, slot)
        // Only clear the slot if no hot cue was set into it meanwhile.
        if (decks[deckIndex].cues.getOrElse(slot) { -1.0 } < 0) NativeEngine.nativeClearCue(deckIndex, slot)
    }

    /**
     * Previous / next memory point ([dir] -1 / +1), rekordbox CALL style:
     * steps from the one last called, or from the playhead if none, and calls it.
     */
    fun stepMemory(deckIndex: Int, dir: Int) {
        val d = decks[deckIndex]
        if (d.memory.isEmpty()) return
        val sel = memorySelected.getOrElse(deckIndex) { -1 }
        val i = if (sel in d.memory.indices) {
            (sel + dir).coerceIn(0, d.memory.size - 1)
        } else if (dir > 0) {
            d.memory.indexOfFirst { it.time > d.position + 0.05 }.let { if (it < 0) d.memory.size - 1 else it }
        } else {
            d.memory.indexOfLast { it.time < d.position - 0.05 }.coerceAtLeast(0)
        }
        callMemory(deckIndex, i)
    }

    /**
     * Saves a memory point at the playhead (snapped with Q, T-072), or the
     * active loop as a saved loop. A duplicate of an existing point is ignored.
     */
    fun addMemory(deckIndex: Int) {
        val d = decks[deckIndex]
        val track = d.track ?: return
        val p = if (d.loopEnabled && d.loopOut > d.loopIn) {
            MemoryPoint(time = d.loopIn, loopEnd = d.loopOut)
        } else {
            MemoryPoint(time = quantized(d, d.position).coerceAtLeast(0.0))
        }
        if (d.memory.any { it.sameAs(p) }) return
        viewModelScope.launch(dbWriter) {
            library.addMemoryPoint(track.id, p)
            reloadMemory(deckIndex, track.id, p.time)
        }
    }

    /** Deletes the memory point last called or picked. */
    fun deleteMemory(deckIndex: Int) {
        val d = decks[deckIndex]
        val track = d.track ?: return
        val p = d.memory.getOrNull(memorySelected.getOrElse(deckIndex) { -1 }) ?: return
        viewModelScope.launch(dbWriter) {
            library.deleteMemoryPoint(p.id)
            reloadMemory(deckIndex, track.id, -1.0)
        }
    }

    /** Re-reads a deck's memory points after an edit (runs on dbWriter); selects the one at [select]. */
    private suspend fun reloadMemory(deckIndex: Int, trackId: Long, select: Double) {
        val list = library.memoryPoints(trackId)
        val n = list.size
        withContext(Dispatchers.Main) {
            // Every deck holding the track (an instant double shares it).
            for (k in decks.indices) {
                if (decks[k].track?.id != trackId) continue
                updateDeck(k) { it.copy(memory = list) }
                if (k == deckIndex) {
                    val sel = if (select >= 0) list.indexOfFirst { abs(it.time - select) < 0.002 } else -1
                    memorySelected = memorySelected.toMutableList().also { it[deckIndex] = sel }
                } else {
                    memorySelected = memorySelected.toMutableList().also { it[k] = -1 }
                }
            }
            tracks = tracks.map { if (it.id == trackId && it.memoryCount != n) it.copy(memoryCount = n) else it }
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

    /** Pending manual LOOP IN position per deck (-1 = none). */
    var loopMarks by mutableStateOf(List(NUM_DECKS) { -1.0 })

    fun manualLoopIn(deckIndex: Int) {
        val d = decks[deckIndex]
        loopMarks = loopMarks.toMutableList().also { it[deckIndex] = quantized(d, d.position) }
    }

    /** OUT closes the loop at the current position; while looping it exits. */
    fun manualLoopOut(deckIndex: Int) {
        val d = decks[deckIndex]
        if (d.loopEnabled) { NativeEngine.nativeClearLoop(deckIndex); return }
        val inPos = loopMarks[deckIndex]
        var outPos = quantized(d, d.position)
        // With Q on, an OUT that snaps back onto IN takes the next beat instead.
        val bpm = d.track?.bpm ?: 0.0
        if (quantize && bpm > 0.0 && inPos >= 0 && outPos <= inPos) outPos = inPos + 60.0 / bpm
        if (inPos < 0 || outPos - inPos < 0.02) return
        NativeEngine.nativeSetLoop(deckIndex, inPos, outPos)
    }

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
        // Start from the live entry, not the one the UI row holds, so a grid
        // nudged a moment ago is not written back over; apply it first, then
        // queue the write (same pattern as setGridHere).
        val updated = currentTrack(track).copy(bpm = bpm, analyzed = true)
        applyTrackEdit(updated)
        viewModelScope.launch(dbWriter) {
            library.upsertTrack(updated)
            library.updateAnalysis(updated.id, bpm, updated.firstBeat, updated.peak, updated.duration)
            withContext(Dispatchers.Main) { refreshLibrary() }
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

    // ---- two-step bar grid ----------------------------------------------

    /** First tap of the two-step grid: where "1.1" was marked, on which track. */
    class GridMark(val trackId: Long, val pos: Double, val tapMs: Long)

    /** Pending first marks by deck; absent when idle. */
    val gridMarks = androidx.compose.runtime.mutableStateMapOf<Int, GridMark>()

    /** Target bar for the second mark (1-based): 2, 5, 9 or 17. */
    val gridBars = androidx.compose.runtime.mutableStateMapOf<Int, Int>()

    private val gridIdleJobs = HashMap<Int, Job>()

    fun gridTargetBar(deckIndex: Int): Int = gridBars[deckIndex] ?: 2

    /** Long-press on "2.1": cycles the target bar 2 -> 5 -> 9 -> 17 -> 2. */
    fun cycleGridBar(deckIndex: Int) {
        if (gridMarks[deckIndex] == null) return
        gridBars[deckIndex] = when (gridTargetBar(deckIndex)) { 2 -> 5; 5 -> 9; 9 -> 17; else -> 2 }
    }

    private fun clearGridMark(deckIndex: Int) {
        gridMarks.remove(deckIndex)
        gridBars.remove(deckIndex)
        gridIdleJobs.remove(deckIndex)?.cancel()
    }

    /**
     * Two-step grid. Tap 1 marks the first downbeat (1.1) at the live deck
     * position; tap 2 marks a later bar line (2.1 by default), and the tempo
     * is 4 x (bar - 1) beats over the elapsed time. Works with no BPM yet.
     * Goes through [applyGrid], the same save path as the nudges.
     */
    fun gridTap(deckIndex: Int) {
        val track = decks[deckIndex].track ?: return
        NativeEngine.nativeGetDeckState(deckIndex, stateBuf)
        val pos = stateBuf[NativeEngine.ST_TRACK_POS]
        val now = System.currentTimeMillis()
        val mark = gridMarks[deckIndex]

        if (mark == null || mark.trackId != track.id) {
            gridMarks[deckIndex] = GridMark(track.id, pos, now)
            gridBars.remove(deckIndex)
            gridIdleJobs.remove(deckIndex)?.cancel()
            gridIdleJobs[deckIndex] = viewModelScope.launch {
                delay(60_000L)
                clearGridMark(deckIndex)
            }
            return
        }
        // A double tap straight after the first is a slip, not a bar: cancel.
        if (now - mark.tapMs < 300) {
            clearGridMark(deckIndex)
            return
        }
        val bar = gridTargetBar(deckIndex)
        val beats = 4.0 * (bar - 1)
        val dt = pos - mark.pos
        clearGridMark(deckIndex)
        if (dt <= 0) {
            scanStatus = "Grid: second mark must be after the first"
            return
        }
        var bpm = 60.0 * beats / dt
        if (bpm < 50.0 || bpm > 220.0) {
            scanStatus = "Grid: %.1f BPM is outside 50-220, not saved".format(bpm)
            return
        }
        val whole = Math.round(bpm).toDouble()
        if (Math.abs(bpm - whole) < 0.05) bpm = whole
        applyGrid(currentTrack(track), bpm, foldToBar(mark.pos, bpm))
        scanStatus = "Grid: %.2f BPM from bars 1-%d".format(bpm, bar)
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
                        decodeSource(track, pcm) ?: return@launch
                    }
                }
            }
            val out = DoubleArray(5)
            val ok = NativeEngine.nativeAnalyze(
                pcm.absolutePath, track.rate, cache.waveformFile(track.key).absolutePath, out,
            )
            if (ok) {
                val updated = track.copy(
                    bpm = out[0], firstBeat = out[1], peak = out[2], analyzed = true,
                )
                withContext(Dispatchers.Main) {
                    applyTrackEdit(updated)
                    scanStatus = "%s: %.1f BPM".format(track.title, out[0])
                    viewModelScope.launch(dbWriter) {
                        library.updateAnalysis(track.id, out[0], out[1], out[2], out[3])
                        withContext(Dispatchers.Main) { refreshLibrary() }
                    }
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

    // ---- Plex -------------------------------------------------------------

    private var plexJob: Job? = null
    private var offlineJob: Job? = null

    /** Why the last fetch failed, for the status line. */
    @Volatile
    private var plexError = ""

    /** Timings of the last on-demand fetch, for the status line. */
    @Volatile
    private var plexNote = ""

    /** The address in use, flagged when it is Plex's bandwidth-capped relay. */
    private fun plexRoute(): String {
        val base = plexPrefs.base
        val relay = plexPrefs.server?.connections?.any { it.relay && it.uri.trimEnd('/') == base } == true
        return base.substringAfter("://").substringBefore('/') + if (relay) " (PLEX RELAY - slow)" else ""
    }

    private suspend fun plexSay(msg: String) = withContext(Dispatchers.Main) {
        plex = plex.copy(status = msg)
    }

    private fun plexWhy(e: Exception): String = when {
        e is PlexApi.HttpError && e.code == 401 -> "sign-in expired - sign out and link again"
        e is PlexApi.HttpError -> "HTTP ${e.code}"
        else -> e.message ?: e.javaClass.simpleName
    }

    /** Re-reads which tracks are held offline. Touches the disk; call off the UI thread. */
    private fun refreshOffline() {
        val keys = plexStore.keys()
        val bytes = plexStore.bytes()
        viewModelScope.launch(Dispatchers.Main) {
            offlineKeys = keys
            plex = plex.copy(offlineCount = keys.size, offlineBytes = bytes)
            if (onTablet) refreshLibrary()
        }
    }

    /**
     * Starts a sign-in: plex.tv hands back a short code, the user types it
     * in at plex.tv/link on any device, and polling picks up the token. No
     * password is ever entered on the tablet.
     */
    fun plexLink() {
        if (plexJob?.isActive == true) return
        plexJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                plexSay("Asking plex.tv for a code...")
                val pin = plexApi.createPin()
                withContext(Dispatchers.Main) {
                    plex = plex.copy(code = pin.code, status = "Waiting for the code to be entered...")
                }
                var token: String? = null
                val deadline = System.currentTimeMillis() + 10 * 60 * 1000
                while (isActive && token == null && System.currentTimeMillis() < deadline) {
                    delay(2000)
                    token = runCatching { plexApi.checkPin(pin.id) }.getOrNull()
                }
                if (token == null) {
                    withContext(Dispatchers.Main) {
                        plex = plex.copy(code = "", status = "The code expired - try again")
                    }
                    return@launch
                }
                plexPrefs.userToken = token
                withContext(Dispatchers.Main) {
                    plex = plex.copy(linked = true, code = "", status = "Linked. Finding your server...")
                }
                plexLoadServers()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    plex = plex.copy(code = "", status = "Could not reach plex.tv: ${plexWhy(e)}")
                }
            }
        }
    }

    fun plexCancelLink() {
        plexJob?.cancel()
        plex = plex.copy(code = "", status = "")
    }

    private suspend fun plexLoadServers() {
        val list = try {
            plexApi.servers(plexPrefs.userToken)
        } catch (e: Exception) {
            // plex.tv being unreachable must not stop a server we already
            // know from being used - at a gig there may be no internet at
            // all, only the tailnet.
            val known = plexPrefs.server
            if (known != null) {
                plexConnect(known)
            } else {
                plexSay("Could not list servers: ${plexWhy(e)}")
            }
            return
        }
        withContext(Dispatchers.Main) { plex = plex.copy(servers = list) }
        val current = plexPrefs.server
        val pick = list.firstOrNull { it.id == current?.id } ?: list.singleOrNull()
        when {
            pick != null -> plexConnect(pick)
            list.isEmpty() -> plexSay("No Plex servers on this account")
            else -> plexSay("Choose a server")
        }
    }

    private suspend fun plexConnect(server: PlexServer) {
        plexPrefs.server = server
        withContext(Dispatchers.Main) {
            plex = plex.copy(serverName = server.name, status = "Connecting to ${server.name}...")
        }
        val base = plexApi.resolve(server, plexPrefs.address)
        plexPrefs.base = base ?: ""
        withContext(Dispatchers.Main) {
            plex = plex.copy(
                connected = base != null,
                status = if (base != null) {
                    "Connected to ${server.name} at ${base.substringAfter("://")}"
                } else {
                    "Cannot reach ${server.name}. If it is on Tailscale, check Tailscale " +
                        "is on and enter the server's Tailscale address below."
                },
            )
        }
    }

    /** Called when the sheet opens: the server's addresses may have changed since last time. */
    fun plexRefresh() {
        if (plexPrefs.userToken.isEmpty() || plex.busy || plexJob?.isActive == true) return
        plexJob = viewModelScope.launch(Dispatchers.IO) {
            plexLoadServers()
            refreshOffline()
        }
    }

    fun plexChooseServer(server: PlexServer) {
        plexJob?.cancel()
        plexJob = viewModelScope.launch(Dispatchers.IO) { plexConnect(server) }
    }

    fun plexSetAddress(raw: String) {
        val a = PlexApi.normalizeAddress(raw)
        plexPrefs.address = a
        plex = plex.copy(address = a)
        val server = plexPrefs.server ?: return
        plexJob?.cancel()
        plexJob = viewModelScope.launch(Dispatchers.IO) { plexConnect(server) }
    }

    /** Signs out. The synced library stays until its source chip is removed. */
    fun plexSignOut() {
        plexJob?.cancel()
        plexPrefs.signOut()
        plex = plex.copy(
            linked = false, code = "", servers = emptyList(), serverName = "",
            connected = false, status = "Signed out",
        )
    }

    fun plexSync() {
        if (plex.busy) return
        plex = plex.copy(busy = true)
        viewModelScope.launch(Dispatchers.IO) {
            val msg = try {
                val (base, server) = plexBase(probe = true)
                    ?: throw java.io.IOException("server not reachable")
                val r = plexApi.sync(base, server, library) { m ->
                    viewModelScope.launch(Dispatchers.Main) {
                        scanStatus = m
                        plex = plex.copy(status = m)
                    }
                }
                buildString {
                    append("Plex: ${r.tracks} tracks")
                    if (r.added > 0) append(", ${r.added} new")
                    if (r.removed > 0) append(", ${r.removed} gone")
                    append(", ${r.playlists} playlists, ${r.collections} collections")
                }
            } catch (e: Exception) {
                Log.w(TAG, "plex sync failed", e)
                "Plex sync failed: ${plexWhy(e)}"
            }
            val crateList = library.crates()
            withContext(Dispatchers.Main) {
                plex = plex.copy(busy = false, status = msg, connected = plexPrefs.base.isNotEmpty())
                scanStatus = msg
                crates = crateList
                artGeneration++
                refreshSources()
                refreshLibrary()
            }
        }
    }

    /**
     * Where the server is, and its token. Uses the address that last worked;
     * [probe] looks again, for when that one has stopped answering (the
     * tablet moved from the home network to the tailnet, say).
     */
    private fun plexBase(probe: Boolean = false): Pair<String, PlexServer>? {
        val server = plexPrefs.server ?: return null
        val cached = plexPrefs.base
        if (!probe && cached.isNotEmpty()) return cached to server
        val base = plexApi.resolve(server, plexPrefs.address)
        plexPrefs.base = base ?: ""
        return base?.let { it to server }
    }

    /** Downloads one track's original file to [dest]. Blocking. */
    private fun plexFetch(
        t: TrackEntry,
        dest: java.io.File,
        shouldStop: () -> Boolean = { false },
        onProgress: ((Float) -> Unit)? = null,
    ): Boolean {
        val owner = t.uri.removePrefix("plex://").substringBefore('/')
        if (plexPrefs.server?.id != owner) {
            plexError = "not signed in to that server"
            return false
        }
        for (attempt in 0..1) {
            val (base, server) = plexBase(probe = attempt == 1) ?: run {
                plexError = "server not reachable"
                return false
            }
            try {
                plexApi.download(base, t.remote, server.token, dest, onProgress, shouldStop)
                plexError = ""
                return true
            } catch (e: Exception) {
                if (shouldStop()) return false
                plexError = plexWhy(e)
                Log.w(TAG, "plex fetch failed for ${t.title} (attempt $attempt): $plexError")
                // A 404 is the server saying the file moved; a second address
                // will not find it either.
                if (e is PlexApi.HttpError) return false
            }
        }
        return false
    }

    /**
     * Keeps the original file of every Plex track in [list] on the tablet,
     * and analyses each while it is at it, so a crate prepared at home plays
     * with grids and waveforms where there is no route to the server.
     * Calling it again while it runs stops it.
     */
    fun keepOffline(list: List<TrackEntry>) {
        if (offlineJob?.isActive == true) {
            offlineJob?.cancel()
            return
        }
        if (list.isEmpty()) return
        offlineBusy = true
        offlineJob = viewModelScope.launch(Dispatchers.IO) {
            val removable = library.removableSourceIds()
            val want = list.filter { it.offsite(removable) }
            var done = 0
            var failed = 0
            var stopped = ""
            if (want.isEmpty()) {
                withContext(Dispatchers.Main) { offlineBusy = false }
                return@launch
            }
            // Stick files: say how much will be copied, and refuse before
            // starting if it would leave under 1 GB (T-089).
            val toCopy = want.filter { !it.isPlex && plexStore.file(it).let { f -> !f.exists() || f.length() == 0L } }
            if (toCopy.isNotEmpty()) {
                withContext(Dispatchers.Main) { scanStatus = "Offline: measuring ${toCopy.size} tracks..." }
                val app = getApplication<Application>()
                val need = toCopy.sumOf { plexStore.sizeOf(app, Uri.parse(it.uri)) }
                val free = plexStore.freeBytes()
                val gb = 1024L * 1024 * 1024
                if (free - need < gb) {
                    withContext(NonCancellable + Dispatchers.Main) {
                        offlineBusy = false
                        scanStatus = "Not kept: ${toCopy.size} tracks need ${need / (1024 * 1024)} MB and only " +
                            "${free / (1024 * 1024)} MB is free (1 GB is always left)"
                    }
                    return@launch
                }
                withContext(Dispatchers.Main) {
                    scanStatus = "Offline: copying ${toCopy.size} tracks, ${need / (1024 * 1024)} MB " +
                        "(${free / (1024 * 1024)} MB free). An uninstall removes these copies."
                }
            }
            // Cancelling throws out of the status updates below, and the
            // button must still come back from STOP when it does.
            try {
            for ((i, t) in want.withIndex()) {
                if (!isActive) break
                val dest = plexStore.file(t)
                if (!dest.exists() || dest.length() == 0L) {
                    // Leave headroom: the decode below needs room for PCM,
                    // and a full disk mid-set is worse than a short crate.
                    if (plexStore.freeBytes() < 1024L * 1024 * 1024) {
                        stopped = " - stopped, under 1 GB free"
                        break
                    }
                    withContext(Dispatchers.Main) {
                        scanStatus = "Offline ${i + 1}/${want.size}: ${t.title}  (tap STOP to cancel)"
                    }
                    if (!t.isPlex) {
                        // A stick's file: stream it across, never touching the stick.
                        val total = plexStore.sizeOf(getApplication(), Uri.parse(t.uri))
                        var lastPct = -1
                        val copied = try {
                            plexStore.copyIn(getApplication(), Uri.parse(t.uri), dest, { !isActive }) { got ->
                                val pct = if (total > 0) (got * 100 / total).toInt() else 0
                                if (pct != lastPct && pct % 5 == 0) {
                                    lastPct = pct
                                    viewModelScope.launch(Dispatchers.Main) {
                                        scanStatus = "Offline ${i + 1}/${want.size}: ${t.title} $pct%  (tap STOP to cancel)"
                                    }
                                }
                            }
                        } catch (e: java.io.IOException) {
                            Log.w(TAG, "keep offline ${t.title}: ${e.message}")
                            false
                        }
                        if (!copied) {
                            if (!isActive) break
                            failed++
                            continue
                        }
                    } else if (!plexFetch(t, dest, { !isActive })) {
                        if (!isActive) break
                        failed++
                        // One bad file is worth skipping; the server going
                        // away is not worth 500 timeouts.
                        if (plexError == "server not reachable") {
                            stopped = " - stopped, server not reachable"
                            break
                        }
                        continue
                    }
                }
                done++
                val fresh = library.findByUri(t.uri) ?: t
                if (!fresh.analyzed && isActive) {
                    withContext(Dispatchers.Main) {
                        scanStatus = "Analysing ${i + 1}/${want.size}: ${t.title}"
                    }
                    ensureDecoded(fresh, isCancelled = { !isActive })
                }
            }
            } finally {
            refreshOffline()
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) {
                offlineBusy = false
                scanStatus = buildString {
                    append("Offline: $done of ${want.size} tracks on the tablet")
                    if (failed > 0) append(", $failed failed")
                    append(stopped)
                }
                refreshLibrary()
            }
            }
        }
    }

    // ---- rekordbox USB export (T-036) ---------------------------------------

    var exportBusy by mutableStateOf(false)
    private var exportJob: Job? = null

    /** Stops a running stick export. No database is written, so the stick stays unexported. */
    fun stopExport() {
        exportJob?.cancel()
    }

    /** Crates ticked in the EXPORT USB dialog (T-059); empty means just the crate passed in. */
    var exportSelection: Set<Long> = emptySet()

    /**
     * Tracks of one export-picker entry. A smart crate is ticked as the negative of
     * its id and exported as a normal playlist of its CURRENT results (T-062).
     */
    private fun exportTracksOf(id: Long): List<TrackEntry> =
        if (id >= 0) library.crateTracks(id)
        else smartCrates.firstOrNull { it.id == -id }?.let { library.browse(it.term) }.orEmpty()

    /** (distinct tracks, rough bytes) the export of [ids] would write; blocking, call off the main thread. */
    fun exportEstimate(ids: Set<Long>): Pair<Int, Long> {
        val seen = HashSet<Long>()
        var bytes = 0L
        for (id in ids) for (t in exportTracksOf(id)) {
            if (seen.add(t.id)) bytes += (t.duration * 40_000).toLong()  // ~320 kbit/s
        }
        return Pair(seen.size, bytes)
    }

    /**
     * Writes the crates ticked in the dialog (or just [crate]) to the rekordbox
     * stick at [treeUri] as playlists, " / " in a name making folders. Plex
     * tracks not yet on the tablet are fetched first, as KEEP OFFLINE does.
     */
    fun exportRekordbox(context: Context, treeUri: Uri, crate: Crate) {
        if (exportJob?.isActive == true) return
        val picked = exportSelection
        exportSelection = emptySet()
        val chosen = if (picked.isEmpty()) listOf(crate) else crates.filter { it.id in picked } +
            smartCrates.filter { -it.id in picked }.map { Crate(-it.id, it.name) }
        exportBusy = true
        exportJob = viewModelScope.launch(Dispatchers.IO + jobFailed("USB export")) {
            try {
                if (com.turntablet.dvs.data.RekordboxExport.foreignExport(context, treeUri)) {
                    withContext(Dispatchers.Main) {
                        scanStatus = "Export: stick already has a rekordbox library - use an empty stick"
                    }
                    return@launch
                }
                val perCrate = chosen.map { it to exportTracksOf(it.id) }
                val tracks = perCrate.flatMap { it.second }.distinctBy { it.id }
                // Colour: the first coloured user crate (export order) holding the track.
                val colourOf = HashMap<Long, Int>()
                for ((c, ts) in perCrate) {
                    if (c.kind != Crate.KIND_USER || c.color <= 0) continue
                    for (t in ts) colourOf.putIfAbsent(t.id, c.color)
                }
                val itemOf = HashMap<Long, com.turntablet.dvs.data.RekordboxExport.Item>()
                val notFetched = ArrayList<String>()
                // Cues and waveform travel to the ANLZ files; the waveform is
                // loaded only when its track is written.
                fun item(t: TrackEntry, source: Uri) = com.turntablet.dvs.data.RekordboxExport.Item(
                    t, source, library.cues(t.id), { Waveform.load(cache.waveformFile(t.key)) }, colourOf[t.id] ?: 0,
                    library.memoryPoints(t.id),
                )
                for ((i, t) in tracks.withIndex()) {
                    if (!isActive) break
                    if (!t.isPlex) {
                        val copy = plexStore.file(t)
                        itemOf[t.id] = item(t, if (copy.exists() && copy.length() > 0) Uri.fromFile(copy) else Uri.parse(t.uri))
                        continue
                    }
                    val dest = plexStore.file(t)
                    if (!dest.exists() || dest.length() == 0L) {
                        withContext(Dispatchers.Main) {
                            scanStatus = "Export: fetching ${i + 1}/${tracks.size}: ${t.title}  (tap STOP EXPORT to cancel)"
                        }
                        if (!plexFetch(t, dest, { !isActive })) {
                            notFetched.add("${t.title} (fetch failed)")
                            continue
                        }
                    }
                    itemOf[t.id] = item(t, Uri.fromFile(dest))
                }
                val lists = perCrate.map { (c, ts) -> c.name to ts.mapNotNull { itemOf[it.id] } }
                val r = if (!isActive) {
                    com.turntablet.dvs.data.RekordboxExport.Result(cancelled = true)
                } else {
                    com.turntablet.dvs.data.RekordboxExport.export(
                        context, treeUri, lists, isCancelled = { !isActive },
                    ) { done, total, name ->
                        viewModelScope.launch(Dispatchers.Main) {
                            scanStatus = "Export ${done + 1}/$total: $name  (tap STOP EXPORT to cancel)"
                        }
                    }
                }
                val skipped = notFetched + r.skipped
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) {
                    scanStatus = when {
                        r.cancelled -> "Export stopped - no database written; export again to resume"
                        r.error != null -> "Export: ${r.error}" +
                            (if (skipped.isNotEmpty()) " (${skipped.joinToString(", ").take(100)})" else "")
                        else -> buildString {
                            append("Exported ${r.tracks} tracks, ${r.playlists} playlist${if (r.playlists == 1) "" else "s"}")
                            if (r.reused > 0) append(" · ${r.reused} already on the stick")
                            if (skipped.isNotEmpty()) {
                                append(" · ${skipped.size} skipped: ${skipped.joinToString(", ").take(100)}")
                            }
                            if (r.flac > 0) append(" · ${r.flac} FLAC (older players refuse FLAC)")
                            if (r.noGrid > 0) append(" · ${r.noGrid} without a grid (not analysed)")
                            append(" · eject the stick in Android before unplugging it")
                        }
                    }
                }
            } finally {
                refreshOffline()
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) {
                    exportBusy = false
                    if (scanStatus.startsWith("Export ") && exportJob?.isCancelled == true) {
                        scanStatus = "Export stopped - no database written; export again to resume"
                    }
                }
            }
        }
    }

    /** Frees every file kept offline. The library and its analysis are untouched. */
    fun clearOffline() {
        offlineJob?.cancel()
        viewModelScope.launch(Dispatchers.IO) {
            val n = plexStore.clear()
            refreshOffline()
            plexSay("Removed $n offline files")
        }
    }

    // ---- library backup (T-054) ------------------------------------------

    /** Writes the library backup (JSON) or the spreadsheet view (CSV) to a user-picked document. */
    fun exportLibrary(context: Context, uri: Uri, csv: Boolean) {
        viewModelScope.launch(Dispatchers.IO + jobFailed("Library export")) {
            val out = context.contentResolver.openOutputStream(uri, "wt")
                ?: throw java.io.IOException("cannot open the file")
            out.use {
                if (csv) com.turntablet.dvs.data.LibraryBackup.exportCsv(library, it)
                else com.turntablet.dvs.data.LibraryBackup.export(library, it, plexStore.keys())
            }
            withContext(Dispatchers.Main) { scanStatus = "Library ${if (csv) "CSV" else "backup"} written" }
        }
    }

    /** Merges a backup file into the library; never deletes anything. */
    fun importLibrary(context: Context, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO + jobFailed("Library import")) {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw java.io.IOException("cannot open the file")
            val r = input.use { com.turntablet.dvs.data.LibraryBackup.import(library, it) }
            if (r.missing.isNotEmpty()) Log.i("TurnTablet", "Library import unmatched: ${r.missing}")
            withContext(Dispatchers.Main) { scanStatus = r.summary }
            refreshCrates()
            refreshLibrary()
        }
    }

    // ---- automatic backup (T-068) ----------------------------------------

    var autoBackupFolder by mutableStateOf(settings.getString(com.turntablet.dvs.data.AutoBackup.KEY_URI, ""))
    var autoBackupLast by mutableStateOf(settings.getLong(com.turntablet.dvs.data.AutoBackup.KEY_LAST, 0L))
    private val autoBackupBusy = java.util.concurrent.atomic.AtomicBoolean(false)

    fun chooseAutoBackupFolder(uri: Uri) {
        settings.putString(com.turntablet.dvs.data.AutoBackup.KEY_URI, uri.toString())
        settings.putString(com.turntablet.dvs.data.AutoBackup.KEY_HASH, "")
        autoBackupFolder = uri.toString()
        autoBackupNow()
    }

    fun autoBackupNow() = runAutoBackup(force = true)

    /** Activity went to the background: back up if the library changed (at most hourly). */
    fun autoBackupOnStop() = runAutoBackup(force = false)

    private fun runAutoBackup(force: Boolean) {
        if (!autoBackupBusy.compareAndSet(false, true)) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                com.turntablet.dvs.data.AutoBackup.noteInstall(getApplication(), settings)
                val msg = com.turntablet.dvs.data.AutoBackup.backupIfChanged(getApplication(), library, settings, force, plexStore.keys())
                if (msg != null) withContext(Dispatchers.Main) {
                    scanStatus = msg
                    autoBackupLast = settings.getLong(com.turntablet.dvs.data.AutoBackup.KEY_LAST, 0L)
                }
            } catch (e: Throwable) {
                withContext(Dispatchers.Main) { scanStatus = "Library backup failed: ${e.message}" }
            } finally {
                autoBackupBusy.set(false)
            }
        }
    }

    // ---- sort mode (T-058) ------------------------------------------------

    private sealed class SortAction(val index: Int) {
        class CrateOp(index: Int, val crateId: Long, val added: Boolean) : SortAction(index)
        class EnergyOp(index: Int, val before: Int) : SortAction(index)
        class TagsOp(index: Int, val before: String) : SortAction(index)
    }

    var sortMode by mutableStateOf(false)
        private set

    /** Snapshot of the list when SORT was pressed; never re-queried while sorting. */
    var sortQueue by mutableStateOf<List<TrackEntry>>(emptyList())
        private set
    var sortIndex by mutableStateOf(0)
        private set

    /** User crates the current queue track is in. */
    var sortCrateIds by mutableStateOf<Set<Long>>(emptySet())
        private set
    var sortAutoNext by mutableStateOf(settings.getBool(Settings.SORT_AUTO_NEXT, true))
        private set

    /** Where the preview starts, percent of the track. */
    var sortStartPct by mutableStateOf(settings.getInt(Settings.SORT_START_PCT, 33))
        private set
    var sortCanUndo by mutableStateOf(false)
        private set

    private val sortUndoStack = ArrayDeque<SortAction>()
    private var sortAdvanceJob: Job? = null

    fun startSort() {
        val q = tracks
        if (q.isEmpty()) return
        sortQueue = q
        sortUndoStack.clear()
        sortCanUndo = false
        sortMode = true
        // Start where Adrian is looking: the track highlighted in the library
        // (song 200 starts at 200), not the top of the list.
        val sel = selectedTrack?.id
        sortLoad(q.indexOfFirst { it.id == sel }.coerceAtLeast(0))
    }

    private fun sortLoad(i: Int) {
        sortAdvanceJob?.cancel()
        val t = sortQueue.getOrNull(i) ?: return
        sortIndex = i
        sortCrateIds = emptySet()
        selectTrack(t)
        if (previewPair >= 0) preview(t, sortStartPct / 100.0) else stopPreview()
        viewModelScope.launch(Dispatchers.IO) {
            val ids = library.cratesOf(t.id).toSet()
            withContext(Dispatchers.Main) { if (sortIndex == i) sortCrateIds = ids }
        }
    }

    fun sortNext() {
        if (!sortMode) return
        if (sortIndex + 1 >= sortQueue.size) sortDone() else sortLoad(sortIndex + 1)
    }

    fun sortBack() {
        if (sortMode && sortIndex > 0) sortLoad(sortIndex - 1)
    }

    fun sortToggleAutoNext() {
        sortAutoNext = !sortAutoNext
        settings.putBool(Settings.SORT_AUTO_NEXT, sortAutoNext)
    }

    fun sortCycleStart() {
        val steps = listOf(0, 15, 33, 50)
        sortStartPct = steps[(steps.indexOf(sortStartPct) + 1) % steps.size]
        settings.putInt(Settings.SORT_START_PCT, sortStartPct)
    }

    private fun sortPush(a: SortAction) {
        sortUndoStack.addLast(a)
        sortCanUndo = true
    }

    private fun sortReplace(i: Int, t: TrackEntry) {
        sortQueue = sortQueue.mapIndexed { n, old -> if (n == i) t else old }
        if (i == sortIndex && selectedTrack?.id == t.id) selectedTrack = t
    }

    fun sortToggleCrate(crate: Crate) {
        val i = sortIndex
        val t = sortQueue.getOrNull(i) ?: return
        if (crate.kind != Crate.KIND_USER) return
        val add = crate.id !in sortCrateIds
        sortAdvanceJob?.cancel()
        sortCrateIds = if (add) sortCrateIds + crate.id else sortCrateIds - crate.id
        sortPush(SortAction.CrateOp(i, crate.id, add))
        viewModelScope.launch(dbWriter) {
            if (add) library.addToCrate(crate.id, t.id) else library.removeFromCrate(crate.id, t.id)
        }
        if (add && sortAutoNext) {
            sortAdvanceJob = viewModelScope.launch {
                delay(300)
                if (sortIndex == i) sortNext()
            }
        }
    }

    fun sortEnergy(level: Int) {
        val i = sortIndex
        val t = sortQueue.getOrNull(i) ?: return
        val value = if (level == t.energy) 0 else level.coerceIn(0, 5)
        sortAdvanceJob?.cancel()
        sortPush(SortAction.EnergyOp(i, t.energy))
        sortReplace(i, t.copy(energy = value))
        viewModelScope.launch(dbWriter) { library.setEnergy(t.id, value) }
    }

    /** Replaces the queue track's tags; [raw] is normalised the same way as the editor's. */
    fun sortTags(raw: String) {
        val i = sortIndex
        val t = sortQueue.getOrNull(i) ?: return
        val clean = normaliseTags(raw)
        if (clean == t.tags) return
        sortAdvanceJob?.cancel()
        sortPush(SortAction.TagsOp(i, t.tags))
        sortReplace(i, t.copy(tags = clean))
        viewModelScope.launch(dbWriter) {
            library.setTags(t.id, clean)
            refreshQuickTags()
        }
    }

    fun sortUndo() {
        val a = sortUndoStack.removeLastOrNull() ?: return
        sortCanUndo = sortUndoStack.isNotEmpty()
        sortAdvanceJob?.cancel()
        val t = sortQueue.getOrNull(a.index) ?: return
        when (a) {
            is SortAction.CrateOp -> viewModelScope.launch(dbWriter) {
                if (a.added) library.removeFromCrate(a.crateId, t.id) else library.addToCrate(a.crateId, t.id)
                val ids = library.cratesOf(t.id).toSet()
                withContext(Dispatchers.Main) { if (sortMode && sortIndex == a.index) sortCrateIds = ids }
            }
            is SortAction.EnergyOp -> {
                sortReplace(a.index, t.copy(energy = a.before))
                viewModelScope.launch(dbWriter) { library.setEnergy(t.id, a.before) }
            }
            is SortAction.TagsOp -> {
                sortReplace(a.index, t.copy(tags = a.before))
                viewModelScope.launch(dbWriter) { library.setTags(t.id, a.before) }
            }
        }
        if (a.index != sortIndex) sortLoad(a.index)
    }

    /** User crates grouped and ordered exactly as the sort screen's grid shows them. */
    fun sortGridGroups(): Map<String, List<Crate>> =
        crates.filter { it.kind == Crate.KIND_USER }
            .groupBy { if (it.name.contains(" / ")) it.name.substringBefore(" / ").trim() else "Other" }
            .toSortedMap(compareBy<String> { it == "Other" }.thenBy { it.lowercase() })
            .mapValues { (_, l) -> l.sortedBy { it.name.lowercase() } }

    /** Controller pad [n] (0-15) toggles the n-th crate button in grid order. */
    fun sortPadCrate(n: Int) {
        if (!sortMode) return
        sortGridGroups().values.flatten().getOrNull(n)?.let { sortToggleCrate(it) }
    }

    /** Controller browse: move through the queue without leaving sort mode at the ends. */
    fun sortStep(delta: Int) {
        if (!sortMode || delta == 0) return
        val i = (sortIndex + if (delta > 0) 1 else -1).coerceIn(0, sortQueue.size - 1)
        if (i != sortIndex) sortLoad(i)
    }

    /** Controller jog: scrub the preview by [fractionDelta] of the track. */
    fun sortScrub(fractionDelta: Double) {
        if (!sortMode || previewTrack == null || previewDuration <= 0) return
        seekPreview((previewPosition / previewDuration + fractionDelta).coerceIn(0.0, 1.0))
    }

    fun sortDone() {
        sortAdvanceJob?.cancel()
        sortMode = false
        stopPreview()
        sortQueue = emptyList()
        sortUndoStack.clear()
        sortCanUndo = false
        refreshCrates()
        refreshLibrary()
    }

    // ---- crates ---------------------------------------------------------

    fun refreshCrates() {
        viewModelScope.launch(Dispatchers.IO) {
            val list = library.crates()
            val unsorted = library.unsortedCount(activeSource?.id)
            val smart = library.smartCrates()
            withContext(Dispatchers.Main) {
                crates = list
                smartCrates = smart
                unsortedCount = unsorted
                if (pendingCrateId >= 0) {
                    val saved = list.firstOrNull { it.id == pendingCrateId }
                    pendingCrateId = -1L
                    if (saved != null) activeCrate = saved
                    else if (facet == "playlist" || facet == "collection") drill = null
                    refreshLibrary()
                }
            }
        }
    }

    fun createCrate(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            library.createCrate(name.trim())
            val list = library.crates()
            withContext(Dispatchers.Main) { crates = list; lastBatch = null }
        }
    }

    /** Renames and recolours a user crate; a name clash is reported and nothing changes. */
    fun editCrate(crate: Crate, name: String, color: Int) {
        if (crate.kind != Crate.KIND_USER) return
        viewModelScope.launch(Dispatchers.IO) {
            val n = name.trim().ifEmpty { crate.name }
            val renamed = n == crate.name || library.renameCrate(crate.id, n)
            if (renamed) library.setCrateColor(crate.id, color)
            val list = library.crates()
            withContext(Dispatchers.Main) {
                crates = list
                if (!renamed) {
                    scanStatus = "Name taken: $n"
                } else {
                    if (activeCrate?.id == crate.id) activeCrate = list.firstOrNull { it.id == crate.id }
                    scanStatus = "Saved crate $n"
                }
            }
        }
    }

    /** REMOVE: takes the highlighted track out of the open user crate and highlights the next row. */
    fun removeSelectedFromCrate() {
        val crate = activeCrate ?: return
        val t = selectedTrack ?: return
        if (crate.kind != Crate.KIND_USER) return
        viewModelScope.launch(Dispatchers.IO) {
            library.removeFromCrate(crate.id, t.id)
            val list = library.crates()
            val unsorted = library.unsortedCount(activeSource?.id)
            withContext(Dispatchers.Main) {
                crates = list
                unsortedCount = unsorted
                lastBatch = null
                scanStatus = "Removed ${t.title} from ${crate.name}"
                reselectAfterLeaving(t)
                activeCrate = list.firstOrNull { it.id == crate.id } ?: activeCrate
                refreshLibrary()
            }
        }
    }

    /** MOVE: files the highlighted track into [target] and removes it from the open crate. */
    fun moveSelectedToCrate(target: Crate) {
        val from = activeCrate ?: return
        val t = selectedTrack ?: return
        if (from.kind != Crate.KIND_USER || target.id == from.id) return
        viewModelScope.launch(Dispatchers.IO) {
            library.addToCrate(target.id, t.id)
            library.removeFromCrate(from.id, t.id)
            val list = library.crates()
            val unsorted = library.unsortedCount(activeSource?.id)
            withContext(Dispatchers.Main) {
                crates = list
                unsortedCount = unsorted
                lastBatch = null
                scanStatus = "Moved ${t.title} to ${target.name}"
                reselectAfterLeaving(t)
                activeCrate = list.firstOrNull { it.id == from.id } ?: activeCrate
                refreshLibrary()
            }
        }
    }

    /** Highlights the row below [t] (or the new last row) once it has left the view. */
    private fun reselectAfterLeaving(t: TrackEntry) {
        val i = tracks.indexOfFirst { it.id == t.id }
        val rest = tracks.filter { it.id != t.id }
        selectTrack(if (i < 0) rest.firstOrNull() else rest.getOrNull(i) ?: rest.lastOrNull())
    }

    fun selectCrate(crate: Crate?) {
        pendingCrateId = -1L
        lastBatch = null
        activeCrate = crate
        unsortedView = false
        refreshLibrary()
    }

    /** Expands the crate-strip folder [name], or collapses it when it is already open. */
    fun toggleCrateFolder(name: String) {
        openCrateFolder = if (openCrateFolder == name) "" else name
        settings.putString(Settings.LIBRARY_CRATE_FOLDER, openCrateFolder)
    }

    /** Distinct tracks per crate-strip folder; blocking, call off the main thread. */
    fun crateFolderCounts(list: List<Crate>): Map<String, Int> = library.folderCounts(list)

    /** SAVE SEARCH: stores the current search term under [name] as a smart crate. */
    fun saveSearch(name: String) {
        val term = searchTerm
        viewModelScope.launch(Dispatchers.IO) {
            val ok = library.saveSmartCrate(name, term)
            val list = library.smartCrates()
            withContext(Dispatchers.Main) {
                smartCrates = list
                scanStatus = if (ok) "Saved search ${name.trim()}" else "Name taken or empty: ${name.trim()}"
            }
        }
    }

    /** A smart crate chip: leave any crate and run its saved term as the search. */
    fun selectSmartCrate(sc: com.turntablet.dvs.data.SmartCrate) {
        clearSelection()
        pendingCrateId = -1L
        lastBatch = null
        activeCrate = null
        unsortedView = false
        facet = "tracks"
        drill = null
        searchTerm = sc.term
        refreshLibrary()
    }

    fun deleteSmartCrate(sc: com.turntablet.dvs.data.SmartCrate) {
        viewModelScope.launch(Dispatchers.IO) {
            library.deleteSmartCrate(sc.id)
            val list = library.smartCrates()
            withContext(Dispatchers.Main) {
                smartCrates = list
                scanStatus = "Deleted saved search ${sc.name}"
            }
        }
    }

    fun selectUnsorted() {
        pendingCrateId = -1L
        lastBatch = null
        // A synced playlist is only reached through its facet; leave that alone.
        if (activeCrate?.kind == Crate.KIND_USER) activeCrate = null
        unsortedView = true
        refreshCrates()
        refreshLibrary()
    }

    // ---- ON TABLET and multi-select (T-047) -----------------------------------

    fun toggleOnTablet() {
        onTablet = !onTablet
        settings.putBool(Settings.LIBRARY_ON_TABLET, onTablet)
        refreshLibrary()
    }

    private fun clearSelection() {
        selection = emptyList()
        selectedGroups = emptySet()
    }

    fun toggleSelectMode() {
        selectMode = !selectMode
        clearSelection()
    }

    fun toggleTrackSelected(t: TrackEntry) {
        selection = if (selection.any { it.id == t.id }) selection.filter { it.id != t.id }
        else selection + t
    }

    /** Ticks or unticks every track of a group row, respecting ON TABLET. */
    fun toggleGroupSelected(g: Group) {
        val tag = "${g.id}/${g.name}"
        val adding = tag !in selectedGroups
        selectedGroups = if (adding) selectedGroups + tag else selectedGroups - tag
        val f = facet
        val src = activeSource?.id
        val only = if (onTablet) offlineKeys else null
        viewModelScope.launch(Dispatchers.IO) {
            val list = if (f == "playlist" || f == "collection") {
                val removable = if (only != null) library.removableSourceIds() else emptySet()
                library.crateTracks(g.id).filter { only == null || !it.offsite(removable) || it.key in only }
            } else if (f == "history") {
                library.historyTracks(g.id).map { it.first }
            } else {
                library.browse("", "artist", src, null, f, g.name, only)
            }
            withContext(Dispatchers.Main) {
                val ids = list.map { it.id }.toSet()
                selection = if (adding) selection + list.filter { n -> selection.none { it.id == n.id } }
                else selection.filter { it.id !in ids }
            }
        }
    }

    /** Files the whole selection into [crate], or into a new crate called [newName] when [crate] is null. */
    fun addSelectionToCrate(crate: Crate?, newName: String = "") {
        val picked = selection
        if (picked.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val id = crate?.id ?: library.crateNamed(newName.trim().ifBlank { return@launch })
            if (id < 0) return@launch
            val added = library.addAllToCrate(id, picked.map { it.id })
            val list = library.crates()
            val unsorted = library.unsortedCount(activeSource?.id)
            withContext(Dispatchers.Main) {
                crates = list
                unsortedCount = unsorted
                if (unsortedView) { selectFirstAfterBrowse = true; refreshLibrary() }
                val already = picked.size - added.size
                scanStatus = "Filed ${added.size} tracks into ${crate?.name ?: newName.trim()}" +
                    if (already > 0) " ($already already there)" else ""
                lastBatch = if (added.isEmpty()) null else Pair(id, added)
                selectMode = false
                clearSelection()
            }
        }
    }

    /** ALL / NONE: selects every track in [view], or clears them when all are already selected. */
    fun selectAllInView(view: List<TrackEntry>, enterMode: Boolean = false) {
        if (enterMode) selectMode = true
        val ids = view.map { it.id }.toSet()
        selection = if (!enterMode && ids.isNotEmpty() && selection.map { it.id }.containsAll(ids)) {
            selection.filter { it.id !in ids }
        } else {
            selection + view.filter { n -> selection.none { it.id == n.id } }
        }
    }

    /** Removes only the tracks the last batch newly added. */
    fun undoLastBatch() {
        val b = lastBatch ?: return
        lastBatch = null
        viewModelScope.launch(Dispatchers.IO) {
            library.removeAllFromCrate(b.first, b.second)
            val list = library.crates()
            withContext(Dispatchers.Main) {
                crates = list
                scanStatus = "Undid: removed ${b.second.size} tracks"
                refreshLibrary()
            }
        }
    }

    /** Deletes the offline file of one Plex track. */
    fun removeOffline(t: TrackEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            // Only our own copy under app storage; never the stick's file.
            plexStore.file(t).delete()
            refreshOffline()
            withContext(Dispatchers.Main) { refreshLibrary() }
        }
    }

    fun addSelectedToCrate(crate: Crate) {
        val t = selectedTrack ?: return
        viewModelScope.launch(Dispatchers.IO) {
            library.addToCrate(crate.id, t.id)
            val list = library.crates()
            val unsorted = library.unsortedCount(activeSource?.id)
            withContext(Dispatchers.Main) {
                crates = list
                unsortedCount = unsorted
                scanStatus = "Added ${t.title} to ${crate.name}"
                if (unsortedView && crate.kind == Crate.KIND_USER) {
                    // The track leaves this view on refresh: move on to the row
                    // below it (or the new last row).
                    val i = tracks.indexOfFirst { it.id == t.id }
                    val rest = tracks.filter { it.id != t.id }
                    selectTrack(if (i < 0) rest.firstOrNull() else rest.getOrNull(i) ?: rest.lastOrNull())
                    refreshLibrary()
                }
            }
        }
    }

    private fun updateDeck(index: Int, transform: (DeckUi) -> DeckUi) {
        decks = decks.mapIndexed { i, d -> if (i == index) transform(d) else d }
    }

    // ---- internal mixer (T-041) -----------------------------------------
    //
    // Output mode: false = "Separate outputs (DVS)", each deck on its own
    // pair (the default); true = "Internal mixer", for controllers with no
    // hardware mixer. Held in memory only for now: persist it with the
    // T-016 settings store once that lands.
    //
    // The mixer* functions are also the actions a controller map (T-039)
    // binds to: channel fader, crossfader, EQ x3, trim, cue, master. Channel
    // index = deck index; EQ band 0 low, 1 mid, 2 high; knobs are 0..1.

    var internalMixer by mutableStateOf(false)
        private set
    val mixFader = mutableStateListOf(1f, 1f)
    val mixTrimDb = mutableStateListOf(0f, 0f)
    /** Index `ch * 3 + band`; 0.5 is flat. */
    val mixEq = mutableStateListOf(0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f)
    val mixCue = mutableStateListOf(false, false)
    val mixAssign = mutableStateListOf(NativeEngine.MIX_ASSIGN_A, NativeEngine.MIX_ASSIGN_B)
    var mixCrossfader by mutableStateOf(0.5f)
        private set
    /** 0 smooth, 1 sharp cut. */
    var mixCrossfaderCurve by mutableStateOf(0f)
        private set
    var mixMasterDb by mutableStateOf(0f)
        private set
    /** 0 cue only .. 1 master only, on output pair 3/4. */
    var mixCueMix by mutableStateOf(0f)
        private set

    private fun dbToGain(db: Float): Float = Math.pow(10.0, db / 20.0).toFloat()

    fun selectOutputMode(internal: Boolean) {
        if (internal) pushMixerState()
        internalMixer = internal
        NativeEngine.nativeSetMixerEnabled(internal)
        settings.putBool(Settings.OUTPUT_INTERNAL_MIXER, internal)
    }

    // Its own init block, placed after the mixer state it touches: the main
    // init runs before these properties exist, so restoring there would read
    // uninitialised delegates.
    init {
        if (settings.getBool(Settings.OUTPUT_INTERNAL_MIXER, false)) selectOutputMode(true)

        // Audio 8 already plugged in at launch: reconnect it. This was in the
        // main init, where deviceDispatcher (declared later) was still null,
        // so opening the app with the device attached crashed (T-051).
        val savedProduct = settings.getInt(Settings.LAST_NI_PRODUCT_ID, -1)
        if (savedProduct >= 0) {
            val um = app.getSystemService(Context.USB_SERVICE) as android.hardware.usb.UsbManager
            val device = um.deviceList.values.firstOrNull {
                it.vendorId == UsbAudio.VID_NATIVE_INSTRUMENTS && it.productId == savedProduct
            }
            if (device != null && um.hasPermission(device)) {
                connectNativeInstruments(app, device, sampleRate)
            }
        }
    }

    private fun pushMixerState() {
        for (ch in 0 until NUM_DECKS) {
            NativeEngine.nativeMixerSetFader(ch, mixFader[ch])
            NativeEngine.nativeMixerSetTrim(ch, dbToGain(mixTrimDb[ch]))
            for (b in 0 until 3) NativeEngine.nativeMixerSetEq(ch, b, mixEq[ch * 3 + b])
            NativeEngine.nativeMixerSetCue(ch, mixCue[ch])
            NativeEngine.nativeMixerSetAssign(ch, mixAssign[ch])
        }
        NativeEngine.nativeMixerSetCrossfader(mixCrossfader)
        NativeEngine.nativeMixerSetCrossfaderCurve(mixCrossfaderCurve)
        NativeEngine.nativeMixerSetMaster(dbToGain(mixMasterDb))
        NativeEngine.nativeMixerSetCueMix(mixCueMix)
    }

    fun mixerFader(ch: Int, pos: Float) {
        if (ch !in 0 until NUM_DECKS) return
        mixFader[ch] = pos.coerceIn(0f, 1f)
        NativeEngine.nativeMixerSetFader(ch, mixFader[ch])
    }

    /** -12..+12 dB. */
    fun mixerTrimDb(ch: Int, db: Float) {
        if (ch !in 0 until NUM_DECKS) return
        mixTrimDb[ch] = db.coerceIn(-12f, 12f)
        NativeEngine.nativeMixerSetTrim(ch, dbToGain(mixTrimDb[ch]))
    }

    fun mixerEq(ch: Int, band: Int, knob: Float) {
        if (ch !in 0 until NUM_DECKS || band !in 0 until 3) return
        mixEq[ch * 3 + band] = knob.coerceIn(0f, 1f)
        NativeEngine.nativeMixerSetEq(ch, band, mixEq[ch * 3 + band])
    }

    fun mixerCue(ch: Int, on: Boolean) {
        if (ch !in 0 until NUM_DECKS) return
        mixCue[ch] = on
        NativeEngine.nativeMixerSetCue(ch, on)
    }

    fun mixerToggleCue(ch: Int) {
        if (ch in 0 until NUM_DECKS) mixerCue(ch, !mixCue[ch])
    }

    fun mixerAssign(ch: Int, assign: Int) {
        if (ch !in 0 until NUM_DECKS) return
        mixAssign[ch] = assign
        NativeEngine.nativeMixerSetAssign(ch, assign)
    }

    fun mixerCrossfader(x: Float) {
        mixCrossfader = x.coerceIn(0f, 1f)
        NativeEngine.nativeMixerSetCrossfader(mixCrossfader)
    }

    fun mixerCrossfaderCurve(c: Float) {
        mixCrossfaderCurve = c.coerceIn(0f, 1f)
        NativeEngine.nativeMixerSetCrossfaderCurve(mixCrossfaderCurve)
    }

    /** -24..+6 dB; the bottom of the range is silence. */
    fun mixerMasterDb(db: Float) {
        mixMasterDb = db.coerceIn(-24f, 6f)
        NativeEngine.nativeMixerSetMaster(if (mixMasterDb <= -24f) 0f else dbToGain(mixMasterDb))
    }

    fun mixerCueMix(m: Float) {
        mixCueMix = m.coerceIn(0f, 1f)
        NativeEngine.nativeMixerSetCueMix(mixCueMix)
    }

    /** Fills [out] (size [NativeEngine.MIX_PEAKS]) with peaks since the last call. */
    fun mixerTakePeaks(out: FloatArray) = NativeEngine.nativeMixerTakePeaks(out)

    // ---- set recorder (T-075) -------------------------------------------
    //
    // Source: the internal mixer's master when that mode is on, otherwise one
    // input pair no deck uses for timecode (the hardware mixer's REC/booth
    // out). The file is created here through SAF and its fd handed to native
    // (detachFd), which owns it from then on: see recorder.h. The source is
    // fixed for the length of a recording.

    var recFolder by mutableStateOf(settings.getString(Settings.REC_FOLDER, ""))
        private set
    /** Saved input pair choice; -1 = the first free one. */
    var recPairChoice by mutableStateOf(settings.getInt(Settings.REC_PAIR, -1))
        private set
    var recording by mutableStateOf(false)
        private set
    var recElapsedSec by mutableStateOf(0L)
        private set
    var recDropped by mutableStateOf(0L)
        private set
    /** Free bytes on the recording's volume; -1 unknown. */
    var recFreeBytes by mutableStateOf(-1L)
        private set
    /** Recorded peak, linear, with a short decay for the meter. */
    var recLevel by mutableStateOf(0f)
        private set
    var recStatus by mutableStateOf("")
        private set
    private var recRate = 48000
    private var recStartedAt = 0L
    private var recBaseName = ""
    private var recJob: Job? = null
    private val recLock = Mutex()

    /** Input pairs on the interface; 4 (Audio 8 DJ) before one is connected. */
    private fun recPairCount(): Int =
        if (audio.connected && audio.inputChannels >= 2) audio.inputChannels / 2 else 4

    /** Input pairs not used as a deck's timecode input. */
    fun recFreePairs(): List<Int> = (0 until recPairCount()).filter { it !in deckInputPairs }

    /** The pair a DVS-mode recording would take, or -1 when every pair is a deck input. */
    fun recSourcePair(): Int {
        val free = recFreePairs()
        return if (recPairChoice in free) recPairChoice else free.firstOrNull() ?: -1
    }

    fun recSourceLabel(): String =
        if (internalMixer) "MASTER" else recSourcePair().let { if (it < 0) "NONE" else recPairName(it) }

    fun recPairName(pair: Int): String = "${'A' + pair} (${pair * 2 + 1}/${pair * 2 + 2})"

    /** Minutes of recording the free space still holds; -1 unknown. */
    fun recMinutesLeft(): Long =
        if (recFreeBytes < 0) -1 else recFreeBytes / (recRate.toLong() * 6L) / 60L

    fun chooseRecordPair(pair: Int) {
        recPairChoice = pair
        settings.putInt(Settings.REC_PAIR, pair)
    }

    /** [uri] is a tree the caller already took persistable read/write permission on. */
    fun chooseRecordFolder(uri: Uri) {
        recFolder = uri.toString()
        settings.putString(Settings.REC_FOLDER, recFolder)
        recStatus = ""
    }

    fun recFolderName(): String = if (recFolder.isEmpty()) "" else runCatching {
        DocumentFile.fromTreeUri(getApplication(), Uri.parse(recFolder))?.name
    }.getOrNull() ?: Uri.parse(recFolder).lastPathSegment.orEmpty()

    fun toggleRecording() = if (recording) stopRecording() else startRecording()

    /** Creates [name] in the recordings folder and returns a detached fd, or -1. */
    private fun openRecordFile(name: String): Int {
        return runCatching {
            val app = getApplication<Application>()
            val tree = DocumentFile.fromTreeUri(app, Uri.parse(recFolder)) ?: return -1
            val doc = tree.createFile("audio/x-wav", name) ?: return -1
            app.contentResolver.openFileDescriptor(doc.uri, "rw")?.detachFd() ?: -1
        }.getOrDefault(-1)
    }

    fun startRecording() {
        if (recording) return
        val source = if (internalMixer) NativeEngine.REC_SOURCE_MASTER else recSourcePair()
        if (source < 0) {
            recStatus = "Every input pair is a deck input: nothing free to record"
            return
        }
        if (recFolder.isEmpty()) {
            recStatus = "Pick a recordings folder in Setup -> RECORDING"
            return
        }
        val stamp = java.text.SimpleDateFormat("yyyy-MM-dd-HHmm", java.util.Locale.US)
            .format(java.util.Date())
        recBaseName = "TurnTablet-set-$stamp"
        recording = true // blocks a double tap while the file is created
        recStatus = ""
        viewModelScope.launch(Dispatchers.IO) {
            val ok = recLock.withLock {
                val fd = openRecordFile("$recBaseName.wav")
                fd >= 0 && NativeEngine.nativeRecordStart(fd, source)
            }
            withContext(Dispatchers.Main) {
                if (!ok) {
                    recording = false
                    recStatus = "Could not create the WAV in the recordings folder"
                    return@withContext
                }
                recStartedAt = android.os.SystemClock.elapsedRealtime()
                recElapsedSec = 0
                recDropped = 0
                recJob = viewModelScope.launch { pollRecorder() }
            }
        }
    }

    fun stopRecording(note: String = "") {
        if (!recording) return
        recording = false
        recJob?.cancel()
        recJob = null
        viewModelScope.launch(Dispatchers.IO) {
            recLock.withLock { NativeEngine.nativeRecordStop() }
            withContext(Dispatchers.Main) {
                recLevel = 0f
                recStatus = note.ifEmpty {
                    "Saved $recBaseName.wav" +
                        if (recDropped > 0) " ($recDropped frames lost)" else ""
                }
            }
        }
    }

    private suspend fun pollRecorder() {
        val st = LongArray(NativeEngine.REC_STATUS_SIZE)
        while (recording) {
            NativeEngine.nativeRecordStatus(st)
            recRate = st[NativeEngine.REC_RATE].toInt().coerceAtLeast(1)
            recDropped = st[NativeEngine.REC_DROPPED]
            recFreeBytes = st[NativeEngine.REC_FREE_BYTES]
            recElapsedSec = (android.os.SystemClock.elapsedRealtime() - recStartedAt) / 1000
            recLevel = maxOf(NativeEngine.nativeRecordTakePeak(), recLevel * 0.7f)
            if (st[NativeEngine.REC_STATE] == NativeEngine.REC_STATE_ERROR) {
                stopRecording("Recording stopped: write failed (errno ${st[NativeEngine.REC_ERRNO]}, disk full?)")
                return
            }
            if (st[NativeEngine.REC_WANT_NEXT] != 0L) {
                // 4 GB WAV limit coming up: hand native the next part's file.
                val part = st[NativeEngine.REC_PART].toInt() + 1
                val fd = withContext(Dispatchers.IO) { openRecordFile("$recBaseName-part$part.wav") }
                if (fd >= 0) NativeEngine.nativeRecordNextPart(fd)
                else recStatus = "Could not create part $part"
            }
            delay(200)
        }
    }

    override fun onCleared() {
        if (recording) NativeEngine.nativeRecordStop()
        if (debugHost === this) debugHost = null
        pollJob?.cancel()
        controller.stop()
        NativeEngine.nativeStopDevice()
        for (d in 0 until NUM_DECKS) NativeEngine.nativeUnloadTrack(d)
        NativeEngine.nativeUnloadPreview()
        UsbAudio.closeConnection()
        super.onCleared()
    }
}
