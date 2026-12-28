package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.network.AllowedStreamCertificate
import com.nuvio.tv.core.network.CertificateProblem
import com.nuvio.tv.ui.screens.settings.allowedServerName
import org.junit.Assert.assertEquals
import org.junit.Test

class CertificateQuestionTextTest {
    @Test
    fun theHolderIsTheNameAPersonWouldKnow() {
        assertEquals("films.example", certificateHolder("CN=films.example,O=Films,C=DE"))
        assertEquals("Films, Inc.", certificateHolder("C=US,O=Films\\, Inc."))
        assertEquals("films.example", certificateHolder("O=Films, CN=films.example"))
        assertEquals("OU=Unit 7", certificateHolder("OU=Unit 7"))
        assertEquals("", certificateHolder(""))
    }

    @Test
    fun theFailedServerStandsBehindTheAddOnsNameOnlyWhenItIsAnother() {
        assertEquals("My add-on, \u200Efilms.example\u200E", certificateSourceLine("My add-on", "films.example"))
        assertEquals("\u200Efilms.example\u200E", certificateSourceLine("Films.example", "films.example"))
        assertEquals("\u200Efilms.example\u200E", certificateSourceLine(" ", "films.example"))
        assertEquals("\u200Efilms.example\u200E", certificateSourceLine(null, "films.example"))
    }

    @Test
    fun twoServersOfOneAddOnAreToldApartInTheList() {
        val entry = AllowedStreamCertificate("ab".repeat(32), "My add-on", "films.example", CertificateProblem.EXPIRED, 1L, 2L)
        assertEquals("My add-on, films.example", allowedServerName(entry))
        assertEquals("films.example", allowedServerName(entry.copy(label = "films.example")))
    }

    @Test
    fun aFingerprintReadsAsOtherProgramsShowIt() {
        assertEquals("4F 1C 92 A7", fingerprintGroups("4f1c92a7"))
    }
}
