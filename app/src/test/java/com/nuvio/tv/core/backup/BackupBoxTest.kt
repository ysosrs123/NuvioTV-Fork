package com.nuvio.tv.core.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupBoxTest {
    private fun header(boxId: String?) = BackupHeader(
        createdAtMs = 1L,
        appVersion = "1.2.0-arc.6",
        device = BackupDevice("NVIDIA", "SHIELD Android TV", 28),
        profileNames = listOf("Sam"),
        parts = setOf(BackupPart.SETTINGS),
        boxId = boxId
    )

    private fun trakt(profileId: Int, vararg keys: String) = BackupEntry(
        BackupStoreKind.PROFILE_STORE, BackupBox.TRAKT_STORE, profileId,
        keys.associateWith { BackupValue.Text("x") }
    )

    @Test
    fun `the box id is one-way, stable and different per box`() {
        val id = BackupBox.idOf("a1b2c3d4e5f60718")
        assertEquals(32, id!!.length)
        assertFalse(id.contains("a1b2c3d4e5f60718"))
        assertEquals(id, BackupBox.idOf(" a1b2c3d4e5f60718 "))
        assertNotEquals(id, BackupBox.idOf("a1b2c3d4e5f60719"))
        assertNull(BackupBox.idOf(null))
        assertNull(BackupBox.idOf("  "))
    }

    @Test
    fun `only a file naming this box counts as the same box`() {
        assertTrue(BackupBox.sameBox("abc", "abc"))
        assertFalse(BackupBox.sameBox("abc", "abd"))
        assertFalse(BackupBox.sameBox(null, "abc"))
        assertFalse(BackupBox.sameBox("abc", null))
        assertFalse(BackupBox.sameBox(null, null))
    }

    @Test
    fun `the Trakt sign-in is found and left out, everything else stays`() {
        val usenet = BackupEntry(BackupStoreKind.USENET_SOURCES, BackupUsenet.STORE, 1, text = "{}")
        val addons = BackupEntry(BackupStoreKind.PROFILE_STORE, "addon_preferences", 1, mapOf("addon_urls" to BackupValue.Text("u")))
        val entries = listOf(addons, trakt(1, "access_token", "refresh_token", "username"), trakt(2, "refresh_token"), usenet)
        assertTrue(BackupBox.hasTraktSignIn(entries))
        assertEquals(listOf(addons, usenet), BackupBox.withoutTraktSignIn(entries))
    }

    @Test
    fun `a Trakt store without a token is not a sign-in`() {
        assertFalse(BackupBox.hasTraktSignIn(listOf(trakt(1, "device_code", "user_code"))))
        assertFalse(BackupBox.hasTraktSignIn(emptyList()))
    }

    @Test
    fun `the box id survives a round trip and older files have none`() {
        val document = BackupDocument(header("0123456789abcdef0123456789abcdef"), emptyMap())
        assertEquals("0123456789abcdef0123456789abcdef", BackupFormat.decode(BackupFormat.encode(document)).header.boxId)
        val older = BackupFormat.encode(BackupDocument(header(null), emptyMap()))
        assertFalse(older.contains("\"box\""))
        assertNull(BackupFormat.decode(older).header.boxId)
    }
}
