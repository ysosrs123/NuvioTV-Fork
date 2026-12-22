package com.nuvio.tv.core.calendar

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class CalendarSettings(
    val profileId: Int? = null,
    val menuVisible: Boolean = true,
    val includePersonalLists: Boolean = false,
    val followOtherServices: Boolean = false,
    val windowDays: Int = CALENDAR_DEFAULT_WINDOW_DAYS,
    val zoneOverride: String? = null,
    val cornerMessage: Boolean = true,
    val comingUpRow: Boolean = false,
    val hiddenTitleKeys: Set<String> = emptySet(),
    val bellOn: Set<String> = emptySet(),
    /** Names of hidden titles, so they can be listed after the Calendar has dropped them. */
    val hiddenTitleNames: Map<String, String> = emptyMap(),
    /** Shows left out of the Home Coming up row only; the Calendar still follows them. */
    val comingUpHiddenKeys: Set<String> = emptySet(),
    val comingUpHiddenNames: Map<String, String> = emptyMap(),
    /** Single Coming up cards the viewer removed, by [calendarComingUpRemovalKey]. */
    val comingUpRemoved: Set<String> = emptySet(),
    val comingUpFilter: ComingUpFilter = ComingUpFilter(),
    /** The view last picked in the Calendar header (Week, List or Month), by name; null until one was picked. */
    val viewMode: String? = null
)

internal object CalendarSettingsKeys {
    val menuVisible = booleanPreferencesKey("calendar_menu_visible")
    val includePersonalLists = booleanPreferencesKey("calendar_include_personal_lists")
    val followOtherServices = booleanPreferencesKey("calendar_follow_other_services")
    val windowDays = intPreferencesKey("calendar_window_days")
    val zoneOverride = stringPreferencesKey("calendar_zone_override")
    val cornerMessage = booleanPreferencesKey("calendar_corner_message")
    val comingUpRow = booleanPreferencesKey("calendar_coming_up_row")
    val hiddenTitleKeys = stringSetPreferencesKey("calendar_hidden_titles")
    val bellOn = stringSetPreferencesKey("calendar_bell_on")
    val hiddenTitleNames = stringSetPreferencesKey("calendar_hidden_names")
    val comingUpHiddenKeys = stringSetPreferencesKey("calendar_coming_up_hidden")
    val comingUpHiddenNames = stringSetPreferencesKey("calendar_coming_up_hidden_names")
    val comingUpRemoved = stringSetPreferencesKey("calendar_coming_up_removed")
    val viewMode = stringPreferencesKey("calendar_view_mode")
    val comingUpOnHold = booleanPreferencesKey("calendar_coming_up_on_hold")
    val comingUpNotStarted = booleanPreferencesKey("calendar_coming_up_not_started")
    val comingUpFilms = booleanPreferencesKey("calendar_coming_up_films")

    val names: Set<String> = setOf(
        menuVisible, includePersonalLists, followOtherServices, windowDays, zoneOverride, cornerMessage, comingUpRow,
        hiddenTitleKeys, bellOn, hiddenTitleNames, comingUpHiddenKeys, comingUpHiddenNames, comingUpRemoved, viewMode,
        comingUpOnHold, comingUpNotStarted, comingUpFilms
    ).mapTo(linkedSetOf()) { it.name }
}

private const val NAME_SEPARATOR = '\u001F'

/** A removed card is kept with the day it was removed, so the list clears itself once the release is long gone. */
internal fun encodeComingUpRemoved(key: String, day: LocalDate): String = "${day.toEpochDay()}$NAME_SEPARATOR$key"

internal fun decodeComingUpRemoved(entries: Set<String>?): Set<String> =
    entries.orEmpty().mapNotNullTo(linkedSetOf()) { it.substringAfter(NAME_SEPARATOR, "").takeIf(String::isNotEmpty) }

