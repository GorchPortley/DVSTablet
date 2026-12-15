package com.turntablet.dvs.data

import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Reader for rekordbox ANLZ analysis files (`ANLZ0000.DAT` / `.EXT`), which
 * hold the beat grid and the cue points for one track.
 *
 * Layout follows Deep Symmetry's `rekordbox_anlz.ksy`. Note that unlike
 * `export.pdb` these files are **big-endian**.
 *
 * The `.DAT` file carries the beat grid and the original cue lists; the
 * `.EXT` file carries the extended (nexus 2) cue lists that also have colours
 * and comments. Both are parsed the same way and merged, with the extended
 * entries preferred where a hot cue appears in both.
 */
object RekordboxAnlz {

    /** One entry from the beat grid. */
    data class Beat(
        /** Position within the bar, 1 to 4. */
        val beatNumber: Int,
        /** Tempo at this beat, in BPM. */
        val bpm: Double,
        /** Seconds from the start of the track. */
        val time: Double,
    )

    data class Cue(
        /** 0 for a memory cue, 1..8 for hot cues A..H. */
        val hotCue: Int,
        /** Seconds from the start of the track. */
        val time: Double,
        /** End of the loop in seconds, or null if this is a plain cue. */
        val loopEnd: Double?,
        val comment: String,
        /** Memory cue / loop colour id (PCP2 only), 0 for none (T-082). */
        val colourId: Int = 0,
    )

    data class Analysis(
        val beats: List<Beat>,
        val cues: List<Cue>,
    ) {
        /**
         * Seconds to the first beat, folded into one beat period so it can be
         * used directly as the app's grid anchor.
         */
        fun firstBeat(bpm: Double): Double {
            // Every rekordbox beat carries its position in the bar, so the
            // real downbeat is known rather than guessed - take the first
            // beat marked 1 and fold into a bar, matching how the app
            // stores its own grids.
            val b = beats.firstOrNull { it.beatNumber == 1 } ?: beats.firstOrNull() ?: return 0.0
            if (bpm <= 0) return b.time
            val bar = 4.0 * 60.0 / bpm
            var f = b.time % bar
            if (f < 0) f += bar
            return f
        }

        /** Tempo from the grid, which is more trustworthy than a tag. */
        fun gridBpm(): Double = beats.firstOrNull()?.bpm ?: 0.0
    }

    private const val TAG_BEAT_GRID = 0x5051545a  // PQTZ
    private const val TAG_CUES = 0x50434f42       // PCOB
    private const val TAG_CUES_2 = 0x50434f32     // PCO2

    private fun u1(b: ByteArray, p: Int): Int =
        if (p < 0 || p >= b.size) 0 else b[p].toInt() and 0xff

    // Big-endian, unlike the pdb.
    private fun u2(b: ByteArray, p: Int): Int =
        if (p < 0 || p + 1 >= b.size) 0 else (u1(b, p) shl 8) or u1(b, p + 1)

    private fun u4(b: ByteArray, p: Int): Int =
        if (p < 0 || p + 3 >= b.size) 0
        else (u1(b, p) shl 24) or (u1(b, p + 1) shl 16) or (u1(b, p + 2) shl 8) or u1(b, p + 3)

    /**
     * Parses one ANLZ file. Returns empty results rather than throwing if the
     * file is truncated or is not an ANLZ at all.
     */
    fun parse(b: ByteArray): Analysis {
        val beats = ArrayList<Beat>()
        val cues = ArrayList<Cue>()
        if (b.size < 12) return Analysis(beats, cues)
        if (u4(b, 0) != 0x504d4149) return Analysis(beats, cues)  // "PMAI"

        var pos = u4(b, 4)  // len_header
        if (pos < 12 || pos > b.size) return Analysis(beats, cues)

        while (pos + 12 <= b.size) {
            val fourcc = u4(b, pos)
            val lenTag = u4(b, pos + 8)
            // A non-positive or overlong tag length would loop forever.
            if (lenTag < 12 || pos + lenTag > b.size) break

            when (fourcc) {
                TAG_BEAT_GRID -> {
                    val n = u4(b, pos + 20)
                    var p = pos + 24
                    var i = 0
                    while (i < n && p + 8 <= pos + lenTag) {
                        beats.add(
                            Beat(
                                beatNumber = u2(b, p),
                                bpm = u2(b, p + 2) / 100.0,
                                time = u4(b, p + 4) / 1000.0,
                            ),
                        )
                        p += 8
                        i++
                    }
                }

                TAG_CUES -> readPcob(b, pos, lenTag, cues)

                TAG_CUES_2 -> readPco2(b, pos, lenTag, cues)
            }
            pos += lenTag
        }

        return Analysis(beats, dedupe(cues))
    }

    /**
     * Cues only, read straight from a channel without loading the file. The
     * `.EXT` file is mostly waveform data, so this walks the section headers,
     * seeks over everything but the two cue lists and reads just those.
     * Cues come out exactly as [parse] would give them. A malformed file
     * yields whatever was read before the problem; I/O errors propagate.
     */
    fun parseCues(fc: FileChannel): List<Cue> {
        val cues = ArrayList<Cue>()
        val size = fc.size()
        val head = ByteArray(12)
        if (!readFully(fc, 0L, head)) return cues
        if (u4(head, 0) != 0x504d4149) return cues  // "PMAI"

        // len_file is unsigned; a nonsense value falls back to the real size.
        var end = u4(head, 8).toLong() and 0xffffffffL
        if (end < 12 || end > size) end = size
        var pos = u4(head, 4).toLong() and 0xffffffffL  // len_header
        if (pos < 12 || pos > end) return cues

        val tagHead = ByteArray(12)
        while (pos + 12 <= end) {
            if (!readFully(fc, pos, tagHead)) break
            val fourcc = u4(tagHead, 0)
            val lenTag = u4(tagHead, 8)
            // Same guard as parse: a short or overlong tag would loop or overrun.
            if (lenTag < 12 || pos + lenTag > end) break

            if (fourcc == TAG_CUES || fourcc == TAG_CUES_2) {
                val tag = ByteArray(lenTag)
                if (!readFully(fc, pos, tag)) break
                if (fourcc == TAG_CUES) readPcob(tag, 0, lenTag, cues) else readPco2(tag, 0, lenTag, cues)
            }
            pos += lenTag
        }
        return dedupe(cues)
    }

