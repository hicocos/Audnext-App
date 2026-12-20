@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import kotlinx.coroutines.*

@Composable
fun ShelfScreen() {
    val r = reader
    val labels =
        if (r.showDownloads) listOf("在听", "收藏", "书单", if (r.mayDownload) "下载" else "本机")
        else listOf("在听", "收藏", "书单")
    val page = r.shelfPage.takeIf { it in labels.indices } ?: 0
    Column(Modifier.fillMaxSize()) {
        Header("书架", false) {
            Action(Icons.Outlined.Search, "找书") { r.search() }
            Action(Icons.Outlined.History, "收听历史") { r.go("history") }
            if (r.mayDownload) Action(Icons.Outlined.Download, "下载中心") { r.go("downloads") }
        }
        Column(Modifier.padding(horizontal = indent)) {
            ChipLine(labels, page) { r.shelfPage = it }
            Spacer(Modifier.height(10.dp))
        }
        val stateHolder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
        stateHolder.SaveableStateProvider(page) {
            when (page) {
                0 -> InProgress()
                1 -> {
                    val books =
                        pages(
                            "favorites",
                            refresh = listOf(r.changes.favorites, r.foregroundGeneration),
                            identity = Book::itemId,
                        ) { cursor ->
                            val result = r.api.favorites(cursor)
                            Page(result.items.map { it.item }, result.nextCursor)
                        }
                    BookResults(books, empty = "还没有收藏，点书籍详情页的爱心即可添加")
                }
                2 -> Collections()
                3 -> DownloadsScreen(header = false)
            }
        }
    }
}

@Composable
private fun InProgress() {
    val r = reader
    if (r.usingDownloads) {
        val resumed = r.recent.filter { it.bookId in r.availableIds }
        LazyColumn(
            state = sectionList("shelf"),
            contentPadding =
                PaddingValues(
                    start = indent,
                    end = indent,
                    top = 8.dp,
                    bottom = 8.dp + LocalDockInset.current,
                ),
        ) {
            item {
                if (r.showDownloads) Section("可离线续听", "全部下载") { r.shelfPage = 3 } else Section("在听")
            }
            if (resumed.isEmpty())
                item {
                    if (!r.showDownloads) StatusPanel("网络未连接", "联网后可以查看收听记录。")
                    else
                        StatusPanel("暂无可离线续听的书", "重新连接后可查看其他设备的收听记录。", action = "查看下载") {
                            r.shelfPage = 3
                        }
                }
            items(resumed, key = { it.bookId }) { heard ->
                val title = remember(heard.bookData) { heard.book() }
                BookRow(
                    title,
                    title.subtitle(heard.position().bookMs),
                    play = { r.play(title.itemId, offline = true) },
                )
            }
        }
        return
    }
    val books =
        pages(
            "recent",
            refresh = listOf(r.listeningSignal, r.changes.recent),
            identity = Entry::itemId,
        ) {
            r.api.recent(cursor = it)
        }
    val live by r.controls.state.collectAsStateWithLifecycle()
    val active = live.book?.takeIf { live.owner == r.id && !live.finished }
    val serverItems = remember(books.items) { books.items.map { it.itemId }.toSet() }
    val local =
        remember(r.recent, books.items, books.error, active?.itemId) {
            r.recent.filter {
                it.bookId != active?.itemId &&
                    (it.unconfirmed || books.error != null) &&
                    it.bookId !in serverItems
            }
        }
    PullToRefreshBox(
        books.refreshing && books.items.isNotEmpty(),
        books::refresh,
    ) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = sectionList("shelf"),
            contentPadding =
                PaddingValues(
                    start = indent,
                    end = indent,
                    top = 6.dp,
                    bottom = 6.dp + LocalDockInset.current,
                ),
        ) {
            item { Section("最近在听", "已听完") { r.go("history") } }
            if (active != null)
                item(key = "active") {
                    BookRow(
                        active,
                        active.subtitle(live.positionMs),
                        play = { r.controls.toggle() },
                    )
                }
            items(local, key = { "local-${it.bookId}" }) { entry ->
                val book = remember(entry.bookData) { entry.book() }
                BookRow(
                    book,
                    book.subtitle(entry.position().bookMs),
                    play = { r.play(book.itemId) },
                )
            }
            items(books.items.filterNot { it.itemId == active?.itemId }, key = { it.itemId }) { item
                ->
                val book = remember(item) { item.book() }
                val last = r.recent.firstOrNull { it.bookId == book.itemId && it.unconfirmed }
                BookRow(
                    book,
                    book.subtitle(last?.position()?.bookMs ?: item.position?.bookMs),
                    play = { r.play(book.itemId) },
                    recentRevision = item.revision,
                )
            }
            if (
                active == null && local.isEmpty() ||
                    books.busy ||
                    books.error != null ||
                    books.cursor != null
            ) {
                item { books.Tail("暂无在听书目", "开始播放后，可以在这里接着听。") }
            }
        }
    }
}

