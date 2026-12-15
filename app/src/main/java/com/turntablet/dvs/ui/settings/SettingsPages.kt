package com.turntablet.dvs.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.turntablet.dvs.AudioStatus
import com.turntablet.dvs.DjViewModel
import com.turntablet.dvs.audio.AudioEndpoint
import com.turntablet.dvs.audio.CaiaqDeviceInfo
import com.turntablet.dvs.ui.APPEARANCE_DARK
import com.turntablet.dvs.ui.APPEARANCE_LIGHT
import com.turntablet.dvs.ui.APPEARANCE_SYSTEM
import com.turntablet.dvs.ui.Palette

/*
 * The pages of the settings screen (T-079). Every control calls exactly what
 * the old single Setup sheet called, so saved keys and behaviour are unchanged.
 */

private val PAIRS = listOf("1/2", "3/4", "5/6", "7/8")

// ---- Audio device ----------------------------------------------------------

@Composable
internal fun AudioDevicePage(
    audio: AudioStatus,
    niDevices: List<CaiaqDeviceInfo>,
    outputs: List<AudioEndpoint>,
    inputs: List<AudioEndpoint>,
    sampleRate: Int,
    onSampleRate: (Int) -> Unit,
    onConnectNi: (CaiaqDeviceInfo) -> Unit,
    onConnectAndroid: (Int, Int) -> Unit,
    onDisconnect: () -> Unit,
) {
    val vm: DjViewModel = viewModel()
    val context = LocalContext.current
    var pioneers by remember { mutableStateOf(vm.pioneerDevices(context)) }

    PageHeader("Audio device", "The sound interface the decks play through and listen on.")

    // Device status first: what is connected, at what rate, and any error.
    InfoBox {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (audio.connected) audio.name else "Not connected",
                color = if (audio.connected) Palette.Accent else Palette.Danger,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            if (audio.connected) SettingsButton("Disconnect", onClick = onDisconnect)
        }
        if (audio.connected) {
            Spacer(Modifier.height(4.dp))
            Text(
                "${audio.sampleRate} Hz · ${audio.inputChannels} in · ${audio.outputChannels} out",
                color = Palette.TextDim,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
        if (audio.error.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Note(audio.error, Palette.Warn)
        }
    }

    SettingsGroup("Native Instruments interface")
    if (niDevices.isEmpty()) {
        Note(
            "None found. Connect it with an OTG cable through a powered hub, then tap Refresh. " +
                "The tablet cannot power it on its own.",
        )
    } else {
        niDevices.forEach { d ->
            DeviceChoice(
                d.label,
                "USB %04x:%04x".format(d.device.vendorId, d.device.productId),
                audio.connected && audio.name.contains("caiaq"),
            ) { onConnectNi(d) }
        }
    }

    // T-040 Pioneer DJM as the interface.
    SettingsGroup("Pioneer DJ mixer")
    if (pioneers.isEmpty()) {
        Note("None found. Connect the mixer's USB port (a powered hub helps) and tap Rescan USB.")
        Spacer(Modifier.height(8.dp))
    } else {
        pioneers.forEach { d ->
            DeviceChoice(
                if (d.supported) d.label else "${d.label} (not supported yet - run the USB probe in Advanced)",
                "USB %04x:%04x".format(d.device.vendorId, d.device.productId),
                d.supported && audio.connected && audio.name.startsWith(d.label),
            ) { if (d.supported) vm.connectPioneer(context, d.device) }
        }
    }
    SettingsButton("Rescan USB") { pioneers = vm.pioneerDevices(context) }
    SettingsRow(
        "Decks on the mixer's LINE inputs",
        "Off: each channel sends its PHONO input to the tablet. Applied when you connect.",
    ) {
        SettingsToggle(vm.pioneerLineInputs) { vm.pioneerLineInputs = it }
    }
    Note(
        "Channel routing picks the mixer channel: input pair 1/2 is CH1, 3/4 is CH2 and so on " +
            "(on the DJM-A9, 1/2 is the master recording and CH1 is 3/4). Set the channel's input " +
            "selector to USB to hear the deck. Reconnect after changing routing.",
        modifier = Modifier.padding(top = 8.dp),
    )

    SettingsGroup("Android audio (class-compliant or built-in)")
    // Each pick keeps the other half of the pair instead of resetting it.
    var pickedOut by remember { mutableStateOf<Int?>(null) }
    var pickedIn by remember { mutableStateOf<Int?>(null) }
    Note("Plays out of", modifier = Modifier.padding(bottom = 8.dp))
    outputs.take(6).forEach { o ->
        DeviceChoice(o.name, "id ${o.id}", false) {
            pickedOut = o.id
            onConnectAndroid(o.id, pickedIn ?: -1)
        }
    }
    Note("Listens on (timecode)", modifier = Modifier.padding(top = 8.dp, bottom = 8.dp))
    inputs.take(6).forEach { i ->
        DeviceChoice(i.name, "id ${i.id}", false) {
            pickedIn = i.id
            onConnectAndroid(pickedOut ?: outputs.firstOrNull()?.id ?: 0, i.id)
        }
    }

    SettingsGroup("Format")
    val rates = listOf(44100, 48000, 88200, 96000)
    SettingsRow("Sample rate", "The rate the interface runs at. Tracks are resampled to it. Reconnects.") {
        Segmented(
            rates.map { hz -> if (hz >= 88200) "${hz / 1000}k" else "${hz / 1000}.${(hz / 100) % 10}k" },
            rates.indexOf(sampleRate),
            mono = true,
        ) { onSampleRate(rates[it]) }
    }
}

// ---- Decks & timecode ------------------------------------------------------

@Composable
internal fun DecksPage(
    timecodeFormats: List<Pair<String, String>>,
    currentFormat: String,
    phono: Boolean,
    inputGainDb: List<Int>,
    onFormatChange: (String) -> Unit,
    onPhonoChange: (Boolean) -> Unit,
    onInputGainDb: (Int, Int) -> Unit,
) {
    val vm: DjViewModel = viewModel()
    PageHeader("Decks & timecode", "The control records and how the decks respond to them.")

    SettingsGroup("Control record")
    timecodeFormats.forEach { (name, desc) ->
        DeviceChoice(desc, name, currentFormat == name) { onFormatChange(name) }
    }
    SettingsRow("Phono-level input", "Turn on when the turntables are wired straight in with no preamp.") {
        SettingsToggle(phono) { onPhonoChange(it) }
    }
    // T-087: -24..+30 dB in 1 dB steps. Digital, so it cannot undo clipping in the interface's converter.
    for (d in 0 until 2) {
        val db = inputGainDb.getOrElse(d) { 0 }
        SettingsRow(
            "Deck ${d + 1} timecode level",
            if (d == 0) {
                "Boosts a quiet cartridge or attenuates a hot one (-24 to +30 dB). Aim for about -12 dB on the deck while the record plays. " +
                    "Turning it down here cannot fix a clipped (flattened) scope ring: that happens in the interface's converter, so turn the input down at the source or switch LINE / PHONO."
            } else "",
            labelColor = Palette.deck(d),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SettingsButton("-", enabled = db > -24) { onInputGainDb(d, db - 1) }
                Text(
                    (if (db > 0) "+$db" else "$db") + " dB",
                    color = Palette.Text,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.width(64.dp),
                    textAlign = TextAlign.Center,
                )
                SettingsButton("+", enabled = db < 30) { onInputGainDb(d, db + 1) }
            }
        }
    }

    SettingsGroup("Playing")
    // T-067
    SettingsRow("Cue zones (REL)", "In REL, dropping the needle into minute N of the record plays hot cue N (1-8).") {
        SettingsToggle(vm.cueZones) { vm.enableCueZones(it) }
    }
    // T-074: the same switch as a long press on a deck's MT pill.
    SettingsRow("Master tempo quality", "High sounds best. Light uses less power; its pill reads MT·L.") {
        Segmented(listOf("High", "Light"), if (vm.keyLockLight) 1 else 0) {
            if ((it == 1) != vm.keyLockLight) vm.toggleKeyLockQuality()
        }
    }
    // T-072: the same app-wide Q as the deck buttons; kept between sessions.
    SettingsRow("Quantize (Q)", "Hot cues and loops snap to the beat grid. Remembered between sessions.") {
        SettingsToggle(vm.quantize) { vm.enableQuantize(it) }
    }
}

