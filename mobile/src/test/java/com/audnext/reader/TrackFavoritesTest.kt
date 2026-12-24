package com.audnext.reader

import com.audnext.reader.core.json
import com.audnext.reader.data.FavoriteEdits
import com.audnext.reader.domain.*
import com.audnext.reader.feature.ReaderChanges
import com.audnext.reader.playback.PlayState
import com.audnext.reader.playback.PlayingFavorites
import com.audnext.reader.playback.favoriteAlbum
import com.audnext.reader.playback.heartForRating
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class TrackFavoritesTest {
    private val album = Book("a", "Album", mediaVersionId = "v", favorite = true)
    private val timeline =
        Timeline(
            "v",
            3000,
            listOf(Track("first", 0, 1000, ordinal = 1), Track("second", 1000, 2000, ordinal = 2)),
            listOf(Chapter("across", "Both", 0, 3000)),
        )

    @Test
    fun legacySiteAndNewApiAreDistinct() {
        assertFalse(json.decodeFromString<Site>("""{"name":"old"}""").trackFavorites)
        assertTrue(
            json.decodeFromString<Site>("""{"name":"new","track_favorites":true}""").trackFavorites
        )
        val page =
            json.decodeFromString<Page<TrackFavorite>>(
                """{"items":[{"item":{"item_id":"a","title":"Album","media_version_id":"v"},
                   "track":{"track_id":"second","ordinal":2,"offset_ms":1000,"duration_ms":2000,"label":null},
                   "playable":true,"media_version_id":"v","added_at":"2026-01-01T00:00:00Z"}],
                   "next_cursor":"more"}"""
            )
        val entry = page.items.single()
        assertTrue(entry.current && entry.playable)
        assertEquals(1000L, entry.track.offsetMs)
        assertEquals("第 2 集", entry.title)
        assertEquals("more", page.nextCursor)
        assertFalse(entry.copy(mediaVersionId = "old").current)
        val status =
            json.decodeFromString<FavoriteTracks>(
                """{"media_version_id":"v","track_ids":["second"]}"""
            )
        assertEquals(setOf("second"), status.trackIds)
        assertEquals("v", status.mediaVersionId)
    }

    @Test
    fun groupedFavoritesDoNotRequireAnAlbumHeart() {
        val page =
            json.decodeFromString<Page<TrackFavoriteAlbum>>(
                """{"items":[{"item":{"item_id":"a","title":"Album"},
                    "track_count":47,"last_added_at":"2026-01-01T00:00:00Z"}],
                    "next_cursor":"album-page"}"""
            )
        assertEquals(47, page.items.single().trackCount)
        assertFalse(page.items.single().item.isFavorite)
        assertEquals("album-page", page.nextCursor)
    }

    @Test
    fun trackBoundariesUseAudioEvenInsideOneChapter() {
        assertEquals("first", timeline.position(999).trackId)
        assertEquals("second", timeline.position(1000).trackId)
        assertEquals("second", timeline.position(3000).trackId)
    }

    @Test
    fun independentHeartsSurviveDelayedReadsAndChangesOfTrack() = runBlocking {
        val changes = ReaderChanges()
        val tracks = changes.tracks
        val release = CompletableDeferred<Unit>()
        val write =
            launch(start = CoroutineStart.UNDISPATCHED) {
                tracks.toggle("first", false) {
                    assertTrue(it)
                    release.await()
                }
            }
        assertTrue(tracks.value("first", false))
        assertFalse(tracks.value("second", false))
        assertTrue(changes.favorite(album))
        tracks.toggle("first", false) { fail("double tap") }
        val old = FavoriteTracks("v", emptySet())
        tracks.reconcile(timeline, old, 0)
        assertTrue(tracks.value("first", false))
        tracks.toggle("second", false) { assertTrue(it) }
        release.complete(Unit)
        write.join()
        assertEquals(2, tracks.revision)
        assertEquals(0, changes.favorites)
        assertEquals(0, changes.listening)
        assertFalse(ReaderChanges().tracks.value("first", false))
        tracks.reconcile(timeline, old, 0)
        tracks.reconcile(timeline, old.copy(mediaVersionId = "different"), 2)
        assertTrue(tracks.value("first", false))
        assertTrue(tracks.value("second", false))
        tracks.reconcile(timeline, FavoriteTracks("v", setOf("second")), 2)
        assertFalse(tracks.value("first", false))
        assertTrue(tracks.value("second", false))
        changes.toggle(album) { assertFalse(it) }
        assertTrue(tracks.value("second", false))
    }

    @Test
    fun failedUnsaveRestoresOnlyThatTrack() = runBlocking {
        val tracks = ReaderChanges().tracks
        tracks.toggle("first", false) {}
        val error = runCatching {
            tracks.toggle("first", true) {
                assertFalse(it)
                assertFalse(tracks.value("first", false))
                throw IOException()
            }
        }
        assertTrue(error.exceptionOrNull() is IOException)
        assertTrue(tracks.value("first", false))
        assertEquals(1, tracks.revision)
    }

    private val playing = PlayState(owner = "reader", book = album.copy(timeline = timeline))

    @Test
    fun earlyPlatformRatingWaitsForTheRequestedTrackAndUsesCurrentEdits() = runTest {
        val album = requireNotNull(playing.favoriteAlbum("reader"))
        val edits = FavoriteEdits()
        val state = MutableStateFlow<PlayingFavorites?>(null)
        val request = async(start = CoroutineStart.UNDISPATCHED) {
            state.heartForRating(album, edits, 999)
        }
        state.value = PlayingFavorites(album, edits)
        yield()
        assertFalse(request.isCompleted)
        edits.toggle("first", false) {}
        state.value = PlayingFavorites(album, edits, FavoriteTracks("v", emptySet()))
        val heart = requireNotNull(request.await())
        assertEquals("first", heart.track)
        assertSame(edits, heart.login)
        assertTrue(heart.saved)
        assertFalse(requireNotNull(state.heartForRating(album, edits, 1000)).saved)
    }

    @Test
    fun pendingPlatformRatingDoesNotSurviveInvalidationOrTimeout() = runTest {
        val album = requireNotNull(playing.favoriteAlbum("reader"))
        val edits = FavoriteEdits()
        val pending = PlayingFavorites(album, edits)
        val ready = pending.copy(snapshot = FavoriteTracks("v", emptySet()))
        for (response in listOf(
            null,
            pending.copy(error = "offline"),
            ready.copy(edits = FavoriteEdits()),
            ready.copy(album = album.copy(item = "other")),
            ready.copy(snapshot = FavoriteTracks("old", emptySet())),
            pending, // Virtual time advances to the timeout when no response arrives.
        )) {
            val state = MutableStateFlow<PlayingFavorites?>(pending)
            val request = async(start = CoroutineStart.UNDISPATCHED) {
                state.heartForRating(album, edits, 0)
            }
            state.value = response
            assertNull(request.await())
        }
    }

    @Test
    fun notificationWaitsForTheActiveAccountAlbumAndMediaVersion() {
        assertNull(playing.favoriteAlbum("other"))
        assertNull(playing.copy(openingId = "next").favoriteAlbum("reader"))
        assertNull(playing.copy(book = album).favoriteAlbum("reader"))
        assertNull(
            playing
                .copy(book = album.copy(timeline = timeline.copy(tracks = emptyList())))
                .favoriteAlbum("reader")
        )
        assertNull(
            playing
                .copy(book = album.copy(timeline = timeline, mediaVersionId = "new"))
                .favoriteAlbum("reader")
        )
        val edits = FavoriteEdits()
        val pending = PlayingFavorites(playing.favoriteAlbum("reader")!!, edits)
        assertTrue(pending.busy)
        assertNull(pending.heart(0, edits.state.value))
        val stale = pending.copy(snapshot = FavoriteTracks("old", setOf("first")))
        assertNull(stale.heart(0, edits.state.value))
    }

    @Test
    fun notificationFollowsTrackBoundariesAndRejectsPreviousLoginEvenForTheSameBook() {
        val edits = FavoriteEdits()
        val read =
            PlayingFavorites(
                playing.favoriteAlbum("reader")!!,
                edits,
                FavoriteTracks("v", setOf("first")),
            )
        val first = read.heart(999, edits.state.value)!!
        val second = read.heart(1000, edits.state.value)!!
        assertEquals("first", first.track)
        assertTrue(first.saved)
        assertEquals("second", second.track)
        assertFalse(second.saved)
        assertEquals(second, read.heart(timeline.durationMs, edits.state.value))
        val other = FavoriteEdits()
        assertNotEquals(first, read.copy(edits = other).heart(999, other.state.value))
    }

    @Test
    fun playerAndNotificationSharePendingWritesAndOnlyRollBackTheFailedTrack() = runBlocking {
        val edits = FavoriteEdits()
        val reader = ReaderChanges(edits)
        val read =
            PlayingFavorites(
                playing.favoriteAlbum("reader")!!,
                edits,
                FavoriteTracks("v", emptySet()),
            )
        val initial = read.heart(1, edits.state.value)!!
        val failure = runCatching {
            edits.toggle(initial.track, initial.saved) {
                assertTrue(reader.tracks.value(initial.track, false))
                assertFalse(
                    reader.tracks.toggle(initial.track, true) { fail("write already in flight") }
                )
                reader.tracks.toggle("second", false) { assertTrue(it) }
                throw IOException("read only")
            }
        }
        assertTrue(failure.exceptionOrNull() is IOException)
        assertEquals(initial, read.heart(1, edits.state.value))
        assertTrue(read.heart(1200, edits.state.value)!!.saved)
        assertEquals(1, reader.tracks.revision)
        assertEquals(0, reader.favorites)
    }
}
