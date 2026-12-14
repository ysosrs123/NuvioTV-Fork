package com.nuvio.tv.ui.screens.ambient

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AmbientFittingTest {
    @Test fun titlesFoundFittingAreKept() = runTest {
        assertEquals(listOf("a", "b"), fittingOrNone(1_000L) { listOf("a", "b") })
    }

    @Test fun aFailedLookupShowsNothing() = runTest {
        assertTrue(fittingOrNone<String>(1_000L) { throw java.io.IOException("offline") }.isEmpty())
    }

    @Test fun aLookupThatTakesTooLongShowsNothing() = runTest {
        assertTrue(fittingOrNone<String>(1_000L) { awaitCancellation() }.isEmpty())
    }
}
