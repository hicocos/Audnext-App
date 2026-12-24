package com.audnext.reader.artwork

import android.util.LruCache
import coil.ImageLoader
import com.audnext.reader.data.attempt
import com.audnext.reader.data.resourceUrl
import com.audnext.reader.domain.Book
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** One cache per site connection. Keep only small, successfully decoded system covers in memory. */
internal class PlaybackCovers(
    private val site: String,
    private val images: ImageLoader,
    private val http: OkHttpClient,
) {
    private data class Key(val item: String, val version: String, val path: String)

    private val cache =
        object : LruCache<Key, ByteArray>(512 * 1024) {
            override fun sizeOf(key: Key, value: ByteArray) = value.size
        }

    fun clear() = cache.evictAll()

    suspend fun load(book: Book, version: String): ByteArray {
        val path = book.cover?.url
        val key = path?.let { Key(book.itemId, version, it) }
        if (key != null)
            cache.get(key)?.let {
                return it
            }
        return withContext(Dispatchers.IO) {
            val bytes = key?.let { attempt { online(it) }.getOrNull() }
            ensureActive()
            if (bytes != null) {
                cache.put(key, bytes)
                bytes
            } else MediaCover.metadata(book.title, null)
        }
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    private suspend fun online(key: Key): ByteArray? {
        val thumbnail = resourceUrl(site, "${key.path}/240")
        // Coil keys the shelf and detail images by their full URLs. Only share disk entries
        // whose URL identifies this media version, even on sites with older cover routes.
        if (key.path.startsWith("/api/v1/media/${key.version}/covers/")) {
            for (url in listOf(thumbnail, resourceUrl(site, "${key.path}/480"))) {
                val hit = attempt {
                    images.diskCache?.openSnapshot(url)?.use { snapshot ->
                        snapshot.data.toFile().coverBytes()?.let(MediaCover::fromImage)
                    }
                }
                hit.getOrNull()?.let {
                    return it
                }
            }
        }
        val request = Request.Builder().url(thumbnail).build()
        return http.newCall(request).execute().use { reply ->
            if (reply.isSuccessful)
                MediaCover.fromImage(reply.peekBody(MediaCover.maxInput + 1L).bytes())
            else null
        }
    }
}

internal fun File.coverBytes(): ByteArray? =
    if (length() in 1L..MediaCover.maxInput.toLong()) readBytes() else null
