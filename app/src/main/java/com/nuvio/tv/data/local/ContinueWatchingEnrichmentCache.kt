package com.nuvio.tv.data.local

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import com.nuvio.tv.core.profile.ProfileManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@androidx.annotation.Keep
data class CachedNextUpItem(
    @SerializedName("contentId", alternate = ["a"]) val contentId: String,
    @SerializedName("contentType", alternate = ["b"]) val contentType: String,
    @SerializedName("name", alternate = ["c"]) val name: String,
    @SerializedName("poster", alternate = ["d"]) val poster: String?,
    @SerializedName("backdrop", alternate = ["e"]) val backdrop: String?,
    @SerializedName("logo", alternate = ["f"]) val logo: String?,
    @SerializedName("videoId", alternate = ["g"]) val videoId: String,
    @SerializedName("season", alternate = ["h"]) val season: Int,
    @SerializedName("episode", alternate = ["i"]) val episode: Int,
    @SerializedName("episodeTitle", alternate = ["j"]) val episodeTitle: String?,
    @SerializedName("episodeDescription", alternate = ["k"]) val episodeDescription: String? = null,
    @SerializedName("thumbnail", alternate = ["l"]) val thumbnail: String?,
    @SerializedName("released", alternate = ["m"]) val released: String? = null,
    @SerializedName("hasAired", alternate = ["n"]) val hasAired: Boolean = true,
    @SerializedName("airDateLabel", alternate = ["o"]) val airDateLabel: String? = null,
    @SerializedName("lastWatched", alternate = ["p"]) val lastWatched: Long,
    @SerializedName("imdbRating", alternate = ["q"]) val imdbRating: Float? = null,
    @SerializedName("genres", alternate = ["r"]) val genres: List<String> = emptyList(),
    @SerializedName("releaseInfo", alternate = ["s"]) val releaseInfo: String? = null,
    @SerializedName("sortTimestamp", alternate = ["t"]) val sortTimestamp: Long,
    @SerializedName("releaseTimestamp", alternate = ["u"]) val releaseTimestamp: Long? = null,
    @SerializedName("isReleaseAlert", alternate = ["v"]) val isReleaseAlert: Boolean = false,
    @SerializedName("isNewSeasonRelease", alternate = ["w"]) val isNewSeasonRelease: Boolean = false,
    @SerializedName("seedSeason", alternate = ["x"]) val seedSeason: Int? = null,
    @SerializedName("seedEpisode", alternate = ["y"]) val seedEpisode: Int? = null,
    @SerializedName("contentLanguage", alternate = ["z"]) val contentLanguage: String? = null,
    /** Null in snapshots from before this field: Gson skips Kotlin defaults, and those showed the rating. */
    @SerializedName("ratingVisible", alternate = ["A"]) val ratingVisible: Boolean? = null,
    @SerializedName("tvdbEpisodeId", alternate = ["AA"]) val tvdbEpisodeId: Long? = null,
    @SerializedName("tvdbContext", alternate = ["AB"]) val tvdbContext: com.nuvio.tv.domain.model.TvdbPlaybackContext? = null,
    @SerializedName("latestSeriesActivity", alternate = ["AC"]) val latestSeriesActivity: Long? = null,
    @SerializedName("chooseEpisode", alternate = ["AD"]) val chooseEpisode: Boolean = false,
    /** The shared Details resolver selected this episode with this earlier watch in its input. */
    @SerializedName("offeredEpisodeWatchedAt", alternate = ["AE"]) val offeredEpisodeWatchedAt: Long? = null
)

@androidx.annotation.Keep
data class CachedInProgressItem(
    @SerializedName("contentId", alternate = ["a"]) val contentId: String,
    @SerializedName("contentType", alternate = ["b"]) val contentType: String,
    @SerializedName("name", alternate = ["c"]) val name: String,
    @SerializedName("poster", alternate = ["d"]) val poster: String?,
    @SerializedName("backdrop", alternate = ["e"]) val backdrop: String?,
    @SerializedName("logo", alternate = ["f"]) val logo: String?,
    @SerializedName("videoId", alternate = ["g"]) val videoId: String,
    @SerializedName("season", alternate = ["h"]) val season: Int?,
    @SerializedName("episode", alternate = ["i"]) val episode: Int?,
    @SerializedName("episodeTitle", alternate = ["j"]) val episodeTitle: String?,
    @SerializedName("position", alternate = ["k"]) val position: Long,
    @SerializedName("duration", alternate = ["l"]) val duration: Long,
    @SerializedName("lastWatched", alternate = ["m"]) val lastWatched: Long,
    @SerializedName("progressPercent", alternate = ["n"]) val progressPercent: Float?,
    @SerializedName("episodeThumbnail", alternate = ["o"]) val episodeThumbnail: String? = null,
    @SerializedName("episodeDescription", alternate = ["p"]) val episodeDescription: String? = null,
    @SerializedName("episodeImdbRating", alternate = ["q"]) val episodeImdbRating: Float? = null,
    @SerializedName("genres", alternate = ["r"]) val genres: List<String> = emptyList(),
    @SerializedName("releaseInfo", alternate = ["s"]) val releaseInfo: String? = null,
    @SerializedName("contentLanguage", alternate = ["t"]) val contentLanguage: String? = null,
    /** Null in snapshots from before this field: Gson skips Kotlin defaults, and those showed the rating. */
    @SerializedName("ratingVisible", alternate = ["u"]) val ratingVisible: Boolean? = null,
    @SerializedName("tvdbContext", alternate = ["v"]) val tvdbContext: com.nuvio.tv.domain.model.TvdbPlaybackContext? = null,
    @SerializedName("chooseEpisode", alternate = ["w"]) val chooseEpisode: Boolean = false
)

