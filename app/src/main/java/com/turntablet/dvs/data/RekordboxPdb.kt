package com.turntablet.dvs.data

/**
 * Reader for rekordbox's `export.pdb`, the database on the root of a
 * rekordbox-formatted USB stick (`/PIONEER/rekordbox/export.pdb`).
 *
 * The format is Pioneer's own "DeviceSQL" page store, not SQLite, so it has
 * to be walked by hand. Layout follows the reverse-engineered specification
 * maintained by Deep Symmetry (crate-digger, `rekordbox_pdb.ksy`).
 *
 * Everything here is little-endian. The analysis files pointed at by
 * [PdbTrack.analyzePath] are big-endian instead - see [RekordboxAnlz].
 *
 * Nothing in this file trusts the input: a stick prepared by another
 * program, or a half-finished export, should yield fewer tracks rather than
 * an exception, so every read is bounds-checked.
 */
object RekordboxPdb {

    /** Where rekordbox always puts the database on a prepared stick. */
    const val DB_PATH = "PIONEER/rekordbox/export.pdb"

    data class PdbTrack(
        val id: Int,
        val title: String,
        val artist: String,
        val album: String,
        val genre: String,
        val key: String,
        /** Beats per minute. Stored by rekordbox as BPM x 100. */
        val bpm: Double,
        /** Whole seconds at normal speed. */
        val duration: Int,
        val sampleRate: Int,
        /** Absolute path on the stick, e.g. `/Contents/Artist/Album/x.mp3`. */
        val filePath: String,
        /** Path to the ANLZ file holding the beat grid and cues, or empty. */
        val analyzePath: String,
        /** The COMMENTS field; our tags are written here as `#words`. */
        val comment: String = "",
        /** Star rating 0-5. */
        val rating: Int = 0,
        /** rekordbox colour id 0-8. */
        val color: Int = 0,
        val label: String = "",
    )

    // Table type ids from the page_type enum.
    private const val T_TRACKS = 0
    private const val T_GENRES = 1
    private const val T_ARTISTS = 2
    private const val T_ALBUMS = 3
    private const val T_LABELS = 4
    private const val T_KEYS = 5
    private const val T_PLAYLIST_TREE = 7
    private const val T_PLAYLIST_ENTRIES = 8

    private const val HEADER_LEN = 0x28  // page header, heap starts here
    private const val GROUP_LEN = 0x24   // row index group, built from page end

    private fun u1(b: ByteArray, p: Int): Int =
        if (p < 0 || p >= b.size) 0 else b[p].toInt() and 0xff

    private fun u2(b: ByteArray, p: Int): Int =
        if (p < 0 || p + 1 >= b.size) 0 else u1(b, p) or (u1(b, p + 1) shl 8)

    private fun u4(b: ByteArray, p: Int): Int =
        if (p < 0 || p + 3 >= b.size) 0
        else u1(b, p) or (u1(b, p + 1) shl 8) or (u1(b, p + 2) shl 16) or (u1(b, p + 3) shl 24)

    /**
     * Decodes a `device_sql_string`. Three encodings share one byte of
     * discriminator: an odd first byte carries the length itself (doubled and
     * incremented), 0x40 introduces a long ASCII string and 0x90 a long
     * UTF-16LE one.
     */
    fun readString(b: ByteArray, pos: Int): String {
        if (pos < 0 || pos >= b.size) return ""
        val kind = u1(b, pos)
        return when {
            kind == 0x40 || kind == 0x90 -> {
                val len = u2(b, pos + 1)
                val n = len - 4
                if (n <= 0 || pos + 4 + n > b.size) {
                    ""
                } else {
                    val cs = if (kind == 0x90) Charsets.UTF_16LE else Charsets.US_ASCII
                    String(b, pos + 4, n, cs)
                }
            }
            (kind and 1) == 1 -> {
                val n = (kind shr 1) - 1
                if (n <= 0 || pos + 1 + n > b.size) "" else String(b, pos + 1, n, Charsets.US_ASCII)
            }
            else -> ""
        }.trimEnd('\u0000')
    }

