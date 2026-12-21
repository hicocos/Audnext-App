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
) {
    val current: FavoriteAudio
        get() = entries[index]

    fun stopAfter(count: Int) = (index + count - 1).coerceAtMost(entries.lastIndex)
}

internal suspend fun loadFavoriteOrder(
    album: String?,
    selected: String?,
    page: suspend (String?) -> Page<TrackFavorite>,
): FavoriteOrder {
    val entries = mutableListOf<FavoriteAudio>()
    val cursors = hashSetOf<String>()
    val seen = hashSetOf<String>()
    var cursor: String? = null
    do {
        val next = page(cursor)
        currentCoroutineContext().ensureActive()
        for (row in next.items) {
            if (!row.current || !row.playable || !row.item.canListen || row.track.durationMs <= 0)
                continue
            if (album != null && row.item.itemId != album) continue
            if (!seen.add(row.track.trackId)) continue
            entries += FavoriteAudio(row.item.itemId, row.item.title, row.mediaVersionId, row.track)
        }
        cursor = next.nextCursor?.takeIf { it.isNotEmpty() }
        check(cursor == null || cursors.add(cursor)) { "收藏列表已变化，请刷新后重试" }
    } while (cursor != null)
    val start = if (selected == null) 0 else entries.indexOfFirst { it.track.trackId == selected }
    check(start >= 0) { "这条音频已移除或暂不可播放" }
    check(entries.isNotEmpty()) { "没有可播放的收藏音频" }
    return FavoriteOrder(entries, start)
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
