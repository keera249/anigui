package com.anigui.app.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.net.URLEncoder
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

const val FIREBASE_API_KEY = "AIzaSyDz4rgzkgarJ1xCse7B7vSRaa-DV8JfQao"
const val FIREBASE_DATABASE_URL = "https://ema-party-867cb-default-rtdb.europe-west1.firebasedatabase.app"
const val WATCH_PARTY_DRIFT_TOLERANCE_SECS = 2.0
const val WAIT_FOR_ME_MESSAGE = "انتظروني"
const val MAX_WATCH_PARTY_INVITE_RECEIVERS = 10

data class FirebaseAnonAuth(
    val uid: String,
    val idToken: String,
    val refreshToken: String,
    val expiresAtUnix: Long
) {
    fun isUsable(nowSec: Long = nowUnix()): Boolean =
        uid.isNotBlank() && idToken.isNotBlank() && expiresAtUnix > nowSec + 120L

    fun toJson(): JSONObject = JSONObject().apply {
        put("uid", uid)
        put("id_token", idToken)
        put("refresh_token", refreshToken)
        put("expires_at_unix", expiresAtUnix)
    }

    companion object {
        fun fromJson(o: JSONObject): FirebaseAnonAuth? {
            val uid = o.optString("uid", "").trim()
            val idToken = o.optString("id_token", "").trim()
            val refreshToken = o.optString("refresh_token", "").trim()
            val exp = o.optLong("expires_at_unix", 0L)
            if (uid.isBlank() || idToken.isBlank() || refreshToken.isBlank()) return null
            return FirebaseAnonAuth(uid, idToken, refreshToken, exp)
        }
    }
}

data class WatchPartyMedia(
    val mediaId: String,
    val mediaType: String, // "anime" | "series" | "movie"
    val title: String,
    val episodeLabel: String = "",
    val episodeNumber: Int? = null,
    val sourceId: String = "",
    val posterUrl: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("media_id", mediaId)
        put("media_type", mediaType)
        put("title", title)
        put("episode_label", episodeLabel)
        put("episode_number", episodeNumber ?: 1)
        put("source_id", sourceId)
        put("poster_url", posterUrl)
    }

    fun toAnimeSearchResult(): AnimeSearchResult {
        val kind = when {
            mediaType.equals("movie", ignoreCase = true) || mediaId.startsWith("mv_") -> MediaKind.Movie
            mediaType.equals("series", ignoreCase = true) || mediaId.startsWith("tv_") -> MediaKind.Series
            else -> MediaKind.Anime
        }
        val cleanAl = mediaId.removePrefix("al:").trim()
        if (kind.isCinema()) {
            val cleanCinema = cleanAl.substringBefore(':').trim()
            val imdb = cleanCinema.removePrefix("mv_").removePrefix("tv_")
                .takeIf { it != cleanCinema && it.startsWith("tt") }
            return AnimeSearchResult(
                animeId = cleanCinema,
                anilistId = cleanCinema,
                title = title,
                format = when (kind) {
                    MediaKind.Movie -> "MOVIE"
                    MediaKind.Series -> "SERIES"
                    MediaKind.Anime -> ""
                },
                coverUrl = posterUrl.ifBlank { null },
                mediaKind = kind,
                imdbId = imdb
            )
        }
        val parts = cleanAl.split(':')
        val parsedAnilistId = parts.getOrElse(0) { cleanAl }.trim()
        val parsedMiruroId = parts.getOrElse(1) { "" }.trim()
        val parsedMalId = parts.getOrElse(2) { "" }.trim()
        return AnimeSearchResult(
            animeId = if (cleanAl.contains(':')) cleanAl else "$parsedAnilistId::",
            anilistId = parsedAnilistId,
            miruroId = parsedMiruroId,
            malId = parsedMalId,
            title = title,
            format = "",
            coverUrl = posterUrl.ifBlank { null },
            mediaKind = MediaKind.Anime,
            imdbId = null
        )
    }

    companion object {
        fun fromJson(o: JSONObject?): WatchPartyMedia {
            if (o == null) return WatchPartyMedia("", "anime", "")
            val epNum = if (o.isNull("episode_number")) null else o.optInt("episode_number", 0).takeIf { it > 0 }
            return WatchPartyMedia(
                mediaId = o.optString("media_id", ""),
                mediaType = o.optString("media_type", "anime").ifBlank { "anime" },
                title = o.optString("title", ""),
                episodeLabel = if (o.isNull("episode_label")) "" else o.optString("episode_label", ""),
                episodeNumber = epNum,
                sourceId = if (o.isNull("source_id")) "" else o.optString("source_id", ""),
                posterUrl = if (o.isNull("poster_url")) "" else o.optString("poster_url", "")
            )
        }
    }
}

