package com.nuvio.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import com.nuvio.tv.R
import com.nuvio.tv.core.tracking.LibraryMembershipLookup
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.accentBrush

val LocalLibraryMembershipLookup = staticCompositionLocalOf<State<LibraryMembershipLookup>> {
    mutableStateOf(LibraryMembershipLookup { _, _ -> false })
}

@Composable
fun PosterCornerMarker(
    isWatched: Boolean,
    itemId: String?,
    itemType: String?,
    modifier: Modifier = Modifier,
    isInLibrary: Boolean? = null,
    watchedMarker: @Composable (Modifier) -> Unit = { WatchedMarker(modifier = it) },
    libraryMarker: @Composable (Modifier) -> Unit = { LibraryMarker(modifier = it) }
) {
    when {
        isWatched -> watchedMarker(modifier)
        isInLibrary != null -> if (isInLibrary) libraryMarker(modifier)
        itemId != null && itemType != null -> if (rememberPosterInLibrary(itemId, itemType)) libraryMarker(modifier)
    }
}

@Composable
fun rememberPosterInLibrary(itemId: String, itemType: String): Boolean {
    val lookup = LocalLibraryMembershipLookup.current
    val inLibrary by remember(lookup, itemId, itemType) {
        derivedStateOf { lookup.value.contains(itemId, itemType) }
    }
    return inLibrary
}

@Composable
fun LibraryMarker(
    modifier: Modifier = Modifier,
    size: Dp = 21.dp,
    iconSize: Dp = 14.dp
) {
    val palette = NuvioTheme.palette

    Box(
        modifier = modifier
            .size(size)
            .shadow(10.dp, shape = CircleShape, spotColor = Color.Transparent)
            .background(palette.accentBrush(), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Default.Bookmark,
            tint = palette.onSecondary.copy(alpha = 0.8f),
            contentDescription = stringResource(R.string.cd_in_library),
            modifier = Modifier.size(iconSize)
        )
    }
}
