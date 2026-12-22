package com.nuvio.tv.core.streamrules

import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.domain.model.Addon

/** The Formats page, groups, words, add-on modes and Source priority, as saved in the Stream choice settings. */
data class FormatsSettings(
    /** The viewer's own choices. They lie over the style's preset; DONT_MIND here clears a preset choice. */
    val choices: Map<Trait, Choice> = emptyMap(),
    /** Add-on name to mode, as the viewer set it; recognised aggregators otherwise let the add-on decide. */
    val aggregators: Map<String, AggregatorMode> = emptyMap(),
    /** Null keeps today's order. */
    val sourcePriority: SourcePriority? = null
) {
    /** Cam, telesync, screener, samples and disc images left to the style, which starts them as Never. */
    val safetyNever: Boolean get() = FormatsCompiler.SAFETY_TRAITS.none { it in choices }

    /** Off sets Don't mind on the five lines, so they can be changed one by one; on gives them back to the style. */
    fun withSafetyNever(on: Boolean): FormatsSettings = withChoices(FormatsCompiler.SAFETY_TRAITS, if (on) null else Choice.DONT_MIND)

    /** Expert patterns (regex) and their Prefer or Never. */
    val expertPatterns: Map<String, Choice>
        get() = choices.entries.filter { it.key is Trait.Pattern }.associate { (it.key as Trait.Pattern).regex to it.value }

    fun withExpertPatterns(patterns: Map<String, Choice>): FormatsSettings =
        copy(choices = choices.filterKeys { it !is Trait.Pattern } + patterns.map { (regex, choice) -> Trait.Pattern(regex) to choice })

    fun withChoice(trait: Trait, choice: Choice?): FormatsSettings =
        copy(choices = if (choice == null) choices - trait else choices + (trait to choice))

    fun withChoices(traits: Collection<Trait>, choice: Choice?): FormatsSettings =
        traits.fold(this) { settings, trait -> settings.withChoice(trait, choice) }
}

/** Turns saved settings into the choices and add-on modes the engine reads. */
object FormatsCompiler {
    val SAFETY_TRAITS: Set<Trait> = setOf(
        Trait.Source(SourceType.CAM),
        Trait.Source(SourceType.TELESYNC),
        Trait.Source(SourceType.SCREENER),
        Trait.Flag(StreamFlag.SAMPLE),
        Trait.Flag(StreamFlag.DISC_IMAGE)
    )

    /** The style's preset, then the viewer's own; Don't mind entries are dropped. Trusted groups are scored by the engine. */
    fun choices(style: ViewingStyle, presetChoices: Map<Trait, Choice>, own: Map<Trait, Choice>): Map<Trait, Choice> {
        if (style == ViewingStyle.CUSTOM) return emptyMap()
        val merged = LinkedHashMap<Trait, Choice>(presetChoices)
        merged.putAll(own)
        return merged.filterValues { it != Choice.DONT_MIND }
    }

    fun choices(style: ViewingStyle, formats: FormatsSettings): Map<Trait, Choice> =
        choices(style, StylePresets.defaultChoices(style), formats.choices)

    /** The choice a line shows: the viewer's own, else what the style and trusted list give it. */
    fun effectiveChoice(trait: Trait, style: ViewingStyle, formats: FormatsSettings): Choice =
        formats.choices[trait]
            ?: choices(style, formats.copy(choices = emptyMap()))[trait]
            ?: Choice.DONT_MIND

    /**
     * Recognised aggregators (their names as streams carry them) let the add-on decide unless the viewer chose
     * otherwise; Arc decides for the rest.
     */
    fun aggregators(recognised: Collection<String>, saved: Map<String, AggregatorMode>): Map<String, AggregatorMode> {
        val out = LinkedHashMap<String, AggregatorMode>()
        recognised.forEach { out[it] = AggregatorMode.ADDON_DECIDES }
        out.putAll(saved)
        return out.filterValues { it != AggregatorMode.ARC_DECIDES }
    }

    fun aggregatorMode(addon: String, recognised: Boolean, saved: Map<String, AggregatorMode>): AggregatorMode =
        saved[addon] ?: if (recognised) AggregatorMode.ADDON_DECIDES else AggregatorMode.ARC_DECIDES
}

/** Add-ons that gather, filter and sort streams themselves, known by the name the stream list shows. */
object Aggregators {
    private val MARKERS = listOf("aiostreams", "mediafusion", "stremthru")

    fun sortsItself(addonName: String): Boolean {
        val lower = addonName.lowercase().replace(" ", "")
        return MARKERS.any { it in lower }
    }

