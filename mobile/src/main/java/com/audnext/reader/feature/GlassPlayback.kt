package com.audnext.reader.feature

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.*
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * These are the visuals of a Material slider. Seeking, keyboard focus and talkback stay on the
 * slider, so a growing lens never changes its usable track length.
 */
@Composable
internal fun SeekLens(held: Boolean, track: GlassSource?, ratio: Float, atMark: Boolean) {
    val animate = glass.motion
    val open =
        animateFloatAsState(
            if (held && animate) 1f else 0f,
            if (animate) spring(.62f, 405f) else snap(),
            label = "seek lens",
        )
    val follow =
        animateFloatAsState(
            ratio,
            if (held && animate) spring(.78f, 385f) else snap(),
            label = "seek direction",
        )
    val thumb = if (glass.dark) colors.primaryContainer else Color.White
    Box(
        Modifier.size(width = 28.dp, height = 21.dp)
            .graphicsLayer {
                val velocity = abs(ratio - follow.value).coerceAtMost(.1f)
                scaleX = 1f + open.value * (.58f + 2.3f * velocity)
                scaleY = 1f + open.value * (.32f - velocity)
                translationY = -1.5.dp.toPx() * open.value
            }
            .liquid(GlassKind.Knob, tint = thumb, source = track),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(width = 3.dp, height = 11.dp)
                .background(if (atMark) colors.tertiary else colors.primary, CircleShape)
        )
    }
}

@Composable
internal fun TransportButton(
    action: () -> Unit,
    size: Dp,
    pause: Boolean,
    preparing: Boolean,
    content: @Composable () -> Unit,
) {
    val material = glass
    val enamel = if (material.clear && material.dark) colors.primaryContainer else colors.primary
    val foreground = if (material.clear) Color.White else colors.onPrimary
    val style =
        if (material.enabled)
            IconButtonDefaults.filledIconButtonColors(
                containerColor = Color.Transparent,
                contentColor = foreground,
            )
        else IconButtonDefaults.filledIconButtonColors()
    FilledIconButton(
        action,
        Modifier.size(size)
            .transportReflection(pause, colors.primary)
            .liquid(GlassKind.Tinted, tint = enamel, reactive = true, source = null)
            .then(
                if (material.clear) Modifier.transportGlass(colors.primary, material.dark)
                else Modifier
            ),
        colors = style,
    ) {
        content()
        if (glass.enabled && preparing) {
            val indicator = Modifier.size(size - 9.dp).clearAndSetSemantics {}
            if (glass.motion)
                CircularProgressIndicator(indicator, foreground.copy(alpha = .82f), 2.dp)
            else
                CircularProgressIndicator(
                    { .25f },
                    indicator,
                    foreground.copy(alpha = .82f),
                    2.dp,
                )
        }
    }
}

private fun Modifier.transportGlass(accent: Color, dark: Boolean) = drawWithCache {
    val ink =
        if (dark) {
            val floor = minOf(accent.red, accent.green, accent.blue) * .82f
            fun channel(c: Float) = (c - floor) * .78f
            Color(channel(accent.red), channel(accent.green), channel(accent.blue))
        } else accent
    val shoulder =
        Brush.radialGradient(
            0f to lerp(ink, Color.White, .24f),
            .39f to ink,
            .77f to lerp(ink, Color.Black, .26f),
            .94f to lerp(ink, Color.White, .16f),
            1f to Color.White.copy(.69f),
            center = Offset(size.width * .39f, size.height * .31f),
            radius = size.minDimension * .71f,
        )
    val edge =
        Brush.radialGradient(
            .65f to Color.Transparent,
            .87f to Color.White.copy(.075f),
            .95f to Color.White.copy(.23f),
            1f to Color.White.copy(.76f),
        )
    onDrawBehind {
        drawCircle(shoulder)
        drawCircle(edge)
    }
}

/** Parent row is the single switch target for both touch and accessibility. */
@Composable
internal fun LiquidSwitch(checked: Boolean, pressed: Boolean) {
    val motion = glass.motion
    val tint = colors.primary
    val inactive = if (glass.dark) Color(0xFF4C5B62) else Color(0xFFC0CDCF)
    val time =
        animateFloatAsState(
            if (checked) 1f else 0f,
            if (motion) spring(.72f, 470f) else snap(),
            label = "switch",
        )
    val contact by
        animateFloatAsState(
            if (pressed && motion) 1f else 0f,
            if (motion) spring(.76f, 520f) else snap(),
            label = "按住开关",
        )
    val track = rememberGlassSource()
    val pos = time.value
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == LayoutDirection.Rtl
    val phase = (1 - abs(pos * 2 - 1)).coerceIn(0f, 1f)
    Box(Modifier.size(51.dp, 31.dp), contentAlignment = Alignment.CenterStart) {
        Box(
            Modifier.matchParentSize()
                .glassSource(track)
                .background(lerp(inactive, tint, pos.coerceIn(0f, 1f)), CircleShape)
        )
        Box(
            Modifier.offset { IntOffset((3.dp.toPx() + 20.dp.toPx() * pos).roundToInt(), 0) }
                .size(25.dp)
                .graphicsLayer {
                    // Press toward the centre while the outside edge stays anchored.
                    val inward = (1f - 2f * pos) * if (rtl) -1f else 1f
                    val stretch = .19f * contact * (1f - phase)
                    translationX = size.width * stretch * .5f * inward
                    scaleX = 1f + stretch + .28f * phase
                    scaleY = 1f - .06f * contact + .08f * phase
                }
                .liquid(GlassKind.Knob, tint = Color.White, source = track)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = (1f - phase) * .94f))
        )
    }
}
