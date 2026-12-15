package com.turntablet.dvs.data

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.UUID

/** One way of reaching a server, as plex.tv advertises it. */
data class PlexConnection(val uri: String, val local: Boolean, val relay: Boolean)

data class PlexServer(
    val id: String,
    val name: String,
    val token: String,
    val connections: List<PlexConnection>,
)

/**
 * What the tablet remembers about Plex between runs. Kept in the app's
 * private preferences: the token is an account credential and must not end
 * up anywhere another app can read.
 */
class PlexPrefs(context: Context) {
    private val sp = context.getSharedPreferences("plex", Context.MODE_PRIVATE)

    private fun get(k: String) = sp.getString(k, "") ?: ""
    private fun put(k: String, v: String) = sp.edit().putString(k, v).apply()

    /** Identifies this install to Plex. Has to stay the same or every launch is a new device. */
    val clientId: String
        get() {
            val have = get("client_id")
            if (have.isNotEmpty()) return have
            val made = UUID.randomUUID().toString()
            put("client_id", made)
            return made
        }

    var userToken: String
        get() = get("user_token")
        set(v) = put("user_token", v)

    /** The address that last answered, so a load does not have to probe first. */
    var base: String
        get() = get("base")
        set(v) = put("base", v)

    /**
     * An address typed in by hand, tried before anything plex.tv advertises.
     * This is what makes Tailscale work: plex.tv only knows the server's LAN
     * and public addresses, never its tailnet one.
     */
    var address: String
        get() = get("address")
        set(v) = put("address", v)

    var server: PlexServer?
        get() {
            val raw = get("server")
            if (raw.isEmpty()) return null
            return runCatching {
                val o = JSONObject(raw)
                val conns = o.getJSONArray("connections")
                PlexServer(
                    o.getString("id"), o.getString("name"), o.getString("token"),
                    (0 until conns.length()).map {
                        val c = conns.getJSONObject(it)
                        PlexConnection(c.getString("uri"), c.optBoolean("local"), c.optBoolean("relay"))
                    },
                )
            }.getOrNull()
        }
        set(v) {
            if (v == null) {
                put("server", "")
                return
            }
            val conns = JSONArray()
            for (c in v.connections) {
                conns.put(JSONObject().put("uri", c.uri).put("local", c.local).put("relay", c.relay))
            }
            put(
                "server",
                JSONObject().put("id", v.id).put("name", v.name).put("token", v.token)
                    .put("connections", conns).toString(),
            )
        }

    /** Forgets the account. The typed address is kept; it is not a secret and is a pain to retype. */
    fun signOut() {
        userToken = ""
        base = ""
        server = null
    }
}

/**
 * The slice of the Plex HTTP API this app needs, over plain HttpURLConnection
 * so the build gains no dependency. Every call blocks; keep it off the UI thread.
 */
class PlexApi(private val clientId: String, private val thumbs: PlexThumbs? = null) {

    class HttpError(val code: Int) : IOException("HTTP $code")

