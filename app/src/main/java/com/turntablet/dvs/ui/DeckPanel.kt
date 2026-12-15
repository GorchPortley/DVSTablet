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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.turntablet.dvs.DeckUi
import com.turntablet.dvs.DjViewModel
import com.turntablet.dvs.NativeEngine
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
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) accent.copy(alpha = 0.22f) else Palette.PanelHigh)
            .border(
                1.dp,
                if (selected) accent else Palette.Border,
                RoundedCornerShape(6.dp),
            )
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 10.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) accent else if (enabled) Palette.Text else Palette.TextDim,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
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
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) accent.copy(alpha = 0.22f) else Palette.PanelHigh)
            .border(1.dp, if (selected) accent else Palette.Border, RoundedCornerShape(6.dp))
            .pointerInput(enabled) {
                if (enabled) detectTapGestures(onTap = { tap() }, onLongPress = { long() })
            }
            .padding(horizontal = 10.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) accent else if (enabled) Palette.Text else Palette.TextDim,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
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
            .padding(horizontal = 4.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (enabled) Palette.Text else Palette.TextDim,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
fun DeckPanel(
    deck: DeckUi,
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
    onGridTap: () -> Unit,
    onGridLong: () -> Unit,
    onTapTempo: () -> Unit,
    tapBpm: Double,
    tapCount: Int,
    modifier: Modifier = Modifier,
) {
    val accent = Palette.deck(deck.index)
    val remaining = (deck.duration - deck.position).coerceAtLeast(0.0)

    Column(
        modifier = modifier
            .background(Palette.Panel)
            .border(1.dp, Palette.Border)
            .padding(10.dp),
    ) {
        // ---- title row ----
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(accent),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "${deck.index + 1}",
                    color = Palette.OnAccent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Black,
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    deck.track?.title ?: "— empty —",
                    color = Palette.Text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    deck.track?.artist?.takeIf { it.isNotBlank() } ?: "load a track",
                    color = Palette.TextDim,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Pill("DOUBLE", false, accent, enabled = canDouble) { onDouble() }
            Spacer(Modifier.width(6.dp))
            Pill("LOAD", false, accent) { onLoadRequested() }
        }

        Spacer(Modifier.height(8.dp))

        // ---- readouts + scope ----
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    formatTime(deck.position),
                    color = accent,
                    fontSize = 30.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "-${formatTime(remaining)}",
                    color = Palette.TextDim,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }

            Column(horizontalAlignment = Alignment.End, modifier = Modifier.weight(1f)) {
                val effBpm = if (deck.bpm > 0) deck.bpm * abs(deck.pitch) else 0.0
                Text(
                    if (effBpm > 0) "%.1f".format(effBpm) else "--.-",
                    color = Palette.Text,
                    fontSize = 22.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                )
                Text("BPM", color = Palette.TextDim, fontSize = 10.sp)
                Spacer(Modifier.height(2.dp))
                val pitchPct = (deck.pitch - 1.0) * 100.0
                Text(
                    if (deck.pitch != 0.0) "%+.1f%%".format(pitchPct) else "stopped",
                    color = if (abs(pitchPct) < 0.05) Palette.TextDim else Palette.Warn,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }

            Spacer(Modifier.width(8.dp))
            TimecodeScope(
                deck = deck,
                accent = accent,
                modifier = Modifier.size(76.dp).clip(RoundedCornerShape(6.dp)),
            )
        }

        Spacer(Modifier.height(6.dp))

        // ---- signal status ----
        val statusText: String
        val statusColor: Color
        when {
            deck.mode == NativeEngine.MODE_INTERNAL -> {
                statusText = "INTERNAL"; statusColor = Palette.TextDim
            }
            deck.locked -> {
                statusText = "TRACKING  %.0f dB".format(deck.signalDb); statusColor = Palette.Accent
            }
            deck.signalDb > -60 -> {
                statusText = "SIGNAL, NO LOCK  %.0f dB".format(deck.signalDb)
                statusColor = Palette.Warn
            }
            else -> {
                statusText = "NO SIGNAL"; statusColor = Palette.Danger
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(statusText, color = statusColor, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            if (deck.cueZones) {
                // T-067: needle drops into minutes 1-8 play hot cues 1-8.
                Spacer(Modifier.width(8.dp))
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

        if (deck.loading) {
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { deck.loadProgress },
                modifier = Modifier.fillMaxWidth().height(3.dp),
                color = accent,
                trackColor = Palette.PanelHigh,
            )
        }

        Spacer(Modifier.height(8.dp))

        // ---- vinyl mode ----
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill("ABS", deck.mode == NativeEngine.MODE_ABSOLUTE, accent, Modifier.weight(1f)) {
                onModeChange(NativeEngine.MODE_ABSOLUTE)
            }
            Pill("REL", deck.mode == NativeEngine.MODE_RELATIVE, accent, Modifier.weight(1f)) {
                onModeChange(NativeEngine.MODE_RELATIVE)
            }
            Pill("INT", deck.mode == NativeEngine.MODE_INTERNAL, accent, Modifier.weight(1f)) {
                onModeChange(NativeEngine.MODE_INTERNAL)
            }
            Pill("RECUE", false, accent, Modifier.weight(1f)) { onRecue() }
            // Regridding on the fly: drops the "1" on whatever is playing
            // right now, which is the only way to fix a grid by ear.
            Pill(
                "SET 1",
                false,
                accent,
                Modifier.weight(1f),
                enabled = deck.loaded && deck.bpm > 0,
            ) { onSetGridHere() }
            // Two-step grid: tap on a downbeat ("1.1"), then on a later bar
            // line ("2.1"); long-press the second step to pick a longer span.
            GridPill(gridLabel, gridLabel != "GRID", accent, Modifier.weight(1f),
                enabled = deck.loaded, onClick = onGridTap, onLongClick = onGridLong)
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
                Modifier.weight(1f),
                enabled = deck.loaded,
            ) { onTapTempo() }
        }

        Spacer(Modifier.height(8.dp))

        // ---- hot cues ----
        val vm: DjViewModel = viewModel()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("CUES", color = Palette.TextDim, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f))
            // T-073 slip, per deck. ABS takes its position from the record,
            // so slip has nothing to do there.
            val slipUsable = deck.mode != NativeEngine.MODE_ABSOLUTE
            Pill("SLIP", slipUsable && vm.slipDecks.getOrElse(deck.index) { false }, accent,
                enabled = slipUsable) { vm.toggleSlip(deck.index) }
            Spacer(Modifier.width(6.dp))
            // T-074 master tempo (key lock), per deck, in every mode; the
            // engine lets go while scratching or far off nominal speed.
            // Long press: MT quality for every deck, High (Signalsmith,
            // shown "MT") or Light (WSOLA, shown "MT·L").
            GridPill(
                if (vm.keyLockLight) "MT·L" else "MT",
                vm.keyLockDecks.getOrElse(deck.index) { false },
                accent,
                onClick = { vm.toggleKeyLock(deck.index) },
                onLongClick = { vm.toggleKeyLockQuality() },
            )
            Spacer(Modifier.width(6.dp))
            // T-072 quantize. One app-wide setting; every deck shows it.
            Pill("Q", vm.quantize, accent) { vm.enableQuantize(!vm.quantize) }
        }
        val onHold: (Int) -> Unit = { vm.holdCue(deck.index, it) }
        val onRelease: (Int) -> Unit = { vm.releaseCue(deck.index, it) }
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (i in 0 until 4) {
                CueButton(i, deck.cues.getOrElse(i) { -1.0 }, accent, Modifier.weight(1f),
                    onCueTap, onCueLongPress, deck.slip, onHold, onRelease)
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (i in 4 until 8) {
                CueButton(i, deck.cues.getOrElse(i) { -1.0 }, accent, Modifier.weight(1f),
                    onCueTap, onCueLongPress, deck.slip, onHold, onRelease)
            }
        }

        Spacer(Modifier.height(6.dp))

        // ---- internal transport ----
        // Only Internal has a transport of its own; in the vinyl modes the
        // record is the transport, so the row explains itself rather than
        // silently doing nothing.
        val internal = deck.mode == 2
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Pill(
                if (deck.playing && internal) "PAUSE" else "PLAY",
                deck.playing && internal,
                accent,
                Modifier.weight(1.6f),
                enabled = deck.loaded,
            ) { onTogglePlay() }
            listOf("-4" to -4.0, "-1" to -1.0, "-.1" to -0.1, "0" to 0.0, "+.1" to 0.1, "+1" to 1.0, "+4" to 4.0)
                .forEach { (label, pct) ->
                    // The 0.1% steps repeat while held; INT only (in ABS/REL the record sets speed).
                    RepeatPill(
                        if (pct == 0.0) "RESET" else label,
                        Modifier.weight(1f),
                        enabled = internal,
                        repeat = abs(pct) == 0.1,
                    ) { onPitch(pct) }
                }
            Text(
                if (internal) "%+.1f%%".format((deck.internalPitch - 1.0) * 100.0) else "vinyl",
                color = Palette.TextDim,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.width(52.dp),
            )
        }

        Spacer(Modifier.height(8.dp))

        // ---- auto loop ----
        Text("LOOP", color = Palette.TextDim, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(1.0, 2.0, 4.0, 8.0, 16.0).forEach { beats ->
                Pill(
                    if (beats < 1) "1/${(1 / beats).roundToInt()}" else beats.roundToInt().toString(),
                    deck.loopEnabled &&
                        deck.bpm > 0 &&
                        abs((deck.loopOut - deck.loopIn) - beats * 60.0 / deck.bpm) < 0.02,
                    accent,
                    Modifier.weight(1f),
                    enabled = deck.bpm > 0,
                ) { onAutoLoop(beats) }
            }
            Pill("OFF", !deck.loopEnabled, accent, Modifier.weight(1f)) { onClearLoop() }
            Pill("IN", loopInSet, accent, Modifier.weight(1f), enabled = deck.loaded) { onLoopIn() }
            Pill("OUT", false, accent, Modifier.weight(1f), enabled = deck.loaded) { onLoopOut() }
        }

        Spacer(Modifier.height(8.dp))

        // ---- beat jump ----
        // Absolute mode ties the track to the record, so there is nothing to
        // jump; the row greys out rather than disappearing so its absence is
        // explained rather than mysterious.
        val canJump = deck.bpm > 0 && deck.mode != 0
        Text(
            if (canJump) "JUMP" else "JUMP  (rel / int only)",
            color = Palette.TextDim,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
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
    }
}

