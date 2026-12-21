package com.anigui.app.data

import android.content.Context
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

data class NextEpisodeInfo(
    val anilistId: String,
    val mediaKind: MediaKind,
    val title: String,
    val coverUrl: String? = null,
    val episodeNumber: Int? = null,
    val seasonNumber: Int? = null,
    val airingAtUnix: Long,
    val airDateYmd: String? = null,
    val dateOnly: Boolean = false,
    val mediaStatus: String = "",
    val fetchedAtUnix: Long = nowUnix()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("anilist_id", anilistId)
        put("media_kind", mediaKind.wire)
        put("title", title)
        put("cover_url", coverUrl ?: JSONObject.NULL)
        put("episode_number", episodeNumber ?: JSONObject.NULL)
        put("season_number", seasonNumber ?: JSONObject.NULL)
        put("airing_at_unix", airingAtUnix)
        put("air_date_ymd", airDateYmd ?: JSONObject.NULL)
        put("date_only", dateOnly)
        put("media_status", mediaStatus)
        put("fetched_at_unix", fetchedAtUnix)
    }

    companion object {
        fun fromJson(o: JSONObject): NextEpisodeInfo? {
            val id = o.optString("anilist_id", "").trim()
            val at = o.optLong("airing_at_unix", 0L)
            if (id.isBlank() || at <= 0L) return null
            return NextEpisodeInfo(
                anilistId = id,
                mediaKind = MediaKind.fromWire(o.optString("media_kind", "Anime")),
                title = o.optString("title", id).ifBlank { id },
                coverUrl = if (o.isNull("cover_url")) null else o.optString("cover_url").trim().ifBlank { null },
                episodeNumber = if (o.isNull("episode_number")) null else o.optInt("episode_number", 0).takeIf { it > 0 },
                seasonNumber = if (o.isNull("season_number")) null else o.optInt("season_number", 0).takeIf { it > 0 },
                airingAtUnix = at,
                airDateYmd = if (o.isNull("air_date_ymd")) null else o.optString("air_date_ymd").trim().ifBlank { null },
                dateOnly = o.optBoolean("date_only", false),
                mediaStatus = o.optString("media_status", "").trim(),
                fetchedAtUnix = o.optLong("fetched_at_unix", 0L)
            )
        }
    }
}

object NextEpisodeCountdownFormatter {

    fun isFinishedStatus(rawStatus: String): Boolean {
        val norm = rawStatus.trim().uppercase()
        return norm == "FINISHED" || norm == "CANCELLED" || norm == "ENDED" || norm == "CANCELED"
    }

