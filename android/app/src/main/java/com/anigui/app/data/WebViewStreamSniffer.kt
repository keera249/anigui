package com.anigui.app.data

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI
import java.util.concurrent.atomic.AtomicReference

data class MediaUrlMatch(val isHls: Boolean)

data class SniffedStream(
    val url: String,
    val isHls: Boolean,
    val referer: String,
    val origin: String,
    val userAgent: String,
    val cookie: String
)

object WebViewStreamSniffer {
    private val IGNORED_EXTENSIONS = listOf(
        ".ts", ".m4s", ".key", ".vtt", ".srt", ".ass",
        ".js", ".mjs", ".css", ".png", ".jpg", ".jpeg",
        ".webp", ".gif", ".svg", ".woff", ".woff2", ".ico",
        ".json", ".wasm", ".map"
    )

    private val AD_AND_ANALYTICS_HOSTS = listOf(
        "doubleclick",
        "googlesyndication",
        "google-analytics",
        "googletagmanager",
        "facebook.net",
        "facebook.com",
        "histats",
        "adsterra",
        "popads",
        "adnxs",
        "taboola",
        "outbrain",
        "mc.yandex"
    )

    fun classifyMediaUrl(rawUrl: String): MediaUrlMatch? {
        val url = rawUrl.trim()
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            return null
        }
        val lower = url.lowercase()
        val host = runCatching { URI(url).host?.lowercase().orEmpty() }.getOrDefault("")
        if (AD_AND_ANALYTICS_HOSTS.any { host.contains(it) || lower.contains("://$it") }) {
            return null
        }
        val pathLower = url.substringBefore('?').substringBefore('#').lowercase()
        if (IGNORED_EXTENSIONS.any { pathLower.endsWith(it) }) {
            return null
        }

        val isHls = pathLower.endsWith(".m3u8") ||
            lower.contains(".m3u8") ||
            pathLower.contains("/playlist/") ||
            pathLower.contains("/hls/") ||
            pathLower.endsWith("/master.txt") ||
            pathLower.endsWith("/index.txt") ||
            lower.contains("format=m3u8") ||
            lower.contains("type=m3u8")
        if (isHls) {
            return MediaUrlMatch(isHls = true)
        }

