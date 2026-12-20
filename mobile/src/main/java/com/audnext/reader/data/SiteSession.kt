package com.audnext.reader.data

import com.audnext.reader.domain.Device
import kotlinx.serialization.Serializable
import okhttp3.Cookie
import okhttp3.Request
import retrofit2.Response

/**
 * The site's same-origin session. These fields are the public JSON of login/refresh. Only the two
 * cookies issued directly to this client are accepted, and only over HTTPS.
 */
@Serializable
data class SiteSession(
    val device: Device,
    val userId: String,
    val transport: String,
    val accessExpiresAt: String,
    val refreshExpiresAt: String,
)

private const val ACCESS_COOKIE = "__Secure-audiobook-access"
private const val REFRESH_COOKIE = "__Secure-audiobook-refresh"
private const val ACCESS_PATH = "/api/v1"
private const val REFRESH_PATH = "/api/v1/auth/refresh"

internal fun Response<SiteSession>.siteCredentials(): Tokens {
    val site = body() ?: error("站点未返回登录信息")
    val url = raw().request.url
    check(isSuccessful && site.transport == "web" && url.isHttps) { "站点登录方式不兼容" }
    val cookies = Cookie.parseAll(url, headers())
    fun sessionValue(name: String, path: String): String {
        val cookie = cookies.singleOrNull { it.name == name }
        check(
            cookie != null &&
                cookie.hostOnly &&
                cookie.domain == url.host &&
                cookie.secure &&
                cookie.httpOnly &&
                cookie.path == path &&
                cookie.expiresAt > System.currentTimeMillis()
        ) {
            "站点未返回有效的安全登录信息，请确认 HTTPS 和反向代理设置"
        }
        return cookie.value
    }
    return Tokens(
        site.device,
        site.userId,
        sessionValue(ACCESS_COOKIE, ACCESS_PATH),
        sessionValue(REFRESH_COOKIE, REFRESH_PATH),
        site.accessExpiresAt,
        site.refreshExpiresAt,
    )
}

internal fun Tokens.refreshCookie(): String = "$REFRESH_COOKIE=$refreshToken"

internal fun Request.withSiteSession(origin: String, session: Tokens): Request {
    require(url.belongsTo(origin) && url.encodedPath != REFRESH_PATH) { "登录信息只可用于当前站点" }
    val builder =
        newBuilder()
            .removeHeader("Authorization")
            .header("Cookie", "$ACCESS_COOKIE=${session.accessToken}")
    if (method !in setOf("GET", "HEAD")) builder.header("Origin", origin)
    return builder.build()
}
