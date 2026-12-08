package com.anigui.app.data

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONObject
import java.net.URLEncoder

object CinemaClient {
    private const val CINEMETA_BASE = "https://v3-cinemeta.strem.io"
    private const val VIXSRC_BASE = "https://vixsrc.to"
    private const val VIDSRC_BUZZ_BASE = "https://vidsrc.buzz"
    private const val TMDB_PROXY_BASE = "https://themoviedb.vidsrc.su/api/tmdb"

    private val SE_RE = Regex("""(?i)S(\d{1,3})\s*E(\d{1,4})|(\d{1,3})x(\d{1,4})""")
    private val YEAR_RE = Regex("""\b(19\d{2}|20\d{2})\b""")

    fun formatSeasonEpisodeToken(season: Int, episode: Int): String =
        "S%02dE%02d".format(season, episode)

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
        item.imdbId?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
        val al = item.anilistId
        val rest = al.removePrefix("mv_").removePrefix("tv_")
        return if (rest != al && rest.startsWith("tt")) rest else null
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
        val yearStr = m.optString("year", "").ifBlank { m.optString("releaseInfo", "") }
        val seasonYear = YEAR_RE.find(yearStr)?.groupValues?.getOrNull(1)?.toIntOrNull()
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
        val mediaStatus = inferStatus(m, kind)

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
            mediaStatus = mediaStatus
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
            val text = runCatching { HttpClient.getText(url, timeoutSec = 12) }.getOrNull() ?: break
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
        val text = runCatching { HttpClient.getText(url, timeoutSec = 12) }.getOrNull()
            ?: return emptyList<AnimeSearchResult>() to false
        val metas = runCatching { JSONObject(text).optJSONArray("metas") }.getOrNull()
            ?: return emptyList<AnimeSearchResult>() to false
        val out = mutableListOf<AnimeSearchResult>()
        val seen = mutableSetOf<String>()
        for (i in 0 until metas.length()) {
            val obj = metas.optJSONObject(i) ?: continue
            val item = parseCinemetaItem(obj, kind) ?: continue
            if (seen.add(item.anilistId)) out.add(item)
        }
        return out to (out.size >= 20)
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
            parseCinemetaItem(obj, kind)?.let { out.add(it) }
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

    private fun parseM3u8SubtitleRef(playlist: String, playlistUrl: String): RawSubtitleRef {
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
        val apiText = runCatching { HttpClient.getText(apiUrl, mapOf("Referer" to refPage), 10) }.getOrNull()
            ?: return emptyList()
        val rawSrc = runCatching { JSONObject(apiText).optString("src", "") }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: return emptyList()
        val embedUrl = if (rawSrc.startsWith("http")) rawSrc else "$VIXSRC_BASE$rawSrc"

        val embedHtml = runCatching { HttpClient.getText(embedUrl, mapOf("Referer" to refPage), 10) }.getOrNull()
            ?: return emptyList()

        val basePl = Regex("""url:\s*'([^']+)'""").find(embedHtml)?.groupValues?.getOrNull(1) ?: return emptyList()
        val token = Regex("""'token':\s*'([^']+)'""").find(embedHtml)?.groupValues?.getOrNull(1) ?: return emptyList()
        val expires = Regex("""'expires':\s*'([^']+)'""").find(embedHtml)?.groupValues?.getOrNull(1) ?: return emptyList()
        val sep = if (basePl.contains("?")) "&" else "?"
        val plUrl = "$basePl${sep}token=$token&expires=$expires&lang=en"

        val m3u8 = runCatching {
            HttpClient.getText(plUrl, mapOf("Referer" to embedUrl, "Origin" to VIXSRC_BASE), 10)
        }.getOrNull() ?: return emptyList()

        val subRef = parseM3u8SubtitleRef(m3u8, plUrl)
        val (audioUrl, variants) = MiruroClient.parseM3u8(m3u8, plUrl)
        return variants.map { (quality, vurl) ->
            StreamCandidate(
                quality = quality,
                server = "VixSrc",
                videoUrl = vurl,
                audioUrl = audioUrl,
                referer = embedUrl,
                origin = VIXSRC_BASE,
                isHls = true,
                subtitle = subRef
            )
        }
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
            HttpClient.getText(embedUrl, mapOf("Referer" to "https://www.2embed.cc/"), 10)
        }.getOrNull() ?: return@coroutineScope emptyList()

