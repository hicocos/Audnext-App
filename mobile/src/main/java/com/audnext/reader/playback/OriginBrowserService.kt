package com.audnext.reader.playback

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.MediaDescription
import android.media.browse.MediaBrowser.MediaItem
import android.media.session.MediaSession
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import android.service.media.MediaBrowserService
import androidx.core.app.NotificationManagerCompat

/** A vendor application name by itself does not establish the caller's identity. */
internal fun Context.platformPlaybackAccess(uid: Int, name: String, verified: Boolean): Boolean {
    if (uid < 0) return false
    if (uid == Process.myUid() ||
        checkPermission(android.Manifest.permission.MEDIA_CONTENT_CONTROL, -1, uid) ==
            PackageManager.PERMISSION_GRANTED) return true
    return try {
        if (verified && name in NotificationManagerCompat.getEnabledListenerPackages(this)) true
        else if (name == OriginPlayer.PACKAGE) {
            val info = packageManager.getApplicationInfo(name, 0)
            info.uid == uid && info.flags and
                (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        } else false
    } catch (_: PackageManager.NameNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

/** In-process connection to the protected service. The external browser only gets its token. */
internal class PlaybackBinding(
    val token: MediaSession.Token,
    val queue: () -> OriginQueue?,
) : Binder() {
    companion object {
        const val ACTION = "com.audnext.reader.BIND_PLAYBACK"
    }
}

/**
 * Origin Player discovers its own action but connects using a framework MediaBrowser.
 * Check the framework-verified client before acquiring the session. Keep playback starts,
 * notification intents and the full Android Auto catalog on the protected service.
 */
class OriginBrowserService : MediaBrowserService() {
    private var bound = false
    private var playback: PlaybackBinding? = null
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val binding = binder as PlaybackBinding
            playback = binding
            setSessionToken(binding.token)
        }

        override fun onServiceDisconnected(name: ComponentName) {
            playback = null
        }
    }

    override fun onBind(intent: Intent): IBinder? =
        super.onBind(
            if (intent.action == OriginPlayer.SERVICE) Intent(SERVICE_INTERFACE)
            else intent
        )

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        stopSelfResult(startId)
        return START_NOT_STICKY
    }

    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?): BrowserRoot? {
        if (!platformPlaybackAccess(clientUid, clientPackageName, verified = true)) return null
        if (!bound) {
            val target = Intent(this, ListeningService::class.java).setAction(PlaybackBinding.ACTION)
            bound = bindService(target, connection, BIND_AUTO_CREATE)
        }
        return if (bound) BrowserRoot("root", null) else null
    }

    override fun onLoadChildren(parentId: String, result: Result<List<MediaItem>>) =
        onLoadChildren(parentId, result, Bundle.EMPTY)

    override fun onLoadChildren(parentId: String, result: Result<List<MediaItem>>, options: Bundle) {
        val queue = if (parentId == OriginPlayer.CURRENT) playback?.queue?.invoke() else null
        val page = queue?.page(options.getInt(OriginPlayer.PAGE), OriginPlayer.PAGE_SIZE)
        result.sendResult(page.orEmpty().map {
            val metadata = it.mediaMetadata
            val description = MediaDescription.Builder()
                .setMediaId(it.mediaId)
                .setTitle(metadata.title)
                .setSubtitle(metadata.subtitle)
                .setExtras(metadata.extras)
                .build()
            MediaItem(description, MediaItem.FLAG_PLAYABLE)
        })
    }

    override fun onDestroy() {
        if (bound) unbindService(connection)
        playback = null
        super.onDestroy()
    }
}
