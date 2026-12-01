package com.turntablet.dvs.data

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

    fun export(library: Library, out: OutputStream) {
        val userCrates = library.crates().filter { it.kind == Crate.KIND_USER }
        val members = userCrates.map { c -> c to library.crateTracks(c.id) }
        val cues = library.allCues()
        val wanted = LinkedHashMap<Long, TrackEntry>()
        for ((_, ts) in members) for (t in ts) wanted.putIfAbsent(t.id, t)
        for (t in library.allTracks()) {
            if (t.tags.isNotEmpty() || t.energy != 0 || cues.containsKey(t.id)) wanted.putIfAbsent(t.id, t)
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
            val cs = JSONArray()
            for (c in cues[id].orEmpty()) {
                cs.put(JSONObject().put("index", c.index).put("position", c.position).put("label", c.label))
            }
            o.put("cues", cs)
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
        val root = JSONObject()
            .put("format", FORMAT).put("version", 1).put("exported", Instant.now().toString())
            .put("tracks", tracks).put("crates", crates).put("smartCrates", smart)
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
    }
}
