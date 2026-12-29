package com.audnext.reader

import com.audnext.reader.domain.*
import com.audnext.reader.feature.PlayerReadout
import com.audnext.reader.feature.chapterPosition
import com.audnext.reader.feature.listTarget
import com.audnext.reader.playback.*
import org.junit.Assert.*
import org.junit.Test

class PlayerPreviewTest {
    private val tracks = List(3) { i -> Track("t$i", i * 60_000L, 60_000, "章节 $i", i + 1) }
    private val timeline = Timeline("v1", 180_000, tracks)
    private val card =
        Book(
            "id",
            "专辑",
            mediaVersionId = "v1",
            durationMs = timeline.durationMs,
            cover = Cover("/api/v1/covers/one"),
            card = Card(progressMs = 78_000),
        )
    private val detail = card.copy(timeline = timeline, card = null)

    private fun start(preview: PlayerPreview?) = PlayerStart("request", "owner", preview, null)

    @Test
    fun theTappedCardIsVisibleBeforeTheServiceConnectsWithoutChangingThePlayRequest() {
        val opening = start(PlayerPreview(card)).state
        val display = opening.forDisplay()
        val readout = PlayerReadout(display)
        assertEquals(card, display.book)
        assertTrue(display.opening)
        assertEquals("专辑", readout.title)
        assertEquals(78_000L, display.positionMs)
        assertEquals("01:18", readout.elapsed(display.positionMs))
        assertEquals("03:00", readout.end)
        assertNull(readout.chapter)
        assertFalse(readout.canSeek)
        assertNull(opening.book)
        assertNull(opening.timeline)
        assertEquals(0L, opening.positionMs)
        assertFalse(opening.playing)
    }

    @Test
    fun detailResolvesThePreviewChapterAndOnlyTheSessionCanEnablePositionActions() {
        val opening = start(PlayerPreview(card)).state.copy(book = detail, preparing = "正在恢复进度")
        val display = opening.forDisplay()
        val readout = PlayerReadout(display)
        assertEquals("章节 1", readout.title)
        assertEquals("00:18", readout.elapsed(display.positionMs))
        assertEquals("01:00", readout.end)
        assertFalse(readout.canSeek)
        assertNull(display.favoriteAlbum("owner"))
        assertNull(display.listTarget("owner"))
        assertNull(detail.chapterPosition("owner", display))

        val live =
            opening.copy(openingId = null, preview = null, positionMs = 132_000, preparing = "正在缓冲")
        assertSame(live, live.forDisplay())
        val playing = PlayerReadout(live)
        assertTrue(playing.canSeek)
        assertEquals("章节 2", playing.title)
        assertEquals("00:12", playing.elapsed(live.positionMs))
    }

    @Test
    fun selectedChapterIsAvailableEvenBeforeNetworkButUnknownResumeDoesNotShowChapterOne() {
        val selected = start(PlayerPreview(detail, 120_000)).state.forDisplay()
        assertEquals("章节 2", PlayerReadout(selected).title)
        assertFalse(PlayerReadout(selected).canSeek)
        val resume = start(PlayerPreview(detail)).state.forDisplay()
        val unknown = PlayerReadout(resume)
        assertNull(unknown.chapter)
        assertEquals("专辑", unknown.title)
        assertEquals("—:—", unknown.elapsed(resume.positionMs))
        assertEquals(
            "章节 0",
            PlayerReadout(start(PlayerPreview(detail, 0)).state.forDisplay()).title,
        )
    }

    @Test
    fun openingNeverUsesThePreviousBookOrAnotherVersionForProgress() {
        val opening = start(PlayerPreview(card)).state
        val different = opening.copy(openingId = "other", book = detail).forDisplay()
        assertNull(different.book)
        assertNull(different.preview)
        assertEquals(0L, different.positionMs)
        val changed =
            detail.copy(mediaVersionId = "v2", timeline = timeline.copy(mediaVersionId = "v2"))
        val refreshed = opening.copy(book = changed).forDisplay()
        assertSame(changed, refreshed.book)
        assertNull(refreshed.preview)
        assertEquals(0L, refreshed.positionMs)
        assertFalse(PlayerReadout(refreshed).hasPosition)
        assertNull(PlayerPreview(card).matching("id", "v2"))
    }

    @Test
    fun aListEntryUsesItsTrackRangeAndNeverTreatsItsLengthAsTheWholeBook() {
        val track = tracks.last()
        val entry =
            Entry("id", "专辑", Preview(track.durationMs), track = track, mediaVersionId = "v1")
        val display = start(entry.trackPreview()).state.forDisplay()
        val readout = PlayerReadout(display)
        assertEquals(track.offsetMs, display.positionMs)
        assertEquals("章节 2", readout.title)
        assertEquals("00:00", readout.elapsed(display.positionMs))
        assertEquals("01:00", readout.end)
        assertNull(readout.total)
        assertFalse(readout.canSeek)
    }

    @Test
    fun aNewRequestSupersedesTheOldTicketAndTheOtherAccountCannotUseIt() {
        val hub = PlaybackHub()
        val first = start(PlayerPreview(card))
        val latest = PlayerStart("next", "owner", PlayerPreview(card.copy(itemId = "next")), null)
        hub.starting.value = first
        hub.starting.value = latest
        assertFalse(hub.starting.compareAndSet(first, null))
        assertSame(latest, hub.starting.value)
        assertFalse(latest.accepts("other", latest.ticket))
        assertFalse(latest.accepts("owner", first.ticket))
        assertTrue(latest.accepts("owner", latest.ticket))
        assertTrue(hub.starting.compareAndSet(latest, null))
    }

    @Test
    fun aMissingEntryHasNoAssumedTimeAndErrorsOrStopsCannotRestoreAnOpening() {
        val waiting = start(null).state.forDisplay()
        assertTrue(waiting.opening)
        assertNull(waiting.book)
        assertFalse(PlayerReadout(waiting).hasPosition)
        val failed = start(PlayerPreview(card)).state.copy(preparing = null, error = "拒绝访问")
        assertSame(failed, failed.forDisplay())
        assertNull(failed.forDisplay().book)
        assertFalse(failed.opening)
        val idle = PlayState()
        assertSame(idle, idle.forDisplay())
        assertFalse(idle.opening)
    }
}
