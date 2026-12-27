package com.audnext.reader.feature

import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider

/** Keep the sheet opaque when the compositor cannot frost the page behind it. */
@Composable
internal fun sheetPaper(): Color {
    if (!glass.clear || Build.VERSION.SDK_INT < 31 || colors.surface == Color.Black)
        return colors.surfaceContainerLowest
    val manager =
        LocalContext.current.getSystemService(WindowManager::class.java)
            ?: return colors.surfaceContainerLowest
    var blurred by remember(manager) { mutableStateOf(manager.isCrossWindowBlurEnabled) }
    DisposableEffect(manager) {
        val change = java.util.function.Consumer<Boolean> { blurred = it }
        manager.addCrossWindowBlurEnabledListener(change)
        onDispose { manager.removeCrossWindowBlurEnabledListener(change) }
    }
    return if (blurred) colors.surface.copy(alpha = if (glass.dark) .79f else .82f)
    else colors.surfaceContainerLowest
}

/**
 * ModalBottomSheet lives in a separate Dialog window. Ask the compositor to blur just the windows
 * behind it, never the sheet's controls or text.
 */
@Composable
internal fun BlurBehindSheet() {
    if (!glass.clear || Build.VERSION.SDK_INT < 31) return
    val view = LocalView.current
    val radius = with(LocalDensity.current) { 12.dp.roundToPx() }
    DisposableEffect(view, radius) {
        val provider =
            generateSequence(view) { it.parent as? View }
                .filterIsInstance<DialogWindowProvider>()
                .firstOrNull()
        val window = provider?.window
        val flag = WindowManager.LayoutParams.FLAG_BLUR_BEHIND
        val formerRadius = window?.attributes?.blurBehindRadius ?: 0
        val applied = (window?.attributes?.flags ?: 0) and flag != 0
        if (window != null) {
            window.attributes =
                window.attributes.apply {
                    flags = flags or flag
                    blurBehindRadius = radius
                }
        }
        onDispose {
            if (window != null) {
                window.attributes =
                    window.attributes.apply {
                        if (!applied) flags = flags and flag.inv()
                        blurBehindRadius = formerRadius
                    }
            }
        }
    }
}

/**
 * Dialog windows have their own render targets. Keep all highlights local to the sheet and use only
 * a colour from the selected jacket, never a screenshot.
 */
@Composable
internal fun Modifier.sheetReflection(): Modifier {
    val ui = glass
    if (!ui.clear || colors.surface == Color.Black) return this
    val pigment = LocalJacket.current?.light?.accent ?: colors.primary
    val finger = if (ui.motion) remember { TouchLight() } else null
    val energy =
        if (finger != null)
            animateFloatAsState(if (finger.pressed) 1f else 0f, spring(.9f, 190f), label = "浮层边光")
        else null
    return clipToBounds()
        .then(if (finger != null) Modifier.observeLight(finger) else Modifier)
        .drawWithCache {
            val radius = minOf(size.width / 2f, 32.dp.toPx())
            val top = CornerRadius(radius)
            val shape =
                Path().apply {
                    addRoundRect(
                        RoundRect(
                            Rect(Offset.Zero, Size(size.width, size.height + radius)),
                            topLeft = top,
                            topRight = top,
                        )
                    )
                }
            val rim =
                Brush.verticalGradient(
                    0f to Color.White.copy(.80f),
                    .45f to Color.White.copy(.29f),
                    1f to Color.Transparent,
                )
            val tint =
                Brush.verticalGradient(
                    listOf(pigment.copy(if (ui.dark) .14f else .11f), Color.Transparent)
                )
            val edge = Stroke(2.dp.toPx())
            val spot = 120.dp.toPx()
            onDrawWithContent {
                drawContent()
                clipPath(shape) {
                    drawRect(tint)
                    drawPath(shape, rim, style = edge)
                    val strength = energy?.value?.coerceIn(0f, 1f) ?: 0f
                    if (finger != null && strength > .005f) {
                        val shine =
                            Brush.radialGradient(
                                listOf(Color.White, Color.Transparent),
                                finger.pointer,
                                spot,
                            )
                        drawRect(shine, alpha = .095f * strength)
                        drawPath(shape, shine, alpha = strength, style = Stroke(4.dp.toPx()))
                    }
                }
            }
        }
}
