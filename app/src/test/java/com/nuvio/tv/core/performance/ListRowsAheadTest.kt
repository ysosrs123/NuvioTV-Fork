package com.nuvio.tv.core.performance

import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalFoundationApi::class)
class ListRowsAheadTest {
    private val libraryDefault = ComposeFoundationFlags.isPausableCompositionInPrefetchEnabled

    @After
    fun restore() {
        ComposeFoundationFlags.isPausableCompositionInPrefetchEnabled = libraryDefault
    }

    @Test
    fun withoutTheSwitchTheLibrarysWayStays() {
        listOf(null, "", "0", "slices").forEach(ListRowsAhead::apply)

        assertTrue(ComposeFoundationFlags.isPausableCompositionInPrefetchEnabled)
    }

    @Test
    fun wholeRowsArePreparedWhenAskedFor() {
        ListRowsAhead.apply(" whole ")

        assertFalse(ComposeFoundationFlags.isPausableCompositionInPrefetchEnabled)
    }
}
