package com.nuvio.tv.ui.v2.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every pop-up, panel, overlay, pill and notice takes its body from arcSurface (or nuvioGlass, v2PlayerPanel and the
 * other arc helpers), so each look reaches it in both interfaces and both players. Scans every Kotlin file of the main
 * and full builds for a dark colour drawn as a surface; full-screen covers and scrims are left out, and the rest that
 * may keep their own colour are listed below with the reason.
 */
class ArcSurfaceCoverageTest {
    private class Permit(val count: Int, val reason: String)

    private val permitted = mapOf(
        "main/com/nuvio/tv/ui/components/EpisodeShuffleBadge.kt" to Permit(1, "picture badge on episode artwork"),
        "main/com/nuvio/tv/ui/components/StreamBadgeChips.kt" to Permit(1, "format badge, a picture in its own colours"),
        "main/com/nuvio/tv/ui/screens/calendar/CalendarArtwork.kt" to Permit(1, "picture badge on calendar artwork"),
        "main/com/nuvio/tv/ui/screens/calendar/CalendarMonthView.kt" to Permit(2, "the date dot and the \"more\" badge on a day's artwork"),
        "main/com/nuvio/tv/ui/screens/calendar/CalendarWeekView.kt" to Permit(1, "picture badge on calendar artwork"),
        "main/com/nuvio/tv/ui/screens/detail/EpisodeShufflePreview.kt" to Permit(1, "watched badge on the episode picture"),
        "main/com/nuvio/tv/ui/screens/detail/EpisodesSection.kt" to Permit(1, "progress track on an episode picture"),
        "main/com/nuvio/tv/ui/screens/home/GridHomeContent.kt" to Permit(1, "title shade over a poster picture"),
        "main/com/nuvio/tv/ui/screens/home/ModernHomeRows.kt" to Permit(1, "picture badge on a card"),
        "main/com/nuvio/tv/ui/screens/player/ChaptersSidePanel.kt" to Permit(2, "the chapter time badge and the chapter gaps cut into the seek bar"),
        "main/com/nuvio/tv/ui/screens/player/EpisodesSidePanel.kt" to Permit(3, "badges on the episode picture"),
        "main/com/nuvio/tv/ui/screens/player/PlayerScreen.kt" to Permit(2, "the video surface's black and the seek bar's rewind span"),
        "main/com/nuvio/tv/ui/screens/player/SkipIntroButton.kt" to Permit(1, "the countdown bar inside the button"),
        "main/com/nuvio/tv/ui/screens/player/StreamInfoOverlay.kt" to Permit(1, "the dot inside a focused toggle, dark on the focused fill"),
        "main/com/nuvio/tv/ui/screens/player/ThumbnailPrepareOverlay.kt" to Permit(1, "gradient over a thumbnail picture"),
        "main/com/nuvio/tv/ui/screens/settings/ExperienceModeConfirmationDialog.kt" to Permit(2, "buttons inside the shared pop-up"),
        "main/com/nuvio/tv/ui/screens/settings/LayoutCardSettings.kt" to Permit(1, "preview of a card's artwork"),
        "main/com/nuvio/tv/ui/screens/settings/LicensesAttributionsScreen.kt" to Permit(1, "backing tile of a logo picture"),
        "main/com/nuvio/tv/ui/screens/settings/PlayerControlLayoutEditor.kt" to Permit(1, "preview of the player's video"),
        "main/com/nuvio/tv/ui/screens/settings/SubtitleStylePreview.kt" to Permit(1, "preview of the subtitle background over a picture")
    )

    /** Who's watching, the profile editor and sign-in: pages, not pop-ups by name, held to the same rule. */
    private val profileAndSignIn = setOf(
        "main/com/nuvio/tv/ui/screens/profile/ProfileSelectionScreen.kt",
        "main/com/nuvio/tv/ui/screens/profile/ProfileSettingsCopyDialogs.kt",
        "main/com/nuvio/tv/ui/components/ProfileEditorTabs.kt",
        "main/com/nuvio/tv/ui/components/RatingLimitPicker.kt",
        "main/com/nuvio/tv/ui/components/ProfileBackgroundPicker.kt",
        "main/com/nuvio/tv/ui/components/AvatarPickerGrid.kt",
        "main/com/nuvio/tv/ui/v2/profile/V2ProfileLanding.kt",
        "main/com/nuvio/tv/ui/v2/profile/ProfilePosterWall.kt",
        "main/com/nuvio/tv/ui/v2/components/NuvioAvatar.kt",
        "main/com/nuvio/tv/ui/screens/account/AuthQrSignInScreen.kt",
        "main/com/nuvio/tv/ui/screens/settings/TrackingProviderDialogs.kt"
    )

