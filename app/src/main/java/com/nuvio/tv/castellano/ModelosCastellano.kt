package com.nuvio.tv.castellano

enum class CastellanoMode(val label: String) {
    SOLO_CASTELLANO("Solo Castellano"),
    PREFERIR_CASTELLANO("Preferir Castellano"),
    VOSE("VOSE (Subtitulado)");

    fun next(): CastellanoMode {
        val values = entries
        return values[(ordinal + 1) % values.size]
    }
}

enum class NivelConfianzaCastellano {
    CONFIRMADO,
    DEDUCIDO,
    AMBIGUO,
    NO_CASTELLANO
}

data class ClasificacionCastellano(
    val nivel: NivelConfianzaCastellano,
    val esDualOMulti: Boolean = false,
    val esAnime: Boolean = false,
    val esVose: Boolean = false,
    val descartadoPorLatino: Boolean = false,
    val motivo: String = ""
)
