package com.nuvio.tv.ui.v2.atmosphere

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.ui.theme.NuvioTheme

@Composable
fun AtmosphereGreeting(modifier: Modifier = Modifier) {
    val scene = LocalAtmosphere.current ?: return
    if (!scene.active.greeting || scene.profileName.isBlank()) return
    val res = atmosphereGreetingRes(scene.active.theme, scene.active.phase) ?: return
    Text(
        text = stringResource(res, scene.profileName),
        style = MaterialTheme.typography.titleMedium,
        color = NuvioTheme.colors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}
