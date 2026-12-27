@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.R
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*

@Composable
fun Action(
    @DrawableRes icon: Int,
    label: String,
    tint: Color = colors.onSurface,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val input = remember { MutableInteractionSource() }
    IconButton(onClick, enabled = enabled, interactionSource = input) {
        ReaderIcon(
            icon,
            label,
            input = input,
            tint = if (enabled) tint else muted.copy(alpha = .45f),
        )
    }
}

@Composable
fun Header(
    name: String,
    back: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val r = reader
    Row(
        Modifier.fillMaxWidth()
            .padding(start = if (back) 4.dp else indent, end = 6.dp)
            .heightIn(min = 60.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (back) Action(R.drawable.ic_arrow_back, "返回") { r.back() }
        Text(
            name,
            Modifier.weight(1f),
            fontSize = if (back) 18.sp else 25.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        actions()
    }
}

@Composable
fun Section(title: String, label: String? = null, onClick: () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp),
            fontWeight = FontWeight.Bold,
        )
        if (label != null)
            TextButton(onClick, contentPadding = PaddingValues(horizontal = 2.dp)) {
                Text(label, fontSize = 13.sp, color = muted)
                ReaderIcon(R.drawable.ic_chevron_right, null, Modifier.size(18.dp), tint = muted)
            }
    }
}

@Composable
fun Hint(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = muted,
    maxLines: Int = Int.MAX_VALUE,
) {
    Text(
        text,
        modifier,
        color,
        fontSize = 13.sp,
        lineHeight = 20.sp,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun StatusPanel(
    title: String,
    message: String? = null,
    @DrawableRes icon: Int = R.drawable.ic_headphones,
    action: String? = null,
    onClick: () -> Unit = {},
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        ReaderIcon(
            icon,
            null,
            Modifier.size(46.dp).background(colors.secondaryContainer, CircleShape).padding(11.dp),
            tint = colors.primary,
        )
        Text(
            title,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        message?.let {
            Text(
                it,
                fontSize = 13.sp,
                color = muted,
                textAlign = TextAlign.Center,
                lineHeight = 21.sp,
            )
        }
        if (action != null) FilledTonalButton(onClick) { Text(action) }
    }
}

@Composable
fun Pending(text: String = "加载中") {
    Row(
        Modifier.padding(26.dp).fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(12.dp))
        Hint(text)
    }
}

@Composable
fun <T> Load<T>.Content(content: @Composable (T) -> Unit) {
    val data = value
    when {
        data != null -> {
            if (error != null && !busy)
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Hint(error.orEmpty(), Modifier.weight(1f), color = colors.error)
                    TextButton(::reload) { Text("重试") }
                }
            content(data)
        }
        error != null -> StatusPanel("暂时无法加载", error, R.drawable.ic_cloud_off, "重新加载", ::reload)
        busy -> Pending()
    }
}

@Composable
fun <T> Pager<T>.Tail(title: String = "暂无内容", detail: String? = null) {
    when {
        busy && (!initialized || cursor != null) -> Pending()
        error != null && !busy -> StatusPanel("加载未完成", error, R.drawable.ic_cloud_off, "重试", ::more)
        cursor != null -> LaunchedEffect(cursor) { more() }
        items.isEmpty() -> StatusPanel(title, detail)
    }
}

@Composable
fun RowItem(
    @DrawableRes icon: Int,
    label: String,
    subtitle: String? = null,
    value: String? = null,
    colored: Boolean = false,
    insecure: Boolean = false,
    onClick: () -> Unit,
) {
    val input = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(input, LocalIndication.current, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        ReaderIcon(
            icon,
            null,
            tint = if (colored) colors.error else colors.primary,
            modifier = Modifier.size(23.dp),
            input = input,
        )
        Column(Modifier.weight(1f)) {
            if (insecure) InsecureLabel()
            Text(
                label,
                color = if (colored) colors.error else colors.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            subtitle?.let { Hint(it, maxLines = 3) }
        }
        if (!value.isNullOrBlank()) Hint(value, Modifier.widthIn(max = 135.dp), maxLines = 2)
        ReaderIcon(R.drawable.ic_chevron_right, null, tint = muted, modifier = Modifier.size(18.dp))
    }
}

@Composable
fun SwitchRow(label: String, value: Boolean, subtitle: String? = null, changed: (Boolean) -> Unit) {
    val input = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth()
            .clip(round)
            .toggleable(
                value,
                input,
                LocalIndication.current,
                role = Role.Switch,
                onValueChange = changed,
            )
            .heightIn(min = 58.dp)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (subtitle != null) Hint(subtitle)
        }
        if (glass.enabled) LiquidSwitch(value, input.collectIsPressedAsState().value)
        else Switch(checked = value, onCheckedChange = null, interactionSource = input)
    }
}

