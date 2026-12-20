@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

@Composable
fun FormInput(
    value: String,
    title: String,
    secret: Boolean = false,
    kind: KeyboardType = KeyboardType.Text,
    maxLength: Int = 1024,
    enabled: Boolean = true,
    onChange: (String) -> Unit,
) {
    var shown by remember { mutableStateOf(false) }
    OutlinedTextField(
        value,
        { onChange(it.take(maxLength)) },
        modifier = Modifier.padding(vertical = 5.dp).fillMaxWidth(),
        enabled = enabled,
        label = { Text(title) },
        singleLine = true,
        shape = RoundedCornerShape(15.dp),
        trailingIcon =
            if (!secret) null
            else
                ({
                    Action(
                        if (shown) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        if (shown) "隐藏内容" else "显示内容",
                        muted,
                    ) {
                        shown = !shown
                    }
                }),
        keyboardOptions =
            KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else kind),
        visualTransformation =
            if (secret && !shown) PasswordVisualTransformation() else VisualTransformation.None,
    )
}

@Composable
fun AccountForms(
    mode: String,
    address: String,
    ca: String?,
    rules: Site,
    startName: String,
    close: () -> Unit,
    onDone: (String, String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var username by remember { mutableStateOf(startName) }
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf("") }
    var telegram by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var emailCode by remember { mutableStateOf("") }
    var recoveryCode by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var captcha by remember { mutableStateOf<String?>(null) }
    var cooldown by remember { mutableIntStateOf(0) }

    fun submit(action: String, proof: JsonObject? = null) {
        if (saving) return
        saving = true
        focus.clearFocus()
        status = null
        problem = null
        scope.launch {
            attempt {
                val api = withContext(Dispatchers.IO) { publicApi(address, ca) }
                val request = buildJsonObject {
                    if (action != "registration_code") {
                        val user = username.trim()
                        require(user.isNotEmpty()) { "请填写用户名" }
                        val minLength = if (action == "recover") 9 else 6
                        require(password.codePointCount(0, password.length) >= minLength) {
                            "密码至少 $minLength 个字符"
                        }
                        require(password == confirmation) { "两次输入的密码不一致" }
                        put("username", user)
                        put("password", password)
                    }
                    if (action == "recover") {
                        require(recoveryCode.trim().matches(Regex("[A-Za-z0-9_-]{43}"))) {
                            "请填写完整的恢复码"
                        }
                        put("code", recoveryCode.trim())
                    } else {
                        if (rules.registration == "invite")
                            require(invite.isNotBlank()) { "需要填写邀请码" }
                        if (invite.isNotBlank()) put("invite", invite.trim())
                        if (rules.telegramBot != null) {
                            require(telegram.isNotBlank()) { "需要填写 Telegram 绑定码" }
                            putJsonObject("telegram") { put("code", telegram.trim()) }
                        }
                        if (rules.registrationEmailRequired) {
                            require(email.contains('@')) { "请填写邮箱" }
                            put("email", email.trim())
                            if (action == "join") {
                                require(emailCode.length == 6) { "请填写六位邮箱验证码" }
                                put("email_code", emailCode)
                            }
                        }
                    }
                    proof?.let { put("geetest", it) }
                }
                when (action) {
                    "registration_code" -> {
                        api.registrationCode(address, request)
                        cooldown = 60
                        status = "验证码已发送，请检查邮箱。"
                    }
                    "join" -> {
                        api.register(address, request)
                        onDone(username.trim(), "账号已创建，请登录。")
                    }
                    "recover" -> {
                        api.recover(address, request)
                        onDone(username.trim(), "密码已重设，请使用新密码登录。")
                    }
                }
            }
                .onFailure {
                    if (it is ApiFailure && it.code == "GEETEST_REQUIRED") captcha = action
                    else problem = it.explain()
                }
            saving = false
        }
    }
    LaunchedEffect(cooldown) {
        if (cooldown > 0) {
            delay(1000)
            cooldown--
        }
    }
    val register = mode == "join"
    Sheet(if (register) "注册读者账号" else "重设密码", { if (!saving) close() }) {
        Column(Modifier.verticalScroll(rememberScrollState()).imePadding()) {
            Hint(if (register) "用户名和密码各至少 6 个字符，均不能包含汉字。" else "使用管理员为你签发的恢复码设置新密码，新密码至少 9 个字符。")
            FormInput(username, "用户名", maxLength = 128, enabled = !saving) { username = it }
            if (register) {
                FormInput(
                    invite,
                    if (rules.registration == "invite") "邀请码" else "邀请码（可选）",
                    secret = true,
                    maxLength = 43,
                    enabled = !saving,
                ) {
                    invite = it
                }
                if (rules.telegramBot != null) {
                    Hint("先向 @${rules.telegramBot} 获取绑定码。")
                    FormInput(
                        telegram,
                        "Telegram 绑定码",
                        secret = true,
                        maxLength = 32,
                        enabled = !saving,
                    ) {
                        telegram = it
                    }
                }
                if (rules.registrationEmailRequired) {
                    FormInput(
                        email,
                        "邮箱",
                        kind = KeyboardType.Email,
                        maxLength = 254,
                        enabled = !saving,
                    ) {
                        if (email != it) emailCode = ""
                        email = it
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(Modifier.weight(1f)) {
                            FormInput(
                                emailCode,
                                "验证码",
                                kind = KeyboardType.NumberPassword,
                                maxLength = 6,
                                enabled = !saving,
                            ) {
                                emailCode = it.filter(Char::isDigit)
                            }
                        }
                        TextButton(
                            { submit("registration_code") },
                            enabled = !saving && cooldown == 0 && email.isNotBlank(),
                        ) {
                            Text(if (cooldown == 0) "发送验证码" else "$cooldown 秒后重发")
                        }
                    }
                }
            } else
                FormInput(recoveryCode, "管理员提供的恢复码", true, maxLength = 43, enabled = !saving) {
                    recoveryCode = it
                }
            FormInput(password, if (register) "密码" else "新密码", true, enabled = !saving) {
                password = it
            }
            FormInput(confirmation, "再次输入密码", true, enabled = !saving) { confirmation = it }
            status?.let { Hint(it, color = colors.primary) }
            problem?.let { Hint(it, color = colors.error) }
            ReaderButton(
                { submit(mode) },
                enabled = !saving && password.isNotEmpty() && username.isNotBlank(),
                modifier = Modifier.padding(top = 14.dp).fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text(if (saving) "正在提交…" else if (register) "创建账号" else "重设密码")
            }
        }
    }
    captcha?.let { scene ->
        CaptchaDialog(address, ca, scene, { captcha = null }) {
            captcha = null
            submit(scene, it)
        }
    }
}

