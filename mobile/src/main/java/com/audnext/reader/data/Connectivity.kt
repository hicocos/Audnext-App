package com.audnext.reader.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.provider.Settings as AndroidSettings
import androidx.core.content.edit
import com.audnext.reader.core.digest
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Local-only Wi-Fi can reach a self-hosted site even without Internet validation. */
@Singleton
class Connectivity @Inject constructor(@ApplicationContext context: Context) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val current = MutableStateFlow(manager.activeNetwork)
    val network = current.asStateFlow()
    private val costsData = MutableStateFlow(current.value != null && manager.isActiveNetworkMetered)
    val metered = costsData.asStateFlow()
    private val sites = ConcurrentHashMap<String, LocalHttp<Network>>()
    private val candidate = MutableStateFlow(
        current.value?.takeIf { localTransport(manager.getNetworkCapabilities(it)) }
    )
    internal val localNetwork = candidate.asStateFlow()
    private val decisions = context.getSharedPreferences("local_http_wifi", Context.MODE_PRIVATE)
    private val boot by lazy {
        runCatching {
            AndroidSettings.Global.getInt(context.contentResolver, AndroidSettings.Global.BOOT_COUNT, -1)
        }.getOrDefault(-1)
    }
    private fun wifiId(network: Network): String? {
        val caps = manager.getNetworkCapabilities(network)
        if (!localTransport(caps) || caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true)
            return null
        return wifiConnectionId(boot, network.networkHandle)
    }

    internal fun canRemember(network: Network) = wifiId(network) != null

    private val consent = WifiConsent(
        identify = ::wifiId,
        read = { origin -> decisions.getString(origin.digest(), null) },
        write = { origin, value ->
            val key = origin.digest()
            if (value != null) decisions.edit { putString(key, value) }
            else if (decisions.contains(key)) decisions.edit(commit = true) { remove(key) }
        },
    )

    private fun localTransport(caps: NetworkCapabilities?) =
        caps != null &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
            (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))

    private fun localChanged(network: Network?) {
        if (network != candidate.value) decisions.edit { clear() }
        candidate.value = network
        sites.values.forEach { it.onNetworkChanged(network) }
    }

    internal fun forgetSite(origin: String) {
        if (!origin.isLocalHttp) return
        sites.remove(origin)?.revoke()
        consent.forget(origin)
    }

    internal fun localSite(origin: String): LocalHttp<Network>? {
        if (!origin.isLocalHttp) return null
        return sites.computeIfAbsent(origin) {
            LocalHttp(
                origin,
                activeNetwork = {
                    // Recheck at use time as well as observing callbacks. Do not use the
                    // default socket factory if the user changes networks during a call.
                    manager.activeNetwork?.takeIf { actual ->
                        actual == candidate.value && localTransport(manager.getNetworkCapabilities(actual))
                    }
                },
                consent = consent,
                openSocket = { it.socketFactory.createSocket() },
            )
        }
    }

    init {
        manager.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (network != current.value) localChanged(null)
                    costsData.value = manager.isActiveNetworkMetered
                    current.value = network
                }

                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    if (current.value == network) {
                        localChanged(network.takeIf { localTransport(capabilities) })
                        costsData.value = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                    }
                }

                override fun onLost(network: Network) {
                    if (network == candidate.value) localChanged(null)
                    current.update { old -> if (old == network) null else old }
                    if (current.value == null) costsData.value = false
                }
            }
        )
    }
}
