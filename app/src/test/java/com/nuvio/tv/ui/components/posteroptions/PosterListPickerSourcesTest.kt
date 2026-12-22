package com.nuvio.tv.ui.components.posteroptions

import com.nuvio.tv.core.tracking.TrackingListStatus
import com.nuvio.tv.core.tracking.TrackingProviderId
import com.nuvio.tv.core.tracking.localLibraryMembership
import com.nuvio.tv.core.tracking.localLibraryStatusTabs
import com.nuvio.tv.domain.model.LibraryListTab
import org.junit.Assert.assertEquals
import org.junit.Test

class PosterListPickerSourcesTest {
    private val traktWatchlist = LibraryListTab("watchlist", "Watchlist", LibraryListTab.Type.WATCHLIST, trackingProviderId = "trakt")
    private val traktSciFi = LibraryListTab("trakt:list:1", "Sci-fi night", LibraryListTab.Type.PERSONAL, trackingProviderId = "trakt")
    private val simklPlan = LibraryListTab("simkl:status:plantowatch", "plantowatch", LibraryListTab.Type.STATUS, trackingProviderId = "simkl")
    private val mdbWatchlist = LibraryListTab("mdblist:watchlist", "Watchlist", LibraryListTab.Type.WATCHLIST, trackingProviderId = "mdblist")
    private val weTrakr = LibraryListTab("wetrakr:status:watching", "watching", LibraryListTab.Type.STATUS, trackingProviderId = "wetrakr")

    private val mixed = listOf(mdbWatchlist, traktWatchlist, simklPlan) + localLibraryStatusTabs + listOf(traktSciFi, weTrakr)

    private fun ids(sources: List<ListPickerSource>) = sources.map { it.providerId }

    @Test
    fun `lists are grouped by service and keep their order inside it`() {
        val sources = listPickerSources(mixed, preferredSourceId = null)
        assertEquals(localLibraryStatusTabs, sources.first { it.providerId == null }.tabs)
        assertEquals(listOf(traktWatchlist, traktSciFi), sources.first { it.providerId == TrackingProviderId.TRAKT }.tabs)
        assertEquals(mixed.size, sources.sumOf { it.tabs.size })
    }

    @Test
    fun `the Arc library leads when it is the library source, the rest in the usual order`() {
        assertEquals(
            listOf(null, TrackingProviderId.TRAKT, TrackingProviderId.SIMKL, TrackingProviderId.MDBLIST, TrackingProviderId.WETRAKR),
            ids(listPickerSources(mixed, preferredSourceId = null))
        )
    }

    @Test
    fun `the library source comes first, the rest keep the usual order`() {
        assertEquals(
            listOf(TrackingProviderId.SIMKL, null, TrackingProviderId.TRAKT, TrackingProviderId.MDBLIST, TrackingProviderId.WETRAKR),
            ids(listPickerSources(mixed, preferredSourceId = "simkl"))
        )
        assertEquals(TrackingProviderId.TRAKT, listPickerSources(mixed, preferredSourceId = "TRAKT").first().providerId)
    }

    @Test
    fun `a library source with no lists here leaves the usual order`() {
        val tabs = localLibraryStatusTabs + traktWatchlist
        assertEquals(listOf(null, TrackingProviderId.TRAKT), ids(listPickerSources(tabs, preferredSourceId = "mdblist")))
    }

    @Test
    fun `one service stays a single group`() {
        assertEquals(1, listPickerSources(localLibraryStatusTabs, preferredSourceId = "trakt").size)
        assertEquals(listOf(TrackingProviderId.TRAKT), ids(listPickerSources(listOf(traktWatchlist, traktSciFi), null)))
        assertEquals(emptyList<ListPickerSource>(), listPickerSources(emptyList(), null))
    }

    @Test
    fun `the second line names the lists holding the title`() {
        val trakt = listPickerSources(mixed, null).first { it.providerId == TrackingProviderId.TRAKT }
        val membership = mapOf(traktWatchlist.key to true, traktSciFi.key to true, simklPlan.key to true)
        assertEquals("Watchlist, Sci-fi night", listPickerSourceSecondLine(trakt, membership, { it.title }, { "$it lists" }))
        assertEquals(2, trakt.heldTabs(membership).size)
    }

    @Test
    fun `the second line counts the lists when none holds the title`() {
        val sources = listPickerSources(mixed, null)
        val trakt = sources.first { it.providerId == TrackingProviderId.TRAKT }
        val membership = mapOf(traktWatchlist.key to false, simklPlan.key to true)
        assertEquals("2 lists", listPickerSourceSecondLine(trakt, membership, { it.title }, { "$it lists" }))
        val local = sources.first { it.providerId == null }
        assertEquals(
            TrackingListStatus.PLAN_TO_WATCH.wireValue,
            listPickerSourceSecondLine(local, localLibraryMembership(TrackingListStatus.PLAN_TO_WATCH), { it.title }, { "$it lists" })
        )
        assertEquals("5 lists", listPickerSourceSecondLine(local, emptyMap(), { it.title }, { "$it lists" }))
    }

    @Test
    fun `each service has its own key`() {
        val keys = listPickerSources(mixed, null).map { it.key }
        assertEquals(keys.distinct(), keys)
        assertEquals("trakt", listPickerSources(listOf(traktWatchlist), null).single().key)
    }
}
