package com.nuvio.tv.ui.screens.detail

import org.junit.Assert.assertEquals
import org.junit.Test

class DetailRowDownTargetTest {
    private val tabbedRows = listOf(
        DetailRow.CAST,
        DetailRow.MORE_LIKE_THIS,
        DetailRow.TRAILER,
        DetailRow.COLLECTION_TAB,
        DetailRow.RATINGS
    )

    @Test
    fun `tabbed rows target split collection when split collection is visible`() {
        tabbedRows.forEach { row ->
            assertEquals(
                DetailDownTarget.SPLIT_COLLECTION,
                resolve(
                    row = row,
                    splitCollectionVisible = true,
                    commentsVisible = true,
                    canToggleEpisodeComments = false,
                    commentsNonEmpty = true
                )
            )
        }
    }

    @Test
    fun `tabbed rows target comments mode button for series with episodes with empty or nonempty comments`() {
        tabbedRows.forEach { row ->
            listOf(true, false).forEach { nonEmpty ->
                assertEquals(
                    DetailDownTarget.COMMENTS_MODE_BUTTON,
                    resolve(
                        row = row,
                        splitCollectionVisible = false,
                        commentsVisible = true,
                        canToggleEpisodeComments = true,
                        commentsNonEmpty = nonEmpty
                    )
                )
            }
        }
    }

    @Test
    fun `tabbed rows target comment row entry when comments are nonempty and episode toggle is unavailable`() {
        tabbedRows.forEach { row ->
            assertEquals(
                DetailDownTarget.COMMENTS_ROW_ENTRY,
                resolve(
                    row = row,
                    splitCollectionVisible = false,
                    commentsVisible = true,
                    canToggleEpisodeComments = false,
                    commentsNonEmpty = true
                )
            )
        }
    }

    @Test
    fun `tabbed rows target nothing when comments are not visible even with episode toggle`() {
        tabbedRows.forEach { row ->
            assertEquals(
                DetailDownTarget.NONE,
                resolve(
                    row = row,
                    splitCollectionVisible = false,
                    commentsVisible = false,
                    canToggleEpisodeComments = true,
                    commentsNonEmpty = true
                )
            )
        }
    }

    @Test
    fun `tabbed rows target nothing when comments are empty loading or error without episode toggle`() {
        tabbedRows.forEach { row ->
            assertEquals(
                DetailDownTarget.NONE,
                resolve(
                    row = row,
                    splitCollectionVisible = false,
                    commentsVisible = true,
                    canToggleEpisodeComments = false,
                    commentsNonEmpty = false
                )
            )
        }
    }

    @Test
    fun `collection split targets comments mode button for series with episodes`() {
        assertEquals(
            DetailDownTarget.COMMENTS_MODE_BUTTON,
            resolve(
                row = DetailRow.COLLECTION_SPLIT,
                splitCollectionVisible = true,
                commentsVisible = true,
                canToggleEpisodeComments = true,
                commentsNonEmpty = true
            )
        )
    }

    @Test
    fun `collection split targets comment row entry when comments are nonempty and toggle unavailable`() {
        assertEquals(
            DetailDownTarget.COMMENTS_ROW_ENTRY,
            resolve(
                row = DetailRow.COLLECTION_SPLIT,
                splitCollectionVisible = true,
                commentsVisible = true,
                canToggleEpisodeComments = false,
                commentsNonEmpty = true
            )
        )
    }

    @Test
    fun `collection split targets nothing when comments are empty`() {
        assertEquals(
            DetailDownTarget.NONE,
            resolve(
                row = DetailRow.COLLECTION_SPLIT,
                splitCollectionVisible = true,
                commentsVisible = true,
                canToggleEpisodeComments = false,
                commentsNonEmpty = false
            )
        )
    }

    @Test
    fun `collection tab defensively targets split collection when split visible`() {
        assertEquals(
            DetailDownTarget.SPLIT_COLLECTION,
            resolve(
                row = DetailRow.COLLECTION_TAB,
                splitCollectionVisible = true,
                commentsVisible = true,
                canToggleEpisodeComments = false,
                commentsNonEmpty = true
            )
        )
    }

    private fun resolve(
        row: DetailRow,
        splitCollectionVisible: Boolean,
        commentsVisible: Boolean,
        canToggleEpisodeComments: Boolean,
        commentsNonEmpty: Boolean
    ): DetailDownTarget = resolveDetailRowDownTarget(
        row = row,
        splitCollectionVisible = splitCollectionVisible,
        commentsVisible = commentsVisible,
        canToggleEpisodeComments = canToggleEpisodeComments,
        commentsNonEmpty = commentsNonEmpty
    )
}
