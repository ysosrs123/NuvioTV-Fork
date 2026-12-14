package com.nuvio.tv.ui.screens.search

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object SearchLaunchQuery {
    private val _pending = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> = _pending.asStateFlow()

    fun offer(query: String?) {
        _pending.value = query?.trim()?.takeIf(String::isNotEmpty)
    }

    fun take(): String? {
        val query = _pending.value
        _pending.value = null
        return query
    }
}
