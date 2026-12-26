package com.nuvio.tv.ui.screens.home

import androidx.lifecycle.viewModelScope
import com.nuvio.tv.domain.model.TmdbSettings
import com.nuvio.tv.data.trailer.TrailerPlaybackSource
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*

import java.util.concurrent.atomic.AtomicBoolean
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.ContinueWatchingSortMode

@OptIn(ExperimentalCoroutinesApi::class)
class HomeContinueWatchingOwnershipTest {
    private val created=mutableListOf<HomeViewModel>()
    private val activeProfileFlow=MutableStateFlow(1)
    private val progress=MutableStateFlow<List<WatchProgress>>(emptyList())
    private val subscriptions=mutableListOf<Int>()
    private val stopped=mutableListOf<Int>()
    private val progressSourceFlow=MutableStateFlow(com.nuvio.tv.data.local.WatchProgressSource.TRAKT)
    @Before fun setup() = Dispatchers.setMain(StandardTestDispatcher())
    @After fun cleanup() {
        created.forEach { it.viewModelScope.cancel() }
        Dispatchers.resetMain()
    }
    private suspend fun TestScope.waitFor(condition: () -> Boolean) {
        repeat(200) {
            runCurrent()
            if(condition()) return
            withContext(Dispatchers.Default) { delay(10) }
        }
        assertTrue("Timed out waiting for actual IO child",condition())
    }
    @Test fun `inactive Home does not subscribe to Continue Watching sources`() = runTest {
        val vm=newViewModel()
        vm.setTrailerPreviewActive(false)
        vm.loadContinueWatchingPipeline()
        runCurrent()
        assertTrue(subscriptions.isEmpty())
    }
    @Test fun `leaving Home cancels its actual progress collection and return resubscribes`() = runTest {
        val vm=newViewModel()
        vm.loadContinueWatchingPipeline();runCurrent()
        assertEquals(listOf(1),subscriptions)
        val visible=WatchProgress("done","movie","done",null,null,null,"done",null,null,null,10,100,1)
        vm._uiState.update { it.copy(continueWatchingItems=listOf(ContinueWatchingItem.InProgress(visible))) }
        vm.setTrailerPreviewActive(false);runCurrent()
        assertEquals(listOf(1),stopped)
        progress.value=listOf(WatchProgress("done","movie","done",null,null,null,"done",null,null,null,90,100,1))
        advanceTimeBy(600);runCurrent()
        assertEquals(listOf(1),subscriptions)
        assertEquals(visible,(vm.uiState.value.continueWatchingItems.single() as ContinueWatchingItem.InProgress).progress)
        vm.setTrailerPreviewActive(true);runCurrent()
        assertEquals(listOf(1,1),subscriptions)
        advanceTimeBy(600)
        waitFor { vm._initialCwResolved.value }
        assertTrue(vm.uiState.value.continueWatchingItems.isEmpty())
        assertEquals(90L,progress.value.single().position)
        coVerify(exactly=0) { vm.watchProgressRepository.saveProgressBatch(any(),syncRemote=any()) }
    }
    @Test fun `rapid leave and return still retires the previous collection`() = runTest {
        val vm=newViewModel()
        vm.loadContinueWatchingPipeline();runCurrent()
        vm.setTrailerPreviewActive(false)
        vm.setTrailerPreviewActive(true)
        runCurrent()
        assertEquals(listOf(1),stopped)
        waitFor { subscriptions.size==2 }
        assertEquals(listOf(1,1),subscriptions)
    }
    @Test fun `profile switch during debounce cancels the old source before starting the next`() = runTest {
        val vm=newViewModel()
        vm.loadContinueWatchingPipeline();runCurrent()
        advanceTimeBy(100)
        activeProfileFlow.value=2;runCurrent()
        assertEquals(listOf(1),stopped)
        assertEquals(listOf(1,2),subscriptions)
        coVerify(exactly=0) { vm.cwEnrichmentCache.getNextUpSnapshot() }
    }
    @Test fun `leaving Home cancels already admitted badge work`() = runTest {
        val vm=newViewModel()
        val started=AtomicBoolean(false);val cancelled=AtomicBoolean(false)
        coEvery { vm.watchProgressRepository.getWatchedShowEpisodes() } coAnswers {
            started.set(true)
            try { awaitCancellation() } finally { cancelled.set(true) }
        }
        vm.loadContinueWatchingPipeline();runCurrent();advanceTimeBy(600)
        waitFor { started.get() }
        vm.setTrailerPreviewActive(false);runCurrent()
        waitFor { cancelled.get() }
        assertEquals(listOf(1),stopped)
    }

