package com.audnext.reader.feature

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.R
import com.audnext.reader.playback.favoriteAlbum
import com.audnext.reader.playback.PlayState

@Composable
internal fun GlassPlayerHeader(state: PlayState) {
    val r = reader
    val motion = glass.motion
    val book = state.book
    val heading =
        when {
            state.error != null -> "播放遇到问题"
            state.preparing != null -> state.preparing.ifBlank { "正在准备" }
            book == null -> "播放器"
            state.chapterTitle.isNotBlank() && state.chapterTitle != book.title -> book.title
            state.finished -> "已听完"
            state.playing -> "正在收听"
            state.playRequested -> "正在缓冲"
            else -> "已暂停"
        }
    BoxWithConstraints(
        Modifier.fillMaxWidth()
            .playerPull(false) { r.back() }
            .playerReveal(.67f, (-16).dp)
            .padding(horizontal = 16.dp)
            .heightIn(min = 60.dp),
        contentAlignment = Alignment.Center,
    ) {
        val tight = maxWidth < 300.dp
        val small = if (tight) 44.dp else 48.dp
        val top = if (tight) 0.dp else 4.dp
        Box(
            Modifier.align(Alignment.CenterStart).size(small).liquid(reactive = true).clickable(
                role = Role.Button
            ) {
                r.back()
            },
            contentAlignment = Alignment.Center,
        ) {
            ReaderIcon(R.drawable.ic_keyboard_arrow_down, "收起播放器", Modifier.size(26.dp))
        }
        Column(
            Modifier.fillMaxWidth()
                .padding(horizontal = small)
                .clip(CircleShape)
                .clickable(enabled = book != null, onClickLabel = "查看书籍详情") {
                    book?.let { r.book(it.itemId) }
                }
                .padding(top = top + 2.dp, bottom = 5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                Modifier.width(31.dp)
                    .height(4.dp)
                    .background(colors.onSurface.copy(alpha = .32f), CircleShape)
            )
            AnimatedContent(
                heading,
                transitionSpec = {
                    val fade =
                        if (motion) fadeIn(tween(155)) togetherWith fadeOut(tween(100))
                        else fadeIn(snap()) togetherWith fadeOut(snap())
                    fade.using(null)
                },
                label = "player status",
            ) { title ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    LocalSoundLight.current?.let { SoundBars(it, colors.primary) }
                    Text(
                        title,
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                        textAlign = TextAlign.Center,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        PlayerHeaderAction(state, Modifier.align(Alignment.CenterEnd).size(small).liquid(reactive = true))
    }
}

@Composable
internal fun PlayerHeaderAction(state: PlayState, modifier: Modifier) {
    val r = reader
    if (state.opening) {
        IconButton(
            onClick = {
                r.controls.stop()
                r.back()
            },
            modifier = modifier,
        ) {
            ReaderIcon(R.drawable.ic_close, "取消本次播放", Modifier.size(24.dp))
        }
        return
    }
    if (!r.site.trackFavorites) return
    val album = state.favoriteAlbum(r.id) ?: return

    val favorites = r.controls.hub.audioFavorites
    val read by favorites.state.collectAsStateWithLifecycle()
    val edits by r.changes.tracks.state.collectAsStateWithLifecycle()
    val currentRead = read?.takeIf { it.edits === r.changes.tracks && it.album == album }
    val busy = r.online && (currentRead == null || currentRead.busy)
    val snapshot = currentRead?.snapshot
    val heart = currentRead?.heart(state.positionMs, edits)
    val current = heart != null
    val liked = heart?.saved == true
    val motion = glass.motion
    val label =
        when {
            !r.online -> "联网后可以收藏音频"
            busy -> "正在读取音频收藏"
            snapshot == null -> "重新读取音频收藏"
            !current -> "音频版本已更新"
            liked -> "取消收藏音频"
            else -> "收藏音频"
        }
    IconButton(
        onClick = {
            when {
                !r.online -> r.notice("联网后可以收藏音频")
                snapshot == null -> {
                    currentRead?.error?.let(r::notice)
                    favorites.reload()
                }
                heart == null -> r.notice("音频版本已更新，请从专辑页重新播放")
                else -> r.favoriteTrack(heart.item, heart.track, liked)
            }
        },
        modifier = modifier,
        enabled = !busy,
    ) {
        key(heart?.track) {
            val mark =
                animateFloatAsState(
                    if (liked) 1f else 0f,
                    if (motion) spring(.5f, 500f) else snap(),
                    label = "favorite",
                )
            ReaderIcon(
                when {
                    snapshot == null && !busy && r.online -> R.drawable.ic_refresh
                    liked -> R.drawable.ic_favorite_filled
                    else -> R.drawable.ic_favorite
                },
                label,
                Modifier.graphicsLayer {
                    val pulse = 4f * mark.value * (1f - mark.value)
                    scaleX = 1f + .23f * pulse
                    scaleY = scaleX
                },
                tint = when {
                    !current -> muted
                    liked -> colors.primary
                    else -> colors.onSurface
                },
            )
        }
    }
}

@Composable
internal fun Modifier.toolContact(active: Boolean, input: MutableInteractionSource, click: () -> Unit): Modifier {
    val glass = glass
    if (!glass.enabled)
        return clip(androidx.compose.foundation.shape.RoundedCornerShape(13.dp))
            .clickable(input, androidx.compose.foundation.LocalIndication.current, role = Role.Button, onClick = click)
    val pressed by input.collectIsPressedAsState()
    val highlight =
        animateFloatAsState(
            if (pressed) 1f else if (active) .42f else 0f,
            if (glass.motion) spring(.72f, 465f) else snap(),
            label = "tool highlight",
        )
    val ink = colors.primary
    return clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
        .clickable(input, indication = null, role = Role.Button, onClick = click)
        .graphicsLayer {
            if (glass.motion) {
                translationY = -1.8.dp.toPx() * highlight.value
                scaleX = 1f + highlight.value * .045f
                scaleY = scaleX
            }
        }
        .drawBehind {
            val energy = highlight.value.coerceIn(0f, 1f)
            if (energy > .001f)
                drawRoundRect(
                    ink.copy(alpha = .18f * energy),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(20.dp.toPx()),
                )
        }
}
