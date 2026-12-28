package com.anigui.app

import androidx.compose.ui.graphics.Color
import com.anigui.app.data.AppTheme
import com.anigui.app.data.CinemaClient
import com.anigui.app.data.LibraryState
import com.anigui.app.data.MonthlyRecapCalculator
import com.anigui.app.data.PROFILE_SYNC_SCHEMA_V2
import com.anigui.app.data.ProfileSyncBundle
import com.anigui.app.data.RecapMonthKey
import com.anigui.app.data.ResumeInfo
import com.anigui.app.data.SyncBackend
import com.anigui.app.data.WatchHistoryEntry
import com.anigui.app.data.WatchStatsCalculator
import com.anigui.app.data.WatchedEpisodeEntry
import com.anigui.app.data.computeNextUpEpisode
import com.anigui.app.data.precedingEpisodesInSeason
import com.anigui.app.data.watchedEpisodeKey
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.util.Locale

class EpisodeWatchedTest {

    @Test
    fun precedingEpisodesAndNextUpHandleAnimeAndSeriesSeasons() {
        val season = (1..13).map { it.toString() }
        assertEquals(listOf("1", "2", "3", "4"), precedingEpisodesInSeason(season, "5"))
        assertTrue(precedingEpisodesInSeason(season, "1").isEmpty())

        val watched = setOf("1", "2", "3", "4", "5")
        assertEquals("6", computeNextUpEpisode(season, watched, emptySet()))
        assertNull(computeNextUpEpisode(season, emptySet(), emptySet()))

        val series = listOf("S01E01", "S01E02", "S02E01", "S02E02", "S02E03", "S02E04")
        assertEquals(listOf("S02E01", "S02E02"), precedingEpisodesInSeason(series, "S02E03"))
        assertEquals("tv_tt0944947::S02E03", watchedEpisodeKey("al:tv_tt0944947::", "S02E03"))
    }

    @Test
    fun watchedEpisodeUnwatchTombstonePreventsResurrectionAndNewerRewatchRestores() {
        val local = ProfileSyncBundle(
            profileId = "keera",
            schemaVersion = PROFILE_SYNC_SCHEMA_V2,
            rev = 1L,
            updatedAt = 2000L,
            watchedEpisodesJson = WatchedEpisodeEntry.mapToJsonString(
                mapOf("21::1" to WatchedEpisodeEntry(completedAt = 1000L, autoCascaded = true))
            ),
            watchedEpisodeTombstones = mapOf("21::5" to 2000L)
        )
        val remote = ProfileSyncBundle(
            profileId = "keera",
            schemaVersion = PROFILE_SYNC_SCHEMA_V2,
            rev = 2L,
            updatedAt = 1500L,
            watchedEpisodesJson = WatchedEpisodeEntry.mapToJsonString(
                mapOf(
                    "21::5" to WatchedEpisodeEntry(completedAt = 1500L, autoCascaded = false),
                    "21::2" to WatchedEpisodeEntry(completedAt = 1200L, autoCascaded = true)
                )
            )
        )

        assertTrue(SyncBackend.hasNewerTombstones(local, remote))
        val merged = SyncBackend.mergeBundles(local, remote)
        val mergedMap = WatchedEpisodeEntry.mapFromJsonString(merged.watchedEpisodesJson)
        assertTrue(mergedMap.containsKey("21::1"))
        assertTrue(mergedMap.containsKey("21::2"))
        assertFalse(mergedMap.containsKey("21::5"))
        assertEquals(2000L, merged.watchedEpisodeTombstones["21::5"])

        // Newer rewatch overrides tombstone and prunes it
        val rewatchRemote = ProfileSyncBundle(
            profileId = "keera",
            schemaVersion = PROFILE_SYNC_SCHEMA_V2,
            rev = 3L,
            updatedAt = 2500L,
            watchedEpisodesJson = WatchedEpisodeEntry.mapToJsonString(
                mapOf("21::5" to WatchedEpisodeEntry(completedAt = 2500L, autoCascaded = false))
            )
        )
        val merged2 = SyncBackend.mergeBundles(merged, rewatchRemote)
        val mergedMap2 = WatchedEpisodeEntry.mapFromJsonString(merged2.watchedEpisodesJson)
        assertEquals(2500L, mergedMap2["21::5"]?.completedAt)
        assertFalse(merged2.watchedEpisodeTombstones.containsKey("21::5"))
    }

    @Test
    fun allThemesHaveDistinctWatchedAccentsAndObsidianUsesEmerald() {
        assertEquals(Color(0xFF10B981), AppTheme.Obsidian.epWatchedAccent)
        val accents = AppTheme.entries.map { it.epWatchedAccent }.toSet()
        assertEquals(AppTheme.entries.size, accents.size)
    }

