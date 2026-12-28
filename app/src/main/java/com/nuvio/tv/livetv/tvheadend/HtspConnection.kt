package com.nuvio.tv.livetv.tvheadend

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

internal typealias HtspMessage = Map<String, Any>

internal fun HtspMessage.number(key: String): Long? = this[key] as? Long

internal object HtspWire {
    private const val MAX_FRAME = 8 * 1024 * 1024

    fun read(input: DataInputStream): HtspMessage {
        val size = input.readInt()
        if (size !in 0..MAX_FRAME) throw IOException("Invalid Tvheadend frame size.")
        val data = ByteArray(size).also(input::readFully)
        return fields(ByteBuffer.wrap(data), false, 0).toMap()
    }

    fun write(output: DataOutputStream, values: HtspMessage) {
        val bytes = ByteArrayOutputStream()
        val body = DataOutputStream(bytes)
        values.forEach { (key, value) ->
            val name = key.toByteArray(Charsets.UTF_8)
            require(name.size in 1..255)
            val (type, data) = when (value) {
                is String -> 3 to value.toByteArray(Charsets.UTF_8)
                is ByteArray -> 4 to value
                is Number -> {
                    val n = value.toLong()
                    val count = (64 - java.lang.Long.numberOfLeadingZeros(n) + 7) / 8
                    2 to ByteArray(count) { (n ushr (8 * it)).toByte() }
                }
                else -> error("Unsupported Tvheadend request field")
            }
            body.writeByte(type)
            body.writeByte(name.size)
            body.writeInt(data.size)
            body.write(name)
            body.write(data)
        }
        output.writeInt(bytes.size())
        bytes.writeTo(output)
        output.flush()
    }

    private fun fields(input: ByteBuffer, list: Boolean, depth: Int): List<Pair<String, Any>> {
        if (depth > 20) throw IOException("Tvheadend message is nested too deeply.")
        val output = ArrayList<Pair<String, Any>>()
        while (input.hasRemaining()) {
            if (input.remaining() < 6) throw IOException("Incomplete Tvheadend field.")
            val type = input.get().toInt() and 255
            val names = input.get().toInt() and 255
            val size = input.int
            if (names > input.remaining() || size !in 0..(input.remaining() - names) || list != (names == 0))
                throw IOException("Invalid Tvheadend field bounds.")
            val name = ByteArray(names).also(input::get).toString(Charsets.UTF_8)
            val next = input.position() + size
            val part = input.slice().apply { limit(size) }
            val value = when (type) {
                1 -> fields(part, false, depth + 1).toMap()
                2 -> {
                    if (size > 8) throw IOException("Invalid Tvheadend integer.")
                    var number = 0L
                    repeat(size) { number = number or ((part.get().toLong() and 255L) shl (8 * it)) }
                    number
                }
                3 -> ByteArray(size).also(part::get).toString(Charsets.UTF_8)
                4, 8 -> ByteArray(size).also(part::get)
                5 -> fields(part, true, depth + 1).map { it.second }
                6 -> if (size == 8) part.double else null
                7 -> if (size == 1 && part.get().toInt() != 0) 1L else 0L
                else -> null
            }
            input.position(next)
            if (value != null) output.add(name to value)
            if (output.size > 100_000) throw IOException("Too many Tvheadend fields.")
        }
        return output
    }
}

internal class HtspConnection(private val server: TvheadendServer) : Closeable {
    private val socket = Socket()
    private lateinit var input: DataInputStream
    private lateinit var output: DataOutputStream
    private val sequence = AtomicInteger()
    private val sendLock = Any()
    var timeshift = false
        private set

    fun open() {
        socket.connect(InetSocketAddress(server.address.host, server.htspPort), 8_000)
        socket.soTimeout = 15_000
        socket.tcpNoDelay = true
        input = DataInputStream(BufferedInputStream(socket.getInputStream(), 64 * 1024))
        output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
        val hello = call("hello", "htspversion" to 42, "clientname" to "Nuvio ReSeq", "clientversion" to "1.0")
        val version = hello.number("htspversion") ?: throw IOException("Tvheadend did not report its HTSP version.")
        timeshift = version >= 9 && (hello["servercapability"] as? List<*>)?.contains("timeshift") == true
        if (server.username.isNotBlank()) {
            val challenge = hello["challenge"] as? ByteArray ?: throw IOException("Tvheadend did not provide an authentication challenge.")
            val digest = MessageDigest.getInstance("SHA-1").apply { update(server.password.toByteArray(Charsets.UTF_8)) }.digest(challenge)
            call("authenticate", "username" to server.username, "digest" to digest)
        }
    }

    fun call(method: String, vararg fields: Pair<String, Any>, onMessage: (HtspMessage) -> Unit = {}): HtspMessage {
        val request = send(method, *fields)
        do {
            val reply = read()
            if (reply.number("seq") == request.toLong()) {
                checkReply(reply)
                return reply
            }
            onMessage(reply)
        } while (true)
    }

    fun send(method: String, vararg fields: Pair<String, Any>): Int = synchronized(sendLock) {
        val id = sequence.incrementAndGet()
        HtspWire.write(output, mapOf(*fields) + mapOf("method" to method, "seq" to id))
        id
    }

    fun read(): HtspMessage = HtspWire.read(input)

    fun startStreaming() { socket.soTimeout = 0 }

    override fun close() { socket.close() }

    companion object {
        fun checkReply(message: HtspMessage) {
            if (message.number("noaccess") == 1L) throw IOException("Tvheadend denied HTSP access. Check the login and HTSP permissions.")
            if (message["error"] is String) throw IOException("Tvheadend rejected the HTSP request.")
        }

        fun shortId(uuid: String): Long {
            val compact = uuid.replace("-", "")
            require(compact.length == 32)
            return (0 until 4).sumOf { index -> compact.substring(index * 2, index * 2 + 2).toLong(16) shl (index * 8) } and 0x7fffffff
        }
    }
}
