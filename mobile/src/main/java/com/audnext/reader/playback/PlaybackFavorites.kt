package com.audnext.reader.playback

import com.audnext.reader.data.*
import com.audnext.reader.domain.FavoriteTracks
import com.audnext.reader.domain.Timeline
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.withTimeoutOrNull

internal data class FavoriteAlbum(val owner: String, val item: String, val timeline: Timeline)

internal fun PlayState.favoriteAlbum(ownerId: String): FavoriteAlbum? {
    val book = this.book ?: return null
    val layout = book.timeline ?: return null
    if (
        owner != ownerId ||
            openingId != null ||
            layout.tracks.isEmpty() ||
            book.mediaVersionId != layout.mediaVersionId
    )
        return null
    return FavoriteAlbum(owner, book.itemId, layout)
}

internal data class TrackHeart(
    val login: FavoriteEdits,
    val item: String,
    val version: String,
    val track: String,
    val saved: Boolean,
)

internal data class PlayingFavorites(
    val album: FavoriteAlbum,
    val edits: FavoriteEdits,
    val snapshot: FavoriteTracks? = null,
    val error: String? = null,
) {
    val busy
        get() = snapshot == null && error == null

    fun heart(position: Long, changes: FavoriteState): TrackHeart? {
        val layout = album.timeline
        if (snapshot?.mediaVersionId != layout.mediaVersionId) return null
        val track = layout.tracks[layout.trackIndex(position)].trackId
        return TrackHeart(
            edits,
            album.item,
            layout.mediaVersionId,
            track,
            changes.isSaved(track, track in snapshot.trackIds),
        )
    }
}

/** A platform rating may precede the first album read. Never retarget it after a switch. */
internal suspend fun StateFlow<PlayingFavorites?>.heartForRating(
    album: FavoriteAlbum,
    edits: FavoriteEdits,
    position: Long,
): TrackHeart? {
    val result = withTimeoutOrNull(5_000L) {
        // A null before the read starts is normal. A null after it starts cancels the request.
        dropWhile { it == null }.first { reading ->
            reading == null || reading.album != album || reading.edits !== edits || !reading.busy
        }
    } ?: return null
    if (result.album != album || result.edits !== edits) return null
    return result.heart(position, edits.state.value)
}

/** The session owns the one album read shared by the player and the system card. */
internal class PlaybackFavorites {
    private val results = MutableStateFlow<PlayingFavorites?>(null)
    val state = results.asStateFlow()
    private val refresh = MutableStateFlow(0)

    fun reload() = refresh.update { it + 1 }

    suspend fun observe(
        accounts: Accounts,
        connectivity: Connectivity,
        playback: StateFlow<PlayState>,
    ) {
        accounts.current.collectLatest { connection ->
            results.value = null
            if (connection == null) return@collectLatest
            val albums = playback.map { it.favoriteAlbum(connection.id) }.distinctUntilChanged()
            val enabled = connection.rules.map { it.trackFavorites }.distinctUntilChanged()
            combine(albums, enabled, connectivity.network, refresh) { album, supported, network, _
                    ->
                    album?.takeIf { supported && network != null }
                }
                .collectLatest load@{ album ->
                    if (album == null) {
                        results.value = null
                        return@load
                    }
                    val existing = state.value?.takeIf { it.album == album }?.snapshot
                    val edits = connection.trackEdits
                    results.value = PlayingFavorites(album, edits, existing)
                    val revision = edits.revision
                    val response = attempt { connection.reader.favoriteTracks(album.item) }
                    currentCoroutineContext().ensureActive()
                    response
                        .onSuccess {
                            edits.reconcile(album.timeline, it, revision)
                            results.value = PlayingFavorites(album, edits, it)
                        }
                        .onFailure {
                            results.value = PlayingFavorites(album, edits, error = it.explain())
                        }
                }
        }
    }

    fun clear() {
        results.value = null
    }
}
