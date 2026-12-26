package com.audnext.reader.feature

import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.audnext.reader.data.ApiFailure
import com.audnext.reader.domain.Page
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal const val CATALOG_PAGE_SIZE = 24

/** Only the current page and its opaque cursor trail live in the navigation entry. */
@Stable
internal class CatalogPages<T> {
    private data class Window<T>(val trail: List<String>, val page: Page<T>)

    private val data = Load<Window<T>>()
    private val trail
        get() = data.value?.trail.orEmpty()

    private val page
        get() = data.value?.page

    private var target = emptyList<String>()
    private var numbered = true
    private var completed by mutableIntStateOf(-1)
    private var signal: Any? = Unit

    val nonce
        get() = data.nonce

    val busy
        get() = data.busy || nonce != completed

    val error
        get() = data.error

    val items
        get() = page?.items.orEmpty()

    val number
        get() = page?.currentPage?.takeIf { it > 0 } ?: (trail.size + 1)

    val total
        get() = page?.totalPages?.takeIf { it >= number }

    val canGoBack
        get() = trail.isNotEmpty()

    private val nextCursor
        get() = page?.nextCursor?.takeIf { it.isNotBlank() && it !in trail }

    val canGoForward
        get() = nextCursor != null

    val refreshing
        get() = busy && target == trail && items.isNotEmpty()

    private fun request(destination: List<String>) {
        if (busy) return
        target = destination
        data.reload()
    }

    fun next() {
        nextCursor?.let { request(trail + it) }
    }

    fun previous() {
        if (canGoBack) request(trail.dropLast(1))
    }

    fun refresh() = request(trail)

    fun retry() = request(target)

    internal suspend fun run(
        refresh: Any?,
        identity: (T) -> Any,
        block: suspend (cursor: String?, includeTotal: Boolean?) -> Page<T>,
    ) {
        val request = nonce
        if (completed == request && signal == refresh) return
        // A cancelled read is still pending when the detail screen is popped.
        completed = -1
        if (signal != refresh) target = trail
        val destination = target
        data.run {
            suspend fun fetch(after: String?): Page<T> {
                try {
                    return block(after, true.takeIf { numbered })
                } catch (failure: ApiFailure) {
                    // Older servers with strict query parsing may reject include_total.
                    if (!numbered || after != null || failure.status != 400) throw failure
                    return block(null, null).also { numbered = false }
                }
            }

            val cursor = destination.lastOrNull()
            val result =
                try {
                    fetch(cursor)
                } catch (failure: ApiFailure) {
                    if (cursor == null || failure.status != 400) throw failure
                    null
                }
            // An edited/deleted anchor can cause a 400 (books) or an empty page (people).
            // Restart once, without walking every cursor or keeping an orphaned last page.
            val restart = cursor != null && result?.items.isNullOrEmpty()
            val page = if (restart) fetch(null) else checkNotNull(result)
            Window(
                if (restart) emptyList() else destination,
                page.copy(items = page.items.distinctBy(identity)),
            )
        }
        currentCoroutineContext().ensureActive()
        if (nonce != request) return
        if (data.failure == null || data.value == null) target = trail
        signal = refresh
        completed = request
    }
}

internal class CatalogSlot<T> : ViewModel() {
    private var query: List<Any?>? = null
    private var state = CatalogPages<T>()

    fun select(keys: List<Any?>): CatalogPages<T> {
        if (keys != query) {
            state = CatalogPages()
            query = keys
        }
        return state
    }
}

@Composable
internal fun <T> catalogPages(
    slot: String,
    vararg keys: Any?,
    refresh: Any?,
    identity: (T) -> Any,
    block: suspend (String?, Boolean?) -> Page<T>,
): CatalogPages<T> {
    val owner = reader.connection
    val store = viewModel<CatalogSlot<T>>(key = "catalog-$slot") { CatalogSlot<T>() }
    val result = remember(store, owner, *keys) { store.select(listOf(owner, *keys)) }
    LaunchedEffect(result, result.nonce, refresh) { result.run(refresh, identity, block) }
    return result
}