    /** By manifest id or name as well, so a renamed copy is still known. */
    fun recognises(manifestId: String, manifestName: String, displayName: String): Boolean =
        sortsItself(manifestId) || sortsItself(manifestName) || sortsItself(displayName)
}

/** Start: how long Arc waits for streams before it plays. Stored in today's three timeout settings. */
enum class StartSpeed(val autoPlaySeconds: Int, val addonSeconds: Int, val pluginSeconds: Int) {
    FAST(1, 20, 30),
    BALANCED(3, 60, 45),
    WAIT_FOR_BEST(PlayerSettings.STREAM_AUTOPLAY_TIMEOUT_UNLIMITED, 60, 90);

    companion object {
        /** Null when the timings were set by hand and match no choice. */
        fun of(autoPlaySeconds: Int, addonSeconds: Int, pluginSeconds: Int): StartSpeed? =
            entries.firstOrNull {
                it.autoPlaySeconds == autoPlaySeconds && it.addonSeconds == addonSeconds && it.pluginSeconds == pluginSeconds
            }
    }
}

/** The wait for a lower source, offered as three steps. */
enum class SourceWait(val ms: Long) {
    NEVER(0L), TWO_SECONDS(2_000L), FIVE_SECONDS(5_000L);

    companion object {
        fun of(ms: Long): SourceWait = entries.lastOrNull { ms >= it.ms } ?: NEVER
    }
}

object SourcePriorityOrder {
    /** The add-ons that can supply streams; catalogue and subtitle add-ons have no place in the order. */
    fun streamAddons(addons: List<Addon>): List<Addon> = addons.filter { addon -> addon.resources.any { it.name == "stream" } }

    private val KIND_ORDER = listOf(SourceKind.MEDIA_SERVER, SourceKind.DEBRID, SourceKind.USENET, SourceKind.ADDON, SourceKind.PLUGIN)

    /** Today's order: media servers, then add-ons as installed, then debrid services, Usenet and plugins. */
    fun today(available: List<SourceKey>): List<SourceKey> {
        val todayKinds = listOf(SourceKind.MEDIA_SERVER, SourceKind.ADDON, SourceKind.DEBRID, SourceKind.USENET, SourceKind.PLUGIN)
        return todayKinds.flatMap { kind -> available.filter { it.kind == kind } }.distinct()
    }

    /** The saved order with gone sources dropped and new ones added at the end, or today's order when nothing is saved. */
    fun lines(saved: SourcePriority?, available: List<SourceKey>): List<SourceKey> {
        if (saved == null || saved.byKind) return today(available)
        val present = available.toSet()
        val kept = saved.order.filter { it in present }
        return kept + available.filter { it !in kept }
    }

    fun kindLines(saved: SourcePriority?): List<SourceKind> {
        if (saved == null || !saved.byKind) return KIND_ORDER
        val kinds = saved.order.map { it.kind }.distinct()
        return kinds + KIND_ORDER.filter { it !in kinds }
    }

    fun move(order: List<SourceKey>, key: SourceKey, by: Int): List<SourceKey> = moveItem(order, key, by)

    fun <T> moveItem(order: List<T>, item: T, by: Int): List<T> {
        val from = order.indexOf(item)
        if (from < 0) return order
        val to = (from + by).coerceIn(0, order.lastIndex)
        if (to == from) return order
        return order.toMutableList().apply { add(to, removeAt(from)) }
    }

    /** What to save: null when the list is today's order, the wait is Never and the order is per source. */
    fun toSave(order: List<SourceKey>, available: List<SourceKey>, byKind: Boolean, kinds: List<SourceKind>, waitMs: Long): SourcePriority? {
        if (byKind) return SourcePriority(kinds.map { SourceKey(it, "") }, byKind = true, waitMs = waitMs)
        if (order == today(available) && waitMs == 0L) return null
        return SourcePriority(order, byKind = false, waitMs = waitMs)
    }
}

/** Expert patterns as the phone page edits them: one regex per line, in a Prefer box and a Never box. */
object ExpertPatterns {
    const val MAX_PATTERNS = 50

    fun lines(text: String): List<String> = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /** The first line that isn't a usable pattern, or null when every line is fine. */
    fun firstInvalid(lines: List<String>): String? = lines.firstOrNull { !Patterns.usable(it) }

    fun combine(prefer: List<String>, never: List<String>): Map<String, Choice> {
        val out = LinkedHashMap<String, Choice>()
        prefer.forEach { out[it] = Choice.PREFER }
        never.forEach { out[it] = Choice.NEVER }
        return out.entries.take(MAX_PATTERNS).associate { it.key to it.value }
    }

    fun of(patterns: Map<String, Choice>, choice: Choice): List<String> = patterns.filterValues { it == choice }.keys.toList()
}
