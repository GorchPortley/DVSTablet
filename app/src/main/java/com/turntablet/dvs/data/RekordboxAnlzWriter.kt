package com.turntablet.dvs.data

import java.io.ByteArrayOutputStream

/**
 * Writer for rekordbox analysis files (`ANLZ0000.DAT`), the counterpart of
 * [RekordboxAnlz]. Big-endian throughout, unlike `export.pdb`.
 *
 * Layout follows Deep Symmetry's `rekordbox_anlz.ksy` and the "anlz" page of
 * djl-analysis: a 28-byte PMAI header, then tagged sections that each start
 * with fourcc, header length and total length.
 */
object RekordboxAnlzWriter {

    private class Out {
        val bytes = ByteArrayOutputStream()
        fun u1(v: Int) = bytes.write(v and 0xff)
        fun u2(v: Int) { u1(v ushr 8); u1(v) }
        fun u4(v: Int) { u2(v ushr 16); u2(v) }
        fun tag(fourcc: String) = bytes.write(fourcc.toByteArray(Charsets.US_ASCII))
        fun raw(b: ByteArray) = bytes.write(b)
    }

    /** PPTH: the audio file's path on the stick, UTF-16BE with a NUL. */
    private fun ppth(path: String): ByteArray {
        val text = (path + "\u0000").toByteArray(Charsets.UTF_16BE)
        val o = Out()
        o.tag("PPTH"); o.u4(0x10); o.u4(0x10 + text.size)
        o.u4(text.size)
        o.raw(text)
        return o.bytes.toByteArray()
    }

    /**
     * The beat grid for a constant tempo: one beat every 60/[bpm] seconds,
     * with a downbeat (beat 1 of the bar) at [firstBeat], extended back to
     * the start of the track and on to [duration].
     */
    fun beatGrid(bpm: Double, firstBeat: Double, duration: Double): List<RekordboxAnlz.Beat> {
        if (bpm <= 0 || duration <= 0) return emptyList()
        val period = 60.0 / bpm
        val before = Math.floor(firstBeat / period).toInt()
        val out = ArrayList<RekordboxAnlz.Beat>()
        var k = -before
        while (true) {
            val t = firstBeat + k * period
            if (t > duration) break
            if (t >= 0) out.add(RekordboxAnlz.Beat(Math.floorMod(k, 4) + 1, bpm, t))
            k++
        }
        return out
    }

    /** PQTZ: the beat grid, eight bytes per beat. */
    private fun pqtz(beats: List<RekordboxAnlz.Beat>): ByteArray {
        val o = Out()
        o.tag("PQTZ"); o.u4(0x18); o.u4(0x18 + 8 * beats.size)
        o.u4(0)
        o.u4(0x00080000)                      // as rekordbox writes (was 0x00800000: grid ignored)
        o.u4(beats.size)
        for (b in beats) {
            o.u2(b.beatNumber)
            o.u2(Math.round(b.bpm * 100).toInt())
            o.u4(Math.round(b.time * 1000).toInt())
        }
        return o.bytes.toByteArray()
    }

    private fun file(sections: List<ByteArray>): ByteArray {
        val len = 0x1c + sections.sumOf { it.size }
        val o = Out()
        o.tag("PMAI"); o.u4(0x1c); o.u4(len)
        o.u4(1); o.u4(0x10000); o.u4(0x10000); o.u4(0)
        sections.forEach { o.raw(it) }
        return o.bytes.toByteArray()
    }

    // ---- cues -----------------------------------------------------------------

    /**
     * A hot cue ([hotCue] 1..8 for A..H) or, with [hotCue] 0, a memory cue
     * or saved loop (T-082). [time] and [loopEnd] in seconds; [colourId] is
     * the memory colour (0 none); [loopNum]/[loopDen] the loop's length in
     * beats as a fraction, 0/0 when it is not a whole beat count.
     */
    data class Cue(
        val hotCue: Int,
        val time: Double,
        val comment: String = "",
        val loopEnd: Double? = null,
        val colourId: Int = 0,
        val loopNum: Int = 0,
        val loopDen: Int = 0,
    )

    private fun ms(seconds: Double) = Math.round(seconds * 1000).toInt().coerceAtLeast(0)

