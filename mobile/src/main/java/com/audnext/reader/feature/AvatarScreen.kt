package com.audnext.reader.feature

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toBitmap
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Scale
import com.audnext.reader.data.*
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

internal data class SquareFrame(
    val center: Offset,
    val zoom: Float = 1f,
) {
    fun edge(image: Bitmap) =
        (minOf(image.width, image.height) / zoom).roundToInt().coerceAtLeast(1)

    fun change(image: Bitmap, newZoom: Float, offset: Offset = Offset.Zero): SquareFrame {
        val next = copy(zoom = newZoom.coerceIn(1f, 4f))
        val half = next.edge(image) / 2f
        return next.copy(
            center =
                Offset(
                    (center.x - offset.x).coerceIn(half, image.width - half),
                    (center.y - offset.y).coerceIn(half, image.height - half),
                )
        )
    }

    fun bounds(image: Bitmap): Rect {
        val length = edge(image)
        val left = (center.x - length / 2f).roundToInt().coerceIn(0, image.width - length)
        val top = (center.y - length / 2f).roundToInt().coerceIn(0, image.height - length)
        return Rect(left, top, left + length, top + length)
    }

    /** Re-encode only the selected crop, discarding EXIF and the original file metadata. */
    fun jpeg(source: Bitmap, side: Int = 256, limit: Int = 128 * 1024): ByteArray {
        val small = createBitmap(side, side)
        try {
            android.graphics.Canvas(small).apply {
                drawColor(android.graphics.Color.WHITE)
                drawBitmap(
                    source,
                    bounds(source),
                    Rect(0, 0, side, side),
                    Paint(Paint.FILTER_BITMAP_FLAG),
                )
            }
            for (quality in listOf(92, 85, 75, 63)) {
                val result = ByteArrayOutputStream()
                if (
                    small.compress(Bitmap.CompressFormat.JPEG, quality, result) &&
                        result.size() <= limit
                ) {
                    return result.toByteArray()
                }
            }
            error("无法生成合适大小的图片，请更换图片")
        } finally {
            small.recycle()
        }
    }
}

