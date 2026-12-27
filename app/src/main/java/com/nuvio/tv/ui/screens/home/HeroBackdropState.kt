package com.nuvio.tv.ui.screens.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nuvio.tv.core.poster.isPosterUrl
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.isPlaceholder
import com.nuvio.tv.domain.model.isStableItemKeyOf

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

    private var openingFacts: Triple<String, String, OpeningFacts>? = null

    /** What the list knew about the title just opened, once; null when another title was opened. */
    fun takeOpeningFacts(id: String, type: String): OpeningFacts? {
        val facts = openingFacts
        openingFacts = null
        return facts?.takeIf { it.first == id && it.second == type }?.third
    }

    private var heightText: Triple<String, String, String>? = null

    /**
     * The words a list has for the title it opens. They may be in another language than the page's, so they only
     * say how much room a synopsis needs and are never shown.
     */
    fun planHeightWith(id: String, type: String, description: String?) {
        heightText = description?.takeIf(String::isNotBlank)?.let { Triple(id, type, it) }
    }

    /** The text of [planHeightWith] for the title just opened, once; null when another title was opened. */
    fun takeHeightText(id: String, type: String): String? {
        val text = heightText
        heightText = null
        return text?.takeIf { it.first == id && it.second == type }?.third
    }

    fun updateForTitle(
        id: String,
        type: String,
        url: String?,
        logoUrl: String? = null,
        description: String? = null,
        facts: OpeningFacts? = null
    ) {
        update(url)
        openingFacts = facts?.takeIf { it.name.isNotBlank() }?.let { Triple(id, type, it) }
        openingText = description?.takeIf(String::isNotBlank)?.let { Triple(id, type, it) }
        selectedTitle = id to type
        selectedLogoUrl = logoUrl?.takeIf(String::isNotBlank)
        selectPageArtwork("$type:$id", url)
    }

    /**
     * A Continue watching or Coming up card opens its title: the picture Home shows for it, else the card's own.
     * [opening] is what is known about the title itself.
     */
    internal fun updateForCard(item: ContinueWatchingItem, opening: Pair<OpeningFacts, String?>? = null) {
        val shown = shownFor(item.contentId(), item.contentType()) { it == item.heroOwnerKey() }
        val (backdrop, logo, name) = when (item) {
            is ContinueWatchingItem.InProgress -> Triple(item.progress.backdrop, item.progress.logo, item.progress.name)
            is ContinueWatchingItem.NextUp -> Triple(item.info.backdrop, item.info.logo, item.info.name)
        }
        // The words on these cards are about the episode, so only the title's own description is handed over.
        updateForTitle(
            item.contentId(), item.contentType(), shown ?: backdrop, logo, opening?.second, opening?.first ?: OpeningFacts(name)
        )
    }

    /**
     * A poster opens its title: the picture Home shows for it, else its own backdrop, [enriched] first. A portrait
     * poster is never one, the page would keep it. [ownerKey] is the card's key where the caller knows it.
     */
    internal fun updateForPoster(
        item: MetaPreview,
        ownerKey: String? = null,
        enriched: MetaPreview? = null,
        description: String? = null
    ) {
        val shown = shownFor(item.id, item.apiType) { key ->
            if (ownerKey != null) key == ownerKey else isStableItemKeyOf(key, item.apiType, item.id)
        }?.takeUnless { item.isPosterUrl(it) }
        updateForTitle(
            item.id, item.apiType, shown ?: enriched?.ownBackdrop() ?: item.ownBackdrop(),
            enriched?.logo ?: item.logo, description, item.openingFacts(enriched)
        )
    }

    /** The picture on screen when it is this title's: its card's, or its own page's just after Back. */
    private inline fun shownFor(id: String, type: String, isCard: (String) -> Boolean): String? =
        pageArtwork.takeIf { page -> page.ownerKey?.let { it == "$type:$id" || isCard(it) } == true }?.url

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
        openingFacts = null
        heightText = null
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

private fun MetaPreview.ownBackdrop(): String? = backdropUrl?.takeUnless { it.isBlank() || it.isPlaceholder() || isPosterUrl(it) }

/** Opens a poster's title from the add-on at the given address, its picture handed to the page first. */
internal fun posterOpener(onNavigateToDetail: (String, String, String) -> Unit): (MetaPreview, String) -> Unit = { item, addonBaseUrl ->
    HeroBackdropState.updateForPoster(item)
    onNavigateToDetail(item.id, item.apiType, addonBaseUrl)
}

/** As [posterOpener] for a row that only reports the id and type of the poster pressed. */
internal fun rowPosterOpener(
    items: List<MetaPreview>,
    onNavigateToDetail: (String, String, String) -> Unit
): (String, String, String) -> Unit = { id, type, addonBaseUrl ->
    items.firstOrNull { it.id == id && it.apiType == type }?.let { HeroBackdropState.updateForPoster(it) }
    onNavigateToDetail(id, type, addonBaseUrl)
}

/** Opens the title of a Coming up card. Its picture goes to the page first, so the page never starts black. */
internal fun comingUpOpener(onNavigateToDetail: (String, String, String) -> Unit): (ContinueWatchingItem) -> Unit = { item ->
    if (item is ContinueWatchingItem.NextUp) {
        HeroBackdropState.updateForCard(item)
        onNavigateToDetail(item.info.contentId, item.info.contentType, "")
    }
}
