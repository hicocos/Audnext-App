package com.audnext.reader.feature

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.data.PLAY_QUEUE
import com.audnext.reader.domain.Book

data class BookShortcuts(val book: Book, val recentRevision: Long? = null)

@Composable
internal fun BookMenu(selection: BookShortcuts) {
    val r = reader
    val original = selection.book
    val state by r.controls.state.collectAsStateWithLifecycle()
    val after =
        state.book?.itemId?.takeIf {
            it != original.itemId &&
                state.owner == r.id &&
                !state.finished &&
                (state.collectionId == null || state.collectionId == PLAY_QUEUE)
        }
    val detail =
        fetch(original.itemId) {
            if (
                original.card != null &&
                    selection.recentRevision == null &&
                    original.mediaVersionId != null
            )
                original
            else r.api.book(original.itemId)
        }
    val book = detail.value ?: original
    val dismiss = { r.shortcuts = null }
    var hide by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    if (sharing) {
        ShareBook(book, book.card?.progressMs, dismiss)
        return
    }
    Sheet(book.title, dismiss) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (book.canListen || r.local(book.itemId)?.valid() == true) {
                val playing = r.playingId == book.itemId
                RowItem(
                    if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    if (playing) "暂停" else "收听",
                ) {
                    dismiss()
                    if (playing) r.controls.toggle() else r.play(book.itemId)
                }
            }
            if (book.canListen && state.itemId != book.itemId) {
                RowItem(
                    Icons.Rounded.SkipNext,
                    if (after == null) "加入播放队列" else "下一本播放",
                    if (after != null && !r.prefs.automaticNext) "已关闭自动连播，可从队列手动播放" else null,
                ) {
                    dismiss()
                    r.vm.launch(if (after == null) "已加入播放队列" else "已排到下一本") {
                        r.vm.lists.enqueue(r.connection, book.itemId, after)
                        if (after != null) r.controls.followQueue(after)
                        r.changes.listChanged(PLAY_QUEUE)
                    }
                }
            }
            RowItem(Icons.Outlined.AutoStories, "书籍详情") {
                dismiss()
                r.book(book.itemId)
            }
            if (detail.value != null || original.card != null) {
                val liked = r.isFavorite(book)
                RowItem(
                    if (liked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                    if (liked) "取消收藏" else "加入收藏",
                ) {
                    dismiss()
                    r.favorite(book)
                }
            }
            RowItem(Icons.AutoMirrored.Outlined.PlaylistAdd, "加入书单") {
                dismiss()
                r.addToList = book
            }
            RowItem(Icons.Outlined.History, "收听明细") {
                dismiss()
                r.go("activity/${book.itemId}")
            }
            RowItem(Icons.Outlined.Share, "分享书籍") { sharing = true }
            if (r.local(book.itemId) != null) {
                RowItem(Icons.Outlined.OfflinePin, "管理本机下载") {
                    dismiss()
                    r.go("downloads")
                }
            }
            if (selection.recentRevision != null) {
                RowItem(Icons.Outlined.VisibilityOff, "从最近在听移除") { hide = true }
            }
        }
    }
    if (hide)
        Confirm(
            "从最近在听移除",
            "将《${book.title}》从账号的最近在听列表移除。保留续听进度、本机记录和书签。",
            "移除",
            { hide = false },
        ) {
            dismiss()
            r.vm.launch("已从最近在听移除") {
                r.api.hideRecent(
                    book.itemId,
                    "in_progress",
                    requireNotNull(selection.recentRevision),
                )
                r.changes.recent++
            }
        }
}
