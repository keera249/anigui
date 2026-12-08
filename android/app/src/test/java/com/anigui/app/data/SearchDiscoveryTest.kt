package com.anigui.app.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchDiscoveryTest {
    @Test
    fun normalizesArabicEnglishNumericAndUnknownGenresSafely() {
        assertEquals("action", GenreCatalog.normalizeKey("أكشن"))
        assertEquals("action", GenreCatalog.normalizeKey("Action"))
        assertEquals("scifi", GenreCatalog.normalizeKey("Science Fiction"))
        assertEquals("scifi", GenreCatalog.normalizeKey("878"))
        assertEquals("action", GenreCatalog.normalizeKey("28"))
        assertEquals("sports", GenreCatalog.normalizeKey("Sport"))
        assertEquals("slice_of_life", GenreCatalog.normalizeKey("Slice of Life"))
        assertEquals("slice_of_life", GenreCatalog.normalizeKey("شريحة من الحياة"))
        assertEquals("avant_garde", GenreCatalog.normalizeKey("  Avant Garde  "))
        assertEquals("", GenreCatalog.normalizeKey(""))
    }

    @Test
    fun mapsProvidersAndClearsStatusOnMovies() {
        assertEquals("Sports", GenreCatalog.anilistGenreFor("sports"))
        assertEquals("Sport", GenreCatalog.cinemetaGenreFor("sports"))
        assertNull(GenreCatalog.anilistGenreFor("crime"))
        assertNull(GenreCatalog.cinemetaGenreFor("mecha"))

        val fSeries = SearchFilters(
            mediaType = MediaFilter.Series,
            status = MediaStatusFilter.Ongoing
        )
        assertTrue(fSeries.supportsStatus())

        val fMovie = fSeries.withMediaType(MediaFilter.Movie)
        assertFalse(fMovie.supportsStatus())
        assertEquals(MediaStatusFilter.Any, fMovie.status)

        val fAll = fSeries.withMediaType(MediaFilter.All)
        assertFalse(fAll.supportsStatus())
        assertEquals(MediaStatusFilter.Any, fAll.status)
    }

    @Test
    fun infersCinemetaSeriesStatusAndBuildsDiscoverUrls() {
        val ongoing = JSONObject("""{"type":"series","releaseInfo":"2022-"}""")
        assertEquals("RELEASING", CinemaClient.inferStatus(ongoing, MediaKind.Series))

        val ended = JSONObject("""{"type":"series","releaseInfo":"2008-2013"}""")
        assertEquals("FINISHED", CinemaClient.inferStatus(ended, MediaKind.Series))

        val movie = JSONObject("""{"type":"movie","releaseInfo":"2024"}""")
        assertEquals("", CinemaClient.inferStatus(movie, MediaKind.Movie))

        val f = SearchFilters(
            mediaType = MediaFilter.Movie,
            genres = listOf("scifi"),
            sort = SearchSort.TopRated
        )
        assertEquals(
            "https://v3-cinemeta.strem.io/catalog/movie/imdbRating/genre=Sci-Fi&skip=50.json",
            CinemaClient.buildFilteredDiscoverUrl(MediaKind.Movie, f, 50)
        )

        val fYear = SearchFilters(
            mediaType = MediaFilter.Series,
            year = YearFilter.Exact(2025)
        )
        assertEquals(
            "https://v3-cinemeta.strem.io/catalog/series/year/genre=2025.json",
            CinemaClient.buildFilteredDiscoverUrl(MediaKind.Series, fYear, 0)
        )
    }

    @Test
    fun clientSideFilteringAndSortingHandlesAllParameters() {
        val a1 = AnimeSearchResult(
            animeId = "1::",
            anilistId = "1",
            title = "Ongoing Hit",
            averageScore = 85,
            seasonYear = 2025,
            genres = listOf("Action", "Drama"),
            mediaKind = MediaKind.Anime,
            mediaStatus = "RELEASING",
            popularity = 4000
        )
        val a2 = AnimeSearchResult(
            animeId = "2::",
            anilistId = "2",
            title = "Old Classic",
            averageScore = 92,
            seasonYear = 2008,
            genres = listOf("Action", "Drama"),
            mediaKind = MediaKind.Anime,
            mediaStatus = "FINISHED",
            popularity = 9000
        )
        val m1 = AnimeSearchResult(
            animeId = "mv_tt1",
            anilistId = "mv_tt1",
            title = "Sci-Fi Flick",
            averageScore = 75,
            seasonYear = 2022,
            genres = listOf("Action", "Sci-Fi"),
            mediaKind = MediaKind.Movie
        )
        val items = listOf(a1, a2, m1)

        val fAnime = SearchFilters(
            mediaType = MediaFilter.Anime,
            genres = listOf("action", "drama"),
            status = MediaStatusFilter.Ongoing,
            minRating = MinRatingFilter.EightPlus
        )
        val filtered = SearchFilterEngine.applyClientFiltersAndSort(items, fAnime, hasQuery = false)
        assertEquals(listOf("1"), filtered.map { it.anilistId })

        val fNewest = SearchFilters(
            mediaType = MediaFilter.All,
            genres = listOf("action"),
            sort = SearchSort.Newest,
            minRating = MinRatingFilter.SevenPlus
        )
        val sortedNewest = SearchFilterEngine.applyClientFiltersAndSort(items, fNewest, hasQuery = true)
        assertEquals(listOf("1", "mv_tt1", "2"), sortedNewest.map { it.anilistId })
    }
}
