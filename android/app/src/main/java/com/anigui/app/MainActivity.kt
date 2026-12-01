package com.anigui.app

import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import com.anigui.app.state.AppViewModel
import com.anigui.app.ui.AniGuiRoot

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    private var pendingAvatarProfileId: String? = null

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AniGuiRoot(
                vm = vm,
                onPickAvatarPhoto = { profileId ->
                    pendingAvatarProfileId = profileId
                    photoPicker.launch("image/*")
                },
                onPickSubtitleFile = {
                    subtitlePicker.launch(arrayOf("*/*"))
                }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        vm.resumePendingApkInstall()
        vm.syncNow(silent = true)
    }
}
