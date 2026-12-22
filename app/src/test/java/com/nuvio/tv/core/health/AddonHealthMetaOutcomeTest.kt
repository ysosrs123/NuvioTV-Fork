package com.nuvio.tv.core.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AddonHealthMetaOutcomeTest {

    @Test
    fun metaFoundIsSuccess() {
        assertEquals(HealthOutcome.SUCCESS, AddonHealthModel.metaOutcome(200, hasMeta = true))
    }

    @Test
    fun notFoundIsEmpty() {
        assertEquals(HealthOutcome.EMPTY, AddonHealthModel.metaOutcome(404, hasMeta = false))
    }

    @Test
    fun okWithoutMetaIsEmpty() {
        assertEquals(HealthOutcome.EMPTY, AddonHealthModel.metaOutcome(200, hasMeta = false))
    }

    @Test
    fun serverErrorsStayFailures() {
        listOf(500, 502, 503, 504, 429, 403, 401, 400).forEach { code ->
            assertEquals("HTTP $code", HealthOutcome.FAILURE, AddonHealthModel.metaOutcome(code, hasMeta = false))
        }
    }

    @Test
    fun noAnswerIsFailure() {
        assertEquals(HealthOutcome.FAILURE, AddonHealthModel.metaOutcome(null, hasMeta = false))
    }

    @Test
    fun repeatedNotFoundNeverTurnsAnAddonDown() {
        var record = HealthRecord()
        repeat(5) { i ->
            record = AddonHealthModel.applySample(
                record,
                HealthSample(1_000L + i, AddonHealthModel.metaOutcome(404, hasMeta = false), 300L)
            )
        }
        assertEquals(0, record.consecutiveFailures)
        assertEquals(0L, record.breakerOpenUntilMs)
        assertNotEquals(AddonHealthLevel.DOWN, AddonHealthModel.deriveLevel(record, 2_000L))
    }

    @Test
    fun twoTimeoutsStillTurnAnAddonDown() {
        var record = HealthRecord()
        repeat(2) { i ->
            record = AddonHealthModel.applySample(
                record,
                HealthSample(1_000L + i, AddonHealthModel.metaOutcome(null, hasMeta = false), 20_000L)
            )
        }
        assertEquals(AddonHealthLevel.DOWN, AddonHealthModel.deriveLevel(record, 2_000L))
    }

    private fun openBreaker(): HealthRecord {
        var record = HealthRecord()
        repeat(2) { i ->
            record = AddonHealthModel.applySample(record, HealthSample(1_000L + i, HealthOutcome.FAILURE, 20_000L))
        }
        assertEquals(1_001L + AddonHealthModel.COOLDOWN_MS, record.breakerOpenUntilMs)
        return record
    }

    @Test
    fun failuresAfterTheCooldownReopenTheBreaker() {
        val afterCooldown = 1_001L + AddonHealthModel.COOLDOWN_MS + 10L
        val record = AddonHealthModel.applySample(
            openBreaker(),
            HealthSample(afterCooldown, HealthOutcome.FAILURE, 20_000L)
        )
        assertEquals(afterCooldown + AddonHealthModel.COOLDOWN_MS, record.breakerOpenUntilMs)
        assertEquals(AddonHealthLevel.DOWN, AddonHealthModel.deriveLevel(record, afterCooldown + 1L))
    }

    @Test
    fun twoSuccessesAfterTheCooldownCloseTheBreaker() {
        val afterCooldown = 1_001L + AddonHealthModel.COOLDOWN_MS + 10L
        var record = AddonHealthModel.applySample(
            openBreaker(),
            HealthSample(afterCooldown, HealthOutcome.SUCCESS, 300L)
        )
        assertEquals(1_001L + AddonHealthModel.COOLDOWN_MS, record.breakerOpenUntilMs)
        assertEquals(AddonHealthLevel.DEGRADED, AddonHealthModel.deriveLevel(record, afterCooldown + 1L))
        record = AddonHealthModel.applySample(record, HealthSample(afterCooldown + 1L, HealthOutcome.SUCCESS, 300L))
        assertEquals(0L, record.breakerOpenUntilMs)
        assertEquals(AddonHealthLevel.HEALTHY, AddonHealthModel.deriveLevel(record, afterCooldown + 2L))
    }

    @Test
    fun emptyAfterTheCooldownNeitherOpensNorCloses() {
        val opened = openBreaker()
        val afterCooldown = opened.breakerOpenUntilMs + 10L
        val record = AddonHealthModel.applySample(opened, HealthSample(afterCooldown, HealthOutcome.EMPTY, 300L))
        assertEquals(opened.breakerOpenUntilMs, record.breakerOpenUntilMs)
        assertEquals(AddonHealthLevel.DEGRADED, AddonHealthModel.deriveLevel(record, afterCooldown + 1L))
    }

    @Test
    fun failuresInsideTheCooldownDoNotExtendIt() {
        val opened = openBreaker()
        val record = AddonHealthModel.applySample(opened, HealthSample(60_000L, HealthOutcome.FAILURE, 20_000L))
        assertEquals(opened.breakerOpenUntilMs, record.breakerOpenUntilMs)
    }
}