@Composable
fun HistoryScreen() {
    val r = reader
    var selected by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        Header("收听历史")
        Box(Modifier.padding(horizontal = indent, vertical = 6.dp)) {
            ChipLine(listOf("已听完", "在听", "本机记录"), selected) { selected = it }
        }
        key(selected) {
            if (selected == 2) {
                LazyColumn(contentPadding = PaddingValues(horizontal = indent)) {
                    if (r.recent.isEmpty()) item { StatusPanel("此设备没有收听记录") }
                    items(r.recent) { entry ->
                        val book = entry.book()
                        val summary = "${day(entry.updatedAt)} · ${clock(entry.position().bookMs)}"
                        BookRow(
                            book,
                            summary + if (entry.unconfirmed) " · 本机进度" else "",
                            play = { r.play(book.itemId) },
                        )
                    }
                }
            } else {
                val state = if (selected == 0) "completed" else "in_progress"
                val data =
                    pages("history", state, refresh = r.listeningSignal, identity = Book::itemId) {
                        r.api.books(listening = state, cursor = it)
                    }
                BookResults(data, empty = "暂无记录")
            }
        }
    }
}

@Composable
fun rememberStartDownload(): (Book) -> Unit {
    val context = LocalContext.current
    val r = reader
    var book by remember { mutableStateOf<Book?>(null) }
    val ask =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            book?.let { r.download(it) }
            book = null
        }
    return start@{ target ->
        if (r.local(target.itemId) == null && !r.mayDownload(target)) return@start
        if (
            r.local(target.itemId) == null &&
                Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
        ) {
            book = target
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else r.download(target)
    }
}

