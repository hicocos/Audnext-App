@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import com.audnext.reader.playback.PlayState
import kotlinx.coroutines.*

internal suspend fun Reader.changeList(
    source: BookList,
    ids: List<String>,
    name: String? = source.name,
) {
    vm.lists.save(connection, source, ids, name)
    changes.listChanged(source.collectionId)
}

@Composable
fun Collections() {
    val r = reader
    var creating by remember { mutableStateOf(false) }
    val network by r.vm.connectivity.network.collectAsStateWithLifecycle()
    val data =
        fetch(refresh = listOf(r.changes.lists, network), slot = "collections") {
            r.vm.lists.overview(r.connection)
        }
    LazyColumn(
        state = sectionList("shelf"),
        contentPadding =
            PaddingValues(start = indent, end = indent, bottom = LocalDockInset.current + 8.dp),
    ) {
        item {
            if (data.value?.offline == true) Section("本机书单")
            else Section("我的书单", "新建书单") { creating = true }
        }
        item {
            data.Content { result ->
                val lists = result.content
                Column {
                    if (result.offline) Hint("仅显示之前打开过的书单及其中可离线播放的书。")
                    lists.forEach { list ->
                        RowItem(
                            if (list.name == null) Icons.AutoMirrored.Outlined.QueueMusic
                            else Icons.Outlined.LibraryMusic,
                            list.label,
                            value = "${list.itemCount ?: list.items.size} 本",
                        ) {
                            r.go("list/${list.collectionId}")
                        }
                    }
                    if (lists.isEmpty() && result.offline) {
                        StatusPanel("本机暂无离线书单")
                    } else if (!result.offline && lists.none { it.name != null }) {
                        StatusPanel(
                            "把想听的书放在一起",
                            "新建书单后，可以一次选中多本书。",
                            Icons.Outlined.LibraryMusic,
                            "新建书单",
                        ) {
                            creating = true
                        }
                    }
                }
            }
        }
    }
    if (creating)
        TextPrompt("创建书单", "书单名称", close = { creating = false }) { title ->
            r.vm.launch("书单已创建") {
                val key = newId()
                r.changeList(BookList(key, 0, title), emptyList())
                if (
                    r.vm.accounts.current.value === r.connection &&
                        r.nav.currentDestination?.route == "shelf"
                )
                    r.go("list/$key")
            }
        }
}

@Composable
fun AddToList(book: Book) {
    val r = reader
    val data =
        fetch(book.itemId) {
            r.api.collections(summary = true, contains = book.itemId).items
        }
    var creating by remember { mutableStateOf(false) }
    Sheet("加入书单", { r.addToList = null }) {
        RowItem(Icons.Outlined.Add, "新建书单并加入") { creating = true }
        data.Content { lists ->
            LazyColumn {
                items(lists) { list ->
                    RowItem(
                        Icons.AutoMirrored.Outlined.QueueMusic,
                        list.label,
                        value = if (list.containsItem == true) "已添加" else "添加",
                    ) {
                        r.addToList = null
                        if (list.containsItem != true)
                            r.vm.launch("已加入${list.label}") {
                                val source =
                                    r.api.collections(id = list.collectionId).items.single()
                                val ids = source.items.map { it.itemId }
                                if (book.itemId !in ids) r.changeList(source, ids + book.itemId)
                            }
                    }
                }
            }
        }
    }
    if (creating)
        TextPrompt("新建书单", "书单名称", close = { creating = false }) { title ->
            r.addToList = null
            r.vm.launch("已加入$title") {
                r.changeList(BookList(newId(), 0, title), listOf(book.itemId))
            }
        }
}