    private fun open(
        url: String,
        token: String?,
        method: String = "GET",
        connectMs: Int = 6000,
        readMs: Int = 60000,
    ): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = connectMs
        c.readTimeout = readMs
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("X-Plex-Client-Identifier", clientId)
        c.setRequestProperty("X-Plex-Product", "TurnTablet")
        c.setRequestProperty("X-Plex-Version", "1.0")
        c.setRequestProperty("X-Plex-Platform", "Android")
        c.setRequestProperty("X-Plex-Device", Build.MODEL ?: "Tablet")
        c.setRequestProperty("X-Plex-Device-Name", "TurnTablet")
        // Sent as a header rather than in the URL so it never lands in a log line.
        if (!token.isNullOrEmpty()) c.setRequestProperty("X-Plex-Token", token)
        if (method == "POST") {
            c.doOutput = true
            c.setFixedLengthStreamingMode(0)
        }
        return c
    }

    private fun text(
        url: String,
        token: String?,
        method: String = "GET",
        connectMs: Int = 6000,
        readMs: Int = 60000,
    ): String {
        val c = open(url, token, method, connectMs, readMs)
        try {
            if (method == "POST") c.outputStream.close()
            val code = c.responseCode
            if (code !in 200..299) throw HttpError(code)
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    // ---- account ----------------------------------------------------------

    data class Pin(val id: Long, val code: String)

    /** Asks plex.tv for a short code the user types in at plex.tv/link. */
    fun createPin(): Pin {
        val o = JSONObject(text("https://plex.tv/api/v2/pins", null, "POST"))
        return Pin(o.getLong("id"), o.getString("code"))
    }

    /** The account token once the code has been entered; null until then. */
    fun checkPin(id: Long): String? {
        val o = JSONObject(text("https://plex.tv/api/v2/pins/$id", null))
        return o.optString("authToken", "").takeIf { it.isNotEmpty() && it != "null" }
    }

    fun servers(userToken: String): List<PlexServer> {
        val arr = JSONArray(
            text("https://plex.tv/api/v2/resources?includeHttps=1&includeRelay=1", userToken),
        )
        val out = ArrayList<PlexServer>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (!o.optString("provides").split(',').contains("server")) continue
            val conns = ArrayList<PlexConnection>()
            val ca = o.optJSONArray("connections") ?: JSONArray()
            for (j in 0 until ca.length()) {
                val c = ca.getJSONObject(j)
                val local = c.optBoolean("local")
                val relay = c.optBoolean("relay")
                val uri = c.optString("uri")
                if (uri.isNotEmpty()) conns.add(PlexConnection(uri, local, relay))
                // The advertised URI is https on a plex.direct name, which
                // needs working public DNS. The bare address is a useful
                // second try on a LAN that has none.
                val addr = c.optString("address")
                val port = c.optInt("port", 0)
                if (!relay && addr.isNotEmpty() && port > 0) {
                    val host = if (':' in addr) "[$addr]" else addr
                    conns.add(PlexConnection("http://$host:$port", local, false))
                }
            }
            out.add(
                PlexServer(
                    o.optString("clientIdentifier"),
                    o.optString("name", "Plex"),
                    o.optString("accessToken").ifEmpty { userToken },
                    conns,
                ),
            )
        }
        return out
    }

    // ---- reaching the server ---------------------------------------------

    /** The server's machine id if something at [base] answers as a Plex server. */
    fun identity(base: String): String? = runCatching {
        JSONObject(text("$base/identity", null, connectMs = 2500, readMs = 4000))
            .getJSONObject("MediaContainer").getString("machineIdentifier")
    }.getOrNull()

    /**
     * Finds an address that reaches [server] from where the tablet is now.
     * The typed address goes first, then the local network, then the public
     * address, and Plex's bandwidth-limited relay only as a last resort.
     */
    fun resolve(server: PlexServer, manual: String): String? {
        val candidates = LinkedHashSet<String>()
        if (manual.isNotBlank()) candidates.add(manual)
        val ranked = server.connections.sortedBy {
            when {
                it.relay -> 2
                it.local -> 0
                else -> 1
            }
        }
        for (c in ranked) candidates.add(c.uri.trimEnd('/'))
        // Checking the id matters: a typed address can easily be some other
        // machine's Plex, and its library would sync under this server's name.
        return candidates.firstOrNull { identity(it) == server.id }
    }

    // ---- library ----------------------------------------------------------

    /**
     * Walks a listing a page at a time. Plex will happily return a whole
     * library in one response, which for a big collection is tens of
     * megabytes of JSON held in memory at once.
     */
    private fun paged(
        base: String,
        path: String,
        token: String,
        onCount: ((done: Int, total: Int) -> Unit)? = null,
        each: (JSONObject) -> Unit,
    ) {
        val size = 1000
        var start = 0
        while (true) {
            val sep = if ('?' in path) '&' else '?'
            val url = "$base$path${sep}X-Plex-Container-Start=$start&X-Plex-Container-Size=$size"
            val mc = JSONObject(text(url, token)).optJSONObject("MediaContainer") ?: return
            val arr = mc.optJSONArray("Metadata") ?: return
            if (arr.length() == 0) return
            for (i in 0 until arr.length()) each(arr.getJSONObject(i))
            start += arr.length()
            val total = mc.optInt("totalSize", -1)
            onCount?.invoke(start, total)
            if (total in 0..start) return
            // No total, or more rows than asked for: the paging was ignored
            // and this was everything. Asking again would loop forever.
            if (arr.length() != size) return
        }
    }

    data class SyncResult(
        val tracks: Int,
        val added: Int,
        val removed: Int,
        val playlists: Int,
        val collections: Int,
    )

    /**
     * Mirrors the server's music into [library]: every track as a row tagged
     * with a Plex source, playlists and collections as crates. Text only -
     * no audio moves until a track is loaded or kept offline.
     *
     * Throws on any network failure, before the library has been touched
     * where possible, so a server that drops out mid-listing can never be
     * mistaken for one whose tracks have been deleted.
     */
    fun sync(
        base: String,
        server: PlexServer,
        library: Library,
        progress: (String) -> Unit,
    ): SyncResult {
        val token = server.token

        progress("Plex: reading libraries...")
        val sections = ArrayList<String>()
        JSONObject(text("$base/library/sections", token)).optJSONObject("MediaContainer")
            ?.optJSONArray("Directory")?.let { dirs ->
                for (i in 0 until dirs.length()) {
                    val d = dirs.getJSONObject(i)
                    if (d.optString("type") == "artist") sections.add(d.optString("key"))
                }
            }
        if (sections.isEmpty()) throw IOException("no music library on this server")

        // Albums first: the record label and genre live on the album, not
        // on the tracks listed under it.
        val albumLabel = HashMap<String, String>()
        val albumGenre = HashMap<String, String>()
        for (s in sections) {
            paged(base, "/library/sections/$s/all?type=9", token, { done, total ->
                progress("Plex: albums $done" + if (total > 0) "/$total" else "")
            }) { a ->
                val key = a.optString("ratingKey")
                a.optString("studio").takeIf { it.isNotBlank() }?.let { albumLabel[key] = it }
                a.optJSONArray("Genre")?.optJSONObject(0)?.optString("tag")
                    ?.takeIf { it.isNotBlank() }?.let { albumGenre[key] = it }
            }
        }

        val entries = ArrayList<TrackEntry>()
        val uriByKey = HashMap<String, String>()
        val byAlbum = HashMap<String, MutableList<String>>()
        val byArtist = HashMap<String, MutableList<String>>()
        val thumbOf = HashMap<String, String>()
        for (s in sections) {
            paged(base, "/library/sections/$s/all?type=10", token, { done, total ->
                progress("Plex: tracks $done" + if (total > 0) "/$total" else "")
            }) { t ->
                val key = t.optString("ratingKey")
                val part = t.optJSONArray("Media")?.optJSONObject(0)
                    ?.optJSONArray("Part")?.optJSONObject(0)?.optString("key") ?: ""
                if (key.isEmpty() || part.isEmpty()) return@paged
                val albumKey = t.optString("parentRatingKey")
                val artistKey = t.optString("grandparentRatingKey")
                val uri = "plex://${server.id}/$key"
                // The album's cover, falling back to the track's own then the artist's.
                val thumb = t.optString("parentThumb").ifBlank { t.optString("thumb") }
                    .ifBlank { t.optString("grandparentThumb") }
                if (thumb.isNotBlank()) thumbOf[Scanner.cacheKey(uri)] = thumb
                entries.add(
                    TrackEntry(
                        uri = uri,
                        key = Scanner.cacheKey(uri),
                        title = t.optString("title").ifBlank { "Untitled" },
                        // The track's own artist where the album is a
                        // compilation, otherwise the album artist.
                        artist = t.optString("originalTitle").ifBlank {
                            t.optString("grandparentTitle")
                        },
                        album = t.optString("parentTitle"),
                        genre = albumGenre[albumKey] ?: "",
                        label = albumLabel[albumKey] ?: "",
                        duration = t.optLong("duration", 0L) / 1000.0,
                        remote = part,
                        addedAt = t.optLong("addedAt", 0L) * 1000L,
                    ),
                )
                uriByKey[key] = uri
                byAlbum.getOrPut(albumKey) { ArrayList() }.add(uri)
                byArtist.getOrPut(artistKey) { ArrayList() }.add(uri)
            }
        }

        // Fetch the lists before writing anything, for the reason above.
        data class RawList(val ext: String, val title: String, val uris: List<String>)

        progress("Plex: playlists...")
        val playlists = ArrayList<RawList>()
        val heads = ArrayList<Pair<String, String>>()
        paged(base, "/playlists?playlistType=audio", token) { p ->
            heads.add(p.optString("ratingKey") to p.optString("title"))
        }
        for ((i, h) in heads.withIndex()) {
            progress("Plex: playlist ${i + 1}/${heads.size}: ${h.second}")
            val uris = ArrayList<String>()
            paged(base, "/playlists/${h.first}/items", token) { t ->
                uriByKey[t.optString("ratingKey")]?.let { uris.add(it) }
            }
            playlists.add(RawList("plex:${server.id}:playlist:${h.first}", h.second, uris))
        }

        val collections = ArrayList<RawList>()
        heads.clear()
        for (s in sections) {
            // Older servers have no collections endpoint for music; that is
            // an absence of collections, not a failed sync.
            runCatching {
                paged(base, "/library/sections/$s/collections", token) { c ->
                    heads.add(c.optString("ratingKey") to c.optString("title"))
                }
            }
        }
        for ((i, h) in heads.withIndex()) {
            progress("Plex: collection ${i + 1}/${heads.size}: ${h.second}")
            val uris = ArrayList<String>()
            paged(base, "/library/collections/${h.first}/children", token) { m ->
                val key = m.optString("ratingKey")
                // A music collection holds artists or albums more often than
                // tracks, so each member is opened out into what it contains.
                when (m.optString("type")) {
                    "artist" -> byArtist[key]?.let { uris.addAll(it) }
                    "album" -> byAlbum[key]?.let { uris.addAll(it) }
                    else -> uriByKey[key]?.let { uris.add(it) }
                }
            }
            collections.add(RawList("plex:${server.id}:collection:${h.first}", h.second, uris))
        }

        progress("Plex: saving ${entries.size} tracks...")
        if (entries.isNotEmpty()) thumbs?.save(thumbOf)
        val sourceId = library.addSource("plex://${server.id}", server.name, Source.KIND_PLEX)
        // An empty listing is far more likely a fault than a wiped library.
        val counts = library.syncRemoteTracks(sourceId, entries, prune = entries.isNotEmpty())
        fun toCrates(lists: List<RawList>) = lists.map { l ->
            Library.RemoteCrate(l.ext, l.title, l.uris.mapNotNull { counts.ids[it] })
        }
        library.replaceRemoteCrates(sourceId, Crate.KIND_PLEX_PLAYLIST, toCrates(playlists))
        library.replaceRemoteCrates(sourceId, Crate.KIND_PLEX_COLLECTION, toCrates(collections))

        return SyncResult(entries.size, counts.added, counts.removed, playlists.size, collections.size)
    }

    /**
     * A small JPEG of [thumb] (a path from the server's own metadata), scaled
     * by the server so little crosses the wire. Null on any failure.
     */
    fun photo(base: String, token: String, thumb: String, edge: Int = 256): ByteArray? {
        val url = "$base/photo/:/transcode?width=$edge&height=$edge&minSize=1&upscale=0" +
            "&url=" + java.net.URLEncoder.encode(thumb, "UTF-8")
        val c = open(url, token, connectMs = 4000, readMs = 10000)
        return try {
            if (c.responseCode !in 200..299) null
            else c.inputStream.use { it.readBytes() }.takeIf { it.isNotEmpty() && it.size < 4_000_000 }
        } catch (e: IOException) {
            null
        } finally {
            c.disconnect()
        }
    }

    // ---- audio ------------------------------------------------------------

    /**
     * Fetches a track's original file - no transcode - to [dest]. Written to
     * a sibling `.part` and renamed, so a half-finished download is never
     * mistaken for a whole file.
     *
     * @param shouldStop polled between chunks; return true to abandon.
     */
    fun download(
        base: String,
        partKey: String,
        token: String,
        dest: File,
        onProgress: ((Float) -> Unit)? = null,
        shouldStop: () -> Boolean = { false },
    ) {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, dest.name + ".part")
        val url = "$base$partKey"
        try {
            val total = rangedSize(url, token)
            if (total >= PARALLEL_MIN_BYTES) {
                downloadParallel(url, token, tmp, total, onProgress, shouldStop)
            } else {
                downloadSingle(url, token, tmp, onProgress, shouldStop)
            }
            dest.delete()
            if (!tmp.renameTo(dest)) throw IOException("could not save download")
        } finally {
            tmp.delete()
        }
    }

    /** The file's size if the server will serve byte ranges of it, else -1. */
    private fun rangedSize(url: String, token: String): Long {
        val c = open(url, token, readMs = 15000)
        return try {
            c.setRequestProperty("Range", "bytes=0-0")
            if (c.responseCode != 206) return -1
            // "bytes 0-0/12345678"
            c.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: -1
        } catch (e: IOException) {
            -1
        } finally {
            c.disconnect()
        }
    }

    private fun downloadSingle(
        url: String,
        token: String,
        tmp: File,
        onProgress: ((Float) -> Unit)?,
        shouldStop: () -> Boolean,
    ) {
        val c = open(url, token, readMs = 30000)
        try {
            val code = c.responseCode
            if (code !in 200..299) throw HttpError(code)
            val total = c.contentLengthLong
            var lastPct = -1
            c.inputStream.use { inp ->
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        if (shouldStop()) throw IOException("cancelled")
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        // Reads arrive a few KB at a time; reporting each
                        // one floods the UI thread with thousands of updates.
                        val pct = if (total > 0) (done * 100 / total).toInt() else -1
                        if (pct != lastPct) {
                            lastPct = pct
                            if (total > 0) onProgress?.invoke(done.toFloat() / total)
                        }
                    }
                }
            }
            if (total > 0 && tmp.length() != total) throw IOException("download cut short")
        } finally {
            c.disconnect()
        }
    }

    /**
     * Fetches the file as several byte ranges at once. One TCP stream through
     * a VPN tunnel or a relay is usually held well below what the link can
     * carry - a single lost packet stalls all of it - so splitting the file
     * across a few connections is typically a severalfold speed-up there,
     * and costs nothing on a fast LAN.
     */
    private fun downloadParallel(
        url: String,
        token: String,
        tmp: File,
        total: Long,
        onProgress: ((Float) -> Unit)?,
        shouldStop: () -> Boolean,
    ) {
        java.io.RandomAccessFile(tmp, "rw").use { it.setLength(total) }
        val done = java.util.concurrent.atomic.AtomicLong(0)
        val failure = java.util.concurrent.atomic.AtomicReference<Exception?>(null)
        val lastPct = java.util.concurrent.atomic.AtomicInteger(-1)
        val slice = (total + PARALLEL_STREAMS - 1) / PARALLEL_STREAMS

        val workers = (0 until PARALLEL_STREAMS).map { i ->
            val from = i * slice
            val to = minOf(total, from + slice) - 1
            Thread {
                if (from > to) return@Thread
                val c = open(url, token, readMs = 30000)
                try {
                    c.setRequestProperty("Range", "bytes=$from-$to")
                    val code = c.responseCode
                    if (code != 206) throw HttpError(code)
                    java.io.RandomAccessFile(tmp, "rw").use { out ->
                        out.seek(from)
                        var left = to - from + 1
                        val buf = ByteArray(64 * 1024)
                        c.inputStream.use { inp ->
                            while (left > 0) {
                                if (shouldStop()) throw IOException("cancelled")
                                if (failure.get() != null) return@Thread
                                val n = inp.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                                if (n < 0) throw IOException("download cut short")
                                out.write(buf, 0, n)
                                left -= n
                                val pct = (done.addAndGet(n.toLong()) * 100 / total).toInt()
                                if (lastPct.getAndSet(pct) != pct) onProgress?.invoke(pct / 100f)
                            }
                        }
                    }
                } catch (e: Exception) {
                    failure.compareAndSet(null, e)
                } finally {
                    c.disconnect()
                }
            }.apply { name = "plex-dl-$i"; start() }
        }
        workers.forEach { it.join() }
        failure.get()?.let { throw it }
        if (done.get() != total) throw IOException("download cut short")
    }

    companion object {
        private const val PARALLEL_STREAMS = 4

        /** Below this a single request is over before extra connections pay for themselves. */
        private const val PARALLEL_MIN_BYTES = 4L * 1024 * 1024

        /**
         * Tidies a typed address: `100.64.0.5` becomes
         * `http://100.64.0.5:32400`. An https address with no port is left
         * alone, since that is what a reverse proxy looks like.
         */
        fun normalizeAddress(raw: String): String {
            var s = raw.trim().trimEnd('/')
            if (s.isEmpty()) return ""
            if ("://" !in s) s = "http://$s"
            val u = runCatching { URI(s) }.getOrNull() ?: return s
            return if (u.port == -1 && u.scheme.equals("http", true)) "$s:32400" else s
        }

        /** The file extension of a part key, used to name the downloaded copy. */
        fun extension(partKey: String): String =
            partKey.substringAfterLast('/').substringAfterLast('.', "")
                .lowercase().filter { it.isLetterOrDigit() }.take(5).ifEmpty { "bin" }
    }
}

