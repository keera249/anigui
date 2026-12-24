package com.anigui.app.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.ui.graphics.toArgb
import com.anigui.app.R
import com.anigui.app.data.AnimeSearchResult
import com.anigui.app.data.AppLanguage
import com.anigui.app.data.AppTheme
import com.anigui.app.data.ExternalApis
import com.anigui.app.data.HiddenCwEntry
import com.anigui.app.data.HttpClient
import com.anigui.app.data.LibraryState
import com.anigui.app.data.MediaKind
import com.anigui.app.data.NextEpisodeCountdownFormatter
import com.anigui.app.data.NextEpisodeInfo
import com.anigui.app.data.NextEpisodeRepository
import com.anigui.app.data.Store
import com.anigui.app.data.ThemeManager
import com.anigui.app.data.WatchHistoryEntry
import com.anigui.app.data.formatTimeMmSs
import com.anigui.app.data.nowUnix
import com.anigui.app.ui.AniColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

object WidgetConstants {
    const val ACTION_WIDGET_RESUME = "com.anigui.app.widget.ACTION_WIDGET_RESUME"
    const val ACTION_WIDGET_OPEN_HOME = "com.anigui.app.widget.ACTION_WIDGET_OPEN_HOME"
    const val ACTION_WIDGET_OPEN_DETAILS = "com.anigui.app.widget.ACTION_WIDGET_OPEN_DETAILS"
    const val ACTION_REFRESH_WIDGET = "com.anigui.app.widget.ACTION_REFRESH_WIDGET"
    const val ACTION_WIDGET_SHUFFLE = "com.anigui.app.widget.ACTION_WIDGET_SHUFFLE"

    const val EXTRA_ANILIST_ID = "widget_anilist_id"
    const val EXTRA_ANIME_ID = "widget_anime_id"
    const val EXTRA_EP_NO = "widget_ep_no"
    const val EXTRA_TITLE = "widget_title"
    const val EXTRA_MEDIA_KIND = "widget_media_kind"
    const val EXTRA_COVER_URL = "widget_cover_url"
    const val EXTRA_HAS_RESUME = "widget_has_resume"
}

data class WidgetCwItem(
    val anilistId: String,
    val animeId: String,
    val epNo: String,
    val title: String,
    val mediaKind: MediaKind,
    val coverUrl: String?,
    val posSecs: Double,
    val durationSecs: Double,
    val posStr: String,
    val durStr: String,
    val hasResume: Boolean,
    val timestamp: Long
) {
    fun episodeLabel(isArabic: Boolean): String = when {
        mediaKind == MediaKind.Movie -> if (isArabic) "فيلم" else "Movie"
        mediaKind == MediaKind.Series -> epNo.ifBlank { "S01E01" }
        else -> if (isArabic) "الحلقة $epNo" else "Ep $epNo"
    }

    fun timestampLabel(isArabic: Boolean): String = when {
        hasResume && durationSecs > 0.0 -> "${posStr.ifBlank { formatTimeMmSs(posSecs) }} / $durStr"
        hasResume && posStr.isNotBlank() -> posStr
        else -> if (isArabic) "جاهز للتشغيل" else "Ready to play"
    }

    fun compactSubtitle(isArabic: Boolean): String {
        val ep = episodeLabel(isArabic)
        return if (hasResume && posStr.isNotBlank()) {
            if (durationSecs > 0.0) "$ep • $posStr / $durStr" else "$ep • $posStr"
        } else {
            ep
        }
    }

    fun progressFraction(): Float = when {
        hasResume && durationSecs > 0.0 && posSecs.isFinite() ->
            (posSecs / durationSecs).toFloat().coerceIn(0.03f, 1f)
        hasResume -> 0.20f
        else -> 0f
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("anilist_id", anilistId)
        put("anime_id", animeId)
        put("ep_no", epNo)
        put("title", title)
        put("media_kind", mediaKind.wire)
        put("cover_url", coverUrl ?: JSONObject.NULL)
        put("pos_secs", posSecs)
        put("duration_secs", durationSecs)
        put("pos_str", posStr)
        put("dur_str", durStr)
        put("has_resume", hasResume)
        put("timestamp", timestamp)
    }

    companion object {
        fun fromJson(o: JSONObject): WidgetCwItem? {
            val al = o.optString("anilist_id", "").trim()
            val ep = o.optString("ep_no", "").trim()
            if (al.isBlank() || ep.isBlank()) return null
            return WidgetCwItem(
                anilistId = al,
                animeId = o.optString("anime_id", al).ifBlank { al },
                epNo = ep,
                title = o.optString("title", al).ifBlank { al },
                mediaKind = MediaKind.fromWire(o.optString("media_kind", "Anime")),
                coverUrl = if (o.isNull("cover_url")) null else o.optString("cover_url").trim().ifBlank { null },
                posSecs = o.optDouble("pos_secs", 0.0).let { if (it.isFinite()) it.coerceAtLeast(0.0) else 0.0 },
                durationSecs = o.optDouble("duration_secs", 0.0).let { if (it.isFinite()) it.coerceAtLeast(0.0) else 0.0 },
                posStr = o.optString("pos_str", "").trim(),
                durStr = o.optString("dur_str", "").trim(),
                hasResume = o.optBoolean("has_resume", false),
                timestamp = o.optLong("timestamp", 0L)
            )
        }
    }
}

