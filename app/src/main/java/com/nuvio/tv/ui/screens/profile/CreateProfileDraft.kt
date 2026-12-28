package com.nuvio.tv.ui.screens.profile

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nuvio.tv.core.ratinglimit.RatingLimit

internal const val NEW_PROFILE_COLOR = "#1E88E5"

/** What the page for a new profile holds. It outlives the page, so nothing is lost while the PIN is asked for. */
@Stable
internal class CreateProfileDraft(pinGiven: Boolean = false) {
    var name by mutableStateOf("")
    var colorHex by mutableStateOf(NEW_PROFILE_COLOR)
    var avatarId by mutableStateOf<String?>(null)
    var copyFromProfileId by mutableStateOf<Int?>(null)
    var copyProviderCredentials by mutableStateOf(false)
    var copyServerSignIns by mutableStateOf(false)
    var ratingLimit by mutableStateOf<RatingLimit?>(null)
    var tab by mutableStateOf(com.nuvio.tv.ui.components.ProfileEditorTab.Avatar)

    /** The main profile's PIN was entered or set since the page was asked for. */
    var pinGiven = pinGiven

    /** That PIN was set here, which the message at the end says as well. */
    var pinSetFor: String? = null

    /** Create was pressed, so coming back from the PIN starts there again. */
    var startOnCreate = false

    fun asked() = NewProfile(
        name = name,
        colorHex = colorHex,
        avatarId = avatarId,
        copyFromProfileId = copyFromProfileId,
        copyProviderCredentials = copyProviderCredentials,
        copyServerSignIns = copyProviderCredentials && copyServerSignIns,
        ratingLimit = ratingLimit
    )
}

internal data class NewProfile(
    val name: String,
    val colorHex: String,
    val avatarId: String?,
    val copyFromProfileId: Int?,
    val copyProviderCredentials: Boolean,
    val copyServerSignIns: Boolean,
    val ratingLimit: RatingLimit?
)

internal enum class CreateStep { CREATE, ENTER_PIN, SET_PIN }

/** A limit rests on the main profile's PIN: it is entered first, or set first when there is none. */
internal fun createStep(limit: RatingLimit?, pinGiven: Boolean, ownerHasPin: Boolean): CreateStep = when {
    limit == null || pinGiven -> CreateStep.CREATE
    ownerHasPin -> CreateStep.ENTER_PIN
    else -> CreateStep.SET_PIN
}
