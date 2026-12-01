package com.turntablet.dvs.control

import android.os.Handler
import android.os.Looper
import com.turntablet.dvs.DjViewModel
import com.turntablet.dvs.NativeEngine

/** What a controller can ask the app to do. Always called on the main thread. */
interface DeckControls {
    fun play(deck: Int)
    fun cue(deck: Int)
    fun hotCue(deck: Int, pad: Int)
    fun clearHotCue(deck: Int, pad: Int)
    fun loop(deck: Int, beats: Double)
    fun loopExit(deck: Int)
    fun beatJump(deck: Int, beats: Double)
    fun loadSelected(deck: Int)
    fun browse(delta: Int)
    fun browsePress()
    fun mode(deck: Int, mode: Int)

    /** [fraction] 0..1 along the fader, [rangePercent] as in [Act.PITCH]. */
    fun pitch(deck: Int, fraction: Double, rangePercent: Double)
    fun jog(deck: Int, delta: Int)
    fun jogTouch(deck: Int, down: Boolean)

    /** [action] is one of [Act.MIXER]; [fraction] 0..1. */
    fun mixer(action: String, deck: Int, fraction: Double)
}

/** Turns a matched message into a [DeckControls] call. */
object Dispatch {
    fun fraction(e: MidiEvent): Double = when (e.type) {
        MidiType.NOTE, MidiType.CC -> e.value / 127.0
        MidiType.CC14, MidiType.PITCH_BEND -> e.value / 16383.0
    }

    fun run(b: Binding, e: MidiEvent, c: DeckControls) {
        val pressed = e.value > 0
        when (b.action) {
            Act.PLAY -> if (pressed) c.play(b.deck)
            Act.CUE -> if (pressed) c.cue(b.deck)
            Act.HOTCUE -> if (pressed) c.hotCue(b.deck, b.arg.toInt())
            Act.HOTCUE_CLEAR -> if (pressed) c.clearHotCue(b.deck, b.arg.toInt())
            Act.LOOP -> if (pressed) c.loop(b.deck, b.arg)
            Act.LOOP_EXIT -> if (pressed) c.loopExit(b.deck)
            Act.BEATJUMP -> if (pressed) c.beatJump(b.deck, b.arg)
            Act.LOAD -> if (pressed) c.loadSelected(b.deck)
            Act.BROWSE -> c.browse(decodeDelta(b.enc, e.value))
            Act.BROWSE_PRESS -> if (pressed) c.browsePress()
            Act.MODE -> if (pressed) c.mode(b.deck, b.arg.toInt())
            Act.PITCH -> c.pitch(b.deck, fraction(e), b.arg)
            Act.JOG -> c.jog(b.deck, decodeDelta(b.enc, e.value))
            Act.JOG_TOUCH -> c.jogTouch(b.deck, pressed)
            in Act.MIXER -> c.mixer(b.action, b.deck, fraction(e))
        }
    }

    /** The pitch a fader position and range give; negative range flips the direction. */
    fun pitchFor(fraction: Double, rangePercent: Double): Double =
        1.0 + (2.0 * fraction - 1.0) * rangePercent / 100.0
}

/** [DeckControls] backed by the ViewModel's existing deck functions. */
class ViewModelControls(private val vm: DjViewModel) : DeckControls {
    private val main = Handler(Looper.getMainLooper())

    private val touched = BooleanArray(DjViewModel.NUM_DECKS)
    private val scrubTo = DoubleArray(DjViewModel.NUM_DECKS) { Double.NaN }
    private val bendBase = DoubleArray(DjViewModel.NUM_DECKS) { Double.NaN }
    private val unbend = Array(DjViewModel.NUM_DECKS) { deck ->
        Runnable {
            val base = bendBase[deck]
            if (!base.isNaN()) NativeEngine.nativeSetInternalPitch(deck, base)
            bendBase[deck] = Double.NaN
        }
    }

    private fun ok(deck: Int) = deck in 0 until DjViewModel.NUM_DECKS

    override fun play(deck: Int) {
        if (vm.sortMode && deck == 0) { vm.togglePreview(); return }
        if (ok(deck)) vm.togglePlay(deck)
    }
    override fun cue(deck: Int) {
        if (vm.sortMode && deck == 0) { vm.sortUndo(); return }
        if (ok(deck)) vm.recue(deck)
    }

    override fun hotCue(deck: Int, pad: Int) {
        if (vm.sortMode && deck in 0..1 && pad in 0..7) { vm.sortPadCrate(deck * 8 + pad); return }
        if (!ok(deck) || pad !in 0..7 || vm.decks[deck].track == null) return
        if (vm.decks[deck].cues.getOrElse(pad) { -1.0 } >= 0) vm.jumpToCue(deck, pad)
        else vm.setCue(deck, pad)
    }

    override fun clearHotCue(deck: Int, pad: Int) {
        if (vm.sortMode && deck == 0 && pad in 0..4) { vm.sortEnergy(pad + 1); return }
        if (!ok(deck) || pad !in 0..7) return
        if (vm.decks[deck].cues.getOrElse(pad) { -1.0 } >= 0) vm.clearCue(deck, pad)
    }

