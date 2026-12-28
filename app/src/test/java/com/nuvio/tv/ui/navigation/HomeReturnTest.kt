package com.nuvio.tv.ui.navigation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeReturnTest {
    private val library = Screen.Library.route
    private val home = Screen.Home.route

    @Test
    fun `only a menu page to Home counts`() {
        assertTrue(isMenuPageToHome(library, home))
        assertTrue(isMenuPageToHome(Screen.Settings.route, home))
        assertFalse(isMenuPageToHome(home, library))
        assertFalse(isMenuPageToHome(Screen.Detail.route, home))
        assertFalse(isMenuPageToHome(null, home))
        assertFalse(isMenuPageToHome(library, Screen.Settings.route))
    }

    @Test
    fun `the cut lasts for the move to Home and not for the next one`() {
        val homeReturn = HomeReturn { true }
        homeReturn.movedTo(home)
        assertFalse(homeReturn.cut)
        homeReturn.movedTo(library)
        assertFalse(homeReturn.cut)
        homeReturn.movedTo(home)
        assertTrue(homeReturn.cut)
        homeReturn.movedTo(home)
        assertTrue(homeReturn.cut)
        homeReturn.movedTo(Screen.Detail.route)
        assertFalse(homeReturn.cut)
        homeReturn.movedTo(home)
        assertFalse(homeReturn.cut)
    }

    @Test
    fun `switched off, everything fades as before`() {
        val homeReturn = HomeReturn { false }
        homeReturn.movedTo(library)
        homeReturn.movedTo(home)
        assertFalse(homeReturn.cut)
    }
}
