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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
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
    val incoming by r.controls.state.collectAsStateWithLifecycle()
    val state = if (incoming.owner == r.id) incoming else PlayState()
    val book = state.book
    val layout = state.timeline
    val jumpFeedback = remember(book?.itemId) { JumpFeedback() }
    CompositionLocalProvider(LocalJumpFeedback provides jumpFeedback) {
        PlayerBackdrop(book) {
            Column(
                Modifier.fillMaxSize()
                    .then(
                        if (glass.enabled)
                            Modifier.windowInsetsPadding(
                                WindowInsets.safeDrawing.only(WindowInsetsSides.Top)
                            )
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
                        Action(Icons.Rounded.KeyboardArrowDown, "收起播放器") { r.back() }
                        Text(
                            book?.title ?: "播放器",
                            Modifier.weight(1f).clickable(enabled = book != null) {
                                book?.let { r.book(it.itemId) }
                            },
                            fontSize = 16.sp,
                            textAlign = TextAlign.Center,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (book != null) {
                            Action(Icons.AutoMirrored.Outlined.PlaylistPlay, "播放队列") {
                                r.sheet = "queue"
                            }
                            val liked = r.isFavorite(book)
                            Action(
                                if (liked) Icons.Rounded.Favorite
                                else Icons.Outlined.FavoriteBorder,
                                if (liked) "取消收藏" else "收藏",
                                colors.primary,
                            ) {
                                r.favorite(book)
                            }
                        } else Spacer(Modifier.width(48.dp))
                    }
                if (book == null || layout == null) {
                    val error = state.error
                    if (error != null) {
                        StatusPanel(
                            if (error == METERED_STREAM_NOTICE) "已开启流量保护" else "暂时无法播放",
                            error,
                            if (error == METERED_STREAM_NOTICE) Icons.Outlined.DataSaverOn
                            else Icons.Outlined.HeadsetOff,
                            "重试",
                        ) {
                            r.controls.toggle()
                        }
                        if (error == METERED_STREAM_NOTICE)
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                TextButton({ r.go("preferences/network") }) { Text("流量设置") }
                                if (r.availableDownloads.isNotEmpty())
                                    TextButton({ r.go("downloads") }) { Text("可离线收听") }
                            }
                        else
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
                                        { r.play(prior.itemId) },
                                        Modifier.padding(top = 8.dp),
                                    ) {
                                        Icon(Icons.Rounded.PlayArrow, null)
                                        Text(if (at != null && at > 0L) "继续收听" else "开始收听")
                                    }
                                    TextButton({ r.book(prior.itemId) }) { Text("查看书籍详情") }
                                }
                            }
                        } else if (waiting) Pending("正在连接播放器")
                        else StatusPanel("当前没有播放内容", action = "去找书") { r.go("find") }
                    } else {
                        Pending(state.preparing ?: "正在连接播放器")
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
                                PlayerCover(book, width)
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
                                    PlayerControls(state, book, layout, true, shortPanel)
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
                                        PlayerControls(state, book, layout, shortPanel, shortPanel)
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
                            PlayerCover(book, landscapeCover)
                            Column(
                                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Column(
                                    Modifier.playerReveal(.56f, 36.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    PlayerControls(state, book, layout, true, shortPanel)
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
                            (if (compact) 304.dp else 356.dp) +
                                (fontScale - 1f).coerceAtLeast(0f) * 105.dp +
                                43.dp * statusRows
                        val controls = if (controlsHeight == 0) estimate else measured
                        // The controls are measured independently and never squeezed. Only the
                        // cover
                        // gives up
                        // space, and the entire panel can still scroll with accessibility-size
                        // text.
                        val available = (maxHeight - controls - gap - 32.dp).coerceAtLeast(100.dp)
                        val coverSize by
                            animateDpAsState(
                                minOf(maxWidth * .68f, maxHeight * .46f, available, 370.dp),
                                animationSpec =
                                    if (glass.enabled && !glass.motion) snap()
                                    else spring(.85f, 330f),
                                label = "封面尺寸",
                            )
                        Column(
                            Modifier.align(Alignment.TopCenter)
                                .widthIn(max = 520.dp)
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Spacer(Modifier.height(16.dp))
                            PlayerCover(book, coverSize)
                            Spacer(Modifier.height(gap))
                            Column(
                                Modifier.fillMaxWidth()
                                    .onSizeChanged { controlsHeight = it.height }
                                    .playerReveal(.64f, 50.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                PlayerControls(state, book, layout, compact)
                            }
                            Spacer(Modifier.height(14.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerCover(book: Book, width: Dp) {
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
    val enabled = r.prefs.useCoverGestures && book.timeline != null
    val expandCover = r.playingId == book.itemId || book.timeline == null
    val lifted =
        animateFloatAsState(
            if (expandCover || !glass.motion) 1f else .925f,
            if (glass.motion) spring(.78f, 255f) else snap(),
            label = "cover lift",
        )
    fun jumpBy(seconds: Int): Boolean {
        val state = r.controls.state.value
        if (state.itemId != book.itemId || state.finished || state.error != null) return false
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
        if (state.itemId != book.itemId || state.error != null) return false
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
                if (glass.enabled)
                    Modifier.liquid(GlassKind.Banner, 29.dp, reactive = true).padding(6.dp)
                else
                    Modifier.shadow(
                        15.dp,
                        RoundedCornerShape(21.dp),
                        ambientColor = colors.primary.copy(alpha = .48f),
                        spotColor = Color(0xFF174939),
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
                Icon(Icons.Outlined.Subtitles, "打开字幕跟读", tint = Color.White)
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
    book: Book,
    layout: com.audnext.reader.domain.Timeline,
    compact: Boolean,
    short: Boolean = false,
) {
    val r = reader
    val controls = r.controls
    val receipt = LocalJumpFeedback.current.takeIf { glass.enabled }
    fun skip(seconds: Int) {
        controls.jump(seconds)
        if (state.error == null && !state.finished) receipt?.report(seconds)
    }
    val chapter = layout.chapter(state.positionMs)
    val duration = chapter.endMs - chapter.startMs
    val at = state.positionMs - chapter.startMs
    val marks by
        remember(r, book.itemId) { r.vm.dao.marks(r.id, book.itemId) }
            .collectAsStateWithLifecycle(emptyList())
    val chapterMarks =
        remember(marks, layout.mediaVersionId, chapter) {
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
                .map { fraction(it.bookMs - chapter.startMs, duration) }
                .distinctBy { (it * 360).roundToInt() }
        }
    var drag by remember(book.itemId, chapter.chapterId) { mutableStateOf<Float?>(null) }
    val progress = drag ?: fraction(at, duration)
    val jump = r.prefs.jumpSeconds
    val motion = glass.motion
    AnimatedContent(
        targetState = chapter.title,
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
            Modifier.clickable { r.sheet = "chapters" },
            fontSize = if (short) 18.sp else if (compact) 19.sp else 22.sp,
            lineHeight = if (short) 23.sp else 29.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
    Spacer(Modifier.height(if (short) 1.dp else 7.dp))
    val preview = drag?.let { layout.seekInChapter(state.positionMs, it) } ?: state.positionMs
    val percentage = (fraction(preview, layout.durationMs) * 100).roundToInt()
    val remaining = ((layout.durationMs - preview) / state.speed.toDouble()).toLong()
    val index = layout.chapterIndex(state.positionMs)
    val chapterLabel =
        when {
            layout.sections.size == 1 -> null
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
    val summary =
        listOfNotNull(state.source, chapterLabel, "已听 $percentage%")
            .joinToString(if (compact) " · " else "  ·  ")
    if (glass.enabled) {
        GlassSeekReadout(
            summary,
            progress,
            drag != null,
            preview - chapter.startMs,
            nearestMark?.bookMs,
            nearestMark?.note,
        ) {
            r.sheet = "source"
        }
    } else {
        Hint(
            if (nearestMark != null)
                "书签 ${clock(nearestMark.bookMs)}  ·  ${nearestMark.note.orEmpty().replace('\n',' ')}"
            else if (drag != null) "定位到 ${clock(preview)}  ·  全书 $percentage%"
            else
                listOfNotNull(state.source, chapterLabel, "已听 $percentage%")
                    .joinToString(if (compact) " · " else "  ·  "),
            Modifier.clip(CircleShape)
                .clickable(onClickLabel = "切换播放来源") {
                    r.sheet = "source"
                }
                .padding(horizontal = 8.dp, vertical = 3.dp),
            color = if (nearestMark == null) muted else colors.primary,
            maxLines = 1,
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
            Icon(Icons.Outlined.Repeat, null, Modifier.size(17.dp), tint = colors.primary)
            Hint(
                "${clock(loop.start)} – ${clock(loop.end)}  ·  $turns",
                Modifier.weight(1f, fill = false).clickable { r.sheet = "repeat" }.padding(6.dp),
                color = colors.primary,
            )
            TextButton(controls::clearLoop, contentPadding = PaddingValues(4.dp)) { Text("结束") }
        }
    }
    if (state.sleepLabel != null) {
        val until = state.remainingSeconds?.let { clock(it * 1000L) }
        val label = if (until == null) state.sleepLabel else "${state.sleepLabel} · $until"
        Hint(label, Modifier.clickable { r.sheet = "timer" }.padding(4.dp), color = colors.primary)
    }
    state.error?.let {
        Hint(it, color = colors.error)
        FlowRow(horizontalArrangement = Arrangement.Center) {
            if (r.local(book.itemId) != null) TextButton({ r.go("downloads") }) { Text("管理下载") }
            if (it == METERED_STREAM_NOTICE)
                TextButton({ r.go("preferences/network") }) { Text("流量设置") }
            else TextButton({ r.sheet = "source" }) { Text("切换播放方式") }
            TextButton({ r.go("connection/${book.itemId}") }) { Text("检查连接") }
            TextButton({ r.go("report/player/${book.itemId}") }) { Text("反馈问题") }
        }
    }
    if (!glass.enabled || r.playerBeside && LocalPlayerMotion.current?.visible != true)
        state.preparing?.let { Hint(it, color = colors.primary) }
    if (state.finished) Hint("已播放完毕", color = colors.primary)
    Spacer(Modifier.height(if (short) 0.dp else if (compact) 6.dp else 15.dp))
    val seekTrack = rememberGlassSource()
    Slider(
        progress,
        { drag = it },
        Modifier.fillMaxWidth().semantics {
            contentDescription = "本章播放进度"
            stateDescription =
                "${clock(preview - chapter.startMs)}，共 ${clock(duration)}" +
                    if (chapterMarks.isEmpty()) "" else "，有 ${chapterMarks.size} 枚书签"
        },
        onValueChangeFinished = {
            drag?.let { controls.seek(layout.seekInChapter(state.positionMs, it)) }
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
        val start = clock(preview - chapter.startMs)
        val end = clock(duration)
        val short =
            maxWidth <
                (240.dp + 8.dp * (start.length + end.length - 10)) *
                    androidx.compose.ui.platform.LocalDensity.current.fontScale
        val jumpTo =
            Modifier.clip(CircleShape).clickable(onClickLabel = "跳到指定时间") { r.sheet = "jump" }
        val info: @Composable () -> Unit = {
            val anchor = state.seekReturn
            if (anchor != null && drag == null && state.error == null) {
                Row(
                    Modifier.clip(CircleShape)
                        .background(colors.primaryContainer)
                        .clickable(onClickLabel = "撤销跳转，回到 ${clock(anchor.positionMs)}") {
                            controls.undoSeek()
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.AutoMirrored.Outlined.Undo,
                        null,
                        Modifier.size(16.dp),
                        tint = colors.primary,
                    )
                    Hint("回到 ${clock(anchor.positionMs)}", color = colors.primary, maxLines = 1)
                }
            } else {
                val summary =
                    if (r.prefs.showTimeLeft) "全书剩余 ${clock(remaining)}"
                    else "全书 ${clock(layout.durationMs)}"
                Hint(summary, jumpTo.padding(horizontal = 6.dp, vertical = 6.dp), maxLines = 1)
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Hint(start, jumpTo.padding(vertical = 6.dp))
                if (!short) info()
                Hint(end, jumpTo.padding(vertical = 6.dp))
            }
            if (short) info()
        }
    }
    Spacer(Modifier.height(if (short) 2.dp else if (compact) 11.dp else 22.dp))
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val mainSize = if (short) 54.dp else if (compact || maxWidth < 280.dp) 62.dp else 74.dp
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TransportAction({ controls.chapter(false) }, "上一章", -2) {
                Icon(Icons.Rounded.SkipPrevious, null, Modifier.size(26.dp))
            }
            SkipButton(jump, false) { skip(-jump) }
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
            SkipButton(jump, true) { skip(jump) }
            TransportAction({ controls.chapter(true) }, "下一章", 2) {
                Icon(Icons.Rounded.SkipNext, null, Modifier.size(26.dp))
            }
        }
    }
    Spacer(Modifier.height(if (short) 5.dp else if (compact) 12.dp else 25.dp))
    if (!glass.enabled) {
        HorizontalDivider(color = colors.outlineVariant)
        Spacer(Modifier.height(7.dp))
    }
    Row(
        Modifier.fillMaxWidth()
            .liquid(GlassKind.Control, radius = 28.dp)
            .padding(
                horizontal = if (glass.enabled) 6.dp else 0.dp,
                vertical = if (glass.enabled) 3.dp else 0.dp,
            )
    ) {
        PlayerTool("目录", Icons.AutoMirrored.Outlined.QueueMusic, short = short) {
            r.sheet = "chapters"
        }
        PlayerTool("倍速", value = speedText(state.speed), short = short) { r.sheet = "speed" }
        PlayerTool("定时", Icons.Outlined.Bedtime, active = state.sleepLabel != null, short = short) {
            r.sheet = "timer"
        }
        PlayerTool("书签", Icons.Outlined.BookmarkBorder, short = short) { r.sheet = "marks" }
        PlayerTool("更多", Icons.Rounded.MoreHoriz, short = short) { r.sheet = "more" }
    }
}

@Composable
private fun SkipButton(seconds: Int, forward: Boolean, click: () -> Unit) {
    val label = if (forward) "快进 $seconds 秒" else "后退 $seconds 秒"
    val ink = colors.onSurface
    TransportAction(click, label, if (forward) 1 else -1) {
        Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.matchParentSize()) {
                val line =
                    androidx.compose.ui.graphics.drawscope.Stroke(
                        1.8.dp.toPx(),
                        cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    )
                val w = size.width
                val shape =
                    androidx.compose.ui.graphics.Path().apply {
                        moveTo(.68f * w, .045f * w)
                        lineTo(.68f * w, .21f * w)
                        lineTo(.52f * w, .21f * w)
                    }
                withTransform({ if (!forward) scale(-1f, 1f) }) {
                    drawArc(
                        ink,
                        0f,
                        300f,
                        false,
                        topLeft = androidx.compose.ui.geometry.Offset(.127f * w, .15f * w),
                        size = androidx.compose.ui.geometry.Size(.746f * w, .746f * w),
                        style = line,
                    )
                    drawPath(shape, ink, style = line)
                }
            }
            Text(
                seconds.toString(),
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                lineHeight = 14.sp,
            )
        }
    }
}

@Composable
private fun RowScope.PlayerTool(
    title: String,
    icon: ImageVector? = null,
    value: String? = null,
    active: Boolean = false,
    short: Boolean,
    onClick: () -> Unit,
) {
    val color = if (active) colors.primary else colors.onSurface
    Column(
        Modifier.weight(1f)
            .toolContact(active, onClick)
            .padding(vertical = if (short) 4.dp else if (glass.enabled) 10.dp else 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (short) 2.dp else 7.dp),
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(25.dp), tint = color)
        else
            Text(
                value.orEmpty(),
                Modifier.heightIn(min = 25.dp),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = color,
            )
        Text(
            title,
            color = color,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
}

fun speedText(value: Float) =
    "%.2f".format(java.util.Locale.ROOT, value).trimEnd('0').trimEnd('.') + "×"
