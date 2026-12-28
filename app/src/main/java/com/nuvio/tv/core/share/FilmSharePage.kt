package com.nuvio.tv.core.share

import java.net.URLEncoder

/** The phone page's colours, as #RRGGBB. */
data class FilmShareColors(val background: String, val accent: String, val onAccent: String, val link: String)

/** Every word of the phone page, in the viewer's language. [htmlAttributes] carries that language and its direction. */
data class FilmShareWords(
    val htmlAttributes: String,
    val at: String,
    val continueVlc: String,
    val continueInfuse: String,
    val openVlc: String,
    val openInfuse: String,
    val fromBeginning: String,
    val otherPlayer: String,
    val copyLink: String,
    val copied: String,
    val vlcAppStore: String,
    val vlcPlayStore: String,
    val sameWifi: String,
    val apple: String,
    val android: String,
    val computer: String,
    val endedTitle: String,
    val endedText: String,
    val wrongTitle: String,
    val wrongText: String,
    val blockedText: String,
    /** The film's own subtitles it starts with, where the player can be told. Null when their language isn't known. */
    val subtitles: String?,
    /** The TV's subtitles are from an add-on. On the iPhone VLC shows them from the chapter's start, or from the film's only. */
    val subtitlesFromChapter: String,
    val subtitlesFromStart: String,
    /** No player here takes them. */
    val subtitlesNotHere: String,
)

/** Addresses on the box. The two playlists carry what a plain film address can't: the place, the subtitles, the sound. */
data class SharePageLinks(val film: String, val playlist: String, val fromStart: String, val subtitles: String? = null) {
    override fun toString() = "SharePageLinks(withheld)"
}

data class FilmShareLook(val colors: FilmShareColors, val words: FilmShareWords)

/** The links that open the film in an app. [film] and [playlist] are addresses on the box. */
object FilmShareLinks {
    private const val VLC_PACKAGE = "org.videolan.vlc"
    private const val VLC_STORE = "https://play.google.com/store/apps/details?id=org.videolan.vlc"

    fun encode(text: String): String = URLEncoder.encode(text, "UTF-8").replace("+", "%20").replace("*", "%2A")

    fun appleVlc(address: String, subtitles: String? = null): String =
        "vlc-x-callback://x-callback-url/stream?url=" + encode(address) + subtitles?.let { "&sub=" + encode(it) }.orEmpty()

    /** VLC counts a film's chapters from 0. */
    fun atChapter(film: String, index: Int): String = "$film#0:$index"

    fun infuse(film: String, startSeconds: Long?, fileName: String, subtitles: String? = null): String =
        "infuse://x-callback-url/play?url=" + encode(film) + subtitles?.let { "&sub=" + encode(it) }.orEmpty() +
            startSeconds?.let { "&position=$it" }.orEmpty() + "&filename=" + encode(fileName)

    fun androidVlc(film: String, startSeconds: Long?, title: String): String =
        intent(film, "package=$VLC_PACKAGE;", startSeconds, title, "S.browser_fallback_url=${encode(VLC_STORE)};")

    fun androidOther(film: String, startSeconds: Long?, title: String): String = intent(film, "", startSeconds, title, "")

    fun computerVlc(address: String): String = "vlc://$address"

    private fun intent(film: String, target: String, startSeconds: Long?, title: String, fallback: String): String {
        val position = startSeconds?.let { "i.position=${it * 1000};" } ?: if (target.isEmpty()) "" else "b.from_start=true;"
        return "intent://" + film.removePrefix("http://") + "#Intent;scheme=http;${target}type=video/*;${position}S.title=${encode(title)};${fallback}end"
    }
}

/** The page a phone opens from the code: the film and the buttons for that device, no sign-in and no player of its own. */
object FilmSharePage {
    private val HEX = Regex("^#[0-9A-Fa-f]{6}$")

    fun policy(nonce: String): String = "default-src 'none'; img-src https:; style-src 'nonce-$nonce'; script-src 'nonce-$nonce'; " +
        "base-uri 'none'; form-action 'none'; frame-ancestors 'none'"

