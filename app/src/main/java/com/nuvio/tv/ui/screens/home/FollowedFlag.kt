package com.nuvio.tv.ui.screens.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot

/**
 * Follows [read] in a flag of its own. A derived state that changes while the page is being built stays in Compose's
 * list of handled changes after the page has gone, and keeps the page and its pictures with it.
 */
@Composable
internal fun rememberFollowedFlag(read: () -> Boolean): State<Boolean> {
    val latest = rememberUpdatedState(read)
    val flag = remember { mutableStateOf(Snapshot.withoutReadObservation { read() }) }
    LaunchedEffect(flag) { snapshotFlow { latest.value() }.collect { flag.value = it } }
    return flag
}
