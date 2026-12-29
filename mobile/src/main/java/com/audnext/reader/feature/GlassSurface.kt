package com.audnext.reader.feature

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.*
import kotlin.math.*

// Values are density-independent. Large panels get only a coat and a polished rim.
// Keep live filtering on small interactive surfaces where the background moves.
internal enum class GlassKind(
    val blur: Float,
    val depth: Float,
    val zoom: Float,
    val light: Float,
    val dark: Float,
    val lift: Float,
) {
    Panel(0f, 0f, 0f, .51f, .57f, 0f),
    Frost(11f, 22f, .018f, .82f, .79f, 8f),
    Banner(3.8f, 21f, .028f, .36f, .37f, 4f),
    Field(3.8f, 21f, .027f, .48f, .53f, 4f),
    Control(2.6f, 14f, .045f, .34f, .38f, 3f),
    Tinted(3f, 14f, .04f, .89f, .89f, 5f),
    Orb(1.3f, 24f, .11f, .18f, .16f, 9f),
    Dock(9f, 23f, .028f, .48f, .58f, 9f),
    Track(1f, 9f, .012f, .28f, .31f, 0f),
    Knob(.45f, 13f, .28f, .52f, .53f, 3f),
    Sample(0f, 10f, .30f, .07f, .06f, 3f),
    Lens(1.1f, 15f, .13f, .68f, .31f, 2f),
}

@Stable
internal class TouchLight {
    var pressed by mutableStateOf(false)
    var pointer by mutableStateOf(Offset.Zero)
}

/** Observe, without consuming, taps, swipes and long presses owned by the underlying control. */
internal fun Modifier.observeLight(state: TouchLight, centered: Boolean = false): Modifier =
    pointerInput(state, centered) {
        awaitEachGesture {
            val down = awaitFirstDown(false, PointerEventPass.Initial)
            val origin = if (centered) Offset(size.width / 2f, size.height / 2f) else Offset.Zero
            if (!down.position.isFinite) return@awaitEachGesture
            state.pointer = down.position - origin
            state.pressed = true
            try {
                while (true) {
                    val change =
                        awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull {
                            it.id == down.id
                        } ?: break
                    if (!change.pressed || !change.position.isFinite) break
                    state.pointer = change.position - origin
                }
            } finally {
                state.pressed = false
            }
        }
    }

