package com.audnext.reader.feature

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.audnext.reader.data.ApiFailure
import com.audnext.reader.data.BookDetailCache
import com.audnext.reader.data.Connection
import com.audnext.reader.domain.Book
import com.audnext.reader.domain.Card

// Keep only what the reader just saw, scoped to the destination and the live login.
// A player or a download can also be the source, so do not retain its timeline or grants.
internal class AlbumPreview : ViewModel() {
    private var selection by mutableStateOf<Pair<Connection, Book>?>(null)

    fun select(owner: Connection, book: Book?) {
        selection = book?.let { owner to it.albumPreview() }
    }

    fun forReader(owner: Connection): Book? = selection?.takeIf { it.first === owner }?.second
}

internal fun Book.albumPreview() =
    Book(
        itemId = itemId,
        title = title,
        libraryId = libraryId,
        cover = cover,
        mediaVersionId = mediaVersionId ?: timeline?.mediaVersionId,
        durationMs = durationMs ?: timeline?.durationMs,
        card =
            Card(
                authors = card?.authors ?: authors.map { it.name },
                narrators = card?.narrators ?: narrators.map { it.name },
            ),
    )

@Composable
internal fun cachedAlbum(cache: BookDetailCache, id: String): Load<Book?> {
    val saved = remember(cache, id) { Load<Book?>().apply { cache.peek(id)?.let(::replace) } }
    LaunchedEffect(saved) {
        if (saved.busy) saved.run { cache.restore(id) }
    }
    return saved
}

internal class AlbumContent(
    id: String,
    preview: Book?,
    detail: Load<Book>,
    local: Load<Book?>,
    validCopy: Boolean,
    cached: Load<Book?>? = null,
) {
    private val allowCopy = (detail.failure as? ApiFailure)?.temporary != false
    private val loading = detail.busy || (allowCopy && (local.busy || cached?.busy == true))
    private val card = preview?.takeIf { it.itemId == id }
    // Only a live result or a valid offline copy can enable actions on this page.
    val book = detail.value ?: local.value?.takeIf { allowCopy && validCopy }
    val display =
        book
            ?: cached?.value?.takeIf {
                allowCopy &&
                    it.itemId == id &&
                    (card?.libraryId.isNullOrBlank() || card?.libraryId == it.libraryId) &&
                    (card?.mediaVersionId == null || card.mediaVersionId == it.mediaVersionId)
            }
    val failed = display == null && !loading
    val header = display ?: card?.takeIf { loading && allowCopy }
}
