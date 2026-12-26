package com.nuvio.tv.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.qr.QrCodeGenerator
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionButton
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionRow
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A web page to read on a phone: many TVs have no browser to open it in. */
@Composable
internal fun WebLinkDialog(title: String, url: String, onDismiss: () -> Unit) {
    val code by produceState<ImageBitmap?>(null, url) {
        value = withContext(Dispatchers.Default) {
            runCatching { QrCodeGenerator.generate(url, size = 360, margin = 1).asImageBitmap() }.getOrNull()
        }
    }
    val close = remember { FocusRequester() }
    LaunchedEffect(Unit) { close.requestFocusAfterFrames() }
    NuvioDialog(onDismiss = onDismiss, title = title, subtitle = stringResource(R.string.web_link_scan)) {
        Box(Modifier.size(180.dp).align(Alignment.CenterHorizontally), contentAlignment = Alignment.Center) {
            code?.let {
                Image(
                    bitmap = it,
                    contentDescription = null,
                    modifier = Modifier.background(Color.White, RoundedCornerShape(NuvioTheme.radii.sm)).padding(6.dp).size(168.dp)
                )
            }
        }
        Text(
            text = url.removePrefix("https://"),
            style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
            color = NuvioTheme.colors.TextPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        SettingsDialogActionRow {
            SettingsDialogActionButton(
                text = stringResource(R.string.action_close),
                onClick = onDismiss,
                modifier = Modifier.focusRequester(close)
            )
        }
    }
}
