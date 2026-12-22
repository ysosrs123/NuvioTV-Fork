package com.nuvio.tv.ui.screens.player

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BundledFontsStampTest {

    private val names = listOf("subtitle_roboto_variable.ttf", "subtitle_noto_sans_bold.ttf")

    private fun folderWithFonts(): Pair<File, List<File>> {
        val dir = Files.createTempDirectory("fonts").toFile()
        return dir to names.map { File(dir, it).apply { writeBytes(byteArrayOf(1, 2, 3)) } }
    }

    @Test
    fun `same version and every font present skips the byte compare`() {
        val (dir, targets) = folderWithFonts()
        val stamp = bundledFontsStamp(1697, names)
        assertTrue(bundledFontsCurrent(stamp, stamp, targets))
        dir.deleteRecursively()
    }

    @Test
    fun `an update, a missing marker or a changed font list compares again`() {
        val (dir, targets) = folderWithFonts()
        val stamp = bundledFontsStamp(1697, names)
        assertFalse(bundledFontsCurrent(bundledFontsStamp(1696, names), stamp, targets))
        assertFalse(bundledFontsCurrent(null, stamp, targets))
        assertFalse(bundledFontsCurrent(bundledFontsStamp(1697, names.take(1)), stamp, targets))
        dir.deleteRecursively()
    }

    @Test
    fun `a missing or empty font file compares again`() {
        val (dir, targets) = folderWithFonts()
        val stamp = bundledFontsStamp(1697, names)
        targets[0].writeBytes(ByteArray(0))
        assertFalse(bundledFontsCurrent(stamp, stamp, targets))
        targets[0].delete()
        assertFalse(bundledFontsCurrent(stamp, stamp, targets))
        dir.deleteRecursively()
    }

    @Test
    fun `the stamp names the version and every font`() {
        assertEquals("1697:subtitle_roboto_variable.ttf,subtitle_noto_sans_bold.ttf", bundledFontsStamp(1697, names))
    }
}
