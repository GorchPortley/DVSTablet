package com.turntablet.dvs.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import com.turntablet.dvs.NativeEngine
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.min

/** What a decode produced. [rate] is the file's own sample rate; the engine resamples on playback. */
data class DecodedPcm(val file: File, val rate: Int, val frames: Long)

/**
 * Decodes compressed audio into flat interleaved stereo 16-bit PCM.
 *
 * The engine mmaps the result, so a needle drop is a page fault rather
 * than a seek-and-decode. That costs disk (about 10 MB per minute), which
 * [PcmCache] bounds with an LRU.
 */
object TrackDecoder {
    private const val TAG = "TurnTablet"

    /**
     * @param onProgress called with 0..1 occasionally; decoding a long
     *   track takes a few seconds so the UI needs something to show.
     * @param isCancelled polled once per loop pass; true aborts the decode,
     *   discards the partial file and returns null.
     *
     * The PCM is written to `<dest>.part` and renamed over [dest] only once
     * complete, so [dest] never exists half-written.
     */
    fun decode(
        context: Context,
        uri: Uri,
        dest: File,
        onProgress: ((Float) -> Unit)? = null,
        isCancelled: () -> Boolean = { false },
    ): DecodedPcm? {
        // MP3 and FLAC go through the in-process decoder, which is an order
        // of magnitude faster. Anything it does not recognise, cannot map or
        // fails on falls through to MediaCodec below, so this can only ever
        // make a load quicker, not break one.
        when (val native = decodeNative(context, uri, dest, onProgress, isCancelled)) {
            is NativeOutcome.Done -> return native.pcm
            NativeOutcome.Cancelled, NativeOutcome.Rejected -> return null
            NativeOutcome.Fallback -> Unit
        }

        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
        } catch (e: Exception) {
            Log.e(TAG, "extractor failed for $uri", e)
            extractor.release()
            return null
        }

