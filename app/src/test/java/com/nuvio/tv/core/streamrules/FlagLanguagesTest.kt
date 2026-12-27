package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.streamrules.StreamRulesFixtures.GB
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.stream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlagLanguagesTest {
    private fun read(text: String) = FlagLanguages.read(text)

    @Test
    fun `the first group of flags is the audio, in every layout seen so far`() {
        assertEquals(setOf("en"), read("📦 518 MB ⏱️ 21m:33s 🌐 🇬🇧📝 🇬🇧 / 🇩🇪 / 🇬🇷 / 💃🏻 / 🇫🇮"))
        assertEquals(setOf("en"), read("🎧 DTS Lossless | 5.1 📦 4.0 GB 🎙️ 🇬🇧 💬 🇬🇧 🇸🇦 🇧🇬 ⚙️ GRP"))
        assertEquals(setOf("en", "ru", "uk"), read("🔧 Torrentio ⇋ 84🌱 🔊 🇬🇧 · 🇷🇺 · 🇺🇦 [💬 🇬🇧] ✏️ Film.2026"))
        assertEquals(setOf("en", "vi"), read("🔧 [TB] Meteor 🔊 🇬🇧 · 🇻🇳 [💬 🇬🇧]"))
        assertEquals(setOf("en", "ru", "uk"), read("Film 1080p\n👥 22 | 🇬🇧,🇷🇺,🇺🇦 | 5.93 GB"))
        assertEquals(setOf("en"), read("Film\n👤 34 💾 78.63 GB ⚙️ Ext\nMulti Audio / 🇬🇧"))
        assertEquals(setOf("en", "it", "es"), read("Film.BDMux.mkv\n🇬🇧🇮🇹🇪🇸 💾2.8 GiB"))
        assertEquals(setOf("fr", "en"), read("🗣️ LANGUES : 🇫🇷,🇬🇧\n💬 S-TITRES : 🇫🇷,🇩🇪"))
        assertEquals(setOf("en"), read("🗣️ 🇬🇧 ✏️ 🇵🇱 | 🇬🇧 | 🇸🇦"))
        assertEquals(setOf("en"), read("🇬🇧 Subs / 🇬🇧 / 🇩🇪"))
        assertEquals(setOf("de"), read("🔊 🇩🇪 · 🌎"))
        assertEquals(setOf("en", "es", "pt"), read("🌎 / 🇬🇧 / 💃🏻 / 🇪🇸 / 🇧🇷"))
    }

    @Test
    fun `flags that say nothing about the audio are left alone`() {
        assertEquals("subtitles only", emptySet<String>(), read("💾 391 MB • ⚡ Telegram 💬 🇲🇾 Malay"))
        assertEquals("subtitles only", emptySet<String>(), read("Subs / 🇬🇧 / 🇩🇪"))
        assertEquals("the add-on's own flag", setOf("en"), read("🔍 IlCorsaroViola 🧲🇮🇹 🌐 🇬🇧"))
        assertEquals("the add-on's own flag", emptySet<String>(), read("🔍 IlCorsaroViola 🧲🇮🇹"))
        assertEquals("several languages", emptySet<String>(), read("👤 2 💾 2.06 GB ⚙️ 1337x\n🇮🇳"))
        assertEquals("the rest still counts", setOf("zh"), read("🗣️ 🇨🇳 / 🇮🇳"))
        assertEquals("an anime release's subtitles", emptySet<String>(),
            read("👤 64 📅 17h\n🇬🇧 / 🇸🇦 / 🇩🇪 / 💃🏻 / 🇪🇸 / 🇫🇷 / 🇮🇩 / 🇮🇹 / 🇲🇾 / 🇵🇱 / 🇵🇹"))
        assertEquals(emptySet<String>(), read("🎬 Film (2017) 🗣️ 📦 3.65 GB"))
    }

    private fun source(name: String, flags: String) = stream(name, sizeBytes = 8 * GB).copy(description = flags)

    @Test
    fun `words come before flags`() {
        val named = StreamReader.read(source("Film.2024.1080p.WEB-DL.Italian.DDP5.1.H.264-GRP", "🌐 🇬🇧"))
        assertEquals(setOf("it"), named.languages)
        assertEquals(emptySet<String>(), named.flagLanguages)
        val multi = StreamReader.read(source("Film.2024.MULTi.1080p.WEB-DL.DDP5.1.H.264-GRP", "🌐 🇬🇧 / 🇫🇷"))
        assertEquals("multi names none", setOf("en", "fr"), multi.flagLanguages)
    }

    private val korean = source("Drama.S01E01.1080p.WEB-DL.AAC2.0.H.264-GRP", "🗣️ 🇰🇷 💬 🇬🇧")
    private val dubbed = source("Drama.S01E01.1080p.WEB-DL.AAC2.0.H.264-GRP2", "🗣️ 🇬🇧 💬 🇰🇷")
    private fun rules(vararg own: Pair<Trait, Choice>) =
        StreamRules(style = ViewingStyle.HD_1080, choices = StylePresets.defaultChoices(ViewingStyle.HD_1080) + own)

    @Test
    fun `original audio known only from a flag comes first`() {
        assertEquals(korean, StreamChoice.rank(listOf(dubbed, korean), rules(), originalLanguage = "ko").shown.first().stream)
        assertEquals(dubbed, StreamChoice.rank(listOf(korean, dubbed), rules(), originalLanguage = "en").shown.first().stream)
        assertEquals(dubbed, StreamChoice.rank(listOf(korean, dubbed), rules(Trait.Language("en") to Choice.PREFER)).shown.first().stream)
    }

    @Test
    fun `a flag never hides a source, but can keep one`() {
        val never = StreamChoice.rank(listOf(dubbed, korean), rules(Trait.Language("en") to Choice.NEVER))
        assertEquals(2, never.shown.size)
        val must = StreamChoice.rank(listOf(dubbed, korean), rules(Trait.Language("ko") to Choice.MUST))
        assertTrue(must.shown.any { it.stream == korean })
        assertNull(must.shown.firstOrNull { it.stream == dubbed })
    }
}
