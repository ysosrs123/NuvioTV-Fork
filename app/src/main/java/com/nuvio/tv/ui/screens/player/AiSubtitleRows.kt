@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.player

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.aitranslate.AiSubtitleService
import com.nuvio.tv.core.aitranslate.SecondSubtitlePosition
import com.nuvio.tv.core.aitranslate.SecondSubtitleStyle
import com.nuvio.tv.core.aitranslate.TranslateLanguage
import com.nuvio.tv.core.aitranslate.TranslateLanguages
import com.nuvio.tv.core.aitranslate.TranslateModels
import com.nuvio.tv.core.aitranslate.TranslateStop
import com.nuvio.tv.core.scout.ask.AskProvider
import com.nuvio.tv.domain.model.Subtitle
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.components.PlayerPanelRow
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionButton
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionRow
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.isRtlLayout
import com.nuvio.tv.ui.util.languageCodeToName

internal fun translateLanguageLabel(language: TranslateLanguage): String {
    val name = languageCodeToName(language.code)
    return if (name.equals(language.code, ignoreCase = true)) {
        java.util.Locale.forLanguageTag(language.code).getDisplayName(java.util.Locale.getDefault())
            .replaceFirstChar { it.titlecase(java.util.Locale.getDefault()) }
    } else name
}

private fun languageFor(code: String?): TranslateLanguage? = TranslateLanguages.all.firstOrNull { it.code == code }

/** The service a translation into [language] would use, from the viewer's keys; null without a key. */
@Composable
internal fun rememberTranslateService(language: TranslateLanguage?): AskProvider? {
    val context = LocalContext.current
    // Reading the keys decrypts the vault: off the main thread.
    val provider by produceState<AskProvider?>(null, language?.code) {
        value = language?.let {
            withContext(Dispatchers.IO) { runCatching { AiSubtitleService.get(context).configFor(it)?.provider }.getOrNull() }
        }
    }
    return provider
}

/** "Translate into Dutch" while it is on offer; "Dutch, Translated by AI · 35%" while it runs. */
@Composable
internal fun AiTranslateRow(
    offer: AiTranslateOffer?,
    ui: AiSubtitleUi,
    onTranslate: (String) -> Unit,
    onStop: () -> Unit,
    focusRequester: FocusRequester? = null
) {
    val running = ui.translating && ui.target == AiTranslateTarget.MAIN
    val language = if (running) languageFor(ui.languageCode) else offer?.language
    language ?: return
    val provider = rememberTranslateService(language)
    val label = translateLanguageLabel(language)
    val subtitle = when {
        running -> when {
            ui.progress.stop != TranslateStop.NONE -> stringResource(R.string.ai_subs_translated_stopped)
            ui.progress.finished || ui.progress.total == 0 && !ui.progress.running -> stringResource(R.string.ai_subs_translated)
            else -> stringResource(R.string.ai_subs_translated_progress, ui.progress.percent)
        }
        provider == null -> stringResource(R.string.ai_subs_add_key)
        offer?.languageExists == true -> if (TranslateModels.isRougher(provider)) {
            stringResource(R.string.ai_subs_from_english_instead_rougher, providerLabel(provider))
        } else {
            stringResource(R.string.ai_subs_from_english_instead, providerLabel(provider))
        }
        TranslateModels.isRougher(provider) -> stringResource(R.string.ai_subs_from_service_rougher, providerLabel(provider))
        else -> stringResource(R.string.ai_subs_from_service, providerLabel(provider))
    }
    PlayerPanelRow(
        title = if (running) label else stringResource(R.string.ai_subs_translate_into, label),
        titleEnd = stringResource(R.string.ai_subs_badge),
        subtitle = subtitle,
        selected = running,
        onClick = { if (running) onStop() else onTranslate(language.code) },
        focusRequester = focusRequester
    )
}

