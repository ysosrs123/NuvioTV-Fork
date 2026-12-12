package com.nuvio.tv.castellano

/**
 * Capa forense 1: Muestreo de bloques centrales de pistas SRT/ASS incrustadas
 * para puntuar morfosintaxis peninsular cuando las pistas de audio `spa` no tienen título.
 */
object SubtituloForenseAnalyzer {

    enum class ResultadoForenseSubtitulo {
        PENINSULAR,
        LATINO,
        INDETERMINADO
    }

    private val REGEX_MORFOSINTAXIS_ES = Regex(
        """\b(vosotros|vosotras|vuestro|vuestra|vuestros|vuestras|os\s+\w+|[a-z]+(ais|eis|asteis|isteis))\b""",
        RegexOption.IGNORE_CASE
    )

    private val REGEX_LEXICO_ES = Regex(
        """\b(ordenador|coche|movil|vale|tio|tia|joder|hostia|gilipollas|cabron|curro|currar|pasta|piso|autob[uú]s|zapatillas)\b""",
        RegexOption.IGNORE_CASE
    )

    private val REGEX_ESTUDIOS_ES = Regex(
        """\b(tecnison|soundub|sdi\s*media\s*madrid|deluxe\s*spain|dubbing\s*films|best\s*digital|sonoblok|cinemar|international\s*soundstudio)\b""",
        RegexOption.IGNORE_CASE
    )

    private val REGEX_MARCADORES_LAT = Regex(
        """\b(ustedes|wey|guey|pinche|chido|carro|computadora|celular|platicar|ahorita|boludo|che|chamaco|morro|candiani|sdi\s*media\s*mexico)\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Analiza una muestra de líneas centrales (SRT/ASS) y devuelve el veredicto forense.
     */
    fun analizarMuestraCentral(lineas: List<String>): ResultadoForenseSubtitulo {
        if (lineas.isEmpty()) return ResultadoForenseSubtitulo.INDETERMINADO

        // Tomar bloque central (40% - 60% del archivo) para evitar intros/outros genéricos
        val total = lineas.size
        val start = (total * 0.35).toInt().coerceAtLeast(0)
        val end = (total * 0.65).toInt().coerceAtMost(total)
        val muestra = if (end > start) lineas.subList(start, end) else lineas

        var scoreEs = 0
        var scoreLat = 0

        for (linea in muestra) {
            val clean = linea.replace(Regex("""<[^>]+>|\{[^}]+\}"""), " ")
            scoreEs += REGEX_MORFOSINTAXIS_ES.findAll(clean).count() * 3
            scoreEs += REGEX_LEXICO_ES.findAll(clean).count() * 2
            scoreEs += REGEX_ESTUDIOS_ES.findAll(clean).count() * 5
            scoreLat += REGEX_MARCADORES_LAT.findAll(clean).count() * 3
        }

        return when {
            scoreEs >= 4 && scoreEs > scoreLat * 2 -> ResultadoForenseSubtitulo.PENINSULAR
            scoreLat >= 4 && scoreLat > scoreEs * 2 -> ResultadoForenseSubtitulo.LATINO
            else -> ResultadoForenseSubtitulo.INDETERMINADO
        }
    }
}
