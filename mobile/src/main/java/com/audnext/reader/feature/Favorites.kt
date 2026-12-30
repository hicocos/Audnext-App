@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.R
import com.audnext.reader.domain.*

@Composable
internal fun Favorites() {
    val r = reader
    var category by rememberSaveable { mutableIntStateOf(0) }
    var all by rememberSaveable { mutableStateOf(false) }
    val tracks = r.site.trackFavorites && category == 1
    if (r.site.trackFavorites) {
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = indent).padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("专辑", !tracks) { category = 0 }
                Chip("音频", tracks) { category = 1 }
            }
            if (tracks) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AudioView("按专辑", !all) { all = false }
                    VerticalDivider(Modifier.height(14.dp))
                    AudioView("全部音频", all) { all = true }
                }
            }
        }
    }
    val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    holder.SaveableStateProvider(if (!tracks) "albums" else if (all) "all" else "groups") {
        if (tracks && all) FavoriteTrackList()
        else if (tracks) FavoriteTrackAlbums()
        else {
            val albums by r.changes.albums.state.collectAsStateWithLifecycle()
            val books =
                pages(
                    "favorites",
                    refresh = listOf(albums.revision, r.foregroundGeneration),
                    identity = Book::itemId,
                ) { cursor ->
                    val result = r.api.favorites(cursor)
                    Page(result.items.map { it.item }, result.nextCursor)
                }
            BookResults(books, empty = "还没有收藏专辑，点击专辑页的爱心即可添加")
        }
    }
}

@Composable
private fun AudioView(label: String, selected: Boolean, choose: () -> Unit) {
    Text(
        label,
        Modifier.clip(RoundedCornerShape(10.dp))
            .selectable(selected, role = Role.Tab, onClick = choose)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        color = if (selected) colors.primary else muted,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        fontSize = 14.sp,
    )
}

@Composable
private fun FavoriteTrackAlbums() {
    val r = reader
    val tracks by r.changes.tracks.state.collectAsStateWithLifecycle()
    val groups =
        pages(
            "favorite-track-albums",
            refresh = listOf(tracks.revision, r.foregroundGeneration, r.online),
            identity = { it: TrackFavoriteAlbum -> it.item.itemId },
        ) { cursor ->
            r.api.trackFavoriteAlbums(cursor)
        }
    AudioResults(groups, key = { it.item.itemId }) { group ->
        val album = group.item
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClickLabel = "查看收藏的音频") { r.go("favorite-tracks/${album.itemId}") }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            BookArt(album, Modifier.width(58.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    album.title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Hint("已收藏 ${group.trackCount} 条音频")
            }
            ReaderIcon(R.drawable.ic_chevron_right, null, tint = muted)
        }
    }
}

@Composable
internal fun FavoriteTrackList(itemId: String? = null) {
    val r = reader
    val edits = r.changes.tracks
    val tracks by edits.state.collectAsStateWithLifecycle()
    val entries =
        pages(
            "favorite-tracks",
            itemId,
            refresh = listOf(tracks.revision, r.foregroundGeneration, r.online),
            identity = { it: TrackFavorite -> it.track.trackId },
        ) { cursor ->
            val before = edits.revision
            r.api.trackFavorites(cursor, itemId).also { page ->
                for (entry in page.items) edits.reconcile(entry.track.trackId, true, before)
            }
        }
    if (itemId != null) {
        val album = entries.items.firstOrNull()?.item
        Header(album?.title ?: "收藏的音频") {
            Action(R.drawable.ic_library_books, "查看专辑详情") { r.book(itemId, album) }
        }
    }
    AudioResults(entries, key = { it.track.trackId }, albumId = itemId) {
        FavoriteTrackRow(it, itemId, entries)
    }
}

@Composable
private fun <T> AudioResults(
    results: Pager<T>,
    key: (T) -> Any,
    albumId: String? = null,
    row: @Composable (T) -> Unit,
) {
    val r = reader
    PullToRefreshBox(results.refreshing && results.items.isNotEmpty(), results::refresh) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = sectionList("shelf"),
            contentPadding =
                PaddingValues(
                    start = indent,
                    end = indent,
                    top = 4.dp,
                    bottom = 16.dp + LocalDockInset.current,
                ),
        ) {
            if (results.items.isNotEmpty()) {
                item {
                    ReaderButton(
                        onClick = { r.startFavorites(albumId) },
                        enabled = r.site.webPlayback != false && !r.site.maintenance,
                        modifier = Modifier.padding(bottom = 8.dp),
                    ) {
                        ReaderIcon(R.drawable.ic_play_arrow, null)
                        Spacer(Modifier.width(5.dp))
                        Text("全部播放")
                    }
                }
            }
            items(results.items, key = key) { row(it) }
            item {
                results.Tail(
                    if (albumId != null) "这张专辑下没有收藏的音频" else "还没有收藏音频",
                    "播放时点击播放器里的爱心，收藏正在收听的音频。",
                )
            }
        }
    }
}

private fun Reader.startFavorites(
    albumId: String?,
    trackId: String? = null,
    visible: Page<TrackFavorite>? = null,
) {
    if (vm.accounts.current.value !== connection) return
    controls.playFavorites(albumId, trackId, visible)
    if (!playerBeside) go("player")
}

@Composable
private fun FavoriteTrackRow(entry: TrackFavorite, albumId: String?, entries: Pager<TrackFavorite>) {
    val inAlbum = albumId != null
    val r = reader
    val book = entry.item
    val track = entry.track
    val tracks by r.changes.tracks.state.collectAsStateWithLifecycle()
    val saved = tracks.isSaved(track.trackId, true)
    val playable =
        entry.current && entry.playable && r.site.webPlayback != false && !r.site.maintenance
    val play = { r.startFavorites(albumId, track.trackId, Page(entries.items, entries.cursor)) }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!inAlbum) {
            BookArt(
                book,
                Modifier.width(52.dp).clickable(onClickLabel = "查看本专辑收藏的音频") {
                    r.go("favorite-tracks/${book.itemId}")
                },
            )
        }
        Column(
            Modifier.weight(1f).padding(start = if (inAlbum) 0.dp else 12.dp, end = 4.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                entry.title,
                Modifier.fillMaxWidth().clickable(enabled = playable, onClick = play),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!inAlbum)
                Text(
                    book.title,
                    Modifier.fillMaxWidth().clickable(onClickLabel = "查看本专辑收藏的音频") {
                        r.go("favorite-tracks/${book.itemId}")
                    },
                    color = muted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            Hint(
                when {
                    !entry.current -> "旧版音频"
                    !playable -> "暂不可播放"
                    else -> clock(track.durationMs)
                }
            )
        }
        FilledTonalIconButton(play, enabled = playable, modifier = Modifier.size(44.dp)) {
            ReaderIcon(R.drawable.ic_play_arrow, "播放音频《${entry.title}》")
        }
        Action(
            if (saved) R.drawable.ic_favorite_filled else R.drawable.ic_favorite,
            if (saved) "取消收藏音频《${entry.title}》" else "收藏音频《${entry.title}》",
            colors.primary,
        ) {
            r.favoriteTrack(book.itemId, track.trackId, saved)
        }
    }
}