/** Arc's own dialog, once per service: what is sent and what is not. */
@Composable
internal fun AiConsentDialog(provider: AskProvider, onAgree: () -> Unit, onDecline: () -> Unit) {
    val turnOn = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { turnOn.requestFocus() }
    }
    val body = when (provider) {
        AskProvider.GEMINI -> stringResource(R.string.ai_subs_consent_body_gemini)
        AskProvider.OPENROUTER -> stringResource(R.string.ai_subs_consent_body_openrouter)
        else -> stringResource(R.string.ai_subs_consent_body, providerLabel(provider))
    }
    NuvioDialog(
        onDismiss = onDecline,
        title = stringResource(R.string.ai_subs_consent_title),
        subtitle = body,
        width = 560.dp,
        solidWithoutBlur = true
    ) {
        if (TranslateModels.isRougher(provider)) {
            Text(
                text = stringResource(R.string.ai_subs_consent_rougher),
                style = MaterialTheme.typography.bodySmall,
                color = NuvioTheme.extendedColors.textSecondary
            )
        }
        SettingsDialogActionRow {
            SettingsDialogActionButton(
                text = stringResource(R.string.ai_subs_turn_on),
                onClick = onAgree,
                primary = true,
                modifier = Modifier.focusRequester(turnOn)
            )
            SettingsDialogActionButton(text = stringResource(R.string.ai_subs_not_now), onClick = onDecline)
        }
    }
}

/** What the second line can show right now. */
internal data class SecondSubtitleOption(
    val choice: SecondSubtitleChoice,
    val title: String,
    val subtitle: String? = null,
    val end: String? = null,
    /** Set for a language with add-on files. */
    val language: String? = null,
    val files: List<Subtitle> = emptyList()
) {
    fun isChosen(second: SecondSubtitleChoice): Boolean = choice == second ||
        language != null && second is SecondSubtitleChoice.Human && normalizeOverlayLanguageKey(second.subtitle.lang) == language
}

@Composable
internal fun secondSubtitleOptions(
    ui: AiSubtitleUi,
    addonSubtitles: List<Subtitle>,
    selectedAddon: Subtitle?,
    preferredLanguage: String?,
    installedAddonOrder: List<String>
): List<SecondSubtitleOption> {
    val options = ArrayList<SecondSubtitleOption>()
    options += SecondSubtitleOption(SecondSubtitleChoice.Off, stringResource(R.string.ai_subs_second_off))
    val mainTranslating = ui.translating && ui.target == AiTranslateTarget.MAIN
    val mainKey = selectedAddon?.let { normalizeOverlayLanguageKey(it.lang) }
    if (mainTranslating) {
        options += SecondSubtitleOption(
            SecondSubtitleChoice.Original,
            stringResource(R.string.ai_subs_second_original, languageCodeToName("en"))
        )
    } else if (selectedAddon != null && TranslateLanguages.isEnglish(selectedAddon.lang)) {
        val language = TranslateLanguages.forPreference(preferredLanguage)?.takeUnless { TranslateLanguages.isEnglish(preferredLanguage) }
        val provider = rememberTranslateService(language)
        if (language != null) {
            val label = translateLanguageLabel(language)
            options += SecondSubtitleOption(
                SecondSubtitleChoice.Ai(language.code),
                stringResource(R.string.ai_subs_translate_into, label),
                subtitle = if (provider == null) stringResource(R.string.ai_subs_add_key)
                else stringResource(R.string.ai_subs_from_service, providerLabel(provider)),
                end = stringResource(R.string.ai_subs_badge)
            )
        }
    }
    val chosen = (ui.second as? SecondSubtitleChoice.Human)?.subtitle
    secondSubtitleFiles(addonSubtitles, installedAddonOrder)
        .filterKeys { it != mainKey }
        .map { (key, files) ->
            val shown = files.firstOrNull { it.url == chosen?.url } ?: files.first()
            SecondSubtitleOption(
                SecondSubtitleChoice.Human(files.first()), languageCodeToName(key), subtitle = shown.addonName,
                end = files.size.toString().takeIf { files.size > 1 }, language = key, files = files
            )
        }
        .sortedBy { it.title }
        .forEach { options += it }
    return options
}

