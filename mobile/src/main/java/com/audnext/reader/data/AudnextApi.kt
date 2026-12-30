package com.audnext.reader.data

import com.audnext.reader.domain.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import okhttp3.RequestBody
import retrofit2.Call
import retrofit2.http.*

@Serializable
data class Login(
    val username: String,
    val password: String,
    val deviceName: String,
    val deviceId: String? = null,
    val telegram: Map<String, String>? = null,
    val geetest: JsonObject? = null,
    val transport: String = "web",
) {
    override fun toString() = "Login(…) "
}

@Serializable
data class Tokens(
    val device: Device,
    val userId: String,
    val accessToken: String,
    val refreshToken: String,
    val accessExpiresAt: String,
    val refreshExpiresAt: String,
    // Earlier installations have HTTPS-only credentials with no recorded origin.
    val siteOrigin: String? = null,
) {
    @kotlinx.serialization.Transient val accessUntilMillis = accessExpiresAt.epochMillis()

    init {
        require(
            listOf(accessToken, refreshToken).all { value ->
                value.isNotEmpty() &&
                    value.all {
                        it in '!'..'~' && it != ';' && it != ',' && it != '"' && it != '\\'
                    }
            }
        ) {
            "登录响应格式有误，请检查站点版本"
        }
    }

    override fun toString() = "Tokens(…)"
}

@Serializable
data class Challenge(val captchaId: String, val mode: String, val riskType: String? = null)

interface PublicApi {
    @GET("site") suspend fun site(): Site

    @POST("auth/registration-code")
    suspend fun registrationCode(@Header("Origin") origin: String, @Body body: JsonObject)

    @POST("auth/join")
    suspend fun register(@Header("Origin") origin: String, @Body body: JsonObject): JsonObject

    @POST("auth/recover")
    suspend fun recover(@Header("Origin") origin: String, @Body body: JsonObject)

    @POST("auth/membership-points")
    suspend fun points(@Header("Origin") origin: String, @Body body: JsonObject): Wallet

    @POST("auth/renew-membership")
    suspend fun extend(
        @Header("Origin") origin: String,
        @Body body: JsonObject,
        @Header("Idempotency-Key") key: String,
    ): JsonObject

    @POST("auth/login")
    suspend fun login(
        @Header("Origin") origin: String,
        @Body login: Login,
    ): retrofit2.Response<SiteSession>

    @POST("geetest/challenge")
    suspend fun challenge(@Header("Origin") origin: String, @Body body: Map<String, String>): Challenge

    // Called synchronously on the OkHttp worker, using the separate client without a Bearer
    // interceptor.
    @POST("auth/refresh")
    fun refresh(
        @Header("Origin") origin: String,
        @Header("Cookie") cookie: String,
    ): Call<SiteSession>
}

interface ReaderApi {
    @PUT("me/presence?client=android")
    suspend fun presence(@Query("state") state: String)

    @GET("me/export") suspend fun recordExport(): ExportStatus

    @POST("me/export") suspend fun requestRecordExport(@Header("Origin") origin: String): ExportJob

    @POST("me/export/{id}/next")
    suspend fun nextRecordExport(
        @Path("id") id: String,
        @Header("Origin") origin: String,
    ): ExportJob

    @Streaming
    @GET("me/export/{id}")
    suspend fun readRecordExport(@Path("id") id: String): okhttp3.ResponseBody

    @GET("me") suspend fun me(): Account

    @PUT("me/preferences") suspend fun appearance(@Body value: Appearance): Appearance

    @POST("me/avatar/authorize") suspend fun requestAvatar(@Body body: JsonObject): AvatarPermit

    @PUT("me/avatar")
    suspend fun uploadAvatar(
        @Header("X-Avatar-Upload") permit: String?,
        @Body image: RequestBody,
    ): AvatarResult

    @DELETE("me/avatar") suspend fun removeAvatar()

    @POST("me/password") suspend fun changePassword(@Body body: Map<String, String>)

    @POST("me/logout-others") suspend fun logoutOthers()

    @GET("me/email") suspend fun email(): EmailStatus

    @PUT("me/email") suspend fun email(@Body update: JsonObject): EmailStatus

    @POST("me/email/resend") suspend fun resendEmail()

    @POST("me/email/verify") suspend fun verifyEmail(@Body body: Map<String, String>)

    @GET("me/security-events")
    suspend fun security(@Query("before") before: Long? = null): List<SecurityEvent>

    @GET("me/telegram") suspend fun telegram(): TelegramAccount

    @PUT("me/telegram")
    suspend fun telegram(
        @Header("Origin") origin: String,
        @Body setting: ReminderSetting,
    ): TelegramAccount

    @GET("me/notifications/summary")
    suspend fun notifications(
        @Query("include_messages") includeMessages: Boolean? = null
    ): NotificationList

    @GET("me/messages/{id}") suspend fun siteMessage(@Path("id") id: String): SiteMessage

