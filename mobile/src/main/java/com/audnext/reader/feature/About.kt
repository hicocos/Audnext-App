package com.audnext.reader.feature

import android.content.Intent
import android.provider.Settings as SystemSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.BuildConfig
import com.audnext.reader.R
import com.audnext.reader.domain.sizeText
import com.audnext.reader.playback.MediaSystem
import com.audnext.reader.update.*
import kotlinx.coroutines.launch

@Composable
private fun AboutGroup(content: @Composable ColumnScope.() -> Unit) {
    val material =
        if (glass.enabled) Modifier.liquid(GlassKind.Panel, 22.dp)
        else
            Modifier.clip(RoundedCornerShape(22.dp))
                .background(colors.surfaceContainerLowest)
                .border(1.dp, colors.outlineVariant.copy(alpha = .55f), RoundedCornerShape(22.dp))
    Column(Modifier.fillMaxWidth().then(material), content = content)
}

@Composable
private fun Separator() =
    HorizontalDivider(
        Modifier.padding(start = 57.dp),
        thickness = .5.dp,
        color = colors.outlineVariant.copy(alpha = .65f),
    )

@Composable
private fun AboutRow(
    @DrawableRes icon: Int,
    label: String,
    secondary: String? = null,
    external: Boolean = false,
    checked: Boolean? = null,
    dot: Boolean = false,
    onClick: () -> Unit,
) {
    val input = remember { MutableInteractionSource() }
    val actionable =
        if (checked == null) Modifier.clickable(onClick = onClick)
        else
            Modifier.toggleable(
                checked,
                input,
                androidx.compose.foundation.LocalIndication.current,
                role = Role.Switch,
                onValueChange = { onClick() },
            )
    Row(
        Modifier.fillMaxWidth()
            .then(actionable)
            .heightIn(min = 59.dp)
            .padding(horizontal = 17.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(15.dp),
    ) {
        ReaderIcon(icon, null, tint = muted, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
            if (secondary != null) Hint(secondary)
        }
        if (checked != null) {
            if (glass.enabled) LiquidSwitch(checked, input.collectIsPressedAsState().value)
            else
                Switch(
                    checked = checked,
                    interactionSource = input,
                    onCheckedChange = null,
                    thumbContent =
                        if (checked) {
                            { ReaderIcon(R.drawable.ic_check, null, Modifier.size(16.dp)) }
                        } else null,
                )
        } else {
            if (dot) Badge { Text("新版本") }
            ReaderIcon(
                if (external) R.drawable.ic_open_in_new else R.drawable.ic_chevron_right,
                null,
                modifier = Modifier.size(20.dp),
                tint = muted,
            )
        }
    }
}

@Composable
internal fun AboutSettings(r: Reader) {
    val updater = r.vm.appUpdates
    val state by updater.state.collectAsStateWithLifecycle()
    Section("关于")
    AboutGroup {
        AboutRow(
            R.drawable.ic_info,
            "关于 Audnext",
            "版本 " + BuildConfig.VERSION_NAME,
            dot = state.available != null,
        ) {
            r.go("about")
        }
        Separator()
        LaunchUpdateRow(state, updater)
    }
}

@Composable
private fun LaunchUpdateRow(state: UpdateState, updater: AppUpdates) {
    AboutRow(R.drawable.ic_update, "启动时检查更新", checked = state.launchCheck) {
        updater.setAutomatic(!state.launchCheck)
    }
}

@Composable
internal fun UpdateReminder(updater: AppUpdates, open: () -> Unit) {
    val state by updater.state.collectAsStateWithLifecycle()
    val release = state.available ?: return
    if (!state.prompt) return
    AlertDialog(
        onDismissRequest = updater::dismiss,
        title = { Text("发现新版本 ${release.version}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Hint(
                    if (state.ready) "安装包已下载 · ${sizeText(release.size)}"
                    else "安装包 · ${sizeText(release.size)}",
                    Modifier.padding(bottom = 10.dp),
                )
                if (release.notes.isNotBlank()) Text(release.notes, lineHeight = 22.sp)
            }
        },
        confirmButton = {
            Button({
                if (state.ready) updater.dismiss() else updater.download()
                open()
            }) {
                Text(if (state.ready) "前往安装" else "下载更新")
            }
        },
        dismissButton = { TextButton(updater::dismiss) { Text("稍后") } },
    )
}

