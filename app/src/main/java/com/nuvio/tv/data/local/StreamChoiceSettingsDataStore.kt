package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.streamrules.AggregatorMode
import com.nuvio.tv.core.streamrules.Choice
import com.nuvio.tv.core.streamrules.ListSort
import com.nuvio.tv.core.streamrules.SoundSystem
import com.nuvio.tv.core.streamrules.SourceKey
import com.nuvio.tv.core.streamrules.SourcePriority
import com.nuvio.tv.core.streamrules.Trait
import com.nuvio.tv.core.streamrules.TraitKeys
import com.nuvio.tv.core.streamrules.TrustedList
import com.nuvio.tv.core.streamrules.TrustedSettings
import com.nuvio.tv.core.streamrules.ViewingStyle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/** How long the first pick waits for slower sources before it starts. */
enum class StartMode { FAST, BALANCED, WAIT }

/** Everything the Stream choice pages save, per profile. */
data class StreamChoiceSettings(
    /** Null until decided once for the profile: existing viewers keep their settings as Custom. */
    val style: ViewingStyle? = null,
    val sound: SoundSystem = SoundSystem.AUTOMATIC,
    val ownChoices: Map<Trait, Choice> = emptyMap(),
    val sourcePriority: SourcePriority? = null,
    val aggregators: Map<String, AggregatorMode> = emptyMap(),
    val startMode: StartMode = StartMode.BALANCED,
    /** Null keeps the sort the stream list already uses. */
    val listSort: ListSort? = null,
    /** Trusted release groups; null means on. */
    val trustedGroups: Boolean? = null,
    val trustedListsOff: Set<TrustedList> = emptySet(),
    /** Groups known for low quality: null pushes them down, NEVER hides them, DONT_MIND leaves them alone. */
    val lowQualityGroups: Choice? = null,
    val topGroupsFirst: Boolean = false,
    /** Play best, Sort, Filter, headings and reasons on the streams page; null means on. */
    val listExtras: Boolean? = null,
    /** Off orders streams by quality alone and only marks the ones that may be too much for the measured speed. */
    val stayWithinSpeed: Boolean = true
) {
    val trusted: TrustedSettings get() = TrustedSettings(trustedGroups ?: true, trustedListsOff, lowQualityGroups, topGroupsFirst)
}