@Composable
fun Paper(
    modifier: Modifier = Modifier,
    color: Color = colors.surfaceContainerLowest,
    content: @Composable ColumnScope.() -> Unit,
) {
    val finish =
        if (glass.enabled)
            Modifier.liquid(
                GlassKind.Panel,
                22.dp,
                tint = if (color == colors.surfaceContainerLowest) Color.Unspecified else color,
            )
        else Modifier.clip(round).background(color)
    Column(modifier.fillMaxWidth().then(finish).padding(13.dp), content = content)
}

@Composable
fun Chip(text: String, active: Boolean, click: () -> Unit) {
    Surface(
        onClick = click,
        color = if (active) colors.primary else colors.surfaceContainer,
        shape = CircleShape,
        contentColor = if (active) colors.onPrimary else colors.onSurfaceVariant,
    ) {
        Text(
            text,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
        )
    }
}

@Composable
fun ChipLine(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    if (glass.enabled && labels.size in 2..4 && labels.all { it.length <= 4 }) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val cell = maxWidth / labels.size
            val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
            if (cell >= (14.dp * labels.maxOf { it.length } * scale + 18.dp))
                SegmentedGlass(labels, selected, onSelect)
            else ScrollingChips(labels, selected, onSelect)
        }
    } else ScrollingChips(labels, selected, onSelect)
}

@Composable
private fun ScrollingChips(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        labels.forEachIndexed { i, label -> Chip(label, selected == i) { onSelect(i) } }
    }
}

@Composable
fun ProgressLine(at: Long, total: Long?, modifier: Modifier = Modifier) {
    val ratio = fraction(at, total)
    Box(
        modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(CircleShape)
            .background(colors.primary.copy(alpha = .15f))
    ) {
        Box(
            Modifier.fillMaxHeight()
                .fillMaxWidth(ratio)
                .clip(CircleShape)
                .background(colors.primary)
        )
    }
}

fun Book.subtitle(position: Long? = card?.progressMs): String {
    if (card?.completed == true) return "已听完"
    if (position != null && position > 0L) {
        val pct = durationMs?.let { "  ·  已听 ${listeningPercent(position, it)}" }.orEmpty()
        return "听至 ${clock(position)}$pct"
    }
    if (!canListen) return statusText
    return listOfNotNull(authorLine.takeIf { it.isNotBlank() }, durationMs?.let(::clock))
        .joinToString("  ·  ")
        .ifBlank { narratorLine.ifBlank { "查看详情" } }
}

/** Subscribe only the visible row or tile for the active book, even while paused. */
@Composable
private fun activeBookState(book: Book): com.audnext.reader.playback.PlayState? {
    val r = reader
    if (r.currentTitleId != book.itemId) return null
    return r.controls.state.collectAsStateWithLifecycle().value.takeIf {
        it.owner == r.id &&
            it.itemId == book.itemId &&
            it.timeline != null &&
            (book.mediaVersionId == null || book.mediaVersionId == it.timeline?.mediaVersionId)
    }
}

@Composable
private fun BookProgressLabel(book: Book) {
    val state = activeBookState(book)
    if (state == null) Hint(book.subtitle(), maxLines = 2)
    else {
        val percentage = listeningPercent(state.positionMs, state.timeline?.durationMs)
        Hint("听至 ${clock(state.positionMs)}  ·  已听 $percentage", maxLines = 2)
    }
}

@Composable
fun BookRow(
    book: Book,
    detail: String? = null,
    play: (() -> Unit)? = null,
    onOpen: (() -> Unit)? = null,
    recentRevision: Long? = null,
    title: String = book.title,
    trailing: (@Composable () -> Unit)? = null,
) {
    val r = reader
    val anchor = rememberJacketAnchor(book)
    val input = remember(book.itemId) { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f)
                .shelfLight(input, r.currentTitleId == book.itemId, tile = false)
                .clip(RoundedCornerShape(12.dp))
                .combinedClickable(
                    interactionSource = input,
                    indication = if (glass.clear) null else LocalIndication.current,
                    onClick = { anchor?.open(); onOpen?.invoke() ?: r.book(book.itemId) },
                    onLongClickLabel = "更多书籍操作",
                    onLongClick = { r.shortcuts = BookShortcuts(book, recentRevision) },
                )
                .padding(vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            BookArt(book, Modifier.width(58.dp), anchor = anchor)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (detail != null) Hint(detail, maxLines = 2) else BookProgressLabel(book)
            }
        }
        if (trailing != null) trailing()
        else if (play != null) {
            val playing = r.playingId == book.itemId
            FilledTonalIconButton(
                onClick = { if (playing) r.controls.toggle() else play() },
                modifier = Modifier.size(48.dp),
            ) {
                ReaderIcon(
                    if (playing) R.drawable.ic_pause else R.drawable.ic_play_arrow,
                    if (playing) "暂停${book.title}" else "收听${book.title}",
                    tint = colors.primary,
                )
            }
        }
    }
}

