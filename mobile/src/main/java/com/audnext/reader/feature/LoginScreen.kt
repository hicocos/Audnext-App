@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.R
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject

internal suspend fun readCertificate(context: Context, uri: Uri): ByteArray =
    withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(uri) ?: error("无法打开文件")
        input.use {
            val buffer = ByteArray(262145)
            var count = 0
            while (count < buffer.size) {
                val read = input.read(buffer, count, buffer.size - count)
                if (read < 0) break
                count += read
            }
            check(count in 1..262144) { "请选择 256 KB 以内的证书" }
            buffer.copyOf(count)
        }
    }

internal class LoginTarget(val origin: String, val rules: Site, val api: PublicApi)

@Composable
fun LoginScreen(vm: ReaderModel, about: () -> Unit) {
    val profiles by vm.accounts.profiles.collectAsStateWithLifecycle()
    val incoming by vm.incoming.collectAsStateWithLifecycle()
    val previous = remember {
        vm.accounts.previousLogin?.takeIf { old ->
            vm.loginProfile == null && (incoming == null || incoming?.origin == old.siteUrl)
        }
    }
    var upgrade by rememberSaveable { mutableStateOf(previous != null) }
    var address by rememberSaveable {
        mutableStateOf(incoming?.origin ?: vm.loginProfile?.siteUrl ?: previous?.siteUrl.orEmpty())
    }
    var name by rememberSaveable {
        mutableStateOf(vm.loginProfile?.username ?: previous?.username.orEmpty())
    }
    var password by remember { mutableStateOf("") }
    var seePassword by remember { mutableStateOf(false) }
    var ca by vm::loginCertificate
    var loginTarget by vm::loginTarget
    val target = loginTarget?.takeIf { it.origin == address }
    val site = target?.rules
    var code by remember(target, name) { mutableStateOf<String?>(null) }
    val withConsent = rememberSiteConsent(vm)
    var message by remember { mutableStateOf<String?>(null) }
    var connecting by remember { mutableStateOf(false) }
    val working = connecting || vm.removingProfile != null
    var showTrustSettings by rememberSaveable { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var showCaptcha by remember { mutableStateOf(false) }
    var replace by remember { mutableStateOf(false) }
    var deviceConflict by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var form by remember { mutableStateOf<String?>(null) }
    var expired by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val addressFocus = remember { FocusRequester() }
    val caPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null)
                scope.launch {
                    attempt { caBundle(readCertificate(context, uri)) }
                        .onSuccess {
                            ca = it
                            message = null
                        }
                        .onFailure { message = it.explain() }
                }
        }
    fun changeSite() {
        upgrade = false
        seePassword = false
        loginTarget = null
        showCaptcha = false
        message = null
        code = null
        password = ""
        replace = false
        deviceConflict = false
        expired = false
        form = null
    }
    fun connect() {
        if (working || address.isBlank()) return
        focus.clearFocus()
        message = null
        val origin = runCatching {
            normalizeOrigin(address)
        }
            .getOrElse {
                message = it.explain()
                return
            }
        if (origin.isLocalHttp) {
            ca = null
            showTrustSettings = false
        }
        withConsent(origin) {
            connecting = true
            scope.launch {
                attempt {
                    val api = withContext(Dispatchers.IO) { vm.accounts.siteApi(origin, ca) }
                    val rules = api.site()
                    check(!rules.setupRequired) { "站点尚未初始化，请在网页完成初始设置" }
                    address = origin
                    loginTarget = LoginTarget(origin, rules, api)
                }
                    .onFailure {
                        if (it is javax.net.ssl.SSLException) showTrustSettings = true
                        message = it.explain()
                    }
                connecting = false
            }
        }
    }
    LaunchedEffect(target) {
        val local = target?.let { vm.connectivity.localSite(it.origin) } ?: return@LaunchedEffect
        local.network.first { it == null }
        changeSite()
        message = "网络已变化，请重新确认局域网连接"
    }
    LaunchedEffect(previous) {
        if (upgrade && previous != null && site == null && address == previous.siteUrl) {
            ca = previous.ca
            connect()
        }
    }
    fun login(proof: JsonObject? = null) {
        if (working || name.isBlank() || password.isEmpty()) return
        val rules = site ?: return
        seePassword = false
        connecting = true
        message = null
        focus.clearFocus()
        scope.launch {
            attempt {
                vm.accounts.login(
                    address,
                    rules,
                    ca,
                    name.trim(),
                    password,
                    code,
                    proof,
                    replace,
                )
            }
                .onFailure { cause ->
                    if (cause is ApiFailure && cause.code == "GEETEST_REQUIRED") {
                        showCaptcha = true
                    } else {
                        if (cause is ApiFailure) code = loginCodeAfterFailure(code, cause)
                        expired = cause is ApiFailure && cause.code == "MEMBERSHIP_EXPIRED"
                        deviceConflict = cause is ApiFailure && cause.code == "STATE_CONFLICT"
                        message =
                            when {
                                cause is ApiFailure && cause.status == 401 -> "登录未通过，请核对本站用户名和密码"
                                cause is ApiFailure && cause.code == "TELEGRAM_ALREADY_BOUND" ->
                                    "此账号无需再绑定 Telegram，请再次点「登录」。"
                                cause is ApiFailure &&
                                    cause.code == "TELEGRAM_BINDING_REQUIRED" &&
                                    code != null -> null
                                deviceConflict -> "原设备已失效，请重新登记。"
                                else -> cause.explain()
                            }
                    }
                }
            connecting = false
        }
    }

    LaunchedEffect(incoming) {
        val shared = incoming ?: return@LaunchedEffect
        if (address != shared.origin && !working) {
            changeSite()
            name = ""
            address = shared.origin
            ca = null
        }
    }
    BackHandler(enabled = site != null) { if (!working) changeSite() }
    val rules = site
    val liquid = glass.enabled
    LoginFrame(vm, about, rules?.name, profiles.isEmpty()) { roomy ->
        if (rules == null) {
            if (incoming != null) Hint("登录后查看分享的书籍")
            Spacer(Modifier.height(if (roomy && liquid) 37.dp else 22.dp))
            SiteField(
                address,
                {
                    if (address != it) {
                        ca = null
                        message = null
                    }
                    address = it
                },
                Modifier.fillMaxWidth().focusRequester(addressFocus),
                enabled = !working,
                label = "站点地址",
                placeholder = { Text("https://") },
                leadingIcon = { ReaderIcon(R.drawable.ic_language, null) },
                trailingIcon = {
                    Action(
                        R.drawable.ic_qr_code_scanner,
                        "扫描站点二维码",
                        colors.primary,
                        enabled = !working,
                    ) {
                        scanning = true
                    }
                },
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Next,
                    ),
                keyboardActions = KeyboardActions(onNext = { connect() }),
            )
            if (
                !address.startsWith("http://", ignoreCase = true) &&
                    (showTrustSettings || ca != null)
            ) {
                Spacer(Modifier.height(7.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ caPicker.launch(arrayOf("*/*")) }, enabled = !working) {
                        ReaderIcon(
                            if (ca == null) R.drawable.ic_shield else R.drawable.ic_verified_user,
                            null,
                            Modifier.size(17.dp),
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(if (ca == null) "私有站点 CA（可选）" else "已载入站点 CA")
                    }
                    if (ca != null) Action(R.drawable.ic_close, "移除 CA") { ca = null }
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (address.isLocalHttp) InsecureLabel()
                else
                    ReaderIcon(
                        R.drawable.ic_lock,
                        null,
                        Modifier.size(15.dp),
                        tint = colors.primary,
                    )
                Hint(address, Modifier.weight(1f).padding(start = 7.dp), maxLines = 2)
                TextButton({ changeSite() }, enabled = !working) { Text("更换站点") }
            }
            if (upgrade) Hint("请重新登录，收听记录已保留。")
            if (rules.maintenance) Hint("站点正在维护，部分账号可能暂时无法登录。", color = colors.tertiary)
            Spacer(Modifier.height(10.dp))
            SiteField(
                name,
                {
                    name = it
                    message = null
                    replace = false
                    deviceConflict = false
                },
                Modifier.fillMaxWidth(),
                enabled = !working,
                label = "用户名",
                leadingIcon = { ReaderIcon(R.drawable.ic_person, null) },
                keyboardOptions =
                    KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next),
            )
            Spacer(Modifier.height(12.dp))
            SiteField(
                password,
                {
                    password = it
                    message = null
                },
                Modifier.fillMaxWidth(),
                enabled = !working,
                label = "密码",
                leadingIcon = { ReaderIcon(R.drawable.ic_key, null) },
                trailingIcon = {
                    Action(
                        if (seePassword) R.drawable.ic_visibility_off else R.drawable.ic_visibility,
                        if (seePassword) "隐藏密码" else "显示密码",
                        muted,
                    ) {
                        seePassword = !seePassword
                    }
                },
                visualTransformation =
                    if (seePassword) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = if (code != null) ImeAction.Next else ImeAction.Done,
                    ),
                keyboardActions = KeyboardActions(onDone = { login() }),
            )
            code?.let { input ->
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    input,
                    {
                        code = it.take(32)
                        message = null
                    },
                    Modifier.fillMaxWidth(),
                    enabled = !working,
                    label = { Text("Telegram 绑定码") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    keyboardOptions =
                        KeyboardOptions(
                            capitalization = KeyboardCapitalization.Characters,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Done,
                        ),
                    keyboardActions = KeyboardActions(onDone = { login() }),
                    supportingText = {
                        val bot = rules.telegramBot?.takeIf { it.isNotBlank() }?.let { "@$it" }
                        Text("此账号需要首次绑定，请私聊 ${bot ?: "本站机器人"} 获取 12 位绑定码。")
                    },
                )
                TextButton(
                    onClick = {
                        code = null
                        message = null
                    },
                    enabled = !working,
                ) {
                    Text("已在别处绑定，返回普通登录")
                }
            }
            if (
                deviceConflict ||
                    replace ||
                    profiles.any { it.username == name && it.siteUrl == address }
            ) {
                TextButton({ if (replace) replace = false else confirm = true }) {
                    Text(if (replace) "将登记为新设备，点此取消" else "原设备已撤销？")
                }
            }
        }
        message?.let { Hint(it, Modifier.padding(top = 14.dp), colors.error) }
        if (
            rules == null &&
                showTrustSettings &&
                "://" !in address &&
                remember(address) { runCatching { normalizeOrigin("http://$address") }.isSuccess }
        ) {
            Hint("如果内网站点只提供 HTTP，请手动在地址前加 http://。", Modifier.padding(top = 8.dp))
        }
        Spacer(Modifier.height(if (liquid) 14.dp else 21.dp))
        ReaderButton(
            onClick = {
                when {
                    rules != null -> login()
                    address.isBlank() -> {
                        addressFocus.requestFocus()
                        message = "请输入站点地址，或轻点右侧图标扫码"
                    }
                    else -> connect()
                }
            },
            enabled =
                !working &&
                    if (rules == null) liquid || address.isNotBlank()
                    else name.isNotBlank() && password.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().heightIn(min = if (liquid) 56.dp else 52.dp),
        ) {
            if (connecting) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
            }
            Text(if (rules == null) "连接站点" else "登录", fontSize = 16.sp)
            Spacer(Modifier.width(8.dp))
            ReaderIcon(R.drawable.ic_arrow_forward, null, Modifier.size(19.dp))
        }
        if (rules == null && profiles.isNotEmpty()) {
            Spacer(Modifier.height(20.dp))
            Column(
                Modifier.fillMaxWidth()
                    .liquid(GlassKind.Panel, 22.dp)
                    .padding(if (liquid) 12.dp else 0.dp)
            ) {
                Section("最近使用")
                profiles.forEach { profile ->
                    val active = vm.accounts.vault.hasLogin(profile.id)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            RowItem(
                                R.drawable.ic_account_circle,
                                "${profile.site.name} · ${profile.username}",
                                profile.siteUrl,
                                if (active) "进入" else "登录",
                                insecure = profile.siteUrl.isLocalHttp,
                            ) {
                                if (active && !working)
                                    withConsent(profile.siteUrl) { vm.switch(profile) }
                                else if (!working) {
                                    address = profile.siteUrl
                                    name = profile.username
                                    ca = profile.ca
                                    connect()
                                }
                            }
                        }
                        RemoveProfileButton(vm, profile, enabled = !working) {
                            if (
                                address == profile.siteUrl &&
                                    (name == profile.username || name.isBlank())
                            ) {
                                changeSite()
                                address = ""
                                name = ""
                                ca = null
                            }
                        }
                    }
                }
            }
        } else if (rules == null) {
            if (!liquid) {
                Spacer(Modifier.height(42.dp))
                ListeningMark()
            }
        } else {
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (rules.registration in listOf("invite", "open") && !rules.maintenance)
                    TextButton({ form = "join" }, enabled = !working) { Text("注册账号") }
                if (expired) TextButton({ form = "renew" }, enabled = !working) { Text("积分续期") }
                TextButton({ form = "recover" }, enabled = !working) { Text("重设密码") }
            }
            if (rules.webPlayback == false) Hint("本站未开放在线播放。")
        }
    }
    if (target != null && rules != null)
        form?.let { mode ->
            if (mode == "renew")
                ExpiredMembership(address, target.api, name, password, { form = null }) {
                    form = null
                    expired = false
                    message = null
                    vm.notice("会员已续期，请重新登录")
                }
            else
                AccountForms(mode, address, target.api, rules, name, { form = null }) { user, text
                    ->
                    form = null
                    name = user
                    password = ""
                    code = null
                    message = null
                    vm.notice(text)
                }
        }
    if (scanning)
        SiteScanner({ scanning = false }) { origin ->
            if (origin != address) ca = null
            address = origin
            scanning = false
            message = null
        }
    if (confirm)
        Confirm(
            "登记为新设备",
            "占用新设备名额，旧记录留在原设备。",
            "使用新设备",
            { confirm = false },
        ) {
            replace = true
        }
    if (showCaptcha && target != null) {
        CaptchaDialog(address, target.api, "login", { showCaptcha = false }) { result ->
            showCaptcha = false
            login(result)
        }
    }
}

