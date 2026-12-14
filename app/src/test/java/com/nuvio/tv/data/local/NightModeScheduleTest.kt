package com.nuvio.tv.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.nuvio.tv.core.profile.ProfileManager
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Locale

class NightModeScheduleTest {

    private fun min(h: Int, m: Int = 0) = h * 60 + m
    private val evening = NightModeSchedule(enabled = true, level = NightModeLevel.STRONG, fromMinute = min(21), untilMinute = min(7))
    private val day = NightModeSchedule(enabled = true, level = NightModeLevel.LIGHT, fromMinute = min(13), untilMinute = min(15))

    private val utc = ZoneOffset.UTC
    private val dayStart = LocalDate.of(2026, 6, 10).atStartOfDay(utc).toInstant().toEpochMilli()

    private fun clock(h: Int, m: Int = 0, ms: Int = 0) =
        NightClockPoint(dayStart + (h * 60L + m) * 60_000L + ms, utc)

    private fun berlin(y: Int, mo: Int, d: Int, h: Int, m: Int = 0): NightClockPoint {
        val zone = ZoneId.of("Europe/Berlin")
        return NightClockPoint(ZonedDateTime.of(y, mo, d, h, m, 0, 0, zone).toInstant().toEpochMilli(), zone)
    }

    @Test
    fun `window inside one day`() {
        assertFalse(isInsideNightWindow(min(12, 59), min(13), min(15)))
        assertTrue(isInsideNightWindow(min(13), min(13), min(15)))
        assertTrue(isInsideNightWindow(min(14, 59), min(13), min(15)))
        assertFalse(isInsideNightWindow(min(15), min(13), min(15)))
    }

    @Test
    fun `window across midnight`() {
        assertFalse(isInsideNightWindow(min(20, 59), min(21), min(7)))
        assertTrue(isInsideNightWindow(min(21), min(21), min(7)))
        assertTrue(isInsideNightWindow(min(23, 30), min(21), min(7)))
        assertTrue(isInsideNightWindow(0, min(21), min(7)))
        assertTrue(isInsideNightWindow(min(6, 59), min(21), min(7)))
        assertFalse(isInsideNightWindow(min(7), min(21), min(7)))
        assertFalse(isInsideNightWindow(min(15), min(21), min(7)))
    }

    @Test
    fun `from equal to until is off`() {
        val same = evening.copy(untilMinute = evening.fromMinute)
        assertFalse(same.isActive)
        assertFalse(isInsideNightWindow(min(21), min(21), min(21)))
        assertNull(nightWindowEndMillis(same, clock(21)))
        val resolved = resolveNightMode(NightModeLevel.LIGHT, same, null, 0L, clock(21, 30))
        assertEquals(NightModeResolution(NightModeLevel.LIGHT, null), resolved)
    }

    @Test
    fun `a disabled schedule never applies`() {
        val off = evening.copy(enabled = false)
        assertEquals(NightModeResolution(NightModeLevel.OFF, null), resolveNightMode(NightModeLevel.OFF, off, null, 0L, clock(23)))
    }

    @Test
    fun `window end is the next until across midnight`() {
        val late = clock(23, 10, 20_000)
        val end = nightWindowEndMillis(evening, late)!!
        assertEquals(late.nowMillis - 20_000 + (7 * 60 + 50) * 60_000L, end)
        val early = clock(5, 0)
        assertEquals(early.nowMillis + 120 * 60_000L, nightWindowEndMillis(evening, early))
        assertEquals(clock(14).nowMillis + 60 * 60_000L, nightWindowEndMillis(day, clock(14)))
        assertNull(nightWindowEndMillis(evening, clock(12)))
    }

    @Test
    fun `inside the window the schedule level applies and outside the plain level`() {
        val inside = resolveNightMode(NightModeLevel.LIGHT, evening, null, 0L, clock(22))
        assertEquals(NightModeResolution(NightModeLevel.STRONG, min(7)), inside)
        val outside = resolveNightMode(NightModeLevel.LIGHT, evening, null, 0L, clock(12))
        assertEquals(NightModeResolution(NightModeLevel.LIGHT, null), outside)
    }

