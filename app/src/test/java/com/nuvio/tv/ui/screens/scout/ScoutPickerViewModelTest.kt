package com.nuvio.tv.ui.screens.scout

import android.content.Context
import com.nuvio.tv.MainDispatcherRule
import com.nuvio.tv.core.scout.ScoutCatalogProvider
import com.nuvio.tv.core.scout.ScoutLeaveOut
import com.nuvio.tv.core.scout.ScoutSliceGroup
import com.nuvio.tv.core.scout.ScoutSlices
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ScoutPickerViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun `a Leave out value that arrives inside init builds the tiles without a crash`() {
        val context = mockk<Context>(relaxed = true) {
            every { getString(any()) } returns "text"
            every { getString(any(), *anyVararg()) } returns "text"
        }
        val provider = mockk<ScoutCatalogProvider>(relaxed = true) {
            every { leaveOutNow } returns flowOf(ScoutLeaveOut())
            every { offered(any(), any()) } returns true
            every { bundledCover(any()) } returns "cover"
        }

        val scoutStore = mockk<com.nuvio.tv.data.local.ScoutStore>(relaxed = true) {
            every { region } returns flowOf("US")
        }

        val state = ScoutPickerViewModel(context, provider, mockk(relaxed = true), scoutStore).state.value

        assertEquals(ScoutSliceGroup.MOOD, state.group)
        assertEquals(ScoutSlices.inGroup(ScoutSliceGroup.MOOD).map { it.id }, state.tiles.map { it.id })
    }
}
