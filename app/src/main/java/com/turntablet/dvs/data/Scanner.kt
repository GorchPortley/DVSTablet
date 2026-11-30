package com.turntablet.dvs.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import android.provider.DocumentsContract
import java.security.MessageDigest
import java.text.Normalizer

/** Imports audio files from a folder the user picked into the library. */
object Scanner {
    private const val TAG = "TurnTablet"

    private val audioExtensions = setOf(
        "mp3", "m4a", "aac", "flac", "wav", "aif", "aiff", "ogg", "opus", "wma", "mp4",
    )

    private fun isSkippedDir(name: String): Boolean {
        val lower = name.lowercase()
        return lower in setOf("pioneer", "system volume information", "lost.dir") || name.startsWith(".")
    }

    private fun isSkippedFile(name: String): Boolean {
        return name.startsWith("._")
    }

    /** One entry of a directory listing: its document id, NFC-normalised name and kind. */
    class Child(val docId: String, val name: String, val isDir: Boolean) {
        fun uri(treeUri: Uri): Uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
    }

    /**
     * Lists one directory with a single children query that also returns the
     * display names (DocumentFile.listFiles() asks the provider again for each
     * child's name and type). Names are NFC-normalised so sticks prepared on a
     * Mac (decomposed accents) match the composed names rekordbox stores.
     * Null if the query failed, so a caller can tell that from an empty folder.
     */
    fun listChildren(context: Context, treeUri: Uri, dirDocId: String): List<Child>? = try {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dirDocId)
        context.contentResolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            ),
            null, null, null,
        )?.use { c ->
            val out = ArrayList<Child>(c.count)
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                out.add(
                    Child(
                        c.getString(0),
                        Normalizer.normalize(name, Normalizer.Form.NFC),
                        c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR,
                    ),
                )
            }
            out
        }
    } catch (e: Exception) {
        Log.w(TAG, "cannot list $dirDocId: ${e.message}")
        null
    }

    /** Display name of the tree's root document, or null if it will not say. */
    fun rootName(context: Context, treeUri: Uri, rootId: String): String? = try {
        val doc = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
        context.contentResolver.query(
            doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null,
        )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    } catch (e: Exception) {
        null
    }

    /** Stable per-URI cache key, used to name the decoded PCM and waveform. */
    fun cacheKey(uri: String): String {
        val d = MessageDigest.getInstance("SHA-1").digest(uri.toByteArray())
        return d.joinToString("") { "%02x".format(it) }.take(32)
    }

    /**
     * Walks [treeUri] and adds everything that looks like audio.
     * @return number of tracks added or updated.
     */
    fun scanTree(
        context: Context,
        treeUri: Uri,
        library: Library,
        onProgress: ((found: Int, current: String) -> Unit)? = null,
    ): Int {
        val rootId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return 0
        val sourceId = library.addSource(
            treeUri.toString(),
            rootName(context, treeUri, rootId) ?: displayNameOf(treeUri),
            Source.KIND_FOLDER,
        )
        var count = 0
        val stack = ArrayDeque<String>()
        stack.add(rootId)

        while (stack.isNotEmpty()) {
            val children = listChildren(context, treeUri, stack.removeFirst()) ?: continue
            for (f in children) {
                if (f.isDir) {
                    if (!isSkippedDir(f.name)) {
                        stack.add(f.docId)
                    }
                    continue
                }
                val name = f.name
                if (isSkippedFile(name)) continue
                val ext = name.substringAfterLast('.', "").lowercase()
                if (ext !in audioExtensions) continue

                if (importFile(context, f.uri(treeUri), name, library, sourceId)) {
                    count++
                    onProgress?.invoke(count, name)
                }
            }
        }
        return count
    }

    /** A readable name for a tree we could not open, from its document id. */
    fun displayNameOf(treeUri: Uri): String {
        val s = treeUri.toString()
        val decoded = Uri.decode(s.substringAfterLast("/tree/"))
        return decoded.substringAfterLast(':').substringAfterLast('/')
            .ifBlank { decoded.substringBefore(':') }
            .ifBlank { "Folder" }
    }

    /**
     * Re-walks every folder already imported and picks up anything new.
     *
     * Only URIs the library has never seen are read: pulling tags with
     * MediaMetadataRetriever costs tens of milliseconds a file, so touching
     * every known track would make opening the library crawl once the
     * collection is any size. Enumerating the tree is comparatively cheap.
     *
     * @return number of newly added tracks.
     */
    data class RescanResult(val added: Int, val removed: Int)

    fun rescanKnownFolders(
        context: Context,
        library: Library,
        onProgress: ((found: Int, current: String) -> Unit)? = null,
    ): RescanResult {
        val known = library.allUris()
        var added = 0
        var removed = 0
        for (source in library.sources()) {
            // A Plex source is not a folder tree; it is refreshed by its own sync.
            if (source.kind == Source.KIND_PLEX) continue
            val treeUri = runCatching { Uri.parse(source.uri) }.getOrNull() ?: continue
            val rootId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
                ?: continue
            val seen = HashSet<String>()
            var walkFailed = false
            val stack = ArrayDeque<String>()
            stack.add(rootId)
            while (stack.isNotEmpty()) {
                val children = listChildren(context, treeUri, stack.removeFirst())
                if (children == null) {
                    // A directory that would not list means this walk is
                    // incomplete, so nothing may be pruned from it.
                    walkFailed = true
                    continue
                }
                for (f in children) {
                    if (f.isDir) {
                        if (!isSkippedDir(f.name)) {
                            stack.add(f.docId)
                        }
                        continue
                    }
                    val name = f.name
                    if (isSkippedFile(name)) continue
                    if (name.substringAfterLast('.', "").lowercase() !in audioExtensions) continue
                    val fileUri = f.uri(treeUri)
                    val uri = fileUri.toString()
                    seen.add(uri)
                    if (uri in known) continue
                    if (importFile(context, fileUri, name, library, source.id)) {
                        added++
                        onProgress?.invoke(added, name)
                    }
                }
            }

            // Drop rows whose file has gone - but only when the whole tree
            // listed cleanly and actually produced files. An unplugged USB
            // stick or a permission that has lapsed reads as an empty folder,
            // and must never be taken as "the user deleted their library".
            if (!walkFailed && seen.isNotEmpty()) {
                val prefix = Library.documentPrefixOf(source.uri) ?: continue
                for ((id, uri) in library.tracksUnder(prefix)) {
                    if (uri !in seen) {
                        library.deleteTrack(id)
                        removed++
                    }
                }
            }
        }
        return RescanResult(added, removed)
    }

    /** Reads tags and inserts one file. Returns false if it could not be read. */
    fun importFile(
        context: Context,
        uri: Uri,
        fallbackName: String,
        library: Library,
        sourceId: Long = 0,
    ): Boolean {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(context, uri)

            val title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.takeIf { it.isNotBlank() }
                ?: fallbackName.substringBeforeLast('.')
            val artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?: mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                ?: ""
            val album = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM) ?: ""
            val genre = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE) ?: ""
            val durationMs =
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val uriString = uri.toString()
            val existing = library.findByUri(uriString)
            // METADATA_KEY_SAMPLERATE is API 31+, so it is always absent on the
            // API 30 tablet: keep the stored rate and let the decoder set the real one.
            val rate = existing?.rate ?: 44100
            if (existing != null && existing.title == title && existing.artist == artist &&
                existing.album == album && existing.genre == genre &&
                existing.duration == durationMs / 1000.0 &&
                (sourceId == 0L || existing.sourceId == sourceId)
            ) return true
            library.upsertTrack(
                TrackEntry(
                    id = existing?.id ?: 0,
                    uri = uriString,
                    key = cacheKey(uriString),
                    title = title,
                    artist = artist,
                    album = album,
                    genre = genre,
                    duration = durationMs / 1000.0,
                    rate = rate,
                    bpm = existing?.bpm ?: 0.0,
                    firstBeat = existing?.firstBeat ?: 0.0,
                    musicalKey = existing?.musicalKey ?: "",
                    peak = existing?.peak ?: 0.0,
                    analyzed = existing?.analyzed ?: false,
                    addedAt = existing?.addedAt ?: System.currentTimeMillis(),
                    sourceId = if (sourceId != 0L) sourceId else (existing?.sourceId ?: 0L),
                ),
            )
            true
        } catch (e: Exception) {
            Log.w(TAG, "could not read $uri: ${e.message}")
            false
        } finally {
            runCatching { mmr.release() }
        }
    }
}
