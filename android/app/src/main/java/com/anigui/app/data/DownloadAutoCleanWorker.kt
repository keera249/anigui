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
        if (!settings.autoCleanDownloads && !settings.smartRollingDownloads) {
            return Result.success()
        }
        val manager = app?.downloadManager ?: DownloadManager(applicationContext, store)
        val prof = store.loadSession()?.let { sess ->
            store.loadAccounts().find { it.id == sess.profileId }
        }
        val lib = prof?.let { store.loadLibrary(it.id) }
        val hist = prof?.let { store.loadHistory(it.id) }.orEmpty()
        manager.refreshSavedDownloads(lib?.catalog.orEmpty())

        if (settings.smartRollingDownloads) {
            val currentBufs = manager.rollingBuffers.value
            val refreshed = currentBufs.toMutableMap()
            for ((k, buf) in currentBufs) {
                if (buf.knownEpisodes.isEmpty()) {
                    val eps = runCatching {
                        if (buf.anime.isSeries()) {
                            val imdb = buf.anime.imdbId
                                ?: buf.anime.anilistId.removePrefix("tv_").takeIf { it.startsWith("tt") }
                            if (!imdb.isNullOrBlank()) {
                                CinemaClient.fetchMeta(imdb, MediaKind.Series)?.second?.map { it.token }.orEmpty()
                            } else emptyList()
                        } else if (buf.anime.miruroId.isNotBlank()) {
                            MiruroClient.fetchEpisodes(settings.miruroBase, buf.anime.miruroId)
                        } else emptyList()
                    }.getOrDefault(emptyList())
                    if (eps.isNotEmpty()) {
                        refreshed[k] = buf.copy(knownEpisodes = eps)
                    }
                }
            }
            if (refreshed != currentBufs) {
                manager.updateRollingBuffers { refreshed }
            }
        }

        manager.runUnifiedAutoCleanAndRolling(
            settings = settings,
            watchedHistory = hist,
            catalog = lib?.catalog.orEmpty(),
            activePlayingKey = null,
            nowSec = nowUnix()
        )
        return Result.success()
    }
}
