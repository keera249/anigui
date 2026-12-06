package com.anigui.app.data

import android.content.Context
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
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

class DownloadManager(private val appContext: Context, private val store: Store) {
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
        val authoritativeTotal: AtomicBoolean = AtomicBoolean(false),
        val generation: AtomicLong = AtomicLong(0L),
        val workerMutex: Mutex = Mutex(),
        var coroutineJob: Job? = null
    ) {
        fun beginGeneration(): Long {
            val next = generation.incrementAndGet()
            pauseRequested.set(false)
            return next
        }

        fun shouldStop(genId: Long): Boolean =
            cancelRequested.get() || pauseRequested.get() || generation.get() != genId
    }

    private val controls = ConcurrentHashMap<Long, JobControl>()
    private val jobAnimeMeta = ConcurrentHashMap<Long, AnimeSearchResult>()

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

    fun resolveAnimeFolderAndSeason(title: String, format: String, epNo: String = ""): Pair<String, String> {
        if (format.equals("MOVIE", ignoreCase = true)) {
            return sanitizePathComponent(title) to "Movies"
        }
        CinemaClient.parseSeasonEpisodeToken(epNo)?.first?.let { s ->
            return sanitizePathComponent(title) to "Season $s"
        }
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
        val m3u8 = runCatching { HttpClient.getText(url, headers, timeoutSec = 6) }.getOrNull() ?: return 0L
        if (!m3u8.contains("#EXTM3U")) return 0L
        // Follow master playlist highest bandwidth variant
        if (m3u8.contains("#EXT-X-STREAM-INF")) {
            val best = pickHighestBandwidthVariant(m3u8, url) ?: return 0L
            return estimateHlsPlaylistBytes(best, headers, depth + 1)
        }
        val lines = m3u8.lines().map { it.trim() }
        var initBytes = 0L
        val mapUriRe = Regex("""URI="([^"]+)"""")
        val brRe = Regex("""#EXT-X-BYTERANGE:(\d+)""")
        var brSum = 0L
        var brCount = 0
        val segEntries = mutableListOf<Pair<String, Double>>()
        var pendingDur = 0.0
        var totalDur = 0.0

        for (l in lines) {
            if (l.isEmpty()) continue
            when {
                l.startsWith("#EXT-X-MAP:") -> {
                    val mapUrl = mapUriRe.find(l)?.groupValues?.get(1)?.let { MiruroClient.resolveM3u8Url(url, it) }
                    if (mapUrl != null && initBytes == 0L) {
                        initBytes = HttpClient.headContentLength(mapUrl, headers, 5)
                    }
                }
                l.startsWith("#EXTINF:") -> {
                    pendingDur = l.removePrefix("#EXTINF:").substringBefore(',').trim().toDoubleOrNull()?.takeIf { it > 0.0 } ?: 0.0
                }
                l.startsWith("#EXT-X-BYTERANGE:") -> {
                    brRe.find(l)?.groupValues?.get(1)?.toLongOrNull()?.let {
                        brSum += it
                        brCount++
                    }
                }
                !l.startsWith("#") -> {
                    val d = pendingDur
                    pendingDur = 0.0
                    totalDur += d
                    segEntries.add(MiruroClient.resolveM3u8Url(url, l) to d)
                }
            }
        }
        if (brCount > 0 && brSum > 0L) return initBytes + brSum
        if (segEntries.isEmpty()) return 0L

        // Sample interior segments (avoiding seg 0 intro and lastIndex trailing partial)
        val sampleIndices = if (segEntries.size <= 8) {
            segEntries.indices.toList()
        } else {
            (1..5).map { ((it * segEntries.size) / 6).coerceIn(1, segEntries.lastIndex - 1) }.distinct()
        }
        var sampleBytes = 0L
        var sampleDur = 0.0
        var valid = 0
        var allHaveDur = true
        for (idx in sampleIndices) {
            val (segUrl, segDur) = segEntries[idx]
            val len = HttpClient.headContentLength(segUrl, headers, 5)
            if (len > 0L) {
                sampleBytes += len
                sampleDur += segDur
                if (segDur <= 0.0) allHaveDur = false
                valid++
            }
        }
        if (valid == 0) return 0L
        val bodyEst = if (totalDur > 0.0 && sampleDur > 0.0 && allHaveDur) {
            kotlin.math.round((sampleBytes.toDouble() / sampleDur) * totalDur).toLong()
        } else {
            kotlin.math.round((sampleBytes.toDouble() / valid.toDouble()) * segEntries.size.toDouble()).toLong()
        }
        return initBytes + bodyEst.coerceAtLeast(0L)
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

        // Remove prior Failed entry for same ep
        _activeJobs.update { list ->
            list.filterNot {
                (it.anilistId.ifBlank { sanitizePathComponent(it.title) }) == keyAl &&
                    it.episode == episode &&
                    it.status == DownloadStatus.Failed
            }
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
        DownloadForegroundService.ensureRunning(appContext)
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
                        val (animeFolder, seasonFolder) = resolveAnimeFolderAndSeason(resolvedAnime.title, resolvedAnime.format, epNo)
                        val targetDir = File(File(dlRoot, animeFolder), seasonFolder).apply { mkdirs() }

                        // Build ordered candidate list: explicit/saved first, plus Miruro/Cinema fallbacks on failure
                        val orderedCandidates = mutableListOf<StreamCandidate>()
                        val allCandidates = mutableListOf<StreamCandidate>()
                        if (explicitCandidate != null) {
                            orderedCandidates.add(explicitCandidate)
                            allCandidates.add(explicitCandidate)
                        } else {
                            val cands = if (resolvedAnime.isCinema()) {
                                CinemaClient.fetchStreams(resolvedAnime, epNo)
                            } else {
                                MiruroClient.fetchStreams(settings.miruroBase, resolvedAnime.miruroId, epNo, settings.mode).first
                            }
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

                            // Kick off async authoritative size probe (always overrides rough dynamic guess)
                            launch {
                                val est = runCatching { estimateCandidateTotalBytes(candidate) }.getOrDefault(0L)
                                if (est > 0L && !ctrl.shouldStop(genId)) {
                                    ctrl.authoritativeTotal.set(true)
                                    updateJob(jobId) { cur ->
                                        cur.copy(totalBytes = maxOf(cur.downloadedBytes, est))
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
                                        titleAliases = SubtitleEngine.buildTitleAliases(resolvedAnime)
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
                                cleanupStaging(jobId)
                                stage.mkdirs()
                                ctrl.authoritativeTotal.set(false)
                                updateJob(jobId) { it.copy(downloadedBytes = 0L, totalBytes = 0L, speedBytesPerSec = 0.0) }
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

                        // If only explicitCandidate was given and it failed, resolve Miruro candidates for fallback
                        if (resultTriple == null && explicitCandidate != null && !ctrl.shouldStop(genId)) {
                            val fallbackList = runCatching {
                                MiruroClient.fetchStreams(settings.miruroBase, resolvedAnime.miruroId, epNo, settings.mode).first
                            }.getOrDefault(emptyList())
                            val orderedFallback = if (fallbackList.isNotEmpty()) {
                                val primaryIdx = MiruroClient.selectQualityIndex(fallbackList, qualityPref)
                                listOf(fallbackList[primaryIdx]) + fallbackList.filterIndexed { i, _ -> i != primaryIdx }
                            } else emptyList()

                            for (cand in orderedFallback) {
                                if (ctrl.shouldStop(genId)) break
                                if (!triedUrls.add(cand.videoUrl)) continue
                                cleanupStaging(jobId)
                                stage.mkdirs()
                                ctrl.authoritativeTotal.set(false)
                                updateJob(jobId) { it.copy(downloadedBytes = 0L, totalBytes = 0L, speedBytesPerSec = 0.0) }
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

                        val (videoStageFile, audioStageFile, stagedSub) = resultTriple
                            ?: throw (lastErr ?: IOException("No valid stream found"))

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

                        val finalVideo: File
                        var finalAudio: File? = null
                        var finalSub: File? = null
                        var hasEmbeddedSub = false

                        if (muxedOk && mergedStageMp4.exists() && mergedStageMp4.length() > 0L) {
                            finalVideo = File(targetDir, "$stem.mp4")
                            if (finalVideo.exists()) finalVideo.delete()
                            moveFile(mergedStageMp4, finalVideo)
                            // Remove any stale unmerged video, audio, or external subtitle files for this episode
                            listOf("ts", "mkv", "webm", "m4v").forEach { oldExt ->
                                File(targetDir, "$stem.$oldExt").takeIf { it.exists() }?.delete()
                            }
                            listOf("ts", "m4a", "mp4").forEach { oldAExt ->
                                File(targetDir, "$stem.audio.$oldAExt").takeIf { it.exists() }?.delete()
                            }
                            listOf("ass", "srt", "vtt").forEach { oldSExt ->
                                File(targetDir, "$stem.$oldSExt").takeIf { it.exists() }?.delete()
                            }
                            runCatching { videoStageFile.delete() }
                            runCatching { audioStageFile?.delete() }
                            runCatching { stagedSub?.delete() }
                            hasEmbeddedSub = hasSubtitleInput && MediaMuxerHelper.extractEmbeddedSubtitles(finalVideo).isNotEmpty()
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
                            hasEmbeddedSubtitle = hasEmbeddedSub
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
                            coverUrl = resolvedAnime.coverUrl,
                            hasEmbeddedSubtitle = hasEmbeddedSub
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
        val client = HttpClient.clientWithTimeout(12, 25)
        var attempts = 0
        var emaSpeed = 0.0
        var lastTick = System.currentTimeMillis()
        var tickBytes = 0L
        var knownPartTotal = 0L

        while (attempts < 6) {
            if (ctrl.shouldStop(genId)) return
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
                        val total = knownPartTotal.takeIf { it > 0L } ?: HttpClient.headContentLength(url, headers, 5)
                        if (total > 0L && existing >= total) {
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
                        outFile.delete()
                        attempts++
                        return@use
                    }
                    if (resp.code in setOf(401, 403, 404, 410, 451)) {
                        // Permanent URL failure (expired token / missing); fail fast so next server candidate can run
                        attempts = 999
                        throw IOException("Server rejected stream (HTTP ${resp.code})")
                    }
                    if (!resp.isSuccessful) {
                        throw IOException("HTTP ${resp.code}")
                    }
                    val ct = resp.header("Content-Type").orEmpty().lowercase()
                    if (ct.contains("text/html") || ct.contains("mpegurl")) {
                        attempts = 999
                        throw IOException("Unexpected content type: $ct")
                    }
                    val append = resp.code == 206 && existing > 0L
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
                attempts++
                if (attempts >= 6 || ctrl.shouldStop(genId)) throw e
                delay((800L shl minOf(attempts - 1, 4)).coerceAtMost(12_000L))
            }
        }
        throw IOException("Direct download failed after retries")
    }

    // --- 10-Worker Parallel HLS Segment Downloader (with AES-128, fMP4 INIT/BYTERANGE & Per-Segment Pause/Resume) ---
    private data class HlsSegment(
        val index: Int,
        val url: String,
        val keyUrl: String? = null,
        val ivHex: String? = null,
        val byteRangeHeader: String? = null
    )

    private data class HlsPlaylistData(
        val segments: List<HlsSegment>,
        val initMapUrl: String? = null,
        val initByteRangeHeader: String? = null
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

        val videoPl = resolveHlsPlaylistData(candidate.videoUrl, headers)
        val videoSegs = videoPl.segments
        if (videoSegs.isEmpty()) throw IOException("No HLS segments found in playlist")
        val audioPl = if (candidate.audioUrl.isNotBlank()) {
            resolveHlsPlaylistData(candidate.audioUrl, headers)
        } else HlsPlaylistData(emptyList())
        val audioSegs = audioPl.segments

        // Fetch fMP4 init segments (#EXT-X-MAP) if present
        val vInitFile = videoPl.initMapUrl?.let { mapUrl ->
            val f = File(segsDir, "v_init.mp4")
            if (!f.exists() || f.length() == 0L) {
                val initBytes = HttpClient.getBytes(mapUrl, headers, timeoutSec = 15, rangeHeader = videoPl.initByteRangeHeader)
                f.writeBytes(initBytes)
            }
            f
        }
        val aInitFile = audioPl.initMapUrl?.let { mapUrl ->
            val f = File(segsDir, "a_init.mp4")
            if (!f.exists() || f.length() == 0L) {
                val initBytes = HttpClient.getBytes(mapUrl, headers, timeoutSec = 15, rangeHeader = audioPl.initByteRangeHeader)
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

        // Progress reporter: only estimate dynamically when authoritativeTotal is not set,
        // and calculate video & audio averages separately so audio never skews video or vice versa.
        val progressJob = launch {
            var ema = 0.0
            var lastTime = System.currentTimeMillis()
            var lastBytes = downloadedBytes.get()
            while (isActive && !ctrl.shouldStop(genId)) {
                delay(250L)
                val now = System.currentTimeMillis()
                val curBytes = downloadedBytes.get()
                val dt = (now - lastTime).coerceAtLeast(1L)
                val delta = (curBytes - lastBytes).coerceAtLeast(0L)
                val inst = delta * 1000.0 / dt
                ema = if (ema <= 0.0) inst else ema * 0.65 + inst * 0.35
                lastTime = now
                lastBytes = curBytes

                val vDone = completedVideoCount.get()
                val aDone = completedAudioCount.get()
                val dynEst = if (!ctrl.authoritativeTotal.get() && vDone >= minOf(6L, videoSegs.size.toLong()) && vDone > 0L) {
                    val vEst = ((completedVideoBytes.get().toDouble() / vDone.toDouble()) * videoSegs.size.toDouble()).toLong()
                    val aEst = if (audioSegs.isEmpty()) 0L else if (aDone > 0L) {
                        ((completedAudioBytes.get().toDouble() / aDone.toDouble()) * audioSegs.size.toDouble()).toLong()
                    } else 0L
                    maxOf(curBytes, (vInitFile?.length() ?: 0L) + (aInitFile?.length() ?: 0L) + vEst + aEst)
                } else 0L

                updateJob(jobId) { cur ->
                    val nextTotal = when {
                        ctrl.authoritativeTotal.get() -> if (cur.totalBytes > 0L) maxOf(cur.totalBytes, curBytes) else 0L
                        dynEst > 0L -> dynEst
                        else -> if (cur.totalBytes > 0L) maxOf(cur.totalBytes, curBytes) else 0L
                    }
                    cur.copy(
                        downloadedBytes = curBytes,
                        totalBytes = nextTotal,
                        speedBytesPerSec = ema
                    )
                }
            }
        }

        try {
            val workerSem = Semaphore(8)
            val allTasks = videoSegs.map { Triple(true, it, File(segsDir, "v_%05d.seg".format(java.util.Locale.US, it.index))) } +
                audioSegs.map { Triple(false, it, File(segsDir, "a_%05d.seg".format(java.util.Locale.US, it.index))) }

            allTasks.map { (isVideo, seg, targetFile) ->
                async(Dispatchers.IO) {
                    if (targetFile.exists() && targetFile.length() > 0L) return@async
                    workerSem.withPermit {
                        if (ctrl.shouldStop(genId)) return@withPermit
                        var lastErr: Exception? = null
                        for (attempt in 1..6) {
                            if (ctrl.shouldStop(genId)) return@withPermit
                            try {
                                var bytes = HttpClient.getBytes(
                                    seg.url,
                                    headers,
                                    timeoutSec = 20,
                                    rangeHeader = seg.byteRangeHeader
                                )
                                if (seg.keyUrl != null) {
                                    val key = keyCache.getOrPut(seg.keyUrl) {
                                        HttpClient.getBytes(seg.keyUrl, headers, timeoutSec = 10)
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
                                downloadedBytes.addAndGet(segLen)
                                if (isVideo) {
                                    completedVideoBytes.addAndGet(segLen)
                                    completedVideoCount.incrementAndGet()
                                } else {
                                    completedAudioBytes.addAndGet(segLen)
                                    completedAudioCount.incrementAndGet()
                                }
                                return@withPermit
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                lastErr = e
                                val msg = e.message.orEmpty()
                                if (msg.contains("HTTP 403") || msg.contains("HTTP 404") || msg.contains("HTTP 410")) {
                                    throw e
                                }
                                delay((500L shl minOf(attempt - 1, 4)).coerceAtMost(8000L))
                            }
                        }
                        throw lastErr ?: IOException("Failed HLS segment ${seg.index}")
                    }
                }
            }.awaitAll()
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
        updateJob(jobId) { it.copy(downloadedBytes = finalTotal, totalBytes = finalTotal, speedBytesPerSec = 0.0) }
        vOut to aOut
    }

    private fun resolveHlsPlaylistData(playlistUrl: String, headers: Map<String, String>, depth: Int = 0): HlsPlaylistData {
        if (depth > 2) return HlsPlaylistData(emptyList())
        val m3u8 = HttpClient.getText(playlistUrl, headers, timeoutSec = 12)
        if (!m3u8.contains("#EXTM3U")) return HlsPlaylistData(emptyList())
        if (m3u8.contains("#EXT-X-STREAM-INF")) {
            val best = pickHighestBandwidthVariant(m3u8, playlistUrl) ?: return HlsPlaylistData(emptyList())
            return resolveHlsPlaylistData(best, headers, depth + 1)
        }
        val uriRe = Regex("""URI="([^"]+)"""")
        val brAttrRe = Regex("""BYTERANGE="([^"]+)"""")
        val ivRe = Regex("""IV=0x([0-9a-fA-F]+)""")
        var curKeyUrl: String? = null
        var curIvHex: String? = null
        var initMapUrl: String? = null
        var initByteRangeHeader: String? = null
        var seqStart = 0
        var pendingRange: Pair<Long, Long>? = null
        var nextImplicitOffset = 0L
        val out = mutableListOf<HlsSegment>()

        fun parseByteRangeSpec(spec: String): Pair<Long, Long>? {
            val clean = spec.trim()
            val lenStr = clean.substringBefore('@')
            val len = lenStr.toLongOrNull()?.takeIf { it > 0L } ?: return null
            val offset = if (clean.contains('@')) {
                clean.substringAfter('@').toLongOrNull() ?: nextImplicitOffset
            } else {
                nextImplicitOffset
            }
            nextImplicitOffset = offset + len
            return offset to (offset + len - 1L)
        }

        for (rawLine in m3u8.lineSequence()) {
            val line = rawLine.trim()
            if (line.isBlank()) continue
            if (line.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
                seqStart = line.substringAfter(':').trim().toIntOrNull() ?: 0
            } else if (line.startsWith("#EXT-X-MAP:") && initMapUrl == null) {
                initMapUrl = uriRe.find(line)?.groupValues?.get(1)?.let { MiruroClient.resolveM3u8Url(playlistUrl, it) }
                initByteRangeHeader = brAttrRe.find(line)?.groupValues?.get(1)?.let { spec ->
                    parseByteRangeSpec(spec)?.let { (start, end) -> "bytes=$start-$end" }
                }
            } else if (line.startsWith("#EXT-X-BYTERANGE:")) {
                pendingRange = parseByteRangeSpec(line.removePrefix("#EXT-X-BYTERANGE:"))
            } else if (line.startsWith("#EXT-X-KEY:")) {
                if (line.contains("METHOD=NONE")) {
                    curKeyUrl = null
                    curIvHex = null
                } else if (line.contains("METHOD=AES-128")) {
                    curKeyUrl = uriRe.find(line)?.groupValues?.get(1)?.let { MiruroClient.resolveM3u8Url(playlistUrl, it) }
                    curIvHex = ivRe.find(line)?.groupValues?.get(1)
                }
            } else if (!line.startsWith("#")) {
                val rangeHeader = pendingRange?.let { (start, end) -> "bytes=$start-$end" }
                pendingRange = null
                out.add(HlsSegment(seqStart + out.size, MiruroClient.resolveM3u8Url(playlistUrl, line), curKeyUrl, curIvHex, rangeHeader))
            }
        }
        return HlsPlaylistData(out, initMapUrl, initByteRangeHeader)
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
                    val ep = meta?.episode ?: if (stem.equals("Movie", ignoreCase = true)) "1" else (epRe.find(stem)?.groupValues?.get(1) ?: "1")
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
                        coverUrl = catEntry?.coverUrl,
                        hasEmbeddedSubtitle = meta?.hasEmbeddedSubtitle ?: false
                    )
                }
            }
        }
        scan(store.downloadsDir, 0)
        // Also pick up any previously saved episodes inside legacy Downloads/Ani-GUI when using the default folder.
        val legacyDir = store.defaultPublicDownloadsDir().parentFile?.let { File(it, "Ani-GUI") }
        if (legacyDir != null && legacyDir.absolutePath != store.downloadsDir.absolutePath && legacyDir.exists()) {
            scan(legacyDir, 0)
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

    private fun removeSavedItemFiles(item: SavedDownload) {
        runCatching { File(item.videoPath).delete() }
        item.audioPath?.let { runCatching { File(it).delete() } }
        item.subtitlePath?.let { runCatching { File(it).delete() } }
        item.sidecarPath?.let { runCatching { File(it).delete() } }
    }

    fun deleteSavedDownload(item: SavedDownload) {
        deleteSavedDownloads(listOf(item))
    }

    fun deleteSavedDownloads(items: List<SavedDownload>) {
        if (items.isEmpty()) return
        val targetPaths = items.mapTo(HashSet()) { it.videoPath }
        items.forEach { removeSavedItemFiles(it) }
        _savedDownloads.update { cur ->
            val next = cur.filterNot { it.videoPath in targetPaths }
            store.saveSavedDownloadsManifest(next)
            next
        }
    }

    private fun getJob(id: Long): DownloadJob? = _activeJobs.value.firstOrNull { it.id == id }

    private fun updateJob(id: Long, transform: (DownloadJob) -> DownloadJob) {
        _activeJobs.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }
}
