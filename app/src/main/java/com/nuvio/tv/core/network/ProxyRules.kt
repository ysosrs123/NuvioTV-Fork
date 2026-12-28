package com.nuvio.tv.core.network

import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.Locale

enum class ProxyKind(val id: String, val label: String) {
    HTTP("http", "HTTP"),
    SOCKS5("socks5", "SOCKS5");

    companion object {
        fun fromId(id: String?): ProxyKind = entries.firstOrNull { it.id == id } ?: HTTP
    }
}

/** The proxy Arc's streaming traffic goes through. The password is kept apart and never part of this. */
data class ProxySettings(
    val enabled: Boolean = false,
    val kind: ProxyKind = ProxyKind.HTTP,
    val host: String = "",
    val port: Int = 0,
    val username: String = ""
) {
    val complete: Boolean get() = isProxyHost(host) && port in 1..65535
    val active: Boolean get() = enabled && complete
    val hasUsername: Boolean get() = username.isNotEmpty()
    val address: String get() = if (':' in host) "[$host]:$port" else "$host:$port"

    fun proxy(): Proxy? = if (!active) null else Proxy(
        if (kind == ProxyKind.SOCKS5) Proxy.Type.SOCKS else Proxy.Type.HTTP,
        InetSocketAddress.createUnresolved(host, port)
    )

    override fun toString(): String =
        "ProxySettings(enabled=$enabled, kind=${kind.id}, address=$address, username=${if (hasUsername) "set" else "none"})"
}

fun isProxyHost(raw: String): Boolean {
    val host = raw.trim()
    if (host.isEmpty() || host.length > 253) return false
    if (':' in host) return host.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }
    return host.split('.').all { label ->
        label.isNotEmpty() && label.length <= 63 && !label.startsWith('-') && !label.endsWith('-') &&
            label.all { it.isLetterOrDigit() || it == '-' }
    }
}

/** What the viewer typed into the proxy dialog, checked before anything is saved. */
enum class ProxyInputProblem { HOST, PORT }

fun proxyInputProblem(host: String, port: String): ProxyInputProblem? {
    if (!isProxyHost(normalisedProxyHost(host))) return ProxyInputProblem.HOST
    if (port.trim().toIntOrNull()?.takeIf { it in 1..65535 } == null) return ProxyInputProblem.PORT
    return null
}

/** Saving an emptied address takes the proxy away. Without one there is nothing to take away: the field is only not filled in yet. */
fun removesProxy(host: String, current: ProxySettings): Boolean = host.isBlank() && current.host.isNotEmpty()

fun canSaveProxy(host: String, port: String, current: ProxySettings): Boolean =
    removesProxy(host, current) || host.isNotBlank() && port.isNotBlank()

/** Accepts a pasted address such as "socks5://nl.socks.example.net" or "[::1]" and keeps only the host. */
fun normalisedProxyHost(raw: String): String =
    raw.trim().substringAfter("://").substringBefore('/').let { host ->
        if (host.startsWith("[")) host.removePrefix("[").substringBefore(']') else host
    }.trimEnd('.')

/** Which hosts skip the proxy: this box, the home network and the viewer's own media servers. */
object ProxyRoutes {
    private val LOCAL_SUFFIXES = listOf(".localhost", ".local", ".lan", ".home.arpa", ".internal", ".localdomain")

    /**
     * The one answer to "direct or through the proxy" for an address, whoever asks: the network client, MPV, the stats
     * panel or an error card. The host is read as OkHttp reads it, because Java finds none in some that work all the
     * same, such as one with an underscore. A web address nobody can read is never sent past the proxy.
     */
    fun usesProxy(url: String, settings: ProxySettings, isServerHost: (String) -> Boolean = { false }): Boolean {
        if (!settings.active) return false
        val address = url.trim()
        address.toHttpUrlOrNull()?.let { return !goesDirect(it.host, isServerHost) }
        return address.startsWith("http://", ignoreCase = true) || address.startsWith("https://", ignoreCase = true)
    }

    fun goesDirect(rawHost: String?, isServerHost: (String) -> Boolean = { false }): Boolean {
        val host = rawHost?.trim()?.trimEnd('.')?.removePrefix("[")?.removeSuffix("]")?.lowercase(Locale.ROOT)
        if (host.isNullOrEmpty() || host == "localhost") return true
        if (LOCAL_SUFFIXES.any { host.endsWith(it) }) return true
        if (isHomeAddress(host)) return true
        if ('.' !in host && ':' !in host) return true
        return isServerHost(host)
    }

    fun isHomeAddress(host: String): Boolean {
        ipv4(host)?.let { return isHomeIpv4(it) }
        if (':' !in host) return false
        val h = host.lowercase(Locale.ROOT)
        if (h == "::1" || h == "::") return true
        h.substringAfterLast(':').let { tail -> ipv4(tail)?.let { if (h.startsWith("::ffff:")) return isHomeIpv4(it) } }
        val first = h.substringBefore(':').ifEmpty { return false }.padStart(4, '0')
        return first.startsWith("fc") || first.startsWith("fd") ||
            first.startsWith("fe8") || first.startsWith("fe9") || first.startsWith("fea") || first.startsWith("feb")
    }

    private fun ipv4(host: String): IntArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val octets = parts.map { part -> part.toIntOrNull()?.takeIf { it in 0..255 && part.isNotEmpty() && part.length <= 3 } ?: return null }
        return octets.toIntArray()
    }

    private fun isHomeIpv4(o: IntArray): Boolean =
        o[0] == 127 || o[0] == 10 || o[0] == 0 ||
            (o[0] == 172 && o[1] in 16..31) ||
            (o[0] == 192 && o[1] == 168) ||
            (o[0] == 169 && o[1] == 254) ||
            (o[0] == 100 && o[1] in 64..127)
}

