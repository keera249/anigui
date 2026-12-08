package com.anigui.app.data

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

data class SearchFilters(
    val mediaType: MediaFilter = MediaFilter.All,
    val genres: List<String> = emptyList(),
    val sort: SearchSort = SearchSort.MostPopular,
    val year: YearFilter = YearFilter.Any,
    val status: MediaStatusFilter = MediaStatusFilter.Any,
    val minRating: MinRatingFilter = MinRatingFilter.Any
) {
    fun supportsStatus(): Boolean =
        mediaType == MediaFilter.Anime || mediaType == MediaFilter.Series

    fun withMediaType(nextType: MediaFilter): SearchFilters {
        val keepStatus = nextType == MediaFilter.Anime || nextType == MediaFilter.Series
        return copy(
            mediaType = nextType,
            status = if (keepStatus) status else MediaStatusFilter.Any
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
