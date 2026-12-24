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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.audnext.reader.R
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

private val actions =
    mapOf(
        "signed_in" to "登录成功",
        "signed_out" to "退出登录",
        "password_changed" to "修改密码",
        "device_revoked" to "撤销设备",
        "other_devices_revoked" to "撤销其他设备",
        "password_reset_issued" to "签发恢复码",
        "account_joined" to "新账号注册",
        "account_created" to "创建账号",
        "email_verified" to "验证邮箱",
        "email_removed" to "移除邮箱",
        "email_challenge" to "申请邮箱验证",
        "membership_renewed_with_points" to "积分续期",
        "membership_reward_claimed" to "领取积分奖励",
        "membership_extended_by_administrator" to "管理员延期",
        "membership_points_adjusted" to "调整积分",
        "telegram_bound" to "绑定 Telegram",
        "telegram_unbound" to "解除 Telegram 绑定",
        "administrator_revoked_devices" to "管理员撤销设备",
        "download_group_changed" to "调整下载组",
        "library_grant_changed" to "书库权限更新",
    )

internal fun instant(value: String): String = runCatching {
    Instant.parse(value)
        .atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
}
    .getOrDefault(value.take(10))

@Composable
fun SecurityScreen() {
    val r = reader
    var form by remember { mutableStateOf("") }
    var updated by rememberSaveable { mutableIntStateOf(0) }
    val events =
        pages("events", refresh = updated, identity = SecurityEvent::eventId) { cursor ->
            val items = r.api.security(cursor?.toLongOrNull())
            Page(items, if (items.size >= 50) items.last().eventId.toString() else null)
        }
    Column {
        Header("账号安全")
        LazyColumn(contentPadding = PaddingValues(horizontal = indent, vertical = 6.dp)) {
            item {
                Paper {
                    RowItem(R.drawable.ic_lock, "修改密码") { form = "password" }
                    RowItem(R.drawable.ic_mail, "绑定邮箱与邮件提醒") { r.go("email") }
                    if (!r.site.telegramBot.isNullOrBlank())
                        RowItem(
                            R.drawable.ic_notifications_active,
                            "Telegram 到期提醒",
                        ) {
                            form = "telegram"
                        }
                    RowItem(R.drawable.ic_download, "导出个人记录", "服务器上的进度、书签和收听历史") {
                        r.go("records")
                    }
                    RowItem(R.drawable.ic_devices, "管理登录设备") { r.go("devices") }
                    RowItem(R.drawable.ic_logout, "退出其他设备", colored = true) {
                        form = "others"
                    }
                }
                Section("安全记录", "刷新") { updated++ }
            }
            items(events.items, key = { it.eventId }) { entry ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        actions[entry.action] ?: entry.action,
                        Modifier.weight(1f),
                        fontSize = 15.sp,
                    )
                    Hint(instant(entry.occurredAt))
                }
                HorizontalDivider(color = colors.outlineVariant)
            }
            item { events.Tail("没有安全记录") }
        }
    }
    if (form == "telegram") TelegramReminder { form = "" }
    if (form == "others")
        Confirm(
            "退出其他设备",
            "其他设备将退出并停止播放。",
            "确认退出",
            { form = "" },
        ) {
            r.vm.launch("其他设备已退出") {
                r.api.logoutOthers()
                updated++
            }
        }
    if (form == "password") ChangePassword { form = "" }
}

@Composable
private fun ChangePassword(close: () -> Unit) {
    val r = reader
    val scope = rememberCoroutineScope()
    var old by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Sheet("修改密码", { if (!busy) close() }) {
        Column(Modifier.verticalScroll(rememberScrollState()).imePadding()) {
            Hint("新密码至少 12 个字符。修改后需使用新密码重新登录。")
            FormInput(old, "当前密码", true, enabled = !busy) { old = it }
            FormInput(next, "新密码", true, enabled = !busy) { next = it }
            FormInput(confirm, "确认新密码", true, enabled = !busy) { confirm = it }
            error?.let { Hint(it, color = colors.error) }
            ReaderButton(
                {
                    when {
                        next.codePointCount(0, next.length) < 12 -> error = "新密码长度不足"
                        next != confirm -> error = "两次输入的新密码不一致"
                        next == old -> error = "请使用与当前密码不同的新密码"
                        else -> {
                            busy = true
                            scope.launch {
                                attempt {
                                    r.controls.stopAndWait()
                                    r.api.changePassword(
                                        mapOf("current_password" to old, "new_password" to next)
                                    )
                                    r.vm.accounts.invalidate(r.connection)
                                    r.notice("密码已更新，请重新登录")
                                }
                                    .onFailure { error = it.explain() }
                                busy = false
                            }
                        }
                    }
                },
                Modifier.fillMaxWidth().padding(top = 12.dp),
                enabled = !busy && old.isNotEmpty() && confirm.isNotEmpty(),
            ) {
                Text("保存新密码")
            }
        }
    }
}

