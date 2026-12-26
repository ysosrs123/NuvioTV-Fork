package com.nuvio.tv.core.backup

import com.nuvio.tv.data.local.isKeptDataOfAnotherAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupTrimTest {

    private fun backup(name: String, modifiedMs: Long) = SavedBackup(name, name, modifiedMs, 1L)

    @Test
    fun `each kind keeps only its newest files`() {
        val manual = (1..4).map { backup("Arc backup 2026-11-0$it 1200.json", it.toLong()) }
        val safety = (1..3).map { backup("Arc safety copy 2026-11-0$it 1300.json", 100L + it) }

        val trimmed = backupsToTrim(manual + safety) { false }.map { it.displayName }.toSet()

        assertEquals(
            setOf(
                "Arc backup 2026-11-01 1200.json",
                "Arc backup 2026-11-02 1200.json",
                "Arc safety copy 2026-11-01 1300.json"
            ),
            trimmed
        )
    }

    @Test
    fun `a newer safety copy never pushes out a backup made by hand`() {
        val manual = (1..2).map { backup("Arc backup 2026-11-0$it 1200.json", it.toLong()) }
        val safety = backup("Arc safety copy 2026-11-09 1300.json", 900L)

        assertTrue(backupsToTrim(manual + safety) { false }.isEmpty())
    }

    private fun trimmed(vararg passwords: Boolean?): List<Int> {
        val files = passwords.indices.map { backup("Arc backup 2026-12-0${9 - it} 1200.json", 100L - it) }
        return backupsToTrim(files.shuffled()) { passwords[files.indexOf(it)] }.map(files::indexOf).sorted()
    }

    @Test
    fun `two backups without passwords never push out the only one with them`() {
        assertEquals(emptyList<Int>(), trimmed(false, false, true))
        assertEquals(listOf(2), trimmed(false, false, false, true))
        assertEquals(listOf(3), trimmed(false, false, true, true))
    }

    @Test
    fun `a newer backup with passwords takes the place of the older one`() {
        assertEquals(listOf(2), trimmed(true, false, true))
        assertEquals(listOf(2, 3), trimmed(true, false, false, true))
        assertEquals(listOf(2), trimmed(false, true, false))
    }

    @Test
    fun `a file that can not be read is not removed`() {
        assertEquals(emptyList<Int>(), trimmed(false, false, null))
        assertEquals(listOf(3), trimmed(true, false, null, true))
    }

    @Test
    fun `file names tell the kinds apart`() {
        assertEquals(BackupKind.MANUAL, BackupKind.of("Arc backup 2026-11-09 2321.json"))
        assertEquals(BackupKind.MANUAL, BackupKind.of("Arc backup 2026-11-09 2321 (1).json"))
        assertEquals(BackupKind.SAFETY, BackupKind.of("Arc safety copy 2026-11-09 2321.json"))
        assertEquals(null, BackupKind.of("notes.json"))
    }

    @Test
    fun `kept data is cleared only for a different account`() {
        assertFalse(isKeptDataOfAnotherAccount(null, "a"))
        assertFalse(isKeptDataOfAnotherAccount("a", "a"))
        assertTrue(isKeptDataOfAnotherAccount("a", "b"))
    }
}
