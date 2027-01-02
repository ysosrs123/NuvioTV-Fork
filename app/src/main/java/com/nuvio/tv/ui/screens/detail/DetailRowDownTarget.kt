package com.nuvio.tv.ui.screens.detail

internal enum class DetailRow {
    CAST,
    MORE_LIKE_THIS,
    TRAILER,
    COLLECTION_TAB,
    RATINGS,
    COLLECTION_SPLIT
}

internal sealed interface DetailDownTarget {
    object SPLIT_COLLECTION : DetailDownTarget
    object COMMENTS_MODE_BUTTON : DetailDownTarget
    object COMMENTS_ROW_ENTRY : DetailDownTarget
    object COMMENTS_RETRY : DetailDownTarget
    object STUDIOS : DetailDownTarget
    object NONE : DetailDownTarget
}

internal fun resolveDetailRowDownTarget(
    row: DetailRow,
    splitCollectionVisible: Boolean,
    commentsVisible: Boolean,
    canToggleEpisodeComments: Boolean,
    commentsNonEmpty: Boolean,
    commentsError: Boolean = false,
    studiosVisible: Boolean = false
): DetailDownTarget {
    if (row != DetailRow.COLLECTION_SPLIT && splitCollectionVisible) {
        return DetailDownTarget.SPLIT_COLLECTION
    }
    if (commentsVisible) {
        if (canToggleEpisodeComments) return DetailDownTarget.COMMENTS_MODE_BUTTON
        if (commentsNonEmpty) return DetailDownTarget.COMMENTS_ROW_ENTRY
        if (commentsError) return DetailDownTarget.COMMENTS_RETRY
    }
    if (studiosVisible) return DetailDownTarget.STUDIOS
    return DetailDownTarget.NONE
}
