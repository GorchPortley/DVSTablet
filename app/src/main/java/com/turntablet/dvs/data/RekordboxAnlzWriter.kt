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
        o.u4(0x80000)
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

    /** `ANLZ0000.DAT`: path and beat grid. */
    fun writeDat(audioPath: String, beats: List<RekordboxAnlz.Beat>): ByteArray =
        file(listOf(ppth(audioPath), pqtz(beats)))
}
