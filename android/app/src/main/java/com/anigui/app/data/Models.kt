package com.anigui.app.data

import org.json.JSONArray
import org.json.JSONObject

const val DEFAULT_SYNC_SERVER_URL = "https://ani-gui-sync.anisuda.workers.dev"
const val DEFAULT_MIRURO_BASE = "https://miruro.cx"
const val ADMIN_USER_ID = "keera"
const val ADMIN_USER_NAME = "Keera"
const val DEFAULT_ADMIN_PIN = "0000"
const val PROFILE_SYNC_SCHEMA_V2 = 2
const val THIRTY_DAYS_SECS = 2_592_000L
const val ONE_WEEK_SECS = 604_800L

enum class WatchMode(val wire: String) {
    Sub("Sub"),
    Dub("Dub");

    companion object {
        fun fromWire(v: String?): WatchMode =
            if (v.equals("Dub", ignoreCase = true)) Dub else Sub
    }
}

enum class AppLanguage(val wire: String) {
    English("English"),
    Arabic("Arabic");

    companion object {
        fun fromWire(v: String?): AppLanguage =
            if (v.equals("Arabic", ignoreCase = true) || v.equals("ar", ignoreCase = true)) Arabic else English
    }
}

enum class NavTab {
    Home,
    Search,
    Details,
    Lists,
    Collections,
    Friends,
    Downloads,
    Schedule,
    Upcoming,
    Users,
    Profile,
    Settings,
    NowPlaying
}

private fun JSONObject.optCleanString(key: String): String =
    if (isNull(key)) "" else optString(key, "").trim()

private fun JSONObject.optNullableInt(vararg keys: String): Int? {
    for (key in keys) {
        if (!has(key) || isNull(key)) continue
        val raw = opt(key) ?: continue
        when (raw) {
            is Number -> return raw.toInt()
            is String -> raw.trim().toIntOrNull()?.let { return it }
        }
    }
    return null
}

data class FriendUser(
    val id: String,
    val name: String,
    val avatar: String? = null
) {
    companion object {
        fun fromJson(o: JSONObject): FriendUser {
            val id = o.optCleanString("id")
            val name = o.optCleanString("name").ifBlank { id }
            val avatar = o.optCleanString("avatar").ifBlank { null }
            return FriendUser(
                id = id,
                name = name,
                avatar = avatar
            )
        }
    }
}

data class FriendRequestItem(
    val friendshipId: Long,
    val userId: String,
    val name: String,
    val avatar: String? = null,
    val createdAt: Long = 0L
) {
    companion object {
        fun fromJson(o: JSONObject): FriendRequestItem = FriendRequestItem(
            friendshipId = o.optLong("friendship_id", 0L),
            userId = o.optString("user_id", ""),
            name = o.optString("name", o.optString("user_id", "")),
            avatar = if (o.isNull("avatar")) null else o.optString("avatar").ifBlank { null },
            createdAt = o.optLong("created_at", 0L)
        )
    }
}

data class RecommendationItem(
    val id: Long,
    val senderId: String,
    val senderName: String,
    val senderAvatar: String? = null,
    val mediaId: String,
    val mediaType: String,
    val title: String,
    val posterUrl: String? = null,
    val note: String = "",
    val isRead: Boolean = false,
    val createdAt: Long = 0L
) {
    fun toAnimeSearchResult(): AnimeSearchResult {
        val kind = when {
            mediaType.equals("movie", ignoreCase = true) || mediaId.startsWith("mv_") -> MediaKind.Movie
            mediaType.equals("series", ignoreCase = true) || mediaId.startsWith("tv_") -> MediaKind.Series
            else -> MediaKind.Anime
        }
        val cleanAl = mediaId.removePrefix("al:").trim()
        val imdb = cleanAl.removePrefix("mv_").removePrefix("tv_")
            .takeIf { it != cleanAl && it.startsWith("tt") }
        return AnimeSearchResult(
            animeId = if (kind.isCinema()) cleanAl else "$cleanAl::",
            anilistId = cleanAl,
            title = title,
            format = when (kind) {
                MediaKind.Movie -> "MOVIE"
                MediaKind.Series -> "SERIES"
                MediaKind.Anime -> ""
            },
            coverUrl = posterUrl,
            mediaKind = kind,
            imdbId = imdb
        )
    }

    companion object {
        fun fromJson(o: JSONObject): RecommendationItem = RecommendationItem(
            id = o.optLong("id", 0L),
            senderId = o.optString("sender_id", ""),
            senderName = o.optString("sender_name", o.optString("sender_id", "")),
            senderAvatar = if (o.isNull("sender_avatar")) null else o.optString("sender_avatar").ifBlank { null },
            mediaId = o.optString("media_id", ""),
            mediaType = o.optString("media_type", "anime"),
            title = o.optString("title", ""),
            posterUrl = if (o.isNull("poster_url")) null else o.optString("poster_url").ifBlank { null },
            note = if (o.isNull("note")) "" else o.optString("note", ""),
            isRead = o.optBoolean("is_read", false),
            createdAt = o.optLong("created_at", 0L)
        )
    }
}

data class WatchInviteItem(
    val id: Long,
    val roomId: String,
    val senderId: String,
    val senderName: String,
    val senderAvatar: String? = null,
    val mediaId: String,
    val mediaType: String,
    val title: String,
    val episodeLabel: String = "",
    val episodeNumber: Int? = null,
    val sourceId: String = "",
    val posterUrl: String? = null,
    val createdAt: Long = 0L,
    val expiresAt: Long = 0L
) {
    companion object {
        fun fromJson(o: JSONObject): WatchInviteItem = WatchInviteItem(
            id = o.optLong("id", 0L),
            roomId = o.optString("room_id", ""),
            senderId = o.optString("sender_id", ""),
            senderName = o.optString("sender_name", o.optString("sender_id", "")),
            senderAvatar = if (o.isNull("sender_avatar")) null else o.optString("sender_avatar").ifBlank { null },
            mediaId = o.optString("media_id", ""),
            mediaType = o.optString("media_type", "anime"),
            title = o.optString("title", ""),
            episodeLabel = if (o.isNull("episode_label")) "" else o.optString("episode_label", ""),
            episodeNumber = if (o.isNull("episode_number")) null else o.optInt("episode_number", 0).takeIf { it > 0 },
            sourceId = if (o.isNull("source_id")) "" else o.optString("source_id", ""),
            posterUrl = if (o.isNull("poster_url")) null else o.optString("poster_url").ifBlank { null },
            createdAt = o.optLong("created_at", 0L),
            expiresAt = o.optLong("expires_at", 0L)
        )
    }
}

data class SocialInboxPayload(
    val recommendations: List<RecommendationItem> = emptyList(),
    val watchInvites: List<WatchInviteItem> = emptyList(),
    val friends: List<FriendUser> = emptyList(),
    val incomingRequests: List<FriendRequestItem> = emptyList(),
    val outgoingRequests: List<FriendRequestItem> = emptyList(),
    val unreadRecommendationsCount: Int = 0,
    val pendingFriendRequestsCount: Int = 0,
    val pendingWatchInvitesCount: Int = 0
)

data class FriendHistoryItem(
    val id: String,
    val ep: String,
    val title: String,
    val ts: Long = 0L
) {
    companion object {
        fun fromJson(o: JSONObject): FriendHistoryItem? {
            val rawId = o.optCleanString("id").removePrefix("al:").trim()
            val ep = o.optCleanString("ep")
            if (rawId.isBlank() || ep.isBlank()) return null
            val rawTs = if (o.isNull("ts")) 0L else o.optLong("ts", 0L)
            return FriendHistoryItem(
                id = rawId,
                ep = ep,
                title = o.optCleanString("title"),
                ts = rawTs.coerceAtLeast(0L)
            )
        }
    }
}

data class FriendLibraryPayload(
    val friend: FriendUser,
    val locked: Boolean = false,
    val updatedAt: Long = 0L,
    val library: LibraryState = LibraryState(collections = emptyList()),
    val history: List<FriendHistoryItem> = emptyList()
) {
    companion object {
        fun fromJson(o: JSONObject): FriendLibraryPayload {
            val locked = o.optBoolean("locked", false)
            val friendObj = o.optJSONObject("friend")
            val profileObj = o.optJSONObject("profile")
            val friend = when {
                friendObj != null -> {
                    val parsed = FriendUser.fromJson(friendObj)
                    if (parsed.name.isBlank() && profileObj != null) {
                        parsed.copy(
                            name = profileObj.optCleanString("display_name")
                                .ifBlank { profileObj.optCleanString("username") }
                                .ifBlank { parsed.id },
                            avatar = parsed.avatar ?: profileObj.optCleanString("avatar_url").ifBlank { null }
                        )
                    } else parsed
                }
                profileObj != null -> {
                    val id = profileObj.optCleanString("id").ifBlank { profileObj.optCleanString("username") }
                    val name = profileObj.optCleanString("display_name")
                        .ifBlank { profileObj.optCleanString("username") }
                        .ifBlank { id }
                    FriendUser(
                        id = id,
                        name = name,
                        avatar = profileObj.optCleanString("avatar_url").ifBlank { null }
                    )
                }
                else -> FriendUser("", "")
            }
            if (locked) {
                return FriendLibraryPayload(
                    friend = friend,
                    locked = true,
                    updatedAt = 0L,
                    library = LibraryState(statusLists = emptyList(), collections = emptyList()),
                    history = emptyList()
                )
            }
            val libObj = if (!o.isNull("library")) o.optJSONObject("library") else null
            val libRaw = when {
                libObj != null -> libObj.toString()
                !o.isNull("library") -> o.optString("library", "").trim().takeIf { it.startsWith("{") }
                else -> null
            }
            val lib = if (libRaw != null) {
                LibraryState.fromJsonString(libRaw, ensureDefaults = false)
            } else {
                LibraryState(statusLists = emptyList(), collections = emptyList())
            }
            val hist = buildList {
                val arr = if (!o.isNull("history")) o.optJSONArray("history") else null
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { obj ->
                            FriendHistoryItem.fromJson(obj)?.let { add(it) }
                        }
                    }
                }
            }
            return FriendLibraryPayload(
                friend = friend,
                locked = false,
                updatedAt = if (o.isNull("updated_at")) 0L else o.optLong("updated_at", 0L),
                library = lib,
                history = hist
            )
        }
    }
}

