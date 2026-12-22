package com.nuvio.tv.core.player.thumbnail

/**
 * Seek grid stepping. Slots are spacingMs wide, each served by one keyframe (slotPtsMs, -1 when unknown) nearest the
 * slot centre.
 */
internal object SeekGrid {
    /** The adjacent grid point from [baseMs] in the direction of [deltaMs]. */
    fun gridPoint(baseMs: Long, deltaMs: Long, spacingMs: Long): Long {
        val raw = baseMs + deltaMs
        return if (deltaMs > 0) {
            val g = Math.floorDiv(raw, spacingMs) * spacingMs
            if (g > baseMs) g else g + spacingMs
        } else {
            val g = -Math.floorDiv(-raw, spacingMs) * spacingMs
            if (g < baseMs) g else g - spacingMs
        }
    }

    /**
     * [gridMs] moved on by whole slots until its slot's keyframe lies past both the base and the base slot's own
     * keyframe. Without this a back step from mid-slot lands on the same keyframe again. Unchanged when no slot
     * qualifies.
     */
    fun stepPastBase(gridMs: Long, baseMs: Long, forward: Boolean, spacingMs: Long, slotCount: Int,
                     slotPtsMs: (Int) -> Long): Long {
        if (slotCount <= 0) return gridMs
        fun slotOf(ms: Long) = (ms / spacingMs).toInt().coerceIn(0, slotCount - 1)
        val basePts = slotPtsMs(slotOf(baseMs))
        val bound = when {
            basePts < 0 -> baseMs
            forward -> maxOf(baseMs, basePts)
            else -> minOf(baseMs, basePts)
        }
        val first = slotOf(gridMs)
        var slot = first
        while (slot in 0 until slotCount) {
            val pts = slotPtsMs(slot)
            if (pts >= 0 && (if (forward) pts > bound else pts < bound)) {
                return if (slot == first) gridMs else slot.toLong() * spacingMs
            }
            slot += if (forward) 1 else -1
        }
        return gridMs
    }

    /**
     * The finest of [strides] (coarse first) whose sweep from slot 0 is stored, so a strip spaced by it has a picture
     * on every tile. A sweep may miss one slot in [MISSING_SLOTS_PER] (a keyframe that would not decode). With none
     * stored, the coarsest.
     */
    fun finestStoredStride(slotCount: Int, strides: List<Int>, stored: (Int) -> Boolean): Int? {
        if (slotCount <= 0 || strides.isEmpty()) return null
        for (stride in strides.asReversed()) {
            if (stride <= 0) continue
            val sweep = (slotCount - 1) / stride + 1
            val allowed = sweep / MISSING_SLOTS_PER
            var missing = 0
            var s = 0
            while (s < slotCount && missing <= allowed) {
                if (!stored(s)) missing++
                s += stride
            }
            if (missing <= allowed) return stride
        }
        return strides.first()
    }

    const val MISSING_SLOTS_PER = 30

    /**
     * Coverage-pass order: first the finest-stride slots around [anchorSlot] (the playback position), nearest first
     * and ahead before behind, then the whole title coarse to fine ([strides]). With [gridFirst] above 0 the sweeps
     * down to that stride come before the slots around the anchor: the generating screen's grid first, the fine
     * detail near the start once playback runs. Without the screen, [spread] above 0 puts the slots within
     * [nearSlots] of the anchor first, then the sweeps down to [spread] across the whole title, then the rest.
     */
    fun latticeOrder(
        slotCount: Int, strides: List<Int>, anchorSlot: Int, beforeSlots: Int, afterSlots: Int, gridFirst: Int = 0,
        spread: Int = 0, nearSlots: Int = 0,
    ): List<Int> {
        if (slotCount <= 0 || strides.isEmpty()) return emptyList()
        val fine = strides.last().coerceAtLeast(1)
        val seen = HashSet<Int>()
        val out = ArrayList<Int>()
        fun sweep(stride: Int) {
            var s = 0
            while (s < slotCount) {
                if (seen.add(s)) out += s
                s += stride
            }
        }
        val anchor = anchorSlot.coerceIn(0, slotCount - 1)
        val first = maxOf(0, anchor - beforeSlots)
        val last = minOf(slotCount - 1, anchor + afterSlots)
        val local = ArrayList<Int>()
        var sl = (first + fine - 1) / fine * fine
        while (sl <= last) {
            local += sl
            sl += fine
        }
        local.sortWith(compareBy<Int> { kotlin.math.abs(it - anchor) }.thenBy { if (it >= anchor) 0 else 1 })
        if (gridFirst > 0) {
            for (stride in strides) if (stride >= gridFirst) sweep(stride)
        } else if (spread > 0) {
            for (s in local) if (kotlin.math.abs(s - anchor) <= nearSlots && seen.add(s)) out += s
            for (stride in strides) if (stride >= spread) sweep(stride)
        }
        for (s in local) if (seen.add(s)) out += s
        for (stride in strides) sweep(stride)
        return out
    }

    /**
     * The sweep that spreads pictures across the whole title before the detail around the playhead: the finest of
     * [strides] (coarse first) that makes at most [SPREAD_PICTURES], the coarsest when none does.
     */
    fun spreadStride(slotCount: Int, strides: List<Int>): Int {
        if (slotCount <= 0) return 0
        val usable = strides.filter { it > 0 }
        return usable.lastOrNull { (slotCount - 1) / it + 1 <= SPREAD_PICTURES } ?: usable.firstOrNull() ?: 0
    }

    const val SPREAD_PICTURES = 48

    /** Slots either side of the playhead made before the spread: one minute at 10 s slots. */
    const val SPREAD_NEAR_SLOTS = 6

    /**
     * How far the big picture may look for a stored one: half the gap between the stored pictures while they are
     * sparse, at most [SPARSE_REACH_SLOTS], never less than [fallback]. The strip's small tiles keep exact pictures.
     */
    fun centreReach(fallback: Int, storedStride: Int?): Int =
        if (storedStride == null || storedStride <= 0) fallback
        else maxOf(fallback, minOf(SPARSE_REACH_SLOTS, storedStride / 2))

    /** 2.5 minutes at 10 s slots. */
    const val SPARSE_REACH_SLOTS = 15
}
