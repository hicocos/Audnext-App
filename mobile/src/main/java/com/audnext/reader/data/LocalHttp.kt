package com.audnext.reader.data

import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.Proxy
import java.net.Socket
import java.net.UnknownHostException
import java.util.WeakHashMap
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/** Only numeric RFC 1918 and IPv6 ULA destinations. No name resolution or alternate IPv4 syntax. */
internal fun HttpUrl.isLanAddress(): Boolean {
    if (isHttps) return false
    if (':' in host) {
        // HttpUrl already validated and canonicalized the IPv6 literal.
        val high = host.substringBefore(':').toIntOrNull(16) ?: return false
        return high in 0xfc00..0xfdff
    }
    val parts = host.split('.')
    if (parts.size != 4) return false
    val octets = parts.map { part ->
        val value = part.toIntOrNull() ?: return false
        if (value !in 0..255 || part != value.toString()) return false
        value
    }
    return octets[0] == 10 ||
        (octets[0] == 172 && octets[1] in 16..31) ||
        (octets[0] == 192 && octets[1] == 168)
}

internal val String.isLocalHttp get() = startsWith("http://")

internal class LanPaused : ConnectException("局域网连接已暂停，请在可信网络上重新确认")

// Android's Network Security Configuration accepts individual hosts, not address ranges.
// Only this non-resolving name has a cleartext exception. The site's private client supplies
// its sole address and pins every socket to the approved network. No system DNS or proxy.
private const val ROUTE = "lan.audnext.invalid"

/** Android may reuse a network handle across boots. Both pieces must be available. */
internal fun wifiConnectionId(boot: Int, handle: Long): String? =
    if (boot > 0 && handle != 0L) "$boot/$handle" else null

/** Only the current Wi-Fi connection can be remembered. A missing identity fails closed. */
internal class WifiConsent<N : Any>(
    private val identify: (N) -> String?,
    private val read: (String) -> String?,
    private val write: (String, String?) -> Unit,
) {
    fun restore(origin: String, activeNetwork: () -> N?): N? {
        val saved = read(origin) ?: return null
        val current = activeNetwork()
        if (current != null && identify(current) == saved && current == activeNetwork()) return current
        forget(origin)
        return null
    }

    fun remember(origin: String, network: N) = write(origin, identify(network))

    fun forget(origin: String) = write(origin, null)
}

/** One origin, including the port. A restored decision gets a new in-memory grant. */
internal class LocalHttp<N : Any>(
    val origin: String,
    private val activeNetwork: () -> N?,
    private val consent: WifiConsent<N>? = null,
    private val openSocket: (N) -> Socket,
) {
    private val target = origin.toHttpUrl().also {
        require(it.isLanAddress() && normalizeOrigin(origin) == origin)
    }
    private val address =
        if (':' in target.host) InetAddress.getByName(target.host)
        else InetAddress.getByAddress(target.host.split('.').map { it.toInt().toByte() }.toByteArray())
    private val dispatcher = Dispatcher()
    private val pool = ConnectionPool(5, 10, TimeUnit.SECONDS)
    private val open = WeakHashMap<Socket, Unit>()
    private val approved = MutableStateFlow<N?>(null)
    val network = approved.asStateFlow()

    private class Grant
    @Volatile private var grant: Grant? = null

    init {
        consent?.restore(origin, activeNetwork)?.let { current ->
            grant = Grant()
            approved.value = current
        }
    }

    @Synchronized
    fun approve(expected: N) {
        check(expected == activeNetwork()) { "网络已变化，请重新确认" }
        if (approved.value == expected) return
        revoke()
        consent?.remember(origin, expected)
        grant = Grant()
        approved.value = expected
    }

    @Synchronized
    fun onNetworkChanged(current: N?) {
        if (current != approved.value) revoke()
    }

    @Synchronized
    fun revoke() {
        if (grant == null) return
        grant = null
        approved.value = null
        consent?.forget(origin)
        dispatcher.cancelAll()
        // Streaming callers may keep reading a response after it leaves the dispatcher.
        for (socket in open.keys.toList()) {
            try {
                socket.close()
            } catch (_: IOException) {
                // The network may already be gone.
            }
        }
        open.clear()
        pool.evictAll()
    }

    fun requireNetwork(): N {
        val permitted = approved.value ?: throw LanPaused()
        if (permitted != activeNetwork()) {
            revoke()
            throw LanPaused()
        }
        return permitted
    }

    private fun requireGrant(): Grant {
        val ticket = grant ?: throw LanPaused()
        requireNetwork()
        if (grant !== ticket) throw LanPaused()
        return ticket
    }

    @Synchronized
    private fun boundSocket() = openSocket(requireNetwork()).also { open[it] = Unit }

    private val sockets = object : SocketFactory() {
        override fun createSocket(): Socket = boundSocket()
        override fun createSocket(host: String, port: Int): Socket = denied()
        override fun createSocket(host: InetAddress, port: Int): Socket = denied()
        override fun createSocket(host: String, port: Int, local: InetAddress, bind: Int): Socket = denied()
        override fun createSocket(host: InetAddress, port: Int, local: InetAddress, bind: Int): Socket = denied()
        private fun denied(): Nothing = throw IOException("只允许连接已确认的局域网站点")
    }

    fun install(builder: OkHttpClient.Builder) {
        builder
            .dispatcher(dispatcher)
            .connectionPool(pool)
            .proxy(Proxy.NO_PROXY)
            .socketFactory(sockets)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    if (hostname != ROUTE) throw UnknownHostException()
                    return listOf(address)
                }
            })
            .addInterceptor { chain ->
                val original = chain.request()
                if (!original.url.belongsTo(origin)) throw IOException("拒绝跨站请求")
                val routed = original.newBuilder()
                    .url(original.url.newBuilder().host(ROUTE).build())
                    .header("Host", origin.removePrefix("http://"))
                    .removeHeader("X-Forwarded-Proto")
                    .tag(Grant::class.java, requireGrant())
                    .build()
                // Keep the real origin for Retrofit, cookies, Coil and relative HLS URLs.
                chain.proceed(routed).newBuilder().request(original).build()
            }
            .addNetworkInterceptor { chain ->
                val request = chain.request()
                val peer = chain.connection()?.route()?.socketAddress
                if (request.tag(Grant::class.java) !== requireGrant() ||
                    peer == null || peer.address != address || peer.port != target.port ||
                    request.header("Host") != origin.removePrefix("http://")
                ) throw LanPaused()
                chain.proceed(request)
            }
    }
}