    /**
     * Walks the page chain of one table, calling [onRow] with the absolute
     * offset of every row that the index marks as present.
     */
    internal fun forEachRow(
        b: ByteArray,
        lenPage: Int,
        firstPage: Int,
        lastPage: Int,
        onRow: (rowBase: Int) -> Unit,
    ) {
        var index = firstPage
        val seen = HashSet<Int>()
        while (index > 0 && seen.add(index)) {
            val pageStart = index.toLong() * lenPage
            if (pageStart < 0 || pageStart + lenPage > b.size) return
            val ps = pageStart.toInt()

            val nextPage = u4(b, ps + 0x0c)
            val pageFlags = u1(b, ps + 0x1b)
            val isDataPage = (pageFlags and 0x40) == 0

            if (isDataPage) {
                // num_row_offsets is 13 bits and num_rows 11 bits, packed
                // least-significant-bit first across the three bytes at 0x18.
                val packed = u1(b, ps + 0x18) or (u1(b, ps + 0x19) shl 8) or (u1(b, ps + 0x1a) shl 16)
                val numRowOffsets = packed and 0x1fff
                if (numRowOffsets > 0) {
                    val heapPos = ps + HEADER_LEN
                    val numGroups = (numRowOffsets - 1) / 16 + 1
                    for (g in 0 until numGroups) {
                        val base = ps + lenPage - g * GROUP_LEN
                        val present = u2(b, base - 4)
                        for (i in 0 until 16) {
                            val rowIndex = g * 16 + i
                            if (rowIndex >= numRowOffsets) break
                            if ((present shr i) and 1 == 0) continue
                            val rowBase = heapPos + u2(b, base - 6 - 2 * i)
                            if (rowBase in 0 until b.size) onRow(rowBase)
                        }
                    }
                }
            }

            if (index == lastPage) return
            index = nextPage
        }
    }

    /** Reads an id -> name table whose rows are `id` (u4) then the name. */
    private fun simpleNames(
        b: ByteArray,
        lenPage: Int,
        tables: Map<Int, Pair<Int, Int>>,
        type: Int,
        nameOffset: Int,
    ): Map<Int, String> {
        val out = HashMap<Int, String>()
        val t = tables[type] ?: return out
        forEachRow(b, lenPage, t.first, t.second) { row ->
            out[u4(b, row)] = readString(b, row + nameOffset)
        }
        return out
    }

    /**
     * Reads an artist- or album-style row, where the name is located by a
     * one-byte offset unless the subtype's 0x04 bit says a two-byte offset is
     * stored at [farOffset] instead.
     */
    private fun shiftedNames(
        b: ByteArray,
        lenPage: Int,
        tables: Map<Int, Pair<Int, Int>>,
        type: Int,
        idOffset: Int,
        nearOffset: Int,
        farOffset: Int,
    ): Map<Int, String> {
        val out = HashMap<Int, String>()
        val t = tables[type] ?: return out
        forEachRow(b, lenPage, t.first, t.second) { row ->
            val subtype = u2(b, row)
            val ofs = if (subtype and 0x04 == 0x04) u2(b, row + farOffset) else u1(b, row + nearOffset)
            out[u4(b, row + idOffset)] = readString(b, row + ofs)
        }
        return out
    }

    /** One node of the playlist tree: either a playlist or a folder. */
    data class PlaylistNode(
        val id: Int,
        val parentId: Int,
        val sortOrder: Int,
        val isFolder: Boolean,
        val name: String,
    )

    /** Reads the table pointers once, shared by the parse entry points. */
    private fun tablesOf(b: ByteArray): Pair<Int, Map<Int, Pair<Int, Int>>>? {
        if (b.size < 0x1c) return null
        val lenPage = u4(b, 4)
        val numTables = u4(b, 8)
        if (lenPage < HEADER_LEN + GROUP_LEN || lenPage > 1 shl 20) return null
        if (numTables <= 0 || numTables > 64) return null
        val tables = HashMap<Int, Pair<Int, Int>>()
        for (i in 0 until numTables) {
            val p = 0x1c + i * 16
            if (p + 16 > b.size) break
            tables[u4(b, p)] = Pair(u4(b, p + 8), u4(b, p + 12))
        }
        return Pair(lenPage, tables)
    }

