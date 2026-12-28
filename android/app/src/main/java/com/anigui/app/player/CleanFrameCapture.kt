package com.anigui.app.player

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import androidx.core.content.FileProvider
import androidx.media3.ui.PlayerView
import com.anigui.app.data.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import java.util.Locale
import kotlin.coroutines.resume

data class CleanCaptureResult(
    val uri: Uri,
    val displayName: String
)

private fun sanitizeFileToken(raw: String): String =
    raw.replace(Regex("""[^\p{L}\p{N}_-]+"""), "_")
        .trim('_')
        .take(48)
        .ifBlank { "EMA" }

private fun resolveSubtitleColorInt(key: String): Int = when (key.lowercase(Locale.US)) {
    "yellow" -> Color.parseColor("#FFE066")
    "cyan" -> Color.parseColor("#67E8F9")
    "green" -> Color.parseColor("#86EFAC")
    else -> Color.WHITE
}

private suspend fun captureRawVideoBitmap(
    playerView: PlayerView?,
    localFilePath: String?,
    currentPosMs: Long
): Bitmap? {
    val surfaceView = playerView?.videoSurfaceView
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
        surfaceView is SurfaceView &&
        surfaceView.holder.surface.isValid &&
        surfaceView.width > 0 &&
        surfaceView.height > 0
    ) {
        val targetW = surfaceView.width.coerceAtMost(1920).coerceAtLeast(64)
        val targetH = ((targetW.toFloat() / surfaceView.width.coerceAtLeast(1)) * surfaceView.height)
            .toInt()
            .coerceIn(64, 1080)
        val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val copyResult = suspendCancellableCoroutine { cont ->
            val ok = runCatching {
                PixelCopy.request(
                    surfaceView,
                    bmp,
                    { res ->
                        if (cont.isActive) cont.resume(res)
                    },
                    Handler(Looper.getMainLooper())
                )
            }.isSuccess
            if (!ok && cont.isActive) {
                cont.resume(PixelCopy.ERROR_UNKNOWN)
            }
        }
        if (copyResult == PixelCopy.SUCCESS) {
            return bmp
        }
        bmp.recycle()
    }

    if (surfaceView is TextureView && surfaceView.isAvailable && surfaceView.width > 0 && surfaceView.height > 0) {
        val tvBmp = runCatching { surfaceView.bitmap }.getOrNull()
        if (tvBmp != null) return tvBmp
    }

    if (!localFilePath.isNullOrBlank() && File(localFilePath).isFile) {
        return withContext(Dispatchers.IO) {
            val mmr = MediaMetadataRetriever()
            val frame = runCatching {
                mmr.setDataSource(localFilePath)
                mmr.getFrameAtTime(currentPosMs.coerceAtLeast(0L) * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }.getOrNull()
            runCatching { mmr.release() }
            frame
        }
    }
    return null
}