    /**
     * A loop's length in beats as rekordbox's numerator/denominator: whole
     * beats as n/1, 1/2, 1/4 ... as 1/n; anything else 0/0.
     */
    fun loopBeats(seconds: Double, bpm: Double): Pair<Int, Int> {
        if (bpm <= 0 || seconds <= 0) return 0 to 0
        val beats = seconds * bpm / 60.0
        val whole = Math.round(beats)
        if (whole >= 1 && Math.abs(beats - whole) < 0.02) return whole.toInt() to 1
        for (den in listOf(2, 4, 8, 16, 32)) if (Math.abs(beats * den - 1.0) < 0.02) return 1 to den
        return 0 to 0
    }

    /**
     * PCOB, the original cue list: [hot] true for the hot cue list (type 1),
     * false for memory cues (type 0). Entries are PCPT, 0x38 bytes each.
     */
    private fun pcob(hot: Boolean, cues: List<Cue>): ByteArray {
        val o = Out()
        o.tag("PCOB"); o.u4(0x18); o.u4(0x18 + 0x38 * cues.size)
        o.u4(if (hot) 1 else 0)
        o.u2(0)
        o.u2(cues.size)
        // rekordbox writes 0xffffffff here for hot cue lists and empty lists.
        // For a memory list it counts the memory cues: Adrian's sample with a
        // cue and a loop had 1 here (T-082), so loops are left out.
        o.u4(if (hot || cues.isEmpty()) -1 else cues.count { it.loopEnd == null })
        for ((i, c) in cues.withIndex()) {
            o.tag("PCPT"); o.u4(0x1c); o.u4(0x38)
            o.u4(if (hot) c.hotCue else 0)
            o.u4(0)                                   // status: not an active loop
            o.u4(0x00010000)              // as rekordbox writes (was 0x00100000: cues ignored)
            if (hot) {
                // rekordbox: hot cues are not linked, both order words 0xffff.
                o.u2(0xffff); o.u2(0xffff)
            } else {
                // Memory cues form a doubly linked list: previous, next, 0xffff at the ends.
                o.u2(if (i == 0) 0xffff else i - 1)
                o.u2(if (i == cues.size - 1) 0xffff else i + 1)
            }
            val loop = c.loopEnd != null && c.loopEnd > c.time
            o.u1(if (loop) 2 else 1)                  // 1 a point, 2 a loop
            o.u1(0); o.u2(0x03e8)
            o.u4(ms(c.time))
            o.u4(if (loop) ms(c.loopEnd!!) else -1)   // loop end, or none
            repeat(16) { o.u1(0) }
        }
        return o.bytes.toByteArray()
    }

    /** PCO2, the nexus-2 cue list with comments and colours, for the `.EXT`. */
    private fun pco2(hot: Boolean, cues: List<Cue>): ByteArray {
        val entries = cues.map { c ->
            val comment = if (c.comment.isEmpty()) ByteArray(0) else (c.comment + "\u0000").toByteArray(Charsets.UTF_16BE)
            val e = Out()
            val len = 0x2c + comment.size + 4 + 0x28
            e.tag("PCP2"); e.u4(0x10); e.u4(len)
            val loop = c.loopEnd != null && c.loopEnd > c.time
            e.u4(if (hot) c.hotCue else 0)
            e.u1(if (loop) 2 else 1); e.u1(0); e.u2(0x03e8)
            e.u4(ms(c.time))
            e.u4(if (loop) ms(c.loopEnd!!) else -1)
            e.u1(if (hot) 0 else c.colourId)          // memory/loop colour id, 0 none
            e.u1(1); repeat(6) { e.u1(0) }
            e.u2(if (loop) c.loopNum else 0); e.u2(if (loop) c.loopDen else 0)  // loop length in beats
            e.u4(comment.size)
            e.raw(comment)
            repeat(4) { e.u1(0) }                     // hot cue colour: default
            repeat(0x28) { e.u1(0) }
            e.bytes.toByteArray()
        }
        val o = Out()
        o.tag("PCO2"); o.u4(0x14); o.u4(0x14 + entries.sumOf { it.size })
        o.u4(if (hot) 1 else 0)
        o.u2(cues.size)
        o.u2(0)
        entries.forEach { o.raw(it) }
        return o.bytes.toByteArray()
    }

    // ---- waveforms ----------------------------------------------------------

