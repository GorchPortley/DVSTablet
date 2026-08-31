package com.turntablet.dvs.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.KeyboardType
import com.turntablet.dvs.data.Crate
import com.turntablet.dvs.data.Source
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.turntablet.dvs.data.TrackEntry

@Composable
fun LibraryPane(
    tracks: List<TrackEntry>,
    searchTerm: String,
    sortBy: String,
    selected: TrackEntry?,
    status: String,
    sources: List<Source>,
    activeSource: Source?,
    onSelectSource: (Source?) -> Unit,
    onRemoveSource: (Source) -> Unit,
    onPurge: () -> Unit,
    crates: List<Crate>,
    activeCrate: Crate?,
    onSearch: (String) -> Unit,
    onSort: (String) -> Unit,
    onSelect: (TrackEntry) -> Unit,
    onLoad: (Int, TrackEntry) -> Unit,
    onAddFolder: () -> Unit,
    onAddRekordbox: () -> Unit,
    onAnalyze: () -> Unit,
    onSelectCrate: (Crate?) -> Unit,
    onCreateCrate: (String) -> Unit,
    onAddToCrate: (Crate) -> Unit,
    onSetBpm: (TrackEntry, Double) -> Unit,
    onGridHere: (Int) -> Unit,
    onNudgeGrid: (TrackEntry, Double) -> Unit,
    onNudgeGridBeats: (TrackEntry, Double) -> Unit,
    onReanalyze: (TrackEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.background(Palette.Panel)) {

        // ---- toolbar ----
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Palette.PanelHigh)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Palette.Background)
                    .border(1.dp, Palette.Border, RoundedCornerShape(6.dp))
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                BasicTextField(
                    value = searchTerm,
                    onValueChange = onSearch,
                    singleLine = true,
                    textStyle = TextStyle(color = Palette.Text, fontSize = 13.sp),
                    cursorBrush = SolidColor(Palette.Accent),
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { inner ->
                        if (searchTerm.isEmpty()) {
                            Text("Search title, artist, album…", color = Palette.TextDim, fontSize = 13.sp)
                        }
                        inner()
                    },
                )
            }

            Spacer(Modifier.width(8.dp))
            listOf("artist" to "ARTIST", "title" to "TITLE", "bpm" to "BPM", "added" to "ADDED")
                .forEach { (key, label) ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(
                                if (sortBy == key) Palette.Accent.copy(alpha = 0.2f)
                                else Palette.Panel,
                            )
                            .clickable { onSort(key) }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        Text(
                            label,
                            color = if (sortBy == key) Palette.Accent else Palette.TextDim,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                }

            Spacer(Modifier.width(4.dp))
            ToolbarButton("+ FOLDER", onAddFolder)
            Spacer(Modifier.width(4.dp))
            ToolbarButton("+ REKORDBOX USB", onAddRekordbox)
            Spacer(Modifier.width(4.dp))
            ToolbarButton("PURGE MISSING", onPurge)
            Spacer(Modifier.width(4.dp))
            ToolbarButton("ANALYSE", onAnalyze)
        }

        if (status.isNotBlank()) {
            Text(
                status,
                color = Palette.Warn,
                fontSize = 11.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Palette.Background)
                    .padding(horizontal = 10.dp, vertical = 3.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // ---- sources ----
        SourceBar(
            sources = sources,
            active = activeSource,
            onSelect = onSelectSource,
            onRemove = onRemoveSource,
        )

        // ---- crates ----
        CrateBar(
            crates = crates,
            active = activeCrate,
            canAdd = selected != null,
            onSelectCrate = onSelectCrate,
            onCreateCrate = onCreateCrate,
            onAddToCrate = onAddToCrate,
        )

        // ---- selected track editor ----
        if (selected != null) {
            TrackEditBar(
                track = selected,
                onSetBpm = onSetBpm,
                onGridHere = onGridHere,
                onNudgeGrid = onNudgeGrid,
                onNudgeGridBeats = onNudgeGridBeats,
                onReanalyze = onReanalyze,
            )
        }

        // ---- column headers ----
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Palette.Background)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text("TITLE", Modifier.weight(3f), Palette.TextDim, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            Text("ARTIST", Modifier.weight(2f), Palette.TextDim, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            Text("BPM", Modifier.width(52.dp), Palette.TextDim, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            Text("TIME", Modifier.width(52.dp), Palette.TextDim, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(96.dp))
        }

        if (tracks.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No tracks yet", color = Palette.TextDim, fontSize = 15.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Use + FOLDER to point at the music on your tablet.",
                        color = Palette.TextDim,
                        fontSize = 12.sp,
                    )
                }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(tracks, key = { it.id }) { t ->
                    TrackRow(
                        track = t,
                        isSelected = selected?.id == t.id,
                        onSelect = { onSelect(t) },
                        onLoad = { deck -> onLoad(deck, t) },
                    )
                }
            }
        }
    }
}

/**
 * Source strip: one tab per imported folder or stick, so a friend's USB does
 * not get mixed in with the music on the tablet. The x removes that source
 * and everything that came from it.
 */
