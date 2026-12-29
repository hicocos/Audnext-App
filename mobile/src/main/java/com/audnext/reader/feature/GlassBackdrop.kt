package com.audnext.reader.feature

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.*
import com.audnext.reader.data.GlassBackground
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
    val field: ImageBitmap? = null,
    val coverStrength: Float = 0f,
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
    if (source == null || source === background) return this
    return onGloballyPositioned { source.origin = it.positionInRoot() }
        .drawWithContent {
            if (source.layer.isReleased || size.isEmpty()) {
                drawContent()
                return@drawWithContent
            }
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

// The bitmap path samples only the background. It avoids chains of nested graphics layers
// and vendor RuntimeShader compilers on Android 17, while preserving curved edge refraction.
internal fun useRasterGlass(sdk: Int): Boolean = sdk < 33 || sdk >= 37

@Composable
internal fun GlassBackdrop(
    options: MaterialPreferences,
    accountId: String?,
    player: Boolean,
    black: Boolean,
    bedtime: Boolean,
    content: @Composable () -> Unit,
) {
    val dark = colors.surface.luminance() < .4f
    val active = options.liquidGlass && !options.reduceTransparency && !(dark && (black || bedtime))
    val parent = glass
    val viewport = LocalWindowInfo.current.containerSize
    val shared = player && parent.dark == dark && parent.options.background == options.background
    val field =
        if (active && viewport.width > 0 && viewport.height > 0)
            parent.field?.takeIf { shared } ?: fieldImage(viewport, options.background, dark)
        else null
    val raster = useRasterGlass(Build.VERSION.SDK_INT) || !LocalView.current.isHardwareAccelerated
    val scene = rememberGlassSource(!raster && field != null)
    val page =
        key(accountId) {
            rememberGlassSource(
                !raster && scene != null && accountId != null && !player,
                offscreen = true,
            )
        }
    val background = options.background
    val soft =
        if (raster && field != null) {
            parent.softWallpaper?.takeIf { shared && it.viewport == viewport }
                ?: remember(field, viewport, dark, background) {
                    val wash =
                        if (background != GlassBackground.WAVE) Color.Transparent
                        else if (dark) Color(0x8c0b1826) else Color(0xa9f7ffff)
                    SoftWallpaper(field, wash, viewport)
                }
        } else null
    val context =
        remember(options, dark, scene, page, soft, field) {
            GlassContext(options, dark, scene, page, soft, field)
        }
    val light =
        if (field != null && context.motion && background != GlassBackground.WAVE)
            remember { TouchLight() }
        else null
    CompositionLocalProvider(LocalGlass provides context) {
        Box(
            Modifier.fillMaxSize()
                .then(if (light != null) Modifier.observeLight(light) else Modifier)
        ) {
            if (field != null)
                FieldLayer(field, background, dark, scene, light, Modifier.matchParentSize())
            content()
        }
    }
}
