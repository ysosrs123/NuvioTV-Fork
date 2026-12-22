package com.nuvio.tv.core.network

import java.io.ByteArrayInputStream
import java.lang.reflect.Modifier
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.X509TrustManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ServerTrustHostCheckTest {
    private val media = CertificateFactory.getInstance("X.509").generateCertificate(
        ByteArrayInputStream(
            """
            -----BEGIN CERTIFICATE-----
            MIIBmDCCAT6gAwIBAgIUYPRseI13HWHz9DqlBm12fWpJekowCgYIKoZIzj0EAwIw
            FTETMBEGA1UEAwwKbWVkaWEuaG9tZTAgFw0yNjEwMDMwODMxNTZaGA8yMTI2MDkw
            OTA4MzE1NlowFTETMBEGA1UEAwwKbWVkaWEuaG9tZTBZMBMGByqGSM49AgEGCCqG
            SM49AwEHA0IABNIOQk1WehT7fK98/RZ01aElpY0C7S4/DhXGLSQ2J+bWl70rV8Z3
            uDYTKP8DEnw9iFlTILcmaRUMwh+rcuXCYfajajBoMB0GA1UdDgQWBBRD//If1Ne/
            ogM3jjad4NjGmcG/zTAfBgNVHSMEGDAWgBRD//If1Ne/ogM3jjad4NjGmcG/zTAP
            BgNVHRMBAf8EBTADAQH/MBUGA1UdEQQOMAyCCm1lZGlhLmhvbWUwCgYIKoZIzj0E
            AwIDSAAwRQIhAKjAIy8gRmkphND4qW3dr7+KLB/UwrWujanj5A+U5jMgAiBGs4ws
            EtKL4/lX/K2YvwJZrZPzT3wSU0F1Q84CXqQiAg==
            -----END CERTIFICATE-----
            """.trimIndent().toByteArray()
        )
    ) as X509Certificate
    private val mediaFingerprint = "d8054fa7d0c28d0c0d5c3728eebcb404e6c4f7a8fc67cdb1acf0201b3623d402"

    private val platform = manager()
    private val userAuthorities = manager()
    private var issuersAsked = 0

    private fun manager() = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> {
            issuersAsked++
            return emptyArray()
        }
    }

    private fun hostChain(trusting: Set<X509TrustManager>, cleaned: List<X509Certificate> = emptyList()): HostChainCheck =
        { manager, chain, _, _ ->
            if (manager !in trusting) throw CertificateException("not trusted")
            cleaned.ifEmpty { chain.toList() }
        }

    @Before
    @After
    fun reset() {
        ServerTrust.update(emptyMap(), emptySet())
        ServerTrust.clearPending()
    }

    @Test
    fun androidCanFindTheHostAwareCheck() {
        val type = ServerTrust.trustManager(platform).javaClass
        val method = type.getMethod(
            "checkServerTrusted",
            Array<X509Certificate>::class.java,
            String::class.java,
            String::class.java
        )
        assertTrue(Modifier.isPublic(type.modifiers))
        assertEquals(List::class.java, method.returnType)
    }

    @Test
    fun aChainThePlatformTrustsComesBackAsThePlatformCleanedIt() {
        val cleaned = listOf(media)
        val trust = ServerTrust.trustManager(platform, hostChain = hostChain(setOf(platform), cleaned))
            as ServerTrust.PinningTrustManager
        assertSame(cleaned, trust.checkServerTrusted(arrayOf(media), "EC", "media.home"))
        assertEquals(0, issuersAsked)
    }

    @Test
    fun aRefusedChainPassesOnlyWithAPinForThatHost() {
        val trust = ServerTrust.trustManager(platform, hostChain = hostChain(emptySet()))
            as ServerTrust.PinningTrustManager
        assertThrows(CertificateException::class.java) { trust.checkServerTrusted(arrayOf(media), "EC", "media.home") }

        ServerTrust.update(mapOf("media.home" to setOf(mediaFingerprint)), setOf("media.home"))
        assertEquals(listOf(media), trust.checkServerTrusted(arrayOf(media), "EC", "media.home"))
        assertThrows(CertificateException::class.java) { trust.checkServerTrusted(arrayOf(media), "EC", "other.home") }
    }

    @Test
    fun userAuthoritiesOnlyCountForMediaServers() {
        val trust = ServerTrust.trustManager(platform, userAuthorities, hostChain(setOf(userAuthorities)))
            as ServerTrust.PinningTrustManager
        assertThrows(CertificateException::class.java) { trust.checkServerTrusted(arrayOf(media), "EC", "media.home") }

        ServerTrust.update(emptyMap(), setOf("media.home"))
        assertEquals(listOf(media), trust.checkServerTrusted(arrayOf(media), "EC", "media.home"))
        assertThrows(CertificateException::class.java) { trust.checkServerTrusted(arrayOf(media), "EC", "cdn.example.com") }
        assertFalse(issuersAsked > 0)
    }
}
