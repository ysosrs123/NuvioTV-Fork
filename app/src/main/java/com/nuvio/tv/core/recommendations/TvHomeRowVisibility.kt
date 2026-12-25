package com.nuvio.tv.core.recommendations

import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.ProfileLockStateDataStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whether a profile's Continue watching may appear on the TV's own home screen, where anyone can see it.
 * Until the viewer chooses, a profile with a PIN stays off it.
 */
@Singleton
class TvHomeRowVisibility @Inject constructor(
    private val layoutPreferenceDataStore: LayoutPreferenceDataStore,
    private val profileLockStateDataStore: ProfileLockStateDataStore,
    private val profileManager: ProfileManager
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    val shown: Flow<Boolean> = profileManager.activeProfileId.flatMapLatest(::shownFor)

    suspend fun isShown(): Boolean = shown.first()

    suspend fun isShown(profileId: Int): Boolean = shownFor(profileId).first()

    private fun shownFor(profileId: Int): Flow<Boolean> =
        combine(layoutPreferenceDataStore.tvHomeRowChoice(profileId), profileLockStateDataStore.pinEnabled) { choice, pins ->
            choice ?: (pins[profileId] != true)
        }
}
