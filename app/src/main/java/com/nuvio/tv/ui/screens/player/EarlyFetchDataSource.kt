package com.nuvio.tv.ui.screens.player

import android.net.Uri
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.ByteBufferDataReader
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicReference

/** The link leads to another file than the one whose start was fetched early, so the film has to be opened afresh. */
internal class EarlyFetchFileChanged : IOException("The link leads to a file of another length")

/**
 * The film on one connection, with its first 256 KB and last 4 MB from the early fetch where they are held. The server
 * is asked from the first byte that isn't. A request with an end, other headers or a place in between goes straight on.
 */
@OptIn(UnstableApi::class)
internal class EarlyFetchDataSource private constructor(private val shared: Factory) : DataSource, ByteBufferDataReader {

    private val listeners = mutableListOf<TransferListener>()
    private var spec: DataSpec? = null
    private var window: PrefetchWindowStore.Window? = null
    private var server: DataSource? = null
    private var position = 0L
    private var scratch: ByteArray? = null

    private var openedFromMemory = false

    /** Such a read says nothing about the server's speed. */
    var lastReadFromMemory = false
        private set

    override fun addTransferListener(transferListener: TransferListener) {
        listeners += transferListener
        server?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        spec = dataSpec
        position = dataSpec.position
        lastReadFromMemory = false
        val held = heldFor(dataSpec)
        window = held
        openedFromMemory = held != null
        if (held == null) return openServer(dataSpec)
        shared.film.set(Film(dataSpec.uri.toString(), held.total))
        shared.onHeld(held)
        listeners.forEach { it.onTransferInitializing(this, dataSpec, false) }
        listeners.forEach { it.onTransferStart(this, dataSpec, false) }
        return held.total - position
    }

    private fun heldFor(dataSpec: DataSpec): PrefetchWindowStore.Window? {
        if (dataSpec.httpMethod != DataSpec.HTTP_METHOD_GET || dataSpec.length != C.LENGTH_UNSET.toLong()) return null
        val identity = PlaybackPrewarmIdentity.from(
            dataSpec.uri.toString(), shared.requestHeaders, dataSpec.httpRequestHeaders
        ) ?: return null
        return peekOrJoin(dataSpec.uri, dataSpec.position, identity)
    }

    /** What is held at [at], after waiting for the running fetch that covers it. */
    private fun peekOrJoin(uri: Uri, at: Long, identity: PlaybackPrewarmIdentity): PrefetchWindowStore.Window? {
        PrefetchWindowStore.peek(uri, at, identity)?.let { return it }
        val join = shared.join ?: return null
        val total = shared.lengthOf(uri)
        when {
            at < PlaybackPrewarmCoordinator.HEAD_BYTES -> join(identity, true)
            total != null && at >= total - PlaybackPrewarmCoordinator.TAIL_BYTES -> join(identity, false)
            else -> return null
        }
        return PrefetchWindowStore.peek(uri, at, identity)
    }

    /** A server that allows one connection gets the next request only once the end of the file is there. */
    private fun awaitEnd(open: DataSpec) {
        val join = shared.join ?: return
        PlaybackPrewarmIdentity.from(open.uri.toString(), shared.requestHeaders, open.httpRequestHeaders)?.let { join(it, false) }
    }

    private fun openServer(dataSpec: DataSpec): Long {
        val source = shared.upstream.createDataSource().also { listeners.forEach(it::addTransferListener) }
        server = source
        val startedAtMs = SystemClock.elapsedRealtime()
        val length = source.open(dataSpec)
        shared.onServerOpened(SystemClock.elapsedRealtime() - startedAtMs)
        val expected = shared.lengthOf(dataSpec.uri)
        val open = dataSpec.length == C.LENGTH_UNSET.toLong()
        if (open && expected != null && length != C.LENGTH_UNSET.toLong() && dataSpec.position + length != expected) {
            shared.film.set(null)
            PrefetchWindowStore.clear()
            throw EarlyFetchFileChanged()
        }
        return length
    }

    /** True while bytes come from memory; at the end of the window the server goes on from there. */
    private fun atMemory(): Boolean {
        val held = window
        if (held != null) {
            if (position < held.end) return true
            window = null
            val open = checkNotNull(spec)
            listeners.forEach { it.onTransferEnd(this, open, false) }
            if (position < held.total) {
                awaitEnd(open)
                openServer(open.subrange(position - open.position))
            }
        }
        lastReadFromMemory = false
        return false
    }

