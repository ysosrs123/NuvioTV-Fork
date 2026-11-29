package com.nuvio.tv.core.usenet

import com.nuvio.tv.data.repository.PlaybackReportLog
import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsenetReportLinesTest {
    private val secrets = listOf(
        "news.example-provider.com", "fill.example.net", "563", "alice", "s3cretPass", "bob", "hunter2",
        "indexer.example.org", "abcdef0123456789abcdef0123456789", "nzb", "https://", "nntps://"
    )

    private val config = UsenetSourceConfiguration(
        enabled = true,
        providers = listOf(
            UsenetProvider(id = "p1", name = "Main news", host = "news.example-provider.com", port = 563, tls = true,
                username = "alice", password = "s3cretPass", connections = 30, priority = 1),
            UsenetProvider(id = "p2", name = "Old one", host = "old.example.com", enabled = false, priority = 1),
            UsenetProvider(id = "p3", name = "Block", host = "fill.example.net", port = 119, tls = false,
                username = "bob", password = "hunter2", connections = 8, priority = 3)
        ),
        indexers = listOf(
            UsenetIndexer(id = "i1", name = "Geek", apiUrl = "https://indexer.example.org",
                apiKey = "abcdef0123456789abcdef0123456789"),
            UsenetIndexer(id = "i2", name = "Slow", apiUrl = "https://indexer.example.org/two", apiKey = "k2"),
            UsenetIndexer(id = "i3", name = "Off", apiUrl = "https://off.example.org", apiKey = "k3", enabled = false)
        )
    )

    private fun assertNoSecrets(text: String) {
        val lower = text.lowercase()
        for (secret in secrets) assertFalse("'$secret' in: $text", secret.lowercase() in lower)
        assertFalse(text, "Main news" in text || "Geek" in text)
    }

    @Test fun `stderr markers are counted and no stderr text is kept`() {
        val stderr = """
            2026/11/27 connecting to news.example-provider.com:563 as alice password s3cretPass
            fatal error: runtime: out of memory
            runtime: out of memory: cannot allocate 4194304-byte block
            panic: nntp: auth failed for bob
            [signal SIGSEGV: segmentation violation code=0x1 addr=0x0 pc=0x1]
            goroutine 1 [running]:
            no newline at the end panic:""".trimIndent()
        val marks = EngineStderrMarks()
        UsenetSidecar.drainQuietly(ByteArrayInputStream(stderr.toByteArray()), marks)
        val text = marks.text()
        assertEquals("panic:2,fatal_error:1,out_of_memory:2,runtime_oom:2,signal:1", text)
        assertNoSecrets(text)
    }

    @Test fun `a long stderr line is cut without losing the next one`() {
        val marks = EngineStderrMarks()
        val input = "x".repeat(10_000) + " panic: late\npanic: early\n"
        UsenetSidecar.drainQuietly(ByteArrayInputStream(input.toByteArray()), marks)
        assertEquals("panic:1,fatal_error:0,out_of_memory:0,runtime_oom:0,signal:0", marks.text())
    }

    @Test fun `engine exit line has code, run time, profile and counts`() {
        val exit = EngineExit(code = 2, ranMs = 754_900, profile = "low-memory", playing = true, session = false,
            stderrMarks = "panic:1,fatal_error:0,out_of_memory:0,runtime_oom:0,signal:1")
        assertEquals(
            "code=2 ran=754s profile=low-memory memoryMiB=96 playing=yes session=no starts=3 unexpected=1 " +
                "stderr=panic:1,fatal_error:0,out_of_memory:0,runtime_oom:0,signal:1",
            UsenetEngineRuns.exitText(exit, starts = 3, unexpected = 1)
        )
        assertNull(UsenetEngineRuns.heartbeatLine(0, 0, null))
        assertEquals("Usenet engine: starts 2, unexpected exits 0", UsenetEngineRuns.heartbeatLine(2, 0, null))
        assertTrue(UsenetEngineRuns.heartbeatLine(3, 1, exit)!!.contains("; last code=2 "))
    }

    @Test fun `engine memory follows the profile`() {
        assertEquals(96, engineMemoryMiB("low-memory"))
        assertEquals(144, engineMemoryMiB("balanced"))
        assertEquals(224, engineMemoryMiB("throughput"))
    }

    @Test fun `live line names providers by place and never by server`() {
        val stats = UsenetLiveStats(
            providers = listOf(
                UsenetProviderLive(server = 1, articles = 90, bytes = 100, missing = 10, errors = 2, ttfbMs = 140.6),
                UsenetProviderLive(server = 0, articles = 995, bytes = 9000, missing = 5, errors = 0, ttfbMs = 85.2),
                UsenetProviderLive(server = -1, articles = 0, bytes = 0, missing = 0, errors = 0, ttfbMs = null)
            ),
            filledArticles = 12,
            failure = "hole-limit",
            servers = listOf("nntps://alice:s3cretPass@news.example-provider.com:563/30", "nntp://bob:hunter2@fill.example.net:119/8")
        )
        val line = UsenetLiveLines.line("failure", stats, "missing-article")
        assertEquals(
            "USENET_LIVE at=failure player_failure=missing-article engine_failure=hole-limit filled=12 providers=[" +
                "provider ? - missing 0 errors 0 ttfb -; " +
                "provider 1 99.5% missing 5 errors 0 ttfb 85 ms; provider 2 90.0% missing 10 errors 2 ttfb 141 ms]",
            line
        )
        assertNoSecrets(line)
    }

    @Test fun `an engine failure that is not a plain kind is not repeated`() {
        assertEquals("-", UsenetLiveLines.kind(null))
        assertEquals("-", UsenetLiveLines.kind(" "))
        assertEquals("provider-quota", UsenetLiveLines.kind("provider-quota"))
        assertEquals("other", UsenetLiveLines.kind("dial tcp news.example-provider.com:563: refused"))
        val stats = UsenetLiveStats(emptyList(), 0, "auth failed for alice@news.example-provider.com")
        assertNoSecrets(UsenetLiveLines.text(stats, null))
    }

    @Test fun `setup text has counts, kinds and states only`() {
        val now = 10_000_000L
        val statuses = mapOf(
            "i1" to IndexerStatus(),
            "i2" to IndexerStatus(pausedUntil = now + 60_000)
        )
        val text = UsenetSetupText.text(config, "balanced", { statuses[it.id] ?: IndexerStatus() },
            ProviderTestRecord("p3", ProviderTestResult.AUTH, now - 5 * 60_000), now)
        assertEquals(
            "on, profile balanced 144 MiB; 2 providers (1 off): provider 1 30 conn TLS main, provider 2 8 conn plain fill; " +
                "last test provider 2 auth 5 min ago; 2 indexers (1 off): indexer 1 ok, indexer 2 rate-limited",
            text
        )
        assertNoSecrets(text)
    }

    @Test fun `setup text without a test or providers`() {
        val text = UsenetSetupText.text(UsenetSourceConfiguration(enabled = true), "throughput", { IndexerStatus() }, null, 0)
        assertEquals("on, profile throughput 224 MiB; 0 providers; 0 indexers", text)
        val removed = UsenetSetupText.text(config, "balanced", { IndexerStatus() },
            ProviderTestRecord("gone", ProviderTestResult.SUCCESS, 0), 0)
        assertTrue(removed, "last test a provider not in use success 0 min ago" in removed)
    }

    @Test fun `indexer states`() {
        assertEquals("ok", UsenetSetupText.indexerState(IndexerStatus(), 0))
        assertEquals("rate-limited", UsenetSetupText.indexerState(IndexerStatus(pausedUntil = 10), 5))
        assertEquals("ok", UsenetSetupText.indexerState(IndexerStatus(pausedUntil = 10), 20))
        assertEquals("login-failing", UsenetSetupText.indexerState(IndexerStatus(problem = IndexerProblem.AUTH), 0))
        assertEquals("unreachable", UsenetSetupText.indexerState(IndexerStatus(problem = IndexerProblem.UNREACHABLE), 0))
        assertEquals("failing", UsenetSetupText.indexerState(IndexerStatus(problem = IndexerProblem.RESPONSE), 0))
    }

    @Test fun `an engine that never started stops in engine start`() {
        val result = UsenetPrepareSteps.open(mapOf("resolve_lock_acquired" to 1, "sidecar_starting" to 3), 15_010,
            searchMs = 2_400, kind = null, providersReported = false)
        assertEquals(
            "USENET_PREPARE outcome=failed scope=ENGINE step=engine_start steps=[search 2400, engine_start 15007]",
            UsenetPrepareSteps.line(UsenetPreparationException.Scope.ENGINE, result)
        )
    }

    @Test fun `a refused open without provider numbers stopped at the NZB`() {
        val marks = mapOf("sidecar_reused" to 0L, "engine_ready" to 1L, "session_request" to 2L)
        val result = UsenetPrepareSteps.open(marks, 1_202, null, kind = null, providersReported = false)
        assertEquals(
            "USENET_PREPARE outcome=failed scope=SOURCE step=nzb_fetch steps=[engine_start 0, nzb_fetch+open_stream 1200] prefetch=yes",
            UsenetPrepareSteps.line(UsenetPreparationException.Scope.SOURCE, result, prefetch = true)
        )
    }

    @Test fun `a refused open with an article verdict stopped opening the stream`() {
        val marks = mapOf("sidecar_starting" to 0L, "sidecar_spawned" to 5L, "sidecar_ready" to 300L, "session_request" to 310L)
        val missing = UsenetPrepareSteps.open(marks, 4_310, null, kind = "missing-article", providersReported = false)
        assertEquals("open_stream", missing.step)
        assertEquals(listOf("engine_start" to 300L, "nzb_fetch+open_stream" to 4_000L), missing.steps)
        assertEquals("open_stream", UsenetPrepareSteps.open(marks, 4_310, null, kind = "busy", providersReported = true).step)
    }

    @Test fun `a player failure before the first frame splits the NZB from the open when the engine said`() {
        val marks = mapOf("sidecar_reused" to 0L, "session_request" to 10L, "session_response" to 1_010L, "resolved" to 1_020L)
        val result = UsenetPrepareSteps.firstBytes(marks, mapOf("nzb_cache_bound" to 600L), 9_020, searchMs = 3_000)
        assertEquals(
            "USENET_PREPARE outcome=failed scope=PROVIDER step=first_bytes steps=[search 3000, engine_start 0, nzb_fetch 600, " +
                "open_stream 400, first_bytes 8000]",
            UsenetPrepareSteps.line(UsenetPrepareSteps.playerScope("provider-quota"), result)
        )
        val unsplit = UsenetPrepareSteps.firstBytes(marks, emptyMap(), 2_020, null)
        assertEquals(listOf("engine_start" to 0L, "nzb_fetch+open_stream" to 1_000L, "first_bytes" to 1_000L), unsplit.steps)
    }

    @Test fun `player failure scopes`() {
        assertEquals(UsenetPreparationException.Scope.ENGINE, UsenetPrepareSteps.playerScope(null))
        assertEquals(UsenetPreparationException.Scope.PROVIDER, UsenetPrepareSteps.playerScope("provider-authentication"))
        assertEquals(UsenetPreparationException.Scope.SOURCE, UsenetPrepareSteps.playerScope("hole-limit"))
    }

    @Test fun `a search is only counted for a while`() {
        UsenetPrepareSteps.noteSearch(2_000, nowMs = 1_000_000)
        assertEquals(2_000L, UsenetPrepareSteps.recentSearchMs(nowMs = 1_000_500))
        assertNull(UsenetPrepareSteps.recentSearchMs(nowMs = 1_000_000 + 31L * 60 * 1000))
    }

    @Test fun `report log keeps the Usenet lines and not the release line`() {
        val kept = PlaybackReportLog.keep(
            listOf(
                "11-27 20:15:01.100 I/UsenetReport( 4321): USENET_PREPARE outcome=failed scope=SOURCE step=nzb_fetch steps=[nzb_fetch+open_stream 1200]",
                "11-27 20:15:01.200 I/UsenetReport( 4321): USENET_LIVE at=failure player_failure=- engine_failure=- filled=0 providers=[]",
                "11-27 20:15:01.300 I/UsenetReport( 4321): USENET_ENGINE_EXIT code=2 ran=10s profile=balanced",
                "11-27 20:15:01.400 I/UsenetPrepare( 4321): open failed source=\"Usenet\" release=\"Some.Film.2024.2160p\" kind=-"
            )
        )
        assertEquals(3, kept.size)
        assertTrue(kept.none { "Some.Film" in it })
    }
}
