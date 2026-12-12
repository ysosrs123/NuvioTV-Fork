package com.nuvio.tv.castellano

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi

/**
 * Capa 4: Etiquetado limpio en interfaz para pistas de audio Castellano.
 */
@OptIn(UnstableApi::class)
object EtiquetaPista {

    fun formatearEtiquetaAudio(format: Format): String {
        val idioma = when {
            AudioCastellano.esPistaCastellanoValida(format) -> "Castellano"
            AudioCastellano.esPistaLatina(format) -> "Latino"
            else -> format.language?.uppercase() ?: "Audio"
        }

        val canales = when (format.channelCount) {
            8 -> "7.1"
            6 -> "5.1"
            2 -> "2.0"
            1 -> "1.0"
            else -> null
        }

        val codec = when (format.sampleMimeType) {
            MimeTypes.AUDIO_AC3 -> "AC3"
            MimeTypes.AUDIO_E_AC3 -> "E-AC3"
            MimeTypes.AUDIO_E_AC3_JOC -> "Atmos"
            MimeTypes.AUDIO_DTS -> "DTS"
            MimeTypes.AUDIO_DTS_HD -> "DTS-HD"
            MimeTypes.AUDIO_TRUEHD -> "TrueHD"
            MimeTypes.AUDIO_AAC -> "AAC"
            MimeTypes.AUDIO_OPUS -> "Opus"
            MimeTypes.AUDIO_FLAC -> "FLAC"
            else -> null
        }

        return listOfNotNull(idioma, canales, codec).joinToString(" • ")
    }
}
