package com.nuvio.tv.core.network

import java.net.InetAddress
import java.net.Socket
import javax.net.ssl.SSLSocketFactory

/**
 * A socket factory that can start over with a new TLS context. That is the only way to be rid of its saved sessions:
 * Android doesn't let anybody invalidate a single one, and a resumed session skips the certificate check.
 */
internal class RenewableSocketFactory(private val make: () -> SSLSocketFactory) : SSLSocketFactory() {
    @Volatile
    private var current = make()

    fun renew() {
        current = make()
    }

    override fun getDefaultCipherSuites(): Array<String> = current.defaultCipherSuites
    override fun getSupportedCipherSuites(): Array<String> = current.supportedCipherSuites
    override fun createSocket(): Socket = current.createSocket()
    override fun createSocket(socket: Socket?, host: String?, port: Int, autoClose: Boolean): Socket =
        current.createSocket(socket, host, port, autoClose)
    override fun createSocket(host: String?, port: Int): Socket = current.createSocket(host, port)
    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
        current.createSocket(host, port, localHost, localPort)
    override fun createSocket(host: InetAddress?, port: Int): Socket = current.createSocket(host, port)
    override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
        current.createSocket(address, port, localAddress, localPort)
}
