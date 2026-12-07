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
        adminId: String = ADMIN_USER_ID
    ) {
        val base = requireHttpsBaseUrl(serverUrl)
        val payload = JSONObject().apply {
            put("id", normalizeUsername(adminId))
            put("pin_hash", adminPinHash.trim().lowercase())
            put("admin_pin_hash", adminPinHash.trim().lowercase())
            put("accounts", JSONArray().apply { accounts.forEach { put(it.toJson()) } })
        }.toString()
        val (code, body) = HttpClient.postJson("$base/admin/accounts", payload, timeoutSec = 12, userAgent = HttpClient.SYNC_UA)
        val json = runCatching { JSONObject(body) }.getOrNull()
        if (code != 200 || json == null || !json.optBoolean("ok", false)) {
            throw IOException(json?.optString("error")?.ifBlank { null } ?: "Admin sync failed (HTTP $code)")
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
            friends = friends,
            incomingRequests = incoming,
            outgoingRequests = outgoing,
            unreadRecommendationsCount = json.optInt("unread_recommendations_count", recs.count { !it.isRead }),
            pendingFriendRequestsCount = json.optInt("pending_friend_requests_count", incoming.size)
        )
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

    // --- Bidirectional Sync & Exact Ani-GUI v2 Merge ---
    fun buildLocalBundle(store: Store, profileId: String): ProfileSyncBundle {
        val snap = store.loadSyncSnapshot(profileId)
        val lib = store.loadLibrary(profileId)
        val hsts = store.loadHistoryRaw(profileId)
        val hiddenMap = store.loadCwHidden(profileId)
        val hiddenJson = JSONObject().apply { hiddenMap.forEach { (k, v) -> put(k, v.toJson()) } }.toString(2)
        val diskResumes = store.loadAllResumeFiles(profileId)
        val now = nowUnix()

        // Detect locally deleted resume files against snapshot
        val tombstones = snap.resumeTombstones.toMutableMap()
        for ((name, knownTs) in snap.knownResumeFiles) {
            if (!diskResumes.containsKey(name)) {
                val delTs = maxOf(now, knownTs + 1L)
                tombstones[name] = maxOf(tombstones[name] ?: 0L, delTs)
            }
        }
        // Clear tombstone if recreated with newer saved_at
        for ((name, text) in diskResumes) {
            val fileTs = store.parseResumeConf(text)?.savedAt ?: 0L
            val tombTs = tombstones[name] ?: 0L
            if (tombTs > 0L && fileTs > tombTs) {
                tombstones.remove(name)
            }
        }

        return ProfileSyncBundle(
            profileId = profileId,
            schemaVersion = PROFILE_SYNC_SCHEMA_V2,
            rev = snap.rev,
            updatedAt = now,
            libraryJson = lib.toJsonString(),
            aniHsts = hsts,
            cwHiddenJson = hiddenJson,
            resumeFiles = diskResumes,
            resumeTombstones = tombstones
        )
    }

    fun applyBundleToDisk(store: Store, profileId: String, bundle: ProfileSyncBundle, newRev: Long) {
        if (!bundle.libraryJson.isNullOrBlank()) {
            store.saveLibrary(profileId, LibraryState.fromJsonString(bundle.libraryJson))
        }
        if (bundle.aniHsts != null) {
            store.saveHistoryRaw(profileId, bundle.aniHsts)
        }
        if (!bundle.cwHiddenJson.isNullOrBlank()) {
            runCatching {
                val obj = JSONObject(bundle.cwHiddenJson)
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
        store.saveSyncSnapshot(
            profileId,
            ProfileSyncSnapshot(
                rev = newRev,
                knownResumeFiles = knownTs,
                resumeTombstones = bundle.resumeTombstones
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
            .filterKeys { it !in DEFAULT_COLLECTION_IDS }
        val statusTombs = mergeMaxMap(local.statusTombstones, remote.statusTombstones)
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
            if (!isDef && delTs > maxUpdated) continue
            val name = when {
                l != null && r != null -> if (r.updatedAt >= l.updatedAt) r.name else l.name
                r != null -> r.name
                else -> l!!.name
            }
            survivingLists[lid] = StatusList(
                id = lid,
                name = name,
                isDefault = isDef,
                items = emptyList(),
                updatedAt = maxOf(l?.updatedAt ?: 0L, r?.updatedAt ?: 0L),
                itemUpdatedAt = emptyMap()
            )
        }

        // Resolve winning list per anilist_id (highest item_updated_at wins, remote on tie)
        data class Winner(val listId: String, val ts: Long, val isRemote: Boolean)
        val winners = mutableMapOf<String, Winner>()
        fun consider(sl: StatusList, isRemote: Boolean) {
            if (!survivingLists.containsKey(sl.id)) return
            for (alId in sl.items) {
                val ts = sl.itemUpdatedAt[alId] ?: sl.updatedAt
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
            if (tomb > w.ts) continue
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
            val isDef = cid in DEFAULT_COLLECTION_IDS
            val maxUpdated = maxOf(
                l?.updatedAt ?: 0L,
                r?.updatedAt ?: 0L,
                l?.itemUpdatedAt?.values?.maxOrNull() ?: 0L,
                r?.itemUpdatedAt?.values?.maxOrNull() ?: 0L
            )
            val delTs = deletedCols[cid] ?: 0L
            if (!isDef && delTs > maxUpdated) continue
            val name = when {
                l != null && r != null -> if (r.updatedAt >= l.updatedAt) r.name else l.name
                r != null -> r.name
                else -> l!!.name
            }
            val itemTs = mutableMapOf<String, Long>()
            l?.items?.forEach { alId ->
                val ts = l.itemUpdatedAt[alId] ?: l.updatedAt
                itemTs[alId] = maxOf(itemTs[alId] ?: 0L, ts)
            }
            r?.items?.forEach { alId ->
                val ts = r.itemUpdatedAt[alId] ?: r.updatedAt
                itemTs[alId] = maxOf(itemTs[alId] ?: 0L, ts)
            }
            val remMap = colRemovals[cid].orEmpty()
            val kept = itemTs.entries
                .filter { (alId, ts) -> (remMap[alId] ?: 0L) <= ts }
                .sortedByDescending { it.value }
            mergedCols.add(
                AnimeCollection(
                    id = cid,
                    name = name,
                    items = kept.map { it.key },
                    updatedAt = maxOf(l?.updatedAt ?: 0L, r?.updatedAt ?: 0L),
                    itemUpdatedAt = kept.associate { it.key to it.value }
                )
            )
        }

        return LibraryState(
            version = 1,
            statusLists = mergedStatusLists,
            collections = mergedCols,
            catalog = catalog,
            statusTombstones = statusTombs,
            deletedListIds = deletedLists,
            collectionRemovals = colRemovals,
            deletedCollectionIds = deletedCols
        ).ensureDefaults()
    }

    private fun mergeMaxMap(a: Map<String, Long>, b: Map<String, Long>): Map<String, Long> {
        val out = a.toMutableMap()
        for ((k, v) in b) out[k] = maxOf(out[k] ?: 0L, v)
        return out
    }

    fun mergeBundles(store: Store, local: ProfileSyncBundle, remote: ProfileSyncBundle?): ProfileSyncBundle {
        if (remote == null) return local
        if (!local.hasAnyData() && remote.hasAnyData()) {
            return remote.copy(schemaVersion = PROFILE_SYNC_SCHEMA_V2)
        }

        // 1. Library
        val mergedLib = mergeLibraries(
            LibraryState.fromJsonString(local.libraryJson),
            LibraryState.fromJsonString(remote.libraryJson)
        )

        // 2. ani_hsts
        val hstsMap = mutableMapOf<String, WatchHistoryEntry>()
        store.parseHistoryLines(local.aniHsts).forEach { e -> hstsMap[e.anilistId] = e }
        store.parseHistoryLines(remote.aniHsts).forEach { r ->
            val l = hstsMap[r.anilistId]
            if (l == null || r.timestamp > l.timestamp ||
                (r.timestamp == l.timestamp && (r.epNo.toDoubleOrNull() ?: 0.0) >= (l.epNo.toDoubleOrNull() ?: 0.0))
            ) {
                hstsMap[r.anilistId] = r
            }
        }
        val mergedHsts = buildString {
            hstsMap.values.sortedWith(compareBy<WatchHistoryEntry> { it.timestamp }.thenBy { it.anilistId }).forEach { e ->
                append("${e.epNo}\tal:${e.anilistId}\t${e.title}\t${e.timestamp}\n")
            }
        }

        // 3. cw_hidden_json
        val hidden = mutableMapOf<String, HiddenCwEntry>()
        fun parseHidden(raw: String?) {
            if (raw.isNullOrBlank()) return
            runCatching {
                val obj = JSONObject(raw)
                obj.keys().forEach { k ->
                    obj.optJSONObject(k)?.let { eObj ->
                        val e = HiddenCwEntry.fromJson(eObj)
                        val cur = hidden[k]
                        if (cur == null || e.historyTimestamp >= cur.historyTimestamp) hidden[k] = e
                    }
                }
            }
        }
        parseHidden(local.cwHiddenJson)
        parseHidden(remote.cwHiddenJson)
        val mergedHiddenJson = JSONObject().apply { hidden.forEach { (k, v) -> put(k, v.toJson()) } }.toString(2)

        // 4. resume_files + resume_tombstones
        val mergedTombs = mergeMaxMap(local.resumeTombstones, remote.resumeTombstones)
        val mergedResumes = linkedMapOf<String, String>()
        val allResumeKeys = (local.resumeFiles.keys + remote.resumeFiles.keys)
            .filter { !it.contains('/') && !it.contains('\\') && it.endsWith(".conf") }
        for (key in allResumeKeys) {
            val lText = local.resumeFiles[key]
            val rText = remote.resumeFiles[key]
            val lInfo = lText?.let { store.parseResumeConf(it) }
            val rInfo = rText?.let { store.parseResumeConf(it) }
            val (winText, winTs) = when {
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
                else -> lText!! to (lInfo?.savedAt ?: 0L)
            }
            val tombTs = mergedTombs[key] ?: 0L
            if (tombTs > winTs) continue
            mergedResumes[key] = winText
        }

        return ProfileSyncBundle(
            profileId = local.profileId,
            schemaVersion = PROFILE_SYNC_SCHEMA_V2,
            rev = remote.rev,
            updatedAt = maxOf(local.updatedAt, remote.updatedAt, nowUnix()),
            libraryJson = mergedLib.toJsonString(),
            aniHsts = mergedHsts,
            cwHiddenJson = mergedHiddenJson,
            resumeFiles = mergedResumes,
            resumeTombstones = mergedTombs
        )
    }

    private fun bundlesEqual(a: ProfileSyncBundle, b: ProfileSyncBundle?): Boolean {
        if (b == null) return false
        return a.libraryJson == b.libraryJson &&
            (a.aniHsts ?: "") == (b.aniHsts ?: "") &&
            (a.cwHiddenJson ?: "{}") == (b.cwHiddenJson ?: "{}") &&
            a.resumeFiles == b.resumeFiles &&
            a.resumeTombstones == b.resumeTombstones
    }

    fun syncProfileBidirectional(
        store: Store,
        serverUrl: String,
        profileId: String,
        pinHash: String,
        initialRemote: ProfileSyncBundle? = null,
        timeoutSec: Long = 12,
        force: Boolean = true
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

        repeat(3) {
            val local = buildLocalBundle(store, profileId)
            val merged = mergeBundles(store, local, remoteState)
            val needsPush = when {
                remoteState == null -> merged.hasAnyData()
                remoteState!!.schemaVersion < PROFILE_SYNC_SCHEMA_V2 -> true
                else -> !bundlesEqual(merged, remoteState)
            }
            if (!needsPush) {
                val rev = remoteState?.rev ?: local.rev
                applyBundleToDisk(store, profileId, merged, rev)
                return SyncResult(remoteProfile, rev, false, meta = remoteMeta)
            }
            val baseRev = remoteState?.rev ?: 0L
            when (val res = putStateRemote(base, profileId, pinHash, merged, baseRev, timeoutSec, force = force)) {
                is PutStateResponse.Ok -> {
                    applyBundleToDisk(store, profileId, merged, res.rev)
                    return SyncResult(remoteProfile, res.rev, pushed = !res.throttled, throttled = res.throttled, meta = remoteMeta)
                }
                is PutStateResponse.Conflict -> {
                    remoteState = res.remoteState ?: fetchStateRemote(base, profileId, pinHash, timeoutSec).state
                }
            }
        }
        val finalLocal = buildLocalBundle(store, profileId)
        val finalMerged = mergeBundles(store, finalLocal, remoteState)
        val rev = remoteState?.rev ?: finalLocal.rev
        applyBundleToDisk(store, profileId, finalMerged, rev)
        return SyncResult(remoteProfile, rev, false, meta = remoteMeta)
    }
}
