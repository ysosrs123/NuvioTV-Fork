package com.nuvio.tv.core.share

import okhttp3.Call

/**
 * Every request made for one transfer, the ones a fallback starts inside another included. It travels as the request's
 * tag, so that ending the transfer reaches them all. Once cancelled, it cancels whatever is added later.
 */
class ShareCalls {
    private val calls = LinkedHashSet<Call>()
    private var cancelled = false

    fun add(call: Call) {
        val late = synchronized(this) { calls += call; cancelled }
        if (late) call.cancel()
    }

    fun cancel() {
        synchronized(this) { cancelled = true; calls.toList() }.forEach { it.cancel() }
    }
}
