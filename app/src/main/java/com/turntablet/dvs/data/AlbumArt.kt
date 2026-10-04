package com.turntablet.dvs.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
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
            val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size)
                ?: run {
                    out.writeBytes(ByteArray(0))
                    known.add(key)
                    return null
                }
            val scaled = scale(bmp)
            out.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            if (scaled !== bmp) bmp.recycle()
            return out
        } catch (e: Exception) {
            Log.w(TAG, "no art for $uri: ${e.message}")
            runCatching { out.writeBytes(ByteArray(0)) }
            known.add(key)
            return null
        } finally {
            runCatching { mmr.release() }
        }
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

    /** Loads cached art, or null when there is none. Cheap enough per row. */
    fun load(cacheDir: File, key: String): Bitmap? {
        val f = file(cacheDir, key)
        if (!f.exists() || f.length() == 0L) return null
        return runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull()
    }
}
