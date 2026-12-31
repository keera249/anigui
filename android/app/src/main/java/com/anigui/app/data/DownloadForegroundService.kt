package com.anigui.app.data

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
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.anigui.app.EmaApp
import com.anigui.app.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class DownloadForegroundService : Service() {
    companion object {
        const val CHANNEL_ID = "anigui_downloads"
        const val NOTIF_ID = 4201
        const val EXTRA_OPEN_TAB = "open_tab"
        const val ACTION_SYNC = "com.anigui.app.action.DOWNLOAD_SYNC"
        const val ACTION_PAUSE_ALL = "com.anigui.app.action.DOWNLOAD_PAUSE_ALL"
        const val ACTION_RESUME_ALL = "com.anigui.app.action.DOWNLOAD_RESUME_ALL"
        const val ACTION_CANCEL_ALL = "com.anigui.app.action.DOWNLOAD_CANCEL_ALL"

        val isRunning = AtomicBoolean(false)

        fun ensureRunning(context: Context) {
            runCatching {
                val intent = Intent(context, DownloadForegroundService::class.java).apply {
                    action = ACTION_SYNC
                }
                ContextCompat.startForegroundService(context, intent)
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectorJob: Job? = null
    private lateinit var downloadManager: DownloadManager
    private lateinit var notificationManager: NotificationManager
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private var lastNotifUpdateMs = 0L
    private var lastSignature = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning.set(true)
        downloadManager = (application as EmaApp).downloadManager
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureChannel()
        collectorJob = serviceScope.launch {
            downloadManager.activeJobs.collect { jobs ->
                handleJobsUpdate(jobs)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val currentJobs = downloadManager.activeJobs.value
        startForegroundCompat(buildNotification(currentJobs))

        if (hasRunningJobs(currentJobs)) {
            acquireLocks()
        }

        when (intent?.action) {
            ACTION_PAUSE_ALL -> downloadManager.pauseAll()
            ACTION_RESUME_ALL -> downloadManager.resumeAll()
            ACTION_CANCEL_ALL -> {
                downloadManager.cancelAll()
                stopSelfCleanly()
                return START_NOT_STICKY
            }
            ACTION_SYNC, null -> {
                if (!hasTrackedJobs(currentJobs)) {
                    stopSelfCleanly()
                    return START_NOT_STICKY
                }
            }
        }

        val postActionJobs = downloadManager.activeJobs.value
        if (hasRunningJobs(postActionJobs)) {
            acquireLocks()
        }
        return if (hasTrackedJobs(postActionJobs)) START_STICKY else START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val currentJobs = downloadManager.activeJobs.value
        if (hasTrackedJobs(currentJobs)) {
            // Keep foreground service running so downloads continue after swiping the app away.
            if (hasRunningJobs(currentJobs)) acquireLocks()
            return
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        downloadManager.pauseAll()
        stopSelfCleanly()
    }

    override fun onDestroy() {
        isRunning.set(false)
        releaseLocks()
        collectorJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun hasRunningJobs(jobs: List<DownloadJob>): Boolean =
        jobs.any {
            it.status == DownloadStatus.Queued ||
                it.status == DownloadStatus.Downloading ||
                it.status == DownloadStatus.Muxing
        }

    private fun hasTrackedJobs(jobs: List<DownloadJob>): Boolean =
        jobs.any {
            it.status == DownloadStatus.Queued ||
                it.status == DownloadStatus.Downloading ||
                it.status == DownloadStatus.Muxing ||
                it.status == DownloadStatus.Paused
        }

    private fun handleJobsUpdate(jobs: List<DownloadJob>) {
        if (!hasTrackedJobs(jobs)) {
            stopSelfCleanly()
            return
        }

        val hasRunning = jobs.any {
            it.status == DownloadStatus.Queued ||
                it.status == DownloadStatus.Downloading ||
                it.status == DownloadStatus.Muxing
        }
        if (hasRunning) {
            acquireLocks()
        } else {
            releaseLocks()
        }

        val primary = jobs.firstOrNull { it.status == DownloadStatus.Muxing }
            ?: jobs.firstOrNull { it.status == DownloadStatus.Downloading }
            ?: jobs.firstOrNull { it.status == DownloadStatus.Queued }
            ?: jobs.firstOrNull { it.status == DownloadStatus.Paused }
        val pct = if (primary != null && primary.totalBytes > 0L) {
            (primary.progressFraction * 100f).toInt().coerceIn(0, 100)
        } else {
            -1
        }
        val queueCount = jobs.count {
            it.status == DownloadStatus.Queued ||
                it.status == DownloadStatus.Downloading ||
                it.status == DownloadStatus.Muxing ||
                it.status == DownloadStatus.Paused
        }
        val signature = "${primary?.id}:${primary?.status}:$pct:$queueCount:$hasRunning"
        val now = System.currentTimeMillis()
        if (signature != lastSignature || now - lastNotifUpdateMs >= 500L) {
            lastSignature = signature
            lastNotifUpdateMs = now
            notificationManager.notify(NOTIF_ID, buildNotification(jobs))
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun stopSelfCleanly() {
        releaseLocks()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val existing = notificationManager.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "Episode Downloads",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows progress and controls for background episode downloads"
                    setShowBadge(false)
                }
                notificationManager.createNotificationChannel(ch)
            }
        }
    }

    private fun acquireLocks() {
        runCatching {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "EMA::DownloadWakeLock").apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(4L * 60L * 60L * 1000L)
            }
        }
        runCatching {
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(mode, "EMA::DownloadWifiLock").apply {
                    setReferenceCounted(false)
                }
            }
            if (wifiLock?.isHeld == false) {
                wifiLock?.acquire()
            }
        }
    }

    private fun releaseLocks() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
    }

    private fun buildNotification(jobs: List<DownloadJob>): Notification {
        val tracked = jobs.filter {
            it.status == DownloadStatus.Queued ||
                it.status == DownloadStatus.Downloading ||
                it.status == DownloadStatus.Muxing ||
                it.status == DownloadStatus.Paused
        }
        val active = tracked.firstOrNull { it.status == DownloadStatus.Muxing }
            ?: tracked.firstOrNull { it.status == DownloadStatus.Downloading }
            ?: tracked.firstOrNull { it.status == DownloadStatus.Queued }
            ?: tracked.firstOrNull { it.status == DownloadStatus.Paused }

        val hasRunning = tracked.any {
            it.status == DownloadStatus.Queued ||
                it.status == DownloadStatus.Downloading ||
                it.status == DownloadStatus.Muxing
        }
        val queueCount = tracked.size

        val title = when {
            active == null -> "Preparing downloads..."
            !hasRunning -> "Downloads Paused (${queueCount})"
            active.anilistId.startsWith("mv_") || active.format.equals("MOVIE", ignoreCase = true) ->
                active.title
            active.anilistId.startsWith("tv_") ->
                "${active.title} — ${active.episode}"
            else ->
                "${active.title} — Ep ${active.episode}"
        }

        val pct = if (active != null && active.totalBytes > 0L) {
            (active.progressFraction * 100f).toInt().coerceIn(0, 100)
        } else {
            -1
        }

        val segSuffix = if (active != null && active.totalSegments > 0) {
            " · ${active.completedSegments}/${active.totalSegments}"
        } else ""
        val statusText = when {
            active == null -> "Starting download queue..."
            active.status == DownloadStatus.Muxing -> "Merging video, audio & subtitles..."
            active.status == DownloadStatus.Paused -> {
                if (pct >= 0) "$pct%$segSuffix · Paused" else "Paused"
            }
            active.status == DownloadStatus.Queued -> "Queued..."
            pct >= 0 && active.speedBytesPerSec > 100.0 -> {
                val mbps = "%.1f MB/s".format(java.util.Locale.US, active.speedBytesPerSec / (1024.0 * 1024.0))
                "$pct%$segSuffix · $mbps"
            }
            pct >= 0 -> "$pct%$segSuffix"
            active.downloadedBytes > 0L -> "${formatBytes(active.downloadedBytes)}$segSuffix"
            else -> "Downloading..."
        }
        val contentText = if (queueCount > 1) "$statusText · $queueCount in queue" else statusText

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_TAB, "downloads")
        }
        val openPending = PendingIntent.getActivity(
            this,
            100,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val smallIcon = if (hasRunning) {
            android.R.drawable.stat_sys_download
        } else {
            android.R.drawable.stat_sys_download_done
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(smallIcon)
            .setContentTitle(title)
            .setContentText(contentText)
            .setContentIntent(openPending)
            .setOnlyAlertOnce(true)
            .setOngoing(hasRunning)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setSilent(true)

        if (active?.status == DownloadStatus.Muxing || (hasRunning && pct < 0)) {
            builder.setProgress(100, 0, true)
        } else if (pct >= 0) {
            builder.setProgress(100, pct, false)
        }

        if (hasRunning) {
            val pausePending = PendingIntent.getService(
                this,
                101,
                Intent(this, DownloadForegroundService::class.java).apply { action = ACTION_PAUSE_ALL },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(android.R.drawable.ic_media_pause, "Pause", pausePending)
        } else if (queueCount > 0) {
            val resumePending = PendingIntent.getService(
                this,
                102,
                Intent(this, DownloadForegroundService::class.java).apply { action = ACTION_RESUME_ALL },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(android.R.drawable.ic_media_play, "Resume", resumePending)
        }

        if (queueCount > 0) {
            val cancelPending = PendingIntent.getService(
                this,
                103,
                Intent(this, DownloadForegroundService::class.java).apply { action = ACTION_CANCEL_ALL },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelPending)
        }

        return builder.build()
    }
}
