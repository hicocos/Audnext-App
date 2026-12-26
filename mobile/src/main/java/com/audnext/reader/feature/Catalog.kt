@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.audnext.reader.R
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import kotlinx.coroutines.*

@Composable
fun SearchBox(
    text: String,
    label: String,
    request: FocusRequester? = null,
    onFocus: (Boolean) -> Unit = {},
    submit: () -> Unit = {},
    change: (String) -> Unit,
) {
    val focus = LocalFocusManager.current
    Row(
        Modifier.fillMaxWidth()
            .then(
                if (glass.enabled) Modifier.liquid(GlassKind.Field)
                else Modifier.background(colors.surfaceContainer, RoundedCornerShape(32.dp))
            )
            .heightIn(min = 49.dp)
            .padding(start = 15.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ReaderIcon(R.drawable.ic_search, null, tint = muted, modifier = Modifier.size(21.dp))
        Spacer(Modifier.width(10.dp))
        BasicTextField(
            text,
            change,
            Modifier.weight(1f)
                .then(if (request != null) Modifier.focusRequester(request) else Modifier)
                .onFocusChanged { onFocus(it.hasFocus) }
                .padding(vertical = 13.dp),
            singleLine = true,
            textStyle =
                MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface, fontSize = 15.sp),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions =
                KeyboardActions(
                    onSearch = {
                        submit()
                        focus.clearFocus()
                    }
                ),
            decorationBox = { input ->
                Box {
                    if (text.isEmpty())
                        Text(
                            label,
                            fontSize = 15.sp,
                            maxLines = 1,
                            color = muted,
                            overflow = TextOverflow.Ellipsis,
                        )
                    input()
                }
            },
        )
        if (text.isNotEmpty()) Action(R.drawable.ic_close, "清空搜索词", muted) { change("") }
    }
}

internal enum class SearchScope(val label: String, val entityKind: String? = null) {
    Books("书目"),
    Authors("作者", "authors"),
    Narrators("演播者", "narrators"),
    Local("本机");

    companion object {
        private val online = entries - Local

        fun available(hasLocal: Boolean) = if (hasLocal) entries else online
    }
}

internal enum class ListeningFilter(val label: String, val query: String?) {
    All("全部", null),
    NotStarted("未开始", "not_started"),
    InProgress("在听", "in_progress"),
    Completed("已听完", "completed"),
}

internal enum class BookSort(val label: String, val query: String) {
    Relevance("相关度", "relevance"),
    Title("书名", "title"),
    Recent("最近入库", "recent");

    companion object {
        fun available(searching: Boolean, recentItemSort: Boolean) = buildList {
            if (searching) add(Relevance)
            add(Title)
            if (recentItemSort) add(Recent)
        }
    }
}

