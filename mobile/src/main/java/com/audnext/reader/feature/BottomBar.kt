package com.audnext.reader.feature

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.R
import com.audnext.reader.domain.Book
import com.audnext.reader.domain.fraction
import com.audnext.reader.playback.PlayState
import kotlinx.coroutines.flow.collectLatest

internal val mainSections = setOf("home", "discover", "shelf", "me")

@Composable
internal fun ReaderBottomBar(route: String) {
    val r = reader
    val selected = if (route in mainSections) route else r.section
    val fold = LocalHinge.current
    val snapshot = r.controls.state.collectAsStateWithLifecycle()
    val cover by
        remember(r, snapshot) {
            derivedStateOf { r.dockBook(snapshot.value) }
        }
    val jacket = rememberJacket(cover, large = false, player = true)
    val buttons: @Composable RowScope.() -> Unit = {
        Destination(0, "首页", selected == "home", R.drawable.ic_home, R.drawable.ic_home_filled) {
            r.selectBottomItem("home")
        }
        Destination(
            1,
            "发现",
            selected == "discover",
            R.drawable.ic_explore,
            R.drawable.ic_explore_filled,
        ) {
            r.selectBottomItem("discover")
        }
        CompositionLocalProvider(LocalJacket provides jacket) {
            PlaybackButton(fold, snapshot)
        }
        Destination(
            3,
            "书架",
            selected == "shelf",
            R.drawable.ic_library_books,
            R.drawable.ic_library_books_filled,
        ) {
            r.selectBottomItem("shelf")
        }
        Destination(4, "我的", selected == "me", R.drawable.ic_person, R.drawable.ic_person_filled) {
            r.selectBottomItem("me")
        }
    }
    val insets =
        WindowInsets.navigationBars.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
    val selectedSlot =
        when (selected) {
            "discover" -> 1
            "shelf" -> 3
            "me" -> 4
            else -> 0
        }
    if (glass.enabled) {
        val fade = colors.surface
        val overlay = dockOverContent(route)
        Box(
            Modifier.fillMaxWidth()
                .drawBehind {
                    if (overlay)
                        drawRect(
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                .40f to fade.copy(alpha = .03f),
                                .68f to fade.copy(alpha = .91f),
                                1f to fade,
                                endY = minOf(size.height, 84.dp.toPx()),
                            )
                        )
                }
                .windowInsetsPadding(
                    insets.union(
                        WindowInsets.mandatorySystemGestures.only(WindowInsetsSides.Bottom)
                    )
                )
                .padding(start = 13.dp, end = 13.dp, top = 7.dp, bottom = 11.dp),
            contentAlignment = Alignment.Center,
        ) {
            val wash = jacket.takeIf { glass.clear && colors.surface != Color.Black }
            CompositionLocalProvider(LocalJacket provides wash) {
                GlassTrack(
                    selectedSlot,
                    5,
                    Modifier.widthIn(
                            max = if (fold.split) androidx.compose.ui.unit.Dp.Infinity else 600.dp
                        )
                        .fillMaxWidth()
                        .dockReflection(snapshot),
                    dock = true,
                    live = overlay,
                    onDragSelect =
                        if (fold.split) null
                        else
                            { index ->
                                dockRoute(index)?.let { r.selectBottomItem(it) }
                            },
                    content = buttons,
                )
            }
        }
    } else {
        Column(
            Modifier.fillMaxWidth()
                .background(colors.surfaceContainerLowest)
                .windowInsetsPadding(insets),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            HorizontalDivider(color = colors.outlineVariant, thickness = .6.dp)
            val tab =
                animateFloatAsState(
                    selectedSlot.toFloat(),
                    if (glass.animate && !fold.split) spring(.91f, 385f) else snap(),
                    label = "底栏选中背景",
                )
            val tint = colors.primaryContainer.copy(alpha = .62f)
            Row(
                Modifier.widthIn(
                        max = if (fold.split) androidx.compose.ui.unit.Dp.Infinity else 720.dp
                    )
                    .fillMaxWidth()
                    .heightIn(min = 68.dp)
                    .padding(vertical = 4.dp)
                    .drawBehind {
                        val slot = size.width / 5
                        val center =
                            if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl)
                                4f - tab.value
                            else tab.value
                        val visible = glide(0f, .92f, kotlin.math.abs(center - 2f))
                        val width = (slot * .92f).coerceAtMost(100.dp.toPx()) * visible
                        val height = size.height - 4.dp.toPx()
                        drawRoundRect(
                            tint,
                            Offset((center + .5f) * slot - width / 2, 2.dp.toPx()),
                            Size(width, height),
                            androidx.compose.ui.geometry.CornerRadius(height / 2),
                            alpha = visible,
                        )
                    },
                verticalAlignment = Alignment.CenterVertically,
                content = buttons,
            )
        }
    }
}

