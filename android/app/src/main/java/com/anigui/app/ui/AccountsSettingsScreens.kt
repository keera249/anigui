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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.anigui.app.data.AppTheme
import com.anigui.app.data.BUILTIN_AVATARS
import com.anigui.app.data.DEFAULT_SYNC_SERVER_URL
import com.anigui.app.data.WatchMode
import com.anigui.app.data.normalizePinDigits
import com.anigui.app.state.UiState

private fun filterPinInput(raw: String): String =
    normalizePinDigits(raw).filter { it in '0'..'9' }.take(4)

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
            .liquidGlassSurface(
                tier = GlassTier.Card,
                shape = RoundedCornerShape(AniRadii.Card),
                solidFill = AniColors.BgSurface,
                solidBorder = AniColors.BorderSubtle
            )
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(s.myProfile, color = AniColors.TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            AvatarCircle(avatar = prof.avatar, name = prof.name, isAdmin = prof.isAdmin, size = 76.dp)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(prof.name, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (prof.isAdmin) StatusPill(s.admin, AniColors.Accent)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = { onPickPhoto(prof.id) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AniColors.Accent,
                            contentColor = AniColors.OnAccent
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Icon(Icons.Default.PhotoLibrary, null, modifier = Modifier.size(15.dp))
                        Text(" ${s.uploadPhoto}", fontSize = 11.5.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = { onSetAvatar(prof.id, null) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text(s.resetInitials, color = AniColors.TextPrimary, fontSize = 11.5.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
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
            onValueChange = { val v = filterPinInput(it); currentPin = v; pinLocalError = null },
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
                onValueChange = { val v = filterPinInput(it); newPin = v; pinLocalError = null },
                placeholder = { Text(s.newPinHint, color = AniColors.TextMuted, fontSize = 12.sp) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                colors = aniTextFieldColors(),
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = confirmPin,
                onValueChange = { val v = filterPinInput(it); confirmPin = v; pinLocalError = null },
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
            colors = ButtonDefaults.buttonColors(
                containerColor = AniColors.Accent,
                contentColor = AniColors.OnAccent
            ),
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
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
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
            .screenCanvasBackground()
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

        if (!isAdmin) {
            Spacer(Modifier.height(LocalFloatingNavBottomPadding.current))
            return
        }

        // Add New User Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(
                    tier = GlassTier.Card,
                    shape = RoundedCornerShape(AniRadii.Card),
                    solidFill = AniColors.BgSurface,
                    solidBorder = AniColors.BorderSubtle
                )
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
                        onValueChange = { newPin = filterPinInput(it) },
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
                colors = ButtonDefaults.buttonColors(
                    containerColor = AniColors.Accent,
                    contentColor = AniColors.OnAccent
                ),
                modifier = Modifier.fillMaxWidth()
            ) { Text(s.addUser) }
        }

        // Users Directory
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(
                    tier = GlassTier.Card,
                    shape = RoundedCornerShape(AniRadii.Card),
                    solidFill = AniColors.BgSurface,
                    solidBorder = AniColors.BorderSubtle
                )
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
                        .liquidGlassSurface(
                            tier = GlassTier.Elevated,
                            shape = RoundedCornerShape(AniRadii.Tile),
                            solidFill = AniColors.BgElevated,
                            solidBorder = AniColors.BorderSubtle
                        )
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
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = AniColors.DestructiveFill,
                                        contentColor = Color.White
                                    ),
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
                            Button(
                                onClick = { onPickPhoto(u.id) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AniColors.Accent,
                                    contentColor = AniColors.OnAccent
                                )
                            ) {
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
                            onValueChange = { editPin = filterPinInput(it) },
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
        Spacer(Modifier.height(LocalFloatingNavBottomPadding.current))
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
    onSelectTheme: (AppTheme) -> Unit,
    onToggleSyncAppIcon: (Boolean) -> Unit,
    onToggleLiquidGlass: (Boolean) -> Unit,
    onSaveDownloadDir: (String) -> Unit,
    onBrowseDownloadFolder: () -> Unit,
    onResetDownloadFolder: () -> Unit,
    onGrantStorageAccess: () -> Unit,
    onConnectSync: (String) -> Unit,
    onSyncNow: () -> Unit,
    onPushUsers: () -> Unit,
    onPickSubtitleToTranslate: () -> Unit,
    onPublishBroadcast: (String, String, String, String, () -> Unit) -> Unit = { _, _, _, _, _ -> },
    onClearBroadcast: () -> Unit = {}
) {
    val s = LocalStrings.current
    val isAdmin = ui.activeProfile?.isAdmin == true
    var draft by remember(ui.settings) { mutableStateOf(ui.settings) }
    var syncInput by remember(ui.syncServerUrl) { mutableStateOf(ui.syncServerUrl) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .screenCanvasBackground()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Rounded.Settings, null, tint = AniColors.AccentHover, modifier = Modifier.size(22.dp))
            Text(s.settings, color = AniColors.TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
        }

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
            AppearanceThemeCard(
                activeTheme = ui.activeTheme,
                syncAppIcon = ui.syncAppIcon,
                liquidGlassEnabled = ui.liquidGlassEnabled,
                onSelectTheme = onSelectTheme,
                onToggleSyncAppIcon = onToggleSyncAppIcon,
                onToggleLiquidGlass = onToggleLiquidGlass
            )
            SubtitleSettingsCard(
                settings = ui.settings,
                onUpdateSettings = onSaveSettings
            )
            Spacer(Modifier.height(LocalFloatingNavBottomPadding.current))
            return
        }

        AppearanceThemeCard(
            activeTheme = ui.activeTheme,
            syncAppIcon = ui.syncAppIcon,
            liquidGlassEnabled = ui.liquidGlassEnabled,
            onSelectTheme = onSelectTheme,
            onToggleSyncAppIcon = onToggleSyncAppIcon,
            onToggleLiquidGlass = onToggleLiquidGlass
        )

        // Playback & Scraper Settings
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(
                    tier = GlassTier.Card,
                    shape = RoundedCornerShape(AniRadii.Card),
                    solidFill = AniColors.BgSurface,
                    solidBorder = AniColors.BorderSubtle
                )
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
            val checkColors = CheckboxDefaults.colors(
                checkedColor = AniColors.Accent,
                checkmarkColor = AniColors.OnAccent,
                uncheckedColor = AniColors.BorderStrong
            )
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { draft = draft.copy(exactMatch = !draft.exactMatch) }) {
                Checkbox(
                    checked = draft.exactMatch,
                    onCheckedChange = { draft = draft.copy(exactMatch = it) },
                    colors = checkColors
                )
                Text(s.exactTitleMatch, color = AniColors.TextPrimary, fontSize = 13.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { draft = draft.copy(skipIntro = !draft.skipIntro) }) {
                Checkbox(
                    checked = draft.skipIntro,
                    onCheckedChange = { draft = draft.copy(skipIntro = it) },
                    colors = checkColors
                )
                Text(s.aniSkipOption, color = AniColors.TextPrimary, fontSize = 13.sp)
            }

            // Caption Timing
            Text(s.captionTiming, color = AniColors.TextSecondary, fontSize = 13.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    valueRange = -30f..30f,
                    colors = SliderDefaults.colors(thumbColor = AniColors.Accent, activeTrackColor = AniColors.Accent)
                )
            }

            Button(
                onClick = { onSaveSettings(draft) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = AniColors.Accent,
                    contentColor = AniColors.OnAccent
                ),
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
                .liquidGlassSurface(
                    tier = GlassTier.Card,
                    shape = RoundedCornerShape(AniRadii.Card),
                    solidFill = AniColors.BgSurface,
                    solidBorder = AniColors.BorderSubtle
                )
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
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AniColors.Accent,
                        contentColor = AniColors.OnAccent
                    ),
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

        // Admin Broadcasts Card (Server-verified Admin only)
        if (isAdmin) {
            var bTitle by remember { mutableStateOf("") }
            var bBody by remember { mutableStateOf("") }
            var bLabel by remember { mutableStateOf("") }
            var bUrl by remember { mutableStateOf("") }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(
                        tier = GlassTier.Card,
                        shape = RoundedCornerShape(AniRadii.Card),
                        accentBorder = AniColors.Accent.copy(alpha = 0.42f),
                        solidFill = AniColors.BgSurface,
                        solidBorder = AniColors.BorderSubtle
                    )
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Campaign, null, tint = AniColors.AccentHover, modifier = Modifier.size(20.dp))
                    Text(s.adminBroadcastsTitle, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                Text(s.adminBroadcastsDesc, color = AniColors.TextSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                ui.activeBroadcast?.let { activeB ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlassSurface(
                                tier = GlassTier.Elevated,
                                shape = RoundedCornerShape(AniRadii.Tile),
                                solidFill = AniColors.BgElevated,
                                solidBorder = AniColors.BorderStrong
                            )
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        StatusPill("${s.activeBroadcastLabel} #${activeB.id}", AniColors.BadgeArabic)
                        Text(activeB.title, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                        Text(activeB.body, color = AniColors.TextSecondary, fontSize = 12.sp, maxLines = 3)
                    }
                } ?: Text(s.noActiveBroadcast, color = AniColors.TextMuted, fontSize = 12.sp)

                OutlinedTextField(
                    value = bTitle,
                    onValueChange = { bTitle = it.take(120) },
                    placeholder = { Text(s.broadcastTitleHint, color = AniColors.TextMuted, fontSize = 12.5.sp) },
                    singleLine = true,
                    colors = aniTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = bBody,
                    onValueChange = { bBody = it.take(2000) },
                    placeholder = { Text(s.broadcastBodyHint, color = AniColors.TextMuted, fontSize = 12.5.sp) },
                    minLines = 3,
                    maxLines = 6,
                    colors = aniTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = bLabel,
                        onValueChange = { bLabel = it.take(40) },
                        placeholder = { Text(s.broadcastActionLabelHint, color = AniColors.TextMuted, fontSize = 11.5.sp) },
                        singleLine = true,
                        colors = aniTextFieldColors(),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = bUrl,
                        onValueChange = { bUrl = it.take(512) },
                        placeholder = { Text(s.broadcastActionUrlHint, color = AniColors.TextMuted, fontSize = 11.5.sp) },
                        singleLine = true,
                        colors = aniTextFieldColors(),
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            onPublishBroadcast(bTitle, bBody, bLabel, bUrl) {
                                bTitle = ""
                                bBody = ""
                                bLabel = ""
                                bUrl = ""
                            }
                        },
                        enabled = !ui.broadcastBusy && bTitle.trim().isNotEmpty() && bBody.trim().isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AniColors.Accent,
                            contentColor = AniColors.OnAccent
                        ),
                        modifier = Modifier.weight(1f)
                    ) { Text(s.publishBroadcast, fontSize = 12.sp) }
                    if (ui.activeBroadcast != null) {
                        OutlinedButton(
                            onClick = onClearBroadcast,
                            enabled = !ui.broadcastBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text(s.deactivateBroadcast, color = AniColors.ErrorText, fontSize = 12.sp) }
                    }
                }
            }
        }

        // Built-in Arabic Subtitle Engine Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(
                    tier = GlassTier.Card,
                    shape = RoundedCornerShape(AniRadii.Card),
                    accentBorder = AniColors.BadgeArabic.copy(alpha = 0.45f),
                    solidFill = AniColors.BgSurface,
                    solidBorder = AniColors.BadgeArabic.copy(alpha = 0.4f)
                )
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
                .liquidGlassSurface(
                    tier = GlassTier.Card,
                    shape = RoundedCornerShape(AniRadii.Card),
                    solidFill = AniColors.BgSurface,
                    solidBorder = AniColors.BorderSubtle
                )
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
                colors = ButtonDefaults.buttonColors(
                    containerColor = AniColors.Accent,
                    contentColor = AniColors.OnAccent
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (ui.translatorBusy) {
                    CircularProgressIndicator(color = AniColors.OnAccent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Text(s.pickSubtitleFile)
            }
            if (!ui.translatorResultPath.isNullOrBlank()) {
                Text(ui.translatorResultPath, color = AniColors.BadgeArabic, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(LocalFloatingNavBottomPadding.current))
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
            .screenCanvasBackground()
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
                colors = ButtonDefaults.buttonColors(
                    containerColor = AniColors.Accent,
                    contentColor = AniColors.OnAccent
                )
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
                    .liquidGlassSurface(
                        tier = GlassTier.Card,
                        shape = RoundedCornerShape(AniRadii.Card),
                        solidFill = AniColors.BgSurface,
                        solidBorder = AniColors.BorderSubtle
                    )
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
        Spacer(Modifier.height(LocalFloatingNavBottomPadding.current))
    }
}

@Composable
private fun themeDisplayLabel(theme: AppTheme, s: AppStrings): String = when (theme) {
    AppTheme.Crimson -> s.themeCrimson
    AppTheme.Cyan -> s.themeCyan
    AppTheme.Purple -> s.themePurple
    AppTheme.Gold -> s.themeGold
    AppTheme.Emerald -> s.themeEmerald
}

@Composable
fun AppearanceThemeCard(
    activeTheme: AppTheme,
    syncAppIcon: Boolean,
    liquidGlassEnabled: Boolean,
    onSelectTheme: (AppTheme) -> Unit,
    onToggleSyncAppIcon: (Boolean) -> Unit,
    onToggleLiquidGlass: (Boolean) -> Unit
) {
    val s = LocalStrings.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                tier = GlassTier.Card,
                shape = RoundedCornerShape(AniRadii.Card),
                solidFill = AniColors.BgSurface,
                solidBorder = AniColors.BorderSubtle
            )
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            EmaBrandLogo(size = 34.dp, theme = activeTheme)
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Default.Palette, null, tint = AniColors.Accent, modifier = Modifier.size(18.dp))
                    Text(
                        s.appearanceThemes,
                        color = AniColors.TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                }
                Text(s.chooseThemeDesc, color = AniColors.TextSecondary, fontSize = 12.sp)
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (theme in AppTheme.entries) {
                val selected = theme == activeTheme
                val rowBg = if (selected) theme.softTint else AniColors.BgElevated
                val rowBorder = if (selected) theme.primaryAccent else AniColors.BorderSubtle
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            tier = GlassTier.Elevated,
                            shape = RoundedCornerShape(AniRadii.Tile),
                            accentBorder = if (selected) theme.primaryAccent else null,
                            solidFill = rowBg,
                            solidBorder = rowBorder
                        )
                        .then(
                            if (selected && LocalLiquidGlassEnabled.current) {
                                Modifier.background(theme.primaryAccent.copy(alpha = 0.14f))
                            } else Modifier
                        )
                        .clickable { onSelectTheme(theme) }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(theme.primaryAccent)
                            .border(2.dp, Color.White.copy(alpha = if (selected) 0.9f else 0.25f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        if (selected) {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = null,
                                tint = theme.onAccent,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    EmaBrandLogo(size = 24.dp, theme = theme)
                    Text(
                        themeDisplayLabel(theme, s),
                        color = if (selected) AniColors.TextPrimary else AniColors.TextSecondary,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 13.5.sp,
                        modifier = Modifier.weight(1f)
                    )
                    if (selected) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(theme.primaryAccent)
                                .padding(horizontal = 7.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.Check,
                                contentDescription = null,
                                tint = theme.onAccent,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = AniColors.BorderSubtle)

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { onToggleLiquidGlass(!liquidGlassEnabled) }
                .padding(vertical = 4.dp)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    s.liquidGlassTitle,
                    color = AniColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp
                )
                Text(
                    s.liquidGlassHint,
                    color = AniColors.TextSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp
                )
            }
            Switch(
                checked = liquidGlassEnabled,
                onCheckedChange = onToggleLiquidGlass,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = AniColors.OnAccent,
                    checkedTrackColor = AniColors.Accent,
                    uncheckedThumbColor = AniColors.TextMuted,
                    uncheckedTrackColor = AniColors.BgElevated
                )
            )
        }

        HorizontalDivider(color = AniColors.BorderSubtle)

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { onToggleSyncAppIcon(!syncAppIcon) }
                .padding(vertical = 4.dp)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    s.syncAppIcon,
                    color = AniColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp
                )
                Text(
                    s.syncAppIconHint,
                    color = AniColors.TextSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp
                )
            }
            Switch(
                checked = syncAppIcon,
                onCheckedChange = onToggleSyncAppIcon,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = AniColors.OnAccent,
                    checkedTrackColor = AniColors.Accent,
                    uncheckedThumbColor = AniColors.TextMuted,
                    uncheckedTrackColor = AniColors.BgElevated
                )
            )
        }
    }
}

