package com.audnext.reader.feature

import android.net.Network
import com.audnext.reader.data.Connection
import com.audnext.reader.data.Preferences
import com.audnext.reader.domain.Entry
import com.audnext.reader.domain.LibraryHome
import com.audnext.reader.domain.NotificationList
import com.audnext.reader.domain.Page
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.*

internal data class ReaderSession(
    val connection: Connection,
    val preferences: Preferences,
    val changes: ReaderChanges,
    val feed: HomeFeed,
)

/** One live query. Leaving a tab does not cancel its read or restart a recently completed GET. */
internal class HomeRead<T>(
    private val scope: CoroutineScope,
    private val clock: TimeSource = TimeSource.Monotonic,
) {
    val data = Load<T>()
    private var revision = -1
    private var signal: Any? = null
    private var request: Job? = null
    private var success: TimeMark? = null
    val fresh
        get() =
            !data.busy && revision == data.nonce &&
                success?.let { it.elapsedNow() < 30.seconds } == true

    // The first call precedes publication to the UI. Later calls are confined to Main.
    // A manual reload or a new signal always takes precedence.
    fun read(refresh: Any?, block: suspend () -> T) {
        if (signal == refresh && (fresh || (revision == data.nonce && request?.isActive == true)))
            return
        request?.cancel()
        revision = data.nonce
        signal = refresh
        success = null
        request = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            data.run { withContext(Dispatchers.IO) { block() } }
            if (data.failure == null && revision == data.nonce) success = clock.markNow()
        }
    }
}

/** Bound to one connection and library. Start the two first-screen reads before composing the UI. */
internal class HomeFeed(
    parent: CoroutineScope,
    private val connection: Connection,
    val library: String?,
) {
    private val scope = CoroutineScope(parent.coroutineContext + Job(parent.coroutineContext.job))
    private val overview = HomeRead<LibraryHome>(scope)
    private val resume = HomeRead<Page<Entry>>(scope)
    val home = overview.data
    val recent = resume.data
    // The shelf spans all libraries and owns its own page size and cursor.
    val shelfPreview
        get() = if (library == null && resume.fresh) recent.value?.items else null
    val inbox = HomeRead<NotificationList>(scope)
    val permission = HomeRead<Unit>(scope)
    private val warmed = mutableSetOf<Pair<String, Boolean>>()

    private fun warm(path: String?, large: Boolean = false) {
        if (path == null) return
        scope.launch {
            if (warmed.add(path to large)) connection.warmCover(path, large)
        }
    }

    fun loadHome(network: Network?, listening: List<Int>) {
        val first = home.value == null
        overview.read(network to listening) {
            check(network != null) { "当前网络已断开" }
            connection.reader.home(library).also { result ->
                if (first) {
                    result.recentlyAdded.take(4).forEach { warm(it.cover?.url) }
                    warm(result.recentlyAdded.firstOrNull { it.canListen }?.cover?.url, large = true)
                }
            }
        }
    }

    fun loadRecent(network: Network?, listening: List<Int>, revision: Int) {
        val first = recent.value == null
        resume.read(listOf(network, listening, revision)) {
            check(network != null) { "当前网络已断开" }
            connection.reader.recent(library, 12).also { result ->
                if (first) {
                    result.items.take(4).forEach { warm(it.preview?.coverUrl) }
                    warm(result.items.firstOrNull()?.preview?.coverUrl, large = true)
                }
            }
        }
    }

    fun cancel() = scope.cancel()
}
