package com.nuvio.tv.core.auth

import android.content.Context
import android.util.Log
import com.nuvio.tv.core.sync.androidtv.AndroidTvChannelManager
import com.nuvio.tv.core.profile.ProfileScopedCredentialStore
import com.nuvio.tv.data.local.ProfileDataStore
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.data.local.ContinueWatchingSnapshotStorage
import com.nuvio.tv.data.local.ProfileLockStateDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock

private const val ACCOUNT_RESET_TAG = "AccountDataReset"

@Singleton
class AccountLocalDataResetService @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val profileDataStoreFactory: ProfileDataStoreFactory,
    private val profileDataStore: ProfileDataStore,
    private val profileLockStateDataStore: ProfileLockStateDataStore,
    private val credentialStores: Set<@JvmSuppressWildcards ProfileScopedCredentialStore>,
    private val androidTvChannelManager: AndroidTvChannelManager,
    private val snapshotStorage: ContinueWatchingSnapshotStorage = ContinueWatchingSnapshotStorage(context)
) {
    /** [owner] is the account whose data is on the box; its rating limits wait here for its next sign-in. */
    suspend fun clearAfterSignOut(owner: String? = null) = snapshotStorage.lifecycleMutex.withLock {
        withContext(Dispatchers.IO + NonCancellable) {
            runCatching { androidTvChannelManager.clearAll() }
                .onFailure { Log.w(ACCOUNT_RESET_TAG, "Failed to clear Android TV channel data", it) }
            runCatching { snapshotStorage.clearAllProfiles() }
                .onFailure { Log.w(ACCOUNT_RESET_TAG, "Failed to clear CW snapshots", it) }
            runCatching { profileDataStoreFactory.clearProfileScopedData() }
                .onFailure { Log.w(ACCOUNT_RESET_TAG, "Failed to clear profile-scoped data", it) }
            runCatching { profileDataStore.clearAll() }
                .onFailure { Log.w(ACCOUNT_RESET_TAG, "Failed to clear profile metadata", it) }
            runCatching { profileLockStateDataStore.clearAll() }
                .onFailure { Log.w(ACCOUNT_RESET_TAG, "Failed to clear profile lock states", it) }
            runCatching { com.nuvio.tv.core.profile.OfflinePinStore.clear(context) }
                .onFailure { Log.w(ACCOUNT_RESET_TAG, "Failed to clear saved PIN checks", it) }
            runCatching { credentialStores.forEach(ProfileScopedCredentialStore::clearAllProfiles) }
                .onFailure { Log.w(ACCOUNT_RESET_TAG, "Failed to clear profile credentials", it) }
            runCatching { com.nuvio.tv.core.ratinglimit.ratingLimitGate(context).let { if (owner != null) it.setAside(owner) else it.forgetAll() } }
                .onFailure { Log.w(ACCOUNT_RESET_TAG, "Failed to clear rating limits", it) }
            runCatching { com.nuvio.tv.core.profile.pinAskStore(context).forgetAll() }
                .onFailure { Log.w(ACCOUNT_RESET_TAG, "Failed to clear PIN choices", it) }
            runCatching { com.nuvio.tv.data.local.SupporterMarkerStore.clear(context) }
                .onFailure { Log.w(ACCOUNT_RESET_TAG, "Failed to clear the supporter marker", it) }
            runCatching { com.nuvio.tv.core.sync.AccountPendingChanges.clearAll(context) }
                .onFailure { Log.w(ACCOUNT_RESET_TAG, "Failed to clear unsent account changes", it) }
            runCatching { com.nuvio.tv.core.sync.ProfileSettingsSyncStateStore.clearAll(context) }
                .onFailure { Log.w(ACCOUNT_RESET_TAG, "Failed to clear unsent settings changes", it) }
            runCatching { clearAccountFiles() }
                .onFailure { Log.w(ACCOUNT_RESET_TAG, "Failed to clear account files", it) }
        }
    }

    private fun clearAccountFiles() {
        com.nuvio.tv.ui.v2.profile.ProfilePosterWall.clear(context)
        val files = context.filesDir.listFiles() ?: return
        files.forEach { file ->
            if (isAccountFile(file)) {
                file.deleteRecursively()
            }
        }
    }

    private fun isAccountFile(file: File): Boolean {
        return file.name == "plugin_code" ||
            file.name.startsWith("plugin_code_p")
    }
}
