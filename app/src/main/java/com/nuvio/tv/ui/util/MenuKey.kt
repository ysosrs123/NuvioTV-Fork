package com.nuvio.tv.ui.util

import android.view.KeyEvent
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent

/** The remote's Menu key opens the same menu as holding OK. */
fun Modifier.onMenuKey(onMenu: (() -> Unit)?): Modifier =
    if (onMenu == null) this else onPreviewKeyEvent { event ->
        val native = event.nativeKeyEvent
        if (native.keyCode != KeyEvent.KEYCODE_MENU) return@onPreviewKeyEvent false
        if (native.action == KeyEvent.ACTION_DOWN && native.repeatCount == 0) onMenu()
        true
    }
