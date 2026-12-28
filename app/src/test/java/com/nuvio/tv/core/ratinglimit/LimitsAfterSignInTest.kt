package com.nuvio.tv.core.ratinglimit

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LimitsAfterSignInTest {
    private val files = HashMap<String, MutableMap<String, Any?>>()
    private var full = false

    private fun prefs(name: String): SharedPreferences {
        val saved = files.getOrPut(name) { HashMap() }
        return mockk {
            every { all } answers { HashMap(saved) }
            every { edit() } answers {
                val changes = ArrayList<(MutableMap<String, Any?>) -> Unit>()
                val editor = mockk<SharedPreferences.Editor>()
                every { editor.putString(any(), any()) } answers {
                    val key = firstArg<String>(); val value = secondArg<String?>()
                    changes += { it[key] = value }; editor
                }
                every { editor.remove(any()) } answers { val key = firstArg<String>(); changes += { it.remove(key) }; editor }
                every { editor.commit() } answers { if (!full) changes.forEach { it(saved) }; !full }
                every { editor.apply() } answers { if (!full) changes.forEach { it(saved) } }
                editor
            }
        }
    }

    /** Arc as it starts: only what is on the storage is known. */
    private fun arc(): RatingLimitGate {
        val context = mockk<Context> { every { getSharedPreferences(any(), any()) } answers { prefs(firstArg()) } }
        return RatingLimitGate(context, mockk(), mockk(), mockk())
    }

    private fun RatingLimitGate.all(): Map<Int, RatingLimit> { limitFor(1); return limits.value }

    @Test
    fun `the same account gets its limits back, also after a restart`() {
        arc().apply { setLimit(2, RatingLimit.PG); setLimit(3, RatingLimit.PRESCHOOL) }
        val signedOut = arc().apply { setAside("a") }
        assertTrue(signedOut.all().isEmpty())
        assertTrue(arc().all().isEmpty())
        arc().putBack("a", setOf(1, 2, 3))
        assertEquals(mapOf(2 to RatingLimit.PG, 3 to RatingLimit.PRESCHOOL), arc().all())
    }

    @Test
    fun `another account gets none, and the first one still has them later`() {
        arc().apply { setLimit(2, RatingLimit.PG); setAside("a") }
        arc().putBack("b", setOf(1, 2))
        assertTrue(arc().all().isEmpty())
        arc().setAside("b")
        arc().putBack("a", setOf(1, 2))
        assertEquals(mapOf(2 to RatingLimit.PG), arc().all())
    }

    @Test
    fun `a limit of a profile the account no longer has is dropped for good`() {
        arc().apply { setLimit(2, RatingLimit.PG); setLimit(3, RatingLimit.TEEN); setAside("a") }
        arc().putBack("a", setOf(1, 3))
        arc().putBack("a", setOf(1, 2, 3))
        assertEquals(mapOf(3 to RatingLimit.TEEN), arc().all())
    }

    @Test
    fun `a limit taken away after the sign-in stays away`() {
        arc().apply { setLimit(2, RatingLimit.PG); setAside("a"); putBack("a", setOf(1, 2)); setLimit(2, null) }
        arc().putBack("a", setOf(1, 2))
        assertTrue(arc().all().isEmpty())
    }

    @Test
    fun `signing out again before the profiles were read keeps what was waiting`() {
        arc().apply { setLimit(2, RatingLimit.PG); setAside("a") }
        arc().setAside("a")
        arc().putBack("a", setOf(1, 2))
        assertEquals(mapOf(2 to RatingLimit.PG), arc().all())
    }

    @Test
    fun `where the box has a limit already, the stricter one counts`() {
        arc().apply { setLimit(2, RatingLimit.PG); setLimit(3, RatingLimit.TEEN); setAside("a") }
        arc().apply { setLimit(2, RatingLimit.TEEN); setLimit(3, RatingLimit.PG) }
        arc().putBack("a", setOf(1, 2, 3))
        assertEquals(mapOf(2 to RatingLimit.PG, 3 to RatingLimit.PG), arc().all())
    }

    @Test
    fun `a limit left for a profile the account doesn't have goes, the others stay`() {
        files["arc_rating_limit"] = hashMapOf("p2" to "pg", "p3" to "y")
        arc().forgetOthers(setOf(1, 2))
        assertEquals(mapOf(2 to RatingLimit.PG), arc().all())
        assertEquals(setOf("p2"), files.getValue("arc_rating_limit").keys)
        arc().setLimit(1, RatingLimit.TEEN)
        arc().forgetOthers(setOf(2))
        assertEquals("a list without the main profile", mapOf(1 to RatingLimit.TEEN, 2 to RatingLimit.PG), arc().all())
    }

    /** Set by a newer Arc, which gets it back as it was. */
    @Test
    fun `a limit this Arc doesn't know comes back unchanged`() {
        files["arc_rating_limit"] = hashMapOf("p2" to "m15", "p3" to "pg")
        assertEquals(mapOf(2 to RatingLimit.PRESCHOOL, 3 to RatingLimit.PG), arc().all())
        arc().setAside("a")
        // The main profile takes limits off, so nothing unknown may lock it.
        files.getValue("arc_rating_limit_aside")["a|p1"] = "m15"
        val back = arc().apply { putBack("a", setOf(1, 2, 3)) }
        assertEquals(mapOf(2 to RatingLimit.PRESCHOOL, 3 to RatingLimit.PG), back.all())
        assertEquals("m15", files.getValue("arc_rating_limit")["p2"])
        back.setAside("a")
        assertEquals("m15", files.getValue("arc_rating_limit_aside")["a|p2"])
    }

    @Test
    fun `a kept code this Arc doesn't know never locks the main profile`() {
        files["arc_rating_limit_aside"] = hashMapOf("a|p1" to "m15", "a|p2" to "m15")
        val back = arc().apply { putBack("a", setOf(1, 2)) }
        assertEquals(mapOf(2 to RatingLimit.PRESCHOOL), back.all())
        assertEquals(mapOf(2 to RatingLimit.PRESCHOOL), arc().all())
    }

    @Test
    fun `limits that can't be saved count now and are tried again`() {
        arc().apply { setLimit(2, RatingLimit.PG); setAside("a") }
        full = true
        val open = arc().apply { putBack("a", setOf(1, 2)) }
        assertEquals(mapOf(2 to RatingLimit.PG), open.all())
        full = false
        arc().putBack("a", setOf(1, 2))
        assertEquals(mapOf(2 to RatingLimit.PG), arc().all())
    }
}
