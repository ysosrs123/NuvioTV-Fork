package com.nuvio.tv.core.network

import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/** What the viewer may be shown about a refused certificate. As text it says nothing, so it can't end up in a log. */
class StreamCertificateFacts internal constructor(
    val site: String,
    val fingerprint: String,
    val subject: String,
    val issuer: String,
    val validFromMs: Long,
    val validUntilMs: Long
) {
    /** What an answer is about: this certificate at this site. */
    internal val key: Pair<String, String> get() = fingerprint to site

    override fun toString(): String = "StreamCertificateFacts(withheld)"
}

/**
 * A stream's certificate was refused. It has no cause, because the messages of Android and OkHttp can name the host.
 * [facts] is null when the host isn't known: then there is nothing to ask about.
 */
class StreamCertificateException internal constructor(
    val problem: CertificateProblem,
    @Transient val facts: StreamCertificateFacts?,
    val clockWrong: Boolean
) : CertificateException("certificate: " + if (clockWrong) "box clock" else problem.plainName)

internal val CertificateProblem.plainName: String
    get() = when (this) {
        CertificateProblem.EXPIRED -> "expired"
        CertificateProblem.NAME_MISMATCH -> "other name"
        CertificateProblem.UNTRUSTED -> "unknown issuer"
    }

private const val MAX_CAUSES = 12

private fun causes(error: Throwable?): Sequence<Throwable> = generateSequence(error) { it.cause }.take(MAX_CAUSES)

internal fun findStreamCertificateFault(error: Throwable?): StreamCertificateException? =
    causes(error).filterIsInstance<StreamCertificateException>().firstOrNull()

/** False for every other TLS failure: a lost connection or a protocol the server doesn't speak says nothing about its certificate. */
internal fun isCertificateFault(error: Throwable?): Boolean = causes(error).any {
    it is CertificateException || it is CertPathValidatorException || it is SSLPeerUnverifiedException
}

/** A handshake ended by [refusal]. OkHttp's own exception for this would name the host and everybody in the certificate. */
internal fun refusedHandshake(refusal: CertificateException): SSLHandshakeException =
    SSLHandshakeException(refusal.message).apply { initCause(refusal) }

/** A box that lost its clock finds the certificates of good servers out of date. [installedAt]: when this Arc was installed. */
internal class BoxClock(
    val now: () -> Long = System::currentTimeMillis,
    private val installedAt: () -> Long = { 0L }
) {
    fun isWrong(): Boolean = now() < maxOf(EARLIEST_MS, installedAt())

    companion object {
        /** 1 December 2026, before the first Arc with this check. */
        const val EARLIEST_MS = 1_796_083_200_000L
    }
}
