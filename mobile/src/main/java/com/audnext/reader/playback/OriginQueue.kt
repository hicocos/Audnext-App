package com.audnext.reader.playback

import androidx.core.os.bundleOf
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.audnext.reader.domain.Chapter
import com.audnext.reader.domain.FavoriteAudio
import com.audnext.reader.domain.newId

/** Origin Player subscribes directly to these parents using framework MediaBrowser options. */
internal object OriginPlayer {
    const val PACKAGE = "com.vivo.musicwidgetmix"
    const val SERVICE = "com.vivo.musicwidgetmix.support.service"
    const val CURRENT = "vivomusicmix_current_list"
    const val FAVORITES = "vivomusicmix_favorite_list"
    const val LOCAL = "vivomusicmix_local_list"
    const val PAGE = "vivomusicmix_key_media_page"
    const val MORE = "vivomusicmix_key_has_more"
    const val LIST = "vivomusicmix_key_list"
    const val PAGE_SIZE = 50

    fun isItem(id: String) = id.startsWith("$CURRENT:")
}

/**
 * The browser sees the listener's current order, independent of Media3's one-window lookahead.
 * A new order gets new IDs. A stale card can never select the same index in another book.
 */
internal class OriginQueue(
    private val album: String,
    private val chapters: List<Chapter>,
    val favorites: List<FavoriteAudio>? = null,
) {
    private val token = newId()
    val size = favorites?.size ?: chapters.size

    fun mediaId(index: Int): String {
        require(index in 0 until size)
        return "${OriginPlayer.CURRENT}:$index~$token"
    }

    fun indexOf(id: String, source: String? = null): Int? {
        if (source != null && source != OriginPlayer.CURRENT) return null
        if (!OriginPlayer.isItem(id)) return null
        val index = id.substringAfter(':').substringBefore('~').toIntOrNull() ?: return null
        return index.takeIf { it in 0 until size && id == mediaId(it) }
    }

    fun pageIndices(page: Int, pageSize: Int): IntRange {
        if (page < 0 || pageSize <= 0) return IntRange.EMPTY
        val count = minOf(pageSize, OriginPlayer.PAGE_SIZE)
        val start = page.toLong() * count
        if (start >= size) return IntRange.EMPTY
        return start.toInt() until minOf(size.toLong(), start + count).toInt()
    }

    fun page(page: Int, pageSize: Int): List<MediaItem> {
        val indices = pageIndices(page, pageSize)
        return indices.map { index -> item(index, if (index == indices.last) page + 1 else null) }
    }

    fun item(index: Int, nextPage: Int? = null): MediaItem {
        val favorite = favorites?.get(index)
        val title = favorite?.title ?: chapters[index].title
        val subtitle = favorite?.album ?: album
        val metadata =
            MediaMetadata.Builder()
                .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK_CHAPTER)
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .setTitle(title)
                .setDisplayTitle(title)
                .setSubtitle(subtitle)
                .setArtist(subtitle)
        if (nextPage != null) {
            metadata.setExtras(
                bundleOf(
                    OriginPlayer.PAGE to nextPage,
                    OriginPlayer.MORE to (index < size - 1),
                )
            )
        }
        return MediaItem.Builder().setMediaId(mediaId(index)).setMediaMetadata(metadata.build()).build()
    }
}