    fun html(film: SharedFilm, look: FilmShareLook, links: SharePageLinks, nonce: String): String {
        val words = look.words
        val filmLink = links.film
        val start = film.startSeconds
        val fileName = film.title + "." + (film.extension ?: "mkv")
        val inFilm = words.subtitles?.takeIf { film.tracks.subtitle is ShareSubtitle.Track || film.tracks.subtitle is ShareSubtitle.Language }
        val fromAddon = links.subtitles != null
        return buildString {
            head(look, film.title, nonce)
            SharedFilm.publicArtwork(film.artworkUrl)?.let { append("<img class=\"art\" alt=\"\" src=\"").append(esc(it)).append("\">") }
            append("<main><h1 dir=\"auto\">").append(esc(film.title)).append("</h1>")
            if (film.details.isNotBlank()) append("<p class=\"sub\">").append(esc(film.details)).append("</p>")
            append("<p class=\"at\">").append(esc(words.at)).append("</p>")

            group("ios", words.apple) {
                // VLC keeps an extra subtitle only with the film's own address, which knows chapters but no time. From a
                // playlist it takes the place and the sound, and leaves the film's subtitles to the viewer.
                val whole = if (fromAddon) FilmShareLinks.appleVlc(filmLink, links.subtitles) else FilmShareLinks.appleVlc(links.fromStart)
                if (start != null) {
                    val chapter = film.chapter?.takeIf { fromAddon }
                    val here = chapter?.let { FilmShareLinks.appleVlc(FilmShareLinks.atChapter(filmLink, it.index), links.subtitles) } ?: FilmShareLinks.appleVlc(links.playlist)
                    button(here, words.continueVlc, true)
                    button(FilmShareLinks.infuse(filmLink, start, fileName, links.subtitles), words.continueInfuse)
                    button(whole, words.fromBeginning)
                    if (fromAddon) note(if (chapter != null) words.subtitlesFromChapter else words.subtitlesFromStart)
                } else {
                    button(whole, words.openVlc, true)
                    button(FilmShareLinks.infuse(filmLink, null, fileName, links.subtitles), words.openInfuse)
                }
                note(words.vlcAppStore)
            }
            group("android", words.android) {
                if (start != null) {
                    button(FilmShareLinks.androidVlc(filmLink, start, film.title), words.continueVlc, true)
                    button(FilmShareLinks.androidVlc(filmLink, null, film.title), words.fromBeginning)
                } else {
                    button(FilmShareLinks.androidVlc(filmLink, null, film.title), words.openVlc, true)
                }
                button(FilmShareLinks.androidOther(filmLink, start, film.title), words.otherPlayer)
                if (fromAddon) note(words.subtitlesNotHere)
                note(words.vlcPlayStore)
            }
            group("computer", words.computer) {
                inFilm?.let { plain(it) }
                if (start != null) {
                    button(FilmShareLinks.computerVlc(links.playlist), words.continueVlc, true)
                    button(FilmShareLinks.computerVlc(links.fromStart), words.fromBeginning)
                } else {
                    button(FilmShareLinks.computerVlc(links.fromStart), words.openVlc, true)
                }
                if (fromAddon) note(words.subtitlesNotHere)
            }
            append("<a class=\"copy\" id=\"copy\" href=\"").append(esc(filmLink)).append("\" data-done=\"").append(esc(words.copied)).append("\">")
            append(esc(words.copyLink)).append("</a>")
            note(words.sameWifi)
            append("</main><script nonce=\"").append(nonce).append("\">").append(SCRIPT).append("</script></body></html>")
        }
    }

    /** A page with a title and a line, for a share that has ended or a mistyped address. */
    fun message(look: FilmShareLook, title: String, text: String, nonce: String): String = buildString {
        head(look, title, nonce)
        append("<main class=\"alone\"><h1>").append(esc(title)).append("</h1><p class=\"sub\">").append(esc(text)).append("</p></main></body></html>")
    }