@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class StreamChoiceSettingsDataStore @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager
) {
    companion object {
        const val FEATURE = "stream_choice_settings"

        internal val styleKey = stringPreferencesKey("viewing_style")
        internal val soundKey = stringPreferencesKey("sound_system")
        internal val ownChoicesKey = stringPreferencesKey("own_choices")
        internal val priorityOrderKey = stringPreferencesKey("source_priority_order")
        internal val priorityByKindKey = booleanPreferencesKey("source_priority_by_kind")
        internal val priorityWaitKey = longPreferencesKey("source_priority_wait_ms")
        internal val aggregatorsKey = stringPreferencesKey("aggregator_modes")
        internal val startModeKey = stringPreferencesKey("start_mode")
        internal val listSortKey = stringPreferencesKey("list_sort")
        internal val trustedGroupsKey = booleanPreferencesKey("trusted_groups")
        internal val trustedListsOffKey = stringPreferencesKey("trusted_lists_off")
        internal val lowQualityGroupsKey = stringPreferencesKey("trusted_low_quality")
        internal val topGroupsFirstKey = booleanPreferencesKey("top_groups_first")
        internal val listExtrasKey = booleanPreferencesKey("list_extras")
        internal val stayWithinSpeedKey = booleanPreferencesKey("stay_within_speed")

        /** The style is Arc's own start, not the viewer's choice. Never leaves this box. */
        internal val startedByArcKey = booleanPreferencesKey("style_started_by_arc")

        /** The account's settings come first: a start Arc made here before they were read goes. */
        internal fun takeBackStart(prefs: MutablePreferences) {
            if (prefs[startedByArcKey] != true) return
            prefs.remove(styleKey)
            prefs.remove(startedByArcKey)
        }

        /** Writes Recommended only for a new profile on a new install with no style yet; true when it wrote. */
        internal fun startingStyle(prefs: MutablePreferences, newInstall: Boolean, profileUntouched: Boolean): Boolean {
            if (!newInstall || !profileUntouched || prefs[styleKey] != null) return false
            prefs[styleKey] = ViewingStyle.RECOMMENDED.name
            prefs[startedByArcKey] = true
            return true
        }

        internal fun read(prefs: Preferences): StreamChoiceSettings = StreamChoiceSettings(
            style = TraitKeys.enumOrNull<ViewingStyle>(prefs[styleKey]),
            sound = TraitKeys.enumOrNull<SoundSystem>(prefs[soundKey]) ?: SoundSystem.AUTOMATIC,
            ownChoices = decodeChoices(prefs[ownChoicesKey]),
            sourcePriority = prefs[priorityOrderKey]?.let { raw ->
                SourcePriority(decodeSources(raw), prefs[priorityByKindKey] ?: false, prefs[priorityWaitKey] ?: 0L)
            },
            aggregators = decodeAggregators(prefs[aggregatorsKey]),
            startMode = TraitKeys.enumOrNull<StartMode>(prefs[startModeKey]) ?: StartMode.BALANCED,
            listSort = TraitKeys.enumOrNull<ListSort>(prefs[listSortKey]),
            trustedGroups = prefs[trustedGroupsKey],
            trustedListsOff = decodeLists(prefs[trustedListsOffKey]),
            lowQualityGroups = TraitKeys.enumOrNull<Choice>(prefs[lowQualityGroupsKey]),
            topGroupsFirst = prefs[topGroupsFirstKey] ?: false,
            listExtras = prefs[listExtrasKey],
            stayWithinSpeed = prefs[stayWithinSpeedKey] ?: true
        )

        internal fun encodeLists(lists: Set<TrustedList>): String = JSONArray(lists.map { it.name }.sorted()).toString()

        internal fun decodeLists(raw: String?): Set<TrustedList> {
            if (raw.isNullOrBlank()) return emptySet()
            return runCatching {
                val array = JSONArray(raw)
                (0 until array.length()).mapNotNullTo(LinkedHashSet()) { TraitKeys.enumOrNull<TrustedList>(array.optString(it)) }
            }.getOrDefault(emptySet())
        }

        internal fun encodeChoices(choices: Map<Trait, Choice>): String = JSONObject().apply {
            choices.forEach { (trait, choice) -> put(TraitKeys.key(trait), choice.name) }
        }.toString()

        internal fun decodeChoices(raw: String?): Map<Trait, Choice> {
            if (raw.isNullOrBlank()) return emptyMap()
            return runCatching {
                val json = JSONObject(raw)
                json.keys().asSequence().mapNotNull { key ->
                    val trait = TraitKeys.trait(key) ?: return@mapNotNull null
                    val choice = TraitKeys.enumOrNull<Choice>(json.optString(key)) ?: return@mapNotNull null
                    trait to choice
                }.toMap(LinkedHashMap())
            }.getOrDefault(emptyMap())
        }

        internal fun encodeSources(order: List<SourceKey>): String = JSONArray(order.map(TraitKeys::key)).toString()

        internal fun decodeSources(raw: String): List<SourceKey> = runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { TraitKeys.source(array.getString(it)) }.distinct()
        }.getOrDefault(emptyList())

        internal fun encodeAggregators(modes: Map<String, AggregatorMode>): String = JSONObject().apply {
            modes.forEach { (addon, mode) -> put(addon, mode.name) }
        }.toString()

        internal fun decodeAggregators(raw: String?): Map<String, AggregatorMode> {
            if (raw.isNullOrBlank()) return emptyMap()
            return runCatching {
                val json = JSONObject(raw)
                json.keys().asSequence().mapNotNull { addon ->
                    TraitKeys.enumOrNull<AggregatorMode>(json.optString(addon))?.let { addon to it }
                }.toMap()
            }.getOrDefault(emptyMap())
        }
    }

    private fun store() = factory.get(profileManager.activeProfileId.value, FEATURE)

    val settings: Flow<StreamChoiceSettings> = profileManager.activeProfileId.flatMapLatest { pid ->
        factory.get(pid, FEATURE).data.map(::read)
    }.distinctUntilChanged()

    suspend fun current(): StreamChoiceSettings = settings.first()

    /**
     * Puts a brand new profile on a new install on Recommended. Anything else is left unwritten: no style
     * already reads as Custom, and a write here would sync over the profile's copy on the viewer's other boxes.
     */
    suspend fun startOnRecommended(profileId: Int, newInstall: Boolean, profileUntouched: Boolean): Boolean {
        if (!newInstall || !profileUntouched) return false
        var written = false
        factory.get(profileId, FEATURE).edit { written = startingStyle(it, newInstall, profileUntouched) }
        return written
    }

    suspend fun setStyle(style: ViewingStyle) = edit {
        it[styleKey] = style.name
        it.remove(startedByArcKey)
    }

    suspend fun setSound(sound: SoundSystem) = edit { it[soundKey] = sound.name }

    /** Don't mind is kept, so it can override a style's preset; null goes back to the style's own choice. */
    suspend fun setChoice(trait: Trait, choice: Choice?) = edit { prefs ->
        val now = decodeChoices(prefs[ownChoicesKey]).toMutableMap()
        if (choice == null) now.remove(trait) else now[trait] = choice
        prefs.putChoices(now)
    }

    suspend fun setOwnChoices(choices: Map<Trait, Choice>) = edit { it.putChoices(choices) }

    suspend fun setSourcePriority(priority: SourcePriority?) = edit { prefs ->
        if (priority == null) {
            prefs.remove(priorityOrderKey)
            prefs.remove(priorityByKindKey)
            prefs.remove(priorityWaitKey)
        } else {
            prefs[priorityOrderKey] = encodeSources(priority.order)
            prefs[priorityByKindKey] = priority.byKind
            prefs[priorityWaitKey] = priority.waitMs.coerceAtLeast(0L)
        }
    }

    /** Null clears the add-on's mode, which means its default: the add-on decides if it sorts itself, else Arc. */
    suspend fun setAggregatorMode(addonName: String, mode: AggregatorMode?) = edit { prefs ->
        val now = decodeAggregators(prefs[aggregatorsKey]).toMutableMap()
        if (mode == null) now.remove(addonName) else now[addonName] = mode
        if (now.isEmpty()) prefs.remove(aggregatorsKey) else prefs[aggregatorsKey] = encodeAggregators(now)
    }

    suspend fun setStartMode(mode: StartMode) = edit { it[startModeKey] = mode.name }

    suspend fun setListSort(sort: ListSort?) = edit { prefs ->
        if (sort == null) prefs.remove(listSortKey) else prefs[listSortKey] = sort.name
    }

    /** Null goes back to on. */
    suspend fun setTrustedGroups(on: Boolean?) = edit { prefs ->
        if (on == null) prefs.remove(trustedGroupsKey) else prefs[trustedGroupsKey] = on
    }

    suspend fun setTrustedListOff(list: TrustedList, off: Boolean) = edit { prefs ->
        val lists = decodeLists(prefs[trustedListsOffKey]).toMutableSet()
        if (off) lists.add(list) else lists.remove(list)
        if (lists.isEmpty()) prefs.remove(trustedListsOffKey) else prefs[trustedListsOffKey] = encodeLists(lists)
    }

    /** Null pushes low-quality groups down, NEVER hides them, DONT_MIND leaves them alone. */
    suspend fun setTrustedLowQuality(choice: Choice?) = edit { prefs ->
        if (choice == null) prefs.remove(lowQualityGroupsKey) else prefs[lowQualityGroupsKey] = choice.name
    }

    suspend fun setTopGroupsFirst(on: Boolean) = edit { prefs ->
        if (on) prefs[topGroupsFirstKey] = true else prefs.remove(topGroupsFirstKey)
    }

    suspend fun setListExtras(on: Boolean) = edit { it[listExtrasKey] = on }

    suspend fun setStayWithinSpeed(on: Boolean) = edit { prefs ->
        if (on) prefs.remove(stayWithinSpeedKey) else prefs[stayWithinSpeedKey] = false
    }

    private fun MutablePreferences.putChoices(choices: Map<Trait, Choice>) {
        if (choices.isEmpty()) remove(ownChoicesKey) else this[ownChoicesKey] = encodeChoices(choices)
    }

    private suspend fun edit(block: (MutablePreferences) -> Unit) {
        store().edit { block(it) }
    }
}