data class WatchPartyPlaybackState(
    val isPlaying: Boolean = false,
    val positionSec: Double = 0.0,
    val updatedAtMs: Long = 0L
) {
    fun liveTargetPositionSec(nowServerMs: Long): Double {
        val base = if (positionSec.isFinite() && positionSec > 0.0) positionSec else 0.0
        if (!isPlaying || updatedAtMs <= 0L) return base
        val elapsedSec = max(0L, nowServerMs - updatedAtMs) / 1000.0
        return (base + elapsedSec).coerceAtLeast(0.0)
    }

    companion object {
        fun fromJson(o: JSONObject?): WatchPartyPlaybackState {
            if (o == null) return WatchPartyPlaybackState()
            val rawPos = o.optDouble("position_sec", 0.0)
            return WatchPartyPlaybackState(
                isPlaying = o.optBoolean("is_playing", false),
                positionSec = if (rawPos.isFinite() && rawPos >= 0.0) rawPos else 0.0,
                updatedAtMs = o.optLong("updated_at", 0L).coerceAtLeast(0L)
            )
        }
    }
}

data class WatchPartyMember(
    val uid: String,
    val userId: String,
    val name: String,
    val avatar: String = "",
    val joinedAtMs: Long = 0L
) {
    companion object {
        fun fromJson(uid: String, o: JSONObject): WatchPartyMember = WatchPartyMember(
            uid = uid,
            userId = o.optString("user_id", ""),
            name = o.optString("name", o.optString("user_id", uid)).ifBlank { uid },
            avatar = if (o.isNull("avatar")) "" else o.optString("avatar", ""),
            joinedAtMs = o.optLong("joined_at", 0L)
        )
    }
}

data class WatchPartyPing(
    val uid: String,
    val name: String,
    val message: String,
    val tsMs: Long
) {
    companion object {
        fun fromJson(uid: String, o: JSONObject): WatchPartyPing = WatchPartyPing(
            uid = uid,
            name = o.optString("name", "").ifBlank { uid },
            message = o.optString("message", WAIT_FOR_ME_MESSAGE).ifBlank { WAIT_FOR_ME_MESSAGE },
            tsMs = o.optLong("ts", 0L)
        )
    }
}

data class WatchPartyRoomSnapshot(
    val roomId: String,
    val hostUid: String,
    val hostName: String,
    val allowGuestsControl: Boolean,
    val media: WatchPartyMedia,
    val state: WatchPartyPlaybackState,
    val members: Map<String, WatchPartyMember> = emptyMap(),
    val pings: Map<String, WatchPartyPing> = emptyMap()
) {
    fun canControl(myUid: String?): Boolean {
        if (myUid.isNullOrBlank()) return false
        return hostUid == myUid || allowGuestsControl
    }

    companion object {
        fun fromJson(roomId: String, o: JSONObject?): WatchPartyRoomSnapshot? {
            if (o == null) return null
            val hostUid = o.optString("host_uid", "").trim()
            if (hostUid.isBlank()) return null
            val members = linkedMapOf<String, WatchPartyMember>()
            o.optJSONObject("members")?.let { mObj ->
                val keys = mObj.keys()
                while (keys.hasNext()) {
                    val uid = keys.next()
                    mObj.optJSONObject(uid)?.let { members[uid] = WatchPartyMember.fromJson(uid, it) }
                }
            }
            val pings = linkedMapOf<String, WatchPartyPing>()
            o.optJSONObject("pings")?.let { pObj ->
                val keys = pObj.keys()
                while (keys.hasNext()) {
                    val uid = keys.next()
                    pObj.optJSONObject(uid)?.let { pings[uid] = WatchPartyPing.fromJson(uid, it) }
                }
            }
            return WatchPartyRoomSnapshot(
                roomId = roomId,
                hostUid = hostUid,
                hostName = o.optString("host_name", "Host").ifBlank { "Host" },
                allowGuestsControl = o.optBoolean("allow_guests_control", false),
                media = WatchPartyMedia.fromJson(o.optJSONObject("media")),
                state = WatchPartyPlaybackState.fromJson(o.optJSONObject("state")),
                members = members,
                pings = pings
            )
        }
    }
}

