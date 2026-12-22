package com.nuvio.tv.core.player

import android.util.Log
import com.nuvio.tv.core.build.AppFeaturePolicy
import com.nuvio.tv.core.usenet.BuiltInUsenetService
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.local.StreamAutoPlaySource
import com.nuvio.tv.data.local.StreamListSort
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.DebridStreamPreferences
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamDebridCacheState
import com.nuvio.tv.domain.model.indexOfPluginBingeMatch
import com.nuvio.tv.domain.model.scraperIdFromPluginBingeGroup

object StreamAutoPlaySelector {
    private const val TAG = "StreamAutoPlay"

    fun orderAddonStreams(
        streams: List<AddonStreams>,
        installedOrder: List<String>,
        preferredNames: Set<String> = emptySet(),
        firstAddonName: String? = null
    ): List<AddonStreams> {
        if (streams.isEmpty()) return streams
        // The addon being watched goes ahead of every other source, servers and debrid included.
        if (!firstAddonName.isNullOrBlank()) {
            val (first, rest) = streams.partition { isFromAddon(it, firstAddonName) }
            if (first.isNotEmpty()) return first + orderAddonStreams(rest, installedOrder, preferredNames)
        }
        val (servers, rest) = streams.partition { it.addonName in preferredNames || it.isServerGroup() }
        if (servers.isNotEmpty()) {
            val (preferred, others) = servers.partition { it.addonName in preferredNames }
            return preferred + others + orderAddonStreams(rest, installedOrder)
        }

        val addonRankByName = HashMap<String, Int>(installedOrder.size)
        installedOrder.forEachIndexed { index, addonName ->
            if (addonName !in addonRankByName) {
                addonRankByName[addonName] = index
            }
        }

        val (directDebridEntries, remainingEntries) = streams.partition {
            it.streams.any { stream -> stream.isDirectDebrid() }
        }
        if (installedOrder.isEmpty()) return directDebridEntries + remainingEntries
        fun orderName(group: AddonStreams): String =
            if (group.streams.isNotEmpty() && group.streams.all { it.builtInUsenetRank != null }) {
                BuiltInUsenetService.GROUP_NAME
            } else group.addonName
        val (addonEntries, pluginEntries) = remainingEntries.partition { orderName(it) in addonRankByName }
        val orderedAddons = addonEntries.sortedBy { addonRankByName.getValue(orderName(it)) }
        return directDebridEntries + orderedAddons + pluginEntries
    }

    private fun AddonStreams.isServerGroup(): Boolean = streams.any { it.serverTarget != null }

    fun isFromAddon(group: AddonStreams, name: String): Boolean =
        group.addonName == name || group.streams.any { it.addonName == name }

    internal fun isPlayable(stream: Stream): Boolean {
        // External URL streams (e.g. error pages, web links) are not playable,
        // except nuvio:// links, which open a page inside Nuvio.
        if (stream.isExternal()) return stream.externalUrl?.startsWith("nuvio://", ignoreCase = true) == true
        if (stream.serverTarget != null) return true
        when (stream.debridCacheStatus?.state) {
            StreamDebridCacheState.CHECKING,
            StreamDebridCacheState.NOT_CACHED,
            StreamDebridCacheState.UNKNOWN -> return false
            StreamDebridCacheState.CACHED,
            null -> Unit
        }
        return stream.getStreamUrl() != null ||
            stream.isTorrent() ||
            stream.isDirectDebrid() ||
            stream.isUsenet() ||
            // A YouTube id is resolved to a playable URL on the device when the stream is played.
            // Builds without in-app YouTube playback open the watch page instead, an external link.
            (AppFeaturePolicy.youTubeTrailerPlaybackEnabled && stream.youTubeIdToResolve() != null)
    }

    /**
     * The best playable stream of the release [nextFilename] names, from any add-on, and only
     * from [bingeGroup] when one is given. Several add-ons can list the same file, so the matches
     * are ranked rather than taken in list order.
     */
    fun selectByFilename(
        streams: List<Stream>,
        nextFilename: String,
        bingeGroup: String? = null,
        debridStreamPreferences: DebridStreamPreferences? = null
    ): Stream? {
        val matches = streams.filter { stream ->
            !stream.isExternal() &&
                (bingeGroup == null || stream.behaviorHints?.bingeGroup == bingeGroup) &&
                FilenameEpisodeMatcher.matches(stream.behaviorHints?.filename, nextFilename) &&
                isPlayable(stream)
        }
        return StreamQualityRank.rank(matches, debridStreamPreferences).firstOrNull()
    }

