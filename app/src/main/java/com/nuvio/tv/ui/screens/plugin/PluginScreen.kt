@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.plugin

import com.nuvio.tv.ui.light.paintedLine
import com.nuvio.tv.ui.v2.components.arcControlLine
import com.nuvio.tv.ui.v2.components.arcSurface
import com.nuvio.tv.ui.v2.components.SurfaceKind
import com.nuvio.tv.ui.v2.components.arcDrawsControl
import com.nuvio.tv.ui.v2.components.ArcOwnSurface
import com.nuvio.tv.ui.v2.components.arcInset
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionButton
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionRow
import com.nuvio.tv.ui.theme.NuvioPrimitives
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.screens.settings.SettingsPageAtmosphere
import com.nuvio.tv.ui.screens.settings.settingsItemColor
import com.nuvio.tv.ui.screens.settings.SettingsSecondaryCardRadius
import com.nuvio.tv.ui.screens.settings.settingsItemShape
import com.nuvio.tv.ui.screens.settings.settingsPillOn
import com.nuvio.tv.ui.screens.settings.settingsRowText
import com.nuvio.tv.ui.screens.settings.settingsSubmenuCardColor
import com.nuvio.tv.ui.screens.settings.settingsSubmenuSurface
import com.nuvio.tv.ui.screens.settings.isV2Settings

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.focus.focusRestorer
import androidx.tv.material3.Border
import com.nuvio.tv.ui.light.Button
import com.nuvio.tv.ui.light.ButtonDefaults
import com.nuvio.tv.ui.light.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import com.nuvio.tv.ui.light.Surface
import androidx.tv.material3.Switch
import androidx.tv.material3.Text
import com.nuvio.tv.domain.model.LocalScraperResult
import com.nuvio.tv.domain.model.PluginRepository
import com.nuvio.tv.domain.model.ScraperInfo
import com.nuvio.tv.ui.components.LoadingIndicator
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R

@Composable
fun PluginScreen(
    viewModel: PluginViewModel = hiltViewModel(),
    onBackPress: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()

    BackHandler { onBackPress() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(NuvioTheme.colors.Background)
    ) {
        SettingsPageAtmosphere()
        PluginScreenContent(
            uiState = uiState,
            viewModel = viewModel
        )
    }
}

