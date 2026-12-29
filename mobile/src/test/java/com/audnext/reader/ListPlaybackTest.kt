package com.audnext.reader

import com.audnext.reader.core.json
import com.audnext.reader.data.update
import com.audnext.reader.domain.*
import com.audnext.reader.feature.listTarget
import com.audnext.reader.playback.PlayState
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class ListPlaybackTest {
    private val tracks = (1..6).map { Track("t$it", (it - 1) * 1000L, 1000, "Title $it", it) }
    private val album = Book("a", "A", timeline = Timeline("v", 6000L, tracks))
    private val whole = Entry("a", "A")

    private fun episode(index: Int) = whole.copy(track = tracks[index - 1], mediaVersionId = "v")

    private val mixed =
        BookList(
            "list",
            4,
            "Mixed",
            listOf(episode(1), episode(3), whole, episode(2)),
            trackCount = 3,
        )

    @Test
    fun selectionFollowsTheAlbumAndCanUseAnInclusiveRange() {
        assertEquals(tracks.slice(1..4), episodeMatches(tracks, "2-5"))
        assertEquals(listOf(tracks.first()), episodeMatches(tracks, "01"))
        assertEquals(1, episodeMatches(tracks, "title 6").size)
        assertTrue(episodeMatches(tracks, "5-2").isEmpty())
        assertEquals("第 1、3–5 集", episodeSelection(listOf(tracks[0]) + tracks.slice(2..4)))
        assertEquals("整本专辑", episodeSelection(emptyList()))
    }

    @Test
    fun payloadsKeepAlbumAndIndividualTrackIdentitiesDistinct() {
        assertEquals("1 本 · 3 集", mixed.sizeLabel)
        assertEquals(listOf("b", "a/t6"), mixed.missing(listOf("a", "a/t1", "b", "a/t6", "a/t6")))
        val edit = mixed.update(listOf("a/t3", "a/t1", "a", "a/t2"))
        assertNull(edit.itemIds)
        assertEquals(listOf(ListMember("a", "t1"), ListMember("a", "t3")), edit.baseEntries)
        assertEquals(edit.baseEntries?.reversed(), edit.entries)
        val payload = json.encodeToString(edit)
        assertFalse(payload.contains("item_ids"))
        assertTrue(payload.contains("base_entries"))
        val legacy = BookList("list", 1, "Legacy", listOf(whole)).update(listOf("a", "b"))
        assertFalse(json.encodeToString(legacy).contains("entries"))
        assertEquals(listOf("b"), legacy.itemIds)
        assertFalse(json.decodeFromString<Site>("""{"name":"old"}""").collectionTracks)
        assertTrue(
            json
                .decodeFromString<Site>("""{"name":"new","collection_tracks":true}""")
                .collectionTracks
        )
    }

    @Test
    fun runStopsAtWholeBooksAndNeverLeaksIntoUnselectedEpisodes() {
        val run = checkNotNull(mixed.audioRun("a/t1"))
        assertEquals(listOf("a/t1", "a/t3"), run.list?.keys)
        assertEquals(999L, run.current.clamp(1001L))
        assertFalse(run.current.canPrefetch(1000L))
        assertEquals("a/t3", mixed.nextEntry("a/t1")?.listKey)
        assertEquals("a", mixed.nextEntry("a/t3")?.listKey)
        assertEquals("a/t2", mixed.nextEntry("a")?.listKey)
        assertNull(mixed.nextEntry("missing"))
        assertNull(mixed.nextEntry("a/t2"))
        assertNull(mixed.audioRun("a"))
        assertEquals(1, mixed.audioRun("a/t2")?.entries?.size)
    }

    @Test
    fun staleAndBlockedTracksCannotFallBackToWholeAlbums() {
        val unavailable =
            mixed.copy(
                items =
                    listOf(
                        whole,
                        episode(2).copy(trackCurrent = false),
                        episode(3).copy(preview = Preview(playable = false)),
                        episode(5),
                    )
            )
        assertNull(unavailable.audioRun("a/t2"))
        assertNull(unavailable.audioRun("a/t3"))
        assertEquals("a/t5", unavailable.nextEntry("a")?.listKey)
        assertFalse(whole.copy(sourceTrackId = "missing").playable)
        assertNull(offlineListEntry(album, "a/old", "a/old"))
        assertNull(offlineListEntry(album, "a/old", "b/t2"))
        val live = checkNotNull(offlineListEntry(album, "a/old", "a/t2"))
        assertEquals("a/old", live.listKey)
        assertEquals("a/t2", live.currentKey)
        assertTrue(mixed.copy(items = listOf(live)).missing(listOf("a/t2")).isEmpty())
    }

    @Test
    fun repeatedAddsAndMovesKeepAlbumEpisodesTogetherInTimelineOrder() {
        val crossed = listOf(episode(6), whole, episode(2), episode(4))
        val rows = crossed.inAlbumOrder().toMutableList()
        assertEquals(listOf("a/t2", "a/t4", "a/t6", "a"), rows.map(Entry::listKey))
        assertFalse(rows.moveAlbum(2, 1))
        assertTrue(rows.moveAlbum(0, 3))
        assertEquals(listOf("a", "a/t2", "a/t4", "a/t6"), rows.map(Entry::listKey))
        assertTrue(rows.moveAlbum(3, 0))
        assertEquals(0..2, rows.albumRange(1))
    }

    @Test
    fun thePlayerCapturesOnlyTheCurrentAudioAndRejectsStaleOwners() {
        val playing = PlayState(owner = "owner", book = album, positionMs = 2000L)
        val target = checkNotNull(playing.listTarget("owner"))
        assertEquals("t3", target.current?.trackId)
        assertNull(playing.listTarget("other"))
        assertNull(playing.copy(openingId = "another").listTarget("owner"))
        val next = playing.copy(positionMs = 3001L)
        assertEquals("t4", next.listTarget("owner")?.current?.trackId)
        assertEquals("t3", target.current?.trackId)
        val bounded = playing.copy(favorites = mixed.audioRun("a/t1"))
        assertEquals("t1", bounded.listTarget("owner")?.current?.trackId)
    }

    @Test
    fun largeMovesSendStableHeadsAndPreserveTheOriginalRevision() {
        val large = (1..8234).map { n ->
            whole.copy(track = Track("track$n", (n - 1) * 1000L, 1000, "Test", n),
                sourceTrackId = "saved$n", mediaVersionId = "v")
        }
        val source = BookList("list", 7, "Test", large + whole, trackCount = large.size)
        val adjacent = source.update(listOf("a") + large.map { it.listKey })
        assertEquals(7L, adjacent.expectedRevision)
        assertEquals(listOf(ListMember("a", "saved1"), ListMember("a")), adjacent.baseEntries)
        assertEquals(adjacent.baseEntries?.reversed(), adjacent.entries)
        assertTrue(json.encodeToString(adjacent).length < 512)
        val other = Entry("b", "B")
        val across = source.copy(items = large + whole + other)
            .update(listOf("a", "b") + large.map { it.listKey }, groupMoves = true)
        assertEquals(
            listOf(GroupMove(ListMember("a", "saved1"), ListMember("b"), true)),
            across.groupMoves,
        )
        assertTrue(json.encodeToString(across).length < 512)
    }
}
