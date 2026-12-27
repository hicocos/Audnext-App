package com.audnext.reader.feature

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import kotlin.math.*

// Keep the sun round, the beacon in view and the portrait skyline above the form.
// Legacy lenses and the full-resolution wallpaper use exactly the same crop.
internal fun wallpaperCrop(image: IntSize, view: IntSize, harbor: Boolean): IntRect {
    val w = image.width
    val h = image.height
    if (!harbor || view.width <= 0 || view.height <= 0) return IntRect(0, 0, w, h)
    val scale = min(w.toFloat() / view.width, h.toFloat() / view.height)
    val width = (view.width * scale).roundToInt().coerceIn(1, w)
    val height = (view.height * scale).roundToInt().coerceIn(1, h)
    val left = ((w - width) * if (w > h) .28f else .5f).roundToInt()
    // On a portrait tablet, crop some sky instead of hiding the tower
    // behind the sign-in card. On a tall handset the full sky remains.
    val top =
        if (h > w) (h * .39f - height * .44f).roundToInt().coerceIn(0, h - height)
        else ((h - height) * .41f).roundToInt()
    return IntRect(left, top, left + width, top + height)
}

/**
 * Android 8–12 have no RuntimeShader. Sample a small, filtered copy of the bundled wallpaper using
 * a precomputed map. No screenshots, scroll captures or private account data are involved.
 */
internal class SoftWallpaper(image: ImageBitmap, wash: Color, private val harbor: Boolean) {
    private val original = IntSize(image.width, image.height)
    private val width = if (image.width > image.height) 138 else 68
    private val height = if (image.width > image.height) 92 else 138
    private val pixels = IntArray(width * height)

    init {
        val bitmap = image.asAndroidBitmap()
        val software =
            if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false)
            else bitmap
        val reduced = software.scale(2 * width, 2 * height)
        val soft = reduced.scale(width, height)
        val result = if (soft.isMutable) soft else soft.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(result).drawColor(wash.toArgb())
        result.getPixels(pixels, 0, width, 0, 0, width, height)
    }

    fun crop(viewport: IntSize) = wallpaperCrop(original, viewport, harbor)

    fun sample(x: Float, y: Float, crop: IntRect): Int {
        val sx = (crop.left + x * crop.width) / original.width
        val sy = (crop.top + y * crop.height) / original.height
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
    val through = sine / 1.48f
    val bend = tan(asin(sine) - asin(through))
    val travel = bend * min(depth, side * .56f) * (.78f + .22f * sqrt(1f - sine * sine))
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
    private var area = IntSize.Zero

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

    fun at(origin: Offset, viewport: IntSize): ImageBitmap {
        if (origin == previous && area == viewport) return image
        previous = origin
        area = viewport
        val crop = wall.crop(viewport)
        for (i in pixels.indices) {
            pixels[i] =
                wall.sample(
                    (origin.x + map[2 * i]) / viewport.width.coerceAtLeast(1),
                    (origin.y + map[2 * i + 1]) / viewport.height.coerceAtLeast(1),
                    crop,
                )
        }
        out.setPixels(pixels, 0, width, 0, 0, width, height)
        return image
    }
}
