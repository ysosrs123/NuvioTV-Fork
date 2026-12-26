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
