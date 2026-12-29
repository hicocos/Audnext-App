@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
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

private const val ALL_LIBRARIES = "全部书库"

internal class LibraryScope(libraries: List<Library>, selectedId: String?) {
    val canSwitch = libraries.size > 1
    // The sole library names the current scope without changing the saved search filter.
    val name =
        if (canSwitch) libraries.find { it.libraryId == selectedId }?.name ?: ALL_LIBRARIES
        else libraries.singleOrNull()?.name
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

    // Relevance exists only for keywords. Clearing the search restores the browsing order.
    fun save(prefs: Preferences) =
        if (this == Relevance) prefs.copy(searchByRelevance = true)
        else prefs.copy(bookSort = query, searchByRelevance = false)

    companion object {
        fun selected(options: List<BookSort>, prefs: Preferences) =
            if (prefs.searchByRelevance && Relevance in options) Relevance
            else options.firstOrNull { it.query == prefs.bookSort } ?: options.first()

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
    val sorts = BookSort.available(debounced.isNotBlank(), r.site.recentItemSort)
    val sort = BookSort.selected(sorts, r.prefs)
    var filtering by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val request = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    val history = r.prefs.searchHistory[library ?: "*"].orEmpty()
    val libraryScope = r.libraryScope
    val hasLocal = r.availableInLibrary.isNotEmpty()
    val scopes = SearchScope.available(hasLocal)
    val scope = selected.takeIf { it in scopes } ?: SearchScope.Books
    LaunchedEffect(hasLocal) { if (selected !in scopes) selected = SearchScope.Books }
    val network by r.connection.network.collectAsStateWithLifecycle()
    val offline = hasLocal && (network == null || scope == SearchScope.Local)
    var showLibraries by remember(libraryScope.canSwitch, offline) { mutableStateOf(false) }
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
            else LibraryHeader(libraryScope) { showLibraries = true }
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
            CatalogTools(sorts, sort, progress) { filtering = true }
            val entries =
                catalogPages(
                    "books",
                    library,
                    q,
                    progress,
                    sort,
                    refresh =
                        if (progress.query != null) r.listeningSignal else r.foregroundGeneration,
                    identity = Book::itemId,
                ) { cursor, includeTotal ->
                    r.api.books(
                        library,
                        q,
                        sort = sort.query,
                        listening = progress.query,
                        cursor = cursor,
                        limit = CATALOG_PAGE_SIZE,
                        includeTotal = includeTotal,
                    )
                }
            if (entries.error != null && entries.items.isEmpty() && hasLocal) {
                RowItem(R.drawable.ic_offline_pin, "在本机下载中查找", entries.error) {
                    selected = SearchScope.Local
                }
            }
            key(library, q, progress, sort) {
                CatalogResults(entries, "没有找到符合条件的书") {
                    BookGrid(entries.items, onChoose = { rememberSearch(debounced) })
                }
            }
        } else {
            val type = scope.entityKind
            val people =
                catalogPages(
                    "people",
                    type,
                    library,
                    q,
                    refresh = r.foregroundGeneration,
                    identity = EntityRow::entityId,
                ) { cursor, includeTotal ->
                    r.api.entities(type, q, library, cursor, CATALOG_PAGE_SIZE, includeTotal)
                }
            key(type, library, q) {
                CatalogResults(people, "没有找到${scope.label}") {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = indent, vertical = 8.dp),
                    ) {
                        items(people.items, key = { it.entityId }) { entity ->
                            EntityLine(type, entity) { rememberSearch(debounced) }
                        }
                    }
                }
            }
        }
    }
    if (showLibraries) LibraryPicker { showLibraries = false }
    if (filtering)
        Sheet("收听进度", { filtering = false }) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ListeningFilter.entries.forEach { option ->
                    LibraryChoice(option.label, progress == option) {
                        progress = option
                        filtering = false
                    }
                }
            }
        }
}

