package com.anigui.app

import com.anigui.app.data.AnimeCollection
import com.anigui.app.data.AnimeSearchResult
import com.anigui.app.data.HiddenCwEntry
import com.anigui.app.data.LibraryState
import com.anigui.app.data.PROFILE_SYNC_SCHEMA_V2
import com.anigui.app.data.ProfileSyncBundle
import com.anigui.app.data.StatusList
import com.anigui.app.data.Store
import com.anigui.app.data.SyncBackend
import com.anigui.app.data.TimestampBookmark
import com.anigui.app.data.nowUnix
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncAntiResurrectionTest {

    @Test
    fun cwDeletionSurvivesThrottledWindowAndConflictMerge() {
        val now = nowUnix()
        val watchTs = now - 300L
        val delTs = now - 100L
        val confName = "al_167152_ep_4.conf"
        val hstsLine = "4\tal:167152\tSolo Leveling\t$watchTs\n"

        val localHiddenObj = JSONObject().put(
            "167152",
            HiddenCwEntry(epNo = "4", historyTimestamp = watchTs, hiddenAt = delTs).toJson()
        )
        val local = ProfileSyncBundle(
            profileId = "u1",
            schemaVersion = PROFILE_SYNC_SCHEMA_V2,
            rev = 1L,
            updatedAt = delTs,
            libraryJson = LibraryState().toJsonString(),
            aniHsts = hstsLine,
            cwHiddenJson = localHiddenObj.toString(),
            resumeFiles = emptyMap(),
            resumeTombstones = mapOf(confName to delTs),
            deletedContinueWatching = mapOf("167152" to delTs),
            historyTombstones = emptyMap()
        )

        // Simulate a 409 conflict remote state carrying the resume at the SAME timestamp (delTs)
        val staleConf = "pos=420.00\nduration=1440.00\nsaved_at=$delTs\npos_str=07:00\n"
        val remote = ProfileSyncBundle(
            profileId = "u1",
            schemaVersion = PROFILE_SYNC_SCHEMA_V2,
            rev = 2L,
            updatedAt = delTs,
            libraryJson = LibraryState().toJsonString(),
            aniHsts = hstsLine,
            cwHiddenJson = null,
            resumeFiles = mapOf(confName to staleConf),
            resumeTombstones = emptyMap(),
            deletedContinueWatching = emptyMap(),
            historyTombstones = emptyMap()
        )

        val merged = SyncBackend.mergeBundles(local, remote, nowSec = now)
        assertFalse(merged.resumeFiles.containsKey(confName))
        assertEquals(delTs, merged.deletedContinueWatching["167152"])
        assertEquals(delTs, merged.resumeTombstones[confName])

        val hiddenJson = JSONObject(merged.cwHiddenJson ?: "{}")
        val hiddenEntry = HiddenCwEntry.fromJson(hiddenJson.getJSONObject("167152"))
        assertTrue(hiddenEntry.effectiveHiddenAt() >= delTs)
    }

    @Test
    fun cwRewatchWithNewerTimestampRestoresDeletedItem() {
        val now = nowUnix()
        val delTs = now - 200L
        val rewatchTs = now - 20L
        val localHiddenObj = JSONObject().put(
            "167152",
            HiddenCwEntry(epNo = "4", historyTimestamp = now - 300L, hiddenAt = delTs).toJson()
        )
        val local = ProfileSyncBundle(
            profileId = "u1",
            schemaVersion = PROFILE_SYNC_SCHEMA_V2,
            rev = 2L,
            updatedAt = delTs,
            libraryJson = LibraryState().toJsonString(),
            aniHsts = "",
            cwHiddenJson = localHiddenObj.toString(),
            resumeFiles = emptyMap(),
            resumeTombstones = mapOf("al_167152_ep_4.conf" to delTs),
            deletedContinueWatching = mapOf("167152" to delTs),
            historyTombstones = emptyMap()
        )

        val remote = ProfileSyncBundle(
            profileId = "u1",
            schemaVersion = PROFILE_SYNC_SCHEMA_V2,
            rev = 3L,
            updatedAt = rewatchTs,
            libraryJson = LibraryState().toJsonString(),
            aniHsts = "5\tal:167152\tSolo Leveling\t$rewatchTs\n",
            cwHiddenJson = null,
            resumeFiles = mapOf(
                "al_167152_ep_5.conf" to "pos=180.00\nduration=1440.00\nsaved_at=$rewatchTs\npos_str=03:00\n"
            ),
            resumeTombstones = emptyMap(),
            deletedContinueWatching = emptyMap(),
            historyTombstones = emptyMap()
        )

        val merged = SyncBackend.mergeBundles(local, remote, nowSec = now)
        assertTrue(merged.resumeFiles.containsKey("al_167152_ep_5.conf"))
        assertFalse(merged.deletedContinueWatching.containsKey("167152"))
        val hiddenJson = JSONObject(merged.cwHiddenJson ?: "{}")
        assertFalse(hiddenJson.has("167152"))
    }

    @Test
    fun syncTombstonesOlderThanThirtyDaysArePruned() {
        val now = 1_800_000_000L
        val thirtyDays = 30L * 86_400L
        val stale = now - thirtyDays - 120L
        val fresh = now - 60L

        val local = ProfileSyncBundle(
            profileId = "u1",
            schemaVersion = PROFILE_SYNC_SCHEMA_V2,
            rev = 1L,
            updatedAt = now,
            libraryJson = LibraryState().toJsonString(),
            aniHsts = "",
            cwHiddenJson = null,
            resumeFiles = emptyMap(),
            resumeTombstones = mapOf("al_1_ep_1.conf" to stale, "al_2_ep_1.conf" to fresh),
            deletedContinueWatching = mapOf("1" to stale, "2" to fresh),
            historyTombstones = mapOf("10" to stale, "20" to fresh)
        )
        val remote = local.copy(
            resumeTombstones = emptyMap(),
            deletedContinueWatching = emptyMap(),
            historyTombstones = emptyMap()
        )

        val merged = SyncBackend.mergeBundles(local, remote, nowSec = now)
        assertFalse(merged.resumeTombstones.containsKey("al_1_ep_1.conf"))
        assertEquals(fresh, merged.resumeTombstones["al_2_ep_1.conf"])
        assertFalse(merged.deletedContinueWatching.containsKey("1"))
        assertEquals(fresh, merged.deletedContinueWatching["2"])
        assertFalse(merged.historyTombstones.containsKey("10"))
        assertEquals(fresh, merged.historyTombstones["20"])
    }

    @Test
    fun sameSecondLibraryRemovalWinsOverStaleRemoteEntry() {
        val ts = nowUnix()
        val watchingId = "watching"
        val local = LibraryState(
            statusLists = LibraryState.defaultStatusLists(),
            statusTombstones = mapOf("167152" to ts)
        )
        val remoteLists = LibraryState.defaultStatusLists().map { list ->
            if (list.id == watchingId) {
                list.copy(
                    items = listOf("167152"),
                    updatedAt = ts,
                    itemUpdatedAt = mapOf("167152" to ts)
                )
            } else {
                list
            }
        }
        val remote = LibraryState(
            statusLists = remoteLists,
            statusTombstones = emptyMap()
        )
        val merged = SyncBackend.mergeLibraries(local, remote)
        val watching = merged.statusLists.first { it.id == watchingId }
        assertFalse(watching.items.contains("167152"))
        assertEquals(ts, merged.statusTombstones["167152"])
    }

    @Test
    fun parseResumeFilenameExtractsCleanAnilistId() {
        assertEquals("167152", Store.parseResumeFilenameAnimeId("al_167152_ep_4.conf"))
        assertEquals(null, Store.parseResumeFilenameAnimeId("local_show_ep_1.conf"))
        assertEquals(null, Store.parseResumeFilenameAnimeId("al_167152_ep_4.txt"))
    }

    @Test
    fun animeSearchResultUsesCanonicalScoreAndTotalEpisodesAndNullsBlanks() {
        val item = AnimeSearchResult(
            animeId = "167152::",
            anilistId = "167152",
            title = "Solo Leveling",
            englishTitle = "",
            romajiTitle = "",
            format = "",
            averageScore = 88,
            episodesCount = 12,
            description = ""
        )
        val json = item.toJson()
        assertEquals(88, json.getInt("score"))
        assertEquals(12, json.getInt("total_episodes"))
        assertTrue(json.isNull("english_title"))
        assertTrue(json.isNull("romaji_title"))
        assertTrue(json.isNull("format"))
        assertTrue(json.isNull("description"))

        val legacyJson = JSONObject()
            .put("anime_id", "21::")
            .put("anilist_id", "21")
            .put("title", "One Piece")
            .put("average_score", 90)
            .put("episodes_count", 1100)
        val parsed = AnimeSearchResult.fromJson(legacyJson)
        assertEquals(90, parsed.averageScore)
        assertEquals(1100, parsed.episodesCount)
    }

    @Test
    fun bundlesEqualAndHasNewerTombstonesHandleFormattingAndTimestamps() {
        val lib = LibraryState(
            statusTombstones = mapOf("21" to 100L)
        )
        val a = ProfileSyncBundle(
            profileId = "keera",
            schemaVersion = PROFILE_SYNC_SCHEMA_V2,
            rev = 1L,
            updatedAt = 100L,
            libraryJson = lib.toJsonString(),
            aniHsts = "1\tal:21\tOne Piece\t100\n",
            cwHiddenJson = """{"99":{"ep_no":"1","history_timestamp":50,"hidden_at":60}}""",
            resumeFiles = emptyMap(),
            resumeTombstones = mapOf("al_1_ep_1.conf" to 100L),
            deletedContinueWatching = mapOf("1" to 100L),
            historyTombstones = mapOf("2" to 100L)
        )
        val b = a.copy(
            aniHsts = "1\tal:21\tOne Piece\t100",
            cwHiddenJson = "{\n  \"99\": {\n    \"hidden_at\": 60,\n    \"history_timestamp\": 50,\n    \"ep_no\": \"1\"\n  }\n}"
        )
        assertTrue(SyncBackend.bundlesEqual(a, b))
        assertFalse(SyncBackend.hasNewerTombstones(a, b))

        val newerLib = lib.copy(statusTombstones = mapOf("21" to 105L))
        val c = a.copy(libraryJson = newerLib.toJsonString())
        assertTrue(SyncBackend.hasNewerTombstones(c, b))
    }

    @Test
    fun deletedDefaultCollectionStaysDeletedInMergeLibraries() {
        val ts = nowUnix()
        val local = LibraryState(
            collections = listOf(AnimeCollection("best_animation", "Best Animation")),
            deletedCollectionIds = mapOf("favorites" to ts)
        )
        val remote = LibraryState(
            collections = LibraryState.defaultCollections(),
            deletedCollectionIds = emptyMap()
        )
        val merged = SyncBackend.mergeLibraries(local, remote)
        assertFalse(merged.collections.any { it.id == "favorites" })
        assertTrue(merged.collections.any { it.id == "best_animation" })
    }

    @Test
    fun privacyFlagsMergeIndependentlyFromRenamesAndTriggerImmediateSync() {
        val ts = nowUnix()
        val local = LibraryState(
            statusLists = listOf(
                StatusList("watching", "Watching", isDefault = true, visibleToFriends = false, privacyUpdatedAt = ts + 50L),
                StatusList("completed", "Completed", isDefault = true, visibleToFriends = true, privacyUpdatedAt = 10L),
                StatusList("plan_to_watch", "Plan to Watch", isDefault = true, visibleToFriends = true, privacyUpdatedAt = 0L)
            ),
            collections = listOf(
                AnimeCollection("favorites", "Renamed Favorites", updatedAt = ts + 100L, visibleToFriends = true, privacyUpdatedAt = 10L)
            )
        )
        val remote = LibraryState(
            statusLists = listOf(
                StatusList("watching", "Watching", isDefault = true, visibleToFriends = true, privacyUpdatedAt = 10L),
                StatusList("completed", "Completed", isDefault = true, visibleToFriends = true, privacyUpdatedAt = 10L),
                StatusList("plan_to_watch", "Plan to Watch", isDefault = true, visibleToFriends = true, privacyUpdatedAt = 0L)
            ),
            collections = listOf(
                AnimeCollection("favorites", "Favorites", updatedAt = 10L, visibleToFriends = false, privacyUpdatedAt = ts + 80L)
            )
        )
        val merged = SyncBackend.mergeLibraries(local, remote)
        assertFalse(merged.statusLists.first { it.id == "watching" }.visibleToFriends)
        val mergedFav = merged.collections.first { it.id == "favorites" }
        assertEquals("Renamed Favorites", mergedFav.name)
        assertFalse(mergedFav.visibleToFriends)

        val remoteBundle = ProfileSyncBundle(
            profileId = "keera",
            schemaVersion = PROFILE_SYNC_SCHEMA_V2,
            rev = 1L,
            updatedAt = ts,
            libraryJson = remote.toJsonString()
        )
        val localBundle = remoteBundle.copy(libraryJson = local.toJsonString())
        assertTrue(SyncBackend.hasNewerTombstones(localBundle, remoteBundle))
    }

    @Test
    fun deletedBookmarkStaysDeletedAcrossMergeAndNewerEditWins() {
        val now = nowUnix()
        val delTs = now - 50L
        val keepBm = TimestampBookmark(
            id = "bm_keep",
            mediaId = "al:21",
            animeId = "21",
            mediaType = "anime",
            title = "One Piece",
            episodeLabel = "الحلقة 1015",
            episodeNumber = "1015",
            timestampSec = 1000L,
            note = "Gear 5",
            createdAt = now - 300L,
            updatedAt = now - 100L
        )
        val deletedBm = TimestampBookmark(
            id = "bm_del",
            mediaId = "al:1",
            animeId = "1",
            mediaType = "anime",
            title = "Cowboy Bebop",
            episodeLabel = "الحلقة 5",
            episodeNumber = "5",
            timestampSec = 320L,
            note = "Rain",
            createdAt = now - 400L,
            updatedAt = delTs - 10L
        )
        val local = ProfileSyncBundle(
            profileId = "keera",
            schemaVersion = PROFILE_SYNC_SCHEMA_V2,
            rev = 2L,
            updatedAt = delTs,
            libraryJson = LibraryState().toJsonString(),
            bookmarksJson = TimestampBookmark.listToJsonString(listOf(keepBm)),
            bookmarkTombstones = mapOf("bm_del" to delTs)
        )
        val remote = ProfileSyncBundle(
            profileId = "keera",
            schemaVersion = PROFILE_SYNC_SCHEMA_V2,
            rev = 3L,
            updatedAt = delTs,
            libraryJson = LibraryState().toJsonString(),
            bookmarksJson = TimestampBookmark.listToJsonString(
                listOf(keepBm.copy(note = "Edited later", updatedAt = now - 20L), deletedBm)
            ),
            bookmarkTombstones = emptyMap()
        )
        assertTrue(SyncBackend.hasNewerTombstones(local, remote))
        val merged = SyncBackend.mergeBundles(local, remote, nowSec = now)
        val mergedList = TimestampBookmark.listFromJsonString(merged.bookmarksJson)
        assertEquals(1, mergedList.size)
        assertEquals("bm_keep", mergedList.first().id)
        assertEquals("Edited later", mergedList.first().note)
        assertEquals(delTs, merged.bookmarkTombstones["bm_del"])
    }
}
