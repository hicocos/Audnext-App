@file:OptIn(ExperimentalMaterial3Api::class)

package com.audnext.reader.feature

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audnext.reader.R
import com.audnext.reader.data.SiteAnnouncement
import com.audnext.reader.data.attempt

internal fun Reader.refreshAnnouncement() {
    if (!connection.announcement.value.loading) vm.launch { attempt { connection.refreshSite() } }
}

internal data class MessageIndicator(val unread: Int, val newAnnouncement: Boolean) {
    val count
        get() = when {
            unread <= 0 -> null
            unread > 99 -> "99+"
            else -> unread.toString()
        }

    val openAnnouncement get() = newAnnouncement && unread == 0

    val description
        get() = buildString {
            append("消息中心")
            if (unread > 0) append("，${unread} 条未读消息")
            if (newAnnouncement) append("，有新站点公告")
        }
}

@Composable
internal fun MessageBell(unread: Int) {
    val r = reader
    val announcement by r.connection.announcement.collectAsStateWithLifecycle()
    val indicator = MessageIndicator(unread, announcement.isNew(r.prefs.readAnnouncement))
    HomeIconButton(
        R.drawable.ic_notifications,
        indicator.description,
        badge = {
            val count = indicator.count
            // The button announces the full count. Keep the small visual badge clear of
            // the bell even at the largest system font size.
            val corner = Modifier.align(Alignment.TopEnd).clearAndSetSemantics {}
            if (count != null) {
                Badge(corner.offset(x = 3.dp, y = (-4).dp)) {
                    with(LocalDensity.current) {
                        Text(count, fontSize = 12.dp.toSp(), lineHeight = 15.dp.toSp(), maxLines = 1)
                    }
                }
            } else if (indicator.newAnnouncement) Badge(corner.padding(4.dp).size(8.dp))
        },
    ) { r.go("notifications") }
}

@Composable
fun NotificationsScreen() {
    val r = reader
    val announcement by r.connection.announcement.collectAsStateWithLifecycle()
    val isNew = announcement.isNew(r.prefs.readAnnouncement)
    // Select once. A late response or a local read receipt must not move the reader.
    var page by rememberSaveable {
        val indicator = MessageIndicator(r.session.feed.inbox.data.value?.unread ?: 0, isNew)
        mutableIntStateOf(if (indicator.openAnnouncement) 1 else 0)
    }
    Column(Modifier.fillMaxSize()) {
        Header("消息中心") {
            Action(R.drawable.ic_refresh, "刷新", enabled = page == 0 || !announcement.loading) {
                if (page == 0) r.changes.notices++ else r.refreshAnnouncement()
            }
        }
        PrimaryTabRow(selectedTabIndex = page, containerColor = Color.Transparent) {
            Tab(selected = page == 0, onClick = { page = 0 }, text = { Text("站内消息") })
            Tab(selected = page == 1, onClick = { page = 1 }, text = {
                BadgedBox(badge = { if (isNew) Badge() }) { Text("站点公告") }
            })
        }
        val saved = rememberSaveableStateHolder()
        TabBody(page, 2, { page = it }) {
            saved.SaveableStateProvider(page) {
                if (page == 0) InboxMessages() else AnnouncementPage(announcement)
            }
        }
    }
}

@Composable
private fun AnnouncementPage(announcement: SiteAnnouncement) {
    val r = reader
    val id = announcement.id
    if (r.connection.localHttp != null && !r.online) {
        StatusPanel("局域网 HTTP 已暂停", icon = R.drawable.ic_shield, action = "确认连接") {
            r.requestLocalConsent = true
        }
        return
    }
    if (id != null && announcement.isNew(r.prefs.readAnnouncement)) {
        LifecycleResumeEffect(id) {
            r.preferences { it.copy(readAnnouncement = id) }
            onPauseOrDispose {}
        }
    }
    key(id) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = indent, vertical = 16.dp)
        ) {
            when {
                id != null -> {
                    Paper {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ReaderIcon(R.drawable.ic_campaign, null, Modifier.size(21.dp), colors.primary)
                            Spacer(Modifier.width(8.dp))
                            Text(r.site.name, fontWeight = FontWeight.SemiBold)
                        }
                        SelectionContainer {
                            Text(announcement.text, Modifier.padding(top = 12.dp), lineHeight = 25.sp)
                        }
                    }
                    announcement.error?.let { Hint(it, Modifier.padding(top = 12.dp)) }
                }
                announcement.loading -> Pending("正在读取站点公告")
                announcement.error != null ->
                    StatusPanel("公告加载失败", announcement.error, R.drawable.ic_cloud_off, "重试") {
                        r.refreshAnnouncement()
                    }
                else -> StatusPanel("暂无站点公告", icon = R.drawable.ic_campaign)
            }
        }
    }
}
