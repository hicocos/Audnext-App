@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.audnext.reader.playback

import android.app.Notification
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import com.audnext.reader.R
import com.google.common.collect.ImmutableList

internal enum class MediaSystem {
    HYPER_OS,
    ORIGIN_OS,
    OPLUS,
    MAGIC_OS,
    HUAWEI,
    ONE_UI,
    ANDROID;

    companion object {
        fun current() = identify(Build.BRAND, Build.MANUFACTURER)

        fun identify(brand: String, manufacturer: String): MediaSystem {
            // A sub-brand can identify a different system from the parent manufacturer.
            for (name in listOf(brand, manufacturer)) {
                when (name.trim().lowercase()) {
                    "xiaomi",
                    "redmi",
                    "poco" -> return HYPER_OS
                    "vivo",
                    "iqoo" -> return ORIGIN_OS
                    "oplus",
                    "oppo",
                    "oneplus",
                    "realme" -> return OPLUS
                    "honor" -> return MAGIC_OS
                    "huawei" -> return HUAWEI
                    "samsung" -> return ONE_UI
                }
            }
            return ANDROID
        }
    }
}

internal fun playbackStatus(state: Int, requested: Boolean, suppressed: Boolean): String? =
    when {
        !requested || suppressed -> null
        state == Player.STATE_READY -> "收听中"
        state == Player.STATE_BUFFERING -> "缓冲中"
        else -> null
    }

/**
 * Keep Media3's action intents, session token and asynchronous cover loader on the same
 * notification.
 */
internal class PlaybackNotifications(
    private val context: Context,
    private val system: MediaSystem = MediaSystem.current(),
    private val media: MediaNotification.Provider =
        DefaultMediaNotificationProvider.Builder(context)
            .setChannelName(R.string.playback_channel)
            .build()
            .apply { setSmallIcon(R.drawable.ic_headphones_filled) },
) : MediaNotification.Provider by media {
    override fun createNotification(
        mediaSession: MediaSession,
        mediaButtonPreferences: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        onNotificationChangedCallback: MediaNotification.Provider.Callback,
    ): MediaNotification {
        val player = mediaSession.player
        val status =
            playbackStatus(
                player.playbackState,
                player.playWhenReady,
                player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE,
            )
        val canPromote =
            status != null &&
                Build.VERSION.SDK_INT >= 36 &&
                runCatching {
                        NotificationManagerCompat.from(context).canPostPromotedNotifications()
                    }
                    .getOrDefault(false)

        fun adapt(original: MediaNotification): MediaNotification =
            try {
                val adjusted =
                    system.playbackCard(context, original.notification, status, canPromote)
                MediaNotification(original.notificationId, adjusted)
            } catch (_: RuntimeException) {
                // A vendor builder may reject recovery. Foreground playback still needs a valid
                // notification.
                original
            }

        val initial =
            media.createNotification(mediaSession, mediaButtonPreferences, actionFactory) {
                onNotificationChangedCallback.onNotificationChanged(adapt(it))
            }
        return adapt(initial)
    }
}

internal fun MediaSystem.playbackCard(
    context: Context,
    source: Notification,
    status: String?,
    canPromote: Boolean,
): Notification {
    // HyperOS uses the media notification itself for audio. Keep MediaStyle and all three
    // compact controls, without Media3's synthetic notification group or a second live card.
    val builder =
        Notification.Builder.recoverBuilder(context, source.clone())
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setGroup(null)
            .setOngoing(status != null)
            .setOnlyAlertOnce(true)
    if (Build.VERSION.SDK_INT >= 36) builder.setShortCriticalText(status)
    val card = builder.build()
    if (status == null) return card

    if (this == MediaSystem.ONE_UI && Build.VERSION.SDK_INT >= 35) {
        val title = card.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val album = card.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        with(card.extras) {
            putInt("android.ongoingActivityNoti.style", 1)
            putString("android.ongoingActivityNoti.primaryInfo", title)
            putString("android.ongoingActivityNoti.secondaryInfo", album)
            putString("android.ongoingActivityNoti.nowbarPrimaryInfo", title)
            putString("android.ongoingActivityNoti.nowbarSecondaryInfo", album)
            putString("android.ongoingActivityNoti.chipExpandedText", status)
            putParcelable("android.ongoingActivityNoti.chipIcon", card.smallIcon)
        }
    }
    // AOSP currently excludes MediaStyle from Live Updates. Some OEMs also consume the
    // request on a media card. Never replace playback controls with a progress notification.
    if (
        Build.VERSION.SDK_INT >= 36 &&
            canPromote &&
            (this == MediaSystem.OPLUS ||
                this == MediaSystem.MAGIC_OS ||
                card.hasPromotableCharacteristics())
    ) {
        card.extras.putBoolean(NotificationCompat.EXTRA_REQUEST_PROMOTED_ONGOING, true)
    }
    return card
}