@Composable
fun PluginScreenContent(
    uiState: PluginUiState = PluginUiState(),
    viewModel: PluginViewModel = hiltViewModel(),
    showHeader: Boolean = true
) {
    var repoUrl by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val manageFromPhoneFocusRequester = remember { FocusRequester() }
    val deleteDialogFocusRequester = remember { FocusRequester() }
    val pluginGroupingFocusRequester = remember { FocusRequester() }
    val repoDeleteFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    var repoPendingDeletion by remember { mutableStateOf<PluginRepository?>(null) }
    var repoRefocusRequester by remember { mutableStateOf<FocusRequester?>(null) }
    var hasEnteredQrMode by remember { mutableStateOf(false) }
    val chooseButtonFocus = remember { mutableMapOf<String, FocusRequester>() }
    var chooserReturnRepoId by remember { mutableStateOf<String?>(null) }
    val chooserOpen = uiState.providerChooser != null

    LaunchedEffect(chooserOpen) {
        if (chooserOpen) {
            chooserReturnRepoId = uiState.providerChooser?.repoId
        } else {
            val repoId = chooserReturnRepoId ?: return@LaunchedEffect
            chooserReturnRepoId = null
            if (chooseButtonFocus[repoId]?.requestFocusAfterFrames() != true) {
                listState.scrollToItem(0)
                manageFromPhoneFocusRequester.requestFocusAfterFrames()
            }
        }
    }

    LaunchedEffect(repoPendingDeletion) {
        if (repoPendingDeletion != null) {
            repeat(2) { withFrameNanos { } }
            runCatching { deleteDialogFocusRequester.requestFocus() }
        }
    }

    LaunchedEffect(repoRefocusRequester) {
        val requester = repoRefocusRequester ?: return@LaunchedEffect
        repeat(2) { withFrameNanos { } }
        runCatching { requester.requestFocus() }
        repoRefocusRequester = null
    }

    DisposableEffect(Unit) {
        onDispose { viewModel.stopQrMode() }
    }

    LaunchedEffect(uiState.isQrModeActive) {
        if (uiState.isQrModeActive) {
            hasEnteredQrMode = true
        } else if (hasEnteredQrMode && uiState.pendingRepoChange == null) {
            repeat(2) { withFrameNanos { } }
            manageFromPhoneFocusRequester.requestFocus()
            hasEnteredQrMode = false
        }
    }

    // Clear messages after delay
    LaunchedEffect(uiState.successMessage) {
        if (uiState.successMessage != null) {
            delay(3000)
            viewModel.onEvent(PluginUiEvent.ClearSuccess)
        }
    }

    LaunchedEffect(uiState.errorMessage) {
        if (uiState.errorMessage != null) {
            delay(5000)
            viewModel.onEvent(PluginUiEvent.ClearError)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = NuvioTheme.spacing.xxxl, vertical = NuvioTheme.spacing.xl)
        ) {
            val chooser = uiState.providerChooser
            if (chooser != null) {
                ProviderChooserPage(state = chooser, onEvent = viewModel::onEvent)
            } else
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(bottom = NuvioTheme.spacing.xxl),
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg),
                modifier = Modifier
                    .fillMaxSize()
                    .focusRestorer(manageFromPhoneFocusRequester)
            ) {
            if (viewModel.isReadOnly) {
                item {
                    androidx.compose.material3.Card(
                        modifier = Modifier.fillMaxWidth().settingsSubmenuSurface(NuvioTheme.radii.md),
                        colors = androidx.compose.material3.CardDefaults.cardColors(
                            containerColor = settingsSubmenuCardColor(settingsItemColor(NuvioTheme.colors.BackgroundCard))
                        ),
                        shape = settingsItemShape(NuvioTheme.radii.md)
                    ) {
                        androidx.tv.material3.Text(
                            text = stringResource(R.string.plugin_readonly_notice),
                            style = androidx.tv.material3.MaterialTheme.typography.bodyMedium,
                            color = com.nuvio.tv.ui.theme.NuvioTheme.colors.TextSecondary,
                            modifier = Modifier.padding(NuvioTheme.spacing.lg)
                        )
                    }
                }
            }

            if (uiState.syncedReposToReview.isNotEmpty()) {
                item(key = "synced_repos_notice") {
                    SyncedReposNotice(
                        repoNames = uiState.syncedReposToReview.map { it.name.ifBlank { it.url } },
                        onChooseProviders = {
                            uiState.syncedReposToReview.firstOrNull()?.let {
                                viewModel.onEvent(PluginUiEvent.OpenProviderChooser(it.id))
                            }
                        },
                        onAcknowledge = {
                            runCatching { manageFromPhoneFocusRequester.requestFocus() }
                            viewModel.onEvent(PluginUiEvent.AcknowledgeSyncedRepos)
                        }
                    )
                }
            }

            if (!viewModel.isReadOnly) {
                item {
                    AddRepositoryInline(
                        url = repoUrl,
                        onUrlChange = { repoUrl = it },
                        onConfirm = {
                            if (repoUrl.isNotBlank()) {
                                viewModel.onEvent(PluginUiEvent.AddRepository(repoUrl))
                                repoUrl = ""
                            }
                        },
                        isLoading = uiState.isAddingRepo
                    )
                }

                // Manage from phone card
                item {
                    ManageFromPhoneCard(
                        onClick = { viewModel.onEvent(PluginUiEvent.StartQrMode) },
                        focusRequester = manageFromPhoneFocusRequester
                    )
                }
            }

            item {
                PluginsEnabledCard(
                    pluginsEnabled = uiState.pluginsEnabled,
                    isReadOnly = viewModel.isReadOnly,
                    onPluginsEnabledChange = { viewModel.onEvent(PluginUiEvent.SetPluginsEnabled(it)) }
                )
            }

            item {
                PluginStreamGroupingCard(
                    groupStreamsByRepository = uiState.groupStreamsByRepository,
                    isReadOnly = viewModel.isReadOnly,
                    focusRequester = pluginGroupingFocusRequester,
                    onGroupStreamsByRepositoryChange = {
                        viewModel.onEvent(PluginUiEvent.SetGroupStreamsByRepository(it))
                    }
                )
            }

            // Repositories section
            item {
                Text(
                    text = stringResource(R.string.plugin_repositories_section, uiState.repositories.size),
                    style = MaterialTheme.typography.titleLarge,
                    color = NuvioTheme.colors.TextPrimary
                )
            }

            if (uiState.repositories.isEmpty()) {
                item {
                    EmptyState(
                        message = stringResource(R.string.plugin_no_repos),
                        modifier = Modifier.padding(vertical = NuvioTheme.spacing.xl)
                    )
                }
            }

            items(uiState.repositories, key = { it.id }) { repo ->
                val repoScrapers = uiState.scrapers.filter { it.repositoryId == repo.id }
                RepositoryCard(
                    repository = repo,
                    repoScrapers = repoScrapers,
                    onRefresh = { viewModel.onEvent(PluginUiEvent.RefreshRepository(repo.id)) },
                    onRemove = { repoPendingDeletion = repo },
                    onToggleAll = { enabled ->
                        viewModel.onEvent(PluginUiEvent.ToggleAllScrapersForRepo(repo.id, enabled))
                    },
                    onChooseProviders = { viewModel.onEvent(PluginUiEvent.OpenProviderChooser(repo.id)) },
                    chooseFocusRequester = chooseButtonFocus.getOrPut(repo.id) { FocusRequester() },
                    removeFocusRequester = repoDeleteFocusRequesters.getOrPut(repo.id) { FocusRequester() },
                    isLoading = uiState.isLoading,
                    isReadOnly = viewModel.isReadOnly
                )
            }

            // Scrapers section
            if (uiState.scrapers.isNotEmpty()) {
                item {
                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.lg))
                    Text(
                        text = stringResource(R.string.plugin_providers_section, uiState.scrapers.size),
                        style = MaterialTheme.typography.titleLarge,
                        color = NuvioTheme.colors.TextPrimary
                    )
                }

                items(uiState.scrapers, key = { it.id }) { scraper ->
                    ScraperCard(
                        scraper = scraper,
                        outcome = uiState.outcomes[scraper.id],
                        onToggle = { enabled ->
                            viewModel.onEvent(PluginUiEvent.ToggleScraper(scraper.id, enabled))
                        },
                        onTest = { viewModel.onEvent(PluginUiEvent.TestScraper(scraper.id)) },
                        isTesting = uiState.isTesting && uiState.testScraperId == scraper.id,
                        testResults = if (uiState.testScraperId == scraper.id) uiState.testResults else null,
                        testDiagnostics = if (uiState.testScraperId == scraper.id) uiState.testDiagnostics else null,
                        isReadOnly = viewModel.isReadOnly
                    )
                }
            }
            }
        }

    // Success/Error Messages
    MessageOverlay(
        successMessage = uiState.successMessage,
        errorMessage = uiState.errorMessage
    )

    uiState.pendingRepoAdd?.let {
        TrustRepoDialog(
            onConfirm = { viewModel.onEvent(PluginUiEvent.ConfirmPendingRepoAdd) },
            onDismiss = { viewModel.onEvent(PluginUiEvent.DismissPendingRepoAdd) }
        )
    }

    if (uiState.isQrModeActive || uiState.pendingRepoChange != null || uiState.pendingScraperEnable != null) {
        if (uiState.isQrModeActive) {
            QrCodeOverlay(
                qrBitmap = uiState.qrCodeBitmap,
                serverUrl = uiState.serverUrl,
                code = uiState.serverCode,
                onClose = { viewModel.onEvent(PluginUiEvent.StopQrMode) },
                hasPendingChange = uiState.pendingRepoChange != null
            )
        }

        uiState.pendingRepoChange?.let { pending ->
            ConfirmRepoChangesDialog(
                pendingChange = pending,
                onConfirm = { viewModel.onEvent(PluginUiEvent.ConfirmPendingRepoChange) },
                onReject = { viewModel.onEvent(PluginUiEvent.RejectPendingRepoChange) }
            )
        }

        uiState.pendingScraperEnable?.let { pending ->
            ConfirmScraperEnableDialog(
                scraperName = pending.scraperName,
                onConfirm = { viewModel.onEvent(PluginUiEvent.ConfirmPendingScraperEnable) },
                onDismiss = { viewModel.onEvent(PluginUiEvent.DismissPendingScraperEnable) }
            )
        }
    }

    repoPendingDeletion?.let { repo ->
        NuvioDialog(
            onDismiss = {
                repoRefocusRequester = repoDeleteFocusRequesters[repo.id]
                repoPendingDeletion = null
            },
            title = stringResource(R.string.plugin_repo_delete_confirm_title),
            subtitle = stringResource(R.string.plugin_repo_delete_confirm_message),
            suppressFirstKeyUp = false
        ) {
            SettingsDialogActionRow {
                SettingsDialogActionButton(
                    text = stringResource(R.string.plugin_repo_delete_no),
                    onClick = {
                        repoRefocusRequester = repoDeleteFocusRequesters[repo.id]
                        repoPendingDeletion = null
                    },
                    modifier = Modifier.focusRequester(deleteDialogFocusRequester)
                )
                SettingsDialogActionButton(
                    text = stringResource(R.string.plugin_repo_delete_yes),
                    onClick = {
                        val index = uiState.repositories.indexOfFirst { it.id == repo.id }
                        val neighborId = uiState.repositories.getOrNull(index + 1)?.id
                            ?: uiState.repositories.getOrNull(index - 1)?.id
                        repoRefocusRequester = neighborId?.let { repoDeleteFocusRequesters[it] }
                            ?: pluginGroupingFocusRequester
                        viewModel.onEvent(PluginUiEvent.RemoveRepository(repo.id))
                        repoPendingDeletion = null
                    },
                    primary = true
                )
            }
        }
    }
    }
}

