package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Test

class ClearKeyLavfOptionsTest {

    private val kid1 = "a".repeat(32)
    private val key1 = "b".repeat(32)
    private val kid2 = "c".repeat(32)
    private val key2 = "d".repeat(32)

    @Test
    fun `several pairs go to the DASH and MP4 demuxers as one FFmpeg dictionary in mpv length quoting`() {
        val dict = "$kid1=$key1:$kid2=$key2"
        assertEquals(
            "cenc_decryption_keys=%${dict.length}%$dict,decryption_keys=%${dict.length}%$dict",
            clearKeyLavfOptions("$kid1:$key1,$kid2:$key2")
        )
    }

    @Test
    fun `a single pair also sets the default key`() {
        val dict = "$kid1=$key1"
        assertEquals(
            "cenc_decryption_keys=%${dict.length}%$dict,decryption_keys=%${dict.length}%$dict," +
                "cenc_decryption_key=$key1,decryption_key=$key1",
            clearKeyLavfOptions("$kid1:$key1")
        )
    }

    @Test
    fun `malformed pairs are dropped and nothing is left gives no options`() {
        val dict = "$kid1=$key1"
        assertEquals(
            "cenc_decryption_keys=%${dict.length}%$dict,decryption_keys=%${dict.length}%$dict," +
                "cenc_decryption_key=$key1,decryption_key=$key1",
            clearKeyLavfOptions(" ${kid1.uppercase()}:$key1 ,nokey,$kid2:1234,$kid1:$key1")
        )
        assertEquals("", clearKeyLavfOptions("nokey,$kid2:1234"))
    }
}
