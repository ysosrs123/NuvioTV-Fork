package com.nuvio.tv.ui.components

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PageWindowsTest {
    @Test
    fun `a scaled down interface has more units of height, a scaled up one fewer`() {
        assertEquals(540.dp, screenHeightAt(540, boxDensity = 2f, density = 2f))
        assertEquals(720.dp, screenHeightAt(540, boxDensity = 2f, density = 1.5f))
        assertEquals(469.57f, screenHeightAt(540, boxDensity = 2f, density = 2.3f).value, 0.01f)
    }

    @Test
    fun `pop-ups and drop-downs open through the shared windows, which carry the interface scale`() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val own = setOf("NuvioDialog.kt", "PageWindows.kt", "ArcNotice.kt", "EpisodeOptionsOverlay.kt", "PartyLookUi.kt", "PlayerControlMorePopup.kt")
        val raw = Regex("""(?<![\w.])(androidx\.compose\.ui\.window\.)?(Dialog|Popup|DropdownMenu)\((?!\))""")
        val found = root.walkTopDown().filter { it.extension == "kt" && it.name !in own }
            .filter { file -> file.readLines().any { line -> raw.containsMatchIn(line) && "fun " !in line && !line.trimStart().startsWith("import") && !line.trimStart().startsWith("*") && !line.trimStart().startsWith("//") } }
            .map { it.name }.toList()
        assertTrue("Use PageDialog, PageDropdownMenu or NuvioDialog: $found", found.isEmpty())
    }
}
