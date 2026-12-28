package com.nuvio.tv.ui.screens.player

import android.app.Activity
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.synctest.SyncTest
import com.nuvio.tv.core.synctest.SyncTestClip
import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.ui.components.ArcNotice
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionButton
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionRow
import com.nuvio.tv.ui.screens.settings.syncTestKindTitle
import com.nuvio.tv.ui.screens.settings.syncTestSeconds
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.components.PlayerPanelContent
import com.nuvio.tv.ui.v2.components.SurfaceKind
import com.nuvio.tv.ui.v2.components.arcSurface
import com.nuvio.tv.ui.v2.components.playerPanelGrey
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The clip's own background, so its edge doesn't show when the picture is made smaller. */
private val ClipBackground = Color(0xFF0A0B0D)

/** How far down the clip its dial reaches, as a share of the picture's height. */
private const val DIAL_BOTTOM = 0.571f

private const val PAUSE_WITHOUT_KEYS_MS = 180_000L

private fun arcInFront(activity: Activity?): Boolean =
    (activity as? LifecycleOwner)?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == true

/** The share of the full picture that keeps the dial above the panel. */
internal fun syncTestPictureShare(screenPx: Float, panelPx: Float, gapPx: Float): Float =
    ((screenPx - panelPx - gapPx) / (screenPx * DIAL_BOTTOM)).coerceIn(0.4f, 1f)

/** Held keys go on in the same small steps; the value stays inside what the player takes. */
internal fun syncTestStep(currentMs: Int, later: Boolean): Int =
    (currentMs + if (later) AUDIO_DELAY_STEP_MS else -AUDIO_DELAY_STEP_MS).coerceIn(AUDIO_DELAY_MIN_MS, AUDIO_DELAY_MAX_MS)

/**
 * The sync test: a clip in the film player, sent out as a film's sound is, with the audio delay under it. What is
 * tried is heard at once and kept only by Done.
 */
