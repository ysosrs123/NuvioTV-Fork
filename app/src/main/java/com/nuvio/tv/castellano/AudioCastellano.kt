package com.nuvio.tv.castellano

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi

/**
 * Capa 4: Validación de pistas de audio en ExoPlayer (Media3) para Castellano.
 */
@OptIn(UnstableApi::class)
object AudioCastellano {

    private val CODIGOS_ESPANOL = setOf("spa", "es", "es-es")
    private val MARCADORES_LATINOS = listOf("latino", "lat", "mexico", "es-419", "latam", "mx", "arg", "🇲🇽")
    private val MARCADORES_ESPANA = listOf("castellano", "spain", "es-es", "iberico", "castilian", "🇪🇸")

    fun esCodigoEspanol(language: String?): Boolean {
        val norm = language?.trim()?.lowercase().orEmpty()
        return norm in CODIGOS_ESPANOL || norm.startsWith("es-")
    }

    fun esPistaLatina(format: Format): Boolean {
        if (!esCodigoEspanol(format.language)) return false
        val label = format.label?.lowercase().orEmpty()
        return MARCADORES_LATINOS.any { label.contains(it) }
    }

    fun esPistaCastellanoConfirmada(format: Format): Boolean {
        if (!esCodigoEspanol(format.language)) return false
        if (esPistaLatina(format)) return false
        val label = format.label?.lowercase().orEmpty()
        return MARCADORES_ESPANA.any { label.contains(it) }
    }

    fun esPistaCastellanoValida(format: Format): Boolean {
        if (!esCodigoEspanol(format.language)) return false
        return !esPistaLatina(format)
    }

    fun todasSonLatinas(tracks: Tracks): Boolean {
        var tieneEspanol = false
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_AUDIO) continue
            for (i in 0 until group.length) {
                val format = group.getTrackFormat(i)
                if (esCodigoEspanol(format.language)) {
                    tieneEspanol = true
                    if (!esPistaLatina(format)) return false
                }
            }
        }
        return tieneEspanol
    }
}
