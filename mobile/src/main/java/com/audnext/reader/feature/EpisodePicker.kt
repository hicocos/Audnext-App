package com.audnext.reader.feature

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.audnext.reader.R
import com.audnext.reader.domain.*

// Show the album or episode list at full height on entry, including on
// platforms that focus the first editable field in a new dialog.
@Composable
internal fun PickerSearch(value: String, label: String, change: (String) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    if (editing) {
        val request = remember { FocusRequester() }
        SearchBox(value, label, request, submit = { editing = false }, change = change)
        LaunchedEffect(request) { request.requestFocus() }
    } else {
        Surface(shape = RoundedCornerShape(30.dp), color = colors.surfaceContainer) {
            Row(
                Modifier.fillMaxWidth()
                    .heightIn(min = 49.dp)
                    .clickable(role = Role.Button, onClickLabel = label) { editing = true }
                    .padding(horizontal = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ReaderIcon(
                    R.drawable.ic_search,
                    null,
                    tint = muted,
                    modifier = Modifier.size(21.dp),
                )
                Text(
                    value.ifBlank { label },
                    Modifier.weight(1f),
                    color = if (value.isBlank()) muted else colors.onSurface,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (value.isNotEmpty()) Action(R.drawable.ic_close, "清空搜索词") { change("") }
            }
        }
    }
}

@Composable
internal fun EpisodePicker(
    book: Book,
    existing: Set<String> = emptySet(),
    initial: List<Track> = emptyList(),
    wholeAdded: Boolean = false,
    close: () -> Unit,
    done: (List<Track>) -> Unit,
) {
    val r = reader
    val data =
        fetch(book.itemId, book.mediaVersionId, slot = "list-episodes") {
            if (book.timeline != null) book else r.api.book(book.itemId)
        }
    var query by remember(book.itemId) { mutableStateOf("") }
    val chosen =
        remember(book.itemId) {
            mutableStateMapOf<String, Boolean>().apply { initial.forEach { put(it.trackId, true) } }
        }
    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = colors.surface) {
            Box(
                Modifier.fillMaxSize().safeDrawingPadding().imePadding(),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = indent)) {
                    Row(
                        Modifier.heightIn(min = 56.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Action(R.drawable.ic_arrow_back, "返回", onClick = close)
                        Text(
                            "选择单集",
                            Modifier.weight(1f),
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        TextButton({ chosen.clear() }, enabled = chosen.isNotEmpty()) { Text("清空") }
                    }
                    Text(
                        book.title,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(12.dp))
                    PickerSearch(query, "集数、标题或范围，如 5-12") { query = it.take(120) }
                    data.Content { detail ->
                        val tracks = detail.timeline?.tracks.orEmpty()
                        val filtered = remember(tracks, query) { episodeMatches(tracks, query) }
                        val selectable =
                            remember(filtered, existing) {
                                filtered.filter { it.trackId !in existing }
                            }
                        val all = selectable.isNotEmpty() && selectable.all { it.trackId in chosen }
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Hint(
                                (if (query.isBlank()) "共 " else "找到 ") + filtered.size + " 集",
                                Modifier.weight(1f),
                            )
                            TextButton(
                                {
                                    if (all) selectable.forEach { chosen.remove(it.trackId) }
                                    else selectable.forEach { chosen[it.trackId] = true }
                                },
                                enabled = selectable.isNotEmpty(),
                            ) {
                                Text(if (all) "取消全选" else if (query.isBlank()) "全选" else "全选结果")
                            }
                        }
                        key(query) {
                            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                                if (filtered.isEmpty())
                                    item {
                                        StatusPanel(
                                            if (tracks.isEmpty()) "这张专辑暂无可选音频" else "没有匹配的单集"
                                        )
                                    }
                                items(filtered, key = Track::trackId) { track ->
                                    val saved = track.trackId in existing
                                    val checked = saved || track.trackId in chosen
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .heightIn(min = 56.dp)
                                            .toggleable(
                                                checked,
                                                enabled = !saved,
                                                role = Role.Checkbox,
                                            ) {
                                                if (it) chosen[track.trackId] = true
                                                else chosen.remove(track.trackId)
                                            }
                                            .padding(vertical = 8.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Checkbox(
                                            checked = checked,
                                            onCheckedChange = null,
                                            enabled = !saved,
                                        )
                                        if (
                                            !track.label.isNullOrBlank() &&
                                                track.label != "第${track.ordinal}集"
                                        )
                                            Hint(track.ordinal.toString())
                                        Text(
                                            track.displayTitle,
                                            Modifier.weight(1f),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            color =
                                                if (checked && !saved) colors.primary
                                                else colors.onSurface,
                                        )
                                        Hint(if (saved) "已加入" else clock(track.durationMs))
                                    }
                                }
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            OutlinedButton(
                                { done(emptyList()) },
                                enabled = !wholeAdded,
                                modifier = Modifier.heightIn(min = 49.dp),
                            ) {
                                Text(if (wholeAdded) "已加整本" else "选整本")
                            }
                            ReaderButton(
                                {
                                    done(
                                        tracks.filter {
                                            it.trackId in chosen && it.trackId !in existing
                                        }
                                    )
                                },
                                Modifier.weight(1f).padding(vertical = 10.dp).heightIn(min = 49.dp),
                                enabled = chosen.isNotEmpty(),
                            ) {
                                Text(if (chosen.isEmpty()) "请勾选单集" else "确定 · ${chosen.size} 集")
                            }
                        }
                    }
                }
            }
        }
    }
}