data class BroadcastMessage(
    val id: Long,
    val title: String,
    val body: String,
    val actionLabel: String? = null,
    val actionUrl: String? = null,
    val createdAt: Long = 0L
) {
    companion object {
        fun fromJson(o: JSONObject): BroadcastMessage = BroadcastMessage(
            id = o.optLong("id", 0L),
            title = o.optString("title", ""),
            body = o.optString("body", ""),
            actionLabel = if (o.isNull("action_label")) null else o.optString("action_label").ifBlank { null },
            actionUrl = if (o.isNull("action_url")) null else o.optString("action_url").ifBlank { null },
            createdAt = o.optLong("created_at", 0L)
        )
    }
}

data class StartupSocialMeta(
    val unreadRecommendationsCount: Int = 0,
    val pendingFriendRequestsCount: Int = 0,
    val pendingWatchInvitesCount: Int = 0,
    val activeBroadcast: BroadcastMessage? = null
) {
    companion object {
        fun fromJson(o: JSONObject?): StartupSocialMeta {
            if (o == null) return StartupSocialMeta()
            val bObj = if (o.isNull("active_broadcast")) null else o.optJSONObject("active_broadcast")
            return StartupSocialMeta(
                unreadRecommendationsCount = o.optInt("unread_recommendations_count", 0).coerceAtLeast(0),
                pendingFriendRequestsCount = o.optInt("pending_friend_requests_count", 0).coerceAtLeast(0),
                pendingWatchInvitesCount = o.optInt("pending_watch_invites_count", 0).coerceAtLeast(0),
                activeBroadcast = bObj?.let { BroadcastMessage.fromJson(it) }?.takeIf { it.id > 0L && it.title.isNotBlank() }
            )
        }
    }
}

enum class DiscoveryCategory(val key: String) {
    Latest("latest"),
    Trending("trending"),
    TopRated("topRated")
}

enum class MediaKind(val wire: String) {
    Anime("Anime"),
    Movie("Movie"),
    Series("Series");

    fun isMovie(): Boolean = this == Movie
    fun isSeries(): Boolean = this == Series
    fun isCinema(): Boolean = this != Anime

    companion object {
        fun fromWire(v: String?): MediaKind = when (v?.trim()?.uppercase()) {
            "MOVIE" -> Movie
            "SERIES", "TV" -> Series
            "ANIME", "OVA", "ONA", "SPECIAL", "TV_SHORT" -> Anime
            else -> Anime
        }
    }
}

fun resolveMediaKindForFilter(rawId: String, item: AnimeSearchResult?): MediaKind {
    val cleanId = rawId.trim().removePrefix("al:").substringBefore("::").trim().lowercase()
    if (cleanId.startsWith("mv_")) return MediaKind.Movie
    if (cleanId.startsWith("tv_")) return MediaKind.Series
    if (item != null) {
        if (item.mediaKind != MediaKind.Anime) return item.mediaKind
        val fmt = item.format.trim().uppercase()
        if (fmt == "SERIES") return MediaKind.Series
        val isNonAnimeEntry = !item.imdbId.isNullOrBlank() ||
            (cleanId.isNotEmpty() && !cleanId.all { it.isDigit() } && item.miruroId.isBlank() && item.malId.isBlank())
        if (isNonAnimeEntry) {
            if (fmt == "MOVIE") return MediaKind.Movie
            if (fmt == "TV" || fmt == "SERIES") return MediaKind.Series
        }
    }
    return MediaKind.Anime
}

enum class MediaFilter {
    All,
    Anime,
    Movie,
    Series;

    fun matches(kind: MediaKind): Boolean = when (this) {
        All -> true
        Anime -> kind == MediaKind.Anime
        Movie -> kind == MediaKind.Movie
        Series -> kind == MediaKind.Series
    }
}

data class SeriesEpisodeMeta(
    val season: Int,
    val episode: Int,
    val token: String,
    val title: String,
    val overview: String = "",
    val released: String = "",
    val thumbnail: String? = null
)

data class BuiltinAvatar(val id: String, val label: String, val assetPath: String)

val BUILTIN_AVATARS = listOf(
    BuiltinAvatar("crimson_blade", "Crimson Blade", "avatars/crimson_blade.jpg"),
    BuiltinAvatar("cyber_runner", "Cyber Runner", "avatars/cyber_runner.jpg"),
    BuiltinAvatar("kitsune_mask", "Kitsune", "avatars/kitsune_mask.jpg"),
    BuiltinAvatar("cozy_neko", "Cozy Neko", "avatars/cozy_neko.jpg"),
    BuiltinAvatar("moonlight_mage", "Moon Mage", "avatars/moonlight_mage.jpg"),
    BuiltinAvatar("storm_ronin", "Storm Ronin", "avatars/storm_ronin.jpg"),
    BuiltinAvatar("shadow_shinobi", "Shinobi", "avatars/shadow_shinobi.jpg"),
    BuiltinAvatar("starlight_rose", "Starlight", "avatars/starlight_rose.jpg"),
)

enum class DownloadsViewMode(val wire: String) {
    Grid("grid"),
    Deck("deck"),
    List("list");

    companion object {
        fun fromWire(v: String?): DownloadsViewMode =
            entries.firstOrNull { it.wire.equals(v, ignoreCase = true) } ?: Grid
    }
}

data class AppSettings(
    val miruroBase: String = DEFAULT_MIRURO_BASE,
    val mode: WatchMode = WatchMode.Sub,
    val quality: String = "best",
    val exactMatch: Boolean = false,
    val skipIntro: Boolean = false,
    val autoSubSync: Boolean = true,
    val defaultSubDelaySecs: Double = 0.0,
    val language: AppLanguage = AppLanguage.English,
    val subFontSizeSp: Float = 20f,
    val subBackgroundEnabled: Boolean = false,
    val subBackgroundAlpha: Float = 0.55f,
    val subTextColor: String = "white",
    val subOutlineEnabled: Boolean = true,
    val subBold: Boolean = true,
    val subBottomMarginDp: Float = 20f,
    val customDownloadDir: String = "",
    val downloadsViewMode: DownloadsViewMode = DownloadsViewMode.Grid,
    val notifyNewEpisodes: Boolean = true,
    val notifyAppUpdates: Boolean = true,
    val notifySocial: Boolean = true,
    val autoCleanDownloads: Boolean = true,
    val smartRollingDownloads: Boolean = false,
    val smartRollingWifiOnly: Boolean = true,
    val nightAudioMode: Boolean = false,
    val developerDebugMode: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("miruro_base", miruroBase)
        put("mode", mode.wire)
        put("quality", quality)
        put("exact_match", exactMatch)
        put("skip_intro", skipIntro)
        put("auto_sub_sync", autoSubSync)
        put("default_sub_delay_secs", defaultSubDelaySecs)
        put("language", language.wire)
        put("sub_font_size_sp", subFontSizeSp.toDouble())
        put("sub_background_enabled", subBackgroundEnabled)
        put("sub_background_alpha", subBackgroundAlpha.toDouble())
        put("sub_text_color", subTextColor)
        put("sub_outline_enabled", subOutlineEnabled)
        put("sub_bold", subBold)
        put("sub_bottom_margin_dp", subBottomMarginDp.toDouble())
        put("download_dir", customDownloadDir)
        put("downloads_view_mode", downloadsViewMode.wire)
        put("notify_new_episodes", notifyNewEpisodes)
        put("notify_app_updates", notifyAppUpdates)
        put("notify_social", notifySocial)
        put("auto_clean_downloads", autoCleanDownloads)
        put("smart_rolling_downloads", smartRollingDownloads)
        put("smart_rolling_wifi_only", smartRollingWifiOnly)
        put("night_audio_mode", nightAudioMode)
        put("developer_debug_mode", developerDebugMode)
    }

    companion object {
        fun fromJson(o: JSONObject): AppSettings = AppSettings(
            miruroBase = o.optString("miruro_base", DEFAULT_MIRURO_BASE).ifBlank { DEFAULT_MIRURO_BASE },
            mode = WatchMode.fromWire(o.optString("mode", "Sub")),
            quality = o.optString("quality", "best").ifBlank { "best" },
            exactMatch = o.optBoolean("exact_match", false),
            skipIntro = o.optBoolean("skip_intro", false),
            autoSubSync = o.optBoolean("auto_sub_sync", true),
            defaultSubDelaySecs = o.optDouble("default_sub_delay_secs", 0.0),
            language = AppLanguage.fromWire(o.optString("language", "English")),
            subFontSizeSp = o.optDouble("sub_font_size_sp", 20.0).toFloat().coerceIn(14f, 36f),
            subBackgroundEnabled = o.optBoolean("sub_background_enabled", false),
            subBackgroundAlpha = o.optDouble("sub_background_alpha", 0.55).toFloat().coerceIn(0.15f, 0.95f),
            subTextColor = o.optString("sub_text_color", "white").ifBlank { "white" },
            subOutlineEnabled = o.optBoolean("sub_outline_enabled", true),
            subBold = o.optBoolean("sub_bold", true),
            subBottomMarginDp = o.optDouble("sub_bottom_margin_dp", 20.0).toFloat().coerceIn(8f, 96f),
            customDownloadDir = o.optString("download_dir", "").trim(),
            downloadsViewMode = DownloadsViewMode.fromWire(o.optString("downloads_view_mode", "grid")),
            notifyNewEpisodes = o.optBoolean("notify_new_episodes", true),
            notifyAppUpdates = o.optBoolean("notify_app_updates", true),
            notifySocial = o.optBoolean("notify_social", true),
            autoCleanDownloads = o.optBoolean("auto_clean_downloads", true),
            smartRollingDownloads = o.optBoolean("smart_rolling_downloads", false),
            smartRollingWifiOnly = o.optBoolean("smart_rolling_wifi_only", true),
            nightAudioMode = o.optBoolean("night_audio_mode", false),
            developerDebugMode = o.optBoolean("developer_debug_mode", false)
        )
    }
}

data class AccountProfile(
    val id: String,
    val name: String,
    val isAdmin: Boolean,
    val pinHash: String,
    val usingDefaultPin: Boolean = false,
    val avatar: String? = null,
    val updatedAt: Long = 0L
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("is_admin", isAdmin || id == ADMIN_USER_ID)
        put("pin_hash", pinHash)
        put("using_default_pin", usingDefaultPin)
        if (avatar != null) put("avatar", avatar) else put("avatar", JSONObject.NULL)
        put("updated_at", updatedAt)
    }

    companion object {
        fun fromJson(o: JSONObject): AccountProfile = AccountProfile(
            id = o.optString("id", ""),
            name = o.optString("name", o.optString("id", "")),
            isAdmin = o.optBoolean("is_admin", false) || o.optString("id") == ADMIN_USER_ID,
            pinHash = o.optString("pin_hash", ""),
            usingDefaultPin = o.optBoolean("using_default_pin", false),
            avatar = if (o.isNull("avatar")) null else o.optString("avatar").ifBlank { null },
            updatedAt = o.optLong("updated_at", 0L)
        )
    }
}

