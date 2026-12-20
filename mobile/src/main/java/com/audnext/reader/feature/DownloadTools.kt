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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.map

private const val EXPIRY_WARNING = 3L * 24 * 60 * 60 * 1000

internal fun DownloadRow.needsCheck(now: Long) =
    status == DownloadRow.READY && (!valid(now) || validUntil - now <= EXPIRY_WARNING)

internal val downloadOrder =
    linkedMapOf(
        "new" to "最近添加",
        "size" to "占用空间",
        "expiry" to "即将到期",
        "name" to "书名",
    )

internal fun sortedDownloads(rows: List<DownloadRow>, rule: String) =
    when (rule) {
        "size" -> rows.sortedByDescending { it.bytes }
        "expiry" ->
            rows.sortedBy { if (it.status == DownloadRow.READY) it.validUntil else Long.MAX_VALUE }
        "name" -> {
            val titles = rows.associate { it.bookId to it.book().title }
            rows.sortedWith { a, b ->
                AudioFileOrder.compare(titles.getValue(a.bookId), titles.getValue(b.bookId))
            }
        }
        else -> rows.sortedByDescending { it.addedAt }
    }

@Composable
internal fun DownloadToolbar(now: Long, network: Boolean) {
    val r = reader
    val rows = r.downloads
    var sorting by rememberSaveable { mutableStateOf(false) }
    var action by rememberSaveable { mutableStateOf("") }
    val expiring = rows.count { it.needsCheck(now) }
    val ready = rows.count { it.status == DownloadRow.READY }
    val batch = viewModel<DownloadBatch>(key = "download-tools-${r.id}") { DownloadBatch() }
    Column {
        if (expiring > 0) {
            RowItem(
                Icons.Outlined.AccessTime,
                "$expiring 本书的离线许可即将或已经到期",
                if (network) "联网复核，不会重新下载音频" else "请联网后复核许可",
            ) {
                action = "check"
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ sorting = true }, contentPadding = PaddingValues(horizontal = 5.dp)) {
                Icon(Icons.AutoMirrored.Outlined.Sort, null, Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text(downloadOrder[r.prefs.downloadSort] ?: "排序")
            }
            Spacer(Modifier.weight(1f))
            if (batch.active || batch.result != null) {
                TextButton({ action = batch.kind }) { Text(if (batch.active) "查看进度" else "查看结果") }
            } else {
                if (ready > 0) TextButton({ action = "check" }) { Text("复核许可") }
                TextButton({ action = "remove" }) { Text("整理空间") }
            }
        }
    }
    if (sorting)
        Sheet("下载排序", { sorting = false }) {
            downloadOrder.forEach { (key, label) ->
                RowItem(
                    if (r.prefs.downloadSort == key) Icons.Rounded.CheckCircle
                    else Icons.Outlined.RadioButtonUnchecked,
                    label,
                ) {
                    r.preferences { it.copy(downloadSort = key) }
                    sorting = false
                }
            }
        }
    if (action.isNotEmpty())
        DownloadBatchSheet(action, now, network, batch) {
            action = ""
            if (!batch.active) batch.reset()
        }
}

internal class DownloadBatch : ViewModel() {
    var kind by mutableStateOf("")
    var active by mutableStateOf(false)
    var done by mutableIntStateOf(0)
    var total by mutableIntStateOf(0)
    var result by mutableStateOf<String?>(null)
    var problems by mutableStateOf<List<String>>(emptyList())
    var stopRequested by mutableStateOf(false)

    fun reset() {
        if (active) return
        stopRequested = false
        result = null
        done = 0
        total = 0
        problems = emptyList()
    }

    fun run(vm: ReaderModel, connection: Connection, operation: String, rows: List<DownloadRow>) {
        if (active || rows.isEmpty()) return
        reset()
        kind = operation
        total = rows.size
        active = true
        viewModelScope.launch {
            var bytes = 0L
            var count = 0
            val failures = mutableListOf<String>()
            try {
                for (row in rows) {
                    ensureActive()
                    if (stopRequested || vm.accounts.current.value !== connection) break
                    attempt {
                        if (operation == "check") {
                            val next =
                                withTimeoutOrNull(12_000L) {
                                    vm.downloads.refreshLicense(connection, row)
                                } ?: error("复核超时，原许可未延长")
                            check(next.valid()) { "当前许可不可用" }
                        } else {
                            val current =
                                vm.dao.download(connection.id, row.bookId) ?: error("下载已移除")
                            check(
                                current.version == row.version && current.addedAt == row.addedAt
                            ) {
                                "下载记录已变化，已跳过"
                            }
                            check(
                                current.status !in setOf(DownloadRow.RUNNING, DownloadRow.QUEUED)
                            ) {
                                "正在下载，已跳过"
                            }
                            check(vm.controls.state.value.itemId != row.bookId) { "正在收听，已跳过" }
                            vm.downloads.remove(connection, current)
                            bytes += current.bytes
                        }
                        count++
                    }
                        .onFailure { failures += "${row.book().title}  ·  ${it.explain()}" }
                    done++
                }
                problems = failures
                val missing = total - done
                result =
                    (if (operation == "check") "$count 本许可可用"
                    else "已移除 $count 本，约 ${sizeText(bytes)}") +
                        (if (missing > 0) "，$missing 本未处理" else "") +
                        (if (failures.isEmpty()) "" else "，${failures.size} 本需处理")
                if (vm.accounts.current.value === connection) vm.notice(requireNotNull(result))
            } finally {
                active = false
            }
        }
    }
}

