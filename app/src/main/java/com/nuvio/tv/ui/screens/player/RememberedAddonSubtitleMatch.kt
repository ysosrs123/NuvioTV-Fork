package com.nuvio.tv.ui.screens.player

internal enum class RememberedAddonMatchKind { EXACT, SAME_ADDON_LANGUAGE, ANY_ADDON_LANGUAGE }

internal object RememberedAddonSubtitleMatch {
    /**
     * Add-on subtitle ids change from one episode to the next, so after the exact pick the same
     * add-on in the same language is tried, then any add-on in that language.
     */
    fun <T> find(
        pool: List<T>,
        addonName: String,
        id: String,
        language: String,
        allowLanguageMatch: Boolean,
        addonOf: (T) -> String,
        idOf: (T) -> String,
        languageMatches: (T, String) -> Boolean,
        isStreamProvided: (T) -> Boolean = { false },
        rememberedText: String = "",
        textOf: (T) -> String = { "" }
    ): Pair<T, RememberedAddonMatchKind>? {
        pool.firstOrNull { addonOf(it) == addonName && idOf(it) == id }
            ?.let { return it to RememberedAddonMatchKind.EXACT }
        if (!allowLanguageMatch || language.isBlank()) return null
        val wantedFlags = variantFlags(rememberedText)
        fun pick(test: (T) -> Boolean): T? =
            pool.firstOrNull { test(it) && variantFlags(textOf(it)) == wantedFlags } ?: pool.firstOrNull(test)
        pick { addonOf(it) == addonName && languageMatches(it, language) }
            ?.let { return it to RememberedAddonMatchKind.SAME_ADDON_LANGUAGE }
        val any = pick { !isStreamProvided(it) && languageMatches(it, language) }
            ?: pick { languageMatches(it, language) }
        any?.let { return it to RememberedAddonMatchKind.ANY_ADDON_LANGUAGE }
        return null
    }

    private val FORCED = Regex("(?i)(^|[^a-z])forced([^a-z]|$)")
    private val SDH = Regex("(?i)(^|[^a-z])(sdh|cc)([^a-z]|$)|hearing")

    /** Forced and SDH markers read from an add-on subtitle's id, address or label. */
    internal fun variantFlags(text: String): Int =
        (if (FORCED.containsMatchIn(text)) 1 else 0) or (if (SDH.containsMatchIn(text)) 2 else 0)
}
