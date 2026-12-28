package com.anigui.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class SavedSession(
    val profileId: String,
    val pinHash: String,
    val profile: PublicProfile,
    val savedAt: Long = nowUnix()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("version", 1)
        put("profile_id", profileId)
        put("pin_hash", pinHash)
        put("saved_at", savedAt)
        put(
            "profile",
            JSONObject().apply {
                put("id", profile.id)
                put("name", profile.name)
                put("is_admin", profile.isAdmin)
                put("using_default_pin", profile.usingDefaultPin)
                if (profile.avatar != null) put("avatar", profile.avatar) else put("avatar", JSONObject.NULL)
                put("updated_at", profile.updatedAt)
            }
        )
    }

    companion object {
        fun fromJson(o: JSONObject): SavedSession? {
            val pid = o.optString("profile_id", "").trim()
            val ph = o.optString("pin_hash", "").trim()
            val profObj = o.optJSONObject("profile") ?: return null
            if (pid.isBlank() || ph.isBlank()) return null
            return SavedSession(
                profileId = pid,
                pinHash = ph,
                profile = PublicProfile.fromJson(profObj),
                savedAt = o.optLong("saved_at", 0L)
            )
        }
    }
}

class Store(private val context: Context) {
    val rootDir: File = File(context.filesDir, "ani-cli").apply { mkdirs() }
    val profilesRoot: File = File(rootDir, "profiles").apply { mkdirs() }
    val subsCacheDir: File = File(context.cacheDir, "subs-ar").apply { mkdirs() }
    val bookmarkThumbsDir: File = File(context.cacheDir, "bookmark_thumbs").apply { mkdirs() }

