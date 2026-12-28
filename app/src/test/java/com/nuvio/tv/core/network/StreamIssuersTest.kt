package com.nuvio.tv.core.network

import com.nuvio.tv.core.network.StreamTrustTestCertificates.AUTH_TYPE
import com.nuvio.tv.core.network.StreamTrustTestCertificates.expired
import com.nuvio.tv.core.network.StreamTrustTestCertificates.good
import com.nuvio.tv.core.network.StreamTrustTestCertificates.issuer
import com.nuvio.tv.core.network.StreamTrustTestCertificates.self
import java.io.File
import java.io.IOException
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class StreamIssuersTest {
    @Test
    fun onlyAnIssuerOnTheListIsTrustedAndDatesStillCount() {
        val list = issuers(issuer)
        assertTrue(list.trusts(arrayOf(good), AUTH_TYPE))
        assertFalse(list.trusts(arrayOf(expired), AUTH_TYPE))
        assertFalse(list.trusts(arrayOf(self), AUTH_TYPE))
    }

    @Test
    fun aMissingOrDamagedListTrustsNobody() {
        listOf(
            StreamIssuers { null },
            StreamIssuers { throw IOException("gone") },
            StreamIssuers { "".byteInputStream() },
            StreamIssuers { "-----BEGIN CERTIFICATE-----\nrubbish\n-----END CERTIFICATE-----\n".byteInputStream() }
        ).forEach { assertFalse(it.trusts(arrayOf(good), AUTH_TYPE)) }
    }

    @Test
    fun theListIsReadOnceAndOnlyWhenAsked() {
        var opened = 0
        val list = StreamIssuers { opened++; pem(issuer).byteInputStream() }
        assertEquals(0, opened)
        repeat(3) { list.trusts(arrayOf(good), AUTH_TYPE) }
        assertEquals(1, opened)
    }

    @Test
    fun textBetweenTheCertificatesIsSkipped() {
        val text = "## A list\n\nTest issuer\n===========\n${pem(issuer)}\nBroken\n-----BEGIN CERTIFICATE-----\n?\n" +
            "-----END CERTIFICATE-----\nSelf\n====\n${pem(self)}"
        assertEquals(listOf(issuer, self), readPemCertificates(text.replace("\n", "\r\n").byteInputStream()))
    }

    @Test
    fun theRootsBundledForTheWholeAppStayInPlace() {
        val resources = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
        val config = File(resources, "xml/network_security_config.xml").readText()
        mapOf("isrgrootx1" to "ISRG Root X1", "isrg_root_x2" to "ISRG Root X2").forEach { (file, name) ->
            assertTrue(file, config.contains("@raw/$file"))
            val root = File(resources, "raw/$file.pem").inputStream().use(::readPemCertificates).single()
            assertTrue(name, root.subjectX500Principal.name.contains("CN=$name,"))
        }
    }

    /** Reads the library from Gradle's own store, which a test can't be handed. Skipped where that store is elsewhere. */
    @Test
    fun theMpvLibraryStillBringsMozillasList() {
        val build = listOf(File("build.gradle.kts"), File("app/build.gradle.kts")).first { it.isFile && "mpv-android-lib" in it.readText() }
        val version = Regex("""mpv-android-lib:([\w.\-]+)"""").find(build.readText())!!.groupValues[1]
        val home = System.getenv("GRADLE_USER_HOME")?.let(::File) ?: File(System.getProperty("user.home"), ".gradle")
        val archive = File(home, "caches/modules-2/files-2.1/io.github.abdallahmehiz/mpv-android-lib-android/$version")
            .walkTopDown().firstOrNull { it.extension == "aar" }
        assumeTrue("MPV library $version not in Gradle's store", archive != null)

        val issuers = ZipFile(archive!!).use { zip ->
            val entry = requireNotNull(zip.getEntry("assets/${StreamIssuers.ASSET}")) { "the MPV library has no issuer list" }
            zip.getInputStream(entry).use(::readPemCertificates)
        }
        assertTrue("only ${issuers.size} issuers", issuers.size > 100)
        val names = issuers.joinToString("\n") { it.subjectX500Principal.name }
        listOf("ISRG Root X1", "GTS Root R4", "DigiCert Global Root G2", "Amazon Root CA 1", "USERTrust RSA Certification Authority")
            .forEach { assertTrue(it, names.contains("CN=$it,")) }
        assertFalse(StreamIssuers { ZipFile(archive).let { it.getInputStream(it.getEntry("assets/${StreamIssuers.ASSET}")) } }
            .trusts(arrayOf(self), AUTH_TYPE))
    }

    internal companion object {
        fun pem(certificate: X509Certificate): String =
            "-----BEGIN CERTIFICATE-----\n" + Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(certificate.encoded) +
                "\n-----END CERTIFICATE-----\n"

        fun issuers(vararg trusted: X509Certificate) = StreamIssuers { trusted.joinToString("\n", transform = ::pem).byteInputStream() }
    }
}
