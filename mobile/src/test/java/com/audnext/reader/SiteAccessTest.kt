package com.audnext.reader

import com.audnext.reader.data.*
import com.audnext.reader.domain.*
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.*
import org.junit.Test

class SiteAccessTest {
    private val origin = "https://books.example.org"
    private val session =
        SiteSession(Device("reader"), "id", "web", "2030-01-01T00:00:00Z", "2031-01-01T00:00:00Z")
    private val access = "__Secure-audiobook-access=sample-a; Path=/api/v1; Secure; HttpOnly"
    private val refresh =
        "__Secure-audiobook-refresh=sample-r; Path=/api/v1/auth/refresh; Secure; HttpOnly"

    private fun response(
        vararg cookies: String,
        url: String = origin,
        body: SiteSession = session,
    ) =
        retrofit2.Response.success(
            body,
            okhttp3.Response.Builder()
                .request(Request.Builder().url("$url/api/v1/auth/login").build())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .apply { cookies.forEach { addHeader("Set-Cookie", it) } }
                .build(),
        )

    @Test
    fun loginAndRefreshUseSeparateCookies() {
        val tokens = response(access, refresh).siteCredentials(origin)
        assertEquals("web", Login("name", "sample", "device").transport)
        assertEquals("reader", tokens.device.deviceId)
        val read =
            Request.Builder().url("$origin/api/v1/me").build().withSiteSession(origin, tokens)
        assertEquals("__Secure-audiobook-access=sample-a", read.header("Cookie"))
        assertNull(read.header("Authorization"))
        assertEquals("__Secure-audiobook-refresh=sample-r", tokens.refreshCookie(origin))
        val write =
            read.newBuilder().post("".toRequestBody()).build().withSiteSession(origin, tokens)
        assertEquals(origin, write.header("Origin"))
        assertEquals(read.header("Cookie"), write.header("Cookie"))
    }

    @Test
    fun localCookiesRequireExactTransportHostAndPort() {
        val local = "http://192.168.1.7:8080"
        val tls = "https://192.168.1.7:8080"
        val plainAccess = access.removePrefix("__Secure-").replace("; Secure", "")
        val plainRefresh = refresh.removePrefix("__Secure-").replace("; Secure", "")
        val tokens = response(plainAccess, plainRefresh, url = local).siteCredentials(local)
        assertEquals("audiobook-refresh=sample-r", tokens.refreshCookie(local))
        val write = Request.Builder().url("$local/api/v1/sync/batches")
            .post("".toRequestBody()).build().withSiteSession(local, tokens)
        assertEquals("audiobook-access=sample-a", write.header("Cookie"))
        assertEquals(local, write.header("Origin"))
        assertNull(write.header("Authorization"))
        for (other in listOf(tls, "http://192.168.1.7:8081", "http://192.168.1.8:8080")) {
            val request = Request.Builder().url("$other/api/v1/me").build()
            assertThrows(Exception::class.java) { request.withSiteSession(other, tokens) }
            assertThrows(Exception::class.java) { tokens.refreshCookie(other) }
        }
        val old = response(access, refresh, url = tls).siteCredentials(tls).copy(siteOrigin = null)
        assertTrue(old.matchesSite(tls))
        assertFalse(old.matchesSite(local))
        assertThrows(Exception::class.java) { write.withSiteSession(local, old) }
        assertThrows(Exception::class.java) { old.refreshCookie(local) }
        assertThrows(Exception::class.java) {
            response(plainAccess, plainRefresh, url = tls).siteCredentials(tls)
        }
        for (invalid in listOf(
            response(access, refresh, url = local),
            response(plainAccess, plainRefresh + "; Secure", url = local),
            response(plainAccess, plainRefresh + "; Domain=192.168.1.7", url = local),
            response(plainAccess.replace("; HttpOnly", ""), plainRefresh, url = local),
            response(plainAccess, plainRefresh, url = "http://192.168.1.7:8081"),
            response(plainAccess, plainRefresh, url = "http://example.org"),
        )) {
            assertThrows(Exception::class.java) { invalid.siteCredentials(local) }
        }
    }

    @Test
    fun invalidSessionMetadataIsRejected() {
        val invalid =
            listOf(
                response(access),
                response(refresh),
                response(access, refresh, access),
                response(access.replace("; HttpOnly", ""), refresh),
                response(access, refresh.replace("; Secure", "")),
                response(access, refresh + "; Domain=books.example.org"),
                response(access + "; Max-Age=0", refresh),
                response(access, refresh.replace("/auth/refresh", "")),
                response(access, refresh, url = "http://books.example.org"),
                response(access, refresh, body = session.copy(transport = "bearer")),
            )
        invalid.forEach { assertTrue(runCatching { it.siteCredentials(origin) }.isFailure) }
    }

    @Test
    fun siteSessionCanOnlyBeSentToTheCurrentApi() {
        val tokens = response(access, refresh).siteCredentials(origin)
        listOf(
                "https://other.example.org/api/v1/me",
                "$origin:8443/api/v1/me",
                "$origin/cover",
                "$origin/api/v1/auth/refresh",
            )
            .forEach {
                val request = Request.Builder().url(it).build()
                assertTrue(runCatching { request.withSiteSession(origin, tokens) }.isFailure)
            }
    }

    @Test
    fun downloadRequiresAnExplicitBookGrantAndPlayableVersion() {
        val site = Site("site")
        val book = Book("A", "A", "library", "v1", permissions = Permissions(true, true))
        assertTrue(site.allowsDownload(book))
        assertFalse(site.copy(webDownload = false).allowsDownload(book))
        assertFalse(site.copy(maintenance = true).allowsDownload(book))
        assertFalse(site.allowsDownload(book.copy(permissions = null)))
        assertFalse(site.allowsDownload(book.copy(permissions = Permissions(true, false))))
        assertFalse(site.allowsDownload(book.copy(mediaVersionId = null)))
        assertFalse(site.allowsDownload(book.copy(availability = "missing")))
        assertFalse(site.allowsDownload(book.copy(card = Card(hasAudio = false))))
    }

    @Test
    fun revokedAndPreviousSessionGrantsAreNotReusable() {
        val access = DownloadAccess()
        val site = Site("site")
        val first = Book("A", "A", "lib", "v1", permissions = Permissions(true, true))
        val other = first.copy(itemId = "B", libraryId = "other")
        val epoch = access.epoch
        assertFalse(access.permits(site, first))
        access.record(site, first, epoch)
        access.record(site, other, epoch)
        assertTrue(access.permits(site, first))
        assertFalse(access.permits(site, first.copy(mediaVersionId = "v2")))
        access.record(site, first.copy(itemId = "C", permissions = Permissions(true, false)), epoch)
        assertFalse(access.permits(site, first))
        assertTrue(access.permits(site, other))
        access.clear()
        access.record(site, first, epoch)
        assertTrue(access.grants.value.isEmpty())
        assertFalse(DownloadAccess().permits(site, other))
    }
}
