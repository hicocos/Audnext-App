package com.audnext.reader.domain

import java.util.Locale
import kotlinx.serialization.Serializable

@Serializable data class Position(val mediaVersionId: String, val trackId: String, val trackMs: Long, val bookMs: Long)

@Serializable
data class Track(
    val trackId: String,
    val offsetMs: Long,
    val durationMs: Long,
    val label: String? = null,
    val ordinal: Int = 0,
)

@Serializable
data class Chapter(
    val chapterId: String,
    val title: String,
    val startMs: Long,
    val endMs: Long,
)

@Serializable
data class Timeline(
    val mediaVersionId: String,
    val durationMs: Long,
    val tracks: List<Track>,
    val chapters: List<Chapter> = emptyList(),
) {
    // A title can contain thousands of chapters. Index once per playback timeline.
    val sections: List<Chapter> by lazy {
        chapters.ifEmpty {
            tracks.mapIndexed { i, track ->
                Chapter(
                    track.trackId,
                    track.label?.takeIf(String::isNotBlank) ?: "第 ${i + 1} 轨",
                    track.offsetMs,
                    track.offsetMs + track.durationMs,
                )
            }
        }
    }

    private val ends by lazy {
        var last = 0L
        LongArray(sections.size) { i ->
            last = maxOf(last, sections[i].endMs)
            last
        }
    }

    fun trackIndex(ms: Long): Int {
        check(tracks.isNotEmpty()) { "这本书没有可用的音轨" }
        return (lowerBound(tracks.size) { tracks[it].offsetMs > ms } - 1).coerceAtLeast(0)
    }

    fun position(ms: Long): Position {
        val time = ms.coerceIn(0, durationMs)
        val track = tracks[trackIndex(time)]
        return Position(mediaVersionId, track.trackId, time - track.offsetMs, time)
    }

    // Embedded chapters can overlap or leave gaps. The exact end still belongs to the last chapter.
    fun chapterIndex(ms: Long): Int {
        if (ms < 0 || sections.isEmpty()) return -1
        val t = minOf(ms, durationMs - 1)
        val index = lowerBound(sections.size) { ends[it] > t }
        return if (index < sections.size && sections[index].startMs <= t) index else -1
    }

    fun chapter(ms: Long): Chapter = sections.getOrNull(chapterIndex(ms)) ?: Chapter("book", "整书", 0, durationMs)

    fun nextChapter(ms: Long): Long? =
        sections.getOrNull(lowerBound(sections.size) { sections[it].startMs > ms + 100 })?.startMs

    fun previousChapter(ms: Long): Long {
        val current = chapterIndex(ms)
        return if (current >= 0) sections.getOrNull(current - 1)?.startMs ?: 0
        else sections.getOrNull(lowerBound(sections.size) { sections[it].startMs >= ms } - 1)?.startMs ?: 0
    }

    fun endAfter(ms: Long, count: Int): Long {
        val index = chapterIndex(ms)
        val first = if (index >= 0) index else lowerBound(sections.size) { sections[it].startMs >= ms }
        return sections.getOrNull(first + count - 1)?.endMs?.coerceAtMost(durationMs) ?: durationMs
    }

    fun seekInChapter(ms: Long, fraction: Float): Long {
        val chapter = chapter(ms)
        val last = if (chapter.endMs < durationMs) chapter.endMs - 1 else durationMs
        return (chapter.startMs + ((chapter.endMs - chapter.startMs) * fraction.toDouble()).toLong()).coerceIn(
            chapter.startMs,
            maxOf(chapter.startMs, last),
        )
    }

    fun validate() {
        require(tracks.isNotEmpty() && tracks.first().offsetMs == 0L && durationMs > 0)
        val seen = HashSet<String>()
        var offset = 0L
        for (track in tracks) {
            require(seen.add(track.trackId) && offset == track.offsetMs && track.durationMs > 0)
            offset += track.durationMs
        }
        require(offset == durationMs)
        var start = 0L
        for (chapter in chapters) {
            require(chapter.startMs >= start && chapter.endMs > chapter.startMs && chapter.endMs <= durationMs)
            start = chapter.startMs
        }
    }
}

private inline fun lowerBound(size: Int, match: (Int) -> Boolean): Int {
    var lo = 0
    var hi = size
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (match(mid)) hi = mid else lo = mid + 1
    }
    return lo
}

fun clock(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    val hour = seconds / 3600
    val minute = seconds / 60 % 60
    val sec = seconds % 60
    return if (hour > 0) "%d:%02d:%02d".format(Locale.ROOT, hour, minute, sec)
    else "%02d:%02d".format(Locale.ROOT, minute, sec)
}

fun fraction(at: Long, total: Long?) =
    if (total != null && total > 0L) (at.toDouble() / total).coerceIn(0.0, 1.0).toFloat() else 0f

/** Keep a small positive position visible, without announcing completion before the end. */
fun listeningPercent(at: Long, total: Long?): String {
    if (total == null || total <= 0) return "—"
    if (at <= 0) return "0%"
    if (at >= total) return "100%"
    val percent = at.toDouble() * 100 / total
    if (percent < 0.01) return "<0.01%"
    if (percent > 99.99) return ">99.99%"
    return "%.2f%%".format(Locale.ROOT, percent)
}

fun sizeText(bytes: Long): String =
    when {
        bytes >= 1L shl 30 -> "%.2f GB".format(Locale.ROOT, bytes.toDouble() / (1L shl 30))
        bytes >= 1L shl 20 -> "%.1f MB".format(Locale.ROOT, bytes.toDouble() / (1L shl 20))
        else -> "${bytes / 1024} KB"
    }

/** Only skip an intro on a natural chapter transition. Manual jumps keep their exact position. */
fun introTarget(chapter: Chapter, introSeconds: Int, outroSeconds: Int, at: Long): Long {
    val next = chapter.startMs + introSeconds * 1000L
    return if (at >= chapter.startMs && at < next && next < chapter.endMs - outroSeconds * 1000L) next else at
}