@Composable
internal fun AboutScreen(vm: ReaderModel, r: Reader?, back: () -> Unit) {
    val updater = vm.appUpdates
    val state by updater.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var panel by rememberSaveable { mutableStateOf("") }
    val close = { panel = "" }
    fun visit(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
            .onFailure { vm.notice("无法打开链接") }
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Action(R.drawable.ic_arrow_back, "返回", onClick = back)
            Text("关于 Audnext", fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
        }
        LazyColumn(
            Modifier.align(Alignment.CenterHorizontally).widthIn(max = 580.dp).fillMaxWidth(),
            contentPadding =
                PaddingValues(
                    start = indent,
                    end = indent,
                    bottom = 24.dp + LocalDockInset.current,
                    top = 15.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (glass.enabled) GlassMark(92.dp) else Logo(86.dp, word = false)
                    Text(
                        "Audnext",
                        Modifier.padding(top = 10.dp),
                        color = wordmarkColor,
                        fontSize = 27.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-.7).sp,
                    )
                    Hint(
                        "版本 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        Modifier.padding(top = 3.dp),
                    )
                    Spacer(Modifier.height(16.dp))
                    UpdateButton(state, updater)
                }
            }
            state.available?.let { release ->
                item(key = "new-release") { UpdateCard(vm, release, state) { visit(release.page) } }
            }
            item {
                AboutGroup {
                    AboutRow(R.drawable.ic_waving_hand, "使用帮助") { panel = "help" }
                    Separator()
                    AboutRow(R.drawable.ic_history, "更新日志") { panel = "log" }
                    Separator()
                    AboutRow(R.drawable.ic_code, "项目主页", external = true) { visit(PROJECT) }
                    Separator()
                    AboutRow(R.drawable.ic_campaign, "问题反馈", external = true) {
                        visit("$PROJECT/issues")
                    }
                }
            }
            if (r == null) item { AboutGroup { LaunchUpdateRow(state, updater) } }
            if (
                r != null &&
                    (r.site.help.isNotBlank() ||
                        r.site.contact.isNotBlank() ||
                        !r.site.telegramBot.isNullOrBlank())
            ) {
                item {
                    AboutGroup {
                        if (r.site.help.isNotBlank() || r.site.contact.isNotBlank()) {
                            AboutRow(R.drawable.ic_support_agent, "站点帮助") { panel = "site" }
                            if (!r.site.telegramBot.isNullOrBlank()) Separator()
                        }
                        r.site.telegramBot
                            ?.trim()
                            ?.removePrefix("@")
                            ?.takeIf { it.matches(Regex("[a-zA-Z0-9_]{5,32}")) }
                            ?.let { bot ->
                                AboutRow(
                                    R.drawable.ic_send,
                                    "Telegram 机器人",
                                    external = true,
                                ) {
                                    visit("https://t.me/$bot")
                                }
                            }
                    }
                }
            }
            item {
                AboutGroup {
                    AboutRow(R.drawable.ic_dns, "Audnext 服务端", external = true) {
                        visit("https://github.com/hicocos/Audnext")
                    }
                    Separator()
                    AboutRow(R.drawable.ic_description, "开源许可", external = true) {
                        visit("$PROJECT/blob/main/LICENSE")
                    }
                }
            }
        }
    }
    when (panel) {
        "help" -> HelpSheet(r, close)
        "site" ->
            if (r != null)
                Sheet("站点帮助", close) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(r.site.name, fontWeight = FontWeight.SemiBold)
                        listOf(r.site.help, r.site.contact).filter(String::isNotBlank).forEach {
                            if (
                                it.trim().startsWith("https://") &&
                                    it.trim().none(Char::isWhitespace)
                            )
                                TextButton({ visit(it.trim()) }) { Text(it.trim()) }
                            else Text(it, Modifier.padding(vertical = 8.dp))
                        }
                    }
                }
        "log" ->
            Sheet("更新日志", close) {
                val releases = state.catalog
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (releases.none { it.version == "0.0.5" })
                        item {
                            Section("0.0.5")
                            Text(
                                "· 功能图标改为圆角线性样式，选中时填充，点按时有动画\n" +
                                    "· 轻点底栏封面展开播放器，正在播放时不再暂停\n" +
                                    "· 设置定时时长后，可随时开关「到时播完本章再停」\n" +
                                    "· 章节下方隐藏播放来源，全书收听进度显示两位小数",
                                lineHeight = 24.sp,
                            )
                        }
                    if (releases.none { it.version == "0.0.4" })
                        item {
                            Section("0.0.4")
                            Text(
                                "· 播放器底栏改用圆角图标，常用功能一键打开，其余收进「更多」\n" +
                                    "· 收听足迹与网页同步，日历可切换查看本机记录\n" +
                                    "· 精简连接检查和应用设置",
                                lineHeight = 24.sp,
                            )
                        }
                    if (releases.none { it.version == "0.0.3" })
                        item {
                            Section("0.0.3")
                            Text(
                                "· 新增 13 种音效，超重低音和清澈人声排在最前\n" +
                                    "· 快节奏可与音效同时开启\n" +
                                    "· 启动时发现新版可直接点「下载更新」，选择「稍后」下次启动仍会提醒",
                                lineHeight = 24.sp,
                            )
                        }
                    if (releases.none { it.version == "0.0.2" })
                        item {
                            Section("0.0.2")
                            Text(
                                "· 修复部分站点保存头像失败的问题\n" +
                                    "· 跳转后不再显示「回到…」\n" +
                                    "· Android 13 及以上启动时按需申请通知权限\n" +
                                    "· 轻点底栏封面，播放或暂停时展开播放器\n" +
                                    "· 专辑简介默认收起",
                                lineHeight = 24.sp,
                            )
                        }
                    items(releases, key = { it.version }) { entry ->
                        Column {
                            Section(entry.version, entry.date) { visit(entry.page) }
                            if (entry.notes.isNotEmpty())
                                Text(entry.notes, lineHeight = 23.sp, fontSize = 15.sp)
                        }
                    }
                    if (releases.none { it.version == "0.0.1" })
                        item {
                            Section("0.0.1")
                            Text(
                                "首个公开版本\n· 站点登录、在线播放与进度同步\n· 液态玻璃主题和沉浸式专辑页\n· 收藏、书单、书签与授权下载\n· 启动检查与应用内更新",
                                lineHeight = 24.sp,
                            )
                        }
                    item { TextButton({ visit("$PROJECT/releases") }) { Text("全部版本") } }
                }
            }
    }
}