    /**
     * Our three-band waveform resampled to [n] columns over [duration]
     * seconds: per column the loudest peak, low, mid and high, 0..255.
     */
    private fun columns(wf: Waveform, n: Int, duration: Double): Array<IntArray> {
        val spb = wf.secondsPerBucket
        return Array(n) { c ->
            val from = (c * duration / n / spb).toInt()
            val to = maxOf(from + 1, ((c + 1) * duration / n / spb).toInt())
            var p = 0; var l = 0; var m = 0; var h = 0
            for (b in from until minOf(to, wf.bucketCount)) {
                p = maxOf(p, wf.peak(b)); l = maxOf(l, wf.low(b))
                m = maxOf(m, wf.mid(b)); h = maxOf(h, wf.high(b))
            }
            intArrayOf(p, l, m, h)
        }
    }

    /** One PWAV/PWV3 byte: height in the low five bits, whiteness (treble) in the top three. */
    private fun monoByte(col: IntArray): Int {
        val height = col[0] * 31 / 255
        val white = if (col[0] == 0) 0 else (col[3] * 7 / col[0]).coerceIn(0, 7)
        return (white shl 5) or height
    }

    /** PWAV (400 columns) or PWV2 (100 columns, height only in four bits). */
    private fun preview(fourcc: String, wf: Waveform, duration: Double, n: Int): ByteArray {
        val cols = columns(wf, n, duration)
        val o = Out()
        o.tag(fourcc); o.u4(0x14); o.u4(0x14 + n)
        o.u4(n)
        o.u4(0x00010000)                      // as rekordbox writes (was 0x00100000: waveform ignored)
        for (c in cols) o.u1(if (n == 100) c[0] * 15 / 255 else monoByte(c))
        return o.bytes.toByteArray()
    }

    /** PWV3: the scrolling detail waveform, 150 columns a second, one byte each. */
    private fun pwv3(wf: Waveform, duration: Double): ByteArray {
        val n = (duration * 150).toInt().coerceAtLeast(1)
        val cols = columns(wf, n, duration)
        val o = Out()
        o.tag("PWV3"); o.u4(0x18); o.u4(0x18 + n)
        o.u4(1); o.u4(n); o.u4(0x960000)
        for (c in cols) o.u1(monoByte(c))
        return o.bytes.toByteArray()
    }

    /**
     * PWV5: the colour detail waveform, 150 columns a second, two bytes
     * each: red, green, blue (three bits each) from our low, mid and high
     * bands, then a five-bit height.
     */
    private fun pwv5(wf: Waveform, duration: Double): ByteArray {
        val n = (duration * 150).toInt().coerceAtLeast(1)
        val cols = columns(wf, n, duration)
        val o = Out()
        o.tag("PWV5"); o.u4(0x18); o.u4(0x18 + 2 * n)
        o.u4(2); o.u4(n); o.u4(0x00960305)
        for (c in cols) {
            val r = c[1] * 7 / 255; val g = c[2] * 7 / 255; val b = c[3] * 7 / 255
            o.u2((r shl 13) or (g shl 10) or (b shl 7) or ((c[0] * 31 / 255) shl 2))
        }
        return o.bytes.toByteArray()
    }

    /**
     * PVBR, the VBR seek index: 401 words, all zero, exactly what rekordbox
     * writes for files it has no index for. rekordbox 6 silently rejects a
     * whole `.DAT` (no grid, waveform or cues) when this tag is missing
     * (found by swap tests on Adrian's stick, 2026-12-15).
     */
    private fun pvbr(): ByteArray {
        val o = Out()
        o.tag("PVBR"); o.u4(0x10); o.u4(0x10 + 4 * 401)
        o.u4(0)
        repeat(401) { o.u4(0) }
        return o.bytes.toByteArray()
    }

    /**
     * PWV6 (preview, 1200 columns) / PWV7 (detail, 150 a second): rekordbox
     * 6's three-band waveforms in the `.2EX`. Three bytes per column in the
     * order mid, high, low (Deep Symmetry). rekordbox's own values top out
     * near 63 (preview) and 127 (detail), so ours are scaled to those.
     */
    private fun threeBand(fourcc: String, wf: Waveform, duration: Double, n: Int, max: Int): ByteArray {
        val cols = columns(wf, n, duration)
        val o = Out()
        val detail = fourcc == "PWV7"
        val hdr = if (detail) 0x18 else 0x14
        o.tag(fourcc); o.u4(hdr); o.u4(hdr + 3 * n)
        o.u4(3); o.u4(n)
        if (detail) o.u4(0x00960000)
        for (c in cols) { o.u1(c[2] * max / 255); o.u1(c[3] * max / 255); o.u1(c[1] * max / 255) }
        return o.bytes.toByteArray()
    }

