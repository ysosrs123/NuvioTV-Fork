package com.nuvio.tv.core.share

import fi.iki.elonen.NanoHTTPD
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

class ShareRateLimiter(private val limit: Int, private val windowMillis: Long, private val now: () -> Long, private val maxKeys: Int = 256) {
    private class Window(var start: Long, var count: Int)
    private val windows = HashMap<String, Window>()

    @Synchronized fun allow(key: String): Boolean {
        val time = now()
        val window = windows[key] ?: run {
            if (windows.size >= maxKeys) windows.values.removeAll { time - it.start >= windowMillis }
            if (windows.size >= maxKeys) windows.entries.minByOrNull { it.value.start }?.let { windows.remove(it.key) }
            Window(time, 0).also { windows[key] = it }
        }
        if (time - window.start >= windowMillis) { window.start = time; window.count = 0 }
        window.count++
        return window.count <= limit
    }
}

class ShareConnectionLimiter(private val limit: Int, private val perAddress: Int) {
    private val open = HashMap<String, Int>()
    private var total = 0

    @Synchronized fun admit(address: String): Boolean {
        val current = open[address] ?: 0
        if (total >= limit || current >= perAddress) return false
        open[address] = current + 1
        total++
        return true
    }

    @Synchronized fun release(address: String) {
        val current = open[address] ?: return
        if (current <= 1) open.remove(address) else open[address] = current - 1
        total--
    }
}

/**
 * Caps connections in all and per device, gives each a deadline, and cuts a transfer whose reader has stalled.
 * [clock] ends with [closeAll].
 */
internal class ShareRunner(
    private val connections: ShareConnectionLimiter,
    private val deadlineMillis: Long,
    private val clock: ScheduledExecutorService,
) : NanoHTTPD.AsyncRunner {
    private class Client(val address: String) {
        var thread: Thread? = null
        var limit: ScheduledFuture<*>? = null
        var streaming = false
    }

    private val arriving = HashMap<NanoHTTPD.ClientHandler, String>()
    private val running = HashMap<NanoHTTPD.ClientHandler, Client>()
    private var shut = false

    val open: Int @Synchronized get() = running.size

    @Synchronized fun arrives(handler: NanoHTTPD.ClientHandler, address: String) { arriving[handler] = address }

    /** The calling connection may take [millis] from now until its transfer begins; [late] runs when it took longer. */
    fun allow(millis: Long, late: () -> Unit) = onOwn { handler, client ->
        client.limit = clock.schedule({ late(); handler.close() }, millis, TimeUnit.MILLISECONDS)
    }

    /** The calling connection carries a transfer now: no deadline, but closed once [stalled] says so. */
    fun stream(periodMillis: Long, stalled: () -> Boolean) = onOwn { handler, client ->
        client.streaming = true
        client.limit = clock.scheduleWithFixedDelay({ if (stalled()) handler.close() }, periodMillis, periodMillis, TimeUnit.MILLISECONDS)
    }

    @Synchronized private fun onOwn(set: (NanoHTTPD.ClientHandler, Client) -> Unit) {
        val (handler, client) = running.entries.firstOrNull { it.value.thread === Thread.currentThread() } ?: return
        client.limit?.cancel(false)
        try {
            set(handler, client)
        } catch (_: RejectedExecutionException) {
            handler.close()
        }
    }

    fun closeStreams() {
        synchronized(this) { running.filterValues { it.streaming }.keys.toList() }.forEach { it.close() }
    }

    override fun closeAll() {
        val handlers = synchronized(this) { shut = true; running.keys.toList() }
        handlers.forEach { it.close() }
        clock.shutdownNow()
    }

    override fun closed(clientHandler: NanoHTTPD.ClientHandler) {
        synchronized(this) {
            val client = running.remove(clientHandler) ?: return
            client.limit?.cancel(false)
            connections.release(client.address)
        }
    }

    override fun exec(clientHandler: NanoHTTPD.ClientHandler) {
        val client = synchronized(this) {
            val address = arriving.remove(clientHandler).orEmpty()
            if (shut || !connections.admit(address)) null else Client(address).also { running[clientHandler] = it }
        }
        if (client == null) {
            clientHandler.close()
            return
        }
        try {
            val thread = Thread(clientHandler, "FilmShareClient").apply {
                isDaemon = true
                setUncaughtExceptionHandler { _, _ -> clientHandler.close(); closed(clientHandler) }
            }
            synchronized(this) {
                client.thread = thread
                client.limit = clock.schedule({ clientHandler.close() }, deadlineMillis, TimeUnit.MILLISECONDS)
            }
            thread.start()
        } catch (_: Throwable) {
            clientHandler.close()
            closed(clientHandler)
        }
    }
}
