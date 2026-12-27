package com.audnext.reader.feature

import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider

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
