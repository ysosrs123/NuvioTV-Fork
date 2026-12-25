package com.nuvio.tv.core.recommendations

import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.ProfileLockStateDataStore
import com.nuvio.tv.profileManagerMock
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvHomeRowVisibilityTest {
    private fun row(choices: Map<Int, Boolean>) = TvHomeRowVisibility(
        mockk<LayoutPreferenceDataStore> { every { tvHomeRowChoice(any()) } answers { flowOf(choices[firstArg()]) } },
        mockk<ProfileLockStateDataStore> { every { pinEnabled } returns flowOf(mapOf(2 to true, 3 to false)) },
        profileManagerMock()
    )

    @Test
    fun `without a choice only a profile with a PIN stays off the TV's home screen`() = runBlocking {
        val row = row(emptyMap())
        assertTrue(row.isShown())
        assertTrue(row.isShown(1))
        assertFalse(row.isShown(2))
        assertTrue(row.isShown(3))
    }

    @Test
    fun `a choice counts more than the PIN, each way`() = runBlocking {
        val row = row(mapOf(1 to false, 2 to true))
        assertFalse(row.isShown(1))
        assertTrue(row.isShown(2))
    }
}