    private fun ymdToUtcEpochDay(y: Int, m: Int, d: Int): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(y, m - 1, d, 0, 0, 0)
        }
        return cal.timeInMillis / 86_400_000L
    }

    private fun parseYmdEpochDay(ymd: String): Long? {
        val parts = ymd.trim().split('-')
        if (parts.size != 3) return null
        val y = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        val d = parts[2].toIntOrNull() ?: return null
        if (y !in 1970..2100 || m !in 1..12 || d !in 1..31) return null
        return ymdToUtcEpochDay(y, m, d)
    }

    private fun todayLocalEpochDay(nowUnix: Long): Long {
        val local = Calendar.getInstance(TimeZone.getDefault()).apply {
            timeInMillis = nowUnix * 1000L
        }
        return ymdToUtcEpochDay(
            local.get(Calendar.YEAR),
            local.get(Calendar.MONTH) + 1,
            local.get(Calendar.DAY_OF_MONTH)
        )
    }

    private fun isSameLocalDay(unixA: Long, unixB: Long): Boolean {
        val ca = Calendar.getInstance(TimeZone.getDefault()).apply { timeInMillis = unixA * 1000L }
        val cb = Calendar.getInstance(TimeZone.getDefault()).apply { timeInMillis = unixB * 1000L }
        return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR) &&
            ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR)
    }

    private fun arDays(d: Long): String = when {
        d == 1L -> "يوم"
        d == 2L -> "يومين"
        d in 3L..10L -> "$d أيام"
        else -> "$d يوماً"
    }

    private fun arHours(h: Long): String = when {
        h == 1L -> "ساعة"
        h == 2L -> "ساعتين"
        h in 3L..10L -> "$h ساعات"
        else -> "$h ساعة"
    }

    private fun arMins(m: Long): String = when {
        m == 1L -> "دقيقة"
        m == 2L -> "دقيقتين"
        m in 3L..10L -> "$m دقائق"
        else -> "$m دقيقة"
    }

    fun episodePrefix(info: NextEpisodeInfo, isArabic: Boolean): String {
        val ep = info.episodeNumber
        return if (info.mediaKind == MediaKind.Series && info.seasonNumber != null && ep != null) {
            if (isArabic) "الموسم ${info.seasonNumber} الحلقة $ep" else "S%02dE%02d".format(info.seasonNumber, ep)
        } else if (ep != null) {
            if (isArabic) "الحلقة $ep" else "Ep $ep"
        } else {
            if (isArabic) "الحلقة القادمة" else "Next Ep"
        }
    }

    fun formatBanner(info: NextEpisodeInfo, nowUnix: Long, isArabic: Boolean): String? {
        if (info.mediaKind == MediaKind.Movie || isFinishedStatus(info.mediaStatus)) return null
        val prefix = episodePrefix(info, isArabic)
        if (info.dateOnly) {
            val targetDay = info.airDateYmd?.let { parseYmdEpochDay(it) } ?: return null
            val today = todayLocalEpochDay(nowUnix)
            val daysDiff = targetDay - today
            if (daysDiff < 0L) return null
            return if (isArabic) {
                when (daysDiff) {
                    0L -> "$prefix تُعرض اليوم"
                    1L -> "$prefix غداً"
                    else -> "$prefix بعد ${arDays(daysDiff)}"
                }
            } else {
                when (daysDiff) {
                    0L -> "$prefix airs today"
                    1L -> "$prefix tomorrow"
                    else -> "$prefix in $daysDiff days"
                }
            }
        }

        val diff = info.airingAtUnix - nowUnix
        if (diff <= 0L) {
            return if (diff > -6L * 3600L) {
                if (isArabic) "$prefix تُعرض اليوم" else "$prefix airs today"
            } else {
                null
            }
        }
        val totalMins = (diff / 60L).coerceAtLeast(1L)
        val days = totalMins / (24L * 60L)
        val hours = (totalMins % (24L * 60L)) / 60L
        val mins = totalMins % 60L
        val sameDay = isSameLocalDay(info.airingAtUnix, nowUnix)

        return if (isArabic) {
            when {
                days > 0L && hours > 0L -> "$prefix بعد ${arDays(days)} و${arHours(hours)}"
                days > 0L -> "$prefix بعد ${arDays(days)}"
                hours > 0L && sameDay -> {
                    if (hours <= 2L && mins > 0L) "$prefix اليوم بعد ${arHours(hours)} و${arMins(mins)}"
                    else "$prefix اليوم بعد ${arHours(hours)}"
                }
                hours > 0L -> {
                    if (mins > 0L && hours <= 2L) "$prefix بعد ${arHours(hours)} و${arMins(mins)}"
                    else "$prefix بعد ${arHours(hours)}"
                }
                else -> "$prefix بعد ${arMins(mins)}"
            }
        } else {
            when {
                days > 0L && hours > 0L -> "$prefix in ${days}d ${hours}h"
                days > 0L -> "$prefix in ${days}d"
                hours > 0L && mins > 0L -> "$prefix in ${hours}h ${mins}m"
                hours > 0L -> "$prefix in ${hours}h"
                else -> "$prefix in ${mins}m"
            }
        }
    }

    fun formatCompactBadge(info: NextEpisodeInfo, nowUnix: Long, isArabic: Boolean): String? {
        if (info.mediaKind == MediaKind.Movie || isFinishedStatus(info.mediaStatus)) return null
        if (info.dateOnly) {
            val targetDay = info.airDateYmd?.let { parseYmdEpochDay(it) } ?: return null
            val daysDiff = targetDay - todayLocalEpochDay(nowUnix)
            if (daysDiff < 0L) return null
            return if (isArabic) {
                when (daysDiff) {
                    0L -> "اليوم"
                    1L -> "غداً"
                    else -> "بعد ${arDays(daysDiff)}"
                }
            } else {
                when (daysDiff) {
                    0L -> "Today"
                    1L -> "Tomorrow"
                    else -> "${daysDiff}d"
                }
            }
        }

        val diff = info.airingAtUnix - nowUnix
        if (diff <= 0L) {
            return if (diff > -6L * 3600L) (if (isArabic) "اليوم" else "Today") else null
        }
        val totalMins = (diff / 60L).coerceAtLeast(1L)
        val days = totalMins / (24L * 60L)
        val hours = (totalMins % (24L * 60L)) / 60L
        val mins = totalMins % 60L
        return if (isArabic) {
            when {
                days > 0L -> "بعد ${arDays(days)}"
                hours > 0L -> "بعد ${arHours(hours)}"
                else -> "بعد ${arMins(mins)}"
            }
        } else {
            when {
                days > 0L -> "${days}d ${hours}h"
                hours > 0L -> "${hours}h ${mins}m"
                else -> "${mins}m"
            }
        }
    }
}