@Composable
fun AppearanceThemeDialog(
    activeTheme: AppTheme,
    syncAppIcon: Boolean,
    liquidGlassEnabled: Boolean,
    onSelectTheme: (AppTheme) -> Unit,
    onToggleSyncAppIcon: (Boolean) -> Unit,
    onToggleLiquidGlass: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val s = LocalStrings.current
    val glassOn = LocalLiquidGlassEnabled.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = if (glassOn) Color(0xF0111624) else AniColors.BgSurface,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                EmaBrandLogo(size = 28.dp, theme = activeTheme)
                Text(s.appearanceThemes, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                for (theme in AppTheme.entries) {
                    val selected = theme == activeTheme
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlassSurface(
                                tier = GlassTier.Elevated,
                                shape = RoundedCornerShape(AniRadii.Tile),
                                accentBorder = if (selected) theme.primaryAccent else null,
                                solidFill = if (selected) theme.softTint else AniColors.BgElevated,
                                solidBorder = if (selected) theme.primaryAccent else AniColors.BorderSubtle
                            )
                            .then(
                                if (selected && glassOn) {
                                    Modifier.background(theme.primaryAccent.copy(alpha = 0.14f))
                                } else Modifier
                            )
                            .clickable { onSelectTheme(theme) }
                            .padding(horizontal = 10.dp, vertical = 9.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(theme.primaryAccent),
                            contentAlignment = Alignment.Center
                        ) {
                            if (selected) {
                                Icon(Icons.Default.Check, null, tint = theme.onAccent, modifier = Modifier.size(14.dp))
                            }
                        }
                        EmaBrandLogo(size = 20.dp, theme = theme)
                        Text(
                            themeDisplayLabel(theme, s),
                            color = AniColors.TextPrimary,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 13.sp,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                HorizontalDivider(color = AniColors.BorderSubtle)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onToggleLiquidGlass(!liquidGlassEnabled) }
                        .padding(vertical = 4.dp)
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(s.liquidGlassTitle, color = AniColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text(s.liquidGlassHint, color = AniColors.TextSecondary, fontSize = 11.sp, lineHeight = 14.sp)
                    }
                    Switch(
                        checked = liquidGlassEnabled,
                        onCheckedChange = onToggleLiquidGlass,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = AniColors.OnAccent,
                            checkedTrackColor = AniColors.Accent,
                            uncheckedThumbColor = AniColors.TextMuted,
                            uncheckedTrackColor = AniColors.BgElevated
                        )
                    )
                }
                HorizontalDivider(color = AniColors.BorderSubtle)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onToggleSyncAppIcon(!syncAppIcon) }
                        .padding(vertical = 4.dp)
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(s.syncAppIcon, color = AniColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text(s.syncAppIconHint, color = AniColors.TextSecondary, fontSize = 11.sp, lineHeight = 14.sp)
                    }
                    Switch(
                        checked = syncAppIcon,
                        onCheckedChange = onToggleSyncAppIcon,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = AniColors.OnAccent,
                            checkedTrackColor = AniColors.Accent,
                            uncheckedThumbColor = AniColors.TextMuted,
                            uncheckedTrackColor = AniColors.BgElevated
                        )
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(s.close, color = AniColors.Accent, fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
private fun LangChip(label: String, active: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(AniRadii.Pill)
    Box(
        modifier = Modifier
            .then(
                if (active) {
                    Modifier
                        .clip(shape)
                        .background(AniColors.Accent)
                        .border(1.dp, AniColors.AccentHover, shape)
                } else {
                    Modifier.liquidGlassSurface(
                        tier = GlassTier.Chip,
                        shape = shape,
                        solidFill = AniColors.BgElevated,
                        solidBorder = AniColors.BorderStrong
                    )
                }
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            label,
            color = if (active) AniColors.OnAccent else AniColors.TextSecondary,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
        )
    }
}
