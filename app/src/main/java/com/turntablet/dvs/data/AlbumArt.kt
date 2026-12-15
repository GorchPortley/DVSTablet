package com.turntablet.dvs.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import java.util.Collections

/**
 * Album art, extracted from the audio file's own tags and cached beside the
 * decoded PCM.
 *
 * Taking it from the file rather than from rekordbox's artwork table means
 * one mechanism covers both import routes - a stick's tracks carry the same
 * embedded art as anything on the tablet.
 *
 * Art is stored at thumbnail size. A full-size cover from a modern release
 * can be a megabyte or more, and nothing here shows it larger than a couple
 * of hundred pixels; keeping the originals would cost far more disk and
 * decode time than it is worth.
 */
object AlbumArt {
    private const val TAG = "TurnTablet"
    private const val MAX_EDGE = 256

    /** Tracks with no art at all, so a miss is not retried on every scroll. */
    private val known: MutableSet<String> = Collections.synchronizedSet(HashSet<String>())

    fun file(cacheDir: File, key: String): File = File(cacheDir, "$key.art")

    /**
     * Extracts the embedded picture if it is not already cached.
     *
     * @return the cached file, or null if this track has no embedded art.
     */
    fun ensure(context: Context, cacheDir: File, key: String, uri: String): File? {
        val out = file(cacheDir, key)
        if (out.exists()) return if (out.length() > 0) out else null
        if (key in known) return null

        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(context, Uri.parse(uri))
            val raw = mmr.embeddedPicture
            if (raw == null || raw.isEmpty()) {
                // An empty marker file records "looked, found nothing", so
                // the retriever is not opened again for this track.
                out.writeBytes(ByteArray(0))
                known.add(key)
                return null
            }
            // Bounds first: a 3000x3000 cover is a 36 MB bitmap in this
            // 32-bit process, and only 256 px of it is ever kept.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight)
            }
            val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size, opts)
                ?: run {
                    // The bytes arrived but are not an image: deterministic,
                    // so remember it for this run but write no marker file.
                    known.add(key)
                    return null
                }
            val scaled = scale(bmp)
            out.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            if (scaled !== bmp) bmp.recycle()
            return out
        } catch (e: Exception) {
            // Deliberately no marker: a transient read error (a flaky stick)
            // must not hide this track's art permanently.
            Log.w(TAG, "no art for $uri: ${e.message}")
            // Anything at `out` now was started by this call (an existing file
            // returned at the top), so a half-written thumbnail goes too.
            runCatching { out.delete() }
            return null
        } finally {
            runCatching { mmr.release() }
        }
    }

    /** Largest power-of-two subsample that keeps the longest edge at least MAX_EDGE. */
    private fun sampleSize(width: Int, height: Int): Int {
        val edge = maxOf(width, height)
        var s = 1
        while (edge / (s * 2) >= MAX_EDGE) s *= 2
        return s
    }

    private fun scale(bmp: Bitmap): Bitmap {
        val edge = maxOf(bmp.width, bmp.height)
        if (edge <= MAX_EDGE) return bmp
        val f = MAX_EDGE.toFloat() / edge
        return Bitmap.createScaledBitmap(
            bmp,
            (bmp.width * f).toInt().coerceAtLeast(1),
            (bmp.height * f).toInt().coerceAtLeast(1),
            true,
        )
    }

    /** Already-decoded thumbnails, so a row that scrolls back in does not touch the disk. */
    private val memory = LruCache<String, ImageBitmap>(64)

    /** The decoded thumbnail if it is in memory. No I/O, safe during composition. */
    fun cached(key: String): ImageBitmap? = memory.get(key)

    /**
     * Loads cached art, or null when there is none. Decodes the file, so call
     * it off the main thread.
     */
    fun load(cacheDir: File, key: String): ImageBitmap? {
        memory.get(key)?.let { return it }
        var f = file(cacheDir, key)
        if (!f.exists() || f.length() == 0L) f = plexFile(cacheDir, key) ?: return null
        val img = runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull()
            ?.asImageBitmap() ?: return null
        memory.put(key, img)
        return img
    }

    // ---- Plex covers ------------------------------------------------------

    /** Supplies a Plex track's thumb path and the bytes behind it. Set by the view model. */
    interface Remote {
        fun thumbFor(key: String): String?
        /** Blocking; null when the server cannot be reached. */
        fun fetch(thumb: String): ByteArray?
    }

    @Volatile var remote: Remote? = null

    private const val PLEX_CAP_BYTES = 100L * 1024 * 1024

    /** Recent failures, so an offline scroll does not retry every row every frame. */
    private val failedAt = HashMap<String, Long>()
    private val fetchGate = java.util.concurrent.Semaphore(3)

    private fun plexDir(cacheDir: File) = File(cacheDir, "plexart").apply { mkdirs() }

    /**
     * The cover file for a Plex track, fetched and stored once per album
     * (the file is named for the thumb, not the track). Already-seen covers
     * come straight from disk, so they survive being offline. Call off the
     * main thread.
     */
    private fun plexFile(cacheDir: File, key: String): File? {
        val r = remote ?: return null
        val thumb = r.thumbFor(key) ?: return null
        val f = File(plexDir(cacheDir), "${thumb.hashCode().toUInt().toString(16)}_${thumb.length}.art")
        if (f.exists() && f.length() > 0) {
            // Recency for the size cap; skip the write when it is already fresh.
            if (System.currentTimeMillis() - f.lastModified() > 3_600_000L) f.setLastModified(System.currentTimeMillis())
            return f
        }
        synchronized(failedAt) {
            val t = failedAt[thumb]
            if (t != null && System.currentTimeMillis() - t < 60_000L) return null
        }
        fetchGate.acquire()
        try {
            if (f.exists() && f.length() > 0) return f
            val raw = runCatching { r.fetch(thumb) }.getOrNull()
            val tmp = File(f.path + ".tmp")
            val ok = raw != null && runCatching {
                // Re-encode only if the server sent something larger than we keep.
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(raw, 0, raw!!.size, bounds)
                if (bounds.outWidth <= 0) return@runCatching false
                val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight) }
                val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size, opts) ?: return@runCatching false
                val scaled = scale(bmp)
                tmp.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                if (scaled !== bmp) bmp.recycle()
                scaled.recycle()
                tmp.renameTo(f)
            }.getOrDefault(false)
            if (!ok) {
                runCatching { tmp.delete() }
                synchronized(failedAt) {
                    if (failedAt.size > 2000) failedAt.clear()
                    failedAt[thumb] = System.currentTimeMillis()
                }
                return null
            }
            trimPlex(plexDir(cacheDir))
            return f
        } finally {
            fetchGate.release()
        }
    }

    /** Oldest-first eviction once the Plex cover folder passes its cap. */
    private fun trimPlex(dir: File) {
        val files = dir.listFiles() ?: return
        var total = files.sumOf { it.length() }
        if (total <= PLEX_CAP_BYTES) return
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= PLEX_CAP_BYTES * 9 / 10) break
            total -= f.length()
            f.delete()
        }
    }
}
