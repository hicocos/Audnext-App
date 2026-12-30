@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.R
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import com.audnext.reader.playback.trackPreview
import kotlinx.coroutines.*

internal suspend fun Reader.changeList(
    source: BookList,
    ids: List<String>,
    name: String = source.label,
) {
    vm.lists.save(connection, source, ids, name)
    changes.listChanged(source.collectionId)
}

@Composable
fun Collections() {
    val r = reader
    var creating by remember { mutableStateOf(false) }
    val network by r.connection.network.collectAsStateWithLifecycle()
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
                            R.drawable.ic_library_music,
                            list.label,
                            value = list.sizeLabel,
                        ) {
                            r.go("list/${list.collectionId}")
                        }
                    }
                    if (lists.isEmpty() && result.offline) {
                        StatusPanel("本机暂无离线书单")
                    } else if (lists.isEmpty()) {
                        StatusPanel(
                            "把想听的书放在一起",
                            "新建书单后，可以添加整本专辑或单集。",
                            R.drawable.ic_library_music,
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

internal suspend fun Reader.appendToList(list: BookList, wanted: List<String>): Int {
    check(vm.accounts.current.value === connection) { "账号已切换" }
    return try {
        vm.lists.append(connection, list, wanted)
    } finally {
        changes.listChanged(list.collectionId)
    }
}

internal data class ListTarget(val book: Book, val current: Track? = null)

internal fun com.audnext.reader.playback.PlayState.listTarget(ownerId: String): ListTarget? {
    val album = book ?: return null
    val layout = timeline ?: return null
    if (owner != ownerId || openingId != null || itemId != album.itemId || layout.tracks.isEmpty())
        return null
    val current = favorites?.current?.track ?: layout.tracks[layout.trackIndex(positionMs)]
    return ListTarget(album, current)
}

@Composable
internal fun AddToList(target: ListTarget) {
    val book = target.book
    val current = target.current
    val r = reader
    val data =
        fetch(book.itemId, current?.trackId) {
            r.api
                .collections(
                    summary = true,
                    contains = book.itemId,
                    containsTrack = current?.trackId,
                )
                .items
                .filter(BookList::isNamed)
        }
    var creating by remember { mutableStateOf(false) }
    val canPick = current == null && r.site.collectionTracks && book.card?.hasAudio != false
    var picking by remember(book.itemId) { mutableStateOf(canPick) }
    var confirmed by remember(book.itemId) { mutableStateOf(false) }
    var tracks by remember(book.itemId, current) { mutableStateOf(listOfNotNull(current)) }
    fun add(list: BookList) {
        val wanted =
            if (tracks.isEmpty()) listOf(book.itemId)
            else tracks.map { "${book.itemId}/${it.trackId}" }
        r.addToList = null
        r.vm.launch {
            val count = r.appendToList(list, wanted)
            r.notice(
                when {
                    count == 0 -> "所选内容已在书单中"
                    tracks.isNotEmpty() -> "已向「${list.label}」添加 $count 集"
                    else -> "已加入「${list.label}」"
                }
            )
        }
    }
    if (picking) {
        EpisodePicker(
            book,
            initial = tracks,
            close = {
                if (confirmed) picking = false else r.addToList = null
            },
        ) {
            tracks = it
            confirmed = true
            picking = false
        }
        return
    }
    Sheet("加入书单", { r.addToList = null }) {
        if (current != null) {
            Text(current.displayTitle, maxLines = 2)
            Hint(book.title, maxLines = 1)
        }
        if (canPick) {
            Hint(book.title, maxLines = 2)
            RowItem(R.drawable.ic_edit, episodeSelection(tracks), value = "修改选集") { picking = true }
        }
        RowItem(R.drawable.ic_add, "新建书单并加入") { creating = true }
        data.Content { lists ->
            LazyColumn {
                items(lists, key = BookList::collectionId) { list ->
                    val present = (current != null || tracks.isEmpty()) && list.containsItem == true
                    RowItem(
                        R.drawable.ic_queue_music,
                        list.label,
                        value = if (present) "已添加" else list.sizeLabel,
                    ) {
                        if (present) r.notice("所选内容已在书单中") else add(list)
                    }
                }
            }
        }
    }
    if (creating)
        TextPrompt("新建书单", "书单名称", close = { creating = false }) { title ->
            add(BookList(newId(), 0, title))
        }
}

private fun Reader.playEntry(list: BookList, entry: Entry) {
    if (!entry.playable) return notice("这项内容暂不可播放")
    if (entry.track == null) play(entry.book(), collection = list.collectionId)
    else {
        if (vm.accounts.current.value !== connection) return
        controls.playListTrack(list.collectionId, entry)
        if (!playerBeside) go("player")
    }
}

@Composable
fun ListScreen(id: String) {
    val r = reader
    if (!isBookListId(id)) {
        LaunchedEffect(id) {
            r.shelfPage = 2
            r.tab("shelf")
        }
        return
    }
    val network by r.connection.network.collectAsStateWithLifecycle()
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
            ?.firstOrNull {
                it.track == null && it.preview?.hasAudio != false && r.local(it.itemId) == null
            }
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
                it.track == null &&
                    it.itemId in r.grants &&
                    r.local(it.itemId) == null &&
                    it.preview?.hasAudio != false
            } == true
    Column {
        Header(value?.label ?: "书单") {
            if (canBatch) {
                Action(R.drawable.ic_download, "批量下载") { dialog = "downloads" }
            }
            if (!offline && value != null) {
                Action(R.drawable.ic_add, "批量添加书籍") { picker.start(value) }
                Box {
                    Action(R.drawable.ic_more_vert, "管理书单") { menu = true }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("重命名") },
                            onClick = {
                                menu = false
                                dialog = "rename"
                            },
                            leadingIcon = { ReaderIcon(R.drawable.ic_edit, null) },
                        )
                        DropdownMenuItem(
                            text = { Text("删除书单", color = colors.error) },
                            onClick = {
                                menu = false
                                dialog = "delete"
                            },
                            leadingIcon = {
                                ReaderIcon(R.drawable.ic_delete, null, tint = colors.error)
                            },
                        )
                    }
                }
            }
        }
        data.Content { result ->
            val state by r.controls.state.collectAsStateWithLifecycle()
            val list = result.content
            val ids = list.items.map(Entry::listKey)
            val first = list.items.firstOrNull(Entry::playable)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = indent),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReaderButton(
                    { first?.let { r.playEntry(list, it) } },
                    enabled = first != null,
                ) {
                    ReaderIcon(R.drawable.ic_play_arrow, null)
                    Text("按顺序播放")
                }
                Spacer(Modifier.weight(1f))
                if (offline) Hint("仅显示已下载书籍")
                else TextButton({ editor.start(list) }, enabled = ids.isNotEmpty()) { Text("调整顺序") }
            }
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(start = indent, end = indent, bottom = 12.dp),
            ) {
                // Keep the top edge in place when the former first album moves down.
                // Once scrolled, the visible entry remains the anchor across refreshes.
                item(key = "list-top") { Spacer(Modifier.height(12.dp)) }
                if (ids.isEmpty())
                    item {
                        if (offline) StatusPanel("书单里没有可离线播放的书")
                        else
                            StatusPanel(
                                "书单里还没有内容",
                                if (r.site.collectionTracks) "先选择专辑，再选单集或整本。" else "可批量添加。",
                                action = "添加书籍",
                            ) {
                                picker.start(list)
                            }
                    }
                items(list.items, key = Entry::listKey) { entry ->
                    val book = remember(entry) {
                        if (entry.track != null || entry.sourceTrackId != null) entry.trackPreview().book
                        else entry.book()
                    }
                    val detail =
                        when {
                            !entry.trackCurrent -> "音频已更换，请重新选集"
                            !entry.playable -> "暂不可播放"
                            entry.track != null ->
                                listOfNotNull(
                                        entry.title,
                                        "第 ${entry.track.ordinal} 集"
                                            .takeUnless {
                                                entry.listTitle.replace(" ", "") ==
                                                    "第${entry.track.ordinal}集"
                                            },
                                        clock(entry.track.durationMs),
                                    )
                                    .joinToString(" · ")
                            else -> null
                        }
                    BookRow(
                        book,
                        detail,
                        title = entry.listTitle,
                        onOpen =
                            if (entry.track != null && entry.playable)
                                ({ r.playEntry(list, entry) })
                            else null,
                    ) {
                        val playing =
                            state.owner == r.id &&
                                state.itemId == entry.itemId &&
                                state.playRequested &&
                                (if (entry.track == null) state.favorites == null
                                else
                                    state.favorites?.current?.track?.trackId == entry.track.trackId)
                        FilledTonalIconButton(
                            { if (playing) r.controls.toggle() else r.playEntry(list, entry) },
                            enabled = entry.playable,
                        ) {
                            ReaderIcon(
                                if (playing) R.drawable.ic_pause else R.drawable.ic_play_arrow,
                                if (playing) "暂停${entry.listTitle}" else "收听${entry.listTitle}",
                            )
                        }
                    }
                }
            }
        }
    }
    if (value != null && dialog.isNotEmpty()) {
        val ids = value.items.map(Entry::listKey)
        when (dialog) {
            "downloads" -> if (canBatch) DownloadSelection(value) { dialog = "" }
            "rename" ->
                TextPrompt("重命名书单", "书单名称", value.label, close = { dialog = "" }) { name ->
                    r.vm.launch { r.changeList(value, ids, name) }
                }
            "delete" ->
                Confirm("删除书单", "书籍、收听记录和本机文件都会保留。", "删除", { dialog = "" }) {
                    r.vm.launch {
                        r.api.deleteList(
                            id,
                            value.revision,
                            true.takeIf { r.site.collectionTracks },
                        )
                        r.vm.lists.forget(r.connection, id)
                        r.back()
                        r.changes.listChanged(id)
                    }
                }
        }
    }
}