data class WidgetThemePalette(
    val themeId: String,
    val bgCanvas: Int,
    val bgSurface: Int,
    val bgElevated: Int,
    val borderSubtle: Int,
    val accent: Int,
    val accentHover: Int,
    val accentSubtle: Int,
    val onAccent: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val trackBg: Int,
    val logoDrawableRes: Int,
    val surfaceDrawableRes: Int,
    val capsuleDrawableRes: Int,
    val posterBorderDrawableRes: Int
) {
    companion object {
        fun fromTheme(theme: AppTheme): WidgetThemePalette {
            val isOled = theme.isOledBlack
            return WidgetThemePalette(
                themeId = theme.id,
                bgCanvas = if (isOled) 0xFF000000.toInt() else 0xFF0B0D12.toInt(),
                bgSurface = if (isOled) 0xFF0E0E11.toInt() else 0xFF12141C.toInt(),
                bgElevated = if (isOled) 0xFF151519.toInt() else 0xFF181B26.toInt(),
                borderSubtle = if (isOled) 0x2EFFFFFF else 0xFF242836.toInt(),
                accent = theme.primaryAccent.toArgb(),
                accentHover = theme.accentHover.toArgb(),
                accentSubtle = theme.accentSubtle.toArgb(),
                onAccent = theme.onAccent.toArgb(),
                textPrimary = if (isOled) 0xFFF9FAFB.toInt() else 0xFFF3F4F6.toInt(),
                textSecondary = AniColors.TextSecondary.toArgb(),
                trackBg = if (isOled) 0xFF27272A.toInt() else 0xFF383A44.toInt(),
                logoDrawableRes = theme.logoDrawableRes,
                surfaceDrawableRes = when (theme) {
                    AppTheme.Obsidian -> R.drawable.widget_surface_obsidian
                    AppTheme.Crimson -> R.drawable.widget_surface_crimson
                    AppTheme.Cyan -> R.drawable.widget_surface_cyan
                    AppTheme.Purple -> R.drawable.widget_surface_purple
                    AppTheme.Gold -> R.drawable.widget_surface_gold
                    AppTheme.Emerald -> R.drawable.widget_surface_emerald
                },
                capsuleDrawableRes = when (theme) {
                    AppTheme.Obsidian -> R.drawable.widget_capsule_obsidian
                    AppTheme.Crimson -> R.drawable.widget_capsule_crimson
                    AppTheme.Cyan -> R.drawable.widget_capsule_cyan
                    AppTheme.Purple -> R.drawable.widget_capsule_purple
                    AppTheme.Gold -> R.drawable.widget_capsule_gold
                    AppTheme.Emerald -> R.drawable.widget_capsule_emerald
                },
                posterBorderDrawableRes = when (theme) {
                    AppTheme.Obsidian -> R.drawable.widget_poster_border_obsidian
                    AppTheme.Crimson -> R.drawable.widget_poster_border_crimson
                    AppTheme.Cyan -> R.drawable.widget_poster_border_cyan
                    AppTheme.Purple -> R.drawable.widget_poster_border_purple
                    AppTheme.Gold -> R.drawable.widget_poster_border_gold
                    AppTheme.Emerald -> R.drawable.widget_poster_border_emerald
                }
            )
        }
    }
}

