package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity

/** For a row that changes the size of everything, itself included: the rows above it grow and push it off the page. */
@Composable
internal fun Modifier.staysInViewWhenScaled(): Modifier {
    val row = remember { BringIntoViewRequester() }
    val focused = remember { booleanArrayOf(false) }
    val density = LocalDensity.current
    val shown = remember { arrayOf(density) }
    LaunchedEffect(density) {
        if (shown[0] == density) return@LaunchedEffect
        shown[0] = density
        // The page has to stand in its new size first.
        repeat(2) { withFrameNanos { } }
        if (focused[0]) row.bringIntoView()
    }
    return bringIntoViewRequester(row).onFocusChanged { focused[0] = it.hasFocus }
}
