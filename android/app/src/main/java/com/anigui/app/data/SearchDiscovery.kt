package com.anigui.app.data

import java.util.Calendar
import java.util.TimeZone

data class GenreDef(
    val key: String,
    val labelAr: String,
    val labelEn: String,
    val anilistGenre: String?,
    val cinemetaGenre: String?,
    val tmdbIds: List<Int> = emptyList(),
    val aliases: List<String> = emptyList()
)

object GenreCatalog {
    val ALL: List<GenreDef> = listOf(
        // Shared across Anime & Movies/Series
        GenreDef("action", "أكشن", "Action", "Action", "Action", listOf(28, 10759), listOf("action & adventure", "اكشن", "حركة")),
        GenreDef("adventure", "مغامرة", "Adventure", "Adventure", "Adventure", listOf(12, 10759), listOf("مغامرات")),
        GenreDef("comedy", "كوميديا", "Comedy", "Comedy", "Comedy", listOf(35), listOf("كوميدي")),
        GenreDef("drama", "دراما", "Drama", "Drama", "Drama", listOf(18)),
        GenreDef("fantasy", "فانتازيا", "Fantasy", "Fantasy", "Fantasy", listOf(14, 10765), listOf("خيال", "فانتسي")),
        GenreDef("scifi", "خيال علمي", "Sci-Fi", "Sci-Fi", "Sci-Fi", listOf(878, 10765), listOf("science fiction", "sci fi", "sci-fi & fantasy", "scifi")),
        GenreDef("romance", "رومانسي", "Romance", "Romance", "Romance", listOf(10749), listOf("رومانسية", "حب")),
        GenreDef("mystery", "غموض", "Mystery", "Mystery", "Mystery", listOf(9648)),
        GenreDef("thriller", "إثارة", "Thriller", "Thriller", "Thriller", listOf(53), listOf("اثارة", "تشويق")),
        GenreDef("horror", "رعب", "Horror", "Horror", "Horror", listOf(27)),
        GenreDef("sports", "رياضة", "Sports", "Sports", "Sport", emptyList(), listOf("sport", "رياضي")),
        GenreDef("music", "موسيقى", "Music", "Music", "Music", listOf(10402), listOf("musical", "موسيقي")),
        // Anime-specific
        GenreDef("supernatural", "خارق للطبيعة", "Supernatural", "Supernatural", null, emptyList(), listOf("قوى خارقة")),
        GenreDef("psychological", "نفسي", "Psychological", "Psychological", null),
        GenreDef("slice_of_life", "شريحة من الحياة", "Slice of Life", "Slice of Life", null, emptyList(), listOf("slice-of-life", "حياة يومية")),
        GenreDef("mecha", "ميكا", "Mecha", "Mecha", null, emptyList(), listOf("آلات")),
        GenreDef("mahou_shoujo", "فتيات سحريات", "Mahou Shoujo", "Mahou Shoujo", null, emptyList(), listOf("magical girl", "mahou-shoujo")),
        GenreDef("ecchi", "إيتشي", "Ecchi", "Ecchi", null, emptyList(), listOf("ايتشي")),
        // Cinema-specific
        GenreDef("crime", "جريمة", "Crime", null, "Crime", listOf(80)),
        GenreDef("animation", "رسوم متحركة", "Animation", null, "Animation", listOf(16), listOf("انيميشن", "أنيميشن", "كرتون")),
        GenreDef("family", "عائلي", "Family", null, "Family", listOf(10751)),
        GenreDef("history", "تاريخي", "History", null, "History", listOf(36), listOf("historical")),
        GenreDef("war", "حرب", "War", null, "War", listOf(10752, 10768), listOf("war & politics", "حربي")),
        GenreDef("documentary", "وثائقي", "Documentary", null, "Documentary", listOf(99)),
        GenreDef("biography", "سيرة ذاتية", "Biography", null, "Biography"),
        GenreDef("western", "غربي", "Western", null, "Western", listOf(37))
    )