    private val surfaceFile = Regex("""(Dialog|Panel|Overlay|Popup|Sheet|Menu|Banner|Notice|Prompt|Pill|Badge|Chip|Pane)[A-Za-z]*\.kt$""")
    private val black = Regex("""Color\.Black(\.copy\(alpha\s*=\s*(0?\.\d+|1)f?\))?(?![\w.])""")
    private val hex = Regex("""Color\(0x([0-9A-Fa-f]{2})([0-9A-Fa-f]{2})([0-9A-Fa-f]{2})([0-9A-Fa-f]{2})\)""")
    private val surfaceColor = Regex("""(?<![A-Za-z])color\s*=""")
    private val themeSurface = Regex("""NuvioTheme\.colors\.(BackgroundCard|BackgroundElevated|Panel|Menu|Modal|Surface|SurfaceVariant)\b""")
    private val darkPrimitive = Regex("""NuvioPrimitives\.neutral[89]\d\d""")
    private val helpers = listOf(
        "arcSurface(", "arcInset(", "arcPage(", "arcSurfaceColor(", "arcScrim(", "arcControl(", "arcControlSurface(", "arcPageColor(",
        "nuvioGlass(", "v2PlayerPanel("
    )
    private val obsidianOnly = Regex("""\.plainOr\(|\.panelOr\(|ObsidianGlass\.plainColor\(|\bobsidianPane\(""")

    private fun root(set: String) = listOf(File("src/$set/java"), File("app/src/$set/java")).first { it.isDirectory }

    private val sources: Map<String, List<String>> by lazy {
        listOf("main", "full").flatMap { set ->
            val root = root(set)
            root.walkTopDown().filter { it.isFile && it.extension == "kt" }
                .map { "$set/${it.relativeTo(root).invariantSeparatorsPath}" to it.readText().replace("\r\n", "\n").lines() }
                .toList()
        }.toMap()
    }

    /** [faint] (surface files): a dark colour counts at any strength, so a thin wash over the film is caught too. */
    private fun isDark(text: String, themeCounts: Boolean, faint: Boolean = false): Boolean {
        black.findAll(text).forEach { match ->
            val alpha = match.groupValues[2]
            if (alpha.isEmpty() || faint || alpha.toFloat() >= .4f) return true
        }
        hex.findAll(text).forEach { match ->
            val (a, r, g, b) = match.groupValues.drop(1).map { it.toInt(16) }
            if ((a >= 0x66 || (faint && a > 0)) && maxOf(r, g, b) <= 0x30) return true
        }
        return darkPrimitive.containsMatchIn(text) || (themeCounts && themeSurface.containsMatchIn(text))
    }

    /** The call that starts at [at] on line [i], with its continuation lines joined until its brackets close. */
    private fun call(lines: List<String>, i: Int, at: Int): String {
        val text = StringBuilder()
        var depth = 0
        var opened = false
        for (j in i until minOf(lines.size, i + MAX_CALL_LINES)) {
            val line = if (j == i) lines[j].substring(at) else lines[j]
            for (c in line) {
                text.append(c)
                if (c == '(') { depth++; opened = true }
                if (c == ')') depth--
                if (opened && depth <= 0) return text.toString()
            }
            text.append(' ')
        }
        return text.toString()
    }

    /** One argument: [text] up to its first comma or closing bracket outside nested brackets. */
    private fun argument(text: String): String {
        var depth = 0
        text.forEachIndexed { index, c ->
            if (c == '(') depth++
            if (c == ')' && --depth < 0) return text.substring(0, index)
            if (c == ',' && depth == 0) return text.substring(0, index)
        }
        return text
    }

    private fun calls(lines: List<String>, i: Int, marker: String): List<String> {
        val line = lines[i]
        val found = mutableListOf<String>()
        var at = line.indexOf(marker)
        while (at >= 0) {
            found += call(lines, i, at)
            at = line.indexOf(marker, at + marker.length)
        }
        return found
    }

