package com.nuvio.tv.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.nuvio.tv.ui.v2.appearance.PureBlackLook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorStateRetryInkTest {
    @Test
    fun `Retry is dark on Pure Black's pale pill and light at rest`() {
        val highlighted = retryInk(true, resting = Color.White, highlighted = PureBlackLook.PillText)
        val resting = retryInk(false, resting = Color.White, highlighted = PureBlackLook.PillText)

        assertTrue(highlighted.luminance() < .05f)
        assertEquals(Color.White, resting)
    }
}
