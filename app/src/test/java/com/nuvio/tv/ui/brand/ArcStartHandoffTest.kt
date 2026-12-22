package com.nuvio.tv.ui.brand

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ArcStartHandoffTest {

    @Test
    fun `the logo plate fades in from nothing`() {
        assertEquals(0f, ArcStartHandoff.plateFade(0f), 0f)
        assertTrue(ArcStartHandoff.plateFade(0.45f) in 0.4f..0.6f)
        assertEquals(1f, ArcStartHandoff.plateFade(0.9f), 0f)
    }

    @Test
    fun `hand-off fades the whole frame in over 300 ms`() {
        assertEquals(0f, ArcStartHandoff.frameAlpha(0f, handoff = true, reducedMotion = false), 0f)
        assertTrue(ArcStartHandoff.frameAlpha(0.15f, handoff = true, reducedMotion = false) in 0.4f..0.6f)
        assertEquals(1f, ArcStartHandoff.frameAlpha(0.3f, handoff = true, reducedMotion = false), 0f)
        assertEquals(0.3f, ArcStartHandoff.CrossfadeSeconds, 0f)
    }

    @Test
    fun `without a hand-off the frame is full at once unless motion is reduced`() {
        assertEquals(1f, ArcStartHandoff.frameAlpha(0f, handoff = false, reducedMotion = false), 0f)
        assertEquals(0f, ArcStartHandoff.frameAlpha(0f, handoff = false, reducedMotion = true), 0f)
        assertEquals(1f, ArcStartHandoff.frameAlpha(0.3f, handoff = false, reducedMotion = true), 0f)
    }

    @Test
    fun `no start window shows the launcher mark`() {
        val splash = resDir("values-v31").resolve("themes.xml").readText()
        val window = resDir("values").resolve("themes.xml").readText()
        for (text in listOf(splash, window)) {
            assertEquals(16, Regex("""<style name="Theme\.MyApplication\.Launcher[A-Za-z.]*"""").findAll(text).count())
            assertFalse(text.contains("arc_launcher_foreground"))
        }
        assertEquals(listOf("@drawable/start_window_blank"), items(splash, "windowSplashScreenAnimatedIcon"))
        assertEquals(listOf("@color/splash_background"), items(splash, "windowSplashScreenBackground"))
        assertEquals(listOf("@drawable/splash_screen_background"), items(window, "android:windowBackground"))
        assertFalse(splash.contains("windowSplashScreenIconBackgroundColor"))
        assertTrue(resDir("drawable").resolve("start_window_blank.xml").readText().contains("@android:color/transparent"))
        assertTrue(resDir("drawable").resolve("splash_screen_background.xml").readText().contains("@color/splash_background"))
    }

    private fun items(text: String, name: String): List<String> =
        Regex("""<item name="${Regex.escape(name)}">([^<]+)</item>""").findAll(text).map { it.groupValues[1] }.toList()

    private fun resDir(name: String): File =
        listOf(File("src/main/res", name), File("app/src/main/res", name)).first { it.isDirectory }

}
