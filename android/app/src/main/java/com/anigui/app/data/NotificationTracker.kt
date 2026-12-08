package com.anigui.app.data

import org.json.JSONObject

data class NotifiedEpisodeRecord(
    val latestEp: String,
    val airedAtUnix: Long
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("latest_ep", latestEp)
        put("aired_at_unix", airedAtUnix)
    }

    companion object {
        fun fromJson(o: JSONObject?): NotifiedEpisodeRecord? {
            if (o == null) return null
            val ep = o.optString("latest_ep", "").trim()
            if (ep.isBlank()) return null
            return NotifiedEpisodeRecord(
                latestEp = ep,
                airedAtUnix = o.optLong("aired_at_unix", 0L)
            )
        }
    }
}

data class NotifiedEpisodesState(
    val seeded: Boolean = false,
    val entries: Map<String, NotifiedEpisodeRecord> = emptyMap()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("version", 1)
        put("seeded", seeded)
        put(
            "entries",
            JSONObject().apply {
                entries.toSortedMap().forEach { (k, v) -> put(k, v.toJson()) }
            }
        )
    }

    companion object {
        fun fromJson(o: JSONObject?): NotifiedEpisodesState {
            if (o == null) return NotifiedEpisodesState()
            val seeded = o.optBoolean("seeded", false)
            val entriesObj = o.optJSONObject("entries")
            val map = linkedMapOf<String, NotifiedEpisodeRecord>()
            if (entriesObj != null) {
                val keys = entriesObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next().trim()
                    if (k.isBlank()) continue
                    val rec = NotifiedEpisodeRecord.fromJson(entriesObj.optJSONObject(k))
                    if (rec != null) map[k] = rec
                }
            }
            return NotifiedEpisodesState(seeded = seeded, entries = map)
        }
    }
}

data class EpisodeNotificationEval(
    val toNotify: List<LatestEpisodeAlert>,
    val nextState: NotifiedEpisodesState
)

data class UpdateNotificationState(
    val lastNotifiedVersion: String = "",
    val lastCheckedAt: Long = 0L
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("version", 1)
        put("last_notified_version", lastNotifiedVersion)
        put("last_checked_at", lastCheckedAt)
    }

    companion object {
        fun fromJson(o: JSONObject?): UpdateNotificationState {
            if (o == null) return UpdateNotificationState()
            return UpdateNotificationState(
                lastNotifiedVersion = o.optString("last_notified_version", "").trim(),
                lastCheckedAt = o.optLong("last_checked_at", 0L)
            )
        }
    }
}

object EpisodeNotificationTracker {
    private const val RETENTION_SECS = 30L * 86400L

    fun isEpisodeNewer(
        candidateEp: String,
        previousEp: String,
        candidateAiredAt: Long = 0L,
        previousAiredAt: Long = 0L
    ): Boolean {
        val candNum = candidateEp.trim().toDoubleOrNull()
        val prevNum = previousEp.trim().toDoubleOrNull()
        if (candNum != null && prevNum != null) {
            return candNum > prevNum
        }
        return candidateEp.trim() != previousEp.trim() && candidateAiredAt > previousAiredAt
    }

