package com.turntablet.dvs.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * Builds ANLZ sections byte-for-byte from the published layout (big-endian)
 * and reads them back with [RekordboxAnlz.parse]. Ported from
 * `tools/measure/cuetest.py`; none of the public fixtures carry cue points,
 * so this is the only cue coverage there is.
 */
class RekordboxAnlzTest {

    /** Minimal big-endian byte writer. */
    private class Be {
        private val out = ByteArrayOutputStream()
        val size: Int get() = out.size()
        fun u1(v: Int) = apply { out.write(v) }
        fun u2(v: Int) = apply { out.write(v shr 8); out.write(v) }
        fun u4(v: Int) = apply { u2(v ushr 16); u2(v and 0xffff) }
        fun zeros(n: Int) = apply { repeat(n) { out.write(0) } }
        fun bytes(b: ByteArray) = apply { out.write(b) }
        fun ascii(s: String) = bytes(s.toByteArray(Charsets.US_ASCII))
        fun build(): ByteArray = out.toByteArray()
    }

    /** One 56-byte plain cue entry (PCPT). */
    private fun pcpt(hotCue: Int, type: Int, timeMs: Int, loopMs: Int): ByteArray {
        val e = Be()
            .ascii("PCPT")
            .u4(12)        // len_header
            .u4(56)        // len_entry
            .u4(hotCue)    // 12
            .u4(4)         // 16 status
            .u4(0)         // 20
            .u2(0)         // 24 order_first
            .u2(0)         // 26 order_last
            .u1(type)      // 28
            .zeros(3)      // 29..31
            .u4(timeMs)    // 32
            .u4(loopMs)    // 36
            .zeros(16)     // 40..55
            .build()
        assertEquals(56, e.size)
        return e
    }

    /** One extended cue entry (PCP2), comment text at offset 44. */
    private fun pcp2(hotCue: Int, type: Int, timeMs: Int, loopMs: Int, comment: String): ByteArray {
        // UTF-16BE with a trailing NUL, or nothing at all for "no comment".
        val text = if (comment.isEmpty()) ByteArray(0)
        else comment.toByteArray(Charsets.UTF_16BE) + byteArrayOf(0, 0)
        val e = Be()
            .ascii("PCP2")
            .u4(12)                // len_header
            .u4(44 + text.size)    // len_entry
            .u4(hotCue)            // 12
            .u1(type)              // 16
            .zeros(3)              // 17..19
            .u4(timeMs)            // 20
            .u4(loopMs)            // 24
            .u1(3)                 // 28 color_id
            .zeros(7)              // 29..35
            .u2(1)                 // 36 loop_numerator
            .u2(4)                 // 38 loop_denominator
            .u4(text.size)         // 40 len_comment
            .bytes(text)           // 44..
            .build()
        assertEquals(44 + text.size, e.size)
        return e
    }

    private fun tag(fourcc: String, lenHeader: Int, body: ByteArray): ByteArray =
        Be().ascii(fourcc).u4(lenHeader).u4(12 + body.size).bytes(body).build()

    /** PCOB: type, 2 pad bytes, entry count, memory count, then the entries. */
    private fun pcob(vararg entries: ByteArray): ByteArray {
        val body = Be().u4(1).zeros(2).u2(entries.size).u4(entries.size)
        entries.forEach { body.bytes(it) }
        return tag("PCOB", 24, body.build())
    }

    /** PCO2: type, entry count, 2 pad bytes, then the entries. */
    private fun pco2(vararg entries: ByteArray): ByteArray {
        val body = Be().u4(1).u2(entries.size).zeros(2)
        entries.forEach { body.bytes(it) }
        return tag("PCO2", 20, body.build())
    }

    /** PQTZ beat grid; each beat is (position in bar, BPM x 100, time in ms). */
    private fun pqtz(vararg beats: Triple<Int, Int, Int>): ByteArray {
        val body = Be().u4(0).u4(0x00800000).u4(beats.size)
        beats.forEach { (n, bpm, ms) -> body.u2(n).u2(bpm).u4(ms) }
        return tag("PQTZ", 24, body.build())
    }

