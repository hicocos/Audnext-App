@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import android.text.Html
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import kotlinx.coroutines.*

@Composable
fun DetailScreen(id: String, topInset: Dp) {
    val r = reader
    val network by r.vm.connectivity.network.collectAsStateWithLifecycle()
    val row = r.local(id)
    val local =
        fetch(id, row?.version, row?.status, row?.validUntil, slot = "local-book") {
            val downloaded = row ?: r.vm.dao.download(r.id, id)
            if (downloaded != null && downloaded.valid())
                withContext(Dispatchers.IO) { r.vm.downloads.storage.open(downloaded).book }
            else null
        }
    val data =
        fetch(id, refresh = listOf(network, r.foregroundGeneration), slot = "book") {
            check(network != null) { "网络未连接，请在下载中心选择已有书籍" }
            val beforeRead = r.changes.favorites
            r.connection.detail(id).also { r.changes.reconcile(it, beforeRead) }
        }
    val progress =
        fetch(id, refresh = listOf(network, r.listeningSignal), slot = "book-progress") {
            check(network != null) { "网络未连接" }
            r.api.progress(id)
        }
    val completion =
        fetch(id, refresh = listOf(network, r.listeningSignal), slot = "book-completion") {
            check(network != null) { "网络未连接" }
            r.api.completion(id)
        }
    var sharing by remember(id) { mutableStateOf(false) }
    var expanded by rememberSaveable(id) { mutableStateOf(true) }
    var more by remember(id) { mutableStateOf(false) }
    var completeConfirm by remember(id) { mutableStateOf(false) }
    var saving by remember(id) { mutableStateOf(false) }
    val sections = rememberSaveableStateHolder()
    val completed = completion.value
    var tab by rememberSaveable(id) { mutableIntStateOf(0) }
    val live by r.controls.state.collectAsStateWithLifecycle()
    val permittedOffline = data.failure?.let { it !is ApiFailure || it.temporary } != false
    val book = data.value ?: local.value?.takeIf { permittedOffline && row?.valid() != false }
    val saved by
        remember(r.id, id) { r.vm.dao.watchBook(r.id, id) }.collectAsStateWithLifecycle(null)
    val cached = remember(saved) { saved?.position() }
    val position =
        when {
            live.owner == r.id && live.book?.itemId == id -> live.positionMs
            saved?.unconfirmed == true &&
                cached != null &&
                cached.mediaVersionId == book?.mediaVersionId -> cached.bookMs
            progress.value?.position?.mediaVersionId == book?.mediaVersionId ->
                progress.value?.position?.bookMs ?: 0L
            (network == null || progress.busy || progress.error != null) &&
                cached?.mediaVersionId == book?.mediaVersionId -> cached?.bookMs ?: 0L
            else -> 0L
        }
    // Extend only the album into the status area. Changing the scaffold padding
    // here would also displace the outgoing home page during navigation.
    Box(
        Modifier.fillMaxSize().layout { measurable, constraints ->
            val top = topInset.roundToPx()
            val placeable = measurable.measure(constraints.offset(vertical = top))
            layout(placeable.width, placeable.height - top) { placeable.placeRelative(0, -top) }
        }
    ) {
        if (sharing && book != null) ShareBook(book, position.takeIf { it > 0 }) { sharing = false }
        val actions: @Composable RowScope.() -> Unit = {
            if (book != null) {
                val liked = r.isFavorite(book)
                AlbumHeart(liked) { r.favorite(book) }
                Action(Icons.AutoMirrored.Outlined.PlaylistAdd, "加入书单", Color.White) {
                    r.addToList = book
                }
                Box {
                    Action(Icons.Outlined.MoreHoriz, "更多书籍操作", Color.White) { more = true }
                    DropdownMenu(more, { more = false }) {
                        DropdownMenuItem(
                            text = { Text("分享书籍") },
                            leadingIcon = { Icon(Icons.Outlined.Share, null) },
                            onClick = {
                                more = false
                                sharing = true
                            },
                        )
                        if (completed != null)
                            DropdownMenuItem(
                                text = { Text(if (completed.completed) "取消听完" else "标为听完") },
                                leadingIcon = {
                                    Icon(
                                        if (completed.completed) Icons.Outlined.CheckCircle
                                        else Icons.Outlined.RadioButtonUnchecked,
                                        null,
                                    )
                                },
                                enabled = !saving && network != null,
                                onClick = {
                                    more = false
                                    completeConfirm = true
                                },
                            )
                        DropdownMenuItem(
                            text = { Text("收听明细") },
                            leadingIcon = { Icon(Icons.Outlined.History, null) },
                            onClick = {
                                more = false
                                r.go("activity/$id")
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("反馈问题") },
                            leadingIcon = { Icon(Icons.Outlined.Feedback, null) },
                            onClick = {
                                more = false
                                r.go("report/detail/$id")
                            },
                        )
                    }
                }
            }
        }
        if (book == null) {
            Column(Modifier.fillMaxSize()) {
                Spacer(Modifier.fillMaxWidth().background(Color(0xff1f2231)).height(topInset))
                Header("书籍详情")
                if (data.busy || local.busy) Pending("正在打开书籍")
                else
                    StatusPanel(
                        "暂时无法打开书籍",
                        local.error ?: data.error,
                        Icons.Outlined.CloudOff,
                        "重试",
                    ) {
                        local.reload()
                        data.reload()
                    }
            }
        } else {
            val current = book
            if (completeConfirm && completed != null)
                Confirm(
                    if (completed.completed) "取消听完" else "标为听完",
                    "更新《${book.title}》的完成状态，仍会保留收听历史。",
                    "确定",
                    { completeConfirm = false },
                ) {
                    completeConfirm = false
                    saving = true
                    r.vm.launch {
                        try {
                            val result =
                                r.vm.sync.setCompleted(
                                    r.connection,
                                    id,
                                    CompleteRequest(!completed.completed, completed.revision),
                                )
                            completion.replace(result)
                            r.changes.listening++
                        } catch (error: ApiFailure) {
                            if (error.status == 409) completion.reload()
                            throw error
                        } finally {
                            saving = false
                        }
                    }
                }
            val directory = rememberLazyListState()
            val bookmarks = rememberLazyListState()
            val related = rememberLazyListState()
            val active =
                when (tab) {
                    1 -> bookmarks
                    2 -> related
                    else -> directory
                }
            val info = rememberLazyListState()
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val split = maxWidth >= 720.dp || (LocalHinge.current.split && maxWidth >= 570.dp)
                val tabs: @Composable () -> Unit = {
                    Box(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                        ChipLine(listOf("目录", "书签", "相关作品"), tab) { tab = it }
                    }
                }
                val pages: @Composable (@Composable () -> Unit) -> Unit = { header ->
                    sections.SaveableStateProvider("$id/$tab") {
                        when (tab) {
                            0 -> ChapterDirectory(current, position, false, header, directory)
                            1 -> Marks(current, position, false, header, bookmarks)
                            else -> Related(current, header, related)
                        }
                    }
                }
                val album: @Composable () -> Unit = {
                    AlbumPane(current, if (split) info else active, topInset, actions) { identity ->
                        val overview =
                            @Composable {
                                identity()
                                BookSummary(current, position, completed, expanded) {
                                    expanded = !expanded
                                }
                                r.sharedBook
                                    ?.takeIf { it.item == id && it.atMs != null }
                                    ?.let { link ->
                                        val target = link.position(current.timeline)
                                        Row(
                                            Modifier.fillMaxWidth()
                                                .padding(top = 8.dp)
                                                .clip(round)
                                                .background(colors.secondaryContainer)
                                                .padding(start = 13.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Hint(
                                                if (target == null) "音频版本已变化，分享位置已失效"
                                                else "分享位置 · ${clock(target)}",
                                                Modifier.weight(1f),
                                                color = colors.onSecondaryContainer,
                                            )
                                            if (target != null)
                                                TextButton({
                                                    r.play(id, target, version = link.version)
                                                }) {
                                                    Text("从这里听")
                                                }
                                            Action(Icons.Outlined.Close, "关闭分享位置") {
                                                r.sharedBook = null
                                            }
                                        }
                                    }
                            }
                        if (split)
                            LazyColumn(
                                state = info,
                                contentPadding =
                                    PaddingValues(start = indent, end = indent, bottom = 24.dp),
                            ) {
                                item { overview() }
                            }
                        else
                            pages {
                                overview()
                                tabs()
                            }
                    }
                }
                if (split)
                    SplitReader(
                        left = album,
                        right = { Box(Modifier.padding(top = topInset)) { pages(tabs) } },
                    )
                else album()
            }
        }
    }
}

