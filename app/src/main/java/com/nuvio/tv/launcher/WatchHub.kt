package com.nuvio.tv.launcher

import com.nuvio.tv.domain.model.Addon

internal object WatchHub {
    const val KEY = "builtin:watchhub"
    const val URL = "https://watchhub.strem.io"
    const val ID = "org.stremio.watchhub"
    private val movie = Regex("tt[0-9]{7,10}")
    private val episode = Regex("tt[0-9]{7,10}:[0-9]{1,4}:[1-9][0-9]{0,4}")

    const val GROUP = "Streaming apps"

    fun configured(addons: List<Addon>) = addons.any {
        it.id == ID || it.baseUrl.trimEnd('/') == URL || it.baseUrl == KEY
    }

    fun lookupId(type: String, videoId: String, season: Int?, number: Int?): String? {
        val id = videoId.removePrefix("imdb:")
        val target = if (type == "series" && movie.matches(id) && season != null && number != null)
            "$id:$season:$number" else id
        return target.takeIf { accepts(type, it) }
    }

    fun accepts(type: String, id: String) = when (type) {
        "movie" -> movie.matches(id)
        "series" -> episode.matches(id)
        else -> false
    }
}