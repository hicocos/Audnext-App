@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.audnext.reader

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.view.KeyEvent
import androidx.core.os.bundleOf
import androidx.media3.common.HeartRating
import androidx.media3.common.Player
import androidx.media3.common.StarRating
import androidx.media3.session.MediaButtonReceiver
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.audnext.reader.playback.ACTION_BOOKMARK
import com.audnext.reader.playback.ACTION_COMMAND
import com.audnext.reader.playback.ListeningService
import com.audnext.reader.playback.isPlaybackResume
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaControlsTest {
    @Test
    fun ratingRequestsWithoutACurrentTrackCannotWriteFavorites() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val token = SessionToken(context, ComponentName(context, ListeningService::class.java))
        val connection =
            MediaController.Builder(context, token)
                .setApplicationLooper(Looper.getMainLooper())
                .buildAsync()
        try {
            val controller = connection.get(10, TimeUnit.SECONDS)
            val results = mutableListOf<ListenableFuture<SessionResult>>()
            instrumentation.runOnMainSync {
                assertTrue(
                    controller.isSessionCommandAvailable(
                        SessionCommand.COMMAND_CODE_SESSION_SET_RATING
                    )
                )
                results += controller.setRating(HeartRating(true))
                results += controller.setRating("stale", HeartRating(false))
                results += controller.setRating(StarRating(5, 3f))
            }
            assertEquals(
                listOf(
                    SessionError.ERROR_INVALID_STATE,
                    SessionError.ERROR_INVALID_STATE,
                    SessionError.ERROR_NOT_SUPPORTED,
                ),
                results.map { it.get(10, TimeUnit.SECONDS).resultCode },
            )
        } finally {
            instrumentation.runOnMainSync { MediaController.releaseFuture(connection) }
        }
    }

    @Test
    fun mediaEntryPointsRequireTheSystemMediaControlPermission() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pm = context.packageManager
        val service = pm.getServiceInfo(ComponentName(context, ListeningService::class.java), 0)
        val receiver =
            pm.getReceiverInfo(ComponentName(context, MediaButtonReceiver::class.java), 0)
        assertTrue(service.exported)
        assertEquals(android.Manifest.permission.MEDIA_CONTENT_CONTROL, service.permission)
        assertEquals(service.permission, receiver.permission)
    }

    @Test
    fun onlyAnInitialPlayKeyCanStartColdPlayback() {
        fun key(code: Int, action: Int = KeyEvent.ACTION_DOWN, repeats: Int = 0) =
            Intent(Intent.ACTION_MEDIA_BUTTON)
                .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(0L, 0L, action, code, repeats))

        for (code in
            listOf(
                KeyEvent.KEYCODE_MEDIA_PLAY,
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                KeyEvent.KEYCODE_HEADSETHOOK,
            )) {
            assertTrue(key(code).isPlaybackResume())
            assertFalse(key(code, KeyEvent.ACTION_UP).isPlaybackResume())
            assertFalse(key(code, repeats = 1).isPlaybackResume())
        }
        assertFalse(key(KeyEvent.KEYCODE_MEDIA_PAUSE).isPlaybackResume())
        assertFalse(key(KeyEvent.KEYCODE_MEDIA_NEXT).isPlaybackResume())
        assertFalse(
            key(KeyEvent.KEYCODE_MEDIA_PLAY).setAction(Intent.ACTION_VIEW).isPlaybackResume()
        )
        assertFalse(Intent(Intent.ACTION_MEDIA_BUTTON).isPlaybackResume())
        assertFalse(
            Intent(Intent.ACTION_MEDIA_BUTTON)
                .putExtra(Intent.EXTRA_KEY_EVENT, "play")
                .isPlaybackResume()
        )
    }

    @Test
    fun notificationOmitsBookmarksWhileWidgetRetainsTheCommand() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val token = SessionToken(context, ComponentName(context, ListeningService::class.java))
        val bookmark = SessionCommand(ACTION_BOOKMARK, Bundle.EMPTY)

        fun connect(hints: Bundle) =
            MediaController.Builder(context, token)
                .setApplicationLooper(Looper.getMainLooper())
                .setConnectionHints(hints)
                .buildAsync()

        val widgetConnection = connect(Bundle.EMPTY)
        val notificationConnection =
            connect(bundleOf(MediaController.KEY_MEDIA_NOTIFICATION_CONTROLLER_FLAG to true))
        try {
            val widget = widgetConnection.get(10, TimeUnit.SECONDS)
            val notification = notificationConnection.get(10, TimeUnit.SECONDS)
            instrumentation.runOnMainSync {
                assertTrue(widget.isSessionCommandAvailable(bookmark))
                assertTrue(
                    widget.isSessionCommandAvailable(SessionCommand(ACTION_COMMAND, Bundle.EMPTY))
                )
                assertFalse(notification.isSessionCommandAvailable(bookmark))
                assertTrue(
                    notification.mediaButtonPreferences.none { it.sessionCommand == bookmark }
                )
                assertTrue(notification.isCommandAvailable(Player.COMMAND_PLAY_PAUSE))
                assertTrue(notification.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS))
                assertTrue(notification.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
                for (controller in listOf(widget, notification)) {
                    assertFalse(controller.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS))
                    assertFalse(controller.isCommandAvailable(Player.COMMAND_SET_REPEAT_MODE))
                    assertFalse(controller.isCommandAvailable(Player.COMMAND_SET_SHUFFLE_MODE))
                }
            }
        } finally {
            instrumentation.runOnMainSync {
                MediaController.releaseFuture(notificationConnection)
                MediaController.releaseFuture(widgetConnection)
            }
        }
    }
}