@Composable
internal fun dockOverContent(route: String?): Boolean =
    glass.enabled &&
        !LocalHinge.current.split &&
        (route in mainSections ||
            route == "preferences" ||
            route?.startsWith("preferences/") == true) &&
        androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width <
            with(androidx.compose.ui.platform.LocalDensity.current) { 830.dp.toPx() }

@Composable
private fun RowScope.Destination(
    index: Int,
    label: String,
    active: Boolean,
    @DrawableRes outline: Int,
    @DrawableRes filled: Int,
    click: () -> Unit,
) {
    val lens = LocalDockLens.current
    val input = remember { MutableInteractionSource() }
    val pressed by input.collectIsPressedAsState()
    val moving = glass.animate
    val down =
        animateFloatAsState(
            if (pressed && moving) 1f else 0f,
            if (moving) spring(.64f, 650f) else snap(),
            label = "tab contact",
        )
    val selected =
        animateFloatAsState(
            if (active) 1f else 0f,
            if (moving) spring(.49f, 385f) else snap(),
            label = "tab pop",
        )
    val ink by
        animateColorAsState(
            if (active) colors.primary else if (glass.enabled) colors.onSurface else muted,
            if (moving) tween(180) else snap(),
            label = "tab ink",
        )
    Column(
        Modifier.weight(1f)
            .heightIn(min = if (glass.enabled) 55.dp else 60.dp)
            .clip(if (glass.enabled) CircleShape else RoundedCornerShape(16.dp))
            .selectable(
                selected = active,
                role = Role.Tab,
                onClick = click,
                interactionSource = input,
                indication =
                    if (glass.enabled) null
                    else androidx.compose.foundation.LocalIndication.current,
            )
            .graphicsLayer {
                val focus = lens?.focus(index) ?: 0f
                val damp = down.value
                val hover = if (lens?.dragging == true) focus else 0f
                scaleX = 1f + hover * .095f - damp * .055f
                scaleY = 1f + hover * .095f - damp * .12f
                translationY = (-2.8f * hover + 1.2f * damp).dp.toPx()
            },
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ReaderIcon(
            if (active) filled else outline,
            null,
            Modifier.size(if (glass.enabled) 24.dp else 27.dp).graphicsLayer {
                val pulse = if (moving) selected.value else 0f
                val pop = (pulse * (1f - pulse)).coerceIn(-.07f, .25f)
                translationY = -12.dp.toPx() * pop
                scaleX = 1f + .055f * pulse + .46f * pop
                scaleY = scaleX
            },
            tint = ink,
            input = input,
        )
        Text(
            label,
            Modifier.graphicsLayer {
                val emphasis =
                    if (moving) lens?.focus(index) ?: selected.value else if (active) 1f else 0f
                scaleX = .96f + .04f * emphasis
                scaleY = scaleX
                translationY = (.8f * (1f - emphasis)).dp.toPx()
            },
            color = ink,
            fontSize = if (glass.enabled) 12.sp else 13.sp,
            lineHeight = 18.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

private fun Reader.dockBook(snapshot: PlayState): Book? {
    val state = snapshot.takeIf { it.owner == id && it.itemId != null }
    return state?.book ?: firstPlay?.takeIf { state == null || it.itemId == state.itemId }
}

/** The middle slot belongs to playback. The active destination never changes on play/pause. */
@Composable
private fun RowScope.PlaybackButton(fold: Hinge, reading: State<PlayState>) {
    val r = reader
    val snapshot by reading
    val state = snapshot.takeIf { it.owner == r.id && it.itemId != null }
    val motion = LocalPlayerMotion.current
    val lens = LocalDockLens.current
    val book = r.dockBook(snapshot)
    val accent = playerTint(LocalJacket.current).copy(alpha = 1f)
    val playing = state?.playRequested == true
    val position = state?.positionMs ?: book?.card?.progressMs
    val progress = fraction(position ?: 0L, state?.timeline?.durationMs ?: book?.durationMs)
    val progressRing =
        key(book?.itemId) {
            animateFloatAsState(
                progress,
                if (glass.motion) tween(210, easing = FastOutSlowInEasing) else snap(),
                visibilityThreshold = .00001f,
                label = "book progress",
            )
        }
    val message =
        when {
            state?.error != null -> "查看播放问题"
            state?.finished == true -> "重新收听并展开播放器"
            playing -> "展开播放器"
            state != null || r.resumeCandidates.isNotEmpty() -> "继续收听并展开播放器"
            book != null -> "开始收听并展开播放器"
            else -> "去发现"
        }
    val expand by
        rememberUpdatedState<() -> Unit> {
            when {
                state != null || book != null -> r.go("player")
                else -> r.tab("discover")
            }
        }
    val longLabel =
        when {
            state != null || book != null -> "展开播放器"
            else -> "去发现"
        }
    Box(
        Modifier.weight(1f)
            .then(if (fold.split) Modifier.offset(x = fold.width / 2 + 31.dp) else Modifier)
            .heightIn(min = if (glass.enabled) 55.dp else 60.dp)
            .clip(if (glass.enabled) CircleShape else RoundedCornerShape(16.dp))
            .semantics {
                contentDescription = book?.let { "$message《${it.title}》" } ?: message
                stateDescription = state?.preparing ?: if (playing) "正在播放" else "未播放"
            }
            .playerPull(true, state != null || book != null) { expand() }
            .combinedClickable(
                role = Role.Button,
                onClickLabel = message,
                onLongClickLabel = longLabel,
                onLongClick = { expand() },
                onClick = {
                    when {
                        state != null -> {
                            if (!playing && state.error == null)
                                state.itemId?.let(r.controls::resume)
                            r.go("player")
                        }
                        book != null -> r.play(book.itemId, expand = true)
                        else -> r.tab("discover")
                    }
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(51.dp)
                .onGloballyPositioned {
                    motion?.dock = Rect(it.positionInRoot(), it.size.toSize())
                }
                .graphicsLayer {
                    val touch = lens?.focus(2) ?: 0f
                    val rise = motion?.amount ?: 0f
                    val scale = 1f + .075f * touch - .08f * rise
                    scaleX = scale
                    scaleY = scale
                    translationY = -(2.dp.toPx() * touch)
                    alpha = 1f - glide(0f, .14f, rise)
                }
                .transportReflection(playing, accent)
                .liquid(GlassKind.Orb, reactive = true)
                .clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            val track = colors.outlineVariant
            Canvas(Modifier.matchParentSize()) {
                val width = 2.dp.toPx()
                drawCircle(track, radius = (size.minDimension - width) / 2, style = Stroke(width))
                if (progressRing.value > 0)
                    drawArc(
                        accent,
                        -90f,
                        progressRing.value * 360,
                        false,
                        topLeft = Offset(width / 2, width / 2),
                        size = Size(size.width - width, size.height - width),
                        style = Stroke(width, cap = StrokeCap.Round),
                    )
            }
            Box(
                Modifier.size(44.dp)
                    .shadow(1.dp, CircleShape)
                    .clipNestedPill()
                    .background(accent),
                contentAlignment = Alignment.Center,
            ) {
                if (book != null) TransitionArt(book, large = false)
                Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = .32f)))
                if (state?.error != null)
                    ReaderIcon(
                        R.drawable.ic_priority_high,
                        null,
                        Modifier.size(28.dp),
                        tint = Color.White,
                    )
                else
                    TransportSymbol(
                        playing,
                        if (glass.enabled) 25.dp else 28.dp,
                        Color.White,
                        replay = state?.finished == true,
                    )
            }
            if (state?.preparing != null) {
                if (glass.enabled && !glass.motion)
                    CircularProgressIndicator({ .25f }, Modifier.size(51.dp), strokeWidth = 2.dp)
                else CircularProgressIndicator(Modifier.size(51.dp), strokeWidth = 2.dp)
            }
        }
    }
}

/**
 * A second tap on the visible tab returns only that tab to its top. Tapping from a detail page
 * still restores the position where the reader left off.
 */
@Composable
internal fun sectionList(tab: String): androidx.compose.foundation.lazy.LazyListState {
    val state = rememberLazyListState()
    val r = reader
    LaunchedEffect(r, state, tab) {
        r.reselected.collectLatest { route ->
            if (route == tab && r.nav.currentDestination?.route == tab && state.canScrollBackward) {
                if (state.firstVisibleItemIndex > 16) state.scrollToItem(0)
                else state.animateScrollToItem(0)
            }
        }
    }
    return state
}

@Composable
internal fun sectionGrid(tab: String): androidx.compose.foundation.lazy.grid.LazyGridState {
    val state = rememberLazyGridState()
    val r = reader
    LaunchedEffect(r, state, tab) {
        r.reselected.collectLatest { route ->
            if (route == tab && r.nav.currentDestination?.route == tab && state.canScrollBackward) {
                if (state.firstVisibleItemIndex > 32) state.scrollToItem(0)
                else state.animateScrollToItem(0)
            }
        }
    }
    return state
}
