package com.audnext.reader.playback

import com.audnext.reader.core.json
import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import com.audnext.reader.sync.Queue
import com.audnext.reader.sync.SyncEngine
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLException
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString

@Singleton
class SessionApi
@Inject
constructor(
    private val queue: Queue,
    private val sync: SyncEngine,
    private val dao: ReaderDao,
) {
    private val process = newId()
    private val cleanup = Mutex()

    /**
     * A new process has no player for a previous request. Reclaim its server slot, even when the
     * original response was lost and only the idempotency key is available.
     */
    suspend fun recover(connection: Connection) = cleanup.withLock {
        val owner = connection.id
        val pending = dao.abandoned(owner, process)
        if (pending.isEmpty()) return@withLock
        val api = connection.reader
        for (ticket in pending) {
            try {
                if (ticket.sessionId != null) api.close(ticket.sessionId)
                else api.cancel(json.decodeFromString(ticket.request), ticket.commandId)
            } catch (e: ApiFailure) {
                if (e.status !in listOf(404, 410)) continue
            }
            dao.dropTicket(owner, ticket.commandId)
        }
    }

    suspend fun create(
        connection: Connection,
        request: CreateSession,
        offline: Boolean = false,
    ): Playback {
        val api = connection.reader
        attempt { withTimeoutOrNull(5000) { recover(connection) } }
        val key = newId()
        val ticket = PlaybackTicket(connection.id, key, json.encodeToString(request), process)
        dao.put(ticket)
        val result =
            try {
                repeatCommand { api.create(request, key) }
            } catch (e: Exception) {
                withContext(NonCancellable) {
                    val rejected = e is ApiFailure && e.status in 400..499
                    val cancelled =
                        rejected ||
                            withTimeoutOrNull(4000) {
                                attempt { api.cancel(request, key) }.isSuccess
                            } == true
                    if (cancelled) dao.dropTicket(connection.id, key)
                    else dao.put(ticket.copy(processId = "unknown"))
                }
                throw e
            }
        try {
            val session = result.session
            dao.put(ticket.copy(sessionId = session.sessionId))
            check(
                session.itemId == request.itemId &&
                    session.deviceId == request.deviceId &&
                    session.mediaVersionId == result.timeline.mediaVersionId
            )
            result.timeline.validate()
            queue.open(connection.id, session)
            if (offline) close(connection, session)
            return result
        } catch (e: Exception) {
            withContext(NonCancellable) {
                val closed =
                    withTimeoutOrNull(5000) {
                        attempt { api.close(result.session.sessionId) }.isSuccess
                    }
                if (closed == true) dao.dropTicket(connection.id, key)
                else
                    dao.put(
                        ticket.copy(processId = "unknown", sessionId = result.session.sessionId)
                    )
            }
            throw e
        }
    }

    // Only repeat operations whose caller supplied a stable command key and body.
    private suspend fun <T> repeatCommand(prefetch: Boolean = false, send: suspend () -> T): T {
        var retries = 0
        while (true) {
            try {
                return send()
            } catch (error: IOException) {
                val wait = retryDelay(error, retries, prefetch) ?: throw error
                retries++
                delay(wait)
            }
        }
    }

    suspend fun renew(api: ReaderApi, id: String): Session {
        val key = newId()
        return repeatCommand { api.renew(id, key) }
            .also {
                check(it.sessionId == id && it.state == "active") { "播放会话已结束，请重新播放" }
            }
    }

    suspend fun ready(
        api: ReaderApi,
        first: Playback,
        prefetch: Boolean = false,
        onWait: (String) -> Unit,
    ): Playback {
        var current = first
        while (current.state == "preparing") {
            onWait(if (current.mode == "remux") "正在准备音轨" else "服务器正在转码")
            delay(current.retryAfterSeconds.coerceIn(1, 120) * 1000L)
            val session = current.session
            if (session.activeUntilMillis <= System.currentTimeMillis() + 15_000) {
                renew(api, session.sessionId)
            }
            current =
                repeatCommand(prefetch) { api.target(first.session.sessionId, first.targetId) }
            check(
                current.targetId == first.targetId &&
                    current.session.sessionId == first.session.sessionId
            )
        }
        check(current.state == "ready") { "音频暂不可用" }
        return current
    }

    suspend fun select(
        api: ReaderApi,
        session: Session,
        point: Position,
        ifTargetId: String? = null,
        forceTranscode: Boolean = false,
    ): Playback {
        val target = session.targetRequest(point, ifTargetId, forceTranscode)
        val key = newId()
        return try {
            repeatCommand(prefetch = ifTargetId != null) {
                api.select(session.sessionId, target, key)
            }
        } catch (e: ApiFailure) {
            if (e.code != "SESSION_SUSPENDED") throw e
            renew(api, session.sessionId)
            repeatCommand(prefetch = ifTargetId != null) {
                api.select(session.sessionId, target, key)
            }
        }
    }

    suspend fun close(connection: Connection, session: Session) {
        queue.modify(connection.id, session.branchId) { it.copy(needsClose = true) }
        dao.dropSession(connection.id, session.sessionId)
        val success =
            withTimeoutOrNull(4500) {
                attempt { connection.reader.close(session.sessionId) }.isSuccess
            } ?: false
        if (success) queue.modify(connection.id, session.branchId) { it.copy(needsClose = false) }
        else sync.schedule(connection.id)
    }
}

// A queued request still has buffered audio to play. Allow two more attempts
// for a short transport interruption, cancelled with the prefetch coroutine.
// Foreground calls and quota responses keep their original single retry.
internal fun retryDelay(error: IOException, retries: Int, prefetch: Boolean): Long? {
    if (error is SSLException || retries !in 0..2) return null
    if (retries > 0 && (!prefetch || !error.transportUnavailable())) return null
    val minimum =
        when (retries) {
            0 -> 450L
            1 -> 1_500L
            else -> 3_000L
        }
    if (error !is ApiFailure) return minimum
    if (error.status !in listOf(408, 429, 502, 503, 504)) return null
    if (error.status == 429 && error.retryAfterSeconds == null) return null
    val seconds = error.retryAfterSeconds ?: 1
    if (seconds !in 0L..12L) return null
    val requested = seconds * 1_000L
    return if (retries == 0) requested else maxOf(requested, minimum)
}
