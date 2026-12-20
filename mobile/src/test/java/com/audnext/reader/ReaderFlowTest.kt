package com.audnext.reader

import com.audnext.reader.data.queueOrder
import com.audnext.reader.data.update
import com.audnext.reader.domain.*
import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderFlowTest {
    @Test
    fun nextBookMovesOnlyTheSelectedTitle() {
        val prior = listOf("A", "B", "C", "D")
        assertEquals(listOf("B", "C", "A", "D"), queueOrder(prior, "A", "C"))
        assertEquals(listOf("E", "D", "A", "B", "C"), queueOrder(prior, "D", "E"))
        assertEquals(prior, queueOrder(prior, "C", null))
    }

    @Test
    fun appendSendsAnEmptyBaseAndOnlyNewMembers() {
        val source = BookList("queue", 14, null, listOf(Entry("A", "A"), Entry("B", "B")))
        val change = source.update(listOf("A", "B", "C"))
        assertEquals(ListUpdate(14, listOf("C"), null, emptyList()), change)
        assertEquals(ListUpdate(14, emptyList(), null, listOf("A")), source.update(listOf("B")))
    }

    @Test
    fun historyRecoversOrderWithinCommitAndPreservesManualSeeks() {
        fun point(ms: Long) = Position("version", "track", ms, ms)
        fun event(start: Long, second: Int) =
            ListeningEvent(
                second.toString(),
                "session",
                "reader",
                point(start),
                point(start + 15_000L),
                10_000L,
                "2026-12-19T07:09:${second}Z",
                "2026-12-19T07:10:01Z",
            )
        val entries = listOf(event(0, 10), event(100_000, 30), event(15_000, 20), event(0, 10))
        val periods = entries.listeningPeriods()
        assertEquals(2, periods.size)
        assertEquals(100_000L, periods.first().start.bookMs)
        assertEquals(0L, periods.last().start.bookMs)
        assertEquals(30_000L, periods.last().latest.position.bookMs)
        assertEquals(20_000L, periods.last().heardMs)
    }

    @Test
    fun pagesIgnoreOverlapsAndStopAtRepeatedCursors() {
        val pager = com.audnext.reader.feature.Pager<Book>()
        pager.accept(null, Page(listOf(Book("1", "A"), Book("2", "B")), "abc"), Book::itemId)
        pager.accept("abc", Page(listOf(Book("2", "B"), Book("3", "C")), "def"), Book::itemId)
        pager.accept("def", Page(listOf(Book("4", "D")), "abc"), Book::itemId)
        assertEquals(listOf("1", "2", "3", "4"), pager.items.map { it.itemId })
        assertEquals(null, pager.cursor)
    }

    @Test
    fun perBookRateDoesNotChangeAnotherTitle() {
        val prefs = com.audnext.reader.data.Preferences(speed = 1.25f, titleSpeeds = mapOf("A" to 1.5f))
        val adjusted = prefs.speedChange("A", 0.8f)
        assertEquals(0.8f, adjusted.speedFor("A"))
        assertEquals(1.25f, adjusted.speedFor("B"))
    }

    @Test
    fun unparseableClientTimestampsStayReadableAsSeparateEvents() {
        val start = Position("v", "t", 0, 0)
        val end = Position("v", "t", 5000, 5000)
        val first = ListeningEvent("a", "s", "d", start, end, 5000, "unknown", "2026-12-19T00:00:00Z")
        val second =
            first.copy(eventId = "b", intervalStart = end, position = end.copy(bookMs = 10000, trackMs = 10000))
        assertEquals(2, listOf(second, first).listeningPeriods().size)
    }
}
