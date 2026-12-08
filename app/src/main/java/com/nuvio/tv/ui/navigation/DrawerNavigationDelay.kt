package com.nuvio.tv.ui.navigation

// 0 means navigate after DRAWER_NAVIGATION_FRAMES frames instead of waiting for the menu to close.
internal fun drawerNavigationDelayMs(isV2: Boolean, liveBlur: Boolean, closeDurationMs: Int): Long =
    if (isV2 && !liveBlur) 0L else closeDurationMs.toLong() + 32L

internal const val DRAWER_NAVIGATION_FRAMES = 2
