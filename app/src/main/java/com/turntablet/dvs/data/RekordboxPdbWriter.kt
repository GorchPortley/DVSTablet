package com.turntablet.dvs.data

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Writer for rekordbox's `export.pdb`, the counterpart of [RekordboxPdb].
 *
 * Layout follows Deep Symmetry's analysis (`rekordbox_pdb.ksy`, the
 * "exports" page of djl-analysis) and, for the fields nobody has explained
 * yet, the constants that kimtore/rex writes and rekordbox accepts.
 *
 * The whole database is built in memory - a few hundred tracks is a few
 * hundred kilobytes - and handed back as one array so the caller can write
 * it to the stick in a single go, after every file it points at.
 *
 * Shape of the file:
 * - page 0: the file header and one pointer per table, for all twenty table
 *   types rekordbox writes (players are reported to reject a database with
 *   tables missing), empty or not;
 * - per table: an index page (flags 0x64, no rows), its data pages (flags
 *   0x24) and one reserved, zeroed page that the last data page links to and
 *   that the table pointer names as its `empty_candidate`.
 */
object RekordboxPdbWriter {

    data class Track(
        /** 1-based; players report it while playing. */
        val id: Int,
        val title: String,
        val artist: String = "",
        val album: String = "",
        val genre: String = "",
        val key: String = "",
        val label: String = "",
        val bpm: Double = 0.0,
        /** Whole seconds at normal speed. */
        val duration: Int = 0,
        val sampleRate: Int = 44100,
        /** kbit/s. */
        val bitrate: Int = 0,
        val fileSize: Long = 0,
        val fileType: Int = FILE_MP3,
        val sampleDepth: Int = 16,
        val year: Int = 0,
        /** Absolute path on the stick, e.g. `/Contents/Artist/Album/x.mp3`. */
        val filePath: String,
        /** `/PIONEER/USBANLZ/P.../.../ANLZ0000.DAT`, or empty. */
        val analyzePath: String = "",
        /** `YYYY-MM-DD`. */
        val dateAdded: String = "",
        /** Written to the COMMENTS field; our tags. */
        val comment: String = "",
        /** Star rating 0-5; our energy. */
        val rating: Int = 0,
        /** rekordbox colour id 0-8. */
        val color: Int = 0,
    )

    data class Playlist(
        val id: Int,
        val name: String,
        /** Track ids in play order. */
        val trackIds: List<Int>,
        val parentId: Int = 0,
        val isFolder: Boolean = false,
    )

    // track_row.file_type values.
    const val FILE_MP3 = 0x01
    const val FILE_M4A = 0x04
    const val FILE_FLAC = 0x05
    const val FILE_WAV = 0x0b
    const val FILE_AIFF = 0x0c

    const val PAGE = 4096
    private const val HEADER_LEN = 0x28
    private const val GROUP_LEN = 0x24
    private const val NUM_TABLE_TYPES = 20

    private const val T_TRACKS = 0
    private const val T_GENRES = 1
    private const val T_ARTISTS = 2
    private const val T_ALBUMS = 3
    private const val T_LABELS = 4
    private const val T_KEYS = 5
    private const val T_COLORS = 6
    private const val T_PLAYLIST_TREE = 7
    private const val T_PLAYLIST_ENTRIES = 8
    private const val T_COLUMNS = 16

    /** The eight colour labels a fresh rekordbox export carries. */
    private val COLORS = listOf("Pink", "Red", "Orange", "Yellow", "Green", "Aqua", "Blue", "Purple")

