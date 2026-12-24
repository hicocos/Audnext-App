package com.audnext.reader.data

import com.audnext.reader.domain.FavoriteTracks
import com.audnext.reader.domain.Timeline
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class FavoriteState(
    val revision: Int = 0,
    val overrides: Map<String, Boolean> = emptyMap(),
) {
    fun isSaved(id: String, fallback: Boolean): Boolean = overrides[id] ?: fallback
}

/** One set of edits per login and media kind. All changes run on the main dispatcher. */
internal class FavoriteEdits {
    private val updates = MutableStateFlow(FavoriteState())
    val state = updates.asStateFlow()
    val revision
        get() = state.value.revision

    private val pending = mutableSetOf<String>()

    fun value(id: String, saved: Boolean) = state.value.isSaved(id, saved)

    fun reconcile(id: String, saved: Boolean, beforeRead: Int) {
        val current = state.value
        if (beforeRead == revision && id !in pending && id in current.overrides)
            updates.value = current.copy(overrides = current.overrides + (id to saved))
    }

    fun reconcile(timeline: Timeline, snapshot: FavoriteTracks, beforeRead: Int) {
        val current = state.value
        if (
            beforeRead != revision ||
                current.overrides.isEmpty() ||
                snapshot.mediaVersionId != timeline.mediaVersionId
        )
            return
        val reconciled = current.overrides.toMutableMap()
        for (track in timeline.tracks) {
            val id = track.trackId
            if (id in reconciled && id !in pending) reconciled[id] = id in snapshot.trackIds
        }
        updates.value = current.copy(overrides = reconciled)
    }

    suspend fun toggle(id: String, saved: Boolean, save: suspend (Boolean) -> Unit): Boolean {
        if (!pending.add(id)) return false
        val previous = state.value.overrides[id]
        val next = !value(id, saved)
        updates.value = state.value.copy(overrides = state.value.overrides + (id to next))
        try {
            save(next)
            updates.value = state.value.copy(revision = revision + 1)
            return true
        } catch (failure: Throwable) {
            val latest = state.value.overrides
            updates.value =
                state.value.copy(
                    overrides = if (previous == null) latest - id else latest + (id to previous)
                )
            throw failure
        } finally {
            pending.remove(id)
        }
    }
}

internal suspend fun Connection.toggleTrackFavorite(
    itemId: String,
    trackId: String,
    saved: Boolean,
): Boolean {
    if (!rules.value.trackFavorites || trackEdits.value(trackId, saved) != saved) return false
    return trackEdits.toggle(trackId, saved) { to ->
        if (to) reader.favoriteTrack(itemId, trackId) else reader.unfavoriteTrack(itemId, trackId)
    }
}
