package com.nuvio.tv.ui.screens.settings

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class ObsidianOffSwitchTest {
    private val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }

    @Test
    fun `an Off switch on Obsidian's focused silver row keeps a dark track`() {
        assertTrue(OFF_TRACK_ON_SILVER >= .4f)
        val design = File(root, "com/nuvio/tv/ui/screens/settings/SettingsDesignSystem.kt").readText().replace("\r", "")
        assertTrue(design.contains("onSilver = isFocused && arcLook() == ArcLook.OBSIDIAN"))
        val track = design.substringAfter("val trackColor = when {").substringBefore("}")
        assertTrue(track.indexOf("checked ->") < track.indexOf("onSilver ->"))
        assertTrue(track.indexOf("onSilver ->") < track.indexOf("else ->"))
    }
}
