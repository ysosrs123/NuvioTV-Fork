package com.nuvio.tv.core.profile

import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * Makes its flow when the first value is asked for, so whoever only passes the flow on does not wait for it. A
 * collector waits on [makeOn] without holding its own thread, and gets nothing before the real first value. Reading
 * [value] first still makes it on the caller's thread: screens collect, or use [valueIfKnown].
 */
internal class FirstUseStateFlow<T>(
    private val makeOn: CoroutineContext = EmptyCoroutineContext,
    create: () -> StateFlow<T>
) : StateFlow<T> {
    private val made = lazy(create)
    private val inner by made

    override val value: T get() = inner.value

    /** The value, or null while nobody has had to wait for it yet. Never waits. */
    val valueIfMade: T? get() = if (made.isInitialized()) inner.value else null

    override val replayCache: List<T> get() = inner.replayCache

    override suspend fun collect(collector: FlowCollector<T>): Nothing {
        if (!made.isInitialized()) withContext(makeOn) { inner }
        inner.collect(collector)
    }
}

/** Null only for a [FirstUseStateFlow] that is not made yet. */
internal fun <T> StateFlow<T>.valueIfKnown(): T? = if (this is FirstUseStateFlow<T>) valueIfMade else value