@Composable
private fun DownloadBatchSheet(
    kind: String,
    now: Long,
    network: Boolean,
    work: DownloadBatch,
    close: () -> Unit,
) {
    val r = reader
    val verify = kind == "check"
    val playback = r.controls.state.collectAsStateWithLifecycle()
    val playing by remember(playback) { derivedStateOf { playback.value.itemId } }
    val candidates =
        remember(r.downloads, verify, playing) {
            val valid =
                r.downloads.filter { row ->
                    if (verify) row.status == DownloadRow.READY
                    else
                        row.bookId != playing &&
                            row.status !in setOf(DownloadRow.RUNNING, DownloadRow.QUEUED)
                }
            sortedDownloads(valid, if (verify) "expiry" else "size")
        }
    var selected by
        remember(kind) {
            mutableStateOf(
                if (verify) candidates.filter { it.needsCheck(now) }.map { it.bookId }.toSet()
                else emptySet()
            )
        }
    var confirm by remember { mutableStateOf<List<DownloadRow>?>(null) }
    val chosen = candidates.filter { it.bookId in selected }
    Sheet(if (verify) "复核离线许可" else "整理下载空间", close) {
        if (work.active) {
            Text(if (verify) "正在向服务器复核" else "正在移除本机下载", fontWeight = FontWeight.Bold)
            LinearProgressIndicator(
                progress = { work.done.toFloat() / work.total },
                modifier = Modifier.fillMaxWidth().padding(vertical = 15.dp),
            )
            Hint("${work.done} / ${work.total} 本")
            TextButton({ work.stopRequested = true }, enabled = !work.stopRequested) {
                Text(if (work.stopRequested) "将在当前书籍处理完后停止" else "停止后续处理")
            }
        } else if (work.result != null) {
            Text(work.result.orEmpty(), fontWeight = FontWeight.Bold)
            if (work.problems.isNotEmpty())
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(work.problems) {
                        Hint(it, Modifier.padding(vertical = 9.dp), color = colors.error)
                    }
                }
            ReaderButton(close, Modifier.fillMaxWidth().padding(vertical = 12.dp)) { Text("完成") }
        } else if (candidates.isEmpty()) {
            StatusPanel(
                if (verify) "暂无已下载的书籍" else "没有可整理的书籍",
                if (verify) null else "会自动跳过当前播放和下载中的书。",
            )
        } else {
            Hint(
                if (!verify) "排除播放和下载中的书，保留收听记录。"
                else if (network) "已选中过期和 3 天内到期的书。" else "需要联网复核。离线时，原许可在到期前仍然有效。"
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "已选 ${chosen.size} 本  ·  ${sizeText(chosen.sumOf { it.bytes })}",
                    Modifier.weight(1f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                val all = chosen.size == candidates.size
                TextButton({
                    selected = if (all) emptySet() else candidates.map { it.bookId }.toSet()
                }) {
                    Text(if (all) "取消全选" else "全选")
                }
            }
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(candidates, key = { it.bookId }) { row ->
                    val isSelected = row.bookId in selected
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable {
                                selected =
                                    if (isSelected) selected - row.bookId else selected + row.bookId
                            }
                            .padding(vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(isSelected, null)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(row.book().title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Hint(
                                when {
                                    row.status != DownloadRow.READY -> "未完成或需处理"
                                    !row.valid(now) -> "许可已过期或本机时间异常"
                                    else -> "有效至 ${day(row.validUntil)}"
                                }
                            )
                        }
                        Hint(sizeText(row.bytes))
                    }
                }
            }
            ReaderButton(
                {
                    if (verify) work.run(r.vm, r.connection, kind, chosen) else confirm = chosen
                },
                Modifier.fillMaxWidth().padding(vertical = 11.dp),
                enabled = chosen.isNotEmpty() && (!verify || network),
            ) {
                Text(if (verify) "联网复核" else "移除所选下载")
            }
        }
    }
    confirm?.let { rows ->
        Confirm(
            "移除 ${rows.size} 本下载",
            "将移除已下载的站点音频，预计释放 ${sizeText(rows.sumOf { it.bytes })}。书库原件、书签和进度会保留。",
            "移除",
            { confirm = null },
        ) {
            work.run(r.vm, r.connection, kind, rows)
        }
    }
}
