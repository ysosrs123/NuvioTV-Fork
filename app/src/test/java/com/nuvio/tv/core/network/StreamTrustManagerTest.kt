package com.nuvio.tv.core.network

import com.nuvio.tv.core.network.StreamTrustTestCertificates.AUTH_TYPE
import com.nuvio.tv.core.network.StreamTrustTestCertificates.box
import com.nuvio.tv.core.network.StreamTrustTestCertificates.expired
import com.nuvio.tv.core.network.StreamTrustTestCertificates.expiredSelf
import com.nuvio.tv.core.network.StreamTrustTestCertificates.expiredUnderOldMiddle
import com.nuvio.tv.core.network.StreamTrustTestCertificates.good
import com.nuvio.tv.core.network.StreamTrustTestCertificates.issuer
import com.nuvio.tv.core.network.StreamTrustTestCertificates.middle
import com.nuvio.tv.core.network.StreamTrustTestCertificates.other
import com.nuvio.tv.core.network.StreamTrustTestCertificates.self
import com.nuvio.tv.core.network.StreamTrustTestCertificates.underOldMiddle
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.lang.reflect.Modifier
import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class StreamTrustManagerTest {
    private val allowed = mutableSetOf<Pair<String, String>>()
    private var allowedAsked = 0
    private var issuersAsked = 0
    private var now = 1_800_000_000_000L

    @Before
    @After
    fun reset() = ServerTrust.update(emptyMap(), emptySet())

    private fun manager(
        servers: ServerTrust.PinningTrustManager,
        issuers: StreamIssuers = StreamIssuers { null }
    ) = StreamTrustManager(
        servers = servers,
        issuers = { issuersAsked++; issuers },
        isAllowed = { print, host -> allowedAsked++; print to streamSite(host) in allowed },
        clock = BoxClock(now = { now })
    )

    private fun StreamTrustManager.check(certificate: X509Certificate, host: String) {
        checkServerTrusted(arrayOf(certificate), AUTH_TYPE, socketFor(host))
        assertEquals(listOf(certificate), checkServerTrusted(arrayOf(certificate), AUTH_TYPE, host))
    }

    private fun StreamTrustManager.refusal(certificate: X509Certificate, host: String, vararg above: X509Certificate): StreamCertificateException {
        val chain = arrayOf(certificate, *above)
        val byHost = assertThrows(StreamCertificateException::class.java) { checkServerTrusted(chain, AUTH_TYPE, host) }
        val bySocket = assertThrows(StreamCertificateException::class.java) { checkServerTrusted(chain, AUTH_TYPE, socketFor(host)) }
        assertEquals(byHost.message, bySocket.message)
        return byHost
    }

    @Test
    fun aGoodCertificateAsksNeitherList() {
        manager(box(issuer)).check(good, "good.stream.test")
        assertEquals(0, allowedAsked)
        assertEquals(0, issuersAsked)
    }

    @Test
    fun aRefusalSaysWhatIsWrong() {
        assertEquals(CertificateProblem.NAME_MISMATCH, manager(box(issuer)).refusal(good, "elsewhere.test").problem)
        assertEquals(CertificateProblem.UNTRUSTED, manager(box()).refusal(self, "self.stream.test").problem)

        issuersAsked = 0
        assertEquals(CertificateProblem.EXPIRED, manager(box(issuer)).refusal(expired, "good.stream.test").problem)
        assertEquals("the wider list is for unknown issuers only", 0, issuersAsked)
    }

    @Test
    fun theWorstThingWrongIsTheOneTold() {
        val box = manager(box(issuer))
        assertEquals(CertificateProblem.UNTRUSTED, box.refusal(expiredSelf, "self.stream.test").problem)
        assertEquals(CertificateProblem.UNTRUSTED, box.refusal(expiredSelf, "elsewhere.test").problem)
        assertEquals(CertificateProblem.UNTRUSTED, box.refusal(self, "elsewhere.test").problem)
        assertEquals(CertificateProblem.NAME_MISMATCH, box.refusal(expired, "elsewhere.test").problem)
        assertEquals(CertificateProblem.EXPIRED, box.refusal(expired, "good.stream.test").problem)

        val old = manager(box(), StreamIssuersTest.issuers(issuer))
        assertEquals(CertificateProblem.UNTRUSTED, old.refusal(expiredSelf, "self.stream.test").problem)
        assertEquals(CertificateProblem.NAME_MISMATCH, old.refusal(expired, "elsewhere.test").problem)
        assertEquals(CertificateProblem.UNTRUSTED, manager(box()).refusal(expired, "good.stream.test").problem)
    }

    @Test
    fun anOldCertificateFurtherUpIsNotCalledTheServersOwnFault() {
        listOf(manager(box(issuer)), manager(box(), StreamIssuersTest.issuers(issuer))).forEach { trust ->
            assertEquals(CertificateProblem.UNTRUSTED, trust.refusal(underOldMiddle, "good.stream.test", middle).problem)
            assertEquals(CertificateProblem.EXPIRED, trust.refusal(expiredUnderOldMiddle, "good.stream.test", middle).problem)
            assertEquals(CertificateProblem.UNTRUSTED, trust.refusal(expiredUnderOldMiddle, "good.stream.test").problem)
        }
    }

    @Test
    fun nothingOverrulesABoxThatHasBlockedAKey() {
        val wide = StreamIssuersTest.issuers(issuer)
        assertEquals(CertificateProblem.UNTRUSTED, manager(box(issuer, blocked = good), wide).refusal(good, "good.stream.test").problem)
        assertEquals(CertificateProblem.UNTRUSTED, manager(box(blocked = issuer), wide).refusal(good, "good.stream.test", issuer).problem)
        assertEquals(CertificateProblem.UNTRUSTED, manager(box(issuer, blocked = expired), wide).refusal(expired, "good.stream.test").problem)
        assertEquals(0, issuersAsked)

        allowed += sha256Fingerprint(good) to "stream.test"
        val refusal = manager(box(issuer, blocked = good), wide).refusal(good, "good.stream.test")
        assertNull("the viewer isn't asked either", refusal.facts)
        assertEquals(0, allowedAsked)
    }

    @Test
    fun anOldExtraCertificateAGoodServerSendsIsNoReasonToAskOnAnOldBox() {
        val platform = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String): Unit =
                throw CertificateException("Unacceptable certificate", CertificateExpiredException("old"))
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val old = ServerTrust.trustManager(platform, hostChain = { manager, chain, authType, _ ->
            manager.checkServerTrusted(chain, authType)
            chain.toList()
        }) as ServerTrust.PinningTrustManager
        manager(old, StreamIssuersTest.issuers(issuer)).check(good, "good.stream.test")
        assertEquals(CertificateProblem.UNTRUSTED, manager(old).refusal(good, "good.stream.test").problem)
    }

    @Test
    fun aRefusalNamesNobody() {
        val refusals = listOf(
            manager(box()).refusal(self, "user.login.self.stream.test"),
            manager(box(issuer)).refusal(good, "user.login.elsewhere.test"),
            manager(box(issuer)).refusal(expired, "good.stream.test")
        )
        assertEquals(
            listOf("certificate: unknown issuer", "certificate: other name", "certificate: expired"),
            refusals.map { it.message }
        )
        refusals.forEach { refusal ->
            assertNull(refusal.cause)
            val text = refusal.stackTraceToString() + refusal.facts
            listOf("stream.test", "elsewhere", "login", "secretname", refusal.facts!!.fingerprint).forEach {
                assertFalse(it, text.contains(it))
            }
            assertFalse(refusal.facts!!.site.contains("login"))
        }
    }

    @Test
    fun anAllowedCertificateCountsAtItsOwnSiteAndNoOtherOneDoes() {
        allowed += sha256Fingerprint(self) to "stream.test"
        val trust = manager(box())
        trust.check(self, "self.stream.test")
        trust.check(self, "second.stream.test")
        assertEquals("second.example", trust.refusal(self, "second.example").facts?.site)
        assertEquals(CertificateProblem.UNTRUSTED, trust.refusal(other, "self.stream.test").problem)
    }

    @Test
    fun aSavedMediaServerIsLeftToItsOwnTrust() {
        ServerTrust.update(emptyMap(), setOf("self.stream.test"))
        allowed += sha256Fingerprint(self) to "stream.test"
        val trust = manager(box())
        val refusal = assertThrows(CertificateException::class.java) {
            trust.checkServerTrusted(arrayOf(self), AUTH_TYPE, socketFor("self.stream.test"))
        }
        assertFalse(refusal is StreamCertificateException)
        assertFalse(verifier { true }.verify("SELF.stream.test", session(self)))
        assertEquals(0, allowedAsked)
        assertEquals(0, issuersAsked)

        ServerTrust.update(mapOf("self.stream.test" to setOf(sha256Fingerprint(self))), setOf("self.stream.test"))
        trust.check(self, "self.stream.test")
        assertTrue(verifier { false }.verify("self.stream.test", session(self)))
    }

    @Test
    fun theWiderListHelpsAnUnknownIssuerButNotAWrongName() {
        val trust = manager(box(), StreamIssuersTest.issuers(issuer))
        trust.check(good, "good.stream.test")
        assertEquals(CertificateProblem.NAME_MISMATCH, trust.refusal(good, "elsewhere.test").problem)
        assertEquals(CertificateProblem.UNTRUSTED, trust.refusal(self, "self.stream.test").problem)
        assertEquals(CertificateProblem.EXPIRED, trust.refusal(expired, "good.stream.test").problem)
    }

    @Test
    fun withoutAHostNobodyIsAskedAndNothingIsAllowed() {
        allowed += sha256Fingerprint(self) to "stream.test"
        val refusal = assertThrows(StreamCertificateException::class.java) {
            manager(box()).checkServerTrusted(arrayOf(self), AUTH_TYPE)
        }
        assertNull(refusal.facts)
        assertEquals(0, allowedAsked)
    }

    @Test
    fun aBoxWithoutItsClockIsToldApart() {
        now = 0L
        val refusal = manager(box()).refusal(self, "self.stream.test")
        assertTrue(refusal.clockWrong)
        assertEquals("certificate: box clock", refusal.message)

        now = BoxClock.EARLIEST_MS
        assertFalse(manager(box()).refusal(self, "self.stream.test").clockWrong)
        val installed = BoxClock.EARLIEST_MS + 1_000L
        assertTrue(BoxClock({ now }, { installed }).isWrong())
        assertFalse(BoxClock({ installed }, { installed }).isWrong())
    }

    @Test
    fun theVerifierChecksTheNameAgain() {
        val trust = manager(box(issuer))
        val verifier = StreamHostnameVerifier({ _, _ -> error("not a media server") }, { print, host -> print to streamSite(host) in allowed }, { _, _ -> false }, trust::checkAgain)
        assertTrue(verifier.verify("good.stream.test", session(good)))
        val refusal = assertThrows(SSLHandshakeException::class.java) { verifier.verify("elsewhere.test", session(good)) }
        assertEquals(CertificateProblem.NAME_MISMATCH, findStreamCertificateFault(refusal)?.problem)
        assertEquals("certificate: other name", refusal.message)
        val empty = assertThrows(SSLHandshakeException::class.java) {
            verifier.verify("good.stream.test", mockk { every { peerCertificates } returns emptyArray() })
        }
        assertFalse(isCertificateFault(empty))

        allowed += sha256Fingerprint(good) to "elsewhere.test"
        assertTrue(verifier.verify("elsewhere.test", session(good)))
    }

    @Test
    fun aForgottenCertificateHasToProveItself() {
        val refusal = assertThrows(SSLHandshakeException::class.java) { verifier { false }.verify("self.stream.test", session(self)) }
        assertTrue(isCertificateFault(refusal))
        assertTrue(verifier { true }.verify("self.stream.test", session(self)))
    }

    @Test
    fun aCertificatePinnedForAMediaServerCountsElsewhereOnlyIfItIsRight() {
        ServerTrust.update(
            mapOf("192.168.1.5" to setOf(sha256Fingerprint(good), sha256Fingerprint(self))), setOf("192.168.1.5")
        )
        val verifier = StreamHostnameVerifier(ServerTrust.verifier, { _, _ -> false }, { _, _ -> false }, manager(box(issuer))::checkAgain)
        assertTrue(verifier.verify("good.stream.test", session(good)))
        val refusal = assertThrows(SSLHandshakeException::class.java) { verifier.verify("self.stream.test", session(self)) }
        assertEquals(CertificateProblem.UNTRUSTED, findStreamCertificateFault(refusal)?.problem)
    }

    @Test
    fun androidCanFindTheHostAwareCheckInAReleaseBuild() {
        val type = StreamTrustManager::class.java
        val method = type.getMethod(
            "checkServerTrusted", Array<X509Certificate>::class.java, String::class.java, String::class.java
        )
        assertTrue(Modifier.isPublic(type.modifiers))
        assertEquals(List::class.java, method.returnType)

        val rules = listOf(File("proguard-rules.pro"), File("app/proguard-rules.pro")).first { it.isFile }.readText()
        val kept = rules.substringAfter("-keepclassmembers class ${type.name} {", "").substringBefore("}")
        assertTrue(kept.contains("java.util.List checkServerTrusted("))
    }

    private fun verifier(accepts: () -> Boolean) = StreamHostnameVerifier(
        servers = ServerTrust.hostnameVerifier(HostnameVerifier { _, _ -> true }) { false },
        isAllowed = { _, _ -> allowedAsked++; false },
        wasForgotten = { _, _ -> true },
        check = { _, _ -> if (!accepts()) throw CertificateException("refused") }
    )

    private fun session(certificate: X509Certificate): SSLSession = mockk {
        every { peerCertificates } returns arrayOf(certificate)
    }

    private fun socketFor(host: String): SSLSocket {
        val handshake = mockk<SSLSession> { every { peerHost } returns host }
        return mockk { every { handshakeSession } returns handshake }
    }
}
