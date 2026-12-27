package com.nuvio.tv.core.share

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.nuvio.tv.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Holds the box awake while the film is shared and read, and lets go at the end, however it comes. */
internal suspend fun awakeWhileShared(share: StateFlow<Any?>, readLately: () -> Boolean, hold: () -> Unit, release: () -> Unit, checkMillis: Long) {
    try {
        while (share.value != null) {
            if (readLately()) hold() else release()
            withTimeoutOrNull(checkMillis) { share.first { it == null } }
        }
    } finally {
        release()
    }
}

/** Keeps the box awake while another device reads the shared film, and leaves as soon as the share ends. */
class FilmShareService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching: Job? = null
    private var newestStart = 0
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.film_share_title), NotificationManager.IMPORTANCE_LOW).apply {
            setShowBadge(false)
            setSound(null, null)
        }
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        newestStart = startId
        if (!enterForeground()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (watching?.isActive != true) watching = scope.launch { watch(FilmShare.of(this@FilmShareService)) }
        return START_NOT_STICKY
    }

    private suspend fun watch(film: FilmShare) {
        awakeWhileShared(film.share, { film.readWithin(FilmShareServer.UNUSED_MILLIS) }, ::holdAwake, ::releaseAwake, CHECK_MILLIS)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf(newestStart)
    }

    private fun enterForeground(): Boolean = try {
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        )
        true
    } catch (error: Exception) {
        Log.w(TAG, "no foreground for the share: ${error.javaClass.simpleName}")
        false
    }

    private fun holdAwake() {
        if (wakeLock?.isHeld != true) wakeLock = runCatching {
            getSystemService(PowerManager::class.java)?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nuvio:film-share")
                ?.apply { setReferenceCounted(false); acquire(WAKE_LIMIT_MILLIS) }
        }.getOrNull()
        if (wifiLock?.isHeld != true) wifiLock = runCatching {
            @Suppress("DEPRECATION")
            applicationContext.getSystemService(WifiManager::class.java)?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "nuvio:film-share")
                ?.apply { setReferenceCounted(false); acquire() }
        }.getOrNull()
    }

    private fun releaseAwake() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        wifiLock = null
    }

    override fun onDestroy() {
        scope.cancel()
        releaseAwake()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notification(): Notification {
        val launch = packageManager.getLeanbackLaunchIntentForPackage(packageName) ?: packageManager.getLaunchIntentForPackage(packageName)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.film_share_title))
            .setContentText(getString(R.string.film_share_notification))
            .setSmallIcon(R.drawable.ic_arc_notification)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .apply { launch?.let { setContentIntent(PendingIntent.getActivity(this@FilmShareService, 0, it, PendingIntent.FLAG_IMMUTABLE)) } }
            .build()
    }

    companion object {
        private const val TAG = "FilmShare"
        private const val CHANNEL_ID = "film_share"
        private const val NOTIFICATION_ID = 9533
        private const val CHECK_MILLIS = 30_000L
        private const val WAKE_LIMIT_MILLIS = 6 * 60 * 60_000L

        fun intent(context: Context): Intent = Intent(context, FilmShareService::class.java)
    }
}