@Composable
internal fun secondSubtitleValue(ui: AiSubtitleUi): String = when (val choice = ui.second) {
    SecondSubtitleChoice.Off -> stringResource(R.string.ai_subs_second_off)
    SecondSubtitleChoice.Original -> languageCodeToName("en")
    is SecondSubtitleChoice.Ai -> stringResource(
        R.string.ai_subs_second_ai_value,
        languageFor(choice.languageCode)?.let(::translateLanguageLabel) ?: choice.languageCode
    )
    is SecondSubtitleChoice.Human -> languageCodeToName(normalizeOverlayLanguageKey(choice.subtitle.lang))
}

private val secondTextColors: List<Pair<Int?, Int>> = listOf(
    SecondSubtitleStyle.SOFT_YELLOW to R.string.ai_subs_color_soft_yellow,
    null to R.string.ai_subs_style_same,
    0xFFFFFFFF.toInt() to R.string.ai_subs_color_white,
    0xFFD9D9D9.toInt() to R.string.ai_subs_color_grey,
    0xFFFFFF00.toInt() to R.string.ai_subs_color_yellow,
    0xFF00FFFF.toInt() to R.string.ai_subs_color_cyan,
    0xFF90EE90.toInt() to R.string.ai_subs_color_green
)

private val secondBackgrounds: List<Pair<Int?, Int>> = listOf(
    null to R.string.ai_subs_style_same,
    0x00000000 to R.string.ai_subs_bg_none,
    0x80000000.toInt() to R.string.ai_subs_bg_half,
    0xFF000000.toInt() to R.string.ai_subs_bg_black
)

/** The second subtitle's own delay: left and right move it, OK puts it back to 0. */
@Composable
internal fun SecondSubtitleDelayRow(delayMs: Int, onChange: (Int?) -> Unit) {
    val rtl = isRtlLayout()
    PlayerPanelRow(
        title = stringResource(R.string.ai_subs_second_delay),
        titleEnd = "\u2039  ${secondDelayText(delayMs)}  \u203A",
        subtitle = stringResource(R.string.ai_subs_second_delay_sub),
        selected = false,
        onClick = { onChange(null) },
        modifier = Modifier.onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.nativeKeyEvent.keyCode) {
                android.view.KeyEvent.KEYCODE_DPAD_LEFT -> { onChange(if (rtl) SUBTITLE_DELAY_STEP_MS else -SUBTITLE_DELAY_STEP_MS); true }
                android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> { onChange(if (rtl) -SUBTITLE_DELAY_STEP_MS else SUBTITLE_DELAY_STEP_MS); true }
                else -> false
            }
        }
    )
}

internal fun secondDelayText(delayMs: Int): String =
    if (delayMs == 0) "0 s" else "%+.1f s".format(java.util.Locale.ROOT, delayMs / 1000f)

private fun <T> List<T>.after(current: T): T = this[(indexOf(current) + 1).mod(size)]

