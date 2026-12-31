package com.nuvio.tv.core.scout

import java.util.Locale

/** The box's own region from Android's system settings, never Arc's chosen language; two letters or nothing. */
internal fun scoutBoxRegion(system: Locale?): String? =
    system?.country?.uppercase(Locale.ROOT)?.takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' } }

internal fun scoutBoxRegion(): String? =
    scoutBoxRegion(runCatching { android.content.res.Resources.getSystem().configuration.locales[0] }.getOrNull())

/** A region the viewer picked; two letters or nothing. */
internal fun scoutRegionOverride(raw: String?): String? =
    raw?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' } }

@Volatile
private var activeRegionOverride: String? = null

internal fun setScoutRegionOverride(raw: String?) {
    activeRegionOverride = scoutRegionOverride(raw)
}

/** Where the viewer lives: the viewer's chosen region, else the box's region, else the app language's country. */
internal fun scoutRegion(override: String?, box: String?, app: Locale): String =
    scoutRegionOverride(override) ?: box ?: app.country

/** Where the viewer lives: the box's region, or the app language's country when the box has none. */
internal fun scoutRegion(box: String?, app: Locale): String = scoutRegion(null, box, app)

internal fun scoutRegion(): String = scoutRegion(activeRegionOverride, scoutBoxRegion(), Locale.getDefault())

/** Automatic: the box's region, or the app language's country when the box has none. */
internal fun scoutAutoRegion(app: Locale = Locale.getDefault()): String =
    scoutRegion(null, scoutBoxRegion(), app)

/** Every ISO country with its display name in the app's language, sorted by display name. */
internal fun scoutRegionChoices(app: Locale): List<Pair<String, String>> =
    Locale.getISOCountries()
        .map { code -> code to scoutRegionName(code, app) }
        .sortedBy { it.second.lowercase(Locale.ROOT) }

/** A region's name in the app's language. */
internal fun scoutRegionName(country: String, app: Locale): String =
    Locale("", country).getDisplayCountry(app).ifBlank { country }

/** A title's rating in the viewer's country, else the US one. */
internal fun scoutCertification(country: String, ratingIn: (String) -> String?): String? =
    ratingIn(country.uppercase(Locale.ROOT)) ?: ratingIn("US")