object NextEpisodeRepository {
    private const val ANILIST_URL = "https://graphql.anilist.co"
    private const val TMDB_PROXY_BASE = "https://themoviedb.vidsrc.su/api/tmdb"
    private const val CACHE_TTL_SECS = 45L * 60L
    private const val CACHE_FILENAME = "next_episode_cache.json"

    private data class CacheRecord(
        val info: NextEpisodeInfo?,
        val fetchedAtUnix: Long
    )

    private val memoryCache = ConcurrentHashMap<String, CacheRecord>()
    private val diskLock = Any()
    @Volatile private var diskLoaded = false

    private fun cacheFile(context: Context): File =
        File(context.cacheDir, CACHE_FILENAME)

    private fun ensureDiskLoaded(context: Context) {
        if (diskLoaded) return
        synchronized(diskLock) {
            if (diskLoaded) return
            diskLoaded = true
            val f = cacheFile(context)
            if (!f.exists()) return
            runCatching {
                val obj = JSONObject(f.readText(Charsets.UTF_8))
                obj.keys().forEach { k ->
                    val recObj = obj.optJSONObject(k) ?: return@forEach
                    val fetchedAt = recObj.optLong("fetched_at_unix", 0L)
                    val info = if (recObj.isNull("info")) null else {
                        recObj.optJSONObject("info")?.let { NextEpisodeInfo.fromJson(it) }
                    }
                    if (fetchedAt > 0L) {
                        memoryCache[k] = CacheRecord(info, fetchedAt)
                    }
                }
            }
        }
    }

    private fun persistDiskCache(context: Context) {
        synchronized(diskLock) {
            runCatching {
                val now = nowUnix()
                val root = JSONObject()
                for ((k, v) in memoryCache) {
                    if (now - v.fetchedAtUnix > CACHE_TTL_SECS * 4) continue
                    val entry = JSONObject()
                    entry.put("fetched_at_unix", v.fetchedAtUnix)
                    entry.put("info", v.info?.toJson() ?: JSONObject.NULL)
                    root.put(k, entry)
                }
                val f = cacheFile(context)
                val tmp = File(f.parentFile, "${f.name}.tmp.${System.nanoTime()}")
                tmp.writeText(root.toString(), Charsets.UTF_8)
                if (!tmp.renameTo(f)) {
                    f.writeText(root.toString(), Charsets.UTF_8)
                    tmp.delete()
                }
            }
        }
    }

    private fun isFresh(rec: CacheRecord?, now: Long): Boolean {
        if (rec == null) return false
        if (now - rec.fetchedAtUnix >= CACHE_TTL_SECS) return false
        val info = rec.info
        if (info != null && !info.dateOnly && info.airingAtUnix < now - 3600L) return false
        return true
    }

    fun getCachedIfFresh(context: Context, anilistId: String): NextEpisodeInfo? {
        ensureDiskLoaded(context)
        val cleanId = anilistId.removePrefix("al:").trim()
        val rec = memoryCache[cleanId] ?: return null
        val now = nowUnix()
        return if (isFresh(rec, now)) rec.info else null
    }

