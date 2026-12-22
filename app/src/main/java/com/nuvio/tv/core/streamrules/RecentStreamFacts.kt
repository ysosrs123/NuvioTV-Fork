package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.debrid.DirectDebridStreamFilter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** What the last stream lists held, for "Add a group" and the word match counts. Kept in memory only. */
object RecentStreamFacts {
    private const val MAX_GROUPS = 60

    data class Snapshot(
        /** Groups seen in recent lists, most recent first, each with how many streams carried it. */
        val groups: List<Pair<String, Int>> = emptyList(),
        /** The searchable name of every stream in the last list. */
        val lastNames: List<String> = emptyList()
    )

    private val state = MutableStateFlow(Snapshot())
    val snapshot: StateFlow<Snapshot> = state.asStateFlow()

    fun record(list: RankedList) {
        val all = list.shown + list.hidden
        record(all.map { it.traits.group }, all.map { DirectDebridStreamFilter.streamSearchText(it.stream) })
    }

    fun record(groups: List<String?>, names: List<String>) {
        val counts = LinkedHashMap<String, Pair<String, Int>>()
        groups.filterNotNull().filter { it.isNotBlank() }.forEach { group ->
            val key = group.lowercase()
            val seen = counts[key]
            counts[key] = (seen?.first ?: group) to ((seen?.second ?: 0) + 1)
        }
        val fresh = counts.values.sortedByDescending { it.second }
        state.update { current ->
            val older = current.groups.filter { (name, _) -> name.lowercase() !in counts }
            Snapshot(groups = (fresh + older).take(MAX_GROUPS), lastNames = names)
        }
    }

    fun clear() {
        state.value = Snapshot()
    }
}

/** Groups and plain words on the Formats page. */
object GroupsAndWords {
    /** Ready-made words; each entry is one line, and a line can carry two spellings of the same idea. */
    val SUGGESTED_WORDS: List<List<String>> = listOf(
        listOf("REPACK", "PROPER"),
        listOf("DUBBED"),
        listOf("MULTi"),
        listOf("Criterion"),
        listOf("Remastered"),
        listOf("Open Matte"),
        listOf("LQ")
    )

    fun ownGroups(formats: FormatsSettings): List<String> =
        formats.choices.keys.filterIsInstance<Trait.Group>().map { it.name }.distinctBy { it.lowercase() }

    fun ownWords(formats: FormatsSettings): List<String> {
        val suggested = SUGGESTED_WORDS.flatten().map { PlainWords.normalise(it) }.toSet()
        return formats.choices.keys.filterIsInstance<Trait.Word>().map { it.text }
            .filter { PlainWords.normalise(it) !in suggested }
            .distinctBy { PlainWords.normalise(it) }
    }

    /** Groups seen lately that the viewer hasn't set yet. */
    fun groupsToAdd(snapshot: RecentStreamFacts.Snapshot, formats: FormatsSettings): List<Pair<String, Int>> {
        val set = formats.choices.keys.filterIsInstance<Trait.Group>().map { it.name.lowercase() }.toSet()
        return snapshot.groups.filter { it.first.lowercase() !in set }
    }

    fun matchCount(words: List<String>, names: List<String>): Int =
        names.count { name -> words.any { PlainWords.matches(it, name) } }

    /** A typed word, cleaned: no codes or symbols, at most three words. Null when nothing usable is left. */
    fun cleanWord(typed: String): String? {
        val words = typed.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty() || words.size > 3) return null
        val cleaned = words.joinToString(" ")
        return cleaned.takeIf { PlainWords.normalise(it).isNotEmpty() }
    }
}

/** "More like this" and "Less like this": the traits of one stream a viewer can pick from. */
object LikeThis {
    fun traitsOf(traits: StreamTraits): List<Trait> = buildList {
        traits.group?.takeIf { it.isNotBlank() }?.let { add(Trait.Group(it)) }
        traits.resolution?.let { add(Trait.Resolution(it)) }
        if (traits.source != SourceType.UNKNOWN) add(Trait.Source(traits.source))
        traits.hdr.forEach { add(Trait.Hdr(it)) }
        if (traits.videoCodec != VideoCodec.UNKNOWN) add(Trait.Codec(traits.videoCodec))
        if (traits.hi10p) add(Trait.Hi10p)
        traits.audio.forEach { add(Trait.Audio(it)) }
        traits.flags.forEach { add(Trait.Flag(it)) }
    }

    /** More sets Prefer on what was picked, Less sets Never. */
    fun apply(formats: FormatsSettings, picked: List<Trait>, more: Boolean): FormatsSettings =
        formats.withChoices(picked, if (more) Choice.PREFER else Choice.NEVER)
}
