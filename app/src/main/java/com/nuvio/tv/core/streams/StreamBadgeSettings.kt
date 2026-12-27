package com.nuvio.tv.core.streams

data class StreamBadgeSettings(
    val rules: StreamBadgeRules = StreamBadgeRules(),
    val showFileSizeBadges: Boolean = true,
    val showAddonLogo: Boolean = true,
    val badgePlacement: StreamBadgePlacement = StreamBadgePlacement.BOTTOM,
    val showInPlayer: Boolean = true,
    val playerBadgeSource: String = "",
    /** True: the same facts in the same place on every source card. False: each add-on's own text. Null: tidy, but text the viewer set up stays. */
    val tidyCards: Boolean? = null
) {
    val showsTidyCards: Boolean get() = tidyCards ?: true
}

enum class StreamBadgePlacement {
    TOP,
    BOTTOM
}
