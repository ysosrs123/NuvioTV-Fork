package com.nuvio.tv.core.network

import okhttp3.Credentials
import okhttp3.Dns
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketException
import java.util.concurrent.ConcurrentHashMap

/**
 * The way through the stream proxy for hosts OkHttp would take past it. It asks for a proxy only when Java can read the
 * host, and goes direct with every other one, such as one with an underscore. Its look-up of such a host is the sign:
 * with a proxy it never looks a server up. The answer is then an address no network has, and a [ProxiedSocket] told to
 * connect there asks the proxy for the host instead.
 */
internal class ProxyTunnel(
    private val id: Int,
    private val settings: () -> ProxySettings,
    private val password: () -> String,
    private val onFailure: (IOException) -> Unit = {},
    private val onReached: () -> Unit = {},
    private val proxysDns: Dns = IPv4FirstDns(),
) {
    init { all[id] = this }

    @Volatile private var handedOut = false

    /** The proxy's address that let somebody through last. It is asked first. */
    private var works: InetAddress? = null
    /** Those that couldn't be reached since then. */
    private val failed = HashSet<InetAddress>()

    @Synchronized private fun next(addresses: List<InetAddress>): InetAddress {
        val left = addresses.filter { it !in failed }.ifEmpty { failed.clear(); addresses }
        return works?.takeIf { it in left } ?: left.first()
    }

    @Synchronized private fun othersLeft(address: InetAddress, addresses: List<InetAddress>): Boolean = addresses.any { it != address && it !in failed }

    @Synchronized private fun worked(address: InetAddress) {
        works = address
        failed.clear()
    }

    /** True when it was the last one: until then the next try may well get through, and nothing is said about the proxy. */
    @Synchronized private fun lastToFail(address: InetAddress, addresses: List<InetAddress>): Boolean {
        failed += address
        return addresses.all { it in failed }
    }

    private fun isWanted(): Boolean {
        if (handedOut && !settings().active) handedOut = false
        return handedOut
    }

    fun dns(usual: Dns, isServerHost: (String) -> Boolean): Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val now = settings()
            if (!now.active || hostname.equals(now.host, ignoreCase = true) || ProxyRoutes.goesDirect(hostname, isServerHost)) return usual.lookup(hostname)
            handedOut = true
            // Only ever one. OkHttp tries several side by side, and here each try already has the proxy ask the server.
            return listOf(InetAddress.getByAddress(hostname, NOWHERE + id.toByte()))
        }
    }

    /** [connect] opens [socket] to the address it is given, within so many milliseconds. */
    fun open(socket: Socket, target: InetSocketAddress, timeoutMs: Int, connect: (InetSocketAddress, Int) -> Unit) {
        val proxy = settings()
        var reached = false
        var addresses = emptyList<InetAddress>()
        var asked: InetAddress? = null
        try {
            if (!proxy.active) throw ConnectException("The stream proxy was turned off")
            addresses = proxyAddresses(proxy.host, proxysDns)
            val address = next(addresses).also { asked = it }
            // One that hangs mustn't hold a film up while there are others to ask.
            val short = othersLeft(address, addresses) && (timeoutMs == 0 || timeoutMs > OTHERS_LEFT_MS)
            connect(InetSocketAddress(address, proxy.port), if (short) OTHERS_LEFT_MS else timeoutMs)
            reached = true
            worked(address)
            onReached()
            val usual = socket.soTimeout
            if (usual == 0) socket.soTimeout = timeoutMs
            if (proxy.kind == ProxyKind.SOCKS5) askSocks(socket, proxy, target.hostString, target.port) else askHttp(socket, proxy, target.hostString, target.port)
            socket.soTimeout = usual
        } catch (error: IOException) {
            // Once the proxy is reached, silence may as well be the server's behind it. And a film that was stopped or moved closes the socket itself.
            val itself = if (reached) ProxyFailures.classify(error) != ProxyProblem.UNREACHABLE else "closed" !in error.message.orEmpty().lowercase()
            runCatching { socket.close() }
            val tried = asked
            if (itself && (reached || tried == null || lastToFail(tried, addresses))) onFailure(error)
            throw error
        }
    }

    private fun askHttp(socket: Socket, proxy: ProxySettings, host: String, port: Int) {
        val signIn = if (proxy.hasUsername) "Proxy-Authorization: ${Credentials.basic(proxy.username, password(), Charsets.UTF_8)}\r\n" else ""
        socket.getOutputStream().run {
            write("CONNECT $host:$port HTTP/1.1\r\nHost: $host:$port\r\n${signIn}Proxy-Connection: Keep-Alive\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
            flush()
        }
        val answer = StringBuilder()
        val from = socket.getInputStream()
        while (!answer.endsWith("\r\n\r\n")) {
            if (answer.length > MOST_OF_AN_ANSWER) throw IOException("Unexpected response code for CONNECT: too long")
            answer.append(from.next().toChar())
        }
        when (val code = answer.split(' ', limit = 3).getOrNull(1)?.take(3)?.toIntOrNull()) {
            200 -> Unit
            407 -> throw IOException("Failed to authenticate with proxy")
            in 400..499 -> throw IOException("${ProxyFailures.NOT_OPENED} ($code)")
            else -> throw IOException("Unexpected response code for CONNECT: $code")
        }
    }

    private fun askSocks(socket: Socket, proxy: ProxySettings, host: String, port: Int) {
        val to = socket.getOutputStream()
        val from = socket.getInputStream()
        fun send(vararg bytes: Int, then: ByteArray = ByteArray(0)) { to.write(ByteArray(bytes.size) { bytes[it].toByte() } + then); to.flush() }
        if (proxy.hasUsername) send(5, 2, 0, 2) else send(5, 1, 0)
        from.next()
        when (from.next()) {
            0 -> Unit
            2 -> {
                val name = proxy.username.toByteArray(Charsets.UTF_8).take(255).toByteArray()
                val word = password().toByteArray(Charsets.UTF_8).take(255).toByteArray()
                send(1, name.size, then = name + word.size.toByte() + word)
                from.next()
                if (from.next() != 0) throw SocketException("SOCKS : authentication failed")
            }
            else -> throw SocketException("SOCKS : authentication failed")
        }
        val name = host.toByteArray(Charsets.ISO_8859_1)
        send(5, 1, 0, 3, name.size, then = name + (port shr 8).toByte() + port.toByte())
        from.next()
        val said = from.next()
        // 3 to 6: it tried, and the server behind it didn't answer.
        if (said in 3..6) throw SocketException("SOCKS: no way to the server ($said)")
        if (said != 0) throw SocketException("${ProxyFailures.NOT_OPENED} ($said)")
        from.next()
        val rest = when (from.next()) { 1 -> 4; 4 -> 16; else -> from.next() } + 2
        repeat(rest) { from.next() }
    }

    /** One at a time: what comes after the proxy's answer belongs to the server. */
    private fun InputStream.next(): Int = read().also { if (it < 0) throw EOFException("The stream proxy closed the connection") }

    companion object {
        private val NOWHERE = byteArrayOf(240.toByte(), 0, 0)
        private const val OTHERS_LEFT_MS = 3_000
        private const val MOST_OF_AN_ANSWER = 16 * 1024
        private val all = ConcurrentHashMap<Int, ProxyTunnel>()

        /**
         * Whether a socket of Arc's own is needed at all. A host is looked up before its socket is made, so until the
         * first such host, and always without a proxy, everybody keeps the ordinary one. Without its own socket an
         * address of the tunnel leads nowhere.
         */
        val wanted: Boolean get() = all.isNotEmpty() && all.values.any { it.isWanted() }

        fun at(endpoint: SocketAddress?): ProxyTunnel? {
            val bytes = (endpoint as? InetSocketAddress)?.address?.address ?: return null
            return if (bytes.size == 4 && NOWHERE.indices.all { bytes[it] == NOWHERE[it] }) all[bytes[3].toInt()] else null
        }
    }
}

internal fun proxyAddresses(host: String, dns: Dns): List<InetAddress> = host.removeSurrounding("[", "]").let { bare ->
    if (':' in bare || bare.all { it.isDigit() || it == '.' }) listOf(InetAddress.getByName(bare)) else dns.lookup(bare)
}

/** An ordinary socket, except towards an address of [ProxyTunnel]. */
internal class ProxiedSocket : Socket() {
    override fun connect(endpoint: SocketAddress?, timeout: Int) {
        val tunnel = ProxyTunnel.at(endpoint) ?: return super.connect(endpoint, timeout)
        tunnel.open(this, endpoint as InetSocketAddress, timeout) { address, within -> super.connect(address, within) }
    }
}
