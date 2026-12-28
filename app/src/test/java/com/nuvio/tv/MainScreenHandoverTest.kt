package com.nuvio.tv

import androidx.navigation.navOptions
import com.nuvio.tv.ui.navigation.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainScreenHandoverTest {

    @Test
    fun `no other screen open keeps the new one`() {
        assertEquals(Handover.Keep, planHandover(restored = false, alreadyHandedOver = false, open = emptyList()))
    }

    @Test
    fun `a TV channel card over the icon's screen in the same task goes to that screen`() {
        val plan = planHandover(
            restored = false,
            alreadyHandedOver = false,
            open = listOf(OpenScreen(sameTask = true, taskRoot = true, enabled = true))
        )

        assertEquals(Handover.SendTo(0), plan)
    }

    @Test
    fun `a link opened in another app's task goes to the screen that roots the app's own task`() {
        val plan = planHandover(
            restored = false,
            alreadyHandedOver = false,
            open = listOf(OpenScreen(sameTask = false, taskRoot = true, enabled = true))
        )

        assertEquals(Handover.SendTo(0), plan)
    }

    @Test
    fun `a screen sitting inside another app's task is not a target`() {
        val plan = planHandover(
            restored = false,
            alreadyHandedOver = false,
            open = listOf(OpenScreen(sameTask = false, taskRoot = false, enabled = true))
        )

        assertEquals(Handover.Keep, plan)
    }

    @Test
    fun `the screen in the same task wins over one rooting another task`() {
        val plan = planHandover(
            restored = false,
            alreadyHandedOver = false,
            open = listOf(
                OpenScreen(sameTask = false, taskRoot = true, enabled = true),
                OpenScreen(sameTask = true, taskRoot = false, enabled = true)
            )
        )

        assertEquals(Handover.SendTo(1), plan)
    }

    @Test
    fun `a screen of a switched-off icon is closed and the new one stays`() {
        val plan = planHandover(
            restored = false,
            alreadyHandedOver = false,
            open = listOf(OpenScreen(sameTask = true, taskRoot = true, enabled = false))
        )

        assertEquals(Handover.CloseOthers(listOf(0)), plan)
    }

    @Test
    fun `a screen Android restores is never handed over`() {
        val plan = planHandover(
            restored = true,
            alreadyHandedOver = false,
            open = listOf(OpenScreen(sameTask = true, taskRoot = true, enabled = true))
        )

        assertEquals(Handover.Keep, plan)
    }

    @Test
    fun `an intent that was already handed over once is not passed on again`() {
        val plan = planHandover(
            restored = false,
            alreadyHandedOver = true,
            open = listOf(OpenScreen(sameTask = true, taskRoot = true, enabled = true))
        )

        assertEquals(Handover.Keep, plan)
    }

    @Test
    fun `a details link over another title's details page opens the new title`() {
        assertFalse(detailLinkAlreadyShown(Screen.Detail.route, "tt12042730", "movie", "tt0133093", "movie"))
    }

    @Test
    fun `a details link from Home opens the title`() {
        assertFalse(detailLinkAlreadyShown(Screen.Home.route, null, null, "tt0133093", "movie"))
    }

    @Test
    fun `a details link for the page already on top opens nothing new`() {
        assertTrue(detailLinkAlreadyShown(Screen.Detail.route, "tt0133093", "Movie", "tt0133093", "movie"))
    }

    @Test
    fun `the same id of another type is a different page`() {
        assertFalse(detailLinkAlreadyShown(Screen.Detail.route, "tt0133093", "series", "tt0133093", "movie"))
    }

    @Test
    fun `a link over an open film closes its player`() {
        val options = navOptions { closePlayer(open = true) }
        assertEquals(Screen.Player.route, options.popUpToRoute)
        assertTrue(options.isPopUpToInclusive())
    }

    @Test
    fun `a link without a film open closes nothing`() {
        assertEquals(null, navOptions { closePlayer(open = false) }.popUpToRoute)
    }
}
