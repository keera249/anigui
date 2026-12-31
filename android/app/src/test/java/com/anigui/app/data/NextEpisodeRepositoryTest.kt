package com.anigui.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class NextEpisodeRepositoryTest {

    @Test
    fun `natural arabic countdown formats days and hours`() {
        val now = 1_700_000_000L
        val info = NextEpisodeInfo(
            anilistId = "21",
            mediaKind = MediaKind.Anime,
            title = "One Piece",
            episodeNumber = 8,
            airingAtUnix = now + (2L * 86_400L) + (4L * 3600L) + 30L,
            mediaStatus = "RELEASING"
        )
        val banner = NextEpisodeCountdownFormatter.formatBanner(info, now, isArabic = true)
        assertEquals("الحلقة 8 بعد يومين و4 ساعات", banner)

        val compact = NextEpisodeCountdownFormatter.formatCompactBadge(info, now, isArabic = true)
        assertEquals("بعد يومين", compact)
    }

    @Test
    fun `same day hours formats with اليوم`() {
        val cal = Calendar.getInstance(TimeZone.getDefault()).apply {
            set(2026, Calendar.MAY, 10, 10, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val now = cal.timeInMillis / 1000L
        val info = NextEpisodeInfo(
            anilistId = "99",
            mediaKind = MediaKind.Anime,
            title = "Test",
            episodeNumber = 12,
            airingAtUnix = now + (3L * 3600L),
            mediaStatus = "RELEASING"
        )
        val banner = NextEpisodeCountdownFormatter.formatBanner(info, now, isArabic = true)
        assertEquals("الحلقة 12 اليوم بعد 3 ساعات", banner)
    }

    @Test
    fun `finished or movie returns null`() {
        val now = 1_700_000_000L
        val movie = NextEpisodeInfo(
            anilistId = "mv_tt1234567",
            mediaKind = MediaKind.Movie,
            title = "Movie",
            episodeNumber = 1,
            airingAtUnix = now + 7200L,
            mediaStatus = "RELEASING"
        )
        assertNull(NextEpisodeCountdownFormatter.formatBanner(movie, now, isArabic = true))

        val finished = NextEpisodeInfo(
            anilistId = "10",
            mediaKind = MediaKind.Anime,
            title = "Finished",
            episodeNumber = 24,
            airingAtUnix = now + 7200L,
            mediaStatus = "FINISHED"
        )
        assertNull(NextEpisodeCountdownFormatter.formatBanner(finished, now, isArabic = true))
    }

    @Test
    fun `date-only series countdown handles today and tomorrow accurately`() {
        val cal = Calendar.getInstance(TimeZone.getDefault()).apply {
            set(2026, Calendar.MARCH, 15, 14, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val now = cal.timeInMillis / 1000L

        val todaySeries = NextEpisodeInfo(
            anilistId = "tv_tt1111111",
            mediaKind = MediaKind.Series,
            title = "Series X",
            seasonNumber = 2,
            episodeNumber = 5,
            airingAtUnix = now + 3600L,
            airDateYmd = "2026-03-15",
            dateOnly = true,
            mediaStatus = "Returning Series"
        )
        val todayBanner = NextEpisodeCountdownFormatter.formatBanner(todaySeries, now, isArabic = true)
        assertTrue(todayBanner?.contains("تُعرض اليوم") == true)
        assertEquals("اليوم", NextEpisodeCountdownFormatter.formatCompactBadge(todaySeries, now, isArabic = true))

        val tomorrowSeries = todaySeries.copy(airDateYmd = "2026-03-16")
        val tomorrowBanner = NextEpisodeCountdownFormatter.formatBanner(tomorrowSeries, now, isArabic = true)
        assertEquals("الموسم 2 الحلقة 5 غداً", tomorrowBanner)
        assertEquals("غداً", NextEpisodeCountdownFormatter.formatCompactBadge(tomorrowSeries, now, isArabic = true))
    }

    @Test
    fun `details countdown formats anime ticking, just aired, series, and hides invalid`() {
        val now = 1_767_225_600L
        val anime = NextEpisodeInfo(
            anilistId = "100",
            mediaKind = MediaKind.Anime,
            title = "Anime X",
            episodeNumber = 14,
            airingAtUnix = now + (2L * 86_400L) + (5L * 3600L) + (18L * 60L),
            mediaStatus = "RELEASING"
        )
        val en = NextEpisodeCountdownFormatter.formatDetailsCountdown(anime, now, isArabic = false)!!
        assertEquals("Ep 14 airs in: 2d 5h 18m", en.primary)
        assertEquals(false, en.tickSeconds)
        assertTrue(!en.subtext.isNullOrBlank())

        val ar = NextEpisodeCountdownFormatter.formatDetailsCountdown(anime, now, isArabic = true)!!
        assertTrue(ar.primary.contains("الحلقة 14 بتنزل بعد:"))

        val finalHour = anime.copy(airingAtUnix = now + 185L)
        val fh = NextEpisodeCountdownFormatter.formatDetailsCountdown(finalHour, now, isArabic = false)!!
        assertEquals("Ep 14 airs in: 3m 5s", fh.primary)
        assertTrue(fh.tickSeconds)

        val aired = anime.copy(airingAtUnix = now - 5L)
        val jaEn = NextEpisodeCountdownFormatter.formatDetailsCountdown(aired, now, isArabic = false)!!
        assertTrue(jaEn.justAired)
        assertTrue(jaEn.primary.contains("Just Aired"))
        val jaAr = NextEpisodeCountdownFormatter.formatDetailsCountdown(aired, now, isArabic = true)!!
        assertTrue(jaAr.primary.contains("صدرت للتو"))

        val cal = Calendar.getInstance(TimeZone.getDefault()).apply {
            timeInMillis = now * 1000L
            add(Calendar.DAY_OF_MONTH, 3)
        }
        val ymd = "%04d-%02d-%02d".format(
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.DAY_OF_MONTH)
        )
        val series = NextEpisodeInfo(
            anilistId = "tv_tt999",
            mediaKind = MediaKind.Series,
            title = "Series Y",
            seasonNumber = 2,
            episodeNumber = 6,
            episodeName = "Storm",
            airingAtUnix = now + 3L * 86_400L,
            airDateYmd = ymd,
            dateOnly = true,
            mediaStatus = "Returning Series"
        )
        val sEn = NextEpisodeCountdownFormatter.formatDetailsCountdown(series, now, isArabic = false)!!
        assertTrue(sEn.primary.startsWith("S2 Ep 6 • Airs in 3 days"))
        assertEquals("Storm", sEn.subtext)
        assertTrue(sEn.isSeries)

        val movie = anime.copy(mediaKind = MediaKind.Movie)
        val finished = anime.copy(mediaStatus = "FINISHED")
        assertNull(NextEpisodeCountdownFormatter.formatDetailsCountdown(movie, now, isArabic = false))
        assertNull(NextEpisodeCountdownFormatter.formatDetailsCountdown(finished, now, isArabic = true))
    }
}
