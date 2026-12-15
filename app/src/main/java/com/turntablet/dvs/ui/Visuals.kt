package com.turntablet.dvs.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import com.turntablet.dvs.DeckUi
import com.turntablet.dvs.data.Waveform
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Blends the three band energies into one colour, the way DJ software does. */
private fun bandColor(low: Int, mid: Int, high: Int): Color {
    val l = low / 255f
    val m = mid / 255f
    val h = high / 255f
    val sum = (l + m + h).coerceAtLeast(0.0001f)
    val r = (Palette.BandLow.red * l + Palette.BandMid.red * m + Palette.BandHigh.red * h) / sum
    val g = (Palette.BandLow.green * l + Palette.BandMid.green * m + Palette.BandHigh.green * h) / sum
    val b = (Palette.BandLow.blue * l + Palette.BandMid.blue * m + Palette.BandHigh.blue * h) / sum
    return Color(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f))
}

/**
 * The main scrolling waveform: playhead fixed in the centre, track moving
 * under it, exactly like a needle sitting still over a moving record.
 */
@Composable
fun ScrollingWaveform(
    deck: DeckUi,
    accent: Color,
    secondsVisible: Double = 8.0,
    modifier: Modifier = Modifier,
    onSeek: ((Double) -> Unit)? = null,
) {
    val seek by rememberUpdatedState(onSeek)
    val deckNow by rememberUpdatedState(deck)
    val visibleNow by rememberUpdatedState(secondsVisible)
    // The engine is polled every ~33 ms but the display runs at 60 Hz, so the
    // drawn position is extrapolated between polls from the observed velocity
    // and snaps back to the polled value on each new poll.
    val shownPos = remember { mutableDoubleStateOf(deck.position) }
    LaunchedEffect(Unit) {
        var lastPos = deckNow.position
        var lastNs = 0L
        var vel = 0.0
        while (true) {
            val ns = withFrameNanos { it }
            val p = deckNow.position
            if (lastNs == 0L) lastNs = ns
            if (p != lastPos) {
                val dt = (ns - lastNs) / 1e9
                val v = if (dt > 0.005) (p - lastPos) / dt else vel
                // A jump (seek, drag, track change) is not motion.
                vel = if (abs(v) > 6.0) 0.0 else vel * 0.5 + v * 0.5
                lastPos = p
                lastNs = ns
            }
            val since = (ns - lastNs) / 1e9
            if (since > 0.1) vel = 0.0
            val dur = deckNow.duration
            val ext = p + vel * since.coerceIn(0.0, 0.08)
            shownPos.doubleValue = if (dur > 0) ext.coerceIn(0.0, dur) else ext
        }
    }
    Canvas(
        modifier = modifier
            .background(Palette.Panel)
            .pointerInput(onSeek != null) {
                if (onSeek != null) {
                    var startPos = 0.0
                    var total = 0f
                    var lastNs = 0L
                    var pending = false
                    // Waveform follows the finger: drag right = earlier in the track.
                    fun target(): Double {
                        val d = deckNow
                        val dt = total.toDouble() * visibleNow / size.width.coerceAtLeast(1)
                        return (startPos - dt).coerceIn(0.0, d.duration)
                    }
                    detectDragGestures(
                        onDragStart = {
                            startPos = deckNow.position
                            total = 0f
                            lastNs = 0L
                            pending = false
                        },
                        onDragEnd = { if (pending) seek?.invoke(target()) },
                        onDragCancel = { if (pending) seek?.invoke(target()) },
                    ) { change, drag ->
                        change.consume()
                        if (deckNow.duration <= 0) return@detectDragGestures
                        total += drag.x
                        val now = System.nanoTime()
                        if (now - lastNs >= 16_000_000L) {
                            lastNs = now
                            pending = false
                            seek?.invoke(target())
                        } else {
                            pending = true
                        }
                    }
                }
            },
    ) {
        val w = size.width
        val h = size.height
        val mid = h / 2f
        val wf = deck.waveform
        val pos = shownPos.doubleValue

        // Loop region behind everything else.
        if (deck.loopEnabled && deck.loopOut > deck.loopIn) {
            val x0 = timeToX(deck.loopIn, pos, secondsVisible, w)
            val x1 = timeToX(deck.loopOut, pos, secondsVisible, w)
            if (x1 > 0 && x0 < w) {
                drawRect(
                    color = Palette.Warn.copy(alpha = 0.15f),
                    topLeft = Offset(max(0f, x0), 0f),
                    size = androidx.compose.ui.geometry.Size(
                        (min(w, x1) - max(0f, x0)).coerceAtLeast(0f), h,
                    ),
                )
            }
        }

        // Beat grid.
        if (deck.bpm > 0) {
            val beat = 60.0 / deck.bpm
            val firstBeat = deck.track?.firstBeat ?: 0.0
            val startT = pos - secondsVisible / 2
            val endT = pos + secondsVisible / 2
            var n = floor((startT - firstBeat) / beat).toLong()
            while (true) {
                val t = firstBeat + n * beat
                if (t > endT) break
                if (t >= startT) {
                    val x = timeToX(t, pos, secondsVisible, w)
                    val downbeat = (n % 4L == 0L)
                    drawLine(
                        color = if (downbeat) Palette.TextDim.copy(alpha = 0.55f)
                        else Palette.TextDim.copy(alpha = 0.22f),
                        start = Offset(x, 0f),
                        end = Offset(x, h),
                        strokeWidth = if (downbeat) 2f else 1f,
                    )
                }
                n++
            }
        }

        // Waveform body. Step a couple of pixels to keep the draw list small.
        if (wf != null && wf.bucketCount > 0) {
            val spb = wf.secondsPerBucket
            val step = 2f
            // Columns sit on a fixed grid of absolute track time, so a column
            // always covers the same buckets and only its x shifts smoothly.
            // Each column takes the max over every bucket it covers.
            val colDur = step.toDouble() / w * secondsVisible
            val t0 = floor(pos / colDur) * colDur
            val half0 = ceil(w / step / 2.0).toInt() + 1
            for (k in -half0..half0) {
                val t = t0 + k * colDur
                if (t + colDur < 0) continue
                // Snap to whole pixels: a 2 px AA line at a fractional x leaks
                // into its neighbours and the overlap dims/brightens the body
                // as the phase moves (the "pulsing"). Whole pixels tile exactly.
                val x = Math.round(((t - pos) / secondsVisible + 0.5) * w).toFloat()
                if (x < -step || x > w + step) continue
                val b0 = floor(t / spb).toInt().coerceAtLeast(0)
                val b1 = floor((t + colDur) / spb).toInt().coerceAtLeast(b0)
                if (b0 >= wf.bucketCount) continue
                val bEnd = min(wf.bucketCount - 1, b1)
                var pk = 0; var lo = 0; var md = 0; var hi = 0
                for (i in b0..bEnd) {
                    pk = max(pk, wf.peak(i))
                    lo = max(lo, wf.low(i)); md = max(md, wf.mid(i)); hi = max(hi, wf.high(i))
                }
                val half = (pk / 255f * (h / 2f - 2f)).coerceAtLeast(0.5f)
                drawLine(
                    color = bandColor(lo, md, hi),
                    start = Offset(x, mid - half),
                    end = Offset(x, mid + half),
                    strokeWidth = step,
                )
            }
        }

        // T-082 memory points: saved loops as a shaded band, every point as a
        // thin line with a small tick at the bottom (hot cue flags are at the top).
        for (m in deck.memory) {
            val x = timeToX(m.time, pos, secondsVisible, w)
            val c = memoryColor(m.colour)
            if (m.isLoop) {
                val x1 = timeToX(m.loopEnd!!, pos, secondsVisible, w)
                if (x1 > 0 && x < w) {
                    drawRect(
                        color = c.copy(alpha = 0.12f),
                        topLeft = Offset(max(0f, x), 0f),
                        size = androidx.compose.ui.geometry.Size((min(w, x1) - max(0f, x)).coerceAtLeast(0f), h),
                    )
                    if (x1 <= w) drawLine(c.copy(alpha = 0.7f), Offset(x1, 0f), Offset(x1, h), strokeWidth = 1f)
                }
            }
            if (x >= -8 && x <= w + 8) {
                drawLine(c.copy(alpha = 0.85f), Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
                drawPath(
                    Path().apply { moveTo(x - 6f, h); lineTo(x + 6f, h); lineTo(x, h - 9f); close() },
                    color = c,
                )
            }
        }

        // Cue markers. The lambda parameter must not be called `pos`: that
        // shadowed the playhead and drew every cue at the centre (T-063).
        deck.cues.forEachIndexed { i, cueT ->
            if (cueT >= 0) {
                val x = timeToX(cueT, pos, secondsVisible, w)
                if (x >= -12 && x <= w + 12) {
                    val c = cueColor(i)
                    drawLine(
                        color = c,
                        start = Offset(x, 0f),
                        end = Offset(x, h),
                        strokeWidth = 2f,
                    )
                    drawRect(
                        color = c,
                        topLeft = Offset(x, 0f),
                        size = androidx.compose.ui.geometry.Size(18f, 16f),
                    )
                    drawIntoCanvas { canvas ->
                        cueLabelPaint.color = Palette.OnAccent.toArgb()
                        canvas.nativeCanvas.drawText((i + 1).toString(), x + 9f, 13f, cueLabelPaint)
                    }
                }
            }
        }

        // T-073 ghost playhead: where the track would be under a slip
        // event. Carried along by the same extrapolation as the waveform.
        if (deck.slipPosition >= 0) {
            val gx = timeToX(deck.slipPosition + (pos - deck.position), pos, secondsVisible, w)
            if (gx >= 0f && gx <= w) {
                drawLine(
                    color = accent.copy(alpha = 0.4f),
                    start = Offset(gx, 0f),
                    end = Offset(gx, h),
                    strokeWidth = 2f,
                )
            }
        }

        // Playhead.
        drawLine(
            color = accent,
            start = Offset(w / 2f, 0f),
            end = Offset(w / 2f, h),
            strokeWidth = 3f,
        )
    }
}

/** One colour per hot cue slot (1-8), Serato-like, shared by the waveforms; themed (T-076). */
fun cueColor(index: Int): Color = Palette.CueColors.let { it[index.mod(it.size)] }

/** A memory point's colour (T-082): its rekordbox colour id 1-8, else the plain text colour (white on dark). */
fun memoryColor(colourId: Int): Color = Palette.CrateColors.getOrNull(colourId - 1) ?: Palette.Text

/** Allocated once: the waveform draws cue numbers every frame. Colour set per draw (OnAccent). */
private val cueLabelPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.BLACK
    textSize = 13f
    textAlign = android.graphics.Paint.Align.CENTER
    isFakeBoldText = true
}

