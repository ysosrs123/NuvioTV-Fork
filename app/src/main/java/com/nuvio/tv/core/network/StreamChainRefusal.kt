package com.nuvio.tv.core.network

import java.security.cert.CertPathBuilder
import java.security.cert.CertPathBuilderException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertStore
import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateNotYetValidException
import java.security.cert.CollectionCertStoreParameters
import java.security.cert.PKIXBuilderParameters
import java.security.cert.TrustAnchor
import java.security.cert.X509CertSelector
import java.security.cert.X509Certificate
import java.util.Date

private fun causes(error: Throwable): Sequence<Throwable> = generateSequence(error) { it.cause }.take(12)

/**
 * True when the refusal comes from the chain or its dates. A key the box has blocked is refused without a cause, and
 * nothing may overrule that, neither the wider list of issuers nor the viewer.
 */
internal fun isAboutTheChain(refusal: CertificateException): Boolean = causes(refusal).any {
    it is CertPathValidatorException || it is CertPathBuilderException ||
        it is CertificateExpiredException || it is CertificateNotYetValidException
}

/** Whether [chain] led to one of [anchors] on the first or the last day of its own certificate. */
internal fun hadTrustedPath(chain: Array<out X509Certificate>, anchors: List<X509Certificate>): Boolean = runCatching {
    val leaf = chain.first()
    val trusted = anchors.mapTo(HashSet()) { TrustAnchor(it, null) }
    val sent = CertStore.getInstance("Collection", CollectionCertStoreParameters(chain.asList()))
    listOf(leaf.notAfter, leaf.notBefore).any { day -> hasPath(leaf, sent, trusted, day) }
}.getOrDefault(false)

private fun hasPath(leaf: X509Certificate, sent: CertStore, trusted: Set<TrustAnchor>, day: Date): Boolean = runCatching {
    val parameters = PKIXBuilderParameters(trusted, X509CertSelector().apply { certificate = leaf }).apply {
        isRevocationEnabled = false
        date = day
        addCertStore(sent)
    }
    CertPathBuilder.getInstance("PKIX").build(parameters)
}.isSuccess
