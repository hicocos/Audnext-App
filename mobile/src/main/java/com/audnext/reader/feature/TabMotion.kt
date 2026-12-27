package com.audnext.reader.feature

import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs

internal fun tabAfterDrag(index: Int, count: Int, dx: Float, threshold: Float, rtl: Boolean): Int {
    if (count < 2 || threshold <= 0f || abs(dx) < threshold) return index
    val next = index + if ((dx < 0f) xor rtl) 1 else -1
    return if (next in 0 until count) next else index
}

/**
 * The new tab owns the content immediately. In particular a departing directory must not keep its
 * sticky header, scroll listener or data request alive while a new one takes over.
 */
@Composable
internal fun TabBody(
    page: Int,
    count: Int,
    onSelect: (Int) -> Unit,
    animateContent: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val animate = animateContent && glass.animate
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val select by rememberUpdatedState(onSelect)
    val previous = remember { mutableIntStateOf(page) }
    val entry =
        remember(page, animate) {
            Animatable(if (animate) page.compareTo(previous.intValue).toFloat() else 0f)
        }
    SideEffect { previous.intValue = page }
    LaunchedEffect(entry) {
        if (entry.value != 0f) entry.animateTo(0f, tween(240, easing = FastOutSlowInEasing))
    }
    var drag by remember(page, count) { mutableFloatStateOf(0f) }
    val offset =
        key(page) {
            animateFloatAsState(
                if (animate) drag else 0f,
                if (!animate || drag != 0f) snap() else spring(.88f, 460f),
                label = "标签回位",
            )
        }
    Box(
        Modifier.fillMaxSize().clipToBounds().pointerInput(page, count, rtl) {
            fun threshold() = minOf(size.width * .22f, 88.dp.toPx())
            detectHorizontalDragGestures(
                onDragStart = { drag = 0f },
                onHorizontalDrag = { _, change -> drag += change },
                onDragCancel = { drag = 0f },
                onDragEnd = {
                    val next = tabAfterDrag(page, count, drag, threshold(), rtl)
                    drag = 0f
                    if (next != page) select(next)
                },
            )
        }
    ) {
        Column(
            Modifier.fillMaxSize().graphicsLayer {
                val fraction = entry.value
                val distance = minOf(54.dp.toPx(), size.width * .14f)
                val pull = (offset.value * .32f).coerceIn(-distance, distance)
                translationX = pull + fraction * distance * if (rtl) -1f else 1f
                alpha = 1f - abs(fraction) * .28f
            },
            content = content,
        )
    }
}