    @GET("me/notifications")
    suspend fun moreNotifications(
        @Query("recent") recent: Boolean = true,
        @Query("after") after: String? = null,
        @Query("unread") unread: Boolean? = null,
        @Query("include_messages") includeMessages: Boolean? = null,
    ): List<Notice>

    @PUT("me/notifications/{id}/read") suspend fun markRead(@Path("id") id: String)

    @PUT("me/notifications/{id}/read-through")
    suspend fun readThrough(
        @Path("id") id: String,
        @Query("include_messages") includeMessages: Boolean? = null,
    ): JsonObject

    @DELETE("me/notifications/{id}") suspend fun removeNotice(@Path("id") id: String)

    @DELETE("me/feedback/{id}")
    suspend fun hideFeedback(@Path("id") id: String, @Query("revision") revision: Long)

    @GET("me/feedback/{id}") suspend fun message(@Path("id") id: String): Feedback

    @POST("auth/logout") suspend fun logout()

    @GET("devices")
    suspend fun devices(
        @Query("state") state: String = "active",
        @Query("limit") limit: Int = 100,
    ): Page<Device>

    @POST("devices/{id}/revoke") suspend fun revoke(@Path("id") id: String): Device

    @GET("libraries")
    suspend fun libraries(
        @Query("limit") limit: Int = 100,
        @Query("cursor") cursor: String? = null,
    ): Page<Library>

    @GET("me/library-home")
    suspend fun home(
        @Query("library_id") library: String? = null,
        @Query("recent_limit") limit: Int = 12,
    ): LibraryHome

    @GET("me/continue")
    suspend fun recent(
        @Query("library_id") library: String? = null,
        @Query("limit") limit: Int = 30,
        @Query("cursor") cursor: String? = null,
        @Query("preview") preview: Boolean = true,
    ): Page<Entry>

    @GET("items")
    suspend fun books(
        @Query("library_id") library: String? = null,
        @Query("q") query: String? = null,
        @Query("sort") sort: String? = null,
        @Query("author_id") author: String? = null,
        @Query("narrator_id") narrator: String? = null,
        @Query("series_id") series: String? = null,
        @Query("listening") listening: String? = null,
        @Query("availability") availability: String? = null,
        @Query("has_audio") audio: Boolean? = null,
        @Query("cursor") cursor: String? = null,
        @Query("limit") limit: Int = 36,
        @Query("cards") cards: Boolean = true,
        @Query("include_total") includeTotal: Boolean? = null,
    ): Page<Book>

    @GET("discovery/entities")
    suspend fun entities(
        @Query("kind") kind: String,
        @Query("q") query: String? = null,
        @Query("library_id") library: String? = null,
        @Query("cursor") cursor: String? = null,
        @Query("limit") limit: Int = 48,
        @Query("include_total") includeTotal: Boolean? = null,
    ): Page<EntityRow>

    @GET("items/{id}") suspend fun book(@Path("id") id: String): Book

    @GET("items/{id}/history")
    suspend fun history(
        @Path("id") id: String,
        @Query("cursor") cursor: String? = null,
        @Query("limit") limit: Int = 80,
    ): Page<ListeningEvent>

    @DELETE("items/{id}/history/{event}")
    suspend fun hideEvent(@Path("id") id: String, @Path("event") event: String)

    @DELETE("me/recent/{id}")
    suspend fun hideRecent(
        @Path("id") id: String,
        @Query("shelf") shelf: String,
        @Query("revision") revision: Long,
    )

    @GET("items/{id}/progress") suspend fun progress(@Path("id") id: String): Progress

    @GET("items/{id}/skip-settings")
    suspend fun skipSettings(@Path("id") id: String): SkipRecord

    @PUT("items/{id}/skip-settings")
    suspend fun setSkipSettings(
        @Path("id") id: String,
        @Body body: SkipChange,
        @Header("Idempotency-Key") key: String,
    ): SkipRecord

    @GET("items/{id}/completion") suspend fun completion(@Path("id") id: String): Completion

    @PUT("items/{id}/completion")
    suspend fun complete(
        @Path("id") id: String,
        @Body body: CompleteRequest,
        @Header("Idempotency-Key") key: String = newId(),
    ): Completion

    @GET("me/shelf")
    suspend fun favorites(
        @Query("cursor") cursor: String? = null,
        @Query("limit") limit: Int = 36,
        @Query("cards") cards: Boolean = true,
        @Query("recent") recent: Boolean = true,
    ): Page<ShelfEntry>

    @PUT("me/shelf/{id}") suspend fun favorite(@Path("id") id: String): ShelfEntry

    @DELETE("me/shelf/{id}") suspend fun unfavorite(@Path("id") id: String)

    @GET("me/track-favorites/albums")
    suspend fun trackFavoriteAlbums(
        @Query("cursor") cursor: String? = null,
        @Query("limit") limit: Int = 36,
    ): Page<TrackFavoriteAlbum>

    @GET("me/track-favorites")
    suspend fun trackFavorites(
        @Query("cursor") cursor: String? = null,
        @Query("item_id") itemId: String? = null,
        @Query("limit") limit: Int = 36,
    ): Page<TrackFavorite>

