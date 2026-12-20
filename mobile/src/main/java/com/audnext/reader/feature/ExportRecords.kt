@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import android.content.ContentResolver
import android.net.Uri
import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import java.time.LocalDate
import kotlinx.coroutines.*

internal class RecordExportSession : ViewModel() {
    var status by mutableStateOf<ExportStatus?>(null)
    var pending by mutableStateOf<PersonalRecords?>(null)
    var busy by mutableStateOf<String?>(null)
    var problem by mutableStateOf<String?>(null)
    var written by mutableStateOf<String?>(null)
    var receipt by mutableStateOf<String?>(null)
    var choosing by mutableStateOf(false)

    private fun run(label: String, block: suspend () -> Unit) {
        if (busy != null) return
        busy = label
        problem = null
        viewModelScope.launch {
            try {
                attempt { block() }.onFailure { problem = it.explain() }
            } finally {
                busy = null
            }
        }
    }

    fun refresh(c: Connection, create: Boolean = false, next: ExportStatus? = null) {
        if (choosing || pending != null) return
        run(if (create || next != null) "正在创建导出任务" else "检查导出状态") {
            val job =
                when {
                    next != null -> {
                        check(next.hasMore)
                        c.reader.nextRecordExport(next.requireReady(), c.site).exportId
                    }
                    create -> c.reader.requestRecordExport(c.site).exportId
                    else -> null
                }
            var result = c.reader.recordExport()
            if (job != null && result.exportId != job) {
                delay(650)
                result = c.reader.recordExport()
                check(result.exportId == job) { "导出任务已更新，请刷新查看最新一卷" }
            }
            status = result
            // A short foreground wait for a server job. Leaving the page cancels the wait only.
            if (result.state == "queued") {
                busy = "服务器正在准备记录"
                for (wait in listOf(1500L, 2500L, 4000L, 5000L)) {
                    delay(wait)
                    status = c.reader.recordExport()
                    if (status?.state != "queued") break
                }
            }
        }
    }

    fun fetch(c: Connection, vm: ReaderModel, record: ExportStatus) {
        if (choosing || pending != null) return
        run("正在读取并核对第 ${record.pageNumber} 卷") {
            val volume = c.personalRecords(record)
            if (vm.accounts.current.value !== c) {
                volume.discard()
                error("账号已切换，请重新打开")
            }
            pending = volume
        }
    }

    fun abandon() {
        pending?.discard()
        pending = null
        choosing = false
    }

    fun save(c: Connection, vm: ReaderModel, resolver: ContentResolver, uri: Uri?) {
        val volume = pending
        if (uri == null || volume == null) {
            abandon()
            if (uri != null) problem = "文件选择期间导出已失效，请重新下载"
            return
        }
        run("正在保存记录") {
            try {
                withContext(Dispatchers.IO) {
                    check(c.id == volume.owner && c === vm.accounts.current.value) { "已切换账号，请重新选择" }
                    require(uri.scheme == "content")
                    resolver.openOutputStream(uri, "wt")?.use { it.write(volume.data) }
                        ?: error("无法写入所选位置")
                }
                written = volume.job
                receipt =
                    "已保存第 ${volume.page} 卷 · ${sizeText(volume.data.size.toLong())}\n${volume.progress} 条进度 · ${volume.bookmarks} 枚书签 · ${volume.history} 条收听历史"
            } finally {
                abandon()
            }
        }
    }

    override fun onCleared() {
        if (busy == null) abandon()
    }
}

