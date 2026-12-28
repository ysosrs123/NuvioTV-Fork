package com.nuvio.tv.domain.repository

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.Addon
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

interface AddonRepository {
    val installedAddonsLoaded: StateFlow<Boolean>
        get() = MutableStateFlow(true)
    fun getInstalledAddons(): Flow<List<Addon>>
    suspend fun awaitInstalledAddons(requiredIds: Set<String> = emptySet()): List<Addon> = getInstalledAddons().first()
    suspend fun fetchAddon(baseUrl: String): NetworkResult<Addon>
    suspend fun addAddon(url: String)
    suspend fun removeAddon(url: String)
    suspend fun setAddonOrder(urls: List<String>)

    /** Reorders the installed add-ons without adding or removing any. */
    suspend fun reorderAddons(urls: List<String>) = setAddonOrder(urls)
    suspend fun setAddonEnabled(url: String, enabled: Boolean)

    /**
     * Force a manifest re-fetch of every installed, enabled addon, bypassing
     * the in-memory cache. Heals addons that dropped out of the installed list
     * because their manifest fetch failed. Default no-op so test doubles and
     * any other implementors are unaffected.
     */
    suspend fun refreshAllManifests() {}
}
