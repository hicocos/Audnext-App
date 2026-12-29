package com.audnext.reader.feature

import com.audnext.reader.domain.Chapter
import com.audnext.reader.domain.clock
import com.audnext.reader.domain.displayTitle
import com.audnext.reader.playback.PlayState

// A catalog card can give us a whole-book progress bar before chapter boundaries are known.
// Keep the provisional range local to the display. It cannot be used for a seek or a bookmark.
internal class PlayerReadout(state: PlayState) {
    private val layout = state.timeline
    val total = layout?.durationMs ?: state.book?.durationMs
    val hasPosition =
        !state.opening ||
            state.preview?.positionMs != null ||
            state.positionMs > 0 ||
            state.favorites != null
    private val selected = state.preview?.track
    val chapter =
        state.favorites?.current?.chapter
            ?: selected?.let {
                Chapter(it.trackId, it.displayTitle, it.offsetMs, it.offsetMs + it.durationMs)
            }
            ?: if (hasPosition) layout?.chapter(state.positionMs) else null
    val title = chapter?.title ?: state.book?.title ?: "正在读取书籍"
    val start = chapter?.startMs ?: 0L
    val duration = chapter?.let { it.endMs - it.startMs } ?: total
    val canSeek = !state.opening && layout != null

    fun elapsed(position: Long) = if (hasPosition) clock(position - start) else "—:—"

    val end
        get() = duration?.let(::clock) ?: "—:—"
}
