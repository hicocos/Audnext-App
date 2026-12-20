package com.audnext.reader.feature

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.audnext.reader.domain.*

@Composable
internal fun ListeningScreen(id: String) {
    val r = reader
    val events = pages("intervals", id, identity = ListeningEvent::eventId) { r.api.history(id, it) }
    val details = fetch(id) { r.api.book(id) }
    val devices = fetch(r.id) { r.api.devices().items.associate { it.deviceId to it.name } }
    val history = remember(events.items) { events.items.listeningPeriods() }
    val local = r.recent.firstOrNull { it.bookId == id }
    val item = details.value ?: local?.book()
    var expanded by remember { mutableStateOf<ListeningPeriod?>(null) }
    var remove by remember { mutableStateOf<ListeningEvent?>(null) }
    Column {
        Header("收听明细") {
            Action(Icons.Outlined.Refresh, "刷新收听明细", enabled = !events.busy) { events.refresh() }
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = indent, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "book") {
                if (item != null) BookRow(item, "点击查看书籍详情")
                if (local?.unconfirmed == true) {
                    if (local.branch == null) Hint("本机进度尚无可同步的播放会话。")
                    else RowItem(Icons.Outlined.CloudUpload, "本机还有未同步的记录", "确认上传后会显示在下方") { r.go("sync") }
                }
                Hint("按最近提交时间排列，已合并同一设备的连续片段。")
            }
            items(history, key = { it.latest.eventId }) { period ->
                val latest = period.latest
                val layout = item?.timeline?.takeIf { it.mediaVersionId == period.start.mediaVersionId }
                val device =
                    if (latest.deviceId == r.connection.profile.deviceId) "本机"
                    else devices.value?.get(latest.deviceId)?.takeIf { it.isNotBlank() } ?: "其他设备"
                Paper {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Hint("${instant(latest.occurred)} · $device", maxLines = 2)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                layout?.chapter(period.start.bookMs)?.title
                                    ?: if (item?.timeline != null) "其他音频版本" else "历史片段",
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                            )
                            Hint("${clock(period.start.bookMs)} 至 ${clock(latest.position.bookMs)}")
                        }
                        if (layout != null)
                            FilledTonalIconButton({
                                r.play(id, period.start.bookMs, version = layout.mediaVersionId)
                            }) {
                                Icon(Icons.Rounded.PlayArrow, "从这段开头播放")
                            }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Hint("实际收听 ${clock(period.heardMs)}", Modifier.weight(1f), color = colors.primary)
                        TextButton({ expanded = period }) { Text("${period.intervals.size} 条记录") }
                    }
                }
            }
            item { events.Tail("本书还没有收听明细", "已确认的收听片段会出现在这里。") }
        }
    }
    expanded?.let { period ->
        Sheet("收听片段", { expanded = null }) {
            LazyColumn {
                items(period.intervals, key = { it.eventId }) { event ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("${clock(event.intervalStart.bookMs)} 至 ${clock(event.position.bookMs)}")
                            Hint("${instant(event.occurred)} · 实听 ${clock(event.listenedMs)}")
                        }
                        Action(Icons.Outlined.DeleteOutline, "移除此条明细", muted) { remove = event }
                    }
                }
            }
        }
    }
    remove?.let { event ->
        Confirm(
            "移除单条明细",
            "将从账号中移除 ${clock(event.intervalStart.bookMs)} 至 ${clock(event.position.bookMs)} 的明细。保留统计、书签和续听进度。",
            "移除",
            { remove = null },
        ) {
            r.vm.launch("已移除明细") {
                r.api.hideEvent(id, event.eventId)
                expanded = null
                events.refresh()
            }
        }
    }
}
