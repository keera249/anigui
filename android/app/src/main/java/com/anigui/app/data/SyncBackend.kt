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
        val state: ProfileSyncBundle?
    )

    data class CredentialLoginResult(
        val profile: PublicProfile,
        val pinHash: String,
        val state: ProfileSyncBundle?
    )

    class AuthFailedException(message: String) : IOException(message)

    const val GENERIC_LOGIN_ERROR = "Invalid username or password."

    data class SyncResult(
        val profile: PublicProfile?,
        val rev: Long,
        val pushed: Boolean,
        val throttled: Boolean = false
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

    fun loginRemote(serverUrl: String, id: String, pinHash: String): LoginResult {
        val base = requireHttpsBaseUrl(serverUrl)
        val payload = JSONObject().put("id", id).put("pin_hash", pinHash).toString()
        val (code, body) = HttpClient.postJson("$base/login", payload, timeoutSec = 12, userAgent = HttpClient.SYNC_UA)
        val json = runCatching { JSONObject(body) }.getOrNull()
        if (code == 401 || code == 404) {
            throw AuthFailedException(GENERIC_LOGIN_ERROR)
        }
        if (code != 200 || json == null || !json.optBoolean("ok", false)) {
            throw IOException(json?.optString("error")?.ifBlank { null } ?: "Login failed (HTTP $code)")
        }
        val profile = PublicProfile.fromJson(json.getJSONObject("profile"))
        val state = if (json.isNull("state")) null else ProfileSyncBundle.fromJson(json.getJSONObject("state"))
        return LoginResult(profile, state)
    }

    fun loginWithCredentials(serverUrl: String, username: String, pin: String): CredentialLoginResult {
        val trimmed = username.trim()
        if (trimmed.isBlank() || !isValidPin(pin)) {
            throw AuthFailedException(GENERIC_LOGIN_ERROR)
        }
        val base = requireHttpsBaseUrl(serverUrl)
        val payload = JSONObject().put("username", trimmed).put("pin", pin).toString()
        val (code, body) = HttpClient.postJson("$base/login", payload, timeoutSec = 12, userAgent = HttpClient.SYNC_UA)
        val json = runCatching { JSONObject(body) }.getOrNull()
        if (code == 200 && json != null && json.optBoolean("ok", false)) {
            val profile = PublicProfile.fromJson(json.getJSONObject("profile"))
            val state = if (json.isNull("state")) null else ProfileSyncBundle.fromJson(json.getJSONObject("state"))
            return CredentialLoginResult(profile, hashPin(profile.id, pin), state)
        }
        // Compatibility fallback if remote Worker hasn't been redeployed with { username, pin } yet:
        // Older Worker sees empty `id` and returns 404 "User not found".
        if (code == 404) {
            val profiles = fetchProfiles(serverUrl)
            val matched = profiles.firstOrNull {
                it.id.equals(trimmed, ignoreCase = true) || it.name.trim().equals(trimmed, ignoreCase = true)
            } ?: throw AuthFailedException(GENERIC_LOGIN_ERROR)
            val pinHash = hashPin(matched.id, pin)
            val res = loginRemote(serverUrl, matched.id, pinHash)
            return CredentialLoginResult(res.profile, pinHash, res.state)
        }
        if (code == 401 || code == 400) {
            throw AuthFailedException(GENERIC_LOGIN_ERROR)
        }
        throw IOException(json?.optString("error")?.ifBlank { null } ?: "Login failed (HTTP $code)")
    }

    fun fetchStateRemote(serverUrl: String, id: String, pinHash: String, timeoutSec: Long = 12): LoginResult {
        val base = requireHttpsBaseUrl(serverUrl)
        val payload = JSONObject().put("id", id).put("pin_hash", pinHash).toString()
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
        return LoginResult(profile, state)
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

    fun pushAdminAccounts(serverUrl: String, adminPinHash: String, accounts: List<AccountProfile>) {
        val base = requireHttpsBaseUrl(serverUrl)
        val payload = JSONObject().apply {
            put("admin_pin_hash", adminPinHash)
            put("accounts", JSONArray().apply { accounts.forEach { put(it.toJson()) } })
        }.toString()
        val (code, body) = HttpClient.postJson("$base/admin/accounts", payload, timeoutSec = 12, userAgent = HttpClient.SYNC_UA)
        val json = runCatching { JSONObject(body) }.getOrNull()
        if (code != 200 || json == null || !json.optBoolean("ok", false)) {
            throw IOException(json?.optString("error")?.ifBlank { null } ?: "Admin sync failed (HTTP $code)")
        }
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
        if (remoteState == null) {
            val fetched = fetchStateRemote(base, profileId, pinHash, timeoutSec)
            remoteProfile = fetched.profile
            remoteState = fetched.state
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
                return SyncResult(remoteProfile, rev, false)
            }
            val baseRev = remoteState?.rev ?: 0L
            when (val res = putStateRemote(base, profileId, pinHash, merged, baseRev, timeoutSec, force = force)) {
                is PutStateResponse.Ok -> {
                    applyBundleToDisk(store, profileId, merged, res.rev)
                    return SyncResult(remoteProfile, res.rev, pushed = !res.throttled, throttled = res.throttled)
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
        return SyncResult(remoteProfile, rev, false)
    }
}