data class WidgetHighlightItem(
    val anilistId: String,
    val animeId: String,
    val title: String,
    val mediaKind: MediaKind,
    val coverUrl: String?,
    val episodeNumber: Int? = null,
    val seasonNumber: Int? = null,
    val airingAtUnix: Long = 0L,
    val airDateYmd: String? = null,
    val dateOnly: Boolean = false,
    val mediaStatus: String = "",
    val seasonYear: Int? = null,
    val isAiring: Boolean = false
) {
    fun toNextEpisodeInfo(): NextEpisodeInfo? {
        if (!isAiring || airingAtUnix <= 0L) return null
        return NextEpisodeInfo(
            anilistId = anilistId,
            mediaKind = mediaKind,
            title = title,
            coverUrl = coverUrl,
            episodeNumber = episodeNumber,
            seasonNumber = seasonNumber,
            airingAtUnix = airingAtUnix,
            airDateYmd = airDateYmd,
            dateOnly = dateOnly,
            mediaStatus = mediaStatus
        )
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("anilist_id", anilistId)
        put("anime_id", animeId)
        put("title", title)
        put("media_kind", mediaKind.wire)
        put("cover_url", coverUrl ?: JSONObject.NULL)
        put("episode_number", episodeNumber ?: JSONObject.NULL)
        put("season_number", seasonNumber ?: JSONObject.NULL)
        put("airing_at_unix", airingAtUnix)
        put("air_date_ymd", airDateYmd ?: JSONObject.NULL)
        put("date_only", dateOnly)
        put("media_status", mediaStatus)
        put("season_year", seasonYear ?: JSONObject.NULL)
        put("is_airing", isAiring)
    }

    companion object {
        fun fromJson(o: JSONObject): WidgetHighlightItem? {
            val al = o.optString("anilist_id", "").trim()
            if (al.isBlank()) return null
            return WidgetHighlightItem(
                anilistId = al,
                animeId = o.optString("anime_id", al).ifBlank { al },
                title = o.optString("title", al).ifBlank { al },
                mediaKind = MediaKind.fromWire(o.optString("media_kind", "Anime")),
                coverUrl = if (o.isNull("cover_url")) null else o.optString("cover_url").trim().ifBlank { null },
                episodeNumber = if (o.isNull("episode_number")) null else o.optInt("episode_number", 0).takeIf { it > 0 },
                seasonNumber = if (o.isNull("season_number")) null else o.optInt("season_number", 0).takeIf { it > 0 },
                airingAtUnix = o.optLong("airing_at_unix", 0L),
                airDateYmd = if (o.isNull("air_date_ymd")) null else o.optString("air_date_ymd").trim().ifBlank { null },
                dateOnly = o.optBoolean("date_only", false),
                mediaStatus = o.optString("media_status", "").trim(),
                seasonYear = if (o.isNull("season_year")) null else o.optInt("season_year", 0).takeIf { it > 0 },
                isAiring = o.optBoolean("is_airing", false)
            )
        }
    }
}

data class WidgetSnapshot(
    val signedIn: Boolean = false,
    val themeId: String = AppTheme.Obsidian.id,
    val isArabic: Boolean = true,
    val updatedAt: Long = 0L,
    val items: List<WidgetCwItem> = emptyList(),
    val airingHighlight: WidgetHighlightItem? = null,
    val ptwItems: List<WidgetHighlightItem> = emptyList(),
    val ptwPickIndex: Int = 0,
    val preferPtwShuffle: Boolean = false
) {
    fun activeSmartHighlight(nowUnixSec: Long = nowUnix()): WidgetHighlightItem? {
        val air = airingHighlight
        val airInfo = air?.toNextEpisodeInfo()
        val airValid = airInfo != null &&
            NextEpisodeCountdownFormatter.formatBanner(airInfo, nowUnixSec, isArabic) != null
        return when {
            preferPtwShuffle && ptwItems.isNotEmpty() -> ptwItems[ptwPickIndex.mod(ptwItems.size)]
            airValid -> air
            ptwItems.isNotEmpty() -> ptwItems[ptwPickIndex.mod(ptwItems.size)]
            else -> null
        }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("signed_in", signedIn)
        put("theme_id", themeId)
        put("is_arabic", isArabic)
        put("updated_at", updatedAt)
        put("items", JSONArray().apply { items.forEach { put(it.toJson()) } })
        put("airing_highlight", airingHighlight?.toJson() ?: JSONObject.NULL)
        put("ptw_items", JSONArray().apply { ptwItems.forEach { put(it.toJson()) } })
        put("ptw_pick_index", ptwPickIndex)
        put("prefer_ptw_shuffle", preferPtwShuffle)
    }

    companion object {
        fun fromJson(o: JSONObject): WidgetSnapshot {
            val arr = o.optJSONArray("items")
            val parsed = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { obj ->
                            WidgetCwItem.fromJson(obj)?.let { add(it) }
                        }
                    }
                }
            }
            val ptwArr = o.optJSONArray("ptw_items")
            val parsedPtw = buildList {
                if (ptwArr != null) {
                    for (i in 0 until ptwArr.length()) {
                        ptwArr.optJSONObject(i)?.let { obj ->
                            WidgetHighlightItem.fromJson(obj)?.let { add(it) }
                        }
                    }
                }
            }
            val airObj = if (o.isNull("airing_highlight")) null else o.optJSONObject("airing_highlight")
            return WidgetSnapshot(
                signedIn = o.optBoolean("signed_in", false),
                themeId = o.optString("theme_id", AppTheme.Obsidian.id).ifBlank { AppTheme.Obsidian.id },
                isArabic = o.optBoolean("is_arabic", true),
                updatedAt = o.optLong("updated_at", 0L),
                items = parsed,
                airingHighlight = airObj?.let { WidgetHighlightItem.fromJson(it) },
                ptwItems = parsedPtw,
                ptwPickIndex = o.optInt("ptw_pick_index", 0).coerceAtLeast(0),
                preferPtwShuffle = o.optBoolean("prefer_ptw_shuffle", false)
            )
        }
    }
}

object WidgetSnapshotManager {
    private const val SNAPSHOT_FILENAME = "widget_cw_snapshot.json"
    private const val POSTER_CACHE_DIR = "widget_posters"
    private const val MAX_POSTER_W = 360
    private const val MAX_POSTER_H = 540
    private const val MAX_WIDGET_ITEMS = 6
    private const val MAX_PTW_ITEMS = 24

