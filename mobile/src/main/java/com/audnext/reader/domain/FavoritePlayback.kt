package com.audnext.reader.domain

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** The playback service keeps this order in memory, scoped to the signed-in reader. */
data class FavoriteAudio(
    val itemId: String,
    val album: String,
    val version: String,
    val track: Track,
) {
    val title: String = track.label?.takeIf { it.isNotBlank() } ?: "第 ${track.ordinal} 集"
    val endMs: Long = track.offsetMs + track.durationMs
    val chapter = Chapter(track.trackId, title, track.offsetMs, endMs)

    fun contains(ms: Long) = ms in track.offsetMs until endMs

    fun canPrefetch(windowEnd: Long) = windowEnd < endMs

    fun clamp(ms: Long) = ms.coerceIn(track.offsetMs, endMs - 1)

    fun matches(layout: Timeline): Boolean {
        val current = layout.tracks.getOrNull(track.ordinal - 1) ?: return false
        return layout.mediaVersionId == version &&
            current.trackId == track.trackId &&
            current.offsetMs == track.offsetMs &&
            current.durationMs == track.durationMs
    }
}

data class FavoriteOrder(
    val entries: List<FavoriteAudio>,
    val index: Int,
    val list: ListRun? = null,
    val albumId: String? = null,
    val nextCursor: String? = null,
    val visited: Set<String> = emptySet(),
) {
    val current: FavoriteAudio
        get() = entries[index]

    val hasMore get() = nextCursor != null
    val atEnd get() = !hasMore && index == entries.lastIndex

    fun stopAfter(count: Int) =
        if (hasMore) index + count - 1 else (index + count - 1).coerceAtMost(entries.lastIndex)

    fun remainingStop(stop: Int?) =
        stop?.takeIf { it >= index }?.let { if (hasMore) it else it.coerceAtMost(entries.lastIndex) }
}

internal suspend fun loadFavoriteOrder(
    album: String?,
    selected: String?,
    visible: Page<TrackFavorite>? = null,
    page: suspend (String?) -> Page<TrackFavorite>,
): FavoriteOrder {
    // The scrolling UI retains the whole loaded prefix and its next cursor.
    // A stale selection must not force a scan of the remaining library.
    val start = FavoriteOrder(emptyList(), 0, albumId = album).extendFavorites(selected) { cursor ->
        if (visible == null) page(cursor)
        else {
            check(cursor == null) { "这条音频已移除或暂不可播放" }
            visible
        }
    }
    check(start.entries.isNotEmpty()) { "没有可播放的收藏音频" }
    return start
}

// Read at most as far as the selected audio. On a later page failure the
// previous order and its cursor remain intact for the next attempt.
internal suspend fun FavoriteOrder.extendFavorites(
    selected: String? = null,
    page: suspend (String?) -> Page<TrackFavorite>,
): FavoriteOrder {
    if (entries.isNotEmpty() && nextCursor == null) return this
    val album = albumId
    val result = entries.toMutableList()
    val cursors = visited.toMutableSet()
    val seen = entries.mapTo(hashSetOf()) { it.track.trackId }
    var cursor: String? = nextCursor
    var start = if (selected == null) index else -1
    do {
        val next = page(cursor)
        currentCoroutineContext().ensureActive()
        for (row in next.items) {
            if (!row.current || !row.playable || !row.item.canListen || row.track.durationMs <= 0)
                continue
            if (album != null && row.item.itemId != album) continue
            if (!seen.add(row.track.trackId)) continue
            if (row.track.trackId == selected) start = result.size
            result += FavoriteAudio(row.item.itemId, row.item.title, row.mediaVersionId, row.track)
        }
        cursor = next.nextCursor?.takeIf { it.isNotEmpty() }
        check(cursor == null || cursors.add(cursor)) { "收藏列表已变化，请刷新后重试" }
    } while (cursor != null && (start < 0 || result.size == entries.size))
    check(start >= 0) { "这条音频已移除或暂不可播放" }
    return copy(entries = result, index = start, nextCursor = cursor, visited = cursors)
}

// Keep this cache local to one transition so later changes from other clients
// are visible, even when both tracks belong to the same album.
internal suspend fun FavoriteOrder.resolveFavorite(
    direction: Int,
    exact: Boolean,
    lookup: suspend (String) -> FavoriteTracks?,
): FavoriteOrder? {
    val saved = mutableMapOf<String, FavoriteTracks?>()
    var candidate = index
    while (candidate in entries.indices) {
        currentCoroutineContext().ensureActive()
        val audio = entries[candidate]
        if (audio.itemId !in saved) saved[audio.itemId] = lookup(audio.itemId)
        currentCoroutineContext().ensureActive()
        val membership = saved[audio.itemId]
        if (
            membership?.mediaVersionId == audio.version &&
                audio.track.trackId in membership.trackIds
        )
            return copy(index = candidate)
        if (exact) break
        candidate += direction
    }
    return null
}
