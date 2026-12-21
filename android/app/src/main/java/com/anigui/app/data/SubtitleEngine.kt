package com.anigui.app.data

import com.anigui.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URLEncoder
import java.nio.charset.Charset
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

sealed class ArabicSubOrigin {
    data class StreamNativeArabic(val url: String) : ArabicSubOrigin()
    data class Subdl(val dlUrl: String) : ArabicSubOrigin()
    data class Subsource(val dlUrl: String) : ArabicSubOrigin()
    data class StreamAutoTranslateEnglish(val url: String) : ArabicSubOrigin()
}

data class ArabicSubOption(
    val provider: String,
    val label: String,
    val origin: ArabicSubOrigin
)

object SubtitleEngine {
    private val SUBDL_API_KEY: String
        get() = BuildConfig.SUBDL_API_KEY.trim()
    private val SUBSOURCE_API_KEY: String
        get() = BuildConfig.SUBSOURCE_API_KEY.trim()
    private val OPENSUBTITLES_API_KEY: String
        get() = BuildConfig.OPENSUBTITLES_API_KEY.trim()
    private val OPENSUBTITLES_USERNAME: String
        get() = BuildConfig.OPENSUBTITLES_USERNAME.trim()
    private val OPENSUBTITLES_PASSWORD: String
        get() = BuildConfig.OPENSUBTITLES_PASSWORD.trim()
    private const val USER_AGENT_AR = "ani-cli-ar v1.0"
    private const val RLM = "\u200F"

    private fun hasAnyExternalProvider(): Boolean =
        SUBDL_API_KEY.isNotBlank() || SUBSOURCE_API_KEY.isNotBlank() || OPENSUBTITLES_API_KEY.isNotBlank()

    private fun JSONObject.optCleanString(key: String): String {
        if (isNull(key)) return ""
        val v = optString(key, "").trim()
        return if (v.equals("null", ignoreCase = true)) "" else v
    }

    private fun findReferenceSyncSource(
        candidate: StreamCandidate,
        allCandidates: List<StreamCandidate>
    ): Triple<String, String, String>? {
        val selfNative = (candidate.subtitle as? RawSubtitleRef.NativeArabic)?.url
        (candidate.subtitle as? RawSubtitleRef.AutoTranslateEnglish)?.url?.let {
            return Triple(it, candidate.referer, candidate.origin)
        }
        allCandidates.firstOrNull { it.subtitle is RawSubtitleRef.AutoTranslateEnglish }?.let { c ->
            return Triple((c.subtitle as RawSubtitleRef.AutoTranslateEnglish).url, c.referer, c.origin)
        }
        allCandidates.firstOrNull {
            val u = (it.subtitle as? RawSubtitleRef.NativeArabic)?.url
            u != null && u != selfNative
        }?.let { c ->
            return Triple((c.subtitle as RawSubtitleRef.NativeArabic).url, c.referer, c.origin)
        }
        return null
    }

    private fun findEnglishSubSource(
        candidate: StreamCandidate,
        allCandidates: List<StreamCandidate>
    ): Triple<String, String, String>? {
        (candidate.subtitle as? RawSubtitleRef.AutoTranslateEnglish)?.url?.let {
            return Triple(it, candidate.referer, candidate.origin)
        }
        allCandidates.firstOrNull { it.subtitle is RawSubtitleRef.AutoTranslateEnglish }?.let { c ->
            return Triple((c.subtitle as RawSubtitleRef.AutoTranslateEnglish).url, c.referer, c.origin)
        }
        return null
    }

    internal data class ParsedMediaTitle(
        val baseTitle: String,
        val seasonNumber: Int?,
        val partNumber: Int?,
        val isFinalSeason: Boolean,
        val seasonPartContext: String?
    )

    internal data class ResolvedTitleMeta(
        val cleanTitle: String,
        val season: Int?,
        val partNumber: Int?,
        val isFinalSeason: Boolean,
        val seasonPartContext: String?,
        val extKey: String
    )

    private fun resolveTitleMeta(
        animeTitle: String,
        epNo: String,
        mediaKind: MediaKind = MediaKind.Anime,
        titleAliases: List<String> = emptyList()
    ): ResolvedTitleMeta {
        val primary = parseTitleSeasonPart(animeTitle)
        var season = when (mediaKind) {
            MediaKind.Movie -> null
            MediaKind.Series -> CinemaClient.parseSeasonEpisodeToken(epNo)?.first ?: primary.seasonNumber
            MediaKind.Anime -> primary.seasonNumber
        }
        var part = if (mediaKind == MediaKind.Movie) null else primary.partNumber
        var isFinal = if (mediaKind == MediaKind.Movie) false else primary.isFinalSeason
        var ctx = if (mediaKind == MediaKind.Movie) null else primary.seasonPartContext

        if (mediaKind != MediaKind.Movie && (season == null || part == null || !isFinal)) {
            for (alias in titleAliases) {
                val parsed = parseTitleSeasonPart(alias)
                if (season == null && parsed.seasonNumber != null) season = parsed.seasonNumber
                if (part == null && parsed.partNumber != null) part = parsed.partNumber
                if (!isFinal && parsed.isFinalSeason) isFinal = true
                if (ctx.isNullOrBlank() && !parsed.seasonPartContext.isNullOrBlank()) ctx = parsed.seasonPartContext
            }
        }
        val seasonTag = if (mediaKind == MediaKind.Movie) "Movie" else (season?.toString() ?: if (isFinal) "Final" else "None")
        val partTag = if (mediaKind == MediaKind.Movie) "None" else (part?.let { "P$it" } ?: "None")
        val extKey = sha256Hex("${primary.baseTitle}|$seasonTag|$partTag|$epNo").take(24)
        return ResolvedTitleMeta(primary.baseTitle, season, part, isFinal, ctx, extKey)
    }

    private fun extSubCacheKey(
        animeTitle: String,
        epNo: String,
        mediaKind: MediaKind = MediaKind.Anime,
        titleAliases: List<String> = emptyList()
    ): Triple<String, Int?, String> {
        val m = resolveTitleMeta(animeTitle, epNo, mediaKind, titleAliases)
        return Triple(m.cleanTitle, m.season, m.extKey)
    }

    private fun findNativeSubCache(store: Store, subUrl: String): File? {
        val stem = "native_${sha256Hex(subUrl).take(24)}"
        for (ext in listOf("ass", "srt", "vtt")) {
            val f = File(store.subsCacheDir, "$stem.$ext")
            if (f.exists() && f.length() > 20L) return f
        }
        return null
    }

    private fun fetchAndCacheNativeSub(
        store: Store,
        subUrl: String,
        referer: String,
        origin: String
    ): File? {
        findNativeSubCache(store, subUrl)?.let { return it }
        val text = runCatching { downloadSubtitleText(subUrl, referer, origin) }.getOrNull() ?: return null
        val isValid = (text.contains("[Events]") && text.contains("Dialogue:")) || text.contains("-->")
        if (!isValid || text.trim().length < 20) return null
        val ext = detectSubFormat(text, subUrl)
        val out = File(store.subsCacheDir, "native_${sha256Hex(subUrl).take(24)}.$ext")
        store.writeAtomic(out, text)
        return out
    }

    // --- Fast-path cached/native check ---
    fun resolveFast(
        store: Store,
        animeTitle: String,
        epNo: String,
        mode: WatchMode,
        candidate: StreamCandidate,
        allCandidates: List<StreamCandidate>,
        settings: AppSettings,
        mediaKind: MediaKind = MediaKind.Anime
    ): Pair<ResolvedSubtitle, Boolean> {
        val refSyncSource = findReferenceSyncSource(candidate, allCandidates)
        val refSyncUrl = refSyncSource?.first
        if (mode == WatchMode.Dub) {
            return when (val s = candidate.subtitle) {
                is RawSubtitleRef.NativeArabic -> {
                    val cached = findNativeSubCache(store, s.url)
                    if (cached != null) ResolvedSubtitle.LocalExternalArabic(cached.absolutePath, "Stream AR") to false
                    else ResolvedSubtitle.None to true
                }
                else -> ResolvedSubtitle.None to false
            }
        }
        if (candidate.subtitle is RawSubtitleRef.NativeArabic) {
            val cached = findNativeSubCache(store, candidate.subtitle.url)
            if (cached != null) {
                if (!settings.autoSubSync) {
                    val note = "Manual (%+.2fs)".format(java.util.Locale.US, settings.defaultSubDelaySecs)
                    return ResolvedSubtitle.LocalExternalArabic(cached.absolutePath, "Stream AR", note) to false
                }
                val synced = findSyncedCache(store, cached, refSyncUrl)
                if (synced != null) {
                    val note = File("${synced.absolutePath}.syncmeta").takeIf { it.exists() }?.readText()?.trim().orEmpty()
                    return ResolvedSubtitle.LocalExternalArabic(synced.absolutePath, "Stream AR", note) to false
                }
                if (refSyncSource != null) {
                    return ResolvedSubtitle.None to true
                }
                return ResolvedSubtitle.LocalExternalArabic(cached.absolutePath, "Stream AR") to false
            }
            return ResolvedSubtitle.None to true
        }
        val (_, _, extKey) = extSubCacheKey(animeTitle, epNo, mediaKind)
        for (ext in listOf("ass", "srt", "vtt")) {
            val f = File(store.subsCacheDir, "ext3_$extKey.$ext")
            if (f.exists() && f.length() > 20L) {
                if (!settings.autoSubSync) {
                    val note = "Manual (%+.2fs)".format(java.util.Locale.US, settings.defaultSubDelaySecs)
                    return ResolvedSubtitle.LocalExternalArabic(f.absolutePath, "Cached", note) to false
                }
                val synced = findSyncedCache(store, f, refSyncUrl)
                if (synced != null) {
                    val note = File("${synced.absolutePath}.syncmeta").takeIf { it.exists() }?.readText()?.trim().orEmpty()
                    return ResolvedSubtitle.LocalExternalArabic(synced.absolutePath, "Cached", note) to false
                }
                if (refSyncSource != null) {
                    return ResolvedSubtitle.None to true
                }
                return ResolvedSubtitle.LocalExternalArabic(f.absolutePath, "Cached") to false
            }
        }
        val hasExtProviders = hasAnyExternalProvider()
        if (candidate.subtitle is RawSubtitleRef.AutoTranslateEnglish) {
            val enKey = sha256Hex(candidate.subtitle.url)
            for (ext in listOf("ass", "srt", "vtt")) {
                val f = File(store.subsCacheDir, "$enKey.$ext")
                if (f.exists() && f.length() > 20L) {
                    return ResolvedSubtitle.LocalAutoTranslatedArabic(f.absolutePath) to hasExtProviders
                }
            }
            return ResolvedSubtitle.None to true
        }
        return ResolvedSubtitle.None to hasExtProviders
    }

    private fun applyAndCacheSyncWithAssessment(
        store: Store,
        rawFile: File,
        ext: String,
        extText: String,
        refUrl: String,
        assessment: SyncAssessment
    ): Pair<String, String> {
        val refHash = sha256Hex(refUrl).take(12)
        val outFile = File(store.subsCacheDir, "${rawFile.nameWithoutExtension}_sync3_$refHash.$ext")
        val metaFile = File("${outFile.absolutePath}.syncmeta")
        if (assessment.plan != null) {
            val shifted = applySyncPlanToSubtitle(extText, ext, assessment.plan)
            store.writeAtomic(outFile, shifted)
            store.writeAtomic(metaFile, assessment.note)
            return outFile.absolutePath to assessment.note
        }
        if (assessment.verifiedMatch) {
            val okNote = "Synced (0.00s)"
            store.writeAtomic(outFile, extText)
            store.writeAtomic(metaFile, okNote)
            return outFile.absolutePath to okNote
        }
        return rawFile.absolutePath to ""
    }

    private data class VerifiedSubFetchResult(
        val path: String,
        val provider: String,
        val syncNote: String,
        val verifiedMatch: Boolean
    )

    fun buildTitleAliases(anime: AnimeSearchResult): List<String> {
        val out = mutableListOf<String>()
        val seen = hashSetOf<String>()
        for (raw in listOf(anime.title, anime.englishTitle, anime.romajiTitle)) {
            val clean = parseTitleSeason(raw).first.trim()
            if (clean.isNotEmpty() && seen.add(clean.lowercase())) {
                out.add(clean)
            }
        }
        return out
    }

    private fun fetchVerifiedExternalSubAr(
        store: Store,
        meta: ResolvedTitleMeta,
        titleAliases: List<String>,
        epNo: String,
        isMovie: Boolean,
        imdbId: String?,
        tmdbId: String?,
        refUrl: String,
        refCues: List<Pair<Long, Long>>
    ): VerifiedSubFetchResult? {
        if (refCues.size < 8) return null
        val epNum = if (isMovie) null else parseEpNum(epNo)

        data class CandidateEval(
            val ext: String,
            val text: String,
            val provider: String,
            val assessment: SyncAssessment
        )

        var best: CandidateEval? = null
        fun consider(ext: String, text: String, provider: String): Boolean {
            val extCues = extractSyncCues(text)
            val assessment = assessSync(extCues, refCues) ?: SyncAssessment(null, "", 0f, 0f, false)
            val isStrong = assessment.verifiedMatch && assessment.hitRate >= 0.34f && assessment.snr >= 1.70f
            val prev = best
            if (prev == null ||
                compareValuesBy(
                    assessment,
                    prev.assessment,
                    { it.verifiedMatch },
                    { (it.hitRate * 100f).toInt() },
                    { (it.snr * 100f).toInt() }
                ) > 0
            ) {
                best = CandidateEval(ext, text, provider, assessment)
            }
            return isStrong
        }

        var strongFound = false
        val subdlEntries = runCatching {
            querySubdlRanked(
                title = meta.cleanTitle,
                season = meta.season,
                epNo = epNo,
                isMovie = isMovie,
                imdbId = imdbId,
                titleAliases = titleAliases,
                partNumber = meta.partNumber,
                isFinalSeason = meta.isFinalSeason,
                seasonPartContext = meta.seasonPartContext,
                tmdbId = tmdbId
            )
        }.getOrDefault(emptyList())
        for ((_, dlUrl) in subdlEntries.take(4)) {
            val bytes = runCatching { HttpClient.getBytes(dlUrl, timeoutSec = 15) }.getOrNull() ?: continue
            for (payload in extractSubPayloadCandidates(bytes, epNum, meta.season, meta.partNumber)) {
                if (consider(payload.first, payload.second, "SubDL")) {
                    strongFound = true
                    break
                }
            }
            if (strongFound) break
        }

        if (!strongFound && SUBSOURCE_API_KEY.isNotBlank()) {
            val ssHeaders = mapOf("X-API-Key" to SUBSOURCE_API_KEY, "Accept" to "application/json")
            val ssEntries = runCatching {
                querySubsourceRanked(
                    title = meta.cleanTitle,
                    season = meta.season,
                    epNo = epNo,
                    isMovie = isMovie,
                    imdbId = imdbId,
                    titleAliases = titleAliases,
                    partNumber = meta.partNumber,
                    isFinalSeason = meta.isFinalSeason
                )
            }.getOrDefault(emptyList())
            for ((_, dlUrl) in ssEntries.take(3)) {
                val bytes = runCatching { HttpClient.getBytes(dlUrl, ssHeaders, timeoutSec = 15) }.getOrNull() ?: continue
                for (payload in extractSubPayloadCandidates(bytes, epNum, meta.season, meta.partNumber)) {
                    if (consider(payload.first, payload.second, "SubSource")) {
                        strongFound = true
                        break
                    }
                }
                if (strongFound) break
            }
        }

        if (!strongFound && OPENSUBTITLES_API_KEY.isNotBlank()) {
            val osPayload = runCatching {
                fetchOpenSubtitles(
                    title = meta.cleanTitle,
                    season = meta.season,
                    epNo = epNo,
                    isMovie = isMovie,
                    imdbId = imdbId,
                    titleAliases = titleAliases,
                    partNumber = meta.partNumber,
                    isFinalSeason = meta.isFinalSeason
                )
            }.getOrNull()
            if (osPayload != null) {
                consider(osPayload.first, osPayload.second, "OpenSubtitles")
            }
        }

        val chosen = best ?: return null
        val rawFile = File(store.subsCacheDir, "ext3_${meta.extKey}.${chosen.ext}")
        store.writeAtomic(rawFile, chosen.text)
        if (chosen.assessment.verifiedMatch) {
            val (finalPath, note) = applyAndCacheSyncWithAssessment(store, rawFile, chosen.ext, chosen.text, refUrl, chosen.assessment)
            return VerifiedSubFetchResult(finalPath, chosen.provider, note, true)
        }
        return VerifiedSubFetchResult(rawFile.absolutePath, chosen.provider, "", false)
    }

