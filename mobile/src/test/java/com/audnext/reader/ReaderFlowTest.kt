package com.audnext.reader

import com.audnext.reader.core.json
import com.audnext.reader.data.ActiveOrder
import com.audnext.reader.data.Preferences
import com.audnext.reader.data.update
import com.audnext.reader.data.withoutLegacyQueue
import com.audnext.reader.domain.*
import com.audnext.reader.feature.HistoryTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ReaderFlowTest {
    private val legacyId = "00000000-0000-0000-0000-000000000000"
    private val listId = "7db05af8-4887-4835-9334-2d09816725f1"

    @Test
    fun oldServerResponsesOnlyExposeNamedLists() {
        val response =
            json.decodeFromString<Page<BookList>>(
                """{"items":[{"collection_id":"$legacyId","revision":2,"name":null,"items":[]},
                   {"collection_id":"$listId","revision":1,"name":"待听","items":[]}]}"""
            )
        val lists = response.items.filter(BookList::isNamed)
        assertEquals(listOf("待听"), lists.map { it.label })
        assertEquals(false, lists.single().copy(collectionId = legacyId).isNamed)
        assertEquals(false, lists.single().copy(name = " ").isNamed)
        assertThrows(IllegalArgumentException::class.java) {
            response.items.first().update(listOf("book"), "待听")
        }
    }

    @Test
    fun upgradeDropsOldPlaybackContextAndPreservesBookListsAndOtherPreferences() {
        val old =
            Preferences(
                homeActions = listOf("favorites", "queue", "lists"),
                activeOrder = ActiveOrder("book", legacyId),
                speed = 1.75f,
            )
        val clean = old.withoutLegacyQueue()
        assertEquals(old.copy(homeActions = listOf("favorites", "lists"), activeOrder = null), clean)
        val named = clean.copy(activeOrder = ActiveOrder("book", listId))
        assertEquals(named, named.withoutLegacyQueue())
        assertEquals(Preferences(), Preferences().withoutLegacyQueue())
    }

    @Test
    fun appendSendsAnEmptyBaseAndOnlyNewMembers() {
        val source = BookList(listId, 14, "待听", listOf(Entry("A", "A"), Entry("B", "B")))
        val change = source.update(listOf("A", "B", "C"))
        assertEquals(ListUpdate(14, listOf("C"), "待听", emptyList()), change)
        assertEquals(ListUpdate(14, emptyList(), "待听", listOf("A")), source.update(listOf("B")))
    }

    @Test
    fun historyOpensUnfinishedFirstAndKeepsADirectCompletedRoute() {
        assertEquals(
            listOf(
                Triple("history", "未听完", "in_progress"),
                Triple("history/completed", "已听完", "completed"),
            ),
            HistoryTab.entries.map { Triple(it.route, it.label, it.filter.query) },
        )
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
