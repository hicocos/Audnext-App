package com.audnext.reader

import com.audnext.reader.domain.Book
import com.audnext.reader.domain.Position
import com.audnext.reader.domain.Timeline
import com.audnext.reader.domain.Track
import com.audnext.reader.feature.ChapterPosition
import com.audnext.reader.feature.albumDescription
import com.audnext.reader.feature.chapterPosition
import com.audnext.reader.playback.PlayState
import org.junit.Assert.*
import org.junit.Test

class AlbumDetailTest {
    private val timeline = Timeline("v1", 2000, listOf(Track("a", 0, 1000), Track("b", 1000, 1000)))
    private val book = Book("book", "Album", mediaVersionId = "v1", timeline = timeline)
    private val playing =
        PlayState(owner = "reader", book = book, playing = true, playRequested = true)
    private val saved = Position("v1", "b", 50, 1050)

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