    fun normalizeKey(raw: String): String {
        val trimmed = raw.trim().trimStart('#').trim()
        if (trimmed.isEmpty()) return ""
        trimmed.toIntOrNull()?.let { id ->
            ALL.firstOrNull { id in it.tmdbIds }?.let { return it.key }
        }
        val low = trimmed.lowercase()
        val compact = low.replace('_', ' ').replace('-', ' ').trim().replace(Regex("""\s+"""), " ")
        for (def in ALL) {
            if (def.key == low || def.key.replace('_', ' ') == compact) return def.key
            if (def.labelEn.equals(low, ignoreCase = true) ||
                def.labelEn.lowercase() == compact ||
                def.labelAr == trimmed
            ) {
                return def.key
            }
            if (def.anilistGenre != null &&
                (def.anilistGenre.equals(low, ignoreCase = true) || def.anilistGenre.lowercase() == compact)
            ) {
                return def.key
            }
            if (def.cinemetaGenre != null &&
                (def.cinemetaGenre.equals(low, ignoreCase = true) || def.cinemetaGenre.lowercase() == compact)
            ) {
                return def.key
            }
            if (def.aliases.any { it == low || it == compact || it == trimmed }) {
                return def.key
            }
        }
        return compact.replace(' ', '_')
    }

    fun findDef(keyOrRaw: String): GenreDef? {
        val norm = normalizeKey(keyOrRaw)
        return ALL.firstOrNull { it.key == norm }
    }

    fun displayLabel(keyOrRaw: String, isArabic: Boolean): String {
        val def = findDef(keyOrRaw) ?: return keyOrRaw.trim()
        return if (isArabic) def.labelAr else def.labelEn
    }

    fun genresFor(filter: MediaFilter): List<GenreDef> = when (filter) {
        MediaFilter.All -> ALL
        MediaFilter.Anime -> ALL.filter { it.anilistGenre != null }
        MediaFilter.Movie, MediaFilter.Series -> ALL.filter { it.cinemetaGenre != null }
    }

    fun anilistGenreFor(key: String): String? = findDef(key)?.anilistGenre

    fun cinemetaGenreFor(key: String): String? = findDef(key)?.cinemetaGenre
}

enum class SearchSort {
    MostPopular,
    TopRated,
    Newest,
    Relevance
}

sealed interface YearFilter {
    data object Any : YearFilter
    data class Exact(val year: Int) : YearFilter
    data class Range(val start: Int, val end: Int) : YearFilter
    data class Before(val cutoff: Int) : YearFilter

    fun matches(year: Int?): Boolean = when (this) {
        Any -> true
        is Exact -> year == this.year
        is Range -> year != null && year in start..end
        is Before -> year != null && year < cutoff
    }

    fun displayToken(isArabic: Boolean): String? = when (this) {
        Any -> null
        is Exact -> year.toString()
        is Range -> "$start–$end"
        is Before -> if (isArabic) "قبل $cutoff" else "Before $cutoff"
    }
}

enum class MediaStatusFilter {
    Any,
    Ongoing,
    Completed
}

enum class MinRatingFilter(val threshold100: Int?, val anilistGreater: Int?, val chipLabel: String) {
    Any(null, null, "All"),
    SevenPlus(70, 69, "+7"),
    EightPlus(80, 79, "+8")
}

enum class AnimeFormatFilter {
    Any,
    Tv,
    Ova,
    Ona,
    Special,
    ExcludeOva
}

fun normalizeAnimeFormat(raw: String?): String {
    val clean = raw?.trim()?.uppercase()?.replace('-', '_')?.replace(Regex("""\s+"""), "_").orEmpty()
    return when (clean) {
        "TV", "TV_SHORT" -> "TV"
        "OVA" -> "OVA"
        "ONA" -> "ONA"
        "SPECIAL", "TV_SPECIAL", "SPECIALS" -> "SPECIAL"
        "MOVIE" -> "MOVIE"
        "MUSIC" -> "MUSIC"
        "RECAP" -> "RECAP"
        else -> clean
    }
}

