@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import android.text.Html
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.audnext.reader.R
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import kotlin.math.roundToInt
import kotlinx.coroutines.*

// Some desc.txt files contain literal PowerShell line breaks. Keep inline code
// such as `name` and `n` intact, and restore paragraphs after HTML conversion.
private val singleBreak = Regex("`n(?![a-zA-Z0-9_`])")

internal fun albumDescription(source: String): String {
    val text =
        if (source.contains(Regex("<[a-zA-Z!/][^>]*>")))
            Html.fromHtml(source, Html.FROM_HTML_MODE_COMPACT).toString()
        else source
    return text.replace("`r`n", "\n").replace("`n`n", "\n\n").replace(singleBreak, "\n").trim()
}

// Opening a related book can replace the previous destination (launchSingleTop).
// Restore the selected tab and list positions only for the same book.
@Composable
fun DetailScreen(id: String, topInset: Dp) = key(id) {
    val r = reader
    val connection = r.connection
    val changes = r.changes
    val network by connection.network.collectAsStateWithLifecycle()
    val row = r.local(id)
    val local =
        fetch(id, row?.version, row?.status, row?.validUntil, slot = "local-book") {
            val downloaded = row ?: r.vm.dao.download(r.id, id)
            if (downloaded != null && downloaded.valid())
                withContext(Dispatchers.IO) { r.vm.downloads.storage.open(downloaded).book }
            else null
        }
    val data =
        fetch(
            id,
            refresh = listOf(network, r.foregroundGeneration),
            slot = "book",
            retainInFlight = true,
        ) {
            check(network != null) { "网络未连接，请在下载中心选择已有书籍" }
            val beforeRead = changes.favorites
            connection.detail(id).also {
                changes.reconcile(it, beforeRead)
                connection.bookDetails.save(it)
            }
        }
    val listening = listOf(network, r.listeningSignal)
    val progress =
        fetch(id, refresh = listening, slot = "book-progress", retainInFlight = true) {
            check(network != null) { "网络未连接" }
            connection.reader.progress(id)
        }
    val completion =
        fetch(id, refresh = listening, slot = "book-completion", retainInFlight = true) {
            check(network != null) { "网络未连接" }
            connection.reader.completion(id)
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
    val selection = viewModel<AlbumPreview>()
    val preview = selection.forReader(r.connection)
    val savedDetail =
        if (data.value == null && (data.failure as? ApiFailure)?.temporary != false)
            cachedAlbum(connection.bookDetails, id)
        else null
    val content = AlbumContent(id, preview, data, local, row?.valid() != false, savedDetail)
    val book = content.book
    val display = content.display
    val headerBook = content.header
    val accessLost = data.failure?.invalidatesContent() == true
    // The thumbnail may have landed before the server reported a replacement cover.
    if (accessLost || (book != null && preview?.itemId == id && preview.cover != book.cover)) {
        val host = LocalJacketTransition.current
        SideEffect {
            if (preview?.itemId == id) selection.select(r.connection, null)
            if (host?.visit?.item == id) host.visit = null
        }
    }
    val saved by
        remember(r.id, id) { r.vm.dao.watchBook(r.id, id) }.collectAsStateWithLifecycle(null)
    val cached = remember(saved) { saved?.position() }
    val resume =
        when {
            saved?.unconfirmed == true &&
                cached != null &&
                cached.mediaVersionId == headerBook?.mediaVersionId -> cached
            progress.value?.position?.mediaVersionId == headerBook?.mediaVersionId ->
                progress.value?.position
            network == null || progress.busy || progress.error != null -> cached
            else -> null
        }
    val chapterPosition = headerBook?.chapterPosition(r.id, live, resume)
    val position = chapterPosition?.ms ?: 0L
    fun retry() {
        local.reload()
        data.reload()
        progress.reload()
        completion.reload()
    }
    val stale = book == null && display != null && !data.busy && data.failure != null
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
                Action(R.drawable.ic_playlist_add, "加入书单", Color.White) {
                    r.addToList = ListTarget(book)
                }
                Box {
                    Action(R.drawable.ic_more_horiz, "更多书籍操作", Color.White) { more = true }
                    DropdownMenu(more, { more = false }) {
                        DropdownMenuItem(
                            text = { Text("分享书籍") },
                            leadingIcon = { ReaderIcon(R.drawable.ic_share, null) },
                            onClick = {
                                more = false
                                sharing = true
                            },
                        )
                        if (completed != null)
                            DropdownMenuItem(
                                text = { Text(if (completed.completed) "取消听完" else "标为听完") },
                                leadingIcon = {
                                    ReaderIcon(
                                        if (completed.completed) R.drawable.ic_check_circle
                                        else R.drawable.ic_radio_button_unchecked,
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
                            leadingIcon = { ReaderIcon(R.drawable.ic_history, null) },
                            onClick = {
                                more = false
                                r.go("activity/$id")
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("反馈问题") },
                            leadingIcon = { ReaderIcon(R.drawable.ic_feedback, null) },
                            onClick = {
                                more = false
                                r.go("report/detail/$id")
                            },
                        )
                    }
                }
            }
        }
        if (content.failed) {
            Column(Modifier.fillMaxSize()) {
                Spacer(Modifier.fillMaxWidth().background(Color(0xff1f2231)).height(topInset))
                Header("书籍详情")
                StatusPanel(
                    "暂时无法打开书籍",
                    if (accessLost) data.error else local.error ?: data.error,
                    R.drawable.ic_cloud_off,
                    "重试",
                    ::retry,
                )
            }
        } else {
            if (completeConfirm && completed != null && book != null)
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
            // A fresh, temporarily empty Room collection would reset a restored bookmark list.
            val marks = albumMarks(id)
            val active =
                when (tab) {
                    1 -> bookmarks
                    2 -> related
                    else -> directory
                }
            val info = rememberLazyListState()
            val section = rememberLazyListState()
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val split = maxWidth >= 720.dp || (LocalHinge.current.split && maxWidth >= 570.dp)
                val pages: @Composable (@Composable () -> Unit) -> Unit = { header ->
                    AlbumSections(section, active, tab, { tab = it }, header) {
                        if (display == null) AlbumSectionPlaceholder(tab)
                        else if (book == null && tab != 0) {
                            if (stale) StatusPanel("暂时无法刷新", action = "重试", onClick = ::retry)
                            else AlbumSectionPlaceholder(tab)
                        } else sections.SaveableStateProvider("$id/$tab") {
                            when (tab) {
                                0 ->
                                    ChapterDirectory(
                                        display,
                                        chapterPosition,
                                        inPlayer = false,
                                        list = directory,
                                        saved = marks,
                                        actionsEnabled = book != null,
                                    ) {
                                        section.scrollToItem(1)
                                    }
                                1 -> Marks(display, position, inPlayer = false, bookmarks, marks)
                                else -> Related(display, related)
                            }
                        }
                    }
                }
                val overviewScroll = if (split) info else section
                val album: @Composable () -> Unit = {
                    AlbumPane(headerBook, overviewScroll, topInset, actions) { identity ->
                        val overview: @Composable () -> Unit =
                            overview@{
                                identity()
                                if (display == null) {
                                    AlbumPlayback(
                                        book = null,
                                        at = position,
                                        completed = completed?.takeIf { headerBook != null },
                                        enabled = false,
                                        preview = headerBook,
                                    )
                                    return@overview
                                }
                                BookSummary(
                                    display,
                                    position,
                                    completed,
                                    expanded,
                                    overviewScroll,
                                    readOnly = book == null,
                                    retry = if (stale && tab == 0) ::retry else null,
                                ) {
                                    expanded = !expanded
                                }
                                if (book == null) return@overview
                                r.sharedBook
                                    ?.takeIf { it.item == id && it.atMs != null }
                                    ?.let { link ->
                                        val target = link.position(book.timeline)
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
                                                    r.play(book, target, version = link.version)
                                                }) {
                                                    Text("从这里听")
                                                }
                                            Action(R.drawable.ic_close, "关闭分享位置") {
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
                                item { Column { overview() } }
                            }
                        else pages { overview() }
                    }
                }
                if (split)
                    SplitReader(
                        left = album,
                        right = { Box(Modifier.padding(top = topInset)) { pages {} } },
                    )
                else album()
            }
        }
    }
}

