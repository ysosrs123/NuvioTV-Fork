package com.nuvio.tv.ui.v2.components

import android.view.KeyEvent
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PressSwellTest {
    private val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }

    @Test
    fun `the swell is the approved 3,5 percent on a damped spring`() {
        assertEquals(.035f, PressSwell.SWELL, 0f)
        assertEquals(.6f, PressSwell.DAMPING, 0f)
        assertEquals(700f, PressSwell.STIFFNESS, 0f)
        assertTrue(PressSwell.ENABLED)
    }

    @Test
    fun `the switch and the system's animations off both turn it off`() {
        assertTrue(PressSwell.on(1f, off = false))
        assertTrue(PressSwell.on(.5f, off = false))
        assertFalse(PressSwell.on(0f, off = false))
        assertFalse(PressSwell.on(1f, off = true))
    }

    @Test
    fun `only OK and Enter count as a press`() {
        assertTrue(PressSwell.isPress(KeyEvent.KEYCODE_DPAD_CENTER))
        assertTrue(PressSwell.isPress(KeyEvent.KEYCODE_ENTER))
        assertTrue(PressSwell.isPress(KeyEvent.KEYCODE_NUMPAD_ENTER))
        assertFalse(PressSwell.isPress(KeyEvent.KEYCODE_DPAD_LEFT))
        assertFalse(PressSwell.isPress(KeyEvent.KEYCODE_BACK))
    }

    @Test
    fun `the Liquid Glass light rises and is gone by 260 ms, never past 12 percent`() {
        assertEquals(0f, PressSwell.light(0f), 1e-6f)
        val peak = (0..259).maxOf { PressSwell.light(it.toFloat()) }
        assertTrue(peak > .05f && peak <= PressSwell.LIGHT_ALPHA)
        assertEquals(0f, PressSwell.light(260f), 0f)
        assertEquals(0f, PressSwell.light(-5f), 0f)
        assertTrue(PressSwell.light(60f) > PressSwell.light(200f))
    }

    @Test
    fun `Original posters grow a little more while OK is held, and keep today's pressed size when off`() {
        assertEquals(1.02f * 1.035f, PressSwell.originalPressedScale(1.02f, on = true), 1e-5f)
        assertEquals(1f, PressSwell.originalPressedScale(1.02f, on = false), 0f)
    }

    @Test
    fun `the swell rides on Arc's focus decoration, reads OK without taking it, and never re-lays out`() {
        val focus = File(root, "com/nuvio/tv/ui/v2/components/NuvioFocusSurface.kt").readText()
        assertTrue(focus.contains("Modifier.pressSwell(press, focused)"))
        val swell = File(root, "com/nuvio/tv/ui/v2/components/PressSwell.kt").readText()
        assertTrue(swell.contains("onPreviewKeyEvent"))
        assertTrue(swell.replace("\r", "").substringAfter("return onPreviewKeyEvent").substringBefore("\n    }\n").trimEnd().endsWith("false"))
        assertFalse(swell.contains("Modifier.scale(") || swell.contains(".size(") || swell.contains("layout {"))
        listOf("CatalogRowSection.kt", "CollectionRowSection.kt", "ContentCard.kt", "GridContentCard.kt").forEach {
            assertTrue(it, File(root, "com/nuvio/tv/ui/components/$it").readText().contains("arcPressedScale(posterCardStyle.focusedScale)"))
        }
    }

    @Test
    fun `the swell brings no layer of its own, so nothing comes or goes with the focus`() {
        assertEquals(1f, PressSwell.scale(0f), 0f)
        assertEquals(1.035f, PressSwell.scale(1f), 1e-6f)
        val swell = File(root, "com/nuvio/tv/ui/v2/components/PressSwell.kt").readText()
        assertFalse(swell.contains("graphicsLayer"))
        assertFalse(swell.contains("if (!focused) return"))
        val focus = File(root, "com/nuvio/tv/ui/v2/components/NuvioFocusSurface.kt").readText()
        assertTrue(focus.contains("* PressSwell.scale(press?.value ?: 0f)"))
        assertTrue(focus.contains("if (stationary) Modifier.drawPressSwell(press) else Modifier"))
        assertTrue(focus.contains("then(pressed).then(transformLayer).then(pressedLight).then(glassDecoration)"))
    }

    @Test
    fun `an avatar that can wear a hat keeps the same layers with and without the focus`() {
        val focus = File(root, "com/nuvio/tv/ui/v2/components/NuvioFocusSurface.kt").readText()
        assertTrue(focus.contains("val press = if (swellOnPress) rememberPressSwell(focused) else null"))
        val avatar = File(root, "com/nuvio/tv/ui/v2/components/NuvioAvatar.kt").readText()
        assertTrue(avatar.contains("swellOnPress = swellOnPress && decoration == null, over = decoration"))
        val picker = File(root, "com/nuvio/tv/ui/v2/profile/V2ProfileLanding.kt").readText()
        assertTrue(picker.contains("swellOnPress = false, decoration = avatarDecoration"))
    }

    @Test
    fun `nothing but the avatar draws over the focus edge`() {
        val users = root.walkTopDown().filter { it.extension == "kt" && it.name != "NuvioFocusSurface.kt" }
            .filter { file -> file.readText().split("nuvioV2Focus(").drop(1).any { "over = " in it.substringBefore('\n') } }
            .map { it.name }.toList()
        assertEquals(listOf("NuvioAvatar.kt"), users)
    }

    @Test
    fun `the Liquid Glass rim splits its colours less`() {
        assertEquals(.04f, LiquidLens.SPLIT, 0f)
    }

    @Test
    fun `Original Liquid Glass posters take the same soft light, from the shared press component`() {
        val swell = File(root, "com/nuvio/tv/ui/v2/components/PressSwell.kt").readText()
        assertTrue(swell.contains("LocalV2Appearance.current == null && arcLook() == ArcLook.LIQUID_GLASS) pressLight(shape)"))
        val focus = File(root, "com/nuvio/tv/ui/v2/components/NuvioFocusSurface.kt").readText()
        assertTrue(focus.contains("if (press != null && liquid) Modifier.pressLight(shape) else Modifier"))
        listOf("CatalogRowSection.kt" to "seeAllCardShape", "CollectionRowSection.kt" to "shape", "ContentCard.kt" to "cardShape",
            "GridContentCard.kt" to "cardShape").forEach { (file, shape) ->
            assertTrue(file, File(root, "com/nuvio/tv/ui/components/$file").readText().contains(".originalPressLight($shape)"))
        }
    }
}
