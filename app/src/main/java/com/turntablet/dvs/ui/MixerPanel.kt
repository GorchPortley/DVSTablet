package com.turntablet.dvs.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.turntablet.dvs.DjViewModel
import com.turntablet.dvs.NativeEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * The internal mixer (T-041), shown in the MIX view only in the "Internal
 * mixer" output mode: per channel trim, 3-band EQ (bottom of travel kills),
 * fader, cue and crossfader assign; crossfader with curve; master and cue
 * mix; peak meters. Knobs and faders drag relatively, so touching one never
 * makes it jump; double-tap a knob or the crossfader to centre it.
 */
@Composable
fun MixerPanel(vm: DjViewModel, modifier: Modifier = Modifier) {
    val raw = remember { FloatArray(NativeEngine.MIX_PEAKS) }
    var meters by remember { mutableStateOf(List(NativeEngine.MIX_PEAKS) { 0f }) }
    LaunchedEffect(Unit) {
        while (isActive) {
            vm.mixerTakePeaks(raw)
            // Instant attack, ~0.3 s fall.
            // T-080: no state writes while stopped (they pile up unrecomposed).
            if (vm.uiStarted) meters = meters.mapIndexed { i, old -> maxOf(raw[i], old * 0.8f) }
            delay(50)
        }
    }

    Column(
        modifier = modifier
            .width(340.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Palette.Panel)
            .border(1.dp, Palette.Border, RoundedCornerShape(8.dp))
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.Top) {
            ChannelStrip(vm, 0, meters[0])
            Spacer(Modifier.width(8.dp))
            MasterSection(vm, meters[NativeEngine.MIX_PEAK_MASTER], meters[NativeEngine.MIX_PEAK_CUE])
            Spacer(Modifier.width(8.dp))
            ChannelStrip(vm, 1, meters[1])
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            MixChip("SMOOTH", vm.mixCrossfaderCurve < 0.5f) { vm.mixerCrossfaderCurve(0f) }
            Spacer(Modifier.width(4.dp))
            HFader(
                value = vm.mixCrossfader,
                onChange = vm::mixerCrossfader,
                modifier = Modifier.weight(1f).height(44.dp),
            )
            Spacer(Modifier.width(4.dp))
            MixChip("CUT", vm.mixCrossfaderCurve >= 0.5f) { vm.mixerCrossfaderCurve(1f) }
        }
    }
}

@Composable
private fun ChannelStrip(vm: DjViewModel, ch: Int, peak: Float) {
    val color = Palette.DeckColors[ch % Palette.DeckColors.size]
    Row(verticalAlignment = Alignment.Top) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Knob("TRIM", (vm.mixTrimDb[ch] + 12f) / 24f, Palette.TextDim) {
                vm.mixerTrimDb(ch, it * 24f - 12f)
            }
            Knob("HI", vm.mixEq[ch * 3 + 2], Palette.BandHigh, killable = true) { vm.mixerEq(ch, 2, it) }
            Knob("MID", vm.mixEq[ch * 3 + 1], Palette.BandMid, killable = true) { vm.mixerEq(ch, 1, it) }
            Knob("LOW", vm.mixEq[ch * 3 + 0], Palette.BandLow, killable = true) { vm.mixerEq(ch, 0, it) }
        }
        Spacer(Modifier.width(4.dp))
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${ch + 1}", color = color, fontSize = 12.sp, fontWeight = FontWeight.Black)
            Spacer(Modifier.height(2.dp))
            Row {
                PeakMeter(peak, Modifier.width(6.dp).height(150.dp))
                Spacer(Modifier.width(3.dp))
                VFader(vm.mixFader[ch], color, { vm.mixerFader(ch, it) }, Modifier.width(36.dp).height(150.dp))
            }
            Spacer(Modifier.height(4.dp))
            MixChip("CUE", vm.mixCue[ch], wide = true) { vm.mixerToggleCue(ch) }
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                listOf(
                    NativeEngine.MIX_ASSIGN_A to "A",
                    NativeEngine.MIX_ASSIGN_THRU to "T",
                    NativeEngine.MIX_ASSIGN_B to "B",
                ).forEach { (a, label) ->
                    MixChip(label, vm.mixAssign[ch] == a) { vm.mixerAssign(ch, a) }
                }
            }
        }
    }
}

@Composable
private fun MasterSection(vm: DjViewModel, master: Float, cue: Float) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(64.dp)) {
        Knob("MASTER", (vm.mixMasterDb + 24f) / 30f, Palette.Accent, center = 24f / 30f) {
            vm.mixerMasterDb(it * 30f - 24f)
        }
        Knob("CUE/MST", vm.mixCueMix, Palette.Warn, center = 0f) { vm.mixerCueMix(it) }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                PeakMeter(master, Modifier.width(8.dp).height(110.dp))
                Text("M", color = Palette.TextDim, fontSize = 9.sp)
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                PeakMeter(cue, Modifier.width(8.dp).height(110.dp))
                Text("C", color = Palette.TextDim, fontSize = 9.sp)
            }
        }
    }
}

