package com.nuvio.tv.core.network

import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLSocket
import okhttp3.Interceptor
import okhttp3.Response

/**
 * A connection that was in use while its certificate was forgotten goes back to the pool afterwards. Before each request
 * such a connection has to pass the check again, or it is closed.
 */
internal class StreamConnectionGuard(
    private val isServerHost: (String) -> Boolean = ServerTrust::isServerHost,
    private val anyForgotten: () -> Boolean = { true },
    private val isAllowed: (String, String) -> Boolean,
    private val wasForgotten: (String, String) -> Boolean,
    private val check: (Array<X509Certificate>, String) -> Unit
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        if (!anyForgotten()) return chain.proceed(chain.request())
        val socket = chain.connection()?.socket() as? SSLSocket
        val host = chain.request().url.host
        if (socket != null && !isServerHost(host)) {
            val certificates = socket.session.certificateChain()
            val fingerprint = certificates?.first()?.let(::sha256Fingerprint)
            if (certificates != null && fingerprint != null && wasForgotten(fingerprint, host) && !isAllowed(fingerprint, host)) {
                try {
                    check(certificates, host)
                } catch (refusal: CertificateException) {
                    runCatching { socket.close() }
                    throw refusedHandshake(refusal)
                }
            }
        }
        return chain.proceed(chain.request())
    }
}

/**
 * Hosts whose last certificate was right by itself, neither allowed by the viewer nor pinned, and apart from them those
 * only the viewer's answer let through. Kept for this run of the app.
 */
internal class ProvenHosts {
    private val hosts: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())
    private val byAnswer: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())

    fun prove(host: String) {
        byAnswer -= normalizeHost(host)
        if (hosts.size >= MAX_HOSTS) hosts.clear()
        hosts += normalizeHost(host)
    }

    fun letThrough(host: String) {
        doubt(host)
        if (byAnswer.size >= MAX_HOSTS) byAnswer.clear()
        byAnswer += normalizeHost(host)
    }

    fun doubt(host: String) {
        hosts -= normalizeHost(host)
        byAnswer -= normalizeHost(host)
    }

    fun needsAnswer(host: String): Boolean = normalizeHost(host) in byAnswer

    /** After a certificate was forgotten: the next connection decides anew. */
    fun forgetAnswers() = byAnswer.clear()

    operator fun contains(host: String): Boolean = normalizeHost(host) in hosts

    private companion object {
        const val MAX_HOSTS = 512
    }
}
