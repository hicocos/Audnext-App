@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.audnext.reader.R
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import kotlinx.coroutines.*

internal data class ListChoice(val book: Book, val tracks: List<Track> = emptyList()) {
    val keys =
        if (tracks.isEmpty()) listOf(book.itemId) else tracks.map { "${book.itemId}/${it.trackId}" }
}

/**
 * A picker belongs to a single collection screen. Books and the query survive rotation; no
 * oversized lists of titles or IDs are saved in the activity's instance-state bundle.
 */
internal class ListPicker : ViewModel() {
    var base by mutableStateOf<BookList?>(null)
    var query by mutableStateOf("")
    var page by mutableIntStateOf(0)
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    val selected = mutableStateListOf<ListChoice>()
    val choices by derivedStateOf { selected.associateBy { it.book.itemId } }
    val count by derivedStateOf { selected.sumOf { it.keys.size } }

    fun start(value: BookList) {
        selected.clear()
        base = value
        page = 0
        query = ""
        error = null
    }

    fun close() {
        if (busy) return
        base = null
        selected.clear()
        error = null
    }

    fun choose(book: Book, tracks: List<Track>) {
        if (busy) return
        val row = ListChoice(book, tracks)
        val index = selected.indexOfFirst { it.book.itemId == book.itemId }
        if (index < 0) selected.add(row) else selected[index] = row
    }

    fun append(r: Reader) {
        val source = base ?: return
        if (busy || selected.isEmpty()) return
        busy = true
        error = null
        val wanted = selected.flatMap { it.keys }
        viewModelScope.launch {
            val result = attempt { r.appendToList(source, wanted) }
            busy = false
            result
                .onSuccess { count ->
                    close()
                    r.notice(
                        if (count == 0) "所选内容已在${source.label}中" else "已向${source.label}添加 $count 项"
                    )
                }
                .onFailure {
                    error =
                        if (it is ApiFailure && it.status == 409) "书单刚有变化，请重试。已选书籍会追加到最新书单。"
                        else it.explain()
                }
        }
    }
}