        var trackIndex = -1
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                trackIndex = i
                format = f
                break
            }
        }
        if (trackIndex < 0 || format == null) {
            extractor.release()
            return null
        }

        extractor.selectTrack(trackIndex)
        val mime = format.getString(MediaFormat.KEY_MIME)!!
        val srcRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val srcChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val durationUs = runCatching { format.getLong(MediaFormat.KEY_DURATION) }.getOrDefault(0L)

        val codec = runCatching { MediaCodec.createDecoderByType(mime) }.getOrNull()
        if (codec == null) {
            extractor.release()
            return null
        }

        var frames = 0L
        var outRate = srcRate
        var cancelled = false
        val part = File(dest.parentFile, dest.name + ".part")
        try {
            codec.configure(format, null, null, 0)
            codec.start()

            dest.parentFile?.mkdirs()
            FileOutputStream(part).use { fos ->
                val out = fos.channel
                val info = MediaCodec.BufferInfo()
                var sawInputEnd = false
                var sawOutputEnd = false
                // Reused so a long decode does not churn the heap.
                var stage = ByteBuffer.allocateDirect(1 shl 16).order(ByteOrder.LITTLE_ENDIAN)
                var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
                var outChannels = srcChannels
                var lastPct = -1

                while (!sawOutputEnd) {
                    if (isCancelled()) {
                        cancelled = true
                        break
                    }
                    // Fill every free input slot before looking for output.
                    // Feeding one frame and then waiting for that same frame
                    // to come back made the codec and this thread take
                    // turns: an MP3 is ~38 frames a second of audio, and the
                    // hand-off per frame held decoding to about 12x real
                    // time - over a minute for a long track. Kept topped
                    // up, the codec decodes while this thread reads ahead.
                    var fed = false
                    while (!sawInputEnd) {
                        val inIndex = codec.dequeueInputBuffer(0)
                        if (inIndex < 0) break
                        fed = true
                        val buf = codec.getInputBuffer(inIndex)!!
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(
                                inIndex, 0, 0, 0,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            sawInputEnd = true
                        } else {
                            codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }

                    // Then take everything that is ready. Only block when
                    // nothing moved on either side, so the loop cannot spin.
                    var firstTry = true
                    while (!sawOutputEnd) {
                        val outIndex = codec.dequeueOutputBuffer(
                            info, if (firstTry && !fed) 10_000 else 0,
                        )
                        firstTry = false
                        if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            val of = codec.outputFormat
                            outChannels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            // HE-AAC/SBR doubles the rate the extractor reported.
                            outRate = runCatching { of.getInteger(MediaFormat.KEY_SAMPLE_RATE) }
                                .getOrDefault(outRate)
                            pcmEncoding = runCatching {
                                of.getInteger(MediaFormat.KEY_PCM_ENCODING)
                            }.getOrDefault(AudioFormat.ENCODING_PCM_16BIT)
                            continue
                        }
                        if (outIndex < 0) break
                        run {
                            val buf = codec.getOutputBuffer(outIndex)
                            if (buf != null && info.size > 0) {
                                buf.position(info.offset)
                                buf.limit(info.offset + info.size)

                                val needed = estimateStereoBytes(info.size, outChannels, pcmEncoding)
                                if (stage.capacity() < needed) {
                                    stage = ByteBuffer.allocateDirect(needed)
                                        .order(ByteOrder.LITTLE_ENDIAN)
                                }
                                stage.clear()
                                val written =
                                    toStereo16(buf, outChannels, pcmEncoding, stage)
                                stage.flip()
                                while (stage.hasRemaining()) out.write(stage)
                                frames += written
                            }
                            codec.releaseOutputBuffer(outIndex, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                                sawOutputEnd = true
                            }

                            // Whole percents only: a callback per buffer is
                            // tens of thousands of UI updates per track,
                            // fighting the decode for a slow tablet's CPU.
                            if (durationUs > 0 && onProgress != null) {
                                val pct = min(100L, info.presentationTimeUs * 100 / durationUs).toInt()
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct / 100f)
                                }
                            }
                        }
                    }
                }
            }

            if (cancelled) {
                part.delete()
                return null
            }
            if (isTooShort(frames, outRate, durationUs)) {
                Log.w(TAG, "decode of $uri came out short ($frames frames at $outRate Hz, " +
                    "file says ${durationUs / 1000} ms); discarding")
                part.delete()
                return null
            }
            // Same directory, so this is a plain rename(2) that atomically
            // replaces any stale dest.
            if (!part.renameTo(dest)) {
                Log.e(TAG, "could not move decoded PCM into place for $uri")
                part.delete()
                return null
            }
        } catch (e: Exception) {
            Log.e(TAG, "decode failed for $uri", e)
            runCatching { part.delete() }
            return null
        } finally {
            runCatching { codec.stop() }
            codec.release()
            extractor.release()
        }

        onProgress?.invoke(1f)
        return DecodedPcm(dest, outRate, frames)
    }

    /** True when the decode is under ~97% of the container's duration (when known). */
    private fun isTooShort(frames: Long, rate: Int, durationUs: Long): Boolean {
        if (durationUs <= 0 || rate <= 0) return false
        return frames * 1_000_000L < durationUs * rate * 97L / 100L
    }

    /** The extractor's KEY_DURATION for the first audio track, or 0 when unknown. */
    private fun probeDurationUs(context: Context, uri: Uri): Long {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, uri, null)
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    return runCatching { f.getLong(MediaFormat.KEY_DURATION) }.getOrDefault(0L)
                }
            }
        } catch (e: Exception) {
            // Unknown duration just disables the check.
        } finally {
            ex.release()
        }
        return 0L
    }

    private sealed interface NativeOutcome {
        data class Done(val pcm: DecodedPcm) : NativeOutcome
        object Cancelled : NativeOutcome
        object Rejected : NativeOutcome
        object Fallback : NativeOutcome
    }

    private fun decodeNative(
        context: Context,
        uri: Uri,
        dest: File,
        onProgress: ((Float) -> Unit)?,
        isCancelled: () -> Boolean,
    ): NativeOutcome {
        val part = File(dest.parentFile, dest.name + ".part")
        try {
            val pfd = if (uri.scheme == "file") {
                ParcelFileDescriptor.open(File(uri.path ?: return NativeOutcome.Fallback),
                    ParcelFileDescriptor.MODE_READ_ONLY)
            } else {
                context.contentResolver.openFileDescriptor(uri, "r")
            } ?: return NativeOutcome.Fallback

            dest.parentFile?.mkdirs()
            val out = LongArray(2)
            val started = System.currentTimeMillis()
            val code = pfd.use {
                NativeEngine.nativeDecodeFile(
                    it.fd, part.absolutePath, out,
                    object : NativeEngine.DecodeListener {
                        override fun onProgress(percent: Int): Boolean {
                            onProgress?.invoke(percent / 100f)
                            return isCancelled()
                        }
                    },
                )
            }
            when (code) {
                NativeEngine.DECODE_OK -> {
                    if (isTooShort(out[1], out[0].toInt(), probeDurationUs(context, uri))) {
                        Log.w(TAG, "native decode of $uri came out short (${out[1]} frames " +
                            "at ${out[0]} Hz); discarding")
                        part.delete()
                        return NativeOutcome.Rejected
                    }
                    if (!part.renameTo(dest)) {
                        part.delete()
                        return NativeOutcome.Fallback
                    }
                    Log.i(TAG, "native decode: ${out[1]} frames at ${out[0]} Hz in " +
                        "${System.currentTimeMillis() - started} ms")
                    onProgress?.invoke(1f)
                    return NativeOutcome.Done(DecodedPcm(dest, out[0].toInt(), out[1]))
                }
                NativeEngine.DECODE_CANCELLED -> {
                    part.delete()
                    return NativeOutcome.Cancelled
                }
                else -> {
                    part.delete()
                    if (code == NativeEngine.DECODE_FAILED) {
                        Log.w(TAG, "native decode failed for $uri, trying MediaCodec")
                    }
                    return NativeOutcome.Fallback
                }
            }
        } catch (e: Exception) {
            // Any trouble opening the file here is MediaCodec's to report.
            runCatching { part.delete() }
            return NativeOutcome.Fallback
        }
    }

    private fun estimateStereoBytes(srcBytes: Int, channels: Int, encoding: Int): Int {
        val bytesPerSample = bytesPerSample(encoding)
        val srcFrames = srcBytes / (bytesPerSample * channels.coerceAtLeast(1))
        return (srcFrames * 4).coerceAtLeast(1 shl 12)
    }

    // ENCODING_PCM_24BIT_PACKED / ENCODING_PCM_32BIT are API 31 constants; this runs on API 30.
    private const val ENC_24_PACKED = 21
    private const val ENC_32 = 22

    private fun bytesPerSample(encoding: Int) = when (encoding) {
        AudioFormat.ENCODING_PCM_FLOAT, ENC_32 -> 4
        ENC_24_PACKED -> 3
        else -> 2
    }

    /** Downmixes/expands to stereo and converts to 16-bit. Returns frames written. */
    private fun toStereo16(
        src: ByteBuffer,
        channels: Int,
        encoding: Int,
        dst: ByteBuffer,
    ): Long {
        src.order(ByteOrder.LITTLE_ENDIAN)
        val ch = channels.coerceAtLeast(1)
        var frames = 0L

        if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
            val fb = src.asFloatBuffer()
            val total = fb.remaining() / ch
            for (i in 0 until total) {
                var l: Float
                var r: Float
                if (ch == 1) {
                    l = fb.get(); r = l
                } else {
                    l = fb.get(); r = fb.get()
                    // Ignore any further channels rather than folding them
                    // in: DJ material is stereo and this keeps levels sane.
                    for (c in 2 until ch) fb.get()
                }
                dst.putShort(clamp16(l * 32767f))
                dst.putShort(clamp16(r * 32767f))
                frames++
            }
        } else if (encoding == ENC_24_PACKED || encoding == ENC_32) {
            val bps = bytesPerSample(encoding)
            val base = src.position()
            val total = src.remaining() / (bps * ch)
            for (i in 0 until total) {
                val p = base + i * bps * ch
                val l = int16At(src, p, encoding)
                val r = if (ch == 1) l else int16At(src, p + bps, encoding)
                dst.putShort(l)
                dst.putShort(r)
                frames++
            }
        } else if (ch == 2) {
            // Already what we store - the usual case. One bulk copy instead
            // of four buffer calls per frame.
            val bytes = src.remaining() and 3.inv()
            src.limit(src.position() + bytes)
            dst.put(src)
            frames = (bytes / 4).toLong()
        } else {
            val sb = src.asShortBuffer()
            val total = sb.remaining() / ch
            for (i in 0 until total) {
                var l: Short
                var r: Short
                if (ch == 1) {
                    l = sb.get(); r = l
                } else {
                    l = sb.get(); r = sb.get()
                    for (c in 2 until ch) sb.get()
                }
                dst.putShort(l)
                dst.putShort(r)
                frames++
            }
        }
        return frames
    }

    /** Top 16 bits of the little-endian 24-bit packed or 32-bit sample at [p]. */
    private fun int16At(src: ByteBuffer, p: Int, encoding: Int): Short =
        if (encoding == ENC_32) {
            (src.getInt(p) shr 16).toShort()
        } else {
            // Bytes p..p+2 are LSB..MSB; the top two are already the 16-bit value.
            ((src.get(p + 1).toInt() and 0xFF) or (src.get(p + 2).toInt() shl 8)).toShort()
        }

    private fun clamp16(v: Float): Short {
        val i = v.toInt()
        return when {
            i > Short.MAX_VALUE -> Short.MAX_VALUE
            i < Short.MIN_VALUE -> Short.MIN_VALUE
            else -> i.toShort()
        }
    }
}

