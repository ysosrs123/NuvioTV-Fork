package com.nuvio.tv.ui.screens.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

data class PageHeroArtwork(val ownerKey: String?, val url: String?, val generation: Long)

data class TitleHeroArtwork(val backdropUrl: String?, val logoUrl: String?)

object HeroBackdropState {
    var pageArtwork by mutableStateOf(PageHeroArtwork(null, null, 0))
        private set

    /** Counts pages choosing their picture, the same one again included. */
    var pageSelections by mutableStateOf(0)
        private set

    fun selectPageArtwork(ownerKey: String?, url: String?): PageHeroArtwork {
        androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation { pageSelections++ }
        val cleanUrl = url?.takeIf(String::isNotBlank)
        if (pageArtwork.ownerKey != ownerKey || pageArtwork.url != cleanUrl) {
            pageArtwork = PageHeroArtwork(ownerKey, cleanUrl, pageArtwork.generation + 1)
        }
        return pageArtwork
    }

    fun recordDisplayedArtwork(selection: PageHeroArtwork, url: String) {
        if (pageArtwork == selection) lastDisplayedUrl = url
    }

    @Volatile
    var currentHeroBackdropUrl: String? = null
        private set

    /** Last backdrop URL that was actually displayed — survives navigation for seamless back transitions. */
    @Volatile
    var lastDisplayedUrl: String? = null

    private var selectedTitle: Pair<String, String>? = null
    private var selectedLogoUrl: String? = null

    private var openingText: Triple<String, String, String>? = null

    /** The description Home showed for the title just opened, once; null when another title was opened. */
    fun takeOpeningText(id: String, type: String): String? {
        val text = openingText
        openingText = null
        return text?.takeIf { it.first == id && it.second == type }?.third
    }

    fun updateForTitle(id: String, type: String, url: String?, logoUrl: String? = null, description: String? = null) {
        update(url)
        openingText = description?.takeIf(String::isNotBlank)?.let { Triple(id, type, it) }
        selectedTitle = id to type
        selectedLogoUrl = logoUrl?.takeIf(String::isNotBlank)
        selectPageArtwork("$type:$id", url)
    }

    fun consumeForTitle(id: String, type: String): String? =
        consumeArtworkForTitle(id, type)?.backdropUrl

    fun consumeArtworkForTitle(id: String, type: String): TitleHeroArtwork? {
        val matches = selectedTitle == (id to type)
        val artwork = TitleHeroArtwork(currentHeroBackdropUrl, selectedLogoUrl)
        consumeAndClear()
        return artwork.takeIf { matches }
    }

    fun update(url: String?) {
        selectedTitle = null
        selectedLogoUrl = null
        currentHeroBackdropUrl = url
        selectPageArtwork(null, url)
        if (!url.isNullOrBlank()) {
            lastDisplayedUrl = url
        }
    }

    /**
     * Forgets the hero, title handoff and page pictures when a Home session ends or starts, and
     * when the active profile changes while Home lives. The Modern hero seeds a newly composed Home
     * with [lastDisplayedUrl] and pages draw [pageArtwork] behind themselves, so a picture left over
     * from another profile would sit under that profile's rows.
     */
    fun reset() {
        currentHeroBackdropUrl = null
        lastDisplayedUrl = null
        openingText = null
        selectedTitle = null
        selectedLogoUrl = null
        if (pageArtwork.ownerKey != null || pageArtwork.url != null) {
            pageArtwork = PageHeroArtwork(null, null, pageArtwork.generation + 1)
        }
    }

    fun consumeAndClear(): String? {
        val url = currentHeroBackdropUrl
        currentHeroBackdropUrl = null
        selectedTitle = null
        selectedLogoUrl = null
        return url
    }
}