/** A rotary knob, 0..1. Drag up/down to turn, double-tap to reset to [center]. */
@Composable
private fun Knob(
    label: String,
    value: Float,
    color: Color,
    center: Float = 0.5f,
    killable: Boolean = false,
    size: Dp = 36.dp,
    onChange: (Float) -> Unit,
) {
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    val killed = killable && value <= 0.05f
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(
            modifier = Modifier
                .size(size)
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = { change(center) })
                }
                .pointerInput(Unit) {
                    var acc = 0f
                    val travel = 160.dp.toPx()
                    detectVerticalDragGestures(
                        onDragStart = { acc = current },
                        onVerticalDrag = { c, dy ->
                            c.consume()
                            acc = (acc - dy / travel).coerceIn(0f, 1f)
                            change(acc)
                        },
                    )
                },
        ) {
            val r = min(this.size.width, this.size.height) / 2f
            val stroke = 3.dp.toPx()
            drawCircle(Palette.PanelHigh, radius = r - stroke)
            val arcSize = Size(2 * (r - stroke / 2), 2 * (r - stroke / 2))
            val topLeft = Offset(stroke / 2, stroke / 2)
            drawArc(Palette.Border, 135f, 270f, false, topLeft, arcSize, style = Stroke(stroke))
            val c0 = 135f + 270f * center
            val c1 = 135f + 270f * value
            drawArc(
                if (killed) Palette.Danger else color,
                min(c0, c1),
                kotlin.math.abs(c1 - c0),
                false,
                topLeft,
                arcSize,
                style = Stroke(stroke),
            )
            val a = Math.toRadians(c1.toDouble())
            val inner = r * 0.25f
            val outer = r - stroke * 1.5f
            val mid = Offset(this.size.width / 2f, this.size.height / 2f)
            drawLine(
                Palette.Text,
                Offset(mid.x + inner * cos(a).toFloat(), mid.y + inner * sin(a).toFloat()),
                Offset(mid.x + outer * cos(a).toFloat(), mid.y + outer * sin(a).toFloat()),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
        Text(
            if (killed) "KILL" else label,
            color = if (killed) Palette.Danger else Palette.TextDim,
            fontSize = 8.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

/** Vertical channel fader, 0 (bottom) .. 1 (top). Relative drag. */
@Composable
private fun VFader(value: Float, color: Color, onChange: (Float) -> Unit, modifier: Modifier) {
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    Canvas(
        modifier = modifier.pointerInput(Unit) {
            var acc = 0f
            detectVerticalDragGestures(
                onDragStart = { acc = current },
                onVerticalDrag = { c, dy ->
                    c.consume()
                    acc = (acc - dy / size.height).coerceIn(0f, 1f)
                    change(acc)
                },
            )
        },
    ) {
        val capH = 18.dp.toPx()
        val trackW = 4.dp.toPx()
        val usable = size.height - capH
        drawRoundRect(
            Palette.Border,
            topLeft = Offset((size.width - trackW) / 2f, capH / 2f),
            size = Size(trackW, usable),
            cornerRadius = CornerRadius(trackW / 2f),
        )
        val y = (1f - value) * usable
        drawRoundRect(
            Palette.PanelHigh,
            topLeft = Offset(0f, y),
            size = Size(size.width, capH),
            cornerRadius = CornerRadius(3.dp.toPx()),
        )
        drawLine(color, Offset(2.dp.toPx(), y + capH / 2f), Offset(size.width - 2.dp.toPx(), y + capH / 2f), 2.dp.toPx())
    }
}

/** Horizontal crossfader, 0 (A) .. 1 (B). Relative drag, double-tap centres. */
@Composable
private fun HFader(value: Float, onChange: (Float) -> Unit, modifier: Modifier) {
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    Canvas(
        modifier = modifier
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { change(0.5f) }) }
            .pointerInput(Unit) {
                var acc = 0f
                detectHorizontalDragGestures(
                    onDragStart = { acc = current },
                    onHorizontalDrag = { c, dx ->
                        c.consume()
                        acc = (acc + dx / size.width).coerceIn(0f, 1f)
                        change(acc)
                    },
                )
            },
    ) {
        val capW = 22.dp.toPx()
        val trackH = 4.dp.toPx()
        val usable = size.width - capW
        drawRoundRect(
            Palette.Border,
            topLeft = Offset(capW / 2f, (size.height - trackH) / 2f),
            size = Size(usable, trackH),
            cornerRadius = CornerRadius(trackH / 2f),
        )
        drawLine(Palette.TextDim, Offset(size.width / 2f, 2.dp.toPx()), Offset(size.width / 2f, size.height - 2.dp.toPx()), 1.dp.toPx())
        val x = value * usable
        drawRoundRect(
            Palette.PanelHigh,
            topLeft = Offset(x, 2.dp.toPx()),
            size = Size(capW, size.height - 4.dp.toPx()),
            cornerRadius = CornerRadius(3.dp.toPx()),
        )
        drawLine(Palette.Accent, Offset(x + capW / 2f, 4.dp.toPx()), Offset(x + capW / 2f, size.height - 4.dp.toPx()), 2.dp.toPx())
    }
}

/** Linear peak shown on a dB scale (-48..0 dBFS); red near full scale. */
@Composable
private fun PeakMeter(peak: Float, modifier: Modifier) {
    Canvas(modifier = modifier.clip(RoundedCornerShape(2.dp)).background(Palette.PanelHigh)) {
        val db = if (peak <= 1e-5f) -96f else 20f * kotlin.math.log10(peak)
        val frac = ((db + 48f) / 48f).coerceIn(0f, 1f)
        val h = size.height * frac
        val c = when {
            peak >= 0.9f -> Palette.MeterClip
            peak >= 0.5f -> Palette.MeterHot
            else -> Palette.MeterOk
        }
        drawRect(c, topLeft = Offset(0f, size.height - h), size = Size(size.width, h))
    }
}

@Composable
private fun MixChip(label: String, selected: Boolean, wide: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) Palette.Accent.copy(alpha = 0.25f) else Palette.PanelHigh)
            .border(1.dp, if (selected) Palette.Accent else Palette.Border, RoundedCornerShape(6.dp))
            .clickable { onClick() }
            .heightIn(min = 44.dp)
            .padding(horizontal = if (wide) 12.dp else 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) Palette.Accent else Palette.TextDim,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}
