package com.nuvio.tv.ui.screens.library

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec

private const val SAVED_VIEW_HEADER_ITEMS = 3

internal fun libraryPosterGridIndex(posterIndex: Int, listActionsShown: Boolean): Int =
    posterIndex + SAVED_VIEW_HEADER_ITEMS + if (listActionsShown) 1 else 0

@OptIn(ExperimentalFoundationApi::class)
internal fun snapWhilePlacing(base: BringIntoViewSpec, placing: () -> Boolean): BringIntoViewSpec =
    object : BringIntoViewSpec {
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override val scrollAnimationSpec: AnimationSpec<Float>
            get() = if (placing()) snap() else base.scrollAnimationSpec

        override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
            base.calculateScrollDistance(offset, size, containerSize)
    }
