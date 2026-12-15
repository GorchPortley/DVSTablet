package com.turntablet.dvs.data

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import kotlin.math.abs

/**
 * Library backup (T-054): crates, tags, energy, cues and edited grids as a
 * JSON file that lives outside app storage, so it survives an uninstall.
 * Import is a merge - it never deletes - and accepts hand-written files.
 */
object LibraryBackup {

    const val FORMAT = "turntablet-library"

    /** What an import did. [missing] holds the first 20 unmatched "artist - title". */
    data class Report(
        val crates: Int = 0,
        val matched: Int = 0,
        val notFound: Int = 0,
        val missing: List<String> = emptyList(),
    ) {
        val summary: String
            get() = "Imported $crates crates: $matched matched, $notFound not found" +
                (if (missing.isEmpty()) "" else " (${missing.take(3).joinToString("; ")}${if (notFound > 3) "..." else ""})")
    }

    /** Finds a library row for a file track: uri first, then artist + title within 2 s. */
    class Matcher(tracks: List<TrackEntry>) {
        private val byUri = HashMap<String, TrackEntry>(tracks.size * 2)
        private val byName = HashMap<String, MutableList<TrackEntry>>()

        init {
            for (t in tracks) {
                byUri.putIfAbsent(t.uri, t)
                byName.getOrPut(nameKey(t.artist, t.title)) { ArrayList() }.add(t)
            }
        }

        fun find(uri: String, artist: String, title: String, duration: Double): TrackEntry? {
            if (uri.isNotEmpty()) byUri[uri]?.let { return it }
            if (title.isBlank()) return null
            val list = byName[nameKey(artist, title)] ?: return null
            if (duration <= 0.0) return list.first()
            return list.firstOrNull { abs(it.duration - duration) <= 2.0 }
        }

        private fun nameKey(artist: String, title: String) =
            artist.trim().lowercase() + "\u0000" + title.trim().lowercase()
    }

    // ---- export ---------------------------------------------------------

    /** [kept]: cache keys of tracks held offline on the tablet (T-089); recorded, not their audio. */
    fun export(library: Library, out: OutputStream, kept: Set<String> = emptySet()) {
        val userCrates = library.crates().filter { it.kind == Crate.KIND_USER }
        val members = userCrates.map { c -> c to library.crateTracks(c.id) }
        val cues = library.allCues()
        val memory = library.allMemoryPoints()
        val wanted = LinkedHashMap<Long, TrackEntry>()
        for ((_, ts) in members) for (t in ts) wanted.putIfAbsent(t.id, t)
        val history = library.allHistory()
        val played = history.map { it.first }.toHashSet()
        for (t in library.allTracks()) {
            if (t.key in kept || t.tags.isNotEmpty() || t.energy != 0 || cues.containsKey(t.id) ||
                memory.containsKey(t.id) || t.id in played
            ) wanted.putIfAbsent(t.id, t)
        }
        val index = HashMap<Long, Int>()
        val tracks = JSONArray()
        for ((id, t) in wanted) {
            index[id] = tracks.length()
            val o = JSONObject()
                .put("uri", t.uri).put("artist", t.artist).put("title", t.title)
                .put("album", t.album).put("label", t.label).put("genre", t.genre)
                .put("duration", t.duration).put("bpm", t.bpm).put("firstBeat", t.firstBeat)
                .put("musicalKey", t.musicalKey).put("energy", t.energy).put("tags", t.tags)
            if (t.key in kept) o.put("offline", true)
            val cs = JSONArray()
            for (c in cues[id].orEmpty()) {
                cs.put(JSONObject().put("index", c.index).put("position", c.position).put("label", c.label))
            }
            o.put("cues", cs)
            // Memory cues and saved loops (T-082). Only written when there are
            // some, so a library without any backs up byte-for-byte as before.
            val mem = memory[id].orEmpty()
            if (mem.isNotEmpty()) {
                val ms = JSONArray()
                for (m in mem) {
                    val mo = JSONObject().put("position", m.time).put("label", m.label).put("colour", m.colour)
                    if (m.isLoop) mo.put("loopEnd", m.loopEnd)
                    ms.put(mo)
                }
                o.put("memory", ms)
            }
            tracks.put(o)
        }
        val crates = JSONArray()
        for ((c, ts) in members) {
            val arr = JSONArray()
            for (t in ts) index[t.id]?.let { arr.put(it) }
            crates.put(JSONObject().put("name", c.name).put("color", c.color).put("tracks", arr))
        }
        val smart = JSONArray()
        for (sc in library.smartCrates()) smart.put(JSONObject().put("name", sc.name).put("term", sc.term))
        // Played history (T-069): track index into "tracks", play time and session start (ms).
        val hist = JSONArray()
        for ((tid, at, session) in history) {
            index[tid]?.let { hist.put(JSONObject().put("track", it).put("at", at).put("session", session)) }
        }
        val root = JSONObject()
            .put("format", FORMAT).put("version", 1).put("exported", Instant.now().toString())
            .put("tracks", tracks).put("crates", crates).put("smartCrates", smart).put("history", hist)
        out.write(root.toString(1).toByteArray(Charsets.UTF_8))
        out.flush()
    }

