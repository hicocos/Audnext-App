package com.audnext.reader.feature

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.audnext.reader.R
import com.audnext.reader.data.attempt
import com.audnext.reader.data.downloadChannelOpen
import com.audnext.reader.domain.*
import com.audnext.reader.playback.PlayState

/** Order is shared by the full player and the tablet side panel. */
internal enum class PlayerTool(
    val label: String,
    @param:DrawableRes val icon: Int,
    val panel: String,
) {
    CHAPTERS("目录", R.drawable.ic_list, "chapters"),
    SPEED("倍速", R.drawable.ic_speed, "speed"),
    TIMER("定时", R.drawable.ic_timer, "timer"),
    EFFECTS("音效", R.drawable.ic_equalizer, "effects"),
    BOOKMARKS("书签", R.drawable.ic_bookmarks, "marks"),
    MORE("更多", R.drawable.ic_more_horiz, "more"),
}

// Very narrow multi-window panes wrap in reading order without losing buttons or shrinking targets.
internal fun playerToolRows(widthDp: Int): List<List<PlayerTool>> {
    val columns =
        when {
            widthDp >= 6 * 48 -> 6
            widthDp >= 3 * 48 -> 3
            widthDp >= 2 * 48 -> 2
            else -> 1
        }
    return PlayerTool.entries.chunked(columns)
}

@Composable
internal fun PlayerTools(state: PlayState) {
    val r = reader
    val effect = r.prefs.soundEffect
    val fast = r.prefs.skipSilence
    fun value(tool: PlayerTool) =
        when (tool) {
            PlayerTool.SPEED -> speedText(state.speed)
            PlayerTool.TIMER -> state.sleepLabel
            PlayerTool.EFFECTS -> effect.label + if (fast) " · 快节奏" else ""
            else -> null
        }
    fun active(tool: PlayerTool) =
        when (tool) {
            PlayerTool.SPEED -> state.speed != 1f
            PlayerTool.TIMER -> state.sleepLabel != null
            PlayerTool.EFFECTS -> effect != SoundEffect.ORIGINAL || fast
            else -> false
        }
    BoxWithConstraints(
        Modifier.widthIn(max = 440.dp)
            .fillMaxWidth()
            .liquid(GlassKind.Control, radius = 28.dp)
            .padding(horizontal = 4.dp, vertical = 4.dp)
    ) {
        val rows = remember(maxWidth) { playerToolRows(maxWidth.value.toInt()) }
        Column {
            rows.forEach { tools ->
                Row(Modifier.fillMaxWidth()) {
                    tools.forEach { tool ->
                        ToolButton(
                            tool.icon,
                            tool.label,
                            active(tool),
                            value(tool),
                            enabled = !state.opening || tool == PlayerTool.EFFECTS,
                        ) {
                            r.sheet = tool.panel
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.ToolButton(
    @DrawableRes icon: Int,
    label: String,
    active: Boolean = false,
    value: String? = null,
    enabled: Boolean,
    click: () -> Unit,
) {
    val input = remember { MutableInteractionSource() }
    val contact =
        if (enabled) Modifier.toolContact(active, input, click)
        else Modifier.alpha(.42f).semantics { disabled() }
    Box(
        Modifier.weight(1f).height(48.dp).then(contact).semantics {
            contentDescription = label
            if (value != null) stateDescription = value
        },
        contentAlignment = Alignment.Center,
    ) {
        val symbol =
            when {
                !active -> icon
                icon == R.drawable.ic_speed -> R.drawable.ic_speed_filled
                icon == R.drawable.ic_timer -> R.drawable.ic_timer_filled
                icon == R.drawable.ic_equalizer -> R.drawable.ic_equalizer_filled
                else -> icon
            }
        ReaderIcon(
            symbol,
            null,
            Modifier.size(26.dp),
            if (active) colors.primary else colors.onSurface,
            input,
        )
        if (active)
            Box(
                Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = 4.dp)
                    .size(4.dp)
                    .background(colors.primary, CircleShape)
            )
    }
}

@Composable
internal fun MoreActions(state: PlayState, book: Book, close: () -> Unit) {
    val r = reader
    Sheet("更多操作", close) {
        LaunchedEffect(book.itemId, r.foregroundGeneration, r.online, r.site.downloadChannelOpen) {
            if (r.online && r.site.downloadChannelOpen && r.local(book.itemId) == null)
                attempt { r.connection.detail(book.itemId) }
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            RowItem(R.drawable.ic_history, "本书收听明细") { r.go("activity/${book.itemId}") }
            if (state.error == null && !state.finished)
                RowItem(
                    if (state.loop != null) R.drawable.ic_repeat_filled else R.drawable.ic_repeat,
                    "片段复听",
                    value = if (state.loop != null) "已开启" else null,
                ) {
                    r.sheet = "repeat"
                }
            RowItem(R.drawable.ic_skip_next, "跳过片头片尾") { r.sheet = "skip" }
            RowItem(R.drawable.ic_subtitles, "字幕跟读") { r.go("captions") }
            RowItem(R.drawable.ic_graphic_eq, "切换播放来源", value = state.source) {
                r.sheet = "source"
            }
            HorizontalDivider(color = colors.outlineVariant)
            if (r.site.collectionTracks && state.timeline?.tracks?.isNotEmpty() == true) {
                RowItem(R.drawable.ic_playlist_add, "加入书单", "仅加入当前单集") {
                    // Freeze the target on tap even if playback advances while
                    // the reader is choosing the destination list.
                    val current = r.controls.state.value
                    val target = current.listTarget(r.id)
                    if (target != null) {
                        close()
                        r.addToList = target
                    } else r.notice("当前音频不可用，请重试")
                }
            }
            if (r.local(book.itemId) != null) {
                RowItem(R.drawable.ic_offline_pin, "管理本机副本") { r.go("downloads") }
            } else if (r.mayDownload(book)) {
                RowItem(R.drawable.ic_download, "下载整书") {
                    close()
                    r.download(book)
                }
            }
            RowItem(R.drawable.ic_feedback, "反馈播放问题") {
                r.go("report/player/${book.itemId}")
            }
            HorizontalDivider(color = colors.outlineVariant)
            PlayerColorSwitch()
            NightPlayerSwitch()
            RowItem(R.drawable.ic_settings, "播放设置") { r.go("preferences/playback") }
        }
    }
}