    fun getCachedAll(context: Context): Map<String, NextEpisodeInfo> {
        ensureDiskLoaded(context)
        val now = nowUnix()
        val out = linkedMapOf<String, NextEpisodeInfo>()
        for ((k, rec) in memoryCache) {
            val info = rec.info ?: continue
            if (isFresh(rec, now)) {
                out[k] = info
            }
        }
        return out
    }

    suspend fun fetchForItems(
        context: Context,
        items: List<AnimeSearchResult>,
        forceRefresh: Boolean = false
    ): Map<String, NextEpisodeInfo> = coroutineScope {
        ensureDiskLoaded(context)
        val now = nowUnix()
        val out = linkedMapOf<String, NextEpisodeInfo>()
        val animeToFetch = mutableListOf<String>()
        val seriesToFetch = mutableListOf<AnimeSearchResult>()

        for (item in items) {
            val cleanId = item.anilistId.removePrefix("al:").trim()
            if (cleanId.isBlank() || item.isMovieDisplay()) continue
            if (NextEpisodeCountdownFormatter.isFinishedStatus(item.mediaStatus)) continue
            val cached = memoryCache[cleanId]
            if (!forceRefresh && isFresh(cached, now)) {
                cached?.info?.let { out[cleanId] = it }
                continue
            }
            if (item.isSeries() || cleanId.startsWith("tv_")) {
                seriesToFetch.add(item)
            } else if (cleanId.toIntOrNull() != null) {
                animeToFetch.add(cleanId)
            }
        }

        val animeDef = async {
            if (animeToFetch.isNotEmpty()) fetchAnilistBatch(animeToFetch.distinct(), now)
            else emptyMap()
        }
        val seriesDefs = seriesToFetch.distinctBy { it.anilistId }.take(20).map { sItem ->
            async { sItem.anilistId to runCatching { fetchSeriesNextEpisode(sItem, now) }.getOrNull() }
        }

        val fetchedAnime = animeDef.await()
        for ((id, info) in fetchedAnime) {
            memoryCache[id] = CacheRecord(info, now)
            if (info != null) out[id] = info
        }
        for (id in animeToFetch.distinct()) {
            if (id !in fetchedAnime && !memoryCache.containsKey(id)) {
                memoryCache[id] = CacheRecord(null, now)
            }
        }

        val seriesResults = seriesDefs.awaitAll()
        for ((id, info) in seriesResults) {
            val cleanId = id.removePrefix("al:").trim()
            memoryCache[cleanId] = CacheRecord(info, now)
            if (info != null) out[cleanId] = info
        }

        if (animeToFetch.isNotEmpty() || seriesToFetch.isNotEmpty()) {
            persistDiskCache(context)
        }
        out
    }

    suspend fun fetchForSingle(
        context: Context,
        item: AnimeSearchResult,
        forceRefresh: Boolean = false
    ): NextEpisodeInfo? {
        if (item.isMovieDisplay() || NextEpisodeCountdownFormatter.isFinishedStatus(item.mediaStatus)) {
            return null
        }
        val map = fetchForItems(context, listOf(item), forceRefresh = forceRefresh)
        return map[item.anilistId.removePrefix("al:").trim()]
    }

