package com.turntablet.dvs

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.lifecycle.ViewModelProvider
import com.turntablet.dvs.audio.UsbAudio
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.turntablet.dvs.ui.DeckPanel
import com.turntablet.dvs.ui.OverviewWaveform
import com.turntablet.dvs.ui.Palette
import com.turntablet.dvs.ui.PlexSheet
import com.turntablet.dvs.ui.ScrollingWaveform
import com.turntablet.dvs.ui.SetupSheet
import com.turntablet.dvs.ui.TurnTabletTheme
import com.turntablet.dvs.ui.formatTime
import com.turntablet.dvs.ui.library.LibraryPane
import com.turntablet.dvs.ui.MixerPanel

class MainActivity : ComponentActivity() {
    override fun onStart() {
        super.onStart()
        ViewModelProvider(this)[DjViewModel::class.java].onUiStarted()
    }

    override fun onStop() {
        super.onStop()
        val vm = ViewModelProvider(this)[DjViewModel::class.java]
        vm.onUiStopped()
        vm.autoBackupOnStop()
    }

    private val usbDetachReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            usbDeviceExtra(intent)?.let { ViewModelProvider(this@MainActivity)[DjViewModel::class.java].onUsbDetached(it) }
        }
    }

    @Suppress("DEPRECATION")
    private fun usbDeviceExtra(intent: Intent): UsbDevice? =
        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)

    /** Plugging the Audio 8 back in launches/foregrounds us: reconnect with the saved settings. */
    private fun handleUsbAttach(intent: Intent?) {
        if (intent?.action != UsbManager.ACTION_USB_DEVICE_ATTACHED) return
        val device = usbDeviceExtra(intent) ?: return
        val vm = ViewModelProvider(this)[DjViewModel::class.java]
        if (device.vendorId == UsbAudio.VID_PIONEER_DJ || device.vendorId == UsbAudio.VID_PIONEER) {
            vm.autoConnectPioneer(this, device)
            return
        }
        if (device.vendorId != UsbAudio.VID_NATIVE_INSTRUMENTS) return
        vm.connectNativeInstruments(this, device)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleUsbAttach(intent)
    }

    override fun onDestroy() {
        unregisterReceiver(usbDetachReceiver)
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        registerReceiver(usbDetachReceiver, IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED))
        if (savedInstanceState == null) handleUsbAttach(intent)
        // A DJ app that sleeps mid-set is useless.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        // Go fully immersive: on a 10 inch tablet the status bar is both a
        // waste of height and, worse, was overlapping the top bar and
        // covering the SETUP button. Bars come back on a swipe.
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        setContent {
            TurnTabletTheme(viewModel<DjViewModel>().appearance) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Palette.Background)
                        // Safety net for cutouts and for whenever the bars
                        // are showing, so nothing is ever clipped.
                        .safeDrawingPadding(),
                ) {
                    DjScreen()
                }
            }
        }
    }
}