    /**
     * Exact binge group for addons. For a local plugin, the stream whose identity tokens
     * still match after the next episode's own shared words are removed.
     * Only playable streams are considered, matching the autoplay selector.
     */
    fun selectBingeGroupMatch(streams: List<Stream>, targetBingeGroup: String): Stream? {
        if (targetBingeGroup.isBlank()) return null
        val playableStreams = streams.filter { !it.isExternal() && isPlayable(it) }
        if (playableStreams.isEmpty()) return null

        val exact = playableStreams.firstOrNull { it.behaviorHints?.bingeGroup == targetBingeGroup }
        if (exact != null) return exact
        if (scraperIdFromPluginBingeGroup(targetBingeGroup) == null) return null

        val index = indexOfPluginBingeMatch(
            targetBingeGroup,
            playableStreams.map { it.behaviorHints?.bingeGroup }
        )
        return index?.let { playableStreams[it] }
    }

    /**
     * Filename and info-hash binge matches run as soon as a stream arrives, before a
     * torrent's debrid check finishes. Addon groups stay an exact string and are not
     * required to be playable yet. Plugin groups fall back to identity tokens, and
     * that fallback only considers streams that are already playable.
     */
    fun selectEarlyBingeGroupMatch(streams: List<Stream>, targetBingeGroup: String): Stream? {
        if (targetBingeGroup.isBlank()) return null
        val visible = streams.filter { !it.isExternal() }
        val exact = visible.firstOrNull { it.behaviorHints?.bingeGroup == targetBingeGroup }
        if (exact != null) return exact
        if (scraperIdFromPluginBingeGroup(targetBingeGroup) == null) return null
        return selectBingeGroupMatch(visible, targetBingeGroup)
    }

    fun selectAutoPlayStream(
        streams: List<Stream>,
        mode: StreamAutoPlayMode,
        regexPattern: String,
        source: StreamAutoPlaySource,
        installedAddonNames: Set<String>,
        selectedAddons: Set<String>,
        selectedPlugins: Set<String>,
        preferredBingeGroup: String? = null,
        preferBingeGroupInSelection: Boolean = false,
        bingeGroupOnly: Boolean = false,
        debridStreamPreferences: DebridStreamPreferences? = null,
        listSort: StreamListSort = StreamListSort.SOURCE_ORDER
    ): Stream? {
        if (streams.isEmpty()) return null

        val effectiveSource = if (!AppFeaturePolicy.pluginsEnabled && source == StreamAutoPlaySource.ENABLED_PLUGINS_ONLY) {
            StreamAutoPlaySource.INSTALLED_ADDONS_ONLY
        } else {
            source
        }

        // Built-in Usenet is a source the user set up like an addon, not a plugin.
        fun sourceName(stream: Stream) =
            if (stream.builtInUsenetRank != null) BuiltInUsenetService.GROUP_NAME else stream.addonName
        fun isAddonStream(stream: Stream) =
            sourceName(stream) in installedAddonNames || sourceName(stream) == BuiltInUsenetService.GROUP_NAME
        val sourceScopedStreams = when (effectiveSource) {
            StreamAutoPlaySource.ALL_SOURCES -> streams
            StreamAutoPlaySource.INSTALLED_ADDONS_ONLY -> streams.filter { it.serverTarget != null || isAddonStream(it) }
            StreamAutoPlaySource.ENABLED_PLUGINS_ONLY -> streams.filter { it.serverTarget != null || !isAddonStream(it) }
        }
        // Media servers stay in every scope and follow the allowed sources list, which Plugins only does not show.
        val candidateStreams = sourceScopedStreams.filter { stream ->
            if (stream.serverTarget != null) {
                effectiveSource == StreamAutoPlaySource.ENABLED_PLUGINS_ONLY ||
                    selectedAddons.isEmpty() || stream.addonName in selectedAddons
            } else if (isAddonStream(stream)) {
                selectedAddons.isEmpty() || sourceName(stream) in selectedAddons
            } else {
                selectedPlugins.isEmpty() || stream.addonName in selectedPlugins
            }
        }
        // Binge group matching takes priority over mode and source filters — even in MANUAL mode,
        // a persisted binge group should auto-play without showing the picker.
        // Search ALL streams, not just candidateStreams, since binge group reuse should
        // not be limited by autoplay source/addon selection filters. An installed-addons-only
        // filter would otherwise drop a plugin result set and open the sidebar.
        val targetBingeGroup = preferredBingeGroup?.trim().orEmpty()
        if (preferBingeGroupInSelection && targetBingeGroup.isNotEmpty()) {
            val bingeGroupMatches = streams.filter { stream ->
                !stream.isExternal() &&
                    stream.behaviorHints?.bingeGroup == targetBingeGroup &&
                    isPlayable(stream)
            }
            val bingeGroupMatch = if (mode == StreamAutoPlayMode.QUALITY_RANK && bingeGroupMatches.size > 1) {
                StreamQualityRank.rank(bingeGroupMatches, debridStreamPreferences).firstOrNull()
            } else {
                selectBingeGroupMatch(streams, targetBingeGroup)
            }
            if (bingeGroupMatch != null) return bingeGroupMatch
            // When bingeGroupOnly is set (MANUAL mode with only binge-group
            // preference enabled), don't fall back to a non-matching stream —
            // return null so the caller shows the stream picker instead.
            if (bingeGroupOnly) return null
        }

        if (bingeGroupOnly) return null

        if (candidateStreams.isEmpty()) return null

        if (mode == StreamAutoPlayMode.MANUAL) return null

        return selectByMode(candidateStreams, mode, regexPattern, debridStreamPreferences, listSort)
    }

