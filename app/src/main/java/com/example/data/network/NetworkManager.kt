package com.example.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.net.InetAddress
import java.util.concurrent.TimeUnit

data class NetworkSummary(
    val wifiConnected: Boolean = false,
    val cellularConnected: Boolean = false,
    val ethernetConnected: Boolean = false,
    val downstreamMbps: Int = 0,
    val isMetered: Boolean = false
) {
    val activeInterfaceCount: Int
        get() = listOf(wifiConnected, cellularConnected, ethernetConnected).count { it }

    val label: String
        get() = when {
            wifiConnected && cellularConnected -> "Wi-Fi + 5G/4G Ready"
            wifiConnected -> "Wi-Fi Connected"
            ethernetConnected -> "LAN / Ethernet"
            cellularConnected -> "Mobile Data"
            else -> "Offline"
        }
}

class NetworkManager(context: Context) {
    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _wifi = MutableStateFlow<Network?>(null)
    val wifi: StateFlow<Network?> = _wifi.asStateFlow()

    private val _cell = MutableStateFlow<Network?>(null)
    val cell: StateFlow<Network?> = _cell.asStateFlow()

    private val _ethernet = MutableStateFlow<Network?>(null)
    val ethernet: StateFlow<Network?> = _ethernet.asStateFlow()

    private val _summary = MutableStateFlow(NetworkSummary())
    val summary: StateFlow<NetworkSummary> = _summary.asStateFlow()

    private var started = false

    private val wifiCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _wifi.value = network
            refreshSummary()
        }

        override fun onLost(network: Network) {
            if (_wifi.value == network) _wifi.value = null
            refreshSummary()
        }
    }

    private val cellCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _cell.value = network
            refreshSummary()
        }

        override fun onLost(network: Network) {
            if (_cell.value == network) _cell.value = null
            refreshSummary()
        }
    }

    private val ethernetCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _ethernet.value = network
            refreshSummary()
        }

        override fun onLost(network: Network) {
            if (_ethernet.value == network) _ethernet.value = null
            refreshSummary()
        }
    }

    private val defaultCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = refreshSummary()
        override fun onCapabilitiesChanged(network: Network, nc: NetworkCapabilities) = refreshSummary()
        override fun onLost(network: Network) = refreshSummary()
    }

    fun start() {
        if (started) return
        started = true
        runCatching {
            cm.registerDefaultNetworkCallback(defaultCallback)
        }
        runCatching {
            val req = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.requestNetwork(req, wifiCallback)
        }
        runCatching {
            val req = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.requestNetwork(req, cellCallback)
        }
        runCatching {
            val req = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.requestNetwork(req, ethernetCallback)
        }
        refreshSummary()
    }

    /**
     * All BDIX Bypass: locates the physical Wi-Fi or Ethernet interface (explicitly excluding
     * VPN tunnels) so BDIX/local ISP servers resolve via the ISP's local DHCP DNS and route
     * directly over the LAN/ISP peering link even while a VPN or Private DNS is active.
     */
    fun bdixNetwork(): Network? {
        val tracked = _wifi.value ?: _ethernet.value
        if (tracked != null) {
            val caps = runCatching { cm.getNetworkCapabilities(tracked) }.getOrNull()
            if (caps != null && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                return tracked
            }
        }
        @Suppress("DEPRECATION")
        return runCatching {
            cm.allNetworks.firstOrNull { net ->
                val caps = cm.getNetworkCapabilities(net) ?: return@firstOrNull false
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                    (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
            }
        }.getOrNull()
    }

    fun hasVpnActive(): Boolean {
        val active = cm.activeNetwork ?: return false
        val caps = runCatching { cm.getNetworkCapabilities(active) }.getOrNull() ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    fun mergeNetworks(): List<Network?> {
        val list = listOfNotNull(bdixNetwork(), _wifi.value, _ethernet.value, _cell.value).distinct()
        return list.ifEmpty { listOf(cm.activeNetwork) }
    }

    fun refreshSummary() {
        val active = cm.activeNetwork
        val activeCaps = active?.let { runCatching { cm.getNetworkCapabilities(it) }.getOrNull() }
        val wifiActive = _wifi.value != null ||
            bdixNetwork() != null ||
            activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val cellActive = _cell.value != null ||
            activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        val ethActive = _ethernet.value != null ||
            activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true

        val kbps = activeCaps?.linkDownstreamBandwidthKbps ?: 0
        val metered = activeCaps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == false

        _summary.value = NetworkSummary(
            wifiConnected = wifiActive,
            cellularConnected = cellActive,
            ethernetConnected = ethActive,
            downstreamMbps = kbps / 1000,
            isMetered = metered
        )
    }

    fun buildClient(network: Network?, bdixMode: Boolean): OkHttpClient {
        val timeoutSec = if (bdixMode) 25L else 45L
        val builder = OkHttpClient.Builder()
            .connectTimeout(timeoutSec, TimeUnit.SECONDS)
            .readTimeout(60L, TimeUnit.SECONDS)
            .writeTimeout(60L, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)

        if (network != null) {
            builder.socketFactory(network.socketFactory)
            builder.dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    return runCatching { network.getAllByName(hostname).toList() }
                        .getOrElse { Dns.SYSTEM.lookup(hostname) }
                }
            })
        }

        return builder.build()
    }
}
