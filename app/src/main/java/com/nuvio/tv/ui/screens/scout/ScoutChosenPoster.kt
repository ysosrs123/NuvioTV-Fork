package com.nuvio.tv.ui.screens.scout

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import coil3.compose.AsyncImage

/** The viewer's own poster for a title, or Scout's when there is none or it doesn't load. The picture on screen stays until the next one is ready. */
@Composable
internal fun ScoutChosenPoster(chosen: String?, poster: String?, name: String, modifier: Modifier) {
    var failed by remember(chosen) { mutableStateOf(false) }
    var shown by remember { mutableStateOf(poster) }
    val wanted = chosen?.takeUnless { failed } ?: poster
    Box(modifier.semantics { contentDescription = name; role = Role.Image }) {
        scoutPosterLayers(shown, wanted).forEach { address ->
            key(address) {
                AsyncImage(
                    model = address,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    onSuccess = { if (address == wanted) shown = address },
                    onError = { if (address == chosen) failed = true },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

/** Bottom first: two pictures only while the wanted one is still loading. */
internal fun scoutPosterLayers(shown: String?, wanted: String?): List<String> = listOfNotNull(shown, wanted).distinct()