// ---- Outputs & routing -----------------------------------------------------

@Composable
internal fun OutputsPage(
    internalMixer: Boolean,
    onOutputMode: (Boolean) -> Unit,
    deckInputPairs: List<Int>,
    deckOutputPairs: List<Int>,
    deckInputSwap: List<Boolean>,
    onInputPair: (Int, Int) -> Unit,
    onOutputPair: (Int, Int) -> Unit,
    onInputSwap: (Int, Boolean) -> Unit,
    previewPair: Int,
    onPreviewPair: (Int) -> Unit,
) {
    PageHeader("Outputs & routing", "Where each deck listens and where its sound goes.")

    SettingsGroup("Output mode")
    DeviceChoice(
        "Separate outputs (DVS)",
        "Each deck out of its own pair to a hardware mixer",
        !internalMixer,
    ) { onOutputMode(false) }
    DeviceChoice(
        "Internal mixer",
        "For a controller with no mixer: master on 1/2, cue on 3/4 if the device has it",
        internalMixer,
    ) { onOutputMode(true) }

    SettingsGroup("Channel routing")
    Note("On the Audio 8 DJ the stereo pairs are channels 1/2, 3/4, 5/6 and 7/8.")
    for (d in deckInputPairs.indices) {
        SettingsBlock("Deck ${d + 1}") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Listens on", color = Palette.TextDim, fontSize = 13.sp, modifier = Modifier.width(80.dp))
                Segmented(PAIRS, deckInputPairs[d], mono = true) { onInputPair(d, it) }
                Spacer(Modifier.width(24.dp))
                Text("Plays out of", color = Palette.TextDim, fontSize = 13.sp, modifier = Modifier.width(88.dp))
                Segmented(PAIRS, deckOutputPairs.getOrElse(d) { 0 }, mono = true) { onOutputPair(d, it) }
                Spacer(Modifier.weight(1f))
                Text("Swap L/R", color = Palette.TextDim, fontSize = 13.sp)
                Spacer(Modifier.width(8.dp))
                SettingsToggle(deckInputSwap.getOrElse(d) { false }) { onInputSwap(d, it) }
            }
        }
    }
    Note(
        "If a deck plays backwards when the record goes forwards, turn on Swap L/R for that deck.",
        modifier = Modifier.padding(top = 8.dp),
    )

    SettingsGroup("Preview")
    SettingsRow(
        "Preview output (PFL)",
        "Where the library preview plays. Use a pair the decks do not use, into a spare mixer channel.",
    ) {
        Segmented(listOf("Off") + PAIRS, if (previewPair < 0) 0 else previewPair + 1, mono = true) {
            onPreviewPair(if (it == 0) -1 else it - 1)
        }
    }
}

