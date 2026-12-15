package com.turntablet.dvs.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32

/**
 * Prepares a rekordbox USB stick: copies the audio under `/Contents`, writes
 * one `ANLZ0000.DAT` per track under `/PIONEER/USBANLZ` and, last of all,
 * `/PIONEER/rekordbox/export.pdb` - so a stick pulled mid-export has no
 * database pointing at files that are not there.
 *
 * All I/O goes through the Storage Access Framework, because on Android 11 a
 * USB stick is only writable through a document tree the user picked.
 */
object RekordboxExport {

    /** One track to export, with where to read its audio from. */
    data class Item(
        val track: TrackEntry,
        /** A content:// document or a file:// in the Plex offline store. */
        val source: Uri,
        /** Our cue slots; slots 0-7 become hot cues A-H. */
        val cues: List<CuePoint> = emptyList(),
        /** Loads our three-band analysis waveform, or null if the track was never analysed. */
        val waveform: () -> Waveform? = { null },
        /** rekordbox colour id 0-8: the colour of the first coloured crate holding the track. */
        val color: Int = 0,
        /** Memory cues and saved loops (T-082), written to the memory lists. */
        val memory: List<MemoryPoint> = emptyList(),
    )

    /** Our memory points as the ANLZ writer's memory entries; loop lengths in beats from [bpm]. */
    fun memoryCues(memory: List<MemoryPoint>, bpm: Double): List<RekordboxAnlzWriter.Cue> = memory.map { m ->
        val (num, den) = if (m.isLoop) RekordboxAnlzWriter.loopBeats(m.loopEnd!! - m.time, bpm) else (0 to 0)
        RekordboxAnlzWriter.Cue(0, m.time, m.label, if (m.isLoop) m.loopEnd else null, m.colour, num, den)
    }

    data class Result(
        val tracks: Int = 0,
        val playlists: Int = 0,
        /** "title (why)" for every track left out. */
        val skipped: List<String> = emptyList(),
        val flac: Int = 0,
        val noGrid: Int = 0,
        val cancelled: Boolean = false,
        val error: String? = null,
        /** Tracks whose audio was already on the stick in full, so not copied again. */
        val reused: Int = 0,
    )

    /** Written last; marks a stick we made, so a later export may rewrite its database. */
    const val MARKER_PATH = "/PIONEER/turntablet.json"

    /** rekordbox-made files that describe a previous export; removed on each export. */
    private val STALE_REKORDBOX_FILES = listOf(
        "exportLibrary.db", "exportLibrary.db-shm", "exportLibrary.db-wal", "exportExt.pdb",
    )

    /** Folder separator inside a crate name, as the rekordbox import flattens folders. */
    const val FOLDER_SEP = " / "

    /**
     * Turns crate names and their track ids into the playlist tree: one folder
     * per distinct prefix path, the last part of each name as the playlist.
     * Folders and playlists share one id sequence from 1, parents before
     * children, siblings sorted by name (crate order breaks ties).
     */
    fun buildPlaylists(lists: List<Pair<String, List<Int>>>): List<RekordboxPdbWriter.Playlist> {
        class Node(val name: String, val isFolder: Boolean, val trackIds: List<Int> = emptyList()) {
            val children = ArrayList<Node>()
        }
        val root = Node("", true)
        for ((name, ids) in lists) {
            val parts = name.split(FOLDER_SEP).map { it.trim() }.filter { it.isNotEmpty() }
                .ifEmpty { listOf("TurnTablet") }
            var cur = root
            for (part in parts.dropLast(1)) {
                val parent = cur
                cur = parent.children.firstOrNull { it.isFolder && it.name == part }
                    ?: Node(part, true).also { parent.children.add(it) }
            }
            cur.children.add(Node(parts.last(), false, ids))
        }
        val out = ArrayList<RekordboxPdbWriter.Playlist>()
        fun walk(n: Node, parentId: Int) {
            for (c in n.children.sortedBy { it.name.lowercase() }) {
                val id = out.size + 1
                out.add(RekordboxPdbWriter.Playlist(id, c.name, c.trackIds, parentId, c.isFolder))
                if (c.isFolder) walk(c, id)
            }
        }
        walk(root, 0)
        return out
    }

