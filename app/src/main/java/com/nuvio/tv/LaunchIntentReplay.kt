package com.nuvio.tv

import android.content.Intent

/**
 * Whether the intent passed to `onCreate` is a fresh launch to act on. After process death
 * Android recreates the activity with its original intent (and restores the back stack), and
 * Recents can relaunch with it too; acting on a replayed Continue Watching launch reopens the
 * episode the app was first launched for, not the one being watched.
 */
internal fun isFreshLaunchIntent(hasSavedInstanceState: Boolean, intentFlags: Int): Boolean =
    !hasSavedInstanceState && intentFlags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0

/**
 * The link in the intent passed to `onCreate`, only when it is a fresh launch. A recreate (a language change) keeps the
 * intent the activity was last given, so following its link again reopens a page the viewer had already closed.
 */
internal fun launchDeepLink(dataString: String?, hasSavedInstanceState: Boolean, intentFlags: Int): String? =
    dataString?.trim()?.takeIf { it.isNotBlank() && isFreshLaunchIntent(hasSavedInstanceState, intentFlags) }
