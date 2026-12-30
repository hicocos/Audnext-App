package com.audnext.reader.feature

import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.audnext.reader.data.ApiFailure
import com.audnext.reader.data.attempt
import com.audnext.reader.data.explain
import com.audnext.reader.domain.Page
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

// A temporary failure may leave the current screen in place. A definitive loss of
// access or a deleted resource must also remove the last successful result.
internal fun Throwable.invalidatesContent() =
    this is ApiFailure && status in listOf(401, 403, 404, 410)

@Stable
class Load<T> {
    var failure by mutableStateOf<Throwable?>(null)
        private set

    var value by mutableStateOf<T?>(null)
        private set

    var busy by mutableStateOf(true)
        private set

    val error
        get() = failure?.explain()

    internal var nonce by mutableIntStateOf(0)
        private set

    fun reload() {
        nonce++
    }

    private var serial = 0L

    internal fun replace(data: T) {
        serial++
        value = data
        failure = null
        busy = false
    }

    internal suspend fun run(block: suspend () -> T) {
        val request = nonce
        val token = ++serial
        busy = true
        val response = attempt { block() }
        currentCoroutineContext().ensureActive()
        if (request != nonce || token != serial) return
        response.onSuccess(::replace).onFailure {
            if (it.invalidatesContent()) value = null
            failure = it
            busy = false
        }
    }
}

// A single entry per named resource, owned by its navigation destination. Switching
// accounts, books or queries drops the previous result. No data is saved to a Bundle.
internal class LoadSlot<T> : ViewModel() {
    private var query: List<Any?>? = null
    private var state = Load<T>()
    private var request: Job? = null
    private var signal: Pair<Int, Any?>? = null

    fun select(keys: List<Any?>): Load<T> {
        if (keys != query) {
            request?.cancel()
            state = Load()
            query = keys
        }
        return state
    }

    // A recreated composition can rejoin a pending GET. A retry, new refresh signal,
    // different query or popped destination must still cancel the previous read.
    fun start(result: Load<T>, refresh: Any?, block: suspend () -> T) {
        if (result !== state) return
        val next = result.nonce to refresh
        if (signal == next && request?.isActive == true) return
        request?.cancel()
        signal = next
        request = viewModelScope.launch { result.run(block) }
    }
}

@Composable
fun <T> fetch(
    vararg keys: Any?,
    refresh: Any? = Unit,
    slot: String? = null,
    retainInFlight: Boolean = false,
    block: suspend () -> T,
): Load<T> {
    val store = slot?.let { viewModel<LoadSlot<T>>(key = "load-$it") { LoadSlot<T>() } }
    val result =
        if (store == null) remember(*keys) { Load<T>() }
        else {
            val owner = reader.connection
            remember(store, owner, *keys) { store.select(listOf(owner, *keys)) }
        }
    LaunchedEffect(result, result.nonce, refresh) {
        if (retainInFlight && store != null) store.start(result, refresh, block)
        else result.run(block)
    }
    return result
}

@Stable
class Pager<T> {
    var items by mutableStateOf<List<T>>(emptyList())
        private set

    var busy by mutableStateOf(true)
        private set

    var error by mutableStateOf<String?>(null)
        private set

    var cursor by mutableStateOf<String?>(null)
        private set

    internal var nonce by mutableIntStateOf(0)
        private set

    private var completed = -1
    private var serial = 0L
    private var signal: Any? = Unit
    private var replacing = false
    private var manual by mutableStateOf(false)
    val refreshing
        get() = busy && manual

    private var depth by mutableIntStateOf(0)
    val initialized
        get() = depth > 0

    private val ids = hashSetOf<Any>()
    private val cursors = hashSetOf<String>()

    private fun reset() {
        depth = 0
        ids.clear()
        cursors.clear()
        items = emptyList()
        cursor = null
    }

    internal fun accept(after: String?, page: Page<T>, identity: (T) -> Any) =
        publish(after, listOf(page), identity)

    private fun publish(after: String?, batch: List<Page<T>>, identity: (T) -> Any) {
        if (after == null) {
            ids.clear()
            cursors.clear()
        }
        var next: String? = null
        val merged = buildList {
            if (after != null) addAll(items)
            for (page in batch) {
                page.items.filterTo(this) { ids.add(identity(it)) }
                next = page.nextCursor?.takeIf { it.isNotBlank() && cursors.add(it) }
            }
        }
        // One list assignment even for a multi-page refresh, with no empty intermediate state.
        items = merged
        cursor = next
        depth = if (after == null) batch.size else depth + batch.size
    }

    fun more() {
        if (!busy && (cursor != null || error != null)) {
            busy = true
            nonce++
        }
    }

    fun refresh() {
        manual = true
        replacing = true
        busy = true
        nonce++
    }

    internal suspend fun run(
        refresh: Any?,
        identity: (T) -> Any,
        block: suspend (String?) -> Page<T>,
    ) {
        val request = nonce
        if (completed == request && signal == refresh) return
        if (signal != refresh) replacing = true
        // A cancelled read must remain pending when the route is resumed.
        val token = ++serial
        completed = -1
        busy = true
        val after = if (replacing) null else cursor
        // Stage every previously loaded page. Publishing just the first page would
        // remove the scroll anchor for readers further down the list.
        val response = attempt {
            val batch = mutableListOf<Page<T>>()
            val seen = hashSetOf<String>()
            var next = after
            val count = if (replacing) depth.coerceAtLeast(1) else 1
            do {
                val page = block(next)
                currentCoroutineContext().ensureActive()
                if (request != nonce || token != serial) return
                batch += page
                next = page.nextCursor?.takeIf { it.isNotBlank() && seen.add(it) }
            } while (batch.size < count && next != null)
            batch
        }
        currentCoroutineContext().ensureActive()
        if (request != nonce || token != serial) return
        response
            .onSuccess { batch ->
                publish(after, batch, identity)
                replacing = false
                error = null
            }
            .onFailure {
                if (it.invalidatesContent()) reset()
                error = it.explain()
            }
        manual = false
        signal = refresh
        completed = request
        busy = false
    }
}

internal class PagerSlot<T> : ViewModel() {
    private var query: List<Any?>? = null
    private var state = Pager<T>()

    fun select(keys: List<Any?>): Pager<T> {
        if (keys != query) {
            state = Pager()
            query = keys
        }
        return state
    }
}

@Composable
fun <T> pages(
    slot: String,
    vararg keys: Any?,
    refresh: Any? = Unit,
    identity: (T) -> Any,
    block: suspend (String?) -> Page<T>,
): Pager<T> {
    val owner = reader.connection
    val store = viewModel<PagerSlot<T>>(key = "pages-$slot") { PagerSlot<T>() }
    val result = remember(store, owner, *keys) { store.select(listOf(owner, *keys)) }
    LaunchedEffect(result, result.nonce, refresh) { result.run(refresh, identity, block) }
    return result
}
