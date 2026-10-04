package com.turntablet.dvs.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Exercises the export.pdb page walker and string decoder on hand-built
 * byte arrays. Everything in export.pdb is little-endian (the ANLZ files are
 * the big-endian ones).
 */
class RekordboxPdbTest {

    private companion object {
        const val PAGE = 4096
        const val HEADER_LEN = 0x28  // page header; the row heap starts here
        const val GROUP_LEN = 0x24   // one row index group, built from the page end
    }

    // ---- DeviceSQL strings ----------------------------------------------

    /** Short ASCII: odd kind byte, length = (kind >> 1) - 1, text follows. */
    private fun shortAscii(s: String): ByteArray {
        val kind = (s.length + 1) * 2 + 1
        return byteArrayOf(kind.toByte()) + s.toByteArray(Charsets.US_ASCII)
    }

    /** Long form: kind, u2 length (including the 4 header bytes), pad, text. */
    private fun longString(kind: Int, text: ByteArray): ByteArray {
        val len = 4 + text.size
        return byteArrayOf(kind.toByte(), len.toByte(), (len shr 8).toByte(), 0) + text
    }

    private fun longAscii(s: String) = longString(0x40, s.toByteArray(Charsets.US_ASCII))
    private fun utf16(s: String) = longString(0x90, s.toByteArray(Charsets.UTF_16LE))

    @Test
    fun readString_shortAscii() {
        // 0x0b = 11: (11 >> 1) - 1 = 4 characters.
        val b = byteArrayOf(0x0b, 'T'.code.toByte(), 'e'.code.toByte(), 's'.code.toByte(), 't'.code.toByte())
        assertEquals("Test", RekordboxPdb.readString(b, 0))
        assertEquals("Hello", RekordboxPdb.readString(shortAscii("Hello"), 0))
    }

    @Test
    fun readString_longAscii() {
        val long = "A".repeat(200)  // too long for the one-byte form
        assertEquals(long, RekordboxPdb.readString(longAscii(long), 0))
        assertEquals("Warehouse Project", RekordboxPdb.readString(longAscii("Warehouse Project"), 0))
    }

    @Test
    fun readString_utf16Le() {
        assertEquals("Café", RekordboxPdb.readString(utf16("Café"), 0))
        assertEquals("テスト", RekordboxPdb.readString(utf16("テスト"), 0))
    }

    @Test
    fun readString_readsFromAnOffset_andTrimsTrailingNuls() {
        // Long strings can carry a terminating NUL inside their length.
        val short = shortAscii("Pad")
        val b = ByteArray(5) + short + longAscii("Ascii\u0000") + utf16("End\u0000")
        assertEquals("Pad", RekordboxPdb.readString(b, 5))
        val ascii = 5 + short.size
        assertEquals("Ascii", RekordboxPdb.readString(b, ascii))
        assertEquals("End", RekordboxPdb.readString(b, ascii + longAscii("Ascii\u0000").size))
    }

    @Test
    fun readString_badInputGivesEmptyString() {
        val s = shortAscii("Hello")
        assertEquals("", RekordboxPdb.readString(s, -1))
        assertEquals("", RekordboxPdb.readString(s, s.size))            // past the end
        assertEquals("", RekordboxPdb.readString(s.copyOf(3), 0))        // text cut short
        assertEquals("", RekordboxPdb.readString(longAscii("Hello").copyOf(6), 0))
        assertEquals("", RekordboxPdb.readString(utf16("Hello").copyOf(8), 0))
        assertEquals("", RekordboxPdb.readString(byteArrayOf(0x01), 0))  // odd, but zero length
        assertEquals("", RekordboxPdb.readString(byteArrayOf(0x24, 1, 2, 3), 0))  // even, unknown kind
        assertEquals("", RekordboxPdb.readString(byteArrayOf(0x40, 0x04, 0x00, 0x00), 0))  // zero-length long
    }

    // ---- page layout ----------------------------------------------------

    /** A pdb image: page 0 is the file header, data pages follow. */
    private class Pdb(pageCount: Int) {
        val b = ByteArray(PAGE * pageCount)

        private fun le(pos: Int, width: Int, v: Int) {
            for (i in 0 until width) b[pos + i] = (v ushr (8 * i)).toByte()
        }

