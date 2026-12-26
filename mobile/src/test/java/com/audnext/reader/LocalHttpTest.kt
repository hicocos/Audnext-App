package com.audnext.reader

import com.audnext.reader.data.*
import com.audnext.reader.domain.BookLink
import com.audnext.reader.domain.Site
import com.audnext.reader.feature.siteFromCode
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class LocalHttpTest {
    private val origin = "http://10.0.0.7:8080"
    private val approvals = mutableMapOf<String, String>()
    private var boot = 10
    private var network: Long? = 101
    private var wifi = true

    private fun restart(site: String = origin, current: () -> Long? = { network }): LocalHttp<Long> {
        val consent = WifiConsent<Long>(
            identify = { if (wifi) wifiConnectionId(boot, it) else null },
            read = approvals::get,
            write = { key, value ->
                if (value == null) approvals.remove(key) else approvals[key] = value
            },
        )
        return LocalHttp(site, current, consent) { Socket() }
    }

    @Test
    fun onlyTheSameWifiSiteAndPortSurviveProcessRestart() {
        restart().approve(101)
        assertEquals(101L, restart().requireNetwork())
        assertNull(restart("http://10.0.0.8:8080").network.value)
        val other = "http://10.0.0.7:8081"
        assertNull(restart(other).network.value)
        restart(other).approve(101)
        restart().revoke()
        assertNull(restart().network.value)
        assertEquals(101L, restart(other).requireNetwork())
    }

    @Test
    fun reconnectOrRebootWhileStoppedInvalidatesOldDecision() {
        restart().approve(101)
        network = 102
        assertNull(restart().network.value)
        network = 101
        assertNull(restart().network.value)
        restart().approve(101)
        boot++
        assertNull(restart().network.value)
        assertTrue(approvals.isEmpty())
    }

    @Test
    fun losingTheNetworkOrChangingItDuringRestoreDoesNotLeaveConsentBehind() {
        val site = restart()
        site.approve(101)
        network = null
        site.onNetworkChanged(null)
        network = 101
        assertNull(restart().network.value)
        restart().approve(101)
        val snapshot = listOf(101L, 102L).iterator()
        assertNull(restart { snapshot.next() }.network.value)
        assertTrue(approvals.isEmpty())
        restart().approve(101)
        network = null
        assertNull(restart().network.value)
        assertTrue(approvals.isEmpty())
    }

    @Test
    fun ethernetOrUnknownConnectionIdentityAllowsOnlyExplicitInProcessConsent() {
        restart().approve(101)
        wifi = false
        assertNull(restart().network.value)
        val wired = restart()
        wired.approve(101)
        assertEquals(101L, wired.requireNetwork())
        assertNull(restart().network.value)
        wifi = true
        boot = -1
        restart().approve(101)
        assertNull(restart().network.value)
        assertNull(wifiConnectionId(0, 101))
        assertNull(wifiConnectionId(10, 0))
        assertTrue(approvals.isEmpty())
    }

    @Test
    fun onlyExplicitPrivateLiteralsCanUseHttp() {
        assertEquals("https://192.168.1.2:8080", normalizeOrigin("192.168.1.2:8080"))
        assertEquals("https://books.example", normalizeOrigin("books.example"))
        assertEquals("http://10.0.0.2", normalizeOrigin(" HTTP://10.0.0.2:80/ "))
        for (host in listOf("10.3.4.5", "172.16.0.1", "172.31.255.254", "192.168.1.2", "[fd12::1]", "[fc00::2]")) {
            val origin = "http://$host:8080"
            assertEquals(origin, normalizeOrigin(origin))
            assertEquals("$origin/api/v1/media/file", resourceUrl(origin, "/api/v1/media/file"))
        }
        for (host in listOf(
            "example.com", "localhost", "books.local", "lan.audnext.invalid", "127.0.0.1", "0.0.0.0",
            "8.8.8.8", "169.254.169.254", "100.64.0.1", "172.15.255.255", "172.32.0.1",
            "192.167.1.2", "192.169.1.2", "10.1", "010.0.0.1", "10.300.0.1", "0xc0a80001",
            "10.0.0.1.example.org", "[::1]", "[fe80::1]", "[2001:db8::1]", "[::ffff:a00:1]",
            "a@10.0.0.1", "10.0.0.1:0", "10.0.0.1:99999", "10.0.0.1/a/..", "10.0.0.1#x",
            "10.0.0.1?test=1", "10.0.0.1%2e", "10.0.0.1\\@other", "10.0.\n0.1",
        )) {
            assertTrue(host, runCatching { normalizeOrigin("http://$host") }.isFailure)
        }
        assertThrows(Exception::class.java) { resourceUrl("http://books.example", "/api/v1/site") }
        assertThrows(Exception::class.java) { resourceUrl("http://192.168.1.3", "/api/v1/../../admin") }
    }

    @Test
    fun foreignInputDoesNotOptInOrShareProfiles() {
        val address = "http://10.0.0.7:8080"
        assertThrows(Exception::class.java) { siteFromCode(address) }
        assertNull(BookLink.parse("$address/app/#/reader/book/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"))
        val profile = Profile(address, Site("Books"), "name", "d", "u")
        assertNotEquals(profile.id, profile.copy(siteUrl = "https://10.0.0.7:8080").id)
        assertNotEquals(profile.id, profile.copy(siteUrl = "http://10.0.0.7:8081").id)
        assertThrows(Exception::class.java) { http(address, null) }
        val gate = LocalHttp(address, { 1 }) { Socket() }
        assertThrows(Exception::class.java) { http("http://10.0.0.7:8081", null, local = gate) }
        assertThrows(Exception::class.java) { http("https://10.0.0.7:8080", null, local = gate) }
        assertThrows(Exception::class.java) { http(address, "ca", local = gate) }
    }

    @Test
    fun networkChangesRevokeApprovalEvenWhenTheOldNetworkReturns() {
        var current: Int? = 1
        val origin = "http://10.0.0.7:8080"
        val site = LocalHttp(origin, { current }) { Socket() }
        val other = LocalHttp("http://10.0.0.7:8081", { current }) { Socket() }
        assertThrows(LanPaused::class.java) { site.requireNetwork() }
        site.approve(1)
        assertEquals(1, site.requireNetwork())
        assertThrows(LanPaused::class.java) { other.requireNetwork() }
        current = 2
        // An interceptor must stop a call even before the platform delivers its callback.
        assertThrows(LanPaused::class.java) { site.requireNetwork() }
        assertThrows(IllegalStateException::class.java) { site.approve(1) }
        site.approve(2)
        current = null
        site.onNetworkChanged(null)
        current = 2
        site.onNetworkChanged(2)
        assertNull(site.network.value)
        assertThrows(LanPaused::class.java) { site.requireNetwork() }
    }

    @Test
    fun privateRoutePreservesOriginRejectsRedirectsAndClosesStreamsOnRevocation() {
        MockWebServer().use { server ->
            val loopback = InetAddress.getByName("127.0.0.1")
            server.start(loopback, 0)
            val origin = "http://192.168.1.5:${server.port}"
            val opened = mutableListOf<Socket>()
            val gate = LocalHttp(origin, { "wifi" }) { network ->
                assertEquals("wifi", network)
                object : Socket() {
                    override fun connect(endpoint: SocketAddress, timeout: Int) {
                        val destination = endpoint as InetSocketAddress
                        assertEquals("192.168.1.5", destination.address.hostAddress)
                        assertEquals(server.port, destination.port)
                        super.connect(InetSocketAddress(loopback, server.port), timeout)
                    }
                }.also { opened += it }
            }
            val client = http(origin, null, local = gate)
            val url = "$origin/api/v1/site"
            fun read(address: String) = client.newCall(Request.Builder().url(address).build()).execute()
            assertThrows(LanPaused::class.java) { read(url) }
            gate.approve("wifi")
            assertThrows(IOException::class.java) { read("http://192.168.1.6:${server.port}/api/v1/site") }
            assertThrows(IOException::class.java) { read("$origin/non-api") }
            assertTrue(opened.isEmpty())
            server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "$origin/api/v1/other"))
            assertEquals(302, assertThrows(ApiFailure::class.java) { read(url) }.status)
            assertEquals(1, server.requestCount)
            assertEquals("192.168.1.5:${server.port}", server.takeRequest().getHeader("Host"))
            server.enqueue(MockResponse().setBody("content"))
            read(url).use { response ->
                assertEquals(url, response.request.url.toString())
                gate.revoke()
                assertTrue(opened.isNotEmpty() && opened.all { it.isClosed })
            }
            assertThrows(LanPaused::class.java) { read(url) }
            assertEquals(2, server.requestCount)
        }
    }
}