    /** The browse columns of a fresh rekordbox export: id, unknown, name. */
    private val COLUMNS = listOf(
        0x80 to "GENRE", 0x81 to "ARTIST", 0x82 to "ALBUM", 0x83 to "TRACK", 0x85 to "BPM",
        0x86 to "RATING", 0x87 to "YEAR", 0x88 to "REMIXER", 0x89 to "LABEL",
        0x8a to "ORIGINAL ARTIST", 0x8b to "KEY", 0x8d to "CUE", 0x8e to "COLOR", 0x92 to "TIME",
        0x93 to "BITRATE", 0x94 to "FILE NAME", 0x84 to "PLAYLIST", 0x98 to "HOT CUE BANK",
        0x95 to "HISTORY", 0x91 to "SEARCH", 0x96 to "COMMENTS", 0x8c to "DATE ADDED",
        0x97 to "DJ PLAY COUNT", 0x90 to "FOLDER", 0xa1 to "DEFAULT", 0xa2 to "ALPHABET",
        0xaa to "MATCHING",
    )

    /** Maps the file extension to a track_row file type, or 0 if players cannot play it. */
    fun fileTypeOf(ext: String): Int = when (ext.lowercase()) {
        "mp3" -> FILE_MP3
        "m4a", "aac", "mp4" -> FILE_M4A
        "flac" -> FILE_FLAC
        "wav" -> FILE_WAV
        "aif", "aiff" -> FILE_AIFF
        else -> 0
    }

    // ---- DeviceSQL strings ------------------------------------------------

    /**
     * Encodes a `device_sql_string`: short ASCII up to 126 bytes, long ASCII
     * beyond that, UTF-16LE for anything that is not plain ASCII.
     */
    fun encodeString(s: String): ByteArray {
        val ascii = s.all { it.code < 0x80 }
        return when {
            ascii && s.length <= 126 -> {
                val out = ByteArray(1 + s.length)
                out[0] = (((s.length + 1) shl 1) or 1).toByte()
                s.toByteArray(Charsets.US_ASCII).copyInto(out, 1)
                out
            }
            else -> {
                val text = if (ascii) s.toByteArray(Charsets.US_ASCII) else s.toByteArray(Charsets.UTF_16LE)
                val len = 4 + text.size
                val out = ByteArray(len)
                out[0] = (if (ascii) 0x40 else 0x90).toByte()
                out[1] = len.toByte()
                out[2] = (len shr 8).toByte()
                text.copyInto(out, 4)
                out
            }
        }
    }

    private class Row(size: Int) {
        val bb: ByteBuffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
    }

    /** A row with a fixed part of [fixed] bytes, then the given strings. */
    private fun rowWithStrings(fixed: ByteArray, strings: List<ByteArray>): ByteArray {
        val out = ByteArray(fixed.size + strings.sumOf { it.size })
        fixed.copyInto(out)
        var p = fixed.size
        for (s in strings) { s.copyInto(out, p); p += s.size }
        return out
    }

    // ---- rows ---------------------------------------------------------------

    private fun trackRow(t: Track, ids: Ids): ByteArray {
        val strings = arrayOfNulls<String>(21).also { it.fill("") }
        strings[2] = "1"
        strings[3] = "1"
        strings[7] = "ON"                 // autoload hot cues
        strings[10] = t.dateAdded
        strings[14] = t.analyzePath
        strings[15] = if (t.analyzePath.isEmpty()) "" else t.dateAdded
        strings[16] = t.comment
        strings[17] = t.title
        strings[19] = t.filePath.substringAfterLast('/')
        strings[20] = t.filePath
        val enc = strings.map { encodeString(it!!) }

        val fixedLen = 0x5e + 21 * 2
        val r = Row(fixedLen).bb
        r.putShort(0x00, 0x24)
        // 0x02 index_shift is patched in when the row is placed on a page.
        r.putInt(0x04, 0xC0700)
        r.putInt(0x08, t.sampleRate)
        r.putInt(0x0c, 0)                 // composer
        r.putInt(0x10, t.fileSize.coerceIn(0, 0xffffffffL).toInt())
        r.putInt(0x14, 0)
        r.putShort(0x18, 0x758a.toShort())
        r.putShort(0x1a, 0x57a2)
        r.putInt(0x1c, 0)                 // artwork
        r.putInt(0x20, ids.keys[t.key] ?: 0)
        r.putInt(0x24, 0)                 // original artist
        r.putInt(0x28, ids.labels[t.label] ?: 0)
        r.putInt(0x2c, 0)                 // remixer
        r.putInt(0x30, t.bitrate)
        r.putInt(0x34, 0)                 // track number
        r.putInt(0x38, Math.round(t.bpm * 100).toInt().coerceAtLeast(0))
        r.putInt(0x3c, ids.genres[t.genre] ?: 0)
        r.putInt(0x40, ids.albums[t.album] ?: 0)
        r.putInt(0x44, ids.artists[t.artist] ?: 0)
        r.putInt(0x48, t.id)
        r.putShort(0x4c, 0)               // disc
        r.putShort(0x4e, 0)               // play count
        r.putShort(0x50, t.year.toShort())
        r.putShort(0x52, t.sampleDepth.toShort())
        r.putShort(0x54, t.duration.coerceIn(0, 0xffff).toShort())
        r.putShort(0x56, 0x29)
        r.put(0x58, t.color.coerceIn(0, 8).toByte()) // colour
        r.put(0x59, t.rating.coerceIn(0, 5).toByte()) // rating
        r.putShort(0x5a, t.fileType.toShort())
        r.putShort(0x5c, 3)
        var ofs = fixedLen
        for (i in 0 until 21) {
            r.putShort(0x5e + i * 2, ofs.toShort())
            ofs += enc[i].size
        }
        return rowWithStrings(r.array(), enc)
    }

