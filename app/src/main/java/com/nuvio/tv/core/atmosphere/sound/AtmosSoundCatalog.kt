package com.nuvio.tv.core.atmosphere.sound

import com.nuvio.tv.domain.model.AtmosphereTheme

/** A one-shot under assets/atmosphere; [delay] is how long after its cue it starts, in seconds. */
class AtmosClip(
    val file: String,
    val seconds: Float,
    val delay: ClosedFloatingPointRange<Float> = 0f..0f,
    val gainDb: Float = 0f
)

/** Moments with nothing in the picture to hang on: the first comes [firstMs] after the sound wakes, then one every [gapMs]. */
class AtmosTimed(val clips: List<AtmosClip>, val firstMs: LongRange, val gapMs: LongRange)

/** Thins a cue that comes often: only [share] of them are answered, and none for [restMs] after one that was. */
class AtmosCueRule(val share: Float, val restMs: Long)

/** A looping layer and its level in the mix. */
data class AtmosBed(val file: String, val gainDb: Float = 0f)

/** What a mood sounds like: its layers, and the details that may fall over them. */
class AtmosMix(val beds: List<AtmosBed>, val extras: List<AtmosClip> = emptyList())

class AtmosBackground(private val moods: Map<String, AtmosMix>) {
    fun mix(mood: String): AtmosMix? = moods[mood]
    val bedFiles: Set<String> get() = moods.values.flatMap { mix -> mix.beds.map { it.file } }.toSet()
    val files: Set<String> get() = moods.values.flatMap { mix -> mix.beds.map { it.file } + mix.extras.map { it.file } }.toSet()
}

/** Every sound the themes can play. Levels are baked into the files; a file that is not in the build is skipped. */
object AtmosSoundCatalog {
    const val ROOT = "atmosphere"
    private const val CRACKLE_AFTER = 0.3f

    val thunder = listOf(
        AtmosClip("storm/thunder_overhead.ogg", 12.3f, 0.15f..0.35f),
        AtmosClip("storm/thunder_near.ogg", 14.8f, 0.3f..0.7f),
        AtmosClip("storm/thunder_mid.ogg", 13.3f, 0.8f..1.4f),
        AtmosClip("storm/thunder_mid_2.ogg", 14.3f, 0.9f..1.6f),
        AtmosClip("storm/thunder_roll_2.ogg", 12.3f, 0.8f..1.4f),
        AtmosClip("storm/thunder_late.ogg", 14.3f, 0.9f..1.6f),
        AtmosClip("storm/thunder_distant.ogg", 16f, 1.8f..3f),
        AtmosClip("storm/thunder_distant_2.ogg", 14.3f, 1.8f..3f)
    )

    /** The answers to a flash far behind the rain, later than after a strike: the distant rolls, or a mid one held back. */
    val farThunder = listOf(
        AtmosClip("storm/thunder_distant.ogg", 16f, 2.5f..4.5f),
        AtmosClip("storm/thunder_distant_2.ogg", 14.3f, 2.5f..4.5f),
        AtmosClip("storm/thunder_mid_2.ogg", 14.3f, 2.5f..4.5f, gainDb = -6f)
    )

    val bursts = listOf(
        AtmosClip("new_year/boom_big.ogg", 3.5f),
        AtmosClip("new_year/boom_high.ogg", 3f),
        AtmosClip("new_year/boom_3.ogg", 3f),
        AtmosClip("new_year/boom_4.ogg", 3.5f)
    )

    val crackles = listOf(
        AtmosClip("new_year/crackle_dense.ogg", 3f, CRACKLE_AFTER..CRACKLE_AFTER),
        AtmosClip("new_year/crackle_glitter.ogg", 3f, CRACKLE_AFTER..CRACKLE_AFTER)
    )

    val firecrackers = listOf(
        AtmosClip("lunar_new_year/moment_firecrackers_1.ogg", 5.8f),
        AtmosClip("lunar_new_year/moment_firecrackers_2.ogg", 8.5f),
        AtmosClip("lunar_new_year/moment_firecrackers_3.ogg", 4.8f)
    )