    private fun tookFromMemory(count: Int): Int {
        position += count
        lastReadFromMemory = true
        val open = checkNotNull(spec)
        listeners.forEach { it.onBytesTransferred(this, open, false, count) }
        return count
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (atMemory()) {
            val held = checkNotNull(window)
            val count = minOf(length.toLong(), held.end - position).toInt()
            System.arraycopy(held.bytes, (position - held.start).toInt(), buffer, offset, count)
            return tookFromMemory(count)
        }
        return (server ?: return endOrNotOpen()).read(buffer, offset, length)
    }

    override fun supportsByteBufferRead(): Boolean = true

    override fun read(buffer: ByteBuffer, length: Int): Int {
        if (length == 0) return 0
        if (atMemory()) {
            val held = checkNotNull(window)
            val count = minOf(length.toLong(), held.end - position).toInt()
            buffer.put(held.bytes, (position - held.start).toInt(), count)
            return tookFromMemory(count)
        }
        val source = server ?: return endOrNotOpen()
        if (source is ByteBufferDataReader && source.supportsByteBufferRead()) return source.read(buffer, length)
        val array = scratch ?: ByteArray(SCRATCH_BYTES).also { scratch = it }
        val read = source.read(array, 0, minOf(length, array.size))
        if (read > 0) buffer.put(array, 0, read)
        return read
    }

    private fun endOrNotOpen(): Int = if (openedFromMemory) C.RESULT_END_OF_INPUT else throw IOException("Not open")

    override fun getUri(): Uri? = server?.uri ?: window?.servedFrom ?: spec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = server?.responseHeaders ?: emptyMap()

    override fun close() {
        val held = window
        window = null
        openedFromMemory = false
        val source = server
        server = null
        if (held != null) spec?.let { open -> listeners.forEach { it.onTransferEnd(this, open, false) } }
        source?.close()
    }

    /**
     * One per player build. [onHeld] gets each window the film is served from, [onServerOpened] how long the server
     * took to answer each request, without the wait for the early fetch before it. [join] waits for an early fetch that is still running.
     */
    class Factory(
        internal val upstream: DataSource.Factory,
        internal val requestHeaders: Map<String, String>,
        internal val onHeld: (PrefetchWindowStore.Window) -> Unit = {},
        internal val onServerOpened: (Long) -> Unit = {},
        internal val join: ((PlaybackPrewarmIdentity, head: Boolean) -> Unit)? = null
    ) : DataSource.Factory {
        /** The film whose bytes were served from memory; another file through this factory is none of its business. */
        internal val film = AtomicReference<Film?>()

        internal fun lengthOf(uri: Uri): Long? = film.get()?.takeIf { it.address == uri.toString() }?.length

        override fun createDataSource(): DataSource = EarlyFetchDataSource(this)
    }

    internal class Film(val address: String, val length: Long)

    companion object {
        /** The link did answer in this start, only before the player was built: a later refusal is judged by that. */
        fun noteEarlyAnswer(held: PrefetchWindowStore.Window, refusals: RefusalWatch) = refusals.onAnswer(
            code = 206, hadRange = true, nowMs = SystemClock.elapsedRealtime(), url = held.servedFrom?.toString(),
            rangeStart = held.start, answerLength = held.total
        )

        private const val SCRATCH_BYTES = 64 * 1024

        /** The longest wait for one piece of a running fetch. */
        const val JOIN_LIMIT_MS = 4_000L

        /**
         * 0 until measured on a box; `adb shell setprop debug.arc.earlyfetch 1` reads what is held from the next film
         * on, 2 also waits for a fetch that is still running, 3 also starts one when Next is pressed.
         */
        const val LEVEL = 0

        private fun level(): Int = runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                .invoke(null, "debug.arc.earlyfetch") as? String
        }.getOrNull()?.toIntOrNull() ?: LEVEL

        fun isOn(): Boolean = level() >= 1

        fun joins(): Boolean = level() >= 2

        fun warmsOnNext(): Boolean = level() >= 3

        /** Only links the early fetch asks for: not a box's own engine, a server at home, Usenet, a media server or a list. */
        fun applies(on: Boolean, loopback: Boolean, mediaServer: Boolean, slowStart: Boolean, adaptive: Boolean): Boolean =
            on && !loopback && !mediaServer && !slowStart && !adaptive
    }
}