// ---- Library & backup ------------------------------------------------------

@Composable
internal fun LibraryPage(
    libraryStatus: String,
    onExportLibrary: () -> Unit,
    onExportLibraryCsv: () -> Unit,
    onImportLibrary: () -> Unit,
    autoBackupFolder: String,
    autoBackupLast: Long,
    onPickAutoBackup: () -> Unit,
) {
    PageHeader(
        "Library & backup",
        "Crates, tags, energy, cues and edited grids, saved to a file that survives uninstalling.",
    )
    SettingsRow("Back up now", "Save the library to Downloads or a cloud folder.") {
        ButtonRow {
            SettingsButton("Export", onClick = onExportLibrary)
            SettingsButton("Export CSV", onClick = onExportLibraryCsv)
        }
    }
    SettingsRow("Restore", "Import a backup. It merges and never deletes.") {
        SettingsButton("Import", onClick = onImportLibrary)
    }
    // T-068
    SettingsRow(
        "Automatic backup",
        if (autoBackupFolder.isEmpty()) "No folder chosen" else
            "$autoBackupFolder - last " + if (autoBackupLast <= 0L) "never" else
                java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
                    .format(java.util.Date(autoBackupLast)),
    ) {
        SettingsButton("Choose folder", onClick = onPickAutoBackup)
    }
    if (libraryStatus.isNotBlank()) Note(libraryStatus, modifier = Modifier.padding(top = 8.dp))
}

