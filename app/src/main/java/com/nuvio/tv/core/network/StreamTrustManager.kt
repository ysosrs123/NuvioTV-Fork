package com.nuvio.tv.core.network

import java.net.Socket
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedTrustManager
import okhttp3.internal.tls.OkHostnameVerifier

/**
 * Checks the servers streams come from. A saved media server is left to [ServerTrust] alone. For any other host the box
 * decides first, then the wider list of issuers, and only a certificate both refuse is looked up among the allowed ones.
 * The name is checked here as well as in [StreamHostnameVerifier], so a refusal says what is wrong and names nobody.
 */
class StreamTrustManager internal constructor(
    private val servers: ServerTrust.PinningTrustManager,
    private val issuers: () -> StreamIssuers?,
    private val isAllowed: (String, String) -> Boolean,
    private val isServerHost: (String) -> Boolean = ServerTrust::isServerHost,
    private val clock: BoxClock = BoxClock(),
    private val proven: ProvenHosts = ProvenHosts()
) : X509ExtendedTrustManager() {
    override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) =
        servers.checkClientTrusted(chain, authType)

    override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String, socket: Socket) =
        servers.checkClientTrusted(chain, authType, socket)

    override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String, engine: SSLEngine) =
        servers.checkClientTrusted(chain, authType, engine)

    override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) =
        judge(chain, authType, host = null) { servers.checkServerTrusted(chain, authType) }

    override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String, socket: Socket) =
        judge(chain, authType, (socket as? SSLSocket)?.handshakeSession?.peerHost) {
            servers.checkServerTrusted(chain, authType, socket)
        }

    override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String, engine: SSLEngine) =
        judge(chain, authType, engine.handshakeSession?.peerHost ?: engine.peerHost) {
            servers.checkServerTrusted(chain, authType, engine)
        }

    /** Android looks this one up by name, as in [ServerTrust.PinningTrustManager]. */
    fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, host: String): List<X509Certificate> {
        var cleaned: List<X509Certificate>? = null
        judge(chain, authType, host) { cleaned = servers.checkServerTrusted(chain, authType, host) }
        return cleaned ?: chain.toList()
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = servers.acceptedIssuers

    /** The whole check once more, for a connection that is already open. */
    internal fun checkAgain(chain: Array<X509Certificate>, host: String) {
        checkServerTrusted(chain, chain.first().publicKey.algorithm, host)
    }

    private fun judge(chain: Array<out X509Certificate>, authType: String, host: String?, boxCheck: () -> Unit) {
        var right: Boolean? = null
        try {
            right = isRightByItself(chain, authType, host, boxCheck)
        } finally {
            if (host != null) when {
                right == true -> proven.prove(host)
                right == false && !isServerHost(host) -> proven.letThrough(host)
                else -> proven.doubt(host)
            }
        }
    }

    /** False when only a pin or the viewer's answer lets the certificate through. A refusal is thrown. */
    private fun isRightByItself(chain: Array<out X509Certificate>, authType: String, host: String?, boxCheck: () -> Unit): Boolean {
        if (host != null && isServerHost(host)) {
            boxCheck()
            return !ServerTrust.isPinned(host, chain.firstOrNull())
        }
        val refusal = try {
            boxCheck()
            null
        } catch (error: CertificateException) {
            error
        }
        val leaf = chain.firstOrNull() ?: throw StreamCertificateException(CertificateProblem.UNTRUSTED, null, clock.isWrong())
        val problem = problemOf(leaf, chain, authType, host, refusal) ?: return true
        val asksFor = host?.takeIf { refusal == null || isAboutTheChain(refusal) }
        val fingerprint = sha256Fingerprint(leaf)
        if (asksFor != null && isAllowed(fingerprint, asksFor)) return false
        throw StreamCertificateException(problem, asksFor?.let { factsOf(leaf, fingerprint, it) }, clock.isWrong())
    }

    /** The worst thing wrong, so an old certificate that is also home-made never passes as merely out of date. */
    private fun problemOf(
        leaf: X509Certificate,
        chain: Array<out X509Certificate>,
        authType: String,
        host: String?,
        refusal: CertificateException?
    ): CertificateProblem? {
        val outOfDate = refusal != null && clock.now() !in leaf.notBefore.time..leaf.notAfter.time
        val issuerKnown = when {
            refusal == null -> true
            outOfDate -> wasTrustedInItsTime(chain, refusal)
            else -> isAboutTheChain(refusal) && issuers()?.trusts(chain, authType) == true
        }
        return when {
            !issuerKnown -> CertificateProblem.UNTRUSTED
            host != null && !OkHostnameVerifier.verify(normalizeHost(host), leaf) -> CertificateProblem.NAME_MISMATCH
            outOfDate -> CertificateProblem.EXPIRED
            else -> null
        }
    }

    private fun wasTrustedInItsTime(chain: Array<out X509Certificate>, refusal: CertificateException): Boolean = when {
        !isAboutTheChain(refusal) -> false
        hadTrustedPath(chain, servers.acceptedIssuers.asList()) -> true
        else -> issuers()?.let { hadTrustedPath(chain, it.certificates) } == true
    }

    private fun factsOf(leaf: X509Certificate, fingerprint: String, host: String) = StreamCertificateFacts(
        site = streamSite(host),
        fingerprint = fingerprint,
        subject = leaf.subjectX500Principal.name,
        issuer = leaf.issuerX500Principal.name,
        validFromMs = leaf.notBefore.time,
        validUntilMs = leaf.notAfter.time
    )
}

/**
 * The second lock behind [StreamTrustManager], which a resumed connection skips and which can't always know the host.
 * So a wrong name, a certificate forgotten meanwhile and one pinned for a media server go through the whole [check] again.
 * A refusal is thrown rather than answered with false, for the reason [refusedHandshake] gives.
 */
internal class StreamHostnameVerifier(
    private val servers: HostnameVerifier,
    private val isAllowed: (String, String) -> Boolean,
    private val wasForgotten: (String, String) -> Boolean,
    private val check: (Array<X509Certificate>, String) -> Unit,
    private val isServerHost: (String) -> Boolean = ServerTrust::isServerHost,
    private val isPinned: (X509Certificate) -> Boolean = ServerTrust::isPinnedAnywhere
) : HostnameVerifier {
    override fun verify(host: String, session: SSLSession): Boolean {
        if (isServerHost(host)) return servers.verify(host, session)
        val chain = session.certificateChain() ?: throw SSLHandshakeException("no certificate")
        val leaf = chain.first()
        val fingerprint = sha256Fingerprint(leaf)
        if (isAllowed(fingerprint, host)) return true
        if (wasForgotten(fingerprint, host) || isPinned(leaf) || !OkHostnameVerifier.verify(normalizeHost(host), leaf)) {
            try {
                check(chain, host)
            } catch (refusal: CertificateException) {
                throw refusedHandshake(refusal)
            }
        }
        return true
    }
}
