package com.audnext.reader.feature

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.lerp
import com.audnext.reader.domain.Book
import kotlin.math.cos
import kotlin.math.sin

/** Keep the cover's hue, not its exposure. Limit chroma before mapping back to the display. */
internal fun playerAccent(hue: Float, dark: Boolean): Color {
    val chroma = if (dark) .125f else .155f
    return Color(
            if (dark) .835f else .455f,
            cos(hue) * chroma,
            sin(hue) * chroma,
            1f,
            ColorSpaces.Oklab,
        )
        .convert(ColorSpaces.Srgb)
}

/** Alpha is the influence of the artwork during the transition. All theme roles stay opaque. */
internal fun playerColors(base: ColorScheme, tint: Color, dark: Boolean): ColorScheme {
    if (tint.alpha == 0f) return base
    val accent = tint.copy(alpha = 1f)
    val paper = if (dark) Color(0xFF101013) else Color.White
    val ink = if (dark) Color(0xFFF8F8FA) else Color(0xFF17171B)
    fun mix(original: Color, neutral: Color, amount: Float): Color {
        val tone = lerp(neutral, accent, amount)
        return if (tint.alpha == 1f) tone else lerp(original, tone, tint.alpha)
    }
    fun surface(original: Color, day: Float, night: Float) =
        mix(original, paper, if (dark) night else day)

    val black = dark && base.surface == Color.Black
    val page = if (black) Color.Black else surface(base.surface, .035f, .055f)
    return base.copy(
        primary = accent,
        onPrimary = surface(base.onPrimary, 0f, .08f),
        primaryContainer = surface(base.primaryContainer, .23f, .25f),
        onPrimaryContainer = mix(base.onPrimaryContainer, ink, .46f),
        secondary = mix(base.secondary, ink, .78f),
        onSecondary = surface(base.onSecondary, 0f, .08f),
        secondaryContainer = surface(base.secondaryContainer, .155f, .19f),
        onSecondaryContainer = mix(base.onSecondaryContainer, ink, .35f),
        background = page,
        onBackground = mix(base.onBackground, ink, .13f),
        surface = page,
        onSurface = mix(base.onSurface, ink, .13f),
        surfaceVariant = surface(base.surfaceVariant, .13f, .18f),
        onSurfaceVariant = mix(base.onSurfaceVariant, ink, .61f),
        surfaceContainerLowest =
            if (black) base.surfaceContainerLowest
            else surface(base.surfaceContainerLowest, 0f, .04f),
        surfaceContainerLow =
            if (black) base.surfaceContainerLow else surface(base.surfaceContainerLow, .065f, .08f),
        surfaceContainer = surface(base.surfaceContainer, .09f, .12f),
        surfaceContainerHigh = surface(base.surfaceContainerHigh, .125f, .16f),
        surfaceContainerHighest = surface(base.surfaceContainerHighest, .16f, .20f),
        surfaceTint = accent,
        outlineVariant = surface(base.outlineVariant, .22f, .29f),
    )
}

@Composable
internal fun playerTint(jacket: JacketSource?): Color {
    val ui = glass
    val prefs = reader.prefs
    val base = colors.primary
    val hue = if (prefs.playerCoverColors && !prefs.nightPlayer) jacket?.light?.hue else null
    val target =
        remember(hue, ui.dark, base) {
            if (hue == null) base.copy(alpha = 0f) else playerAccent(hue, ui.dark)
        }
    // A change of day/night mode must never animate light text across a light surface.
    if (!ui.animate || prefs.nightPlayer) return target
    return key(ui.dark) {
        animateColorAsState(target, tween(380), label = "播放器封面配色").value
    }
}

@Composable
internal fun PlayerTheme(jacket: JacketSource?, content: @Composable () -> Unit) {
    val base = colors
    val ui = glass
    val bedtime = reader.prefs.nightPlayer
    val tint = playerTint(jacket)
    val scheme =
        remember(base, tint, ui.dark, bedtime) {
            if (bedtime) nightPlayerColors else playerColors(base, tint, ui.dark)
        }
    val material =
        if (bedtime) GlassContext(ui.options, dark = true) else ui.copy(coverStrength = tint.alpha)
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(
            LocalContentColor provides scheme.onSurface,
            LocalGlass provides material,
            content = content,
        )
    }
}

@Composable
internal fun PlayerBackdrop(
    book: Book?,
    side: Boolean = false,
    large: Boolean = true,
    content: @Composable () -> Unit,
) {
    val r = reader
    val jacket = rememberJacket(book, large, player = true)
    // The expanded player can be presented over the tablet player. Only the foreground
    // player lends its swatch to the shared sheets, never the home banner or an album preview.
    if (!side || LocalPlayerMotion.current?.visible != true) {
        DisposableEffect(r, jacket) {
            r.playerJacket = jacket
            onDispose {
                if (r.playerJacket === jacket) r.playerJacket = null
            }
        }
    }
    PlayerTheme(jacket) {
        ArtworkBackdrop(jacket, player = true, content = content)
    }
}
