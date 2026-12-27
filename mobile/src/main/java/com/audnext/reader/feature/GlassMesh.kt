package com.audnext.reader.feature

import android.graphics.Paint
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.*

/** Snell's law for air and glass, expressed without inverse trigonometry. */
internal fun glassTravel(slope: Float, depth: Float): Float {
    val s = slope.coerceIn(-.999f, .999f)
    val t = s / 1.48f
    val a = sqrt(1f - s * s)
    val b = sqrt(1f - t * t)
    return depth * (s * b - a * t) / (a * b + s * t).coerceAtLeast(.05f)
}

// Desktop's convex highlight. Displacement and its derivative vanish *before*
// the edge, so fine lines and printed letters join up without a circular seam.
internal fun contactScale(distanceSquared: Float): Float {
    if (distanceSquared !in 0f..0.64f) return 0f
    val inner = 1f - distanceSquared / .64f
    val radius = sqrt(distanceSquared).coerceAtLeast(.0001f)
    return glassTravel(.69f * radius * inner * inner, .48f) / radius
}

internal fun sweepOffset(t: Float): Float {
    if (!t.isFinite() || abs(t) >= 1f) return 0f
    val shape = 1f - t * t
    return glassTravel(1.32f * t * shape * shape, .32f)
}

/**
 * Draw the original pixels once on a regular mesh. No shader compilation, readback or nested
 * display-list recording. Vertex storage is reused for the duration of a gesture.
 */
internal class GlassMesh(private val size: Size, step: Float) {
    private val cols = ceil(size.width / step.coerceAtLeast(1f)).toInt().coerceIn(4, 52)
    private val rows = ceil(size.height / step.coerceAtLeast(1f)).toInt().coerceIn(4, 80)
    private val vertices = FloatArray((cols + 1) * (rows + 1) * 2)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    fun draw(
        scope: DrawScope,
        image: ImageBitmap,
        at: Offset,
        radius: Float,
        pressure: Float,
        phase: Float = 0f,
    ) {
        val bitmap = image.asAndroidBitmap()
        if (bitmap.isRecycled || size.isEmpty()) return
        val radius2 = (radius * radius).coerceAtLeast(1f)
        val band = size.width * .235f
        val midpoint = (-.26f + 1.98f * phase) * size.width
        val slope = .46f * size.width / size.height
        val normal = 1f / sqrt(1f + slope * slope)
        var index = 0
        for (row in 0..rows) {
            val y = size.height * row / rows
            val dy = y - at.y
            for (column in 0..cols) {
                val x = size.width * column / cols
                val dx = x - at.x
                val local =
                    if (pressure > 0f) pressure * contactScale((dx * dx + dy * dy) / radius2)
                    else 0f
                val travel =
                    if (phase > 0f && phase < 1f)
                        sweepOffset((x + y * slope - midpoint) / band) * band * normal
                    else 0f
                // Pin the outer vertices so a press near the edge cannot expose a gap.
                vertices[index++] =
                    if (column == 0 || column == cols) x
                    else (x + dx * local + travel).coerceIn(0f, size.width)
                vertices[index++] =
                    if (row == 0 || row == rows) y
                    else (y + dy * local + travel * slope).coerceIn(0f, size.height)
            }
        }
        scope.drawContext.canvas.nativeCanvas.drawBitmapMesh(
            bitmap,
            cols,
            rows,
            vertices,
            0,
            null,
            0,
            paint,
        )
    }
}