@Composable
fun FindScreen() {
    val r = reader
    val library = r.prefs.libraryId
    var query by rememberSaveable { mutableStateOf("") }
    var debounced by remember { mutableStateOf(query) }
    var selected by rememberSaveable { mutableStateOf(SearchScope.Books) }
    var progress by rememberSaveable { mutableStateOf(ListeningFilter.All) }
    var preferredSort by rememberSaveable { mutableStateOf(BookSort.Relevance) }
    val sorts = BookSort.available(debounced.isNotBlank(), r.site.recentItemSort)
    val sort = preferredSort.takeIf { it in sorts } ?: sorts.first()
    var showLibraries by remember { mutableStateOf(false) }
    var filtering by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val request = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    val history = r.prefs.searchHistory[library ?: "*"].orEmpty()
    val currentLibrary = r.libraries.find { it.libraryId == library }?.name ?: "全部书库"
    val hasLocal = r.availableInLibrary.isNotEmpty()
    val scopes = SearchScope.available(hasLocal)
    val scope = selected.takeIf { it in scopes } ?: SearchScope.Books
    LaunchedEffect(hasLocal) { if (selected !in scopes) selected = SearchScope.Books }
    val network by r.connection.network.collectAsStateWithLifecycle()
    val offline = hasLocal && (network == null || scope == SearchScope.Local)
    fun rememberSearch(q: String) {
        if (q.isNotBlank()) r.vm.launch { r.vm.settings.remember(r.id, library, q) }
    }
    LaunchedEffect(r) {
        r.vm.voice.collect { voice ->
            if (voice != null) {
                query = voice
                debounced = voice
                progress = ListeningFilter.All
                selected = SearchScope.Books
                r.vm.voice.value = null
            }
        }
    }
    LaunchedEffect(query) {
        if (query.isNotBlank()) delay(300)
        debounced = query.trim()
    }
    LaunchedEffect(r.catalogFocus) {
        if (r.catalogFocus != 0) {
            request.requestFocus()
            r.catalogFocus = 0
        }
    }
    Column(Modifier.fillMaxSize()) {
        Header("找书") {
            if (offline) TextButton({ r.go("downloads") }) { Text("下载中心") }
            else
                TextButton({ showLibraries = true }) {
                    Text(
                        currentLibrary,
                        Modifier.widthIn(max = 148.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    ReaderIcon(R.drawable.ic_expand_more, null, Modifier.size(18.dp))
                }
        }
        Column(Modifier.padding(horizontal = indent)) {
            SearchBox(
                query,
                when {
                    offline -> "搜索已下载的书名、作者或演播者"
                    scope == SearchScope.Books -> "搜索书名、作者或演播者"
                    else -> "搜索${scope.label}"
                },
                request,
                { focused = it },
                { rememberSearch(query) },
            ) {
                query = it.take(120)
            }
            if (focused && query.isBlank() && history.isNotEmpty()) {
                Section("最近搜索", "清空") {
                    r.vm.launch { r.vm.settings.remember(r.id, library, null) }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(history) { word ->
                        Chip(word, false) {
                            query = word
                            rememberSearch(word)
                            focus.clearFocus()
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            if (network == null)
                Hint(if (hasLocal) "网络已断开，正在搜索本机下载" else "网络已断开", color = colors.primary)
            else ChipLine(scopes.map { it.label }, scopes.indexOf(scope)) { selected = scopes[it] }
            Spacer(Modifier.height(3.dp))
        }
        val q = debounced.ifBlank { null }
        if (offline) {
            DownloadedResults(q) { rememberSearch(debounced) }
        } else if (scope.entityKind == null) {
            val entries =
                pages(
                    "books",
                    library,
                    q,
                    progress,
                    sort,
                    refresh = if (progress.query != null) r.listeningSignal else r.foregroundGeneration,
                    identity = Book::itemId,
                ) { cursor ->
                    r.api.books(
                        library,
                        q,
                        sort = sort.query,
                        listening = progress.query,
                        cursor = cursor,
                    )
                }
            Row(
                Modifier.fillMaxWidth().padding(start = 8.dp, end = 5.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton({ filtering = true }, Modifier.weight(1f, fill = false)) {
                    ReaderIcon(R.drawable.ic_tune, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("${progress.label} · " + if (sort == BookSort.Title) "书名排序" else sort.label)
                }
                ViewMode()
            }
            key(library, q, progress, sort) {
                if (entries.error != null && entries.items.isEmpty() && hasLocal) {
                    RowItem(R.drawable.ic_offline_pin, "在本机下载中查找", entries.error) {
                        selected = SearchScope.Local
                    }
                }
                BookResults(entries, onChoose = { rememberSearch(debounced) })
            }
        } else {
            val type = scope.entityKind
            val people =
                pages("people", type, library, q, identity = EntityRow::entityId) { cursor ->
                    r.api.entities(type, q, library, cursor)
                }
            key(type, library, q) {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = indent, vertical = 8.dp),
                ) {
                    items(people.items, key = { it.entityId }) { entity ->
                        EntityLine(type, entity) { rememberSearch(debounced) }
                    }
                    item { people.Tail("没有找到${scope.label}") }
                }
            }
        }
    }
    if (showLibraries) LibraryPicker { showLibraries = false }
    if (filtering)
        Sheet("筛选与排序", { filtering = false }) {
            var draftProgress by remember { mutableStateOf(progress) }
            var draftSort by remember { mutableStateOf(preferredSort) }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Section("收听进度")
                ChipLine(ListeningFilter.entries.map { it.label }, draftProgress.ordinal) {
                    draftProgress = ListeningFilter.entries[it]
                }
                if (sorts.size > 1) {
                    Section("排序方式")
                    ChipLine(sorts.map { it.label }, sorts.indexOf(draftSort).coerceAtLeast(0)) {
                        draftSort = sorts[it]
                    }
                }
            }
            ReaderButton({
                progress = draftProgress
                preferredSort = draftSort
                filtering = false
            }, Modifier.padding(top = 14.dp).fillMaxWidth()) {
                Text("查看结果")
            }
        }
}

@Composable
private fun DownloadedResults(query: String?, chosen: () -> Unit) {
    val r = reader
    val ready = r.availableInLibrary
    val matches =
        pages("downloaded", r.prefs.libraryId, query, refresh = ready, identity = Book::itemId) {
            withContext(Dispatchers.Default) {
                val words = query.orEmpty().split(Regex("\\s+")).filter { it.isNotBlank() }
                val titles =
                    ready
                        .asSequence()
                        .filter { it.valid() }
                        .map { it.book() }
                        .filter { book ->
                            if (words.isEmpty()) return@filter true
                            val fields =
                                listOf(book.title, book.authorLine, book.narratorLine) +
                                    book.series.map { it.name }
                            words.all { word ->
                                fields.any { field -> field.contains(word, ignoreCase = true) }
                            }
                        }
                        .toList()
                Page(titles)
            }
        }
    Row(
        Modifier.fillMaxWidth().padding(start = indent, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Hint("本机可听 · ${matches.items.size} 本", Modifier.weight(1f))
        ViewMode()
    }
    key(query) {
        BookResults(
            matches,
            onChoose = chosen,
            empty = if (ready.isEmpty()) "还没有可离线收听的书" else "本机没有匹配的书目",
            localOnly = true,
        )
    }
}

@Composable
internal fun LibraryChoice(label: String, selected: Boolean, select: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = select).padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), color = if (selected) colors.primary else colors.onSurface)
        if (selected) ReaderIcon(R.drawable.ic_check, "已选择", tint = colors.primary)
    }
}

@Composable
internal fun ViewMode() {
    val r = reader
    val list = r.prefs.listView
    Action(
        if (list) R.drawable.ic_grid_view else R.drawable.ic_view_list,
        if (list) "切换为网格" else "切换为列表",
        muted,
    ) {
        r.preferences { it.copy(listView = !list) }
    }
}

@Composable
fun BookResults(
    results: Pager<Book>,
    onChoose: () -> Unit = {},
    empty: String = "没有找到符合条件的书",
    localOnly: Boolean = false,
) {
    val r = reader
    val list = r.prefs.listView
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = indent)) {
        val minColumns =
            if (
                maxWidth < 300.dp &&
                    androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.17f
            )
                2
            else 3
        val columns = if (list) 1 else (maxWidth / 109.dp).toInt().coerceIn(minColumns, 6)
        PullToRefreshBox(
            isRefreshing = results.refreshing && results.items.isNotEmpty(),
            onRefresh = results::refresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                state = sectionGrid("shelf"),
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(if (list) 2.dp else 18.dp),
                contentPadding = PaddingValues(top = 5.dp, bottom = 28.dp + LocalDockInset.current),
            ) {
                items(results.items.size, key = { results.items[it].itemId }) { index ->
                    val book = results.items[index]
                    val sub = book.card?.seriesVolume?.let { "第 $it 卷" }
                    if (list)
                        BookRow(
                            book,
                            play =
                                if (!book.canListen) null
                                else
                                    ({
                                        onChoose()
                                        r.play(book.itemId, offline = true.takeIf { localOnly })
                                    }),
                            onOpen = {
                                onChoose()
                                r.book(book.itemId)
                            },
                        )
                    else BookTile(book, Modifier.fillMaxWidth(), sub, onChoose)
                }
                item(span = { GridItemSpan(maxLineSpan) }) { results.Tail(empty) }
            }
        }
    }
}

