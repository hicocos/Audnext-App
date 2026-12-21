package com.audnext.reader.feature

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.audnext.reader.R

internal enum class NoticeKind {
    INFO,
    DONE,
    ERROR,
}

internal data class ReaderNotice(
    override val message: String,
    val kind: NoticeKind = NoticeKind.INFO,
) : SnackbarVisuals {
    override val actionLabel: String? = null
    override val withDismissAction = false
    override val duration = SnackbarDuration.Short
}

// A modal sheet is a separate window. Only the topmost window should announce a result.
internal class NoticeWindows(val state: SnackbarHostState) {
    val sheets = mutableStateListOf<Any>()
}

internal val LocalNotices = compositionLocalOf<NoticeWindows?> { null }

@Composable
internal fun SheetNotice(modifier: Modifier) {
    val windows = LocalNotices.current ?: return
    val token = remember { Any() }
    DisposableEffect(windows, token) {
        windows.sheets.add(token)
        onDispose { windows.sheets.remove(token) }
    }
    ReaderToastHost(windows.state, modifier, token)
}

@Composable
internal fun ReaderToastHost(
    state: SnackbarHostState,
    modifier: Modifier = Modifier,
    window: Any? = null,
) {
    if (LocalNotices.current?.sheets?.lastOrNull() !== window) return
    val motion = glass.animate
    val data = state.currentSnackbarData
    val accessibility = androidx.compose.ui.platform.LocalAccessibilityManager.current
    LaunchedEffect(data) {
        if (data != null) {
            val timeout =
                accessibility?.calculateRecommendedTimeoutMillis(
                    originalTimeoutMillis = 3500L,
                    containsIcons = true,
                    containsText = true,
                    containsControls = true,
                ) ?: 3500L
            kotlinx.coroutines.delay(timeout)
            data.dismiss()
        }
    }
    AnimatedContent(
        targetState = data,
        modifier = modifier,
        contentAlignment = Alignment.BottomCenter,
        transitionSpec = {
            when {
                !motion -> EnterTransition.None togetherWith ExitTransition.None
                initialState == null ->
                    (slideInVertically(tween(215)) { it / 2 } + fadeIn(tween(155))) togetherWith
                        ExitTransition.None
                targetState == null ->
                    EnterTransition.None togetherWith
                        (slideOutVertically(tween(145)) { it / 3 } + fadeOut(tween(120)))
                else -> fadeIn(tween(160)) togetherWith fadeOut(tween(100))
            }.using(SizeTransform(clip = false) { _, _ -> tween(if (motion) 155 else 0) })
        },
        label = "操作结果",
    ) { current ->
        if (current != null) {
            val kind = (current.visuals as? ReaderNotice)?.kind ?: NoticeKind.INFO
            val icon =
                when (kind) {
                    NoticeKind.INFO -> R.drawable.ic_info
                    NoticeKind.DONE -> R.drawable.ic_check_circle
                    NoticeKind.ERROR -> R.drawable.ic_error
                }
            Surface(
                shape = RoundedCornerShape(22.dp),
                color =
                    if (kind == NoticeKind.ERROR) colors.errorContainer else colors.inverseSurface,
                contentColor =
                    if (kind == NoticeKind.ERROR) colors.onErrorContainer
                    else colors.inverseOnSurface,
                shadowElevation = 5.dp,
                modifier =
                    Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                        .widthIn(max = 490.dp)
                        .semantics {
                            liveRegion = LiveRegionMode.Polite
                            dismiss {
                                current.dismiss()
                                true
                            }
                        },
            ) {
                Row(
                    Modifier.clickable(onClickLabel = "关闭提示") { current.dismiss() }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 17.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ReaderIcon(icon, null, Modifier.size(21.dp))
                    Text(
                        current.visuals.message,
                        Modifier.weight(1f, fill = false),
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                }
            }
        }
    }
}
