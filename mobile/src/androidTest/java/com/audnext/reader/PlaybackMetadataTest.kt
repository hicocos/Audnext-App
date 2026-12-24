@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.audnext.reader

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.MediaMetadata as PlatformMetadata
import android.media.Rating as PlatformRating
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.service.media.MediaBrowserService
import androidx.media3.common.HeartRating
import androidx.media3.common.MediaItem
import androidx.media3.common.StarRating
import androidx.media3.common.ThumbRating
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
import com.audnext.reader.playback.OriginBrowserService
import com.audnext.reader.playback.OriginPlayer
import com.audnext.reader.playback.OriginQueue
import com.audnext.reader.playback.platformPlaybackAccess
import com.audnext.reader.playback.playbackMetadata
import com.audnext.reader.playback.requestedFavorite
import com.audnext.reader.playback.updateBookArtwork
import com.audnext.reader.playback.updateBookRatings
import com.audnext.reader.playback.withTrackRating
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

private const val ORIGIN_EVENTS = "vivomusicmix.media.metadata.support_event"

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
    fun originAndAndroidBrowsersReachTheSamePlatformSession() {
        assertEquals(ApplicationInfo.CATEGORY_AUDIO, context.applicationInfo.category)
        val browsers = mutableListOf<MediaBrowser>()
        fun connect(action: String, service: Class<*>): android.media.session.MediaSession.Token {
            val intent = Intent(action).setPackage(context.packageName)
            val resolved = requireNotNull(
                context.packageManager.resolveService(intent, PackageManager.MATCH_DEFAULT_ONLY)
            ).serviceInfo
            assertEquals(service.name, resolved.name)
            if (action == OriginPlayer.SERVICE) {
                assertTrue(resolved.exported)
                assertNull(resolved.permission)
            }
            val connected = CompletableFuture<android.media.session.MediaSession.Token>()
            instrumentation.runOnMainSync {
                lateinit var browser: MediaBrowser
                val callback = object : MediaBrowser.ConnectionCallback() {
                    override fun onConnected() {
                        connected.complete(browser.sessionToken)
                    }

                    override fun onConnectionFailed() {
                        connected.completeExceptionally(IllegalStateException("Cannot connect to $action"))
                    }
                }
                browser = MediaBrowser(context, ComponentName(context, service), callback, null)
                browsers += browser
                browser.connect()
            }
            return connected.get(10, TimeUnit.SECONDS)
        }
        try {
            val origin = connect(OriginPlayer.SERVICE, OriginBrowserService::class.java)
            assertEquals(origin, connect(MediaBrowserService.SERVICE_INTERFACE, ListeningService::class.java))
            assertEquals(context.packageName, MediaController(context, origin).packageName)
        } finally {
            instrumentation.runOnMainSync { browsers.forEach { it.disconnect() } }
        }
    }

    @Test
    fun originPackageNameCannotGrantMediaAccessToAnUnrelatedUid() {
        val testUid = context.packageManager.getApplicationInfo(instrumentation.context.packageName, 0).uid
        assertNotEquals(android.os.Process.myUid(), testUid)
        assertFalse(context.platformPlaybackAccess(testUid, OriginPlayer.PACKAGE, verified = false))
        assertFalse(context.platformPlaybackAccess(testUid, OriginPlayer.PACKAGE, verified = true))
        assertFalse(context.platformPlaybackAccess(-1, OriginPlayer.PACKAGE, verified = true))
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

    @Test
    fun explicitHeartsAndThumbsHaveATargetButStarsAndUnratedValuesDoNot() {
        for (saved in listOf(false, true)) {
            assertEquals(saved, HeartRating(saved).requestedFavorite())
            assertEquals(saved, ThumbRating(saved).requestedFavorite())
        }
        assertNull(HeartRating().requestedFavorite())
        assertNull(ThumbRating().requestedFavorite())
        assertNull(StarRating(5, 5f).requestedFavorite())
    }

    @Test
    fun favoriteCapabilityIsIndependentOfSavedStateAndPreservesOtherControls() {
        for (origin in listOf(false, true)) {
            val plain = book.playbackMetadata("第一章", null, origin)
            val original = if (origin) 279L else 23L
            val pending = plain.withTrackRating(HeartRating())
            assertEquals(original or 64L, pending.extras?.getLong(ORIGIN_EVENTS))
            assertEquals(HeartRating(), pending.userRating)
            assertEquals(HeartRating(), pending.overallRating)
            for (saved in listOf(false, true)) {
                val heart = HeartRating(saved)
                val ready = pending.withTrackRating(heart)
                assertSame(ready, ready.withTrackRating(heart))
                assertEquals(heart, ready.userRating)
                assertEquals(heart, ready.overallRating)
                assertEquals(original or 64L, ready.extras?.getLong(ORIGIN_EVENTS))
                val hidden = ready.withTrackRating(null)
                assertNull(hidden.userRating)
                assertNull(hidden.overallRating)
                assertEquals(original, hidden.extras?.getLong(ORIGIN_EVENTS))
                assertEquals(original, plain.extras?.getLong(ORIGIN_EVENTS))
            }
        }
    }

    private fun checkSession(origin: Boolean) {
        val cover = MediaCover.metadata(book.title, null)
        val queue = OriginQueue(book.title, listOf(Chapter("1", "潮汐", 0, 1000), Chapter("2", "雨后", 1000, 2000)))
        fun window(chapter: String, index: Int, id: String = "owner|book") =
            MediaItem.Builder()
                .setUri("https://audio.example.invalid/$chapter.mp3")
                .setMediaId(if (origin) queue.mediaId(index) else id)
                .apply { if (origin) setTag(id) }
                .setMediaMetadata(book.playbackMetadata(chapter, null, origin).withTrackRating(HeartRating()))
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
            }
            // The card can cache its buttons before the account's favorites GET finishes.
            val first = awaitMetadata(controller) { it.description.title == "潮汐" }
            assertEquals(if (origin) 343L else 87L, first.getLong(ORIGIN_EVENTS))
            assertEquals(PlatformRating.RATING_HEART, controller.ratingType)
            assertTrue(controller.playbackState!!.actions and PlaybackState.ACTION_SET_RATING != 0L)
            for (key in listOf(PlatformMetadata.METADATA_KEY_RATING, PlatformMetadata.METADATA_KEY_USER_RATING)) {
                val rating = requireNotNull(first.getRating(key))
                assertEquals(PlatformRating.RATING_HEART, rating.ratingStyle)
                assertFalse(rating.isRated)
            }
            instrumentation.runOnMainSync {
                player.updateBookArtwork("other|book", cover)
                assertNull(player.mediaMetadata.artworkData)
                player.updateBookRatings("owner|book", HeartRating(false), HeartRating(true))
                player.updateBookArtwork("owner|book", cover)
                assertEquals(0, player.currentMediaItemIndex)
                assertEquals(1234L, player.currentPosition)
                assertEquals("潮汐", player.mediaMetadata.title)
                assertEquals(HeartRating(false), player.mediaMetadata.userRating)
                assertEquals(HeartRating(true), player.getMediaItemAt(1).mediaMetadata.overallRating)
                assertEquals(HeartRating(), player.getMediaItemAt(2).mediaMetadata.overallRating)
                assertArrayEquals(cover, player.getMediaItemAt(1).mediaMetadata.artworkData)
                assertNull(player.getMediaItemAt(2).mediaMetadata.artworkData)
            }
            val unsaved = awaitMetadata(controller) {
                it.getRating(PlatformMetadata.METADATA_KEY_RATING)?.isRated == true
            }
            assertFalse(unsaved.getRating(PlatformMetadata.METADATA_KEY_RATING).hasHeart())
            assertEquals(first.getLong(ORIGIN_EVENTS), unsaved.getLong(ORIGIN_EVENTS))
            instrumentation.runOnMainSync { player.seekTo(1, 0L) }
            // Bitmap decoding and propagation to the platform session are asynchronous.
            val metadata = awaitMetadata(controller) {
                it.description.title == "雨后" && it.description.iconBitmap != null
            }
            assertEquals("雨后", metadata.getString(PlatformMetadata.METADATA_KEY_TITLE))
            assertEquals("群岛来信", metadata.description.subtitle)
            assertEquals("沈夏 · 秋池", metadata.description.description)
            assertNotNull(metadata.getBitmap(PlatformMetadata.METADATA_KEY_ALBUM_ART))
            assertEquals(
                if (origin) queue.mediaId(1) else "owner|book",
                metadata.getString(PlatformMetadata.METADATA_KEY_MEDIA_ID),
            )
            assertEquals(if (origin) 343L else 87L, metadata.getLong(ORIGIN_EVENTS))
            assertEquals(PlatformRating.RATING_HEART, controller.ratingType)
            assertTrue(metadata.getRating(PlatformMetadata.METADATA_KEY_RATING).hasHeart())
            assertTrue(metadata.getRating(PlatformMetadata.METADATA_KEY_USER_RATING).hasHeart())
            assertNull(metadata.getString(PlatformMetadata.METADATA_KEY_MEDIA_URI))
            instrumentation.runOnMainSync { player.updateBookRatings("owner|book", null, null) }
            val disabled = awaitMetadata(controller) {
                it.getRating(PlatformMetadata.METADATA_KEY_USER_RATING) == null
            }
            assertEquals(if (origin) 279L else 23L, disabled.getLong(ORIGIN_EVENTS))
            assertNull(disabled.getRating(PlatformMetadata.METADATA_KEY_RATING))
        } finally {
            instrumentation.runOnMainSync {
                session.release()
                player.release()
            }
        }
    }

    private fun awaitMetadata(controller: MediaController, ready: (PlatformMetadata) -> Boolean) =
        kotlinx.coroutines.runBlocking {
            kotlinx.coroutines.withTimeout(5_000) {
                var current = controller.metadata
                while (current == null || !ready(current)) {
                    kotlinx.coroutines.delay(25)
                    current = controller.metadata
                }
                current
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