        val isProgressive = (pathLower.endsWith(".mp4") ||
            pathLower.contains(".mp4/") ||
            pathLower.endsWith(".mkv") ||
            pathLower.endsWith(".webm")) &&
            !lower.contains("preroll") &&
            !lower.contains("vast")
        if (isProgressive) {
            return MediaUrlMatch(isHls = false)
        }
        return null
    }

    private fun headerIgnoreCase(headers: Map<String, String>?, key: String): String {
        if (headers.isNullOrEmpty()) return ""
        return headers.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value?.trim().orEmpty()
    }

    private fun mergeCookies(headerCookie: String, jarCookie: String?): String {
        val parts = linkedSetOf<String>()
        for (raw in listOf(headerCookie, jarCookie.orEmpty())) {
            raw.split(';').map { it.trim() }.filter { it.isNotEmpty() }.forEach { parts.add(it) }
        }
        return parts.joinToString("; ")
    }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun sniffEmbedUrl(
        context: Context,
        embedUrl: String,
        referer: String = "",
        timeoutMs: Long = 11_000L
    ): SniffedStream? {
        val deferred = CompletableDeferred<SniffedStream?>()
        val firstProgressive = AtomicReference<SniffedStream?>(null)
        val timerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var webView: WebView? = null

        return try {
            val created = withContext(Dispatchers.Main) {
                runCatching {
                    val wv = WebView(context.applicationContext)
                    wv.settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        mediaPlaybackRequiresUserGesture = false
                        userAgentString = HttpClient.CHROME_UA
                        loadsImagesAutomatically = false
                        blockNetworkImage = true
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                        }
                    }
                    runCatching {
                        CookieManager.getInstance().setAcceptCookie(true)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                            CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
                        }
                    }
                    wv.webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val target = request?.url?.toString().orEmpty()
                            return !target.startsWith("http://", ignoreCase = true) &&
                                !target.startsWith("https://", ignoreCase = true)
                        }

                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? {
                            if (request == null || deferred.isCompleted) return null
                            if (!request.method.equals("GET", ignoreCase = true)) return null
                            val reqUrl = request.url?.toString()?.trim().orEmpty()
                            val match = classifyMediaUrl(reqUrl) ?: return null
                            val reqHeaders = request.requestHeaders
                            val capturedRef = headerIgnoreCase(reqHeaders, "Referer")
                                .ifBlank { referer.ifBlank { embedUrl } }
                            val capturedOrigin = headerIgnoreCase(reqHeaders, "Origin")
                                .ifBlank { CinemaClient.extractOrigin(capturedRef) }
                            val capturedUa = HttpClient.sanitizeUserAgent(
                                headerIgnoreCase(reqHeaders, "User-Agent")
                            )
                            val jarCookie = runCatching {
                                CookieManager.getInstance().getCookie(reqUrl)
                            }.getOrNull()
                            val capturedCookie = mergeCookies(
                                headerIgnoreCase(reqHeaders, "Cookie"),
                                jarCookie
                            )
                            val sniffed = SniffedStream(
                                url = reqUrl,
                                isHls = match.isHls,
                                referer = capturedRef,
                                origin = capturedOrigin,
                                userAgent = capturedUa,
                                cookie = capturedCookie
                            )
                            if (match.isHls) {
                                deferred.complete(sniffed)
                            } else if (firstProgressive.compareAndSet(null, sniffed)) {
                                timerScope.launch {
                                    delay(2_000L)
                                    if (!deferred.isCompleted) {
                                        deferred.complete(sniffed)
                                    }
                                }
                            }
                            return null
                        }
                    }
                    val loadHeaders = buildMap {
                        if (referer.isNotBlank()) put("Referer", referer)
                    }
                    if (loadHeaders.isNotEmpty()) {
                        wv.loadUrl(embedUrl, loadHeaders)
                    } else {
                        wv.loadUrl(embedUrl)
                    }
                    webView = wv
                    true
                }.getOrDefault(false)
            }
            if (!created) return null
            withTimeoutOrNull(timeoutMs) { deferred.await() } ?: firstProgressive.get()
        } finally {
            timerScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            withContext(NonCancellable + Dispatchers.Main) {
                webView?.let { wv ->
                    runCatching {
                        wv.stopLoading()
                        wv.loadUrl("about:blank")
                        wv.webViewClient = WebViewClient()
                        wv.destroy()
                    }
                }
            }
        }
    }

    suspend fun sniffCinemaStreams(
        context: Context,
        item: AnimeSearchResult,
        epNo: String,
        timeoutPerEmbedMs: Long = 10_000L
    ): List<StreamCandidate> {
        val kind = item.inferredMediaKind()
        val ids = CinemaClient.resolveCinemaIds(item)
        val imdb = ids.imdbId
        val tmdb = ids.tmdbId
        val (season, episode) = if (kind == MediaKind.Series) {
            CinemaClient.parseSeasonEpisodeToken(epNo)
                ?: epNo.trim().toIntOrNull()?.let { 1 to it }
                ?: (1 to 1)
        } else {
            1 to 1
        }

        val targets = mutableListOf<Triple<String, String, String>>()
        if (!tmdb.isNullOrBlank()) {
            val vixUrl = if (kind == MediaKind.Movie) {
                "https://vixsrc.to/movie/$tmdb"
            } else {
                "https://vixsrc.to/tv/$tmdb/$season/$episode"
            }
            targets.add(Triple("VixSrc", vixUrl, "https://vixsrc.to/"))
        }
        val buzzId = imdb ?: tmdb
        if (!buzzId.isNullOrBlank()) {
            val buzzUrl = if (kind == MediaKind.Movie) {
                "https://vidsrc.buzz/embed/movie/$buzzId"
            } else {
                "https://vidsrc.buzz/embed/tv/$buzzId/$season/$episode"
            }
            targets.add(Triple("VidSrc.buzz", buzzUrl, "https://www.2embed.cc/"))
        }
        if (!tmdb.isNullOrBlank()) {
            val suUrl = if (kind == MediaKind.Movie) {
                "https://vidsrc.su/embed/movie/$tmdb"
            } else {
                "https://vidsrc.su/embed/tv/$tmdb/$season/$episode"
            }
            targets.add(Triple("VidSrc.su", suUrl, "https://vidsrc.su/"))
        }

        for ((label, embedUrl, refUrl) in targets) {
            val sniffed = sniffEmbedUrl(context, embedUrl, refUrl, timeoutPerEmbedMs) ?: continue
            val out = mutableListOf<StreamCandidate>()
            if (sniffed.isHls) {
                val headers = buildMap {
                    if (sniffed.referer.isNotBlank()) put("Referer", sniffed.referer)
                    if (sniffed.origin.isNotBlank()) put("Origin", sniffed.origin)
                    if (sniffed.cookie.isNotBlank()) put("Cookie", sniffed.cookie)
                }
                val fetched = runCatching {
                    HttpClient.getTextWithFinalUrl(
                        url = sniffed.url,
                        headers = headers,
                        timeoutSec = 8,
                        userAgent = sniffed.userAgent
                    )
                }.getOrNull()
                if (fetched != null && fetched.second.contains("#EXTM3U")) {
                    val (finalUrl, m3u8) = fetched
                    val subRef = CinemaClient.parseM3u8SubtitleRef(m3u8, finalUrl)
                    val (audioUrl, variants) = MiruroClient.parseM3u8(m3u8, finalUrl)
                    val topHeight = variants.maxOfOrNull { (q, _) ->
                        Regex("""(\d+)p""", RegexOption.IGNORE_CASE).find(q)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    } ?: 0
                    val masterQ = if (topHeight > 0) "${topHeight}p HLS" else "Auto"
                    out.add(
                        StreamCandidate(
                            quality = masterQ,
                            server = "$label HLS",
                            videoUrl = finalUrl,
                            audioUrl = "",
                            referer = sniffed.referer,
                            origin = sniffed.origin,
                            isHls = true,
                            subtitle = subRef,
                            userAgent = sniffed.userAgent,
                            cookie = sniffed.cookie
                        )
                    )
                    for ((quality, vurl) in variants) {
                        out.add(
                            StreamCandidate(
                                quality = quality,
                                server = "$label Web",
                                videoUrl = vurl,
                                audioUrl = audioUrl,
                                referer = sniffed.referer,
                                origin = sniffed.origin,
                                isHls = true,
                                subtitle = subRef,
                                userAgent = sniffed.userAgent,
                                cookie = sniffed.cookie
                            )
                        )
                    }
                    return out.distinctBy { it.videoUrl }
                }
            }
            out.add(
                StreamCandidate(
                    quality = "Auto",
                    server = "$label Web",
                    videoUrl = sniffed.url,
                    audioUrl = "",
                    referer = sniffed.referer,
                    origin = sniffed.origin,
                    isHls = sniffed.isHls,
                    userAgent = sniffed.userAgent,
                    cookie = sniffed.cookie
                )
            )
            return out
        }
        return emptyList()
    }
}