    // --- Full resolution chain ---
    suspend fun resolveFull(
        store: Store,
        animeTitle: String,
        epNo: String,
        mode: WatchMode,
        candidate: StreamCandidate,
        allCandidates: List<StreamCandidate>,
        settings: AppSettings,
        mediaKind: MediaKind = MediaKind.Anime,
        imdbId: String? = null,
        titleAliases: List<String> = emptyList(),
        tmdbId: String? = null
    ): ResolvedSubtitle {
        val enSource = findEnglishSubSource(candidate, allCandidates)
        val refSyncSource = findReferenceSyncSource(candidate, allCandidates)

        if (mode == WatchMode.Dub) {
            val s = candidate.subtitle
            if (s is RawSubtitleRef.NativeArabic) {
                val nativeFile = fetchAndCacheNativeSub(store, s.url, candidate.referer, candidate.origin)
                if (nativeFile != null) {
                    return ResolvedSubtitle.LocalExternalArabic(nativeFile.absolutePath, "Stream AR")
                }
            }
            return ResolvedSubtitle.None
        }
        if (candidate.subtitle is RawSubtitleRef.NativeArabic) {
            val nativeFile = fetchAndCacheNativeSub(store, candidate.subtitle.url, candidate.referer, candidate.origin)
            if (nativeFile != null) {
                if (settings.autoSubSync && refSyncSource != null) {
                    val (finalPath, note) = maybeAutoSyncExternal(store, nativeFile, refSyncSource)
                    return ResolvedSubtitle.LocalExternalArabic(finalPath, "Stream AR", note)
                }
                val manualNote = if (!settings.autoSubSync) {
                    "Manual (%+.2fs)".format(java.util.Locale.US, settings.defaultSubDelaySecs)
                } else ""
                return ResolvedSubtitle.LocalExternalArabic(nativeFile.absolutePath, "Stream AR", manualNote)
            }
        }

        val titleMeta = resolveTitleMeta(animeTitle, epNo, mediaKind, titleAliases)
        val cleanTitle = titleMeta.cleanTitle
        val season = titleMeta.season
        val extKey = titleMeta.extKey
        val isMovie = mediaKind == MediaKind.Movie

        suspend fun translateEnglishSource(): ResolvedSubtitle? {
            val (enUrl, enRef, enOrig) = enSource ?: return null
            val enKey = sha256Hex(enUrl)
            for (ext in listOf("ass", "srt", "vtt")) {
                val f = File(store.subsCacheDir, "$enKey.$ext")
                if (f.exists() && f.length() > 20L) {
                    return ResolvedSubtitle.LocalAutoTranslatedArabic(f.absolutePath)
                }
            }
            val rawRef = runCatching { downloadSubtitleText(enUrl, enRef, enOrig) }.getOrNull()
            if (!rawRef.isNullOrBlank()) {
                val ext = detectSubFormat(rawRef, enUrl)
                val translated = runCatching { translateSubtitleContent(rawRef, ext, "ar") }.getOrNull()
                if (!translated.isNullOrBlank()) {
                    val outFile = File(store.subsCacheDir, "$enKey.$ext")
                    store.writeAtomic(outFile, translated)
                    return ResolvedSubtitle.LocalAutoTranslatedArabic(outFile.absolutePath)
                }
            }
            return null
        }

        var externalApiQueried = false
        if (settings.autoSubSync && refSyncSource != null) {
            val (refUrl, refReferer, refOrigin) = refSyncSource
            val refText = runCatching { downloadSubtitleText(refUrl, refReferer, refOrigin) }.getOrNull()
            val refCues = refText?.let { extractSyncCues(it) }.orEmpty()
            if (refCues.size >= 8) {
                var unverifiedFallback: Pair<String, String>? = null
                for (ext in listOf("ass", "srt", "vtt")) {
                    val f = File(store.subsCacheDir, "ext3_$extKey.$ext")
                    if (f.exists() && f.length() > 20L) {
                        val synced = findSyncedCache(store, f, refUrl)
                        if (synced != null) {
                            val note = File("${synced.absolutePath}.syncmeta").takeIf { it.exists() }?.readText()?.trim().orEmpty()
                            return ResolvedSubtitle.LocalExternalArabic(synced.absolutePath, "Cached", note)
                        }
                        val cachedText = runCatching { decodeSubtitleBytes(f.readBytes()) }.getOrNull()
                        if (cachedText != null) {
                            val assessment = assessSync(extractSyncCues(cachedText), refCues)
                            if (assessment != null && assessment.verifiedMatch) {
                                val (finalPath, note) = applyAndCacheSyncWithAssessment(store, f, ext, cachedText, refUrl, assessment)
                                return ResolvedSubtitle.LocalExternalArabic(finalPath, "Cached", note)
                            }
                        }
                        unverifiedFallback = f.absolutePath to "Cached"
                        break
                    }
                }

                if (unverifiedFallback == null) {
                    externalApiQueried = true
                    val verifiedRes = fetchVerifiedExternalSubAr(
                        store, titleMeta, titleAliases, epNo, isMovie, imdbId, tmdbId, refUrl, refCues
                    )
                    if (verifiedRes != null) {
                        if (verifiedRes.verifiedMatch) {
                            return ResolvedSubtitle.LocalExternalArabic(verifiedRes.path, verifiedRes.provider, verifiedRes.syncNote)
                        }
                        unverifiedFallback = verifiedRes.path to verifiedRes.provider
                    }
                }

                translateEnglishSource()?.let { return it }

                if (unverifiedFallback != null) {
                    return ResolvedSubtitle.LocalExternalArabic(unverifiedFallback.first, unverifiedFallback.second, "")
                }
            }
        }

        // 1. Cached external Arabic sub (no ref sync or autoSubSync disabled)
        var cachedExtFile: File? = null
        var providerName = "External"
        for (ext in listOf("ass", "srt", "vtt")) {
            val f = File(store.subsCacheDir, "ext3_$extKey.$ext")
            if (f.exists() && f.length() > 20L) {
                cachedExtFile = f
                providerName = "Cached"
                break
            }
        }

        // 2. External providers: SubDL (#1) -> SubSource -> OpenSubtitles (only if not already queried in this resolution pass)
        if (cachedExtFile == null && !externalApiQueried) {
            val subdl = runCatching {
                fetchSubdl(
                    cleanTitle, season, epNo, isMovie, imdbId, titleAliases,
                    titleMeta.partNumber, titleMeta.isFinalSeason, titleMeta.seasonPartContext, tmdbId
                )
            }.getOrNull()
            if (subdl != null) {
                val f = File(store.subsCacheDir, "ext3_$extKey.${subdl.first}")
                store.writeAtomic(f, subdl.second)
                cachedExtFile = f
                providerName = "SubDL"
            }
        }
        if (cachedExtFile == null && !externalApiQueried) {
            val subsource = runCatching {
                fetchSubsource(
                    cleanTitle, season, epNo, isMovie, imdbId, titleAliases,
                    titleMeta.partNumber, titleMeta.isFinalSeason
                )
            }.getOrNull()
            if (subsource != null) {
                val f = File(store.subsCacheDir, "ext3_$extKey.${subsource.first}")
                store.writeAtomic(f, subsource.second)
                cachedExtFile = f
                providerName = "SubSource"
            }
        }
        if (cachedExtFile == null && !externalApiQueried) {
            val os = runCatching {
                fetchOpenSubtitles(
                    cleanTitle, season, epNo, isMovie, imdbId, titleAliases,
                    titleMeta.partNumber, titleMeta.isFinalSeason
                )
            }.getOrNull()
            if (os != null) {
                val f = File(store.subsCacheDir, "ext3_$extKey.${os.first}")
                store.writeAtomic(f, os.second)
                cachedExtFile = f
                providerName = "OpenSubtitles"
            }
        }

        if (cachedExtFile != null) {
            if (settings.autoSubSync && refSyncSource != null) {
                val (finalPath, note) = maybeAutoSyncExternal(store, cachedExtFile, refSyncSource)
                return ResolvedSubtitle.LocalExternalArabic(finalPath, providerName, note)
            }
            val manualNote = if (!settings.autoSubSync) {
                "Manual (%+.2fs)".format(java.util.Locale.US, settings.defaultSubDelaySecs)
            } else ""
            return ResolvedSubtitle.LocalExternalArabic(cachedExtFile.absolutePath, providerName, manualNote)
        }

        // 3. Auto-translate English stream subtitle via Google GTX
        translateEnglishSource()?.let { return it }

        return ResolvedSubtitle.None
    }

    private fun findSyncedCache(store: Store, extFile: File, refUrl: String?): File? {
        if (refUrl.isNullOrBlank()) return null
        val refHash = sha256Hex(refUrl).take(12)
        val stem = extFile.nameWithoutExtension
        val ext = extFile.extension
        val synced = File(store.subsCacheDir, "${stem}_sync3_$refHash.$ext")
        return if (synced.exists() && synced.length() > 20L) synced else null
    }

    fun clearCachedSubtitles(store: Store, animeTitle: String, epNo: String, mediaKind: MediaKind) {
        val (_, _, extKey) = extSubCacheKey(animeTitle, epNo, mediaKind)
        val newPrefix = "ext3_$extKey"
        val legacyPrefix = "ext_$extKey"
        store.subsCacheDir.listFiles()?.forEach { f ->
            if (f.name.startsWith(newPrefix) || f.name.startsWith(legacyPrefix)) {
                runCatching { f.delete() }
            }
        }
    }

    fun loadCuesForResolved(resolved: ResolvedSubtitle, referer: String = "", origin: String = ""): List<TimedCue> {
        val text = when (resolved) {
            ResolvedSubtitle.None -> return emptyList()
            is ResolvedSubtitle.RemoteNativeArabic -> runCatching { downloadSubtitleText(resolved.url, referer, origin) }.getOrNull() ?: return emptyList()
            is ResolvedSubtitle.LocalExternalArabic -> runCatching { decodeSubtitleBytes(File(resolved.path).readBytes()) }.getOrNull() ?: return emptyList()
            is ResolvedSubtitle.LocalAutoTranslatedArabic -> runCatching { decodeSubtitleBytes(File(resolved.path).readBytes()) }.getOrNull() ?: return emptyList()
        }
        return parseTimedCues(text)
    }

    fun downloadSubtitleText(url: String, referer: String = "", origin: String = ""): String {
        val headers = buildMap {
            if (referer.isNotBlank()) put("Referer", referer)
            if (origin.isNotBlank()) put("Origin", origin)
        }
        val bytes = HttpClient.getBytes(url, headers, timeoutSec = 15)
        val txt = decodeSubtitleBytes(bytes)
        // Handle HLS segmented WebVTT playlists (#EXTM3U)
        if (txt.trimStart().startsWith("#EXTM3U")) {
            val segUrls = txt.lineSequence()
                .map { it.trim() }
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .map { MiruroClient.resolveM3u8Url(url, it) }
                .toList()
            val merged = StringBuilder("WEBVTT")
            var fetchedAny = false
            for (segUrl in segUrls) {
                val segTxt = runCatching { decodeSubtitleBytes(HttpClient.getBytes(segUrl, headers, timeoutSec = 10)) }.getOrNull() ?: continue
                val normalizedSeg = segTxt.replace("\r\n", "\n").replace("\r", "\n")
                val body = normalizedSeg.replace(Regex("""^\uFEFF?WEBVTT[^\n]*\n?"""), "").trim()
                if (body.isNotBlank()) {
                    merged.append("\n\n").append(body)
                    fetchedAny = true
                }
            }
            return if (fetchedAny) merged.append("\n").toString() else txt
        }
        return txt
    }

    // --- Title / Season / Part parser ---
    private fun wordToOrdinal(word: String): Int? = when (word.trim().lowercase()) {
        "first", "1st", "i", "1" -> 1
        "second", "2nd", "ii", "2" -> 2
        "third", "3rd", "iii", "3" -> 3
        "fourth", "4th", "iv", "4" -> 4
        "fifth", "5th", "v", "5" -> 5
        else -> word.trim().toIntOrNull()
    }

    internal fun parseTitleSeasonPart(rawTitle: String): ParsedMediaTitle {
        var t = rawTitle.replace(Regex("""\s*\(\s*\d+\s*episodes?\s*\)\s*$""", RegexOption.IGNORE_CASE), "").trim()
        var season: Int? = null
        var part: Int? = null
        var isFinalSeason = false
        val ctxTokens = mutableListOf<String>()

        val seasonPatterns = listOf(
            Regex("""(?i)\bSeason\s+(\d+)\b"""),
            Regex("""(?i)\b(\d+)(?:st|nd|rd|th)\s+Season\b"""),
            Regex("""(?i)\b(First|Second|Third|Fourth|Fifth)\s+Season\b"""),
            Regex("""(?i)\bS(\d{1,2})\b""")
        )
        for (p in seasonPatterns) {
            val m = p.find(t)
            if (m != null) {
                season = wordToOrdinal(m.groupValues[1])
                t = (t.substring(0, m.range.first) + " " + t.substring(m.range.last + 1)).trim()
                if (season != null) ctxTokens.add("Season $season")
                break
            }
        }

        val finalSeasonRe = Regex("""(?i)\b(?:The\s+)?Final\s+Season\b""")
        finalSeasonRe.find(t)?.let { m ->
            isFinalSeason = true
            t = (t.substring(0, m.range.first) + " " + t.substring(m.range.last + 1)).trim()
            ctxTokens.add("Final Season")
        }

        val finalChaptersRe = Regex("""(?i)\b(?:The\s+)?Final\s+Chapters?\b""")
        finalChaptersRe.find(t)?.let { m ->
            isFinalSeason = true
            if (part == null) part = 3
            t = (t.substring(0, m.range.first) + " " + t.substring(m.range.last + 1)).trim()
            ctxTokens.add("Final Chapters")
        }

        val partPatterns = listOf(
            Regex("""(?i)\b(?:Part|Pt\.?)\s*(\d+|I{1,3}|IV)\b"""),
            Regex("""(?i)\bCour\s*(\d+)\b"""),
            Regex("""(?i)\b(\d+)(?:st|nd|rd|th)\s+Cour\b"""),
            Regex("""(?i)\b(First|Second|Third)\s+Cour\b"""),
            Regex("""(?i)\bP([1-4])\b""")
        )
        for (p in partPatterns) {
            val m = p.find(t)
            if (m != null) {
                part = wordToOrdinal(m.groupValues[1])
                t = (t.substring(0, m.range.first) + " " + t.substring(m.range.last + 1)).trim()
                if (part != null) ctxTokens.add("Part $part")
                break
            }
        }

        if (season == null && !isFinalSeason) {
            val romanEndRe = Regex("""\s+(II|III|IV|V)$""")
            romanEndRe.find(t.trim())?.let { m ->
                season = wordToOrdinal(m.groupValues[1])
                val trimmed = t.trim()
                t = trimmed.substring(0, m.range.first).trim()
                if (season != null) ctxTokens.add("Season $season")
            }
        }

        t = t.trim(':', '-', '–', '—', ' ', '\t', '\r', '\n').replace(Regex("""\s+"""), " ").trim()
        val ctx = ctxTokens.joinToString(" ").takeIf { it.isNotBlank() }
        return ParsedMediaTitle(
            baseTitle = t,
            seasonNumber = season,
            partNumber = part,
            isFinalSeason = isFinalSeason,
            seasonPartContext = ctx
        )
    }

    fun parseTitleSeason(rawTitle: String): Pair<String, Int?> {
        val p = parseTitleSeasonPart(rawTitle)
        return p.baseTitle to p.seasonNumber
    }

    internal fun parseEpNum(epNo: String): Int? =
        CinemaClient.parseSeasonEpisodeToken(epNo)?.second
            ?: Regex("""^\s*(\d+)""").find(epNo)?.groupValues?.get(1)?.toIntOrNull()

