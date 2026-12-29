package com.audnext.reader.feature

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import kotlin.math.min
import kotlinx.coroutines.CancellationException

internal const val PLAYER_OPEN = "expanded_player"

@Composable
internal fun rememberPlayerMotion(reader: Reader, entry: NavBackStackEntry?): PlayerMotion? {
    val scope = rememberCoroutineScope()
    val enabled =
        glass.enabled && entry != null && entry.destination.route !in setOf("player", "captions")
    val presentation =
        remember(reader, entry, enabled) {
            if (!enabled) null
            else {
                val saved = entry.savedStateHandle
                PlayerMotion(scope, saved[PLAYER_OPEN] ?: false) { saved[PLAYER_OPEN] = it }
            }
        }
    val density = LocalDensity.current
    val height = LocalWindowInfo.current.containerSize.height / density.density
    val move = glass.motion
    SideEffect {
        presentation?.animated = move
        presentation?.viewportHeight = height
    }
    DisposableEffect(presentation, reader) {
        reader.presentation = presentation
        onDispose {
            presentation?.dispose()
            if (reader.presentation === presentation) reader.presentation = null
        }
    }
    return presentation
}

/**
 * Leave the actual page underneath. Position, search, and scrolling state then survive a partial
 * pull, a cancelled back gesture, and repeated trips through the mini player.
 */