    /** Fills [dst] from [at], or returns false if the file ends first. */
    private fun readFully(fc: FileChannel, at: Long, dst: ByteArray): Boolean {
        val buf = ByteBuffer.wrap(dst)
        var p = at
        while (buf.hasRemaining()) {
            val n = fc.read(buf, p)
            if (n <= 0) return false
            p += n
        }
        return true
    }

    /** One PCOB section (original cue list) starting at [pos] in [b]. */
    private fun readPcob(b: ByteArray, pos: Int, lenTag: Int, cues: MutableList<Cue>) {
        val n = u2(b, pos + 18)
        var p = pos + 24
        var i = 0
        while (i < n && p + 12 <= pos + lenTag) {
            if (u4(b, p) != 0x50435054) break  // "PCPT"
            val lenEntry = u4(b, p + 8)
            if (lenEntry < 12) break
            val hotCue = u4(b, p + 12)
            val type = u1(b, p + 28)
            val time = u4(b, p + 32) / 1000.0
            val loopTime = u4(b, p + 36)
            cues.add(
                Cue(
                    hotCue = hotCue,
                    time = time,
                    // type 2 is a loop; the end is only meaningful then.
                    loopEnd = if (type == 2 && loopTime > 0) loopTime / 1000.0 else null,
                    comment = "",
                ),
            )
            p += lenEntry
            i++
        }
    }

    /** One PCO2 section (extended cue list) starting at [pos] in [b]. */
    private fun readPco2(b: ByteArray, pos: Int, lenTag: Int, cues: MutableList<Cue>) {
        val n = u2(b, pos + 16)
        var p = pos + 20
        var i = 0
        while (i < n && p + 12 <= pos + lenTag) {
            if (u4(b, p) != 0x50435032) break  // "PCP2"
            val lenEntry = u4(b, p + 8)
            if (lenEntry < 12) break
            val hotCue = u4(b, p + 12)
            val type = u1(b, p + 16)
            val time = u4(b, p + 20) / 1000.0
            val loopTime = u4(b, p + 24)
            val colourId = u1(b, p + 28)
            var comment = ""
            if (lenEntry > 43) {
                // Counting from the entry start: magic at 0,
                // lengths at 4 and 8, hot_cue 12, type 16, time
                // 20, loop_time 24, color_id 28, seven spare
                // bytes to 35, loop numerator and denominator at
                // 36 and 38. That puts the comment length at 40
                // and its text at 44.
                val lenComment = u4(b, p + 40)
                if (lenComment in 1..4096 && p + 44 + lenComment <= b.size) {
                    // UTF-16 big-endian, with a trailing NUL that
                    // should not be displayed.
                    comment = String(b, p + 44, lenComment, Charsets.UTF_16BE)
                        .trim { it == ' ' || it.code == 0 }
                }
            }
            cues.add(
                Cue(
                    hotCue = hotCue,
                    time = time,
                    loopEnd = if (type == 2 && loopTime > 0) loopTime / 1000.0 else null,
                    comment = comment,
                    // Hot cues carry their colour elsewhere; this byte is the memory colour.
                    colourId = if (hotCue == 0) colourId else 0,
                ),
            )
            p += lenEntry
            i++
        }
    }

    /**
     * The same hot cue can appear in both the plain and extended lists. Keep
     * the richer one - the extended entries are appended later and carry the
     * comment - and keep memory cues (hot cue 0) in time order. A memory cue
     * or loop listed in both PCOB and PCO2 keeps the PCO2 copy, which has the
     * colour and comment (T-082).
     */
    private fun dedupe(cues: List<Cue>): List<Cue> {
        val byHot = LinkedHashMap<Int, Cue>()
        val memory = ArrayList<Cue>()
        for (c in cues) {
            if (c.hotCue > 0) {
                val prev = byHot[c.hotCue]
                if (prev == null || (prev.comment.isEmpty() && c.comment.isNotEmpty())) {
                    byHot[c.hotCue] = c
                }
            } else {
                val i = memory.indexOfFirst {
                    kotlin.math.abs(it.time - c.time) < 0.002 && (it.loopEnd == null) == (c.loopEnd == null)
                }
                // The first copy's time is kept; the richer copy's colour and comment win.
                if (i < 0) memory.add(c) else if (richness(c) > richness(memory[i])) memory[i] = c.copy(time = memory[i].time)
            }
        }
        return byHot.values.sortedBy { it.hotCue } + memory.sortedBy { it.time }
    }

    private fun richness(c: Cue) = (if (c.comment.isNotEmpty()) 1 else 0) + (if (c.colourId != 0) 1 else 0)

    /** The cues of a `.DAT` and its `.EXT` as one list, duplicates resolved as in [parse]. */
    fun mergeCues(a: List<Cue>, b: List<Cue>): List<Cue> = dedupe(a + b)
}
