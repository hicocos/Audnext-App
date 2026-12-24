package com.audnext.reader.artwork

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.graphics.createBitmap
import java.io.ByteArrayOutputStream

/** Small square covers for Android system controls. Call on a worker, once per cover change. */
object MediaCover {
    private const val side = 320
    const val maxInput = 2 * 1024 * 1024

    private fun draw(title: String, size: Int): Bitmap {
        val result = createBitmap(size, size)
        val canvas = Canvas(result)
        val seed = illustrationSeed(title)
        CanvasDrawScope().draw(
            Density(1f),
            LayoutDirection.Ltr,
            androidx.compose.ui.graphics.Canvas(canvas),
            Size(size.toFloat(), size.toFloat()),
        ) {
            drawIllustration(seed)
        }
        val scaled =
            when {
                title.codePointCount(0, title.length) <= 5 -> 6.3f
                title.codePointCount(0, title.length) <= 12 -> 7.7f
                else -> 10f
            }
        val text =
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = titleInk(seed).toArgb()
                textSize = size / scaled
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            }
        val layout =
            StaticLayout.Builder.obtain(title, 0, title.length, text, (size * .87f).toInt())
                .setMaxLines(2)
                .setEllipsize(TextUtils.TruncateAt.END)
                .setIncludePad(false)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .build()
        canvas.translate(size * .065f, size * .075f)
        layout.draw(canvas)
        return result
    }

    private fun decode(data: ByteArray, size: Int): Bitmap? {
        if (data.size !in 1..maxInput) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, opts)
        if (opts.outWidth !in 1..20_000 || opts.outHeight !in 1..20_000) return null
        opts.inJustDecodeBounds = false
        opts.inSampleSize = 1
        while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > size * 2) opts.inSampleSize *= 2
        val image = BitmapFactory.decodeByteArray(data, 0, data.size, opts) ?: return null
        if (image.width == size && image.height == size) return image
        val width = minOf(image.width, image.height)
        val x = (image.width - width) / 2
        val y = (image.height - width) / 2
        val result = createBitmap(size, size)
        Canvas(result)
            .drawBitmap(
                image,
                Rect(x, y, x + width, y + width),
                Rect(0, 0, size, size),
                Paint(Paint.FILTER_BITMAP_FLAG),
            )
        image.recycle()
        return result
    }

    internal fun fromImage(source: ByteArray): ByteArray? = decode(source, side)?.let(::encode)

    fun metadata(title: String, source: ByteArray?): ByteArray =
        source?.let(::fromImage) ?: encode(draw(title, side))

    private fun encode(image: Bitmap): ByteArray {
        return try {
            ByteArrayOutputStream().use {
                check(image.compress(Bitmap.CompressFormat.JPEG, 87, it))
                it.toByteArray()
            }
        } finally {
            image.recycle()
        }
    }

    fun widget(title: String, source: ByteArray?): Bitmap {
        val bitmap = source?.let { decode(it, 120) } ?: draw(title, 120)
        val result = createBitmap(120, 120)
        val paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader =
                    android.graphics.BitmapShader(
                        bitmap,
                        android.graphics.Shader.TileMode.CLAMP,
                        android.graphics.Shader.TileMode.CLAMP,
                    )
            }
        Canvas(result).drawRoundRect(RectF(0f, 0f, 120f, 120f), 20f, 20f, paint)
        bitmap.recycle()
        return result
    }
}