@Composable
private fun UpdateButton(state: UpdateState, updater: AppUpdates) {
    val status =
        when {
            state.checking -> "检查中"
            state.error != null -> state.error
            state.available != null -> "可更新"
            state.checkedAt > 0 -> "已是最新"
            else -> null
        }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val split =
            maxWidth < 285.dp ||
                (status?.length ?: 0) > 6 ||
                androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.25f
        val button =
            @Composable {
                ReaderButton(
                    updater::check,
                    enabled = !state.checking && !state.downloadActive,
                    modifier = Modifier.heightIn(min = 46.dp),
                ) {
                    if (state.checking)
                        CircularProgressIndicator(
                            Modifier.size(19.dp),
                            strokeWidth = 2.dp,
                            color = LocalContentColor.current,
                        )
                    else ReaderIcon(R.drawable.ic_update, null, Modifier.size(21.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (state.error != null) "重新检查" else "检查更新",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    )
                }
            }
        val text =
            @Composable {
                if (status != null)
                    Text(
                        status,
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        fontSize = 14.sp,
                        color = if (state.error != null) colors.error else muted,
                        textAlign = TextAlign.Center,
                    )
            }
        if (split)
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(5.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                button()
                text()
            }
        else
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                button()
                text()
            }
    }
}

@Composable
private fun UpdateCard(
    vm: ReaderModel,
    release: AndroidRelease,
    state: UpdateState,
    website: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val updates = vm.appUpdates
    var installing by remember { mutableStateOf(false) }
    fun install() {
        if (installing) return
        installing = true
        scope.launch {
            try {
                val file = updates.installFile() ?: return@launch
                val uri =
                    FileProvider.getUriForFile(
                        context,
                        BuildConfig.APPLICATION_ID + ".updates",
                        file,
                    )
                context.startActivity(
                    Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                vm.notice("请从发布页安装")
            } finally {
                installing = false
            }
        }
    }
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (context.packageManager.canRequestPackageInstalls()) install()
            else vm.notice("未允许安装")
        }
    Paper {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("新版本 ${release.version}", Modifier.weight(1f), fontWeight = FontWeight.Bold)
            Hint(sizeText(release.size))
        }
        Spacer(Modifier.height(10.dp))
        when {
            state.received != null -> {
                val progress = (state.received.toFloat() / release.size).coerceIn(0f, 1f)
                LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Hint("${(progress*100).toInt()}%", Modifier.weight(1f))
                    TextButton(updates::cancel) { Text("取消下载") }
                }
            }
            state.ready ->
                ReaderButton(
                    {
                        if (context.packageManager.canRequestPackageInstalls()) install()
                        else
                            runCatching {
                                permission.launch(
                                    Intent(
                                        SystemSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                        "package:${context.packageName}".toUri(),
                                    )
                                )
                            }
                                .onFailure { vm.notice("请在系统设置中允许安装") }
                    },
                    Modifier.fillMaxWidth(),
                    enabled = !installing && !state.checking,
                ) {
                    Text(if (installing) "正在校验" else "安装更新")
                }
            else -> {
                if (state.downloadError != null) Hint(state.downloadError, color = colors.error)
                ReaderButton(
                    updates::download,
                    Modifier.fillMaxWidth(),
                    enabled = !state.checking,
                ) {
                    Text(if (state.downloadError == null) "下载更新" else "重新下载")
                }
            }
        }
        if (release.notes.isNotBlank())
            Text(release.notes, Modifier.padding(top = 9.dp), fontSize = 14.sp, lineHeight = 22.sp)
        TextButton(website, Modifier.align(Alignment.End)) { Text("前往发布页") }
    }
}

