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
    Users,
    Settings,
    NowPlaying
}

data class FriendUser(
    val id: String,
    val name: String,
    val avatar: String? = null
) {
    companion object {
        fun fromJson(o: JSONObject): FriendUser = FriendUser(
            id = o.optString("id", ""),
            name = o.optString("name", o.optString("id", "")),
            avatar = if (o.isNull("avatar")) null else o.optString("avatar").ifBlank { null }
        )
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

data class FriendLibraryPayload(
    val friend: FriendUser,
    val updatedAt: Long = 0L,
    val library: LibraryState = LibraryState(collections = emptyList())
) {
    companion object {
        fun fromJson(o: JSONObject): FriendLibraryPayload {
            val friendObj = o.optJSONObject("friend")
            val friend = if (friendObj != null) FriendUser.fromJson(friendObj) else FriendUser("", "")
            val libObj = o.optJSONObject("library")
            val lib = if (libObj != null) {
                LibraryState.fromJsonString(libObj.toString(), ensureDefaults = false)
            } else {
                LibraryState(statusLists = emptyList(), collections = emptyList())
            }
            return FriendLibraryPayload(
                friend = friend,
                updatedAt = o.optLong("updated_at", 0L),
                library = lib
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
        fun fromWire(v: String?): MediaKind = when {
            v.equals("Movie", ignoreCase = true) -> Movie
            v.equals("Series", ignoreCase = true) -> Series
            else -> Anime
        }
    }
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
    val notifySocial: Boolean = true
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
            notifySocial = o.optBoolean("notify_social", true)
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
    val historyTombstones: Map<String, Long> = emptyMap()
) {
    fun hasAnyData(): Boolean {
        if (!aniHsts.isNullOrBlank()) return true
        if (resumeFiles.isNotEmpty() || resumeTombstones.isNotEmpty() || deletedContinueWatching.isNotEmpty() || historyTombstones.isNotEmpty()) return true
        if (!cwHiddenJson.isNullOrBlank() && cwHiddenJson.trim() != "{}") return true
        if (!libraryJson.isNullOrBlank()) {
            val lib = LibraryState.fromJsonString(libraryJson)
            if (lib.catalog.isNotEmpty() ||
                lib.statusLists.any { it.items.isNotEmpty() || !it.isDefault || !it.visibleToFriends || it.privacyUpdatedAt > 0L } ||
                lib.collections.any { it.items.isNotEmpty() || it.id !in DEFAULT_COLLECTION_IDS || !it.visibleToFriends || it.privacyUpdatedAt > 0L } ||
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
                historyTombstones = ht
            )
        }
    }
}

data class ProfileSyncSnapshot(
    val rev: Long = 0L,
    val knownResumeFiles: Map<String, Long> = emptyMap(),
    val resumeTombstones: Map<String, Long> = emptyMap(),
    val deletedContinueWatching: Map<String, Long> = emptyMap(),
    val historyTombstones: Map<String, Long> = emptyMap()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("rev", rev)
        put("known_resume_files", JSONObject().apply { knownResumeFiles.forEach { (k, v) -> put(k, v) } })
        put("resume_tombstones", JSONObject().apply { resumeTombstones.forEach { (k, v) -> put(k, v) } })
        put("deleted_continue_watching", JSONObject().apply { deletedContinueWatching.forEach { (k, v) -> put(k, v) } })
        put("history_tombstones", JSONObject().apply { historyTombstones.forEach { (k, v) -> put(k, v) } })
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
            return ProfileSyncSnapshot(
                rev = o.optLong("rev", 0L),
                knownResumeFiles = kr,
                resumeTombstones = rt,
                deletedContinueWatching = dcw,
                historyTombstones = ht
            )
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
    val popularity: Int? = null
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
        popularity = popularity ?: other.popularity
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
                    val s = gArr.optString(i, "")
                    if (s.isNotBlank()) genres.add(s)
                }
            }
            val alId = o.optString("anilist_id", "").removePrefix("al:")
            val mId = o.optString("miruro_id", "")
            val mal = o.optString("mal_id", "")
            val rawId = o.optString("anime_id", "").ifBlank { "$alId:$mId:$mal" }
            val resolvedAl = alId.ifBlank { extractAnilistId(rawId) }
            val parsedKind = MediaKind.fromWire(
                if (o.isNull("media_kind")) null else o.optString("media_kind", "")
            ).let { k ->
                if (k != MediaKind.Anime) k
                else if (resolvedAl.startsWith("mv_")) MediaKind.Movie
                else if (resolvedAl.startsWith("tv_")) MediaKind.Series
                else MediaKind.Anime
            }
            val parsedScore = when {
                o.has("score") && !o.isNull("score") -> o.optInt("score")
                o.has("average_score") && !o.isNull("average_score") -> o.optInt("average_score")
                else -> null
            }
            val parsedEpisodes = when {
                o.has("total_episodes") && !o.isNull("total_episodes") -> o.optInt("total_episodes")
                o.has("episodes_count") && !o.isNull("episodes_count") -> o.optInt("episodes_count")
                else -> null
            }
            return AnimeSearchResult(
                animeId = rawId,
                anilistId = resolvedAl,
                miruroId = mId.ifBlank { extractMiruroShowId(rawId) },
                malId = mal.ifBlank { extractMalId(rawId) },
                title = o.optString("title", ""),
                englishTitle = if (o.isNull("english_title")) "" else o.optString("english_title", ""),
                romajiTitle = if (o.isNull("romaji_title")) "" else o.optString("romaji_title", ""),
                format = if (o.isNull("format")) "" else o.optString("format", ""),
                coverUrl = if (o.isNull("cover_url")) null else o.optString("cover_url").ifBlank { null },
                mediumCoverUrl = if (o.isNull("medium_cover_url")) null else o.optString("medium_cover_url").ifBlank { null },
                bannerUrl = if (o.isNull("banner_url")) null else o.optString("banner_url").ifBlank { null },
                averageScore = parsedScore,
                episodesCount = parsedEpisodes,
                seasonYear = if (o.isNull("season_year")) null else o.optInt("season_year"),
                genres = genres,
                description = if (o.isNull("description")) "" else o.optString("description", ""),
                mediaKind = parsedKind,
                imdbId = if (o.isNull("imdb_id")) null else o.optString("imdb_id").ifBlank { null },
                tmdbId = if (o.isNull("tmdb_id")) null else o.optString("tmdb_id").ifBlank { null }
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
    val skipTimes: String = ""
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
            val items = mutableListOf<String>()
            o.optJSONArray("items")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "")
                    if (s.isNotBlank()) items.add(s)
                }
            }
            val iua = mutableMapOf<String, Long>()
            o.optJSONObject("item_updated_at")?.let { obj ->
                obj.keys().forEach { k -> iua[k] = obj.optLong(k, 0L) }
            }
            val id = o.optString("id", "")
            return StatusList(
                id = id,
                name = o.optString("name", id),
                isDefault = o.optBoolean("is_default", id in DEFAULT_STATUS_LIST_IDS),
                items = items,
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
            val items = mutableListOf<String>()
            o.optJSONArray("items")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "")
                    if (s.isNotBlank()) items.add(s)
                }
            }
            val iua = mutableMapOf<String, Long>()
            o.optJSONObject("item_updated_at")?.let { obj ->
                obj.keys().forEach { k -> iua[k] = obj.optLong(k, 0L) }
            }
            val id = o.optString("id", "")
            return AnimeCollection(
                id = id,
                name = o.optString("name", id),
                items = items,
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
    val deletedCollectionIds: Map<String, Long> = emptyMap()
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
            .map { it.removePrefix("al:").trim() }
            .filter { it.isNotBlank() }
            .toSet()

    /**
     * Strict library seed IDs for Latest Episodes:
     * includes Watching, Completed, Plan to Watch, On Hold, and any other non-Dropped status list
     * plus all Collections; explicitly excludes Dropped lists and Movies/Series (`mv_`/`tv_`).
     */
    fun trackedLatestSeedIds(): List<String> {
        val dropped = droppedAnimeIds()
        val seen = linkedSetOf<String>()
        for (sl in statusLists) {
            if (sl.isDroppedList()) continue
            for (raw in sl.items) {
                val clean = raw.removePrefix("al:").trim()
                if (clean.isNotBlank() && !clean.startsWith("mv_") && !clean.startsWith("tv_") && clean !in dropped) {
                    seen.add(clean)
                }
            }
        }
        for (col in collections) {
            for (raw in col.items) {
                val clean = raw.removePrefix("al:").trim()
                if (clean.isNotBlank() && !clean.startsWith("mv_") && !clean.startsWith("tv_") && clean !in dropped) {
                    seen.add(clean)
                }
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
                o.optJSONArray("status_lists")?.let { arr ->
                    for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { sls.add(StatusList.fromJson(it)) }
                }
                val cols = mutableListOf<AnimeCollection>()
                o.optJSONArray("collections")?.let { arr ->
                    for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { cols.add(AnimeCollection.fromJson(it)) }
                }
                val cat = mutableMapOf<String, AnimeSearchResult>()
                o.optJSONObject("catalog")?.let { obj ->
                    obj.keys().forEach { k -> obj.optJSONObject(k)?.let { cat[k] = AnimeSearchResult.fromJson(it) } }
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
                val parsed = LibraryState(
                    version = o.optInt("version", 1),
                    statusLists = sls,
                    collections = cols,
                    catalog = cat,
                    statusTombstones = st,
                    deletedListIds = dl,
                    collectionRemovals = cr,
                    deletedCollectionIds = dc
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
    val relationType: String = ""
) {
    fun isMovieDisplay(): Boolean = format.equals("MOVIE", ignoreCase = true) && (episodesCount ?: 1) <= 1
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
    val hasEmbeddedSubtitle: Boolean = false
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
            hasEmbeddedSubtitle = o.optBoolean("has_embedded_subtitle", false)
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
    val hasEmbeddedSubtitle: Boolean = false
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
            hasEmbeddedSubtitle = o.optBoolean("has_embedded_subtitle", false)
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
