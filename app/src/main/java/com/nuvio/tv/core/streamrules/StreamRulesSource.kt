package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.ProfileSettingsSyncStateStore
import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.data.local.StreamChoiceSettings
import com.nuvio.tv.data.local.StreamChoiceSettingsDataStore
import com.nuvio.tv.data.local.carryOnUnsaved
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.DebridStreamPreferences
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** The profile's stream rules, read once into one snapshot. A new snapshot (and [StreamRules.version]) follows any change. */
interface StreamRulesSource {
    /** Today's settings as Custom until the first snapshot is read. */
    val rules: StateFlow<StreamRules>

    /** The first real snapshot for the active profile; may wait briefly. For settings screens, never for a pick. */
    suspend fun current(): StreamRules

    /** The snapshot now, never waiting: today's behaviour if the first one isn't read yet. Every pick uses this. */
    fun now(): StreamRules

    /** [now] with the names of [title] and what SeaDex lists for it if that is known; if not, it is asked for in the background, never waited on. */
    fun nowFor(title: TitleRef): StreamRules = now()

    /** An answer that [nowFor] asked for came in, so a list on screen can be ranked again. */
    val bestArrived: Flow<Unit> get() = emptyFlow()

    /** Add-ons the viewer set to decide for themselves, also under Custom, where the choice doesn't change the order. */
    val decidingAddons: Flow<Set<String>> get() = kotlinx.coroutines.flow.flowOf(emptySet())

    companion object {
        /** Today's behaviour for code built without the settings (tests, previews). */
        val TODAY: StreamRulesSource = object : StreamRulesSource {
            override val rules: StateFlow<StreamRules> = MutableStateFlow(StreamRules())
            override suspend fun current(): StreamRules = rules.value
            override fun now(): StreamRules = rules.value
        }
    }
}

object StreamRulesCompiler {
    /**
     * Custom is today's settings exactly: today's auto play lists and Quality rules, nothing from the style keys.
     * Every other style starts from its preset choices, then [extraChoices] (the Formats page's safety defaults),
     * then the viewer's own; it leaves the Quality rules out. Trusted release groups go in [StreamRules.trusted],
     * which ranks them by tier. [aggregators] is the stored modes; an add-on without one follows Arc's rules.
     */
    fun compile(
        choice: StreamChoiceSettings,
        player: PlayerSettings,
        preferences: DebridStreamPreferences?,
        device: DeviceFacts,
        extraChoices: Map<Trait, Choice> = emptyMap(),
        aggregators: Map<String, AggregatorMode> = choice.aggregators,
        deviceLanguage: String? = java.util.Locale.getDefault().language
    ): StreamRules {
        val autoPlay = AutoPlayRules.from(player, emptySet())
        val style = choice.style ?: ViewingStyle.CUSTOM
        if (style == ViewingStyle.CUSTOM) {
            return StreamRules.custom(autoPlay, preferences)
                .copy(sound = choice.sound, device = device, plainList = choice.listExtras == false)
        }
        return StreamRules(
            style = style,
            sound = choice.sound,
            choices = StylePresets.defaultChoices(style) + extraChoices + choice.ownChoices,
            sourcePriority = choice.sourcePriority?.takeIf { it.order.isNotEmpty() },
            aggregators = aggregators,
            listSort = choice.listSort,
            autoPlay = autoPlay,
            legacy = null,
            device = device,
            speedCeiling = StylePresets.weights(style).ceiling,
            stayWithinSpeed = choice.stayWithinSpeed,
            trusted = choice.trusted,
            plainList = choice.listExtras == false,
            listensTo = ListensTo.from(player, deviceLanguage)
        )
    }
}