    private fun fetchAnilistBatch(ids: List<String>, now: Long): Map<String, NextEpisodeInfo?> {
        val numericIds = ids.mapNotNull { it.toIntOrNull() }.filter { it > 0 }.distinct()
        if (numericIds.isEmpty()) return emptyMap()
        val query = """
            query (${'$'}ids: [Int]) {
              Page(page: 1, perPage: 50) {
                media(id_in: ${'$'}ids, type: ANIME) {
                  id
                  status
                  format
                  title { english romaji }
                  coverImage { extraLarge large medium }
                  nextAiringEpisode { airingAt episode }
                }
              }
            }
        """.trimIndent()
        val out = linkedMapOf<String, NextEpisodeInfo?>()
        for (chunk in numericIds.chunked(50)) {
            val payload = JSONObject()
                .put("query", query)
                .put("variables", JSONObject().put("ids", JSONArray(chunk)))
                .toString()
            val (code, body) = runCatching {
                HttpClient.postJson(ANILIST_URL, payload, timeoutSec = 10)
            }.getOrNull() ?: continue
            if (code != 200) continue
            val mediaArr = runCatching {
                JSONObject(body).optJSONObject("data")?.optJSONObject("Page")?.optJSONArray("media")
            }.getOrNull() ?: continue
            for (i in 0 until mediaArr.length()) {
                val m = mediaArr.optJSONObject(i) ?: continue
                val id = m.optInt("id", 0)
                if (id <= 0) continue
                val idStr = id.toString()
                val status = m.optString("status", "").takeIf { it != "null" }.orEmpty()
                val format = m.optString("format", "").takeIf { it != "null" }.orEmpty()
                if (format.equals("MOVIE", ignoreCase = true) || NextEpisodeCountdownFormatter.isFinishedStatus(status)) {
                    out[idStr] = null
                    continue
                }
                val nextObj = if (m.isNull("nextAiringEpisode")) null else m.optJSONObject("nextAiringEpisode")
                val airingAt = nextObj?.optLong("airingAt", 0L) ?: 0L
                val ep = nextObj?.optInt("episode", 0)?.takeIf { it > 0 }
                if (airingAt <= now - 1800L) {
                    out[idStr] = null
                    continue
                }
                val tObj = m.optJSONObject("title")
                val title = tObj?.optString("english")?.takeIf { it.isNotBlank() && it != "null" }
                    ?: tObj?.optString("romaji")?.takeIf { it.isNotBlank() && it != "null" }
                    ?: "Anime #$idStr"
                val covObj = m.optJSONObject("coverImage")
                val cover = ExternalApis.safeAnilistImageUrl(
                    covObj?.optString("extraLarge")?.takeIf { it.isNotBlank() && it != "null" }
                        ?: covObj?.optString("large")?.takeIf { it.isNotBlank() && it != "null" }
                        ?: covObj?.optString("medium")?.takeIf { it.isNotBlank() && it != "null" }
                )
                out[idStr] = NextEpisodeInfo(
                    anilistId = idStr,
                    mediaKind = MediaKind.Anime,
                    title = title,
                    coverUrl = cover,
                    episodeNumber = ep,
                    seasonNumber = null,
                    airingAtUnix = airingAt,
                    airDateYmd = null,
                    dateOnly = false,
                    mediaStatus = status,
                    fetchedAtUnix = now
                )
            }
        }
        return out
    }

