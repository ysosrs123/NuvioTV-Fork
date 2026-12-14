package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DecoderAnswersTest {
    private val queued = ArrayList<() -> Unit>()
    private var lookups = 0
    private val answers = DecoderAnswers(
        lookup = { lookups++; it.mime == "video/hevc" },
        runInBackground = { queued += it }
    )
    private val av1 = DecoderAnswers.Query(DecoderAnswers.Kind.Hardware, "video/av01")

    @Test
    fun aQuestionNotAnsweredYetProvesNothingAndNeverWaits() {
        assertTrue(answers.answer(av1, provesNothing = true))
        assertEquals("nothing looked up on the caller's thread", 0, lookups)
        assertEquals(1, queued.size)
        queued.removeAt(0)()
        assertFalse(answers.answer(av1, provesNothing = true))
    }

    @Test
    fun eachQuestionIsLookedUpOnce() {
        answers.warm(av1, true)
        answers.warm(av1, true)
        answers.answer(av1, true)
        assertEquals(1, queued.size)
        queued.removeAt(0)()
        repeat(3) { answers.answer(av1, true) }
        assertEquals(1, lookups)
        assertTrue(queued.isEmpty())
    }

    @Test
    fun aFailedLookupKeepsTheAnswerThatProvesNothing() {
        val failing = DecoderAnswers(lookup = { error("no codec list") }, runInBackground = { it() })
        failing.warm(av1, true)
        assertTrue(failing.answer(av1, provesNothing = true))
    }
}
