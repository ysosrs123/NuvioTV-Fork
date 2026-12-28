package com.nuvio.tv.core.network

import android.content.Context
import java.util.Collections
import java.util.WeakHashMap
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import okhttp3.ConnectionPool
import okhttp3.Interceptor
import okhttp3.OkHttpClient

/**
 * Trust for the servers films and channels come from. [ServerTrust] ties a certificate to one media server; here the
 * viewer's answer counts for the certificate at every address of the site it was given for.
 */
object StreamTrust {
    @Volatile
    private var issuers: StreamIssuers? = null

    @Volatile
    var allowed: AllowedStreamCertificates? = null
        private set

    private val pools: MutableSet<ConnectionPool> = Collections.newSetFromMap(WeakHashMap())
    private val factories = mutableListOf<RenewableSocketFactory>()
    private val provenHosts = ProvenHosts()

    @Volatile
    private var installedAt: Lazy<Long> = lazyOf(0L)

    val trustManager: StreamTrustManager by lazy {
        StreamTrustManager(
            servers = ServerTrust.x509TrustManager as ServerTrust.PinningTrustManager,
            issuers = { issuers },
            isAllowed = ::isAllowed,
            clock = BoxClock(installedAt = { installedAt.value }),
            proven = provenHosts
        )
    }

    val verifier: HostnameVerifier by lazy {
        StreamHostnameVerifier(
            servers = ServerTrust.verifier,
            isAllowed = ::isAllowed,
            wasForgotten = ::wasForgotten,
            check = trustManager::checkAgain
        )
    }

    internal val connectionGuard: Interceptor by lazy {
        StreamConnectionGuard(
            anyForgotten = { allowed?.anyForgotten() == true },
            isAllowed = ::isAllowed,
            wasForgotten = ::wasForgotten,
            check = trustManager::checkAgain
        )
    }

    private fun isAllowed(fingerprint: String, host: String): Boolean = allowed?.allows(fingerprint, host) == true

    private fun wasForgotten(fingerprint: String, host: String): Boolean = allowed?.wasForgotten(fingerprint, host) == true

    /** True once [host] has shown a certificate in this run that is right without the viewer's answer. */
    fun isProven(host: String): Boolean = host in provenHosts

    /** True once only the viewer's answer has let [host] through in this run. */
    fun needsAnswer(host: String): Boolean = provenHosts.needsAnswer(host)

    val sslSocketFactory: SSLSocketFactory by lazy { newSocketFactory() }

    /** Until this is called no certificate is allowed. The list still has to be read with [AllowedStreamCertificates.load]. */
    fun attach(app: Context): AllowedStreamCertificates {
        installedAt = lazy {
            runCatching { app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime }.getOrDefault(0L)
        }
        val certificates = AllowedStreamCertificates(app)
        attach(certificates, StreamIssuers { app.assets.open(StreamIssuers.ASSET) })
        return certificates
    }

    internal fun attach(certificates: AllowedStreamCertificates?, list: StreamIssuers?) {
        certificates?.onForgotten = ::dropConnections
        issuers = list
        allowed = certificates
    }

    /** For a client that has to start afresh: it shares no TLS sessions with the others. */
    fun newSocketFactory(): SSLSocketFactory {
        val factory = RenewableSocketFactory {
            SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustManager), null) }.socketFactory
        }
        synchronized(factories) { factories += factory }
        return factory
    }

    /** Idle connections in [pool] are closed whenever a certificate is forgotten. */
    fun closeConnectionsOnForget(pool: ConnectionPool) {
        synchronized(pools) { pools += pool }
    }

    private fun dropConnections() {
        provenHosts.forgetAnswers()
        synchronized(factories) { factories.toList() }.forEach(RenewableSocketFactory::renew)
        synchronized(pools) { pools.toList() }.forEach(ConnectionPool::evictAll)
    }
}

fun OkHttpClient.Builder.withStreamTrust(sockets: SSLSocketFactory = StreamTrust.sslSocketFactory): OkHttpClient.Builder =
    sslSocketFactory(sockets, StreamTrust.trustManager)
        .hostnameVerifier(StreamTrust.verifier)
        .addNetworkInterceptor(StreamTrust.connectionGuard)
