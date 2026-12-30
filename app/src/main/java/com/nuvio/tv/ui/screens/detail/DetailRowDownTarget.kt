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
    object NONE : DetailDownTarget
}

internal fun resolveDetailRowDownTarget(
    row: DetailRow,
    splitCollectionVisible: Boolean,
    commentsVisible: Boolean,
    canToggleEpisodeComments: Boolean,
    commentsNonEmpty: Boolean
): DetailDownTarget {
    if (row != DetailRow.COLLECTION_SPLIT && splitCollectionVisible) {
        return DetailDownTarget.SPLIT_COLLECTION
    }
    if (!commentsVisible) return DetailDownTarget.NONE
    if (canToggleEpisodeComments) return DetailDownTarget.COMMENTS_MODE_BUTTON
    if (commentsNonEmpty) return DetailDownTarget.COMMENTS_ROW_ENTRY
    return DetailDownTarget.NONE
}
