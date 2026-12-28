package com.anigui.app.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

object SyncBackend {

    val diskLock = Any()

    data class LoginResult(
        val profile: PublicProfile,
        val state: ProfileSyncBundle?,
        val meta: StartupSocialMeta = StartupSocialMeta()
    )

    data class CredentialLoginResult(
        val profile: PublicProfile,
        val pinHash: String,
        val state: ProfileSyncBundle?,
        val meta: StartupSocialMeta = StartupSocialMeta()
    )

    class AuthFailedException(message: String) : IOException(message)
    class NetworkOrServerException(message: String, cause: Throwable? = null) : IOException(message, cause)

    const val GENERIC_LOGIN_ERROR = "Invalid username or password."

    data class SyncResult(
        val profile: PublicProfile?,
        val rev: Long,
        val pushed: Boolean,
        val throttled: Boolean = false,
        val meta: StartupSocialMeta? = null
    )

    private fun baseUrl(raw: String): String = raw.trim().trimEnd('/')

    private fun requireHttpsBaseUrl(raw: String): String {
        val base = baseUrl(raw)
        if (base.isBlank()) return ""
        if (!base.startsWith("https://", ignoreCase = true)) {
            throw IOException("Sync server URL must use HTTPS.")
        }
        return base
    }

    fun checkHealth(serverUrl: String): Boolean {
        val base = runCatching { requireHttpsBaseUrl(serverUrl) }.getOrNull() ?: return false
        if (base.isBlank()) return false
        return try {
            val txt = HttpClient.getText("$base/health", timeoutSec = 8, userAgent = HttpClient.SYNC_UA)
            JSONObject(txt).optBoolean("ok", false)
        } catch (_: Exception) {
            false
        }
    }

