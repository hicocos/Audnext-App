package com.audnext.reader.data

import com.audnext.reader.domain.Device
import kotlinx.serialization.Serializable
import okhttp3.Cookie
import okhttp3.Request
import retrofit2.Response

/**
 * The site's same-origin session. These fields are the public JSON of login/refresh. Only the two
 * host-only cookies matching this exact origin and transport are accepted.
 */
@Serializable
data class SiteSession(
    val device: Device,
    val userId: String,
    val transport: String,
    val accessExpiresAt: String,
    val refreshExpiresAt: String,
)

private const val ACCESS_COOKIE = "audiobook-access"
private const val REFRESH_COOKIE = "audiobook-refresh"
private const val ACCESS_PATH = "/api/v1"
private const val REFRESH_PATH = "/api/v1/auth/refresh"

private fun cookieName(origin: String, name: String) =
    if (origin.isLocalHttp) name else "__Secure-$name"

internal fun Response<SiteSession>.siteCredentials(origin: String): Tokens {
    val site = body() ?: error("站点未返回登录信息")
    val url = raw().request.url
    check(isSuccessful && site.transport == "web" && url.belongsTo(origin) &&
        url.encodedPath in setOf("/api/v1/auth/login", REFRESH_PATH)) { "站点登录方式不兼容" }
    val cookies = Cookie.parseAll(url, headers())
    fun sessionValue(name: String, path: String): String {
        val cookie = cookies.singleOrNull { it.name == cookieName(origin, name) }
        check(
            cookie != null &&
                cookie.hostOnly &&
                cookie.domain == url.host &&
                cookie.secure == url.isHttps &&
                cookie.httpOnly &&
                cookie.path == path &&
                cookie.expiresAt > System.currentTimeMillis()
        ) {
            "站点未返回匹配的登录信息，请检查协议和反向代理设置"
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
        origin,
    )
}

internal fun Tokens.matchesSite(origin: String): Boolean =
    if (siteOrigin == null) origin.startsWith("https://") else siteOrigin == origin

internal fun Tokens.refreshCookie(origin: String): String {
    require(matchesSite(origin)) { "续期凭据与当前站点不匹配" }
    return "${cookieName(origin, REFRESH_COOKIE)}=$refreshToken"
}

internal fun Request.withSiteSession(origin: String, session: Tokens): Request {
    require(session.matchesSite(origin) && url.belongsTo(origin) && url.encodedPath != REFRESH_PATH) {
        "登录信息只可用于当前站点"
    }
    val builder =
        newBuilder()
            .removeHeader("Authorization")
            .header("Cookie", "${cookieName(origin, ACCESS_COOKIE)}=${session.accessToken}")
    if (method !in setOf("GET", "HEAD")) builder.header("Origin", origin)
    return builder.build()
}
