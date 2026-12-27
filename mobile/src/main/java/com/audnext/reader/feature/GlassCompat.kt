package com.audnext.reader.feature

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.IntSize
import androidx.core.graphics.createBitmap
import kotlin.math.*

/** A bounded, filtered reference for stationary surfaces. No UI or account pixels are read. */
internal class SoftWallpaper(image: ImageBitmap, wash: Color, val viewport: IntSize) {
    private val scale = min(1f, 480f / max(image.width, image.height))
    private val width = (image.width * scale).roundToInt().coerceAtLeast(2)
    private val height = (image.height * scale).roundToInt().coerceAtLeast(2)
    private val pixels = IntArray(width * height)

    init {
        val bitmap = image.asAndroidBitmap()
        val software =
            if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false)
            else bitmap
        val result = createBitmap(width, height)
        Canvas(result).apply {
            drawBitmap(
                software,
                null,
                android.graphics.Rect(0, 0, width, height),
                android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG),
            )
            if (wash.alpha > 0f) drawColor(wash.toArgb())
        }
        result.getPixels(pixels, 0, width, 0, 0, width, height)
    }

    fun sample(sx: Float, sy: Float): Int {
        val u = (sx * width - .5f).coerceIn(0f, width - 1f)
        val v = (sy * height - .5f).coerceIn(0f, height - 1f)
        val left = u.toInt()
        val right = min(width - 1, left + 1)
        val top = v.toInt() * width
        val bottom = min(height - 1, v.toInt() + 1) * width
        val topPixel = mix(pixels[top + left], pixels[top + right], u - left)
        val bottomPixel = mix(pixels[bottom + left], pixels[bottom + right], u - left)
        return mix(topPixel, bottomPixel, v - v.toInt())
    }

    private fun mix(a: Int, b: Int, f: Float): Int {
        fun channel(shift: Int): Int {
            val first = (a ushr shift) and 255
            val second = (b ushr shift) and 255
            return ((second - first) * f + first + .5f).toInt() shl shift
        }
        return 0xff000000.toInt() or channel(16) or channel(8) or channel(0)
    }
}

/** Project a pixel in a rounded lens back onto the image plane. */
internal fun refractedPoint(
    p: Offset,
    half: Offset,
    corner: Float,
    depth: Float,
    zoom: Float,
): Offset {
    val qx = abs(p.x) - half.x + corner
    val qy = abs(p.y) - half.y + corner
    val x = max(0f, qx)
    val y = max(0f, qy)
    val len = hypot(x, y)
    val inside = max(0f, corner - len - min(max(qx, qy), 0f))
    val side = min(half.x, half.y)
    val bevel = max(1f, min(corner, side * .68f))
    val sine = (1f - inside / bevel).coerceIn(0f, .999f)
    val base = p * (1f - zoom)
    if (sine == 0f) return base
    val travel = glassTravel(sine, min(depth, side * .56f)) * (.78f + .22f * sqrt(1f - sine * sine))
    val nx = if (len > 0) x / len else if (qx > qy) 1f else 0f
    val ny = if (len > 0) y / len else if (qx > qy) 0f else 1f
    return base - Offset(sign(p.x) * nx, sign(p.y) * ny) * travel
}

internal class SoftLens(
    private val wall: SoftWallpaper,
    bounds: IntSize,
    pitch: Float,
    radius: Float,
    depth: Float,
    zoom: Float,
) {
    private val width = ceil(bounds.width / pitch).toInt().coerceIn(2, 160)
    private val height = ceil(bounds.height / pitch).toInt().coerceIn(2, 96)
    private val pixels = IntArray(width * height)
    private val map = FloatArray(pixels.size * 2)
    private val out = createBitmap(width, height)
    private val image = out.asImageBitmap()
    private var previous = Offset.Unspecified

    init {
        val half = Offset(bounds.width * .5f, bounds.height * .5f)
        for (i in pixels.indices) {
            val p =
                Offset(
                    (i % width + .5f) * bounds.width / width,
                    (i / width + .5f) * bounds.height / height,
                )
            val ray = half + refractedPoint(p - half, half, radius, depth, zoom)
            map[2 * i] = ray.x
            map[2 * i + 1] = ray.y
        }
    }

    fun at(origin: Offset): ImageBitmap {
        if (origin == previous) return image
        previous = origin
        val viewport = wall.viewport
        for (i in pixels.indices) {
            pixels[i] =
                wall.sample(
                    (origin.x + map[2 * i]) / viewport.width.coerceAtLeast(1),
                    (origin.y + map[2 * i + 1]) / viewport.height.coerceAtLeast(1),
                )
        }
        out.setPixels(pixels, 0, width, 0, 0, width, height)
        return image
    }
}
