package com.audnext.reader.feature

import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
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
    return if (blurred) colors.surface.copy(alpha = if (glass.dark) .83f else .85f)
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