        val marker = "var Q = "
        val idx = html.indexOf(marker)
        if (idx < 0) return@coroutineScope emptyList()
        val rest = html.substring(idx + marker.length)
        val end = rest.indexOf(";\n").takeIf { it >= 0 }
            ?: rest.indexOf(";\r\n").takeIf { it >= 0 }
            ?: rest.indexOf(';')
        if (end < 0) return@coroutineScope emptyList()
        val q = runCatching { JSONObject(rest.substring(0, end).trim()) }.getOrNull() ?: return@coroutineScope emptyList()
        val token = q.optString("t", "").takeIf { it.isNotBlank() } ?: return@coroutineScope emptyList()
        val qId = q.optString("id", "").ifBlank { imdbId ?: embedId }
        val srvArr = q.optJSONObject("ssr")?.optJSONArray("servers") ?: return@coroutineScope emptyList()

        val servers = mutableListOf<Pair<String, String>>()
        for (i in 0 until srvArr.length()) {
            val srv = srvArr.optJSONObject(i) ?: continue
            val name = srv.optString("name", "").trim()
            val lang = srv.optString("lang", "").trim()
            if (lang.isNotBlank() && !lang.equals("english", ignoreCase = true)) continue
            val sref = srv.optString("ref", "").trim()
            if (name.isNotBlank() && sref.isNotBlank()) {
                servers.add(name to sref)
                if (servers.size >= 4) break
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
            val stxt = runCatching { HttpClient.getText(subsUrl, mapOf("Referer" to embedUrl), 8) }.getOrNull()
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
                    when {
                        u.startsWith("http") -> u
                        u.startsWith("/") -> "$VIDSRC_BUZZ_BASE$u"
                        else -> "$VIDSRC_BUZZ_BASE/$u"
                    }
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
                val rawU = runCatching { JSONObject(ptxt).optString("url", "") }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: return@async null
                val fullU = if (rawU.startsWith("http")) rawU else "$VIDSRC_BUZZ_BASE$rawU"
                srvName to fullU
            }
        }.awaitAll().filterNotNull()

        val subRef = subDef.await()
        val out = mutableListOf<StreamCandidate>()
        for ((srvName, streamUrl) in resolvedStreams) {
            val m3u8 = runCatching {
                HttpClient.getText(streamUrl, mapOf("Referer" to embedUrl, "Origin" to VIDSRC_BUZZ_BASE), 7)
            }.getOrNull()
            if (m3u8 != null && m3u8.contains("#EXTM3U")) {
                val (audioUrl, variants) = MiruroClient.parseM3u8(m3u8, streamUrl)
                val m3u8Sub = parseM3u8SubtitleRef(m3u8, streamUrl)
                val chosenSub = when {
                    m3u8Sub is RawSubtitleRef.NativeArabic -> m3u8Sub
                    subRef !is RawSubtitleRef.None -> subRef
                    else -> m3u8Sub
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
                            subtitle = chosenSub
                        )
                    )
                }
            } else {
                out.add(
                    StreamCandidate(
                        quality = "Auto",
                        server = srvName,
                        videoUrl = streamUrl,
                        audioUrl = "",
                        referer = embedUrl,
                        origin = VIDSRC_BUZZ_BASE,
                        isHls = true,
                        subtitle = subRef
                    )
                )
            }
        }
        out
    }

    suspend fun fetchStreams(item: AnimeSearchResult, epNo: String): List<StreamCandidate> = coroutineScope {
        val kind = item.inferredMediaKind()
        val imdb = extractImdbId(item)
        var tmdb = item.tmdbId?.takeIf { it.isNotBlank() }
        if (tmdb == null && imdb != null) {
            tmdb = fetchMeta(imdb, kind)?.first?.tmdbId
        }
        val (season, episode) = if (kind == MediaKind.Series) {
            parseSeasonEpisodeToken(epNo)
                ?: epNo.trim().toIntOrNull()?.let { 1 to it }
                ?: (1 to 1)
        } else {
            null to null
        }
        val buzzId = tmdb ?: imdb ?: return@coroutineScope emptyList()

        val vixDef = tmdb?.let { tid -> async { runCatching { fetchVixSrcStreams(tid, kind, season, episode) }.getOrDefault(emptyList()) } }
        val buzzDef = async { runCatching { fetchVidSrcBuzzStreams(buzzId, imdb, kind, season, episode) }.getOrDefault(emptyList()) }

        val combined = (vixDef?.await().orEmpty() + buzzDef.await())
            .sortedWith(
                compareByDescending<StreamCandidate> { it.qualityRank() }
                    .thenByDescending { it.subtitle is RawSubtitleRef.NativeArabic }
            )
        val seen = mutableSetOf<String>()
        combined.filter { seen.add(it.videoUrl) }
    }
}
