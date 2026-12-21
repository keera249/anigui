package com.anigui.app.data

import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

object HttpClient {
    const val CHROME_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    const val SYNC_UA = "e-ma-sync/1.0"

    fun sanitizeUserAgent(ua: String?): String {
        val trimmed = ua?.trim().orEmpty()
        val lower = trimmed.lowercase()
        return if (trimmed.isEmpty() || lower.startsWith("okhttp/") || lower.startsWith("dalvik/")) {
            CHROME_UA
        } else {
            trimmed
        }
    }

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
        .dispatcher(Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 12
        })
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .addInterceptor { chain ->
            val req = chain.request()
            val curUa = req.header("User-Agent")
            val safeUa = sanitizeUserAgent(curUa)
            if (safeUa == curUa) {
                chain.proceed(req)
            } else {
                chain.proceed(req.newBuilder().header("User-Agent", safeUa).build())
            }
        }
        .build()

    fun clientWithTimeout(connectSec: Long, readSec: Long): OkHttpClient =
        client.newBuilder()
            .connectTimeout(connectSec, TimeUnit.SECONDS)
            .readTimeout(readSec, TimeUnit.SECONDS)
            .build()

    fun getBytesStreaming(
        url: String,
        headers: Map<String, String> = emptyMap(),
        connectTimeoutSec: Long = 8,
        readTimeoutSec: Long = 9,
        userAgent: String = CHROME_UA,
        rangeHeader: String? = null,
        shouldCancel: () -> Boolean = { false },
        activeCalls: MutableSet<Call>? = null,
        onBytesRead: (Long) -> Unit = {}
    ): ByteArray {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Connection", "keep-alive")
            .header("Accept-Encoding", "identity")
        if (!rangeHeader.isNullOrBlank()) {
            reqBuilder.header("Range", rangeHeader)
        }
        headers.forEach { (k, v) -> if (v.isNotBlank()) reqBuilder.header(k, v) }
        val call = clientWithTimeout(connectTimeoutSec, readTimeoutSec).newCall(reqBuilder.build())
        activeCalls?.add(call)
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    val retryAfter = resp.header("Retry-After")?.trim()?.takeIf { it.isNotEmpty() }
                    val suffix = if (resp.code == 429 && retryAfter != null) " (Retry-After: $retryAfter)" else ""
                    throw IOException("HTTP ${resp.code}$suffix for $url")
                }
                val expectedLen = resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L }
                val stream = resp.body?.byteStream() ?: return ByteArray(0)
                val initCap = expectedLen?.coerceIn(4096L, 4L * 1024L * 1024L)?.toInt() ?: 32768
                val out = ByteArrayOutputStream(initCap)
                val buf = ByteArray(32 * 1024)
                var totalRead = 0L
                while (true) {
                    if (shouldCancel()) {
                        call.cancel()
                        throw IOException("Download cancelled")
                    }
                    val n = stream.read(buf)
                    if (n < 0) break
                    if (n > 0) {
                        totalRead += n.toLong()
                        if (totalRead > 64L * 1024L * 1024L) {
                            call.cancel()
                            throw IOException("Response exceeds 64 MiB cap")
                        }
                        out.write(buf, 0, n)
                        onBytesRead(n.toLong())
                    }
                }
                val bytes = out.toByteArray()
                if (expectedLen != null && bytes.size.toLong() != expectedLen) {
                    throw IOException("Truncated response (${bytes.size}/$expectedLen bytes) for $url")
                }
                val preview = String(bytes, 0, minOf(bytes.size, 4096), Charsets.UTF_8).lowercase()
                if (preview.contains("<title>just a moment")) {
                    throw IOException("Cloudflare challenge detected for $url")
                }
                return bytes
            }
        } finally {
            activeCalls?.remove(call)
        }
    }

    fun getBytes(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutSec: Long = 15,
        userAgent: String = CHROME_UA,
        rangeHeader: String? = null
    ): ByteArray {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", sanitizeUserAgent(userAgent))
        if (!rangeHeader.isNullOrBlank()) {
            reqBuilder.header("Range", rangeHeader)
        }
        headers.forEach { (k, v) -> if (v.isNotBlank()) reqBuilder.header(k, v) }
        clientWithTimeout(minOf(timeoutSec, 12L), timeoutSec).newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("HTTP ${resp.code} for $url")
            }
            val expectedLen = resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L }
            val hasEncoding = !resp.header("Content-Encoding").isNullOrBlank()
            val bytes = resp.body?.bytes() ?: ByteArray(0)
            if (bytes.size > 64 * 1024 * 1024) {
                throw IOException("Response exceeds 64 MiB cap")
            }
            if (expectedLen != null && !hasEncoding && bytes.size.toLong() != expectedLen) {
                throw IOException("Truncated response (${bytes.size}/$expectedLen bytes) for $url")
            }
            val preview = String(bytes, 0, minOf(bytes.size, 4096), Charsets.UTF_8).lowercase()
            if (preview.contains("<title>just a moment")) {
                throw IOException("Cloudflare challenge detected for $url")
            }
            return bytes
        }
    }

    fun getText(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutSec: Long = 12,
        userAgent: String = CHROME_UA
    ): String = String(getBytes(url, headers, timeoutSec, userAgent), Charsets.UTF_8)

    fun getTextWithFinalUrl(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutSec: Long = 15,
        userAgent: String = CHROME_UA
    ): Pair<String, String> {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", sanitizeUserAgent(userAgent))
        headers.forEach { (k, v) -> if (v.isNotBlank()) reqBuilder.header(k, v) }
        clientWithTimeout(minOf(timeoutSec, 12L), timeoutSec).newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("HTTP ${resp.code} for $url")
            }
            val expectedLen = resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L }
            val hasEncoding = !resp.header("Content-Encoding").isNullOrBlank()
            val bytes = resp.body?.bytes() ?: ByteArray(0)
            if (bytes.size > 64 * 1024 * 1024) {
                throw IOException("Response exceeds 64 MiB cap")
            }
            if (expectedLen != null && !hasEncoding && bytes.size.toLong() != expectedLen) {
                throw IOException("Truncated response (${bytes.size}/$expectedLen bytes) for $url")
            }
            val preview = String(bytes, 0, minOf(bytes.size, 4096), Charsets.UTF_8).lowercase()
            if (preview.contains("<title>just a moment")) {
                throw IOException("Cloudflare challenge detected for $url")
            }
            return resp.request.url.toString() to String(bytes, Charsets.UTF_8)
        }
    }

    fun postJson(
        url: String,
        jsonBody: String,
        headers: Map<String, String> = emptyMap(),
        timeoutSec: Long = 12,
        userAgent: String = CHROME_UA
    ): Pair<Int, String> {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .header("Content-Type", "application/json; charset=utf-8")
            .post(jsonBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
        headers.forEach { (k, v) -> if (v.isNotBlank()) reqBuilder.header(k, v) }
        clientWithTimeout(minOf(timeoutSec, 8L), timeoutSec).newCall(reqBuilder.build()).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            return resp.code to body
        }
    }

    fun postForm(
        url: String,
        formBody: String,
        headers: Map<String, String> = emptyMap(),
        timeoutSec: Long = 12,
        userAgent: String = CHROME_UA
    ): Pair<Int, String> {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
            .post(formBody.toRequestBody("application/x-www-form-urlencoded; charset=utf-8".toMediaType()))
        headers.forEach { (k, v) -> if (v.isNotBlank()) reqBuilder.header(k, v) }
        clientWithTimeout(minOf(timeoutSec, 8L), timeoutSec).newCall(reqBuilder.build()).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            return resp.code to body
        }
    }

    fun headContentLength(url: String, headers: Map<String, String> = emptyMap(), timeoutSec: Long = 5): Long {
        val c = clientWithTimeout(timeoutSec, timeoutSec)
        try {
            val headReq = Request.Builder().url(url).head().header("User-Agent", CHROME_UA).apply {
                headers.forEach { (k, v) -> if (v.isNotBlank()) header(k, v) }
            }.build()
            c.newCall(headReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val cl = resp.header("Content-Length")?.toLongOrNull() ?: 0L
                    if (cl > 0L) return cl
                }
            }
        } catch (_: Exception) {
        }
        try {
            val rangeReq = Request.Builder().url(url).get()
                .header("User-Agent", CHROME_UA)
                .header("Range", "bytes=0-0")
                .apply {
                    headers.forEach { (k, v) -> if (v.isNotBlank()) header(k, v) }
                }.build()
            c.newCall(rangeReq).execute().use { resp ->
                val cr = resp.header("Content-Range") ?: ""
                val total = cr.substringAfter('/', "").trim().toLongOrNull() ?: 0L
                if (total > 0L) return total
                val cl = resp.header("Content-Length")?.toLongOrNull() ?: 0L
                if (resp.code == 200 && cl > 0L) return cl
            }
        } catch (_: Exception) {
        }
        return 0L
    }
}
