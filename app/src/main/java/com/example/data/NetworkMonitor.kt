package com.example.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class ActiveTransport {
    WIFI,
    CELLULAR,
    OTHER,
    NONE,
}

data class DeviceNetworkState(
    val wifiConnected: Boolean = false,
    val wifiLabel: String = "Disconnected",
    val wifiLinkSpeedMbps: Int = 0,
    val mobileConnected: Boolean = false,
    val mobileLabel: String = "Unavailable",
    val cellularNetworkHandle: Network? = null,
    val wifiNetworkHandle: Network? = null,
    val activeDefaultTransport: ActiveTransport = ActiveTransport.NONE,
    val isMetered: Boolean = false,
    val isSamsungDevice: Boolean = (Build.MANUFACTURER ?: "").equals("samsung", ignoreCase = true),
    val deviceModelName: String = listOfNotNull(
        Build.MANUFACTURER?.takeIf { it.isNotBlank() }?.replaceFirstChar { it.uppercase() },
        Build.MODEL?.takeIf { it.isNotBlank() },
    ).joinToString(" ").ifBlank { "Android Device" },
) {
    val isOnline: Boolean
        get() = wifiConnected || mobileConnected
}

class NetworkMonitor(context: Context) {
    private val appContext = context.applicationContext
    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val wifiManager =
        appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private val _state = MutableStateFlow(DeviceNetworkState())
    val state: StateFlow<DeviceNetworkState> = _state.asStateFlow()

    @Volatile
    private var started = false

