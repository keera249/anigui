package com.anigui.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anigui.app.BuildConfig
import com.anigui.app.data.ADMIN_USER_ID
import com.anigui.app.data.AppLanguage
import com.anigui.app.data.AppSettings
import com.anigui.app.data.BUILTIN_AVATARS
import com.anigui.app.data.DEFAULT_SYNC_SERVER_URL
import com.anigui.app.data.WatchMode
import com.anigui.app.state.UiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MyProfileCard(
    ui: UiState,
    onPickPhoto: (String) -> Unit,
    onSetAvatar: (String, String?) -> Unit,
    onSetLanguage: (AppLanguage) -> Unit,
    onChangeOwnPin: (String, String, String, () -> Unit) -> Unit,
    onSaveDownloadDir: (String) -> Unit,
    onBrowseDownloadFolder: () -> Unit,
    onResetDownloadFolder: () -> Unit,
    onGrantStorageAccess: () -> Unit,
    onCheckUpdates: () -> Unit,
    onLogout: () -> Unit
) {
    val s = LocalStrings.current
    val prof = ui.activeProfile ?: return
    var currentPin by remember(prof.id) { mutableStateOf("") }
    var newPin by remember(prof.id) { mutableStateOf("") }
    var confirmPin by remember(prof.id) { mutableStateOf("") }
    var pinLocalError by remember(prof.id) { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(AniColors.BgSurface, RoundedCornerShape(12.dp))
            .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(12.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(s.myProfile, color = AniColors.TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            AvatarCircle(avatar = prof.avatar, name = prof.name, isAdmin = prof.isAdmin, size = 76.dp)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(prof.name, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    if (prof.isAdmin) StatusPill(s.admin, AniColors.Accent)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onPickPhoto(prof.id) },
                        colors = ButtonDefaults.buttonColors(containerColor = AniColors.Accent),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Icon(Icons.Default.PhotoLibrary, null, modifier = Modifier.size(15.dp))
                        Text(" ${s.uploadPhoto}", fontSize = 11.5.sp)
                    }
                    OutlinedButton(
                        onClick = { onSetAvatar(prof.id, null) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text(s.resetInitials, color = AniColors.TextPrimary, fontSize = 11.5.sp)
                    }
                }
            }
        }

        // Language switcher
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(s.appLanguage, color = AniColors.TextSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
            LangChip("English", ui.settings.language == AppLanguage.English) { onSetLanguage(AppLanguage.English) }
            LangChip("العربية", ui.settings.language == AppLanguage.Arabic) { onSetLanguage(AppLanguage.Arabic) }
        }

        // Built-in 8 anime avatars picker
        Text(s.builtinAvatars, color = AniColors.TextSecondary, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (av in BUILTIN_AVATARS) {
                val key = "preset:${av.id}"
                val active = prof.avatar == key
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (active) AniColors.AccentSubtle else Color.Transparent)
                        .clickable { onSetAvatar(prof.id, key) }
                        .padding(4.dp)
                ) {
                    AvatarCircle(
                        avatar = key,
                        name = av.label,
                        isAdmin = false,
                        size = 50.dp,
                        borderColor = if (active) AniColors.Accent else AniColors.BorderSubtle
                    )
                    Text(av.label, color = AniColors.TextSecondary, fontSize = 10.sp)
                }
            }
        }

        // Change Own Password (4-Digit PIN)
        HorizontalDivider(color = AniColors.BorderSubtle)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.Lock, null, tint = AniColors.AccentHover, modifier = Modifier.size(17.dp))
            Text(s.changePasswordTitle, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
        OutlinedTextField(
            value = currentPin,
            onValueChange = { if (it.length <= 4 && it.all(Char::isDigit)) { currentPin = it; pinLocalError = null } },
            placeholder = { Text(s.currentPinHint, color = AniColors.TextMuted, fontSize = 12.sp) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            colors = aniTextFieldColors(),
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = newPin,
                onValueChange = { if (it.length <= 4 && it.all(Char::isDigit)) { newPin = it; pinLocalError = null } },
                placeholder = { Text(s.newPinHint, color = AniColors.TextMuted, fontSize = 12.sp) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                colors = aniTextFieldColors(),
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = confirmPin,
                onValueChange = { if (it.length <= 4 && it.all(Char::isDigit)) { confirmPin = it; pinLocalError = null } },
                placeholder = { Text(s.confirmPinHint, color = AniColors.TextMuted, fontSize = 12.sp) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                colors = aniTextFieldColors(),
                modifier = Modifier.weight(1f)
            )
        }
        if (!pinLocalError.isNullOrBlank()) {
            Text(pinLocalError!!, color = AniColors.ErrorText, fontSize = 12.sp)
        }
        Button(
            onClick = {
                if (newPin != confirmPin) {
                    pinLocalError = s.pinMismatchError
                } else {
                    pinLocalError = null
                    onChangeOwnPin(currentPin, newPin, confirmPin) {
                        currentPin = ""
                        newPin = ""
                        confirmPin = ""
                    }
                }
            },
            enabled = currentPin.length == 4 && newPin.length == 4 && confirmPin.length == 4 && !ui.isSyncing,
            colors = ButtonDefaults.buttonColors(containerColor = AniColors.Accent),
            modifier = Modifier.fillMaxWidth()
        ) { Text(s.updatePassword) }

        HorizontalDivider(color = AniColors.BorderSubtle)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = onCheckUpdates,
                enabled = !ui.updateChecking && !ui.updateDownloading,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Refresh, null, tint = AniColors.TextPrimary, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text(
                    if (ui.updateChecking) s.checkingUpdates else "${s.checkForUpdates} (v${BuildConfig.VERSION_NAME})",
                    color = AniColors.TextPrimary,
                    fontSize = 11.5.sp,
                    maxLines = 1
                )
            }
        }
        DownloadFolderCard(
            downloadsPath = ui.downloadsPath,
            hasStorageAccess = ui.hasStorageAccess,
            onSaveDownloadDir = onSaveDownloadDir,
            onBrowseDownloadFolder = onBrowseDownloadFolder,
            onResetDownloadFolder = onResetDownloadFolder,
            onGrantStorageAccess = onGrantStorageAccess
        )
        OutlinedButton(
            onClick = onLogout,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.AutoMirrored.Filled.Logout, null, tint = AniColors.ErrorText, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(s.logOut, color = AniColors.ErrorText, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UsersAdminScreen(
    ui: UiState,
    onPickPhoto: (String) -> Unit,
    onSetAvatar: (String, String?) -> Unit,
    onSetLanguage: (AppLanguage) -> Unit,
    onChangeOwnPin: (String, String, String, () -> Unit) -> Unit,
    onSaveDownloadDir: (String) -> Unit,
    onBrowseDownloadFolder: () -> Unit,
    onResetDownloadFolder: () -> Unit,
    onGrantStorageAccess: () -> Unit,
    onCheckUpdates: () -> Unit,
    onLogout: () -> Unit,
    onAddUser: (String, String, String?) -> Unit,
    onRenameUser: (String, String) -> Unit,
    onSetUserPin: (String, String) -> Unit,
    onDeleteUser: (String) -> Unit
) {
    val s = LocalStrings.current
    val isAdmin = ui.activeProfile?.isAdmin == true
    var newName by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var presetIdx by remember { mutableIntStateOf(0) }
    var filterText by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AniColors.BgCanvas)
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        MyProfileCard(
            ui = ui,
            onPickPhoto = onPickPhoto,
            onSetAvatar = onSetAvatar,
            onSetLanguage = onSetLanguage,
            onChangeOwnPin = onChangeOwnPin,
            onSaveDownloadDir = onSaveDownloadDir,
            onBrowseDownloadFolder = onBrowseDownloadFolder,
            onResetDownloadFolder = onResetDownloadFolder,
            onGrantStorageAccess = onGrantStorageAccess,
            onCheckUpdates = onCheckUpdates,
            onLogout = onLogout
        )

        if (!isAdmin) return

        // Add New User Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(AniColors.BgSurface, RoundedCornerShape(12.dp))
                .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(12.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(s.addNewUser, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val chosenPreset = "preset:${BUILTIN_AVATARS[presetIdx % BUILTIN_AVATARS.size].id}"
                AvatarCircle(
                    avatar = chosenPreset,
                    name = newName.ifBlank { "U" },
                    isAdmin = false,
                    size = 56.dp,
                    modifier = Modifier.clickable { presetIdx++ }
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        placeholder = { Text(s.userNameHint, color = AniColors.TextMuted) },
                        singleLine = true,
                        colors = aniTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newPin,
                        onValueChange = { if (it.length <= 4 && it.all(Char::isDigit)) newPin = it },
                        placeholder = { Text(s.pin4Digit, color = AniColors.TextMuted) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        colors = aniTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            Button(
                onClick = {
                    val chosenPreset = "preset:${BUILTIN_AVATARS[presetIdx % BUILTIN_AVATARS.size].id}"
                    onAddUser(newName, newPin, chosenPreset)
                    newName = ""
                    newPin = ""
                },
                colors = ButtonDefaults.buttonColors(containerColor = AniColors.Accent),
                modifier = Modifier.fillMaxWidth()
            ) { Text(s.addUser) }
        }

        // Users Directory
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(AniColors.BgSurface, RoundedCornerShape(12.dp))
                .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(12.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(s.usersDirectory, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                StatusPill("${ui.profiles.size}", AniColors.Accent)
            }
            OutlinedTextField(
                value = filterText,
                onValueChange = { filterText = it },
                placeholder = { Text(s.filterUsersHint, color = AniColors.TextMuted) },
                singleLine = true,
                colors = aniTextFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            val filtered = ui.profiles.filter {
                filterText.isBlank() || it.name.contains(filterText, ignoreCase = true) || it.id.contains(filterText, ignoreCase = true)
            }
            for (u in filtered) {
                var editName by remember(u.id, u.name) { mutableStateOf(u.name) }
                var editPin by remember(u.id) { mutableStateOf("") }
                var showPhotoPicker by remember(u.id) { mutableStateOf(false) }
                var confirmDel by remember(u.id) { mutableStateOf(false) }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(AniColors.BgElevated, RoundedCornerShape(10.dp))
                        .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(10.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AvatarCircle(
                            avatar = u.avatar,
                            name = u.name,
                            isAdmin = u.isAdmin,
                            size = 44.dp,
                            modifier = Modifier.clickable { showPhotoPicker = !showPhotoPicker }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(u.name, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (u.isAdmin) StatusPill(s.admin, AniColors.Accent)
                                if (u.usingDefaultPin) StatusPill("Default PIN", AniColors.BadgeWarn)
                            }
                        }
                        OutlinedButton(onClick = { showPhotoPicker = !showPhotoPicker }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Text(s.photo, color = AniColors.TextPrimary, fontSize = 11.5.sp)
                        }
                        if (u.id != ADMIN_USER_ID) {
                            if (confirmDel) {
                                Button(
                                    onClick = { confirmDel = false; onDeleteUser(u.id) },
                                    colors = ButtonDefaults.buttonColors(containerColor = AniColors.DestructiveFill),
                                    contentPadding = PaddingValues(horizontal = 8.dp)
                                ) { Text(s.confirmDelete, fontSize = 11.sp) }
                            } else {
                                IconButton(onClick = { confirmDel = true }) {
                                    Icon(Icons.Default.Delete, null, tint = AniColors.ErrorText)
                                }
                            }
                        }
                    }

                    if (showPhotoPicker) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { onPickPhoto(u.id) }, colors = ButtonDefaults.buttonColors(containerColor = AniColors.Accent)) {
                                Text(s.uploadPhoto, fontSize = 11.5.sp)
                            }
                            OutlinedButton(onClick = { onSetAvatar(u.id, null) }) {
                                Text(s.resetInitials, color = AniColors.TextPrimary, fontSize = 11.5.sp)
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (av in BUILTIN_AVATARS) {
                                val k = "preset:${av.id}"
                                AvatarCircle(
                                    avatar = k,
                                    name = av.label,
                                    isAdmin = false,
                                    size = 38.dp,
                                    borderColor = if (u.avatar == k) AniColors.Accent else AniColors.BorderSubtle,
                                    modifier = Modifier.clickable { onSetAvatar(u.id, k) }
                                )
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = editName,
                            onValueChange = { editName = it },
                            singleLine = true,
                            colors = aniTextFieldColors(),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(onClick = { onRenameUser(u.id, editName) }) {
                            Text(s.saveName, color = AniColors.TextPrimary, fontSize = 11.5.sp)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = editPin,
                            onValueChange = { if (it.length <= 4 && it.all(Char::isDigit)) editPin = it },
                            placeholder = { Text(s.newPinHint, color = AniColors.TextMuted, fontSize = 12.sp) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            colors = aniTextFieldColors(),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = {
                                onSetUserPin(u.id, editPin)
                                editPin = ""
                            },
                            enabled = editPin.length == 4
                        ) {
                            Text(s.setPin, color = AniColors.TextPrimary, fontSize = 11.5.sp)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    ui: UiState,
    onPickPhoto: (String) -> Unit,
    onSetAvatar: (String, String?) -> Unit,
    onChangeOwnPin: (String, String, String, () -> Unit) -> Unit,
    onCheckUpdates: () -> Unit,
    onLogout: () -> Unit,
    onSaveSettings: (AppSettings) -> Unit,
    onSaveDownloadDir: (String) -> Unit,
    onBrowseDownloadFolder: () -> Unit,
    onResetDownloadFolder: () -> Unit,
    onGrantStorageAccess: () -> Unit,
    onConnectSync: (String) -> Unit,
    onSyncNow: () -> Unit,
    onPushUsers: () -> Unit,
    onPickSubtitleToTranslate: () -> Unit
) {
    val s = LocalStrings.current
    val isAdmin = ui.activeProfile?.isAdmin == true
    var draft by remember(ui.settings) { mutableStateOf(ui.settings) }
    var syncInput by remember(ui.syncServerUrl) { mutableStateOf(ui.syncServerUrl) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AniColors.BgCanvas)
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (!isAdmin) {
            MyProfileCard(
                ui = ui,
                onPickPhoto = onPickPhoto,
                onSetAvatar = onSetAvatar,
                onSetLanguage = { onSaveSettings(ui.settings.copy(language = it)) },
                onChangeOwnPin = onChangeOwnPin,
                onSaveDownloadDir = onSaveDownloadDir,
                onBrowseDownloadFolder = onBrowseDownloadFolder,
                onResetDownloadFolder = onResetDownloadFolder,
                onGrantStorageAccess = onGrantStorageAccess,
                onCheckUpdates = onCheckUpdates,
                onLogout = onLogout
            )
            SubtitleSettingsCard(
                settings = ui.settings,
                onUpdateSettings = onSaveSettings
            )
            Spacer(Modifier.height(16.dp))
            return
        }

        // Playback & Scraper Settings
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(AniColors.BgSurface, RoundedCornerShape(12.dp))
                .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(12.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(s.playbackScraperSettings, color = AniColors.TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)

            // Language
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(s.appLanguage, color = AniColors.TextSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                LangChip("English", draft.language == AppLanguage.English) {
                    draft = draft.copy(language = AppLanguage.English)
                    onSaveSettings(draft)
                }
                LangChip("العربية", draft.language == AppLanguage.Arabic) {
                    draft = draft.copy(language = AppLanguage.Arabic)
                    onSaveSettings(draft)
                }
            }

            // Audio Mode
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(s.audioMode, color = AniColors.TextSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                LangChip("SUB (Arabic)", draft.mode == WatchMode.Sub) { draft = draft.copy(mode = WatchMode.Sub) }
                LangChip("DUB", draft.mode == WatchMode.Dub) { draft = draft.copy(mode = WatchMode.Dub) }
            }

            // Video Quality
            Text(s.videoQuality, color = AniColors.TextSecondary, fontSize = 13.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("best", "1080p", "720p", "480p", "360p", "worst").forEach { q ->
                    LangChip(q, draft.quality.equals(q, ignoreCase = true)) { draft = draft.copy(quality = q) }
                }
            }

            // Miruro Base URL
            Text(s.miruroBaseUrl, color = AniColors.TextSecondary, fontSize = 13.sp)
            OutlinedTextField(
                value = draft.miruroBase,
                onValueChange = { draft = draft.copy(miruroBase = it) },
                singleLine = true,
                colors = aniTextFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )

            // Checkboxes
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { draft = draft.copy(exactMatch = !draft.exactMatch) }) {
                Checkbox(checked = draft.exactMatch, onCheckedChange = { draft = draft.copy(exactMatch = it) })
                Text(s.exactTitleMatch, color = AniColors.TextPrimary, fontSize = 13.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { draft = draft.copy(skipIntro = !draft.skipIntro) }) {
                Checkbox(checked = draft.skipIntro, onCheckedChange = { draft = draft.copy(skipIntro = it) })
                Text(s.aniSkipOption, color = AniColors.TextPrimary, fontSize = 13.sp)
            }

            // Caption Timing
            Text(s.captionTiming, color = AniColors.TextSecondary, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LangChip(s.automaticRecommended, draft.autoSubSync) { draft = draft.copy(autoSubSync = true) }
                LangChip(s.manualDefaultOffset, !draft.autoSubSync) { draft = draft.copy(autoSubSync = false) }
            }
            if (!draft.autoSubSync) {
                var sliderVal by remember(draft.defaultSubDelaySecs) { mutableFloatStateOf(draft.defaultSubDelaySecs.toFloat()) }
                Text("%+.2fs".format(java.util.Locale.US, sliderVal), color = AniColors.BadgeWarn, fontWeight = FontWeight.Bold)
                Slider(
                    value = sliderVal,
                    onValueChange = {
                        sliderVal = it
                        draft = draft.copy(defaultSubDelaySecs = it.toDouble())
                    },
                    valueRange = -15f..15f,
                    colors = SliderDefaults.colors(thumbColor = AniColors.Accent, activeTrackColor = AniColors.Accent)
                )
            }

            Button(
                onClick = { onSaveSettings(draft) },
                colors = ButtonDefaults.buttonColors(containerColor = AniColors.Accent),
                modifier = Modifier.fillMaxWidth()
            ) { Text(s.saveSettings) }
        }

        // Subtitle Appearance Settings (no background by default, customizable)
        SubtitleSettingsCard(
            settings = ui.settings,
            onUpdateSettings = { updated ->
                draft = updated
                onSaveSettings(updated)
            }
        )

        // Cloud Sync Server Section (Admin Settings only)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(AniColors.BgSurface, RoundedCornerShape(12.dp))
                .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(12.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.CloudSync, null, tint = AniColors.BadgeArabic)
                Text(s.syncServer, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
            Text(s.cloudSyncDesc, color = AniColors.TextSecondary, fontSize = 12.sp, lineHeight = 17.sp)
            Text(s.syncServerUrl, color = AniColors.TextSecondary, fontSize = 12.5.sp)
            OutlinedTextField(
                value = syncInput,
                onValueChange = { syncInput = it },
                placeholder = { Text(DEFAULT_SYNC_SERVER_URL, color = AniColors.TextMuted) },
                singleLine = true,
                colors = aniTextFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { onConnectSync(syncInput) },
                    colors = ButtonDefaults.buttonColors(containerColor = AniColors.Accent),
                    modifier = Modifier.weight(1f)
                ) { Text(s.saveAndConnect, fontSize = 12.sp) }
                OutlinedButton(onClick = onSyncNow, modifier = Modifier.weight(1f)) {
                    Text(s.syncMyProfileNow, color = AniColors.TextPrimary, fontSize = 12.sp)
                }
            }
            OutlinedButton(onClick = onPushUsers, modifier = Modifier.fillMaxWidth()) {
                Text(s.pushUsersToServer, color = AniColors.TextPrimary, fontSize = 12.sp)
            }
            if (ui.lastSyncMessage.isNotBlank()) {
                Text(ui.lastSyncMessage, color = AniColors.BadgeArabic, fontSize = 12.sp)
            }
        }

        // Built-in Arabic Subtitle Engine Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(AniColors.BgSurface, RoundedCornerShape(12.dp))
                .border(1.dp, AniColors.BadgeArabic.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(s.arabicSubEngineTitle, color = AniColors.BadgeArabic, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(s.arabicSubEngineDesc, color = AniColors.TextSecondary, fontSize = 12.5.sp, lineHeight = 18.sp)
        }

        // Offline Local Subtitle Translator
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(AniColors.BgSurface, RoundedCornerShape(12.dp))
                .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(12.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Translate, null, tint = AniColors.AccentHover)
                Text(s.offlineSubTranslator, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            Button(
                onClick = onPickSubtitleToTranslate,
                enabled = !ui.translatorBusy,
                colors = ButtonDefaults.buttonColors(containerColor = AniColors.Accent),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (ui.translatorBusy) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Text(s.pickSubtitleFile)
            }
            if (!ui.translatorResultPath.isNullOrBlank()) {
                Text(ui.translatorResultPath, color = AniColors.BadgeArabic, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun ScheduleScreen(
    ui: UiState,
    onSearchSchedule: (String) -> Unit
) {
    val s = LocalStrings.current
    var query by remember(ui.scheduleQuery) { mutableStateOf(ui.scheduleQuery) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AniColors.BgCanvas)
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.Schedule, null, tint = AniColors.Accent)
            Text(s.releaseCountdown, color = AniColors.TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(s.scheduleHint, color = AniColors.TextMuted) },
                singleLine = true,
                colors = aniTextFieldColors(),
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = { onSearchSchedule(query) },
                colors = ButtonDefaults.buttonColors(containerColor = AniColors.Accent)
            ) { Text(s.checkCountdown) }
        }
        if (ui.scheduleLoading) {
            Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = AniColors.Accent)
            }
        }
        for (entry in ui.scheduleResults) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AniColors.BgSurface, RoundedCornerShape(10.dp))
                    .border(1.dp, AniColors.BorderSubtle, RoundedCornerShape(10.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(entry.title, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                if (entry.romaji.isNotBlank() && entry.romaji != entry.title) {
                    Text(entry.romaji, color = AniColors.TextSecondary, fontSize = 12.sp)
                }
                if (entry.status.isNotBlank()) StatusPill(entry.status, AniColors.Accent)
                if (entry.nextSubEp.isNotBlank() || entry.nextSubTime.isNotBlank()) {
                    Text("${s.nextSub}: ${s.episodeShort} ${entry.nextSubEp} · ${entry.nextSubTime}", color = AniColors.BadgeArabic, fontSize = 12.5.sp)
                }
                if (entry.nextDubEp.isNotBlank() || entry.nextDubTime.isNotBlank()) {
                    Text("${s.nextDub}: ${s.episodeShort} ${entry.nextDubEp} · ${entry.nextDubTime}", color = AniColors.BadgeWarn, fontSize = 12.5.sp)
                }
            }
        }
    }
}

@Composable
private fun LangChip(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) AniColors.Accent else AniColors.BgElevated)
            .border(1.dp, if (active) AniColors.AccentHover else AniColors.BorderStrong, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
    }
}
