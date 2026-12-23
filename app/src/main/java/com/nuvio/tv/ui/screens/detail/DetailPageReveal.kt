package com.nuvio.tv.ui.screens.detail

/**
 * Shrinks a reveal span to the viewport height. The end goes first, then the start, but never past [mustEnd],
 * so the part that holds focus stays whole.
 */
internal fun fitRevealSpan(start: Float, end: Float, mustEnd: Float, viewport: Float): ClosedFloatingPointRange<Float> {
    if (viewport <= 0f || end - start <= viewport) return start..end
    val fittedEnd = minOf(end, maxOf(mustEnd, start + viewport))
    val fittedStart = maxOf(start, fittedEnd - viewport)
    return fittedStart..fittedEnd
}

/**
 * How far down a vertical move onto an episode card must show. With the synopsis block under the row it is the
 * end of the block, so the block stays readable and the season row above gives way, but the card top always stays.
 */
internal fun episodeRowMustEnd(cardTop: Float, cardBottom: Float, rowBottom: Float, blockShown: Boolean, viewport: Float): Float {
    if (!blockShown || viewport <= 0f) return cardBottom
    return maxOf(cardBottom, minOf(rowBottom, cardTop + viewport))
}

/** An item that fits the viewport is never scrolled partly out of it. */
internal fun keepFittingItemInView(distance: Float, offset: Float, size: Float, containerSize: Float): Float {
    if (containerSize <= 0f || size <= 0f || size > containerSize) return distance
    return distance.coerceIn(offset + size - containerSize, offset)
}

/** The end of the hero to show for Up or Down when the page has nothing to focus below it. */
internal enum class HeroEdge { TOP, BOTTOM }

/**
 * Rows under a long synopsis can lie below the screen. With a section below, focus brings them in; without one
 * Down shows them and Up goes back. The first Down from the buttons belongs to Read more when there is one.
 */
internal fun heroEdgeFor(
    down: Boolean,
    nothingBelow: Boolean,
    onButtons: Boolean,
    readMore: Boolean,
    canScrollDown: Boolean,
    scrolled: Boolean
): HeroEdge? = when {
    !nothingBelow -> null
    down -> HeroEdge.BOTTOM.takeIf { canScrollDown && !(onButtons && readMore) }
    else -> HeroEdge.TOP.takeIf { scrolled && onButtons }
}
