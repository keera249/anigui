package com.anigui.app.data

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
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class DownloadManager(private val store: Store) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val concurrency = Semaphore(3)
    private val nextJobId = AtomicLong(1L)

    private val _activeJobs = MutableStateFlow<List<DownloadJob>>(emptyList())
    val activeJobs: StateFlow<List<DownloadJob>> = _activeJobs.asStateFlow()

    private val _savedDownloads = MutableStateFlow<List<SavedDownload>>(emptyList())
    val savedDownloads: StateFlow<List<SavedDownload>> = _savedDownloads.asStateFlow()

    private class JobControl(
        val pauseRequested: AtomicBoolean = AtomicBoolean(false),
        val cancelRequested: AtomicBoolean = AtomicBoolean(false),
        var coroutineJob: Job? = null
    )

    private val controls = ConcurrentHashMap<Long, JobControl>()

    init {
        refreshSavedDownloads()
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

    fun resolveAnimeFolderAndSeason(title: String, format: String): Pair<String, String> {
        val patterns = listOf(
            Regex("""(?i)\b(Season\s+\d+(?:\s+Part\s+\d+)?)\b"""),
            Regex("""(?i)\b(\d+(?:st|nd|rd|th)\s+Season(?:\s+Part\s+\d+)?)\b"""),
            Regex("""(?i)\b(The\s+Final\s+Season(?:\s+Part\s+\d+)?)\b""")
        )
        for (p in patterns) {
            val m = p.find(title)
            if (m != null) {
                val seasonLabel = m.groupValues[1].trim()
                val baseTitle = (title.substring(0, m.range.first) + " " + title.substring(m.range.last + 1))
                    .trimEnd(':', '-', '–', '—', ' ')
                    .replace(Regex("""\s+"""), " ")
                    .trim()
                    .ifBlank { title }
                return sanitizePathComponent(baseTitle) to sanitizePathComponent(seasonLabel)
            }
        }
        val defaultSeason = when (format.uppercase()) {
            "MOVIE" -> "Movies"
            "OVA" -> "OVAs"
            "SPECIAL" -> "Specials"
            else -> "Season 1"
        }
        return sanitizePathComponent(title) to defaultSeason
    }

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

    private fun stagingDir(jobId: Long): File = File(store.downloadsDir, ".ani-part/job_$jobId")

    // --- Pre-Download Size Estimator ---
    suspend fun estimateCandidateTotalBytes(candidate: StreamCandidate): Long = coroutineScope {
        val headers = buildHeaders(candidate)
        if (!candidate.isHls) {
            val v = HttpClient.headContentLength(candidate.videoUrl, headers, 4)
            val a = if (candidate.audioUrl.isNotBlank()) HttpClient.headContentLength(candidate.audioUrl, headers, 4) else 0L
            return@coroutineScope v + a
        }
        val vEst = async(Dispatchers.IO) { estimateHlsPlaylistBytes(candidate.videoUrl, headers, 0) }
        val aEst = async(Dispatchers.IO) {
            if (candidate.audioUrl.isNotBlank()) estimateHlsPlaylistBytes(candidate.audioUrl, headers, 0) else 0L
        }
        vEst.await() + aEst.await()
    }

    private fun estimateHlsPlaylistBytes(url: String, headers: Map<String, String>, depth: Int): Long {
        if (depth > 2) return 0L
        val m3u8 = runCatching { HttpClient.getText(url, headers, timeoutSec = 5) }.getOrNull() ?: return 0L
        if (!m3u8.contains("#EXTM3U")) return 0L
        // Follow master playlist highest bandwidth variant
        if (m3u8.contains("#EXT-X-STREAM-INF")) {
            val best = pickHighestBandwidthVariant(m3u8, url) ?: return 0L
            return estimateHlsPlaylistBytes(best, headers, depth + 1)
        }
        val lines = m3u8.lines().map { it.trim() }
        // Sum BYTERANGE if present
        val brRe = Regex("""#EXT-X-BYTERANGE:(\d+)""")
        var brSum = 0L
        var brCount = 0
        for (l in lines) {
            brRe.find(l)?.groupValues?.get(1)?.toLongOrNull()?.let {
                brSum += it
                brCount++
            }
        }
        if (brCount > 0 && brSum > 0L) return brSum

        val segs = lines.filter { it.isNotBlank() && !it.startsWith("#") }
            .map { MiruroClient.resolveM3u8Url(url, it) }
        if (segs.isEmpty()) return 0L

        val sampleIndices = if (segs.size <= 12) {
            segs.indices.toList()
        } else {
            listOf(0, segs.size / 3, (segs.size * 2) / 3, segs.lastIndex).distinct()
        }
        var sum = 0L
        var valid = 0
        for (idx in sampleIndices) {
            val len = HttpClient.headContentLength(segs[idx], headers, 4)
            if (len > 0L) {
                sum += len
                valid++
            }
        }
        if (valid == 0) return 0L
        return (sum / valid) * segs.size
    }

    private fun pickHighestBandwidthVariant(m3u8: String, baseUrl: String): String? {
        val lines = m3u8.lines().map { it.trim() }
        val bwRe = Regex("""BANDWIDTH=(\d+)""")
        var bestBw = -1L
        var bestUrl: String? = null
        for (i in lines.indices) {
            if (lines[i].startsWith("#EXT-X-STREAM-INF")) {
                val bw = bwRe.find(lines[i])?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                val next = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") } ?: continue
                if (bw > bestBw) {
                    bestBw = bw
                    bestUrl = MiruroClient.resolveM3u8Url(baseUrl, next)
                }
            }
        }
        return bestUrl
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
        estimatedTotalBytes: Long = 0L
    ): Long? {
        val keyAl = anime.anilistId.ifBlank { sanitizePathComponent(anime.title) }
        val existingActive = _activeJobs.value.firstOrNull {
            (it.anilistId.ifBlank { sanitizePathComponent(it.title) }) == keyAl &&
                it.episode == episode &&
                (it.status == DownloadStatus.Queued || it.status == DownloadStatus.Downloading)
        }
        if (existingActive != null) return null

        // Remove prior Failed entry for same ep
        _activeJobs.update { list ->
            list.filterNot {
                (it.anilistId.ifBlank { sanitizePathComponent(it.title) }) == keyAl &&
                    it.episode == episode &&
                    it.status == DownloadStatus.Failed
            }
        }

        val id = nextJobId.getAndIncrement()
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
        startJobWorker(id, anime, qualityPref, settings, explicitCandidate)
        return id
    }

    private fun startJobWorker(
        jobId: Long,
        anime: AnimeSearchResult,
        qualityPref: String,
        settings: AppSettings,
        explicitCandidate: StreamCandidate?
    ) {
        val ctrl = controls.getOrPut(jobId) { JobControl() }
        ctrl.pauseRequested.set(false)
        ctrl.cancelRequested.set(false)
        ctrl.coroutineJob = scope.launch {
            try {
                concurrency.withPermit {
                    if (ctrl.cancelRequested.get() || ctrl.pauseRequested.get()) return@withPermit
                    updateJob(jobId) { it.copy(status = DownloadStatus.Downloading, error = null) }

                    // Resolve miruro_id if needed
                    var resolvedAnime = anime
                    if (resolvedAnime.miruroId.isBlank()) {
                        val results = MiruroClient.search(settings.miruroBase, anime.title, false)
                        val match = results.firstOrNull { it.anilistId == anime.anilistId } ?: results.firstOrNull()
                            ?: throw IOException("Anime not found on Miruro")
                        resolvedAnime = anime.mergeWith(match)
                    }

                    // Resolve stream candidates if not explicitly provided
                    val (candidate, allCandidates) = if (explicitCandidate != null) {
                        explicitCandidate to listOf(explicitCandidate)
                    } else {
                        val (cands, _) = MiruroClient.fetchStreams(settings.miruroBase, resolvedAnime.miruroId, getJob(jobId)!!.episode, settings.mode)
                        if (cands.isEmpty()) throw IOException("No streams found for Episode ${getJob(jobId)?.episode}")
                        val idx = MiruroClient.selectQualityIndex(cands, qualityPref)
                        cands[idx] to cands
                    }

                    updateJob(jobId) { it.copy(quality = candidate.quality, candidate = candidate) }

                    // Kick off async size probe if unknown
                    if ((getJob(jobId)?.totalBytes ?: 0L) <= 0L) {
                        launch {
                            val est = runCatching { estimateCandidateTotalBytes(candidate) }.getOrDefault(0L)
                            if (est > 0L) updateJob(jobId) { cur -> if (cur.totalBytes <= 0L) cur.copy(totalBytes = est) else cur }
                        }
                    }

                    val epNo = getJob(jobId)!!.episode
                    val stage = stagingDir(jobId).apply { mkdirs() }
                    val stem = formatEpisodeStem(epNo)
                    val (animeFolder, seasonFolder) = resolveAnimeFolderAndSeason(resolvedAnime.title, resolvedAnime.format)
                    val targetDir = File(File(store.downloadsDir, animeFolder), seasonFolder).apply { mkdirs() }

                    // Resolve companion Arabic subtitle in parallel
                    val subDeferred = async {
                        runCatching {
                            val resolvedSub = SubtitleEngine.resolveFull(
                                store, resolvedAnime.title, epNo, settings.mode, candidate, allCandidates, settings
                            )
                            stageCompanionSubtitle(resolvedSub, stage, stem, candidate)
                        }.getOrNull()
                    }

                    // Download media
                    val (videoStageFile, audioStageFile) = if (!candidate.isHls) {
                        val vOut = File(stage, "$stem.mp4.part")
                        downloadDirectResumable(jobId, candidate.videoUrl, buildHeaders(candidate), vOut, ctrl)
                        val aOut = if (candidate.audioUrl.isNotBlank()) {
                            val af = File(stage, "$stem.audio.mp4.part")
                            downloadDirectResumable(jobId, candidate.audioUrl, buildHeaders(candidate), af, ctrl, appendProgress = true)
                            af
                        } else null
                        vOut to aOut
                    } else {
                        downloadHlsParallel(jobId, candidate, stage, stem, ctrl)
                    }

                    if (ctrl.cancelRequested.get()) {
                        cleanupStaging(jobId)
                        return@withPermit
                    }
                    if (ctrl.pauseRequested.get()) {
                        updateJob(jobId) { it.copy(status = DownloadStatus.Paused, speedBytesPerSec = 0.0) }
                        return@withPermit
                    }

                    // Finalize files into organized Anime/Season folder
                    val finalVideoExt = if (videoStageFile.name.contains(".ts")) "ts" else "mp4"
                    val finalVideo = File(targetDir, "$stem.$finalVideoExt")
                    if (finalVideo.exists()) finalVideo.delete()
                    moveFile(videoStageFile, finalVideo)

                    var finalAudio: File? = null
                    if (audioStageFile != null && audioStageFile.exists()) {
                        val aExt = if (audioStageFile.name.contains(".ts")) "ts" else "m4a"
                        val destA = File(targetDir, "$stem.audio.$aExt")
                        if (destA.exists()) destA.delete()
                        moveFile(audioStageFile, destA)
                        finalAudio = destA
                    }

                    var finalSub: File? = null
                    val stagedSub = subDeferred.await()
                    if (stagedSub != null && stagedSub.exists()) {
                        val destS = File(targetDir, "$stem.${stagedSub.extension}")
                        if (destS.exists()) destS.delete()
                        moveFile(stagedSub, destS)
                        finalSub = destS
                    }

                    // Merge skip times (Miruro + AniSkip v2 fallback)
                    val mergedSkip = buildMergedSkipTimes(candidate.skipTimes, resolvedAnime.malId, epNo)
                    val sidecarFile = File(targetDir, "$stem.ani.json")
                    val sidecar = EpisodeSidecarMeta(
                        animeId = resolvedAnime.animeId,
                        anilistId = resolvedAnime.anilistId,
                        malId = resolvedAnime.malId,
                        title = resolvedAnime.title,
                        seasonName = seasonFolder,
                        episode = epNo,
                        skipTimes = mergedSkip,
                        durationSecs = 0.0
                    )
                    store.writeAtomic(sidecarFile, sidecar.toJson().toString(2))

                    cleanupStaging(jobId)

                    val saved = SavedDownload(
                        id = "${resolvedAnime.anilistId.ifBlank { animeFolder }}:$epNo",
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
                        coverUrl = resolvedAnime.coverUrl
                    )

                    _savedDownloads.update { cur ->
                        val next = (listOf(saved) + cur.filterNot { it.videoPath == saved.videoPath || it.id == saved.id })
                        store.saveSavedDownloadsManifest(next)
                        next
                    }
                    _activeJobs.update { list -> list.filterNot { it.id == jobId } }
                    controls.remove(jobId)
                }
            } catch (e: CancellationException) {
                if (ctrl.cancelRequested.get()) {
                    cleanupStaging(jobId)
                    _activeJobs.update { list -> list.filterNot { it.id == jobId } }
                    controls.remove(jobId)
                } else if (ctrl.pauseRequested.get()) {
                    updateJob(jobId) { it.copy(status = DownloadStatus.Paused, speedBytesPerSec = 0.0) }
                }
            } catch (e: Exception) {
                if (ctrl.cancelRequested.get()) {
                    cleanupStaging(jobId)
                    _activeJobs.update { list -> list.filterNot { it.id == jobId } }
                    controls.remove(jobId)
                } else if (ctrl.pauseRequested.get()) {
                    updateJob(jobId) { it.copy(status = DownloadStatus.Paused, speedBytesPerSec = 0.0) }
                } else {
                    updateJob(jobId) { it.copy(status = DownloadStatus.Failed, speedBytesPerSec = 0.0, error = e.message ?: "Download failed") }
                }
            }
        }
    }

    fun pause(jobId: Long) {
        val ctrl = controls[jobId] ?: return
        ctrl.pauseRequested.set(true)
        ctrl.coroutineJob?.cancel()
        updateJob(jobId) { it.copy(status = DownloadStatus.Paused, speedBytesPerSec = 0.0) }
    }

    fun resume(jobId: Long, anime: AnimeSearchResult, settings: AppSettings) {
        val job = getJob(jobId) ?: return
        updateJob(jobId) { it.copy(status = DownloadStatus.Queued, error = null) }
        startJobWorker(jobId, anime, job.quality, settings, job.candidate)
    }

    fun retry(jobId: Long, anime: AnimeSearchResult, settings: AppSettings) {
        resume(jobId, anime, settings)
    }

    fun cancel(jobId: Long) {
        val ctrl = controls[jobId]
        ctrl?.cancelRequested?.set(true)
        ctrl?.coroutineJob?.cancel()
        cleanupStaging(jobId)
        _activeJobs.update { list -> list.filterNot { it.id == jobId } }
        controls.remove(jobId)
    }

    fun dismissFailed() {
        val failedIds = _activeJobs.value.filter { it.status == DownloadStatus.Failed }.map { it.id }
        failedIds.forEach { cleanupStaging(it); controls.remove(it) }
        _activeJobs.update { list -> list.filterNot { it.status == DownloadStatus.Failed } }
    }

    // --- Direct MP4 Resumable Downloader ---
    private suspend fun downloadDirectResumable(
        jobId: Long,
        url: String,
        headers: Map<String, String>,
        outFile: File,
        ctrl: JobControl,
        appendProgress: Boolean = false
    ) {
        val client = HttpClient.clientWithTimeout(12, 20)
        var attempts = 0
        var emaSpeed = 0.0
        var lastTick = System.currentTimeMillis()
        var tickBytes = 0L

        while (attempts < 5) {
            if (ctrl.cancelRequested.get() || ctrl.pauseRequested.get()) return
            val existing = if (outFile.exists()) outFile.length() else 0L
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", HttpClient.CHROME_UA)
                .header("Accept-Encoding", "identity")
                .header("Connection", "keep-alive")
                .apply {
                    headers.forEach { (k, v) -> if (v.isNotBlank()) header(k, v) }
                    if (existing > 0L) header("Range", "bytes=$existing-")
                }.build()

            try {
                client.newCall(req).execute().use { resp ->
                    if (resp.code == 416) {
                        val total = HttpClient.headContentLength(url, headers, 5)
                        if (total > 0L && existing >= total) return
                        outFile.delete()
                        attempts++
                        return@use
                    }
                    if (resp.code in setOf(403, 404, 410)) {
                        throw IOException("Server rejected stream (HTTP ${resp.code})")
                    }
                    if (!resp.isSuccessful) {
                        throw IOException("HTTP ${resp.code}")
                    }
                    val ct = resp.header("Content-Type").orEmpty().lowercase()
                    if (ct.contains("text/html") || ct.contains("mpegurl")) {
                        throw IOException("Unexpected content type: $ct")
                    }
                    val append = resp.code == 206 && existing > 0L
                    val contentLen = resp.header("Content-Length")?.toLongOrNull() ?: 0L
                    val totalBytes = if (append && contentLen > 0L) existing + contentLen else contentLen
                    if (totalBytes > 0L && !appendProgress) {
                        updateJob(jobId) { it.copy(totalBytes = maxOf(it.totalBytes, totalBytes)) }
                    }

                    val bodyStream = resp.body?.byteStream() ?: throw IOException("Empty response body")
                    FileOutputStream(outFile, append).use { fos ->
                        val buf = ByteArray(256 * 1024)
                        var current = if (append) existing else 0L
                        while (true) {
                            if (ctrl.cancelRequested.get() || ctrl.pauseRequested.get()) return
                            val read = bodyStream.read(buf)
                            if (read < 0) break
                            fos.write(buf, 0, read)
                            current += read
                            tickBytes += read
                            val now = System.currentTimeMillis()
                            val dt = now - lastTick
                            if (dt >= 220L) {
                                val inst = tickBytes * 1000.0 / dt
                                emaSpeed = if (emaSpeed <= 0.0) inst else emaSpeed * 0.65 + inst * 0.35
                                lastTick = now
                                tickBytes = 0L
                                updateJob(jobId) {
                                    it.copy(
                                        downloadedBytes = if (appendProgress) it.downloadedBytes + read else current,
                                        speedBytesPerSec = emaSpeed
                                    )
                                }
                            }
                        }
                        fos.flush()
                    }
                    updateJob(jobId) { it.copy(downloadedBytes = outFile.length()) }
                    return
                }
            } catch (e: IOException) {
                attempts++
                if (attempts >= 5 || ctrl.cancelRequested.get() || ctrl.pauseRequested.get()) throw e
                delay(1000L shl (attempts - 1))
            }
        }
    }

    // --- 10-Worker Parallel HLS Segment Downloader (with AES-128 & Per-Segment Pause/Resume) ---
    private data class HlsSegment(
        val index: Int,
        val url: String,
        val keyUrl: String? = null,
        val ivHex: String? = null
    )

    private suspend fun downloadHlsParallel(
        jobId: Long,
        candidate: StreamCandidate,
        stageDir: File,
        stem: String,
        ctrl: JobControl
    ): Pair<File, File?> = coroutineScope {
        val headers = buildHeaders(candidate)
        val segsDir = File(stageDir, "hls_segs").apply { mkdirs() }

        val videoSegs = resolveHlsSegments(candidate.videoUrl, headers)
        if (videoSegs.isEmpty()) throw IOException("No HLS segments found in playlist")
        val audioSegs = if (candidate.audioUrl.isNotBlank()) {
            resolveHlsSegments(candidate.audioUrl, headers)
        } else emptyList()

        val totalCount = videoSegs.size + audioSegs.size
        val downloadedBytes = AtomicLong(0L)
        val completedCount = AtomicLong(0L)
        val keyCache = ConcurrentHashMap<String, ByteArray>()

        // Seed already downloaded segments on resume
        for (s in videoSegs) {
            val f = File(segsDir, "v_%05d.ts".format(java.util.Locale.US, s.index))
            if (f.exists() && f.length() > 0L) {
                downloadedBytes.addAndGet(f.length())
                completedCount.incrementAndGet()
            }
        }
        for (s in audioSegs) {
            val f = File(segsDir, "a_%05d.ts".format(java.util.Locale.US, s.index))
            if (f.exists() && f.length() > 0L) {
                downloadedBytes.addAndGet(f.length())
                completedCount.incrementAndGet()
            }
        }

        // Progress reporter
        val progressJob = launch {
            var ema = 0.0
            var lastTime = System.currentTimeMillis()
            var lastBytes = downloadedBytes.get()
            while (isActive && !ctrl.cancelRequested.get() && !ctrl.pauseRequested.get()) {
                delay(250L)
                val now = System.currentTimeMillis()
                val curBytes = downloadedBytes.get()
                val dt = (now - lastTime).coerceAtLeast(1L)
                val delta = (curBytes - lastBytes).coerceAtLeast(0L)
                val inst = delta * 1000.0 / dt
                ema = if (ema <= 0.0) inst else ema * 0.65 + inst * 0.35
                lastTime = now
                lastBytes = curBytes
                val done = completedCount.get()
                val estTotal = if (done > 0L && curBytes > 0L) {
                    (curBytes / done) * totalCount
                } else 0L
                updateJob(jobId) {
                    it.copy(
                        downloadedBytes = curBytes,
                        totalBytes = if (estTotal > 0L) estTotal else it.totalBytes,
                        speedBytesPerSec = ema
                    )
                }
            }
        }

        try {
            val workerSem = Semaphore(10)
            val allTasks = videoSegs.map { Triple("v", it, File(segsDir, "v_%05d.ts".format(java.util.Locale.US, it.index))) } +
                audioSegs.map { Triple("a", it, File(segsDir, "a_%05d.ts".format(java.util.Locale.US, it.index))) }

            allTasks.map { (_, seg, targetFile) ->
                async(Dispatchers.IO) {
                    if (targetFile.exists() && targetFile.length() > 0L) return@async
                    workerSem.withPermit {
                        if (ctrl.cancelRequested.get() || ctrl.pauseRequested.get()) return@withPermit
                        var lastErr: Exception? = null
                        for (attempt in 1..4) {
                            if (ctrl.cancelRequested.get() || ctrl.pauseRequested.get()) return@withPermit
                            try {
                                var bytes = HttpClient.getBytes(seg.url, headers, timeoutSec = 15)
                                if (seg.keyUrl != null) {
                                    val key = keyCache.getOrPut(seg.keyUrl) {
                                        HttpClient.getBytes(seg.keyUrl, headers, timeoutSec = 10)
                                    }
                                    bytes = decryptAes128(bytes, key, seg.ivHex, seg.index)
                                }
                                val part = File(targetFile.parentFile, "${targetFile.name}.part")
                                part.writeBytes(bytes)
                                if (!part.renameTo(targetFile)) {
                                    targetFile.writeBytes(bytes)
                                    part.delete()
                                }
                                downloadedBytes.addAndGet(bytes.size.toLong())
                                completedCount.incrementAndGet()
                                return@withPermit
                            } catch (e: Exception) {
                                lastErr = e
                                delay(400L shl (attempt - 1))
                            }
                        }
                        throw lastErr ?: IOException("Failed HLS segment ${seg.index}")
                    }
                }
            }.awaitAll()
        } finally {
            progressJob.cancel()
        }

        if (ctrl.cancelRequested.get() || ctrl.pauseRequested.get()) {
            return@coroutineScope File(stageDir, "$stem.ts") to null
        }

        // Concatenate video segments into single streamable .ts
        val vOut = File(stageDir, "$stem.ts")
        FileOutputStream(vOut).use { fos ->
            val buf = ByteArray(256 * 1024)
            for (s in videoSegs) {
                val sf = File(segsDir, "v_%05d.ts".format(java.util.Locale.US, s.index))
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
            val af = File(stageDir, "$stem.audio.ts")
            FileOutputStream(af).use { fos ->
                val buf = ByteArray(256 * 1024)
                for (s in audioSegs) {
                    val sf = File(segsDir, "a_%05d.ts".format(java.util.Locale.US, s.index))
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
        vOut to aOut
    }

    private fun resolveHlsSegments(playlistUrl: String, headers: Map<String, String>, depth: Int = 0): List<HlsSegment> {
        if (depth > 2) return emptyList()
        val m3u8 = HttpClient.getText(playlistUrl, headers, timeoutSec = 12)
        if (!m3u8.contains("#EXTM3U")) return emptyList()
        if (m3u8.contains("#EXT-X-STREAM-INF")) {
            val best = pickHighestBandwidthVariant(m3u8, playlistUrl) ?: return emptyList()
            return resolveHlsSegments(best, headers, depth + 1)
        }
        val uriRe = Regex("""URI="([^"]+)"""")
        val ivRe = Regex("""IV=0x([0-9a-fA-F]+)""")
        var curKeyUrl: String? = null
        var curIvHex: String? = null
        var seqStart = 0
        val out = mutableListOf<HlsSegment>()

        for (rawLine in m3u8.lineSequence()) {
            val line = rawLine.trim()
            if (line.isBlank()) continue
            if (line.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
                seqStart = line.substringAfter(':').trim().toIntOrNull() ?: 0
            } else if (line.startsWith("#EXT-X-KEY:")) {
                if (line.contains("METHOD=NONE")) {
                    curKeyUrl = null
                    curIvHex = null
                } else if (line.contains("METHOD=AES-128")) {
                    curKeyUrl = uriRe.find(line)?.groupValues?.get(1)?.let { MiruroClient.resolveM3u8Url(playlistUrl, it) }
                    curIvHex = ivRe.find(line)?.groupValues?.get(1)
                }
            } else if (!line.startsWith("#")) {
                out.add(HlsSegment(seqStart + out.size, MiruroClient.resolveM3u8Url(playlistUrl, line), curKeyUrl, curIvHex))
            }
        }
        return out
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
        val existing = store.loadSavedDownloadsManifest().filter { File(it.videoPath).exists() }
        val byPath = existing.associateBy { it.videoPath }.toMutableMap()

        val videoExts = setOf("mp4", "ts", "mkv", "webm", "m4v")
        val epRe = Regex("""(?i)Episode\s+(\d+(?:\.\d+)?)""")

        fun scan(dir: File, depth: Int) {
            if (depth > 3 || !dir.exists()) return
            dir.listFiles()?.forEach { f ->
                if (f.name.startsWith(".")) return@forEach
                if (f.isDirectory) {
                    scan(f, depth + 1)
                } else if (f.isFile && f.extension.lowercase() in videoExts &&
                    !f.name.contains(".audio.") && !f.name.endsWith(".part")
                ) {
                    if (byPath.containsKey(f.absolutePath)) return@forEach
                    val stem = f.nameWithoutExtension
                    val sidecarFile = File(f.parentFile, "$stem.ani.json")
                    val meta = sidecarFile.takeIf { it.exists() }?.let {
                        runCatching { EpisodeSidecarMeta.fromJson(JSONObject(it.readText())) }.getOrNull()
                    }
                    val ep = meta?.episode ?: epRe.find(stem)?.groupValues?.get(1) ?: "1"
                    val seasonName = meta?.seasonName ?: f.parentFile?.name ?: "Season 1"
                    val title = meta?.title ?: f.parentFile?.parentFile?.takeIf { it != store.downloadsDir }?.name ?: stem
                    val subFile = listOf("ass", "srt", "vtt")
                        .map { File(f.parentFile, "$stem.$it") }
                        .firstOrNull { it.exists() }
                    val audioFile = listOf("ts", "m4a", "mp4")
                        .map { File(f.parentFile, "$stem.audio.$it") }
                        .firstOrNull { it.exists() }
                    val alId = meta?.anilistId.orEmpty()
                    val catEntry = catalog[alId]
                    byPath[f.absolutePath] = SavedDownload(
                        id = "${alId.ifBlank { title }}:$ep",
                        animeId = meta?.animeId.orEmpty(),
                        anilistId = alId,
                        malId = meta?.malId.orEmpty(),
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
                        coverUrl = catEntry?.coverUrl
                    )
                }
            }
        }
        scan(store.downloadsDir, 0)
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

    fun deleteSavedDownload(item: SavedDownload) {
        runCatching { File(item.videoPath).delete() }
        item.audioPath?.let { runCatching { File(it).delete() } }
        item.subtitlePath?.let { runCatching { File(it).delete() } }
        item.sidecarPath?.let { runCatching { File(it).delete() } }
        _savedDownloads.update { cur ->
            val next = cur.filterNot { it.videoPath == item.videoPath }
            store.saveSavedDownloadsManifest(next)
            next
        }
    }

    private fun getJob(id: Long): DownloadJob? = _activeJobs.value.firstOrNull { it.id == id }

    private fun updateJob(id: Long, transform: (DownloadJob) -> DownloadJob) {
        _activeJobs.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }
}
