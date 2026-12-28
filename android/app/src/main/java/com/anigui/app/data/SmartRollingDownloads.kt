package com.anigui.app.data

import org.json.JSONArray
import org.json.JSONObject

const val MIN_FREE_STORAGE_BYTES: Long = 500L * 1024L * 1024L

data class RollingShowBuffer(
    val showKey: String,
    val anime: AnimeSearchResult,
    val targetBufferSize: Int,
    val qualityPref: String,
    val knownEpisodes: List<String> = emptyList(),
    val pendingReplenish: Boolean = false,
    val updatedAt: Long = nowUnix()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("show_key", showKey)
        put("anime", anime.toJson())
        put("target_buffer_size", targetBufferSize)
        put("quality_pref", qualityPref)
        put("known_episodes", JSONArray().apply { knownEpisodes.forEach { put(it) } })
        put("pending_replenish", pendingReplenish)
        put("updated_at", updatedAt)
    }

    companion object {
        fun fromJson(o: JSONObject): RollingShowBuffer? {
            val key = o.optString("show_key", "").trim()
            val animeObj = o.optJSONObject("anime") ?: return null
            val target = o.optInt("target_buffer_size", 0)
            if (key.isEmpty() || target <= 0) return null
            val eps = mutableListOf<String>()
            o.optJSONArray("known_episodes")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val tok = arr.optString(i, "").trim()
                    if (tok.isNotEmpty()) eps.add(tok)
                }
            }
            return RollingShowBuffer(
                showKey = key,
                anime = AnimeSearchResult.fromJson(animeObj),
                targetBufferSize = target,
                qualityPref = o.optString("quality_pref", "best").ifBlank { "best" },
                knownEpisodes = eps,
                pendingReplenish = o.optBoolean("pending_replenish", false),
                updatedAt = o.optLong("updated_at", nowUnix())
            )
        }
    }
}

data class RollingReplenishRequest(
    val showKey: String,
    val anime: AnimeSearchResult,
    val episodesToQueue: List<String>,
    val qualityPref: String
)

data class RollingCyclePlan(
    val toDelete: List<SavedDownload>,
    val toEnqueue: List<RollingReplenishRequest>,
    val updatedBuffers: Map<String, RollingShowBuffer>,
    val skippedDueToLowStorage: Boolean = false,
    val skippedDueToNetwork: Boolean = false
)

object SmartRollingPlanner {

    fun showKeyFor(anilistId: String, title: String): String {
        val clean = anilistId.trim().removePrefix("al:")
        return if (clean.isNotBlank()) clean else "title:${title.trim().lowercase()}"
    }

    fun showKeyFor(anime: AnimeSearchResult): String = showKeyFor(anime.anilistId, anime.title)

    fun showKeyFor(item: SavedDownload): String = showKeyFor(item.anilistId, item.title)

    fun showKeyFor(job: DownloadJob): String = showKeyFor(job.anilistId, job.title)

    private fun isActiveStatus(status: DownloadStatus): Boolean =
        status == DownloadStatus.Queued ||
            status == DownloadStatus.Downloading ||
            status == DownloadStatus.Muxing ||
            status == DownloadStatus.Paused

    private fun epSortKey(ep: String): Double {
        CinemaClient.parseSeasonEpisodeToken(ep)?.let { (s, e) ->
            return s * 100_000.0 + e.toDouble()
        }
        return ep.trim().toDoubleOrNull() ?: Double.MAX_VALUE
    }

    fun recordManualDownload(
        currentBuffers: Map<String, RollingShowBuffer>,
        anime: AnimeSearchResult,
        queuedEpisodes: List<String>,
        qualityPref: String,
        knownEpisodes: List<String>,
        existingSaved: List<SavedDownload>,
        activeJobs: List<DownloadJob>,
        nowSec: Long = nowUnix()
    ): Map<String, RollingShowBuffer> {
        if (anime.isMovieDisplay(knownEpisodes.size.takeIf { it > 0 }) || queuedEpisodes.isEmpty()) {
            return currentBuffers
        }
        val key = showKeyFor(anime)
        val existingEps = buildSet {
            existingSaved.filter { showKeyFor(it) == key }.forEach { add(it.episode.trim()) }
            activeJobs.filter { showKeyFor(it) == key && isActiveStatus(it.status) }.forEach { add(it.episode.trim()) }
            queuedEpisodes.forEach { add(it.trim()) }
        }.filter { it.isNotEmpty() }

        val prev = currentBuffers[key]
        val newTarget = maxOf(prev?.targetBufferSize ?: 0, existingEps.size).coerceAtLeast(1)
        val mergedKnown = if (knownEpisodes.isNotEmpty()) knownEpisodes else prev?.knownEpisodes.orEmpty()
        val updated = RollingShowBuffer(
            showKey = key,
            anime = anime,
            targetBufferSize = newTarget,
            qualityPref = qualityPref.ifBlank { prev?.qualityPref ?: "best" },
            knownEpisodes = mergedKnown,
            pendingReplenish = prev?.pendingReplenish ?: false,
            updatedAt = nowSec
        )
        return currentBuffers + (key to updated)
    }

