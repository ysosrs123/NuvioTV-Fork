package com.nuvio.tv.ui.screens.addon

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.nuvio.tv.core.server.PhonePageServer
import com.nuvio.tv.ui.screens.ambient.LocalAmbientIdleController
import kotlinx.coroutines.delay

/**
 * Closes a phone page when Arc leaves the screen or no phone has used it for a while. Until then typing on the phone
 * counts as using the TV, so neither the screensaver nor Ambient closes it halfway.
 */
@Composable
internal fun PhonePageWatch(awaitingAnswer: Boolean, onClose: () -> Unit) {
    val close by rememberUpdatedState(onClose)
    val view = LocalView.current
    val ambient = LocalAmbientIdleController.current
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { close() }
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    LaunchedEffect(ambient) {
        PhonePageServer.activity.collect { ambient?.onInteraction() }
    }
    LaunchedEffect(awaitingAnswer) {
        if (awaitingAnswer) return@LaunchedEffect
        while (true) {
            val left = PhonePageServer.idleLeftMs()
            if (left <= 0) break
            delay(left)
        }
        close()
    }
}