    private fun streamingReleaseScore(rel: String): Int {
        val lower = rel.lowercase()
        if (lower.isBlank()) return 0
        if (
            "cam" in lower || "hdcam" in lower || "hdts" in lower ||
            "telesync" in lower || "workprint" in lower ||
            Regex("""(?i)\b(?:ts|scr|screener)\b""").containsMatchIn(lower)
        ) {
            return -6
        }
        if (
            "web-dl" in lower || "webdl" in lower || "webrip" in lower ||
            "web.dl" in lower || "nf." in lower || ".nf." in lower ||
            "netflix" in lower || "amzn" in lower || "amazon" in lower ||
            "dsnp" in lower || "atvp" in lower || "hmax" in lower ||
            "pcok" in lower || "hulu" in lower || "subsplease" in lower ||
            "erai-raws" in lower || Regex("""(?i)\bweb\b""").containsMatchIn(lower)
        ) {
            return 3
        }
        if ("hdtv" in lower || "pdtv" in lower || "dvdrip" in lower || "tvrip" in lower) {
            return -2
        }
        return 0
    }

    private fun titleMatchScoreText(haystack: String, title: String): Int {
        val hay = haystack.lowercase()
        if (hay.isBlank() || title.isBlank()) return 0
        val hayWords = hay.replace(Regex("""[^a-z0-9]+"""), " ").split(' ').filter { it.isNotBlank() }.toSet()
        val allTitleWords = title.lowercase().replace(Regex("""[^a-z0-9]+"""), " ").split(' ').filter { it.isNotBlank() }
        val titleWords = allTitleWords.filter { it.length >= 3 }.ifEmpty { allTitleWords }
        if (titleWords.isEmpty()) return 0
        val hits = titleWords.count { it in hayWords }
        return when {
            hits == titleWords.size -> 2
            hits > 0 && (titleWords.size <= 2 || hits * 2 >= titleWords.size) -> 1
            else -> 0
        }
    }

    private fun subdlTitleScoreWithAliases(o: JSONObject, showName: String, aliases: List<String>): Int {
        val rel = o.optCleanString("release_name") + " " + o.optCleanString("name")
        val combined = if (showName.isBlank()) rel else "$rel $showName"
        return aliases.maxOfOrNull { titleMatchScoreText(combined, it) } ?: 0
    }

    private fun jsonDoubleScaled(o: JSONObject, vararg keys: String, scale: Double = 1.0): Long {
        for (k in keys) {
            if (!o.has(k) || o.isNull(k)) continue
            val v = o.opt(k)
            val d = when (v) {
                is Number -> v.toDouble()
                is String -> v.trim().toDoubleOrNull()
                else -> null
            }
            if (d != null && !d.isNaN()) return kotlin.math.round(d * scale).toLong()
        }
        return 0L
    }

    private fun subdlRatingScore(o: JSONObject): Long = jsonDoubleScaled(o, "rating", "score", scale = 100.0)
    private fun subdlVotesScore(o: JSONObject): Long = jsonDoubleScaled(o, "votes", "upvotes", "positive_votes", "likes")
    private fun subdlDownloadsScore(o: JSONObject): Long = jsonDoubleScaled(o, "downloads", "download_count")

    private fun subsourceRatingNet(o: JSONObject): Long {
        val ratingObj = o.optJSONObject("rating")
        if (ratingObj != null) {
            val g = jsonDoubleScaled(ratingObj, "good", "up")
            val b = jsonDoubleScaled(ratingObj, "bad", "down")
            return g - b
        }
        return jsonDoubleScaled(o, "rating", scale = 100.0)
    }

    private fun subsourceGoodVotes(o: JSONObject): Long {
        val ratingObj = o.optJSONObject("rating") ?: return 0L
        return jsonDoubleScaled(ratingObj, "good", "up")
    }

    private fun subsourceDownloadsScore(o: JSONObject): Long = jsonDoubleScaled(o, "downloads", "downloadCount")

    // --- SubDL ---
    internal fun querySubdlRanked(
        title: String,
        season: Int?,
        epNo: String,
        isMovie: Boolean = false,
        imdbId: String? = null,
        titleAliases: List<String> = emptyList(),
        partNumber: Int? = null,
        isFinalSeason: Boolean = false,
        seasonPartContext: String? = null,
        tmdbId: String? = null
    ): List<Pair<String, String>> {
        if (SUBDL_API_KEY.isBlank()) return emptyList()
        val epNum = if (isMovie) null else parseEpNum(epNo)
        val allAliases = buildList {
            val seen = hashSetOf<String>()
            for (cand in listOf(title) + titleAliases) {
                val clean = parseTitleSeason(cand).first.trim()
                if (clean.isNotEmpty() && seen.add(clean.lowercase())) add(clean)
            }
            if (isEmpty() && title.isNotBlank()) add(title.trim())
        }

        fun buildUrl(
            qName: String,
            withSeason: Boolean,
            typeTv: Boolean,
            useImdb: Boolean,
            useTmdb: Boolean = false,
            withEpisode: Boolean = true
        ): String = buildString {
            val encTitle = URLEncoder.encode(qName, "UTF-8").replace("+", "%20")
            val encKey = URLEncoder.encode(SUBDL_API_KEY, "UTF-8")
            append("https://api.subdl.com/api/v1/subtitles?api_key=$encKey")
            if (useImdb && !imdbId.isNullOrBlank()) {
                append("&imdb_id=${URLEncoder.encode(imdbId, "UTF-8")}")
            } else if (useTmdb && !tmdbId.isNullOrBlank()) {
                append("&tmdb_id=${URLEncoder.encode(tmdbId, "UTF-8")}")
            } else {
                append("&film_name=$encTitle")
            }
            append("&languages=AR&subs_per_page=30")
            if (isMovie) append("&type=movie") else if (typeTv) append("&type=tv")
            if (!isMovie && withSeason && season != null) append("&season_number=$season")
            if (!isMovie && withEpisode && epNum != null) append("&episode_number=$epNum")
        }

        fun querySubsAndResults(url: String): Pair<List<JSONObject>, Map<Long, Pair<String, String>>> {
            val txt = runCatching { HttpClient.getText(url, timeoutSec = 12) }.getOrNull() ?: return emptyList<JSONObject>() to emptyMap()
            val root = runCatching { JSONObject(txt) }.getOrNull() ?: return emptyList<JSONObject>() to emptyMap()
            val arr = root.optJSONArray("subtitles")
            val subs = if (arr != null) (0 until arr.length()).mapNotNull { arr.optJSONObject(it) } else emptyList()
            val resMap = mutableMapOf<Long, Pair<String, String>>()
            root.optJSONArray("results")?.let { resArr ->
                for (i in 0 until resArr.length()) {
                    val r = resArr.optJSONObject(i) ?: continue
                    val sdId = r.optLong("sd_id", -1L)
                    if (sdId >= 0L) {
                        resMap[sdId] = r.optCleanString("name") to r.optCleanString("imdb_id")
                    }
                }
            }
            return subs to resMap
        }

        fun filterAndSort(subs: List<JSONObject>, resMap: Map<Long, Pair<String, String>>): List<JSONObject> =
            filterAndSortSubdlEntries(
                subs = subs,
                resMap = resMap,
                allAliases = allAliases,
                season = season,
                partNumber = partNumber,
                isFinalSeason = isFinalSeason,
                epNum = epNum,
                isMovie = isMovie,
                imdbId = imdbId
            )

        val primaryQ = allAliases.firstOrNull() ?: title
        val hasImdb = !imdbId.isNullOrBlank()
        val hasTmdb = !tmdbId.isNullOrBlank()
        val mergedSubs = mutableListOf<JSONObject>()
        val mergedRes = mutableMapOf<Long, Pair<String, String>>()
        val seenSubUrls = hashSetOf<String>()
        fun absorb(pair: Pair<List<JSONObject>, Map<Long, Pair<String, String>>>) {
            mergedRes.putAll(pair.second)
            for (s in pair.first) {
                val key = s.optCleanString("url").ifBlank { s.toString() }
                if (seenSubUrls.add(key)) mergedSubs.add(s)
            }
        }

        if (hasImdb) {
            absorb(querySubsAndResults(buildUrl(primaryQ, !isMovie, !isMovie, useImdb = true)))
        }
        if (mergedSubs.isEmpty() && hasTmdb) {
            absorb(querySubsAndResults(buildUrl(primaryQ, !isMovie, !isMovie, useImdb = false, useTmdb = true)))
        }
        if (mergedSubs.isEmpty()) {
            absorb(querySubsAndResults(buildUrl(primaryQ, !isMovie, !isMovie, useImdb = false)))
        }
        if (!isMovie && (partNumber != null && partNumber >= 2 || isFinalSeason)) {
            // Multi-part anime seasons often use continuous episode numbers (13..24) or full-season packs,
            // so also query without episode_number lock and merge.
            absorb(querySubsAndResults(buildUrl(primaryQ, season != null, true, useImdb = hasImdb, useTmdb = !hasImdb && hasTmdb, withEpisode = false)))
            if (isFinalSeason && season == null) {
                val ctxQ = "$primaryQ ${seasonPartContext ?: "Final Season"}".trim()
                absorb(querySubsAndResults(buildUrl(ctxQ, false, true, useImdb = false, withEpisode = false)))
            }
        }

        var ranked = filterAndSort(mergedSubs, mergedRes)
        if (ranked.isEmpty() && !isMovie && season != null) {
            absorb(querySubsAndResults(buildUrl(primaryQ, false, true, useImdb = false)))
            ranked = filterAndSort(mergedSubs, mergedRes)
        }
        if (ranked.isEmpty() && !isMovie && season == null) {
            absorb(querySubsAndResults(buildUrl(primaryQ, false, false, useImdb = false)))
            ranked = filterAndSort(mergedSubs, mergedRes)
        }
        if (ranked.isEmpty() && allAliases.size > 1) {
            absorb(querySubsAndResults(buildUrl(allAliases[1], !isMovie, !isMovie, useImdb = false, withEpisode = partNumber == null || partNumber < 2)))
            ranked = filterAndSort(mergedSubs, mergedRes)
        }

        return ranked.mapNotNull { e ->
            val rawUrl = e.optCleanString("url")
            if (rawUrl.isBlank()) return@mapNotNull null
            val dlUrl = when {
                rawUrl.startsWith("http") -> rawUrl
                rawUrl.startsWith("/") -> "https://dl.subdl.com$rawUrl"
                else -> "https://dl.subdl.com/$rawUrl"
            }
            var label = e.optCleanString("release_name")
                .ifBlank { e.optCleanString("name") }
                .ifBlank { "Arabic Subtitle" }
            if (partNumber != null) {
                val sdId = if (e.has("sd_id") && !e.isNull("sd_id")) e.optLong("sd_id", -1L) else -1L
                val showName = mergedRes[sdId]?.first.orEmpty()
                val relText = "${e.optCleanString("release_name")} ${e.optCleanString("name")} $showName"
                val entryPart = extractExplicitPart(relText)
                val epFrom = if (e.isNull("episode_from")) null else e.optInt("episode_from", -1).takeIf { it > 0 }
                val epTo = if (e.isNull("episode_to")) null else e.optInt("episode_to", -1).takeIf { it > 0 }
                if (entryPart == null && isCompleteSeasonPack(relText, epFrom, epTo) && !label.contains("pack", ignoreCase = true)) {
                    label = "$label · Full Season Pack"
                }
            }
            label to dlUrl
        }
    }

    internal fun filterAndSortSubdlEntries(
        subs: List<JSONObject>,
        resMap: Map<Long, Pair<String, String>>,
        allAliases: List<String>,
        season: Int?,
        partNumber: Int?,
        isFinalSeason: Boolean,
        epNum: Int?,
        isMovie: Boolean,
        imdbId: String?
    ): List<JSONObject> {
        return subs.filter { e ->
            if (!subdlMatchesEp(e, epNum, partNumber)) return@filter false
            val sdId = if (e.has("sd_id") && !e.isNull("sd_id")) e.optLong("sd_id", -1L) else -1L
            val (showName, showImdb) = resMap[sdId] ?: ("" to "")
            if (subdlSeasonPartRankStrict(e, showName, season, partNumber, isFinalSeason, epNum, isMovie) < 0) return@filter false
            val imdbMatched = !imdbId.isNullOrBlank() && showImdb.equals(imdbId, ignoreCase = true)
            imdbMatched || subdlTitleScoreWithAliases(e, showName, allAliases) > 0
        }.sortedWith(
            compareByDescending<JSONObject> { e ->
                val sdId = if (e.has("sd_id") && !e.isNull("sd_id")) e.optLong("sd_id", -1L) else -1L
                val showName = resMap[sdId]?.first.orEmpty()
                subdlTitleScoreWithAliases(e, showName, allAliases)
            }
                .thenByDescending { e ->
                    val sdId = if (e.has("sd_id") && !e.isNull("sd_id")) e.optLong("sd_id", -1L) else -1L
                    val showName = resMap[sdId]?.first.orEmpty()
                    subdlSeasonPartRankStrict(e, showName, season, partNumber, isFinalSeason, epNum, isMovie)
                }
                .thenByDescending { subdlExactEp(it, epNum) }
                .thenByDescending { subdlRatingScore(it) }
                .thenByDescending { subdlVotesScore(it) }
                .thenByDescending { subdlDownloadsScore(it) }
                .thenByDescending { !it.optBoolean("hi", false) }
                .thenByDescending {
                    streamingReleaseScore(it.optCleanString("release_name").ifBlank { it.optCleanString("name") })
                }
        )
    }

    private fun fetchSubdl(
        title: String,
        season: Int?,
        epNo: String,
        isMovie: Boolean = false,
        imdbId: String? = null,
        titleAliases: List<String> = emptyList(),
        partNumber: Int? = null,
        isFinalSeason: Boolean = false,
        seasonPartContext: String? = null,
        tmdbId: String? = null
    ): Pair<String, String>? {
        val epNum = if (isMovie) null else parseEpNum(epNo)
        for ((_, dlUrl) in querySubdlRanked(title, season, epNo, isMovie, imdbId, titleAliases, partNumber, isFinalSeason, seasonPartContext, tmdbId).take(5)) {
            val bytes = runCatching { HttpClient.getBytes(dlUrl, timeoutSec = 15) }.getOrNull() ?: continue
            val payload = extractSubPayload(bytes, epNum, season, partNumber)
            if (payload != null) return payload
        }
        return null
    }

    private fun subdlSeasonPartRankStrict(
        o: JSONObject,
        showName: String,
        season: Int?,
        partNumber: Int?,
        isFinalSeason: Boolean,
        epNum: Int?,
        isMovie: Boolean
    ): Int {
        val rel = "${o.optCleanString("release_name")} ${o.optCleanString("name")} ${o.optCleanString("commentary")}".trim()
        val combined = "$rel $showName".trim()
        val jsonS = if (o.isNull("season")) null else o.optInt("season", -1).takeIf { it > 0 }
        val textS = extractExplicitSeasonFromRelease(rel) ?: extractExplicitSeasonFromRelease(showName)

        var seasonScore = 0
        if (season != null) {
            if (jsonS != null && jsonS != season) return -1
            if (textS != null && textS != season) return -1
            seasonScore = when {
                jsonS == season || textS == season -> 30
                season == 1 -> 10
                else -> 0
            }
        } else if (isFinalSeason) {
            if (jsonS == 1 || textS == 1) return -1
            val finalHit = isFinalSeasonText(combined)
            seasonScore = when {
                finalHit -> 30
                (jsonS ?: textS ?: 0) > 1 -> 20
                else -> 0
            }
        } else if (!isMovie && epNum != null && epNum <= 26) {
            if ((jsonS != null && jsonS > 1) || (textS != null && textS > 1)) return -1
        }

        var partScore = 0
        if (partNumber != null) {
            val entryPart = extractExplicitPart(rel) ?: extractExplicitPart(showName)
            if (entryPart != null && entryPart != partNumber) return -1
            val epFrom = if (o.isNull("episode_from")) null else o.optInt("episode_from", -1).takeIf { it > 0 }
            val epTo = if (o.isNull("episode_to")) null else o.optInt("episode_to", -1).takeIf { it > 0 }
            val fullPack = isCompleteSeasonPack(combined, epFrom, epTo)
            partScore = when {
                entryPart == partNumber -> 30
                fullPack -> 10
                partNumber == 1 -> 15
                else -> 0
            }
        }
        return seasonScore + partScore
    }

