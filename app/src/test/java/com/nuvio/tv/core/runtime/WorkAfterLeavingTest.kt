package com.nuvio.tv.core.runtime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkAfterLeavingTest {
    @Test fun `leaving ends Arc only when it asks first and nothing goes on`() {
        val one = Any()
        val two = Any()
        assertTrue(WorkAfterLeaving.leavingEndsArc(true))
        assertFalse(WorkAfterLeaving.leavingEndsArc(false))
        WorkAfterLeaving.begins(one)
        WorkAfterLeaving.begins(one)
        WorkAfterLeaving.begins(two)
        assertFalse(WorkAfterLeaving.leavingEndsArc(true))
        WorkAfterLeaving.ends(one)
        assertFalse(WorkAfterLeaving.leavingEndsArc(true))
        WorkAfterLeaving.ends(two)
        WorkAfterLeaving.ends(two)
        assertTrue(WorkAfterLeaving.leavingEndsArc(true))
    }
}