@Composable
fun EntityBooks(kind: String, id: String, name: String) {
    val r = reader
    val library = r.prefs.libraryId
    val data =
        pages("works", library, kind, id, identity = Book::itemId) { cursor ->
            r.api.books(
                library = library,
                author = id.takeIf { kind == "authors" },
                narrator = id.takeIf { kind == "narrators" },
                series = id.takeIf { kind == "series" },
                sort = if (kind == "series") "volume" else "title",
                cursor = cursor,
            )
        }
    Column {
        Header(name) { ViewMode() }
        BookResults(data)
    }
}

@Composable
internal fun EntityLine(type: String, entity: EntityRow, onSelect: () -> Unit = {}) {
    val r = reader
    Row(
        Modifier.fillMaxWidth()
            .clip(round)
            .clickable {
                onSelect()
                r.entity(type, entity.entityId, entity.name)
            }
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(48.dp).clip(CircleShape).background(colors.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                entity.name.take(1),
                color = colors.onPrimaryContainer,
                fontWeight = FontWeight.SemiBold,
            )
            val avatar = entity.avatar
            if (avatar != null) {
                val local =
                    resourceUrl(r.connection.site, "/api/v1/discovery/avatars/${avatar.avatarId}")
                if (avatar.url == null)
                    AsyncImage(local, null, r.connection.images, Modifier.fillMaxSize())
                else if (avatar.url.startsWith("https://"))
                    AsyncImage(avatar.url, null, Modifier.fillMaxSize())
            }
        }
        Spacer(Modifier.width(14.dp))
        Text(entity.name, Modifier.weight(1f), fontWeight = FontWeight.Medium)
        Hint("${entity.itemCount} 本")
        ReaderIcon(R.drawable.ic_chevron_right, null, tint = muted)
    }
}

@Composable
internal fun LibraryPicker(close: () -> Unit) {
    val r = reader
    val library = r.prefs.libraryId

    Sheet("切换书库", { close() }) {
        LazyColumn {
            item {
                LibraryChoice("全部书库", library == null) {
                    close()
                    r.preferences { it.copy(libraryId = null) }
                }
            }
            items(r.libraries) { l ->
                LibraryChoice(l.name, library == l.libraryId) {
                    close()
                    r.preferences { it.copy(libraryId = l.libraryId) }
                }
            }
        }
    }
}
