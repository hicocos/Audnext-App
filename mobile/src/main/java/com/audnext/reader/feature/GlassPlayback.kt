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
    val thumb = if (glass.dark) Color(0xFFBEFFF1) else Color.White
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
    val style =
        if (glass.enabled)
            IconButtonDefaults.filledIconButtonColors(
                containerColor = Color.Transparent,
                contentColor = colors.onPrimary,
            )
        else IconButtonDefaults.filledIconButtonColors()
    FilledIconButton(
        action,
        Modifier.size(size)
            .transportReflection(pause, colors.primary)
            .liquid(GlassKind.Tinted, tint = colors.primary, reactive = true),
        colors = style,
    ) {
        content()
        if (glass.enabled && preparing) {
            val indicator = Modifier.size(size - 9.dp).clearAndSetSemantics {}
            if (glass.motion)
                CircularProgressIndicator(indicator, colors.onPrimary.copy(alpha = .82f), 2.dp)
            else
                CircularProgressIndicator(
                    { .25f },
                    indicator,
                    colors.onPrimary.copy(alpha = .82f),
                    2.dp,
                )
        }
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
