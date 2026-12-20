package com.audnext.reader.domain

import java.nio.ByteBuffer
import java.nio.charset.Charset
import kotlinx.serialization.Serializable

@Serializable data class Cue(val startMs: Long, val endMs: Long, val text: String)

@Serializable
data class TimedText(
    val filename: String,
    val cues: List<Cue>,
    val shift: Long = 0L,
    val originMs: Long = 0L,
    val limitMs: Long = Long.MAX_VALUE,
) {
    // After calibration, clipping a cue from a single track must never seek into its neighbour.
    fun allowsShift(delta: Long): Boolean =
        cues.isNotEmpty() && delta > originMs - cues.last().endMs && delta < limitMs - cues.first().startMs

    fun lineAt(bookMs: Long): Int {
        val t = bookMs - shift
        var start = 0
        var end = cues.size
        while (start < end) {
            val i = (start + end) ushr 1
            if (cues[i].startMs <= t) start = i + 1 else end = i
        }
        return start - 1
    }

    fun startAt(index: Int, duration: Long): Long =
        (cues[index].startMs + shift).coerceIn(originMs, minOf(limitMs, duration) - 1)

    fun stopAt(index: Int, duration: Long): Long =
        (cues[index].endMs + shift).coerceIn(originMs, minOf(limitMs, duration))
}

/** The caller provides the duration of the selected scope. Persist only normalized plain text and book times. */
object CaptionParser {
    const val MAXIMUM_BYTES = 4 * 1024 * 1024
    const val MAXIMUM_LINES = 50_000
    private val stamp = Regex("""^(?:(\d{1,6}):)?(\d{1,6}):(\d{1,2})(?:[\.,](\d{1,3}))?$""")

    private val lyric = Regex("""\[(\d{1,6}):(\d{1,2})(?:[.,:](\d{1,3}))?\]""")
    private val adjustment = Regex("""\[offset:\s*([+\-]?\d{1,8})\]""", RegexOption.IGNORE_CASE)
    private val tags =
        Regex(
            """</?(?:i|u|b|ruby|rt|c|v|lang|font|br)(?:\b|\.)[^<>]{0,150}>|<\d[\d:.,]{2,17}>|\{\\[^}]{1,200}\}""",
            RegexOption.IGNORE_CASE,
        )

    private data class Line(val at: Long, val end: Long?, val content: String)

    internal fun decode(bytes: ByteArray): String {
        require(bytes.size in 1..MAXIMUM_BYTES) { "请选择不超过 4 MB 的有效字幕文件" }
        val bom =
            bytes.size >= 2 &&
                ((bytes[0] == (-1).toByte() && bytes[1] == (-2).toByte()) ||
                    (bytes[0] == (-2).toByte() && bytes[1] == (-1).toByte()))
        if (bom) return String(bytes, Charsets.UTF_16)
        return runCatching { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString() }
            .getOrElse { String(bytes, Charset.forName("GB18030")) }
    }

    internal fun millis(raw: String): Long? {
        val parts = stamp.matchEntire(raw.trim())?.groupValues ?: return null
        val hours = parts[1].toLongOrNull() ?: 0L
        val minutes = parts[2].toLong()
        val seconds = parts[3].toLong()
        if (seconds >= 60 || (parts[1].isNotEmpty() && minutes >= 60)) return null
        val ms = parts[4].padEnd(3, '0').toLong()
        return ((hours * 60 + minutes) * 60 + seconds) * 1000 + ms
    }

    private fun clean(value: String): String =
        value
            .replace(tags, "")
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
            .replace("\u0000", "")
            .trim()
            .take(2048)

    private fun timed(lines: List<String>): List<Line> = buildList {
        var i = 0
        while (i < lines.size) {
            val row = lines[i++].trim()
            if (row.startsWith("NOTE ") || row == "NOTE" || row == "STYLE" || row == "REGION") {
                while (i < lines.size && lines[i].isNotBlank()) i++
                continue
            }
            if ("-->" !in row) continue
            val start = millis(row.substringBefore("-->")) ?: continue
            val end = millis(row.substringAfter("-->").trim().takeWhile { !it.isWhitespace() }) ?: continue
            val text = buildString {
                while (i < lines.size && lines[i].isNotBlank() && "-->" !in lines[i]) {
                    if (length < 2048) appendLine(lines[i].take(2048))
                    i++
                }
            }
            val content = clean(text)
            if (end > start && content.isNotEmpty()) add(Line(start, end, content))
            require(size <= MAXIMUM_LINES) { "字幕过长，请按书或按音轨拆分" }
        }
    }

    private fun lyrics(lines: List<String>): List<Line> {
        val shift = lines.firstNotNullOfOrNull { adjustment.find(it)?.groupValues?.get(1)?.toLongOrNull() } ?: 0L
        return buildList {
            var total = 0L
            for (row in lines) {
                val times = lyric.findAll(row).take(101).toList()
                if (times.isEmpty() || times.size > 100) continue
                val text = clean(row.substring(times.last().range.last + 1).trim())
                if (text.isBlank()) continue
                for (match in times) {
                    val parts = match.groupValues
                    val time = millis("${parts[1]}:${parts[2]}.${parts[3].ifEmpty { "0" }}") ?: continue
                    total += text.length
                    require(size < MAXIMUM_LINES && total <= MAXIMUM_BYTES) { "字幕过长，请按音轨拆分" }
                    add(Line((time - shift).coerceAtLeast(0L), null, text))
                }
            }
        }
    }

    fun parse(bytes: ByteArray, filename: String, duration: Long, origin: Long = 0L): TimedText {
        require(duration > 0 && origin >= 0 && origin <= Long.MAX_VALUE - duration)
        val text = decode(bytes).removePrefix("\uFEFF")
        require(text.count { it == '\n' || it == '\r' } <= 500_000) { "字幕行数过多，请分段导入" }
        val lines = text.lines()
        val matches = if (text.contains("-->")) timed(lines) else lyrics(lines)
        require(matches.isNotEmpty()) { "没有识别到时间轴，请选择 SRT、VTT 或 LRC 字幕" }
        val entries = matches.filter { it.at in 0L until duration }.sortedBy { it.at }.groupBy { it.at }.values.toList()
        require(entries.isNotEmpty()) { "字幕时间超出当前音频，请确认所选文件和时间范围" }
        val cues = entries.mapIndexed { i, batch ->
            val first = batch.first()
            val next = entries.getOrNull(i + 1)?.first()?.at ?: duration
            val end = minOf(batch.mapNotNull { it.end }.maxOrNull() ?: next, next, duration)
            val content = batch.map { it.content }.distinct().joinToString("\n").take(2048)
            Cue(origin + first.at, origin + end, content)
        }
        return TimedText(filename.take(160), cues, originMs = origin, limitMs = origin + duration)
    }
}
