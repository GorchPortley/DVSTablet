package com.turntablet.dvs.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class TrackEntry(
    val id: Long = 0,
    val uri: String,
    val key: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val genre: String = "",
    val duration: Double = 0.0,
    val rate: Int = 44100,
    val bpm: Double = 0.0,
    val firstBeat: Double = 0.0,
    val musicalKey: String = "",
    val peak: Double = 0.0,
    val analyzed: Boolean = false,
    val addedAt: Long = 0,
    /** Which imported folder or stick this came from; 0 if unknown. */
    val sourceId: Long = 0,
    /** Record label. Plex supplies it from the album; local files leave it blank. */
    val label: String = "",
    /** For a track that lives on a server: the path to fetch the file from. */
    val remote: String = "",
    /** Plain space-separated `#words`, kept as written to the CDJ comments field. */
    val tags: String = "",
    /** 0 = not set, 1-5. Maps onto the rekordbox star rating. */
    val energy: Int = 0,
    /** Hot cues set on this track; filled by [Library.browse] only, else 0. */
    val cueCount: Int = 0,
    /** Memory cues and saved loops (T-082); filled like [cueCount]. */
    val memoryCount: Int = 0,
) {
    val display: String get() = if (artist.isBlank()) title else "$artist - $title"

    /** True when the audio has to be fetched from a Plex server before it can be decoded. */
    val isPlex: Boolean get() = uri.startsWith("plex://")

    /**
     * True when the audio is not on the tablet unless a copy was kept: a Plex
     * track, or one imported from a rekordbox stick ([removable] holds those
     * sources' ids). Such a track can be KEPT OFFLINE (T-047, T-089).
     */
    fun offsite(removable: Set<Long>): Boolean = isPlex || sourceId in removable
}

/** Whitespace/comma separated words -> sorted, unique, lowercase `#word`s. */
fun normaliseTags(raw: String): String =
    raw.split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
        .map { if (it.startsWith("#")) it.lowercase() else "#" + it.lowercase() }
        .filter { it.length > 1 }.toSortedSet().joinToString(" ")

/** A `#tag` and how many tracks carry it (T-086). */
data class TagCount(val tag: String, val count: Int)

data class CuePoint(val index: Int, val position: Double, val label: String = "")

/**
 * A memory cue, or with [loopEnd] a saved loop (T-082). Any number per
 * track. [colour] is the rekordbox colour id (0 none, 1-8 Pink..Purple).
 */
data class MemoryPoint(
    val id: Long = 0,
    val time: Double,
    val loopEnd: Double? = null,
    val label: String = "",
    val colour: Int = 0,
) {
    val isLoop: Boolean get() = loopEnd != null && loopEnd > time

    /** Same place and kind: 2 ms apart at most, as rekordbox stores milliseconds. */
    fun sameAs(o: MemoryPoint): Boolean =
        kotlin.math.abs(time - o.time) < 0.002 && isLoop == o.isLoop &&
            (!isLoop || kotlin.math.abs(loopEnd!! - o.loopEnd!!) < 0.002)
}

/** A saved search (T-062): shown as a chip, re-run on every use, never stores results. */
/** One play session in the history: [id] is its start time (ms), [tracks] the distinct tracks played. */
data class HistorySession(val id: Long, val tracks: Int, val lastPlayed: Long)

data class SmartCrate(val id: Long, val name: String, val term: String)

data class Crate(
    val id: Long,
    val name: String,
    val count: Int = 0,
    /** [KIND_USER], or one of the Plex kinds for crates a sync owns. */
    val kind: Int = KIND_USER,
    /** The source a synced crate belongs to; 0 for the user's own. */
    val sourceId: Long = 0,
    /** 0 none, 1-8 = the rekordbox colour ids (Pink..Purple); user crates only. */
    val color: Int = 0,
) {
    companion object {
        const val KIND_USER = 0
        const val KIND_PLEX_PLAYLIST = 1
        const val KIND_PLEX_COLLECTION = 2
    }
}

/** One row of a grouped view: an artist, a label, a playlist and so on. */
data class Group(val name: String, val count: Int, val id: Long = 0)

/**
 * One imported location - a folder on the tablet, or a rekordbox stick.
 * Tracks are tagged with the source they came from so a stick's contents can
 * be shown, and removed, on their own.
 */
data class Source(
    val id: Long,
    val uri: String,
    val name: String,
    /** [KIND_FOLDER] or [KIND_REKORDBOX]. */
    val kind: Int,
    val count: Int = 0,
) {
    companion object {
        const val KIND_FOLDER = 0
        const val KIND_REKORDBOX = 1
        const val KIND_PLEX = 2
    }
}

/**
 * The music library. Plain SQLite rather than Room: the schema is small
 * and this avoids an annotation processor in the build.
 */
class Library(context: Context) {