    private val snapshotLock = Any()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inflightPosterFetches = ConcurrentHashMap.newKeySet<String>()

    private fun snapshotFile(context: Context): File =
        File(context.filesDir, SNAPSHOT_FILENAME)

    private fun posterDir(context: Context): File =
        File(context.cacheDir, POSTER_CACHE_DIR).apply { mkdirs() }

    private fun cleanPosterKey(anilistId: String): String =
        anilistId.removePrefix("al:").trim()
            .replace(Regex("[^a-zA-Z0-9_-]"), "_")
            .ifBlank { "item" }

    fun posterFileFor(context: Context, anilistId: String, coverUrl: String? = null): File {
        val base = cleanPosterKey(anilistId)
        val suffix = coverUrl?.trim()?.takeIf { it.isNotBlank() }?.let {
            "_" + it.hashCode().toUInt().toString(16)
        }.orEmpty()
        return File(posterDir(context), "$base$suffix.jpg")
    }

    private fun readSavedSnapshotOrNull(context: Context): WidgetSnapshot? {
        val file = snapshotFile(context)
        if (!file.exists()) return null
        return synchronized(snapshotLock) {
            runCatching {
                WidgetSnapshot.fromJson(JSONObject(file.readText(Charsets.UTF_8)))
            }.getOrNull()
        }
    }

    fun loadSnapshot(context: Context): WidgetSnapshot {
        val file = snapshotFile(context)
        if (!file.exists()) {
            return rebuildSnapshotFromStore(context)
        }
        return synchronized(snapshotLock) {
            runCatching {
                WidgetSnapshot.fromJson(JSONObject(file.readText(Charsets.UTF_8)))
            }.getOrElse {
                rebuildSnapshotFromStore(context)
            }
        }
    }

    fun saveSnapshot(context: Context, snapshot: WidgetSnapshot) {
        synchronized(snapshotLock) {
            runCatching {
                val target = snapshotFile(context)
                target.parentFile?.mkdirs()
                val tmp = File(target.parentFile, "${target.name}.tmp.${System.nanoTime()}")
                tmp.writeText(snapshot.toJson().toString(), Charsets.UTF_8)
                if (!tmp.renameTo(target)) {
                    target.writeText(snapshot.toJson().toString(), Charsets.UTF_8)
                    tmp.delete()
                }
            }
        }
    }

