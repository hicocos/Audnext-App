package com.audnext.reader

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.audnext.reader.data.GlassBackground
import com.audnext.reader.feature.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GlassRenderingTest {
    private fun render(block: CanvasDrawScope.() -> Unit): ImageBitmap {
        val image = ImageBitmap(240, 360)
        val scope = CanvasDrawScope()
        scope.draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(240f, 360f)) {
            scope.block()
        }
        return image
    }

    @Test
    fun touchingRealGridPixelsOnlyChangesTheAreaUnderTheLens() {
        val field = render { drawField(false, GlassBackground.GRID, 20f, Color.Cyan) }
        val mesh = GlassMesh(Size(240f, 360f), 8f)
        fun contact(power: Float) = render {
            mesh.draw(this, field, Offset(120f, 180f), 86f, power)
        }
            .asAndroidBitmap()
        val idle = contact(0f)
        val pressed = contact(1f)
        assertFalse(pressed.sameAs(idle))
        assertTrue(contact(0f).sameAs(idle))
        for (x in 0 until 240 step 8) {
            for (y in listOf(8, 26, 312, 344)) {
                assertEquals(idle.getPixel(x, y), pressed.getPixel(x, y))
            }
        }
    }

    @Test
    fun aLensLeavingTheViewportCannotSampleAnotherImageOrAnInvalidPixel() {
        val field = render { drawField(true, GlassBackground.DOTS, 18f, Color.Blue) }
        val scene = SoftWallpaper(field, Color.Transparent, IntSize(540, 1200))
        val lens = SoftLens(scene, IntSize(176, 74), 2f, 37f, 20f, .06f)
        val first = lens.at(Offset.Zero).asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
        lens.at(Offset(-1000f, -440f))
        lens.at(Offset(600f, 1200f))
        assertTrue(first.sameAs(lens.at(Offset.Zero).asAndroidBitmap()))
        assertEquals(255, android.graphics.Color.alpha(first.getPixel(1, 1)))
    }

    @Test
    fun onlyActualPlayerArtworkSuppliesAnAccent() {
        val bitmap = render { drawRect(Color.Red) }.asAndroidBitmap()
        val jacket = JacketSource("book", "v1", "cover", player = true)
        jacket.sample(bitmap)
        val hue = requireNotNull(jacket.light?.hue)
        assertTrue(playerAccent(hue, false).red > .5f)
        val preview = JacketSource("book", "v1", "cover")
        preview.sample(bitmap)
        assertNull(preview.light?.hue)
        val newer = JacketSource("book", "v2", "other", player = true)
        assertNull(newer.light)
        newer.fallback("封面加载失败")
        assertNull(newer.light?.hue)
        assertEquals(hue, jacket.light?.hue)
    }

    @Test
    fun aRecycledCoverDoesNotInvalidateItsLastSafeColours() {
        val bitmap = render { drawRect(Color.Cyan) }.asAndroidBitmap()
        val jacket = JacketSource("book", "version", null)
        jacket.sample(bitmap, .8f)
        val before = jacket.light
        assertNotNull(before)
        bitmap.recycle()
        jacket.sample(bitmap)
        assertSame(before, jacket.light)
    }
}
