package com.turntablet.dvs.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import java.io.FileInputStream

/**
 * Imports a rekordbox-formatted USB stick: the track list from `export.pdb`,
 * the beat grid and cue points from the ANLZ files it points at, and the
 * playlists, which become crates.
 *
 * Speed matters here. A stick holds one ANLZ directory per track, so
 * resolving paths by listing directories costs one directory read per track
 * on top of the file reads - minutes on a real collection. Every path in the
 * database is known exactly, so document URIs are built directly instead
 * ([directUri]), and listing is only used as a fallback.
 */
object RekordboxImporter {
    private const val TAG = "TurnTablet"

    /** Tracks per DB transaction: few enough that the write lock is held well under a second. */
    private const val CHUNK = 100

    private class CueWrite(val slot: Int, val time: Double, val label: String)

    /** One track, files already read, ready to write. */
    private class Prepared(
        val rekordboxId: Int,
        val entry: TrackEntry,
        val haveGrid: Boolean,
        val hasCues: Boolean,
        val cueWrites: List<CueWrite>,
    )

    data class Result(
        val added: Int,
        val withGrid: Int,
        val withCues: Int,
        val playlists: Int,
        val missing: Int,
        val error: String? = null,
        /** Distinct reasons files could not be read, for the status line. */
        val problems: List<String> = emptyList(),
    )

    /**
     * Builds the document URI for a stick-absolute path without listing any
     * directory. SAF document ids inside a tree are the tree's own id with
     * the relative path appended, so this is exact when the provider follows
     * that convention and simply fails to open when it does not.
     */
    private fun directUri(treeUri: Uri, path: String): Uri? = runCatching {
        val treeDoc = DocumentsContract.getTreeDocumentId(treeUri) ?: return null
        val rel = path.trimStart('/')
        if (rel.isEmpty()) return null
        val base = if (treeDoc.endsWith(":") || treeDoc.endsWith("/")) treeDoc else "$treeDoc/"
        DocumentsContract.buildDocumentUriUsingTree(treeUri, base + rel)
    }.getOrNull()

    /** Falls back to walking the tree, caching one listing per directory. */
    private class TreeResolver(private val root: DocumentFile) {
        private val listings = HashMap<String, Map<String, DocumentFile>>()

        private fun listing(dir: DocumentFile): Map<String, DocumentFile> =
            listings.getOrPut(dir.uri.toString()) {
                runCatching { dir.listFiles() }.getOrNull()
                    ?.associateBy { (it.name ?: "").lowercase() }
                    ?: emptyMap()
            }

        fun resolve(path: String): DocumentFile? {
            var cur: DocumentFile = root
            for (part in path.split('/')) {
                if (part.isEmpty()) continue
                cur = listing(cur)[part.lowercase()] ?: return null
            }
            return cur
        }
    }

