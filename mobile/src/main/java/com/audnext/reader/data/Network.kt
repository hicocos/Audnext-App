package com.audnext.reader.data

import com.audnext.reader.core.json
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import okhttp3.ConnectionPool
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Response
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

private val lanAuthority = Regex("""(?:[0-9.]+|\[[0-9a-fA-F:]+])(?::[0-9]{1,5})?/?""")

fun normalizeOrigin(input: String): String {
    val raw = input.trim()
    require(raw.isNotEmpty()) { "请输入站点地址" }
    val candidate = if ("://" in raw) raw else "https://$raw"
    val url = candidate.toHttpUrlOrNull() ?: error("站点地址格式有误")
    require(
        url.username.isEmpty() &&
            url.password.isEmpty() &&
            url.encodedPath == "/" &&
            url.query == null &&
            url.fragment == null &&
            candidate.none { it.isWhitespace() || it.isISOControl() } &&
            '@' !in candidate &&
            '\\' !in candidate
    ) {
        "请只填写站点地址和端口"
    }
    if (!url.isHttps) {
        val authority = candidate.substringAfter("://")
        require(
            lanAuthority.matches(authority) && url.isLanAddress() &&
                (':' in url.host || authority.removeSuffix("/").substringBefore(':') == url.host)
        ) {
            "HTTP 仅支持局域网私有 IP 地址，域名和公网地址请使用 HTTPS"
        }
    }
    return url.toString().removeSuffix("/")
}

fun resourceUrl(origin: String, path: String): String {
    require(path.startsWith("/api/v1/") && '\\' !in path) { "媒体地址无效" }
    val url = (origin + path).toHttpUrlOrNull() ?: error("媒体地址格式有误")
    require(url.belongsTo(origin)) { "拒绝跨站请求" }
    return url.toString()
}

internal fun HttpUrl.belongsTo(origin: String): Boolean =
    (isHttps || isLanAddress()) &&
        username.isEmpty() &&
        password.isEmpty() &&
        encodedPath.startsWith("/api/v1/") &&
        newBuilder().encodedPath("/").query(null).fragment(null).build().toString() == "$origin/"

@Serializable
private data class FailureDetails(
    val reason: String? = null,
    val retryAfterSeconds: Long? = null,
)

@Serializable
private data class ErrorBody(
    val code: String = "",
    val message: String = "",
    val requestId: String? = null,
    val details: FailureDetails? = null,
)

class ApiFailure(
    val status: Int,
    val code: String,
    val detail: String = "",
    val requestId: String? = null,
    val retryAfterSeconds: Long? = null,
    val reason: String? = null,
) : IOException(code) {
    val temporary
        get() = status == 408 || status == 429 || status >= 500
}

private fun ApiFailure.quotaMessage(): String {
    when (reason) {
        "devices" -> return "设备名额已满，请在网页登录页替换已退出的设备，或联系管理员"
        "active_downloads" -> return "下载名额已满，请检查本机和其他设备的下载"
        "active_playback" -> return "播放名额已满，请先结束其他设备的播放"
    }
    val seconds =
        retryAfterSeconds ?: return detail.ifBlank { "请求过于频繁或名额已满，稍后重试" }
    val minutes = seconds / 60 + if (seconds % 60 == 0L) 0 else 1
    val wait =
        when {
            seconds < 60 -> "$seconds 秒"
            minutes < 60 -> "$minutes 分钟"
            minutes % 60 == 0L -> "${minutes / 60} 小时"
            else -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
        }
    val label = if (reason == "feedback") "反馈和求书已达 24 小时限额" else "请求频繁"
    return "$label，请在 ${wait}后重试"
}