/** Adds [key] for [today] and drops entries removed more than [COMING_UP_REMOVED_KEEP_DAYS] days ago. */
internal fun Set<String>.withComingUpRemoved(key: String, today: LocalDate): Set<String> {
    val oldest = today.toEpochDay() - COMING_UP_REMOVED_KEEP_DAYS
    val kept = filterTo(linkedSetOf()) { entry ->
        val day = entry.substringBefore(NAME_SEPARATOR, "").toLongOrNull() ?: return@filterTo false
        day >= oldest && entry.substringAfter(NAME_SEPARATOR, "") != key
    }
    return kept + encodeComingUpRemoved(key, today)
}

internal const val COMING_UP_REMOVED_KEEP_DAYS = 60L

internal fun encodeCalendarHiddenNames(names: Map<String, String>): Set<String> =
    names.mapTo(linkedSetOf()) { (key, name) -> "$key$NAME_SEPARATOR$name" }

internal fun decodeCalendarHiddenNames(entries: Set<String>?): Map<String, String> =
    entries.orEmpty().mapNotNull { entry ->
        val key = entry.substringBefore(NAME_SEPARATOR, "")
        val name = entry.substringAfter(NAME_SEPARATOR, "")
        if (key.isEmpty() || name.isBlank()) null else key to name
    }.toMap()

fun normalizeCalendarWindowDays(days: Int?): Int =
    days?.takeIf { it in CALENDAR_WINDOW_OPTIONS } ?: CALENDAR_DEFAULT_WINDOW_DAYS

fun normalizeCalendarZoneOverride(zone: String?): String? =
    zone?.trim()?.takeIf { it.isNotEmpty() && runCatching { ZoneId.of(it) }.isSuccess }

internal fun Preferences.toCalendarSettings() = CalendarSettings(
    menuVisible = this[CalendarSettingsKeys.menuVisible] ?: true,
    includePersonalLists = this[CalendarSettingsKeys.includePersonalLists] ?: false,
    followOtherServices = this[CalendarSettingsKeys.followOtherServices] ?: false,
    windowDays = normalizeCalendarWindowDays(this[CalendarSettingsKeys.windowDays]),
    zoneOverride = normalizeCalendarZoneOverride(this[CalendarSettingsKeys.zoneOverride]),
    cornerMessage = this[CalendarSettingsKeys.cornerMessage] ?: true,
    comingUpRow = this[CalendarSettingsKeys.comingUpRow] ?: false,
    hiddenTitleKeys = this[CalendarSettingsKeys.hiddenTitleKeys].orEmpty(),
    bellOn = this[CalendarSettingsKeys.bellOn].orEmpty(),
    hiddenTitleNames = decodeCalendarHiddenNames(this[CalendarSettingsKeys.hiddenTitleNames])
        .filterKeys { it in this[CalendarSettingsKeys.hiddenTitleKeys].orEmpty() },
    comingUpHiddenKeys = this[CalendarSettingsKeys.comingUpHiddenKeys].orEmpty(),
    comingUpHiddenNames = decodeCalendarHiddenNames(this[CalendarSettingsKeys.comingUpHiddenNames])
        .filterKeys { it in this[CalendarSettingsKeys.comingUpHiddenKeys].orEmpty() },
    comingUpRemoved = decodeComingUpRemoved(this[CalendarSettingsKeys.comingUpRemoved]),
    comingUpFilter = ComingUpFilter(
        onHoldShows = this[CalendarSettingsKeys.comingUpOnHold] ?: true,
        notStartedShows = this[CalendarSettingsKeys.comingUpNotStarted] ?: true,
        films = this[CalendarSettingsKeys.comingUpFilms] ?: true
    ),
    viewMode = this[CalendarSettingsKeys.viewMode]
)

/** Turning a title off also removes keys that name the same title by another of its ids. */
internal fun Set<String>.withTitleKey(titleKey: String, present: Boolean): Set<String> {
    if (present) return this + titleKey
    val (type, ids) = parseCalendarTitleKey(titleKey) ?: return this - titleKey
    return filterNotTo(linkedSetOf()) { it == titleKey || calendarKeyMatches(it, type, ids) }
}

internal fun MutablePreferences.toggleInSet(key: Preferences.Key<Set<String>>, value: String, present: Boolean) {
    this[key] = this[key].orEmpty().withTitleKey(value, present)
}