    private fun subdlMatchesEp(o: JSONObject, epNum: Int?, partNumber: Int? = null): Boolean {
        if (epNum == null) return true
        val from = if (o.isNull("episode_from")) null else o.optInt("episode_from", -1).takeIf { it > 0 }
        val to = if (o.isNull("episode_to")) null else o.optInt("episode_to", -1).takeIf { it > 0 }
        val ep = if (o.isNull("episode")) null else o.optInt("episode", -1).takeIf { it > 0 }
        val rel = o.optCleanString("release_name") + " " + o.optCleanString("name")
        if (from != null && to != null && to >= from) {
            if (epNum in from..to && !filenameExplicitlyOtherEpisode(rel, epNum)) return true
            if (partNumber != null && partNumber >= 2) {
                if (from > 1 && (from + epNum - 1) in from..to) return true
                if (from == 1 && to >= 20 && epNum <= 15) return true
            }
            return false
        }
        if (ep != null) return ep == epNum
        if (from != null) return from == epNum
        return !filenameExplicitlyOtherEpisode(rel, epNum)
    }

    private fun subdlExactEp(o: JSONObject, epNum: Int?): Int {
        if (epNum == null) return 1
        val from = if (o.isNull("episode_from")) null else o.optInt("episode_from", -1).takeIf { it > 0 }
        val to = if (o.isNull("episode_to")) null else o.optInt("episode_to", -1).takeIf { it > 0 }
        if (from == epNum && to == epNum) return 2
        val ep = if (o.isNull("episode")) null else o.optInt("episode", -1).takeIf { it > 0 }
        if (ep == epNum) return 2
        val rel = o.optCleanString("release_name") + " " + o.optCleanString("name")
        return if (filenameExplicitEpisodeMatch(rel, epNum)) 2 else if (filenameMatchesEpisode(rel, epNum)) 1 else 0
    }

    // --- SubSource ---
    private fun querySubsourceRanked(
        title: String,
        season: Int?,
        epNo: String,
        isMovie: Boolean = false,
        imdbId: String? = null,
        titleAliases: List<String> = emptyList(),
        partNumber: Int? = null,
        isFinalSeason: Boolean = false
    ): List<Pair<String, String>> {
        if (SUBSOURCE_API_KEY.isBlank()) return emptyList()
        val epNum = if (isMovie) null else parseEpNum(epNo)
        val headers = mapOf("X-API-Key" to SUBSOURCE_API_KEY, "Accept" to "application/json")
        val allAliases = buildList {
            val seen = hashSetOf<String>()
            for (cand in listOf(title) + titleAliases) {
                val clean = parseTitleSeasonPart(cand).baseTitle.trim()
                if (clean.isNotEmpty() && seen.add(clean.lowercase())) add(clean)
            }
            if (isEmpty() && title.isNotBlank()) add(title.trim())
        }

        fun searchMovies(qName: String): List<Pair<Int, String>> {
            val qTitle = URLEncoder.encode(qName, "UTF-8").replace("+", "%20")
            val searchTxt = runCatching {
                HttpClient.getText(
                    "https://api.subsource.net/api/v1/movies/search?searchType=text&q=$qTitle",
                    headers,
                    timeoutSec = 12
                )
            }.getOrNull() ?: return emptyList()
            val searchObj = runCatching { JSONObject(searchTxt) }.getOrNull() ?: return emptyList()
            val movies = searchObj.optJSONArray("data")
                ?: searchObj.optJSONArray("results")
                ?: searchObj.optJSONArray("found")
                ?: return emptyList()

            val rankedMovies = mutableListOf<Pair<Int, String>>()
            for (i in 0 until movies.length()) {
                val m = movies.optJSONObject(i) ?: continue
                val mTitle = m.optCleanString("title").ifBlank { m.optCleanString("name") }
                val normM = mTitle.lowercase().replace(Regex("""[^a-z0-9]"""), "")
                val type = m.optCleanString("type").lowercase()
                var score = 0
                var imdbMatched = false
                if (!imdbId.isNullOrBlank()) {
                    val mImdb = m.optCleanString("imdbId").ifBlank { m.optCleanString("imdb_id") }
                    if (mImdb.equals(imdbId, ignoreCase = true)) {
                        score += 15
                        imdbMatched = true
                    }
                }
                val bestAliasScore = allAliases.maxOfOrNull { alias ->
                    val normQ = alias.lowercase().replace(Regex("""[^a-z0-9]"""), "")
                    when {
                        normM.isNotEmpty() && normQ.isNotEmpty() && normM == normQ -> 10
                        normM.isNotEmpty() && normQ.isNotEmpty() && (normM.contains(normQ) || normQ.contains(normM)) -> 5
                        else -> titleMatchScoreText(mTitle, alias) * 2
                    }
                } ?: 0
                if (!imdbMatched && bestAliasScore == 0) continue
                score += bestAliasScore

                if (isMovie && type == "movie") score += 5
                else if (!isMovie && type in setOf("tvseries", "tv", "series", "anime")) {
                    score += 5
                    val ms = if (!m.isNull("season")) m.optInt("season", 0) else 0
                    val textS = extractExplicitSeasonFromRelease(mTitle)
                    if (season != null) {
                        val effectiveS = ms.takeIf { it > 0 } ?: textS
                        if (effectiveS != null) {
                            if (effectiveS == season) score += 12 else continue
                        }
                    } else if (isFinalSeason) {
                        if (ms == 1 || textS == 1) continue
                        if (isFinalSeasonText(mTitle)) score += 12
                    }
                    if (partNumber != null) {
                        val mp = extractExplicitPart(mTitle)
                        if (mp != null && mp != partNumber) continue
                        if (mp == partNumber) score += 10
                    }
                }
                val id = m.optCleanString("movieId").ifBlank { m.optCleanString("id") }
                if (id.isNotBlank()) rankedMovies.add(score to id)
            }
            rankedMovies.sortByDescending { it.first }
            return rankedMovies
        }

        fun querySubs(mid: String, withSeason: Boolean): List<JSONObject> {
            val url = buildString {
                append("https://api.subsource.net/api/v1/subtitles?movieId=${URLEncoder.encode(mid, "UTF-8")}&language=arabic")
                if (!isMovie && withSeason && season != null) append("&season=$season")
            }
            val txt = runCatching { HttpClient.getText(url, headers, timeoutSec = 12) }.getOrNull() ?: return emptyList()
            val obj = runCatching { JSONObject(txt) }.getOrNull() ?: return emptyList()
            val arr = obj.optJSONArray("data")
                ?: obj.optJSONArray("subtitles")
                ?: obj.optJSONArray("subs")
                ?: return emptyList()
            return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        }

        fun entryRel(o: JSONObject): String {
            val arrInfo = o.optJSONArray("releaseInfo")?.let { arr ->
                if (arr.length() > 0 && !arr.isNull(0)) arr.optString(0, "").takeIf { it != "null" }.orEmpty() else ""
            }.orEmpty()
            return o.optCleanString("releaseName")
                .ifBlank { arrInfo }
                .ifBlank { o.optCleanString("releaseInfo") }
                .ifBlank { o.optCleanString("title") }
        }

        fun subsourceSeasonPartRank(rn: String): Int {
            val textS = extractExplicitSeasonFromRelease(rn)
            var score = 0
            if (season != null) {
                if (textS != null && textS != season) return -1
                score += if (textS == season) 20 else if (season == 1) 8 else 0
            } else if (isFinalSeason) {
                if (textS == 1) return -1
                if (isFinalSeasonText(rn)) score += 20
                else if ((textS ?: 0) > 1) score += 12
            } else if (!isMovie && epNum != null && epNum <= 26) {
                if (textS != null && textS > 1) return -1
            }
            if (partNumber != null) {
                val entryPart = extractExplicitPart(rn)
                if (entryPart != null && entryPart != partNumber) return -1
                val fullPack = isCompleteSeasonPack(rn, null, null)
                score += when {
                    entryPart == partNumber -> 25
                    fullPack -> 8
                    partNumber == 1 -> 12
                    else -> 0
                }
            }
            return score
        }

        fun resolveFromRankedMovies(rankedMovies: List<Pair<Int, String>>): List<Pair<String, String>> {
            for ((_, mid) in rankedMovies.take(3)) {
                var subs = querySubs(mid, true)
                if (subs.isEmpty() && !isMovie && season != null) subs = querySubs(mid, false)
                if (subs.isEmpty()) continue

                val ranked = subs.filter { s ->
                    val rn = entryRel(s) + " " + s.optCleanString("commentary")
                    if (subsourceSeasonPartRank(rn) < 0) return@filter false
                    if (epNum == null) true else {
                        val lower = rn.lowercase()
                        val looksLikePack = isCompleteSeasonPack(lower, null, null) || (partNumber != null && partNumber >= 2)
                        looksLikePack || !filenameExplicitlyOtherEpisode(rn, epNum)
                    }
                }.sortedWith(
                    compareByDescending<JSONObject> { subsourceSeasonPartRank(entryRel(it) + " " + it.optCleanString("commentary")) }
                        .thenByDescending { if (epNum != null && filenameExplicitEpisodeMatch(entryRel(it), epNum)) 1 else 0 }
                        .thenByDescending { if (epNum != null && filenameMatchesEpisode(entryRel(it), epNum)) 1 else 0 }
                        .thenByDescending { subsourceRatingNet(it) }
                        .thenByDescending { subsourceGoodVotes(it) }
                        .thenByDescending { subsourceDownloadsScore(it) }
                        .thenByDescending { streamingReleaseScore(entryRel(it)) }
                )

                val mapped = ranked.mapNotNull { s ->
                    val sid = s.optCleanString("subtitleId").ifBlank { s.optCleanString("id") }
                    if (sid.isBlank()) return@mapNotNull null
                    val rel = entryRel(s)
                    var lbl = rel.ifBlank { "SubSource #$sid" }
                    if (partNumber != null && extractExplicitPart(rel) == null && isCompleteSeasonPack(rel, null, null) && !lbl.contains("pack", ignoreCase = true)) {
                        lbl = "$lbl · Full Season Pack"
                    }
                    lbl to "https://api.subsource.net/api/v1/subtitles/$sid/download"
                }
                if (mapped.isNotEmpty()) return mapped
            }
            return emptyList()
        }

        val primaryRes = resolveFromRankedMovies(searchMovies(allAliases.firstOrNull() ?: title))
        if (primaryRes.isNotEmpty()) return primaryRes
        if (allAliases.size > 1) {
            return resolveFromRankedMovies(searchMovies(allAliases[1]))
        }
        return emptyList()
    }

    private fun fetchSubsource(
        title: String,
        season: Int?,
        epNo: String,
        isMovie: Boolean = false,
        imdbId: String? = null,
        titleAliases: List<String> = emptyList(),
        partNumber: Int? = null,
        isFinalSeason: Boolean = false
    ): Pair<String, String>? {
        if (SUBSOURCE_API_KEY.isBlank()) return null
        val epNum = if (isMovie) null else parseEpNum(epNo)
        val headers = mapOf("X-API-Key" to SUBSOURCE_API_KEY, "Accept" to "application/json")
        for ((_, dlUrl) in querySubsourceRanked(title, season, epNo, isMovie, imdbId, titleAliases, partNumber, isFinalSeason).take(5)) {
            val bytes = runCatching {
                HttpClient.getBytes(dlUrl, headers, timeoutSec = 15)
            }.getOrNull() ?: continue
            val payload = extractSubPayload(bytes, epNum, season, partNumber)
            if (payload != null) return payload
        }
        return null
    }

    // --- OpenSubtitles ---
    private fun fetchOpenSubtitles(
        title: String,
        season: Int?,
        epNo: String,
        isMovie: Boolean = false,
        imdbId: String? = null,
        titleAliases: List<String> = emptyList(),
        partNumber: Int? = null,
        isFinalSeason: Boolean = false
    ): Pair<String, String>? {
        if (OPENSUBTITLES_API_KEY.isBlank()) return null
        val epNum = if (isMovie) null else parseEpNum(epNo)
        val allAliases = buildList {
            val seen = hashSetOf<String>()
            for (cand in listOf(title) + titleAliases) {
                val clean = parseTitleSeasonPart(cand).baseTitle.trim()
                if (clean.isNotEmpty() && seen.add(clean.lowercase())) add(clean)
            }
            if (isEmpty() && title.isNotBlank()) add(title.trim())
        }
        val headers = mapOf(
            "Api-Key" to OPENSUBTITLES_API_KEY,
            "Accept" to "application/json"
        )
        val imdbDigits = imdbId?.trim()?.removePrefix("tt")?.takeIf { s ->
            s.isNotEmpty() && s.all { it.isDigit() }
        }

        fun buildUrl(qName: String, withSeason: Boolean, useImdb: Boolean): String = buildString {
            if (useImdb && imdbDigits != null) {
                append("https://api.opensubtitles.com/api/v1/subtitles?imdb_id=$imdbDigits&languages=ar")
            } else {
                val enc = URLEncoder.encode(qName, "UTF-8").replace("+", "%20")
                append("https://api.opensubtitles.com/api/v1/subtitles?query=$enc&languages=ar")
            }
            if (isMovie) {
                append("&type=movie")
            } else {
                if (withSeason && season != null) append("&season_number=$season")
                if (epNum != null) append("&episode_number=$epNum")
            }
        }

        fun queryOs(url: String): List<JSONObject> {
            val txt = runCatching {
                HttpClient.getText(url, headers, timeoutSec = 12, userAgent = USER_AGENT_AR)
            }.getOrNull() ?: return emptyList()
            val arr = runCatching { JSONObject(txt).optJSONArray("data") }.getOrNull() ?: return emptyList()
            return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        }

        fun filterAndRank(items: List<JSONObject>): List<JSONObject> {
            return items.filter { item ->
                val attrs = item.optJSONObject("attributes")
                val rel = attrs?.optCleanString("release").orEmpty()
                val feat = attrs?.optJSONObject("feature_details")
                val featTitle = feat?.optCleanString("title")?.ifBlank { feat.optCleanString("movie_name") }.orEmpty()
                val combined = "$rel $featTitle".trim()
                if (imdbDigits == null) {
                    val tScore = allAliases.maxOfOrNull { titleMatchScoreText(combined, it) } ?: 0
                    if (tScore == 0) return@filter false
                }
                val featS = feat?.takeIf { !it.isNull("season_number") }?.optInt("season_number", -1)?.takeIf { it > 0 }
                val textS = extractExplicitSeasonFromRelease(combined)
                if (season != null) {
                    if (featS != null && featS != season) return@filter false
                    if (textS != null && textS != season) return@filter false
                } else if (isFinalSeason) {
                    if (featS == 1 || textS == 1) return@filter false
                } else if (!isMovie && epNum != null && epNum <= 26) {
                    if ((featS ?: textS ?: 0) > 1) return@filter false
                }
                if (partNumber != null) {
                    val entryPart = extractExplicitPart(combined)
                    if (entryPart != null && entryPart != partNumber) return@filter false
                }
                if (epNum != null) {
                    val featEp = feat?.takeIf { !it.isNull("episode_number") }?.optInt("episode_number", -1)?.takeIf { it >= 0 }
                    if (featEp != null && featEp != epNum) return@filter false
                    if (featEp == null && filenameExplicitlyOtherEpisode(rel, epNum)) return@filter false
                }
                true
            }.sortedWith(
                compareByDescending<JSONObject> { item ->
                    val attrs = item.optJSONObject("attributes")
                    val feat = attrs?.optJSONObject("feature_details")
                    val rel = attrs?.optCleanString("release").orEmpty()
                    val featTitle = feat?.optCleanString("title")?.ifBlank { feat.optCleanString("movie_name") }.orEmpty()
                    val combined = "$rel $featTitle"
                    allAliases.maxOfOrNull { titleMatchScoreText(combined, it) } ?: 0
                }
                    .thenByDescending { item ->
                        val attrs = item.optJSONObject("attributes")
                        val feat = attrs?.optJSONObject("feature_details")
                        val rel = attrs?.optCleanString("release").orEmpty()
                        val featTitle = feat?.optCleanString("title")?.ifBlank { feat.optCleanString("movie_name") }.orEmpty()
                        val combined = "$rel $featTitle"
                        val featS = feat?.optInt("season_number", -1)
                        val sMatch = if (season != null && (featS == season || extractExplicitSeasonFromRelease(combined) == season)) 2 else if (isFinalSeason && isFinalSeasonText(combined)) 2 else 0
                        val pMatch = if (partNumber != null && extractExplicitPart(combined) == partNumber) 2 else 0
                        sMatch + pMatch
                    }
                    .thenByDescending { item ->
                        if (epNum == null) false else {
                            val attrs = item.optJSONObject("attributes")
                            val rel = attrs?.optCleanString("release").orEmpty()
                            val featEp = attrs?.optJSONObject("feature_details")?.optInt("episode_number", -1)
                            featEp == epNum || filenameExplicitEpisodeMatch(rel, epNum)
                        }
                    }
                    .thenByDescending { item ->
                        item.optJSONObject("attributes")?.optBoolean("from_trusted", false) ?: false
                    }
                    .thenByDescending { item ->
                        item.optJSONObject("attributes")?.let { jsonDoubleScaled(it, "ratings", scale = 100.0) } ?: 0L
                    }
                    .thenByDescending { item ->
                        item.optJSONObject("attributes")?.let { jsonDoubleScaled(it, "votes") } ?: 0L
                    }
                    .thenByDescending { item ->
                        item.optJSONObject("attributes")?.let { jsonDoubleScaled(it, "download_count") } ?: 0L
                    }
                    .thenByDescending { item ->
                        val rel = item.optJSONObject("attributes")?.optCleanString("release").orEmpty()
                        streamingReleaseScore(rel)
                    }
            )
        }

        val primaryQ = allAliases.firstOrNull() ?: title
        var rawItems = queryOs(buildUrl(primaryQ, !isMovie, imdbDigits != null))
        if (rawItems.isEmpty() && imdbDigits != null) {
            rawItems = queryOs(buildUrl(primaryQ, !isMovie, false))
        }
        if (rawItems.isEmpty() && !isMovie && season != null) {
            rawItems = queryOs(buildUrl(primaryQ, false, false))
        }
        var ranked = filterAndRank(rawItems)
        if (ranked.isEmpty() && allAliases.size > 1) {
            ranked = filterAndRank(queryOs(buildUrl(allAliases[1], !isMovie, false)))
        }

        val fileIds = ranked.mapNotNull { item ->
            val files = item.optJSONObject("attributes")?.optJSONArray("files") ?: return@mapNotNull null
            val first = files.optJSONObject(0) ?: return@mapNotNull null
            first.takeIf { !it.isNull("file_id") }?.optLong("file_id", -1L)?.takeIf { it > 0L }
        }.take(5)
        if (fileIds.isEmpty()) return null

        var authBearer = ""
        if (OPENSUBTITLES_USERNAME.isNotBlank() && OPENSUBTITLES_PASSWORD.isNotBlank()) {
            val loginJson = JSONObject()
                .put("username", OPENSUBTITLES_USERNAME)
                .put("password", OPENSUBTITLES_PASSWORD)
                .toString()
            runCatching {
                val (code, resp) = HttpClient.postJson(
                    "https://api.opensubtitles.com/api/v1/login",
                    loginJson,
                    headers,
                    timeoutSec = 12,
                    userAgent = USER_AGENT_AR
                )
                if (code in 200..299) {
                    val tok = JSONObject(resp).optCleanString("token")
                    if (tok.isNotBlank()) authBearer = "Bearer $tok"
                }
            }
        }

        val dlHeaders = buildMap {
            putAll(headers)
            if (authBearer.isNotBlank()) put("Authorization", authBearer)
        }
        for (fid in fileIds) {
            val dlPayload = JSONObject().put("file_id", fid).toString()
            val dlResp = runCatching {
                HttpClient.postJson(
                    "https://api.opensubtitles.com/api/v1/download",
                    dlPayload,
                    dlHeaders,
                    timeoutSec = 12,
                    userAgent = USER_AGENT_AR
                )
            }.getOrNull() ?: continue
            if (dlResp.first !in 200..299) continue
            val link = runCatching { JSONObject(dlResp.second).optCleanString("link") }.getOrNull().orEmpty()
            if (link.isBlank()) continue
            val bytes = runCatching { HttpClient.getBytes(link, timeoutSec = 15) }.getOrNull() ?: continue
            val payload = extractSubPayload(bytes, epNum, season, partNumber)
            if (payload != null) return payload
        }
        return null
    }

