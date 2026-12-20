package com.nuvio.tv.ui.v2

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.snapshots.Snapshot
import com.nuvio.tv.ui.v2.components.ObsidianGlass
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

private class NoApplier : AbstractApplier<Unit>(Unit) {
    override fun insertTopDown(index: Int, instance: Unit) {}
    override fun insertBottomUp(index: Int, instance: Unit) {}
    override fun remove(index: Int, count: Int) {}
    override fun move(from: Int, to: Int, count: Int) {}
    override fun onClear() {}
}

class AppWideLookTest {
    private var screen = false
    private var dialog = false

    @Composable
    private fun Root() {
        CompositionLocalProvider(LocalAppWideLook provides rememberAppWideLook()) {
            screen = ObsidianGlass.inPlayer()
            val parent = rememberCompositionContext()
            DisposableEffect(Unit) {
                val sub = Composition(NoApplier(), parent)
                sub.setContent { dialog = ObsidianGlass.inPlayer() }
                onDispose { sub.dispose() }
            }
        }
    }

    private suspend fun CoroutineScope.compose(block: suspend (settle: suspend () -> Unit) -> Unit) {
        val clock = BroadcastFrameClock()
        withContext(clock) {
            val recomposer = Recomposer(coroutineContext)
            val runner = launch { recomposer.runRecomposeAndApplyChanges() }
            val composition = Composition(NoApplier(), recomposer)
            composition.setContent { Root() }
            var frame = 0L
            block {
                repeat(4) {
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
    fun `the screen and a dialog-like subcomposition both follow the player count`() = runBlocking {
        ObsidianGlass.playerCount.value = 0
        compose { settle ->
            settle()
            assertEquals(false, screen)
            assertEquals(false, dialog)

            ObsidianGlass.playerCount.update { it + 1 }
            settle()
            assertEquals(true, screen)
            assertEquals(true, dialog)

            ObsidianGlass.playerCount.update { it - 1 }
            settle()
            assertEquals(false, screen)
            assertEquals(false, dialog)
        }
    }

    @Test
    fun `outside the theme the current values are read`() {
        ObsidianGlass.playerCount.value = 2
        try {
            assertEquals(true, AppWideLook.now().inPlayer)
        } finally {
            ObsidianGlass.playerCount.value = 0
        }
    }
}
