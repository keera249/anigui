package com.anigui.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.util.Calendar
import java.util.TimeZone

object ExternalApis {
    private const val ANILIST_URL = "https://graphql.anilist.co"
    private const val ANISKIP_URL = "https://api.aniskip.com"
    private const val ANIMESCHEDULE_URL = "https://animeschedule.net"

    fun safeAnilistImageUrl(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return try {
            val uri = URI(url)
            val host = uri.host?.lowercase() ?: return null
            if (uri.scheme.equals("https", ignoreCase = true) &&
                (host == "anilist.co" || host.endsWith(".anilist.co") ||
                    host == "images.metahub.space" || host == "live.metahub.space" ||
                    host == "images.strem.io" || host == "image.tmdb.org" ||
                    host == "m.media-amazon.com")
            ) url else null
        } catch (_: Exception) {
            null
        }
    }

    fun stripHtmlDescription(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw
            .replace(Regex("""<\s*br\s*/?>""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""</?\s*p[^>]*>""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""<[^>]+>"""), "")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    private fun postAnilistOrThrow(query: String, variables: JSONObject, timeoutSec: Long = 12): JSONObject {
        val body = JSONObject().put("query", query).put("variables", variables).toString()
        val (code, resp) = HttpClient.postJson(ANILIST_URL, body, timeoutSec = timeoutSec)
        if (code != 200) {
            throw java.io.IOException("AniList HTTP $code")
        }
        return JSONObject(resp).optJSONObject("data")
            ?: throw java.io.IOException("AniList: missing data")
    }

    private fun postAnilist(query: String, variables: JSONObject, timeoutSec: Long = 12): JSONObject? =
        runCatching { postAnilistOrThrow(query, variables, timeoutSec) }.getOrNull()

    private fun parseAnilistMedia(m: JSONObject): AnimeSearchResult {
        val id = m.optInt("id", 0).toString()
        val titleObj = m.optJSONObject("title")
        val eng = titleObj?.optString("english")?.takeIf { it != "null" }.orEmpty()
        val rom = titleObj?.optString("romaji")?.takeIf { it != "null" }.orEmpty()
        val display = eng.ifBlank { rom.ifBlank { "Anime #$id" } }
        val coverObj = m.optJSONObject("coverImage")
        val med = safeAnilistImageUrl(coverObj?.optString("medium")?.takeIf { it != "null" && it.isNotBlank() })
        val large = safeAnilistImageUrl(coverObj?.optString("large")?.takeIf { it != "null" && it.isNotBlank() })
        val xLarge = safeAnilistImageUrl(coverObj?.optString("extraLarge")?.takeIf { it != "null" && it.isNotBlank() })
        val cover = xLarge ?: large ?: med
        val mediumThumb = large ?: xLarge ?: med
        val banner = safeAnilistImageUrl(m.optString("bannerImage").takeIf { it != "null" && it.isNotBlank() })
        val genres = mutableListOf<String>()
        m.optJSONArray("genres")?.let { arr ->
            for (i in 0 until arr.length()) {
                val g = arr.optString(i, "")
                if (g.isNotBlank()) genres.add(g)
            }
        }
        val sdObj = if (m.isNull("startDate")) null else m.optJSONObject("startDate")
        val sdYear = sdObj?.takeIf { !it.isNull("year") }?.optInt("year", 0)?.takeIf { it in 1900..2100 }
        val sdMonth = sdObj?.takeIf { !it.isNull("month") }?.optInt("month", 0)?.takeIf { it in 1..12 }
        val sdDay = sdObj?.takeIf { !it.isNull("day") }?.optInt("day", 0)?.takeIf { it in 1..31 }
        val releaseDateStr = when {
            sdYear != null && sdMonth != null && sdDay != null -> "%04d-%02d-%02d".format(sdYear, sdMonth, sdDay)
            sdYear != null && sdMonth != null -> "%04d-%02d".format(sdYear, sdMonth)
            sdYear != null -> "%04d".format(sdYear)
            else -> null
        }
        val parsedSeasonYear = if (m.isNull("seasonYear")) sdYear else m.optInt("seasonYear").takeIf { it > 0 } ?: sdYear
        val malIdStr = if (m.isNull("idMal")) "" else m.optInt("idMal", 0).takeIf { it > 0 }?.toString().orEmpty()
        return AnimeSearchResult(
            animeId = "$id::",
            anilistId = id,
            malId = malIdStr,
            title = display,
            englishTitle = eng,
            romajiTitle = rom,
            format = m.optString("format", "").takeIf { it != "null" }.orEmpty(),
            coverUrl = cover,
            mediumCoverUrl = mediumThumb,
            bannerUrl = banner,
            averageScore = if (m.isNull("averageScore")) null else m.optInt("averageScore"),
            episodesCount = if (m.isNull("episodes")) null else m.optInt("episodes"),
            seasonYear = parsedSeasonYear,
            genres = genres,
            description = stripHtmlDescription(m.optString("description", "")),
            mediaStatus = m.optString("status", "").takeIf { it != "null" }.orEmpty(),
            popularity = if (m.isNull("popularity")) null else m.optInt("popularity"),
            releaseDate = releaseDateStr
        )
    }

    fun fetchAnilistMetadataBatch(anilistIds: List<String>): Map<String, AnimeSearchResult> {
        val ids = anilistIds.mapNotNull { it.removePrefix("al:").trim().toIntOrNull() }.distinct()
        if (ids.isEmpty()) return emptyMap()
        val query = """
            query (${'$'}ids: [Int]) {
              Page(page: 1, perPage: 50) {
                media(id_in: ${'$'}ids, type: ANIME) {
                  id
                  idMal
                  title { english romaji }
                  coverImage { large medium extraLarge }
                  bannerImage
                  averageScore
                  format
                  episodes
                  seasonYear
                  startDate { year month day }
                  genres
                  status
                  popularity
                  description(asHtml: false)
                }
              }
            }
        """.trimIndent()

        val out = mutableMapOf<String, AnimeSearchResult>()
        for (chunk in ids.chunked(50)) {
            val vars = JSONObject().put("ids", JSONArray(chunk))
            val data = runCatching { postAnilist(query, vars, 12) }.getOrNull() ?: continue
            val media = data.optJSONObject("Page")?.optJSONArray("media") ?: continue
            for (i in 0 until media.length()) {
                val m = media.optJSONObject(i) ?: continue
                val parsed = parseAnilistMedia(m)
                out[parsed.anilistId] = parsed
            }
        }
        return out
    }

    fun fetchDiscoveryFeed(): DiscoveryFeed {
        val fields = """
            id
            idMal
            title { english romaji }
            coverImage { extraLarge large medium }
            bannerImage
            averageScore
            format
            episodes
            seasonYear
            startDate { year month day }
            genres
            status
            popularity
            description(asHtml: false)
        """.trimIndent()
        val query = """
            query {
              latest: Page(page: 1, perPage: 16) {
                media(type: ANIME, isAdult: false, status: RELEASING, sort: [UPDATED_AT_DESC, POPULARITY_DESC]) { $fields }
              }
              trending: Page(page: 1, perPage: 16) {
                media(type: ANIME, isAdult: false, status_not: NOT_YET_RELEASED, sort: [TRENDING_DESC, POPULARITY_DESC]) { $fields }
              }
              topRated: Page(page: 1, perPage: 16) {
                media(type: ANIME, isAdult: false, status_not: NOT_YET_RELEASED, sort: [SCORE_DESC, POPULARITY_DESC]) { $fields }
              }
            }
        """.trimIndent()
        val data = postAnilist(query, JSONObject(), 15) ?: return DiscoveryFeed()
        fun readList(key: String): List<AnimeSearchResult> {
            val arr = data.optJSONObject(key)?.optJSONArray("media") ?: return emptyList()
            return (0 until arr.length())
                .mapNotNull { arr.optJSONObject(it)?.let { m -> parseAnilistMedia(m) } }
                .filterNot { it.isUnreleased() }
        }
        return DiscoveryFeed(
            latest = readList("latest"),
            trending = readList("trending"),
            topRated = readList("topRated")
        )
    }

    fun fetchDiscoveryCategoryPage(
        category: DiscoveryCategory,
        page: Int,
        perPage: Int = 50
    ): Pair<List<AnimeSearchResult>, Boolean> {
        val clamped = perPage.coerceIn(1, 50)
        val filter = when (category) {
            DiscoveryCategory.Latest -> "status: RELEASING, sort: [UPDATED_AT_DESC, POPULARITY_DESC]"
            DiscoveryCategory.Trending -> "status_not: NOT_YET_RELEASED, sort: [TRENDING_DESC, POPULARITY_DESC]"
            DiscoveryCategory.TopRated -> "status_not: NOT_YET_RELEASED, sort: [SCORE_DESC, POPULARITY_DESC]"
        }
        val query = """
            query (${'$'}page: Int, ${'$'}perPage: Int) {
              Page(page: ${'$'}page, perPage: ${'$'}perPage) {
                pageInfo { hasNextPage }
                media(type: ANIME, isAdult: false, $filter) {
                  id
                  idMal
                  title { english romaji }
                  coverImage { extraLarge large medium }
                  bannerImage
                  averageScore
                  format
                  episodes
                  seasonYear
                  startDate { year month day }
                  genres
                  status
                  popularity
                  description(asHtml: false)
                }
              }
            }
        """.trimIndent()
        val vars = JSONObject().put("page", page).put("perPage", clamped)
        val data = postAnilistOrThrow(query, vars, 15)
        val pageObj = data.optJSONObject("Page") ?: throw java.io.IOException("AniList: missing Page")
        val hasNext = pageObj.optJSONObject("pageInfo")?.optBoolean("hasNextPage", false) ?: false
        val arr = pageObj.optJSONArray("media") ?: JSONArray()
        val items = (0 until arr.length())
            .mapNotNull { arr.optJSONObject(it)?.let { m -> parseAnilistMedia(m) } }
            .filterNot { it.isUnreleased() }
        return items to hasNext
    }

    fun fetchFilteredDiscover(
        filters: SearchFilters,
        page: Int,
        perPage: Int = 50
    ): Pair<List<AnimeSearchResult>, Boolean> {
        val anilistGenres = mutableListOf<String>()
        for (key in filters.genres) {
            if (key == "animation") continue
            val mapped = GenreCatalog.anilistGenreFor(key) ?: return emptyList<AnimeSearchResult>() to false
            if (mapped !in anilistGenres) anilistGenres.add(mapped)
        }

        val varDecls = mutableListOf(
            "${'$'}page: Int",
            "${'$'}perPage: Int",
            "${'$'}sort: [MediaSort]"
        )
        val mediaArgs = mutableListOf(
            "type: ANIME",
            "isAdult: false",
            "sort: ${'$'}sort"
        )
        val vars = JSONObject()
            .put("page", page.coerceAtLeast(1))
            .put("perPage", perPage.coerceIn(1, 50))
        val sortArr = when (filters.effectiveSort(hasQuery = false)) {
            SearchSort.TopRated -> listOf("SCORE_DESC", "POPULARITY_DESC")
            SearchSort.Newest -> listOf("START_DATE_DESC", "POPULARITY_DESC")
            SearchSort.MostPopular, SearchSort.Relevance -> listOf("POPULARITY_DESC")
        }
        vars.put("sort", JSONArray(sortArr))

        if (anilistGenres.isNotEmpty()) {
            varDecls.add("${'$'}genres: [String]")
            mediaArgs.add("genre_in: ${'$'}genres")
            vars.put("genres", JSONArray(anilistGenres))
        }

        if (filters.supportsStatus()) {
            when (filters.status) {
                MediaStatusFilter.Ongoing -> {
                    varDecls.add("${'$'}status: MediaStatus")
                    mediaArgs.add("status: ${'$'}status")
                    vars.put("status", "RELEASING")
                }
                MediaStatusFilter.Completed -> {
                    varDecls.add("${'$'}status: MediaStatus")
                    mediaArgs.add("status: ${'$'}status")
                    vars.put("status", "FINISHED")
                }
                MediaStatusFilter.Any -> {
                    mediaArgs.add("status_not: NOT_YET_RELEASED")
                }
            }
        } else {
            mediaArgs.add("status_not: NOT_YET_RELEASED")
        }

        filters.minRating.anilistGreater?.let { gt ->
            varDecls.add("${'$'}minScore: Int")
            mediaArgs.add("averageScore_greater: ${'$'}minScore")
            vars.put("minScore", gt)
        }

        if (filters.supportsAnimeFormat()) {
            when (filters.animeFormat) {
                AnimeFormatFilter.Tv -> {
                    varDecls.add("${'$'}formats: [MediaFormat]")
                    mediaArgs.add("format_in: ${'$'}formats")
                    vars.put("formats", JSONArray(listOf("TV", "TV_SHORT")))
                }
                AnimeFormatFilter.Ova -> {
                    varDecls.add("${'$'}formats: [MediaFormat]")
                    mediaArgs.add("format_in: ${'$'}formats")
                    vars.put("formats", JSONArray(listOf("OVA")))
                }
                AnimeFormatFilter.Ona -> {
                    varDecls.add("${'$'}formats: [MediaFormat]")
                    mediaArgs.add("format_in: ${'$'}formats")
                    vars.put("formats", JSONArray(listOf("ONA")))
                }
                AnimeFormatFilter.Special -> {
                    varDecls.add("${'$'}formats: [MediaFormat]")
                    mediaArgs.add("format_in: ${'$'}formats")
                    vars.put("formats", JSONArray(listOf("SPECIAL")))
                }
                AnimeFormatFilter.ExcludeOva -> {
                    varDecls.add("${'$'}excludeFormats: [MediaFormat]")
                    mediaArgs.add("format_not_in: ${'$'}excludeFormats")
                    vars.put("excludeFormats", JSONArray(listOf("OVA", "ONA", "SPECIAL", "MUSIC")))
                }
                AnimeFormatFilter.Any -> Unit
            }
        }

        when (val yf = filters.year) {
            YearFilter.Any -> Unit
            is YearFilter.Exact -> {
                varDecls.add("${'$'}startGreater: FuzzyDateInt")
                varDecls.add("${'$'}startLesser: FuzzyDateInt")
                mediaArgs.add("startDate_greater: ${'$'}startGreater")
                mediaArgs.add("startDate_lesser: ${'$'}startLesser")
                vars.put("startGreater", yf.year * 10000)
                vars.put("startLesser", (yf.year + 1) * 10000)
            }
            is YearFilter.Range -> {
                val lo = minOf(yf.start, yf.end)
                val hi = maxOf(yf.start, yf.end)
                varDecls.add("${'$'}startGreater: FuzzyDateInt")
                varDecls.add("${'$'}startLesser: FuzzyDateInt")
                mediaArgs.add("startDate_greater: ${'$'}startGreater")
                mediaArgs.add("startDate_lesser: ${'$'}startLesser")
                vars.put("startGreater", lo * 10000)
                vars.put("startLesser", (hi + 1) * 10000)
            }
            is YearFilter.Before -> {
                varDecls.add("${'$'}startLesser: FuzzyDateInt")
                mediaArgs.add("startDate_lesser: ${'$'}startLesser")
                vars.put("startLesser", yf.cutoff * 10000)
            }
        }

        val query = """
            query (${varDecls.joinToString(", ")}) {
              Page(page: ${'$'}page, perPage: ${'$'}perPage) {
                pageInfo { hasNextPage }
                media(${mediaArgs.joinToString(", ")}) {
                  id
                  idMal
                  title { english romaji }
                  coverImage { extraLarge large medium }
                  bannerImage
                  averageScore
                  format
                  episodes
                  seasonYear
                  startDate { year month day }
                  genres
                  status
                  popularity
                  description(asHtml: false)
                }
              }
            }
        """.trimIndent()

        val data = postAnilistOrThrow(query, vars, 15)
        val pageObj = data.optJSONObject("Page") ?: throw java.io.IOException("AniList: missing Page")
        val hasNext = pageObj.optJSONObject("pageInfo")?.optBoolean("hasNextPage", false) ?: false
        val arr = pageObj.optJSONArray("media") ?: JSONArray()
        val items = (0 until arr.length())
            .mapNotNull { arr.optJSONObject(it)?.let { m -> parseAnilistMedia(m) } }
            .filterNot { it.isUnreleased() }
        return items to hasNext
    }

    fun fetchMalIdForAnilist(anilistId: String): String? {
        val numeric = anilistId.removePrefix("al:").trim().toIntOrNull()?.takeIf { it > 0 } ?: return null
        val query = """
            query (${'$'}id: Int) {
              Media(id: ${'$'}id, type: ANIME) {
                idMal
              }
            }
        """.trimIndent()
        val data = runCatching { postAnilist(query, JSONObject().put("id", numeric), 8) }.getOrNull() ?: return null
        val mal = data.optJSONObject("Media")?.takeIf { !it.isNull("idMal") }?.optInt("idMal", 0) ?: 0
        return mal.takeIf { it > 0 }?.toString()
    }

    fun fetchFranchiseGraph(rootAnilistId: String): FranchiseGraph {
        val rootId = rootAnilistId.removePrefix("al:").trim().toIntOrNull() ?: return FranchiseGraph()
        val allowedRels = setOf("PREQUEL", "SEQUEL", "PARENT", "SIDE_STORY", "SUMMARY", "SPIN_OFF", "ALTERNATIVE", "COMPILATION")
        val traverseRels = setOf("PREQUEL", "SEQUEL", "PARENT")

        val collected = linkedMapOf<Int, FranchiseEntry>()
        val graphEdges = mutableListOf<FranchiseEdge>()
        val edgeDedup = hashSetOf<Triple<Int, Int, String>>()
        val visited = hashSetOf<Int>()
        var frontier = listOf(rootId)

        val query = """
            query (${'$'}ids: [Int]) {
              Page(page: 1, perPage: 25) {
                media(id_in: ${'$'}ids, type: ANIME) {
                  id
                  idMal
                  title { english romaji }
                  format
                  seasonYear
                  startDate { year month day }
                  episodes
                  averageScore
                  coverImage { extraLarge large }
                  relations {
                    edges {
                      relationType
                      node {
                        id
                        idMal
                        type
                        title { english romaji }
                        format
                        seasonYear
                        startDate { year month day }
                        episodes
                        averageScore
                        coverImage { extraLarge large }
                      }
                    }
                  }
                }
              }
            }
        """.trimIndent()

        fun toEntry(node: JSONObject, rel: String): FranchiseEntry {
            val id = node.optInt("id", 0)
            val mal = node.optInt("idMal", 0).takeIf { it > 0 }?.toString().orEmpty()
            val t = node.optJSONObject("title")
            val eng = t?.optString("english")?.takeIf { it != "null" }.orEmpty()
            val rom = t?.optString("romaji")?.takeIf { it != "null" }.orEmpty()
            val sd = node.optJSONObject("startDate")
            val y = sd?.takeIf { !it.isNull("year") }?.optInt("year")
                ?: if (node.isNull("seasonYear")) null else node.optInt("seasonYear")
            val mo = sd?.takeIf { !it.isNull("month") }?.optInt("month") ?: 99
            val d = sd?.takeIf { !it.isNull("day") }?.optInt("day") ?: 99
            return FranchiseEntry(
                anilistId = id.toString(),
                title = eng.ifBlank { rom.ifBlank { "Anime #$id" } },
                englishTitle = eng,
                romajiTitle = rom,
                format = node.optString("format", "").takeIf { it != "null" }.orEmpty(),
                seasonYear = y,
                startMonth = mo,
                startDay = d,
                episodesCount = if (node.isNull("episodes")) null else node.optInt("episodes"),
                coverUrl = safeAnilistImageUrl(
                    node.optJSONObject("coverImage")?.let { ci ->
                        ci.optString("extraLarge").takeIf { it != "null" && it.isNotBlank() }
                            ?: ci.optString("large").takeIf { it != "null" && it.isNotBlank() }
                    }
                ),
                averageScore = if (node.isNull("averageScore")) null else node.optInt("averageScore"),
                relationType = rel,
                malId = mal
            )
        }

        for (hop in 0 until 6) {
            val batchIds = frontier.filter { visited.add(it) }.take(25)
            if (batchIds.isEmpty() || collected.size >= 60) break
            val data = runCatching { postAnilist(query, JSONObject().put("ids", JSONArray(batchIds)), 12) }.getOrNull() ?: break
            val mediaArr = data.optJSONObject("Page")?.optJSONArray("media") ?: break
            val nextFrontier = mutableListOf<Int>()
            for (i in 0 until mediaArr.length()) {
                val m = mediaArr.optJSONObject(i) ?: continue
                val mid = m.optInt("id", 0)
                if (mid > 0 && !collected.containsKey(mid)) {
                    collected[mid] = toEntry(m, if (mid == rootId) "ROOT" else "")
                }
                val edges = m.optJSONObject("relations")?.optJSONArray("edges") ?: continue
                for (j in 0 until edges.length()) {
                    val e = edges.optJSONObject(j) ?: continue
                    val relType = e.optString("relationType", "")
                    if (relType !in allowedRels) continue
                    val node = e.optJSONObject("node") ?: continue
                    if (node.optString("type", "") != "ANIME") continue
                    val nid = node.optInt("id", 0)
                    if (nid <= 0) continue
                    if (!collected.containsKey(nid) && collected.size < 60) {
                        collected[nid] = toEntry(node, relType)
                    }
                    if (mid > 0 && edgeDedup.add(Triple(mid, nid, relType))) {
                        graphEdges.add(FranchiseEdge(mid.toString(), nid.toString(), relType))
                    }
                    if (relType in traverseRels && nid !in visited) {
                        nextFrontier.add(nid)
                    }
                }
            }
            frontier = nextFrontier.distinct()
        }

        fun formatRank(fmt: String): Int = when (fmt.uppercase()) {
            "TV" -> 0
            "TV_SHORT" -> 1
            "MOVIE" -> 2
            "OVA" -> 3
            "ONA" -> 4
            "SPECIAL" -> 5
            else -> 6
        }

        val sorted = collected.values.sortedWith(
            compareBy<FranchiseEntry> { it.seasonYear == null }
                .thenBy { it.seasonYear ?: Int.MAX_VALUE }
                .thenBy { it.startMonth }
                .thenBy { it.startDay }
                .thenBy { formatRank(it.format) }
                .thenBy { it.anilistId.toIntOrNull() ?: Int.MAX_VALUE }
        )
        return FranchiseGraph(entries = sorted, edges = graphEdges)
    }

    fun fetchFranchise(rootAnilistId: String): List<FranchiseEntry> =
        fetchFranchiseGraph(rootAnilistId).entries

    /**
     * Fetches the most recent aired episode timestamps for [seedAnilistIds] and automatically
     * follows AniList `SEQUEL` relations (including chained sequels) via batched BFS.
     * Explicitly skips any IDs present in [droppedIds].
     */
    fun fetchLatestAiringWithSequels(
        seedAnilistIds: List<String>,
        droppedIds: Set<String>,
        nowUnix: Long
    ): Map<String, Long> {
        val seeds = seedAnilistIds
            .mapNotNull { it.removePrefix("al:").trim().takeIf { s -> s !in droppedIds }?.toIntOrNull() }
            .filter { it > 0 }
            .distinct()
        if (seeds.isEmpty()) return emptyMap()

        val query = """
            query (${'$'}ids: [Int]) {
              Page(page: 1, perPage: 25) {
                media(id_in: ${'$'}ids, type: ANIME) {
                  id
                  status
                  isAdult
                  endDate { year month day }
                  airingSchedule(notYetAired: false, page: 1, perPage: 50) {
                    pageInfo { lastPage }
                    nodes { episode airingAt }
                  }
                  relations {
                    edges {
                      relationType
                      node {
                        id
                        type
                        isAdult
                      }
                    }
                  }
                }
              }
            }
        """.trimIndent()
        val lastPageQuery = """
            query (${'$'}id: Int, ${'$'}page: Int) {
              Media(id: ${'$'}id, type: ANIME) {
                airingSchedule(notYetAired: false, page: ${'$'}page, perPage: 50) {
                  nodes { episode airingAt }
                }
              }
            }
        """.trimIndent()

        val out = linkedMapOf<String, Long>()
        val visited = hashSetOf<Int>()
        var frontier = seeds

        for (hop in 0 until 6) {
            val batchAll = frontier.filter { it.toString() !in droppedIds && visited.add(it) }
            if (batchAll.isEmpty() || visited.size > 300) break
            val nextFrontier = mutableListOf<Int>()

            for (chunk in batchAll.chunked(25)) {
                val data = runCatching { postAnilist(query, JSONObject().put("ids", JSONArray(chunk)), 12) }.getOrNull()
                    ?: continue
                val arr = data.optJSONObject("Page")?.optJSONArray("media") ?: continue
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    val id = m.optInt("id", 0)
                    val idStr = id.toString()
                    if (id <= 0 || idStr in droppedIds) continue

                    if (!m.optBoolean("isAdult", false)) {
                        val sched = m.optJSONObject("airingSchedule")
                        val lastPage = sched?.optJSONObject("pageInfo")?.optInt("lastPage", 1) ?: 1
                        var nodes = sched?.optJSONArray("nodes")
                        if (lastPage > 1) {
                            val lp = runCatching {
                                postAnilist(lastPageQuery, JSONObject().put("id", id).put("page", lastPage), 10)
                            }.getOrNull()
                            lp?.optJSONObject("Media")?.optJSONObject("airingSchedule")?.optJSONArray("nodes")?.let { nodes = it }
                        }
                        var latestAt = 0L
                        if (nodes != null) {
                            for (j in 0 until nodes!!.length()) {
                                val at = nodes!!.optJSONObject(j)?.optLong("airingAt", 0L) ?: 0L
                                if (at in 1..nowUnix && at > latestAt) latestAt = at
                            }
                        }
                        if (latestAt == 0L) {
                            val status = m.optString("status", "")
                            if (status == "FINISHED" || status == "CANCELLED") {
                                val ed = m.optJSONObject("endDate")
                                val y = ed?.takeIf { !it.isNull("year") }?.optInt("year")
                                if (y != null && y > 1970) {
                                    val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
                                    cal.set(
                                        y,
                                        ((ed.takeIf { !it.isNull("month") }?.optInt("month") ?: 12) - 1).coerceIn(0, 11),
                                        (ed.takeIf { !it.isNull("day") }?.optInt("day") ?: 28).coerceIn(1, 31),
                                        23, 59, 59
                                    )
                                    val fallbackTs = cal.timeInMillis / 1000L
                                    if (fallbackTs in 1..nowUnix) latestAt = fallbackTs
                                }
                            }
                        }
                        if (latestAt > 0L) out[idStr] = latestAt
                    }

                    val edges = m.optJSONObject("relations")?.optJSONArray("edges") ?: continue
                    for (j in 0 until edges.length()) {
                        val e = edges.optJSONObject(j) ?: continue
                        if (e.optString("relationType", "") != "SEQUEL") continue
                        val node = e.optJSONObject("node") ?: continue
                        if (node.optString("type", "") != "ANIME" || node.optBoolean("isAdult", false)) continue
                        val nid = node.optInt("id", 0)
                        if (nid > 0 && nid.toString() !in droppedIds && nid !in visited) {
                            nextFrontier.add(nid)
                        }
                    }
                }
            }
            frontier = nextFrontier.distinct()
            if (frontier.isEmpty()) break
        }
        return out
    }