    /**
     * Evaluates current personal Latest Episodes alerts against the persisted notification state.
     * On first run (when [previous].seeded is false), records current alerts silently without
     * returning notifications so existing episodes don't spam the user.
     */
    fun evaluateEpisodes(
        previous: NotifiedEpisodesState,
        currentAlerts: List<LatestEpisodeAlert>,
        nowUnix: Long
    ): EpisodeNotificationEval {
        val merged = previous.entries
            .filterValues { (nowUnix - it.airedAtUnix) <= RETENTION_SECS }
            .toMutableMap()

        if (!previous.seeded) {
            for (alert in currentAlerts) {
                merged[alert.anilistId] = NotifiedEpisodeRecord(
                    latestEp = alert.latestEp,
                    airedAtUnix = alert.airedAtUnix
                )
            }
            return EpisodeNotificationEval(
                toNotify = emptyList(),
                nextState = NotifiedEpisodesState(seeded = true, entries = merged)
            )
        }

        val toNotify = mutableListOf<LatestEpisodeAlert>()
        for (alert in currentAlerts) {
            val prev = merged[alert.anilistId]
            val isNewer = prev == null || isEpisodeNewer(
                candidateEp = alert.latestEp,
                previousEp = prev.latestEp,
                candidateAiredAt = alert.airedAtUnix,
                previousAiredAt = prev.airedAtUnix
            )
            if (alert.hasNew && isNewer) {
                toNotify.add(alert)
            }
            if (prev == null || isNewer || alert.airedAtUnix > prev.airedAtUnix) {
                merged[alert.anilistId] = NotifiedEpisodeRecord(
                    latestEp = alert.latestEp,
                    airedAtUnix = alert.airedAtUnix
                )
            }
        }
        return EpisodeNotificationEval(
            toNotify = toNotify,
            nextState = NotifiedEpisodesState(seeded = true, entries = merged)
        )
    }

    fun shouldNotifyUpdate(
        remoteVersion: String,
        currentInstalledVersion: String,
        lastNotifiedVersion: String
    ): Boolean {
        if (!AppUpdater.isNewerVersion(remoteVersion, currentInstalledVersion)) return false
        return lastNotifiedVersion.isBlank() || AppUpdater.isNewerVersion(remoteVersion, lastNotifiedVersion)
    }
}

data class NotifiedSocialState(
    val seeded: Boolean = false,
    val friendRequestIds: Map<Long, Long> = emptyMap(),
    val recommendationIds: Map<Long, Long> = emptyMap(),
    val watchInviteIds: Map<Long, Long> = emptyMap(),
    val outgoingRequestUserIds: Map<String, Long> = emptyMap(),
    val notifiedAcceptedFriendIds: Map<String, Long> = emptyMap()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("version", 1)
        put("seeded", seeded)
        put("friend_request_ids", longMapToJson(friendRequestIds))
        put("recommendation_ids", longMapToJson(recommendationIds))
        put("watch_invite_ids", longMapToJson(watchInviteIds))
        put("outgoing_request_user_ids", stringMapToJson(outgoingRequestUserIds))
        put("notified_accepted_friend_ids", stringMapToJson(notifiedAcceptedFriendIds))
    }

    companion object {
        private fun longMapToJson(map: Map<Long, Long>): JSONObject = JSONObject().apply {
            map.toSortedMap().forEach { (k, v) -> put(k.toString(), v) }
        }

        private fun stringMapToJson(map: Map<String, Long>): JSONObject = JSONObject().apply {
            map.toSortedMap().forEach { (k, v) -> put(k, v) }
        }

        private fun jsonToLongMap(o: JSONObject?): Map<Long, Long> {
            if (o == null) return emptyMap()
            val out = linkedMapOf<Long, Long>()
            val keys = o.keys()
            while (keys.hasNext()) {
                val raw = keys.next().trim()
                val id = raw.toLongOrNull() ?: continue
                if (id > 0L) out[id] = o.optLong(raw, 0L)
            }
            return out
        }

        private fun jsonToStringMap(o: JSONObject?): Map<String, Long> {
            if (o == null) return emptyMap()
            val out = linkedMapOf<String, Long>()
            val keys = o.keys()
            while (keys.hasNext()) {
                val raw = keys.next().trim().lowercase()
                if (raw.isNotBlank()) out[raw] = o.optLong(raw, 0L)
            }
            return out
        }

        fun fromJson(o: JSONObject?): NotifiedSocialState {
            if (o == null) return NotifiedSocialState()
            return NotifiedSocialState(
                seeded = o.optBoolean("seeded", false),
                friendRequestIds = jsonToLongMap(o.optJSONObject("friend_request_ids")),
                recommendationIds = jsonToLongMap(o.optJSONObject("recommendation_ids")),
                watchInviteIds = jsonToLongMap(o.optJSONObject("watch_invite_ids")),
                outgoingRequestUserIds = jsonToStringMap(o.optJSONObject("outgoing_request_user_ids")),
                notifiedAcceptedFriendIds = jsonToStringMap(o.optJSONObject("notified_accepted_friend_ids"))
            )
        }
    }
}

