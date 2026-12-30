package com.audnext.reader.domain

import kotlinx.serialization.Serializable

@Serializable
data class Page<T>(
    val items: List<T>,
    val nextCursor: String? = null,
    val totalPages: Int? = null,
    val currentPage: Int? = null,
)

@Serializable
data class Site(
    val name: String,
    val setupRequired: Boolean = false,
    val webPlayback: Boolean? = null,
    val webDownload: Boolean? = null,
    val maintenance: Boolean = false,
    val announcement: String = "",
    val help: String = "",
    val contact: String = "",
    val registration: String = "closed",
    val registrationEmailRequired: Boolean = false,
    val telegramBot: String? = null,
    val geetest: CaptchaRules? = null,
    val trackFavorites: Boolean = false,
    val collectionTracks: Boolean = false,
    val siteMessages: Boolean = false,
    val recentItemSort: Boolean = false,
    val collectionGroupMoves: Boolean = false,
    val presenceState: Boolean = false,
)

@Serializable
data class CaptchaRules(
    val language: String = "auto",
    val timeoutMs: Int = 10000,
    val hideSuccess: Boolean = false,
    val outsideClose: Boolean = true,
    val scenes: Map<String, CaptchaScene> = emptyMap(),
)

@Serializable
data class CaptchaScene(val captchaId: String, val mode: String = "smart", val after: Int = 0)

@Serializable
data class Device(
    val deviceId: String,
    val name: String = "",
    val createdAt: String = "",
    val revokedAt: String? = null,
)

@Serializable
data class Account(
    val username: String,
    val limits: Limits,
    val avatarId: String? = null,
    val preferences: Appearance = Appearance(),
    val administrator: Boolean = false,
)

@Serializable data class Appearance(val theme: String = "system", val fontSize: Int = 100)

@Serializable
data class AvatarPermit(val uploadToken: String? = null) {
    override fun toString() = "AvatarPermit(…)"
}

@Serializable data class AvatarResult(val avatarId: String)

@Serializable
data class Limits(
    val deviceLimit: Int = 1,
    val playbackLimit: Int = 1,
    val downloadLimit: Int = 1,
    val syncBatch: Int = 1,
)

@Serializable
data class Library(val libraryId: String, val name: String, val availability: String = "")

@Serializable
data class LibraryHome(
    val counts: Counts,
    val recentlyAdded: List<Book>,
    val continueSeries: List<Book>,
)

@Serializable
data class Counts(val readableItems: Int, val inProgressItems: Int, val completedItems: Int)

@Serializable data class Cover(val url: String)

@Serializable data class Permissions(val play: Boolean = false, val download: Boolean = false)

@Serializable
data class Card(
    val authors: List<String> = emptyList(),
    val narrators: List<String> = emptyList(),
    val hasAudio: Boolean = true,
    val favorite: Boolean = false,
    val completed: Boolean = false,
    val seriesVolume: Int? = null,
    val completionRevision: Long? = null,
    val progressMs: Long? = null,
)

@Serializable
data class Person(
    val id: String,
    val name: String,
    val volume: Int? = null,
    val sequence: String? = null,
)

@Serializable
data class EntityRow(
    val entityId: String,
    val name: String,
    val itemCount: Int,
    val avatar: Avatar? = null,
)

@Serializable data class Avatar(val avatarId: String, val url: String? = null)

/** The catalog, home and detail endpoints return progressively richer representations of a book. */
@Serializable
data class Book(
    val itemId: String,
    val title: String,
    val libraryId: String = "",
    val mediaVersionId: String? = null,
    val durationMs: Long? = null,
    val availability: String = "available",
    val statusReason: String = "",
    val cover: Cover? = null,
    val card: Card? = null,
    val favorite: Boolean = false,
    val timeline: Timeline? = null,
    val permissions: Permissions? = null,
    val authors: List<Person> = emptyList(),
    val narrators: List<Person> = emptyList(),
    val series: List<Person> = emptyList(),
    val aliases: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val description: String? = null,
    val seriesName: String? = null,
    @kotlinx.serialization.Transient val playbackProblem: String? = null,
    val seriesVolume: Int? = null,
) {
    val authorLine: String
        get() = (card?.authors ?: authors.map { it.name }).joinToString("、")

    val narratorLine: String
        get() = (card?.narrators ?: narrators.map { it.name }).joinToString("、")

    val isFavorite: Boolean
        get() = card?.favorite ?: favorite

    val canListen: Boolean
        get() = availability == "available" && card?.hasAudio != false

    val statusText: String
        get() =
            when {
                availability == "processing" -> "音频处理中"
                statusReason == "root_offline" -> "书库暂时离线"
                statusReason == "missing" -> "源文件缺失"
                statusReason == "hidden" -> "书籍已隐藏"
                !canListen -> "音频暂不可用"
                playbackProblem != null -> playbackProblem
                permissions?.play == false -> "当前账号没有这本书的播放权限"
                else -> ""
            }
}

