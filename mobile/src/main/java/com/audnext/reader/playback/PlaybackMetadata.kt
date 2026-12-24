@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.audnext.reader.playback

import androidx.core.os.bundleOf
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import com.audnext.reader.domain.Book

// Origin Player reads this Long from the platform MediaMetadata. Only advertise controls
// provided by the session. In particular, captions are local and aren't published as lyrics.
private const val ORIGIN_EVENTS = "vivomusicmix.media.metadata.support_event"
private const val PLAY_CONTROL = 1L
private const val MEDIA_INFO = 2L
private const val COVER = 4L
private const val SEEK = 16L
private const val CURRENT_LIST = 256L

/** Keep MediaDescription-based surfaces and clients reading title/artist in agreement. */
internal fun Book.playbackMetadata(
    chapter: String,
    artwork: ByteArray?,
    hasOriginQueue: Boolean = false,
): MediaMetadata {
    val controls = PLAY_CONTROL or MEDIA_INFO or COVER or SEEK
    val heading = chapter.ifBlank { title }
    val credits =
        listOf(authorLine, narratorLine).filter(String::isNotBlank).distinct().joinToString(" · ")
    val subtitle = if (heading == title) credits.ifBlank { "Audnext" } else title
    return MediaMetadata.Builder()
        .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK_CHAPTER)
        .setTitle(heading)
        .setArtist(subtitle)
        .setAlbumTitle(title)
        .setAlbumArtist(credits)
        .setAuthor(authorLine.takeIf(String::isNotBlank))
        .setDisplayTitle(heading)
        .setSubtitle(subtitle)
        .setDescription(credits.takeIf { it.isNotBlank() && it != subtitle })
        .setExtras(bundleOf(ORIGIN_EVENTS to if (hasOriginQueue) controls or CURRENT_LIST else controls))
        .apply { artwork?.let { setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) } }
        .build()
}

// Origin Player needs a different media ID for each chapter. The tag stays local to ExoPlayer.
private val MediaItem.coverKey: Any
    get() = localConfiguration?.tag ?: mediaId

/** A slow cover can arrive after the next window is queued. Preserve each window's own title. */
internal fun Player.updateBookArtwork(mediaId: String, artwork: ByteArray) {
    if (currentMediaItem?.coverKey != mediaId) return
    val start = currentMediaItemIndex
    val windows =
        (start until mediaItemCount)
            .map(::getMediaItemAt)
            .takeWhile { it.coverKey == mediaId }
            .map { item ->
                val metadata =
                    item.mediaMetadata
                        .buildUpon()
                        .setArtworkData(artwork, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                        .build()
                item.buildUpon().setMediaMetadata(metadata).build()
            }
    replaceMediaItems(start, start + windows.size, windows)
}
