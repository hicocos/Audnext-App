package com.audnext.reader.feature

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.graphics.get
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.audnext.reader.R
import com.audnext.reader.artwork.IllustratedCover
import com.audnext.reader.artwork.illustrationSeed
import com.audnext.reader.data.*
import com.audnext.reader.domain.*

private val nightInk = Color(0xff17161f)

internal val albumInk: Color
    @Composable get() = if (glass.clear) colors.onSurface else Color.White

// Sample the decoded thumbnail once. Ignore extreme highlights and leave a dark
// enough floor for the white title, even for a completely white or yellow cover.
internal fun coverInk(bitmap: Bitmap): Color {
    if (bitmap.isRecycled || bitmap.config == Bitmap.Config.HARDWARE) return nightInk
    var red = 0f
    var green = 0f
    var blue = 0f
    var sum = 0f
    for (y in 2..9) for (x in 1..9) {
        val c = Color(bitmap[bitmap.width * x / 10, bitmap.height * y / 10])
        val weight =
            c.alpha * (.26f + maxOf(c.red, c.green, c.blue) - minOf(c.red, c.green, c.blue))
        red += c.red * weight
        green += c.green * weight
        blue += c.blue * weight
        sum += weight
    }
    if (sum < .01f) return nightInk
    val density = maxOf(red, green, blue, sum * .53f)
    return Color(
        .068f + .208f * red / density,
        .065f + .202f * green / density,
        .085f + .214f * blue / density,
    )
}

@Composable
internal fun AlbumPane(
    book: Book,
    list: LazyListState,
    status: Dp,
    actions: @Composable RowScope.() -> Unit,
    content: @Composable (@Composable () -> Unit) -> Unit,
) {
    val r = reader
    val barHeight = status + 56.dp
    val density = LocalDensity.current
    val narrator = book.narrators.firstOrNull()
    val lead = narrator ?: book.authors.firstOrNull()
    val kind = if (narrator == null) "authors" else "narrators"
    val portrait =
        fetch(book.itemId, kind, lead?.id, refresh = r.online, slot = "album-portrait") {
            if (lead == null || !r.online) null
            else
                r.api
                    .entities(kind, lead.name, book.libraryId.ifBlank { null }, limit = 12)
                    .items
                    .firstOrNull { it.entityId == lead.id }
                    ?.avatar
        }
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val minimum = 84.dp + 96.dp * density.fontScale.coerceAtMost(3f)
        val hero =
            if (glass.clear)
                (maxWidth * .42f).coerceIn(122.dp, 224.dp) +
                    (if (lead == null) 58.dp else 94.dp) * density.fontScale.coerceIn(1f, 3f)
            else (maxWidth * .57f).coerceIn(minimum, maxOf(minimum, 270.dp))
        var space by remember(book.itemId, hero) { mutableStateOf(hero - 95.dp) }
        val touch =
            if (glass.clear && glass.motion) remember(book.itemId) { TouchLight() } else null
        val distance = with(density) { hero.toPx() }
        val fadeHeight = with(density) { 44.dp.toPx() }
        val collapsed by
            remember(list, distance) {
                derivedStateOf {
                    list.firstVisibleItemIndex > 0 ||
                        list.firstVisibleItemScrollOffset > distance * .64f
                }
            }
        val showName by
            animateFloatAsState(
                if (collapsed) 1f else 0f,
                if (glass.motion) tween(145) else snap(),
                label = "专辑标题",
            )
        // The cover is a sibling of the list. Updating playback or changing tabs
        // never detaches it or restarts image loading.
        val scroll = Modifier.graphicsLayer {
            translationY =
                if (list.firstVisibleItemIndex > 0) -distance
                else -list.firstVisibleItemScrollOffset.toFloat().coerceAtMost(distance)
        }
        if (glass.clear) {
            // Leave the title and crew their measured space, including a two-line
            // title at large font sizes. Scrolling never changes the list height.
            Box(Modifier.fillMaxSize().padding(top = barHeight).clipToBounds()) {
                Box(
                    Modifier.fillMaxWidth()
                        .wrapContentHeight(Alignment.Top, unbounded = true)
                        .height(space.coerceAtLeast(1.dp))
                        .then(scroll)
                        .padding(horizontal = indent, vertical = 7.dp)
                        .clearAndSetSemantics {},
                    contentAlignment = Alignment.Center,
                ) {
                    CompositionLocalProvider(LocalAlbumTouch provides touch) {
                        BookArt(
                            book,
                            Modifier.fillMaxSize(),
                            large = true,
                            fitJacket = true,
                            album = true,
                        )
                    }
                }
            }
        } else {
            AlbumArt(
                book,
                Modifier.fillMaxWidth()
                    .wrapContentHeight(Alignment.Top, unbounded = true)
                    .height(barHeight + hero + 44.dp)
                    .then(scroll),
                fade = {
                    if (list.firstVisibleItemIndex > 0) 0f
                    else
                        ((distance - list.firstVisibleItemScrollOffset) / fadeHeight).coerceIn(
                            0f,
                            1f,
                        )
                },
            )
        }
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth()
                    .height(barHeight)
                    .padding(top = status)
                    .padding(start = 10.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                AlbumGlass {
                    Action(R.drawable.ic_arrow_back, "返回", albumInk) { r.back() }
                }
                Text(
                    book.title,
                    Modifier.weight(1f)
                        .graphicsLayer { alpha = showName }
                        .then(if (!collapsed) Modifier.clearAndSetSemantics {} else Modifier),
                    color = albumInk,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                AlbumGlass(actions)
            }
            Box(Modifier.weight(1f)) {
                content {
                    AlbumTitle(book, portrait.value, hero, touch) { pixels ->
                        space = with(density) { pixels.toDp() }
                    }
                }
            }
        }
    }
}