@Composable
private fun PluginStreamGroupingCard(
    groupStreamsByRepository: Boolean,
    isReadOnly: Boolean,
    focusRequester: FocusRequester,
    onGroupStreamsByRepositoryChange: (Boolean) -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    Surface(
        onClick = {
            if (!isReadOnly) {
                onGroupStreamsByRepositoryChange(!groupStreamsByRepository)
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .pluginFocus(pill = true)
            .settingsSubmenuSurface(NuvioTheme.radii.md)
            .onFocusChanged { isFocused = it.isFocused }
            .focusRequester(focusRequester)
            .semantics {
                role = Role.Switch
                toggleableState = if (groupStreamsByRepository) ToggleableState.On else ToggleableState.Off
            },
        colors = ClickableSurfaceDefaults.colors(
            containerColor = settingsSubmenuCardColor(settingsItemColor(NuvioTheme.colors.BackgroundCard)),
            focusedContainerColor = pluginFocusedFill()
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = pluginFocusedBorder(settingsItemShape(NuvioTheme.radii.md))
        ),
        shape = ClickableSurfaceDefaults.shape(settingsItemShape(NuvioTheme.radii.md)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = if (isV2Settings()) 1f else 1.01f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(if (isV2Settings()) 14.dp else 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.plugin_group_by_repository_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = settingsRowText(NuvioTheme.colors.TextPrimary, isFocused)
                )
                Spacer(modifier = Modifier.height(NuvioTheme.spacing.xs))
                Text(
                    text = stringResource(R.string.plugin_group_by_repository_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = settingsRowText(NuvioTheme.colors.TextSecondary, isFocused, secondary = true)
                )
            }

            Spacer(modifier = Modifier.width(NuvioTheme.spacing.lg))

            Switch(
                checked = groupStreamsByRepository,
                onCheckedChange = null,
                colors = pluginSwitchColors(isFocused)
            )
        }
    }
}

@Composable
private fun PluginsEnabledCard(
    pluginsEnabled: Boolean,
    isReadOnly: Boolean,
    onPluginsEnabledChange: (Boolean) -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    Surface(
        onClick = {
            if (!isReadOnly) {
                onPluginsEnabledChange(!pluginsEnabled)
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .pluginFocus(pill = true)
            .settingsSubmenuSurface(NuvioTheme.radii.md)
            .onFocusChanged { isFocused = it.isFocused }
            .semantics {
                role = Role.Switch
                toggleableState = if (pluginsEnabled) ToggleableState.On else ToggleableState.Off
            },
        colors = ClickableSurfaceDefaults.colors(
            containerColor = settingsSubmenuCardColor(settingsItemColor(NuvioTheme.colors.BackgroundCard)),
            focusedContainerColor = pluginFocusedFill()
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = pluginFocusedBorder(settingsItemShape(NuvioTheme.radii.md))
        ),
        shape = ClickableSurfaceDefaults.shape(settingsItemShape(NuvioTheme.radii.md)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = if (isV2Settings()) 1f else 1.01f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(if (isV2Settings()) 14.dp else 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.plugin_enable_plugins_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = settingsRowText(NuvioTheme.colors.TextPrimary, isFocused)
                )
                Spacer(modifier = Modifier.height(NuvioTheme.spacing.xs))
                Text(
                    text = stringResource(R.string.plugin_enable_plugins_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = settingsRowText(NuvioTheme.colors.TextSecondary, isFocused, secondary = true)
                )
            }

            Spacer(modifier = Modifier.width(NuvioTheme.spacing.lg))

            Switch(
                checked = pluginsEnabled,
                onCheckedChange = null,
                colors = pluginSwitchColors(isFocused)
            )
        }
    }
}

@Composable
private fun AddRepositoryInline(
    url: String,
    onUrlChange: (String) -> Unit,
    onConfirm: () -> Unit,
    isLoading: Boolean
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val textFieldFocusRequester = remember { FocusRequester() }
    var isEditing by remember { mutableStateOf(false) }

    // When isEditing changes to true, focus the text field and show keyboard
    LaunchedEffect(isEditing) {
        if (isEditing) {
            textFieldFocusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth().settingsSubmenuSurface(NuvioTheme.radii.md),
        colors = CardDefaults.cardColors(containerColor = settingsSubmenuCardColor(settingsItemColor(NuvioTheme.colors.BackgroundCard))),
        shape = settingsItemShape(NuvioTheme.radii.md)
    ) {
        Column(modifier = Modifier.padding(if (isV2Settings()) 14.dp else 20.dp)) {
            Text(
                text = stringResource(R.string.plugin_add_repository),
                style = MaterialTheme.typography.titleMedium,
                color = NuvioTheme.colors.TextPrimary
            )
            Spacer(modifier = Modifier.height(NuvioTheme.spacing.md))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Surface always stays in the tree for stable D-pad focus
                val restLine = arcControlLine(NuvioTheme.colors.Border)
                ArcOwnSurface(
                    onClick = { isEditing = true },
                    modifier = Modifier.weight(1f).then(if (arcDrawsControl()) Modifier else Modifier.pluginFocus()),
                    rest = settingsItemColor(NuvioTheme.colors.BackgroundElevated),
                    focusedRest = NuvioTheme.colors.BackgroundElevated,
                    holdsFocus = isV2Settings(),
                    border = ClickableSurfaceDefaults.border(
                        border = Border(
                            border = BorderStroke(NuvioTheme.spacing.hairline, restLine),
                            shape = settingsItemShape(NuvioTheme.radii.md)
                        ),
                        focusedBorder = pluginFocusedBorder(settingsItemShape(NuvioTheme.radii.md))
                    ),
                    shape = settingsItemShape(NuvioTheme.radii.md),
                    scale = 1f
                ) { focusedInk ->
                    Box(modifier = Modifier.padding(NuvioTheme.spacing.md)) {
                        BasicTextField(
                            value = url,
                            onValueChange = onUrlChange,
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(textFieldFocusRequester)
                                .onFocusChanged {
                                    if (!it.isFocused && isEditing) {
                                        isEditing = false
                                        keyboardController?.hide()
                                    }
                                },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Text,
                                imeAction = ImeAction.Done,
                                autoCorrectEnabled = false
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    onConfirm()
                                    isEditing = false
                                    keyboardController?.hide()
                                    focusManager.clearFocus(force = true)
                                }
                            ),
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = focusedInk ?: NuvioTheme.colors.TextPrimary,
                                textDirection = TextDirection.Content
                            ),
                            cursorBrush = SolidColor(if (isEditing) NuvioTheme.colors.Primary else Color.Transparent),
                            decorationBox = { innerTextField ->
                                if (url.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.plugin_url_or_short_code_placeholder),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = focusedInk ?: NuvioTheme.colors.TextTertiary
                                    )
                                }
                                innerTextField()
                            }
                        )
                    }
                }

                Button(
                    onClick = {
                        onConfirm()
                        isEditing = false
                        keyboardController?.hide()
                        focusManager.clearFocus(force = true)
                    },
                    enabled = !isLoading && url.isNotBlank(),
                    modifier = Modifier
                        .pluginFocus(RoundedCornerShape(50))
                        .focusProperties { end = FocusRequester.Cancel }
                        .semantics { role = Role.Button },
                    colors = ButtonDefaults.colors(
                        containerColor = NuvioTheme.colors.Secondary,
                        focusedContainerColor = NuvioTheme.colors.SecondaryVariant,
                        contentColor = NuvioTheme.colors.OnSecondary,
                        focusedContentColor = NuvioTheme.colors.OnSecondaryVariant
                    ),
                    border = ButtonDefaults.border(
                        focusedBorder = pluginFocusedBorder(RoundedCornerShape(50))
                    )
                ) {
                    if (isLoading) {
                        LoadingIndicator(modifier = Modifier.size(18.dp))
                    } else {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = stringResource(R.string.cd_add),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(NuvioTheme.spacing.sm))
                    Text(stringResource(R.string.plugin_add_btn))
                }
            }
            Text(
                text = stringResource(R.string.plugin_install_notice),
                style = MaterialTheme.typography.bodySmall,
                color = NuvioTheme.colors.TextTertiary,
                modifier = Modifier.padding(top = NuvioTheme.spacing.sm)
            )
        }
    }
}

