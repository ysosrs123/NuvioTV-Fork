package com.nuvio.tv.core.atmosphere.motion

/**
 * Autumn leaves for Easter in the southern hemisphere: broad leaves rock in wide slow swings, narrow ones spin
 * away, the underside shows as they turn, and gust fronts sweep them sideways. The north uses [SakuraMotion].
 */
class EasterMotion(tier: AtmosTier, sprites: AtmosSprites, seed: Int, mood: String? = null) : AtmosPetalMotion(
    MOOD_NAMES, MOODS, mood, seed,
    petalCount = if (tier == AtmosTier.ENHANCED) 30 else 14,
    lightCount = 0,
    fronts = sprites.run("leaf", 10),
    backs = sprites.run("leafBack", 10),
    sprLight = emptyArray(),
    sizeMin = 22f, sizeMax = 38f, fallMin = 62f, fallMax = 96f, glide = 62f,
    tumbleShare = 0.4f, gustLength = 1100f, spawnLeft = 320f
) {
    companion object {
        val MOOD_NAMES = listOf("stillDay", "gusty", "strong")

        // steady wind, gust crest, gust front speed, fall speed, flutter rhythm, share of leaves out, far lights (none)
        private val MOODS = arrayOf(
            floatArrayOf(5f, 35f, 140f, 0.85f, 0.80f, 0.60f, 0f),
            floatArrayOf(14f, 190f, 250f, 1.00f, 1.00f, 0.90f, 0f),
            floatArrayOf(18f, 235f, 290f, 1.05f, 1.10f, 1.00f, 0f)
        )
    }
}