object WatchPartyClient {
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val FORM_MEDIA_TYPE = "application/x-www-form-urlencoded; charset=utf-8".toMediaType()
    private val ROOM_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private val rng = SecureRandom()

    private val authLock = Any()
    @Volatile private var cachedAuth: FirebaseAnonAuth? = null

    private val serverClockOffsetMs = AtomicLong(0L)
    private val clockCalibrated = AtomicBoolean(false)

    private val rtdbClient: OkHttpClient = HttpClient.client.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val sseClient: OkHttpClient = HttpClient.client.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(65, TimeUnit.SECONDS) // Firebase SSE sends keep-alive every 30s
        .writeTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    fun nowServerMs(): Long = System.currentTimeMillis() + serverClockOffsetMs.get()

    fun currentClockOffsetMs(): Long = serverClockOffsetMs.get()

    internal fun recordClockSample(serverMs: Long, localMidMs: Long) {
        if (serverMs <= 0L) return
        val sampleOffset = serverMs - localMidMs
        if (!clockCalibrated.getAndSet(true)) {
            serverClockOffsetMs.set(sampleOffset)
        } else {
            val prev = serverClockOffsetMs.get()
            // Smooth EWMA unless offset jumped dramatically (>2.5s)
            val blended = if (kotlin.math.abs(sampleOffset - prev) > 2500L) {
                sampleOffset
            } else {
                (prev * 3L + sampleOffset) / 4L
            }
            serverClockOffsetMs.set(blended)
        }
    }

