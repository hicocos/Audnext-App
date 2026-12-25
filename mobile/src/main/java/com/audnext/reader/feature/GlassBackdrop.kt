package com.audnext.reader.feature

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.*
import com.audnext.reader.R
import com.audnext.reader.data.MaterialPreferences

internal class GlassSource(val layer: GraphicsLayer) {
    var origin by mutableStateOf(Offset.Zero)
}

internal data class GlassContext(
    val options: MaterialPreferences = MaterialPreferences(liquidGlass = false),
    val dark: Boolean = false,
    val wallpaper: GlassSource? = null,
    val page: GlassSource? = null,
    val softWallpaper: SoftWallpaper? = null,
) {
    val enabled
        get() = options.liquidGlass

    // Interaction feedback is shared with the classic theme. Glass optics stay opt-in.
    val animate
        get() = !options.reduceMotion && android.animation.ValueAnimator.areAnimatorsEnabled()

    val motion
        get() = enabled && animate

    val clear
        get() = enabled && !options.reduceTransparency
}

internal val LocalGlass = compositionLocalOf { GlassContext() }
internal val glass: GlassContext
    @Composable get() = LocalGlass.current
internal val LocalDockInset = compositionLocalOf { 0.dp }

@Composable
internal fun rememberGlassSource(
    active: Boolean = glass.clear,
    offscreen: Boolean = false,
): GlassSource? {
    if (!active || !LocalView.current.isHardwareAccelerated) return null
    val layer = rememberGraphicsLayer()
    return remember(layer, offscreen) {
        layer.compositingStrategy =
            if (offscreen) CompositingStrategy.Offscreen else CompositingStrategy.Auto
        GlassSource(layer)
    }
}

/** Record only layers below a control. Never draw a layer into itself. */
internal fun Modifier.glassSource(source: GlassSource?, background: GlassSource? = null): Modifier {
    if (source == null) return this
    return onGloballyPositioned { source.origin = it.positionInRoot() }
        .drawWithContent {
            source.layer.record {
                if (background != null && !background.layer.isReleased) drawLayer(background.layer)
                this@drawWithContent.drawContent()
            }
            drawLayer(source.layer)
        }
}

@Composable
internal fun GlassBackdrop(
    options: MaterialPreferences,
    accountId: String?,
    player: Boolean,
    black: Boolean,
    bedtime: Boolean,
    content: @Composable () -> Unit,
) {
    val connected = accountId != null
    val dark = colors.surface.luminance() < .4f
    val active = options.liquidGlass && !options.reduceTransparency
    val scene = rememberGlassSource(active)
    // The live dock samples this page again for its blur and moving lens. Composite it
    // once, so animating a small control doesn't replay the entire list and its filters.
    val page =
        key(accountId) {
            rememberGlassSource(
                active && connected && !player && Build.VERSION.SDK_INT >= 31,
                offscreen = true,
            )
        }
    val bitmap =
        if (active && !(dark && (black || bedtime))) {
            ImageBitmap.imageResource(if (dark) R.drawable.tide_night else R.drawable.tide_day)
        } else null
    val wash =
        when {
            !connected -> 0f
            player -> if (dark) .40f else .62f
            else -> if (dark) .59f else .68f
        }
    val paper = colors.surface
    val accent = colors.primary
    val compat =
        remember(bitmap, paper, wash) {
            if (Build.VERSION.SDK_INT < 33 && bitmap != null)
                SoftWallpaper(bitmap, paper.copy(alpha = wash))
            else null
        }
    val context =
        remember(options, dark, scene, page, compat) {
            GlassContext(options, dark, scene, page, compat)
        }
    CompositionLocalProvider(LocalGlass provides context) {
        Box(
            Modifier.fillMaxSize().drawWithContent {
                fun DrawScope.paint(image: ImageBitmap?) {
                    drawRect(paper)
                    if (image != null) {
                        drawImage(
                            image,
                            dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                            filterQuality = FilterQuality.Low,
                        )
                        if (wash > 0) drawRect(paper.copy(alpha = wash))
                        if (connected) drawRect(accent.copy(alpha = .025f))
                    }
                }
                if (scene != null) {
                    scene.layer.record { paint(bitmap) }
                    drawLayer(scene.layer)
                } else paint(bitmap)
                drawContent()
            }
        ) {
            content()
        }
    }
}
