@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import androidx.annotation.DrawableRes
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.audnext.reader.R
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import kotlinx.coroutines.*

private data class HomeAction(val key: String, val label: String, @param:DrawableRes val icon: Int)

private val homeChoices =
    listOf(
        HomeAction("favorites", "收藏", R.drawable.ic_favorite),
        HomeAction("lists", "书单", R.drawable.ic_queue_music),
        HomeAction("marks", "书签", R.drawable.ic_bookmarks),
        HomeAction(HistoryTab.Unfinished.route, "历史", R.drawable.ic_history),
        HomeAction("journal", "足迹", R.drawable.ic_calendar_month),
        HomeAction("downloads", "下载", R.drawable.ic_download),
        HomeAction("inProgress", "在听", R.drawable.ic_headphones),
        HomeAction("stats", "统计", R.drawable.ic_insights),
        HomeAction("sync", "同步", R.drawable.ic_sync),
        HomeAction("servers", "账号", R.drawable.ic_swap_horiz),
        HomeAction("preferences", "设置", R.drawable.ic_settings),
    )

private val preset = listOf("favorites", "lists", "marks", HistoryTab.Unfinished.route)

@Composable
private fun Modifier.homeIcon() =
    size(if (glass.enabled) 47.dp else 43.dp)
        .then(
            if (glass.enabled) Modifier.liquid(reactive = true)
            else Modifier.background(colors.secondaryContainer, CircleShape)
        )
        .padding(11.dp)

@Composable
internal fun HomeIconButton(
    @DrawableRes icon: Int,
    description: String,
    badge: @Composable BoxScope.() -> Unit = {},
    onClick: () -> Unit,
) {
    val input = remember { MutableInteractionSource() }
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        IconButton(onClick, Modifier.fillMaxSize(), interactionSource = input) {
            ReaderIcon(icon, description, Modifier.homeIcon(), tint = colors.primary, input = input)
        }
        // Keep the counter outside the clipped button so even "99+" stays visible.
        badge()
    }
}

private fun Reader.options() = homeChoices.filter { it.key != "downloads" || mayDownload }

private fun Reader.links(): List<HomeAction> {
    val choices = options().associateBy { it.key }
    return (prefs.homeActions ?: preset).distinct().mapNotNull { choices[it] }.take(4)
}

private fun Reader.openLink(key: String) {
    when (key) {
        "favorites",
        "lists",
        "inProgress" -> {
            shelfPage =
                when (key) {
                    "favorites" -> 1
                    "lists" -> 2
                    else -> 0
                }
            tab("shelf")
        }
        else -> go(key)
    }
}

@Composable
internal fun HomeActions() {
    val r = reader
    val links = r.links()
    if (links.isEmpty()) return
    var editing by rememberSaveable { mutableStateOf(false) }
    val font = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 13.dp, bottom = 4.dp)) {
        val inline = glass.clear && maxWidth / links.size >= 42.dp + 28.dp * font
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement =
                if (inline) Arrangement.spacedBy(7.dp) else Arrangement.SpaceEvenly,
        ) {
            links.forEach { link ->
                val input = remember(link.key) { MutableInteractionSource() }
                val action =
                    Modifier.weight(1f, fill = inline)
                        .then(
                            if (inline) Modifier.heightIn(min = 46.dp).liquid(reactive = true)
                            else Modifier.widthIn(min = 65.dp, max = 116.dp).clip(round)
                        )
                        .combinedClickable(
                            interactionSource = input,
                            indication = LocalIndication.current,
                            onClick = { r.openLink(link.key) },
                            onLongClickLabel = "编辑首页快捷方式",
                            onLongClick = { editing = true },
                        )
                val ink =
                    if (!glass.clear) colors.primary
                    else
                        when (link.key) {
                            "favorites" -> if (glass.dark) Color(0xFFFF8098) else Color(0xFFC52750)
                            "lists" -> if (glass.dark) Color(0xFF91B3FF) else Color(0xFF3F62CC)
                            "marks" -> if (glass.dark) Color(0xFFFFBC63) else Color(0xFFAC5906)
                            else -> colors.primary
                        }
                val label: @Composable () -> Unit = {
                    ReaderIcon(
                        link.icon,
                        null,
                        input = input,
                        tint = ink,
                        modifier = if (inline) Modifier.size(19.dp) else Modifier.homeIcon(),
                    )
                    Text(link.label, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
                if (inline) {
                    Row(
                        action.padding(horizontal = 4.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement =
                            Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                    ) {
                        label()
                    }
                } else {
                    Column(
                        action.padding(5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        label()
                    }
                }
            }
        }
    }
    if (editing) ActionEditor { editing = false }
}

@Composable
internal fun HomeActionSetting() {
    val r = reader
    var editing by rememberSaveable { mutableStateOf(false) }
    val summary = r.links().joinToString("、") { it.label }.ifBlank { "已隐藏" }
    RowItem(R.drawable.ic_widgets, "首页快捷方式", summary) { editing = true }
    if (editing) ActionEditor { editing = false }
}

@Composable
private fun ActionEditor(close: () -> Unit) {
    val r = reader
    val options = r.options()
    var names by rememberSaveable { mutableStateOf(r.links().map { it.key }) }
    fun select(item: HomeAction) {
        names =
            when {
                item.key in names -> names - item.key
                names.size < 4 -> names + item.key
                else -> names
            }
    }
    Sheet("首页快捷方式", close) {
        Hint("按选择顺序排列，最多 4 个。")
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("已选 ${names.size} / 4", Modifier.weight(1f), fontWeight = FontWeight.Medium)
            TextButton({ names = emptyList() }) { Text("清空") }
            TextButton({ names = preset }) { Text("恢复默认") }
        }
        LazyColumn(Modifier.weight(1f, fill = false)) {
            items(options, key = { it.key }) { item ->
                val index = names.indexOf(item.key)
                val selected = index >= 0
                val allowed = selected || names.size < 4
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .toggleable(selected, enabled = allowed, role = Role.Checkbox) {
                            select(item)
                        }
                        .heightIn(min = 53.dp)
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(15.dp),
                ) {
                    ReaderIcon(
                        item.icon,
                        null,
                        tint = if (allowed) colors.primary else muted.copy(alpha = .5f),
                    )
                    Text(
                        item.label,
                        Modifier.weight(1f),
                        color = if (allowed) colors.onSurface else muted,
                    )
                    if (selected)
                        Box(
                            Modifier.size(28.dp).background(colors.primary, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "${index+1}",
                                color = colors.onPrimary,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    else
                        ReaderIcon(
                            R.drawable.ic_add_circle,
                            null,
                            tint = if (allowed) colors.primary else colors.outlineVariant,
                        )
                }
            }
        }
        ReaderButton(
            {
                val selected = names
                r.preferences { it.copy(homeActions = selected) }
                close()
            },
            Modifier.fillMaxWidth().padding(vertical = 10.dp).heightIn(min = 48.dp),
        ) {
            Text("保存")
        }
    }
}