@Composable
fun DjScreen(vm: DjViewModel = viewModel()) {
    val context = LocalContext.current
    var showSetup by remember { mutableStateOf(false) }
    var showPlex by remember { mutableStateOf(false) }
    val zoomSeconds = vm.zoomSeconds
    val libraryView = vm.libraryView
    // Hoisted here so the scroll position survives MIX <-> LIBRARY.
    val trackListState = rememberLazyListState()
    val groupListState = rememberLazyListState()
    var scrollRestored by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        // Restore the saved row once, as soon as the first list has loaded.
        snapshotFlow { vm.tracks.size }.first { it > 0 }
        val want = vm.savedScrollIndex.coerceIn(0, vm.tracks.size - 1)
        if (want > 0) trackListState.scrollToItem(want)
        scrollRestored = true
        snapshotFlow { trackListState.firstVisibleItemIndex }.collect { vm.rememberLibraryScroll(it) }
    }
    // A different list (facet, group, source, crate, sort) starts from the top.
    LaunchedEffect(vm.facet, vm.drill, vm.activeSource?.id, vm.activeCrate?.id, vm.sortBy) {
        if (scrollRestored) trackListState.scrollToItem(0)
    }
    var pendingAudioOut by remember { mutableStateOf(0) }
    var pendingAudioInp by remember { mutableStateOf(0) }

    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        if (uri != null) {
            // Persist access so the library survives a restart.
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            vm.addFolder(context, uri)
        }
    }

    val rekordboxPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            vm.importRekordbox(context, uri)
        }
    }

    // rekordbox USB export (T-036): the crate in view when EXPORT USB was tapped.
    var exportCrate by remember { mutableStateOf<com.turntablet.dvs.data.Crate?>(null) }
    val exportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        val crate = exportCrate
        if (uri != null && crate != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            vm.exportRekordbox(context, uri, crate)
        }
    }

    // Library backup (T-054): user-picked documents, so the file outlives the app.
    val libraryExportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? -> if (uri != null) vm.exportLibrary(context, uri, csv = false) }
    val libraryCsvPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri: Uri? -> if (uri != null) vm.exportLibrary(context, uri, csv = true) }
    val autoBackupPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            vm.chooseAutoBackupFolder(uri)
        }
    }
    val libraryImportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? -> if (uri != null) vm.importLibrary(context, uri) }

    val recordAudioLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            vm.connectAndroidAudio(pendingAudioOut, pendingAudioInp)
        } else {
            vm.connectAndroidAudio(
                pendingAudioOut,
                -1,
                statusNote = "Microphone permission is needed for timecode input"
            )
        }
    }

    Column(Modifier.fillMaxSize()) {

        // ---- top bar ----
        // T-078: every chip is TOP_CHIP tall; groups are 16 dp apart, chips
        // within a group 4 dp.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .background(Palette.Panel)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "TURNTABLET",
                color = Palette.Text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Black,
            )
            Spacer(Modifier.width(16.dp))
            Box(
                Modifier
                    .height(TOP_CHIP)
                    .clip(RoundedCornerShape(6.dp))
                    .background(
                        if (vm.audio.connected) Palette.Accent.copy(alpha = 0.18f)
                        else Palette.Danger.copy(alpha = 0.18f),
                    )
                    .border(
                        1.dp,
                        if (vm.audio.connected) Palette.Accent else Palette.Danger,
                        RoundedCornerShape(6.dp),
                    )
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (vm.audio.connected) vm.audio.name else "NO AUDIO DEVICE",
                    color = if (vm.audio.connected) Palette.Accent else Palette.Danger,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(16.dp))

            // The library needs the whole screen to be usable once it has
            // more than a handful of tracks, so it is a view of its own
            // rather than a strip squeezed under the decks.
            listOf(false to "MIX", true to "LIBRARY").forEach { (wantLibrary, label) ->
                TopChip(label, libraryView == wantLibrary) {
                    vm.showLibrary(wantLibrary)
                    // Pick up anything dropped on the tablet since
                    // the last look, without a manual re-import.
                    if (wantLibrary) vm.rescanFolders()
                }
                Spacer(Modifier.width(4.dp))
            }

            Spacer(Modifier.weight(1f))

            com.turntablet.dvs.ui.RecordBar() // T-075
            Spacer(Modifier.width(16.dp))
            com.turntablet.dvs.ui.BatteryMeter() // T-084
            Spacer(Modifier.width(16.dp))

            Text("ZOOM", color = Palette.TextDim, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(8.dp))
            listOf(4.0 to "4s", 8.0 to "8s", 16.0 to "16s", 32.0 to "32s").forEach { (z, label) ->
                TopChip(label, zoomSeconds == z) { vm.selectZoom(z) }
                Spacer(Modifier.width(4.dp))
            }

            Spacer(Modifier.width(12.dp))
            TopChip("⚙ SETUP", false) { showSetup = true }
        }

        if (!libraryView && !vm.internalMixer && DjViewModel.NUM_DECKS == 2) {
            // T-083 stacked layout for the DVS / external-mixer modes: deck 1's
            // controls, overview and scrolling waveform, then deck 2's in mirror
            // order, so the two scrolling waveforms meet in the middle.
            DeckPanelFor(vm, 0, Modifier.fillMaxWidth(), stacked = true)
            Spacer(Modifier.height(4.dp))
            DeckOverview(vm, 0)
            DeckScroll(vm, 0, zoomSeconds, Modifier.weight(1f))
            Spacer(Modifier.height(2.dp))
            DeckScroll(vm, 1, zoomSeconds, Modifier.weight(1f))
            DeckOverview(vm, 1)
            Spacer(Modifier.height(4.dp))
            DeckPanelFor(vm, 1, Modifier.fillMaxWidth(), stacked = true)
        } else if (!libraryView) {
            // ---- waveforms ----
            // vm.decks is replaced ~30x/s, so it is read only inside the
            // per-deck children below, never in this body.
            for (i in 0 until DjViewModel.NUM_DECKS) {
                // The weight has to sit on this wrapper: the two decks
                // share whatever height is left above the deck panels.
                DeckWaveforms(vm, i, zoomSeconds, Modifier.weight(1f))
            }

            // ---- decks ----
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (i in 0 until DjViewModel.NUM_DECKS) {
                    // Internal mixer mode (T-041): the mixer sits between the decks.
                    if (i == 1 && vm.internalMixer) MixerPanel(vm)
                    DeckPanelFor(vm, i, Modifier.weight(1f))
                }
            }
        } else {
            // Browsing should not mean flying blind: keep a strip showing
            // what each deck is playing and how long is left.
            NowPlayingStrip(vm)

            // ---- library ----
            LibraryPane(
                tracks = vm.tracks,
                loading = vm.libraryLoading,
                searchTerm = vm.searchTerm,
                sortBy = vm.sortBy,
                selected = vm.selectedTrack,
                status = vm.scanStatus,
                crates = vm.crates,
                activeCrate = vm.activeCrate,
                onSearch = vm::setSearch,
                onSort = vm::setSort,
                onSelect = vm::selectTrack,
                onLoad = { deck, t -> vm.loadToDeck(deck, t) },
                sources = vm.sources,
                activeSource = vm.activeSource,
                onSelectSource = vm::selectSource,
                onRemoveSource = vm::removeSource,
                onPurge = vm::purgeUnavailable,
                onAddFolder = { folderPicker.launch(null) },
                onAddRekordbox = { rekordboxPicker.launch(null) },
                onAnalyze = { vm.analyzePending() },
                onSelectCrate = vm::selectCrate,
                unsortedView = vm.unsortedView,
                unsortedCount = vm.unsortedCount,
                onSelectUnsorted = vm::selectUnsorted,
                onStartSort = vm::startSort,
                onCreateCrate = vm::createCrate,
                onAddToCrate = vm::addSelectedToCrate,
                onSetBpm = vm::setTrackBpm,
                onGridHere = vm::setGridHere,
                selectedWaveform = vm.selectedWaveform,
                previewAnchor = vm.previewAnchor,
                onPreviewAnchor = vm::movePreviewAnchor,
                onDeleteCrate = vm::deleteCrate,
                smartCrates = vm.smartCrates,
                openCrateFolder = vm.openCrateFolder,
                onToggleCrateFolder = vm::toggleCrateFolder,
                crateFolderCounts = vm::crateFolderCounts,
                onSaveSearch = vm::saveSearch,
                onSelectSmartCrate = vm::selectSmartCrate,
                onDeleteSmartCrate = vm::deleteSmartCrate,
                onEditCrate = vm::editCrate,
                onRemoveFromCrate = vm::removeSelectedFromCrate,
                onMoveToCrate = vm::moveSelectedToCrate,
                artDir = vm.artDir,
                artGeneration = vm.artGeneration,
                previewTrack = vm.previewTrack,
                previewPlaying = { vm.previewPlaying },
                previewPosition = { vm.previewPosition },
                previewDuration = vm.previewDuration,
                previewEnabled = vm.previewPair >= 0,
                referenceKey = vm.keyReference,
                playedIds = vm.playedIds,
                historyTimes = vm.historyTimes,
                onNewSession = vm::newHistorySession,
                onBackupLibrary = {
                    libraryExportPicker.launch("turntablet-library-${java.time.LocalDate.now()}.json")
                },
                keyCamelot = vm.keyCamelot,
                onToggleKeyFormat = vm::toggleKeyFormat,
                onPreview = { vm.preview(it) },
                onTogglePreview = vm::togglePreview,
                onStopPreview = vm::stopPreview,
                onSeekPreview = vm::seekPreview,
                facet = vm.facet,
                groups = vm.groups,
                drill = vm.drill,
                onFacet = vm::selectFacet,
                onOpenGroup = vm::openGroup,
                onCloseGroup = vm::closeGroup,
                onPlex = {
                    showPlex = true
                    vm.plexRefresh()
                },
                offlineKeys = vm.offlineKeys,
                offlineBusy = vm.offlineBusy,
                onKeepOffline = vm::keepOffline,
                onRemoveOffline = vm::removeOffline,
                onTablet = vm.onTablet,
                onToggleOnTablet = vm::toggleOnTablet,
                selectMode = vm.selectMode,
                onToggleSelectMode = vm::toggleSelectMode,
                selection = vm.selection,
                selectedGroups = vm.selectedGroups,
                onToggleTrack = vm::toggleTrackSelected,
                onToggleGroup = vm::toggleGroupSelected,
                onAddSelectionToCrate = vm::addSelectionToCrate,
                onSelectAll = vm::selectAllInView,
                canUndoBatch = vm.lastBatch != null,
                onUndoBatch = vm::undoLastBatch,
                exportBusy = vm.exportBusy,
                onExportUsb = {
                    if (vm.exportBusy) {
                        vm.stopExport()
                    } else {
                        exportCrate = vm.activeCrate
                        exportPicker.launch(null)
                    }
                },
                onExportCrates = { ids ->
                    vm.exportSelection = ids
                    // Only smart crates ticked: the placeholder just lets the picker proceed.
                    exportCrate = vm.crates.firstOrNull { it.id in ids } ?: com.turntablet.dvs.data.Crate(0, "")
                    exportPicker.launch(null)
                },
                exportEstimate = vm::exportEstimate,
                trackListState = trackListState,
                groupListState = groupListState,
                onNudgeGrid = vm::nudgeGrid,
                onNudgeGridBeats = vm::nudgeGridBeats,
                onReanalyze = vm::reanalyze,
                quickTags = vm.quickTags,
                allTags = vm.allTags,
                onSetEnergy = vm::setSelectedEnergy,
                onSetTags = vm::setSelectedTags,
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }
    }

    if (vm.sortMode) {
        com.turntablet.dvs.ui.SortScreen(vm)
    }

    if (showPlex) {
        PlexSheet(
            ui = vm.plex,
            onLink = vm::plexLink,
            onCancelLink = vm::plexCancelLink,
            onChooseServer = vm::plexChooseServer,
            onSetAddress = vm::plexSetAddress,
            onSync = vm::plexSync,
            onClearOffline = vm::clearOffline,
            onSignOut = vm::plexSignOut,
            onDismiss = { showPlex = false },
        )
    }

    if (showSetup) {
        // These go through binder to UsbManager/AudioManager, so enumerate
        // when the sheet opens and on REFRESH, not on every recomposition.
        var niDevices by remember { mutableStateOf(vm.niDevices(context)) }
        var outputs by remember { mutableStateOf(vm.outputEndpoints(context)) }
        var inputs by remember { mutableStateOf(vm.inputEndpoints(context)) }
        SetupSheet(
            audio = vm.audio,
            niDevices = niDevices,
            outputs = outputs,
            inputs = inputs,
            timecodeFormats = vm.timecodeFormats,
            currentFormat = vm.timecodeFormat,
            phono = vm.phono,
            deckInputPairs = vm.deckInputPairs,
            deckOutputPairs = vm.deckOutputPairs,
            deckInputSwap = vm.deckInputSwap,
            testTone = vm.testTone,
            diagnostics = vm.diagnostics,
            previewPair = vm.previewPair,
            onPreviewPair = vm::routePreview,
            inputGainDb = vm.inputGainDb,
            onInputGainDb = { d, db -> vm.setInputGainDb(d, db) },
            sampleRate = vm.sampleRate,
            bufferFrames = vm.bufferFrames,
            blockFrames = vm.blockFrames,
            onSampleRate = { vm.applySampleRate(context, it) },
            onBufferFrames = { vm.applyBufferFrames(context, it) },
            onBlockFrames = { vm.applyBlockFrames(context, it) },
            alignmentOverride = vm.alignmentOverride,
            outOffsetOverride = vm.outOffsetOverride,
            outQueueDepth = vm.outQueueDepth,
            onConnectNi = { vm.connectNativeInstruments(context, it.device) },
            onConnectAndroid = { out, inp ->
                if (inp != -1) {
                    val hasPermission = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                    if (hasPermission) {
                        vm.connectAndroidAudio(out, inp)
                    } else {
                        pendingAudioOut = out
                        pendingAudioInp = inp
                        recordAudioLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                } else {
                    vm.connectAndroidAudio(out, inp)
                }
            },
            onDisconnect = { vm.disconnectAudio() },
            onFormatChange = { vm.setTimecode(it, vm.phono) },
            onPhonoChange = { vm.setTimecode(vm.timecodeFormat, it) },
            onInputPair = { d, p -> vm.setInputPair(d, p) },
            onOutputPair = { d, p -> vm.setOutputPair(d, p) },
            controller = vm.controller,
            onInputSwap = { d, s -> vm.setInputSwap(d, s) },
            onTestTone = { vm.enableTestTone(it) },
            onRampTest = { vm.enableRampTest(it) },
            onAlignment = { vm.applyAlignmentOverride(context, it) },
            onOutOffset = { vm.applyOutOffsetOverride(context, it) },
            onOutQueueDepth = { vm.applyOutQueueDepth(context, it) },
            onCapture = { vm.captureLoopback(it) },
            onRefresh = {
                vm.refreshDiagnostics()
                niDevices = vm.niDevices(context)
                outputs = vm.outputEndpoints(context)
                inputs = vm.inputEndpoints(context)
            },
            onDismiss = { showSetup = false },
            internalMixer = vm.internalMixer,
            onOutputMode = vm::selectOutputMode,
            libraryStatus = vm.scanStatus,
            onExportLibrary = {
                libraryExportPicker.launch("turntablet-library-${java.time.LocalDate.now()}.json")
            },
            onExportLibraryCsv = {
                libraryCsvPicker.launch("turntablet-library-${java.time.LocalDate.now()}.csv")
            },
            onImportLibrary = {
                libraryImportPicker.launch(arrayOf("application/json", "text/*", "application/octet-stream"))
            },
            autoBackupFolder = com.turntablet.dvs.data.AutoBackup.folderLabel(context, vm.autoBackupFolder),
            autoBackupLast = vm.autoBackupLast,
            onPickAutoBackup = { autoBackupPicker.launch(null) },
        )
    }
}