    fun exportCsv(library: Library, out: OutputStream) {
        val crateNames = HashMap<Long, MutableList<String>>()
        for (c in library.crates().filter { it.kind == Crate.KIND_USER }) {
            for (t in library.crateTracks(c.id)) crateNames.getOrPut(t.id) { ArrayList() }.add(c.name)
        }
        val sb = StringBuilder("uri,artist,title,album,label,genre,bpm,musical_key,energy,tags,crates\r\n")
        for (t in library.allTracks()) {
            val row = listOf(
                t.uri, t.artist, t.title, t.album, t.label, t.genre,
                if (t.bpm > 0) "%.2f".format(java.util.Locale.ROOT, t.bpm) else "",
                t.musicalKey, if (t.energy > 0) t.energy.toString() else "", t.tags,
                crateNames[t.id].orEmpty().joinToString("|"),
            )
            sb.append(row.joinToString(",") { csv(it) }).append("\r\n")
        }
        out.write(sb.toString().toByteArray(Charsets.UTF_8))
        out.flush()
    }

    private fun csv(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    // ---- import ---------------------------------------------------------

    fun import(library: Library, input: InputStream): Report {
        val root = JSONObject(input.readBytes().toString(Charsets.UTF_8))
        require(root.optString("format") == FORMAT) { "not a TurnTablet library file" }
        val fileTracks = root.optJSONArray("tracks") ?: JSONArray()
        val matcher = Matcher(library.allTracks())
        val resolved = arrayOfNulls<Long>(fileTracks.length())
        var matched = 0
        var notFound = 0
        val missing = ArrayList<String>()
        library.inTransaction {
            for (i in 0 until fileTracks.length()) {
                val f = fileTracks.optJSONObject(i) ?: continue
                val t = matcher.find(
                    f.optString("uri"), f.optString("artist"), f.optString("title"), f.optDouble("duration", 0.0),
                )
                if (t == null) {
                    notFound++
                    if (missing.size < 20) missing.add("${f.optString("artist")} - ${f.optString("title")}")
                    continue
                }
                resolved[i] = t.id
                matched++
                merge(library, t, f)
            }
        }
        var crates = 0
        val fileCrates = root.optJSONArray("crates") ?: JSONArray()
        for (i in 0 until fileCrates.length()) {
            val c = fileCrates.optJSONObject(i) ?: continue
            val name = c.optString("name")
            val idx = c.optJSONArray("tracks") ?: continue
            if (name.isBlank()) continue
            val ids = ArrayList<Long>()
            for (j in 0 until idx.length()) resolved.getOrNull(idx.optInt(j, -1))?.let { ids.add(it) }
            val crateId = library.crateNamed(name)
            if (crateId <= 0) continue
            library.addAllToCrate(crateId, ids)
            val col = c.optInt("color", 0)
            if (col in 1..8) library.setCrateColor(crateId, col)
            crates++
        }
        // Saved searches (T-062); a name already in use keeps its existing term.
        val fileSmart = root.optJSONArray("smartCrates") ?: JSONArray()
        for (i in 0 until fileSmart.length()) {
            val sc = fileSmart.optJSONObject(i) ?: continue
            library.saveSmartCrate(sc.optString("name"), sc.optString("term"))
        }
        // Played history (T-069): merge, skipping plays that are already there.
        val fileHistory = root.optJSONArray("history")
        if (fileHistory != null) {
            library.inTransaction {
                for (i in 0 until fileHistory.length()) {
                    val h = fileHistory.optJSONObject(i) ?: continue
                    val tid = resolved.getOrNull(h.optInt("track", -1)) ?: continue
                    library.addHistoryIfMissing(tid, h.optLong("at", 0L), h.optLong("session", 0L))
                }
            }
        }
        return Report(crates, matched, notFound, missing)
    }

    /** Merge one file track into its library row. Writes only what differs. */
    private fun merge(library: Library, t: TrackEntry, f: JSONObject) {
        val fileTags = f.optString("tags")
        if (fileTags.isNotBlank()) {
            val merged = normaliseTags(t.tags + " " + fileTags)
            if (merged != t.tags) library.setTags(t.id, merged)
        }
        val energy = f.optInt("energy", 0).coerceIn(0, 5)
        if (energy != 0 && energy != t.energy) library.setEnergy(t.id, energy)
        val key = f.optString("musicalKey")
        if (key.isNotBlank() && key != t.musicalKey) library.setMusicalKey(t.id, key)
        val bpm = f.optDouble("bpm", 0.0)
        if (bpm > 0) {
            val first = if (f.has("firstBeat")) f.optDouble("firstBeat", t.firstBeat) else t.firstBeat
            if (bpm != t.bpm || first != t.firstBeat || !t.analyzed) {
                library.updateAnalysis(t.id, bpm, first, t.peak, 0.0)
            }
        }
        val cues = f.optJSONArray("cues")
        if (cues != null) {
            val have = library.cues(t.id).associateBy { it.index }
            for (k in 0 until cues.length()) {
                val c = cues.optJSONObject(k) ?: continue
                val idx = c.optInt("index", -1)
                if (idx < 0) continue
                val pos = c.optDouble("position", 0.0)
                val label = c.optString("label")
                val old = have[idx]
                if (old == null || old.position != pos || old.label != label) library.setCue(t.id, idx, pos, label)
            }
        }
        // Memory points (T-082): added when missing, existing ones never changed.
        val mem = f.optJSONArray("memory")
        if (mem != null) {
            val points = ArrayList<MemoryPoint>()
            for (k in 0 until mem.length()) {
                val m = mem.optJSONObject(k) ?: continue
                val pos = m.optDouble("position", -1.0)
                if (pos.isNaN() || pos < 0) continue
                val end = if (m.has("loopEnd")) m.optDouble("loopEnd", -1.0) else -1.0
                points.add(
                    MemoryPoint(
                        time = pos,
                        loopEnd = if (end > pos) end else null,
                        label = m.optString("label"),
                        colour = m.optInt("colour", 0).coerceIn(0, 8),
                    ),
                )
            }
            library.mergeMemoryPoints(t.id, points)
        }
    }
}

/**
 * Automatic backup (T-068) into a folder the user picked once (SAF tree), so the
 * files outlive an uninstall. Everything here only READS the library; failures
 * are returned as text and never thrown to the caller.
 */
object AutoBackup {