    @Test
    fun `a hand set level holds until the window ends then the schedule takes over`() {
        val set = clock(22)
        val until = nightWindowEndMillis(evening, set)!!
        val during = resolveNightMode(NightModeLevel.OFF, evening, NightModeLevel.OFF, until, clock(23, 59))
        assertEquals(NightModeResolution(NightModeLevel.OFF, null), during)
        assertTrue(nightOverrideHolds(NightModeLevel.OFF, until, until - 1))
        assertFalse(nightOverrideHolds(NightModeLevel.OFF, until, until))
        val nextEvening = NightClockPoint(until + 14 * 3_600_000L, utc)
        val again = resolveNightMode(NightModeLevel.OFF, evening, NightModeLevel.OFF, until, nextEvening)
        assertEquals(NightModeResolution(NightModeLevel.STRONG, min(7)), again)
        val morning = NightClockPoint(until + 1, utc)
        assertEquals(NightModeResolution(NightModeLevel.OFF, null), resolveNightMode(NightModeLevel.OFF, evening, NightModeLevel.LIGHT, until, morning))
    }

    @Test
    fun `a hold more than a day away comes from a wrong clock and is dropped`() {
        val now = 1_000L
        assertTrue(nightOverrideHolds(NightModeLevel.OFF, now + 24 * 3_600_000L, now))
        assertFalse(nightOverrideHolds(NightModeLevel.OFF, now + 24 * 3_600_000L + 1, now))
        val point = clock(23)
        assertEquals(
            NightModeResolution(NightModeLevel.STRONG, min(7)),
            resolveNightMode(NightModeLevel.OFF, evening, NightModeLevel.OFF, point.nowMillis + 40 * 3_600_000L, point)
        )
    }

    @Test
    fun `a higher plain level is not lowered by the schedule`() {
        val light = evening.copy(level = NightModeLevel.LIGHT)
        assertEquals(NightModeResolution(NightModeLevel.STRONG, null), resolveNightMode(NightModeLevel.STRONG, light, null, 0L, clock(22)))
        assertEquals(NightModeResolution(NightModeLevel.LIGHT, null), resolveNightMode(NightModeLevel.LIGHT, light, null, 0L, clock(22)))
        assertEquals(NightModeResolution(NightModeLevel.LIGHT, min(7)), resolveNightMode(NightModeLevel.OFF, light, null, 0L, clock(22)))
    }

    @Test
    fun `window end follows the wall clock across the autumn change in Berlin`() {
        val night = berlin(2026, 10, 24, 23)
        val end = nightWindowEndMillis(evening, night)!!
        val expected = ZonedDateTime.of(2026, 10, 25, 7, 0, 0, 0, ZoneId.of("Europe/Berlin")).toInstant().toEpochMilli()
        assertEquals(expected, end)
        assertEquals(9 * 3_600_000L, end - night.nowMillis)
    }

    @Test
    fun `window end follows the wall clock across the spring change in Berlin`() {
        val night = berlin(2026, 3, 28, 23)
        val end = nightWindowEndMillis(evening, night)!!
        val expected = ZonedDateTime.of(2026, 3, 29, 7, 0, 0, 0, ZoneId.of("Europe/Berlin")).toInstant().toEpochMilli()
        assertEquals(expected, end)
        assertEquals(7 * 3_600_000L, end - night.nowMillis)
        val afterMidnight = berlin(2026, 3, 29, 1, 30)
        assertEquals(expected, nightWindowEndMillis(evening, afterMidnight))
    }

    @Test
    fun `a window ending at 07 is found on the autumn change night from after midnight`() {
        val early = berlin(2026, 10, 25, 4)
        val end = nightWindowEndMillis(evening, early)!!
        assertEquals(ZonedDateTime.of(2026, 10, 25, 7, 0, 0, 0, ZoneId.of("Europe/Berlin")).toInstant().toEpochMilli(), end)
    }