@Composable
fun ListScreen(id: String) {
    val r = reader
    val network by r.vm.connectivity.network.collectAsStateWithLifecycle()
    val data =
        fetch(id, refresh = listOf(r.changes.listVersion(id), network), slot = "collection") {
            r.vm.lists.load(r.connection, id)
        }
    var dialog by remember { mutableStateOf("") }
    val picker = androidx.lifecycle.viewmodel.compose.viewModel<ListPicker>()
    var menu by remember { mutableStateOf(false) }
    if (picker.base != null) PickListBooks(picker)
    val editor = androidx.lifecycle.viewmodel.compose.viewModel<ListEditor>()
    if (editor.source != null) EditOrder(editor)
    val value = data.value?.content
    val offline = data.value?.offline == true
    val listState = rememberLazyListState()
    val candidate =
        value
            ?.items
            ?.firstOrNull { it.preview?.hasAudio != false && r.local(it.itemId) == null }
            ?.itemId
    LaunchedEffect(
        candidate,
        offline,
        network,
        r.foregroundGeneration,
        r.site.downloadChannelOpen,
    ) {
        if (candidate != null && !offline && network != null && r.site.downloadChannelOpen)
            attempt { r.connection.detail(candidate) }
    }
    val canBatch =
        !offline &&
            r.mayDownload &&
            value?.items?.any {
                it.itemId in r.grants && r.local(it.itemId) == null && it.preview?.hasAudio != false
            } == true
    Column {
        Header(value?.label ?: "书单") {
            if (canBatch) {
                Action(Icons.Outlined.FileDownload, "批量下载") { dialog = "downloads" }
            }
            if (!offline && value != null) {
                Action(Icons.Outlined.Add, "批量添加书籍") { picker.start(value) }
                if (value.name != null)
                    Box {
                        Action(Icons.Outlined.MoreVert, "管理书单") { menu = true }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("重命名") },
                                onClick = {
                                    menu = false
                                    dialog = "rename"
                                },
                                leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                            )
                            DropdownMenuItem(
                                text = { Text("删除书单", color = colors.error) },
                                onClick = {
                                    menu = false
                                    dialog = "delete"
                                },
                                leadingIcon = {
                                    Icon(Icons.Outlined.DeleteOutline, null, tint = colors.error)
                                },
                            )
                        }
                    }
            }
        }
        data.Content { result ->
            val list = result.content
            val ids = list.items.map { it.itemId }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = indent),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReaderButton(
                    { ids.firstOrNull()?.let { r.play(it, collection = id) } },
                    enabled = ids.isNotEmpty(),
                ) {
                    Icon(Icons.Rounded.PlayArrow, null)
                    Text("按顺序播放")
                }
                Spacer(Modifier.weight(1f))
                if (offline) Hint("仅显示已下载书籍")
                else TextButton({ editor.start(list) }, enabled = ids.isNotEmpty()) { Text("调整顺序") }
            }
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(horizontal = indent, vertical = 12.dp),
            ) {
                if (ids.isEmpty())
                    item {
                        if (offline) StatusPanel("书单里没有可离线播放的书")
                        else
                            StatusPanel("书单里还没有书", "可批量添加。", action = "添加书籍") {
                                picker.start(list)
                            }
                    }
                items(list.items, key = { it.itemId }) { entry ->
                    val book = remember(entry) { entry.book() }
                    BookRow(book, play = { r.play(entry.itemId, collection = id) })
                }
            }
        }
    }
    if (value != null && dialog.isNotEmpty()) {
        val ids = value.items.map { it.itemId }
        when (dialog) {
            "downloads" -> if (canBatch) DownloadSelection(value) { dialog = "" }
            "rename" ->
                TextPrompt("重命名书单", "书单名称", value.label, close = { dialog = "" }) { name ->
                    r.vm.launch { r.changeList(value, ids, name) }
                }
            "delete" ->
                Confirm("删除书单", "书籍、收听记录和本机文件都会保留。", "删除", { dialog = "" }) {
                    r.vm.launch {
                        r.api.deleteList(id, value.revision)
                        r.vm.lists.forget(r.connection, id)
                        r.back()
                        r.changes.listChanged(id)
                    }
                }
        }
    }
}

@Composable
internal fun QueueSheet(state: PlayState, close: () -> Unit) {
    val r = reader
    val id = state.collectionId ?: PLAY_QUEUE
    val network by r.vm.connectivity.network.collectAsStateWithLifecycle()
    val data =
        fetch(id, refresh = listOf(r.changes.listVersion(id), network), slot = "queue") {
            r.vm.lists.load(r.connection, id)
        }
    Sheet(data.value?.content?.label ?: "播放队列", close) {
        data.Content { snapshot ->
            val list = snapshot.content
            val at = list.items.indexOfFirst { it.itemId == state.itemId }
            val following = state.collectionId == id && at >= 0
            if (snapshot.offline) Hint("仅显示本机已下载且许可有效的书。")
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Hint(
                    when {
                        list.items.isEmpty() -> "长按其他书封即可安排下一本。"
                        !following -> "点播放按钮从所选书目开始收听。"
                        !r.prefs.automaticNext -> "已关闭自动连播"
                        at == list.items.lastIndex -> "当前为最后一本"
                        else -> "第 ${at + 1} 本 · 后面还有 ${list.items.lastIndex - at} 本"
                    },
                    Modifier.weight(1f),
                )
                TextButton({ r.go("list/$id") }) { Text("管理书单") }
            }
            if (list.items.isNotEmpty()) {
                val position = rememberLazyListState()
                LaunchedEffect(state.itemId, list.collectionId) {
                    if (at > 0) position.scrollToItem(at - 1)
                }
                LazyColumn(state = position, modifier = Modifier.fillMaxWidth()) {
                    itemsIndexed(list.items, key = { _, entry -> entry.itemId }) { index, entry ->
                        val book = remember(entry) { entry.book() }
                        val label =
                            when {
                                index == at -> "当前收听"
                                following && index == at + 1 -> "下一本"
                                else -> "第 ${index + 1} 本"
                            }
                        BookRow(
                            book,
                            label,
                            trailing = {
                                val pause = index == at && state.playRequested
                                FilledTonalIconButton(
                                    {
                                        close()
                                        if (index == at && following) r.controls.toggle()
                                        else r.play(entry.itemId, collection = id)
                                    },
                                    enabled = book.canListen,
                                ) {
                                    Icon(
                                        if (pause && following) Icons.Rounded.Pause
                                        else Icons.Rounded.PlayArrow,
                                        if (pause && following) "暂停" else "播放${entry.title}",
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}
