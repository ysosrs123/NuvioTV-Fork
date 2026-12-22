package com.nuvio.tv.ui.v2.appearance

import androidx.compose.ui.unit.IntSize
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageScrimBakeTest {
    private val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }

    @Test
    fun `the picture is at most 960 wide and keeps the page's shape`() {
        assertEquals(IntSize(960, 540), PageScrimBake.size(3840, 2160))
        assertEquals(IntSize(960, 540), PageScrimBake.size(1920, 1080))
        assertEquals(IntSize(800, 450), PageScrimBake.size(800, 450))
        assertEquals(IntSize(1, 1), PageScrimBake.size(0, 100))
    }

    @Test
    fun `over the poster wall four shade layers become one picture, elsewhere two`() {
        val wall = PageScrimBake.Recipe(listOf(1, 2, 3), listOf(4, 0, 5), 0x26_1E88E5, listOf(6, 7, 8))
        val plain = PageScrimBake.Recipe(null, null, 0x26_1E88E5, listOf(6, 7, 8))
        val black = PageScrimBake.Recipe(null, null, null, listOf(6, 7, 8))
        assertEquals(4, PageScrimBake.layers(wall))
        assertEquals(2, PageScrimBake.layers(plain))
        assertEquals(1, PageScrimBake.layers(black))
    }

    @Test
    fun `the picture is made again when the shades change, not otherwise`() {
        val a = PageScrimBake.Recipe(null, null, 0x26_1E88E5, listOf(6, 7, 8))
        assertEquals(a, PageScrimBake.Recipe(null, null, 0x26_1E88E5, listOf(6, 7, 8)))
        assertNotEquals(a, PageScrimBake.Recipe(null, null, 0x26_E53935, listOf(6, 7, 8)))
        assertNotEquals(a, PageScrimBake.Recipe(null, null, null, listOf(6, 7, 8)))
    }

    @Test
    fun `the switch turns the bake off`() {
        assertTrue(PageScrimBake.ENABLED)
        assertTrue(PageScrimBake.on(off = false))
        assertFalse(PageScrimBake.on(off = true))
    }

    @Test
    fun `only fills that are fully covered are dropped, and only in Arc`() {
        val settings = File(root, "com/nuvio/tv/ui/screens/settings/SettingsScreen.kt").readText()
        assertTrue(settings.contains("LocalV2Appearance.current != null &&"))
        assertTrue(settings.contains("PageScrimBake.on()) Modifier else Modifier.background(NuvioTheme.colors.Background)"))
        val atmosphere = File(root, "com/nuvio/tv/ui/v2/appearance/V2Atmosphere.kt").readText()
        assertTrue(atmosphere.contains("if (bake && wall) Modifier else Modifier.background(base)"))
        assertTrue(atmosphere.contains("drawShade = !bake"))
        val wall = File(root, "com/nuvio/tv/ui/v2/profile/ProfilePosterWall.kt").readText()
        assertTrue(wall.contains("BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().background(base))"))
        assertTrue(wall.contains("if (drawShade) Box(Modifier.fillMaxSize().drawWithCache {"))
    }
}
