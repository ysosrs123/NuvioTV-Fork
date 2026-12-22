package com.nuvio.tv.ui.v2.quality

/** Conservative, allocation-free frame observer. Thresholds are a safety gate,
 * not a device score: four busy windows must each contain >=20% JankStats misses.
 * A pending reduction is applied only after entering an idle utility destination.
 * A window counts only while route and pop-up state stay the same from start to end.
 * After a drop, four busy windows on the same route must show at least 20% fewer misses,
 * otherwise the earlier tier comes back on the next idle utility visit and no further
 * drops are made. */
class AutomaticQualityGovernor {
    private class Check(val route: String, val from: VisualQualityTier, val to: VisualQualityTier, val before: Int, val startedAt: Long) {
        var windows = 0
        var missPercentSum = 0
    }

    private var resumed = false
    private var eligible = false
    private var route: String? = null
    private var utility = false
    private var overlay = false
    private var tier = VisualQualityTier.PERFORMANCE
    private var warmUntil = Long.MAX_VALUE
    private var lastFrameAt = 0L
    private var windowStart = 0L
    private var frames = 0
    private var misses = 0
    private var badWindows = 0
    private var badMissPercentSum = 0
    private var pendingFrom: String? = null
    private var dropBefore = 0
    private var check: Check? = null
    private var pendingRestore: QualityRestore? = null
    private var restoreRoute: String? = null
    private var verdict: String? = null
    private var routeChangedAt = 0L
    private var lastInputAt = 0L
    private val heldKeys = mutableSetOf<Int>() // Input events only, never frame callbacks.

    /** True once a drop did not help on this build: no further drops are marked. */
    @Volatile var dropsHeld = false

    @Synchronized fun resume(now: Long) {
        resumed = true
        warmUntil = now + WarmupNanos
        heldKeys.clear()
        resetWindow(now)
    }

    @Synchronized fun pause(now: Long) {
        resumed = false
        pendingFrom = null
        heldKeys.clear()
        resetWindow(now)
    }

    @Synchronized fun input(now: Long, key: Int, down: Boolean) {
        lastInputAt = now
        if (down) heldKeys.add(key) else heldKeys.remove(key)
    }

    @Synchronized fun context(now: Long, allowed: Boolean, destination: String?, stableUtility: Boolean, currentTier: VisualQualityTier) {
        if (route != destination) {
            routeChangedAt = now
            resetWindow(now)
        }
        if (eligible != allowed || tier != currentTier) {
            resetWindow(now)
            if (!allowed || currentTier == VisualQualityTier.PERFORMANCE) pendingFrom = null
        }
        eligible = allowed
        route = destination
        utility = stableUtility
        tier = currentTier
    }

    /** A pop-up over the page: windows that see one are not compared with page windows. */
    @Synchronized fun overlay(now: Long, open: Boolean) {
        if (overlay != open) resetWindow(now)
        overlay = open
    }

    @Synchronized fun frame(now: Long, isJank: Boolean) {
        if (!resumed || !eligible || overlay || now < warmUntil) return
        val current = route ?: return
        val open = check
        if (open != null) {
            if (now - open.startedAt > CheckTimeoutNanos) {
                finishCheck(open, null, now)
                return
            }
            if (current != open.route || tier != open.to) return
        } else if (tier == VisualQualityTier.PERFORMANCE || pendingFrom != null || pendingRestore != null || dropsHeld) {
            return
        }
        if (lastFrameAt != 0L && now - lastFrameAt > GapToleranceNanos) resetWindow(now)
        lastFrameAt = now
        if (windowStart < warmUntil) windowStart = now
        if (now - windowStart >= WindowNanos) {
            // Idle or suspended gaps cannot count as continuous active work.
            val busy = now - windowStart <= WindowNanos + GapToleranceNanos && frames >= MinimumFrames
            val missPercent = if (frames > 0) misses * 100 / frames else 0
            windowStart = now
            frames = 0
            misses = 0
            if (open != null) {
                if (busy) {
                    open.windows++
                    open.missPercentSum += missPercent
                    if (open.windows >= CheckWindows) finishCheck(open, open.missPercentSum / open.windows, now)
                }
            } else if (busy && missPercent >= MissPercent) {
                badWindows++
                badMissPercentSum += missPercent
                if (badWindows >= ConsecutiveWindows) {
                    pendingFrom = current
                    dropBefore = badMissPercentSum / badWindows
                }
            } else {
                badWindows = 0
                badMissPercentSum = 0
            }
        }
        frames++
        if (isJank) misses++
    }

    @Synchronized fun takeReduction(now: Long): VisualQualityTier? {
        val origin = pendingFrom ?: return null
        if (!idleAway(origin, now)) return null
        pendingFrom = null
        resetWindow(now)
        val reduced = when (tier) {
            VisualQualityTier.MAXIMUM -> VisualQualityTier.ENHANCED
            VisualQualityTier.ENHANCED -> VisualQualityTier.PERFORMANCE
            VisualQualityTier.PERFORMANCE -> null
        } ?: return null
        check = Check(origin, tier, reduced, dropBefore, now)
        verdict = "drop ${tier.name}>${reduced.name} route=$origin before=$dropBefore"
        return reduced
    }

    /** The tier to put back after a drop that did not help, on the same idle rules as a drop. */
    @Synchronized fun takeRestore(now: Long): QualityRestore? {
        check?.let { if (now - it.startedAt > CheckTimeoutNanos) finishCheck(it, null, now) }
        val restore = pendingRestore ?: return null
        if (!idleAway(restoreRoute, now)) return null
        pendingRestore = null
        restoreRoute = null
        dropsHeld = true
        resetWindow(now)
        return restore
    }

    /** The newest drop or check result, once, for the log. */
    @Synchronized fun takeVerdict(): String? = verdict.also { verdict = null }

    private fun idleAway(origin: String?, now: Long): Boolean =
        resumed && eligible && utility && route != origin && heldKeys.isEmpty() &&
            now - routeChangedAt >= StableNanos && now - lastInputAt >= StableNanos

    private fun finishCheck(open: Check, after: Int?, now: Long) {
        check = null
        val kept = after == null || after * 5 <= open.before * 4
        if (!kept) {
            pendingRestore = QualityRestore(dropped = open.to, restored = open.from)
            restoreRoute = open.route
        }
        verdict = "check ${open.from.name}>${open.to.name} route=${open.route} before=${open.before} " +
            "after=${after ?: "none"} kept=$kept"
        resetWindow(now)
    }

    private fun resetWindow(now: Long) {
        lastFrameAt = 0L
        windowStart = now
        frames = 0
        misses = 0
        badWindows = 0
        badMissPercentSum = 0
    }

    companion object {
        const val WarmupNanos = 30_000_000_000L
        const val WindowNanos = 5_000_000_000L
        const val GapToleranceNanos = 500_000_000L
        const val StableNanos = 1_500_000_000L
        const val CheckTimeoutNanos = 600_000_000_000L
        const val MinimumFrames = 150
        const val MissPercent = 20
        const val ConsecutiveWindows = 4
        const val CheckWindows = 4
    }
}

/** [dropped] is the tier stored by the drop; [restored] is the one it replaced. */
data class QualityRestore(val dropped: VisualQualityTier, val restored: VisualQualityTier)
