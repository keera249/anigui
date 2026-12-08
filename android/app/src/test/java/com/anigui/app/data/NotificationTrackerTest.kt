package com.anigui.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationTrackerTest {

    private fun makeAlert(
        anilistId: String,
        latestEp: String,
        hasNew: Boolean = true,
        airedAtUnix: Long = 1_700_000_000L
    ): LatestEpisodeAlert = LatestEpisodeAlert(
        anilistId = anilistId,
        anime = AnimeSearchResult(
            animeId = "$anilistId::miruro",
            anilistId = anilistId,
            title = "Anime $anilistId"
        ),
        latestEp = latestEp,
        totalEpisodes = latestEp.toDoubleOrNull()?.toInt() ?: 1,
        watchedEp = if (hasNew) null else latestEp,
        hasNew = hasNew,
        airedAtUnix = airedAtUnix
    )

    @Test
    fun firstRunSeedsWithoutNotifying() {
        val now = 1_700_000_100L
        val alerts = listOf(
            makeAlert("101", "5", hasNew = true, airedAtUnix = now - 60),
            makeAlert("202", "12", hasNew = false, airedAtUnix = now - 120)
        )
        val eval = EpisodeNotificationTracker.evaluateEpisodes(
            previous = NotifiedEpisodesState(seeded = false),
            currentAlerts = alerts,
            nowUnix = now
        )
        assertTrue(eval.toNotify.isEmpty())
        assertTrue(eval.nextState.seeded)
        assertEquals("5", eval.nextState.entries["101"]?.latestEp)
        assertEquals("12", eval.nextState.entries["202"]?.latestEp)
    }

    @Test
    fun notifiesForBrandNewAnimeAndNewerEpisodeOnlyWhenUnwatched() {
        val now = 1_700_000_200L
        val seeded = NotifiedEpisodesState(
            seeded = true,
            entries = mapOf(
                "101" to NotifiedEpisodeRecord("11", now - 3600),
                "202" to NotifiedEpisodeRecord("4", now - 7200)
            )
        )
        val current = listOf(
            // Newer episode & unwatched -> notify
            makeAlert("101", "12", hasNew = true, airedAtUnix = now - 10),
            // Newer episode, but user already watched it -> do NOT notify
            makeAlert("202", "5", hasNew = false, airedAtUnix = now - 20),
            // Newly appeared anime in Latest Episodes & unwatched -> notify
            makeAlert("303", "1", hasNew = true, airedAtUnix = now - 5)
        )
        val eval = EpisodeNotificationTracker.evaluateEpisodes(seeded, current, now)
        assertEquals(listOf("101", "303"), eval.toNotify.map { it.anilistId })

        // Re-running with the same alerts must not emit duplicate notifications
        val repeatEval = EpisodeNotificationTracker.evaluateEpisodes(eval.nextState, current, now + 60)
        assertTrue(repeatEval.toNotify.isEmpty())
    }

    @Test
    fun supportsFractionalAndNonNumericEpisodeLabels() {
        val now = 1_700_000_500L
        assertTrue(EpisodeNotificationTracker.isEpisodeNewer("12.5", "12"))
        assertFalse(EpisodeNotificationTracker.isEpisodeNewer("12", "12.5"))
        assertTrue(
            EpisodeNotificationTracker.isEpisodeNewer(
                candidateEp = "Special",
                previousEp = "12",
                candidateAiredAt = now,
                previousAiredAt = now - 100
            )
        )
        assertFalse(
            EpisodeNotificationTracker.isEpisodeNewer(
                candidateEp = "Special",
                previousEp = "Special",
                candidateAiredAt = now,
                previousAiredAt = now - 100
            )
        )
    }

    @Test
    fun notifiesForNewerAppUpdateOncePerVersion() {
        assertTrue(
            EpisodeNotificationTracker.shouldNotifyUpdate(
                remoteVersion = "2.0.1",
                currentInstalledVersion = "2.0.0",
                lastNotifiedVersion = ""
            )
        )
        assertFalse(
            EpisodeNotificationTracker.shouldNotifyUpdate(
                remoteVersion = "2.0.1",
                currentInstalledVersion = "2.0.0",
                lastNotifiedVersion = "2.0.1"
            )
        )
        assertTrue(
            EpisodeNotificationTracker.shouldNotifyUpdate(
                remoteVersion = "2.0.2",
                currentInstalledVersion = "2.0.0",
                lastNotifiedVersion = "2.0.1"
            )
        )
        assertFalse(
            EpisodeNotificationTracker.shouldNotifyUpdate(
                remoteVersion = "2.0.0",
                currentInstalledVersion = "2.0.0",
                lastNotifiedVersion = ""
            )
        )
    }

    @Test
    fun appSettingsNotificationFlagsRoundTripAndDefaultTrue() {
        val disabled = AppSettings(
            notifyNewEpisodes = false,
            notifyAppUpdates = false,
            notifySocial = false
        )
        val parsed = AppSettings.fromJson(disabled.toJson())
        assertFalse(parsed.notifyNewEpisodes)
        assertFalse(parsed.notifyAppUpdates)
        assertFalse(parsed.notifySocial)

        // Legacy settings JSON without notification keys should default to enabled (true)
        val legacyJson = org.json.JSONObject().put("mode", "Sub")
        val legacyParsed = AppSettings.fromJson(legacyJson)
        assertTrue(legacyParsed.notifyNewEpisodes)
        assertTrue(legacyParsed.notifyAppUpdates)
        assertTrue(legacyParsed.notifySocial)
    }

    @Test
    fun socialTrackerFirstRunSeedsWithoutNotifying() {
        val now = 1_700_000_100L
        val inbox = SocialInboxPayload(
            incomingRequests = listOf(FriendRequestItem(11L, "alice", "Alice", createdAt = now - 60)),
            outgoingRequests = listOf(FriendRequestItem(12L, "Bob", "Bob", createdAt = now - 30)),
            recommendations = listOf(
                RecommendationItem(21L, "charlie", "Charlie", mediaId = "100", mediaType = "anime", title = "Frieren", isRead = false, createdAt = now - 20)
            ),
            watchInvites = listOf(
                WatchInviteItem(31L, "room1", "charlie", "Charlie", mediaId = "100", mediaType = "anime", title = "Frieren", createdAt = now - 10, expiresAt = now + 600)
            )
        )
        val eval = SocialNotificationTracker.evaluate(
            previous = NotifiedSocialState(seeded = false),
            inbox = inbox,
            nowUnix = now
        )
        assertFalse(eval.hasAnyNotifications)
        assertTrue(eval.nextState.seeded)
        assertTrue(eval.nextState.friendRequestIds.containsKey(11L))
        assertTrue(eval.nextState.recommendationIds.containsKey(21L))
        assertTrue(eval.nextState.watchInviteIds.containsKey(31L))
        assertTrue(eval.nextState.outgoingRequestUserIds.containsKey("bob"))
    }

    @Test
    fun socialTrackerNotifiesNewFriendRequestsRecommendationsWatchInvitesAndAcceptedRequestsOnce() {
        val now = 1_700_001_000L
        val initialInbox = SocialInboxPayload(
            outgoingRequests = listOf(FriendRequestItem(10L, "Bob", "Bob", createdAt = now - 120))
        )
        val seeded = SocialNotificationTracker.evaluate(
            previous = NotifiedSocialState(seeded = false),
            inbox = initialInbox,
            nowUnix = now - 60
        ).nextState

        val updatedInbox = SocialInboxPayload(
            friends = listOf(FriendUser("bob", "Bob")),
            incomingRequests = listOf(FriendRequestItem(51L, "alice", "Alice", createdAt = now)),
            recommendations = listOf(
                RecommendationItem(61L, "bob", "Bob", mediaId = "200", mediaType = "anime", title = "Dandadan", note = "Peak!", isRead = false, createdAt = now)
            ),
            watchInvites = listOf(
                WatchInviteItem(71L, "room_xyz", "bob", "Bob", mediaId = "200", mediaType = "anime", title = "Dandadan", createdAt = now, expiresAt = now + 300)
            )
        )
        val eval = SocialNotificationTracker.evaluate(seeded, updatedInbox, activeRoomId = null, nowUnix = now)
        assertEquals(listOf(51L), eval.newFriendRequests.map { it.friendshipId })
        assertEquals(listOf("bob"), eval.acceptedFriends.map { it.id })
        assertEquals(listOf(61L), eval.newRecommendations.map { it.id })
        assertEquals(listOf(71L), eval.newWatchInvites.map { it.id })

        // Re-running with identical inbox must not emit duplicate notifications
        val repeat = SocialNotificationTracker.evaluate(eval.nextState, updatedInbox, activeRoomId = null, nowUnix = now + 15)
        assertFalse(repeat.hasAnyNotifications)
    }

    @Test
    fun socialTrackerSkipsReadRecommendationsExpiredInvitesAndActiveRoomInvites() {
        val now = 1_700_002_000L
        val seeded = NotifiedSocialState(seeded = true)
        val inbox = SocialInboxPayload(
            recommendations = listOf(
                RecommendationItem(81L, "a", "A", mediaId = "1", mediaType = "anime", title = "Read One", isRead = true, createdAt = now),
                RecommendationItem(82L, "a", "A", mediaId = "2", mediaType = "movie", title = "Unread Movie", isRead = false, createdAt = now)
            ),
            watchInvites = listOf(
                WatchInviteItem(91L, "room_active", "a", "A", mediaId = "1", mediaType = "anime", title = "Active Room", expiresAt = now + 300),
                WatchInviteItem(92L, "room_expired", "a", "A", mediaId = "2", mediaType = "anime", title = "Expired Room", expiresAt = now - 5),
                WatchInviteItem(93L, "room_other", "a", "A", mediaId = "3", mediaType = "series", title = "New Invite", expiresAt = now + 300)
            )
        )
        val eval = SocialNotificationTracker.evaluate(seeded, inbox, activeRoomId = "room_active", nowUnix = now)
        assertEquals(listOf(82L), eval.newRecommendations.map { it.id })
        assertEquals(listOf(93L), eval.newWatchInvites.map { it.id })
        assertFalse(eval.nextState.watchInviteIds.containsKey(92L))
    }

    @Test
    fun socialTrackerRetainsActiveOldIdsAndPrunesRemovedOldIds() {
        val now = 1_700_000_000L + 40L * 86400L
        val oldTs = 1_700_000_000L
        val prev = NotifiedSocialState(
            seeded = true,
            friendRequestIds = mapOf(1L to oldTs, 2L to oldTs),
            recommendationIds = mapOf(10L to oldTs, 20L to oldTs),
            watchInviteIds = mapOf(100L to oldTs, 200L to oldTs),
            notifiedAcceptedFriendIds = mapOf("keep_friend" to oldTs, "old_friend" to oldTs)
        )
        val inbox = SocialInboxPayload(
            friends = listOf(FriendUser("keep_friend", "Keep Friend")),
            incomingRequests = listOf(FriendRequestItem(1L, "req1", "Req 1", createdAt = oldTs)),
            recommendations = listOf(RecommendationItem(10L, "u", "U", mediaId = "1", mediaType = "anime", title = "Old Still Here", isRead = false, createdAt = oldTs)),
            watchInvites = listOf(WatchInviteItem(100L, "r1", "u", "U", mediaId = "1", mediaType = "anime", title = "Invite Still Active", expiresAt = now + 600))
        )
        val eval = SocialNotificationTracker.evaluate(prev, inbox, nowUnix = now)
        assertFalse(eval.hasAnyNotifications)
        assertTrue(eval.nextState.friendRequestIds.containsKey(1L))
        assertFalse(eval.nextState.friendRequestIds.containsKey(2L))
        assertTrue(eval.nextState.recommendationIds.containsKey(10L))
        assertFalse(eval.nextState.recommendationIds.containsKey(20L))
        assertTrue(eval.nextState.watchInviteIds.containsKey(100L))
        assertFalse(eval.nextState.watchInviteIds.containsKey(200L))
        assertTrue(eval.nextState.notifiedAcceptedFriendIds.containsKey("keep_friend"))
        assertFalse(eval.nextState.notifiedAcceptedFriendIds.containsKey("old_friend"))
    }

    @Test
    fun notifiedSocialStateJsonRoundTrip() {
        val state = NotifiedSocialState(
            seeded = true,
            friendRequestIds = mapOf(1L to 111L),
            recommendationIds = mapOf(2L to 222L),
            watchInviteIds = mapOf(3L to 333L),
            outgoingRequestUserIds = mapOf("alice" to 444L),
            notifiedAcceptedFriendIds = mapOf("bob" to 555L)
        )
        val parsed = NotifiedSocialState.fromJson(state.toJson())
        assertEquals(state, parsed)
    }
}
