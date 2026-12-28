package com.nuvio.tv.ui.screens.settings

import android.content.Context
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import com.nuvio.tv.R
import com.nuvio.tv.core.streamrules.DeviceFactsSource
import com.nuvio.tv.core.synctest.SyncTest
import com.nuvio.tv.core.synctest.SyncTestClip
import com.nuvio.tv.core.synctest.SyncTestStep
import com.nuvio.tv.data.local.AudioDelayRouteDataStore
import com.nuvio.tv.ui.components.ArcNotice
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.screens.player.AudioDelayFormatClass
import com.nuvio.tv.ui.screens.player.AudioOutputRouteDetector
import com.nuvio.tv.ui.screens.player.audioDelayClassKey
import com.nuvio.tv.ui.screens.player.resolveStoredAudioDelayMs
import com.nuvio.tv.ui.screens.player.sharedBitstreamKey
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DecimalFormatSymbols
import java.util.Locale
import javax.inject.Inject

/** One line of the list: the clip that tests it and the time kept for it on this output. */
internal data class SyncTestChoice(val clip: SyncTestClip, val savedMs: Int)

@HiltViewModel
class SyncTestViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val delays: AudioDelayRouteDataStore,
    private val device: DeviceFactsSource
) : ViewModel() {
    private val _choices = MutableStateFlow<List<SyncTestChoice>>(emptyList())
    internal val choices: StateFlow<List<SyncTestChoice>> = _choices

    fun load() {
        viewModelScope.launch {
            val route = withContext(Dispatchers.IO) { AudioOutputRouteDetector.detect(context) }
            val facts = device.facts.value
            val sent = when {
                route?.isBluetooth == true -> emptySet()
                else -> facts?.passthrough
            }
            _choices.value = SyncTestClip.offered(sent).map { clip ->
                SyncTestChoice(clip, route?.key?.let { savedMs(it, clip.kind) } ?: 0)
            }
        }
    }

    private suspend fun savedMs(routeKey: String, kind: AudioDelayFormatClass): Int = resolveStoredAudioDelayMs(
        classMs = delays.loadDelayMs(audioDelayClassKey(routeKey, kind)),
        sharedMs = sharedBitstreamKey(routeKey, kind)?.let { delays.loadDelayMs(it) },
        routeMs = delays.loadDelayMs(routeKey)
    )
}

internal fun syncTestKindTitle(kind: AudioDelayFormatClass): Int = when (kind) {
    AudioDelayFormatClass.DOLBY_DIGITAL -> R.string.sync_test_kind_dolby
    AudioDelayFormatClass.HD -> R.string.sync_test_kind_hd
    AudioDelayFormatClass.PCM -> R.string.sync_test_kind_decoded
}

private fun syncTestKindDetail(kind: AudioDelayFormatClass): Int? = when (kind) {
    AudioDelayFormatClass.DOLBY_DIGITAL -> R.string.sync_test_kind_dolby_sub
    AudioDelayFormatClass.HD -> null
    AudioDelayFormatClass.PCM -> R.string.sync_test_kind_decoded_sub
}

/** Seconds without a sign, with a comma where the language writes one. */
internal fun syncTestSeconds(ms: Int, locale: Locale): String {
    val plain = String.format(Locale.US, "%.3f", kotlin.math.abs(ms) / 1000.0)
    return if (DecimalFormatSymbols.getInstance(locale).decimalSeparator == ',') plain.replace('.', ',') else plain
}

/** Shows the list over the settings page and opens the player for the chosen kind. */
@Composable
fun SyncTestHost(navController: NavController) {
    val step by SyncTest.step.collectAsState()
    val choosing = step as? SyncTestStep.Choosing ?: return
    val context = LocalContext.current
    val model: SyncTestViewModel = hiltViewModel()
    val choices by model.choices.collectAsState()
    val scope = rememberCoroutineScope()
    val failed = stringResource(R.string.sync_test_failed)
    val title = stringResource(R.string.sync_test_title)
    LaunchedEffect(choosing) { model.load() }
    LaunchedEffect(Unit) { SyncTest.deleteClips(context) }
    if (choices.isEmpty()) return

    val locale = context.resources.configuration.locales[0]
    SettingsSingleChoiceDialog(
        title = title,
        subtitle = stringResource(R.string.sync_test_choose),
        options = choices.map { choice ->
            SettingsPickerOption<AudioDelayFormatClass?>(
                value = choice.clip.kind,
                title = stringResource(syncTestKindTitle(choice.clip.kind)),
                description = syncTestKindDetail(choice.clip.kind)?.let { stringResource(it) },
                trailing = when {
                    choice.savedMs == 0 -> stringResource(R.string.sync_test_unchanged)
                    choice.savedMs > 0 -> stringResource(R.string.sync_test_later, syncTestSeconds(choice.savedMs, locale))
                    else -> stringResource(R.string.sync_test_earlier, syncTestSeconds(choice.savedMs, locale))
                }
            )
        },
        selectedValue = null,
        focusedValue = choosing.last,
        onOptionSelected = { kind ->
            val clip = choices.firstOrNull { it.clip.kind == kind }?.clip ?: return@SettingsSingleChoiceDialog
            scope.launch {
                try {
                    val file = SyncTest.unpack(context, clip)
                    SyncTest.start(clip)
                    navController.navigate(
                        Screen.Player.createRoute(
                            streamUrl = "file://${file.absolutePath}",
                            title = title,
                            filename = file.name,
                            startFromBeginning = true
                        )
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.w("SyncTest", "The clip could not be opened: ${error.message}")
                    ArcNotice.makeText(context, failed, Toast.LENGTH_SHORT).show()
                }
            }
        },
        onDismiss = SyncTest::close,
        width = 560.dp,
        maxHeight = 420.dp,
        footer = {
            SettingsDialogActionRow {
                SettingsDialogActionButton(text = stringResource(R.string.action_close), onClick = SyncTest::close)
            }
        }
    )
}
