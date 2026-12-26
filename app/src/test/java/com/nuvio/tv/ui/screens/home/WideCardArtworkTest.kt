package com.nuvio.tv.ui.screens.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WideCardArtworkTest {
    private val artwork = WideCardArtwork()

    @Test
    fun `the wide picture stays until the card has closed`() {
        assertFalse(artwork.shows(expanded = false, widthMoving = false))
        assertTrue(artwork.shows(expanded = true, widthMoving = true))
        assertTrue(artwork.shows(expanded = true, widthMoving = false))
        assertTrue(artwork.shows(expanded = false, widthMoving = true))
        assertTrue(artwork.shows(expanded = false, widthMoving = true))
        assertFalse(artwork.shows(expanded = false, widthMoving = false))
    }

    @Test
    fun `a card that opens again while closing keeps the wide picture`() {
        artwork.shows(expanded = true, widthMoving = true)
        assertTrue(artwork.shows(expanded = false, widthMoving = true))
        assertTrue(artwork.shows(expanded = true, widthMoving = true))
    }

    @Test
    fun `a poster size change never shows the wide picture`() {
        assertFalse(artwork.shows(expanded = false, widthMoving = true))
        assertFalse(artwork.shows(expanded = false, widthMoving = false))
    }

    @Test
    fun `a card that is as wide open as closed goes back at once`() {
        assertTrue(artwork.shows(expanded = true, widthMoving = false))
        assertFalse(artwork.shows(expanded = false, widthMoving = false))
    }
}
