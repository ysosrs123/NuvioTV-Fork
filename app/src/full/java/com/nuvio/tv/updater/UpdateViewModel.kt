package com.nuvio.tv.updater

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.R
import com.nuvio.tv.updater.model.AppUpdate
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "UpdateInstall"

data class UpdateUiState(
    val isChecking: Boolean = false,
    val update: AppUpdate? = null,
    val isUpdateAvailable: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadProgress: Float? = null,
    val downloadedApkPath: String? = null,
    val showBanner: Boolean = false,
    val showUnknownSourcesDialog: Boolean = false,
    val errorMessage: String? = null,
    val feedbackMessage: String? = null,
    val updateBannerEnabled: Boolean = true,
    val autoInstallEnabled: Boolean = false,
    val autoInstallSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
    val autoInstallNoticeEnabled: Boolean = true,
    /** Updates the user installs carry dex metadata; off sends them through the system installer screen. */
    val optimizeDuringInstall: Boolean = false,
    val optimizeDuringInstallSupported: Boolean = ApkInstaller.supportsDexMetadata,
    /** Asks before the first optimized install since the setting was turned on, as the app closes with nothing on screen. */
    val showOptimizedInstallNotice: Boolean = false,
    /** Release installed automatically since the last launch, shown in the banner until dismissed. */
    val installedUpdate: AppUpdate? = null
)