private fun playbackIslandHelp(system: MediaSystem): String {
    val advice =
        when (system) {
            MediaSystem.HYPER_OS ->
                "支持小米超级岛的机型会从媒体通知读取播放内容。可在系统设置中搜索「超级岛」，检查媒体播放选项。"
            MediaSystem.ORIGIN_OS ->
                "在「设置 → 通知与状态栏 → 原子岛」检查原子随身听。若有「音源应用管理」，请确认已启用 Audnext。"
            MediaSystem.OPLUS ->
                "在系统设置中搜索「流体云」或「实时提醒」，检查媒体播放和 Audnext 的通知设置。"
            MediaSystem.MAGIC_OS ->
                "在系统设置中搜索「灵动胶囊」，检查音频播放选项和 Audnext 的通知设置。"
            MediaSystem.HUAWEI ->
                "从控制中心的媒体卡片控制播放。实况窗只在系统支持相应应用和场景时显示。"
            MediaSystem.ONE_UI ->
                "在系统设置中搜索「Now Bar」，检查锁屏的媒体播放器和实时通知选项。"
            MediaSystem.ANDROID ->
                "可在通知栏或锁屏控制播放。如果系统支持播放岛，请检查媒体播放器和实时通知设置。"
        }
    return "开始收听后回到桌面。$advice\n\n显示位置和支持的音源由手机系统决定，无需悬浮窗权限。"
}

