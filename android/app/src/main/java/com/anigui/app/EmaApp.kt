package com.anigui.app

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.anigui.app.data.AppNotificationHelper
import com.anigui.app.data.BackgroundCheckScheduler
import com.anigui.app.data.DownloadAutoCleanScheduler
import com.anigui.app.data.DownloadManager
import com.anigui.app.data.HttpClient
import com.anigui.app.data.Store
import okhttp3.Cache

class EmaApp : Application(), ImageLoaderFactory {
    val store: Store by lazy { Store(this) }
    val downloadManager: DownloadManager by lazy { DownloadManager(this, store) }

    override fun onCreate() {
        super.onCreate()
        val settings = store.loadSettings()
        AppNotificationHelper.ensureChannels(this, settings.language)
        BackgroundCheckScheduler.syncSchedule(this, settings)
        DownloadAutoCleanScheduler.sync(this, settings.autoCleanDownloads)
    }

    override fun newImageLoader(): ImageLoader {
        val imageHttpClient = HttpClient.client.newBuilder()
            .cache(Cache(cacheDir.resolve("poster_http_cache"), 120L * 1024L * 1024L))
            .build()
        return ImageLoader.Builder(this)
            .okHttpClient { imageHttpClient }
            .respectCacheHeaders(false)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.28)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("posters"))
                    .maxSizeBytes(160L * 1024L * 1024L)
                    .build()
            }
            .crossfade(120)
            .build()
    }
}
