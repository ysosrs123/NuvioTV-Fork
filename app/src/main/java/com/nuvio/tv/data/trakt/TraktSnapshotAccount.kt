package com.nuvio.tv.data.trakt

import com.nuvio.tv.data.local.TraktAuthState

internal val TraktAuthState.traktAccount: String?
    get() = userSlug?.takeIf(String::isNotBlank) ?: username?.takeIf(String::isNotBlank)

/**
 * A snapshot saved for one Trakt account is not used for another one signed in on the same profile, nor one without an
 * account stamp once the signed-in account is known.
 */
internal fun TraktSyncSnapshot.belongsToOtherAccount(account: String?): Boolean =
    account != null && !account.equals(this.account, ignoreCase = true)
