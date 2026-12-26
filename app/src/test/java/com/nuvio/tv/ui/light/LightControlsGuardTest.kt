package com.nuvio.tv.ui.light

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Keeps two causes of dropped frames from coming back: the TV library's own cards and buttons, and animated values
 * read while composing. Both rebuild their part of the screen on every frame. The animated values that were there first
 * are listed with how often; nothing may be added.
 */
class LightControlsGuardTest {

    private val animatedReads: Map<String, Int> = mapOf(
        "main/com/nuvio/tv/MainActivity.kt" to 3,
        "main/com/nuvio/tv/ModernSidebarBlurPanel.kt" to 1,
        "main/com/nuvio/tv/ui/components/AvatarPickerGrid.kt" to 1,
        "main/com/nuvio/tv/ui/components/CollectionRowSection.kt" to 1,
        "main/com/nuvio/tv/ui/components/ProfileBackgroundPicker.kt" to 1,
        "main/com/nuvio/tv/ui/components/SidebarNavigation.kt" to 2,
        "main/com/nuvio/tv/ui/components/WatchedMarker.kt" to 1,
        "main/com/nuvio/tv/ui/screens/addon/AddonManagerScreen.kt" to 2,
        "main/com/nuvio/tv/ui/screens/addon/CatalogOrderScreen.kt" to 1,
        "main/com/nuvio/tv/ui/screens/collection/CollectionEditorFolderContent.kt" to 1,
        "main/com/nuvio/tv/ui/screens/collection/CollectionEditorScreen.kt" to 1,
        "main/com/nuvio/tv/ui/screens/collection/CollectionManagementScreen.kt" to 1,
        "main/com/nuvio/tv/ui/screens/detail/HeroSection.kt" to 4,
        "main/com/nuvio/tv/ui/screens/detail/MetaDetailsScreen.kt" to 2,
        "main/com/nuvio/tv/ui/screens/detail/RatingStars.kt" to 1,
        "main/com/nuvio/tv/ui/screens/home/GridHomeContent.kt" to 1,
        "main/com/nuvio/tv/ui/screens/home/ModernHomeHero.kt" to 1,
        "main/com/nuvio/tv/ui/screens/home/ModernHomeRows.kt" to 1,
        "main/com/nuvio/tv/ui/screens/player/LoadingOverlay.kt" to 3,
        "main/com/nuvio/tv/ui/screens/player/SeekThumbnailPane.kt" to 1,
        "main/com/nuvio/tv/ui/screens/player/SkipIntroButton.kt" to 1,
        "main/com/nuvio/tv/ui/screens/player/ThumbnailPrepareOverlay.kt" to 2,
        "main/com/nuvio/tv/ui/screens/player/autosync/AutoSyncSyncedLabel.kt" to 1,
        "main/com/nuvio/tv/ui/screens/plugin/PluginScreen.kt" to 2,
        "main/com/nuvio/tv/ui/screens/profile/ProfileSelectionScreen.kt" to 12,
        "main/com/nuvio/tv/ui/screens/scout/ask/AskScreen.kt" to 1,
        "main/com/nuvio/tv/ui/screens/search/SearchScreen.kt" to 3,
        "main/com/nuvio/tv/ui/screens/settings/MDBListSettingsScreen.kt" to 1,
        "main/com/nuvio/tv/ui/screens/stream/StreamScreen.kt" to 1,
        "full/com/nuvio/tv/updater/ui/UpdateBanner.kt" to 1
    )

    private val libraryControl =
        Regex("""androidx\.tv\.material3\.((Compact|Classic|WideClassic|StandardCard|WideCard)?Card|(Wide|Outlined|OutlinedIcon|Icon)?Button|ClickableSurface|SelectableSurface|TabRow|Tab)(?=Container|Defaults|Border|Colors|Glow|Scale|Shape|\b)""")
    private val star = Regex("""import androidx\.tv\.material3\.\*""")
    private val controlCall = Regex("""(?<![\w.])(Card|Button|IconButton)\(""")
    private val animatedRead =
        Regex("""\bva[lr]\s+\w+(?:\s*:\s*[\w.<>]+)?\s+by\s+(?:[\w.]*\banimate\w*AsState|remember\w*Transition\([^)]*\)\s*\.\s*animate\w+|\w+\s*\.\s*animate(?:Float|Color|Dp|Int|Offset|Size|Value)\b)""")

    private fun root(set: String) = listOf(File("src/$set/java"), File("app/src/$set/java")).first { it.isDirectory }

    private val sources: Map<String, String> by lazy {
        listOf("main", "full").flatMap { set ->
            val root = root(set)
            root.walkTopDown().filter { it.isFile && it.extension == "kt" }
                .map { "$set/${it.relativeTo(root).invariantSeparatorsPath}" to code(it.readText()) }.toList()
        }.toMap()
    }

    private fun code(text: String) = text.replace("\r\n", "\n")
        .replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")
        .replace(Regex("""(?m)^\s*//.*$"""), "")

    private fun usesLibraryControl(source: String): Boolean {
        if (libraryControl.containsMatchIn(source)) return true
        if (!star.containsMatchIn(source)) return false
        return controlCall.findAll(source).any { "import com.nuvio.tv.ui.light.${it.groupValues[1]}\n" !in source }
    }

    @Test
    fun `cards and buttons come from ui light, not from the TV library`() {
        val found = sources.filter { (path, text) -> !path.startsWith("main/com/nuvio/tv/ui/light/") && usesLibraryControl(text) }.keys
        assertEquals("Use Card, Button, IconButton, Surface or LightTabRow from com.nuvio.tv.ui.light", emptySet<String>(), found)
    }

    @Test
    fun `an animated value is kept as State and read while drawing, not while composing`() {
        val found = sources.mapValues { (_, text) -> animatedRead.findAll(text).count() }.filterValues { it > 0 }
        val more = found.filter { (path, count) -> count > (animatedReads[path] ?: 0) }
        assertTrue("Keep the State (= not by) and read .value in drawBehind, graphicsLayer or layout: $more", more.isEmpty())
    }

    @Test
    fun `the guard knows a library control and an animated read when it sees one`() {
        assertTrue(usesLibraryControl("import androidx.tv.material3.Card\n"))
        assertTrue(usesLibraryControl("import androidx.tv.material3.ClickableSurfaceDefaults\n"))
        assertTrue(usesLibraryControl("import androidx.tv.material3.*\nfun a() { Button(onClick = {}) }"))
        assertTrue(!usesLibraryControl("import androidx.tv.material3.Text\nimport com.nuvio.tv.ui.light.Card\n"))
        assertEquals(1, animatedRead.findAll("val a by animateFloatAsState(1f)").count())
        assertEquals(1, animatedRead.findAll("val a by androidx.compose.animation.core.animateFloatAsState(1f)").count())
        assertEquals(0, animatedRead.findAll("val a = animateFloatAsState(1f)").count())
    }
}
