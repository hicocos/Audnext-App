package com.audnext.reader.data

import com.audnext.reader.core.digest
import com.audnext.reader.core.json
import com.audnext.reader.domain.Book
import java.io.File
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val detailJson = Json(json) { encodeDefaults = false }
private val maxAge = 12.hours.inWholeMilliseconds
private const val MAX_FILE_BYTES = 4 * 1024 * 1024
private const val MAX_DISK_BYTES = 16 * 1024 * 1024
private const val MAX_FILES = 24
private const val MAX_BOOKS = 4
private const val MAX_ROWS = 16_000

@Serializable
private data class SavedDetail(val savedAt: Long, val book: Book) {
    val rows: Int
        get() = book.timeline?.let { it.tracks.size + it.chapters.size } ?: 0
}

// A cached directory is for browsing. Neither its source nor a disk read can
// confer rights, reconcile favorites, or advance the reader's position.
private fun Book.forDisplay() =
    copy(
        mediaVersionId = mediaVersionId ?: timeline?.mediaVersionId,
        card = null,
        favorite = false,
        permissions = null,
        playbackProblem = null,
        aliases = emptyList(),
    )

/** One live connection. The owner includes the site, account and device. */
internal class BookDetailCache(
    cacheDir: File,
    owner: String,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val directory = folder(cacheDir, owner)
    private val memory = LinkedHashMap<String, SavedDetail>(MAX_BOOKS, .75f, true)
    private val io = Dispatchers.IO.limitedParallelism(1)
    private val writes = CoroutineScope(SupervisorJob() + io)
    private var generation = 0L

    private fun file(id: String) = File(directory, "${id.digest()}.json")

    private fun remember(saved: SavedDetail) {
        if (saved.rows > MAX_ROWS) {
            memory.remove(saved.book.itemId)
            return
        }
        memory[saved.book.itemId] = saved
        while (memory.size > MAX_BOOKS || memory.values.sumOf { it.rows } > MAX_ROWS) {
            memory.remove(memory.keys.first())
        }
    }

    // This is the only look-up made during composition. Never wait on file IO here.
    @Synchronized
    fun peek(id: String): Book? {
        val saved = memory[id] ?: return null
        if (now() - saved.savedAt in 0L until maxAge) return saved.book
        memory.remove(id)
        return null
    }

    suspend fun restore(id: String): Book? =
        withContext(io) {
            val before =
                synchronized(this@BookDetailCache) {
                    if (!writes.isActive) return@withContext null
                    peek(id)?.let {
                        return@withContext it
                    }
                    generation
                }
            val source = file(id)
            val saved = runCatching {
                if (source.length() !in 1L..MAX_FILE_BYTES) return@runCatching null
                val entry = detailJson.decodeFromString<SavedDetail>(source.readText())
                if (entry.book.itemId != id || now() - entry.savedAt !in 0L until maxAge)
                    return@runCatching null
                entry.copy(book = entry.book.forDisplay())
            }
                .getOrNull()
            if (saved == null) runCatching { source.delete() }
            synchronized(this@BookDetailCache) {
                // A newer response, including an access denial, takes precedence over a slow read.
                if (before != generation || !writes.isActive) peek(id)
                else saved?.also(::remember)?.book
            }
        }

    @Synchronized
    fun save(book: Book): Job {
        val saved = SavedDetail(now(), book.forDisplay())
        if (writes.isActive) {
            generation++
            remember(saved)
        }
        // A fast Back gesture should not abandon the write. Serialize writes and
        // removals independently of the screen and off the UI thread.
        return writes.launch {
            runCatching {
                val target = file(saved.book.itemId)
                val bytes = detailJson.encodeToString(saved).toByteArray()
                if (bytes.size > MAX_FILE_BYTES) {
                    target.delete()
                    return@runCatching
                }
                directory.mkdirs()
                val temp = File(directory, "pending")
                temp.writeBytes(bytes)
                if (!temp.renameTo(target)) temp.delete()
                var total = 0L
                directory
                    .listFiles()
                    .orEmpty()
                    .filter { it.extension == "json" }
                    .sortedByDescending { if (it == target) Long.MAX_VALUE else it.lastModified() }
                    .forEachIndexed { index, file ->
                        total += file.length()
                        if (index >= MAX_FILES || total > MAX_DISK_BYTES) file.delete()
                    }
            }
        }
    }

    @Synchronized
    fun remove(id: String): Job {
        generation++
        memory.remove(id)
        return writes.launch { runCatching { file(id).delete() } }
    }

    suspend fun close() {
        synchronized(this) {
            memory.clear()
            writes.cancel()
        }
        // Drain any write that was already running before another login can reuse the path.
        withContext(NonCancellable + io) { runCatching { directory.deleteRecursively() } }
    }

    companion object {
        private fun folder(cacheDir: File, owner: String) =
            File(cacheDir, "book-details/${owner.digest()}")

        fun clear(cacheDir: File, owner: String) {
            runCatching { folder(cacheDir, owner).deleteRecursively() }
        }
    }
}
