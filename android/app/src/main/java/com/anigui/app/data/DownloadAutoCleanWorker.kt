package com.anigui.app.data

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.anigui.app.EmaApp
import java.util.concurrent.TimeUnit

object DownloadAutoCleanScheduler {
    private const val WORK_NAME = "anigui_download_auto_clean"

    fun sync(context: Context, enabled: Boolean) {
        val wm = runCatching { WorkManager.getInstance(context.applicationContext) }.getOrNull() ?: return
        if (!enabled) {
            runCatching { wm.cancelUniqueWork(WORK_NAME) }
            return
        }
        val request = PeriodicWorkRequestBuilder<DownloadAutoCleanWorker>(12, TimeUnit.HOURS)
            .build()
        runCatching {
            wm.enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}

class DownloadAutoCleanWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? EmaApp
        val store = app?.store ?: Store(applicationContext)
        val settings = store.loadSettings()
        if (!settings.autoCleanDownloads) {
            return Result.success()
        }
        val manager = app?.downloadManager ?: DownloadManager(applicationContext, store)
        val prof = store.loadSession()?.let { sess ->
            store.loadAccounts().find { it.id == sess.profileId }
        }
        val lib = prof?.let { store.loadLibrary(it.id) }
        manager.refreshSavedDownloads(lib?.catalog.orEmpty())
        manager.runAutoClean(
            autoCleanEnabled = settings.autoCleanDownloads,
            activePlayingKey = null,
            nowSec = nowUnix()
        )
        return Result.success()
    }
}
