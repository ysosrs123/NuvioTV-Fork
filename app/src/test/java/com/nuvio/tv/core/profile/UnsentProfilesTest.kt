package com.nuvio.tv.core.profile

import com.nuvio.tv.domain.model.UserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnsentProfilesTest {
    private val main = profile(1, "Main")
    private val kid = profile(2, "Kid")

    private fun profile(id: Int, name: String) = UserProfile(id, name, "#1E88E5")

    private fun marks(vararg steps: Pair<UserProfile?, UserProfile?>): List<UnsentProfile> =
        steps.fold(emptyList()) { marks, (before, after) ->
            UnsentProfiles.marked(marks, "a", (before ?: after)!!.id, before, after)
        }

    @Test
    fun `several changes keep what the account had first`() {
        val marks = marks(kid to kid.copy(name = "One"), kid.copy(name = "One") to kid.copy(name = "Two"))
        assertEquals(kid, marks.single().base)
        assertEquals("Two", UnsentProfiles.merged(listOf(main, kid), listOf(main, kid.copy(name = "Two")), marks).profiles[1].name)
    }

    @Test
    fun `created and deleted again before it was sent leaves nothing`() {
        assertTrue(marks(null to kid, kid to null).isEmpty())
    }

    @Test
    fun `nothing is marked without an account or without a change`() {
        assertTrue(UnsentProfiles.marked(emptyList(), null, 2, null, kid).isEmpty())
        assertTrue(marks(kid to kid).isEmpty())
    }

    @Test
    fun `a new profile on a deleted one's number clears the old data once`() {
        val fresh = profile(2, "Fresh")
        val marks = marks(kid to null, null to fresh)
        val merged = UnsentProfiles.merged(listOf(main, kid), listOf(main, fresh), marks)
        assertEquals(listOf(2), merged.removeDataOf)
        assertEquals(listOf(main, fresh), merged.profiles)
        val later = UnsentProfiles.merged(listOf(main, kid), listOf(main, fresh), marks.map { it.copy(dataLeft = false) })
        assertTrue(later.removeDataOf.isEmpty())
    }

    @Test
    fun `two boxes that used the same number keep the account's profile`() {
        val theirs = profile(3, "Theirs")
        val merged = UnsentProfiles.merged(listOf(main, theirs), listOf(main, profile(3, "Ours")), marks(null to profile(3, "Ours")))
        assertEquals(listOf(main, theirs), merged.profiles)
        assertTrue(merged.ours.isEmpty())
    }

    @Test
    fun `a switch alone counts as a change, a missing picture address does not`() {
        val shared = kid.copy(usesPrimaryAddons = true)
        assertTrue(UnsentProfiles.merged(listOf(main, kid), listOf(main, shared), marks(kid to shared)).profiles[1].usesPrimaryAddons)
        assertTrue(UnsentProfiles.sameContent(kid, kid.copy(avatarUrl = "", avatarId = "")))
    }

    @Test
    fun `a renamed profile that went missing from the list was not deleted here`() {
        val merged = UnsentProfiles.merged(listOf(main, kid), listOf(main), marks(kid to kid.copy(name = "New")))
        assertEquals(listOf(main, kid), merged.profiles)
        assertTrue(merged.removeDataOf.isEmpty() && merged.ours.isEmpty())
    }

    @Test
    fun `a deleted profile that is back in the list is not deleted from the account`() {
        val back = kid.copy(name = "From a backup")
        val merged = UnsentProfiles.merged(listOf(main, kid), listOf(main, back), marks(kid to null))
        assertEquals(listOf(main, kid), merged.profiles)
        assertTrue(merged.removeDataOf.isEmpty())
    }

    @Test
    fun `another profile that got the number some other way does not replace the account's`() {
        val other = profile(2, "Other server")
        val renamed = marks(kid to kid.copy(name = "New"))
        assertEquals(listOf(main, kid), UnsentProfiles.merged(listOf(main, kid), listOf(main, other), renamed).profiles)
        val created = UnsentProfiles.marked(renamed, "a", 2, null, other)
        assertEquals(listOf(main, kid), UnsentProfiles.merged(listOf(main, kid), listOf(main, other), created).profiles)
    }

    @Test
    fun `an upload that arrived without an answer is not sent again`() {
        val renamed = kid.copy(name = "New")
        val merged = UnsentProfiles.merged(listOf(main, renamed), listOf(main, renamed), marks(kid to renamed))
        assertEquals(listOf(main, renamed), merged.profiles)
        assertTrue(UnsentProfiles.afterSending(marks(kid to renamed), "a", merged.profiles, merged.ours, merged.profiles).isEmpty())
    }
}