data class PublicProfile(
    val id: String,
    val name: String,
    val isAdmin: Boolean,
    val usingDefaultPin: Boolean = false,
    val avatar: String? = null,
    val updatedAt: Long = 0L
) {
    companion object {
        fun fromJson(o: JSONObject): PublicProfile = PublicProfile(
            id = o.optString("id", ""),
            name = o.optString("name", o.optString("id", "")),
            isAdmin = o.optBoolean("is_admin", false) || o.optString("id") == ADMIN_USER_ID,
            usingDefaultPin = o.optBoolean("using_default_pin", false),
            avatar = if (o.isNull("avatar")) null else o.optString("avatar").ifBlank { null },
            updatedAt = o.optLong("updated_at", 0L)
        )

        fun fromAccount(a: AccountProfile): PublicProfile = PublicProfile(
            id = a.id,
            name = a.name,
            isAdmin = a.isAdmin || a.id == ADMIN_USER_ID,
            usingDefaultPin = a.usingDefaultPin,
            avatar = a.avatar,
            updatedAt = a.updatedAt
        )
    }
}

data class ProfileSyncBundle(
    val profileId: String,
    val schemaVersion: Int = PROFILE_SYNC_SCHEMA_V2,
    val rev: Long = 0L,
    val updatedAt: Long = 0L,
    val libraryJson: String? = null,
    val aniHsts: String? = null,
    val cwHiddenJson: String? = null,
    val resumeFiles: Map<String, String> = emptyMap(),
    val resumeTombstones: Map<String, Long> = emptyMap(),
    val deletedContinueWatching: Map<String, Long> = emptyMap(),
    val historyTombstones: Map<String, Long> = emptyMap(),
    val bookmarksJson: String? = null,
    val bookmarkTombstones: Map<String, Long> = emptyMap(),
    val watchedEpisodes: Map<String, WatchedEpisodeEntry> = emptyMap(),
    val watchedEpisodesJson: String? = null,
    val watchedEpisodeTombstones: Map<String, Long> = emptyMap()
) {
    fun hasAnyData(): Boolean {
        if (!aniHsts.isNullOrBlank()) return true
        if (resumeFiles.isNotEmpty() || resumeTombstones.isNotEmpty() || deletedContinueWatching.isNotEmpty() || historyTombstones.isNotEmpty()) return true
        if (bookmarkTombstones.isNotEmpty() || TimestampBookmark.listFromJsonString(bookmarksJson).isNotEmpty()) return true
        if (watchedEpisodes.isNotEmpty() || watchedEpisodeTombstones.isNotEmpty() || WatchedEpisodeEntry.mapFromJsonString(watchedEpisodesJson).isNotEmpty()) return true
        if (!cwHiddenJson.isNullOrBlank() && cwHiddenJson.trim() != "{}") return true
        if (!libraryJson.isNullOrBlank()) {
            val lib = LibraryState.fromJsonString(libraryJson)
            if (lib.catalog.isNotEmpty() ||
                lib.statusLists.any { it.items.isNotEmpty() || !it.isDefault || !it.visibleToFriends || it.privacyUpdatedAt > 0L } ||
                lib.collections.any { it.items.isNotEmpty() || it.id !in DEFAULT_COLLECTION_IDS || !it.visibleToFriends || it.privacyUpdatedAt > 0L } ||
                lib.profileLocked ||
                lib.profileLockedUpdatedAt > 0L ||
                lib.statusTombstones.isNotEmpty() ||
                lib.deletedListIds.isNotEmpty() ||
                lib.deletedCollectionIds.isNotEmpty() ||
                lib.collectionRemovals.isNotEmpty()
            ) return true
        }
        return false
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("profile_id", profileId)
        put("schema_version", schemaVersion)
        put("rev", rev)
        put("updated_at", updatedAt)
        put("library_json", libraryJson ?: JSONObject.NULL)
        put("ani_hsts", aniHsts ?: JSONObject.NULL)
        put("cw_hidden_json", cwHiddenJson ?: JSONObject.NULL)
        val rf = JSONObject()
        resumeFiles.forEach { (k, v) -> rf.put(k, v) }
        put("resume_files", rf)
        val rt = JSONObject()
        resumeTombstones.forEach { (k, v) -> rt.put(k, v) }
        put("resume_tombstones", rt)
        val dcw = JSONObject()
        deletedContinueWatching.forEach { (k, v) -> dcw.put(k, v) }
        put("deleted_continue_watching", dcw)
        val ht = JSONObject()
        historyTombstones.forEach { (k, v) -> ht.put(k, v) }
        put("history_tombstones", ht)
        put("bookmarks_json", bookmarksJson ?: JSONObject.NULL)
        val bt = JSONObject()
        bookmarkTombstones.forEach { (k, v) -> bt.put(k, v) }
        put("bookmark_tombstones", bt)
        put("watchedEpisodes", WatchedEpisodeEntry.canonicalMapToJsonObject(watchedEpisodes))
        put("watched_episodes_json", watchedEpisodesJson ?: JSONObject.NULL)
        val wt = JSONObject()
        watchedEpisodeTombstones.forEach { (k, v) -> wt.put(k, v) }
        put("watched_episode_tombstones", wt)
    }

    companion object {
        fun fromJson(o: JSONObject): ProfileSyncBundle {
            val rf = mutableMapOf<String, String>()
            o.optJSONObject("resume_files")?.let { obj ->
                obj.keys().forEach { k -> rf[k] = obj.optString(k, "") }
            }
            val rt = mutableMapOf<String, Long>()
            o.optJSONObject("resume_tombstones")?.let { obj ->
                obj.keys().forEach { k -> rt[k] = obj.optLong(k, 0L) }
            }
            val dcw = mutableMapOf<String, Long>()
            o.optJSONObject("deleted_continue_watching")?.let { obj ->
                obj.keys().forEach { k -> dcw[k] = obj.optLong(k, 0L) }
            }
            val ht = mutableMapOf<String, Long>()
            o.optJSONObject("history_tombstones")?.let { obj ->
                obj.keys().forEach { k -> ht[k] = obj.optLong(k, 0L) }
            }
            val bt = mutableMapOf<String, Long>()
            o.optJSONObject("bookmark_tombstones")?.let { obj ->
                obj.keys().forEach { k -> bt[k] = obj.optLong(k, 0L) }
            }
            val we = WatchedEpisodeEntry.canonicalMapFromJsonObject(
                o.optJSONObject("watchedEpisodes") ?: o.optJSONObject("watched_episodes")
            )
            val wt = mutableMapOf<String, Long>()
            o.optJSONObject("watched_episode_tombstones")?.let { obj ->
                obj.keys().forEach { k -> wt[k] = obj.optLong(k, 0L) }
            }
            return ProfileSyncBundle(
                profileId = o.optString("profile_id", ""),
                schemaVersion = o.optInt("schema_version", 1),
                rev = o.optLong("rev", 0L),
                updatedAt = o.optLong("updated_at", 0L),
                libraryJson = if (o.isNull("library_json")) null else o.optString("library_json"),
                aniHsts = if (o.isNull("ani_hsts")) null else o.optString("ani_hsts"),
                cwHiddenJson = if (o.isNull("cw_hidden_json")) null else o.optString("cw_hidden_json"),
                resumeFiles = rf,
                resumeTombstones = rt,
                deletedContinueWatching = dcw,
                historyTombstones = ht,
                bookmarksJson = if (o.isNull("bookmarks_json")) null else o.optString("bookmarks_json"),
                bookmarkTombstones = bt,
                watchedEpisodes = we,
                watchedEpisodesJson = if (o.isNull("watched_episodes_json")) null else o.optString("watched_episodes_json"),
                watchedEpisodeTombstones = wt
            )
        }
    }
}

data class ProfileSyncSnapshot(
    val rev: Long = 0L,
    val knownResumeFiles: Map<String, Long> = emptyMap(),
    val resumeTombstones: Map<String, Long> = emptyMap(),
    val deletedContinueWatching: Map<String, Long> = emptyMap(),
    val historyTombstones: Map<String, Long> = emptyMap(),
    val bookmarkTombstones: Map<String, Long> = emptyMap(),
    val watchedEpisodeTombstones: Map<String, Long> = emptyMap()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("rev", rev)
        put("known_resume_files", JSONObject().apply { knownResumeFiles.forEach { (k, v) -> put(k, v) } })
        put("resume_tombstones", JSONObject().apply { resumeTombstones.forEach { (k, v) -> put(k, v) } })
        put("deleted_continue_watching", JSONObject().apply { deletedContinueWatching.forEach { (k, v) -> put(k, v) } })
        put("history_tombstones", JSONObject().apply { historyTombstones.forEach { (k, v) -> put(k, v) } })
        put("bookmark_tombstones", JSONObject().apply { bookmarkTombstones.forEach { (k, v) -> put(k, v) } })
        put("watched_episode_tombstones", JSONObject().apply { watchedEpisodeTombstones.forEach { (k, v) -> put(k, v) } })
    }

    companion object {
        fun fromJson(o: JSONObject): ProfileSyncSnapshot {
            val kr = mutableMapOf<String, Long>()
            o.optJSONObject("known_resume_files")?.let { obj ->
                obj.keys().forEach { k -> kr[k] = obj.optLong(k, 0L) }
            }
            val rt = mutableMapOf<String, Long>()
            o.optJSONObject("resume_tombstones")?.let { obj ->
                obj.keys().forEach { k -> rt[k] = obj.optLong(k, 0L) }
            }
            val dcw = mutableMapOf<String, Long>()
            o.optJSONObject("deleted_continue_watching")?.let { obj ->
                obj.keys().forEach { k -> dcw[k] = obj.optLong(k, 0L) }
            }
            val ht = mutableMapOf<String, Long>()
            o.optJSONObject("history_tombstones")?.let { obj ->
                obj.keys().forEach { k -> ht[k] = obj.optLong(k, 0L) }
            }
            val bt = mutableMapOf<String, Long>()
            o.optJSONObject("bookmark_tombstones")?.let { obj ->
                obj.keys().forEach { k -> bt[k] = obj.optLong(k, 0L) }
            }
            val wt = mutableMapOf<String, Long>()
            o.optJSONObject("watched_episode_tombstones")?.let { obj ->
                obj.keys().forEach { k -> wt[k] = obj.optLong(k, 0L) }
            }
            return ProfileSyncSnapshot(
                rev = o.optLong("rev", 0L),
                knownResumeFiles = kr,
                resumeTombstones = rt,
                deletedContinueWatching = dcw,
                historyTombstones = ht,
                bookmarkTombstones = bt,
                watchedEpisodeTombstones = wt
            )
        }
    }
}

