package com.nuvio.tv.core.player.thumbnail

import android.content.Context
import com.nuvio.tv.core.player.PlayerSessionTracker
import com.nuvio.tv.readCacheSizes
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class StartupHousekeepingTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `the cache sizes are read after the film`() = runTest {
        val handOff = PlayerSessionTracker.closeHandOff
        PlayerSessionTracker.closeHandOff = { it.run() }
        val film = PlayerSessionTracker.open()
        var read = 0
        try {
            backgroundScope.launch { readCacheSizes(15_000L) { read++ } }
            advanceTimeBy(60 * 60_000L)
            assertEquals(0, read)
            film.close()
            advanceTimeBy(60_000L)
            assertEquals(1, read)
        } finally {
            film.close()
            PlayerSessionTracker.closeHandOff = handOff
        }
    }

    @Test
    fun `leftovers of an earlier run go after the film, those of the film stay with it`() = runTest {
        val spool = File(folder.root, "${ThumbStore.DIR}/spool")
        val left = File(spool, "s1").apply { mkdirs() }
        val context = mockk<Context>(relaxed = true) {
            every { applicationContext } returns this@mockk
            every { cacheDir } returns folder.root
        }
        val handOff = PlayerSessionTracker.closeHandOff
        PlayerSessionTracker.closeHandOff = { it.run() }
        val film = PlayerSessionTracker.open()
        val dispatcher = StandardTestDispatcher(testScheduler)
        mockkStatic(Dispatchers::class)
        try {
            every { Dispatchers.IO } returns dispatcher
            SeekThumbnails.scheduleStartupHousekeeping(context)
            advanceTimeBy(3 * 60 * 60_000L)
            assertTrue(left.exists())
            val ofTheFilm = File(spool, "s2").apply { mkdirs() }
            film.close()
            advanceTimeBy(60_000L)
            assertFalse(left.exists())
            assertTrue(ofTheFilm.exists())
        } finally {
            film.close()
            PlayerSessionTracker.closeHandOff = handOff
            unmockkStatic(Dispatchers::class)
        }
    }
}