    const val KEY_URI = "auto_backup_uri"
    const val KEY_LAST = "auto_backup_last"
    const val KEY_HASH = "auto_backup_hash"
    const val KEY_SEEN_INSTALL = "auto_backup_seen_install"
    const val KEEP = 14
    private const val MIN_INTERVAL_MS = 3_600_000L
    // Strict on purpose: only files this feature wrote are ever deleted.
    private val NAME = Regex("""turntablet-backup-\d{4}-\d{2}-\d{2}\.json""")

    fun folderLabel(context: Context, uri: String): String {
        if (uri.isEmpty()) return ""
        val u = Uri.parse(uri)
        return runCatching { DocumentFile.fromTreeUri(context, u)?.name }.getOrNull()
            ?: u.lastPathSegment.orEmpty()
    }

    private fun installStamp(context: Context): Long = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
    }.getOrDefault(0L)

    private fun writeTo(context: Context, dir: DocumentFile, name: String, mime: String, write: (OutputStream) -> Unit) {
        val file = dir.findFile(name) ?: dir.createFile(mime, name)
            ?: throw java.io.IOException("cannot create $name")
        val out = context.contentResolver.openOutputStream(file.uri, "wt")
            ?: throw java.io.IOException("cannot open $name")
        out.use { write(it) }
    }