data class WatchedEpisodeEntry(
    val completedAt: Long = 0L,
    val autoCascaded: Boolean = false,
    val watched: Boolean = true
) {
    val updatedAt: Long get() = completedAt

    fun toJson(): JSONObject = JSONObject().apply {
        put("completed_at", completedAt)
        put("auto_cascaded", watched && autoCascaded)
    }

    fun toCanonicalJson(): JSONObject = JSONObject().apply {
        put("watched", watched)
        put("updatedAt", completedAt)
        if (watched && autoCascaded) put("auto_cascaded", true)
    }

    companion object {
        fun fromJson(o: JSONObject): WatchedEpisodeEntry {
            val watched = if (o.has("watched") && !o.isNull("watched")) {
                o.optBoolean("watched", true)
            } else true
            val ts = when {
                o.has("updatedAt") && !o.isNull("updatedAt") -> o.optLong("updatedAt", 0L)
                o.has("updated_at") && !o.isNull("updated_at") -> o.optLong("updated_at", 0L)
                o.has("completed_at") && !o.isNull("completed_at") -> o.optLong("completed_at", 0L)
                else -> o.optLong("watched_at", 0L)
            }
            return WatchedEpisodeEntry(
                completedAt = ts.coerceAtLeast(0L),
                autoCascaded = watched && o.optBoolean("auto_cascaded", false),
                watched = watched
            )
        }

        fun mapToJsonString(map: Map<String, WatchedEpisodeEntry>): String = JSONObject().apply {
            map.toSortedMap().forEach { (k, v) ->
                if (k.isNotBlank() && v.watched) put(k, v.toJson())
            }
        }.toString()

        fun canonicalMapToJsonObject(map: Map<String, WatchedEpisodeEntry>): JSONObject = JSONObject().apply {
            map.toSortedMap().forEach { (k, v) ->
                val nk = normalizeWatchedEpisodeKey(k)
                if (nk.isNotBlank()) put(nk, v.toCanonicalJson())
            }
        }

        fun canonicalMapFromJsonObject(obj: JSONObject?): Map<String, WatchedEpisodeEntry> {
            if (obj == null) return emptyMap()
            val out = sortedMapOf<String, WatchedEpisodeEntry>()
            obj.keys().forEach { k ->
                val nk = normalizeWatchedEpisodeKey(k)
                if (nk.isNotBlank()) {
                    obj.optJSONObject(k)?.let { eObj ->
                        out[nk] = fromJson(eObj)
                    }
                }
            }
            return out
        }

        fun mapFromJsonString(raw: String?): Map<String, WatchedEpisodeEntry> {
            if (raw.isNullOrBlank()) return emptyMap()
            return runCatching {
                val obj = JSONObject(raw.trim())
                canonicalMapFromJsonObject(obj)
            }.getOrDefault(emptyMap())
        }
    }
}

fun normalizeWatchedMediaId(raw: String): String =
    raw.trim().removePrefix("al:").substringBefore("::").substringBefore(':').trim()

fun normalizeWatchedEpisodeToken(epNo: String): String {
    val ascii = normalizePinDigits(epNo).trim()
    if (ascii.isBlank()) return ""
    val parsed = CinemaClient.parseSeasonEpisodeToken(ascii)
    if (parsed != null) {
        return CinemaClient.formatSeasonEpisodeToken(parsed.first, parsed.second)
    }
    return ascii
}

fun watchedEpisodeKey(mediaId: String, epNo: String): String {
    val cleanId = normalizeWatchedMediaId(mediaId)
    val cleanEp = normalizeWatchedEpisodeToken(epNo)
    if (cleanId.isBlank() || cleanEp.isBlank()) return ""
    return "$cleanId::$cleanEp"
}

fun normalizeWatchedEpisodeKey(rawKey: String): String {
    val idx = rawKey.indexOf("::")
    if (idx <= 0) return ""
    val id = rawKey.substring(0, idx)
    val ep = rawKey.substring(idx + 2)
    return watchedEpisodeKey(id, ep)
}

/**
 * Returns all episodes in the same season strictly preceding [targetEp].
 * Never includes [targetEp] itself or any episode after it.
 */
fun precedingEpisodesInSeason(seasonEps: List<String>, targetEp: String): List<String> {
    val target = targetEp.trim()
    if (target.isBlank()) return emptyList()
    val parsedTarget = CinemaClient.parseSeasonEpisodeToken(target)
    if (parsedTarget != null) {
        val (targetSeason, targetNum) = parsedTarget
        if (seasonEps.isNotEmpty()) {
            return seasonEps.mapNotNull { raw ->
                val tok = raw.trim()
                if (tok == target) return@mapNotNull null
                val parsed = CinemaClient.parseSeasonEpisodeToken(tok) ?: return@mapNotNull null
                if (parsed.first == targetSeason && parsed.second < targetNum) tok else null
            }
        }
        return if (targetNum > 1) {
            (1 until targetNum).map { n -> "S%02dE%02d".format(java.util.Locale.US, targetSeason, n) }
        } else emptyList()
    }

    if (seasonEps.isNotEmpty()) {
        val targetNum = target.toDoubleOrNull()
        if (targetNum != null) {
            return seasonEps.mapNotNull { raw ->
                val tok = raw.trim()
                if (tok == target) return@mapNotNull null
                val num = tok.toDoubleOrNull() ?: return@mapNotNull null
                if (num < targetNum) tok else null
            }
        }
        val idx = seasonEps.indexOfFirst { it.trim() == target }
        return if (idx > 0) seasonEps.subList(0, idx).map { it.trim() }.filter { it.isNotBlank() } else emptyList()
    }

    val intTarget = target.toIntOrNull()
    return if (intTarget != null && intTarget > 1) {
        (1 until intTarget).map { it.toString() }
    } else emptyList()
}

/**
 * Computes the "Next Up" episode: first unwatched, non-in-progress episode strictly after
 * the latest watched or in-progress episode in [seasonEps].
 */
fun computeNextUpEpisode(
    seasonEps: List<String>,
    watchedEps: Set<String>,
    inProgressEps: Set<String>
): String? {
    val lastActiveIdx = seasonEps.indexOfLast { ep ->
        val tok = ep.trim()
        tok in watchedEps || tok in inProgressEps
    }
    if (lastActiveIdx < 0) return null
    for (i in (lastActiveIdx + 1) until seasonEps.size) {
        val tok = seasonEps[i].trim()
        if (tok !in watchedEps && tok !in inProgressEps) return tok
    }
    return null
}

data class TimestampBookmark(
    val id: String,
    val mediaId: String,
    val animeId: String = "",
    val mediaType: String = "anime",
    val title: String,
    val episodeLabel: String = "",
    val episodeNumber: String = "",
    val timestampSec: Long = 0L,
    val posterUrl: String? = null,
    val note: String = "",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("media_id", mediaId)
        put("anime_id", animeId)
        put("media_type", mediaType)
        put("title", title)
        put("episode_label", episodeLabel)
        put("episode_number", episodeNumber)
        put("timestamp_sec", timestampSec)
        put("poster_url", posterUrl ?: JSONObject.NULL)
        put("note", note)
        put("created_at", createdAt)
        put("updated_at", updatedAt)
    }

    companion object {
        fun fromJson(o: JSONObject): TimestampBookmark? {
            val id = o.optString("id", "").trim()
            val mediaId = o.optString("media_id", "").trim()
            val title = o.optString("title", "").trim()
            if (id.isBlank() || mediaId.isBlank() || title.isBlank()) return null
            val poster = if (o.isNull("poster_url")) null else o.optString("poster_url", "").trim().ifBlank { null }
            val createdAt = o.optLong("created_at", 0L)
            val updatedAt = o.optLong("updated_at", createdAt).let { if (it > 0L) it else createdAt }
            return TimestampBookmark(
                id = id,
                mediaId = mediaId,
                animeId = o.optString("anime_id", "").trim(),
                mediaType = o.optString("media_type", "anime").trim().ifBlank { "anime" },
                title = title,
                episodeLabel = o.optString("episode_label", "").trim(),
                episodeNumber = o.optString("episode_number", "").trim(),
                timestampSec = o.optLong("timestamp_sec", 0L).coerceAtLeast(0L),
                posterUrl = poster,
                note = o.optString("note", "").trim(),
                createdAt = createdAt,
                updatedAt = updatedAt
            )
        }

        fun listToJsonString(items: List<TimestampBookmark>): String = JSONArray().apply {
            items.sortedWith(compareByDescending<TimestampBookmark> { it.createdAt }.thenBy { it.id }).forEach {
                put(it.toJson())
            }
        }.toString()

        fun listFromJsonString(raw: String?): List<TimestampBookmark> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw.trim())
                buildList {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { fromJson(it)?.let(::add) }
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}