    /** A complete ANLZ file: 28-byte PMAI header followed by the sections. */
    private fun anlz(vararg sections: ByteArray): ByteArray {
        val body = Be()
        sections.forEach { body.bytes(it) }
        val b = body.build()
        return Be().ascii("PMAI").u4(28).u4(28 + b.size).zeros(16).bytes(b).build()
    }

    // ---- beat grid ------------------------------------------------------

    @Test
    fun beatGrid_readsBeatNumberTempoAndTime() {
        // 120 BPM, a beat every 500 ms, starting a quarter second in.
        val a = RekordboxAnlz.parse(
            anlz(
                pqtz(
                    Triple(1, 12000, 250),
                    Triple(2, 12000, 750),
                    Triple(3, 12000, 1250),
                    Triple(4, 12000, 1750),
                    Triple(1, 12000, 2250),
                ),
            ),
        )
        assertEquals(5, a.beats.size)
        assertEquals(listOf(1, 2, 3, 4, 1), a.beats.map { it.beatNumber })
        assertEquals(120.0, a.beats[0].bpm, 1e-9)
        assertEquals(0.25, a.beats[0].time, 1e-9)
        assertEquals(2.25, a.beats[4].time, 1e-9)
        assertEquals(120.0, a.gridBpm(), 1e-9)
        assertTrue(a.cues.isEmpty())
    }

    @Test
    fun beatGrid_tempoIsStoredTimesOneHundred() {
        val a = RekordboxAnlz.parse(anlz(pqtz(Triple(1, 12800, 100))))
        assertEquals(128.0, a.beats.single().bpm, 1e-9)
        val b = RekordboxAnlz.parse(anlz(pqtz(Triple(1, 17450, 100))))
        assertEquals(174.5, b.beats.single().bpm, 1e-9)
    }

    @Test
    fun firstBeat_usesTheFirstDownbeatFoldedIntoOneBar() {
        // The grid starts on beat 3; the real downbeat is the next one, at
        // 1.25 s. At 120 BPM a bar is 2.0 s, so 1.25 is already within a bar.
        val a = RekordboxAnlz.parse(
            anlz(
                pqtz(
                    Triple(3, 12000, 250),
                    Triple(4, 12000, 750),
                    Triple(1, 12000, 1250),
                ),
            ),
        )
        assertEquals(1.25, a.firstBeat(120.0), 1e-9)

        // A downbeat at 5.25 s folds to 1.25 s within a 2.0 s bar.
        val late = RekordboxAnlz.parse(anlz(pqtz(Triple(1, 12000, 5250))))
        assertEquals(1.25, late.firstBeat(120.0), 1e-9)
    }

    @Test
    fun firstBeat_fallsBackWhenThereIsNoDownbeatOrNoTempo() {
        val noDownbeat = RekordboxAnlz.parse(anlz(pqtz(Triple(2, 12000, 600), Triple(3, 12000, 1100))))
        assertEquals(0.6, noDownbeat.firstBeat(120.0), 1e-9)

        // A non-positive tempo cannot define a bar: the raw time comes back.
        val a = RekordboxAnlz.parse(anlz(pqtz(Triple(1, 12000, 5250))))
        assertEquals(5.25, a.firstBeat(0.0), 1e-9)

        // And an empty grid anchors at zero.
        assertEquals(0.0, RekordboxAnlz.parse(anlz()).firstBeat(120.0), 1e-9)
        assertEquals(0.0, RekordboxAnlz.parse(anlz()).gridBpm(), 1e-9)
    }

    @Test
    fun unknownSectionsAreSkippedWhileWalkingTheFile() {
        val ppth = tag("PPTH", 16, ByteArray(20) { 7 })
        val a = RekordboxAnlz.parse(anlz(ppth, pqtz(Triple(1, 12000, 500)), ppth))
        assertEquals(1, a.beats.size)
        assertEquals(0.5, a.beats[0].time, 1e-9)
    }

