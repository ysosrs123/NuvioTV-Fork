package com.nuvio.tv.livetv.tvheadend

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal data class HtspLiveState(
    val timeshift: Boolean = false,
    val earliest: Long? = null,
    val latest: Long? = null,
    val behindLive: Long = 0,
    val error: String? = null
) {
    val canSeek get() = timeshift && earliest != null && latest != null && latest > earliest
}

internal class HtspLiveSession(private val server: TvheadendServer, private val channel: TvheadendChannel) : Closeable {
    private val connection = HtspConnection(server)
    private val closed = AtomicBoolean()
    private val _state = MutableStateFlow(HtspLiveState())
    val state = _state.asStateFlow()
    private var description = emptyList<Any?>()
    private var muxer: HtspTransportStream? = null
    private val pending = AtomicReference<CompletableDeferred<Boolean>?>(null)
    private val queue = LinkedBlockingQueue<ByteArray>(256)
    private var queueBytes = 0
    private val queueLock = Any()
    private val subscription = "subscriptionId" to 1
    @Volatile private var lastPayloadAt = System.nanoTime()
    @Volatile private var graceUntil = 0L

    fun run() {
        try {
            connection.open()
            val fields = buildList {
                add(subscription)
                add("channelId" to HtspConnection.shortId(channel.id))
                add("timeshiftPeriod" to 7200)
                add("queueDepth" to 2_000_000)
                if (server.htspProfile.isNotBlank()) add("profile" to server.htspProfile)
            }
            val reply = connection.call("subscribe", *fields.toTypedArray(), onMessage = ::process)
            _state.value = _state.value.copy(timeshift = connection.timeshift && (reply.number("timeshiftPeriod") ?: 0L) > 0L)
            connection.startStreaming()
            while (!closed.get()) process(connection.read())
        } catch (e: Exception) {
            if (!closed.get()) {
                val message = (e as? IOException)?.message?.takeIf { it.startsWith("Tvheadend") }
                _state.value = _state.value.copy(error = message ?: "Tvheadend live playback disconnected.")
            }
        } finally {
            close()
        }
    }

    fun speed(paused: Boolean) {
        if (state.value.timeshift && !closed.get()) {
            if (!paused) lastPayloadAt = System.nanoTime()
            connection.send("subscriptionSpeed", subscription, "speed" to if (paused) 0 else 100)
        }
    }

    fun checkPlaybackTimeout() {
        val now = System.nanoTime()
        if (!closed.get() && now > graceUntil && now - lastPayloadAt > TimeUnit.SECONDS.toNanos(30)) {
            _state.value = state.value.copy(error = "Tvheadend stopped sending video or audio. Retry to reconnect.")
            close()
        }
    }

    suspend fun skip(deltaUs: Long): Boolean {
        val status = state.value
        val start = status.earliest ?: return false
        val end = status.latest ?: return false
        if (!status.canSeek || closed.get()) return false
        // Keep a little distance from the live boundary. Some server releases send the entire
        // remaining buffer in one burst when asked to jump all the way to the live edge.
        val position = (end - status.behindLive).coerceIn(start, end)
        val target = (position + deltaUs).coerceIn(start, (end - 1_000_000L).coerceAtLeast(start))
        if (target == position) return false
        val done = CompletableDeferred<Boolean>()
        if (!pending.compareAndSet(null, done)) return false
        return try {
            withContext(Dispatchers.IO) { connection.send("subscriptionSkip", subscription, "absolute" to 1, "time" to target) }
            withTimeoutOrNull(4_000) { done.await() }?.also { lastPayloadAt = System.nanoTime() } ?: run {
                _state.value = state.value.copy(error = "Tvheadend did not confirm the seek. Retry playback to reconnect.")
                close()
                false
            }
        } finally {
            pending.compareAndSet(done, null)
        }
    }

    fun readPacket(): ByteArray {
        while (!closed.get() && !Thread.currentThread().isInterrupted) {
            val packet = queue.poll(500, TimeUnit.MILLISECONDS) ?: continue
            synchronized(queueLock) { queueBytes = (queueBytes - packet.size).coerceAtLeast(0) }
            return packet
        }
        throw IOException(state.value.error ?: "Tvheadend closed the live stream.")
    }

