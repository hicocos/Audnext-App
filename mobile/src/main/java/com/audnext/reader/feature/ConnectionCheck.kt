@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.R
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import kotlinx.coroutines.*

private enum class Readiness {
    WAITING,
    OK,
    NOTICE,
    ISSUE,
}

private data class CheckLine(val status: Readiness, val detail: String? = null)

internal fun networkStatus(metered: Boolean) = if (metered) "当前使用移动流量" else "当前使用 Wi-Fi"

private suspend fun readStatus(block: suspend () -> CheckLine): CheckLine =
    withTimeoutOrNull(9500L) {
        attempt { block() }.getOrElse { CheckLine(Readiness.ISSUE, it.explain()) }
    } ?: CheckLine(Readiness.ISSUE, "连接超时，请检查当前网络能否访问站点")

/** Read the current site's rules, login and book permissions without reserving media slots. */
@Composable
internal fun ConnectionCheck(bookId: String? = null) {
    val r = reader
    val c = r.connection
    val current = c.profile
    val network by r.connection.network.collectAsStateWithLifecycle()
    val metered by r.vm.connectivity.metered.collectAsStateWithLifecycle()
    val queue by remember(r) { r.vm.dao.pendingCount(r.id) }.collectAsStateWithLifecycle(0)
    val problems by remember(r) { r.vm.dao.problems(r.id) }.collectAsStateWithLifecycle(emptyList())
    val offline = r.availableDownloads.size
    var checking by remember { mutableStateOf(false) }
    var checks by remember(current, network) { mutableStateOf<Map<String, CheckLine>>(emptyMap()) }
    var counter by rememberSaveable { mutableIntStateOf(0) }
    val now = remember(counter, current) { System.currentTimeMillis() }
    val pending = CheckLine(Readiness.WAITING, if (network == null) "等待联网" else "检查中…")
    LaunchedEffect(current, network, counter) {
        checking = network != null
        if (network == null) return@LaunchedEffect
        checks = emptyMap()
        coroutineScope {
            launch {
                val result = readStatus {
                    val site = c.refreshSite()
                    when {
                        site.setupRequired -> CheckLine(Readiness.ISSUE, "站点尚未完成初始化")
                        site.maintenance -> CheckLine(Readiness.NOTICE, "站点维护中，部分操作可能受限")
                        else -> CheckLine(Readiness.OK, "${site.name} · 站点响应正常")
                    }
                }
                checks = checks + ("site" to result)
            }
            launch {
                val result = readStatus {
                    c.refreshAccount()
                    CheckLine(
                        Readiness.OK,
                        "${c.status.value?.username ?: current.username} · 登录有效",
                    )
                }
                checks = checks + ("account" to result)
            }
            launch {
                val result = readStatus {
                    val item =
                        bookId
                            ?: c.reader
                                .books(limit = 1, availability = "available", audio = true)
                                .items
                                .firstOrNull()
                                ?.itemId
                    if (item == null) {
                        CheckLine(Readiness.NOTICE, "书库暂无可用于核对播放权限的音频")
                    } else {
                        val book = c.detail(item)
                        when {
                            book.permissions?.play == true && book.canListen ->
                                CheckLine(Readiness.OK)
                            else ->
                                CheckLine(
                                    Readiness.NOTICE,
                                    "${book.statusText.ifBlank { "《${book.title}》暂不可播放" }}",
                                )
                        }
                    }
                }
                checks = checks + ("player" to result)
            }
        }
        checking = false
    }
    val playCheck = checks["player"] ?: pending
    Column {
        Header("连接检查") {
            Action(R.drawable.ic_refresh, "重新检查", enabled = !checking && network != null) {
                counter++
            }
        }
        LazyColumn(contentPadding = PaddingValues(start = indent, end = indent, bottom = 27.dp)) {
            item {
                Paper(color = colors.primaryContainer) {
                    Text(
                        current.site.name,
                        color = colors.onPrimaryContainer,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.padding(5.dp),
                    )
                    Hint(current.siteUrl, Modifier.padding(5.dp), color = colors.onPrimaryContainer)
                    Hint(
                        if (c.localPaused) "局域网 HTTP 已暂停  ·  $offline 本可离线收听"
                        else if (network == null) "未联网  ·  $offline 本可离线收听"
                        else if (c.localHttp != null) "局域网 HTTP · 未加密"
                        else networkStatus(metered),
                        Modifier.padding(5.dp),
                        color = colors.onPrimaryContainer,
                    )
                }
                Section("登录与浏览")
                Paper {
                    CheckResult("站点连接", checks["site"] ?: pending)
                    CheckResult("当前账号", checks["account"] ?: pending)
                    RowItem(R.drawable.ic_dns, "服务器与账号") { r.go("servers") }
                }
                Section("在线播放")
                Paper {
                    CheckResult("书籍授权", playCheck)
                }
                Section(if (r.showDownloads) "离线与进度" else "进度")
                Paper {
                    if (r.showDownloads)
                        RowItem(
                            R.drawable.ic_offline_pin,
                            if (r.mayDownload) "下载中心" else "本机副本",
                            "$offline 本可用 · ${r.downloads.count { it.needsCheck(now) }} 本许可需留意",
                        ) {
                            r.go("downloads")
                        }
                    RowItem(
                        R.drawable.ic_sync,
                        "进度同步",
                        "$queue 条待传事件 · ${problems.size} 个需处理的分支",
                    ) {
                        r.go("sync")
                    }
                }
            }
        }
    }
}

@Composable
private fun CheckResult(title: String, result: CheckLine) {
    val color =
        when (result.status) {
            Readiness.OK -> colors.primary
            Readiness.ISSUE -> colors.error
            Readiness.NOTICE -> colors.tertiary
            Readiness.WAITING -> muted
        }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 11.dp),
        verticalAlignment = if (result.detail == null) Alignment.CenterVertically else Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ReaderIcon(
            when (result.status) {
                Readiness.OK -> R.drawable.ic_check_circle
                Readiness.NOTICE -> R.drawable.ic_info
                Readiness.ISSUE -> R.drawable.ic_error
                Readiness.WAITING -> R.drawable.ic_hourglass_empty
            },
            if (result.status == Readiness.OK) "通过" else null,
            tint = color,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontWeight = FontWeight.Medium)
            result.detail?.let { Hint(it, color = color) }
        }
    }
}