@Composable
internal fun AvatarScreen() {
    val r = reader
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val id = r.account?.avatarId
    var selected by remember { mutableStateOf<Uri?>(null) }
    var busy by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var captcha by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val picker =
        rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
            if (uri != null) {
                selected = uri
                message = null
            }
        }
    val photo =
        fetch(selected) {
            val uri = selected ?: return@fetch null
            require(uri.scheme == "content") { "请从系统照片选择器中选择图片" }
            val request =
                ImageRequest.Builder(context)
                    .data(uri)
                    .size(1200, 1200)
                    .scale(Scale.FIT)
                    .memoryCachePolicy(CachePolicy.DISABLED)
                    .diskCachePolicy(CachePolicy.DISABLED)
                    .allowHardware(false)
                    .build()
            val loaded =
                r.connection.images.execute(request) as? SuccessResult ?: error("图片读取失败，请重选")
            withContext(Dispatchers.Default) { loaded.drawable.toBitmap() }
        }
    val image = photo.value
    var frame by
        remember(image) {
            mutableStateOf(SquareFrame(Offset((image?.width ?: 0) / 2f, (image?.height ?: 0) / 2f)))
        }
    fun save(proof: JsonObject? = null) {
        if (busy || image == null) return
        busy = true
        message = null
        val crop = frame
        scope.launch {
            attempt {
                val body = withContext(Dispatchers.Default) { crop.jpeg(image) }
                val permit =
                    r.api.requestAvatar(
                        buildJsonObject { if (proof != null) put("geetest", proof) }
                    )
                val result =
                    r.api.uploadAvatar(
                        permit.uploadToken,
                        body.toRequestBody("image/jpeg".toMediaType()),
                    )
                r.connection.status.update { it?.copy(avatarId = result.avatarId) }
            }
                .onSuccess {
                    selected = null
                    r.notice("头像已更新")
                    r.back()
                }
                .onFailure { error ->
                    if (error is ApiFailure && error.code == "GEETEST_REQUIRED") captcha = true
                    else message = error.explain()
                }
            busy = false
        }
    }
    Column {
        Header("设置头像")
        Column(
            Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = indent, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(15.dp),
        ) {
            val preview =
                Modifier.size(204.dp).clip(CircleShape).background(colors.primaryContainer)
            if (image == null) {
                Box(preview, contentAlignment = Alignment.Center) {
                    when {
                        photo.busy -> CircularProgressIndicator()
                        id != null ->
                            AsyncImage(
                                resourceUrl(r.connection.site, "/api/v1/me/avatar/$id"),
                                "当前头像",
                                r.connection.images,
                                Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                        else ->
                            Text(
                                r.connection.profile.username.take(1).uppercase(),
                                fontSize = 55.sp,
                                color = colors.primary,
                            )
                    }
                }
            } else {
                CropPreview("头像", image, preview, busy, frame) { frame = it }
            }
            (message ?: photo.error)?.let { Hint(it, color = colors.error) }
            if (image != null) {
                ReaderButton({ save() }, Modifier.fillMaxWidth(), enabled = !busy) {
                    Text(if (busy) "上传中…" else "保存头像")
                }
            }
            FilledTonalButton(
                {
                    picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
                },
                Modifier.fillMaxWidth(),
                enabled = !busy,
            ) {
                Text(if (image != null) "重新选择" else "从相册选择")
            }
            Hint("保存时只上传裁剪后的 256 × 256 像素头像。")
            if (id != null)
                TextButton({ deleting = true }, enabled = !busy) {
                    Text("恢复默认头像", color = colors.error)
                }
        }
    }
    if (deleting)
        Confirm(
            "恢复默认头像",
            "同时移除其他设备上的头像。",
            "恢复默认",
            { deleting = false },
        ) {
            busy = true
            scope.launch {
                attempt { r.api.removeAvatar() }
                    .onSuccess {
                        r.connection.status.update { it?.copy(avatarId = null) }
                        selected = null
                        r.notice("已恢复默认头像")
                    }
                    .onFailure { message = it.explain() }
                busy = false
            }
        }
    if (captcha)
        CaptchaDialog(r.connection.site, r.connection.profile.ca, "avatar", { captcha = false }) {
            captcha = false
            save(it)
        }
}

@Composable
internal fun CropPreview(
    label: String,
    image: Bitmap,
    modifier: Modifier,
    busy: Boolean,
    frame: SquareFrame,
    update: (SquareFrame) -> Unit,
) {
    val live by rememberUpdatedState(frame)
    val setFrame by rememberUpdatedState(update)
    val bitmap = remember(image) { image.asImageBitmap() }
    Canvas(
        modifier
            .semantics { contentDescription = "${label}裁剪预览" }
            .pointerInput(image, busy) {
                if (!busy)
                    detectTransformGestures { _, pan, zoom, _ ->
                        setFrame(
                            live.change(
                                image,
                                live.zoom * zoom,
                                pan * (live.edge(image).toFloat() / size.width),
                            )
                        )
                    }
            }
    ) {
        val crop = frame.bounds(image)
        drawImage(
            bitmap,
            srcOffset = IntOffset(crop.left, crop.top),
            srcSize = IntSize(crop.width(), crop.height()),
            dstSize = IntSize(size.width.toInt(), size.height.toInt()),
        )
    }
    Hint("拖动图片调整位置，双指缩放或使用下方滑块。")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.ZoomOut, null)
        Slider(
            frame.zoom,
            { setFrame(frame.change(image, it)) },
            modifier = Modifier.weight(1f).semantics { contentDescription = "${label}缩放" },
            valueRange = 1f..4f,
            enabled = !busy,
        )
        Icon(Icons.Outlined.ZoomIn, null)
    }
}