/** The proxy's username and password only ever go to the proxy itself, never to another host. */
object ProxyCredentialScope {
    fun answersHttpProxy(settings: ProxySettings, proxy: Proxy?, alreadySent: Boolean): Boolean =
        !alreadySent && settings.active && settings.hasUsername && settings.kind == ProxyKind.HTTP &&
            proxy?.type() == Proxy.Type.HTTP && sameAddress(settings, proxy.address())

    fun answersSocks(settings: ProxySettings, protocol: String?, host: String?, port: Int): Boolean =
        settings.complete && settings.hasUsername && settings.kind == ProxyKind.SOCKS5 &&
            protocol?.startsWith("SOCKS", ignoreCase = true) == true &&
            host != null && sameHost(settings.host, host) && port == settings.port

    private fun sameAddress(settings: ProxySettings, address: SocketAddress?): Boolean {
        val inet = address as? InetSocketAddress ?: return false
        return inet.port == settings.port && sameHost(settings.host, inet.hostString)
    }

    private fun sameHost(a: String, b: String): Boolean =
        a.trim().removePrefix("[").removeSuffix("]").equals(b.trim().removePrefix("[").removeSuffix("]"), ignoreCase = true)
}

/** [NOT_OPENED]: the proxy is there, but doesn't open this address for anybody. */
enum class ProxyProblem { UNREACHABLE, REJECTED, NOT_OPENED, MPV_SOCKS }

object ProxyFailures {
    internal const val NOT_OPENED = "the stream proxy doesn't open this address"

    /** 5xx is the proxy speaking for the server behind it. */
    private val REFUSED_CONNECT = Regex("unexpected response code for connect: 4\\d\\d")

    /**
     * A connection that was given up, not one that failed: the film was stopped or moved, or OkHttp tried two addresses
     * side by side and the other one was quicker. A SOCKS proxy that waits for a silent server isn't at fault either.
     */
    fun endedOnPurpose(error: IOException): Boolean {
        val text = error.message.orEmpty().lowercase(Locale.ROOT)
        return "socket closed" in text || "socket is closed" in text || "canceled" in text || "read timed out" in text
    }

    /**
     * What a failed connection says about the proxy, or null when the proxy answered and the source behind it
     * failed (the source's own card covers that).
     */
    fun classify(error: Throwable): ProxyProblem? {
        val message = error.message.orEmpty().lowercase(Locale.ROOT)
        if ("authenticat" in message) return ProxyProblem.REJECTED
        if (NOT_OPENED in message || REFUSED_CONNECT in message) return ProxyProblem.NOT_OPENED
        if (message.startsWith("socks") || "unexpected response code for connect" in message) return null
        return when (error) {
            is ConnectException, is SocketTimeoutException, is NoRouteToHostException, is UnknownHostException -> ProxyProblem.UNREACHABLE
            is IOException -> ProxyProblem.UNREACHABLE
            else -> null
        }
    }
}

/** With Arc's proxy off, the system's own proxy choice (Android's global proxy) still applies. */
internal class ArcProxySelector(
    private val settings: () -> ProxySettings,
    private val isServerHost: (String) -> Boolean = { false },
    private val onFailure: (IOException) -> Unit = {},
    private val fallback: ProxySelector? = ProxySelector.getDefault()
) : ProxySelector() {
    override fun select(uri: URI?): List<Proxy> {
        val proxy = settings().proxy() ?: return systemChoice(uri)
        return if (uri != null && ProxyRoutes.usesProxy(uri.toString(), settings(), isServerHost)) listOf(proxy) else DIRECT
    }

    private fun systemChoice(uri: URI?): List<Proxy> {
        val system = fallback?.takeIf { it !== this && uri != null } ?: return DIRECT
        return runCatching { system.select(uri) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: DIRECT
    }

    override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
        if (settings().proxy() == null) {
            if (uri != null && sa != null && ioe != null) fallback?.takeIf { it !== this }?.connectFailed(uri, sa, ioe)
            return
        }
        if (ioe != null && !ProxyFailures.endedOnPurpose(ioe)) onFailure(ioe)
    }

    private companion object {
        val DIRECT = listOf(Proxy.NO_PROXY)
    }
}

internal class ArcProxyAuthenticator(
    private val settings: () -> ProxySettings,
    private val password: () -> String,
    private val onRejected: () -> Unit = {}
) : Authenticator {
    override fun authenticate(route: Route?, response: Response): Request? {
        if (response.code != 407) return null
        val current = settings()
        val alreadySent = response.request.header("Proxy-Authorization") != null
        if (!ProxyCredentialScope.answersHttpProxy(current, route?.proxy, alreadySent)) {
            if (alreadySent) onRejected()
            return null
        }
        return response.request.newBuilder()
            .header("Proxy-Authorization", Credentials.basic(current.username, password(), Charsets.UTF_8))
            .build()
    }
}

/**
 * The value for MPV's http-proxy option, or "" for a direct load. MPV (FFmpeg) only speaks HTTP proxies: with a SOCKS5
 * proxy a remote load is pointed at a closed local port, so it fails at once instead of going around the proxy.
 */
fun mpvHttpProxyValue(settings: ProxySettings, password: String, url: String, isServerHost: (String) -> Boolean = { false }): String {
    if (!ProxyRoutes.usesProxy(url, settings, isServerHost)) return ""
    if (settings.kind == ProxyKind.SOCKS5) return MPV_BLOCKED_PROXY
    val user = if (settings.hasUsername) "${encode(settings.username)}:${encode(password)}@" else ""
    return "http://$user${settings.address}"
}

const val MPV_BLOCKED_PROXY = "http://127.0.0.1:9"

private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
