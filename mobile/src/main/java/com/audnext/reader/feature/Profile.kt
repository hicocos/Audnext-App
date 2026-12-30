@file:OptIn(ExperimentalMaterial3Api::class, coil.annotation.ExperimentalCoilApi::class)

package com.audnext.reader.feature

import android.content.Intent
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.R
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import kotlinx.coroutines.*

@Composable
fun ProfileScreen() {
    val r = reader
    val connection = r.connection.profile
    val context = LocalContext.current
    var notificationsEnabled by remember { mutableStateOf(true) }
    LifecycleResumeEffect(context) {
        notificationsEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
        onPauseOrDispose {}
    }
    val pending by remember(r) { r.vm.dao.pendingCount(r.id) }.collectAsStateWithLifecycle(0)
    val problems by remember(r) { r.vm.dao.problems(r.id) }.collectAsStateWithLifecycle(emptyList())
    val finishes by
        remember(r) { r.vm.dao.pendingFinishes(r.id) }.collectAsStateWithLifecycle(emptyList())
    val queuedMarks by
        remember(r) { r.vm.dao.queuedMarks(r.id) }.collectAsStateWithLifecycle(emptyList())
    val conflicts = problems.count { it.conflict != null }
    val label =
        when {
            conflicts > 0 -> "$conflicts 个冲突"
            problems.isNotEmpty() ||
                queuedMarks.any { it.error != null } ||
                finishes.any { it.error != null } -> "有待处理记录"
            pending + finishes.size + queuedMarks.size > 0 ->
                "${pending + finishes.size + queuedMarks.size} 条待同步"
            else -> "查看状态"
        }
    var logout by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Header("我的", back = false) {
            Action(R.drawable.ic_settings, "应用设置") { r.go("preferences") }
        }
        LazyColumn(
            state = sectionList("me"),
            contentPadding =
                PaddingValues(
                    start = indent,
                    end = indent,
                    bottom = 26.dp + LocalDockInset.current,
                ),
        ) {
            item {
                Row(
                    Modifier.fillMaxWidth()
                        .then(
                            if (glass.enabled)
                                Modifier.liquid(GlassKind.Banner, 25.dp, reactive = true)
                            else
                                Modifier.clip(round)
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(
                                                colors.primaryContainer,
                                                colors.secondaryContainer,
                                            )
                                        )
                                    )
                        )
                        .clickable { r.go("servers") }
                        .padding(20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val name = r.account?.username ?: connection.username
                    Box(
                        Modifier.size(58.dp).clip(CircleShape).background(colors.primary).clickable(
                            onClickLabel = "设置头像"
                        ) {
                            r.go("avatar")
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            name.take(1).uppercase(),
                            fontWeight = FontWeight.Bold,
                            color = colors.onPrimary,
                            fontSize = 23.sp,
                        )
                        r.account?.avatarId?.let {
                            coil.compose.AsyncImage(
                                resourceUrl(connection.siteUrl, "/api/v1/me/avatar/$it"),
                                null,
                                r.connection.images,
                                Modifier.fillMaxSize(),
                            )
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            name,
                            fontWeight = FontWeight.Bold,
                            fontSize = 19.sp,
                            color = colors.onPrimaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Hint(connection.site.name, maxLines = 1, color = colors.onPrimaryContainer)
                    }
                    ReaderIcon(R.drawable.ic_swap_horiz, "切换服务器", tint = colors.primary)
                }
                Spacer(Modifier.height(11.dp))
                Section("我的收听")
                Paper {
                    RowItem(R.drawable.ic_history, "收听历史") { r.go(HistoryTab.Unfinished.route) }
                    RowItem(R.drawable.ic_bar_chart, "听书统计") { r.go("stats") }
                    RowItem(
                        R.drawable.ic_calendar_month,
                        "收听足迹",
                        value = r.prefs.dailyGoalMinutes.takeIf { it > 0 }?.let { "目标 $it 分钟" },
                    ) {
                        r.go("journal")
                    }
                    RowItem(R.drawable.ic_bookmarks, "书签汇总") { r.go("marks") }
                    RowItem(R.drawable.ic_sync, "进度同步", value = label) { r.go("sync") }
                    if (r.showDownloads)
                        RowItem(
                            if (r.mayDownload) R.drawable.ic_download
                            else R.drawable.ic_offline_pin,
                            if (r.mayDownload) "离线下载" else "本机副本",
                            value = sizeText(r.downloads.sumOf { it.bytes }),
                        ) {
                            r.go("downloads")
                        }
                }
                Section("账号与设备")
                Paper {
                    RowItem(R.drawable.ic_dns, "服务器与账号", value = connection.site.name) {
                        r.go("servers")
                    }
                    RowItem(R.drawable.ic_network_check, "连接检查") {
                        r.go("connection")
                    }
                    RowItem(
                        R.drawable.ic_devices_other,
                        "设备管理",
                        value = r.account?.let { "上限 ${it.limits.deviceLimit} 台" },
                    ) {
                        r.go("devices")
                    }
                    RowItem(R.drawable.ic_shield, "账号安全") { r.go("security") }
                    RowItem(R.drawable.ic_loyalty, "积分与会员") { r.go("points") }
                }
                Section("应用")
                Paper {
                    RowItem(R.drawable.ic_tune, "播放与外观") { r.go("preferences") }
                    RowItem(R.drawable.ic_notifications, "消息中心") { r.go("notifications") }
                    RowItem(
                        R.drawable.ic_notifications,
                        "通知设置",
                        value = if (notificationsEnabled) "已开启" else "已关闭",
                    ) {
                        context.startActivity(
                            Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName)
                        )
                    }
                    RowItem(R.drawable.ic_feedback, "意见反馈") { r.go("feedback") }
                }
                AboutSettings(r)
                Spacer(Modifier.height(15.dp))
                OutlinedButton({ logout = true }, Modifier.fillMaxWidth().heightIn(min = 49.dp)) {
                    Text("退出当前账号", color = colors.error)
                }
            }
        }
    }
    if (logout)
        Confirm(
            "退出当前账号",
            "停止播放，保留本机文件和待同步记录。",
            "退出",
            { logout = false },
        ) {
            r.vm.leave()
        }
}