    private fun artistRow(id: Int, name: String): ByteArray {
        val r = Row(0x0a).bb
        r.putShort(0, 0x60)
        r.putInt(4, id)
        r.put(8, 0x03)
        r.put(9, 0x0a)
        return rowWithStrings(r.array(), listOf(encodeString(name)))
    }

    private fun albumRow(id: Int, artistId: Int, name: String): ByteArray {
        val r = Row(0x16).bb
        r.putShort(0, 0x80)
        r.putInt(0x08, artistId)
        r.putInt(0x0c, id)
        r.put(0x14, 0x03)
        r.put(0x15, 0x16)
        return rowWithStrings(r.array(), listOf(encodeString(name)))
    }

    /** genre_row and label_row: id then the name. */
    private fun idNameRow(id: Int, name: String): ByteArray {
        val r = Row(4).bb
        r.putInt(0, id)
        return rowWithStrings(r.array(), listOf(encodeString(name)))
    }

    private fun keyRow(id: Int, name: String): ByteArray {
        val r = Row(8).bb
        r.putInt(0, id)
        r.putInt(4, id)
        return rowWithStrings(r.array(), listOf(encodeString(name)))
    }

    private fun colorRow(id: Int, name: String): ByteArray {
        val r = Row(8).bb
        r.put(4, id.toByte())
        r.putShort(5, id.toShort())
        return rowWithStrings(r.array(), listOf(encodeString(name)))
    }

    private fun columnRow(id: Int, unknown: Int, name: String): ByteArray {
        val r = Row(4).bb
        r.putShort(0, id.toShort())
        r.putShort(2, unknown.toShort())
        // rekordbox wraps these names in U+FFFA / U+FFFB, which forces UTF-16.
        return rowWithStrings(r.array(), listOf(encodeString("￺$name￻")))
    }

    private fun playlistTreeRow(p: Playlist, sortOrder: Int): ByteArray {
        val r = Row(0x14).bb
        r.putInt(0x00, p.parentId)
        r.putInt(0x08, sortOrder)
        r.putInt(0x0c, p.id)
        r.putInt(0x10, if (p.isFolder) 1 else 0)
        return rowWithStrings(r.array(), listOf(encodeString(p.name)))
    }

    private fun playlistEntryRow(entryIndex: Int, trackId: Int, playlistId: Int): ByteArray {
        val r = Row(12).bb
        r.putInt(0, entryIndex)
        r.putInt(4, trackId)
        r.putInt(8, playlistId)
        return r.array()
    }

    /** Name -> id for every lookup table, in order of first appearance. */
    private class Ids(tracks: List<Track>) {
        val artists = LinkedHashMap<String, Int>()
        val albums = LinkedHashMap<String, Int>()
        val albumArtist = HashMap<String, Int>()
        val genres = LinkedHashMap<String, Int>()
        val keys = LinkedHashMap<String, Int>()
        val labels = LinkedHashMap<String, Int>()