data class SearchFilters(
    val mediaType: MediaFilter = MediaFilter.All,
    val genres: List<String> = emptyList(),
    val sort: SearchSort = SearchSort.MostPopular,
    val year: YearFilter = YearFilter.Any,
    val status: MediaStatusFilter = MediaStatusFilter.Any,
    val minRating: MinRatingFilter = MinRatingFilter.Any,
    val animeFormat: AnimeFormatFilter = AnimeFormatFilter.Any
) {
    fun supportsStatus(): Boolean =
        mediaType == MediaFilter.Anime || mediaType == MediaFilter.Series

    fun supportsAnimeFormat(): Boolean =
        mediaType == MediaFilter.All || mediaType == MediaFilter.Anime

    fun withMediaType(nextType: MediaFilter): SearchFilters {
        val keepStatus = nextType == MediaFilter.Anime || nextType == MediaFilter.Series
        val keepFormat = nextType == MediaFilter.All || nextType == MediaFilter.Anime
        return copy(
            mediaType = nextType,
            status = if (keepStatus) status else MediaStatusFilter.Any,
            animeFormat = if (keepFormat) animeFormat else AnimeFormatFilter.Any
        )
    }

    fun toggleGenre(rawOrKey: String): SearchFilters {
        val norm = GenreCatalog.normalizeKey(rawOrKey)
        if (norm.isBlank()) return this
        val next = if (norm in genres) genres - norm else genres + norm
        return copy(genres = next)
    }

    fun removeGenre(rawOrKey: String): SearchFilters {
        val norm = GenreCatalog.normalizeKey(rawOrKey)
        return copy(genres = genres.filterNot { it == norm || it == rawOrKey })
    }

    fun activeFilterCount(): Int {
        var count = genres.size
        if (year != YearFilter.Any) count++
        if (supportsStatus() && status != MediaStatusFilter.Any) count++
        if (minRating != MinRatingFilter.Any) count++
        if (supportsAnimeFormat() && animeFormat != AnimeFormatFilter.Any) count++
        return count
    }

    fun hasNarrowingFilters(): Boolean = activeFilterCount() > 0

    fun hasActiveDiscoverMode(): Boolean =
        hasNarrowingFilters() || sort != SearchSort.MostPopular

    fun effectiveSort(hasQuery: Boolean): SearchSort =
        if (!hasQuery && sort == SearchSort.Relevance) SearchSort.MostPopular else sort

    fun clearNarrowingFilters(hasQuery: Boolean): SearchFilters = copy(
        genres = emptyList(),
        year = YearFilter.Any,
        status = MediaStatusFilter.Any,
        minRating = MinRatingFilter.Any,
        animeFormat = AnimeFormatFilter.Any,
        sort = if (hasQuery) SearchSort.Relevance else SearchSort.MostPopular
    )

    fun resetAll(hasQuery: Boolean): SearchFilters = SearchFilters(
        mediaType = MediaFilter.All,
        sort = if (hasQuery) SearchSort.Relevance else SearchSort.MostPopular
    )

    companion object {
        fun forGenre(kind: MediaKind, rawGenre: String): SearchFilters {
            val norm = GenreCatalog.normalizeKey(rawGenre)
            val mf = when (kind) {
                MediaKind.Anime -> MediaFilter.Anime
                MediaKind.Movie -> MediaFilter.Movie
                MediaKind.Series -> MediaFilter.Series
            }
            return SearchFilters(
                mediaType = mf,
                genres = if (norm.isBlank()) emptyList() else listOf(norm),
                sort = SearchSort.MostPopular
            )
        }
    }
}

data class DiscoverCursor(
    val animePage: Int = 0,
    val movieSkip: Int = 0,
    val seriesSkip: Int = 0
)