    // ---- cue lists ------------------------------------------------------

    @Test
    fun plainCues_hotAndMemoryAndLoop() {
        val a = RekordboxAnlz.parse(
            anlz(
                pcob(
                    pcpt(1, 1, 15000, 0),
                    pcpt(2, 2, 30000, 34000),
                    pcpt(0, 1, 61500, 0),
                ),
            ),
        )
        assertEquals(
            listOf(
                RekordboxAnlz.Cue(1, 15.0, null, ""),
                RekordboxAnlz.Cue(2, 30.0, 34.0, ""),
                // Memory cues (hot cue 0) come after the hot cues.
                RekordboxAnlz.Cue(0, 61.5, null, ""),
            ),
            a.cues,
        )
    }

    @Test
    fun loopEndOnlyForLoopTypeWithAPositiveEnd() {
        val a = RekordboxAnlz.parse(
            anlz(
                pcob(
                    pcpt(1, 1, 1000, 5000),  // type 1 (cue) with a stray end time
                    pcpt(2, 2, 2000, 0),     // type 2 (loop) with no end
                    pcpt(3, 2, 3000, 4500),  // a proper loop
                ),
            ),
        )
        assertNull(a.cues[0].loopEnd)
        assertNull(a.cues[1].loopEnd)
        assertEquals(4.5, a.cues[2].loopEnd!!, 1e-9)
    }

    @Test
    fun extendedCues_readUtf16Comments() {
        val a = RekordboxAnlz.parse(
            anlz(
                pco2(
                    pcp2(3, 1, 45250, 0, "Drop"),
                    pcp2(4, 2, 90000, 94000, "Break loop"),
                    pcp2(5, 1, 100000, 0, "Café ♫"),
                    pcp2(6, 1, 110000, 0, ""),
                ),
            ),
        )
        assertEquals(
            listOf(
                RekordboxAnlz.Cue(3, 45.25, null, "Drop"),
                RekordboxAnlz.Cue(4, 90.0, 94.0, "Break loop"),
                RekordboxAnlz.Cue(5, 100.0, null, "Café ♫"),
                RekordboxAnlz.Cue(6, 110.0, null, ""),
            ),
            a.cues,
        )
    }

    @Test
    fun plainAndExtendedCuesInOneFile_matchTheCueTestPyFixture() {
        // The same bytes tools/measure/cuetest.py builds.
        val a = RekordboxAnlz.parse(
            anlz(
                pcob(pcpt(1, 1, 15000, 0), pcpt(2, 2, 30000, 34000), pcpt(0, 1, 61500, 0)),
                pco2(pcp2(3, 1, 45250, 0, "Drop"), pcp2(4, 2, 90000, 94000, "Break loop")),
            ),
        )
        assertEquals(
            listOf(
                RekordboxAnlz.Cue(1, 15.0, null, ""),
                RekordboxAnlz.Cue(2, 30.0, 34.0, ""),
                RekordboxAnlz.Cue(3, 45.25, null, "Drop"),
                RekordboxAnlz.Cue(4, 90.0, 94.0, "Break loop"),
                RekordboxAnlz.Cue(0, 61.5, null, ""),
            ),
            a.cues,
        )
    }

    @Test
    fun sameHotCueInBothLists_keepsTheOneWithTheComment() {
        val a = RekordboxAnlz.parse(
            anlz(
                pcob(pcpt(1, 1, 15000, 0), pcpt(2, 1, 20000, 0)),
                pco2(pcp2(1, 1, 15000, 0, "Intro"), pcp2(2, 1, 20000, 0, "")),
            ),
        )
        assertEquals(
            listOf(
                RekordboxAnlz.Cue(1, 15.0, null, "Intro"),
                // The extended entry has no comment to add, so the plain one stays.
                RekordboxAnlz.Cue(2, 20.0, null, ""),
            ),
            a.cues,
        )
    }

