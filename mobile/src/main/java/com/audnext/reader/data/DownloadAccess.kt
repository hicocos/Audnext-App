package com.audnext.reader.data

import com.audnext.reader.domain.Book
import com.audnext.reader.domain.Site
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal val Site.downloadChannelOpen
    get() = webDownload != false && !maintenance

internal fun Site.allowsDownload(book: Book): Boolean =
    downloadChannelOpen &&
        book.permissions?.download == true &&
        book.canListen &&
        !book.mediaVersionId.isNullOrBlank()

// Scope grants to a live site connection. Neither account quotas nor a saved
// offline manifest can grant a new download. Only fresh book details can do so.
internal class DownloadAccess {
    data class Grant(val library: String, val version: String)

    private val allowed = MutableStateFlow<Map<String, Grant>>(emptyMap())
    val grants = allowed.asStateFlow()
    @Volatile
    var epoch = 0L
        private set

    @Synchronized
    fun recheck() {
        // Discard responses from the previous foreground period. Keep confirmed
        // controls stable until the site actually changes its permission decision.
        epoch++
    }

    @Synchronized
    fun clear() {
        epoch++
        allowed.value = emptyMap()
    }

    @Synchronized
    fun revoke(id: String, request: Long) {
        if (request != epoch) return
        val library = allowed.value[id]?.library
        allowed.value =
            if (library.isNullOrBlank()) allowed.value - id
            else allowed.value.filterValues { it.library != library }
    }

    @Synchronized
    fun record(site: Site, book: Book, request: Long) {
        if (request != epoch) return
        val old = allowed.value
        allowed.value =
            when {
                !site.downloadChannelOpen -> emptyMap()
                site.allowsDownload(book) ->
                    old +
                        (book.itemId to Grant(book.libraryId, requireNotNull(book.mediaVersionId)))
                // Group membership is per library. A newly denied, playable title
                // invalidates any older positive hints from that same library.
                book.permissions?.download == false &&
                    book.canListen &&
                    book.libraryId.isNotBlank() ->
                    old.filterValues { it.library != book.libraryId } - book.itemId
                else -> old - book.itemId
            }
    }

    fun permits(site: Site, book: Book) =
        site.allowsDownload(book) && allowed.value[book.itemId]?.version == book.mediaVersionId
}