    private const val MAX_PATH = 240
    private val FAT_ILLEGAL = "\\/:*?\"<>|".toSet()

    // ---- naming (pure, unit tested) ---------------------------------------

    /**
     * Makes [name] safe as one FAT32/exFAT path component: illegal and
     * control characters become `_`, trailing dots and spaces go (Windows
     * and the players drop them), and it is cut to [max] characters.
     */
    fun sanitize(name: String, max: Int = 80): String {
        val clean = buildString {
            for (c in name) append(if (c in FAT_ILLEGAL || c.code < 0x20 || c.code == 0x7f) '_' else c)
        }.trim()
        val cut = (if (clean.length > max) clean.substring(0, max) else clean).trimEnd('.', ' ')
        return cut.ifEmpty { "_" }
    }

    /** `/Contents/<Artist>/<Album>/<file>`, kept under [MAX_PATH] characters. */
    fun contentsPath(artist: String, album: String, fileName: String): String {
        val a = sanitize(artist.ifBlank { "Unknown Artist" }, 60)
        val b = sanitize(album.ifBlank { "Unknown Album" }, 60)
        val dir = "/Contents/$a/$b/"
        val rawExt = fileName.substringAfterLast('.', "")
        val ext = if (rawExt.isEmpty()) "" else ".${sanitize(rawExt, 8)}"
        val base = if (rawExt.isEmpty()) fileName else fileName.substringBeforeLast('.')
        val room = (MAX_PATH - dir.length - ext.length).coerceAtLeast(8)
        return dir + sanitize(base.ifBlank { "Track" }, room) + ext
    }

    /** [path], or `name (2).ext` and so on if another track already took it. */
    fun uniquePath(path: String, taken: MutableSet<String>): String {
        var p = path
        var n = 2
        while (!taken.add(p.lowercase())) {
            val dot = path.lastIndexOf('.')
            p = if (dot > path.lastIndexOf('/')) "${path.substring(0, dot)} ($n)${path.substring(dot)}"
            else "$path ($n)"
            n++
        }
        return p
    }

    /**
     * `/PIONEER/USBANLZ/P<3 hex>/<8 hex>/ANLZ0000.DAT`. rekordbox derives the
     * folders from a hash of the track; players only follow the path stored
     * in the database, so any stable unique pair will do.
     */
    fun analyzePath(filePath: String, taken: MutableSet<String>): String {
        val crc = CRC32().apply { update(filePath.toByteArray(Charsets.UTF_8)) }.value.toInt()
        var c = crc
        while (true) {
            val p = "/PIONEER/USBANLZ/P%03X/%08X/ANLZ0000.DAT".format((c ushr 20) and 0xfff, c)
            if (taken.add(p)) return p
            c++
        }
    }

    // ---- the stick ---------------------------------------------------------

    /** Directory and file lookups on the stick, one listing per directory. */
    private class Stick(private val context: Context, private val root: DocumentFile) {
        private val dirs = HashMap<String, DocumentFile>()
        private val listings = HashMap<String, MutableMap<String, DocumentFile>>()

        private fun listing(dir: DocumentFile): MutableMap<String, DocumentFile> =
            listings.getOrPut(dir.uri.toString()) {
                dir.listFiles().associateByTo(HashMap()) { (it.name ?: "").lowercase() }
            }