@Composable
fun EmailScreen() {
    val r = reader
    val state = fetch { r.api.email() }
    var email by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun update(message: String, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            attempt { action() }
                .onFailure { r.notice(it.explain()) }
                .onSuccess {
                    code = ""
                    state.reload()
                    r.notice(message)
                }
            busy = false
        }
    }
    Column {
        Header("邮箱与提醒")
        state.Content { data ->
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = indent)) {
                Paper {
                    Text(data.email ?: "当前未绑定邮箱", fontWeight = FontWeight.Medium)
                    if (!data.deliveryAvailable) Hint("站点暂时无法发送验证邮件，请联系管理员。")
                    val address = data.email
                    if (address != null) {
                        SwitchRow("接收邮件提醒", data.enabled) { enabled ->
                            update("邮件偏好已更新") {
                                r.api.email(
                                    buildJsonObject {
                                        put("email", address)
                                        put("enabled", enabled)
                                    }
                                )
                            }
                        }
                    }
                }
                if (data.pendingEmail != null) {
                    Section("待验证邮箱")
                    Text(data.pendingEmail)
                    EmailCode(code, !busy) { code = it }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ReaderButton(
                            { update("邮箱验证成功") { r.api.verifyEmail(mapOf("code" to code)) } },
                            enabled = !busy && code.length == 6,
                        ) {
                            Text("验证")
                        }
                        TextButton(
                            { update("验证码已发送") { r.api.resendEmail() } },
                            enabled = !busy && data.deliveryAvailable,
                        ) {
                            Text("重新发送验证码")
                        }
                    }
                }
                Section(if (data.email == null) "绑定新邮箱" else "更换邮箱")
                FormInput(
                    email,
                    "邮箱地址",
                    kind = KeyboardType.Email,
                    maxLength = 254,
                    enabled = !busy,
                ) {
                    email = it
                }
                ReaderButton(
                    {
                        update("请查收验证码") {
                            r.api.email(
                                buildJsonObject {
                                    put("email", email.trim())
                                    put("enabled", true)
                                }
                            )
                            email = ""
                        }
                    },
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    enabled = !busy && email.contains('@') && data.deliveryAvailable,
                ) {
                    Text("发送验证码")
                }
                if (data.email != null || data.pendingEmail != null)
                    TextButton({ remove = true }, enabled = !busy) {
                        Text("移除绑定与待验证邮箱", color = colors.error)
                    }
            }
        }
    }
    if (remove)
        Confirm("移除邮箱", "移除后将不再收到邮件提醒。", "移除", { remove = false }) {
            update("已移除邮箱") {
                r.api.email(
                    buildJsonObject {
                        put("email", JsonNull)
                        put("enabled", false)
                    }
                )
            }
        }
}

// Refresh only the visible destination. No background service, system
// notification permission or persistent copy of the message body is needed.
@Composable
internal fun RefreshInbox() {
    val r = reader
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, r, r.site.siteMessages) {
        if (r.site.siteMessages) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (isActive) {
                    delay(90_000)
                    if (r.online) r.changes.notices++
                }
            }
        }
    }
}

private data class NoticeContent(
    val title: String?,
    val body: String,
    val createdAt: String,
    val reply: String? = null,
)

private suspend fun ReaderApi.loadNotice(item: Notice): NoticeContent =
    if (item.isMessage) {
        val message = siteMessage(item.notificationId)
        require(message.messageId == item.notificationId)
        NoticeContent(message.title, message.body, message.createdAt)
    } else {
        val feedback = message(requireNotNull(item.feedbackId))
        require(feedback.feedbackId == item.feedbackId)
        NoticeContent(null, feedback.message, feedback.createdAt, feedback.reply)
    }

