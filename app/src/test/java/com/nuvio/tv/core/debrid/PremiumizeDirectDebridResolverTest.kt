package com.nuvio.tv.core.debrid

import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.data.remote.api.PremiumizeApi
import com.nuvio.tv.data.remote.dto.PremiumizeDirectDownloadDto
import com.nuvio.tv.data.remote.dto.PremiumizeDirectDownloadFileDto
import com.nuvio.tv.domain.model.DebridSettings
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamClientResolve
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

class PremiumizeDirectDebridResolverTest {
    private val ready = Response.success(
        PremiumizeDirectDownloadDto(
            status = "success",
            content = listOf(PremiumizeDirectDownloadFileDto(path = "Film/right.mkv", size = 20, link = "https://cdn.example/right.mkv"))
        )
    )
    private val empty = Response.success(PremiumizeDirectDownloadDto(status = "success", content = emptyList()))

    @Test
    fun `an answer with no files yet is asked again`() = runTest {
        val api = mockk<PremiumizeApi>()
        coEvery { api.directDownload(any(), any()) } returnsMany listOf(empty, ready)

        val result = resolver(api).resolve(stream(), season = null, episode = null)

        assertTrue(result is DirectDebridResolveResult.Success)
        coVerify(exactly = 2) { api.directDownload(any(), any()) }
    }

    @Test
    fun `files that never come end as stale after three tries`() = runTest {
        val api = mockk<PremiumizeApi>()
        coEvery { api.directDownload(any(), any()) } returns empty

        val result = resolver(api).resolve(stream(), season = null, episode = null)

        assertTrue(result is DirectDebridResolveResult.Stale)
        coVerify(exactly = 3) { api.directDownload(any(), any()) }
    }

    @Test
    fun `a not cached answer and a server error are not retried`() = runTest {
        val notCached = Response.success(PremiumizeDirectDownloadDto(status = "error", message = "Not in cache"))
        val serverError = Response.error<PremiumizeDirectDownloadDto>(503, "".toResponseBody())
        for ((answer, expected) in listOf(notCached to DirectDebridResolveResult.NotCached, serverError to DirectDebridResolveResult.Busy(503))) {
            val api = mockk<PremiumizeApi>()
            coEvery { api.directDownload(any(), any()) } returns answer

            val result = resolver(api).resolve(stream(), season = null, episode = null)

            assertTrue(result == expected)
            coVerify(exactly = 1) { api.directDownload(any(), any()) }
        }
    }

    private fun resolver(api: PremiumizeApi): PremiumizeDirectDebridResolver {
        val dataStore = mockk<DebridSettingsDataStore>()
        every { dataStore.settings } returns flowOf(DebridSettings(enabled = true, premiumizeApiKey = "pm_token"))
        return PremiumizeDirectDebridResolver(dataStore, api, PremiumizeDirectDownloadFileSelector())
    }

    private fun stream(): Stream = Stream(
        name = "Direct Debrid",
        title = "Title",
        description = "Description",
        url = null,
        ytId = null,
        infoHash = null,
        fileIdx = null,
        externalUrl = null,
        behaviorHints = null,
        addonName = DebridProviders.instantName(DebridProviders.PREMIUMIZE_ID),
        addonLogo = null,
        clientResolve = StreamClientResolve(
            type = "debrid",
            infoHash = "abcdef",
            fileIdx = null,
            magnetUri = "magnet:?xt=urn:btih:abcdef",
            sources = null,
            torrentName = "Torrent",
            filename = "right.mkv",
            mediaType = "movie",
            mediaId = "tt1",
            mediaOnlyId = "tt1",
            title = "Title",
            season = null,
            episode = null,
            service = "premiumize",
            serviceIndex = 0,
            serviceExtension = null,
            isCached = true
        )
    )
}
