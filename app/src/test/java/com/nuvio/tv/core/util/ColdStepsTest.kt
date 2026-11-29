package com.nuvio.tv.core.util

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ColdStepsTest {

    @Before
    fun clear() {
        ColdSteps.clearForTest()
        ColdSteps.onStep = null
    }

    @After
    fun tearDown() {
        ColdSteps.clearForTest()
        ColdSteps.onStep = null
    }

    @Test
    fun steps_areWrittenInTheOrderReached() {
        ColdSteps.note("app_create", 420L)
        ColdSteps.note("app_injected", 1_180L)
        ColdSteps.note("first_frame", 3_050L)
        assertEquals(
            "Start steps: app_create 420 ms, app_injected 1180 ms, first_frame 3050 ms",
            ColdSteps.line(ColdSteps.snapshot())
        )
    }

    @Test
    fun aStepReachedAgain_keepsTheFirstTime_andTellsTheListenerOnce() {
        val heard = ArrayList<String>()
        ColdSteps.onStep = { heard.add(it) }
        ColdSteps.note("intro_restart", 5_000L)
        ColdSteps.note("intro_restart", 9_000L)
        assertEquals(listOf("intro_restart" to 5_000L), ColdSteps.snapshot())
        assertEquals(listOf("intro_restart"), heard)
    }

    @Test
    fun namesThatAreNotPlainStepNames_areLeftOut() {
        ColdSteps.note("intro http://host/x", 10L)
        ColdSteps.note("Title With Spaces", 10L)
        assertTrue(ColdSteps.snapshot().isEmpty())
        assertNull(ColdSteps.line(ColdSteps.snapshot()))
    }

    @Test
    fun theListIsCapped() {
        repeat(ColdSteps.MAX_STEPS + 5) { ColdSteps.note("step_" + "a".repeat(it % 20 + 1) + ('a' + it / 20), it.toLong()) }
        assertEquals(ColdSteps.MAX_STEPS, ColdSteps.snapshot().size)
    }

    @Test
    fun has_answersForReachedStepsOnly() {
        ColdSteps.note("activity_create", 2_000L)
        assertTrue(ColdSteps.has("activity_create"))
        assertFalse(ColdSteps.has("home_content"))
    }

    @Test
    fun aListenerThatThrows_doesNotStopTheStep() {
        ColdSteps.onStep = { error("boom") }
        ColdSteps.note("home_composed", 7_000L)
        assertTrue(ColdSteps.has("home_composed"))
    }
}