    fun seedBuffersFromSavedDownloads(
        currentBuffers: Map<String, RollingShowBuffer>,
        savedDownloads: List<SavedDownload>,
        catalog: Map<String, AnimeSearchResult>,
        defaultQualityPref: String,
        nowSec: Long = nowUnix()
    ): Map<String, RollingShowBuffer> {
        val next = currentBuffers.toMutableMap()
        val grouped = savedDownloads.groupBy { showKeyFor(it) }
        for ((key, items) in grouped) {
            if (key in next || items.isEmpty()) continue
            val first = items.first()
            val cat = catalog[first.anilistId] ?: catalog["al:${first.anilistId}"]
            val isMovie = first.anilistId.startsWith("mv_") ||
                first.seasonName.equals("Movies", ignoreCase = true) ||
                cat?.isMovieDisplay() == true
            if (isMovie) continue
            val anime = cat ?: AnimeSearchResult(
                animeId = first.animeId.ifBlank { "${first.anilistId}::${first.malId}" },
                anilistId = first.anilistId,
                malId = first.malId,
                title = first.title,
                coverUrl = first.coverUrl,
                mediaKind = if (first.anilistId.startsWith("tv_")) MediaKind.Series else MediaKind.Anime
            )
            val distinctCount = items.map { it.episode.trim() }.filter { it.isNotEmpty() }.toSet().size
            if (distinctCount <= 0) continue
            next[key] = RollingShowBuffer(
                showKey = key,
                anime = anime,
                targetBufferSize = distinctCount,
                qualityPref = defaultQualityPref.ifBlank { "best" },
                knownEpisodes = emptyList(),
                pendingReplenish = false,
                updatedAt = nowSec
            )
        }
        return next
    }

    fun reconcileManualDeletion(
        currentBuffers: Map<String, RollingShowBuffer>,
        affectedShowKeys: Set<String>,
        remainingSaved: List<SavedDownload>,
        activeJobs: List<DownloadJob>,
        nowSec: Long = nowUnix()
    ): Map<String, RollingShowBuffer> {
        if (affectedShowKeys.isEmpty()) return currentBuffers
        val next = currentBuffers.toMutableMap()
        for (key in affectedShowKeys) {
            val buf = next[key] ?: continue
            val remSaved = remainingSaved.filter { showKeyFor(it) == key }.map { it.episode.trim() }.toSet()
            val remActive = activeJobs.filter { showKeyFor(it) == key && isActiveStatus(it.status) }.map { it.episode.trim() }.toSet()
            val occupied = (remSaved + remActive).size
            if (occupied == 0) {
                next.remove(key)
            } else {
                next[key] = buf.copy(
                    targetBufferSize = minOf(buf.targetBufferSize, occupied),
                    pendingReplenish = false,
                    updatedAt = nowSec
                )
            }
        }
        return next
    }

