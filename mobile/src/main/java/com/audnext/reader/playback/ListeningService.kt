@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.audnext.reader.playback

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import android.service.media.MediaBrowserService
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Rating
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.audnext.reader.MainActivity
import com.audnext.reader.R
import com.audnext.reader.data.Accounts
import com.audnext.reader.data.ReaderDao
import com.audnext.reader.data.ReadingLists
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.AndroidEntryPoint
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.*
import kotlinx.coroutines.guava.future

// Match Media3's resumption receiver. A cold service has no queue to pause or skip.
internal fun Intent.isPlaybackResume(): Boolean {
    if (action != Intent.ACTION_MEDIA_BUTTON) return false
    val key = IntentCompat.getParcelableExtra(this, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
        ?: return false
    if (key.action != KeyEvent.ACTION_DOWN || key.repeatCount != 0 || key.isCanceled) return false
    return when (key.keyCode) {
        KeyEvent.KEYCODE_MEDIA_PLAY,
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
        KeyEvent.KEYCODE_HEADSETHOOK -> true
        else -> false
    }
}

@AndroidEntryPoint
class ListeningService : MediaLibraryService() {
    @Inject lateinit var engine: PlayerEngine
    @Inject lateinit var accounts: Accounts
    @Inject lateinit var dao: ReaderDao
    @Inject lateinit var lists: ReadingLists
    private lateinit var mediaSession: MediaLibrarySession
    private lateinit var callback: Callback
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var resuming: Job? = null
    private val bookmark = SessionCommand(ACTION_BOOKMARK, Bundle.EMPTY)
    private val suppressionListener =
        object : Player.Listener {
            // Media3 refreshes on playWhenReady and state changes. Transient loss of audio
            // focus can leave both unchanged while the system suppresses playback.
            override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
                triggerNotificationUpdate()
            }
        }

    override fun onCreate() {
        super.onCreate()
        setMediaNotificationProvider(PlaybackNotifications(this))
        val intent = Intent(this, MainActivity::class.java).setAction(ACTION_OPEN_PLAYER)
        val launch =
            PendingIntent.getActivity(
                this,
                9,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        callback = Callback()
        mediaSession =
            MediaLibrarySession.Builder(this, BookControls(engine), callback)
                .setSessionActivity(launch)
                .build()
        engine.player.addListener(suppressionListener)
        serviceScope.launch { engine.observeHeart(callback::setHeart) }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession = mediaSession

    // Origin Player can discover the browser by its own action. Use the same session and
    // controller trust checks as a standard Android MediaBrowser connection.
    override fun onBind(intent: Intent?): IBinder? =
        super.onBind(
            if (intent?.action == OriginPlayer.SERVICE)
                Intent(intent).setAction(MediaBrowserService.SERVICE_INTERFACE)
            else intent
        )

    /**
     * A headset can wake a cold process. The gateway may take longer to open an audiobook than Android allows for
     * posting a foreground notification. Media3 takes over the same notification ID once the real audio source is
     * ready.
     */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == Intent.ACTION_MEDIA_BUTTON && engine.player.mediaItemCount == 0) {
            if (!intent.isPlaybackResume()) {
                if (resuming?.isActive != true && !isPlaybackOngoing) stopSelfResult(startId)
                return START_NOT_STICKY
            }
            val channel = DefaultMediaNotificationProvider.DEFAULT_CHANNEL_ID
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(
                    NotificationChannel(channel, getString(R.string.playback_channel), NotificationManager.IMPORTANCE_LOW)
                )
            val launch =
                PendingIntent.getActivity(
                    this,
                    9,
                    Intent(this, MainActivity::class.java).setAction(ACTION_OPEN_PLAYER),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            val preparing =
                NotificationCompat.Builder(this, channel)
                    .setSmallIcon(R.drawable.ic_headphones_filled)
                    .setContentTitle("Audnext")
                    .setContentText("正在准备续听…")
                    .setOnlyAlertOnce(true)
                    .setContentIntent(launch)
                    .setOngoing(true)
                    .build()
            try {
                ServiceCompat.startForeground(
                    this,
                    DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID,
                    preparing,
                    if (android.os.Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    else 0,
                )
            } catch (_: IllegalStateException) {
                stopSelf(startId)
                return START_NOT_STICKY
            }
            resuming?.cancel()
            resuming = serviceScope.launch {
                delay(30_000L)
                if (!isPlaybackOngoing) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf(startId)
                }
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        if (startInForegroundRequired) {
            resuming?.cancel()
            resuming = null
        }
        super.onUpdateNotification(session, startInForegroundRequired)
    }

    private inner class Callback : CarCatalog(accounts, dao, lists, engine::currentOriginQueue) {
        private val markButton =
            CommandButton.Builder(CommandButton.ICON_BOOKMARK_UNFILLED)
                .setDisplayName("添加书签")
                .setSessionCommand(bookmark)
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .build()

        private fun canBookmark(session: MediaSession, controller: MediaSession.ControllerInfo): Boolean {
            // Media3's notification controller shares our UID with the home-screen widget.
            if (session.isMediaNotificationController(controller)) return false
            return controller.uid == Process.myUid() ||
                controller.isTrusted &&
                    (session.isAutoCompanionController(controller) || session.isAutomotiveController(controller))
        }

        private val playerCommands =
            MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                .remove(Player.COMMAND_SET_SHUFFLE_MODE)
                .remove(Player.COMMAND_SET_REPEAT_MODE)
                .build()

        private var heart: NotificationHeart? = null

        fun setHeart(track: TrackHeart?) {
            if (track == heart?.track) return
            heart = track?.let(::NotificationHeart)
            // Some OEMs dispatch the platform card's custom action from their own
            // trusted controller instead of the Media3 notification controller.
            for (controller in mediaSession.connectedControllers) {
                if (!canFavorite(mediaSession, controller)) continue
                mediaSession.setAvailableCommands(controller, commands(mediaSession, controller), playerCommands)
                if (mediaSession.isMediaNotificationController(controller))
                    mediaSession.setMediaButtonPreferences(controller, listOfNotNull(heart?.button))
            }
        }

        // Media3 looks up the calling package before checking access. Android 11+
        // can hide it even for authorized system panels. Check the framework UID or
        // an OS-verified notification listener, never a self-reported package name.
        private fun platformControl(controller: MediaSession.ControllerInfo): Boolean {
            if (Build.VERSION.SDK_INT < 30 || controller.uid < 0 ||
                controller.controllerVersion != MediaSession.ControllerInfo.LEGACY_CONTROLLER_VERSION)
                return false
            val access = checkPermission(android.Manifest.permission.MEDIA_CONTENT_CONTROL, -1, controller.uid)
            if (access == PackageManager.PERMISSION_GRANTED) return true
            if (!controller.isPackageNameVerified) return false
            return try {
                controller.packageName in NotificationManagerCompat.getEnabledListenerPackages(this@ListeningService)
            } catch (_: SecurityException) {
                false
            }
        }

        private fun canFavorite(session: MediaSession, controller: MediaSession.ControllerInfo) =
            session.isMediaNotificationController(controller) || controller.isTrusted || platformControl(controller)

        private fun commands(session: MediaSession, controller: MediaSession.ControllerInfo) =
            (if (controller.uid == Process.myUid() || controller.isTrusted)
                MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
            else MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS).buildUpon()
                .apply {
                    if (controller.uid == Process.myUid()) add(SessionCommand(ACTION_COMMAND, Bundle.EMPTY))
                    if (canBookmark(session, controller)) add(bookmark)
                    if (canFavorite(session, controller)) heart?.let { add(it.command) }
                }.build()

        override fun onConnectAsync(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.ConnectionResult> {
            if (controller.uid != Process.myUid() && !controller.isTrusted && !platformControl(controller))
                return Futures.immediateFuture(MediaSession.ConnectionResult.reject())
            val buttons = when {
                session.isMediaNotificationController(controller) -> listOfNotNull(heart?.button)
                canBookmark(session, controller) -> listOf(markButton)
                else -> emptyList()
            }
            return Futures.immediateFuture(
                MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                    .setAvailableSessionCommands(commands(session, controller))
                    .setAvailablePlayerCommands(playerCommands)
                    .setMediaButtonPreferences(buttons)
                    .build()
            )
        }

        override fun onSetRating(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaId: String,
            rating: Rating,
        ) = rate(session, controller, mediaId, rating)

        override fun onSetRating(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            rating: Rating,
        ) = rate(session, controller, null, rating)

        private fun rate(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaId: String?,
            rating: Rating,
        ): ListenableFuture<SessionResult> {
            if (!canFavorite(session, controller) && controller.uid != Process.myUid())
                return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
            val saved = rating.requestedFavorite()
                ?: return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
            val current = heart
                ?: return Futures.immediateFuture(SessionResult(SessionError.ERROR_INVALID_STATE))
            return setFavorite(current, saved, mediaId)
        }

        private fun setFavorite(current: NotificationHeart, saved: Boolean, mediaId: String?) =
            serviceScope.future {
                val ok = current === heart && engine.setCurrentHeart(current.track, saved, mediaId)
                SessionResult(if (ok) SessionResult.RESULT_SUCCESS else SessionError.ERROR_INVALID_STATE)
            }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            val current = heart
            if (current != null && customCommand == current.command && canFavorite(session, controller))
                return setFavorite(current, !current.track.saved, null)
            if (customCommand == bookmark && canBookmark(session, controller)) {
                if (
                    controller.uid == Process.myUid() &&
                        args.containsKey("owner") &&
                        args.getString("owner") != accounts.current.value?.id
                )
                    return Futures.immediateFuture(SessionResult(SessionError.ERROR_INVALID_STATE))
                return serviceScope.future {
                    val ok = engine.saveCurrentBookmark()
                    SessionResult(if (ok) SessionResult.RESULT_SUCCESS else SessionError.ERROR_INVALID_STATE)
                }
            }
            if (controller.uid != Process.myUid() || customCommand.customAction != ACTION_COMMAND) {
                return super.onCustomCommand(session, controller, customCommand, args)
            }
            val owner = args.getString("owner")
            if (owner == null || owner != accounts.current.value?.id)
                return Futures.immediateFuture(SessionResult(SessionError.ERROR_INVALID_STATE))
            engine.command(args)
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        engine.player.removeListener(suppressionListener)
        callback.release()
        mediaSession.release()
        engine.release()
        super.onDestroy()
    }
}

// Media3 compares custom commands by action name only. Give each displayed state a new
// opaque action so an old System UI button cannot target a different track or login.
internal class NotificationHeart(val track: TrackHeart) {
    val command = SessionCommand("com.audnext.reader.TRACK_FAVORITE." + UUID.randomUUID(), Bundle.EMPTY)
    val button = CommandButton.Builder(
        if (track.saved) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED
    )
        .setDisplayName(if (track.saved) "取消收藏音频" else "收藏音频")
        .setSessionCommand(command)
        .setSlots(CommandButton.SLOT_OVERFLOW)
        .build()
}

/** Locked-screen controls use the same chapter and seek semantics as the full player. */
private class BookControls(private val engine: PlayerEngine) : ForwardingPlayer(engine.player) {
    private var pending: Pair<String, Long?>? = null

    private fun select(items: List<MediaItem>, index: Int, position: Long) {
        val item = items.getOrNull(index.coerceAtLeast(0)) ?: return
        pending = item.mediaId to position.takeIf { it > 0 }
    }

    override fun setMediaItem(mediaItem: MediaItem) = select(listOf(mediaItem), 0, 0)

    override fun setMediaItem(mediaItem: MediaItem, resetPosition: Boolean) = setMediaItem(mediaItem)

    override fun setMediaItem(mediaItem: MediaItem, startPositionMs: Long) =
        select(listOf(mediaItem), 0, startPositionMs)

    override fun setMediaItems(mediaItems: List<MediaItem>) = select(mediaItems, 0, 0)

    override fun setMediaItems(mediaItems: List<MediaItem>, resetPosition: Boolean) = setMediaItems(mediaItems)

    override fun setMediaItems(mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long) =
        select(mediaItems, startIndex, startPositionMs)

    override fun prepare() {
        if (pending == null && engine.player.mediaItemCount > 0) super.prepare()
    }

    override fun play() {
        val next = pending
        pending = null
        if (next == null) engine.play()
        else if (OriginPlayer.isItem(next.first)) engine.playOriginItem(next.first)
        else {
            val target = next.first.substringAfter('|', "")
            if (target.isNotBlank())
                engine.playById(
                    next.first.substringBefore('|'),
                    target.substringAfter('/'),
                    next.second,
                    target.substringBefore('/', "").ifBlank { null },
                )
        }
    }

    override fun pause() = engine.pause()

    override fun stop() {
        pending = null
        engine.stop()
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) = if (playWhenReady) play() else pause()

    override fun seekTo(positionMs: Long) = engine.seekResource(positionMs)

    override fun seekTo(mediaItemIndex: Int, positionMs: Long) = engine.seekResource(positionMs)

    override fun getSeekBackIncrement() = engine.jumpSeconds * 1000L

    override fun getSeekForwardIncrement() = engine.jumpSeconds * 1000L

    override fun seekForward() = engine.jump(engine.jumpSeconds)

    override fun seekBack() = engine.jump(-engine.jumpSeconds)

    override fun seekToPrevious() = engine.chapter(false)

    override fun seekToPreviousMediaItem() = engine.chapter(false)

    override fun seekToNext() = engine.chapter(true)

    override fun seekToNextMediaItem() = engine.chapter(true)

    override fun setPlaybackSpeed(speed: Float) = engine.setSpeed(speed)

    override fun getAvailableCommands(): Player.Commands =
        super.getAvailableCommands()
            .buildUpon()
            .add(Player.COMMAND_SEEK_TO_NEXT)
            .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            .add(Player.COMMAND_SEEK_TO_PREVIOUS)
            .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            .build()

    override fun isCommandAvailable(command: Int): Boolean = availableCommands.contains(command)
}
