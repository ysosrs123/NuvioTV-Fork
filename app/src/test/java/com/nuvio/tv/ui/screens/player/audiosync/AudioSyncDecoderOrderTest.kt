package com.nuvio.tv.ui.screens.player.audiosync

import com.nuvio.tv.ui.screens.player.audiosync.AudioSyncDecoder.SyncDecoderKind
import org.junit.Assert.assertEquals
import org.junit.Test

class AudioSyncDecoderOrderTest {

    @Test
    fun ffmpegComesFirstWhereItDecodesTheFormat() {
        assertEquals(listOf(SyncDecoderKind.FFMPEG, SyncDecoderKind.MEDIA_CODEC), AudioSyncDecoder.syncDecoderOrder(true))
    }

    @Test
    fun onlyAFormatFfmpegCannotDecodeOpensAPrivateMediaCodec() {
        assertEquals(listOf(SyncDecoderKind.MEDIA_CODEC), AudioSyncDecoder.syncDecoderOrder(false))
    }
}
