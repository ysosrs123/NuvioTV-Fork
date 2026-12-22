package com.nuvio.tv.ui.v2.scale

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import com.nuvio.tv.ui.v2.components.GlassRole
import com.nuvio.tv.ui.v2.components.playerGlass
import java.io.File
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerUiVisibilityTest {
    private class NoApplier : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) {}
        override fun insertBottomUp(index: Int, instance: Unit) {}
        override fun remove(index: Int, count: Int) {}
        override fun move(from: Int, to: Int, count: Int) {}
        override fun onClear() {}
    }

    private val player = "player/url/title"
    private val sources = "stream/id"
    private var route by mutableStateOf<String?>(sources)
    private var visible by mutableStateOf(listOf<String?>(sources))
    private var playingLook = false
    private var runs = 0

    @Composable
    private fun Page() {
        runs++
        val shown = rememberPlayerUiVisible(Unit, { route }, { visible })
        SideEffect { playingLook = shown }
    }

    private fun page(block: suspend (settle: suspend () -> Unit) -> Unit) = runBlocking {
        val clock = BroadcastFrameClock()
        withContext(clock) {
            val recomposer = Recomposer(coroutineContext)
            val runner = launch { recomposer.runRecomposeAndApplyChanges() }
            val composition = Composition(NoApplier(), recomposer)
            composition.setContent { Page() }
            var frame = 0L
            block {
                repeat(3) {
                    Snapshot.sendApplyNotifications()
                    yield()
                    frame += 16_000_000L
                    clock.sendFrame(frame)
                    yield()
                }
            }
            composition.dispose()
            recomposer.cancel()
            runner.cancel()
        }
    }

    @Test
    fun `scale stays frozen from player entry through the outgoing fade`() {
        // Current destination can advance before visibleEntries catches up on entry.
        assertTrue(isPlayerUiVisible("player/url/title", listOf("stream/id")))
        // On exit, current destination changes before the outgoing player is disposed.
        assertTrue(isPlayerUiVisible("home", listOf("player/url/title", "home")))
        assertFalse(isPlayerUiVisible("home", listOf("home")))
        assertFalse(isPlayerUiVisible(null, emptyList()))
    }

    @Test
    fun `back from the player the playing look ends with the player's fade`() = page { settle ->
        settle()
        assertFalse(playingLook)
        route = player
        visible = listOf(sources, player)
        settle()
        assertTrue(playingLook)
        visible = listOf(player)
        settle()
        assertTrue(playingLook)
        route = sources
        visible = listOf(player, sources)
        settle()
        assertTrue(playingLook)
        visible = listOf(sources)
        settle()
        assertFalse(playingLook)
    }

    @Test
    fun `a start that fails before the player has faded in ends the playing look too`() = page { settle ->
        settle()
        route = player
        visible = listOf(sources, player)
        settle()
        assertTrue(playingLook)
        route = sources
        settle()
        assertTrue(playingLook)
        visible = listOf(sources)
        settle()
        assertFalse(playingLook)
    }

    @Test
    fun `moving between ordinary pages does not recompose for it`() = page { settle ->
        settle()
        val before = runs
        route = "detail/id"
        visible = listOf(sources, "detail/id")
        settle()
        visible = listOf("detail/id")
        settle()
        assertEquals(before, runs)
        assertFalse(playingLook)
    }

    @Test
    fun `the app takes the playing look from composition, never from a read inside a side effect`() {
        val main = File(listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory },
            "com/nuvio/tv/MainActivity.kt").readText()
        assertTrue(main.contains("val playerShown = rememberPlayerUiVisible(navController,"))
        assertTrue(main.contains("playbackUiActive = playerShown"))
        assertTrue(main.contains("!playerShown &&"))
        assertFalse(main.contains("isPlayerUiVisible(actualRoute"))
    }

    @Test
    fun `a pop-up takes the player's see-through body only while the player is open`() {
        assertFalse(playerGlass(GlassRole.MODAL, playing = true, inPlayer = false))
        assertTrue(playerGlass(GlassRole.MODAL, playing = true, inPlayer = true))
        assertTrue(playerGlass(GlassRole.PANEL, playing = true, inPlayer = false))
        assertFalse(playerGlass(GlassRole.MODAL, playing = false, inPlayer = true))
    }
}
