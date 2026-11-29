package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.usenet.UsenetLiveStats
import com.nuvio.tv.core.usenet.UsenetProviderLive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackUsenetRowsTest {
    private val servers = listOf("nntps://news.first.invalid:563", "nntps://news.second.invalid:563")
    private val names = mapOf(servers[0] to "First")

    private val engineRows = listOf(
        StatsRow("Position", "1:00 / 2:00:00"),
        StatsRow("Add-on", "Built-in Usenet"),
        StatsRow("Provider", "127.0.0.1"),
        StatsRow("Server", "127.0.0.1:8765"),
        StatsRow("File", "film.mkv", marquee = true),
        StatsRow("Buffer", "0.0 s ahead", StatsDot.BAD),
        StatsRow("Back buffer", "0 s kept"),
        StatsRow("Speed", "63.9 Mbit/s"),
        StatsRow("Connections", "1 · single stream"),
        StatsRow("Server latency", "1 ms"),
        StatsRow("Rate limit", "recovered · 2 × 429"),
        StatsRow("Hedge", "1 restarts", StatsDot.WARN),
        StatsRow("Rebuffers", "1 (2.0 s total)", StatsDot.WARN),
        StatsRow("Memory", "Java 76/384 MB · native 296 MB")
    )

    private fun live(
        first: UsenetProviderLive = UsenetProviderLive(0, 9_950, 7_000_000_000, 50, 0, 142.0),
        second: UsenetProviderLive? = UsenetProviderLive(1, 48, 30_000_000, 2, 0, 480.0),
        filled: Long = 48,
        failure: String? = null
    ) = UsenetLiveStats(listOfNotNull(first, second), filled, failure, servers)

    private fun rows(live: UsenetLiveStats?, waiting: Boolean = false, previous: UsenetLiveStats? = null) =
        usenetStatsRows(engineRows, live?.let { UsenetStatsReading("u", it, previous, names) }, waiting)

    @Test fun loopbackRowsGoAndEngineRowsJoinTheirSections() {
        val sections = buildStatsSections(rows(live()))
        val labels = sections.associate { it.group to it.rows.map { row -> row.label } }
        assertEquals(listOf("Add-on", "Provider", "File"), labels[StatsGroup.SOURCE])
        assertEquals(
            listOf("Buffer", "Back buffer", "Speed", "Articles", "First byte", "Rebuffers"),
            labels[StatsGroup.NETWORK]
        )
        assertEquals(listOf("Memory"), labels[StatsGroup.SYSTEM])
    }

    @Test fun theBuiltInStreamShowsNoMoreRowsThanItHides() {
        assertTrue(rows(live()).size <= engineRows.size)
    }

    @Test fun providerNamesTheServersThatAnsweredWithTheirShare() {
        val provider = rows(live()).single { it.label == "Provider" }
        assertEquals("First (99%) · news.second.invalid (96%)", provider.value)
        assertTrue(provider.marquee)

        val single = usenetProviderRow(live(first = UsenetProviderLive(0, 100, 1, 0, 0, null), second = null), names)
        assertEquals("First", single?.value)
        assertFalse(single!!.marquee)
    }

    @Test fun articlesRowCountsMissingAndFilled() {
        val row = usenetArticlesRow(live())
        assertEquals("99.5 % · 52 missing, 48 filled", row.value)
        assertEquals(StatsDot.WARN, row.dot)
        assertEquals(StatsDot.NONE, usenetArticlesRow(live(filled = 52)).dot)
        assertEquals(StatsDot.BAD, usenetArticlesRow(live(failure = "hole-limit")).dot)
        val clean = usenetArticlesRow(live(UsenetProviderLive(0, 200, 1, 0, 0, null), null, filled = 0))
        assertEquals("100.0 % · 0 missing", clean.value)
        assertEquals("Measuring", usenetArticlesRow(UsenetLiveStats(emptyList(), 0, null, servers)).value)
    }

    @Test fun firstByteComesFromTheBusiestProviderAndWarnsWhenSlow() {
        assertEquals(StatsRow("First byte", "142 ms"), usenetFirstByteRow(live()))
        val slow = usenetFirstByteRow(live(first = UsenetProviderLive(0, 10, 9, 0, 0, 300.0)))
        assertEquals(StatsDot.WARN, slow?.dot)
        assertNull(usenetFirstByteRow(live(UsenetProviderLive(0, 10, 9, 0, 0, null), null)))
    }

    @Test fun errorsRowAppearsOnlyWithErrorsAndNamesTheProvider() {
        assertNull(usenetErrorsRow(live(), names))
        val one = usenetErrorsRow(live(second = UsenetProviderLive(1, 48, 30, 2, 3, null)), names)
        assertEquals("3 · news.second.invalid", one?.value)
        assertEquals(StatsDot.WARN, one?.dot)
        val both = usenetErrorsRow(
            live(UsenetProviderLive(0, 10, 9, 0, 2, null), UsenetProviderLive(1, 48, 30, 2, 3, null), failure = "provider"),
            names
        )
        assertEquals("5 · First 2, news.second.invalid 3 · Provider unavailable", both?.value)
        assertEquals(StatsDot.BAD, both?.dot)
        assertEquals(StatsGroup.NETWORK, buildStatsSections(listOf(both!!)).single().group)
    }

    @Test fun bufferRowSaysWhatAWaitIsFor() {
        fun buffer(rows: List<StatsRow>) = rows.single { it.label == "Buffer" }
        assertEquals("0.0 s ahead", buffer(rows(live())).value)
        assertEquals("0.0 s ahead · waiting on the Usenet provider", buffer(rows(live(), waiting = true)).value)
        assertTrue(buffer(rows(live(), waiting = true)).marquee)
        assertEquals(StatsDot.BAD, buffer(rows(live(), waiting = true)).dot)
        val before = live(first = UsenetProviderLive(0, 9_950, 7, 40, 0, null))
        assertEquals("missing articles", usenetWaitReason(live(), before))
        val errors = live(second = UsenetProviderLive(1, 48, 30, 2, 4, null))
        assertEquals("provider errors", usenetWaitReason(errors, live()))
        assertEquals("Too many missing articles", usenetWaitReason(live(failure = "hole-limit"), live()))
        assertEquals("engine-said-so", usenetWaitReason(live(failure = "engine-said-so"), null))
    }

    @Test fun beforeTheFirstReadingOnlyTheLoopbackRowsGo() {
        val early = rows(null, waiting = true)
        assertEquals(
            listOf("Position", "Add-on", "Provider", "File", "Buffer", "Back buffer", "Speed", "Rebuffers", "Memory"),
            early.map { it.label }
        )
        assertEquals("0.0 s ahead · waiting on the Usenet provider", early.single { it.label == "Buffer" }.value)
    }

    @Test fun mpvPanelGetsTheEngineRowsBesidePosition() {
        val sections = buildStatsSections(
            usenetStatsRows(listOf(StatsRow("Position", "1:00")), UsenetStatsReading("u", live(), null, names), false)
        )
        assertEquals(listOf("Position", "Provider", "Articles", "First byte"), sections.flatMap { it.rows }.map { it.label })
    }

    @Test fun compactKeepsArticlesOnly() {
        val compact = visibleStatsSections(buildStatsSections(rows(live(), waiting = true)), compact = true)
        assertEquals(listOf("Position", "Buffer", "Speed", "Articles"), compact.flatMap { it.rows }.map { it.label })
    }
}
