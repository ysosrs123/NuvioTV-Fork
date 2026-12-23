package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.nuvio.tv.core.streamrules.AggregatorMode
import com.nuvio.tv.core.streamrules.AudioFormat
import com.nuvio.tv.core.streamrules.Choice
import com.nuvio.tv.core.streamrules.HdrFormat
import com.nuvio.tv.core.streamrules.ListSort
import com.nuvio.tv.core.streamrules.SoundSystem
import com.nuvio.tv.core.streamrules.SourceKey
import com.nuvio.tv.core.streamrules.SourceKind
import com.nuvio.tv.core.streamrules.SourceType
import com.nuvio.tv.core.streamrules.StreamFlag
import com.nuvio.tv.core.streamrules.Trait
import com.nuvio.tv.core.streamrules.TraitKeys
import com.nuvio.tv.core.streamrules.VideoCodec
import com.nuvio.tv.core.streamrules.ViewingStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamChoiceSettingsDataStoreTest {
    private val everyTrait: List<Trait> = listOf(
        Trait.Resolution(2160), Trait.Source(SourceType.REMUX), Trait.Hdr(HdrFormat.DV_ONLY), Trait.Sdr,
        Trait.Codec(VideoCodec.AV1), Trait.Hi10p, Trait.Interlaced, Trait.HighFrameRate, Trait.Audio(AudioFormat.TRUEHD),
        Trait.Stereo, Trait.Flag(StreamFlag.THREE_D), Trait.Group("FraMeSToR"), Trait.Word("dual audio: jp"),
        Trait.Language("ja"), Trait.ReadyToPlay, Trait.UnknownGroup, Trait.Pattern("(?i)\\bdual[ ._-]?audio:x\\b"),
        Trait.OriginalLanguage
    )

    @Test
    fun `every trait survives its text key`() {
        everyTrait.forEach { assertEquals(it, TraitKeys.trait(TraitKeys.key(it))) }
    }

    @Test
    fun `unknown keys and values are skipped, not fatal`() {
        val raw = """{"res:2160":"MUST","codec:NOPE":"NEVER","flag:SAMPLE":"MAYBE","bogus":"PREFER"}"""
        assertEquals(mapOf<Trait, Choice>(Trait.Resolution(2160) to Choice.MUST), StreamChoiceSettingsDataStore.decodeChoices(raw))
        assertEquals(emptyMap<Trait, Choice>(), StreamChoiceSettingsDataStore.decodeChoices("not json"))
    }

    @Test
    fun `dont mind is kept so it can override a preset`() {
        val choices = mapOf<Trait, Choice>(Trait.Sdr to Choice.DONT_MIND, Trait.Hi10p to Choice.NEVER)
        assertEquals(choices, StreamChoiceSettingsDataStore.decodeChoices(StreamChoiceSettingsDataStore.encodeChoices(choices)))
    }

    @Test
    fun `an existing install or profile gets no style written`() {
        val existingInstall = mutablePreferencesOf()
        assertEquals(false, StreamChoiceSettingsDataStore.startingStyle(existingInstall, newInstall = false, profileUntouched = true))
        assertEquals(emptyMap<Any, Any>(), existingInstall.asMap())

        val existingProfile = mutablePreferencesOf()
        assertEquals(false, StreamChoiceSettingsDataStore.startingStyle(existingProfile, newInstall = true, profileUntouched = false))
        assertEquals(emptyMap<Any, Any>(), existingProfile.asMap())

        val saved = mutablePreferencesOf(StreamChoiceSettingsDataStore.styleKey to ViewingStyle.CUSTOM.name)
        assertEquals(false, StreamChoiceSettingsDataStore.startingStyle(saved, newInstall = true, profileUntouched = true))
        assertEquals(ViewingStyle.CUSTOM, StreamChoiceSettingsDataStore.read(saved).style)
    }

    @Test
    fun `a new profile on a new install starts on recommended`() {
        val prefs = mutablePreferencesOf()
        assertEquals(true, StreamChoiceSettingsDataStore.startingStyle(prefs, newInstall = true, profileUntouched = true))
        assertEquals(ViewingStyle.RECOMMENDED, StreamChoiceSettingsDataStore.read(prefs).style)
    }

    @Test
    fun `empty store reads as undecided with defaults`() {
        val settings = StreamChoiceSettingsDataStore.read(mutablePreferencesOf())
        assertNull(settings.style)
        assertEquals(SoundSystem.AUTOMATIC, settings.sound)
        assertNull(settings.sourcePriority)
        assertEquals(StartMode.BALANCED, settings.startMode)
        assertNull(settings.listSort)
        assertNull(settings.listExtras)
        assertEquals(true, settings.stayWithinSpeed)
    }

    @Test
    fun `every key reads back`() {
        val order = listOf(SourceKey(SourceKind.MEDIA_SERVER, "Silo"), SourceKey(SourceKind.ADDON, "Torrentio: 4K"))
        val prefs = mutablePreferencesOf(
            StreamChoiceSettingsDataStore.styleKey to ViewingStyle.HOME_CINEMA.name,
            StreamChoiceSettingsDataStore.soundKey to SoundSystem.SOUNDBAR.name,
            StreamChoiceSettingsDataStore.ownChoicesKey to StreamChoiceSettingsDataStore.encodeChoices(mapOf(Trait.Language("en") to Choice.PREFER)),
            StreamChoiceSettingsDataStore.priorityOrderKey to StreamChoiceSettingsDataStore.encodeSources(order),
            StreamChoiceSettingsDataStore.priorityByKindKey to true,
            StreamChoiceSettingsDataStore.priorityWaitKey to 1500L,
            StreamChoiceSettingsDataStore.aggregatorsKey to StreamChoiceSettingsDataStore.encodeAggregators(mapOf("AIOStreams" to AggregatorMode.ADDON_DECIDES)),
            StreamChoiceSettingsDataStore.startModeKey to StartMode.WAIT.name,
            StreamChoiceSettingsDataStore.listSortKey to ListSort.QUICKEST.name,
            StreamChoiceSettingsDataStore.trustedGroupsKey to false,
            StreamChoiceSettingsDataStore.listExtrasKey to false,
            StreamChoiceSettingsDataStore.stayWithinSpeedKey to false
        )
        val settings = StreamChoiceSettingsDataStore.read(prefs)
        assertEquals(ViewingStyle.HOME_CINEMA, settings.style)
        assertEquals(SoundSystem.SOUNDBAR, settings.sound)
        assertEquals(mapOf<Trait, Choice>(Trait.Language("en") to Choice.PREFER), settings.ownChoices)
        assertEquals(order, settings.sourcePriority?.order)
        assertEquals(true, settings.sourcePriority?.byKind)
        assertEquals(1500L, settings.sourcePriority?.waitMs)
        assertEquals(mapOf("AIOStreams" to AggregatorMode.ADDON_DECIDES), settings.aggregators)
        assertEquals(StartMode.WAIT, settings.startMode)
        assertEquals(ListSort.QUICKEST, settings.listSort)
        assertEquals(false, settings.trustedGroups)
        assertEquals(false, settings.trusted.enabled)
        assertEquals(false, settings.listExtras)
        assertEquals(false, settings.stayWithinSpeed)
    }

    @Test
    fun `trusted groups default to on and read their lists and low-quality choice`() {
        val defaults = StreamChoiceSettingsDataStore.read(mutablePreferencesOf())
        assertEquals(com.nuvio.tv.core.streamrules.TrustedSettings(), defaults.trusted)
        val off = setOf(com.nuvio.tv.core.streamrules.TrustedList.GERMAN_WEB, com.nuvio.tv.core.streamrules.TrustedList.ASIAN)
        val prefs = mutablePreferencesOf(
            StreamChoiceSettingsDataStore.trustedListsOffKey to StreamChoiceSettingsDataStore.encodeLists(off),
            StreamChoiceSettingsDataStore.lowQualityGroupsKey to Choice.NEVER.name
        )
        val trusted = StreamChoiceSettingsDataStore.read(prefs).trusted
        assertEquals(true, trusted.enabled)
        assertEquals(off, trusted.switchedOff)
        assertEquals(Choice.NEVER, trusted.lowQuality)
        assertEquals(emptySet<com.nuvio.tv.core.streamrules.TrustedList>(), StreamChoiceSettingsDataStore.decodeLists("[\"GONE\"]"))
    }
}