@Composable
private fun LoginFrame(
    vm: ReaderModel,
    about: () -> Unit,
    siteName: String?,
    empty: Boolean,
    form: @Composable (Boolean) -> Unit,
) {
    val liquid = glass.enabled
    // API 26 can deliver the previous activity's last keyboard inset on an in-place
    // upgrade. Only reserve IME space after focus enters this form.
    var formFocused by remember { mutableStateOf(false) }
    var appearance by rememberSaveable { mutableStateOf(false) }
    if (appearance) LoginAppearance(vm) { appearance = false }
    val tools: @Composable () -> Unit = {
        IconButton(about, Modifier.size(48.dp).liquid(reactive = true)) {
            ReaderIcon(R.drawable.ic_info, "关于 Audnext")
        }
        Spacer(Modifier.width(10.dp))
        IconButton({ appearance = true }, Modifier.size(48.dp).liquid(reactive = true)) {
            ReaderIcon(R.drawable.ic_palette, "主题与外观", Modifier.size(24.dp))
        }
    }
    val classicBackdrop =
        if (liquid) Modifier
        else
            Modifier.background(
                Brush.verticalGradient(
                    listOf(colors.secondaryContainer, colors.surface, colors.surface)
                )
            )
    BoxWithConstraints(Modifier.fillMaxSize().then(classicBackdrop)) {
        val roomy = maxHeight >= 660.dp && empty && siteName == null
        if (glass.clear) {
            GlassLogin(tools, siteName, empty, formFocused, { formFocused = it }) {
                form(false)
            }
            return@BoxWithConstraints
        }
        Column(
            Modifier.align(Alignment.TopCenter)
                .widthIn(max = 500.dp)
                .fillMaxWidth()
                .onFocusChanged { formFocused = it.hasFocus }
                .focusGroup()
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
                .then(if (formFocused) Modifier.imePadding() else Modifier)
                .verticalScroll(rememberScrollState())
                .padding(
                    horizontal = if (liquid) 23.dp else 25.dp,
                    vertical = if (liquid) 11.dp else 20.dp,
                )
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (!liquid) Logo(39.dp)
                Spacer(Modifier.weight(1f))
                tools()
            }
            if (liquid) {
                Spacer(
                    Modifier.height(
                        if (roomy) (this@BoxWithConstraints.maxHeight * .066f).coerceAtMost(88.dp)
                        else 6.dp
                    )
                )
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    GlassMark(if (roomy) 98.dp else 71.dp)
                }
            }
            Spacer(Modifier.height(if (liquid) 14.dp else 28.dp))
            val showWordmark = liquid && siteName == null
            Text(
                siteName ?: if (liquid) "Audnext" else "连接 Audnext 站点",
                modifier = Modifier.fillMaxWidth(),
                color = if (showWordmark) wordmarkColor else Color.Unspecified,
                textAlign = if (liquid) TextAlign.Center else TextAlign.Start,
                letterSpacing = if (showWordmark) (-1.35).sp else 0.sp,
                fontSize = if (showWordmark) 37.sp else 30.sp,
                lineHeight = if (showWordmark) 45.sp else 39.sp,
                fontWeight = if (showWordmark) FontWeight.SemiBold else FontWeight.Bold,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            form(roomy)
        }
    }
}