        init {
            fun add(m: MutableMap<String, Int>, name: String) {
                if (name.isNotBlank() && name !in m) m[name] = m.size + 1
            }
            for (t in tracks) {
                add(artists, t.artist)
                add(genres, t.genre)
                add(keys, t.key)
                add(labels, t.label)
                if (t.album.isNotBlank() && t.album !in albums) {
                    albums[t.album] = albums.size + 1
                    albumArtist[t.album] = artists[t.artist] ?: 0
                }
            }
        }
    }

    // ---- pages --------------------------------------------------------------

    /** Tables whose rows carry an `index_shift` at offset 2. */
    private fun hasIndexShift(type: Int) = type == T_TRACKS || type == T_ARTISTS || type == T_ALBUMS

    /** Splits [rows] into pages; each inner list is one page's rows. */
    private fun paginate(rows: List<ByteArray>): List<List<ByteArray>> {
        val pages = ArrayList<List<ByteArray>>()
        var cur = ArrayList<ByteArray>()
        var used = 0
        for (row in rows) {
            val size = (row.size + 3) and 3.inv()
            require(HEADER_LEN + size + GROUP_LEN <= PAGE) { "row of ${row.size} bytes does not fit a page" }
            val groups = (cur.size + 1 + 15) / 16
            if (cur.isNotEmpty() && HEADER_LEN + used + size + groups * GROUP_LEN > PAGE) {
                pages.add(cur)
                cur = ArrayList()
                used = 0
            }
            cur.add(row)
            used += size
        }
        if (cur.isNotEmpty()) pages.add(cur)
        return pages
    }

    private fun le(b: ByteArray, pos: Int, width: Int, v: Int) {
        for (i in 0 until width) b[pos + i] = (v ushr (8 * i)).toByte()
    }

    private fun writeIndexPage(b: ByteArray, index: Int, type: Int, next: Int, firstData: Int?) {
        val ps = index * PAGE
        le(b, ps + 0x04, 4, index)
        le(b, ps + 0x08, 4, type)
        le(b, ps + 0x0c, 4, next)
        le(b, ps + 0x10, 4, 1)
        b[ps + 0x1b] = 0x64
        le(b, ps + 0x20, 2, 0x1fff)
        le(b, ps + 0x22, 2, 0x1fff)
        le(b, ps + 0x24, 2, 0x03ec)
        le(b, ps + 0x26, 2, 0)
        le(b, ps + 0x28, 4, index)
        le(b, ps + 0x2c, 4, firstData ?: 0x03ffffff)
        le(b, ps + 0x30, 4, 0x03ffffff)
        le(b, ps + 0x34, 4, 0)
        le(b, ps + 0x38, 2, 0)
        le(b, ps + 0x3a, 2, 0x1fff)
        // 0x3ec (1004) empty index entries, then 20 zero bytes to the page end.
        for (i in 0 until 0x3ec) le(b, ps + 0x3c + i * 4, 4, 0x1ffffff8)
    }

    private fun writeDataPage(b: ByteArray, index: Int, type: Int, next: Int, seq: Int, rows: List<ByteArray>) {
        val ps = index * PAGE
        val n = rows.size
        var off = 0
        val groups = (n + 15) / 16
        for ((i, row) in rows.withIndex()) {
            row.copyInto(b, ps + HEADER_LEN + off)
            if (hasIndexShift(type)) le(b, ps + HEADER_LEN + off + 2, 2, i * 0x20)
            val base = ps + PAGE - (i / 16) * GROUP_LEN
            le(b, base - 6 - 2 * (i % 16), 2, off)
            off += (row.size + 3) and 3.inv()
        }
        for (g in 0 until groups) {
            val inGroup = minOf(16, n - g * 16)
            val mask = if (inGroup == 16) 0xffff else (1 shl inGroup) - 1
            val base = ps + PAGE - g * GROUP_LEN
            le(b, base - 4, 2, mask)   // present
            le(b, base - 2, 2, mask)   // touched by the last transaction
        }
        le(b, ps + 0x04, 4, index)
        le(b, ps + 0x08, 4, type)
        le(b, ps + 0x0c, 4, next)
        le(b, ps + 0x10, 4, seq)
        le(b, ps + 0x18, 3, n or (n shl 13))
        b[ps + 0x1b] = 0x24
        le(b, ps + 0x1c, 2, PAGE - HEADER_LEN - groups * GROUP_LEN - off)
        le(b, ps + 0x1e, 2, off)
        le(b, ps + 0x20, 2, n)       // rows touched by the last transaction: all of them
        le(b, ps + 0x22, 2, 0)       // ... starting at the first
    }

