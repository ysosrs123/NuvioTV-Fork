package com.nuvio.tv.ui.screens.settings.streamchoice

import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import com.nuvio.tv.ui.util.onMenuKey

/** OK held down, as the system reports it. The release that ends the hold is swallowed so it doesn't click too. */
internal fun Modifier.onLongPressOk(onHold: () -> Unit): Modifier = composed {
    val held = remember { BooleanArray(1) }
    onMenuKey(onHold).onPreviewKeyEvent { event ->
        val ok = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
        when {
            !ok -> false
            event.type == KeyEventType.KeyDown && event.nativeKeyEvent.isLongPress -> {
                held[0] = true
                onHold()
                true
            }
            event.type == KeyEventType.KeyDown && held[0] -> true
            event.type == KeyEventType.KeyUp && held[0] -> {
                held[0] = false
                true
            }
            else -> false
        }
    }
}