    private fun process(message: HtspMessage) {
        if (message.number("seq") != null) {
            if (message["error"] != null || message.number("noaccess") == 1L) pending.get()?.complete(false)
            return
        }
        if (message.number("subscriptionId") != 1L) return
        when (message["method"]) {
            "subscriptionGrace" -> graceUntil = System.nanoTime() + TimeUnit.SECONDS.toNanos((message.number("graceTimeout") ?: 0).coerceIn(0, 180))
            "subscriptionStart" -> {
                description = message["streams"] as? List<*> ?: emptyList<Any>()
                muxer = HtspTransportStream(description)
            }
            "subscriptionStatus" -> {
                val error = message["subscriptionError"] ?: return
                throw IOException(if (error == "noFreeAdapter") "Tvheadend has no free tuner for this channel."
                    else "Tvheadend could not tune this channel ($error).")
            }
            "subscriptionStop" -> throw IOException("Tvheadend ended the channel subscription.")
            "timeshiftStatus" -> _state.value = _state.value.copy(
                earliest = message.number("start"), latest = message.number("end"),
                behindLive = kotlin.math.abs(message.number("shift") ?: 0L))
            "subscriptionSkip" -> {
                val success = message.number("error") != 1L
                if (success && description.isNotEmpty()) {
                    synchronized(queueLock) { queue.clear(); queueBytes = 0 }
                    muxer = HtspTransportStream(description)
                }
                pending.get()?.complete(success)
            }
            "muxpkt" -> muxer?.packet(message)?.let { packet ->
                lastPayloadAt = System.nanoTime()
                synchronized(queueLock) {
                    if (queueBytes + packet.size > 10 * 1024 * 1024 || !queue.offer(packet)) {
                        // Recover at the next video keyframe instead of buffering an unlimited burst.
                        queue.clear()
                        queueBytes = 0
                        muxer?.resyncAfterDrop()
                    } else queueBytes += packet.size
                }
            }
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            pending.getAndSet(null)?.complete(false)
            synchronized(queueLock) { queue.clear(); queueBytes = 0 }
            connection.close()
        }
    }
}

@OptIn(UnstableApi::class)
internal class HtspLiveDataSource(private val session: HtspLiveSession) : BaseDataSource(true) {
    private var uri: Uri? = null
    private var packet = ByteArray(0)
    private var offset = 0

    override fun open(dataSpec: DataSpec): Long {
        if (dataSpec.position != 0L) throw IOException("Tvheadend live streams require a timeshift seek.")
        transferInitializing(dataSpec)
        uri = dataSpec.uri
        transferStarted(dataSpec)
        return C.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (this.offset == packet.size) {
            packet = try {
                session.readPacket()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw java.io.InterruptedIOException()
            }
            this.offset = 0
        }
        val count = minOf(length, packet.size - this.offset)
        packet.copyInto(buffer, offset, this.offset, this.offset + count)
        this.offset += count
        bytesTransferred(count)
        return count
    }

    override fun getUri(): Uri? = uri
    override fun close() {
        if (uri != null) transferEnded()
        uri = null
        packet = ByteArray(0)
        offset = 0
    }
}

@OptIn(UnstableApi::class)
internal class HtspRecordingSession(private val server: TvheadendServer) : Closeable {
    private var connection: HtspConnection? = null
    private var closed = false

    @Synchronized
    fun connect(): HtspConnection {
        if (closed) throw IOException("Tvheadend recording session closed.")
        connection?.close()
        return HtspConnection(server).also { connection = it }
    }

    @Synchronized
    fun release(htsp: HtspConnection) {
        if (connection === htsp) connection = null
        htsp.close()
    }

    @Synchronized
    override fun close() {
        closed = true
        connection?.close()
        connection = null
    }
}

@OptIn(UnstableApi::class)
internal class HtspGrowingRecording(
    private val session: HtspRecordingSession,
    private val entry: TvheadendDvrEntry
) : BaseDataSource(true) {
    private var connection: HtspConnection? = null
    private var uri: Uri? = null
    private var fileId = 0L
    private var position = 0L
    private var remaining = C.LENGTH_UNSET.toLong()
    private var packet = ByteArray(0)
    private var packetOffset = 0

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        val htsp = session.connect()
        connection = htsp
        try {
            htsp.open()
            val reply = htsp.call("fileOpen", "file" to "dvrfile/${HtspConnection.shortId(entry.id)}")
            fileId = reply.number("id") ?: throw IOException("Tvheadend did not open the recording.")
            position = dataSpec.position
            remaining = dataSpec.length
            uri = dataSpec.uri
            transferStarted(dataSpec)
            return remaining
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val htsp = connection ?: throw IOException("Tvheadend recording connection closed.")
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (packetOffset == packet.size) {
            val request = if (remaining < 0) 256 * 1024L else minOf(remaining, 256 * 1024L)
            packet = htsp.call("fileRead", "id" to fileId, "size" to request, "offset" to position)["data"] as? ByteArray
                ?: throw IOException("Tvheadend did not return recording data.")
            packetOffset = 0
            if (packet.isNotEmpty()) break
            if (System.currentTimeMillis() / 1000 > entry.stop + 300) return C.RESULT_END_OF_INPUT
            if (System.nanoTime() > until) throw SocketTimeoutException("Tvheadend recording is not receiving data.")
            try { Thread.sleep(400) } catch (_: InterruptedException) { throw java.io.InterruptedIOException() }
        }
        val count = minOf(length, packet.size - packetOffset)
        packet.copyInto(buffer, offset, packetOffset, packetOffset + count)
        packetOffset += count
        position += count
        if (remaining >= 0) remaining -= count
        bytesTransferred(count)
        return count
    }

    override fun getUri(): Uri? = uri
    override fun close() {
        connection?.let(session::release)
        connection = null
        if (uri != null) transferEnded()
        uri = null
        packet = ByteArray(0)
        packetOffset = 0
    }
}
