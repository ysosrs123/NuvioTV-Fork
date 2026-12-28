package com.nuvio.tv.updater

import javax.inject.Inject

class UpdateStorageMaintenance @Inject constructor(private val downloads: UpdateDownloadStore) {
    /** Drops downloaded update APKs, unless a newer release is still pending install. */
    suspend fun clean(): Boolean = runCatching {
        if (downloads.pendingInstall() != null) return@runCatching false
        downloads.clearIfInstalled()
        true
    }.getOrDefault(false)
}