@Composable
fun ExpiredMembership(
    address: String,
    ca: String?,
    username: String,
    password: String,
    close: () -> Unit,
    extended: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var wallet by remember { mutableStateOf<Wallet?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var order by remember { mutableStateOf<Redeem?>(null) }
    var checkout by remember { mutableStateOf<Redeem?>(null) }
    var captcha by remember { mutableStateOf(false) }
    val key = remember { newId() }
    fun request(redeem: Redeem?, proof: JsonObject? = null) {
        if (busy) return
        busy = true
        scope.launch {
            attempt {
                val api = withContext(Dispatchers.IO) { publicApi(address, ca) }
                val body = buildJsonObject {
                    put("username", username.trim())
                    put("password", password)
                    if (redeem != null) {
                        put("days", redeem.days)
                        put("max_points", redeem.maxPoints)
                    }
                    proof?.let { put("geetest", it) }
                }
                if (redeem == null) wallet = api.points(address, body)
                else {
                    api.extend(address, body, key)
                    extended()
                }
            }
                .onFailure {
                    if (it is ApiFailure && it.code == "GEETEST_REQUIRED") {
                        checkout = redeem
                        captcha = true
                    } else problem = it.explain()
                }
            busy = false
        }
    }
    LaunchedEffect(Unit) { request(null) }
    Sheet("积分续期", { if (!busy) close() }) {
        if (busy) Pending()
        problem?.let { Hint(it, color = colors.error) }
        wallet?.let { w ->
            Hint("可用积分  ${w.balance} 分")
            if (w.enabled) {
                listOf(7, 30, 365).forEach { days ->
                    val cost = w.cost(days)
                    RowItem(Icons.Outlined.EventAvailable, "续期 $days 天", value = "$cost 积分") {
                        if (w.balance < cost) problem = "积分不足，请联系管理员。"
                        else if (!busy) order = Redeem(days, cost)
                    }
                }
            } else Hint("站点尚未开启积分续期，请联系管理员。")
        }
    }
    order?.let {
        Confirm(
            "确认续期",
            "将扣除最多 ${it.maxPoints} 积分，延长 ${it.days} 天有效期。",
            "确认续期",
            { order = null },
        ) {
            request(it)
        }
    }
    if (captcha)
        CaptchaDialog(address, ca, "login", { captcha = false }) {
            captcha = false
            request(checkout, it)
        }
}
