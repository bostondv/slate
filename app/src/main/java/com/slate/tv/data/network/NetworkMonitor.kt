package com.slate.tv.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.slate.tv.data.download.DownloadNetwork
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.Closeable

/**
 * Tracks network connectivity synchronously from startup and emits when returning from offline.
 */
class NetworkMonitor(context: Context) : Closeable {
    private val manager = context.getSystemService(ConnectivityManager::class.java)

    private val _network = MutableStateFlow(readNetwork())
    val network: StateFlow<DownloadNetwork> = _network.asStateFlow()

    private val _isOnline = MutableStateFlow(_network.value != DownloadNetwork.NONE)
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val _reconnections = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    /** Emits whenever the device transitions from offline to online. */
    val reconnections: SharedFlow<Unit> = _reconnections.asSharedFlow()

    private var callback: ConnectivityManager.NetworkCallback? = null

    fun start() {
        if (callback != null || manager == null) return
        val registered = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = refresh()

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = refresh()

            override fun onLost(network: Network) = refresh()
        }
        callback = registered
        runCatching { manager.registerDefaultNetworkCallback(registered) }
            .onFailure { callback = null }
        refresh()
    }

    /** Re-reads connectivity immediately and emits on [reconnections] if coming back online. */
    fun refresh() {
        val next = readNetwork()
        val wasOffline = _network.value == DownloadNetwork.NONE
        _network.value = next
        _isOnline.value = next != DownloadNetwork.NONE
        if (wasOffline && next != DownloadNetwork.NONE) {
            _reconnections.tryEmit(Unit)
        }
    }

    private fun readNetwork(): DownloadNetwork {
        val cm = manager ?: return DownloadNetwork.NONE
        val active = cm.activeNetwork ?: return DownloadNetwork.NONE
        val caps = cm.getNetworkCapabilities(active) ?: return DownloadNetwork.NONE
        return classifyNetworkCapabilities(caps)
    }

    override fun close() {
        val registered = callback ?: return
        callback = null
        runCatching { manager?.unregisterNetworkCallback(registered) }
    }
}

internal fun classifyNetworkCapabilities(capabilities: NetworkCapabilities): DownloadNetwork {
    if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
        return DownloadNetwork.NONE
    }
    val hasWifiOrEthernet =
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    return if (!hasWifiOrEthernet && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
        DownloadNetwork.CELLULAR
    } else {
        DownloadNetwork.WIFI
    }
}