@Composable
private fun BoxWithConstraintsScope.GlassLogin(
    tools: @Composable () -> Unit,
    siteName: String?,
    empty: Boolean,
    focused: Boolean,
    focusChanged: (Boolean) -> Unit,
    form: @Composable () -> Unit,
) {
    val wide = maxWidth >= 620.dp && maxWidth > maxHeight
    val tall = siteName == null && empty
    val compact = maxWidth < 350.dp || LocalDensity.current.fontScale > 1.24f
    val inset = if (compact) 14.dp else 20.dp
    val height = maxHeight
    val width = if (wide) (maxWidth * .49f).coerceIn(336.dp, 464.dp) else 500.dp
    val toolbar = if (wide) 0.dp else 60.dp
    val safe = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val reserved = if (focused) safe.union(WindowInsets.ime) else safe
    val margin = 12.dp
    val horizon =
        if (wide) 0.dp else (height * (if (tall) .43f else .25f) - toolbar).coerceAtMost(302.dp)
    val word = maxWidth >= 200.dp + 96.dp * LocalDensity.current.fontScale
    Row(
        Modifier.align(Alignment.TopCenter)
            .fillMaxWidth()
            .windowInsetsPadding(safe.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
            .padding(start = inset, end = inset, top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!tall && !wide) Logo(40.dp, word = word)
        Spacer(Modifier.weight(1f))
        if (!wide) tools()
    }
    if (wide) {
        Box(
            Modifier.width(maxWidth - width).align(Alignment.CenterStart),
            contentAlignment = Alignment.Center,
        ) {
            WelcomeMark()
        }
    }
    val panel = if (glass.dark) Color(0xFF132E42) else Color(0xFFF4FCFF)
    Layout(
        modifier =
            Modifier.align(if (wide) Alignment.CenterEnd else Alignment.TopCenter)
                .widthIn(max = width)
                .fillMaxWidth()
                .onFocusChanged { focusChanged(it.hasFocus) }
                .focusGroup()
                .windowInsetsPadding(reserved)
                .padding(top = toolbar)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = inset, vertical = margin),
        content = {
            // Only the background feeds this surface. Never sample credential fields.
            Column(
                Modifier.fillMaxWidth().liquid(GlassKind.Frost, 28.dp, tint = panel).padding(inset)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        siteName ?: "登录站点",
                        Modifier.weight(1f),
                        fontSize = if (compact) 23.sp else 26.sp,
                        lineHeight = 32.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (wide) tools()
                }
                if (siteName == null) {
                    Hint("连接你的有声书站点，在不同设备间接着听。", Modifier.padding(top = 6.dp))
                }
                Spacer(Modifier.height(if (siteName == null) 2.dp else 6.dp))
                CompositionLocalProvider(
                    LocalGlass provides glass.copy(wallpaper = null, softWallpaper = null)
                ) {
                    form()
                }
            }
            if (!wide && tall) WelcomeMark()
        },
    ) { content, constraints ->
        val card = content[0].measure(constraints)
        val room =
            (height - toolbar).roundToPx() -
                reserved.getTop(this) -
                reserved.getBottom(this) -
                2 * margin.roundToPx() -
                card.height
        val gap = minOf(horizon.roundToPx(), room).coerceAtLeast(0)
        val mark = content.getOrNull(1)?.measure(constraints.copy(minWidth = 0))
        layout(card.width, card.height + gap) {
            if (mark != null && mark.height + 12.dp.roundToPx() <= gap)
                mark.placeRelative((card.width - mark.width) / 2, (gap - mark.height) / 2)
            card.placeRelative(0, gap)
        }
    }
}

@Composable
private fun WelcomeMark() {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        GlassMark(108.dp)
        Text(
            "Audnext",
            Modifier.padding(top = 12.dp),
            color = wordmarkColor,
            fontWeight = FontWeight.Bold,
            fontSize = 35.sp,
            lineHeight = 43.sp,
            letterSpacing = (-1.35).sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun ListeningMark() {
    Row(
        Modifier.fillMaxWidth().height(92.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val heights =
            listOf(
                5,
                10,
                16,
                8,
                6,
                16,
                28,
                37,
                19,
                10,
                23,
                42,
                59,
                38,
                22,
                11,
                27,
                39,
                55,
                77,
                60,
                21,
                9,
                16,
                36,
                51,
                34,
                23,
                12,
                20,
                27,
                17,
                9,
                8,
                13,
                9,
                5,
            )
        heights.forEachIndexed { index, height ->
            Box(
                Modifier.width(3.dp)
                    .height(height.dp)
                    .background(
                        if (index == 19) Color(0xFFE57442)
                        else colors.primary.copy(alpha = .13f + height / 180f),
                        CircleShape,
                    )
            )
        }
    }
}
