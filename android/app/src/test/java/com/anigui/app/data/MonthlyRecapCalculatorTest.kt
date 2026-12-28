package com.anigui.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class MonthlyRecapCalculatorTest {

    private fun epochFor(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        LocalDate.of(year, month, day).atTime(hour, 0).toEpochSecond(ZoneOffset.UTC)

    @Test
    fun computesMonthlyStatsTopTitlesGenreAndStreakLocally() {
        val catA = AnimeSearchResult(
            animeId = "100::",
            anilistId = "100",
            title = "Frieren",
            genres = listOf("Fantasy", "Adventure")
        )
        val catB = AnimeSearchResult(
            animeId = "200::",
            anilistId = "200",
            title = "Dandadan",
            genres = listOf("Action", "Fantasy")
        )
        val catMovie = AnimeSearchResult(
            animeId = "mv_tt1234",
            anilistId = "mv_tt1234",
            title = "Your Name",
            format = "MOVIE",
            mediaKind = MediaKind.Movie,
            genres = listOf("Drama", "Fantasy")
        )
        val lib = LibraryState(
            catalog = mapOf(
                "100" to catA,
                "200" to catB,
                "mv_tt1234" to catMovie
            )
        )

        val history = listOf(
            // Streak days: Dec 1, 2, 3, 4 (longest = 4), Dec 10 (isolated)
            WatchHistoryEntry("1", "100", "Frieren", epochFor(2026, 12, 1), ResumeInfo(1400.0, 1440.0, epochFor(2026, 12, 1), "")),
            WatchHistoryEntry("2", "100", "Frieren", epochFor(2026, 12, 2), ResumeInfo(1420.0, 1440.0, epochFor(2026, 12, 2), "")),
            WatchHistoryEntry("3", "100", "Frieren", epochFor(2026, 12, 3), ResumeInfo(1440.0, 1440.0, epochFor(2026, 12, 3), "")),
            WatchHistoryEntry("4", "200", "Dandadan", epochFor(2026, 12, 4), ResumeInfo(1380.0, 1440.0, epochFor(2026, 12, 4), "")),
            WatchHistoryEntry("1", "mv_tt1234", "Your Name", epochFor(2026, 12, 10), ResumeInfo(6200.0, 6600.0, epochFor(2026, 12, 10), "")),
            // Entry from previous month MUST NOT leak into December
            WatchHistoryEntry("1", "200", "Dandadan", epochFor(2026, 11, 20), ResumeInfo(1400.0, 1440.0, epochFor(2026, 11, 20), ""))
        )

        val dec = RecapMonthKey(2026, 12)
        val months = MonthlyRecapCalculator.availableMonths(history, nowEpochSec = epochFor(2026, 12, 25), zoneId = ZoneOffset.UTC)
        assertEquals(listOf(RecapMonthKey(2026, 12), RecapMonthKey(2026, 11)), months)

        val stats = MonthlyRecapCalculator.compute(lib, history, dec, zoneId = ZoneOffset.UTC)
        assertFalse(stats.isEmpty)
        assertEquals(4, stats.completedEpisodes)
        assertEquals(1, stats.completedMovies)
        assertEquals(4, stats.longestStreakDays)
        assertEquals(5, stats.activeDays)
        assertEquals(3, stats.topTitles.size)
        assertEquals("Your Name", stats.topTitles[0].title)
        assertEquals("Frieren", stats.topTitles[1].title)
        assertEquals("Dandadan", stats.topTitles[2].title)
        assertNotNull(stats.topGenre)
        assertEquals("fantasy", stats.topGenre?.key)

        // Empty month returns empty stats cleanly
        val octStats = MonthlyRecapCalculator.compute(lib, history, RecapMonthKey(2026, 10), zoneId = ZoneOffset.UTC)
        assertTrue(octStats.isEmpty)
    }
}
