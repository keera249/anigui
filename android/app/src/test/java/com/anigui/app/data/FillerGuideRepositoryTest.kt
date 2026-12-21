package com.anigui.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FillerGuideRepositoryTest {

    @Test
    fun `parses jikan episodes page with filler recap and canon`() {
        val json = """
            {
              "pagination": { "has_next_page": true },
              "data": [
                { "mal_id": 1, "filler": false, "recap": false },
                { "mal_id": 2, "filler": true, "recap": false },
                { "mal_id": 3, "filler": false, "recap": true },
                { "mal_id": 4, "filler": true, "recap": true }
              ]
            }
        """.trimIndent()
        val parsed = FillerGuideRepository.parseJikanEpisodesPage(json)!!
        assertTrue(parsed.second)
        assertEquals(EpisodeFillerKind.Canon, parsed.first[1])
        assertEquals(EpisodeFillerKind.Filler, parsed.first[2])
        assertEquals(EpisodeFillerKind.Recap, parsed.first[3])
        assertEquals(EpisodeFillerKind.Filler, parsed.first[4])

        val map = AnimeFillerMap(
            malId = "21",
            episodes = parsed.first,
            isAiring = true,
            fetchedAtUnix = 1_700_000_000L
        )
        assertTrue(map.hasFillerOrRecap)
        assertEquals(3, map.fillerOrRecapCount)
        assertTrue(map.isSkipCandidate("2"))
        assertTrue(map.isSkipCandidate("3"))
        assertFalse(map.isSkipCandidate("1"))
    }

    @Test
    fun `zero filler anime hides badges cleanly`() {
        val map = AnimeFillerMap(
            malId = "100",
            episodes = mapOf(1 to EpisodeFillerKind.Canon, 2 to EpisodeFillerKind.Canon),
            isAiring = false,
            fetchedAtUnix = 1_700_000_000L
        )
        assertFalse(map.hasFillerOrRecap)
        assertEquals(0, map.fillerOrRecapCount)
        assertNull(map.kindForEpisodeToken("1"))
    }

    @Test
    fun `ttl respects finished 7d vs airing 12h`() {
        val now = 1_700_000_000L
        val finished = AnimeFillerMap("1", emptyMap(), isAiring = false, fetchedAtUnix = now - 3 * 86_400L)
        assertTrue(FillerGuideRepository.isFresh(finished, now))
        val finishedOld = finished.copy(fetchedAtUnix = now - 8 * 86_400L)
        assertFalse(FillerGuideRepository.isFresh(finishedOld, now))

        val airing = AnimeFillerMap("2", emptyMap(), isAiring = true, fetchedAtUnix = now - 6 * 3600L)
        assertTrue(FillerGuideRepository.isFresh(airing, now))
        val airingOld = airing.copy(fetchedAtUnix = now - 13 * 3600L)
        assertFalse(FillerGuideRepository.isFresh(airingOld, now))
    }

    @Test
    fun `parseEpInt handles padded zero decimals and ep prefixes while rejecting fractional`() {
        assertEquals(1, AnimeFillerMap.parseEpInt("1"))
        assertEquals(2, AnimeFillerMap.parseEpInt("02"))
        assertEquals(12, AnimeFillerMap.parseEpInt("12.0"))
        assertEquals(24, AnimeFillerMap.parseEpInt("Ep 24"))
        assertEquals(105, AnimeFillerMap.parseEpInt("Episode 105"))
        assertNull(AnimeFillerMap.parseEpInt("12.5"))
        assertNull(AnimeFillerMap.parseEpInt("S01E05"))
        assertNull(AnimeFillerMap.parseEpInt("0"))
    }
}
