@file:OptIn(coil.annotation.ExperimentalCoilApi::class)

package com.audnext.reader

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil.ImageLoader
import coil.disk.DiskCache
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.audnext.reader.artwork.MediaCover
import com.audnext.reader.artwork.PlaybackCovers
import com.audnext.reader.domain.Book
import com.audnext.reader.domain.Cover
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackCoversTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val site = "https://books.example.invalid"
    private val path = "/api/v1/media/version/covers/cover"
    private val book = Book("id", "群岛来信", cover = Cover(path))

    @Test
    fun shelfAndDetailUseTheSameCoverAsPlaybackWithoutAnotherRequest() = runBlocking {
        val directory = File(context.cacheDir, UUID.randomUUID().toString())
        val disk = DiskCache.Builder().directory(directory).build()
        val requests = mutableListOf<String>()
        val image = MediaCover.metadata(book.title, null)
        val client =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    requests.add(chain.request().url.encodedPath)
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(image.toResponseBody())
                        .build()
                }
                .build()
        val images =
            ImageLoader.Builder(context)
                .okHttpClient(client)
                .diskCache(disk)
                .respectCacheHeaders(false)
                .build()
        try {
            val covers = PlaybackCovers(site, images, client)
            for (size in listOf(240, 480)) {
                disk.clear()
                images.memoryCache?.clear()
                covers.clear()
                requests.clear()
                val request = ImageRequest.Builder(context).data("$site$path/$size").build()
                assertTrue(images.execute(request) is SuccessResult)
                val first = covers.load(book, "version")
                assertArrayEquals(MediaCover.fromImage(image), first)
                assertSame(first, covers.load(book, "version"))
                assertEquals(listOf("$path/$size"), requests)
            }
        } finally {
            images.shutdown()
            directory.deleteRecursively()
        }
    }

    @Test
    fun retriesFailedArtAndSeparatesAccountsVersionsAndCoverChanges() = runBlocking {
        val image = MediaCover.metadata("实际封面", null)
        var requests = 0
        val client =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    requests++
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(if (requests == 1) 503 else 200)
                        .message("test")
                        .body(image.toResponseBody())
                        .build()
                }
                .build()
        val images = ImageLoader.Builder(context).diskCache(null).build()
        try {
            val covers = PlaybackCovers(site, images, client)
            val placeholder = covers.load(book, "version")
            val loaded = covers.load(book, "version")
            assertFalse(placeholder.contentEquals(loaded))
            assertSame(loaded, covers.load(book, "version"))
            assertEquals(2, requests)
            covers.load(book, "updated")
            covers.load(book.copy(cover = Cover("${path}2")), "version")
            PlaybackCovers(site, images, client).load(book, "version")
            covers.clear()
            covers.load(book, "version")
            assertEquals(6, requests)
        } finally {
            images.shutdown()
        }
    }
}
