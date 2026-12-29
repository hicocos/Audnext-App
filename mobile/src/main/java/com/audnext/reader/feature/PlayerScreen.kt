@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.R
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import com.audnext.reader.playback.PlayState
import kotlin.math.roundToInt
import kotlinx.coroutines.*

internal fun Modifier.verticalAction(up: Boolean, action: () -> Unit) =
    pointerInput(up) {
        var distance = 0f
        detectVerticalDragGestures(
            onDragStart = { distance = 0f },
            onDragEnd = {
                val threshold = 48.dp.toPx()
                if ((if (up) -distance else distance) > threshold) action()
            },
        ) { _, offset ->
            distance += offset
        }
    }

@Composable
fun PlayerScreen() {
    val r = reader
    val incoming by r.controls.display.collectAsStateWithLifecycle()
    val state = if (incoming.owner == r.id) incoming else PlayState()
    val book = state.book
    val jumpFeedback = remember(book?.itemId) { JumpFeedback() }
    CompositionLocalProvider(LocalJumpFeedback provides jumpFeedback) {
        PlayerBackdrop(book ?: if (state.owner.isEmpty()) r.firstPlay else null) {
            Column(
                Modifier.fillMaxSize()
                    .then(
                        if (glass.enabled)
                            Modifier.windowInsetsPadding(
                                WindowInsets.safeDrawing.only(WindowInsetsSides.Top)
                            )
                        else if (colors.surface == Color.Black) Modifier.background(Color.Black)
                        else
                            Modifier.background(
                                Brush.verticalGradient(
                                    listOf(colors.primaryContainer, colors.surface, colors.surface)
                                )
                            )
                    )
                    .navigationBarsPadding()
            ) {
                if (glass.enabled) GlassPlayerHeader(state)
                else
                    Row(
                        Modifier.fillMaxWidth()
                            .playerPull(false) { r.back() }
                            .playerReveal(.66f, (-18).dp)
                            .padding(horizontal = 6.dp)
                            .heightIn(min = 54.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Action(R.drawable.ic_keyboard_arrow_down, "收起播放器") { r.back() }
                        Text(
                            if (state.opening) state.preparing.orEmpty() else book?.title ?: "播放器",
                            Modifier.weight(1f).clickable(
                                enabled = state.itemId != null && book != null
                            ) {
                                book?.let { r.book(it.itemId) }
                            },
                            fontSize = 16.sp,
                            textAlign = TextAlign.Center,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Box(Modifier.size(48.dp)) {
                            PlayerHeaderAction(state, Modifier.fillMaxSize())
                        }
                    }
                if (!state.opening && state.timeline == null) {
                    val error = state.error
                    if (error != null) {
                        StatusPanel("暂时无法播放", error, R.drawable.ic_headset_off, "重试") {
                            r.controls.toggle()
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            TextButton({
                                r.go(state.itemId?.let { "connection/$it" } ?: "connection")
                            }) {
                                Text("检查连接")
                            }
                            TextButton({ r.go("sync") }) { Text("进度同步") }
                            TextButton({ r.controls.source("hls") }) { Text("改用转码") }
                        }
                    } else if (state.itemId == null && state.preparing == null) {
                        var waiting by remember { mutableStateOf(true) }
                        LaunchedEffect(Unit) {
                            delay(1200)
                            waiting = false
                        }
                        val prior = r.firstPlay
                        if (prior != null) {
                            val at = prior.card?.progressMs
                            Column(
                                Modifier.fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(22.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                PlayerCover(prior, 207.dp)
                                Spacer(Modifier.height(26.dp))
                                Column(
                                    Modifier.playerReveal(.66f, 44.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        prior.title,
                                        fontSize = 21.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 3,
                                        textAlign = TextAlign.Center,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (at != null && at > 0L) {
                                        Spacer(Modifier.height(12.dp))
                                        Hint("上次收听到 ${clock(at)}")
                                        ProgressLine(
                                            at,
                                            prior.durationMs,
                                            Modifier.widthIn(max = 320.dp)
                                                .padding(vertical = 15.dp),
                                        )
                                    }
                                    ReaderButton(
                                        { r.play(prior) },
                                        Modifier.padding(top = 8.dp),
                                    ) {
                                        ReaderIcon(R.drawable.ic_play_arrow, null)
                                        Text(if (at != null && at > 0L) "继续收听" else "开始收听")
                                    }
                                    TextButton({ r.book(prior.itemId) }) { Text("查看书籍详情") }
                                }
                            }
                        } else if (waiting) Pending("正在连接播放器")
                        else StatusPanel("当前没有播放内容", action = "去找书") { r.go("find") }
                    }
                    if (state.itemId != null) {
                        TextButton(
                            {
                                r.controls.stop()
                                r.back()
                            },
                            Modifier.align(Alignment.CenterHorizontally),
                        ) {
                            Text("结束本次播放")
                        }
                    }
                    return@Column
                }
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                    val hinge = LocalHinge.current
                    val landscape = maxWidth > 610.dp && maxWidth > maxHeight
                    val shortPanel = glass.enabled && maxHeight < 350.dp
                    if (hinge.tabletop && maxHeight >= 435.dp) {
                        val top = (hinge.top - 97.dp).coerceIn(130.dp, maxHeight * .53f)
                        val width = minOf(top * .87f, maxWidth * .60f)
                        Column {
                            Box(
                                Modifier.fillMaxWidth().height(top),
                                contentAlignment = Alignment.Center,
                            ) {
                                PlayerCover(book, width, !state.opening)
                            }
                            Spacer(Modifier.height(hinge.height + 20.dp))
                            Column(
                                Modifier.fillMaxWidth()
                                    .verticalScroll(rememberScrollState())
                                    .padding(horizontal = 25.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Column(
                                    Modifier.playerReveal(.56f, 36.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    PlayerControls(state, true, shortPanel)
                                }
                            }
                        }
                    } else if ((hinge.split && maxWidth > 540.dp) || maxWidth >= 850.dp) {
                        SplitReader(
                            left = {
                                BoxWithConstraints(
                                    Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    PlayerCover(
                                        book,
                                        minOf(maxWidth * .8f, maxHeight * .8f, 430.dp),
                                        !state.opening,
                                    )
                                }
                            },
                            right = {
                                Column(
                                    Modifier.fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(horizontal = 22.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Column(
                                        Modifier.playerReveal(.56f, 36.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        PlayerControls(state, shortPanel, shortPanel)
                                    }
                                }
                            },
                        )
                    } else if (landscape) {
                        val landscapeCover = minOf(maxWidth * .34f, maxHeight * .87f, 380.dp)
                        Row(
                            Modifier.fillMaxSize().padding(horizontal = 24.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(32.dp),
                        ) {
                            PlayerCover(book, landscapeCover, !state.opening)
                            Column(
                                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Column(
                                    Modifier.playerReveal(.56f, 36.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    PlayerControls(state, true, shortPanel)
                                }
                            }
                        }
                    } else {
                        val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
                        val compact = maxHeight < 610.dp || fontScale > 1.2f
                        val density = androidx.compose.ui.platform.LocalDensity.current
                        val gap = if (compact) 15.dp else 26.dp
                        var controlsHeight by
                            remember(maxWidth, fontScale, compact) { mutableIntStateOf(0) }
                        val statusRows =
                            listOf(state.loop, state.sleepLabel, state.error).count { it != null }
                        val measured = with(density) { controlsHeight.toDp() }
                        val estimate =
                            (if (compact) 284.dp else 336.dp) +
                                (fontScale - 1f).coerceAtLeast(0f) * 105.dp +
                                43.dp * statusRows
                        val controls = if (controlsHeight == 0) estimate else measured
                        // Keep the controls at full size. The cover yields space first, then the
                        // panel can scroll when the user has selected a large system font.
                        val available = (maxHeight - controls - gap - 32.dp).coerceAtLeast(100.dp)
                        val coverSize by
                            animateDpAsState(
                                minOf(maxWidth * .68f, maxHeight * .46f, available, 370.dp),
                                animationSpec =
                                    if (glass.enabled && !glass.motion) snap()
                                    else spring(.85f, 330f),
                                label = "封面尺寸",
                            )
                        // Share spare height above and below the cover. The tools keep the
                        // same bottom margin even when the system navigation bar is hidden.
                        Column(
                            Modifier.align(Alignment.TopCenter)
                                .widthIn(max = 520.dp)
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Spacer(Modifier.height(16.dp))
                            PlayerCover(book, coverSize, !state.opening)
                            Column(
                                Modifier.fillMaxWidth()
                                    .padding(top = gap, bottom = 14.dp)
                                    .onSizeChanged { controlsHeight = it.height }
                                    .playerReveal(.64f, 50.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                PlayerControls(state, compact, inset = 16.dp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun WaitingCover(width: Dp) {
    Box(
        Modifier.size(width)
            .clip(RoundedCornerShape(21.dp))
            .background(colors.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        ReaderIcon(R.drawable.ic_headphones, null, Modifier.fillMaxSize(.38f), tint = muted)
    }
}

@Composable
private fun PlayerCover(book: Book?, width: Dp, ready: Boolean = false) {
    if (book == null) {
        WaitingCover(width)
        return
    }
    val r = reader
    val jump = r.prefs.jumpSeconds
    val receipt = LocalJumpFeedback.current
    val liquid = glass.enabled
    var feedback by remember(book.itemId) { mutableStateOf<String?>(null) }
    var tick by remember(book.itemId) { mutableIntStateOf(0) }
    LaunchedEffect(tick) {
        if (tick != 0) {
            delay(820)
            feedback = null
        }
    }
    val enabled = ready && r.prefs.useCoverGestures && book.timeline != null
    val expandCover = !ready || r.playingId == book.itemId || book.timeline == null
    val lifted =
        animateFloatAsState(
            if (expandCover || !glass.motion) 1f else .925f,
            if (glass.motion) spring(.78f, 255f) else snap(),
            label = "cover lift",
        )
    fun jumpBy(seconds: Int): Boolean {
        val state = r.controls.state.value
        if (
            state.owner != r.id ||
                state.opening ||
                state.itemId != book.itemId ||
                state.finished ||
                state.error != null
        )
            return false
        r.controls.jump(seconds)
        if (liquid) receipt?.report(seconds)
        else {
            feedback = if (seconds > 0) "快进 $seconds 秒" else "后退 ${-seconds} 秒"
            tick++
        }
        return true
    }
    fun bookmark(): Boolean {
        val state = r.controls.state.value
        if (
            state.owner != r.id ||
                state.opening ||
                state.itemId != book.itemId ||
                state.error != null
        )
            return false
        r.addMark(book, state.positionMs)
        return true
    }
    val gestures =
        if (!enabled) Modifier
        else
            Modifier.pointerInput(book.itemId, jump) {
                    detectTapGestures(
                        onDoubleTap = { where ->
                            when {
                                where.x < size.width * .42f -> jumpBy(-jump)
                                where.x > size.width * .58f -> jumpBy(jump)
                                else -> r.controls.toggle()
                            }
                        },
                        onLongPress = { bookmark() },
                    )
                }
                .semantics {
                    contentDescription = "${book.title} 封面"
                    customActions =
                        listOf(
                            CustomAccessibilityAction("后退 $jump 秒") { jumpBy(-jump) },
                            CustomAccessibilityAction("快进 $jump 秒") { jumpBy(jump) },
                            CustomAccessibilityAction("添加书签") { bookmark() },
                        )
                }
    Box(
        Modifier.size(width)
            .playerPull(false) { r.back() }
            .then(gestures)
            .graphicsLayer {
                scaleX = lifted.value
                scaleY = lifted.value
            }
            .movingCover()
            .then(
                if (glass.clear) Modifier
                else if (glass.enabled)
                    Modifier.liquid(GlassKind.Banner, 29.dp, reactive = true).padding(6.dp)
                else
                    Modifier.shadow(
                        15.dp,
                        RoundedCornerShape(21.dp),
                        ambientColor = colors.primary.copy(alpha = .48f),
                        spotColor = colors.primary,
                    )
            )
    ) {
        TransitionArt(book, large = true)
        if (r.prefs.nightPlayer)
            Box(
                Modifier.matchParentSize()
                    .background(Color.Black.copy(alpha = .47f), RoundedCornerShape(21.dp))
            )
        if (
            ready &&
                book.timeline != null &&
                r.prefs.captionScopes[book.itemId]?.version == book.timeline.mediaVersionId
        ) {
            IconButton(
                { r.go("captions") },
                Modifier.align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .size(46.dp)
                    .background(Color.Black.copy(alpha = .57f), CircleShape),
            ) {
                ReaderIcon(R.drawable.ic_subtitles, "打开字幕跟读", tint = Color.White)
            }
        }
        if (liquid) Box(Modifier.align(Alignment.Center)) { CoverFeedback() }
        feedback?.let {
            Text(
                it,
                Modifier.align(Alignment.Center)
                    .background(Color.Black.copy(alpha = .64f), CircleShape)
                    .padding(horizontal = 18.dp, vertical = 11.dp),
                color = Color.White,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
internal fun PlayerControls(
    state: PlayState,
    compact: Boolean,
    short: Boolean = false,
    inset: Dp = 0.dp,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = inset),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PlaybackControls(state, compact, short)
    }
    PlayerTools(state)
}

@Composable
private fun PlaybackControls(
    state: PlayState,
    compact: Boolean,
    short: Boolean,
) {
    val r = reader
    val controls = r.controls
    val receipt = LocalJumpFeedback.current.takeIf { glass.enabled }
    fun skip(seconds: Int) {
        controls.jump(seconds)
        if (state.error == null && !state.finished) receipt?.report(seconds)
    }
    val order = state.favorites
    val book = state.book
    val layout = state.timeline
    val readout = PlayerReadout(state)
    val chapter = readout.chapter
    val duration = readout.duration ?: 0L
    val at = state.positionMs - readout.start
    val marks =
        if (!readout.canSeek || book == null) emptyList()
        else
            remember(r, book.itemId) { r.vm.dao.marks(r.id, book.itemId) }
                .collectAsStateWithLifecycle(emptyList())
                .value
    val chapterMarks =
        remember(marks, layout?.mediaVersionId, chapter, readout.canSeek) {
            if (chapter == null || layout == null || !readout.canSeek) emptyList()
            else
                marks.filter {
                    it.note != null &&
                        it.bookMs >= chapter.startMs &&
                        it.bookMs < chapter.endMs &&
                        it.position().mediaVersionId == layout.mediaVersionId
                }
        }
    val dots =
        remember(chapterMarks, chapter) {
            chapterMarks
                .map { fraction(it.bookMs - readout.start, duration) }
                .distinctBy { (it * 360).roundToInt() }
        }
    var drag by
        remember(book?.itemId, layout?.mediaVersionId, chapter?.chapterId, readout.canSeek) {
            mutableStateOf<Float?>(null)
        }
    val progress = drag ?: fraction(at, duration)
    val jump = r.prefs.jumpSeconds
    val motion = glass.motion
    AnimatedContent(
        targetState = readout.title,
        transitionSpec = {
            if (motion)
                (fadeIn(tween(185)) + slideInVertically(tween(235)) { it / 3 }) togetherWith
                    (fadeOut(tween(105)) + slideOutVertically(tween(180)) { -it / 3 })
            else (fadeIn(snap()) togetherWith fadeOut(snap())).using(null)
        },
        label = "chapter change",
    ) { title ->
        Text(
            title,
            Modifier.clickable(enabled = readout.canSeek) { r.sheet = "chapters" },
            fontSize = if (short) 18.sp else if (compact) 19.sp else 22.sp,
            lineHeight = if (short) 23.sp else 29.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
    Spacer(Modifier.height(if (short) 1.dp else 7.dp))
    fun seekTime(value: Float): Long =
        order?.current?.clamp(readout.start + (duration * value.toDouble()).toLong())
            ?: layout?.seekInChapter(state.positionMs, value)
            ?: state.positionMs
    val preview = drag?.let(::seekTime) ?: state.positionMs
    val percentage = listeningPercent(preview, readout.total)
    val remaining = readout.total?.let { ((it - preview) / state.speed.toDouble()).toLong() }
    val index = layout?.chapterIndex(state.positionMs) ?: -1
    val chapterLabel =
        when {
            order?.list != null -> "书单选集 · ${order.index + 1} / ${order.entries.size}"
            order != null ->
                "收藏连播 · ${order.index + 1} / ${order.entries.size}" + if (order.hasMore) "+" else ""
            layout == null || layout.sections.size == 1 -> null
            !readout.hasPosition -> "全 ${layout.sections.size} 章"
            index < 0 -> "全 ${layout.sections.size} 章"
            compact -> "${index+1}/${layout.sections.size} 章"
            else -> "第 ${index + 1} / ${layout.sections.size} 章"
        }
    val nearestMark =
        if (drag != null)
            chapterMarks
                .minByOrNull { kotlin.math.abs(it.bookMs - preview) }
                ?.takeIf {
                    kotlin.math.abs(it.bookMs - preview) <= (duration / 100L).coerceIn(1000L, 6000L)
                }
        else null
    val largeType = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.2f
    val summary =
        if (order != null) requireNotNull(chapterLabel)
        else if (!readout.hasPosition || readout.total == null)
            chapterLabel ?: book?.let { it.authorLine.ifBlank { it.narratorLine } }.orEmpty()
        else
            listOfNotNull(chapterLabel, if (largeType) percentage else "已听 $percentage")
                .joinToString(if (compact || largeType) " · " else "  ·  ")
    if (glass.enabled) {
        GlassSeekReadout(
            summary,
            progress,
            drag != null,
            preview - readout.start,
            nearestMark?.bookMs,
            nearestMark?.note,
            enabled = readout.canSeek,
        ) {
            r.sheet = "source"
        }
    } else {
        Hint(
            if (nearestMark != null)
                "书签 ${clock(nearestMark.bookMs)}  ·  ${nearestMark.note.orEmpty().replace('\n',' ')}"
            else if (drag != null && order != null) "定位到 ${clock(preview - readout.start)}"
            else if (drag != null) "定位到 ${clock(preview)}  ·  全书 $percentage" else summary,
            Modifier.clip(CircleShape)
                .clickable(enabled = readout.canSeek, onClickLabel = "切换播放来源") {
                    r.sheet = "source"
                }
                .padding(horizontal = 8.dp, vertical = 3.dp),
            color = if (nearestMark == null) muted else colors.primary,
            maxLines = if (drag == null) 2 else 1,
        )
    }
    if (!state.canSync) Hint("仅记录本机进度", color = colors.tertiary)
    state.loop?.let { loop ->
        val turns = if (loop.count == 0) "第 ${loop.pass} 遍" else "${loop.pass} / ${loop.count} 遍"
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            ReaderIcon(
                R.drawable.ic_repeat_filled,
                null,
                Modifier.size(17.dp),
                tint = colors.primary,
            )
            Hint(
                "${clock(loop.start)} – ${clock(loop.end)}  ·  $turns",
                Modifier.weight(1f, fill = false).clickable { r.sheet = "repeat" }.padding(6.dp),
                color = colors.primary,
            )
            TextButton(controls::clearLoop, contentPadding = PaddingValues(4.dp)) { Text("结束") }
        }
    }
    state.sleepLabel?.let { sleepLabel ->
        val until = state.remainingSeconds?.let { clock(it * 1000L) }
        val label = if (until == null) sleepLabel else "$sleepLabel · $until"
        Hint(label, Modifier.clickable { r.sheet = "timer" }.padding(4.dp), color = colors.primary)
    }
    if (state.error != null && book != null) {
        Hint(state.error, color = colors.error)
        FlowRow(horizontalArrangement = Arrangement.Center) {
            if (r.local(book.itemId) != null) TextButton({ r.go("downloads") }) { Text("管理下载") }
            TextButton({ r.sheet = "source" }) { Text("切换播放方式") }
            TextButton({ r.go("connection/${book.itemId}") }) { Text("检查连接") }
            TextButton({ r.go("report/player/${book.itemId}") }) { Text("反馈问题") }
        }
    }
    if (!glass.enabled && !r.playerBeside && !state.opening)
        state.preparing?.let { Hint(it, color = colors.primary) }
    if (state.finished)
        Hint(
            if (order?.list != null) "本集已播完" else if (order != null) "收藏音频已播完" else "已播放完毕",
            color = colors.primary,
        )
    Spacer(Modifier.height(if (short) 0.dp else if (compact) 6.dp else 15.dp))
    val seekTrack = rememberGlassSource()
    Slider(
        progress,
        { drag = it },
        Modifier.fillMaxWidth().semantics {
            contentDescription =
                when {
                    order != null -> "本条音频播放进度"
                    chapter == null -> "全书播放进度"
                    else -> "本章播放进度"
                }
            stateDescription =
                if (!readout.hasPosition || readout.duration == null) state.preparing.orEmpty()
                else
                    "${readout.elapsed(preview)}，共 ${readout.end}" +
                        if (chapterMarks.isEmpty()) "" else "，有 ${chapterMarks.size} 枚书签"
        },
        enabled = readout.canSeek,
        onValueChangeFinished = {
            drag?.let { controls.seek(seekTime(it)) }
            drag = null
        },
        thumb = {
            if (glass.enabled) SeekLens(drag != null, seekTrack, progress, nearestMark != null)
            else
                Box(
                    Modifier.size(19.dp)
                        .shadow(2.dp, CircleShape)
                        .background(colors.primary, CircleShape)
                )
        },
        track = { slider ->
            SeekTrack(slider.value.coerceIn(0f, 1f), dots, seekTrack, drag != null)
        },
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val start = readout.elapsed(preview)
        val end = readout.end
        val short =
            maxWidth <
                (240.dp + 8.dp * (start.length + end.length - 10)) *
                    androidx.compose.ui.platform.LocalDensity.current.fontScale
        val info: @Composable () -> Unit = {
            val summary =
                if (order != null)
                    "本集剩余 ${clock(((order.current.endMs - preview) / state.speed).toLong())}"
                else if (chapter == null || remaining == null) "全书进度"
                else if (r.prefs.showTimeLeft) "全书剩余 ${clock(remaining)}"
                else "全书 ${clock(readout.total)}"
            Hint(summary, Modifier.padding(6.dp), maxLines = 1)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Hint(start, Modifier.padding(vertical = 6.dp))
                if (!short) info()
                Hint(end, Modifier.padding(vertical = 6.dp))
            }
            if (short) info()
        }
    }
    Spacer(Modifier.height(if (short) 2.dp else if (compact) 11.dp else 22.dp))
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val mainSize = if (short) 54.dp else if (compact || maxWidth < 280.dp) 62.dp else 74.dp
        Row(
            Modifier.fillMaxWidth()
                .then(
                    if (glass.clear) Modifier.liquid(GlassKind.Control).transportLight()
                        .padding(horizontal = if (maxWidth > 294.dp) 10.dp else 3.dp, vertical = 4.dp)
                    else Modifier
                ),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TransportAction(
                { controls.chapter(false) },
                if (order?.list != null) "上一条书单音频" else if (order != null) "上一条收藏音频" else "上一章",
                -2,
                enabled = readout.canSeek,
            ) {
                ReaderIcon(R.drawable.ic_skip_previous, null, Modifier.size(26.dp), input = it)
            }
            SkipButton(jump, false, readout.canSeek) { skip(-jump) }
            val pause = state.playRequested && !state.finished && state.error == null
            val replay = state.error != null || state.finished
            TransportButton(controls::toggle, mainSize, pause, state.preparing != null) {
                TransportSymbol(
                    pause,
                    if (glass.enabled) 34.dp else 38.dp,
                    replay = replay,
                    label =
                        when {
                            state.error != null -> "重试"
                            state.finished -> "重新收听"
                            pause -> "暂停"
                            else -> "播放"
                        },
                )
            }
            SkipButton(jump, true, readout.canSeek) { skip(jump) }
            TransportAction(
                { controls.chapter(true) },
                if (order?.list != null) "下一条书单音频" else if (order != null) "下一条收藏音频" else "下一章",
                2,
                enabled = readout.canSeek,
            ) {
                ReaderIcon(R.drawable.ic_skip_next, null, Modifier.size(26.dp), input = it)
            }
        }
    }
    Spacer(Modifier.height(if (short) 5.dp else if (compact) 12.dp else 25.dp))
    if (!glass.enabled) {
        HorizontalDivider(color = colors.outlineVariant)
        Spacer(Modifier.height(7.dp))
    }
}

@Composable
private fun SkipButton(seconds: Int, forward: Boolean, enabled: Boolean, click: () -> Unit) {
    val label = if (forward) "快进 $seconds 秒" else "后退 $seconds 秒"
    TransportAction(click, label, if (forward) 1 else -1, enabled) { input ->
        ReaderIcon(
            if (forward) R.drawable.ic_fast_forward else R.drawable.ic_fast_rewind,
            null,
            Modifier.size(26.dp),
            input = input,
        )
    }
}

fun speedText(value: Float) =
    "%.2f".format(java.util.Locale.ROOT, value).trimEnd('0').trimEnd('.') + "×"