@Composable
private fun SourceBar(
    sources: List<Source>,
    active: Source?,
    onSelect: (Source?) -> Unit,
    onRemove: (Source) -> Unit,
) {
    if (sources.isEmpty()) return
    var confirming by remember { mutableStateOf<Long?>(null) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Palette.Panel)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("SOURCES", color = Palette.TextDim, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(8.dp))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f),
        ) {
            item {
                SourceChip(
                    label = "All",
                    selected = active == null,
                    onClick = { onSelect(null) },
                    onRemove = null,
                    confirming = false,
                )
            }
            items(sources, key = { it.id }) { src ->
                SourceChip(
                    label = "${src.name} (${src.count})",
                    selected = active?.id == src.id,
                    isUsb = src.kind == Source.KIND_REKORDBOX,
                    onClick = { onSelect(src) },
                    onRemove = {
                        // Two taps: removing a source throws away every track
                        // that came from it, which is not worth doing by
                        // accident on a touchscreen.
                        if (confirming == src.id) {
                            confirming = null
                            onRemove(src)
                        } else {
                            confirming = src.id
                        }
                    },
                    confirming = confirming == src.id,
                )
            }
        }
    }
}

@Composable
private fun SourceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    onRemove: (() -> Unit)?,
    confirming: Boolean,
    isUsb: Boolean = false,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(
                when {
                    confirming -> Palette.Danger.copy(alpha = 0.25f)
                    selected -> Palette.Accent.copy(alpha = 0.2f)
                    else -> Palette.PanelHigh
                },
            )
            .border(
                1.dp,
                when {
                    confirming -> Palette.Danger
                    selected -> Palette.Accent
                    else -> Palette.Border
                },
                RoundedCornerShape(5.dp),
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            (if (isUsb) "USB  " else "") + label,
            color = if (selected) Palette.Accent else Palette.Text,
            fontSize = 11.sp,
            maxLines = 1,
            modifier = Modifier
                .clickable { onClick() }
                .padding(horizontal = 9.dp, vertical = 5.dp),
        )
        if (onRemove != null) {
            Text(
                if (confirming) "SURE?" else "x",
                color = if (confirming) Palette.Danger else Palette.TextDim,
                fontSize = if (confirming) 9.sp else 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clickable { onRemove() }
                    .padding(horizontal = 7.dp, vertical = 5.dp),
            )
        }
    }
}

/** Crate strip: filter the list, and file the selected track away. */
@Composable
private fun CrateBar(
    crates: List<Crate>,
    active: Crate?,
    canAdd: Boolean,
    onSelectCrate: (Crate?) -> Unit,
    onCreateCrate: (String) -> Unit,
    onAddToCrate: (Crate) -> Unit,
) {
    var naming by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Palette.Panel)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("CRATES", color = Palette.TextDim, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(8.dp))

        LazyRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item {
                CrateChip("All tracks", active == null, false, { onSelectCrate(null) }, {})
            }
            items(crates, key = { it.id }) { c ->
                CrateChip(
                    label = "${c.name} (${c.count})",
                    selected = active?.id == c.id,
                    // Long press files the highlighted track into this crate.
                    showAdd = canAdd,
                    onClick = { onSelectCrate(c) },
                    onAdd = { onAddToCrate(c) },
                )
            }
        }

        Spacer(Modifier.width(6.dp))
        if (naming) {
            Box(
                modifier = Modifier
                    .width(150.dp)
                    .height(28.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(Palette.Background)
                    .border(1.dp, Palette.Accent, RoundedCornerShape(5.dp))
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                BasicTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    textStyle = TextStyle(color = Palette.Text, fontSize = 12.sp),
                    cursorBrush = SolidColor(Palette.Accent),
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { inner ->
                        if (newName.isEmpty()) {
                            Text("Crate name…", color = Palette.TextDim, fontSize = 12.sp)
                        }
                        inner()
                    },
                )
            }
            Spacer(Modifier.width(4.dp))
            ToolbarButton("SAVE") {
                onCreateCrate(newName)
                newName = ""
                naming = false
            }
        } else {
            ToolbarButton("+ CRATE") { naming = true }
        }
    }
}

@Composable
private fun CrateChip(
    label: String,
    selected: Boolean,
    showAdd: Boolean,
    onClick: () -> Unit,
    onAdd: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(if (selected) Palette.Accent.copy(alpha = 0.2f) else Palette.PanelHigh)
            .border(
                1.dp,
                if (selected) Palette.Accent else Palette.Border,
                RoundedCornerShape(5.dp),
            ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label,
                color = if (selected) Palette.Accent else Palette.Text,
                fontSize = 11.sp,
                maxLines = 1,
                modifier = Modifier
                    .clickable { onClick() }
                    .padding(horizontal = 9.dp, vertical = 5.dp),
            )
            // Filing a track away used to be a long press with nothing on
            // screen to suggest it, which meant nobody found it.
            if (showAdd) {
                Text(
                    "+",
                    color = Palette.Accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clickable { onAdd() }
                        .padding(end = 8.dp, start = 2.dp, top = 5.dp, bottom = 5.dp),
                )
            }
        }
    }
}

