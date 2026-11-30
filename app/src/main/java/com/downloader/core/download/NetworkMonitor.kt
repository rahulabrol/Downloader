package com.downloader.core.download

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** Whether the current network is unmetered (Wi-Fi, Ethernet, unlimited plans), and when that changes. */
@Singleton
class NetworkMonitor @Inject constructor(@ApplicationContext context: Context) : NetworkStatus {

    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    override fun isUnmetered(): Boolean {
        val caps = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return false
        return isUnmetered(caps)
    }

    /** Emits the current state, then every change. */
    val unmeteredChanges: Flow<Boolean> = callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                trySend(isUnmetered(caps))
            }

            override fun onLost(network: Network) {
                trySend(isUnmetered())
            }
        }
        trySend(isUnmetered())
        connectivity.registerDefaultNetworkCallback(callback)
        awaitClose { connectivity.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()

    private fun isUnmetered(caps: NetworkCapabilities): Boolean = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
        (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_TEMPORARILY_NOT_METERED)
            )
}