    @Test fun `profile change rejects a delayed old-profile snapshot restore`() = runTest {
        val vm=newViewModel()
        val admitted=CompletableDeferred<Unit>();val finish=CompletableDeferred<Unit>()
        val old=com.nuvio.tv.data.local.CachedInProgressItem("old","movie","old",null,null,null,"old",null,null,null,10,100,1,10f)
        coEvery { vm.cwEnrichmentCache.getInProgressSnapshot(1) } coAnswers {
            admitted.complete(Unit)
            withContext(NonCancellable) { finish.await() }
            listOf(old)
        }
        vm.loadContinueWatchingPipeline();runCurrent()
        waitFor { admitted.isCompleted }
        val current=WatchProgress("current","movie","current",null,null,null,"current",null,null,null,10,100,1)
        progress.value=listOf(current)
        activeProfileFlow.value=2;runCurrent()
        vm._uiState.update { it.copy(continueWatchingItems=listOf(ContinueWatchingItem.InProgress(current))) }
        finish.complete(Unit)
        waitFor { subscriptions.contains(2) }
        assertEquals(current,(vm.uiState.value.continueWatchingItems.single() as ContinueWatchingItem.InProgress).progress)
    }

    @Test fun `a restore leaves a list that is already on screen alone`() = runTest {
        val vm=newViewModel()
        val shown=WatchProgress("shown","movie","shown",null,null,null,"shown",null,null,null,10,100,1)
        vm._uiState.update { it.copy(continueWatchingItems=listOf(ContinueWatchingItem.InProgress(shown))) }
        val saved=com.nuvio.tv.data.local.CachedInProgressItem("saved","movie","saved",null,null,null,"saved",null,null,null,10,100,1,10f)
        coEvery { vm.cwEnrichmentCache.getInProgressSnapshot(1) } returns listOf(saved)
        vm.restoreContinueWatchingSnapshot(1,vm.cwHomeOwner.value,0)
        assertEquals(shown,(vm._uiState.value.continueWatchingItems.single() as ContinueWatchingItem.InProgress).progress)
        coVerify(exactly=0) { vm.cwEnrichmentCache.getInProgressSnapshot(any()) }
    }

    @Test fun `a restored in-progress card keeps its content language`() = runTest {
        val vm=newViewModel()
        val saved=com.nuvio.tv.data.local.CachedInProgressItem("film","movie","film",null,null,null,"film",null,null,null,10,100,1,10f,contentLanguage="ja")
        coEvery { vm.cwEnrichmentCache.getInProgressSnapshot(1) } returns listOf(saved)
        vm.restoreContinueWatchingSnapshot(1,vm.cwHomeOwner.value,0)
        assertEquals("ja",(vm._uiState.value.continueWatchingItems.single() as ContinueWatchingItem.InProgress).contentLanguage)
    }

    @Test fun `a restored card for an unaired episode stays out while unaired episodes are hidden`() = runTest {
        val vm=newViewModel()
        val ahead=com.nuvio.tv.cachedNextUp("ahead",hasAired=false).copy(released="2099-01-01T01:00:00Z")
        val aired=com.nuvio.tv.cachedNextUp("aired").copy(released="2020-01-01")
        coEvery { vm.cwEnrichmentCache.getInProgressSnapshot(1) } returns emptyList()
        coEvery { vm.cwEnrichmentCache.getNextUpSnapshot(1) } returns listOf(ahead,aired)
        vm.restoreContinueWatchingSnapshot(1,vm.cwHomeOwner.value,0)
        assertEquals(listOf("aired"),vm._uiState.value.continueWatchingItems.map { it.contentId() })
        assertTrue(vm._uiState.value.upcomingItems.isEmpty())
    }

    @Test fun `a hidden release refreshes the row once and stops when its show is gone`() = runTest {
        val vm=newViewModel()
        val before=vm.cwPipelineRefreshTrigger.value
        vm.observeContinueWatchingReleases();runCurrent()
        vm.cwNoNextUpSeeds.value=mapOf("show" to System.currentTimeMillis()+60_000L)
        advanceTimeBy(62_000L);runCurrent()
        assertEquals(before+1,vm.cwPipelineRefreshTrigger.value)
        vm.cwNoNextUpSeeds.value=emptyMap();runCurrent()
        advanceTimeBy(62_000L);runCurrent()
        assertEquals(before+1,vm.cwPipelineRefreshTrigger.value)
    }