    override fun loop(deck: Int, beats: Double) {
        if (!ok(deck) || beats <= 0.0) return
        if (vm.decks[deck].loopEnabled) vm.setLoopEnabled(deck, false) else vm.autoLoop(deck, beats)
    }

    override fun loopExit(deck: Int) {
        if (!ok(deck)) return
        val d = vm.decks[deck]
        if (d.loopEnabled) vm.setLoopEnabled(deck, false)
        else if (d.loopOut > d.loopIn) vm.setLoopEnabled(deck, true)
    }

    override fun beatJump(deck: Int, beats: Double) { if (ok(deck)) vm.beatJump(deck, beats) }

    override fun loadSelected(deck: Int) {
        if (vm.sortMode && deck in 0..1) { if (deck == 0) vm.sortBack() else vm.sortNext(); return }
        val t = vm.selectedTrack ?: return
        if (ok(deck)) vm.loadToDeck(deck, t)
    }

    override fun browse(delta: Int) {
        if (vm.sortMode) { vm.sortStep(delta); return }
        val list = vm.tracks
        if (list.isEmpty() || delta == 0) return
        val cur = vm.selectedTrack?.let { s -> list.indexOfFirst { it.id == s.id } } ?: -1
        val step = delta.coerceIn(-5, 5)
        val next = if (cur < 0) 0 else (cur + step).coerceIn(0, list.size - 1)
        if (next != cur) vm.selectTrack(list[next])
    }

    override fun browsePress() {
        if (vm.sortMode) { vm.sortNext(); return }
        val t = vm.selectedTrack ?: return
        if (vm.previewTrack?.id == t.id) vm.togglePreview() else vm.preview(t)
    }

    override fun mode(deck: Int, mode: Int) {
        if (ok(deck) && mode in 0..2) vm.setMode(deck, mode)
    }

    override fun pitch(deck: Int, fraction: Double, rangePercent: Double) {
        if (!ok(deck) || vm.decks[deck].mode != NativeEngine.MODE_INTERNAL) return
        val p = Dispatch.pitchFor(fraction, rangePercent).coerceIn(0.5, 1.5)
        // A jog bend in flight restores to the fader value, not the old one.
        if (!bendBase[deck].isNaN()) bendBase[deck] = p else vm.setInternalPitch(deck, p)
    }

    override fun jogTouch(deck: Int, down: Boolean) {
        if (!ok(deck)) return
        touched[deck] = down
        scrubTo[deck] = Double.NaN
    }

    override fun jog(deck: Int, delta: Int) {
        if (vm.sortMode && deck == 0) { vm.sortScrub(delta * SORT_SCRUB_FRACTION_PER_TICK); return }
        if (!ok(deck) || delta == 0) return
        val d = vm.decks[deck]
        if (d.track == null || d.mode != NativeEngine.MODE_INTERNAL) return
        if (d.playing) {
            // Nudge: bend the pitch while the wheel moves, then put it back.
            if (bendBase[deck].isNaN()) bendBase[deck] = d.internalPitch
            val bend = (delta * 0.004).coerceIn(-0.1, 0.1)
            NativeEngine.nativeSetInternalPitch(deck, (bendBase[deck] * (1.0 + bend)).coerceIn(0.5, 1.5))
            main.removeCallbacks(unbend[deck])
            main.postDelayed(unbend[deck], 120)
        } else if (touched[deck] && d.duration > 0) {
            if (scrubTo[deck].isNaN()) scrubTo[deck] = d.position
            scrubTo[deck] = (scrubTo[deck] + delta * SCRUB_SECONDS_PER_TICK).coerceIn(0.0, d.duration)
            NativeEngine.nativeCueTo(deck, scrubTo[deck])
        }
    }

    // T-041's internal mixer. Knobs arrive as 0..1 with the detent at 0.5,
    // so trim and master are mapped to put 0 dB in the middle.
    override fun mixer(action: String, deck: Int, fraction: Double) {
        val f = fraction.toFloat().coerceIn(0f, 1f)
        when (action) {
            Act.CROSSFADER -> vm.mixerCrossfader(f)
            Act.MASTER -> vm.mixerMasterDb(if (f < 0.5f) -24f + 48f * f else 12f * (f - 0.5f))
            else -> {
                if (!ok(deck)) return
                when (action) {
                    Act.VOLUME -> vm.mixerFader(deck, f)
                    Act.TRIM -> vm.mixerTrimDb(deck, -12f + 24f * f)
                    Act.EQ_LOW -> vm.mixerEq(deck, 0, f)
                    Act.EQ_MID -> vm.mixerEq(deck, 1, f)
                    Act.EQ_HI -> vm.mixerEq(deck, 2, f)
                    // Momentary button: toggle on press, ignore the release.
                    Act.CHANNEL_CUE -> if (f > 0.5f) vm.mixerToggleCue(deck)
                }
            }
        }
    }

    private companion object {
        const val SCRUB_SECONDS_PER_TICK = 0.01
        const val SORT_SCRUB_FRACTION_PER_TICK = 0.002
    }
}
