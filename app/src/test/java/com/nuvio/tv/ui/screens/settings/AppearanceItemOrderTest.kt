package com.nuvio.tv.ui.screens.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class AppearanceItemOrderTest {
    private val source = File("src/main/java/com/nuvio/tv/ui/screens/settings/ThemeSettingsScreen.kt").readText()

    @Test
    fun `listed V2 order matches the page's lazy items`() {
        val keys = Regex("""item\(key = "([a-z0-9_]+)"\)""").findAll(source).map { it.groupValues[1] }
            .filter { it != "ui_scale" }
            .toList()
        assertEquals(AppearanceV2ItemOrder, keys)
    }

    @Test
    fun `the try-on-Home return scrolls to the Atmosphere card`() {
        assertEquals("atmosphere", AppearanceV2ItemOrder[APPEARANCE_ATMOSPHERE_ITEM])
    }
}
