@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.audnext.reader

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.MediaMetadata as PlatformMetadata
import android.media.session.MediaController
import android.os.IBinder
import android.service.media.MediaBrowserService
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.audnext.reader.artwork.MediaCover
import com.audnext.reader.domain.Book
import com.audnext.reader.domain.Chapter
import com.audnext.reader.domain.FavoriteAudio
import com.audnext.reader.domain.Person
import com.audnext.reader.domain.Track
import com.audnext.reader.playback.ListeningService
import com.audnext.reader.playback.OriginPlayer
import com.audnext.reader.playback.OriginQueue
import com.audnext.reader.playback.playbackMetadata
import com.audnext.reader.playback.updateBookArtwork
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackMetadataTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val book =
        Book(
            "book",
            "群岛来信",
            authors = listOf(Person("author", "沈夏")),
            narrators = listOf(Person("narrator", "秋池")),
        )

    @Test
    fun originPlayerAndAndroidCanBindToTheSameMediaBrowser() {
        assertEquals(ApplicationInfo.CATEGORY_AUDIO, context.applicationInfo.category)
        val component = ComponentName(context, ListeningService::class.java)
        fun bind(action: String): String {
            val intent = Intent(action).setPackage(context.packageName)
            val service =
                requireNotNull(
                    context.packageManager.resolveService(intent, PackageManager.MATCH_DEFAULT_ONLY)
                )
            intent.addCategory(Intent.CATEGORY_DEFAULT)
            assertEquals(component.className, service.serviceInfo.name)
            val bound = CompletableFuture<IBinder>()
            val connection =
                object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                        bound.complete(binder)
                    }

                    override fun onServiceDisconnected(name: ComponentName) {}
                }
            assertTrue(
                context.bindService(
                    intent.setComponent(component),
                    connection,
                    Context.BIND_AUTO_CREATE,
                )
            )
            return try {
                requireNotNull(bound.get(10, TimeUnit.SECONDS).interfaceDescriptor)
            } finally {
                context.unbindService(connection)
            }
        }
        assertEquals(
            bind(MediaBrowserService.SERVICE_INTERFACE),
            bind("com.vivo.musicwidgetmix.support.service"),
        )
    }

    @Test
    fun originListIsPagedWithoutCopyingArtworkOrAudioUrls() {
        val chapters = List(52) { Chapter("$it", "第 $it 章", it * 1000L, (it + 1) * 1000L) }
        val queue = OriginQueue(book.title, chapters)
        val first = queue.page(0, 50)
        assertEquals(50, first.size)
        assertNull(first.first().mediaMetadata.extras)
        assertEquals(1, first.last().mediaMetadata.extras!!.getInt("vivomusicmix_key_media_page"))
        assertTrue(first.last().mediaMetadata.extras!!.getBoolean("vivomusicmix_key_has_more"))
        val last = queue.page(1, 50)
        assertEquals(2, last.size)
        assertFalse(last.last().mediaMetadata.extras!!.getBoolean(OriginPlayer.MORE))
        assertEquals(2, last.last().mediaMetadata.extras!!.getInt(OriginPlayer.PAGE))
        assertEquals(51, queue.indexOf(last.last().mediaId))
        assertEquals(book.title, last.last().mediaMetadata.subtitle)
        assertNull(last.last().mediaMetadata.artworkData)
        assertNull(last.last().localConfiguration)
        val saved = FavoriteAudio("other", "跨专辑", "v", Track("track", 500L, 800L, "收藏的音频"))
        val selected = OriginQueue(book.title, chapters, listOf(saved)).page(0, 50).single()
        assertEquals("跨专辑", selected.mediaMetadata.subtitle)
        assertEquals("收藏的音频", selected.mediaMetadata.title)
    }

    @Test
    fun platformSessionCarriesOriginControlsAndCoverAcrossPreloadedChapters() {
        checkSession(origin = true)
    }

    @Test
    fun ordinarySessionKeepsItsBookIdAndControls() {
        checkSession(origin = false)
    }

    private fun checkSession(origin: Boolean) {
        val cover = MediaCover.metadata(book.title, null)
        val queue = OriginQueue(book.title, listOf(Chapter("1", "潮汐", 0, 1000), Chapter("2", "雨后", 1000, 2000)))
        fun window(chapter: String, index: Int, id: String = "owner|book") =
            MediaItem.Builder()
                .setUri("https://audio.example.invalid/$chapter.mp3")
                .setMediaId(if (origin) queue.mediaId(index) else id)
                .apply { if (origin) setTag(id) }
                .setMediaMetadata(book.playbackMetadata(chapter, null, origin))
                .build()

        lateinit var player: ExoPlayer
        lateinit var session: MediaSession
        instrumentation.runOnMainSync {
            player = ExoPlayer.Builder(context).build()
            session = MediaSession.Builder(context, player).setId("metadata-test").build()
        }
        try {
            val controller = MediaController(context, session.platformToken)
            instrumentation.runOnMainSync {
                player.setMediaItems(
                    listOf(window("潮汐", 0), window("雨后", 1), window("另一账号", 0, "other|book")),
                    0,
                    1234L,
                )
                player.updateBookArtwork("other|book", cover)
                assertNull(player.mediaMetadata.artworkData)
                player.updateBookArtwork("owner|book", cover)
                assertEquals(0, player.currentMediaItemIndex)
                assertEquals(1234L, player.currentPosition)
                assertEquals("潮汐", player.mediaMetadata.title)
                assertArrayEquals(cover, player.getMediaItemAt(1).mediaMetadata.artworkData)
                assertNull(player.getMediaItemAt(2).mediaMetadata.artworkData)
                player.seekTo(1, 0L)
            }
            // Bitmap decoding and propagation to the platform session are asynchronous.
            val metadata =
                kotlinx.coroutines.runBlocking {
                    kotlinx.coroutines.withTimeout(5_000) {
                        var current = controller.metadata
                        while (
                            current?.description?.title != "雨后" ||
                                current.description.iconBitmap == null
                        ) {
                            kotlinx.coroutines.delay(25)
                            current = controller.metadata
                        }
                        current
                    }
                }
            assertEquals("雨后", metadata.getString(PlatformMetadata.METADATA_KEY_TITLE))
            assertEquals("群岛来信", metadata.description.subtitle)
            assertEquals("沈夏 · 秋池", metadata.description.description)
            assertNotNull(metadata.getBitmap(PlatformMetadata.METADATA_KEY_ALBUM_ART))
            assertEquals(
                if (origin) queue.mediaId(1) else "owner|book",
                metadata.getString(PlatformMetadata.METADATA_KEY_MEDIA_ID),
            )
            assertEquals(if (origin) 279L else 23L, metadata.getLong("vivomusicmix.media.metadata.support_event"))
            assertNull(metadata.getString(PlatformMetadata.METADATA_KEY_MEDIA_URI))
        } finally {
            instrumentation.runOnMainSync {
                session.release()
                player.release()
            }
        }
    }

    @Test
    fun missingChapterOrCreditsStillGiveTheSystemATitleAndSubtitle() {
        val withCredits = book.playbackMetadata("  ", null)
        assertEquals(book.title, withCredits.displayTitle)
        assertEquals("沈夏 · 秋池", withCredits.subtitle)
        assertNull(withCredits.description)
        val plain = Book("id", "无署名").playbackMetadata("无署名", null)
        assertEquals("Audnext", plain.subtitle)
        assertNull(plain.artworkUri)
    }
}
