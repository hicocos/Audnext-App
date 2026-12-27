package com.audnext.reader.feature

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.*
import com.audnext.reader.R
import com.audnext.reader.data.GlassBackground
import kotlin.math.*

/** Use one bounded field per window. A foldable should never allocate a full panel per lens. */
internal fun fieldPixels(view: IntSize, density: Float): IntSize {
    val longest = max(view.width, view.height).coerceAtLeast(1)
    val scale = minOf(1f, 1.8f / density.coerceAtLeast(1f), 1440f / longest)
    return IntSize(
        (view.width * scale).roundToInt().coerceAtLeast(1),
        (view.height * scale).roundToInt().coerceAtLeast(1),
    )
}

internal fun DrawScope.drawField(
    dark: Boolean,
    style: GlassBackground,
    pitch: Float,
    accent: Color,
) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f || pitch <= 0f) return
    fun pool(x: Float, y: Float, radius: Float, color: Color) {
        val at = Offset(w * x, h * y)
        drawRect(
            Brush.radialGradient(
                0f to color,
                .52f to color.copy(alpha = color.alpha * .54f),
                1f to color.copy(alpha = 0f),
                center = at,
                radius = radius * size.maxDimension,
            )
        )
    }
    val base =
        if (dark) listOf(Color(0xff101c36), Color(0xff101f31), Color(0xff0b142a))
        else listOf(Color(0xffdcecff), Color(0xfff6fbff), Color(0xffe4ecff))
    drawRect(Brush.linearGradient(base))
    if (dark) {
        pool(.91f, .05f, .54f, Color(0xb504615e))
        pool(-.08f, .74f, .56f, Color(0xa50a506e))
        pool(1.02f, .95f, .42f, Color(0x813e337b))
        pool(.18f, .03f, .28f, accent.copy(.08f))
    } else {
        pool(.86f, .06f, .54f, Color(0xe28debdc))
        pool(.04f, .38f, .32f, Color(0xbafff1e5))
        pool(-.08f, .86f, .49f, Color(0xcd93e6ef))
        pool(1f, .84f, .38f, Color(0x95c9baff))
        pool(.08f, -.05f, .32f, accent.copy(.10f))
    }

    // One shared origin keeps the grid square through rotation, resizes and split screen.
    val ink = if (dark) Color(0xffb6ebfa) else Color(0xff295c80)
    val step = pitch.coerceAtLeast(4f)
    val line = (step / 45f).coerceIn(.85f, 2.1f)
    val startX = w / 2f % step
    val startY = h / 2f % step
    val cols = ceil(w / step).toInt()
    val rows = ceil(h / step).toInt()
    if (style == GlassBackground.GRID) {
        val path = Path()
        for (i in 0..cols) {
            val x = startX + step * i
            path.moveTo(x, 0f)
            path.lineTo(x, h)
        }
        for (i in 0..rows) {
            val y = startY + step * i
            path.moveTo(0f, y)
            path.lineTo(w, y)
        }
        drawPath(path, ink.copy(if (dark) .115f else .135f), style = Stroke(line))
        translate(line, line) {
            drawPath(path, Color.White.copy(if (dark) .016f else .29f), style = Stroke(line))
        }
    }
    val dots = style == GlassBackground.DOTS
    val pigment = ink.copy(alpha = if (dots) .28f else .25f)
    val radius = if (dots) step * .065f else step * .031f
    for (j in 0..rows) {
        for (i in 0..cols) {
            if (dots || (i % 3 == 0 && j % 3 == 0)) {
                val at = Offset(startX + i * step, startY + j * step)
                drawCircle(pigment, radius, at)
            }
        }
    }
}

@Composable
internal fun fieldImage(view: IntSize, style: GlassBackground, dark: Boolean): ImageBitmap {
    if (style == GlassBackground.WAVE)
        return ImageBitmap.imageResource(if (dark) R.drawable.tide_night else R.drawable.tide_day)
    val density = LocalDensity.current
    val accent = colors.primary
    return remember(view, style, dark, density, accent) {
        val pixels = fieldPixels(view, density.density)
        val field = ImageBitmap(pixels.width, pixels.height)
        val step =
            with(density) {
                (if (style == GlassBackground.GRID) 27.dp else 16.dp).toPx()
            }
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(field), pixels.toSize()) {
            drawField(dark, style, step * pixels.width / view.width.coerceAtLeast(1), accent)
        }
        field
    }
}

/** Observation is passive. An idle screen draws no animation frames. */
@Composable
internal fun FieldLayer(
    image: ImageBitmap,
    style: GlassBackground,
    dark: Boolean,
    source: GlassSource?,
    contact: TouchLight?,
    modifier: Modifier,
) {
    val force =
        if (contact == null) null
        else
            animateFloatAsState(
                if (contact.pressed) 1f else 0f,
                spring(.86f, if (contact.pressed) 310f else 102f),
                label = "背景折射",
            )
    val wave = style == GlassBackground.WAVE
    Box(
        modifier.graphicsLayer().glassSource(source).drawWithCache {
            val viewport = IntSize(size.width.roundToInt(), size.height.roundToInt())
            val mesh = if (contact != null && !wave) GlassMesh(size, 15.dp.toPx()) else null
            val wash = if (dark) Color(0x8c0b1826) else Color(0xa9f7ffff)
            val radius = 108.dp.toPx()
            onDrawBehind {
                val power = force?.value?.coerceIn(0f, 1f) ?: 0f
                val at = contact?.pointer ?: Offset.Zero
                if (mesh != null && power > .01f && at.isFinite) {
                    mesh.draw(this, image, at, radius, power)
                    drawCircle(
                        Brush.radialGradient(
                            listOf(Color.White.copy(power * .19f), Color.Transparent),
                            at,
                            radius,
                        ),
                        radius,
                        at,
                    )
                } else drawImage(image, dstSize = viewport, filterQuality = FilterQuality.Low)
                if (wave) drawRect(wash)
            }
        }
    )
}