@Composable
private fun ManageFromPhoneCard(
    onClick: () -> Unit,
    focusRequester: FocusRequester
) {
    var isFocused by remember { mutableStateOf(false) }

    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .pluginFocus(pill = true)
            .settingsSubmenuSurface(SettingsSecondaryCardRadius)
            .focusRequester(focusRequester)
            .onFocusChanged { isFocused = it.isFocused }
            .semantics { role = Role.Button },
        colors = ClickableSurfaceDefaults.colors(
            containerColor = settingsSubmenuCardColor(settingsItemColor(NuvioTheme.colors.BackgroundCard)),
            focusedContainerColor = pluginFocusedFill()
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = pluginFocusedBorder(settingsItemShape(SettingsSecondaryCardRadius))
        ),
        shape = ClickableSurfaceDefaults.shape(settingsItemShape(SettingsSecondaryCardRadius)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = if (isV2Settings()) 1f else 1.01f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(if (isV2Settings()) 14.dp else 20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.QrCode2,
                    contentDescription = null,
                    modifier = Modifier.size(28.dp),
                    tint = settingsRowText(if (isFocused) NuvioTheme.colors.Secondary else NuvioTheme.colors.TextSecondary, isFocused)
                )
                Spacer(modifier = Modifier.width(NuvioTheme.spacing.lg))
                Column {
                    Text(
                        text = stringResource(R.string.plugin_manage_from_phone_title),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = settingsRowText(NuvioTheme.colors.TextPrimary, isFocused)
                    )
                    Text(
                        text = stringResource(R.string.plugin_manage_from_phone_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = settingsRowText(NuvioTheme.colors.TextSecondary, isFocused, secondary = true)
                    )
                }
            }
            Icon(
                imageVector = Icons.Default.PhoneAndroid,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = settingsRowText(NuvioTheme.colors.TextSecondary, isFocused, secondary = true)
            )
        }
    }
}