fun Throwable.explain(): String =
    when (this) {
        is ApiFailure ->
            when (code) {
                "GEETEST_REQUIRED" -> "需要完成人机验证"
                "GEETEST_FAILED" -> "验证失败或已过期，请重新验证"
                "MEMBERSHIP_EXPIRED" -> "账号已过期，可使用积分续期或联系管理员"
                "USERNAME_TAKEN" -> "这个用户名已经有人使用"
                "EMAIL_VERIFICATION_INVALID",
                "EMAIL_CODE_INVALID" -> "邮箱验证码不正确或已过期"
                "EMAIL_CODE_REQUIRED" -> "请先填写收到的邮箱验证码"
                "REGISTRATION_EMAIL_FAILED" -> "验证码发送失败，请稍后重试"
                "TELEGRAM_BINDING_REQUIRED" -> "请填写机器人提供的 Telegram 绑定码"
                "APP_PLAYBACK_REQUIRED" -> "站点暂未开放当前登录方式的播放权限，请联系站点管理员"
                "MEDIA_CHANNEL_RESTRICTED" -> "站点未开放此音频功能，请联系站点管理员"
                "SESSION_SUSPENDED",
                "SESSION_CLOSED" -> "播放会话已结束，点播放可重新连接"
                "PLAYBACK_TARGET_CHANGED" -> "播放目标已更新，请重试当前章节"
                "MEDIA_UNAVAILABLE" -> "服务器暂时无法提供这段音频，请检查书籍状态"
                "DOWNLOAD_NOT_READY" -> "整本下载尚未就绪，可在网页下载已就绪的单集，或联系书库管理员"
                "DIRECT_UNSUPPORTED" -> "此书包含无法直放的格式，请选择自动播放或转码"
                "RESUME_POSITION_REQUIRED",
                "MEDIA_VERSION_CHANGED" -> "音频版本已变化，请从目录重新选择起点"
                "CONFLICT_PENDING" -> "这本书有两处进度，请先选择续听位置"
                "REVISION_MISMATCH" -> "内容已在其他设备更新，请刷新后重试"
                "SYNC_WINDOW_EXPIRED" -> "这次收听的同步期限已过，记录已保留"
                "SYNC_RECEIPT_EXPIRED" -> "回执已归档，未确认记录已保留"
                "LOCAL_SIGN_IN" -> "登录已失效，请重新登录"
                else ->
                    when (status) {
                        401 -> "登录已失效，请重新登录"
                        403 -> detail.ifBlank { "没有访问权限，请检查账号和设备授权" }
                        404 -> "未找到对应内容，请核对站点和书库权限"
                        429 -> quotaMessage()
                        in 500..599 -> "服务器暂时不可用（$status）"
                        else -> detail.ifBlank { "请求失败（$code）" }
                    }
            }
        is SSLPeerUnverifiedException -> "站点地址与证书不匹配，请检查域名"
        is SSLException -> "无法建立安全连接，请检查 HTTPS 端口、证书和系统时间"
        is LanPaused -> message.orEmpty()
        is CertificateException -> "证书无效或已过期，请检查证书文件"
        is UnknownHostException,
        is ConnectException -> "无法连接服务器，请检查网络和站点地址"
        is SocketTimeoutException -> "网络连接超时，请稍后重试"
        is SerializationException -> "服务器返回的数据格式不兼容，请检查 Audnext 版本"
        is IllegalArgumentException,
        is IllegalStateException ->
            message?.takeIf { it.any { c -> c in '一'..'龥' } } ?: "参数或设备状态异常，请重试"
        is IOException -> "无法读取数据，请检查连接和存储空间（${javaClass.simpleName}）"
        else -> "操作未完成，请稍后重试"
    }

suspend inline fun <T> attempt(block: () -> T): Result<T> {
    return try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }
}

private fun Response.checked(): Response {
    if (isSuccessful) return this
    use {
        val data = runCatching {
            json.decodeFromString<ErrorBody>(peekBody(16384).string())
        }
            .getOrNull()
        throw ApiFailure(
            code,
            data?.code ?: header("X-Error-Code") ?: "HTTP_$code",
            data?.message.orEmpty(),
            data?.requestId ?: header("X-Request-ID"),
            header("Retry-After")?.toLongOrNull()?.takeIf { it >= 0 }
                ?: data?.details?.retryAfterSeconds?.takeIf { it >= 0 },
            data?.details?.reason,
        )
    }
}

