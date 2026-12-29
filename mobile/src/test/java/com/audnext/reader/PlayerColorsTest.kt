package com.audnext.reader

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.audnext.reader.core.json
import com.audnext.reader.data.Preferences
import com.audnext.reader.domain.Appearance
import com.audnext.reader.feature.jacketLight
import com.audnext.reader.feature.playerAccent
import com.audnext.reader.feature.playerColors
import kotlin.math.PI
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class PlayerColorsTest {
    @Test
    fun existingAccountsKeepTheirThemeAndCanOptOutLocally() {
        val previous =
            json.decodeFromString<Preferences>(
                """{"accent":"wallpaper","true_black":true,"night_player":true}"""
            )
        assertTrue(previous.playerCoverColors)
        val saved = previous.copy(playerCoverColors = false)
        assertEquals(saved, json.decodeFromString<Preferences>(json.encodeToString(saved)))
        assertEquals("wallpaper", saved.accent)
        assertTrue(saved.trueBlack && saved.nightPlayer)
        assertFalse(json.encodeToString(Appearance()).contains("player_cover_colors"))
    }

    @Test
    fun sparseLogosAndNeutralOrTransparentCoversLeaveTheAppThemeAlone() {
        for (color in
            listOf(
                Color.Black,
                Color.White,
                Color.Gray,
                Color(0xFF868382),
                Color.Transparent,
                Color.Red.copy(.1f),
            )) {
            var samples = 0
            val light =
                jacketLight(1, 1, 1f) { _, _ ->
                    if (samples++ < 2) Color.Blue else color
                }
            assertEquals(63, samples)
            assertNull(light.hue)
        }
        val app = lightColorScheme()
        assertSame(app, playerColors(app, app.primary.copy(alpha = 0f), false))
    }

    @Test
    fun dominantCoverColourSurvivesLabelsCroppingAndCompetingHues() {
        val red =
            jacketLight(700, 900, 1f) { x, y ->
                when {
                    y < 150 || y > 750 -> Color.Blue
                    y < 230 -> Color.White
                    x < 150 -> Color.Cyan
                    else -> Color(0xFFB41932)
                }
            }
        val blue =
            jacketLight(20, 10, 1f) { x, _ ->
                if (x in 5..14) Color(0xFF133998) else Color.Red
            }
        for (dark in listOf(false, true)) {
            val warm = playerAccent(requireNotNull(red.hue), dark)
            val cool = playerAccent(requireNotNull(blue.hue), dark)
            assertTrue(warm.red > warm.green && warm.red > warm.blue)
            assertTrue(cool.blue > cool.red && cool.blue > cool.green)
        }
    }

    private fun readable(ink: Color, paper: Color) {
        val a = ink.luminance()
        val b = paper.luminance()
        val ratio = (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)
        assertTrue("Contrast $ratio for $ink on $paper", ratio >= 4.5f)
    }

    @Test
    fun hueWheelAndTransitionsKeepControlsLabelsAndContainersReadable() {
        for (dark in listOf(false, true)) {
            val base = if (dark) darkColorScheme() else lightColorScheme()
            for (degrees in 0 until 360 step 5) {
                val hue = (degrees * PI / 180).toFloat()
                val target = playerAccent(hue, dark)
                for (step in 0..4) {
                    val tint = lerp(base.primary.copy(alpha = 0f), target, step / 4f)
                    val scheme = playerColors(base, tint, dark)
                    readable(scheme.onSurface, scheme.surface)
                    readable(scheme.onSurfaceVariant, scheme.surface)
                    readable(scheme.primary, scheme.surface)
                    readable(scheme.onPrimary, scheme.primary)
                    readable(scheme.onPrimaryContainer, scheme.primaryContainer)
                    readable(scheme.onSecondaryContainer, scheme.secondaryContainer)
                    readable(scheme.onSecondary, scheme.secondary)
                    assertEquals(base.error, scheme.error)
                }
            }
        }
    }

    @Test
    fun blackBackgroundSurvivesEveryStageOfTheTransition() {
        val black = darkColorScheme(surface = Color.Black, background = Color.Black)
        val primary = playerAccent(.45f, true)
        for (step in 0..5) {
            val tint = lerp(black.primary.copy(alpha = 0f), primary, step / 5f)
            val scheme = playerColors(black, tint, true)
            assertEquals(Color.Black, scheme.surface)
            assertEquals(Color.Black, scheme.background)
            assertEquals(black.surfaceContainerLow, scheme.surfaceContainerLow)
            readable(scheme.primary, scheme.surface)
        }
    }
}
