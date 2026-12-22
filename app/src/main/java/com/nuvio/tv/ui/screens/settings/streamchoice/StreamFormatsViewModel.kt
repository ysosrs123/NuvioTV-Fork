package com.nuvio.tv.ui.screens.settings.streamchoice

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.debrid.DebridProviders
import com.nuvio.tv.core.streamrules.AggregatorMode
import com.nuvio.tv.core.streamrules.Aggregators
import com.nuvio.tv.core.streamrules.Choice
import com.nuvio.tv.core.streamrules.DeviceFacts
import com.nuvio.tv.core.streamrules.FormatChoices
import com.nuvio.tv.core.streamrules.FormatsSettings
import com.nuvio.tv.core.streamrules.FormatsCompiler
import com.nuvio.tv.core.streamrules.LikeThis
import com.nuvio.tv.core.streamrules.StreamRulesSource
import com.nuvio.tv.core.streamrules.RecentStreamFacts
import com.nuvio.tv.core.streamrules.SourceKey
import com.nuvio.tv.core.streamrules.SourceKind
import com.nuvio.tv.core.streamrules.SourcePriority
import com.nuvio.tv.core.streamrules.SourcePriorityOrder
import com.nuvio.tv.core.streamrules.StartSpeed
import com.nuvio.tv.core.streamrules.Trait
import com.nuvio.tv.core.streamrules.TrustedLine
import com.nuvio.tv.core.streamrules.TrustedSettings
import com.nuvio.tv.core.streamrules.ViewingStyle
import com.nuvio.tv.core.usenet.BuiltInUsenetService
import com.nuvio.tv.core.usenet.UsenetSourceSettings
import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.data.local.StreamChoiceSettingsDataStore
import com.nuvio.tv.domain.model.enabledAddons
import com.nuvio.tv.data.mediaserver.ServerRepository
import com.nuvio.tv.domain.repository.AddonRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** One source line in Source priority, with what the dialog shows for it. */
data class SourceLine(val key: SourceKey, val label: String)

data class StreamFormatsUiState(
    val formats: FormatsSettings = FormatsSettings(),
    val style: ViewingStyle = ViewingStyle.CUSTOM,
    val device: DeviceFacts = DeviceFacts.UNKNOWN,
    val sources: List<SourceLine> = emptyList(),
    val addons: List<String> = emptyList(),
    /** Display names of the installed add-ons Arc knows as aggregators. */
    val recognised: Set<String> = emptySet(),
    val recent: RecentStreamFacts.Snapshot = RecentStreamFacts.Snapshot(),
    /** Null when today's timings match none of the three choices. */
    val start: StartSpeed? = StartSpeed.BALANCED,
    val timings: Timings = Timings(),
    val trusted: TrustedSettings = TrustedSettings()
) {
    val aggregatorAddons: List<String>
        get() = addons.filter { it in recognised || formats.aggregators.containsKey(it) }
}

/** Today's three timeouts, which Start sets together and Advanced rules shows one by one. */
data class Timings(
    val autoPlaySeconds: Int = StartSpeed.BALANCED.autoPlaySeconds,
    val addonSeconds: Int = StartSpeed.BALANCED.addonSeconds,
    val pluginSeconds: Int = StartSpeed.BALANCED.pluginSeconds
)

