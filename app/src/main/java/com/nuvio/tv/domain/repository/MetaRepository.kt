package com.nuvio.tv.domain.repository

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.EpisodeScheduleResult
import com.nuvio.tv.domain.model.Meta
import kotlinx.coroutines.flow.Flow

interface MetaRepository {
    fun getMeta(
        addonBaseUrl: String,
        type: String,
        id: String
    ): Flow<NetworkResult<Meta>>
    
    fun getMetaFromAllAddons(
        type: String,
        id: String,
        sourceAddonBaseUrl: String? = null
    ): Flow<NetworkResult<Meta>>

    /** Whether an installed addon names this kind of id in its manifest, rather than just accepting anything. */
    suspend fun addonClaimsMeta(id: String): Boolean = true

    fun getMetaFromPrimaryAddon(
        type: String,
        id: String
    ): Flow<NetworkResult<Meta>>

    /** Names the add-on [getMetaFromPrimaryAddon] asks for this type, or null without one. */
    suspend fun primaryMetaAddonKey(type: String): String? = null

    suspend fun getEpisodeSchedule(type: String, id: String): EpisodeScheduleResult

    /**
     * Returns cached meta if available (no network call). Useful for
     * reading backdrop URLs synchronously before navigation.
     */
    fun getCachedMeta(type: String, id: String): Meta?
    
    fun clearCache()

    /** Drops cached meta already past its freshness limit; returns how many entries went. */
    fun dropStaleCaches(): Int = 0

    /** Newly cached catalogue IDs, including loads initiated by Details. */
    val cachedCatalogueUpdates: Flow<String> get() = kotlinx.coroutines.flow.emptyFlow()

    fun getProviderMeta(type: String, id: String): Flow<NetworkResult<Meta>> = getMetaFromAllAddons(type, id)

    suspend fun getPlaybackMeta(profileId: Int, type: String, id: String,
        context: com.nuvio.tv.domain.model.TvdbPlaybackContext): Meta? = null
}
