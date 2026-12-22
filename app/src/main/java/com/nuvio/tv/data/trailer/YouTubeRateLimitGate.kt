package com.nuvio.tv.data.trailer

/**
 * Stops YouTube extraction for a while once YouTube starts refusing requests (HTTP 429 or
 * the "confirm you're not a bot" check). Every request made while blocked keeps the block
 * going, so backing off is the only way out. A bot check gives one fixed pause of
 * [BOT_CHECK_COOLDOWN_MS]; other refusals double the pause each strike, up to
 * [MAX_COOLDOWN_MS]. A successful extraction resets it.
 */
internal class YouTubeRateLimitGate(
    private val now: () -> Long = System::currentTimeMillis
) {
    private var strikes = 0
    private var blockedUntil = 0L
    private var botCheck = false
    private var refusedVisitorId: String? = null

    @Synchronized
    fun isBlocked(): Boolean = now() < blockedUntil

    @Synchronized
    fun isBotCheck(): Boolean = botCheck && now() < blockedUntil

    @Synchronized
    fun remainingMs(): Long = (blockedUntil - now()).coerceAtLeast(0L)

    /** Starts (or extends) the pause and returns its length. */
    @Synchronized
    fun onRateLimited(): Long {
        strikes++
        botCheck = false
        val cooldown = (BASE_COOLDOWN_MS shl (strikes - 1).coerceAtMost(MAX_DOUBLINGS))
            .coerceAtMost(MAX_COOLDOWN_MS)
        blockedUntil = now() + cooldown
        return cooldown
    }

    /**
     * A bot check is about this device or address, so asking again sooner does not help: one fixed
     * pause. True when [visitorId] was already refused before the pause that just ended, so it may
     * have gone stale. Only one of several lookups refused together gets that answer.
     */
    @Synchronized
    fun onBotCheck(visitorId: String? = null): Boolean {
        val refusedAgain = now() >= blockedUntil && visitorId != null && visitorId == refusedVisitorId
        refusedVisitorId = visitorId
        botCheck = true
        blockedUntil = now() + BOT_CHECK_COOLDOWN_MS
        return refusedAgain
    }

    @Synchronized
    fun onSuccess() {
        strikes = 0
        botCheck = false
        refusedVisitorId = null
        blockedUntil = 0L
    }

    companion object {
        const val BASE_COOLDOWN_MS = 60_000L
        const val MAX_COOLDOWN_MS = 5 * 60_000L
        const val BOT_CHECK_COOLDOWN_MS = 10 * 60_000L
        private const val MAX_DOUBLINGS = 3
    }
}
