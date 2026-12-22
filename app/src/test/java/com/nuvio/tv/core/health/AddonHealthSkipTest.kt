package com.nuvio.tv.core.health

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AddonHealthSkipTest {

    private val minute = 60_000L

    private fun failures(count: Int, code: Int? = 504, startMs: Long = 1_000L): HealthRecord {
        var record = HealthRecord()
        repeat(count) { i ->
            record = AddonHealthModel.applySample(
                record,
                HealthSample(startMs + i, HealthOutcome.FAILURE, 12_600L, code)
            )
        }
        return record
    }

    private fun lastAt(record: HealthRecord) = record.samples.last().atMs

    @Test
    fun twoFailuresAreStillAsked() {
        val record = failures(2)
        assertNull(AddonHealthModel.speculativeSkip(record, lastAt(record) + 1L))
    }

    @Test
    fun threeFailuresSkipForTenMinutes() {
        val record = failures(3)
        val decision = AddonHealthModel.speculativeSkip(record, lastAt(record) + minute)
        assertNotNull(decision)
        assertEquals(3, decision!!.failures)
        assertEquals(9 * minute, decision.backoffLeftMs)
        assertEquals(504, decision.lastCode)
        assertEquals(12_600L, decision.lastMs)
    }

    @Test
    fun theSkipEndsWhenTheWindowRunsOut() {
        val record = failures(3)
        assertNotNull(AddonHealthModel.speculativeSkip(record, lastAt(record) + 10 * minute - 1L))
        assertNull(AddonHealthModel.speculativeSkip(record, lastAt(record) + 10 * minute))
    }

    @Test
    fun longerRunsOfFailuresBackOffLonger() {
        assertEquals(0L, AddonHealthModel.backoffFor(2))
        assertEquals(10 * minute, AddonHealthModel.backoffFor(5))
        assertEquals(30 * minute, AddonHealthModel.backoffFor(6))
        assertEquals(30 * minute, AddonHealthModel.backoffFor(9))
        assertEquals(60 * minute, AddonHealthModel.backoffFor(10))
        val six = failures(6)
        assertNotNull(AddonHealthModel.speculativeSkip(six, lastAt(six) + 29 * minute))
        assertNull(AddonHealthModel.speculativeSkip(six, lastAt(six) + 30 * minute))
        val ten = failures(10)
        assertNotNull(AddonHealthModel.speculativeSkip(ten, lastAt(ten) + 59 * minute))
    }

    @Test
    fun aSuccessOrAnEmptyAnswerEndsTheSkip() {
        val failing = failures(4)
        val now = lastAt(failing) + 1L
        val recovered = AddonHealthModel.applySample(failing, HealthSample(now, HealthOutcome.SUCCESS, 300L))
        assertNull(AddonHealthModel.speculativeSkip(recovered, now + 1L))
        val empty = AddonHealthModel.applySample(failing, HealthSample(now, HealthOutcome.EMPTY, 300L))
        assertNull(AddonHealthModel.speculativeSkip(empty, now + 1L))
    }

    @Test
    fun aClockSetBackNeverStretchesTheBackoff() {
        val record = failures(3, startMs = 100 * minute)
        val decision = AddonHealthModel.speculativeSkip(record, 0L)
        assertEquals(10 * minute, decision!!.backoffLeftMs)
    }

    @Test
    fun savedRecordsWithoutACodeStillRead() {
        val json = """{"addon:https://a.example":{"samples":[{"atMs":5,"outcome":"FAILURE","latencyMs":40}],""" +
            """"consecutiveFailures":3,"consecutiveSuccesses":0,"breakerOpenUntilMs":0}}"""
        val type = object : TypeToken<Map<String, HealthRecord>>() {}.type
        val records: Map<String, HealthRecord> = Gson().fromJson(json, type)
        val sample = records.getValue("addon:https://a.example").samples.single()
        assertNull(sample.code)
        assertEquals(HealthOutcome.FAILURE, sample.outcome)
        assertNotNull(AddonHealthModel.speculativeSkip(records.getValue("addon:https://a.example"), 10L))
    }
}
