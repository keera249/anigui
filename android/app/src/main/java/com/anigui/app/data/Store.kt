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

    fun profileDir(profileId: String): File = File(profilesRoot, sanitizeId(profileId)).apply { mkdirs() }
    fun resumeDir(profileId: String): File = File(profileDir(profileId), "mpv/resume").apply { mkdirs() }
    fun libraryFile(profileId: String): File = File(profileDir(profileId), "library.json")
    fun historyFile(profileId: String): File = File(profileDir(profileId), "ani-hsts")
    fun cwHiddenFile(profileId: String): File = File(profileDir(profileId), "cw-hidden.json")
    fun syncSnapshotFile(profileId: String): File = File(profileDir(profileId), "sync-snapshot.json")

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

    // --- Sync Server Config ---
    fun loadSyncServerUrl(): String {
        if (!syncConfigFile.exists()) return DEFAULT_SYNC_SERVER_URL
        return try {
            val u = JSONObject(syncConfigFile.readText(Charsets.UTF_8)).optString("server_url", "").trim()
            u.trimEnd('/')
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

    fun deleteResumeFor(profileId: String, anilistId: String, epNo: String) {
        val f = File(resumeDir(profileId), resumeKey(anilistId, epNo))
        if (f.exists()) f.delete()
    }

    fun deleteAllResumeForAnime(profileId: String, anilistId: String) {
        val prefix = "al_${anilistId}_ep_"
        resumeDir(profileId).listFiles()?.forEach { f ->
            if (f.isFile && f.name.startsWith(prefix) && f.name.endsWith(".conf")) {
                f.delete()
            }
        }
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

    fun loadHistory(profileId: String): List<WatchHistoryEntry> {
        val entries = parseHistoryLines(loadHistoryRaw(profileId))
        return entries.map { e ->
            e.copy(resume = loadResumeFor(profileId, e.anilistId, e.epNo))
        }
    }

    fun updateHistory(profileId: String, anilistId: String, epNo: String, title: String) {
        val cleanAl = anilistId.removePrefix("al:").trim()
        if (cleanAl.isBlank()) return
        val cleanTitle = title.replace('\t', ' ').replace('\n', ' ').trim()
        val existing = parseHistoryLines(loadHistoryRaw(profileId)).reversed()
            .filterNot { it.anilistId == cleanAl }
        val ts = nowUnix()
        val lines = buildString {
            existing.forEach { e ->
                append("${e.epNo}\tal:${e.anilistId}\t${e.title}\t${e.timestamp}\n")
            }
            append("$epNo\tal:$cleanAl\t$cleanTitle\t$ts\n")
        }
        saveHistoryRaw(profileId, lines)
        val hidden = loadCwHidden(profileId)
        if (hidden.remove(cleanAl) != null) {
            saveCwHidden(profileId, hidden)
        }
    }

    fun hideFromContinueWatching(profileId: String, entry: WatchHistoryEntry) {
        deleteAllResumeForAnime(profileId, entry.anilistId)
        val hidden = loadCwHidden(profileId)
        hidden[entry.anilistId] = HiddenCwEntry(entry.epNo, entry.timestamp)
        saveCwHidden(profileId, hidden)
    }

    fun clearAllContinueWatching(profileId: String) {
        val entries = loadHistory(profileId)
        val hidden = loadCwHidden(profileId)
        for (e in entries) {
            deleteAllResumeForAnime(profileId, e.anilistId)
            hidden[e.anilistId] = HiddenCwEntry(e.epNo, e.timestamp)
        }
        saveCwHidden(profileId, hidden)
    }

    fun pruneOldState(profileId: String) {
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
            saveCwHidden(profileId, emptyMap())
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
        val hidden = loadCwHidden(profileId).filterKeys { it in keptIds }
        saveCwHidden(profileId, hidden)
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
