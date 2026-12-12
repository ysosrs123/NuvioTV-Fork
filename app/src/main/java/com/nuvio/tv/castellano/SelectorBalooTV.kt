package com.nuvio.tv.castellano

import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamDebridCacheState

/**
 * Capa 2: Filtrado estricto y puntuación determinista (Scoring Engine).
 */
object SelectorBalooTV {

    private const val PUNTOS_CONFIRMADO = 100_000
    private const val PUNTOS_DUAL_MULTI_CONFIRMADO = 80_000
    private const val PUNTOS_AMBIGUO = 50_000
    private const val PUNTOS_VOSE = 40_000

    private const val PUNTOS_CACHED_DEBRID = 10_000
    private const val PUNTOS_4K = 4_000
    private const val PUNTOS_1080P = 2_000
    private const val PUNTOS_720P = 500
    private const val PUNTOS_DV = 1_000
    private const val PUNTOS_HDR = 800

    private val REGEX_4K = Regex("""\b(4K|2160P|UHD)\b""")
    private val REGEX_1080P = Regex("""\b1080P\b""")
    private val REGEX_720P = Regex("""\b720P\b""")
    private val REGEX_DV = Regex("""\b(DV|DOLBY\s*VISION)\b""")
    private val REGEX_HDR = Regex("""\b(HDR10\+|HDR10|HDR)\b""")

    fun calcularPuntaje(
        stream: Stream,
        clasificacion: ClasificacionCastellano,
        mode: CastellanoMode
    ): Int {
        val vector = ClasificadorIdioma.construirVector(stream)

        val pIdioma = when (clasificacion.nivel) {
            NivelConfianzaCastellano.CONFIRMADO,
            NivelConfianzaCastellano.DEDUCIDO -> {
                if (clasificacion.esDualOMulti) PUNTOS_DUAL_MULTI_CONFIRMADO else PUNTOS_CONFIRMADO
            }
            NivelConfianzaCastellano.AMBIGUO -> PUNTOS_AMBIGUO
            NivelConfianzaCastellano.NO_CASTELLANO -> {
                if (mode == CastellanoMode.VOSE && clasificacion.esVose && !clasificacion.descartadoPorLatino) {
                    PUNTOS_VOSE
                } else {
                    0
                }
            }
        }

        val pCache = if (
            stream.debridCacheStatus?.state == StreamDebridCacheState.CACHED ||
            stream.isDirectDebrid()
        ) {
            PUNTOS_CACHED_DEBRID
        } else {
            0
        }

        val pResolucion = when {
            REGEX_4K.containsMatchIn(vector) -> PUNTOS_4K
            REGEX_1080P.containsMatchIn(vector) -> PUNTOS_1080P
            REGEX_720P.containsMatchIn(vector) -> PUNTOS_720P
            else -> 0
        }

        val pColor = when {
            REGEX_DV.containsMatchIn(vector) -> PUNTOS_DV
            REGEX_HDR.containsMatchIn(vector) -> PUNTOS_HDR
            else -> 0
        }

        return pIdioma + pCache + pResolucion + pColor
    }

    fun filtrarYOrdenarStreams(
        streams: List<Stream>,
        mode: CastellanoMode,
        contentType: String? = null
    ): List<Stream> {
        if (streams.isEmpty()) return streams

        val evaluados = streams.map { stream ->
            val clasificacion = ClasificadorIdioma.clasificar(stream, contentType)
            val puntaje = calcularPuntaje(stream, clasificacion, mode)
            Triple(stream, clasificacion, puntaje)
        }

        val filtrados = when (mode) {
            CastellanoMode.SOLO_CASTELLANO -> evaluados.filter { (_, clasificacion, puntaje) ->
                !clasificacion.descartadoPorLatino &&
                    (clasificacion.nivel == NivelConfianzaCastellano.CONFIRMADO ||
                        clasificacion.nivel == NivelConfianzaCastellano.DEDUCIDO ||
                        clasificacion.nivel == NivelConfianzaCastellano.AMBIGUO) &&
                    puntaje >= PUNTOS_AMBIGUO
            }
            CastellanoMode.PREFERIR_CASTELLANO -> evaluados.filter { (_, clasificacion, _) ->
                !clasificacion.descartadoPorLatino
            }
            CastellanoMode.VOSE -> evaluados.filter { (_, clasificacion, _) ->
                !clasificacion.descartadoPorLatino
            }
        }

        return filtrados
            .sortedByDescending { it.third }
            .map { it.first }
    }

    fun filtrarYOrdenarAddonStreams(
        addonStreamsList: List<AddonStreams>,
        mode: CastellanoMode,
        contentType: String? = null
    ): List<AddonStreams> {
        if (addonStreamsList.isEmpty()) return addonStreamsList
        return addonStreamsList.mapNotNull { addonStreams ->
            val ordenados = filtrarYOrdenarStreams(addonStreams.streams, mode, contentType)
            if (ordenados.isEmpty() && mode == CastellanoMode.SOLO_CASTELLANO) {
                null
            } else {
                addonStreams.copy(streams = ordenados)
            }
        }
    }
}
