package com.nuvio.tv.core.atmosphere.motion

/**
 * Cherry blossom. Petals flutter or tumble, come off the tree in gusts, and one piece in eleven is a whole
 * flower. Also the spring blossom of Easter in the northern hemisphere.
 */
class SakuraMotion(tier: AtmosTier, sprites: AtmosSprites, seed: Int, mood: String? = null) : AtmosPetalMotion(
    MOOD_NAMES, MOODS, mood, seed,
    petalCount = if (tier == AtmosTier.ENHANCED) 50 else 22,
    lightCount = if (tier == AtmosTier.ENHANCED) 9 else 5,
    fronts = sprites.run("petal", 8) + arrayOf(sprites["petal0"], sprites["petal2"], sprites["blossom0"]),
    backs = null,
    sprLight = sprites.run("light", 3),
    sizeMin = 12f, sizeMax = 20f, fallMin = 38f, fallMax = 62f, glide = 46f,
    tumbleShare = 0.35f, gustLength = 1250f, spawnLeft = 220f
) {
    companion object {
        val MOOD_NAMES = listOf("slowDrift", "gusts", "petalShower")

        // steady wind, gust crest, gust front speed, fall speed, flutter rhythm, share of petals out, far lights
        private val MOODS = arrayOf(
            floatArrayOf(6f, 28f, 120f, 0.80f, 0.85f, 0.70f, 1.0f),
            floatArrayOf(12f, 125f, 210f, 1.00f, 1.00f, 1.00f, 0.8f),
            floatArrayOf(3f, 14f, 100f, 1.25f, 1.10f, 1.00f, 1.25f)
        )
    }
}