    internal fun bypasses(path: String, lines: List<String>): Int {
        if (path.endsWith("ui/v2/components/ArcSurface.kt")) return 0
        val surface = surfaceFile.containsMatchIn(path.substringAfterLast('/')) || path in profileAndSignIn
        return lines.indices.count { i ->
            val line = lines[i]
            val drawn = calls(lines, i, ".background(").filter { isDark(it, surface, surface) } +
                calls(lines, i, "drawRect(").filter { isDark(it, surface, surface) } +
                calls(lines, i, "Surface(").mapNotNull { surfaceColor.find(it)?.let { m -> argument(it.substring(m.range.last + 1)) } }
                    .filter { isDark(it, surface, surface) } +
                (if (surface) listOfNotNull(line.indexOf("containerColor =").takeIf { it >= 0 }
                    ?.let { argument(line.substring(it + "containerColor =".length)) }).filter { isDark(it, false, true) } else emptyList())
            drawn.any { text -> helpers.none { it in text } && helpers.none { it in line } } &&
                lines.subList(maxOf(0, i - 4), i + 1).none { "fillMaxSize()" in it || "matchParentSize()" in it } &&
                lines.subList(maxOf(0, i - 2), i + 1).none { "ArcLook.STANDARD" in it }
        }
    }

    @Test
    fun `the scanner flags a bad sample written across lines, as a Surface colour and as drawRect`() {
        val panel = "main/com/nuvio/tv/ui/screens/player/SamplePanel.kt"
        val page = "main/com/nuvio/tv/ui/screens/sample/SampleScreen.kt"
        assertEquals(1, bypasses(panel, listOf(
            "Box(",
            "    modifier = Modifier",
            "        .background(",
            "            Color.Black.copy(alpha = 0.2f),",
            "            RoundedCornerShape(12.dp)",
            "        )",
            ")"
        )))
        assertEquals(1, bypasses(page, listOf("Surface(", "    shape = shape,", "    color = Color(0xFF101010)", ") {}")))
        assertEquals(1, bypasses(page, listOf("Canvas(Modifier.size(4.dp)) { drawRect(Color.Black) }")))
        assertEquals(1, bypasses(panel, listOf("colors = CardDefaults.colors(containerColor = Color(0x2E090909))")))
        assertEquals(0, bypasses(panel, listOf("Box(Modifier.arcSurface(SurfaceKind.PLAIN, shape,", "    Color.Black.copy(alpha = 0.2f)))")))
        assertEquals(0, bypasses(panel, listOf("Box(Modifier.background(", "    arcSurfaceColor(Color(0x2E090909))))")))
    }

    private companion object {
        const val MAX_CALL_LINES = 12
    }

    @Test
    fun `both builds are scanned, the player screen and the update banner included`() {
        assertTrue(sources.keys.any { it.endsWith("ui/screens/player/PlayerScreen.kt") })
        assertTrue(sources.keys.any { it.startsWith("full/") && it.endsWith("updater/ui/UpdateBanner.kt") })
    }

    @Test
    fun `Who's watching, the profile editor and sign-in are scanned`() {
        assertEquals(emptySet<String>(), profileAndSignIn - sources.keys)
    }

    @Test
    fun `no pop-up, panel, overlay or notice draws its own dark colour outside arcSurface`() {
        val found = sources.mapValues { (path, lines) -> bypasses(path, lines) }.filterValues { it > 0 }
        val unexpected = found.filter { (path, count) -> count > (permitted[path]?.count ?: 0) }
        assertTrue("Draw these through arcSurface (ui/v2/components/ArcSurface.kt): $unexpected", unexpected.isEmpty())
    }

    @Test
    fun `the permitted list shrinks as surfaces move onto arcSurface`() {
        val stale = permitted.filter { (path, permit) ->
            val lines = sources[path] ?: return@filter true
            bypasses(path, lines) < permit.count
        }
        assertTrue("Lower or remove these permitted entries: ${stale.keys}", stale.isEmpty())
        assertTrue(permitted.values.all { it.reason.isNotBlank() })
    }

    @Test
    fun `the Obsidian-only helpers are called only from the shared pieces`() {
        val shared = setOf("main/com/nuvio/tv/ui/v2/components/ObsidianGlass.kt", "main/com/nuvio/tv/ui/v2/components/ArcSurface.kt")
        val callers = sources.filter { (path, lines) -> path !in shared && lines.any { obsidianOnly.containsMatchIn(it) } }.keys
        assertEquals("Use arcSurface instead of the Obsidian-only helpers", emptySet<String>(), callers)
    }
}
