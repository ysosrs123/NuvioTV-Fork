package com.nuvio.tv.core.player

import com.nuvio.tv.core.debrid.DebridProviders
import com.nuvio.tv.core.streamrules.AutoPlayRules
import com.nuvio.tv.core.streamrules.PickContext
import com.nuvio.tv.core.streamrules.Purpose
import com.nuvio.tv.core.streamrules.StreamChoice
import com.nuvio.tv.core.streamrules.StreamRules
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamClientResolve
import com.nuvio.tv.domain.model.StreamDebridCacheState
import com.nuvio.tv.domain.model.StreamDebridCacheStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BusyHostsTest {
    private var now = 1_000_000L
    private val notes = ArrayList<String>()
    private val hosts = BusyHosts({ now }, { notes += it })

    private fun stream(
        url: String?,
        name: String = "Film 1080p",
        cache: StreamDebridCacheState? = null,
        resolve: StreamClientResolve? = null
    ) = Stream(
        name = name, title = null, description = null, url = url, ytId = null, infoHash = null, fileIdx = null,
        externalUrl = null, behaviorHints = null, addonName = "Addon", addonLogo = null, clientResolve = resolve,
        debridCacheStatus = cache?.let { StreamDebridCacheStatus("torbox", "TorBox", it) }
    )

    private val torbox = StreamClientResolve(
        type = "debrid", infoHash = "abc", fileIdx = 1, magnetUri = null, sources = null, torrentName = null,
        filename = null, mediaType = null, mediaId = null, mediaOnlyId = null, title = null, season = null,
        episode = null, service = DebridProviders.TORBOX_ID, serviceIndex = 0, serviceExtension = null, isCached = true
    )

    private val onBusy = stream("https://cdn.busy.example/a.mkv")
    private val sameHost = stream("https://CDN.busy.example:443/b.mkv?x=1")
    private val elsewhere = stream("https://other.example/c.mkv")

    private fun refuse(host: String = "cdn.busy.example", waitMs: Long? = null) {
        hosts.onAnswer(host, 429, waitMs)
        hosts.onSourceLeft()
    }

    @Test
    fun `a host is busy only once its source was left`() {
        hosts.onAnswer("cdn.busy.example", 429, 120_000L)
        assertFalse(hosts.isBusy(onBusy))
        hosts.onSourceLeft()
        assertTrue(hosts.isBusy(onBusy))
        assertTrue(hosts.isBusy(sameHost))
        assertFalse(hosts.isBusy(elsewhere))
        assertEquals(setOf(onBusy, sameHost), hosts.busyIn(listOf(onBusy, elsewhere, sameHost)).toSet())
        assertEquals(1, notes.size)
    }

    @Test
    fun `a refused extra download on a host that plays does not count`() {
        hosts.onAnswer("cdn.busy.example", 429, null)
        hosts.onAnswer("cdn.busy.example", 206, null)
        hosts.onSourceLeft()
        assertFalse(hosts.isBusy(onBusy))
    }

    @Test
    fun `an old refusal is not why a source was left`() {
        hosts.onAnswer("cdn.busy.example", 429, null)
        now += BusyHosts.RECENT_MS + 1
        hosts.onSourceLeft()
        assertFalse(hosts.isBusy(onBusy))
    }

    @Test
    fun `the wait is the host's own, between a minute and half an hour`() {
        for ((asked, kept) in listOf(null to 60_000L, 5_000L to 60_000L, 300_000L to 300_000L, 86_400_000L to 1_800_000L)) {
            refuse(waitMs = asked)
            now += kept - 1
            assertTrue("$asked", hosts.isBusy(onBusy))
            now += 1
            assertFalse("$asked", hosts.isBusy(onBusy))
        }
    }

    @Test
    fun `a good answer ends it at once`() {
        refuse(waitMs = 600_000L)
        hosts.onAnswer("cdn.busy.example", 206, null)
        assertFalse(hosts.isBusy(onBusy))
    }

    @Test
    fun `a server fault without a wait is not a limit`() {
        hosts.onAnswer("cdn.busy.example", 503, null)
        hosts.onSourceLeft()
        assertFalse(hosts.isBusy(onBusy))
        hosts.onAnswer("cdn.busy.example", 503, 90_000L)
        hosts.onSourceLeft()
        assertTrue(hosts.isBusy(onBusy))
    }

    @Test
    fun `TorBox store servers count as one, for links not made yet too`() {
        refuse("store-12.weur.tb-cdn.io")
        assertTrue(hosts.isBusy(stream("https://store-3.weur.tb-cdn.io/x.mkv")))
        assertTrue(hosts.isBusy(stream(null, resolve = torbox)))
        assertFalse(hosts.isBusy(stream(null, resolve = torbox.copy(service = "premiumize"))))
        assertFalse(hosts.isBusy(elsewhere))
    }

    private fun choose(streams: List<Stream>): Stream? = StreamChoice.choose(
        streams = streams,
        rules = StreamRules.custom(AutoPlayRules(mode = StreamAutoPlayMode.FIRST_STREAM), null),
        purpose = Purpose.AUTO_PLAY,
        context = PickContext(busy = hosts.busyIn(streams))
    )

    @Test
    fun `Arc's pick goes round a busy host and comes back when nothing else is left`() {
        assertSame(onBusy, choose(listOf(onBusy, sameHost, elsewhere)))
        refuse()
        assertSame(elsewhere, choose(listOf(onBusy, sameHost, elsewhere)))
        assertSame(onBusy, choose(listOf(onBusy, sameHost)))
    }

    @Test
    fun `an early match on a busy host is kept for last`() {
        assertSame(onBusy, hosts.early(onBusy).now)
        refuse()
        assertNull(hosts.early(onBusy).now)
        assertSame(onBusy, hosts.early(onBusy).lastResort)
        assertSame(elsewhere, hosts.early(elsewhere).now)
        assertNull(hosts.early(elsewhere).lastResort)
        assertNull(hosts.early(null).now ?: hosts.early(null).lastResort)
    }

    @Test
    fun `free streams are asked first`() {
        val streams = listOf(onBusy, elsewhere)
        assertSame(onBusy, hosts.freeFirst(streams) { it.firstOrNull() })
        refuse()
        assertSame(elsewhere, hosts.freeFirst(streams) { it.firstOrNull() })
        assertSame(onBusy, hosts.freeFirst(streams) { pool -> pool.firstOrNull { it === onBusy } })
    }

    @Test
    fun `a free torrent of the same release does not beat the ready file`() {
        val ready = onBusy.copy(debridCacheStatus = StreamDebridCacheStatus("torbox", "TorBox", StreamDebridCacheState.CACHED))
        val torrent = stream(null).copy(infoHash = "abcdef0123456789abcdef0123456789abcdef01")
        val notCached = stream("https://other.example/d.mkv", cache = StreamDebridCacheState.NOT_CACHED)
        refuse()
        for (other in listOf(torrent, notCached)) {
            assertSame(ready, hosts.freeFirst(listOf(ready, other)) { it.firstOrNull() })
            assertSame(other, hosts.freeFirst(listOf(other)) { it.firstOrNull() })
        }
        assertSame(elsewhere, hosts.freeFirst(listOf(ready, elsewhere, torrent)) { it.firstOrNull() })
    }

    @Test
    fun `it does not start a download to go round a busy host`() {
        val ready = onBusy.copy(debridCacheStatus = StreamDebridCacheStatus("torbox", "TorBox", StreamDebridCacheState.CACHED))
        val notCached = stream("https://other.example/d.mkv", cache = StreamDebridCacheState.NOT_CACHED)
        refuse()
        assertSame(ready, choose(listOf(ready, notCached)))
    }
}
