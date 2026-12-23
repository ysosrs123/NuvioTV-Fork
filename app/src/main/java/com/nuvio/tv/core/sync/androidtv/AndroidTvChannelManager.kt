package com.nuvio.tv.core.sync.androidtv

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.tvprovider.media.tv.Channel
import androidx.tvprovider.media.tv.PreviewProgram
import androidx.tvprovider.media.tv.TvContractCompat
import androidx.tvprovider.media.tv.TvContractCompat.PreviewPrograms as P
import com.nuvio.tv.MainActivity
import com.nuvio.tv.R
import com.nuvio.tv.data.mediaserver.plex.PlexArtworkLink
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.launcher.AppIconManager
import dagger.Lazy
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

private const val TAG = "TvChannelSync"

internal enum class WeightFix { NONE, UPDATE, REINSERT }

internal data class WeightAttempt(val weight: Int, val tries: Int)

private const val CHANNEL_LOGO_PX = 256

@Singleton
class AndroidTvChannelManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefs: TvChannelPreferences,
    private val appIconManager: Lazy<AppIconManager>,
) {
    private val syncedProgramFingerprints = ConcurrentHashMap<String, ChannelProgramFingerprint>()
    private val weightAttempts = ConcurrentHashMap<String, WeightAttempt>()
    @Volatile private var leftoversRemovedFor: Long? = null

    private data class ChannelProgramFingerprint(
        val title: String?,
        val position: Int?,
        val duration: Int?,
        val imageUri: String?,
        val logoUri: String?,
        val description: String?,
        val sortOrder: Int,
        val season: Int?,
        val episode: Int?,
        val lastEngagementTime: Long
    )

    fun isSupported(): Boolean = isSupported(context)

    /**
     * Returns the channel id, creating or reusing the channel as needed.
     * Returns null on non-leanback devices or on failure.
     */
    suspend fun ensureChannel(): Long? = withContext(Dispatchers.IO) {
        if (!isSupported()) return@withContext null
        val id = findOrCreateChannel() ?: return@withContext null
        if (leftoversRemovedFor != id) {
            removeLeftoverChannels(id)
            leftoversRemovedFor = id
        }
        id
    }

    /**
     * An earlier build, a lost preference or a rename can leave a second channel of this app behind. The launcher
     * still offers it, with old titles that never change, so every channel of this app except [keep] is removed.
     */
    private fun removeLeftoverChannels(keep: Long) {
        runCatching {
            // The provider only returns this app's own channels.
            val ids = context.contentResolver.query(
                TvContractCompat.Channels.CONTENT_URI,
                arrayOf(TvContractCompat.Channels._ID),
                null, null, null
            )?.use { c ->
                val idIdx = c.getColumnIndex(TvContractCompat.Channels._ID)
                buildList { while (idIdx >= 0 && c.moveToNext()) add(c.getLong(idIdx)) }
            }.orEmpty()
            leftoverChannels(ids, keep).forEach { leftover ->
                context.contentResolver.delete(TvContractCompat.buildChannelUri(leftover), null, null)
                Log.i(TAG, "Removed leftover channel $leftover (kept $keep)")
            }
        }.onFailure { Log.w(TAG, "Leftover channel clean-up failed", it) }
    }

    private suspend fun findOrCreateChannel(): Long? =
        runCatching {
            val stored = prefs.getChannelId()
            if (stored != null) {
                val cursor = context.contentResolver.query(
                    TvContractCompat.buildChannelUri(stored),
                    arrayOf(TvContractCompat.Channels._ID),
                    null, null, null
                )
                cursor?.use {
                    if (it.moveToFirst()) {
                        refreshLogoIfIconChanged(stored)
                        return@runCatching stored
                    }
                }
                Log.d(TAG, "Stored channel $stored gone; recreating")
                prefs.clearChannelId()
            }

            val orphan = context.contentResolver.query(
                TvContractCompat.Channels.CONTENT_URI,
                arrayOf(
                    TvContractCompat.Channels._ID,
                    TvContractCompat.Channels.COLUMN_INTERNAL_PROVIDER_ID
                ),
                null, null, null
            )?.use { c ->
                val idIdx = c.getColumnIndex(TvContractCompat.Channels._ID)
                val providerIdx = c.getColumnIndex(TvContractCompat.Channels.COLUMN_INTERNAL_PROVIDER_ID)
                if (idIdx < 0 || providerIdx < 0) return@use null
                while (c.moveToNext()) {
                    val providerId = c.getString(providerIdx)
                    if (providerId != null && providerId.startsWith(context.packageName)) {
                        return@use c.getLong(idIdx)
                    }
                }
                null
            }
            if (orphan != null) {
                Log.d(TAG, "Reusing orphaned channel $orphan")
                prefs.setChannelId(orphan)
                writeChannelLogo(orphan)
                return@runCatching orphan
            }

            val appLinkUri = Uri.parse(
                Intent(context, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }.toUri(Intent.URI_INTENT_SCHEME)
            )
            val channel = Channel.Builder()
                .setType(TvContractCompat.Channels.TYPE_PREVIEW)
                .setDisplayName(
                    launcherChannelName(
                        context.getString(R.string.app_name),
                        context.getString(R.string.tv_channel_continue_watching)
                    )
                )
                .setAppLinkIntentUri(appLinkUri)
                .setInternalProviderId(context.packageName)
                .build()

            val inserted = context.contentResolver.insert(
                TvContractCompat.Channels.CONTENT_URI,
                channel.toContentValues()
            ) ?: return@runCatching null

            val id = ContentUris.parseId(inserted)
            prefs.setChannelId(id)
            writeChannelLogo(id)
            runCatching { TvContractCompat.requestChannelBrowsable(context, id) }
                .onFailure { Log.w(TAG, "requestChannelBrowsable failed", it) }
            Log.d(TAG, "Created channel id=$id")
            id
        }.onFailure { Log.w(TAG, "ensureChannel failed", it) }.getOrNull()

    /**
     * Syncs [items] to the Continue Watching channel: upserts present items and
     * removes rows that are no longer in the list (completed or dismissed).
     */
    suspend fun reconcile(
        items: List<WatchProgress>,
        descriptions: Map<String, String> = emptyMap()
    ) = withContext(Dispatchers.IO) {
        if (!isSupported()) return@withContext
        runCatching {
            // Nothing to show yet: no channel is created and no browsable prompt raised.
            if (items.isEmpty() && prefs.getChannelId() == null) return@runCatching
            val channelId = ensureChannel() ?: return@runCatching
            val existing = queryExistingPrograms(channelId)
            val desiredKeys = items.map { progressKey(it) }.toSet()
            Log.d(
                TAG,
                "Channel order sent=${items.joinToString(",") { progressKey(it) }} " +
                    "held=${heldOrder(existing.mapValues { it.value.stored[P.COLUMN_WEIGHT] }).joinToString(",")}"
            )

            Log.d(
                TAG,
                "Channel weights " + heldWeights(
                    items.map { progressKey(it) },
                    existing.mapValues { it.value.stored[P.COLUMN_WEIGHT] },
                    weightAttempts
                )
            )

            for ((key, rows) in existing) {
                if (key !in desiredKeys) {
                    rows.rowIds.forEach { rowId ->
                        context.contentResolver.delete(
                            TvContractCompat.buildPreviewProgramUri(rowId), null, null
                        )
                        Log.d(TAG, "Removed program key=$key rowId=$rowId")
                    }
                    syncedProgramFingerprints.remove(key)
                    weightAttempts.remove(key)
                }
            }

            val results = ArrayList<String>(items.size)
            items.forEachIndexed { index, progress ->
                val key = progressKey(progress)
                val existingRows = existing[key]
                val rowIds = existingRows?.rowIds

                val (imageUri, _) = when {
                    launcherArt(progress.backdrop) != null -> progress.backdrop to TvContractCompat.PreviewPrograms.ASPECT_RATIO_16_9
                    launcherArt(progress.poster) != null -> progress.poster to TvContractCompat.PreviewPrograms.ASPECT_RATIO_2_3
                    else -> null to null
                }
                val positionMs = if (progress.position > 0) {
                    progress.position.toInt()
                } else {
                    (progress.progressPercent?.let { it / 100f * progress.duration }?.toLong() ?: 0L).toInt()
                }

                val newFingerprint = ChannelProgramFingerprint(
                    title = progress.name,
                    position = positionMs,
                    duration = progress.duration.toInt(),
                    imageUri = imageUri,
                    logoUri = progress.logo,
                    description = descriptions[progress.videoId],
                    sortOrder = index,
                    season = progress.season,
                    episode = progress.episode,
                    lastEngagementTime = progress.lastWatched
                )
                val oldFingerprint = syncedProgramFingerprints[key]
                val weight = Int.MAX_VALUE - index
                val storedWeight = existingRows?.stored?.get(P.COLUMN_WEIGHT)
                val fix = weightFix(storedWeight, weight, attemptsFor(weightAttempts[key], weight))
                if (fix == WeightFix.NONE && storedWeight?.toLongOrNull() == weight.toLong()) weightAttempts.remove(key)

                if (fix == WeightFix.NONE && !rowIds.isNullOrEmpty() && oldFingerprint != null &&
                    oldFingerprint.title == newFingerprint.title &&
                    oldFingerprint.imageUri == newFingerprint.imageUri &&
                    oldFingerprint.logoUri == newFingerprint.logoUri &&
                    oldFingerprint.description == newFingerprint.description &&
                    oldFingerprint.sortOrder == newFingerprint.sortOrder &&
                    oldFingerprint.season == newFingerprint.season &&
                    oldFingerprint.episode == newFingerprint.episode &&
                    oldFingerprint.duration == newFingerprint.duration &&
                    abs((oldFingerprint.position ?: 0) - (newFingerprint.position ?: 0)) < 2_000
                ) {
                    // Item already in sync, skip database update to prevent waking up launcher
                    val held = storedWeight?.toLongOrNull()
                    results += if (held != null && held != weight.toLong()) "gave-up" else "unchanged"
                    return@forEachIndexed
                }

                val values = buildProgramValues(progress, channelId, index, key, newFingerprint.description)
                if (existingRows != null && existingRows.rowIds.size == 1 &&
                    storedProgramMatches(comparedValues(values), existingRows.stored)
                ) {
                    // A fresh process has no fingerprints yet; the row the launcher holds already matches.
                    syncedProgramFingerprints[key] = newFingerprint
                    results += "matches"
                    return@forEachIndexed
                }
                if (!rowIds.isNullOrEmpty() && fix == WeightFix.REINSERT) {
                    // The update before did not change the weight this provider holds: a fresh row takes it.
                    val inserted = runCatching {
                        context.contentResolver.insert(TvContractCompat.PreviewPrograms.CONTENT_URI, values)
                    }.onFailure { Log.w(TAG, "Re-insert failed for key=$key", it) }.getOrNull()
                    if (inserted != null) {
                        rowIds.forEach { rowId ->
                            runCatching {
                                context.contentResolver.delete(TvContractCompat.buildPreviewProgramUri(rowId), null, null)
                            }
                        }
                        weightAttempts[key] = WeightAttempt(weight, 2)
                        syncedProgramFingerprints[key] = newFingerprint
                        Log.d(TAG, "Re-inserted program key=$key weight=$weight (held $storedWeight)")
                    }
                    results += if (inserted != null) "re-inserted" else "failed"
                    return@forEachIndexed
                }
                if (fix == WeightFix.UPDATE) weightAttempts[key] = WeightAttempt(weight, 1)
                if (!rowIds.isNullOrEmpty()) {
                    val primaryRowId = rowIds.first()
                    // UPDATE the existing program row in place, keeping its row ID stable.
                    context.contentResolver.update(
                        TvContractCompat.buildPreviewProgramUri(primaryRowId), values, null, null
                    )
                    // If there are duplicate rows for the same key, delete them to clean up the database.
                    if (rowIds.size > 1) {
                        rowIds.drop(1).forEach { extraRowId ->
                            context.contentResolver.delete(
                                TvContractCompat.buildPreviewProgramUri(extraRowId), null, null
                            )
                            Log.d(TAG, "Removed duplicate program key=$key rowId=$extraRowId")
                        }
                    }
                } else {
                    context.contentResolver.insert(
                        TvContractCompat.PreviewPrograms.CONTENT_URI, values
                    )
                }
                syncedProgramFingerprints[key] = newFingerprint
                results += if (!rowIds.isNullOrEmpty()) "updated" else "inserted"
                Log.d(TAG, "${if (!rowIds.isNullOrEmpty()) "Updated" else "Inserted"} program key=$key pos=${values.getAsInteger("last_playback_position_millis")} dur=${values.getAsInteger("duration_millis")} pct=${progress.progressPercent}")
            }
            Log.d(TAG, "Channel results " + results.joinToString(","))
        }.onFailure { Log.w(TAG, "reconcile failed", it) }
    }

    /** Removes all preview programs from our channel (used on sign-out / history clear). */
    suspend fun clearAll() = withContext(Dispatchers.IO) {
        if (!isSupported()) return@withContext
        runCatching {
            val channelId = prefs.getChannelId() ?: return@runCatching
            val rows = queryExistingPrograms(channelId)
            var deletedCount = 0
            rows.values.flatMap { it.rowIds }.forEach { rowId ->
                context.contentResolver.delete(
                    TvContractCompat.buildPreviewProgramUri(rowId), null, null
                )
                deletedCount++
            }
            syncedProgramFingerprints.clear()
            weightAttempts.clear()
            Log.d(TAG, "Cleared $deletedCount programs for channel $channelId")
        }.onFailure { Log.w(TAG, "clearAll failed", it) }
    }

    // ---

    private class ExistingPrograms(val rowIds: MutableList<Long>, val stored: Map<String, String?>)

    private fun queryExistingPrograms(channelId: Long): Map<String, ExistingPrograms> {
        val result = mutableMapOf<String, ExistingPrograms>()
        val projection = arrayOf(
            TvContractCompat.PreviewPrograms._ID,
            TvContractCompat.PreviewPrograms.COLUMN_CHANNEL_ID,
            TvContractCompat.PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID
        ) + COMPARED_COLUMNS
        // Fire OS rejects any selection clause on preview_program URIs with SecurityException;
        // the provider auto-scopes to the calling package, so we filter channelId in memory.
        context.contentResolver.query(
            TvContractCompat.PreviewPrograms.CONTENT_URI,
            projection,
            null, null, null
        )?.use { c ->
            val idIdx = c.getColumnIndexOrThrow(TvContractCompat.PreviewPrograms._ID)
            val channelIdx = c.getColumnIndexOrThrow(TvContractCompat.PreviewPrograms.COLUMN_CHANNEL_ID)
            val keyIdx = c.getColumnIndexOrThrow(TvContractCompat.PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID)
            while (c.moveToNext()) {
                if (c.getLong(channelIdx) != channelId) continue
                val key = c.getString(keyIdx) ?: continue
                val rowId = c.getLong(idIdx)
                val known = result[key]
                if (known != null) {
                    known.rowIds.add(rowId)
                } else {
                    val stored = COMPARED_COLUMNS.associateWith { column ->
                        val index = c.getColumnIndex(column)
                        if (index < 0 || c.isNull(index)) null else runCatching { c.getString(index) }.getOrNull()
                    }
                    result[key] = ExistingPrograms(mutableListOf(rowId), stored)
                }
            }
        }
        return result
    }

    private fun buildProgramValues(
        progress: WatchProgress,
        channelId: Long,
        sortOrder: Int,
        key: String,
        description: String?
    ): ContentValues {
        val intentUri = Uri.parse(
            Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                putExtra("contentId", progress.contentId)
                putExtra("contentType", progress.contentType)
                putExtra("videoId", progress.videoId)
                putExtra("name", progress.name)
                putExtra("poster", progress.poster)
                putExtra("backdrop", progress.backdrop)
                putExtra("logo", progress.logo)
                progress.season?.let { putExtra("season", it) }
                progress.episode?.let { putExtra("episode", it) }
                progress.episodeTitle?.let { putExtra("episodeTitle", it) }
                putExtra("launchMode", "stream")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }.toUri(Intent.URI_INTENT_SCHEME)
        )

        val type = if (progress.contentType.equals("movie", ignoreCase = true))
            TvContractCompat.PreviewPrograms.TYPE_MOVIE
        else
            TvContractCompat.PreviewPrograms.TYPE_TV_EPISODE

        val builder = PreviewProgram.Builder()
            .setChannelId(channelId)
            .setType(type)
            .setTitle(progress.name)
            .setIntentUri(intentUri)
            .setInternalProviderId(key)
            .setWeight(Int.MAX_VALUE - sortOrder)
            .setDescription(description)

        // Backdrop/poster fills the tile via posterArt; logo goes to the dedicated logo column
        // so the launcher renders it as a small badge overlay on focus.
        val (imageUri, aspectRatio) = when {
            launcherArt(progress.backdrop) != null ->
                progress.backdrop to TvContractCompat.PreviewPrograms.ASPECT_RATIO_16_9
            launcherArt(progress.poster) != null ->
                progress.poster to TvContractCompat.PreviewPrograms.ASPECT_RATIO_2_3
            else -> null to null
        }
        imageUri?.let { builder.setPosterArtUri(Uri.parse(it)).setPosterArtAspectRatio(aspectRatio!!) }
        progress.logo?.let { builder.setLogoUri(Uri.parse(it)) }

        if (progress.duration > 0) {
            builder.setDurationMillis(progress.duration.toInt())
            val positionMs = if (progress.position > 0) {
                progress.position.toInt()
            } else {
                (progress.progressPercent?.let { it / 100f * progress.duration }?.toLong() ?: 0L).toInt()
            }
            builder.setLastPlaybackPositionMillis(positionMs)
        } else if (progress.progressPercent != null && progress.progressPercent > 0f) {
            // No real duration known (e.g. Simkl/Trakt sync), but we have a percent.
            // Use synthetic values so the launcher can render a progress bar.
            val syntheticDuration = 100_000
            val syntheticPosition = (progress.progressPercent / 100f * syntheticDuration).toInt()
            builder.setDurationMillis(syntheticDuration)
            builder.setLastPlaybackPositionMillis(syntheticPosition)
        }

        if (type == TvContractCompat.PreviewPrograms.TYPE_TV_EPISODE) {
            progress.season?.let { builder.setSeasonNumber(it) }
            progress.episode?.let { builder.setEpisodeNumber(it) }
            progress.episodeTitle?.let { builder.setEpisodeTitle(it) }
        }

        return builder.build().toContentValues().also {
            // COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS drives launcher ordering;
            // the Builder method was added after tvprovider 1.0.0, so set directly.
            it.put("last_engagement_time_utc_millis", progress.lastWatched)
            // Explicitly clear poster art when no image is available, so UPDATE operations
            // don't leave stale artwork from previous reconcile cycles.
            if (imageUri == null) {
                it.putNull(TvContractCompat.PreviewPrograms.COLUMN_POSTER_ART_URI)
            }
            if (progress.logo.isNullOrBlank()) {
                it.putNull(TvContractCompat.PreviewPrograms.COLUMN_LOGO_URI)
            }
            // Clear duration/position when unknown so stale values (e.g. previous 1hr fallback)
            // don't persist across UPDATE cycles.
            if (progress.duration <= 0 && (progress.progressPercent == null || progress.progressPercent <= 0f)) {
                it.putNull("duration_millis")
                it.putNull("last_playback_position_millis")
            }
        }
    }

    /** The channel logo is the launcher icon the user picked; adaptive icons are drawn, not decoded. */
    private suspend fun writeChannelLogo(channelId: Long) {
        runCatching {
            val icons = appIconManager.get()
            val icon = icons.selectedIcon()
                ?: ContextCompat.getDrawable(context, R.mipmap.ic_launcher)
                ?: return
            val bitmap = icon.toBitmap(CHANNEL_LOGO_PX, CHANNEL_LOGO_PX)
            context.contentResolver.openOutputStream(
                TvContractCompat.buildChannelLogoUri(channelId)
            )?.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            prefs.setLogoKey(icons.selectedEntry())
        }.onFailure { Log.w(TAG, "writeChannelLogo failed", it) }
    }

    private suspend fun refreshLogoIfIconChanged(channelId: Long) {
        val current = runCatching { appIconManager.get().selectedEntry() }.getOrNull() ?: return
        if (prefs.getLogoKey() != current) writeChannelLogo(channelId)
    }

    /**
     * Mirrors WatchProgressPreferences.createKey() so channel and storage agree on identity.
     */
    private fun progressKey(progress: WatchProgress): String =
        if (progress.season != null && progress.episode != null)
            "${progress.contentId}_s${progress.season}e${progress.episode}"
        else
            progress.contentId

    companion object {
        /** Every channel of this app except [keep]. */
        internal fun leftoverChannels(ids: List<Long>, keep: Long): List<Long> = ids.filter { it != keep }.distinct()

        internal fun attemptsFor(attempt: WeightAttempt?, weight: Int): Int =
            attempt?.takeIf { it.weight == weight }?.tries ?: 0

        /**
         * What to do when the provider holds a different weight than this sync writes: update the row first, insert
         * a fresh row if the update did not stick, then leave it, so a provider that never keeps weights is not
         * rewritten on every sync. A new weight starts again with an update.
         */
        internal fun weightFix(storedWeight: String?, weight: Int, tries: Int): WeightFix {
            val stored = storedWeight?.toLongOrNull() ?: return WeightFix.NONE
            if (stored == weight.toLong()) return WeightFix.NONE
            return when (tries) {
                0 -> WeightFix.UPDATE
                1 -> WeightFix.REINSERT
                else -> WeightFix.NONE
            }
        }

        /** Per title in the order sent: the place the launcher holds, "none" unread, "new" not there yet; "xN" writes tried. */
        internal fun heldWeights(
            keys: List<String>,
            weights: Map<String, String?>,
            attempts: Map<String, WeightAttempt>
        ): String = keys.joinToString(",") { key ->
            val place = when {
                key !in weights -> "new"
                else -> weights[key]?.toLongOrNull()?.let { (Int.MAX_VALUE - it).toString() } ?: "none"
            }
            attempts[key]?.let { "${place}x${it.tries}" } ?: place
        }

        /** The keys the provider holds, highest weight first: the order a launcher that follows the weight shows. */
        internal fun heldOrder(weights: Map<String, String?>): List<String> =
            weights.entries.sortedByDescending { it.value?.toLongOrNull() ?: Long.MIN_VALUE }.map { it.key }

        private const val POSITION_COLUMN = TvContractCompat.PreviewPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS

        /** Everything the channel writes that the launcher shows; the engagement time alone never forces a write. */
        internal val COMPARED_COLUMNS = arrayOf(
            P.COLUMN_TYPE,
            P.COLUMN_TITLE,
            P.COLUMN_INTENT_URI,
            P.COLUMN_WEIGHT,
            P.COLUMN_SHORT_DESCRIPTION,
            P.COLUMN_POSTER_ART_URI,
            P.COLUMN_POSTER_ART_ASPECT_RATIO,
            P.COLUMN_LOGO_URI,
            P.COLUMN_DURATION_MILLIS,
            POSITION_COLUMN,
            P.COLUMN_SEASON_DISPLAY_NUMBER,
            P.COLUMN_EPISODE_DISPLAY_NUMBER,
            P.COLUMN_EPISODE_TITLE
        )

        /** Read by column: entries kept from valueSet() all turn into the last one, Android reuses a single entry. */
        internal fun comparedValues(values: ContentValues): Map<String, Any?> =
            COMPARED_COLUMNS.associateWith { values.get(it) }

        /**
         * True when the row the launcher already holds carries every value about to be written, the position
         * within 2 s, so a sync after a restart leaves it alone instead of rewriting it and waking the launcher.
         */
        internal fun storedProgramMatches(values: Map<String, Any?>, stored: Map<String, String?>): Boolean {
            if (stored.isEmpty()) return false
            return values.all { (column, value) ->
                if (!stored.containsKey(column)) return@all false
                val old = stored[column]
                when {
                    value == null -> old == null
                    column == POSITION_COLUMN -> {
                        val newPosition = value.toString().toLongOrNull()
                        val oldPosition = old?.toLongOrNull()
                        newPosition != null && oldPosition != null && abs(newPosition - oldPosition) < 2_000
                    }
                    value is ByteArray -> false
                    value is Boolean -> old == (if (value) "1" else "0") || old.equals(value.toString(), ignoreCase = true)
                    else -> old == value.toString()
                }
            }
        }

        fun isSupported(context: Context): Boolean = try {
            val packageManager = context.packageManager
            launcherChannelsSupported(
                hasLeanback = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK),
                isFireTv = packageManager.hasSystemFeature("amazon.hardware.fire_tv")
            )
        } catch (_: Exception) {
            false
        }
    }
}

/** Artwork the launcher can load by itself: Plex links need the token the app's image loader adds. */
private fun launcherArt(url: String?): String? = url?.takeIf { it.isNotBlank() && !PlexArtworkLink.needsToken(it) }
