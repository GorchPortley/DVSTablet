package com.turntablet.dvs.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.turntablet.dvs.AudioStatus
import com.turntablet.dvs.DjViewModel
import com.turntablet.dvs.audio.AudioEndpoint
import com.turntablet.dvs.audio.CaiaqDeviceInfo

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        color = Palette.Accent,
        fontSize = 11.sp,
        fontWeight = FontWeight.Black,
        modifier = Modifier.padding(top = 14.dp, bottom = 6.dp),
    )
}

@Composable
private fun Choice(
    label: String,
    subtitle: String = "",
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) Palette.Accent.copy(alpha = 0.15f) else Palette.PanelHigh)
            .border(
                1.dp,
                if (selected) Palette.Accent else Palette.Border,
                RoundedCornerShape(6.dp),
            )
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, color = Palette.Text, fontSize = 13.sp)
            if (subtitle.isNotBlank()) {
                Text(subtitle, color = Palette.TextDim, fontSize = 10.sp)
            }
        }
        if (selected) Text("ACTIVE", color = Palette.Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun SetupSheet(
    audio: AudioStatus,
    niDevices: List<CaiaqDeviceInfo>,
    outputs: List<AudioEndpoint>,
    inputs: List<AudioEndpoint>,
    timecodeFormats: List<Pair<String, String>>,
    currentFormat: String,
    phono: Boolean,
    deckInputPairs: List<Int>,
    deckOutputPairs: List<Int>,
    deckInputSwap: List<Boolean>,
    testTone: Boolean,
    diagnostics: String,
    sampleRate: Int,
    bufferFrames: Int,
    blockFrames: Int,
    previewPair: Int,
    onPreviewPair: (Int) -> Unit,
    inputGainDb: List<Int>,
    onInputGainDb: (Int, Int) -> Unit,
    onSampleRate: (Int) -> Unit,
    onBufferFrames: (Int) -> Unit,
    onBlockFrames: (Int) -> Unit,
    alignmentOverride: Int,
    outOffsetOverride: Int,
    outQueueDepth: Int,
    onInputSwap: (Int, Boolean) -> Unit,
    onTestTone: (Boolean) -> Unit,
    onRampTest: (Boolean) -> Unit,
    onAlignment: (Int) -> Unit,
    onOutOffset: (Int) -> Unit,
    onOutQueueDepth: (Int) -> Unit,
    onCapture: (Int) -> Unit,
    onConnectNi: (CaiaqDeviceInfo) -> Unit,
    onConnectAndroid: (Int, Int) -> Unit,
    onDisconnect: () -> Unit,
    onFormatChange: (String) -> Unit,
    onPhonoChange: (Boolean) -> Unit,
    onInputPair: (Int, Int) -> Unit,
    onOutputPair: (Int, Int) -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
    // T-041 output mode: false = separate outputs (DVS), true = internal mixer.
    internalMixer: Boolean = false,
    onOutputMode: (Boolean) -> Unit = {},
    controller: com.turntablet.dvs.control.ControllerHost? = null,
    // T-054 library backup.
    libraryStatus: String = "",
    onExportLibrary: () -> Unit = {},
    onExportLibraryCsv: () -> Unit = {},
    onImportLibrary: () -> Unit = {},
    // T-068 automatic backup folder.
    autoBackupFolder: String = "",
    autoBackupLast: Long = 0L,
    onPickAutoBackup: () -> Unit = {},
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(620.dp)
                .heightIn(max = 640.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Palette.Panel)
                .border(1.dp, Palette.Border, RoundedCornerShape(10.dp))
                .padding(16.dp),
        ) {
            // Header stays put: it was scrolling away with the content,
            // which put REFRESH and CLOSE out of reach exactly when you
            // are at the bottom reading the diagnostics.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Audio setup", color = Palette.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                SmallButton("REFRESH", onRefresh)
                Spacer(Modifier.width(6.dp))
                SmallButton("CLOSE", onDismiss)
            }

            Column(Modifier.verticalScroll(rememberScrollState())) {

            // ---- status ----
            Spacer(Modifier.height(10.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(Palette.Background)
                    .padding(10.dp),
            ) {
                Text(
                    if (audio.connected) audio.name else "Not connected",
                    color = if (audio.connected) Palette.Accent else Palette.Danger,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (audio.connected) {
                    Text(
                        "${audio.sampleRate} Hz · ${audio.inputChannels} in · ${audio.outputChannels} out",
                        color = Palette.TextDim,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                if (audio.error.isNotBlank()) {
                    Text(audio.error, color = Palette.Warn, fontSize = 11.sp)
                }
            }

            // ---- NI hardware ----
            SectionTitle("NATIVE INSTRUMENTS INTERFACE")
            if (niDevices.isEmpty()) {
                Text(
                    "None detected. Connect the interface with an OTG cable and tap REFRESH. " +
                        "It needs its own power - the tablet will not supply enough on its own.",
                    color = Palette.TextDim,
                    fontSize = 11.sp,
                )
            } else {
                niDevices.forEach { d ->
                    Choice(
                        label = d.label,
                        subtitle = "USB %04x:%04x".format(d.device.vendorId, d.device.productId),
                        selected = audio.connected && audio.name.contains("caiaq"),
                    ) { onConnectNi(d) }
                    Spacer(Modifier.height(6.dp))
                }
            }

            PioneerAndProbeSection(audio)

            // ---- Android audio ----
            SectionTitle("ANDROID AUDIO (class-compliant or built-in)")
            // Each pick keeps the other half of the pair instead of resetting it.
            var pickedOut by remember { mutableStateOf<Int?>(null) }
            var pickedIn by remember { mutableStateOf<Int?>(null) }
            Text(
                "Output",
                color = Palette.TextDim,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 4.dp),
            )
            outputs.take(6).forEach { o ->
                Choice(o.name, "id ${o.id}", false) {
                    pickedOut = o.id
                    onConnectAndroid(o.id, pickedIn ?: -1)
                }
                Spacer(Modifier.height(4.dp))
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Input (timecode source)",
                color = Palette.TextDim,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 4.dp),
            )
            inputs.take(6).forEach { i ->
                Choice(i.name, "id ${i.id}", false) {
                    pickedIn = i.id
                    onConnectAndroid(pickedOut ?: outputs.firstOrNull()?.id ?: 0, i.id)
                }
                Spacer(Modifier.height(4.dp))
            }

            if (audio.connected) {
                Spacer(Modifier.height(8.dp))
                SmallButton("DISCONNECT", onDisconnect)
            }

            // ---- timecode ----
            SectionTitle("CONTROL RECORD")
            timecodeFormats.forEach { (name, desc) ->
                Choice(desc, name, currentFormat == name) { onFormatChange(name) }
                Spacer(Modifier.height(4.dp))
            }

            Spacer(Modifier.height(8.dp))
            Choice(
                "Phono-level input",
                "Enable when the decks are wired straight in with no preamp",
                phono,
            ) { onPhonoChange(!phono) }

            // ---- output mode (T-041) ----
            SectionTitle("OUTPUT MODE")
            Choice(
                "Separate outputs (DVS)",
                "Each deck out of its own pair to a hardware mixer",
                !internalMixer,
            ) { onOutputMode(false) }
            Spacer(Modifier.height(4.dp))
            Choice(
                "Internal mixer",
                "For a controller with no mixer: master on 1/2, cue on 3/4 if the device has it",
                internalMixer,
            ) { onOutputMode(true) }

            CueZonesSection()

            RecordingSection() // T-075

            AppearanceSection() // T-076

            // ---- routing ----
            SectionTitle("CHANNEL ROUTING")
            Text(
                "Each deck listens on one stereo input pair and plays out of one " +
                    "stereo output pair. On the Audio 8 DJ the pairs are channels 1/2, " +
                    "3/4, 5/6 and 7/8.",
                color = Palette.TextDim,
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(8.dp))
            for (d in deckInputPairs.indices) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Deck ${d + 1}",
                        color = Palette.deck(d),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.width(64.dp),
                    )
                    Text("in", color = Palette.TextDim, fontSize = 11.sp)
                    Spacer(Modifier.width(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        for (p in 0 until 4) {
                            PairChip("${p * 2 + 1}/${p * 2 + 2}", deckInputPairs[d] == p) {
                                onInputPair(d, p)
                            }
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Text("out", color = Palette.TextDim, fontSize = 11.sp)
                    Spacer(Modifier.width(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        for (p in 0 until 4) {
                            PairChip("${p * 2 + 1}/${p * 2 + 2}", deckOutputPairs[d] == p) {
                                onOutputPair(d, p)
                            }
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    PairChip("SWAP L/R", deckInputSwap.getOrElse(d) { false }) {
                        onInputSwap(d, !deckInputSwap.getOrElse(d) { false })
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            Text(
                "If a deck plays backwards when the record goes forwards, turn on " +
                    "SWAP L/R for that deck. The two timecode channels are 90 degrees " +
                    "apart and their order is what tells the decoder the direction.",
                color = Palette.TextDim,
                fontSize = 11.sp,
            )

            // ---- controller (T-039) ----
            if (controller != null) {
                SectionTitle("CONTROLLER")
                com.turntablet.dvs.control.ControllerSection(controller)
            }

            // ---- library backup (T-054) ----
            SectionTitle("LIBRARY BACKUP")
            Text(
                "Crates, tags, energy, cues and edited grids. Save the file to Downloads " +
                    "or a cloud folder: it survives uninstalling the app. IMPORT merges and never deletes.",
                color = Palette.TextDim,
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(6.dp))
            Row {
                SmallButton("EXPORT", onExportLibrary)
                Spacer(Modifier.width(6.dp))
                SmallButton("EXPORT CSV", onExportLibraryCsv)
                Spacer(Modifier.width(6.dp))
                SmallButton("IMPORT", onImportLibrary)
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                SmallButton("AUTO BACKUP FOLDER", onPickAutoBackup)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (autoBackupFolder.isEmpty()) "not set" else
                        "$autoBackupFolder - last " + if (autoBackupLast <= 0L) "never" else
                            java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
                                .format(java.util.Date(autoBackupLast)),
                    color = Palette.TextDim,
                    fontSize = 11.sp,
                )
            }
            if (libraryStatus.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(libraryStatus, color = Palette.TextDim, fontSize = 11.sp)
            }

            // ---- diagnostics ----
            SectionTitle("DIAGNOSTICS")
            Choice(
                "Test tone (440 Hz on all outputs)",
                "Bypasses the library, decoder and decks entirely. If this tone is " +
                    "clean, the path out of the interface is good and any noise is " +
                    "coming from further up the chain.",
                testTone,
            ) { onTestTone(!testTone) }

            Spacer(Modifier.height(8.dp))
            Text(
                "Data alignment",
                color = Palette.TextDim,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "How samples are packed on the wire. Auto uses what the interface " +
                    "reports, which is normally right. If audio is noise but the " +
                    "envelope of the track is still audible, the packing is wrong - " +
                    "try the other modes. Re-opens the interface.",
                color = Palette.TextDim,
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(5.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(-1 to "AUTO", 0 to "MODE 0", 2 to "MODE 2", 3 to "MODE 3")
                    .forEach { (mode, label) ->
                        PairChip(label, alignmentOverride == mode) { onAlignment(mode) }
                    }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                "Output byte phase",
                color = Palette.TextDim,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "A stereo frame is six bytes. If the phase is wrong every sample is " +
                    "split across two, which sounds like a buzz riding on top of the " +
                    "track. Turn the test tone on and step through these until the " +
                    "tone is clean.",
                color = Palette.TextDim,
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(5.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                PairChip("AUTO", outOffsetOverride == -1) { onOutOffset(-1) }
                for (b in 0..5) {
                    PairChip("$b", outOffsetOverride == b) { onOutOffset(b) }
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                "Output queue depth",
                color = Palette.TextDim,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "How many output URBs are kept in flight ahead of the interface. " +
                    "An isochronous endpoint moves one packet per microframe, so with " +
                    "no depth a late submission leaves those slots empty and the device " +
                    "drops or repeats - which no counter here can see. 0 is the old " +
                    "just-in-time behaviour. Re-opens the interface.",
                color = Palette.TextDim,
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(5.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(0, 2, 4, 8, 12).forEach { n ->
                    PairChip(if (n == 0) "OFF" else "$n", outQueueDepth == n) { onOutQueueDepth(n) }
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                "Preview output (PFL)",
                color = Palette.TextDim,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "Where the library preview player is sent. Give it a pair the " +
                    "decks are not using and take that into a spare mixer channel, " +
                    "and tracks can be auditioned there without touching what is " +
                    "playing out. OFF stops the preview and routes it nowhere.",
                color = Palette.TextDim,
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(5.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                PairChip("OFF", previewPair < 0) { onPreviewPair(-1) }
                for (p in 0 until 4) {
                    PairChip("${p * 2 + 1}/${p * 2 + 2}", previewPair == p) { onPreviewPair(p) }
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                "Input trim (timecode)",
                color = Palette.TextDim,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "Lifts the control signal before it is decoded. The Audio 8 DJ has no " +
                    "input gain of its own, so this is the only place a quiet cartridge " +
                    "can be brought up. Aim for the deck to read about -12 dB or better " +
                    "while the record plays; the decoder adapts to any level, but a weak " +
                    "signal puts more noise into the pitch and that is audible as " +
                    "unsteadiness. Takes effect immediately.",
                color = Palette.TextDim,
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(5.dp))
            for (d in 0 until 2) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        "Deck ${d + 1}",
                        color = Palette.TextDim,
                        fontSize = 11.sp,
                        modifier = Modifier.width(52.dp),
                    )
                    listOf(0, 6, 12, 18, 24, 30).forEach { db ->
                        PairChip(
                            if (db == 0) "0" else "+$db",
                            inputGainDb.getOrElse(d) { 0 } == db,
                        ) { onInputGainDb(d, db) }
                    }
                }
                Spacer(Modifier.height(3.dp))
            }

            Spacer(Modifier.height(10.dp))
            Text(
                "Sample rate",
                color = Palette.TextDim,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "The rate the interface itself runs at. Tracks are resampled to it, " +
                    "so the library does not need re-analysing. Higher rates move more " +
                    "data per second but give the engine proportionally less time per " +
                    "block. Re-opens the interface.",
                color = Palette.TextDim,
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(5.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(44100, 48000, 88200, 96000).forEach { hz ->
                    PairChip(
                        if (hz >= 88200) "${hz / 1000}k" else "${hz / 1000}.${(hz / 100) % 10}k",
                        sampleRate == hz,
                    ) { onSampleRate(hz) }
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                "Buffer size",
                color = Palette.TextDim,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "Frames of audio kept staged ahead of the interface - the same trade-off " +
                    "as the buffer setting in a PC DJ host. Larger absorbs more engine " +
                    "jitter and crackles less; smaller responds faster to the platter. " +
                    "Re-opens the interface.",
                color = Palette.TextDim,
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(5.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(256, 512, 768, 1024, 2048, 4096).forEach { n ->
                    PairChip("$n", bufferFrames == n) { onBufferFrames(n) }
                }
            }
            Text(
                "%d frames = %.1f ms at %d Hz".format(
                    bufferFrames,
                    1000.0 * bufferFrames / sampleRate,
                    sampleRate,
                ),
                color = Palette.TextDim,
                fontSize = 11.sp,
            )

            Spacer(Modifier.height(10.dp))
            Text(
                "Engine period",
                color = Palette.TextDim,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "Frames rendered per engine callback. Larger periods cut per-block " +
                    "overhead and miss their deadline less often; smaller tracks the " +
                    "vinyl more tightly. Re-opens the interface.",
                color = Palette.TextDim,
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(5.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(32, 64, 128, 256, 512).forEach { n ->
                    PairChip("$n", blockFrames == n) { onBlockFrames(n) }
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                "Loopback capture",
                color = Palette.TextDim,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "Patch an output back into an input, then capture that pair. The " +
                    "recording is written to the app's files directory for analysis.",
                color = Palette.TextDim,
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(5.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (p in 0 until 4) {
                    PairChip("CAPTURE ${p * 2 + 1}/${p * 2 + 2}", false) { onCapture(p) }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Ramp test signal: every sample carries its own sequence number, so a " +
                    "capture shows exactly which samples were dropped, repeated or " +
                    "shifted. Sounds like a harsh buzz - it is for measuring, not listening.",
                color = Palette.TextDim,
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(5.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                PairChip("RAW TONE ON", false) { onRampTest(true) }
                PairChip("RAW TONE OFF", false) { onRampTest(false) }
            }

            if (diagnostics.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(Palette.Background)
                        .padding(10.dp),
                ) {
                    Text(
                        diagnostics,
                        color = Palette.TextDim,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }
        }
    }
}


@Composable
private fun PairChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(if (selected) Palette.Accent.copy(alpha = 0.25f) else Palette.PanelHigh)
            .border(1.dp, if (selected) Palette.Accent else Palette.Border, RoundedCornerShape(4.dp))
            .clickable { onClick() }
            .padding(horizontal = 7.dp, vertical = 4.dp),
    ) {
        Text(
            label,
            color = if (selected) Palette.Accent else Palette.TextDim,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@Composable
private fun SmallButton(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(Palette.PanelHigh)
            .border(1.dp, Palette.Border, RoundedCornerShape(5.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(label, color = Palette.Text, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}

/**
 * Needle-drop cue zones (T-067). Self-contained like the Pioneer section, so
 * the sheet's parameter list and its call site stay untouched.
 */
@Composable
private fun CueZonesSection() {
    val vm: DjViewModel = viewModel()
    SectionTitle("CUE ZONES (REL)")
    Choice(
        "Off",
        "REL ignores where the needle is dropped",
        !vm.cueZones,
    ) { vm.enableCueZones(false) }
    Spacer(Modifier.height(4.dp))
    Choice(
        "On",
        "In REL, dropping the needle into minute N of the record plays hot cue N (1-8)",
        vm.cueZones,
    ) { vm.enableCueZones(true) }
}

/** Appearance (T-076): applies at once and is saved. T-079 will move it. */
@Composable
private fun AppearanceSection() {
    val vm: DjViewModel = viewModel()
    SectionTitle("APPEARANCE")
    Choice("Warm dark", "Warm black, low glare for a dark booth", vm.appearance == APPEARANCE_DARK) {
        vm.chooseAppearance(APPEARANCE_DARK)
    }
    Spacer(Modifier.height(4.dp))
    Choice("Light", "Warm off-white, for daylight", vm.appearance == APPEARANCE_LIGHT) {
        vm.chooseAppearance(APPEARANCE_LIGHT)
    }
    Spacer(Modifier.height(4.dp))
    Choice("Follow system", "Dark or light with the tablet's setting", vm.appearance == APPEARANCE_SYSTEM) {
        vm.chooseAppearance(APPEARANCE_SYSTEM)
    }
}

/**
 * Pioneer DJM mixers as the interface, and the USB probe report (T-040).
 * Self-contained: it reads the activity's DjViewModel itself, so the sheet's
 * parameter list and its call site stay untouched.
 */
@Composable
private fun PioneerAndProbeSection(audio: AudioStatus) {
    val vm: DjViewModel = viewModel()
    val context = LocalContext.current
    var pioneers by remember { mutableStateOf(vm.pioneerDevices(context)) }
    var usbDevices by remember { mutableStateOf(vm.usbDevices(context)) }

    SectionTitle("PIONEER DJ MIXER")
    if (pioneers.isEmpty()) {
        Text(
            "None detected. Connect the mixer's USB port (a powered hub helps) and tap RESCAN USB.",
            color = Palette.TextDim,
            fontSize = 11.sp,
        )
    } else {
        pioneers.forEach { d ->
            Choice(
                label = if (d.supported) d.label else "${d.label} (not supported yet - run the probe)",
                subtitle = "USB %04x:%04x".format(d.device.vendorId, d.device.productId),
                selected = d.supported && audio.connected && audio.name.startsWith(d.label),
            ) { if (d.supported) vm.connectPioneer(context, d.device) }
            Spacer(Modifier.height(6.dp))
        }
    }
    Choice(
        "Decks on the mixer's LINE inputs",
        "Off: each deck's channel sends its PHONO input to the tablet. Applied when you connect.",
        vm.pioneerLineInputs,
    ) { vm.pioneerLineInputs = !vm.pioneerLineInputs }
    Text(
        "Channel routing below picks the mixer channel: input pair 1/2 is CH1, 3/4 is CH2 and so " +
            "on (on the DJM-A9, 1/2 is the master recording and CH1 is 3/4). The deck's output " +
            "pair is pointed at that channel's USB input where the mixer allows it. Set the " +
            "channel's input selector to USB to hear the deck. Reconnect after changing routing.",
        color = Palette.TextDim,
        fontSize = 11.sp,
    )

    SectionTitle("USB PROBE REPORT")
    Text(
        "Tap a device to add a report to usb-probe.txt: every descriptor, the driver's table " +
            "entry and, for a Pioneer mixer, each setup request and one second of stream " +
            "counters. Run it once on any interface you only have for an evening.",
        color = Palette.TextDim,
        fontSize = 11.sp,
    )
    Spacer(Modifier.height(6.dp))
    usbDevices.forEach { dev ->
        Choice(
            label = dev.productName ?: dev.deviceName,
            subtitle = "USB %04x:%04x - tap to probe".format(dev.vendorId, dev.productId),
            selected = false,
        ) { vm.runUsbProbe(context, dev) }
        Spacer(Modifier.height(4.dp))
    }
    if (vm.usbProbeStatus.isNotBlank()) {
        Text(vm.usbProbeStatus, color = Palette.Warn, fontSize = 11.sp)
    }
    Spacer(Modifier.height(6.dp))
    SmallButton("RESCAN USB") {
        pioneers = vm.pioneerDevices(context)
        usbDevices = vm.usbDevices(context)
    }
}
