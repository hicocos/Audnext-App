package com.audnext.reader

import androidx.compose.ui.geometry.Offset
import com.audnext.reader.core.json
import com.audnext.reader.data.MaterialPreferences
import com.audnext.reader.data.readMaterial
import com.audnext.reader.domain.Appearance
import com.audnext.reader.feature.dockRoute
import com.audnext.reader.feature.refractedPoint
import com.audnext.reader.feature.slotAt
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class GlassTest {
    @Test
    fun defaultsAndUnusablePreferencesNeverBlockSignIn() {
        assertTrue(readMaterial(null).liquidGlass)
        assertTrue(readMaterial("""{"liquid_glass":true}""").soundLight)
        assertFalse(readMaterial("""{"sound_light":false}""").soundLight)
        assertEquals(MaterialPreferences(), readMaterial("{invalid"))
        assertEquals(
            MaterialPreferences(liquidGlass = false),
            readMaterial("""{"liquid_glass":false,"future_key":1}"""),
        )
    }

    @Test
    fun accessibilityOptionsSurviveMaterialChangesAndStayOffTheWire() {
        val settings =
            MaterialPreferences(liquidGlass = false, reduceMotion = true, reduceTransparency = true)
        val saved = readMaterial(json.encodeToString(settings))
        assertEquals(settings, saved)
        assertTrue(saved.copy(liquidGlass = true).reduceTransparency)
        assertTrue(saved.copy(liquidGlass = true).reduceMotion)
        val server = json.encodeToString(Appearance(theme = "dark", fontSize = 115))
        assertEquals(setOf("theme", "font_size"), json.parseToJsonElement(server).jsonObject.keys)
    }

    @Test
    fun dockGesturesUseTabCentersAndClampAtBothEnds() {
        val tabs = listOf("home", "discover", null, "shelf", "me")
        for (i in tabs.indices) {
            assertEquals(i.toFloat(), slotAt(i * 70f + 35f, 350f, 5, false), .001f)
            assertEquals(4f - i, slotAt(i * 70f + 35f, 350f, 5, true), .001f)
            assertEquals(tabs[i], dockRoute(i))
        }
        assertEquals(0f, slotAt(-140f, 350f, 5, false), .001f)
        assertEquals(4f, slotAt(1120f, 350f, 5, false), .001f)
        assertEquals(0f, slotAt(40f, 0f, 5, false), .001f)
        assertNull(dockRoute(2))
        assertNull(dockRoute(5))
    }

    @Test
    fun lensIsSymmetricAndBendsMoreAtTheRim() {
        val half = Offset(130f, 29f)
        fun lens(x: Float, y: Float) = refractedPoint(Offset(x, y), half, 29f, 18f, 0f)
        assertEquals(Offset.Zero, lens(0f, 0f))
        assertEquals(Offset(42f, 1f), lens(42f, 1f))
        val upper = lens(119f, -19f)
        val lower = lens(-119f, 19f)
        assertEquals(upper.x, -lower.x, .001f)
        assertEquals(upper.y, -lower.y, .001f)
        assertTrue(upper.x < 119f && upper.y > -19f)
        assertTrue(129f - lens(129f, 0f).x > 121f - lens(121f, 0f).x)
    }

    @Test
    fun tinyLensesAndCornersStayFinite() {
        for (size in listOf(.5f, 1f, 7f, 51f, 1120f)) {
            for (x in listOf(0f, size / 2, size)) {
                val ray =
                    refractedPoint(Offset(x, size), Offset(size, size), minOf(size, 18f), 24f, .12f)
                assertTrue(ray.x.isFinite() && ray.y.isFinite())
                assertTrue(ray.x in -size..size && ray.y in -size..size)
            }
        }
    }
}