@Composable
fun BookTile(
    book: Book,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    chosen: () -> Unit = {},
) {
    val r = reader
    val anchor = rememberJacketAnchor(book)
    val input = remember(book.itemId) { MutableInteractionSource() }
    Column(
        modifier
            .shelfLight(input, r.currentTitleId == book.itemId, tile = true)
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                    interactionSource = input,
                    indication = if (glass.clear) null else LocalIndication.current,
                onClick = {
                    anchor?.open()
                    chosen()
                    r.book(book.itemId)
                },
                onLongClickLabel = "更多书籍操作",
                onLongClick = { r.shortcuts = BookShortcuts(book) },
            )
            .then(if (glass.clear) Modifier.padding(3.dp) else Modifier)
    ) {
        Box(Modifier.fillMaxWidth()) {
            BookArt(book, Modifier.fillMaxWidth(), aspect = if (glass.clear) .82f else 1f, anchor = anchor)
            val playing = activeBookState(book)
            val position = playing?.positionMs ?: book.card?.progressMs ?: 0L
            val duration = playing?.timeline?.durationMs ?: book.durationMs
            val percentage = fraction(position, duration)
            if (book.card?.completed == true || (book.itemId in r.availableIds)) {
                val complete = book.card?.completed == true
                ReaderIcon(
                    if (complete) R.drawable.ic_check else R.drawable.ic_offline_pin_filled,
                    if (complete) "已听完" else "可离线收听",
                    Modifier.align(Alignment.BottomStart)
                        .padding(6.dp)
                        .size(23.dp)
                        .background(Color.Black.copy(alpha = .55f), CircleShape)
                        .padding(4.dp),
                    tint = Color.White,
                )
            }
            if (r.playingId == book.itemId) {
                ReaderIcon(
                    R.drawable.ic_graphic_eq,
                    "正在播放",
                    Modifier.align(Alignment.BottomEnd)
                        .padding(7.dp)
                        .size(28.dp)
                        .background(colors.primary, CircleShape)
                        .padding(5.dp),
                    tint = colors.onPrimary,
                )
            }
            if (percentage > 0 && book.card?.completed != true) {
                val status = "已听 ${listeningPercent(position, duration)}"
                Box(
                    Modifier.align(Alignment.BottomCenter)
                        .padding(horizontal = 9.dp, vertical = 3.dp)
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = .36f))
                        .semantics { stateDescription = status }
                ) {
                    Box(
                        Modifier.fillMaxHeight()
                            .fillMaxWidth(percentage)
                            .background(Color.White, CircleShape)
                    )
                }
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            book.title,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val meta = subtitle ?: book.authorLine.ifBlank { book.narratorLine }
        if (meta.isNotBlank()) Hint(meta, maxLines = 1)
    }
}

// Both cached previews and fresh responses can reach a keyed lazy layout.
// A duplicate must never be composed twice or replace the first card's metadata.
internal fun distinctCards(books: List<Book>): List<Book> =
    books.filter { it.itemId.isNotBlank() }.distinctBy { it.itemId }

@Composable
fun BookStrip(books: List<Book>, loading: Boolean = false) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val minColumns =
            if (
                maxWidth < 300.dp &&
                    androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.17f
            )
                2
            else 3
        val columns = (maxWidth / 109.dp).toInt().coerceIn(minColumns, 6)
        val width = (maxWidth - 12.dp * (columns - 1)) / columns
        if (loading) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(columns) {
                    val tint = colors.onSurface.copy(alpha = .07f)
                    Column(Modifier.width(width), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Spacer(Modifier.width(width).aspectRatio(if (glass.clear) .82f else 1f)
                            .background(tint, RoundedCornerShape(11.dp)))
                        Spacer(Modifier.fillMaxWidth(.9f).height(13.dp).background(tint, CircleShape))
                        Spacer(Modifier.fillMaxWidth(.55f).height(11.dp).background(tint, CircleShape))
                    }
                }
            }
            return@BoxWithConstraints
        }
        val cards = remember(books) { distinctCards(books) }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(cards, key = { it.itemId }) { BookTile(it, Modifier.width(width)) }
        }
    }
}

