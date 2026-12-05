package com.nuvio.tv.data.mdblist

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * While a saved history is read, equal titles, ids and genres share one copy: every watched episode of a show
 * carries the same show, so a large history otherwise holds that show once per episode.
 */
internal object MdbListSharedValues {
    private val active = ThreadLocal<HashMap<Any, Any>?>()

    fun <T> sharing(block: () -> T): T {
        if (active.get() != null) return block()
        active.set(HashMap())
        try {
            return block()
        } finally {
            active.remove()
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> share(value: T): T {
        val pool = active.get() ?: return value
        return (pool.putIfAbsent(value, value) ?: value) as T
    }
}

/** Written exactly as [delegate] writes it; only reading inside [MdbListSharedValues.sharing] changes. */
open class MdbListSharedSerializer<T : Any>(private val delegate: KSerializer<T>) : KSerializer<T> {
    override val descriptor: SerialDescriptor get() = delegate.descriptor
    override fun serialize(encoder: Encoder, value: T) = delegate.serialize(encoder, value)
    override fun deserialize(decoder: Decoder): T = MdbListSharedValues.share(delegate.deserialize(decoder))
}

object MdbListSharedMediaSerializer : MdbListSharedSerializer<MdbListMedia>(MdbListMedia.serializer())

object MdbListSharedIdsSerializer : MdbListSharedSerializer<MdbListIds>(MdbListIds.serializer())

object MdbListSharedTextSerializer : MdbListSharedSerializer<String>(String.serializer())
