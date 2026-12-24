@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.audnext.reader.playback

import android.os.Bundle
import androidx.core.os.bundleOf
import androidx.media3.common.HeartRating
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Rating
import androidx.media3.common.ThumbRating
import com.audnext.reader.domain.Book

// Origin Player reads this Long from the platform MediaMetadata. Only advertise controls
// provided by the session. In particular, captions are local and aren't published as lyrics.
private const val ORIGIN_EVENTS = "vivomusicmix.media.metadata.support_event"
private const val PLAY_CONTROL = 1L
private const val MEDIA_INFO = 2L
private const val COVER = 4L
private const val SEEK = 16L
private const val FAVORITE = 64L
private const val CURRENT_LIST = 256L

// Native controllers request a particular state. Repeated ratings must not invert it.
internal fun Rating.requestedFavorite(): Boolean? =
    when {
        !isRated -> null
        this is HeartRating -> isHeart
        this is ThumbRating -> isThumbsUp
        else -> null
    }

// Media3 derives the platform rating type from USER_RATING on each item transition.
// Some controllers choose their buttons from the first metadata, before favorites load.
// Unrated means supported but pending. Only null means the track cannot be rated.
internal fun MediaMetadata.withTrackRating(rating: HeartRating?): MediaMetadata {
    val events = extras?.getLong(ORIGIN_EVENTS) ?: 0L
    val controls = if (rating == null) events and FAVORITE.inv() else events or FAVORITE
    if (userRating == rating && overallRating == rating && controls == events) return this
    return buildUpon()
        .setUserRating(rating)
        .setOverallRating(rating)
        .apply {
            if (controls != events)
                setExtras(Bundle(extras ?: Bundle.EMPTY).apply { putLong(ORIGIN_EVENTS, controls) })
        }
        .build()
}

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
        .setExtras(
            bundleOf(ORIGIN_EVENTS to if (hasOriginQueue) controls or CURRENT_LIST else controls)
        )
        .apply { artwork?.let { setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) } }
        .build()
}

// Origin Player needs a different media ID for each chapter. The tag stays local to ExoPlayer.
private val MediaItem.coverKey: Any
    get() = localConfiguration?.tag ?: mediaId

/** Update each loaded window independently. A preloaded track can have a different heart. */
internal fun Player.updateBookRatings(
    mediaId: String,
    current: HeartRating?,
    queued: HeartRating?,
) {
    val start = currentMediaItemIndex
    for (index in start until minOf(start + 2, mediaItemCount)) {
        val item = getMediaItemAt(index)
        if (item.coverKey != mediaId) return
        val metadata = item.mediaMetadata.withTrackRating(if (index == start) current else queued)
        if (metadata !== item.mediaMetadata) {
            replaceMediaItem(index, item.buildUpon().setMediaMetadata(metadata).build())
        }
    }
}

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
