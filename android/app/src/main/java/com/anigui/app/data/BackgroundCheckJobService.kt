package com.anigui.app.data

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.anigui.app.EmaApp
import com.anigui.app.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

object BackgroundCheckScheduler {
    const val JOB_ID = 4310
    private const val PERIODIC_INTERVAL_MS = 60L * 60L * 1000L
    const val UPDATE_CHECK_INTERVAL_SECS = 6L * 3600L

    fun syncSchedule(context: Context, settings: AppSettings) {
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        if (!settings.notifyNewEpisodes && !settings.notifyAppUpdates && !settings.notifySocial) {
            runCatching { scheduler.cancel(JOB_ID) }
            return
        }
        if (scheduler.getPendingJob(JOB_ID) != null) {
            return
        }
        val info = JobInfo.Builder(
            JOB_ID,
            ComponentName(context, BackgroundCheckJobService::class.java)
        )
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(PERIODIC_INTERVAL_MS)
            .setPersisted(true)
            .build()
        runCatching { scheduler.schedule(info) }
    }
}

class BackgroundCheckJobService : JobService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        activeJob?.cancel()
        activeJob = serviceScope.launch {
            try {
                runChecks()
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    private suspend fun runChecks() {
        val store = (application as? EmaApp)?.store ?: Store(applicationContext)
        val settings = store.loadSettings()

        // 1. Personal "Latest Episodes" check for the active signed-in profile
        val session = store.loadSession()
        if (session != null && settings.notifyNewEpisodes) {
            val lib = store.loadLibrary(session.profileId)
            val hist = store.loadHistory(session.profileId)
            val cwHidden = store.loadCwHidden(session.profileId)
            val alerts = runCatching {
                LatestEpisodesChecker.fetchAlerts(lib, hist, settings.miruroBase, cwHidden = cwHidden)
            }.getOrNull()
            if (alerts != null) {
                val prev = store.loadNotifiedEpisodes(session.profileId)
                val eval = EpisodeNotificationTracker.evaluateEpisodes(prev, alerts, nowUnix())
                store.saveNotifiedEpisodes(session.profileId, eval.nextState)
                if (eval.toNotify.isNotEmpty()) {
                    AppNotificationHelper.notifyNewEpisodes(
                        applicationContext,
                        eval.toNotify,
                        settings.language
                    )
                }
            }
        }

        // 2. App update check (throttled to once every 6 hours)
        if (settings.notifyAppUpdates) {
            val now = nowUnix()
            val state = store.loadUpdateNotificationState()
            if (state.lastCheckedAt == 0L || (now - state.lastCheckedAt) >= BackgroundCheckScheduler.UPDATE_CHECK_INTERVAL_SECS) {
                val info = runCatching { AppUpdater.checkForUpdate(BuildConfig.VERSION_NAME) }.getOrNull()
                if (info != null && EpisodeNotificationTracker.shouldNotifyUpdate(
                        remoteVersion = info.version,
                        currentInstalledVersion = BuildConfig.VERSION_NAME,
                        lastNotifiedVersion = state.lastNotifiedVersion
                    )
                ) {
                    val posted = AppNotificationHelper.notifyAppUpdate(
                        applicationContext,
                        info,
                        settings.language
                    )
                    store.saveUpdateNotificationState(
                        UpdateNotificationState(
                            lastNotifiedVersion = if (posted) info.version else state.lastNotifiedVersion,
                            lastCheckedAt = now
                        )
                    )
                } else {
                    store.saveUpdateNotificationState(state.copy(lastCheckedAt = now))
                }
            }
        }

        // 3. Social Inbox check (friend requests, recommendations, Watch Party invites)
        if (session != null && settings.notifySocial) {
            val syncUrl = store.loadSyncServerUrl()
            if (syncUrl.isNotBlank()) {
                val inbox = runCatching {
                    SyncBackend.fetchSocialInbox(syncUrl, session.profileId, session.pinHash)
                }.getOrNull()
                if (inbox != null) {
                    val eval = synchronized(SocialNotificationTracker.LOCK) {
                        val prev = store.loadNotifiedSocial(session.profileId)
                        val e = SocialNotificationTracker.evaluate(
                            previous = prev,
                            inbox = inbox,
                            activeRoomId = null,
                            nowUnix = nowUnix()
                        )
                        store.saveNotifiedSocial(session.profileId, e.nextState)
                        e
                    }
                    if (eval.hasAnyNotifications) {
                        AppNotificationHelper.notifySocialEvents(
                            applicationContext,
                            eval,
                            settings.language
                        )
                    }
                }
            }
        }
    }

    override fun onStopJob(params: JobParameters): Boolean {
        activeJob?.cancel()
        return true
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}
