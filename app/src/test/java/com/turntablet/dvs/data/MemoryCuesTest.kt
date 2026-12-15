package com.turntablet.dvs.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

/** T-082: memory cues and saved loops through the ANLZ writer and reader. */
class MemoryCuesTest {

    // rekordbox's sample (Adrian, 2026-12-15): a cue at 0.297 s and a loop
    // 54.387 s -> 81.861 s. At 139.77 BPM that loop is 64 beats.
    private val memory = listOf(
        MemoryPoint(time = 54.387, loopEnd = 81.861, label = "Break", colour = 5),
        MemoryPoint(time = 0.297),
    )
    private val hot = listOf(RekordboxAnlzWriter.Cue(1, 10.0, "A"), RekordboxAnlzWriter.Cue(5, 20.0))

    private fun u4(b: ByteArray, p: Int) = ByteBuffer.wrap(b, p, 4).int
    private fun u2(b: ByteArray, p: Int) = ByteBuffer.wrap(b, p, 2).short.toInt() and 0xffff

    /** Offset of the [nth] section with [fourcc]. */
    private fun tag(b: ByteArray, fourcc: String, nth: Int = 0): Int {
        var pos = u4(b, 4)
        var seen = 0
        while (pos + 12 <= b.size) {
            if (String(b, pos, 4, Charsets.US_ASCII) == fourcc && seen++ == nth) return pos
            pos += u4(b, pos + 8)
        }
        error("no $fourcc #$nth")
    }

    private fun write(): Pair<ByteArray, ByteArray> {
        val m = RekordboxExport.memoryCues(memory, 139.77)
        val beats = RekordboxAnlzWriter.beatGrid(139.77, 0.1, 120.0)
        return RekordboxAnlzWriter.writeDat("/a.mp3", beats, hot, null, 120.0, m) to
            RekordboxAnlzWriter.writeExt("/a.mp3", hot, null, 120.0, m)
    }

    @Test
    fun memoryCuesAndLoop_roundTripThroughDatAndExt() {
        val (dat, ext) = write()

        val fromDat = RekordboxAnlz.parse(dat).cues.filter { it.hotCue == 0 }
        assertEquals(listOf(0.297, 54.387), fromDat.map { it.time })
        assertNull(fromDat[0].loopEnd)
        assertEquals(81.861, fromDat[1].loopEnd!!, 1e-9)

        val fromExt = RekordboxAnlz.parse(ext).cues
        // Hot cues are untouched by the memory list.
        assertEquals(listOf(1, 5), fromExt.filter { it.hotCue > 0 }.map { it.hotCue })
        val mem = fromExt.filter { it.hotCue == 0 }
        assertEquals(listOf(0.297, 54.387), mem.map { it.time })
        assertEquals(listOf("", "Break"), mem.map { it.comment })
        assertEquals(listOf(0, 5), mem.map { it.colourId })
        assertEquals(81.861, mem[1].loopEnd!!, 1e-9)

        // The streamed importer path agrees, and merging .DAT + .EXT keeps the
        // richer PCO2 copy of each memory point, once.
        val f = File.createTempFile("anlz", ".EXT")
        try {
            f.writeBytes(ext)
            val streamed = java.io.RandomAccessFile(f, "r").use { RekordboxAnlz.parseCues(it.channel) }
            assertEquals(fromExt, streamed)
            val merged = RekordboxAnlz.mergeCues(RekordboxAnlz.parse(dat).cues, streamed).filter { it.hotCue == 0 }
            assertEquals(2, merged.size)
            assertEquals("Break", merged[1].comment)
            assertEquals(5, merged[1].colourId)
        } finally {
            f.delete()
        }
    }

    @Test
    fun memoryList_bytesAsRekordboxWritesThem() {
        val (dat, ext) = write()

        // .DAT: the second PCOB is the memory list (type 0).
        val p = tag(dat, "PCOB", 1)
        assertEquals(0, u4(dat, p + 12))                 // list type: memory
        assertEquals(2, u2(dat, p + 18))                 // entries
        assertEquals(1, u4(dat, p + 20))                 // header word: memory cues (loops not counted)
        val e0 = p + 0x18
        val e1 = e0 + 0x38
        assertEquals(0, u4(dat, e0 + 12))                // hot_cue 0
        assertEquals(0xffff, u2(dat, e0 + 24))           // previous: none
        assertEquals(1, u2(dat, e0 + 26))                // next: entry 1
        assertEquals(0, u2(dat, e1 + 24))
        assertEquals(0xffff, u2(dat, e1 + 26))
        assertEquals(1, dat[e0 + 28].toInt())            // a cue
        assertEquals(-1, u4(dat, e0 + 36))               // no loop end
        assertEquals(2, dat[e1 + 28].toInt())            // a loop
        assertEquals(54387, u4(dat, e1 + 32))
        assertEquals(81861, u4(dat, e1 + 36))

        // .EXT: the second PCO2 is the memory list, the loop with colour and beats.
        val q = tag(ext, "PCO2", 1)
        assertEquals(0, u4(ext, q + 12))
        assertEquals(2, u2(ext, q + 16))
        val first = q + 0x14
        val loop = first + u4(ext, first + 8)
        assertEquals(2, ext[loop + 16].toInt())
        assertEquals(81861, u4(ext, loop + 24))
        assertEquals(5, ext[loop + 28].toInt())          // colour id
        assertEquals(64, u2(ext, loop + 36))             // loop numerator
        assertEquals(1, u2(ext, loop + 38))              // loop denominator
        // An empty memory list still carries 0xffffffff, as before.
        val empty = RekordboxAnlzWriter.writeDat("/a.mp3", emptyList())
        assertEquals(-1, u4(empty, tag(empty, "PCOB", 1) + 20))
    }

    @Test
    fun loopBeats_wholeAndFractional() {
        assertEquals(4 to 1, RekordboxAnlzWriter.loopBeats(2.0, 120.0))
        assertEquals(1 to 2, RekordboxAnlzWriter.loopBeats(0.25, 120.0))
        assertEquals(0 to 0, RekordboxAnlzWriter.loopBeats(1.3, 120.0))
        assertEquals(0 to 0, RekordboxAnlzWriter.loopBeats(2.0, 0.0))
    }

    @Test
    fun memoryPoint_sameAsMatchesTimeAndKind() {
        val cue = MemoryPoint(time = 10.0)
        assertTrue(cue.sameAs(MemoryPoint(time = 10.001)))
        assertTrue(!cue.sameAs(MemoryPoint(time = 10.0, loopEnd = 12.0)))
        assertTrue(!cue.sameAs(MemoryPoint(time = 10.01)))
        assertTrue(MemoryPoint(time = 1.0, loopEnd = 2.0).sameAs(MemoryPoint(time = 1.0, loopEnd = 2.0005)))
    }
}
