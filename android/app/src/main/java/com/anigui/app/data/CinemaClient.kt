package com.anigui.app.data

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

enum class StreamProbeResult {
    ValidHls,
    ValidProgressive,
    Failed
}

object CinemaClient {
    private const val CINEMETA_BASE = "https://v3-cinemeta.strem.io"
    private const val VIXSRC_BASE = "https://vixsrc.to"
    private const val VIDSRC_BUZZ_BASE = "https://vidsrc.buzz"
    private const val VIDSRC_SU_BASE = "https://vidsrc.su"
    private const val VIDSRC_XYZ_BASE = "https://vidsrc.xyz"
    private const val TMDB_PROXY_BASE = "https://themoviedb.vidsrc.su/api/tmdb"

    private val SE_RE = Regex("""(?i)S(\d{1,3})\s*E(\d{1,4})|(\d{1,3})x(\d{1,4})""")
    private val YEAR_RE = Regex("""\b(19\d{2}|20\d{2})\b""")
    private val domainScores = ConcurrentHashMap<String, Int>()

    data class ResolvedCinemaIds(
        val imdbId: String?,
        val tmdbId: String?,
        val originalTitle: String? = null,
        val releaseYear: Int? = null
    )

    fun formatSeasonEpisodeToken(season: Int, episode: Int): String =
        "S%02dE%02d".format(java.util.Locale.US, season, episode)

    fun parseSeasonEpisodeToken(ep: String): Pair<Int, Int>? {
        val m = SE_RE.find(ep.trim()) ?: return null
        val s = m.groupValues[1].ifBlank { m.groupValues[3] }.toIntOrNull() ?: return null
        val e = m.groupValues[2].ifBlank { m.groupValues[4] }.toIntOrNull() ?: return null
        return s to e
    }

    fun cinemaCanonicalId(imdbId: String, kind: MediaKind): String {
        val clean = imdbId.trim()
        return when (kind) {
            MediaKind.Movie -> "mv_$clean"
            MediaKind.Series -> "tv_$clean"
            MediaKind.Anime -> clean
        }
    }

    fun extractImdbId(item: AnimeSearchResult): String? {
        item.imdbId?.trim()?.takeIf { it.startsWith("tt") }?.let { return it }
        val al = item.anilistId
        val rest = al.removePrefix("mv_").removePrefix("tv_")
        return if (rest != al && rest.startsWith("tt")) rest else null
    }

    fun extractTmdbId(item: AnimeSearchResult): String? {
        item.tmdbId?.trim()?.takeIf { it.isNotBlank() && it != "null" }?.let { return it }
        for (prefix in listOf("mv_tmdb_", "tv_tmdb_")) {
            if (item.anilistId.startsWith(prefix)) {
                val rest = item.anilistId.removePrefix(prefix).trim()
                if (rest.all { it.isDigit() } && rest.isNotEmpty()) return rest
            }
        }
        return null
    }

    fun hostOf(url: String): String =
        runCatching { URI(url.trim()).host?.lowercase().orEmpty() }.getOrDefault("")

    fun recordHostSuccess(url: String) {
        val h = hostOf(url)
        if (h.isBlank()) return
        domainScores.compute(h) { _, cur -> ((cur ?: 0) + 2).coerceAtMost(6) }
    }

    fun recordHostFailure(url: String) {
        val h = hostOf(url)
        if (h.isBlank()) return
        domainScores.compute(h) { _, cur -> ((cur ?: 0) - 3).coerceAtLeast(-10) }
    }

    fun scoreForUrl(url: String): Int {
        val h = hostOf(url)
        return if (h.isBlank()) 0 else domainScores[h] ?: 0
    }

    fun prioritizeFailoverOrder(candidates: List<StreamCandidate>, startIndex: Int): List<Int> {
        if (candidates.isEmpty()) return emptyList()
        val safeStart = startIndex.coerceIn(candidates.indices)
        val remaining = candidates.indices.filter { it != safeStart }
        val sortedRemaining = remaining.sortedWith(
            compareByDescending<Int> { scoreForUrl(candidates[it].videoUrl) }
                .thenByDescending { candidates[it].qualityRank() }
                .thenBy { it }
        )
        // Spread distinct (server, host) entries before retrying duplicate hosts/lower qualities
        val primaryKeySeen = HashSet<String>()
        val firstPass = mutableListOf<Int>()
        val secondPass = mutableListOf<Int>()
        val startKey = "${candidates[safeStart].server.lowercase()}|${hostOf(candidates[safeStart].videoUrl)}"
        primaryKeySeen.add(startKey)
        for (idx in sortedRemaining) {
            val c = candidates[idx]
            val key = "${c.server.lowercase()}|${hostOf(c.videoUrl)}"
            if (primaryKeySeen.add(key)) {
                firstPass.add(idx)
            } else {
                secondPass.add(idx)
            }
        }
        return listOf(safeStart) + firstPass + secondPass
    }

    fun normalizeStreamUrl(baseUrl: String, raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
        if (trimmed.startsWith("//")) return "https:$trimmed"
        return runCatching { URI(baseUrl).resolve(trimmed).toString() }.getOrElse { trimmed }
    }

    fun extractOrigin(url: String): String = runCatching {
        val u = URI(url.trim())
        val scheme = u.scheme ?: return@runCatching ""
        val host = u.host ?: return@runCatching ""
        if (u.port > 0) "$scheme://$host:${u.port}" else "$scheme://$host"
    }.getOrDefault("")

