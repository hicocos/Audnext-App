@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.audnext.reader.playback

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.HeartRating
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import com.audnext.reader.artwork.MediaCover
import com.audnext.reader.artwork.coverBytes
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import com.audnext.reader.download.Downloads
import com.audnext.reader.download.OfflineCopy
import com.audnext.reader.sync.Queue
import com.audnext.reader.sync.SyncEngine
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

private data class OpenRequest(
    val item: String,
    val at: Long? = null,
    val source: String = "auto",
    val collection: String? = null,
    val version: String? = null,
    val mode: PlaybackMode? = null,
    val chapter: Boolean = false,
    val favorites: FavoriteOrder? = null,
)

private class ActiveBook(
    val connection: Connection,
    val book: Book,
    val journal: ProgressRecorder,
    var local: OfflineCopy?,
    var session: Session?,
    var description: Playback?,
    var position: Long,
    var favorite: FavoriteAudio? = null,
) {

    val layout = requireNotNull(book.timeline)
    val mediaId = "${connection.id}|${book.itemId}"
    var origin: Long = 0
    var limit: Long = 0
    var loaded = false
    var prefetch: Job? = null
    var licenseObserver: Job? = null
    var queued: PlaybackWindow? = null
    var targetAdvanced = false
    var decoderFallback: String? = null
    var prefetchAttempted = false
    var metadataIndex = -2
    var artwork: ByteArray? = null
    var artworkJob: Job? = null
    var retryCount = 0
    var recoveryPending = false
    var pausedAtBoundary = false
    var stableSince = 0L
    var lastSection = -1
    var renewAt = 0L
    var renewing = false

    fun now(player: Player): Long {
        val at = if (loaded) (origin + player.currentPosition).coerceIn(origin, limit) else position
        return favorite?.clamp(at) ?: at
    }
}

/**
 * One instance per MediaSessionService. All playback and user intent mutations use the main looper.
 */
