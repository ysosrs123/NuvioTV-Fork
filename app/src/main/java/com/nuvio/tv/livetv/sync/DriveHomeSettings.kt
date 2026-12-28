package com.nuvio.tv.livetv.sync

import android.content.Context
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.HomeRowPlacement
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.PrivateHomeBackup
import com.nuvio.tv.data.local.PrivateHomeStore
import com.nuvio.tv.data.repository.AddonRepositoryImpl
import com.nuvio.tv.data.repository.TrackingAddonPermissions
import com.nuvio.tv.data.stash.StashConnection
import com.nuvio.tv.data.stash.StashStore
import com.nuvio.tv.data.stash.stashAddress
import com.nuvio.tv.domain.model.UserProfile
import com.nuvio.tv.domain.model.HomeRowsPreferences
import com.nuvio.tv.domain.model.TvLayoutPreferences
import com.nuvio.tv.launcher.LauncherRowPlacement
import com.nuvio.tv.launcher.isPortableLauncherRow
import com.nuvio.tv.launcher.launcherRowChanges
import com.nuvio.tv.launcher.portableLauncherRows
import com.nuvio.tv.launcher.restoreLauncherRows
import com.nuvio.tv.launcher.tvPrefs
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

private val homeBackupJson = Json { ignoreUnknownKeys = true }

class DriveHomeSettings internal @Inject constructor(
    @ApplicationContext context: Context,
    private val layout: LayoutPreferenceDataStore,
    private val privateHome: PrivateHomeStore,
    private val stash: StashStore,
    private val addons: dagger.Lazy<AddonRepositoryImpl>,
    private val permissions: TrackingAddonPermissions
) {
    private val launcher = context.tvPrefs

    internal fun changes(profile: UserProfile) = merge(*buildList {
        add(layout.homeRowPlacement(profile.id).map { Unit })
        add(layout.tvLayoutBackup(profile.id).map { Unit })
        add(launcher.launcherRowChanges(profile.id).map { Unit })
        add(stash.backupChanges(profile.id).map { Unit })
        if (profile.ownsPrivateHome) add(privateHome.backupChanges(profile.id))
    }.toTypedArray())

    internal suspend fun capture(profile: UserProfile) = DriveHomeProfile(
        name = profile.name,
        rows = layout.homeRowPlacement(profile.id).first().takeUnless { it == HomeRowPlacement() },
        launcherRows = launcher.portableLauncherRows(profile.id).takeIf { it.isNotEmpty() },
        privateHome = if (profile.ownsPrivateHome) privateHome.exportBackup(profile.id) else null,
        stash = stash.exportBackup(profile.id)?.let { Json.decodeFromString<JsonObject>(it) },
        includesPrivateHome = profile.ownsPrivateHome,
        tvLayout = layout.tvLayoutBackup(profile.id).first()
    )

    internal suspend fun restore(profile: UserProfile, expected: DriveHomeProfile, saved: DriveHomeProfile) {
        val id = profile.id
        if (profile.ownsPrivateHome && expected.privateHome != saved.privateHome) {
            val removed = privateHome.restoreBackup(id, expected.privateHome, saved.privateHome)
            (removed + saved.privateHome?.urls.orEmpty()).distinct().forEach { url ->
                addons.get().invalidateCachedManifest(url)
                permissions.revoke(id, url)
            }
        }
        if (expected.rows != saved.rows) {
            layout.restoreHomeRowPlacement(id, expected.rows ?: HomeRowPlacement(), saved.rows ?: HomeRowPlacement())
        }
        if (saved.tvLayout != null && expected.tvLayout != saved.tvLayout) {
            layout.restoreTvLayout(id, expected.tvLayout, saved.tvLayout)
        }
        if (expected.launcherRows != saved.launcherRows) {
            launcher.restoreLauncherRows(id, expected.launcherRows.orEmpty(), saved.launcherRows.orEmpty())
        }
        if (expected.stash != saved.stash) {
            stash.restoreBackup(id, expected.stash?.toString(), saved.stash?.let {
                Json.encodeToString(Json.decodeFromJsonElement(StashConnection.serializer(), it))
            })
        }
    }
}

internal val UserProfile.ownsPrivateHome: Boolean get() = isPrimary || !usesPrimaryAddons

@Serializable
internal data class DriveHomeProfile(
    val name: String,
    val rows: HomeRowPlacement? = null,
    val launcherRows: List<LauncherRowPlacement>? = null,
    val privateHome: PrivateHomeBackup? = null,
    val stash: JsonObject? = null,
    val includesPrivateHome: Boolean = true,
    val tvLayout: TvLayoutPreferences? = null
) {
    init {
        require(includesPrivateHome || privateHome == null)
    }

    fun hasSettings() = rows != null || launcherRows != null || privateHome != null || stash != null || tvLayout != null

    fun forLocalProfile(local: DriveHomeProfile): DriveHomeProfile = copy(
        privateHome = if (local.includesPrivateHome && includesPrivateHome) privateHome else local.privateHome,
        includesPrivateHome = local.includesPrivateHome,
        tvLayout = tvLayout ?: local.tvLayout
    )
}

@Serializable
internal data class DriveHomeBackup(
    val format: Int,
    val profiles: Map<Int, DriveHomeProfile>
)

