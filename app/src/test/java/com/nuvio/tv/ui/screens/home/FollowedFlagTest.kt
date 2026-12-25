package com.nuvio.tv.ui.screens.home

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import java.lang.ref.WeakReference
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowedFlagTest {
    private class NoApplier : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) {}
        override fun insertBottomUp(index: Int, instance: Unit) {}
        override fun remove(index: Int, count: Int) {}
        override fun move(from: Int, to: Int, count: Int) {}
        override fun onClear() {}
    }

    private class Page {
        val playing = mutableStateOf(false)
        val pictures = ByteArray(1024)
    }

    private val shown = mutableStateOf(true)
    private val step = mutableIntStateOf(0)
    private val pages = ArrayList<WeakReference<Page>>()
    private val seen = ArrayList<Boolean>()

    @Composable
    private fun PageContent() {
        val page = remember { Page().also { pages += WeakReference(it) } }
        val now = step.intValue
        Trailer(rememberFollowedFlag { page.pictures.isNotEmpty() && (page.playing.value || now % 2 == 1) })
    }

    /**
     * Home's way of asking: the chain stops at the first no, and the page writes one of its later links while it is
     * being built. When both change at once, a derived flag stays behind in Compose's list.
     */
    @Composable
    private fun PageThatWritesWhileBuilding() {
        val page = remember { Page().also { pages += WeakReference(it) } }
        val written = remember { mutableIntStateOf(0) }
        val play = remember { derivedStateOf { page.playing.value && written.intValue >= 0 && page.pictures.isNotEmpty() } }
        written.intValue = step.intValue + if (page.playing.value) 100 else 0
        TrailerLayer { play.value }
    }

    @Composable
    private fun TrailerLayer(shouldPlay: () -> Boolean) {
        Trailer(rememberFollowedFlag(shouldPlay))
    }

    @Composable
    private fun Trailer(flag: State<Boolean>) {
        seen += flag.value
    }

    private fun run(content: @Composable () -> Unit, block: suspend (settle: suspend () -> Unit) -> Unit) = runBlocking {
        val clock = BroadcastFrameClock()
        withContext(clock) {
            val recomposer = Recomposer(coroutineContext)
            val runner = launch { recomposer.runRecomposeAndApplyChanges() }
            val composition = Composition(NoApplier(), recomposer)
            composition.setContent { if (shown.value) content() }
            block {
                repeat(12) {
                    Snapshot.sendApplyNotifications()
                    clock.sendFrame(System.nanoTime())
                    delay(5)
                }
            }
            composition.dispose()
            recomposer.cancel()
            runner.cancel()
        }
    }

    @Test
    fun `the flag follows a change in the page and a new source`() = run({ PageContent() }) { settle ->
        settle()
        assertEquals(false, seen.last())
        pages.single().get()!!.playing.value = true
        settle()
        assertEquals(true, seen.last())
        pages.single().get()!!.playing.value = false
        settle()
        assertEquals(false, seen.last())
        step.intValue = 1
        settle()
        assertEquals(true, seen.last())
    }

    @Test
    fun `a page that has gone is let go`() = run({ PageThatWritesWhileBuilding() }) { settle ->
        repeat(6) {
            shown.value = true
            settle()
            val page = pages.last()
            page.get()!!.playing.value = true
            settle()
            page.get()!!.playing.value = false
            settle()
            shown.value = false
            settle()
        }
        assertEquals(6, pages.size)
        val end = System.currentTimeMillis() + 10_000
        while (pages.any { it.get() != null } && System.currentTimeMillis() < end) {
            System.gc()
            settle()
        }
        assertTrue("still held: ${pages.count { it.get() != null }}", pages.all { it.get() == null })
    }
}