class PlayerEngine
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val accounts: Accounts,
    private val dao: ReaderDao,
    private val sessions: SessionApi,
    private val downloads: Downloads,
    private val lists: ReadingLists,
    private val queue: Queue,
    private val sync: SyncEngine,
    private val bookmarks: com.audnext.reader.sync.BookmarkStore,
    private val settings: Settings,
    private val skips: SkipStore,
    private val hub: PlaybackHub,
) : Player.Listener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val output = hub.mutable
    private var active: ActiveBook? = null
    private val originPlayer = MediaSystem.current() == MediaSystem.ORIGIN_OS
    private var originQueue: OriginQueue? = null
    private var lastOpen: OpenRequest? = null
    private var pendingFavorites: Pair<String?, String?>? = null
    private var pendingList: Pair<String, String>? = null
    private var change: Job? = null
    private var wants = false
    private var preferences = Preferences()
    private var pausedSince = 0L
    private var rewindOnResume = false
    private val renderers = SoundRenderersFactory(context, hub.levels)
    val player: ExoPlayer =
        ExoPlayer.Builder(context, renderers)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
            .also {
                it.trackSelectionParameters =
                    it.trackSelectionParameters
                        .buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                        .build()
                it.addListener(this)
            }

    init {
        scope.launch { hub.audioFavorites.observe(accounts, hub.state) }
        scope.launch {
            accounts.current.collectLatest { connection ->
                if (output.value.owner.isNotEmpty() && output.value.owner != connection?.id) stop()
                if (connection != null) {
                    settings.forUser(connection.id).collect { prefs ->
                        if (prefs.skip != preferences.skip) active?.let(::cancelNext)
                        if (prefs.finishTimerChapter != preferences.finishTimerChapter) {
                            output.update { it.copy(finishTimerChapter = prefs.finishTimerChapter) }
                            active?.let { updateSleepGain(it.now(player)) }
                        }
                        applyPreferences(prefs)
                        active?.let {
                            val target = prefs.speedFor(it.book.itemId)
                            if (player.playbackParameters.speed != target) applySpeed(target)
                        }
                    }
                }
            }
        }
        scope.launch {
            accounts.current.collectLatest { connection ->
                if (connection == null) return@collectLatest
                connection.network.drop(1).collectLatest changed@{ network ->
                    if (network == null) return@changed
                    delay(650)
                    val item = active ?: return@changed
                    launch { attempt { skips.refresh(item.connection, item.book.itemId) } }
                    val copy = item.local ?: return@changed
                    val result = attempt { downloads.checkPermission(item.connection, copy) }
                    if (active !== item) return@changed
                    result
                        .onSuccess { item.local = copy.copy(row = it) }
                        .onFailure { error ->
                            if (error is ApiFailure && error.status in listOf(401, 403, 404))
                                fail("此书的下载资格已变更，离线播放已停止")
                        }
                }
            }
        }
        scope.launch {
            while (isActive) {
                delay(if (player.isPlaying) 250 else 700)
                tick()
            }
        }
    }

    private fun applyPreferences(prefs: Preferences) {
        if (prefs.continueDuringInterruptions != preferences.continueDuringInterruptions) {
            // Let other apps hold audio focus without overriding a pause or a headset disconnect.
            player.setAudioAttributes(player.audioAttributes, !prefs.continueDuringInterruptions)
        }
        preferences = prefs
        renderers.effect = prefs.soundEffect
        if (player.skipSilenceEnabled != prefs.skipSilence)
            player.skipSilenceEnabled = prefs.skipSilence
    }

    fun playById(owner: String, id: String, at: Long? = null, collection: String? = null) {
        if (accounts.current.value?.id != owner) return
        if (collection != null && !isBookListId(collection)) return
        if (collection != null && '/' in id) {
            startListTrack(collection, id)
            return
        }
        val book = active
        if (
            book?.book?.itemId == id &&
                book.favorite == null &&
                book.connection === accounts.current.value
        ) {
            if (collection != null) {
                lastOpen = lastOpen?.copy(collection = collection)
                rememberOrder(book)
            }
            if (at == null) play() else seek(at, true)
            return
        }
        open(OpenRequest(id, at, collection = collection))
    }

    internal suspend fun observeHeart(update: (TrackHeart?) -> Unit) {
        hub.audioFavorites.state.collectLatest { album ->
            if (album == null) {
                refreshTrackRatings()
                update(null)
                return@collectLatest
            }
            combine(output, album.edits.state) { state, edits ->
                val connection = accounts.current.value
                if (connection?.trackEdits !== album.edits || !connection.rules.value.trackFavorites ||
                    state.favoriteAlbum(connection.id) != album.album || state.error != null) null
                else album.heart(state.positionMs, edits)
            }.distinctUntilChanged().collect { track ->
                refreshTrackRatings()
                update(track)
            }
        }
    }

    private fun ActiveBook.favoriteAlbum(): FavoriteAlbum? {
        if (connection !== accounts.current.value || !connection.rules.value.trackFavorites ||
            connection.network.value == null || output.value.error != null) return null
        return output.value.favoriteAlbum(connection.id)?.takeIf {
            it.item == book.itemId && it.timeline.mediaVersionId == layout.mediaVersionId
        }
    }

    private fun ActiveBook.trackRating(at: Long): HeartRating? {
        val album = favoriteAlbum() ?: return null
        val reading = hub.audioFavorites.state.value
        if (reading == null || reading.edits !== connection.trackEdits || reading.album != album ||
            reading.busy) return HeartRating()
        return reading.heart(at, reading.edits.state.value)?.let { HeartRating(it.saved) }
    }

    private fun refreshTrackRatings() {
        val item = active?.takeIf { it.loaded } ?: return
        player.updateBookRatings(
            item.mediaId,
            item.trackRating(item.now(player)),
            item.queued?.let { item.trackRating(it.origin) },
        )
    }

    internal suspend fun rateCurrentHeart(saved: Boolean, mediaId: String?): Boolean {
        val item = active?.takeIf { it.loaded } ?: return false
        val id = player.currentMediaItem?.mediaId ?: return false
        if (mediaId != null && mediaId != id) return false
        val album = item.favoriteAlbum() ?: return false
        val expected = hub.audioFavorites.state.heartForRating(
            album, item.connection.trackEdits, item.now(player)
        ) ?: return false
        return active === item && player.currentMediaItem?.mediaId == id && setCurrentHeart(expected, saved)
    }

    internal suspend fun setCurrentHeart(expected: TrackHeart, saved: Boolean): Boolean {
        val item = active?.takeIf { it.loaded && it.connection === accounts.current.value } ?: return false
        val connection = item.connection
        val reading = hub.audioFavorites.state.value ?: return false
        if (reading.edits !== connection.trackEdits || reading.album != item.favoriteAlbum() ||
            item.book.itemId != expected.item ||
            item.layout.mediaVersionId != expected.version ||
            reading.heart(item.now(player), reading.edits.state.value) != expected) return false
        if (expected.saved == saved) return true
        return attempt {
            connection.toggleTrackFavorite(expected.item, expected.track, expected.saved)
        }.onFailure {
            if (accounts.current.value === connection) {
                hub.messages.tryEmit(it.explain())
                if (it is ApiFailure && it.status in listOf(403, 404, 409)) hub.audioFavorites.reload()
            }
        }.getOrDefault(false)
    }

    suspend fun saveCurrentBookmark(): Boolean {
        val item =
            active?.takeIf { it.connection === accounts.current.value && it.loaded } ?: return false
        val at = item.now(player)
        return attempt {
            bookmarks.add(item.connection.id, item.book, at)
            sync.sendSoon(item.connection)
            hub.messages.tryEmit("已在 ${clock(at)} 添加书签")
        }
            .onFailure { hub.messages.tryEmit(it.explain()) }
            .isSuccess
    }

    fun command(args: Bundle) {
        val start =
            args.getString("start")?.let { ticket ->
                hub.starting.value?.takeIf { it.accepts(accounts.current.value?.id, ticket) }
                    ?: return
            }
        when (args.getString("action")) {
            "listTrack" -> {
                val id = args.getString("collection")?.takeIf(::isBookListId) ?: return
                startListTrack(id, args.getString("key") ?: return, start?.state?.preview)
            }
            "favorites" ->
                startFavorites(
                    args.getString("album"),
                    args.getString("track"),
                    start?.visible,
                    start?.state?.preview,
                )
            "selectFavorite" -> selectFavorite(args.getInt("index", -1))
            "open" -> {
                val item = args.getString("item") ?: return
                val at = args.getLong("at", -1L).takeIf { it >= 0 }
                val request =
                    OpenRequest(
                        item,
                        at,
                        args.getString("source") ?: "auto",
                        args.getString("collection")?.takeIf(::isBookListId),
                        args.getString("version"),
                        chapter = args.getBoolean("chapter"),
                    )
                val current = active
                if (
                    current?.book?.itemId == item &&
                        current.favorite == null &&
                        request.source == "auto" &&
                        current.connection === accounts.current.value &&
                        output.value.error == null &&
                        (request.version == null ||
                            request.version == current.layout.mediaVersionId)
                ) {
                    lastOpen = request.copy(collection = request.collection ?: lastOpen?.collection)
                    rememberOrder(current)
                    if (at != null) seek(if (request.chapter) autoIntro(current, at) else at, true)
                    else play()
                } else open(request, preview = start?.state?.preview)
            }
            "refreshPaused" -> refreshPaused()
            "resume" -> if (!wants && output.value.itemId == args.getString("item")) play()
            "toggle" -> if (wants) pause() else play()
            "jump" -> jump(args.getInt("seconds"))
            "chapter" -> chapter(args.getBoolean("next"))
            "seek" -> {
                val at = args.getLong("at")
                if (output.value.favorites?.current?.contains(at) == false)
                    hub.messages.tryEmit("选集连播时只能跳转到当前音频内的位置")
                else seek(at, args.getBoolean("play"))
            }
            "loop" ->
                if (output.value.itemId == args.getString("item")) {
                    repeatSegment(
                        ListeningLoop(
                            args.getLong("from"),
                            args.getLong("to"),
                            args.getInt("count"),
                        )
                    )
                }
            "clearLoop" -> output.update { it.copy(loop = null) }
            "extendTimer" -> extendTimer(args.getInt("minutes"))
            "stop" -> stop()
            "downloaded" -> {
                val item = active ?: return
                val prior = lastOpen ?: return
                if (
                    item.book.itemId != args.getString("item") ||
                        item.connection !== accounts.current.value
                )
                    return
                if (item.local != null && output.value.error == null) return
                val target =
                    prior.copy(
                        at = item.now(player),
                        source = "local",
                        mode = null,
                        version = item.layout.mediaVersionId,
                    )
                open(target, keepClock = true)
            }
            "source" -> {
                if (accounts.current.value == null) return
                val mode = PlaybackMode.from(args.getString("mode").orEmpty())
                val book = active
                val prior = lastOpen ?: return
                val at = book?.now(player) ?: prior.at
                val owner = output.value.owner
                scope.launch { settings.set(owner) { it.copy(playbackMode = mode.key) } }
                open(
                    prior.copy(
                        at = at,
                        source = "remote",
                        mode = mode,
                        version = book?.layout?.mediaVersionId ?: prior.version,
                    ),
                    keepClock = true,
                )
            }
            "timer" -> timer(args.getInt("minutes"), args.getInt("chapters"))
            "speed" -> setSpeed(args.getFloat("value"))
        }
    }

    private fun transition(block: suspend CoroutineScope.() -> Unit) {
        val before = change
        before?.cancel()
        change =
            scope
                .launch(start = CoroutineStart.LAZY) {
                    // A third selection must still wait for the first session's cleanup when it
                    // supersedes the second selection while that one is waiting.
                    if (before?.isCompleted == false) withContext(NonCancellable) { before.join() }
                    ensureActive()
                    try {
                        block()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        fail(e.explain())
                    }
                }
                .also { it.start() }
    }

    private fun startListTrack(id: String, key: String, preview: PlayerPreview? = null) {
        val connection = accounts.current.value ?: return
        pendingFavorites = null
        pendingList = id to key
        lastOpen = null
        wants = true
        output.value =
            PlayState(
                owner = connection.id,
                openingId = preview?.book?.itemId,
                preview = preview,
                preparing = "正在读取书单",
                playRequested = true,
            )
        transition {
            val old = active
            if (old != null) retire(old, old.now(player))
            val order = lists.load(connection, id).content.audioRun(key)
                ?: error("单集已移除或暂不可播放，请刷新书单")
            currentCoroutineContext().ensureActive()
            if (connection === accounts.current.value) playAudio(connection, order)
        }
    }

    private suspend fun advanceList(connection: Connection, id: String, key: String): Boolean {
        val list = lists.load(connection, id).content
        val next = list.nextEntry(key) ?: return false
        currentCoroutineContext().ensureActive()
        if (connection !== accounts.current.value || !wants) return false
        if (next.track == null)
            open(
                OpenRequest(next.itemId, collection = id),
                keepClock = true,
                preview = PlayerPreview(next.book()),
            )
        else playAudio(connection, list.audioRun(next.listKey) ?: return false)
        return true
    }

    private fun startFavorites(
        albumId: String?,
        trackId: String?,
        visible: Page<TrackFavorite>? = null,
        preview: PlayerPreview? = null,
    ) {
        val connection = accounts.current.value ?: return
        pendingFavorites = albumId to trackId
        pendingList = null
        lastOpen = null
        wants = true
        output.value =
            PlayState(
                owner = connection.id,
                openingId = preview?.book?.itemId,
                preview = preview,
                preparing = "正在读取收藏音频",
                playRequested = true,
            )
        transition {
            val old = active
            if (old != null) retire(old, old.now(player))
            currentCoroutineContext().ensureActive()
            val order =
                loadFavoriteOrder(albumId, trackId, visible) { cursor ->
                    connection.reader.trackFavorites(cursor, albumId, limit = 100)
                }
            switchFavorite(connection, order, 1, exact = trackId != null)
        }
    }

    private fun selectFavorite(index: Int) {
        val order = output.value.favorites ?: return
        if (index !in order.entries.indices && !(order.hasMore && index == order.entries.size)) {
            hub.messages.tryEmit("已经是最后一条音频")
            return
        }
        val connection = accounts.current.value ?: return
        if (connection.id != output.value.owner) return
        wants = true
        transition {
            active?.let { freeze(it) }
            switchFavorite(
                connection,
                order.copy(index = index),
                if (index < order.index) -1 else 1,
            )
        }
    }

    // The list is a snapshot, but membership and media version are checked again
    // before every selection. The currently playing file can finish after removal.
    private suspend fun switchFavorite(
        connection: Connection,
        order: FavoriteOrder,
        direction: Int,
        exact: Boolean = false,
    ) {
        output.update { it.copy(preparing = "正在切换音频", playing = false, playRequested = wants) }
        if (order.list != null) {
            val snapshot = lists.load(connection, order.list.id).content
            val selected = snapshot.audioRun(order.list.keys[order.index]) ?: error("书单已变化，请重新打开")
            if (connection === accounts.current.value) playAudio(connection, selected)
            return
        }
        var current = order
        var selected: FavoriteOrder?
        do {
            selected = current.resolveFavorite(direction, exact) { itemId ->
                if (connection !== accounts.current.value) throw CancellationException()
                try {
                    connection.reader.favoriteTracks(itemId)
                } catch (failure: ApiFailure) {
                    if (failure.status !in listOf(403, 404, 410)) throw failure
                    null
                }
            }
            if (selected != null || direction < 0 || exact || !current.hasMore) break
            val next = current.entries.size
            current = current.extendFavorites { cursor ->
                if (connection !== accounts.current.value) throw CancellationException()
                connection.reader.trackFavorites(cursor, current.albumId, limit = 100)
            }.copy(index = next)
        } while (next < current.entries.size)
        if (connection !== accounts.current.value) return
        if (selected == null) {
            if (exact) error("这条音频已移除或暂不可播放")
            if (output.value.favorites == null) error("没有可播放的收藏音频")
            finishFavorites()
            return
        }
        playAudio(connection, selected)
    }

    private suspend fun playAudio(connection: Connection, selected: FavoriteOrder) {
        val index = selected.index
        val audio = selected.current
        val request =
            OpenRequest(
                audio.itemId,
                audio.track.offsetMs,
                version = audio.version,
                chapter = true,
                favorites = selected,
            )
        val item = active
        val stop = selected.remainingStop(output.value.favoriteSleepStop)
        if (
            item != null &&
                item.connection === connection &&
                item.book.itemId == audio.itemId &&
                audio.matches(item.layout) &&
                (item.session != null || item.local != null)
        ) {
            // An in-album jump stays in the same progress branch.
            lastOpen = request
            item.favorite = audio
            updateOriginQueue(item, selected)
            val destination = autoIntro(item, audio.track.offsetMs)
            item.position = destination
            item.journal.seek(destination)
            output.update {
                it.copy(
                    favorites = selected,
                    favoriteSleepStop = stop,
                    sleepAtMs = audio.endMs.takeIf { stop == index },
                    sleepChapterLabel = it.sleepChapterLabel.takeIf { stop != null },
                    loop = null,
                    positionMs = destination,
                    finished = false,
                )
            }
            load(item, destination)
        } else open(request, keepClock = true)
    }

    private suspend fun finishFavorites() {
        wants = false
        active?.let { retire(it, it.now(player)) }
        currentCoroutineContext().ensureActive()
        output.update {
            it.copy(
                finished = true,
                playing = false,
                playRequested = false,
                preparing = null,
                sleepAtMs = null,
                sleepUntil = null,
                sleepChapterLabel = null,
                sleepStart = null,
                sleepRemaining = null,
                favoriteSleepStop = null,
                loop = null,
            )
        }
    }

    private fun endFavorite(item: ActiveBook, at: Long) {
        val order = output.value.favorites ?: return
        val audio = order.current
        // Never synchronize an unstarred track's zero as the end of this one.
        freeze(item, audio.clamp(at))
        val last = audio.endMs - 1
        if (item.position != last) item.journal.seek(last)
        item.position = last
        output.update { it.copy(positionMs = last, playing = false) }
        if (timerReached(item, audio.endMs)) {
            item.pausedAtBoundary = true
            return
        }
        transition {
            val list = order.list
            if (list != null) {
                if (!preferences.automaticNext || !wants ||
                    !advanceList(item.connection, list.id, list.keys[order.index])) finishFavorites()
            } else if (order.atEnd) finishFavorites()
            else switchFavorite(item.connection, order.copy(index = order.index + 1), 1)
        }
    }

    private fun open(
        request: OpenRequest,
        keepClock: Boolean = false,
        preview: PlayerPreview? = null,
    ) {
        val connection = accounts.current.value ?: return
        pendingFavorites = null
        pendingList = null
        val prior = output.value.takeIf { it.owner == connection.id && it.itemId == request.item }
        val hint =
            preview
                ?: prior?.book?.let { PlayerPreview(it, request.at ?: prior.positionMs) }
                ?: prior?.preview
        val savedTimer =
            output.value.takeIf {
                it.owner == connection.id &&
                    (keepClock || (it.sleepUntil ?: 0L) > SystemClock.elapsedRealtime())
            }
        val sameTitle = keepClock && savedTimer?.itemId == request.item
        val favorites = request.favorites
        val sleepStop = favorites?.remainingStop(savedTimer?.favoriteSleepStop)
        lastOpen = request
        val resume =
            if (favorites != null) wants
            else !sameTitle || savedTimer?.error != null || wants || savedTimer?.finished == true
        wants = resume
        rewindOnResume = false
        pausedSince = if (resume) 0 else SystemClock.elapsedRealtime()
        // Publish the new selection before waiting for a cancelled session to finish closing.
        output.value =
            PlayState(
                owner = connection.id,
                openingId = request.item,
                preview = hint?.matching(request.item, request.version),
                positionMs = request.at ?: 0L,
                favorites = favorites,
                favoriteSleepStop = sleepStop,
                playRequested = wants,
                preparing = "正在准备",
                speed = preferences.speedFor(request.item),
                sleepUntil = savedTimer?.sleepUntil,
                sleepChapterLabel =
                    savedTimer?.sleepChapterLabel?.takeIf {
                        if (favorites == null) sameTitle else sleepStop != null
                    },
                finishTimerChapter = preferences.finishTimerChapter,
                sleepStart = savedTimer?.sleepStart,
                sleepAtMs =
                    if (favorites == null) savedTimer?.sleepAtMs?.takeIf { sameTitle }
                    else favorites.current.endMs.takeIf { sleepStop == favorites.index },
                loop = savedTimer?.loop?.takeIf { sameTitle },
            )
        transition {
            val previous = active
            val stoppingAt = previous?.now(player)
            // Read the optional rules alongside the book or download, then apply them before
            // calculating the start position. Closing the old session still precedes creation.
            val rules = launch {
                if (connection.network.value != null)
                    withTimeoutOrNull(1500L) { attempt { skips.refresh(connection, request.item) } }
            }
            if (previous != null)
                retire(
                    previous,
                    requireNotNull(stoppingAt),
                    switchingFavorite = favorites != null && previous.favorite != null,
                )
            currentCoroutineContext().ensureActive()
            check(accounts.current.value === connection) { "账号已切换" }
            val saved = settings.forUser(connection.id).first()
            player.volume = 1f
            val order = saved.activeOrder?.takeIf { it.bookId == request.item }
            if (request.collection == null && request.favorites == null && order != null) {
                lastOpen = request.copy(collection = order.collectionId)
            }
            val row = dao.download(connection.id, request.item)
            val local = row?.takeIf {
                it.status == DownloadRow.READY &&
                    (request.source == "local" ||
                        (request.source == "auto" &&
                            (saved.preferLocal || connection.network.value == null) &&
                            it.valid() &&
                            (request.version == null || it.version == request.version)))
            }
            if (request.source == "local" && local == null) error("这本书还未完成下载")
            if (local != null) {
                val copy =
                    try {
                        downloads.open(connection, local)
                    } catch (error: ApiFailure) {
                        // Download permission and playback permission are independent.
                        if (request.source == "auto" && error.status == 403) {
                            online(connection, request, rules)
                            return@transition
                        }
                        throw error
                    }
                offline(connection, request, copy, rules)
            } else {
                val alternative = row?.takeIf {
                    request.source == "auto" && it.canSubstitute(request.version)
                }
                try {
                    online(connection, request, rules, alternative != null)
                } catch (failure: IOException) {
                    val version = output.value.timeline?.mediaVersionId ?: request.version
                    if (
                        alternative == null ||
                            active != null ||
                            !alternative.canSubstitute(version) ||
                            !failure.transportUnavailable() ||
                            accounts.current.value !== connection
                    )
                        throw failure
                    val copy = downloads.open(connection, alternative)
                    check(copy.row.canSubstitute(version ?: alternative.version)) {
                        "离线音频版本有变化，请重新打开本书"
                    }
                    hub.messages.tryEmit("站点暂时不可达，已使用离线副本")
                    offline(connection, request, copy, rules)
                }
            }
        }
    }

    private suspend fun applyOpeningRules(connection: Connection, rules: Job) {
        rules.join()
        currentCoroutineContext().ensureActive()
        check(accounts.current.value === connection) { "账号已切换" }
        applyPreferences(settings.forUser(connection.id).first())
    }

    private suspend fun offline(
        connection: Connection,
        request: OpenRequest,
        copy: OfflineCopy,
        rules: Job,
    ) {
        check(request.version == null || request.version == copy.row.version) {
            "离线副本与所选音频版本不同，请重新选择章节"
        }
        val layout = copy.manifest.timeline
        check(request.favorites?.current?.matches(layout) != false) { "音频版本已变化，请重新选择" }
        val branch = copy.row.branch?.let { dao.branch(connection.id, it) }
        val syncBranch = branch?.takeIf { it.canContinue() }?.branch
        val last =
            dao.last(connection.id, request.item)?.position()?.takeIf {
                it.mediaVersionId == copy.row.version
            }
        val start =
            branch?.position()?.takeIf { it.mediaVersionId == copy.row.version }
                ?: last
                ?: layout.position(0)
        applyOpeningRules(connection, rules)
        val bookmark = copy.serverPosition ?: last ?: start
        val proposed =
            request.at ?: (bookmark.bookMs - preferences.rewindSeconds * 1000L).coerceAtLeast(0)
        val recorder = ProgressRecorder(connection, copy.book, syncBranch, start, queue, sync, hub)
        val book =
            ActiveBook(
                connection,
                copy.book,
                recorder,
                copy,
                null,
                null,
                proposed,
                request.favorites?.current,
            )
        active = book
        val destination =
            if (request.at == null || request.chapter) autoIntro(book, proposed) else proposed
        val position = layout.position(destination)
        if (start != position) recorder.seek(position.bookMs)
        book.licenseObserver = scope.launch {
            dao.watchDownload(connection.id, request.item).collect { row ->
                if (active !== book || output.value.error != null) return@collect
                val available = row?.takeIf {
                    it.version == copy.row.version && it.status == DownloadRow.READY
                }
                if (available != null) book.local = copy.copy(row = available)
                else fail("离线副本已停用，请在下载中心检查状态")
            }
        }
        initialize(book, "离线", syncBranch != null)
        load(book, position.bookMs)
    }

    private suspend fun online(
        connection: Connection,
        request: OpenRequest,
        rules: Job,
        haveCopy: Boolean = false,
    ) {
        val endpoint = connection.media
        val item =
            if (haveCopy)
                withTimeoutOrNull(6500L) { connection.detail(request.item) }
                    ?: throw java.net.SocketTimeoutException()
            else connection.detail(request.item)
        check(item.itemId == request.item) { "书目信息已变化，请重新打开" }
        check(item.canListen && item.permissions?.play == true) {
            if (connection.rules.value.webPlayback == false) "站点暂未开放在线播放，请联系站点管理员"
            else item.statusText.ifBlank { "当前账号没有这本书的播放权限" }
        }
        val layout = item.timeline ?: error("此书没有可用音轨")
        check(request.favorites?.current?.matches(layout) != false) { "音频版本已变化，请重新选择" }
        if (
            request.version != null &&
                request.version != layout.mediaVersionId &&
                request.at != null
        )
            error("音频版本已发生变化，请重新选择章节")
        currentCoroutineContext().ensureActive()
        output.update { it.copy(book = item, positionMs = request.at ?: 0L, preparing = "正在恢复进度") }
        var local = dao.last(connection.id, request.item)
        if (local?.unconfirmed == true && local.branch != null) {
            withTimeoutOrNull(4000) { sync.flush(connection) }
            local = dao.last(connection.id, request.item)
        }
        if (dao.blocked(connection.id, request.item) != null) {
            error("这本书有不同的续听进度，请到「我的 → 进度同步」选择位置")
        }
        val pending =
            local
                ?.takeIf { it.unconfirmed }
                ?.position()
                ?.takeIf { it.mediaVersionId == layout.mediaVersionId }
        applyOpeningRules(connection, rules)
        val point = request.at?.let(layout::position) ?: pending
        val playbackMode = request.mode ?: PlaybackMode.from(preferences.playbackMode)
        val command =
            CreateSession(
                connection.profile.deviceId,
                item.itemId,
                layout.mediaVersionId,
                point,
                capabilities = playbackMode.capabilities(),
                preference = if (playbackMode == PlaybackMode.DIRECT) "direct_only" else "auto",
            )
        val receipt = sessions.create(connection, command)
        val session = receipt.session
        val book = item.copy(mediaVersionId = session.mediaVersionId, timeline = receipt.timeline)
        val journal =
            ProgressRecorder(
                connection,
                book,
                session.branchId,
                session.startPosition,
                queue,
                sync,
                hub,
            )
        val current =
            ActiveBook(
                connection,
                book,
                journal,
                null,
                session,
                receipt,
                receipt.position.bookMs,
                request.favorites?.current,
            )
        active = current
        initialize(current, mode(receipt), true)
        val start =
            if (request.at == null)
                (receipt.position.bookMs - preferences.rewindSeconds * 1000L).coerceAtLeast(0)
            else receipt.position.bookMs
        val destination =
            if (request.at == null || request.chapter) autoIntro(current, start) else start
        if (destination != receipt.position.bookMs) journal.seek(destination)
        load(current, destination)
    }

    private fun mode(value: Playback) =
        when (value.mode) {
            "direct" -> "原音直放"
            "remux" -> "重封装"
            else -> if (value.resources.any { it.kind == "artifacts" }) "转码音频" else "HLS 转码"
        }

    private fun rememberOrder(item: ActiveBook) {
        if (item.favorite != null && lastOpen?.favorites?.list == null) return
        val order = lastOpen?.collection?.let { ActiveOrder(item.book.itemId, it) }
        if (preferences.activeOrder == order) return
        scope.launch {
            attempt { settings.set(item.connection.id) { it.copy(activeOrder = order) } }
        }
    }

    private fun initialize(item: ActiveBook, source: String, syncable: Boolean) {
        updateOriginQueue(item, output.value.favorites)
        rememberOrder(item)
        val rate = preferences.speedFor(item.book.itemId)
        output.update {
            it.copy(
                book = item.book,
                openingId = null,
                preview = null,
                positionMs = item.position,
                playRequested = wants,
                speed = rate,
                source = source,
                canSync = syncable,
            )
        }
        player.setPlaybackSpeed(rate)
        loadCover(item)
    }

    private fun loadCover(item: ActiveBook) {
        val local = item.local?.row
        item.artworkJob?.cancel()
        item.artworkJob = scope.launch {
            val bytes = attempt {
                if (local == null)
                    item.connection.playbackCovers.load(item.book, item.layout.mediaVersionId)
                else
                    withContext(Dispatchers.IO) {
                        val original = attempt { downloads.storage.cover(local)?.coverBytes() }.getOrNull()
                        MediaCover.metadata(item.book.title, original)
                    }
            }
                .getOrNull()
            if (active === item && item.connection === accounts.current.value) {
                item.artwork = bytes
                if (bytes != null && item.loaded) player.updateBookArtwork(item.mediaId, bytes)
                output.update {
                    if (it.itemId == item.book.itemId && it.owner == item.connection.id)
                        it.copy(coverBytes = bytes)
                    else it
                }
            }
        }
    }

    private fun autoIntro(item: ActiveBook, position: Long): Long {
        if (output.value.loop?.covers(position) == true) return position
        val skip = preferences.skip[item.book.itemId] ?: return position
        val chapter = item.favorite?.chapter ?: item.layout.chapter(position)
        if (position != chapter.startMs) return position
        return introTarget(chapter, skip.introSeconds, skip.outroSeconds, position)
    }

    private fun updateOriginQueue(item: ActiveBook, order: FavoriteOrder?) {
        // An album change in a single run of favorite tracks preserves the displayed order.
        if (order != null && originQueue?.favorites === order.entries) return
        originQueue = OriginQueue(item.book.title, item.layout.sections, order?.entries)
    }

    internal fun currentOriginQueue(): OriginQueue? {
        val item = active ?: return null
        if (!item.loaded || item.connection !== accounts.current.value || output.value.error != null)
            return null
        return originQueue
    }

    internal fun playOriginItem(mediaId: String) {
        // Recheck at dispatch: a prepare request and play can be separated by a book change.
        val index = currentOriginQueue()?.indexOf(mediaId) ?: return
        val item = active ?: return
        if (item.favorite != null) selectFavorite(index)
        else seek(autoIntro(item, item.layout.sections[index].startMs), startPlaying = true)
    }

    private fun describe(media: MediaItem.Builder, item: ActiveBook, ms: Long): MediaItem {
        val index = output.value.favorites?.index ?: item.layout.chapterIndex(ms)
        val queue = originQueue?.takeIf { originPlayer && index in 0 until it.size }
        val title = item.favorite?.title ?: item.layout.chapter(ms).title
        if (queue != null) media.setTag(item.mediaId)
        return media
            .setMediaId(queue?.mediaId(index) ?: item.mediaId)
            .setMediaMetadata(
                item.book.playbackMetadata(title, item.artwork, queue != null)
                    .withTrackRating(item.trackRating(ms))
            )
            .build()
    }

    private suspend fun onlineWindow(
        item: ActiveBook,
        at: Long,
        force: Boolean = false,
        queued: Boolean = false,
    ): PlaybackWindow {
        val previous = requireNotNull(item.description)
        val session = requireNotNull(item.session)
        val point = item.layout.position(at)
        val api = item.connection.media.api
        var transcode = item.decoderFallback == point.trackId
        val reuse =
            !force &&
                !item.targetAdvanced &&
                !transcode &&
                (previous.resourceAt(point) != null || previous.position == point)
        // Once a new target has been sent, even cancellation can leave the previous
        // media URL stale. Require a fresh selection on seek or foreground recovery.
        val description =
            if (reuse) previous
            else {
                item.targetAdvanced = true
                sessions.select(
                    api,
                    session,
                    point,
                    ifTargetId = previous.targetId.takeIf { queued },
                    forceTranscode = transcode,
                )
            }
        fun waiting(text: String) {
            if (!queued && item === active) output.update { it.copy(preparing = text) }
        }
        val response =
            try {
                sessions.ready(api, description, queued, ::waiting)
            } catch (failure: ApiFailure) {
                if (
                    failure.code != "PLAYBACK_PREPARATION_FAILED" ||
                        description.mode != "remux" ||
                        !session.trackSelection ||
                        transcode
                )
                    throw failure
                item.targetAdvanced = true
                transcode = true
                val fallback =
                    sessions.select(
                        api,
                        session,
                        point,
                        ifTargetId = description.targetId,
                        forceTranscode = true,
                    )
                sessions.ready(api, fallback, queued, ::waiting)
            }
        currentCoroutineContext().ensureActive()
        check(
            response.session.sessionId == session.sessionId &&
                response.session.deviceId == session.deviceId &&
                response.session.itemId == session.itemId &&
                response.session.mediaVersionId == item.layout.mediaVersionId &&
                response.timeline.mediaVersionId == item.layout.mediaVersionId &&
                (reuse || response.position == point)
        ) {
            "播放目标已变化"
        }
        val track = item.layout.tracks[item.layout.trackIndex(at)]
        return response.window(track, point, queued).copy(forceTranscode = transcode)
    }

    private fun acceptWindow(item: ActiveBook, window: PlaybackWindow) {
        item.origin = window.origin
        item.limit = window.end
        item.targetAdvanced = false
        val response = window.description ?: return
        item.description = response
        if (response.session.activeUntilMillis > requireNotNull(item.session).activeUntilMillis)
            item.session = response.session
        item.decoderFallback = response.position.trackId.takeIf { window.forceTranscode }
    }

    private suspend fun mediaSource(
        item: ActiveBook,
        window: PlaybackWindow,
        at: Long,
    ): MediaSource {
        val media = MediaItem.Builder()
        val factory: MediaSource.Factory
        val local = item.local
        if (local != null) {
            require(local.row.valid()) { "离线许可已到期，请联网更新" }
            val track = item.layout.tracks[item.layout.trackIndex(at)]
            val file = downloads.verifiedTrack(local, track.trackId)
            media.setUri(Uri.fromFile(file)).setMimeType(local.entry(track.trackId).contentType)
            factory = DefaultMediaSourceFactory(DefaultDataSource.Factory(context))
        } else {
            val endpoint = item.connection.media
            val resource = requireNotNull(window.resource)
            val mime =
                if (resource.kind == "manifests") MimeTypes.APPLICATION_M3U8
                else resource.contentType
            media.setUri(resourceUrl(endpoint.origin, resource.url)).setMimeType(mime)
            factory = DefaultMediaSourceFactory(OkHttpDataSource.Factory(endpoint.client))
        }
        val source = factory.createMediaSource(describe(media, item, at))
        return if (window.resource?.kind == "manifests") WindowMediaSource(source) else source
    }

    private suspend fun windowAt(
        item: ActiveBook,
        at: Long,
        force: Boolean = false,
        queued: Boolean = false,
    ): PlaybackWindow {
        if (item.local == null) return onlineWindow(item, at, force, queued)
        val track = item.layout.tracks[item.layout.trackIndex(at)]
        return PlaybackWindow(track.offsetMs, track.offsetMs + track.durationMs)
    }

    private suspend fun load(item: ActiveBook, at: Long, force: Boolean = false) {
        check(item.favorite?.let { it.matches(item.layout) && it.contains(at) } != false) {
            "音频已变化，请重新打开列表"
        }
        if (at == item.layout.durationMs) {
            finishBook(item, allowNext = false, markCompleted = false)
            return
        }
        item.pausedAtBoundary = false
        cancelNext(item)
        item.position = at
        output.update {
            it.copy(positionMs = at, preparing = "正在缓冲", error = null, finished = false)
        }
        val window = windowAt(item, at, force)
        val source = mediaSource(item, window, at)
        currentCoroutineContext().ensureActive()
        if (item !== active || item.connection !== accounts.current.value) return
        acceptWindow(item, window)
        item.metadataIndex = item.layout.chapterIndex(at)
        item.lastSection = item.metadataIndex
        item.recoveryPending = false
        item.loaded = true
        player.setMediaSource(source, at - window.origin)
        updateSleepGain(at)
        player.prepare()
        player.playWhenReady = wants
        val sourceName = window.description?.let(::mode) ?: "离线"
        output.update { it.copy(source = sourceName, positionMs = at, playRequested = wants) }
    }

    private fun cancelNext(item: ActiveBook) {
        item.prefetch?.cancel()
        item.prefetch = null
        item.queued = null
        item.prefetchAttempted = false
        if (player.mediaItemCount > player.currentMediaItemIndex + 1) {
            player.removeMediaItems(player.currentMediaItemIndex + 1, player.mediaItemCount)
        }
    }

    private fun canQueueNext(item: ActiveBook): Boolean {
        if (item.limit >= item.layout.durationMs || !wants || !item.loaded) return false
        // A transcode may have several windows within the same favorite.
        if (item.favorite?.canPrefetch(item.limit) == false) return false
        if (output.value.sleepAtMs?.let { it <= item.limit } == true) return false
        if (output.value.loop?.let { it.end <= item.limit } == true) return false
        if (item.connection !== accounts.current.value) return false
        val skip = preferences.skip[item.book.itemId]
        if (
            skip != null &&
                (skip.introSeconds > 0 || skip.outroSeconds > 0) &&
                item.layout.chapterIndex(item.limit - 1) != item.layout.chapterIndex(item.limit)
        )
            return false
        return true
    }

    /**
     * Queue one contiguous window. Never move a live target while Media3 may still need bytes from
     * it. Failure is silent until foreground retry.
     */
    private fun prepareNext(item: ActiveBook, at: Long) {
        if (item.prefetchAttempted || !canQueueNext(item) || player.mediaItemCount != 1) return
        val boundary = item.limit
        val point = item.layout.position(boundary)
        val needsSelection =
            item.local == null &&
                (item.targetAdvanced ||
                    item.description?.resourceAt(point) == null ||
                    item.decoderFallback == point.trackId)
        if (
            needsSelection &&
                !canAdvanceTarget(
                    boundary - at,
                    output.value.speed,
                    player.isCurrentMediaItemDynamic,
                    player.isLoading,
                    player.duration,
                    player.bufferedPosition,
                )
        )
            return
        item.prefetchAttempted = true
        item.prefetch = scope.launch {
            try {
                attempt {
                    val window = windowAt(item, boundary, queued = true)
                    val source = mediaSource(item, window, boundary)
                    currentCoroutineContext().ensureActive()
                    if (
                        active !== item ||
                            !canQueueNext(item) ||
                            item.limit != boundary ||
                            player.mediaItemCount != 1 ||
                            window.origin != boundary
                    )
                        return@attempt
                    player.addMediaSource(source)
                    item.queued = window
                }
            } finally {
                if (item.queued == null && !wants && item.limit == boundary)
                    item.prefetchAttempted = false
            }
        }
    }

    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) {
        if (reason != Player.DISCONTINUITY_REASON_AUTO_TRANSITION) return
        val item = active ?: return
        val window = item.queued ?: return
        if (
            !item.loaded ||
                oldPosition.mediaItemIndex == newPosition.mediaItemIndex ||
                window.origin != item.limit
        )
            return
        item.journal.cut(item.limit)
        item.queued = null
        item.prefetchAttempted = false
        acceptWindow(item, window)
        item.position = (window.origin + newPosition.positionMs).coerceIn(item.origin, item.limit)
        item.lastSection = item.layout.chapterIndex(item.position)
        item.metadataIndex = item.lastSection
        output.update {
            it.copy(
                positionMs = item.position,
                playing = player.isPlaying,
                preparing = null,
                source = window.description?.let(::mode) ?: "离线",
            )
        }
        scope.launch {
            yield()
            if (active === item && item.loaded && player.currentMediaItemIndex > 0) {
                player.removeMediaItems(0, player.currentMediaItemIndex)
            }
        }
    }

    private fun freeze(item: ActiveBook, at: Long = item.now(player)) {
        cancelNext(item)
        item.position = at
        if (item.loaded) {
            item.journal.cut(at, "pause")
            item.loaded = false
        }
        // Clearing the timeline also removes Media3's foreground notification.
        // During a favorite switch, stop the decoder but keep the old item until
        // setMediaSource replaces it. Android can block a background restart.
        player.pause()
        player.stop()
        if (item.favorite == null) player.clearMediaItems()
    }

    private suspend fun retire(item: ActiveBook, ms: Long, switchingFavorite: Boolean = false) =
        withContext(NonCancellable) {
            active = null
            if (!switchingFavorite) originQueue = null
            item.licenseObserver?.cancel()
            item.artworkJob?.cancel()
            cancelNext(item)
            item.loaded = false
            player.pause()
            player.stop()
            if (!switchingFavorite) player.clearMediaItems()
            item.journal.close(ms)
            item.journal.drain()
            item.session?.let { sessions.close(item.connection, it) }
        }

    fun play() {
        if (pendingFavorites != null || pendingList != null) {
            if (change?.isActive == true) {
                wants = true
                output.update { it.copy(playRequested = true) }
            } else {
                pendingFavorites?.let { startFavorites(it.first, it.second) }
                pendingList?.let { startListTrack(it.first, it.second) }
            }
            return
        }
        val item = active
        val order = output.value.favorites
        if (order != null && (output.value.finished || item?.pausedAtBoundary == true)) {
            selectFavorite(
                if (output.value.finished || order.atEnd) 0
                else order.index + 1
            )
            return
        }
        if (output.value.error != null || output.value.finished) {
            val request = lastOpen ?: return
            wants = true
            val start = if (output.value.finished) 0L else item?.now(player) ?: request.at
            open(request.copy(at = start, chapter = output.value.finished))
            return
        }
        val rewind =
            rewindOnResume &&
                !wants &&
                pausedSince > 0L &&
                SystemClock.elapsedRealtime() - pausedSince >= 30_000L &&
                preferences.rewindSeconds > 0
        rewindOnResume = false
        wants = true
        pausedSince = 0
        output.update { it.copy(playRequested = true) }
        if (item != null && item.pausedAtBoundary) {
            transition {
                val destination = autoIntro(item, item.position)
                if (destination != item.position) item.journal.seek(destination)
                load(item, destination)
            }
        } else if (
            item != null && item.recoveryPending && !item.loaded && change?.isActive != true
        ) {
            reconnect(item, item.position, 0)
        } else if (item?.loaded == true) {
            if (item.local?.row?.valid() == false) {
                fail("离线许可已到期，请联网更新")
                return
            }
            if (rewind)
                seek(
                    item.now(player) - preferences.rewindSeconds * 1000L,
                    startPlaying = true,
                )
            else if (player.playbackState == Player.STATE_ENDED) ended(item) else player.play()
        } else if (item == null && change?.isActive != true) {
            lastOpen?.let { open(it, keepClock = true) }
        }
    }

    fun pause() {
        if (wants && active?.loaded == true) rewindOnResume = true
        wants = false
        pausedSince = SystemClock.elapsedRealtime()
        val item = active
        if (item?.recoveryPending == true && !item.loaded) {
            change?.cancel()
            output.update { it.copy(preparing = null) }
        }
        player.pause()
        output.update { it.copy(playRequested = false, playing = false) }
    }

    fun stop() {
        pendingFavorites = null
        pendingList = null
        wants = false
        lastOpen = null
        transition {
            active?.let { retire(it, it.now(player)) }
            ensureActive()
            // A cancelled switch can have retired its book before the next one opens.
            if (player.mediaItemCount > 0) player.clearMediaItems()
            output.value = PlayState()
        }
    }

    private fun fail(text: String) {
        wants = false
        active?.let {
            cancelNext(it)
            it.position = it.now(player)
            if (it.loaded) it.journal.cut(it.position, "pause")
            it.loaded = false
            it.session?.let { session ->
                it.session = null
                scope.launch { attempt { sessions.close(it.connection, session) } }
            }
        }
        player.pause()
        player.stop()
        output.update {
            it.copy(
                playing = false,
                playRequested = false,
                error = text,
                preparing = null,
                preview = null,
            )
        }
        hub.messages.tryEmit(text)
    }

    private fun repeatSegment(loop: ListeningLoop) {
        val item = active ?: return
        if (item.favorite?.let { !it.contains(loop.start) || loop.end > it.endMs } == true) {
            hub.messages.tryEmit("选集连播时只能复读当前音频中的片段")
            return
        }
        if (!item.loaded || !loop.validFor(item.layout.durationMs)) {
            hub.messages.tryEmit("请选择至少两秒的有效片段")
            return
        }
        if (output.value.sleepAtMs != null || output.value.favoriteSleepStop != null) timer(0, 0)
        cancelNext(item)
        output.update { it.copy(loop = loop) }
        seek(loop.start, startPlaying = true)
    }

    private fun repeatReached(at: Long): Boolean {
        val loop = output.value.loop ?: return false
        if (at < loop.end) return false
        val next = loop.nextPass()
        output.update { it.copy(loop = next) }
        if (next == null) return false
        seek(loop.start)
        return true
    }

    private fun seek(ms: Long, startPlaying: Boolean = false) {
        rewindOnResume = false
        val item = active
        if (item == null) {
            val saved = output.value
            val layout = saved.timeline ?: return
            if (change?.isActive == true || saved.finished) return
            val to = saved.favorites?.current?.clamp(ms) ?: ms.coerceIn(0L, layout.durationMs)
            val request = lastOpen?.copy(at = to, chapter = false) ?: return
            lastOpen = request
            if (startPlaying) open(request) else output.update { it.copy(positionMs = to) }
            return
        }
        val to = item.favorite?.clamp(ms) ?: ms.coerceIn(0, item.layout.durationMs)
        if (output.value.error != null || output.value.finished) {
            lastOpen?.let { open(it.copy(at = to, chapter = false)) }
            return
        }
        if (output.value.loop?.covers(to) == false) output.update { it.copy(loop = null) }
        if (output.value.sleepAtMs?.let { to >= it } == true) timer(0, 0)
        if (startPlaying) wants = true
        if (item.loaded && !item.targetAdvanced && to >= item.origin && to < item.limit) {
            val position = item.now(player)
            item.journal.cut(position)
            item.journal.seek(to)
            item.position = to
            item.lastSection = item.layout.chapterIndex(to)
            player.seekTo(to - item.origin)
            player.playWhenReady = wants
            output.update { it.copy(positionMs = to, playRequested = wants) }
            return
        }
        transition {
            freeze(item)
            item.journal.seek(to)
            if (to >= item.layout.durationMs)
                finishBook(item, allowNext = false, markCompleted = false)
            else load(item, to)
        }
    }

    val jumpSeconds: Int
        get() = preferences.jumpSeconds

    fun jump(seconds: Int) {
        val at = active?.now(player) ?: output.value.positionMs
        seek(at + seconds * 1000L)
    }

    fun chapter(next: Boolean) {
        output.value.favorites?.let {
            selectFavorite(if (next) it.index + 1 else (it.index - 1).coerceAtLeast(0))
            return
        }
        val item = active
        val layout = output.value.timeline ?: return
        val at = item?.now(player) ?: output.value.positionMs
        if (next) {
            val to = layout.nextChapter(at)
            if (to == null) hub.messages.tryEmit("已经是最后一章")
            else seek(if (item != null) autoIntro(item, to) else to)
        } else {
            val to = layout.previousChapter(at)
            seek(if (item != null) autoIntro(item, to) else to)
        }
    }

    fun seekResource(at: Long) {
        val item = active ?: return
        seek(item.origin + at)
    }

    fun setSpeed(speed: Float) {
        if (!speed.isFinite()) return
        val value = speed.coerceIn(.5f, 3f)
        applySpeed(value)
        val owner = output.value.owner
        val item = output.value.itemId
        if (owner.isNotEmpty())
            scope.launch {
                attempt { settings.set(owner) { it.speedChange(item, value) } }
                    .onFailure { hub.messages.tryEmit("这次倍速调整未保存") }
            }
    }

    private fun applySpeed(speed: Float) {
        active?.let { if (it.loaded) it.journal.cut(it.now(player)) }
        player.setPlaybackSpeed(speed)
        output.update { it.copy(speed = speed) }
    }

    private fun extendTimer(minutes: Int) {
        val state = output.value
        val layout = state.timeline ?: return
        val now = SystemClock.elapsedRealtime()
        val clockEnd = state.sleepUntil
        val chapterEnd = state.sleepAtMs
        if (minutes > 0 && clockEnd != null && clockEnd > now) {
            val extended =
                minOf(now + 360L * 60_000L, clockEnd + minutes.coerceAtMost(30) * 60_000L)
            output.update { it.copy(sleepUntil = extended, sleepRemaining = null) }
        } else if (state.favorites != null && state.favoriteSleepStop != null) {
            val next = state.favorites.stopAfter(state.favoriteSleepStop - state.favorites.index + 2)
            output.update {
                it.copy(
                    favoriteSleepStop = next,
                    sleepAtMs =
                        state.favorites.current.endMs.takeIf { next == state.favorites.index },
                )
            }
        } else if (chapterEnd != null && chapterEnd < layout.durationMs) {
            val next =
                layout.sections.firstOrNull { it.endMs > chapterEnd }?.endMs ?: layout.durationMs
            val index = layout.chapterIndex(next - 1)
            val label = if (index >= 0) "第 ${index + 1} 章结束" else "整书结束"
            output.update { it.copy(sleepAtMs = next, sleepChapterLabel = label) }
        }
        active?.let { updateSleepGain(it.now(player)) }
    }

    private fun timer(
        minutes: Int,
        chapters: Int,
        preserveStart: Boolean = false,
    ) {
        val item = active
        val timeline = item?.layout ?: output.value.timeline ?: return
        val at = item?.now(player) ?: output.value.positionMs
        if (player.volume != 1f) player.volume = 1f
        val order = output.value.favorites
        val stop = order?.takeIf { chapters > 0 }?.stopAfter(chapters)
        if (chapters > 0 && item != null && timeline.endAfter(at, chapters) <= item.limit)
            cancelNext(item)
        val label =
            when {
                chapters == 1 -> "本章结束"
                chapters > 1 -> "听完 $chapters 章"
                else -> null
            }
        output.update { state ->
            state.copy(
                sleepChapterLabel = label,
                finishTimerChapter = preferences.finishTimerChapter,
                sleepStart =
                    when {
                        (minutes <= 0 && chapters <= 0) || !preferences.rememberBedtime -> null
                        preserveStart -> state.sleepStart
                        else ->
                            state.book?.let {
                                BedtimePoint(
                                    it.itemId,
                                    timeline.mediaVersionId,
                                    it.title.take(256),
                                    at,
                                    System.currentTimeMillis(),
                                )
                            }
                    },
                loop = state.loop.takeUnless { chapters > 0 },
                favoriteSleepStop = stop,
                sleepAtMs =
                    if (order == null) chapters.takeIf { it > 0 }?.let { timeline.endAfter(at, it) }
                    else order.current.endMs.takeIf { stop == order.index },
                sleepRemaining = null,
                sleepUntil =
                    minutes.takeIf { it > 0 }?.let { SystemClock.elapsedRealtime() + it * 60_000L },
            )
        }
    }

    private fun rememberBedtime(snapshot: PlayState, at: Long) {
        val point = snapshot.sleepStart ?: return
        val book = snapshot.book ?: return
        val layout = snapshot.timeline ?: return
        val record = point.finish(book.itemId, layout.mediaVersionId, at) ?: return
        scope.launch {
            attempt {
                settings.set(snapshot.owner) {
                    if (it.rememberBedtime) it.copy(bedtime = record) else it
                }
            }
                .onFailure { hub.messages.tryEmit("未能保存睡前位置") }
        }
    }

    private fun timerReached(item: ActiveBook, at: Long): Boolean {
        val snapshot = output.value
        val clockEnded = snapshot.sleepUntil?.let { SystemClock.elapsedRealtime() >= it } == true
        val onBoundary =
            item.favorite?.let { it.endMs == at }
                ?: (at > 0L && item.layout.chapter(at - 1L).endMs == at)
        if (
            clockEnded &&
                wants &&
                snapshot.finishTimerChapter &&
                !onBoundary &&
                at < item.layout.durationMs
        ) {
            timer(0, 1, preserveStart = true)
            return false
        }
        val limit = snapshot.sleepAtMs
        if (clockEnded || (limit != null && at >= limit)) {
            rememberBedtime(snapshot, limit ?: at)
            pause()
            timer(0, 0)
            if (limit != null && at > limit && limit < item.layout.durationMs) seek(limit)
            hub.messages.tryEmit("定时结束，已暂停")
            return true
        }
        return false
    }

    /**
     * The display may outlive its closed streaming session. Never replace an explicit seek or
     * unsynced position, and re-check the state after the asynchronous request.
     */
    private fun refreshPaused() {
        val old = output.value
        val timeline = old.timeline ?: return
        val connection = accounts.current.value?.takeIf { it.id == old.owner } ?: return
        val request = lastOpen?.takeIf { it.at == null && it.item == old.itemId } ?: return
        if (
            active != null ||
                wants ||
                old.finished ||
                old.error != null ||
                connection.network.value == null
        )
            return
        scope.launch {
            val saved = dao.last(connection.id, request.item)
            if (saved?.unconfirmed == true || dao.blocked(connection.id, request.item) != null)
                return@launch
            val point =
                withTimeoutOrNull(4500L) {
                    attempt { connection.reader.progress(request.item).position }.getOrNull()
                } ?: return@launch
            if (
                point.mediaVersionId != timeline.mediaVersionId ||
                    point.bookMs !in 0..timeline.durationMs
            )
                return@launch
            if (
                dao.last(connection.id, request.item) != saved ||
                    active != null ||
                    wants ||
                    lastOpen !== request ||
                    accounts.current.value !== connection
            )
                return@launch
            if (point.bookMs != old.positionMs) {
                output.update { it.copy(positionMs = point.bookMs) }
                hub.messages.tryEmit("续听位置已同步到 ${clock(point.bookMs)}")
            }
        }
    }

    private fun updateSleepGain(at: Long) {
        val current = output.value
        val gain =
            sleepGain(
                preferences.fadeSeconds,
                current.sleepUntil
                    ?.takeUnless { current.finishTimerChapter }
                    ?.minus(SystemClock.elapsedRealtime()),
                current.sleepAtMs?.minus(at),
                current.speed,
            )
        if (player.volume != gain) player.volume = gain
    }

    private fun tick() {
        // The sleep clock uses elapsed wall time. It advances even while paused or buffering.
        output.value.sleepUntil?.let { until ->
            val seconds = ((until - SystemClock.elapsedRealtime()).coerceAtLeast(0) + 999) / 1000
            if (seconds != output.value.sleepRemaining)
                output.update { it.copy(sleepRemaining = seconds) }
            if (seconds == 0L && active == null && !wants) {
                rememberBedtime(output.value, output.value.positionMs)
                output.update {
                    it.copy(
                        sleepUntil = null,
                        sleepRemaining = null,
                        sleepChapterLabel = null,
                        sleepStart = null,
                    )
                }
            }
        }
        val item = active ?: return
        if (
            accounts.current.value !== item.connection ||
                output.value.finished ||
                output.value.error != null
        )
            return
        val at = item.now(player)
        if (timerReached(item, at)) return
        if (!item.loaded && !item.pausedAtBoundary) return
        updateSleepGain(at)
        val local = item.local
        if (local != null && !local.row.valid()) {
            fail("离线许可已到期，请联网复核")
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (item.session != null && !wants && pausedSince > 0 && now - pausedSince > 300_000L) {
            val request = lastOpen ?: return
            pausedSince = 0
            transition {
                retire(item, at)
                currentCoroutineContext().ensureActive()
                if (lastOpen !== request) return@transition
                // No stale start override: read confirmed progress from other devices on resume.
                val resume =
                    request.copy(at = at.takeIf { request.favorites != null }, chapter = false)
                lastOpen = resume
                output.update { it.copy(preparing = null, positionMs = at) }
                // A play tap can arrive while the old session is being closed.
                if (wants) open(resume, keepClock = true) else refreshPaused()
            }
            return
        }
        if (item.pausedAtBoundary) return
        val session = item.session
        if (
            session != null &&
                !item.renewing &&
                now >= item.renewAt &&
                System.currentTimeMillis() >= session.activeUntilMillis - 45_000
        ) {
            renew(item, session)
        }
        val index = item.layout.chapterIndex(at)
        if (index != item.metadataIndex && player.mediaItemCount > 0) {
            player.currentMediaItem?.let { media ->
                item.metadataIndex = index
                player.replaceMediaItem(
                    player.currentMediaItemIndex,
                    describe(media.buildUpon(), item, at),
                )
            }
        }
        if (player.isPlaying) {
            val previous = item.position
            item.position = at
            if (now - item.stableSince >= 15_000L) item.retryCount = 0
            item.journal.tick(at)
            if (repeatReached(at)) return
            if ((item.limit - at) <= (35_000L * output.value.speed).toLong()) prepareNext(item, at)
            val rule = preferences.skip[item.book.itemId]?.takeIf { output.value.loop == null }
            if (rule != null && (item.favorite != null || index >= 0) && item.limit > at) {
                val chapter = item.favorite?.chapter ?: item.layout.sections[index]
                if (index != item.lastSection && item.favorite == null) {
                    item.lastSection = index
                    val to = introTarget(chapter, rule.introSeconds, rule.outroSeconds, at)
                    if (to > at) {
                        seek(to)
                        return
                    }
                }
                if (
                    rule.outroSeconds > 0 &&
                        chapter.endMs >
                            (rule.introSeconds + rule.outroSeconds) * 1000L + chapter.startMs &&
                        previous < chapter.endMs - rule.outroSeconds * 1000L &&
                        chapter.endMs - at <= rule.outroSeconds * 1000L
                ) {
                    if (item.favorite != null) {
                        endFavorite(item, at)
                        return
                    }
                    val timedOut = timerReached(item, chapter.endMs)
                    if (timedOut || chapter.endMs == item.layout.durationMs) {
                        // Close the actual listen interval before the skipped tail.
                        freeze(item, at)
                        item.position = chapter.endMs
                        item.journal.seek(item.position)
                        if (item.position == item.layout.durationMs) {
                            transition { finishBook(item, allowNext = !timedOut) }
                        } else {
                            item.pausedAtBoundary = true
                            output.update { it.copy(positionMs = item.position, playing = false) }
                        }
                    } else seek(autoIntro(item, chapter.endMs))
                    return
                }
            }
            if (at >= item.limit && item.queued == null) {
                ended(item)
                return
            }
        }
        output.update {
            it.copy(positionMs = at, playing = player.isPlaying, playRequested = wants)
        }
    }

    private fun renew(item: ActiveBook, session: Session) {
        item.renewing = true
        scope.launch {
            try {
                val next = sessions.renew(item.connection.reader, session.sessionId)
                if (active === item && item.session?.sessionId == session.sessionId) {
                    item.session = next
                    item.renewAt = SystemClock.elapsedRealtime() + 10_000
                    if (next.state != "active") fail("播放授权已结束，请重新播放")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val seconds = (e as? ApiFailure)?.retryAfterSeconds?.coerceIn(1, 300) ?: 12L
                item.renewAt = SystemClock.elapsedRealtime() + seconds * 1_000L
                if (
                    active === item &&
                        item.session?.sessionId == session.sessionId &&
                        (System.currentTimeMillis() >= session.activeUntilMillis ||
                            e !is IOException ||
                            e is ApiFailure && !e.temporary)
                )
                    fail(e.explain())
            } finally {
                item.renewing = false
            }
        }
    }

    override fun onVolumeChanged(volume: Float) {
        hub.levels.gain = volume
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        val item = active?.takeIf { it.loaded } ?: return
        val at = item.now(player)
        if (isPlaying) {
            item.journal.start(at)
            item.stableSince = SystemClock.elapsedRealtime()
        } else {
            item.journal.cut(at, "pause")
        }
        output.update { it.copy(playing = isPlaying, positionMs = at, playRequested = wants) }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (active?.loaded != true) return
        if (
            !playWhenReady &&
                reason in
                    listOf(
                        Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY,
                        Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS,
                        Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE,
                    )
        ) {
            rewindOnResume = wants
            wants = false
            pausedSince = SystemClock.elapsedRealtime()
            output.update { it.copy(playRequested = false) }
        }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        val item = active?.takeIf { it.loaded } ?: return
        when (playbackState) {
            Player.STATE_IDLE -> Unit
            Player.STATE_ENDED -> ended(item)
            Player.STATE_READY -> output.update { it.copy(preparing = null) }
            Player.STATE_BUFFERING -> output.update { it.copy(preparing = "正在缓冲") }
        }
    }

    private fun ended(item: ActiveBook) {
        if (!item.loaded || !wants) return
        val at = item.limit
        if (item.favorite?.let { at >= it.endMs } == true) {
            if (!repeatReached(at)) endFavorite(item, at)
            return
        }
        cancelNext(item)
        item.journal.cut(at, "pause")
        item.position = at
        item.loaded = false
        player.pause()
        output.update { it.copy(positionMs = at, playing = false) }
        val timedOut = timerReached(item, at)
        if (!timedOut && repeatReached(at)) return
        if (at >= item.layout.durationMs) {
            transition { finishBook(item, allowNext = !timedOut) }
        } else {
            // A sleep timer must not open or transcode the following chapter.
            if (timedOut) {
                item.pausedAtBoundary = true
                return
            }
            val dest = autoIntro(item, at)
            if (dest != at) item.journal.seek(dest)
            transition { load(item, dest) }
        }
    }

    private suspend fun finishBook(
        item: ActiveBook,
        allowNext: Boolean = true,
        markCompleted: Boolean = true,
    ) {
        val request = lastOpen
        val connection = item.connection
        retire(item, item.layout.durationMs)
        currentCoroutineContext().ensureActive()
        val continuous = allowNext && preferences.automaticNext && wants
        output.update {
            it.copy(
                finished = true,
                playing = false,
                preparing = null,
                positionMs = item.layout.durationMs,
                playRequested = false,
                sleepAtMs = null,
                loop = null,
            )
        }
        if (markCompleted) {
            attempt { sync.finished(connection, item.book) }
            if (connection.network.value != null) {
                withTimeoutOrNull(3_500L) { attempt { sync.flush(connection) } }
            }
        }
        if (continuous && wants) {
            if (request?.collection != null) {
                if (advanceList(connection, request.collection, item.book.itemId)) return
            } else {
                val next = attempt {
                    val api = connection.reader
                    val series = item.book.series.firstOrNull { it.volume != null }
                    if (series == null) null
                    else {
                        val online =
                            if (connection.network.value != null)
                                withTimeoutOrNull(4_000L) {
                                    attempt { api.home(item.book.libraryId).continueSeries }
                                        .getOrNull()
                                }
                            else null
                        if (online != null)
                            online
                                .firstOrNull {
                                    it.seriesName == series.name &&
                                        it.itemId != item.book.itemId &&
                                        (it.seriesVolume ?: 0) > (series.volume ?: 0)
                                }
                                ?.itemId
                        else lists.nextLocalVolume(connection, item.book, series)
                    }
                }.getOrNull()
                if (next != null && wants) {
                    open(OpenRequest(next), keepClock = true)
                    return
                }
            }
        }
        wants = false
        if (markCompleted && output.value.sleepUntil != null)
            rememberBedtime(output.value, item.layout.durationMs)
        output.update {
            it.copy(
                sleepChapterLabel = null,
                sleepUntil = null,
                sleepAtMs = null,
                sleepStart = null,
                sleepRemaining = null,
            )
        }
    }

    private fun reconnect(
        item: ActiveBook,
        at: Long,
        waitMs: Long,
        transportLost: Boolean = false,
    ) {
        item.recoveryPending = true
        output.update { it.copy(positionMs = at, preparing = "连接中断，正在重试", playing = false) }
        transition {
            val request = lastOpen
            if (
                (transportLost || item.connection.network.value == null) && request?.source == "auto"
            ) {
                val saved = dao.download(item.connection.id, item.book.itemId)
                if (
                    saved?.canSubstitute(item.layout.mediaVersionId) == true &&
                        wants &&
                        active === item &&
                        accounts.current.value === item.connection
                ) {
                    hub.messages.tryEmit("连接中断，正在切换到离线音频")
                    open(
                        request.copy(at = at, version = saved.version, source = "local"),
                        keepClock = true,
                    )
                    return@transition
                }
            }
            if (item.connection.network.value == null) {
                output.update { it.copy(preparing = if (item.connection.localPaused) "等待确认局域网连接" else "等待网络恢复") }
                val network =
                    withTimeoutOrNull(90_000) { item.connection.network.first { it != null } }
                if (network == null) error("网络连接中断，请联网后继续收听")
            }
            delay(waitMs)
            if (!wants || active !== item || item.connection !== accounts.current.value)
                return@transition
            if (timerReached(item, at)) return@transition
            val session = item.session ?: error("会话已结束，请重新播放")
            if (session.activeUntilMillis < System.currentTimeMillis() + 15_000L) {
                item.session = sessions.renew(item.connection.reader, session.sessionId)
            }
            load(item, at, force = true)
        }
    }

    override fun onPlayerError(error: PlaybackException) {
        val item = active?.takeIf { it.loaded } ?: return
        val at = item.now(player)
        val causes = generateSequence<Throwable>(error) { it.cause }.toList()
        val denied = causes.filterIsInstance<ApiFailure>().firstOrNull()
        val request = lastOpen
        // A platform decoder may reject a container/profile combination that normally works.
        // New servers can override just this track inside the same progress branch.
        // Older servers require a fresh HLS session without changing the global preference.
        if (
            request != null &&
                item.local == null &&
                wants &&
                denied == null &&
                error.errorCode in 3000..4999 &&
                item.description?.mode in listOf("direct", "remux") &&
                (request.mode ?: PlaybackMode.from(preferences.playbackMode)) == PlaybackMode.AUTO
        ) {
            hub.messages.tryEmit("设备无法解码原音频，正在从当前位置切换到转码")
            freeze(item, at)
            if (item.session?.trackSelection == true) {
                item.decoderFallback = item.layout.position(at).trackId
                transition { load(item, at, force = true) }
                return
            }
            open(
                request.copy(
                    at = at,
                    source = "remote",
                    mode = PlaybackMode.HLS,
                    version = item.layout.mediaVersionId,
                ),
                keepClock = true,
            )
            return
        }
        val delay = denied?.retryAfterSeconds
        val httpStatus =
            causes
                .filterIsInstance<
                    androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
                >()
                .firstOrNull()
                ?.responseCode
        val recoverable =
            (httpStatus == null ||
                httpStatus !in setOf(401, 403, 404) ||
                denied?.code == "SESSION_SUSPENDED") &&
                (denied == null || denied.temporary || denied.code == "SESSION_SUSPENDED") &&
                (delay == null || delay in 0L..90L) &&
                causes.none { it is javax.net.ssl.SSLException }
        if (
            item.local == null &&
                wants &&
                item.retryCount < 3 &&
                recoverable &&
                error.errorCode in 2000..2999
        ) {
            freeze(item, at)
            val wait = delay?.times(1000L) ?: (1000L shl item.retryCount)
            item.retryCount++
            reconnect(
                item,
                at,
                wait,
                error.transportUnavailable() || httpStatus in setOf(408, 502, 503, 504),
            )
        } else
            fail(
                denied?.explain()
                    ?: when (error.errorCode) {
                        in 3000..4999 -> "设备无法解码这条音轨，请检查原音频或切换转码"
                        else -> "音频读取失败，请检查网络或本机文件"
                    }
            )
    }

    fun release() {
        val old = active
        val at = old?.now(player)
        active = null
        scope.cancel()
        hub.audioFavorites.clear()
        player.removeListener(this)
        player.release()
        hub.levels.gain = 1f
        if (old != null && at != null) {
            old.journal.close(at)
            CoroutineScope(Dispatchers.IO).launch {
                old.journal.drain()
                old.session?.let { attempt { sessions.close(old.connection, it) } }
            }
        }
        output.value = PlayState()
    }
}