        fun dir(path: String): DocumentFile {
            var cur = root
            var key = ""
            for (part in path.split('/')) {
                if (part.isEmpty()) continue
                key += "/" + part.lowercase()
                val parent = cur
                cur = dirs.getOrPut(key) {
                    val l = listing(parent)
                    val found = l[part.lowercase()]
                    if (found != null && found.isDirectory) {
                        found
                    } else {
                        val made = parent.createDirectory(part) ?: throw IOException("cannot create folder $part")
                        if (made.name != part) throw IOException("stick renamed folder $part to ${made.name}")
                        l[part.lowercase()] = made
                        made
                    }
                }
            }
            return cur
        }

        fun find(dir: DocumentFile, name: String): DocumentFile? = listing(dir)[name.lowercase()]

        /** A fresh, empty file [name] in [dir], replacing any old one. */
        fun create(dir: DocumentFile, name: String): DocumentFile {
            find(dir, name)?.let { it.delete(); listing(dir).remove(name.lowercase()) }
            val f = dir.createFile("application/octet-stream", name) ?: throw IOException("cannot create $name")
            if (f.name != name) {
                f.delete()
                throw IOException("stick renamed $name to ${f.name}")
            }
            listing(dir)[name.lowercase()] = f
            return f
        }

        fun writeBytes(path: String, data: ByteArray) {
            val f = create(dir(path.substringBeforeLast('/')), path.substringAfterLast('/'))
            writeSynced(context, f.uri, path) { it.write(data) }
        }

        /**
         * Writes [data] to [path] through `<path>.tmp` and a rename, so a stick
         * pulled part way never holds a half-written file under the real name.
         */
        fun replace(path: String, data: ByteArray) {
            writeBytes("$path.tmp", data)
            val dir = dir(path.substringBeforeLast('/'))
            val name = path.substringAfterLast('/')
            val tmpFile = find(dir, "$name.tmp") ?: throw IOException("cannot write $path")
            find(dir, name)?.delete()
            listings.remove(dir.uri.toString())
            if (!tmpFile.renameTo(name) || dir.findFile(name) == null) throw IOException("cannot rename $name")
            listings.remove(dir.uri.toString())
        }

        /** Deletes [path] if it exists. */
        fun delete(path: String) {
            val d = dir(path.substringBeforeLast('/'))
            val name = path.substringAfterLast('/')
            find(d, name)?.let { it.delete(); listing(d).remove(name.lowercase()) }
        }

        fun exists(path: String): Boolean {
            var cur = root
            for (part in path.split('/')) {
                if (part.isEmpty()) continue
                cur = listing(cur)[part.lowercase()] ?: return false
            }
            return true
        }
    }

    /** True when the stick already carries a rekordbox database. */
    fun hasExport(context: Context, treeUri: Uri): Boolean {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return false
        return Stick(context, root).exists(RekordboxPdb.DB_PATH)
    }

    /** True when the stick has a database that is not ours (made by rekordbox): never overwrite it. */
    fun foreignExport(context: Context, treeUri: Uri): Boolean {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return false
        val stick = Stick(context, root)
        return stick.exists(RekordboxPdb.DB_PATH) && !stick.exists(MARKER_PATH)
    }

    private data class SourceInfo(val name: String, val size: Long)

