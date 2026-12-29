package com.audnext.reader.playback

import com.audnext.reader.domain.Book
import com.audnext.reader.domain.Entry
import com.audnext.reader.domain.Page
import com.audnext.reader.domain.Track
import com.audnext.reader.domain.TrackFavorite

/** Visible information from the tapped row. A remembered position is never a playback request. */
data class PlayerPreview(
    val book: Book,
    val positionMs: Long? = book.card?.progressMs,
    val track: Track? = null,
) {
    fun matching(item: String, version: String?): PlayerPreview? {
        if (book.itemId != item) return null
        val known = book.timeline?.mediaVersionId ?: book.mediaVersionId
        return takeIf { version == null || known == null || version == known }
    }
}

internal fun Entry.trackPreview(): PlayerPreview {
    // A collection's preview.duration_ms is the selected track's length, not the album length.
    val album = book().copy(mediaVersionId = mediaVersionId, durationMs = null)
    return PlayerPreview(album, track?.offsetMs, track)
}

internal class PlayerStart(
    val ticket: String,
    owner: String,
    preview: PlayerPreview?,
    val visible: Page<TrackFavorite>?,
) {
    fun accepts(owner: String?, id: String) = state.owner == owner && ticket == id

    val state =
        PlayState(
            owner = owner,
            openingId = preview?.book?.itemId,
            preview = preview,
            preparing = "正在准备",
            playRequested = true,
        )
}

// Only the player and its dock see this projection. Widgets, progress, bookmarks and the media
// session must keep reading the engine's state until it has verified the selected audio.
internal fun PlayState.forDisplay(): PlayState {
    if (!opening) return this
    val detail = book?.takeIf { it.itemId == openingId }
    val version = detail?.timeline?.mediaVersionId ?: detail?.mediaVersionId
    val hint = openingId?.let { preview?.matching(it, version) }
    val shown =
        detail
            ?: hint?.book
            ?: favorites
                ?.current
                ?.takeIf { it.itemId == openingId }
                ?.let {
                    Book(it.itemId, it.album, mediaVersionId = it.version)
                }
    val duration = shown?.timeline?.durationMs ?: shown?.durationMs
    return copy(
        book = shown,
        preview = hint,
        positionMs =
            (hint?.positionMs ?: positionMs).coerceIn(
                0L,
                duration?.coerceAtLeast(0L) ?: Long.MAX_VALUE,
            ),
    )
}
