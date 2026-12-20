package com.audnext.reader.domain

import kotlin.math.abs

/** Several quick taps of the seek buttons form one operation, so "Undo" recovers the original sentence. */
data class SeekReturn(val positionMs: Long, val lastJump: Long, val resume: Boolean = true) {
    fun valid(now: Long): Boolean = now - lastJump in 0L until 12_000L

    companion object {
        fun after(prior: SeekReturn?, before: Long, after: Long, now: Long, resume: Boolean = true): SeekReturn? {
            if (abs(after - before) < 1_000L) return prior?.takeIf { it.valid(now) }
            val chain = prior?.takeIf { now - it.lastJump in 0L..1_600L }
            val anchor = chain?.positionMs ?: before
            return if (abs(after - anchor) < 1_000L) null else SeekReturn(anchor, now, chain?.resume ?: resume)
        }
    }
}

/** Sleep fades affect this player's gain only. A media-time boundary must be converted to wall time. */
fun sleepGain(
    fadeSeconds: Int,
    remainingClockMs: Long?,
    remainingAudioMs: Long?,
    speed: Float,
): Float {
    if (fadeSeconds <= 0) return 1f
    val remaining =
        remainingClockMs ?: remainingAudioMs?.let { (it / speed.coerceIn(.5f, 3f).toDouble()).toLong() } ?: return 1f
    return (remaining / (fadeSeconds * 1000f)).coerceIn(0f, 1f)
}

/**
 * Absolute book positions work for text chapters that cross MP3 file or HLS window boundaries. A count of zero means
 * repeat indefinitely.
 */
data class ListeningLoop(val start: Long, val end: Long, val count: Int, val pass: Int = 1) {
    fun validFor(duration: Long) =
        start >= 0 &&
            end <= duration &&
            end > start &&
            end - start >= 2000L &&
            count in setOf(0, 2, 3, 5, 10) &&
            pass >= 1 &&
            (count == 0 || pass <= count)

    fun covers(at: Long) = at >= start && at < end

    fun nextPass(): ListeningLoop? =
        if (count > 0 && pass >= count) null else copy(pass = if (pass == Int.MAX_VALUE) 1 else pass + 1)
}

/**
 * A private starting point for the most recent sleep timer that actually stopped playback. This never changes a
 * progress record or creates a server-side bookmark.
 */
@kotlinx.serialization.Serializable
data class BedtimePoint(
    val bookId: String,
    val version: String,
    val title: String,
    val positionMs: Long,
    val createdAt: Long,
) {
    fun finish(book: String, versionId: String, at: Long): BedtimeRecord? {
        val same = book == bookId && versionId == version
        if (same && positionMs == at) return null
        return BedtimeRecord(this, at.takeIf { same && it > positionMs })
    }
}

@kotlinx.serialization.Serializable
data class BedtimeRecord(val start: BedtimePoint, val stoppedAt: Long? = null) {
    fun earlier(minutes: Int): Long? {
        val end = stoppedAt ?: return null
        if (minutes !in 1..360) return null
        return (end - minutes * 60000L).takeIf { it > start.positionMs }
    }
}