    private fun sourceInfo(context: Context, uri: Uri): SourceInfo? {
        if (uri.scheme == "file") {
            val f = File(uri.path ?: return null)
            return if (f.isFile && f.length() > 0) SourceInfo(f.name, f.length()) else null
        }
        return try {
            context.contentResolver.query(
                uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null,
            )?.use { c ->
                if (!c.moveToFirst()) null
                else SourceInfo(c.getString(0) ?: "", if (c.isNull(1)) 0 else c.getLong(1))
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Duration in seconds from the file's own header, for tracks never analysed. */
    private fun probeDuration(context: Context, uri: Uri): Double {
        val r = MediaMetadataRetriever()
        return try {
            if (uri.scheme == "file") r.setDataSource(uri.path) else r.setDataSource(context, uri)
            (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000.0
        } catch (e: Exception) {
            0.0
        } finally {
            runCatching { r.release() }
        }
    }

    /**
     * Opens [uri] on the stick truncated ("wt": plain "w" may leave the old
     * tail when a shorter file replaces a longer one), runs [body], then
     * fsyncs before closing. Without the sync, Android's FAT driver keeps the
     * file sizes and FAT in its cache; a stick pulled soon after "export
     * done" then held 0-byte files and the data ended up in LOST.DIR (seen
     * on Adrian's stick, 2026-12-15).
     */
    private inline fun writeSynced(context: Context, uri: Uri, what: String, body: (java.io.OutputStream) -> Unit) {
        val pfd = context.contentResolver.openFileDescriptor(uri, "wt") ?: throw IOException("cannot write $what")
        pfd.use { p ->
            java.io.FileOutputStream(p.fileDescriptor).use { o ->
                body(o)
                o.flush()
                p.fileDescriptor.sync()
            }
        }
    }

    /** Copies [from] to [to]; false if [isCancelled] stopped it part way. */
    private fun copy(context: Context, from: Uri, to: Uri, isCancelled: () -> Boolean): Boolean {
        val input = context.contentResolver.openInputStream(from) ?: throw IOException("cannot read source")
        input.use { i ->
            var cancelled = false
            writeSynced(context, to, "to stick") { o ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    if (isCancelled()) { cancelled = true; break }
                    val n = i.read(buf)
                    if (n < 0) break
                    o.write(buf, 0, n)
                }
            }
            if (cancelled) return false
        }
        return true
    }

    /**
     * Exports [lists] (crate name to items; a " / " in the name makes folders)
     * as playlists. Each track is copied once however many lists hold it.
     * Blocking; call from a background thread. [progress] gets (done, total, title).
     */
    fun export(
        context: Context,
        treeUri: Uri,
        lists: List<Pair<String, List<Item>>>,
        isCancelled: () -> Boolean,
        progress: (Int, Int, String) -> Unit,
    ): Result {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return Result(error = "that is not a folder")
        val stick = Stick(context, root)
        if (stick.exists(RekordboxPdb.DB_PATH) && !stick.exists(MARKER_PATH)) {
            return Result(error = "stick already has a rekordbox library")
        }

        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val takenPaths = HashSet<String>()
        val takenAnlz = HashSet<String>()
        val pdbTracks = ArrayList<RekordboxPdbWriter.Track>()
        val idOf = HashMap<Long, Int>()  // library id -> pdb id, so a repeat costs no second copy
        val skipped = ArrayList<String>()
        var flac = 0
        var noGrid = 0
        var failuresInARow = 0
        var reused = 0

        val unique = LinkedHashMap<Long, Item>()
        for ((_, its) in lists) for (it in its) unique.putIfAbsent(it.track.id, it)
        val items = unique.values.toList()

        for ((i, item) in items.withIndex()) {
            if (isCancelled()) return Result(pdbTracks.size, 0, skipped, flac, noGrid, cancelled = true)
            val t = item.track
            progress(i, items.size, t.title)

            val info = sourceInfo(context, item.source)
            if (info == null) { skipped.add("${t.title} (file missing)"); continue }
            val ext = info.name.substringAfterLast('.', "").lowercase()
            val fileType = RekordboxPdbWriter.fileTypeOf(ext)
            if (fileType == 0) { skipped.add("${t.title} (.$ext not playable)"); continue }

            try {
                val fileName = if (t.isPlex) "${t.title}.$ext" else info.name
                val path = uniquePath(contentsPath(t.artist, t.album, fileName), takenPaths)
                val dir = stick.dir(path.substringBeforeLast('/'))
                val name = path.substringAfterLast('/')
                // A stick pulled part way through keeps what was copied;
                // the next export skips files already there in full.
                val existing = stick.find(dir, name)
                if (existing != null && existing.length() == info.size) reused++
                if (existing == null || existing.length() != info.size) {
                    val target = stick.create(dir, name)
                    if (!copy(context, item.source, target.uri, isCancelled)) {
                        target.delete()
                        return Result(pdbTracks.size, 0, skipped, flac, noGrid, cancelled = true)
                    }
                }

                val duration = if (t.duration > 0) t.duration else probeDuration(context, item.source)
                val beats = RekordboxAnlzWriter.beatGrid(t.bpm, t.firstBeat, duration)
                if (beats.isEmpty()) noGrid++
                val anlz = analyzePath(path, takenAnlz)
                val cues = item.cues.filter { it.index in 0..7 }
                    .map { RekordboxAnlzWriter.Cue(it.index + 1, it.position, it.label) }
                val memory = memoryCues(item.memory, t.bpm)
                val wave = item.waveform()
                stick.writeBytes(anlz, RekordboxAnlzWriter.writeDat(path, beats, cues, wave, duration, memory))
                stick.writeBytes(
                    anlz.removeSuffix(".DAT") + ".EXT",
                    RekordboxAnlzWriter.writeExt(path, cues, wave, duration, memory),
                )
                // rekordbox 6 shows nothing for a track without its .2EX.
                stick.writeBytes(
                    anlz.removeSuffix(".DAT") + ".2EX",
                    RekordboxAnlzWriter.write2ex(path, wave, duration),
                )

                val id = pdbTracks.size + 1
                pdbTracks.add(
                    RekordboxPdbWriter.Track(
                        id = id,
                        title = t.title,
                        artist = t.artist,
                        album = t.album,
                        genre = t.genre,
                        key = t.musicalKey,
                        label = t.label,
                        bpm = t.bpm,
                        duration = Math.round(duration).toInt(),
                        sampleRate = t.rate,
                        bitrate = if (duration > 0) (info.size * 8 / duration / 1000).toInt() else 0,
                        fileSize = info.size,
                        fileType = fileType,
                        filePath = path,
                        analyzePath = anlz,
                        dateAdded = today.format(Date(if (t.addedAt > 0) t.addedAt else System.currentTimeMillis())),
                        comment = t.tags,
                        rating = t.energy,
                        color = item.color,
                    ),
                )
                idOf[t.id] = id
                if (fileType == RekordboxPdbWriter.FILE_FLAC) flac++
                failuresInARow = 0
            } catch (e: Exception) {
                skipped.add("${t.title} (${e.message ?: e.javaClass.simpleName})")
                // One odd file is worth skipping; a pulled stick is not worth
                // a failure per remaining track.
                if (++failuresInARow >= 3) {
                    return Result(pdbTracks.size, 0, skipped, flac, noGrid, error = "stick stopped accepting files")
                }
            }
        }

        if (isCancelled()) return Result(pdbTracks.size, 0, skipped, flac, noGrid, cancelled = true)
        if (pdbTracks.isEmpty()) return Result(0, 0, skipped, error = "nothing could be exported")
        val playlists = buildPlaylists(lists.map { (name, its) -> name to its.mapNotNull { idOf[it.track.id] } })
        try {
            stick.replace("/" + RekordboxPdb.DB_PATH, RekordboxPdbWriter.write(pdbTracks, playlists))
            // Files rekordbox derived from the previous export.pdb (its Device
            // Library Plus conversion and extension DB). Left behind, rekordbox
            // keeps showing the old export; it rebuilds them from the new one.
            for (n in STALE_REKORDBOX_FILES) runCatching { stick.delete("/PIONEER/rekordbox/$n") }
            val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
                .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(Date())
            stick.writeBytes(
                MARKER_PATH,
                """{"writer":"TurnTablet","exported":"$iso","version":1}""".toByteArray(Charsets.UTF_8),
            )
        } catch (e: IOException) {
            return Result(pdbTracks.size, 0, skipped, flac, noGrid, error = e.message ?: "cannot write the database", reused = reused)
        }
        return Result(pdbTracks.size, playlists.count { !it.isFolder }, skipped, flac, noGrid, reused = reused)
    }
}
