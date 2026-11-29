package com.nuvio.tv.core.atmosphere.sound

/**
 * Every decoded sound the engine holds: the looping layers and the cache of one-shots. It only takes sound in
 * while Home is in front and no player holds the gate, and it gives everything back the moment either changes,
 * so a film never shares its memory with the themes.
 */
class AtmosSoundStore(
    private val clipCap: Long,
    private val clipCapWithLayers: Long,
    private val playerHolds: () -> Boolean = { AtmosSoundGate.busy }
) {
    private val layers = HashMap<String, AtmosPcm>()
    private val clips = AtmosPcmCache(clipCap)
    private var open = false

    val bytes: Long @Synchronized get() = layers.values.sumOf { it.frames * 4L } + clips.bytes
    val files: Set<String> @Synchronized get() = layers.keys + clips.files
    val taking: Boolean @Synchronized get() = open && !playerHolds()

    @Synchronized
    fun open() {
        open = true
    }

    /** Home is not in front, or its effects are away. */
    @Synchronized
    fun close() {
        open = false
        free()
    }

    @Synchronized
    fun free() {
        layers.clear()
        clips.clear()
    }

    /** True, with everything given back, while a player holds the gate. */
    @Synchronized
    fun yieldToPlayer(): Boolean {
        if (!playerHolds()) return false
        free()
        return true
    }

    /** Fewer one-shots are kept while layers play, so both together stay small. */
    @Synchronized
    fun layersWanted(any: Boolean) {
        clips.capBytes = if (any) clipCapWithLayers else clipCap
    }

    @Synchronized
    fun layer(file: String): AtmosPcm? = layers[file]

    @Synchronized
    fun putLayer(file: String, pcm: AtmosPcm): Boolean {
        if (!taking) return false
        layers[file] = pcm
        return true
    }

    @Synchronized
    fun keepLayers(keep: (String) -> Boolean) {
        layers.keys.retainAll(keep)
    }

    @Synchronized
    fun clip(file: String): AtmosPcm? = clips.get(file)

    @Synchronized
    fun makeRoomForClip(bytes: Long) = clips.makeRoom(bytes)

    @Synchronized
    fun putClip(file: String, pcm: AtmosPcm): Boolean {
        if (!taking) return false
        clips.put(file, pcm)
        return true
    }
}

/**
 * Looping layers are held decoded, about 10 MB for a mood, only while Home is in front. Every box may have them;
 * a number above 0 in [LAYERS_FROM_BYTES] keeps them from boxes with less memory than that.
 */
object AtmosSoundRoom {
    const val LAYERS_FROM_BYTES = 0L

    fun layersAllowed(totalRamBytes: Long, fromBytes: Long = LAYERS_FROM_BYTES): Boolean = totalRamBytes >= fromBytes
}
