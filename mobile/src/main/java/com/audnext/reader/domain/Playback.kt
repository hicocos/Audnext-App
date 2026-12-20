package com.audnext.reader.domain

import java.time.Instant
import java.util.UUID
import kotlinx.serialization.Serializable

fun newId() = UUID.randomUUID().toString()

fun String.epochMillis(): Long =
    try {
        Instant.parse(this).toEpochMilli()
    } catch (e: java.time.DateTimeException) {
        throw IllegalArgumentException("服务器时间格式不正确，请检查站点版本", e)
    } catch (e: ArithmeticException) {
        throw IllegalArgumentException("服务器时间超出支持范围", e)
    }

@Serializable data class Encoding(val container: String, val codec: String)

@Serializable
data class Capabilities(
    val formats: List<Encoding> =
        listOf(
            Encoding("mp3", "mp3"),
            Encoding("mp4", "aac"),
            Encoding("flac", "flac"),
            Encoding("ogg", "opus"),
            Encoding("ogg", "vorbis"),
            Encoding("wav", "pcm_s16le"),
            Encoding("wav", "pcm_u8"),
        ),
    val hls: Boolean = true,
)

enum class PlaybackMode(val key: String, val label: String, val tip: String) {
    AUTO("auto", "自动选择", "根据设备能力直放，必要时转码"),
    DIRECT("direct_only", "仅原音直放", "整本书都能直接播放时才起播"),
    HLS("hls", "优先转码", "在线使用 HLS，适用于格式不兼容或原音频过大");

    fun capabilities(): Capabilities =
        if (this == HLS) Capabilities(formats = emptyList(), hls = true) else Capabilities()

    companion object {
        fun from(key: String) = entries.find { it.key == key } ?: AUTO
    }
}

@Serializable
data class CreateSession(
    val deviceId: String,
    val itemId: String,
    val mediaVersionId: String? = null,
    val startPosition: Position? = null,
    val capabilities: Capabilities = Capabilities(),
    val preference: String = "auto",
)

@Serializable
data class Session(
    val sessionId: String,
    val branchId: String,
    val deviceId: String,
    val itemId: String,
    val mediaVersionId: String,
    val state: String,
    val branchMode: String,
    val initialBaseRevision: Long,
    val startPosition: Position,
    val activeUntil: String,
    val syncDeadlineAt: String,
) {
    // Decode the two deadlines once, before installing the session on the playback looper.
    @kotlinx.serialization.Transient val activeUntilMillis = activeUntil.epochMillis()
    @kotlinx.serialization.Transient val syncDeadlineMillis = syncDeadlineAt.epochMillis()
}

@Serializable
data class MediaResource(
    val kind: String,
    val url: String,
    val trackId: String? = null,
    val contentType: String,
    val timeOriginMs: Long,
    val windowEndMs: Long? = null,
    val lengthBytes: Long? = null,
    val etag: String? = null,
)

@Serializable data class PlaybackTargetRequest(val position: Position)

@Serializable
data class Playback(
    val state: String,
    val mode: String,
    val targetId: String,
    val session: Session,
    val timeline: Timeline,
    val position: Position,
    val resources: List<MediaResource> = emptyList(),
    val retryAfterSeconds: Int = 1,
) {
    fun resource(): MediaResource =
        resources.firstOrNull { it.trackId == position.trackId }
            ?: resources.firstOrNull { it.kind == "manifests" }
            ?: error("播放清单中没有当前音轨")
}

@Serializable
data class ListenEvent(
    val eventId: String,
    val deviceId: String,
    val sessionId: String,
    val sequence: Long,
    val itemId: String,
    val mediaVersionId: String,
    val position: Position,
    val clientAt: String,
    val action: String,
    val intervalStart: Position? = null,
    val listenedMs: Long? = null,
)

@Serializable
data class Batch(
    val batchId: String,
    val branchId: String,
    val baseRevision: Long,
    val events: List<ListenEvent>,
)

@Serializable
data class BatchReceipt(
    val batchId: String,
    val branchId: String,
    val requestSha256: String,
    val baseRevision: Long,
    val durable: Boolean,
    val acceptedThroughSequence: Long,
    val eventIds: List<String>,
    val outcome: String,
    val nextBaseRevision: Long? = null,
    val conflictId: String? = null,
)

@Serializable
data class Conflict(
    val conflictId: String,
    val branchId: String,
    val itemId: String,
    val state: String,
    val branchPosition: Position,
    val current: Progress,
    val currentMediaVersionId: String? = null,
    val resolution: Resolution? = null,
)

@Serializable
data class Resolution(
    val branchMode: String,
    val nextBaseRevision: Long,
    val choice: String,
    val progress: Progress,
)

@Serializable
data class ResolveRequest(
    val expectedRevision: Long,
    val expectedMediaVersionId: String,
    val choice: String,
    val position: Position? = null,
)

@Serializable
data class DownloadManifest(
    val itemId: String,
    val mediaVersionId: String,
    val timeline: Timeline,
    val offlineValidUntil: String,
    val files: List<DownloadEntry>,
) {
    fun compatibleWith(original: DownloadManifest): Boolean {
        if (
            itemId != original.itemId ||
                mediaVersionId != original.mediaVersionId ||
                timeline != original.timeline ||
                files.size != original.files.size
        )
            return false
        val prior = original.files.associateBy { it.resourceId }
        return files.all { file -> prior[file.resourceId]?.copy(etag = file.etag) == file }
    }

    fun validate(expectedItem: String, version: String) {
        require(itemId == expectedItem && mediaVersionId == version && timeline.mediaVersionId == version)
        timeline.validate()
        require(files.size == timeline.tracks.size && files.map { it.resourceId }.toSet().size == files.size)
        require(files.map { it.trackIds.single() }.toSet() == timeline.tracks.map { it.trackId }.toSet())
        files.forEach {
            UUID.fromString(it.resourceId)
            require(
                it.lengthBytes > 0 &&
                    it.etag.length > 2 &&
                    it.etag.startsWith('"') &&
                    it.etag.endsWith('"') &&
                    it.etag.drop(1).dropLast(1).all { ch -> ch in '!'..'~' && ch != '"' }
            ) {
                "下载清单缺少有效的强 ETag"
            }
            require(it.sha256.matches(Regex("[a-f0-9]{64}")))
        }
        require(offlineValidUntil.epochMillis() > System.currentTimeMillis()) { "离线许可已过期，请联网更新" }
    }
}

@Serializable
data class DownloadEntry(
    val resourceId: String,
    val trackIds: List<String>,
    val url: String,
    val contentType: String,
    val lengthBytes: Long,
    val etag: String,
    val sha256: String,
)