    fun extractJsonObjectAfter(html: String, marker: String): JSONObject? {
        val idx = html.indexOf(marker)
        if (idx < 0) return null
        val start = html.indexOf('{', idx + marker.length)
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until html.length) {
            val ch = html[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) {
                        val rawJson = html.substring(start, i + 1)
                        return runCatching { JSONObject(rawJson) }.getOrNull()
                    }
                }
            }
        }
        return null
    }

    fun extractDirectMediaFromHtml(html: String, pageUrl: String): List<Pair<String, Boolean>> {
        val out = linkedMapOf<String, Boolean>()
        val directRe = Regex("""["']((?:https?:)?//[^"'\s<>\\]+\.(?:m3u8|mp4)(?:\?[^"'\s<>\\]*)?)["']""", RegexOption.IGNORE_CASE)
        for (m in directRe.findAll(html)) {
            val u = normalizeStreamUrl(pageUrl, m.groupValues[1].replace("\\/", "/"))
            if (u.startsWith("http")) {
                out.putIfAbsent(u, u.contains(".m3u8", ignoreCase = true))
            }
        }
        val keyUrlRe = Regex("""(?:file|source|src|url)\s*[:=]\s*["']([^"'\s<>]+\.(?:m3u8|mp4)(?:\?[^"'\s<>]*)?)["']""", RegexOption.IGNORE_CASE)
        for (m in keyUrlRe.findAll(html)) {
            val u = normalizeStreamUrl(pageUrl, m.groupValues[1].replace("\\/", "/"))
            if (u.startsWith("http")) {
                out.putIfAbsent(u, u.contains(".m3u8", ignoreCase = true))
            }
        }
        return out.entries.map { it.key to it.value }
    }

    fun isLikelyHlsUrl(url: String): Boolean {
        val lower = url.trim().lowercase()
        if (lower.isEmpty()) return false
        val path = lower.substringBefore('?').substringBefore('#')
        return lower.contains(".m3u8") ||
            path.contains("/playlist/") ||
            path.contains("/hls/") ||
            path.endsWith("/master.txt") ||
            path.endsWith("/index.txt") ||
            lower.contains("format=m3u8") ||
            lower.contains("type=m3u8")
    }

    fun probeStreamCandidateDetailed(candidate: StreamCandidate, timeoutSec: Long = 6): StreamProbeResult {
        val ua = HttpClient.sanitizeUserAgent(candidate.userAgent)
        val headers = buildMap {
            if (candidate.referer.isNotBlank()) put("Referer", candidate.referer)
            if (candidate.origin.isNotBlank()) put("Origin", candidate.origin)
            if (candidate.cookie.isNotBlank()) put("Cookie", candidate.cookie)
            put("Accept", "*/*")
        }
        fun probeUrl(rawUrl: String, expectHls: Boolean): StreamProbeResult {
            val url = rawUrl.trim()
            if (!url.startsWith("http://") && !url.startsWith("https://")) return StreamProbeResult.Failed
            return runCatching {
                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("User-Agent", ua)
                if (!expectHls && !isLikelyHlsUrl(url)) {
                    reqBuilder.header("Range", "bytes=0-1023")
                }
                headers.forEach { (k, v) -> reqBuilder.header(k, v) }
                HttpClient.clientWithTimeout(minOf(timeoutSec, 4L), timeoutSec)
                    .newCall(reqBuilder.build())
                    .execute()
                    .use { resp ->
                        if (!resp.isSuccessful) return@use StreamProbeResult.Failed
                        val ctype = resp.header("Content-Type").orEmpty().lowercase()
                        if (ctype.contains("text/html")) return@use StreamProbeResult.Failed
                        val bodyStream = resp.body?.byteStream() ?: return@use StreamProbeResult.Failed
                        val buf = ByteArray(16 * 1024)
                        var total = 0
                        while (total < buf.size) {
                            val n = bodyStream.read(buf, total, buf.size - total)
                            if (n <= 0) break
                            total += n
                        }
                        if (total <= 0) return@use StreamProbeResult.Failed
                        val preview = String(buf, 0, total, Charsets.UTF_8)
                        val lower = preview.lowercase()
                        if (lower.contains("<!doctype html") || lower.contains("<html") || lower.contains("<title>just a moment")) {
                            return@use StreamProbeResult.Failed
                        }
                        if (preview.contains("#EXTM3U")) {
                            StreamProbeResult.ValidHls
                        } else if (
                            !expectHls &&
                            !url.contains(".m3u8", ignoreCase = true) &&
                            (ctype.isBlank() ||
                                ctype.contains("video/") ||
                                ctype.contains("application/octet-stream") ||
                                ctype.contains("binary/octet-stream"))
                        ) {
                            StreamProbeResult.ValidProgressive
                        } else {
                            StreamProbeResult.Failed
                        }
                    }
            }.getOrDefault(StreamProbeResult.Failed)
        }

        val videoOutcome = probeUrl(candidate.videoUrl, candidate.isHls)
        if (videoOutcome == StreamProbeResult.Failed) return StreamProbeResult.Failed
        val audioUrl = candidate.audioUrl.trim()
        if (audioUrl.isNotBlank() && probeUrl(audioUrl, candidate.isHls) == StreamProbeResult.Failed) {
            return StreamProbeResult.Failed
        }
        return videoOutcome
    }

    fun probeStreamCandidate(candidate: StreamCandidate, timeoutSec: Long = 5): Boolean =
        probeStreamCandidateDetailed(candidate, timeoutSec) != StreamProbeResult.Failed

    fun resolveCinemaIds(item: AnimeSearchResult): ResolvedCinemaIds {
        val kind = item.inferredMediaKind()
        var imdb = extractImdbId(item)
        var tmdb = extractTmdbId(item)
        var origTitle: String? = item.englishTitle.ifBlank { item.title.ifBlank { null } }
        var relYear: Int? = item.seasonYear

        if (tmdb != null && imdb == null) {
            val path = if (kind == MediaKind.Movie) "movie" else "tv"
            val tmdbDetail = runCatching {
                HttpClient.getText("$TMDB_PROXY_BASE/$path/$tmdb?append_to_response=external_ids", timeoutSec = 7)
            }.getOrNull()
            if (tmdbDetail != null) {
                runCatching {
                    val obj = JSONObject(tmdbDetail)
                    val extImdb = obj.optJSONObject("external_ids")?.optString("imdb_id", "").orEmpty().trim()
                    val topImdb = obj.optString("imdb_id", "").trim()
                    imdb = extImdb.takeIf { it.startsWith("tt") } ?: topImdb.takeIf { it.startsWith("tt") }
                    val tOrig = obj.optString("original_title", "").ifBlank { obj.optString("original_name", "") }.trim()
                    if (tOrig.isNotBlank()) origTitle = tOrig
                    val rDate = obj.optString("release_date", "").ifBlank { obj.optString("first_air_date", "") }
                    YEAR_RE.find(rDate)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { relYear = it }
                }
            }
            if (imdb == null) {
                imdb = resolveImdbViaTmdb(tmdb, kind)
            }
        }

        if (tmdb == null && imdb != null) {
            tmdb = resolveTmdbViaImdb(imdb, kind)
            if (tmdb == null) {
                val meta = runCatching { fetchMeta(imdb, kind) }.getOrNull()?.first
                if (meta != null) {
                    tmdb = meta.tmdbId?.takeIf { it.isNotBlank() }
                    if (relYear == null) relYear = meta.seasonYear
                }
            }
        }

        if (imdb == null && tmdb == null && item.title.isNotBlank()) {
            val matches = runCatching { searchType(item.title, kind) }.getOrDefault(emptyList())
            val normTarget = item.title.lowercase().trim()
            val best = matches.firstOrNull { cand ->
                cand.title.lowercase().trim() == normTarget &&
                    (item.seasonYear == null || cand.seasonYear == null || cand.seasonYear == item.seasonYear)
            } ?: matches.firstOrNull { cand ->
                item.seasonYear != null && cand.seasonYear == item.seasonYear
            } ?: matches.firstOrNull()
            if (best != null) {
                imdb = extractImdbId(best)
                tmdb = extractTmdbId(best)
                if (tmdb == null && imdb != null) {
                    tmdb = resolveTmdbViaImdb(imdb, kind)
                }
            }
        }

        return ResolvedCinemaIds(
            imdbId = imdb,
            tmdbId = tmdb,
            originalTitle = origTitle,
            releaseYear = relYear
        )
    }

    private fun typeStr(kind: MediaKind): String =
        if (kind == MediaKind.Movie) "movie" else "series"

    private fun catalogId(cat: DiscoveryCategory): String = when (cat) {
        DiscoveryCategory.Latest -> "year"
        DiscoveryCategory.Trending -> "top"
        DiscoveryCategory.TopRated -> "imdbRating"
    }

    private fun parseScore(raw: Any?): Int? {
        val f = when (raw) {
            is Number -> raw.toDouble()
            is String -> raw.trim().toDoubleOrNull() ?: return null
            else -> return null
        }
        if (f <= 0.0) return null
        val scaled = if (f <= 10.0) f * 10.0 else f
        return scaled.toInt().coerceIn(1, 100)
    }

    fun parseCinemetaItem(m: JSONObject, defaultKind: MediaKind): AnimeSearchResult? {
        val imdbId = m.optString("imdb_id", "").ifBlank { m.optString("id", "") }.trim()
        if (!imdbId.startsWith("tt")) return null
        val kind = when (m.optString("type", "")) {
            "movie" -> MediaKind.Movie
            "series" -> MediaKind.Series
            else -> defaultKind
        }
        val title = m.optString("name", "").trim().ifBlank { imdbId }
        val tmdbId = m.opt("moviedb_id")?.let { raw ->
            when (raw) {
                is Number -> raw.toLong().takeIf { it > 0 }?.toString()
                is String -> raw.trim().takeIf { it.isNotBlank() && it != "null" }
                else -> null
            }
        }
        val poster = ExternalApis.safeAnilistImageUrl(
            m.optString("poster", "").takeIf { it != "null" && it.isNotBlank() }
        )
        val background = ExternalApis.safeAnilistImageUrl(
            m.optString("background", "").takeIf { it != "null" && it.isNotBlank() }
        )
        val yearStr = (if (m.isNull("year")) "" else m.optString("year", ""))
            .ifBlank { if (m.isNull("releaseInfo")) "" else m.optString("releaseInfo", "") }
        val seasonYear = YEAR_RE.find(yearStr)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val rawReleased = if (m.isNull("released")) "" else m.optString("released", "").trim()
        val releaseDate = rawReleased.takeIf { it.isNotBlank() && it != "null" }?.let { raw ->
            if (raw.length >= 10 && raw[4] == '-' && raw[7] == '-') raw.substring(0, 10) else raw
        }
        val rawStatus = if (m.isNull("status")) "" else m.optString("status", "").takeIf { it != "null" }?.trim().orEmpty()
        val score = parseScore(m.opt("imdbRating"))
        val genres = mutableListOf<String>()
        m.optJSONArray("genres")?.let { arr ->
            for (i in 0 until arr.length()) {
                val g = arr.optString(i, "").trim()
                if (g.isNotBlank()) genres.add(g)
            }
        }
        if (kind == MediaKind.Series) {
            val isAnimeGenre = genres.any { it.equals("Anime", ignoreCase = true) }
            val isAnimation = genres.any { it.equals("Animation", ignoreCase = true) }
            val country = m.optString("country", "").trim()
            val origCountry = m.optJSONArray("origin_country")?.toString().orEmpty()
            val origLang = m.optString("original_language", "").ifBlank { m.optString("language", "") }.trim()
            val isJapanese = country.contains("Japan", ignoreCase = true) ||
                country.equals("JP", ignoreCase = true) ||
                origCountry.contains("\"JP\"", ignoreCase = true) ||
                origLang.equals("ja", ignoreCase = true) ||
                origLang.contains("Japanese", ignoreCase = true)
            if (isAnimeGenre || (isAnimation && isJapanese)) return null
        }
        val description = m.optString("description", "").takeIf { it != "null" }?.trim().orEmpty()
        val canonical = cinemaCanonicalId(imdbId, kind)
        val format = if (kind == MediaKind.Movie) "MOVIE" else "SERIES"
        val mediaStatus = inferStatus(m, kind).ifBlank { rawStatus }

        return AnimeSearchResult(
            animeId = canonical,
            anilistId = canonical,
            miruroId = "",
            malId = "",
            title = title,
            englishTitle = title,
            romajiTitle = "",
            format = format,
            coverUrl = poster,
            mediumCoverUrl = poster,
            bannerUrl = background,
            averageScore = score,
            episodesCount = if (kind == MediaKind.Movie) 1 else null,
            seasonYear = seasonYear,
            genres = genres,
            description = description,
            mediaKind = kind,
            imdbId = imdbId,
            tmdbId = tmdbId,
            mediaStatus = mediaStatus,
            releaseDate = releaseDate
        )
    }

    fun inferStatus(m: JSONObject, kind: MediaKind): String {
        if (kind != MediaKind.Series) return ""
        val rawStatus = m.optString("status", "").takeIf { it != "null" }?.trim().orEmpty()
        SearchFilterEngine.normalizeStatus(rawStatus)?.let {
            return if (it == MediaStatusFilter.Ongoing) "RELEASING" else "FINISHED"
        }
        val rel = m.optString("releaseInfo", "").takeIf { it != "null" }.orEmpty()
            .ifBlank { m.optString("year", "").takeIf { it != "null" }.orEmpty() }
            .trim()
        if (rel.isEmpty()) return ""
        if (rel.endsWith("-") || rel.endsWith("–") || rel.endsWith("Present")) {
            return "RELEASING"
        }
        val years = YEAR_RE.findAll(rel).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
        if (years.size >= 2) return "FINISHED"
        if (years.size == 1 && years[0] < 2026) return "FINISHED"
        return ""
    }

    fun buildFilteredDiscoverUrl(kind: MediaKind, filters: SearchFilters, skip: Int): String {
        val primaryGenre = filters.genres.firstOrNull()?.let { GenreCatalog.cinemetaGenreFor(it) }
        val sort = filters.effectiveSort(hasQuery = false)
        val (catId, genreParam) = when {
            filters.year is YearFilter.Exact && primaryGenre == null -> "year" to filters.year.year.toString()
            sort == SearchSort.TopRated -> "imdbRating" to primaryGenre
            filters.year == YearFilter.Any && primaryGenre == null && sort == SearchSort.Newest -> "year" to null
            else -> "top" to primaryGenre
        }
        val params = mutableListOf<String>()
        if (!genreParam.isNullOrBlank()) {
            val enc = URLEncoder.encode(genreParam, "UTF-8").replace("+", "%20")
            params.add("genre=$enc")
        }
        if (skip > 0) {
            params.add("skip=$skip")
        }
        return if (params.isEmpty()) {
            "$CINEMETA_BASE/catalog/${typeStr(kind)}/$catId.json"
        } else {
            "$CINEMETA_BASE/catalog/${typeStr(kind)}/$catId/${params.joinToString("&")}.json"
        }
    }

    fun fetchFilteredDiscover(
        kind: MediaKind,
        filters: SearchFilters,
        startSkip: Int
    ): Triple<List<AnimeSearchResult>, Int, Boolean> {
        if (kind == MediaKind.Anime) return Triple(emptyList(), startSkip, false)
        if (kind == MediaKind.Movie && filters.status != MediaStatusFilter.Any) {
            return Triple(emptyList(), startSkip, false)
        }
        for (g in filters.genres) {
            if (GenreCatalog.cinemetaGenreFor(g) == null) {
                return Triple(emptyList(), startSkip, false)
            }
        }

        val collected = mutableListOf<AnimeSearchResult>()
        val seen = mutableSetOf<String>()
        var curSkip = startSkip
        var hasMore = false
        val sortPop = filters.effectiveSort(hasQuery = false) == SearchSort.MostPopular

        for (attempt in 0 until 3) {
            val url = buildFilteredDiscoverUrl(kind, filters, curSkip)
            val text = try {
                HttpClient.getText(url, timeoutSec = 12)
            } catch (e: Exception) {
                if (attempt == 0 && collected.isEmpty()) throw e
                hasMore = true
                break
            }
            val metas = runCatching { JSONObject(text).optJSONArray("metas") }.getOrNull() ?: break
            val rawLen = metas.length()
            curSkip += 50

            for (i in 0 until rawLen) {
                val obj = metas.optJSONObject(i) ?: continue
                var item = parseCinemetaItem(obj, kind) ?: continue
                if (sortPop) {
                    item = item.copy(popularity = 1_000_000 - (startSkip + i))
                }
                if (SearchFilterEngine.matches(item, filters) && seen.add(item.anilistId)) {
                    collected.add(item)
                }
            }
            hasMore = rawLen >= 20
            if (!hasMore || collected.size >= 20) break
        }

        val sorted = SearchFilterEngine.applyClientFiltersAndSort(collected, filters, hasQuery = false)
        return Triple(sorted, curSkip, hasMore)
    }

    fun fetchDiscoveryCategoryPage(
        kind: MediaKind,
        category: DiscoveryCategory,
        page: Int
    ): Pair<List<AnimeSearchResult>, Boolean> {
        val skip = ((page - 1).coerceAtLeast(0)) * 50
        val url = if (skip == 0) {
            "$CINEMETA_BASE/catalog/${typeStr(kind)}/${catalogId(category)}.json"
        } else {
            "$CINEMETA_BASE/catalog/${typeStr(kind)}/${catalogId(category)}/skip=$skip.json"
        }
        val text = HttpClient.getText(url, timeoutSec = 12) // throws on network failure
        val metas = JSONObject(text).optJSONArray("metas") ?: throw java.io.IOException("Cinemeta: missing metas")
        val out = mutableListOf<AnimeSearchResult>()
        val seen = mutableSetOf<String>()
        for (i in 0 until metas.length()) {
            val obj = metas.optJSONObject(i) ?: continue
            val item = parseCinemetaItem(obj, kind) ?: continue
            if (item.isUnreleased()) continue
            if (seen.add(item.anilistId)) out.add(item)
        }
        // hasMore comes from the RAW upstream page size, never from the released-only filtered size.
        return out to (metas.length() >= 20)
    }

    suspend fun fetchDiscoveryFeed(kind: MediaKind): DiscoveryFeed = coroutineScope {
        val dLatest = async { runCatching { fetchDiscoveryCategoryPage(kind, DiscoveryCategory.Latest, 1).first }.getOrDefault(emptyList()) }
        val dTrending = async { runCatching { fetchDiscoveryCategoryPage(kind, DiscoveryCategory.Trending, 1).first }.getOrDefault(emptyList()) }
        val dTop = async { runCatching { fetchDiscoveryCategoryPage(kind, DiscoveryCategory.TopRated, 1).first }.getOrDefault(emptyList()) }
        DiscoveryFeed(
            latest = dLatest.await(),
            trending = dTrending.await(),
            topRated = dTop.await()
        )
    }

    private fun searchType(query: String, kind: MediaKind): List<AnimeSearchResult> {
        val enc = URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20")
        val url = "$CINEMETA_BASE/catalog/${typeStr(kind)}/top/search=$enc.json"
        val text = runCatching { HttpClient.getText(url, timeoutSec = 12) }.getOrNull() ?: return emptyList()
        val metas = runCatching { JSONObject(text).optJSONArray("metas") }.getOrNull() ?: return emptyList()
        val out = mutableListOf<AnimeSearchResult>()
        for (i in 0 until metas.length()) {
            val obj = metas.optJSONObject(i) ?: continue
            val item = parseCinemetaItem(obj, kind) ?: continue
            if (!item.isUnreleased()) out.add(item)
        }
        return out
    }

    suspend fun search(query: String, filter: MediaFilter): List<AnimeSearchResult> = coroutineScope {
        val clean = query.trim()
        if (clean.isBlank()) return@coroutineScope emptyList()
        val wantMovie = filter == MediaFilter.All || filter == MediaFilter.Movie
        val wantSeries = filter == MediaFilter.All || filter == MediaFilter.Series
        val mDef: Deferred<List<AnimeSearchResult>>? =
            if (wantMovie) async { runCatching { searchType(clean, MediaKind.Movie) }.getOrDefault(emptyList()) } else null
        val sDef: Deferred<List<AnimeSearchResult>>? =
            if (wantSeries) async { runCatching { searchType(clean, MediaKind.Series) }.getOrDefault(emptyList()) } else null
        val mList = mDef?.await().orEmpty()
        val sList = sDef?.await().orEmpty()
        val out = mutableListOf<AnimeSearchResult>()
        val seen = mutableSetOf<String>()
        val maxLen = maxOf(mList.size, sList.size)
        for (i in 0 until maxLen) {
            mList.getOrNull(i)?.let { if (seen.add(it.anilistId)) out.add(it) }
            sList.getOrNull(i)?.let { if (seen.add(it.anilistId)) out.add(it) }
        }
        out
    }

    private fun resolveTmdbViaImdb(imdbId: String, kind: MediaKind): String? {
        val url = "$TMDB_PROXY_BASE/find/$imdbId?external_source=imdb_id"
        val text = runCatching { HttpClient.getText(url, timeoutSec = 8) }.getOrNull() ?: return null
        val key = if (kind == MediaKind.Movie) "movie_results" else "tv_results"
        val arr = runCatching { JSONObject(text).optJSONArray(key) }.getOrNull() ?: return null
        val first = arr.optJSONObject(0) ?: return null
        val id = first.optLong("id", 0L)
        return if (id > 0L) id.toString() else null
    }

    fun resolveImdbViaTmdb(tmdbId: String, kind: MediaKind = MediaKind.Movie): String? {
        val path = if (kind == MediaKind.Movie) "movie" else "tv"
        val url = "$TMDB_PROXY_BASE/$path/$tmdbId/external_ids"
        val text = runCatching { HttpClient.getText(url, timeoutSec = 8) }.getOrNull() ?: return null
        return runCatching { JSONObject(text).optString("imdb_id", "").trim() }.getOrNull()
            ?.takeIf { it.startsWith("tt") }
    }

    fun fetchMovieCollectionFranchise(item: AnimeSearchResult): FranchiseGraph {
        if (item.inferredMediaKind() != MediaKind.Movie) return FranchiseGraph()
        val imdb = extractImdbId(item)
        val tmdb = item.tmdbId?.trim()?.takeIf { it.isNotBlank() }
            ?: imdb?.let { resolveTmdbViaImdb(it, MediaKind.Movie) }
            ?: return FranchiseGraph()
        val movieText = runCatching {
            HttpClient.getText("$TMDB_PROXY_BASE/movie/$tmdb", timeoutSec = 8)
        }.getOrNull() ?: return FranchiseGraph()
        val colId = runCatching {
            JSONObject(movieText).optJSONObject("belongs_to_collection")?.optLong("id", 0L) ?: 0L
        }.getOrDefault(0L)
        if (colId <= 0L) return FranchiseGraph()
        val colText = runCatching {
            HttpClient.getText("$TMDB_PROXY_BASE/collection/$colId", timeoutSec = 8)
        }.getOrNull() ?: return FranchiseGraph()
        val parts = runCatching { JSONObject(colText).optJSONArray("parts") }.getOrNull()
            ?: return FranchiseGraph()

        val rawParts = mutableListOf<FranchiseEntry>()
        for (i in 0 until parts.length()) {
            val p = parts.optJSONObject(i) ?: continue
            val pid = p.optLong("id", 0L)
            if (pid <= 0L) continue
            val title = p.optString("title", "").ifBlank { p.optString("original_title", "") }.trim()
            if (title.isBlank()) continue
            val relDate = p.optString("release_date", "").take(10)
            val dateParts = relDate.split("-")
            val y = dateParts.getOrNull(0)?.toIntOrNull()
            val m = dateParts.getOrNull(1)?.toIntOrNull() ?: 99
            val d = dateParts.getOrNull(2)?.toIntOrNull() ?: 99
            val posterPath = p.optString("poster_path", "").takeIf { it.isNotBlank() && it != "null" }
            val coverUrl = posterPath?.let { ExternalApis.safeAnilistImageUrl("https://image.tmdb.org/t/p/w500$it") }
            val voteAvg = p.optDouble("vote_average", 0.0)
            val score = if (voteAvg > 0.0) (voteAvg * 10.0).toInt().coerceIn(1, 100) else null
            val isSelf = pid.toString() == tmdb
            val entryId = if (isSelf) item.anilistId else "mv_tmdb_$pid"
            rawParts += FranchiseEntry(
                anilistId = entryId,
                title = title,
                englishTitle = title,
                format = "MOVIE",
                seasonYear = y,
                startMonth = m,
                startDay = d,
                episodesCount = 1,
                coverUrl = coverUrl,
                averageScore = score,
                relationType = if (isSelf) "CURRENT" else "SEQUEL",
                mediaKind = MediaKind.Movie,
                imdbId = if (isSelf) imdb else null,
                tmdbId = pid.toString()
            )
        }
        val sorted = rawParts.sortedWith(
            compareBy<FranchiseEntry> { it.seasonYear == null }
                .thenBy { it.seasonYear ?: Int.MAX_VALUE }
                .thenBy { it.startMonth }
                .thenBy { it.startDay }
                .thenBy { it.anilistId }
        )
        if (sorted.size <= 1) return FranchiseGraph()
        val edges = mutableListOf<FranchiseEdge>()
        for (i in 0 until sorted.lastIndex) {
            edges += FranchiseEdge(
                fromId = sorted[i].anilistId,
                toId = sorted[i + 1].anilistId,
                relationType = "SEQUEL"
            )
        }
        return FranchiseGraph(entries = sorted, edges = edges)
    }

    fun fetchMeta(imdbId: String, kind: MediaKind): Pair<AnimeSearchResult, List<SeriesEpisodeMeta>>? {
        val url = "$CINEMETA_BASE/meta/${typeStr(kind)}/$imdbId.json"
        val text = runCatching { HttpClient.getText(url, timeoutSec = 12) }.getOrNull() ?: return null
        val meta = runCatching { JSONObject(text).optJSONObject("meta") }.getOrNull() ?: return null
        var item = parseCinemetaItem(meta, kind) ?: return null
        if (item.tmdbId.isNullOrBlank()) {
            val fallbackTmdb = resolveTmdbViaImdb(imdbId, item.inferredMediaKind())
            if (!fallbackTmdb.isNullOrBlank()) {
                item = item.copy(tmdbId = fallbackTmdb)
            }
        }
        val episodes = mutableListOf<SeriesEpisodeMeta>()
        if (item.isSeries()) {
            meta.optJSONArray("videos")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val v = arr.optJSONObject(i) ?: continue
                    val season = v.optInt("season", 0)
                    val ep = v.optInt("episode", v.optInt("number", 0))
                    if (season <= 0 || ep <= 0) continue
                    val token = formatSeasonEpisodeToken(season, ep)
                    val title = v.optString("name", "").ifBlank { v.optString("title", "") }
                        .trim().ifBlank { "Episode $ep" }
                    val overview = v.optString("overview", "").takeIf { it != "null" }?.trim().orEmpty()
                    val released = v.optString("released", "").take(10)
                    val thumb = ExternalApis.safeAnilistImageUrl(
                        v.optString("thumbnail", "").takeIf { it != "null" && it.isNotBlank() }
                    )
                    episodes.add(SeriesEpisodeMeta(season, ep, token, title, overview, released, thumb))
                }
            }
            episodes.sortWith(compareBy<SeriesEpisodeMeta> { it.season }.thenBy { it.episode })
            val dedup = episodes.distinctBy { it.token }
            if (dedup.isNotEmpty()) {
                item = item.copy(episodesCount = dedup.size)
            }
            return item to dedup
        }
        return item to emptyList()
    }

    fun parseM3u8SubtitleRef(playlist: String, playlistUrl: String): RawSubtitleRef {
        val uriRe = Regex("""URI="([^"]+)"""")
        val langRe = Regex("""LANGUAGE="([^"]+)"""")
        val nameRe = Regex("""NAME="([^"]+)"""")
        var arUrl: String? = null
        var enCleanUrl: String? = null
        var enCcUrl: String? = null
        for (raw in playlist.lines()) {
            val line = raw.trim()
            if (!line.startsWith("#EXT-X-MEDIA:") || !line.contains("TYPE=SUBTITLES")) continue
            if (line.contains("FORCED=YES")) continue
            val uri = uriRe.find(line)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() } ?: continue
            val lang = langRe.find(line)?.groupValues?.getOrNull(1)?.lowercase().orEmpty()
            val name = nameRe.find(line)?.groupValues?.getOrNull(1)?.lowercase().orEmpty()
            if (name.contains("forced") || lang.startsWith("forced-")) continue
            val abs = MiruroClient.resolveM3u8Url(playlistUrl, uri)
            if ((lang == "ar" || lang == "ara" || name.contains("arabic") || name.contains("العربية")) && arUrl == null) {
                arUrl = abs
            } else if (lang == "en" || lang == "eng" || name.contains("english")) {
                val isCc = name.contains("[cc]") || name.contains("(cc)") || name.contains("sdh") ||
                    name.contains("closed caption") || name.contains("hearing impaired")
                if (isCc) {
                    if (enCcUrl == null) enCcUrl = abs
                } else if (enCleanUrl == null) {
                    enCleanUrl = abs
                }
            }
        }
        val enUrl = enCleanUrl ?: enCcUrl
        return when {
            arUrl != null -> RawSubtitleRef.NativeArabic(arUrl)
            enUrl != null -> RawSubtitleRef.AutoTranslateEnglish(enUrl)
            else -> RawSubtitleRef.None
        }
    }

    private fun fetchVixSrcStreams(
        tmdbId: String,
        kind: MediaKind,
        season: Int?,
        episode: Int?
    ): List<StreamCandidate> {
        val (apiUrl, refPage) = if (kind == MediaKind.Movie) {
            "$VIXSRC_BASE/api/movie/$tmdbId" to "$VIXSRC_BASE/movie/$tmdbId"
        } else {
            val s = season ?: 1
            val e = episode ?: 1
            "$VIXSRC_BASE/api/tv/$tmdbId/$s/$e" to "$VIXSRC_BASE/tv/$tmdbId/$s/$e"
        }
        val apiText = runCatching { HttpClient.getText(apiUrl, mapOf("Referer" to refPage), 8) }.getOrNull()
            ?: return emptyList()
        val rawSrc = runCatching { JSONObject(apiText).optString("src", "") }.getOrNull()?.trim()?.takeIf { it.isNotBlank() }
            ?: return emptyList()
        val embedUrl = normalizeStreamUrl(VIXSRC_BASE, rawSrc)
        if (!embedUrl.startsWith("http")) return emptyList()

        val embedHtml = runCatching { HttpClient.getText(embedUrl, mapOf("Referer" to refPage), 8) }.getOrNull()
            ?: return emptyList()

        val basePlRaw = Regex("""url\s*:\s*['"]([^'"]+)['"]""").find(embedHtml)?.groupValues?.getOrNull(1) ?: return emptyList()
        val token = Regex("""['"]token['"]\s*:\s*['"]([^'"]+)['"]""").find(embedHtml)?.groupValues?.getOrNull(1) ?: return emptyList()
        val expires = Regex("""['"]expires['"]\s*:\s*['"]([^'"]+)['"]""").find(embedHtml)?.groupValues?.getOrNull(1) ?: return emptyList()
        val basePl = normalizeStreamUrl(embedUrl, basePlRaw)
        val sep = if (basePl.contains("?")) "&" else "?"
        val plUrl = "$basePl${sep}token=$token&expires=$expires&lang=en"
        val embedOrigin = extractOrigin(embedUrl).ifBlank { VIXSRC_BASE }

        val (finalUrl, m3u8) = runCatching {
            HttpClient.getTextWithFinalUrl(plUrl, mapOf("Referer" to embedUrl, "Origin" to embedOrigin), 8)
        }.getOrNull() ?: return emptyList()
        if (!m3u8.contains("#EXTM3U")) return emptyList()

        val subRef = parseM3u8SubtitleRef(m3u8, finalUrl)
        val (audioUrl, variants) = MiruroClient.parseM3u8(m3u8, finalUrl)
        val topHeight = variants.maxOfOrNull { (q, _) ->
            Regex("""(\d+)p""", RegexOption.IGNORE_CASE).find(q)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        } ?: 0
        val splitCandidates = variants.map { (quality, vurl) ->
            StreamCandidate(
                quality = quality,
                server = "VixSrc",
                videoUrl = vurl,
                audioUrl = audioUrl,
                referer = embedUrl,
                origin = embedOrigin,
                isHls = true,
                subtitle = subRef,
                userAgent = HttpClient.CHROME_UA
            )
        }
        val masterFallback = StreamCandidate(
            quality = if (topHeight > 0) "${topHeight}p HLS" else "Auto",
            server = "VixSrc HLS",
            videoUrl = finalUrl,
            audioUrl = "",
            referer = embedUrl,
            origin = embedOrigin,
            isHls = true,
            subtitle = subRef,
            userAgent = HttpClient.CHROME_UA
        )
        return (listOf(masterFallback) + splitCandidates).distinctBy { it.videoUrl }
    }

    private fun isAcceptableServerLang(rawLang: String): Boolean {
        val l = rawLang.trim().lowercase()
        return l.isBlank() || l == "english" || l == "en" || l == "eng" ||
            l == "multi" || l == "original" || l == "auto" || l == "default" || l == "sub"
    }

    private suspend fun fetchVidSrcBuzzStreams(
        embedId: String,
        imdbId: String?,
        kind: MediaKind,
        season: Int?,
        episode: Int?
    ): List<StreamCandidate> = coroutineScope {
        val embedUrl = if (kind == MediaKind.Movie) {
            "$VIDSRC_BUZZ_BASE/embed/movie/$embedId"
        } else {
            val s = season ?: 1
            val e = episode ?: 1
            "$VIDSRC_BUZZ_BASE/embed/tv/$embedId/$s/$e"
        }
        val html = runCatching {
            HttpClient.getText(embedUrl, mapOf("Referer" to "https://www.2embed.cc/"), 8)
        }.getOrNull() ?: return@coroutineScope emptyList()

        val q = extractJsonObjectAfter(html, "var Q =")
            ?: extractJsonObjectAfter(html, "var Q=")
            ?: return@coroutineScope emptyList()
        val token = q.optString("t", "").takeIf { it.isNotBlank() } ?: return@coroutineScope emptyList()
        val qId = q.optString("id", "").ifBlank { imdbId ?: embedId }
        val srvArr = q.optJSONObject("ssr")?.optJSONArray("servers") ?: return@coroutineScope emptyList()

        val servers = mutableListOf<Pair<String, String>>()
        for (i in 0 until srvArr.length()) {
            val srv = srvArr.optJSONObject(i) ?: continue
            val name = srv.optString("name", "").trim()
            val lang = srv.optString("lang", "").trim()
            if (!isAcceptableServerLang(lang)) continue
            val sref = srv.optString("ref", "").trim()
            if (name.isNotBlank() && sref.isNotBlank()) {
                servers.add(name to sref)
                if (servers.size >= 8) break
            }
        }
        if (servers.isEmpty()) return@coroutineScope emptyList()

        val tokEnc = URLEncoder.encode(token, "UTF-8")
        val qIdEnc = URLEncoder.encode(qId, "UTF-8")
        val sNum = season ?: 0
        val eNum = episode ?: 0
        val buzzType = q.optString("type", "").trim().ifBlank {
            if (kind == MediaKind.Movie) "movie" else "tv"
        }

        val subDef = async {
            val subsUrl = "$VIDSRC_BUZZ_BASE/pl/api.php?a=subs&type=$buzzType&id=$qIdEnc&s=$sNum&e=$eNum&t=$tokEnc"
            val stxt = runCatching { HttpClient.getText(subsUrl, mapOf("Referer" to embedUrl), 7) }.getOrNull()
                ?: return@async RawSubtitleRef.None
            val arr = runCatching { JSONObject(stxt).optJSONArray("subs") }.getOrNull() ?: return@async RawSubtitleRef.None
            var arUrl: String? = null
            var enCleanUrl: String? = null
            var enCcUrl: String? = null
            for (i in 0 until arr.length()) {
                val entry = arr.optJSONObject(i) ?: continue
                val label = entry.optString("label", "").lowercase()
                val lang = entry.optString("lang", "").lowercase()
                val cc = entry.optString("cc", "").lowercase()
                val directU = entry.optString("url", "").takeIf { it.isNotBlank() }?.let { u ->
                    normalizeStreamUrl(VIDSRC_BUZZ_BASE, u)
                }
                val sref = entry.optString("ref", "").takeIf { it.isNotBlank() }
                val resolved = directU ?: sref?.let {
                    "$VIDSRC_BUZZ_BASE/pl/api.php?a=sub&ref=${URLEncoder.encode(it, "UTF-8")}"
                } ?: continue
                if ((lang == "ar" || lang == "arabic" || label.contains("arabic") || cc == "ar" || cc == "sa") && arUrl == null) {
                    arUrl = resolved
                } else if (lang == "en" || lang == "english" || label.contains("english") || cc == "us" || cc == "gb") {
                    val isCc = label.contains("[cc]") || label.contains("(cc)") || label.contains("sdh") ||
                        label.contains("closed caption") || label.contains("hearing impaired")
                    if (isCc) {
                        if (enCcUrl == null) enCcUrl = resolved
                    } else if (enCleanUrl == null) {
                        enCleanUrl = resolved
                    }
                }
            }
            val enUrl = enCleanUrl ?: enCcUrl
            when {
                arUrl != null -> RawSubtitleRef.NativeArabic(arUrl)
                enUrl != null -> RawSubtitleRef.AutoTranslateEnglish(enUrl)
                else -> RawSubtitleRef.None
            }
        }

        val resolvedStreams = servers.map { (srvName, sref) ->
            async {
                val playUrl = "$VIDSRC_BUZZ_BASE/pl/api.php?a=play&ref=${URLEncoder.encode(sref, "UTF-8")}&t=$tokEnc"
                val ptxt = runCatching { HttpClient.getText(playUrl, mapOf("Referer" to embedUrl), 7) }.getOrNull()
                    ?: return@async null
                val rawU = runCatching { JSONObject(ptxt).optString("url", "") }.getOrNull()?.trim()?.takeIf { it.isNotBlank() }
                    ?: return@async null
                val fullU = normalizeStreamUrl(VIDSRC_BUZZ_BASE, rawU)
                if (!fullU.startsWith("http")) return@async null
                srvName to fullU
            }
        }.awaitAll().filterNotNull()

        val subRef = subDef.await()
        val out = mutableListOf<StreamCandidate>()
        for ((srvName, streamUrl) in resolvedStreams) {
            val lowerStreamUrl = streamUrl.lowercase()
            if (lowerStreamUrl.contains(".mp4") || lowerStreamUrl.contains(".mkv") || lowerStreamUrl.contains(".webm")) {
                val cand = StreamCandidate(
                    quality = "Auto",
                    server = srvName,
                    videoUrl = streamUrl,
                    audioUrl = "",
                    referer = embedUrl,
                    origin = VIDSRC_BUZZ_BASE,
                    isHls = false,
                    subtitle = subRef,
                    userAgent = HttpClient.CHROME_UA
                )
                when (probeStreamCandidateDetailed(cand, timeoutSec = 5)) {
                    StreamProbeResult.ValidProgressive -> out.add(cand)
                    StreamProbeResult.ValidHls -> out.add(cand.copy(isHls = true))
                    StreamProbeResult.Failed -> {}
                }
                continue
            }

            val fetched = runCatching {
                HttpClient.getTextWithFinalUrl(streamUrl, mapOf("Referer" to embedUrl, "Origin" to VIDSRC_BUZZ_BASE), 7)
            }.getOrNull() ?: continue
            val (finalUrl, body) = fetched
            if (body.contains("#EXTM3U")) {
                val (audioUrl, variants) = MiruroClient.parseM3u8(body, finalUrl)
                val m3u8Sub = parseM3u8SubtitleRef(body, finalUrl)
                val chosenSub = when {
                    m3u8Sub is RawSubtitleRef.NativeArabic -> m3u8Sub
                    subRef !is RawSubtitleRef.None -> subRef
                    else -> m3u8Sub
                }
                if (audioUrl.isNotBlank()) {
                    val topH = variants.maxOfOrNull { (q, _) ->
                        Regex("""(\d+)p""", RegexOption.IGNORE_CASE).find(q)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    } ?: 0
                    out.add(
                        StreamCandidate(
                            quality = if (topH > 0) "${topH}p HLS" else "Auto",
                            server = "$srvName HLS",
                            videoUrl = finalUrl,
                            audioUrl = "",
                            referer = embedUrl,
                            origin = VIDSRC_BUZZ_BASE,
                            isHls = true,
                            subtitle = chosenSub,
                            userAgent = HttpClient.CHROME_UA
                        )
                    )
                }
                for ((quality, vurl) in variants) {
                    out.add(
                        StreamCandidate(
                            quality = quality,
                            server = srvName,
                            videoUrl = vurl,
                            audioUrl = audioUrl,
                            referer = embedUrl,
                            origin = VIDSRC_BUZZ_BASE,
                            isHls = true,
                            subtitle = chosenSub,
                            userAgent = HttpClient.CHROME_UA
                        )
                    )
                }
            } else {
                val extracted = extractDirectMediaFromHtml(body, finalUrl)
                for ((mediaUrl, isHls) in extracted) {
                    val pageOrigin = extractOrigin(finalUrl).ifBlank { VIDSRC_BUZZ_BASE }
                    if (isHls) {
                        val subFetch = runCatching {
                            HttpClient.getTextWithFinalUrl(mediaUrl, mapOf("Referer" to finalUrl, "Origin" to pageOrigin), 6)
                        }.getOrNull()
                        if (subFetch != null && subFetch.second.contains("#EXTM3U")) {
                            val (audioUrl, variants) = MiruroClient.parseM3u8(subFetch.second, subFetch.first)
                            val m3u8Sub = parseM3u8SubtitleRef(subFetch.second, subFetch.first)
                            val chosenSub = when {
                                m3u8Sub is RawSubtitleRef.NativeArabic -> m3u8Sub
                                subRef !is RawSubtitleRef.None -> subRef
                                else -> m3u8Sub
                            }
                            if (audioUrl.isNotBlank()) {
                                val topH = variants.maxOfOrNull { (q, _) ->
                                    Regex("""(\d+)p""", RegexOption.IGNORE_CASE).find(q)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                                } ?: 0
                                out.add(
                                    StreamCandidate(
                                        quality = if (topH > 0) "${topH}p HLS" else "Auto",
                                        server = "$srvName HLS",
                                        videoUrl = subFetch.first,
                                        audioUrl = "",
                                        referer = finalUrl,
                                        origin = pageOrigin,
                                        isHls = true,
                                        subtitle = chosenSub,
                                        userAgent = HttpClient.CHROME_UA
                                    )
                                )
                            }
                            for ((quality, vurl) in variants) {
                                out.add(
                                    StreamCandidate(
                                        quality = quality,
                                        server = srvName,
                                        videoUrl = vurl,
                                        audioUrl = audioUrl,
                                        referer = finalUrl,
                                        origin = pageOrigin,
                                        isHls = true,
                                        subtitle = chosenSub,
                                        userAgent = HttpClient.CHROME_UA
                                    )
                                )
                            }
                        }
                    } else {
                        val cand = StreamCandidate(
                            quality = "Auto",
                            server = srvName,
                            videoUrl = mediaUrl,
                            audioUrl = "",
                            referer = finalUrl,
                            origin = pageOrigin,
                            isHls = false,
                            subtitle = subRef,
                            userAgent = HttpClient.CHROME_UA
                        )
                        when (probeStreamCandidateDetailed(cand, timeoutSec = 5)) {
                            StreamProbeResult.ValidProgressive -> out.add(cand)
                            StreamProbeResult.ValidHls -> out.add(cand.copy(isHls = true))
                            StreamProbeResult.Failed -> {}
                        }
                    }
                }
            }
        }
        out
    }

    private fun fetchVidSrcSuStreams(
        tmdbId: String,
        kind: MediaKind,
        season: Int?,
        episode: Int?
    ): List<StreamCandidate> {
        val embedUrl = if (kind == MediaKind.Movie) {
            "$VIDSRC_SU_BASE/embed/movie/$tmdbId"
        } else {
            val s = season ?: 1
            val e = episode ?: 1
            "$VIDSRC_SU_BASE/embed/tv/$tmdbId/$s/$e"
        }
        val (finalEmbed, html) = runCatching {
            HttpClient.getTextWithFinalUrl(embedUrl, mapOf("Referer" to VIDSRC_SU_BASE), 7)
        }.getOrNull() ?: return emptyList()
        val embedOrigin = extractOrigin(finalEmbed).ifBlank { VIDSRC_SU_BASE }
        val out = mutableListOf<StreamCandidate>()
        val serverUrlRe = Regex("""(?:label|name)\s*:\s*["']([^"']+)["'][^}]{0,200}?url\s*:\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        val rawTargets = linkedMapOf<String, String>()
        for (m in serverUrlRe.findAll(html)) {
            val srv = m.groupValues[1].trim().ifBlank { "VidSrc.su" }
            val u = normalizeStreamUrl(finalEmbed, m.groupValues[2].replace("\\/", "/"))
            if (u.startsWith("http")) rawTargets.putIfAbsent(u, srv)
        }
        for ((u, isHls) in extractDirectMediaFromHtml(html, finalEmbed)) {
            if (isHls) rawTargets.putIfAbsent(u, "VidSrc.su")
        }
        for ((plUrl, srvName) in rawTargets.entries.take(6)) {
            val fetched = runCatching {
                HttpClient.getTextWithFinalUrl(plUrl, mapOf("Referer" to finalEmbed, "Origin" to embedOrigin), 6)
            }.getOrNull() ?: continue
            val (finalPl, body) = fetched
            if (!body.contains("#EXTM3U")) continue
            val subRef = parseM3u8SubtitleRef(body, finalPl)
            val (audioUrl, variants) = MiruroClient.parseM3u8(body, finalPl)
            for ((quality, vurl) in variants) {
                out.add(
                    StreamCandidate(
                        quality = quality,
                        server = srvName,
                        videoUrl = vurl,
                        audioUrl = audioUrl,
                        referer = finalEmbed,
                        origin = embedOrigin,
                        isHls = true,
                        subtitle = subRef,
                        userAgent = HttpClient.CHROME_UA
                    )
                )
            }
        }
        return out
    }

    private fun fetchVidSrcXyzStreams(
        imdbId: String?,
        tmdbId: String?,
        kind: MediaKind,
        season: Int?,
        episode: Int?
    ): List<StreamCandidate> {
        val lookupId = imdbId ?: tmdbId ?: return emptyList()
        val embedUrl = if (kind == MediaKind.Movie) {
            "$VIDSRC_XYZ_BASE/embed/movie/$lookupId"
        } else {
            val s = season ?: 1
            val e = episode ?: 1
            "$VIDSRC_XYZ_BASE/embed/tv/$lookupId/$s-$e"
        }
        val (page1Url, html1) = runCatching {
            HttpClient.getTextWithFinalUrl(embedUrl, mapOf("Referer" to VIDSRC_XYZ_BASE), 7)
        }.getOrNull() ?: return emptyList()

        val out = mutableListOf<StreamCandidate>()
        fun collectFromPage(html: String, pageUrl: String, refererUrl: String, srvLabel: String) {
            val pageOrigin = extractOrigin(refererUrl).ifBlank { VIDSRC_XYZ_BASE }
            for ((mediaUrl, isHls) in extractDirectMediaFromHtml(html, pageUrl)) {
                if (isHls) {
                    val plFetch = runCatching {
                        HttpClient.getTextWithFinalUrl(mediaUrl, mapOf("Referer" to pageUrl, "Origin" to pageOrigin), 6)
                    }.getOrNull() ?: continue
                    if (!plFetch.second.contains("#EXTM3U")) continue
                    val subRef = parseM3u8SubtitleRef(plFetch.second, plFetch.first)
                    val (audioUrl, variants) = MiruroClient.parseM3u8(plFetch.second, plFetch.first)
                    for ((quality, vurl) in variants) {
                        out.add(
                            StreamCandidate(
                                quality = quality,
                                server = srvLabel,
                                videoUrl = vurl,
                                audioUrl = audioUrl,
                                referer = pageUrl,
                                origin = pageOrigin,
                                isHls = true,
                                subtitle = subRef,
                                userAgent = HttpClient.CHROME_UA
                            )
                        )
                    }
                } else {
                    val cand = StreamCandidate(
                        quality = "Auto",
                        server = srvLabel,
                        videoUrl = mediaUrl,
                        audioUrl = "",
                        referer = pageUrl,
                        origin = pageOrigin,
                        isHls = false,
                        userAgent = HttpClient.CHROME_UA
                    )
                    if (probeStreamCandidate(cand, timeoutSec = 5)) {
                        out.add(cand)
                    }
                }
            }
        }

        collectFromPage(html1, page1Url, embedUrl, "VidSrc.xyz")
        if (out.isNotEmpty()) return out

        val iframeRe = Regex("""<iframe[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        val iframeUrls = iframeRe.findAll(html1)
            .map { normalizeStreamUrl(page1Url, it.groupValues[1]) }
            .filter { it.startsWith("http") }
            .distinct()
            .take(3)
            .toList()
        for (ifUrl in iframeUrls) {
            val (page2Url, html2) = runCatching {
                HttpClient.getTextWithFinalUrl(ifUrl, mapOf("Referer" to page1Url), 6)
            }.getOrNull() ?: continue
            collectFromPage(html2, page2Url, page1Url, "VidSrc.xyz")
            if (out.isNotEmpty()) break
            val nestedUrl = iframeRe.find(html2)?.groupValues?.getOrNull(1)
                ?.let { normalizeStreamUrl(page2Url, it) }
                ?.takeIf { it.startsWith("http") }
            if (nestedUrl != null) {
                val (page3Url, html3) = runCatching {
                    HttpClient.getTextWithFinalUrl(nestedUrl, mapOf("Referer" to page2Url), 6)
                }.getOrNull() ?: continue
                collectFromPage(html3, page3Url, page2Url, "VidSrc.xyz")
                if (out.isNotEmpty()) break
            }
        }
        return out
    }

    suspend fun fetchStreams(item: AnimeSearchResult, epNo: String): List<StreamCandidate> = coroutineScope {
        val kind = item.inferredMediaKind()
        val ids = resolveCinemaIds(item)
        val imdb = ids.imdbId
        val tmdb = ids.tmdbId
        val (season, episode) = if (kind == MediaKind.Series) {
            parseSeasonEpisodeToken(epNo)
                ?: epNo.trim().toIntOrNull()?.let { 1 to it }
                ?: (1 to 1)
        } else {
            null to null
        }
        val primaryBuzzId = imdb ?: tmdb ?: return@coroutineScope emptyList()
        val altBuzzId = if (imdb != null && tmdb != null && imdb != tmdb) tmdb else null

        val vixDef = tmdb?.let { tid ->
            async { runCatching { fetchVixSrcStreams(tid, kind, season, episode) }.getOrDefault(emptyList()) }
        }
        val buzzDef = async {
            val primary = runCatching {
                fetchVidSrcBuzzStreams(primaryBuzzId, imdb, kind, season, episode)
            }.getOrDefault(emptyList())
            if (primary.isNotEmpty() || altBuzzId == null) {
                primary
            } else {
                runCatching {
                    fetchVidSrcBuzzStreams(altBuzzId, imdb, kind, season, episode)
                }.getOrDefault(emptyList())
            }
        }
        val combined = (
            vixDef?.await().orEmpty() +
                buzzDef.await()
            ).sortedWith(
            compareByDescending<StreamCandidate> { it.qualityRank() }
                .thenByDescending { scoreForUrl(it.videoUrl) }
                .thenByDescending { it.audioUrl.isBlank() }
                .thenByDescending { it.subtitle is RawSubtitleRef.NativeArabic }
        )
        val seen = mutableSetOf<String>()
        combined.filter { seen.add(it.videoUrl) }
    }
}
