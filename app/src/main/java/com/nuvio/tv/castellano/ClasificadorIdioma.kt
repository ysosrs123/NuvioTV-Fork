package com.nuvio.tv.castellano

import com.nuvio.tv.domain.model.Stream
import java.text.Normalizer

/**
 * Capa 1: Desambiguación léxica de metadatos para aislamiento de Castellano (España).
 * Incluye exclusión negativa de Latino y excepción para Anime (fansubs/VOSE/Dual).
 */
object ClasificadorIdioma {

    private val REGEX_NIVEL_1_EXPLICITO = Regex(
        """\b(CASTELLANO|CAST|ESPANOL DE ESPANA|SPAIN|ES-ES|SPANISH CASTILIAN)\b"""
    )
    private const val BANDERA_ESPANA = "🇪🇸"

    private val REGEX_NIVEL_2_UPLOADERS = Regex(
        """\b(HDO|HDTEAM|HD-SPAIN|GRUPOHDS|BYPAULO|XUSMAN|T3N3BR1S|CARTMANGOLD|ETHAN|BRYAN_122|DURRUTI|PIXIE|FITIPALDI)\b"""
    )

    private val REGEX_NIVEL_3_FORMATOS = Regex(
        """\b(CAST(ELLANO)?\s*(5\.1|7\.1|2\.0|AC3|DTS|E-AC3)|DUAL\s*CAST)\b"""
    )

    private val REGEX_NIVEL_4_AMBIGUO = Regex(
        """\b(ESP|SPANISH|ES)\b"""
    )

    private val REGEX_LATINO_MARCADORES = Regex(
        """\b(LATINO|LAT|ES-LA|ES-419|MX|ARG|MEXICO|LATIN)\b"""
    )
    private const val BANDERA_MEXICO = "🇲🇽"

    private val REGEX_LATINO_PORTALES = Regex(
        """\b(CINECALIDAD|CUEVANA|PELISPLUS|COMPUCALITV|HACKSTORE|ELITETORRENT-LATINO)\b"""
    )

    private val REGEX_DUAL_MULTI = Regex(
        """\b(DUAL|MULTI)\b"""
    )

    private val REGEX_VOSE = Regex(
        """\b(VOSE|SUB\s*ESP|SUBTITULADO|SUBS\s*ESP)\b"""
    )

    private val REGEX_ANIME = Regex(
        """\b(ANIME|CRUNCHYROLL|FUNIMATION|NYAASI|NYAA|SUBSPLUS|ERAI-RAWS|JUDAS|EMBER|ASW|FANSUB)\b"""
    )

    private val DIACRITICS_REGEX = Regex("""\p{InCombiningDiacriticalMarks}+""")
    private val SEPARATORS_REGEX = Regex("""[._|/\\\[\](){},;:+]+""")
    private val MULTI_SPACE_REGEX = Regex("""\s+""")

    fun normalizar(texto: String?): String {
        if (texto.isNullOrBlank()) return ""
        val decomposed = Normalizer.normalize(texto, Normalizer.Form.NFD)
        val withoutDiacritics = DIACRITICS_REGEX.replace(decomposed, "")
        val upper = withoutDiacritics.uppercase()
        val withSpaces = SEPARATORS_REGEX.replace(upper, " ")
        return MULTI_SPACE_REGEX.replace(withSpaces, " ").trim()
    }

    fun construirVector(stream: Stream): String {
        return buildString {
            append(normalizar(stream.addonName)).append(' ')
            append(normalizar(stream.name)).append(' ')
            append(normalizar(stream.title)).append(' ')
            append(normalizar(stream.description)).append(' ')
            append(normalizar(stream.behaviorHints?.filename))
        }.trim()
    }

