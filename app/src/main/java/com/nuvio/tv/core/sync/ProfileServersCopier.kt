package com.nuvio.tv.core.sync

import com.nuvio.tv.core.backup.BackupUsenetSourceStore
import com.nuvio.tv.core.backup.asBackupStore
import com.nuvio.tv.core.usenet.UsenetSourceSettings
import com.nuvio.tv.core.usenet.mergeCopiedUsenet
import com.nuvio.tv.data.mediaserver.ServerRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Set to false to let a profile with a rating limit (a kids profile) receive servers and Usenet sources too. */
internal const val LEAVE_SERVERS_OUT_OF_LIMITED_PROFILES = true

/** The settings were copied but the servers or Usenet sources were not. */
class ProfileServersCopyException(cause: Throwable) : Exception(cause)

internal fun shouldCopyServers(copyProviderCredentials: Boolean, targetHasRatingLimit: Boolean): Boolean =
    copyProviderCredentials && !(LEAVE_SERVERS_OUT_OF_LIMITED_PROFILES && targetHasRatingLimit)

internal fun copyUsenetSources(store: BackupUsenetSourceStore, sourceProfileId: Int, targetProfileId: Int) {
    if (!store.available) return
    check(!store.isUnreadable(sourceProfileId)) { "Usenet sources of the source profile cannot be read" }
    check(!store.isUnreadable(targetProfileId)) { "Usenet sources of the target profile cannot be read" }
    val merged = mergeCopiedUsenet(store.read(sourceProfileId), store.read(targetProfileId)) ?: return
    val failuresBefore = store.saveFailures
    store.update(merged, targetProfileId)
    store.awaitWrites()
    check(store.saveFailures == failuresBefore) { "Could not save Usenet sources" }
}

/**
 * Copies the media servers (address and user, to be signed in again by the new profile unless [withSignIns]) and the
 * built-in Usenet providers and indexers from one profile to another.
 */
@Singleton
class ProfileServersCopier @Inject constructor(
    private val servers: ServerRepository,
    private val usenet: UsenetSourceSettings
) {
    suspend fun copy(sourceProfileId: Int, targetProfileId: Int, withSignIns: Boolean = false): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                require(sourceProfileId != targetProfileId)
                servers.copyConnections(sourceProfileId, targetProfileId, withSignIns)
                copyUsenetSources(usenet.asBackupStore(), sourceProfileId, targetProfileId)
                Result.success(Unit)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Result.failure(ProfileServersCopyException(error))
            }
        }
}
