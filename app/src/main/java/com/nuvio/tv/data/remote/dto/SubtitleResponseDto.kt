package com.nuvio.tv.data.remote.dto

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class SubtitleResponseDto(
    @Json(name = "subtitles") val subtitles: List<SubtitleItemDto>? = null
)

@JsonClass(generateAdapter = true)
data class SubtitleItemDto(
    @Json(name = "id") val id: String? = null,
    @Json(name = "url") val url: String? = null,
    @Json(name = "lang") val lang: String? = null,
    @Json(name = "language") val language: String? = null,
    @Json(name = "label") val label: String? = null,
    @Json(name = "headers") val headers: Map<String, String>? = null,
    @Json(name = "m") val match: String? = null
) {
    /** OpenSubtitles answers "h" when the subtitle was matched by the file hash, "i" when only by the title. */
    val fileMatch: Boolean get() = match.equals("h", ignoreCase = true)
}

