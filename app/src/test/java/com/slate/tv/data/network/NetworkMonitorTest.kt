package com.slate.tv.data.network

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import androidx.test.core.app.ApplicationProvider
import com.slate.tv.data.download.DownloadNetwork
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class NetworkMonitorTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val wifi: Network = ShadowNetwork.newInstance(7)

    private fun capabilities(validated: Boolean = true): NetworkCapabilities =
        ShadowNetworkCapabilities.newInstance().also {
            shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            if (validated) shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            shadowOf(it).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        }

    /** As a process sees it while its UID is still blocked: there is no active network. */
    @Before
    fun blocked() {
        shadowOf(manager).clearAllNetworks()
        shadowOf(manager).setActiveNetworkInfo(null)
    }

    private fun connectedWifi(validated: Boolean = true) {
        val info = ShadowNetworkInfo.newInstance(
            NetworkInfo.DetailedState.BLOCKED, ConnectivityManager.TYPE_WIFI, 0, true, NetworkInfo.State.DISCONNECTED,
        )
        shadowOf(manager).addNetwork(wifi, info)
        shadowOf(manager).setNetworkCapabilities(wifi, capabilities(validated))
    }

    @Test
    fun `a validated network that is only blocked for now counts as online`() {
        connectedWifi()
        assertEquals(DownloadNetwork.WIFI, NetworkMonitor(context).network.value)
    }

    @Test
    fun `no network is offline`() {
        assertEquals(DownloadNetwork.NONE, NetworkMonitor(context).network.value)
    }

    @Test
    fun `a network that reaches nothing is not taken for the default one`() {
        connectedWifi(validated = false)
        assertEquals(DownloadNetwork.NONE, NetworkMonitor(context).network.value)
    }

    @Test
    fun `the callback's own capabilities bring it online, and losing the network takes it off`() {
        val monitor = NetworkMonitor(context)
        monitor.use {
            it.start()
            val callback = shadowOf(manager).networkCallbacks.single()

            callback.onCapabilitiesChanged(wifi, capabilities())
            assertEquals(DownloadNetwork.WIFI, it.network.value)
            assertEquals(true, it.isOnline.value)

            callback.onLost(wifi)
            assertEquals(DownloadNetwork.NONE, it.network.value)
            assertEquals(false, it.isOnline.value)
        }
    }
}