/**
 * Tempo and grid correction for the highlighted track.
 *
 * Automatic detection is good but not perfect - sparse intros make it
 * lock onto half or double time - so the tempo has to be correctable by
 * hand, and the correction has to reach a deck that already has it loaded.
 */
@Composable
private fun TrackEditBar(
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
            .background(Palette.PanelHigh)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                color = Palette.Text,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (track.analyzed) "analysed" else "not analysed yet",
                color = if (track.analyzed) Palette.TextDim else Palette.Warn,
                fontSize = 9.sp,
            )
        }

        Text(
            if (track.bpm > 0) "%.2f".format(track.bpm) else "--.--",
            color = Palette.Accent,
            fontSize = 18.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
        )
        Text(" BPM", color = Palette.TextDim, fontSize = 9.sp)
        Spacer(Modifier.width(8.dp))

        // Halving and doubling are the two corrections actually needed in
        // practice; the nudges handle a grid that drifts over a long track.
        listOf(
            "/2" to { onSetBpm(track, track.bpm / 2) },
            "-1" to { onSetBpm(track, track.bpm - 1) },
            "-.1" to { onSetBpm(track, track.bpm - 0.1) },
            "+.1" to { onSetBpm(track, track.bpm + 0.1) },
            "+1" to { onSetBpm(track, track.bpm + 1) },
            "x2" to { onSetBpm(track, track.bpm * 2) },
        ).forEach { (label, action) ->
            ToolbarButton(label) { if (track.bpm > 0) action() }
            Spacer(Modifier.width(3.dp))
        }

        Spacer(Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .width(64.dp)
                .height(28.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(Palette.Background)
                .border(1.dp, Palette.Border, RoundedCornerShape(5.dp))
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value = typed,
                onValueChange = { typed = it },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                textStyle = TextStyle(
                    color = Palette.Text, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                ),
                cursorBrush = SolidColor(Palette.Accent),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    if (typed.isEmpty()) {
                        Text("set", color = Palette.TextDim, fontSize = 11.sp)
                    }
                    inner()
                },
            )
        }
        Spacer(Modifier.width(3.dp))
        ToolbarButton("OK") {
            typed.toDoubleOrNull()?.let { onSetBpm(track, it) }
            typed = ""
        }

        Spacer(Modifier.width(10.dp))
        Text("GRID", color = Palette.TextDim, fontSize = 9.sp)
        Spacer(Modifier.width(4.dp))
        // Anchor to a deck, then trim. A hand-stopped platter is never
        // exact, and loops snap to this grid.
        for (d in 0 until 2) {
            ToolbarButton("SET ${d + 1}") { onGridHere(d) }
            Spacer(Modifier.width(3.dp))
        }
        listOf(
            "<<" to { onNudgeGrid(track, -0.010) },
            "<" to { onNudgeGrid(track, -0.001) },
            ">" to { onNudgeGrid(track, 0.001) },
            ">>" to { onNudgeGrid(track, 0.010) },
        ).forEach { (label, action) ->
            ToolbarButton(label) { if (track.bpm > 0) action() }
            Spacer(Modifier.width(3.dp))
        }
        // Half a beat moves the grid onto the off-beat, which is the usual
        // fix when analysis locked onto the wrong one.
        ToolbarButton("1/2") { if (track.bpm > 0) onNudgeGridBeats(track, 0.5) }
        Spacer(Modifier.width(3.dp))
        Text(
            "%+.0f ms".format(track.firstBeat * 1000.0),
            color = Palette.TextDim,
            fontSize = 9.sp,
            fontFamily = FontFamily.Monospace,
        )

        Spacer(Modifier.width(8.dp))
        ToolbarButton("RE-ANALYSE") { onReanalyze(track) }
    }
}

@Composable
private fun ToolbarButton(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(Palette.Panel)
            .border(1.dp, Palette.Border, RoundedCornerShape(5.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        Text(label, color = Palette.Text, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun TrackRow(
    track: TrackEntry,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onLoad: (Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isSelected) Palette.PanelHigh else Palette.Panel)
            .clickable { onSelect() }
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            track.title,
            Modifier.weight(3f),
            Palette.Text,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            track.artist,
            Modifier.weight(2f),
            Palette.TextDim,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            if (track.bpm > 0) "%.1f".format(track.bpm) else "—",
            Modifier.width(52.dp),
            if (track.analyzed) Palette.Text else Palette.TextDim,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            formatTime(track.duration),
            Modifier.width(52.dp),
            Palette.TextDim,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.width(96.dp)) {
            for (d in 0 until 2) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Palette.deck(d).copy(alpha = 0.2f))
                        .border(1.dp, Palette.deck(d), RoundedCornerShape(4.dp))
                        .clickable { onLoad(d) }
                        .padding(vertical = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "${d + 1}",
                        color = Palette.deck(d),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}
