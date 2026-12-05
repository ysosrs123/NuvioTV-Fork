package com.nuvio.tv.core.plugin

import com.nuvio.tv.domain.model.PluginRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RepoStartupRefreshTest {

    private val minAge = 6 * 60 * 60 * 1000L
    private val now = 10 * minAge

    private fun repo(lastUpdated: Long, scraperCount: Int) =
        PluginRepository(id = "r", name = "r", url = "https://repo.example/manifest.json", lastUpdated = lastUpdated, scraperCount = scraperCount)

    @Test
    fun `a recent repository with every scraper installed is not refreshed`() {
        assertFalse(isRepositoryRefreshDueAtStartup(repo(now - 1_000, 5), 5, now, minAge))
    }

    @Test
    fun `an old repository is refreshed`() {
        assertTrue(isRepositoryRefreshDueAtStartup(repo(now - minAge, 5), 5, now, minAge))
    }

    @Test
    fun `a recent repository missing rows from a cut off download is refreshed`() {
        assertTrue(isRepositoryRefreshDueAtStartup(repo(now - 1_000, 5), 4, now, minAge))
    }

    @Test
    fun `a scraper that keeps failing waits for the age rule once the count is settled`() {
        val settled = repo(now - 1_000, 5).let { it.copy(scraperCount = settledScraperCount(it, 4)) }

        assertEquals(4, settled.scraperCount)
        assertFalse(isRepositoryRefreshDueAtStartup(settled, 4, now, minAge))
    }

    @Test
    fun `settling never raises the count`() {
        assertEquals(5, settledScraperCount(repo(now, 5), 7))
    }
}