    @Test
    fun memoryCues_dedupeWithinTwoMillisecondsAndSortByTime() {
        val a = RekordboxAnlz.parse(
            anlz(
                pcob(pcpt(0, 1, 9000, 0), pcpt(0, 1, 1000, 0)),
                pco2(pcp2(0, 1, 1001, 0, "dup of 1.0"), pcp2(0, 1, 5000, 0, "")),
            ),
        )
        assertEquals(listOf(1.0, 5.0, 9.0), a.cues.map { it.time })
        assertTrue(a.cues.all { it.hotCue == 0 })
    }

    // ---- bad input ------------------------------------------------------

    @Test
    fun notAnAnlz_returnsEmptyRatherThanThrowing() {
        val empty = RekordboxAnlz.Analysis(emptyList(), emptyList())
        assertEquals(empty, RekordboxAnlz.parse(ByteArray(0)))
        assertEquals(empty, RekordboxAnlz.parse(ByteArray(8)))
        assertEquals(empty, RekordboxAnlz.parse(ByteArray(64) { 0x55 }))

        // Right magic, but the header length points past the end of the file.
        assertEquals(
            empty,
            RekordboxAnlz.parse(Be().ascii("PMAI").u4(4096).u4(28).zeros(16).build()),
        )
    }

    @Test
    fun truncatedFile_dropsTheIncompleteSectionOnly() {
        val grid = pqtz(Triple(1, 12000, 500))
        val cues = pcob(pcpt(1, 1, 15000, 0))
        val whole = anlz(grid, cues)

        // Cut in the middle of the cue section: the beat grid before it survives.
        val cut = whole.copyOf(whole.size - 10)
        val a = RekordboxAnlz.parse(cut)
        assertEquals(1, a.beats.size)
        assertTrue(a.cues.isEmpty())

        // Cut inside the 28-byte header: nothing, and no exception.
        assertTrue(RekordboxAnlz.parse(whole.copyOf(20)).beats.isEmpty())
    }

    /** [RekordboxAnlz.parseCues] on a real file must equal [RekordboxAnlz.parse]`.cues`. */
    private fun assertStreamedCuesMatch(bytes: ByteArray) {
        val f = java.io.File.createTempFile("anlz", ".ext")
        try {
            f.writeBytes(bytes)
            java.io.RandomAccessFile(f, "r").use { raf ->
                assertEquals(RekordboxAnlz.parse(bytes).cues, RekordboxAnlz.parseCues(raf.channel))
            }
        } finally {
            f.delete()
        }
    }

    @Test
    fun parseCues_streamedFileMatchesParse() {
        val full = anlz(
            pqtz(Triple(1, 12000, 500)),
            pcob(pcpt(1, 1, 15000, 0), pcpt(2, 2, 30000, 34000), pcpt(0, 1, 61500, 0)),
            pco2(pcp2(3, 1, 45250, 0, "Drop"), pcp2(4, 2, 90000, 94000, "Break loop")),
        )
        assertTrue(RekordboxAnlz.parse(full).cues.isNotEmpty())
        assertStreamedCuesMatch(full)
        // Truncated mid-section, and inside the header.
        assertStreamedCuesMatch(full.copyOf(full.size - 10))
        assertStreamedCuesMatch(full.copyOf(20))
        // Not an ANLZ at all.
        assertStreamedCuesMatch(ByteArray(64) { 0x55 })
        // Zero-length section must stop, not loop (the test timeout guards it).
        val body = Be().ascii("PQTZ").u4(24).u4(0).zeros(16).build()
        assertStreamedCuesMatch(Be().ascii("PMAI").u4(28).u4(28 + body.size).zeros(16).bytes(body).build())
    }

    @Test(timeout = 5000)
    fun zeroLengthSection_stopsInsteadOfLoopingForever() {
        val body = Be().ascii("PQTZ").u4(24).u4(0).zeros(16).build()
        val a = RekordboxAnlz.parse(Be().ascii("PMAI").u4(28).u4(28 + body.size).zeros(16).bytes(body).build())
        assertTrue(a.beats.isEmpty())
        assertTrue(a.cues.isEmpty())
    }
}
