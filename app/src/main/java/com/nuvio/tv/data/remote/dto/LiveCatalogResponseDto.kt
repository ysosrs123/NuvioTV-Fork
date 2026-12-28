package com.nuvio.tv.data.remote.dto

import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class LiveCatalogResponseDto(
    val metas: List<LiveCatalogChannelDto?>? = null,
    val metasDetailed: List<LiveCatalogChannelDto?>? = null
)

@JsonClass(generateAdapter = true)
data class LiveCatalogChannelDto(
    val id: String? = null,
    val name: String? = null,
    val type: String? = null,
    val logo: String? = null,
    val poster: String? = null,
    val genres: List<String>? = null,
    val videos: List<LiveCatalogProgrammeDto?>? = null
)

@JsonClass(generateAdapter = true)
data class LiveCatalogProgrammeDto(
    val startTime: String? = null,
    val endTime: String? = null,
    val title: String? = null,
    val overview: String? = null,
    val description: String? = null,
    val genres: List<String>? = null,
    val thumbnail: String? = null
)