private fun compositeSubtitleOntoBitmap(
    context: Context,
    source: Bitmap,
    subtitleText: String,
    settings: AppSettings
): Bitmap {
    val clean = subtitleText.trim()
    if (clean.isEmpty()) return source

    val mutable = if (source.isMutable && source.config == Bitmap.Config.ARGB_8888) {
        source
    } else {
        source.copy(Bitmap.Config.ARGB_8888, true).also {
            if (it !== source) source.recycle()
        }
    }

    val canvas = Canvas(mutable)
    val w = mutable.width.toFloat()
    val h = mutable.height.toFloat()
    val scale = (h / 720f).coerceIn(0.65f, 2.2f)
    val fontSizePx = (settings.subFontSizeSp.coerceIn(14f, 36f) * 1.45f * scale)
    val typeface = runCatching {
        val asset = if (settings.subBold) "fonts/NotoNaskhArabic-Bold.ttf" else "fonts/NotoNaskhArabic-Regular.ttf"
        Typeface.createFromAsset(context.assets, asset)
    }.getOrDefault(if (settings.subBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT)

    val rtlText = clean.lines().joinToString("\n") { line ->
        val trimmed = line.trimStart()
        if (trimmed.isNotEmpty() && !trimmed.startsWith("\u200F") && trimmed.any { it in '\u0600'..'\u06FF' }) {
            "\u200F$line"
        } else {
            line
        }
    }

    val fillPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = resolveSubtitleColorInt(settings.subTextColor)
        textSize = fontSizePx
        this.typeface = typeface
        style = Paint.Style.FILL
    }
    val strokePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        textSize = fontSizePx
        this.typeface = typeface
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeWidth = (fontSizePx * 0.16f).coerceIn(3f, 10f)
    }

    val maxTextWidth = (w * 0.88f).toInt().coerceAtLeast(100)
    @Suppress("DEPRECATION")
    val layout = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        StaticLayout.Builder.obtain(rtlText, 0, rtlText.length, fillPaint, maxTextWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(false)
            .setLineSpacing(0f, 1.18f)
            .build()
    } else {
        StaticLayout(rtlText, fillPaint, maxTextWidth, Layout.Alignment.ALIGN_CENTER, 1.18f, 0f, false)
    }

    var actualMaxLineW = 0f
    for (i in 0 until layout.lineCount) {
        actualMaxLineW = maxOf(actualMaxLineW, layout.getLineWidth(i))
    }

    val padX = 18f * scale
    val padY = 10f * scale
    val bottomMargin = (settings.subBottomMarginDp.coerceIn(8f, 96f) * 1.65f * scale)
    val textTop = (h - bottomMargin - layout.height).coerceAtLeast(16f)
    val textLeft = (w - maxTextWidth) / 2f

    if (settings.subBackgroundEnabled) {
        val bgAlpha = (settings.subBackgroundAlpha.coerceIn(0.15f, 0.95f) * 255f).toInt()
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(bgAlpha, 0, 0, 0)
            style = Paint.Style.FILL
        }
        val boxLeft = (w - actualMaxLineW) / 2f - padX
        val boxRight = (w + actualMaxLineW) / 2f + padX
        val rect = RectF(boxLeft, textTop - padY, boxRight, textTop + layout.height + padY)
        canvas.drawRoundRect(rect, 10f * scale, 10f * scale, bgPaint)
    }

    canvas.save()
    canvas.translate(textLeft, textTop)
    if (settings.subOutlineEnabled) {
        @Suppress("DEPRECATION")
        val strokeLayout = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            StaticLayout.Builder.obtain(rtlText, 0, rtlText.length, strokePaint, maxTextWidth)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setIncludePad(false)
                .setLineSpacing(0f, 1.18f)
                .build()
        } else {
            StaticLayout(rtlText, strokePaint, maxTextWidth, Layout.Alignment.ALIGN_CENTER, 1.18f, 0f, false)
        }
        strokeLayout.draw(canvas)
    }
    layout.draw(canvas)
    canvas.restore()

    return mutable
}

suspend fun saveBitmapToPicturesEma(
    context: Context,
    bitmap: Bitmap,
    displayName: String
): CleanCaptureResult? = withContext(Dispatchers.IO) {
    val safeName = if (displayName.endsWith(".png", ignoreCase = true)) displayName else "$displayName.png"
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, safeName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/E-MA")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = runCatching {
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        }.getOrNull() ?: return@withContext null

        val wrote = runCatching {
            resolver.openOutputStream(uri)?.use { out: OutputStream ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            } ?: false
        }.getOrDefault(false)

        if (!wrote) {
            runCatching { resolver.delete(uri, null, null) }
            return@withContext null
        }

        val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
        runCatching { resolver.update(uri, done, null, null) }
        CleanCaptureResult(uri = uri, displayName = safeName)
    } else {
        @Suppress("DEPRECATION")
        val picturesDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            "E-MA"
        ).apply { mkdirs() }
        val target = File(picturesDir, safeName)
        val ok = runCatching {
            target.outputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }.getOrDefault(false)
        if (!ok) return@withContext null
        runCatching {
            MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf("image/png"), null)
        }
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target)
        }.getOrElse { Uri.fromFile(target) }
        CleanCaptureResult(uri = uri, displayName = safeName)
    }
}

suspend fun captureAndSaveCleanFrame(
    context: Context,
    playerView: PlayerView?,
    localFilePath: String?,
    currentPosMs: Long,
    activeSubtitleText: String,
    settings: AppSettings,
    title: String,
    episode: String
): CleanCaptureResult? {
    val raw = captureRawVideoBitmap(playerView, localFilePath, currentPosMs) ?: return null
    val composed = withContext(Dispatchers.Default) {
        compositeSubtitleOntoBitmap(context, raw, activeSubtitleText, settings)
    }
    return try {
        val ts = System.currentTimeMillis()
        val fileName = "EMA_${sanitizeFileToken(title)}_Ep${sanitizeFileToken(episode)}_$ts.png"
        saveBitmapToPicturesEma(context, composed, fileName)
    } finally {
        if (!composed.isRecycled) composed.recycle()
    }
}

fun shareImageUri(context: Context, uri: Uri, title: String) {
    runCatching {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, title).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}
