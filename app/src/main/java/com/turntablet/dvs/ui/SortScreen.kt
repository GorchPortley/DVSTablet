package com.turntablet.dvs.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.turntablet.dvs.DjViewModel
import com.turntablet.dvs.data.Crate

/** The rekordbox colour ids 1-8 (Pink..Purple); themed (T-076). */
private fun sortCrateColor(id: Int): Color? = Palette.CrateColors.getOrNull(id - 1)

/**
 * Full-screen sort mode: audition the queue snapshot and file each track with
 * big buttons. All state lives in [DjViewModel] so a controller can drive it.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun SortScreen(vm: DjViewModel) {
    val queue = vm.sortQueue
    val track = queue.getOrNull(vm.sortIndex)
    val userCrates = vm.crates.filter { it.kind == Crate.KIND_USER }
    val inCrates = vm.sortCrateIds
    val groups = vm.sortGridGroups()
    // Controller pads 1-16 map to the first 16 buttons in this order (A1..A8, B1..B8).
    val padOf = groups.values.flatten().take(16).withIndex().associate { (n, c) -> c.id to n }

    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
        ),
    ) {
        Column(Modifier.fillMaxSize().background(Palette.Background).padding(12.dp)) {
            if (vm.previewPair < 0) {
                Text(
                    "Pick a preview output in Setup first - sorting without audio",
                    color = Palette.Warn, fontSize = 12.sp,
                    modifier = Modifier.fillMaxWidth().background(Palette.Panel).padding(8.dp),
                )
                Spacer(Modifier.height(8.dp))
            }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                // ---- left: the track ----
                Column(Modifier.weight(1f).fillMaxSize().verticalScroll(rememberScrollState())) {
                    if (track != null) {
                        Text(
                            track.artist.ifBlank { "Unknown artist" },
                            color = Palette.TextDim, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            track.title,
                            color = Palette.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(4.dp))
                        val bits = listOfNotNull(
                            track.label.takeIf { it.isNotBlank() },
                            track.bpm.takeIf { it > 0 }?.let { "%.1f BPM".format(it) },
                            track.musicalKey.takeIf { it.isNotBlank() },
                        )
                        Text(bits.joinToString("   "), color = Palette.TextDim, fontSize = 14.sp)
                        Spacer(Modifier.height(8.dp))

                        Text("IN CRATES (tap to remove)", color = Palette.TextDim, fontSize = 9.sp)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val mine = userCrates.filter { it.id in inCrates }
                            if (mine.isEmpty()) Text("none", color = Palette.TextDim, fontSize = 12.sp)
                            mine.forEach { c ->
                                val col = sortCrateColor(c.color) ?: Palette.Accent
                                Text(
                                    c.name,
                                    color = Palette.Text, fontSize = 12.sp,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(col.copy(alpha = 0.3f))
                                        .border(1.dp, col, RoundedCornerShape(12.dp))
                                        .clickable { vm.sortToggleCrate(c) }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "ENERGY ${if (track.energy > 0) track.energy.toString() else "-"}    " +
                                "TAGS ${track.tags.ifBlank { "-" }}",
                            color = Palette.Text, fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(12.dp))

                        SortWaveform(vm, Modifier.fillMaxWidth().height(90.dp))
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            SortButton(if (vm.previewPlaying) "PAUSE" else "PLAY", Modifier.width(90.dp)) { vm.togglePreview() }
                            listOf(0, 25, 50, 75).forEach { p ->
                                SortButton("$p", Modifier.width(56.dp)) { vm.seekPreview(p / 100.0) }
                            }
                            SortButton("START ${vm.sortStartPct}%", Modifier.width(100.dp)) { vm.sortCycleStart() }
                        }
                    } else {
                        Text("Queue empty", color = Palette.TextDim, fontSize = 16.sp)
                    }
                }
                Spacer(Modifier.width(12.dp))

                // ---- right: crate grid, energy, tags ----
                Column(Modifier.weight(1.5f).fillMaxSize().verticalScroll(rememberScrollState())) {
                    if (userCrates.isEmpty()) {
                        Text("No crates yet - make some in the library first", color = Palette.TextDim, fontSize = 14.sp)
                    }
                    groups.forEach { (group, list) ->
                        Text(group.uppercase(), color = Palette.TextDim, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(3.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            list.forEach { c ->
                                val lit = c.id in inCrates
                                val label = if (group == "Other") c.name else c.name.substringAfter(" / ").trim()
                                val col = sortCrateColor(c.color) ?: Palette.Border
                                Box(
                                    Modifier
                                        .width(150.dp).height(56.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (lit) Palette.Accent.copy(alpha = 0.35f) else Palette.Panel)
                                        .border(if (lit) 3.dp else 2.dp, if (lit) Palette.Accent else col, RoundedCornerShape(8.dp))
                                        .clickable { vm.sortToggleCrate(c) }
                                        .padding(6.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        label, color = Palette.Text, fontSize = 14.sp,
                                        fontWeight = if (lit) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    )
                                    padOf[c.id]?.let { n ->
                                        Text(
                                            "${if (n < 8) 'A' else 'B'}${n % 8 + 1}",
                                            color = Palette.TextDim, fontSize = 9.sp,
                                            modifier = Modifier.align(Alignment.TopStart),
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }

                    Text("ENERGY", color = Palette.TextDim, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(3.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (1..5).forEach { n ->
                            val on = track?.energy == n
                            Box(
                                Modifier
                                    .width(64.dp).height(48.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (on) Palette.Warn.copy(alpha = 0.35f) else Palette.Panel)
                                    .border(2.dp, if (on) Palette.Warn else Palette.Border, RoundedCornerShape(8.dp))
                                    .clickable { vm.sortEnergy(n) },
                                contentAlignment = Alignment.Center,
                            ) { Text("$n", color = Palette.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
                        }
                    }
                    Spacer(Modifier.height(10.dp))

                    Text("TAGS", color = Palette.TextDim, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(3.dp))
                    val current = track?.tags?.split(' ')?.filter { it.isNotEmpty() }.orEmpty()
                    // The top tags, plus anything already on this track.
                    val shown = (vm.quickTags + current).distinct()
                    var moreOpen by remember { mutableStateOf(false) }
                    var moreFilter by remember { mutableStateOf("") }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        shown.forEach { tag ->
                            val on = tag in current
                            Text(
                                tag, color = Palette.Text, fontSize = 14.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (on) Palette.Accent.copy(alpha = 0.35f) else Palette.Panel)
                                    .border(2.dp, if (on) Palette.Accent else Palette.Border, RoundedCornerShape(8.dp))
                                    .clickable {
                                        vm.sortTags((if (on) current - tag else current + tag).joinToString(" "))
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                            )
                        }
                        var typed by remember { mutableStateOf("") }
                        val add = {
                            if (typed.isNotBlank()) {
                                vm.sortTags((current + typed.trim()).joinToString(" "))
                                typed = ""
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .width(120.dp).height(40.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Palette.Panel)
                                    .border(1.dp, Palette.Border, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 8.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                BasicTextField(
                                    value = typed,
                                    onValueChange = { typed = it },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = { add() }),
                                    textStyle = TextStyle(color = Palette.Text, fontSize = 14.sp),
                                    cursorBrush = SolidColor(Palette.Accent),
                                    modifier = Modifier.fillMaxWidth(),
                                    decorationBox = { inner ->
                                        if (typed.isEmpty()) Text("+ TAG", color = Palette.TextDim, fontSize = 13.sp)
                                        inner()
                                    },
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                            SortButton("ADD", Modifier.width(60.dp).height(40.dp)) { add() }
                            Spacer(Modifier.width(4.dp))
                            SortButton(
                                if (moreOpen) "LESS" else "MORE (${vm.allTags.size})",
                                Modifier.width(if (moreOpen) 64.dp else 96.dp).height(40.dp),
                                accent = moreOpen,
                            ) { moreOpen = !moreOpen }
                        }
                    }
                    // Every tag in the library (T-086): scrollable, filterable, tap to apply or remove.
                    if (moreOpen) {
                        Spacer(Modifier.height(6.dp))
                        Box(
                            Modifier
                                .fillMaxWidth().height(36.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Palette.Panel)
                                .border(1.dp, Palette.Border, RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            BasicTextField(
                                value = moreFilter,
                                onValueChange = { moreFilter = it },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                textStyle = TextStyle(color = Palette.Text, fontSize = 14.sp),
                                cursorBrush = SolidColor(Palette.Accent),
                                modifier = Modifier.fillMaxWidth(),
                                decorationBox = { inner ->
                                    if (moreFilter.isEmpty()) Text("Filter tags", color = Palette.TextDim, fontSize = 13.sp)
                                    inner()
                                },
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        val f = moreFilter.trim().lowercase().removePrefix("#")
                        val listed = vm.allTags.filter { f.isEmpty() || f in it.tag }
                        FlowRow(
                            modifier = Modifier.fillMaxWidth().heightIn(max = 190.dp).verticalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listed.forEach { tc ->
                                val on = tc.tag in current
                                Text(
                                    "${tc.tag} ${tc.count}", color = Palette.Text, fontSize = 14.sp,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (on) Palette.Accent.copy(alpha = 0.35f) else Palette.Panel)
                                        .border(2.dp, if (on) Palette.Accent else Palette.Border, RoundedCornerShape(8.dp))
                                        .clickable {
                                            vm.sortTags((if (on) current - tc.tag else current + tc.tag).joinToString(" "))
                                        }
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }
                }
            }

            // ---- bottom bar ----
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SortButton("BACK", Modifier.width(90.dp).height(52.dp)) { vm.sortBack() }
                SortButton("UNDO", Modifier.width(90.dp).height(52.dp), enabled = vm.sortCanUndo) { vm.sortUndo() }
                SortButton("SKIP", Modifier.width(90.dp).height(52.dp)) { vm.sortNext() }
                SortButton("NEXT", Modifier.width(90.dp).height(52.dp)) { vm.sortNext() }
                Text(
                    "${vm.sortIndex + 1} / ${queue.size}",
                    color = Palette.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                )
                SortButton(
                    if (vm.sortAutoNext) "AUTO-NEXT ✓" else "AUTO-NEXT",
                    Modifier.width(130.dp).height(52.dp),
                ) { vm.sortToggleAutoNext() }
                SortButton("DONE", Modifier.width(110.dp).height(52.dp), accent = true) { vm.sortDone() }
            }
        }
    }
}

@Composable
private fun SortButton(
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accent: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .height(40.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (accent) Palette.Accent.copy(alpha = 0.25f) else Palette.Panel)
            .border(1.dp, if (accent) Palette.Accent else Palette.Border, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (enabled) Palette.Text else Palette.TextDim,
            fontSize = 12.sp, fontWeight = FontWeight.Bold,
        )
    }
}

/** Whole-track overview of the queue track, with the preview playhead; tap to seek. */
@Composable
private fun SortWaveform(vm: DjViewModel, modifier: Modifier) {
    val wf = vm.selectedWaveform
    val track = vm.sortQueue.getOrNull(vm.sortIndex)
    Box(
        modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Palette.PanelHigh)
            .pointerInput(wf) {
                detectTapGestures { o -> vm.seekPreview((o.x / size.width.coerceAtLeast(1)).toDouble()) }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (wf != null && wf.bucketCount > 0) {
                val cols = w.toInt().coerceAtLeast(1)
                for (x in 0 until cols) {
                    val from = x * wf.bucketCount / cols
                    val to = ((x + 1) * wf.bucketCount / cols).coerceAtLeast(from + 1)
                    var pk = 0
                    for (i in from until to.coerceAtMost(wf.bucketCount)) pk = maxOf(pk, wf.peak(i))
                    val half = (pk / 255f) * h / 2f
                    drawLine(
                        Palette.Accent.copy(alpha = 0.8f),
                        Offset(x.toFloat(), h / 2f - half), Offset(x.toFloat(), h / 2f + half),
                    )
                }
            }
            // Read in the draw phase so the playhead moves without recomposing the screen.
            val dur = vm.previewDuration
            if (dur > 0 && vm.previewTrack?.id == track?.id) {
                val px = (vm.previewPosition / dur).toFloat().coerceIn(0f, 1f) * w
                drawLine(Palette.Warn, Offset(px, 0f), Offset(px, h), strokeWidth = 3f)
            }
        }
    }
}
