package com.anigui.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

object LatestEpisodesChecker {
    suspend fun fetchAlerts(
        library: LibraryState,
        history: List<WatchHistoryEntry>,
        miruroBase: String,
        nowUnix: Long = nowUnix(),
        cwHidden: Map<String, HiddenCwEntry> = emptyMap()
    ): List<LatestEpisodeAlert> {
        val histMap = history.associateBy { it.anilistId.trim().removePrefix("al:").substringBefore("::").trim() }
        val activeCwIds = history.mapNotNull { entry ->
            val cid = entry.anilistId.trim().removePrefix("al:").substringBefore("::").trim()
            if (cid.isBlank()) return@mapNotNull null
            val hidden = cwHidden[cid] ?: cwHidden[entry.anilistId]
            val isHidden = if (hidden == null) {
                false
            } else {
                val cut = hidden.effectiveHiddenAt()
                if (entry.resume != null) entry.resume.savedAt <= cut else entry.timestamp <= cut
            }
            if (isHidden) null else cid
        }
        val seedIds = library.trackedLatestSeedIds(activeCwIds)
        val excludedIds = library.droppedAnimeIds() + library.planToWatchAnimeIds()
        if (seedIds.isEmpty()) return emptyList()

        val airing = ExternalApis.fetchLatestAiringWithSequels(seedIds, excludedIds, nowUnix)
        val recentIds = airing
            .filter { (id, ts) -> id !in excludedIds && ts <= nowUnix && (nowUnix - ts) <= ONE_WEEK_SECS }
            .keys
            .toList()
        if (recentIds.isEmpty()) return emptyList()

        val metaMap = ExternalApis.fetchAnilistMetadataBatch(
            recentIds.filter {
                val existing = library.catalog[it] ?: library.catalog["al:$it"]
                existing == null || existing.coverUrl.isNullOrBlank()
            }
        )

        val alerts = coroutineScope {
            recentIds.chunked(4).flatMap { wave ->
                wave.map { alId ->
                    async(Dispatchers.IO) {
                        var anime = library.catalog[alId] ?: library.catalog["al:$alId"] ?: metaMap[alId]
                            ?: histMap[alId]?.let { AnimeSearchResult("$alId::", alId, title = it.title) }
                            ?: return@async null
                        metaMap[alId]?.let { anime = anime.mergeWith(it) }
                        if (anime.miruroId.isBlank()) {
                            val found = runCatching { MiruroClient.search(miruroBase, anime.title, false) }.getOrNull()
                            val match = found?.firstOrNull { it.anilistId == alId } ?: found?.firstOrNull()
                            if (match != null) anime = anime.mergeWith(match)
                        }
                        val eps = if (anime.miruroId.isNotBlank()) {
                            runCatching { MiruroClient.fetchEpisodes(miruroBase, anime.miruroId) }.getOrDefault(emptyList())
                        } else emptyList()
                        val latestEp = eps.lastOrNull() ?: return@async null
                        val watchedEp = histMap[alId]?.epNo
                        val watchedNum = watchedEp?.toDoubleOrNull() ?: 0.0
                        val latestNum = latestEp.toDoubleOrNull() ?: 0.0
                        val hasNew = watchedEp == null || latestNum > watchedNum
                        LatestEpisodeAlert(
                            anilistId = alId,
                            anime = anime,
                            latestEp = latestEp,
                            totalEpisodes = eps.size,
                            watchedEp = watchedEp,
                            hasNew = hasNew,
                            airedAtUnix = airing[alId] ?: nowUnix
                        )
                    }
                }.awaitAll().filterNotNull()
            }
        }
        return alerts.sortedWith(
            compareByDescending<LatestEpisodeAlert> { it.hasNew }
                .thenByDescending { it.airedAtUnix }
        )
    }
}
