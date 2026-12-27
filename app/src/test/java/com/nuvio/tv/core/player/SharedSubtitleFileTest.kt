package com.nuvio.tv.core.player

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SharedSubtitleFileTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun theCopyIsAPlainPathWithTheSameTextAndName() {
        val source = folder.newFile("0_en_English.srt").apply { writeText("1\n00:00:01,000 --> 00:00:02,000\nHello") }
        val dir = File(folder.root, "shared/subtitles")

        val path = shareSubtitleFile(source, dir)

        assertEquals(File(dir, "0_en_English.srt").absolutePath, path)
        assertEquals(source.readText(), File(path!!).readText())
    }

    @Test
    fun aNewCopyReplacesTheOldOne() {
        val dir = folder.newFolder("subtitles")
        File(dir, "0_en_English.srt").writeText("old")
        val source = folder.newFile("0_en_English.srt").apply { writeText("new") }

        assertEquals("new", File(shareSubtitleFile(source, dir)!!).readText())
    }

    @Test
    fun aFolderThatCannotBeMadeGivesNoPath() {
        val source = folder.newFile("0_en_English.srt")
        val blocked = File(folder.newFile("not-a-folder"), "subtitles")

        assertNull(shareSubtitleFile(source, blocked))
    }
}
