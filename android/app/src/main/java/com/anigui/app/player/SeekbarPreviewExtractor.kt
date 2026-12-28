package com.anigui.app.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.LruCache
import com.anigui.app.data.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.Closeable
import java.io.File
import java.net.URI

data class VttThumbCue(
    val startMs: Long,
    val endMs: Long,
    val imageUrl: String,
    val cropRect: Rect?
)

class SeekbarPreviewExtractor(
    private val mediaUrlOrPath: String?,
    private val isOffline: Boolean,
    private val headers: Map<String, String> = emptyMap(),
    private val storyboardVttUrl: String? = null
) : Closeable {
    private val isLocalFile = isOffline || (!mediaUrlOrPath.isNullOrBlank() &&
        !mediaUrlOrPath.startsWith("http://", ignoreCase = true) &&
        !mediaUrlOrPath.startsWith("https://", ignoreCase = true))

    private val isHlsRemote = !isLocalFile && (
        mediaUrlOrPath?.contains(".m3u8", ignoreCase = true) == true ||
            mediaUrlOrPath?.contains("vixsrc", ignoreCase = true) == true ||
            mediaUrlOrPath?.contains("vidsrc", ignoreCase = true) == true
        )

    private val mutex = Mutex()
    private val frameCache = object : LruCache<Int, Bitmap>(36) {}
    private val spriteCache = object : LruCache<String, Bitmap>(6) {}
    private var retriever: MediaMetadataRetriever? = null
    private var remoteFailed = false
    private var vttLoaded = false
    private var vttCues: List<VttThumbCue> = emptyList()
    @Volatile
    private var closed = false

    val bucketSizeMs: Long = if (isLocalFile) 5_000L else 10_000L
    val debounceMs: Long = if (isLocalFile) 210L else 320L

    suspend fun getPreviewFrame(targetMs: Long): Bitmap? {
        if (closed || mediaUrlOrPath.isNullOrBlank()) return null
        val safeTargetMs = targetMs.coerceAtLeast(0L)
        val bucketKey = (safeTargetMs / bucketSizeMs).toInt()
        frameCache.get(bucketKey)?.takeIf { !it.isRecycled }?.let { return it }

        if (isHlsRemote && storyboardVttUrl.isNullOrBlank()) {
            return null
        }
        if (!isLocalFile && remoteFailed && storyboardVttUrl.isNullOrBlank()) {
            return null
        }

        delay(debounceMs)
        if (closed) return null

        frameCache.get(bucketKey)?.takeIf { !it.isRecycled }?.let { return it }

        return withContext(Dispatchers.IO) {
            mutex.withLock {
                if (closed) return@withLock null
                frameCache.get(bucketKey)?.takeIf { !it.isRecycled }?.let { return@withLock it }

                if (!storyboardVttUrl.isNullOrBlank()) {
                    val vttBmp = fetchFromStoryboard(safeTargetMs)
                    if (vttBmp != null) {
                        frameCache.put(bucketKey, vttBmp)
                        return@withLock vttBmp
                    }
                }

                if (isHlsRemote || (!isLocalFile && remoteFailed)) {
                    return@withLock null
                }

                val extracted = extractViaRetriever(safeTargetMs)
                if (extracted != null) {
                    frameCache.put(bucketKey, extracted)
                } else if (!isLocalFile) {
                    remoteFailed = true
                }
                extracted
            }
        }
    }

    private fun fetchFromStoryboard(targetMs: Long): Bitmap? {
        val vttUrl = storyboardVttUrl ?: return null
        if (!vttLoaded) {
            vttLoaded = true
            vttCues = runCatching {
                val req = Request.Builder().url(vttUrl).apply {
                    headers.forEach { (k, v) -> header(k, v) }
                }.build()
                HttpClient.client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use emptyList()
                    val body = resp.body?.string().orEmpty()
                    parseWebVttThumbnails(body, vttUrl)
                }
            }.getOrDefault(emptyList())
        }
        val cue = vttCues.firstOrNull { targetMs in it.startMs..it.endMs } ?: return null
        val sprite = spriteCache.get(cue.imageUrl)?.takeIf { !it.isRecycled } ?: runCatching {
            val req = Request.Builder().url(cue.imageUrl).apply {
                headers.forEach { (k, v) -> header(k, v) }
            }.build()
            HttpClient.client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val bytes = resp.body?.bytes() ?: return@use null
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
        }.getOrNull()?.also { spriteCache.put(cue.imageUrl, it) } ?: return null

        val rect = cue.cropRect ?: return sprite
        val left = rect.left.coerceIn(0, (sprite.width - 1).coerceAtLeast(0))
        val top = rect.top.coerceIn(0, (sprite.height - 1).coerceAtLeast(0))
        val w = rect.width().coerceAtLeast(1).coerceAtMost(sprite.width - left)
        val h = rect.height().coerceAtLeast(1).coerceAtMost(sprite.height - top)
        return runCatching { Bitmap.createBitmap(sprite, left, top, w, h) }.getOrNull()
    }

    private fun ensureRetriever(): MediaMetadataRetriever? {
        retriever?.let { return it }
        val src = mediaUrlOrPath ?: return null
        return runCatching {
            val mmr = MediaMetadataRetriever()
            if (isLocalFile) {
                if (!File(src).isFile) return null
                mmr.setDataSource(src)
            } else {
                mmr.setDataSource(src, HashMap(headers))
            }
            retriever = mmr
            mmr
        }.getOrNull()
    }

    private fun extractViaRetriever(targetMs: Long): Bitmap? {
        val mmr = ensureRetriever() ?: return null
        val timeUs = targetMs * 1000L
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                mmr.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 240, 135)
            } else {
                val raw = mmr.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return@runCatching null
                val scaled = Bitmap.createScaledBitmap(raw, 240, 135, true)
                if (scaled !== raw) raw.recycle()
                scaled
            }
        }.getOrNull()
    }

    override fun close() {
        closed = true
        runCatching { retriever?.release() }
        retriever = null
        frameCache.evictAll()
        spriteCache.evictAll()
    }

    companion object {
        private val TIME_RE = Regex("""(\d+):(\d{2}):(\d{2})[.,](\d{3})|(\d{2}):(\d{2})[.,](\d{3})""")
        private val XYWH_RE = Regex("""#xywh=(\d+),(\d+),(\d+),(\d+)""")

        private fun parseTimeMs(token: String): Long? {
            val m = TIME_RE.find(token.trim()) ?: return null
            return if (m.groupValues[1].isNotEmpty()) {
                val h = m.groupValues[1].toLong()
                val min = m.groupValues[2].toLong()
                val sec = m.groupValues[3].toLong()
                val ms = m.groupValues[4].toLong()
                ((h * 3600L) + (min * 60L) + sec) * 1000L + ms
            } else {
                val min = m.groupValues[5].toLong()
                val sec = m.groupValues[6].toLong()
                val ms = m.groupValues[7].toLong()
                ((min * 60L) + sec) * 1000L + ms
            }
        }

        internal fun parseWebVttThumbnails(vtt: String, baseUrl: String): List<VttThumbCue> {
            val lines = vtt.lines()
            val out = mutableListOf<VttThumbCue>()
            var i = 0
            while (i < lines.size) {
                val line = lines[i].trim()
                if (line.contains("-->")) {
                    val parts = line.split("-->", limit = 2)
                    val startMs = parseTimeMs(parts[0])
                    val endMs = parseTimeMs(parts.getOrNull(1).orEmpty().substringBefore(" "))
                    val urlLine = lines.getOrNull(i + 1)?.trim().orEmpty()
                    if (startMs != null && endMs != null && urlLine.isNotEmpty() && !urlLine.startsWith("NOTE")) {
                        val xywh = XYWH_RE.find(urlLine)
                        val crop = xywh?.let {
                            val x = it.groupValues[1].toInt()
                            val y = it.groupValues[2].toInt()
                            val w = it.groupValues[3].toInt()
                            val h = it.groupValues[4].toInt()
                            Rect(x, y, x + w, y + h)
                        }
                        val rawImg = urlLine.substringBefore("#xywh=")
                        val resolved = runCatching { URI(baseUrl).resolve(rawImg).toString() }.getOrDefault(rawImg)
                        out.add(VttThumbCue(startMs, endMs, resolved, crop))
                        i += 2
                        continue
                    }
                }
                i++
            }
            return out
        }
    }
}