    suspend fun listArabicSubtitleOptions(
        animeTitle: String,
        epNo: String,
        candidates: List<StreamCandidate>,
        selectedIdx: Int,
        mediaKind: MediaKind = MediaKind.Anime,
        imdbId: String? = null,
        titleAliases: List<String> = emptyList(),
        tmdbId: String? = null
    ): List<ArabicSubOption> = coroutineScope {
        val out = mutableListOf<ArabicSubOption>()
        val seenUrls = hashSetOf<String>()
        candidates.getOrNull(selectedIdx)?.let { c ->
            if (c.subtitle is RawSubtitleRef.NativeArabic && seenUrls.add(c.subtitle.url)) {
                out.add(ArabicSubOption("Stream AR", "${c.server} · ${c.quality}", ArabicSubOrigin.StreamNativeArabic(c.subtitle.url)))
            }
        }
        for (c in candidates) {
            if (c.subtitle is RawSubtitleRef.NativeArabic && seenUrls.add(c.subtitle.url)) {
                out.add(ArabicSubOption("Stream AR", "${c.server} · ${c.quality}", ArabicSubOrigin.StreamNativeArabic(c.subtitle.url)))
            }
        }

        val meta = resolveTitleMeta(animeTitle, epNo, mediaKind)
        val isMovie = mediaKind == MediaKind.Movie
        val subdlJob = async(Dispatchers.IO) {
            runCatching {
                querySubdlRanked(
                    title = meta.cleanTitle,
                    season = meta.season,
                    epNo = epNo,
                    isMovie = isMovie,
                    imdbId = imdbId,
                    titleAliases = titleAliases,
                    partNumber = meta.partNumber,
                    isFinalSeason = meta.isFinalSeason,
                    seasonPartContext = meta.seasonPartContext,
                    tmdbId = tmdbId
                )
            }.getOrDefault(emptyList())
        }
        val subsourceJob = async(Dispatchers.IO) {
            runCatching {
                querySubsourceRanked(
                    title = meta.cleanTitle,
                    season = meta.season,
                    epNo = epNo,
                    isMovie = isMovie,
                    imdbId = imdbId,
                    titleAliases = titleAliases,
                    partNumber = meta.partNumber,
                    isFinalSeason = meta.isFinalSeason
                )
            }.getOrDefault(emptyList())
        }
        for ((lbl, url) in subdlJob.await().take(10)) {
            out.add(ArabicSubOption("SubDL", lbl, ArabicSubOrigin.Subdl(url)))
        }
        for ((lbl, url) in subsourceJob.await().take(10)) {
            out.add(ArabicSubOption("SubSource", lbl, ArabicSubOrigin.Subsource(url)))
        }

        candidates.getOrNull(selectedIdx)?.let { c ->
            if (c.subtitle is RawSubtitleRef.AutoTranslateEnglish && seenUrls.add(c.subtitle.url)) {
                out.add(ArabicSubOption("Auto-Translate", "EN → AR (${c.server} · ${c.quality})", ArabicSubOrigin.StreamAutoTranslateEnglish(c.subtitle.url)))
            }
        }
        for (c in candidates) {
            if (c.subtitle is RawSubtitleRef.AutoTranslateEnglish && seenUrls.add(c.subtitle.url)) {
                out.add(ArabicSubOption("Auto-Translate", "EN → AR (${c.server} · ${c.quality})", ArabicSubOrigin.StreamAutoTranslateEnglish(c.subtitle.url)))
            }
        }
        out
    }

    suspend fun applyArabicSubtitleOption(
        store: Store,
        animeTitle: String,
        epNo: String,
        option: ArabicSubOption,
        candidate: StreamCandidate,
        allCandidates: List<StreamCandidate>,
        settings: AppSettings,
        mediaKind: MediaKind = MediaKind.Anime
    ): ResolvedSubtitle {
        val meta = resolveTitleMeta(animeTitle, epNo, mediaKind)
        val season = meta.season
        val extKey = meta.extKey
        val partNumber = meta.partNumber
        val isMovie = mediaKind == MediaKind.Movie
        val epNum = if (isMovie) null else parseEpNum(epNo)
        val refSyncSource = findReferenceSyncSource(candidate, allCandidates)

        return when (val origin = option.origin) {
            is ArabicSubOrigin.StreamNativeArabic -> {
                val owner = allCandidates.firstOrNull {
                    (it.subtitle as? RawSubtitleRef.NativeArabic)?.url == origin.url
                } ?: candidate
                val nativeFile = fetchAndCacheNativeSub(store, origin.url, owner.referer, owner.origin)
                    ?: return ResolvedSubtitle.None
                if (settings.autoSubSync && refSyncSource != null && refSyncSource.first != origin.url) {
                    val (finalPath, note) = maybeAutoSyncExternal(store, nativeFile, refSyncSource)
                    ResolvedSubtitle.LocalExternalArabic(finalPath, "Stream AR", note)
                } else {
                    val note = if (!settings.autoSubSync) "Manual (%+.2fs)".format(java.util.Locale.US, settings.defaultSubDelaySecs) else ""
                    ResolvedSubtitle.LocalExternalArabic(nativeFile.absolutePath, "Stream AR", note)
                }
            }
            is ArabicSubOrigin.Subdl -> {
                val raw = HttpClient.getBytes(origin.dlUrl, timeoutSec = 15)
                val (ext, text) = extractSubPayload(raw, epNum, season, partNumber) ?: return ResolvedSubtitle.None
                clearCachedSubtitles(store, animeTitle, epNo, mediaKind)
                val f = File(store.subsCacheDir, "ext3_$extKey.$ext")
                store.writeAtomic(f, text)
                if (settings.autoSubSync && refSyncSource != null) {
                    val (finalPath, note) = maybeAutoSyncExternal(store, f, refSyncSource)
                    ResolvedSubtitle.LocalExternalArabic(finalPath, "SubDL", note)
                } else {
                    val note = if (!settings.autoSubSync) "Manual (%+.2fs)".format(java.util.Locale.US, settings.defaultSubDelaySecs) else ""
                    ResolvedSubtitle.LocalExternalArabic(f.absolutePath, "SubDL", note)
                }
            }
            is ArabicSubOrigin.Subsource -> {
                if (SUBSOURCE_API_KEY.isBlank()) return ResolvedSubtitle.None
                val headers = mapOf("X-API-Key" to SUBSOURCE_API_KEY, "Accept" to "application/json")
                val raw = HttpClient.getBytes(origin.dlUrl, headers, timeoutSec = 15)
                val (ext, text) = extractSubPayload(raw, epNum, season, partNumber) ?: return ResolvedSubtitle.None
                clearCachedSubtitles(store, animeTitle, epNo, mediaKind)
                val f = File(store.subsCacheDir, "ext3_$extKey.$ext")
                store.writeAtomic(f, text)
                if (settings.autoSubSync && refSyncSource != null) {
                    val (finalPath, note) = maybeAutoSyncExternal(store, f, refSyncSource)
                    ResolvedSubtitle.LocalExternalArabic(finalPath, "SubSource", note)
                } else {
                    val note = if (!settings.autoSubSync) "Manual (%+.2fs)".format(java.util.Locale.US, settings.defaultSubDelaySecs) else ""
                    ResolvedSubtitle.LocalExternalArabic(f.absolutePath, "SubSource", note)
                }
            }
            is ArabicSubOrigin.StreamAutoTranslateEnglish -> {
                val enKey = sha256Hex(origin.url)
                for (ext in listOf("ass", "srt", "vtt")) {
                    val f = File(store.subsCacheDir, "$enKey.$ext")
                    if (f.exists() && f.length() > 20L) {
                        return ResolvedSubtitle.LocalAutoTranslatedArabic(f.absolutePath)
                    }
                }
                val owner = allCandidates.firstOrNull {
                    (it.subtitle as? RawSubtitleRef.AutoTranslateEnglish)?.url == origin.url
                } ?: candidate
                val rawRef = downloadSubtitleText(origin.url, owner.referer, owner.origin)
                if (rawRef.isBlank()) return ResolvedSubtitle.None
                val ext = detectSubFormat(rawRef, origin.url)
                val translated = runCatching { translateSubtitleContent(rawRef, ext, "ar") }.getOrNull()
                    ?: return ResolvedSubtitle.None
                val outFile = File(store.subsCacheDir, "$enKey.$ext")
                store.writeAtomic(outFile, translated)
                ResolvedSubtitle.LocalAutoTranslatedArabic(outFile.absolutePath)
            }
        }
    }

    // --- ZIP extraction & Windows-1256 / UTF decoding ---
    private fun extractExplicitSeasonFromZipPath(path: String): Int? =
        extractExplicitSeason(path.substringAfterLast('/')) ?: extractExplicitSeasonFromRelease(path)

