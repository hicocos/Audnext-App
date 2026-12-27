package com.audnext.reader.feature

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import com.audnext.reader.artwork.drawIllustration
import com.audnext.reader.artwork.illustrationSeed
import com.audnext.reader.domain.Book

/** Three broad lights, sampled from the visible centre crop. No bitmap is retained here. */
internal data class JacketLight(val upper: Color, val lower: Color, val accent: Color)

private class Lamp {
    private var red = 0f
    private var green = 0f
    private var blue = 0f
    private var weight = 0f

    fun add(color: Color, amount: Float) {
        red += color.red * amount
        green += color.green * amount
        blue += color.blue * amount
        weight += amount
    }

    // Same pigment curve as Desktop v0.3. Dark covers keep their hue without
    // turning the whole screen black. White type has very little chroma weight.
    fun pigment(fallback: Color): Color {
        if (weight < .0001f) return fallback
        val y = (.213f * red + .715f * green + .072f * blue) / weight
        val gain = 1.72f * 148f / maxOf(70f, y * 255f)
        fun component(sum: Float) =
            (.48f * y + 72f / 255f + (sum / weight - y) * gain).coerceIn(0f, 1f)
        return Color(component(red), component(green), component(blue))
    }
}

internal fun jacketLight(
    width: Int,
    height: Int,
    aspect: Float,
    pixel: (Int, Int) -> Color,
): JacketLight {
    val upper = Lamp()
    val lower = Lamp()
    val accent = Lamp()
    val visibleWidth = minOf(width.toFloat(), height * aspect)
    val visibleHeight = minOf(height.toFloat(), width / aspect)
    for (row in 0..8) {
        val v = (row + .5f) / 9
        val y = (height * .5f + (v - .5f) * .9f * visibleHeight).toInt()
        for (column in 0..6) {
            val u = (column + .5f) / 7
            val x = (width * .5f + (u - .5f) * .9f * visibleWidth).toInt()
            val c = pixel(x, y)
            val chroma = maxOf(c.red, c.green, c.blue) - minOf(c.red, c.green, c.blue)
            val luma = .213f * c.red + .715f * c.green + .072f * c.blue
            val w = (.13f + 1.9f * chroma + luma * (1f - luma)) * c.alpha
            val top = 1f - v
            upper.add(c, w * top * top * top)
            lower.add(c, w * v * v * v)
            accent.add(c, (.01f + chroma) * luma * luma * luma * luma * c.alpha)
        }
    }
    val sky = upper.pigment(Color(0xFF6997AC))
    return JacketLight(sky, lower.pigment(sky), accent.pigment(sky))
}

@Stable
internal class JacketSource(val item: String, val version: String?, val model: Any?) {
    var light by mutableStateOf<JacketLight?>(null)
        private set

    fun sample(bitmap: Bitmap, aspect: Float = 1f) {
        if (bitmap.isRecycled || bitmap.config == Bitmap.Config.HARDWARE) return
        light = jacketLight(bitmap.width, bitmap.height, aspect) { x, y -> Color(bitmap[x, y]) }
    }

    fun fallback(title: String) {
        val art = createBitmap(42, 54)
        CanvasDrawScope().draw(
            Density(1f),
            LayoutDirection.Ltr,
            Canvas(art.asImageBitmap()),
            Size(42f, 54f),
        ) {
            drawIllustration(illustrationSeed(title))
        }
        sample(art, 42f / 54f)
    }
}

internal val LocalJacket = compositionLocalOf<JacketSource?> { null }

/** Only the foreground cover can publish into this particular card, page or dock. */
@Composable
internal fun rememberJacket(book: Book?, large: Boolean): JacketSource? {
    if (book == null || !glass.clear || colors.surface == Color.Black) return null
    val connection = reader.connection
    val model = coverSource(book, large)
    return remember(connection, book.itemId, book.mediaVersionId, model, book.title) {
        JacketSource(book.itemId, book.mediaVersionId, model)
    }
}

internal class JacketColors(
    val upper: State<Color>,
    val lower: State<Color>,
)

@Composable
internal fun jacketColors(source: JacketSource?): JacketColors {
    val light = source?.light
    val change = if (glass.motion) tween<Color>(410) else snap()
    val upper = animateColorAsState(light?.upper ?: Color.Transparent, change, label = "封面上沿")
    val lower = animateColorAsState(light?.lower ?: Color.Transparent, change, label = "封面下沿")
    return remember(upper, lower) { JacketColors(upper, lower) }
}