@Singleton
class ContinueWatchingEnrichmentCache @Inject constructor(
    @ApplicationContext private val context: Context,
    private val profileManager: ProfileManager,
    private val snapshotStorage: ContinueWatchingSnapshotStorage = ContinueWatchingSnapshotStorage(context)
) {
    companion object {
        private const val TAG = "CwEnrichCache"
        private const val THROTTLE_MS = 1_000L
    }

    private val gson = Gson()
    private val mutex = snapshotStorage.mutex
    // Write throttles belong to a profile and are checked while holding the file lock.
    private data class WriteStamp(val hash: Int, val atMs: Long, val fileEpoch: Int)
    private val nextUpWrites = mutableMapOf<Int, WriteStamp>()
    private val inProgressWrites = mutableMapOf<Int, WriteStamp>()

    /** Incremented when cache is cleared; also invalidates writes admitted before a clear. */
    private val _cacheCleared get() = snapshotStorage.cacheCleared
    val cacheCleared: kotlinx.coroutines.flow.StateFlow<Int> = snapshotStorage.cacheCleared

    /** Incremented on every successful snapshot write; channel sync observes this. */
    private val _snapshotVersion = kotlinx.coroutines.flow.MutableStateFlow(0)
    val snapshotVersion: kotlinx.coroutines.flow.StateFlow<Int> = _snapshotVersion

    private fun snapshotFile(kind: String, profileId: Int): File {
        return snapshotStorage.snapshotFile(kind, profileId)
    }

    // Parsed snapshots by file name, read and changed only under [mutex]. Any clear, retire or reset drops them all,
    // and every write here drops its own entry.
    private class ParsedSnapshot(val lastModified: Long, val length: Long, val value: Any)
    private val parsedSnapshots = mutableMapOf<String, ParsedSnapshot>()
    private var parsedClearVersion = -1

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> readLocked(file: File, type: java.lang.reflect.Type): T? {
        if (parsedClearVersion != _cacheCleared.value) {
            parsedSnapshots.clear()
            parsedClearVersion = _cacheCleared.value
        }
        if (!file.exists()) {
            parsedSnapshots.remove(file.name)
            return null
        }
        val lastModified = file.lastModified()
        val length = file.length()
        parsedSnapshots[file.name]
            ?.takeIf { it.lastModified == lastModified && it.length == length }
            ?.let { return it.value as T }
        parsedSnapshots.remove(file.name)
        val value: T = gson.fromJson(file.readText(), type) ?: return null
        parsedSnapshots[file.name] = ParsedSnapshot(lastModified, length, value)
        return value
    }

    private fun writeLocked(file: File, content: String) {
        parsedSnapshots.remove(file.name)
        atomicWrite(file, content)
    }

    // Keep the existing entry points; capture ownership before dispatching or waiting for the mutex.
    suspend fun getNextUpSnapshot(): List<CachedNextUpItem> =
        getNextUpSnapshot(profileManager.activeProfileId.value)

    suspend fun getNextUpSnapshot(profileId: Int): List<CachedNextUpItem> = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                if (snapshotStorage.isRetired(profileId)) return@withContext emptyList()
                readLocked<List<CachedNextUpItem>>(
                    snapshotFile("nextup", profileId),
                    object : TypeToken<List<CachedNextUpItem>>() {}.type
                ) ?: emptyList()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Log.w(TAG, "Failed to read next-up cache: ${e.message}")
                emptyList()
            }
        }
    }

    suspend fun getInProgressSnapshot(): List<CachedInProgressItem> =
        getInProgressSnapshot(profileManager.activeProfileId.value)

    suspend fun getInProgressSnapshot(profileId: Int): List<CachedInProgressItem> = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                if (snapshotStorage.isRetired(profileId)) return@withContext emptyList()
                readLocked<List<CachedInProgressItem>>(
                    snapshotFile("inprogress", profileId),
                    object : TypeToken<List<CachedInProgressItem>>() {}.type
                ) ?: emptyList()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Log.w(TAG, "Failed to read in-progress cache: ${e.message}")
                emptyList()
            }
        }
    }

    suspend fun saveNextUpSnapshot(items: List<CachedNextUpItem>, force: Boolean = false) =
        saveNextUpSnapshot(items, force, profileManager.activeProfileId.value)

    /** An explicit profile keeps a pipeline's snapshot owned even if the active profile changes. */
    suspend fun saveNextUpSnapshot(
        items: List<CachedNextUpItem>,
        force: Boolean = false,
        profileId: Int,
        expectedClearVersion: Int? = null
    ) = saveSnapshot(
        "nextup", items.savableSnapshot("next-up", CachedNextUpItem::isSavable) { Log.w(TAG, it) },
        force, profileId, expectedClearVersion, nextUpWrites
    )

    suspend fun saveInProgressSnapshot(items: List<CachedInProgressItem>, force: Boolean = false) =
        saveInProgressSnapshot(items, force, profileManager.activeProfileId.value)

    suspend fun saveInProgressSnapshot(
        items: List<CachedInProgressItem>,
        force: Boolean = false,
        profileId: Int,
        expectedClearVersion: Int? = null
    ) = saveSnapshot(
        "inprogress", items.savableSnapshot("in-progress", CachedInProgressItem::isSavable) { Log.w(TAG, it) },
        force, profileId, expectedClearVersion, inProgressWrites
    )

    private suspend fun saveSnapshot(
        kind: String,
        items: List<*>,
        force: Boolean,
        profileId: Int,
        expectedClearVersion: Int?,
        writes: MutableMap<Int, WriteStamp>
    ) {
        val clearVersion = expectedClearVersion ?: _cacheCleared.value
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (clearVersion != _cacheCleared.value || snapshotStorage.isRetired(profileId)) return@withContext
                val contentHash = items.hashCode()
                val previous = writes[profileId]
                val file = snapshotFile(kind, profileId)
                if (!force && previous != null && previous.fileEpoch == snapshotStorage.fileEpoch(profileId) && file.exists() &&
                    (contentHash == previous.hash || System.currentTimeMillis() - previous.atMs < THROTTLE_MS)) {
                    return@withContext
                }
                try {
                    writeLocked(file, gson.toJson(items))
                    writes[profileId] = WriteStamp(contentHash, System.currentTimeMillis(), snapshotStorage.fileEpoch(profileId))
                    _snapshotVersion.value++
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to write $kind cache: ${e.message}")
                }
            }
        }
    }

    /**
     * Drops [profileId]'s snapshot rows whose progress is gone. Read, filter and write happen under one lock, so a
     * snapshot the Home pipeline saves meanwhile is not overwritten with older rows.
     */
    suspend fun retainSnapshotEntries(profileId: Int, keepContentIds: Set<String>) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (snapshotStorage.isRetired(profileId)) return@withContext
            retainLocked("inprogress", profileId, keepContentIds, inProgressWrites,
                object : TypeToken<List<CachedInProgressItem>>() {}.type, CachedInProgressItem::contentId)
            retainLocked("nextup", profileId, keepContentIds, nextUpWrites,
                object : TypeToken<List<CachedNextUpItem>>() {}.type, CachedNextUpItem::contentId)
        }
    }

    private fun <T> retainLocked(
        kind: String,
        profileId: Int,
        keepContentIds: Set<String>,
        writes: MutableMap<Int, WriteStamp>,
        type: java.lang.reflect.Type,
        contentId: (T) -> String
    ) {
        try {
            val file = snapshotFile(kind, profileId)
            val items: List<T> = readLocked(file, type) ?: return
            val kept = items.filter { contentId(it) in keepContentIds }
            if (kept.size == items.size) return
            writeLocked(file, gson.toJson(kept))
            writes[profileId] = WriteStamp(kept.hashCode(), System.currentTimeMillis(), snapshotStorage.fileEpoch(profileId))
            _snapshotVersion.value++
        } catch (e: Exception) {
            Log.w(TAG, "Failed to trim $kind cache: ${e.message}")
        }
    }

    /** Next-up seed keys confirmed to have no next episode, with the time to look them up again. */
    suspend fun getNoNextUpSeeds(profileId: Int): Map<String, Long> = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                if (snapshotStorage.isRetired(profileId)) return@withContext emptyMap()
                readLocked<Map<String, Long>>(
                    snapshotFile("nonextup", profileId),
                    object : TypeToken<Map<String, Long>>() {}.type
                ) ?: emptyMap()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Log.w(TAG, "Failed to read no next-up cache: ${e.message}")
                emptyMap()
            }
        }
    }

    suspend fun saveNoNextUpSeeds(seeds: Map<String, Long>, profileId: Int) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (snapshotStorage.isRetired(profileId)) return@withContext
            try {
                writeLocked(snapshotFile("nonextup", profileId), gson.toJson(seeds))
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Log.w(TAG, "Failed to write no next-up cache: ${e.message}")
            }
        }
    }

    /** Deletes snapshots for the profile where the request started. */
    suspend fun clearAll() = clearAll(profileManager.activeProfileId.value)

    suspend fun clearAll(profileId: Int) {
        try {
            snapshotStorage.clearProfile(profileId)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w(TAG, "Failed to clear CW enrichment cache: ${e.message}")
        }
    }

    private fun atomicWrite(target: File, content: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(target)) {
            // renameTo can fail on some filesystems; fall back to copy+delete
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

}