private fun MutablePreferences.toggleNamed(
    keys: Preferences.Key<Set<String>>,
    names: Preferences.Key<Set<String>>,
    titleKey: String,
    present: Boolean,
    name: String?
) {
    toggleInSet(keys, titleKey, present)
    val current = this[keys].orEmpty()
    val kept = decodeCalendarHiddenNames(this[names]).filterKeys { it in current }
        .let { if (present && !name.isNullOrBlank()) it + (titleKey to name.trim()) else it }
    this[names] = encodeCalendarHiddenNames(kept)
}

@Singleton
@OptIn(ExperimentalCoroutinesApi::class)
class CalendarSettingsDataStore @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun store(profileId: Int = profileManager.activeProfileId.value) = factory.get(profileId, FEATURE)

    /** Null until the active profile's settings have been read, so hidden titles and the zone are never skipped. */
    val settings: StateFlow<CalendarSettings?> = profileManager.activeProfileId.flatMapLatest { profileId ->
        factory.get(profileId, FEATURE).data.map { it.toCalendarSettings().copy(profileId = profileId) }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    suspend fun current(profileId: Int = profileManager.activeProfileId.value): CalendarSettings =
        store(profileId).data.first().toCalendarSettings().copy(profileId = profileId)

    suspend fun setMenuVisible(visible: Boolean) = store().edit { it[CalendarSettingsKeys.menuVisible] = visible }

    suspend fun setIncludePersonalLists(include: Boolean) =
        store().edit { it[CalendarSettingsKeys.includePersonalLists] = include }

    suspend fun setFollowOtherServices(follow: Boolean) =
        store().edit { it[CalendarSettingsKeys.followOtherServices] = follow }

    suspend fun setWindowDays(days: Int) =
        store().edit { it[CalendarSettingsKeys.windowDays] = normalizeCalendarWindowDays(days) }

    /** Back to the device's zone is stored as blank, so the choice reaches other boxes through sync. */
    suspend fun setZoneOverride(zone: String?) = store().edit { preferences ->
        preferences[CalendarSettingsKeys.zoneOverride] = normalizeCalendarZoneOverride(zone).orEmpty()
    }

    suspend fun setCornerMessage(enabled: Boolean) = store().edit { it[CalendarSettingsKeys.cornerMessage] = enabled }

    suspend fun setComingUpRow(enabled: Boolean) = store().edit { it[CalendarSettingsKeys.comingUpRow] = enabled }

    suspend fun setComingUpFilter(filter: ComingUpFilter) = store().edit {
        it[CalendarSettingsKeys.comingUpOnHold] = filter.onHoldShows
        it[CalendarSettingsKeys.comingUpNotStarted] = filter.notStartedShows
        it[CalendarSettingsKeys.comingUpFilms] = filter.films
    }

    suspend fun setViewMode(mode: String) = store().edit { it[CalendarSettingsKeys.viewMode] = mode }

    suspend fun setTitleHidden(titleKey: String, hidden: Boolean, name: String? = null) = store().edit {
        it.toggleNamed(CalendarSettingsKeys.hiddenTitleKeys, CalendarSettingsKeys.hiddenTitleNames, titleKey, hidden, name)
    }

    suspend fun setHiddenFromComingUp(titleKey: String, hidden: Boolean, name: String? = null) = store().edit {
        it.toggleNamed(CalendarSettingsKeys.comingUpHiddenKeys, CalendarSettingsKeys.comingUpHiddenNames, titleKey, hidden, name)
    }

    suspend fun removeFromComingUp(removalKey: String, today: LocalDate) = store().edit {
        it[CalendarSettingsKeys.comingUpRemoved] = it[CalendarSettingsKeys.comingUpRemoved].orEmpty().withComingUpRemoved(removalKey, today)
    }

    suspend fun unhideAllFromComingUp() = store().edit {
        it[CalendarSettingsKeys.comingUpHiddenKeys] = emptySet()
        it[CalendarSettingsKeys.comingUpHiddenNames] = emptySet()
    }

    suspend fun setBell(titleKey: String, on: Boolean) =
        store().edit { it.toggleInSet(CalendarSettingsKeys.bellOn, titleKey, on) }

    companion object {
        const val FEATURE = "calendar_settings"
    }
}