// ---- Recording (T-075) -----------------------------------------------------

/** The same choices as the old Setup -> RECORDING block, on the same ViewModel calls. */
@Composable
internal fun RecordingPage() {
    val vm: DjViewModel = viewModel()
    val context = LocalContext.current
    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            vm.chooseRecordFolder(uri)
        }
    }

    PageHeader(
        "Recording",
        "REC in the top bar writes a 24-bit stereo WAV (about 1 GB an hour). A crash keeps all but the last few seconds.",
    )
    if (vm.internalMixer) {
        SettingsRow("Source", "The internal mixer's master, post-fader: what goes out on 1/2.") {
            Text("Master", color = Palette.Text, fontSize = 14.sp)
        }
    } else {
        val free = vm.recFreePairs()
        if (free.isEmpty()) {
            SettingsRow(
                "Source",
                "Every input pair is a deck's timecode input. Free one in Outputs & routing and patch the mixer's REC or booth out into it.",
            ) {
                Text("None free", color = Palette.Warn, fontSize = 14.sp)
            }
        } else {
            SettingsRow("Source input", "Patch the mixer's REC or booth out into this pair. Deck inputs are not offered.") {
                Segmented(free.map { vm.recPairName(it) }, free.indexOf(vm.recSourcePair()), enabled = !vm.recording, mono = true) {
                    vm.chooseRecordPair(free[it])
                }
            }
        }
    }
    SettingsRow(
        "Folder",
        if (vm.recFolder.isEmpty()) "No folder chosen" else vm.recFolderName(),
    ) {
        SettingsButton("Choose folder", enabled = !vm.recording) {
            // Suggest Music/TurnTablet (or Music) on the device's own storage.
            val hint = DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents",
                "primary:Music/TurnTablet",
            )
            folderPicker.launch(hint)
        }
    }
    if (vm.recStatus.isNotBlank()) Note(vm.recStatus, Palette.Warn, Modifier.padding(top = 8.dp))
}

// ---- Appearance (T-076) ----------------------------------------------------

@Composable
internal fun AppearancePage() {
    val vm: DjViewModel = viewModel()
    PageHeader("Appearance", "Applies at once and is remembered.")
    val modes = listOf(APPEARANCE_DARK, APPEARANCE_LIGHT, APPEARANCE_SYSTEM)
    SettingsRow(
        "Theme",
        "Warm dark: low glare for a dark booth. Light: warm off-white for daylight. Follow system: the tablet's setting.",
    ) {
        Segmented(listOf("Warm dark", "Light", "Follow system"), modes.indexOf(vm.appearance)) {
            vm.chooseAppearance(modes[it])
        }
    }
}

// ---- Advanced --------------------------------------------------------------