@Composable
internal fun Modifier.liquid(
    kind: GlassKind = GlassKind.Control,
    radius: Dp = 1000.dp,
    tint: Color = Color.Unspecified,
    reactive: Boolean = false,
    source: GlassSource? = glass.wallpaper,
): Modifier {
    val context = glass
    if (!context.enabled) return this
    val dark = context.dark
    val shape = RoundedCornerShape(radius)
    val isSmall = kind != GlassKind.Panel
    val optical = isSmall && context.clear
    val legacy = if (optical && source === context.wallpaper) context.softWallpaper else null
    val crop = if (optical && source != null && legacy == null) rememberGraphicsLayer() else null
    // Avoid allocating a new RenderEffect on player position ticks and every scroll frame.
    val filter =
        remember(crop, legacy, kind, radius, androidx.compose.ui.platform.LocalDensity.current) {
            object {
                var bounds = IntSize.Zero
                var soft: SoftLens? = null
            }
        }
    val origin = remember { mutableStateOf(Offset.Zero) }
    val press = if (context.motion && reactive) remember { TouchLight() } else null
    val pressure =
        if (press != null)
            animateFloatAsState(
                if (press.pressed) 1f else 0f,
                spring(dampingRatio = .63f, stiffness = if (press.pressed) 620f else 290f),
                label = "glass contact",
            )
        else null
    val neutral =
        if (tint.isSpecified) tint else if (dark) colors.surfaceContainerHigh else Color.White
    // The software lens samples the original grid. Add the album colour to its coating
    // without regenerating the grid or the refraction map for each animation frame.
    val amount = if (tint.isSpecified) 0f else context.coverStrength
    val base =
        if (amount == 0f) neutral
        else lerp(neutral, colors.primaryContainer, amount * if (legacy != null) .78f else .36f)
    val opacity = if (dark) kind.dark else kind.light
    val coating =
        base.copy(
            alpha = if (!context.clear) 1f
            else if (legacy != null) base.alpha * (opacity + (1f - opacity) * .51f * amount)
            else base.alpha * opacity
        )
    val contact =
        if (press == null || pressure == null) this
        else
            observeLight(press).graphicsLayer {
                val force = pressure.value
                val stretch =
                    if (kind == GlassKind.Orb) .055f
                    else if (kind == GlassKind.Dock) .009f else .023f
                scaleX = 1f + stretch * force
                scaleY = 1f + stretch * 1.35f * force
                translationX =
                    (press.pointer.x - size.width / 2).coerceIn(-44.dp.toPx(), 44.dp.toPx()) *
                        .07f *
                        force
                translationY =
                    (press.pointer.y - size.height / 2).coerceIn(-32.dp.toPx(), 32.dp.toPx()) *
                        .073f *
                        force
            }
    return contact
        .then(
            if (legacy != null || crop != null)
                Modifier.onGloballyPositioned { origin.value = it.positionInRoot() }
            else Modifier
        )
        .then(
            if (kind.lift > 0f)
                Modifier.shadow(
                    kind.lift.dp,
                    shape,
                    clip = false,
                    ambientColor = Color(0x4F002C39),
                    spotColor = Color(0x79002736),
                )
            else Modifier
        )
        .clip(shape)
        .drawWithCache {
            val limit = (size.minDimension / 2f).coerceAtLeast(.01f)
            val corner = min(radius.toPx(), limit)
            // Blurred backgrounds only need about one sample per dp. The specular
            // stroke, text, outlines and all small moving lenses stay at native resolution.
            val sample =
                if (kind.blur >= 2f && Build.VERSION.SDK_INT >= 31) (1f / density).coerceIn(.4f, 1f)
                else 1f
            val inset = (kind.blur.dp.toPx() * 1.5f * sample).roundToInt() + 1
            val bounds = IntSize(size.width.roundToInt(), size.height.roundToInt())
            val filtered =
                IntSize(ceil(size.width * sample).toInt(), ceil(size.height * sample).toInt())
            val cropSize = IntSize(filtered.width + 2 * inset, filtered.height + 2 * inset)
            if (legacy != null && bounds != filter.bounds && !size.isEmpty()) {
                filter.bounds = bounds
                filter.soft =
                    SoftLens(
                        legacy,
                        bounds,
                        2.15.dp.toPx().coerceAtLeast(1f),
                        corner,
                        kind.depth.dp.toPx(),
                        kind.zoom,
                    )
            }
            val soft = filter.soft
            if (
                crop != null &&
                    Build.VERSION.SDK_INT >= 31 &&
                    !useRasterGlass(Build.VERSION.SDK_INT) &&
                    bounds.width > 0 &&
                    bounds.height > 0 &&
                    filter.bounds != bounds
            ) {
                filter.bounds = bounds
                crop.renderEffect =
                    GlassOptics.create(
                        filtered,
                        inset,
                        corner * sample,
                        kind.blur.dp.toPx() * sample,
                        kind.depth.dp.toPx() * sample,
                        kind.zoom,
                    )
            }
            val sparkle = if (!isSmall) (if (dark) .36f else .63f) else if (dark) .58f else .97f
            val rimWidth = (if (isSmall) 1.0.dp else .76.dp).toPx().coerceAtMost(limit)
            val gleam =
                Brush.linearGradient(
                    0f to Color.White.copy(alpha = sparkle * .97f),
                    .18f to Color.White.copy(alpha = sparkle * .79f),
                    .38f to Color.White.copy(alpha = sparkle * .079f),
                    .65f to Color.White.copy(alpha = sparkle * .049f),
                    .91f to Color.White.copy(alpha = sparkle * .74f),
                    1f to Color.White.copy(alpha = sparkle * .96f),
                    start = Offset.Zero,
                    end = Offset(size.width * .94f, size.height * 1.13f),
                )
            val insetLight =
                if (optical && limit > 8.dp.toPx())
                    Brush.linearGradient(
                        0f to Color.White.copy(.35f),
                        .18f to Color.White.copy(.04f),
                        .42f to Color.Transparent,
                        .68f to Color(0x1102172E),
                        .85f to Color.White.copy(.08f),
                        1f to Color.White.copy(.31f),
                        end = Offset(size.width * .87f, size.height * 1.18f),
                    )
                else null
            val reflection =
                Brush.verticalGradient(
                    0f to Color.White.copy(alpha = sparkle * if (dark) .135f else .29f),
                    .14f to Color.White.copy(alpha = sparkle * .036f),
                    .62f to Color.Transparent,
                    .89f to Color(0xFF00243E).copy(alpha = sparkle * if (dark) .079f else .045f),
                    1f to Color.White.copy(alpha = sparkle * .17f),
                )
            val bevel = CornerRadius((corner - rimWidth / 2f).coerceAtLeast(0f))
            val rimSize = Size(max(0f, size.width - rimWidth), max(0f, size.height - rimWidth))
            val rimPosition = Offset(rimWidth / 2f, rimWidth / 2f)
            onDrawWithContent {
                if (size.isEmpty()) return@onDrawWithContent
                if (soft != null && origin.value.isFinite) {
                    drawImage(
                        soft.at(origin.value),
                        dstSize = bounds,
                        filterQuality = FilterQuality.Low,
                    )
                } else if (
                    crop != null &&
                        !crop.isReleased &&
                        source != null &&
                        origin.value.isFinite &&
                        source.origin.isFinite &&
                        !source.layer.isReleased &&
                        bounds.width > 0 &&
                        bounds.height > 0
                ) {
                    val delta = origin.value - source.origin
                    crop.record(size = cropSize) {
                        // Before AGSL, a moving lens (for example the waveform
                        // preview) can still magnify its local graphics layer.
                        val zoom =
                            if (useRasterGlass(Build.VERSION.SDK_INT)) 1f / (1f - kind.zoom) else 1f
                        scale(zoom) {
                            scale(sample, sample, Offset.Zero) {
                                translate(inset / sample - delta.x, inset / sample - delta.y) {
                                    drawLayer(source.layer)
                                }
                            }
                        }
                    }
                    scale(1f / sample, 1f / sample, Offset.Zero) {
                        translate(-inset.toFloat(), -inset.toFloat()) { drawLayer(crop) }
                    }
                }
                drawRect(coating)
                drawRect(reflection)
                if (insetLight != null) {
                    val p = 2.3.dp.toPx()
                    drawRoundRect(
                        insetLight,
                        Offset(p, p),
                        Size(size.width - 2 * p, size.height - 2 * p),
                        CornerRadius((corner - p).coerceAtLeast(0f)),
                        style = Stroke(p * 1.2f),
                    )
                }
                drawContent()
                drawRoundRect(gleam, rimPosition, rimSize, bevel, style = Stroke(rimWidth))
                val amount = pressure?.value?.coerceIn(0f, 1f) ?: 0f
                if (press != null && amount > 0) {
                    val at = press.pointer
                    val halo =
                        Brush.radialGradient(
                            listOf(Color.White.copy(alpha = .19f * amount), Color.Transparent),
                            center = at,
                            radius = min(96.dp.toPx(), size.maxDimension * .86f).coerceAtLeast(1f),
                        )
                    drawRect(halo)
                    drawRoundRect(
                        Brush.radialGradient(
                            listOf(Color.White.copy(alpha = amount), Color.Transparent),
                            at,
                            72.dp.toPx(),
                        ),
                        rimPosition,
                        rimSize,
                        bevel,
                        style = Stroke(rimWidth * 2.2f),
                    )
                }
            }
        }
}