@Singleton
class StreamRulesRepository @Inject constructor(
    private val choiceStore: StreamChoiceSettingsDataStore,
    private val playerSettingsDataStore: PlayerSettingsDataStore,
    private val debridSettingsDataStore: DebridSettingsDataStore,
    private val deviceFacts: DeviceFactsSource,
    private val profileManager: ProfileManager,
    private val authManager: AuthManager,
    private val syncState: ProfileSettingsSyncStateStore,
    private val seaDex: dagger.Lazy<SeaDexLookup>,
    private val titleNames: dagger.Lazy<TitleNamesSource>
) : StreamRulesSource {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The choice store; a new profile on a new install starts on Recommended, every other one stays as it is. */
    private val choices = combine(choiceStore.settings, authManager.authState, syncState.accountReads) { choice, _, _ -> choice }.onEach {
        if (it.style != null) return@onEach
        carryOnUnsaved("new viewer start") { startNewViewer() }
    }.distinctUntilChanged()

    private suspend fun startNewViewer() {
        if (!deviceFacts.installedWithStreamChoice()) return
        val profileId = profileManager.activeProfileId.value
        if (!accountHeard(profileId)) return
        // Quality rules only work on Custom: a viewer who made some has chosen it.
        if (debridSettingsDataStore.settings.first().streamPreferences != DebridStreamPreferences()) return
        if (!playerSettingsDataStore.isNewProfile(profileId)) return
        // The style comes last: while it is missing, a start that was cut short is finished the next time.
        playerSettingsDataStore.seedOriginalAudioFirst(profileId, java.util.Locale.getDefault().language)
        choiceStore.startOnRecommended(profileId, newInstall = true, profileUntouched = true)
    }

    /** Signed in, only the account can tell whether this viewer is new; until it was read here nothing is decided. */
    private fun accountHeard(profileId: Int): Boolean = when (authManager.authState.value) {
        AuthState.SignedOut -> true
        AuthState.Loading -> false
        is AuthState.FullAccount ->
            authManager.currentUserId?.takeIf { it.isNotEmpty() }?.let { syncState.accountRead(profileId, it) } ?: false
    }

    private val compiled: StateFlow<StreamRules?> = combine(
        choices,
        playerSettingsDataStore.playerSettings,
        debridSettingsDataStore.settings.map { it.streamPreferences }.distinctUntilChanged(),
        deviceFacts.facts
    ) { choice, player, preferences, device ->
        if (choice.style == null && choice.listExtras == null) null else StreamRulesCompiler.compile(
            choice, player, preferences, device ?: DeviceFacts.UNKNOWN,
            aggregators = FormatsCompiler.aggregators(choice.aggregators)
        )
    }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, null)

    override val rules: StateFlow<StreamRules> = compiled.filterNotNull()
        .stateIn(scope, SharingStarted.Eagerly, StreamRules())

    override val decidingAddons: Flow<Set<String>> = choiceStore.settings
        .map { choice -> choice.aggregators.filterValues { it == AggregatorMode.ADDON_DECIDES }.keys }.distinctUntilChanged()

    override suspend fun current(): StreamRules =
        withTimeoutOrNull(FIRST_READ_TIMEOUT_MS) { compiled.filterNotNull().first() } ?: rules.value

    @Volatile private var loggedEarlyPick = false

    override fun now(): StreamRules {
        compiled.value?.let { return it }
        if (!loggedEarlyPick) {
            loggedEarlyPick = true
            android.util.Log.i("StreamRules", "pick before the first rules snapshot: today's settings used")
        }
        return StreamRules()
    }

    override val bestArrived: Flow<Unit> get() = seaDex.get().arrived

    override fun nowFor(title: TitleRef): StreamRules {
        val rules = now().let { it.copy(titles = titleNames.get().of(title)?.heardBy(it.listensTo, title.originalLanguage)) }
        if (!rules.usesSeaDex) return rules
        val lookup = seaDex.get()
        lookup.ask(title)
        val known = lookup.known(title)?.let { if (rules.topGroupsFirst) it else it.withoutAlternatives() }
        return known?.let { rules.copy(best = it) } ?: rules
    }

    private companion object {
        /** Never hold a play press on the settings: past this, today's behaviour is used. */
        const val FIRST_READ_TIMEOUT_MS = 1_500L
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class StreamRulesModule {
    @Binds
    abstract fun bindStreamRulesSource(repository: StreamRulesRepository): StreamRulesSource
}