@Composable
private fun QrCodeOverlay(
    qrBitmap: Bitmap?,
    serverUrl: String?,
    code: String?,
    onClose: () -> Unit,
    hasPendingChange: Boolean = false
) {
    val focusRequester = remember { FocusRequester() }
    var closeFocused by remember { mutableStateOf(false) }

    LaunchedEffect(hasPendingChange) {
        if (!hasPendingChange) {
            focusRequester.requestFocus()
        }
    }

    BackHandler { onClose() }
    com.nuvio.tv.ui.screens.addon.PhonePageWatch(hasPendingChange, onClose)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(com.nuvio.tv.ui.v2.components.arcSurfaceColor(Color.Black.copy(alpha = 0.85f))),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = stringResource(R.string.plugin_qr_instruction),
                style = MaterialTheme.typography.bodyMedium,
                color = NuvioTheme.colors.TextSecondary,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(NuvioTheme.spacing.lg))

            if (qrBitmap != null) {
                Image(
                    bitmap = qrBitmap.asImageBitmap(),
                    contentDescription = stringResource(R.string.cd_qr_code),
                    modifier = Modifier.size(220.dp),
                    contentScale = ContentScale.Fit
                )
            }

            Spacer(modifier = Modifier.height(NuvioTheme.spacing.md))

            if (serverUrl != null) {
                Text(
                    text = serverUrl,
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextTertiary,
                    textAlign = TextAlign.Center
                )
            }

            if (code != null) com.nuvio.tv.ui.screens.addon.PhonePageCode(code)

            Spacer(modifier = Modifier.height(NuvioTheme.spacing.xl))

            Surface(
                onClick = onClose,
                modifier = Modifier
                    .pluginFocus(RoundedCornerShape(50), pill = true)
                    .focusRequester(focusRequester)
                    .onFocusChanged { closeFocused = it.isFocused }
                    .semantics { role = Role.Button },
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = NuvioTheme.colors.Surface,
                    focusedContainerColor = pluginFocusedFill()
                ),
                border = ClickableSurfaceDefaults.border(
                    focusedBorder = pluginFocusedBorder(RoundedCornerShape(50))
                ),
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = NuvioTheme.spacing.xl, vertical = NuvioTheme.spacing.md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = settingsRowText(NuvioTheme.colors.TextPrimary, closeFocused)
                    )
                    Spacer(modifier = Modifier.width(NuvioTheme.spacing.sm))
                    Text(
                        text = stringResource(R.string.plugin_qr_close),
                        color = settingsRowText(NuvioTheme.colors.TextPrimary, closeFocused)
                    )
                }
            }
        }
    }
}

@Composable
private fun ConfirmRepoChangesDialog(
    pendingChange: PendingRepoChangeInfo,
    onConfirm: () -> Unit,
    onReject: () -> Unit
) {
    val focusRequester = remember { FocusRequester() }
    val scrollState = rememberScrollState()

    LaunchedEffect(Unit) {
        focusRequester.requestFocusAfterFrames()
    }

    NuvioDialog(
        onDismiss = onReject,
        title = stringResource(R.string.plugin_confirm_title),
        subtitle = stringResource(R.string.plugin_confirm_subtitle),
        width = 560.dp
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp)
                .arcInset(settingsItemShape(NuvioTheme.radii.md), NuvioTheme.colors.Surface)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(NuvioTheme.spacing.md)
                    .verticalScroll(scrollState)
            ) {
                if (pendingChange.addedUrls.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.plugin_confirm_added),
                        style = MaterialTheme.typography.titleSmall,
                        color = NuvioTheme.colors.Success,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = NuvioTheme.spacing.xs)
                    )
                    pendingChange.addedUrls.forEach { url ->
                        Text(
                            text = "+ $url",
                            style = MaterialTheme.typography.bodySmall,
                            color = NuvioTheme.colors.Success,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = NuvioTheme.spacing.sm, bottom = NuvioTheme.spacing.xxs)
                        )
                    }
                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.sm))
                }

                if (pendingChange.removedUrls.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.plugin_confirm_removed),
                        style = MaterialTheme.typography.titleSmall,
                        color = NuvioTheme.colors.Error,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = NuvioTheme.spacing.xs)
                    )
                    pendingChange.removedUrls.forEach { url ->
                        Text(
                            text = "- $url",
                            style = MaterialTheme.typography.bodySmall,
                            color = NuvioTheme.colors.Error,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = NuvioTheme.spacing.sm, bottom = NuvioTheme.spacing.xxs)
                        )
                    }
                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.sm))
                }

                if (pendingChange.addedUrls.isEmpty() && pendingChange.removedUrls.isEmpty()) {
                    Text(
                        text = stringResource(R.string.plugin_confirm_no_changes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = NuvioTheme.colors.TextSecondary
                    )
                }
            }
        }

        if (pendingChange.addedUrls.isNotEmpty()) {
            Text(
                text = stringResource(R.string.plugin_trust_message),
                style = MaterialTheme.typography.bodySmall,
                color = NuvioTheme.colors.Warning,
                modifier = Modifier.fillMaxWidth()
            )
        }
        Text(
            text = stringResource(R.string.plugin_confirm_total, pendingChange.proposedUrls.size),
            style = MaterialTheme.typography.bodySmall,
            color = NuvioTheme.colors.TextTertiary,
            modifier = Modifier.fillMaxWidth()
        )
        if (pendingChange.isApplying) {
            LoadingIndicator(modifier = Modifier.size(36.dp).align(Alignment.CenterHorizontally))
        } else {
            SettingsDialogActionRow {
                SettingsDialogActionButton(
                    text = stringResource(R.string.plugin_confirm_reject),
                    onClick = onReject,
                    modifier = Modifier.focusRequester(focusRequester)
                )
                SettingsDialogActionButton(
                    text = stringResource(R.string.plugin_confirm_confirm),
                    onClick = onConfirm,
                    primary = true
                )
            }
        }
    }
}

@Composable
private fun TrustRepoDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        focusRequester.requestFocusAfterFrames()
    }

    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.plugin_trust_title),
        subtitle = stringResource(R.string.plugin_trust_message),
        width = 560.dp
    ) {
        SettingsDialogActionRow {
            SettingsDialogActionButton(
                text = stringResource(R.string.plugin_risky_enable_cancel),
                onClick = onDismiss,
                modifier = Modifier.focusRequester(focusRequester)
            )
            SettingsDialogActionButton(
                text = stringResource(R.string.plugin_trust_confirm),
                onClick = onConfirm,
                primary = true
            )
        }
    }
}

