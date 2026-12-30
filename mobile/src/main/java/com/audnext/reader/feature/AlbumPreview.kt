package com.audnext.reader.feature

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.audnext.reader.data.ApiFailure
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
        cover = cover,
        mediaVersionId = mediaVersionId ?: timeline?.mediaVersionId,
        durationMs = durationMs ?: timeline?.durationMs,
        card =
            Card(
                authors = card?.authors ?: authors.map { it.name },
                narrators = card?.narrators ?: narrators.map { it.name },
            ),
    )

internal class AlbumContent(
    id: String,
    preview: Book?,
    detail: Load<Book>,
    local: Load<Book?>,
    validCopy: Boolean,
) {
    private val allowCopy = (detail.failure as? ApiFailure)?.temporary != false
    private val loading = detail.busy || (allowCopy && local.busy)
    val book = detail.value ?: local.value?.takeIf { allowCopy && validCopy }
    val failed = book == null && !loading
    val header = book ?: preview?.takeIf { it.itemId == id && loading && allowCopy }
}