@Composable
internal fun PlayerStage(motion: PlayerMotion?, snackbar: SnackbarHostState) {
    if (motion == null || !motion.visible) return
    val r = reader
    val focus = LocalFocusManager.current
    val material = glass.options
    val nightPlayer = r.prefs.nightPlayer
    val theme = if (glass.dark) "dark" else "light"
    LaunchedEffect(motion) { focus.clearFocus() }
    PredictiveBackHandler(enabled = r.sheet == null && r.vm.noteDraft == null) { events ->
        motion.begin()
        try {
            events.collect { motion.backProgress(it.progress) }
            motion.close()
        } catch (_: CancellationException) {
            motion.cancel()
        }
    }
    Box(
        Modifier.fillMaxSize()
            .semantics { paneTitle = "播放器" }
            .onGloballyPositioned { motion.stageOrigin = it.positionInRoot() }
            .playerAperture(motion)
    ) {
        // Eat taps outside the controls so they never reach the list underneath.
        Box(
            Modifier.matchParentSize().pointerInput(Unit) {
                awaitPointerEventScope { while (true) awaitPointerEvent() }
            }
        )
        ReaderTheme(theme, r.prefs.accent, r.prefs.trueBlack, nightPlayer, true) {
            androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = colors.surface) {
                GlassBackdrop(
                    material,
                    r.id,
                    player = true,
                    black = r.prefs.trueBlack,
                    bedtime = nightPlayer,
                ) {
                    Box(
                        Modifier.fillMaxSize()
                            .windowInsetsPadding(
                                WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
                            )
                    ) {
                        PlayerScreen()
                        if (motion.animated) FlightTitle(motion)
                        ReaderToastHost(
                            snackbar,
                            Modifier.align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .imePadding(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FlightTitle(motion: PlayerMotion) {
    val r = reader
    val live = r.controls.display.collectAsStateWithLifecycle()
    val title by
        remember(r, live) {
            derivedStateOf {
                val state = live.value
                if (state.owner == r.id && (state.opening || state.itemId != null))
                    state.book?.title.orEmpty()
                else r.firstPlay?.title.orEmpty()
            }
        }
    val window = LocalWindowInfo.current.containerSize
    if (title.isEmpty() || window.width > window.height) return
    Text(
        title,
        color = colors.onSurface,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        maxLines = 1,
        textAlign = TextAlign.Center,
        overflow = TextOverflow.Ellipsis,
        modifier =
            Modifier.clearAndSetSemantics {}
                .fillMaxWidth()
                .graphicsLayer {
                    val p = motion.amount
                    val start = motion.dock
                    val finish = motion.cover
                    alpha =
                        if (start.isEmpty || finish.isEmpty) 0f
                        else glide(.18f, .4f, p) * (1f - glide(.55f, .73f, p))
                    val frame = androidx.compose.ui.geometry.lerp(start, finish, p)
                    translationY = frame.bottom - motion.stageOrigin.y + 12.dp.toPx()
                    scaleX = .85f + .15f * p
                    scaleY = scaleX
                }
                .padding(horizontal = 50.dp),
    )
}

private fun Modifier.playerAperture(motion: PlayerMotion): Modifier = drawWithCache {
    val path = Path()
    val rim = Path()
    val full = Rect(Offset.Zero, size)
    val fallback = Rect(Offset(size.width / 2f, size.height - 67.dp.toPx()), 25.dp.toPx())
    onDrawWithContent {
        val p = motion.amount
        if (p >= .9999f) {
            drawContent()
            return@onDrawWithContent
        }
        val anchor =
            if (motion.dock.isEmpty) fallback else motion.dock.translate(-motion.stageOrigin)
        val edge = 1f - (1f - p) * (1f - p)
        val window =
            Rect(
                left = anchor.left * (1f - edge),
                top = anchor.top * (1f - p),
                right = anchor.right + (full.right - anchor.right) * edge,
                bottom = anchor.bottom + (full.bottom - anchor.bottom) * edge,
            )
        val radius =
            min(
                window.minDimension / 2f,
                (26.dp.toPx() + 14.dp.toPx() * edge) * (1f - glide(.78f, 1f, p)),
            )
        val shadow = glide(0f, .72f, p) * .29f
        drawRect(Color(0xFF061D23).copy(alpha = shadow))
        path.reset()
        path.addRoundRect(RoundRect(window, CornerRadius(radius)))
        clipPath(path) { this@onDrawWithContent.drawContent() }
        val rimColor = Color.White.copy(alpha = .74f * (1f - p))
        drawPath(
            path,
            brush =
                Brush.linearGradient(
                    0f to rimColor,
                    .4f to Color.Transparent,
                    1f to rimColor,
                    start = window.topLeft,
                    end = window.bottomRight,
                ),
            style = Stroke(1.4.dp.toPx()),
        )

        // Reuse the very same GPU layer. In particular no second cover request, bitmap
        // snapshot, or separate source of player state is needed during the flight.
        val cover = motion.face
        val destination = motion.cover.translate(-motion.stageOrigin)
        if (cover != null && !cover.isReleased && !destination.isEmpty && cover.size.width > 0) {
            val rect = androidx.compose.ui.geometry.lerp(anchor, destination, p)
            val corner = rect.width * .5f * (1f - glide(.06f, .83f, p))
            rim.reset()
            rim.addRoundRect(RoundRect(rect, CornerRadius(corner)))
            clipPath(rim) {
                translate(rect.left, rect.top) {
                    scale(
                        rect.width / cover.size.width,
                        rect.height / cover.size.height,
                        Offset.Zero,
                    ) {
                        drawLayer(cover)
                    }
                }
            }
        }
    }
}

@Composable
internal fun Modifier.movingCover(): Modifier {
    val motion = LocalPlayerMotion.current ?: return this
    val layer = rememberGraphicsLayer()
    DisposableEffect(layer, motion) {
        motion.face = layer
        onDispose {
            if (motion.face === layer) {
                motion.face = null
                motion.cover = Rect.Zero
            }
        }
    }
    return onGloballyPositioned {
        val start = it.localToRoot(Offset.Zero)
        val end = it.localToRoot(Offset(it.size.width.toFloat(), it.size.height.toFloat()))
        motion.cover = Rect(start, end)
    }
        .drawWithContent {
            if (motion.amount >= .9999f || !motion.animated) drawContent()
            else layer.record { this@drawWithContent.drawContent() }
        }
}

@Composable
internal fun Modifier.playerReveal(start: Float, distance: Dp): Modifier {
    val motion = LocalPlayerMotion.current ?: return this
    return graphicsLayer {
        val p = glide(start, .995f, motion.amount)
        alpha = p
        translationY = distance.toPx() * (1f - p)
    }
}
