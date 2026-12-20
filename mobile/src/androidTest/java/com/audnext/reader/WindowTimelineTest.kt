@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.audnext.reader

import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.audnext.reader.playback.WindowMediaSource
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WindowTimelineTest {
    @Test
    fun queuedEventStartsAtZeroEvenWhenTheLiveEdgeMoves() {
        for (dynamic in listOf(true, false)) {
            val event =
                SinglePeriodTimeline(
                    30_000_000L,
                    30_000_000L,
                    0L,
                    28_000_000L,
                    true,
                    dynamic,
                    false,
                    null,
                    MediaItem.EMPTY,
                )
            val original = event.getWindow(0, Timeline.Window())
            assertEquals(28_000L, original.defaultPositionMs)
            val wrapped = WindowMediaSource.FromStart(event)
            val projected = wrapped.getWindow(0, Timeline.Window(), 1_000_000L)
            assertEquals(0L, projected.defaultPositionUs)
            assertEquals(original.durationUs, projected.durationUs)
            assertEquals(original.isDynamic, projected.isDynamic)
            assertEquals(original.isSeekable, projected.isSeekable)
        }
    }
}