@HiltViewModel
class UpdateViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val updateRepository: UpdateRepository,
    private val updatePreferences: UpdatePreferences,
    private val downloadStore: UpdateDownloadStore
) : ViewModel() {

    private val _uiState = MutableStateFlow(UpdateUiState())
    val uiState: StateFlow<UpdateUiState> = _uiState.asStateFlow()
    private var updateCheckJob: Job? = null
    private var installJob: Job? = null

    init {
        viewModelScope.launch {
            val enabled = updatePreferences.updateBannerEnabled.first()
            try { updatePreferences.initializeForkStream() } catch (_: java.io.IOException) { /* Retry next launch. */ }
            val autoInstallEnabled = updatePreferences.autoInstallEnabled.first()
            val autoInstallNoticeEnabled = updatePreferences.autoInstallNoticeEnabled.first()
            val optimizeDuringInstall = updatePreferences.optimizeDuringInstall.first()
            _uiState.update {
                it.copy(
                    updateBannerEnabled = enabled,
                    autoInstallEnabled = autoInstallEnabled,
                    autoInstallNoticeEnabled = autoInstallNoticeEnabled,
                    optimizeDuringInstall = optimizeDuringInstall
                )
            }
            downloadStore.clearIfInstalled()
            consumeAutoInstalledUpdate()
            syncBackgroundJobs()
            if (enabled && !BuildConfig.IS_DEBUG_BUILD) {
                checkForUpdates(force = false, showNoUpdateFeedback = false)
            }
        }
    }

    fun checkForUpdates(force: Boolean, showNoUpdateFeedback: Boolean) {
        if (!BuildConfig.UPDATE_CHECK_ENABLED) {
            _uiState.update {
                it.copy(
                    isChecking = false,
                    // A manual About-screen check gets the standard "no update" feedback.
                    feedbackMessage = if (showNoUpdateFeedback) {
                        context.getString(R.string.update_latest_version)
                    } else {
                        null
                    }
                )
            }
            return
        }
        if (_uiState.value.isDownloading) return
        if (!force && !_uiState.value.updateBannerEnabled) return

        updateCheckJob?.cancel()
        updateCheckJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isChecking = true,
                    showBanner = false,
                    showUnknownSourcesDialog = false,
                    errorMessage = null,
                    feedbackMessage = null
                )
            }

            val dismissedTag = updatePreferences.ignoredTag.first()
            val result = updateRepository.getLatestUpdate(AbiSelector.forThisDevice(context))
            try { updatePreferences.setLastCheckAtMs(System.currentTimeMillis()) } catch (_: java.io.IOException) { /* Check result remains usable. */ }

            result
                .onSuccess { update ->
                    val remoteNewer = VersionUtils.isRemoteNewer(update.tag, BuildConfig.VERSION_NAME, update.versionCode, BuildConfig.VERSION_CODE.toLong())
                    val downloadedFile = if (remoteNewer) downloadStore.downloadedFileFor(update) else null
                    // The release just installed carries the notes the "updated" banner can show.
                    val installedUpdate = _uiState.value.installedUpdate?.let { installed ->
                        if (installed.tag == update.tag) update else installed
                    }
                    if (remoteNewer && downloadedFile == null && update.dismissalKey != dismissedTag && !BuildConfig.IS_DEBUG_BUILD) {
                        UpdateJobService.scheduleCheckNow(context)
                    }
                    val shouldShow = UpdateBannerPolicy.shouldShow(
                        isRemoteNewer = remoteNewer,
                        force = force,
                        bannerEnabled = _uiState.value.updateBannerEnabled,
                        dismissedTag = dismissedTag,
                        updateTag = update.tag,
                        updateKey = update.dismissalKey
                    )

                    _uiState.update { state ->
                        state.copy(
                            isChecking = false,
                            update = update.takeIf { remoteNewer },
                            isUpdateAvailable = remoteNewer,
                            isDownloading = false,
                            downloadProgress = null,
                            downloadedApkPath = downloadedFile?.absolutePath
                                ?: state.downloadedApkPath.takeIf { remoteNewer && state.update == update },
                            showBanner = shouldShow || installedUpdate != null,
                            installedUpdate = installedUpdate,
                            showUnknownSourcesDialog = false,
                            errorMessage = null,
                            feedbackMessage = if (showNoUpdateFeedback && !remoteNewer) {
                                context.getString(R.string.update_latest_version)
                            } else {
                                null
                            }
                        )
                    }
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            isChecking = false,
                            update = null,
                            isUpdateAvailable = false,
                            isDownloading = false,
                            downloadProgress = null,
                            downloadedApkPath = null,
                            showBanner = it.installedUpdate != null,
                            showUnknownSourcesDialog = false,
                            errorMessage = null,
                            feedbackMessage = if (showNoUpdateFeedback) {
                                if (error is NoEligibleUpdateException) {
                                    context.getString(R.string.update_latest_version)
                                } else {
                                    error.message ?: context.getString(R.string.update_error_check_failed)
                                }
                            } else {
                                null
                            }
                        )
                    }
                }
        }
    }

    fun dismissBanner() {
        val state = _uiState.value
        _uiState.update {
            it.copy(
                showBanner = false,
                showUnknownSourcesDialog = false,
                errorMessage = null,
                installedUpdate = null
            )
        }
        val tag = state.update?.dismissalKey
        if (tag != null) {
            viewModelScope.launch {
                updatePreferences.setIgnoredTag(tag)
            }
        }
    }

    fun dismissUnknownSourcesDialog() {
        _uiState.update { it.copy(showUnknownSourcesDialog = false) }
    }

    fun consumeFeedbackMessage() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    fun setUpdateBannerEnabled(enabled: Boolean) {
        val changed = _uiState.value.updateBannerEnabled != enabled
        _uiState.update {
            it.copy(
                updateBannerEnabled = enabled,
                showBanner = if (enabled) it.showBanner else false,
                showUnknownSourcesDialog = if (enabled) it.showUnknownSourcesDialog else false
            )
        }
        viewModelScope.launch {
            updatePreferences.setUpdateBannerEnabled(enabled)
            syncBackgroundJobs()
            if (enabled && changed && !BuildConfig.IS_DEBUG_BUILD) {
                checkForUpdates(force = false, showNoUpdateFeedback = false)
            }
        }
    }

    fun downloadUpdate() {
        if (_uiState.value.isDownloading || _uiState.value.isChecking) return
        val update = _uiState.value.update ?: return
        _uiState.update { it.copy(isDownloading = true) }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isDownloading = true,
                    downloadProgress = 0f,
                    errorMessage = null
                )
            }

            val result = withContext(Dispatchers.IO) {
                downloadStore.download(update) { downloaded, total ->
                    val progress = if (total != null && total > 0) {
                        (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                    } else {
                        null
                    }
                    _uiState.update { it.copy(downloadProgress = progress) }
                }.mapCatching { file ->
                    ApkInstaller.validateUpdate(context, file, update.versionCode, update.assetSizeBytes)
                    file
                }
            }

            result
                .onSuccess { file ->
                    _uiState.update {
                        it.copy(
                            isDownloading = false,
                            downloadProgress = null,
                            downloadedApkPath = file.absolutePath,
                            errorMessage = null
                        )
                    }
                    installUpdateOrRequestPermission()
                }
                .onFailure { error ->
                    downloadStore.clear()
                    _uiState.update {
                        it.copy(
                            isDownloading = false,
                            downloadProgress = null,
                            downloadedApkPath = null,
                            errorMessage = error.message ?: context.getString(R.string.update_error_download_failed),
                            showBanner = true
                        )
                    }
                }
        }
    }

    /** Copying the APK into an install session takes many seconds on a slow box; a second press meanwhile does nothing. */
    fun installUpdateOrRequestPermission() {
        if (installJob?.isActive == true) return
        val apkPath = _uiState.value.downloadedApkPath ?: return
        val apkFile = File(apkPath)
        if (!apkFile.exists()) {
            _uiState.update {
                it.copy(
                    errorMessage = context.getString(R.string.update_error_apk_missing),
                    showBanner = true
                )
            }
            return
        }

        installJob = viewModelScope.launch {
            val validation = withContext(Dispatchers.IO) {
                runCatching {
                    ApkInstaller.validateUpdate(context, apkFile, _uiState.value.update?.versionCode,
                        _uiState.value.update?.assetSizeBytes)
                }
            }
            if (validation.isFailure) {
                _uiState.update { it.copy(errorMessage = validation.exceptionOrNull()?.message, showBanner = true) }
                return@launch
            }
            if (!ApkInstaller.canRequestPackageInstalls(context)) {
                _uiState.update { it.copy(showUnknownSourcesDialog = true, showBanner = true) }
                return@launch
            }
            _uiState.update { it.copy(showUnknownSourcesDialog = false) }
            // Without dex metadata a session install gains nothing over the system installer, whose screen stays up
            // while the app is closed for the install and offers to open it again.
            val useSystemInstaller = !ApkInstaller.supportsDexMetadata || !_uiState.value.optimizeDuringInstall
            if (!useSystemInstaller && !updatePreferences.optimizedInstallNoticeShown.first()) {
                _uiState.update { it.copy(showOptimizedInstallNotice = true) }
                return@launch
            }
            withContext(Dispatchers.IO) {
                if (useSystemInstaller) {
                    runCatching { ApkInstaller.launchSystemInstaller(context, apkFile) }
                } else {
                    runCatching { ApkInstaller.install(context, apkFile, background = false) }
                        .recoverCatching {
                            Log.w(TAG, "Session install failed, falling back to the system installer", it)
                            ApkInstaller.launchSystemInstaller(context, apkFile)
                        }
                }
            }.onFailure { error ->
                _uiState.update { it.copy(errorMessage = error.message, showBanner = true) }
            }
        }
    }

    fun confirmOptimizedInstall() {
        _uiState.update { it.copy(showOptimizedInstallNotice = false) }
        viewModelScope.launch {
            updatePreferences.setOptimizedInstallNoticeShown()
            installUpdateOrRequestPermission()
        }
    }

    // Leaves the setting on, so the notice comes back with the next update.
    fun installWithSystemInstaller() {
        _uiState.update { it.copy(showOptimizedInstallNotice = false) }
        val apkFile = _uiState.value.downloadedApkPath?.let(::File) ?: return
        viewModelScope.launch(Dispatchers.IO) { launchSystemInstaller(apkFile) }
    }

    fun dismissOptimizedInstallNotice() {
        _uiState.update { it.copy(showOptimizedInstallNotice = false) }
    }

    private fun launchSystemInstaller(apkFile: File) {
        runCatching { ApkInstaller.launchSystemInstaller(context, apkFile) }
            .onFailure { error -> Log.w(TAG, "System installer failed", error) }
    }

    // Shows the "updated" banner once after the idle job installed a release, then forgets it.
    private suspend fun consumeAutoInstalledUpdate() {
        val tag = updatePreferences.autoInstalledTag.first() ?: return
        val code = updatePreferences.autoInstalledCode.first()
        val installedCode = BuildConfig.VERSION_CODE.toLong()
        // Still newer than the installed version means the install has not happened yet.
        if (VersionUtils.isRemoteNewer(tag, BuildConfig.VERSION_NAME, code, installedCode)) return
        updatePreferences.setAutoInstalledTag(null)
        if (VersionUtils.isRemoteNewer(BuildConfig.VERSION_NAME, tag, installedCode, code)) return
        if (!_uiState.value.autoInstallNoticeEnabled) return
        val installed = AppUpdate(
            tag = tag,
            title = tag,
            notes = "",
            releaseUrl = null,
            assetName = "",
            assetUrl = "",
            assetSizeBytes = null
        )
        _uiState.update { it.copy(installedUpdate = installed, showBanner = true) }
    }

    fun setAutoInstallNoticeEnabled(enabled: Boolean) {
        _uiState.update { it.copy(autoInstallNoticeEnabled = enabled) }
        viewModelScope.launch { updatePreferences.setAutoInstallNoticeEnabled(enabled) }
    }

    fun setOptimizeDuringInstall(enabled: Boolean) {
        _uiState.update { it.copy(optimizeDuringInstall = enabled) }
        viewModelScope.launch { updatePreferences.setOptimizeDuringInstall(enabled) }
    }

    fun setAutoInstallEnabled(enabled: Boolean) {
        _uiState.update { it.copy(autoInstallEnabled = enabled) }
        viewModelScope.launch {
            updatePreferences.setAutoInstallEnabled(enabled)
            syncBackgroundJobs()
            if (enabled && downloadStore.pendingInstall() != null) {
                UpdateJobService.scheduleIdleInstall(context)
            }
        }
    }

    // Background checks run while the banner or automatic installs are on; the idle install job only with the latter.
    private fun syncBackgroundJobs() {
        if (BuildConfig.IS_DEBUG_BUILD) return
        val state = _uiState.value
        if (state.updateBannerEnabled || state.autoInstallEnabled) {
            UpdateJobService.schedulePeriodicCheck(context)
        } else {
            UpdateJobService.cancelPeriodicCheck(context)
        }
        if (!state.autoInstallEnabled) UpdateJobService.cancelIdleInstall(context)
    }

    fun openUnknownSourcesSettings() {
        listOfNotNull(
            ApkInstaller.buildUnknownSourcesSettingsIntent(context),
            Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ).any { runCatching { context.startActivity(it) }.isSuccess }
    }
}
