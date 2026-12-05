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

/** An item that fits the viewport is never scrolled partly out of it. */
internal fun keepFittingItemInView(distance: Float, offset: Float, size: Float, containerSize: Float): Float {
    if (containerSize <= 0f || size <= 0f || size > containerSize) return distance
    return distance.coerceIn(offset + size - containerSize, offset)
}