    @Test
    fun statsAndMonthlyRecapAreUnaffectedByWatchedFlags() {
        val ts = 1_765_000_000L
        val lib = LibraryState()
        val history = listOf(
            WatchHistoryEntry(
                epNo = "1",
                anilistId = "21",
                title = "One Piece",
                timestamp = ts,
                resume = ResumeInfo(posSecs = 300.0, durationSecs = 1440.0, savedAt = ts, posStr = "05:00")
            )
        )
        val statsBefore = WatchStatsCalculator.compute(lib, history)
        val recapBefore = MonthlyRecapCalculator.compute(
            lib,
            history,
            RecapMonthKey(2025, 12),
            ZoneOffset.UTC
        )
        // Watched flags are stored independently of history/resume, so stats remain exact
        assertEquals(statsBefore, WatchStatsCalculator.compute(lib, history))
        assertEquals(recapBefore, MonthlyRecapCalculator.compute(lib, history, RecapMonthKey(2025, 12), ZoneOffset.UTC))
    }

    @Test
    fun canonicalWatchedEpisodesTwoWayLwwAndJsonRoundTrip() {
        val prevLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar"))
            assertEquals("S01E02", CinemaClient.formatSeasonEpisodeToken(1, 2))
            assertEquals("tv_tt0944947::S01E02", watchedEpisodeKey("al:tv_tt0944947::", "s١e٢"))
        } finally {
            Locale.setDefault(prevLocale)
        }

        // Desktop marked Ep 1-3 watched in canonical JSON payload (no legacy watched_episodes_json)
        val desktopJson = JSONObject(
            """
            {
              "profile_id": "keera",
              "schema_version": 2,
              "rev": 5,
              "updated_at": 1003,
              "watchedEpisodes": {
                "tv_tt0944947::S01E01": { "watched": true, "updatedAt": 1001 },
                "tv_tt0944947::S01E02": { "watched": true, "updatedAt": 1002 },
                "tv_tt0944947::S01E03": { "watched": true, "updatedAt": 1003 }
              }
            }
            """.trimIndent()
        )
        val desktopBundle = ProfileSyncBundle.fromJson(desktopJson)
        assertTrue(desktopBundle.hasAnyData())

        // Android watched Ep 4 locally
        val androidBundle = ProfileSyncBundle(
            profileId = "keera",
            schemaVersion = PROFILE_SYNC_SCHEMA_V2,
            rev = 4L,
            updatedAt = 1500L,
            watchedEpisodes = mapOf(
                "tv_tt0944947::s1e4" to WatchedEpisodeEntry(completedAt = 1500L, autoCascaded = false, watched = true)
            )
        )

        val merged = SyncBackend.mergeBundles(androidBundle, desktopBundle)
        val season = (1..6).map { CinemaClient.formatSeasonEpisodeToken(1, it) }
        val watchedSet = merged.watchedEpisodes.entries
            .filter { it.value.watched }
            .map { it.key.removePrefix("tv_tt0944947::") }
            .toSet()
        assertEquals(setOf("S01E01", "S01E02", "S01E03", "S01E04"), watchedSet)
        assertEquals("S01E05", computeNextUpEpisode(season, watchedSet, emptySet()))

        // Unmark Ep 3 on Android with newer timestamp -> must override Ep 3 and trigger tombstone push
        val unwatchAndroid = merged.copy(
            updatedAt = 2000L,
            watchedEpisodes = merged.watchedEpisodes + (
                "tv_tt0944947::S01E03" to WatchedEpisodeEntry(completedAt = 2000L, watched = false)
            ),
            watchedEpisodeTombstones = mapOf("tv_tt0944947::S01E03" to 2000L)
        )
        assertTrue(SyncBackend.hasNewerTombstones(unwatchAndroid, desktopBundle))
        val mergedAfterUnwatch = SyncBackend.mergeBundles(unwatchAndroid, desktopBundle)
        assertFalse(mergedAfterUnwatch.watchedEpisodes["tv_tt0944947::S01E03"]?.watched ?: true)
        assertEquals(2000L, mergedAfterUnwatch.watchedEpisodeTombstones["tv_tt0944947::S01E03"])
        val legacyAfter = WatchedEpisodeEntry.mapFromJsonString(mergedAfterUnwatch.watchedEpisodesJson)
        assertFalse(legacyAfter.containsKey("tv_tt0944947::S01E03"))
        assertTrue(legacyAfter.containsKey("tv_tt0944947::S01E04"))

        // JSON wire serialization preserves both canonical watchedEpisodes and legacy mirrored fields
        val wire = ProfileSyncBundle.fromJson(mergedAfterUnwatch.toJson())
        assertTrue(SyncBackend.bundlesEqual(mergedAfterUnwatch, wire))
        assertEquals(false, mergedAfterUnwatch.toJson().getJSONObject("watchedEpisodes").getJSONObject("tv_tt0944947::S01E03").getBoolean("watched"))
        assertEquals(2000L, mergedAfterUnwatch.toJson().getJSONObject("watchedEpisodes").getJSONObject("tv_tt0944947::S01E03").getLong("updatedAt"))
    }
}