@Composable
private fun BookSummary(
    book: Book,
    at: Long,
    completed: Completion?,
    expanded: Boolean,
    toggleIntro: () -> Unit,
) {
    val r = reader
    val download = rememberStartDownload()
    val layout = book.timeline
    val local = r.local(book.itemId)
    val loaded = local?.status == DownloadRow.READY
    val playing = r.playingId == book.itemId
    val denied = book.permissions?.play != true || book.playbackProblem != null || layout == null
    val summary =
        remember(book.description) {
            book.description?.let {
                if (it.contains(Regex("<[a-zA-Z!/][^>]*>")))
                    Html.fromHtml(it, Html.FROM_HTML_MODE_COMPACT).toString().trim()
                else it.trim()
            }
        }
    AlbumPlayback(book, at, completed, playing || loaded || (book.canListen && !denied), download)
    if (!book.canListen || denied && !loaded) {
        Hint(book.statusText.ifBlank { "此书暂无可用的音轨" }, Modifier.padding(top = 8.dp), colors.error)
        if (denied) TextButton({ r.go("connection/${book.itemId}") }) { Text("检查播放权限") }
    }
    if (book.series.isNotEmpty() || book.tags.isNotEmpty()) {
        LazyRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(book.series) { series ->
                Chip(
                    series.name +
                        (series.sequence ?: series.volume?.toString())?.let { " · $it" }.orEmpty(),
                    false,
                ) {
                    r.entity("series", series.id, series.name)
                }
            }
            items(book.tags) { tag ->
                Text(
                    tag,
                    Modifier.clip(CircleShape)
                        .background(colors.surfaceContainer)
                        .clickable {
                            r.vm.voice.value = tag
                        }
                        .padding(vertical = 9.dp, horizontal = 12.dp),
                    fontSize = 13.sp,
                    color = muted,
                )
            }
        }
    }
    if (!summary.isNullOrEmpty()) {
        var collapsible by
            rememberSaveable(book.itemId) {
                mutableStateOf(summary.length > 75 || summary.lines().size > 4)
            }
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "简介",
                Modifier.weight(1f).semantics { heading() },
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (collapsible)
                TextButton(toggleIntro, contentPadding = PaddingValues(horizontal = 3.dp)) {
                    Text(if (expanded) "收起简介" else "展开简介", fontSize = 13.sp)
                    Icon(
                        if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        null,
                        Modifier.size(17.dp),
                    )
                }
        }
        Text(
            summary,
            Modifier.fillMaxWidth().padding(bottom = 9.dp),
            color = colors.onSurface.copy(alpha = .82f),
            maxLines = if (expanded) Int.MAX_VALUE else 4,
            overflow = TextOverflow.Ellipsis,
            fontSize = 14.sp,
            lineHeight = 24.sp,
            onTextLayout = { if (expanded && it.lineCount > 4) collapsible = true },
        )
    }
}

@Composable
private fun Related(book: Book, header: @Composable () -> Unit, list: LazyListState) {
    val r = reader
    val person = book.authors.firstOrNull()
    val series = book.series.firstOrNull()
    val narrator = book.narrators.firstOrNull()
    val related =
        pages("related", book.itemId, identity = Book::itemId) { cursor ->
            if (series == null && person == null && narrator == null)
                return@pages Page<Book>(emptyList())
            val page =
                r.api.books(
                    author = person?.id?.takeIf { series == null },
                    series = series?.id,
                    narrator = narrator?.id?.takeIf { person == null && series == null },
                    sort = if (series != null) "volume" else "title",
                    cursor = cursor,
                )
            page.copy(items = page.items.filter { it.itemId != book.itemId })
        }
    LazyColumn(
        state = list,
        contentPadding = PaddingValues(start = indent, end = indent, bottom = 18.dp),
    ) {
        item { header() }
        items(related.items) { other ->
            BookRow(other, play = { r.play(other.itemId) })
        }
        item { related.Tail("暂无相关作品") }
    }
}
