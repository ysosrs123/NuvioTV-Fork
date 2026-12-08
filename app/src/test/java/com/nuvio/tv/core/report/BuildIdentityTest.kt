package com.nuvio.tv.core.report

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BuildIdentityTest {
    private val longMixedRun = Regex("[A-Za-z0-9_-]{24,}")

    private fun survivesRelay(text: String): Boolean = longMixedRun.findAll(text).none { match ->
        match.value.any { it.isLetter() } && match.value.any { it.isDigit() }
    }

    private fun identity(kernel: String?, fingerprint: String? = "Ugoos/AM9/AM9:14/UP1A.231105.001/20250301:userdebug/test-keys") =
        BuildIdentity.of(
            commit = "1a2b3c4d5",
            versionName = "1.1.0-arc.5",
            versionCode = 1700L,
            fingerprint = fingerprint,
            incremental = "20250301",
            securityPatch = "2025-03-05",
            kernel = kernel
        )

    private fun allStrings(id: BuildIdentity): List<String> = listOf(
        id.commit, id.versionName, id.fingerprint, id.incremental, id.securityPatch, id.kernelRelease
    ) + id.kernelBuild

    @Test fun `android GKI kernel is split into short pieces`() {
        val id = identity("5.15.137-android13-8-00058-g1a2b3c4d5e6f")
        assertEquals("5.15.137", id.kernelRelease)
        assertEquals(listOf("android13", "8", "00058", "g1a2b3c4d5e6f"), id.kernelBuild)
        assertFalse(survivesRelay("5.15.137-android13-8-00058-g1a2b3c4d5e6f"))
        allStrings(id).forEach { assertTrue(it, survivesRelay(it)) }
    }

    @Test fun `plain kernel version has no build pieces`() {
        val id = identity("4.9.113")
        assertEquals("4.9.113", id.kernelRelease)
        assertEquals(emptyList<String>(), id.kernelBuild)
    }

    @Test fun `empty or missing kernel gives empty values`() {
        listOf("", "   ", null).forEach { raw ->
            val id = identity(raw)
            assertEquals("", id.kernelRelease)
            assertEquals(emptyList<String>(), id.kernelBuild)
        }
    }

    @Test fun `long junk kernel string is cut into pieces the relay keeps`() {
        val junk = "x".repeat(10) + "9".repeat(300) + "-" + "ab12".repeat(100) + "-" + "-".repeat(50) +
            (1..40).joinToString("-") { "t$it" }
        val id = identity(junk)
        assertEquals("", id.kernelRelease)
        assertTrue(id.kernelBuild.size <= 12)
        id.kernelBuild.forEach {
            assertTrue(it.isNotEmpty())
            assertTrue(it.length <= 20)
            assertTrue(it, survivesRelay(it))
        }
    }

    @Test fun `typical fingerprint survives the relay`() {
        val id = identity("4.9.113")
        assertEquals("Ugoos/AM9/AM9:14/UP1A.231105.001/20250301:userdebug/test-keys", id.fingerprint)
        allStrings(id).forEach { assertTrue(it, survivesRelay(it)) }
    }

    @Test fun `string fields are capped`() {
        val long = "a/".repeat(500)
        val id = BuildIdentity.of(long, long, 1L, long, long, long, "1.2.3-" + long)
        assertEquals(40, id.commit.length)
        assertEquals(80, id.versionName.length)
        assertEquals(200, id.fingerprint.length)
        assertEquals(60, id.incremental.length)
        assertEquals(20, id.securityPatch.length)
        assertEquals("1.2.3", id.kernelRelease)
        assertTrue(id.kernelBuild.all { it.length <= 20 })
    }

    @Test fun `missing inputs give empty strings`() {
        val id = BuildIdentity.of(null, null, 0L, null, null, null, null)
        allStrings(id).forEach { assertEquals("", it) }
    }
}