@Composable
private fun CueButton(
    index: Int,
    position: Double,
    accent: Color,
    modifier: Modifier,
    onTap: (Int) -> Unit,
    onLongPress: (Int) -> Unit,
    slip: Boolean,
    onHold: (Int) -> Unit,
    onRelease: (Int) -> Unit,
) {
    val set = position >= 0
    // The gesture coroutine outlives recompositions; call through the latest
    // callbacks, not the ones captured when the button first appeared.
    val tap by rememberUpdatedState(onTap)
    val long by rememberUpdatedState(onLongPress)
    val hold by rememberUpdatedState(onHold)
    val release by rememberUpdatedState(onRelease)
    Box(
        modifier = modifier
            .height(42.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (set) accent.copy(alpha = 0.25f) else Palette.PanelHigh)
            .border(1.dp, if (set) accent else Palette.Border, RoundedCornerShape(6.dp))
            .pointerInputCue(index, { tap(it) }, { long(it) }, slip && set,
                { hold(it) }, { release(it) }),
        contentAlignment = Alignment.Center,
    ) {
        // Single lines only: on the tablet's narrow pads a wrapped line was
        // pushed out of the 42 dp box and the cue time went missing.
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "${index + 1}",
                color = if (set) accent else Palette.TextDim,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
            )
            if (set) {
                Text(
                    formatTime(position),
                    color = Palette.TextDim,
                    fontSize = 8.sp,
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
                    fontSize = 7.sp,
                    maxLines = 1,
                    softWrap = false,
                )
            }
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
