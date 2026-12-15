package com.turntablet.dvs.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.turntablet.dvs.AudioStatus
import com.turntablet.dvs.audio.AudioEndpoint
import com.turntablet.dvs.audio.CaiaqDeviceInfo
import com.turntablet.dvs.ui.settings.AdvancedPage
import com.turntablet.dvs.ui.settings.AppearancePage
import com.turntablet.dvs.ui.settings.AudioDevicePage
import com.turntablet.dvs.ui.settings.DecksPage
import com.turntablet.dvs.ui.settings.LibraryPage
import com.turntablet.dvs.ui.settings.NoControllerNote
import com.turntablet.dvs.ui.settings.OutputsPage
import com.turntablet.dvs.ui.settings.PageHeader
import com.turntablet.dvs.ui.settings.RecordingPage
import com.turntablet.dvs.ui.settings.SettingsButton

/** The settings sections (T-079), in the order of the list on the left. */
private enum class SettingsPage(val title: String) {
    AUDIO("Audio device"),
    DECKS("Decks & timecode"),
    OUTPUTS("Outputs & routing"),
    CONTROLLER("Controller"),
    LIBRARY("Library & backup"),
    RECORDING("Recording"),
    APPEARANCE("Appearance"),
    ADVANCED("Advanced"),
}

/**
 * Settings (T-079): a section list on the left and the chosen section on the
 * right. The parameter list is the old single sheet's, unchanged, so the call
 * site in MainActivity and every setting's behaviour stay as they were.
 */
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
    var page by remember { mutableStateOf(SettingsPage.AUDIO) }
    // Advanced opens collapsed every time the sheet is opened.
    var advancedOpen by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val shape = RoundedCornerShape(16.dp)
        Column(
            Modifier
                .widthIn(max = 1200.dp)
                .fillMaxWidth(0.92f)
                .fillMaxHeight(0.9f)
                .clip(shape)
                .background(Palette.Panel)
                .border(1.dp, Palette.Border, shape),
        ) {
            // Header stays put so Refresh and Close are always in reach.
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Settings", color = Palette.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                SettingsButton("Refresh", onClick = onRefresh)
                Spacer(Modifier.width(8.dp))
                SettingsButton("Close", primary = true, onClick = onDismiss)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Divider))

            Row(Modifier.fillMaxSize()) {
                // ---- section list ----
                Column(
                    Modifier
                        .width(232.dp)
                        .fillMaxHeight()
                        .background(Palette.Background)
                        .verticalScroll(rememberScrollState())
                        .padding(8.dp),
                ) {
                    SettingsPage.entries.forEach { p ->
                        NavItem(
                            title = p.title,
                            status = if (p == SettingsPage.AUDIO) {
                                if (audio.connected) "Connected" else "Not connected"
                            } else "",
                            statusColor = if (audio.connected) Palette.TextDim else Palette.Danger,
                            selected = p == page,
                        ) { page = p }
                    }
                }
                Box(Modifier.width(1.dp).fillMaxHeight().background(Palette.Divider))

                // ---- the chosen section; each page keeps its own scroll ----
                key(page) {
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 32.dp, vertical = 24.dp),
                    ) {
                        Column(Modifier.widthIn(max = 880.dp)) {
                            when (page) {
                                SettingsPage.AUDIO -> AudioDevicePage(
                                    audio, niDevices, outputs, inputs, sampleRate, onSampleRate,
                                    onConnectNi, onConnectAndroid, onDisconnect,
                                )
                                SettingsPage.DECKS -> DecksPage(
                                    timecodeFormats, currentFormat, phono, inputGainDb,
                                    onFormatChange, onPhonoChange, onInputGainDb,
                                )
                                SettingsPage.OUTPUTS -> OutputsPage(
                                    internalMixer, onOutputMode, deckInputPairs, deckOutputPairs,
                                    deckInputSwap, onInputPair, onOutputPair, onInputSwap,
                                    previewPair, onPreviewPair,
                                )
                                SettingsPage.CONTROLLER -> {
                                    PageHeader("Controller", "A MIDI controller: its map, MIDI learn and what it is sending.")
                                    if (controller != null) {
                                        com.turntablet.dvs.control.ControllerSection(controller)
                                    } else {
                                        NoControllerNote()
                                    }
                                }
                                SettingsPage.LIBRARY -> LibraryPage(
                                    libraryStatus, onExportLibrary, onExportLibraryCsv, onImportLibrary,
                                    autoBackupFolder, autoBackupLast, onPickAutoBackup,
                                )
                                SettingsPage.RECORDING -> RecordingPage()
                                SettingsPage.APPEARANCE -> AppearancePage()
                                SettingsPage.ADVANCED -> AdvancedPage(
                                    expanded = advancedOpen,
                                    onExpand = { advancedOpen = it },
                                    testTone = testTone,
                                    onTestTone = onTestTone,
                                    alignmentOverride = alignmentOverride,
                                    onAlignment = onAlignment,
                                    outOffsetOverride = outOffsetOverride,
                                    onOutOffset = onOutOffset,
                                    outQueueDepth = outQueueDepth,
                                    onOutQueueDepth = onOutQueueDepth,
                                    sampleRate = sampleRate,
                                    bufferFrames = bufferFrames,
                                    onBufferFrames = onBufferFrames,
                                    blockFrames = blockFrames,
                                    onBlockFrames = onBlockFrames,
                                    onCapture = onCapture,
                                    onRampTest = onRampTest,
                                    diagnostics = diagnostics,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One entry of the section list: 48 dp tall, the chosen one filled. */
@Composable
private fun NavItem(
    title: String,
    status: String,
    statusColor: androidx.compose.ui.graphics.Color,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(vertical = 2.dp)
            .clip(shape)
            .background(if (selected) Palette.Selection else Palette.Background)
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        Text(
            title,
            color = if (selected) Palette.Accent else Palette.Text,
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
        if (status.isNotBlank()) Text(status, color = statusColor, fontSize = 12.sp)
    }
}
