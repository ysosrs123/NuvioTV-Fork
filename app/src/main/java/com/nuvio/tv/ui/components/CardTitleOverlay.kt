package com.nuvio.tv.ui.components

/**
 * Whether a card draws its own logo, title and shade over the artwork or trailer.
 * Artwork that already carries the title gets no second one, but a trailer covers that artwork,
 * so over a trailer the switch decides.
 */
internal fun cardTitleOverlayVisible(
    artworkCarriesTitle: Boolean,
    trailerShowing: Boolean,
    logoOverTrailer: Boolean
): Boolean = when {
    trailerShowing -> logoOverTrailer
    artworkCarriesTitle -> false
    else -> true
}