    private fun fetchSeriesNextEpisode(item: AnimeSearchResult, now: Long): NextEpisodeInfo? {
        val cleanId = item.anilistId.removePrefix("al:").trim()
        val imdb = CinemaClient.extractImdbId(item)
        var tmdbId = item.tmdbId?.trim()?.takeIf { it.isNotBlank() }
        if (tmdbId == null && imdb != null) {
            val findUrl = "$TMDB_PROXY_BASE/find/$imdb?external_source=imdb_id"
            val findJson = runCatching { JSONObject(HttpClient.getText(findUrl, timeoutSec = 8)) }.getOrNull()
            val first = findJson?.optJSONArray("tv_results")?.optJSONObject(0)
            val idVal = first?.optLong("id", 0L) ?: 0L
            if (idVal > 0L) tmdbId = idVal.toString()
        }

        if (tmdbId != null) {
            val tvUrl = "$TMDB_PROXY_BASE/tv/$tmdbId"
            val tvJson = runCatching { JSONObject(HttpClient.getText(tvUrl, timeoutSec = 8)) }.getOrNull()
            if (tvJson != null) {
                val status = tvJson.optString("status", "").takeIf { it != "null" }?.trim().orEmpty()
                if (NextEpisodeCountdownFormatter.isFinishedStatus(status)) {
                    return null
                }
                val nextObj = if (tvJson.isNull("next_episode_to_air")) null else tvJson.optJSONObject("next_episode_to_air")
                if (nextObj != null) {
                    val airDate = nextObj.optString("air_date", "").takeIf { it != "null" }?.trim().orEmpty()
                    if (airDate.length >= 10) {
                        val ymd = airDate.substring(0, 10)
                        val epNum = nextObj.optInt("episode_number", 0).takeIf { it > 0 }
                        val seasonNum = nextObj.optInt("season_number", 0).takeIf { it > 0 }
                        val parts = ymd.split('-')
                        if (parts.size == 3) {
                            val y = parts[0].toIntOrNull()
                            val m = parts[1].toIntOrNull()
                            val d = parts[2].toIntOrNull()
                            if (y != null && m != null && d != null) {
                                val cal = Calendar.getInstance(TimeZone.getDefault()).apply {
                                    clear()
                                    set(y, m - 1, d, 23, 59, 59)
                                }
                                val airingAt = cal.timeInMillis / 1000L
                                if (airingAt >= now - 86_400L) {
                                    val posterPath = tvJson.optString("poster_path", "").takeIf { it.isNotBlank() && it != "null" }
                                    val cover = item.thumbnailUrl()
                                        ?: posterPath?.let { ExternalApis.safeAnilistImageUrl("https://image.tmdb.org/t/p/w500$it") }
                                    return NextEpisodeInfo(
                                        anilistId = cleanId,
                                        mediaKind = MediaKind.Series,
                                        title = item.title.ifBlank { tvJson.optString("name", cleanId) },
                                        coverUrl = cover,
                                        episodeNumber = epNum,
                                        seasonNumber = seasonNum,
                                        airingAtUnix = airingAt,
                                        airDateYmd = ymd,
                                        dateOnly = true,
                                        mediaStatus = status,
                                        fetchedAtUnix = now
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Cinemeta fallback: scan videos[] for earliest unreleased/today episode with YYYY-MM-DD release date
        if (imdb != null) {
            return fetchSeriesNextFromCinemeta(cleanId, item, imdb, now)
        }
        return null
    }

    private fun fetchSeriesNextFromCinemeta(
        cleanId: String,
        item: AnimeSearchResult,
        imdb: String,
        now: Long
    ): NextEpisodeInfo? {
        val url = "https://v3-cinemeta.strem.io/meta/series/$imdb.json"
        val json = runCatching { JSONObject(HttpClient.getText(url, timeoutSec = 8)) }.getOrNull() ?: return null
        val meta = json.optJSONObject("meta") ?: return null
        val status = meta.optString("status", "").takeIf { it != "null" }?.trim().orEmpty()
        if (NextEpisodeCountdownFormatter.isFinishedStatus(status)) return null
        val videos = meta.optJSONArray("videos") ?: return null

        val localNow = Calendar.getInstance(TimeZone.getDefault()).apply { timeInMillis = now * 1000L }
        val todayStr = "%04d-%02d-%02d".format(
            localNow.get(Calendar.YEAR),
            localNow.get(Calendar.MONTH) + 1,
            localNow.get(Calendar.DAY_OF_MONTH)
        )

        var bestYmd: String? = null
        var bestEp: Int? = null
        var bestSeason: Int? = null
        for (i in 0 until videos.length()) {
            val v = videos.optJSONObject(i) ?: continue
            val rel = v.optString("released", "").takeIf { it.length >= 10 && it != "null" }?.substring(0, 10) ?: continue
            if (rel < todayStr) continue
            val season = v.optInt("season", 0).takeIf { it > 0 } ?: continue
            val ep = v.optInt("episode", 0).takeIf { it > 0 } ?: v.optInt("number", 0).takeIf { it > 0 } ?: continue
            if (bestYmd == null || rel < bestYmd) {
                bestYmd = rel
                bestEp = ep
                bestSeason = season
            }
        }
        val ymd = bestYmd ?: return null
        val parts = ymd.split('-')
        if (parts.size != 3) return null
        val y = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        val d = parts[2].toIntOrNull() ?: return null
        val cal = Calendar.getInstance(TimeZone.getDefault()).apply {
            clear()
            set(y, m - 1, d, 23, 59, 59)
        }
        return NextEpisodeInfo(
            anilistId = cleanId,
            mediaKind = MediaKind.Series,
            title = item.title.ifBlank { meta.optString("name", cleanId) },
            coverUrl = item.thumbnailUrl() ?: ExternalApis.safeAnilistImageUrl(meta.optString("poster", "")),
            episodeNumber = bestEp,
            seasonNumber = bestSeason,
            airingAtUnix = cal.timeInMillis / 1000L,
            airDateYmd = ymd,
            dateOnly = true,
            mediaStatus = status,
            fetchedAtUnix = now
        )
    }
}
