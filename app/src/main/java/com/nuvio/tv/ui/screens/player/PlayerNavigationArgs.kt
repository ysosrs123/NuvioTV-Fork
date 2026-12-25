package com.nuvio.tv.ui.screens.player

import androidx.lifecycle.SavedStateHandle
import com.nuvio.tv.domain.model.toStreamClearKeys
import org.json.JSONArray

internal data class PlayerNavigationArgs(
    val streamUrl: String,
    val title: String,
    val streamName: String?,
    val year: String?,
    val headersJson: String?,
    val contentId: String?,
    val contentType: String?,
    val contentName: String?,
    val poster: String?,
    val backdrop: String?,
    val logo: String?,
    val videoId: String?,
    val initialSeason: Int?,
    val initialEpisode: Int?,
    val initialEpisodeTitle: String?,
    val bingeGroup: String?,
    val filename: String?,
    val videoHash: String?,
    val videoSize: Long?,
    val runtimeMinutes: Int?,
    val startFromBeginning: Boolean,
    val addonName: String?,
    val addonLogo: String?,
    val streamDescription: String?,
    val infoHash: String?,
    val fileIdx: Int?,
    val sourcesJson: String?,
    val contentLanguage: String?,
    val cloudSessionToken: String?,
    val rememberedAudioLanguage: String?,
    val rememberedAudioName: String?,
    val launchStartedAtMs: Long?,
    val profileId: Int?,
    val audioDelayMs: Int? = null,
    val audioDelayLanguage: String? = null,
    val fromLinkCache: Boolean = false,
    /** The source was picked by auto source selection (or reused from the link cache). */
    val autoPlayNav: Boolean = false,
    val streamType: String? = null,
    val clearKeys: String? = null
) {
    val torrentTrackers: List<String>
        get() {
            val json = sourcesJson ?: return emptyList()
            return try {
                val arr = JSONArray(json)
                (0 until arr.length())
                    .mapNotNull { arr.optString(it) }
                    .filter { it.startsWith("tracker:") }
                    .map { it.removePrefix("tracker:") }
            } catch (_: Exception) {
                emptyList()
            }
        }

    companion object {
        fun from(savedStateHandle: SavedStateHandle): PlayerNavigationArgs {
            // NavController has already decoded every value; a second pass turns "+" into a space.
            fun textOrNull(key: String): String? =
                savedStateHandle.get<String>(key)?.takeIf { it.isNotEmpty() }

            return PlayerNavigationArgs(
                streamUrl = savedStateHandle.get<String>("streamUrl") ?: "",
                title = textOrNull("title") ?: "",
                streamName = textOrNull("streamName"),
                year = textOrNull("year"),
                headersJson = textOrNull("headers"),
                contentId = savedStateHandle.get<String>("contentId")?.takeIf { it.isNotEmpty() },
                contentType = savedStateHandle.get<String>("contentType")?.takeIf { it.isNotEmpty() },
                contentName = textOrNull("contentName"),
                poster = textOrNull("poster"),
                backdrop = textOrNull("backdrop"),
                logo = textOrNull("logo"),
                videoId = savedStateHandle.get<String>("videoId")?.takeIf { it.isNotEmpty() },
                initialSeason = savedStateHandle.get<String>("season")?.toIntOrNull(),
                initialEpisode = savedStateHandle.get<String>("episode")?.toIntOrNull(),
                initialEpisodeTitle = textOrNull("episodeTitle"),
                bingeGroup = savedStateHandle.get<String>("bingeGroup")?.takeIf { it.isNotEmpty() },
                filename = textOrNull("filename"),
                videoHash = savedStateHandle.get<String>("videoHash")?.takeIf { it.isNotEmpty() },
                videoSize = savedStateHandle.get<String>("videoSize")?.toLongOrNull(),
                runtimeMinutes = savedStateHandle.get<String>("runtimeMinutes")?.toIntOrNull(),
                startFromBeginning = savedStateHandle.get<String>("startFromBeginning")?.toBooleanStrictOrNull() == true,
                addonName = textOrNull("addonName"),
                addonLogo = textOrNull("addonLogo"),
                streamDescription = textOrNull("streamDescription"),
                infoHash = savedStateHandle.get<String>("infoHash")?.takeIf { it.isNotEmpty() },
                fileIdx = savedStateHandle.get<String>("fileIdx")?.toIntOrNull(),
                sourcesJson = textOrNull("sources"),
                contentLanguage = textOrNull("contentLanguage"),
                cloudSessionToken = textOrNull("cloudSessionToken"),
                rememberedAudioLanguage = textOrNull("rememberedAudioLanguage"),
                rememberedAudioName = textOrNull("rememberedAudioName"),
                launchStartedAtMs = savedStateHandle.get<String>("launchStartedAtMs")?.toLongOrNull(),
                profileId = savedStateHandle.get<String>("profileId")?.toIntOrNull(),
                audioDelayMs = savedStateHandle.get<String>("audioDelayMs")?.toIntOrNull(),
                audioDelayLanguage = textOrNull("audioDelayLanguage"),
                fromLinkCache = savedStateHandle.get<String>("fromLinkCache")?.toBooleanStrictOrNull() == true,
                autoPlayNav = savedStateHandle.get<String>("autoPlayNav")?.toBooleanStrictOrNull() == true,
                streamType = textOrNull("streamType"),
                // Re-normalized: the route is restored from saved state.
                clearKeys = textOrNull("clearKeys").toStreamClearKeys()
            )
        }
    }
}