    internal fun extractSubPayloadCandidates(
        bytes: ByteArray,
        epNum: Int?,
        season: Int? = null,
        partNumber: Int? = null,
        limit: Int = 3
    ): List<Pair<String, String>> {
        if (bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            val files = mutableListOf<Triple<String, Int, ByteArray>>()
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val name = entry.name
                        val ext = name.substringAfterLast('.', "").lowercase()
                        val rank = when (ext) {
                            "ass" -> 3
                            "srt" -> 2
                            "vtt" -> 1
                            else -> 0
                        }
                        if (rank > 0) {
                            files.add(Triple(name, rank, zis.readBytes()))
                        }
                    }
                    entry = zis.nextEntry
                }
            }
            if (files.isEmpty()) return emptyList()

            fun seasonAllowed(name: String): Boolean {
                val found = extractExplicitSeasonFromZipPath(name) ?: return true
                return season == null || found == season
            }

            fun partAllowed(name: String): Boolean {
                if (partNumber == null) return true
                val found = extractExplicitPart(name) ?: return true
                return found == partNumber
            }

            fun partMatchScore(name: String): Int {
                if (partNumber == null) return 0
                val p = extractExplicitPart(name) ?: return 0
                return if (p == partNumber) 2 else -1
            }

            fun seasonMatchScore(name: String): Int =
                if (season != null && extractExplicitSeasonFromZipPath(name) == season) 1 else 0

            val ranked: List<Triple<String, Int, ByteArray>> = when {
                epNum == null -> {
                    files.filter { seasonAllowed(it.first) && partAllowed(it.first) }
                        .sortedWith(
                            compareByDescending<Triple<String, Int, ByteArray>> { seasonMatchScore(it.first) }
                                .thenByDescending { partMatchScore(it.first) }
                                .thenByDescending { it.second }
                        )
                }
                files.size == 1 -> {
                    val only = files[0]
                    if (filenameExplicitlyOtherEpisode(only.first, epNum) || !seasonAllowed(only.first) || !partAllowed(only.first)) {
                        emptyList()
                    } else {
                        listOf(only)
                    }
                }
                else -> {
                    val candidateTargets = linkedListOfForZipTargets(files.map { it.first }, epNum, partNumber)
                    var resolved: List<Triple<String, Int, ByteArray>> = emptyList()
                    for (targetEp in candidateTargets) {
                        val hits = files.filter {
                            filenameMatchesEpisode(it.first, targetEp) && seasonAllowed(it.first) && partAllowed(it.first)
                        }.sortedWith(
                            compareByDescending<Triple<String, Int, ByteArray>> { if (targetEp == epNum) 1 else 0 }
                                .thenByDescending { partMatchScore(it.first) }
                                .thenByDescending { seasonMatchScore(it.first) }
                                .thenByDescending { if (filenameExplicitEpisodeMatch(it.first, targetEp)) 1 else 0 }
                                .thenByDescending { it.second }
                        )
                        if (hits.isNotEmpty()) {
                            resolved = hits
                            break
                        }
                    }
                    resolved
                }
            }
            return ranked.take(limit).map { entry ->
                val ext = entry.first.substringAfterLast('.', "srt").lowercase()
                ext to decodeSubtitleBytes(entry.third)
            }
        }
        val text = decodeSubtitleBytes(bytes)
        if (text.trim().isEmpty()) return emptyList()
        if (text.contains("[Events]") && text.contains("Dialogue:")) return listOf("ass" to text)
        if (text.trimStart().startsWith("WEBVTT")) return listOf("vtt" to text)
        if (text.contains("-->")) return listOf("srt" to text)
        return emptyList()
    }

    private fun linkedListOfForZipTargets(names: List<String>, epNum: Int, partNumber: Int?): List<Int> {
        val out = mutableListOf(epNum)
        if (partNumber == null || partNumber < 2) return out
        val allEps = names.flatMap { extractEpisodeNumbersFromName(it) }.filter { it in 1..400 }.sorted()
        val minEp = allEps.firstOrNull()
        val maxEp = allEps.lastOrNull()
        if (minEp != null && maxEp != null) {
            if (minEp > 1) {
                val mapped = minEp + epNum - 1
                if (mapped !in out && mapped <= maxEp) out.add(mapped)
            } else if (partNumber == 2 && maxEp in 20..30 && maxEp >= epNum + 10) {
                val half = maxEp / 2
                val mapped = half + epNum
                if (mapped !in out && mapped <= maxEp) {
                    // For combined 2-cour packs numbered 01..24 when watching Part 2 Ep 1, prefer offset episode first
                    // unless an explicit Part 2 tag matched epNum.
                    val hasPartTagForEp = names.any {
                        extractExplicitPart(it) == partNumber && filenameMatchesEpisode(it, epNum)
                    }
                    if (!hasPartTagForEp) return listOf(mapped, epNum)
                    out.add(mapped)
                }
            }
        }
        return out
    }

    internal fun extractSubPayload(
        bytes: ByteArray,
        epNum: Int?,
        season: Int? = null,
        partNumber: Int? = null
    ): Pair<String, String>? = extractSubPayloadCandidates(bytes, epNum, season, partNumber, limit = 1).firstOrNull()

    private fun stripNoiseTokens(name: String): String = name
        .replace(Regex("""(?i)\b(?:19|20)\d{2}\b"""), " ")
        .replace(Regex("""(?i)\b(?:480p|720p|1080p|2160p|4k|x264|x265|h\.?264|h\.?265|hevc|10bit|aac|flac|webrip|web-dl|bluray|bdrip)\b"""), " ")
        .replace(Regex("""(?i)\b(?:season[\s._-]*\d+|\d+(?:st|nd|rd|th)[\s._-]+season)\b"""), " ")
        .replace(Regex("""(?i)\b(?:part|pt|cour|p)[\s._-]*(?:\d+|III|II|IV|I)\b"""), " ")
        .replace(Regex("""(?i)\b(?:1st|2nd|3rd|4th)[\s._-]+(?:part|cour)\b"""), " ")
        .replace(Regex("""(?i)\bS\d{1,2}(?=[^e0-9]|$)"""), " ")

    private fun romanPartToInt(raw: String): Int? = when (raw.trim().uppercase()) {
        "I", "1" -> 1
        "II", "2" -> 2
        "III", "3" -> 3
        "IV", "4" -> 4
        else -> raw.trim().toIntOrNull()
    }

    internal fun extractExplicitPart(text: String): Int? {
        if (text.isBlank()) return null
        val pat1 = Regex("""(?i)\b(?:Part|Pt\.?|Cour)[\s._-]*(\d{1,2}|III|II|IV|I)\b""")
        pat1.find(text)?.let { m -> return romanPartToInt(m.groupValues[1]) }
        val pat2 = Regex("""(?i)\b(\d{1,2})(?:st|nd|rd|th)[\s._-]+(?:Part|Cour)\b""")
        pat2.find(text)?.let { m -> return m.groupValues[1].toIntOrNull() }
        val pat3 = Regex("""(?i)(?:^|[\s._\-\[\(/])P(\d{1,2})(?:$|[\s._\-\]\)/])""")
        pat3.find(text)?.let { m ->
            val v = m.groupValues[1].toIntOrNull()
            if (v != null && v in 1..4) return v
        }
        return null
    }

    internal fun isFinalSeasonText(text: String): Boolean =
        Regex("""(?i)\b(?:Final[\s._-]+Season|The[\s._-]+Final[\s._-]+Chapters?|Kanketsu[\s._-]*hen)\b""").containsMatchIn(text)

    private fun isCompleteSeasonPack(text: String, epFrom: Int?, epTo: Int?): Boolean {
        val lower = text.lowercase()
        if ("complete" in lower || "batch" in lower || "full season" in lower || "season pack" in lower) return true
        if (epFrom != null && epTo != null && epTo >= epFrom) {
            if ((epTo - epFrom) >= 12) return true
            if (epFrom <= 2 && epTo >= 18) return true
        }
        return false
    }

    internal fun extractExplicitSeasonFromRelease(name: String): Int? {
        if (name.isBlank()) return null
        val cleaned = name.replace(Regex("""(?i)\b(?:480p|720p|1080p|2160p|x264|x265)\b"""), " ")
        val m = Regex("""(?i)(?:S(\d{1,2})\s*E\d{1,4}|\b(\d{1,2})x\d{1,4}\b|\bSeason[\s._-]*(\d{1,2})\b|\b(\d{1,2})(?:st|nd|rd|th)[\s._-]+Season\b|\bS(\d{1,2})\b)""").find(cleaned)
            ?: return null
        val raw = (1..5).firstNotNullOfOrNull { idx -> m.groupValues[idx].takeIf { it.isNotBlank() } } ?: return null
        return raw.toIntOrNull()
    }

    private fun extractExplicitSeason(name: String): Int? = extractExplicitSeasonFromRelease(name.substringAfterLast('/'))

    private fun filenameMatchesSeason(name: String, season: Int?): Boolean =
        season != null && extractExplicitSeason(name) == season

    private fun filenameExplicitlyOtherSeason(name: String, season: Int?): Boolean {
        if (season == null) return false
        val found = extractExplicitSeason(name) ?: return false
        return found != season
    }

    private fun extractEpisodeNumbersFromName(name: String): Set<Int> {
        val base = name.substringAfterLast('/')
        val cleaned = stripNoiseTokens(base)
        val nums = hashSetOf<Int>()
        val patterns = listOf(
            Regex("""(?i)S\d{1,2}\s*E(\d{1,4})(?:[^0-9]|$)"""),
            Regex("""(?i)\b\d{1,2}x(\d{1,4})(?:[^0-9]|$)"""),
            Regex("""(?i)(?:^|[^a-zA-Z0-9])(?:EP?|Episode)[\s._-]*(\d{1,4})(?:[^0-9]|$)"""),
            Regex("""(?:^|[\s._\-\[\(])(\d{1,4})(?:v\d)?(?:[\s._\-\]\)]|$)""")
        )
        for (p in patterns) {
            for (m in p.findAll(cleaned)) {
                m.groupValues[1].toIntOrNull()?.let { nums.add(it) }
            }
        }
        return nums
    }

    private fun filenameExplicitEpisodeMatch(name: String, epNum: Int): Boolean {
        val base = name.substringAfterLast('/')
        val cleaned = stripNoiseTokens(base)
        val patterns = listOf(
            Regex("""(?i)S\d{1,2}\s*E0*$epNum(?:[^0-9]|$)"""),
            Regex("""(?i)\b\d{1,2}x0*$epNum(?:[^0-9]|$)"""),
            Regex("""(?i)(?:^|[^a-zA-Z0-9])(?:EP?|Episode)[\s._-]*0*$epNum(?:[^0-9]|$)""")
        )
        return patterns.any { it.containsMatchIn(cleaned) }
    }

    private fun filenameMatchesEpisode(name: String, epNum: Int): Boolean {
        val nums = extractEpisodeNumbersFromName(name)
        return epNum in nums
    }

    private fun filenameExplicitlyOtherEpisode(name: String, epNum: Int): Boolean {
        val base = name.substringAfterLast('/')
        val cleaned = stripNoiseTokens(base)
        val explicitRe = Regex("""(?i)(?:S\d{1,2}\s*E|\b\d{1,2}x|(?:^|[^a-zA-Z0-9])(?:EP?|Episode)[\s._-]*)(\d{1,4})(?:[^0-9]|$)""")
        val found = explicitRe.findAll(cleaned).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
        return found.isNotEmpty() && epNum !in found
    }

    fun detectSubFormat(text: String, url: String): String {
        if (text.contains("[Events]") && text.contains("Dialogue:")) return "ass"
        if (text.trimStart().startsWith("WEBVTT") || url.contains(".vtt", ignoreCase = true)) return "vtt"
        if (text.contains("-->") || url.contains(".srt", ignoreCase = true)) return "srt"
        if (url.contains(".ass", ignoreCase = true)) return "ass"
        return "srt"
    }

    fun decodeSubtitleBytes(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val decoded = when {
            bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() ->
                decodeUtf8OrCp1256(bytes.copyOfRange(3, bytes.size))
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
                String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
                String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
            else -> decodeUtf8OrCp1256(bytes)
        }
        return repairCp1256MojibakeIfNeeded(decoded)
    }

    private fun repairCp1256MojibakeIfNeeded(text: String): String {
        if (text.any { it in '\u0600'..'\u06FF' }) return text
        var nonAscii = 0
        var latin1High = 0
        for (c in text) {
            val cp = c.code
            if (cp >= 0x80) {
                nonAscii++
                if (cp <= 0xFF) latin1High++ else return text
            }
        }
        if (latin1High < 4 || latin1High * 10 < nonAscii * 9) return text
        val rawBytes = ByteArray(text.length) { idx -> text[idx].code.toByte() }
        val candidate = runCatching {
            String(rawBytes, Charset.forName("windows-1256"))
        }.getOrNull() ?: return text
        val arabicCount = candidate.count { it in '\u0600'..'\u06FF' }
        return if (arabicCount >= 4) candidate else text
    }

    private fun decodeUtf8OrCp1256(bytes: ByteArray): String {
        val decoder = Charsets.UTF_8.newDecoder()
        return try {
            decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        } catch (_: Exception) {
            try {
                String(bytes, Charset.forName("windows-1256"))
            } catch (_: Exception) {
                String(bytes, Charsets.ISO_8859_1)
            }
        }
    }

    // --- Google GTX 4-Worker Parallel Batch Translator ---
    private const val MAX_BATCH_ITEMS = 25
    private const val MAX_BATCH_CHARS = 1600
    private const val MAX_WORKERS = 4

    private fun validateTranslationOutput(source: String, translated: String, targetLang: String) {
        if (!targetLang.equals("ar", ignoreCase = true)) return
        if (translated.any { it in '\u0600'..'\u06FF' }) return
        val latinLetters = source.count { it in 'a'..'z' || it in 'A'..'Z' }
        if (latinLetters >= 40) {
            throw IllegalStateException("Translation returned no Arabic text (possibly rate-limited or offline)")
        }
    }

    suspend fun translateSubtitleContent(content: String, ext: String, targetLang: String = "ar"): String {
        val isAss = (content.contains("[Events]") && content.contains("Dialogue:")) ||
            ext.equals("ass", ignoreCase = true) ||
            ext.equals("ssa", ignoreCase = true)
        val out = if (isAss) {
            translateAss(content, targetLang)
        } else {
            translateVttOrSrt(content, targetLang)
        }
        validateTranslationOutput(content, out, targetLang)
        return out
    }

    private fun isCueTimingLine(line: String): Boolean {
        val idx = line.indexOf("-->")
        if (idx < 0) return false
        val lhs = line.substring(0, idx).trim().split(Regex("""\s+""")).firstOrNull() ?: return false
        val rhs = line.substring(idx + 3).trim().split(Regex("""\s+""")).firstOrNull() ?: return false
        return parseTimeMs(lhs) != null && parseTimeMs(rhs) != null
    }

    private fun addRlm(text: String): String =
        text.lines().joinToString("\n") { line ->
            val t = line.trim()
            if (t.isEmpty() || t.startsWith(RLM)) line else "$RLM$line"
        }

    internal fun unwrapVtt(text: String): Triple<String, String, String> {
        var s = text.replace(Regex("""(?i)<br\s*/?>"""), " ").trim()
        var prefix = ""
        var suffix = ""
        val assPrefixRe = Regex("""^(\{\\[^}]+\})""")
        val tagWrapRe = Regex("""^(<(i|b|u)>)(.*)(</\2>)$""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        while (true) {
            var changed = false
            val assMatch = assPrefixRe.find(s)
            if (assMatch != null) {
                prefix += assMatch.groupValues[1]
                s = s.removePrefix(assMatch.groupValues[1]).trim()
                changed = true
            }
            val tagMatch = tagWrapRe.find(s)
            if (tagMatch != null) {
                prefix += tagMatch.groupValues[1]
                s = tagMatch.groupValues[3]
                suffix = tagMatch.groupValues[4] + suffix
                changed = true
            }
            if (!changed) break
        }
        val clean = s
            .replace(Regex("""<\d{2}:\d{2}:\d{2}\.\d{3}>"""), "")
            .replace(Regex("""<[^>]+>"""), "")
            .replace("&amp;", "&")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&quot;", "\"")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace("&lrm;", "")
            .replace("&rlm;", "")
            .replace(Regex("""\s+"""), " ")
            .trim()
        return Triple(prefix, clean, suffix)
    }

    private suspend fun translateVttOrSrt(content: String, targetLang: String): String {
        val norm = content.replace("\r\n", "\n").replace("\r", "\n")
        val blocks = norm.split(Regex("""\n(?:[ \t]*\n)+"""))
        data class CueJob(val blockIdx: Int, val lineIdx: Int?, val prefix: String, val clean: String, val suffix: String)

        val jobs = mutableListOf<CueJob>()
        val blockLines = blocks.map { it.split('\n').toMutableList() }

        for ((bi, lines) in blockLines.withIndex()) {
            val timingIdx = lines.indexOfFirst { isCueTimingLine(it) }
            if (timingIdx < 0 || timingIdx + 1 >= lines.size) continue
            val payloadLines = lines.subList(timingIdx + 1, lines.size)
            val hasDash = payloadLines.any {
                val t = it.trimStart()
                t.startsWith("-") || t.startsWith("–") || t.startsWith("—")
            }
            if (hasDash) {
                for (li in (timingIdx + 1) until lines.size) {
                    val (pre, clean, suf) = unwrapVtt(lines[li])
                    if (clean.isNotBlank()) jobs.add(CueJob(bi, li, pre, clean, suf))
                }
            } else {
                val merged = payloadLines.joinToString(" ") { it.trim() }
                val (pre, clean, suf) = unwrapVtt(merged)
                if (clean.isNotBlank()) jobs.add(CueJob(bi, null, pre, clean, suf))
            }
        }

        val translatedMap = translateList(jobs.map { it.clean }, targetLang)

        val mergedHandled = hashSetOf<Int>()
        for (job in jobs) {
            val tr = translatedMap[job.clean] ?: job.clean
            val formatted = "${job.prefix}${addRlm(tr)}${job.suffix}"
            val lines = blockLines[job.blockIdx]
            if (job.lineIdx != null) {
                lines[job.lineIdx] = formatted
            } else if (mergedHandled.add(job.blockIdx)) {
                val timingIdx = lines.indexOfFirst { isCueTimingLine(it) }
                while (lines.size > timingIdx + 1) lines.removeAt(lines.lastIndex)
                lines.add(formatted)
            }
        }
        return blockLines.joinToString("\n\n") { it.joinToString("\n") }
    }

    private suspend fun translateAss(content: String, targetLang: String): String {
        val lines = content.replace("\r\n", "\n").replace("\r", "\n").split('\n').toMutableList()
        data class AssJob(val lineIdx: Int, val head: String, val leadTag: String, val segments: List<String>)

        val jobs = mutableListOf<AssJob>()
        val leadTagRe = Regex("""^((?:\{[^}]*\})+)""")

        for ((idx, line) in lines.withIndex()) {
            if (!line.startsWith("Dialogue:")) continue
            val parts = line.split(',', limit = 10)
            if (parts.size < 10) continue
            val effect = parts[8].trim().lowercase()
            if (effect.contains("fx") || effect.contains("karaoke")) continue
            val text = parts[9]
            if (Regex("""\\p[1-9]""").containsMatchIn(text)) continue
            val lead = leadTagRe.find(text)?.groupValues?.get(1).orEmpty()
            val stripped = text.removePrefix(lead)
                .replace(Regex("""\{[^}]*\}"""), "")
                .replace("\\h", " ")
            val rawSegs = stripped.split("\\N")
            val hasSpeakerDash = rawSegs.size > 1 && rawSegs.any { seg ->
                val t = seg.trimStart()
                t.startsWith("-") || t.startsWith("–") || t.startsWith("—")
            }
            val segments = if (hasSpeakerDash) {
                rawSegs.map { it.replace("\\n", " ").replace(Regex("""\s+"""), " ").trim() }
                    .filter { it.isNotBlank() }
            } else {
                val merged = stripped.replace("\\N", " ").replace("\\n", " ").replace(Regex("""\s+"""), " ").trim()
                if (merged.isBlank()) emptyList() else listOf(merged)
            }
            if (segments.isEmpty()) continue
            val head = parts.subList(0, 9).joinToString(",") + ","
            jobs.add(AssJob(idx, head, lead, segments))
        }

        val translatedMap = translateList(jobs.flatMap { it.segments }, targetLang)
        for (job in jobs) {
            val joined = job.segments.joinToString("\\N") { seg ->
                val tr = translatedMap[seg] ?: seg
                addRlm(tr)
            }
            lines[job.lineIdx] = "${job.head}${job.leadTag}$joined"
        }
        return lines.joinToString("\n")
    }

    private suspend fun translateList(inputs: List<String>, targetLang: String): Map<String, String> = coroutineScope {
        val unique = inputs.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (unique.isEmpty()) return@coroutineScope emptyMap()

        val batches = mutableListOf<List<String>>()
        var cur = mutableListOf<String>()
        var curChars = 0
        for (item in unique) {
            val safe = item.replace('\n', ' ')
            if (cur.size >= MAX_BATCH_ITEMS || (cur.isNotEmpty() && curChars + safe.length + 1 > MAX_BATCH_CHARS)) {
                batches.add(cur)
                cur = mutableListOf()
                curChars = 0
            }
            cur.add(item)
            curChars += safe.length + 1
        }
        if (cur.isNotEmpty()) batches.add(cur)

        val result = HashMap<String, String>(unique.size)
        for (wave in batches.chunked(MAX_WORKERS)) {
            val pairs = wave.map { batch ->
                async(Dispatchers.IO) { translateBatchRecursive(batch, targetLang) }
            }.awaitAll()
            for (m in pairs) result.putAll(m)
        }
        result
    }

    private suspend fun translateBatchRecursive(batch: List<String>, targetLang: String): Map<String, String> {
        if (batch.isEmpty()) return emptyMap()
        val joined = batch.joinToString("\n") { it.replace('\n', ' ') }
        val tr = callGoogleGtx(joined, targetLang)
        if (tr != null) {
            val split = tr.split('\n')
            if (split.size == batch.size) {
                return batch.indices.associate { batch[it] to split[it].trim() }
            }
        }
        if (batch.size == 1) {
            return mapOf(batch[0] to (tr?.trim()?.ifBlank { batch[0] } ?: batch[0]))
        }
        val mid = batch.size / 2
        val left = translateBatchRecursive(batch.subList(0, mid), targetLang)
        val right = translateBatchRecursive(batch.subList(mid, batch.size), targetLang)
        return left + right
    }

    private suspend fun callGoogleGtx(text: String, targetLang: String): String? {
        val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=$targetLang&dt=t"
        val body = "q=${URLEncoder.encode(text, "UTF-8")}"
        for (attempt in 0 until 4) {
            try {
                val (code, resp) = HttpClient.postForm(url, body, timeoutSec = 12)
                if (code == 200 && resp.isNotBlank()) {
                    val root = JSONArray(resp)
                    val segs = root.optJSONArray(0) ?: continue
                    val sb = StringBuilder()
                    for (i in 0 until segs.length()) {
                        val s = segs.optJSONArray(i)?.optString(0, "") ?: ""
                        sb.append(s)
                    }
                    return sb.toString()
                }
            } catch (_: Exception) {
            }
            delay(500L shl attempt)
        }
        return null
    }

    // --- Unified TimedCue Parser (SRT / VTT / ASS) for Live Compose Renderer & Auto-Sync ---
    fun parseTimedCues(content: String, dialogueOnlyForSync: Boolean = false): List<TimedCue> {
        val norm = content.replace("\r\n", "\n").replace("\r", "\n")
        return if (norm.contains("[Events]") && norm.contains("Dialogue:")) {
            parseAssCues(norm, dialogueOnlyForSync)
        } else {
            parseSrtVttCues(norm, dialogueOnlyForSync)
        }
    }

    private fun parseTimeMs(raw: String): Long? {
        val clean = raw.trim().replace(',', '.')
        val parts = clean.split(':')
        return try {
            when (parts.size) {
                3 -> {
                    val h = parts[0].toLong()
                    val m = parts[1].toLong()
                    val sParts = parts[2].split('.')
                    val s = sParts[0].toLong()
                    val msStr = (sParts.getOrNull(1) ?: "0").padEnd(3, '0').take(3)
                    val ms = msStr.toLong()
                    ((h * 3600 + m * 60 + s) * 1000L) + ms
                }
                2 -> {
                    val m = parts[0].toLong()
                    val sParts = parts[1].split('.')
                    val s = sParts[0].toLong()
                    val msStr = (sParts.getOrNull(1) ?: "0").padEnd(3, '0').take(3)
                    val ms = msStr.toLong()
                    ((m * 60 + s) * 1000L) + ms
                }
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun decodeHtmlEntities(raw: String): String {
        if (!raw.contains('&')) return raw
        var s = raw
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
            .replace("&ensp;", " ")
            .replace("&emsp;", " ")
            .replace("&lrm;", "")
            .replace("&rlm;", "")
        s = Regex("""&#x([0-9a-fA-F]{1,6});""").replace(s) { m ->
            m.groupValues[1].toIntOrNull(16)?.let { cp ->
                if (cp in 0x20..0x10FFFF) String(Character.toChars(cp)) else ""
            } ?: ""
        }
        s = Regex("""&#(\d{1,7});""").replace(s) { m ->
            m.groupValues[1].toIntOrNull()?.let { cp ->
                if (cp in 0x20..0x10FFFF) String(Character.toChars(cp)) else ""
            } ?: ""
        }
        return s
    }

    private fun isSdhOnlyCueText(body: String): Boolean {
        val noTags = body.replace(Regex("""<[^>]+>|\{[^}]*\}"""), "")
        val noSdh = noTags.replace(Regex("""\[[^\]]*\]|\([^)]*\)|♪[^♪]*♪|♪"""), "")
        return noSdh.none { c ->
            !c.isWhitespace() && c !in "-:.,!?\"'~*#_"
        }
    }

    private fun parseSrtVttCues(norm: String, dialogueOnlyForSync: Boolean = false): List<TimedCue> {
        val all = mutableListOf<TimedCue>()
        val filtered = mutableListOf<TimedCue>()
        for (block in norm.split(Regex("""\n(?:[ \t]*\n)+"""))) {
            val lines = block.lines()
            val tIdx = lines.indexOfFirst { isCueTimingLine(it) }
            if (tIdx < 0) continue
            val arrowIdx = lines[tIdx].indexOf("-->")
            val lhs = lines[tIdx].substring(0, arrowIdx).trim().split(Regex("""\s+""")).firstOrNull() ?: continue
            val rhs = lines[tIdx].substring(arrowIdx + 3).trim().split(Regex("""\s+""")).firstOrNull() ?: continue
            val start = parseTimeMs(lhs) ?: continue
            val end = parseTimeMs(rhs) ?: continue
            if (end <= start) continue
            val text = lines.drop(tIdx + 1)
                .joinToString("\n") { line ->
                    decodeHtmlEntities(
                        line.replace(Regex("""(?i)<br\s*/?>"""), "\n")
                            .replace(Regex("""<[^>]+>"""), "")
                            .replace(Regex("""\{\\[^}]*\}"""), "")
                    ).trim()
                }.trim()
            if (text.isNotBlank()) {
                val cue = TimedCue(start, end, text)
                all.add(cue)
                if (!dialogueOnlyForSync || ((end - start) >= 180L && !isSdhOnlyCueText(text))) {
                    filtered.add(cue)
                }
            }
        }
        val chosen = if (dialogueOnlyForSync) {
            if (filtered.size >= 8) filtered else all
        } else {
            all
        }
        return chosen.sortedBy { it.startMs }
    }

    private val nonDialogueStyleContains = listOf(
        "opening", "ending", "sign", "credit",
        "kara", "logo", "fx", "song", "lyric", "romaji", "kanji", "staff",
        "note", "eyecatch", "preview", "caption", "insert"
    )

    private fun isNonDialogueAssStyle(style: String, effect: String, rawText: String): Boolean {
        val st = style.trim().lowercase()
        val eff = effect.trim().lowercase()
        val nonDlgStyle = st == "op" ||
            st == "ed" ||
            st == "os" ||
            st == "ts" ||
            st.startsWith("op") ||
            st.startsWith("ed") ||
            (st.contains("title") && !st.contains("subtitle")) ||
            nonDialogueStyleContains.any { st.contains(it) }
        val nonDlgEff = eff == "fx" || eff == "karaoke"
        return nonDlgStyle ||
            nonDlgEff ||
            rawText.contains("\\pos(") ||
            rawText.contains("\\move(") ||
            Regex("""\\p[1-9]""").containsMatchIn(rawText)
    }

    private fun parseAssCues(norm: String, dialogueOnlyForSync: Boolean): List<TimedCue> {
        val all = mutableListOf<TimedCue>()
        val filtered = mutableListOf<TimedCue>()
        val seenPlayback = hashSetOf<Triple<Long, Long, String>>()
        for (line in norm.lineSequence()) {
            if (!line.startsWith("Dialogue:")) continue
            val parts = line.split(',', limit = 10)
            if (parts.size < 10) continue
            val start = parseTimeMs(parts[1]) ?: continue
            val end = parseTimeMs(parts[2]) ?: continue
            if (end <= start) continue
            val style = parts[3].trim().lowercase()
            val effect = parts[8].trim().lowercase()
            val rawText = parts[9]
            if (Regex("""\\p[1-9]""").containsMatchIn(rawText)) continue
            val clean = decodeHtmlEntities(
                rawText
                    .replace(Regex("""\{[^}]*\}"""), "")
                    .replace("\\N", "\n")
                    .replace("\\n", "\n")
                    .replace("\\h", " ")
            ).trim()
            if (clean.isBlank()) continue
            val cue = TimedCue(start, end, clean)
            if (dialogueOnlyForSync) {
                all.add(cue)
                if ((end - start) >= 180L && !isNonDialogueAssStyle(style, effect, rawText)) {
                    filtered.add(cue)
                }
            } else {
                val isKaraokeOrFxSpam = effect == "fx" ||
                    effect == "karaoke" ||
                    style.contains("kara") ||
                    style.contains("romaji") ||
                    style.contains("kanji")
                if (!isKaraokeOrFxSpam && seenPlayback.add(Triple(start, end, clean))) {
                    all.add(cue)
                }
            }
        }
        val chosen = if (dialogueOnlyForSync && filtered.size >= 6) filtered else all
        return chosen.sortedBy { it.startMs }
    }

    // --- Auto-Sync Cue Grid Matching (Matches E-MA subtitles.rs) ---
    private const val BIN_MS = 50L
    private const val SEARCH_RANGE_MS = 180_000L

    internal sealed class SyncPlan {
        data class Affine(val scale: Double, val offsetMs: Double) : SyncPlan()
        data class Split(val splitMs: Long, val earlyOffsetMs: Double, val lateOffsetMs: Double) : SyncPlan()
        data class Piecewise(val segments: List<Pair<Long, Long>>) : SyncPlan()
    }

    private data class SyncAssessment(
        val plan: SyncPlan?,
        val note: String,
        val hitRate: Float,
        val snr: Float,
        val verifiedMatch: Boolean
    )

    private fun maybeAutoSyncExternal(
        store: Store,
        extFile: File,
        refSource: Triple<String, String, String>
    ): Pair<String, String> {
        val (refUrl, refReferer, refOrigin) = refSource
        val refHash = sha256Hex(refUrl).take(12)
        val outFile = File(store.subsCacheDir, "${extFile.nameWithoutExtension}_sync3_$refHash.${extFile.extension}")
        val metaFile = File("${outFile.absolutePath}.syncmeta")
        if (outFile.exists() && outFile.length() > 20L) {
            val note = metaFile.takeIf { it.exists() }?.readText()?.trim().orEmpty()
            return outFile.absolutePath to note
        }
        val refText = runCatching { downloadSubtitleText(refUrl, refReferer, refOrigin) }.getOrNull()
            ?: return extFile.absolutePath to ""
        val extText = runCatching { decodeSubtitleBytes(extFile.readBytes()) }.getOrNull()
            ?: return extFile.absolutePath to ""

        val extCues = extractSyncCues(extText)
        val refCues = extractSyncCues(refText)
        val assessment = assessSync(extCues, refCues) ?: return extFile.absolutePath to ""
        if (assessment.verifiedMatch) {
            return applyAndCacheSyncWithAssessment(store, extFile, extFile.extension, extText, refUrl, assessment)
        }
        return extFile.absolutePath to ""
    }

    internal fun extractSyncCues(text: String): List<Pair<Long, Long>> {
        val raw = parseTimedCues(text, dialogueOnlyForSync = true)
            .filter { (it.endMs - it.startMs) in 1L..20_000L }
            .sortedWith(compareBy<TimedCue> { it.startMs }.thenBy { it.endMs })
        val dedup = mutableListOf<Pair<Long, Long>>()
        for (c in raw) {
            val prev = dedup.lastOrNull()
            if (prev != null && abs(c.startMs - prev.first) <= 120L) {
                if (c.endMs > prev.second) {
                    dedup[dedup.lastIndex] = prev.first to c.endMs
                }
            } else {
                dedup.add(c.startMs to c.endMs)
            }
        }
        return dedup
    }

    private fun bgFloor(medianBg: Double, cueCount: Int): Double =
        max(medianBg, cueCount * 0.25)

    private fun assessSync(ext: List<Pair<Long, Long>>, ref: List<Pair<Long, Long>>): SyncAssessment? {
        if (ext.size < 8 || ref.size < 8) return null
        val maxMs = max(ext.maxOf { it.second }, ref.maxOf { it.second }) + SEARCH_RANGE_MS + 10_000L
        val numBins = ((maxMs / BIN_MS) + 10).toInt().coerceIn(100, 360_000)
        val onset = FloatArray(numBins)
        val body = FloatArray(numBins)

        for ((s, e) in ref) {
            val sb = (s / BIN_MS).toInt()
            for (d in -3..3) {
                val idx = sb + d
                if (idx in 0 until numBins) {
                    val w = max(0f, 4.0f - abs(d) * 1.0f)
                    if (w > onset[idx]) onset[idx] = w
                }
            }
            val eb = (e / BIN_MS).toInt().coerceAtMost(numBins - 1)
            for (idx in max(0, sb)..eb) body[idx] = 1.0f
        }

        fun scoreOffset(cues: List<Pair<Long, Long>>, offsetMs: Long, scale: Double = 1.0): Pair<Double, Int> {
            var total = 0.0
            var hits = 0
            for ((s, e) in cues) {
                val ns = (s * scale + offsetMs).roundToLong()
                val ne = (e * scale + offsetMs).roundToLong()
                if (ns < 0L) continue
                val sb = (ns / BIN_MS).toInt()
                if (sb in 0 until numBins) {
                    val ov = onset[sb]
                    if (ov > 0f) {
                        hits += 1
                        total += ov
                    }
                }
                val dur = (ne - ns).coerceAtLeast(100L)
                for (q in 1..3) {
                    val b = ((ns + dur * q / 4) / BIN_MS).toInt()
                    if (b in 0 until numBins) total += body[b] * 0.15
                }
            }
            return total to hits
        }

        data class OffsetResult(val offsetMs: Long, val score: Double, val hits: Int, val medianBg: Double)

        fun findBestOffset(cues: List<Pair<Long, Long>>, minOff: Long, maxOff: Long): OffsetResult {
            val coarse = mutableListOf<Pair<Long, Double>>()
            val nonZero = mutableListOf<Double>()
            var off = minOff
            while (off <= maxOff) {
                val (sc, _) = scoreOffset(cues, off)
                coarse.add(off to sc)
                if (sc > 0.0) nonZero.add(sc)
                off += 100L
            }
            val medianBg = if (nonZero.size >= 8) {
                nonZero.sort()
                nonZero[nonZero.size / 2]
            } else {
                0.0
            }
            val peaks = mutableListOf<Pair<Long, Double>>()
            for (cand in coarse.sortedByDescending { it.second }) {
                if (peaks.size >= 6) break
                if (peaks.none { abs(it.first - cand.first) < 800L }) peaks.add(cand)
            }
            var bestOff = 0L
            var bestSc = -1.0
            var bestHits = 0
            for ((pOff, _) in peaks) {
                var fine = max(minOff, pOff - 250L)
                val fineEnd = min(maxOff, pOff + 250L)
                while (fine <= fineEnd) {
                    val (sc, hits) = scoreOffset(cues, fine)
                    if (sc > bestSc) {
                        bestSc = sc
                        bestOff = fine
                        bestHits = hits
                    }
                    fine += 25L
                }
            }
            return OffsetResult(bestOff, bestSc, bestHits, medianBg)
        }

        val (zeroScore, zeroHits) = scoreOffset(ext, 0L)
        val constRes = findBestOffset(ext, -SEARCH_RANGE_MS, SEARCH_RANGE_MS)
        val extSizeF = ext.size.toDouble()
        val constBg = bgFloor(constRes.medianBg, ext.size)

        var bestPlan: SyncPlan = SyncPlan.Affine(1.0, constRes.offsetMs.toDouble())
        var bestScore = constRes.score
        var bestHits = constRes.hits
        var bestSnr = constRes.score / constBg
        var maxOffsetAbs = abs(constRes.offsetMs)
        var significant = abs(constRes.offsetMs) >= 250L ||
            (abs(constRes.offsetMs) >= 200L && constRes.score >= zeroScore * 1.15)
        var note = "Auto-sync %+.2fs".format(java.util.Locale.US, constRes.offsetMs / 1000.0)

        // 1. Standard cinema/TV FPS ratios (e.g., 25fps PAL <-> 23.976fps NTSC) on longer spans
        val spanMs = ext.last().second - ext.first().first
        if (ext.size >= 20 && spanMs >= 600_000L) {
            val ratios = doubleArrayOf(
                25.0 / 23.976, 23.976 / 25.0,
                24.0 / 23.976, 23.976 / 24.0,
                25.0 / 24.0, 24.0 / 25.0
            )
            for (scale in ratios) {
                val scaled = ext.map { (s, e) -> (s * scale).roundToLong() to (e * scale).roundToLong() }
                val res = findBestOffset(scaled, -SEARCH_RANGE_MS, SEARCH_RANGE_MS)
                val scSnr = res.score / bgFloor(res.medianBg, ext.size)
                val scHr = res.hits / extSizeF
                if (res.score > bestScore * 1.06 && scHr >= 0.28 && scSnr >= 1.60) {
                    bestScore = res.score
                    bestHits = res.hits
                    bestSnr = scSnr
                    bestPlan = SyncPlan.Affine(scale, res.offsetMs.toDouble())
                    val driftSpan = abs((scale - 1.0) * ext.last().second).roundToLong()
                    maxOffsetAbs = max(maxOffsetAbs, max(abs(res.offsetMs), driftSpan))
                    significant = abs(res.offsetMs) >= 250L || driftSpan >= 400L
                    note = "Auto-sync FPS (×%.4f, %+.2fs)".format(java.util.Locale.US, scale, res.offsetMs / 1000.0)
                }
            }
        }

        // 2. Intro-gap split model (require both halves to verify independently)
        if (ext.size >= 16) {
            var bestGapIdx = -1
            var bestGapMs = 0L
            for (i in 5 until (ext.size - 8)) {
                val gap = ext[i].first - ext[i - 1].second
                if (gap >= 40_000L && gap > bestGapMs) {
                    bestGapMs = gap
                    bestGapIdx = i
                }
            }
            if (bestGapIdx > 0) {
                val early = ext.subList(0, bestGapIdx)
                val late = ext.subList(bestGapIdx, ext.size)
                val rE = findBestOffset(early, -SEARCH_RANGE_MS, SEARCH_RANGE_MS)
                val rL = findBestOffset(late, -SEARCH_RANGE_MS, SEARCH_RANGE_MS)
                val eOk = (rE.score / bgFloor(rE.medianBg, early.size)) >= 1.35 &&
                    (rE.hits.toDouble() / early.size) >= 0.22
                val lOk = (rL.score / bgFloor(rL.medianBg, late.size)) >= 1.35 &&
                    (rL.hits.toDouble() / late.size) >= 0.22
                val splitScore = rE.score + rL.score
                if (eOk && lOk && abs(rL.offsetMs - rE.offsetMs) >= 600L && splitScore > bestScore * 1.04) {
                    bestScore = splitScore
                    bestHits = rE.hits + rL.hits
                    bestSnr = max(splitScore / constBg, 1.45)
                    val splitPoint = ext[bestGapIdx - 1].second + (bestGapMs / 2L)
                    bestPlan = SyncPlan.Split(splitPoint, rE.offsetMs.toDouble(), rL.offsetMs.toDouble())
                    maxOffsetAbs = max(maxOffsetAbs, max(abs(rE.offsetMs), abs(rL.offsetMs)))
                    significant = abs(rE.offsetMs) >= 250L || abs(rL.offsetMs) >= 250L
                    note = "Auto-sync split (%+.2fs / %+.2fs)".format(java.util.Locale.US, rE.offsetMs / 1000.0, rL.offsetMs / 1000.0)
                }
            }
        }

        // 3. Linear FPS drift model
        if (ext.size >= 20) {
            val mid = ext.size / 2
            val firstHalf = ext.subList(0, mid)
            val secondHalf = ext.subList(mid, ext.size)
            val t1 = firstHalf[firstHalf.size / 2].first.toDouble()
            val t2 = secondHalf[secondHalf.size / 2].first.toDouble()
            if (t2 - t1 >= 120_000.0) {
                val d1 = findBestOffset(firstHalf, -SEARCH_RANGE_MS, SEARCH_RANGE_MS).offsetMs
                val d2 = findBestOffset(secondHalf, (d1 - 35_000L).coerceAtLeast(-SEARCH_RANGE_MS), (d1 + 35_000L).coerceAtMost(SEARCH_RANGE_MS)).offsetMs
                if (abs(d2 - d1) >= 600L) {
                    val scale = (1.0 + (d2 - d1) / (t2 - t1)).coerceIn(0.94, 1.06)
                    val offset = d1 - (scale - 1.0) * t1
                    val (sc, hits) = scoreOffset(ext, offset.roundToLong(), scale)
                    val scSnr = sc / constBg
                    val scHr = hits / extSizeF
                    if (sc > bestScore * 1.06 && scHr >= 0.28 && scSnr >= 1.60) {
                        bestScore = sc
                        bestHits = hits
                        bestSnr = scSnr
                        bestPlan = SyncPlan.Affine(scale, offset)
                        val driftSpan = abs((scale - 1.0) * ext.last().second).roundToLong()
                        maxOffsetAbs = max(maxOffsetAbs, max(abs(offset.roundToLong()), driftSpan))
                        significant = abs(offset) >= 250.0 || driftSpan >= 400L
                        note = "Auto-sync drift (×%.4f, %+.2fs)".format(java.util.Locale.US, scale, offset / 1000.0)
                    }
                }
            }
        }

        // 4. Piecewise multi-segment sync covering full episode / 2h+ movies
        if (ext.size >= 24) {
            val targetSpan = max(spanMs / 16L, 210_000L)
            val minGapSpan = max(spanMs / 20L, 60_000L)
            val cuts = mutableListOf(0)
            var lastCut = 0
            for (i in 1 until ext.size) {
                val cuesSince = i - lastCut
                val spanSince = ext[i].first - ext[lastCut].first
                val gap = ext[i].first - ext[i - 1].second
                if (ext.size - i < 10) break
                if ((gap >= 40_000L && cuesSince >= 8) ||
                    (gap >= 12_000L && cuesSince >= 8 && spanSince >= minGapSpan) ||
                    (spanSince >= targetSpan && cuesSince >= 12)
                ) {
                    cuts.add(i)
                    lastCut = i
                    if (cuts.size >= 20) break
                }
            }
            if (cuts.size >= 3) {
                val segs = mutableListOf<Pair<Long, Long>>()
                var pwScore = 0.0
                var pwHits = 0
                var verifiedChunks = 0
                var anchor = constRes.offsetMs
                for (ci in cuts.indices) {
                    val start = cuts[ci]
                    val end = if (ci + 1 < cuts.size) cuts[ci + 1] else ext.size
                    val boundaryMs = if (ci == 0) 0L else {
                        val prevEnd = ext[start - 1].second
                        val nextStart = ext[start].first
                        prevEnd + (nextStart - prevEnd) / 2L
                    }
                    val slice = ext.subList(start, end)
                    val lo = (anchor - 35_000L).coerceAtLeast(-SEARCH_RANGE_MS)
                    val hi = (anchor + 35_000L).coerceAtMost(SEARCH_RANGE_MS)
                    var segRes = findBestOffset(slice, lo, hi)
                    if (segRes.score < slice.size * 0.45) {
                        val fullRes = findBestOffset(slice, -SEARCH_RANGE_MS, SEARCH_RANGE_MS)
                        if (fullRes.score > segRes.score * 1.15) {
                            segRes = fullRes
                        }
                    }
                    val cSnr = segRes.score / bgFloor(segRes.medianBg, slice.size)
                    val cHr = segRes.hits.toDouble() / slice.size
                    if (cSnr >= 1.30 && cHr >= 0.20) {
                        verifiedChunks += 1
                        pwScore += segRes.score
                        pwHits += segRes.hits
                        anchor = segRes.offsetMs
                        segs.add(boundaryMs to segRes.offsetMs)
                    } else {
                        val (fbSc, fbHits) = scoreOffset(slice, anchor)
                        pwScore += fbSc
                        pwHits += fbHits
                        segs.add(boundaryMs to anchor)
                    }
                }
                val minSegOff = segs.minOf { it.second }
                val maxSegOff = segs.maxOf { it.second }
                if (verifiedChunks * 5 >= cuts.size * 3 &&
                    maxSegOff - minSegOff >= 500L &&
                    pwScore > bestScore * 1.04
                ) {
                    bestScore = pwScore
                    bestHits = pwHits
                    bestSnr = max(pwScore / constBg, 1.45)
                    bestPlan = SyncPlan.Piecewise(segs)
                    maxOffsetAbs = max(maxOffsetAbs, segs.maxOf { abs(it.second) })
                    significant = segs.any { abs(it.second) >= 250L }
                    note = "Auto-sync (${segs.size} segments, %+.2fs)".format(java.util.Locale.US, segs.first().second / 1000.0)
                }
            }
        }

        val refSpan = ref.last().second - ref.first().first
        val planScale = (bestPlan as? SyncPlan.Affine)?.scale ?: 1.0
        val syncedExtSpan = (spanMs * planScale).roundToLong()
        val spanOk = if (refSpan >= 600_000L && syncedExtSpan > 0L) {
            (syncedExtSpan.toDouble() / refSpan.toDouble()) in 0.65..1.45
        } else {
            true
        }

        val bestHitRate = bestHits / extSizeF
        val zeroHitRate = zeroHits / extSizeF
        val zeroSnr = zeroScore / constBg
        val verifiedMatch = spanOk && ((bestHitRate >= 0.24 && bestSnr >= 1.45) || (zeroHitRate >= 0.24 && zeroSnr >= 1.45))

        val improveRatio = when {
            maxOffsetAbs >= 300L -> 1.04
            maxOffsetAbs >= 250L -> 1.08
            else -> 1.15
        }
        val shouldApply = verifiedMatch && significant && bestScore >= zeroScore * improveRatio
        val (repHr, repSnr) = if (bestScore >= zeroScore) {
            bestHitRate.toFloat() to bestSnr.toFloat()
        } else {
            zeroHitRate.toFloat() to zeroSnr.toFloat()
        }
        return SyncAssessment(
            plan = if (shouldApply) bestPlan else null,
            note = if (shouldApply) note else "",
            hitRate = repHr,
            snr = repSnr,
            verifiedMatch = verifiedMatch
        )
    }

    private fun estimateSyncPlan(ext: List<Pair<Long, Long>>, ref: List<Pair<Long, Long>>): Pair<SyncPlan, String>? {
        val a = assessSync(ext, ref) ?: return null
        val p = a.plan ?: return null
        return p to a.note
    }

    private fun planScaleAndOffset(startMs: Long, plan: SyncPlan): Pair<Double, Long> = when (plan) {
        is SyncPlan.Affine -> plan.scale to plan.offsetMs.roundToLong()
        is SyncPlan.Split -> 1.0 to (if (startMs < plan.splitMs) plan.earlyOffsetMs else plan.lateOffsetMs).roundToLong()
        is SyncPlan.Piecewise -> {
            var picked = plan.segments.firstOrNull()?.second ?: 0L
            for ((bMs, off) in plan.segments) {
                if (startMs >= bMs) picked = off else break
            }
            1.0 to picked
        }
    }

    private fun transformCueRange(s: Long, e: Long, scale: Double, offsetMs: Long): Pair<Long, Long> {
        val rawNs = (s * scale).roundToLong() + offsetMs
        val rawNe = (e * scale).roundToLong() + offsetMs
        val ns = rawNs.coerceAtLeast(0L)
        var ne = rawNe.coerceAtLeast(0L)
        if (e > s && ne <= ns) {
            ne = if (rawNe <= 0L) ns else ns + (e - s).coerceAtLeast(100L)
        }
        return ns to ne
    }

    private fun formatSrtVttMs(ms: Long, comma: Boolean): String {
        val c = ms.coerceAtLeast(0L)
        val h = c / 3_600_000
        val m = (c % 3_600_000) / 60_000
        val s = (c % 60_000) / 1000
        val rem = c % 1000
        val sep = if (comma) ',' else '.'
        return "%02d:%02d:%02d%c%03d".format(java.util.Locale.US, h, m, s, sep, rem)
    }

    internal fun formatAssMs(ms: Long): String {
        val c = ms.coerceAtLeast(0L)
        val totalCs = (c + 5L) / 10L
        val cs = totalCs % 100L
        val totalSecs = totalCs / 100L
        val h = totalSecs / 3600L
        val m = (totalSecs % 3600L) / 60L
        val s = totalSecs % 60L
        return "%d:%02d:%02d.%02d".format(java.util.Locale.US, h, m, s, cs)
    }

    internal fun applySyncPlanToSubtitle(text: String, ext: String, plan: SyncPlan): String {
        val norm = text.replace("\r\n", "\n").replace("\r", "\n")
        if (ext.equals("ass", ignoreCase = true) || (norm.contains("[Events]") && norm.contains("Dialogue:"))) {
            return norm.lines().joinToString("\n") { line ->
                if (!line.startsWith("Dialogue:")) line
                else {
                    val parts = line.split(',', limit = 10).toMutableList()
                    if (parts.size >= 10) {
                        val s = parseTimeMs(parts[1])
                        val e = parseTimeMs(parts[2])
                        if (s != null && e != null) {
                            val (scale, off) = planScaleAndOffset(s, plan)
                            val (ns, ne) = transformCueRange(s, e, scale, off)
                            parts[1] = formatAssMs(ns)
                            parts[2] = formatAssMs(ne)
                        }
                        parts.joinToString(",")
                    } else line
                }
            }
        }
        val comma = ext.equals("srt", ignoreCase = true) ||
            (!norm.trimStart().startsWith("WEBVTT") && norm.contains(','))
        return norm.lines().joinToString("\n") { line ->
            val arrowIdx = line.indexOf("-->")
            if (arrowIdx >= 0) {
                val lhs = line.substring(0, arrowIdx).trim().split(Regex("""\s+""")).firstOrNull()
                val rhsTokens = line.substring(arrowIdx + 3).trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
                val rhs = rhsTokens.firstOrNull()
                val s = lhs?.let { parseTimeMs(it) }
                val e = rhs?.let { parseTimeMs(it) }
                if (s != null && e != null) {
                    val (scale, off) = planScaleAndOffset(s, plan)
                    val (ns, ne) = transformCueRange(s, e, scale, off)
                    val trailing = if (rhsTokens.size > 1) " " + rhsTokens.drop(1).joinToString(" ") else ""
                    "${formatSrtVttMs(ns, comma)} --> ${formatSrtVttMs(ne, comma)}$trailing"
                } else line
            } else line
        }
    }

    internal fun autoSyncSubtitleContent(extText: String, refText: String, ext: String): Pair<String, String>? {
        val extCues = extractSyncCues(extText)
        val refCues = extractSyncCues(refText)
        val assessment = assessSync(extCues, refCues) ?: return null
        val plan = assessment.plan
        return if (plan != null) {
            applySyncPlanToSubtitle(extText, ext, plan) to assessment.note
        } else if (assessment.verifiedMatch) {
            extText to "Synced (0.00s)"
        } else {
            null
        }
    }
}
