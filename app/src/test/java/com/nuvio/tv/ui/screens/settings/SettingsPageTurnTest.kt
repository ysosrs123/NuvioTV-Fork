package com.nuvio.tv.ui.screens.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsPageTurnTest {
    private fun SettingsPageTurn.rows(count: Int) = List(count) { place() }

    @Test fun `a long page comes a few rows at a time, from the top`() {
        val turn = SettingsPageTurn()
        val rows = turn.rows(40)
        var before = 0
        repeat(20) {
            turn.step()
            val now = rows.count(turn::reached)
            assertTrue("${now - before} rows in one frame", now - before <= SettingsPageTurn.ROWS_A_FRAME)
            assertTrue("from the top", rows.take(now).all(turn::reached))
            before = now
        }
        assertEquals(40, before)
    }

    @Test fun `it is shown once the rows on the screen are there, not after the last one`() {
        val turn = SettingsPageTurn().apply { rows(40) }
        var frames = 0
        while (!turn.showable) { turn.step(); frames++ }
        assertEquals(SettingsPageTurn.ROWS_ON_SCREEN / SettingsPageTurn.ROWS_A_FRAME, frames)
    }

    @Test fun `a short page and one without rows are shown as well`() {
        val short = SettingsPageTurn().apply { rows(3) }
        short.step()
        assertFalse(short.showable)
        short.step()
        assertTrue(short.showable)
        val bare = SettingsPageTurn()
        repeat(SettingsPageTurn.WITHOUT_ROWS) { assertFalse(bare.showable); bare.step() }
        assertTrue(bare.showable)
    }

    @Test fun `going into the page brings the rest at once`() {
        val turn = SettingsPageTurn()
        val rows = turn.rows(40)
        turn.step()
        turn.finish()
        assertTrue(rows.all(turn::reached))
        assertTrue("and rows that come later never wait", turn.reached(turn.place()))
        assertTrue(turn.step())
    }

    @Test fun `it ends by itself, so a still page asks for no frames`() {
        val turn = SettingsPageTurn().apply { rows(5) }
        var frames = 0
        while (!turn.step()) { frames++; assertTrue(frames < 60) }
    }

    @Test fun `the three rows every page is made of wait their turn`() {
        val folder = listOf(File("src/main/java/com/nuvio/tv/ui/screens/settings"), File("app/src/main/java/com/nuvio/tv/ui/screens/settings")).first { it.isDirectory }
        for ((file, row) in listOf("SettingsDesignSystem.kt" to "SettingsToggleRow", "SettingsDesignSystem.kt" to "SettingsActionRow", "SettingsValueRows.kt" to "SliderSettingsItemLayout")) {
            val body = File(folder, file).readText().substringAfter("fun $row(").substringAfter(") {").trimStart()
            assertTrue(row, body.startsWith("if (!rememberRowTurn())"))
        }
    }
}