    /** PWVC: undocumented; these are the exact bytes rekordbox 6 writes. */
    private fun pwvc(): ByteArray {
        val o = Out()
        o.tag("PWVC"); o.u4(0x0e); o.u4(0x14)
        o.u2(0); o.u2(0x50); o.u2(0x5d); o.u2(0x68)
        return o.bytes.toByteArray()
    }

    /**
     * `ANLZ0000.2EX`: path and the three-band waveforms. rekordbox 6 shows no
     * waveform (or anything else) for a track whose `.2EX` is missing.
     */
    fun write2ex(audioPath: String, waveform: Waveform? = null, duration: Double = 0.0): ByteArray {
        val s = arrayListOf(ppth(audioPath))
        val d = waveDuration(waveform, duration)
        if (waveform != null && waveform.bucketCount > 0 && d > 0) {
            s.add(threeBand("PWV7", waveform, d, (d * 150).toInt().coerceAtLeast(1), 127))
            s.add(threeBand("PWV6", waveform, d, 1200, 63))
        }
        s.add(pwvc())
        return file(s)
    }

    private fun waveDuration(wf: Waveform?, duration: Double): Double =
        if (duration > 0) duration else (wf?.let { it.bucketCount * it.secondsPerBucket } ?: 0.0)

    /** `ANLZ0000.DAT`: path, beat grid and, when given, preview waveforms and hot cues. */
    fun writeDat(
        audioPath: String,
        beats: List<RekordboxAnlz.Beat>,
        cues: List<Cue> = emptyList(),
        waveform: Waveform? = null,
        duration: Double = 0.0,
        /** Memory cues and saved loops (hot cue 0), T-082. */
        memory: List<Cue> = emptyList(),
    ): ByteArray {
        val s = arrayListOf(ppth(audioPath), pvbr(), pqtz(beats))
        val d = waveDuration(waveform, duration)
        if (waveform != null && waveform.bucketCount > 0 && d > 0) {
            s.add(preview("PWAV", waveform, d, 400))
            s.add(preview("PWV2", waveform, d, 100))
        }
        // rekordbox keeps only hot cues A-C in the .DAT (the nexus-1 limit),
        // highest first; D-H go into a second PCOB in the .EXT.
        s.add(pcob(true, cues.filter { it.hotCue in 1..3 }.sortedByDescending { it.hotCue }))
        // The memory list, in time order, linked by its order words (T-082).
        s.add(pcob(false, memoryList(memory)))
        return file(s)
    }

    private fun memoryList(memory: List<Cue>) = memory.map { it.copy(hotCue = 0) }.sortedBy { it.time }

    /** `ANLZ0000.EXT`: path, detail waveforms and the nexus-2 cue lists. */
    fun writeExt(
        audioPath: String,
        cues: List<Cue> = emptyList(),
        waveform: Waveform? = null,
        duration: Double = 0.0,
        /** Memory cues and saved loops (hot cue 0), T-082. */
        memory: List<Cue> = emptyList(),
    ): ByteArray {
        // Tag order as rekordbox 6 writes it: PWV3, PCOB x2, PCO2 x2, then PWV5.
        // rekordbox reads hot cues D-H from this PCOB; without it a stick
        // showed only A-C (2026-12-15, compared with a rekordbox 8-cue export).
        val s = arrayListOf(ppth(audioPath))
        val d = waveDuration(waveform, duration)
        val hasWave = waveform != null && waveform.bucketCount > 0 && d > 0
        if (hasWave) s.add(pwv3(waveform!!, d))
        s.add(pcob(true, cues.filter { it.hotCue in 4..8 }.sortedByDescending { it.hotCue }))
        s.add(pcob(false, emptyList()))
        s.add(pco2(true, cues.sortedByDescending { it.hotCue }))
        // Memory cues and loops with colour and comment; the .DAT's PCOB has them too.
        s.add(pco2(false, memoryList(memory)))
        if (hasWave) s.add(pwv5(waveform!!, d))
        return file(s)
    }
}
