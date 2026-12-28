package com.nuvio.tv.core.image

import android.graphics.Canvas
import coil3.Image
import coil3.memory.MemoryCache
import com.nuvio.tv.core.image.EarlyPictureClearing.Outcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class EarlyPictureClearingTest {
    private val mb = 1024L * 1024L
    private val art = setOf("backdrop", "logo")

    private class Rig(test: TestScope) {
        val full = mutableListOf<Set<String>>()
        val rest = mutableListOf<Set<String>>()
        val between = mutableListOf<Pair<Long, Set<String>>>()
        var held = 0L
        var manyFiles = false
        var now = 0L
        val clearing = EarlyPictureClearing(
            scope = CoroutineScope(StandardTestDispatcher(test.testScheduler)),
            now = { now },
            clearAll = { full += it },
            clearRest = { rest += it },
            heldBesides = { held },
            manyOpenFiles = { manyFiles },
            clearBetweenFilms = { between += test.testScheduler.currentTime to it },
        )
    }

    @Test
    fun `the build joins the clearing and drops only what came in since`() = runTest {
        val rig = Rig(this)
        rig.held = 9 * mb
        rig.clearing.start(art)
        rig.now = 400
        assertEquals(Outcome.JOINED, rig.clearing.finish(500))
        assertEquals(listOf(art), rig.full)
        assertEquals(listOf(art), rig.rest)
    }

    @Test
    fun `without an early one the build clears in full and keeps nothing, as before`() = runTest {
        val rig = Rig(this)
        assertEquals(Outcome.NONE, rig.clearing.finish(500))
        assertEquals(listOf(emptySet<String>()), rig.full)
        assertTrue(rig.rest.isEmpty())
    }

    @Test
    fun `an early one counts for ten seconds and for one build`() = runTest {
        val rig = Rig(this)
        rig.clearing.start(art)
        rig.now = EarlyPictureClearing.COUNTS_FOR_MS
        assertEquals(Outcome.JOINED, rig.clearing.finish(500))
        assertEquals(Outcome.NONE, rig.clearing.finish(500))
        rig.clearing.start(art)
        rig.now += EarlyPictureClearing.COUNTS_FOR_MS + 1
        assertEquals(Outcome.NONE, rig.clearing.finish(500))
    }

    @Test
    fun `a full cache or too many open files clear in full again, the loading screen's art stays`() = runTest {
        val rig = Rig(this)
        rig.held = PictureMemoryRelease.FEW_PICTURES_BYTES + 1
        rig.clearing.start(art)
        assertEquals(Outcome.AGAIN, rig.clearing.finish(500))
        rig.held = PictureMemoryRelease.FEW_PICTURES_BYTES
        rig.manyFiles = true
        rig.clearing.start(art)
        assertEquals(Outcome.AGAIN, rig.clearing.finish(500))
        assertEquals(List(4) { art }, rig.full)
        assertTrue(rig.rest.isEmpty())
    }

    @Test
    fun `a second start is joined with its own art, never the first one's`() = runTest {
        val rig = Rig(this)
        rig.clearing.start(setOf("first"))
        rig.now = 300
        rig.clearing.start(setOf("second"))
        rig.now = 600
        assertEquals(Outcome.JOINED, rig.clearing.finish(500))
        assertEquals(listOf(setOf("second")), rig.rest)
    }

    @Test
    fun `Back before the build leaves the pictures Home loads again`() = runTest {
        val rig = Rig(this)
        rig.clearing.start(art)
        testScheduler.advanceUntilIdle()
        rig.now = 200
        rig.clearing.leave()
        rig.now = 400
        assertEquals(Outcome.LEFT, rig.clearing.finish(500))
        assertEquals("cleared once", 1, rig.full.size)
        assertTrue(rig.rest.isEmpty())
        assertEquals("the next build clears", Outcome.NONE, rig.clearing.finish(500))
    }

    @Test
    fun `a page left without a build does not hold back a later start`() = runTest {
        val rig = Rig(this)
        rig.clearing.start(art)
        rig.clearing.leave()
        rig.now = 300
        rig.clearing.start(art)
        assertEquals(Outcome.JOINED, rig.clearing.finish(500))
        rig.clearing.start(art)
        rig.clearing.leave()
        rig.now += EarlyPictureClearing.LEAVING_MS + 1
        assertEquals(Outcome.NONE, rig.clearing.finish(500))
        rig.clearing.leave()
        assertEquals("nothing was started", Outcome.NONE, rig.clearing.finish(500))
    }

    @Test
    fun `between two films the collection waits for the player to let go of the last buffer`() = runTest {
        val rig = Rig(this)
        var buffer = 74 * mb
        rig.clearing.startBetweenFilms(art) { buffer }
        testScheduler.advanceTimeBy(100)
        assertTrue("the buffer is still held", rig.between.isEmpty())
        buffer = 64 * 1024L
        testScheduler.advanceTimeBy(EarlyPictureClearing.LET_GO_STEP_MS + 1)
        assertEquals(listOf(art), rig.between.map { it.second })
        val at = testScheduler.currentTime
        assertEquals(Outcome.JOINED, rig.clearing.finish(500))
        assertEquals("nothing left to wait for", at, testScheduler.currentTime)
        assertTrue("one collection", rig.full.isEmpty())
        assertEquals(listOf(art), rig.rest)
    }

    @Test
    fun `a buffer that is never let go holds the collection back for a moment only`() = runTest {
        val rig = Rig(this)
        rig.clearing.startBetweenFilms(art) { 74 * mb }
        assertEquals(Outcome.JOINED, rig.clearing.finish(500))
        assertEquals(listOf(EarlyPictureClearing.LET_GO_MS to art), rig.between)
    }

    @Test
    fun `an episode change starts it after the stop and only there`() {
        val main = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val streams = File(main, "com/nuvio/tv/ui/screens/player/PlayerRuntimeControllerStreams.kt").readText()
        assertEquals("the function and its one call", 3, streams.split("collectStoppedFilm()").size)
        val call = streams.lastIndexOf("collectStoppedFilm()")
        assertTrue(streams.substring(0, call).trimEnd().endsWith("player.stop()"))
        assertTrue(call > streams.indexOf("fun PlayerRuntimeController.switchToEpisodeStream("))
    }

    @Test
    fun `the build stops waiting at the limit`() = runTest {
        val rig = Rig(this)
        val parked = CoroutineScope(StandardTestDispatcher())
        val slow = EarlyPictureClearing(parked, { 0L }, { rig.full += it }, { rig.rest += it }, { 0L }, { false })
        slow.start(art)
        assertEquals(Outcome.STILL_RUNNING, slow.finish(500))
        assertEquals(500L, testScheduler.currentTime)
        assertTrue(rig.rest.isEmpty())
    }

    @Test
    fun `the loading screen's two pictures stay in the cache, everything else goes`() {
        val backdrop = "https://image.example/backdrop.jpg"
        val logo = "https://image.example/logo.png"
        val cache = ArtworkMemoryCache(40 * mb, undatedLimitMs = { 1_000_000L }, now = { 0L }, storedBefore = { 0L })
        cache[MemoryCache.Key(backdrop)] = image(8 * mb)
        cache[MemoryCache.Key(logo)] = image(200_000)
        repeat(20) { cache[MemoryCache.Key("https://image.example/$it.jpg_300x450")] = image(200_000) }
        val keep = setOf(backdrop, logo)
        assertEquals(20 * 200_000L, cache.bytesBesides(keep))
        cache.clearBut(keep)
        assertNotNull(cache[MemoryCache.Key(backdrop)])
        assertNotNull(cache[MemoryCache.Key(logo)])
        assertNull(cache[MemoryCache.Key("https://image.example/3.jpg_300x450")])
        assertEquals(0L, cache.bytesBesides(keep))
        cache.clearBut(emptySet())
        assertEquals(0L, cache.size)
    }

    private fun image(bytes: Long) = MemoryCache.Value(object : Image {
        override val size = bytes
        override val width = 100
        override val height = 100
        override val shareable = true
        override fun draw(canvas: Canvas) = Unit
    })

    @Test
    fun `only opening the player from the source page starts it, not the next episode or another source`() {
        val main = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        fun users(call: String) = main.walkTopDown().filter { it.extension == "kt" && call in it.readText() }
            .map { it.name }.toSortedSet()
        assertEquals(setOf("PictureMemoryRelease.kt", "StreamScreenViewModel.kt"), users("releaseAsPlayerOpens("))
        assertEquals(setOf("StreamScreen.kt", "StreamScreenViewModel.kt"), users("onInternalPlayerLaunching("))
        val build = File(main, "com/nuvio/tv/ui/screens/player/PlayerRuntimeControllerInitialization.kt").readText()
        assertEquals("one place clears before the build", 2, build.split("PictureMemoryRelease.releaseBeforePlayback(").size)
        assertTrue("the buffer is sized after it", build.indexOf("releaseBeforePlayback(") < build.indexOf("Buffer & Network"))
    }
}
