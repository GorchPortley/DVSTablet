package com.turntablet.dvs.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import com.turntablet.dvs.DeckUi
import com.turntablet.dvs.DjViewModel
import com.turntablet.dvs.NativeEngine
import com.turntablet.dvs.data.Keys
import com.turntablet.dvs.data.MemoryPoint
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import com.turntablet.dvs.data.TrackEntry
import kotlin.math.abs
import kotlin.math.roundToInt

fun formatTime(seconds: Double): String {
    if (!seconds.isFinite()) return "--:--"
    val neg = seconds < 0
    val s = abs(seconds).toInt()
    // Built by hand: this runs ~800x/s across both decks and String.format
    // parses its pattern and allocates a Formatter every call.
    val sec = s % 60
    return buildString(8) {
        if (neg) append('-')
        append(s / 60)
        append(':')
        if (sec < 10) append('0')
        append(sec)
    }
}

/** Performance controls are at least this tall (T-078: >= 44 dp touch targets). */
private val ControlHeight = 44.dp
private val CueHeight = 52.dp
private val LabelWidth = 40.dp
private val RowGap = 4.dp

@Composable
private fun Pill(
    label: String,
    selected: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .heightIn(min = ControlHeight)
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) accent.copy(alpha = 0.22f) else Palette.PanelHigh)
            .border(
                1.dp,
                if (selected) accent else Palette.Border,
                RoundedCornerShape(6.dp),
            )
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) accent else if (enabled) Palette.Text else Palette.TextDim,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun GridPill(
    label: String,
    selected: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val tap by rememberUpdatedState(onClick)
    val long by rememberUpdatedState(onLongClick)
    Box(
        modifier = modifier
            .heightIn(min = ControlHeight)
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) accent.copy(alpha = 0.22f) else Palette.PanelHigh)
            .border(1.dp, if (selected) accent else Palette.Border, RoundedCornerShape(6.dp))
            .pointerInput(enabled) {
                if (enabled) detectTapGestures(onTap = { tap() }, onLongPress = { long() })
            }
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) accent else if (enabled) Palette.Text else Palette.TextDim,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun RepeatPill(
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    repeat: Boolean = false,
    onClick: () -> Unit,
) {
    val cb by rememberUpdatedState(onClick)
    Box(
        modifier = modifier
            .heightIn(min = ControlHeight)
            .clip(RoundedCornerShape(6.dp))
            .background(Palette.PanelHigh)
            .border(1.dp, Palette.Border, RoundedCornerShape(6.dp))
            .pointerInput(enabled, repeat) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown()
                    cb()
                    if (repeat) {
                        val up = withTimeoutOrNull(400) { waitForUpOrCancellation() }
                        if (up == null && currentEvent.changes.any { it.pressed }) {
                            while (currentEvent.changes.any { it.pressed }) {
                                if (withTimeoutOrNull(100) { waitForUpOrCancellation() } != null) break
                                cb()
                            }
                        }
                    } else waitForUpOrCancellation()
                }
            }
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (enabled) Palette.Text else Palette.TextDim,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** One labelled group of controls: a small label column, then the controls sharing the width. */
@Composable
private fun Group(
    label: String,
    note: String? = null,
    height: androidx.compose.ui.unit.Dp = ControlHeight,
    content: @Composable RowScope.() -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(height), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(LabelWidth)) {
            Text(label, color = Palette.TextDim, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            if (note != null) {
                Text(note, color = Palette.TextDim, fontSize = 8.sp, maxLines = 1, softWrap = false)
            }
        }
        Row(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/**
 * The parts of a deck that change only on a user action or a track load.
 * Being a data class, a derivedStateOf over it fires only when one of these
 * changes, not on every 30 Hz position poll.
 */
private data class DeckSlow(
    val track: TrackEntry?,
    val mode: Int,
    val loaded: Boolean,
    val bpm: Double,
    val cues: List<Double>,
    val loopEnabled: Boolean,
    val loopLength: Double,
    val playing: Boolean,
    val internalPitch: Double,
    val slip: Boolean,
    val memory: List<MemoryPoint>,
)

private fun DeckUi.slow() = DeckSlow(
    track, mode, loaded, bpm, cues, loopEnabled, loopOut - loopIn, playing, internalPitch, slip, memory,
)

/**
 * A deck's controls (T-078 layout: header, then labelled DECK / CUES / LOOP /
 * JUMP / TEMPO rows, grid tools behind GRID). [deck] is read only inside
 * derived state and small children, so the 30 Hz poll recomposes the time,
 * BPM, status and scope readouts and nothing else.
 */
@Composable
fun DeckPanel(
    index: Int,
    deck: () -> DeckUi,
    onLoadRequested: () -> Unit,
    canDouble: Boolean,
    onDouble: () -> Unit,
    onModeChange: (Int) -> Unit,
    onCueTap: (Int) -> Unit,
    onCueLongPress: (Int) -> Unit,
    onAutoLoop: (Double) -> Unit,
    onBeatJump: (Double) -> Unit,
    onTogglePlay: () -> Unit,
    onPitch: (Double) -> Unit,
    onClearLoop: () -> Unit,
    loopInSet: Boolean,
    onLoopIn: () -> Unit,
    onLoopOut: () -> Unit,
    onRecue: () -> Unit,
    onSetGridHere: () -> Unit,
    gridLabel: String,
    gridArmed: Boolean,
    onGridTap: () -> Unit,
    onGridLong: () -> Unit,
    onTapTempo: () -> Unit,
    tapBpm: Double,
    tapCount: Int,
    modifier: Modifier = Modifier,
    stacked: Boolean = false,
    headerBelow: Boolean = false,
    tab: Int = 0,
    onTabSelect: (Int) -> Unit = {},
) {
    val accent = Palette.deck(index)
    val deckNow by rememberUpdatedState(deck)
    val s by remember { derivedStateOf { deckNow().slow() } }
    val vm: DjViewModel = viewModel()

    if (stacked) {
        StackedDeckControls(
            index, deck, s, vm, accent, headerBelow, DeckTab.of(tab), onTabSelect,
            onLoadRequested, canDouble, onDouble, onModeChange, onCueTap, onCueLongPress,
            onAutoLoop, onBeatJump, onTogglePlay, onPitch, onClearLoop, loopInSet, onLoopIn,
            onLoopOut, onRecue, onSetGridHere, gridLabel, gridArmed, onGridTap, onGridLong,
            onTapTempo, tapBpm, tapCount, modifier,
        )
        return
    }

    Column(
        modifier = modifier
            .background(Palette.Panel)
            .border(1.dp, Palette.Border)
            .padding(8.dp),
    ) {
        // ---- header ----
        Row(Modifier.fillMaxWidth().height(88.dp)) {
            Column(Modifier.weight(1f)) {
                Row(Modifier.height(ControlHeight), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(accent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "${index + 1}",
                            color = Palette.OnAccent,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Black,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            s.track?.title ?: "— empty —",
                            color = Palette.Text,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            s.track?.artist?.takeIf { it.isNotBlank() } ?: "load a track",
                            color = Palette.TextDim,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Pill("DOUBLE", false, accent, Modifier.width(72.dp), enabled = canDouble) { onDouble() }
                    Spacer(Modifier.width(4.dp))
                    Pill("LOAD", false, accent, Modifier.width(56.dp)) { onLoadRequested() }
                }
                Spacer(Modifier.height(4.dp))
                Row(Modifier.height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                    TimeReadout(deck, accent)
                    Spacer(Modifier.width(12.dp))
                    BpmReadout(deck)
                    Spacer(Modifier.width(8.dp))
                    KeyChip(s.track, vm.keyCamelot)
                    Spacer(Modifier.width(8.dp))
                    StatusReadout(deck, accent, Modifier.weight(1f))
                }
            }
            Spacer(Modifier.width(8.dp))
            ScopeReadout(deck, accent, Modifier.size(88.dp).clip(RoundedCornerShape(6.dp)))
        }

        // Always 4 dp, so a load never changes the panel's height (and the waveforms').
        LoadBar(deck, accent)
        Spacer(Modifier.height(RowGap))

        // ---- deck: vinyl mode, toggles, grid tools ----
        Group("DECK") {
            Pill("ABS", s.mode == NativeEngine.MODE_ABSOLUTE, accent, Modifier.weight(1f)) {
                onModeChange(NativeEngine.MODE_ABSOLUTE)
            }
            Pill("REL", s.mode == NativeEngine.MODE_RELATIVE, accent, Modifier.weight(1f)) {
                onModeChange(NativeEngine.MODE_RELATIVE)
            }
            Pill("INT", s.mode == NativeEngine.MODE_INTERNAL, accent, Modifier.weight(1f)) {
                onModeChange(NativeEngine.MODE_INTERNAL)
            }
            Pill("RECUE", false, accent, Modifier.weight(1.2f)) { onRecue() }
            Spacer(Modifier.width(4.dp))
            // T-072 quantize. One app-wide setting; every deck shows it.
            Pill("Q", vm.quantize, accent, Modifier.weight(1f)) { vm.enableQuantize(!vm.quantize) }
            // T-073 slip, per deck. ABS takes its position from the record,
            // so slip has nothing to do there.
            val slipUsable = s.mode != NativeEngine.MODE_ABSOLUTE
            Pill("SLIP", slipUsable && vm.slipDecks.getOrElse(index) { false }, accent, Modifier.weight(1f),
                enabled = slipUsable) { vm.toggleSlip(index) }
            // T-074 master tempo (key lock), per deck, in every mode; the
            // engine lets go while scratching or far off nominal speed.
            // Long press: MT quality for every deck, High (Signalsmith,
            // shown "MT") or Light (WSOLA, shown "MT·L").
            GridPill(
                if (vm.keyLockLight) "MT·L" else "MT",
                vm.keyLockDecks.getOrElse(index) { false },
                accent,
                Modifier.weight(1f),
                onClick = { vm.toggleKeyLock(index) },
                onLongClick = { vm.toggleKeyLockQuality() },
            )
            Spacer(Modifier.width(4.dp))
            GridTools(
                accent = accent,
                loaded = s.loaded,
                bpm = s.bpm,
                onSetGridHere = onSetGridHere,
                gridLabel = gridLabel,
                gridArmed = gridArmed,
                onGridTap = onGridTap,
                onGridLong = onGridLong,
                onTapTempo = onTapTempo,
                tapBpm = tapBpm,
                tapCount = tapCount,
                modifier = Modifier.weight(1.2f),
            )
        }

        Spacer(Modifier.height(RowGap))

        // ---- hot cues: one row of eight, each in its T-063 colour ----
        val onHold: (Int) -> Unit = { vm.holdCue(index, it) }
        val onRelease: (Int) -> Unit = { vm.releaseCue(index, it) }
        Group("CUES", height = CueHeight) {
            for (i in 0 until 8) {
                CueButton(i, s.cues.getOrElse(i) { -1.0 }, Modifier.weight(1f),
                    onCueTap, onCueLongPress, s.slip, onHold, onRelease)
            }
        }

        Spacer(Modifier.height(RowGap))

        // ---- auto loop ----
        Group("LOOP") {
            listOf(1.0, 2.0, 4.0, 8.0, 16.0).forEach { beats ->
                Pill(
                    if (beats < 1) "1/${(1 / beats).roundToInt()}" else beats.roundToInt().toString(),
                    s.loopEnabled &&
                        s.bpm > 0 &&
                        abs(s.loopLength - beats * 60.0 / s.bpm) < 0.02,
                    accent,
                    Modifier.weight(1f),
                    enabled = s.bpm > 0,
                ) { onAutoLoop(beats) }
            }
            Pill("OFF", !s.loopEnabled, accent, Modifier.weight(1f)) { onClearLoop() }
            Pill("IN", loopInSet, accent, Modifier.weight(1f), enabled = s.loaded) { onLoopIn() }
            Pill("OUT", false, accent, Modifier.weight(1f), enabled = s.loaded) { onLoopOut() }
        }

        Spacer(Modifier.height(RowGap))

        // ---- beat jump ----
        // Absolute mode ties the track to the record, so there is nothing to
        // jump; the row greys out rather than disappearing so its absence is
        // explained rather than mysterious.
        val canJump = s.bpm > 0 && s.mode != 0
        Group("JUMP", note = if (canJump) null else "rel/int") {
            listOf(-16.0, -8.0, -4.0, -1.0, 1.0, 4.0, 8.0, 16.0).forEach { beats ->
                Pill(
                    (if (beats > 0) "+" else "") + beats.roundToInt().toString(),
                    false,
                    accent,
                    Modifier.weight(1f),
                    enabled = canJump,
                ) { onBeatJump(beats) }
            }
        }

        Spacer(Modifier.height(RowGap))

        // ---- internal transport ----
        // Only Internal has a transport of its own; in the vinyl modes the
        // record is the transport, so the row explains itself rather than
        // silently doing nothing.
        val internal = s.mode == 2
        Group("TEMPO", note = if (internal) null else "int only") {
            Pill(
                if (s.playing && internal) "PAUSE" else "PLAY",
                s.playing && internal,
                accent,
                Modifier.weight(1.4f),
                enabled = s.loaded,
            ) { onTogglePlay() }
            listOf("-4" to -4.0, "-1" to -1.0, "-.1" to -0.1, "0" to 0.0, "+.1" to 0.1, "+1" to 1.0, "+4" to 4.0)
                .forEach { (label, pct) ->
                    if (pct == 0.0) {
                        // The readout doubles as RESET.
                        PitchReset(internal, s.internalPitch, Modifier.weight(1.4f)) { onPitch(0.0) }
                    } else {
                        // The 0.1% steps repeat while held; INT only (in ABS/REL the record sets speed).
                        RepeatPill(
                            label,
                            Modifier.weight(1f),
                            enabled = internal,
                            repeat = abs(pct) == 0.1,
                        ) { onPitch(pct) }
                    }
                }
        }
    }
}

/**
 * The control tabs of the stacked layout (T-083), in display order. A new tab
 * is one entry here plus its branch in [StackedDeckControls]'s `when`; the
 * saved choice is the ordinal, so append rather than reorder.
 */
enum class DeckTab(val label: String) {
    CUES("CUES"),
    LOOP("LOOP"),
    TEMPO("TEMPO"),
    GRID("GRID"),
    MEMORY("MEMORY");

    companion object {
        fun of(ordinal: Int): DeckTab = entries.getOrElse(ordinal) { CUES }
    }
}

private val HeaderHeight = 60.dp
private val TabBarHeight = 44.dp
/** Every tab's content is this tall, so switching tabs never resizes the block. */
/* 56 dp of controls plus 10 dp above and 6 dp below, clear of the tab bar (T-084). */
private val TabContentHeight = 72.dp

/**
 * A deck's controls in the stacked DVS layout (T-083): one header row (track,
 * time, BPM, key, vinyl mode, status, scope, LOAD/DOUBLE) on the side nearest
 * the deck's waveforms, then a tab bar and one fixed-height row of controls.
 * Same recomposition rules as [DeckPanel]: [deck] is read only in the small
 * readouts; everything else comes from the derived [s].
 */
@Composable
private fun StackedDeckControls(
    index: Int,
    deck: () -> DeckUi,
    s: DeckSlow,
    vm: DjViewModel,
    accent: Color,
    headerBelow: Boolean,
    tab: DeckTab,
    onTabSelect: (Int) -> Unit,
    onLoadRequested: () -> Unit,
    canDouble: Boolean,
    onDouble: () -> Unit,
    onModeChange: (Int) -> Unit,
    onCueTap: (Int) -> Unit,
    onCueLongPress: (Int) -> Unit,
    onAutoLoop: (Double) -> Unit,
    onBeatJump: (Double) -> Unit,
    onTogglePlay: () -> Unit,
    onPitch: (Double) -> Unit,
    onClearLoop: () -> Unit,
    loopInSet: Boolean,
    onLoopIn: () -> Unit,
    onLoopOut: () -> Unit,
    onRecue: () -> Unit,
    onSetGridHere: () -> Unit,
    gridLabel: String,
    gridArmed: Boolean,
    onGridTap: () -> Unit,
    onGridLong: () -> Unit,
    onTapTempo: () -> Unit,
    tapBpm: Double,
    tapCount: Int,
    modifier: Modifier,
) {
    val header: @Composable () -> Unit = {
        StackedHeader(index, deck, s, vm, accent, onLoadRequested, canDouble, onDouble, onModeChange)
    }
    val tabs: @Composable () -> Unit = {
        DeckTabBar(
            tab,
            accent,
            busy = { t ->
                when (t) {
                    DeckTab.LOOP -> s.loopEnabled || loopInSet
                    DeckTab.GRID -> gridArmed || tapCount > 0
                    else -> false
                }
            },
            onTabSelect,
        )
    }
    val tall = Modifier.fillMaxHeight()
    val content: @Composable () -> Unit = {
        Row(
            Modifier.fillMaxWidth().height(TabContentHeight).padding(top = 10.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (tab) {
                DeckTab.CUES -> {
                    // ---- hot cues: one row of eight, each in its T-063 colour ----
                    val onHold: (Int) -> Unit = { vm.holdCue(index, it) }
                    val onRelease: (Int) -> Unit = { vm.releaseCue(index, it) }
                    for (i in 0 until 8) {
                        CueButton(i, s.cues.getOrElse(i) { -1.0 }, Modifier.weight(1f),
                            onCueTap, onCueLongPress, s.slip, onHold, onRelease)
                    }
                    Spacer(Modifier.width(12.dp))
                    // T-072 quantize. One app-wide setting; every deck shows it.
                    Pill("Q", vm.quantize, accent, Modifier.width(80.dp).then(tall)) {
                        vm.enableQuantize(!vm.quantize)
                    }
                    // T-073 slip, per deck. ABS takes its position from the record,
                    // so slip has nothing to do there.
                    val slipUsable = s.mode != NativeEngine.MODE_ABSOLUTE
                    Pill("SLIP", slipUsable && vm.slipDecks.getOrElse(index) { false }, accent,
                        Modifier.width(80.dp).then(tall), enabled = slipUsable) { vm.toggleSlip(index) }
                }
                DeckTab.LOOP -> {
                    SubLabel("LOOP")
                    listOf(1.0, 2.0, 4.0, 8.0, 16.0).forEach { beats ->
                        Pill(
                            beats.roundToInt().toString(),
                            s.loopEnabled && s.bpm > 0 && abs(s.loopLength - beats * 60.0 / s.bpm) < 0.02,
                            accent,
                            Modifier.weight(1f).then(tall),
                            enabled = s.bpm > 0,
                        ) { onAutoLoop(beats) }
                    }
                    Pill("OFF", !s.loopEnabled, accent, Modifier.weight(1f).then(tall)) { onClearLoop() }
                    Pill("IN", loopInSet, accent, Modifier.weight(1f).then(tall), enabled = s.loaded) { onLoopIn() }
                    Pill("OUT", false, accent, Modifier.weight(1f).then(tall), enabled = s.loaded) { onLoopOut() }
                    Spacer(Modifier.width(12.dp))
                    // Absolute mode ties the track to the record, so there is nothing to jump.
                    val canJump = s.bpm > 0 && s.mode != 0
                    SubLabel("JUMP", if (canJump) null else "rel/int")
                    listOf(-16.0, -8.0, -4.0, -1.0, 1.0, 4.0, 8.0, 16.0).forEach { beats ->
                        Pill(
                            (if (beats > 0) "+" else "") + beats.roundToInt().toString(),
                            false,
                            accent,
                            Modifier.weight(1f).then(tall),
                            enabled = canJump,
                        ) { onBeatJump(beats) }
                    }
                }
                DeckTab.TEMPO -> {
                    // Only Internal has a transport of its own; in the vinyl modes
                    // the record is the transport.
                    val internal = s.mode == NativeEngine.MODE_INTERNAL
                    SubLabel("TEMPO", if (internal) null else "int only")
                    Pill(
                        if (s.playing && internal) "PAUSE" else "PLAY",
                        s.playing && internal,
                        accent,
                        Modifier.weight(1.4f).then(tall),
                        enabled = s.loaded,
                    ) { onTogglePlay() }
                    listOf("-4" to -4.0, "-1" to -1.0, "-.1" to -0.1, "0" to 0.0, "+.1" to 0.1, "+1" to 1.0, "+4" to 4.0)
                        .forEach { (label, pct) ->
                            if (pct == 0.0) {
                                // The readout doubles as RESET.
                                PitchReset(internal, s.internalPitch, Modifier.weight(1.4f).then(tall)) { onPitch(0.0) }
                            } else {
                                RepeatPill(label, Modifier.weight(1f).then(tall), enabled = internal,
                                    repeat = abs(pct) == 0.1) { onPitch(pct) }
                            }
                        }
                    Spacer(Modifier.width(12.dp))
                    // T-074 master tempo; long press picks MT quality for every deck.
                    GridPill(
                        if (vm.keyLockLight) "MT·L" else "MT",
                        vm.keyLockDecks.getOrElse(index) { false },
                        accent,
                        Modifier.weight(1f).then(tall),
                        onClick = { vm.toggleKeyLock(index) },
                        onLongClick = { vm.toggleKeyLockQuality() },
                    )
                    Pill("RECUE", false, accent, Modifier.weight(1.2f).then(tall)) { onRecue() }
                }
                DeckTab.GRID -> {
                    SubLabel("GRID")
                    // Regridding on the fly: drops the "1" on whatever is playing now.
                    Pill("SET 1", false, accent, Modifier.weight(1f).then(tall), enabled = s.loaded && s.bpm > 0) {
                        onSetGridHere()
                    }
                    // Two-step grid: tap a downbeat ("1.1"), then a later bar line;
                    // long-press the second step to pick a longer span.
                    GridPill(gridLabel, gridArmed, accent, Modifier.weight(1f).then(tall),
                        enabled = s.loaded, onClick = onGridTap, onLongClick = onGridLong)
                    // Tap tempo; the label carries the running estimate.
                    Pill(
                        when {
                            tapBpm > 0 && tapCount >= 2 -> "%.1f".format(tapBpm)
                            tapCount > 0 -> "TAP $tapCount"
                            else -> "TAP"
                        },
                        tapCount > 0,
                        accent,
                        Modifier.weight(1f).then(tall),
                        enabled = s.loaded,
                    ) { onTapTempo() }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "SET 1: the beat playing now is a downbeat.  1.1 / 2.1: tap two bar lines " +
                            "(hold for a longer span).  TAP: tap along to measure the tempo.",
                        color = Palette.TextDim,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(3f),
                    )
                }
                DeckTab.MEMORY -> {
                    // ---- T-082 memory cues and saved loops: a scrolling strip of
                    // points between rekordbox-style CALL buttons, then ADD / DEL ----
                    val selected = vm.memorySelected.getOrElse(index) { -1 }
                    SubLabel("MEMORY", if (s.memory.isEmpty()) "none" else s.memory.size.toString())
                    Pill("< CALL", false, accent, Modifier.width(80.dp).then(tall), enabled = s.memory.isNotEmpty()) {
                        vm.stepMemory(index, -1)
                    }
                    Row(
                        Modifier.weight(1f).fillMaxHeight().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (s.memory.isEmpty()) {
                            Text(
                                if (s.loaded) "No memory cues. ADD saves the playhead, or the active loop."
                                else "Load a track",
                                color = Palette.TextDim,
                                fontSize = 12.sp,
                                maxLines = 1,
                                modifier = Modifier.padding(start = 6.dp),
                            )
                        }
                        s.memory.forEachIndexed { i, p ->
                            MemoryChip(
                                i, p, i == selected, accent, s.slip && !p.isLoop,
                                onCall = { vm.callMemory(index, it) },
                                onPick = { vm.pickMemory(index, it) },
                                onHold = { vm.holdMemory(index, it) },
                                onRelease = { vm.releaseMemory(index) },
                            )
                        }
                    }
                    Pill("CALL >", false, accent, Modifier.width(80.dp).then(tall), enabled = s.memory.isNotEmpty()) {
                        vm.stepMemory(index, 1)
                    }
                    Spacer(Modifier.width(12.dp))
                    Pill("ADD", false, accent, Modifier.width(72.dp).then(tall), enabled = s.loaded) {
                        vm.addMemory(index)
                    }
                    Pill("DEL", false, accent, Modifier.width(72.dp).then(tall), enabled = selected in s.memory.indices) {
                        vm.deleteMemory(index)
                    }
                }
            }
        }
    }

    Column(
        modifier = modifier
            .background(Palette.Panel)
            .border(1.dp, Palette.Border)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        if (headerBelow) {
            tabs()
            content()
            Spacer(Modifier.height(RowGap))
            LoadBar(deck, accent)
            header()
        } else {
            header()
            LoadBar(deck, accent)
            Spacer(Modifier.height(RowGap))
            tabs()
            content()
        }
    }
}

/** A small label in front of a group of controls inside a tab. */
@Composable
private fun SubLabel(label: String, note: String? = null) {
    Column(Modifier.width(LabelWidth)) {
        Text(label, color = Palette.TextDim, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        if (note != null) {
            Text(note, color = Palette.TextDim, fontSize = 8.sp, maxLines = 1, softWrap = false)
        }
    }
}

/** The stacked layout's always-visible header row. */
@Composable
private fun StackedHeader(
    index: Int,
    deck: () -> DeckUi,
    s: DeckSlow,
    vm: DjViewModel,
    accent: Color,
    onLoadRequested: () -> Unit,
    canDouble: Boolean,
    onDouble: () -> Unit,
    onModeChange: (Int) -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(HeaderHeight), verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(accent),
            contentAlignment = Alignment.Center,
        ) {
            Text("${index + 1}", color = Palette.OnAccent, fontSize = 18.sp, fontWeight = FontWeight.Black)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                s.track?.title ?: "— empty —",
                color = Palette.Text,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                s.track?.artist?.takeIf { it.isNotBlank() } ?: "load a track",
                color = Palette.TextDim,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(12.dp))
        TimeReadout(deck, accent)
        Spacer(Modifier.width(16.dp))
        BpmReadout(deck)
        Spacer(Modifier.width(10.dp))
        KeyChip(s.track, vm.keyCamelot)
        Spacer(Modifier.width(16.dp))
        Row(Modifier.width(192.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Pill("ABS", s.mode == NativeEngine.MODE_ABSOLUTE, accent, Modifier.weight(1f)) {
                onModeChange(NativeEngine.MODE_ABSOLUTE)
            }
            Pill("REL", s.mode == NativeEngine.MODE_RELATIVE, accent, Modifier.weight(1f)) {
                onModeChange(NativeEngine.MODE_RELATIVE)
            }
            Pill("INT", s.mode == NativeEngine.MODE_INTERNAL, accent, Modifier.weight(1f)) {
                onModeChange(NativeEngine.MODE_INTERNAL)
            }
        }
        Spacer(Modifier.width(12.dp))
        StatusReadout(deck, accent, Modifier.width(170.dp))
        Spacer(Modifier.width(8.dp))
        ScopeReadout(deck, accent, Modifier.size(52.dp).clip(RoundedCornerShape(6.dp)))
        Spacer(Modifier.width(12.dp))
        Pill("DOUBLE", false, accent, Modifier.width(80.dp), enabled = canDouble) { onDouble() }
        Spacer(Modifier.width(4.dp))
        Pill("LOAD", false, accent, Modifier.width(64.dp)) { onLoadRequested() }
        Spacer(Modifier.width(4.dp))
        // T-084 eject. A deck that is playing (INT) or under a moving record needs a
        // second tap within 3 s, so one stray tap never kills a set.
        var confirm by remember { mutableStateOf(false) }
        LaunchedEffect(confirm) {
            if (confirm) {
                delay(3000)
                confirm = false
            }
        }
        Pill(
            if (confirm) "SURE?" else "EJECT", confirm, accent, Modifier.width(72.dp),
            enabled = s.loaded || s.track != null,
        ) {
            val live = if (s.mode == NativeEngine.MODE_INTERNAL) s.playing else deck().signalDb > -50.0
            if (live && !confirm) confirm = true else {
                confirm = false
                vm.unload(index)
            }
        }
    }
}

/**
 * The tab switcher: a full-width bar on its own dark strip, deliberately not
 * pill-shaped like the buttons. The open tab is filled with the deck colour
 * in bold; the others are plain labels with an underline. [busy] puts a dot
 * on a closed tab whose state is live (a loop running, a grid tap armed).
 */
@Composable
private fun DeckTabBar(
    selected: DeckTab,
    accent: Color,
    busy: (DeckTab) -> Boolean,
    onSelect: (Int) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(TabBarHeight)
            .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
            .background(Palette.Background),
    ) {
        DeckTab.entries.forEach { t ->
            val on = t == selected
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(if (on) accent else Color.Transparent)
                    .clickable { onSelect(t.ordinal) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (!on && busy(t)) "${t.label}  •" else t.label,
                    color = if (on) Palette.OnAccent else Palette.TextDim,
                    fontSize = if (on) 17.sp else 15.sp,
                    fontWeight = if (on) FontWeight.Black else FontWeight.Medium,
                    letterSpacing = 2.sp,
                    maxLines = 1,
                )
                if (!on) {
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(2.dp)
                            .background(Palette.Border),
                    )
                }
            }
        }
    }
}

