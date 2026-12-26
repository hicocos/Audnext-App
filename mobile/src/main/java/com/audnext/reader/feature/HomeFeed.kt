package com.audnext.reader.feature

import android.net.Network
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.audnext.reader.data.Connection
import com.audnext.reader.data.HomePreview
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
    private val settled: (Load<T>) -> Unit = {},
) {
    val data = Load<T>()
    private var revision = -1
    private var signal: Any? = null
    private var request: Job? = null
    private var success: TimeMark? = null
    val fresh
        get() =
            !data.busy &&
                revision == data.nonce &&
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
        request =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                data.run { withContext(Dispatchers.IO) { block() } }
                if (revision == data.nonce) {
                    if (data.failure == null) success = clock.markNow()
                    settled(data)
                }
            }
    }
}

/**
 * Bound to one connection and library. Start the two first-screen reads before composing the UI.
 */
internal class HomeFeed(
    parent: CoroutineScope,
    private val connection: Connection,
    val library: String?,
) {
    private val scope = CoroutineScope(parent.coroutineContext + Job(parent.coroutineContext.job))
    private val cacheIO = Dispatchers.IO.limitedParallelism(1)
    private var restored = false
    var preview by mutableStateOf<HomePreview?>(null)
        private set

    private fun discardPreview() {
        preview = null
        scope.launch(cacheIO) { connection.homeCache.clear() }
    }

    private val overview =
        HomeRead<LibraryHome>(scope) { result ->
            val failure = result.failure
            if (failure?.invalidatesContent() == true) discardPreview()
            else if (failure == null) {
                preview = null
                result.value?.let { value ->
                    warmArrivals(value)
                    scope.launch(cacheIO) { connection.homeCache.save(library, value) }
                }
            }
        }
    private val resume =
        HomeRead<Page<Entry>>(scope) {
            if (it.failure?.invalidatesContent() == true) discardPreview()
        }
    val home = overview.data
    val recent = resume.data
    // The shelf spans all libraries and owns its own page size and cursor.
    val shelfPreview
        get() = if (library == null && resume.fresh) recent.value?.items else null

    val inbox = HomeRead<NotificationList>(scope)
    val permission = HomeRead<Unit>(scope)
    private val warmed = mutableSetOf<Pair<String, Boolean>>()
    private var arrivals = emptyList<String>()

    private fun warm(path: String?, large: Boolean = false) {
        if (path == null) return
        scope.launch {
            if (warmed.add(path to large)) connection.warmCover(path, large)
        }
    }

    private fun warmArrivals(result: LibraryHome) {
        // Start with the confirmed response, before Compose measures the nested row.
        // A book already featured above the row needs the larger cover instead.
        val highlight = result.recentlyAdded.firstOrNull { it.canListen }
        val lead = recent.value?.items?.firstOrNull()?.itemId
        if (lead == null) warm(highlight?.cover?.url, large = true)
        val featured = lead ?: highlight?.itemId?.takeUnless { recent.busy }
        val paths =
            result.recentlyAdded
                .asSequence()
                .filterNot { it.itemId == featured }
                .take(3)
                .mapNotNull { it.cover?.url }
                .distinct()
                .toList()
        if (paths == arrivals) return
        arrivals = paths
        paths.forEach { path ->
            scope.launch { connection.warmCover(path, large = false, prefetch = true) }
        }
    }

    fun loadHome(network: Network?, signal: List<Int>) {
        overview.read(network to signal) {
            check(network != null) { "当前网络已断开" }
            connection.reader.home(library)
        }
        if (network != null && !restored) {
            restored = true
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                val cached = withContext(cacheIO) { connection.homeCache.read(library) }
                if (
                    cached != null &&
                        home.busy &&
                        home.value == null &&
                        home.failure == null &&
                        recent.failure?.invalidatesContent() != true &&
                        connection.network.value == network
                ) {
                    preview = cached
                    cached.recentlyAdded.take(4).forEach { warm(it.cover?.url) }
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
