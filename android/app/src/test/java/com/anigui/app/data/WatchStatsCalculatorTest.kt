package com.anigui.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchStatsCalculatorTest {

    @Test
    fun `computes watch hours media breakdown top genres and completion rate`() {
        val lib = LibraryState(
            statusLists = listOf(
                StatusList(id = "watching", name = "Watching", isDefault = true, items = listOf("1")),
                StatusList(id = "completed", name = "Completed", isDefault = true, items = listOf("2", "mv_tt1234567")),
                StatusList(id = "plan_to_watch", name = "Plan to Watch", isDefault = true, items = listOf("tv_tt7654321"))
            ),
            catalog = mapOf(
                "1" to AnimeSearchResult(
                    animeId = "1::",
                    anilistId = "1",
                    title = "Action Show",
                    genres = listOf("Action", "Mystery"),
                    episodesCount = 24
                ),
                "2" to AnimeSearchResult(
                    animeId = "2::",
                    anilistId = "2",
                    title = "Completed Mystery",
                    genres = listOf("Mystery", "Drama"),
                    episodesCount = 12
                ),
                "mv_tt1234567" to AnimeSearchResult(
                    animeId = "mv_tt1234567",
                    anilistId = "mv_tt1234567",
                    title = "Cinema Movie",
                    format = "MOVIE",
                    mediaKind = MediaKind.Movie,
                    genres = listOf("Mystery", "Thriller")
                ),
                "tv_tt7654321" to AnimeSearchResult(
                    animeId = "tv_tt7654321",
                    anilistId = "tv_tt7654321",
                    title = "Series X",
                    format = "SERIES",
                    mediaKind = MediaKind.Series,
                    genres = listOf("Drama")
                )
            )
        )
        val history = listOf(
            WatchHistoryEntry(
                epNo = "5",
                anilistId = "1",
                title = "Action Show",
                timestamp = 2000L,
                resume = ResumeInfo(posSecs = 720.0, durationSecs = 1440.0, savedAt = 2000L, posStr = "12:00")
            )
        )

        val stats = WatchStatsCalculator.compute(lib, history)
        assertFalse(stats.isEmpty)
        assertEquals(2, stats.animeCount)
        assertEquals(0, stats.seriesCount)
        assertEquals(1, stats.moviesCount)
        // Ep 1..4 of "1" (4*24=96m + 12m partial = 108m) + 12 eps of "2" (288m) + 1 movie (110m) = 506m -> 8.43h
        assertTrue(stats.totalHours > 8.3 && stats.totalHours < 8.6)
        // Watched eps: 4 full of "1" + 12 of "2" + 1 movie = 17
        assertEquals(17, stats.totalEpisodesWatched)
        // Completed 2 of 3 non-PTW status lists = 67% (PTW item strictly excluded)
        assertEquals(67, stats.completionRatePercent)
        // Top genre should be Mystery (3)
        assertEquals("mystery", stats.topGenres.first().key)
        assertEquals("عاشق الغموض", stats.badge.labelAr)
        assertEquals(1, stats.currentlyWatching.size)
        assertEquals("1", stats.currentlyWatching.first().anilistId)
    }

    @Test
    fun `plan to watch variants add zero hours zero counts and zero completion in own and friend stats`() {
        val lib = LibraryState(
            statusLists = listOf(
                StatusList(id = "plan_to_watch", name = "Plan to Watch", isDefault = true, items = listOf("10", "mv_tt0000010")),
                StatusList(id = "PLANNING", name = "أنوي مشاهدته", isDefault = false, items = listOf("tv_tt0000020")),
                StatusList(id = "PTW", name = "PTW", isDefault = false, items = listOf("30")),
                StatusList(id = "completed", name = "Completed", isDefault = true, items = emptyList())
            ),
            collections = listOf(
                AnimeCollection(id = "favorites", name = "Favorites", items = listOf("10", "40"))
            ),
            catalog = mapOf(
                "10" to AnimeSearchResult("10::", "10", title = "PTW Anime", genres = listOf("Action"), episodesCount = 24),
                "mv_tt0000010" to AnimeSearchResult("mv_tt0000010", "mv_tt0000010", title = "PTW Movie", format = "MOVIE", mediaKind = MediaKind.Movie),
                "tv_tt0000020" to AnimeSearchResult("tv_tt0000020", "tv_tt0000020", title = "PTW Series", format = "SERIES", mediaKind = MediaKind.Series, episodesCount = 10),
                "30" to AnimeSearchResult("30::", "30", title = "PTW 30", episodesCount = 12),
                "40" to AnimeSearchResult("40::", "40", title = "Collection Only Unwatched", episodesCount = 12)
            )
        )

        val ownStats = WatchStatsCalculator.compute(lib, emptyList())
        assertTrue(ownStats.isEmpty)
        assertEquals(0.0, ownStats.totalHours, 0.0001)
        assertEquals(0, ownStats.animeCount)
        assertEquals(0, ownStats.seriesCount)
        assertEquals(0, ownStats.moviesCount)
        assertEquals(0, ownStats.totalEpisodesWatched)
        assertEquals(0, ownStats.completionRatePercent)
        assertTrue(ownStats.currentlyWatching.isEmpty())

        val friendStats = WatchStatsCalculator.computeForFriend(lib, emptyList())
        assertTrue(friendStats.isEmpty)
        assertEquals(0.0, friendStats.totalHours, 0.0001)
        assertEquals(0, friendStats.animeCount)
        assertEquals(0, friendStats.seriesCount)
        assertEquals(0, friendStats.moviesCount)
        assertEquals(0, friendStats.totalEpisodesWatched)
        assertEquals(0, friendStats.completionRatePercent)
    }

    @Test
    fun `taste match computes overlap and shared titles`() {
        val myLib = LibraryState(
            statusLists = listOf(
                StatusList(id = "completed", name = "Completed", isDefault = true, items = listOf("1", "2"))
            ),
            catalog = mapOf(
                "1" to AnimeSearchResult("1::", "1", title = "A", genres = listOf("Action", "Fantasy")),
                "2" to AnimeSearchResult("2::", "2", title = "B", genres = listOf("Action"))
            )
        )
        val friendLib = LibraryState(
            statusLists = listOf(
                StatusList(id = "completed", name = "Completed", isDefault = true, items = listOf("1", "3"))
            ),
            catalog = mapOf(
                "1" to AnimeSearchResult("1::", "1", title = "A", genres = listOf("Action", "Fantasy")),
                "3" to AnimeSearchResult("3::", "3", title = "C", genres = listOf("Action", "Fantasy"))
            )
        )
        val match = WatchStatsCalculator.computeTasteMatch(myLib, emptyList(), friendLib, emptyList())
        assertTrue(match.percent > 30)
        assertEquals(listOf("1"), match.sharedTitles.map { it.anilistId })
    }

    @Test
    fun `adding 500-episode anime and movie to Plan to Watch changes watch hours by 0_0h`() {
        val baseLib = LibraryState(
            statusLists = listOf(
                StatusList(id = "completed", name = "Completed", isDefault = true, items = listOf("1"))
            ),
            catalog = mapOf(
                "1" to AnimeSearchResult("1::", "1", title = "Completed 12", episodesCount = 12)
            )
        )
        val baseOwn = WatchStatsCalculator.compute(baseLib, emptyList())
        val baseFriend = WatchStatsCalculator.computeForFriend(baseLib, emptyList())

        val withPtwLib = baseLib.copy(
            statusLists = listOf(
                StatusList(id = "completed", name = "Completed", isDefault = true, items = listOf("1", "500")),
                StatusList(id = "plan_to_watch", name = "Plan to Watch (سأشاهدها)", isDefault = true, items = listOf("500::slug", "mv_tt999")),
                StatusList(id = "planned", name = "أنوي مشاهدته", isDefault = false, items = listOf("501"))
            ),
            catalog = baseLib.catalog + mapOf(
                "500" to AnimeSearchResult("500::slug", "500", title = "500 Ep Show", episodesCount = 500),
                "501" to AnimeSearchResult("501::", "501", title = "Another PTW", episodesCount = 100),
                "mv_tt999" to AnimeSearchResult("mv_tt999", "mv_tt999", title = "PTW Movie", format = "MOVIE", mediaKind = MediaKind.Movie)
            )
        )
        val strayHistory = listOf(
            WatchHistoryEntry("10", "500", "500 Ep Show", 5000L, ResumeInfo(600.0, 1440.0, 5000L, "10:00")),
            WatchHistoryEntry("1", "mv_tt999", "PTW Movie", 5001L, null)
        )
        val afterOwn = WatchStatsCalculator.compute(withPtwLib, strayHistory)
        assertEquals(baseOwn.totalHours, afterOwn.totalHours, 0.0001)
        assertEquals(baseOwn.totalEpisodesWatched, afterOwn.totalEpisodesWatched)
        assertEquals(baseOwn.animeCount, afterOwn.animeCount)
        assertEquals(baseOwn.moviesCount, afterOwn.moviesCount)

        val friendHist = listOf(
            FriendHistoryItem(id = "500::slug", ep = "10", title = "500 Ep Show", ts = 5000L),
            FriendHistoryItem(id = "mv_tt999", ep = "1", title = "PTW Movie", ts = 5001L)
        )
        val afterFriend = WatchStatsCalculator.computeForFriend(withPtwLib, friendHist)
        assertEquals(baseFriend.totalHours, afterFriend.totalHours, 0.0001)
        assertEquals(baseFriend.totalEpisodesWatched, afterFriend.totalEpisodesWatched)
        assertEquals(baseFriend.animeCount, afterFriend.animeCount)
        assertEquals(baseFriend.moviesCount, afterFriend.moviesCount)
    }

    @Test
    fun `trackedLatestSeedIds includes watching and active CW while strictly excluding Plan to Watch`() {
        val lib = LibraryState(
            statusLists = listOf(
                StatusList(id = "watching", name = "Watching", isDefault = true, items = listOf("101")),
                StatusList(id = "completed", name = "Completed", isDefault = true, items = listOf("202")),
                StatusList(id = "plan_to_watch", name = "Plan to Watch", isDefault = true, items = listOf("303", "404")),
                StatusList(id = "dropped", name = "Dropped", isDefault = false, items = listOf("505"))
            ),
            collections = listOf(
                AnimeCollection(id = "favorites", name = "Favorites", items = listOf("303", "606"))
            )
        )
        val seeds = lib.trackedLatestSeedIds(activeContinueWatchingIds = listOf("707", "303", "505", "mv_tt1"))
        assertTrue("101" in seeds)
        assertTrue("707" in seeds)
        assertFalse("303" in seeds)
        assertFalse("404" in seeds)
        assertFalse("505" in seeds)
        assertFalse("202" in seeds)
        assertFalse("606" in seeds)
        assertFalse("mv_tt1" in seeds)
    }

    @Test
    fun `resolveMediaKindForFilter normalizes anime ova ona tv-anime movies and series`() {
        assertEquals(
            MediaKind.Anime,
            resolveMediaKindForFilter("21", AnimeSearchResult("21::", "21", title = "One Piece", format = "TV"))
        )
        assertEquals(
            MediaKind.Anime,
            resolveMediaKindForFilter("al:99", AnimeSearchResult("99::", "99", title = "OVA X", format = "OVA"))
        )
        assertEquals(
            MediaKind.Anime,
            resolveMediaKindForFilter("al:100", AnimeSearchResult("100::", "100", title = "ONA Y", format = "ONA"))
        )
        assertEquals(
            MediaKind.Movie,
            resolveMediaKindForFilter("mv_tt1234", null)
        )
        assertEquals(
            MediaKind.Series,
            resolveMediaKindForFilter("tv_tt5678", null)
        )
        assertEquals(
            MediaKind.Series,
            resolveMediaKindForFilter("999", AnimeSearchResult("999", "999", title = "Show", format = "SERIES", imdbId = "tt999"))
        )
    }
}