    fun buildSnapshotFromState(
        signedIn: Boolean,
        theme: AppTheme,
        language: AppLanguage,
        history: List<WatchHistoryEntry>,
        cwHidden: Map<String, HiddenCwEntry>,
        library: LibraryState,
        nextEpisodeMap: Map<String, NextEpisodeInfo> = emptyMap(),
        nowUnixSec: Long = nowUnix(),
        prevPtwPickIndex: Int = 0,
        prevPreferPtwShuffle: Boolean = false
    ): WidgetSnapshot {
        val isArabic = language == AppLanguage.Arabic
        if (!signedIn) {
            return WidgetSnapshot(
                signedIn = false,
                themeId = theme.id,
                isArabic = isArabic,
                updatedAt = nowUnixSec,
                items = emptyList()
            )
        }

        val visibleHistory = history.filter { entry ->
            val hidden = cwHidden[entry.anilistId]
            val isFinishedMovie = entry.anilistId.startsWith("mv_") && entry.resume == null
            val isHidden = if (hidden == null) {
                false
            } else {
                val cut = hidden.effectiveHiddenAt()
                if (entry.resume != null) entry.resume.savedAt <= cut else entry.timestamp <= cut
            }
            !isFinishedMovie && !isHidden
        }

        val visible = visibleHistory.take(MAX_WIDGET_ITEMS)

        val items = visible.map { entry ->
            val cat: AnimeSearchResult? = library.catalog[entry.anilistId]
            val kind = when {
                entry.anilistId.startsWith("mv_") -> MediaKind.Movie
                entry.anilistId.startsWith("tv_") -> MediaKind.Series
                else -> cat?.inferredMediaKind() ?: MediaKind.Anime
            }
            val resume = entry.resume
            val posSecs = resume?.posSecs?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
            val durSecs = resume?.durationSecs?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
            val posStr = resume?.cleanPosStr().orEmpty()
            val durStr = if (durSecs > 0.0) formatTimeMmSs(durSecs) else ""
            WidgetCwItem(
                anilistId = entry.anilistId,
                animeId = cat?.animeId?.ifBlank { null } ?: entry.anilistId,
                epNo = entry.epNo,
                title = cat?.title?.ifBlank { null } ?: entry.title.ifBlank { entry.anilistId },
                mediaKind = kind,
                coverUrl = cat?.thumbnailUrl(),
                posSecs = posSecs,
                durationSecs = durSecs,
                posStr = posStr,
                durStr = durStr,
                hasResume = resume != null,
                timestamp = resume?.savedAt?.takeIf { it > 0L } ?: entry.timestamp
            )
        }

        val completedIds = library.statusLists.firstOrNull { it.id == "completed" }?.items?.map {
            it.removePrefix("al:").trim()
        }?.toSet().orEmpty()
        val droppedIds = library.statusLists.filter { it.isDroppedList() }.flatMap { it.items }.map {
            it.removePrefix("al:").trim()
        }.toSet()
        val watchingIds = buildList {
            library.statusLists.firstOrNull { it.id == "watching" }?.items?.let { addAll(it) }
            visibleHistory.forEach { add(it.anilistId) }
        }.map { it.removePrefix("al:").trim() }
            .filter { it.isNotBlank() && it !in completedIds && it !in droppedIds }
            .distinct()

        val airingCandidates = watchingIds.mapNotNull { cleanId ->
            val info = nextEpisodeMap[cleanId]
                ?: nextEpisodeMap["al:$cleanId"]
                ?: return@mapNotNull null
            if (info.mediaKind == MediaKind.Movie) return@mapNotNull null
            if (NextEpisodeCountdownFormatter.formatBanner(info, nowUnixSec, isArabic) == null) return@mapNotNull null
            val cat = library.catalog[cleanId] ?: library.catalog["al:$cleanId"]
            if (cat?.isMovieDisplay() == true) return@mapNotNull null
            val kind = cat?.inferredMediaKind() ?: info.mediaKind
            WidgetHighlightItem(
                anilistId = cat?.anilistId ?: info.anilistId,
                animeId = cat?.animeId?.ifBlank { null } ?: info.anilistId,
                title = cat?.title?.ifBlank { null } ?: info.title,
                mediaKind = kind,
                coverUrl = cat?.thumbnailUrl() ?: info.coverUrl,
                episodeNumber = info.episodeNumber,
                seasonNumber = info.seasonNumber,
                airingAtUnix = info.airingAtUnix,
                airDateYmd = info.airDateYmd,
                dateOnly = info.dateOnly,
                mediaStatus = info.mediaStatus,
                seasonYear = cat?.seasonYear,
                isAiring = true
            )
        }.sortedWith(
            compareBy<WidgetHighlightItem> { it.airingAtUnix }
                .thenBy { it.airDateYmd.orEmpty() }
                .thenBy { it.anilistId }
        )

        val ptwRawIds = library.statusLists.firstOrNull { it.id == "plan_to_watch" }?.items.orEmpty()
        val ptwItems = ptwRawIds.mapNotNull { rawId ->
            val cleanId = rawId.removePrefix("al:").trim()
            if (cleanId.isBlank()) return@mapNotNull null
            val cat = library.catalog[rawId]
                ?: library.catalog[cleanId]
                ?: library.catalog["al:$cleanId"]
                ?: return@mapNotNull null
            if (cat.title.isBlank()) return@mapNotNull null
            WidgetHighlightItem(
                anilistId = cat.anilistId,
                animeId = cat.animeId.ifBlank { cat.anilistId },
                title = cat.title,
                mediaKind = cat.inferredMediaKind(),
                coverUrl = cat.thumbnailUrl(),
                mediaStatus = cat.mediaStatus,
                seasonYear = cat.seasonYear,
                isAiring = false
            )
        }.distinctBy { it.anilistId }.take(MAX_PTW_ITEMS)

        val clampedPickIdx = if (ptwItems.isEmpty()) 0 else prevPtwPickIndex.coerceIn(0, ptwItems.lastIndex)

        return WidgetSnapshot(
            signedIn = true,
            themeId = theme.id,
            isArabic = isArabic,
            updatedAt = nowUnixSec,
            items = items,
            airingHighlight = airingCandidates.firstOrNull(),
            ptwItems = ptwItems,
            ptwPickIndex = clampedPickIdx,
            preferPtwShuffle = prevPreferPtwShuffle && ptwItems.isNotEmpty()
        )
    }

    fun rebuildSnapshotFromStore(context: Context): WidgetSnapshot {
        val appCtx = context.applicationContext
        val prev = readSavedSnapshotOrNull(appCtx)
        val store = Store(appCtx)
        val themeManager = ThemeManager(appCtx)
        val settings = store.loadSettings()
        val session = store.loadSession()
        val cachedNext = runCatching { NextEpisodeRepository.getCachedAll(appCtx) }.getOrDefault(emptyMap())
        val snapshot = if (session == null) {
            buildSnapshotFromState(
                signedIn = false,
                theme = themeManager.activeTheme.value,
                language = settings.language,
                history = emptyList(),
                cwHidden = emptyMap(),
                library = LibraryState()
            )
        } else {
            buildSnapshotFromState(
                signedIn = true,
                theme = themeManager.activeTheme.value,
                language = settings.language,
                history = store.loadHistory(session.profileId),
                cwHidden = store.loadCwHidden(session.profileId),
                library = store.loadLibrary(session.profileId),
                nextEpisodeMap = cachedNext,
                prevPtwPickIndex = prev?.ptwPickIndex ?: 0,
                prevPreferPtwShuffle = prev?.preferPtwShuffle ?: false
            )
        }
        saveSnapshot(appCtx, snapshot)
        return snapshot
    }

