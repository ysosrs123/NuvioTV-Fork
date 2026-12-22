package com.nuvio.tv.ui.screens.account

import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SyncOverviewMemory @Inject constructor() {
    private val overviews = ConcurrentHashMap<String, SyncOverview>()

    fun get(userId: String?): SyncOverview? = userId?.let { overviews[it] }

    fun put(userId: String, overview: SyncOverview) {
        overviews[userId] = overview
    }

    fun clear() {
        overviews.clear()
    }
}
