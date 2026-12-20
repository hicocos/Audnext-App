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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import kotlinx.coroutines.*

@Composable
fun SyncScreen() {
    val r = reader
    val engine = r.vm.sync
    val status by engine.status.collectAsStateWithLifecycle()
    val pending by remember(r) { r.vm.dao.pendingCount(r.id) }.collectAsStateWithLifecycle(0)
    val marks by remember(r) { r.vm.dao.queuedMarks(r.id) }.collectAsStateWithLifecycle(emptyList())
    val finishes by
        remember(r) { r.vm.dao.pendingFinishes(r.id) }.collectAsStateWithLifecycle(emptyList())
    val rows by remember(r) { r.vm.dao.problems(r.id) }.collectAsStateWithLifecycle(emptyList())
    val conflicts =
        pages(
            "conflicts",
            refresh = r.changes.sync to rows.mapNotNull { it.conflict },
            identity = Conflict::conflictId,
        ) { cursor ->
            r.api.conflicts(cursor = cursor)
        }
    var selected by remember { mutableStateOf<Conflict?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val current = status.takeIf { it.owner == r.id }
    Column {
        Header("进度同步")
        LazyColumn(
            contentPadding = PaddingValues(start = indent, end = indent, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Paper(color = colors.secondaryContainer) {
                    Text(
                        if (pending == 0) "本机没有待上传事件" else "$pending 条记录等待同步",
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.onSecondaryContainer,
                    )
                    Spacer(Modifier.height(7.dp))
                    Hint(
                        current?.message ?: "联网后自动同步。",
                        color = colors.onSecondaryContainer,
                    )
                    current?.lastSuccess?.let { time ->
                        val label = instant(java.time.Instant.ofEpochMilli(time).toString())
                        Hint(
                            "上次同步检查 $label",
                            Modifier.padding(vertical = 4.dp),
                            color = colors.onSecondaryContainer,
                        )
                    }
                    ReaderButton(
                        {
                            r.vm.launch {
                                if (!engine.flush(r.connection)) engine.schedule(r.id)
                                r.changes.sync++
                                r.changes.listening++
                            }
                        },
                        enabled = current?.busy != true,
                    ) {
                        Text(if (current?.busy == true) "同步中…" else "立即同步")
                    }
                }
            }
            if (finishes.isNotEmpty()) {
                item { Section("待确认听完 · ${finishes.size} 本") }
                items(finishes, key = { it.commandId }) { pendingBook ->
                    val title =
                        r.recent.find { it.bookId == pendingBook.bookId }?.book()?.title ?: "查看这本书"
                    Paper {
                        RowItem(
                            Icons.Outlined.CheckCircle,
                            title,
                            if (pendingBook.error == null) "进度同步到结尾后会自动标记。"
                            else "账号状态或权限有变化，请在详情页重新确认。",
                        ) {
                            r.book(pendingBook.bookId)
                        }
                        if (pendingBook.error != null)
                            TextButton({
                                r.vm.launch("已保留服务器状态") {
                                    r.vm.dao.removeFinish(
                                        r.id,
                                        pendingBook.bookId,
                                        pendingBook.commandId,
                                    )
                                }
                            }) {
                                Text("保留服务器状态")
                            }
                    }
                }
            }
            if (marks.isNotEmpty()) {
                item { Section("待同步书签 · ${marks.size}") }
                items(marks.filter { it.error != null }) { mark ->
                    Paper {
                        Text(mark.note ?: "删除书签", fontWeight = FontWeight.Medium)
                        Hint("${clock(mark.bookMs)} · 服务端未确认，请核实书目权限和其他设备的修改。")
                        ResolveMark(mark)
                    }
                }
            }
            if (rows.any { it.error != null }) {
                item { Section("待处理记录") }
                items(rows.filter { it.error != null }) { row ->
                    Paper {
                        Text(
                            r.recent.find { it.bookId == row.bookId }?.book()?.title ?: "历史记录",
                            fontWeight = FontWeight.SemiBold,
                        )
                        Hint(
                            when (row.error) {
                                "SYNC_WINDOW_EXPIRED" -> "此分支的补传期限已过，记录保留在本机。"
                                "SYNC_RECEIPT_EXPIRED" -> "回执已归档，记录保留在本机。"
                                "RECEIPT_MISMATCH" -> "收到的回执与原批次不一致，请联系管理员。"
                                else -> "同步未完成（${row.error}），可在恢复权限或网络后重试。"
                            }
                        )
                    }
                }
            }
            item { Section("进度冲突") }
            items(conflicts.items, key = { it.conflictId }) { item ->
                val book = fetch(item.itemId) { r.api.book(item.itemId) }
                val layout = book.value?.timeline
                Paper {
                    Text(
                        book.value?.title
                            ?: r.recent.find { it.bookId == item.itemId }?.book()?.title
                            ?: "请选择续听位置",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Hint("选择后会保留两端的收听历史。", Modifier.padding(vertical = 7.dp))
                    val mine = rows.any { it.branch == item.branchId }
                    Choice(if (mine) "本机" else "另一台设备", item.branchPosition, layout)
                    Choice("服务器最新进度", item.current.position, layout)
                    if (item.currentMediaVersionId == null) Hint("当前版本暂不可用，媒体就绪后可继续处理。")
                    else
                        FilledTonalButton({ selected = item }, Modifier.fillMaxWidth()) {
                            Text("选择续听位置")
                        }
                }
            }
            item { conflicts.Tail("当前没有进度冲突") }
        }
    }
    selected?.let { choice ->
        val data = fetch(choice.conflictId) { r.api.book(choice.itemId) }
        val layout = data.value?.timeline
        val mine = rows.any { it.branch == choice.branchId }
        var target by remember { mutableStateOf("current") }
        var offset by remember { mutableStateOf(clock(choice.current.position?.bookMs ?: 0L)) }
        val time = parseClock(offset)
        val custom = target == "position"
        val valid = !custom || (time != null && layout != null && time <= layout.durationMs)
        Sheet("从哪里继续听？", { if (!saving) selected = null }) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                listOf(
                        "current" to "服务器进度  ${clock(choice.current.position?.bookMs ?: 0)}",
                        "branch" to
                            (if (mine) "本机进度" else "另一台设备") +
                                "  ${clock(choice.branchPosition.bookMs)}",
                        "position" to "指定整书时间",
                    )
                    .forEach { (key, title) ->
                        val enabled =
                            key != "branch" ||
                                choice.branchPosition.mediaVersionId == choice.currentMediaVersionId
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = enabled) { target = key },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(key == target, { target = key }, enabled = enabled)
                            Text(title, color = if (enabled) colors.onSurface else muted)
                        }
                    }
                if (custom) {
                    OutlinedTextField(
                        offset,
                        { offset = it },
                        label = { Text("时:分:秒 或 分:秒") },
                        singleLine = true,
                        isError = !valid,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Hint("全书时长 ${clock(layout?.durationMs ?: 0L)}")
                }
                val playing by r.controls.state.collectAsStateWithLifecycle()
                val stopSession = playing.itemId == choice.itemId && target != "branch"
                if (stopSession) Hint("将停止播放并保存所选位置。")
                ReaderButton(
                    {
                        saving = true
                        scope.launch {
                            attempt {
                                engine.resolve(
                                    r.connection,
                                    choice,
                                    target,
                                    if (custom) layout?.position(requireNotNull(time)) else null,
                                )
                            }
                                .onSuccess {
                                    if (
                                        stopSession &&
                                            r.controls.state.value.itemId == choice.itemId
                                    )
                                        r.controls.stopAndWait()
                                    r.changes.listening++
                                    r.notice("续听位置已更新")
                                }
                                .onFailure { r.notice(it.explain()) }
                            saving = false
                            selected = null
                            r.changes.sync++
                        }
                    },
                    Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    enabled = !saving && valid,
                ) {
                    Text(if (saving) "正在保存…" else "确认选择")
                }
            }
        }
    }
}

internal fun parseClock(raw: String): Long? {
    val fields = raw.trim().replace('：', ':').split(':').map { it.toLongOrNull() ?: return null }
    if (
        fields.size !in 1..3 ||
            fields.first() !in 0..1_000_000L ||
            fields.drop(1).any { it !in 0L..59L }
    )
        return null
    return fields.fold(0L) { acc, field -> acc * 60 + field } * 1000
}

@Composable
private fun Choice(label: String, at: Position?, layout: Timeline?) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, fontWeight = FontWeight.Medium)
            if (at != null && layout != null && at.mediaVersionId == layout.mediaVersionId) {
                Hint(layout.chapter(at.bookMs).title, maxLines = 2)
            }
        }
        Text(clock(at?.bookMs ?: 0L), color = colors.primary, fontWeight = FontWeight.SemiBold)
    }
}
