package com.audnext.reader.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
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

    init {
        manager.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    costsData.value = manager.isActiveNetworkMetered
                    current.value = network
                }

                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    if (current.value == network) {
                        costsData.value = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                    }
                }

                override fun onLost(network: Network) {
                    current.update { old -> if (old == network) null else old }
                    if (current.value == null) costsData.value = false
                }
            }
        )
    }
}