    val sleighBells = listOf(
        AtmosClip("christmas/moment_sleigh_far_1.ogg", 7.5f),
        AtmosClip("christmas/moment_sleigh_far_2.ogg", 7f),
        AtmosClip("christmas/moment_sleigh_far_3.ogg", 7f)
    )

    val petalGust = AtmosClip("valentines/moment_gust.ogg", 6f)

    val carPass = AtmosClip("noir/moment_car_pass.ogg", 5.766f)

    val deepRipple = AtmosClip("bioluminescent/moment_ripple.ogg", 3f)

    private val timedMoments = mapOf(
        AtmosphereTheme.LUNAR_NEW_YEAR to AtmosTimed(firecrackers, 20_000L..40_000L, 60_000L..180_000L),
        AtmosphereTheme.CHRISTMAS to AtmosTimed(sleighBells, 45_000L..90_000L, 150_000L..300_000L)
    )

    private val cueRules = mapOf(
        AtmosphereTheme.VALENTINES to AtmosCueRule(share = 0.25f, restMs = 120_000L),
        AtmosphereTheme.BIOLUMINESCENT to AtmosCueRule(share = 0.6f, restMs = 6_000L)
    )

    private val rainExtras = listOf(
        AtmosClip("storm/detail_downpipe.ogg", 3f),
        AtmosClip("storm/detail_eave_drips.ogg", 3f),
        AtmosClip("storm/detail_gutter_overflow.ogg", 3f),
        AtmosClip("storm/detail_heavy_band.ogg", 6f),
        AtmosClip("storm/detail_puddle.ogg", 2f),
        AtmosClip("storm/detail_window_gust.ogg", 2.5f)
    )
    private val drizzle = AtmosMix(listOf(AtmosBed("storm/bed_drizzle.ogg")), rainExtras)
    private val downpour = AtmosMix(listOf(AtmosBed("storm/bed_downpour.ogg"), AtmosBed("storm/bed_drizzle.ogg", -4f)), rainExtras)

    private val deepWater = AtmosMix(listOf(AtmosBed("bioluminescent/bed_deep.ogg")))

    private val fireExtras = listOf(
        AtmosClip("cosy/detail_log_settle.ogg", 1.8f),
        AtmosClip("cosy/detail_pop_1.ogg", 1.3f),
        AtmosClip("cosy/detail_pop_2.ogg", 1.3f),
        AtmosClip("cosy/detail_pop_3.ogg", 1.3f),
        AtmosClip("cosy/detail_sap_hiss.ogg", 2.2f),
        AtmosClip("cosy/detail_sparks.ogg", 1.6f)
    )
    private val embers = AtmosMix(listOf(AtmosBed("cosy/bed_embers.ogg")), fireExtras)
    private val fire = AtmosMix(listOf(AtmosBed("cosy/bed_fire.ogg"), AtmosBed("cosy/bed_embers.ogg", -6f)), fireExtras)

    private val leafExtras = listOf(
        AtmosClip("spooky/detail_gust.ogg", 5f),
        AtmosClip("spooky/detail_leaves_1.ogg", 2.6f),
        AtmosClip("spooky/detail_leaves_2.ogg", 2.6f),
        AtmosClip("spooky/detail_leaves_3.ogg", 2.6f)
    )
    private val nightExtras = leafExtras + listOf(
        AtmosClip("spooky/detail_wolf.ogg", 7f),
        AtmosClip("spooky/detail_door.ogg", 2.714f)
    )
    private val breezeBeds = listOf(AtmosBed("spooky/bed_breeze.ogg"))
    private val galeBeds = listOf(AtmosBed("spooky/bed_gale.ogg"), AtmosBed("spooky/bed_breeze.ogg", -6f))