    @Test fun `a show due at airtime is looked up again under its add-on numbering`() = runTest {
        val vm=newViewModel()
        val id="tt1234567"
        val seed=com.nuvio.tv.testWatchProgress(id,"series",season=1,episode=3,progressPercent=100f)
        val renumbered=seed.copy(episode=1)
        val renumberedKey=buildNextUpSeedCacheKey(renumbered,false)
        every { vm.watchProgressRepository.observeNextUpSeeds() } returns flowOf(listOf(seed))
        every { vm.watchProgressRepository.shouldUseAsNextUpSeed(any(),any()) } returns true
        coEvery { vm.watchProgressRepository.prepareNextUpSeed(seed) } returns renumbered
        coEvery { vm.episodeShuffleStore.mixPlayed(any()) } returns emptySet()
        coEvery { vm.cwEnrichmentCache.getInProgressSnapshot(1) } returns emptyList()
        coEvery { vm.cwEnrichmentCache.getNextUpSnapshot(1) } returns emptyList()
        coEvery { vm.cwEnrichmentCache.getNoNextUpSeeds(1) } returns mapOf(buildNextUpSeedCacheKey(seed,false) to 1L)
        val videos=(1..2).map { CwVideoSummary("$id:1:$it","Ep $it","2020-01-0$it",null,1,it,null) }
        vm.cwMetaCache["series:$id"]=CwMetaSummary(id,"Show",null,null,null,null,emptyList(),null,null,null,null,videos)
        vm.cwMetaRefreshAtMs["series:$id"]=Long.MAX_VALUE
        vm.cwNextUpResolutionCache[renumberedKey]=null
        vm.cwNextUpNegativeCacheTimestamps[renumberedKey]=android.os.SystemClock.elapsedRealtime()
        vm.loadContinueWatchingPipeline();runCurrent();advanceTimeBy(600)
        waitFor { vm.cwNextUpResolutionCache[renumberedKey]!=null }
        assertEquals(2,vm.cwNextUpResolutionCache[renumberedKey]?.episode)
    }

