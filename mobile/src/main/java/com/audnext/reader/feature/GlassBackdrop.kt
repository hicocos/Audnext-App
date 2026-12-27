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
import androidx.compose.ui.graphics.drawscope.translate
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
                if (background != null && !background.layer.isReleased) {
                    val offset = background.origin - source.origin
                    translate(offset.x, offset.y) { drawLayer(background.layer) }
                }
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
    login: Boolean = false,
    content: @Composable () -> Unit,
) {
    val connected = accountId != null
    val dark = colors.surface.luminance() < .4f
    val active = options.liquidGlass && !options.reduceTransparency
    val parent = glass
    val tide = parent.wallpaper
    // An expanded player shares the same window and tide as the library.
    // Avoid decoding/recording another full-screen wallpaper for the overlay.
    if (player && active && !bedtime && parent.dark == dark && tide != null) {
        CompositionLocalProvider(LocalGlass provides parent.copy(page = null)) {
            Box(
                Modifier.fillMaxSize().drawWithContent {
                    if (!tide.layer.isReleased) drawLayer(tide.layer)
                    drawContent()
                }
            ) {
                content()
            }
        }
        return
    }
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
    val paper = colors.surface
    val bitmap =
        if (active && !(dark && (black || bedtime))) {
            ImageBitmap.imageResource(
                when {
                    login -> R.drawable.harbor
                    dark -> R.drawable.tide_night
                    else -> R.drawable.tide_day
                }
            )
        } else null
    // The tide artwork already has separate, contrast-balanced day and night versions.
    val wash = if (login && dark) Color(0x5504172C) else Color.Transparent
    val compat =
        remember(bitmap, wash, login) {
            if (Build.VERSION.SDK_INT < 33 && bitmap != null) SoftWallpaper(bitmap, wash, login)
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
                    if (image == null) drawRect(paper)
                    else {
                        val viewport = IntSize(size.width.toInt(), size.height.toInt())
                        val crop =
                            wallpaperCrop(IntSize(image.width, image.height), viewport, login)
                        drawImage(
                            image,
                            srcOffset = crop.topLeft,
                            srcSize = crop.size,
                            dstSize = viewport,
                            filterQuality = FilterQuality.Low,
                        )
                        if (wash.alpha > 0f) drawRect(wash)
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
