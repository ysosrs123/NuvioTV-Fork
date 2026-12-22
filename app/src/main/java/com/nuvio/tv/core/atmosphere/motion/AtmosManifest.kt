package com.nuvio.tv.core.atmosphere.motion

import com.nuvio.tv.core.atmosphere.AtmospherePhase
import com.nuvio.tv.domain.model.AtmosphereTheme
import org.json.JSONObject

object AtmosManifest {
    fun parse(json: String): AtmosSprites {
        val list = JSONObject(json).getJSONArray("sprites")
        val sprites = HashMap<String, AtmosSprite>(list.length() * 2)
        for (i in 0 until list.length()) {
            val entry = list.getJSONObject(i)
            val rect = entry.getJSONArray("rect")
            val anchor = entry.getJSONArray("anchor")
            sprites[entry.getString("name")] = AtmosSprite(
                rect.getInt(0), rect.getInt(1), rect.getInt(2), rect.getInt(3),
                anchor.getDouble(0).toFloat(), anchor.getDouble(1).toFloat()
            )
        }
        return AtmosSprites(sprites)
    }
}

object AtmosMotions {
    /** The sound switches show. */
    fun soundReady(): Boolean = true

    /** The intro plays the themed openings, so their switch shows. */
    fun openingSoundReady(): Boolean = true

    /** Its switch shows once a background layer is in the build. */
    fun backgroundSoundReady(): Boolean = true

    fun decorationsReady(): Boolean = true

    /** Every theme has a motion now; kept so a theme can be held back again. */
    fun has(theme: AtmosphereTheme): Boolean = true

    /** Easter in the northern hemisphere is spring blossom: the Sakura atlas and motion. */
    fun assetFolder(theme: AtmosphereTheme, southern: Boolean = true): String =
        if (theme == AtmosphereTheme.EASTER && !southern) "atmosphere/${AtmosphereTheme.SAKURA.code}" else "atmosphere/${theme.code}"

    /** Themes that put something on the focused card. */
    fun hasFocusDetail(theme: AtmosphereTheme): Boolean =
        theme == AtmosphereTheme.CHRISTMAS || theme == AtmosphereTheme.STORM || theme == AtmosphereTheme.NEON ||
            theme == AtmosphereTheme.BIOLUMINESCENT

    fun create(
        theme: AtmosphereTheme, tier: AtmosTier, sprites: AtmosSprites, seed: Int, lessFlashing: Boolean,
        phase: AtmospherePhase = AtmospherePhase.NORMAL, strong: Boolean = false, southern: Boolean = true
    ): AtmosMotion? = when (theme) {
        AtmosphereTheme.CHRISTMAS -> ChristmasMotion(tier, sprites, seed)
        AtmosphereTheme.STORM -> StormMotion(tier, sprites, seed, lessFlashing = lessFlashing)
        AtmosphereTheme.NEW_YEAR -> NewYearMotion(tier, sprites, seed, NewYearMotion.modeFor(phase), lessFlashing = lessFlashing)
        AtmosphereTheme.SPOOKY -> SpookyMotion(tier, sprites, seed, strong)
        AtmosphereTheme.LUNAR_NEW_YEAR -> LunarNewYearMotion(tier, sprites, seed, strong)
        AtmosphereTheme.COSY -> CosyMotion(tier, sprites, seed)
        AtmosphereTheme.CINEMA -> CinemaMotion(tier, sprites, seed)
        AtmosphereTheme.NEON -> NeonMotion(tier, sprites, seed, lessFlashing = lessFlashing)
        AtmosphereTheme.NOIR -> NoirMotion(tier, sprites, seed)
        AtmosphereTheme.BIOLUMINESCENT -> BioluminescentMotion(tier, sprites, seed)
        AtmosphereTheme.SAKURA -> SakuraMotion(tier, sprites, seed)
        AtmosphereTheme.VALENTINES -> ValentinesMotion(tier, sprites, seed)
        AtmosphereTheme.EASTER -> if (southern) EasterMotion(tier, sprites, seed) else SakuraMotion(tier, sprites, seed)
    }
}