    private val projectorExtras = listOf(
        AtmosClip("cinema/detail_changeover.ogg", 0.7f),
        AtmosClip("cinema/detail_film_flap.ogg", 1.5f),
        AtmosClip("cinema/detail_reel_squeak.ogg", 0.6f)
    )
    private val quietCinema = AtmosMix(listOf(AtmosBed("cinema/bed_room.ogg")))
    private val projector = AtmosMix(listOf(AtmosBed("cinema/bed_mechanism.ogg"), AtmosBed("cinema/bed_room.ogg", -6f)), projectorExtras)

    private val backgrounds = mapOf(
        AtmosphereTheme.STORM to AtmosBackground(mapOf("downpour" to downpour, "drizzle" to drizzle, "passing" to drizzle)),
        AtmosphereTheme.NEON to AtmosBackground(mapOf("rainyRush" to downpour, "afterRain" to drizzle)),
        AtmosphereTheme.NOIR to AtmosBackground(mapOf("rain" to drizzle, "lightRain" to drizzle, "lateNight" to drizzle)),
        AtmosphereTheme.BIOLUMINESCENT to AtmosBackground(mapOf("calm" to deepWater, "lively" to deepWater, "deep" to deepWater)),
        AtmosphereTheme.COSY to AtmosBackground(mapOf("lowEmbers" to embers, "steady" to fire, "lively" to fire)),
        AtmosphereTheme.SPOOKY to AtmosBackground(
            mapOf(
                "thinMist" to AtmosMix(breezeBeds, nightExtras),
                "thickFog" to AtmosMix(breezeBeds, nightExtras),
                "strong" to AtmosMix(galeBeds, nightExtras)
            )
        ),
        AtmosphereTheme.EASTER to AtmosBackground(
            mapOf(
                "stillDay" to AtmosMix(breezeBeds, leafExtras),
                "gusty" to AtmosMix(breezeBeds, leafExtras),
                "strong" to AtmosMix(breezeBeds, leafExtras)
            )
        ),
        AtmosphereTheme.CINEMA to AtmosBackground(mapOf("classic" to projector, "oldPrint" to projector, "cleanPrint" to quietCinema))
    )

    val clips: List<AtmosClip> = thunder + bursts + crackles + firecrackers + sleighBells + petalGust + carPass + deepRipple + rainExtras + fireExtras +
        nightExtras + projectorExtras

    private val blossomWind = AtmosMix(breezeBeds, leafExtras.take(1))
    private val springEaster = AtmosBackground(mapOf("slowDrift" to blossomWind, "gusts" to blossomWind, "petalShower" to blossomWind))

    /** Easter in the northern hemisphere is the Sakura look: the same breeze and gusts, without the dry leaves. */
    fun background(theme: AtmosphereTheme, southern: Boolean): AtmosBackground? =
        if (theme == AtmosphereTheme.EASTER && !southern) springEaster else backgrounds[theme]

    fun cueClips(theme: AtmosphereTheme): List<AtmosClip> = when (theme) {
        AtmosphereTheme.STORM -> thunder
        AtmosphereTheme.NEW_YEAR -> bursts
        AtmosphereTheme.VALENTINES -> listOf(petalGust)
        AtmosphereTheme.NOIR -> listOf(carPass)
        AtmosphereTheme.BIOLUMINESCENT -> listOf(deepRipple)
        else -> emptyList()
    }

    fun cueRule(theme: AtmosphereTheme): AtmosCueRule? = cueRules[theme]

    fun timed(theme: AtmosphereTheme): AtmosTimed? = timedMoments[theme]

    fun opening(theme: AtmosphereTheme, southern: Boolean): String {
        val folder = if (theme == AtmosphereTheme.EASTER && !southern) AtmosphereTheme.SAKURA.code else theme.code
        return "$folder/opening.m4a"
    }

    /** Everything a theme may ask for on Home, so the build's files can be checked once. */
    fun homeFiles(theme: AtmosphereTheme, southern: Boolean): Set<String> {
        val moments = cueClips(theme) + timed(theme)?.clips.orEmpty() +
            if (theme == AtmosphereTheme.NEW_YEAR) crackles else emptyList()
        return moments.map { it.file }.toSet() + background(theme, southern)?.files.orEmpty()
    }
}