/**
 * One deck's waveforms. Reading vm.decks here, rather than in DjScreen,
 * keeps the 30 Hz poll from recomposing the whole screen.
 */
@Composable
private fun DeckWaveforms(
    vm: DjViewModel,
    index: Int,
    zoomSeconds: Double,
    modifier: Modifier = Modifier,
) {
    val deck = vm.decks[index]
    Column(modifier) {
        ScrollingWaveform(
            deck = deck,
            accent = Palette.deck(index),
            secondsVisible = zoomSeconds,
            modifier = Modifier.fillMaxWidth().weight(1f),
            onSeek = { seconds -> NativeEngine.nativeCueTo(index, seconds) },
        )
        OverviewWaveform(
            deck = deck,
            accent = Palette.deck(index),
            modifier = Modifier.fillMaxWidth().height(32.dp),
            onSeek = { seconds -> NativeEngine.nativeCueTo(index, seconds) },
        )
        Spacer(Modifier.height(4.dp))
    }
}

/** T-083 stacked layout: one deck's scrolling waveform on its own. */
@Composable
private fun DeckScroll(vm: DjViewModel, index: Int, zoomSeconds: Double, modifier: Modifier = Modifier) {
    ScrollingWaveform(
        deck = vm.decks[index],
        accent = Palette.deck(index),
        secondsVisible = zoomSeconds,
        modifier = modifier.fillMaxWidth(),
        onSeek = { seconds -> NativeEngine.nativeCueTo(index, seconds) },
    )
}

