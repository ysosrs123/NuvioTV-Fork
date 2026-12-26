package com.nuvio.tv.ui.screens.ambient

import android.view.KeyEvent
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import com.nuvio.tv.ui.components.DIM_IN_MS
import com.nuvio.tv.ui.components.DIM_OUT_MS

val LocalAmbientIdleController = staticCompositionLocalOf<AmbientIdleController?> { null }

@Composable
fun AmbientDialogEffect(onDismiss: () -> Unit) {
    val controller = LocalAmbientIdleController.current ?: return
    val dismiss by rememberUpdatedState(onDismiss)
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window

    DisposableEffect(window, controller) {
        val original = window?.callback
        if (window != null && original != null) {
            window.callback = object : Window.Callback by original {
                override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                    if (controller.takesPopupKey(event.action, event.repeatCount)) return true
                    controller.onInteraction()
                    return original.dispatchKeyEvent(event)
                }

                override fun onWindowFocusChanged(hasFocus: Boolean) {
                    controller.setPopupFocused(window, hasFocus)
                    original.onWindowFocusChanged(hasFocus)
                }
            }
            if (window.decorView.hasWindowFocus()) controller.setPopupFocused(window, true)
        }
        onDispose {
            if (window != null && original != null) {
                window.callback = original
                controller.setPopupFocused(window, false)
            }
        }
    }

    LaunchedEffect(window, controller) {
        val popup = window?.decorView ?: return@LaunchedEffect
        controller.popupAlpha.collect { alpha ->
            popup.animate().alpha(alpha).setDuration(if (alpha < 1f) DIM_IN_MS else DIM_OUT_MS).start()
        }
    }

    LaunchedEffect(controller) {
        controller.isShowing.collect { showing -> if (showing) dismiss() }
    }
}