    @GET("me/track-favorites/{item}")
    suspend fun favoriteTracks(@Path("item") item: String): FavoriteTracks

    @PUT("me/track-favorites/{item}/{track}")
    suspend fun favoriteTrack(@Path("item") item: String, @Path("track") track: String)

    @DELETE("me/track-favorites/{item}/{track}")
    suspend fun unfavoriteTrack(@Path("item") item: String, @Path("track") track: String)

    @GET("me/collections?named_only=true&include_tracks=true")
    suspend fun collections(
        @Query("collection_id") id: String? = null,
        @Query("summary") summary: Boolean? = null,
        @Query("contains_item") contains: String? = null,
        @Query("contains_track") containsTrack: String? = null,
        @Query("preview") preview: Boolean? = null,
    ): Page<BookList>

    @PUT("me/collections/{id}")
    suspend fun saveList(
        @Path("id") id: String,
        @Body body: ListUpdate,
        @Header("Idempotency-Key") key: String = newId(),
    ): JsonObject

    @DELETE("me/collections/{id}")
    suspend fun deleteList(
        @Path("id") id: String,
        @Query("expected_revision") revision: Long,
        @Query("include_tracks") includeTracks: Boolean? = null,
    )

    @GET("items/{id}/bookmarks")
    suspend fun bookmarks(
        @Path("id") id: String,
        @Query("cursor") cursor: String? = null,
        @Query("limit") limit: Int = 100,
    ): Page<Bookmark>

    @POST("items/{id}/bookmarks")
    suspend fun bookmark(
        @Path("id") id: String,
        @Body body: MarkRequest,
        @Header("Idempotency-Key") key: String = newId(),
    ): Bookmark

    @PATCH("items/{id}/bookmarks/{mark}")
    suspend fun updateMark(
        @Path("id") id: String,
        @Path("mark") mark: String,
        @Body body: MarkRequest,
        @Header("Idempotency-Key") key: String = newId(),
    ): Bookmark

    @DELETE("items/{id}/bookmarks/{mark}")
    suspend fun deleteMark(
        @Path("id") id: String,
        @Path("mark") mark: String,
        @Query("expected_revision") revision: Long,
        @Header("Idempotency-Key") key: String = newId(),
    )

    @GET("items/{id}/media-versions/{version}/download")
    suspend fun manifest(@Path("id") id: String, @Path("version") version: String): DownloadManifest

    @DELETE("me/downloads/{version}") suspend fun releaseDownload(@Path("version") version: String)

    @POST("playback/sessions")
    suspend fun create(@Body body: CreateSession, @Header("Idempotency-Key") key: String): Playback

    @POST("playback/sessions/cancel-creation")
    suspend fun cancel(@Body body: CreateSession, @Header("Idempotency-Key") key: String)

    @GET("playback/sessions/{id}") suspend fun session(@Path("id") id: String): Session

    @GET("playback/sessions/{id}/playback")
    suspend fun target(@Path("id") id: String, @Query("target_id") targetId: String): Playback

    @POST("playback/sessions/{id}/playback")
    suspend fun select(
        @Path("id") id: String,
        @Body body: PlaybackTargetRequest,
        @Header("Idempotency-Key") key: String = newId(),
    ): Playback

    @POST("playback/sessions/{id}/renew")
    suspend fun renew(
        @Path("id") id: String,
        @Header("Idempotency-Key") key: String = newId(),
    ): Session

    @POST("playback/sessions/{id}/close") suspend fun close(@Path("id") id: String): Session

    @POST("sync/batches") suspend fun submit(@Body body: RequestBody): BatchReceipt

    @GET("sync/batches/{id}") suspend fun receipt(@Path("id") id: String): BatchReceipt

    @GET("sync/conflicts")
    suspend fun conflicts(
        @Query("state") state: String = "pending",
        @Query("item_id") item: String? = null,
        @Query("cursor") cursor: String? = null,
        @Query("limit") limit: Int = 100,
    ): Page<Conflict>

    @GET("sync/conflicts/{id}") suspend fun conflict(@Path("id") id: String): Conflict

    @POST("sync/conflicts/{id}/resolve")
    suspend fun resolve(
        @Path("id") id: String,
        @Body body: ResolveRequest,
        @Header("Idempotency-Key") key: String,
    ): Resolution

    @GET("me/listening")
    suspend fun listening(@Query("days") days: Int, @Query("time_zone") zone: String): Listening

    @GET("me/membership-points") suspend fun wallet(): Wallet

    @POST("me/membership-points/claim") suspend fun claim(@Body body: Claim): Wallet

    @POST("me/renew-membership")
    suspend fun renewMembership(
        @Body body: Redeem,
        @Header("Idempotency-Key") key: String,
    ): JsonObject

    @GET("me/feedback")
    suspend fun feedback(
        @Query("recent") recent: Boolean = true,
        @Query("after") after: String? = null,
    ): List<Feedback>

    @POST("me/feedback") suspend fun sendFeedback(@Body body: Map<String, String>): Feedback
}
