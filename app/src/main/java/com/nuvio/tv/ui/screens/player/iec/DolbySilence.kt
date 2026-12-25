package com.nuvio.tv.ui.screens.player.iec

import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableBitArray
import androidx.media3.extractor.Ac3Util

/** What a Dolby stream carries, as far as a hold on real silence needs to know. */
internal enum class DolbyLayout(val label: String) {
    UNKNOWN("unknown"),
    STEREO("2.0"),
    SURROUND("5.1"),
    ATMOS("atmos"),
    EXTENDED("extended"),
    OTHER("other");

    companion object {
        /** The layout of the AC-3 or first independent E-AC-3 syncframe at [at], [size] bytes long. */
        fun of(data: ByteArray, at: Int, size: Int): DolbyLayout {
            val info = try {
                val bits = ParsableBitArray(data, at + size)
                bits.setPosition(at * 8)
                Ac3Util.parseAc3SyncframeInfo(bits)
            } catch (_: RuntimeException) {
                return UNKNOWN
            }
            if (info.mimeType == MimeTypes.AUDIO_E_AC3_JOC) return ATMOS
            val coding = if (DolbyIecBursts.isEac3Frame(data, at)) {
                (data[at + 4].toInt() ushr 1) and 0x07
            } else {
                (data[at + 6].toInt() ushr 5) and 0x07
            }
            return when {
                coding == 2 && info.channelCount == 2 -> STEREO
                coding == 7 && info.channelCount == 6 -> SURROUND
                else -> OTHER
            }
        }
    }
}

/** One syncframe of encoded digital silence (48 kHz, six audio blocks) as an IEC 61937 burst, for 2.0 and 5.1. */
internal object DolbySilence {
    fun burst(eac3: Boolean, layout: DolbyLayout): ByteArray? {
        val frame = frame(eac3, layout) ?: return null
        val burst = ByteArray(if (eac3) Iec61937Packer.EAC3_BURST_BYTES else Iec61937Packer.AC3_BURST_BYTES)
        val packed = if (eac3) {
            Iec61937Packer.packEac3Into(frame, 0, frame.size, burst)
        } else {
            Iec61937Packer.packAc3Into(frame, 0, frame.size, frame[5].toInt() and 0x07, burst)
        }
        return if (packed) burst else null
    }

    fun frame(eac3: Boolean, layout: DolbyLayout): ByteArray? = when (layout) {
        DolbyLayout.STEREO -> bytes(if (eac3) EAC3_STEREO else AC3_STEREO)
        DolbyLayout.SURROUND -> bytes(if (eac3) EAC3_SURROUND else AC3_SURROUND)
        else -> null
    }

    private fun bytes(hex: String) = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private const val AC3_STEREO =
        "0b77ef070c4043e106f00108080821010104571f3e7cf9f3e7cf9f3e7cfbfe757cf9f3e7cf9f3e7cf8ff9d5f3e7cf9f3e7cf" +
            "9f3e32ff1ecd9b2000000000001e3bbbbbbbbbbb8000000000000000000000000d6b5ad68000000000777777777777000000" +
            "0000000000000000000c00000000000003c7777777777770000000000000000000000001ad6b5ad0000000000eeeeeeeeeee" +
            "e00000000000000000000000018000000000000078eeeeeeeeeeee00000000000000000000000035ad6b5a0000000001dddd" +
            "dddddddc000000000000000000000000300000000000000f1dddddddddddc0000000000000000000000006b5ad6b40000000" +
            "003bbbbbbbbbbb8000000000000000000000000600000000000001e3bbbbbbbbbbb8000000000000000000000000d6b5ad68" +
            "0000000007777777777770000000000000000000000000c00000000000003c7777777777770000000000000000000000001a" +
            "d6b5ad0000000000eeeeeeeeeeee00000000000000000000000000000000000052b6"

    private const val AC3_SURROUND =
        "0b77ef0e1640ebf8403efe24210101010420202020840404041080808082101010102aaf1f3e7cf9f3e7cf9f3e7cf9f3e7cf" +
            "bfe757cf9f3e7cf9f3e7cf9f3e7cf8ff9d5f3e7cf9f3e7cf9f3e7cf9f3e3fe757cf9f3e7cf9f3e7cf9f3e7cf8ff9d5f3e7cf" +
            "9f3e7cf9f3e7cf9f3e3fe757cf9f3e7cf9f3e7cf9f3e7cf8ff9d72ff0c48912244891200000000037cdb6db6db6db6f1e3c7" +
            "7777777777777777777700000001b6db6db6db6dbc78f1ddddddddddddddddddddc00000006db6db6db6db6f1e3c77777777" +
            "777777777777700000001be6db6db6db6db78f1e3bbbbbbbbbbbbbbbbbbbb80000000db6db6db6db6de3c78eeeeeeeeeeeee" +
            "eeeeeeee0000000360f800000000000006f9b6db6db6db6de3c78eeeeeeeeeeeeeeeeeeeee000000036db6db6db6db78f1e3" +
            "bbbbbbbbbbbbbbbbbbbb80000000db6db6db6db6de3c78eeeeeeeeeeeeeeeeeeeee000000037cdb6db6db6db6f1e3c777777" +
            "77777777777777700000001b6db6db6db6dbc78f1ddddddddddddddddddddc00000006c1f00000000000000df36db6db6db6" +
            "dbc78f1ddddddddddddddddddddc00000006db6db6db6db6f1e3c77777777777777777777700000001b6db6db6db6dbc78f1" +
            "ddddddddddddddddddddc00000006f9b6db6db6db6de3c78eeeeeeeeeeeeeeeeeeeee000000036db6db6db6db78f1e3bbbbb" +
            "bbbbbbbbbbbbbbb80000000d83e00000000000001be6db6db6db6db78f1e3bbbbbbbbbbbbbbbbbbbb80000000db6db6db6db" +
            "6de3c78eeeeeeeeeeeeeeeeeeeee000000036db6db6db6db78f1e3bbbbbbbbbbbbbbbbbbbb80000000df36db6db6db6dbc78" +
            "f1ddddddddddddddddddddc00000006db6db6db6db6f1e3c77777777777777777777700000001b07c000000000000037cdb6" +
            "db6db6db6f1e3c77777777777777777777700000001b6db6db6db6dbc78f1ddddddddddddddddddddc00000006db6db6db6d" +
            "b6f1e3c77777777777777777777700000001be6db6db6db6db78f1e3bbbbbbbbbbbbbbbbbbbb80000000db6db6db6db6de3c" +
            "78eeeeeeeeeeeeeeeeeeeee0000000360f800000000000006f9b6db6db6db6de3c78eeeeeeeeeeeeeeeeeeeee000000036db" +
            "6db6db6db78f1e3bbbbbbbbbbbbbbbbbbbb80000000db6db6db6db6de3c78eeeeeeeeeeeeeeeeeeeee000000037cdb6db6db" +
            "6db6f1e3c77777777777777777777700000001b6db6db6db6dbc78f1ddddddddddddddddddddc00000006c0043b0"

