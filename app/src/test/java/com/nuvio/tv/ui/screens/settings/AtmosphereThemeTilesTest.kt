package com.nuvio.tv.ui.screens.settings

import androidx.compose.ui.graphics.Color
import com.nuvio.tv.domain.model.AtmosphereMode
import com.nuvio.tv.domain.model.AtmosphereTheme
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AtmosphereThemeTilesTest {
    @Test
    fun `the Appearance row says what is on`() {
        assertNull(atmosphereRowValue(null, "Off", "On special days", "Always, Storm"))
        assertEquals("Off", atmosphereRowValue(AtmosphereMode.OFF, "Off", "On special days", "Always, Storm"))
        assertEquals("On special days", atmosphereRowValue(AtmosphereMode.SPECIAL_DAYS, "Off", "On special days", "Always, Storm"))
        assertEquals("Always, Storm", atmosphereRowValue(AtmosphereMode.ALWAYS, "Off", "On special days", "Always, Storm"))
    }

    @Test
    fun `the row shows all eleven themes once, any time first`() {
        assertEquals(AtmosphereTheme.entries.toSet(), AtmosphereTileOrder.toSet())
        assertEquals(AtmosphereTheme.entries.size, AtmosphereTileOrder.size)
        assertEquals(AtmosphereTheme.anyTime, AtmosphereTileOrder.take(AtmosphereTheme.anyTime.size))
    }

    @Test
    fun `a tile's surface is the sample colour through the theme's tint`() {
        val grey = Color(0.4f, 0.4f, 0.4f, 1f)
        val identity = floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
        assertEquals(grey, atmosphereTintedColor(grey, null))
        assertEquals(grey, atmosphereTintedColor(grey, floatArrayOf(1f)))
        assertColor(grey, atmosphereTintedColor(grey, identity))
        val colder = identity.copyOf().also { it[0] = 0.5f; it[14] = 51f }
        assertColor(Color(0.2f, 0.4f, 0.6f, 1f), atmosphereTintedColor(grey, colder))
        val tooBright = identity.copyOf().also { it[4] = 400f }
        assertEquals(1f, atmosphereTintedColor(grey, tooBright).red, 0.001f)
    }

    @Test
    fun `stills are rendered with no more than one theme's artwork open at a time`() = runTest {
        var open = 0
        var mostOpen = 0
        val closed = mutableListOf<String>()
        val done = mutableMapOf<String, Int?>()
        renderOneAtATime(
            keys = listOf("storm", "missing", "cosy", "neon"),
            open = { key -> if (key == "missing") null else key.also { open++; mostOpen = maxOf(mostOpen, open) } },
            draw = { key, _ -> key.length },
            close = { key -> open--; closed += key },
            done = { key, result -> done[key] = result }
        )
        assertEquals(1, mostOpen)
        assertEquals(0, open)
        assertEquals(listOf("storm", "cosy", "neon"), closed)
        assertEquals(mapOf<String, Int?>("storm" to 5, "missing" to null, "cosy" to 4, "neon" to 4), done)
    }

    @Test
    fun `leaving the page midway stops at once and leaves nothing open`() = runTest {
        var open = 0
        val opened = mutableListOf<String>()
        val job = launch {
            renderOneAtATime(
                keys = listOf("storm", "cosy", "neon", "sakura"),
                open = { key -> opened += key; open++; key },
                draw = { key, _ -> key },
                close = { open-- },
                done = { key, _ -> if (key == "cosy") currentCoroutineContext().job.cancel() }
            )
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(listOf("storm", "cosy"), opened)
        assertEquals(0, open)
    }

    @Test
    fun `artwork that fails to draw is still let go`() = runTest {
        var open = 0
        val result = runCatching {
            renderOneAtATime(
                keys = listOf("broken"),
                open = { open++; it },
                draw = { _, _ -> error("no sprite") },
                close = { open-- },
                done = { _, _ -> }
            )
        }
        assertTrue(result.isFailure)
        assertEquals(0, open)
    }

    private fun assertColor(expected: Color, actual: Color) {
        assertEquals(expected.red, actual.red, 0.01f)
        assertEquals(expected.green, actual.green, 0.01f)
        assertEquals(expected.blue, actual.blue, 0.01f)
        assertEquals(expected.alpha, actual.alpha, 0.01f)
    }
}
