package com.nuvio.tv.core.streamrules

/** Stable text keys for saved choices and source keys, so the stored JSON never depends on class names. */
object TraitKeys {
    fun key(trait: Trait): String = when (trait) {
        is Trait.Resolution -> "res:${trait.p}"
        is Trait.Source -> "src:${trait.type.name}"
        is Trait.Hdr -> "hdr:${trait.format.name}"
        Trait.Sdr -> "sdr"
        is Trait.Codec -> "codec:${trait.codec.name}"
        Trait.Hi10p -> "hi10p"
        Trait.Interlaced -> "interlaced"
        Trait.HighFrameRate -> "hfr"
        is Trait.Audio -> "audio:${trait.format.name}"
        Trait.Stereo -> "stereo"
        is Trait.Flag -> "flag:${trait.flag.name}"
        is Trait.Group -> "group:${trait.name}"
        Trait.UnknownGroup -> "group_unknown"
        is Trait.Pattern -> "pattern:${trait.regex}"
        Trait.OriginalLanguage -> "lang_original"
        is Trait.Word -> "word:${trait.text}"
        is Trait.Language -> "lang:${trait.code}"
        Trait.ReadyToPlay -> "ready"
    }

    fun trait(key: String): Trait? {
        val name = key.substringBefore(':')
        val arg = key.substringAfter(':', "")
        return when (name) {
            "res" -> arg.toIntOrNull()?.let { Trait.Resolution(it) }
            "src" -> enumOrNull<SourceType>(arg)?.let { Trait.Source(it) }
            "hdr" -> enumOrNull<HdrFormat>(arg)?.let { Trait.Hdr(it) }
            "sdr" -> Trait.Sdr
            "codec" -> enumOrNull<VideoCodec>(arg)?.let { Trait.Codec(it) }
            "hi10p" -> Trait.Hi10p
            "interlaced" -> Trait.Interlaced
            "hfr" -> Trait.HighFrameRate
            "audio" -> enumOrNull<AudioFormat>(arg)?.let { Trait.Audio(it) }
            "stereo" -> Trait.Stereo
            "flag" -> enumOrNull<StreamFlag>(arg)?.let { Trait.Flag(it) }
            "group" -> arg.takeIf { it.isNotBlank() }?.let { Trait.Group(it) }
            "group_unknown" -> Trait.UnknownGroup
            "pattern" -> arg.takeIf { it.isNotBlank() }?.let { Trait.Pattern(it) }
            "lang_original" -> Trait.OriginalLanguage
            "word" -> arg.takeIf { it.isNotBlank() }?.let { Trait.Word(it) }
            "lang" -> arg.takeIf { it.isNotBlank() }?.let { Trait.Language(it) }
            "ready" -> Trait.ReadyToPlay
            else -> null
        }
    }

    fun key(source: SourceKey): String = "${source.kind.name}:${source.id}"

    fun source(key: String): SourceKey? {
        val kind = enumOrNull<SourceKind>(key.substringBefore(':')) ?: return null
        return SourceKey(kind, key.substringAfter(':', ""))
    }

    inline fun <reified E : Enum<E>> enumOrNull(name: String?): E? =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } }
}
