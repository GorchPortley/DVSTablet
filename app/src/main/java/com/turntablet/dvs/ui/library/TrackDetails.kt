package com.turntablet.dvs.ui.library

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.turntablet.dvs.data.Keys
import com.turntablet.dvs.data.TrackEntry
import com.turntablet.dvs.data.Waveform
import com.turntablet.dvs.ui.GridPreview
import com.turntablet.dvs.ui.Palette
import com.turntablet.dvs.ui.formatTime
import java.io.File

/**
 * The highlighted track, docked under the list (T-077). Collapsed it is one
 * line: who, tempo, key, and the crate actions. Expanded it is the editor for
 * tempo, grid, energy and tags.
 *
 * Automatic detection is good but not perfect - sparse intros make it
 * lock onto half or double time - so the tempo has to be correctable by
 * hand, and the correction has to reach a deck that already has it loaded.
 */
@Composable
internal fun TrackStrip(
    track: TrackEntry,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    keyCamelot: Boolean,
    /** In a user crate: Move (file elsewhere, leave this one) and Remove (T-057). */
    inUserCrate: Boolean,
    moveMode: Boolean,
    onToggleMove: () -> Unit,
    onRemoveFromCrate: () -> Unit,
    /** null for a local file; for a Plex track, whether its file is on the tablet. */
    offline: Boolean?,
    offlineBusy: Boolean,
    onKeepOffline: (List<TrackEntry>) -> Unit,
    onRemoveOffline: (TrackEntry) -> Unit,
    onSetBpm: (TrackEntry, Double) -> Unit,
    onGridHere: (Int) -> Unit,
    onNudgeGrid: (TrackEntry, Double) -> Unit,
    onNudgeGridBeats: (TrackEntry, Double) -> Unit,
    onReanalyze: (TrackEntry) -> Unit,
    quickTags: List<String>,
    onSetEnergy: (Int) -> Unit,
    onSetTags: (String) -> Unit,
    waveform: Waveform?,
    previewAnchor: Double,
    onPreviewAnchor: (Double) -> Unit,
    artDir: File,
    artGeneration: Int,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Palette.PanelHigh)
            .drawBehind { drawLine(Palette.Border, Offset(0f, 0f), Offset(size.width, 0f), 1f) },
    ) {
        // ---- summary line ----
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Cover(artDir, track.key, artGeneration, 44.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    track.title,
                    color = Palette.Text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOf(track.artist, if (track.analyzed) "analysed" else "not analysed yet")
                        .filter { it.isNotBlank() }.joinToString("  ·  "),
                    color = if (track.analyzed) Palette.TextDim else Palette.Warn,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(16.dp))
            Text(
                if (track.bpm > 0) "%.2f".format(track.bpm) else "--.--",
                color = Palette.Accent,
                fontSize = 20.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
            )
            Text(" BPM", color = Palette.TextDim, fontSize = 12.sp)
            Spacer(Modifier.width(16.dp))
            Text(
                if (track.musicalKey.isBlank()) "—" else Keys.display(track.musicalKey, keyCamelot),
                color = Palette.Text,
                fontSize = 16.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.width(48.dp),
            )
            Text(formatTime(track.duration), color = Palette.TextDim, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
            Spacer(Modifier.width(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (offline != null) {
                    when {
                        offlineBusy -> LibButton("Stop fetch", { onKeepOffline(emptyList()) })
                        offline -> LibButton("Remove offline copy", { onRemoveOffline(track) })
                        else -> LibButton("Keep offline", { onKeepOffline(listOf(track)) })
                    }
                }
                if (inUserCrate) {
                    // MOVE: a crate's + in the navigation moves the track instead of copying it.
                    LibButton(if (moveMode) "Move: pick a crate" else "Move", onToggleMove, active = moveMode)
                    LibButton("Remove from crate", onRemoveFromCrate)
                }
                LibButton(if (expanded) "Close editor ▾" else "Edit ▴", onToggleExpanded, active = expanded)
            }
        }
        if (!expanded) return@Column

        GridPreview(
            waveform = waveform,
            bpm = track.bpm,
            firstBeat = track.firstBeat,
            duration = track.duration,
            anchor = previewAnchor,
            accent = Palette.Accent,
            onAnchor = onPreviewAnchor,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        TempoAndGrid(track, onSetBpm, onGridHere, onNudgeGrid, onNudgeGridBeats, onReanalyze)
        EnergyAndTags(track, quickTags, onSetEnergy, onSetTags)
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun TempoAndGrid(
    track: TrackEntry,
    onSetBpm: (TrackEntry, Double) -> Unit,
    onGridHere: (Int) -> Unit,
    onNudgeGrid: (TrackEntry, Double) -> Unit,
    onNudgeGridBeats: (TrackEntry, Double) -> Unit,
    onReanalyze: (TrackEntry) -> Unit,
) {
    var typed by remember(track.id) { mutableStateOf("") }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        GroupLabel("Tempo", Modifier.width(64.dp))
        // Halving and doubling are the two corrections actually needed in
        // practice; the nudges handle a grid that drifts over a long track.
        listOf(
            "÷2" to { onSetBpm(track, track.bpm / 2) },
            "−1" to { onSetBpm(track, track.bpm - 1) },
            "−.1" to { onSetBpm(track, track.bpm - 0.1) },
            "+.1" to { onSetBpm(track, track.bpm + 0.1) },
            "+1" to { onSetBpm(track, track.bpm + 1) },
            "×2" to { onSetBpm(track, track.bpm * 2) },
        ).forEach { (label, action) ->
            LibButton(label, { if (track.bpm > 0) action() }, minWidth = 48.dp)
        }
        Spacer(Modifier.width(4.dp))
        val apply = {
            typed.toDoubleOrNull()?.let { onSetBpm(track, it) }
            typed = ""
        }
        LibTextField(
            value = typed,
            onValueChange = { typed = it },
            placeholder = "BPM",
            modifier = Modifier.width(88.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { apply() }),
        )
        LibButton("Set", { apply() })

        Spacer(Modifier.width(24.dp))
        GroupLabel("Grid", Modifier.width(48.dp))
        // Anchor to a deck, then trim. A hand-stopped platter is never
        // exact, and loops snap to this grid.
        for (d in 0 until 2) {
            LibButton("Beat 1 ← deck ${d + 1}", { onGridHere(d) })
        }
        listOf(
            "«" to { onNudgeGrid(track, -0.010) },
            "‹" to { onNudgeGrid(track, -0.001) },
            "›" to { onNudgeGrid(track, 0.001) },
            "»" to { onNudgeGrid(track, 0.010) },
        ).forEach { (label, action) ->
            LibButton(label, { if (track.bpm > 0) action() }, minWidth = 48.dp)
        }
        // Half a beat moves the grid onto the off-beat, which is the usual
        // fix when analysis locked onto the wrong one.
        LibButton("½ beat", { if (track.bpm > 0) onNudgeGridBeats(track, 0.5) })
        Spacer(Modifier.width(4.dp))
        Text(
            // The offset is to the downbeat, which can be most of a bar,
            // so label it rather than showing a bare signed millisecond value.
            "1 @ %.0f ms".format(track.firstBeat * 1000.0),
            color = Palette.TextDim,
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
        )
        Spacer(Modifier.width(16.dp))
        LibButton("Re-analyse", { onReanalyze(track) })
    }
}

/** Energy and tags: both travel with a rekordbox export (star rating, comments). */
@Composable
private fun EnergyAndTags(
    track: TrackEntry,
    quickTags: List<String>,
    onSetEnergy: (Int) -> Unit,
    onSetTags: (String) -> Unit,
) {
    var tagText by remember(track.id, track.tags) { mutableStateOf(track.tags) }
    val focus = LocalFocusManager.current
    var hadFocus by remember(track.id) { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        GroupLabel("Energy", Modifier.width(64.dp))
        for (n in 1..5) {
            LibButton(n.toString(), { onSetEnergy(n) }, active = track.energy == n, minWidth = 44.dp)
        }
        Spacer(Modifier.width(24.dp))
        GroupLabel("Tags", Modifier.width(48.dp))
        LibTextField(
            value = tagText,
            onValueChange = { tagText = it },
            placeholder = "peak, roller…",
            modifier = Modifier.width(260.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onSetTags(tagText); focus.clearFocus() }),
            fieldModifier = Modifier.onFocusChanged {
                if (hadFocus && !it.isFocused) onSetTags(tagText)
                hadFocus = it.isFocused
            },
        )
        Spacer(Modifier.width(4.dp))
        val mine = track.tags.split(' ').filter { it.isNotEmpty() }
        for (tag in quickTags) {
            val on = tag in mine
            LibButton(tag, { onSetTags((if (on) mine - tag else mine + tag).joinToString(" ")) }, active = on)
        }
    }
}

/**
 * Transport for the preview player, shown only while something is cued.
 *
 * Deliberately at the top of the library rather than on a deck: it is not a
 * deck, and putting it near the track list is where it gets used.
 */
@Composable
internal fun PreviewBar(
    track: TrackEntry,
    // Providers: the position moves ~30x/s, so it is read here and only
    // this bar recomposes, not the screen that hosts the library.
    playingNow: () -> Boolean,
    positionNow: () -> Double,
    duration: Double,
    onToggle: () -> Unit,
    onStop: () -> Unit,
    onSeek: (Double) -> Unit,
) {
    val playing = playingNow()
    val position = positionNow()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .background(Palette.PanelHigh)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GroupLabel("Preview")
        Spacer(Modifier.width(12.dp))
        LibButton(if (playing) "Pause" else "Play", onToggle, minWidth = 72.dp)
        Spacer(Modifier.width(8.dp))
        LibButton("Stop", onStop)
        Spacer(Modifier.width(12.dp))
        Text(
            track.title,
            color = Palette.Text,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(280.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            "%s / %s".format(formatTime(position), formatTime(duration)),
            color = Palette.TextDim,
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
        )
        Spacer(Modifier.width(12.dp))
        // Tap anywhere along the bar to scrub.
        Box(
            Modifier
                .weight(1f)
                .height(CONTROL_H)
                .pointerInput(duration) {
                    detectTapGestures { o -> onSeek(o.x / size.width.toDouble()) }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(16.dp)
                    .clip(SMALL_RADIUS)
                    .background(Palette.Background),
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    if (duration > 0) {
                        val w = (position / duration).coerceIn(0.0, 1.0).toFloat() * size.width
                        drawRect(color = Palette.Accent.copy(alpha = 0.45f), size = Size(w, size.height))
                    }
                }
            }
        }
    }
}
