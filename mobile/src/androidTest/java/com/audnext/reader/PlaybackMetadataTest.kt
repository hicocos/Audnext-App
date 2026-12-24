@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.audnext.reader

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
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
import com.audnext.reader.domain.Person
import com.audnext.reader.playback.ListeningService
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
            val service = requireNotNull(context.packageManager.resolveService(intent, 0))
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
    fun platformSessionCarriesOriginControlsAndCoverAcrossPreloadedChapters() {
        val cover = MediaCover.metadata(book.title, null)
        fun window(chapter: String, id: String = "owner|book") =
            MediaItem.Builder()
                .setUri("https://audio.example.invalid/$chapter.mp3")
                .setMediaId(id)
                .setMediaMetadata(book.playbackMetadata(chapter, null))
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
                    listOf(window("潮汐"), window("雨后"), window("另一账号", "other|book")),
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
            assertEquals(23L, metadata.getLong("vivomusicmix.media.metadata.support_event"))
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
