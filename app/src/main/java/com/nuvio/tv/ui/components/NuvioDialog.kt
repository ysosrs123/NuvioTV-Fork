package com.nuvio.tv.ui.components

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalWindowInfo
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.components.nuvioGlass
import com.nuvio.tv.ui.v2.components.GlassRole
import com.nuvio.tv.ui.util.contentTextDirection

import android.os.SystemClock
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.ui.screens.ambient.AmbientDialogEffect
import com.nuvio.tv.ui.v2.components.arcSurface
import com.nuvio.tv.ui.v2.components.SurfaceKind

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun NuvioDialog(
    onDismiss: () -> Unit,
    title: String,
    subtitle: String? = null,
    width: Dp = 520.dp,
    titleTextAlign: TextAlign = TextAlign.Start,
    suppressFirstKeyUp: Boolean = true,
    usePlatformDefaultWidth: Boolean = true,
    containerBrush: Brush? = null,
    containerBorderColor: Color? = null,
    containerBorderWidth: Dp = NuvioTheme.spacing.hairline,
    containerCornerRadius: Dp = NuvioTheme.radii.xxl,
    contentPadding: Dp = NuvioTheme.spacing.xl,
    contentSpacing: Dp = NuvioTheme.spacing.lg,
    backgroundContent: @Composable BoxScope.() -> Unit = {},
    /** V2 only: a near solid surface when the box draws no blur, so the page behind never shows through the text. */
    solidWithoutBlur: Boolean = true,
    /** Another pop-up is open on top of this one: show this one soft until it closes. */
    covered: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    var isReady by remember { mutableStateOf(!suppressFirstKeyUp) }
    val dialogDensity = LocalDensity.current
    val v2 = LocalV2Appearance.current != null
    val resources = LocalResources.current
    val dialogWindowHeightPx = if (v2) {
        LocalWindowInfo.current.containerSize.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
    } else resources.displayMetrics.heightPixels
    val maxDialogHeight = (with(dialogDensity) { dialogWindowHeightPx.toDp() } - NuvioTheme.spacing.xxxl).coerceAtLeast(320.dp)
    val containerShape = RoundedCornerShape(containerCornerRadius)

    val pageCover = com.nuvio.tv.ui.v2.components.LocalPopupGlassBackdrop.current
    DisposableEffect(pageCover) {
        pageCover?.cover()
        onDispose { pageCover?.uncover() }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = usePlatformDefaultWidth && !v2)
    ) {
        AmbientDialogEffect(onDismiss)
        if (pageCover != null) androidx.compose.runtime.LaunchedEffect(Unit) {
            androidx.compose.runtime.withFrameNanos { }
            pageCover.pageStill.panelShown()
            com.nuvio.tv.ui.v2.components.LiquidLens.trace { "dialog first frame" }
        }
        // Dialog creates a new Android window and resets LocalDensity. Keep V2 geometry
        // consistent with the activity; Original retains its existing dialog behavior.
        CompositionLocalProvider(
            LocalDensity provides if (v2) dialogDensity else LocalDensity.current,
            com.nuvio.tv.ui.v2.components.LocalPageRimStill provides null,
            com.nuvio.tv.ui.v2.components.LocalGlassBackdrop provides
                (com.nuvio.tv.ui.v2.components.LocalPopupGlassBackdrop.current?.state
                    ?: com.nuvio.tv.ui.v2.components.LocalGlassBackdrop.current)
        ) {
            // Built in the dialog's own window, so the glass knows it sits above the page and may take the lens.
            val solid = solidWithoutBlur && !com.nuvio.tv.ui.v2.quality.LocalGlassTokens.current.liveBlur
            val backgroundModifier = if (v2) {
                Modifier.nuvioGlass(GlassRole.MODAL, shape = containerShape, neutralBackdrop = solid)
            } else if (containerBrush == null) {
                Modifier.arcSurface(SurfaceKind.POPUP, containerShape, NuvioTheme.colors.BackgroundElevated.copy(alpha = 0.97f))
            } else {
                Modifier.background(containerBrush, containerShape)
            }
            val longText = rememberScrollState()
            val focusManager = LocalFocusManager.current
            val textStep = with(LocalDensity.current) { 72.dp.toPx() }
            Box(
                modifier = Modifier
                    .width(width)
                    .heightIn(max = maxDialogHeight)
                    .clip(containerShape)
                    .then(backgroundModifier)
                    .then(
                        if (containerBorderColor != null) {
                            Modifier.border(containerBorderWidth, containerBorderColor, containerShape)
                        } else {
                            Modifier
                        }
                    )
                    .onPreviewKeyEvent { event ->
                        val native = event.nativeKeyEvent
                        if (isSelectKey(native.keyCode) || native.keyCode == AndroidKeyEvent.KEYCODE_MENU) {
                            if (native.action == AndroidKeyEvent.ACTION_DOWN && native.repeatCount == 0) {
                                isReady = true
                            }
                            if (!isReady) {
                                return@onPreviewKeyEvent true
                            }
                        }
                        false
                    }
                    .onKeyEvent { scrollDialogText(it, longText, textStep, focusManager) }
            ) {
                backgroundContent()
                DialogBody(
                    spacing = contentSpacing,
                    modifier = Modifier
                        .softWhenCovered(covered)
                        .fillMaxWidth()
                        .padding(contentPadding)
                ) {
                    if (title.isNotBlank()) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleLarge.copy(textDirection = title.contentTextDirection()),
                            color = NuvioTheme.colors.TextPrimary,
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = titleTextAlign,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (subtitle != null) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodyMedium.copy(textDirection = subtitle.contentTextDirection()),
                            color = NuvioTheme.colors.TextSecondary,
                            modifier = Modifier.dialogLongText().softTextEdges(longText).verticalScroll(longText)
                        )
                    }

                    content()
                }
            }
            // A notice raised while this pop-up is open shows above it, not behind it.
            ArcNoticeHost()
        }
    }
}

private fun isSelectKey(keyCode: Int): Boolean {
    return keyCode == AndroidKeyEvent.KEYCODE_DPAD_CENTER ||
        keyCode == AndroidKeyEvent.KEYCODE_ENTER ||
        keyCode == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER
}