    /** Builds the whole `export.pdb`. */
    fun write(tracks: List<Track>, playlists: List<Playlist>): ByteArray {
        val ids = Ids(tracks)
        val rowsByType = HashMap<Int, List<ByteArray>>()
        rowsByType[T_TRACKS] = tracks.map { trackRow(it, ids) }
        rowsByType[T_GENRES] = ids.genres.map { (n, id) -> idNameRow(id, n) }
        rowsByType[T_ARTISTS] = ids.artists.map { (n, id) -> artistRow(id, n) }
        rowsByType[T_ALBUMS] = ids.albums.map { (n, id) -> albumRow(id, ids.albumArtist[n] ?: 0, n) }
        rowsByType[T_LABELS] = ids.labels.map { (n, id) -> idNameRow(id, n) }
        rowsByType[T_KEYS] = ids.keys.map { (n, id) -> keyRow(id, n) }
        rowsByType[T_COLORS] = COLORS.mapIndexed { i, n -> colorRow(i + 1, n) }
        rowsByType[T_PLAYLIST_TREE] = playlists.mapIndexed { i, p -> playlistTreeRow(p, i) }
        rowsByType[T_PLAYLIST_ENTRIES] = playlists.flatMap { p ->
            p.trackIds.mapIndexed { i, tid -> playlistEntryRow(i + 1, tid, p.id) }
        }
        rowsByType[T_COLUMNS] = COLUMNS.mapIndexed { i, (u, n) -> columnRow(i + 1, u, n) }

        // Lay out page numbers first so every next_page link is known.
        data class Layout(val type: Int, val indexPage: Int, val dataPages: List<Int>, val empty: Int, val pages: List<List<ByteArray>>)
        val layouts = ArrayList<Layout>()
        var next = 1
        for (type in 0 until NUM_TABLE_TYPES) {
            val pages = paginate(rowsByType[type] ?: emptyList())
            val indexPage = next++
            val data = pages.map { next++ }
            val empty = next++
            layouts.add(Layout(type, indexPage, data, empty, pages))
        }

        val b = ByteArray(next * PAGE)
        var seq = 1
        for (l in layouts) {
            writeIndexPage(b, l.indexPage, l.type, l.dataPages.firstOrNull() ?: l.empty, l.dataPages.firstOrNull())
            for ((i, page) in l.dataPages.withIndex()) {
                val nextPage = if (i + 1 < l.dataPages.size) l.dataPages[i + 1] else l.empty
                writeDataPage(b, page, l.type, nextPage, ++seq, l.pages[i])
            }
        }

        le(b, 0x04, 4, PAGE)
        le(b, 0x08, 4, NUM_TABLE_TYPES)
        le(b, 0x0c, 4, next)          // next unused page: past the end of the file
        le(b, 0x10, 4, 5)
        le(b, 0x14, 4, seq + 1)
        for ((slot, l) in layouts.withIndex()) {
            val p = 0x1c + slot * 16
            le(b, p, 4, l.type)
            le(b, p + 4, 4, l.empty)
            le(b, p + 8, 4, l.indexPage)
            le(b, p + 12, 4, l.dataPages.lastOrNull() ?: l.indexPage)
        }
        return b
    }
}
