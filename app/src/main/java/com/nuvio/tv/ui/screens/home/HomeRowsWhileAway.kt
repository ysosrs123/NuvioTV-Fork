package com.nuvio.tv.ui.screens.home

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Changes that arrive while Home is not in front (a film playing, another screen open) wait until it is back, and
 * any number of them count as one: the rows are read again once, when they can be seen.
 */
internal fun <T> Flow<T>.heldWhileHomeAway(homeInFront: Flow<Boolean>): Flow<T> = channelFlow {
    val latest = Channel<T>(Channel.CONFLATED)
    launch {
        collect { latest.send(it) }
        latest.close()
    }
    for (value in latest) {
        homeInFront.first { it }
        send(latest.tryReceive().getOrNull() ?: value)
    }
}
