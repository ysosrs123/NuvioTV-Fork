package com.nuvio.tv.core.profile

internal object ProfileStartGate {

    /** How long the start screen waits for a returning account's sign-in before opening with what the box has. */
    const val AUTH_WAIT_MS = 6_000L

    /** Null while the saved PIN states have not been read yet. Signing out removes every PIN. */
    fun hasPin(signedOut: Boolean, savedPinStates: Map<Int, Boolean>?, profileId: Int): Boolean? =
        if (signedOut) false else savedPinStates?.let { it[profileId] == true }

    /**
     * The profile list at start: more than one profile, a PIN on the shown one, or asked for. [hasPin] is the real PIN
     * state; a relaxed PIN choice only lets the remembered profile open by itself, which happens before this is read.
     * [unpicked]: the profile in use was removed, so the one that took its place waits for a pick, even mid-session.
     */
    fun showPicker(
        selectedThisSession: Boolean,
        profileCount: Int,
        hasPin: Boolean?,
        pickerRequested: Boolean,
        unpicked: Boolean = false
    ): Boolean = unpicked || (!selectedThisSession && (profileCount > 1 || hasPin == true || pickerRequested))

    /**
     * The start screen stays up until the remembered profile has had its chance to open by itself, so the profile
     * list is not drawn for a frame before Home.
     */
    fun holdStartScreen(
        authLoading: Boolean,
        shownHasPin: Boolean?,
        autoSelectChecked: Boolean,
        authWaitOver: Boolean = false
    ): Boolean = (authLoading && !authWaitOver) || shownHasPin == null || !autoSelectChecked

    /** Whether the PIN is asked when Arc starts; null while the PIN state is not known yet. */
    fun asksAtStart(hasPin: Boolean?, ask: PinAsk?): Boolean? = (ask ?: PinAsk.EVERY_TIME).atStart(hasPin)

    /** [savedHasPin] is for the profile id as saved on disk, which the shown one can lag behind at start. */
    fun canAutoSelect(
        rememberLastProfile: Boolean,
        hasEverSelectedProfile: Boolean,
        shownHasPin: Boolean?,
        savedHasPin: Boolean?,
        unpicked: Boolean = false
    ): Boolean = !unpicked && rememberLastProfile && hasEverSelectedProfile && shownHasPin == false && savedHasPin == false

    /**
     * Back on the profile list goes back to Home when the list was opened from inside the app ([openedFrom]) and that
     * profile is still the active one. Never into a profile whose PIN is asked to open it, or not known yet.
     */
    fun backReturnsHome(openedFrom: Int?, activeProfileId: Int, hasPin: Boolean?, ask: PinAsk?): Boolean =
        openedFrom != null && openedFrom == activeProfileId && hasPin != null &&
            !(ask ?: PinAsk.EVERY_TIME).toOpen(hasPin)
}
