package com.anigui.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.anigui.app.data.AppNotificationHelper
import com.anigui.app.data.DownloadForegroundService
import com.anigui.app.data.NavTab
import com.anigui.app.state.AppViewModel
import com.anigui.app.ui.AniGuiRoot
import java.io.File

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    private var pendingAvatarProfileId: String? = null
    private var promptedNotificationsThisSession = false

    private val photoPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val target = pendingAvatarProfileId ?: return@registerForActivityResult
        if (uri != null) vm.updateAvatarFromUri(target, uri)
    }

    private val subtitlePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            var displayName = "subtitle.srt"
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) displayName = c.getString(idx) ?: displayName
                }
            }
            vm.translateLocalSubtitleUri(uri, displayName)
        }
    }

    private val legacyStoragePermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        vm.onStoragePermissionCompleted()
    }

    private val notificationPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private fun requestNotificationPermissionIfNeeded() {
        if (promptedNotificationsThisSession) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                promptedNotificationsThisSession = true
                runCatching {
                    notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }

    private fun handleDeepLinkIntent(intent: Intent?) {
        if (intent?.getStringExtra(DownloadForegroundService.EXTRA_OPEN_TAB) == "downloads") {
            vm.navigate(NavTab.Downloads)
        }
        when (intent?.getStringExtra(AppNotificationHelper.EXTRA_NOTIF_ACTION)) {
            AppNotificationHelper.ACTION_OPEN_LATEST_EPISODE -> {
                val alId = intent.getStringExtra(AppNotificationHelper.EXTRA_ANILIST_ID).orEmpty()
                val epNo = intent.getStringExtra(AppNotificationHelper.EXTRA_EPISODE_NO).orEmpty()
                val title = intent.getStringExtra(AppNotificationHelper.EXTRA_ANIME_TITLE).orEmpty()
                if (alId.isNotBlank()) {
                    vm.handleEpisodeNotificationTap(alId, epNo, title)
                }
            }
            AppNotificationHelper.ACTION_OPEN_APP_UPDATE -> {
                vm.handleAppUpdateNotificationTap()
            }
            AppNotificationHelper.ACTION_OPEN_FRIENDS_REQUESTS,
            AppNotificationHelper.ACTION_OPEN_FRIENDS_INBOX -> {
                vm.handleSocialNotificationTap(
                    action = intent.getStringExtra(AppNotificationHelper.EXTRA_NOTIF_ACTION).orEmpty()
                )
            }
            AppNotificationHelper.ACTION_OPEN_RECOMMENDATION -> {
                vm.handleSocialNotificationTap(
                    action = AppNotificationHelper.ACTION_OPEN_RECOMMENDATION,
                    mediaId = intent.getStringExtra(AppNotificationHelper.EXTRA_MEDIA_ID).orEmpty(),
                    mediaType = intent.getStringExtra(AppNotificationHelper.EXTRA_MEDIA_TYPE).orEmpty(),
                    title = intent.getStringExtra(AppNotificationHelper.EXTRA_MEDIA_TITLE).orEmpty(),
                    posterUrl = intent.getStringExtra(AppNotificationHelper.EXTRA_MEDIA_POSTER),
                    recId = intent.getLongExtra(AppNotificationHelper.EXTRA_RECOMMENDATION_ID, 0L)
                )
            }
        }
    }

    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            val resolved = resolveTreeUriToFilePath(uri)
            if (!resolved.isNullOrBlank()) {
                vm.setCustomDownloadDir(resolved)
                if (!vm.store.hasStorageAccessFor(File(resolved))) {
                    requestStorageAccess()
                } else {
                    vm.onStoragePermissionCompleted()
                }
            } else {
                vm.showToastError("Unsupported folder URI — enter a path manually.")
            }
        }
    }

    private fun resolveTreeUriToFilePath(uri: Uri): String? {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return null
        val split = docId.split(":", limit = 2)
        val volume = split.getOrNull(0).orEmpty()
        val rel = split.getOrNull(1).orEmpty().trimStart('/')
        return if (volume.equals("primary", ignoreCase = true)) {
            val base = Environment.getExternalStorageDirectory().absolutePath
            if (rel.isEmpty()) base else "$base/$rel"
        } else if (volume.isNotBlank()) {
            val base = "/storage/$volume"
            if (rel.isEmpty()) base else "$base/$rel"
        } else null
    }

    private fun requestStorageAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (!Environment.isExternalStorageManager()) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                runCatching { startActivity(intent) }.onFailure {
                    runCatching { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                }
            } else if (!vm.store.hasStorageAccessFor()) {
                runCatching { folderPicker.launch(null) }
            } else {
                vm.onStoragePermissionCompleted()
            }
        } else {
            runCatching {
                legacyStoragePermLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        vm.refreshStorageState()
        handleDeepLinkIntent(intent)
        setContent {
            AniGuiRoot(
                vm = vm,
                onPickAvatarPhoto = { profileId ->
                    pendingAvatarProfileId = profileId
                    runCatching { photoPicker.launch("image/*") }
                },
                onPickSubtitleFile = {
                    runCatching { subtitlePicker.launch(arrayOf("*/*")) }
                },
                onPickDownloadFolder = {
                    if (!vm.store.hasStorageAccessFor()) {
                        requestStorageAccess()
                    } else {
                        runCatching { folderPicker.launch(null) }
                    }
                },
                onRequestStorageAccess = {
                    requestStorageAccess()
                },
                onRequestNotificationPermission = {
                    requestNotificationPermissionIfNeeded()
                }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLinkIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        vm.onStoragePermissionCompleted()
        vm.resumePendingApkInstall()
        vm.onAppResumed()
    }

    override fun onStop() {
        super.onStop()
        vm.onAppBackgrounded()
    }
}