@Composable
private fun AlbumSectionPlaceholder(tab: Int) {
    val section = when (tab) {
        1 -> "书签"
        2 -> "相关作品"
        else -> "目录"
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = indent)
            .semantics { contentDescription = "正在加载$section" }
    ) {
        repeat(5) { index ->
            Row(
                Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.size(26.dp).background(muted.copy(.1f), CircleShape))
                Spacer(
                    Modifier.fillMaxWidth(if (index % 2 == 0) .6f else .45f)
                        .height(13.dp)
                        .background(muted.copy(.14f), CircleShape)
                )
            }
        }
    }
}

// The overview and selector share one scroll position. Each list keeps its own position
// below them, even when the next section is empty or still loading.
@Composable
private fun AlbumSections(
    outer: LazyListState,
    inner: LazyListState,
    tab: Int,
    select: (Int) -> Unit,
    overview: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val scroll = remember(outer, inner) { AlbumScrollConnection(outer, inner) }
    TabBody(tab, 3, select, animateContent = false) {
        LazyColumn(Modifier.fillMaxSize().nestedScroll(scroll), state = outer) {
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = indent)) {
                    overview()
                    Box(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                        ChipLine(listOf("目录", "书签", "相关作品"), tab, select)
                    }
                }
            }
            item {
                Box(Modifier.fillParentMaxHeight().fillMaxWidth()) { content() }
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
    overview: LazyListState,
    readOnly: Boolean,
    retry: (() -> Unit)?,
    toggleIntro: () -> Unit,
) {
    val r = reader
    val layout = book.timeline
    val local = r.local(book.itemId)
    val loaded = local?.status == DownloadRow.READY
    val playing = r.playingId == book.itemId
    val denied = book.permissions?.play != true || book.playbackProblem != null || layout == null
    val summary = remember(book.description) { book.description?.let(::albumDescription) }
    AlbumPlayback(
        book.takeUnless { readOnly },
        at,
        completed,
        playing || loaded || (book.canListen && !denied),
        preview = book,
    )
    if (retry != null) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Hint("未能刷新，显示上次的详情", Modifier.weight(1f))
            TextButton(retry) { Text("重试") }
        }
    }
    if (!readOnly && (!book.canListen || denied && !loaded)) {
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
        var collapsible by remember(summary) { mutableStateOf(false) }
        var summaryTop by remember { mutableIntStateOf(0) }
        val action = if (expanded) "收起简介" else "展开简介"
        val toggle =
            if (collapsible)
                Modifier.clickable(
                    interactionSource = null,
                    indication = null,
                    role = Role.Button,
                    onClickLabel = action,
                ) {
                    // A tap near the end of a long description can remove a screenful of text.
                    // Keep the heading reachable without moving a heading that's already visible.
                    if (expanded && overview.firstVisibleItemScrollOffset > summaryTop)
                        overview.requestScrollToItem(0, summaryTop)
                    toggleIntro()
                }
            else Modifier
        Column(
            Modifier.fillMaxWidth()
                .onPlaced { summaryTop = it.positionInParent().y.roundToInt().coerceAtLeast(0) }
                .padding(top = 8.dp)
                .then(toggle)
        ) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "简介",
                    Modifier.weight(1f).semantics { heading() },
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (collapsible) {
                    Text(action, color = colors.primary, fontSize = 13.sp)
                    ReaderIcon(
                        if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more,
                        null,
                        Modifier.size(17.dp),
                        tint = colors.primary,
                    )
                }
            }
            SummaryParagraph(
                summary,
                expanded,
                Modifier.fillMaxWidth().padding(bottom = 9.dp),
            ) {
                collapsible = it
            }
        }
    }
}

@Composable
private fun Related(book: Book, list: LazyListState) {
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
        items(related.items) { other ->
            BookRow(other, play = { r.play(other) })
        }
        item { related.Tail("暂无相关作品") }
    }
}
