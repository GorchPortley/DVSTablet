package com.turntablet.dvs.data

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Three-band waveform written by the native analyser.
 *
 * Each bucket covers [bucketSamples] frames and holds peak, low, mid and
 * high magnitudes as bytes, which is what lets the display colour bass
 * and treble differently.
 */
class Waveform(
    val bucketSamples: Int,
    val rate: Int,
    val data: ByteArray,
) {
    val bucketCount: Int get() = data.size / 4
    val secondsPerBucket: Double get() = bucketSamples.toDouble() / rate

    fun peak(i: Int): Int = if (i in 0 until bucketCount) data[i * 4].toInt() and 0xff else 0
    fun low(i: Int): Int = if (i in 0 until bucketCount) data[i * 4 + 1].toInt() and 0xff else 0
    fun mid(i: Int): Int = if (i in 0 until bucketCount) data[i * 4 + 2].toInt() and 0xff else 0
    fun high(i: Int): Int = if (i in 0 until bucketCount) data[i * 4 + 3].toInt() and 0xff else 0

    fun bucketAt(seconds: Double): Int = (seconds / secondsPerBucket).toInt()

    companion object {
        private const val MAGIC = 0x46575454 // "TTWF" little-endian

        fun load(file: File): Waveform? {
            if (!file.exists() || file.length() < 20) return null
            return runCatching {
                val bytes = file.readBytes()
                val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                val magic = bb.int
                if (magic != MAGIC) return null
                bb.int // version
                val bucketSamples = bb.int
                val bucketCount = bb.int
                val rate = bb.int
                val payload = ByteArray(minOf(bucketCount * 4, bytes.size - 20))
                bb.get(payload)
                Waveform(bucketSamples, rate, payload)
            }.getOrNull()
        }
    }
}