/**
 * Original files kept on the tablet so a Plex track plays with no network.
 * These are the compressed originals, not decoded PCM: a FLAC is a third of
 * the size of what [com.turntablet.dvs.audio.PcmCache] would hold, and an
 * MP3 a tenth. Nothing here is evicted automatically - it holds exactly
 * what the user asked to keep.
 */
class PlexStore(context: Context) {
    private val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "plex")
        .apply { mkdirs() }

    fun file(t: TrackEntry) = File(dir, "${t.key}.${extensionOf(t)}")

    /**
     * Streams the original at [from] (a stick's file) into this store as [dest],
     * via a .part file renamed when whole and synced to disk. Nothing is read
     * into memory beyond one buffer and nothing is ever written to [from].
     * [onProgress] gets bytes copied so far; false if [isCancelled] stopped it.
     */
    fun copyIn(
        context: Context,
        from: android.net.Uri,
        dest: File,
        isCancelled: () -> Boolean,
        onProgress: (Long) -> Unit = {},
    ): Boolean {
        val part = File(dest.path + ".part")
        var ok = false
        try {
            val input = context.contentResolver.openInputStream(from)
                ?: throw IOException("cannot read ${from.lastPathSegment}")
            input.use { i ->
                java.io.FileOutputStream(part).use { o ->
                    val buf = ByteArray(256 * 1024)
                    var total = 0L
                    while (true) {
                        if (isCancelled()) return false
                        val n = i.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        total += n
                        onProgress(total)
                    }
                    o.flush()
                    o.fd.sync()
                }
            }
            ok = part.renameTo(dest)
            return ok
        } finally {
            if (!ok) part.delete()
        }
    }

    /** Size of a stick file without reading it; 0 if unknown. */
    fun sizeOf(context: Context, uri: android.net.Uri): Long = runCatching {
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length.coerceAtLeast(0L) } ?: 0L
    }.getOrDefault(0L)

    private fun kept(): List<File> =
        dir.listFiles()?.filter { !it.name.endsWith(".part") && it.length() > 0 } ?: emptyList()

    /** Cache keys of every track held offline. */
    fun keys(): Set<String> = kept().map { it.name.substringBeforeLast('.') }.toHashSet()

    fun bytes(): Long = kept().sumOf { it.length() }

    fun freeBytes(): Long = dir.usableSpace

    fun clear(): Int {
        val files = dir.listFiles() ?: return 0
        files.forEach { it.delete() }
        return files.count { !it.name.endsWith(".part") }
    }

    companion object {
        /** File extension for the kept copy: the part key's for Plex, the file name's for a stick's. */
        fun extensionOf(t: TrackEntry): String =
            if (t.isPlex) PlexApi.extension(t.remote)
            else PlexApi.extension(runCatching { java.net.URLDecoder.decode(t.uri.replace("+", "%2B"), "UTF-8") }.getOrDefault(t.uri))
    }
}