    private fun StringBuilder.head(look: FilmShareLook, title: String, nonce: String) {
        val colors = look.colors
        require(listOf(colors.background, colors.accent, colors.onAccent, colors.link).all(HEX::matches))
        append("<!doctype html><html ").append(look.words.htmlAttributes).append("><head><meta charset=\"utf-8\">")
        append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>").append(esc(title)).append("</title><style nonce=\"").append(nonce).append("\">")
        append(":root{--bg:").append(colors.background).append(";--accent:").append(colors.accent).append(";--on:").append(colors.onAccent).append(";--link:").append(colors.link).append("}")
        append(STYLE).append("</style></head><body>")
    }

    private inline fun StringBuilder.group(device: String, name: String, content: StringBuilder.() -> Unit) {
        append("<section data-device=\"").append(device).append("\"><h2>").append(esc(name)).append("</h2>")
        content()
        append("</section>")
    }

    private fun StringBuilder.button(link: String, text: String, main: Boolean = false) {
        append("<a class=\"b").append(if (main) " main" else "").append("\" href=\"").append(esc(link)).append("\">").append(esc(text)).append("</a>")
    }

    private fun StringBuilder.plain(text: String) {
        append("<p class=\"subs\">").append(esc(text)).append("</p>")
    }

    private fun StringBuilder.note(text: String) {
        append("<p class=\"note\">").append(esc(text)).append("</p>")
    }

    internal fun esc(text: String): String = buildString(text.length) {
        for (c in text) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            else -> append(c)
        }
    }

    private const val STYLE = "*{box-sizing:border-box}body{margin:0;background:var(--bg);color:#fff;font-family:-apple-system,Roboto,'Segoe UI',sans-serif}" +
        ".art{display:block;width:100%;height:210px;object-fit:cover;-webkit-mask-image:linear-gradient(#000 55%,transparent);mask-image:linear-gradient(#000 55%,transparent)}" +
        "main{max-width:560px;margin:0 auto;padding:18px 18px 32px}.alone{padding-top:30vh}h1{font-size:25px;font-weight:600;margin:0;overflow-wrap:anywhere}" +
        "p{margin:2px 0 0}.sub{font-size:15px;line-height:22px;color:#c6ccd2}.at{font-size:14px;color:var(--link)}.subs{font-size:14px;color:#c6ccd2;margin-bottom:14px}.js .subs{margin-top:-12px}" +
        "h2{font-size:14px;font-weight:500;color:#9aa2aa;margin:18px 0 0}.js h2{display:none}section{margin-top:14px}[hidden]{display:none}" +
        "a{color:inherit;text-decoration:none}.b{min-height:48px;border-radius:14px;margin-top:9px;padding:12px 16px;display:flex;align-items:center;font-size:16px;font-weight:500;background:rgba(255,255,255,.09)}" +
        ".main{background:var(--accent);color:var(--on);font-weight:600}.copy{display:inline-block;padding:12px 0;font-size:15px;color:var(--link);margin-top:6px}" +
        ".note{font-size:13px;line-height:19px;color:#9aa2aa;margin-top:10px}"

    /** iPadOS says it is a Mac; only the touch screen gives it away. */
    private const val SCRIPT = "(function(){var u=navigator.userAgent,d=/Android/i.test(u)?'android':/iPhone|iPad|iPod/.test(u)||(/Mac/.test(u)&&navigator.maxTouchPoints>1)?'ios':'computer';" +
        "document.documentElement.className='js';" +
        "Array.prototype.forEach.call(document.querySelectorAll('[data-device]'),function(e){e.hidden=e.getAttribute('data-device')!==d});" +
        "var a=document.getElementById('copy'),t=a.textContent;function done(){a.textContent=a.getAttribute('data-done');setTimeout(function(){a.textContent=t},1500)}" +
        "a.addEventListener('click',function(e){e.preventDefault();" +
        "if(navigator.clipboard&&window.isSecureContext){navigator.clipboard.writeText(a.href).then(done);return}" +
        "var x=document.createElement('textarea');x.value=a.href;x.readOnly=true;x.className='copy';document.body.appendChild(x);x.focus();x.select();x.setSelectionRange(0,x.value.length);" +
        "var ok=false;try{ok=document.execCommand('copy')}catch(_){}document.body.removeChild(x);if(ok)done()})})();"
}