    /** The playlist tree: `parent_id`, sort order, id, folder flag, name. */
    fun parsePlaylistTree(b: ByteArray): List<PlaylistNode> {
        val out = ArrayList<PlaylistNode>()
        val (lenPage, tables) = tablesOf(b) ?: return out
        val t = tables[T_PLAYLIST_TREE] ?: return out
        forEachRow(b, lenPage, t.first, t.second) { row ->
            out.add(
                PlaylistNode(
                    id = u4(b, row + 0x0c),
                    parentId = u4(b, row),
                    sortOrder = u4(b, row + 0x08),
                    isFolder = u4(b, row + 0x10) != 0,
                    name = readString(b, row + 0x14),
                ),
            )
        }
        return out.sortedBy { it.sortOrder }
    }

    /**
     * Playlist membership, as playlist id -> list of (position, track id).
     */
    fun parsePlaylistEntries(b: ByteArray): Map<Int, List<Pair<Int, Int>>> {
        val out = HashMap<Int, MutableList<Pair<Int, Int>>>()
        val (lenPage, tables) = tablesOf(b) ?: return out
        val t = tables[T_PLAYLIST_ENTRIES] ?: return out
        forEachRow(b, lenPage, t.first, t.second) { row ->
            val entryIndex = u4(b, row)
            val trackId = u4(b, row + 4)
            val playlistId = u4(b, row + 8)
            out.getOrPut(playlistId) { ArrayList() }.add(Pair(entryIndex, trackId))
        }
        return out
    }

    /**
     * Parses the whole database. Returns an empty list if [bytes] is not a
     * plausible pdb rather than throwing.
     */
    fun parse(bytes: ByteArray): List<PdbTrack> {
        if (bytes.size < 0x1c) return emptyList()
        val lenPage = u4(bytes, 4)
        val numTables = u4(bytes, 8)
        if (lenPage < HEADER_LEN + GROUP_LEN || lenPage > 1 shl 20) return emptyList()
        if (numTables <= 0 || numTables > 64) return emptyList()

        // type -> (firstPage, lastPage)
        val tables = HashMap<Int, Pair<Int, Int>>()
        for (i in 0 until numTables) {
            val p = 0x1c + i * 16
            if (p + 16 > bytes.size) break
            tables[u4(bytes, p)] = Pair(u4(bytes, p + 8), u4(bytes, p + 12))
        }

        val genres = simpleNames(bytes, lenPage, tables, T_GENRES, 4)
        val labels = simpleNames(bytes, lenPage, tables, T_LABELS, 4)
        // key_row carries the id twice before the name.
        val keys = simpleNames(bytes, lenPage, tables, T_KEYS, 8)
        val artists = shiftedNames(bytes, lenPage, tables, T_ARTISTS, 4, 0x09, 0x0a)
        val albums = shiftedNames(bytes, lenPage, tables, T_ALBUMS, 0x0c, 0x15, 0x16) // album_row.id per rekordbox_pdb.ksy

        val out = ArrayList<PdbTrack>()
        val t = tables[T_TRACKS] ?: return out
        forEachRow(bytes, lenPage, t.first, t.second) { row ->
            // String offsets are relative to the row, 21 of them from 0x5e.
            fun str(i: Int): String {
                if (i !in 0..20) return ""
                return readString(bytes, row + u2(bytes, row + 0x5e + i * 2))
            }
            val title = str(17)
            val path = str(20)
            if (title.isNotEmpty() || path.isNotEmpty()) {
                out.add(
                    PdbTrack(
                        id = u4(bytes, row + 0x48),
                        title = title,
                        artist = artists[u4(bytes, row + 0x44)] ?: "",
                        album = albums[u4(bytes, row + 0x40)] ?: "",
                        genre = genres[u4(bytes, row + 0x3c)] ?: "",
                        key = keys[u4(bytes, row + 0x20)] ?: "",
                        bpm = u4(bytes, row + 0x38) / 100.0,
                        duration = u2(bytes, row + 0x54),
                        sampleRate = u4(bytes, row + 0x08),
                        filePath = path,
                        analyzePath = str(14),
                        comment = str(16),
                        rating = u1(bytes, row + 0x59).coerceIn(0, 5),
                        color = u1(bytes, row + 0x58).coerceIn(0, 8),
                        label = labels[u4(bytes, row + 0x28)] ?: "",
                    ),
                )
            }
        }
        return out
    }
}
