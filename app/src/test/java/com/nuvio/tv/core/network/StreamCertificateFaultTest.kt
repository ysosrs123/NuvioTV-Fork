package com.nuvio.tv.core.network

import java.io.EOFException
import java.io.IOException
import java.net.SocketException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLProtocolException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamCertificateFaultTest {
    private val refused = StreamCertificateException(CertificateProblem.EXPIRED, null, clockWrong = false)

    @Test
    fun aCertificateFaultIsFoundUnderItsWrappers() {
        val wrapped = IOException("source", SSLHandshakeException("handshake").apply { initCause(refused) })
        assertSame(refused, findStreamCertificateFault(wrapped))
        assertTrue(isCertificateFault(wrapped))
        assertTrue(isCertificateFault(SSLHandshakeException("x").apply { initCause(CertificateException("x")) }))
        assertTrue(isCertificateFault(SSLException("x", CertPathValidatorException("x"))))
        assertTrue(isCertificateFault(SSLPeerUnverifiedException("x")))
    }

    @Test
    fun aLostOrImpossibleConnectionIsNoCertificateFault() {
        listOf(
            SSLException("Connection reset", SocketException("Connection reset")),
            SSLHandshakeException("connection closed").apply { initCause(EOFException()) },
            SSLHandshakeException("handshake failure, certificate required"),
            SSLProtocolException("wrong version number"),
            SocketException("Broken pipe"),
            null
        ).forEach {
            assertFalse("$it", isCertificateFault(it))
            assertNull(findStreamCertificateFault(it))
        }
    }

    @Test
    fun aLoopOfCausesEnds() {
        val first = IOException("first")
        val second = IOException("second", first)
        first.initCause(second)
        assertFalse(isCertificateFault(first))
    }

    @Test
    fun onlyTheRegisteredDomainIsKept() {
        val domains = mapOf("user123.live.provider.co.uk" to "provider.co.uk", "user123.live.provider.tv" to "provider.tv")
        assertEquals("provider.co.uk", streamSite("User123.live.provider.co.uk", domains::get))
        assertEquals("provider.tv", streamSite("user123.live.provider.tv", domains::get))
        assertEquals("provider.tv", streamSite("user123.provider.tv") { error("no list") })
        assertEquals("nas", streamSite("nas", domains::get))
        assertEquals("a name under which others get theirs", "box7.cloud.example", streamSite("box7.cloud.example") { null })
        assertEquals("203.0.113.7", streamSite("203.0.113.7", domains::get))
        assertEquals("2001:db8::7", streamSite("[2001:db8::7]", domains::get))
        assertFalse(streamSite("user123.live.provider.tv").contains("user123"))
    }
}