    @Test fun `leaving Home cancels already admitted rich metadata lookup`() = runTest {
        val vm=newViewModel()
        vm.currentTmdbSettings=TmdbSettings(enabled=true,enrichContinueWatching=true)
        coEvery { vm.tmdbService.ensureTmdbId(any(),any(),any()) } returns null
        progress.value=listOf(WatchProgress("movie","movie","movie",null,null,null,"movie",null,null,null,10,100,1))
        val started=AtomicBoolean(false);val cancelled=AtomicBoolean(false)
        coEvery { vm.metaRepository.getMetaFromAllAddons(any(),any(),any()) } returns flow {
            started.set(true)
            try { awaitCancellation() } finally { cancelled.set(true) }
        }
        vm.loadContinueWatchingPipeline();runCurrent();advanceTimeBy(600)
        waitFor { vm._initialCwResolved.value }
        assertTrue("Progress row must render before rich lookup",vm.uiState.value.continueWatchingItems.isNotEmpty())
        waitFor { started.get() }
        vm.setTrailerPreviewActive(false);runCurrent()
        waitFor { cancelled.get() }
        assertEquals(listOf(1),stopped)
        assertTrue(vm.uiState.value.continueWatchingItems.isNotEmpty())
    }
    @Test fun `return consumes provider completion at its existing SIMKL threshold`() = runTest {
        val vm=newViewModel()
        coEvery { vm.watchProgressRepository.hasActiveTrackingProgressProvider() } returns true
        vm.setTrailerPreviewActive(false)
        vm.loadContinueWatchingPipeline();runCurrent()
        progress.value=listOf(WatchProgress("done","movie","done",null,null,null,"done",null,null,null,1,100,1,progressPercent=80f,source=WatchProgress.SOURCE_SIMKL_PLAYBACK))
        assertTrue(subscriptions.isEmpty())
        vm.setTrailerPreviewActive(true);runCurrent();advanceTimeBy(600)
        waitFor { vm._initialCwResolved.value }
        assertTrue(vm.uiState.value.continueWatchingItems.isEmpty())
        assertEquals(80f,progress.value.single().progressPercent)
        coVerify(exactly=0) { vm.watchProgressRepository.saveProgressBatch(any(),syncRemote=any()) }
        coVerify(exactly=0) { vm.watchProgressRepository.saveProgressBatch(any(),any(),any()) }
    }
    private suspend fun TestScope.withActualCache(block: suspend (com.nuvio.tv.data.local.ContinueWatchingEnrichmentCache) -> Unit) {
        val dir=java.nio.file.Files.createTempDirectory("cw-source-boundary-").toFile()
        assertEquals(java.io.File(System.getProperty("java.io.tmpdir")).canonicalFile,dir.parentFile.canonicalFile)
        val context=mockk<android.content.Context> { every { filesDir } returns dir }
        val manager=mockk<com.nuvio.tv.core.profile.ProfileManager> { every { activeProfileId } returns activeProfileFlow }
        try { block(com.nuvio.tv.data.local.ContinueWatchingEnrichmentCache(context,manager)) }
        finally { created.forEach { it.viewModelScope.cancel() };dir.deleteRecursively() }
    }
    private fun observeActualSource(vm: HomeViewModel) {
        HomeViewModel::class.java.getDeclaredMethod("observeProgressSourceChanges").apply { isAccessible=true }.invoke(vm)
    }
    @Test fun `actual source transition rejects snapshots produced under the previous source epoch`() = runTest {
        withActualCache { cache ->
            val old=com.nuvio.tv.data.local.CachedInProgressItem("old","movie","old",null,null,null,"old",null,null,null,10,100,1,10f)
            val next=com.nuvio.tv.data.local.CachedNextUpItem("old","series","old",null,null,null,"old:1:2",1,2,null,thumbnail=null,lastWatched=1,sortTimestamp=1)
            cache.saveInProgressSnapshot(listOf(old),force=true,profileId=1)
            cache.saveNextUpSnapshot(listOf(next),force=true,profileId=1)
            val oldClear=cache.cacheCleared.value;val written=cache.snapshotVersion.value
            val vm=newViewModel(cache);vm.setTrailerPreviewActive(false)
            observeActualSource(vm);runCurrent()
            progressSourceFlow.value=com.nuvio.tv.data.local.WatchProgressSource.NUVIO_SYNC;runCurrent()
            waitFor { cache.cacheCleared.value!=oldClear || cache.snapshotVersion.value>=written+2 }
            cache.saveInProgressSnapshot(listOf(old),force=true,profileId=1,expectedClearVersion=oldClear)
            cache.saveNextUpSnapshot(listOf(next),force=true,profileId=1,expectedClearVersion=oldClear)
            assertTrue("Old source must not repopulate the cleared progress snapshot",cache.getInProgressSnapshot(1).isEmpty())
            assertTrue("Old source must not repopulate the cleared next-up snapshot",cache.getNextUpSnapshot(1).isEmpty())
            assertTrue(cache.cacheCleared.value>oldClear)
        }
    }
    @Test fun `profile switch with a different source preserves both profiles snapshots`() = runTest {
        withActualCache { cache ->
            val one=com.nuvio.tv.data.local.CachedInProgressItem("one","movie","one",null,null,null,"one",null,null,null,10,100,1,10f)
            val two=one.copy(contentId="two",name="two",videoId="two")
            cache.saveInProgressSnapshot(listOf(one),force=true,profileId=1)
            cache.saveInProgressSnapshot(listOf(two),force=true,profileId=2)
            val vm=newViewModel(cache);vm.setTrailerPreviewActive(false)
            observeActualSource(vm);runCurrent()
            activeProfileFlow.value=2
            progressSourceFlow.value=com.nuvio.tv.data.local.WatchProgressSource.NUVIO_SYNC;runCurrent()
            assertEquals(listOf(one),cache.getInProgressSnapshot(1))
            assertEquals(listOf(two),cache.getInProgressSnapshot(2))
            assertEquals(0,cache.cacheCleared.value)
        }
    }