@Composable
fun PreferenceScreen(startSection: Int = 0) {
    val r = reader
    val pref = r.prefs
    val currentTheme by r.vm.settings.theme.collectAsStateWithLifecycle("system")
    val theme = listOf("system", "light", "dark")
    val look = pref.appearance ?: Appearance(currentTheme)
    var syncLook by remember { mutableStateOf(false) }
    var sizePreview by remember { mutableStateOf<Float?>(null) }
    val jumps = listOf(5, 10, 15, 30, 60)
    val back = listOf(0, 3, 5, 10, 15, 30)
    var speed by remember { mutableStateOf(false) }
    var chooseSource by remember { mutableStateOf(false) }
    var confirmInterruptions by rememberSaveable(r.id) { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    var section by rememberSaveable { mutableIntStateOf(startSection) }
    val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    Column(Modifier.fillMaxSize()) {
        Header("应用设置")
        Box(Modifier.fillMaxWidth().padding(horizontal = indent, vertical = 4.dp)) {
            ChipLine(listOf("外观", "播放", "工具", "网络"), section) { section = it }
        }
        TabBody(section, 4, { section = it }) {
            holder.SaveableStateProvider(section) {
                Column(
                    Modifier.verticalScroll(rememberScrollState())
                        .padding(horizontal = indent)
                        .padding(bottom = 24.dp + LocalDockInset.current)
                ) {
                    when (section) {
                        0 -> {
                            Section("外观")
                            MaterialOptions(r.vm)
                            ChipLine(listOf("跟随系统", "浅色", "深色"), theme.indexOf(look.theme)) { index ->
                                r.preferences { it.copy(appearance = look.copy(theme = theme[index])) }
                            }
                            Spacer(Modifier.height(12.dp))
                            Paper {
                                AppearanceOptions()
                                HomeActionSetting()
                                SwitchRow("大屏侧边播放器", pref.sidePlayer) { value ->
                                    r.preferences { it.copy(sidePlayer = value) }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("界面字号", Modifier.weight(1f), fontWeight = FontWeight.Medium)
                                    Text(
                                        "${sizePreview?.toInt() ?: look.fontSize}%",
                                        color = colors.primary,
                                    )
                                    TextButton({
                                        r.preferences {
                                            it.copy(appearance = look.copy(fontSize = 100))
                                        }
                                    }) {
                                        Text("还原")
                                    }
                                }
                                Slider(
                                    sizePreview ?: look.fontSize.toFloat(),
                                    { sizePreview = it },
                                    valueRange = 80f..150f,
                                    steps = 13,
                                    onValueChangeFinished = {
                                        val value = sizePreview?.let {
                                            (it + .5f).toInt().coerceIn(80, 150)
                                        }
                                        if (value != null)
                                            r.preferences {
                                                it.copy(appearance = look.copy(fontSize = value))
                                            }
                                        sizePreview = null
                                    },
                                )
                                RowItem(R.drawable.ic_cloud_sync, "与账号同步外观") {
                                    syncLook = true
                                }
                            }
                        }
                        1 -> {
                            Section("播放")
                            Paper {
                                RowItem(R.drawable.ic_speed, "默认播放倍速", value = speedText(pref.speed)) {
                                    speed = true
                                }
                                SoundEffectSetting { r.sheet = "effects" }
                                Hint("快进与后退", Modifier.padding(9.dp))
                                ChipLine(jumps.map { "$it 秒" }, jumps.indexOf(pref.jumpSeconds)) { i ->
                                    r.preferences { it.copy(jumpSeconds = jumps[i]) }
                                }
                                Spacer(Modifier.height(15.dp))
                                Hint("恢复播放时回退", Modifier.padding(9.dp))
                                ChipLine(
                                    back.map { if (it == 0) "关闭" else "$it 秒" },
                                    back.indexOf(pref.rewindSeconds),
                                ) { i ->
                                    r.preferences { it.copy(rewindSeconds = back[i]) }
                                }
                                Spacer(Modifier.height(14.dp))
                                SwitchRow("自动连播", pref.automaticNext) { value ->
                                    r.preferences { it.copy(automaticNext = value) }
                                }
                                SwitchRow("被其他应用中断后继续播放", pref.continueDuringInterruptions) { value ->
                                    if (value) confirmInterruptions = true
                                    else r.preferences { it.copy(continueDuringInterruptions = false) }
                                }
                                SwitchRow("封面手势", pref.useCoverGestures) { value ->
                                    r.preferences { it.copy(useCoverGestures = value) }
                                }
                                SwitchRow("跳过静音", pref.skipSilence) { value ->
                                    r.preferences { it.copy(skipSilence = value) }
                                }
                                SwitchRow("显示剩余收听时间", pref.showTimeLeft) { value ->
                                    r.preferences { it.copy(showTimeLeft = value) }
                                }
                                RowItem(
                                    R.drawable.ic_graphic_eq,
                                    "在线播放方式",
                                    value = PlaybackMode.from(pref.playbackMode).label,
                                ) {
                                    chooseSource = true
                                }
                            }
                        }
                        2 -> {
                            Section("睡眠定时")
                            Paper {
                                SleepFadeOptions()
                                RememberBedtimeSwitch()
                            }
                            Section("字幕跟读")
                            Paper {
                                CaptionAwakeSwitch()
                                SubtitleStorageRow()
                            }
                            Section("桌面组件")
                            Paper {
                                SwitchRow(
                                    "隐藏桌面组件的书籍信息",
                                    pref.privateWidget,
                                ) { value ->
                                    r.preferences { it.copy(privateWidget = value) }
                                }
                            }
                            Section("收听记录")
                            Paper {
                                RowItem(R.drawable.ic_calendar_month, "收听日历") {
                                    r.go("calendar/${java.time.LocalDate.now()}")
                                }
                                RowItem(R.drawable.ic_bookmarks, "书签汇总") {
                                    r.go("marks")
                                }
                            }
                        }
                        3 -> {
                            Section("网络与存储")
                            Paper {
                                val metered by r.vm.connectivity.metered.collectAsStateWithLifecycle()
                                Hint(
                                    if (r.online) networkStatus(metered) else "当前未联网",
                                    Modifier.padding(9.dp),
                                    color = colors.primary,
                                )
                                if (r.showDownloads)
                                    SwitchRow("优先播放离线文件", pref.preferLocal) { value ->
                                        r.preferences { it.copy(preferLocal = value) }
                                    }
                                if (r.mayDownload)
                                    SwitchRow("仅在 Wi-Fi 下下载", pref.wifiOnly) { value ->
                                        r.vm.launch {
                                            r.vm.downloads.applyNetworkPreference(r.id, value)
                                        }
                                    }
                                if (r.showDownloads)
                                    RowItem(
                                        R.drawable.ic_storage,
                                        if (r.mayDownload) "管理下载" else "管理本机副本",
                                        value = sizeText(r.downloads.sumOf { it.bytes }),
                                    ) {
                                        r.go("downloads")
                                    }
                                RowItem(
                                    R.drawable.ic_cleaning_services,
                                    "清理封面缓存",
                                    value = sizeText(r.connection.images.diskCache?.size ?: 0),
                                ) {
                                    clear = true
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (syncLook)
        Sheet("同步外观", { syncLook = false }) {
            Hint("同步明暗模式和字号。")
            RowItem(R.drawable.ic_cloud_download, "从账号读取") {
                syncLook = false
                r.vm.launch("已应用账号外观") {
                    val saved = r.api.me().preferences
                    r.vm.settings.set(r.id) { it.copy(appearance = saved) }
                }
            }
            RowItem(R.drawable.ic_cloud_upload, "保存到账号", value = "${look.fontSize}%") {
                syncLook = false
                r.vm.launch("已保存账号外观") {
                    val saved = r.api.appearance(look)
                    r.vm.settings.set(r.id) { it.copy(appearance = saved) }
                }
            }
        }
    if (confirmInterruptions)
        Confirm(
            "注意",
            "开启后，其他应用播放音视频或通话时，Audnext 不会自动暂停。你可以在通知栏手动暂停。通话时系统仍可能静音。",
            "确认开启",
            { confirmInterruptions = false },
        ) {
            r.preferences { it.copy(continueDuringInterruptions = true) }
        }
    if (chooseSource)
        Sheet("在线播放方式", { chooseSource = false }) {
            SourceOptions(pref.playbackMode) { mode ->
                r.preferences { it.copy(playbackMode = mode) }
                chooseSource = false
            }
        }
    if (speed)
        Sheet("播放倍速", { speed = false }) {
            SpeedOptions(pref.speed) { rate ->
                r.preferences { it.copy(speed = rate.coerceIn(.5f, 3f)) }
            }
        }
    if (clear)
        Confirm("清理封面缓存", "保留已下载的音频。", "清理", { clear = false }) {
            r.vm.launch("封面缓存已清理") {
                withContext(Dispatchers.IO) {
                    r.connection.playbackCovers.clear()
                    r.connection.images.memoryCache?.clear()
                    r.connection.images.diskCache?.clear()
                }
            }
        }
}

@Composable
internal fun RemoveProfileButton(
    vm: ReaderModel,
    profile: Profile,
    active: Boolean = false,
    enabled: Boolean = true,
    onRemoved: () -> Unit = {},
) {
    var confirm by remember(profile.id) { mutableStateOf(false) }
    if (vm.removingProfile == profile.id) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
    } else {
        Action(
            R.drawable.ic_delete,
            "删除 ${profile.site.name} 的账号 ${profile.username}",
            colors.error,
            enabled = enabled && vm.removingProfile == null,
        ) { confirm = true }
    }
    if (confirm)
        Confirm(
            "删除本机记录？",
            "${profile.site.name} · ${profile.username}\n${profile.siteUrl}\n\n" +
                (if (active) "将停止播放并退出当前账号。" else "") +
                "仅删除本机保存的账号和登录凭据。服务器上的账号、本机下载和待同步记录都会保留。",
            "删除",
            { confirm = false },
        ) { vm.removeProfile(profile, onRemoved) }
}

@Composable
fun ServersScreen() {
    val r = reader
    val withConsent = rememberSiteConsent(r.vm)
    val saved by r.vm.accounts.profiles.collectAsStateWithLifecycle()
    var showCode by remember { mutableStateOf(false) }
    if (showCode) PublicSiteCode(r.connection.site) { showCode = false }
    Column {
        Header("服务器与账号") {
            if (r.connection.localHttp == null)
                Action(R.drawable.ic_qr_code_2, "显示站点二维码") { showCode = true }
        }
        LazyColumn(
            contentPadding = PaddingValues(horizontal = indent, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(saved, key = { it.id }) { profile ->
                val active = profile.id == r.id
                Paper(
                    color = if (active) colors.secondaryContainer else colors.surfaceContainerLowest
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            if (profile.siteUrl.isLocalHttp) InsecureLabel()
                            Text(profile.site.name, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                            Hint(profile.siteUrl)
                        }
                        RemoveProfileButton(r.vm, profile, active)
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(profile.username, Modifier.weight(1f), fontSize = 15.sp)
                        if (active) Hint("当前账号", color = colors.primary)
                        else if (r.vm.accounts.vault.hasLogin(profile.id))
                            TextButton({ withConsent(profile.siteUrl) { r.vm.switch(profile) } }) {
                                Text("切换")
                            }
                        else TextButton({ r.vm.leave(true, forLogin = profile) }) { Text("重新登录") }
                    }
                    if (active && r.connection.localHttp != null) {
                        val site = r.connection.localHttp
                        val network by site.network.collectAsStateWithLifecycle()
                        if (network == null)
                            TextButton({ r.requestLocalConsent = true }) { Text("确认连接") }
                        else TextButton({ r.vm.launch { withContext(Dispatchers.IO) { site.revoke() } } }) {
                            Text("暂停局域网连接")
                        }
                    }
                }
            }
            item {
                ReaderButton({ r.vm.leave(true) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    ReaderIcon(R.drawable.ic_add, null)
                    Text("添加服务器或账号")
                }
                Hint(
                    "切换账号将停止播放。",
                    Modifier.padding(top = 12.dp),
                )
            }
        }
    }
}

@Composable
fun DevicesScreen() {
    val r = reader
    val data = fetch { r.api.devices().items }
    var selection by remember { mutableStateOf<Device?>(null) }
    Column {
        Header("设备管理")
        data.Content { devices ->
            LazyColumn(contentPadding = PaddingValues(horizontal = indent)) {
                item { Hint("当前使用 ${devices.size} 台设备", Modifier.padding(vertical = 15.dp)) }
                items(devices) { device ->
                    val current = device.deviceId == r.profile().deviceId
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 11.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(device.name, fontWeight = FontWeight.Medium)
                            Hint("登记于 ${day(device.createdAt)}")
                        }
                        Box(
                            Modifier.clip(CircleShape)
                                .then(
                                    if (current) Modifier
                                    else Modifier.clickable(role = Role.Button) { selection = device }
                                )
                                .sizeIn(minWidth = 64.dp, minHeight = 48.dp)
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (current) "本机" else "撤销",
                                color = if (current) colors.primary else colors.error,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }
        }
    }
    selection?.let { device ->
        Confirm("撤销授权", "「${device.name}」将退出当前账号，设备编号也会失效。", "撤销", { selection = null }) {
            r.vm.launch("设备已撤销") {
                r.api.revoke(device.deviceId)
                data.reload()
            }
        }
    }
}
