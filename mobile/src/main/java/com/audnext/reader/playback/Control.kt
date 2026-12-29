package com.audnext.reader.playback

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import androidx.core.os.bundleOf
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.audnext.reader.data.explain
import com.audnext.reader.domain.Book
import com.audnext.reader.domain.FavoriteOrder
import com.audnext.reader.domain.Page
import com.audnext.reader.domain.Timeline
import com.audnext.reader.domain.TrackFavorite
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class PlayState(
    val owner: String = "",
    val book: Book? = null,
    val coverBytes: ByteArray? = null,
    val openingId: String? = null,
    val favorites: FavoriteOrder? = null,
    val favoriteSleepStop: Int? = null,
    val positionMs: Long = 0,
    val playing: Boolean = false,
    val playRequested: Boolean = false,
    val speed: Float = 1f,
    val source: String = "",
    val preparing: String? = null,
    val error: String? = null,
    val finished: Boolean = false,
    val sleepUntil: Long? = null,
    val sleepRemaining: Long? = null,
    val sleepAtMs: Long? = null,
    val sleepChapterLabel: String? = null,
    val finishTimerChapter: Boolean = false,
    val sleepStart: com.audnext.reader.domain.BedtimePoint? = null,
    val canSync: Boolean = true,
    val loop: com.audnext.reader.domain.ListeningLoop? = null,
) {
    val timeline: Timeline?
        get() = book?.timeline

    val itemId: String?
        get() = openingId ?: book?.itemId

    val chapterTitle: String
        get() = favorites?.current?.title ?: timeline?.chapter(positionMs)?.title.orEmpty()

    val sleepLabel: String?
        get() =
            when {
                sleepUntil != null -> if (finishTimerChapter) "到时播完本章" else "定时"
                favoriteSleepStop != null -> "播完第 ${favoriteSleepStop + 1} 条收藏后暂停"
                sleepAtMs != null -> sleepChapterLabel
                else -> null
            }

    val remainingSeconds: Long?
        get() = sleepUntil?.let {
            sleepRemaining ?: ((it - SystemClock.elapsedRealtime()).coerceAtLeast(0) + 999) / 1000
        }
}

@Singleton
class PlaybackHub @Inject constructor() {
    internal val mutable = MutableStateFlow(PlayState())
    internal val audioFavorites = PlaybackFavorites()
    // UI and service share the same process. Keep the visible snapshot here
    // only while its account-scoped media command is in flight.
    internal val favoritePages = ConcurrentHashMap<String, Page<TrackFavorite>>()
    internal val levels = OutputLevels()
    val state = mutable.asStateFlow()
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
}

const val ACTION_OPEN_PLAYER = "com.audnext.reader.PLAYER"
internal const val ACTION_BOOKMARK = "com.audnext.reader.MARK"
internal const val ACTION_COMMAND = "com.audnext.reader.CONTROL"

/** App-side controller. Only compact command arguments cross the media session boundary. */
class Controls
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    val hub: PlaybackHub,
    private val accounts: com.audnext.reader.data.Accounts,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var controller: MediaController? = null
    private val mutex = Mutex()
    val state
        get() = hub.state

    private suspend fun connect(): MediaController = mutex.withLock {
        controller?.takeIf { it.isConnected }
            ?: MediaController.Builder(
                    context,
                    SessionToken(context, ComponentName(context, ListeningService::class.java)),
                )
                .buildAsync()
                .await()
                .also { controller = it }
    }

    private fun send(
        action: String,
        vararg args: Pair<String, Any?>,
        visible: Page<TrackFavorite>? = null,
    ) {
        val origin = accounts.current.value ?: return
        scope.launch {
            try {
                val bundle = bundleOf("action" to action, "owner" to origin.id, *args)
                val session = connect()
                if (origin !== accounts.current.value) return@launch
                val ticket = visible?.let {
                    UUID.randomUUID().toString().also { id ->
                        hub.favoritePages[id] = it
                        bundle.putString("favoritePage", id)
                    }
                }
                try {
                    session
                        .sendCustomCommand(SessionCommand(ACTION_COMMAND, Bundle.EMPTY), bundle)
                        .await()
                } finally {
                    if (ticket != null) hub.favoritePages.remove(ticket)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                hub.messages.tryEmit("播放器连接失败，${e.explain()}")
            }
        }
    }

    fun open(
        item: String,
        at: Long? = null,
        offline: Boolean? = null,
        collection: String? = null,
        version: String? = null,
        chapter: Boolean = false,
    ) {
        send(
            "open",
            "item" to item,
            "at" to (at ?: -1L),
            "source" to
                when (offline) {
                    true -> "local"
                    false -> "remote"
                    null -> "auto"
                },
            "collection" to collection,
            "version" to version,
            "chapter" to chapter,
        )
    }

    fun playFavorites(albumId: String?, trackId: String?, visible: Page<TrackFavorite>? = null) =
        send("favorites", "album" to albumId, "track" to trackId, visible = visible)

    fun playListTrack(id: String, key: String) = send("listTrack", "collection" to id, "key" to key)

    fun selectFavorite(index: Int) = send("selectFavorite", "index" to index)

    fun refreshPaused() {
        val current = state.value
        if (
            current.book != null &&
                !current.playRequested &&
                !current.finished &&
                current.error == null
        )
            send("refreshPaused")
    }

    fun toggle() = send("toggle")

    fun resume(item: String) = send("resume", "item" to item)

    fun seek(ms: Long, play: Boolean = false) = send("seek", "at" to ms, "play" to play)

    fun jump(seconds: Int) = send("jump", "seconds" to seconds)

    fun loop(item: String, from: Long, to: Long, count: Int) =
        send("loop", "item" to item, "from" to from, "to" to to, "count" to count)

    fun clearLoop() = send("clearLoop")

    fun chapter(next: Boolean) = send("chapter", "next" to next)

    fun speed(value: Float) = send("speed", "value" to value)

    fun timer(minutes: Int = 0, chapters: Int = 0) =
        send("timer", "minutes" to minutes, "chapters" to chapters)

    fun extendTimer(minutes: Int) = send("extendTimer", "minutes" to minutes)

    fun stop() = send("stop")

    fun source(mode: String) = send("source", "mode" to mode)

    fun switchToDownload(id: String) = send("downloaded", "item" to id)

    suspend fun stopAndWait() {
        if (state.value.itemId == null) return
        stop()
        withTimeoutOrNull(8500L) { state.first { it.itemId == null } }
    }

    fun release() {
        scope.cancel()
        controller?.release()
        controller = null
    }
}