@Composable
fun DownloadsScreen(header: Boolean = true) {
    val r = reader
    val manager = r.vm.downloads
    val rows = r.downloads
    val bytesUsed = rows.sumOf { it.bytes }
    // A refreshed license has a newer checkedAt than the preceding timer tick.
    // Re-read the clock on the same frame as new rows without relaxing the clock rollback check.
    var minute by remember { mutableIntStateOf(0) }
    LaunchedEffect(r.foregroundGeneration) {
        while (isActive) {
            delay(60_000)
            minute++
        }
    }
    val now = remember(rows, r.foregroundGeneration, minute) { System.currentTimeMillis() }
    val remaining =
        fetch(refresh = rows.size to rows.count { it.status == DownloadRow.READY }) {
            withContext(Dispatchers.IO) { manager.storage.freeSpace() }
        }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    val network by r.vm.connectivity.network.collectAsStateWithLifecycle()
    val visible =
        remember(filter, query, rows, now, r.prefs.downloadSort) {
            val matched = rows.filter { row ->
                val matches =
                    when (filter) {
                        1 -> row.valid(now)
                        2 ->
                            row.status in
                                setOf(DownloadRow.RUNNING, DownloadRow.QUEUED, DownloadRow.PAUSED)
                        3 ->
                            !row.valid(now) &&
                                row.status in
                                    setOf(DownloadRow.FAILED, DownloadRow.DENIED, DownloadRow.READY)
                        4 -> row.needsCheck(now)
                        else -> true
                    }
                matches &&
                    (query.isBlank() ||
                        row.book().let { book ->
                            listOf(book.title, book.authorLine, book.narratorLine).any {
                                it.contains(query.trim(), true)
                            }
                        })
            }
            sortedDownloads(matched, r.prefs.downloadSort)
        }
    var remove by remember { mutableStateOf<DownloadRow?>(null) }
    val state by r.controls.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        if (header)
            Header("离线下载") {
                Action(Icons.Outlined.Settings, "下载设置") { r.go("preferences") }
            }
        LazyColumn(
            state = sectionList("shelf"),
            contentPadding =
                PaddingValues(
                    start = indent,
                    end = indent,
                    top = 7.dp,
                    bottom = 26.dp + LocalDockInset.current,
                ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Paper(color = colors.secondaryContainer) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${rows.count { it.valid(now) }} 本可离线收听",
                            Modifier.weight(1f),
                            color = colors.onSecondaryContainer,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                        )
                        Text(
                            sizeText(bytesUsed),
                            fontWeight = FontWeight.SemiBold,
                            color = colors.primary,
                        )
                    }
                    val available = remaining.value?.let { " · 可用 ${sizeText(it)}" }.orEmpty()
                    Hint(
                        "${if (r.prefs.wifiOnly) "仅使用非计费网络" else "允许移动网络"}$available",
                        Modifier.padding(top = 8.dp),
                        color = colors.onSecondaryContainer,
                    )
                    if (network == null)
                        Hint("网络已断开，联网后会补传收听记录。", color = colors.onSecondaryContainer)
                }
            }
            if (rows.isNotEmpty()) item { DownloadToolbar(now, network != null) }
            val incomplete = rows.count {
                it.status == DownloadRow.QUEUED || it.status == DownloadRow.RUNNING
            }
            val paused = rows.count { it.status == DownloadRow.PAUSED }
            if (incomplete + paused > 1)
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        if (incomplete > 0)
                            TextButton({ r.vm.launch { manager.pauseAll(r.id) } }) {
                                Text("全部暂停（$incomplete）")
                            }
                        if (paused > 0)
                            TextButton({ r.vm.launch { manager.resumeAll(r.id) } }) {
                                Text("全部继续（$paused）")
                            }
                    }
                }
            if (rows.size > 1 || filter != 0)
                item {
                    ChipLine(listOf("全部", "已下载", "任务", "需处理", "临近到期"), filter) { filter = it }
                }
            if (rows.size > 4 || query.isNotEmpty())
                item {
                    SearchBox(query, "搜索已下载的书名、作者或演播") { query = it }
                }
            if (rows.isNotEmpty() && visible.isEmpty())
                item {
                    StatusPanel("当前筛选下没有下载", action = "查看全部") {
                        filter = 0
                        query = ""
                    }
                }
            if (rows.isEmpty())
                item {
                    StatusPanel(
                        "还没有离线书籍",
                        "在有下载权限的书籍详情页，点击「下载」即可保存整书。",
                        Icons.Outlined.FileDownload,
                        "前往找书",
                    ) {
                        r.go("find")
                    }
                }
            items(visible, key = { it.bookId }) { row ->
                val book = remember(row.bookData) { row.book() }
                val pending = r.recent.find { it.bookId == row.bookId }?.unconfirmed == true
                val ready = row.status == DownloadRow.READY
                val active = row.status == DownloadRow.RUNNING || row.status == DownloadRow.QUEUED
                val label =
                    when (row.status) {
                        DownloadRow.READY ->
                            when {
                                now < row.checkedAt -> "本机时间早于上次复核，请检查日期与时间"
                                !row.valid(now) -> "许可已过期，请联网更新"
                                row.needsCheck(now) -> "即将到期 · ${day(row.validUntil)}"
                                else -> "可离线播放至 ${day(row.validUntil)}"
                            }
                        DownloadRow.DENIED -> "下载资格需要重新验证"
                        DownloadRow.QUEUED ->
                            when {
                                network == null -> "等待联网"
                                r.prefs.wifiOnly -> "等待非计费网络或下载名额"
                                else -> "等待下载"
                            }
                        DownloadRow.RUNNING -> "正在下载 · ${row.done}/${row.count} 轨"
                        DownloadRow.PAUSED -> "已暂停"
                        else -> "下载失败"
                    }
                Paper {
                    BookRow(
                        book,
                        label,
                        trailing = {
                            Action(Icons.Outlined.DeleteOutline, "移除${book.title}", muted) {
                                remove = row
                            }
                        },
                    )
                    if (row.total > 0 && !ready) {
                        Spacer(Modifier.height(8.dp))
                        ProgressLine(row.bytes, row.total)
                    }
                    if (row.message.isNotBlank())
                        Hint(
                            row.message,
                            Modifier.padding(top = 7.dp),
                            color = if (!ready && !active) colors.error else muted,
                        )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Hint(
                            listOfNotNull(
                                    if (ready) sizeText(row.bytes)
                                    else "${sizeText(row.bytes)} / ${sizeText(row.total)}",
                                    when {
                                        ready && row.branch == null -> "仅本机"
                                        ready && pending -> "待同步"
                                        ready -> "无需补传"
                                        else -> null
                                    },
                                )
                                .joinToString(" · "),
                            Modifier.weight(1f),
                        )
                        if (ready && row.valid(now)) {
                            FilledTonalButton({ r.play(book.itemId, offline = true) }) {
                                Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp))
                                Text("离线播放")
                            }
                        } else if (active) {
                            TextButton({ r.vm.launch { manager.pause(row) } }) { Text("暂停") }
                        } else if (
                            ready || row.status == DownloadRow.DENIED || row.bookId in r.grants
                        ) {
                            TextButton({ r.vm.launch { manager.restart(row) } }) {
                                Text(
                                    when {
                                        ready || row.status == DownloadRow.DENIED -> "重新验证"
                                        row.status == DownloadRow.PAUSED -> "继续下载"
                                        else -> "重试"
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    remove?.let { row ->
        Confirm(
            "移除本机文件",
            "将移除《${row.book().title}》的音频。书库原件、收听进度和待同步事件会保留。",
            "移除",
            { remove = null },
        ) {
            r.vm.launch("已移除本机文件") {
                if (state.itemId == row.bookId && state.source == "离线") r.controls.stopAndWait()
                manager.remove(r.connection, row)
            }
        }
    }
}

@Composable
internal fun DownloadSelection(list: BookList, close: () -> Unit) {
    val r = reader
    val context = LocalContext.current
    val existing = remember(r.downloads) { r.downloads.mapTo(hashSetOf()) { it.bookId } }
    // Only an explicit batch request reads the remaining book details. Bound
    // concurrency and avoid retaining long timelines in the selection dialog.
    val check =
        fetch(list.collectionId, list.revision, refresh = r.foregroundGeneration) {
            val allowed = mutableListOf<Entry>()
            for (group in
                list.items
                    .filter { it.preview?.hasAudio != false && it.itemId !in existing }
                    .chunked(3)) {
                coroutineScope {
                    group
                        .map { entry ->
                            async {
                                try {
                                    val book = r.connection.detail(entry.itemId)
                                    entry.takeIf {
                                        r.connection.downloadAccess.permits(r.site, book)
                                    }
                                } catch (failure: ApiFailure) {
                                    if (failure.status !in listOf(403, 404, 410)) throw failure
                                    null
                                }
                            }
                        }
                        .awaitAll()
                        .filterNotNullTo(allowed)
                }
            }
            allowed.toList()
        }
    if (check.value == null) {
        Sheet("批量下载", close) {
            check.Content {}
        }
        return
    }
    val possible = check.value.orEmpty().filter { it.itemId !in existing && it.itemId in r.grants }
    var choices by
        remember(list.collectionId, check.value) {
            mutableStateOf(possible.map { it.itemId }.toSet())
        }
    val selected = remember(possible, choices) { possible.filter { it.itemId in choices } }
    var adding by remember { mutableStateOf(false) }
    fun enqueue() {
        if (adding || selected.isEmpty()) return
        adding = true
        r.vm.launch {
            try {
                val count = r.vm.downloads.enqueueList(r.connection, selected)
                if (count == 0) r.notice("所选书目已经在下载列表") else r.notice("已将 $count 本书加入下载队列")
                close()
                if (r.vm.accounts.current.value === r.connection) r.go("downloads")
            } finally {
                adding = false
            }
        }
    }
    val ask =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { enqueue() }
    Sheet("批量下载", { if (!adding) close() }) {
        if (possible.isEmpty()) {
            StatusPanel(
                "没有可新增的任务",
                "已跳过无权限、已下载和没有音频的书籍。",
                action = "查看下载",
            ) {
                close()
                r.go("downloads")
            }
        } else {
            val all = selected.size == possible.size
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "已选 ${selected.size} / ${possible.size} 本",
                    Modifier.weight(1f),
                    fontWeight = FontWeight.Medium,
                )
                TextButton(
                    { choices = if (all) emptySet() else possible.map { it.itemId }.toSet() },
                    enabled = !adding,
                ) {
                    Text(if (all) "取消全选" else "全选")
                }
            }
            Hint(
                if (r.prefs.wifiOnly) "仅使用非计费网络。下载前会逐本检查授权和可用空间。" else "当前允许移动网络下载。下载前会逐本检查授权和可用空间。"
            )
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                items(possible, key = { it.itemId }) { entry ->
                    val book = remember(entry) { entry.book() }
                    val checked = book.itemId in choices
                    val toggle = {
                        if (!adding)
                            choices = if (checked) choices - book.itemId else choices + book.itemId
                    }
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable(enabled = !adding, onClick = toggle)
                            .padding(vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BookArt(book, Modifier.width(44.dp))
                        Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) {
                            Text(book.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            book.durationMs?.let { Hint(clock(it)) }
                        }
                        Checkbox(checked, { toggle() }, enabled = !adding)
                    }
                }
            }
            ReaderButton(
                {
                    if (
                        Build.VERSION.SDK_INT >= 33 &&
                            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                                PackageManager.PERMISSION_GRANTED
                    )
                        ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else enqueue()
                },
                Modifier.fillMaxWidth().padding(top = 8.dp),
                enabled = selected.isNotEmpty() && !adding,
            ) {
                Text(if (adding) "正在加入…" else "下载所选书籍")
            }
        }
    }
}
