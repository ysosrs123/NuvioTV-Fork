package com.nuvio.tv.ui.screens.home

import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import com.nuvio.tv.ui.util.contentTextDirection
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeroTextAheadTest {
    @Test fun `a description that reads like the page may take the whole width`() {
        assertTrue(startsWithPage("A night train to Vienna.".contentTextDirection(), LayoutDirection.Ltr))
        assertTrue(startsWithPage("قطار ليلي إلى فيينا".contentTextDirection(), LayoutDirection.Rtl))
    }

    @Test fun `one that reads the other way keeps its own width, so it stays where it was`() {
        assertFalse(startsWithPage(TextDirection.Rtl, LayoutDirection.Ltr))
        assertFalse(startsWithPage(TextDirection.Ltr, LayoutDirection.Rtl))
    }
}
