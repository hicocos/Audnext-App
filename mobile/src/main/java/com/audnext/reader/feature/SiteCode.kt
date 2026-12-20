@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as Pixel
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import java.util.concurrent.Executors
import kotlinx.coroutines.*
import kotlinx.coroutines.guava.await

/** Only fill the address field. A QR scan never triggers network or login on its own. */
internal fun siteFromCode(text: String): String {
    val url = text.trim()
    require(
        url.length in 9..768 &&
            url.startsWith("https://", ignoreCase = true) &&
            url.none(Char::isWhitespace) &&
            url.substring(8).trimEnd('/').none { it in "/?#@\\" }
    ) {
        "请扫描只含 HTTPS 站点地址的二维码"
    }
    return normalizeOrigin(url)
}

private fun decodeQr(source: LuminanceSource): String? =
    try {
        QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)))?.text
    } catch (_: ReaderException) {
        null
    }

private fun scanFrame(frame: ImageProxy): String? {
    val plane = frame.planes.firstOrNull() ?: return null
    if (plane.pixelStride != 1) return null
    val bytes = ByteArray(plane.rowStride * frame.height)
    val data = plane.buffer
    data.get(bytes, 0, minOf(data.remaining(), bytes.size))
    return decodeQr(
        PlanarYUVLuminanceSource(
            bytes,
            plane.rowStride,
            frame.height,
            0,
            0,
            frame.width,
            frame.height,
            false,
        )
    )
}

@Composable
fun SiteScanner(close: () -> Unit, onSite: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var problem by remember { mutableStateOf<String?>(null) }
    var reading by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    val ask =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
            granted = allowed
            if (!allowed) problem = "可以从图片读取二维码，或返回手动填写站点地址。"
        }
    fun accept(code: String) {
        if (done) return
        runCatching { siteFromCode(code) }
            .onSuccess {
                done = true
                onSite(it)
            }
            .onFailure { problem = it.explain() }
    }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null)
                scope.launch {
                    reading = true
                    attempt {
                        withContext(Dispatchers.IO) {
                            val options =
                                BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            context.contentResolver.openInputStream(uri)?.use {
                                BitmapFactory.decodeStream(it, null, options)
                            }
                            check(options.outWidth > 0 && options.outHeight > 0) { "无法打开所选图片" }
                            while (
                                maxOf(options.outWidth, options.outHeight) /
                                    options.inSampleSize.coerceAtLeast(1) > 1800
                            ) options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
                            options.inJustDecodeBounds = false
                            val bitmap =
                                context.contentResolver.openInputStream(uri)?.use {
                                    BitmapFactory.decodeStream(it, null, options)
                                } ?: error("无法读取图片")
                            val pixels = IntArray(bitmap.width * bitmap.height)
                            bitmap.getPixels(
                                pixels,
                                0,
                                bitmap.width,
                                0,
                                0,
                                bitmap.width,
                                bitmap.height,
                            )
                            val src = RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
                            bitmap.recycle()
                            decodeQr(src) ?: error("图片里没有可识别的二维码")
                        }
                    }
                        .onSuccess { accept(it) }
                        .onFailure { problem = it.explain() }
                    reading = false
                }
        }
    Sheet("扫码添加站点", close) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Hint("扫描站点地址二维码")
            if (granted) {
                val view = remember {
                    PreviewView(context).apply {
                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    }
                }
                AndroidView(
                    { view },
                    Modifier.padding(vertical = 12.dp).fillMaxWidth().height(288.dp).clip(round),
                )
                LaunchedEffect(view) {
                    val executor = Executors.newSingleThreadExecutor()
                    val analysis =
                        ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()
                    val preview =
                        Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                    var provider: ProcessCameraProvider? = null
                    try {
                        provider = ProcessCameraProvider.getInstance(context).await()
                        analysis.setAnalyzer(executor) { frame ->
                            try {
                                val raw = scanFrame(frame)
                                if (raw != null) scope.launch { accept(raw) }
                            } finally {
                                frame.close()
                            }
                        }
                        provider.bindToLifecycle(
                            lifecycle,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            analysis,
                        )
                        awaitCancellation()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        problem = "无法使用后置摄像头，可从相册选择二维码。"
                    } finally {
                        analysis.clearAnalyzer()
                        provider?.unbind(preview, analysis)
                        executor.shutdown()
                    }
                }
            } else {
                Button(
                    { ask.launch(Manifest.permission.CAMERA) },
                    Modifier.fillMaxWidth().padding(vertical = 12.dp),
                ) {
                    Icon(Icons.Outlined.PhotoCamera, null)
                    Text(" 使用相机扫码")
                }
            }
            problem?.let { Hint(it, color = colors.error) }
            OutlinedButton(
                { picker.launch("image/*") },
                Modifier.fillMaxWidth(),
                enabled = !reading,
            ) {
                Text(if (reading) "正在读取…" else "从图片识别")
            }
        }
    }
}

@Composable
fun PublicSiteCode(origin: String, close: () -> Unit) {
    Sheet("站点二维码", close) {
        val code =
            fetch(origin) {
                withContext(Dispatchers.Default) {
                    val matrix = QRCodeWriter().encode(origin, BarcodeFormat.QR_CODE, 640, 640)
                    val pixels =
                        IntArray(matrix.width * matrix.height) {
                            if (matrix.get(it % matrix.width, it / matrix.width))
                                Pixel.rgb(0, 58, 51)
                            else Pixel.WHITE
                        }
                    Bitmap.createBitmap(
                            pixels,
                            matrix.width,
                            matrix.height,
                            Bitmap.Config.ARGB_8888,
                        )
                        .asImageBitmap()
                }
            }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        ) {
            code.Content { bitmap -> Image(bitmap, "站点二维码", Modifier.size(244.dp).clip(round)) }
            Text(origin, Modifier.padding(12.dp), fontWeight = FontWeight.SemiBold)
            Hint("仅包含站点地址，其他设备扫码后仍需登录。")
        }
    }
}
