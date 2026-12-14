package com.nuvio.tv.data.local

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Liquid Glass with the Prism ring, Atmosphere on special days and quicker dimming are the defaults for new installs
 * only. On the first start after an update from an earlier build, every setting of these that the box or one of its
 * profiles never chose is written with the value it had before, so nothing changes for people already using Arc. A box
 * whose marker is 1 had Obsidian and the ring that follows the look, and keeps them. It runs once per box: profiles
 * made afterwards, and a fresh install that restores a backup, get the new defaults for anything not set.
 */
@Singleton
class UiDefaultsUpgrade @Inject constructor(
    @ApplicationContext private val context: Context,
    private val profiles: ProfileDataStore,
    private val theme: ThemeDataStore,
    private val atmosphere: AtmosphereDataStore
) {
    private val marker get() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun pending(): Boolean = marker.getInt(VERSION_KEY, 0) < VERSION

    suspend fun run() {
        val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        upgradeOnce(
            doneVersion = marker.getInt(VERSION_KEY, 0),
            markDone = { marker.edit().putInt(VERSION_KEY, VERSION).commit() },
            firstInstallTime = info?.firstInstallTime ?: 0L,
            lastUpdateTime = info?.lastUpdateTime ?: 0L,
            profileIds = { profiles.profilesList.first().map { it.id } },
            keepAppearance = { context.keepPreviousAppearanceDefaults() },
            keepTestBuildAppearance = { context.keepTestBuildAppearanceDefaults() },
            keepProfile = { id ->
                theme.keepPreviousDefaults(id)
                atmosphere.keepPreviousDefaults(id)
            }
        )
    }

    companion object {
        private const val PREFS = "arc_ui_defaults"
        private const val VERSION_KEY = "version"
        /** 1: defaults were Obsidian with the ring that follows the look. 2: Liquid Glass with the Prism ring. */
        internal const val VERSION = 2

        /** A box installed by this update starts fresh; one installed earlier and updated keeps what it had. */
        internal fun keepsPrevious(firstInstallTime: Long, lastUpdateTime: Long): Boolean = lastUpdateTime > firstInstallTime

        internal suspend fun upgradeOnce(
            doneVersion: Int,
            markDone: () -> Unit,
            firstInstallTime: Long,
            lastUpdateTime: Long,
            profileIds: suspend () -> List<Int>,
            keepAppearance: suspend () -> Unit,
            keepTestBuildAppearance: suspend () -> Unit,
            keepProfile: suspend (Int) -> Unit
        ) {
            if (doneVersion >= VERSION) return
            when {
                doneVersion >= 1 -> keepTestBuildAppearance()
                keepsPrevious(firstInstallTime, lastUpdateTime) -> {
                    keepAppearance()
                    profileIds().forEach { keepProfile(it) }
                }
            }
            markDone()
        }
    }
}
