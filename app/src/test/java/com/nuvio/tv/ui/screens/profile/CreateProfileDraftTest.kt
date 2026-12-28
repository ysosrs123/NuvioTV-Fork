package com.nuvio.tv.ui.screens.profile

import com.nuvio.tv.core.ratinglimit.RatingLimit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class CreateProfileDraftTest {

    @Test
    fun `a limit asks for the main PIN, or sets it when there is none`() {
        assertEquals(CreateStep.ENTER_PIN, createStep(RatingLimit.PG, pinGiven = false, ownerHasPin = true))
        assertEquals(CreateStep.SET_PIN, createStep(RatingLimit.PG, pinGiven = false, ownerHasPin = false))
    }

    @Test
    fun `no limit, or a PIN given on the way here, asks for nothing`() {
        assertEquals(CreateStep.CREATE, createStep(null, pinGiven = false, ownerHasPin = true))
        assertEquals(CreateStep.CREATE, createStep(null, pinGiven = false, ownerHasPin = false))
        assertEquals(CreateStep.CREATE, createStep(RatingLimit.TEEN, pinGiven = true, ownerHasPin = true))
    }

    @Test
    fun `the page starts without a limit, and sign-ins are only copied with their accounts`() {
        val draft = CreateProfileDraft()
        assertNull(draft.asked().ratingLimit)
        assertFalse(draft.pinGiven)
        draft.copyServerSignIns = true
        assertFalse(draft.asked().copyServerSignIns)
        draft.copyProviderCredentials = true
        draft.ratingLimit = RatingLimit.YOUNG
        assertEquals(RatingLimit.YOUNG, draft.asked().ratingLimit)
        assertEquals(true, draft.asked().copyServerSignIns)
    }
}
