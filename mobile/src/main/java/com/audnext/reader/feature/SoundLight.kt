package com.audnext.reader.feature

import android.graphics.BlurMaskFilter
import android.graphics.LinearGradient
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.audnext.reader.domain.fraction
import com.audnext.reader.playback.LevelHistory
import com.audnext.reader.playback.PlayState
import com.audnext.reader.playback.reflectionLevel
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@Stable
internal class SoundLight(val item: String, val version: String?) {
    var history by mutableLongStateOf(0L)
    val intensity
        get() = reflectionLevel(history)
}

internal val LocalSoundLight = compositionLocalOf<SoundLight?> { null }

/** Sampling lives only as long as a foreground, actively playing book. */
@Composable
internal fun rememberSoundLight(r: Reader, visible: Boolean): SoundLight? {
    val ui = glass
    if (!visible || !ui.clear || !ui.motion || !ui.options.soundLight) return null
    val playback = r.controls.state.collectAsStateWithLifecycle()
    val active by
        remember(r, playback) {
            derivedStateOf {
                val state = playback.value
                state.book?.takeIf {
                    state.owner == r.id &&
                        state.itemId == it.itemId &&
                        state.playing &&
                        !state.finished &&
                        state.error == null &&
                        state.preparing == null
                }
            }
        }
    val book = active ?: return null
    val light =
        remember(r, book.itemId, book.mediaVersionId) {
            SoundLight(book.itemId, book.mediaVersionId)
        }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val levels = r.controls.hub.levels
    LaunchedEffect(light, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val window = LevelHistory()
            levels.observer = window
            try {
                while (isActive) {
                    delay(50)
                    light.history = window.current(System.nanoTime())
                }
            } finally {
                if (levels.observer === window) levels.observer = null
                light.history = 0
            }
        }
    }
    return light
}

@Composable
internal fun SoundBars(light: SoundLight, ink: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(21.dp, 17.dp)) {
        val samples = light.history
        val pitch = size.width / 8f
        repeat(8) { index ->
            val level = ((samples ushr (8 * (7 - index))) and 255L) / 255f
            val half = .55.dp.toPx() + level * size.height * .40f
            val x = pitch * (index + .5f)
            drawLine(
                ink,
                Offset(x, center.y - half),
                Offset(x, center.y + half),
                strokeWidth = pitch * .57f,
                cap = StrokeCap.Round,
            )
        }
    }
}

// A small, soft alpha mask is sufficient for the spill outside a cover.
// The high-resolution rim and the print remain independent display layers.
private fun JacketLight.halo(width: Int, height: Int, pad: Int): ImageBitmap {
    val bitmap = createBitmap(width + pad * 2, height + pad * 2)
    val paint =
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            shader =
                LinearGradient(
                    0f,
                    0f,
                    width * .25f,
                    height.toFloat(),
                    intArrayOf(upper.toArgb(), accent.toArgb(), lower.toArgb()),
                    null,
                    Shader.TileMode.CLAMP,
                )
            maskFilter = BlurMaskFilter(pad * .62f, BlurMaskFilter.Blur.OUTER)
        }
    val corner = minOf(width, height) * .07f
    val canvas = android.graphics.Canvas(bitmap)
    canvas.drawRoundRect(
        pad.toFloat(),
        pad.toFloat(),
        (pad + width).toFloat(),
        (pad + height).toFloat(),
        corner,
        corner,
        paint,
    )
    // Let light travel farther sideways than up into the tool bar or down
    // into the title. Taper off before the edge of a scrolling viewport.
    val edge = pad.toFloat() / bitmap.height
    paint.maskFilter = null
    paint.shader =
        LinearGradient(
            0f,
            0f,
            0f,
            bitmap.height.toFloat(),
            intArrayOf(0, 0, -1, -1, 0, 0),
            floatArrayOf(0f, .56f * edge, edge, 1f - edge, 1f - .56f * edge, 1f),
            Shader.TileMode.CLAMP,
        )
    paint.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
    canvas.drawRect(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat(), paint)
    return bitmap.asImageBitmap()
}

@Composable
internal fun Modifier.jacketGlow(
    jacket: JacketSource,
    voice: SoundLight?,
    dark: Boolean,
): Modifier {
    val light = jacket.light ?: return this
    val glow =
        remember(light, voice, dark) {
            Modifier.drawWithCache {
                val scale = 112f / size.maxDimension.coerceAtLeast(1f)
                val w = (size.width * scale).roundToInt().coerceAtLeast(1)
                val h = (size.height * scale).roundToInt().coerceAtLeast(1)
                val spread = minOf(42.dp.toPx(), size.minDimension * .22f)
                val pad = (spread * scale).roundToInt().coerceAtLeast(1)
                val halo = light.halo(w, h, pad)
                val offset = IntOffset(-spread.roundToInt(), -spread.roundToInt())
                val area =
                    IntSize(
                        size.width.roundToInt() - 2 * offset.x,
                        size.height.roundToInt() - 2 * offset.y,
                    )
                val corner = CornerRadius(size.minDimension * .07f)
                val shine =
                    Brush.linearGradient(
                        0f to Color.White,
                        .3f to light.upper,
                        .55f to light.accent,
                        .8f to light.lower,
                        1f to Color.White,
                    )
                val rim = Stroke(1.8.dp.toPx())
                onDrawBehind {
                    val energy = voice?.intensity ?: 0f
                    drawImage(
                        halo,
                        dstOffset = offset,
                        dstSize = area,
                        filterQuality = FilterQuality.Low,
                        alpha = (if (dark) .60f else .48f) + energy * .38f,
                    )
                    drawRoundRect(
                        shine,
                        cornerRadius = corner,
                        style = rim,
                        alpha = (if (dark) .54f else .35f) + energy * .44f,
                    )
                }
            }
        }
    return then(glow)
}

@Composable
internal fun Modifier.dockReflection(playback: State<PlayState>): Modifier {
    val voice = LocalSoundLight.current ?: return this
    return drawWithCache {
        val radius = size.height / 2f
        val edge = Stroke(2.4.dp.toPx())
        onDrawWithContent {
            drawContent()
            val state = playback.value
            val progress = fraction(state.positionMs, state.timeline?.durationMs)
            val spot = Offset(radius + (size.width - 2f * radius) * progress, 0f)
            drawRoundRect(
                Brush.radialGradient(
                    listOf(Color.White, Color.Transparent),
                    center = spot,
                    radius = radius.coerceAtLeast(1f) * 1.45f,
                ),
                cornerRadius = CornerRadius(radius),
                style = edge,
                alpha = .29f + voice.intensity * .65f,
            )
        }
    }
}