data class AnimeSearchResult(
    val animeId: String,
    val anilistId: String,
    val miruroId: String = "",
    val malId: String = "",
    val title: String,
    val englishTitle: String = "",
    val romajiTitle: String = "",
    val format: String = "",
    val coverUrl: String? = null,
    val mediumCoverUrl: String? = null,
    val bannerUrl: String? = null,
    val averageScore: Int? = null,
    val episodesCount: Int? = null,
    val seasonYear: Int? = null,
    val genres: List<String> = emptyList(),
    val description: String = "",
    val mediaKind: MediaKind = MediaKind.Anime,
    val imdbId: String? = null,
    val tmdbId: String? = null,
    val mediaStatus: String = "",
    val popularity: Int? = null,
    val releaseDate: String? = null
) {
    fun inferredMediaKind(): MediaKind = when {
        mediaKind != MediaKind.Anime -> mediaKind
        anilistId.startsWith("mv_") -> MediaKind.Movie
        anilistId.startsWith("tv_") -> MediaKind.Series
        else -> MediaKind.Anime
    }

    fun isMovie(): Boolean = inferredMediaKind() == MediaKind.Movie
    fun isMovieDisplay(loadedEpisodeCount: Int? = null): Boolean {
        if (isMovie()) return true
        val count = loadedEpisodeCount ?: episodesCount ?: 1
        return format.equals("MOVIE", ignoreCase = true) && count <= 1
    }
    fun isSeries(): Boolean = inferredMediaKind() == MediaKind.Series
    fun isCinema(): Boolean = inferredMediaKind().isCinema()

    /** Medium-resolution thumbnail URL optimized for fast list/grid/autocomplete rendering. */
    fun thumbnailUrl(): String? = coverUrl?.ifBlank { null } ?: mediumCoverUrl?.ifBlank { null }

    fun mergeWith(other: AnimeSearchResult): AnimeSearchResult = AnimeSearchResult(
        animeId = if (other.miruroId.isNotBlank() && miruroId.isBlank()) other.animeId else animeId.ifBlank { other.animeId },
        anilistId = anilistId.ifBlank { other.anilistId },
        miruroId = miruroId.ifBlank { other.miruroId },
        malId = malId.ifBlank { other.malId },
        title = title.ifBlank { other.title },
        englishTitle = englishTitle.ifBlank { other.englishTitle },
        romajiTitle = romajiTitle.ifBlank { other.romajiTitle },
        format = format.ifBlank { other.format },
        coverUrl = coverUrl?.ifBlank { null } ?: other.coverUrl?.ifBlank { null },
        mediumCoverUrl = mediumCoverUrl?.ifBlank { null } ?: other.mediumCoverUrl?.ifBlank { null },
        bannerUrl = bannerUrl?.ifBlank { null } ?: other.bannerUrl?.ifBlank { null },
        averageScore = averageScore ?: other.averageScore,
        episodesCount = episodesCount ?: other.episodesCount,
        seasonYear = seasonYear ?: other.seasonYear,
        genres = genres.ifEmpty { other.genres },
        description = description.ifBlank { other.description },
        mediaKind = if (mediaKind != MediaKind.Anime) mediaKind else other.mediaKind,
        imdbId = imdbId?.ifBlank { null } ?: other.imdbId?.ifBlank { null },
        tmdbId = tmdbId?.ifBlank { null } ?: other.tmdbId?.ifBlank { null },
        mediaStatus = mediaStatus.ifBlank { other.mediaStatus },
        popularity = popularity ?: other.popularity,
        releaseDate = releaseDate?.ifBlank { null } ?: other.releaseDate?.ifBlank { null }
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("anime_id", animeId)
        put("anilist_id", anilistId)
        put("miruro_id", miruroId)
        put("mal_id", malId)
        put("title", title)
        put("english_title", englishTitle.trim().ifBlank { null } ?: JSONObject.NULL)
        put("romaji_title", romajiTitle.trim().ifBlank { null } ?: JSONObject.NULL)
        put("format", format.trim().ifBlank { null } ?: JSONObject.NULL)
        put("cover_url", coverUrl?.trim()?.ifBlank { null } ?: JSONObject.NULL)
        put("medium_cover_url", mediumCoverUrl?.trim()?.ifBlank { null } ?: JSONObject.NULL)
        put("banner_url", bannerUrl?.trim()?.ifBlank { null } ?: JSONObject.NULL)
        put("score", averageScore ?: JSONObject.NULL)
        put("total_episodes", episodesCount ?: JSONObject.NULL)
        put("season_year", seasonYear ?: JSONObject.NULL)
        put("genres", JSONArray(genres))
        put("description", description.trim().ifBlank { null } ?: JSONObject.NULL)
        put("media_kind", mediaKind.wire)
        put("imdb_id", imdbId?.trim()?.ifBlank { null } ?: JSONObject.NULL)
        put("tmdb_id", tmdbId?.trim()?.ifBlank { null } ?: JSONObject.NULL)
    }

    companion object {
        fun fromJson(o: JSONObject): AnimeSearchResult {
            val gArr = o.optJSONArray("genres")
            val genres = mutableListOf<String>()
            if (gArr != null) {
                for (i in 0 until gArr.length()) {
                    if (gArr.isNull(i)) continue
                    val s = gArr.optString(i, "").trim()
                    if (s.isNotBlank()) genres.add(s)
                }
            }
            val alId = o.optCleanString("anilist_id").removePrefix("al:")
            val mId = o.optCleanString("miruro_id")
            val mal = o.optCleanString("mal_id")
            val rawId = o.optCleanString("anime_id").ifBlank { "$alId:$mId:$mal" }
            val resolvedAl = alId.ifBlank { extractAnilistId(rawId) }
            val parsedKind = MediaKind.fromWire(
                o.optCleanString("media_kind").ifBlank { null }
            ).let { k ->
                if (k != MediaKind.Anime) k
                else if (resolvedAl.startsWith("mv_")) MediaKind.Movie
                else if (resolvedAl.startsWith("tv_")) MediaKind.Series
                else MediaKind.Anime
            }
            val parsedScore = o.optNullableInt("score", "average_score")
            val parsedEpisodes = o.optNullableInt("total_episodes", "episodes_count")
            return AnimeSearchResult(
                animeId = rawId,
                anilistId = resolvedAl,
                miruroId = mId.ifBlank { extractMiruroShowId(rawId) },
                malId = mal.ifBlank { extractMalId(rawId) },
                title = o.optCleanString("title"),
                englishTitle = o.optCleanString("english_title"),
                romajiTitle = o.optCleanString("romaji_title"),
                format = o.optCleanString("format"),
                coverUrl = o.optCleanString("cover_url").ifBlank { null },
                mediumCoverUrl = o.optCleanString("medium_cover_url").ifBlank { null },
                bannerUrl = o.optCleanString("banner_url").ifBlank { null },
                averageScore = parsedScore,
                episodesCount = parsedEpisodes,
                seasonYear = o.optNullableInt("season_year"),
                genres = genres,
                description = o.optCleanString("description"),
                mediaKind = parsedKind,
                imdbId = o.optCleanString("imdb_id").ifBlank { null },
                tmdbId = o.optCleanString("tmdb_id").ifBlank { null }
            )
        }
    }
}

sealed class RawSubtitleRef {
    data object None : RawSubtitleRef()
    data class NativeArabic(val url: String) : RawSubtitleRef()
    data class AutoTranslateEnglish(val url: String) : RawSubtitleRef()
}

sealed class ResolvedSubtitle {
    data object None : ResolvedSubtitle()
    data class RemoteNativeArabic(val url: String) : ResolvedSubtitle()
    data class LocalExternalArabic(val path: String, val provider: String = "External", val syncNote: String = "") : ResolvedSubtitle()
    data class LocalAutoTranslatedArabic(val path: String) : ResolvedSubtitle()
}

data class StreamCandidate(
    val quality: String,
    val server: String,
    val videoUrl: String,
    val audioUrl: String = "",
    val referer: String = "",
    val origin: String = "",
    val isHls: Boolean = false,
    val subtitle: RawSubtitleRef = RawSubtitleRef.None,
    val skipTimes: String = "",
    val userAgent: String = "",
    val cookie: String = ""
) {
    fun qualityRank(): Int {
        val m = Regex("""(\d+)p""", RegexOption.IGNORE_CASE).find(quality)
        return m?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }
}

private val VALID_POS_REGEX = Regex("""^\d{1,3}:\d{2}(:\d{2})?$""")

/**
 * Returns a clean MM:SS or H:MM:SS timestamp for resume metadata, stripping malformed
 * placeholders such as `--:-5-` and falling back to [posSecs] when valid.
 */
fun sanitizeResumePosStr(raw: String, posSecs: Double): String? {
    val trimmed = raw.trim()
    if (trimmed.isNotEmpty() && VALID_POS_REGEX.matches(trimmed)) {
        return trimmed
    }
    if (posSecs.isFinite() && posSecs > 0.0) {
        return formatTimeMmSs(posSecs)
    }
    return null
}

data class ResumeInfo(
    val posSecs: Double,
    val durationSecs: Double,
    val savedAt: Long,
    val posStr: String
) {
    fun cleanPosStr(): String? = sanitizeResumePosStr(posStr, posSecs)

    fun fraction(): Float =
        if (durationSecs > 0.0 && posSecs.isFinite()) (posSecs.coerceAtLeast(0.0) / durationSecs).toFloat().coerceIn(0f, 1f) else 0f

    fun remainingMinutes(): Int =
        if (durationSecs.isFinite() && durationSecs > 0.0) {
            val safePos = if (posSecs.isFinite() && posSecs > 0.0) posSecs else 0.0
            if (durationSecs > safePos) ((durationSecs - safePos) / 60.0).toInt().coerceAtLeast(1) else 0
        } else 0
}

data class WatchHistoryEntry(
    val epNo: String,
    val anilistId: String,
    val title: String,
    val timestamp: Long,
    val resume: ResumeInfo? = null
)

data class HiddenCwEntry(
    val epNo: String,
    val historyTimestamp: Long,
    val hiddenAt: Long = 0L
) {
    fun effectiveHiddenAt(): Long = maxOf(hiddenAt, historyTimestamp)

    fun toJson(): JSONObject = JSONObject().apply {
        put("ep_no", epNo)
        put("history_timestamp", historyTimestamp)
        put("hidden_at", effectiveHiddenAt())
    }

    companion object {
        fun fromJson(o: JSONObject): HiddenCwEntry {
            val histTs = o.optLong("history_timestamp", 0L)
            val hidAt = o.optLong("hidden_at", 0L)
            return HiddenCwEntry(
                epNo = o.optString("ep_no", ""),
                historyTimestamp = histTs,
                hiddenAt = hidAt
            )
        }
    }
}

val DEFAULT_STATUS_LIST_IDS = setOf("watching", "completed", "plan_to_watch")
val DEFAULT_COLLECTION_IDS = setOf("favorites", "best_animation", "peak_action")

