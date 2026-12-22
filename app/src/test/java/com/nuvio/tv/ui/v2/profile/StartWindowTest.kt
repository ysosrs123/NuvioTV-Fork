package com.nuvio.tv.ui.v2.profile

import android.graphics.Color
import android.graphics.PixelFormat
import android.view.Window
import io.mockk.mockk
import io.mockk.verifyOrder
import org.junit.Test

class StartWindowTest {
    @Test
    fun `the window is see-through before its first background is set`() {
        val window = mockk<Window>(relaxed = true)

        window.openStartWindow(Color.BLACK)

        verifyOrder {
            window.setFormat(PixelFormat.TRANSLUCENT)
            window.setBackgroundDrawable(any())
        }
    }
}