private val UNRELEASED_STATUSES = setOf(
    "NOT_YET_RELEASED",
    "NOT YET RELEASED",
    "UNRELEASED",
    "UPCOMING",
    "PLANNED",
    "POST PRODUCTION",
    "POST_PRODUCTION",
    "PRE_PRODUCTION",
    "PRE-PRODUCTION",
    "RUMORED",
    "ANNOUNCED",
    "TENTATIVE",
    "TBA"
)

private val RELEASED_STATUSES = setOf(
    "RELEASING",
    "FINISHED",
    "COMPLETED",
    "AIRING",
    "RELEASED"
)

private val CONTINUING_OR_ENDED_STATUSES = setOf(
    "ENDED",
    "RETURNING SERIES",
    "CONTINUING"
)

private val DATE_YMD_RE = Regex("""^(\d{4})(?:-(\d{1,2})(?:-(\d{1,2}))?)?""")

fun currentUtcYmd(): Triple<Int, Int, Int> {
    val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
    return Triple(
        cal.get(Calendar.YEAR),
        cal.get(Calendar.MONTH) + 1,
        cal.get(Calendar.DAY_OF_MONTH)
    )
}

fun parseReleaseDateYmd(raw: String?): Triple<Int, Int?, Int?>? {
    val clean = raw?.trim().orEmpty()
    if (clean.isEmpty()) return null
    val m = DATE_YMD_RE.find(clean) ?: return null
    val y = m.groupValues[1].toIntOrNull()?.takeIf { it in 1900..2100 } ?: return null
    val mo = m.groupValues[2].toIntOrNull()?.takeIf { it in 1..12 }
    val d = if (mo != null) m.groupValues[3].toIntOrNull()?.takeIf { it in 1..31 } else null
    return Triple(y, mo, d)
}

private fun isDateInFuture(
    parsedDate: Triple<Int, Int?, Int?>,
    todayYmd: Triple<Int, Int, Int>
): Boolean {
    val (y, m, d) = parsedDate
    val (ty, tm, td) = todayYmd
    if (y != ty) return y > ty
    if (m == null) return false
    if (m != tm) return m > tm
    if (d == null) return false
    return d > td
}

private fun isDateOnOrBeforeToday(
    parsedDate: Triple<Int, Int?, Int?>,
    todayYmd: Triple<Int, Int, Int>
): Boolean {
    val (y, m, d) = parsedDate
    val (ty, tm, td) = todayYmd
    if (m == null || d == null) return false
    return (y < ty) || (y == ty && (m < tm || (m == tm && d <= td)))
}

fun isUnreleasedMedia(
    rawStatus: String?,
    releaseDate: String?,
    seasonYear: Int?,
    hasRating: Boolean,
    todayYmd: Triple<Int, Int, Int> = currentUtcYmd(),
    strictMissingDate: Boolean = true
): Boolean {
    val normStatus = rawStatus?.trim()?.uppercase().orEmpty()
    val parsedDate = parseReleaseDateYmd(releaseDate)

    if (normStatus in UNRELEASED_STATUSES) return true

    if (normStatus in RELEASED_STATUSES) return false

    if (normStatus in CONTINUING_OR_ENDED_STATUSES) {
        val hasFullFutureDate = parsedDate != null && parsedDate.third != null && isDateInFuture(parsedDate, todayYmd)
        return hasFullFutureDate && !hasRating
    }

    if (normStatus == "IN PRODUCTION" || normStatus == "IN_PRODUCTION") {
        if (parsedDate != null && parsedDate.third != null && isDateInFuture(parsedDate, todayYmd)) {
            return true
        }
        val hasPastFullDate = parsedDate != null && isDateOnOrBeforeToday(parsedDate, todayYmd)
        return !hasPastFullDate && (seasonYear == null || seasonYear >= todayYmd.first) && !hasRating
    }

    if (parsedDate != null) {
        return isDateInFuture(parsedDate, todayYmd)
    }
    if (seasonYear != null) {
        return seasonYear > todayYmd.first
    }
    // No date, no year, no confirming status: cannot prove it is released.
    return strictMissingDate && !hasRating
}

