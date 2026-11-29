package com.nuvio.tv.core.atmosphere.motion

/** Rose petals: heavy and cupped, so most rock rather than spin, and the paler underside shows as they turn. */
class ValentinesMotion(tier: AtmosTier, sprites: AtmosSprites, seed: Int, mood: String? = null) : AtmosPetalMotion(
    MOOD_NAMES, MOODS, mood, seed,
    petalCount = if (tier == AtmosTier.ENHANCED) 36 else 16,
    lightCount = if (tier == AtmosTier.ENHANCED) 9 else 5,
    fronts = sprites.run("rose", 6),
    backs = sprites.run("roseBack", 6),
    sprLight = sprites.run("light", 3),
    sizeMin = 15f, sizeMax = 26f, fallMin = 58f, fallMax = 86f, glide = 38f,
    tumbleShare = 0.2f, gustLength = 1500f, spawnLeft = 120f
) {
    companion object {
        val MOOD_NAMES = listOf("slowFall", "drift", "strong")

        // steady wind, gust crest, gust front speed, fall speed, flutter rhythm, share of petals out, far lights
        private val MOODS = arrayOf(
            floatArrayOf(4f, 22f, 110f, 0.82f, 0.85f, 0.65f, 1.0f),
            floatArrayOf(10f, 75f, 160f, 1.00f, 1.00f, 0.85f, 0.9f),
            floatArrayOf(6f, 50f, 150f, 1.00f, 1.00f, 1.00f, 1.3f)
        )
    }
}
