package com.nuvio.tv.castellano

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.data.repository.StreamRepositoryImpl
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.repository.StreamRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Decorator de [StreamRepository] que aplica el filtrado y scoring de Castellano
 * sin modificar la lógica interna de [StreamRepositoryImpl].
 */
@Singleton
class CastellanoStreamRepositoryDecorator @Inject constructor(
    private val delegate: StreamRepositoryImpl,
    private val playerSettingsDataStore: PlayerSettingsDataStore
) : StreamRepository {

    override fun getStreamsForPrefetch(
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?
    ): Flow<NetworkResult<List<AddonStreams>>> {
        return delegate.getStreamsForPrefetch(type, videoId, season, episode)
            .combine(playerSettingsDataStore.playerSettings) { result, settings ->
                transformResult(result, settings.castellanoMode, type)
            }
    }

    override fun setLocalPluginSearchPaused(paused: Boolean) {
        delegate.setLocalPluginSearchPaused(paused)
    }

    override fun dropStaleSearches(): Int {
        return delegate.dropStaleSearches()
    }

    override fun stopNextEpisodePluginSearches() {
        delegate.stopNextEpisodePluginSearches()
    }

    override fun sourcesAnsweredExceptPlugins(
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?
    ): Boolean {
        return delegate.sourcesAnsweredExceptPlugins(type, videoId, season, episode)
    }

    override fun builtInUsenetAnswered(
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?,
        sinceElapsedMs: Long
    ): Boolean {
        return delegate.builtInUsenetAnswered(type, videoId, season, episode, sinceElapsedMs)
    }

    override fun getStreamsFromAllAddons(
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?,
        forceRefresh: Boolean,
        priorityBingeGroup: String?,
        preferredPluginOnly: Boolean,
        continuePluginOnly: Boolean,
        contentId: String?
    ): Flow<NetworkResult<List<AddonStreams>>> {
        return delegate.getStreamsFromAllAddons(
            type = type,
            videoId = videoId,
            season = season,
            episode = episode,
            forceRefresh = forceRefresh,
            priorityBingeGroup = priorityBingeGroup,
            preferredPluginOnly = preferredPluginOnly,
            continuePluginOnly = continuePluginOnly,
            contentId = contentId
        ).combine(playerSettingsDataStore.playerSettings) { result, settings ->
            transformResult(result, settings.castellanoMode, type)
        }
    }

    override suspend fun getCachedStreamsFromAllAddons(
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?
    ): List<AddonStreams>? {
        val cached = delegate.getCachedStreamsFromAllAddons(type, videoId, season, episode) ?: return null
        val mode = playerSettingsDataStore.playerSettings.first().castellanoMode
        return SelectorBalooTV.filtrarYOrdenarAddonStreams(cached, mode, type)
    }

    override suspend fun getStreamsFromAddon(
        addon: Addon,
        type: String,
        videoId: String
    ): NetworkResult<List<Stream>> {
        val result = delegate.getStreamsFromAddon(addon, type, videoId)
        val mode = playerSettingsDataStore.playerSettings.first().castellanoMode
        return when (result) {
            is NetworkResult.Success -> NetworkResult.Success(
                SelectorBalooTV.filtrarYOrdenarStreams(result.data, mode, type)
            )
            else -> result
        }
    }

    private fun transformResult(
        result: NetworkResult<List<AddonStreams>>,
        mode: CastellanoMode,
        contentType: String
    ): NetworkResult<List<AddonStreams>> {
        return when (result) {
            is NetworkResult.Success -> NetworkResult.Success(
                SelectorBalooTV.filtrarYOrdenarAddonStreams(result.data, mode, contentType)
            )
            else -> result
        }
    }
}
