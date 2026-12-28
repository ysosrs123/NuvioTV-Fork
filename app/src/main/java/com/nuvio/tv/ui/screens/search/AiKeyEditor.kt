@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.search

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import com.nuvio.tv.core.gemini.AiAccount
import com.nuvio.tv.core.gemini.AiProvider
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Lets the user pick an AI provider and store its API key for this profile. */
@Composable
internal fun AiKeyEditor(account: AiAccount, onDone: () -> Unit) {
    val active by account.activeProfile.collectAsState()
    val revision by account.revisions.collectAsState()
    val current = remember(active, revision) { account.provider(active) }
    var provider by remember(active, current) { mutableStateOf(current) }
    val configured = remember(active, revision, provider) { account.hasKey(active, provider) }
    val scope = rememberCoroutineScope()
    var value by remember(active, provider) { mutableStateOf("") }
    var busy by remember(active) { mutableStateOf(false) }
    var message by remember(active, provider) { mutableStateOf<String?>(null) }

    fun save(remove: Boolean) {
        if (busy) return
        busy = true
        val owner = active
        val choice = provider
        val key = value.trim()
        scope.launch {
            try {
                account.configure(owner, choice, key, remove)
                value = ""
                if (remove) message = "Key removed." else onDone()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                message = "Unable to save the provider settings on this device."
            } finally {
                busy = false
            }
        }
    }

    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AiProvider.entries.forEach { choice ->
            DiscoveryButton(choice.label, primary = choice == provider, enabled = !busy) { provider = choice }
        }
    }
    Spacer(Modifier.height(4.dp))
    Text("Discovery, Flick Pick and Sports Hub use the selected provider's API allowance.",
        color = NuvioTheme.colors.TextSecondary)
    OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth(), enabled = !busy,
        label = { Text("${provider.label} API key", color = NuvioTheme.colors.TextSecondary) }, singleLine = true,
        placeholder = { if (configured) Text("Key saved", color = NuvioTheme.colors.TextSecondary) },
        visualTransformation = PasswordVisualTransformation())
    message?.let { Text(it, color = NuvioTheme.colors.TextPrimary) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DiscoveryButton("Use ${provider.label}", primary = true, enabled = (configured || value.isNotBlank()) && !busy) { save(false) }
        if (configured) DiscoveryButton("Remove key", enabled = !busy) { save(true) }
        DiscoveryButton("Done", enabled = !busy, onClick = onDone)
    }
}

@Composable
internal fun DiscoveryButton(label: String, modifier: Modifier = Modifier, enabled: Boolean = true,
    primary: Boolean = false, onClick: () -> Unit) {
    val colors = NuvioTheme.colors
    val container = if (primary) colors.MutedAccent else colors.TintedControl
    val content = if (primary) colors.TextInverse else colors.TextPrimary
    Button(onClick = onClick, modifier = modifier, enabled = enabled,
        shape = ButtonDefaults.shape(RoundedCornerShape(12.dp)),
        scale = ButtonDefaults.scale(focusedScale = 1.02f),
        colors = ButtonDefaults.colors(
            containerColor = container,
            contentColor = content,
            focusedContainerColor = colors.PaleFocus,
            focusedContentColor = colors.TextInverse
        )) {
        Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}