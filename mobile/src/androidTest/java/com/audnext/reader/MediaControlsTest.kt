@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.audnext.reader

import android.content.ComponentName
import android.os.Bundle
import android.os.Looper
import androidx.core.os.bundleOf
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.audnext.reader.playback.ACTION_BOOKMARK
import com.audnext.reader.playback.ACTION_COMMAND
import com.audnext.reader.playback.ListeningService
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MediaControlsTest {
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
                assertTrue(widget.isSessionCommandAvailable(SessionCommand(ACTION_COMMAND, Bundle.EMPTY)))
                assertFalse(notification.isSessionCommandAvailable(bookmark))
                assertTrue(notification.mediaButtonPreferences.none { it.sessionCommand == bookmark })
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
