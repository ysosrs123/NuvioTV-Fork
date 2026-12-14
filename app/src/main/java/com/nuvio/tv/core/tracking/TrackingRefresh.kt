package com.nuvio.tv.core.tracking

enum class TrackingRefreshIntent {
    AUTOMATIC,
    USER_INITIATED,
    INVALIDATED
}

fun resumeRefreshIntent(returnedFromExternalPlayer: Boolean): TrackingRefreshIntent =
    if (returnedFromExternalPlayer) TrackingRefreshIntent.INVALIDATED else TrackingRefreshIntent.AUTOMATIC