/** INT pitch readout; tapping it resets to nominal (the old RESET pill). */
@Composable
private fun PitchReset(internal: Boolean, pitch: Double, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier
            .heightIn(min = ControlHeight)
            .clip(RoundedCornerShape(6.dp))
            .background(Palette.PanelHigh)
            .border(1.dp, Palette.Border, RoundedCornerShape(6.dp))
            .clickable(enabled = internal) { onClick() },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            if (internal) "%+.1f%%".format((pitch - 1.0) * 100.0) else "vinyl",
            color = if (internal) Palette.Text else Palette.TextDim,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            softWrap = false,
        )
        Text("RESET", color = Palette.TextDim, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/**
 * GRID button and the small panel it opens above itself: SET 1, the two-step
 * 1.1 / 2.1 grid and tap tempo. Set-up tools, so they stay out of the
 * performance rows; the panel stays open until GRID or DONE is pressed so
 * several taps in a row do not need reopening it.
 */
@Composable
private fun GridTools(
    accent: Color,
    loaded: Boolean,
    bpm: Double,
    onSetGridHere: () -> Unit,
    gridLabel: String,
    gridArmed: Boolean,
    onGridTap: () -> Unit,
    onGridLong: () -> Unit,
    onTapTempo: () -> Unit,
    tapBpm: Double,
    tapCount: Int,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Pill("GRID", open || gridArmed || tapCount > 0, accent, Modifier.fillMaxWidth()) { open = !open }
        if (open) {
            Popup(
                popupPositionProvider = AboveAnchor,
                onDismissRequest = { open = false },
                properties = PopupProperties(focusable = false, dismissOnClickOutside = false),
            ) {
                Row(
                    modifier = Modifier
                        .padding(bottom = 4.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Palette.Panel)
                        .border(1.dp, accent, RoundedCornerShape(8.dp))
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("GRID", color = Palette.TextDim, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.width(LabelWidth))
                    // Regridding on the fly: drops the "1" on whatever is playing
                    // right now, which is the only way to fix a grid by ear.
                    Pill("SET 1", false, accent, Modifier.width(64.dp), enabled = loaded && bpm > 0) {
                        onSetGridHere()
                    }
                    // Two-step grid: tap on a downbeat ("1.1"), then on a later bar
                    // line ("2.1"); long-press the second step to pick a longer span.
                    // Highlighted only while the first tap is armed.
                    GridPill(gridLabel, gridArmed, accent, Modifier.width(64.dp),
                        enabled = loaded, onClick = onGridTap, onLongClick = onGridLong)
                    // Tap tempo. The label carries the running estimate so there is
                    // something to watch settle while tapping.
                    Pill(
                        when {
                            tapBpm > 0 && tapCount >= 2 -> "%.1f".format(tapBpm)
                            tapCount > 0 -> "TAP $tapCount"
                            else -> "TAP"
                        },
                        tapCount > 0,
                        accent,
                        Modifier.width(72.dp),
                        enabled = loaded,
                    ) { onTapTempo() }
                    Spacer(Modifier.width(4.dp))
                    Pill("DONE", false, accent, Modifier.width(64.dp)) { open = false }
                }
            }
        }
    }
}

