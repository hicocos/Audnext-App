package com.audnext.reader

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.ui.geometry.Offset
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.audnext.reader.core.json
import com.audnext.reader.data.isCaptchaProof
import com.audnext.reader.feature.SquareFrame
import com.audnext.reader.feature.captchaPage
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AvatarScreenTest {
    @Test
    fun onlyTheCroppedSquareIsUploaded() {
        val source = Bitmap.createBitmap(900, 360, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.BLUE)
        val frame = SquareFrame(Offset(450f, 180f)).change(source, 2f, Offset(-900f, 0f))
        assertEquals(source.width, frame.bounds(source).right)
        val jpeg = frame.jpeg(source)
        assertTrue(jpeg.size <= 128 * 1024)
        val result = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
        assertEquals(256, result.width)
        assertEquals(256, result.height)
        assertTrue(Color.blue(result.getPixel(128, 128)) > 245)
    }

    @Test
    fun slideMayPresentAChallengeAndReturnOneCompleteResult() {
        val result = json.parseToJsonElement(runWidget("slide")).jsonObject
        assertTrue(result.isCaptchaProof())
        assertEquals(JsonPrimitive("1700000000"), result["gen_time"])
    }

    @Test
    fun invisibleModeRejectsAnUnexpectedInteractiveChallenge() {
        assertEquals("\"mode\"", runWidget("invisible"))
    }

    // Exercise the real sandbox and MessageChannel without making any network requests.
    @SuppressLint("SetJavaScriptEnabled")
    private fun runWidget(mode: String): String {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeNotNull(WebView.getCurrentWebViewPackage())
        val template = context.assets.open("geetest.html").bufferedReader().use { it.readText() }
        val html =
            captchaPage(
                template,
                buildJsonObject {
                    put("mode", mode)
                    putJsonObject("options") {
                        put("timeout", 5000)
                        put("riskType", "test-value")
                    }
                },
            )
        val fixture =
            """
            function initGeetest4(options, init) {
              if (options.riskType !== "test-value" || parent === window) return options.onError()
              try { parent.document; return options.onError() } catch (_) {}
              let success, next
              init({
                onError() {}, onClose() {}, onReady(f) { f() },
                onSuccess(f) { success = f }, onNextReady(f) { next = f },
                showCaptcha() { next(); success(); success() },
                getValidate() { return {lot_number:"test", captcha_output:"out", pass_token:"value", gen_time:1700000000} }
              })
            }
            """
                .trimIndent()
        lateinit var view: WebView
        val result = CompletableFuture<String>()
        instrumentation.runOnMainSync {
            view = WebView(context)
            view.settings.javaScriptEnabled = true
            view.webViewClient =
                object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView,
                        request: WebResourceRequest,
                    ): WebResourceResponse {
                        val body =
                            if (request.url.toString() == "https://static.geetest.com/v4/gt4.js")
                                fixture
                            else ""
                        return WebResourceResponse(
                            "application/javascript",
                            "UTF-8",
                            body.byteInputStream(),
                        )
                    }

                    override fun onPageFinished(view: WebView, url: String) {
                        fun poll() {
                            if (result.isDone) return
                            view.evaluateJavascript("window.proof || null") { value ->
                                if (value == "null")
                                    Handler(Looper.getMainLooper()).postDelayed({ poll() }, 50)
                                else result.complete(value)
                            }
                        }
                        poll()
                    }
                }
            view.loadDataWithBaseURL("https://books.example.org/", html, "text/html", "UTF-8", null)
        }
        return try {
            result.get(15, TimeUnit.SECONDS)
        } finally {
            result.cancel(false)
            instrumentation.runOnMainSync { view.destroy() }
        }
    }
}
