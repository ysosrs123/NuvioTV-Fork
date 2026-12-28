package com.nuvio.tv.core.share

import fi.iki.elonen.NanoHTTPD
import java.io.IOException
import java.io.InputStream
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Call
import okhttp3.Request
import okhttp3.Response as Reply

/** One transfer in the app's count of connections per service. */
interface ShareSlot {
    fun moveTo(url: String)
    fun refused()
    fun close()
}

/** The way out to the film's source, and the count its connections go into. */
interface ShareOrigin {
    fun client(source: ShareSource): Call.Factory
    fun slot(url: String): ShareSlot?
}

/** [refused]: the service turned the last transfer away for being one too many. */
data class ShareUse(val watching: Int = 0, val refused: Boolean = false)

/**
 * Hands one film on to devices on the home network, for links only the box gives out. The film's own address and
 * headers stay on the box. Once ended it only says so, for [LINGER_MILLIS], and then closes by itself.
 */
class FilmShareServer private constructor(
    private val host: String,
    port: Int,
    film: SharedFilm,
    look: FilmShareLook,
    address: ShareAddress,
    private val origin: ShareOrigin,
    lifeMillis: Long,
    private val now: () -> Long,
    private val onHomeNetwork: (String?) -> Boolean,
    private val stallCheckMillis: Long,
    private val log: (String) -> Unit,
) : NanoHTTPD(host, port) {
    enum class End { STOPPED, TIME, UNUSED, GONE, OWNER }

    private class Shown(val film: SharedFilm, val look: FilmShareLook, val copy: Copy)

    /**
     * One file of the film. A device that reads one goes on with it when another is offered, so each has links of its own
     * and nothing changes in the middle of a film.
     */
    private class Copy(val number: Int, @Volatile var address: ShareAddress?) {
        val size = AtomicLong(-1)
        /** The source whose start has been looked at and is a film. */
        @Volatile var checked: ShareSource? = null
        val id: String get() = "$ID$number"
    }

    private val random = SecureRandom()
    private val token = secret(12)
    private val signer = ShareLinkSigner(random)
    private val short = ShareShortAddress(random)
    private val clock = ScheduledThreadPoolExecutor(1) { task -> Thread(task, "FilmShareClock").apply { isDaemon = true } }.apply { removeOnCancelPolicy = true }
    private val runner = ShareRunner(ShareConnectionLimiter(MAX_CLIENTS, MAX_CLIENTS_PER_DEVICE), CONNECTION_DEADLINE_MILLIS, clock)
    private val requests = ShareRateLimiter(REQUESTS_PER_MINUTE, 60_000L, now)
    private val places = Semaphore(MAX_TRANSFERS)
    private val transfers = ConcurrentHashMap.newKeySet<Transfer>()
    private val lastByDevice = ConcurrentHashMap<String, Long>()
    private val highest = AtomicInteger(0)
    private val turnedAway = AtomicInteger(0)
    private val copies = CopyOnWriteArrayList(listOf(Copy(0, address)))

    @Volatile private var shown = Shown(film, look, copies.first())
    private val latestEnd = now() + LONGEST_MILLIS
    @Volatile private var endsAt = now() + lifeMillis
    @Volatile private var lastUse = now()
    @Volatile private var lastRead = now()
    @Volatile private var everRead = false
    private val over = AtomicBoolean(false)
    @Volatile private var closesAt = Long.MAX_VALUE
    private val currentUse = MutableStateFlow(ShareUse())

    val use: StateFlow<ShareUse> = currentUse.asStateFlow()
    val ended: Boolean get() = over.get()
    val openTransfers: Int get() = MAX_TRANSFERS - places.availablePermits()
    internal val openConnections: Int get() = runner.open
    internal val heldAddresses: Int get() = copies.count { it.address != null }

    /** Called once, from any thread. */
    @Volatile var onEnd: () -> Unit = {}

    private val base: String get() = "http://$host:$listeningPort"
    val pageUrl: String get() = "$base/f/$token/"
    val shortAddress: String get() = "$host:$listeningPort/w/${short.code}"
    private fun signed(name: String, id: String = ID): String = "$pageUrl$name?" + signer.query(id, (latestEnd + 999) / 1000)

    init { setAsyncRunner(runner) }

    /** The running share with the film's place of now. */
    fun show(film: SharedFilm, look: FilmShareLook) {
        shown = Shown(film, look, shown.copy)
        lastUse = now()
    }

    /**
     * Hands out the file behind [address] from now on, under the same page and short address. False, and everything as
     * before, when it can't be read. Asks the source, so not for the main thread.
     */
    @Synchronized fun offer(film: SharedFilm, look: FilmShareLook, address: ShareAddress): Boolean {
        if (ended) return false
        val known = copies.firstOrNull { it.address === address }
        val copy = known ?: Copy(copies.last().number + 1, address)
        if (known == null && !canBeRead(copy)) return false
        if (known == null) copies += copy
        if (ended) {
            // The end may have come before the copy was in the list.
            copy.address = null
            return false
        }
        shown = Shown(film, look, copy)
        lastUse = now()
        return !ended
    }

    private fun canBeRead(copy: Copy): Boolean {
        if (!places.tryAcquire()) return false
        val transfer = Transfer("")
        transfers += transfer
        return try {
            open(transfer, copy, "bytes=0-${ShareContent.LOOK_BYTES - 1}")?.let(::isFound) == true
        } catch (_: Exception) {
            false
        } finally {
            transfer.close()
        }
    }

    fun lastsFor(millis: Long): Boolean = !ended && endsAt - now() >= millis

    /** Moves the end to [millis] from now where that is later, never past six hours from the start. Links stay good. */
    fun lastAtLeast(millis: Long) {
        endsAt = maxOf(endsAt, minOf(now() + millis, latestEnd))
    }

    fun readWithin(millis: Long): Boolean = now() - lastRead <= millis

    /** A device has read the film within the time a pause may take. */
    fun inUse(): Boolean = !ended && everRead && readWithin(UNUSED_MILLIS)

    /** Ends the share when its time is up or nobody uses it. True while it goes on. */
    fun check(): Boolean {
        if (ended) return false
        val time = now()
        when {
            time >= endsAt -> end(End.TIME)
            time - lastUse >= UNUSED_MILLIS -> end(End.UNUSED)
            else -> return true
        }
        return false
    }

    /** The player went on to something else or closed. */
    fun recheckFilm() {
        if (!ended && shown.copy.address?.current() == null) end(End.GONE)
    }

    fun end(reason: End) {
        if (!over.compareAndSet(false, true)) return
        closesAt = now() + LINGER_MILLIS
        copies.forEach { it.address = null }
        transfers.toList().forEach { it.cancel() }
        runner.closeStreams()
        currentUse.value = ShareUse()
        log("share ended (${reason.name.lowercase()}), transfers at once ${highest.get()}, turned away ${turnedAway.get()}")
        onEnd()
    }

    override fun stop() {
        end(End.STOPPED)
        super.stop()
    }

    private fun tick() {
        if (check()) refreshUse()
        if (ended && now() >= closesAt) Thread({ stop() }, "FilmShareStop").apply { isDaemon = true }.start()
    }

    override fun useGzipWhenAccepted(r: Response): Boolean = false

    override fun createClientHandler(finalAccept: Socket, inputStream: InputStream): ClientHandler =
        super.createClientHandler(finalAccept, inputStream).also { runner.arrives(it, finalAccept.inetAddress?.hostAddress.orEmpty()) }

    /** The web server sends a page's body for HEAD too, so that connection can't be used again. */
    override fun serve(session: IHTTPSession): Response =
        respond(session).also { if (session.method == Method.HEAD) it.closeConnection(true) }

    private fun respond(session: IHTTPSession): Response {
        val device = session.remoteIpAddress.orEmpty()
        if (!onHomeNetwork(device)) return text(Response.Status.FORBIDDEN, "Forbidden").last()
        // A web page that has pointed its own name at this box.
        if (session.headers["host"]?.trim().let { it != null && it != "$host:$listeningPort" && it != host }) return text(Response.Status.FORBIDDEN, "Forbidden").last()
        if (!requests.allow(device)) return text(Response.Status.TOO_MANY_REQUESTS, "Too many requests").last()
        val head = session.method == Method.HEAD
        if (!head && session.method != Method.GET) return text(Response.Status.METHOD_NOT_ALLOWED, "Method not allowed").last()
        val browser = session.headers["accept"]?.contains("text/html", ignoreCase = true) == true
        if (!check()) return hasEnded(browser)
        SHORT.matchEntire(session.uri)?.let { return typed(it.groupValues[1], device, browser) }
        val path = PATH.matchEntire(session.uri) ?: return text(Response.Status.NOT_FOUND, "Not found")
        if (!ShareLinkSigner.sameText(path.groupValues[1], token)) return hasEnded(browser)
        val name = path.groupValues[2]
        if (name.isEmpty()) {
            lastUse = now()
            return page()
        }
        val number = FILE.matchEntire(name)?.groupValues?.get(1)
        if (number == null && name !in LISTS && !SUBTITLES.matches(name)) return text(Response.Status.NOT_FOUND, "Not found")
        val copy = number?.let { asked -> copies.firstOrNull { it.number.toString() == asked.ifEmpty { "0" } } ?: return text(Response.Status.NOT_FOUND, "Not found") }
        if (!signer.verify(copy?.id ?: ID, session.parameters["e"]?.singleOrNull(), session.parameters["t"]?.singleOrNull(), now() / 1000)) return hasEnded(browser)
        lastUse = now()
        return when {
            copy != null -> transfer(copy, session.headers["range"]?.trim()?.takeIf(RANGE::matches), device, head, browser)
            name in LISTS -> playlist(fromHere = name == PLAYLIST)
            else -> subtitles()
        }
    }

    private fun typed(code: String, device: String, browser: Boolean): Response {
        val words = shown.look.words
        return when (short.check(code, device)) {
            ShareShortAddress.Result.FOUND -> {
                lastUse = now()
                if (browser) text(Response.Status.REDIRECT_SEE_OTHER, "").also { it.addHeader("Location", pageUrl) } else playlist()
            }
            ShareShortAddress.Result.BLOCKED -> message(Response.Status.TOO_MANY_REQUESTS, browser, words.wrongTitle, words.blockedText)
            ShareShortAddress.Result.WRONG -> message(Response.Status.NOT_FOUND, browser, words.wrongTitle, words.wrongText)
        }
    }

    private fun hasEnded(browser: Boolean): Response =
        shown.look.words.let { message(Response.Status.FORBIDDEN, browser, it.endedTitle, it.endedText) }

    private fun message(status: Response.Status, browser: Boolean, title: String, words: String): Response =
        if (browser) html(status) { FilmSharePage.message(shown.look, title, words, it) } else text(status, title)

    private fun filmLink(shown: Shown): String {
        val number = shown.copy.number.takeIf { it > 0 }?.toString().orEmpty()
        return signed("film$number" + shown.film.extension?.let { ".$it" }.orEmpty(), shown.copy.id)
    }

    private fun page(): Response = shown.let { current ->
        val links = SharePageLinks(
            film = filmLink(current), playlist = signed(PLAYLIST), fromStart = signed(FROM_START),
            subtitles = (current.film.tracks.subtitle as? ShareSubtitle.Text)?.let { signed("subtitles." + it.extension) }
        )
        html(Response.Status.OK) { FilmSharePage.html(current.film, current.look, links, it) }
    }

    private fun playlist(fromHere: Boolean = true): Response {
        val current = shown
        val body = buildString {
            append("#EXTM3U\n#EXTINF:-1,").append(current.film.title.replace(LINE_BREAKS, " ")).append('\n')
            current.film.startSeconds?.takeIf { fromHere }?.let { append("#EXTVLCOPT:start-time=").append(it).append('\n') }
            current.film.tracks.vlcOptions().forEach { append("#EXTVLCOPT:").append(it).append('\n') }
            append(filmLink(current)).append('\n')
        }
        return newFixedLengthResponse(Response.Status.OK, "audio/x-mpegurl; charset=utf-8", body).guarded()
    }

    private fun subtitles(): Response {
        val subtitle = shown.film.tracks.subtitle as? ShareSubtitle.Text ?: return text(Response.Status.NOT_FOUND, "Not found")
        val bytes = subtitle.text.toByteArray()
        return newFixedLengthResponse(Response.Status.OK, "application/octet-stream", bytes.inputStream(), bytes.size.toLong()).guarded()
    }

    /** One request to the source on behalf of a device. Closing it gives back everything it holds, once. */
    private inner class Transfer(val device: String) {
        private val finished = AtomicBoolean(false)
        private val calls = ShareCalls()
        private var reply: Reply? = null
        private var slot: ShareSlot? = null
        @Volatile var lastRead = now()
        /** The last answer was a page or a playlist. */
        var notOneFile = false

        fun ask(source: ShareSource, range: String?): Reply? {
            letGo()
            notOneFile = false
            return try {
                val request = Request.Builder().url(source.url).tag(ShareCalls::class.java, calls).apply {
                    source.headers.forEach { (name, value) -> if (!name.equals("Range", ignoreCase = true)) header(name, value) }
                    header("Accept-Encoding", "identity")
                    range?.let { header("Range", it) }
                }.build()
                val next = origin.client(source).newCall(request)
                val counted = origin.slot(source.url)
                synchronized(this) { slot = counted }
                calls.add(next)
                if (ended || finished.get()) calls.cancel()
                next.execute().also {
                    synchronized(this) { reply = it }
                    counted?.moveTo(it.request.url.toString())
                    if (it.code == 429) counted?.refused()
                }
            } catch (_: Exception) {
                null
            }
        }

        fun cancel() = calls.cancel()

        fun letGo() {
            val (oldReply, oldSlot) = synchronized(this) { (reply to slot).also { reply = null; slot = null } }
            try { oldReply?.close() } catch (_: Exception) { } finally { oldSlot?.close() }
        }

        fun close() {
            if (!finished.compareAndSet(false, true)) return
            try { letGo() } finally {
                transfers -= this
                places.release()
                refreshUse()
            }
        }
    }

    private fun transfer(copy: Copy, range: String?, device: String, head: Boolean, browser: Boolean): Response {
        if (!places.tryAcquire()) {
            log("transfer turned away, ${turnedAway.incrementAndGet()} so far")
            return text(Response.Status.SERVICE_UNAVAILABLE, "Busy").last().also { it.addHeader("Retry-After", "15") }
        }
        val transfer = Transfer(device)
        transfers += transfer
        val count = transfers.size
        if (count > highest.getAndAccumulate(count, ::maxOf)) log("transfers at once $count")
        var handedOver = false
        try {
            runner.allow(OPENING_MILLIS, transfer::cancel)
            val reply = open(transfer, copy, range)
            if (ended) return hasEnded(browser).last()
            if (reply == null) return text(Response.Status.SERVICE_UNAVAILABLE, "The film could not be opened. Open it on the TV again.").last()
            val response = answer(reply, transfer, head)
            if (head || reply.code == 416) return response
            handedOver = true
            lastByDevice[device] = now()
            refreshUse()
            runner.stream(stallCheckMillis) { (now() - transfer.lastRead > STALLED_MILLIS).also { if (it) transfer.cancel() } }
            if (ended) {
                transfer.close()
                return hasEnded(browser).last()
            }
            return response
        } catch (_: Exception) {
            handedOver = false
            return text(Response.Status.SERVICE_UNAVAILABLE, "The film could not be opened").last()
        } finally {
            if (!handedOver) transfer.close()
        }
    }

    /** Asks for the address again, once, when the link has run out, the source can't be reached or it is another file. */
    private fun open(transfer: Transfer, copy: Copy, range: String?): Reply? {
        val film = copy.address ?: return null
        val asked = film.current() ?: return null.also { gone(copy) }
        var reply = fetch(transfer, copy, asked, range)
        val other = reply != null && isOtherFile(reply, transfer, copy)
        if (reply == null || reply.code in RUN_OUT || transfer.notOneFile || other) {
            if (other) film.refuse(asked)
            val next = film.insteadOf(asked) ?: return null.also { gone(copy) }
            if (next != asked && !ended) {
                reply = fetch(transfer, copy, next, range)
                if (reply != null && isOtherFile(reply, transfer, copy)) {
                    film.refuse(next)
                    return null
                }
            } else if (other) {
                return null
            }
        }
        val code = reply?.code ?: return null
        val good = (code == 200 || code == 206) && !transfer.notOneFile
        if (good || isOneTooMany(reply)) setRefused(!good)
        return reply.takeIf { good || code == 416 }
    }

    /**
     * Asks [source] and looks at the start of the file before a byte of it goes out, once per source: a playlist can carry a
     * film's name and type, and some services answer an old link with a web page. A device that asks for a later part
     * makes the start be fetched first.
     */
    private fun fetch(transfer: Transfer, copy: Copy, source: ShareSource, range: String?): Reply? {
        val reply = transfer.ask(source, range) ?: return null
        transfer.notOneFile = !hasFileType(reply)
        if (transfer.notOneFile || !isFound(reply) || source == copy.checked) return reply
        return try {
            val start = reply.peekBody(ShareContent.LOOK_BYTES).bytes()
            val fromStart = reply.code == 200 || reply.header("Content-Range")?.startsWith("bytes 0-") == true
            val enough = fromStart && (reply.code == 200 || start.size >= ShareContent.ENOUGH_BYTES || totalOf(reply) == start.size.toLong())
            val film = if (enough) ShareContent.startIsFile(start) else startsAsFile(transfer, source)
            if (film == true) copy.checked = source
            when {
                film == null -> null
                enough -> reply.also { transfer.notOneFile = !film }
                film -> transfer.ask(source, range)?.also { transfer.notOneFile = !hasFileType(it) }
                else -> null
            }
        } catch (_: IOException) {
            null
        }
    }

    /** The film on the TV is gone. A smaller copy that is handed out now goes on without it. */
    private fun gone(copy: Copy) {
        if (copy === shown.copy) end(End.GONE)
    }

    /** Null when the start can't be read. */
    private fun startsAsFile(transfer: Transfer, source: ShareSource): Boolean? {
        val reply = transfer.ask(source, "bytes=0-${ShareContent.LOOK_BYTES - 1}") ?: return null
        if (!isFound(reply)) {
            if (isOneTooMany(reply)) setRefused(true)
            return null
        }
        return hasFileType(reply) && ShareContent.startIsFile(reply.peekBody(ShareContent.LOOK_BYTES).bytes())
    }

    private fun isOneTooMany(reply: Reply): Boolean = reply.code in TOO_MANY || (reply.code == 503 && reply.header("Retry-After") != null)

    private fun isFound(reply: Reply): Boolean = reply.code == 200 || reply.code == 206

    private fun hasFileType(reply: Reply): Boolean = ShareContent.typeIsFile(reply.header("Content-Type"), reply.header("Content-Encoding"))

    private fun totalOf(reply: Reply): Long? = when (reply.code) {
        200 -> reply.header("Content-Length")?.toLongOrNull()
        206 -> reply.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
        else -> null
    }

    private fun isOtherFile(reply: Reply, transfer: Transfer, copy: Copy): Boolean {
        if (transfer.notOneFile) return false
        val total = totalOf(reply) ?: return false
        return !copy.size.compareAndSet(-1, total) && copy.size.get() != total
    }

    private fun answer(reply: Reply, transfer: Transfer, head: Boolean): Response {
        if (reply.code == 416) return text(Response.Status.RANGE_NOT_SATISFIABLE, "Range not satisfiable").also {
            it.addHeader("Content-Range", reply.header("Content-Range") ?: "bytes */*")
        }
        val status = if (reply.code == 206) Response.Status.PARTIAL_CONTENT else Response.Status.OK
        val type = reply.header("Content-Type")?.takeUnless { it.startsWith("text/", ignoreCase = true) || it.contains("html", ignoreCase = true) } ?: "application/octet-stream"
        val length = reply.header("Content-Length")?.toLongOrNull()?.takeIf { it >= 0 }
        if (head && length == null) return text(Response.Status.METHOD_NOT_ALLOWED, "").last()
        val body = if (head) null else FilmStream(requireNotNull(reply.body).byteStream(), transfer)
        val response = when {
            body == null -> newFixedLengthResponse(status, type, "").also { it.addHeader("Content-Length", length.toString()) }
            length != null -> newFixedLengthResponse(status, type, body, length)
            else -> newChunkedResponse(status, type, body)
        }
        reply.header("Accept-Ranges")?.let { response.addHeader("Accept-Ranges", it) }
        reply.header("Content-Range")?.let { response.addHeader("Content-Range", it) }
        return response.guarded().last()
    }

    /** The film's bytes. Its errors name no server, since the web server logs them. */
    private inner class FilmStream(private val input: InputStream, private val transfer: Transfer) : InputStream() {
        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 255
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (ended) throw IOException("The share has ended")
            val count = try { input.read(buffer, offset, length) } catch (_: Exception) { throw IOException("The film stopped") }
            val time = now()
            transfer.lastRead = time
            lastRead = time
            everRead = true
            lastUse = time
            return count
        }

        override fun close() = transfer.close()
    }

    private fun setRefused(refused: Boolean) = updateUse { it.copy(refused = refused) }

    /** Players open and close transfers as they jump, so a device counts a little longer than its last one. */
    private fun refreshUse() {
        val time = now()
        transfers.forEach { lastByDevice.replace(it.device, time) }
        lastByDevice.values.removeAll { time - it >= WATCHING_MILLIS }
        updateUse { it.copy(watching = lastByDevice.size) }
    }

    private fun updateUse(change: (ShareUse) -> ShareUse) {
        while (!ended) {
            val before = currentUse.value
            if (currentUse.compareAndSet(before, change(before))) break
        }
        if (ended) currentUse.value = ShareUse()
    }

    private fun secret(bytes: Int): String = ShareLinkSigner.hex(ByteArray(bytes).also(random::nextBytes))

    private fun html(status: Response.Status, body: (nonce: String) -> String): Response {
        val nonce = secret(16)
        return newFixedLengthResponse(status, "text/html; charset=utf-8", body(nonce)).guarded().also {
            it.addHeader("Content-Security-Policy", FilmSharePage.policy(nonce))
        }
    }

    private fun text(status: Response.Status, body: String): Response = newFixedLengthResponse(status, "text/plain; charset=utf-8", body).guarded()

    private fun Response.guarded(): Response = apply {
        addHeader("Cache-Control", "no-store")
        addHeader("X-Content-Type-Options", "nosniff")
        addHeader("Referrer-Policy", "no-referrer")
    }

    /** The connection closes after this answer: a cut transfer must not look finished, nor a refused one stay open. */
    private fun Response.last(): Response = apply { closeConnection(true) }

    companion object {
        const val FIRST_PORT = 8160
        const val MAX_TRANSFERS = 4
        const val UNUSED_MILLIS = 15 * 60_000L
        const val LINGER_MILLIS = 60 * 60_000L
        private const val HOUR = 60 * 60_000L
        private const val LONGEST_MILLIS = 6 * HOUR
        private const val MAX_CLIENTS = 12
        private const val MAX_CLIENTS_PER_DEVICE = 8
        private const val REQUESTS_PER_MINUTE = 120
        private const val CONNECTION_DEADLINE_MILLIS = 10_000L
        private const val OPENING_MILLIS = 90_000L
        private const val STALL_CHECK_MILLIS = 15_000L
        private const val PAUSE_ROOM_MILLIS = 15 * 60_000L
        internal const val STALLED_MILLIS = 120_000L
        private const val WATCHING_MILLIS = 30_000L
        private const val TICK_MILLIS = 15_000L
        private const val ID = "film"
        private const val PLAYLIST = "play.m3u"
        private const val FROM_START = "start.m3u"
        private val LISTS = setOf(PLAYLIST, FROM_START)
        private val SUBTITLES = Regex("subtitles\\.(srt|ass|vtt)")
        private val RUN_OUT = setOf(401, 403, 404, 410)
        private val TOO_MANY = setOf(429, 458, 509)
        private val PATH = Regex("/f/([0-9a-f]{24})/(.*)")
        private val SHORT = Regex("/w/([A-Za-z0-9]{1,16})/?")
        private val FILE = Regex("film(\\d{0,3})(?:\\.[a-z0-9]{2,4})?")
        private val RANGE = Regex("bytes=(\\d{1,18}-\\d{0,18}|-\\d{1,18})")
        private val LINE_BREAKS = Regex("[\\r\\n]+")

        /** The film's length and an hour more, never over six hours; with a rating limit only the length and room for a pause. */
        fun lifeMillis(durationMillis: Long, limited: Boolean): Long = when {
            durationMillis <= 0 -> if (limited) HOUR else LONGEST_MILLIS
            limited -> (durationMillis + PAUSE_ROOM_MILLIS).coerceAtMost(LONGEST_MILLIS)
            else -> (durationMillis + HOUR).coerceAtMost(LONGEST_MILLIS)
        }

        /** What is left of the film from [startSeconds], as far as any share can last. */
        fun neededMillis(durationMillis: Long, startSeconds: Long?): Long =
            (durationMillis - (startSeconds ?: 0) * 1000).coerceIn(0, LONGEST_MILLIS)

        /** Null when [host] isn't on the home network or none of the ports is free. */
        fun start(
            host: String, film: SharedFilm, look: FilmShareLook, address: ShareAddress, origin: ShareOrigin, lifeMillis: Long,
            now: () -> Long, log: (String) -> Unit, firstPort: Int = FIRST_PORT, ports: Int = 10,
            onHomeNetwork: (String?) -> Boolean = HomeNetwork::isHomeAddress, stallCheckMillis: Long = STALL_CHECK_MILLIS,
        ): FilmShareServer? {
            if (!onHomeNetwork(host)) return null
            for (port in firstPort until firstPort + ports) {
                val server = FilmShareServer(host, port, film, look, address, origin, lifeMillis, now, onHomeNetwork, stallCheckMillis, log)
                try {
                    server.start(SOCKET_READ_TIMEOUT, true)
                    server.clock.scheduleWithFixedDelay({ runCatching { server.tick() } }, TICK_MILLIS, TICK_MILLIS, TimeUnit.MILLISECONDS)
                    return server
                } catch (_: Exception) {
                    server.over.set(true)
                    server.stop()
                }
            }
            return null
        }
    }
}
