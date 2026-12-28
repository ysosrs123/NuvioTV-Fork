package com.nuvio.tv.ui.screens.player

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * How often a new connection of the player began over IPv6 and came about over IPv4. OkHttp puts IPv6 in front and gives
 * it a head start, so on a network where IPv6 is silent every new connection waits that long. Refused at once it costs next
 * to nothing. Counted from Arc's start, numbers only, for the report.
 */
internal class Ipv6Watch {
    private var made = 0
    private var begun = 0
    private var atOnce = 0
    private var afterWaiting = 0
    private val waits = ArrayDeque<Long>()

    /** One call's attempts. They come from several threads. */
    inner class Connection {
        private var six: Long? = null
        private var four: Long? = null

        fun begins(address: InetAddress?, atMs: Long) {
            synchronized(this@Ipv6Watch) {
                if (address is Inet6Address) six = six ?: atMs
                if (address is Inet4Address) four = four ?: atMs
            }
        }

        /** A redirect can lead to a further connection of the same call, which counts by itself. */
        fun stands(address: InetAddress?) {
            synchronized(this@Ipv6Watch) {
                val first = six
                val then = four
                made++
                if (first != null) begun++
                if (first != null && then != null && then >= first && address is Inet4Address) {
                    val waited = then - first
                    if (waited < WAITED_MS) atOnce++ else afterWaiting++
                    waits += waited
                    if (waits.size > MOST_WAITS) waits.removeFirst()
                }
                six = null
                four = null
            }
        }
    }

    /** Null while nothing was connected. */
    @Synchronized fun line(): String? {
        if (made == 0) return null
        val usual = waits.sorted().let { if (it.isEmpty()) "" else " usual_wait=${it[it.size / 2]}ms" }
        return "ipv6 new_connections=$made begun=$begun lost_at_once=$atOnce lost_after_waiting=$afterWaiting$usual"
    }

    private companion object {
        const val MOST_WAITS = 200
        /** A little less than OkHttp's head start of 250 ms. */
        const val WAITED_MS = 200L
    }
}
