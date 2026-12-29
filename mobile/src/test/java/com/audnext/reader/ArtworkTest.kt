package com.audnext.reader

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.audnext.reader.data.GlassBackground
import com.audnext.reader.data.MaterialPreferences
import com.audnext.reader.data.Preferences
import com.audnext.reader.data.readMaterial
import com.audnext.reader.data.supportedAccent
import com.audnext.reader.domain.Book
import com.audnext.reader.feature.BannerLayout
import com.audnext.reader.feature.albumHeroHeight
import com.audnext.reader.feature.bannerPaper
import com.audnext.reader.feature.contactScale
import com.audnext.reader.feature.distinctCards
import com.audnext.reader.feature.fieldPixels
import com.audnext.reader.feature.glassTravel
import com.audnext.reader.feature.jacketDye
import com.audnext.reader.feature.jacketLight
import com.audnext.reader.feature.sweepOffset
import com.audnext.reader.feature.useRasterGlass
import org.junit.Assert.*
import org.junit.Test

class ArtworkTest {
    @Test
    fun defaultAccentFollowsTheSystemWhereAvailableAndKeepsExplicitChoices() {
        val default = Preferences().accent
        assertEquals("wallpaper", supportedAccent(default, 31))
        assertEquals("wallpaper", supportedAccent(default, 37))
        assertEquals("forest", supportedAccent(default, 26))
        assertEquals("forest", supportedAccent(default, 30))
        for (accent in listOf("forest", "ocean", "iris", "maple")) {
            assertEquals(accent, supportedAccent(accent, 26))
            assertEquals(accent, supportedAccent(accent, 36))
        }
    }

    @Test
    fun edgeToEdgeAlbumReservesRoomForLargeTitlesAndCapsTabletHeight() {
        assertEquals(205.2f, albumHeroHeight(360.dp, 1f).value, .01f)
        assertEquals(180.dp, albumHeroHeight(260.dp, 1f))
        assertEquals(270.dp, albumHeroHeight(1024.dp, 1f))
        assertEquals(276.dp, albumHeroHeight(360.dp, 2f))
    }

    @Test
    fun listeningCardUsesThePagePaletteAndKeepsBlackBackgroundsBlack() {
        val day = bannerPaper(Color(0xFFF8F8FF), Color(0xFFDCE1FF))
        val night = bannerPaper(Color(0xFF10131D), Color(0xFF36416F))
        assertTrue(day.luminance() > .8f)
        assertTrue(night.luminance() < .06f)
        assertEquals(Color.Black, bannerPaper(Color.Black, Color.Magenta))
        assertTrue(day.blue > day.red)
        assertTrue(night.blue > night.red)
        assertTrue(BannerLayout(322.dp, 1f).textWidth >= 152.dp)
        assertTrue(BannerLayout(322.dp, 1f).fitsCounter(12))
        assertFalse(BannerLayout(280.dp, 1.4f).fitsCounter(12))
    }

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
        }
    }

    @Test
    fun duplicateHomeIdsFromCacheOrNetworkNeverReachTheLazyRow() {
        val first = Book("a", "春天")
        val other = Book("b", "春天")
        val cards = listOf(first, first.copy(title = "夏日"), Book("  ", "未命名"), other)
        assertEquals(listOf(first, other), distinctCards(cards))
        assertEquals(emptyList<Book>(), distinctCards(emptyList()))
        assertEquals(listOf(first, other), distinctCards(distinctCards(cards)))
    }

    @Test
    fun rasterFieldUsesBoundedDimensionsOnPhonesAndFoldables() {
        for (view in listOf(IntSize(1080, 2520), IntSize(2160, 2152), IntSize(7680, 4320))) {
            for (density in listOf(1f, 2.75f, 4f)) {
                val bitmap = fieldPixels(view, density)
                assertTrue(bitmap.width in 1..1440 && bitmap.height in 1..1440)
                assertEquals(
                    view.width.toFloat() / view.height,
                    bitmap.width.toFloat() / bitmap.height,
                    .004f,
                )
            }
        }
        assertEquals(IntSize(1, 1), fieldPixels(IntSize.Zero, 0f))
        assertTrue(useRasterGlass(37))
        assertTrue(useRasterGlass(26))
        assertFalse(useRasterGlass(36))
    }

    @Test
    fun readingSettingsRetainsExistingOptionsAndDefaultsToAnInteractiveGrid() {
        val saved = readMaterial("""{"sound_light":false,"reduce_motion":true}""")
        assertEquals(GlassBackground.GRID, saved.background)
        assertTrue(saved.reduceMotion)
        assertFalse(saved.soundLight)
        assertEquals(GlassBackground.DOTS, readMaterial("""{"background":"DOTS"}""").background)
        assertEquals(GlassBackground.GRID, MaterialPreferences().background)
    }

    @Test
    fun touchAndSweepReturnToTheOriginalPrintWithoutAJumpOrInversion() {
        assertEquals(0f, contactScale(.64f), 0f)
        assertEquals(0f, contactScale(.86f), 0f)
        assertEquals(0f, contactScale(Float.NaN), 0f)
        assertTrue(contactScale(.05f) > contactScale(.2f))
        var previous = -1f
        for (i in 0..100) {
            val r = i / 100f
            val displaced = r * (1f + contactScale(r * r))
            assertTrue(displaced > previous)
            previous = displaced
            assertEquals(-sweepOffset(r), sweepOffset(-r), .00001f)
            assertTrue(glassTravel(r, 10f).isFinite())
        }
        assertEquals(0f, sweepOffset(1f), 0f)
        assertEquals(0f, sweepOffset(-1.2f), 0f)
    }
}
