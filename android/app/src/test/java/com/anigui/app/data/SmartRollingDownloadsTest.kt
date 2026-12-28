package com.anigui.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartRollingDownloadsTest {

    private fun makeSaved(
        alId: String,
        ep: String,
        progress: Float = 0f,
        reached90At: Long? = null,
        lastOpenedAt: Long = 1000L
    ) = SavedDownload(
        id = "${alId}_$ep",
        animeId = "$alId::",
        anilistId = alId,
        malId = "",
        title = "Show $alId",
        seasonName = "Season 1",
        episode = ep,
        videoPath = "/dl/Show_$alId/ep_$ep.mp4",
        subtitlePath = null,
        fileSizeBytes = 100_000_000L,
        lastOpenedAt = lastOpenedAt,
        progressPercent = progress,
        reached90At = reached90At,
        pinned = false
    )

    private val show = AnimeSearchResult(
        animeId = "555::",
        anilistId = "555",
        title = "Show 555",
        mediaKind = MediaKind.Anime
    )

    @Test
    fun enforcesExact5EpisodeCapOn24HourReplaceCycle() {
        val base = 1_000_000L
        val knownEps = (1..12).map { it.toString() }

        // User downloaded 5 episodes (Ep 1..5) -> targetBufferSize = 5
        val initialSaved = (1..5).map { ep ->
            if (ep <= 2) makeSaved("555", ep.toString(), progress = 0.95f, reached90At = base, lastOpenedAt = base)
            else makeSaved("555", ep.toString(), progress = 0.0f)
        }
        val buffers = SmartRollingPlanner.recordManualDownload(
            currentBuffers = emptyMap(),
            anime = show,
            queuedEpisodes = (1..5).map { it.toString() },
            qualityPref = "1080p",
            knownEpisodes = knownEps,
            existingSaved = initialSaved,
            activeJobs = emptyList(),
            nowSec = base
        )
        assertEquals(5, buffers["555"]?.targetBufferSize)

        // Before 24h has passed -> nothing deleted, nothing queued
        val earlyPlan = SmartRollingPlanner.planCycle(
            buffers = buffers,
            savedDownloads = initialSaved,
            activeJobs = emptyList(),
            watchedHistory = emptyList(),
            autoCleanEnabled = true,
            smartRollingEnabled = true,
            networkAllowed = true,
            freeDiskBytes = 2L * 1024L * 1024L * 1024L,
            nowSec = base + 86_399L
        )
        assertTrue(earlyPlan.toDelete.isEmpty())
        assertTrue(earlyPlan.toEnqueue.isEmpty())

        // After 24h -> deletes Ep 1 & Ep 2 and queues strictly Ep 6 & Ep 7 (still cap = 5!)
        val readyPlan = SmartRollingPlanner.planCycle(
            buffers = buffers,
            savedDownloads = initialSaved,
            activeJobs = emptyList(),
            watchedHistory = emptyList(),
            autoCleanEnabled = true,
            smartRollingEnabled = true,
            networkAllowed = true,
            freeDiskBytes = 2L * 1024L * 1024L * 1024L,
            nowSec = base + 86_400L
        )
        assertEquals(listOf("1", "2"), readyPlan.toDelete.map { it.episode })
        assertEquals(1, readyPlan.toEnqueue.size)
        assertEquals(listOf("6", "7"), readyPlan.toEnqueue.first().episodesToQueue)
        assertFalse(readyPlan.skippedDueToLowStorage)
        assertFalse(readyPlan.skippedDueToNetwork)
    }

    @Test
    fun respectsWifiOnlyAndLowStorageAndNeverExceedsCap() {
        val base = 1_000_000L
        val knownEps = (1..10).map { it.toString() }
        val saved = listOf(
            makeSaved("555", "1", progress = 0.96f, reached90At = base, lastOpenedAt = base),
            makeSaved("555", "2"),
            makeSaved("555", "3")
        )
        val buffers = mapOf(
            "555" to RollingShowBuffer("555", show, targetBufferSize = 3, qualityPref = "1080p", knownEpisodes = knownEps)
        )

        // Cellular when Wi-Fi Only is required -> deletes watched ep (if autoClean on), defers replenish
        val noWifiPlan = SmartRollingPlanner.planCycle(
            buffers = buffers,
            savedDownloads = saved,
            activeJobs = emptyList(),
            watchedHistory = emptyList(),
            autoCleanEnabled = true,
            smartRollingEnabled = true,
            networkAllowed = false,
            freeDiskBytes = 2L * 1024L * 1024L * 1024L,
            nowSec = base + 90_000L
        )
        assertEquals(listOf("1"), noWifiPlan.toDelete.map { it.episode })
        assertTrue(noWifiPlan.toEnqueue.isEmpty())
        assertTrue(noWifiPlan.skippedDueToNetwork)
        assertTrue(noWifiPlan.updatedBuffers["555"]?.pendingReplenish == true)

        // Low storage (< 500 MB) -> defers replenish
        val lowSpacePlan = SmartRollingPlanner.planCycle(
            buffers = buffers,
            savedDownloads = saved,
            activeJobs = emptyList(),
            watchedHistory = emptyList(),
            autoCleanEnabled = true,
            smartRollingEnabled = true,
            networkAllowed = true,
            freeDiskBytes = 400L * 1024L * 1024L,
            nowSec = base + 90_000L
        )
        assertTrue(lowSpacePlan.toEnqueue.isEmpty())
        assertTrue(lowSpacePlan.skippedDueToLowStorage)
        assertTrue(lowSpacePlan.updatedBuffers["555"]?.pendingReplenish == true)
    }

    @Test
    fun manualDeleteAllClearsRollingBufferCompletely() {
        val buffers = mapOf(
            "555" to RollingShowBuffer("555", show, targetBufferSize = 5, qualityPref = "1080p", knownEpisodes = (1..12).map { it.toString() })
        )
        val cleared = SmartRollingPlanner.reconcileManualDeletion(
            currentBuffers = buffers,
            affectedShowKeys = setOf("555"),
            remainingSaved = emptyList(),
            activeJobs = emptyList()
        )
        assertTrue(cleared.isEmpty())

        // Manual partial delete shrinks cap to remaining count
        val shrunk = SmartRollingPlanner.reconcileManualDeletion(
            currentBuffers = buffers,
            affectedShowKeys = setOf("555"),
            remainingSaved = listOf(makeSaved("555", "3"), makeSaved("555", "4")),
            activeJobs = emptyList()
        )
        assertEquals(2, shrunk["555"]?.targetBufferSize)
    }
}
