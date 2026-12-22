package com.nuvio.tv.ui.screens.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every Settings row with a fixed name can be found by Settings search. Scans the settings pages for the shared row
 * builders (toggle, picker, slider, colour and navigation rows) and checks each row's title is the title of a
 * SettingsSearchEntry in SettingsSearchIndex.kt. Rows search leaves out on purpose are listed below with the reason.
 */
class SettingsSearchCoverageTest {
    private val builders = listOf(
        "SettingsToggleRow", "SettingsActionRow", "SliderSettingsItem", "ColorSettingsItem", "V2ChoiceRow",
        "AtmosphereChoiceRow", "StatsChoiceRow", "AutoSkipToggle"
    )

    /** Pages search does not open; search finds the row that leads to each. */
    private val pagesWithoutSearch = mapOf(
        "settings/DeviceAssessmentScreen.kt" to "the device check's own page; its rows are the check's buttons",
        "settings/FormatCheckScreen.kt" to "the format check's own pages; their rows are the check's buttons",
        "settings/MediaServerSettingsScreen.kt" to "one server's own page; search finds Media servers",
        "settings/MediaServersSettingsScreen.kt" to "the list of connected servers; search finds Media servers",
        "settings/streamchoice/StreamFormatsPage.kt" to "the Formats page; search finds the Formats row",
        "settings/streamchoice/TrustedGroupsPage.kt" to "a page inside Formats; search finds the Formats row"
    )

    private val classicHome = "a row of the Classic and Grid Home; Arc only has the Modern Home"
    private val usenetDialog = "inside one Usenet provider's or indexer's own dialog"

    private val permitted = mapOf(
        "action_cancel" to "the name a network test's row takes while its test runs",
        "appearance_app_icon_transparent_background" to "a choice inside the app icon pop-up",
        "audio_night_schedule_level" to "shown only while the night schedule is on; search finds the schedule row",
        "audio_night_schedule_from" to "shown only while the night schedule is on; search finds the schedule row",
        "audio_night_schedule_until" to "shown only while the night schedule is on; search finds the schedule row",
        "audio_sync_model_title" to "the speech model's download row; its name carries the size, search finds audio sync",
        "backup_where_box" to "a button inside the restore pop-up",
        "backup_where_phone" to "a button inside the restore pop-up",
        "dv_output_title" to "only exists on the AM9 FEL kernel; search can't hide an entry per device",
        "layout_autoplay_trailer_expanded" to classicHome,
        "layout_classic_focus_gradient" to classicHome,
        "layout_show_hero" to classicHome,
        "layout_poster_labels" to classicHome,
        "layout_addon_name" to classicHome,
        "proxy_server" to "inside the stream proxy group; search finds the group row",
        "proxy_check" to "inside the stream proxy group; search finds the group row",
        "proxy_type" to "a choice inside the proxy server pop-up",
        "scout_question_settings_change" to "the name the Ask key row takes once a key is added",
        "settings_card_depth_edge_value" to "a slider inside the card depth fine-tune pop-up",
        "settings_card_depth_sheen_value" to "a slider inside the card depth fine-tune pop-up",
        "settings_card_depth_coverage_value" to "a slider inside the card depth fine-tune pop-up",
        "usenet_stats_period" to "picks which numbers the Usenet statistics show, not a setting",
        "usenet_stats_content" to "picks which numbers the Usenet statistics show, not a setting",
        "usenet_source_edit" to usenetDialog,
        "usenet_priority" to usenetDialog,
        "usenet_provider_tune" to usenetDialog,
        "usenet_source_enabled" to usenetDialog,
        "usenet_move_up" to usenetDialog,
        "usenet_move_down" to usenetDialog,
        "usenet_source_delete" to usenetDialog,
        "usenet_provider_tls" to usenetDialog,
        "usenet_fetch_limit" to usenetDialog,
        "usenet_search_mode" to usenetDialog,
        "usenet_reject_conflicting_ids" to usenetDialog,
        "usenet_strict_title_matching" to usenetDialog,
        "usenet_indexer_timeout" to usenetDialog,
        "usenet_language_order" to "inside the Usenet filter dialog",
        "usenet_sort_criteria" to "inside the Usenet sort order dialog",
        "usenet_sort_smallest" to "inside the Usenet sort order dialog",
        "usenet_sort_oldest" to "inside the Usenet sort order dialog"
    )

    private val screens = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        .resolve("com/nuvio/tv/ui/screens")

    private val sources: Map<String, String> by lazy {
        listOf("settings", "backup").flatMap { folder ->
            screens.resolve(folder).walkTopDown().filter { it.isFile && it.extension == "kt" }
                .map { it.relativeTo(screens).invariantSeparatorsPath to it.readText().replace("\r\n", "\n") }
                .toList()
        }.toMap()
    }