private fun timeToX(t: Double, center: Double, secondsVisible: Double, width: Float): Float =
    (((t - center) / secondsVisible + 0.5) * width).toFloat()

/** Whole-track overview. Tapping it needle-drops in relative/internal mode. */
@Composable
fun OverviewWaveform(
    deck: DeckUi,
    accent: Color,
    modifier: Modifier = Modifier,
    onSeek: ((Double) -> Unit)? = null,
) {
    // onSeek is a fresh lambda on every poll; key the detector on whether it
    // exists, not on its identity, and call through the latest one.
    val seek by rememberUpdatedState(onSeek)
    val waveformState = rememberUpdatedState(deck.waveform)
    val deckState = rememberUpdatedState(deck)
    val cacheBlock = remember { overviewCache(waveformState, deckState) }
    Box(
        modifier = modifier
            .background(Palette.PanelHigh)
            .pointerInput(deck.duration, onSeek != null) {
                if (onSeek != null) {
                    detectTapGestures { offset ->
                        if (deck.duration > 0) {
                            seek?.invoke(deck.duration * (offset.x / size.width).toDouble())
                        }
                    }
                }
            }
            .pointerInput(deck.duration, onSeek != null) {
                if (onSeek != null) {
                    var lastNs = 0L
                    fun seekTo(x: Float) {
                        if (deck.duration > 0) {
                            val f = (x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            seek?.invoke(deck.duration * f.toDouble())
                        }
                    }
                    detectDragGestures(
                        onDragStart = { offset -> lastNs = System.nanoTime(); seekTo(offset.x) },
                    ) { change, _ ->
                        change.consume()
                        val now = System.nanoTime()
                        if (now - lastNs >= 16_000_000L) {
                            lastNs = now
                            seekTo(change.position.x)
                        }
                    }
                }
            },
    ) {
        Spacer(modifier = Modifier.fillMaxSize().drawWithCache(cacheBlock))
    }
}

/**
 * Draws the static overview into an ImageBitmap once per waveform/size (the
 * cache block only reads the waveform state, never the playhead), then each
 * frame draws that bitmap plus the shade, playhead, halo and wedges.
 */
private fun overviewCache(
    waveform: State<Waveform?>,
    deckState: State<DeckUi>,
): CacheDrawScope.() -> DrawResult = {
    val w = size.width
    val h = size.height
    val mid = h / 2f
    val wf = waveform.value
    // Read in the cache scope (not just inside bandColor) so a theme change
    // always invalidates and re-renders the bitmap in the new band colours.
    val theme = Palette.theme
    var bitmap: ImageBitmap? = null
    if (wf != null && wf.bucketCount > 0 && w >= 1f && h >= 1f) {
        val bmp = ImageBitmap(w.toInt(), h.toInt())
        CanvasDrawScope().draw(this, layoutDirection, ComposeCanvas(bmp), size) {
            val step = 2f
            var x = 0f
            while (x < w) {
                val frac = x / w
                val b = (frac * wf.bucketCount).toInt()
                if (b in 0 until wf.bucketCount) {
                    // Take the loudest bucket in this column so short
                    // transients do not disappear when zoomed right out.
                    val bEnd = min(wf.bucketCount, ((x + step) / w * wf.bucketCount).toInt() + 1)
                    var peak = 0
                    var lo = 0; var md = 0; var hi = 0
                    for (i in b until bEnd) {
                        if (wf.peak(i) > peak) {
                            peak = wf.peak(i); lo = wf.low(i); md = wf.mid(i); hi = wf.high(i)
                        }
                    }
                    val half = (peak / 255f * (h / 2f - 1f)).coerceAtLeast(0.5f)
                    drawLine(
                        color = bandColor(lo, md, hi).copy(alpha = 0.85f),
                        start = Offset(x, mid - half),
                        end = Offset(x, mid + half),
                        strokeWidth = step,
                    )
                }
                x += step
            }
        }
        bitmap = bmp
    }
    onDrawBehind {
        val bmp = bitmap ?: return@onDrawBehind
        drawImage(bmp)
        run {
            val deck = deckState.value
            if (deck.duration > 0) {
                val px = (deck.position / deck.duration).coerceIn(0.0, 1.0).toFloat() * w

                // T-082 memory points: loops shaded, each point a thin line
                // with a tick at the bottom (hot cue ticks are at the top).
                for (m in deck.memory) {
                    val mc = memoryColor(m.colour)
                    val mx = (m.time / deck.duration).coerceIn(0.0, 1.0).toFloat() * w
                    if (m.isLoop) {
                        val mx1 = (m.loopEnd!! / deck.duration).coerceIn(0.0, 1.0).toFloat() * w
                        drawRect(mc.copy(alpha = 0.2f), topLeft = Offset(mx, 0f), size = Size((mx1 - mx).coerceAtLeast(1f), h))
                    }
                    drawLine(mc.copy(alpha = 0.85f), Offset(mx, 0f), Offset(mx, h), strokeWidth = 1f)
                    drawRect(mc, topLeft = Offset(mx - 3f, h - 5f), size = Size(6f, 5f))
                }

                // Hot cue ticks over the whole track, in each cue's colour.
                deck.cues.forEachIndexed { i, cueT ->
                    if (cueT >= 0) {
                        val cx = (cueT / deck.duration).coerceIn(0.0, 1.0).toFloat() * w
                        drawLine(cueColor(i), Offset(cx, 0f), Offset(cx, h), strokeWidth = 2f)
                        drawRect(cueColor(i), topLeft = Offset(cx - 4f, 0f), size = Size(8f, 7f))
                    }
                }

                // Shade what has already played. The boundary between shaded
                // and unshaded is far easier to find at a glance than a thin
                // line drawn over a busy waveform.
                drawRect(
                    color = theme.played,
                    topLeft = Offset(0f, 0f),
                    size = Size(px, h),
                )

                // A contrasting halo either side keeps the line readable wherever
                // it happens to sit, including over a bright transient.
                drawLine(
                    theme.playheadHalo,
                    Offset(px, 0f),
                    Offset(px, h),
                    strokeWidth = 6f,
                )
                drawLine(theme.playhead, Offset(px, 0f), Offset(px, h), strokeWidth = 2.5f)

                // Wedges top and bottom, so the position is findable even
                // where the waveform is loud right at the playhead.
                val wedge = 5f
                for (topEdge in listOf(true, false)) {
                    val yBase = if (topEdge) 0f else h
                    val yTip = if (topEdge) wedge * 1.6f else h - wedge * 1.6f
                    drawPath(
                        path = Path().apply {
                            moveTo(px - wedge, yBase)
                            lineTo(px + wedge, yBase)
                            lineTo(px, yTip)
                            close()
                        },
                        color = theme.playhead,
                    )
                }
            }
        }
    }
}

/**
 * Waveform with the beat grid drawn over it, for checking tempo and grid in
 * the library without loading the track onto a deck to look at it.
 *
 * Two strips: the whole track on top, to pick where to look, and a few
 * seconds of detail below with a line on every beat and a brighter one on
 * each downbeat. A grid that is out shows up immediately as beat lines
 * sitting beside the transients rather than on them.
 */
@Composable
fun GridPreview(
    waveform: Waveform?,
    bpm: Double,
    firstBeat: Double,
    duration: Double,
    anchor: Double,
    accent: Color,
    modifier: Modifier = Modifier,
    secondsVisible: Double = 4.0,
    onAnchor: (Double) -> Unit = {},
) {
    Column(modifier) {
        // ---- whole track, for choosing where to look ----
        Box(
            Modifier
                .fillMaxWidth()
                .height(16.dp)
                .background(Palette.Background)
                .pointerInput(duration) {
                    detectTapGestures { o ->
                        if (duration > 0) onAnchor(duration * (o.x / size.width).toDouble())
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val wf = waveform ?: return@Canvas
                if (wf.bucketCount <= 0) return@Canvas
                var x = 0f
                while (x < w) {
                    val b = (x / w * wf.bucketCount).toInt()
                    if (b in 0 until wf.bucketCount) {
                        val half = (wf.peak(b) / 255f * (h / 2f)).coerceAtLeast(0.5f)
                        drawLine(
                            Palette.TextDim.copy(alpha = 0.7f),
                            Offset(x, h / 2f - half),
                            Offset(x, h / 2f + half),
                            strokeWidth = 2f,
                        )
                    }
                    x += 2f
                }
                if (duration > 0) {
                    val px = (anchor / duration).coerceIn(0.0, 1.0).toFloat() * w
                    val ww = (secondsVisible / duration).coerceIn(0.005, 1.0).toFloat() * w
                    drawRect(
                        color = accent.copy(alpha = 0.30f),
                        topLeft = Offset(px, 0f),
                        size = Size(ww, h),
                    )
                }
            }
        }

        Spacer(Modifier.height(2.dp))

        // ---- detail, with the grid over it ----
        Box(
            Modifier
                .fillMaxWidth()
                .height(56.dp)
                .background(Palette.Background),
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val mid = h / 2f
                val wf = waveform
                if (wf != null && wf.bucketCount > 0) {
                    var x = 0f
                    while (x < w) {
                        val t = anchor + (x / w) * secondsVisible
                        val b = wf.bucketAt(t)
                        if (b in 0 until wf.bucketCount) {
                            val half = (wf.peak(b) / 255f * (mid - 2f)).coerceAtLeast(0.5f)
                            drawLine(
                                bandColor(wf.low(b), wf.mid(b), wf.high(b)).copy(alpha = 0.9f),
                                Offset(x, mid - half),
                                Offset(x, mid + half),
                                strokeWidth = 2f,
                            )
                        }
                        x += 2f
                    }
                }

                if (bpm > 0) {
                    val beat = 60.0 / bpm
                    // Start from the first grid line at or before the window.
                    var n = kotlin.math.floor((anchor - firstBeat) / beat).toInt()
                    while (true) {
                        val t = firstBeat + n * beat
                        if (t > anchor + secondsVisible) break
                        if (t >= anchor) {
                            val x = ((t - anchor) / secondsVisible).toFloat() * w
                            // Every fourth beat is a downbeat; drawing it
                            // brighter is what makes a half-beat error obvious.
                            val down = ((n % 4) + 4) % 4 == 0
                            drawLine(
                                if (down) accent else accent.copy(alpha = 0.45f),
                                Offset(x, 0f),
                                Offset(x, h),
                                strokeWidth = if (down) 2.5f else 1f,
                            )
                        }
                        n++
                    }
                }
            }
        }
    }
}

/**
 * Lissajous display of the raw timecode signal.
 *
 * A healthy control signal traces a clean circle. A flat line means one
 * channel is dead, a small blob means the level is too low, and a fuzzy
 * ring means a dirty stylus or a worn record. It is the fastest way to
 * tell whether the problem is the software or the needle.
 */
@Composable
fun TimecodeScope(
    deck: DeckUi,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.background(Palette.Background)) {
        val w = size.width
        val h = size.height
        val r = min(w, h) / 2f - 2f
        val cx = w / 2f
        val cy = h / 2f

        // Reference ring at the nominal signal level.
        drawCircle(
            color = Palette.Border,
            radius = r * 0.6f,
            center = Offset(cx, cy),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1f),
        )
        drawLine(Palette.Border, Offset(cx - r, cy), Offset(cx + r, cy), strokeWidth = 1f)
        drawLine(Palette.Border, Offset(cx, cy - r), Offset(cx, cy + r), strokeWidth = 1f)

        val pts = deck.scope
        val n = deck.scopeCount
        // Scale so a full-level signal fills the reference ring.
        val gain = r * 0.6f / 0.5f
        for (i in 0 until n) {
            val x = cx + pts[i * 2] * gain
            val y = cy - pts[i * 2 + 1] * gain
            if (x.isFinite() && y.isFinite()) {
                // Fade older points so direction of travel is visible.
                val age = i.toFloat() / n.coerceAtLeast(1)
                drawCircle(
                    color = (if (deck.locked) accent else Palette.Danger)
                        .copy(alpha = 0.15f + 0.85f * age),
                    radius = 1.6f,
                    center = Offset(x, y),
                )
            }
        }
    }
}
