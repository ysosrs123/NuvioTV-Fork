package com.nuvio.tv.domain.deeplink

sealed interface AppDeepLink {
    data class Meta(
        val type: String,
        val id: String
    ) : AppDeepLink

    data class AddonInstall(
        val manifestUrl: String
    ) : AppDeepLink

    data object ScoutAsk : AppDeepLink
    data object AiKeys : AppDeepLink
    data class Search(val query: String?) : AppDeepLink
}