/** Puts a popup right-aligned just above its anchor, or below it if there is no room. */
private object AboveAnchor : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val maxX = (windowSize.width - popupContentSize.width).coerceAtLeast(0)
        val x = (anchorBounds.right - popupContentSize.width).coerceIn(0, maxX)
        val above = anchorBounds.top - popupContentSize.height
        return IntOffset(x, if (above >= 0) above else anchorBounds.bottom)
    }
}

// ---- small readouts: the only parts of the panel that follow the 30 Hz poll ----

@Composable
private fun TimeReadout(deck: () -> DeckUi, accent: Color) {
    val d = deck()
    val remaining = (d.duration - d.position).coerceAtLeast(0.0)
    Column {
        Text(
            formatTime(d.position),
            color = accent,
            fontSize = 24.sp,
            lineHeight = 26.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
        Text(
            "-${formatTime(remaining)}",
            color = Palette.TextDim,
            fontSize = 11.sp,
            lineHeight = 12.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
        )
    }
}

@Composable
private fun BpmReadout(deck: () -> DeckUi) {
    val d = deck()
    Column(horizontalAlignment = Alignment.End) {
        val effBpm = if (d.bpm > 0) d.bpm * abs(d.pitch) else 0.0
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                if (effBpm > 0) "%.1f".format(effBpm) else "--.-",
                color = Palette.Text,
                fontSize = 18.sp,
                lineHeight = 20.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Text(" BPM", color = Palette.TextDim, fontSize = 9.sp, lineHeight = 14.sp, maxLines = 1)
        }
        val pitchPct = (d.pitch - 1.0) * 100.0
        Text(
            if (d.pitch != 0.0) "%+.1f%%".format(pitchPct) else "stopped",
            color = if (abs(pitchPct) < 0.05) Palette.TextDim else Palette.Warn,
            fontSize = 11.sp,
            lineHeight = 12.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
        )
    }
}