@Composable
internal fun ExportRecords() {
    val r = reader
    val connection = r.connection
    val session = viewModel<RecordExportSession>()
    val resolver = LocalContext.current.contentResolver
    val status = session.status
    val file = session.pending
    val idle = session.busy == null && file == null
    var confirm by remember { mutableStateOf(false) }
    val picker =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/json")
        ) { uri ->
            session.save(connection, r.vm, resolver, uri)
        }
    LaunchedEffect(connection) { if (session.status == null) session.refresh(connection) }
    LaunchedEffect(file) {
        if (file != null && !session.choosing) {
            session.choosing = true
            runCatching { picker.launch("Audnext-账号记录-${LocalDate.now()}-${file.page}.json") }
                .onFailure {
                    session.abandon()
                    session.problem = "没有可用的文件选择器"
                }
        }
    }
    val writing = file != null && session.busy != null
    BackHandler(enabled = writing) {}
    Column(Modifier.fillMaxSize()) {
        Header("导出个人记录", back = !writing) {
            Action(Icons.Outlined.Refresh, "刷新导出状态", enabled = idle) { session.refresh(connection) }
        }
        Column(
            Modifier.verticalScroll(rememberScrollState())
                .padding(horizontal = indent, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Paper(color = colors.primaryContainer) {
                Icon(
                    Icons.Outlined.CloudDownload,
                    null,
                    Modifier.size(32.dp),
                    tint = colors.primary,
                )
                Text(
                    r.account?.username ?: connection.profile.username,
                    Modifier.padding(vertical = 8.dp),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.onPrimaryContainer,
                )
                Hint("从「${r.site.name}」导出本账号已同步的进度、书签与收听历史。", color = colors.onPrimaryContainer)
            }
            session.receipt?.let { Hint(it, color = colors.primary) }
            if (status != null)
                Paper {
                    val page = status.pageNumber
                    Text(
                        when (status.state) {
                            "none" -> "还没有有效的导出"
                            "queued" -> "第 $page 卷正在排队"
                            "ready" -> "第 $page 卷可以保存"
                            else -> "这次导出未能完成"
                        },
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                    )
                    if (status.expiresAt != null)
                        Hint("有效至 ${instant(status.expiresAt)}", Modifier.padding(top = 6.dp))
                    if (status.state == "ready")
                        Hint(
                            if (status.hasMore) "还有下一卷，请先保存本卷。" else "这是本次导出的最后一卷。",
                            Modifier.padding(top = 6.dp),
                        )
                    if (status.state == "queued")
                        Hint("可以离开页面，稍后回来刷新状态。", Modifier.padding(top = 6.dp))
                    if (status.state == "failed") Hint("记录超过站点导出限制，请联系管理员。", color = colors.error)
                }
            session.busy?.let {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Hint(it)
            }
            session.problem?.let { Hint(it, color = colors.error) }
            when (status?.state) {
                "none" ->
                    ReaderButton(
                        { session.refresh(connection, create = true) },
                        Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        enabled = idle,
                    ) {
                        Text("申请导出")
                    }
                "ready" -> {
                    val saved = status.exportId == session.written
                    ReaderButton(
                        { session.fetch(connection, r.vm, status) },
                        Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        enabled = idle,
                    ) {
                        Text(
                            if (saved) "再次保存第 ${status.pageNumber} 卷"
                            else "保存第 ${status.pageNumber} 卷"
                        )
                    }
                    if (status.hasMore)
                        OutlinedButton(
                            {
                                if (saved) session.refresh(connection, next = status)
                                else confirm = true
                            },
                            Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            enabled = idle,
                        ) {
                            Text("生成下一卷")
                        }
                }
                else ->
                    if (idle)
                        OutlinedButton({ session.refresh(connection) }, Modifier.fillMaxWidth()) {
                            Text("刷新状态")
                        }
            }
            Hint("文件可能包含明文笔记，请妥善保管。")
            Hint("仅导出已同步的记录。")
            RowItem(Icons.Outlined.Sync, "查看同步状态") { if (idle) r.go("sync") }
        }
    }
    if (confirm && status != null)
        Confirm("已保存本卷？", "站点只保留最近两卷，请先保存。", "已保存，继续", { confirm = false }) {
            session.refresh(connection, next = status)
        }
}
