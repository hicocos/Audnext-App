package com.audnext.reader

import com.audnext.reader.core.json
import com.audnext.reader.data.Preferences
import com.audnext.reader.data.SiteAnnouncement
import com.audnext.reader.domain.Notice
import com.audnext.reader.domain.NotificationList
import com.audnext.reader.domain.Site
import com.audnext.reader.domain.SiteMessage
import com.audnext.reader.feature.MessageIndicator
import org.junit.Assert.*
import org.junit.Test

class InboxTest {
    @Test
    fun announcementReadReceiptBelongsToTheCurrentProfileAndText() {
        val oldPrefs = json.decodeFromString<Preferences>("{}")
        val first = SiteAnnouncement("书库维护\n周六凌晨")
        assertTrue(first.isNew(oldPrefs.readAnnouncement))
        val viewed = oldPrefs.copy(readAnnouncement = first.id)
        assertFalse(SiteAnnouncement("  书库维护\n周六凌晨  ").isNew(viewed.readAnnouncement))
        assertTrue(SiteAnnouncement("书库维护\n周日凌晨").isNew(viewed.readAnnouncement))
        assertFalse(SiteAnnouncement(" \n ").isNew(viewed.readAnnouncement))
        assertFalse(SiteAnnouncement(loading = true).isNew(null))
        assertTrue(first.isNew(Preferences().readAnnouncement))
    }

    @Test
    fun thePublicAnnouncementDoesNotChangeTheInboxCount() {
        val quiet = MessageIndicator(0, false)
        assertNull(quiet.count)
        assertFalse(quiet.openAnnouncement)
        val announcement = MessageIndicator(0, true)
        assertTrue(announcement.openAnnouncement)
        assertNull(announcement.count)
        val both = MessageIndicator(3, true)
        assertEquals("3", both.count)
        assertFalse(both.openAnnouncement)
        assertTrue(both.description.contains("新站点公告"))
        assertEquals("99+", MessageIndicator(100, false).count)
    }

    @Test
    fun olderSitesAndFeedbackRemainCompatible() {
        assertFalse(json.decodeFromString<Site>("""{"name":"旧站"}""").siteMessages)
        val notice =
            json.decodeFromString<Notice>(
                """{"notification_id":"first","feedback_id":"f","feedback_revision":5,
                   "status":"resolved","created_at":"2026-12-10T02:15:00Z","read_at":null}"""
            )
        assertFalse(notice.isMessage)
        assertEquals("反馈已解决", notice.label)
        assertEquals("f", notice.feedbackId)
        assertNull(notice.readAt)
    }

    @Test
    fun mixedInboxUsesTheMessageTitleAndSeparatesFeedback() {
        assertTrue(
            json.decodeFromString<Site>("""{"name":"新站","site_messages":true}""").siteMessages
        )
        val summary =
            json.decodeFromString<NotificationList>(
                """{"unread":1,"items":[
                   {"kind":"message","notification_id":"m","title":"更新预告",
                    "created_at":"2026-12-11T01:20:00Z","read_at":null},
                   {"notification_id":"n","feedback_id":"f","status":"working","category":"general",
                    "created_at":"2026-12-10T01:20:00Z","read_at":"2026-12-10T02:20:00Z"}
                ]}"""
            )
        assertEquals(1, summary.unread)
        val (message, feedback) = summary.items
        assertTrue(message.isMessage)
        assertNull(message.feedbackId)
        assertEquals("更新预告", message.label)
        assertNull(message.readAt)
        assertFalse(feedback.isMessage)
        assertNotNull(feedback.readAt)
        assertEquals("管理员正在处理你的反馈", feedback.label)
        val detail =
            json.decodeFromString<SiteMessage>(
                """{"message_id":"m","created_at":"2026-12-11T01:20:00Z",
                    "title":"更新预告","body":"第一行\n第二行 🌱"}"""
            )
        assertEquals(message.notificationId, detail.messageId)
        assertEquals(message.label, detail.title)
        assertEquals("第一行\n第二行 🌱", detail.body)
    }
}
