package com.audnext.reader.feature

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/** Limit the wash beneath labels, independently of the saturation and lightness of the jacket. */
internal fun jacketDye(ink: Color, dark: Boolean): Color {
    fun tint(channel: Float) = if (dark) .018f + .26f * channel else .69f + .31f * channel
    return Color(tint(ink.red), tint(ink.green), tint(ink.blue), ink.alpha)
}

private fun DrawScope.paintWash(light: JacketLight, dark: Boolean, dock: Boolean) {
    val sky = jacketDye(light.upper, dark)
    val deep = jacketDye(light.lower, dark)
    val glint = jacketDye(light.accent, dark)
    val wide = size.width > size.height
    val x = size.width * if (wide && !dock) .24f else .5f
    val y = size.height * if (wide) .44f else .29f
    val radius = size.minDimension.coerceAtLeast(1f)
    val wash =
        Brush.linearGradient(
            colors = listOf(sky, deep),
            start = Offset.Zero,
            end =
                if (dock) Offset(size.width, size.height)
                else Offset(size.width * .32f, size.height),
        )
    fun pool(color: Color, origin: Offset, spread: Float) =
        Brush.radialGradient(
            listOf(color, color.copy(alpha = 0f)),
            origin,
            (radius * spread).coerceAtLeast(1f),
        )
    val top = pool(sky, Offset(x - .28f * radius, y - .24f * radius), .86f)
    val glow = pool(glint, Offset(x + .30f * radius, y), .68f)
    val bottom = pool(deep, Offset(x, y + .37f * radius), .76f)
    drawRect(wash, alpha = if (dock) .32f else .28f)
    drawRect(top, alpha = .64f)
    drawRect(glow, alpha = .47f)
    drawRect(bottom, alpha = .59f)
    if (!dock) {
        // The album ends above the navigation bar. Let the unmodified tide
        // meet it there, and at the edges of an inset wide-screen pane.
        drawRect(
            Brush.verticalGradient(
                0f to if (wide) Color.Transparent else Color.White,
                .12f to Color.White,
                .79f to Color.White,
                .98f to Color.Transparent,
            ),
            blendMode = BlendMode.DstIn,
        )
        if (wide) {
            drawRect(
                Brush.horizontalGradient(
                    0f to Color.Transparent,
                    .07f to Color.White,
                    .93f to Color.White,
                    1f to Color.Transparent,
                ),
                blendMode = BlendMode.DstIn,
            )
        }
    }
}

// The cover contributes only low frequencies. Blend the four gradients once
// on a small canvas. Keep the fine edges of the tide at display resolution.
@Composable
internal fun Modifier.jacketWash(
    source: JacketSource,
    dark: Boolean,
    dock: Boolean = false,
): Modifier {
    val light = source.light ?: return this
    val motion = glass.motion
    val opacity = remember(source) { Animatable(if (motion) 0f else 1f) }
    LaunchedEffect(opacity, motion) {
        if (motion) opacity.animateTo(1f, tween(400)) else opacity.snapTo(1f)
    }
    val overlay =
        remember(light, dark, dock, opacity) {
            Modifier.drawWithCache {
                val scale = 128f / size.maxDimension.coerceAtLeast(1f)
                val w = (size.width * scale).roundToInt().coerceAtLeast(1)
                val h = (size.height * scale).roundToInt().coerceAtLeast(1)
                val field = ImageBitmap(w, h)
                CanvasDrawScope().draw(
                    this,
                    layoutDirection,
                    Canvas(field),
                    Size(w.toFloat(), h.toFloat()),
                ) {
                    paintWash(light, dark, dock)
                }
                val viewport = IntSize(size.width.roundToInt(), size.height.roundToInt())
                onDrawBehind {
                    drawImage(
                        field,
                        dstSize = viewport,
                        alpha = opacity.value,
                        filterQuality = FilterQuality.Low,
                    )
                }
            }
        }
    return then(overlay)
}

/**
 * The visible jacket supplies the colours. Keep a single tint layer above the actual tide, below
 * the glass controls. Never sample the page or decode a second copy of the book just to generate a
 * background.
 */
@Composable
internal fun ArtworkBackdrop(
    jacket: JacketSource?,
    player: Boolean = false,
    content: @Composable () -> Unit,
) {
    val ui = glass
    val black = colors.surface == Color.Black
    val wash = jacket != null && ui.clear && !black && (!player || ui.coverStrength > 0f)
    val scene = key(jacket) { rememberGlassSource(wash && ui.wallpaper != null, offscreen = true) }
    Box(Modifier.fillMaxSize()) {
        if (player && (black || !ui.clear)) Box(Modifier.matchParentSize().background(colors.surface))
        if (wash) {
            Box(
                Modifier.matchParentSize()
                    .clearAndSetSemantics {}
                    .clipToBounds()
                    .glassSource(scene, ui.wallpaper)
                    .then(
                        if (player) Modifier.background(colors.primaryContainer.copy(alpha = .50f * ui.coverStrength))
                        else Modifier
                    )
                    .jacketWash(jacket, ui.dark)
            )
        }
        val env = if (scene == null) ui else ui.copy(wallpaper = scene, softWallpaper = null)
        CompositionLocalProvider(LocalGlass provides env, LocalJacket provides jacket) {
            content()
        }
    }
}
