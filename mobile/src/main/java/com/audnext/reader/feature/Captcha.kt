@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.audnext.reader.core.json
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/**
 * Separate verification surface. Only public challenge settings go into the WebView. Read its one-shot result without
 * exposing any Android bridge or credentials to scripts.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CaptchaDialog(
    host: String,
    ca: String?,
    scene: String,
    dismiss: () -> Unit,
    success: (JsonObject) -> Unit,
) {
    val challenge =
        fetch(host, scene) {
            val api = withContext(Dispatchers.IO) { publicApi(host, ca) }
            val rules = api.site().geetest ?: error("站点未开启验证，请重新登录")
            val config = rules.scenes[scene] ?: error("站点已变更验证设置，请重试")
            val params =
                if (config.mode == "smart") Challenge(config.captchaId, "smart")
                else api.challenge(mapOf("scene" to scene))
            val options = buildJsonObject {
                put("captchaId", params.captchaId)
                put("product", "bind")
                put("protocol", "https://")
                params.riskType?.let { put("riskType", it) }
                if (rules.language != "auto") put("language", rules.language)
                put("timeout", rules.timeoutMs)
                put("hideSuccess", rules.hideSuccess)
                putJsonObject("mask") { put("outside", rules.outsideClose) }
            }
                .toString()
                .replace("<", "\\u003c")
            """<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
            <meta name="referrer" content="no-referrer">
            <body style="font-family:sans-serif;text-align:center;padding-top:60px">正在加载验证…
            <script>
            window.proof = null;
            function failed() { window.proof = "failed"; }
            </script>
            <script src="https://static.geetest.com/v4/gt4.js" onerror="failed()"></script>
            <script>
            try {
              initGeetest4(Object.assign($options,{onError:failed,offlineCb:failed}), function(widget){
                widget.onSuccess(function() {
                  const result=widget.getValidate();
                  if(!result)return failed();
                  window.proof = {lot_number: result.lot_number,captcha_output: result.captcha_output,
                    pass_token: result.pass_token,gen_time:String(result.gen_time)};
                });
                widget.onClose(function(){window.proof="closed"});
                widget.onError(failed);
                widget.onReady(function(){ widget.showCaptcha(); });
              });
            } catch(_) { failed(); }
            </script></body>"""
        }
    Dialog(dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth().padding(12.dp), shape = round) {
            Column {
                Row(Modifier.padding(start = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("人机验证", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    Action(Icons.Rounded.Close, "取消验证", onClick = dismiss)
                }
                challenge.Content { html ->
                    var browser by remember { mutableStateOf<WebView?>(null) }
                    var failure by remember { mutableStateOf(false) }
                    val callback by rememberUpdatedState(success)
                    if (failure) {
                        StatusPanel("验证加载失败", "请检查网络后重新验证", Icons.Outlined.CloudOff, "重试") {
                            failure = false
                            challenge.reload()
                        }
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
                                    val proof = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
                                    when {
                                        raw == "\"closed\"" -> dismiss()
                                        proof != null &&
                                            proof.keys ==
                                                setOf("lot_number", "captcha_output", "pass_token", "gen_time") ->
                                            callback(proof)
                                        else -> failure = true
                                    }
                                }
                            }
                        }
                        failure = true
                    }
                }
            }
        }
    }
}
