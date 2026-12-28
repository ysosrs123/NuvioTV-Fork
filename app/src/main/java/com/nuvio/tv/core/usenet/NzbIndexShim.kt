package com.nuvio.tv.core.usenet

import com.nuvio.tv.core.streams.streamSourceKey

/**
 * NZBIndex appears in the native source list only when its readiness flag is on.
 * The full ReSeq search implementation depends on a diverged usenet stack and was
 * intentionally not ported; keeping the identity constants so source lists match.
 */
object NzbIndex {
    const val NAME = "NZBIndex"
    val SOURCE_KEY = streamSourceKey("https://api.nzbindex.com/api")
}