internal class DriveHomeConflict : IllegalStateException(
    "Both devices changed the same Home or Stash setting. Choose Restore to use the saved setup."
)

internal class DriveHomeProfileMismatch : IllegalStateException(
    "Create or restore matching ReSeq profiles with the same names and IDs before syncing Home and Stash."
)

internal fun decodeDriveHomeBackup(raw: String): Map<Int, DriveHomeProfile> {
    val backup = homeBackupJson.decodeFromString<DriveHomeBackup>(raw)
    require(backup.format == 1)
    backup.profiles.forEach { (id, profile) ->
        require(id in 1..ProfileManager.MAX_PROFILES && profile.name.isNotBlank())
        profile.rows?.let { rows ->
            require(rows.order.all { it.isNotBlank() && it == it.trim() })
            require(rows.order.distinct().size == rows.order.size)
        }
        profile.launcherRows?.let { rows ->
            require(rows.isNotEmpty() && rows.all { it.key.isPortableLauncherRow() && '|' !in it.key && it.slot >= -2 })
            require(rows.distinctBy { it.key }.size == rows.size)
        }
        profile.stash?.let {
            stashAddress(Json.decodeFromJsonElement(StashConnection.serializer(), it).address)
        }
    }
    return backup.profiles
}

/** Absent fields in a known profile are clears. A device without a baseline can contribute its own setup. */
internal fun mergeDriveHomeProfile(
    base: DriveHomeProfile?,
    local: DriveHomeProfile,
    remote: DriveHomeProfile
): DriveHomeProfile {
    fun <T> choose(before: T?, here: T?, there: T?, known: Boolean = base != null): T? = when {
        here == there -> here
        !known && here == null -> there
        !known && there == null -> here
        known && here == before -> there
        known && there == before -> here
        else -> throw DriveHomeConflict()
    }
    return DriveHomeProfile(
        local.name,
        rows = choose(base?.rows, local.rows, remote.rows),
        launcherRows = choose(base?.launcherRows, local.launcherRows, remote.launcherRows),
        privateHome = when {
            !local.includesPrivateHome -> remote.privateHome
            !remote.includesPrivateHome -> local.privateHome
            else -> choose(base?.privateHome, local.privateHome, remote.privateHome, base?.includesPrivateHome == true)
        },
        stash = choose(base?.stash, local.stash, remote.stash),
        includesPrivateHome = local.includesPrivateHome || remote.includesPrivateHome,
        tvLayout = mergeTvLayout(base?.tvLayout, local.tvLayout, remote.tvLayout)
    )
}

private fun mergeTvLayout(
    base: TvLayoutPreferences?,
    local: TvLayoutPreferences?,
    remote: TvLayoutPreferences?
): TvLayoutPreferences? {
    if (local == null || remote == null) return local ?: remote
    val before = base ?: TvLayoutPreferences()
    fun <T> choose(old: T, here: T, there: T): T = when {
        here == there || there == old -> here
        here == old -> there
        else -> throw DriveHomeConflict()
    }
    return TvLayoutPreferences(
        topNavigation = choose(before.topNavigation, local.topNavigation, remote.topNavigation),
        navigationOrder = choose(before.navigationOrder, local.navigationOrder, remote.navigationOrder),
        navigationVisibility = choose(before.navigationVisibility, local.navigationVisibility, remote.navigationVisibility),
        showsOrder = choose(before.showsOrder, local.showsOrder, remote.showsOrder),
        moviesOrder = choose(before.moviesOrder, local.moviesOrder, remote.moviesOrder),
        hiddenShowsCatalogs = choose(before.hiddenShowsCatalogs, local.hiddenShowsCatalogs, remote.hiddenShowsCatalogs),
        hiddenMoviesCatalogs = choose(before.hiddenMoviesCatalogs, local.hiddenMoviesCatalogs, remote.hiddenMoviesCatalogs),
        collectionVisibility = choose(before.collectionVisibility, local.collectionVisibility, remote.collectionVisibility),
        appRowsOrder = choose(before.appRowsOrder, local.appRowsOrder, remote.appRowsOrder),
        hiddenAppRows = choose(before.hiddenAppRows, local.hiddenAppRows, remote.hiddenAppRows),
        wallpaper = choose(before.wallpaper, local.wallpaper, remote.wallpaper),
        showsFeatured = choose(before.showsFeatured, local.showsFeatured, remote.showsFeatured),
        moviesFeatured = choose(before.moviesFeatured, local.moviesFeatured, remote.moviesFeatured),
        homeRows = HomeRowsPreferences(
            selectedOnly = choose(before.homeRows.selectedOnly, local.homeRows.selectedOnly, remote.homeRows.selectedOnly),
            selectedRows = choose(before.homeRows.selectedRows, local.homeRows.selectedRows, remote.homeRows.selectedRows),
            recommendationVisibility = choose(
                before.homeRows.recommendationVisibility, local.homeRows.recommendationVisibility, remote.homeRows.recommendationVisibility
            ),
            recentlyWatchedChannels = choose(
                before.homeRows.recentlyWatchedChannels, local.homeRows.recentlyWatchedChannels, remote.homeRows.recentlyWatchedChannels
            )
        ),
        homeButtonDestination = choose(before.homeButtonDestination, local.homeButtonDestination, remote.homeButtonDestination)
    )
}
