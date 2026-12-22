package com.nuvio.tv.ui.v2.scale

import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember

/** The outgoing player remains visible during NavHost's fade even after currentRoute changes. */
fun isPlayerUiVisible(currentRoute: String?, visibleRoutes: List<String?>): Boolean =
    currentRoute?.startsWith("player/") == true || visibleRoutes.any { it?.startsWith("player/") == true }

/**
 * [isPlayerUiVisible] read in composition: the player leaves the visible pages after the route has changed, and a read
 * inside a side effect would not run it again then. The caller recomposes only when the answer changes.
 */
@Composable
fun rememberPlayerUiVisible(navigation: Any, currentRoute: () -> String?, visibleRoutes: () -> List<String?>): Boolean {
    val visible by remember(navigation) { derivedStateOf { isPlayerUiVisible(currentRoute(), visibleRoutes()) } }
    return visible
}
