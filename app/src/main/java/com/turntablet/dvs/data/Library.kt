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
) {
    val display: String get() = if (artist.isBlank()) title else "$artist - $title"
}

data class CuePoint(val index: Int, val position: Double, val label: String = "")

data class Crate(val id: Long, val name: String, val count: Int = 0)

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
    }
}

/**
 * The music library. Plain SQLite rather than Room: the schema is small
 * and this avoids an annotation processor in the build.
 */
class Library(context: Context) {

    private val helper = object : SQLiteOpenHelper(context, "library.db", null, 3) {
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
                  source_id INTEGER NOT NULL DEFAULT 0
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
                "CREATE TABLE crates (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT UNIQUE NOT NULL)",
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
            createLookupIndices(db)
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
                            "UPDATE tracks SET source_id = ? WHERE source_id = 0 AND uri LIKE ?",
                            arrayOf<Any>(id, "$prefix%"),
                        )
                    }
                }
            }
            if (oldVersion < 3) createLookupIndices(db)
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
    ): List<TrackEntry> {
        val order = when (sort) {
            "title" -> "t.title COLLATE NOCASE"
            // Blank keys last, so the sort is useful in a mixed library.
            "key" -> "CASE WHEN t.musical_key = '' THEN 1 ELSE 0 END, t.musical_key, t.bpm"
            "bpm" -> "t.bpm"
            "added" -> "t.added_at DESC"
            "album" -> "t.album COLLATE NOCASE, t.title COLLATE NOCASE"
            else -> "t.artist COLLATE NOCASE, t.title COLLATE NOCASE"
        }
        val where = StringBuilder()
        val args = mutableListOf<String>()
        if (term.isNotBlank()) {
            where.append(" AND (t.title LIKE ? OR t.artist LIKE ? OR t.album LIKE ?)")
            val like = "%${term.trim()}%"
            repeat(3) { args.add(like) }
        }
        if (sourceId != null) {
            where.append(" AND t.source_id = ?")
            args.add(sourceId.toString())
        }
        val join = if (crateId != null) {
            args.add(crateId.toString())
            "JOIN crate_tracks ct ON ct.track_id = t.id AND ct.crate_id = ?"
        } else {
            ""
        }
        // The crate argument binds inside the JOIN, so it has to come first.
        val ordered = if (crateId != null) listOf(args.removeAt(args.size - 1)) + args else args
        return query(
            "SELECT t.* FROM tracks t $join WHERE 1=1$where ORDER BY $order",
            ordered.toTypedArray(),
        )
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
                    ),
                )
            }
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
            "SELECT c.id, c.name, COUNT(ct.track_id) FROM crates c " +
                "LEFT JOIN crate_tracks ct ON ct.crate_id = c.id GROUP BY c.id ORDER BY c.name",
            emptyArray(),
        ).use { c ->
            while (c.moveToNext()) out.add(Crate(c.getLong(0), c.getString(1), c.getInt(2)))
        }
        return out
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
            db.delete("folders", "id = ?", a)
        }
        return ids.size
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
