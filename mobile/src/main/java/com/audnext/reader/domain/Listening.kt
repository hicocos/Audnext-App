package com.audnext.reader.domain

import java.time.Instant
import java.time.ZoneId

/**
 * Assign elapsed listening time to the user's local days, including the two sides of midnight and clocks whose offset
 * changes at the date boundary.
 */
fun listeningDays(endMs: Long, elapsedMs: Long, zone: ZoneId = ZoneId.systemDefault()): Map<String, Long> {
    if (elapsedMs <= 0) return emptyMap()
    val slices = linkedMapOf<String, Long>()
    var cursor = endMs - elapsedMs
    while (cursor < endMs) {
        val day = Instant.ofEpochMilli(cursor).atZone(zone).toLocalDate()
        val midnight = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val next = minOf(midnight, endMs)
        slices[day.toString()] = next - cursor
        cursor = next
    }
    return slices
}

data class ListeningExcerpt(val bookId: String, val title: String, val chapter: String?, val at: Long, val note: String)

fun renderExcerpts(excerpts: List<ListeningExcerpt>): String = buildString {
    appendLine("Audnext 听书笔记")
    val groups = excerpts.groupBy { it.bookId }.values.sortedBy { it.first().title }
    appendLine("共 ${groups.size} 本书，${excerpts.size} 条记录")
    for (book in groups) {
        appendLine()
        appendLine("《${book.first().title}》")
        for (item in book.sortedBy { it.at }) {
            appendLine()
            append("[${clock(item.at)}]")
            if (!item.chapter.isNullOrBlank() && !item.note.startsWith(item.chapter)) append("  ${item.chapter}")
            appendLine()
            appendLine(item.note.trim())
        }
    }
}
