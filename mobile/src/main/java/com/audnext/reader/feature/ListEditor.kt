package com.audnext.reader.feature

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.audnext.reader.R
import com.audnext.reader.data.*
import com.audnext.reader.domain.BookList
import com.audnext.reader.domain.Entry
import com.audnext.reader.domain.albumRange
import com.audnext.reader.domain.moveAlbum
import kotlinx.coroutines.launch

/**
 * A transient draft scoped to the list destination. Never save a long catalog in an Android Bundle.
 */
internal class ListEditor : ViewModel() {
    var source by mutableStateOf<BookList?>(null)
        private set

    val rows = mutableStateListOf<Entry>()
    var saving by mutableStateOf(false)
        private set

    var problem by mutableStateOf<String?>(null)
        private set

    val dirty by derivedStateOf { source?.items != rows }

    fun start(list: BookList) {
        source = list
        restore()
    }

    fun restore() {
        rows.clear()
        source?.items?.let(rows::addAll)
        problem = null
    }

    fun close() {
        if (saving) return
        source = null
        rows.clear()
        problem = null
    }

    fun move(from: Int, to: Int): Boolean {
        if (saving || from !in rows.indices || to !in rows.indices || to == from) return false
        return rows.moveAlbum(from, to)
    }

    fun save(r: Reader) {
        val initial = source ?: return
        if (!dirty || saving) return
        saving = true
        val sequence = rows.map { it.listKey }
        viewModelScope.launch {
            val result = attempt { r.changeList(initial, sequence) }
            saving = false
            result
                .onSuccess {
                    close()
                    r.notice("已保存书单顺序")
                }
                .onFailure { error ->
                    problem =
                        if (error is ApiFailure && error.status == 409) "其他设备已修改书单，请重新打开。"
                        else error.explain()
                }
        }
    }
}