data class StatusList(
    val id: String,
    val name: String,
    val isDefault: Boolean = false,
    val items: List<String> = emptyList(),
    val updatedAt: Long = 0L,
    val itemUpdatedAt: Map<String, Long> = emptyMap(),
    val visibleToFriends: Boolean = true,
    val privacyUpdatedAt: Long = 0L
) {
    fun isDroppedList(): Boolean {
        val idL = id.trim().lowercase()
        val nameL = name.trim().lowercase()
        return idL == "dropped" || idL.contains("dropped") ||
            nameL.contains("dropped") || nameL.contains("متروك") || nameL.contains("محذوف")
    }

    fun isPlanToWatchList(): Boolean {
        val idNorm = id.trim().lowercase()
        val nameNorm = name.trim().lowercase()
        return idNorm in setOf(
            "plan_to_watch",
            "planning",
            "ptw",
            "planned",
            "plan-to-watch",
            "plantowatch",
            "want_to_watch",
            "want-to-watch",
            "wanttowatch"
        ) || nameNorm in setOf(
            "plan to watch",
            "planning",
            "ptw",
            "planned",
            "أنوي مشاهدته",
            "أنوي مشاهدتها",
            "سأشاهدها",
            "سأشاهده",
            "أريد مشاهدته",
            "للمشاهدة لاحقاً",
            "قائمة الانتظار"
        ) || nameNorm.contains("plan to watch") ||
            nameNorm.contains("أنوي مشاهد") ||
            nameNorm.contains("سأشاهد")
    }

    fun isWatchingList(): Boolean {
        val idNorm = id.trim().lowercase()
        val nameNorm = name.trim().lowercase()
        return idNorm == "watching" ||
            nameNorm == "watching" ||
            nameNorm.contains("أشاهدها") ||
            nameNorm.contains("أشاهده") ||
            nameNorm.contains("قيد المشاهدة")
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("is_default", isDefault)
        put("items", JSONArray(items))
        put("updated_at", updatedAt)
        put("item_updated_at", JSONObject().apply { itemUpdatedAt.toSortedMap().forEach { (k, v) -> put(k, v) } })
        put("visible_to_friends", visibleToFriends)
        put("privacy_updated_at", privacyUpdatedAt)
    }

    companion object {
        fun fromJson(o: JSONObject): StatusList {
            val itemsSet = linkedSetOf<String>()
            o.optJSONArray("items")?.let { arr ->
                for (i in 0 until arr.length()) {
                    if (arr.isNull(i)) continue
                    val s = arr.optString(i, "").trim()
                    if (s.isNotBlank()) itemsSet.add(s)
                }
            }
            val iua = mutableMapOf<String, Long>()
            o.optJSONObject("item_updated_at")?.let { obj ->
                obj.keys().forEach { k -> iua[k] = obj.optLong(k, 0L) }
            }
            val id = o.optCleanString("id")
            return StatusList(
                id = id,
                name = o.optCleanString("name").ifBlank { id },
                isDefault = o.optBoolean("is_default", id in DEFAULT_STATUS_LIST_IDS),
                items = itemsSet.toList(),
                updatedAt = o.optLong("updated_at", 0L),
                itemUpdatedAt = iua,
                visibleToFriends = o.optBoolean("visible_to_friends", true),
                privacyUpdatedAt = o.optLong("privacy_updated_at", 0L)
            )
        }
    }
}

data class AnimeCollection(
    val id: String,
    val name: String,
    val items: List<String> = emptyList(),
    val updatedAt: Long = 0L,
    val itemUpdatedAt: Map<String, Long> = emptyMap(),
    val visibleToFriends: Boolean = true,
    val privacyUpdatedAt: Long = 0L
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("items", JSONArray(items))
        put("updated_at", updatedAt)
        put("item_updated_at", JSONObject().apply { itemUpdatedAt.toSortedMap().forEach { (k, v) -> put(k, v) } })
        put("visible_to_friends", visibleToFriends)
        put("privacy_updated_at", privacyUpdatedAt)
    }

    companion object {
        fun fromJson(o: JSONObject): AnimeCollection {
            val itemsSet = linkedSetOf<String>()
            o.optJSONArray("items")?.let { arr ->
                for (i in 0 until arr.length()) {
                    if (arr.isNull(i)) continue
                    val s = arr.optString(i, "").trim()
                    if (s.isNotBlank()) itemsSet.add(s)
                }
            }
            val iua = mutableMapOf<String, Long>()
            o.optJSONObject("item_updated_at")?.let { obj ->
                obj.keys().forEach { k -> iua[k] = obj.optLong(k, 0L) }
            }
            val id = o.optCleanString("id")
            return AnimeCollection(
                id = id,
                name = o.optCleanString("name").ifBlank { id },
                items = itemsSet.toList(),
                updatedAt = o.optLong("updated_at", 0L),
                itemUpdatedAt = iua,
                visibleToFriends = o.optBoolean("visible_to_friends", true),
                privacyUpdatedAt = o.optLong("privacy_updated_at", 0L)
            )
        }
    }
}

data class LibraryState(
    val version: Int = 1,
    val statusLists: List<StatusList> = defaultStatusLists(),
    val collections: List<AnimeCollection> = defaultCollections(),
    val catalog: Map<String, AnimeSearchResult> = emptyMap(),
    val statusTombstones: Map<String, Long> = emptyMap(),
    val deletedListIds: Map<String, Long> = emptyMap(),
    val collectionRemovals: Map<String, Map<String, Long>> = emptyMap(),
    val deletedCollectionIds: Map<String, Long> = emptyMap(),
    val profileLocked: Boolean = false,
    val profileLockedUpdatedAt: Long = 0L
) {
    fun ensureDefaults(): LibraryState {
        val existingSl = statusLists.associateBy { it.id }.toMutableMap()
        for (def in defaultStatusLists()) {
            if (!existingSl.containsKey(def.id)) existingSl[def.id] = def
        }
        val orderedSl = buildList {
            for (def in defaultStatusLists()) existingSl.remove(def.id)?.let { add(it.copy(isDefault = true)) }
            addAll(existingSl.values)
        }
        val existingCols = collections.associateBy { it.id }.toMutableMap()
        if (collections.isEmpty() && deletedCollectionIds.isEmpty()) {
            for (def in defaultCollections()) existingCols[def.id] = def
        }
        return copy(statusLists = orderedSl, collections = existingCols.values.toList())
    }

    fun statusListFor(anilistId: String): StatusList? =
        statusLists.firstOrNull { anilistId in it.items }

    fun collectionsFor(anilistId: String): List<AnimeCollection> =
        collections.filter { anilistId in it.items }

    fun droppedAnimeIds(): Set<String> =
        statusLists
            .filter { it.isDroppedList() }
            .flatMap { it.items }
            .map { it.trim().removePrefix("al:").substringBefore("::").trim() }
            .filter { it.isNotBlank() }
            .toSet()

    fun planToWatchAnimeIds(): Set<String> =
        statusLists
            .filter { it.isPlanToWatchList() }
            .flatMap { it.items }
            .map { it.trim().removePrefix("al:").substringBefore("::").trim() }
            .filter { it.isNotBlank() }
            .toSet()

    /**
     * Personal Latest Episodes seed IDs:
     * includes ONLY actively watched titles (`Watching` status list + active Continue Watching),
     * strictly excluding `Plan to Watch`, `Dropped`, `Completed`, and Movies/Series (`mv_`/`tv_`).
     */
    fun trackedLatestSeedIds(activeContinueWatchingIds: Collection<String> = emptyList()): List<String> {
        val dropped = droppedAnimeIds()
        val ptw = planToWatchAnimeIds()
        val completed = statusLists
            .filter { it.id.trim().equals("completed", ignoreCase = true) }
            .flatMap { it.items }
            .map { it.trim().removePrefix("al:").substringBefore("::").trim() }
            .filter { it.isNotBlank() }
            .toSet()
        val excluded = dropped + ptw + completed
        val seen = linkedSetOf<String>()
        for (sl in statusLists) {
            if (!sl.isWatchingList()) continue
            for (raw in sl.items) {
                val clean = raw.trim().removePrefix("al:").substringBefore("::").trim()
                if (clean.isNotBlank() && !clean.startsWith("mv_") && !clean.startsWith("tv_") && clean !in excluded) {
                    seen.add(clean)
                }
            }
        }
        for (raw in activeContinueWatchingIds) {
            val clean = raw.trim().removePrefix("al:").substringBefore("::").trim()
            if (clean.isNotBlank() && !clean.startsWith("mv_") && !clean.startsWith("tv_") && clean !in excluded) {
                seen.add(clean)
            }
        }
        return seen.toList()
    }

    fun toJsonString(): String {
        val o = JSONObject()
        o.put("version", version)
        o.put("status_lists", JSONArray().apply { statusLists.forEach { put(it.toJson()) } })
        o.put("collections", JSONArray().apply { collections.forEach { put(it.toJson()) } })
        o.put("catalog", JSONObject().apply { catalog.toSortedMap().forEach { (k, v) -> put(k, v.toJson()) } })
        o.put("status_tombstones", JSONObject().apply { statusTombstones.toSortedMap().forEach { (k, v) -> put(k, v) } })
        o.put("deleted_list_ids", JSONObject().apply { deletedListIds.toSortedMap().forEach { (k, v) -> put(k, v) } })
        o.put("collection_removals", JSONObject().apply {
            collectionRemovals.toSortedMap().forEach { (cid, map) ->
                put(cid, JSONObject().apply { map.toSortedMap().forEach { (k, v) -> put(k, v) } })
            }
        })
        o.put("deleted_collection_ids", JSONObject().apply { deletedCollectionIds.toSortedMap().forEach { (k, v) -> put(k, v) } })
        o.put("profile_locked", profileLocked)
        o.put("profile_locked_updated_at", profileLockedUpdatedAt)
        o.put("privacy", JSONObject().apply { put("profileLocked", profileLocked) })
        return o.toString(2)
    }

    companion object {
        fun defaultStatusLists(): List<StatusList> = listOf(
            StatusList("watching", "Watching", isDefault = true),
            StatusList("completed", "Completed", isDefault = true),
            StatusList("plan_to_watch", "Plan to Watch", isDefault = true)
        )

        fun defaultCollections(): List<AnimeCollection> = listOf(
            AnimeCollection("favorites", "Favorites"),
            AnimeCollection("best_animation", "Best Animation"),
            AnimeCollection("peak_action", "Peak Action")
        )

        fun fromJsonString(raw: String?, ensureDefaults: Boolean = true): LibraryState {
            if (raw.isNullOrBlank()) return if (ensureDefaults) LibraryState() else LibraryState(statusLists = emptyList(), collections = emptyList())
            return try {
                val o = JSONObject(raw)
                val sls = mutableListOf<StatusList>()
                val seenListIds = mutableSetOf<String>()
                o.optJSONArray("status_lists")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val parsed = runCatching { StatusList.fromJson(obj) }.getOrNull() ?: continue
                        if (parsed.id.isNotBlank() && seenListIds.add(parsed.id)) {
                            sls.add(parsed)
                        }
                    }
                }
                val cols = mutableListOf<AnimeCollection>()
                val seenColIds = mutableSetOf<String>()
                o.optJSONArray("collections")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val parsed = runCatching { AnimeCollection.fromJson(obj) }.getOrNull() ?: continue
                        if (parsed.id.isNotBlank() && seenColIds.add(parsed.id)) {
                            cols.add(parsed)
                        }
                    }
                }
                val cat = mutableMapOf<String, AnimeSearchResult>()
                o.optJSONObject("catalog")?.let { obj ->
                    obj.keys().forEach { k ->
                        val entryObj = obj.optJSONObject(k) ?: return@forEach
                        runCatching { AnimeSearchResult.fromJson(entryObj) }.getOrNull()?.let { parsed ->
                            cat[k] = parsed
                        }
                    }
                }
                val st = mutableMapOf<String, Long>()
                o.optJSONObject("status_tombstones")?.let { obj ->
                    obj.keys().forEach { k -> st[k] = obj.optLong(k, 0L) }
                }
                val dl = mutableMapOf<String, Long>()
                o.optJSONObject("deleted_list_ids")?.let { obj ->
                    obj.keys().forEach { k -> dl[k] = obj.optLong(k, 0L) }
                }
                val cr = mutableMapOf<String, Map<String, Long>>()
                o.optJSONObject("collection_removals")?.let { obj ->
                    obj.keys().forEach { cid ->
                        val inner = mutableMapOf<String, Long>()
                        obj.optJSONObject(cid)?.let { m -> m.keys().forEach { k -> inner[k] = m.optLong(k, 0L) } }
                        cr[cid] = inner
                    }
                }
                val dc = mutableMapOf<String, Long>()
                o.optJSONObject("deleted_collection_ids")?.let { obj ->
                    obj.keys().forEach { k -> dc[k] = obj.optLong(k, 0L) }
                }
                val privLocked = if (o.has("profile_locked")) {
                    o.optBoolean("profile_locked", false)
                } else {
                    o.optJSONObject("privacy")?.optBoolean("profileLocked", false) ?: false
                }
                val privLockedUpdatedAt = o.optLong("profile_locked_updated_at", 0L)
                val parsed = LibraryState(
                    version = o.optInt("version", 1),
                    statusLists = sls,
                    collections = cols,
                    catalog = cat,
                    statusTombstones = st,
                    deletedListIds = dl,
                    collectionRemovals = cr,
                    deletedCollectionIds = dc,
                    profileLocked = privLocked,
                    profileLockedUpdatedAt = privLockedUpdatedAt
                )
                if (ensureDefaults) parsed.ensureDefaults() else parsed
            } catch (_: Exception) {
                if (ensureDefaults) LibraryState() else LibraryState(statusLists = emptyList(), collections = emptyList())
            }
        }
    }
}