fun AnimeSearchResult.isUnreleased(todayYmd: Triple<Int, Int, Int> = currentUtcYmd()): Boolean =
    isUnreleasedMedia(
        rawStatus = mediaStatus,
        releaseDate = releaseDate,
        seasonYear = seasonYear,
        hasRating = averageScore != null,
        todayYmd = todayYmd
    )

object SearchFilterEngine {
    fun normalizeStatus(raw: String?): MediaStatusFilter? {
        val s = raw?.trim()?.uppercase().orEmpty()
        if (s.isEmpty()) return null
        return when (s) {
            "RELEASING", "ONGOING", "CONTINUING", "RETURNING SERIES", "IN PRODUCTION", "AIRING" ->
                MediaStatusFilter.Ongoing
            "FINISHED", "COMPLETED", "ENDED", "CANCELED", "CANCELLED" ->
                MediaStatusFilter.Completed
            else -> null
        }
    }

    fun matches(item: AnimeSearchResult, filters: SearchFilters): Boolean {
        if (item.isUnreleased()) return false
        if (!filters.mediaType.matches(item.inferredMediaKind())) return false

        if (filters.genres.isNotEmpty()) {
            val itemGenres = item.genres
                .map { GenreCatalog.normalizeKey(it) }
                .filter { it.isNotBlank() }
                .toSet()
            val isAnime = item.inferredMediaKind() == MediaKind.Anime
            for (req in filters.genres) {
                if (req == "animation" && isAnime) continue
                if (req !in itemGenres) return false
            }
        }

        if (!filters.year.matches(item.seasonYear)) return false

        filters.minRating.threshold100?.let { minScore ->
            val sc = item.averageScore ?: return false
            if (sc < minScore) return false
        }

        if (filters.supportsStatus() && filters.status != MediaStatusFilter.Any) {
            if (normalizeStatus(item.mediaStatus) != filters.status) return false
        }

        if (filters.supportsAnimeFormat() && filters.animeFormat != AnimeFormatFilter.Any) {
            val isAnime = item.inferredMediaKind() == MediaKind.Anime
            val normFmt = normalizeAnimeFormat(item.format)
            when (filters.animeFormat) {
                AnimeFormatFilter.Tv -> if (!isAnime || normFmt != "TV") return false
                AnimeFormatFilter.Ova -> if (!isAnime || normFmt != "OVA") return false
                AnimeFormatFilter.Ona -> if (!isAnime || normFmt != "ONA") return false
                AnimeFormatFilter.Special -> if (!isAnime || normFmt != "SPECIAL") return false
                AnimeFormatFilter.ExcludeOva -> if (isAnime && normFmt in setOf("OVA", "ONA", "SPECIAL", "MUSIC", "RECAP")) return false
                AnimeFormatFilter.Any -> Unit
            }
        }

        return true
    }

    fun applyClientFiltersAndSort(
        items: List<AnimeSearchResult>,
        filters: SearchFilters,
        hasQuery: Boolean
    ): List<AnimeSearchResult> {
        val filtered = items.withIndex().filter { matches(it.value, filters) }
        val sorted = when (filters.effectiveSort(hasQuery)) {
            SearchSort.Relevance -> filtered
            SearchSort.MostPopular -> filtered.sortedWith(
                compareBy<IndexedValue<AnimeSearchResult>> { it.value.popularity == null }
                    .thenByDescending { it.value.popularity ?: 0 }
                    .thenBy { it.index }
            )
            SearchSort.TopRated -> filtered.sortedWith(
                compareByDescending<IndexedValue<AnimeSearchResult>> { it.value.averageScore ?: 0 }
                    .thenBy { it.index }
            )
            SearchSort.Newest -> filtered.sortedWith(
                compareByDescending<IndexedValue<AnimeSearchResult>> { it.value.seasonYear ?: 0 }
                    .thenBy { it.index }
            )
        }
        return sorted.map { it.value }
    }
}
