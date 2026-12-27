package com.audnext.reader.playback

import java.nio.ByteBuffer
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * One foreground observer at a time. The playback thread only sees a nullable sink, with no
 * callbacks into the UI, locks, audio copies or per-buffer allocations.
 */
internal class OutputLevels {
    @Volatile var gain = 1f
    @Volatile var observer: LevelHistory? = null
}

private const val STALE_NANOS = 360_000_000L

/** Eight 25 ms RMS windows, newest byte first. Only the PCM processor writes these fields. */
internal class LevelHistory {
    private var samples = 0
    private var squares = 0L
    @Volatile private var history = 0L
    @Volatile private var lastUpdate = 0L

    fun reset() {
        samples = 0
        squares = 0L
        history = 0L
        lastUpdate = 0L
    }

    fun read(buffer: ByteBuffer, sampleRate: Int, channels: Int, gain: Float, now: Long) {
        val window = (sampleRate / 40) * channels
        if (window <= 0 || !gain.isFinite() || gain <= 0f) {
            reset()
            return
        }
        if (lastUpdate != 0L && now - lastUpdate > STALE_NANOS) reset()
        var at = buffer.position()
        val limit = buffer.limit() - 1
        val volume = gain.coerceIn(0f, 1f)
        // Absolute reads leave the buffer's position, limit and every PCM value untouched.
        var sum = squares
        var count = samples
        while (at < limit) {
            val sample = buffer.getShort(at).toInt()
            at += 2
            sum += sample * sample
            if (++count >= window) {
                val rms = sqrt(sum.toDouble() / count) / 32768.0
                val value = (rms * volume * 3.2 * 255).roundToInt().coerceIn(0, 255)
                history = (history shl 8) or value.toLong()
                lastUpdate = now
                count = 0
                sum = 0L
            }
        }
        squares = sum
        samples = count
    }

    fun current(now: Long): Long = if (now - lastUpdate in 0L..STALE_NANOS) history else 0L
}

/** Desktop's weighted envelope. A single loud frame cannot flash the entire border. */
internal fun reflectionLevel(history: Long): Float {
    var sum = 0
    var peak = 0
    for (i in 0..7) {
        val level = ((history ushr (i * 8)) and 255L).toInt()
        sum += level * (8 - i)
        peak = maxOf(level, peak)
    }
    val mean = sum / (36f * 255f)
    val v = ((.82f * mean + .18f * peak / 255f - .04f) / .84f).coerceIn(0f, 1f)
    return v * (1.24f - .24f * v)
}
