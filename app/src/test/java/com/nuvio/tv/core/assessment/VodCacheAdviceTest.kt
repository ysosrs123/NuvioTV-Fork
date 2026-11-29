package com.nuvio.tv.core.assessment

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VodCacheAdviceTest {

    @Test
    fun `a stream that played cleanly on a steady link does not need the cache`() {
        assertFalse(DeviceAssessmentEngine.vodCacheNeeded(rebufferCount = 0, stabilityCoV = null))
        assertFalse(DeviceAssessmentEngine.vodCacheNeeded(rebufferCount = 0, stabilityCoV = 0.1))
        assertFalse(DeviceAssessmentEngine.vodCacheNeeded(rebufferCount = 0, stabilityCoV = 0.25))
    }

    @Test
    fun `drop-outs or a wobbly link make the cache worth it`() {
        assertTrue(DeviceAssessmentEngine.vodCacheNeeded(rebufferCount = 1, stabilityCoV = null))
        assertTrue(DeviceAssessmentEngine.vodCacheNeeded(rebufferCount = 0, stabilityCoV = 0.4))
    }
}
