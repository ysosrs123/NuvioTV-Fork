package com.nuvio.tv.ui.screens.settings

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.nuvio.tv.MainActivity
import com.nuvio.tv.R
import com.nuvio.tv.core.aitranslate.AiSubtitleService
import com.nuvio.tv.core.aitranslate.TranslateModels
import com.nuvio.tv.core.scout.ask.AskProvider
import com.nuvio.tv.ui.screens.player.AiConsentDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The AI keys AI subtitles and Scout use. The page is the same one Scout opens. The keys and the daily limit
 * also serve Scout, so they stay open with an external player; only the translation rows follow [enabled].
 */
@Composable
internal fun aiSubtitleSettingsItems(enabled: Boolean) {
    val context = LocalContext.current
    val service = remember(context) { AiSubtitleService.get(context) }
    var keys by remember { mutableStateOf<Set<AskProvider>>(emptySet()) }
    var quality by remember { mutableStateOf(false) }
    var automatic by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<List<AskProvider>>(emptyList()) }
    var limitCents by remember { mutableStateOf<Int?>(AiSubtitleService.DEFAULT_LIMIT_CENTS) }
    var spentMicro by remember { mutableStateOf(0L) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            keys = withContext(Dispatchers.IO) { runCatching { service.keys().keys }.getOrDefault(emptySet()) }
            quality = keys.any { service.higherQuality(it) }
            limitCents = service.dailyLimitCents
            // Without the viewer's agreement nothing is sent, so the row says off and asks when it is turned on.
            automatic = service.translateAutomatically && keys.any(service::hasConsent)
            spentMicro = service.spentTodayMicroUsd()
        }
    }
    SettingsActionRow(
        title = stringResource(R.string.ai_subs_keys_title),
        subtitle = stringResource(R.string.ai_subs_keys_sub),
        value = if (keys.isEmpty()) stringResource(R.string.scout_question_settings_none)
        else keys.joinToString(", ") { com.nuvio.tv.ui.screens.player.providerLabel(it) },
        onClick = { context.openAppLink("nuvio://ai-keys") }
    )
    if (keys.isNotEmpty()) {
        SettingsActionRow(
            title = stringResource(R.string.ai_subs_limit_title),
            subtitle = stringResource(R.string.ai_subs_limit_sub, formatUsd(spentMicro)),
            value = limitCents?.let { stringResource(R.string.ai_subs_limit_value, formatUsd(it * 10_000L)) }
                ?: stringResource(R.string.ai_subs_limit_none),
            onClick = {
                val choices = AiSubtitleService.LIMIT_CHOICES_CENTS
                val next = choices[(choices.indexOf(limitCents) + 1).mod(choices.size)]
                limitCents = next
                service.dailyLimitCents = next
            }
        )
    }
    if (keys.isNotEmpty()) {
        SettingsToggleRow(
            title = stringResource(R.string.ai_subs_auto_title),
            subtitle = stringResource(R.string.ai_subs_auto_sub),
            checked = automatic,
            onToggle = {
                if (!automatic && keys.none(service::hasConsent)) {
                    asking = keys.toList()
                } else {
                    automatic = !automatic
                    service.translateAutomatically = automatic
                }
            },
            enabled = enabled,
            expandSubtitleOnFocus = true,
        )
    }
    asking.firstOrNull()?.let { provider ->
        AiConsentDialog(
            provider = provider,
            onAgree = {
                service.giveConsent(provider)
                automatic = true
                service.translateAutomatically = true
                asking = asking.drop(1)
            },
            onDecline = { asking = asking.drop(1) }
        )
    }
    if (keys.any(TranslateModels::hasStrongerModel)) {
        SettingsToggleRow(
            title = stringResource(R.string.ai_subs_quality_title),
            subtitle = stringResource(R.string.ai_subs_quality_all_sub),
            checked = quality,
            onToggle = {
                quality = !quality
                keys.forEach { service.setHigherQuality(it, quality) }
            },
            enabled = enabled,
            expandSubtitleOnFocus = true,
        )
    }
}

private fun formatUsd(microUsd: Long): String = "US$" + String.format(java.util.Locale.ROOT, "%.2f", microUsd / 1_000_000.0)


private fun Context.openAppLink(link: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link))
    val screen = findMainScreen()
    if (screen != null) {
        intent.setClass(screen, screen.javaClass).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
    } else {
        intent.setPackage(packageName)
    }
    startActivity(intent)
}

private tailrec fun Context.findMainScreen(): MainActivity? = when (this) {
    is MainActivity -> this
    is ContextWrapper -> baseContext.findMainScreen()
    else -> null
}