    @Test
    fun `a hand pick holds only when the schedule is raising the level or a hold is already on`() {
        val inside = clock(23)
        val until = nightWindowEndMillis(evening, inside)!!
        assertTrue(nightPickStartsHold(NightModeLevel.OFF, evening, null, 0L, inside))
        assertTrue(nightPickStartsHold(NightModeLevel.LIGHT, evening, null, 0L, inside))
        assertFalse(nightPickStartsHold(NightModeLevel.STRONG, evening, null, 0L, inside))
        assertFalse(nightPickStartsHold(NightModeLevel.OFF, evening, null, 0L, clock(12)))
        assertTrue(nightPickStartsHold(NightModeLevel.STRONG, evening, NightModeLevel.OFF, until, inside))
        assertFalse(nightPickStartsHold(NightModeLevel.OFF, evening.copy(enabled = false), null, 0L, inside))
    }

    @Test
    fun `no override means none holds`() {
        assertFalse(nightOverrideHolds(null, Long.MAX_VALUE, 0L))
    }

    @Test
    fun `next minute delay`() {
        assertEquals(40_000L, msToNextMinute(clock(10, 0, 20_000)))
        assertEquals(60_000L, msToNextMinute(clock(10, 0, 0)))
    }

    @Test
    fun `time choices every 30 minutes`() {
        val all = nightScheduleTimeChoices()
        assertEquals(48, all.size)
        assertEquals(0, all.first())
        assertEquals(min(23, 30), all.last())
        assertEquals(min(7, 30), snapNightScheduleMinute(min(7, 44)))
        assertEquals(0, snapNightScheduleMinute(-5))
        assertEquals(min(23, 30), snapNightScheduleMinute(5000))
    }

    @Test
    fun `times use the pattern and digits of the locale`() {
        assertEquals("21:00", formatNightScheduleTime(min(21), "HH:mm", Locale.GERMANY))
        assertEquals("07:30", formatNightScheduleTime(min(7, 30), "HH:mm", Locale.US))
        assertEquals("9:00 PM", formatNightScheduleTime(min(21), "h:mm a", Locale.US))
        assertEquals("12:00 AM", formatNightScheduleTime(0, "h:mm a", Locale.US))
        assertEquals("12:30 PM", formatNightScheduleTime(min(12, 30), "h:mm a", Locale.US))
        assertEquals("오후 9:00", formatNightScheduleTime(min(21), "a h:mm", Locale.KOREA))
    }

    private class MemoryStore : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        private val mutex = Mutex()
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            mutex.withLock { transform(data.value).also { data.value = it } }
    }

    private fun withStore(block: suspend (PlayerSettingsDataStore) -> Unit) = runBlocking {
        val manager = mockk<ProfileManager>()
        every { manager.activeProfileId } returns MutableStateFlow(0)
        val factory = mockk<ProfileDataStoreFactory>()
        every { factory.get(0, "player_settings") } returns MemoryStore()
        val settings = PlayerSettingsDataStore(factory, manager, mockk(relaxed = true))
        try {
            block(settings)
        } finally {
            val scopeField = PlayerSettingsDataStore::class.java.getDeclaredField("ioScope").apply { isAccessible = true }
            (scopeField.get(settings) as CoroutineScope).cancel()
        }
    }

    @Test
    fun `schedule settings are kept per profile store`() = withStore { store ->
        assertEquals(NightModeSchedule(), store.playerSettings.first().nightSchedule)
        store.setNightScheduleEnabled(true)
        store.setNightScheduleLevel(NightModeLevel.LIGHT)
        store.setNightScheduleFrom(min(22, 30))
        store.setNightScheduleUntil(min(6))
        assertEquals(NightModeSchedule(true, NightModeLevel.LIGHT, min(22, 30), min(6)), store.playerSettings.first().nightSchedule)
        store.setNightScheduleLevel(NightModeLevel.OFF)
        assertEquals(NightModeLevel.LIGHT, store.playerSettings.first().nightSchedule.level)
    }

    @Test
    fun `a hand set level is stored and cleared when the schedule changes`() = withStore { store ->
        store.setNightOverride(NightModeLevel.OFF, 5_000L)
        val kept = store.playerSettings.first()
        assertEquals(NightModeLevel.OFF, kept.nightOverrideLevel)
        assertEquals(5_000L, kept.nightOverrideUntilMillis)
        assertEquals(NightModeLevel.OFF, kept.nightMode)
        store.setNightScheduleFrom(min(20))
        assertNull(store.playerSettings.first().nightOverrideLevel)
    }
}
