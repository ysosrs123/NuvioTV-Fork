package com.nuvio.tv.data.trailer

/** One app identity YouTube is asked as. The version is sent in the header and in the body. */
internal data class YouTubeClient(
    val key: String,
    val name: String,
    val id: String,
    val version: String,
    val userAgent: String,
    val device: Map<String, Any>
)

/**
 * Asked top to bottom until one gives a stream that plays. An outdated entry is refused, so
 * compare the names and versions with a current YouTube downloader at each release (last checked
 * against yt-dlp 2026.12.12). Leave out identities whose links need a script run (web and TV) or
 * whose every link needs a proof-of-origin token (the plain iOS app).
 */
internal val YOUTUBE_CLIENTS = listOf(
    // Needs no token. Refuses videos marked "made for kids".
    YouTubeClient(
        key = "visionos",
        name = "VISIONOS",
        id = "101",
        version = "1.02",
        userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 " +
            "(KHTML, like Gecko) Version/26.0 Safari/605.1.15",
        device = mapOf(
            "deviceMake" to "Apple",
            "deviceModel" to "RealityDevice17,1",
            "osName" to "visionOS",
            "osVersion" to "26.5.23O471"
        )
    ),
    // Needs no token and answers for "made for kids" videos. H.264 and AAC only.
    YouTubeClient(
        key = "ios_producer",
        name = "IOS_PRODUCER",
        id = "92",
        version = "0.147.945",
        userAgent = "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
        device = mapOf(
            "deviceMake" to "Apple",
            "deviceModel" to "iPhone16,2",
            "osName" to "iPhone",
            "osVersion" to "18.3.2.22D82"
        )
    ),
    // Only its HLS list and the 360p file are free of tokens, so it comes last.
    YouTubeClient(
        key = "android",
        name = "ANDROID",
        id = "3",
        version = "21.26.364",
        userAgent = "com.google.android.youtube/21.26.364 (Linux; U; Android 11) gzip",
        device = mapOf(
            "androidSdkVersion" to 30,
            "osName" to "Android",
            "osVersion" to "11"
        )
    )
)

internal const val YOUTUBE_PLAYER_ENDPOINT = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"

internal fun youTubePlayerHeaders(client: YouTubeClient, visitorData: String?): Map<String, String> = buildMap {
    put("accept-language", "en-US,en;q=0.9")
    put("content-type", "application/json")
    put("origin", "https://www.youtube.com")
    put("user-agent", client.userAgent)
    put("x-youtube-client-name", client.id)
    put("x-youtube-client-version", client.version)
    if (!visitorData.isNullOrBlank()) put("x-goog-visitor-id", visitorData)
}

internal fun youTubePlayerBody(client: YouTubeClient, videoId: String): Map<String, Any> = mapOf(
    "context" to mapOf(
        "client" to buildMap {
            put("clientName", client.name)
            put("clientVersion", client.version)
            putAll(client.device)
            put("userAgent", client.userAgent)
            put("hl", "en")
        }
    ),
    "videoId" to videoId,
    "playbackContext" to mapOf(
        "contentPlaybackContext" to mapOf("html5Preference" to "HTML5_PREF_WANTS")
    ),
    "contentCheckOk" to true,
    "racyCheckOk" to true
)

internal enum class YouTubeReplyKind {
    PLAYABLE,
    /** Allowed to play, but without a link that opens directly (session-only or scrambled links). */
    NO_DIRECT_LINKS,
    /** "Confirm you're not a bot": about this device or address, not the video. */
    BOT_CHECK,
    SIGN_IN,
    AGE_GATE,
    UNAVAILABLE,
    /** An answer about another video, which YouTube gives to addresses it blocks. */
    WRONG_VIDEO
}

internal data class YouTubeReply(
    val kind: YouTubeReplyKind,
    val status: String?,
    val reason: String,
    val unplayable: YouTubeUnplayableReason?
)

private val BOT_CHECK_REGEX = Regex("\\bbot\\b", RegexOption.IGNORE_CASE)

internal fun readYouTubeReply(videoId: String, response: Map<*, *>): YouTubeReply {
    val playability = response["playabilityStatus"] as? Map<*, *>
    val status = playability?.get("status") as? String
    val reason = (playability?.get("reason") as? String).orEmpty()

    val answeredId = (response["videoDetails"] as? Map<*, *>)?.get("videoId") as? String
    if (answeredId != null && answeredId != videoId) {
        return YouTubeReply(YouTubeReplyKind.WRONG_VIDEO, status, reason, null)
    }
    if (status == null || status == "OK") {
        val kind = if (hasDirectLinks(response)) YouTubeReplyKind.PLAYABLE else YouTubeReplyKind.NO_DIRECT_LINKS
        return YouTubeReply(kind, status, reason, null)
    }

    val unplayable = if (playability?.get("desktopLegacyAgeGateReason") != null) YouTubeUnplayableReason.AGE_RESTRICTED
    else youTubeUnplayableReasonOf(status, reason)
    val kind = when {
        unplayable == YouTubeUnplayableReason.AGE_RESTRICTED -> YouTubeReplyKind.AGE_GATE
        unplayable != YouTubeUnplayableReason.SIGN_IN_REQUIRED -> YouTubeReplyKind.UNAVAILABLE
        BOT_CHECK_REGEX.containsMatchIn(reason) -> YouTubeReplyKind.BOT_CHECK
        else -> YouTubeReplyKind.SIGN_IN
    }
    return YouTubeReply(kind, status, reason, unplayable)
}

private fun hasDirectLinks(response: Map<*, *>): Boolean {
    val streaming = response["streamingData"] as? Map<*, *> ?: return false
    if (!(streaming["hlsManifestUrl"] as? String).isNullOrBlank()) return true
    return listOf("formats", "adaptiveFormats").any { list ->
        (streaming[list] as? List<*>).orEmpty().any { !((it as? Map<*, *>)?.get("url") as? String).isNullOrBlank() }
    }
}
