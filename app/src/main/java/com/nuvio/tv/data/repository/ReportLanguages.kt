package com.nuvio.tv.data.repository

import android.content.res.Resources
import com.nuvio.tv.data.local.AudioLanguageOption
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.SubtitleStyleSettings
import java.util.Locale

internal const val REPORT_LANGUAGES_FACT = "Languages"

/** The language choices of the profile in use and the box's own languages, as one line. Codes only. */
internal fun reportLanguagesText(settings: PlayerSettings, deviceLanguages: List<String>): String {
    val subtitles = settings.subtitleStyle
    val audio = listOfNotNull(settings.preferredAudioLanguage, settings.secondaryPreferredAudioLanguage)
    val wanted = listOfNotNull(
        reportFirstSubtitleLanguage(subtitles),
        reportSubtitleLanguage(subtitles.secondaryPreferredLanguage),
        reportSubtitleLanguage(subtitles.tertiaryPreferredLanguage)
    )
    return listOf(
        "audio ${audio.joinToString(" > ")}",
        "subtitles ${wanted.joinToString(" > ")}",
        "forced ${yesNo(subtitles.useForcedSubtitles)}",
        "only these ${yesNo(subtitles.showOnlyPreferredLanguages)}",
        "device ${deviceLanguages.take(DEVICE_LANGUAGES_SHOWN).joinToString(" > ").ifEmpty { "unknown" }}"
    ).joinToString("; ")
}

internal fun reportDeviceLanguages(): List<String> {
    val locales = Resources.getSystem().configuration.locales
    return List(locales.size()) { reportLanguageCode(locales[it]) }.distinct()
}

/** Language and script only: a region says where the viewer lives, so it stays just where Arc has separate texts for it. */
internal fun reportLanguageCode(locale: Locale): String {
    val bare = Locale.Builder().setLanguage(locale.language).setScript(locale.script).build().toLanguageTag()
    val withRegion = "${locale.language}-${locale.country}"
    return if (withRegion in REGIONS_WITH_OWN_TEXTS) withRegion else bare
}

/** A language the viewer never chose follows the box and can name its country, so it reads as the box's own. */
internal fun reportFirstSubtitleLanguage(style: SubtitleStyleSettings): String =
    if (style.isPreferredLanguageSystemDefault) AudioLanguageOption.DEVICE else withoutEnglishRegion(style.preferredLanguage)

internal fun reportSubtitleLanguage(code: String?): String? = code?.let(::withoutEnglishRegion)

private fun withoutEnglishRegion(code: String): String = if (code.startsWith("en-", ignoreCase = true)) "en" else code

private fun yesNo(value: Boolean): String = if (value) "yes" else "no"

private const val DEVICE_LANGUAGES_SHOWN = 4
private val REGIONS_WITH_OWN_TEXTS = setOf("pt-BR", "pt-PT", "es-419")
