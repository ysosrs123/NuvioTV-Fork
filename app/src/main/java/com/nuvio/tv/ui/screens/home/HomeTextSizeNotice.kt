package com.nuvio.tv.ui.screens.home

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.data.local.DeviceUiPreferenceStore
import com.nuvio.tv.domain.model.DeviceUiPreferences
import com.nuvio.tv.domain.model.UiScaleMode
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.components.PanelActionRow
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.v2.appearance.LocalDeviceUiPreferences
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.scale.UiScaleResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val NOTICE_DELAY_MS = 1_500L

/** True when the viewer had made Arc larger than it would be by itself, which larger text now does a second time. */
internal fun madeLarger(preferences: DeviceUiPreferences, automaticPercent: Int): Boolean =
    if (preferences.uiScaleMode == UiScaleMode.MANUAL) preferences.manualUiScalePercent > automaticPercent
    else preferences.autoScaleFineTunePercent > 0

internal fun DeviceUiPreferences.atNormalSize(): DeviceUiPreferences =
    copy(uiScaleMode = UiScaleMode.AUTOMATIC, autoScaleFineTunePercent = 0)

/** Looked at once on each box, the first time Arc's Home is ready, so a size chosen later is never questioned. */
private class TextSizeNoticeStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("text_size_notice", Context.MODE_PRIVATE)
    fun firstLook(): Boolean = !prefs.getBoolean("looked", false).also { if (!it) prefs.edit().putBoolean("looked", true).apply() }
}

/** Text in Arc grew. Offers the normal interface size to somebody who had raised it because the text was small. */
@Composable
internal fun TextSizeNoticeHost(homeReady: Boolean, open: MutableState<Boolean>) {
    if (LocalV2Appearance.current == null) return
    val context = LocalContext.current
    val preferences by rememberUpdatedState(LocalDeviceUiPreferences.current)
    LaunchedEffect(homeReady) {
        if (!homeReady) return@LaunchedEffect
        delay(NOTICE_DELAY_MS)
        val metrics = context.resources.displayMetrics
        val automatic = UiScaleResolver().automaticPercent(metrics.widthPixels / metrics.density, metrics.heightPixels / metrics.density)
        if (withContext(Dispatchers.IO) { TextSizeNoticeStore(context).firstLook() } && madeLarger(preferences, automatic)) open.value = true
    }
    val scope = rememberCoroutineScope()
    if (!open.value) return
    TextSizeNoticeDialog(
        onKeep = { open.value = false },
        onNormal = {
            open.value = false
            scope.launch { DeviceUiPreferenceStore.update(context) { it.atNormalSize() } }
        }
    )
}

@Composable
internal fun TextSizeNoticeDialog(onKeep: () -> Unit, onNormal: () -> Unit) {
    val first = remember { FocusRequester() }
    NuvioDialog(
        onDismiss = onKeep,
        title = stringResource(R.string.text_size_notice_title),
        subtitle = stringResource(R.string.text_size_notice_message, stringResource(R.string.ui_scale_title))
    ) {
        LaunchedEffect(Unit) { first.requestFocusAfterFrames() }
        PanelActionRow(label = stringResource(R.string.text_size_notice_keep), onClick = onKeep, focusRequester = first)
        PanelActionRow(label = stringResource(R.string.text_size_notice_normal), onClick = onNormal)
    }
}