data class FranchiseEntry(
    val anilistId: String,
    val title: String,
    val englishTitle: String = "",
    val romajiTitle: String = "",
    val format: String = "",
    val seasonYear: Int? = null,
    val startMonth: Int = 99,
    val startDay: Int = 99,
    val episodesCount: Int? = null,
    val coverUrl: String? = null,
    val averageScore: Int? = null,
    val relationType: String = "",
    val malId: String = "",
    val mediaKind: MediaKind = MediaKind.Anime,
    val imdbId: String? = null,
    val tmdbId: String? = null
) {
    fun isMovieDisplay(): Boolean =
        mediaKind == MediaKind.Movie ||
            (format.equals("MOVIE", ignoreCase = true) && (episodesCount ?: 1) <= 1)
}

data class FranchiseEdge(
    val fromId: String,
    val toId: String,
    val relationType: String
)

data class FranchiseGraph(
    val entries: List<FranchiseEntry> = emptyList(),
    val edges: List<FranchiseEdge> = emptyList()
)

enum class WatchOrderMode {
    WATCH_ORDER,
    RELEASE_ORDER
}

data class WatchOrderNode(
    val entry: FranchiseEntry,
    val orderNumber: Int = 0,
    val relationTag: String = ""
)

data class WatchOrderResult(
    val mainStory: List<WatchOrderNode> = emptyList(),
    val sideStories: List<WatchOrderNode> = emptyList(),
    val releaseOrder: List<FranchiseEntry> = emptyList()
)

object WatchOrderBuilder {
    private val RECAP_REGEX = Regex(
        """\b(recaps?|summar(y|ies)|digest|compilation|soushuuhen|soshuhen|omnibus)\b""",
        RegexOption.IGNORE_CASE
    )

    private fun formatRank(fmt: String): Int = when (fmt.uppercase()) {
        "TV" -> 0
        "TV_SHORT" -> 1
        "MOVIE" -> 2
        "OVA" -> 3
        "ONA" -> 4
        "SPECIAL" -> 5
        else -> 6
    }

    private fun chronoKey(e: FranchiseEntry): List<Comparable<*>> = listOf(
        if (e.seasonYear == null) 1 else 0,
        e.seasonYear ?: Int.MAX_VALUE,
        e.startMonth.takeIf { it in 1..12 } ?: 99,
        e.startDay.takeIf { it in 1..31 } ?: 99,
        formatRank(e.format),
        e.anilistId.toIntOrNull() ?: Int.MAX_VALUE
    )

    private val chronoComparator = Comparator<FranchiseEntry> { a, b ->
        val ka = chronoKey(a)
        val kb = chronoKey(b)
        for (i in ka.indices) {
            @Suppress("UNCHECKED_CAST")
            val c = (ka[i] as Comparable<Any>).compareTo(kb[i])
            if (c != 0) return@Comparator c
        }
        a.anilistId.compareTo(b.anilistId)
    }

    fun isHeuristicSide(entry: FranchiseEntry): Boolean {
        val fmt = entry.format.trim().uppercase()
        if (fmt in setOf("OVA", "ONA", "SPECIAL", "TV_SPECIAL", "MUSIC", "RECAP")) return true
        val rel = entry.relationType.trim().uppercase().replace(' ', '_').replace('-', '_')
        if (rel in setOf("SUMMARY", "SIDE_STORY", "SPIN_OFF", "ALTERNATIVE", "OTHER", "COMPILATION", "RECAP")) return true
        return RECAP_REGEX.containsMatchIn("${entry.title} ${entry.englishTitle} ${entry.romajiTitle}")
    }

    private fun isRecapOrAltRelation(rel: String): Boolean {
        val up = rel.trim().uppercase()
        return up in setOf("SUMMARY", "ALTERNATIVE", "COMPILATION", "RECAP")
    }

    fun build(graph: FranchiseGraph, currentId: String): WatchOrderResult {
        val uniqueEntries = LinkedHashMap<String, FranchiseEntry>()
        for (e in graph.entries) {
            uniqueEntries.putIfAbsent(e.anilistId, e)
        }
        if (uniqueEntries.isEmpty()) return WatchOrderResult()

        val releaseOrder = uniqueEntries.values.sortedWith(chronoComparator)
        val validIds = uniqueEntries.keys

        // Directed narrative adjacency: u precedes v (u -> v)
        val seqOut = HashMap<String, MutableSet<String>>()
        val seqUndirected = HashMap<String, MutableSet<String>>()
        val parentsOf = HashMap<String, MutableList<String>>()
        val incomingSideRel = HashMap<String, String>()

        for (edge in graph.edges) {
            if (edge.fromId !in validIds || edge.toId !in validIds || edge.fromId == edge.toId) continue
            val rel = edge.relationType.trim().uppercase()
            when (rel) {
                "SEQUEL" -> {
                    seqOut.getOrPut(edge.fromId) { linkedSetOf() }.add(edge.toId)
                    seqUndirected.getOrPut(edge.fromId) { linkedSetOf() }.add(edge.toId)
                    seqUndirected.getOrPut(edge.toId) { linkedSetOf() }.add(edge.fromId)
                }
                "PREQUEL" -> {
                    seqOut.getOrPut(edge.toId) { linkedSetOf() }.add(edge.fromId)
                    seqUndirected.getOrPut(edge.fromId) { linkedSetOf() }.add(edge.toId)
                    seqUndirected.getOrPut(edge.toId) { linkedSetOf() }.add(edge.fromId)
                }
                "PARENT" -> {
                    parentsOf.getOrPut(edge.fromId) { mutableListOf() }.add(edge.toId)
                }
                "SIDE_STORY", "SPIN_OFF", "SUMMARY", "ALTERNATIVE", "COMPILATION" -> {
                    incomingSideRel.putIfAbsent(edge.toId, rel)
                }
            }
        }

        val mainIdSet = linkedSetOf<String>()
        if (seqUndirected.isNotEmpty() && currentId in validIds) {
            var anchor = currentId
            // If current is a side story/spin-off pointing to a PARENT outside the main edge set, walk up to parent
            var hops = 0
            while (anchor !in seqUndirected && hops < 5) {
                val p = parentsOf[anchor]?.firstOrNull() ?: break
                anchor = p
                hops++
            }
            val queue = ArrayDeque<String>()
            queue.add(anchor)
            mainIdSet.add(anchor)
            while (queue.isNotEmpty()) {
                val u = queue.removeFirst()
                for (v in seqUndirected[u].orEmpty()) {
                    val ve = uniqueEntries[v] ?: continue
                    val relUp = ve.relationType.trim().uppercase()
                    val fmtUp = ve.format.trim().uppercase().replace('-', '_')
                    val isSideFmt = fmtUp in setOf("OVA", "ONA", "SPECIAL", "TV_SPECIAL", "MUSIC", "RECAP")
                    val recapMatch = RECAP_REGEX.containsMatchIn("${ve.title} ${ve.englishTitle} ${ve.romajiTitle}")
                    if (!isRecapOrAltRelation(relUp) && !isSideFmt && !recapMatch && mainIdSet.add(v)) {
                        queue.add(v)
                    }
                }
            }
        }

        val mainOrderedIds: List<String> = if (mainIdSet.size > 1) {
            val inDegree = HashMap<String, Int>()
            for (id in mainIdSet) inDegree[id] = 0
            for (u in mainIdSet) {
                for (v in seqOut[u].orEmpty()) {
                    if (v in mainIdSet) {
                        inDegree[v] = (inDegree[v] ?: 0) + 1
                    }
                }
            }
            val ready = mainIdSet.filter { (inDegree[it] ?: 0) == 0 }.toMutableList()
            val result = mutableListOf<String>()
            val done = hashSetOf<String>()
            while (ready.isNotEmpty()) {
                ready.sortWith { a, b -> chronoComparator.compare(uniqueEntries[a]!!, uniqueEntries[b]!!) }
                val u = ready.removeAt(0)
                if (!done.add(u)) continue
                result.add(u)
                for (v in seqOut[u].orEmpty()) {
                    if (v in mainIdSet && v !in done) {
                        val nextDeg = (inDegree[v] ?: 1) - 1
                        inDegree[v] = nextDeg
                        if (nextDeg == 0) ready.add(v)
                    }
                }
            }
            if (result.size < mainIdSet.size) {
                val remaining = mainIdSet.filter { it !in done }
                    .sortedWith { a, b -> chronoComparator.compare(uniqueEntries[a]!!, uniqueEntries[b]!!) }
                result.addAll(remaining)
            }
            result
        } else {
            // Heuristic fallback if graph edges aren't present
            val mains = releaseOrder.filterNot { isHeuristicSide(it) }
            if (mains.isNotEmpty()) mains.map { it.anilistId } else releaseOrder.map { it.anilistId }
        }

        val mainLookup = mainOrderedIds.toHashSet()
        val mainStory = mainOrderedIds.mapIndexedNotNull { idx, id ->
            uniqueEntries[id]?.let { WatchOrderNode(entry = it, orderNumber = idx + 1, relationTag = "") }
        }
        val sideStories = releaseOrder
            .filter { it.anilistId !in mainLookup }
            .map { e ->
                val rel = incomingSideRel[e.anilistId]
                    ?.takeIf { it.isNotBlank() }
                    ?: e.relationType.ifBlank { e.format }
                WatchOrderNode(entry = e, orderNumber = 0, relationTag = rel)
            }
        return WatchOrderResult(
            mainStory = mainStory,
            sideStories = sideStories,
            releaseOrder = releaseOrder
        )
    }
}

