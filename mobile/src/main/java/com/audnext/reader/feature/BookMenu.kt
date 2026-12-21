package com.audnext.reader.feature

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.audnext.reader.R
import com.audnext.reader.domain.Book

data class BookShortcuts(val book: Book, val recentRevision: Long? = null)

@Composable
internal fun BookMenu(selection: BookShortcuts) {
    val r = reader
    val original = selection.book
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
                    if (playing) R.drawable.ic_pause else R.drawable.ic_play_arrow,
                    if (playing) "暂停" else "收听",
                ) {
                    dismiss()
                    if (playing) r.controls.toggle() else r.play(book.itemId)
                }
            }
            RowItem(R.drawable.ic_auto_stories, "书籍详情") {
                dismiss()
                r.book(book.itemId)
            }
            if (detail.value != null || original.card != null) {
                val liked = r.isFavorite(book)
                RowItem(
                    if (liked) R.drawable.ic_favorite_filled else R.drawable.ic_favorite,
                    if (liked) "取消收藏专辑" else "收藏专辑",
                ) {
                    dismiss()
                    r.favorite(book)
                }
            }
            RowItem(R.drawable.ic_playlist_add, "加入书单") {
                dismiss()
                r.addToList = ListTarget(book)
            }
            RowItem(R.drawable.ic_history, "收听明细") {
                dismiss()
                r.go("activity/${book.itemId}")
            }
            RowItem(R.drawable.ic_share, "分享书籍") { sharing = true }
            if (r.local(book.itemId) != null) {
                RowItem(R.drawable.ic_offline_pin, "管理本机下载") {
                    dismiss()
                    r.go("downloads")
                }
            }
            if (selection.recentRevision != null) {
                RowItem(R.drawable.ic_visibility_off, "从最近在听移除") { hide = true }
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