@Composable
fun NotificationsScreen() {
    val r = reader
    RefreshInbox()
    val includeMessages = true.takeIf { r.site.siteMessages }
    var onlyUnread by rememberSaveable { mutableStateOf(false) }
    var opened by remember { mutableStateOf<Notice?>(null) }
    var removing by remember { mutableStateOf<Notice?>(null) }
    val data =
        pages(
            "notices",
            onlyUnread,
            includeMessages,
            refresh = listOf(r.changes.notices, r.foregroundGeneration),
            identity = Notice::notificationId,
        ) { cursor ->
            val messages =
                r.api.moreNotifications(
                    after = cursor,
                    unread = true.takeIf { onlyUnread },
                    includeMessages = includeMessages,
                )
            Page(messages, if (messages.size == 50) messages.last().notificationId else null)
        }
    Column {
        Header("站内消息") {
            Action(R.drawable.ic_refresh, "刷新") { r.changes.notices++ }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = indent),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Chip("只看未读", onlyUnread) { onlyUnread = !onlyUnread }
            Spacer(Modifier.weight(1f))
            val latest = data.items.firstOrNull()
            if (latest != null && data.items.any { it.readAt == null })
                TextButton({
                    r.vm.launch("已标记为已读") {
                        r.api.readThrough(latest.notificationId, includeMessages)
                        r.changes.notices++
                    }
                }) {
                    Text("全部已读")
                }
        }
        LazyColumn(contentPadding = PaddingValues(horizontal = indent, vertical = 8.dp)) {
            items(data.items, key = { it.notificationId }) { item ->
                RowItem(
                    if (item.readAt == null) R.drawable.ic_mark_email_unread
                    else R.drawable.ic_drafts,
                    item.label,
                    if (item.isMessage) "站点管理员 · " + instant(item.createdAt)
                    else instant(item.createdAt),
                    if (item.readAt == null) "未读" else "",
                ) {
                    opened = item
                }
            }
            item {
                data.Tail(
                    if (onlyUnread) "没有未读消息" else "暂无消息",
                    if (includeMessages == true) "站内消息和反馈回复会显示在这里。"
                    else "管理员回复反馈后会在这里提醒你。",
                )
            }
        }
    }
    opened?.let { item ->
        val message =
            fetch(r.connection, item.notificationId, refresh = r.foregroundGeneration) {
                val content = r.api.loadNotice(item)
                if (item.readAt == null) {
                    attempt { r.api.markRead(item.notificationId) }
                        .onSuccess { r.changes.notices++ }
                        .onFailure {
                            if (it is ApiFailure && it.status in listOf(401, 403, 404)) throw it
                            r.notice("已打开消息，未能同步已读状态")
                        }
                }
                content
            }
        LaunchedEffect(message.failure) {
            if (item.isMessage && (message.failure as? ApiFailure)?.status == 404) {
                opened = null
                removing = null
                r.changes.notices++
                r.notice("消息已撤回或删除")
            }
        }
        Sheet(if (item.isMessage) "站内消息" else "反馈详情", { opened = null }) {
            message.Content { content ->
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    content.title?.let {
                        Text(it, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                    }
                    Hint((if (item.isMessage) "站点管理员 · " else "") + instant(content.createdAt))
                    Text(content.body, Modifier.padding(vertical = 12.dp))
                    if (content.reply != null)
                        Paper(color = colors.primaryContainer) {
                            Text("管理员回复", fontWeight = FontWeight.Bold)
                            Text(content.reply, Modifier.padding(top = 8.dp))
                        }
                    TextButton({ removing = item }) { Text("删除这条消息", color = colors.error) }
                }
            }
        }
    }
    removing?.let { item ->
        Confirm(
            "删除消息",
            if (item.isMessage) "从收件箱删除后无法恢复。" else "反馈和回复将保留。",
            "删除",
            { removing = null },
        ) {
            r.vm.launch("消息已删除") {
                r.api.removeNotice(item.notificationId)
                opened = null
                r.changes.notices++
            }
        }
    }
}

@Composable
private fun TelegramReminder(close: () -> Unit) {
    val r = reader
    val data = fetch(refresh = r.foregroundGeneration) { r.api.telegram() }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Sheet("Telegram 到期提醒", close) {
        if (data.failure.let { it is ApiFailure && it.status in listOf(403, 404) }) {
            StatusPanel(
                "当前账号没有可管理的 Telegram 绑定",
                "可联系站点管理员确认绑定和提醒设置。",
            )
        } else
            data.Content { account ->
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Hint("绑定时间  ${instant(account.registeredAt)}")
                    account.username?.let { name ->
                        Text("@$name", Modifier.padding(vertical = 9.dp))
                    }
                    val schedule = account.schedule
                    if (schedule == null && !account.subscribed) {
                        Hint("站点暂未开放提醒", Modifier.padding(vertical = 12.dp))
                    } else {
                        val hint =
                            if (schedule == null) "站点已暂停提醒，仍可退订。"
                            else
                                "到期前 ${schedule.leadDays} 天内，北京时间 ${schedule.hour} 时至 ${schedule.endHour} 时私聊提醒一次。"
                        SwitchRow("会员到期提醒", account.subscribed, hint) { enabled ->
                            if (saving) return@SwitchRow
                            saving = true
                            scope.launch {
                                attempt {
                                    r.api.telegram(
                                        r.connection.site,
                                        ReminderSetting(account.revision, enabled),
                                    )
                                }
                                    .onSuccess {
                                        data.replace(it)
                                        r.notice(if (enabled) "已订阅到期提醒" else "已退订到期提醒")
                                    }
                                    .onFailure {
                                        r.notice(it.explain())
                                        data.reload()
                                    }
                                saving = false
                            }
                        }
                        if (saving) Pending("正在保存")
                    }
                    Hint("此设置与站点机器人同步，不会更改账号绑定。")
                }
            }
    }
}