/**
 * Bounded on-disk cache of decoded PCM, evicted least-recently-used.
 *
 * Decoding is fast but not instant, so the browser prefetches the
 * highlighted track; by the time it is dropped on a deck it is usually
 * already here.
 */
class PcmCache(context: Context, private val maxBytes: Long = 8L * 1024 * 1024 * 1024) {
    private val dir = File(context.externalCacheDir ?: context.cacheDir, "pcm").apply { mkdirs() }

    init {
        // A decode killed mid-write leaves a .part behind; nothing reads
        // those, so sweep the ones too old to belong to a live decode.
        val cutoff = System.currentTimeMillis() - 60L * 60 * 1000
        dir.listFiles { f -> f.name.endsWith(".part") && f.lastModified() < cutoff }
            ?.forEach { it.delete() }
    }

    fun pcmFile(key: String) = File(dir, "$key.pcm")
    fun waveformFile(key: String) = File(dir, "$key.wf")

    /** Directory the art cache shares, so eviction can clean up after it. */
    val cacheDir: File get() = dir

    fun has(key: String) = pcmFile(key).let { it.exists() && it.length() > 0 }

    fun touch(key: String) {
        pcmFile(key).setLastModified(System.currentTimeMillis())
    }

    /** Drops the oldest entries until the cache is under budget. */
    fun trim(keepKey: String? = null) {
        val files = dir.listFiles()?.filter { it.name.endsWith(".pcm") } ?: return
        var total = files.sumOf { it.length() }
        // A fixed 8 GB overshoots a small volume and decodes then die with
        // ENOSPC: cap at half of what is free plus what the cache holds.
        val budget = min(maxBytes, (dir.usableSpace + total) / 2)
        if (total <= budget) return

        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= budget) break
            val key = f.nameWithoutExtension
            if (key == keepKey) continue
            total -= f.length()
            f.delete()
            // The waveform belongs to the PCM; leaving it behind would slowly
            // fill the cache with orphans. Art is kept: a thumbnail is tiny
            // and re-extracting it needs the source, which may be unplugged.
            File(dir, "$key.wf").delete()
        }
    }
}