    private const val EAC3_STEREO =
        "0b7700bf3487c00020000000470000040404010101018f9f3e7cf9f3e7cf9f3e7dff3abe7cf9f3e7cf9f3e7c7fceaf9f3e7c" +
            "f9f3e7cf9f00000000000778f1e3c7777777770000000000000000000d6b5ad6b5ad6be7c000000003bc78f1e3bbbbbbbb80" +
            "0000000000000000000000000003bc78f1e3bbbbbbbb80000000000000000006b5ad6b5ad6b5f3e000000001de3c78f1dddd" +
            "ddddc00000000000000000000000000001de3c78f1ddddddddc00000000000000000035ad6b5ad6b5af9f000000000ef1e3c" +
            "78eeeeeeeee00000000000000000000000000000ef1e3c78eeeeeeeee0000000000000000001ad6b5ad6b5ad7cf800000000" +
            "778f1e3c77777777700000000000000000000000000000778f1e3c7777777770000000000000000000d6b5ad6b5ad6be7c00" +
            "0000003bc78f1e3bbbbbbbb800000000000000000000000000003bc78f1e3bbbbbbbb80000000000000000006b5ad6b5ad6b" +
            "5f3e000000001de3c78f1ddddddddc00000000000000000000000000000000001aaf"

    private const val EAC3_SURROUND =
        "0b77017f3f87c000200000000200000004481f000404040101010040404010101004040418f9f3e7cf9f3e7cf9f3e7dff3ab" +
            "e7cf9f3e7cf9f3e7c7fceaf9f3e7cf9f3e7cf9f1ff3abe7cf9f3e7cf9f3e7c7fceaf9f3e7cf9f3e7cf9f1ff3abe7cf9f3e7c" +
            "f9f3e7c7fcea0000000003c6db6db6dbc78f1e3bbbbbb80000000d6b5ad6b5a00000001b6db6db6f1e3c78eeeeeee0000000" +
            "0000000078db6db6db78f1e3c777777700000000000000036db6db6de3c78f1ddddddc000000000000000f1b6db6db6f1e3c" +
            "78eeeeeee0000000000000006c0000000001e36db6db6de3c78f1ddddddc00000006b5ad6b5ad00000000db6db6db78f1e3c" +
            "77777770000000000000003c6db6db6dbc78f1e3bbbbbb8000000000000001b6db6db6f1e3c78eeeeeee0000000000000007" +
            "8db6db6db78f1e3c7777777000000000000000360000000000f1b6db6db6f1e3c78eeeeeee000000035ad6b5ad6800000006" +
            "db6db6dbc78f1e3bbbbbb8000000000000001e36db6db6de3c78f1ddddddc000000000000000db6db6db78f1e3c777777700" +
            "00000000000003c6db6db6dbc78f1e3bbbbbb8000000000000001b000000000078db6db6db78f1e3c777777700000001ad6b" +
            "5ad6b4000000036db6db6de3c78f1ddddddc000000000000000f1b6db6db6f1e3c78eeeeeee0000000000000006db6db6dbc" +
            "78f1e3bbbbbb8000000000000001e36db6db6de3c78f1ddddddc000000000000000d80000000003c6db6db6dbc78f1e3bbbb" +
            "bb80000000d6b5ad6b5a00000001b6db6db6f1e3c78eeeeeee00000000000000078db6db6db78f1e3c777777700000000000" +
            "000036db6db6de3c78f1ddddddc000000000000000f1b6db6db6f1e3c78eeeeeee0000000000000006c0000000001e36db6d" +
            "b6de3c78f1ddddddc00000006b5ad6b5ad00000000db6db6db78f1e3c77777770000000000000003c6db6db6dbc78f1e3bbb" +
            "bbb8000000000000001b6db6db6f1e3c78eeeeeee00000000000000078db6db6db78f1e3c777777700000000000000036000" +
            "000000000000000000000000000000004838"
}
