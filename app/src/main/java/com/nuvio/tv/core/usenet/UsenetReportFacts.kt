package com.nuvio.tv.core.usenet

import android.content.Context
import com.nuvio.tv.core.report.ReportFactsProvider
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/** The Usenet set-up and the engine's unexpected ends, read when a report is built. No host, account or key. */
@Singleton
class UsenetSetupFacts @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sources: UsenetSourceSettings,
    private val indexers: NewznabClient
) : ReportFactsProvider {
    override suspend fun reportFacts(): Map<String, String> = withContext(Dispatchers.IO) {
        buildMap {
            UsenetEngineRuns.fact()?.let { put("Usenet engine", it) }
            if (!BuiltInUsenet.available) return@buildMap
            val config = sources.read()
            if (!config.enabled) return@buildMap
            put("Usenet", UsenetSetupText.text(config, UsenetSettings.read(context).profile, indexers::status,
                NntpProviderTester.lastTest, System.currentTimeMillis()))
        }
    }
}

/** The open engine stream's numbers, asked for once when a report is built; nothing without an open stream. */
@Singleton
class UsenetLiveFacts @Inject constructor() : ReportFactsProvider {
    override suspend fun reportFacts(): Map<String, String> {
        if (!BuiltInUsenet.available) return emptyMap()
        val sidecar = UsenetSidecar.peek() ?: return emptyMap()
        val url = sidecar.openStreamUrl() ?: return emptyMap()
        val stats = runInterruptible(Dispatchers.IO) { sidecar.liveStats(url) } ?: return emptyMap()
        return mapOf("Usenet live" to UsenetLiveLines.text(stats, sidecar.playerFailureKind(url)))
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class UsenetReportFactsModule {
    @Binds
    @IntoSet
    abstract fun setup(facts: UsenetSetupFacts): ReportFactsProvider

    @Binds
    @IntoSet
    abstract fun live(facts: UsenetLiveFacts): ReportFactsProvider
}
