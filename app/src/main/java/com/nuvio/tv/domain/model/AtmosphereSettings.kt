package com.nuvio.tv.domain.model

enum class AtmosphereMode { OFF, SPECIAL_DAYS, ALWAYS }

enum class AtmosphereTheme(val code: String, val specialDay: Boolean) {
    CHRISTMAS("christmas", true),
    NEW_YEAR("new_year", true),
    SPOOKY("spooky", true),
    LUNAR_NEW_YEAR("lunar_new_year", true),
    VALENTINES("valentines", true),
    EASTER("easter", true),
    STORM("storm", false),
    COSY("cosy", false),
    CINEMA("cinema", false),
    SAKURA("sakura", false),
    NEON("neon", false),
    NOIR("noir", false),
    BIOLUMINESCENT("bioluminescent", false);

    companion object {
        val specialDays: List<AtmosphereTheme> = entries.filter { it.specialDay }
        val anyTime: List<AtmosphereTheme> = entries.filterNot { it.specialDay }
        fun fromCode(code: String?): AtmosphereTheme? = entries.firstOrNull { it.code == code }
    }
}

enum class AtmosphereAmount { LESS, NORMAL, MORE }

data class AtmosphereSettings(
    val mode: AtmosphereMode = AtmosphereMode.SPECIAL_DAYS,
    val alwaysTheme: AtmosphereTheme = AtmosphereTheme.STORM,
    val skippedSpecialDays: Set<AtmosphereTheme> = emptySet(),
    val amount: AtmosphereAmount = AtmosphereAmount.NORMAL,
    val openingSound: Boolean = true,
    val momentSounds: Boolean = true,
    val backgroundSound: Boolean = false,
    val lessFlashing: Boolean = false,
    val avatarDecorations: Boolean = true,
    val greeting: Boolean = true
)