    private val indexed: Set<String> by lazy {
        val index = sources.getValue("settings/SettingsSearchIndex.kt")
        Regex("""SettingsSearchEntry\(\s*R\.string\.(\w+)""").findAll(index).map { it.groupValues[1] }.toSet()
    }

    private val call = Regex("""(?<![\w.])(${builders.joinToString("|")})\(""")
    private val namedTitle = Regex("""^\s*title\s*=""")
    private val namedArgument = Regex("""^\s*\w+\s*=[^=]""")
    private val stringRes = Regex("""R\.string\.(\w+)""")

    /** The text between the brackets of the call whose opening bracket is at [open]. */
    private fun inside(text: String, open: Int): String {
        var depth = 0
        for (i in open until text.length) {
            when (text[i]) {
                '(' -> depth++
                ')' -> if (--depth == 0) return text.substring(open + 1, i)
            }
        }
        return text.substring(open + 1)
    }

    private fun arguments(text: String): List<String> {
        val found = mutableListOf<String>()
        var depth = 0
        var start = 0
        text.forEachIndexed { i, c ->
            if (c in "([{") depth++
            if (c in ")]}") depth--
            if (c == ',' && depth == 0) {
                found += text.substring(start, i)
                start = i + 1
            }
        }
        found += text.substring(start)
        return found
    }

    /** The string resources each row of [text] is named with; a row named by a variable has none. */
    internal fun rowTitles(text: String): List<String> = call.findAll(text).flatMap { match ->
        val lineStart = text.lastIndexOf('\n', match.range.first) + 1
        if ("fun " in text.substring(lineStart, match.range.first)) return@flatMap emptySequence()
        val args = arguments(inside(text, match.range.last))
        val title = args.firstOrNull { namedTitle.containsMatchIn(it) }
            ?: args.firstOrNull()?.takeUnless { namedArgument.containsMatchIn(it) }
            ?: ""
        stringRes.findAll(title).map { it.groupValues[1] }
    }.toList()

    private val rows: List<Pair<String, String>> by lazy {
        sources.filterKeys { it !in pagesWithoutSearch }.flatMap { (path, text) -> rowTitles(text).map { it to path } }
    }

    @Test
    fun `the scanner reads named, positional, conditional and multi-line titles and skips declarations`() {
        assertEquals(listOf("a"), rowTitles("SettingsToggleRow(\n    title = stringResource(R.string.a),\n    subtitle = stringResource(R.string.b)\n)"))
        assertEquals(listOf("c"), rowTitles("StatsChoiceRow(R.string.c, R.string.d, icon)"))
        assertEquals(listOf("e", "f"), rowTitles("SettingsActionRow(title = stringResource(if (on) R.string.e else R.string.f), subtitle = null)"))
        assertEquals(listOf("g"), rowTitles("SliderSettingsItem(subtitle = stringResource(R.string.h), title = stringResource(R.string.g))"))
        assertEquals(emptyList<String>(), rowTitles("internal fun SettingsActionRow(\n    title: String = stringResource(R.string.x)\n)"))
        assertEquals(emptyList<String>(), rowTitles("SettingsToggleRow(title = name, subtitle = stringResource(R.string.y))"))
        assertEquals(emptyList<String>(), rowTitles("Modifier.SettingsToggleRow(R.string.z)"))
    }

    @Test
    fun `the settings pages and the backup pages are scanned`() {
        assertTrue(sources.keys.any { it == "settings/PlaybackSubtitleSettings.kt" })
        assertTrue(sources.keys.any { it == "backup/BackupScreens.kt" })
        assertTrue(rows.size > 300)
        assertTrue(rows.any { it.first == "sub_size" })
        assertTrue(rows.any { it.first == "auto_skip_intro" })
    }

    @Test
    fun `every settings row can be found by settings search`() {
        val missing = rows.filter { (name, _) -> name !in indexed && name !in permitted }.distinct()
        assertTrue(
            missing.joinToString("\n", prefix = "Settings search can't find these rows:\n", postfix = "\n") { (name, path) ->
                "R.string.$name in $path: add a SettingsSearchEntry in SettingsSearchIndex.kt with keywords, " +
                    "or a permit with a reason in SettingsSearchCoverageTest"
            },
            missing.isEmpty()
        )
    }

    @Test
    fun `the permits shrink as rows become searchable or go away`() {
        val names = rows.map { it.first }.toSet()
        val stale = permitted.keys.filter { it !in names || it in indexed }
        assertEquals("Remove these permits: they are searchable now, or no row uses them", emptyList<String>(), stale)
        val gonePages = pagesWithoutSearch.keys.filter { path -> sources[path]?.let { rowTitles(it).isEmpty() } ?: true }
        assertEquals("Remove these pages from pagesWithoutSearch", emptyList<String>(), gonePages)
        assertTrue((permitted.values + pagesWithoutSearch.values).all { it.isNotBlank() })
    }
}