    fun clasificar(stream: Stream, contentType: String? = null): ClasificacionCastellano {
        val rawCombined = buildString {
            append(stream.addonName).append(' ')
            append(stream.name.orEmpty()).append(' ')
            append(stream.title.orEmpty()).append(' ')
            append(stream.description.orEmpty()).append(' ')
            append(stream.behaviorHints?.filename.orEmpty())
        }
        val vector = construirVector(stream)
        val esDualOMulti = REGEX_DUAL_MULTI.containsMatchIn(vector)
        val esVose = REGEX_VOSE.containsMatchIn(vector)
        val esAnime = contentType.equals("anime", ignoreCase = true) ||
            REGEX_ANIME.containsMatchIn(vector)

        val tieneLatino = REGEX_LATINO_MARCADORES.containsMatchIn(vector) ||
            REGEX_LATINO_PORTALES.containsMatchIn(vector) ||
            rawCombined.contains(BANDERA_MEXICO)

        // Excepción Anime: si es anime y no tiene marcas explícitas de latino,
        // permitimos VOSE/Dual aunque no lleve etiqueta explícita de Castellano.
        if (esAnime && tieneLatino) {
            return ClasificacionCastellano(
                nivel = NivelConfianzaCastellano.NO_CASTELLANO,
                esDualOMulti = esDualOMulti,
                esAnime = true,
                esVose = esVose,
                descartadoPorLatino = true,
                motivo = "Anime descartado por marcador latino"
            )
        }

        // Nivel 1: Explícito
        if (REGEX_NIVEL_1_EXPLICITO.containsMatchIn(vector) || rawCombined.contains(BANDERA_ESPANA)) {
            return ClasificacionCastellano(
                nivel = NivelConfianzaCastellano.CONFIRMADO,
                esDualOMulti = esDualOMulti,
                esAnime = esAnime,
                esVose = esVose,
                motivo = "Nivel 1: Marca explícita de Castellano"
            )
        }

        // Nivel 2: Uploaders / Release Groups españoles
        if (REGEX_NIVEL_2_UPLOADERS.containsMatchIn(vector)) {
            return ClasificacionCastellano(
                nivel = NivelConfianzaCastellano.CONFIRMADO,
                esDualOMulti = esDualOMulti,
                esAnime = esAnime,
                esVose = esVose,
                motivo = "Nivel 2: Release group español"
            )
        }

        // Nivel 3: Formatos técnicos escena española
        if (REGEX_NIVEL_3_FORMATOS.containsMatchIn(vector)) {
            return ClasificacionCastellano(
                nivel = NivelConfianzaCastellano.CONFIRMADO,
                esDualOMulti = esDualOMulti,
                esAnime = esAnime,
                esVose = esVose,
                motivo = "Nivel 3: Formato técnico español"
            )
        }

        // Nivel 4: Ambiguo (sujeto a desambiguación negativa de latino)
        if (REGEX_NIVEL_4_AMBIGUO.containsMatchIn(vector)) {
            if (tieneLatino) {
                return ClasificacionCastellano(
                    nivel = NivelConfianzaCastellano.NO_CASTELLANO,
                    esDualOMulti = esDualOMulti,
                    esAnime = esAnime,
                    esVose = esVose,
                    descartadoPorLatino = true,
                    motivo = "Nivel 4 descartado por marcador latino"
                )
            }
            return ClasificacionCastellano(
                nivel = NivelConfianzaCastellano.AMBIGUO,
                esDualOMulti = esDualOMulti,
                esAnime = esAnime,
                esVose = esVose,
                motivo = "Nivel 4: Candidato ambiguo sin marcas latinas"
            )
        }

        // Excepción Anime VOSE/Dual sin etiqueta explícita
        if (esAnime && (esVose || esDualOMulti)) {
            return ClasificacionCastellano(
                nivel = NivelConfianzaCastellano.AMBIGUO,
                esDualOMulti = esDualOMulti,
                esAnime = true,
                esVose = esVose,
                motivo = "Excepción Anime (VOSE/Dual)"
            )
        }

        return ClasificacionCastellano(
            nivel = NivelConfianzaCastellano.NO_CASTELLANO,
            esDualOMulti = esDualOMulti,
            esAnime = esAnime,
            esVose = esVose,
            descartadoPorLatino = tieneLatino,
            motivo = if (tieneLatino) "Marcador latino detectado" else "Sin marcadores de Castellano"
        )
    }
}