data class SocialNotificationEvaluation(
    val newFriendRequests: List<FriendRequestItem> = emptyList(),
    val acceptedFriends: List<FriendUser> = emptyList(),
    val newRecommendations: List<RecommendationItem> = emptyList(),
    val newWatchInvites: List<WatchInviteItem> = emptyList(),
    val nextState: NotifiedSocialState
) {
    val hasAnyNotifications: Boolean
        get() = newFriendRequests.isNotEmpty() ||
            acceptedFriends.isNotEmpty() ||
            newRecommendations.isNotEmpty() ||
            newWatchInvites.isNotEmpty()
}

object SocialNotificationTracker {
    val LOCK = Any()
    private const val RETENTION_SECS = 30L * 86400L

    private fun normalizeUserId(id: String): String = id.trim().lowercase()

    private fun pruneLongIds(
        prev: Map<Long, Long>,
        activeIds: Set<Long>,
        nowUnix: Long
    ): MutableMap<Long, Long> {
        val out = linkedMapOf<Long, Long>()
        for ((id, ts) in prev) {
            if (id in activeIds || (nowUnix - ts) <= RETENTION_SECS) {
                out[id] = ts
            }
        }
        return out
    }

    private fun pruneAcceptedFriendIds(
        prev: Map<String, Long>,
        activeFriendIds: Set<String>,
        nowUnix: Long
    ): MutableMap<String, Long> {
        val out = linkedMapOf<String, Long>()
        for ((id, ts) in prev) {
            if (id in activeFriendIds || (nowUnix - ts) <= RETENTION_SECS) {
                out[id] = ts
            }
        }
        return out
    }

