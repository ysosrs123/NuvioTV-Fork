package com.nuvio.tv.data.trailer

import com.google.gson.Gson
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class YouTubeClientsTest {

    private val videoId = "dQw4w9WgXcQ"
    private val gson = Gson()

    private fun client(key: String) = YOUTUBE_CLIENTS.single { it.key == key }

    private fun assertBody(key: String, clientJson: String) {
        val expected = """
            {
              "context": {"client": $clientJson},
              "videoId": "$videoId",
              "playbackContext": {"contentPlaybackContext": {"html5Preference": "HTML5_PREF_WANTS"}},
              "contentCheckOk": true,
              "racyCheckOk": true
            }
        """
        assertEquals(
            JsonParser.parseString(expected),
            JsonParser.parseString(gson.toJson(youTubePlayerBody(client(key), videoId)))
        )
    }

    private fun assertHeaders(key: String, id: String, version: String, userAgent: String) {
        assertEquals(
            mapOf(
                "accept-language" to "en-US,en;q=0.9",
                "content-type" to "application/json",
                "origin" to "https://www.youtube.com",
                "user-agent" to userAgent,
                "x-youtube-client-name" to id,
                "x-youtube-client-version" to version,
                "x-goog-visitor-id" to "visitor-1"
            ),
            youTubePlayerHeaders(client(key), "visitor-1")
        )
    }

    private fun read(json: String) = readYouTubeReply(videoId, gson.fromJson(json, Map::class.java))

    @Test
    fun `identities without a token are asked before the one with limited links`() {
        assertEquals(listOf("visionos", "ios_producer", "android"), YOUTUBE_CLIENTS.map { it.key })
    }

    @Test
    fun `visionos request`() {
        val userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 " +
            "(KHTML, like Gecko) Version/26.0 Safari/605.1.15"
        assertHeaders("visionos", "101", "1.02", userAgent)
        assertBody(
            "visionos",
            """{"clientName": "VISIONOS", "clientVersion": "1.02", "deviceMake": "Apple",
                "deviceModel": "RealityDevice17,1", "osName": "visionOS", "osVersion": "26.5.23O471",
                "userAgent": "$userAgent", "hl": "en"}"""
        )
    }

    @Test
    fun `ios producer request`() {
        val userAgent = "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
        assertHeaders("ios_producer", "92", "0.147.945", userAgent)
        assertBody(
            "ios_producer",
            """{"clientName": "IOS_PRODUCER", "clientVersion": "0.147.945", "deviceMake": "Apple",
                "deviceModel": "iPhone16,2", "osName": "iPhone", "osVersion": "18.3.2.22D82",
                "userAgent": "$userAgent", "hl": "en"}"""
        )
    }

    @Test
    fun `android request`() {
        val userAgent = "com.google.android.youtube/21.26.364 (Linux; U; Android 11) gzip"
        assertHeaders("android", "3", "21.26.364", userAgent)
        assertBody(
            "android",
            """{"clientName": "ANDROID", "clientVersion": "21.26.364", "androidSdkVersion": 30,
                "osName": "Android", "osVersion": "11", "userAgent": "$userAgent", "hl": "en"}"""
        )
    }

    @Test
    fun `no visitor header without a visitor id, and no key in the address`() {
        assertFalse("x-goog-visitor-id" in youTubePlayerHeaders(client("visionos"), null))
        assertFalse("x-goog-visitor-id" in youTubePlayerHeaders(client("visionos"), " "))
        assertEquals("https://www.youtube.com/youtubei/v1/player?prettyPrint=false", YOUTUBE_PLAYER_ENDPOINT)
    }

    @Test
    fun `a reply with a direct link or an HLS list is playable`() {
        val direct = read(
            """{"playabilityStatus": {"status": "OK"}, "videoDetails": {"videoId": "$videoId"},
                "streamingData": {"adaptiveFormats": [{"itag": 137, "url": "https://cdn.example/v.mp4"}]}}"""
        )
        assertEquals(YouTubeReplyKind.PLAYABLE, direct.kind)
        assertNull(direct.unplayable)
        assertEquals(
            YouTubeReplyKind.PLAYABLE,
            read("""{"playabilityStatus": {"status": "OK"}, "streamingData": {"hlsManifestUrl": "https://cdn.example/m.m3u8"}}""").kind
        )
    }

    @Test
    fun `session-only, scrambled or missing links are not playable and not a refusal`() {
        val sessionOnly = read(
            """{"playabilityStatus": {"status": "OK"}, "streamingData": {
                "serverAbrStreamingUrl": "https://cdn.example/sabr",
                "adaptiveFormats": [{"itag": 137, "mimeType": "video/mp4"}]}}"""
        )
        assertEquals(YouTubeReplyKind.NO_DIRECT_LINKS, sessionOnly.kind)
        assertNull(sessionOnly.unplayable)
        assertEquals(
            YouTubeReplyKind.NO_DIRECT_LINKS,
            read("""{"playabilityStatus": {"status": "OK"}, "streamingData": {"formats": [{"signatureCipher": "s=a&url=b"}]}}""").kind
        )
        assertEquals(YouTubeReplyKind.NO_DIRECT_LINKS, read("""{"playabilityStatus": {"status": "OK"}}""").kind)
    }

    @Test
    fun `the bot check is told apart from an ordinary sign-in request`() {
        val bot = read("""{"playabilityStatus": {"status": "LOGIN_REQUIRED", "reason": "Sign in to confirm you’re not a bot"}}""")
        assertEquals(YouTubeReplyKind.BOT_CHECK, bot.kind)
        assertEquals(YouTubeUnplayableReason.SIGN_IN_REQUIRED, bot.unplayable)

        val signIn = read("""{"playabilityStatus": {"status": "LOGIN_REQUIRED", "reason": "Please sign in"}}""")
        assertEquals(YouTubeReplyKind.SIGN_IN, signIn.kind)
        assertEquals(YouTubeUnplayableReason.SIGN_IN_REQUIRED, signIn.unplayable)
    }

    @Test
    fun `every form of age gate is one answer`() {
        listOf(
            """{"status": "LOGIN_REQUIRED", "reason": "Sign in to confirm your age"}""",
            """{"status": "AGE_CHECK_REQUIRED"}""",
            """{"status": "AGE_VERIFICATION_REQUIRED"}""",
            """{"status": "LOGIN_REQUIRED", "reason": "Please sign in", "desktopLegacyAgeGateReason": 1}"""
        ).forEach { playability ->
            val reply = read("""{"playabilityStatus": $playability}""")
            assertEquals(playability, YouTubeReplyKind.AGE_GATE, reply.kind)
            assertEquals(playability, YouTubeUnplayableReason.AGE_RESTRICTED, reply.unplayable)
        }
    }

    @Test
    fun `removed, private and upcoming videos are unavailable`() {
        assertEquals(
            YouTubeReplyKind.UNAVAILABLE,
            read("""{"playabilityStatus": {"status": "UNPLAYABLE", "reason": "Video unavailable"}}""").kind
        )
        assertEquals(
            YouTubeReplyKind.UNAVAILABLE,
            read("""{"playabilityStatus": {"status": "LOGIN_REQUIRED", "reason": "This video is private"}}""").kind
        )
        val upcoming = read("""{"playabilityStatus": {"status": "LIVE_STREAM_OFFLINE"}}""")
        assertEquals(YouTubeReplyKind.UNAVAILABLE, upcoming.kind)
        assertNull(upcoming.unplayable)
    }

    @Test
    fun `an answer about another video is not used`() {
        assertEquals(
            YouTubeReplyKind.WRONG_VIDEO,
            read(
                """{"playabilityStatus": {"status": "OK"}, "videoDetails": {"videoId": "aQvGIIdgFDM"},
                    "streamingData": {"formats": [{"url": "https://cdn.example/other.mp4"}]}}"""
            ).kind
        )
    }
}