    /**
     * Runs BEFORE the library database is opened: if the app was just
     * (re)installed, copies the raw library.db (and its WAL) into the folder so
     * a schema upgrade can never be the only copy. Read-only on the database;
     * returns without throwing.
     */
    fun preUpgradeSnapshot(context: Context, settings: Settings) {
        try {
            val uri = settings.getString(KEY_URI, "")
            if (uri.isEmpty()) return
            if (settings.getLong(KEY_SEEN_INSTALL, 0L) == installStamp(context)) return
            val db = context.getDatabasePath("library.db")
            if (!db.exists()) return
            val ver = runCatching {
                android.database.sqlite.SQLiteDatabase.openDatabase(
                    db.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY,
                ).use { it.version }
            }.getOrDefault(0)
            val dir = DocumentFile.fromTreeUri(context, Uri.parse(uri)) ?: return
            val base = "turntablet-backup-pre-upgrade-v$ver-${java.time.LocalDate.now()}"
            writeTo(context, dir, "$base.db", "application/octet-stream") { out ->
                db.inputStream().use { it.copyTo(out) }
            }
            val wal = java.io.File(db.path + "-wal")
            if (wal.exists() && wal.length() > 0) {
                writeTo(context, dir, "$base.db-wal", "application/octet-stream") { out ->
                    wal.inputStream().use { it.copyTo(out) }
                }
            }
            android.util.Log.i("TurnTablet", "Pre-upgrade library snapshot written: $base")
        } catch (e: Throwable) {
            android.util.Log.w("TurnTablet", "Pre-upgrade snapshot failed: ${e.message}")
        }
    }

    /** Called once the library is open (so any upgrade has run): marks this install as seen. */
    fun noteInstall(context: Context, settings: Settings) {
        settings.putLong(KEY_SEEN_INSTALL, installStamp(context))
    }

    /**
     * Writes today's backup if the library content differs from the last one
     * written and the last one is over an hour old (or [force]). Returns a
     * status line, or null when nothing was due.
     */
    fun backupIfChanged(
        context: Context, library: Library, settings: Settings, force: Boolean = false, kept: Set<String> = emptySet(),
    ): String? {
        val uri = settings.getString(KEY_URI, "")
        if (uri.isEmpty()) return null
        val now = System.currentTimeMillis()
        if (!force && now - settings.getLong(KEY_LAST, 0L) < MIN_INTERVAL_MS) return null
        return try {
            val bytes = java.io.ByteArrayOutputStream().also { LibraryBackup.export(library, it, kept) }.toByteArray()
            // The export timestamp is the only part that changes with no edit.
            val stable = bytes.toString(Charsets.UTF_8).lineSequence()
                .filterNot { it.trimStart().startsWith("\"exported\"") }.joinToString("\n")
            val hash = stable.hashCode().toString() + ":" + stable.length
            if (hash == settings.getString(KEY_HASH, "")) return null
            val dir = DocumentFile.fromTreeUri(context, Uri.parse(uri))
                ?: throw java.io.IOException("backup folder unavailable")
            val name = "turntablet-backup-${java.time.LocalDate.now()}.json"
            writeTo(context, dir, name, "application/json") { it.write(bytes) }
            settings.putString(KEY_HASH, hash)
            settings.putLong(KEY_LAST, now)
            prune(dir)
            "Library backup written: $name"
        } catch (e: Throwable) {
            "Library backup failed: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    /** Keeps the newest [KEEP] dated backups; touches nothing else in the folder. */
    private fun prune(dir: DocumentFile) {
        val ours = dir.listFiles().filter { f -> f.isFile && f.name?.let { NAME.matches(it) } == true }
            .sortedByDescending { it.name }
        for (old in ours.drop(KEEP)) runCatching { old.delete() }
    }
}
