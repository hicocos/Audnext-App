package com.audnext.reader

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.media.session.MediaSession
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.os.BundleCompat
import androidx.media3.session.CommandButton
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.audnext.reader.data.FavoriteEdits
import com.audnext.reader.playback.MediaSystem
import com.audnext.reader.playback.NotificationHeart
import com.audnext.reader.playback.TrackHeart
import com.audnext.reader.playback.playbackCard
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SystemPlaybackCardTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val session = MediaSession(context, "playback-card")
    private val open =
        PendingIntent.getActivity(
            context,
            42,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
    private val icon = Icon.createWithResource(context, R.drawable.ic_headphones_filled)

    @After fun release() = session.release()

    private fun card(artwork: Boolean): Notification =
        Notification.Builder(context, "playback-test")
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .setGroup("media3_group_key")
            .setSmallIcon(icon)
            .setContentTitle("雨后")
            .setContentText("群岛来信")
            .setContentIntent(open)
            .apply {
                if (artwork) setLargeIcon(Icon.createWithResource(context, R.drawable.brand))
                for (label in listOf("上一章", "暂停", "下一章")) {
                    addAction(Notification.Action.Builder(icon, label, open).build())
                }
            }
            .build()

    @Test
    fun eachSystemKeepsTheSessionAndThreeActionsBeforeAndAfterArtworkLoads() {
        for (artwork in listOf(false, true)) {
            val original = card(artwork)
            for (device in MediaSystem.entries) {
                val active = device.playbackCard(context, original, "收听中", true)
                assertNull(active.group)
                assertEquals(Notification.CATEGORY_TRANSPORT, active.category)
                assertTrue(active.flags and Notification.FLAG_ONGOING_EVENT != 0)
                assertEquals(
                    Notification.MediaStyle::class.java.name,
                    active.extras.getString(Notification.EXTRA_TEMPLATE),
                )
                assertEquals(
                    session.sessionToken,
                    BundleCompat.getParcelable(
                        active.extras,
                        Notification.EXTRA_MEDIA_SESSION,
                        MediaSession.Token::class.java,
                    ),
                )
                assertEquals(open, active.contentIntent)
                assertEquals(artwork, active.getLargeIcon() != null)
                assertEquals(listOf("上一章", "暂停", "下一章"), active.actions.map { it.title.toString() })
                assertArrayEquals(
                    intArrayOf(0, 1, 2),
                    active.extras.getIntArray(Notification.EXTRA_COMPACT_ACTIONS),
                )
                val paused = device.playbackCard(context, original, null, true)
                assertEquals(0, paused.flags and Notification.FLAG_ONGOING_EVENT)
                assertFalse(
                    paused.extras.getBoolean(NotificationCompat.EXTRA_REQUEST_PROMOTED_ONGOING)
                )
                assertFalse(paused.extras.containsKey("android.ongoingActivityNoti.style"))
                if (Build.VERSION.SDK_INT >= 36) {
                    assertEquals("收听中", active.shortCriticalText)
                    assertNull(paused.shortCriticalText)
                }
            }
            assertEquals("media3_group_key", original.group)
        }
    }

    @Test
    fun favoriteIsAnAdditionalActionAndOldCardCommandsExpire() {
        val track = TrackHeart(FavoriteEdits(), "book", "version", "first", false)
        val empty = NotificationHeart(track)
        val filled = NotificationHeart(track.copy(saved = true))
        assertNotEquals(empty.command, filled.command)
        assertNotEquals(empty.command, NotificationHeart(track.copy(track = "next")).command)
        assertEquals(CommandButton.ICON_HEART_UNFILLED, empty.button.icon)
        assertEquals(CommandButton.ICON_HEART_FILLED, filled.button.icon)
        assertEquals("收藏音频", empty.button.displayName)
        assertEquals("取消收藏音频", filled.button.displayName)
        for (heart in listOf(empty, filled)) {
            val source =
                Notification.Builder.recoverBuilder(context, card(true))
                    .addAction(
                        Notification.Action.Builder(icon, heart.button.displayName, open).build()
                    )
                    .build()
            for (system in MediaSystem.entries) {
                val notification = system.playbackCard(context, source, "收听中", false)
                assertEquals(
                    listOf("上一章", "暂停", "下一章", heart.button.displayName),
                    notification.actions.map { it.title },
                )
                assertArrayEquals(
                    intArrayOf(0, 1, 2),
                    notification.extras.getIntArray(Notification.EXTRA_COMPACT_ACTIONS),
                )
            }
        }
    }

    @Test
    fun oneUiFieldsOnlyGoToSamsungAndRespectTheSystemVersion() {
        for (system in MediaSystem.entries) {
            val extras = system.playbackCard(context, card(true), "缓冲中", false).extras
            if (system == MediaSystem.ONE_UI && Build.VERSION.SDK_INT >= 35) {
                assertEquals(1, extras.getInt("android.ongoingActivityNoti.style"))
                assertEquals(
                    "缓冲中",
                    extras.getString("android.ongoingActivityNoti.chipExpandedText"),
                )
                assertEquals(
                    "雨后",
                    extras.getString("android.ongoingActivityNoti.nowbarPrimaryInfo"),
                )
                assertEquals(
                    "群岛来信",
                    extras.getString("android.ongoingActivityNoti.nowbarSecondaryInfo"),
                )
            } else
                assertFalse(extras.keySet().any { it.startsWith("android.ongoingActivityNoti.") })
        }
    }

    @Test
    fun liveUpdateRequestsRespectOptOutOnEveryDevice() {
        val key = NotificationCompat.EXTRA_REQUEST_PROMOTED_ONGOING
        for (system in MediaSystem.entries) {
            assertFalse(
                system.playbackCard(context, card(true), "收听中", false).extras.getBoolean(key)
            )
            val active = system.playbackCard(context, card(true), "收听中", true)
            if (Build.VERSION.SDK_INT < 36) assertFalse(active.extras.getBoolean(key))
            else if (system == MediaSystem.OPLUS || system == MediaSystem.MAGIC_OS)
                assertTrue(active.extras.getBoolean(key))
            else assertEquals(active.hasPromotableCharacteristics(), active.extras.getBoolean(key))
        }
    }
}
