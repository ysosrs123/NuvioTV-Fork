package com.nuvio.tv.ui.components

import android.content.Context
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicLong

/**
 * Short messages in Arc's own notice pill instead of Android toasts, so they follow the chosen interface and style.
 * Same call shape as Toast. With no notice host on screen (Arc in the background) it falls back to a toast.
 */
object ArcNotice {
    data class Notice(val id: Long, val text: String, val long: Boolean)

    const val SHORT_MS = 2000L
    const val LONG_MS = 3500L

    private val shown = MutableStateFlow<Notice?>(null)
    val current: StateFlow<Notice?> = shown
    private val ids = AtomicLong()

    /** Hosts on screen, oldest first: the main window's, then one per open pop-up window. Only the newest draws, so a notice sits above every pop-up. */
    internal val hosts = androidx.compose.runtime.mutableStateListOf<Any>()

    fun makeText(context: Context, text: CharSequence, duration: Int) =
        Pending(context.applicationContext, text.toString(), duration == Toast.LENGTH_LONG)

    fun makeText(context: Context, @StringRes text: Int, duration: Int) = makeText(context, context.getString(text), duration)

    class Pending internal constructor(private val context: Context, private val text: String, private val long: Boolean) {
        fun show() {
            if (hosts.isNotEmpty()) post(text, long)
            else Toast.makeText(context, text, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
        }
    }

    /** A newer message replaces the one on screen at once (toasts would queue instead). */
    internal fun post(text: String, long: Boolean): Notice = Notice(ids.incrementAndGet(), text, long).also { shown.value = it }

    internal fun dismiss(id: Long) {
        shown.compareAndSet(shown.value?.takeIf { it.id == id }, null)
    }

    internal fun durationMs(notice: Notice) = if (notice.long) LONG_MS else SHORT_MS
}

/**
 * Shows [ArcNotice] messages near the bottom of the screen. Mounted once in the activity and once inside every pop-up window;
 * only the newest host that is on screen draws, so the notice is never hidden behind a pop-up. Nothing is drawn while idle.
 */
@Composable
fun ArcNoticeHost() {
    val token = remember { Any() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> if (token !in ArcNotice.hosts) ArcNotice.hosts.add(token)
                Lifecycle.Event.ON_STOP -> ArcNotice.hosts.remove(token)
                else -> Unit
            }
        }
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) ArcNotice.hosts.add(token)
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            ArcNotice.hosts.remove(token)
        }
    }
    if (ArcNotice.hosts.lastOrNull() !== token) return
    val notice by ArcNotice.current.collectAsState()
    var onScreen by remember { mutableStateOf<ArcNotice.Notice?>(null) }
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(notice) {
        val next = notice ?: return@LaunchedEffect
        onScreen = next
        alpha.animateTo(1f, tween(150))
        delay(ArcNotice.durationMs(next))
        alpha.animateTo(0f, tween(150))
        ArcNotice.dismiss(next.id)
        onScreen = null
    }
    val text = onScreen?.text ?: return
    // The popup is its own window: keep Arc's UI scale and font, and draw the pill as solid smoked glass (no cross-window blur).
    val density = LocalDensity.current
    Popup(alignment = Alignment.BottomCenter, properties = PopupProperties(focusable = false)) {
        CompositionLocalProvider(
            LocalDensity provides density,
            com.nuvio.tv.ui.v2.components.LocalGlassBackdrop provides null
        ) {
            NuvioNoticePill(
                text = text,
                maxLines = 3,
                solid = true,
                modifier = Modifier
                    .padding(bottom = NuvioTheme.spacing.xxxl)
                    .graphicsLayer { this.alpha = alpha.value }
            )
        }
    }
}
