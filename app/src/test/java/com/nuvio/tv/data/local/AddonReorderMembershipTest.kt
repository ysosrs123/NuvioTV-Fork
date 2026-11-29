package com.nuvio.tv.data.local

import org.junit.Assert.assertEquals
import org.junit.Test

class AddonReorderMembershipTest {
    @Test
    fun anAddonTheCallerDidNotListKeepsItsSlot() {
        assertEquals(listOf("c", "b", "a"), reorderKeepingMembership(listOf("a", "b", "c"), listOf("c", "a")))
    }

    @Test
    fun anUnknownAddonIsNotAdded() {
        assertEquals(listOf("b", "a"), reorderKeepingMembership(listOf("a", "b"), listOf("b", "x", "a")))
    }

    @Test
    fun aFullListIsTakenAsGiven() {
        assertEquals(listOf("b", "c", "a"), reorderKeepingMembership(listOf("a", "b", "c"), listOf("b", "c", "a")))
    }

    @Test
    fun lettersInAnotherCaseStillMatchAndTheStoredSpellingStays() {
        assertEquals(
            listOf("https://B.example", "https://a.example"),
            reorderKeepingMembership(
                listOf("https://a.example", "https://B.example"),
                listOf("https://b.example", "https://A.example")
            )
        )
    }

    @Test
    fun aRepeatedEntryIsNeverLost() {
        assertEquals(listOf("b", "a", "a"), reorderKeepingMembership(listOf("a", "a", "b"), listOf("b", "a")))
    }

    @Test
    fun anEmptyRequestChangesNothing() {
        assertEquals(listOf("a", "b"), reorderKeepingMembership(listOf("a", "b"), emptyList()))
    }
}
