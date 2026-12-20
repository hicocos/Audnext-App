package com.audnext.reader.feature

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.audnext.reader.core.json
import com.audnext.reader.data.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.JsonObject

internal fun captchaPage(template: String, options: JsonObject): String =
    template.replace(
        "__CHALLENGE__",
        options
            .toString()
            .replace("<", "\\u003c")
            .replace("\u2028", "\\u2028")
            .replace("\u2029", "\\u2029"),
    )

/**
 * Only public settings enter the sandbox. The WebView has no Android bridge or account credentials.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CaptchaDialog(
    host: String,
    ca: String?,
    scene: String,
    dismiss: () -> Unit,
    incompatible: (() -> Unit)? = null,
    success: (JsonObject) -> Unit,
) {
    val context = LocalContext.current
    var attempt by remember(host, ca, scene) { mutableIntStateOf(0) }
    // A retry must not recreate the previous WebView with an expired challenge.
    val challenge =
        fetch(host, ca, scene, attempt) {
            withContext(Dispatchers.IO) {
                val template =
                    context.assets.open("geetest.html").bufferedReader().use { it.readText() }
                captchaPage(template, publicApi(host, ca).captchaOptions(host, scene))
            }
        }
    Dialog(dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth().padding(12.dp), shape = round) {
            Column {
                Row(
                    Modifier.padding(start = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("人机验证", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    Action(Icons.Rounded.Close, "取消验证", onClick = dismiss)
                }
                challenge.Content { html ->
                    var browser by remember { mutableStateOf<WebView?>(null) }
                    var failure by remember {
                        mutableStateOf(
                            if (WebView.getCurrentWebViewPackage() == null)
                                "请安装或启用 Android 系统 WebView 后重试"
                            else null
                        )
                    }
                    val callback by rememberUpdatedState(success)
                    val onDismiss by rememberUpdatedState(dismiss)
                    val onIncompatible by rememberUpdatedState(incompatible)
                    if (failure != null) {
                        StatusPanel("验证未完成", failure, Icons.Outlined.CloudOff, "重试") { attempt++ }
                    } else {
                        AndroidView(
                            factory = { context ->
                                WebView(context).apply {
                                    settings.javaScriptEnabled = true
                                    settings.allowContentAccess = false
                                    settings.allowFileAccess = false
                                    settings.domStorageEnabled = false
                                    webViewClient =
                                        object : WebViewClient() {
                                            override fun shouldOverrideUrlLoading(
                                                view: WebView,
                                                request: WebResourceRequest,
                                            ) = request.isForMainFrame
                                        }
                                    loadDataWithBaseURL("$host/", html, "text/html", "UTF-8", null)
                                    browser = this
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(425.dp),
                            onRelease = {
                                browser = null
                                it.stopLoading()
                                it.destroy()
                            },
                        )
                    }
                    LaunchedEffect(browser) {
                        val web = browser ?: return@LaunchedEffect
                        var done = false
                        repeat(480) {
                            delay(250)
                            if (done) return@LaunchedEffect
                            web.evaluateJavascript("window.proof || null") { raw ->
                                if (!done && browser === web && raw != null && raw != "null") {
                                    done = true
                                    val proof = runCatching {
                                        json.parseToJsonElement(raw) as? JsonObject
                                    }.getOrNull()
                                    when {
                                        raw == "\"closed\"" -> onDismiss()
                                        raw == "\"mode\"" ->
                                            onIncompatible?.invoke()
                                                ?: run { failure = "站点要求无感验证，请检查验证设置" }
                                        proof?.isCaptchaProof() == true -> callback(proof)
                                        else -> failure = "请检查网络后重新验证"
                                    }
                                }
                            }
                        }
                        if (!done) failure = "验证超时，请重试"
                    }
                }
            }
        }
    }
}