    private val helper = object : SQLiteOpenHelper(context, "library.db", null, 9) {
        init {
            // WAL so the UI and analysis keep reading while an import batch commits.
            setWriteAheadLoggingEnabled(true)
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE tracks (
                  id INTEGER PRIMARY KEY AUTOINCREMENT,
                  uri TEXT UNIQUE NOT NULL,
                  key TEXT NOT NULL,
                  title TEXT NOT NULL,
                  artist TEXT NOT NULL DEFAULT '',
                  album TEXT NOT NULL DEFAULT '',
                  genre TEXT NOT NULL DEFAULT '',
                  duration REAL NOT NULL DEFAULT 0,
                  rate INTEGER NOT NULL DEFAULT 44100,
                  bpm REAL NOT NULL DEFAULT 0,
                  first_beat REAL NOT NULL DEFAULT 0,
                  musical_key TEXT NOT NULL DEFAULT '',
                  peak REAL NOT NULL DEFAULT 0,
                  analyzed INTEGER NOT NULL DEFAULT 0,
                  added_at INTEGER NOT NULL DEFAULT 0,
                  source_id INTEGER NOT NULL DEFAULT 0,
                  label TEXT NOT NULL DEFAULT '',
                  remote TEXT NOT NULL DEFAULT '',
                  tags TEXT NOT NULL DEFAULT '',
                  energy INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX idx_tracks_artist ON tracks(artist)")
            db.execSQL("CREATE INDEX idx_tracks_bpm ON tracks(bpm)")
            db.execSQL(
                """
                CREATE TABLE cues (
                  track_id INTEGER NOT NULL,
                  idx INTEGER NOT NULL,
                  position REAL NOT NULL,
                  label TEXT NOT NULL DEFAULT '',
                  PRIMARY KEY(track_id, idx)
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE crates (
                  id INTEGER PRIMARY KEY AUTOINCREMENT,
                  name TEXT UNIQUE NOT NULL,
                  kind INTEGER NOT NULL DEFAULT 0,
                  source_id INTEGER NOT NULL DEFAULT 0,
                  title TEXT NOT NULL DEFAULT '',
                  color INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE crate_tracks (
                  crate_id INTEGER NOT NULL,
                  track_id INTEGER NOT NULL,
                  sort INTEGER NOT NULL DEFAULT 0,
                  PRIMARY KEY(crate_id, track_id)
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE folders (
                  id INTEGER PRIMARY KEY AUTOINCREMENT,
                  uri TEXT UNIQUE NOT NULL,
                  name TEXT NOT NULL DEFAULT '',
                  kind INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
            )
            createSmartCratesTable(db)
            createHistoryTable(db)
            createLookupIndices(db)
            createMemoryPointsTable(db)
        }

        /** Memory cues and saved loops (T-082): CREATE only, never drops or rewrites. */
        private fun createMemoryPointsTable(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS memory_points (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, track_id INTEGER NOT NULL, " +
                    "position REAL NOT NULL, loop_end REAL, " +
                    "label TEXT NOT NULL DEFAULT '', colour INTEGER NOT NULL DEFAULT 0)",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_memory_points_track ON memory_points(track_id)")
        }

        /** Played history (T-069): one row per track played for 30 s, grouped by session start. */
        private fun createHistoryTable(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS history (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, track_id INTEGER NOT NULL, " +
                    "played_at INTEGER NOT NULL, session INTEGER NOT NULL DEFAULT 0)",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_history_session ON history(session)")
        }

        /** Saved searches (T-062): a name and the search term to re-run. */
        private fun createSmartCratesTable(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS smart_crates (" +
                    "id INTEGER PRIMARY KEY, name TEXT UNIQUE NOT NULL, term TEXT NOT NULL)",
            )
        }

        /** Speeds up per-track and per-source deletes; safe to run on any version. */
        private fun createLookupIndices(db: SQLiteDatabase) {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_crate_tracks_track ON crate_tracks(track_id)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_tracks_source ON tracks(source_id)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN source_id INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE folders ADD COLUMN name TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE folders ADD COLUMN kind INTEGER NOT NULL DEFAULT 0")
                // Existing tracks predate the source column. Attribute them by
                // matching the document prefix of each imported folder, so a
                // library built before this upgrade still splits into tabs.
                db.rawQuery("SELECT id, uri FROM folders", null).use { c ->
                    while (c.moveToNext()) {
                        val id = c.getLong(0)
                        val prefix = documentPrefixOf(c.getString(1)) ?: continue
                        db.execSQL(
                            "UPDATE tracks SET source_id = ? WHERE source_id = 0 AND uri LIKE ? ESCAPE '\\'",
                            arrayOf<Any>(
                                id,
                                prefix.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%",
                            ),
                        )
                    }
                }
            }
            if (oldVersion < 3) createLookupIndices(db)
            if (oldVersion < 4) {
                // Plex: tracks gain a record label and the server path to
                // fetch them from. Synced crates are keyed by a server id in
                // `name` (which must stay unique) and shown by `title`, so a
                // Plex playlist can share a name with one of the user's own.
                db.execSQL("ALTER TABLE tracks ADD COLUMN label TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE tracks ADD COLUMN remote TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE crates ADD COLUMN kind INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE crates ADD COLUMN source_id INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE crates ADD COLUMN title TEXT NOT NULL DEFAULT ''")
            }
            if (oldVersion < 5) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN tags TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE tracks ADD COLUMN energy INTEGER NOT NULL DEFAULT 0")
            }
            if (oldVersion < 6) {
                db.execSQL("ALTER TABLE crates ADD COLUMN color INTEGER NOT NULL DEFAULT 0")
            }
            if (oldVersion < 7) createSmartCratesTable(db)
            // Only ever CREATEs: no existing table or row is touched.
            if (oldVersion < 8) createHistoryTable(db)
            if (oldVersion < 9) createMemoryPointsTable(db)
        }
    }

    private val db: SQLiteDatabase get() = helper.writableDatabase

    /**
     * Runs [block] as one transaction. Every statement is otherwise its own
     * autocommit (journal write + sync), which is what made bulk imports slow.
     */
    fun <T> inTransaction(block: () -> T): T {
        val d = db
        d.beginTransactionNonExclusive()
        try {
            val r = block()
            d.setTransactionSuccessful()
            return r
        } finally {
            d.endTransaction()
        }
    }

    companion object {
        /** Cursor window for track lists (see query()); native memory, freed with the cursor. */
        private const val BIG_WINDOW_BYTES = 32L * 1024 * 1024

        private const val MEMORY_COUNT_SQL =
            "(SELECT COUNT(*) FROM memory_points m WHERE m.track_id = t.id) AS memory_count"
        private const val HAS_CUES_SQL = "EXISTS (SELECT 1 FROM cues WHERE cues.track_id = t.id)"
        private const val UNSORTED_SQL = "NOT EXISTS (SELECT 1 FROM crate_tracks x " +
            "JOIN crates c ON c.id = x.crate_id WHERE x.track_id = t.id AND c.kind = 0)"

        /** Browsable facets, mapped to their column. Doubles as the whitelist. */
        val groupColumns = mapOf(
            "artist" to "artist",
            "album" to "album",
            "label" to "label",
            "genre" to "genre",
        )

        /**
         * The URI prefix shared by every document inside one picked tree.
         * Used to attribute pre-existing tracks to a source on upgrade, and
         * to scope pruning to one tree.
         */
        /**
         * A readable name for a tree, from its document id. Sources imported
         * before names were stored have none, so one is derived rather than
         * showing an empty tab.
         */
        fun nameFromUri(treeUri: String): String {
            val decoded = android.net.Uri.decode(treeUri.substringAfterLast("/tree/"))
            val tail = decoded.substringAfterLast(':').trim('/')
            return tail.substringAfterLast('/').ifBlank {
                decoded.substringBefore(':').ifBlank { "Folder" }
            }
        }

        fun documentPrefixOf(treeUri: String): String? {
            val i = treeUri.indexOf("/tree/")
            if (i < 0) return null
            val end = treeUri.indexOf('/', i + 6).let { if (it < 0) treeUri.length else it }
            return treeUri.substring(0, end) + "/document/"
        }
    }

    // ---- tracks ---------------------------------------------------------

    fun upsertTrack(t: TrackEntry): Long {
        val v = ContentValues().apply {
            put("uri", t.uri)
            put("key", t.key)
            put("title", t.title)
            put("artist", t.artist)
            put("album", t.album)
            put("genre", t.genre)
            put("duration", t.duration)
            put("rate", t.rate)
            put("source_id", t.sourceId)
            put("label", t.label)
            put("remote", t.remote)
            put("bpm", t.bpm)
            put("first_beat", t.firstBeat)
            put("musical_key", t.musicalKey)
            put("peak", t.peak)
            put("analyzed", if (t.analyzed) 1 else 0)
            put("added_at", if (t.addedAt == 0L) System.currentTimeMillis() else t.addedAt)
        }
        // Keep the existing row id so cues and crate membership survive.
        val existing = findByUri(t.uri)
        return if (existing != null) {
            db.update("tracks", v, "id = ?", arrayOf(existing.id.toString()))
            existing.id
        } else {
            db.insert("tracks", null, v)
        }
    }

    fun updateAnalysis(id: Long, bpm: Double, firstBeat: Double, peak: Double, duration: Double) {
        val v = ContentValues().apply {
            put("bpm", bpm)
            put("first_beat", firstBeat)
            put("peak", peak)
            if (duration > 0) put("duration", duration)
            put("analyzed", 1)
        }
        db.update("tracks", v, "id = ?", arrayOf(id.toString()))
    }

    fun updatePeak(id: Long, peak: Double) {
        val v = ContentValues().apply { put("peak", peak) }
        db.update("tracks", v, "id = ?", arrayOf(id.toString()))
    }

    fun findByUri(uri: String): TrackEntry? =
        query("SELECT * FROM tracks WHERE uri = ? LIMIT 1", arrayOf(uri)).firstOrNull()

    /**
     * The list the library view shows: optionally narrowed to one source and
     * one crate, and filtered by a search term. Built as one statement so
     * paging stays in SQLite rather than in Kotlin.
     */
    fun browse(
        term: String = "",
        sort: String = "artist",
        sourceId: Long? = null,
        crateId: Long? = null,
        /** One of [groupColumns]' keys, with [value], to show a single artist, label... */
        field: String? = null,
        value: String? = null,
        /** When set, Plex tracks whose key is not in it are left out (the ON TABLET view). */
        onTablet: Set<String>? = null,
        /** Only tracks in none of the user's own crates (T-055). */
        unsortedOnly: Boolean = false,
    ): List<TrackEntry> {
        val order = when (sort) {
            // A synced playlist was put in an order on purpose; keep it.
            "order" -> if (crateId != null) "ct.sort" else "t.artist COLLATE NOCASE, t.title COLLATE NOCASE"
            "title" -> "t.title COLLATE NOCASE"
            // Blank keys last, so the sort is useful in a mixed library.
            "key" -> "CASE WHEN t.musical_key = '' THEN 1 ELSE 0 END, t.musical_key, t.bpm"
            "bpm" -> "t.bpm"
            "added" -> "t.added_at DESC"
            "album" -> "t.album COLLATE NOCASE, t.title COLLATE NOCASE"
            "energy" -> "t.energy DESC, t.artist COLLATE NOCASE, t.title COLLATE NOCASE"
            else -> "t.artist COLLATE NOCASE, t.title COLLATE NOCASE"
        }
        val where = StringBuilder()
        val args = mutableListOf<String>()
        for (word in term.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }) {
            // key:match / key:8A depend on the playing deck; the ViewModel applies them (Keys.filterByTerm).
            if (word.startsWith("key:", ignoreCase = true)) continue
            val cq = Regex("(?i)cue:([yn])").matchEntire(word)
            if (cq != null) {
                where.append(if (cq.groupValues[1].equals("y", true)) " AND $HAS_CUES_SQL" else " AND NOT $HAS_CUES_SQL")
                continue
            }
            val e = Regex("(?i)e:([0-5])(\\+?)").matchEntire(word)
            if (e != null) {
                where.append(if (e.groupValues[2].isEmpty()) " AND t.energy = ?" else " AND t.energy >= ?")
                args.add(e.groupValues[1])
                continue
            }
            where.append(
                " AND (t.title LIKE ? OR t.artist LIKE ? OR t.album LIKE ? OR t.label LIKE ?" +
                    " OR t.genre LIKE ? OR t.tags LIKE ?)",
            )
            val like = "%$word%"
            repeat(6) { args.add(like) }
        }
        val col = groupColumns[field]
        if (col != null && value != null) {
            where.append(" AND t.$col = ? COLLATE NOCASE")
            args.add(value)
        }
        if (sourceId != null) {
            where.append(" AND t.source_id = ?")
            args.add(sourceId.toString())
        }
        if (unsortedOnly) where.append(" AND $UNSORTED_SQL")
        val join = if (crateId != null) {
            args.add(crateId.toString())
            "JOIN crate_tracks ct ON ct.track_id = t.id AND ct.crate_id = ?"
        } else {
            ""
        }
        // The crate argument binds inside the JOIN, so it has to come first.
        val ordered = if (crateId != null) listOf(args.removeAt(args.size - 1)) + args else args
        val rows = query(
            "SELECT t.*, (SELECT COUNT(*) FROM cues WHERE cues.track_id = t.id) AS cue_count, $MEMORY_COUNT_SQL " +
                "FROM tracks t $join WHERE 1=1$where ORDER BY $order",
            ordered.toTypedArray(),
        )
        if (onTablet == null) return rows
        val removable = removableSourceIds()
        return rows.filter { !it.offsite(removable) || it.key in onTablet }
    }

    /** Tracks in no user crate (Plex playlists and collections do not count as filing). */
    fun unsortedCount(sourceId: Long?): Int {
        val sql = "SELECT COUNT(*) FROM tracks t WHERE $UNSORTED_SQL" +
            if (sourceId != null) " AND t.source_id = ?" else ""
        db.rawQuery(sql, if (sourceId != null) arrayOf(sourceId.toString()) else emptyArray()).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    /**
     * The distinct values of one column with how many tracks carry each, for
     * browsing by artist, album, label or genre. Tracks with nothing in that
     * column are left out rather than gathered under an empty name.
     */
    fun groups(
        field: String,
        term: String = "",
        sourceId: Long? = null,
        onTablet: Set<String>? = null,
    ): List<Group> {
        val col = groupColumns[field] ?: return emptyList()
        val where = StringBuilder("$col != ''")
        val args = mutableListOf<String>()
        if (term.isNotBlank()) {
            where.append(" AND $col LIKE ?")
            args.add("%${term.trim()}%")
        }
        if (sourceId != null) {
            where.append(" AND source_id = ?")
            args.add(sourceId.toString())
        }
        val out = mutableListOf<Group>()
        if (onTablet != null) {
            // Counts must reflect the filter, which SQL cannot see: count here.
            val counts = LinkedHashMap<String, Pair<String, Int>>()
            val removable = removableSourceIds()
            db.rawQuery(
                "SELECT $col, uri, key, source_id FROM tracks WHERE $where ORDER BY $col COLLATE NOCASE",
                args.toTypedArray(),
            ).use { c ->
                while (c.moveToNext()) {
                    if ((c.getString(1).startsWith("plex://") || c.getLong(3) in removable) &&
                        c.getString(2) !in onTablet) continue
                    val name = c.getString(0)
                    val k = name.lowercase()
                    val old = counts[k]
                    counts[k] = (old?.first ?: name) to ((old?.second ?: 0) + 1)
                }
            }
            counts.values.forEach { out.add(Group(it.first, it.second)) }
            return out
        }
        db.rawQuery(
            "SELECT $col, COUNT(*) FROM tracks WHERE $where " +
                "GROUP BY $col COLLATE NOCASE ORDER BY $col COLLATE NOCASE",
            args.toTypedArray(),
        ).use { c ->
            while (c.moveToNext()) out.add(Group(c.getString(0), c.getInt(1)))
        }
        return out
    }

    fun allTracks(sort: String = "artist"): List<TrackEntry> {
        val order = when (sort) {
            "title" -> "title COLLATE NOCASE"
            "bpm" -> "bpm"
            "added" -> "added_at DESC"
            "album" -> "album COLLATE NOCASE, title COLLATE NOCASE"
            else -> "artist COLLATE NOCASE, title COLLATE NOCASE"
        }
        return query("SELECT * FROM tracks ORDER BY $order", emptyArray())
    }

    fun search(term: String, sort: String = "artist"): List<TrackEntry> {
        if (term.isBlank()) return allTracks(sort)
        val like = "%${term.trim()}%"
        return query(
            "SELECT * FROM tracks WHERE title LIKE ? OR artist LIKE ? OR album LIKE ? " +
                "ORDER BY artist COLLATE NOCASE, title COLLATE NOCASE",
            arrayOf(like, like, like),
        )
    }

    fun unanalyzed(): List<TrackEntry> =
        query("SELECT * FROM tracks WHERE analyzed = 0", emptyArray())

    private fun query(sql: String, args: Array<String>): List<TrackEntry> {
        val out = mutableListOf<TrackEntry>()
        db.rawQuery(sql, args).use { c ->
            // The default 2 MB window holds ~1-2k rows. Every time the cursor
            // moved past one, SQLite ran the whole statement again (sort and
            // per-row sub-selects included) to skip to the next window, so a
            // 12k-track browse ran ~10 times over and took seconds. One window
            // big enough for the whole result means one run.
            (c as? android.database.sqlite.SQLiteCursor)?.setWindow(
                android.database.CursorWindow("library", BIG_WINDOW_BYTES),
            )
            // Column lookup is a linear name search: do it once, not per row.
            val id = c.getColumnIndexOrThrow("id")
            val uri = c.getColumnIndexOrThrow("uri")
            val key = c.getColumnIndexOrThrow("key")
            val title = c.getColumnIndexOrThrow("title")
            val artist = c.getColumnIndexOrThrow("artist")
            val album = c.getColumnIndexOrThrow("album")
            val genre = c.getColumnIndexOrThrow("genre")
            val duration = c.getColumnIndexOrThrow("duration")
            val rate = c.getColumnIndexOrThrow("rate")
            val bpm = c.getColumnIndexOrThrow("bpm")
            val firstBeat = c.getColumnIndexOrThrow("first_beat")
            val musicalKey = c.getColumnIndexOrThrow("musical_key")
            val peak = c.getColumnIndexOrThrow("peak")
            val analyzed = c.getColumnIndexOrThrow("analyzed")
            val addedAt = c.getColumnIndexOrThrow("added_at")
            val sourceId = c.getColumnIndexOrThrow("source_id")
            val label = c.getColumnIndexOrThrow("label")
            val remote = c.getColumnIndexOrThrow("remote")
            val tags = c.getColumnIndexOrThrow("tags")
            val energy = c.getColumnIndexOrThrow("energy")
            val cueCount = c.getColumnIndex("cue_count")
            val memoryCount = c.getColumnIndex("memory_count")
            while (c.moveToNext()) {
                out.add(
                    TrackEntry(
                        id = c.getLong(id),
                        uri = c.getString(uri),
                        key = c.getString(key),
                        title = c.getString(title),
                        artist = c.getString(artist),
                        album = c.getString(album),
                        genre = c.getString(genre),
                        duration = c.getDouble(duration),
                        rate = c.getInt(rate),
                        bpm = c.getDouble(bpm),
                        firstBeat = c.getDouble(firstBeat),
                        musicalKey = c.getString(musicalKey),
                        peak = c.getDouble(peak),
                        analyzed = c.getInt(analyzed) != 0,
                        addedAt = c.getLong(addedAt),
                        sourceId = c.getLong(sourceId),
                        label = c.getString(label),
                        remote = c.getString(remote),
                        tags = c.getString(tags),
                        energy = c.getInt(energy),
                        cueCount = if (cueCount >= 0) c.getInt(cueCount) else 0,
                        memoryCount = if (memoryCount >= 0) c.getInt(memoryCount) else 0,
                    ),
                )
            }
        }
        return out
    }

    fun setEnergy(id: Long, energy: Int) {
        val v = ContentValues().apply { put("energy", energy.coerceIn(0, 5)) }
        db.update("tracks", v, "id = ?", arrayOf(id.toString()))
    }

    /** Stores [tags] normalised; returns the stored string. */
    fun setTags(id: Long, tags: String): String {
        val clean = normaliseTags(tags)
        val v = ContentValues().apply { put("tags", clean) }
        db.update("tracks", v, "id = ?", arrayOf(id.toString()))
        return clean
    }

    /** The [n] most used tags, commonest first. */
    fun topTags(n: Int): List<String> {
        val counts = HashMap<String, Int>()
        db.rawQuery("SELECT tags FROM tracks WHERE tags != ''", null).use { c ->
            while (c.moveToNext()) {
                for (t in c.getString(0).split(' ')) if (t.isNotEmpty()) counts[t] = (counts[t] ?: 0) + 1
            }
        }
        return counts.entries.sortedWith(compareBy({ -it.value }, { it.key })).take(n).map { it.key }
    }

    /**
     * Every tag with the number of tracks carrying it, sorted by name (T-086).
     * One query: a recursive CTE splits the space-separated `tags` column in
     * SQLite, so there is no per-row work here.
     */
    fun tagCounts(): List<TagCount> {
        val out = ArrayList<TagCount>()
        db.rawQuery(
            "WITH RECURSIVE split(tag, rest) AS (" +
                " SELECT '', tags || ' ' FROM tracks WHERE tags != ''" +
                " UNION ALL" +
                " SELECT substr(rest, 1, instr(rest, ' ') - 1), substr(rest, instr(rest, ' ') + 1)" +
                " FROM split WHERE rest != '')" +
                " SELECT tag, COUNT(*) FROM split WHERE tag != '' GROUP BY tag ORDER BY tag",
            null,
        ).use { c -> while (c.moveToNext()) out.add(TagCount(c.getString(0), c.getInt(1))) }
        return out
    }

    // ---- played history (T-069) -----------------------------------------

    fun addHistory(trackId: Long, playedAt: Long, session: Long) {
        db.execSQL(
            "INSERT INTO history(track_id, played_at, session) VALUES(?,?,?)",
            arrayOf<Any>(trackId, playedAt, session),
        )
    }

    /** Import: adds a play only if the identical one is not already there. */
    fun addHistoryIfMissing(trackId: Long, playedAt: Long, session: Long) {
        db.execSQL(
            "INSERT INTO history(track_id, played_at, session) SELECT ?,?,? WHERE NOT EXISTS " +
                "(SELECT 1 FROM history WHERE track_id = ? AND played_at = ? AND session = ?)",
            arrayOf<Any>(trackId, playedAt, session, trackId, playedAt, session),
        )
    }

    /** Sessions with at least one still-present track, newest first. */
    fun historySessions(): List<HistorySession> {
        val out = mutableListOf<HistorySession>()
        db.rawQuery(
            "SELECT h.session, COUNT(DISTINCT h.track_id), MAX(h.played_at) FROM history h " +
                "JOIN tracks t ON t.id = h.track_id GROUP BY h.session ORDER BY h.session DESC",
            emptyArray(),
        ).use { c -> while (c.moveToNext()) out.add(HistorySession(c.getLong(0), c.getInt(1), c.getLong(2))) }
        return out
    }

    /** The tracks of one session in play order (first play of each), with that play's time. */
    fun historyTracks(session: Long): List<Pair<TrackEntry, Long>> {
        val first = LinkedHashMap<Long, Long>()
        db.rawQuery(
            "SELECT track_id, MIN(played_at) FROM history WHERE session = ? GROUP BY track_id ORDER BY MIN(played_at), MIN(id)",
            arrayOf(session.toString()),
        ).use { c -> while (c.moveToNext()) first[c.getLong(0)] = c.getLong(1) }
        if (first.isEmpty()) return emptyList()
        val rows = query(
            "SELECT t.*, (SELECT COUNT(*) FROM cues WHERE cues.track_id = t.id) AS cue_count, $MEMORY_COUNT_SQL FROM tracks t " +
                "WHERE t.id IN (SELECT track_id FROM history WHERE session = ?)",
            arrayOf(session.toString()),
        ).associateBy { it.id }
        return first.entries.mapNotNull { (id, at) -> rows[id]?.let { it to at } }
    }

    /** Every play as (track id, played_at, session), oldest first - for the backup. */
    fun allHistory(): List<Triple<Long, Long, Long>> {
        val out = mutableListOf<Triple<Long, Long, Long>>()
        db.rawQuery("SELECT track_id, played_at, session FROM history ORDER BY id", emptyArray()).use { c ->
            while (c.moveToNext()) out.add(Triple(c.getLong(0), c.getLong(1), c.getLong(2)))
        }
        return out
    }

    // ---- cue points -----------------------------------------------------

    fun setCue(trackId: Long, index: Int, position: Double, label: String = "") {
        db.execSQL(
            "INSERT OR REPLACE INTO cues(track_id, idx, position, label) VALUES(?,?,?,?)",
            arrayOf<Any>(trackId, index, position, label),
        )
    }

    fun cueCount(trackId: Long): Int =
        db.rawQuery("SELECT COUNT(*) FROM cues WHERE track_id = ?", arrayOf(trackId.toString())).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }

    fun clearCue(trackId: Long, index: Int) {
        db.delete("cues", "track_id = ? AND idx = ?", arrayOf(trackId.toString(), index.toString()))
    }

    fun cues(trackId: Long): List<CuePoint> {
        val out = mutableListOf<CuePoint>()
        db.rawQuery(
            "SELECT idx, position, label FROM cues WHERE track_id = ? ORDER BY idx",
            arrayOf(trackId.toString()),
        ).use { c ->
            while (c.moveToNext()) out.add(CuePoint(c.getInt(0), c.getDouble(1), c.getString(2)))
        }
        return out
    }

    /** Every track's cues in one query, for the backup export. */
    fun allCues(): Map<Long, List<CuePoint>> {
        val out = HashMap<Long, MutableList<CuePoint>>()
        db.rawQuery("SELECT track_id, idx, position, label FROM cues ORDER BY track_id, idx", null).use { c ->
            while (c.moveToNext()) {
                out.getOrPut(c.getLong(0)) { ArrayList() }
                    .add(CuePoint(c.getInt(1), c.getDouble(2), c.getString(3)))
            }
        }
        return out
    }

    // ---- memory cues and saved loops (T-082) ----------------------------

    fun memoryPoints(trackId: Long): List<MemoryPoint> {
        val out = mutableListOf<MemoryPoint>()
        db.rawQuery(
            "SELECT id, position, loop_end, label, colour FROM memory_points WHERE track_id = ? ORDER BY position, id",
            arrayOf(trackId.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                out.add(MemoryPoint(c.getLong(0), c.getDouble(1), if (c.isNull(2)) null else c.getDouble(2), c.getString(3), c.getInt(4)))
            }
        }
        return out
    }

    /** Every track's memory points in one query, for the backup export. */
    fun allMemoryPoints(): Map<Long, List<MemoryPoint>> {
        val out = HashMap<Long, MutableList<MemoryPoint>>()
        db.rawQuery(
            "SELECT track_id, id, position, loop_end, label, colour FROM memory_points ORDER BY track_id, position, id",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                out.getOrPut(c.getLong(0)) { ArrayList() }.add(
                    MemoryPoint(c.getLong(1), c.getDouble(2), if (c.isNull(3)) null else c.getDouble(3), c.getString(4), c.getInt(5)),
                )
            }
        }
        return out
    }

    fun memoryCount(trackId: Long): Int =
        db.rawQuery("SELECT COUNT(*) FROM memory_points WHERE track_id = ?", arrayOf(trackId.toString())).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }

    fun addMemoryPoint(trackId: Long, p: MemoryPoint): Long {
        val v = ContentValues().apply {
            put("track_id", trackId)
            put("position", p.time)
            if (p.isLoop) put("loop_end", p.loopEnd) else putNull("loop_end")
            put("label", p.label)
            put("colour", p.colour)
        }
        return db.insert("memory_points", null, v)
    }

    fun deleteMemoryPoint(id: Long) {
        db.delete("memory_points", "id = ?", arrayOf(id.toString()))
    }

    /**
     * Adds the [points] this track does not already have (same time and kind,
     * see [MemoryPoint.sameAs]); existing ones are never changed. Returns how
     * many were added. Used by the rekordbox import and the backup restore.
     */
    fun mergeMemoryPoints(trackId: Long, points: List<MemoryPoint>): Int {
        if (points.isEmpty()) return 0
        val have = memoryPoints(trackId).toMutableList()
        var added = 0
        for (p in points) {
            if (have.any { it.sameAs(p) }) continue
            addMemoryPoint(trackId, p)
            have.add(p)
            added++
        }
        return added
    }

    fun setMusicalKey(id: Long, key: String) {
        val v = ContentValues().apply { put("musical_key", key) }
        db.update("tracks", v, "id = ?", arrayOf(id.toString()))
    }

    // ---- crates ---------------------------------------------------------

    fun createCrate(name: String): Long {
        val v = ContentValues().apply { put("name", name) }
        return db.insertWithOnConflict("crates", null, v, SQLiteDatabase.CONFLICT_IGNORE)
    }

    /**
     * The crate with this name, created if it does not exist. Crate names are
     * unique, so plain [createCrate] returns -1 for one that is already there
     * - which would silently drop the playlists on a second import of the
     * same stick.
     */
    fun crateNamed(name: String): Long {
        val made = createCrate(name)
        if (made > 0) return made
        db.rawQuery("SELECT id FROM crates WHERE name = ? LIMIT 1", arrayOf(name)).use { c ->
            return if (c.moveToFirst()) c.getLong(0) else -1L
        }
    }

    fun crates(): List<Crate> {
        val out = mutableListOf<Crate>()
        db.rawQuery(
            "SELECT c.id, CASE WHEN c.title != '' THEN c.title ELSE c.name END AS shown, " +
                "COUNT(ct.track_id), c.kind, c.source_id, c.color FROM crates c " +
                "LEFT JOIN crate_tracks ct ON ct.crate_id = c.id " +
                "GROUP BY c.id ORDER BY shown COLLATE NOCASE",
            emptyArray(),
        ).use { c ->
            while (c.moveToNext()) {
                out.add(Crate(c.getLong(0), c.getString(1), c.getInt(2), c.getInt(3), c.getLong(4), c.getInt(5)))
            }
        }
        return out
    }

    fun smartCrates(): List<SmartCrate> {
        val out = mutableListOf<SmartCrate>()
        db.rawQuery("SELECT id, name, term FROM smart_crates ORDER BY name COLLATE NOCASE", emptyArray()).use { c ->
            while (c.moveToNext()) out.add(SmartCrate(c.getLong(0), c.getString(1), c.getString(2)))
        }
        return out
    }

    /** Stores a saved search; false when the name or term is blank or the name is taken. */
    fun saveSmartCrate(name: String, term: String): Boolean {
        val n = name.trim()
        val t = term.trim()
        if (n.isEmpty() || t.isEmpty()) return false
        val v = ContentValues().apply { put("name", n); put("term", t) }
        return db.insertWithOnConflict("smart_crates", null, v, SQLiteDatabase.CONFLICT_IGNORE) > 0
    }

    fun deleteSmartCrate(id: Long) {
        db.delete("smart_crates", "id = ?", arrayOf(id.toString()))
    }

    /** Distinct tracks across each folder's crates ("DS" for "DS / Spy"), for the crate strip. */
    fun folderCounts(crates: List<Crate>): Map<String, Int> {
        val byFolder = crates
            .filter { it.kind == Crate.KIND_USER && it.name.substringBefore(" / ", "").isNotBlank() }
            .groupBy { it.name.substringBefore(" / ") }
        val out = HashMap<String, Int>()
        for ((folder, members) in byFolder) {
            val ids = members.joinToString(",") { it.id.toString() }
            db.rawQuery("SELECT COUNT(DISTINCT track_id) FROM crate_tracks WHERE crate_id IN ($ids)", emptyArray()).use { c ->
                out[folder] = if (c.moveToFirst()) c.getInt(0) else 0
            }
        }
        return out
    }

    /** Renames a user crate; false when the name is blank, taken, or the crate is a synced one. */
    fun renameCrate(id: Long, name: String): Boolean {
        val n = name.trim()
        if (n.isEmpty()) return false
        val v = ContentValues().apply { put("name", n) }
        return try {
            db.update("crates", v, "id = ? AND kind = ?", arrayOf(id.toString(), Crate.KIND_USER.toString())) > 0
        } catch (e: android.database.sqlite.SQLiteConstraintException) {
            false
        }
    }

    /** Sets a user crate's colour, 0 (none) to 8. */
    fun setCrateColor(id: Long, color: Int) {
        val v = ContentValues().apply { put("color", color.coerceIn(0, 8)) }
        db.update("crates", v, "id = ? AND kind = ?", arrayOf(id.toString(), Crate.KIND_USER.toString()))
    }

    /** Removes a crate. The tracks themselves are untouched. */
    fun deleteCrate(id: Long) {
        val a = arrayOf(id.toString())
        db.delete("crate_tracks", "crate_id = ?", a)
        db.delete("crates", "id = ?", a)
    }

    fun addToCrate(crateId: Long, trackId: Long, sort: Long = System.currentTimeMillis()) {
        db.execSQL(
            "INSERT OR IGNORE INTO crate_tracks(crate_id, track_id, sort) VALUES(?,?,?)",
            arrayOf<Any>(crateId, trackId, sort),
        )
    }

    /** Adds several tracks in one transaction, keeping their order in the crate. */
    fun addToCrate(crateId: Long, trackIds: List<Long>) {
        val base = System.currentTimeMillis()
        db.beginTransaction()
        try {
            trackIds.forEachIndexed { i, id -> addToCrate(crateId, id, base + i) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Files [trackIds] into a user crate in one transaction (sort = base + index) and
     * returns the ids that were NOT already members, so an undo can't remove old ones.
     */
    fun addAllToCrate(crateId: Long, trackIds: List<Long>): List<Long> = inTransaction {
        val existing = HashSet<Long>()
        db.rawQuery(
            "SELECT track_id FROM crate_tracks WHERE crate_id = ?",
            arrayOf(crateId.toString()),
        ).use { c -> while (c.moveToNext()) existing.add(c.getLong(0)) }
        val isUser = db.rawQuery(
            "SELECT 1 FROM crates WHERE id = ? AND kind = ?",
            arrayOf(crateId.toString(), Crate.KIND_USER.toString()),
        ).use { it.moveToFirst() }
        val added = ArrayList<Long>()
        if (isUser) {
            val base = System.currentTimeMillis()
            trackIds.forEachIndexed { i, id ->
                if (existing.add(id)) {
                    addToCrate(crateId, id, base + i)
                    added.add(id)
                }
            }
        }
        added
    }

    fun removeAllFromCrate(crateId: Long, ids: List<Long>) {
        inTransaction { ids.forEach { removeFromCrate(crateId, it) } }
    }

    /** Ids of the rekordbox-stick sources, whose tracks play from a kept copy when the stick is out (T-089). */
    fun removableSourceIds(): Set<Long> {
        val out = HashSet<Long>()
        db.rawQuery("SELECT id FROM folders WHERE kind = ${Source.KIND_REKORDBOX}", null).use { c ->
            while (c.moveToNext()) out.add(c.getLong(0))
        }
        return out
    }

    /** Per crate: how many of its tracks are on the tablet (local, or Plex / stick tracks held in [keys]). */
    fun crateCountsOnTablet(keys: Set<String>): Map<Long, Int> {
        val out = HashMap<Long, Int>()
        val removable = removableSourceIds()
        db.rawQuery(
            "SELECT ct.crate_id, t.uri, t.key, t.source_id FROM crate_tracks ct JOIN tracks t ON t.id = ct.track_id",
            emptyArray(),
        ).use { c ->
            while (c.moveToNext()) {
                if ((c.getString(1).startsWith("plex://") || c.getLong(3) in removable) &&
                    c.getString(2) !in keys) continue
                val id = c.getLong(0)
                out[id] = (out[id] ?: 0) + 1
            }
        }
        return out
    }

    /** Ids of the user crates that hold [trackId]. */
    fun cratesOf(trackId: Long): List<Long> {
        val out = ArrayList<Long>()
        db.rawQuery(
            "SELECT ct.crate_id FROM crate_tracks ct JOIN crates c ON c.id = ct.crate_id " +
                "WHERE ct.track_id = ? AND c.kind = ?",
            arrayOf(trackId.toString(), Crate.KIND_USER.toString()),
        ).use { c -> while (c.moveToNext()) out.add(c.getLong(0)) }
        return out
    }

    fun removeFromCrate(crateId: Long, trackId: Long) {
        db.delete(
            "crate_tracks", "crate_id = ? AND track_id = ?",
            arrayOf(crateId.toString(), trackId.toString()),
        )
    }

    fun crateTracks(crateId: Long): List<TrackEntry> = query(
        "SELECT t.* FROM tracks t JOIN crate_tracks ct ON ct.track_id = t.id " +
            "WHERE ct.crate_id = ? ORDER BY ct.sort",
        arrayOf(crateId.toString()),
    )

    // ---- watched folders ------------------------------------------------

    /**
     * Forgets a track and everything hanging off it. Used when a rescan finds
     * the underlying file has gone.
     */
    fun deleteTrack(id: Long) {
        val a = arrayOf(id.toString())
        db.delete("cues", "track_id = ?", a)
        db.delete("crate_tracks", "track_id = ?", a)
        db.delete("tracks", "id = ?", a)
    }

    /** Track ids and URIs beneath one SAF tree, for pruning after a rescan. */
    fun tracksUnder(prefix: String): List<Pair<Long, String>> {
        val out = ArrayList<Pair<Long, String>>()
        db.rawQuery(
            "SELECT id, uri FROM tracks WHERE uri LIKE ? ESCAPE '\\'",
            arrayOf(prefix.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"),
        ).use { c ->
            while (c.moveToNext()) out.add(Pair(c.getLong(0), c.getString(1)))
        }
        return out
    }

    /** Every track URI already known, for cheap membership tests on rescan. */
    fun allUris(): Set<String> {
        val out = HashSet<String>()
        db.rawQuery("SELECT uri FROM tracks", null).use { c ->
            while (c.moveToNext()) out.add(c.getString(0))
        }
        return out
    }

    // ---- sources --------------------------------------------------------

    /**
     * Registers an imported location, or updates its name, and returns its id.
     */
    fun addSource(uri: String, name: String, kind: Int): Long {
        db.execSQL(
            "INSERT OR IGNORE INTO folders(uri, name, kind) VALUES(?,?,?)",
            arrayOf<Any>(uri, name, kind),
        )
        db.execSQL(
            "UPDATE folders SET name = ?, kind = ? WHERE uri = ?",
            arrayOf<Any>(name, kind, uri),
        )
        db.rawQuery("SELECT id FROM folders WHERE uri = ?", arrayOf(uri)).use { c ->
            return if (c.moveToFirst()) c.getLong(0) else 0L
        }
    }

    fun sources(): List<Source> {
        val out = mutableListOf<Source>()
        val blanks = mutableListOf<Pair<Long, String>>()
        db.rawQuery(
            "SELECT f.id, f.uri, f.name, f.kind, " +
                "(SELECT COUNT(*) FROM tracks t WHERE t.source_id = f.id) " +
                "FROM folders f ORDER BY f.kind, f.name COLLATE NOCASE",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val uri = c.getString(1)
                val stored = c.getString(2)
                val name = stored.ifBlank { nameFromUri(uri) }
                out.add(Source(c.getLong(0), uri, name, c.getInt(3), c.getInt(4)))
                if (stored.isBlank()) blanks.add(Pair(c.getLong(0), name))
            }
        }
        // Repair the rows as we go, so this only costs anything once.
        for ((id, name) in blanks) {
            db.execSQL("UPDATE folders SET name = ? WHERE id = ?", arrayOf<Any>(name, id))
        }
        return out
    }

    /** Forgets a source and every track that came from it. */
    fun deleteSource(id: Long): Int {
        val a = arrayOf(id.toString())
        // Collect first: deleting from `tracks` while a cursor walks it can
        // skip rows when the cursor window refills.
        val ids = ArrayList<Long>()
        db.rawQuery("SELECT id FROM tracks WHERE source_id = ?", a).use { c ->
            while (c.moveToNext()) ids.add(c.getLong(0))
        }
        inTransaction {
            for (tid in ids) deleteTrack(tid)
            // Crates a sync created for this source go with it; the user's own stay.
            db.execSQL(
                "DELETE FROM crate_tracks WHERE crate_id IN (SELECT id FROM crates WHERE source_id = ?)",
                arrayOf<Any>(id),
            )
            db.delete("crates", "source_id = ?", a)
            db.delete("folders", "id = ?", a)
        }
        return ids.size
    }

    // ---- synced (Plex) content -------------------------------------------

    data class SyncCounts(val ids: Map<String, Long>, val added: Int, val removed: Int)

    /**
     * Brings one source's tracks in line with what its server lists.
     *
     * Metadata is overwritten but tempo, grid, sample rate and the row id are
     * left alone, so analysis, cues and crate membership survive a re-sync.
     * One transaction with compiled statements: a server library is tens of
     * thousands of rows, and a statement apiece takes minutes.
     *
     * @param prune drop rows the server no longer lists. Only pass true when
     *   the whole listing was fetched.
     */
    fun syncRemoteTracks(sourceId: Long, items: List<TrackEntry>, prune: Boolean): SyncCounts {
        val existing = HashMap<String, Long>()
        db.rawQuery(
            "SELECT uri, id FROM tracks WHERE source_id = ?", arrayOf(sourceId.toString()),
        ).use { c ->
            while (c.moveToNext()) existing[c.getString(0)] = c.getLong(1)
        }

        val ids = HashMap<String, Long>(items.size * 2)
        var added = 0
        var removed = 0
        val d = db
        d.beginTransaction()
        try {
            val ins = d.compileStatement(
                "INSERT INTO tracks(uri, key, title, artist, album, genre, label, duration, " +
                    "remote, added_at, source_id) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
            )
            val upd = d.compileStatement(
                "UPDATE tracks SET title=?, artist=?, album=?, genre=?, label=?, remote=?, " +
                    "duration = CASE WHEN analyzed = 1 AND duration > 0 THEN duration ELSE ? END " +
                    "WHERE id=?",
            )
            for (t in items) {
                val id = existing[t.uri]
                if (id != null) {
                    upd.bindString(1, t.title)
                    upd.bindString(2, t.artist)
                    upd.bindString(3, t.album)
                    upd.bindString(4, t.genre)
                    upd.bindString(5, t.label)
                    upd.bindString(6, t.remote)
                    upd.bindDouble(7, t.duration)
                    upd.bindLong(8, id)
                    upd.executeUpdateDelete()
                    ids[t.uri] = id
                } else if (t.uri !in ids) {
                    ins.bindString(1, t.uri)
                    ins.bindString(2, t.key)
                    ins.bindString(3, t.title)
                    ins.bindString(4, t.artist)
                    ins.bindString(5, t.album)
                    ins.bindString(6, t.genre)
                    ins.bindString(7, t.label)
                    ins.bindDouble(8, t.duration)
                    ins.bindString(9, t.remote)
                    ins.bindLong(10, if (t.addedAt == 0L) System.currentTimeMillis() else t.addedAt)
                    ins.bindLong(11, sourceId)
                    val newId = ins.executeInsert()
                    if (newId > 0) {
                        ids[t.uri] = newId
                        added++
                    }
                }
            }
            if (prune) {
                for ((uri, id) in existing) {
                    if (uri !in ids) {
                        deleteTrack(id)
                        removed++
                    }
                }
            }
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
        return SyncCounts(ids, added, removed)
    }

    /** One synced crate: a stable server key, the name to show, and its tracks in order. */
    data class RemoteCrate(val ext: String, val title: String, val trackIds: List<Long>)

    /**
     * Replaces every crate of [kind] that [sourceId] owns with [lists]. Crates
     * the server no longer has are dropped; the user's own are never touched.
     */
    fun replaceRemoteCrates(sourceId: Long, kind: Int, lists: List<RemoteCrate>) {
        val d = db
        d.beginTransaction()
        try {
            val keep = HashSet<Long>()
            val link = d.compileStatement(
                "INSERT OR IGNORE INTO crate_tracks(crate_id, track_id, sort) VALUES(?,?,?)",
            )
            for (l in lists) {
                d.execSQL("INSERT OR IGNORE INTO crates(name) VALUES(?)", arrayOf<Any>(l.ext))
                val id = d.rawQuery(
                    "SELECT id FROM crates WHERE name = ? LIMIT 1", arrayOf(l.ext),
                ).use { c -> if (c.moveToFirst()) c.getLong(0) else -1L }
                if (id < 0) continue
                keep.add(id)
                d.execSQL(
                    "UPDATE crates SET title = ?, kind = ?, source_id = ? WHERE id = ?",
                    arrayOf<Any>(l.title, kind, sourceId, id),
                )
                d.delete("crate_tracks", "crate_id = ?", arrayOf(id.toString()))
                for ((i, trackId) in l.trackIds.withIndex()) {
                    link.bindLong(1, id)
                    link.bindLong(2, trackId)
                    link.bindLong(3, i.toLong())
                    link.executeInsert()
                }
            }
            val stale = ArrayList<Long>()
            d.rawQuery(
                "SELECT id FROM crates WHERE source_id = ? AND kind = ?",
                arrayOf(sourceId.toString(), kind.toString()),
            ).use { c ->
                while (c.moveToNext()) if (c.getLong(0) !in keep) stale.add(c.getLong(0))
            }
            for (id in stale) {
                d.delete("crate_tracks", "crate_id = ?", arrayOf(id.toString()))
                d.delete("crates", "id = ?", arrayOf(id.toString()))
            }
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
    }

    fun addFolder(uri: String) {
        db.execSQL("INSERT OR IGNORE INTO folders(uri) VALUES(?)", arrayOf<Any>(uri))
    }

    fun folders(): List<String> {
        val out = mutableListOf<String>()
        db.rawQuery("SELECT uri FROM folders", emptyArray()).use { c ->
            while (c.moveToNext()) out.add(c.getString(0))
        }
        return out
    }

    fun removeFolder(uri: String) {
        db.delete("folders", "uri = ?", arrayOf(uri))
    }
}
