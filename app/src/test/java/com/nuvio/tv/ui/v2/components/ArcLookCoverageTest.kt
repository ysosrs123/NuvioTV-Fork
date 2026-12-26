package com.nuvio.tv.ui.v2.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every look reaches every pop-up, panel, button, row and focus through arcSurface, arcControl and the shared pieces.
 * Each rule below finds one way of drawing a look by hand. Code that does it today is counted per file in
 * arc-look-baseline.txt and those counts may only fall; a file not listed there may not do it at all. A colour handed
 * to an arc helper is the helper's (only that call's own arguments, nothing around it); full-screen covers (a
 * fillMaxSize or matchParentSize just above) and full-screen pages opened in a Dialog window are left out.
 *
 * What it can't see: a colour kept in a val or a parameter and used further away, colours worked out in Canvas code,
 * text in the wrong colour for its fill (accent text on Pure Black's pale pill), pictures and drawables, spacing,
 * radii and type sizes, long translations and right-to-left, contrast over artwork, motion, and mock-ups. Those stay
 * with the box check and the mock-up review in the four looks of each interface. Only the main and full builds are read.
 *
 * After a file is deleted or renamed, or an official merge moves code, the failing test prints the lines to paste into
 * arc-look-baseline.txt.
 */
class ArcLookCoverageTest {
    private enum class Rule(val title: String) {
        R1("a border in a fixed colour"),
        R2("a focus colour chosen by hand"),
        R3("a light wash as a fill"),
        R4("a raw button or card on the card colour"),
        R5("a theme surface colour as a fill"),
        R6("a raw Dialog or Popup"),
        R7("a fill and an edge from different places"),
        R8("a gradient in fixed colours"),
        R9("a red, green or amber that is not the theme's")
    }

    private class Decided(val rules: Set<Rule>, val reason: String)

    /** Decided exceptions: kept as they are in every look. */
    private val decided = mapOf(
        "main/com/nuvio/tv/ui/components/NuvioDialog.kt" to Decided(setOf(Rule.R6), "the shared pop-up itself"),
        "main/com/nuvio/tv/ui/components/PageWindows.kt" to Decided(setOf(Rule.R6), "only hands a pop-up the interface scale; whoever calls PageDialog is counted"),
        "main/com/nuvio/tv/ui/components/ArcNotice.kt" to Decided(setOf(Rule.R6), "the shared notice host"),
        "main/com/nuvio/tv/ui/components/StreamBadgeChips.kt" to Decided(setOf(Rule.R1, Rule.R8, Rule.R9), "format badges, pictures in their own colours"),
        "main/com/nuvio/tv/ui/components/AutoScrollingText.kt" to Decided(setOf(Rule.R8), "alpha fade mask on scrolling text"),
        "main/com/nuvio/tv/ui/components/CardDepthEffect.kt" to Decided(setOf(Rule.R8), "picture effect on card artwork, its strength set by the viewer"),
        "main/com/nuvio/tv/ui/components/ContentCard.kt" to Decided(setOf(Rule.R8), "shade over a picture"),
        "main/com/nuvio/tv/ui/components/GridContentCard.kt" to Decided(setOf(Rule.R8), "shade over a picture"),
        "main/com/nuvio/tv/ui/screens/calendar/CalendarArtwork.kt" to Decided(setOf(Rule.R8), "shade over a picture"),
        "main/com/nuvio/tv/ui/screens/home/GridHomeContent.kt" to Decided(setOf(Rule.R8), "shade over a picture"),
        "main/com/nuvio/tv/ui/screens/detail/EpisodesSection.kt" to Decided(setOf(Rule.R8), "shade over a picture"),
        "main/com/nuvio/tv/ui/screens/home/ModernHomeHero.kt" to Decided(setOf(Rule.R8), "alpha fade mask on the trailer"),
        "main/com/nuvio/tv/ui/screens/detail/CompanyLogosSection.kt" to Decided(setOf(Rule.R2), "white plate behind brand logos"),
        "main/com/nuvio/tv/ui/screens/detail/EpisodeRatingsSection.kt" to Decided(setOf(Rule.R9), "rating heat scale, one fixed palette"),
        "main/com/nuvio/tv/ui/screens/scout/ask/AskScreen.kt" to Decided(setOf(Rule.R9), "AI provider brand tiles"),
        "main/com/nuvio/tv/ui/components/EpisodeShuffleBadge.kt" to Decided(setOf(Rule.R8, Rule.R9), "picture badge on episode artwork"),
        "main/com/nuvio/tv/ui/screens/settings/PlaybackSubtitleSettings.kt" to Decided(setOf(Rule.R9), "the subtitle colours a viewer can pick"),
        "main/com/nuvio/tv/ui/screens/settings/PlaybackMenuButton.kt" to Decided(setOf(Rule.R9), "the colours of the remote's own buttons"),
        "main/com/nuvio/tv/ui/screens/player/SubtitleColorPresets.kt" to Decided(setOf(Rule.R9), "the subtitle colours a viewer can pick"),
        "main/com/nuvio/tv/ui/screens/player/SubtitleColors.kt" to Decided(setOf(Rule.R9), "the subtitle colours a viewer can pick"),
        "main/com/nuvio/tv/ui/components/MemberBrandWordmark.kt" to Decided(setOf(Rule.R8, Rule.R9), "the supporter wordmark, a picture in its own colours"),
        "main/com/nuvio/tv/ui/components/WatchedMarker.kt" to Decided(setOf(Rule.R8, Rule.R9), "picture badge on artwork, one pair with the In library badge"),
        "main/com/nuvio/tv/ui/components/LibraryMarker.kt" to Decided(setOf(Rule.R8, Rule.R9), "picture badge on artwork, one pair with the watched tick"),
        "main/com/nuvio/tv/ui/screens/player/PlayerControlDeck.kt" to Decided(setOf(Rule.R1), "the control layout editor's move and hidden-button marks"),
        "main/com/nuvio/tv/ui/screens/player/PlayerControlMorePopup.kt" to Decided(setOf(Rule.R1, Rule.R5), "Standard's own pop-up body (the other looks take arcSurface beside it) and the layout editor's selection mark"),
        "main/com/nuvio/tv/ui/screens/player/PlayerDebugStatsOverlay.kt" to Decided(setOf(Rule.R9), "the debug overlay, a developer tool"),
        "main/com/nuvio/tv/ui/screens/player/LoadingOverlay.kt" to Decided(setOf(Rule.R3, Rule.R8), "the full-screen loading cover and its progress bar"),
        "main/com/nuvio/tv/ui/screens/player/PlayerOverlayScaffold.kt" to Decided(setOf(Rule.R8), "the shade over the film behind the controls"),
        "main/com/nuvio/tv/ui/screens/player/PostPlayRecommendationOverlay.kt" to Decided(setOf(Rule.R8), "the shade over the next title's artwork"),
        "main/com/nuvio/tv/ui/screens/player/ThumbnailPrepareOverlay.kt" to Decided(setOf(Rule.R8), "the shade over a thumbnail picture"),
        "main/com/nuvio/tv/ui/screens/settings/SettingsPickerDialogs.kt" to Decided(setOf(Rule.R9), "the tick on a colour swatch, black or white for contrast"),
        "main/com/nuvio/tv/ui/screens/settings/TrackingProviderDialogs.kt" to Decided(setOf(Rule.R8, Rule.R9), "Standard's brand card only"),
        "main/com/nuvio/tv/ui/screens/settings/ThemeColorPicker.kt" to Decided(setOf(Rule.R1, Rule.R8), "the white ring on colour swatches and the hue, saturation and brightness tracks"),
        "main/com/nuvio/tv/ui/screens/settings/DebugSettingsScreen.kt" to Decided(setOf(Rule.R2), "debug builds only"),
        "main/com/nuvio/tv/ui/screens/settings/LayoutCardSettings.kt" to Decided(setOf(Rule.R8), "what the layout preview depicts"),
        "main/com/nuvio/tv/ui/screens/settings/PlayerControlLayoutEditor.kt" to Decided(setOf(Rule.R3, Rule.R8), "what the player preview depicts"),
        "main/com/nuvio/tv/ui/screens/settings/SubtitleStylePreview.kt" to Decided(setOf(Rule.R5), "what the subtitle preview depicts"),
        "main/com/nuvio/tv/ui/screens/settings/V2VisualOptions.kt" to Decided(setOf(Rule.R8, Rule.R9), "the pictures of each look in the option tiles"),
        "main/com/nuvio/tv/ui/util/RecompositionHighlighter.kt" to Decided(setOf(Rule.R1, Rule.R9), "a developer tool that marks redraws, never shown to viewers")
    )

    private val lit = """(Color\.(White|Black|Gray|LightGray|DarkGray)\b|Color\(0x[0-9A-Fa-f]{8}\))"""
    private val literal = Regex(lit)
    private val helper = Regex(
        """arcSurface|arcInset|arcPage|arcControl|arcScrim|arcPrimary|nuvioGlass|v2PlayerPanel|PureBlackLook|pureBlackPill|""" +
            """focusRing|settingsFocusFill|settingsRowFocus|settingsItemFocus|nuvioV2Focus|ObsidianGlass|arcShowsPill|arcOwnRing|arcOriginal|arcRingUnlessCut"""
    )
    private val lookEdge = Regex("""arcControlLine|focusRing|arcControlSurface|nuvioV2Focus|originalCutRing|originalCardRing""")
    private val lookFill = Regex("""\.arcSurface\(|\.arcControl\(|\.nuvioGlass\(|\.arcInset\(|v2PlayerPanel\(""")
    private val handFocus = Regex("""(if \((is)?[fF]ocused\)|focusedContainerColor\s*=)\s*$lit""")
    private val cardColour = Regex("""containerColor\s*=\s*NuvioTheme\.colors\.(BackgroundCard|BackgroundElevated)\b""")
    private val themeSurface = Regex("""NuvioTheme\.colors\.(BackgroundCard|BackgroundElevated|Surface|SurfaceVariant)\b""")
    private val themeColour = Regex("""NuvioTheme\.colors\.\w+""")
    private val rawDialog = Regex("""(?<![\w.])(PageDialog|Dialog|Popup)\(\s*(onDismissRequest|properties|alignment|offset|\)|$)""")
    private val dialogCall = Regex("""(?<![\w.])(PageDialog|Dialog|Popup)\(""")
    private val borderCall = Regex("""\.border\(|BorderStroke\(""")
    private val fillCall = Regex("""\.background\(""")
    private val gradient = Regex("""Brush\.(linear|horizontal|vertical|radial|sweep)Gradient\(""")
    private val namedHue = Regex("""Color\.(Red|Green|Yellow)\b""")
    private val opaqueHex = Regex("""Color\(0x[Ff]{2}([0-9A-Fa-f]{6})\)""")
    /** The looks themselves (theme, appearance, the arc components) and the art (atmospheres, the intro): left out. */
    private val lookFolders = listOf("/ui/theme/", "/ui/v2/appearance/", "/ui/v2/components/", "/ui/v2/atmosphere/", "/ui/brand/")

    private fun root(set: String) = listOf(File("src/$set/java"), File("app/src/$set/java")).first { it.isDirectory }

    private val sources: Map<String, List<String>> by lazy {
        listOf("main", "full").flatMap { set ->
            val root = root(set)
            root.walkTopDown().filter { it.isFile && it.extension == "kt" }
                .map { "$set/${it.relativeTo(root).invariantSeparatorsPath}" to it.readText().replace("\r\n", "\n").lines() }
                .toList()
        }.toMap()
    }

    /** The call that starts at [at] on line [i], its continuation lines joined until its brackets close. */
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

    private fun calls(lines: List<String>, i: Int, marker: Regex): List<String> =
        marker.findAll(lines[i]).map { call(lines, i, it.range.first) }.toList()

    /** A saturated red, green or amber, the colours that carry a meaning. */
    private fun isMeaningColour(rgb: String): Boolean {
        val r = rgb.substring(0, 2).toInt(16) / 255f
        val g = rgb.substring(2, 4).toInt(16) / 255f
        val b = rgb.substring(4, 6).toInt(16) / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        if (max < .35f || max - min < .4f * max) return false
        val d = max - min
        val hue = when (max) {
            r -> 60f * (((g - b) / d).mod(6f))
            g -> 60f * ((b - r) / d + 2f)
            else -> 60f * ((r - g) / d + 4f)
        }
        return hue < 15f || hue >= 340f || hue in 30f..55f || hue in 90f..160f
    }

    /** [text] with each look helper's call, its arguments included, taken out: a colour handed to a helper is the helper's. */
    private fun withoutHelpers(text: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val match = helper.find(text, i)
            if (match == null) { out.append(text, i, text.length); break }
            out.append(text, i, match.range.first)
            var j = match.range.last + 1
            while (j < text.length && (text[j].isLetterOrDigit() || text[j] == '_')) j++
            if (j < text.length && text[j] == '(') {
                var depth = 0
                while (j < text.length) {
                    if (text[j] == '(') depth++
                    if (text[j] == ')' && --depth == 0) { j++; break }
                    j++
                }
            }
            i = j
        }
        return out.toString()
    }

    private fun isComment(line: String): Boolean = line.trimStart().let { it.startsWith("//") || it.startsWith("*") || it.startsWith("/*") }

    private fun findings(path: String, lines: List<String>): Map<Rule, Int> {
        if (lookFolders.any { it in path }) return emptyMap()
        val found = mutableMapOf<Rule, Int>()
        lines.indices.forEach { i ->
            val line = lines[i]
            if (isComment(line) || line.trimStart().startsWith("import ")) return@forEach
            val cover = lines.subList(maxOf(0, i - 4), i + 1).any { "fillMaxSize()" in it || "matchParentSize()" in it }
            val bare = withoutHelpers(line)
            val borders = calls(lines, i, borderCall)
            val fills = calls(lines, i, fillCall)
            fun count(rule: Rule) { found[rule] = (found[rule] ?: 0) + 1 }
            fun own(text: String) = literal.containsMatchIn(withoutHelpers(text))

            if (borders.any(::own)) count(Rule.R1)
            if (handFocus.containsMatchIn(bare) ||
                    borders.any { "ocused" in it && themeColour.containsMatchIn(withoutHelpers(it)) && "focusRing" !in it }) count(Rule.R2)
            if (!cover && fills.any { "Color.White.copy" in withoutHelpers(it) }) count(Rule.R3)
            if (cardColour.containsMatchIn(bare)) count(Rule.R4)
            if (!cover && fills.any { themeSurface.containsMatchIn(withoutHelpers(it)) }) count(Rule.R5)
            if (rawDialog.containsMatchIn(line) && calls(lines, i, dialogCall).none { "usePlatformDefaultWidth = false" in it }) count(Rule.R6)
            val chain = lines.subList(maxOf(0, i - 3), minOf(lines.size, i + 4)).joinToString(" ")
            if (!cover && ((fills.any(::own) && lookEdge.containsMatchIn(chain)) ||
                    (borders.any(::own) && lookFill.containsMatchIn(chain)))) count(Rule.R7)
            if (!cover && calls(lines, i, gradient).any(::own)) count(Rule.R8)
            if ((namedHue.containsMatchIn(line) ||
                    opaqueHex.findAll(line).any { isMeaningColour(it.groupValues[1]) })) count(Rule.R9)
        }
        val waived = decided[path]?.rules.orEmpty()
        return found.filterKeys { it !in waived }
    }

    private val baselineLines: List<Pair<Pair<Rule, String>, Int>> by lazy {
        val file = listOf(File("src/test/resources/arc-look-baseline.txt"), File("app/src/test/resources/arc-look-baseline.txt"))
            .first { it.isFile }
        file.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map { line ->
            val (rule, count, path) = line.split(' ', limit = 3)
            (Rule.valueOf(rule) to path) to count.toInt()
        }
    }

    private val baseline: Map<Pair<Rule, String>, Int> by lazy { baselineLines.toMap() }

    /** [key]'s line as arc-look-baseline.txt writes it. */
    private fun baselineLine(key: Pair<Rule, String>, n: Int) = "${key.first} $n ${key.second}"

    private val current: Map<Pair<Rule, String>, Int> by lazy {
        sources.flatMap { (path, lines) -> findings(path, lines).map { (rule, n) -> (rule to path) to n } }.toMap()
    }

    @Test
    fun `no file draws a look by hand more than it did`() {
        val grown = scan.current.filter { (key, n) -> n > (scan.baseline[key] ?: 0) }
        val told = grown.map { (key, n) -> "${key.first} ${key.first.title}: ${key.second} has $n, allowed ${scan.baseline[key] ?: 0}" }
        assertTrue(
            "Draw these through arcSurface / arcControl and the shared components (ui/v2/components/ArcSurface.kt):\n" +
                told.sorted().joinToString("\n") +
                "\nOnly where the code moved (a rename or an official merge), these are the lines for arc-look-baseline.txt:\n" +
                grown.map { (key, n) -> baselineLine(key, n) }.sorted().joinToString("\n"),
            grown.isEmpty()
        )
    }

    @Test
    fun `the baseline falls with the code`() {
        val stale = scan.baseline.filter { (key, n) -> (scan.current[key] ?: 0) < n }
        val lines = stale.map { (key, n) ->
            val now = scan.current[key] ?: 0
            if (now == 0) "remove: ${baselineLine(key, n)}" else "${baselineLine(key, now)}   (was $n)"
        }
        assertTrue("Lower these lines in arc-look-baseline.txt:\n" + lines.sorted().joinToString("\n"), stale.isEmpty())
    }

    @Test
    fun `the baseline names each rule and file once`() {
        val twice = scan.baselineLines.groupBy { it.first }.filterValues { it.size > 1 }.keys
        assertTrue("These appear more than once in arc-look-baseline.txt: $twice", twice.isEmpty())
    }

    @Test
    fun `every decided exception names its file and why`() {
        assertEquals(emptySet<String>(), decided.keys - scan.sources.keys)
        assertTrue(decided.values.all { it.reason.isNotBlank() && it.rules.isNotEmpty() })
    }

    @Test
    fun `the rules catch each hand-made look and leave the helpers alone`() {
        val page = "main/com/nuvio/tv/ui/screens/sample/SampleScreen.kt"
        fun rules(vararg lines: String) = findings(page, lines.toList()).keys
        assertEquals(setOf(Rule.R1), rules("Box(Modifier.border(1.dp, Color.White.copy(alpha = .2f), shape))"))
        assertEquals(setOf(Rule.R2), rules("val fill = if (focused) Color(0x33FFFFFF) else Color.Transparent"))
        assertEquals(setOf(Rule.R3), rules("Box(Modifier.background(", "    color = if (isFocused) {", "        Color.White.copy(alpha = 0.10f)", "    } else Color.Transparent))"))
        assertEquals(setOf(Rule.R4), rules("colors = ButtonDefaults.colors(containerColor = NuvioTheme.colors.BackgroundCard)"))
        assertEquals(setOf(Rule.R5), rules("Column(Modifier.background(NuvioTheme.colors.BackgroundElevated, shape))"))
        assertEquals(setOf(Rule.R6), rules("Dialog(onDismissRequest = onDismiss) {"))
        assertEquals(emptySet<Rule>(), rules("Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {"))
        assertEquals(setOf(Rule.R7), rules("Box(Modifier.nuvioV2Focus(focused, shape)", "    .background(Color(0xFF202020), shape))"))
        assertEquals(setOf(Rule.R8), rules("Box(Modifier.size(40.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)))))"))
        assertEquals(setOf(Rule.R9), rules("Text(text, color = Color(0xFFFF5252))"))
        assertEquals(emptySet<Rule>(), rules("Box(Modifier.arcControl(focused, shape, Color(0x22FFFFFF)))"))
        assertEquals(emptySet<Rule>(), rules("Box(Modifier.background(arcControlFocusFill(Color.White.copy(alpha = .1f)), shape))"))
        assertEquals(emptySet<Rule>(), rules("Box(Modifier.fillMaxSize()", "    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black))))"))
        assertEquals(emptySet<Rule>(), rules("Text(text, color = NuvioTheme.colors.Error)"))
        assertEquals(setOf(Rule.R5), rules("val body = if (arc) Modifier.nuvioGlass(GlassRole.PANEL)", "    else Modifier.background(NuvioTheme.colors.BackgroundCard)"))
        assertEquals(emptySet<Rule>(), rules("Box(Modifier.height(1.dp)", "    .background(arcControlLine(Color.White.copy(alpha = .12f))))"))
        assertEquals(setOf(Rule.R1), rules("border = ButtonDefaults.border(", "    border = Border(", "        border = BorderStroke(", "            1.dp,", "            if (on) Color.White else arcControlLine(Color.Transparent)", "        )", "    )", ")"))
        assertEquals(emptySet<Rule>(), rules("border = ButtonDefaults.border(", "    border = Border(", "        border = BorderStroke(", "            1.dp,", "            if (on) accent else arcControlLine(Color.White.copy(alpha = .12f))", "        )", "    )", ")"))
        assertEquals(emptySet<Rule>(), rules("NuvioDialog(onDismiss = onDismiss, title = title) {"))
    }

    private companion object {
        const val MAX_CALL_LINES = 12

        /** One read of the source tree for the whole class: JUnit makes a new instance for each test. */
        val scan by lazy { ArcLookCoverageTest() }
    }
}
