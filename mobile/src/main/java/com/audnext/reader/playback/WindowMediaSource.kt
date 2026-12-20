@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.audnext.reader.playback

import androidx.media3.common.Timeline
import androidx.media3.exoplayer.source.ForwardingTimeline
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.WrappingMediaSource

/**
 * A growing HLS EVENT playlist represents an on-demand excerpt. Media3 normally joins an event near
 * its live edge, which would skip the start of a queued excerpt. Keep explicit seeks and all
 * segment timestamps intact.
 */
internal class WindowMediaSource(source: MediaSource) : WrappingMediaSource(source) {
    override fun getInitialTimeline(): Timeline? = super.getInitialTimeline()?.let(::FromStart)

    override fun onChildSourceInfoRefreshed(newTimeline: Timeline) {
        refreshSourceInfo(FromStart(newTimeline))
    }

    internal class FromStart(timeline: Timeline) : ForwardingTimeline(timeline) {
        override fun getWindow(
            windowIndex: Int,
            window: Timeline.Window,
            defaultPositionProjectionUs: Long,
        ): Timeline.Window =
            super.getWindow(windowIndex, window, 0L).apply { defaultPositionUs = 0 }
    }
}
