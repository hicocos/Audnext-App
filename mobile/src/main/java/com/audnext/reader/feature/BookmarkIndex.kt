@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import kotlinx.coroutines.*

private data class MarkedBook(val id: String, val title: String, val count: Int)

@Composable
internal fun BookmarkIndex() {
    val r = reader
    val dao = r.vm.history
    val marks by remember(r) { dao.allMarks(r.id) }.collectAsStateWithLifecycle(emptyList())
    val titles by remember(r) { dao.markedTitles(r.id) }.collectAsStateWithLifecycle(emptyList())
    val names =
        remember(titles, r.downloads) {
            (r.downloads.map { it.book() } + titles.map { it.book() }).associateBy { it.itemId }
        }
    var q by rememberSaveable { mutableStateOf("") }
    var changing by remember { mutableStateOf<SavedMark?>(null) }
    var deleting by remember { mutableStateOf<SavedMark?>(null) }
    var byBook by rememberSaveable { mutableStateOf(false) }
    var single by rememberSaveable { mutableStateOf<String?>(null) }
    var awaiting by rememberSaveable { mutableStateOf(false) }
    var choose by remember { mutableStateOf(false) }
    val groups =
        remember(marks, names) {
            marks
                .groupBy { it.bookId }
                .map { (id, items) ->
                    MarkedBook(
                        id,
                        names[id]?.title ?: items.firstNotNullOfOrNull { it.bookTitle } ?: "未命名书籍",
                        items.size,
                    )
                }
                .sortedWith { a, b -> AudioFileOrder.compare(a.title, b.title) }
        }
    val chosen = groups.firstOrNull { it.id == single }
    val word = q.trim()
    val results =
        remember(word, byBook, single, awaiting) { mutableStateOf<List<SavedMark>?>(null) }
    LaunchedEffect(results, marks, names) {
        val focus = single
        val pending = awaiting
        val sorted = byBook
        if (word.isNotEmpty() && marks.size > 500) delay(130)
        results.value =
            withContext(Dispatchers.Default) {
                val matches = marks.filter { mark ->
                    (focus == null || mark.bookId == focus) &&
                        (!pending || mark.dirty()) &&
                        (word.isEmpty() ||
                            mark.note?.contains(word, true) == true ||
                            (names[mark.bookId]?.title ?: mark.bookTitle)?.contains(word, true) ==
                                true ||
                            mark.chapterTitle?.contains(word, true) == true)
                }
                if (sorted)
                    matches.sortedWith(
                        compareBy(
                            { names[it.bookId]?.title ?: it.bookTitle.orEmpty() },
                            { it.bookId },
                            { it.bookMs },
                        )
                    )
                else matches
            }
    }
    val filtered = results.value.orEmpty()
    val scoped = single != null || awaiting
    fun reset() {
        single = null
        awaiting = false
        q = ""
    }
    if (choose) {
        Sheet("筛选书签", { choose = false }) {
            SwitchRow("只看待处理", awaiting, "包含待同步和需要确认的书签") { awaiting = it }
            RowItem(
                if (single == null) Icons.Rounded.CheckCircle
                else Icons.Outlined.RadioButtonUnchecked,
                "全部书籍",
                value = "${marks.size} 条",
            ) {
                single = null
                choose = false
            }
            val current = r.currentTitleId
            LazyColumn {
                items(groups.sortedByDescending { it.id == current }, key = { it.id }) { group ->
                    RowItem(
                        if (single == group.id) Icons.Rounded.CheckCircle
                        else Icons.Outlined.RadioButtonUnchecked,
                        group.title,
                        if (group.id == current) "当前播放器中的书" else null,
                        value = "${group.count} 条",
                    ) {
                        single = group.id
                        choose = false
                    }
                }
            }
        }
    }
    Column {
        Header("书签汇总") {
            Action(
                if (byBook) Icons.Outlined.Schedule else Icons.AutoMirrored.Outlined.LibraryBooks,
                if (byBook) "按最近修改排序" else "按书籍和时间排序",
            ) {
                byBook = !byBook
            }
            ExportNotesButton(filtered, names)
        }
        Column(Modifier.padding(horizontal = indent)) {
            SearchBox(q, "搜索书名、章节或备注") { q = it.take(120) }
            Hint("打开书籍可同步书签。", Modifier.padding(top = 10.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    { choose = true },
                    Modifier.weight(1f, fill = false),
                    enabled = marks.isNotEmpty() || scoped,
                    contentPadding = PaddingValues(horizontal = 4.dp),
                ) {
                    Icon(Icons.Outlined.FilterList, null, Modifier.size(19.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        chosen?.title ?: if (single != null) "已选书籍" else "全部书籍",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(Icons.Outlined.ExpandMore, null, Modifier.size(18.dp))
                }
                if (awaiting) Hint("待处理", color = colors.tertiary)
                if (scoped)
                    Action(Icons.Outlined.Close, "清除筛选") {
                        single = null
                        awaiting = false
                    }
                Spacer(Modifier.width(3.dp))
                if (results.value != null)
                    Hint("${filtered.size} 条", Modifier.padding(start = 8.dp))
            }
        }
        if (results.value == null) return@Column
        LazyColumn(
            contentPadding =
                PaddingValues(start = indent, end = indent, top = 7.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            if (filtered.isNotEmpty())
                item {
                    Hint(if (byBook) "按书籍和位置" else "最近修改在前")
                }
            if (filtered.isEmpty())
                item {
                    if (q.isBlank() && !scoped)
                        StatusPanel("还没有书签", "在播放器里点书签，记下想重听的位置。", Icons.Outlined.BookmarkBorder)
                    else StatusPanel("没有匹配的书签", action = "清除筛选和关键词", onClick = ::reset)
                }
            items(filtered, key = { it.bookId + "/" + it.id }) { mark ->
                val book = names[mark.bookId] ?: mark.bookTitle?.let { Book(mark.bookId, it) }
                Paper {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).clickable {
                            r.book(mark.bookId)
                        },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(11.dp),
                    ) {
                        if (book != null) BookArt(book, Modifier.size(46.dp))
                        else Icon(Icons.Outlined.AutoStories, null, tint = colors.primary)
                        Column(Modifier.weight(1f)) {
                            Text(
                                book?.title ?: "打开书籍",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Hint(
                                day(mark.updatedAt) +
                                    when {
                                        mark.error != null -> "  ·  需要确认"
                                        mark.dirty() -> "  ·  待同步"
                                        else -> ""
                                    }
                            )
                        }
                        Icon(Icons.Outlined.ChevronRight, null, tint = muted)
                    }
                    if (
                        !mark.chapterTitle.isNullOrBlank() &&
                            mark.chapterTitle != book?.title &&
                            !mark.note.orEmpty().startsWith(mark.chapterTitle)
                    )
                        Hint(
                            mark.chapterTitle,
                            Modifier.padding(top = 10.dp),
                            color = colors.primary,
                        )
                    var expanded by rememberSaveable(mark.id) { mutableStateOf(false) }
                    var overflow by remember(mark.note) { mutableStateOf(false) }
                    Text(
                        emphasizeMatch(mark.note.orEmpty(), word),
                        Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        maxLines = if (expanded) Int.MAX_VALUE else 6,
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = {
                            if (!expanded && overflow != it.hasVisualOverflow)
                                overflow = it.hasVisualOverflow
                        },
                    )
                    if (overflow || expanded)
                        TextButton({ expanded = !expanded }) {
                            Text(if (expanded) "收起" else "展开全文")
                        }
                    if (mark.error != null) ResolveMark(mark)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalButton({
                            r.play(
                                mark.bookId,
                                mark.bookMs,
                                version = mark.position().mediaVersionId,
                            )
                        }) {
                            Icon(Icons.Rounded.PlayArrow, null, Modifier.size(19.dp))
                            Text("从 ${clock(mark.bookMs)} 听")
                        }
                        Spacer(Modifier.weight(1f))
                        Action(Icons.Outlined.Edit, "编辑书签") { changing = mark }
                        Action(Icons.Outlined.DeleteOutline, "删除书签", muted) { deleting = mark }
                    }
                }
            }
        }
    }
    deleting?.let { mark ->
        Confirm("删除书签", mark.note.orEmpty().take(160), "删除", { deleting = null }) {
            r.vm.launch("书签已删除") {
                r.vm.bookmarks.change(mark, null)
                r.vm.sync.sendSoon(r.connection)
            }
        }
    }
    changing?.let { mark ->
        ListeningNote(
            names[mark.bookId]?.title ?: mark.bookTitle ?: "书签",
            mark.chapterTitle,
            mark.bookMs,
            mark.note.orEmpty(),
            close = { changing = null },
        ) { note ->
            r.vm.bookmarks.change(mark, note)
            r.vm.sync.sendSoon(r.connection)
        }
    }
}
