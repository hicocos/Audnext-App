package com.audnext.reader

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import com.audnext.reader.data.ApiFailure
import com.audnext.reader.domain.Book
import com.audnext.reader.domain.Card
import com.audnext.reader.domain.Cover
import com.audnext.reader.domain.Permissions
import com.audnext.reader.domain.Person
import com.audnext.reader.domain.Position
import com.audnext.reader.domain.Timeline
import com.audnext.reader.domain.Track
import com.audnext.reader.feature.AlbumContent
import com.audnext.reader.feature.AlbumScrollConnection
import com.audnext.reader.feature.ChapterPosition
import com.audnext.reader.feature.Load
import com.audnext.reader.feature.albumDescription
import com.audnext.reader.feature.albumPreview
import com.audnext.reader.feature.chapterPosition
import com.audnext.reader.playback.PlayState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AlbumDetailTest {
    private val timeline = Timeline("v1", 2000, listOf(Track("a", 0, 1000), Track("b", 1000, 1000)))
    private val book = Book("book", "Album", mediaVersionId = "v1", timeline = timeline)
    private val playing =
        PlayState(owner = "reader", book = book, playing = true, playRequested = true)
    private val saved = Position("v1", "b", 50, 1050)

    @Test
    fun aTappedBookCanPaintTheHeaderWithoutGrantingPlaybackOrRestoringProgress() {
        val playerBook =
            book.copy(
                cover = Cover("/api/v1/media/v1/covers/a"),
                permissions = Permissions(play = true, download = true),
                authors = listOf(Person("a", "作者")),
                narrators = listOf(Person("n", "演播者")),
                favorite = true,
            )
        val preview = playerBook.albumPreview()
        assertEquals(book.title, preview.title)
        assertEquals(playerBook.cover, preview.cover)
        assertEquals(timeline.durationMs, preview.durationMs)
        assertEquals("作者", preview.authorLine)
        assertEquals("演播者", preview.narratorLine)
        assertNull(preview.timeline)
        assertNull(preview.permissions)
        assertFalse(preview.isFavorite)
        val card = Card(authors = listOf("甲"), narrators = listOf("乙"), progressMs = 800)
        val fromSearch = book.copy(card = card).albumPreview()
        assertEquals("甲", fromSearch.authorLine)
        assertEquals("乙", fromSearch.narratorLine)
        assertNull(fromSearch.card?.progressMs)
    }

    @Test
    fun aCardIsOnlyAHeaderWhileTheDetailAndLocalCopyArePending() {
        val remote = Load<Book>()
        val local = Load<Book?>()
        val preview = book.albumPreview()
        fun content(id: String = book.itemId) = AlbumContent(id, preview, remote, local, true)
        assertSame(preview, content().header)
        assertNull(content().book)
        assertFalse(content().failed)
        assertNull(content("another").header)
        assertNull(AlbumContent(book.itemId, null, remote, local, true).header)
        local.replace(null)
        assertSame(preview, content().header)
        val revised = Book(book.itemId, "新标题", mediaVersionId = "v2")
        remote.replace(revised)
        assertSame(revised, content().header)
        assertSame(revised, content().book)
    }

    @Test
    fun theCachedDirectoryIsReadOnlyUntilTheServerOrAValidDownloadTakesOver() = runBlocking {
        val detail = Load<Book>()
        val local = Load<Book?>()
        val cached = Load<Book?>()
        val old = book.copy(description = "上次的简介")
        cached.replace(old)
        fun content(valid: Boolean = true) =
            AlbumContent(book.itemId, book.albumPreview(), detail, local, valid, cached)
        assertSame(old, content().display)
        assertSame(old, content().header)
        assertNull(content().book)
        assertFalse(content().failed)
        detail.run { throw ApiFailure(503, "UNAVAILABLE") }
        local.replace(null)
        assertSame(old, content().display)
        assertNull(content().book)
        assertFalse(content().failed)
        local.replace(book)
        assertSame(book, content().book)
        assertSame(old, content(valid = false).display)
        val updated = book.copy(description = "最新简介", permissions = Permissions(play = true))
        detail.replace(updated)
        assertSame(updated, content().book)
        assertSame(updated, content().display)
        detail.run { throw ApiFailure(404, "NOT_FOUND") }
        assertTrue(content().failed)
        assertNull(content().book)
        assertNull(content().display)
        assertNull(content().header)
    }

    @Test
    fun aNewItemLibraryOrMediaVersionCannotUseTheOldDirectory() {
        val detail = Load<Book>()
        val local = Load<Book?>()
        val cached = Load<Book?>()
        cached.replace(book.copy(libraryId = "library"))
        for (card in
            listOf(
                book.copy(itemId = "other"),
                book.copy(libraryId = "other"),
                book.copy(mediaVersionId = "v2", timeline = null),
            )) {
            val preview = card.albumPreview()
            val content = AlbumContent(card.itemId, preview, detail, local, true, cached)
            assertNull(content.display)
            assertNull(content.book)
            assertSame(preview, content.header)
        }
    }

    @Test
    fun aDeniedDetailSuppressesEvenAnOutstandingOrValidOfflineCopy() = runBlocking {
        for (status in listOf(401, 403, 404, 410)) {
            val remote = Load<Book>()
            val local = Load<Book?>()
            fun content() = AlbumContent(book.itemId, book.albumPreview(), remote, local, true)
            remote.run { throw ApiFailure(status, "DENIED") }
            assertTrue(content().failed)
            assertNull(content().header)
            local.replace(book)
            assertNull(content().book)
            remote.run {
                assertFalse(content().failed)
                assertNull(content().header)
                book
            }
            assertSame(book, content().book)
        }
    }

    @Test
    fun aTemporaryFailureWaitsForTheLocalReadAndNeverLeavesAPreviewStuck() = runBlocking {
        val remote = Load<Book>()
        val local = Load<Book?>()
        fun content(valid: Boolean = true) =
            AlbumContent(book.itemId, book.albumPreview(), remote, local, valid)
        remote.run { throw ApiFailure(503, "UNAVAILABLE") }
        assertFalse(content().failed)
        assertNotNull(content().header)
        local.replace(null)
        assertTrue(content().failed)
        assertNull(content().header)
        local.replace(book)
        assertSame(book, content().book)
        assertTrue(content(valid = false).failed)
        assertNull(content(valid = false).header)
    }

    private class ScrollRange(private var remaining: Float) :
        ScrollableState by ScrollableState({ 0f }) {
        override val canScrollForward
            get() = remaining > 0f

        override fun dispatchRawDelta(delta: Float): Float {
            val consumed = minOf(remaining, delta)
            remaining -= consumed
            return consumed
        }
    }

    @Test
    fun albumScrollSplitsUpwardMotionAtTheEndOfTheOverview() {
        val scroll = AlbumScrollConnection(ScrollRange(30f), ScrollRange(50f))
        val drag = Offset(9f, -70f)
        val header = scroll.onPreScroll(drag, NestedScrollSource.UserInput)
        assertEquals(Offset(0f, -30f), header)
        assertEquals(
            Offset(0f, -40f),
            scroll.onPostScroll(header, drag - header, NestedScrollSource.UserInput),
        )
        val fling = Offset(0f, -25f)
        assertEquals(Offset.Zero, scroll.onPreScroll(fling, NestedScrollSource.SideEffect))
        assertEquals(
            Offset(0f, -10f),
            scroll.onPostScroll(Offset.Zero, fling, NestedScrollSource.SideEffect),
        )
    }

    @Test
    fun tabSwipesAndDownwardDragsStayWithTheActiveList() {
        val scroll = AlbumScrollConnection(ScrollRange(40f), ScrollRange(0f))
        for (delta in listOf(Offset(200f, 0f), Offset(0f, 35f))) {
            assertEquals(Offset.Zero, scroll.onPreScroll(delta, NestedScrollSource.UserInput))
            assertEquals(
                Offset.Zero,
                scroll.onPostScroll(Offset.Zero, delta, NestedScrollSource.UserInput),
            )
        }
        val drag = Offset(0f, -50f)
        val header = scroll.onPreScroll(drag, NestedScrollSource.UserInput)
        assertEquals(Offset(0f, -40f), header)
        assertEquals(
            Offset.Zero,
            scroll.onPostScroll(header, drag - header, NestedScrollSource.UserInput),
        )
    }

    @Test
    fun openingAnUnheardAlbumDiffersFromPlayingItsFirstMillisecond() {
        assertNull(book.chapterPosition("reader", PlayState()))
        assertEquals(ChapterPosition(0, true), book.chapterPosition("reader", playing))
        assertEquals(
            ChapterPosition(1000, true),
            book.chapterPosition("reader", playing.copy(positionMs = 1000), saved),
        )
    }

    @Test
    fun anotherAlbumAccountOrMediaVersionCannotLightUpTheDirectory() {
        val changed =
            book.copy(mediaVersionId = "v2", timeline = timeline.copy(mediaVersionId = "v2"))
        for (state in
            listOf(
                playing.copy(book = book.copy(itemId = "other")),
                playing.copy(owner = "other"),
                playing.copy(book = changed),
                playing.copy(openingId = "other"),
            )) {
            assertNull(book.chapterPosition("reader", state))
            assertEquals(ChapterPosition(1050), book.chapterPosition("reader", state, saved))
        }
        assertNull(changed.chapterPosition("reader", playing, saved))
    }

    @Test
    fun pausedBufferingAndFinishedChaptersRemainLocatableWithoutAPlayingMarker() {
        val at = playing.copy(positionMs = 1200)
        for (state in
            listOf(
                at.copy(playing = false, playRequested = false),
                at.copy(playing = false),
                at.copy(preparing = "正在缓冲"),
                at.copy(error = "播放失败"),
                at.copy(finished = true),
            )) {
            assertEquals(ChapterPosition(1200), book.chapterPosition("reader", state, saved))
        }
    }

    @Test
    fun literalDescriptionBreaksBecomeParagraphs() {
        assertEquals("第一段。\n\n第二段。\n\n第三段。", albumDescription("第一段。`n`n第二段。`n`n第三段。"))
        assertEquals("上\n下\n尾", albumDescription("上`r`n下`n尾"))
        val plain = "English names, n n, `name` and `n`.\n\n原有换行。"
        assertEquals(plain, albumDescription(plain))
    }
}
