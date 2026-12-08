package com.nuvio.tv.updater

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

private const val TAG = "UpdateInstall"

/**
 * Receives the outcome of an update install session. A confirmation request is shown only for installs the user
 * started; a background install that still needs confirmation is dropped and the downloaded APK waits for the banner.
 * A failed session is retried without dex metadata, then falls back to the system installer screen. A session the
 * user declined, or that was abandoned on purpose, is left alone so the user is not asked again.
 * The work runs off the screen thread, and the broadcast is released before a retry copies the whole APK into a new
 * session, so a slow disk can't run past the broadcast time limit.
 */
class UpdateInstallResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val pending = goAsync()
        val released = AtomicBoolean(false)
        val release = { if (released.compareAndSet(false, true)) pending.finish() }
        thread(name = "UpdateInstallResult") {
            try {
                handleResult(appContext, intent, release)
            } catch (e: Exception) {
                Log.w(TAG, "Update install result failed", e)
            } finally {
                release()
            }
        }
    }

    private fun handleResult(context: Context, intent: Intent, release: () -> Unit) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        val background = intent.getBooleanExtra(EXTRA_BACKGROUND, false)
        val withDexMetadata = intent.getBooleanExtra(EXTRA_WITH_DEX_METADATA, false)
        val apkFile = intent.getStringExtra(EXTRA_APK_PATH)?.let(::File)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        Log.i(TAG, "Session $sessionId status=$status background=$background dm=$withDexMetadata message=$message")
        note(context, "result status=$status" + (message?.let { " ${it.take(60)}" } ?: ""))

        when (status) {
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                if (background) {
                    runCatching { context.packageManager.packageInstaller.abandonSession(sessionId) }
                } else {
                    confirmationIntent(intent)?.let { confirm ->
                        runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            .onFailure {
                                Log.w(TAG, "Install confirmation screen unavailable", it)
                                runCatching { context.packageManager.packageInstaller.abandonSession(sessionId) }
                                retryAfterFailure(context, apkFile, status, background = false, withDexMetadata = false, release)
                            }
                    }
                }
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateRelaunchReceiver.cancelReopen(context)
            else -> {
                UpdateRelaunchReceiver.cancelReopen(context)
                retryAfterFailure(context, apkFile, status, background, withDexMetadata, release)
            }
        }
    }

    private fun retryAfterFailure(
        context: Context,
        apkFile: File?,
        status: Int,
        background: Boolean,
        withDexMetadata: Boolean,
        release: () -> Unit
    ) {
        if (apkFile == null || !apkFile.exists()) {
            note(context, "not retried: downloaded file missing")
            return
        }
        val retry = installRetryAfterFailure(status, background, withDexMetadata)
        runCatching {
            when (retry) {
                InstallRetry.SESSION_WITHOUT_PROFILE -> {
                    // Once released, Android may end the process mid-copy; this line shows a retry that never finished.
                    note(context, "retry without profile started")
                    release()
                    ApkInstaller.install(context, apkFile, background, withDexMetadata = false)
                }
                InstallRetry.SYSTEM_INSTALLER -> ApkInstaller.launchSystemInstaller(context, apkFile)
                InstallRetry.NONE -> note(context, "not retried")
            }
        }.onFailure {
            Log.w(TAG, "Update install retry failed", it)
            note(context, "retry ${retry.name.lowercase()} failed: ${it.javaClass.simpleName} ${it.message.orEmpty().take(60)}")
        }
    }

    private fun note(context: Context, step: String) {
        runCatching { UpdateInstallLog.note(context, step) }.onFailure { Log.w(TAG, "Install log not saved", it) }
    }

    private fun confirmationIntent(intent: Intent): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_INTENT)
        }

    companion object {
        private const val EXTRA_APK_PATH = "com.nuvio.tv.updater.APK_PATH"
        private const val EXTRA_BACKGROUND = "com.nuvio.tv.updater.BACKGROUND"
        private const val EXTRA_WITH_DEX_METADATA = "com.nuvio.tv.updater.WITH_DEX_METADATA"

        fun statusReceiver(
            context: Context,
            sessionId: Int,
            apkFile: File,
            background: Boolean,
            withDexMetadata: Boolean
        ): PendingIntent {
            val intent = Intent(context, UpdateInstallResultReceiver::class.java)
                .putExtra(EXTRA_APK_PATH, apkFile.absolutePath)
                .putExtra(EXTRA_BACKGROUND, background)
                .putExtra(EXTRA_WITH_DEX_METADATA, withDexMetadata)
            // The installer adds the status extras, so the intent has to stay mutable.
            val mutableFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            return PendingIntent.getBroadcast(
                context,
                sessionId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag
            )
        }
    }
}

internal enum class InstallRetry { NONE, SESSION_WITHOUT_PROFILE, SYSTEM_INSTALLER }

/** A session that failed for lack of space needs the same room again without its profile, so it is not retried. */
internal fun installRetryAfterFailure(status: Int, background: Boolean, withDexMetadata: Boolean): InstallRetry =
    when {
        withDexMetadata && status != PackageInstaller.STATUS_FAILURE_STORAGE -> InstallRetry.SESSION_WITHOUT_PROFILE
        !background -> InstallRetry.SYSTEM_INSTALLER
        else -> InstallRetry.NONE
    }