        fun fileHeader(numTables: Int) {
            le(4, 4, PAGE)
            le(8, 4, numTables)
        }

        /** Table pointer number [slot]: type, empty candidate, first page, last page. */
        fun table(slot: Int, type: Int, first: Int, last: Int) {
            val p = 0x1c + slot * 16
            le(p, 4, type)
            le(p + 8, 4, first)
            le(p + 12, 4, last)
        }

        /**
         * Writes a page header and row index. [packed] is the raw 24-bit value
         * at 0x18..0x1a (num_row_offsets in bits 0-12, num_rows in 13-23);
         * [rowAt] maps row index -> offset into the heap, and marks that row
         * present.
         */
        fun page(index: Int, next: Int, packed: Int, flags: Int, rowAt: Map<Int, Int>) {
            val ps = index * PAGE
            le(ps + 0x0c, 4, next)
            le(ps + 0x18, 3, packed)
            b[ps + 0x1b] = flags.toByte()
            for ((rowIndex, heapOffset) in rowAt) {
                val g = rowIndex / 16
                val i = rowIndex % 16
                val base = ps + PAGE - g * GROUP_LEN
                val present = (b[base - 4].toInt() and 0xff) or ((b[base - 3].toInt() and 0xff) shl 8)
                le(base - 4, 2, present or (1 shl i))
                le(base - 6 - 2 * i, 2, heapOffset)
            }
        }

        fun put(pos: Int, data: ByteArray) = data.copyInto(b, pos)

        /**
         * A normal data page holding [rows] back to back in the heap, with the
         * header fields filled in the way rekordbox does.
         */
        fun rows(index: Int, next: Int, rows: List<ByteArray>): List<Int> {
            val offsets = HashMap<Int, Int>()
            val bases = ArrayList<Int>()
            var off = 0
            for ((i, r) in rows.withIndex()) {
                offsets[i] = off
                put(index * PAGE + HEADER_LEN + off, r)
                bases.add(index * PAGE + HEADER_LEN + off)
                off += (r.size + 3) and 3.inv()
            }
            page(index, next, rows.size or (rows.size shl 13), 0, offsets)
            return bases
        }
    }

    private fun collectRows(pdb: Pdb, first: Int, last: Int): List<Int> {
        val seen = ArrayList<Int>()
        RekordboxPdb.forEachRow(pdb.b, PAGE, first, last) { seen.add(it) }
        return seen
    }

    @Test
    fun pageHeader_elevenBitRowCountDoesNotLeakIntoThe13BitOffsetCount() {
        // Bytes 0x18..0x1a = 11 E0 FF: num_row_offsets = 0x11 = 17 (bits 0-12),
        // num_rows = 0x7ff = 2047 (bits 13-23). Reading two 16-bit fields, or
        // forgetting the 13-bit mask, would turn 17 into 0xe011 or more.
        val pdb = Pdb(2)
        pdb.page(1, 0, 0xFFE011, 0, mapOf(0 to 0x00, 2 to 0x20, 16 to 0x40, 17 to 0x60))
        val heap = PAGE + HEADER_LEN
        // Row index 16 is in the second group; the walk is group by group,
        // lowest slot first. Row 17 has its present bit but is past the 17
        // offsets, so it is ignored.
        assertEquals(listOf(heap + 0x00, heap + 0x20, heap + 0x40), collectRows(pdb, 1, 1))
    }

    @Test
    fun pageHeader_offsetCountSpillsIntoTheSecondByte() {
        // Bytes 0x18..0x1a = 20 01 00: num_row_offsets = 0x120 = 288, which
        // needs bit 0 of byte 0x19. That is 18 groups of 16.
        val pdb = Pdb(2)
        pdb.page(1, 0, 0x000120, 0, mapOf(0 to 0x00, 287 to 0x10))
        val heap = PAGE + HEADER_LEN
        assertEquals(listOf(heap + 0x00, heap + 0x10), collectRows(pdb, 1, 1))
    }