@Composable
private fun SyncedReposNotice(
    repoNames: List<String>,
    onChooseProviders: () -> Unit,
    onAcknowledge: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().settingsSubmenuSurface(SettingsSecondaryCardRadius),
        colors = CardDefaults.cardColors(containerColor = settingsSubmenuCardColor(settingsItemColor(NuvioTheme.colors.BackgroundCard))),
        shape = settingsItemShape(SettingsSecondaryCardRadius)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(if (isV2Settings()) 14.dp else 20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                modifier = Modifier.size(28.dp),
                tint = NuvioTheme.colors.Warning
            )
            Spacer(modifier = Modifier.width(NuvioTheme.spacing.lg))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.plugin_synced_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = NuvioTheme.colors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = repoNames.joinToString(", "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = NuvioTheme.colors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(R.string.plugin_synced_message),
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextSecondary
                )
                Text(
                    text = stringResource(R.string.plugin_synced_off),
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextPrimary
                )
                Spacer(modifier = Modifier.height(NuvioTheme.spacing.sm))
                Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
                    SettingsDialogActionButton(
                        text = stringResource(R.string.plugin_choose_button),
                        onClick = onChooseProviders,
                        primary = true
                    )
                    SettingsDialogActionButton(
                        text = stringResource(R.string.plugin_synced_ok),
                        onClick = onAcknowledge
                    )
                }
            }
        }
    }
}

@Composable
private fun ConfirmScraperEnableDialog(
    scraperName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        focusRequester.requestFocusAfterFrames()
    }

    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.plugin_risky_enable_title),
        subtitle = stringResource(R.string.plugin_risky_enable_message, scraperName),
        width = 560.dp
    ) {
        SettingsDialogActionRow {
            SettingsDialogActionButton(text = stringResource(R.string.plugin_risky_enable_cancel), onClick = onDismiss)
            SettingsDialogActionButton(
                text = stringResource(R.string.plugin_risky_enable_confirm),
                onClick = onConfirm,
                primary = true,
                modifier = Modifier.focusRequester(focusRequester)
            )
        }
    }
}

@Composable
private fun RepositoryCard(
    repository: PluginRepository,
    repoScrapers: List<ScraperInfo>,
    onRefresh: () -> Unit,
    onRemove: () -> Unit,
    onChooseProviders: () -> Unit = {},
    chooseFocusRequester: FocusRequester? = null,
    onToggleAll: (Boolean) -> Unit,
    removeFocusRequester: FocusRequester,
    isLoading: Boolean,
    isReadOnly: Boolean = false
) {
    val enabledCount = repoScrapers.count { it.enabled }
    val allEnabled = repoScrapers.isNotEmpty() && enabledCount == repoScrapers.size
    val anyEnabled = enabledCount > 0
    var isToggleFocused by remember { mutableStateOf(false) }
    var isRefreshFocused by remember { mutableStateOf(false) }
    var isRemoveFocused by remember { mutableStateOf(false) }
    var isChooseFocused by remember { mutableStateOf(false) }
    val isCardFocused = isToggleFocused || isChooseFocused || isRefreshFocused || isRemoveFocused
    val cutRing = !isV2Settings() && com.nuvio.tv.ui.v2.components.ObsidianGlass.originalCutRing()
    val cardBorderColor = animateColorAsState(
        targetValue = if (isCardFocused && !isV2Settings()) NuvioTheme.colors.FocusRing else Color.Transparent,
        label = "repositoryCardBorder"
    )
    val cardScale by animateFloatAsState(
        targetValue = if (isCardFocused && !isV2Settings()) 1.01f else 1f,
        label = "repositoryCardScale"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = cardScale
                scaleY = cardScale
            }
            .arcSurface(SurfaceKind.PLAIN, settingsItemShape(SettingsSecondaryCardRadius), NuvioTheme.colors.BackgroundCard)
            .paintedLine(
                width = if (isCardFocused && !cutRing) NuvioTheme.spacing.xxs else NuvioTheme.spacing.none,
                shape = settingsItemShape(SettingsSecondaryCardRadius)
            ) { cardBorderColor.value }
            .then(with(com.nuvio.tv.ui.v2.components.ObsidianGlass) { Modifier.originalCutRing(settingsItemShape(SettingsSecondaryCardRadius), { isCardFocused }, cutRing) })
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(NuvioTheme.spacing.lg),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = repository.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = NuvioTheme.colors.TextPrimary
                )
                Spacer(modifier = Modifier.height(NuvioTheme.spacing.xs))
                Text(
                    text = stringResource(R.string.plugin_providers_count, repository.scraperCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextSecondary
                )
                Text(
                    text = stringResource(R.string.plugin_updated_format, formatDate(repository.lastUpdated)),
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextSecondary
                )
            }

            if (!isReadOnly) Row(
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (repoScrapers.isNotEmpty()) {
                    Surface(
                        onClick = { onToggleAll(!anyEnabled) },
                        modifier = Modifier
                            .pluginFocus(pill = true)
                            .onFocusChanged { isToggleFocused = it.isFocused }
                            .semantics {
                                role = Role.Switch
                                toggleableState = if (anyEnabled) ToggleableState.On else ToggleableState.Off
                            },
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = NuvioTheme.colors.Surface,
                            focusedContainerColor = pluginFocusedFill()
                        ),
                        border = ClickableSurfaceDefaults.border(
                            focusedBorder = pluginFocusedBorder(settingsItemShape(NuvioTheme.radii.md))
                        ),
                        shape = ClickableSurfaceDefaults.shape(settingsItemShape(NuvioTheme.radii.md)),
                        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = NuvioTheme.spacing.md, vertical = NuvioTheme.spacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "$enabledCount/${repoScrapers.size}",
                                style = MaterialTheme.typography.bodySmall,
                                color = settingsRowText(if (anyEnabled) NuvioTheme.colors.Secondary else NuvioTheme.colors.TextSecondary, isToggleFocused)
                            )
                            Switch(
                                checked = anyEnabled,
                                onCheckedChange = null,
                                colors = pluginSwitchColors(isToggleFocused)
                            )
                        }
                    }
                }

                if (repoScrapers.size > 1) {
                    Button(
                        onClick = onChooseProviders,
                        enabled = !isLoading,
                        modifier = Modifier
                            .then(if (chooseFocusRequester != null) Modifier.focusRequester(chooseFocusRequester) else Modifier)
                            .pluginFocus(pill = true)
                            .onFocusChanged { isChooseFocused = it.isFocused }
                            .semantics { role = Role.Button },
                        colors = ButtonDefaults.colors(
                            containerColor = NuvioTheme.colors.Surface,
                            contentColor = NuvioTheme.colors.TextSecondary,
                            focusedContainerColor = pluginFocusedFill(),
                            focusedContentColor = pluginFocusedContent(NuvioTheme.colors.Primary)
                        ),
                        border = if (settingsPillOn()) ButtonDefaults.border(border = Border.None, focusedBorder = Border.None) else ButtonDefaults.border(),
                        shape = ButtonDefaults.shape(settingsItemShape(NuvioTheme.radii.md))
                    ) {
                        Text(stringResource(R.string.plugin_choose_button))
                    }
                }

                Button(
                    onClick = onRefresh,
                    enabled = !isLoading,
                    modifier = Modifier
                        .pluginFocus(pill = true)
                        .onFocusChanged { isRefreshFocused = it.isFocused }
                        .semantics { role = Role.Button },
                    colors = ButtonDefaults.colors(
                        containerColor = NuvioTheme.colors.Surface,
                        contentColor = NuvioTheme.colors.TextSecondary,
                        focusedContainerColor = pluginFocusedFill(),
                        focusedContentColor = pluginFocusedContent(NuvioTheme.colors.Primary)
                    ),
                    border = if (settingsPillOn()) ButtonDefaults.border(border = Border.None, focusedBorder = Border.None) else ButtonDefaults.border(),
                    shape = ButtonDefaults.shape(settingsItemShape(NuvioTheme.radii.md))
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = stringResource(R.string.cd_refresh)
                    )
                }

                Button(
                    onClick = onRemove,
                    enabled = !isLoading,
                    modifier = Modifier
                        .pluginFocus(pill = true)
                        .focusRequester(removeFocusRequester)
                        .onFocusChanged { isRemoveFocused = it.isFocused }
                        .semantics { role = Role.Button },
                    colors = ButtonDefaults.colors(
                        containerColor = NuvioTheme.colors.Surface,
                        contentColor = NuvioTheme.colors.TextSecondary,
                        focusedContainerColor = pluginFocusedFill(),
                        focusedContentColor = pluginFocusedContent(NuvioTheme.colors.Error)
                    ),
                    border = if (settingsPillOn()) ButtonDefaults.border(border = Border.None, focusedBorder = Border.None) else ButtonDefaults.border(),
                    shape = ButtonDefaults.shape(settingsItemShape(NuvioTheme.radii.md))
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = stringResource(R.string.cd_remove)
                    )
                }
            }
        }
    }
}