/**
 * Serializes credential rotation across JSON calls, cover requests, media segments and downloads.
 */
internal class Credentials(
    initial: Tokens,
    private val id: String,
    private val origin: String,
    private val vault: Vault,
    private val publicApi: PublicApi,
    private val onExpired: () -> Unit,
) : Interceptor {
    @Volatile private var current = initial
    @Volatile private var closed = false

    fun invalidate() {
        closed = true
    }

    @Synchronized
    private fun refresh(old: Tokens): Tokens {
        if (closed) throw ApiFailure(401, "LOCAL_SIGN_IN")
        if (current != old) return current
        try {
            val new = publicApi.refresh(origin, old.refreshCookie(origin)).execute().siteCredentials(origin)
            if (closed) throw ApiFailure(401, "LOCAL_SIGN_IN")
            vault.replace(id, old, new)
            current = new
            return new
        } catch (e: ApiFailure) {
            if (e.status == 401 && !closed) {
                closed = true
                vault.forgetLogin(id, old)
                onExpired()
            }
            throw e
        } catch (e: LanPaused) {
            throw e
        } catch (e: Exception) {
            throw IOException("Refresh unavailable", e)
        }
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        if (closed) throw ApiFailure(401, "LOCAL_SIGN_IN")
        val request = chain.request()
        fun send(tokens: Tokens) = chain.proceed(request.withSiteSession(origin, tokens))
        val old = current
        val refreshed = old.accessUntilMillis <= System.currentTimeMillis() + 45_000
        val auth = if (refreshed) refresh(old) else old
        val response = send(auth)
        if (response.code != 401 || refreshed || request.body?.isOneShot() == true) return response
        response.close()
        return send(refresh(auth))
    }
}

internal fun http(
    origin: String,
    ca: String?,
    credentials: Credentials? = null,
    local: LocalHttp<*>? = null,
): OkHttpClient {
    require(normalizeOrigin(origin) == origin)
    require(if (origin.isLocalHttp) local?.origin == origin && ca == null else local == null)
    val builder =
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectionPool(ConnectionPool(5, 10, TimeUnit.SECONDS))
            .retryOnConnectionFailure(false)
            .addInterceptor { chain ->
                val request = chain.request()
                if (!request.url.belongsTo(origin)) throw IOException("Invalid origin")
                local?.requireNetwork()
                val response =
                    try {
                        chain.proceed(request)
                    } catch (e: IOException) {
                        // An idle peer can close a keep-alive before the next read. Never replay
                        // writes,
                        // authentication failures, TLS errors or a request cancelled by the user.
                        if (
                            request.method !in setOf("GET", "HEAD") ||
                                chain.call().isCanceled() ||
                                e is ApiFailure ||
                                e is LanPaused ||
                                e is SSLException ||
                                e is UnknownHostException
                        )
                            throw e
                        chain.proceed(request)
                    }
                response.checked()
            }
    if (credentials != null) builder.addInterceptor(credentials)
    local?.install(builder)
    if (ca != null) {
        val trust = trustedRoots(ca)
        val ssl = SSLContext.getInstance("TLS")
        ssl.init(null, arrayOf(trust), null)
        builder.sslSocketFactory(ssl.socketFactory, trust)
    }
    return builder.build()
}

internal inline fun <reified T> endpoints(origin: String, client: OkHttpClient): T =
    Retrofit.Builder()
        .baseUrl("$origin/api/v1/")
        .client(client)
        .addConverterFactory(
            json.asConverterFactory("application/json; charset=utf-8".toMediaType())
        )
        .build()
        .create(T::class.java)

internal fun publicApi(origin: String, ca: String?, local: LocalHttp<*>? = null) =
    endpoints<PublicApi>(origin, http(origin, ca, local = local))
