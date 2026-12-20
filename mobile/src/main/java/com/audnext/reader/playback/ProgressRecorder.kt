package com.audnext.reader.playback

import android.os.SystemClock
import com.audnext.reader.data.Connection
import com.audnext.reader.data.attempt
import com.audnext.reader.domain.Book
import com.audnext.reader.domain.Position
import com.audnext.reader.sync.EventPoint
import com.audnext.reader.sync.Queue
import com.audnext.reader.sync.SyncEngine
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

/** Called on the player's looper. Listen time excludes buffering, seeks and pauses. */
internal class ProgressRecorder(
    private val owner: Connection,
    private val book: Book,
    private val branch: String?,
    start: Position,
    queue: Queue,
    sync: SyncEngine,
    hub: PlaybackHub,
) {
    private data class Write(val events: List<EventPoint>, val flush: Boolean, val recordedAt: Long)

    private val channel = Channel<Write>(Channel.UNLIMITED)
    private val timeline = requireNotNull(book.timeline)
    private var last = start
    private var since: Long? = null
    private var lastSentAt = 0L
    private val writer =
        CoroutineScope(Dispatchers.IO).launch {
            for (write in channel) {
                attempt { queue.record(owner.id, book, branch, write.events, write.recordedAt) }
                    .onSuccess {
                        if (branch != null) {
                            if (write.flush) sync.sendSoon(owner) else sync.schedule(owner.id, 25)
                        }
                    }
                    .onFailure { hub.messages.tryEmit("收听进度没有写入，请检查本机存储空间") }
            }
        }

    fun start(at: Long) {
        if (since != null) return
        since = SystemClock.elapsedRealtime()
        last = timeline.position(at)
        send(listOf(EventPoint("play", last)))
    }

    fun tick(at: Long) {
        val elapsed = since ?: return
        if (SystemClock.elapsedRealtime() - elapsed >= 10_000) cut(at)
    }

    fun cut(at: Long, action: String? = null) {
        val now = SystemClock.elapsedRealtime()
        val time = since?.let { (now - it).coerceAtLeast(1) }
        val point = timeline.position(at)
        val events = mutableListOf<EventPoint>()
        if (time != null && point.bookMs > last.bookMs) {
            // A delayed OS callback can cover several protocol intervals. Split both clocks proportionally.
            val parts = ((time + 119999) / 120000).coerceAtMost(point.bookMs - last.bookMs)
            var prior = 0L
            for (i in 1..parts) {
                val end = timeline.position(last.bookMs + (point.bookMs - last.bookMs) * i / parts)
                val t = time * i / parts
                events += EventPoint("listen", end, (t - prior).coerceIn(1, 120000))
                prior = t
            }
        }
        if (action != null) events += EventPoint(action, point)
        if (action != null || events.isNotEmpty()) last = point
        if (action == "pause" || action == "stop") since = null else if (since != null) since = now
        if (events.isNotEmpty()) send(events, action == "pause" || action == "stop")
    }

    fun seek(to: Long) {
        last = timeline.position(to)
        if (since != null) since = SystemClock.elapsedRealtime()
        send(listOf(EventPoint("seek", last)))
    }

    private fun send(events: List<EventPoint>, force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        val flush = force || now - lastSentAt >= 25_000
        if (flush) lastSentAt = now
        channel.trySend(Write(events, flush, System.currentTimeMillis()))
    }

    fun close(at: Long) {
        cut(at, "stop")
        channel.close()
    }

    suspend fun drain() = writer.join()
}