    private fun newViewModel(cacheOverride: com.nuvio.tv.data.local.ContinueWatchingEnrichmentCache? = null): HomeViewModel {
        val profileManager = mockk<com.nuvio.tv.core.profile.ProfileManager>(relaxed = true) {
            every { activeProfileReady } returns MutableStateFlow(false)
            every { activeProfileId } returns activeProfileFlow
        }
        val cwEnrichmentCache = cacheOverride ?: 
            mockk<com.nuvio.tv.data.local.ContinueWatchingEnrichmentCache>(relaxed = true) {
                every { cacheCleared } returns MutableStateFlow(0)
            }
        val watchProgressRepository =
            mockk<com.nuvio.tv.domain.repository.WatchProgressRepository>(relaxed = true) {
                every { progressProviderResolved } returns kotlinx.coroutines.flow.MutableStateFlow(true)
                every { getAllEpisodeProgress(any()) } returns flowOf(emptyMap())
                every { allProgress } returns flow {
                    val id=activeProfileFlow.value
                    subscriptions += id
                    try { emitAll(progress) } finally { stopped += id }
                }
                every { observeNextUpSeeds() } returns flowOf(emptyList())
                every { observeRemoteProgressLoaded() } returns flowOf(true)
                every { watchedItems } returns flowOf(emptyList())
                every { hasActiveTrackingProgressProvider() } returns false
                every { activeProviderContinueWatchingCutoffEpochMs(any(),any()) } returns null
            }
        val viewModel = HomeViewModel(
            appContext = mockk(relaxed = true),
            addonRepository = mockk(relaxed = true),
            startupSyncService = mockk(relaxed = true),
            catalogRepository = mockk(relaxed = true),
            watchProgressRepository = watchProgressRepository,
            libraryRepository = mockk(relaxed = true),
            episodeShuffleStore = mockk(relaxed = true) {
                every { profiles } returns flowOf(com.nuvio.tv.data.local.EpisodeShuffleProfile(1))
            },
            episodeShuffle = com.nuvio.tv.domain.model.EpisodeShuffle(),
            metaRepository = mockk(relaxed = true) {
                every { getMetaFromAllAddons(any(),any(),any()) } returns flowOf(com.nuvio.tv.core.network.NetworkResult.Error("fixture",404))
            },
            collectionsDataStore = mockk(relaxed = true),
            layoutPreferenceDataStore = mockk(relaxed = true) {
                every { showUnairedNextUp } returns MutableStateFlow(false)
                every { nextUpFromFurthestEpisode } returns MutableStateFlow(false)
                every { continueWatchingSortMode } returns flowOf(ContinueWatchingSortMode.DEFAULT)
                every { detailImdbRatingsVisibility } returns flowOf(com.nuvio.tv.domain.model.DetailImdbRatingsVisibility.SHOW_ALL)
            },
            playerSettingsDataStore = mockk(relaxed = true) {
                every { playerSettings } returns flowOf(com.nuvio.tv.data.local.PlayerSettings())
            },
            tmdbSettingsDataStore = mockk(relaxed = true),
            mdbListSettingsDataStore = mockk(relaxed = true),
            traktSettingsDataStore = mockk(relaxed = true) {
                every { watchProgressSource } returns progressSourceFlow
                every { continueWatchingDaysCap } returns flowOf(0)
                every { dismissedNextUpKeys } returns flowOf(emptySet())
            },
            authSessionNoticeDataStore = mockk(relaxed = true),
            tmdbService = mockk(relaxed = true),
            tmdbMetadataService = mockk(relaxed = true),
            mdbListRepository = mockk(relaxed = true),
            imdbEpisodeRatingsRepository = mockk(relaxed = true),
            trailerService = mockk(relaxed = true),
            watchedSeriesStateHolder = com.nuvio.tv.data.local.WatchedSeriesStateHolder(mockk(relaxed=true),profileManager),
            cwEnrichmentCache = cwEnrichmentCache,
            profileManager = profileManager,
            tvRecommendationManager = mockk(relaxed = true),
            simklSyncRepository = mockk(relaxed = true) { every { state } returns MutableStateFlow(com.nuvio.tv.data.simkl.SimklSyncState()) },
            simklRewatchWriter = mockk(relaxed = true),
            homeRefreshSignal = mockk(relaxed = true),
            prefetchSelectionSupplier = mockk(relaxed = true),
            streamRepository = mockk(relaxed = true),
            trailerSettingsDataStore = mockk(relaxed = true),
            serverCatalog = mockk { every { addons } returns flowOf(emptyList()); every { artworkUpdates } returns MutableStateFlow(0L) }
        )
        viewModel.startupGracePeriodActive = false
        viewModel.externalMetaPrefetchEnabled = true
        viewModel.currentTmdbSettings = TmdbSettings(enabled = false)
        created += viewModel
        return viewModel
    }
}
