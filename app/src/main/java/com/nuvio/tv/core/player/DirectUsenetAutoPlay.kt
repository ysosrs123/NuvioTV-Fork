package com.nuvio.tv.core.player

import kotlinx.serialization.Serializable

@Serializable
data class DirectUsenetAutoPlay(
    val immediate: Boolean = false,
    val approved: Boolean = false,
    val fallback: Boolean = false,
    val immediateOrder: List<String> = emptyList(),
    val approvedOrder: List<String> = emptyList(),
    val fallbackOrder: List<String> = emptyList()
)
