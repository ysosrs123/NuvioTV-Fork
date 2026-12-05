package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StartupEngineFailoverPermittedTest {
    @Test
    fun `a stuck mpv goes to exoplayer even with switch on error off`() {
        assertTrue(
            startupEngineFailoverPermitted(
                allowEngineFailover = true,
                switchOnErrorSetting = false,
                mpvStuck = true,
                alreadyTriggered = false
            )
        )
    }

    @Test
    fun `an ordinary mpv failure follows the setting`() {
        assertFalse(
            startupEngineFailoverPermitted(
                allowEngineFailover = true,
                switchOnErrorSetting = false,
                mpvStuck = false,
                alreadyTriggered = false
            )
        )
        assertTrue(
            startupEngineFailoverPermitted(
                allowEngineFailover = true,
                switchOnErrorSetting = true,
                mpvStuck = false,
                alreadyTriggered = false
            )
        )
    }

    @Test
    fun `no second switch in the same start`() {
        assertFalse(
            startupEngineFailoverPermitted(
                allowEngineFailover = true,
                switchOnErrorSetting = true,
                mpvStuck = true,
                alreadyTriggered = true
            )
        )
    }

    @Test
    fun `a start that is itself a failover never switches again`() {
        assertFalse(
            startupEngineFailoverPermitted(
                allowEngineFailover = false,
                switchOnErrorSetting = true,
                mpvStuck = true,
                alreadyTriggered = false
            )
        )
    }

    @Test
    fun `only the stuck release path skips the setting`() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val callers = root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { file -> file.readLines().filter { "mpvStuck = true" in it }.map { file.name } }
            .toList()
        assertEquals(listOf("PlayerRuntimeControllerMpv.kt"), callers)
        val mpv = root.walkTopDown().first { it.name == "PlayerRuntimeControllerMpv.kt" }.readText()
        val hungStart = mpv.indexOf("fun PlayerRuntimeController.failMpvStartBehindHungRelease")
        val stuckCall = mpv.indexOf("mpvStuck = true")
        assertTrue(hungStart in 0 until stuckCall)
        val between = mpv.substring(hungStart + 1, stuckCall)
        assertFalse(Regex("(?m)^(private |internal )?fun ").containsMatchIn(between))
    }
}
