@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.R
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import com.audnext.reader.playback.PlayState
import com.audnext.reader.sync.BookmarkStore.Choice
import kotlinx.coroutines.*

internal data class ChapterPosition(val ms: Long, val playing: Boolean = false)

@Composable
internal fun albumMarks(bookId: String): List<SavedMark> {
    val r = reader
    return key(r.id, bookId) {
        remember(r, bookId) { r.vm.dao.marks(r.id, bookId) }
            .collectAsStateWithLifecycle(emptyList())
            .value
    }
}

// A saved position can locate a chapter. Only the matching live player can mark it playing.
internal fun Book.chapterPosition(
    owner: String,
    state: PlayState,
    resume: Position? = null,
): ChapterPosition? {
    val version = timeline?.mediaVersionId ?: mediaVersionId ?: return null
    if (
        state.owner == owner &&
            state.book?.itemId == itemId &&
            state.timeline?.mediaVersionId == version &&
            state.openingId == null
    ) {
        return ChapterPosition(
            state.positionMs,
            state.playing && !state.finished && state.error == null && state.preparing == null,
        )
    }
    return resume?.takeIf { it.mediaVersionId == version }?.let { ChapterPosition(it.bookMs) }
}

@Composable
internal fun ChapterDirectory(
    book: Book,
    position: ChapterPosition?,
    inPlayer: Boolean,
    list: LazyListState = rememberLazyListState(),
    saved: List<SavedMark> = albumMarks(book.itemId),
    actionsEnabled: Boolean = true,
    revealDirectory: suspend () -> Unit = {},
) {
    val r = reader
    val layout = book.timeline
    val current = position?.let { layout?.chapterIndex(it.ms) } ?: -1
    val scope = rememberCoroutineScope()
    var query by rememberSaveable(book.itemId) { mutableStateOf("") }
    var reverse by rememberSaveable(book.itemId) { mutableStateOf(false) }
    var grouping by remember { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var onlyMarked by rememberSaveable(book.itemId) { mutableStateOf(false) }
    val markers =
        remember(layout, saved) {
            if (layout == null) emptyMap()
            else
                saved
                    .asSequence()
                    .filter {
                        it.note != null && it.position().mediaVersionId == layout.mediaVersionId
                    }
                    .groupBy { layout.chapterIndex(it.bookMs) }
                    .filterKeys { it >= 0 }
        }
    val marked = onlyMarked && markers.isNotEmpty()
    val words = remember(query) { query.trim() }
    var options by remember(layout, actionsEnabled) { mutableStateOf<Chapter?>(null) }
    val indices =
        remember(layout, words, reverse, markers, marked) {
            val selected =
                layout
                    ?.sections
                    ?.indices
                    ?.filter { i ->
                        (!marked || i in markers) &&
                            (words.isBlank() ||
                                layout.sections[i].title.contains(words, true) ||
                                (i + 1).toString().contains(words) ||
                                markers[i]?.any { it.note?.contains(words, true) == true } == true)
                    }
                    .orEmpty()
            if (reverse) selected.asReversed() else selected
        }
    val offset = if (inPlayer) 0 else 1
    var toolbarHeight by remember { mutableIntStateOf(0) }
    fun locate(index: Int) {
        scope.launch {
            query = ""
            searching = false
            onlyMarked = false
            withFrameNanos {}
            val count = layout?.sections?.size ?: return@launch
            val row = if (reverse) count - index - 1 else index
            revealDirectory()
            list.scrollToItem(offset + row.coerceAtLeast(0), if (inPlayer) 0 else -toolbarHeight)
        }
    }
    var lastSearch by rememberSaveable(book.itemId) { mutableStateOf(words) }
    var lastFilter by rememberSaveable(book.itemId) { mutableStateOf(onlyMarked) }
    LaunchedEffect(words, onlyMarked) {
        if (words != lastSearch || onlyMarked != lastFilter) {
            lastSearch = words
            lastFilter = onlyMarked
            if (words.isNotEmpty() || onlyMarked) {
                revealDirectory()
                list.scrollToItem(0)
            }
        }
    }
    LaunchedEffect(inPlayer, book.itemId) {
        if (inPlayer && current >= 0 && query.isEmpty() && !marked) {
            val line = if (reverse) indices.size - current - 1 else current
            list.scrollToItem((line - 1).coerceAtLeast(0))
        }
    }
    val toolbar: @Composable () -> Unit = {
        val material =
            if (glass.enabled) Modifier.liquid(GlassKind.Field, 24.dp)
            else Modifier.clip(RoundedCornerShape(24.dp)).background(colors.surfaceContainer)
        Column(
            Modifier.fillMaxWidth()
                .onSizeChanged { toolbarHeight = it.height }
                .panelHeight()
                .then(material)
                .padding(horizontal = 7.dp, vertical = 2.dp)
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val compact =
                    maxWidth < 322.dp ||
                        LocalDensity.current.fontScale > 1.15f ||
                        markers.isNotEmpty()
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${indices.size} 章",
                        Modifier.weight(1f).padding(start = 9.dp),
                        color = colors.onSurface,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    if (markers.isNotEmpty()) {
                        Action(
                            if (marked) R.drawable.ic_bookmark_filled else R.drawable.ic_bookmark,
                            if (marked) "显示全部章节" else "仅看有书签的章节",
                            if (marked) colors.primary else muted,
                        ) {
                            onlyMarked = !marked
                        }
                    }
                    Action(
                        if (searching) R.drawable.ic_close else R.drawable.ic_search,
                        if (searching) "退出章节搜索" else "搜索章节",
                        if (searching) colors.primary else muted,
                    ) {
                        searching = !searching
                        if (!searching) query = ""
                    }
                    Action(
                        if (!reverse) R.drawable.ic_south else R.drawable.ic_north,
                        if (reverse) "改为正序" else "改为倒序",
                        if (reverse) colors.primary else muted,
                    ) {
                        reverse = !reverse
                    }
                    if ((layout?.sections?.size ?: 0) > 40)
                        Action(R.drawable.ic_grid_view, "选择目录分组", muted) { grouping = true }
                    if (compact)
                        Action(R.drawable.ic_my_location, "定位当前章", colors.primary, current >= 0) {
                            locate(current)
                        }
                    else
                        TextButton(
                            { locate(current) },
                            enabled = current >= 0,
                            contentPadding = PaddingValues(horizontal = 5.dp),
                        ) {
                            ReaderIcon(R.drawable.ic_my_location, null, Modifier.size(17.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("定位", maxLines = 1)
                        }
                }
            }
            if (searching) {
                SearchBox(query, if (markers.isEmpty()) "章节标题或序号" else "章名、序号或笔记") {
                    query = it.take(120)
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }
    Column {
        if (inPlayer) toolbar()
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxWidth().readingEdges(list, pinned = !inPlayer),
            contentPadding =
                if (inPlayer) PaddingValues(bottom = 18.dp)
                else PaddingValues(start = indent, end = indent, bottom = 28.dp),
        ) {
            if (!inPlayer) stickyHeader(key = "chapter-tools") { toolbar() }
            if (layout == null || indices.isEmpty())
                item {
                    StatusPanel(if (query.isBlank()) "当前没有可用章节" else "没有找到匹配的章节")
                }
            if (layout != null)
                items(indices, key = { "chapter-$it" }) { index ->
                    val chapter = layout.sections[index]
                    val selected = current == index && position?.playing == true
                    val tint = if (selected) colors.primary else colors.onSurface
                    Row(
                        Modifier.fillMaxWidth()
                            .combinedClickable(
                                enabled = actionsEnabled,
                                onLongClickLabel = "章节操作",
                                onLongClick = { options = chapter },
                                onClick = {
                                    if (inPlayer) {
                                        r.controls.open(book, chapter.startMs, version = layout.mediaVersionId, chapter = true)
                                        r.sheet = null
                                    } else
                                        r.play(
                                            book,
                                            chapter.startMs,
                                            version = layout.mediaVersionId,
                                            chapter = true,
                                        )
                                },
                            )
                            .heightIn(min = 56.dp)
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (selected) {
                            ReaderIcon(
                                R.drawable.ic_graphic_eq,
                                "正在播放",
                                Modifier.width(36.dp),
                                tint,
                            )
                        } else {
                            Hint("${index + 1}", Modifier.widthIn(min = 36.dp), maxLines = 1)
                        }
                        Text(
                            chapter.title.ifBlank { "第 ${index + 1} 章" },
                            Modifier.weight(1f).padding(horizontal = 5.dp),
                            color = tint,
                            fontSize = 15.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        )
                        if (index in markers)
                            ReaderIcon(
                                R.drawable.ic_bookmark_filled,
                                "有 ${markers[index]?.size} 枚书签",
                                Modifier.padding(end = 6.dp).size(16.dp),
                                tint = colors.primary,
                            )
                        Hint(
                            clock(chapter.endMs - chapter.startMs),
                            color = if (selected) tint else muted,
                        )
                    }
                    if (current == index && position != null && position.ms > chapter.startMs) {
                        ProgressLine(
                            position.ms - chapter.startMs,
                            chapter.endMs - chapter.startMs,
                            Modifier.height(2.dp),
                        )
                    } else HorizontalDivider(thickness = .5.dp, color = colors.outlineVariant)
                }
        }
    }
    options?.let { chapter ->
        AlertDialog(
            onDismissRequest = { options = null },
            title = { Text(chapter.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Hint("${clock(chapter.startMs)} – ${clock(chapter.endMs)}")
                    RowItem(R.drawable.ic_bookmark_add, "在章首加书签") {
                        options = null
                        r.addMark(book, chapter.startMs)
                    }
                    RowItem(R.drawable.ic_edit_note, "写本章笔记") {
                        options = null
                        r.vm.noteDraft = NoteDraft(r.id, book, chapter.startMs)
                    }
                    if (inPlayer && chapter.endMs - chapter.startMs >= 2_000L) {
                        RowItem(R.drawable.ic_repeat, "循环本章", "将从章首开始，取消按章节定时") {
                            options = null
                            r.sheet = null
                            r.controls.loop(book.itemId, chapter.startMs, chapter.endMs, 0)
                        }
                    }
                    val index = layout?.chapterIndex(chapter.startMs)
                    val points = markers[index].orEmpty()
                    if (points.isNotEmpty()) {
                        Section("本章书签")
                        points.forEach { mark ->
                            RowItem(
                                R.drawable.ic_play_arrow,
                                mark.note.orEmpty(),
                                clock(mark.bookMs),
                            ) {
                                options = null
                                if (inPlayer) {
                                    r.controls.seek(mark.bookMs)
                                    r.sheet = null
                                } else
                                    r.play(
                                        book,
                                        mark.bookMs,
                                        version = mark.position().mediaVersionId,
                                    )
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton({ options = null }) { Text("关闭") } },
        )
    }
    if (grouping && layout != null) {
        var number by remember { mutableStateOf("") }
        val index = number.toIntOrNull()?.takeIf { it in 1..layout.sections.size }
        AlertDialog(
            onDismissRequest = { grouping = false },
            title = { Text("跳到章节") },
            text = {
                val size = layout.sections.size
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    item {
                        OutlinedTextField(
                            number,
                            { number = it.filter(Char::isDigit).take(8) },
                            Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("输入章号，1–$size") },
                            isError = number.isNotEmpty() && index == null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        )
                    }
                    items((size + 39) / 40) { i ->
                        val end = minOf(i * 40 + 40, size)
                        RowItem(R.drawable.ic_format_list_numbered, "第 ${i * 40 + 1} 至 $end 章") {
                            grouping = false
                            locate(if (reverse) end - 1 else i * 40)
                        }
                    }
                }
            },
            dismissButton = { TextButton({ grouping = false }) { Text("取消") } },
            confirmButton = {
                TextButton(
                    {
                        index?.let {
                            grouping = false
                            locate(it - 1)
                        }
                    },
                    enabled = index != null,
                ) {
                    Text("定位")
                }
            },
        )
    }
}

@Composable
fun Marks(
    book: Book,
    position: Long,
    inPlayer: Boolean,
    list: LazyListState = rememberLazyListState(),
    local: List<SavedMark> = albumMarks(book.itemId),
) {
    val r = reader
    val store = r.vm.bookmarks
    val network by r.connection.network.collectAsStateWithLifecycle()
    val status =
        fetch(book.itemId, refresh = network) {
            if (network != null) store.refresh(r.connection, book)
        }
    var edit by remember { mutableStateOf<SavedMark?>(null) }
    var remove by remember { mutableStateOf<SavedMark?>(null) }
    val layout = book.timeline
    val tools: @Composable () -> Unit = {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            ReaderButton(
                { r.addMark(book, position) },
                Modifier.weight(1f),
                enabled = layout != null,
                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 12.dp),
            ) {
                ReaderIcon(R.drawable.ic_bookmark_add, null, Modifier.size(18.dp))
                Text(" 加书签 · ${clock(position)}", maxLines = 1)
            }
            FilledTonalButton(
                { r.vm.noteDraft = NoteDraft(r.id, book, position) },
                enabled = layout != null,
                contentPadding = PaddingValues(horizontal = 15.dp, vertical = 12.dp),
            ) {
                ReaderIcon(R.drawable.ic_edit_note, null, Modifier.size(20.dp))
                Text(" 写笔记")
            }
        }
    }
    Column {
        if (inPlayer) tools()
        LazyColumn(
            Modifier.fillMaxWidth().readingEdges(list),
            state = list,
            contentPadding =
                if (inPlayer) PaddingValues(bottom = 16.dp)
                else PaddingValues(start = indent, end = indent, bottom = 28.dp),
        ) {
            if (!inPlayer) item { tools() }
            if ((network == null || status.error != null))
                item {
                    Hint("正在显示本机书签。重新连接后会自动补传。", Modifier.padding(vertical = 10.dp))
                }
            items(local.filter { it.note != null || it.error != null }, key = { it.id }) { mark ->
                val same = layout?.mediaVersionId == mark.position().mediaVersionId
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(
                        Modifier.weight(1f)
                            .clickable(enabled = same && mark.note != null) {
                                if (inPlayer) {
                                    r.controls.seek(mark.bookMs)
                                    r.sheet = null
                                } else
                                    r.play(
                                        book,
                                        mark.bookMs,
                                        version = mark.position().mediaVersionId,
                                    )
                            }
                            .padding(vertical = 14.dp)
                    ) {
                        Text(mark.note ?: "待确认删除", fontWeight = FontWeight.Medium, fontSize = 15.sp)
                        Hint(
                            clock(mark.bookMs) +
                                when {
                                    !same -> " · 来自旧版本，无法跳转"
                                    mark.error != null -> " · 需要确认"
                                    mark.dirty() -> " · 待同步"
                                    else -> ""
                                }
                        )
                    }
                    if (mark.note != null) {
                        Action(R.drawable.ic_edit, "编辑书签", muted) { edit = mark }
                        Action(R.drawable.ic_delete, "删除书签", muted) { remove = mark }
                    }
                }
                if (mark.error != null) ResolveMark(mark)
                HorizontalDivider(color = colors.outlineVariant)
            }
            if (local.none { it.note != null || it.error != null })
                item {
                    if (status.busy) Pending() else StatusPanel("还没有书签", "听到想留下的段落，在播放器中添加书签。")
                }
        }
    }
    edit?.let { mark ->
        ListeningNote(
            book.title,
            mark.chapterTitle,
            mark.bookMs,
            mark.note.orEmpty(),
            close = { edit = null },
        ) { text ->
            store.change(mark, text)
            r.vm.sync.sendSoon(r.connection)
        }
    }
    remove?.let { mark ->
        Confirm("删除书签", mark.note.orEmpty(), "删除", { remove = null }) {
            r.vm.launch("书签已删除") {
                store.change(mark, null)
                r.vm.sync.sendSoon(r.connection)
            }
        }
    }
}

@Composable
internal fun ResolveMark(mark: SavedMark) {
    val r = reader
    var open by remember(mark) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    TextButton({ open = true }) { Text("对照并处理") }
    if (!open) return
    val remote = fetch(mark) { r.vm.bookmarks.compare(r.connection, mark) }
    val comparison = remote.value
    var choice by remember(mark, comparison) { mutableStateOf<Choice?>(null) }
    AlertDialog(
        onDismissRequest = { if (!saving) open = false },
        title = { Text("书签差异") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                remote.Content { result ->
                    val other = result.remote
                    Text("本机 · ${clock(mark.bookMs)}", fontWeight = FontWeight.SemiBold)
                    Hint(mark.note ?: "已删除", Modifier.padding(vertical = 8.dp))
                    HorizontalDivider(Modifier.padding(bottom = 10.dp))
                    Text(
                        other?.let { "服务器 · ${clock(it.position.bookMs)}" } ?: "服务器",
                        fontWeight = FontWeight.SemiBold,
                    )
                    Hint(other?.note ?: "没有这条书签", Modifier.padding(vertical = 8.dp))
                    val choices =
                        listOfNotNull(
                            Choice.LOCAL to if (mark.note == null) "确认删除此书签" else "保留本机修改",
                            Choice.SERVER to if (other == null) "放弃本机修改" else "采用服务器记录",
                            if (mark.note != null && other != null && mark.note != other.note)
                                Choice.BOTH to "两份都保留"
                            else null,
                        )
                    for ((key, label) in choices) {
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = !saving) { choice = key },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                choice == key,
                                onClick = null,
                                enabled = !saving,
                                modifier = Modifier.padding(12.dp),
                            )
                            Text(label)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                {
                    val use = choice ?: return@TextButton
                    val seen = comparison ?: return@TextButton
                    saving = true
                    scope.launch {
                        attempt {
                            r.vm.bookmarks.resolve(r.connection, mark, seen, use)
                            r.vm.sync.sendSoon(r.connection)
                        }
                            .onSuccess {
                                open = false
                                r.notice("已处理书签差异")
                            }
                            .onFailure {
                                r.notice(it.explain())
                                choice = null
                                remote.reload()
                            }
                        saving = false
                    }
                },
                enabled = choice != null && !saving && !remote.busy && remote.error == null,
            ) {
                Text(if (saving) "正在保存…" else "确认选择")
            }
        },
        dismissButton = { TextButton({ open = false }, enabled = !saving) { Text("取消") } },
    )
}
