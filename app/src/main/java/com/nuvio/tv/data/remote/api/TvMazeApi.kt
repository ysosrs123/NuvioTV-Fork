package com.nuvio.tv.data.remote.api

import com.nuvio.tv.data.remote.dto.TvMazeEpisodeDto
import com.nuvio.tv.data.remote.dto.TvMazeSeasonDto
import com.nuvio.tv.data.remote.dto.TvMazeShowDto
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming

interface TvMazeApi {

    @GET("lookup/shows")
    suspend fun lookupByImdb(@Query("imdb") imdbId: String): Response<TvMazeShowDto>

    @GET("lookup/shows")
    suspend fun lookupByTvdb(@Query("thetvdb") tvdbId: Long): Response<TvMazeShowDto>

    @GET("shows/{id}")
    suspend fun getShow(
        @Path("id") id: Int,
        @Query("embed[]") embed: List<String> = listOf("nextepisode", "previousepisode", "seasons")
    ): Response<TvMazeShowDto>

    @GET("shows/{id}/seasons")
    suspend fun getSeasons(@Path("id") id: Int): Response<List<TvMazeSeasonDto>>

    @GET("seasons/{id}/episodes")
    suspend fun getSeasonEpisodes(@Path("id") seasonId: Int): Response<List<TvMazeEpisodeDto>>

    /** Every show changed in the period ("day" or "week"): show id to the time of its last change, in seconds. */
    @GET("updates/shows")
    suspend fun getShowUpdates(@Query("since") since: String): Response<Map<String, Long>>

    /** Every dated coming episode of every show in one file of several MB; TVmaze makes it anew once a day. */
    @Streaming
    @GET("schedule/full")
    suspend fun getFullSchedule(): Response<ResponseBody>
}
