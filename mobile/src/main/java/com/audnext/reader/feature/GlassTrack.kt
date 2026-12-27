package com.audnext.reader.feature

import android.os.Build
import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlin.math.abs
import kotlin.math.roundToInt

internal class DockLens(
    val center: State<Float>,
    val tail: State<Float>,
    val dragging: Boolean,
) {
    fun focus(index: Int) = 1f - glide(.04f, .96f, abs(center.value - index))

    fun speed() = (center.value - tail.value).coerceIn(-.9f, .9f)
}

internal val LocalDockLens = compositionLocalOf<DockLens?> { null }

/** Android 8 can replace an outer outline clip with the one on the child artwork or lens. */
internal fun Modifier.clipNestedPill(): Modifier {
    if (Build.VERSION.SDK_INT >= 28) return clip(CircleShape)
    return drawWithCache {
        val mask = Path().apply {
            addRoundRect(RoundRect(Rect(Offset.Zero, size), CornerRadius(size.minDimension / 2f)))
        }
        onDrawWithContent {
            clipPath(mask) { this@onDrawWithContent.drawContent() }
        }
    }
}

internal fun slotAt(position: Float, width: Float, count: Int, rtl: Boolean): Float {
    if (count <= 1 || width <= 0f) return 0f
    val normalized = (position / width).coerceIn(0f, 1f)
    val index = (if (rtl) 1f - normalized else normalized) * count - .5f
    return index.coerceIn(0f, count - 1f)
}

internal fun dockRoute(index: Int): String? =
    when (index) {
        0 -> "home"
        1 -> "discover"
        3 -> "shelf"
        4 -> "me"
        else -> null
    }

/**
 * One piece of glass under the row, and a travelling lens above it. Two springs stay slightly out
 * of phase, stretching the lens briefly as it crosses a gap.
 */
@Composable
internal fun GlassTrack(
    selected: Int,
    count: Int,
    modifier: Modifier = Modifier,
    dock: Boolean = false,
    live: Boolean = false,
    onDragSelect: ((Int) -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val moving = glass.motion
    val page = if (dock && live) glass.page else null
    val raised = rememberGlassSource(offscreen = page != null)
    val track = if (dock) GlassKind.Dock else GlassKind.Track
    val pad = if (dock) 5.dp else 4.dp
    val change by rememberUpdatedState(onDragSelect)
    val feedback = LocalHapticFeedback.current
    val tick by rememberUpdatedState(moving && dock)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var held by remember(count, selected) { mutableStateOf<Float?>(null) }
    val gesture =
        if (onDragSelect == null) Modifier
        else
            Modifier.pointerInput(rtl, count, selected) {
                val margin = pad.toPx()
                fun at(x: Float) = slotAt(x - margin, size.width - margin * 2, count, rtl)
                detectDragGestures(
                    orientationLock = Orientation.Horizontal,
                    shouldAwaitTouchSlop = { true },
                    onDragStart = { _, start, _ -> held = at(start.position.x) },
                    onDrag = { event, _ ->
                        event.consume()
                        val next = at(event.position.x)
                        val index = next.roundToInt()
                        if (tick && index != held?.roundToInt() && dockRoute(index) != null) {
                            feedback.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        }
                        held = next
                    },
                    onDragCancel = { held = null },
                    onDragEnd = { up ->
                        // A busy frame may batch several moves. Use the actual release
                        // position so a fast swipe still lands on the intended tab.
                        val next = at(up.position.x).roundToInt()
                        held = null
                        if (next != selected) change?.invoke(next)
                    },
                )
            }
    BoxWithConstraints(modifier.selectableGroup().then(gesture)) {
        val slot = (maxWidth - pad * 2) / count
        val steps = held ?: selected.coerceIn(0, count - 1).toFloat()
        val center =
            animateFloatAsState(
                steps,
                if (moving && held == null) spring(.91f, 385f) else snap(),
                label = "tab position",
            )
        val tail =
            animateFloatAsState(
                steps,
                if (moving) spring(.88f, 245f) else snap(),
                label = "tab trailing edge",
            )
        val pressed = held != null
        val lens = remember(center, tail, pressed) { DockLens(center, tail, pressed) }
        val pressure =
            animateFloatAsState(
                if (moving && pressed) 1f else 0f,
                if (moving) spring(.62f, 405f) else snap(),
                label = "lens pressure",
            )
        val jacket = if (dock) LocalJacket.current else null
        Box(
            Modifier.matchParentSize()
                .glassSource(raised)
                .liquid(track, source = page ?: glass.wallpaper)
                .then(
                    if (jacket != null) Modifier.jacketWash(jacket, glass.dark, dock = true)
                    else Modifier
                )
        )
        if (selected in 0 until count) {
            val active =
                when {
                    !glass.clear -> colors.primaryContainer
                    glass.dark -> lerp(colors.primary, colors.primaryContainer, .34f)
                    else -> lerp(colors.primary, colors.primaryContainer, .80f)
                }
            Box(Modifier.matchParentSize().padding(pad).clipNestedPill()) {
                Box(
                    Modifier.offset { IntOffset((center.value * slot.toPx()).roundToInt(), 0) }
                        .width(slot)
                        .fillMaxHeight()
                        .graphicsLayer {
                            val stretch = abs(lens.speed())
                            // Tuck the lens into the middle play control as it passes through.
                            val crossing = if (dock) lens.focus(2) else 0f
                            scaleX =
                                (1f + .34f * stretch + .06f * pressure.value) *
                                    (1f - .43f * crossing)
                            scaleY = 1f - .125f * stretch - .26f * crossing
                            alpha = 1f - .68f * crossing
                            translationY = -1.5.dp.toPx() * pressure.value
                        }
                        .liquid(GlassKind.Lens, tint = active, source = raised)
                        .drawWithContent {
                            drawContent()
                            val intensity = abs(center.value - tail.value).coerceIn(0f, .85f)
                            if (moving && intensity > .01f) {
                                val towardsEnd = (center.value > tail.value) != rtl
                                val origin =
                                    Offset(if (towardsEnd) size.width else 0f, size.height * .4f)
                                drawRect(
                                    Brush.radialGradient(
                                        listOf(
                                            Color.White.copy(alpha = .58f * intensity),
                                            Color.Transparent,
                                        ),
                                        origin,
                                        radius = size.width.coerceAtLeast(1f),
                                    )
                                )
                            }
                        }
                )
            }
        }
        CompositionLocalProvider(LocalDockLens provides if (moving && dock) lens else null) {
            Row(
                Modifier.fillMaxWidth().padding(pad),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}

@Composable
internal fun SegmentedGlass(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    GlassTrack(selected, labels.size, Modifier.fillMaxWidth(), onDragSelect = onSelect) {
        labels.forEachIndexed { index, label ->
            val active = selected == index
            Box(
                Modifier.weight(1f)
                    .clip(CircleShape)
                    .selectable(active, role = Role.Tab) { onSelect(index) }
                    .heightIn(min = 40.dp)
                    .padding(horizontal = 3.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    color = if (active) colors.primary else colors.onSurface,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                )
            }
        }
    }
}