    private val wifiCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            updateWifiHandle(network)
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                updateWifiHandle(network, caps)
            }
        }

        override fun onLost(network: Network) {
            if (_state.value.wifiNetworkHandle == network) {
                _state.update {
                    it.copy(
                        wifiConnected = false,
                        wifiLabel = "Disconnected",
                        wifiLinkSpeedMbps = 0,
                        wifiNetworkHandle = null,
                    )
                }
                refreshDefaultState()
            }
        }
    }

    private val cellularCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            updateCellularHandle(network)
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                updateCellularHandle(network)
            }
        }

        override fun onLost(network: Network) {
            if (_state.value.cellularNetworkHandle == network) {
                _state.update {
                    it.copy(
                        mobileConnected = false,
                        mobileLabel = "Disconnected",
                        cellularNetworkHandle = null,
                    )
                }
                refreshDefaultState()
            }
        }

        override fun onUnavailable() {
            _state.update {
                it.copy(
                    mobileConnected = false,
                    mobileLabel = "Unavailable",
                    cellularNetworkHandle = null,
                )
            }
        }
    }

    private val defaultCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            refreshDefaultState()
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            refreshDefaultState()
        }

        override fun onLost(network: Network) {
            refreshDefaultState()
        }
    }

    fun start() {
        val cm = connectivityManager ?: return
        if (started) return
        started = true
        refreshDefaultState()

        try {
            val wifiRequest = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(wifiRequest, wifiCallback)
        } catch (_: Exception) {
        }

        // Request cellular network alongside Wi-Fi so MOBILE_ONLY apps can bind directly to cellular
        try {
            val cellularRequest = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.requestNetwork(cellularRequest, cellularCallback)
        } catch (_: Exception) {
            // Fallback to passive listen if CHANGE_NETWORK_STATE isn't allowed
            try {
                val passiveCellular = NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                cm.registerNetworkCallback(passiveCellular, cellularCallback)
            } catch (_: Exception) {
            }
        }

        try {
            cm.registerDefaultNetworkCallback(defaultCallback)
        } catch (_: Exception) {
        }
    }

    fun stop() {
        if (!started) return
        started = false
        val cm = connectivityManager ?: return
        runCatching { cm.unregisterNetworkCallback(wifiCallback) }
        runCatching { cm.unregisterNetworkCallback(cellularCallback) }
        runCatching { cm.unregisterNetworkCallback(defaultCallback) }
    }

    /**
     * Revalidates cached Wi-Fi and cellular network handles against ConnectivityManager
     * so dropped callbacks during 24h DHCP/carrier lease renewals cannot leave stale state.
     */
    fun refresh() {
        val cm = connectivityManager ?: return
        val current = _state.value
        val wifiHandle = current.wifiNetworkHandle
        val wifiStillValid = if (wifiHandle != null) {
            val caps = runCatching { cm.getNetworkCapabilities(wifiHandle) }.getOrNull()
            caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        } else {
            false
        }
        val cellHandle = current.cellularNetworkHandle
        val cellStillValid = if (cellHandle != null) {
            val caps = runCatching { cm.getNetworkCapabilities(cellHandle) }.getOrNull()
            caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        } else {
            false
        }
        if ((wifiHandle != null && !wifiStillValid) || (cellHandle != null && !cellStillValid)) {
            _state.update {
                it.copy(
                    wifiNetworkHandle = if (wifiStillValid) it.wifiNetworkHandle else null,
                    wifiConnected = if (wifiStillValid) it.wifiConnected else false,
                    wifiLabel = if (wifiStillValid) it.wifiLabel else "Disconnected",
                    wifiLinkSpeedMbps = if (wifiStillValid) it.wifiLinkSpeedMbps else 0,
                    cellularNetworkHandle = if (cellStillValid) it.cellularNetworkHandle else null,
                    mobileConnected = if (cellStillValid) it.mobileConnected else false,
                    mobileLabel = if (cellStillValid) it.mobileLabel else "Disconnected",
                )
            }
        }
        refreshDefaultState()
    }

    private fun updateWifiHandle(network: Network, caps: NetworkCapabilities? = null) {
        val resolvedCaps = caps ?: runCatching { connectivityManager?.getNetworkCapabilities(network) }.getOrNull()
        val linkSpeed = resolveWifiSpeed(resolvedCaps)
        val label = resolveWifiLabel(resolvedCaps)
        _state.update {
            it.copy(
                wifiConnected = true,
                wifiLabel = label,
                wifiLinkSpeedMbps = linkSpeed,
                wifiNetworkHandle = network,
            )
        }
        refreshDefaultState()
    }

    private fun updateCellularHandle(network: Network) {
        val caps = runCatching { connectivityManager?.getNetworkCapabilities(network) }.getOrNull()
        val downKbps = caps?.linkDownstreamBandwidthKbps ?: 0
        val label = when {
            downKbps >= 50_000 -> "5G / High-Speed"
            downKbps >= 10_000 -> "LTE / 4G"
            else -> "Mobile Data"
        }
        _state.update {
            it.copy(
                mobileConnected = true,
                mobileLabel = label,
                cellularNetworkHandle = network,
            )
        }
        refreshDefaultState()
    }

    private fun refreshDefaultState() {
        val cm = connectivityManager ?: return
        val activeNetwork = runCatching { cm.activeNetwork }.getOrNull()
        val caps = activeNetwork?.let { runCatching { cm.getNetworkCapabilities(it) }.getOrNull() }
        val isVpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        val isEthernet = caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true

        val current = _state.value
        val transport = when {
            caps == null -> ActiveTransport.NONE
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> ActiveTransport.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> ActiveTransport.CELLULAR
            isVpn && current.wifiConnected -> ActiveTransport.WIFI
            isVpn && current.mobileConnected -> ActiveTransport.CELLULAR
            isEthernet -> ActiveTransport.WIFI
            else -> ActiveTransport.OTHER
        }

        // Treat Ethernet (common in Android emulator) as Wi-Fi-class unmetered transport,
        // without leaving wifiConnected stuck true after Ethernet disconnects.
        val hasUnmetered = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true ||
            current.wifiNetworkHandle != null ||
            isEthernet

        _state.update {
            val connectedWifiOrEth = (it.wifiNetworkHandle != null) || isEthernet
            it.copy(
                wifiConnected = connectedWifiOrEth,
                wifiLabel = when {
                    it.wifiNetworkHandle == null && isEthernet -> "Wi-Fi / Broadband"
                    !connectedWifiOrEth -> "Disconnected"
                    else -> it.wifiLabel
                },
                activeDefaultTransport = transport,
                isMetered = !hasUnmetered,
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveWifiLabel(caps: NetworkCapabilities?): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val info = caps?.transportInfo as? WifiInfo
            val rawSsid = info?.ssid?.trim('"')
            if (!rawSsid.isNullOrBlank() && rawSsid != "<unknown ssid>") {
                return rawSsid
            }
        }
        val legacySsid = runCatching { wifiManager?.connectionInfo?.ssid?.trim('"') }.getOrNull()
        return if (!legacySsid.isNullOrBlank() && legacySsid != "<unknown ssid>") {
            legacySsid
        } else {
            "Wi-Fi Connected"
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveWifiSpeed(caps: NetworkCapabilities?): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val info = caps?.transportInfo as? WifiInfo
            if (info != null && info.linkSpeed > 0) return info.linkSpeed
        }
        return runCatching { wifiManager?.connectionInfo?.linkSpeed?.takeIf { it > 0 } }.getOrNull() ?: 0
    }

    companion object {
        @Volatile
        private var INSTANCE: NetworkMonitor? = null

        fun getInstance(context: Context): NetworkMonitor {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: NetworkMonitor(context).also { INSTANCE = it }
            }
        }
    }
}
