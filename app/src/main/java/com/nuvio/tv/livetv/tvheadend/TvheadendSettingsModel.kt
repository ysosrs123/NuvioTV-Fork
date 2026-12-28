package com.nuvio.tv.livetv.tvheadend

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.profile.ProfileScopedCredentialStore
import com.nuvio.tv.core.profile.ProtectedProfilePreferences
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.multibindings.IntoSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

internal data class TvheadendConfiguration(val profile: Int, val server: TvheadendServer?)

@HiltViewModel
internal class TvheadendSettingsModel @Inject constructor(
    private val store: TvheadendServerStore,
    private val profiles: ProfileManager
) : ViewModel() {
    val configuration = combine(profiles.activeProfileId, store.revision) { profile, _ ->
        TvheadendConfiguration(profile, store.read(profile))
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(0, 0), null)

    suspend fun save(profile: Int, server: TvheadendServer?) = withContext(Dispatchers.IO) {
        check(profiles.activeProfileId.value == profile) { "The active profile changed." }
        store.save(profile, server)
    }
}

@Singleton
internal class TvheadendServerStore @Inject constructor(@ApplicationContext context: Context) : ProfileScopedCredentialStore {
    private val preferences by lazy { ProtectedProfilePreferences(context, "tvheadend_servers", "com.nuvio.tv.tvheadend.v1") }
    val revision = MutableStateFlow(0)

    fun read(profile: Int): TvheadendServer? = preferences.read(profile)?.let(TvheadendServer::decode)

    fun save(profile: Int, server: TvheadendServer?) {
        preferences.write(profile, server?.encode())
        revision.update { it + 1 }
    }

    override fun removeProfile(profileId: Int) = save(profileId, null)

    override fun clearAllProfiles() {
        preferences.clear()
        revision.update { it + 1 }
    }
}

@Module
@InstallIn(SingletonComponent::class)
internal interface TvheadendProfileModule {
    @Binds
    @IntoSet
    fun credentials(store: TvheadendServerStore): ProfileScopedCredentialStore
}
