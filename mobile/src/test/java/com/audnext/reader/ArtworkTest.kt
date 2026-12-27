package com.audnext.reader

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.audnext.reader.feature.BannerLayout
import com.audnext.reader.feature.bayInk
import com.audnext.reader.feature.jacketDye
import com.audnext.reader.feature.jacketLight
import com.audnext.reader.feature.wallpaperCrop
import org.junit.Assert.*
import org.junit.Test

class ArtworkTest {
    @Test
    fun bannerLeavesSpaceForThePlayerAndAnIndependentPauseButton() {
        for (width in listOf(280, 302, 322, 346, 380, 499, 500, 710, 1120)) {
            for (font in listOf(.8f, 1f, 1.18f, 1.5f)) {
                val layout = BannerLayout(width.dp, font)
                val label = 3 * 14 * font
                val icon = if (font <= 1.18f) 22f else 0f
                assertTrue(layout.textWidth >= (48 + 16 + label + icon).dp)
                assertTrue(layout.textEnd in .5f..1f)
                assertTrue(layout.end >= 0.dp)
            }
        }
    }

    @Test
    fun artworkUsesVisiblePixelsAndKeepsTopAndBottomDistinct() {
        var calls = 0
        val light =
            jacketLight(400, 100, 1f) { x, y ->
                calls++
                assertTrue(x in 150 until 250)
                assertTrue(y in 0 until 100)
                if (y < 50) Color.Red else Color.Blue
            }
        assertEquals(63, calls)
        assertTrue(light.upper.red > light.upper.blue)
        assertTrue(light.lower.blue > light.lower.red)
        jacketLight(40, 200, .8f) { x, y ->
            assertTrue(y in 75 until 125)
            assertTrue(x in 0 until 40)
            Color.White
        }
    }

    @Test
    fun transparentPixelsAndSmallWhiteTitlesDoNotReplaceTheCover() {
        val sky = Color(0xFF2967AC)
        val solid =
            jacketLight(1, 1, 1f) { x, y ->
                assertEquals(0, x)
                assertEquals(0, y)
                sky
            }
        val lettered =
            jacketLight(400, 400, 1f) { x, y ->
                when {
                    y < 80 -> Color.Transparent
                    x in 190..210 -> Color.White
                    else -> sky
                }
            }
        assertTrue(lettered.upper.blue > lettered.upper.red)
        assertTrue(lettered.lower.blue > lettered.lower.red)
        assertEquals(solid.upper.green, lettered.upper.green, .09f)
        val empty = jacketLight(1, 1, 1f) { _, _ -> Color.Transparent }
        assertEquals(empty.upper, empty.lower)
        assertEquals(empty.upper, empty.accent)
    }

    @Test
    fun whiteAndBlackCoversCannotWashOutTheTextPlane() {
        for (cover in
            listOf(Color.Black, Color.White, Color.Red, Color.Green, Color.Blue, Color.Yellow)) {
            val ink = jacketLight(11, 9, 1f) { _, _ -> cover }.upper
            val day = jacketDye(ink, false)
            val night = jacketDye(ink, true)
            assertTrue((day.luminance() + .05f) / (Color(0xFF112D3C).luminance() + .05f) >= 4.5f)
            assertTrue((Color(0xFFF0F8FF).luminance() + .05f) / (night.luminance() + .05f) >= 4.5f)
            for (dark in listOf(false, true)) {
                assertTrue(1.05f / (bayInk(ink, dark).luminance() + .05f) >= 4.5f)
            }
        }
    }

    @Test
    fun harborFillsEachViewportWithoutStretchingOrShiftingThePortraitSkyline() {
        for (image in listOf(IntSize(1080, 2520), IntSize(1620, 1080))) {
            for (viewport in listOf(IntSize(864, 1840), IntSize(1840, 864), IntSize(720, 720))) {
                val crop = wallpaperCrop(image, viewport, true)
                assertTrue(crop.left >= 0 && crop.right <= image.width)
                assertTrue(crop.top >= 0 && crop.bottom <= image.height)
                assertTrue(crop.width == image.width || crop.height == image.height)
                if (image.width < image.height && viewport.width <= viewport.height) {
                    val foot = (.39f * image.height - crop.top) / crop.height
                    assertTrue(foot in 0.35f..0.45f)
                }
                assertEquals(
                    viewport.width.toFloat() / viewport.height,
                    crop.width.toFloat() / crop.height,
                    .004f,
                )
                assertEquals(image, wallpaperCrop(image, viewport, false).size)
            }
        }
    }
}