@Composable
internal fun PickListBooks(picker: ListPicker) {
    val r = reader
    val source = picker.base ?: return
    val existing = remember(source) { source.items.mapTo(mutableSetOf()) { it.currentKey } }
    var discard by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<Book?>(null) }
    var q by remember { mutableStateOf(picker.query.trim()) }
    val network by r.vm.connectivity.network.collectAsStateWithLifecycle()
    val tabs = if (r.availableInLibrary.isNotEmpty()) listOf(0, 1, 2, 3) else listOf(0, 1, 3)
    val keys = listOf("书库", "在听", "已下载", "已选")
    val library = r.prefs.libraryId
    val search = picker.query
    LaunchedEffect(search) {
        if (search.isNotBlank()) delay(250)
        q = search.trim()
    }
    fun dismiss() {
        if (picker.busy) return
        if (picker.selected.isNotEmpty()) discard = true else picker.close()
    }
    val page = picker.page.takeIf { it in tabs } ?: 0
    val fromApi = page == 0
    val data =
        if (fromApi) {
            pages(
                "choose-for-list",
                source.collectionId,
                q,
                library,
                refresh = network,
                identity = Book::itemId,
            ) { cursor ->
                check(network != null) { "请联网后添加站点书籍" }
                r.api.books(
                    library,
                    q.ifBlank { null },
                    sort = if (q.isEmpty()) "title" else "relevance",
                    availability = "available",
                    audio = true,
                    cursor = cursor,
                )
            }
        } else null
    val titles =
        when {
            data != null -> data.items
            page == 3 -> picker.selected.map { it.book }
            page == 1 -> r.resumeCandidates
            else -> remember(r.availableInLibrary) { r.availableInLibrary.map { it.book() } }
        }
    val filtered =
        remember(titles, q, fromApi, page) {
            if (fromApi || q.isEmpty() || page == 3) titles
            else
                titles.filter { book ->
                    listOf(book.title, book.authorLine, book.narratorLine).any {
                        it.contains(q, true)
                    }
                }
        }
    val available = filtered.filterNot { it.itemId in existing || it.itemId in picker.choices }
    val listState = key(page, q) { rememberLazyListState() }
    picking?.let { book ->
        val keys =
            existing
                .asSequence()
                .filter { it.startsWith("${book.itemId}/") }
                .map { it.substringAfter('/') }
                .toSet()
        EpisodePicker(
            book,
            existing = keys,
            initial = picker.choices[book.itemId]?.tracks.orEmpty(),
            wholeAdded = book.itemId in existing,
            close = { picking = null },
        ) { tracks ->
            picker.choose(book, tracks)
            picking = null
        }
        return
    }
    Dialog(
        onDismissRequest = ::dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = colors.surface) {
            Box(
                Modifier.fillMaxSize().safeDrawingPadding().imePadding(),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = indent)) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Action(R.drawable.ic_close, "取消添加", enabled = !picker.busy) { dismiss() }
                        Text(
                            if (page == 3) "核对已选内容" else "选择专辑",
                            Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        if (page == 3)
                            TextButton(
                                { picker.selected.clear() },
                                enabled = picker.selected.isNotEmpty() && !picker.busy,
                            ) {
                                Text("清空选择")
                            }
                        else if (!r.site.collectionTracks)
                            TextButton(
                                { picker.selected.addAll(available.map { ListChoice(it) }) },
                                enabled = !picker.busy && available.isNotEmpty(),
                            ) {
                                Text(if (data?.cursor == null) "全选" else "选择已载入")
                            }
                    }
                    Hint("添加到「${source.label}」", maxLines = 1)
                    Spacer(Modifier.height(8.dp))
                    if (page != 3)
                        PickerSearch(picker.query, "搜索书名、作者或演播") { picker.query = it.take(120) }
                    Spacer(Modifier.height(10.dp))
                    ChipLine(
                        tabs.map { index ->
                            if (index == 3) "已选 ${picker.count}" else keys[index]
                        },
                        tabs.indexOf(page),
                    ) {
                        picker.page = tabs[it]
                    }
                    Spacer(Modifier.height(8.dp))
                    key(page, q) {
                        LazyColumn(Modifier.fillMaxWidth().weight(1f), state = listState) {
                            items(filtered, key = Book::itemId) { book ->
                                val choice = picker.choices[book.itemId]
                                val present = book.itemId in existing
                                val canPick =
                                    r.site.collectionTracks && book.card?.hasAudio != false
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable(
                                            enabled = !picker.busy && (canPick || !present),
                                            role = Role.Button,
                                            onClickLabel = if (canPick) "选择单集" else "选择专辑",
                                        ) {
                                            if (canPick) picking = book
                                            else if (choice != null) picker.selected.remove(choice)
                                            else picker.choose(book, emptyList())
                                        }
                                        .padding(vertical = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    BookArt(book, Modifier.width(53.dp))
                                    Column(
                                        Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Text(
                                            book.title,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        when {
                                            choice != null ->
                                                Hint(
                                                    episodeSelection(choice.tracks),
                                                    maxLines = 2,
                                                    color = colors.primary,
                                                )
                                            present -> Hint("已加入整本")
                                            else -> Hint(book.subtitle(), maxLines = 1)
                                        }
                                    }
                                    if (choice != null)
                                        Action(
                                            R.drawable.ic_close,
                                            "取消选择${book.title}",
                                            enabled = !picker.busy,
                                        ) {
                                            picker.selected.remove(choice)
                                        }
                                    else if (canPick)
                                        ReaderIcon(
                                            R.drawable.ic_chevron_right,
                                            "选择单集",
                                            tint = muted,
                                        )
                                }
                            }
                            if (data != null) item { data.Tail("未找到可添加的书") }
                            else if (filtered.isEmpty())
                                item {
                                    StatusPanel(if (page == 3) "还没有选择内容" else "没有可添加的书")
                                }
                        }
                    }
                    picker.error?.let { Hint(it, color = colors.error) }
                    if (picker.error == null) Hint("按专辑选择顺序和集数顺序添加。", Modifier.padding(top = 7.dp))
                    ReaderButton(
                        { picker.append(r) },
                        Modifier.fillMaxWidth().padding(vertical = 10.dp).heightIn(min = 49.dp),
                        enabled = !picker.busy && picker.selected.isNotEmpty(),
                    ) {
                        Text(if (picker.busy) "正在添加" else "添加 ${picker.count} 项")
                    }
                }
            }
        }
    }
    if (discard)
        Confirm("放弃已选内容", "这次选中的 ${picker.count} 项还没有添加。", "放弃", { discard = false }) {
            picker.close()
        }
}
