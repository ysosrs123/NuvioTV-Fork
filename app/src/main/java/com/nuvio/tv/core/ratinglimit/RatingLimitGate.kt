package com.nuvio.tv.core.ratinglimit

import android.content.Context
import android.util.Log
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.remote.api.TmdbApi
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "RatingLimit"
private const val KNOWN_KEEP_MS = 30L * 24 * 60 * 60 * 1000
private const val UNKNOWN_KEEP_MS = 12L * 60 * 60 * 1000
private const val KEEP_TITLES = 3000
private const val LOOKUPS_AT_ONCE = 3

data class TitleRating(val rank: Int?, val certification: String?)

sealed interface RatingCheck {
    data object Allowed : RatingCheck
    data class NeedsPin(val limit: RatingLimit, val certification: String?) : RatingCheck
}

/** Pure part of the gate, so it can be tested without a box. */
fun ratingCheck(limit: RatingLimit?, rating: TitleRating, unlocked: Boolean): RatingCheck = when {
    limit == null || unlocked || limit.allows(rating.rank) -> RatingCheck.Allowed
    else -> RatingCheck.NeedsPin(limit, rating.certification?.takeIf { rating.rank != null })
}

/** Keeps each profile's rating limit on this box and answers whether a title may play without the main profile's PIN. */
@Singleton
class RatingLimitGate @Inject constructor(
    @ApplicationContext private val context: Context,
    private val tmdbApi: TmdbApi,
    private val tmdbService: TmdbService,
    private val profileManager: ProfileManager
) {
    private val prefs by lazy { context.getSharedPreferences("arc_rating_limit", Context.MODE_PRIVATE) }
    private val aside by lazy { LimitsSetAside(context.getSharedPreferences("arc_rating_limit_aside", Context.MODE_PRIVATE)) }
    private val _limits = MutableStateFlow<Map<Int, RatingLimit>>(emptyMap())
    val limits: StateFlow<Map<Int, RatingLimit>> = _limits.asStateFlow()
    @Volatile private var loaded = false
    /** Codes this Arc doesn't know, as they were saved: a newer one gets them back unchanged. */
    @Volatile private var unknown = emptyMap<Int, String>()

    private val cacheLock = Mutex()
    private var cache: MutableMap<String, JSONObject>? = null
    private val writeLock = Mutex()
    @Volatile private var cacheDirty = false
    private val unlocked = HashSet<String>()
    private var unlockedFor: Int? = null
    private var unlockedAt = -1L

    private fun cacheFile() = File(context.filesDir, "rating_limit/ratings.json")

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            _limits.value = prefs.all.mapNotNull { (key, value) ->
                val id = key.removePrefix("p").toIntOrNull() ?: return@mapNotNull null
                // The main profile is the one that takes limits off, so nothing unknown may lock it.
                RatingLimit.ofSaved(value)?.takeIf { it.code == value || id != 1 }?.also { if (it.code != value) unknown = unknown + (id to value.toString()) }?.let { id to it }
            }.toMap()
            loaded = true
        }
    }

    fun limitFor(profileId: Int): RatingLimit? {
        ensureLoaded()
        return _limits.value[profileId]
    }

    /** False while the limits have not been read yet. */
    fun knownWithoutLimit(profileId: Int): Boolean = loaded && _limits.value[profileId] == null

    fun activeLimit(): RatingLimit? = limitFor(profileManager.activeProfileId.value)

    fun setLimit(profileId: Int, limit: RatingLimit?) {
        ensureLoaded()
        prefs.edit().apply { if (limit == null) remove("p$profileId") else putString("p$profileId", limit.code) }.apply()
        unknown = unknown - profileId
        _limits.value = if (limit == null) _limits.value - profileId else _limits.value + (profileId to limit)
    }

    /** For a profile that is about to be made. False when the limit is not on the storage; then nothing of it stays. */
    fun saveForNewProfile(profileId: Int, limit: RatingLimit): Boolean {
        ensureLoaded()
        if (!prefs.edit().putString("p$profileId", limit.code).commit()) {
            forgetProfile(profileId)
            return false
        }
        unknown = unknown - profileId
        _limits.value = _limits.value + (profileId to limit)
        return true
    }

    /** A removed profile's slot is reused by the next new profile, which must not inherit the limit. */
    fun forgetProfile(profileId: Int) = setLimit(profileId, null)

    /** Drops the limits a restored backup left for profiles that are gone, once the account has said which there are. */
    fun forgetOthers(profileIds: Set<Int>) {
        ensureLoaded()
        (_limits.value.keys - profileIds - 1).forEach(::forgetProfile)
    }

    fun forgetAll() {
        ensureLoaded()
        prefs.edit().apply { prefs.all.keys.forEach { remove(it) } }.apply()
        unknown = emptyMap()
        _limits.value = emptyMap()
        synchronized(unlocked) { unlocked.clear() }
    }

    /** Takes every limit off the box; [account] gets its own back with [putBack]. */
    fun setAside(account: String) {
        ensureLoaded()
        if (!aside.keep(account, _limits.value.mapValues { (id, limit) -> unknown[id] ?: limit.code })) Log.w(TAG, "The limits could not be kept for the next sign-in")
        forgetAll()
    }

    /**
     * Before the profiles of [account] show up on this box. Where a profile already has a limit here, the stricter one
     * counts.
     */
    fun putBack(account: String, profileIds: Set<Int>) {
        ensureLoaded()
        val codes = aside.waiting(account, profileIds)
        val back = codes.mapNotNull { (id, code) -> RatingLimit.ofSaved(code)?.takeIf { it.code == code || id != 1 }?.let { id to it } }.toMap().filter { (id, limit) ->
            _limits.value[id]?.let { here -> limit.highest < here.highest } ?: true
        }
        // Not lost when Arc is closed in between: the kept ones only go once these are on the storage.
        val saved = back.isEmpty() || prefs.edit().apply { back.keys.forEach { id -> putString("p$id", codes.getValue(id)) } }.commit()
        unknown = unknown + back.filter { (id, limit) -> codes.getValue(id) != limit.code }.mapValues { codes.getValue(it.key) }
        _limits.value = _limits.value + back
        if (saved) aside.done(account)
    }

    /** Unlocked titles last until the next profile pick, even when the same profile is picked again. */
    private fun unlockedTitles(profileId: Int): HashSet<String> {
        val pick = profileManager.profileSelectionRevision.value
        if (unlockedFor != profileId || unlockedAt != pick) {
            unlocked.clear()
            unlockedFor = profileId
            unlockedAt = pick
        }
        return unlocked
    }

    suspend fun check(profileId: Int, contentId: String, contentType: String): RatingCheck {
        val limit = limitFor(profileId) ?: return RatingCheck.Allowed
        val key = ratingTitleKey(contentId, contentType)
        val open = synchronized(unlocked) { key in unlockedTitles(profileId) }
        if (open) return RatingCheck.Allowed
        return ratingCheck(limit, rating(contentId, contentType), false)
    }

    /** Until Arc closes or a profile is picked again. */
    fun unlock(profileId: Int, contentId: String, contentType: String) {
        synchronized(unlocked) { unlockedTitles(profileId) += ratingTitleKey(contentId, contentType) }
    }

    /**
     * The items whose rating fits the limit; ratings are looked up a few at a time and kept. With [keepUnknown] a
     * title with no US rating stays, for lists another country's rating has already checked.
     */
    suspend fun <T> keepFitting(
        limit: RatingLimit,
        items: List<T>,
        keepUnknown: Boolean = false,
        idOf: (T) -> Pair<String, String>
    ): List<T> {
        val gate = kotlinx.coroutines.sync.Semaphore(LOOKUPS_AT_ONCE)
        val fits = kotlinx.coroutines.coroutineScope {
            items.map { item ->
                async {
                    val (id, type) = idOf(item)
                    gate.withPermit {
                        val rank = rating(id, type, save = false).rank
                        if (rank == null) keepUnknown else limit.allows(rank)
                    }
                }
            }.awaitAll()
        }
        saveCache()
        return items.filterIndexed { index, _ -> fits[index] }
    }

    /** Whether a title is known to fit, without asking TMDB; for lists that must not wait. */
    suspend fun knownToFit(limit: RatingLimit, contentId: String, contentType: String): Boolean? {
        val entry = cached(ratingTitleKey(contentId, contentType)) ?: return null
        return limit.allows(entry.optInt("rank", -1).takeIf { it >= 0 })
    }

    suspend fun rating(contentId: String, contentType: String, save: Boolean = true): TitleRating {
        val key = ratingTitleKey(contentId, contentType)
        cached(key)?.let { return TitleRating(it.optInt("rank", -1).takeIf { r -> r >= 0 }, it.optString("cert").ifBlank { null }) }
        val tv = key.startsWith("tv|")
        val found = try {
            lookUp(key.substringAfter('|'), tv)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "No rating: ${error.javaClass.simpleName}")
            return TitleRating(null, null)
        }
        remember(key, found)
        if (save) saveCache()
        return found
    }

    private suspend fun lookUp(id: String, tv: Boolean): TitleRating {
        val tmdb = tmdbService.ensureTmdbId(id, if (tv) "tv" else "movie")?.toIntOrNull() ?: return TitleRating(null, null)
        val key = BuildConfig.TMDB_API_KEY
        val certification = if (tv) {
            val response = tmdbApi.getTvContentRatings(tmdb, key)
            if (!response.isSuccessful) throw java.io.IOException("TMDB ${response.code()}")
            response.body()?.results.orEmpty().firstOrNull { it.iso31661 == "US" }?.rating?.takeIf { ratingRank(it) != null }
        } else {
            val response = tmdbApi.getMovieReleaseDates(tmdb, key)
            if (!response.isSuccessful) throw java.io.IOException("TMDB ${response.code()}")
            usFilmCertification(response.body()?.results.orEmpty()
                .map { country -> country.iso31661 to country.releaseDates.orEmpty().map { it.certification } })
        }
        return TitleRating(ratingRank(certification), certification)
    }

    private suspend fun cached(key: String): JSONObject? = cacheLock.withLock {
        val entries = loadCache()
        val entry = entries[key] ?: return@withLock null
        val age = System.currentTimeMillis() - entry.optLong("at")
        val keep = if (entry.optInt("rank", -1) >= 0) KNOWN_KEEP_MS else UNKNOWN_KEEP_MS
        entry.takeIf { age in 0 until keep }
    }

    private suspend fun remember(key: String, rating: TitleRating) = cacheLock.withLock {
        loadCache()[key] = JSONObject().put("rank", rating.rank ?: -1).put("cert", rating.certification ?: "").put("at", System.currentTimeMillis())
        cacheDirty = true
    }

    /** Writes the ratings file once per batch, outside the lock the play check waits on. */
    private suspend fun saveCache() = writeLock.withLock {
        val kept = cacheLock.withLock {
            if (!cacheDirty) return@withLock null
            cacheDirty = false
            val all = loadCache()
            if (all.size > KEEP_TITLES) {
                all.entries.sortedBy { it.value.optLong("at") }.take(all.size - KEEP_TITLES).forEach { all.remove(it.key) }
            }
            JSONObject().apply { all.forEach { (key, value) -> put(key, value) } }.toString()
        } ?: return@withLock
        withContext(Dispatchers.IO) {
            runCatching { cacheFile().apply { parentFile?.mkdirs() }.writeText(kept) }
        }
    }

    private suspend fun loadCache(): MutableMap<String, JSONObject> {
        cache?.let { return it }
        val read = withContext(Dispatchers.IO) {
            runCatching {
                val json = JSONObject(cacheFile().readText())
                json.keys().asSequence().associateWith { json.getJSONObject(it) }.toMutableMap()
            }.getOrDefault(HashMap())
        }
        cache = read
        return read
    }
}
