package com.anigui.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

data class AppUpdateInfo(
    val version: String,
    val tagName: String,
    val notes: String,
    val assetName: String,
    val downloadUrl: String,
    val assetSize: Long
)

object AppUpdater {
    const val GITHUB_LATEST_RELEASE_URL =
        "https://api.github.com/repos/keera249/anigui/releases/latest"

    fun parseSemver(raw: String): Triple<Int, Int, Int>? {
        val clean = raw.trim().trimStart('v', 'V').substringBefore('-')
        val parts = clean.split('.')
        val major = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
        val patch = parts.getOrNull(2)?.toIntOrNull() ?: 0
        return Triple(major, minor, patch)
    }

    fun isNewerVersion(remote: String, current: String): Boolean {
        val r = parseSemver(remote) ?: return false
        val c = parseSemver(current) ?: return false
        if (r.first != c.first) return r.first > c.first
        if (r.second != c.second) return r.second > c.second
        return r.third > c.third
    }

    fun checkForUpdate(currentVersion: String): AppUpdateInfo? {
        val body = HttpClient.getText(
            url = GITHUB_LATEST_RELEASE_URL,
            headers = mapOf("Accept" to "application/vnd.github+json"),
            timeoutSec = 10,
            userAgent = "ani-gui-android-updater/$currentVersion"
        )
        val json = JSONObject(body)
        val tagName = json.optString("tag_name", "").trim()
        if (tagName.isBlank() || !isNewerVersion(tagName, currentVersion)) {
            return null
        }
        val assets = json.optJSONArray("assets") ?: JSONArray()
        var chosenName = ""
        var chosenUrl = ""
        var chosenSize = 0L
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val name = a.optString("name", "")
            val dlUrl = a.optString("browser_download_url", "")
            if (name.endsWith(".apk", ignoreCase = true) && dlUrl.isNotBlank()) {
                chosenName = name
                chosenUrl = dlUrl
                chosenSize = a.optLong("size", 0L)
                break
            }
        }
        if (chosenUrl.isBlank()) return null

        val notes = json.optString("body", "")
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .take(3)
            .joinToString(" · ")

        return AppUpdateInfo(
            version = tagName.trimStart('v', 'V'),
            tagName = tagName,
            notes = notes,
            assetName = chosenName,
            downloadUrl = chosenUrl,
            assetSize = chosenSize
        )
    }

    fun downloadApk(
        context: Context,
        info: AppUpdateInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): File {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val tmpFile = File(dir, "ani-gui-update.apk.part")
        val finalFile = File(dir, "ani-gui-update.apk")

        val req = Request.Builder()
            .url(info.downloadUrl)
            .header("User-Agent", "ani-gui-android-updater")
            .build()

        HttpClient.client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("Download failed (HTTP ${resp.code})")
            }
            val body = resp.body ?: throw IOException("Empty download response")
            val total = body.contentLength().let { if (it > 0L) it else info.assetSize }
            var downloaded = 0L
            onProgress(0L, total)

            body.byteStream().use { input ->
                FileOutputStream(tmpFile).use { output ->
                    val buf = ByteArray(64 * 1024)
                    var lastReportAt = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        downloaded += n
                        val now = System.currentTimeMillis()
                        if (now - lastReportAt >= 120L || (total > 0L && downloaded >= total)) {
                            lastReportAt = now
                            onProgress(downloaded, total)
                        }
                    }
                    output.flush()
                }
            }
            if (downloaded < 10_000L) {
                tmpFile.delete()
                throw IOException("Downloaded APK is incomplete")
            }
        }

        if (finalFile.exists()) finalFile.delete()
        if (!tmpFile.renameTo(finalFile)) {
            tmpFile.copyTo(finalFile, overwrite = true)
            tmpFile.delete()
        }
        return finalFile
    }

    /**
     * Launches Android's native PackageInstaller for the downloaded APK.
     * Returns true if the installer was launched, or false if the user was redirected
     * to grant "Install unknown apps" permission first.
     */
    fun installApk(context: Context, apkFile: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(permIntent)
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return true
    }
}