@Composable
internal fun SyncTestScreen(viewModel: PlayerViewModel, clip: SyncTestClip, onFinished: () -> Unit) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val latestOnFinished by rememberUpdatedState(onFinished)
    val left = remember { booleanArrayOf(false) }
    val leave: () -> Unit = {
        if (!left[0]) {
            left[0] = true
            viewModel.stopAndReleaseAfterReturn()
            latestOnFinished()
        }
    }
    val latestLeave by rememberUpdatedState(leave)
    val heardKind = uiState.audioDelayClass
    var keys by remember { mutableIntStateOf(0) }
    val later = remember { FocusRequester() }
    val earlier = remember { FocusRequester() }
    val done = remember { FocusRequester() }

    LaunchedEffect(activity) {
        viewModel.attachHostActivity(activity)
        viewModel.startInitialPlaybackIfNeeded()
    }
    DisposableEffect(activity) { onDispose { viewModel.attachHostActivity(null) } }
    DisposableEffect(Unit) {
        onDispose {
            if (!left[0]) {
                left[0] = true
                viewModel.stopAndRelease()
                SyncTest.left()
            }
        }
    }
    PlayerDisplayModeExitEffect(activity, uiState.frameRateMatchingMode)

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> viewModel.pauseForLifecycle()
                Lifecycle.Event.ON_RESUME -> viewModel.resumeForLifecycle()
                // With Arc still in front, another page took this one's place: leaving now would close that page.
                Lifecycle.Event.ON_STOP -> if (!arcInFront(activity)) latestLeave()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val failed = stringResource(R.string.sync_test_failed)
    LaunchedEffect(uiState.error) {
        if (uiState.error == null) return@LaunchedEffect
        ArcNotice.makeText(context, failed, Toast.LENGTH_SHORT).show()
        latestLeave()
    }
    LaunchedEffect(keys) {
        if (keys > 0) viewModel.onEvent(PlayerEvent.OnSetPlaybackPaused(paused = false))
        delay(PAUSE_WITHOUT_KEYS_MS)
        viewModel.onEvent(PlayerEvent.OnSetPlaybackPaused(paused = true))
    }
    // The other player ends the clip instead of starting it over by itself.
    LaunchedEffect(uiState.playbackEnded) {
        if (!uiState.playbackEnded) return@LaunchedEffect
        viewModel.onEvent(PlayerEvent.OnSeekTo(0L))
        viewModel.onEvent(PlayerEvent.OnSetPlaybackPaused(paused = false))
    }
    LaunchedEffect(Unit) { runCatching { later.requestFocus() } }
    BackHandler { leave() }

    fun shift(toLater: Boolean) {
        if (heardKind == null) return
        viewModel.controller.tryAudioDelay(syncTestStep(uiState.audioDelayMs, toLater))
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(ClipBackground)
            .onPreviewKeyEvent {
                if (it.nativeKeyEvent.action == KeyEvent.ACTION_DOWN && it.nativeKeyEvent.repeatCount == 0) keys++
                false
            }
    ) {
        val density = LocalDensity.current
        var panelPx by remember { mutableIntStateOf(0) }
        if (panelPx > 0) {
            val share = with(density) { syncTestPictureShare(maxHeight.toPx(), panelPx.toFloat(), 36.dp.toPx()) }
            SyncTestPicture(
                viewModel, uiState,
                Modifier.align(Alignment.TopCenter).fillMaxWidth(share).aspectRatio(16f / 9f)
            )
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(24.dp)
                .widthIn(max = 600.dp)
                .fillMaxWidth()
                .onSizeChanged { panelPx = it.height }
                .arcSurface(SurfaceKind.PLAYER_PANEL, RoundedCornerShape(NuvioTheme.radii.xxl), Color.Black.copy(alpha = 0.85f))
                .padding(horizontal = 24.dp, vertical = NuvioTheme.spacing.lg),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
        ) {
            PlayerPanelContent {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    PanelNote(stringResource(syncTestKindTitle(heardKind ?: clip.kind)))
                    PanelNote(stringResource(R.string.sync_test_this_device))
                }
                val direction = LocalLayoutDirection.current
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onPreviewKeyEvent { event ->
                                val native = event.nativeKeyEvent
                                val right = native.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                                if (!right && native.keyCode != KeyEvent.KEYCODE_DPAD_LEFT) return@onPreviewKeyEvent false
                                if (native.action == KeyEvent.ACTION_DOWN) {
                                    runCatching { (if (right) later else earlier).requestFocus() }
                                    shift(right)
                                }
                                true
                            },
                        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SettingsDialogActionButton(
                            text = "\u2212",
                            onClick = { shift(false) },
                            modifier = Modifier.focusRequester(earlier).focusProperties { down = done }
                        )
                        CompositionLocalProvider(LocalLayoutDirection provides direction) {
                            val ms = uiState.audioDelayMs
                            val seconds = syncTestSeconds(ms, context.resources.configuration.locales[0])
                            Text(
                                text = when {
                                    ms == 0 -> stringResource(R.string.sync_test_sound_unchanged)
                                    ms > 0 -> stringResource(R.string.sync_test_sound_later, seconds)
                                    else -> stringResource(R.string.sync_test_sound_earlier, seconds)
                                },
                                style = MaterialTheme.typography.titleLarge,
                                color = NuvioTheme.colors.TextPrimary,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        SettingsDialogActionButton(
                            text = "+",
                            onClick = { shift(true) },
                            modifier = Modifier.focusRequester(later).focusProperties { down = done }
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.sync_test_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = playerPanelGrey(NuvioTheme.colors.TextSecondary),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                SettingsDialogActionRow {
                    SettingsDialogActionButton(
                        text = stringResource(R.string.sync_test_reset),
                        onClick = { if (heardKind != null) viewModel.controller.tryAudioDelay(0) },
                        modifier = Modifier.focusProperties { up = later }
                    )
                    SettingsDialogActionButton(
                        text = stringResource(R.string.sync_generate_done),
                        onClick = {
                            scope.launch {
                                viewModel.controller.keepTriedAudioDelay()
                                leave()
                            }
                        },
                        primary = true,
                        modifier = Modifier.focusRequester(done).focusProperties { up = later }
                    )
                }
            }
        }
    }
}

@Composable
private fun PanelNote(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = playerPanelGrey(NuvioTheme.colors.TextSecondary),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun SyncTestPicture(viewModel: PlayerViewModel, uiState: PlayerUiState, modifier: Modifier) {
    Box(modifier) {
        if (uiState.internalPlayerEngine == InternalPlayerEngine.MVP_PLAYER) {
            MpvPlayerSurface(
                viewModel = viewModel,
                isPlaying = uiState.isPlaying,
                isBuffering = uiState.isBuffering,
                aspectMode = uiState.aspectMode,
                subtitleStyle = uiState.effectiveSubtitleStyle,
                subtitleLiftPx = 0f,
                subtitleTrackKey = null,
                fillsScreen = false,
                onSubtitleTextMetricsChanged = {},
                modifier = Modifier.fillMaxSize()
            )
            return@Box
        }
        val epoch = viewModel.controller.pictureHostEpoch.value
        val player = viewModel.exoPlayer ?: return@Box
        key(player, epoch) {
            ExoPlayerSurface(
                player = player,
                controller = viewModel.controller,
                isPlaying = uiState.isPlaying,
                isBuffering = uiState.isBuffering,
                aspectMode = uiState.aspectMode,
                tunnelingEnabled = uiState.tunnelingEnabled,
                tunneledSurfaceFill = uiState.tunneledSurfaceFill,
                useLibass = false,
                libassRenderMode = uiState.libassRenderMode,
                libassOverlayHidden = true,
                letterboxMaskEnabled = false,
                subtitleStyle = uiState.effectiveSubtitleStyle,
                dimAssOnHdr = false,
                subtitleLiftPx = 0f,
                fillsScreen = false,
                onBindSubtitleView = viewModel::bindExoSubtitleView,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