    /**
     * Evaluates incoming social inbox items against previously notified IDs.
     * On first run (when [previous].seeded is false), records current items silently without
     * firing notifications so existing history/inbox items do not spam on startup or upgrade.
     */
    fun evaluate(
        previous: NotifiedSocialState,
        inbox: SocialInboxPayload,
        activeRoomId: String? = null,
        nowUnix: Long = System.currentTimeMillis() / 1000L
    ): SocialNotificationEvaluation {
        val validIncoming = inbox.incomingRequests.filter { it.friendshipId > 0L }
        val validRecs = inbox.recommendations.filter { it.id > 0L }
        val activeInvites = inbox.watchInvites.filter {
            it.id > 0L && (it.expiresAt == 0L || it.expiresAt > nowUnix)
        }
        val activeFriendReqIds = validIncoming.map { it.friendshipId }.toSet()
        val activeRecIds = validRecs.map { it.id }.toSet()
        val activeInviteIds = activeInvites.map { it.id }.toSet()
        val activeFriendIds = inbox.friends.mapNotNull {
            normalizeUserId(it.id).takeIf { n -> n.isNotBlank() }
        }.toSet()

        val nextOutgoing = linkedMapOf<String, Long>()
        for (req in inbox.outgoingRequests) {
            val uid = normalizeUserId(req.userId)
            if (uid.isNotBlank()) {
                nextOutgoing[uid] = previous.outgoingRequestUserIds[uid]
                    ?: req.createdAt.takeIf { it > 0L }
                    ?: nowUnix
            }
        }

        if (!previous.seeded) {
            val seededReq = pruneLongIds(previous.friendRequestIds, activeFriendReqIds, nowUnix)
            for (req in validIncoming) {
                seededReq.putIfAbsent(req.friendshipId, req.createdAt.takeIf { it > 0L } ?: nowUnix)
            }
            val seededRec = pruneLongIds(previous.recommendationIds, activeRecIds, nowUnix)
            for (rec in validRecs) {
                seededRec.putIfAbsent(rec.id, rec.createdAt.takeIf { it > 0L } ?: nowUnix)
            }
            val seededInv = pruneLongIds(previous.watchInviteIds, activeInviteIds, nowUnix)
            for (inv in activeInvites) {
                seededInv.putIfAbsent(inv.id, inv.createdAt.takeIf { it > 0L } ?: nowUnix)
            }
            val seededAccepted = pruneAcceptedFriendIds(
                previous.notifiedAcceptedFriendIds,
                activeFriendIds,
                nowUnix
            )
            return SocialNotificationEvaluation(
                nextState = NotifiedSocialState(
                    seeded = true,
                    friendRequestIds = seededReq,
                    recommendationIds = seededRec,
                    watchInviteIds = seededInv,
                    outgoingRequestUserIds = nextOutgoing,
                    notifiedAcceptedFriendIds = seededAccepted
                )
            )
        }

        val nextFriendReqIds = pruneLongIds(previous.friendRequestIds, activeFriendReqIds, nowUnix)
        val newFriendRequests = mutableListOf<FriendRequestItem>()
        for (req in validIncoming) {
            if (!previous.friendRequestIds.containsKey(req.friendshipId)) {
                newFriendRequests.add(req)
            }
            nextFriendReqIds.putIfAbsent(req.friendshipId, nowUnix)
        }

        val nextAcceptedFriendIds = pruneAcceptedFriendIds(
            previous.notifiedAcceptedFriendIds,
            activeFriendIds,
            nowUnix
        )
        val acceptedFriends = mutableListOf<FriendUser>()
        val seenAcceptedThisPass = mutableSetOf<String>()
        for (friend in inbox.friends) {
            val uid = normalizeUserId(friend.id)
            if (uid.isBlank()) continue
            if (previous.outgoingRequestUserIds.containsKey(uid) &&
                !previous.notifiedAcceptedFriendIds.containsKey(uid) &&
                seenAcceptedThisPass.add(uid)
            ) {
                acceptedFriends.add(friend)
                nextAcceptedFriendIds[uid] = nowUnix
            }
        }

        val nextRecIds = pruneLongIds(previous.recommendationIds, activeRecIds, nowUnix)
        val newRecommendations = mutableListOf<RecommendationItem>()
        for (rec in validRecs) {
            if (!rec.isRead && !previous.recommendationIds.containsKey(rec.id)) {
                newRecommendations.add(rec)
            }
            nextRecIds.putIfAbsent(rec.id, nowUnix)
        }

        val nextInviteIds = pruneLongIds(previous.watchInviteIds, activeInviteIds, nowUnix)
        val newWatchInvites = mutableListOf<WatchInviteItem>()
        for (inv in activeInvites) {
            val sameRoom = !activeRoomId.isNullOrBlank() && inv.roomId == activeRoomId
            if (!sameRoom && !previous.watchInviteIds.containsKey(inv.id)) {
                newWatchInvites.add(inv)
            }
            nextInviteIds.putIfAbsent(inv.id, nowUnix)
        }

        return SocialNotificationEvaluation(
            newFriendRequests = newFriendRequests,
            acceptedFriends = acceptedFriends,
            newRecommendations = newRecommendations,
            newWatchInvites = newWatchInvites,
            nextState = NotifiedSocialState(
                seeded = true,
                friendRequestIds = nextFriendReqIds,
                recommendationIds = nextRecIds,
                watchInviteIds = nextInviteIds,
                outgoingRequestUserIds = nextOutgoing,
                notifiedAcceptedFriendIds = nextAcceptedFriendIds
            )
        )
    }
}
