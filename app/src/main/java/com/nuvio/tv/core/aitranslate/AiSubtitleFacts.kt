package com.nuvio.tv.core.aitranslate

import com.nuvio.tv.core.report.ReportFactsProvider
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import javax.inject.Inject
import javax.inject.Singleton

/** Which AI services are set up for subtitles, for reports. Never a key, never subtitle text. */
@Singleton
class AiSubtitleFacts @Inject constructor(
    private val service: dagger.Lazy<AiSubtitleService>
) : ReportFactsProvider {
    override suspend fun reportFacts(): Map<String, String> {
        val ai = service.get()
        val keys = ai.keys().keys
        if (keys.isEmpty()) return emptyMap()
        return mapOf("AI subtitles" to aiSubtitleFactsLine(ai, keys))
    }
}

internal fun aiSubtitleFactsLine(ai: AiSubtitleService, keys: Collection<com.nuvio.tv.core.scout.ask.AskProvider>): String {
    val services = keys.joinToString(",") { provider ->
        buildString {
            append(provider.id)
            if (ai.hasConsent(provider)) append("+agreed")
            if (ai.higherQuality(provider)) append("+quality")
        }
    }
    val second = ai.loadSecondStyle()
    val limit = ai.dailyLimitCents?.let { "${it}c" } ?: "none"
    return "keys=$services; spent_today=${ai.spentTodayMicroUsd() / 10_000}c; limit=$limit; " +
        "second_line=size ${second.sizePercent}% ${second.position.name.lowercase()}"
}

@Module
@InstallIn(SingletonComponent::class)
abstract class AiSubtitleFactsModule {
    @Binds
    @IntoSet
    abstract fun aiSubtitles(facts: AiSubtitleFacts): ReportFactsProvider
}