    fun fetchProfiles(serverUrl: String): List<PublicProfile> {
        val base = requireHttpsBaseUrl(serverUrl)
        val txt = HttpClient.getText("$base/profiles", timeoutSec = 10, userAgent = HttpClient.SYNC_UA)
        val arr = JSONObject(txt).optJSONArray("profiles") ?: JSONArray()
        val out = mutableListOf<PublicProfile>()
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { out.add(PublicProfile.fromJson(it)) }
        }
        return out
    }

    fun fetchAdminProfiles(serverUrl: String, adminId: String, adminPinHash: String): List<PublicProfile> {
        val base = requireHttpsBaseUrl(serverUrl)
        val payload = JSONObject()
            .put("id", normalizeUsername(adminId))
            .put("pin_hash", adminPinHash.trim().lowercase())
            .toString()
        val (code, body) = try {
            HttpClient.postJson("$base/admin/profiles", payload, timeoutSec = 10, userAgent = HttpClient.SYNC_UA)
        } catch (e: IOException) {
            throw friendlyNetworkError(e)
        }
        if (code == 404) {
            return fetchProfiles(serverUrl)
        }
        val json = runCatching { JSONObject(body) }.getOrNull()
        if (code != 200 || json == null || !json.optBoolean("ok", false)) {
            throw IOException(json?.optString("error")?.ifBlank { null } ?: "Profile refresh failed (HTTP $code)")
        }
        val arr = json.optJSONArray("profiles") ?: JSONArray()
        val out = mutableListOf<PublicProfile>()
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { out.add(PublicProfile.fromJson(it)) }
        }
        return out
    }

    private fun isExplicitInvalidCredentials(code: Int, json: JSONObject?, body: String): Boolean {
        if (code != 401 && code != 403) return false
        val errCode = json?.optString("code", "").orEmpty()
        if (errCode.equals("INVALID_CREDENTIALS", ignoreCase = true)) return true
        val msg = json?.optString("error", "").orEmpty().ifBlank { body }
        return msg.contains("invalid username or password", ignoreCase = true) ||
            msg.contains("unauthorized", ignoreCase = true) ||
            msg.contains("pin verification failed", ignoreCase = true)
    }

    private fun friendlyNetworkError(err: Throwable): NetworkOrServerException {
        if (err is NetworkOrServerException) return err
        val msg = err.message.orEmpty()
        return NetworkOrServerException(
            if (msg.isBlank()) "Could not reach sync server. Check your internet connection and try again."
            else "Could not reach sync server ($msg)",
            err
        )
    }

    fun loginRemote(serverUrl: String, id: String, pinHash: String): LoginResult {
        val base = requireHttpsBaseUrl(serverUrl)
        val normId = normalizeUsername(id)
        val normHash = pinHash.trim().lowercase()
        val payload = JSONObject().put("id", normId).put("pin_hash", normHash).toString()
        val (code, body) = try {
            HttpClient.postJson("$base/login", payload, timeoutSec = 12, userAgent = HttpClient.SYNC_UA)
        } catch (e: IOException) {
            throw friendlyNetworkError(e)
        }
        val json = runCatching { JSONObject(body) }.getOrNull()
        if (isExplicitInvalidCredentials(code, json, body)) {
            throw AuthFailedException(GENERIC_LOGIN_ERROR)
        }
        if (code == 404 && json != null && json.optString("code").equals("USER_NOT_FOUND", ignoreCase = true)) {
            throw AuthFailedException(GENERIC_LOGIN_ERROR)
        }
        if (code != 200 || json == null || !json.optBoolean("ok", false)) {
            val serverMsg = json?.optString("error")?.ifBlank { null }
                ?: "Sync server error (HTTP $code)"
            throw NetworkOrServerException(serverMsg)
        }
        val profile = PublicProfile.fromJson(json.getJSONObject("profile"))
        val state = if (json.isNull("state")) null else ProfileSyncBundle.fromJson(json.getJSONObject("state"))
        val meta = StartupSocialMeta.fromJson(json)
        return LoginResult(profile, state, meta)
    }

    fun loginWithCredentials(serverUrl: String, username: String, pin: String): CredentialLoginResult {
        val normUser = normalizeUsername(username)
        val normPin = normalizePinDigits(pin)
        if (normUser.isBlank() || !isValidPin(normPin)) {
            throw AuthFailedException(GENERIC_LOGIN_ERROR)
        }
        val base = requireHttpsBaseUrl(serverUrl)
        val payload = JSONObject().put("username", normUser).put("pin", normPin).toString()
        val (code, body) = try {
            HttpClient.postJson("$base/login", payload, timeoutSec = 12, userAgent = HttpClient.SYNC_UA)
        } catch (e: IOException) {
            throw friendlyNetworkError(e)
        }
        val json = runCatching { JSONObject(body) }.getOrNull()
        if (code == 200 && json != null && json.optBoolean("ok", false)) {
            val profile = PublicProfile.fromJson(json.getJSONObject("profile"))
            val state = if (json.isNull("state")) null else ProfileSyncBundle.fromJson(json.getJSONObject("state"))
            val meta = StartupSocialMeta.fromJson(json)
            return CredentialLoginResult(profile, hashPin(profile.id, normPin), state, meta)
        }
        if (isExplicitInvalidCredentials(code, json, body)) {
            throw AuthFailedException(GENERIC_LOGIN_ERROR)
        }
        // Compatibility fallback ONLY if older Worker returns JSON {"error":"User not found"} on 404:
        if (code == 404 && json != null && json.optString("error").contains("User not found", ignoreCase = true)) {
            val profiles = try {
                fetchProfiles(serverUrl)
            } catch (e: IOException) {
                throw friendlyNetworkError(e)
            }
            val matched = profiles.firstOrNull {
                normalizeUsername(it.id) == normUser || normalizeUsername(it.name) == normUser
            } ?: throw AuthFailedException(GENERIC_LOGIN_ERROR)
            val pinHash = hashPin(matched.id, normPin)
            val res = loginRemote(serverUrl, matched.id, pinHash)
            return CredentialLoginResult(res.profile, pinHash, res.state, res.meta)
        }
        val serverMsg = json?.optString("error")?.ifBlank { null }
            ?: "Sync server error (HTTP $code)"
        throw NetworkOrServerException(serverMsg)
    }

    fun fetchStateRemote(serverUrl: String, id: String, pinHash: String, timeoutSec: Long = 12): LoginResult {
        val base = requireHttpsBaseUrl(serverUrl)
        val payload = JSONObject().put("id", normalizeUsername(id)).put("pin_hash", pinHash.trim().lowercase()).toString()
        val (code, body) = HttpClient.postJson("$base/state/get", payload, timeoutSec = timeoutSec, userAgent = HttpClient.SYNC_UA)
        if (code == 404 && body.contains("Not found", ignoreCase = true)) {
            return loginRemote(serverUrl, id, pinHash)
        }
        val json = runCatching { JSONObject(body) }.getOrNull()
        if (code != 200 || json == null || !json.optBoolean("ok", false)) {
            throw IOException(json?.optString("error")?.ifBlank { null } ?: "State fetch failed (HTTP $code)")
        }
        val profile = PublicProfile.fromJson(json.getJSONObject("profile"))
        val state = if (json.isNull("state")) null else ProfileSyncBundle.fromJson(json.getJSONObject("state"))
        val meta = StartupSocialMeta.fromJson(json)
        return LoginResult(profile, state, meta)
    }

    sealed class PutStateResponse {
        data class Ok(val rev: Long, val updatedAt: Long, val throttled: Boolean = false) : PutStateResponse()
        data class Conflict(val currentRev: Long, val remoteState: ProfileSyncBundle?) : PutStateResponse()
    }

    fun putStateRemote(
        serverUrl: String,
        id: String,
        pinHash: String,
        state: ProfileSyncBundle,
        baseRev: Long?,
        timeoutSec: Long = 12,
        force: Boolean = false
    ): PutStateResponse {
        val base = requireHttpsBaseUrl(serverUrl)
        val payload = JSONObject().apply {
            put("id", id)
            put("pin_hash", pinHash)
            put("state", state.toJson())
            put("force", force)
            if (baseRev != null) put("base_rev", baseRev)
        }.toString()
        val (code, body) = HttpClient.postJson("$base/state/put", payload, timeoutSec = timeoutSec, userAgent = HttpClient.SYNC_UA)
        val json = runCatching { JSONObject(body) }.getOrNull()
        if (code == 409 && json != null) {
            val remote = if (json.isNull("state")) null else ProfileSyncBundle.fromJson(json.getJSONObject("state"))
            return PutStateResponse.Conflict(json.optLong("current_rev", remote?.rev ?: 0L), remote)
        }
        if (code != 200 || json == null || !json.optBoolean("ok", false)) {
            throw IOException(json?.optString("error")?.ifBlank { null } ?: "State push failed (HTTP $code)")
        }
        val throttled = json.optBoolean("throttled", false)
        val fallbackRev = if (throttled) (baseRev ?: state.rev) else (state.rev + 1)
        return PutStateResponse.Ok(json.optLong("rev", fallbackRev), json.optLong("updated_at", nowUnix()), throttled)
    }

    fun updateAvatarRemote(serverUrl: String, id: String, pinHash: String, avatar: String?): PublicProfile {
        val base = requireHttpsBaseUrl(serverUrl)
        val payload = JSONObject().apply {
            put("id", id)
            put("pin_hash", pinHash)
            put("avatar", avatar ?: JSONObject.NULL)
        }.toString()
        val (code, body) = HttpClient.postJson("$base/profile/avatar", payload, timeoutSec = 12, userAgent = HttpClient.SYNC_UA)
        val json = runCatching { JSONObject(body) }.getOrNull()
        if (code != 200 || json == null || !json.optBoolean("ok", false)) {
            throw IOException(json?.optString("error")?.ifBlank { null } ?: "Avatar update failed (HTTP $code)")
        }
        return PublicProfile.fromJson(json.getJSONObject("profile"))
    }

    class EndpointNotFoundException(message: String) : IOException(message)

    fun updatePinRemote(serverUrl: String, id: String, currentPinHash: String, newPinHash: String): PublicProfile {
        val base = requireHttpsBaseUrl(serverUrl)
        val payload = JSONObject().apply {
            put("id", id)
            put("pin_hash", currentPinHash)
            put("new_pin_hash", newPinHash)
        }.toString()
        val (code, body) = HttpClient.postJson("$base/profile/pin", payload, timeoutSec = 12, userAgent = HttpClient.SYNC_UA)
        if (code == 404) {
            throw EndpointNotFoundException("Sync server needs to be updated with /profile/pin (redeploy server/cloudflare-worker.js).")
        }
        val json = runCatching { JSONObject(body) }.getOrNull()
        if (code != 200 || json == null || !json.optBoolean("ok", false)) {
            throw IOException(json?.optString("error")?.ifBlank { null } ?: "Password update failed (HTTP $code)")
        }
        return PublicProfile.fromJson(json.getJSONObject("profile"))
    }

    fun pushAdminAccounts(
        serverUrl: String,
        adminPinHash: String,
        accounts: List<AccountProfile>,
        adminId: String = ADMIN_USER_ID,
        deleteIds: List<String> = emptyList()
    ): List<PublicProfile> {
        val base = requireHttpsBaseUrl(serverUrl)
        val cleanDeletes = deleteIds.map { normalizeUsername(it) }.filter { it.isNotBlank() }
        val payload = JSONObject().apply {
            put("id", normalizeUsername(adminId))
            put("pin_hash", adminPinHash.trim().lowercase())
            put("admin_pin_hash", adminPinHash.trim().lowercase())
            put("accounts", JSONArray().apply { accounts.forEach { put(it.toJson()) } })
            put("delete_ids", JSONArray(cleanDeletes))
        }.toString()
        val (code, body) = HttpClient.postJson("$base/admin/accounts", payload, timeoutSec = 12, userAgent = HttpClient.SYNC_UA)
        val json = runCatching { JSONObject(body) }.getOrNull()
        if (code != 200 || json == null || !json.optBoolean("ok", false)) {
            throw IOException(json?.optString("error")?.ifBlank { null } ?: "Admin sync failed (HTTP $code)")
        }
        val arr = json.optJSONArray("profiles") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { add(PublicProfile.fromJson(it)) }
            }
        }
    }

    // --- Friends, Recommendations & Admin Broadcasts ---

    private fun postAuthed(
        serverUrl: String,
        endpoint: String,
        id: String,
        pinHash: String,
        extra: JSONObject.() -> Unit = {}
    ): JSONObject {
        val base = requireHttpsBaseUrl(serverUrl)
        val payload = JSONObject().apply {
            put("id", normalizeUsername(id))
            put("pin_hash", pinHash.trim().lowercase())
            extra()
        }.toString()
        val (code, body) = HttpClient.postJson("$base$endpoint", payload, timeoutSec = 12, userAgent = HttpClient.SYNC_UA)
        val json = runCatching { JSONObject(body) }.getOrNull()
        if (code != 200 || json == null || !json.optBoolean("ok", false)) {
            throw IOException(json?.optString("error")?.ifBlank { null } ?: "Request failed (HTTP $code)")
        }
        return json
    }

    fun fetchSocialInbox(serverUrl: String, id: String, pinHash: String): SocialInboxPayload {
        val json = postAuthed(serverUrl, "/social/inbox", id, pinHash)
        val recs = buildList {
            val arr = json.optJSONArray("recommendations")
            if (arr != null) for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { add(RecommendationItem.fromJson(it)) }
        }
        val watchInvites = buildList {
            val arr = json.optJSONArray("watch_invites")
            if (arr != null) for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { add(WatchInviteItem.fromJson(it)) }
        }
        val friends = buildList {
            val arr = json.optJSONArray("friends")
            if (arr != null) for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { add(FriendUser.fromJson(it)) }
        }
        val incoming = buildList {
            val arr = json.optJSONArray("incoming_requests")
            if (arr != null) for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { add(FriendRequestItem.fromJson(it)) }
        }
        val outgoing = buildList {
            val arr = json.optJSONArray("outgoing_requests")
            if (arr != null) for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { add(FriendRequestItem.fromJson(it)) }
        }
        return SocialInboxPayload(
            recommendations = recs,
            watchInvites = watchInvites,
            friends = friends,
            incomingRequests = incoming,
            outgoingRequests = outgoing,
            unreadRecommendationsCount = json.optInt("unread_recommendations_count", recs.count { !it.isRead }),
            pendingFriendRequestsCount = json.optInt("pending_friend_requests_count", incoming.size),
            pendingWatchInvitesCount = json.optInt("pending_watch_invites_count", watchInvites.size)
        )
    }

    fun sendWatchPartyInvites(
        serverUrl: String,
        id: String,
        pinHash: String,
        roomId: String,
        receiverIds: List<String>,
        media: WatchPartyMedia
    ): Pair<Int, Int> {
        val cleanReceivers = receiverIds.map { normalizeUsername(it) }.filter { it.isNotBlank() }.distinct().take(MAX_WATCH_PARTY_INVITE_RECEIVERS)
        val json = postAuthed(serverUrl, "/watchparty/invite", id, pinHash) {
            put("room_id", roomId)
            put("receiver_ids", JSONArray(cleanReceivers))
            put("media_id", media.mediaId)
            put("media_type", media.mediaType)
            put("title", media.title)
            put("episode_label", media.episodeLabel)
            if (media.episodeNumber != null) put("episode_number", media.episodeNumber) else put("episode_number", JSONObject.NULL)
            put("source_id", media.sourceId)
            put("poster_url", media.posterUrl.ifBlank { JSONObject.NULL })
        }
        return json.optInt("sent_count", 0) to json.optInt("skipped_count", 0)
    }

    fun dismissWatchPartyInvite(
        serverUrl: String,
        id: String,
        pinHash: String,
        inviteId: Long? = null,
        roomId: String? = null,
        cleanupRoom: Boolean = false
    ): Int {
        val json = postAuthed(serverUrl, "/watchparty/dismiss", id, pinHash) {
            if (inviteId != null && inviteId > 0L) put("invite_id", inviteId)
            if (!roomId.isNullOrBlank()) put("room_id", roomId)
            if (cleanupRoom) put("cleanup_room", true)
        }
        return json.optInt("pending_watch_invites_count", 0)
    }

    fun sendFriendRequest(serverUrl: String, id: String, pinHash: String, targetUsername: String): String {
        val json = postAuthed(serverUrl, "/friends/request", id, pinHash) {
            put("target_username", targetUsername.trim())
        }
        return json.optString("status", "pending")
    }

    fun respondFriendRequest(serverUrl: String, id: String, pinHash: String, friendshipId: Long, accept: Boolean) {
        postAuthed(serverUrl, "/friends/respond", id, pinHash) {
            put("friendship_id", friendshipId)
            put("action", if (accept) "accept" else "reject")
        }
    }

    fun removeFriend(serverUrl: String, id: String, pinHash: String, friendId: String) {
        postAuthed(serverUrl, "/friends/remove", id, pinHash) {
            put("friend_id", normalizeUsername(friendId))
        }
    }

    fun fetchFriendLibrary(serverUrl: String, id: String, pinHash: String, friendId: String): FriendLibraryPayload {
        val json = postAuthed(serverUrl, "/friends/library", id, pinHash) {
            put("friend_id", normalizeUsername(friendId))
        }
        return FriendLibraryPayload.fromJson(json)
    }

    fun sendRecommendations(
        serverUrl: String,
        id: String,
        pinHash: String,
        receiverIds: List<String>,
        anime: AnimeSearchResult,
        note: String
    ): Pair<Int, Int> {
        val mediaType = when (anime.inferredMediaKind()) {
            MediaKind.Movie -> "movie"
            MediaKind.Series -> "series"
            MediaKind.Anime -> "anime"
        }
        val cleanNote = note.replace("\r", " ").replace("\n", " ").trim().take(80)
        val json = postAuthed(serverUrl, "/recommendations/send", id, pinHash) {
            put("receiver_ids", JSONArray(receiverIds.map { normalizeUsername(it) }))
            put("media_id", anime.anilistId.ifBlank { anime.animeId })
            put("media_type", mediaType)
            put("title", anime.title)
            put("poster_url", anime.thumbnailUrl() ?: JSONObject.NULL)
            put("note", cleanNote)
        }
        return json.optInt("sent_count", 0) to json.optInt("skipped_count", 0)
    }

    fun markRecommendationsRead(
        serverUrl: String,
        id: String,
        pinHash: String,
        ids: List<Long>,
        markAll: Boolean = false
    ): Int {
        val json = postAuthed(serverUrl, "/recommendations/read", id, pinHash) {
            put("mark_all", markAll)
            put("recommendation_ids", JSONArray(ids))
        }
        return json.optInt("unread_recommendations_count", 0)
    }

    fun deleteRecommendation(serverUrl: String, id: String, pinHash: String, recId: Long): Int {
        val json = postAuthed(serverUrl, "/recommendations/delete", id, pinHash) {
            put("recommendation_id", recId)
        }
        return json.optInt("unread_recommendations_count", 0)
    }

    fun publishBroadcast(
        serverUrl: String,
        id: String,
        pinHash: String,
        title: String,
        body: String,
        actionLabel: String,
        actionUrl: String
    ): BroadcastMessage {
        val json = postAuthed(serverUrl, "/admin/broadcast/publish", id, pinHash) {
            put("title", title.trim())
            put("body", body.trim())
            put("action_label", actionLabel.trim())
            put("action_url", actionUrl.trim())
        }
        return BroadcastMessage.fromJson(json.getJSONObject("broadcast"))
    }

    fun clearBroadcast(serverUrl: String, id: String, pinHash: String) {
        postAuthed(serverUrl, "/admin/broadcast/clear", id, pinHash)
    }

    fun encodeAvatarImage(imageBytes: ByteArray): String {
        val decoded = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
            ?: throw IOException("Unsupported image file")
        val side = minOf(decoded.width, decoded.height)
        val x = (decoded.width - side) / 2
        val y = (decoded.height - side) / 2
        val cropped = Bitmap.createBitmap(decoded, x, y, side, side)
        val scaled = Bitmap.createScaledBitmap(cropped, 160, 160, true)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
        val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        if (cropped !== decoded) cropped.recycle()
        if (scaled !== cropped) scaled.recycle()
        decoded.recycle()
        if (b64.length > 150_000) throw IOException("Avatar image is too large")
        return "custom:$b64"
    }

    // --- Bidirectional Sync & Exact E-MA v2 Merge ---
    fun buildLocalBundle(store: Store, profileId: String): ProfileSyncBundle {
        val snap = store.loadSyncSnapshot(profileId)
        val lib = store.loadLibrary(profileId)
        val hsts = store.loadHistoryRaw(profileId)
        val hiddenMap = store.loadCwHidden(profileId)
        val hiddenJson = JSONObject().apply { hiddenMap.toSortedMap().forEach { (k, v) -> put(k, v.toJson()) } }.toString(2)
        val diskResumes = store.loadAllResumeFiles(profileId).toMutableMap()
        val now = nowUnix().coerceAtLeast(1L)
        val cutoff = now - THIRTY_DAYS_SECS

        val deletedCw = snap.deletedContinueWatching.filterValues { it >= cutoff }.toMutableMap()
        for ((k, v) in hiddenMap) {
            val cleanAl = k.removePrefix("al:").trim()
            val eff = v.effectiveHiddenAt()
            if (cleanAl.isNotBlank() && eff >= cutoff && eff > 0L) {
                deletedCw[cleanAl] = maxOf(deletedCw[cleanAl] ?: 0L, eff)
            }
        }
        val histTombs = snap.historyTombstones.filterValues { it >= cutoff }.toMutableMap()

        // Detect locally deleted resume files against snapshot
        val tombstones = snap.resumeTombstones.filterValues { it >= cutoff }.toMutableMap()
        for ((name, knownTs) in snap.knownResumeFiles) {
            if (!diskResumes.containsKey(name)) {
                val delTs = maxOf(now, knownTs + 1L)
                tombstones[name] = maxOf(tombstones[name] ?: 0L, delTs)
            }
        }

        // Enforce CW/history tombstones against any stale local .conf file
        val staleKeys = mutableListOf<Pair<String, Long>>()
        for ((name, text) in diskResumes) {
            val fileTs = store.parseResumeConf(text)?.savedAt ?: 0L
            val alId = store.parseResumeFilenameAnimeId(name)
            val animeTomb = if (alId != null) {
                maxOf(deletedCw[alId] ?: 0L, histTombs[alId] ?: 0L)
            } else 0L
            val fileTomb = tombstones[name] ?: 0L
            val effectiveTomb = maxOf(fileTomb, animeTomb)
            if (effectiveTomb > 0L && fileTs <= effectiveTomb) {
                staleKeys.add(name to effectiveTomb)
            } else if (fileTs > effectiveTomb) {
                if (fileTomb > 0L) tombstones.remove(name)
                if (alId != null && (deletedCw[alId] ?: 0L) in 1L until fileTs) {
                    deletedCw.remove(alId)
                }
            }
        }
        for ((staleKey, tombTs) in staleKeys) {
            diskResumes.remove(staleKey)
            tombstones[staleKey] = maxOf(tombstones[staleKey] ?: 0L, tombTs)
        }

        val bookTombs = mergeMaxMap(
            snap.bookmarkTombstones,
            store.loadBookmarkTombstones(profileId)
        ).filterValues { it >= cutoff }.toMutableMap()
        val rawBookmarks = store.loadBookmarks(profileId)
        val filteredBookmarks = rawBookmarks.filter { bm ->
            val tomb = bookTombs[bm.id] ?: 0L
            tomb == 0L || bm.updatedAt > tomb
        }

        // Watched episodes + permanent unwatch tombstones (canonical LWW map + mirrored legacy fields)
        val canonicalWatched = sortedMapOf<String, WatchedEpisodeEntry>()
        for ((k, entry) in store.loadWatchedEpisodes(profileId)) {
            putCanonicalWatchedLww(
                canonicalWatched,
                k,
                entry.copy(autoCascaded = entry.watched && entry.autoCascaded)
            )
        }
        val watchedTombsRaw = mergeMaxMap(
            snap.watchedEpisodeTombstones,
            store.loadWatchedEpisodeTombstones(profileId)
        )
        for ((k, ts) in watchedTombsRaw) {
            if (ts > 0L) {
                putCanonicalWatchedLww(
                    canonicalWatched,
                    k,
                    WatchedEpisodeEntry(completedAt = ts, autoCascaded = false, watched = false)
                )
            }
        }
        val (activeWatched, watchedTombs) = splitCanonicalWatched(canonicalWatched)
        val hasWatchedFile = canonicalWatched.isNotEmpty() || store.watchedEpisodesFile(profileId).exists()

        return ProfileSyncBundle(
            profileId = profileId,
            schemaVersion = PROFILE_SYNC_SCHEMA_V2,
            rev = snap.rev,
            updatedAt = now,
            libraryJson = lib.toJsonString(),
            aniHsts = hsts,
            cwHiddenJson = hiddenJson,
            resumeFiles = diskResumes,
            resumeTombstones = tombstones,
            deletedContinueWatching = deletedCw,
            historyTombstones = histTombs,
            bookmarksJson = TimestampBookmark.listToJsonString(filteredBookmarks),
            bookmarkTombstones = bookTombs,
            watchedEpisodes = canonicalWatched,
            watchedEpisodesJson = if (activeWatched.isEmpty() && !hasWatchedFile) {
                null
            } else {
                WatchedEpisodeEntry.mapToJsonString(activeWatched)
            },
            watchedEpisodeTombstones = watchedTombs
        )
    }

    fun applyBundleToDisk(store: Store, profileId: String, bundle: ProfileSyncBundle, newRev: Long) {
        if (!bundle.libraryJson.isNullOrBlank()) {
            store.saveLibrary(profileId, LibraryState.fromJsonString(bundle.libraryJson))
        }
        if (bundle.aniHsts != null) {
            store.saveHistoryRaw(profileId, bundle.aniHsts)
        }
        if (bundle.cwHiddenJson != null) {
            runCatching {
                val raw = bundle.cwHiddenJson.trim().ifBlank { "{}" }
                val obj = JSONObject(raw)
                val map = mutableMapOf<String, HiddenCwEntry>()
                obj.keys().forEach { k -> obj.optJSONObject(k)?.let { map[k] = HiddenCwEntry.fromJson(it) } }
                store.saveCwHidden(profileId, map)
            }
        }

        val rDir = store.resumeDir(profileId)
        val safeNames = bundle.resumeFiles.keys.filter { !it.contains('/') && !it.contains('\\') && it.endsWith(".conf") }.toSet()
        // Delete local resume files not in merged set
        rDir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.endsWith(".conf") && f.name !in safeNames) {
                f.delete()
            }
        }
        val knownTs = mutableMapOf<String, Long>()
        for (name in safeNames) {
            val text = bundle.resumeFiles[name] ?: continue
            store.writeAtomic(File(rDir, name), text)
            knownTs[name] = store.parseResumeConf(text)?.savedAt ?: nowUnix()
        }
        if (bundle.bookmarksJson != null || bundle.bookmarkTombstones.isNotEmpty()) {
            val activeBookmarks = TimestampBookmark.listFromJsonString(bundle.bookmarksJson)
                .filter { bm ->
                    val tomb = bundle.bookmarkTombstones[bm.id] ?: 0L
                    tomb == 0L || bm.updatedAt > tomb
                }
            store.saveBookmarks(profileId, activeBookmarks)
            store.saveBookmarkTombstones(profileId, bundle.bookmarkTombstones)
        }
        val canonicalWatched = canonicalWatchedEpisodesFromBundle(bundle)
        var snapshotWatchedTombs = bundle.watchedEpisodeTombstones
        if (canonicalWatched.isNotEmpty() ||
            bundle.watchedEpisodes.isNotEmpty() ||
            bundle.watchedEpisodesJson != null ||
            bundle.watchedEpisodeTombstones.isNotEmpty()
        ) {
            val (activeWatched, tombs) = splitCanonicalWatched(canonicalWatched)
            store.saveWatchedEpisodes(profileId, activeWatched)
            store.saveWatchedEpisodeTombstones(profileId, tombs)
            snapshotWatchedTombs = tombs
        }
        store.saveSyncSnapshot(
            profileId,
            ProfileSyncSnapshot(
                rev = newRev,
                knownResumeFiles = knownTs,
                resumeTombstones = bundle.resumeTombstones,
                deletedContinueWatching = bundle.deletedContinueWatching,
                historyTombstones = bundle.historyTombstones,
                bookmarkTombstones = bundle.bookmarkTombstones,
                watchedEpisodeTombstones = snapshotWatchedTombs
            )
        )
    }

    fun mergeLibraries(local: LibraryState, remote: LibraryState): LibraryState {
        // 1. Catalog union (non-destructive)
        val catalog = local.catalog.toMutableMap()
        for ((k, v) in remote.catalog) {
            catalog[k] = catalog[k]?.mergeWith(v) ?: v
        }

        // 2. Max timestamps for tombstones & deletions
        val deletedLists = mergeMaxMap(local.deletedListIds, remote.deletedListIds)
        val deletedCols = mergeMaxMap(local.deletedCollectionIds, remote.deletedCollectionIds)
        val statusTombs = mergeMaxMap(local.statusTombstones, remote.statusTombstones).toMutableMap()
        val colRemovals = mutableMapOf<String, MutableMap<String, Long>>()
        (local.collectionRemovals.keys + remote.collectionRemovals.keys).forEach { cid ->
            colRemovals[cid] = mergeMaxMap(
                local.collectionRemovals[cid].orEmpty(),
                remote.collectionRemovals[cid].orEmpty()
            ).toMutableMap()
        }

        // 3. Status lists metadata + global mutual-exclusive item resolution
        val allListIds = linkedSetOf<String>()
        DEFAULT_STATUS_LIST_IDS.forEach { allListIds.add(it) }
        local.statusLists.forEach { allListIds.add(it.id) }
        remote.statusLists.forEach { allListIds.add(it.id) }

        val localSlMap = local.statusLists.associateBy { it.id }
        val remoteSlMap = remote.statusLists.associateBy { it.id }
        val survivingLists = linkedMapOf<String, StatusList>()

        for (lid in allListIds) {
            val l = localSlMap[lid]
            val r = remoteSlMap[lid]
            val isDef = lid in DEFAULT_STATUS_LIST_IDS
            val maxUpdated = maxOf(
                l?.updatedAt ?: 0L,
                r?.updatedAt ?: 0L,
                l?.itemUpdatedAt?.values?.maxOrNull() ?: 0L,
                r?.itemUpdatedAt?.values?.maxOrNull() ?: 0L
            )
            val delTs = deletedLists[lid] ?: 0L
            if (!isDef && delTs > 0L && delTs >= maxUpdated) continue
            val name = when {
                l != null && r != null -> if (r.updatedAt >= l.updatedAt) r.name else l.name
                r != null -> r.name
                else -> l!!.name
            }
            val privUpdatedAt = maxOf(l?.privacyUpdatedAt ?: 0L, r?.privacyUpdatedAt ?: 0L)
            val visibleToFriends = when {
                l != null && r != null -> if (r.privacyUpdatedAt >= l.privacyUpdatedAt) r.visibleToFriends else l.visibleToFriends
                r != null -> r.visibleToFriends
                else -> l!!.visibleToFriends
            }
            survivingLists[lid] = StatusList(
                id = lid,
                name = name,
                isDefault = isDef,
                items = emptyList(),
                updatedAt = maxOf(l?.updatedAt ?: 0L, r?.updatedAt ?: 0L),
                itemUpdatedAt = emptyMap(),
                visibleToFriends = visibleToFriends,
                privacyUpdatedAt = privUpdatedAt
            )
        }

        // Resolve winning list per anilist_id (highest item_updated_at wins, remote on tie)
        data class Winner(val listId: String, val ts: Long, val isRemote: Boolean)
        val winners = mutableMapOf<String, Winner>()
        fun consider(sl: StatusList, isRemote: Boolean) {
            if (!survivingLists.containsKey(sl.id)) return
            for (alId in sl.items) {
                val ts = sl.itemUpdatedAt[alId] ?: 0L
                val cur = winners[alId]
                if (cur == null || ts > cur.ts || (ts == cur.ts && isRemote)) {
                    winners[alId] = Winner(sl.id, ts, isRemote)
                }
            }
        }
        local.statusLists.forEach { consider(it, false) }
        remote.statusLists.forEach { consider(it, true) }

        val perListItems = survivingLists.keys.associateWith { mutableListOf<Pair<String, Long>>() }
        for ((alId, w) in winners) {
            val tomb = statusTombs[alId] ?: 0L
            if (tomb > 0L && tomb >= w.ts) continue
            statusTombs.remove(alId)
            perListItems[w.listId]?.add(alId to w.ts)
        }
        val mergedStatusLists = survivingLists.values.map { sl ->
            val sorted = perListItems[sl.id].orEmpty().sortedByDescending { it.second }
            sl.copy(
                items = sorted.map { it.first },
                itemUpdatedAt = sorted.toMap()
            )
        }

        // 4. Collections merge
        val allColIds = linkedSetOf<String>()
        local.collections.forEach { allColIds.add(it.id) }
        remote.collections.forEach { allColIds.add(it.id) }
        val localColMap = local.collections.associateBy { it.id }
        val remoteColMap = remote.collections.associateBy { it.id }
        val mergedCols = mutableListOf<AnimeCollection>()

        for (cid in allColIds) {
            val l = localColMap[cid]
            val r = remoteColMap[cid]
            val maxUpdated = maxOf(
                l?.updatedAt ?: 0L,
                r?.updatedAt ?: 0L,
                l?.itemUpdatedAt?.values?.maxOrNull() ?: 0L,
                r?.itemUpdatedAt?.values?.maxOrNull() ?: 0L
            )
            val delTs = deletedCols[cid] ?: 0L
            if (delTs > 0L && delTs >= maxUpdated) continue
            val name = when {
                l != null && r != null -> if (r.updatedAt >= l.updatedAt) r.name else l.name
                r != null -> r.name
                else -> l!!.name
            }
            val itemTs = mutableMapOf<String, Long>()
            l?.items?.forEach { alId ->
                val ts = l.itemUpdatedAt[alId] ?: 0L
                itemTs[alId] = maxOf(itemTs[alId] ?: 0L, ts)
            }
            r?.items?.forEach { alId ->
                val ts = r.itemUpdatedAt[alId] ?: 0L
                itemTs[alId] = maxOf(itemTs[alId] ?: 0L, ts)
            }
            val remMap = colRemovals[cid].orEmpty()
            val kept = itemTs.entries
                .filter { (alId, ts) ->
                    val remTs = remMap[alId] ?: 0L
                    remTs == 0L || ts > remTs
                }
                .sortedByDescending { it.value }
            val nextRemMap = remMap.toMutableMap()
            kept.forEach { (alId, _) -> nextRemMap.remove(alId) }
            if (nextRemMap.isEmpty()) colRemovals.remove(cid) else colRemovals[cid] = nextRemMap
            val privUpdatedAt = maxOf(l?.privacyUpdatedAt ?: 0L, r?.privacyUpdatedAt ?: 0L)
            val visibleToFriends = when {
                l != null && r != null -> if (r.privacyUpdatedAt >= l.privacyUpdatedAt) r.visibleToFriends else l.visibleToFriends
                r != null -> r.visibleToFriends
                else -> l!!.visibleToFriends
            }
            mergedCols.add(
                AnimeCollection(
                    id = cid,
                    name = name,
                    items = kept.map { it.key },
                    updatedAt = maxOf(l?.updatedAt ?: 0L, r?.updatedAt ?: 0L),
                    itemUpdatedAt = kept.associate { it.key to it.value },
                    visibleToFriends = visibleToFriends,
                    privacyUpdatedAt = privUpdatedAt
                )
            )
        }

        val cutoff = nowUnix() - THIRTY_DAYS_SECS
        val prunedStatusTombs = statusTombs.filterValues { it >= cutoff }
        val prunedDeletedLists = deletedLists.filterValues { it >= cutoff }
        val prunedDeletedCols = deletedCols.filterValues { it >= cutoff }
        val prunedColRemovals = colRemovals.mapValues { (_, m) -> m.filterValues { it >= cutoff } }.filterValues { it.isNotEmpty() }

        val lockUpdatedAt = maxOf(local.profileLockedUpdatedAt, remote.profileLockedUpdatedAt)
        val mergedProfileLocked = if (remote.profileLockedUpdatedAt >= local.profileLockedUpdatedAt) {
            remote.profileLocked
        } else {
            local.profileLocked
        }

        return LibraryState(
            version = 1,
            statusLists = mergedStatusLists,
            collections = mergedCols,
            catalog = catalog,
            statusTombstones = prunedStatusTombs,
            deletedListIds = prunedDeletedLists,
            collectionRemovals = prunedColRemovals,
            deletedCollectionIds = prunedDeletedCols,
            profileLocked = mergedProfileLocked,
            profileLockedUpdatedAt = lockUpdatedAt
        ).ensureDefaults()
    }

    private fun shouldPreferWatchedEntry(candidate: WatchedEpisodeEntry, current: WatchedEpisodeEntry?): Boolean {
        if (current == null) return true
        if (candidate.completedAt > current.completedAt) return true
        if (candidate.completedAt < current.completedAt) return false
        if (!candidate.watched && current.watched) return true
        if (candidate.watched && !current.watched) return false
        return candidate.watched && current.watched && !candidate.autoCascaded && current.autoCascaded
    }

    private fun putCanonicalWatchedLww(
        target: MutableMap<String, WatchedEpisodeEntry>,
        rawKey: String,
        entry: WatchedEpisodeEntry
    ) {
        val nk = normalizeWatchedEpisodeKey(rawKey)
        if (nk.isBlank()) return
        val normalized = if (entry.watched) entry else entry.copy(autoCascaded = false)
        if (shouldPreferWatchedEntry(normalized, target[nk])) {
            target[nk] = normalized
        }
    }

    fun canonicalWatchedEpisodesFromBundle(bundle: ProfileSyncBundle): Map<String, WatchedEpisodeEntry> {
        val out = sortedMapOf<String, WatchedEpisodeEntry>()
        WatchedEpisodeEntry.mapFromJsonString(bundle.watchedEpisodesJson).forEach { (k, v) ->
            putCanonicalWatchedLww(out, k, v)
        }
        bundle.watchedEpisodeTombstones.forEach { (k, ts) ->
            if (ts > 0L) {
                putCanonicalWatchedLww(
                    out,
                    k,
                    WatchedEpisodeEntry(completedAt = ts, autoCascaded = false, watched = false)
                )
            }
        }
        bundle.watchedEpisodes.forEach { (k, v) ->
            putCanonicalWatchedLww(out, k, v)
        }
        return out
    }

    fun mergeCanonicalWatchedMaps(
        local: Map<String, WatchedEpisodeEntry>,
        remote: Map<String, WatchedEpisodeEntry>
    ): Map<String, WatchedEpisodeEntry> {
        val out = sortedMapOf<String, WatchedEpisodeEntry>()
        local.forEach { (k, v) -> putCanonicalWatchedLww(out, k, v) }
        remote.forEach { (k, v) -> putCanonicalWatchedLww(out, k, v) }
        return out
    }

    private fun splitCanonicalWatched(
        map: Map<String, WatchedEpisodeEntry>
    ): Pair<Map<String, WatchedEpisodeEntry>, Map<String, Long>> {
        val active = sortedMapOf<String, WatchedEpisodeEntry>()
        val tombs = sortedMapOf<String, Long>()
        map.forEach { (k, v) ->
            if (v.watched) {
                active[k] = v
            } else if (v.completedAt > 0L) {
                tombs[k] = v.completedAt
            }
        }
        return active to tombs
    }

    private fun mergeMaxMap(a: Map<String, Long>, b: Map<String, Long>): Map<String, Long> {
        val out = a.toMutableMap()
        for ((k, v) in b) out[k] = maxOf(out[k] ?: 0L, v)
        return out
    }

    fun mergeBundles(store: Store, local: ProfileSyncBundle, remote: ProfileSyncBundle?): ProfileSyncBundle =
        mergeBundles(local, remote)

    fun mergeBundles(
        local: ProfileSyncBundle,
        remote: ProfileSyncBundle?,
        nowSec: Long = nowUnix()
    ): ProfileSyncBundle {
        if (remote == null) return local
        if (!local.hasAnyData() && remote.hasAnyData()) {
            val canonicalRemote = canonicalWatchedEpisodesFromBundle(remote)
            val (activeRemote, remoteTombs) = splitCanonicalWatched(canonicalRemote)
            val hadWatched = canonicalRemote.isNotEmpty() || remote.watchedEpisodesJson != null
            return remote.copy(
                schemaVersion = PROFILE_SYNC_SCHEMA_V2,
                watchedEpisodes = canonicalRemote,
                watchedEpisodesJson = if (activeRemote.isEmpty() && !hadWatched) {
                    null
                } else {
                    WatchedEpisodeEntry.mapToJsonString(activeRemote)
                },
                watchedEpisodeTombstones = remoteTombs
            )
        }

        val now = nowSec.coerceAtLeast(1L)
        val cutoff = now - THIRTY_DAYS_SECS

        // 1. Library
        val mergedLib = mergeLibraries(
            LibraryState.fromJsonString(local.libraryJson),
            LibraryState.fromJsonString(remote.libraryJson)
        )

        // 2. Merge deletion tombstones (continue watching + full history)
        val mergedDeletedCw = mergeMaxMap(local.deletedContinueWatching, remote.deletedContinueWatching)
            .filterValues { it >= cutoff }
            .toMutableMap()
        val mergedHistTombs = mergeMaxMap(local.historyTombstones, remote.historyTombstones)
            .filterValues { it >= cutoff }
            .toMutableMap()

        // 3. cw_hidden_json (highest effectiveHiddenAt wins) & fold into deletedContinueWatching
        val hidden = mutableMapOf<String, HiddenCwEntry>()
        fun parseHidden(raw: String?) {
            if (raw.isNullOrBlank()) return
            runCatching {
                val obj = JSONObject(raw)
                obj.keys().forEach { k ->
                    obj.optJSONObject(k)?.let { eObj ->
                        val cleanAl = k.removePrefix("al:").trim()
                        if (cleanAl.isBlank()) return@let
                        val parsed = HiddenCwEntry.fromJson(eObj)
                        val eff = parsed.effectiveHiddenAt()
                        if (eff <= 0L || eff < cutoff) return@let
                        val normalized = parsed.copy(
                            historyTimestamp = maxOf(parsed.historyTimestamp, eff),
                            hiddenAt = eff
                        )
                        mergedDeletedCw[cleanAl] = maxOf(mergedDeletedCw[cleanAl] ?: 0L, eff)
                        val cur = hidden[cleanAl]
                        if (cur == null || eff >= cur.effectiveHiddenAt()) hidden[cleanAl] = normalized
                    }
                }
            }
        }
        parseHidden(local.cwHiddenJson)
        parseHidden(remote.cwHiddenJson)

        // 4. ani_hsts (suppressed by newer historyTombstones)
        val hstsMap = mutableMapOf<String, WatchHistoryEntry>()
        fun considerHistory(entries: List<WatchHistoryEntry>, isRemote: Boolean) {
            for (e in entries) {
                val cleanAl = e.anilistId.removePrefix("al:").trim()
                if (cleanAl.isBlank()) continue
                val histTomb = mergedHistTombs[cleanAl] ?: 0L
                if (histTomb > 0L && histTomb >= e.timestamp) continue
                val cur = hstsMap[cleanAl]
                val takeNew = cur == null || e.timestamp > cur.timestamp ||
                    (e.timestamp == cur.timestamp && (isRemote || (e.epNo.toDoubleOrNull() ?: 0.0) >= (cur.epNo.toDoubleOrNull() ?: 0.0)))
                if (takeNew) {
                    hstsMap[cleanAl] = e.copy(anilistId = cleanAl)
                }
            }
        }
        considerHistory(Store.parseHistoryLines(local.aniHsts), false)
        considerHistory(Store.parseHistoryLines(remote.aniHsts), true)
        hstsMap.forEach { (alId, entry) ->
            val tomb = mergedHistTombs[alId] ?: 0L
            if (tomb in 1L until entry.timestamp) mergedHistTombs.remove(alId)
        }
        val mergedHsts = buildString {
            hstsMap.values.sortedWith(compareBy<WatchHistoryEntry> { it.timestamp }.thenBy { it.anilistId }).forEach { e ->
                append("${e.epNo}\tal:${e.anilistId}\t${e.title}\t${e.timestamp}\n")
            }
        }

        // 5. resume_files + resume_tombstones + CW/history tombstones
        val mergedTombs = mutableMapOf<String, Long>()
        val mergedResumes = linkedMapOf<String, String>()
        val maxSurvivingResumeTsByAnime = mutableMapOf<String, Long>()
        val allResumeKeys = (local.resumeFiles.keys + remote.resumeFiles.keys + local.resumeTombstones.keys + remote.resumeTombstones.keys)
            .filter { !it.contains('/') && !it.contains('\\') && it.endsWith(".conf") }
        for (key in allResumeKeys) {
            val lText = local.resumeFiles[key]
            val rText = remote.resumeFiles[key]
            val lInfo = lText?.let { Store.parseResumeConf(it) }
            val rInfo = rText?.let { Store.parseResumeConf(it) }
            val best: Pair<String, Long>? = when {
                lText != null && rText != null -> {
                    val lt = lInfo?.savedAt ?: 0L
                    val rt = rInfo?.savedAt ?: 0L
                    when {
                        rt > lt -> rText to rt
                        lt > rt -> lText to lt
                        (rInfo?.posSecs ?: 0.0) >= (lInfo?.posSecs ?: 0.0) -> rText to rt
                        else -> lText to lt
                    }
                }
                rText != null -> rText to (rInfo?.savedAt ?: 0L)
                lText != null -> lText to (lInfo?.savedAt ?: 0L)
                else -> null
            }
            val fileTomb = maxOf(local.resumeTombstones[key] ?: 0L, remote.resumeTombstones[key] ?: 0L)
            val alId = Store.parseResumeFilenameAnimeId(key)
            val animeTomb = if (alId != null) maxOf(mergedDeletedCw[alId] ?: 0L, mergedHistTombs[alId] ?: 0L) else 0L
            val effectiveTomb = maxOf(fileTomb, animeTomb)

            if (best != null && (effectiveTomb == 0L || best.second > effectiveTomb)) {
                mergedResumes[key] = best.first
                if (alId != null) {
                    maxSurvivingResumeTsByAnime[alId] = maxOf(maxSurvivingResumeTsByAnime[alId] ?: 0L, best.second)
                }
            } else if (effectiveTomb >= cutoff && effectiveTomb > 0L) {
                mergedTombs[key] = effectiveTomb
            }
        }

        // 6. Reconcile cw_hidden & deletedContinueWatching against newer re-watch activity
        val unhiddenIds = mutableListOf<String>()
        for ((alId, delTs) in mergedDeletedCw) {
            val histTs = hstsMap[alId]?.timestamp ?: 0L
            val resTs = maxSurvivingResumeTsByAnime[alId] ?: 0L
            if (histTs > delTs || resTs > delTs) {
                unhiddenIds.add(alId)
            } else if (!hidden.containsKey(alId)) {
                val h = hstsMap[alId]
                if (h != null) {
                    hidden[alId] = HiddenCwEntry(h.epNo, delTs, hiddenAt = delTs)
                }
            }
        }
        for (alId in unhiddenIds) {
            mergedDeletedCw.remove(alId)
            hidden.remove(alId)
        }
        val mergedHiddenJson = JSONObject().apply { hidden.toSortedMap().forEach { (k, v) -> put(k, v.toJson()) } }.toString(2)

        // 7. Timestamp bookmarks + bookmarkTombstones (LWW honoring tombstones)
        val mergedBookmarkTombs = mergeMaxMap(local.bookmarkTombstones, remote.bookmarkTombstones)
            .filterValues { it >= cutoff }
            .toMutableMap()
        val bookmarkMap = linkedMapOf<String, TimestampBookmark>()
        fun considerBookmarks(raw: String?, isRemote: Boolean) {
            for (bm in TimestampBookmark.listFromJsonString(raw)) {
                val tomb = mergedBookmarkTombs[bm.id] ?: 0L
                if (tomb > 0L && tomb >= bm.updatedAt) continue
                val cur = bookmarkMap[bm.id]
                val takeNew = cur == null ||
                    bm.updatedAt > cur.updatedAt ||
                    (bm.updatedAt == cur.updatedAt && (isRemote || bm.note.length >= cur.note.length))
                if (takeNew) {
                    bookmarkMap[bm.id] = bm
                }
            }
        }
        considerBookmarks(local.bookmarksJson, false)
        considerBookmarks(remote.bookmarksJson, true)
        bookmarkMap.forEach { (id, bm) ->
            val tomb = mergedBookmarkTombs[id] ?: 0L
            if (tomb in 1L until bm.updatedAt) mergedBookmarkTombs.remove(id)
        }
        val mergedBookmarksJson = TimestampBookmark.listToJsonString(bookmarkMap.values.toList())

        // 8. Episode watched flags + permanent unwatch tombstones via canonical per-episode LWW
        val mergedCanonicalWatched = mergeCanonicalWatchedMaps(
            canonicalWatchedEpisodesFromBundle(local),
            canonicalWatchedEpisodesFromBundle(remote)
        )
        val (activeWatched, mergedWatchedTombs) = splitCanonicalWatched(mergedCanonicalWatched)
        val hadAnyWatched = mergedCanonicalWatched.isNotEmpty() ||
            local.watchedEpisodesJson != null ||
            remote.watchedEpisodesJson != null
        val mergedWatchedJson = if (activeWatched.isEmpty() && !hadAnyWatched) {
            null
        } else {
            WatchedEpisodeEntry.mapToJsonString(activeWatched)
        }

        return ProfileSyncBundle(
            profileId = local.profileId,
            schemaVersion = PROFILE_SYNC_SCHEMA_V2,
            rev = remote.rev,
            updatedAt = maxOf(local.updatedAt, remote.updatedAt, now),
            libraryJson = mergedLib.toJsonString(),
            aniHsts = mergedHsts,
            cwHiddenJson = mergedHiddenJson,
            resumeFiles = mergedResumes,
            resumeTombstones = mergedTombs,
            deletedContinueWatching = mergedDeletedCw,
            historyTombstones = mergedHistTombs,
            bookmarksJson = mergedBookmarksJson,
            bookmarkTombstones = mergedBookmarkTombs,
            watchedEpisodes = mergedCanonicalWatched,
            watchedEpisodesJson = mergedWatchedJson,
            watchedEpisodeTombstones = mergedWatchedTombs
        )
    }

    private fun normalizeLibraryForCompare(raw: String?): LibraryState {
        val lib = LibraryState.fromJsonString(raw)
        val normCatalog = lib.catalog.mapValues { (_, v) ->
            v.copy(
                englishTitle = v.englishTitle.trim(),
                romajiTitle = v.romajiTitle.trim(),
                format = v.format.trim(),
                coverUrl = v.coverUrl?.trim()?.ifBlank { null },
                mediumCoverUrl = null,
                bannerUrl = v.bannerUrl?.trim()?.ifBlank { null },
                description = v.description.trim(),
                imdbId = v.imdbId?.trim()?.ifBlank { null },
                tmdbId = v.tmdbId?.trim()?.ifBlank { null }
            )
        }
        return lib.copy(catalog = normCatalog)
    }

    private fun parseCwHiddenMap(raw: String?): Map<String, HiddenCwEntry> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            val out = sortedMapOf<String, HiddenCwEntry>()
            obj.keys().forEach { k ->
                obj.optJSONObject(k)?.let { eObj ->
                    val clean = k.removePrefix("al:").trim()
                    if (clean.isNotBlank()) {
                        val parsed = HiddenCwEntry.fromJson(eObj)
                        val eff = parsed.effectiveHiddenAt()
                        out[clean] = parsed.copy(
                            historyTimestamp = maxOf(parsed.historyTimestamp, eff),
                            hiddenAt = eff
                        )
                    }
                }
            }
            out
        }.getOrDefault(emptyMap())
    }

    private fun normalizeBookmarksForCompare(raw: String?): List<TimestampBookmark> =
        TimestampBookmark.listFromJsonString(raw).sortedBy { it.id }

    private fun normalizeWatchedForCompare(raw: String?): Map<String, WatchedEpisodeEntry> =
        WatchedEpisodeEntry.mapFromJsonString(raw)

    fun bundlesEqual(a: ProfileSyncBundle, b: ProfileSyncBundle?): Boolean {
        if (b == null) return false
        return normalizeLibraryForCompare(a.libraryJson) == normalizeLibraryForCompare(b.libraryJson) &&
            (a.aniHsts ?: "").trim() == (b.aniHsts ?: "").trim() &&
            parseCwHiddenMap(a.cwHiddenJson) == parseCwHiddenMap(b.cwHiddenJson) &&
            a.resumeFiles == b.resumeFiles &&
            a.resumeTombstones == b.resumeTombstones &&
            a.deletedContinueWatching == b.deletedContinueWatching &&
            a.historyTombstones == b.historyTombstones &&
            normalizeBookmarksForCompare(a.bookmarksJson) == normalizeBookmarksForCompare(b.bookmarksJson) &&
            a.bookmarkTombstones == b.bookmarkTombstones &&
            canonicalWatchedEpisodesFromBundle(a) == canonicalWatchedEpisodesFromBundle(b)
    }

    private fun hasNewerMapEntry(existing: Map<String, Long>, incoming: Map<String, Long>): Boolean =
        incoming.any { (k, ts) -> ts > (existing[k] ?: 0L) }

    private fun extractLibraryTombstonesMap(raw: String?): Map<String, Long> {
        if (raw.isNullOrBlank()) return emptyMap()
        val lib = LibraryState.fromJsonString(raw)
        val out = mutableMapOf<String, Long>()
        lib.statusTombstones.forEach { (k, v) -> if (v > 0L) out["st:$k"] = v }
        lib.deletedListIds.forEach { (k, v) -> if (v > 0L) out["dl:$k"] = v }
        lib.deletedCollectionIds.forEach { (k, v) -> if (v > 0L) out["dc:$k"] = v }
        lib.collectionRemovals.forEach { (cid, map) ->
            map.forEach { (al, v) -> if (v > 0L) out["cr:$cid:$al"] = v }
        }
        lib.statusLists.forEach { sl ->
            if (sl.privacyUpdatedAt > 0L && sl.id.isNotBlank()) out["pv:l:${sl.id}"] = sl.privacyUpdatedAt
        }
        lib.collections.forEach { col ->
            if (col.privacyUpdatedAt > 0L && col.id.isNotBlank()) out["pv:c:${col.id}"] = col.privacyUpdatedAt
        }
        return out
    }

    fun hasNewerTombstones(local: ProfileSyncBundle, remote: ProfileSyncBundle?): Boolean {
        val localHiddenTs = parseCwHiddenMap(local.cwHiddenJson)
            .mapValues { it.value.effectiveHiddenAt() }
            .filterValues { it > 0L }
        val localLibTombs = extractLibraryTombstonesMap(local.libraryJson)
        val localWatchedTombs = canonicalWatchedEpisodesFromBundle(local)
            .filterValues { !it.watched && it.completedAt > 0L }
            .mapValues { it.value.completedAt }
        if (remote == null) {
            return local.deletedContinueWatching.isNotEmpty() ||
                local.historyTombstones.isNotEmpty() ||
                local.resumeTombstones.isNotEmpty() ||
                localHiddenTs.isNotEmpty() ||
                localLibTombs.isNotEmpty() ||
                local.bookmarkTombstones.isNotEmpty() ||
                localWatchedTombs.isNotEmpty()
        }
        val remoteHiddenTs = parseCwHiddenMap(remote.cwHiddenJson)
            .mapValues { it.value.effectiveHiddenAt() }
            .filterValues { it > 0L }
        val remoteLibTombs = extractLibraryTombstonesMap(remote.libraryJson)
        val remoteWatchedTombs = canonicalWatchedEpisodesFromBundle(remote)
            .filterValues { !it.watched && it.completedAt > 0L }
            .mapValues { it.value.completedAt }
        return hasNewerMapEntry(remote.deletedContinueWatching, local.deletedContinueWatching) ||
            hasNewerMapEntry(remote.historyTombstones, local.historyTombstones) ||
            hasNewerMapEntry(remote.resumeTombstones, local.resumeTombstones) ||
            hasNewerMapEntry(remoteHiddenTs, localHiddenTs) ||
            hasNewerMapEntry(remoteLibTombs, localLibTombs) ||
            hasNewerMapEntry(remote.bookmarkTombstones, local.bookmarkTombstones) ||
            hasNewerMapEntry(remoteWatchedTombs, localWatchedTombs)
    }

    fun syncProfileBidirectional(
        store: Store,
        serverUrl: String,
        profileId: String,
        pinHash: String,
        initialRemote: ProfileSyncBundle? = null,
        timeoutSec: Long = 12,
        force: Boolean = true,
        getMutationGen: () -> Long = { 0L }
    ): SyncResult {
        val base = requireHttpsBaseUrl(serverUrl)
        if (base.isBlank()) return SyncResult(null, store.loadSyncSnapshot(profileId).rev, false)

        var remoteProfile: PublicProfile? = null
        var remoteState: ProfileSyncBundle? = initialRemote
        var remoteMeta: StartupSocialMeta? = null
        if (remoteState == null) {
            val fetched = fetchStateRemote(base, profileId, pinHash, timeoutSec)
            remoteProfile = fetched.profile
            remoteState = fetched.state
            remoteMeta = fetched.meta
        }

        var effectiveForce = force
        repeat(4) {
            val (local, genBefore) = synchronized(diskLock) {
                val gen = getMutationGen()
                buildLocalBundle(store, profileId) to gen
            }
            if (hasNewerTombstones(local, remoteState)) {
                effectiveForce = true
            }
            val merged = mergeBundles(store, local, remoteState)
            val pulledChanges = !bundlesEqual(local, merged)
            if (pulledChanges) {
                val mutatedBeforePush = synchronized(diskLock) {
                    if (getMutationGen() != genBefore) {
                        true
                    } else {
                        applyBundleToDisk(store, profileId, merged, remoteState?.rev ?: local.rev)
                        false
                    }
                }
                if (mutatedBeforePush) {
                    effectiveForce = true
                    return@repeat
                }
            }
            val needsPush = when {
                remoteState == null -> merged.hasAnyData()
                remoteState!!.schemaVersion < PROFILE_SYNC_SCHEMA_V2 -> true
                else -> !bundlesEqual(merged, remoteState)
            }
            if (!needsPush) {
                val rev = remoteState?.rev ?: local.rev
                val mutatedMidflight = synchronized(diskLock) {
                    if (getMutationGen() != genBefore) {
                        true
                    } else {
                        if (!pulledChanges) {
                            val snap = store.loadSyncSnapshot(profileId)
                            if (snap.rev != rev) {
                                store.saveSyncSnapshot(profileId, snap.copy(rev = rev))
                            }
                        }
                        false
                    }
                }
                if (mutatedMidflight) {
                    effectiveForce = true
                    return@repeat
                }
                return SyncResult(remoteProfile, rev, false, meta = remoteMeta)
            }
            val baseRev = remoteState?.rev ?: 0L
            when (val res = putStateRemote(base, profileId, pinHash, merged, baseRev, timeoutSec, force = effectiveForce)) {
                is PutStateResponse.Ok -> {
                    val mutatedMidflight = synchronized(diskLock) {
                        if (getMutationGen() != genBefore) {
                            true
                        } else if (!res.throttled) {
                            applyBundleToDisk(store, profileId, merged, res.rev)
                            false
                        } else {
                            val snap = store.loadSyncSnapshot(profileId)
                            store.saveSyncSnapshot(
                                profileId,
                                snap.copy(
                                    resumeTombstones = merged.resumeTombstones,
                                    deletedContinueWatching = merged.deletedContinueWatching,
                                    historyTombstones = merged.historyTombstones,
                                    bookmarkTombstones = merged.bookmarkTombstones,
                                    watchedEpisodeTombstones = merged.watchedEpisodeTombstones
                                )
                            )
                            false
                        }
                    }
                    if (mutatedMidflight) {
                        remoteState = fetchStateRemote(base, profileId, pinHash, timeoutSec).state
                        effectiveForce = true
                        return@repeat
                    }
                    return SyncResult(remoteProfile, res.rev, pushed = !res.throttled, throttled = res.throttled, meta = remoteMeta)
                }
                is PutStateResponse.Conflict -> {
                    remoteState = res.remoteState ?: fetchStateRemote(base, profileId, pinHash, timeoutSec).state
                    effectiveForce = true
                }
            }
        }
        val finalRev = remoteState?.rev ?: store.loadSyncSnapshot(profileId).rev
        synchronized(diskLock) {
            val finalLocal = buildLocalBundle(store, profileId)
            val finalMerged = mergeBundles(store, finalLocal, remoteState)
            applyBundleToDisk(store, profileId, finalMerged, finalRev)
        }
        return SyncResult(remoteProfile, finalRev, false, meta = remoteMeta)
    }
}