    fun updateFromAppStateAndRefresh(
        context: Context,
        signedIn: Boolean,
        theme: AppTheme,
        language: AppLanguage,
        history: List<WatchHistoryEntry>,
        cwHidden: Map<String, HiddenCwEntry>,
        library: LibraryState,
        nextEpisodeMap: Map<String, NextEpisodeInfo> = emptyMap()
    ) {
        val appCtx = context.applicationContext
        val prev = readSavedSnapshotOrNull(appCtx)
        val mergedNext = runCatching { NextEpisodeRepository.getCachedAll(appCtx) }.getOrDefault(emptyMap()) + nextEpisodeMap
        val snapshot = buildSnapshotFromState(
            signedIn = signedIn,
            theme = theme,
            language = language,
            history = history,
            cwHidden = cwHidden,
            library = library,
            nextEpisodeMap = mergedNext,
            prevPtwPickIndex = prev?.ptwPickIndex ?: 0,
            prevPreferPtwShuffle = prev?.preferPtwShuffle ?: false
        )
        saveSnapshot(appCtx, snapshot)
        triggerWidgetUpdate(appCtx)
        ensurePostersCachedAsync(appCtx, snapshot)
    }

    fun shuffleSmartHighlight(context: Context): WidgetSnapshot {
        val appCtx = context.applicationContext
        val current = loadSnapshot(appCtx)
        if (!current.signedIn) return current
        val next = if (current.ptwItems.isNotEmpty()) {
            val nextIdx = if (current.ptwItems.size == 1) {
                0
            } else {
                val cur = current.ptwPickIndex.mod(current.ptwItems.size)
                var pick = Random.nextInt(current.ptwItems.size)
                if (pick == cur) pick = (cur + 1) % current.ptwItems.size
                pick
            }
            current.copy(
                ptwPickIndex = nextIdx,
                preferPtwShuffle = true,
                updatedAt = nowUnix()
            )
        } else {
            rebuildSnapshotFromStore(appCtx).copy(preferPtwShuffle = false)
        }
        saveSnapshot(appCtx, next)
        ensurePostersCachedAsync(appCtx, next)
        return next
    }

    fun triggerWidgetUpdate(context: Context) {
        val appCtx = context.applicationContext
        val mgr = AppWidgetManager.getInstance(appCtx) ?: return
        val providers = listOf(
            ContinueWatchingSingleWidgetProvider::class.java,
            ContinueWatchingMediumWidgetProvider::class.java,
            ContinueWatchingWidgetProvider::class.java,
            ContinueWatchingLargeWidgetProvider::class.java,
            SmartHighlightWidgetProvider::class.java
        )
        for (cls in providers) {
            val cn = ComponentName(appCtx, cls)
            val ids = runCatching { mgr.getAppWidgetIds(cn) }.getOrNull() ?: continue
            if (ids.isEmpty()) continue
            val intent = Intent(appCtx, cls).apply {
                action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            }
            appCtx.sendBroadcast(intent)
        }
    }

    private data class PosterTarget(
        val anilistId: String,
        val coverUrl: String?
    )

    fun ensurePostersCachedAsync(context: Context, snapshot: WidgetSnapshot) {
        val targets = buildList {
            snapshot.items.forEach { add(PosterTarget(it.anilistId, it.coverUrl)) }
            snapshot.airingHighlight?.let { add(PosterTarget(it.anilistId, it.coverUrl)) }
            snapshot.activeSmartHighlight()?.let { add(PosterTarget(it.anilistId, it.coverUrl)) }
            snapshot.ptwItems.take(6).forEach { add(PosterTarget(it.anilistId, it.coverUrl)) }
        }.distinctBy { posterFileFor(context, it.anilistId, it.coverUrl).name }
        ensurePosterTargetsCachedAsync(context, targets)
    }

    fun ensurePostersCachedAsync(context: Context, items: List<WidgetCwItem>) {
        ensurePosterTargetsCachedAsync(context, items.map { PosterTarget(it.anilistId, it.coverUrl) })
    }

    private fun ensurePosterTargetsCachedAsync(context: Context, items: List<PosterTarget>) {
        val appCtx = context.applicationContext
        val dir = posterDir(appCtx)
        val activeNames = items.map { posterFileFor(appCtx, it.anilistId, it.coverUrl).name }.toSet()
        runCatching {
            dir.listFiles()?.forEach { file ->
                if (file.isFile && file.name.endsWith(".jpg") && file.name !in activeNames) {
                    file.delete()
                }
            }
        }
        val missing = items.filter { item ->
            val url = ExternalApis.safeAnilistImageUrl(item.coverUrl) ?: return@filter false
            val f = posterFileFor(appCtx, item.anilistId, item.coverUrl)
            (!f.exists() || f.length() == 0L) && url.isNotBlank()
        }
        if (missing.isEmpty()) return

        ioScope.launch {
            var anyFetched = false
            for (item in missing) {
                val safeUrl = ExternalApis.safeAnilistImageUrl(item.coverUrl) ?: continue
                val f = posterFileFor(appCtx, item.anilistId, item.coverUrl)
                val key = f.name
                if (!inflightPosterFetches.add(key)) continue
                try {
                    if (f.exists() && f.length() > 0L) continue
                    val raw = runCatching { HttpClient.getBytes(safeUrl, timeoutSec = 8) }.getOrNull() ?: continue
                    if (writeDownscaledPosterJpeg(raw, f)) {
                        anyFetched = true
                    }
                } finally {
                    inflightPosterFetches.remove(key)
                }
            }
            if (anyFetched) {
                triggerWidgetUpdate(appCtx)
            }
        }
    }