@Composable
private fun CatalogTools(
    sorts: List<BookSort>,
    sort: BookSort,
    progress: ListeningFilter,
    filter: () -> Unit,
) {
    val r = reader
    Row(
        Modifier.fillMaxWidth().padding(start = indent, end = 6.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        BoxWithConstraints(Modifier.weight(1f)) {
            // Prefer one line. Give up the decorative icon before wrapping at larger font scales.
            val em = with(LocalDensity.current) { 14.sp.toDp() }
            val regular =
                sorts.fold(20.dp) { width, option ->
                    width + maxOf(48.dp, em * option.label.length + 20.dp) + 3.dp
                }
            val compact = maxWidth < regular
            FlowRow(
                Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                sorts.forEach { option ->
                    SortOption(option, active = sort == option, compact = compact) {
                        if (option != sort) r.preferences(option::save)
                    }
                }
            }
        }
        val filtered = progress != ListeningFilter.All
        val tint = if (filtered) colors.primary else muted
        TextButton(filter, contentPadding = PaddingValues(horizontal = 6.dp)) {
            ReaderIcon(R.drawable.ic_tune, null, Modifier.size(18.dp), tint)
            Spacer(Modifier.width(4.dp))
            Text(if (filtered) progress.label else "筛选", color = tint)
        }
        ViewMode()
    }
}

@Composable
private fun SortOption(option: BookSort, active: Boolean, compact: Boolean, select: () -> Unit) {
    Box(
        Modifier.clip(CircleShape)
            .selectable(active, role = Role.RadioButton, onClick = select)
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.background(
                    if (active) colors.primaryContainer else Color.Transparent,
                    CircleShape,
                )
                .padding(horizontal = if (compact) 5.dp else 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (active && !compact) {
                ReaderIcon(R.drawable.ic_sort, null, Modifier.size(16.dp), colors.primary)
                Spacer(Modifier.width(4.dp))
            }
            Text(
                option.label,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = if (active) colors.primary else colors.onSurface,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun ColumnScope.CatalogResults(
    pages: CatalogPages<*>,
    empty: String,
    content: @Composable () -> Unit,
) {
    val focus = LocalFocusManager.current
    val error = pages.error
    val populated = pages.items.isNotEmpty()
    if (populated && error != null && !pages.busy)
        Row(
            Modifier.fillMaxWidth().padding(start = indent, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Hint(error, Modifier.weight(1f), color = colors.error, maxLines = 2)
            TextButton(pages::retry) { Text("重试") }
        }
    PullToRefreshBox(
        isRefreshing = pages.refreshing,
        onRefresh = pages::refresh,
        modifier = Modifier.weight(1f).fillMaxWidth(),
    ) {
        when {
            populated -> key(pages.number) { content() }
            pages.busy -> Pending()
            error != null ->
                StatusPanel("加载未完成", error, R.drawable.ic_cloud_off, "重试", pages::retry)
            else -> StatusPanel(empty)
        }
    }
    if (pages.canGoBack || pages.canGoForward) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = indent),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(
                {
                    focus.clearFocus()
                    pages.previous()
                },
                enabled = !pages.busy && pages.canGoBack,
                contentPadding = PaddingValues(horizontal = 4.dp),
            ) {
                ReaderIcon(R.drawable.ic_chevron_left, null, Modifier.size(18.dp))
                Text("上一页")
            }
            if (pages.busy && !pages.refreshing)
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else
                Text(
                    pages.total?.let { "${pages.number} / $it" } ?: "第 ${pages.number} 页",
                    color = muted,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                )
            TextButton(
                {
                    focus.clearFocus()
                    pages.next()
                },
                enabled = !pages.busy && pages.canGoForward,
                contentPadding = PaddingValues(horizontal = 4.dp),
            ) {
                Text("下一页")
                ReaderIcon(R.drawable.ic_chevron_right, null, Modifier.size(18.dp))
            }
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
    PullToRefreshBox(
        isRefreshing = results.refreshing && results.items.isNotEmpty(),
        onRefresh = results::refresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        BookGrid(results.items, onChoose, localOnly) { results.Tail(empty) }
    }
}

@Composable
private fun BookGrid(
    books: List<Book>,
    onChoose: () -> Unit,
    localOnly: Boolean = false,
    tail: (@Composable () -> Unit)? = null,
) {
    val r = reader
    val list = r.prefs.listView
    val cards = remember(books) { distinctCards(books) }
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = indent)) {
        val minColumns = if (maxWidth < 300.dp && LocalDensity.current.fontScale > 1.17f) 2 else 3
        val columns = if (list) 1 else (maxWidth / 109.dp).toInt().coerceIn(minColumns, 6)
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = sectionGrid("shelf"),
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(if (list) 2.dp else 18.dp),
            contentPadding = PaddingValues(top = 5.dp, bottom = 28.dp + LocalDockInset.current),
        ) {
            items(cards.size, key = { cards[it].itemId }) { index ->
                val book = cards[index]
                val sub = book.card?.seriesVolume?.let { "第 $it 卷" }
                if (list)
                    BookRow(
                        book,
                        play =
                            if (!book.canListen) null
                            else
                                ({
                                    onChoose()
                                    r.play(book, offline = true.takeIf { localOnly })
                                }),
                        onOpen = {
                            onChoose()
                            r.book(book.itemId)
                        },
                    )
                else BookTile(book, Modifier.fillMaxWidth(), sub, onChoose)
            }
            if (tail != null) item(span = { GridItemSpan(maxLineSpan) }) { tail() }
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
internal fun LibraryHeader(scope: LibraryScope, open: () -> Unit) {
    val name = scope.name ?: return
    if (scope.canSwitch) {
        TextButton(open) {
            Text(
                name,
                Modifier.widthIn(max = 148.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            ReaderIcon(R.drawable.ic_expand_more, null, Modifier.size(18.dp))
        }
    } else {
        Hint(name, Modifier.padding(end = 12.dp).widthIn(max = 148.dp), maxLines = 1)
    }
}

@Composable
internal fun LibraryPicker(close: () -> Unit) {
    val r = reader
    val library = r.prefs.libraryId

    Sheet("切换书库", { close() }) {
        LazyColumn {
            item {
                LibraryChoice(ALL_LIBRARIES, library == null) {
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
