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

    @Test
    fun ovaAndAnimeFormatFilteringNormalizesCaseAndExcludesOvas() {
        val tv = AnimeSearchResult("10::", "10", title = "TV Show", format = "TV", mediaKind = MediaKind.Anime, seasonYear = 2024)
        val ovaMixed = AnimeSearchResult("11::", "11", title = "Side Ova", format = "Ova", mediaKind = MediaKind.Anime, seasonYear = 2024)
        val special = AnimeSearchResult("12::", "12", title = "TV Special", format = "tv_special", mediaKind = MediaKind.Anime, seasonYear = 2024)
        val movie = AnimeSearchResult("mv_tt1", "mv_tt1", title = "Cinema Movie", format = "MOVIE", mediaKind = MediaKind.Movie, seasonYear = 2024)
        val all = listOf(tv, ovaMixed, special, movie)

        val onlyOva = SearchFilterEngine.applyClientFiltersAndSort(
            all,
            SearchFilters(mediaType = MediaFilter.All, animeFormat = AnimeFormatFilter.Ova),
            hasQuery = false
        )
        assertEquals(listOf("11"), onlyOva.map { it.anilistId })

        val onlySpecial = SearchFilterEngine.applyClientFiltersAndSort(
            all,
            SearchFilters(mediaType = MediaFilter.Anime, animeFormat = AnimeFormatFilter.Special),
            hasQuery = false
        )
        assertEquals(listOf("12"), onlySpecial.map { it.anilistId })

        val noOvas = SearchFilterEngine.applyClientFiltersAndSort(
            all,
            SearchFilters(mediaType = MediaFilter.All, animeFormat = AnimeFormatFilter.ExcludeOva),
            hasQuery = false
        )
        assertEquals(listOf("10", "mv_tt1"), noOvas.map { it.anilistId })
    }

    @Test
    fun detectsAndExcludesUnreleasedAnimeMoviesAndSeries() {
        val today = Triple(2026, 12, 9)

        assertTrue(isUnreleasedMedia("NOT_YET_RELEASED", "2026-01-01", 2026, true, today))
        assertTrue(isUnreleasedMedia("Planned", null, 2026, false, today))
        assertTrue(isUnreleasedMedia("In Production", null, 2026, false, today))
        assertFalse(isUnreleasedMedia("In Production", "2024-05-01", 2024, true, today))

        // RELEASING / FINISHED / Canceled stay visible even with +1d timezone skew
        assertFalse(isUnreleasedMedia("RELEASING", "2026-12-10", 2026, false, today))
        assertFalse(isUnreleasedMedia("FINISHED", "2025-04-01", 2025, true, today))
        assertFalse(isUnreleasedMedia("Canceled", "2002-09-20", 2002, true, today))

        // Date and year checks when status is empty
        assertTrue(isUnreleasedMedia("", "2026-12-10", 2026, false, today))
        assertTrue(isUnreleasedMedia("", "2027-01", 2027, false, today))
        assertTrue(isUnreleasedMedia("", null, 2027, false, today))
        assertFalse(isUnreleasedMedia("", "2026-12-09", 2026, false, today))
        assertTrue(isUnreleasedMedia("", null, null, false, today))
        assertFalse(isUnreleasedMedia("", null, null, true, today))
        assertTrue(isUnreleasedMedia("TBA", null, null, false, today))

        val html = """const d = {items:[{id:"upcoming-show",external_ids:{mal:["1"],anilist:["999001"]},title:{english:"Upcoming Show",romaji:"Upcoming Show"},format:"TV",status:"NOT_YET_RELEASED"},{id:"released-show",external_ids:{mal:["2"],anilist:["999002"]},title:{english:"Released Show",romaji:"Released Show"},format:"TV",status:"RELEASING"}],entityItems:[]};"""
        val parsedMiruro = MiruroClient.parseSearchHtml(html)
        assertEquals(listOf("999002"), parsedMiruro.map { it.anilistId })

        val upcomingMovieJson = JSONObject("""{"imdb_id":"tt9990001","type":"movie","name":"Future Film","year":"2027","released":"2027-06-01T00:00:00.000Z"}""")
        val upcomingMovie = CinemaClient.parseCinemetaItem(upcomingMovieJson, MediaKind.Movie)!!
        assertTrue(upcomingMovie.isUnreleased(today))

        val releasedMovieJson = JSONObject("""{"imdb_id":"tt9990002","type":"movie","name":"Past Film","year":"2024","released":"2024-05-10T00:00:00.000Z","imdbRating":"7.8"}""")
        val releasedMovie = CinemaClient.parseCinemetaItem(releasedMovieJson, MediaKind.Movie)!!
        assertFalse(releasedMovie.isUnreleased(today))

        val filtered = SearchFilterEngine.applyClientFiltersAndSort(
            listOf(upcomingMovie, releasedMovie),
            SearchFilters(),
            hasQuery = true
        )
        assertEquals(listOf("mv_tt9990002"), filtered.map { it.anilistId })
    }
}