data class DiscoveryFeed(
    val latest: List<AnimeSearchResult> = emptyList(),
    val trending: List<AnimeSearchResult> = emptyList(),
    val topRated: List<AnimeSearchResult> = emptyList()
)

data class LatestEpisodeAlert(
    val anilistId: String,
    val anime: AnimeSearchResult,
    val latestEp: String,
    val totalEpisodes: Int,
    val watchedEp: String?,
    val hasNew: Boolean,
    val airedAtUnix: Long
)

data class ScheduleEntry(
    val title: String,
    val romaji: String = "",
    val status: String = "",
    val route: String = "",
    val nextSubEp: String = "",
    val nextSubTime: String = "",
    val nextDubEp: String = "",
    val nextDubTime: String = ""
)

data class SkipSegment(
    val kind: String, // "op", "ed", "recap"
    val startSecs: Double,
    val endSecs: Double
)

data class TimedCue(
    val startMs: Long,
    val endMs: Long,
    val text: String
)

enum class DownloadStatus {
    Queued,
    Downloading,
    Muxing,
    Paused,
    Completed,
    Failed
}

data class DownloadJob(
    val id: Long,
    val animeId: String,
    val anilistId: String,
    val malId: String,
    val title: String,
    val format: String,
    val episode: String,
    val quality: String,
    val mode: WatchMode,
    val status: DownloadStatus = DownloadStatus.Queued,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Double = 0.0,
    val completedSegments: Int = 0,
    val totalSegments: Int = 0,
    val error: String? = null,
    val candidate: StreamCandidate? = null
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
}

data class EpisodeSidecarMeta(
    val animeId: String,
    val anilistId: String,
    val malId: String,
    val title: String,
    val seasonName: String,
    val episode: String,
    val skipTimes: String = "",
    val durationSecs: Double = 0.0,
    val hasEmbeddedSubtitle: Boolean = false,
    val progressPercent: Float = 0f,
    val lastOpenedAt: Long = 0L,
    val reached90At: Long? = null,
    val pinned: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("anime_id", animeId)
        put("anilist_id", anilistId)
        put("mal_id", malId)
        put("title", title)
        put("season_name", seasonName)
        put("episode", episode)
        put("skip_times", skipTimes)
        put("duration_secs", durationSecs)
        put("has_embedded_subtitle", hasEmbeddedSubtitle)
        put("progress_percent", progressPercent.toDouble())
        put("last_opened_at", lastOpenedAt)
        put("reached_90_at", reached90At ?: JSONObject.NULL)
        put("pinned", pinned)
    }

    companion object {
        fun fromJson(o: JSONObject): EpisodeSidecarMeta = EpisodeSidecarMeta(
            animeId = o.optString("anime_id", ""),
            anilistId = o.optString("anilist_id", ""),
            malId = o.optString("mal_id", ""),
            title = o.optString("title", ""),
            seasonName = o.optString("season_name", "Season 1"),
            episode = o.optString("episode", "1"),
            skipTimes = o.optString("skip_times", ""),
            durationSecs = o.optDouble("duration_secs", 0.0),
            hasEmbeddedSubtitle = o.optBoolean("has_embedded_subtitle", false),
            progressPercent = o.optDouble("progress_percent", 0.0).toFloat().coerceIn(0f, 1f),
            lastOpenedAt = o.optLong("last_opened_at", 0L),
            reached90At = if (o.isNull("reached_90_at")) null else o.optLong("reached_90_at", 0L).takeIf { it > 0L },
            pinned = o.optBoolean("pinned", false)
        )
    }
}

data class SavedDownload(
    val id: String,
    val animeId: String,
    val anilistId: String,
    val malId: String,
    val title: String,
    val seasonName: String,
    val episode: String,
    val videoPath: String,
    val audioPath: String? = null,
    val subtitlePath: String? = null,
    val sidecarPath: String? = null,
    val fileSizeBytes: Long = 0L,
    val skipTimes: String = "",
    val durationSecs: Double = 0.0,
    val coverUrl: String? = null,
    val hasEmbeddedSubtitle: Boolean = false,
    val progressPercent: Float = 0f,
    val lastOpenedAt: Long = 0L,
    val reached90At: Long? = null,
    val pinned: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("anime_id", animeId)
        put("anilist_id", anilistId)
        put("mal_id", malId)
        put("title", title)
        put("season_name", seasonName)
        put("episode", episode)
        put("video_path", videoPath)
        put("audio_path", audioPath ?: JSONObject.NULL)
        put("subtitle_path", subtitlePath ?: JSONObject.NULL)
        put("sidecar_path", sidecarPath ?: JSONObject.NULL)
        put("file_size_bytes", fileSizeBytes)
        put("skip_times", skipTimes)
        put("duration_secs", durationSecs)
        put("cover_url", coverUrl ?: JSONObject.NULL)
        put("has_embedded_subtitle", hasEmbeddedSubtitle)
        put("progress_percent", progressPercent.toDouble())
        put("last_opened_at", lastOpenedAt)
        put("reached_90_at", reached90At ?: JSONObject.NULL)
        put("pinned", pinned)
    }

    companion object {
        fun fromJson(o: JSONObject): SavedDownload = SavedDownload(
            id = o.optString("id", ""),
            animeId = o.optString("anime_id", ""),
            anilistId = o.optString("anilist_id", ""),
            malId = o.optString("mal_id", ""),
            title = o.optString("title", ""),
            seasonName = o.optString("season_name", "Season 1"),
            episode = o.optString("episode", "1"),
            videoPath = o.optString("video_path", ""),
            audioPath = if (o.isNull("audio_path")) null else o.optString("audio_path").ifBlank { null },
            subtitlePath = if (o.isNull("subtitle_path")) null else o.optString("subtitle_path").ifBlank { null },
            sidecarPath = if (o.isNull("sidecar_path")) null else o.optString("sidecar_path").ifBlank { null },
            fileSizeBytes = o.optLong("file_size_bytes", 0L),
            skipTimes = o.optString("skip_times", ""),
            durationSecs = o.optDouble("duration_secs", 0.0),
            coverUrl = if (o.isNull("cover_url")) null else o.optString("cover_url").ifBlank { null },
            hasEmbeddedSubtitle = o.optBoolean("has_embedded_subtitle", false),
            progressPercent = o.optDouble("progress_percent", 0.0).toFloat().coerceIn(0f, 1f),
            lastOpenedAt = o.optLong("last_opened_at", 0L),
            reached90At = if (o.isNull("reached_90_at")) null else o.optLong("reached_90_at", 0L).takeIf { it > 0L },
            pinned = o.optBoolean("pinned", false)
        )
    }
}

enum class PlaybackSyncReason {
    LOCAL_ONLY,
    PERIODIC,
    PAUSE,
    LEAVE_OR_BG,
    SEEK_SETTLED,
    COMPLETED
}

data class PlaybackSession(
    val anime: AnimeSearchResult,
    val episode: String,
    val allEpisodes: List<String>,
    val mode: WatchMode,
    val candidates: List<StreamCandidate>,
    val selectedIndex: Int = 0,
    val resolvedSubtitle: ResolvedSubtitle = ResolvedSubtitle.None,
    val subtitleCues: List<TimedCue> = emptyList(),
    val subtitleLoading: Boolean = false,
    val subOptions: List<ArabicSubOption> = emptyList(),
    val subOptionsLoading: Boolean = false,
    val skipSegments: List<SkipSegment> = emptyList(),
    val isOffline: Boolean = false,
    /** Episode tokens that exist as local downloads (shown with a badge in the in-player episode list). */
    val downloadedEpisodes: Set<String> = emptySet(),
    /** Filler / Recap classification keyed by integer episode number when available. */
    val fillerKinds: Map<Int, EpisodeFillerKind> = emptyMap(),
    val hideFiller: Boolean = false,
    /** Bumped to request a clean pause of the running player (e.g. offline fallback failed). */
    val pauseNonce: Int = 0,
    val initialSeekMs: Long = 0L,
    val initialPlayWhenReady: Boolean = true,
    val subDelayMs: Long = 0L,
    val captionsVisible: Boolean = true,
    val playbackSpeed: Float = 1.0f,
    val debugReport: String = ""
) {
    val activeCandidate: StreamCandidate?
        get() = candidates.getOrNull(selectedIndex) ?: candidates.firstOrNull()
}

fun extractAnilistId(animeId: String): String =
    animeId.removePrefix("al:").substringBefore(':').trim()

fun extractMiruroShowId(animeId: String): String {
    val parts = animeId.split(':')
    return if (parts.size >= 2) parts[1].trim() else ""
}

fun extractMalId(animeId: String): String {
    val parts = animeId.split(':')
    return if (parts.size >= 3) parts.last().trim() else ""
}

fun formatTimeMmSs(secs: Double): String {
    val total = secs.toLong().coerceAtLeast(0L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) "%.2f GB".format(mb / 1024.0) else "%.1f MB".format(mb)
}

fun nowUnix(): Long = System.currentTimeMillis() / 1000L
