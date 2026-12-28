package com.nuvio.tv.core.network

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Mozilla's list of issuers, which the MPV library brings along, for boxes whose own list is old. It is read when it is
 * first asked for. A missing or damaged list trusts nobody.
 */
internal class StreamIssuers(private val open: () -> InputStream?) {
    private val manager: X509TrustManager? by lazy {
        runCatching { open()?.use { managerFor(readPemCertificates(it)) } }.getOrNull()
    }

    val certificates: List<X509Certificate> get() = manager?.acceptedIssuers?.asList().orEmpty()

    fun trusts(chain: Array<out X509Certificate>, authType: String): Boolean {
        val issuers = manager ?: return false
        return runCatching { issuers.checkServerTrusted(chain, authType) }.isSuccess
    }

    private fun managerFor(issuers: List<X509Certificate>): X509TrustManager? {
        if (issuers.isEmpty()) return null
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
        issuers.forEachIndexed { index, issuer -> store.setCertificateEntry("issuer$index", issuer) }
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
        return factory.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()
    }

    companion object {
        const val ASSET = "cacert.pem"
    }
}

private const val PEM_BEGIN = "-----BEGIN CERTIFICATE-----"
private const val PEM_END = "-----END CERTIFICATE-----"

/** The list has a line of text above each certificate, which Android's own reader doesn't skip. */
internal fun readPemCertificates(input: InputStream): List<X509Certificate> {
    val factory = CertificateFactory.getInstance("X.509")
    val found = mutableListOf<X509Certificate>()
    var block: StringBuilder? = null
    input.bufferedReader().forEachLine { line ->
        val text = line.trim()
        if (text == PEM_BEGIN) block = StringBuilder()
        val open = block ?: return@forEachLine
        open.append(text).append('\n')
        if (text == PEM_END) {
            block = null
            runCatching { factory.generateCertificate(ByteArrayInputStream(open.toString().toByteArray())) as X509Certificate }
                .onSuccess(found::add)
        }
    }
    return found
}