@Composable
internal fun AdvancedPage(
    expanded: Boolean,
    onExpand: (Boolean) -> Unit,
    testTone: Boolean,
    onTestTone: (Boolean) -> Unit,
    alignmentOverride: Int,
    onAlignment: (Int) -> Unit,
    outOffsetOverride: Int,
    onOutOffset: (Int) -> Unit,
    outQueueDepth: Int,
    onOutQueueDepth: (Int) -> Unit,
    sampleRate: Int,
    bufferFrames: Int,
    onBufferFrames: (Int) -> Unit,
    blockFrames: Int,
    onBlockFrames: (Int) -> Unit,
    onCapture: (Int) -> Unit,
    onRampTest: (Boolean) -> Unit,
    diagnostics: String,
) {
    PageHeader("Advanced", "For troubleshooting. Leave these alone unless something sounds wrong.")
    if (!expanded) {
        SettingsButton("Show advanced settings") { onExpand(true) }
        return
    }
    SettingsButton("Hide advanced settings") { onExpand(false) }

    SettingsGroup("Test signals")
    SettingsRow("Test tone", "440 Hz on all outputs, bypassing decks and library. Clean tone = clean output path.") {
        SettingsToggle(testTone) { onTestTone(it) }
    }
    SettingsRow("Ramp test signal", "Numbered samples for measuring drops in a capture. A harsh buzz, not for listening.") {
        ButtonRow {
            SettingsButton("On") { onRampTest(true) }
            SettingsButton("Off") { onRampTest(false) }
        }
    }
    SettingsBlock(
        "Loopback capture",
        "Patch an output back into an input, then capture that pair to the app's files for analysis.",
    ) {
        ButtonRow { for (p in 0 until 4) SettingsButton("Capture ${PAIRS[p]}") { onCapture(p) } }
    }

    SettingsGroup("Interface timing (each reconnects)")
    val buffers = listOf(256, 512, 768, 1024, 2048, 4096)
    SettingsBlock(
        "Buffer size",
        "Frames staged ahead of the interface. Larger crackles less; smaller follows the platter faster. " +
            "%d frames = %.1f ms at %d Hz.".format(bufferFrames, 1000.0 * bufferFrames / sampleRate, sampleRate),
    ) {
        Segmented(buffers.map { "$it" }, buffers.indexOf(bufferFrames), mono = true) { onBufferFrames(buffers[it]) }
    }
    val periods = listOf(32, 64, 128, 256, 512)
    SettingsRow("Engine period", "Frames per engine callback. Larger misses fewer deadlines; smaller tracks the vinyl tighter.") {
        Segmented(periods.map { "$it" }, periods.indexOf(blockFrames), mono = true) { onBlockFrames(periods[it]) }
    }
    val depths = listOf(0, 2, 4, 8, 12)
    SettingsRow("Output queue depth", "Output transfers kept in flight ahead of the interface. Off is just-in-time.") {
        Segmented(depths.map { if (it == 0) "Off" else "$it" }, depths.indexOf(outQueueDepth), mono = true) {
            onOutQueueDepth(depths[it])
        }
    }

    SettingsGroup("Sample packing")
    val aligns = listOf(-1, 0, 2, 3)
    SettingsRow(
        "Data alignment",
        "How samples are packed on the wire. If audio is noise but the track's envelope is audible, try another mode. Reconnects.",
    ) {
        Segmented(listOf("Auto", "0", "2", "3"), aligns.indexOf(alignmentOverride), mono = true) {
            onAlignment(aligns[it])
        }
    }
    val phases = listOf(-1, 0, 1, 2, 3, 4, 5)
    SettingsRow(
        "Output byte phase",
        "A buzz riding on the track means the phase is wrong. Turn on the test tone and step until it is clean.",
    ) {
        Segmented(listOf("Auto") + (0..5).map { "$it" }, phases.indexOf(outOffsetOverride), mono = true) {
            onOutOffset(phases[it])
        }
    }

    UsbProbeBlock()

    if (diagnostics.isNotBlank()) {
        SettingsGroup("Diagnostics")
        InfoBox {
            Text(diagnostics, color = Palette.TextDim, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        }
    }
}

/** T-040 USB probe report, moved from the old Pioneer/probe section. */
@Composable
private fun UsbProbeBlock() {
    val vm: DjViewModel = viewModel()
    val context = LocalContext.current
    var usbDevices by remember { mutableStateOf(vm.usbDevices(context)) }
    SettingsGroup("USB probe report")
    Note(
        "Tap a device to add a report to usb-probe.txt: every descriptor, the driver's table entry and, " +
            "for a Pioneer mixer, each setup request and one second of stream counters. Run it once on any " +
            "interface you only have for an evening.",
        modifier = Modifier.padding(bottom = 8.dp),
    )
    usbDevices.forEach { dev ->
        DeviceChoice(
            dev.productName ?: dev.deviceName,
            "USB %04x:%04x - tap to probe".format(dev.vendorId, dev.productId),
            false,
        ) { vm.runUsbProbe(context, dev) }
    }
    if (vm.usbProbeStatus.isNotBlank()) Note(vm.usbProbeStatus, Palette.Warn, Modifier.padding(bottom = 8.dp))
    SettingsButton("Rescan USB") { usbDevices = vm.usbDevices(context) }
}

/** Shown in place of the Controller page when there is no controller host. */
@Composable
internal fun NoControllerNote() {
    Note("Controller support is not available.")
}