@HiltViewModel
class StreamFormatsViewModel @Inject constructor(
    private val store: StreamChoiceSettingsDataStore,
    rulesSource: StreamRulesSource,
    addonRepository: AddonRepository,
    serverRepository: ServerRepository,
    debridSettingsDataStore: DebridSettingsDataStore,
    usenetSourceSettings: UsenetSourceSettings,
    private val playerSettingsDataStore: PlayerSettingsDataStore
) : ViewModel() {

    private val installed = addonRepository.getInstalledAddons().map { list -> SourcePriorityOrder.streamAddons(list.enabledAddons()) }
    private val addons = installed.map { list -> list.map { it.displayName }.distinct() }
    private val recognised = installed.map { list ->
        list.filter { Aggregators.recognises(it.id, it.name, it.displayName) }.map { it.displayName }.toSet()
    }

    private val sources = combine(addons, serverRepository.uiState, debridSettingsDataStore.settings) { addonList, servers, debrid ->
        buildList {
            servers.enabledConnections.forEach { add(SourceLine(SourceKey(SourceKind.MEDIA_SERVER, it.id), it.shownName)) }
            addonList.forEach { add(SourceLine(SourceKey(SourceKind.ADDON, it), it)) }
            if (debrid.enabled) {
                DebridProviders.configuredServices(debrid).forEach { credential ->
                    val name = DebridProviders.instantName(credential.provider.id)
                    add(SourceLine(SourceKey(SourceKind.DEBRID, name), credential.provider.displayName))
                }
            }
            if (usenetSourceSettings.available) {
                add(SourceLine(SourceKey(SourceKind.USENET, BuiltInUsenetService.GROUP_NAME), BuiltInUsenetService.GROUP_NAME))
            }
        }.distinctBy { it.key }
    }

    private val timings = playerSettingsDataStore.playerSettings.map {
        Timings(it.streamAutoPlayTimeoutSeconds, it.addonStreamTimeoutSeconds, it.pluginSearchTimeoutSeconds)
    }

    private val formats = store.settings.map {
        FormatsSettings(choices = it.ownChoices, aggregators = it.aggregators, sourcePriority = it.sourcePriority)
    }
    private val style = store.settings.map { it.style ?: ViewingStyle.CUSTOM }
    private val trusted = store.settings.map { it.trusted }

    private val base = combine(formats, style, rulesSource.rules.map { it.device }, RecentStreamFacts.snapshot, timings) { formats, style, device, recent, timing ->
        StreamFormatsUiState(
            formats = formats, style = style, device = device, recent = recent, timings = timing,
            start = StartSpeed.of(timing.autoPlaySeconds, timing.addonSeconds, timing.pluginSeconds)
        )
    }

    val uiState: StateFlow<StreamFormatsUiState> = combine(base, sources, addons, recognised, trusted) { state, sourceLines, addonList, known, trust ->
        state.copy(sources = sourceLines, addons = addonList, recognised = known, trusted = trust)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StreamFormatsUiState())

    fun setChoice(traits: List<Trait>, choice: Choice) {
        val style = uiState.value.style
        updateChoices { FormatChoices.set(traits, choice, style, it) }
    }

    /** Adds a group or word the viewer picked, starting at [choice]. */
    fun addTrait(trait: Trait, choice: Choice) = updateChoices { it.withChoice(trait, choice) }

    fun removeTrait(trait: Trait) = updateChoices { it.withChoice(trait, null) }

    /** Drops the viewer's own choice on these lines, so the style decides again. */
    fun backToStyle(traits: List<Trait>) = updateChoices { it.withChoices(traits, null) }

    fun applyLikeThis(picked: List<Trait>, more: Boolean) = updateChoices { LikeThis.apply(it, picked, more) }

    fun setSafetyNever(on: Boolean) = updateChoices { it.withSafetyNever(on) }

    fun setExpertPatterns(patterns: Map<String, Choice>) = updateChoices { it.withExpertPatterns(patterns) }

    fun setTrustedEnabled(on: Boolean) {
        viewModelScope.launch { store.setTrustedGroups(if (on) null else false) }
    }

    fun setTopGroupsFirst(on: Boolean) {
        viewModelScope.launch { store.setTopGroupsFirst(on) }
    }

    fun setTrustedLineOff(line: TrustedLine, off: Boolean) {
        viewModelScope.launch { line.lists.forEach { store.setTrustedListOff(it, off) } }
    }

    fun setLowQualityGroups(choice: Choice?) {
        viewModelScope.launch { store.setTrustedLowQuality(choice) }
    }

    /** A group picked from the trusted lists: the viewer's own Prefer or Never, or null for the lists' choice. */
    fun setGroupChoice(name: String, choice: Choice?) = updateChoices { it.withChoice(Trait.Group(name), choice) }

    fun setAggregatorMode(addon: String, mode: AggregatorMode) {
        val byDefault = FormatsCompiler.aggregatorMode(addon, addon in uiState.value.recognised, emptyMap())
        viewModelScope.launch { store.setAggregatorMode(addon, if (mode == byDefault) null else mode) }
    }

    fun setSourcePriority(priority: SourcePriority?) {
        viewModelScope.launch { store.setSourcePriority(priority) }
    }

    fun setStart(speed: StartSpeed) {
        viewModelScope.launch {
            playerSettingsDataStore.setStreamAutoPlayTimeoutSeconds(speed.autoPlaySeconds)
            playerSettingsDataStore.setAddonStreamTimeoutSeconds(speed.addonSeconds)
            playerSettingsDataStore.setPluginSearchTimeoutSeconds(speed.pluginSeconds)
        }
    }

    fun setAutoPlaySeconds(seconds: Int) = viewModelScope.launch { playerSettingsDataStore.setStreamAutoPlayTimeoutSeconds(seconds) }

    fun setAddonSeconds(seconds: Int) = viewModelScope.launch { playerSettingsDataStore.setAddonStreamTimeoutSeconds(seconds) }

    fun setPluginSeconds(seconds: Int) = viewModelScope.launch { playerSettingsDataStore.setPluginSearchTimeoutSeconds(seconds) }

    /** Own choices are read fresh from the store before each change, so two quick presses never lose one. */
    private fun updateChoices(transform: (FormatsSettings) -> FormatsSettings) {
        viewModelScope.launch {
            val saved = store.current()
            val now = FormatsSettings(choices = saved.ownChoices)
            store.setOwnChoices(transform(now).choices)
        }
    }
}
