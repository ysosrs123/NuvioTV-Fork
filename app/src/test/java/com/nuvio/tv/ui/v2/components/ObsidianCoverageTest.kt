package com.nuvio.tv.ui.v2.components

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Pop-ups, panels and sheets take their background from the shared pieces (nuvioGlass, NuvioDialog, v2PlayerPanel or
 * ObsidianGlass), so every style reaches them. A new hard-coded dark background in one of them fails here.
 */
class ObsidianCoverageTest {
    private val background = Regex("""\.background\(\s*(Color\.Black\.copy\(alpha = 0?\.[6-9]\d*f\)|Color\(0x[0-9A-Fa-f]{8}\))""")
    private val surfaceFile = Regex("""(Dialog|Panel|Overlay|Popup|Sheet)[A-Za-z]*\.kt$""")

    /** Not panels: the Original fallback itself, a warning chip and badges on episode and chapter pictures. */
    private val allowed = mapOf(
        "ui/components/NuvioDialog.kt" to 1,
        "ui/screens/account/ServerConnectionDialogs.kt" to 1,
        "ui/screens/player/ChaptersSidePanel.kt" to 1,
        "ui/screens/player/EpisodesSidePanel.kt" to 3
    )

    @Test
    fun `no pop-up, panel or sheet draws its own dark background outside the shared pieces`() {
        val root = listOf(File("src/main/java/com/nuvio/tv"), File("app/src/main/java/com/nuvio/tv")).first { it.isDirectory }
        val found = root.walkTopDown()
            .filter { it.isFile && surfaceFile.containsMatchIn(it.name) }
            .associate { file ->
                val lines = file.readLines()
                val count = lines.indices.count { i ->
                    val line = lines[i]
                    // Full-screen scrims and covers are not panels.
                    background.containsMatchIn(line) && "ObsidianGlass" !in line &&
                        lines.subList(maxOf(0, i - 4), i).none { "fillMaxSize()" in it }
                }
                file.relativeTo(root).invariantSeparatorsPath to count
            }
            .filterValues { it > 0 }
        val unexpected = found.filter { (path, count) -> count > (allowed[path] ?: 0) }
        assertTrue("Move these onto nuvioGlass, NuvioDialog, v2PlayerPanel or ObsidianGlass: $unexpected", unexpected.isEmpty())
    }
}
