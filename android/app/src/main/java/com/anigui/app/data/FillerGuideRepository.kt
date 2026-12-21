package com.anigui.app.data

import android.content.Context
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

enum class EpisodeFillerKind {
    Canon,
    Filler,
    Recap
}

data class AnimeFillerMap(
    val malId: String,
    val episodes: Map<Int, EpisodeFillerKind>,
    val isAiring: Boolean,
    val fetchedAtUnix: Long
) {
    val fillerOrRecapCount: Int
        get() = episodes.values.count { it == EpisodeFillerKind.Filler || it == EpisodeFillerKind.Recap }

    val hasFillerOrRecap: Boolean
        get() = fillerOrRecapCount > 0

    fun kindForEpisodeToken(epToken: String): EpisodeFillerKind? {
        if (!hasFillerOrRecap) return null
        val epInt = parseEpInt(epToken) ?: return null
        return episodes[epInt]
    }

    fun isSkipCandidate(epToken: String): Boolean {
        val kind = kindForEpisodeToken(epToken) ?: return false
        return kind == EpisodeFillerKind.Filler || kind == EpisodeFillerKind.Recap
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("mal_id", malId)
        put("is_airing", isAiring)
        put("fetched_at_unix", fetchedAtUnix)
        val epsObj = JSONObject()
        for ((k, v) in episodes) {
            epsObj.put(
                k.toString(),
                when (v) {
                    EpisodeFillerKind.Filler -> "F"
                    EpisodeFillerKind.Recap -> "R"
                    EpisodeFillerKind.Canon -> "C"
                }
            )
        }
        put("episodes", epsObj)
    }

    companion object {
        private val EP_PREFIX_RE = Regex("""^(?:ep(?:isode)?\.?\s*)?0*(\d+)$""", RegexOption.IGNORE_CASE)

        fun parseEpInt(epToken: String): Int? {
            val trimmed = epToken.trim()
            if (trimmed.isEmpty()) return null
            trimmed.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
            trimmed.toDoubleOrNull()?.takeIf { it > 0.0 && it % 1.0 == 0.0 }?.let { return it.toInt() }
            EP_PREFIX_RE.matchEntire(trimmed)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
            return null
        }

        fun fromJson(o: JSONObject): AnimeFillerMap? {
            val mal = o.optString("mal_id", "").trim()
            val fetched = o.optLong("fetched_at_unix", 0L)
            if (mal.isBlank() || fetched <= 0L) return null
            val epsObj = o.optJSONObject("episodes")
            val eps = linkedMapOf<Int, EpisodeFillerKind>()
            if (epsObj != null) {
                epsObj.keys().forEach { k ->
                    val num = k.toIntOrNull() ?: return@forEach
                    val kind = when (epsObj.optString(k, "C")) {
                        "F" -> EpisodeFillerKind.Filler
                        "R" -> EpisodeFillerKind.Recap
                        else -> EpisodeFillerKind.Canon
                    }
                    eps[num] = kind
                }
            }
            return AnimeFillerMap(
                malId = mal,
                episodes = eps,
                isAiring = o.optBoolean("is_airing", false),
                fetchedAtUnix = fetched
            )
        }
    }
}

object FillerGuideRepository {
    private const val JIKAN_BASE = "https://api.jikan.moe/v4/anime"
    private const val FINISHED_TTL_SECS = 7L * 86_400L
    private const val AIRING_TTL_SECS = 12L * 3600L
    private const val MAX_PAGES = 25
    private const val CACHE_FILENAME = "filler_guide_cache.json"

    private val memoryCache = ConcurrentHashMap<String, AnimeFillerMap>()
    private val alToMalCache = ConcurrentHashMap<String, String>()
    private val diskLock = Any()
    @Volatile private var diskLoaded = false

    private fun cacheFile(context: Context): File = File(context.cacheDir, CACHE_FILENAME)

    private fun cleanPositiveIntId(raw: String?): String? =
        raw?.trim()?.toIntOrNull()?.takeIf { it > 0 }?.toString()

    private fun extractMalFromAnimeId(animeId: String?): String? {
        val parts = animeId?.split(':') ?: return null
        return cleanPositiveIntId(parts.getOrNull(2))
    }