    @Test
    fun pageHeader_rowsNotMarkedPresentAreSkipped() {
        val pdb = Pdb(2)
        // Four offsets in the table, but only rows 0 and 3 have their present bit.
        pdb.page(1, 0, 0x000004, 0, mapOf(0 to 0x00, 3 to 0x18))
        val heap = PAGE + HEADER_LEN
        pdb.b[PAGE + PAGE - 6 - 2 * 1] = 0x44  // a stale offset in slot 1, bit not set
        assertEquals(listOf(heap + 0x00, heap + 0x18), collectRows(pdb, 1, 1))
    }

    @Test
    fun pageHeader_zeroOffsetsMeansNoRows() {
        val pdb = Pdb(2)
        pdb.page(1, 0, 0xFFE000, 0, mapOf(0 to 0x00))  // num_rows set, offsets 0
        assertTrue(collectRows(pdb, 1, 1).isEmpty())
    }

    @Test
    fun pageHeader_flagBit0x40MarksAPageThatHoldsNoRows() {
        val pdb = Pdb(2)
        pdb.page(1, 0, 0x000011, 0x40, mapOf(0 to 0x00, 2 to 0x20))
        assertTrue(collectRows(pdb, 1, 1).isEmpty())
    }

    @Test
    fun pageChain_followsNextPageUntilTheLastPage() {
        val pdb = Pdb(4)
        val a = pdb.rows(1, 2, listOf(ByteArray(8), ByteArray(8)))
        val b = pdb.rows(2, 3, listOf(ByteArray(8)))
        val c = pdb.rows(3, 0, listOf(ByteArray(8)))
        assertEquals(a + b + c, collectRows(pdb, 1, 3))
        // The table's last page ends the walk even though page 2 links on.
        assertEquals(a + b, collectRows(pdb, 1, 2))
        assertEquals(b, collectRows(pdb, 2, 2))
    }

    @Test(timeout = 5000)
    fun pageChain_aCycleOrAnOutOfRangePageEndsTheWalk() {
        val pdb = Pdb(3)
        val a = pdb.rows(1, 2, listOf(ByteArray(8)))
        val b = pdb.rows(2, 1, listOf(ByteArray(8)))  // links back to page 1
        // lastPage 9 is never reached; the repeat of page 1 stops it.
        assertEquals(a + b, collectRows(pdb, 1, 9))
        // A first page beyond the file yields nothing and does not throw.
        assertTrue(collectRows(pdb, 50, 50).isEmpty())
    }

    // ---- whole-file parsing ---------------------------------------------

    private fun le(size: Int, fill: ByteBuffer.() -> Unit): ByteArray {
        val bb = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        bb.fill()
        return bb.array()
    }

    @Test
    fun playlistTree_readsRowsSortsByOrderAndDecodesNames() {
        val pdb = Pdb(2)
        pdb.fileHeader(1)
        pdb.table(0, 7, 1, 1)  // page_type 7 = playlist tree

        // parent_id @0, sort_order @8, id @0x0c, is_folder @0x10, name @0x14.
        fun node(id: Int, parent: Int, order: Int, folder: Boolean, name: ByteArray): ByteArray =
            le(0x14 + name.size) {
                putInt(0, parent)
                putInt(8, order)
                putInt(0x0c, id)
                putInt(0x10, if (folder) 1 else 0)
                position(0x14)
                put(name)
            }
        pdb.rows(
            1, 0,
            listOf(
                node(id = 1, parent = 0, order = 2, folder = true, name = shortAscii("Sets")),
                node(id = 2, parent = 1, order = 1, folder = false, name = utf16("Café")),
            ),
        )

        val tree = RekordboxPdb.parsePlaylistTree(pdb.b)
        assertEquals(
            listOf(
                RekordboxPdb.PlaylistNode(id = 2, parentId = 1, sortOrder = 1, isFolder = false, name = "Café"),
                RekordboxPdb.PlaylistNode(id = 1, parentId = 0, sortOrder = 2, isFolder = true, name = "Sets"),
            ),
            tree,
        )
    }