@Composable
internal fun EditOrder(editor: ListEditor) {
    val r = reader
    val base = editor.source ?: return
    val list = rememberLazyListState()
    var dragging by remember { mutableStateOf<String?>(null) }
    var center by remember { mutableFloatStateOf(0f) }
    var discard by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val edge = with(density) { 72.dp.toPx() }
    val step = with(density) { 11.dp.toPx() }
    val scope = rememberCoroutineScope()
    fun close() {
        if (!editor.saving) {
            if (editor.dirty) discard = true else editor.close()
        }
    }
    fun move(from: Int, to: Int) {
        val anchor = list.firstVisibleItemIndex
        val scroll = list.firstVisibleItemScrollOffset
        if (editor.move(from, to) && (from == anchor || to == anchor))
            list.requestScrollToItem(anchor, scroll)
    }
    LaunchedEffect(dragging) {
        val id = dragging ?: return@LaunchedEffect
        while (dragging == id) {
            withFrameNanos {}
            val info = list.layoutInfo
            val current = info.visibleItemsInfo.firstOrNull { it.key == id } ?: continue
            val target =
                info.visibleItemsInfo.firstOrNull {
                    center >= it.offset && center < it.offset + it.size
                }
            if (
                target != null &&
                    target.key != id &&
                    editor.rows.getOrNull(current.index)?.listKey == id
            ) {
                move(current.index, target.index)
            }
            val scroll =
                when {
                    center < edge -> -step * ((edge - center) / edge).coerceIn(0f, 1f)
                    center > info.viewportEndOffset - edge ->
                        step * ((center - info.viewportEndOffset + edge) / edge).coerceIn(0f, 1f)
                    else -> 0f
                }
            if (scroll != 0f) list.scrollBy(scroll)
        }
    }
    Dialog(
        onDismissRequest = ::close,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = colors.surface) {
            Column(Modifier.safeDrawingPadding().padding(horizontal = 12.dp)) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 60.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(::close, enabled = !editor.saving) { Text("取消") }
                    Text(
                        "调整顺序",
                        Modifier.weight(1f),
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    TextButton(
                        { editor.save(r) },
                        enabled = !editor.saving && editor.dirty && dragging == null,
                    ) {
                        Text(if (editor.saving) "保存中" else "保存")
                    }
                }
                Hint(base.label, Modifier.padding(horizontal = 12.dp), maxLines = 1)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val removed = base.items.size - editor.rows.size
                    Hint(
                        when {
                            removed > 0 -> "保存后会从书单移除 $removed 项"
                            base.items.any { it.track != null } -> "同专辑按集序排列，拖动可移动整组选集。"
                            else -> "拖动左侧手柄，或点右侧菜单调整"
                        },
                        Modifier.weight(1f).padding(horizontal = 12.dp),
                        maxLines = 2,
                    )
                    TextButton(editor::restore, enabled = editor.dirty && !editor.saving) {
                        Text("还原")
                    }
                }
                editor.problem?.let { Hint(it, Modifier.padding(12.dp), color = colors.error) }
                HorizontalDivider()
                LazyColumn(Modifier.fillMaxWidth().weight(1f), state = list) {
                    if (editor.rows.isEmpty()) item { StatusPanel("书单已清空", "点「还原」可以找回原书单。") }
                    itemsIndexed(editor.rows, key = { _, entry -> entry.listKey }) { index, entry ->
                        val book = remember(entry) { entry.book() }
                        val active = dragging == entry.listKey
                        var menu by remember { mutableStateOf(false) }
                        fun place(to: Int): Boolean {
                            val moved = editor.move(index, to)
                            if (moved) scope.launch { list.animateScrollToItem(to) }
                            return moved
                        }
                        val row =
                            if (active)
                                Modifier.zIndex(1f).graphicsLayer {
                                    val info =
                                        list.layoutInfo.visibleItemsInfo.firstOrNull {
                                            it.key == entry.listKey
                                        }
                                    if (info != null)
                                        translationY = center - (info.offset + info.size / 2f)
                                }
                            else Modifier.animateItem()
                        Row(
                            row.fillMaxWidth()
                                .heightIn(min = 76.dp)
                                .clip(round)
                                .background(
                                    if (active) colors.secondaryContainer else colors.surface
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier.size(48.dp, 68.dp)
                                    .semantics {
                                        customActions =
                                            listOf(
                                                CustomAccessibilityAction("上移") {
                                                    place(index - 1)
                                                },
                                                CustomAccessibilityAction("下移") {
                                                    place(index + 1)
                                                },
                                            )
                                    }
                                    .pointerInput(entry.listKey, editor.saving) {
                                        if (!editor.saving)
                                            detectVerticalDragGestures(
                                                onDragStart = {
                                                    val info =
                                                        list.layoutInfo.visibleItemsInfo
                                                            .firstOrNull {
                                                                it.key == entry.listKey
                                                            }
                                                    if (info != null) {
                                                        center = info.offset + info.size / 2f
                                                        dragging = entry.listKey
                                                    }
                                                },
                                                onDragCancel = { dragging = null },
                                                onDragEnd = { dragging = null },
                                            ) { change, delta ->
                                                change.consume()
                                                center =
                                                    (center + delta).coerceIn(
                                                        0f,
                                                        list.layoutInfo.viewportEndOffset.toFloat(),
                                                    )
                                            }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                ReaderIcon(
                                    R.drawable.ic_drag_handle,
                                    "拖动${entry.listTitle}",
                                    tint = muted,
                                )
                            }
                            BookArt(book, Modifier.width(50.dp))
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(
                                    entry.listTitle,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Hint(
                                    if (entry.track == null) "第 ${index + 1} 项"
                                    else "${entry.title} · 第 ${entry.track.ordinal} 集",
                                    maxLines = 1,
                                )
                            }
                            Box {
                                Action(
                                    R.drawable.ic_more_vert,
                                    "调整${entry.listTitle}",
                                    enabled = !editor.saving,
                                ) {
                                    menu = true
                                }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    val group = editor.rows.albumRange(index)
                                    val destinations =
                                        listOf(
                                            "移到最前" to 0,
                                            "上移" to (group.first - 1),
                                            "下移" to (group.last + 1),
                                            "移到最后" to editor.rows.lastIndex,
                                        )
                                    for ((label, to) in destinations) {
                                        DropdownMenuItem(
                                            text = { Text(label) },
                                            enabled = to in editor.rows.indices && to !in group,
                                            onClick = {
                                                menu = false
                                                place(to)
                                            },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("移出书单", color = colors.error) },
                                        onClick = {
                                            menu = false
                                            editor.rows.remove(entry)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (discard)
            Confirm("放弃这次调整", "本次修改尚未保存。", "放弃", { discard = false }) {
                val outdated = editor.problem != null
                editor.close()
                if (outdated) r.changes.listChanged(base.collectionId)
            }
    }
}