    private fun ensureDiskLoaded(context: Context) {
        if (diskLoaded) return
        synchronized(diskLock) {
            if (diskLoaded) return
            diskLoaded = true
            val f = cacheFile(context)
            if (!f.exists()) return
            runCatching {
                val obj = JSONObject(f.readText(Charsets.UTF_8))
                val byMal = obj.optJSONObject("by_mal")
                val alMap = obj.optJSONObject("al_to_mal")
                if (byMal != null || alMap != null) {
                    byMal?.keys()?.forEach { k ->
                        byMal.optJSONObject(k)?.let { recObj ->
                            AnimeFillerMap.fromJson(recObj)?.let { memoryCache[k] = it }
                        }
                    }
                    alMap?.keys()?.forEach { k ->
                        val v = cleanPositiveIntId(alMap.optString(k, ""))
                        if (v != null) alToMalCache[k] = v
                    }
                } else {
                    obj.keys().forEach { k ->
                        val recObj = obj.optJSONObject(k) ?: return@forEach
                        AnimeFillerMap.fromJson(recObj)?.let { memoryCache[k] = it }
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
                val byMal = JSONObject()
                for ((k, v) in memoryCache) {
                    if (now - v.fetchedAtUnix > FINISHED_TTL_SECS * 2) continue
                    byMal.put(k, v.toJson())
                }
                val alMap = JSONObject()
                for ((al, mal) in alToMalCache) {
                    alMap.put(al, mal)
                }
                root.put("by_mal", byMal)
                root.put("al_to_mal", alMap)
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

    fun isFresh(entry: AnimeFillerMap, now: Long = nowUnix()): Boolean {
        val ttl = if (entry.isAiring) AIRING_TTL_SECS else FINISHED_TTL_SECS
        return (now - entry.fetchedAtUnix) < ttl
    }

    fun getCachedIfFresh(context: Context, malId: String): AnimeFillerMap? {
        val cleanMal = cleanPositiveIntId(malId) ?: return null
        ensureDiskLoaded(context)
        val rec = memoryCache[cleanMal] ?: return null
        return if (isFresh(rec)) rec else null
    }

    fun getCachedByAnilistIfFresh(
        context: Context,
        anilistId: String,
        malIdHint: String? = null,
        animeIdHint: String? = null
    ): AnimeFillerMap? {
        ensureDiskLoaded(context)
        val cleanAl = anilistId.removePrefix("al:").trim()
        val resolvedMal = cleanPositiveIntId(malIdHint)
            ?: extractMalFromAnimeId(animeIdHint)
            ?: cleanPositiveIntId(alToMalCache[cleanAl])
            ?: return null
        val rec = memoryCache[resolvedMal] ?: return null
        return if (isFresh(rec)) rec else null
    }

    private fun normalizeTitleForMatch(s: String): String =
        s.lowercase().replace(Regex("""[^a-z0-9]"""), "")

    private suspend fun searchJikanMalIdByTitle(vararg titles: String): String? {
        val candidates = titles.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        for (q in candidates) {
            val enc = java.net.URLEncoder.encode(q, "UTF-8").replace("+", "%20")
            val url = "$JIKAN_BASE?q=$enc&limit=5"
            val body = runCatching { HttpClient.getText(url, timeoutSec = 8) }.getOrNull() ?: continue
            val arr = runCatching { JSONObject(body).optJSONArray("data") }.getOrNull() ?: continue
            val targetNorm = normalizeTitleForMatch(q)
            var fallbackId: String? = null
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val id = item.optInt("mal_id", 0).takeIf { it > 0 }?.toString() ?: continue
                val tType = item.optString("type", "").trim().uppercase()
                if (tType == "MUSIC" || tType == "CM" || tType == "PV") continue
                val titlesToCheck = listOfNotNull(
                    item.optString("title", "").takeIf { it.isNotBlank() },
                    item.optString("title_english", "").takeIf { it.isNotBlank() }
                )
                if (titlesToCheck.any { normalizeTitleForMatch(it) == targetNorm }) {
                    return id
                }
                if (fallbackId == null && (tType == "TV" || tType == "ONA" || tType == "OVA" || tType == "MOVIE")) {
                    fallbackId = id
                }
            }
            if (fallbackId != null) return fallbackId
            delay(350L)
        }
        return null
    }

    suspend fun resolveMalId(
        context: Context,
        anilistId: String,
        animeId: String = "",
        malIdHint: String? = null,
        vararg titleHints: String
    ): String? {
        ensureDiskLoaded(context)
        val cleanAl = anilistId.removePrefix("al:").trim()
        val direct = cleanPositiveIntId(malIdHint)
            ?: extractMalFromAnimeId(animeId)
            ?: cleanPositiveIntId(alToMalCache[cleanAl])
        if (direct != null) return direct

        var resolved = if (cleanAl.isNotBlank()) {
            ExternalApis.fetchMalIdForAnilist(cleanAl) ?: run {
                delay(600L)
                ExternalApis.fetchMalIdForAnilist(cleanAl)
            }
        } else null

        if (resolved.isNullOrBlank()) {
            resolved = searchJikanMalIdByTitle(*titleHints)
        }
        val cleanResolved = cleanPositiveIntId(resolved) ?: return null
        if (cleanAl.isNotBlank()) {
            alToMalCache[cleanAl] = cleanResolved
            persistDiskCache(context)
        }
        return cleanResolved
    }

    fun parseJikanEpisodesPage(jsonText: String): Pair<Map<Int, EpisodeFillerKind>, Boolean>? {
        val obj = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
        val data = obj.optJSONArray("data") ?: return null
        val eps = linkedMapOf<Int, EpisodeFillerKind>()
        for (i in 0 until data.length()) {
            val row = data.optJSONObject(i) ?: continue
            val malEp = row.optInt("mal_id", 0)
            if (malEp <= 0) continue
            val isFiller = row.optBoolean("filler", false)
            val isRecap = row.optBoolean("recap", false)
            eps[malEp] = when {
                isFiller -> EpisodeFillerKind.Filler
                isRecap -> EpisodeFillerKind.Recap
                else -> EpisodeFillerKind.Canon
            }
        }
        val hasNext = obj.optJSONObject("pagination")?.optBoolean("has_next_page", false) ?: false
        return eps to hasNext
    }

    suspend fun fetchForAnime(
        context: Context,
        malId: String,
        isAiring: Boolean,
        anilistId: String = ""
    ): AnimeFillerMap? {
        val cleanMal = cleanPositiveIntId(malId) ?: return null
        ensureDiskLoaded(context)
        val cleanAl = anilistId.removePrefix("al:").trim()
        if (cleanAl.isNotBlank() && alToMalCache[cleanAl] != cleanMal) {
            alToMalCache[cleanAl] = cleanMal
        }
        val now = nowUnix()
        memoryCache[cleanMal]?.let { cached ->
            if (isFresh(cached, now)) return cached
        }

        val aggregated = linkedMapOf<Int, EpisodeFillerKind>()
        var page = 1
        var anySuccess = false
        var completedAllPages = false

        while (page <= MAX_PAGES) {
            val url = "$JIKAN_BASE/$cleanMal/episodes?page=$page"
            var body: String? = null
            val backoffs = longArrayOf(0L, 1000L, 2000L, 3500L)
            for (waitMs in backoffs) {
                if (waitMs > 0L) delay(waitMs)
                body = runCatching { HttpClient.getText(url, timeoutSec = 10) }.getOrNull()
                if (body != null) break
            }
            if (body == null) break
            val parsed = parseJikanEpisodesPage(body) ?: break
            anySuccess = true
            aggregated.putAll(parsed.first)
            if (!parsed.second) {
                completedAllPages = true
                break
            }
            page++
            delay(420L)
        }

        if (!anySuccess) return memoryCache[cleanMal]

        val result = AnimeFillerMap(
            malId = cleanMal,
            episodes = aggregated,
            isAiring = isAiring,
            fetchedAtUnix = now
        )
        if (completedAllPages || page > MAX_PAGES) {
            memoryCache[cleanMal] = result
            persistDiskCache(context)
        }
        return result
    }
}