    fun bookmarkThumbFile(bookmarkId: String): File {
        val safe = bookmarkId.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "bm" }
        return File(bookmarkThumbsDir, "$safe.jpg")
    }

    /**
     * Default download location creates an `E-MA` folder inside the public system Downloads
     * directory (e.g., `/storage/emulated/0/Download/E-MA`), falling back to app-external
     * Downloads if shared storage is unavailable on the device.
     */
    fun defaultPublicDownloadsDir(): File {
        @Suppress("DEPRECATION")
        val sysDl = android.os.Environment.getExternalStoragePublicDirectory(
            android.os.Environment.DIRECTORY_DOWNLOADS
        ) ?: context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS)
            ?: context.getExternalFilesDir(null)
            ?: context.filesDir
        return File(sysDl, "E-MA")
    }

    val downloadsDir: File
        get() {
            val custom = loadSettings().customDownloadDir.trim()
            val chosen = if (custom.isNotBlank()) File(custom) else defaultPublicDownloadsDir()
            runCatching { chosen.mkdirs() }
            return chosen
        }

    fun hasStorageAccessFor(dir: File = downloadsDir): Boolean {
        val privRoot = context.getExternalFilesDir(null)?.absolutePath
        if (dir.absolutePath.startsWith(context.filesDir.absolutePath) ||
            (privRoot != null && dir.absolutePath.startsWith(privRoot))
        ) {
            return true
        }
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            android.os.Environment.isExternalStorageManager() && isDirectoryWritable(dir)
        } else {
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED && isDirectoryWritable(dir)
        }
    }

    fun isDirectoryWritable(dir: File): Boolean = runCatching {
        if (!dir.exists() && !dir.mkdirs()) return false
        val probe = File(dir, ".ani_probe_${System.nanoTime()}")
        probe.writeText("ok")
        probe.delete()
        true
    }.getOrDefault(false)

    private val accountsFile = File(rootDir, "accounts.json")
    private val syncConfigFile = File(rootDir, "sync-config.json")
    private val settingsFile = File(rootDir, "gui-settings.json")
    private val downloadsManifestFile = File(rootDir, "downloads.json")
    private val sessionFile = File(rootDir, "session.dat")
    private val broadcastStateFile = File(rootDir, "broadcast-state.json")
    private val updateNotificationStateFile = File(rootDir, "notified-update.json")
    private val hideFillerFile = File(rootDir, "hide-filler.json")

    fun profileDir(profileId: String): File = File(profilesRoot, sanitizeId(profileId)).apply { mkdirs() }
    fun resumeDir(profileId: String): File = File(profileDir(profileId), "mpv/resume").apply { mkdirs() }
    fun libraryFile(profileId: String): File = File(profileDir(profileId), "library.json")
    fun historyFile(profileId: String): File = File(profileDir(profileId), "ani-hsts")
    fun cwHiddenFile(profileId: String): File = File(profileDir(profileId), "cw-hidden.json")
    fun syncSnapshotFile(profileId: String): File = File(profileDir(profileId), "sync-snapshot.json")
    fun notifiedEpisodesFile(profileId: String): File = File(profileDir(profileId), "notified-episodes.json")
    fun notifiedSocialFile(profileId: String): File = File(profileDir(profileId), "notified-social.json")
    fun bookmarksFile(profileId: String): File = File(profileDir(profileId), "bookmarks.json")
    fun bookmarkTombstonesFile(profileId: String): File = File(profileDir(profileId), "bookmark-tombstones.json")
    fun watchedEpisodesFile(profileId: String): File = File(profileDir(profileId), "watched-episodes.json")
    fun watchedEpisodeTombstonesFile(profileId: String): File = File(profileDir(profileId), "watched-episode-tombstones.json")

    private fun sanitizeId(id: String): String =
        id.lowercase().replace(Regex("[^a-z0-9_-]"), "_").ifBlank { "user" }

    fun writeAtomic(file: File, content: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp.${System.nanoTime()}")
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(content, Charsets.UTF_8)
            tmp.delete()
        }
    }

    // --- Settings ---
    fun loadSettings(): AppSettings {
        if (!settingsFile.exists()) return AppSettings()
        return try {
            AppSettings.fromJson(JSONObject(settingsFile.readText(Charsets.UTF_8)))
        } catch (_: Exception) {
            AppSettings()
        }
    }

    fun saveSettings(settings: AppSettings) {
        writeAtomic(settingsFile, settings.toJson().toString(2))
    }

    fun loadHideFillerIds(): Set<String> {
        if (!hideFillerFile.exists()) return emptySet()
        return runCatching {
            val arr = JSONArray(hideFillerFile.readText(Charsets.UTF_8))
            buildSet {
                for (i in 0 until arr.length()) {
                    arr.optString(i, "").trim().takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }.getOrDefault(emptySet())
    }

    fun saveHideFillerIds(ids: Set<String>) {
        val arr = JSONArray().apply { ids.sorted().forEach { put(it) } }
        writeAtomic(hideFillerFile, arr.toString())
    }

    // --- Sync Server Config ---
    fun loadSyncServerUrl(): String {
        if (!syncConfigFile.exists()) return DEFAULT_SYNC_SERVER_URL
        return try {
            val u = JSONObject(syncConfigFile.readText(Charsets.UTF_8)).optString("server_url", "").trim().trimEnd('/')
            if (u.isEmpty()) "" else if (u.startsWith("https://", ignoreCase = true)) u else ""
        } catch (_: Exception) {
            DEFAULT_SYNC_SERVER_URL
        }
    }

    fun saveSyncServerUrl(url: String) {
        val clean = url.trim().trimEnd('/')
        val obj = JSONObject().put("server_url", clean)
        writeAtomic(syncConfigFile, obj.toString(2))
    }

    // --- Per-Title Saved Subtitle Delay ---
    private val subDelaysFile: File
        get() = File(rootDir, "sub-delays.json")

    fun loadSavedSubDelayMs(mediaId: String): Long? {
        val key = mediaId.trim()
        if (key.isEmpty() || !subDelaysFile.exists()) return null
        return runCatching {
            val obj = JSONObject(subDelaysFile.readText(Charsets.UTF_8))
            if (!obj.has(key) || obj.isNull(key)) null else obj.optLong(key, 0L).takeIf { it != 0L }
        }.getOrNull()
    }

    fun saveSubDelayMs(mediaId: String, delayMs: Long) {
        val key = mediaId.trim()
        if (key.isEmpty()) return
        runCatching {
            val obj = if (subDelaysFile.exists()) {
                runCatching { JSONObject(subDelaysFile.readText(Charsets.UTF_8)) }.getOrDefault(JSONObject())
            } else {
                JSONObject()
            }
            if (delayMs == 0L) {
                obj.remove(key)
            } else {
                obj.put(key, delayMs)
            }
            writeAtomic(subDelaysFile, obj.toString(2))
        }
    }

    // --- Encrypted Persistent Local Session (AES-256-GCM) ---
    private fun sessionSecretKey(): SecretKeySpec {
        val material = "ani-gui-android-session-v1:${context.packageName}:${context.filesDir.absolutePath}"
        val keyBytes = MessageDigest.getInstance("SHA-256").digest(material.toByteArray(Charsets.UTF_8))
        return SecretKeySpec(keyBytes, "AES")
    }

    fun saveSession(session: SavedSession) {
        try {
            val plaintext = session.toJson().toString().toByteArray(Charsets.UTF_8)
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, sessionSecretKey(), GCMParameterSpec(128, iv))
            val ciphertext = cipher.doFinal(plaintext)
            val magic = "AGSS1".toByteArray(Charsets.US_ASCII)
            val blob = ByteArray(magic.size + iv.size + ciphertext.size)
            System.arraycopy(magic, 0, blob, 0, magic.size)
            System.arraycopy(iv, 0, blob, magic.size, iv.size)
            System.arraycopy(ciphertext, 0, blob, magic.size + iv.size, ciphertext.size)

            sessionFile.parentFile?.mkdirs()
            val tmp = File(sessionFile.parentFile, "${sessionFile.name}.tmp.${System.nanoTime()}")
            tmp.writeBytes(blob)
            if (!tmp.renameTo(sessionFile)) {
                sessionFile.writeBytes(blob)
                tmp.delete()
            }
        } catch (_: Exception) {
        }
    }

    fun loadSession(): SavedSession? {
        if (!sessionFile.exists()) return null
        return try {
            val raw = sessionFile.readBytes()
            val magic = "AGSS1".toByteArray(Charsets.US_ASCII)
            if (raw.size <= magic.size + 12) return null
            for (i in magic.indices) {
                if (raw[i] != magic[i]) return null
            }
            val iv = raw.copyOfRange(magic.size, magic.size + 12)
            val ciphertext = raw.copyOfRange(magic.size + 12, raw.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, sessionSecretKey(), GCMParameterSpec(128, iv))
            val plaintext = cipher.doFinal(ciphertext)
            SavedSession.fromJson(JSONObject(String(plaintext, Charsets.UTF_8)))
        } catch (_: Exception) {
            null
        }
    }

    fun clearSession() {
        if (sessionFile.exists()) {
            runCatching { sessionFile.delete() }
        }
    }

    // --- Accounts ---
    fun loadAccounts(): List<AccountProfile> {
        if (!accountsFile.exists()) return listOf(defaultAdminAccount())
        return try {
            val obj = JSONObject(accountsFile.readText(Charsets.UTF_8))
            val arr = obj.optJSONArray("profiles") ?: return listOf(defaultAdminAccount())
            val list = mutableListOf<AccountProfile>()
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { list.add(AccountProfile.fromJson(it)) }
            }
            if (list.none { it.id == ADMIN_USER_ID }) list.add(0, defaultAdminAccount())
            list
        } catch (_: Exception) {
            listOf(defaultAdminAccount())
        }
    }

    fun saveAccounts(accounts: List<AccountProfile>) {
        val obj = JSONObject().apply {
            put("version", 1)
            put("profiles", JSONArray().apply { accounts.forEach { put(it.toJson()) } })
        }
        writeAtomic(accountsFile, obj.toString(2))
    }

    fun defaultAdminAccount(): AccountProfile = AccountProfile(
        id = ADMIN_USER_ID,
        name = ADMIN_USER_NAME,
        isAdmin = true,
        pinHash = hashPin(ADMIN_USER_ID, DEFAULT_ADMIN_PIN),
        usingDefaultPin = true,
        avatar = null,
        updatedAt = nowUnix()
    )

    // --- Library ---
    fun loadLibrary(profileId: String): LibraryState {
        val f = libraryFile(profileId)
        if (!f.exists()) return LibraryState()
        return LibraryState.fromJsonString(f.readText(Charsets.UTF_8))
    }

    fun saveLibrary(profileId: String, lib: LibraryState) {
        writeAtomic(libraryFile(profileId), lib.toJsonString())
    }

    // --- Timestamp Bookmarks (sync-safe) ---
    fun loadBookmarks(profileId: String): List<TimestampBookmark> {
        val f = bookmarksFile(profileId)
        if (!f.exists()) return emptyList()
        return runCatching { TimestampBookmark.listFromJsonString(f.readText(Charsets.UTF_8)) }
            .getOrDefault(emptyList())
    }

    fun saveBookmarks(profileId: String, items: List<TimestampBookmark>) {
        writeAtomic(bookmarksFile(profileId), TimestampBookmark.listToJsonString(items))
    }

    fun loadBookmarkTombstones(profileId: String): Map<String, Long> {
        val f = bookmarkTombstonesFile(profileId)
        if (!f.exists()) return emptyMap()
        return runCatching {
            val obj = JSONObject(f.readText(Charsets.UTF_8))
            val out = linkedMapOf<String, Long>()
            obj.keys().forEach { k ->
                val ts = obj.optLong(k, 0L)
                if (k.isNotBlank() && ts > 0L) out[k] = ts
            }
            out
        }.getOrDefault(emptyMap())
    }

    fun saveBookmarkTombstones(profileId: String, map: Map<String, Long>) {
        val obj = JSONObject()
        map.toSortedMap().forEach { (k, v) -> if (k.isNotBlank() && v > 0L) obj.put(k, v) }
        writeAtomic(bookmarkTombstonesFile(profileId), obj.toString())
    }

    // --- Episode Watched Status & Anti-Resurrection Unwatch Tombstones ---
    fun loadWatchedEpisodes(profileId: String): Map<String, WatchedEpisodeEntry> {
        val f = watchedEpisodesFile(profileId)
        if (!f.exists()) return emptyMap()
        return runCatching { WatchedEpisodeEntry.mapFromJsonString(f.readText(Charsets.UTF_8)) }
            .getOrDefault(emptyMap())
    }

    fun saveWatchedEpisodes(profileId: String, map: Map<String, WatchedEpisodeEntry>) {
        writeAtomic(watchedEpisodesFile(profileId), WatchedEpisodeEntry.mapToJsonString(map))
    }

    fun loadWatchedEpisodeTombstones(profileId: String): Map<String, Long> {
        val f = watchedEpisodeTombstonesFile(profileId)
        if (!f.exists()) return emptyMap()
        return runCatching {
            val obj = JSONObject(f.readText(Charsets.UTF_8))
            val out = sortedMapOf<String, Long>()
            obj.keys().forEach { k ->
                val nk = normalizeWatchedEpisodeKey(k)
                val ts = obj.optLong(k, 0L)
                if (nk.isNotBlank() && ts > 0L) out[nk] = ts
            }
            out
        }.getOrDefault(emptyMap())
    }

    fun saveWatchedEpisodeTombstones(profileId: String, map: Map<String, Long>) {
        val obj = JSONObject()
        map.toSortedMap().forEach { (k, v) ->
            val nk = normalizeWatchedEpisodeKey(k)
            if (nk.isNotBlank() && v > 0L) obj.put(nk, v)
        }
        writeAtomic(watchedEpisodeTombstonesFile(profileId), obj.toString())
    }

    fun loadAllResumesByAnime(profileId: String): Map<String, Map<String, ResumeInfo>> {
        val out = mutableMapOf<String, MutableMap<String, ResumeInfo>>()
        val files = resumeDir(profileId).listFiles() ?: return emptyMap()
        for (f in files) {
            if (!f.isFile || !f.name.endsWith(".conf")) continue
            val (mediaId, epNo) = parseResumeFilenameKey(f.name) ?: continue
            val cleanAl = normalizeWatchedMediaId(mediaId)
            if (cleanAl.isBlank() || epNo.isBlank()) continue
            val info = runCatching { parseResumeConf(f.readText(Charsets.UTF_8)) }.getOrNull() ?: continue
            out.getOrPut(cleanAl) { mutableMapOf() }[epNo] = info
        }
        return out
    }

    private fun deleteAndTombstoneResumeLocked(profileId: String, cleanAl: String, epNo: String, ts: Long): Boolean {
        val key = resumeKey(cleanAl, epNo)
        val f = File(resumeDir(profileId), key)
        if (!f.exists()) return false
        f.delete()
        val snap = loadSyncSnapshot(profileId)
        val nextKnown = snap.knownResumeFiles.toMutableMap().also { it.remove(key) }
        val nextTombs = snap.resumeTombstones.toMutableMap().also {
            it[key] = maxOf(it[key] ?: 0L, ts.coerceAtLeast(1L))
        }
        saveSyncSnapshot(profileId, snap.copy(knownResumeFiles = nextKnown, resumeTombstones = nextTombs))
        return true
    }

    fun markEpisodeWatchedWithCascade(
        profileId: String,
        mediaId: String,
        epNo: String,
        seasonEpisodes: List<String>,
        nowSec: Long = nowUnix()
    ): Boolean {
        val cleanAl = normalizeWatchedMediaId(mediaId)
        val cleanEp = epNo.trim()
        if (cleanAl.isBlank() || cleanEp.isBlank()) return false
        val targetKey = watchedEpisodeKey(cleanAl, cleanEp)
        val prevEps = precedingEpisodesInSeason(seasonEpisodes, cleanEp)
        val now = nowSec.coerceAtLeast(1L)
        synchronized(SyncBackend.diskLock) {
            val map = loadWatchedEpisodes(profileId).toMutableMap()
            val tombs = loadWatchedEpisodeTombstones(profileId).toMutableMap()
            var changed = false

            val prevTomb = tombs.remove(targetKey) ?: 0L
            val existingTarget = map[targetKey]
            if (existingTarget == null || existingTarget.autoCascaded || prevTomb > 0L) {
                val ts = maxOf(now, prevTomb + 1L, existingTarget?.completedAt ?: 0L)
                map[targetKey] = WatchedEpisodeEntry(completedAt = ts, autoCascaded = false)
                changed = true
            }
            if (deleteAndTombstoneResumeLocked(profileId, cleanAl, cleanEp, now)) {
                changed = true
            }

            // Cascade preceding episodes WITHOUT touching ani-hsts or Watch Stats / Monthly Recap
            for (prevEp in prevEps) {
                val pk = watchedEpisodeKey(cleanAl, prevEp)
                if (pk.isBlank() || map.containsKey(pk)) continue
                val ptomb = tombs.remove(pk) ?: 0L
                val ts = maxOf(now, ptomb + 1L)
                map[pk] = WatchedEpisodeEntry(completedAt = ts, autoCascaded = true)
                deleteAndTombstoneResumeLocked(profileId, cleanAl, prevEp, ts)
                changed = true
            }

            if (changed) {
                saveWatchedEpisodes(profileId, map)
                saveWatchedEpisodeTombstones(profileId, tombs)
                val snap = loadSyncSnapshot(profileId)
                saveSyncSnapshot(profileId, snap.copy(watchedEpisodeTombstones = tombs))
            }
            return changed
        }
    }

    fun setEpisodesWatchedManual(
        profileId: String,
        mediaId: String,
        episodes: List<String>,
        watched: Boolean,
        nowSec: Long = nowUnix()
    ): Boolean {
        val cleanAl = normalizeWatchedMediaId(mediaId)
        if (cleanAl.isBlank() || episodes.isEmpty()) return false
        val now = nowSec.coerceAtLeast(1L)
        synchronized(SyncBackend.diskLock) {
            val map = loadWatchedEpisodes(profileId).toMutableMap()
            val tombs = loadWatchedEpisodeTombstones(profileId).toMutableMap()
            var changed = false
            for (ep in episodes) {
                val cleanEp = ep.trim()
                val key = watchedEpisodeKey(cleanAl, cleanEp)
                if (key.isBlank()) continue
                if (watched) {
                    val prevTomb = tombs.remove(key) ?: 0L
                    val prevTs = map[key]?.completedAt ?: 0L
                    val ts = maxOf(now, prevTomb + 1L, prevTs)
                    map[key] = WatchedEpisodeEntry(completedAt = ts, autoCascaded = false)
                    deleteAndTombstoneResumeLocked(profileId, cleanAl, cleanEp, ts)
                    changed = true
                } else {
                    val prevTs = map.remove(key)?.completedAt ?: 0L
                    val prevTomb = tombs[key] ?: 0L
                    val delTs = maxOf(now, prevTs + 1L, prevTomb + 1L)
                    tombs[key] = delTs
                    changed = true
                }
            }
            if (changed) {
                saveWatchedEpisodes(profileId, map)
                saveWatchedEpisodeTombstones(profileId, tombs)
                val snap = loadSyncSnapshot(profileId)
                saveSyncSnapshot(profileId, snap.copy(watchedEpisodeTombstones = tombs))
            }
            return changed
        }
    }

    fun markAllPreviousWatched(
        profileId: String,
        mediaId: String,
        targetEp: String,
        seasonEpisodes: List<String>,
        nowSec: Long = nowUnix()
    ): Boolean {
        val prevEps = precedingEpisodesInSeason(seasonEpisodes, targetEp)
        if (prevEps.isEmpty()) return false
        val current = loadWatchedEpisodes(profileId)
        val cleanAl = normalizeWatchedMediaId(mediaId)
        val unwatchedPrev = prevEps.filter { ep ->
            val k = watchedEpisodeKey(cleanAl, ep)
            k.isNotBlank() && !current.containsKey(k)
        }
        if (unwatchedPrev.isEmpty()) return false
        return setEpisodesWatchedManual(profileId, cleanAl, unwatchedPrev, watched = true, nowSec = nowSec)
    }

    // --- Watch History (ani-hsts) & Resume & Continue Watching Hidden ---
    fun loadHistoryRaw(profileId: String): String? {
        val f = historyFile(profileId)
        return if (f.exists()) f.readText(Charsets.UTF_8) else null
    }

    fun saveHistoryRaw(profileId: String, raw: String) {
        writeAtomic(historyFile(profileId), raw)
    }

    fun loadCwHidden(profileId: String): MutableMap<String, HiddenCwEntry> {
        val f = cwHiddenFile(profileId)
        val out = mutableMapOf<String, HiddenCwEntry>()
        if (!f.exists()) return out
        return try {
            val obj = JSONObject(f.readText(Charsets.UTF_8))
            obj.keys().forEach { k ->
                obj.optJSONObject(k)?.let { out[k] = HiddenCwEntry.fromJson(it) }
            }
            out
        } catch (_: Exception) {
            out
        }
    }

    fun saveCwHidden(profileId: String, hidden: Map<String, HiddenCwEntry>) {
        val obj = JSONObject()
        hidden.forEach { (k, v) -> obj.put(k, v.toJson()) }
        writeAtomic(cwHiddenFile(profileId), obj.toString(2))
    }

    fun resumeKey(anilistId: String, epNo: String, fallbackTitle: String = ""): String {
        val raw = if (anilistId.isNotBlank()) "al_${anilistId}_ep_$epNo" else "local_${fallbackTitle}_ep_$epNo"
        val sb = StringBuilder()
        for (ch in raw) {
            if (ch.isLetterOrDigit() || ch == '.' || ch == '_' || ch == '-') {
                sb.append(ch)
            } else {
                sb.append("_%02x".format(ch.code and 0xFF))
            }
        }
        return sb.toString().take(200) + ".conf"
    }

    fun parseResumeConf(text: String): ResumeInfo? = Store.parseResumeConf(text)

    fun formatResumeConf(posSecs: Double, durationSecs: Double, savedAt: Long = nowUnix()): String {
        val safePos = if (posSecs.isFinite() && posSecs > 0.0) posSecs else 0.0
        val safeDur = if (durationSecs.isFinite() && durationSecs > 0.0) durationSecs else 0.0
        return buildString {
            appendLine("pos=%.2f".format(java.util.Locale.US, safePos))
            appendLine("duration=%.2f".format(java.util.Locale.US, safeDur))
            appendLine("saved_at=$savedAt")
            appendLine("pos_str=${formatTimeMmSs(safePos)}")
        }
    }

    fun loadResumeFor(profileId: String, anilistId: String, epNo: String): ResumeInfo? {
        val f = File(resumeDir(profileId), resumeKey(anilistId, epNo))
        if (!f.exists()) return null
        return parseResumeConf(f.readText(Charsets.UTF_8))
    }

    fun loadAllResumeFiles(profileId: String): Map<String, String> {
        val dir = resumeDir(profileId)
        val out = linkedMapOf<String, String>()
        dir.listFiles()?.filter { it.isFile && it.name.endsWith(".conf") }?.forEach { f ->
            out[f.name] = f.readText(Charsets.UTF_8)
        }
        return out
    }

    fun saveResumePosition(profileId: String, anilistId: String, epNo: String, posSecs: Double, durationSecs: Double) {
        synchronized(SyncBackend.diskLock) {
            val key = resumeKey(anilistId, epNo)
            val file = File(resumeDir(profileId), key)
            // Finished thresholds (>= 90% watched or <= 60s remaining on > 3m episodes)
            val finished = (durationSecs > 0.0 && (posSecs / durationSecs) >= 0.90) ||
                (durationSecs > 180.0 && (durationSecs - posSecs) <= 60.0)
            if (finished) {
                if (file.exists()) file.delete()
                return
            }
            if (posSecs < 5.0) return
            writeAtomic(file, formatResumeConf(posSecs, durationSecs))
        }
    }

    fun deleteResumeFor(profileId: String, anilistId: String, epNo: String) {
        synchronized(SyncBackend.diskLock) {
            val f = File(resumeDir(profileId), resumeKey(anilistId, epNo))
            if (f.exists()) f.delete()
        }
    }

    fun parseResumeFilenameAnimeId(filename: String): String? =
        Store.parseResumeFilenameAnimeId(filename)

    fun resumeFilesInfoForAnime(profileId: String, anilistId: String): Pair<List<String>, Long> {
        val cleanAl = anilistId.removePrefix("al:").trim()
        if (cleanAl.isBlank()) return emptyList<String>() to 0L
        val prefix = "al_${cleanAl}_ep_"
        val names = mutableListOf<String>()
        var maxTs = 0L
        resumeDir(profileId).listFiles()?.forEach { f ->
            if (f.isFile && f.name.startsWith(prefix) && f.name.endsWith(".conf")) {
                names.add(f.name)
                val parsed = runCatching { parseResumeConf(f.readText(Charsets.UTF_8))?.savedAt ?: 0L }.getOrDefault(0L)
                val mtime = f.lastModified() / 1000L
                maxTs = maxOf(maxTs, parsed, mtime)
            }
        }
        return names to maxTs
    }

    fun deleteAllResumeForAnime(profileId: String, anilistId: String) {
        val prefix = "al_${anilistId}_ep_"
        resumeDir(profileId).listFiles()?.forEach { f ->
            if (f.isFile && f.name.startsWith(prefix) && f.name.endsWith(".conf")) {
                f.delete()
            }
        }
    }

    fun parseHistoryLines(raw: String?): List<WatchHistoryEntry> =
        Store.parseHistoryLines(raw)

    fun loadHistory(profileId: String): List<WatchHistoryEntry> {
        val entries = parseHistoryLines(loadHistoryRaw(profileId))
        return entries.map { e ->
            e.copy(resume = loadResumeFor(profileId, e.anilistId, e.epNo))
        }
    }

    fun updateHistory(profileId: String, anilistId: String, epNo: String, title: String) {
        val cleanAl = anilistId.removePrefix("al:").trim()
        if (cleanAl.isBlank()) return
        synchronized(SyncBackend.diskLock) {
            val cleanTitle = title.replace('\t', ' ').replace('\n', ' ').trim()
            val existing = parseHistoryLines(loadHistoryRaw(profileId)).reversed()
                .filterNot { it.anilistId == cleanAl }
            val hidden = loadCwHidden(profileId)
            val prevHiddenTs = hidden[cleanAl]?.effectiveHiddenAt() ?: 0L
            val snap = loadSyncSnapshot(profileId)
            val prevDcwTs = snap.deletedContinueWatching[cleanAl] ?: 0L
            val prevHistTomb = snap.historyTombstones[cleanAl] ?: 0L
            val ts = maxOf(nowUnix(), prevHiddenTs + 1L, prevDcwTs + 1L, prevHistTomb + 1L)
            val lines = buildString {
                existing.forEach { e ->
                    append("${e.epNo}\tal:${e.anilistId}\t${e.title}\t${e.timestamp}\n")
                }
                append("$epNo\tal:$cleanAl\t$cleanTitle\t$ts\n")
            }
            saveHistoryRaw(profileId, lines)
            if (hidden.remove(cleanAl) != null) {
                saveCwHidden(profileId, hidden)
            }
            if (snap.deletedContinueWatching.containsKey(cleanAl) || snap.historyTombstones.containsKey(cleanAl)) {
                saveSyncSnapshot(
                    profileId,
                    snap.copy(
                        deletedContinueWatching = snap.deletedContinueWatching - cleanAl,
                        historyTombstones = snap.historyTombstones - cleanAl
                    )
                )
            }
        }
    }

    fun hideFromContinueWatching(profileId: String, entry: WatchHistoryEntry) {
        val cleanAl = entry.anilistId.removePrefix("al:").trim()
        if (cleanAl.isBlank()) return
        synchronized(SyncBackend.diskLock) {
            val (confNames, maxResumeTs) = resumeFilesInfoForAnime(profileId, cleanAl)
            val hidden = loadCwHidden(profileId)
            val prevEff = hidden[cleanAl]?.effectiveHiddenAt() ?: 0L
            val deletedAt = maxOf(nowUnix(), entry.timestamp, maxResumeTs, prevEff, 1L)
            deleteAllResumeForAnime(profileId, cleanAl)
            hidden[cleanAl] = HiddenCwEntry(entry.epNo, maxOf(entry.timestamp, deletedAt), hiddenAt = deletedAt)
            saveCwHidden(profileId, hidden)

            val snap = loadSyncSnapshot(profileId)
            val nextKnown = snap.knownResumeFiles.toMutableMap()
            val nextTombs = snap.resumeTombstones.toMutableMap()
            for (name in confNames) {
                nextKnown.remove(name)
                nextTombs[name] = maxOf(nextTombs[name] ?: 0L, deletedAt)
            }
            val nextDcw = snap.deletedContinueWatching.toMutableMap()
            nextDcw[cleanAl] = maxOf(nextDcw[cleanAl] ?: 0L, deletedAt)
            saveSyncSnapshot(
                profileId,
                snap.copy(
                    knownResumeFiles = nextKnown,
                    resumeTombstones = nextTombs,
                    deletedContinueWatching = nextDcw
                )
            )
        }
    }

    fun clearAllContinueWatching(profileId: String) {
        synchronized(SyncBackend.diskLock) {
            val entries = loadHistory(profileId)
            val hidden = loadCwHidden(profileId)
            val snap = loadSyncSnapshot(profileId)
            val nextKnown = snap.knownResumeFiles.toMutableMap()
            val nextTombs = snap.resumeTombstones.toMutableMap()
            val nextDcw = snap.deletedContinueWatching.toMutableMap()
            val now = nowUnix().coerceAtLeast(1L)
            for (e in entries) {
                val cleanAl = e.anilistId.removePrefix("al:").trim()
                if (cleanAl.isBlank()) continue
                val (confNames, maxResumeTs) = resumeFilesInfoForAnime(profileId, cleanAl)
                val prevEff = hidden[cleanAl]?.effectiveHiddenAt() ?: 0L
                val deletedAt = maxOf(now, e.timestamp, maxResumeTs, prevEff)
                deleteAllResumeForAnime(profileId, cleanAl)
                hidden[cleanAl] = HiddenCwEntry(e.epNo, maxOf(e.timestamp, deletedAt), hiddenAt = deletedAt)
                for (name in confNames) {
                    nextKnown.remove(name)
                    nextTombs[name] = maxOf(nextTombs[name] ?: 0L, deletedAt)
                }
                nextDcw[cleanAl] = maxOf(nextDcw[cleanAl] ?: 0L, deletedAt)
            }
            saveCwHidden(profileId, hidden)
            saveSyncSnapshot(
                profileId,
                snap.copy(
                    knownResumeFiles = nextKnown,
                    resumeTombstones = nextTombs,
                    deletedContinueWatching = nextDcw
                )
            )
        }
    }

    fun pruneOldState(profileId: String) {
        synchronized(SyncBackend.diskLock) {
            val now = nowUnix()
            val cutoff = now - THIRTY_DAYS_SECS
            val rDir = resumeDir(profileId)
            rDir.listFiles()?.forEach { f ->
                if (f.isFile && (f.lastModified() / 1000L) < cutoff) {
                    f.delete()
                }
            }
            val hFile = historyFile(profileId)
            if (!hFile.exists()) return
            val raw = hFile.readText(Charsets.UTF_8)
            if (raw.isBlank() || (hFile.lastModified() / 1000L) < cutoff) {
                saveHistoryRaw(profileId, "")
                val hidden = loadCwHidden(profileId).filterValues { it.effectiveHiddenAt() >= cutoff }
                saveCwHidden(profileId, hidden)
                return
            }
            val kept = mutableListOf<WatchHistoryEntry>()
            for (e in parseHistoryLines(raw).reversed()) {
                if (e.timestamp < cutoff) {
                    deleteAllResumeForAnime(profileId, e.anilistId)
                } else {
                    kept.add(e)
                }
            }
            val keptIds = kept.map { it.anilistId }.toSet()
            val out = buildString {
                kept.forEach { e ->
                    append("${e.epNo}\tal:${e.anilistId}\t${e.title}\t${e.timestamp}\n")
                }
            }
            saveHistoryRaw(profileId, out)
            val hidden = loadCwHidden(profileId).filter { (k, v) -> k in keptIds || v.effectiveHiddenAt() >= cutoff }
            saveCwHidden(profileId, hidden)
        }
    }

    // --- Sync Snapshot ---
    fun loadSyncSnapshot(profileId: String): ProfileSyncSnapshot {
        val f = syncSnapshotFile(profileId)
        if (!f.exists()) return ProfileSyncSnapshot()
        return try {
            ProfileSyncSnapshot.fromJson(JSONObject(f.readText(Charsets.UTF_8)))
        } catch (_: Exception) {
            ProfileSyncSnapshot()
        }
    }

    fun saveSyncSnapshot(profileId: String, snap: ProfileSyncSnapshot) {
        writeAtomic(syncSnapshotFile(profileId), snap.toJson().toString(2))
    }

    // --- Saved Downloads Manifest ---
    fun loadSavedDownloadsManifest(): List<SavedDownload> {
        if (!downloadsManifestFile.exists()) return emptyList()
        return try {
            val obj = JSONObject(downloadsManifestFile.readText(Charsets.UTF_8))
            val arr = obj.optJSONArray("items") ?: return emptyList()
            val list = mutableListOf<SavedDownload>()
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { list.add(SavedDownload.fromJson(it)) }
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveSavedDownloadsManifest(items: List<SavedDownload>) {
        val obj = JSONObject().apply {
            put("version", 1)
            put("items", JSONArray().apply { items.forEach { put(it.toJson()) } })
        }
        writeAtomic(downloadsManifestFile, obj.toString(2))
    }

    // --- Broadcast Dismissal Persistence (update dismissal is session-only, never persisted) ---
    fun loadDismissedBroadcastId(): Long {
        if (!broadcastStateFile.exists()) return 0L
        return runCatching {
            JSONObject(broadcastStateFile.readText(Charsets.UTF_8)).optLong("dismissed_id", 0L)
        }.getOrDefault(0L)
    }

    fun saveDismissedBroadcastId(id: Long) {
        if (id <= 0L) return
        runCatching {
            writeAtomic(broadcastStateFile, JSONObject().put("dismissed_id", id).toString(2))
        }
    }

    // --- Notification Tracking Persistence ---
    fun loadNotifiedEpisodes(profileId: String): NotifiedEpisodesState {
        val f = notifiedEpisodesFile(profileId)
        if (!f.exists()) return NotifiedEpisodesState()
        return runCatching {
            NotifiedEpisodesState.fromJson(JSONObject(f.readText(Charsets.UTF_8)))
        }.getOrDefault(NotifiedEpisodesState())
    }

    fun saveNotifiedEpisodes(profileId: String, state: NotifiedEpisodesState) {
        runCatching {
            writeAtomic(notifiedEpisodesFile(profileId), state.toJson().toString(2))
        }
    }

    fun loadNotifiedSocial(profileId: String): NotifiedSocialState {
        val f = notifiedSocialFile(profileId)
        if (!f.exists()) return NotifiedSocialState()
        return runCatching {
            NotifiedSocialState.fromJson(JSONObject(f.readText(Charsets.UTF_8)))
        }.getOrDefault(NotifiedSocialState())
    }

    fun saveNotifiedSocial(profileId: String, state: NotifiedSocialState) {
        runCatching {
            writeAtomic(notifiedSocialFile(profileId), state.toJson().toString(2))
        }
    }

    fun loadUpdateNotificationState(): UpdateNotificationState {
        if (!updateNotificationStateFile.exists()) return UpdateNotificationState()
        return runCatching {
            UpdateNotificationState.fromJson(JSONObject(updateNotificationStateFile.readText(Charsets.UTF_8)))
        }.getOrDefault(UpdateNotificationState())
    }

    fun saveUpdateNotificationState(state: UpdateNotificationState) {
        runCatching {
            writeAtomic(updateNotificationStateFile, state.toJson().toString(2))
        }
    }

    private val rollingBuffersFile: File
        get() = File(rootDir, "rolling-buffers.json")

    fun loadRollingBuffers(): Map<String, RollingShowBuffer> {
        if (!rollingBuffersFile.exists()) return emptyMap()
        return runCatching {
            val arr = JSONArray(rollingBuffersFile.readText(Charsets.UTF_8))
            buildMap {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val parsed = RollingShowBuffer.fromJson(obj) ?: continue
                    put(parsed.showKey, parsed)
                }
            }
        }.getOrDefault(emptyMap())
    }

    fun saveRollingBuffers(buffers: Map<String, RollingShowBuffer>) {
        runCatching {
            val arr = JSONArray().apply {
                buffers.values.sortedBy { it.showKey }.forEach { put(it.toJson()) }
            }
            writeAtomic(rollingBuffersFile, arr.toString(2))
        }
    }

    companion object {
        fun parseResumeConf(text: String): ResumeInfo? {
            var pos = 0.0
            var dur = 0.0
            var savedAt = 0L
            var posStr = ""
            for (line in text.lineSequence()) {
                val idx = line.indexOf('=')
                if (idx <= 0) continue
                val k = line.substring(0, idx).trim()
                val v = line.substring(idx + 1).trim()
                when (k) {
                    "pos" -> pos = v.toDoubleOrNull() ?: 0.0
                    "duration" -> dur = v.toDoubleOrNull() ?: 0.0
                    "saved_at" -> savedAt = v.toLongOrNull() ?: 0L
                    "pos_str" -> posStr = v
                }
            }
            if (pos <= 0.0 && dur <= 0.0) return null
            val safePos = if (pos.isFinite() && pos > 0.0) pos else 0.0
            val cleanStr = sanitizeResumePosStr(posStr, safePos).orEmpty()
            return ResumeInfo(safePos, dur.coerceAtLeast(0.0), savedAt, cleanStr)
        }

        fun parseResumeFilenameAnimeId(filename: String): String? =
            parseResumeFilenameKey(filename)?.first

        fun parseResumeFilenameKey(filename: String): Pair<String, String>? {
            if (!filename.endsWith(".conf")) return null
            val stem = filename.removeSuffix(".conf")
            if (!stem.startsWith("al_")) return null
            val rest = stem.removePrefix("al_")
            val idx = rest.indexOf("_ep_")
            if (idx <= 0) return null
            val mediaId = rest.substring(0, idx).takeIf { it.isNotBlank() } ?: return null
            val epNo = rest.substring(idx + 4).takeIf { it.isNotBlank() } ?: return null
            return mediaId to epNo
        }

        fun parseHistoryLines(raw: String?): List<WatchHistoryEntry> {
            if (raw.isNullOrBlank()) return emptyList()
            val entries = mutableListOf<WatchHistoryEntry>()
            for (line in raw.lineSequence()) {
                if (line.isBlank()) continue
                val parts = line.split('\t')
                if (parts.size < 3) continue
                val ep = parts[0].trim()
                val alId = parts[1].trim().removePrefix("al:")
                val title = parts[2].trim()
                val ts = parts.getOrNull(3)?.trim()?.toLongOrNull() ?: nowUnix()
                if (alId.isNotBlank() && ep.isNotBlank()) {
                    entries.add(WatchHistoryEntry(ep, alId, title, ts, null))
                }
            }
            return entries.reversed()
        }
    }
}

