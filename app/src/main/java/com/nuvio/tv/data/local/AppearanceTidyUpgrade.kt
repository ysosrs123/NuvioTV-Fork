package com.nuvio.tv.data.local

import android.content.Context
import com.nuvio.tv.domain.model.InterfaceExperience
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The appearance tidy-up, once per box: the look settings read their old values by themselves, but what the Glass and
 * Obsidian colour themes did depends on the theme, which lives in each profile's store. This moves the box's look
 * settings for the profile in use, then writes Silver in every profile that still has one of the two old themes. A
 * restored backup runs it again on the next start. The move to the Clear glass colour is made once and never again.
 */
@Singleton
class AppearanceTidyUpgrade @Inject constructor(
    @ApplicationContext private val context: Context,
    private val profiles: ProfileDataStore,
    private val theme: ThemeDataStore
) {
    private val marker get() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun pending(): Boolean = marker.getInt(VERSION_KEY, 0) < VERSION || !marker.getBoolean(CLEAR_GLASS_KEY, false)

    suspend fun run() {
        // Before the tidy-up, which may still write Accent colour for the old artwork tint someone chose.
        if (!marker.getBoolean(CLEAR_GLASS_KEY, false)) {
            context.startAppearanceOnClearGlass()
            marker.edit().putBoolean(CLEAR_GLASS_KEY, true).commit()
        }
        val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        val updatedBox = UiDefaultsUpgrade.keepsPrevious(info?.firstInstallTime ?: 0L, info?.lastUpdateTime ?: 0L)
        val original = DeviceUiPreferenceStore.flow(context).first().interfaceExperience == InterfaceExperience.ORIGINAL_NUVIO
        upgradeOnce(
            doneVersion = marker.getInt(VERSION_KEY, 0),
            markDone = { marker.edit().putInt(VERSION_KEY, VERSION).commit() },
            activeProfile = { profiles.activeProfileId.first() },
            profileIds = { profiles.profilesList.first().map { it.id } },
            storedTheme = { id -> theme.storedThemeName(id) },
            tidyAppearance = { name -> context.tidyUpAppearance(name, updatedBox, original) },
            settleTheme = { id -> theme.settleSilver(id) }
        )
    }

    companion object {
        private const val PREFS = "arc_appearance_tidy"
        private const val VERSION_KEY = "version"
        private const val CLEAR_GLASS_KEY = "started_on_clear_glass"
        internal const val VERSION = 1

        /** After a backup is restored its settings may be from before the tidy-up. */
        fun runAgain(context: Context) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(VERSION_KEY).commit()
        }

        internal suspend fun upgradeOnce(
            doneVersion: Int,
            markDone: () -> Unit,
            activeProfile: suspend () -> Int,
            profileIds: suspend () -> List<Int>,
            storedTheme: suspend (Int) -> String?,
            tidyAppearance: suspend (String?) -> Unit,
            settleTheme: suspend (Int) -> Unit
        ) {
            if (doneVersion >= VERSION) return
            tidyAppearance(storedTheme(activeProfile()))
            profileIds().forEach { settleTheme(it) }
            markDone()
        }
    }
}