@Composable
fun Sheet(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val motion = glass.animate
    val dismiss by rememberUpdatedState(close)
    val lift = remember(motion) { Animatable(if (motion) 0f else 1f) }
    LaunchedEffect(lift) {
        if (motion) lift.animateTo(1f, spring(.78f, 435f))
    }
    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = state,
        containerColor = sheetPaper(),
        contentColor = colors.onSurface,
        scrimColor = if (glass.enabled) Color(0x4E08141E) else BottomSheetDefaults.ScrimColor,
        shape =
            if (glass.enabled)
                androidx.compose.foundation.shape.RoundedCornerShape(
                    topStart = 32.dp,
                    topEnd = 32.dp,
                )
            else BottomSheetDefaults.ExpandedShape,
        dragHandle = {
            Box(Modifier.fillMaxWidth().sheetReflection(), contentAlignment = Alignment.Center) {
                BottomSheetDefaults.DragHandle(
                    Modifier.graphicsLayer {
                        scaleX = .58f + .42f * lift.value
                    }
                )
            }
        },
    ) {
        BlurBehindSheet()
        // A dialog has its own window coordinates. A glass control here sits on
        // the sheet material, not the wallpaper of the activity under the dialog.
        CompositionLocalProvider(
            LocalGlass provides glass.copy(wallpaper = null, page = null, softWallpaper = null)
        ) {
            Box(Modifier.fillMaxWidth()) {
                // The native sheet owns swipes, nested scrolling and predictive back. The
                // contents settle inside it without moving the drag target or changing focus.
                Column(
                    Modifier.fillMaxWidth()
                        .graphicsLayer {
                            val raised = lift.value
                            translationY = (1f - raised) * 18.dp.toPx()
                            alpha = .64f + .36f * raised.coerceIn(0f, 1f)
                        }
                        .padding(horizontal = indent)
                        .padding(bottom = 19.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            title,
                            Modifier.weight(1f),
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Action(R.drawable.ic_close, "关闭") {
                            if (!motion) dismiss()
                            else
                                scope.launch {
                                    state.hide()
                                    if (!state.isVisible) dismiss()
                                }
                        }
                    }
                    content()
                }
                SheetNotice(Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}

@Composable
fun Confirm(
    title: String,
    message: String,
    confirm: String,
    close: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(
                onClick = {
                    close()
                    onConfirm()
                }
            ) {
                Text(confirm)
            }
        },
        dismissButton = { TextButton(close) { Text("取消") } },
    )
}

@Composable
fun TextPrompt(
    title: String,
    label: String,
    initial: String = "",
    limit: Int = 100,
    numeric: Boolean = false,
    close: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by rememberSaveable(title, initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value,
                { if (it.length <= limit && (!numeric || it.all(Char::isDigit))) value = it },
                label = { Text(label) },
                singleLine = numeric || limit <= 100,
                minLines = 1,
                maxLines = if (numeric || limit <= 100) 1 else 5,
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text
                    ),
            )
        },
        confirmButton = {
            TextButton(
                {
                    close()
                    onConfirm(value.trim())
                },
                enabled = value.isNotBlank(),
            ) {
                Text("确定")
            }
        },
        dismissButton = { TextButton(close) { Text("取消") } },
    )
}

fun day(ms: Long): String =
    Instant.ofEpochMilli(ms)
        .atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))

fun day(iso: String): String = runCatching { day(iso.epochMillis()) }.getOrElse { iso.take(10) }

@Composable
internal fun emphasizeMatch(text: String, query: String): androidx.compose.ui.text.AnnotatedString {
    val accent = colors.primary
    return remember(text, query, accent) {
        androidx.compose.ui.text.buildAnnotatedString {
            append(text)
            if (query.isNotEmpty()) {
                val style =
                    androidx.compose.ui.text.SpanStyle(
                        color = accent,
                        fontWeight = FontWeight.Bold,
                        background = accent.copy(alpha = .12f),
                    )
                var at = text.indexOf(query, ignoreCase = true)
                while (at >= 0) {
                    addStyle(style, at, at + query.length)
                    at = text.indexOf(query, at + query.length, ignoreCase = true)
                }
            }
        }
    }
}