/** T-083 stacked layout: one deck's overview strip on its own. */
@Composable
private fun DeckOverview(vm: DjViewModel, index: Int) {
    OverviewWaveform(
        deck = vm.decks[index],
        accent = Palette.deck(index),
        modifier = Modifier.fillMaxWidth().height(40.dp),
        onSeek = { seconds -> NativeEngine.nativeCueTo(index, seconds) },
    )
}

/**
 * One deck's control panel. The callbacks capture only the deck index (and
 * the view model), so they are identical from frame to frame and the pills
 * and cue buttons are skipped; anything needing live deck state reads
 * vm.decks[index] when it is called. vm.decks itself is read only through
 * derived state and the panel's small readouts (T-078), so the 30 Hz poll
 * does not recompose this function or the panel body.
 */
@Composable
private fun DeckPanelFor(
    vm: DjViewModel,
    index: Int,
    modifier: Modifier = Modifier,
    stacked: Boolean = false,
) {
    val canDouble by remember(index) {
        derivedStateOf { vm.decks.any { it.index != index && it.loaded && !it.loading && it.track != null } }
    }
    val gridLabel by remember(index) {
        derivedStateOf {
            vm.gridMarks[index]?.takeIf { it.trackId == vm.decks[index].track?.id }
                ?.let { "${vm.gridTargetBar(index)}.1" } ?: "1.1"
        }
    }
    DeckPanel(
        index = index,
        deck = { vm.decks[index] },
        onLoadRequested = {
            vm.selectedTrack?.let { vm.loadToDeck(index, it) }
        },
        canDouble = canDouble,
        onDouble = { vm.instantDouble(index) },
        onModeChange = { vm.setMode(index, it) },
        onCueTap = { vm.jumpToCue(index, it) },
        onCueLongPress = { i ->
            if (vm.decks[index].cues.getOrElse(i) { -1.0 } >= 0) vm.clearCue(index, i)
            else vm.setCue(index, i)
        },
        onAutoLoop = { vm.autoLoop(index, it) },
        onBeatJump = { vm.beatJump(index, it) },
        onSetGridHere = { vm.setGridHere(index) },
        gridLabel = gridLabel,
        // Highlighted only while the first grid tap is armed.
        gridArmed = gridLabel != "1.1",
        onGridTap = { vm.gridTap(index) },
        onGridLong = { vm.cycleGridBar(index) },
        onTapTempo = { vm.tapTempo(index) },
        tapBpm = if (vm.tapDeck == index) vm.tapBpm else 0.0,
        tapCount = if (vm.tapDeck == index) vm.tapCount else 0,
        onTogglePlay = { vm.togglePlay(index) },
        onPitch = { vm.nudgeInternalPitch(index, it) },
        onClearLoop = { vm.clearLoop(index) },
        loopInSet = vm.loopMarks[index] >= 0,
        onLoopIn = { vm.manualLoopIn(index) },
        onLoopOut = { vm.manualLoopOut(index) },
        onRecue = { vm.recue(index) },
        modifier = modifier,
        stacked = stacked,
        // T-083: deck 1's header sits under its controls, deck 2's above,
        // so each deck's track info is next to its waveforms.
        headerBelow = index == 0,
        tab = vm.deckTabs.getOrElse(index) { 0 },
        onTabSelect = { vm.selectDeckTab(index, it) },
    )
}

