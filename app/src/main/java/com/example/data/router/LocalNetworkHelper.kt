package com.example.data.router

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Detects this Android phone's local WiFi IPv4 address and default router gateway
 * (zero location permission required) so the app automatically finds GS3101 routers
 * whether they sit at 192.168.100.1, 192.168.1.1, 192.168.0.1, or another LAN IP.
 */
object LocalNetworkHelper {

    private val COMMON_GS3101_HOSTS = listOf(
        "192.168.100.1",
        "192.168.1.1",
        "192.168.0.1",
        "192.168.18.1",
        "192.168.2.1",
        "192.168.10.1",
        "10.0.0.1"
    )

    fun getLocalIpv4Address(context: Context): String? {
        try {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val active = cm?.activeNetwork
            val caps = active?.let { cm.getNetworkCapabilities(it) }
            if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                val props = cm.getLinkProperties(active)
                val ip = props?.linkAddresses
                    ?.mapNotNull { it.address }
                    ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                    ?.hostAddress
                if (!ip.isNullOrBlank()) return ip
            }
        } catch (_: Exception) {
        }

        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            var fallback: String? = null
            for (intf in interfaces) {
                if (!intf.isUp || intf.isLoopback) continue
                for (addr in intf.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val host = addr.hostAddress ?: continue
                        if (intf.name.startsWith("wlan", ignoreCase = true)) {
                            return host
                        }
                        if (host.startsWith("192.168.") || host.startsWith("10.")) {
                            fallback = host
                        }
                    }
                }
            }
            fallback
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Reads the active WiFi network's default IPv4 gateway (router IP) directly from
     * LinkProperties routes, with WifiManager DHCP fallback.
     */
    @Suppress("DEPRECATION")
    fun getGatewayIpv4Address(context: Context): String? {
        try {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val active = cm?.activeNetwork
            val caps = active?.let { cm.getNetworkCapabilities(it) }
            if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                val props = cm.getLinkProperties(active)
                val gateway = props?.routes
                    ?.firstOrNull { route ->
                        route.isDefaultRoute &&
                            route.gateway is Inet4Address &&
                            route.gateway?.isAnyLocalAddress == false
                    }
                    ?.gateway
                    ?.hostAddress
                if (!gateway.isNullOrBlank() && gateway != "0.0.0.0") {
                    return gateway
                }
            }
        } catch (_: Exception) {
        }

        return try {
            val wm = context.applicationContext.getSystemService(WifiManager::class.java)
            val gwInt = wm?.dhcpInfo?.gateway ?: 0
            if (gwInt != 0) {
                val ip = String.format(
                    "%d.%d.%d.%d",
                    gwInt and 0xff,
                    gwInt shr 8 and 0xff,
                    gwInt shr 16 and 0xff,
                    gwInt shr 24 and 0xff
                )
                if (ip != "0.0.0.0") ip else null
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun isConnectedToWifi(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
            val active = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(active) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Builds an ordered, deduplicated list of candidate router URLs:
     * 1. Live WiFi gateway IP (highest confidence — detects 192.168.1.1, 192.168.100.1, etc.)
     * 2. Subnet .1 derived from phone's local IPv4
     * 3. Previously saved working router URL
     * 4. Common GS3101 / XPON router defaults
     */
    fun getCandidateRouterUrls(context: Context, savedUrl: String? = null): List<String> {
        val gateway = getGatewayIpv4Address(context)
        val localIp = getLocalIpv4Address(context)
        return Gs3101Protocol.buildCandidateUrls(
            gatewayIp = gateway,
            localIp = localIp,
            savedUrl = savedUrl,
            commonHosts = COMMON_GS3101_HOSTS
        )
    }
}
