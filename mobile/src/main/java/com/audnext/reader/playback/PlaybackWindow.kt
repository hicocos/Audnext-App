package com.audnext.reader.playback

import com.audnext.reader.domain.MediaResource
import com.audnext.reader.domain.Playback
import com.audnext.reader.domain.PlaybackTargetRequest
import com.audnext.reader.domain.Position
import com.audnext.reader.domain.Session
import com.audnext.reader.domain.Track

/**
 * A server selection revokes access to the previous HLS segments. Wait for the final playlist and
 * all bytes, then queue at most one following window.
 */
internal fun canAdvanceTarget(
    remainingMs: Long,
    speed: Float,
    dynamic: Boolean,
    loading: Boolean,
    durationMs: Long,
    bufferedMs: Long,
): Boolean =
    remainingMs in 1L..(12_000L * speed).toLong() &&
        !dynamic &&
        !loading &&
        durationMs > 0 &&
        bufferedMs >= durationMs

// Older servers reject unknown JSON properties. Nullable defaults stay off the wire.
internal fun Session.targetRequest(point: Position, ifTargetId: String?, forceTranscode: Boolean) =
    if (trackSelection) PlaybackTargetRequest(point, ifTargetId, true.takeIf { forceTranscode })
    else PlaybackTargetRequest(point)

internal data class PlaybackWindow(
    val origin: Long,
    val end: Long,
    val description: Playback? = null,
    val resource: MediaResource? = null,
    val forceTranscode: Boolean = false,
)

internal fun Playback.resourceAt(point: Position): MediaResource? = resources.firstOrNull {
    if (point.mediaVersionId != timeline.mediaVersionId) return@firstOrNull false
    when (it.kind) {
        "tracks",
        "artifacts" -> it.trackId == point.trackId
        "manifests" ->
            (it.trackId == null || it.trackId == point.trackId) &&
                position.trackId == point.trackId &&
                point.bookMs >= it.timeOriginMs &&
                (it.windowEndMs == null || point.bookMs < it.windowEndMs)
        else -> false
    }
}

/**
 * A queued item starts at zero in Media3. A gap or overlapping window must instead be opened by the
 * normal seek path with an explicit offset.
 */
internal fun Playback.window(track: Track, point: Position, queued: Boolean): PlaybackWindow {
    val resource = checkNotNull(resourceAt(point)) { "播放清单中没有当前音轨" }
    val origin = resource.timeOriginMs
    val trackEnd = track.offsetMs + track.durationMs
    val end = resource.windowEndMs ?: trackEnd
    check(
        track.trackId == point.trackId &&
            end <= trackEnd &&
            origin >= track.offsetMs &&
            point.bookMs in origin until end
    ) {
        "服务器返回的音频区间不含当前播放位置"
    }
    check(!queued || origin == point.bookMs) { "下段音频的起点与当前播放位置不连续" }
    return PlaybackWindow(origin, end, this, resource)
}