    fun planCycle(
        buffers: Map<String, RollingShowBuffer>,
        savedDownloads: List<SavedDownload>,
        activeJobs: List<DownloadJob>,
        watchedHistory: List<WatchHistoryEntry>,
        autoCleanEnabled: Boolean,
        smartRollingEnabled: Boolean,
        networkAllowed: Boolean,
        freeDiskBytes: Long,
        activePlayingKey: Pair<String, String>? = null,
        nowSec: Long = nowUnix()
    ): RollingCyclePlan {
        val toDelete = if (!autoCleanEnabled && !smartRollingEnabled) {
            emptyList()
        } else {
            savedDownloads.filter { item ->
                val showKey = showKeyFor(item)
                val eligible = autoCleanEnabled || (smartRollingEnabled && showKey in buffers)
                if (!eligible) return@filter false
                val isPlaying = activePlayingKey != null &&
                    item.episode == activePlayingKey.second &&
                    (item.anilistId == activePlayingKey.first || showKey == showKeyFor(activePlayingKey.first, ""))
                DownloadManager.shouldAutoClean(
                    item = item,
                    autoCleanEnabled = true,
                    isCurrentlyPlaying = isPlaying,
                    nowSec = nowSec
                )
            }
        }

        val deletedPaths = toDelete.mapTo(HashSet()) { it.videoPath }
        val remainingSaved = savedDownloads.filterNot { it.videoPath in deletedPaths }
        val deletedByShow = toDelete.groupBy { showKeyFor(it) }

        val updatedBuffers = buffers.toMutableMap()
        val toEnqueue = mutableListOf<RollingReplenishRequest>()
        var skippedLowStorage = false
        var skippedNetwork = false

        if (smartRollingEnabled) {
            val watchedByShow = mutableMapOf<String, MutableSet<String>>()
            for (h in watchedHistory) {
                val frac = h.resume?.fraction() ?: 1.0f
                if (frac >= 0.90f) {
                    val hk = showKeyFor(h.anilistId, h.title)
                    watchedByShow.getOrPut(hk) { mutableSetOf() }.add(h.epNo.trim())
                }
            }
            for (item in savedDownloads) {
                if (item.progressPercent >= 0.90f) {
                    watchedByShow.getOrPut(showKeyFor(item)) { mutableSetOf() }.add(item.episode.trim())
                }
            }

            for ((key, buf) in buffers) {
                val deletedForShow = deletedByShow[key].orEmpty()
                if (deletedForShow.isEmpty() && !buf.pendingReplenish) continue

                if (!networkAllowed) {
                    skippedNetwork = true
                    updatedBuffers[key] = buf.copy(pendingReplenish = true, updatedAt = nowSec)
                    continue
                }
                if (freeDiskBytes < MIN_FREE_STORAGE_BYTES) {
                    skippedLowStorage = true
                    updatedBuffers[key] = buf.copy(pendingReplenish = true, updatedAt = nowSec)
                    continue
                }

                val remEps = remainingSaved.filter { showKeyFor(it) == key }.map { it.episode.trim() }.toSet()
                val activeEps = activeJobs
                    .filter { showKeyFor(it) == key && isActiveStatus(it.status) }
                    .map { it.episode.trim() }
                    .toSet()
                val occupied = (remEps + activeEps).size
                val need = (buf.targetBufferSize - occupied).coerceAtLeast(0)
                if (need == 0) {
                    updatedBuffers[key] = buf.copy(pendingReplenish = false, updatedAt = nowSec)
                    continue
                }

                if (buf.knownEpisodes.isEmpty()) {
                    // Wait for episode list refresh before clearing pendingReplenish
                    updatedBuffers[key] = buf.copy(pendingReplenish = true, updatedAt = nowSec)
                    continue
                }

                val delEps = deletedForShow.map { it.episode.trim() }.toSet()
                val watchedEps = watchedByShow[key].orEmpty()
                val sortedKnown = buf.knownEpisodes.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                val referenceEps = remEps + activeEps + delEps
                val highestIdx = sortedKnown.indexOfLast { it in referenceEps }
                val highestKey = referenceEps.map { epSortKey(it) }.filter { it < Double.MAX_VALUE }.maxOrNull() ?: -1.0

                val candidates = if (highestIdx >= 0) {
                    sortedKnown.drop(highestIdx + 1)
                } else {
                    sortedKnown.filter { epSortKey(it) > highestKey }
                }

                val nextEps = candidates
                    .filterNot { it in remEps || it in activeEps || it in delEps || it in watchedEps }
                    .take(need)

                if (nextEps.isNotEmpty()) {
                    toEnqueue.add(
                        RollingReplenishRequest(
                            showKey = key,
                            anime = buf.anime,
                            episodesToQueue = nextEps,
                            qualityPref = buf.qualityPref
                        )
                    )
                }
                updatedBuffers[key] = buf.copy(pendingReplenish = false, updatedAt = nowSec)
            }
        }

        return RollingCyclePlan(
            toDelete = toDelete,
            toEnqueue = toEnqueue,
            updatedBuffers = updatedBuffers,
            skippedDueToLowStorage = skippedLowStorage,
            skippedDueToNetwork = skippedNetwork
        )
    }
}