/**
 * Which cover each Plex track uses, as the server's own thumb path, saved at
 * sync time so art can be fetched later without re-reading the library. A
 * plain file rather than a database column: nothing in the library changes.
 */
class PlexThumbs(context: Context) {
    private val file = File(context.filesDir, "plexthumbs.tsv")

    // Many tracks share an album, so the thumb strings are shared too.
    @Volatile private var map: Map<String, String>? = null

    fun save(m: Map<String, String>) {
        val tmp = File(file.path + ".tmp")
        tmp.bufferedWriter().use { w -> m.forEach { (k, v) -> w.write("$k\t$v\n") } }
        file.delete()
        tmp.renameTo(file)
        map = null
    }

    /** The thumb path for a track's cache key, or null if it has none. */
    fun thumbFor(key: String): String? = (map ?: load())[key]

    @Synchronized
    private fun load(): Map<String, String> {
        map?.let { return it }
        val m = HashMap<String, String>()
        val shared = HashMap<String, String>()
        runCatching {
            file.bufferedReader().useLines { lines ->
                for (l in lines) {
                    val i = l.indexOf('\t')
                    if (i <= 0) continue
                    val v = l.substring(i + 1)
                    m[l.substring(0, i)] = shared.getOrPut(v) { v }
                }
            }
        }
        map = m
        return m
    }
}
