package com.nuvio.tv.core.share

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Locale
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Which addresses belong to the home network, and the box's own one on it. */
object HomeNetwork {
    private val VIRTUAL = listOf("tun", "tap", "ppp", "wg", "ipsec", "l2tp", "gre", "clat", "dummy", "lo", "v4-", "rmnet", "ccmni")

    fun ipv4(address: String?): IntArray? {
        val text = address?.trim()?.removePrefix("::ffff:")?.removePrefix("::FFFF:") ?: return null
        val parts = text.split('.')
        if (parts.size != 4) return null
        return IntArray(4) { index ->
            val part = parts[index]
            if (part.isEmpty() || part.length > 3 || part.any { it !in '0'..'9' } || (part.length > 1 && part[0] == '0')) return null
            part.toInt().takeIf { it <= 255 } ?: return null
        }
    }

    fun isHomeAddress(address: String?): Boolean {
        val (a, b) = ipv4(address) ?: return false
        return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254)
    }

    fun isInsideBox(url: String): Boolean =
        url.toHttpUrlOrNull()?.host?.lowercase(Locale.ROOT) in setOf("127.0.0.1", "::1", "localhost")

    fun isVirtualInterface(name: String?): Boolean =
        name != null && name.lowercase(Locale.ROOT).let { lower -> VIRTUAL.any(lower::startsWith) }

    /** Cable before Wi-Fi before anything else. */
    fun preferred(candidates: List<Pair<String?, String?>>): String? = candidates
        .filter { (name, address) -> !isVirtualInterface(name) && isHomeAddress(address) }
        .sortedBy { (name) ->
            val lower = name.orEmpty().lowercase(Locale.ROOT)
            when {
                lower.startsWith("eth") -> 0
                lower.startsWith("wlan") -> 1
                else -> 2
            }
        }
        .firstOrNull()?.second

    /** Cable or Wi-Fi, never a VPN. Asks the system, so not for the main thread. */
    fun address(context: Context): String? {
        val manager = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        return manager?.let { runCatching { fromNetworks(it) }.getOrNull() } ?: runCatching { fromInterfaces() }.getOrNull()
    }

    @Suppress("DEPRECATION")
    fun connection(context: Context): ShareConnection = runCatching {
        val app = context.applicationContext
        val network = app.getSystemService(ConnectivityManager::class.java)
        val wired = network.getNetworkCapabilities(network.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
        val wifi = if (wired) null else app.getSystemService(WifiManager::class.java).connectionInfo
        ShareCapacity.classify(wired, wifi?.linkSpeed?.takeIf { it > 0 }, wifi?.frequency?.takeIf { it > 0 })
    }.getOrDefault(ShareConnection.WIFI_5)

    @Suppress("DEPRECATION")
    private fun fromNetworks(manager: ConnectivityManager): String? {
        val active = manager.activeNetwork
        val networks = listOfNotNull(active) + manager.allNetworks.filter { it != active }
        return networks.filter { usable(manager, it) }.flatMap { network ->
            val link = manager.getLinkProperties(network) ?: return@flatMap emptyList()
            link.linkAddresses.map { it.address }.filterIsInstance<Inet4Address>().map { link.interfaceName to it.hostAddress }
        }.firstOrNull { (name, address) -> !isVirtualInterface(name) && isHomeAddress(address) }?.second
    }

    private fun usable(manager: ConnectivityManager, network: Network): Boolean {
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) || capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
    }

    private fun fromInterfaces(): String? = preferred(
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { runCatching { it.isUp && !it.isLoopback && !it.isVirtual && !it.isPointToPoint }.getOrDefault(false) }
            .flatMap { network -> network.inetAddresses.toList().filterIsInstance<Inet4Address>().map { network.name to it.hostAddress } }
    )
}