/** Settings of the second line: left and right change size, OK moves through the choices. */
@Composable
internal fun SecondSubtitleStyleRows(style: SecondSubtitleStyle, onChange: ((SecondSubtitleStyle) -> SecondSubtitleStyle) -> Unit) {
    val rtl = isRtlLayout()
    fun sizeBy(step: Int) = onChange {
        it.copy(sizePercent = (it.sizePercent + step).coerceIn(SecondSubtitleStyle.MIN_SIZE_PERCENT, SecondSubtitleStyle.MAX_SIZE_PERCENT))
    }
    PlayerPanelRow(
        title = stringResource(R.string.ai_subs_style_size),
        titleEnd = "${style.sizePercent}%",
        selected = false,
        onClick = { onChange { it.copy(sizePercent = if (it.sizePercent >= SecondSubtitleStyle.MAX_SIZE_PERCENT) SecondSubtitleStyle.MIN_SIZE_PERCENT else it.sizePercent + 5) } },
        modifier = Modifier.onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.nativeKeyEvent.keyCode) {
                android.view.KeyEvent.KEYCODE_DPAD_LEFT -> { sizeBy(if (rtl) 5 else -5); true }
                android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> { sizeBy(if (rtl) -5 else 5); true }
                else -> false
            }
        }
    )
    val colorLabel = secondTextColors.firstOrNull { it.first == style.textColor }?.second
    PlayerPanelRow(
        title = stringResource(R.string.ai_subs_style_text_color),
        titleEnd = colorLabel?.let { stringResource(it) } ?: "#%06X".format(0xFFFFFF and (style.textColor ?: 0)),
        selected = false,
        onClick = {
            onChange { current ->
                val colors = secondTextColors.map { it.first }
                current.copy(textColor = if (current.textColor in colors) colors.after(current.textColor) else colors.first())
            }
        }
    )
    PlayerPanelRow(
        title = stringResource(R.string.ai_subs_style_position),
        titleEnd = stringResource(if (style.position == SecondSubtitlePosition.TOP) R.string.ai_subs_style_top else R.string.ai_subs_style_above_main),
        selected = false,
        onClick = { onChange { it.copy(position = SecondSubtitlePosition.entries.after(it.position)) } }
    )
    val fonts = listOf<com.nuvio.tv.domain.model.SubtitleFont?>(null) + com.nuvio.tv.domain.model.SubtitleFont.entries
    PlayerPanelRow(
        title = stringResource(R.string.ai_subs_style_font),
        titleEnd = if (style.fontSameAsMain) stringResource(R.string.ai_subs_style_same)
        else style.font?.displayName ?: stringResource(R.string.sub_font_default),
        selected = false,
        onClick = {
            onChange { current ->
                if (current.fontSameAsMain) current.copy(fontSameAsMain = false, font = fonts.first())
                else {
                    val next = fonts.indexOf(current.font) + 1
                    if (next >= fonts.size) current.copy(fontSameAsMain = true, font = null) else current.copy(font = fonts[next])
                }
            }
        }
    )
    PlayerPanelRow(
        title = stringResource(R.string.ai_subs_style_background),
        titleEnd = stringResource(secondBackgrounds.firstOrNull { it.first == style.backgroundColor }?.second ?: R.string.ai_subs_style_same),
        selected = false,
        onClick = { onChange { current -> current.copy(backgroundColor = secondBackgrounds.map { it.first }.after(current.backgroundColor)) } }
    )
    PlayerPanelRow(
        title = stringResource(R.string.ai_subs_style_outline),
        titleEnd = triStateLabel(style.outline),
        selected = false,
        onClick = { onChange { it.copy(outline = nextTriState(it.outline)) } }
    )
    PlayerPanelRow(
        title = stringResource(R.string.ai_subs_style_shadow),
        titleEnd = triStateLabel(style.shadow),
        selected = false,
        onClick = { onChange { it.copy(shadow = nextTriState(it.shadow)) } }
    )
}

@Composable
private fun triStateLabel(value: Boolean?): String = stringResource(
    when (value) {
        null -> R.string.ai_subs_style_same
        true -> R.string.ai_subs_style_on
        false -> R.string.ai_subs_style_off
    }
)

private fun nextTriState(value: Boolean?): Boolean? = when (value) {
    null -> true
    true -> false
    false -> null
}

@Composable
internal fun SecondStyleTabRows(secondTab: Boolean, onTab: (Boolean) -> Unit) {
    PlayerPanelRow(
        title = stringResource(R.string.ai_subs_main_subtitle),
        selected = !secondTab,
        onClick = { onTab(false) }
    )
    PlayerPanelRow(
        title = stringResource(R.string.ai_subs_second),
        selected = secondTab,
        onClick = { onTab(true) },
        modifier = Modifier.padding(bottom = 4.dp)
    )
}
