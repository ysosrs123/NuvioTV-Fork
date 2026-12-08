package com.nuvio.tv.ui.screens.detail

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailReturnSecondaryContentTest {
    @Test
    fun `fresh page waits for the hero before showing rows`() {
        assertFalse(detailSecondaryContentShown(false, false, false))
    }

    @Test
    fun `return from the player shows rows at once`() {
        assertTrue(detailSecondaryContentShown(false, true, false))
    }

    @Test
    fun `rows stay after the return request is consumed before the hero presented`() {
        assertTrue(detailSecondaryContentShown(false, false, true))
    }

    @Test
    fun `rows show once the hero has presented`() {
        assertTrue(detailSecondaryContentShown(true, false, false))
    }
}