/** The loaded track's key (T-071), spelled the way the library is set to show keys. */
@Composable
private fun KeyChip(track: TrackEntry?, camelot: Boolean) {
    val raw = track?.musicalKey.orEmpty()
    Box(
        Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(Palette.PanelHigh)
            .border(1.dp, Palette.Border, RoundedCornerShape(4.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(
            if (raw.isBlank()) "—" else Keys.display(raw, camelot),
            color = if (raw.isBlank()) Palette.TextDim else Palette.Text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun StatusReadout(deck: () -> DeckUi, accent: Color, modifier: Modifier) {
    val d = deck()
    val statusText: String
    val statusColor: Color
    when {
        d.mode == NativeEngine.MODE_INTERNAL -> {
            statusText = "INTERNAL"; statusColor = Palette.TextDim
        }
        d.locked -> {
            statusText = "TRACKING  %.0f dB".format(d.signalDb); statusColor = Palette.Accent
        }
        d.signalDb > -60 -> {
            statusText = "SIGNAL, NO LOCK  %.0f dB".format(d.signalDb)
            statusColor = Palette.Warn
        }
        else -> {
            statusText = "NO SIGNAL"; statusColor = Palette.Danger
        }
    }
    Column(modifier, horizontalAlignment = Alignment.End) {
        Text(
            statusText,
            color = statusColor,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
        )
        if (d.cueZones) {
            // T-067: needle drops into minutes 1-8 play hot cues 1-8.
            Spacer(Modifier.height(2.dp))
            Text(
                "ZONES",
                color = Palette.OnAccent,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .background(accent)
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }
    }
}

@Composable
private fun ScopeReadout(deck: () -> DeckUi, accent: Color, modifier: Modifier) {
    TimecodeScope(deck = deck(), accent = accent, modifier = modifier)
}

@Composable
private fun LoadBar(deck: () -> DeckUi, accent: Color) {
    val d = deck()
    Box(Modifier.fillMaxWidth().height(4.dp)) {
        if (d.loading) {
            LinearProgressIndicator(
                progress = { d.loadProgress },
                modifier = Modifier.fillMaxWidth().height(3.dp),
                color = accent,
                trackColor = Palette.PanelHigh,
            )
        }
    }
}

@Composable
private fun CueButton(
    index: Int,
    position: Double,
    modifier: Modifier,
    onTap: (Int) -> Unit,
    onLongPress: (Int) -> Unit,
    slip: Boolean,
    onHold: (Int) -> Unit,
    onRelease: (Int) -> Unit,
) {
    val set = position >= 0
    // T-063: each pad wears its cue's colour, the same one the waveform marks use.
    val color = cueColor(index)
    // The gesture coroutine outlives recompositions; call through the latest
    // callbacks, not the ones captured when the button first appeared.
    val tap by rememberUpdatedState(onTap)
    val long by rememberUpdatedState(onLongPress)
    val hold by rememberUpdatedState(onHold)
    val release by rememberUpdatedState(onRelease)
    Box(
        modifier = modifier
            .height(CueHeight)
            .clip(RoundedCornerShape(6.dp))
            .background(if (set) color.copy(alpha = 0.25f) else Palette.PanelHigh)
            .border(1.dp, if (set) color else Palette.Border, RoundedCornerShape(6.dp))
            .pointerInputCue(index, { tap(it) }, { long(it) }, slip && set,
                { hold(it) }, { release(it) }),
        contentAlignment = Alignment.Center,
    ) {
        // Single lines only, and a pad tall enough for both: a wrapped or
        // clipped second line made the cue time (or the hint) go missing.
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "${index + 1}",
                color = if (set) color else Palette.TextDim,
                fontSize = 14.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
            )
            if (set) {
                Text(
                    formatTime(position),
                    color = Palette.TextDim,
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    softWrap = false,
                )
            } else {
                // Setting a cue is a long press, and nothing said so - the
                // same thing that hid crate filing for weeks.
                Text(
                    "hold to set",
                    color = Palette.TextDim.copy(alpha = 0.7f),
                    fontSize = 8.sp,
                    lineHeight = 10.sp,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/**
 * One memory point in the MEMORY tab (T-082), in its waveform colour. Tap
 * calls it, long press only picks it (for DEL). With [slipHold] (SLIP on, a
 * cue) the press is held like a hot cue: down jumps, up returns the track.
 */
@Composable
private fun MemoryChip(
    i: Int,
    p: MemoryPoint,
    selected: Boolean,
    accent: Color,
    slipHold: Boolean,
    onCall: (Int) -> Unit,
    onPick: (Int) -> Unit,
    onHold: (Int) -> Unit,
    onRelease: (Int) -> Unit,
) {
    val color = memoryColor(p.colour)
    val call by rememberUpdatedState(onCall)
    val pick by rememberUpdatedState(onPick)
    val hold by rememberUpdatedState(onHold)
    val release by rememberUpdatedState(onRelease)
    Box(
        modifier = Modifier
            .width(96.dp)
            .fillMaxHeight()
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) accent.copy(alpha = 0.22f) else Palette.PanelHigh)
            .border(if (selected) 2.dp else 1.dp, if (selected) accent else color.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
            .pointerInputCue(i, { call(it) }, { pick(it) }, slipHold, { hold(it) }, { release(it) }),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                p.label.ifEmpty { if (p.isLoop) "LOOP" else "CUE" },
                color = color,
                fontSize = 12.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (p.isLoop) formatTime(p.time) + "-" + formatTime(p.loopEnd!!) else formatTime(p.time),
                color = Palette.TextDim,
                fontSize = 10.sp,
                lineHeight = 12.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/**
 * Tap jumps to the cue; long press sets it, or clears one already set.
 * With [slipHold] (T-073: slip on, cue set) the press is held instead: down
 * jumps, up returns the track, so clearing a cue needs SLIP off.
 */
private fun Modifier.pointerInputCue(
    index: Int,
    onTap: (Int) -> Unit,
    onLongPress: (Int) -> Unit,
    slipHold: Boolean,
    onHold: (Int) -> Unit,
    onRelease: (Int) -> Unit,
): Modifier = this.pointerInput(index, slipHold) {
    if (slipHold) {
        awaitEachGesture {
            awaitFirstDown()
            onHold(index)
            // finally: a gesture cancelled mid-hold must not leave the cue held.
            try { waitForUpOrCancellation() } finally { onRelease(index) }
        }
        return@pointerInput
    }
    detectTapGestures(
        onTap = { onTap(index) },
        onLongPress = { onLongPress(index) },
    )
}
