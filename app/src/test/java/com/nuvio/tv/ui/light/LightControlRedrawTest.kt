package com.nuvio.tv.ui.light

import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composer
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.mockk.mockk
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Counts what a highlight, a press and their zoom rebuild on the shared controls. The TV library's own rebuild on
 * every frame of the zoom; these may rebuild in one frame, and only where the text changes colour.
 */
@OptIn(InternalComposeTracingApi::class)
class LightControlRedrawTest {
    private class NodeApplier : AbstractApplier<Any?>(null) {
        override fun insertTopDown(index: Int, instance: Any?) {}
        override fun insertBottomUp(index: Int, instance: Any?) {}
        override fun remove(index: Int, count: Int) {}
        override fun move(from: Int, to: Int, count: Int) {}
        override fun onClear() {}
    }

    private var steps = 0

    @After fun tearDown() = Composer.setTracer(null)

    /** Frames that rebuilt anything, for the first draw, then a highlight, a press, a release and the highlight leaving. */
    private fun framesRebuilt(control: @Composable (MutableInteractionSource) -> Unit): List<Int> = runBlocking {
        Composer.setTracer(object : CompositionTracer {
            override fun isTraceInProgress() = true
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) { steps++ }
            override fun traceEventEnd() {}
        })
        val clock = BroadcastFrameClock()
        val source = MutableInteractionSource()
        val counts = mutableListOf<Int>()
        withContext(clock) {
            val recomposer = Recomposer(coroutineContext)
            val runner = launch { recomposer.runRecomposeAndApplyChanges() }
            val composition = Composition(NodeApplier(), recomposer)
            var time = 0L
            suspend fun settle() {
                var frames = 0
                repeat(40) {
                    val before = steps
                    Snapshot.sendApplyNotifications()
                    clock.sendFrame(time)
                    time += 16_000_000L
                    delay(1)
                    if (steps > before) frames++
                }
                counts += frames
            }
            composition.setContent {
                CompositionLocalProvider(
                    LocalDensity provides Density(2f),
                    LocalLayoutDirection provides LayoutDirection.Ltr,
                    LocalViewConfiguration provides mockk(relaxed = true)
                ) { control(source) }
            }
            settle()
            val focus = FocusInteraction.Focus()
            val press = PressInteraction.Press(Offset.Zero)
            for (step in listOf(focus, press, PressInteraction.Release(press), FocusInteraction.Unfocus(focus))) {
                source.emit(step)
                settle()
            }
            composition.dispose()
            recomposer.cancel()
            runner.cancel()
        }
        counts.drop(1)
    }

    @Test fun `a control whose text keeps its colour rebuilds nothing`() {
        val ink = Color.White
        assertEquals(listOf(0, 0, 0, 0), framesRebuilt { source ->
            Card(onClick = {}, interactionSource = source, colors = CardDefaults.colors(Color.Black, ink, Color.Red, ink, Color.Blue, ink)) {}
        })
        assertEquals(listOf(0, 0, 0, 0), framesRebuilt { source ->
            Surface(onClick = {}, interactionSource = source, colors = ClickableSurfaceDefaults.colors(Color.Black, ink, Color.Red, ink, Color.Blue, ink)) {}
        })
    }

    @Test fun `a text that changes colour rebuilds in one frame, not during the zoom`() {
        framesRebuilt { source -> Button(onClick = {}, interactionSource = source) {} }.forEach { assertTrue("$it frames", it <= 1) }
        framesRebuilt { source -> IconButton(onClick = {}, interactionSource = source) {} }.forEach { assertTrue("$it frames", it <= 1) }
    }
}
