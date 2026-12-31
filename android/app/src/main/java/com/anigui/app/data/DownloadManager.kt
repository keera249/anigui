package com.anigui.app.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.StatFs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class DownloadManager(private val appContext: Context, private val store: Store) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val concurrency = Semaphore(3)
    private val nextJobId = AtomicLong(1L)
    private val sessionNonce = System.currentTimeMillis()

    private val _activeJobs = MutableStateFlow<List<DownloadJob>>(emptyList())
    val activeJobs: StateFlow<List<DownloadJob>> = _activeJobs.asStateFlow()

    private val _savedDownloads = MutableStateFlow<List<SavedDownload>>(emptyList())
    val savedDownloads: StateFlow<List<SavedDownload>> = _savedDownloads.asStateFlow()

    private val _rollingBuffers = MutableStateFlow<Map<String, RollingShowBuffer>>(emptyMap())
    val rollingBuffers: StateFlow<Map<String, RollingShowBuffer>> = _rollingBuffers.asStateFlow()

    private class JobControl(
        val pauseRequested: AtomicBoolean = AtomicBoolean(false),
        val cancelRequested: AtomicBoolean = AtomicBoolean(false),
        val authoritativeTotal: AtomicBoolean = AtomicBoolean(false),
        val generation: AtomicLong = AtomicLong(0L),
        val workerMutex: Mutex = Mutex(),
        val activeCalls: MutableSet<Call> = ConcurrentHashMap.newKeySet(),
        var coroutineJob: Job? = null
    ) {
        fun beginGeneration(): Long {
            val next = generation.incrementAndGet()
            pauseRequested.set(false)
            return next
        }

        fun shouldStop(genId: Long): Boolean =
            cancelRequested.get() || pauseRequested.get() || generation.get() != genId

        fun cancelActiveCalls() {
            activeCalls.forEach { runCatching { it.cancel() } }
            activeCalls.clear()
        }
    }

    private val controls = ConcurrentHashMap<Long, JobControl>()
    private val jobAnimeMeta = ConcurrentHashMap<Long, AnimeSearchResult>()

    init {
        _savedDownloads.value = store.loadSavedDownloadsManifest()
        _rollingBuffers.value = store.loadRollingBuffers()
        scope.launch {
            runCatching { cleanupOrphanedStagingDirs() }
            runCatching { refreshSavedDownloads() }
        }
    }

    // --- Organized folder & filename helpers ---
    fun sanitizePathComponent(raw: String): String {
        val cleaned = raw
            .replace(Regex("""[\u0000-\u001F<>:"/\\|?*]"""), "_")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '.')
            .ifBlank { "Unknown" }
        val reserved = setOf("CON", "PRN", "AUX", "NUL", "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9", "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9")
        return if (cleaned.uppercase() in reserved) "${cleaned}_" else cleaned
    }

    private fun stripSeasonSuffix(rawTitle: String): String {
        val patterns = listOf(
            Regex("""(?i)(?:[:\s-]+)Season\s+\d+(?:\s+Part\s+\d+)?(?:\s*[:\-].*)?$"""),
            Regex("""(?i)\s+\d+(?:st|nd|rd|th)\s+Season(?:\s+Part\s+\d+)?(?:\s*[:\-].*)?$"""),
            Regex("""(?i)\s+s\d+(?:\s+Part\s+\d+)?$"""),
            Regex("""(?i)(?:[:\s-]+)The\s+Final\s+Season(?:\s+Part\s+\d+)?(?:\s*[:\-].*)?$""")
        )
        var s = rawTitle.trim()
        for (p in patterns) {
            val replaced = p.replace(s, "").trimEnd(':', '-', '–', '—', ' ').trim()
            if (replaced.isNotBlank() && replaced != s) {
                s = replaced
                break
            }
        }
        return s.replace(Regex("""\s+"""), " ").trim().ifBlank { rawTitle.trim() }
    }

    /**
     * Returns `(flatFolderName, seasonLabel)` for organized single-level folders under `dlRoot`:
     * - Movies: `<SanitizedTitle>` (no `s1` suffix), seasonLabel = `"Movies"`
     * - Series: `<SanitizedBaseTitle> s<N>`, seasonLabel = `"Season <N>"`
     * - Anime: `<SanitizedBaseTitle> s<N>` (or `s<N> Part <P>` / `The Final Season`), seasonLabel = `"Season <N>"`
     */
    fun resolveDownloadFolderAndSeason(anime: AnimeSearchResult, epNo: String = ""): Pair<String, String> {
        if (anime.isMovieDisplay()) {
            return sanitizePathComponent(anime.title) to "Movies"
        }
        CinemaClient.parseSeasonEpisodeToken(epNo)?.first?.let { s ->
            val base = sanitizePathComponent(stripSeasonSuffix(anime.title))
            return "$base s$s" to "Season $s"
        }
        val title = anime.title.trim()
        Regex("""(?i)^(.+?)(?:[:\s-]+)Season\s+(\d+)(?:\s+Part\s+(\d+))?(?:\s*[:\-].*)?$""").find(title)?.let { m ->
            val base = sanitizePathComponent(m.groupValues[1].trim())
            val num = m.groupValues[2].trim()
            val part = m.groupValues[3].trim()
            val folder = if (part.isNotEmpty()) "$base s$num Part $part" else "$base s$num"
            val season = if (part.isNotEmpty()) "Season $num Part $part" else "Season $num"
            return folder to season
        }
        Regex("""(?i)^(.+?)\s+(\d+)(?:st|nd|rd|th)\s+Season(?:\s+Part\s+(\d+))?(?:\s*[:\-].*)?$""").find(title)?.let { m ->
            val base = sanitizePathComponent(m.groupValues[1].trim())
            val num = m.groupValues[2].trim()
            val part = m.groupValues[3].trim()
            val folder = if (part.isNotEmpty()) "$base s$num Part $part" else "$base s$num"
            val season = if (part.isNotEmpty()) "Season $num Part $part" else "Season $num"
            return folder to season
        }
        Regex("""(?i)^(.+?)\s+s(\d+)(?:\s+Part\s+(\d+))?$""").find(title)?.let { m ->
            val base = sanitizePathComponent(m.groupValues[1].trim())
            val num = m.groupValues[2].trim()
            val part = m.groupValues[3].trim()
            val folder = if (part.isNotEmpty()) "$base s$num Part $part" else "$base s$num"
            val season = if (part.isNotEmpty()) "Season $num Part $part" else "Season $num"
            return folder to season
        }
        Regex("""(?i)^(.+?)(?:[:\s-]+)(The\s+Final\s+Season(?:\s+Part\s+\d+)?)(?:\s*[:\-].*)?$""").find(title)?.let { m ->
            val base = sanitizePathComponent(m.groupValues[1].trim())
            val label = sanitizePathComponent(m.groupValues[2].trim())
            return "$base $label" to label
        }
        return "${sanitizePathComponent(title)} s1" to "Season 1"
    }

    private fun parseFlatFolderTitleAndSeason(folderName: String, isMovieStem: Boolean): Pair<String, String> {
        val clean = folderName.trim()
        Regex("""(?i)^(.+?)\s+s(\d+)(?:\s+(Part\s+\d+))?$""").find(clean)?.let { m ->
            val base = m.groupValues[1].trim()
            val num = m.groupValues[2].trim()
            val part = m.groupValues[3].trim()
            val season = if (part.isNotEmpty()) "Season $num $part" else "Season $num"
            return base to season
        }
        Regex("""(?i)^(.+?)\s+(The\s+Final\s+Season(?:\s+Part\s+\d+)?)$""").find(clean)?.let { m ->
            return m.groupValues[1].trim() to m.groupValues[2].trim()
        }
        if (isMovieStem) {
            return clean to "Movies"
        }
        return clean to "Season 1"
    }

    fun formatMediaStem(anime: AnimeSearchResult, epNo: String): String =
        if (anime.isMovieDisplay()) "Movie" else formatEpisodeStem(epNo)

    fun formatEpisodeStem(epNo: String): String {
        val dot = epNo.indexOf('.')
        return if (dot < 0) {
            val n = epNo.toIntOrNull()
            if (n != null) "Episode %02d".format(java.util.Locale.US, n) else "Episode ${sanitizePathComponent(epNo)}"
        } else {
            val whole = epNo.substring(0, dot).toIntOrNull()
            val frac = epNo.substring(dot + 1)
            if (whole != null) "Episode %02d.$frac".format(java.util.Locale.US, whole) else "Episode ${sanitizePathComponent(epNo)}"
        }
    }

    private fun stagingDir(jobId: Long): File = File(store.downloadsDir, ".ani-part/job_${sessionNonce}_$jobId")

    private fun cleanupOrphanedStagingDirs() {
        val root = File(store.downloadsDir, ".ani-part")
        if (!root.exists() || !root.isDirectory) return
        val keepPrefix = "job_${sessionNonce}_"
        root.listFiles()?.forEach { child ->
            if (child.isDirectory && child.name.startsWith("job_") && !child.name.startsWith(keepPrefix)) {
                runCatching { child.deleteRecursively() }
            }
        }
        if (root.listFiles().isNullOrEmpty()) {
            runCatching { root.delete() }
        }
    }

    // --- Pre-Download Size Estimator ---
    suspend fun estimateCandidateTotalBytes(candidate: StreamCandidate): Long = coroutineScope {
        val headers = buildHeaders(candidate)
        if (!candidate.isHls) {
            val vDef = async(Dispatchers.IO) { HttpClient.headContentLength(candidate.videoUrl, headers, 4) }
            val aDef = async(Dispatchers.IO) {
                if (candidate.audioUrl.isNotBlank()) HttpClient.headContentLength(candidate.audioUrl, headers, 4) else 0L
            }
            return@coroutineScope vDef.await() + aDef.await()
        }
        val videoPl = runCatching { resolveHlsPlaylistData(candidate.videoUrl, headers) }.getOrNull()
        val vBytes = if (videoPl != null) {
            async(Dispatchers.IO) { estimatePlaylistBytesFromData(videoPl, headers) }
        } else null
        val effAudioUrl = candidate.audioUrl.ifBlank { videoPl?.embeddedAudioPlaylistUrl.orEmpty() }
        val aBytes = if (effAudioUrl.isNotBlank()) {
            async(Dispatchers.IO) { estimateHlsPlaylistBytes(effAudioUrl, headers) }
        } else null
        (vBytes?.await() ?: 0L) + (aBytes?.await() ?: 0L)
    }

    private suspend fun estimateHlsPlaylistBytes(url: String, headers: Map<String, String>): Long {
        val pl = runCatching { resolveHlsPlaylistData(url, headers) }.getOrNull() ?: return 0L
        return estimatePlaylistBytesFromData(pl, headers)
    }

    private suspend fun estimatePlaylistBytesFromData(
        pl: HlsPlaylistData,
        headers: Map<String, String>
    ): Long = coroutineScope {
        val initBytes = when {
            pl.initByteRangeLen > 0L -> pl.initByteRangeLen
            pl.initMapUrl != null -> runCatching { HttpClient.headContentLength(pl.initMapUrl, headers, 4) }.getOrDefault(0L)
            else -> 0L
        }
        if (pl.byterangeTotalBytes > 0L) {
            return@coroutineScope initBytes + pl.byterangeTotalBytes
        }
        val segs = pl.segments
        if (segs.isEmpty()) return@coroutineScope 0L

        // Sample ~6-8 evenly distributed segments across beginning, middle, and end in parallel
        val sampleIndices = if (segs.size <= 8) {
            segs.indices.toList()
        } else {
            (1..7).map { ((it * segs.size) / 8).coerceIn(1, segs.lastIndex - 1) }.distinct()
        }
        val sampleResults = sampleIndices.map { idx ->
            async(Dispatchers.IO) {
                val seg = segs[idx]
                val len = HttpClient.headContentLength(seg.url, headers, 4)
                len to seg.durationSecs
            }
        }.awaitAll()

        var sampleBytes = 0L
        var sampleDur = 0.0
        var valid = 0
        var allHaveDur = true
        for ((len, segDur) in sampleResults) {
            if (len > 0L) {
                sampleBytes += len
                sampleDur += segDur
                if (segDur <= 0.0) allHaveDur = false
                valid++
            }
        }
        if (valid > 0) {
            val bodyEst = if (pl.totalDurationSecs > 0.0 && sampleDur > 0.0 && allHaveDur) {
                kotlin.math.round((sampleBytes.toDouble() / sampleDur) * pl.totalDurationSecs).toLong()
            } else {
                kotlin.math.round((sampleBytes.toDouble() / valid.toDouble()) * segs.size.toDouble()).toLong()
            }
            return@coroutineScope initBytes + bodyEst.coerceAtLeast(0L)
        }

        // Fallback to AVERAGE-BANDWIDTH / BANDWIDTH * total duration if HEAD omits Content-Length
        if (pl.variantBandwidthBps > 0L && pl.totalDurationSecs > 0.0) {
            val bwBytes = kotlin.math.round((pl.variantBandwidthBps.toDouble() / 8.0) * pl.totalDurationSecs).toLong()
            return@coroutineScope initBytes + bwBytes.coerceAtLeast(0L)
        }
        0L
    }

    private fun pickHighestBandwidthVariant(m3u8: String, baseUrl: String): Triple<String, Long, String?>? =
        parseHlsMasterVariant(m3u8, baseUrl)

    private suspend fun fetchCandidatesFor(
        anime: AnimeSearchResult,
        epNo: String,
        settings: AppSettings
    ): List<StreamCandidate> = if (anime.isCinema()) {
        CinemaClient.fetchStreams(anime, epNo)
    } else {
        MiruroClient.fetchStreams(settings.miruroBase, anime.miruroId, epNo, settings.mode).first
    }

    private fun buildHeaders(candidate: StreamCandidate): Map<String, String> = buildMap {
        if (candidate.referer.isNotBlank()) put("Referer", candidate.referer)
        if (candidate.origin.isNotBlank()) put("Origin", candidate.origin)
    }

    // --- Enqueue / Pause / Resume / Retry / Cancel ---
    fun enqueue(
        anime: AnimeSearchResult,
        episode: String,
        qualityPref: String,
        settings: AppSettings,
        explicitCandidate: StreamCandidate? = null,
        estimatedTotalBytes: Long = 0L,
        knownEpisodes: List<String> = emptyList(),
        isAutoRolling: Boolean = false
    ): Long? {
        val keyAl = anime.anilistId.ifBlank { sanitizePathComponent(anime.title) }
        val existingActive = _activeJobs.value.firstOrNull {
            (it.anilistId.ifBlank { sanitizePathComponent(it.title) }) == keyAl &&
                it.episode == episode &&
                (it.status == DownloadStatus.Queued || it.status == DownloadStatus.Downloading || it.status == DownloadStatus.Muxing)
        }
        if (existingActive != null) return null

        val existingPaused = _activeJobs.value.firstOrNull {
            (it.anilistId.ifBlank { sanitizePathComponent(it.title) }) == keyAl &&
                it.episode == episode &&
                it.status == DownloadStatus.Paused
        }
        if (existingPaused != null) {
            jobAnimeMeta[existingPaused.id] = anime
            resume(existingPaused.id, anime, settings)
            return existingPaused.id
        }

        // Reuse any prior Failed job so partial progress on disk is preserved and resumed!
        val existingFailed = _activeJobs.value.firstOrNull {
            (it.anilistId.ifBlank { sanitizePathComponent(it.title) }) == keyAl &&
                it.episode == episode &&
                it.status == DownloadStatus.Failed
        }
        if (existingFailed != null) {
            jobAnimeMeta[existingFailed.id] = anime
            resume(existingFailed.id, anime, settings)
            return existingFailed.id
        }

        val id = nextJobId.getAndIncrement()
        val ctrl = controls.getOrPut(id) { JobControl() }
        jobAnimeMeta[id] = anime
        if (estimatedTotalBytes > 0L) {
            ctrl.authoritativeTotal.set(true)
        }
        val job = DownloadJob(
            id = id,
            animeId = anime.animeId,
            anilistId = anime.anilistId,
            malId = anime.malId,
            title = anime.title,
            format = anime.format,
            episode = episode,
            quality = explicitCandidate?.quality ?: qualityPref,
            mode = settings.mode,
            status = DownloadStatus.Queued,
            totalBytes = estimatedTotalBytes,
            candidate = explicitCandidate
        )
        _activeJobs.update { it + job }
        if (!isAutoRolling) {
            updateRollingBuffers { current ->
                SmartRollingPlanner.recordManualDownload(
                    currentBuffers = current,
                    anime = anime,
                    queuedEpisodes = listOf(episode),
                    qualityPref = qualityPref,
                    knownEpisodes = knownEpisodes,
                    existingSaved = _savedDownloads.value,
                    activeJobs = _activeJobs.value
                )
            }
        }
        DownloadForegroundService.ensureRunning(appContext)
        startJobWorker(id, anime, qualityPref, settings, explicitCandidate)
        return id
    }

    fun updateRollingBuffers(transform: (Map<String, RollingShowBuffer>) -> Map<String, RollingShowBuffer>) {
        val next = transform(_rollingBuffers.value)
        if (next != _rollingBuffers.value) {
            _rollingBuffers.value = next
            store.saveRollingBuffers(next)
        }
    }

    fun seedRollingBuffersIfNeeded(catalog: Map<String, AnimeSearchResult>, defaultQualityPref: String) {
        updateRollingBuffers { cur ->
            SmartRollingPlanner.seedBuffersFromSavedDownloads(cur, _savedDownloads.value, catalog, defaultQualityPref)
        }
    }

    fun recordManualBatchForRolling(
        anime: AnimeSearchResult,
        episodes: List<String>,
        qualityPref: String,
        knownEpisodes: List<String>
    ) {
        updateRollingBuffers { cur ->
            SmartRollingPlanner.recordManualDownload(
                currentBuffers = cur,
                anime = anime,
                queuedEpisodes = episodes,
                qualityPref = qualityPref,
                knownEpisodes = knownEpisodes,
                existingSaved = _savedDownloads.value,
                activeJobs = _activeJobs.value
            )
        }
    }

    private fun isNetworkAllowedForRolling(wifiOnly: Boolean): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return !wifiOnly
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
        return if (wifiOnly) {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        } else {
            true
        }
    }

    private fun freeDiskBytesForDownloads(): Long = runCatching {
        val dir = store.downloadsDir.apply { mkdirs() }
        StatFs(dir.absolutePath).availableBytes
    }.getOrDefault(Long.MAX_VALUE)

    fun runUnifiedAutoCleanAndRolling(
        settings: AppSettings,
        watchedHistory: List<WatchHistoryEntry>,
        catalog: Map<String, AnimeSearchResult>,
        activePlayingKey: Pair<String, String>? = null,
        nowSec: Long = nowUnix()
    ): RollingCyclePlan {
        if (settings.smartRollingDownloads) {
            seedRollingBuffersIfNeeded(catalog, settings.quality)
        }
        val plan = SmartRollingPlanner.planCycle(
            buffers = _rollingBuffers.value,
            savedDownloads = _savedDownloads.value,
            activeJobs = _activeJobs.value,
            watchedHistory = watchedHistory,
            autoCleanEnabled = settings.autoCleanDownloads,
            smartRollingEnabled = settings.smartRollingDownloads,
            networkAllowed = isNetworkAllowedForRolling(settings.smartRollingWifiOnly),
            freeDiskBytes = freeDiskBytesForDownloads(),
            activePlayingKey = activePlayingKey,
            nowSec = nowSec
        )
        if (plan.toDelete.isNotEmpty()) {
            deleteSavedDownloadsInternal(plan.toDelete, reconcileRolling = false)
        }
        if (plan.updatedBuffers != _rollingBuffers.value) {
            _rollingBuffers.value = plan.updatedBuffers
            store.saveRollingBuffers(plan.updatedBuffers)
        }
        if (settings.smartRollingDownloads) {
            for (req in plan.toEnqueue) {
                for (ep in req.episodesToQueue) {
                    enqueue(
                        anime = req.anime,
                        episode = ep,
                        qualityPref = req.qualityPref,
                        settings = settings,
                        explicitCandidate = null,
                        estimatedTotalBytes = 0L,
                        isAutoRolling = true
                    )
                }
            }
        }
        return plan
    }

    fun hasRunningJobs(): Boolean =
        _activeJobs.value.any {
            it.status == DownloadStatus.Queued ||
                it.status == DownloadStatus.Downloading ||
                it.status == DownloadStatus.Muxing
        }

    private fun hasAnyPartialStageFiles(stageDir: File): Boolean {
        if (!stageDir.exists() || !stageDir.isDirectory) return false
        stageDir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.endsWith(".part") && f.length() > 0L) return true
            if (f.isDirectory && f.name == "hls_segs") {
                val hasSeg = f.listFiles()?.any { seg ->
                    seg.isFile && (seg.name.endsWith(".seg") || seg.name.endsWith("_init.mp4")) && seg.length() > 0L
                } == true
                if (hasSeg) return true
            }
        }
        return false
    }

    private suspend fun <T> retryWithBackoff(
        ctrl: JobControl,
        genId: Long,
        maxAttempts: Int = 5,
        block: suspend (attempt: Int) -> T
    ): T {
        var lastErr: Exception = IOException("Network request failed")
        for (attempt in 1..maxAttempts) {
            if (ctrl.shouldStop(genId)) throw CancellationException("Download stopped")
            try {
                return block(attempt)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastErr = e
                val msg = e.message.orEmpty()
                if (ctrl.shouldStop(genId)) throw CancellationException("Download stopped")
                if (msg.contains("HTTP 404") || msg.contains("HTTP 410") || msg.contains("HTTP 401")) {
                    throw e
                }
                if (attempt < maxAttempts) {
                    val backoffMs = (2000L shl minOf(attempt - 1, 4)).coerceAtMost(30_000L)
                    delay(backoffMs)
                }
            }
        }
        throw lastErr
    }

    private fun isNetworkConnected(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun startJobWorker(
        jobId: Long,
        anime: AnimeSearchResult,
        qualityPref: String,
        settings: AppSettings,
        explicitCandidate: StreamCandidate?
    ) {
        val ctrl = controls.getOrPut(jobId) { JobControl() }
        val genId = ctrl.beginGeneration()
        ctrl.cancelRequested.set(false)
        val prevJob = ctrl.coroutineJob
        prevJob?.cancel()
        ctrl.coroutineJob = scope.launch {
            try {
                prevJob?.join()
            } catch (_: CancellationException) {
            }
            if (ctrl.shouldStop(genId)) return@launch
            try {
                ctrl.workerMutex.withLock {
                    if (ctrl.shouldStop(genId)) return@withLock
                    concurrency.withPermit {
                        if (ctrl.shouldStop(genId)) return@withPermit
                        updateJob(jobId) { it.copy(status = DownloadStatus.Downloading, error = null) }

                        // Resolve miruro_id if needed (anime only)
                        var resolvedAnime = anime
                        if (!resolvedAnime.isCinema() && resolvedAnime.miruroId.isBlank()) {
                            val results = MiruroClient.search(settings.miruroBase, anime.title, false)
                            val match = results.firstOrNull { it.anilistId == anime.anilistId } ?: results.firstOrNull()
                                ?: throw IOException("Anime not found on Miruro")
                            resolvedAnime = anime.mergeWith(match)
                        }

                        val epNo = getJob(jobId)?.episode ?: return@withPermit
                        val dlRoot = store.downloadsDir
                        if (!store.hasStorageAccessFor(dlRoot)) {
                            throw IOException("Storage permission required for ${dlRoot.absolutePath} — tap Grant Folder Access in Downloads or Settings")
                        }
                        val stage = stagingDir(jobId).apply { mkdirs() }
                        val stem = formatMediaStem(resolvedAnime, epNo)
                        val (flatFolder, seasonFolder) = resolveDownloadFolderAndSeason(resolvedAnime, epNo)
                        val targetDir = File(dlRoot, flatFolder).apply { mkdirs() }

                        // Build ordered candidate list: explicit/saved first, plus Miruro/Cinema fallbacks on failure
                        val originalExplicit = explicitCandidate
                        val orderedCandidates = mutableListOf<StreamCandidate>()
                        val allCandidates = mutableListOf<StreamCandidate>()
                        if (explicitCandidate != null) {
                            orderedCandidates.add(explicitCandidate)
                            allCandidates.add(explicitCandidate)
                        } else {
                            val cands = fetchCandidatesFor(resolvedAnime, epNo, settings)
                            if (cands.isEmpty()) throw IOException(
                                if (resolvedAnime.isMovieDisplay()) "No streams found for ${resolvedAnime.title}" else "No streams found for $epNo"
                            )
                            allCandidates.addAll(cands)
                            val primaryIdx = MiruroClient.selectQualityIndex(cands, qualityPref)
                            orderedCandidates.add(cands[primaryIdx])
                            cands.forEachIndexed { idx, c -> if (idx != primaryIdx) orderedCandidates.add(c) }
                        }

                        suspend fun downloadWithCandidate(
                            candidate: StreamCandidate,
                            candPool: List<StreamCandidate>
                        ): Triple<File, File?, File?> = coroutineScope {
                            updateJob(jobId) { it.copy(quality = candidate.quality, candidate = candidate) }

                            // For direct HTTP/MP4 downloads, probe Content-Length upfront if not yet known
                            if (!candidate.isHls && !ctrl.authoritativeTotal.get()) {
                                launch {
                                    val est = runCatching { estimateCandidateTotalBytes(candidate) }.getOrDefault(0L)
                                    if (est > 0L && !ctrl.shouldStop(genId) && !ctrl.authoritativeTotal.get()) {
                                        ctrl.authoritativeTotal.set(true)
                                        updateJob(jobId) { cur ->
                                            cur.copy(totalBytes = maxOf(cur.downloadedBytes, est))
                                        }
                                    }
                                }
                            }

                            val subDeferred = async {
                                runCatching {
                                    val resolvedSub = SubtitleEngine.resolveFull(
                                        store,
                                        resolvedAnime.title,
                                        epNo,
                                        settings.mode,
                                        candidate,
                                        candPool,
                                        settings,
                                        mediaKind = resolvedAnime.inferredMediaKind(),
                                        imdbId = CinemaClient.extractImdbId(resolvedAnime),
                                        titleAliases = SubtitleEngine.buildTitleAliases(resolvedAnime),
                                        tmdbId = resolvedAnime.tmdbId?.takeIf { it.isNotBlank() }
                                    )
                                    stageCompanionSubtitle(resolvedSub, stage, stem, candidate)
                                }.getOrNull()
                            }

                            val (videoStageFile, audioStageFile) = if (!candidate.isHls) {
                                val vOut = File(stage, "$stem.mp4.part")
                                downloadDirectResumable(jobId, candidate.videoUrl, buildHeaders(candidate), vOut, ctrl, genId, progressBaseBytes = 0L)
                                val aOut = if (candidate.audioUrl.isNotBlank() && !ctrl.shouldStop(genId)) {
                                    val af = File(stage, "$stem.audio.mp4.part")
                                    val videoDoneBytes = vOut.length()
                                    downloadDirectResumable(jobId, candidate.audioUrl, buildHeaders(candidate), af, ctrl, genId, progressBaseBytes = videoDoneBytes)
                                    af
                                } else null
                                vOut to aOut
                            } else {
                                downloadHlsParallel(jobId, candidate, stage, stem, ctrl, genId)
                            }

                            val stagedSub = if (!ctrl.shouldStop(genId)) subDeferred.await() else {
                                subDeferred.cancel()
                                null
                            }
                            Triple(videoStageFile, audioStageFile, stagedSub)
                        }

                        var resultTriple: Triple<File, File?, File?>? = null
                        var lastErr: Exception? = null
                        var currentCandidate = orderedCandidates.first()
                        val triedUrls = mutableSetOf<String>()

                        for ((attemptIdx, cand) in orderedCandidates.withIndex()) {
                            if (ctrl.shouldStop(genId)) break
                            if (!triedUrls.add(cand.videoUrl)) continue
                            if (attemptIdx > 0) {
                                // Preserve partial progress on disk when offline or when a single candidate fails mid-download.
                                if (hasAnyPartialStageFiles(stage) && !isNetworkConnected()) {
                                    break
                                }
                                if (hasAnyPartialStageFiles(stage)) {
                                    // Do not wipe saved segments/part file when trying another server blindly.
                                    break
                                }
                                cleanupStaging(jobId)
                                stage.mkdirs()
                                ctrl.authoritativeTotal.set(false)
                                updateJob(jobId) {
                                    it.copy(
                                        downloadedBytes = 0L,
                                        totalBytes = 0L,
                                        speedBytesPerSec = 0.0,
                                        completedSegments = 0,
                                        totalSegments = 0
                                    )
                                }
                            }
                            try {
                                currentCandidate = cand
                                resultTriple = downloadWithCandidate(cand, allCandidates)
                                break
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                lastErr = e
                            }
                        }

                        // If only explicitCandidate was given and it failed, resolve Miruro/Cinema candidates for fallback
                        if (resultTriple == null && explicitCandidate != null && !ctrl.shouldStop(genId) && isNetworkConnected()) {
                            val hadPartial = hasAnyPartialStageFiles(stage)
                            val fallbackList = runCatching {
                                fetchCandidatesFor(resolvedAnime, epNo, settings)
                            }.getOrDefault(emptyList())
                            val sameServerRefresh = fallbackList.firstOrNull { cand ->
                                cand.server.equals(explicitCandidate.server, ignoreCase = true) &&
                                    cand.quality.equals(explicitCandidate.quality, ignoreCase = true) &&
                                    cand.videoUrl !in triedUrls
                            }
                            val orderedFallback = if (hadPartial) {
                                // Strictly preserve partial progress: only refresh the same server/quality URL!
                                listOfNotNull(sameServerRefresh)
                            } else if (fallbackList.isNotEmpty()) {
                                val primaryIdx = MiruroClient.selectQualityIndex(fallbackList, qualityPref)
                                buildList {
                                    if (sameServerRefresh != null) add(sameServerRefresh)
                                    val primaryCand = fallbackList[primaryIdx]
                                    if (primaryCand != sameServerRefresh) add(primaryCand)
                                    fallbackList.forEachIndexed { i, c ->
                                        if (i != primaryIdx && c != sameServerRefresh) add(c)
                                    }
                                }
                            } else emptyList()

                            var preserveFirstStaging = sameServerRefresh != null || hadPartial
                            for (cand in orderedFallback) {
                                if (ctrl.shouldStop(genId)) break
                                if (!triedUrls.add(cand.videoUrl)) continue
                                if (preserveFirstStaging && (cand == sameServerRefresh || hadPartial)) {
                                    preserveFirstStaging = false
                                } else {
                                    cleanupStaging(jobId)
                                    stage.mkdirs()
                                    ctrl.authoritativeTotal.set(false)
                                    updateJob(jobId) {
                                        it.copy(
                                            downloadedBytes = 0L,
                                            totalBytes = 0L,
                                            speedBytesPerSec = 0.0,
                                            completedSegments = 0,
                                            totalSegments = 0
                                        )
                                    }
                                }
                                try {
                                    currentCandidate = cand
                                    resultTriple = downloadWithCandidate(cand, fallbackList)
                                    break
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    lastErr = e
                                }
                            }
                        }

                        if (ctrl.cancelRequested.get()) {
                            cleanupStaging(jobId)
                            return@withPermit
                        }
                        if (ctrl.pauseRequested.get() || ctrl.generation.get() != genId) {
                            if (ctrl.pauseRequested.get()) {
                                updateJob(jobId) { it.copy(status = DownloadStatus.Paused, speedBytesPerSec = 0.0) }
                            }
                            return@withPermit
                        }

                        if (resultTriple == null) {
                            updateJob(jobId) {
                                it.copy(
                                    quality = originalExplicit?.quality ?: qualityPref,
                                    candidate = originalExplicit
                                )
                            }
                            throw (lastErr ?: IOException("No valid stream found"))
                        }
                        val (videoStageFile, audioStageFile, stagedSub) = resultTriple

                        // Merge video, separate audio (if any), and Arabic subtitles into a single clean MP4 container
                        updateJob(jobId) { it.copy(status = DownloadStatus.Muxing, speedBytesPerSec = 0.0) }
                        val mergedStageMp4 = File(stage, "$stem.merged.mp4")
                        val hasSubtitleInput = stagedSub != null && stagedSub.exists() && stagedSub.length() > 0L
                        val muxedOk = MediaMuxerHelper.muxToSingleMp4(
                            videoFile = videoStageFile,
                            audioFile = audioStageFile,
                            subtitleFile = stagedSub,
                            outputFile = mergedStageMp4
                        )

                        if (ctrl.cancelRequested.get()) {
                            cleanupStaging(jobId)
                            return@withPermit
                        }
                        if (ctrl.pauseRequested.get() || ctrl.generation.get() != genId) {
                            if (ctrl.pauseRequested.get()) {
                                updateJob(jobId) { it.copy(status = DownloadStatus.Paused, speedBytesPerSec = 0.0) }
                            }
                            return@withPermit
                        }

                        val finalVideo: File
                        var finalAudio: File? = null
                        var finalSub: File? = null
                        var hasEmbeddedSub = false

                        if (muxedOk && mergedStageMp4.exists() && mergedStageMp4.length() > 0L) {
                            finalVideo = File(targetDir, "$stem.mp4")
                            if (finalVideo.exists()) finalVideo.delete()
                            moveFile(mergedStageMp4, finalVideo)
                            // Remove any stale unmerged video or audio files for this episode
                            listOf("ts", "mkv", "webm", "m4v").forEach { oldExt ->
                                File(targetDir, "$stem.$oldExt").takeIf { it.exists() }?.delete()
                            }
                            listOf("ts", "m4a", "mp4").forEach { oldAExt ->
                                File(targetDir, "$stem.audio.$oldAExt").takeIf { it.exists() }?.delete()
                            }
                            runCatching { videoStageFile.delete() }
                            runCatching { audioStageFile?.delete() }
                            hasEmbeddedSub = hasSubtitleInput && MediaMuxerHelper.extractEmbeddedSubtitles(finalVideo).isNotEmpty()
                            if (hasEmbeddedSub) {
                                listOf("ass", "srt", "vtt").forEach { oldSExt ->
                                    File(targetDir, "$stem.$oldSExt").takeIf { it.exists() }?.delete()
                                }
                                runCatching { stagedSub?.delete() }
                            } else if (stagedSub != null && stagedSub.exists() && stagedSub.length() > 0L) {
                                val subExt = stagedSub.extension.ifBlank { "srt" }
                                listOf("ass", "srt", "vtt").filter { it != subExt }.forEach { oldSExt ->
                                    File(targetDir, "$stem.$oldSExt").takeIf { it.exists() }?.delete()
                                }
                                val destS = File(targetDir, "$stem.$subExt")
                                if (destS.exists()) destS.delete()
                                moveFile(stagedSub, destS)
                                finalSub = destS
                            }
                        } else {
                            // Fallback if stream uses an unsupported container/codec for MediaMuxer
                            val finalVideoExt = when {
                                videoStageFile.name.endsWith(".mp4") || videoStageFile.name.endsWith(".mp4.part") -> "mp4"
                                videoStageFile.name.contains(".ts") -> "ts"
                                else -> "mp4"
                            }
                            finalVideo = File(targetDir, "$stem.$finalVideoExt")
                            if (finalVideo.exists()) finalVideo.delete()
                            moveFile(videoStageFile, finalVideo)

                            if (audioStageFile != null && audioStageFile.exists()) {
                                val aExt = when {
                                    audioStageFile.name.endsWith(".m4a") || audioStageFile.name.endsWith(".mp4") || audioStageFile.name.endsWith(".mp4.part") -> "m4a"
                                    audioStageFile.name.contains(".ts") -> "ts"
                                    else -> "m4a"
                                }
                                val destA = File(targetDir, "$stem.audio.$aExt")
                                if (destA.exists()) destA.delete()
                                moveFile(audioStageFile, destA)
                                finalAudio = destA
                            }

                            if (stagedSub != null && stagedSub.exists()) {
                                val destS = File(targetDir, "$stem.${stagedSub.extension}")
                                if (destS.exists()) destS.delete()
                                moveFile(stagedSub, destS)
                                finalSub = destS
                            }
                        }

                        // Merge skip times (Miruro + AniSkip v2 fallback)
                        val mergedSkip = buildMergedSkipTimes(currentCandidate.skipTimes, resolvedAnime.malId, epNo)
                        val dlNow = nowUnix()
                        val sidecarFile = File(targetDir, "$stem.ani.json")
                        val sidecar = EpisodeSidecarMeta(
                            animeId = resolvedAnime.animeId,
                            anilistId = resolvedAnime.anilistId,
                            malId = resolvedAnime.malId,
                            title = resolvedAnime.title,
                            seasonName = seasonFolder,
                            episode = epNo,
                            skipTimes = mergedSkip,
                            durationSecs = 0.0,
                            hasEmbeddedSubtitle = hasEmbeddedSub,
                            progressPercent = 0f,
                            lastOpenedAt = dlNow,
                            reached90At = null,
                            pinned = false
                        )
                        store.writeAtomic(sidecarFile, sidecar.toJson().toString(2))

                        cleanupStaging(jobId)

                        val saved = SavedDownload(
                            id = "${resolvedAnime.anilistId.ifBlank { flatFolder }}:$epNo",
                            animeId = resolvedAnime.animeId,
                            anilistId = resolvedAnime.anilistId,
                            malId = resolvedAnime.malId,
                            title = resolvedAnime.title,
                            seasonName = seasonFolder,
                            episode = epNo,
                            videoPath = finalVideo.absolutePath,
                            audioPath = finalAudio?.absolutePath,
                            subtitlePath = finalSub?.absolutePath,
                            sidecarPath = sidecarFile.absolutePath,
                            fileSizeBytes = finalVideo.length() + (finalAudio?.length() ?: 0L),
                            skipTimes = mergedSkip,
                            coverUrl = resolvedAnime.coverUrl,
                            hasEmbeddedSubtitle = hasEmbeddedSub,
                            progressPercent = 0f,
                            lastOpenedAt = dlNow,
                            reached90At = null,
                            pinned = false
                        )

                        _savedDownloads.update { cur ->
                            val next = (listOf(saved) + cur.filterNot { it.videoPath == saved.videoPath || it.id == saved.id })
                            store.saveSavedDownloadsManifest(next)
                            next
                        }
                        _activeJobs.update { list -> list.filterNot { it.id == jobId } }
                        controls.remove(jobId)
                        jobAnimeMeta.remove(jobId)
                    }
                }
            } catch (e: CancellationException) {
                handleWorkerFailure(jobId, ctrl, genId, "Download interrupted")
            } catch (e: Exception) {
                handleWorkerFailure(jobId, ctrl, genId, e.message ?: "Download failed")
            }
        }
    }

    private fun handleWorkerFailure(jobId: Long, ctrl: JobControl, genId: Long, errMsg: String) {
        if (ctrl.generation.get() != genId) {
            return
        }
        if (ctrl.cancelRequested.get()) {
            cleanupStaging(jobId)
            _activeJobs.update { list -> list.filterNot { it.id == jobId } }
            controls.remove(jobId)
            jobAnimeMeta.remove(jobId)
        } else if (ctrl.pauseRequested.get()) {
            updateJob(jobId) { it.copy(status = DownloadStatus.Paused, speedBytesPerSec = 0.0) }
        } else {
            updateJob(jobId) { it.copy(status = DownloadStatus.Failed, speedBytesPerSec = 0.0, error = errMsg) }
        }
    }

    fun pause(jobId: Long) {
        val ctrl = controls[jobId] ?: return
        ctrl.pauseRequested.set(true)
        ctrl.cancelActiveCalls()
        ctrl.coroutineJob?.cancel()
        updateJob(jobId) { it.copy(status = DownloadStatus.Paused, speedBytesPerSec = 0.0) }
    }

    fun resume(jobId: Long, anime: AnimeSearchResult, settings: AppSettings) {
        val job = getJob(jobId) ?: return
        jobAnimeMeta[jobId] = anime
        updateJob(jobId) { it.copy(status = DownloadStatus.Queued, error = null) }
        DownloadForegroundService.ensureRunning(appContext)
        startJobWorker(jobId, anime, job.quality, settings, job.candidate)
    }

    fun resume(jobId: Long) {
        val job = getJob(jobId) ?: return
        val anime = jobAnimeMeta[jobId] ?: AnimeSearchResult(
            animeId = job.animeId.ifBlank { job.anilistId },
            anilistId = job.anilistId,
            malId = job.malId,
            title = job.title,
            format = job.format
        )
        resume(jobId, anime, store.loadSettings())
    }

    fun pauseAll() {
        _activeJobs.value
            .filter { it.status == DownloadStatus.Downloading || it.status == DownloadStatus.Queued }
            .forEach { pause(it.id) }
    }

    fun resumeAll() {
        val settings = store.loadSettings()
        _activeJobs.value
            .filter { it.status == DownloadStatus.Paused }
            .forEach { job ->
                val anime = jobAnimeMeta[job.id] ?: AnimeSearchResult(
                    animeId = job.animeId.ifBlank { job.anilistId },
                    anilistId = job.anilistId,
                    malId = job.malId,
                    title = job.title,
                    format = job.format
                )
                resume(job.id, anime, settings)
            }
    }

    fun cancelAll() {
        _activeJobs.value.map { it.id }.forEach { cancel(it) }
    }

    fun retry(jobId: Long, anime: AnimeSearchResult, settings: AppSettings) {
        resume(jobId, anime, settings)
    }

    fun cancel(jobId: Long) {
        val ctrl = controls.remove(jobId)
        jobAnimeMeta.remove(jobId)
        ctrl?.cancelRequested?.set(true)
        ctrl?.cancelActiveCalls()
        val running = ctrl?.coroutineJob
        running?.cancel()
        _activeJobs.update { list -> list.filterNot { it.id == jobId } }
        scope.launch {
            runCatching { running?.join() }
            cleanupStaging(jobId)
        }
    }

    fun dismissFailed() {
        val failedIds = _activeJobs.value.filter { it.status == DownloadStatus.Failed }.map { it.id }
        failedIds.forEach { cleanupStaging(it); controls.remove(it); jobAnimeMeta.remove(it) }
        _activeJobs.update { list -> list.filterNot { it.status == DownloadStatus.Failed } }
    }

    // --- Direct MP4 Resumable Downloader ---
    private suspend fun downloadDirectResumable(
        jobId: Long,
        url: String,
        headers: Map<String, String>,
        outFile: File,
        ctrl: JobControl,
        genId: Long,
        progressBaseBytes: Long = 0L
    ) {
        val client = HttpClient.clientWithTimeout(15, 30)
        var consecutiveFailures = 0
        var totalReconnects = 0
        var consecutive416Unknown = 0
        var transient403Count = 0
        var lastMadeProgress = false
        var emaSpeed = 0.0
        var lastTick = System.currentTimeMillis()
        var tickBytes = 0L
        var knownPartTotal = 0L

        while (consecutiveFailures < 8 && totalReconnects < 64) {
            if (ctrl.shouldStop(genId)) return
            if (totalReconnects > 0) {
                val backoffMs = if (lastMadeProgress) {
                    500L
                } else {
                    (2000L shl minOf((consecutiveFailures - 1).coerceAtLeast(0), 4)).coerceAtMost(30_000L)
                }
                delay(backoffMs)
                if (ctrl.shouldStop(genId)) return
            }
            lastMadeProgress = false

            val existing = if (outFile.exists()) outFile.length() else 0L
            if (knownPartTotal > 0L && existing >= knownPartTotal) {
                ctrl.authoritativeTotal.set(true)
                updateJob(jobId) {
                    it.copy(
                        downloadedBytes = progressBaseBytes + existing,
                        totalBytes = maxOf(it.totalBytes, progressBaseBytes + knownPartTotal),
                        speedBytesPerSec = 0.0
                    )
                }
                return
            }

            val req = Request.Builder()
                .url(url)
                .header("User-Agent", HttpClient.CHROME_UA)
                .header("Accept-Encoding", "identity")
                .header("Connection", "keep-alive")
                .apply {
                    headers.forEach { (k, v) -> if (v.isNotBlank()) header(k, v) }
                    if (existing > 0L) header("Range", "bytes=$existing-")
                }.build()

            var attemptBytesRead = 0L
            var ignoredRange = false
            val call = client.newCall(req)
            ctrl.activeCalls.add(call)
            try {
                call.execute().use { resp ->
                    if (resp.code == 416) {
                        val total = knownPartTotal.takeIf { it > 0L } ?: HttpClient.headContentLength(url, headers, 5)
                        if (total > 0L && existing == total) {
                            ctrl.authoritativeTotal.set(true)
                            updateJob(jobId) {
                                it.copy(
                                    downloadedBytes = progressBaseBytes + existing,
                                    totalBytes = maxOf(it.totalBytes, progressBaseBytes + total),
                                    speedBytesPerSec = 0.0
                                )
                            }
                            return
                        }
                        if (total > 0L) {
                            consecutive416Unknown = 0
                            if (existing > total) {
                                outFile.delete()
                            }
                        } else {
                            consecutive416Unknown++
                            if (consecutive416Unknown >= 2) {
                                outFile.delete()
                                consecutive416Unknown = 0
                            }
                        }
                        consecutiveFailures++
                        totalReconnects++
                        return@use
                    }
                    consecutive416Unknown = 0
                    if (resp.code == 403) {
                        transient403Count++
                        if (transient403Count > 2) {
                            consecutiveFailures = 999
                        }
                        throw IOException("Server rejected stream (HTTP 403)")
                    }
                    if (resp.code in setOf(401, 404, 410, 451)) {
                        // Permanent URL failure (expired token / missing); fail fast so next server candidate can run
                        consecutiveFailures = 999
                        throw IOException("Server rejected stream (HTTP ${resp.code})")
                    }
                    transient403Count = 0
                    if (!resp.isSuccessful) {
                        throw IOException("HTTP ${resp.code}")
                    }
                    val ct = resp.header("Content-Type").orEmpty().lowercase()
                    if (ct.contains("text/html") || ct.contains("mpegurl")) {
                        consecutiveFailures = 999
                        throw IOException("Unexpected content type: $ct")
                    }
                    val append = resp.code == 206 && existing > 0L
                    ignoredRange = resp.code == 200 && existing > 0L
                    val contentRangeTotal = if (resp.code == 206) {
                        resp.header("Content-Range")?.substringAfter('/', "")?.trim()?.toLongOrNull() ?: 0L
                    } else 0L
                    val contentLen = resp.header("Content-Length")?.toLongOrNull() ?: 0L
                    val partTotalBytes = when {
                        contentRangeTotal > 0L -> contentRangeTotal
                        append && contentLen > 0L -> existing + contentLen
                        contentLen > 0L -> contentLen
                        knownPartTotal > 0L -> knownPartTotal
                        else -> HttpClient.headContentLength(url, headers, 5)
                    }
                    if (partTotalBytes > 0L) {
                        knownPartTotal = maxOf(knownPartTotal, partTotalBytes)
                        ctrl.authoritativeTotal.set(true)
                        val combinedTotal = progressBaseBytes + knownPartTotal
                        updateJob(jobId) { it.copy(totalBytes = maxOf(it.totalBytes, combinedTotal)) }
                    }

                    val bodyStream = resp.body?.byteStream() ?: throw IOException("Empty response body")
                    FileOutputStream(outFile, append).use { fos ->
                        val buf = ByteArray(256 * 1024)
                        var current = if (append) existing else 0L
                        updateJob(jobId) {
                            it.copy(downloadedBytes = progressBaseBytes + current)
                        }
                        while (true) {
                            if (ctrl.shouldStop(genId)) return
                            val read = bodyStream.read(buf)
                            if (read < 0) break
                            fos.write(buf, 0, read)
                            current += read
                            attemptBytesRead += read
                            tickBytes += read
                            val now = System.currentTimeMillis()
                            val dt = now - lastTick
                            if (dt >= 220L) {
                                val inst = tickBytes * 1000.0 / dt
                                emaSpeed = if (emaSpeed <= 0.0) inst else emaSpeed * 0.65 + inst * 0.35
                                lastTick = now
                                tickBytes = 0L
                                val shownBytes = progressBaseBytes + current
                                updateJob(jobId) {
                                    it.copy(
                                        downloadedBytes = shownBytes,
                                        totalBytes = if (it.totalBytes > 0L) maxOf(it.totalBytes, shownBytes) else it.totalBytes,
                                        speedBytesPerSec = emaSpeed
                                    )
                                }
                            }
                        }
                        fos.flush()
                        if (knownPartTotal > 0L && current < knownPartTotal) {
                            throw IOException("Stream truncated ($current/$knownPartTotal bytes)")
                        }
                    }
                    val doneBytes = progressBaseBytes + outFile.length()
                    updateJob(jobId) {
                        it.copy(
                            downloadedBytes = doneBytes,
                            totalBytes = maxOf(it.totalBytes, doneBytes),
                            speedBytesPerSec = 0.0
                        )
                    }
                    return
                }
            } catch (e: IOException) {
                if (ctrl.shouldStop(genId)) return
                if (consecutiveFailures >= 999) throw e
                if (attemptBytesRead > 0L && !ignoredRange) {
                    consecutiveFailures = 0
                    lastMadeProgress = true
                } else {
                    consecutiveFailures++
                }
                totalReconnects++
                if (consecutiveFailures >= 8 || totalReconnects >= 64) throw e
            } finally {
                ctrl.activeCalls.remove(call)
            }
        }
        throw IOException("Direct download failed after retries")
    }

    // --- Balanced Parallel HLS Segment Downloader (with AES-128, fMP4 INIT/BYTERANGE & Per-Segment Pause/Resume) ---
    private data class HlsSegment(
        val index: Int,
        val url: String,
        val keyUrl: String? = null,
        val ivHex: String? = null,
        val byteRangeHeader: String? = null,
        val durationSecs: Double = 0.0,
        val byteRangeLen: Long = 0L
    )

    private data class HlsPlaylistData(
        val segments: List<HlsSegment>,
        val initMapUrl: String? = null,
        val initByteRangeHeader: String? = null,
        val initByteRangeLen: Long = 0L,
        val totalDurationSecs: Double = 0.0,
        val byterangeTotalBytes: Long = 0L,
        val variantBandwidthBps: Long = 0L,
        val embeddedAudioPlaylistUrl: String? = null
    )

    private suspend fun downloadHlsParallel(
        jobId: Long,
        candidate: StreamCandidate,
        stageDir: File,
        stem: String,
        ctrl: JobControl,
        genId: Long
    ): Pair<File, File?> = coroutineScope {
        val headers = buildHeaders(candidate)
        val segsDir = File(stageDir, "hls_segs").apply { mkdirs() }

        val videoPl = retryWithBackoff(ctrl, genId, maxAttempts = 5) {
            resolveHlsPlaylistData(candidate.videoUrl, headers)
        }
        val videoSegs = videoPl.segments
        if (videoSegs.isEmpty()) throw IOException("No HLS segments found in playlist")
        val effAudioUrl = candidate.audioUrl.ifBlank { videoPl.embeddedAudioPlaylistUrl.orEmpty() }
        val audioPl = if (effAudioUrl.isNotBlank()) {
            retryWithBackoff(ctrl, genId, maxAttempts = 5) {
                resolveHlsPlaylistData(effAudioUrl, headers)
            }
        } else HlsPlaylistData(emptyList())
        val audioSegs = audioPl.segments

        validateOrInitHlsMeta(
            segsDir = segsDir,
            vCount = videoSegs.size,
            aCount = audioSegs.size,
            hasVInit = videoPl.initMapUrl != null,
            hasAInit = audioPl.initMapUrl != null
        )

        // Upfront stable total size calculation BEFORE starting segment downloads
        val totalSegmentsCount = videoSegs.size + audioSegs.size
        val upfrontEst = run {
            val vDef = async(Dispatchers.IO) { estimatePlaylistBytesFromData(videoPl, headers) }
            val aDef = async(Dispatchers.IO) {
                if (audioSegs.isNotEmpty()) estimatePlaylistBytesFromData(audioPl, headers) else 0L
            }
            vDef.await() + aDef.await()
        }
        if (upfrontEst > 0L) {
            ctrl.authoritativeTotal.set(true)
        }

        // Fetch fMP4 init segments (#EXT-X-MAP) if present (with retries)
        val vInitFile = videoPl.initMapUrl?.let { mapUrl ->
            val f = File(segsDir, "v_init.mp4")
            if (!f.exists() || f.length() == 0L) {
                val initBytes = retryWithBackoff(ctrl, genId, maxAttempts = 5) {
                    HttpClient.getBytesStreaming(
                        mapUrl,
                        headers,
                        connectTimeoutSec = 15,
                        readTimeoutSec = 30,
                        rangeHeader = videoPl.initByteRangeHeader,
                        shouldCancel = { ctrl.shouldStop(genId) },
                        activeCalls = ctrl.activeCalls
                    )
                }
                f.writeBytes(initBytes)
            }
            f
        }
        val aInitFile = audioPl.initMapUrl?.let { mapUrl ->
            val f = File(segsDir, "a_init.mp4")
            if (!f.exists() || f.length() == 0L) {
                val initBytes = retryWithBackoff(ctrl, genId, maxAttempts = 5) {
                    HttpClient.getBytesStreaming(
                        mapUrl,
                        headers,
                        connectTimeoutSec = 15,
                        readTimeoutSec = 30,
                        rangeHeader = audioPl.initByteRangeHeader,
                        shouldCancel = { ctrl.shouldStop(genId) },
                        activeCalls = ctrl.activeCalls
                    )
                }
                f.writeBytes(initBytes)
            }
            f
        }

        val downloadedBytes = AtomicLong((vInitFile?.length() ?: 0L) + (aInitFile?.length() ?: 0L))
        val completedVideoBytes = AtomicLong(0L)
        val completedVideoCount = AtomicLong(0L)
        val completedAudioBytes = AtomicLong(0L)
        val completedAudioCount = AtomicLong(0L)
        val keyCache = ConcurrentHashMap<String, ByteArray>()

        // Seed already downloaded segments cleanly separated by video/audio on resume
        for (s in videoSegs) {
            val f = File(segsDir, "v_%05d.seg".format(java.util.Locale.US, s.index))
            if (f.exists() && f.length() > 0L) {
                val len = f.length()
                downloadedBytes.addAndGet(len)
                completedVideoBytes.addAndGet(len)
                completedVideoCount.incrementAndGet()
            }
        }
        for (s in audioSegs) {
            val f = File(segsDir, "a_%05d.seg".format(java.util.Locale.US, s.index))
            if (f.exists() && f.length() > 0L) {
                val len = f.length()
                downloadedBytes.addAndGet(len)
                completedAudioBytes.addAndGet(len)
                completedAudioCount.incrementAndGet()
            }
        }

        val initialBytes = downloadedBytes.get()
        val initialSegs = (completedVideoCount.get() + completedAudioCount.get()).toInt()
        updateJob(jobId) { cur ->
            val lockedTotal = when {
                upfrontEst > 0L -> maxOf(initialBytes, upfrontEst)
                cur.totalBytes > 0L -> maxOf(initialBytes, cur.totalBytes)
                else -> 0L
            }
            cur.copy(
                downloadedBytes = initialBytes,
                totalBytes = lockedTotal,
                completedSegments = initialSegs,
                totalSegments = totalSegmentsCount
            )
        }

        // Progress reporter: keeps upfront total locked (only smoothly raising ceiling if downloadedBytes exceeds it),
        // and updates incremental downloadedBytes + segment counts every ~220ms.
        val progressJob = launch {
            var ema = 0.0
            var lastTime = System.currentTimeMillis()
            var lastBytes = downloadedBytes.get()
            while (isActive && !ctrl.shouldStop(genId)) {
                delay(220L)
                val now = System.currentTimeMillis()
                val curBytes = downloadedBytes.get().coerceAtLeast(0L)
                val dt = (now - lastTime).coerceAtLeast(1L)
                val delta = (curBytes - lastBytes).coerceAtLeast(0L)
                val inst = delta * 1000.0 / dt
                ema = if (ema <= 0.0) inst else ema * 0.65 + inst * 0.35
                lastTime = now
                lastBytes = curBytes

                val vDone = completedVideoCount.get()
                val aDone = completedAudioCount.get()
                val doneSegs = (vDone + aDone).toInt()

                // Only compute once as last resort if upfront estimation failed, then lock it.
                var oneShotEst = 0L
                if (!ctrl.authoritativeTotal.get() && vDone >= minOf(6L, videoSegs.size.toLong()) && vDone > 0L) {
                    val vEst = ((completedVideoBytes.get().toDouble() / vDone.toDouble()) * videoSegs.size.toDouble()).toLong()
                    val aEst = if (audioSegs.isEmpty()) 0L else if (aDone > 0L) {
                        ((completedAudioBytes.get().toDouble() / aDone.toDouble()) * audioSegs.size.toDouble()).toLong()
                    } else 0L
                    oneShotEst = maxOf(curBytes, (vInitFile?.length() ?: 0L) + (aInitFile?.length() ?: 0L) + vEst + aEst)
                    if (oneShotEst > 0L) {
                        ctrl.authoritativeTotal.set(true)
                    }
                }

                updateJob(jobId) { cur ->
                    val nextTotal = when {
                        oneShotEst > 0L -> maxOf(curBytes, oneShotEst)
                        cur.totalBytes > 0L -> maxOf(cur.totalBytes, curBytes)
                        else -> 0L
                    }
                    cur.copy(
                        downloadedBytes = curBytes,
                        totalBytes = nextTotal,
                        speedBytesPerSec = ema,
                        completedSegments = doneSegs,
                        totalSegments = totalSegmentsCount
                    )
                }
            }
        }

        try {
            val allTasks = (
                videoSegs.map { Triple(true, it, File(segsDir, "v_%05d.seg".format(java.util.Locale.US, it.index))) } +
                    audioSegs.map { Triple(false, it, File(segsDir, "a_%05d.seg".format(java.util.Locale.US, it.index))) }
                ).filter { (_, _, targetFile) -> !(targetFile.exists() && targetFile.length() > 0L) }

            val nextTaskIdx = AtomicInteger(0)
            val abortWorkers = AtomicBoolean(false)
            val firstError = AtomicReference<Exception?>(null)
            val workerCount = minOf(4, allTasks.size)
            supervisorScope {
                (0 until workerCount).map {
                    async(Dispatchers.IO) {
                        while (true) {
                            if (ctrl.shouldStop(genId) || abortWorkers.get()) return@async
                            val taskIdx = nextTaskIdx.getAndIncrement()
                            if (taskIdx >= allTasks.size) break
                            val (isVideo, seg, targetFile) = allTasks[taskIdx]
                            var lastErr: Exception? = null
                            var succeeded = false
                            var seg403Count = 0
                            for (attempt in 1..6) {
                                if (ctrl.shouldStop(genId) || abortWorkers.get()) return@async
                                var attemptBytes = 0L
                                try {
                                    var bytes = HttpClient.getBytesStreaming(
                                        url = seg.url,
                                        headers = headers,
                                        connectTimeoutSec = 15,
                                        readTimeoutSec = 30,
                                        rangeHeader = seg.byteRangeHeader,
                                        shouldCancel = { ctrl.shouldStop(genId) },
                                        activeCalls = ctrl.activeCalls
                                    ) { chunkLen ->
                                        attemptBytes += chunkLen
                                        downloadedBytes.addAndGet(chunkLen)
                                    }
                                    if (seg.keyUrl != null) {
                                        val key = keyCache.getOrPut(seg.keyUrl) {
                                            HttpClient.getBytes(seg.keyUrl, headers, timeoutSec = 12)
                                        }
                                        bytes = decryptAes128(bytes, key, seg.ivHex, seg.index)
                                    }
                                    if (bytes.isEmpty()) throw IOException("Empty HLS segment ${seg.index}")
                                    val part = File(targetFile.parentFile, "${targetFile.name}.part")
                                    part.writeBytes(bytes)
                                    if (!part.renameTo(targetFile)) {
                                        targetFile.writeBytes(bytes)
                                        part.delete()
                                    }
                                    val segLen = bytes.size.toLong()
                                    val diff = segLen - attemptBytes
                                    if (diff != 0L) {
                                        downloadedBytes.addAndGet(diff)
                                    }
                                    if (isVideo) {
                                        completedVideoBytes.addAndGet(segLen)
                                        completedVideoCount.incrementAndGet()
                                    } else {
                                        completedAudioBytes.addAndGet(segLen)
                                        completedAudioCount.incrementAndGet()
                                    }
                                    succeeded = true
                                    break
                                } catch (e: CancellationException) {
                                    if (attemptBytes > 0L) {
                                        downloadedBytes.addAndGet(-attemptBytes)
                                    }
                                    throw e
                                } catch (e: Exception) {
                                    if (attemptBytes > 0L) {
                                        downloadedBytes.addAndGet(-attemptBytes)
                                    }
                                    lastErr = e
                                    if (ctrl.shouldStop(genId)) return@async
                                    val msg = e.message.orEmpty()
                                    if (msg.contains("HTTP 403")) {
                                        seg403Count++
                                        if (seg403Count > 2) break
                                    } else if (msg.contains("HTTP 401") || msg.contains("HTTP 404") || msg.contains("HTTP 410")) {
                                        break
                                    }
                                    if (attempt < 6) {
                                        val retryAfterSec = Regex("""Retry-After:\s*(\d+)""")
                                            .find(msg)
                                            ?.groupValues
                                            ?.getOrNull(1)
                                            ?.toLongOrNull()
                                            ?.coerceIn(2L, 30L)
                                        val backoffMs = when {
                                            retryAfterSec != null -> retryAfterSec * 1000L
                                            msg.contains("HTTP 429") -> (2000L * attempt).coerceAtMost(30_000L)
                                            else -> (2000L shl minOf(attempt - 1, 4)).coerceAtMost(30_000L)
                                        }
                                        delay(backoffMs)
                                    }
                                }
                            }
                            if (!succeeded) {
                                firstError.compareAndSet(null, lastErr ?: IOException("Failed HLS segment ${seg.index}"))
                                abortWorkers.set(true)
                                return@async
                            }
                        }
                    }
                }.awaitAll()
            }
            firstError.get()?.let { throw it }
        } finally {
            progressJob.cancel()
        }

        val vExt = if (vInitFile != null) "mp4" else "ts"
        if (ctrl.shouldStop(genId)) {
            return@coroutineScope File(stageDir, "$stem.$vExt") to null
        }

        // Concatenate video segments (with fMP4 init segment first when present)
        val vOut = File(stageDir, "$stem.$vExt")
        FileOutputStream(vOut).use { fos ->
            val buf = ByteArray(256 * 1024)
            vInitFile?.let { initF ->
                FileInputStream(initF).use { fis ->
                    while (true) {
                        val r = fis.read(buf)
                        if (r < 0) break
                        fos.write(buf, 0, r)
                    }
                }
            }
            for (s in videoSegs) {
                val sf = File(segsDir, "v_%05d.seg".format(java.util.Locale.US, s.index))
                FileInputStream(sf).use { fis ->
                    while (true) {
                        val r = fis.read(buf)
                        if (r < 0) break
                        fos.write(buf, 0, r)
                    }
                }
            }
            fos.flush()
        }

        var aOut: File? = null
        if (audioSegs.isNotEmpty()) {
            val aExt = if (aInitFile != null) "m4a" else "ts"
            val af = File(stageDir, "$stem.audio.$aExt")
            FileOutputStream(af).use { fos ->
                val buf = ByteArray(256 * 1024)
                aInitFile?.let { initF ->
                    FileInputStream(initF).use { fis ->
                        while (true) {
                            val r = fis.read(buf)
                            if (r < 0) break
                            fos.write(buf, 0, r)
                        }
                    }
                }
                for (s in audioSegs) {
                    val sf = File(segsDir, "a_%05d.seg".format(java.util.Locale.US, s.index))
                    FileInputStream(sf).use { fis ->
                        while (true) {
                            val r = fis.read(buf)
                            if (r < 0) break
                            fos.write(buf, 0, r)
                        }
                    }
                }
                fos.flush()
            }
            aOut = af
        }
        val finalTotal = vOut.length() + (aOut?.length() ?: 0L)
        updateJob(jobId) {
            it.copy(
                downloadedBytes = finalTotal,
                totalBytes = finalTotal,
                speedBytesPerSec = 0.0,
                completedSegments = totalSegmentsCount,
                totalSegments = totalSegmentsCount
            )
        }
        vOut to aOut
    }

    private fun resolveHlsPlaylistData(
        playlistUrl: String,
        headers: Map<String, String>,
        depth: Int = 0,
        inheritedBandwidthBps: Long = 0L
    ): HlsPlaylistData {
        if (depth > 2) return HlsPlaylistData(emptyList())
        val (finalUrl, m3u8) = HttpClient.getTextWithFinalUrl(playlistUrl, headers, timeoutSec = 15)
        if (!m3u8.contains("#EXTM3U")) return HlsPlaylistData(emptyList())
        if (m3u8.contains("#EXT-X-STREAM-INF")) {
            val (bestUrl, bwBps, audioUrl) = pickHighestBandwidthVariant(m3u8, finalUrl)
                ?: return HlsPlaylistData(emptyList())
            val resolved = resolveHlsPlaylistData(bestUrl, headers, depth + 1, bwBps)
            return resolved.copy(embeddedAudioPlaylistUrl = resolved.embeddedAudioPlaylistUrl ?: audioUrl)
        }
        val uriRe = Regex("""URI="([^"]+)"""")
        val brAttrRe = Regex("""BYTERANGE="([^"]+)"""")
        var curKeyUrl: String? = null
        var curIvHex: String? = null
        var initMapUrl: String? = null
        var initByteRangeHeader: String? = null
        var initByteRangeLen = 0L
        var seqStart = 0
        var pendingRange: Triple<Long, Long, Long>? = null
        var nextImplicitOffset = 0L
        var pendingDur = 0.0
        var totalDur = 0.0
        var byterangeTotal = 0L
        val out = mutableListOf<HlsSegment>()

        fun parseByteRangeSpec(spec: String): Triple<Long, Long, Long>? {
            val clean = spec.trim()
            val lenStr = clean.substringBefore('@')
            val len = lenStr.toLongOrNull()?.takeIf { it > 0L } ?: return null
            val offset = if (clean.contains('@')) {
                clean.substringAfter('@').toLongOrNull() ?: nextImplicitOffset
            } else {
                nextImplicitOffset
            }
            nextImplicitOffset = offset + len
            return Triple(offset, offset + len - 1L, len)
        }

        for (rawLine in m3u8.lineSequence()) {
            val line = rawLine.trim()
            if (line.isBlank()) continue
            if (line.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
                seqStart = line.substringAfter(':').trim().toIntOrNull() ?: 0
            } else if (line.startsWith("#EXT-X-MAP:") && initMapUrl == null) {
                initMapUrl = uriRe.find(line)?.groupValues?.get(1)?.let { MiruroClient.resolveM3u8Url(finalUrl, it) }
                brAttrRe.find(line)?.groupValues?.get(1)?.let { spec ->
                    parseByteRangeSpec(spec)?.let { (start, end, len) ->
                        initByteRangeHeader = "bytes=$start-$end"
                        initByteRangeLen = len
                    }
                }
            } else if (line.startsWith("#EXTINF:")) {
                pendingDur = line.removePrefix("#EXTINF:").substringBefore(',').trim().toDoubleOrNull()?.takeIf { it > 0.0 } ?: 0.0
            } else if (line.startsWith("#EXT-X-BYTERANGE:")) {
                pendingRange = parseByteRangeSpec(line.removePrefix("#EXT-X-BYTERANGE:"))
            } else if (line.startsWith("#EXT-X-KEY:")) {
                val (kUrl, ivHex) = parseHlsKeyTag(line, finalUrl)
                curKeyUrl = kUrl
                curIvHex = ivHex
            } else if (!line.startsWith("#")) {
                val rangeTriple = pendingRange
                pendingRange = null
                val rangeHeader = rangeTriple?.let { (start, end, _) -> "bytes=$start-$end" }
                val brLen = rangeTriple?.third ?: 0L
                if (brLen > 0L) byterangeTotal += brLen
                val dur = pendingDur
                pendingDur = 0.0
                totalDur += dur
                out.add(
                    HlsSegment(
                        index = seqStart + out.size,
                        url = MiruroClient.resolveM3u8Url(finalUrl, line),
                        keyUrl = curKeyUrl,
                        ivHex = curIvHex,
                        byteRangeHeader = rangeHeader,
                        durationSecs = dur,
                        byteRangeLen = brLen
                    )
                )
            }
        }
        return HlsPlaylistData(
            segments = out,
            initMapUrl = initMapUrl,
            initByteRangeHeader = initByteRangeHeader,
            initByteRangeLen = initByteRangeLen,
            totalDurationSecs = totalDur,
            byterangeTotalBytes = byterangeTotal,
            variantBandwidthBps = inheritedBandwidthBps
        )
    }

    private fun decryptAes128(data: ByteArray, key: ByteArray, ivHex: String?, seqIndex: Int): ByteArray {
        val iv = ByteArray(16)
        if (!ivHex.isNullOrBlank()) {
            val padded = ivHex.padStart(32, '0').takeLast(32)
            for (i in 0 until 16) {
                iv[i] = padded.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
        } else {
            val v = seqIndex.toLong()
            for (i in 0 until 8) {
                iv[15 - i] = ((v ushr (i * 8)) and 0xFF).toByte()
            }
        }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(data)
    }

    private fun stageCompanionSubtitle(
        resolved: ResolvedSubtitle,
        stageDir: File,
        stem: String,
        candidate: StreamCandidate
    ): File? = when (resolved) {
        ResolvedSubtitle.None -> null
        is ResolvedSubtitle.LocalExternalArabic -> {
            val src = File(resolved.path)
            if (src.exists()) {
                val dst = File(stageDir, "$stem.${src.extension.ifBlank { "srt" }}")
                src.copyTo(dst, overwrite = true)
                dst
            } else null
        }
        is ResolvedSubtitle.LocalAutoTranslatedArabic -> {
            val src = File(resolved.path)
            if (src.exists()) {
                val dst = File(stageDir, "$stem.${src.extension.ifBlank { "srt" }}")
                src.copyTo(dst, overwrite = true)
                dst
            } else null
        }
        is ResolvedSubtitle.RemoteNativeArabic -> {
            val text = SubtitleEngine.downloadSubtitleText(resolved.url, candidate.referer, candidate.origin)
            val ext = SubtitleEngine.detectSubFormat(text, resolved.url)
            val dst = File(stageDir, "$stem.$ext")
            dst.writeText(text, Charsets.UTF_8)
            dst
        }
    }

    private fun buildMergedSkipTimes(miruroSkip: String, malId: String, epNo: String): String {
        val segs = MiruroClient.parseSkipSegments(miruroSkip).toMutableList()
        val hasOp = segs.any { it.kind == "op" }
        val hasEd = segs.any { it.kind == "ed" }
        if ((!hasOp || !hasEd) && malId.isNotBlank()) {
            val aniSkip = ExternalApis.fetchAniSkipSegments(malId, epNo)
            for (s in aniSkip) {
                if ((s.kind == "op" && !hasOp) || (s.kind == "ed" && !hasEd) || s.kind == "recap") {
                    segs.add(s)
                }
            }
        }
        return segs.joinToString(",") { "${it.kind}:%.2f-%.2f".format(java.util.Locale.US, it.startSecs, it.endSecs) }
    }

    private fun moveFile(src: File, dst: File) {
        if (!src.renameTo(dst)) {
            src.copyTo(dst, overwrite = true)
            src.delete()
        }
    }

    private fun cleanupStaging(jobId: Long) {
        val dir = stagingDir(jobId)
        if (dir.exists()) dir.deleteRecursively()
        val parent = File(store.downloadsDir, ".ani-part")
        if (parent.exists() && parent.listFiles().isNullOrEmpty()) parent.delete()
    }

    // --- Saved Downloads Scanner & Delete ---
    fun refreshSavedDownloads(catalog: Map<String, AnimeSearchResult> = emptyMap()) {
        val existing = store.loadSavedDownloadsManifest()
            .filter { File(it.videoPath).exists() }
            .map { item ->
                val f = File(item.videoPath)
                val catEntry = catalog[item.anilistId]
                val audioLen = item.audioPath?.let { File(it).takeIf { af -> af.exists() }?.length() } ?: 0L
                item.copy(
                    fileSizeBytes = f.length() + audioLen,
                    coverUrl = item.coverUrl?.ifBlank { null } ?: catEntry?.coverUrl
                )
            }
        val byPath = existing.associateBy { it.videoPath }.toMutableMap()

        val videoExts = setOf("mp4", "ts", "mkv", "webm", "m4v")
        val epRe = Regex("""(?i)Episode\s+(.+)$""")
        val looseEpRe = Regex("""^(.+?)\s+Episode\s+(\d+(?:\.\d+)?)$""", RegexOption.IGNORE_CASE)

        fun scan(scanRoot: File, dir: File, depth: Int) {
            if (depth > 3 || !dir.exists()) return
            dir.listFiles()?.forEach { f ->
                if (f.name.startsWith(".")) return@forEach
                if (f.isDirectory) {
                    scan(scanRoot, f, depth + 1)
                } else if (f.isFile && f.extension.lowercase() in videoExts &&
                    !f.name.contains(".audio.") && !f.name.endsWith(".part")
                ) {
                    if (byPath.containsKey(f.absolutePath)) return@forEach
                    val stem = f.nameWithoutExtension
                    val sidecarFile = File(f.parentFile, "$stem.ani.json")
                    val meta = sidecarFile.takeIf { it.exists() }?.let {
                        runCatching { EpisodeSidecarMeta.fromJson(JSONObject(it.readText())) }.getOrNull()
                    }
                    val isMovieStem = stem.equals("Movie", ignoreCase = true)
                    val ep = meta?.episode?.ifBlank { null }
                        ?: if (isMovieStem) "1" else (epRe.find(stem)?.groupValues?.get(1)?.trim() ?: "1")

                    val relParts = runCatching {
                        f.canonicalFile.relativeTo(scanRoot.canonicalFile).path
                            .split(File.separatorChar)
                            .filter { it.isNotBlank() }
                    }.getOrDefault(emptyList())

                    val (inferredTitle, inferredSeason) = when {
                        relParts.size >= 3 -> {
                            // Legacy nested layout: <Title>/<Season>/<File>
                            relParts[0] to relParts[1]
                        }
                        relParts.size == 2 -> {
                            // New flat layout: <Title sN>/<File> or <MovieTitle>/<File>
                            parseFlatFolderTitleAndSeason(relParts[0], isMovieStem)
                        }
                        else -> {
                            val m = looseEpRe.find(stem)
                            (m?.groupValues?.get(1)?.trim() ?: stem) to if (isMovieStem) "Movies" else "Season 1"
                        }
                    }

                    val title = meta?.title?.ifBlank { null } ?: inferredTitle
                    val seasonName = meta?.seasonName?.ifBlank { null } ?: inferredSeason
                    val subFile = listOf("ass", "srt", "vtt")
                        .map { File(f.parentFile, "$stem.$it") }
                        .firstOrNull { it.exists() }
                    val audioFile = listOf("ts", "m4a", "mp4")
                        .map { File(f.parentFile, "$stem.audio.$it") }
                        .firstOrNull { it.exists() }
                    val matchedCat = meta?.anilistId?.takeIf { it.isNotBlank() }?.let { catalog[it] }
                        ?: catalog.values.firstOrNull { c ->
                            sanitizePathComponent(c.title).equals(title, ignoreCase = true) ||
                                sanitizePathComponent(stripSeasonSuffix(c.title)).equals(stripSeasonSuffix(title), ignoreCase = true) ||
                                (c.englishTitle.isNotBlank() && sanitizePathComponent(c.englishTitle).equals(title, ignoreCase = true))
                        }
                    val alId = meta?.anilistId?.ifBlank { null } ?: matchedCat?.anilistId.orEmpty()
                    val catEntry = catalog[alId] ?: matchedCat
                    byPath[f.absolutePath] = SavedDownload(
                        id = "${alId.ifBlank { title }}:$ep",
                        animeId = meta?.animeId?.ifBlank { null } ?: catEntry?.animeId.orEmpty(),
                        anilistId = alId,
                        malId = meta?.malId?.ifBlank { null } ?: catEntry?.malId.orEmpty(),
                        title = title,
                        seasonName = seasonName,
                        episode = ep,
                        videoPath = f.absolutePath,
                        audioPath = audioFile?.absolutePath,
                        subtitlePath = subFile?.absolutePath,
                        sidecarPath = sidecarFile.takeIf { it.exists() }?.absolutePath,
                        fileSizeBytes = f.length() + (audioFile?.length() ?: 0L),
                        skipTimes = meta?.skipTimes.orEmpty(),
                        durationSecs = meta?.durationSecs ?: 0.0,
                        coverUrl = catEntry?.coverUrl,
                        hasEmbeddedSubtitle = meta?.hasEmbeddedSubtitle ?: false,
                        progressPercent = meta?.progressPercent ?: 0f,
                        lastOpenedAt = meta?.lastOpenedAt ?: 0L,
                        reached90At = meta?.reached90At,
                        pinned = meta?.pinned ?: false
                    )
                }
            }
        }
        scan(store.downloadsDir, store.downloadsDir, 0)
        // Also pick up any previously saved episodes inside legacy Downloads/Ani-GUI when using the default folder.
        val legacyDir = store.defaultPublicDownloadsDir().parentFile?.let { File(it, "Ani-GUI") }
        if (legacyDir != null && legacyDir.absolutePath != store.downloadsDir.absolutePath && legacyDir.exists()) {
            scan(legacyDir, legacyDir, 0)
        }
        val sorted = byPath.values.sortedWith(compareBy<SavedDownload> { it.title }.thenBy { it.episode.toDoubleOrNull() ?: 0.0 })
        store.saveSavedDownloadsManifest(sorted)
        _savedDownloads.value = sorted
    }

    fun findSavedEpisode(anilistId: String, title: String, epNo: String): SavedDownload? {
        return _savedDownloads.value.firstOrNull { saved ->
            saved.episode == epNo && File(saved.videoPath).exists() && (
                (anilistId.isNotBlank() && saved.anilistId == anilistId) ||
                    saved.title.equals(title, ignoreCase = true)
                )
        }
    }

    private fun isStrictDescendantOfDownloadRoot(dir: File): Boolean {
        val dirPath = runCatching { dir.canonicalPath }.getOrNull() ?: return false
        val roots = buildList {
            add(store.downloadsDir)
            store.defaultPublicDownloadsDir().parentFile?.let { add(File(it, "Ani-GUI")) }
        }
        return roots.any { root ->
            val rootPath = runCatching { root.canonicalPath }.getOrNull() ?: return@any false
            dirPath != rootPath && dirPath.startsWith(rootPath + File.separator)
        }
    }

    private fun cleanupEmptyParentDirs(startDir: File?) {
        var cur = startDir
        repeat(2) {
            val d = cur ?: return
            if (!d.exists() || !d.isDirectory || !isStrictDescendantOfDownloadRoot(d)) return
            val children = d.listFiles()
            if (children == null || children.isEmpty()) {
                runCatching { d.delete() }
                cur = d.parentFile
            } else {
                return
            }
        }
    }

    private fun removeSavedItemFiles(item: SavedDownload) {
        val videoFile = File(item.videoPath)
        val stem = videoFile.nameWithoutExtension
        val parentDir = videoFile.parentFile
        runCatching { videoFile.delete() }
        item.audioPath?.let { runCatching { File(it).delete() } }
        item.subtitlePath?.let { runCatching { File(it).delete() } }
        item.sidecarPath?.let { runCatching { File(it).delete() } }
        // Clean all companion subtitle files sharing the episode video stem
        if (parentDir != null && stem.isNotBlank()) {
            listOf("vtt", "srt", "ass", "ssa", "sub").forEach { ext ->
                runCatching { File(parentDir, "$stem.$ext").takeIf { it.isFile }?.delete() }
            }
        }
    }

    private fun persistSavedItemSidecar(item: SavedDownload) {
        val sp = item.sidecarPath?.takeIf { it.isNotBlank() } ?: return
        val file = File(sp)
        val existing = file.takeIf { it.isFile }?.let {
            runCatching { EpisodeSidecarMeta.fromJson(JSONObject(it.readText())) }.getOrNull()
        }
        val nextSidecar = (existing ?: EpisodeSidecarMeta(
            animeId = item.animeId,
            anilistId = item.anilistId,
            malId = item.malId,
            title = item.title,
            seasonName = item.seasonName,
            episode = item.episode,
            skipTimes = item.skipTimes,
            durationSecs = item.durationSecs,
            hasEmbeddedSubtitle = item.hasEmbeddedSubtitle
        )).copy(
            progressPercent = item.progressPercent,
            lastOpenedAt = item.lastOpenedAt,
            reached90At = item.reached90At,
            pinned = item.pinned
        )
        runCatching { store.writeAtomic(file, nextSidecar.toJson().toString(2)) }
    }

    fun markDownloadOpened(videoPath: String, nowSec: Long = nowUnix()) {
        var updatedItem: SavedDownload? = null
        _savedDownloads.update { cur ->
            val next = cur.map { item ->
                if (item.videoPath == videoPath) {
                    val u = item.copy(lastOpenedAt = nowSec)
                    updatedItem = u
                    u
                } else item
            }
            if (updatedItem != null) {
                store.saveSavedDownloadsManifest(next)
            }
            next
        }
        updatedItem?.let { persistSavedItemSidecar(it) }
    }

    fun updateDownloadProgress(
        anilistId: String,
        title: String,
        epNo: String,
        progressFraction: Float,
        nowSec: Long = nowUnix()
    ) {
        var changedItem: SavedDownload? = null
        _savedDownloads.update { cur ->
            val next = cur.map { item ->
                val match = item.episode == epNo && (
                    (anilistId.isNotBlank() && item.anilistId == anilistId) ||
                        item.title.equals(title, ignoreCase = true)
                    )
                if (match) {
                    val updated = updateProgressState(item, progressFraction, nowSec)
                    if (updated != item) {
                        changedItem = updated
                    }
                    updated
                } else item
            }
            if (changedItem != null) {
                store.saveSavedDownloadsManifest(next)
            }
            next
        }
        changedItem?.let { persistSavedItemSidecar(it) }
    }

    fun toggleDownloadPinned(item: SavedDownload): Boolean {
        var nowPinned = !item.pinned
        var changed: SavedDownload? = null
        _savedDownloads.update { cur ->
            val next = cur.map { s ->
                if (s.videoPath == item.videoPath) {
                    nowPinned = !s.pinned
                    val u = s.copy(pinned = nowPinned)
                    changed = u
                    u
                } else s
            }
            store.saveSavedDownloadsManifest(next)
            next
        }
        changed?.let { persistSavedItemSidecar(it) }
        return nowPinned
    }

    fun runAutoClean(
        autoCleanEnabled: Boolean,
        activePlayingKey: Pair<String, String>? = null,
        nowSec: Long = nowUnix()
    ): Int {
        if (!autoCleanEnabled) return 0
        val toDelete = _savedDownloads.value.filter { item ->
            val isPlaying = activePlayingKey != null &&
                item.episode == activePlayingKey.second &&
                item.anilistId == activePlayingKey.first
            shouldAutoClean(item, autoCleanEnabled = true, isCurrentlyPlaying = isPlaying, nowSec = nowSec)
        }
        if (toDelete.isEmpty()) return 0
        deleteSavedDownloads(toDelete)
        return toDelete.size
    }

    fun cleanCompletedDownloadsNow(activePlayingKey: Pair<String, String>? = null): Int {
        val toDelete = _savedDownloads.value.filter { item ->
            val isPlaying = activePlayingKey != null &&
                item.episode == activePlayingKey.second &&
                item.anilistId == activePlayingKey.first
            !isPlaying && !item.pinned && item.progressPercent > 0.90f
        }
        if (toDelete.isEmpty()) return 0
        deleteSavedDownloads(toDelete)
        return toDelete.size
    }

    fun deleteSavedDownload(item: SavedDownload) {
        deleteSavedDownloads(listOf(item))
    }

    fun deleteSavedDownloads(items: List<SavedDownload>) {
        deleteSavedDownloadsInternal(items, reconcileRolling = true)
    }

    private fun deleteSavedDownloadsInternal(items: List<SavedDownload>, reconcileRolling: Boolean) {
        if (items.isEmpty()) return
        val affectedKeys = items.mapTo(HashSet()) { SmartRollingPlanner.showKeyFor(it) }
        val targetPaths = items.mapTo(HashSet()) { it.videoPath }
        val parents = items.mapNotNull { File(it.videoPath).parentFile }.distinct()
        items.forEach { removeSavedItemFiles(it) }
        parents.forEach { cleanupEmptyParentDirs(it) }
        var remaining: List<SavedDownload> = emptyList()
        _savedDownloads.update { cur ->
            val next = cur.filterNot { it.videoPath in targetPaths }
            store.saveSavedDownloadsManifest(next)
            remaining = next
            next
        }
        if (reconcileRolling) {
            updateRollingBuffers { cur ->
                SmartRollingPlanner.reconcileManualDeletion(cur, affectedKeys, remaining, _activeJobs.value)
            }
        }
    }

    fun deleteDownloadFolder(folderPath: String?, items: List<SavedDownload>) {
        val affectedKeys = items.mapTo(HashSet()) { SmartRollingPlanner.showKeyFor(it) }
        val targetPaths = items.mapTo(HashSet()) { it.videoPath }.toMutableSet()
        items.forEach { removeSavedItemFiles(it) }
        var deletedPrefix: String? = null
        if (!folderPath.isNullOrBlank()) {
            val dir = File(folderPath)
            if (dir.exists() && dir.isDirectory && isStrictDescendantOfDownloadRoot(dir)) {
                deletedPrefix = runCatching { dir.canonicalPath + File.separator }.getOrNull()
                val parent = dir.parentFile
                runCatching { dir.deleteRecursively() }
                cleanupEmptyParentDirs(parent)
            }
        }
        var remaining: List<SavedDownload> = emptyList()
        _savedDownloads.update { cur ->
            val next = cur.filterNot { saved ->
                saved.videoPath in targetPaths || (deletedPrefix != null && runCatching {
                    File(saved.videoPath).canonicalPath.startsWith(deletedPrefix)
                }.getOrDefault(false))
            }
            store.saveSavedDownloadsManifest(next)
            remaining = next
            next
        }
        updateRollingBuffers { cur ->
            SmartRollingPlanner.reconcileManualDeletion(cur, affectedKeys, remaining, _activeJobs.value)
        }
    }

    private fun getJob(id: Long): DownloadJob? = _activeJobs.value.firstOrNull { it.id == id }

    private fun updateJob(id: Long, transform: (DownloadJob) -> DownloadJob) {
        _activeJobs.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }

    companion object {
        private fun extractM3u8Attr(line: String, key: String): String? {
            val target = "$key="
            var i = 0
            var inQuotes = false
            while (i < line.length) {
                if (line[i] == '"') {
                    inQuotes = !inQuotes
                    i++
                    continue
                }
                if (!inQuotes && line.startsWith(target, startIndex = i)) {
                    val prevOk = i == 0 || line[i - 1] in charArrayOf(':', ',', ' ', '\t')
                    if (prevOk) {
                        val rest = line.substring(i + target.length)
                        return if (rest.startsWith('"')) {
                            val end = rest.indexOf('"', startIndex = 1)
                            if (end > 0) rest.substring(1, end) else null
                        } else {
                            val end = rest.indexOf(',')
                            (if (end >= 0) rest.substring(0, end) else rest).trim()
                        }
                    }
                }
                i++
            }
            return null
        }

        internal fun parseHlsMasterVariant(m3u8: String, baseUrl: String): Triple<String, Long, String?>? {
            val lines = m3u8.lines().map { it.trim() }
            val avgBwRe = Regex("""AVERAGE-BANDWIDTH=(\d+)""")
            val bwRe = Regex("""BANDWIDTH=(\d+)""")
            val audioGroups = mutableMapOf<String, Pair<Int, String>>()
            for (line in lines) {
                if (line.startsWith("#EXT-X-MEDIA:")) {
                    val type = extractM3u8Attr(line, "TYPE").orEmpty()
                    if (type.equals("AUDIO", ignoreCase = true)) {
                        val groupId = extractM3u8Attr(line, "GROUP-ID")?.takeIf { it.isNotEmpty() } ?: continue
                        val uri = extractM3u8Attr(line, "URI")?.takeIf { it.isNotEmpty() } ?: continue
                        val isDef = extractM3u8Attr(line, "DEFAULT")?.equals("YES", ignoreCase = true) == true
                        val isAuto = extractM3u8Attr(line, "AUTOSELECT")?.equals("YES", ignoreCase = true) == true
                        val prio = if (isDef) 2 else if (isAuto) 1 else 0
                        val resolvedUri = MiruroClient.resolveM3u8Url(baseUrl, uri)
                        val cur = audioGroups[groupId]
                        if (cur == null || prio > cur.first) {
                            audioGroups[groupId] = prio to resolvedUri
                        }
                    }
                }
            }

            var bestBw = -1L
            var bestEffectiveBw = 0L
            var bestUrl: String? = null
            var bestAudioGroup: String? = null
            for (i in lines.indices) {
                if (lines[i].startsWith("#EXT-X-STREAM-INF")) {
                    val bw = bwRe.find(lines[i])?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                    val avgBw = avgBwRe.find(lines[i])?.groupValues?.get(1)?.toLongOrNull() ?: bw
                    val audioGrp = extractM3u8Attr(lines[i], "AUDIO")?.takeIf { it.isNotEmpty() }
                    val next = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") } ?: continue
                    if (bw > bestBw) {
                        bestBw = bw
                        bestEffectiveBw = if (avgBw > 0L) avgBw else bw
                        bestUrl = MiruroClient.resolveM3u8Url(baseUrl, next)
                        bestAudioGroup = audioGrp
                    }
                }
            }
            val url = bestUrl ?: return null
            val audioUrl = bestAudioGroup?.let { audioGroups[it]?.second }
                ?: audioGroups.values.maxByOrNull { it.first }?.second
            return Triple(url, bestEffectiveBw, audioUrl)
        }

        internal fun parseHlsKeyTag(line: String, playlistUrl: String): Pair<String?, String?> {
            val method = extractM3u8Attr(line, "METHOD")?.uppercase() ?: return null to null
            return when (method) {
                "NONE" -> null to null
                "AES-128" -> {
                    val uriRe = Regex("""URI="([^"]+)"""")
                    val ivRe = Regex("""IV=0x([0-9a-fA-F]+)""")
                    val keyUrl = uriRe.find(line)?.groupValues?.get(1)?.let { MiruroClient.resolveM3u8Url(playlistUrl, it) }
                    val ivHex = ivRe.find(line)?.groupValues?.get(1)
                    keyUrl to ivHex
                }
                else -> throw IOException("Unsupported HLS encryption method: $method")
            }
        }

        internal const val AUTO_CLEAN_UNOPENED_SECS = 86_400L

        internal fun updateProgressState(
            item: SavedDownload,
            progressFraction: Float,
            nowSec: Long
        ): SavedDownload {
            val clamped = progressFraction.coerceIn(0f, 1f)
            val nextReached90 = when {
                clamped > 0.90f -> item.reached90At ?: nowSec
                clamped < 0.90f -> null
                else -> item.reached90At
            }
            return item.copy(progressPercent = clamped, reached90At = nextReached90)
        }

        internal fun shouldAutoClean(
            item: SavedDownload,
            autoCleanEnabled: Boolean,
            isCurrentlyPlaying: Boolean,
            nowSec: Long
        ): Boolean {
            if (!autoCleanEnabled || isCurrentlyPlaying || item.pinned) return false
            if (item.progressPercent <= 0.90f) return false
            val reached = item.reached90At ?: return false
            val idleSince = maxOf(reached, item.lastOpenedAt)
            return (nowSec - idleSince) >= AUTO_CLEAN_UNOPENED_SECS
        }

        internal fun validateOrInitHlsMeta(
            segsDir: File,
            vCount: Int,
            aCount: Int,
            hasVInit: Boolean,
            hasAInit: Boolean
        ) {
            val metaFile = File(segsDir, "hls_meta.json")
            val matches = metaFile.takeIf { it.isFile }?.let { f ->
                runCatching {
                    val json = JSONObject(f.readText())
                    json.optInt("vCount", -1) == vCount &&
                        json.optInt("aCount", -1) == aCount &&
                        json.optBoolean("hasVInit", false) == hasVInit &&
                        json.optBoolean("hasAInit", false) == hasAInit
                }.getOrDefault(false)
            } ?: false

            if (!matches) {
                segsDir.listFiles()?.forEach { child ->
                    if (child.isFile && (child.name.endsWith(".seg") || child.name.endsWith(".part") || child.name.endsWith("_init.mp4"))) {
                        runCatching { child.delete() }
                    }
                }
                val payload = JSONObject().apply {
                    put("vCount", vCount)
                    put("aCount", aCount)
                    put("hasVInit", hasVInit)
                    put("hasAInit", hasAInit)
                }.toString()
                metaFile.writeText(payload)
            }
        }
    }
}
