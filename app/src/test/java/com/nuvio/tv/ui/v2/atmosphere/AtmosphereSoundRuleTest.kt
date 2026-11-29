package com.nuvio.tv.ui.v2.atmosphere

import com.nuvio.tv.core.atmosphere.ActiveAtmosphere
import com.nuvio.tv.core.atmosphere.AtmosphereBudget
import com.nuvio.tv.core.atmosphere.AtmosphereResolver
import com.nuvio.tv.core.atmosphere.AtmosphereSurroundings
import com.nuvio.tv.domain.model.AtmosphereMode
import com.nuvio.tv.domain.model.AtmosphereSettings
import com.nuvio.tv.domain.model.AtmosphereTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime

class AtmosphereSoundRuleTest {
    private val around = AtmosphereSurroundings(
        v2Interface = true, budget = AtmosphereBudget.PERFORMANCE, reducedMotion = false, calmDisplay = false,
        introAnimation = true, introSound = true, southern = true
    )

    private fun storm(moments: Boolean = true, background: Boolean = false, surroundings: AtmosphereSurroundings = around): ActiveAtmosphere =
        AtmosphereResolver.resolve(
            AtmosphereSettings(
                mode = AtmosphereMode.ALWAYS, alwaysTheme = AtmosphereTheme.STORM,
                momentSounds = moments, backgroundSound = background
            ),
            LocalDateTime.of(2026, 7, 9, 20, 0),
            surroundings
        )!!

    @Test
    fun `Home's own layer gets a sound when a switch is on`() {
        assertTrue(atmosphereSoundWanted(storm(), home = true, asked = true))
        assertTrue(atmosphereSoundWanted(storm(moments = false, background = true), home = true, asked = true))
    }

    @Test
    fun `a layer told to stay silent gets none, whatever the switches say`() {
        assertFalse(atmosphereSoundWanted(storm(), home = true, asked = false))
        assertFalse(atmosphereSoundWanted(storm(background = true), home = true, asked = false))
        assertFalse(atmosphereSoundWanted(storm(background = true), home = false, asked = false))
    }

    @Test
    fun `Who's watching and a profile with the switches off get none`() {
        assertFalse(atmosphereSoundWanted(storm(background = true), home = false, asked = true))
        assertFalse(atmosphereSoundWanted(storm(moments = false), home = true, asked = true))
        assertFalse(atmosphereSoundWanted(storm(surroundings = around.copy(introSound = false)), home = true, asked = true))
        assertFalse(atmosphereSoundWanted(storm(background = true, surroundings = around.copy(reducedMotion = true)), home = true, asked = true))
    }

    @Test
    fun `the layer hands its sound parameter on and keeps its own sound under another name`() {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val layer = File(main, "java/com/nuvio/tv/ui/v2/atmosphere/AtmosphereEffectLayer.kt").readText()
        assertTrue("sound: Boolean = true" in layer)
        assertTrue("rememberAtmosphereSound(active, home, sound)" in layer)
        assertFalse(Regex("""va[lr]\s+sound\b""").containsMatchIn(layer))
    }
}
