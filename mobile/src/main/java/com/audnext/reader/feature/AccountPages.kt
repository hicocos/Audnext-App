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
import androidx.compose.ui.unit.*
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import java.util.TimeZone
import kotlinx.coroutines.*
import kotlinx.serialization.json.JsonObject

@Composable
fun StatisticsScreen() {
    val r = reader
    var period by rememberSaveable { mutableIntStateOf(1) }
    val data = fetch(period) { r.api.listening(listOf(1, 7, 30)[period], TimeZone.getDefault().id) }
    Column {
        Header("听书统计")
        LazyColumn(contentPadding = PaddingValues(horizontal = indent, vertical = 8.dp)) {
            item { ChipLine(listOf("今天", "近 7 天", "近 30 天"), period) { period = it } }
            item {
                data.Content { stats ->
                    Column {
                        Spacer(Modifier.height(15.dp))
                        Paper(color = colors.primaryContainer) {
                            Hint("实际收听时长", color = colors.onPrimaryContainer)
                            Text(
                                clock(stats.totals.listenedMs),
                                fontSize = 34.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.onPrimaryContainer,
                            )
                            Hint(
                                "共 ${stats.totals.books} 本 · 上一周期 ${clock(stats.previous.listenedMs)}",
                                color = colors.onPrimaryContainer,
                            )
                        }
                        Section("收听趋势")
                        val peak = stats.series.maxOfOrNull { it.listenedMs } ?: 1L
                        Row(
                            Modifier.height(136.dp).fillMaxWidth(),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            stats.series.forEach { point ->
                                Box(
                                    Modifier.weight(1f)
                                        .fillMaxHeight(
                                            fraction(point.listenedMs, peak).coerceAtLeast(.025f)
                                        )
                                        .background(
                                            if (point.listenedMs == 0L) colors.outlineVariant
                                            else colors.primary,
                                            round,
                                        )
                                )
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(top = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Hint(stats.series.firstOrNull()?.label.orEmpty())
                            Hint(stats.series.lastOrNull()?.label.orEmpty())
                        }
                        Section("听得最多")
                        if (stats.top.isEmpty()) StatusPanel("还没有收听记录")
                        stats.top.forEach { row ->
                            RowItem(
                                Icons.Outlined.Headphones,
                                row.title,
                                value = clock(row.listenedMs),
                            ) {
                                row.itemId?.let { r.book(it) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PointsScreen() {
    val r = reader
    val wallet = fetch { r.api.wallet() }
    var quote by remember { mutableStateOf<Redeem?>(null) }
    var busy by remember { mutableStateOf(false) }
    var captcha by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun claim(progress: RewardProgress, task: String, proof: JsonObject? = null) {
        if (busy) return
        busy = true
        scope.launch {
            attempt { r.api.claim(Claim(task, progress.day, proof)) }
                .onSuccess {
                    wallet.reload()
                    r.notice("积分领取成功")
                }
                .onFailure {
                    if (task == "checkin" && it is ApiFailure && it.code == "GEETEST_REQUIRED")
                        captcha = true
                    else r.notice(it.explain())
                }
            busy = false
        }
    }
    Column {
        Header("积分与会员")
        Column(
            Modifier.verticalScroll(rememberScrollState())
                .padding(horizontal = indent, vertical = 9.dp)
        ) {
            wallet.Content { w ->
                Paper(color = colors.primaryContainer) {
                    Hint("可用积分", color = colors.onPrimaryContainer)
                    Text(
                        w.balance.toString(),
                        fontSize = 32.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.onPrimaryContainer,
                    )
                    Hint(
                        when (w.membershipStatus) {
                            "permanent" -> "永久有效"
                            "grace" -> "宽限期内"
                            "expired" -> "会员已到期"
                            else -> w.membershipExpiresAt?.let { "有效期至 ${day(it)}" } ?: "有效"
                        },
                        color = colors.onPrimaryContainer,
                    )
                }
                val p = w.progress
                if (p != null) {
                    Section("今日任务")
                    Paper {
                        Text("已连续签到 ${p.streak} 天", fontWeight = FontWeight.Bold)
                        Hint("今天已听 ${clock(p.listenedMs)}，目标 ${w.rewards.listenMinutes} 分钟")
                        ProgressLine(
                            p.listenedMs,
                            w.rewards.listenMinutes * 60000L,
                            Modifier.padding(vertical = 12.dp),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            FilledTonalButton(
                                { claim(p, "checkin") },
                                enabled = !busy && !p.checkedIn && w.rewards.checkinPoints > 0,
                            ) {
                                Text(if (p.checkedIn) "已签到" else "每日签到")
                            }
                            FilledTonalButton(
                                { claim(p, "listening") },
                                enabled =
                                    !busy &&
                                        !p.listeningClaimed &&
                                        w.rewards.listenPoints > 0 &&
                                        p.listenedMs >= w.rewards.listenMinutes * 60000L,
                            ) {
                                Text(if (p.listeningClaimed) "已领取" else "领取听书积分")
                            }
                        }
                    }
                    if (captcha)
                        CaptchaDialog(
                            r.connection.site,
                            r.profile().ca,
                            "checkin",
                            { captcha = false },
                        ) {
                            captcha = false
                            claim(p, "checkin", it)
                        }
                }
                if (w.enabled && w.membershipStatus != "permanent") {
                    Section("积分续期")
                    Hint("每一天 ${w.pointsPerDay} 积分，以下为折后所需积分。")
                    listOf(7, 30, 365).forEach { n ->
                        val cost = w.cost(n)
                        RowItem(Icons.Outlined.EventAvailable, "续期 $n 天", value = "$cost 积分") {
                            if (!busy && w.balance >= cost) quote = Redeem(n, cost)
                            else if (!busy) r.notice("当前积分不足")
                        }
                    }
                }
                if (!w.enabled && p == null) Hint("当前站点暂未提供积分服务", Modifier.padding(top = 16.dp))
            }
        }
    }
    quote?.let { order ->
        Confirm(
            "确认积分续期",
            "将从本账号扣除最多 ${order.maxPoints} 积分，延长 ${order.days} 天会员有效期。",
            "确认续期",
            { quote = null },
        ) {
            busy = true
            scope.launch {
                attempt { r.api.renewMembership(order, newId()) }
                    .onSuccess { r.notice("会员已续期") }
                    .onFailure { r.notice("请核对当前余额和有效期。${it.explain()}") }
                wallet.reload()
                busy = false
            }
        }
    }
}

@Composable
fun FeedbackScreen(source: String = "personal", itemId: String? = null) {
    val r = reader
    val categories = listOf("general", "playback", "metadata", "dispute")
    val names = listOf("一般建议", "播放问题", "书籍资料", "其他异议")
    var category by
        rememberSaveable(source) {
            mutableIntStateOf(
                when (source) {
                    "player" -> 1
                    "detail" -> 2
                    else -> 0
                }
            )
        }
    var attach by rememberSaveable(itemId) { mutableStateOf(itemId != null) }
    var message by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf<Feedback?>(null) }
    var revision by rememberSaveable { mutableIntStateOf(0) }
    val feedback =
        pages("feedback", refresh = revision, identity = Feedback::feedbackId) { cursor ->
            val page = r.api.feedback(after = cursor)
            Page(page, if (page.size == 50) page.last().feedbackId else null)
        }
    val reference =
        fetch(itemId) {
            if (itemId == null) return@fetch null
            val live = r.controls.state.value
            live.book?.takeIf { live.owner == r.id && it.itemId == itemId }
                ?: r.local(itemId)?.takeIf { it.valid() }?.book()
                ?: r.api.book(itemId)
        }
    val book = reference.value
    val scope = rememberCoroutineScope()
    Column {
        Header("意见反馈")
        LazyColumn(contentPadding = PaddingValues(horizontal = indent, vertical = 6.dp)) {
            item {
                Hint("请勿填写密码或验证码。")
                Spacer(Modifier.height(10.dp))
                ChipLine(names, category) { category = it }
                if (book != null)
                    SwitchRow(
                        "附上《${book.title}》",
                        attach,
                        if (book.mediaVersionId != null) "附书目编号及音频版本" else "附书目编号",
                    ) {
                        attach = it
                    }
                else if (itemId != null && reference.error != null) Hint("暂时无法读取书籍，可直接提交文字反馈。")
                OutlinedTextField(
                    message,
                    { message = it.take(2000) },
                    Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    enabled = !busy,
                    label = { Text("描述问题或建议") },
                    minLines = 4,
                    maxLines = 8,
                    shape = round,
                    supportingText = { Text("${message.length} / 2000") },
                )
                ReaderButton(
                    {
                        val body =
                            buildMap<String, String> {
                                put("message", message.trim())
                                put("category", categories[category])
                                if (attach && book != null) {
                                    put("source", source)
                                    put("item_id", book.itemId)
                                    book.mediaVersionId?.let { put("media_version_id", it) }
                                } else put("source", "personal")
                            }
                        busy = true
                        scope.launch {
                            attempt { r.api.sendFeedback(body) }
                                .onSuccess {
                                    message = ""
                                    revision++
                                    r.notice("反馈已提交")
                                }
                                .onFailure { r.notice(it.explain()) }
                            busy = false
                        }
                    },
                    enabled = message.isNotBlank() && !busy && !reference.busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (busy) "正在提交…" else "提交反馈")
                }
                Section("最近反馈", "刷新") { revision++ }
            }
            items(feedback.items, key = { it.feedbackId }) { entry ->
                val label = names.getOrNull(categories.indexOf(entry.category)) ?: names.first()
                val status =
                    when (entry.status) {
                        "resolved" -> "已处理"
                        "working" -> "处理中"
                        else -> "待处理"
                    }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Hint("${day(entry.createdAt)} · $label · $status", Modifier.weight(1f))
                    if (entry.revision != null)
                        Action(Icons.Outlined.DeleteOutline, "从我的反馈移除", muted) { remove = entry }
                }
                Text(entry.message, Modifier.padding(vertical = 8.dp))
                entry.reply?.let { Hint("管理员回复　$it", color = colors.primary) }
                entry.itemId?.let { id -> TextButton({ r.book(id) }) { Text("查看相关书目") } }
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
            }
            item { feedback.Tail("暂无反馈") }
        }
    }
    remove?.let { entry ->
        Confirm("从我的反馈移除", "收到新回复后将重新显示。", "移除", { remove = null }) {
            r.vm.launch("已移除反馈") {
                try {
                    r.api.hideFeedback(entry.feedbackId, requireNotNull(entry.revision))
                } finally {
                    revision++
                }
            }
        }
    }
}