/**
 * Compact per-deck readout shown while browsing, so switching to the
 * library never means losing sight of how long is left on the record.
 */
@Composable
private fun NowPlayingStrip(vm: DjViewModel) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Palette.Panel)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        vm.decks.forEach { deck ->
            val accent = Palette.deck(deck.index)
            val remaining = (deck.duration - deck.position).coerceAtLeast(0.0)
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Palette.PanelHigh)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(accent),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "${deck.index + 1}",
                        color = Palette.OnAccent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Black,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        deck.track?.title ?: "— empty —",
                        color = Palette.Text,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                    Text(
                        deck.track?.artist?.takeIf { it.isNotBlank() } ?: "",
                        color = Palette.TextDim,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        if (deck.loaded) "-${formatTime(remaining)}" else "--:--",
                        color = if (remaining < 30.0 && deck.loaded) Palette.Warn else accent,
                        fontSize = 16.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        if (deck.locked) "TRACKING" else "NO SIGNAL",
                        color = if (deck.locked) Palette.Accent else Palette.TextDim,
                        fontSize = 8.sp,
                    )
                }
            }
        }
    }
}

/** Height of every top bar control (T-078), so the bar reads as one line. */
private val TOP_CHIP = 36.dp

/** A top bar toggle: MIX / LIBRARY, zoom, SETUP. */
@Composable
private fun TopChip(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .height(TOP_CHIP)
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) Palette.Accent.copy(alpha = 0.22f) else Palette.PanelHigh)
            .border(1.dp, if (selected) Palette.Accent else Palette.Border, RoundedCornerShape(6.dp))
            .clickable { onClick() }
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) Palette.Accent else Palette.Text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}
