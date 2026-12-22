package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsRowSidePaddingTest {
    private val steps = listOf(16f, 24f, 32f, 48f)
    private val pill = 10_000f

    private fun padding(height: Float, corner: Float = pill) =
        settingsRowSidePadding(height = height, corner = corner, textInset = 12f, ring = 2f, steps = steps)

    @Test
    fun `one and two line pills keep the usual padding`() {
        assertEquals(16f, padding(62f))
        assertEquals(16f, padding(75f))
    }

    @Test
    fun `a five line pill moves its text clear of the rounded ends`() {
        val side = padding(107f)
        assertEquals(24f, side)
    }

    @Test
    fun `taller pills step further in`() {
        assertEquals(32f, padding(130f))
        assertEquals(48f, padding(400f))
    }

    @Test
    fun `small corners never need more than the usual padding`() {
        assertEquals(16f, padding(107f, corner = 12f))
        assertEquals(16f, padding(300f, corner = 24f))
    }

    @Test
    fun `corners beyond the text inset add only the ring`() {
        assertEquals(16f, settingsRowSidePadding(40f, 8f, 12f, 2f, steps))
    }

    private object Scope : MeasureScope {
        override val density = 1f
        override val fontScale = 1f
        override val layoutDirection = LayoutDirection.Ltr
    }

    /** Text of [area] square pixels, so it grows taller as its width shrinks. */
    private class Content(private val area: Int) : Measurable {
        val measured = mutableListOf<Constraints>()
        override val parentData: Any? = null
        override fun minIntrinsicWidth(height: Int) = 0
        override fun maxIntrinsicWidth(height: Int) = area
        override fun minIntrinsicHeight(width: Int) = (area + width - 1) / width
        override fun maxIntrinsicHeight(width: Int) = minIntrinsicHeight(width)
        override fun measure(constraints: Constraints): Placeable {
            measured += constraints
            return object : Placeable() {
                init {
                    measuredSize = IntSize(constraints.maxWidth, maxOf(constraints.minHeight, minIntrinsicHeight(constraints.maxWidth)))
                }
                override fun get(alignmentLine: AlignmentLine) = AlignmentLine.Unspecified
                override fun placeAt(position: IntOffset, zIndex: Float, layerBlock: (androidx.compose.ui.graphics.GraphicsLayerScope.() -> Unit)?) = Unit
            }
        }
    }

    private fun row(content: Content, corner: Int = 1000): MeasureResult = Scope.measureSettingsRow(
        content, Constraints(minWidth = 600, maxWidth = 600, minHeight = 62), RoundedCornerShape(corner.dp),
        vertical = 12.dp, sideSteps = listOf(16.dp, 24.dp, 32.dp, 48.dp), ring = 2.dp
    )

    @Test
    fun `a tall pill is measured once, already at its wider padding`() {
        val content = Content(area = 568 * 83)
        val result = row(content)
        assertEquals(listOf(600 - 2 * 24), content.measured.map { it.maxWidth })
        assertEquals(600, result.width)
        assertEquals(content.minIntrinsicHeight(552) + 24, result.height)
    }

    @Test
    fun `a short row keeps the usual padding and its minimum height`() {
        val content = Content(area = 568 * 20)
        val result = row(content)
        assertEquals(listOf(600 - 2 * 16), content.measured.map { it.maxWidth })
        assertEquals(62, result.height)
    }

    @Test
    fun `text that grows past a step at that step's own width moves on to the next`() {
        val content = Content(area = 552 * 97)
        row(content)
        val inner = content.measured.single()
        val side = (600 - inner.maxWidth) / 2f
        val height = content.minIntrinsicHeight(inner.maxWidth) + 24f
        assertEquals(side, padding(height))
    }

    @Test
    fun `a tall row with small corners keeps the usual padding`() {
        val content = Content(area = 568 * 200)
        row(content, corner = 12)
        assertEquals(listOf(600 - 2 * 16), content.measured.map { it.maxWidth })
    }
}
