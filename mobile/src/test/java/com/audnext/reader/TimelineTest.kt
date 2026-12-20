package com.audnext.reader

import com.audnext.reader.domain.*
import org.junit.Assert.*
import org.junit.Test

class TimelineTest {
    private val layout =
        Timeline(
            "version",
            150_000,
            tracks = listOf(Track("one", 0, 60_000), Track("two", 60_000, 90_000)),
            chapters =
                listOf(
                    Chapter("a", "序", 0, 20_000),
                    Chapter("b", "跨轨章", 20_000, 120_000),
                    Chapter("c", "尾声", 120_000, 150_000),
                ),
        )

    @Test
    fun exactTrackBoundaryAndEnd() {
        layout.validate()
        assertEquals(Position("version", "two", 0, 60_000), layout.position(60_000))
        assertEquals(Position("version", "two", 15_000, 75_000), layout.position(75_000))
        assertEquals(Position("version", "two", 90_000, 150_000), layout.position(151_000))
        assertEquals(2, layout.chapterIndex(150_000))
        assertEquals(0L, layout.position(-20).bookMs)
    }

    @Test
    fun dragStaysInsideChapterWhileChapterButtonCrossesTracks() {
        assertEquals(1, layout.chapterIndex(60_000))
        assertEquals(70_000, layout.seekInChapter(60_000, .5f))
        assertEquals(119_999, layout.seekInChapter(60_000, 1f))
        assertEquals(120_000L, layout.nextChapter(60_000))
        assertEquals(20_000L, layout.previousChapter(126_000))
        assertEquals(150_000L, layout.seekInChapter(120_000, 1f))
        assertEquals(120_000L, layout.endAfter(55_000, 1))
        assertEquals(150_000L, layout.endAfter(55_000, 5))
    }

    @Test
    fun fallbackAndOverlaps() {
        val audio = layout.copy(chapters = emptyList())
        assertEquals(1, audio.chapterIndex(60_000))
        assertEquals(60_000L, audio.sections[1].startMs)
        val nested =
            layout.copy(
                chapters =
                    listOf(
                        Chapter("a", "story", 5_000, 40_000),
                        Chapter("b", "detail", 17_000, 23_000),
                        Chapter("c", "next", 52_000, 150_000),
                    )
            )
        assertEquals(0, nested.chapterIndex(21_000))
        assertEquals(0, nested.chapterIndex(32_000))
        assertEquals(-1, nested.chapterIndex(41_000))
        assertEquals("整书", nested.chapter(1_000).title)
        assertEquals(2, nested.chapterIndex(53_000))
    }

    @Test
    fun shortChapterIsNeverSkippedEntirely() {
        val intro = layout.sections[0]
        assertEquals(5_000, introTarget(intro, 5, 4, 0))
        assertEquals(0, introTarget(intro, 8, 12, 0))
        assertEquals(10_000, introTarget(intro, 5, 0, 10_000))
    }

    @Test
    fun inconsistentTrackLayoutIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            layout.copy(tracks = listOf(Track("one", 0, 59_999), layout.tracks.last())).validate()
        }
    }

    @Test
    fun twentyThousandChaptersAreAddressable() {
        val chapters = List(20_000) { i -> Chapter(i.toString(), "title $i", i * 10_000L, (i + 1) * 10_000L) }
        val long = Timeline("book", 200_000_000, listOf(Track("audio", 0, 200_000_000)), chapters)
        assertEquals(19_998, long.chapterIndex(199_980_100))
        assertEquals(199_990_000L, long.nextChapter(199_980_100))
    }
}
