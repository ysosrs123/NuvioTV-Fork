package com.nuvio.tv.data.repository

/**
 * A ranked row (trending, popular, top) changes order daily, and its rank numbers are only right for the list they came
 * with. Its disk copy is shown before the add-on answers only while it is a few hours old; past that the row waits for
 * the add-on instead of showing yesterday's order, which stays on screen when the refresh never lands.
 */
internal object CatalogDiskFreshness {
    const val RANKED_SERVED_WITHIN_MS = 6L * 60 * 60 * 1000

    private val rankedWord =
        Regex("(^|[^a-z])(trending|trend|popular|popularity|mostpopular|top|toprated|hot|ranked|rank|ranking)([^a-z]|$)")

    /** The catalogue id is what add-ons keep in English; the shown name only helps where the id says nothing. */
    fun isRanked(catalogId: String, catalogName: String): Boolean =
        rankedWord.containsMatchIn(catalogId.lowercase()) || rankedWord.containsMatchIn(catalogName.lowercase())

    fun servedWithinMs(catalogId: String, catalogName: String): Long =
        if (isRanked(catalogId, catalogName)) RANKED_SERVED_WITHIN_MS else CatalogDiskStore.MAX_AGE_MS
}
