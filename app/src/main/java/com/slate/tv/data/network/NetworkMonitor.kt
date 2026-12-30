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
            // Always follows onAvailable. What it is handed is current even while this app is blocked;
            // asking the manager from inside a callback may not be.
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) =
                update(classifyNetworkCapabilities(capabilities))

            override fun onBlockedStatusChanged(network: Network, blocked: Boolean) {
                if (!blocked) refresh()
            }

            override fun onLost(network: Network) = update(DownloadNetwork.NONE)
        }
        callback = registered
        runCatching { manager.registerDefaultNetworkCallback(registered) }
            .onFailure { callback = null }
        refresh()
    }

    /** Re-reads connectivity immediately and emits on [reconnections] if coming back online. */
    fun refresh() = update(readNetwork())

    private fun update(next: DownloadNetwork) {
        val wasOffline = _network.value == DownloadNetwork.NONE
        _network.value = next
        _isOnline.value = next != DownloadNetwork.NONE
        if (wasOffline && next != DownloadNetwork.NONE) {
            _reconnections.tryEmit(Unit)
        }
    }

    private fun readNetwork(): DownloadNetwork {
        val cm = manager ?: return DownloadNetwork.NONE
        val active = cm.activeNetwork
        val caps = if (active != null) cm.getNetworkCapabilities(active) else blockedNetwork(cm)
        return caps?.let(::classifyNetworkCapabilities) ?: DownloadNetwork.NONE
    }

    /**
     * There is no active network while this app is blocked from it, as a process can be for a moment at
     * startup. A network that reaches the internet is still there then, so this isn't being offline.
     */
    @Suppress("DEPRECATION")
    private fun blockedNetwork(cm: ConnectivityManager): NetworkCapabilities? =
        cm.allNetworks.firstNotNullOfOrNull { network ->
            cm.getNetworkCapabilities(network)?.takeIf {
                it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            }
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