@Serializable
data class Preview(
    val durationMs: Long? = null,
    val coverUrl: String? = null,
    val hasAudio: Boolean = true,
    val playable: Boolean = true,
)

@Serializable
data class Entry(
    val itemId: String,
    val title: String,
    val preview: Preview? = null,
    val position: Position? = null,
    val revision: Long = 0,
    val track: Track? = null,
    val sourceTrackId: String? = null,
    val mediaVersionId: String? = null,
    val trackCurrent: Boolean = true,
) {
    val listKey: String get() = (sourceTrackId ?: track?.trackId)?.let { "$itemId/$it" } ?: itemId
    val currentKey: String get() = track?.let { "$itemId/${it.trackId}" } ?: listKey
    val playable: Boolean
        get() = trackCurrent && preview?.playable != false && preview?.hasAudio != false &&
            (sourceTrackId == null || track != null) &&
            (track == null || mediaVersionId != null && track.durationMs > 0)
    val listTitle: String get() = track?.displayTitle ?: title

    fun book() =
        Book(
            itemId,
            title,
            mediaVersionId = position?.mediaVersionId,
            durationMs = preview?.durationMs,
            cover = preview?.coverUrl?.let(::Cover),
            card = Card(hasAudio = preview?.hasAudio != false, progressMs = position?.bookMs),
        )
}

@Serializable data class ShelfEntry(val item: Book, val addedAt: String)

@Serializable
data class FavoriteTracks(val mediaVersionId: String? = null, val trackIds: Set<String>)

@Serializable
data class TrackFavoriteAlbum(val item: Book, val trackCount: Int, val lastAddedAt: String)

@Serializable
data class TrackFavorite(
    val item: Book,
    val track: Track,
    val playable: Boolean,
    val mediaVersionId: String,
    val addedAt: String,
) {
    val title: String
        get() = track.label?.takeIf { it.isNotBlank() } ?: "第 ${track.ordinal} 集"

    val current: Boolean
        get() = mediaVersionId == item.mediaVersionId
}

// Old servers may include a reserved, unnamed entry even with named_only=true.
internal fun isBookListId(id: String) = id.isNotBlank() && id != "00000000-0000-0000-0000-000000000000"

@Serializable
data class BookList(
    val collectionId: String,
    val revision: Long,
    val name: String? = null,
    val items: List<Entry> = emptyList(),
    val itemCount: Int? = null,
    val containsItem: Boolean? = null,
    val trackCount: Int? = null,
) {
    val isNamed: Boolean
        get() = isBookListId(collectionId) && !name.isNullOrBlank()

    val label: String
        get() = requireNotNull(name)

    val sizeLabel: String
        get() {
            val tracks = trackCount ?: items.count { it.track != null }
            val books = (itemCount ?: items.size) - tracks
            return when {
                tracks == 0 -> "$books 本"
                books == 0 -> "$tracks 集"
                else -> "$books 本 · $tracks 集"
            }
        }
}

@Serializable
data class ListMember(val itemId: String, val trackId: String? = null)

internal fun listMember(key: String) =
    ListMember(key.substringBefore('/'), key.substringAfter('/', "").ifEmpty { null })

@Serializable
data class GroupMove(val entry: ListMember, val anchor: ListMember, val after: Boolean)

@Serializable
data class ListUpdate(
    val expectedRevision: Long,
    val itemIds: List<String>?,
    val name: String,
    val baseItemIds: List<String>? = null,
    val entries: List<ListMember>? = null,
    val baseEntries: List<ListMember>? = null,
    val groupMoves: List<GroupMove>? = null,
)

@Serializable
data class Bookmark(
    val bookmarkId: String,
    val revision: Long,
    val position: Position,
    val note: String,
)

@Serializable
data class MarkRequest(
    val note: String,
    val position: Position? = null,
    val expectedRevision: Long? = null,
)

@Serializable data class Completion(val completed: Boolean, val revision: Long)

@Serializable data class CompleteRequest(val completed: Boolean, val expectedRevision: Long)

@Serializable
data class Progress(val revision: Long, val position: Position? = null, val itemId: String = "")
