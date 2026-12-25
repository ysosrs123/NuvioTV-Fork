package com.nuvio.tv.core.server

import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.URL

/** Opens an address given on a phone page: web addresses only, and never the box itself, redirects included. */
internal object ImportAddress {
    private const val MAX_REDIRECTS = 5

    /** Null when the address is refused. */
    fun open(address: String, resolve: (String) -> Array<InetAddress> = InetAddress::getAllByName): HttpURLConnection? {
        var url = URL(address)
        repeat(MAX_REDIRECTS + 1) {
            if (!allowed(url, resolve)) return null
            val connection = url.openConnection() as HttpURLConnection
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.instanceFollowRedirects = false
            val next = if (connection.responseCode in 300..399) connection.getHeaderField("Location") else null
            if (next == null) return connection
            connection.disconnect()
            url = URL(url, next)
        }
        return null
    }

    fun allowed(url: URL, resolve: (String) -> Array<InetAddress> = InetAddress::getAllByName): Boolean {
        if (!url.protocol.equals("http", ignoreCase = true) && !url.protocol.equals("https", ignoreCase = true)) return false
        return resolve(url.host.removePrefix("[").removeSuffix("]")).none(::isThisBox)
    }

    private fun isThisBox(address: InetAddress): Boolean =
        address.isLoopbackAddress || address.isAnyLocalAddress ||
            runCatching { NetworkInterface.getByInetAddress(address) }.getOrNull() != null
}
