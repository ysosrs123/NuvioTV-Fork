package com.nuvio.tv.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class EmojiPictureTest {
    @Test
    fun `flags are counted as pairs of regional indicators`() {
        assertEquals(0, EmojiPicture.flagCount("English | French"))
        assertEquals(3, EmojiPicture.flagCount("\uD83C\uDDEC\uD83C\uDDE7 \uD83C\uDDEB\uD83C\uDDF7 \uD83C\uDDE9\uD83C\uDDEA"))
        assertEquals(1, EmojiPicture.flagCount("\uD83C\uDDEC\uD83C\uDDE7 \uD83D\uDCE6 75 GB"))
    }

    @Test
    fun `a handful of flags stays plain text`() {
        assertEquals(6, EmojiPicture.MIN_FLAGS)
    }
}
