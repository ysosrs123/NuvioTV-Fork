package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.core.profile.ProfileManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import javax.inject.Inject
import javax.inject.Singleton

/** Words the profile looked for in a stream list, newest first, so they need no typing again. They stay on this box. */
@Singleton
class StreamFilterWords @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    val words: Flow<List<String>> = profileManager.activeProfileId
        .flatMapLatest { factory.dataOffMain(it, FEATURE, Dispatchers.IO) }
        .map { decode(it[wordsKey]) }
        .distinctUntilChanged()

    suspend fun remember(word: String) = withContext(Dispatchers.IO) {
        factory.get(profileManager.activeProfileId.value, FEATURE).edit { it[wordsKey] = JSONArray(withNewest(decode(it[wordsKey]), word)).toString() }
        Unit
    }

    internal companion object {
        const val FEATURE = "stream_filter_words"
        private const val KEPT = 4
        private val wordsKey = stringPreferencesKey("words")

        fun withNewest(words: List<String>, word: String): List<String> {
            val clean = word.trim()
            return if (clean.isEmpty()) words else (listOf(clean) + words.filter { !it.equals(clean, ignoreCase = true) }).take(KEPT)
        }

        fun decode(raw: String?): List<String> = raw?.let { text ->
            runCatching { JSONArray(text).let { array -> (0 until array.length()).map(array::getString) } }.getOrNull()
        }.orEmpty()
    }
}