@Composable
private fun HelpSheet(r: Reader?, close: () -> Unit) {
    val items = buildList {
        add("连接站点" to "输入 Audnext 站点地址或扫码，使用站点账号登录。")
        add("播放与跳转" to "轻点底栏封面展开播放器，播放中保持播放，暂停时继续收听。长按或上滑只展开。双击播放器封面左右侧可快退或快进。")
        add("播放器底栏" to "从左到右依次是目录、倍速、定时、音效、书签和更多。点「更多 → 本书收听明细」可查看记录或回听片段。")
        add(
            "音效" to
                "点播放器底栏的三根竖条切换音效，点「恢复原声」关闭。快节奏与「跳过静音」共用一个开关。" +
                    "选择仅保存在本机当前账号下。支持单声道和双声道，其他声道布局保留原声。"
        )
        add("和其他应用同时播放" to "在「我的 → 应用设置 → 播放」中开启「被其他应用中断后继续播放」。需要暂停时可使用通知栏或播放器。耳机断开时仍会暂停。")
        add("播放通知" to "如果通知中心没有播放栏，请在「我的 → 通知设置」中允许 Audnext 发送通知。")
        add("系统播放岛" to playbackIslandHelp(MediaSystem.current()))
        add("收藏与书单" to "专辑页的爱心收藏整张专辑。长按书封可加入书单，在书单里调整顺序或连续播放。")
        if (r?.site?.collectionTracks == true)
            add("书单选集" to "在书单点右上角加号，先选择专辑，再勾选单集或选择整本。输入集数、标题或范围（如 5-12）可快速筛选。点「已选」能核对内容。同一专辑按集序播放。播放器「更多 → 加入书单」只加入当前单集。")
        if (r?.site?.trackFavorites == true)
            add("音频收藏" to "点播放器的爱心收藏当前音频。在「书架 → 收藏 → 音频」点「全部播放」连播收藏。进入专辑后按集序播放该专辑的收藏，点单条可从这里开始。")
        add("书签与字幕" to "长按封面添加书签，在「更多」选择本机字幕。")
        if (r?.showDownloads == true) add("离线收听" to "在已获授权的专辑页下载，在书架管理本机副本。")
        add(
            "收听足迹" to
                "与网页一样，按当前时区统计同一账号近 30 天已同步的可见书目。离线收听在补传后按提交日期计入。日历中的「本机记录」按实际播放日期保存，清理本机记录不影响已同步的足迹。"
        )
        add("换设备续听" to "联网暂停后，在另一台设备登录同一账号。")
    }
    Sheet("使用帮助", close) {
        var expanded by rememberSaveable { mutableIntStateOf(-1) }
        LazyColumn(contentPadding = PaddingValues(bottom = 20.dp)) {
            itemsIndexed(items) { index, (name, detail) ->
                Column(
                    Modifier.fillMaxWidth()
                        .clickable { expanded = if (expanded == index) -1 else index }
                        .padding(vertical = 13.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(name, Modifier.weight(1f), fontWeight = FontWeight.Medium)
                        ReaderIcon(
                            if (expanded == index) R.drawable.ic_expand_less
                            else R.drawable.ic_expand_more,
                            null,
                            tint = muted,
                        )
                    }
                    if (expanded == index) Hint(detail, Modifier.padding(top = 8.dp))
                }
            }
            if (r != null)
                item {
                    RowItem(R.drawable.ic_network_check, "连接检查") {
                        close()
                        r.go("connection")
                    }
                    RowItem(R.drawable.ic_feedback, "站点反馈") {
                        close()
                        r.go("feedback")
                    }
                }
        }
    }
}
