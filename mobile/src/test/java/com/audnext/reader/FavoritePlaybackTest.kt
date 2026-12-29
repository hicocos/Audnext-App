package com.audnext.reader

import com.audnext.reader.domain.*
import com.audnext.reader.playback.PlayState
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class FavoritePlaybackTest {
    private fun entry(album: String, index: Int) =
        TrackFavorite(
            Book(album, album.uppercase(), mediaVersionId = "v"),
            Track("$album$index", (index - 1) * 1000L, 1000L, ordinal = index),
            true,
            "v",
            "",
        )

    private val first = entry("a", 1)
    private val third = entry("a", 3)
    private val other = entry("b", 1)

    @Test
    fun allPagesAreKeptInOrderAndTrackIdsAreUnique() = runBlocking {
        val batch = (1..100).map { entry("a", it) }
        val queries = mutableListOf<String?>()
        val order =
            loadFavoriteOrder(null, "b1") { cursor ->
                queries += cursor
                if (cursor == null) Page(batch, "next") else Page(listOf(batch.last(), other))
            }
        assertEquals(listOf(null, "next"), queries)
        assertEquals(101, order.entries.size)
        assertEquals("a1", order.entries.first().track.trackId)
        assertEquals(100, order.index)
        assertEquals("b1", order.current.track.trackId)
    }

    @Test
    fun oneAlbumFiltersStaleAndUnplayableRowsAndHonorsAnExplicitSelection() = runBlocking {
        val rows =
            listOf(
                other,
                first.copy(playable = false),
                first.copy(mediaVersionId = "v0"),
                first.copy(item = first.item.copy(availability = "processing")),
                third,
            )
        val order = loadFavoriteOrder("a", null) { Page(rows) }
        assertEquals("a3", order.entries.single().track.trackId)
        val missing = runCatching { loadFavoriteOrder("a", "a1") { Page(rows) } }
        assertTrue(missing.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { loadFavoriteOrder(null, null) { Page(emptyList()) } }.isFailure)
    }

    @Test
    fun repeatedCursorsAndCancellationCannotExtendTheQueue() = runBlocking {
        var count = 0
        val loop = runCatching {
            val start = loadFavoriteOrder(null, null) {
                count++
                Page(listOf(first), "x")
            }
            assertEquals(1, count)
            start.extendFavorites {
                Page(listOf(first), if (++count % 2 == 1) "x" else "y")
            }
        }
        assertTrue(loop.exceptionOrNull() is IllegalStateException)
        assertEquals(3, count)
        val cancelled = launch {
            loadFavoriteOrder(null, null) {
                currentCoroutineContext().cancel()
                Page(listOf(first))
            }
            fail("returned a queue after cancellation")
        }
        cancelled.join()
        assertTrue(cancelled.isCancelled)
    }

    @Test
    fun physicalTrackBoundsOverrideEmbeddedChaptersAndPreventUnstarredPrefetch() = runBlocking {
        val timeline =
            Timeline(
                "v",
                3000,
                listOf(first.track, entry("a", 2).track, third.track),
                listOf(Chapter("all", "All", 0, 3000)),
            )
        val item = loadFavoriteOrder(null, "a3") { Page(listOf(first, third, other)) }.current
        assertEquals("第 3 集", item.title)
        assertEquals(2000L, item.clamp(0))
        assertEquals(2200L, item.clamp(2200))
        assertEquals(2999L, item.clamp(3000))
        assertTrue(item.canPrefetch(2800))
        assertFalse(item.canPrefetch(3000))
        assertFalse(item.contains(3000))
        assertTrue(item.matches(timeline))
        assertFalse(item.matches(timeline.copy(mediaVersionId = "changed")))
        for (replacement in
            listOf(
                third.track.copy(offsetMs = 1900),
                third.track.copy(durationMs = 900),
                other.track,
            )) assertFalse(
            item.matches(timeline.copy(tracks = timeline.tracks.take(2) + replacement))
        )
    }

    @Test
    fun switchingChecksRemovalsAndVersionOncePerAlbumInEachDirection() = runBlocking {
        val order = loadFavoriteOrder(null, null) { Page(listOf(first, third, other)) }
        val requests = mutableListOf<String>()
        val next =
            order.resolveFavorite(1, false) {
                requests += it
                FavoriteTracks("v", setOf("b1"))
            }
        assertEquals(2, next?.index)
        assertEquals(listOf("a", "b"), requests)
        assertNull(order.resolveFavorite(1, true) { FavoriteTracks("v", setOf("b1")) })
        assertNull(order.resolveFavorite(1, false) { FavoriteTracks("old", setOf("a1")) })
        assertNull(order.resolveFavorite(1, false) { null })
        val previous =
            order.copy(index = 1).resolveFavorite(-1, false) { FavoriteTracks("v", setOf("a1")) }
        assertEquals(0, previous?.index)
    }

    @Test
    fun episodeTimerCountsFavoritesAcrossAlbumBoundaries() = runBlocking {
        val order = loadFavoriteOrder(null, "a3") { Page(listOf(first, third, other)) }
        assertEquals(1, order.stopAfter(1))
        assertEquals(2, order.stopAfter(2))
        assertEquals(2, order.stopAfter(20))
        val state = PlayState(favorites = order, favoriteSleepStop = order.stopAfter(2))
        assertEquals("第 3 集", state.chapterTitle)
        assertEquals("播完第 3 条收藏后暂停", state.sleepLabel)
    }

    @Test
    fun aVisibleSelectionDoesNotReadEarlierPagesAndStillVerifiesMembership() = runBlocking {
        val rows = (1..2500).map { entry("a", it) }
        val visible = Page(rows, "later")
        val start = loadFavoriteOrder("a", "a2500", visible) { error("unrelated page") }
        assertEquals(2499, start.index)
        assertEquals("later", start.nextCursor)
        assertEquals(2502, start.remainingStop(2502))
        assertNull(start.resolveFavorite(1, true) { FavoriteTracks("v", emptySet()) })
        assertNull(start.resolveFavorite(1, true) { FavoriteTracks("old", setOf("a2500")) })
        val extended = start.extendFavorites { cursor ->
            assertEquals("later", cursor)
            Page(listOf(entry("a", 2501)))
        }
        assertEquals(2500, extended.remainingStop(2502))
        assertNull(extended.remainingStop(2498))
        var reads = 0
        val missing = runCatching {
            loadFavoriteOrder("a", "a2600", visible) {
                reads++
                Page(emptyList())
            }
        }
        assertTrue(missing.isFailure)
        assertEquals(0, reads)
    }

    @Test
    fun laterNetworkFailureDoesNotBlockStartingOrChangeTheCursor() = runBlocking {
        val start = loadFavoriteOrder("a", "a1") { cursor ->
            assertNull(cursor)
            Page(listOf(first), "later")
        }
        assertFalse(start.atEnd)
        assertEquals(4, start.stopAfter(5))
        assertTrue(runCatching { start.extendFavorites { error("offline") } }.isFailure)
        assertEquals("later", start.nextCursor)
        val extended = start.extendFavorites { cursor ->
            assertEquals("later", cursor)
            Page(listOf(first, third, other))
        }
        assertEquals(listOf("a1", "a3"), extended.entries.map { it.track.trackId })
        assertFalse(extended.hasMore)
        assertEquals(1, extended.stopAfter(5))
    }
}
