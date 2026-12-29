package com.audnext.reader.feature

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.audnext.reader.domain.clock
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun seekLabelX(width: Int, labelWidth: Int, thumbWidth: Int, ratio: Float): Int {
    val actualThumb = thumbWidth.coerceIn(0, width.coerceAtLeast(0))
    val center = actualThumb / 2f + (width - actualThumb) * ratio.coerceIn(0f, 1f)
    return (center - labelWidth * .5f)
        .roundToInt()
        .coerceIn(0, (width - labelWidth).coerceAtLeast(0))
}

/**
 * The label is measured independently of the Material slider. Its edges stop before the thumb's do,
 * keeping long chapter times readable at the very beginning and end.
 */
@Composable
internal fun GlassSeekReadout(
    summary: String,
    ratio: Float,
    seeking: Boolean,
    previewMs: Long,
    mark: Long?,
    note: String?,
    enabled: Boolean,
    source: () -> Unit,
) {
    val motion = glass.motion
    val feedback = LocalHapticFeedback.current
    val reveal =
        animateFloatAsState(
            if (seeking) 1f else 0f,
            if (motion) spring(.8f, 600f) else snap(),
            label = "seek preview",
        )
    val time = clock(previewMs)
    val text = if (mark == null) time else "书签  $time  ·  ${note.orEmpty().replace('\n',' ')}"
    // Retain the last value during the release, even when the service's confirmation arrives later.
    var lastPreview by remember { mutableStateOf("") }
    var lastRatio by remember { mutableFloatStateOf(0f) }
    var previousMark by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(seeking, mark) {
        if (seeking && mark != null && previousMark != mark && motion)
            feedback.performHapticFeedback(HapticFeedbackType.SegmentTick)
        previousMark = if (seeking) mark else null
    }
    SideEffect {
        if (seeking) {
            lastPreview = text
            lastRatio = ratio
        }
    }
    Box(Modifier.fillMaxWidth().heightIn(min = 30.dp), contentAlignment = Alignment.Center) {
        Hint(
            summary,
            Modifier.graphicsLayer { alpha = (1f - reveal.value).coerceIn(0f, 1f) }
                .clip(CircleShape)
                .clickable(enabled = enabled && !seeking, onClickLabel = "切换播放来源", onClick = source)
                .padding(horizontal = 8.dp, vertical = 3.dp),
            maxLines = 2,
        )
        if (seeking || reveal.value > .002f) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                Text(
                    if (seeking) text else lastPreview,
                    modifier =
                        Modifier.clearAndSetSemantics {}
                            .layout { measurable, constraints ->
                                val body = measurable.measure(constraints.copy(minWidth = 0))
                                layout(constraints.maxWidth, body.height) {
                                    val x =
                                        seekLabelX(
                                            constraints.maxWidth,
                                            body.width,
                                            28.dp.roundToPx(),
                                            if (seeking) ratio else lastRatio,
                                        )
                                    body.placeRelative(x, 0)
                                }
                            }
                            .graphicsLayer {
                                val p = reveal.value
                                alpha = p.coerceIn(0f, 1f)
                                translationY = (1f - p) * 9.dp.toPx()
                                scaleX = .88f + .12f * p
                                scaleY = .8f + .2f * p
                            }
                            .liquid(
                                GlassKind.Tinted,
                                tint = if (mark == null) colors.primary else colors.tertiary,
                            )
                            .padding(horizontal = 13.dp, vertical = 5.dp),
                    color = if (mark == null) colors.onPrimary else colors.onTertiary,
                    style =
                        TextStyle(
                            fontFeatureSettings = "tnum",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                        ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun SeekTrack(
    progress: Float,
    marks: List<Float>,
    source: GlassSource?,
    held: Boolean,
) {
    val style = glass
    val expand =
        animateFloatAsState(
            if (held && style.enabled) 1f else 0f,
            if (style.motion) spring(.72f, 445f) else snap(),
            label = "seek scale",
        )
    val accent = colors.primary
    val markInk = colors.tertiary
    val border = colors.surface
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(Modifier.fillMaxWidth().height(if (style.enabled) 34.dp else 6.dp).glassSource(source)) {
        val zoom = expand.value
        val h = if (style.enabled) 7.dp.toPx() + 3.dp.toPx() * zoom else 6.dp.toPx()
        val mid = size.height / 2f
        val at = progress.coerceIn(0f, 1f)
        val start = if (rtl) size.width else 0f
        fun x(ratio: Float) = (if (rtl) 1f - ratio else ratio) * size.width
        val radius = androidx.compose.ui.geometry.CornerRadius(h / 2f)
        drawRoundRect(
            accent.copy(alpha = if (style.enabled) .24f else .16f),
            topLeft = Offset(0f, mid - h / 2f),
            size = androidx.compose.ui.geometry.Size(size.width, h),
            cornerRadius = radius,
        )
        drawRoundRect(
            accent,
            topLeft = Offset(minOf(start, x(at)), mid - h / 2f),
            size = androidx.compose.ui.geometry.Size(size.width * at, h),
            cornerRadius = radius,
        )
        if (zoom > .01f) {
            val divisions = (size.width / 9.dp.toPx()).roundToInt().coerceIn(8, 80)
            for (i in 1 until divisions) {
                val value = i.toFloat() / divisions
                val color = if (value <= at) border else accent
                val distance = x(value) - x(at)
                val normalized = distance / 38.dp.toPx()
                val focus = contactScale(normalized * normalized) * zoom.coerceIn(0f, 1f)
                val tick = (if (i % 5 == 0) 2.6f else 1.3f).dp.toPx() * (1f + focus * 3f)
                val displaced = x(value) + distance * focus
                drawLine(
                    color.copy(alpha = (.45f + 2f * focus) * zoom.coerceAtMost(1f)),
                    Offset(displaced, mid - tick),
                    Offset(displaced, mid + tick),
                    1.dp.toPx(),
                    StrokeCap.Round,
                )
            }
        }
        var prior = -100f
        for (ratio in marks) {
            if (ratio * size.width - prior < 5.dp.toPx()) continue
            prior = ratio * size.width
            val point = Offset(x(ratio), mid)
            val focus = 1f - glide(.005f, .05f, abs(at - ratio))
            val r = 2.dp.toPx() + zoom * focus * 2.dp.toPx()
            drawCircle(border, r + 1.dp.toPx(), point)
            drawCircle(markInk, r, point)
        }
    }
}
