package com.nuvio.tv.ui.screens.home

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import com.nuvio.tv.R
import com.nuvio.tv.data.mediaserver.ServerRepository
import com.nuvio.tv.data.mediaserver.silo.LegacySilo
import com.nuvio.tv.ui.components.ArcNotice
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val LEGACY_SILO_NOTICE_DELAY_MS = 6_000L

/** Once Home has loaded, tells a profile that still has a Silo saved the old way how to sign in again. Once per profile. */
@Composable
internal fun LegacySiloNoticeHost(homeReady: Boolean, viewModel: LegacySiloNoticeViewModel = hiltViewModel()) {
    val context = LocalContext.current
    LaunchedEffect(homeReady) {
        if (!homeReady) return@LaunchedEffect
        delay(LEGACY_SILO_NOTICE_DELAY_MS)
        if (withContext(Dispatchers.IO) { viewModel.takeNotice() }) {
            ArcNotice.makeText(context, R.string.servers_silo_route_removed_notice, Toast.LENGTH_LONG).show()
        }
    }
}

@HiltViewModel
class LegacySiloNoticeViewModel @Inject constructor(
    private val repository: ServerRepository,
    @ApplicationContext context: Context
) : ViewModel() {
    private val prefs = context.getSharedPreferences("legacy_silo_notice", Context.MODE_PRIVATE)

    /** True once for each profile with an old-style Silo connection; the profile is marked as told at once. */
    fun takeNotice(): Boolean {
        repository.ensureLoaded()
        val state = repository.uiState.value
        val profileId = state.profileId ?: return false
        val shown = prefs.getStringSet(KEY_PROFILES, emptySet()).orEmpty()
        if (!LegacySilo.needsNotice(state.connections, profileId, shown)) return false
        prefs.edit().putStringSet(KEY_PROFILES, shown + profileId.toString()).apply()
        return true
    }

    private companion object {
        const val KEY_PROFILES = "shown_profiles"
    }
}