    @Test
    fun parse_joinsTracksToTheirArtistAlbumGenreAndKey() {
        val pdb = Pdb(6)
        pdb.fileHeader(5)
        pdb.table(0, 0, 1, 1)  // tracks
        pdb.table(1, 1, 2, 2)  // genres
        pdb.table(2, 2, 3, 3)  // artists
        pdb.table(3, 3, 4, 4)  // albums
        pdb.table(4, 5, 5, 5)  // keys

        pdb.rows(  // genre_row: id @0, name @4
            2, 0,
            listOf(le(4 + 6) { putInt(0, 9); position(4); put(shortAscii("Funk")) }),
        )
        pdb.rows(  // artist_row: subtype @0, id @4, one-byte name offset @9, name @0x0a
            3, 0,
            listOf(
                le(0x0a + 12) {
                    putShort(0, 0x60)
                    putInt(4, 7)
                    put(9, 0x0a)
                    position(0x0a)
                    put(shortAscii("Parliament"))
                },
            ),
        )
        pdb.rows(  // album_row: artist_id @8 (decoy), id @0x0c, near name offset @0x15, name @0x16
            4, 0,
            listOf(
                le(0x16 + 16) {
                    putShort(0, 0x80)
                    putInt(8, 77)
                    putInt(0x0c, 5)
                    put(0x15, 0x16)
                    position(0x16)
                    put(shortAscii("Mothership"))
                },
            ),
        )
        pdb.rows(  // key_row: id @0, id again @4, name @8
            5, 0,
            listOf(le(8 + 4) { putInt(0, 3); putInt(4, 3); position(8); put(shortAscii("Am")) }),
        )

        // track_row: sample rate @8, key @0x20, bpm x100 @0x38, genre @0x3c,
        // album @0x40, artist @0x44, id @0x48, duration @0x54, then 21 u2
        // string offsets from 0x5e. Strings 14, 17 and 20 are used.
        val titleBytes = longAscii("Give Up the Funk")
        val pathBytes = utf16("/Contents/Funk/Give Up.mp3")
        val anlzBytes = shortAscii("/PIONEER/USBANLZ/P1/ANLZ0000.DAT")
        val strings = 0x88
        val track = le(strings + titleBytes.size + pathBytes.size + anlzBytes.size) {
            putShort(0, 0x24)
            putInt(0x08, 44100)
            putInt(0x20, 3)
            putInt(0x38, 11250)
            putInt(0x3c, 9)
            putInt(0x40, 5)
            putInt(0x44, 7)
            putInt(0x48, 42)
            putShort(0x54, 345)
            putShort(0x5e + 17 * 2, strings.toShort())
            putShort(0x5e + 20 * 2, (strings + titleBytes.size).toShort())
            putShort(0x5e + 14 * 2, (strings + titleBytes.size + pathBytes.size).toShort())
            position(strings)
            put(titleBytes); put(pathBytes); put(anlzBytes)
        }
        pdb.rows(1, 0, listOf(track))

        val tracks = RekordboxPdb.parse(pdb.b)
        assertEquals(1, tracks.size)
        val t = tracks[0]
        assertEquals(42, t.id)
        assertEquals("Give Up the Funk", t.title)
        assertEquals("Parliament", t.artist)
        // The album id lives at 0x0c in album_row; 0x08 is the artist id.
        assertEquals("Mothership", t.album)
        assertEquals("Funk", t.genre)
        assertEquals("Am", t.key)
        assertEquals(112.5, t.bpm, 1e-9)
        assertEquals(345, t.duration)
        assertEquals(44100, t.sampleRate)
        assertEquals("/Contents/Funk/Give Up.mp3", t.filePath)
        assertEquals("/PIONEER/USBANLZ/P1/ANLZ0000.DAT", t.analyzePath)
    }

    @Test
    fun parse_notAPdb_returnsEmptyRatherThanThrowing() {
        assertTrue(RekordboxPdb.parse(ByteArray(0)).isEmpty())
        assertTrue(RekordboxPdb.parse(ByteArray(0x1b)).isEmpty())
        assertTrue(RekordboxPdb.parse(ByteArray(PAGE)).isEmpty())            // zero page length
        assertTrue(RekordboxPdb.parse(ByteArray(64) { 0x7f }).isEmpty())     // absurd page length
        val pdb = Pdb(2)
        pdb.fileHeader(1)
        pdb.table(0, 0, 1, 1)  // a tracks table whose only page is blank
        assertTrue(RekordboxPdb.parse(pdb.b).isEmpty())
        assertTrue(RekordboxPdb.parsePlaylistTree(pdb.b).isEmpty())
        assertTrue(RekordboxPdb.parsePlaylistEntries(pdb.b).isEmpty())
    }
}