    private fun writeDownscaledPosterJpeg(rawBytes: ByteArray, destFile: File): Boolean = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        if (srcW <= 0 || srcH <= 0) return@runCatching false

        var sample = 1
        while ((srcW / sample) > MAX_POSTER_W * 2 && (srcH / sample) > MAX_POSTER_H * 2) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
            ?: return@runCatching false
        val scaled = scaleCenterCrop(decoded, MAX_POSTER_W, MAX_POSTER_H)
        if (scaled !== decoded) decoded.recycle()

        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 84, out)
        scaled.recycle()

        destFile.parentFile?.mkdirs()
        val tmp = File(destFile.parentFile, "${destFile.name}.tmp.${System.nanoTime()}")
        tmp.writeBytes(out.toByteArray())
        if (!tmp.renameTo(destFile)) {
            destFile.writeBytes(out.toByteArray())
            tmp.delete()
        }
        true
    }.getOrDefault(false)

    private fun scaleCenterCrop(src: Bitmap, targetW: Int, targetH: Int): Bitmap {
        val scale = maxOf(
            targetW.toFloat() / src.width.coerceAtLeast(1),
            targetH.toFloat() / src.height.coerceAtLeast(1)
        )
        val scaledW = (src.width * scale).toInt().coerceAtLeast(targetW)
        val scaledH = (src.height * scale).toInt().coerceAtLeast(targetH)
        val resized = Bitmap.createScaledBitmap(src, scaledW, scaledH, true)
        val x = ((scaledW - targetW) / 2).coerceAtLeast(0)
        val y = ((scaledH - targetH) / 2).coerceAtLeast(0)
        val cropped = Bitmap.createBitmap(resized, x, y, targetW, targetH)
        if (cropped !== resized) resized.recycle()
        return cropped
    }

    fun loadCenterCropPosterBitmap(
        context: Context,
        anilistId: String,
        coverUrl: String?,
        title: String,
        palette: WidgetThemePalette,
        targetW: Int,
        targetH: Int
    ): Bitmap {
        val f = posterFileFor(context, anilistId, coverUrl)
        if (f.exists() && f.length() > 0L) {
            val decoded = runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.absolutePath, bounds)
                var sample = 1
                while ((bounds.outWidth / sample) > targetW * 2 && (bounds.outHeight / sample) > targetH * 2) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                BitmapFactory.decodeFile(f.absolutePath, opts)
            }.getOrNull()
            if (decoded != null) {
                val cropped = scaleCenterCrop(decoded, targetW, targetH)
                if (cropped !== decoded) decoded.recycle()
                return cropped
            }
        }
        return buildPlaceholderPosterBitmap(title, palette, targetW, targetH, cornerRadiusPx = 0f, useRgb565 = true)
    }

    fun loadRoundedPosterBitmap(
        context: Context,
        item: WidgetCwItem,
        palette: WidgetThemePalette,
        targetW: Int,
        targetH: Int,
        cornerRadiusPx: Float,
        progressFraction: Float = 0f
    ): Bitmap {
        val f = posterFileFor(context, item.anilistId, item.coverUrl)
        if (f.exists() && f.length() > 0L) {
            val decoded = runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.absolutePath, bounds)
                var sample = 1
                while ((bounds.outWidth / sample) > targetW * 2 && (bounds.outHeight / sample) > targetH * 2) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeFile(f.absolutePath, opts)
            }.getOrNull()
            if (decoded != null) {
                val cropped = scaleCenterCrop(decoded, targetW, targetH)
                if (cropped !== decoded) decoded.recycle()
                val rounded = roundBitmapCorners(
                    src = cropped,
                    cornerRadiusPx = cornerRadiusPx,
                    progressFraction = progressFraction,
                    palette = palette
                )
                if (rounded !== cropped) cropped.recycle()
                return rounded
            }
        }
        val placeholder = buildPlaceholderPosterBitmap(item.title, palette, targetW, targetH, cornerRadiusPx)
        return if (progressFraction > 0.02f) {
            val rounded = roundBitmapCorners(placeholder, cornerRadiusPx, progressFraction, palette)
            if (rounded !== placeholder) placeholder.recycle()
            rounded
        } else {
            placeholder
        }
    }

    private fun roundBitmapCorners(
        src: Bitmap,
        cornerRadiusPx: Float,
        progressFraction: Float = 0f,
        palette: WidgetThemePalette? = null
    ): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect = Rect(0, 0, src.width, src.height)
        val rectF = RectF(rect)
        canvas.drawRoundRect(rectF, cornerRadiusPx, cornerRadiusPx, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(src, rect, rect, paint)

        val clipPath = android.graphics.Path().apply {
            addRoundRect(rectF, cornerRadiusPx, cornerRadiusPx, android.graphics.Path.Direction.CW)
        }
        val clamped = progressFraction.coerceIn(0f, 1f)
        if (clamped > 0.02f && palette != null) {
            val barH = (src.height * 0.022f).coerceIn(3.5f, 6.0f)
            val top = src.height - barH
            canvas.save()
            canvas.clipPath(clipPath)
            val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x88000000.toInt() }
            canvas.drawRect(0f, top, src.width.toFloat(), src.height.toFloat(), trackPaint)
            val fillW = (src.width * clamped).coerceAtLeast(barH)
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f,
                    top,
                    fillW,
                    src.height.toFloat(),
                    palette.accent,
                    palette.accentHover,
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, top, fillW, src.height.toFloat(), fillPaint)
            canvas.restore()
        }

        if (palette != null) {
            val rimStrokePx = (src.width * 0.011f).coerceIn(1.25f, 2.0f)
            val rimRect = RectF(
                rimStrokePx * 0.5f,
                rimStrokePx * 0.5f,
                src.width - rimStrokePx * 0.5f,
                src.height - rimStrokePx * 0.5f
            )
            val rimRadius = (cornerRadiusPx - rimStrokePx * 0.5f).coerceAtLeast(2f)
            val rimColor = Color.argb(
                132,
                Color.red(palette.accent),
                Color.green(palette.accent),
                Color.blue(palette.accent)
            )
            val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = rimStrokePx
                color = rimColor
            }
            canvas.drawRoundRect(rimRect, rimRadius, rimRadius, rimPaint)

            // Subtle top glass edge highlight
            canvas.save()
            canvas.clipPath(clipPath)
            val topHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.2f
                color = Color.argb(38, 255, 255, 255)
            }
            canvas.drawRoundRect(
                RectF(1f, 1f, src.width - 1f, src.height - 1f),
                (cornerRadiusPx - 1f).coerceAtLeast(2f),
                (cornerRadiusPx - 1f).coerceAtLeast(2f),
                topHighlightPaint
            )
            canvas.restore()
        }
        return out
    }

    private fun buildPlaceholderPosterBitmap(
        title: String,
        palette: WidgetThemePalette,
        targetW: Int,
        targetH: Int,
        cornerRadiusPx: Float,
        useRgb565: Boolean = false
    ): Bitmap {
        val out = Bitmap.createBitmap(
            targetW,
            targetH,
            if (useRgb565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        )
        val canvas = Canvas(out)
        val rectF = RectF(0f, 0f, targetW.toFloat(), targetH.toFloat())
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f,
                0f,
                targetW.toFloat(),
                targetH.toFloat(),
                palette.bgElevated,
                palette.bgCanvas,
                Shader.TileMode.CLAMP
            )
        }
        if (cornerRadiusPx > 0f) {
            canvas.drawRoundRect(rectF, cornerRadiusPx, cornerRadiusPx, bgPaint)
        } else {
            canvas.drawRect(rectF, bgPaint)
        }

        // Subtle accent strip clipped cleanly inside poster
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.accent }
        canvas.save()
        if (cornerRadiusPx > 0f) {
            val path = android.graphics.Path().apply {
                addRoundRect(rectF, cornerRadiusPx, cornerRadiusPx, android.graphics.Path.Direction.CW)
            }
            canvas.clipPath(path)
        }
        canvas.drawRect(0f, 0f, targetW.toFloat(), (targetH * 0.045f).coerceAtLeast(4f), accentPaint)
        canvas.restore()

        val initials = title.trim()
            .split(Regex("\\s+"))
            .mapNotNull { it.firstOrNull()?.uppercaseChar() }
            .take(2)
            .joinToString("")
            .ifBlank { "E" }

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textSecondary
            textSize = (targetW * 0.28f).coerceIn(18f, 44f)
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val baseline = targetH / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(initials, targetW / 2f, baseline, textPaint)
        return out
    }

    fun buildProgressBarBitmap(
        fraction: Float,
        palette: WidgetThemePalette,
        widthPx: Int = 280,
        heightPx: Int = 10
    ): Bitmap {
        val bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val r = heightPx / 2f
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.trackBg }
        canvas.drawRoundRect(RectF(0f, 0f, widthPx.toFloat(), heightPx.toFloat()), r, r, trackPaint)

        val clamped = fraction.coerceIn(0f, 1f)
        if (clamped > 0f) {
            val fillW = (widthPx * clamped).coerceAtLeast(heightPx.toFloat())
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f,
                    0f,
                    fillW,
                    heightPx.toFloat(),
                    palette.accent,
                    palette.accentHover,
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRoundRect(RectF(0f, 0f, fillW, heightPx.toFloat()), r, r, fillPaint)
        }
        return bmp
    }
}
