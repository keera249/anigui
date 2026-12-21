package com.anigui.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class CinemaPlaybackFixTest {

    @Test
    fun sanitizeUserAgentRejectsOkHttpAndDalvik() {
        assertEquals(HttpClient.CHROME_UA, HttpClient.sanitizeUserAgent(null))
        assertEquals(HttpClient.CHROME_UA, HttpClient.sanitizeUserAgent("  "))
        assertEquals(HttpClient.CHROME_UA, HttpClient.sanitizeUserAgent("okhttp/4.12.0"))
        assertEquals(HttpClient.CHROME_UA, HttpClient.sanitizeUserAgent("Dalvik/2.1.0 (Linux; U; Android 14)"))
        assertEquals(HttpClient.SYNC_UA, HttpClient.sanitizeUserAgent(HttpClient.SYNC_UA))
        assertEquals(HttpClient.CHROME_UA, HttpClient.sanitizeUserAgent(HttpClient.CHROME_UA))
    }

    @Test
    fun isLikelyHlsUrlDetectsMaskedAndExtensionlessPlaylists() {
        assertTrue(CinemaClient.isLikelyHlsUrl("https://cdn.example.com/stream/master.m3u8?t=1"))
        assertTrue(CinemaClient.isLikelyHlsUrl("https://vixsrc.to/playlist/214325?token=abc&expires=999"))
        assertTrue(CinemaClient.isLikelyHlsUrl("https://cdn.example.com/hls/movie/index"))
        assertTrue(CinemaClient.isLikelyHlsUrl("https://cdn.example.com/video/master.txt"))
        assertTrue(CinemaClient.isLikelyHlsUrl("https://cdn.example.com/play?id=1&format=m3u8"))
        assertFalse(CinemaClient.isLikelyHlsUrl("https://cdn.example.com/video/movie.mp4?token=1"))
        assertFalse(CinemaClient.isLikelyHlsUrl(""))
    }

    @Test
    fun webViewSnifferClassifiesMediaAndIgnoresSegmentsAndAds() {
        val vixMatch = WebViewStreamSniffer.classifyMediaUrl(
            "https://vixsrc.to/playlist/214325?token=5bb6e4&expires=1802644773&lang=en"
        )
        assertNotNull(vixMatch)
        assertTrue(vixMatch!!.isHls)

        val m3u8Match = WebViewStreamSniffer.classifyMediaUrl("https://edge.cdn.net/hls/master.m3u8")
        assertNotNull(m3u8Match)
        assertTrue(m3u8Match!!.isHls)

        val mp4Match = WebViewStreamSniffer.classifyMediaUrl("https://cdn.example.com/movies/matrix.mp4?e=123")
        assertNotNull(mp4Match)
        assertFalse(mp4Match!!.isHls)

        assertNull(WebViewStreamSniffer.classifyMediaUrl("https://sc-u16-01.vix-content.net/hls/video/480p/0000-0500.ts?token=abc"))
        assertNull(WebViewStreamSniffer.classifyMediaUrl("https://cdn.example.com/hls/seg001.m4s"))
        assertNull(WebViewStreamSniffer.classifyMediaUrl("https://vixsrc.to/storage/enc.key"))
        assertNull(WebViewStreamSniffer.classifyMediaUrl("https://cdn.example.com/sub/en.vtt"))
        assertNull(WebViewStreamSniffer.classifyMediaUrl("https://cdn.example.com/app.js"))
        assertNull(WebViewStreamSniffer.classifyMediaUrl("https://googleads.g.doubleclick.net/pagead/video.mp4"))
    }

    @Test
    fun prioritizeFailoverSpreadsDistinctServersAndHostsFirst() {
        val candidates = listOf(
            StreamCandidate(quality = "1080p", server = "VixSrc", videoUrl = "https://vixsrc.to/playlist/1?rendition=1080p"),
            StreamCandidate(quality = "720p", server = "VixSrc", videoUrl = "https://vixsrc.to/playlist/1?rendition=720p"),
            StreamCandidate(quality = "1080p HLS", server = "VixSrc HLS", videoUrl = "https://vixsrc.to/playlist/1?lang=en"),
            StreamCandidate(quality = "720p", server = "VidSrc.buzz", videoUrl = "https://cdn.buzz.example/play.m3u8")
        )
        val order = CinemaClient.prioritizeFailoverOrder(candidates, startIndex = 0)
        assertEquals(0, order.first())
        // Indices 2 (VixSrc HLS @ vixsrc.to) and 3 (VidSrc.buzz @ cdn.buzz.example) are distinct (server, host)
        // pairs and must appear before duplicate index 1 (VixSrc @ vixsrc.to).
        assertTrue(order.indexOf(2) < order.indexOf(1))
        assertTrue(order.indexOf(3) < order.indexOf(1))
    }

    @Test
    fun probeStreamCandidateDetailedUsesGetAndDetectsDisguisedHls() {
        val seenMethod = AtomicReference<String>("")
        val seenUa = AtomicReference<String>("")
        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val worker = thread(isDaemon = true) {
            repeat(3) {
                server.accept().use { sock ->
                    val reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))
                    val reqLine = reader.readLine().orEmpty()
                    seenMethod.set(reqLine.substringBefore(' '))
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("User-Agent:", ignoreCase = true)) {
                            seenUa.set(line.substringAfter(':').trim())
                        }
                    }
                    val path = reqLine.substringAfter(' ').substringBefore(' ')
                    val (status, contentType, bodyBytes) = when {
                        path == "/video.txt" -> Triple(
                            "200 OK",
                            "text/plain",
                            "#EXTM3U\n#EXT-X-VERSION:3\n".toByteArray(StandardCharsets.UTF_8)
                        )
                        path == "/blocked.m3u8" -> Triple(
                            "200 OK",
                            "text/html",
                            "<!doctype html><html><title>Just a moment...</title></html>".toByteArray(StandardCharsets.UTF_8)
                        )
                        else -> Triple(
                            "206 Partial Content",
                            "video/mp4",
                            byteArrayOf(0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70)
                        )
                    }
                    val respHeaders = "HTTP/1.1 $status\r\nContent-Type: $contentType\r\nContent-Length: ${bodyBytes.size}\r\nConnection: close\r\n\r\n"
                    sock.getOutputStream().use { out ->
                        out.write(respHeaders.toByteArray(StandardCharsets.US_ASCII))
                        out.write(bodyBytes)
                        out.flush()
                    }
                }
            }
        }

        try {
            val maskedHls = CinemaClient.probeStreamCandidateDetailed(
                StreamCandidate(
                    quality = "Auto",
                    server = "Test",
                    videoUrl = "http://127.0.0.1:$port/video.txt",
                    isHls = false,
                    userAgent = "okhttp/4.12.0"
                ),
                timeoutSec = 3
            )
            assertEquals(StreamProbeResult.ValidHls, maskedHls)
            assertEquals("GET", seenMethod.get())
            assertEquals(HttpClient.CHROME_UA, seenUa.get())

            val htmlBlocked = CinemaClient.probeStreamCandidateDetailed(
                StreamCandidate(
                    quality = "Auto",
                    server = "Test",
                    videoUrl = "http://127.0.0.1:$port/blocked.m3u8",
                    isHls = true
                ),
                timeoutSec = 3
            )
            assertEquals(StreamProbeResult.Failed, htmlBlocked)

            val mp4Ok = CinemaClient.probeStreamCandidateDetailed(
                StreamCandidate(
                    quality = "Auto",
                    server = "Test",
                    videoUrl = "http://127.0.0.1:$port/movie.mp4",
                    isHls = false
                ),
                timeoutSec = 3
            )
            assertEquals(StreamProbeResult.ValidProgressive, mp4Ok)
        } finally {
            server.close()
            worker.join(1000)
        }
    }
}