@Composable
private fun AlbumGlass(content: @Composable RowScope.() -> Unit) {
    val material =
        when {
            glass.clear -> Modifier.liquid(GlassKind.Control, reactive = true)
            glass.enabled ->
                Modifier.liquid(GlassKind.Tinted, tint = Color(0xff191920), reactive = true)
            else -> Modifier.background(Color.Black.copy(alpha = .42f), CircleShape)
        }
    Row(
        Modifier.height(48.dp).padding(vertical = 2.dp).then(material),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
internal fun AlbumHeart(liked: Boolean, click: () -> Unit) {
    val motion = glass.motion
    val pulse = remember { Animatable(1f) }
    var previous by remember { mutableStateOf(liked) }
    LaunchedEffect(liked) {
        if (motion && liked && !previous) {
            pulse.snapTo(1.24f)
            pulse.animateTo(1f, spring(dampingRatio = .48f, stiffness = 460f))
        } else pulse.snapTo(1f)
        previous = liked
    }
    IconButton(click) {
        ReaderIcon(
            if (liked) R.drawable.ic_favorite_filled else R.drawable.ic_favorite,
            if (liked) "取消收藏专辑" else "收藏专辑",
            Modifier.graphicsLayer {
                scaleX = pulse.value
                scaleY = pulse.value
            },
            tint =
                when {
                    !liked -> albumInk
                    glass.clear && !glass.dark -> Color(0xFFBC274F)
                    else -> Color(0xffff8495)
                },
        )
    }
}

@Composable
private fun AlbumArt(book: Book, modifier: Modifier, fade: () -> Float) {
    val r = reader
    val model = coverSource(book, true)
    val context = LocalContext.current
    val seed = remember(book.title) { illustrationSeed(book.title) }
    val accent = colors.primary
    var ink by remember(model, accent) { mutableStateOf(lerp(nightInk, accent, .26f)) }
    val request =
        remember(context, model) {
            model?.let { ImageRequest.Builder(context).data(it).allowHardware(false).build() }
        }
    Box(modifier) {
        Box(Modifier.fillMaxSize().padding(bottom = 44.dp).clipToBounds()) {
            if (request == null) IllustratedCover(seed, Modifier.matchParentSize())
            else {
                var failed by remember(model) { mutableStateOf(false) }
                if (failed) IllustratedCover(seed, Modifier.matchParentSize())
                else
                    AsyncImage(
                        model = request,
                        contentDescription = null,
                        imageLoader = r.connection.images,
                        modifier = Modifier.matchParentSize().background(ink),
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.Center,
                        onSuccess = { result ->
                            (result.result.drawable as? BitmapDrawable)?.bitmap?.let {
                                ink = coverInk(it)
                            }
                        },
                        onError = { failed = true },
                    )
            }
            Box(
                Modifier.matchParentSize().drawWithCache {
                    val shade =
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = .58f),
                            .26f to Color.Black.copy(alpha = .10f),
                            .40f to ink.copy(alpha = .10f),
                            .55f to ink.copy(alpha = .67f),
                            .72f to ink.copy(alpha = .90f),
                            .94f to ink,
                            1f to ink,
                        )
                    onDrawBehind { drawRect(shade) }
                }
            )
        }
        Box(
            Modifier.fillMaxWidth()
                .height(44.dp)
                .align(Alignment.BottomCenter)
                .graphicsLayer { alpha = fade() }
                .background(
                    Brush.verticalGradient(
                        listOf(ink, ink.copy(alpha = .64f), ink.copy(alpha = 0f))
                    )
                )
        )
    }
}

