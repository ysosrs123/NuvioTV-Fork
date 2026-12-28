package com.nuvio.tv.core.share

import okhttp3.Call
import okhttp3.OkHttpClient
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

internal val testWords = FilmShareWords(
    htmlAttributes = "lang=\"en\" dir=\"ltr\"", at = "On the TV at 1h 12m", continueVlc = "Continue in VLC", continueInfuse = "Continue in Infuse",
    openVlc = "Open in VLC", openInfuse = "Open in Infuse", fromBeginning = "From the beginning in VLC", otherPlayer = "Open in another player",
    copyLink = "Copy link", copied = "Copied", vlcAppStore = "VLC is free in the App Store.", vlcPlayStore = "VLC is free in the Play Store.",
    sameWifi = "Same network", apple = "iPhone and iPad", android = "Android", computer = "Computer", endedTitle = "This link has ended",
    endedText = "Open it on the TV again", wrongTitle = "This address isn't right", wrongText = "Check the TV", blockedText = "Too many wrong tries",
    subtitles = "Subtitles: English, as on the TV", subtitlesFromChapter = "VLC starts at the chapter", subtitlesFromStart = "VLC only from the beginning", subtitlesNotHere = "VLC can't show them here"
)

internal val testLook = FilmShareLook(FilmShareColors("#0D0D0F", "#1E88E5", "#FFFFFF", "#42A5F5"), testWords)

internal fun testFilm(title: String = "Arrival", startSeconds: Long? = 4320, insideBox: Boolean = false) =
    SharedFilm(title, "2016 · 1h 56m · 18.6 GB", null, startSeconds, 7_000_000, 20_000_000_000, "mkv", insideBox)

internal class CountedOrigin(private val http: OkHttpClient = OkHttpClient()) : ShareOrigin {
    val opened = AtomicInteger()
    val closed = AtomicInteger()
    val refused = AtomicInteger()
    val moves = CopyOnWriteArrayList<String>()

    override fun client(source: ShareSource): Call.Factory = http
    override fun slot(url: String): ShareSlot {
        opened.incrementAndGet()
        return object : ShareSlot {
            override fun moveTo(url: String) { moves += url }
            override fun refused() { this@CountedOrigin.refused.incrementAndGet() }
            override fun close() { closed.incrementAndGet() }
        }
    }
}

internal fun waitUntil(what: String, millis: Long = 5_000, condition: () -> Boolean) {
    val end = System.nanoTime() + millis * 1_000_000
    while (!condition()) {
        if (System.nanoTime() > end) throw AssertionError("still waiting for: $what")
        Thread.sleep(10)
    }
}