    internal fun parseHttpDateMs(dateHeader: String?): Long? {
        val raw = dateHeader?.trim().orEmpty()
        if (raw.isBlank()) return null
        return runCatching {
            val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("GMT")
            }
            fmt.parse(raw)?.time
        }.getOrNull()
    }

    private fun updateClockFromDateHeader(dateHeader: String?, t0Ms: Long, t1Ms: Long) {
        if (clockCalibrated.get()) return
        val serverMs = parseHttpDateMs(dateHeader) ?: return
        recordClockSample(serverMs, (t0Ms + t1Ms) / 2L)
    }

    fun generateRoomCode(): String {
        val sb = StringBuilder(6)
        repeat(6) {
            sb.append(ROOM_CODE_ALPHABET[rng.nextInt(ROOM_CODE_ALPHABET.length)])
        }
        return sb.toString()
    }

    fun sanitizeRoomId(raw: String): String {
        val cleaned = raw.trim().uppercase(Locale.US)
            .filter { it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }
        return if (cleaned.length in 4..24) cleaned else ""
    }

    fun sanitizeAvatarForRtdb(avatar: String?): String {
        val trimmed = avatar?.trim().orEmpty()
        if (trimmed.isBlank() || trimmed.length > 256 || trimmed.startsWith("custom:")) return ""
        return trimmed
    }

    fun encodeSourceId(mode: WatchMode, server: String, quality: String): String =
        "${mode.wire.lowercase(Locale.US)}|${server.trim()}|${quality.trim()}"

    fun parseWatchModeFromSource(sourceId: String, fallback: WatchMode): WatchMode {
        val first = sourceId.substringBefore('|').trim().lowercase(Locale.US)
        return when (first) {
            "dub" -> WatchMode.Dub
            "sub" -> WatchMode.Sub
            else -> fallback
        }
    }

    fun matchCandidateIndex(
        candidates: List<StreamCandidate>,
        sourceId: String,
        preferredQuality: String
    ): Int {
        if (candidates.isEmpty()) return 0
        val parts = sourceId.split('|')
        val targetServer = parts.getOrNull(1)?.trim().orEmpty()
        val targetQuality = parts.getOrNull(2)?.trim().orEmpty()

        if (targetServer.isNotBlank() && targetQuality.isNotBlank()) {
            candidates.indexOfFirst {
                it.server.equals(targetServer, ignoreCase = true) &&
                    it.quality.equals(targetQuality, ignoreCase = true)
            }.takeIf { it >= 0 }?.let { return it }
        }
        if (targetServer.isNotBlank()) {
            candidates.indexOfFirst {
                it.server.equals(targetServer, ignoreCase = true)
            }.takeIf { it >= 0 }?.let { return it }
        }
        if (targetQuality.isNotBlank()) {
            candidates.indexOfFirst {
                it.quality.equals(targetQuality, ignoreCase = true)
            }.takeIf { it >= 0 }?.let { return it }
        }
        return MiruroClient.selectQualityIndex(candidates, preferredQuality)
    }

    fun parseEpisodeNumber(label: String): Int? {
        val trimmed = label.trim()
        if (trimmed.isBlank()) return null
        trimmed.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
        val sMatch = Regex("""E(\d+)""", RegexOption.IGNORE_CASE).find(trimmed)
        sMatch?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
        val firstDigits = Regex("""(\d+)""").find(trimmed)
        return firstDigits?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
    }

    fun mediaTypeFor(kind: MediaKind): String = when (kind) {
        MediaKind.Movie -> "movie"
        MediaKind.Series -> "series"
        MediaKind.Anime -> "anime"
    }

    private fun authCacheFile(store: Store): File = File(store.rootDir, "firebase-anon-auth.json")

    private fun loadPersistedAuth(store: Store): FirebaseAnonAuth? = runCatching {
        val f = authCacheFile(store)
        if (!f.isFile) return null
        FirebaseAnonAuth.fromJson(JSONObject(f.readText()))
    }.getOrNull()

    private fun persistAuth(store: Store, auth: FirebaseAnonAuth) {
        runCatching {
            store.writeAtomic(authCacheFile(store), auth.toJson().toString(2))
        }
    }

    fun ensureAnonAuth(store: Store, forceRefresh: Boolean = false): FirebaseAnonAuth {
        synchronized(authLock) {
            val current = cachedAuth ?: loadPersistedAuth(store)?.also { cachedAuth = it }
            val nowSec = nowUnix()
            if (!forceRefresh && current != null && current.isUsable(nowSec)) {
                return current
            }
            // Try token refresh first so uid stays stable
            if (current != null && current.refreshToken.isNotBlank()) {
                val refreshed = runCatching { refreshIdToken(current.refreshToken, current.uid) }.getOrNull()
                if (refreshed != null) {
                    cachedAuth = refreshed
                    persistAuth(store, refreshed)
                    return refreshed
                }
            }
            val signedUp = signUpAnonymous()
            cachedAuth = signedUp
            persistAuth(store, signedUp)
            return signedUp
        }
    }

    private fun signUpAnonymous(): FirebaseAnonAuth {
        val url = "https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=$FIREBASE_API_KEY"
        val body = """{"returnSecureToken":true}""".toRequestBody(JSON_MEDIA_TYPE)
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", HttpClient.SYNC_UA)
            .post(body)
            .build()
        val t0 = System.currentTimeMillis()
        rtdbClient.newCall(req).execute().use { resp ->
            val t1 = System.currentTimeMillis()
            updateClockFromDateHeader(resp.header("Date"), t0, t1)
            val txt = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("Firebase anonymous sign-in failed (HTTP ${resp.code}): ${txt.take(180)}")
            }
            val j = JSONObject(txt)
            val uid = j.optString("localId", "").trim()
            val idToken = j.optString("idToken", "").trim()
            val refreshToken = j.optString("refreshToken", "").trim()
            val expiresIn = j.optString("expiresIn", "3600").toLongOrNull()?.coerceAtLeast(300L) ?: 3600L
            if (uid.isBlank() || idToken.isBlank()) {
                throw IOException("Firebase anonymous auth returned empty credentials")
            }
            return FirebaseAnonAuth(
                uid = uid,
                idToken = idToken,
                refreshToken = refreshToken,
                expiresAtUnix = nowUnix() + expiresIn
            )
        }
    }

    private fun refreshIdToken(refreshToken: String, fallbackUid: String): FirebaseAnonAuth {
        val url = "https://securetoken.googleapis.com/v1/token?key=$FIREBASE_API_KEY"
        val enc = URLEncoder.encode(refreshToken, "UTF-8")
        val body = "grant_type=refresh_token&refresh_token=$enc".toRequestBody(FORM_MEDIA_TYPE)
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", HttpClient.SYNC_UA)
            .post(body)
            .build()
        val t0 = System.currentTimeMillis()
        rtdbClient.newCall(req).execute().use { resp ->
            val t1 = System.currentTimeMillis()
            updateClockFromDateHeader(resp.header("Date"), t0, t1)
            val txt = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("Firebase token refresh failed (HTTP ${resp.code})")
            }
            val j = JSONObject(txt)
            val uid = j.optString("user_id", fallbackUid).trim().ifBlank { fallbackUid }
            val idToken = j.optString("id_token", "").trim()
            val newRefresh = j.optString("refresh_token", refreshToken).trim().ifBlank { refreshToken }
            val expiresIn = j.optString("expires_in", "3600").toLongOrNull()?.coerceAtLeast(300L) ?: 3600L
            if (idToken.isBlank()) throw IOException("Empty id_token from refresh")
            return FirebaseAnonAuth(
                uid = uid,
                idToken = idToken,
                refreshToken = newRefresh,
                expiresAtUnix = nowUnix() + expiresIn
            )
        }
    }

    private fun rtdbUrl(path: String, idToken: String): String {
        val clean = path.trimStart('/').trimEnd('/')
        val base = FIREBASE_DATABASE_URL.trimEnd('/')
        return "$base/$clean.json?auth=${URLEncoder.encode(idToken, "UTF-8")}"
    }

    private data class RtdbAuthResult(
        val auth: FirebaseAnonAuth,
        val code: Int,
        val body: String
    )

    private fun rtdbRequestWithAuth(
        store: Store,
        method: String,
        build: (FirebaseAnonAuth) -> Pair<String, String?>
    ): RtdbAuthResult {
        var auth = ensureAnonAuth(store, forceRefresh = false)
        repeat(2) { attempt ->
            val (path, jsonBody) = build(auth)
            val url = rtdbUrl(path, auth.idToken)
            val reqBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", HttpClient.SYNC_UA)
            when (method) {
                "GET" -> reqBuilder.get()
                "PUT" -> reqBuilder.put((jsonBody ?: "null").toRequestBody(JSON_MEDIA_TYPE))
                "PATCH" -> reqBuilder.patch((jsonBody ?: "{}").toRequestBody(JSON_MEDIA_TYPE))
                "DELETE" -> reqBuilder.delete()
                else -> throw IllegalArgumentException("Unsupported RTDB method: $method")
            }
            val t0 = System.currentTimeMillis()
            rtdbClient.newCall(reqBuilder.build()).execute().use { resp ->
                val t1 = System.currentTimeMillis()
                val text = resp.body?.string().orEmpty()
                if (resp.code == 401 && attempt == 0) {
                    auth = ensureAnonAuth(store, forceRefresh = true)
                    return@repeat
                }
                if (resp.isSuccessful) {
                    // Only PUT/PATCH responses contain freshly resolved { ".sv": "timestamp" } values;
                    // GET responses carry historical timestamps, so calibrate from the HTTP Date header instead.
                    val serverTs = if (method == "PUT" || method == "PATCH") {
                        val parsed = runCatching { JSONObject(text) }.getOrNull()
                        parsed?.let { obj ->
                            obj.optLong("updated_at", 0L).takeIf { it > 1_000_000_000_000L }
                                ?: obj.optLong("joined_at", 0L).takeIf { it > 1_000_000_000_000L }
                                ?: obj.optLong("ts", 0L).takeIf { it > 1_000_000_000_000L }
                                ?: obj.optJSONObject("state")?.optLong("updated_at", 0L)?.takeIf { it > 1_000_000_000_000L }
                        }
                    } else {
                        null
                    }
                    if (serverTs != null) {
                        recordClockSample(serverTs, (t0 + t1) / 2L)
                    } else {
                        updateClockFromDateHeader(resp.header("Date"), t0, t1)
                    }
                }
                return RtdbAuthResult(auth, resp.code, text)
            }
        }
        throw IOException("Firebase RTDB authentication failed")
    }

    private fun rtdbRequest(
        store: Store,
        method: String,
        path: String,
        jsonBody: String? = null
    ): Pair<Int, String> {
        val res = rtdbRequestWithAuth(store, method) { path to jsonBody }
        return res.code to res.body
    }

    private fun serverTimestampObj(): JSONObject = JSONObject().put(".sv", "timestamp")

    fun createRoom(
        store: Store,
        profile: PublicProfile,
        media: WatchPartyMedia,
        isPlaying: Boolean,
        positionSec: Double
    ): Pair<FirebaseAnonAuth, WatchPartyRoomSnapshot> {
        val roomId = generateRoomCode()
        val safePos = if (positionSec.isFinite() && positionSec >= 0.0) positionSec else 0.0
        val res = rtdbRequestWithAuth(store, "PUT") { curAuth ->
            val memberObj = JSONObject().apply {
                put("user_id", profile.id)
                put("name", profile.name)
                put("avatar", sanitizeAvatarForRtdb(profile.avatar))
                put("joined_at", serverTimestampObj())
            }
            val stateObj = JSONObject().apply {
                put("is_playing", isPlaying)
                put("position_sec", safePos)
                put("updated_at", serverTimestampObj())
            }
            val roomObj = JSONObject().apply {
                put("host_uid", curAuth.uid)
                put("host_name", profile.name)
                put("allow_guests_control", false)
                put("media", media.toJson())
                put("state", stateObj)
                put("members", JSONObject().put(curAuth.uid, memberObj))
            }
            "rooms/$roomId" to roomObj.toString()
        }
        val auth = res.auth
        val code = res.code
        val body = res.body
        if (code !in 200..299) {
            throw IOException("Failed creating Watch Party room (HTTP $code): ${body.take(180)}")
        }
        val snap = WatchPartyRoomSnapshot.fromJson(roomId, runCatching { JSONObject(body) }.getOrNull())
            ?: WatchPartyRoomSnapshot(
                roomId = roomId,
                hostUid = auth.uid,
                hostName = profile.name,
                allowGuestsControl = false,
                media = media,
                state = WatchPartyPlaybackState(isPlaying, safePos, nowServerMs()),
                members = mapOf(
                    auth.uid to WatchPartyMember(
                        uid = auth.uid,
                        userId = profile.id,
                        name = profile.name,
                        avatar = sanitizeAvatarForRtdb(profile.avatar),
                        joinedAtMs = nowServerMs()
                    )
                )
            )
        return auth to snap
    }

    fun joinRoom(
        store: Store,
        roomId: String,
        profile: PublicProfile
    ): Pair<FirebaseAnonAuth, WatchPartyRoomSnapshot> {
        val cleanId = sanitizeRoomId(roomId)
        if (cleanId.isBlank()) throw IOException("Invalid room code")
        val (code, body) = rtdbRequest(store, "GET", "rooms/$cleanId")
        if (code !in 200..299) {
            throw IOException("Failed reading Watch Party room (HTTP $code)")
        }
        val trimmed = body.trim()
        if (trimmed.isBlank() || trimmed == "null") {
            throw IOException("Watch Party room not found or already ended.")
        }
        val roomJson = runCatching { JSONObject(trimmed) }.getOrNull()
            ?: throw IOException("Invalid Watch Party room data")
        val initialSnap = WatchPartyRoomSnapshot.fromJson(cleanId, roomJson)
            ?: throw IOException("Watch Party room is no longer active.")

        // Register ourselves in /rooms/<roomId>/members/<uid>
        val memberObj = JSONObject().apply {
            put("user_id", profile.id)
            put("name", profile.name)
            put("avatar", sanitizeAvatarForRtdb(profile.avatar))
            put("joined_at", serverTimestampObj())
        }
        val mRes = rtdbRequestWithAuth(store, "PUT") { curAuth ->
            "rooms/$cleanId/members/${curAuth.uid}" to memberObj.toString()
        }
        val auth = mRes.auth
        val mCode = mRes.code
        val mBody = mRes.body
        if (mCode !in 200..299) {
            throw IOException("Failed joining Watch Party room (HTTP $mCode): ${mBody.take(180)}")
        }
        val joinedTs = runCatching { JSONObject(mBody).optLong("joined_at", nowServerMs()) }.getOrDefault(nowServerMs())
        val updatedMembers = initialSnap.members.toMutableMap()
        updatedMembers[auth.uid] = WatchPartyMember(
            uid = auth.uid,
            userId = profile.id,
            name = profile.name,
            avatar = sanitizeAvatarForRtdb(profile.avatar),
            joinedAtMs = joinedTs
        )
        return auth to initialSnap.copy(members = updatedMembers)
    }

    fun writePlaybackState(
        store: Store,
        roomId: String,
        isPlaying: Boolean,
        positionSec: Double
    ) {
        val safePos = if (positionSec.isFinite() && positionSec >= 0.0) positionSec else 0.0
        val payload = JSONObject().apply {
            put("is_playing", isPlaying)
            put("position_sec", safePos)
            put("updated_at", serverTimestampObj())
        }
        val (code, body) = rtdbRequest(store, "PUT", "rooms/$roomId/state", payload.toString())
        if (code !in 200..299) {
            throw IOException("Failed syncing playback state (HTTP $code): ${body.take(160)}")
        }
    }

    fun writeMediaAndResetState(
        store: Store,
        roomId: String,
        media: WatchPartyMedia,
        isPlaying: Boolean = true,
        positionSec: Double = 0.0
    ) {
        val (mCode, mBody) = rtdbRequest(store, "PUT", "rooms/$roomId/media", media.toJson().toString())
        if (mCode !in 200..299) {
            throw IOException("Failed updating room media (HTTP $mCode): ${mBody.take(160)}")
        }
        writePlaybackState(store, roomId, isPlaying, positionSec)
    }

    fun setAllowGuestsControl(store: Store, roomId: String, allow: Boolean) {
        val (code, body) = rtdbRequest(
            store,
            "PUT",
            "rooms/$roomId/allow_guests_control",
            if (allow) "true" else "false"
        )
        if (code !in 200..299) {
            throw IOException("Failed updating control permission (HTTP $code): ${body.take(160)}")
        }
    }

    fun sendWaitPing(store: Store, roomId: String, displayName: String) {
        val payload = JSONObject().apply {
            put("name", displayName.ifBlank { "Friend" })
            put("message", WAIT_FOR_ME_MESSAGE)
            put("ts", serverTimestampObj())
        }
        val res = rtdbRequestWithAuth(store, "PUT") { curAuth ->
            "rooms/$roomId/pings/${curAuth.uid}" to payload.toString()
        }
        if (res.code !in 200..299) {
            throw IOException("Failed sending ping (HTTP ${res.code}): ${res.body.take(160)}")
        }
    }

    fun leaveOrCleanupRoom(store: Store, roomId: String, myUid: String, isHost: Boolean) {
        if (roomId.isBlank() || myUid.isBlank()) return
        runCatching {
            if (isHost) {
                rtdbRequest(store, "DELETE", "rooms/$roomId")
            } else {
                rtdbRequest(store, "DELETE", "rooms/$roomId/members/$myUid")
            }
        }
    }

    /**
     * Long-lived blocking SSE listener for `/rooms/<roomId>.json`.
     * Designed to run inside a cancellable `Dispatchers.IO` coroutine.
     */
    fun streamRoomBlocking(
        store: Store,
        roomId: String,
        shouldStop: () -> Boolean,
        onSnapshot: (WatchPartyRoomSnapshot?) -> Unit,
        onStreamError: (String) -> Unit
    ) {
        var rootJson: JSONObject? = null
        var forceAuthRefresh = false
        var backoffMs = 800L

        while (!shouldStop()) {
            val auth = try {
                ensureAnonAuth(store, forceRefresh = forceAuthRefresh).also { forceAuthRefresh = false }
            } catch (e: Exception) {
                if (shouldStop()) break
                onStreamError(e.message ?: "Firebase auth error")
                Thread.sleep(backoffMs.coerceAtMost(8_000L))
                backoffMs = (backoffMs * 2L).coerceAtMost(8_000L)
                continue
            }

            val req = Request.Builder()
                .url(rtdbUrl("rooms/$roomId", auth.idToken))
                .header("Accept", "text/event-stream")
                .header("Cache-Control", "no-cache")
                .header("User-Agent", HttpClient.SYNC_UA)
                .get()
                .build()

            val call = sseClient.newCall(req)
            try {
                val t0 = System.currentTimeMillis()
                call.execute().use { resp ->
                    val t1 = System.currentTimeMillis()
                    if (resp.code == 401) {
                        forceAuthRefresh = true
                        return@use
                    }
                    if (!resp.isSuccessful) {
                        throw IOException("Firebase SSE HTTP ${resp.code}")
                    }
                    updateClockFromDateHeader(resp.header("Date"), t0, t1)
                    backoffMs = 800L

                    val body = resp.body ?: throw IOException("Empty SSE stream")
                    val reader = BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8))
                    var eventName = ""
                    val dataLines = StringBuilder()

                    while (!shouldStop()) {
                        val line = reader.readLine() ?: break
                        when {
                            line.isEmpty() -> {
                                if (eventName.isNotEmpty()) {
                                    val dataStr = dataLines.toString().trim()
                                    when (eventName) {
                                        "put" -> {
                                            val env = runCatching { JSONObject(dataStr) }.getOrNull()
                                            if (env != null) {
                                                val path = env.optString("path", "/")
                                                val dataVal = if (env.isNull("data")) null else env.opt("data")
                                                rootJson = applySsePut(rootJson, path, dataVal)
                                                val snap = WatchPartyRoomSnapshot.fromJson(roomId, rootJson)
                                                onSnapshot(snap)
                                                if (snap == null) return
                                            }
                                        }
                                        "patch" -> {
                                            val env = runCatching { JSONObject(dataStr) }.getOrNull()
                                            if (env != null) {
                                                val path = env.optString("path", "/")
                                                val patchObj = env.optJSONObject("data")
                                                if (patchObj != null) {
                                                    rootJson = applySsePatch(rootJson, path, patchObj)
                                                    val snap = WatchPartyRoomSnapshot.fromJson(roomId, rootJson)
                                                    onSnapshot(snap)
                                                }
                                            }
                                        }
                                        "auth_revoked" -> {
                                            forceAuthRefresh = true
                                            break
                                        }
                                        "cancel" -> {
                                            onSnapshot(null)
                                            return
                                        }
                                        // keep-alive -> no-op
                                    }
                                }
                                eventName = ""
                                dataLines.setLength(0)
                            }
                            line.startsWith("event:") -> {
                                eventName = line.removePrefix("event:").trim()
                            }
                            line.startsWith("data:") -> {
                                if (dataLines.isNotEmpty()) dataLines.append('\n')
                                dataLines.append(line.removePrefix("data:").trim())
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                if (shouldStop() || Thread.currentThread().isInterrupted) break
                onStreamError(e.message ?: "Watch Party connection interrupted")
                try {
                    Thread.sleep(backoffMs.coerceAtMost(8_000L))
                } catch (_: InterruptedException) {
                    break
                }
                backoffMs = (backoffMs * 2L).coerceAtMost(8_000L)
            } finally {
                call.cancel()
            }
        }
    }

    internal fun applySsePut(root: JSONObject?, path: String, data: Any?): JSONObject? {
        val segments = path.split('/').filter { it.isNotBlank() }
        if (segments.isEmpty()) {
            return if (data is JSONObject) cloneJsonObject(data) else null
        }
        val base = if (root != null) cloneJsonObject(root) else JSONObject()
        var cursor = base
        for (i in 0 until segments.lastIndex) {
            val seg = segments[i]
            val existing = cursor.optJSONObject(seg)
            cursor = if (existing != null) {
                existing
            } else {
                val created = JSONObject()
                cursor.put(seg, created)
                created
            }
        }
        val leaf = segments.last()
        if (data == null || data === JSONObject.NULL) {
            cursor.remove(leaf)
        } else {
            cursor.put(leaf, if (data is JSONObject) cloneJsonObject(data) else data)
        }
        return base
    }

    internal fun applySsePatch(root: JSONObject?, path: String, patch: JSONObject): JSONObject {
        val segments = path.split('/').filter { it.isNotBlank() }
        val base = if (root != null) cloneJsonObject(root) else JSONObject()
        var cursor = base
        for (seg in segments) {
            val existing = cursor.optJSONObject(seg)
            cursor = if (existing != null) {
                existing
            } else {
                val created = JSONObject()
                cursor.put(seg, created)
                created
            }
        }
        val keys = patch.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = if (patch.isNull(k)) null else patch.opt(k)
            if (v == null || v === JSONObject.NULL) {
                cursor.remove(k)
            } else {
                cursor.put(k, if (v is JSONObject) cloneJsonObject(v) else v)
            }
        }
        return base
    }

    private fun cloneJsonObject(src: JSONObject): JSONObject = JSONObject(src.toString())
}
