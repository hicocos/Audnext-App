package com.audnext.reader.data

import com.audnext.reader.core.digest
import com.audnext.reader.core.json
import com.audnext.reader.domain.Book
import com.audnext.reader.domain.Counts
import com.audnext.reader.domain.LibraryHome
import java.io.File
import kotlin.time.Duration.Companion.hours
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * A display-only preview. Never restore permissions, playback state, or a suggested play target.
 */
@Serializable internal data class HomePreview(val counts: Counts, val recentlyAdded: List<Book>)

@Serializable
private data class SavedHome(val library: String?, val savedAt: Long, val preview: HomePreview)

private val previewJson = Json(json) { encodeDefaults = false }
private val maxAge = 12.hours.inWholeMilliseconds
private const val MAX_BYTES = 256 * 1024
private const val MAX_LIBRARIES = 6

/** IO only. The owner includes origin, account and device. A password login starts afresh. */
internal class HomeCache(
    cacheDir: File,
    owner: String,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val directory = File(cacheDir, "library-home/${owner.digest()}")
    private var closed = false

    private fun file(library: String?) = File(directory, (library?.digest() ?: "all") + ".json")

    @Synchronized
    fun read(library: String?): HomePreview? {
        if (closed) return null
        val file = file(library)
        return runCatching {
            if (file.length() !in 1L..MAX_BYTES) return@runCatching null
            val saved = previewJson.decodeFromString<SavedHome>(file.readText())
            saved.preview.takeIf {
                saved.library == library && now() - saved.savedAt in 0L until maxAge
            }
        }
            .getOrNull()
            .also { if (it == null) file.delete() }
    }

    @Synchronized
    fun save(library: String?, home: LibraryHome) {
        if (closed) return
        runCatching {
            val cards =
                home.recentlyAdded.take(12).map {
                    Book(
                        itemId = it.itemId,
                        title = it.title,
                        libraryId = it.libraryId,
                        mediaVersionId = it.mediaVersionId,
                        authors = it.authors,
                        availability = it.availability,
                        cover = it.cover,
                    )
                }
            val saved = SavedHome(library, now(), HomePreview(home.counts, cards))
            val bytes = previewJson.encodeToString(saved).toByteArray()
            val target = file(library)
            if (bytes.size > MAX_BYTES) {
                target.delete()
                return
            }
            directory.mkdirs()
            val temp = File(directory, "pending")
            temp.writeBytes(bytes)
            if (!temp.renameTo(target)) temp.delete()
            directory
                .listFiles()
                .orEmpty()
                .filter { it != target && it.extension == "json" }
                .sortedByDescending { it.lastModified() }
                .drop(MAX_LIBRARIES - 1)
                .forEach { it.delete() }
        }
    }

    @Synchronized
    fun clear() {
        runCatching { directory.deleteRecursively() }
    }

    @Synchronized
    fun close() {
        closed = true
        clear()
    }
}
