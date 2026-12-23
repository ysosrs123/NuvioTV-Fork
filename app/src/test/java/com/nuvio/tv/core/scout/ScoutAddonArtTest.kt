package com.nuvio.tv.core.scout

import android.content.Context
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.local.ScoutStore
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.ScoutPick
import com.nuvio.tv.domain.model.ScoutProfile
import com.nuvio.tv.domain.model.ScoutSettings
import com.nuvio.tv.domain.repository.MetaRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ScoutAddonArtTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val profile = MutableStateFlow(ScoutProfile(settings = ScoutSettings(addonArtwork = true)))
    private val store = mockk<ScoutStore> { every { profile } returns this@ScoutAddonArtTest.profile }
    private val tmdb = mockk<TmdbService> { coEvery { tmdbToImdb(any(), any()) } answers { "tt${firstArg<Int>()}" } }
    private val meta = mockk<Meta> {
        every { name } returns "Own name"
        every { poster } returns "https://own/p.jpg"
        every { background } returns " "
        every { logo } returns "https://own/l.png"
    }
    private val repository = mockk<MetaRepository> {
        coEvery { primaryMetaAddonKey(any()) } returns "https://addon"
        every { getMetaFromPrimaryAddon(any(), any()) } returns flowOf(NetworkResult.Success(meta))
    }
    private fun art() = ScoutAddonArt(mockk<Context> { every { filesDir } returns folder.root }, store, tmdb, { repository })
    private val pick = ScoutPick(7, false, "TMDB name", poster = "tmdb-p", backdrop = "tmdb-b")

    @Test
    fun `TMDB shows first, the add-on's art follows and is remembered`() = runBlocking {
        val art = art()
        val told = async(start = CoroutineStart.UNDISPATCHED) { art.changes.first() }
        assertEquals(listOf(pick), art.forPicks(listOf(pick)))
        withTimeout(5_000) { told.await() }
        val dressed = art.forPicks(listOf(pick)).single()
        assertEquals("Own name", dressed.name)
        assertEquals("https://own/p.jpg", dressed.poster)
        assertEquals("tmdb-b", dressed.backdrop)
        assertEquals("https://own/l.png", art.logoFor(pick))
        assertEquals("Own name", art().forPicks(listOf(pick)).single().name)
        verify(exactly = 1) { repository.getMetaFromPrimaryAddon(any(), any()) }
    }

    @Test
    fun `with TMDB chosen no add-on is asked`() = runBlocking {
        profile.value = ScoutProfile()
        assertEquals(listOf(pick), art().forPicks(listOf(pick)))
        coVerify(exactly = 0) { repository.primaryMetaAddonKey(any()) }
    }

    @Test
    fun `another add-on starts afresh and a failed look-up is not repeated at once`() = runBlocking {
        val art = art()
        every { repository.getMetaFromPrimaryAddon(any(), any()) } returns flowOf(NetworkResult.Error("down"))
        repeat(3) {
            assertEquals(pick, art.forPicks(listOf(pick)).single())
            delay(200)
        }
        verify(exactly = 1) { repository.getMetaFromPrimaryAddon(any(), any()) }
        coEvery { repository.primaryMetaAddonKey(any()) } returns "https://other"
        art.forPicks(listOf(pick))
        delay(200)
        verify(exactly = 2) { repository.getMetaFromPrimaryAddon(any(), any()) }
    }

    @Test
    fun `an add-on that has nothing is not asked again the same day, and nothing starts while a film is open`() = runBlocking {
        val session = com.nuvio.tv.core.player.PlayerSessionTracker.open()
        val art = art()
        every { repository.getMetaFromPrimaryAddon(any(), any()) } returns flowOf(NetworkResult.Error("none", NetworkResult.META_NOT_FOUND_CODE))
        try {
            art.forPicks(listOf(pick))
            delay(200)
            verify(exactly = 0) { repository.getMetaFromPrimaryAddon(any(), any()) }
        } finally {
            session.close()
        }
        withTimeout(5_000) { while (!java.io.File(folder.root, "scout/addon_art.json").isFile) delay(20) }
        val later = art()
        assertEquals(pick, later.forPicks(listOf(pick)).single())
        delay(200)
        verify(exactly = 1) { repository.getMetaFromPrimaryAddon(any(), any()) }
        assertFalse(java.io.File(folder.root, "scout/addon_art.json.tmp").exists())
    }

    @Test
    fun `a title without an IMDb id counts as nothing only once TMDB said so`() = runBlocking {
        coEvery { tmdb.tmdbToImdb(any(), any()) } returns null
        every { tmdb.hasNoImdbId(any(), any()) } returns true
        val art = art()
        art.forPicks(listOf(pick))
        withTimeout(5_000) { while (!java.io.File(folder.root, "scout/addon_art.json").isFile) delay(20) }
        art().forPicks(listOf(pick))
        delay(200)
        coVerify(exactly = 1) { tmdb.tmdbToImdb(any(), any()) }
    }

    @Test
    fun `art is asked for again after a week, nothing after a day`() {
        val day = 24L * 60 * 60 * 1000
        assertFalse(ScoutOwnArt(0, name = "a").isStale(6 * day))
        assertTrue(ScoutOwnArt(0, name = "a").isStale(8 * day))
        assertTrue(ScoutOwnArt(0).isStale(2 * day))
    }
}