    internal fun exclusionRegex(words: List<String>): Regex? {
        if (words.isEmpty()) return null
        return runCatching { Regex("\\b(${words.joinToString("|")})\\b", RegexOption.IGNORE_CASE) }
            .onFailure { Log.w(TAG, "Auto play exclusion words skipped: ${it.javaClass.simpleName}") }
            .getOrNull()
    }

    private fun selectByMode(
        candidateStreams: List<Stream>,
        mode: StreamAutoPlayMode,
        regexPattern: String,
        debridStreamPreferences: DebridStreamPreferences?,
        listSort: StreamListSort
    ): Stream? {
        return when (mode) {
            StreamAutoPlayMode.MANUAL -> null
            StreamAutoPlayMode.FIRST_STREAM ->
                StreamListOrder.firstShown(
                    candidateStreams.filter { isPlayable(it) },
                    debridStreamPreferences,
                    listSort
                )
            StreamAutoPlayMode.QUALITY_RANK ->
                StreamQualityRank.rank(candidateStreams.filter { isPlayable(it) }, debridStreamPreferences).firstOrNull()
            StreamAutoPlayMode.REGEX_MATCH -> {
                val pattern = regexPattern.trim()

                // Try to compile the user regex
                val userRegex = runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull()
                if (userRegex == null) return null

                // Auto-extract exclusion patterns from negative lookaheads
                val exclusionMatches = Regex("\\(\\?![^)]*?\\(([^)]+)\\)").findAll(pattern)

                val exclusionWords = exclusionMatches
                    .flatMap { match -> match.groupValues[1].split("|") }
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .toList()

                val excludeRegex = exclusionRegex(exclusionWords)

                // 1. Build list of ALL regex‑matching streams
                val matchingStreams = candidateStreams.filter { stream ->
                    if (!isPlayable(stream)) return@filter false

                    val searchableText = buildString {
                        append(stream.addonName).append(' ')
                        append(stream.name.orEmpty()).append(' ')
                        append(stream.title.orEmpty()).append(' ')
                        append(stream.description.orEmpty()).append(' ')
                        append(stream.getStreamUrl().orEmpty())
                        if (stream.isTorrent()) append(' ').append(stream.infoHash.orEmpty())
                        if (stream.serverTarget != null) append(' ').append(stream.behaviorHints?.filename.orEmpty())
                    }

                    // Must match include pattern
                    if (!userRegex.containsMatchIn(searchableText)) return@filter false

                    // Must NOT match exclusion pattern
                    if (excludeRegex != null && excludeRegex.containsMatchIn(searchableText)) {
                        return@filter false
                    }

                    true
                }

                if (matchingStreams.isEmpty()) return null
                matchingStreams.firstOrNull { isPlayable(it) }
            }

        }
    }
}
