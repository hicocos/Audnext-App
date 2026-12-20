@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.audnext.reader.playback

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import com.audnext.reader.artwork.MediaCover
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
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import okhttp3.Request

private data class OpenRequest(
    val item: String,
    val at: Long? = null,
    val source: String = "auto",
    val collection: String? = null,
    val version: String? = null,
    val mode: PlaybackMode? = null,
)

private class ActiveBook(
    val connection: Connection,
    val book: Book,
    val journal: ProgressRecorder,
    var local: OfflineCopy?,
    var session: Session?,
    var description: Playback?,
    var position: Long,
) {

    val layout = requireNotNull(book.timeline)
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

    fun now(player: Player) =
        if (loaded) (origin + player.currentPosition).coerceIn(origin, limit) else position
}

/**
 * One instance per MediaSessionService. All playback and user intent mutations use the main looper.
 */
class PlayerEngine
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val accounts: Accounts,
    private val connectivity: Connectivity,
    private val dao: ReaderDao,
    private val sessions: SessionApi,
    private val downloads: Downloads,
    private val lists: ReadingLists,
    private val queue: Queue,
    private val sync: SyncEngine,
    private val bookmarks: com.audnext.reader.sync.BookmarkStore,
    private val settings: Settings,
    private val hub: PlaybackHub,
) : Player.Listener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val output = hub.mutable
    private var active: ActiveBook? = null
    private var lastOpen: OpenRequest? = null
    private var change: Job? = null
    private var wants = false
    private var preferences = Preferences()
    private var pausedSince = 0L
    private var rewindOnResume = false
    private val renderers = SoundRenderersFactory(context)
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
        scope.launch {
            accounts.current.collectLatest { connection ->
                if (output.value.owner.isNotEmpty() && output.value.owner != connection?.id) stop()
                if (connection != null) {
                    settings.forUser(connection.id).collect { prefs ->
                        if (prefs.skip != preferences.skip) active?.let(::cancelNext)
                        val changedNetworkRule =
                            prefs.unmeteredStreams != preferences.unmeteredStreams
                        if (prefs.finishTimerChapter != preferences.finishTimerChapter) {
                            output.update { it.copy(finishTimerChapter = prefs.finishTimerChapter) }
                            active?.let { updateSleepGain(it.now(player)) }
                        }
                        preferences = prefs
                        if (changedNetworkRule) respectNetworkPreference()
                        applyAudioPreferences()
                        active?.let {
                            val target = prefs.speedFor(it.book.itemId)
                            if (player.playbackParameters.speed != target) applySpeed(target)
                        }
                    }
                }
            }
        }
        scope.launch { connectivity.metered.collect { if (it) respectNetworkPreference() } }
        scope.launch {
            connectivity.network.drop(1).collectLatest { network ->
                if (network == null) return@collectLatest
                delay(650)
                val item = active ?: return@collectLatest
                val copy = item.local ?: return@collectLatest
                val result = attempt { downloads.checkPermission(item.connection, copy) }
                if (active !== item) return@collectLatest
                result
                    .onSuccess { item.local = copy.copy(row = it) }
                    .onFailure { error ->
                        if (error is ApiFailure && error.status in listOf(401, 403, 404))
                            fail("此书的下载资格已变更，离线播放已停止")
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

    private val meteredBlocked: Boolean
        get() = preferences.unmeteredStreams && connectivity.metered.value

    private fun applyAudioPreferences() {
        renderers.effect = preferences.soundEffect
        if (player.skipSilenceEnabled != preferences.skipSilence)
            player.skipSilenceEnabled = preferences.skipSilence
    }

    /**
     * Applies equally to the UI, a queue, a headset, Android Auto and widget playback. A cost
     * change stops the streaming source immediately. Do not restart a paused player.
     */
    private fun respectNetworkPreference() {
        if (!meteredBlocked) return
        val current = active ?: return
        val request = lastOpen ?: return
        if (
            current.local != null ||
                current.connection !== accounts.current.value ||
                output.value.error != null ||
                current.book.itemId != request.item ||
                current.session == null
        )
            return
        val at = current.now(player)
        freeze(current, at)
        output.update { it.copy(positionMs = at, playing = false, preparing = "正在检查离线副本") }
        transition {
            val row = dao.download(current.connection.id, current.book.itemId)
            if (active !== current || current.connection !== accounts.current.value)
                return@transition
            if (row?.canSubstitute(current.layout.mediaVersionId) == true) {
                hub.messages.tryEmit("网络计费方式已变化，改用已下载音频")
                open(
                    request.copy(at = at, source = "local", version = row.version),
                    keepClock = true,
                    playOnOpen = wants,
                )
            } else fail(METERED_STREAM_NOTICE)
        }
    }

    fun playById(owner: String, id: String, at: Long? = null, collection: String? = null) {
        if (accounts.current.value?.id != owner) return
        val book = active
        if (book?.book?.itemId == id && book.connection === accounts.current.value) {
            if (collection != null) {
                lastOpen = lastOpen?.copy(collection = collection)
                output.update { it.copy(collectionId = collection) }
                rememberOrder(book)
            }
            if (at == null) play() else seek(at, true)
            return
        }
        open(OpenRequest(id, at, collection = collection))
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
        when (args.getString("action")) {
            "open" -> {
                val item = args.getString("item") ?: return
                val at = args.getLong("at", -1L).takeIf { it >= 0 }
                val request =
                    OpenRequest(
                        item,
                        at,
                        args.getString("source") ?: "auto",
                        args.getString("collection"),
                        args.getString("version"),
                    )
                val current = active
                if (
                    current?.book?.itemId == item &&
                        request.source == "auto" &&
                        current.connection === accounts.current.value &&
                        output.value.error == null &&
                        (request.version == null ||
                            request.version == current.layout.mediaVersionId)
                ) {
                    lastOpen = request.copy(collection = request.collection ?: lastOpen?.collection)
                    output.update { it.copy(collectionId = lastOpen?.collection) }
                    rememberOrder(current)
                    if (at != null) seek(at, true) else play()
                } else open(request)
            }
            "queue" -> {
                if (active?.book?.itemId == args.getString("item") && active != null) {
                    lastOpen = lastOpen?.copy(collection = PLAY_QUEUE)
                    output.update { it.copy(collectionId = PLAY_QUEUE) }
                    active?.let(::rememberOrder)
                }
            }
            "refreshPaused" -> refreshPaused()
            "resume" ->
                if (!wants && output.value.itemId == args.getString("item")) play()
            "toggle" -> if (wants) pause() else play()
            "jump" -> jump(args.getInt("seconds"))
            "chapter" -> chapter(args.getBoolean("next"))
            "seek" -> seek(args.getLong("at"), args.getBoolean("play"))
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
            "timer" ->
                timer(args.getInt("minutes"), args.getInt("chapters"))
            "speed" -> setSpeed(args.getFloat("value"))
        }
    }

    private fun transition(block: suspend () -> Unit) {
        val before = change
        before?.cancel()
        change =
            scope
                .launch(start = CoroutineStart.LAZY) {
                    before?.join()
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

    private fun open(
        request: OpenRequest,
        keepClock: Boolean = false,
        playOnOpen: Boolean? = null,
    ) {
        val connection = accounts.current.value ?: return
        val savedTimer =
            output.value.takeIf {
                it.owner == connection.id &&
                    (keepClock || (it.sleepUntil ?: 0L) > SystemClock.elapsedRealtime())
            }
        val sameTitle = keepClock && savedTimer?.itemId == request.item
        lastOpen = request
        val resume =
            playOnOpen
                ?: (!sameTitle ||
                    savedTimer?.error != null ||
                    wants ||
                    savedTimer?.finished == true)
        wants = resume
        rewindOnResume = false
        pausedSince = if (resume) 0 else SystemClock.elapsedRealtime()
        transition {
            val previous = active
            val stoppingAt = previous?.now(player)
            output.value =
                PlayState(
                    owner = connection.id,
                    openingId = request.item,
                    collectionId = request.collection,
                    playRequested = wants,
                    preparing = "正在打开音频",
                    speed = preferences.speed,
                    sleepUntil = savedTimer?.sleepUntil,
                    sleepChapterLabel = savedTimer?.sleepChapterLabel?.takeIf { sameTitle },
                    finishTimerChapter = preferences.finishTimerChapter,
                    sleepStart = savedTimer?.sleepStart,
                    sleepAtMs = savedTimer?.sleepAtMs?.takeIf { sameTitle },
                    loop = savedTimer?.loop?.takeIf { sameTitle },
                )
            if (previous != null) retire(previous, requireNotNull(stoppingAt))
            currentCoroutineContext().ensureActive()
            check(accounts.current.value === connection) { "账号已切换" }
            preferences = settings.forUser(connection.id).first()
            applyAudioPreferences()
            player.volume = 1f
            val order = preferences.activeOrder?.takeIf { it.bookId == request.item }
            if (request.collection == null && order != null) {
                lastOpen = request.copy(collection = order.collectionId)
                output.update { it.copy(collectionId = order.collectionId) }
            }
            val row = dao.download(connection.id, request.item)
            val local = row?.takeIf {
                it.status == DownloadRow.READY &&
                    (request.source == "local" ||
                        (request.source == "auto" &&
                            (preferences.preferLocal ||
                                connectivity.network.value == null ||
                                meteredBlocked) &&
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
                            online(connection, request)
                            return@transition
                        }
                        throw error
                    }
                offline(connection, request, copy)
            } else {
                val alternative = row?.takeIf {
                    request.source == "auto" && it.canSubstitute(request.version)
                }
                try {
                    online(connection, request, alternative != null)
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
                    offline(connection, request, copy)
                }
            }
        }
    }

    private suspend fun offline(connection: Connection, request: OpenRequest, copy: OfflineCopy) {
        check(request.version == null || request.version == copy.row.version) {
            "离线副本与所选音频版本不同，请重新选择章节"
        }
        val layout = copy.manifest.timeline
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
        val bookmark = copy.serverPosition ?: last ?: start
        val proposed =
            request.at ?: (bookmark.bookMs - preferences.rewindSeconds * 1000L).coerceAtLeast(0)
        val recorder = ProgressRecorder(connection, copy.book, syncBranch, start, queue, sync, hub)
        val book = ActiveBook(connection, copy.book, recorder, copy, null, null, proposed)
        active = book
        val destination = if (request.at == null) autoIntro(book, proposed) else proposed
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
        haveCopy: Boolean = false,
    ) {
        check(!meteredBlocked) { METERED_STREAM_NOTICE }
        val endpoint = connection.media
        val item =
            if (haveCopy)
                withTimeoutOrNull(6500L) { connection.detail(request.item) }
                    ?: throw java.net.SocketTimeoutException()
            else connection.detail(request.item)
        check(item.canListen && item.permissions?.play == true) {
            if (connection.rules.value.webPlayback == false) "站点暂未开放在线播放，请联系站点管理员"
            else item.statusText.ifBlank { "当前账号没有这本书的播放权限" }
        }
        val layout = item.timeline ?: error("此书没有可用音轨")
        output.update { it.copy(book = item, preparing = "正在恢复进度") }
        if (
            request.version != null &&
                request.version != layout.mediaVersionId &&
                request.at != null
        )
            error("音频版本已发生变化，请重新选择章节")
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
        check(!meteredBlocked) { METERED_STREAM_NOTICE }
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
            ActiveBook(connection, book, journal, null, session, receipt, receipt.position.bookMs)
        active = current
        initialize(current, mode(receipt), true)
        val start =
            if (request.at == null)
                (receipt.position.bookMs - preferences.rewindSeconds * 1000L).coerceAtLeast(0)
            else receipt.position.bookMs
        val destination = if (request.at == null) autoIntro(current, start) else start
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
        val order = lastOpen?.collection?.let { ActiveOrder(item.book.itemId, it) }
        if (preferences.activeOrder == order) return
        scope.launch {
            attempt { settings.set(item.connection.id) { it.copy(activeOrder = order) } }
        }
    }

    private fun initialize(item: ActiveBook, source: String, syncable: Boolean) {
        rememberOrder(item)
        val rate = preferences.speedFor(item.book.itemId)
        output.update {
            it.copy(
                book = item.book,
                openingId = null,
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
        val title = item.book.title
        val path = item.book.cover?.url
        item.artworkJob?.cancel()
        item.artworkJob = scope.launch {
            val bytes = attempt {
                withContext(Dispatchers.IO) {
                    val original = attempt {
                        val local = item.local?.row?.let { downloads.storage.cover(it) }
                        when {
                            local != null && local.length() in 1L..MediaCover.maxInput.toLong() ->
                                local.readBytes()
                            item.local != null || path == null -> null
                            else -> {
                                val request =
                                    Request.Builder()
                                        .url(resourceUrl(item.connection.site, "$path/240"))
                                        .build()
                                item.connection.http.newCall(request).execute().use { reply ->
                                    if (reply.isSuccessful)
                                        reply.peekBody(MediaCover.maxInput + 1L).bytes()
                                    else null
                                }
                            }
                        }
                    }
                        .getOrNull()
                    ensureActive()
                    MediaCover.metadata(title, original)
                }
            }
                .getOrNull()
            if (
                active === item &&
                    item.book.title == title &&
                    item.connection === accounts.current.value
            ) {
                item.artwork = bytes
                item.metadataIndex = -2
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
        val chapter = item.layout.chapter(position)
        if (position != chapter.startMs) return position
        return introTarget(chapter, skip.introSeconds, skip.outroSeconds, position)
    }

    private fun metadata(item: ActiveBook, ms: Long): MediaMetadata {
        val chapter = item.layout.chapter(ms).title.ifBlank { item.book.title }
        val credits =
            listOf(item.book.authorLine, item.book.narratorLine)
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(" · ")
        val subtitle =
            if (chapter == item.book.title) credits.ifBlank { "Audnext" } else item.book.title
        return MediaMetadata.Builder()
            .setTitle(chapter)
            .setAlbumTitle(item.book.title)
            .setArtist(subtitle)
            .setAlbumArtist(credits)
            .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK_CHAPTER)
            .apply {
                item.artwork?.let { setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) }
            }
            .build()
    }

    private suspend fun onlineWindow(
        item: ActiveBook,
        at: Long,
        force: Boolean = false,
        queued: Boolean = false,
    ): PlaybackWindow {
        check(!meteredBlocked) { METERED_STREAM_NOTICE }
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
        val media = MediaItem.Builder().setMediaId("${item.connection.id}|${item.book.itemId}")
        val factory: MediaSource.Factory
        val local = item.local
        if (local != null) {
            require(local.row.valid()) { "离线许可已到期，请联网更新" }
            val track = item.layout.tracks[item.layout.trackIndex(at)]
            val file = downloads.verifiedTrack(local, track.trackId)
            media.setUri(Uri.fromFile(file)).setMimeType(local.entry(track.trackId).contentType)
            factory = DefaultMediaSourceFactory(DefaultDataSource.Factory(context))
        } else {
            check(!meteredBlocked) { METERED_STREAM_NOTICE }
            val endpoint = item.connection.media
            val resource = requireNotNull(window.resource)
            val mime =
                if (resource.kind == "manifests") MimeTypes.APPLICATION_M3U8
                else resource.contentType
            media.setUri(resourceUrl(endpoint.origin, resource.url)).setMimeType(mime)
            factory = DefaultMediaSourceFactory(OkHttpDataSource.Factory(endpoint.client))
        }
        val source = factory.createMediaSource(media.setMediaMetadata(metadata(item, at)).build())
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
        if (item.local == null) check(!meteredBlocked) { METERED_STREAM_NOTICE }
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
        if (output.value.sleepAtMs?.let { it <= item.limit } == true) return false
        if (output.value.loop?.let { it.end <= item.limit } == true) return false
        if (item.connection !== accounts.current.value || item.local == null && meteredBlocked)
            return false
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
        player.pause()
        player.stop()
        player.clearMediaItems()
    }

    private suspend fun retire(item: ActiveBook, ms: Long) =
        withContext(NonCancellable) {
            active = null
            item.licenseObserver?.cancel()
            item.artworkJob?.cancel()
            cancelNext(item)
            item.loaded = false
            player.pause()
            player.stop()
            player.clearMediaItems()
            item.journal.close(ms)
            item.journal.drain()
            item.session?.let { sessions.close(item.connection, it) }
        }

    fun play() {
        val item = active
        if (output.value.error != null || output.value.finished) {
            val request = lastOpen ?: return
            val start = if (output.value.finished) 0L else item?.now(player) ?: request.at
            open(request.copy(at = start))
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
        wants = false
        lastOpen = null
        transition {
            active?.let { retire(it, it.now(player)) }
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
            it.copy(playing = false, playRequested = false, error = text, preparing = null)
        }
        hub.messages.tryEmit(text)
    }

    private fun repeatSegment(loop: ListeningLoop) {
        val item = active ?: return
        if (!item.loaded || !loop.validFor(item.layout.durationMs)) {
            hub.messages.tryEmit("请选择至少两秒的有效片段")
            return
        }
        if (output.value.sleepAtMs != null) timer(0, 0)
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
            val to = ms.coerceIn(0L, layout.durationMs)
            val request = lastOpen?.copy(at = to) ?: return
            lastOpen = request
            if (startPlaying) open(request) else output.update { it.copy(positionMs = to) }
            return
        }
        val to = ms.coerceIn(0, item.layout.durationMs)
        if (output.value.error != null || output.value.finished) {
            lastOpen?.let { open(it.copy(at = to)) }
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
                sleepAtMs = chapters.takeIf { it > 0 }?.let { timeline.endAfter(at, it) },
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
        val onBoundary = at > 0L && item.layout.chapter(at - 1L).endMs == at
        if (
            clockEnded && wants && snapshot.finishTimerChapter && !onBoundary && at < item.layout.durationMs
        ) {
            timer(0, 1, preserveStart = true)
            return false
        }
        val limit = snapshot.sleepAtMs
        if (clockEnded || (limit != null && at >= limit)) {
            rememberBedtime(snapshot, limit ?: at)
            pause()
            timer(0, 0)
            if (limit != null && at > limit && limit < item.layout.durationMs)
                seek(limit)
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
                connectivity.network.value == null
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
                val resume = request.copy(at = null)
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
                    media.buildUpon().setMediaMetadata(metadata(item, at)).build(),
                )
            }
        }
        if (player.isPlaying) {
            item.position = at
            if (now - item.stableSince >= 15_000L) item.retryCount = 0
            item.journal.tick(at)
            if (repeatReached(at)) return
            if ((item.limit - at) <= (35_000L * output.value.speed).toLong()) prepareNext(item, at)
            val rule = preferences.skip[item.book.itemId]?.takeIf { output.value.loop == null }
            if (rule != null && index >= 0 && item.limit > at) {
                val chapter = item.layout.sections[index]
                if (index != item.lastSection) {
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
                        chapter.endMs - at <= rule.outroSeconds * 1000L &&
                        chapter.endMs < item.layout.durationMs
                ) {
                    if (!timerReached(item, chapter.endMs))
                        seek(autoIntro(item, chapter.endMs))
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
            if (connectivity.network.value != null) {
                withTimeoutOrNull(3_500L) { attempt { sync.flush(connection) } }
            }
        }
        if (continuous && wants) {
            val next = attempt {
                if (request?.collection != null) {
                    val ids = lists.load(connection, request.collection).content.items
                    val i = ids.indexOfFirst { it.itemId == item.book.itemId }
                    if (i >= 0)
                        ids.drop(i + 1).firstOrNull { it.preview?.hasAudio != false }?.itemId
                    else null
                } else {
                    val api = connection.reader
                    val series = item.book.series.firstOrNull { it.volume != null }
                    if (series == null) null
                    else {
                        val online =
                            if (connectivity.network.value != null)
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
                }
            }
                .getOrNull()
            if (next != null && wants) {
                open(OpenRequest(next, collection = request?.collection), keepClock = true)
                return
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
                (transportLost || connectivity.network.value == null) && request?.source == "auto"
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
            if (connectivity.network.value == null) {
                output.update { it.copy(preparing = "等待网络恢复") }
                val network =
                    withTimeoutOrNull(90_000) { connectivity.network.first { it != null } }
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
        player.removeListener(this)
        player.release()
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