@Composable
private fun AlbumTitle(
    book: Book,
    avatar: Avatar?,
    height: Dp,
    touch: TouchLight?,
    artworkSpace: (Int) -> Unit,
) {
    val r = reader
    var showInfo by remember(book.itemId) { mutableStateOf(false) }
    val narrator = book.narrators.firstOrNull()
    val author = book.authors.firstOrNull()
    val lead = narrator ?: author
    val people = book.narrators.size + book.authors.size
    Column(
        Modifier.fillMaxWidth()
            .height(height)
            .clickable(interactionSource = null, indication = null, onClickLabel = "查看专辑封面和完整书名") {
                showInfo = true
            }
            .padding(bottom = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom,
    ) {
        if (glass.clear)
            Spacer(
                Modifier.fillMaxWidth()
                    .weight(1f)
                    .onSizeChanged { artworkSpace(it.height) }
                    .then(
                        if (touch != null) Modifier.observeLight(touch, centered = true)
                        else Modifier
                    )
            )
        AlbumHeading(book.title)
        if (lead != null) {
            Row(
                Modifier.heightIn(min = 38.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Row(
                    Modifier.weight(1f, fill = false)
                        .clip(CircleShape)
                        .clickable {
                            if (people > 2 || book.authors.size > 1 || book.narrators.size > 1)
                                showInfo = true
                            else
                                r.entity(
                                    if (narrator == null) "authors" else "narrators",
                                    lead.id,
                                    lead.name,
                                )
                        }
                        .padding(horizontal = 5.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Portrait(lead, avatar)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        lead.name + if (narrator == null) " 著" else " 演播",
                        color = albumInk.copy(alpha = .9f),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (narrator != null && author != null) {
                    Text(" · ", color = albumInk.copy(alpha = .6f))
                    Text(
                        author.name + " 著",
                        Modifier.weight(1f, fill = false)
                            .clip(CircleShape)
                            .clickable {
                                if (book.authors.size > 1) showInfo = true
                                else r.entity("authors", author.id, author.name)
                            }
                            .padding(horizontal = 6.dp, vertical = 8.dp),
                        color = albumInk.copy(alpha = .8f),
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
    if (showInfo)
        Sheet("专辑信息", { showInfo = false }) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val artwork = coverSource(book, true)
                var failed by remember(artwork) { mutableStateOf(false) }
                if (artwork == null || failed) {
                    BookArt(book, Modifier.widthIn(max = 240.dp).fillMaxWidth(), true)
                } else {
                    AsyncImage(
                        model = artwork,
                        contentDescription = "完整封面",
                        imageLoader = r.connection.images,
                        modifier =
                            Modifier.sizeIn(maxWidth = 360.dp, maxHeight = 320.dp)
                                .glassJacket(large = true),
                        contentScale = ContentScale.Fit,
                        onError = { failed = true },
                    )
                }
                Text(
                    book.title,
                    Modifier.padding(vertical = 16.dp),
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    lineHeight = 28.sp,
                    textAlign = TextAlign.Center,
                )
                book.narrators.forEach { person ->
                    RowItem(R.drawable.ic_mic, person.name, value = "演播") {
                        showInfo = false
                        r.entity("narrators", person.id, person.name)
                    }
                }
                book.authors.forEach { person ->
                    RowItem(R.drawable.ic_person, person.name, value = "作者") {
                        showInfo = false
                        r.entity("authors", person.id, person.name)
                    }
                }
            }
        }
}

@Composable
private fun AlbumHeading(title: String) {
    val measurer = rememberTextMeasurer()
    val style =
        LocalTextStyle.current.copy(
            fontSize = 23.sp,
            fontWeight = FontWeight.Bold,
            lineBreak = LineBreak.Heading,
            letterSpacing = .1.sp,
            shadow =
                if (glass.clear) null
                else Shadow(Color.Black.copy(alpha = .35f), Offset(0f, 2f), 8f),
        )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val available = constraints.maxWidth
        // Keep a short title on a single line at a readable size. For long
        // titles, prefer the punctuation between the album name and subtitle.
        val (label, size) =
            remember(title, available, measurer, style) {
                fun width(text: String) =
                    measurer
                        .measure(text, style, softWrap = false, maxLines = 1)
                        .size
                        .width
                        .coerceAtLeast(1)
                fun fit(text: String) = (22.6f * available / width(text)).coerceAtMost(23f)
                val single = fit(title)
                val split = title.indexOfFirst { it in "：:｜|·—" }
                val prefix = title.take((split + 1).coerceAtLeast(0))
                val suffix = title.drop(prefix.length).trim()
                when {
                    single >= 20f -> title to single
                    split >= 2 && suffix.length > 2 && minOf(fit(prefix), fit(suffix)) >= 20f ->
                        "$prefix\n$suffix" to minOf(fit(prefix), fit(suffix))
                    else -> title to 23f
                }
            }
        Text(
            label,
            Modifier.fillMaxWidth().semantics { heading() }.padding(vertical = 4.dp),
            fontSize = size.sp,
            lineHeight = (size * 1.35f).sp,
            style = style,
            color = albumInk,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Portrait(person: Person, avatar: Avatar?) {
    val r = reader
    Box(
        Modifier.size(22.dp)
            .clip(CircleShape)
            .background(
                if (glass.clear) colors.secondaryContainer else Color.White.copy(alpha = .22f)
            )
            .border(.7.dp, Color.White.copy(alpha = .5f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            person.name.take(
                person.name.offsetByCodePoints(0, if (person.name.isEmpty()) 0 else 1)
            ),
            fontSize = 11.sp,
            lineHeight = 13.sp,
            color = albumInk,
        )
        if (avatar != null) {
            if (avatar.url == null)
                AsyncImage(
                    resourceUrl(r.connection.site, "/api/v1/discovery/avatars/${avatar.avatarId}"),
                    null,
                    r.connection.images,
                    Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            else if (avatar.url.startsWith("https://"))
                AsyncImage(
                    avatar.url,
                    null,
                    Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
        }
    }
}

@Composable
internal fun AlbumPlayback(
    book: Book,
    at: Long,
    completed: Completion?,
    enabled: Boolean,
    download: (Book) -> Unit,
) {
    val r = reader
    val local = r.local(book.itemId)
    val playing = r.playingId == book.itemId
    val layout = book.timeline
    val duration = layout?.durationMs ?: book.durationMs
    val current = layout?.chapterIndex(at)?.takeIf { it >= 0 }
    val restart = layout != null && at >= layout.durationMs
    val shape = RoundedCornerShape(23.dp)
    val surface =
        if (glass.enabled)
            Modifier.liquid(
                GlassKind.Tinted,
                23.dp,
                tint = colors.surfaceContainerLowest.copy(alpha = .90f),
            )
        else Modifier.background(colors.surfaceContainer, shape)
    val hasCopyAction = local != null || r.mayDownload(book)
    val stats: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val count = layout?.sections?.size
            val details =
                listOfNotNull(count?.let { "全 ${it} 章" }, duration?.let { clock(it) })
                    .joinToString("  ·  ")
            Text(
                details.ifEmpty { "音频暂不可用" },
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 19.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (at > 0 || completed?.completed == true) {
                val label =
                    when {
                        completed?.completed == true -> "已听完"
                        current != null && (count ?: 0) > 1 -> "听至第 ${current+1} 章"
                        else -> "已听 ${listeningPercent(at, duration)}"
                    }
                Hint(label + "  ·  " + clock(at), color = muted, maxLines = 1)
                ProgressLine(at, duration, Modifier.height(3.dp))
            }
        }
    }
    val controls: @Composable RowScope.(Boolean) -> Unit = { fill ->
        if (hasCopyAction) {
            Action(
                if (local != null) R.drawable.ic_offline_pin else R.drawable.ic_download,
                if (local != null) "本机副本" else "下载整书",
                colors.primary,
            ) {
                download(book)
            }
        }
        ReaderButton(
            {
                if (playing) r.go("player") else r.play(book.itemId, at = if (restart) 0L else null)
            },
            (if (fill) Modifier.weight(1f) else Modifier).heightIn(min = 48.dp),
            enabled = enabled,
            contentPadding = PaddingValues(horizontal = 13.dp, vertical = 10.dp),
        ) {
            ReaderIcon(
                if (playing) R.drawable.ic_headphones_filled else R.drawable.ic_play_arrow,
                null,
                Modifier.size(21.dp),
            )
            Spacer(Modifier.width(3.dp))
            Text(
                when {
                    playing -> "播放器"
                    at == 0L -> "开始收听"
                    restart -> "从头播放"
                    else -> "继续收听"
                },
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
    BoxWithConstraints(
        Modifier.fillMaxWidth().then(surface).padding(horizontal = 12.dp, vertical = 11.dp)
    ) {
        // Allow a full-width transport row instead of squeezing the metadata
        // between a download action and a large-font play label.
        val required =
            (212.dp * LocalDensity.current.fontScale) + if (hasCopyAction) 95.dp else 46.dp
        if (maxWidth < required) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                stats(Modifier.fillMaxWidth())
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    controls(true)
                }
            }
        } else {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                stats(Modifier.weight(1f).padding(start = 3.dp))
                controls(false)
            }
        }
    }
}