fun normalizePinDigits(raw: String): String {
    val sb = StringBuilder(raw.length)
    for (ch in raw.trim()) {
        when (ch) {
            in '\u0660'..'\u0669' -> sb.append(('0'.code + (ch.code - 0x0660)).toChar())
            in '\u06F0'..'\u06F9' -> sb.append(('0'.code + (ch.code - 0x06F0)).toChar())
            in '\uFF10'..'\uFF19' -> sb.append(('0'.code + (ch.code - 0xFF10)).toChar())
            else -> sb.append(ch)
        }
    }
    return sb.toString()
}

fun normalizeUsername(raw: String): String = raw.trim().lowercase()

fun sha256Hex(text: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
}

fun hashPin(profileId: String, pin: String): String =
    sha256Hex("ani-gui-pin-v1:$profileId:${normalizePinDigits(pin)}")

fun isValidPin(pin: String): Boolean {
    val norm = normalizePinDigits(pin)
    return norm.length == 4 && norm.all { it in '0'..'9' }
}

fun uniqueProfileId(name: String, existingIds: Set<String>): String {
    val base = name.lowercase()
        .map { if (it in 'a'..'z' || it in '0'..'9') it else '_' }
        .joinToString("")
        .replace(Regex("_+"), "_")
        .trim('_')
        .ifBlank { "user" }
    if (base !in existingIds) return base
    var i = 2
    while ("${base}_$i" in existingIds) i++
    return "${base}_$i"
}

fun slugify(name: String, prefix: String, existingIds: Set<String>): String {
    val slug = name.lowercase()
        .map { if (it in 'a'..'z' || it in '0'..'9') it else '_' }
        .joinToString("")
        .replace(Regex("_+"), "_")
        .trim('_')
        .ifBlank { "item" }
    val candidate = "${prefix}_$slug"
    if (candidate !in existingIds) return candidate
    var i = 2
    while ("${candidate}_$i" in existingIds) i++
    return "${candidate}_$i"
}