    fun fetchAniSkipSegments(malId: String, epNo: String): List<SkipSegment> {
        val cleanMal = malId.trim()
        if (cleanMal.isBlank() || cleanMal == "0") return emptyList()
        val epInt = epNo.substringBefore('.').trim().ifBlank { "1" }
        val url = "$ANISKIP_URL/v2/skip-times/$cleanMal/$epInt?types=op&types=ed&types=mixed-op&types=mixed-ed&types=recap&episodeLength=0"
        return try {
            val txt = HttpClient.getText(url, timeoutSec = 6)
            val obj = JSONObject(txt)
            if (!obj.optBoolean("found", false)) return emptyList()
            val results = obj.optJSONArray("results") ?: return emptyList()
            val out = mutableListOf<SkipSegment>()
            for (i in 0 until results.length()) {
                val r = results.optJSONObject(i) ?: continue
                val type = r.optString("skipType", "").lowercase()
                val kind = when (type) {
                    "op", "mixed-op" -> "op"
                    "ed", "mixed-ed" -> "ed"
                    "recap" -> "recap"
                    else -> continue
                }
                val interval = r.optJSONObject("interval") ?: continue
                val start = interval.optDouble("startTime", 0.0)
                val end = interval.optDouble("endTime", 0.0)
                if (end > start) out.add(SkipSegment(kind, start, end))
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun fetchAnimeSchedule(query: String): List<ScheduleEntry> {
        val q = URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20")
        val txt = HttpClient.getText("$ANIMESCHEDULE_URL/api/v3/anime?q=$q", timeoutSec = 12)
        val arr = JSONObject(txt).optJSONArray("anime") ?: return emptyList()
        val out = mutableListOf<ScheduleEntry>()
        val subEpRe = Regex("""release-time-type-subs[^>]*>[^<]*?(\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
        val dubEpRe = Regex("""release-time-type-dub[^>]*>[^<]*?(\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
        val subTimeRe = Regex("""class="countdown-time"[^>]*datetime="([^"]+)"""")
        val dubTimeRe = Regex("""class="countdown-time countdown-time-dub"[^>]*datetime="([^"]+)"""")

        for (i in 0 until minOf(arr.length(), 8)) {
            val a = arr.optJSONObject(i) ?: continue
            val title = a.optString("title", "")
            val romaji = a.optString("romaji", "")
            val status = a.optString("status", "")
            val route = a.optString("route", "")
            var nextSubEp = ""
            var nextSubTime = ""
            var nextDubEp = ""
            var nextDubTime = ""
            if (!status.equals("Finished", ignoreCase = true) && route.isNotBlank()) {
                runCatching {
                    val page = HttpClient.getText("$ANIMESCHEDULE_URL/anime/$route", timeoutSec = 10)
                    nextSubEp = subEpRe.find(page)?.groupValues?.get(1).orEmpty()
                    nextSubTime = subTimeRe.find(page)?.groupValues?.get(1).orEmpty()
                    nextDubEp = dubEpRe.find(page)?.groupValues?.get(1).orEmpty()
                    nextDubTime = dubTimeRe.find(page)?.groupValues?.get(1).orEmpty()
                }
            }
            out.add(ScheduleEntry(title, romaji, status, route, nextSubEp, nextSubTime, nextDubEp, nextDubTime))
        }
        return out
    }
}