@Composable
private fun ScraperCard(
    scraper: ScraperInfo,
    outcome: com.nuvio.tv.core.plugin.PluginRunOutcome? = null,
    onToggle: (Boolean) -> Unit,
    onTest: () -> Unit,
    isTesting: Boolean,
    testResults: List<LocalScraperResult>?,
    testDiagnostics: com.nuvio.tv.core.plugin.TestDiagnostics? = null,
    isReadOnly: Boolean = false
) {
    var showResults by remember { mutableStateOf(false) }
    var isTestFocused by remember { mutableStateOf(false) }
    var isToggleFocused by remember { mutableStateOf(false) }
    val isCardFocused = isTestFocused || isToggleFocused
    val cutRing = !isV2Settings() && com.nuvio.tv.ui.v2.components.ObsidianGlass.originalCutRing()
    val cardBorderColor = animateColorAsState(
        targetValue = if (isCardFocused && !isV2Settings()) NuvioTheme.colors.FocusRing else Color.Transparent,
        label = "scraperCardBorder"
    )
    val cardScale by animateFloatAsState(
        targetValue = if (isCardFocused && !isV2Settings()) 1.01f else 1f,
        label = "scraperCardScale"
    )

    LaunchedEffect(testResults, testDiagnostics) {
        showResults = testResults != null || testDiagnostics != null
    }

    // Use Box instead of focusable Surface to allow child focus
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = cardScale
                scaleY = cardScale
            }
            .arcSurface(SurfaceKind.PLAIN, settingsItemShape(SettingsSecondaryCardRadius), NuvioTheme.colors.BackgroundCard)
            .paintedLine(
                width = if (isCardFocused && !cutRing) NuvioTheme.spacing.xxs else NuvioTheme.spacing.none,
                shape = settingsItemShape(SettingsSecondaryCardRadius)
            ) { cardBorderColor.value }
            .then(with(com.nuvio.tv.ui.v2.components.ObsidianGlass) { Modifier.originalCutRing(settingsItemShape(SettingsSecondaryCardRadius), { isCardFocused }, cutRing) })
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(NuvioTheme.spacing.lg)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
                    ) {
                        Text(
                            text = scraper.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = NuvioTheme.colors.TextPrimary
                        )

                        // Type badges
                        scraper.supportedTypes.forEach { type ->
                            TypeBadge(type = type)
                        }
                    }

                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.xs))

                    Text(
                        text = stringResource(R.string.plugin_version, scraper.version),
                        style = MaterialTheme.typography.bodySmall,
                        color = NuvioTheme.colors.TextSecondary
                    )

                    if (scraper.enabled) {
                        val (statusText, statusColor) = pluginOutcomeLabel(outcome)
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelMedium,
                            color = statusColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Test button
                    Button(
                        onClick = onTest,
                        enabled = !isTesting && scraper.enabled,
                        modifier = Modifier
                            .focusProperties { start = FocusRequester.Cancel }
                            .pluginFocus(pill = true)
                            .onFocusChanged { isTestFocused = it.isFocused }
                            .semantics { role = Role.Button },
                        colors = ButtonDefaults.colors(
                            containerColor = NuvioTheme.colors.Surface,
                            contentColor = NuvioTheme.colors.TextPrimary,
                            focusedContainerColor = pluginFocusedFill(),
                            focusedContentColor = pluginFocusedContent(NuvioTheme.colors.Primary)
                        ),
                        border = if (settingsPillOn()) ButtonDefaults.border(border = Border.None, focusedBorder = Border.None) else ButtonDefaults.border(),
                        shape = ButtonDefaults.shape(settingsItemShape(NuvioTheme.radii.md))
                    ) {
                        if (isTesting) {
                            LoadingIndicator(modifier = Modifier.size(NuvioTheme.spacing.lg))
                        } else {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = stringResource(R.string.cd_test),
                                modifier = Modifier.size(NuvioTheme.spacing.lg)
                            )
                        }
                        Spacer(modifier = Modifier.width(NuvioTheme.spacing.xs))
                        Text(stringResource(R.string.plugin_test_btn))
                    }

                    // Enable toggle
                    if (!isReadOnly) {
                        // The card carries the name as visible text, but the toggle is its own
                        // node, so without this a screen reader hears only "switch, on".
                        val toggleLabel = stringResource(R.string.cd_enable_scraper, scraper.name)
                        Surface(
                            onClick = { onToggle(!scraper.enabled) },
                            modifier = Modifier
                                .pluginFocus(pill = true)
                                .onFocusChanged { isToggleFocused = it.isFocused }
                                .semantics {
                                    role = Role.Switch
                                    contentDescription = toggleLabel
                                    toggleableState = if (scraper.enabled) ToggleableState.On else ToggleableState.Off
                                },
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = NuvioTheme.colors.Surface,
                                focusedContainerColor = pluginFocusedFill()
                            ),
                            border = ClickableSurfaceDefaults.border(
                                focusedBorder = pluginFocusedBorder(settingsItemShape(NuvioTheme.radii.md))
                            ),
                            shape = ClickableSurfaceDefaults.shape(settingsItemShape(NuvioTheme.radii.md)),
                            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Switch(
                                    checked = scraper.enabled,
                                    onCheckedChange = null,
                                    colors = pluginSwitchColors(isToggleFocused)
                                )
                            }
                        }
                    }
                }
            }

            // Test results with diagnostics
            AnimatedVisibility(visible = showResults && (testResults != null || testDiagnostics != null)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = NuvioTheme.spacing.md)
                ) {
                    // Diagnostic steps — collapsible, click to expand/collapse
                    if (testDiagnostics != null && testDiagnostics.steps.isNotEmpty()) {
                        var diagnosticsExpanded by remember { mutableStateOf(false) }
                        val standardRing = NuvioTheme.colors.Primary
                        ArcOwnSurface(
                            onClick = { diagnosticsExpanded = !diagnosticsExpanded },
                            rest = NuvioTheme.colors.Surface,
                            ink = NuvioTheme.colors.TextSecondary,
                            shape = RoundedCornerShape(6.dp),
                            border = ClickableSurfaceDefaults.border(
                                focusedBorder = if (isV2Settings()) Border.None else Border(
                                    BorderStroke(NuvioTheme.spacing.xxs, standardRing),
                                    shape = RoundedCornerShape(6.dp)
                                )
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (arcDrawsControl()) Modifier else Modifier.pluginFocus(RoundedCornerShape(6.dp)))
                                .semantics { role = Role.Button }
                        ) { focusedInk ->
                            Column(modifier = Modifier.padding(NuvioTheme.spacing.sm)) {
                                Text(
                                    text = if (diagnosticsExpanded) stringResource(R.string.plugin_diagnostics_collapse) else stringResource(R.string.plugin_diagnostics_expand),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = focusedInk ?: NuvioTheme.colors.TextTertiary
                                )
                                androidx.compose.animation.AnimatedVisibility(visible = diagnosticsExpanded) {
                                    Text(
                                        text = testDiagnostics.steps.joinToString("\n"),
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(top = NuvioTheme.spacing.xs)
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(NuvioTheme.spacing.sm))
                    }

                    Text(
                        text = stringResource(R.string.plugin_test_results, testResults?.size ?: 0),
                        style = MaterialTheme.typography.bodySmall,
                        color = NuvioTheme.colors.TextSecondary
                    )
                    Spacer(modifier = Modifier.height(NuvioTheme.spacing.sm))

                    testResults?.take(3)?.forEach { result ->
                        TestResultItem(result = result)
                        Spacer(modifier = Modifier.height(NuvioTheme.spacing.xs))
                    }

                    if ((testResults?.size ?: 0) > 3) {
                        Text(
                            text = stringResource(R.string.plugin_and_more, testResults!!.size - 3),
                            style = MaterialTheme.typography.bodySmall,
                            color = NuvioTheme.colors.TextSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun TypeBadge(type: String) {
    val color = when (type.lowercase()) {
        "movie" -> NuvioTheme.colors.Success
        "series", "show", "tv" -> NuvioTheme.colors.Info
        else -> NuvioTheme.colors.TextSecondary
    }

    Box(
        modifier = Modifier
            .background(
                color = color.copy(alpha = 0.2f),
                shape = RoundedCornerShape(NuvioTheme.radii.xs)
            )
            .padding(horizontal = 6.dp, vertical = NuvioTheme.spacing.xxs)
    ) {
        Text(
            text = type.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = color
        )
    }
}

@Composable
private fun TestResultItem(result: LocalScraperResult) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .arcInset(RoundedCornerShape(6.dp), NuvioTheme.colors.Surface)
            .padding(NuvioTheme.spacing.sm)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = result.title,
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                result.quality?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelSmall,
                        color = NuvioTheme.colors.Primary
                    )
                }
            }

            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = NuvioPrimitives.success,
                modifier = Modifier.size(NuvioTheme.spacing.lg)
            )
        }
    }
}


@Composable
private fun EmptyState(
    message: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = NuvioTheme.colors.TextSecondary,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun MessageOverlay(
    successMessage: String?,
    errorMessage: String?
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(NuvioTheme.spacing.xl),
        contentAlignment = Alignment.BottomCenter
    ) {
        AnimatedVisibility(
            visible = successMessage != null || errorMessage != null,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            val isSuccess = successMessage != null
            val message = successMessage ?: errorMessage ?: ""

            Surface(
                onClick = { },
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = if (isSuccess)
                        NuvioPrimitives.green700.copy(alpha = 0.9f)
                    else
                        NuvioPrimitives.red600.copy(alpha = 0.9f)
                ),
                shape = ClickableSurfaceDefaults.shape(settingsItemShape(NuvioTheme.radii.md))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = NuvioTheme.spacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
                ) {
                    Icon(
                        imageVector = if (isSuccess) Icons.Default.Check else Icons.Default.Close,
                        contentDescription = null,
                        tint = Color.White
                    )
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White
                    )
                }
            }
        }
    }
}

private fun formatDate(timestamp: Long): String {
    val locale = Locale.getDefault()
    return SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, "dMMMy"), locale).format(Date(timestamp))
}
