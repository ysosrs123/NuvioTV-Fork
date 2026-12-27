package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.tmdb.tmdbDetailsType
import com.nuvio.tv.data.mediaserver.ServerItemRef
import com.nuvio.tv.data.repository.MetaCaller
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Fetches what the details page needs for the title focus rests on, one title at a time. A move of the focus stops it,
 * leaving Home starts nothing more. Main thread only, except [restsOn].
 */
internal class DetailsAhead(
    private val scope: CoroutineScope,
    private val requests: List<suspend (Title) -> Unit>
) {
    data class Title(val type: String, val id: String)

    @Volatile private var resting: Title? = null
    private var homeInFront = true
    private var started = false
    private var job: Job? = null

    /** A Continue watching or Coming up card. Its requests go out together once focus has rested on it for [restMs]. */
    fun onCardSettled(title: Title, restMs: Long) {
        if (title == resting && job?.isActive == true) return
        onFocusMoved()
        if (!homeInFront) return
        resting = title
        job = scope.launch {
            delay(restMs)
            started = true
            requests.forEach { request ->
                launch {
                    try {
                        request(title)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    /** A poster. Its own focus work asks for the details and only wants to know whether focus is still there. */
    fun onPosterSettled(title: Title) {
        if (title == resting) return
        onFocusMoved()
        if (homeInFront) resting = title
    }

    fun onFocusMoved() {
        resting = null
        started = false
        job?.cancel()
        job = null
    }

    /** A request that is under way is left alone: the page just opened may be waiting for the same one. */
    fun setHomeInFront(inFront: Boolean) {
        homeInFront = inFront
        if (inFront) return
        if (started) resting = null else onFocusMoved()
    }

    fun restsOn(title: Title): Boolean = resting == title
}

/** The details as the page asks for them, into the repository's own memory. */
internal suspend fun HomeViewModel.fetchCardDetailsAhead(title: DetailsAhead.Title) {
    if (ServerItemRef.isServerId(title.id)) return
    withContext(Dispatchers.IO + MetaCaller("home-details")) {
        val lookupId = if (title.id.startsWith("tmdb:", ignoreCase = true)) {
            title.id.substringAfter(':').substringBefore(':').toIntOrNull()
                ?.let { tmdbService.tmdbToImdb(it, title.type) }?.takeIf(String::isNotBlank) ?: title.id
        } else title.id
        metaRepository.getMetaFromAllAddons(title.type, lookupId).first { it !is NetworkResult.Loading }
    }
}

/** TMDB's part of the details page. Home's own hero request is a smaller one and does not serve the page. */
internal suspend fun HomeViewModel.fetchTmdbDetailsAhead(title: DetailsAhead.Title) {
    val settings = currentTmdbSettings
    if (!settings.enabled || ServerItemRef.isServerId(title.id)) return
    val type = tmdbDetailsType(title.type) ?: return
    withContext(Dispatchers.IO) {
        try {
            val tmdbId = tmdbService.ensureTmdbId(title.id, type.toApiString()) ?: return@withContext
            tmdbMetadataService.fetchEnrichment(tmdbId, type, settings.language)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }
}