    private fun readAll(context: Context, uri: Uri): ByteArray? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
    }.getOrNull()

    /** The first [n] bytes of [uri] (fewer if the file is shorter), without reading the rest. */
    private fun readHead(context: Context, uri: Uri, n: Int): ByteArray? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { s ->
            val buf = ByteArray(n)
            var got = 0
            while (got < n) {
                val r = s.read(buf, got, n - got)
                if (r < 0) break
                got += r
            }
            buf.copyOf(got)
        }
    }.getOrNull()

    /** pdb header: a zero u4, then the little-endian page size, bounded as [RekordboxPdb.parse] does. */
    private fun looksLikePdbHeader(h: ByteArray): Boolean {
        if (h.size < 8) return false
        if (h[0].toInt() != 0 || h[1].toInt() != 0 || h[2].toInt() != 0 || h[3].toInt() != 0) return false
        val page = (h[4].toInt() and 0xff) or ((h[5].toInt() and 0xff) shl 8) or
            ((h[6].toInt() and 0xff) shl 16) or ((h[7].toInt() and 0xff) shl 24)
        return page in (0x28 + 0x24)..(1 shl 20)
    }

    /** `.EXT` cue lists only, streamed; null if the file cannot be opened. */
    private fun readCues(context: Context, uri: Uri): List<RekordboxAnlz.Cue>? = runCatching {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            // The channel shares pfd's descriptor; closing pfd is the only close needed.
            RekordboxAnlz.parseCues(FileInputStream(pfd.fileDescriptor).channel)
        }
    }.getOrNull()

    /** True if [treeUri] looks like a rekordbox stick. */
    fun looksLikeRekordbox(context: Context, treeUri: Uri): Boolean {
        directUri(treeUri, RekordboxPdb.DB_PATH)?.let {
            // Only the header: import() reads the whole file, once.
            val head = readHead(context, it, 64)
            if (head != null && looksLikePdbHeader(head)) return true
        }
        val root = runCatching { DocumentFile.fromTreeUri(context, treeUri) }.getOrNull()
            ?: return false
        return TreeResolver(root).resolve(RekordboxPdb.DB_PATH) != null
    }

    fun import(
        context: Context,
        treeUri: Uri,
        library: Library,
        onProgress: ((done: Int, total: Int, name: String) -> Unit)? = null,
    ): Result {
        val startedNs = System.nanoTime()
        val root = runCatching { DocumentFile.fromTreeUri(context, treeUri) }.getOrNull()
            ?: return Result(0, 0, 0, 0, 0, "could not open that folder")
        val resolver = TreeResolver(root)
        val problems = LinkedHashSet<String>()

        /** Direct URI first, listing second. */
        fun read(path: String): ByteArray? {
            directUri(treeUri, path)?.let { u ->
                readAll(context, u)?.let { return it }
            }
            return resolver.resolve(path)?.let { readAll(context, it.uri) }
        }

        /** Like [read], but streams only the cue lists out of an ANLZ file. */
        fun readExtCues(path: String): List<RekordboxAnlz.Cue>? {
            directUri(treeUri, path)?.let { u ->
                readCues(context, u)?.let { return it }
            }
            return resolver.resolve(path)?.let { readCues(context, it.uri) }
        }

        fun locate(path: String): Uri? {
            directUri(treeUri, path)?.let { u ->
                // Confirm it really opens; a built URI for a missing file
                // still looks valid until something reads it.
                runCatching {
                    context.contentResolver.openAssetFileDescriptor(u, "r")?.use { }
                }.onSuccess { return u }
            }
            return resolver.resolve(path)?.uri
        }

        val dbBytes = read(RekordboxPdb.DB_PATH)
            ?: return Result(0, 0, 0, 0, 0, "no ${RekordboxPdb.DB_PATH} here - not a rekordbox stick")

        val tracks = RekordboxPdb.parse(dbBytes)
        if (tracks.isEmpty()) return Result(0, 0, 0, 0, 0, "export.pdb held no tracks")

        val sourceId = library.addSource(
            treeUri.toString(),
            root.name ?: Scanner.displayNameOf(treeUri),
            Source.KIND_REKORDBOX,
        )

        var added = 0
        var withGrid = 0
        var withCues = 0
        var missing = 0
        // rekordbox track id -> our row id, for the playlists afterwards.
        val idMap = HashMap<Int, Long>()

        // Tracks whose files have been read, waiting for their DB writes.
        // Reading stays outside the transaction; the writes for each chunk
        // go in as one so the lock is held briefly, not once per statement.
        val pending = ArrayList<Prepared>(CHUNK)
        fun flush() {
            if (pending.isEmpty()) return
            library.inTransaction {
                for (p in pending) {
                    val rowId = library.upsertTrack(p.entry)
                    added++
                    if (p.haveGrid) withGrid++
                    if (rowId <= 0) continue
                    idMap[p.rekordboxId] = rowId
                    for (w in p.cueWrites) library.setCue(rowId, w.slot, w.time, w.label)
                    if (p.hasCues) withCues++
                }
            }
            pending.clear()
        }

        for ((i, t) in tracks.withIndex()) {
            onProgress?.invoke(i + 1, tracks.size, t.title)

            val audioUri = locate(t.filePath)
            if (audioUri == null) {
                missing++
                if (problems.size < 4) problems.add(t.filePath.substringBeforeLast('/'))
                continue
            }

            val uriString = audioUri.toString()
            val existing = library.findByUri(uriString)

            var analysis: RekordboxAnlz.Analysis? = null
            if (t.analyzePath.isNotEmpty()) {
                val dat = read(t.analyzePath)?.let { RekordboxAnlz.parse(it) }
                // The .EXT holds the nexus-2 cue list with colours and
                // comments, but is large - mostly waveform data we do not
                // want. Only pay for it when the .DAT had no cues to give,
                // and then stream just the cue sections out of it.
                val extCues = if (dat == null || dat.cues.isEmpty()) {
                    readExtCues(t.analyzePath.replace(Regex("\\.DAT$", RegexOption.IGNORE_CASE), ".EXT"))
                } else {
                    null
                }
                analysis = when {
                    dat == null -> extCues?.let { RekordboxAnlz.Analysis(emptyList(), it) }
                    extCues == null -> dat
                    else -> RekordboxAnlz.Analysis(beats = dat.beats, cues = dat.cues + extCues)
                }
            }

            val gridBpm = analysis?.gridBpm() ?: 0.0
            val bpm = if (gridBpm > 0) gridBpm else t.bpm
            val haveGrid = analysis?.beats?.isNotEmpty() == true

            val entry = TrackEntry(
                id = existing?.id ?: 0,
                uri = uriString,
                key = Scanner.cacheKey(uriString),
                title = t.title.ifEmpty { t.filePath.substringAfterLast('/').substringBeforeLast('.') },
                artist = t.artist,
                album = t.album,
                genre = t.genre,
                musicalKey = t.key,
                duration = if (t.duration > 0) t.duration.toDouble() else (existing?.duration ?: 0.0),
                rate = if (t.sampleRate > 0) t.sampleRate else (existing?.rate ?: 44100),
                bpm = if (bpm > 0) bpm else (existing?.bpm ?: 0.0),
                firstBeat = if (haveGrid) analysis!!.firstBeat(bpm) else (existing?.firstBeat ?: 0.0),
                peak = existing?.peak ?: 0.0,
                // A rekordbox grid is as good as our own analysis, so a
                // track that arrives with one does not need re-analysing.
                analyzed = haveGrid || (existing?.analyzed ?: false),
                addedAt = existing?.addedAt ?: System.currentTimeMillis(),
                sourceId = sourceId,
            )

            val cues = analysis?.cues.orEmpty()
            val cueWrites = ArrayList<CueWrite>()
            if (cues.isNotEmpty()) {
                // Eight slots. Hot cues keep their own letter; memory cues
                // fill whatever is left, in time order.
                val used = HashSet<Int>()
                for (c in cues.filter { it.hotCue in 1..8 }) {
                    cueWrites.add(CueWrite(c.hotCue - 1, c.time, c.comment))
                    used.add(c.hotCue - 1)
                }
                var next = 0
                for (c in cues.filter { it.hotCue == 0 }) {
                    while (next in used) next++
                    if (next > 7) break
                    cueWrites.add(CueWrite(next, c.time, c.comment))
                    used.add(next)
                }
            }

            pending.add(Prepared(t.id, entry, haveGrid, cues.isNotEmpty(), cueWrites))
            if (pending.size >= CHUNK) flush()
        }
        flush()

        val playlists = importPlaylists(dbBytes, idMap, library)

        Log.i(
            TAG,
            "rekordbox: $added tracks, $withGrid grids, $withCues cued, " +
                "$playlists playlists, $missing missing",
        )
        Log.i(TAG, "rekordbox import: $added tracks in ${(System.nanoTime() - startedNs) / 1_000_000} ms")
        return Result(added, withGrid, withCues, playlists, missing, null, problems.toList())
    }

    /**
     * Turns rekordbox playlists into crates. Folders in the playlist tree are
     * flattened into their path, so "House / Deep" stays distinguishable from
     * "Techno / Deep".
     */
    private fun importPlaylists(
        dbBytes: ByteArray,
        idMap: Map<Int, Long>,
        library: Library,
    ): Int {
        val tree = RekordboxPdb.parsePlaylistTree(dbBytes)
        val entries = RekordboxPdb.parsePlaylistEntries(dbBytes)
        if (tree.isEmpty() || entries.isEmpty()) return 0

        val byId = tree.associateBy { it.id }
        fun fullName(node: RekordboxPdb.PlaylistNode): String {
            val parts = ArrayList<String>()
            var cur: RekordboxPdb.PlaylistNode? = node
            val guard = HashSet<Int>()
            while (cur != null && guard.add(cur.id)) {
                parts.add(0, cur.name)
                cur = byId[cur.parentId]
            }
            return parts.joinToString(" / ")
        }

        // Crate order is the sort column. A wall-clock stamp per entry would
        // collide now that inserts are batched, so each entry gets base + its
        // position. The base is "now" so entries added to an existing crate by
        // a re-import still land after the ones already there.
        val sortBase = System.currentTimeMillis()
        var made = 0
        for (node in tree) {
            if (node.isFolder) continue
            val trackIds = entries[node.id].orEmpty()
                .sortedBy { it.first }
                .mapNotNull { idMap[it.second] }
            if (trackIds.isEmpty()) continue
            // One transaction per playlist: a commit per playlist, not per entry.
            val ok = library.inTransaction {
                val crateId = library.crateNamed(fullName(node).ifBlank { "Playlist ${node.id}" })
                if (crateId <= 0) return@inTransaction false
                for ((n, tid) in trackIds.withIndex()) library.addToCrate(crateId, tid, sortBase + n)
                true
            }
            if (ok) made++
        }
        return made
    }
}
