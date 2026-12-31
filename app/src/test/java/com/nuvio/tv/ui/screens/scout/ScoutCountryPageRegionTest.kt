package com.nuvio.tv.ui.screens.scout

import android.content.Context
import com.nuvio.tv.MainDispatcherRule
import com.nuvio.tv.core.scout.ScoutArtwork
import com.nuvio.tv.core.scout.ScoutCountryShelfSource
import com.nuvio.tv.core.scout.ScoutPicksFinder
import com.nuvio.tv.data.local.ScoutStore
import com.nuvio.tv.domain.model.ScoutProfile
import com.nuvio.tv.domain.model.ScoutSettings
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ScoutCountryPageRegionTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun `country page follows the ScoutStore region override and updates when it changes`() {
        val profileFlow = MutableStateFlow(ScoutProfile(settings = ScoutSettings(countryShelf = true, region = "US")))
        val regionFlow = MutableStateFlow("US")
        val store = mockk<ScoutStore>(relaxed = true) {
            every { profile } returns profileFlow
            every { region } returns regionFlow
        }
        val artwork = mockk<ScoutArtwork>(relaxed = true) {
            every { changes } returns emptyFlow()
        }
        val vm = ScoutCountryViewModel(
            context = mockk<Context>(relaxed = true),
            source = mockk<ScoutCountryShelfSource>(relaxed = true),
            finder = mockk<ScoutPicksFinder>(relaxed = true),
            artwork = artwork,
            store = store
        )

        assertEquals("US", vm.state.value.country)

        regionFlow.value = "GB"
        assertEquals("GB", vm.state.value.country)
    }
}
