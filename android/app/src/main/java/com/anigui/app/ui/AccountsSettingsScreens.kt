package com.anigui.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Person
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anigui.app.BuildConfig
import com.anigui.app.data.ADMIN_USER_ID
import com.anigui.app.data.AnimeSearchResult
import com.anigui.app.data.AppLanguage
import com.anigui.app.data.AppSettings
import com.anigui.app.data.AppTheme
import com.anigui.app.data.BUILTIN_AVATARS
import com.anigui.app.data.DEFAULT_SYNC_SERVER_URL
import com.anigui.app.data.LibraryState
import com.anigui.app.data.TimestampBookmark
import com.anigui.app.data.WatchMode
import com.anigui.app.data.WatchStatsCalculator
import com.anigui.app.data.formatBytes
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
    val context = LocalContext.current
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
                        shape = AniButtonShape,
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
                        shape = AniButtonShape,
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
            shape = AniButtonShape,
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
                shape = AniButtonShape,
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
            shape = AniButtonShape,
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
    onDeleteUser: (String) -> Unit,
    onOpenDetails: (AnimeSearchResult) -> Unit = {},
    onPlayBookmark: (TimestampBookmark) -> Unit = {},
    onUpdateBookmarkNote: (String, String) -> Unit = { _, _ -> },
    onDeleteBookmark: (String) -> Unit = {}
) {
    val s = LocalStrings.current
    val context = LocalContext.current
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

        val ownStats = remember(ui.library, ui.history, ui.cwHidden) {
            WatchStatsCalculator.compute(ui.library, ui.history, ui.cwHidden)
        }
        WatchStatsCard(stats = ownStats, onOpenDetails = onOpenDetails)
        MonthlyRecapSection(
            library = ui.library,
            history = ui.history,
            profileName = ui.activeProfile?.name.orEmpty(),
            onShowToast = { msg -> android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show() }
        )
        BookmarksShowcaseSection(
            bookmarks = ui.bookmarks,
            thumbVersion = ui.bookmarkThumbVersion,
            onPlayBookmark = onPlayBookmark,
            onUpdateNote = onUpdateBookmarkNote,
            onDeleteBookmark = onDeleteBookmark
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
                shape = AniButtonShape,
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
                        OutlinedButton(onClick = { showPhotoPicker = !showPhotoPicker }, contentPadding = PaddingValues(horizontal = 8.dp), shape = AniButtonShape) {
                            Text(s.photo, color = AniColors.TextPrimary, fontSize = 11.5.sp)
                        }
                        if (u.id != ADMIN_USER_ID) {
                            if (confirmDel) {
                                Button(
                                    shape = AniButtonShape,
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
                                shape = AniButtonShape,
                                onClick = { onPickPhoto(u.id) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AniColors.Accent,
                                    contentColor = AniColors.OnAccent
                                )
                            ) {
                                Text(s.uploadPhoto, fontSize = 11.5.sp)
                            }
                            OutlinedButton(onClick = { onSetAvatar(u.id, null) }, shape = AniButtonShape) {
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
                        OutlinedButton(onClick = { onRenameUser(u.id, editName) }, shape = AniButtonShape) {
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
                            shape = AniButtonShape,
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
fun ProfileScreen(
    ui: UiState,
    onPickPhoto: (String) -> Unit,
    onSetAvatar: (String, String?) -> Unit,
    onChangeOwnPin: (String, String, String, () -> Unit) -> Unit,
    onSetListVisibleToFriends: (String, Boolean) -> Unit,
    onSetCollectionVisibleToFriends: (String, Boolean) -> Unit,
    onSetAllLibraryVisibleToFriends: (Boolean) -> Unit,
    onSetProfileLocked: (Boolean) -> Unit = {},
    onOpenDetails: (AnimeSearchResult) -> Unit = {},
    onPlayBookmark: (TimestampBookmark) -> Unit = {},
    onUpdateBookmarkNote: (String, String) -> Unit = { _, _ -> },
    onDeleteBookmark: (String) -> Unit = {},
    onOpenSettings: () -> Unit,
    onLogout: () -> Unit
) {
    val s = LocalStrings.current
    val context = LocalContext.current
    val prof = ui.activeProfile
    var privacyExpanded by remember { mutableStateOf(false) }
    var avatarExpanded by remember { mutableStateOf(false) }
    var pinExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .screenCanvasBackground()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Rounded.Person, null, tint = AniColors.AccentHover, modifier = Modifier.size(22.dp))
                Text(
                    s.profile,
                    color = AniColors.TextPrimary,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 21.sp
                )
            }
            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    Icons.Rounded.Settings,
                    contentDescription = s.settings,
                    tint = AniColors.TextSecondary,
                    modifier = Modifier.size(21.dp)
                )
            }
        }

        if (prof != null) {
            // 1. Profile Hero Card
            SettingsGroupCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .size(68.dp)
                            .clickable { avatarExpanded = !avatarExpanded }
                    ) {
                        AvatarCircle(
                            avatar = prof.avatar,
                            name = prof.name,
                            isAdmin = prof.isAdmin,
                            size = 64.dp,
                            modifier = Modifier.align(Alignment.Center)
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(AniColors.Accent)
                                .border(1.5.dp, AniColors.BgSurface, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.Edit,
                                contentDescription = s.settingsEditAvatar,
                                tint = AniColors.OnAccent,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(
                            prof.name,
                            color = AniColors.TextPrimary,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 18.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (prof.isAdmin) {
                                StatusPill(s.admin, AniColors.Accent)
                            }
                            if (ui.syncServerUrl.isNotBlank()) {
                                StatusPill(
                                    if (ui.cloudConnected) s.cloudSync else s.localProfiles,
                                    if (ui.cloudConnected) AniColors.BadgeArabic else AniColors.TextSecondary
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(AniColors.BgElevated)
                            .border(1.dp, AniColors.BorderSubtle, CircleShape)
                    ) {
                        Icon(
                            Icons.Rounded.Settings,
                            contentDescription = s.settings,
                            tint = AniColors.AccentHover,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }

            // 2. Watch Stats Card
            val ownStats = remember(ui.library, ui.history, ui.cwHidden) {
                WatchStatsCalculator.compute(ui.library, ui.history, ui.cwHidden)
            }
            WatchStatsCard(stats = ownStats, onOpenDetails = onOpenDetails)

            MonthlyRecapSection(
                library = ui.library,
                history = ui.history,
                profileName = prof.name,
                onShowToast = { msg -> android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show() }
            )

            // 3. Saved Moments
            BookmarksShowcaseSection(
                bookmarks = ui.bookmarks,
                thumbVersion = ui.bookmarkThumbVersion,
                onPlayBookmark = onPlayBookmark,
                onUpdateNote = onUpdateBookmarkNote,
                onDeleteBookmark = onDeleteBookmark
            )

            // 4. Account & Privacy (Tidy Collapsible Card)
            var currentPin by remember(prof.id) { mutableStateOf("") }
            var newPin by remember(prof.id) { mutableStateOf("") }
            var confirmPin by remember(prof.id) { mutableStateOf("") }
            var pinLocalError by remember(prof.id) { mutableStateOf<String?>(null) }

            val totalVisCount = ui.library.statusLists.size + ui.library.collections.size
            val visibleCount = ui.library.statusLists.count { it.visibleToFriends } +
                ui.library.collections.count { it.visibleToFriends }

            SettingsGroupLabel(s.accountAndPrivacy)
            SettingsGroupCard {
                // Friend Library Visibility (collapsed by default with X/Y Visible summary badge)
                ExpandableSettingsRow(
                    icon = Icons.Default.Visibility,
                    iconTint = AniColors.AccentHover,
                    title = s.privacyFriendsTitle,
                    subtitle = s.privacyFriendsHint,
                    expanded = privacyExpanded,
                    onToggle = { privacyExpanded = !privacyExpanded },
                    badge = {
                        if (ui.library.profileLocked) {
                            StatusPill(s.privacyProfileLockedBadge, AniColors.ErrorText)
                        } else {
                            StatusPill("$visibleCount/$totalVisCount ${s.privacyVisible}", AniColors.AccentHover)
                        }
                    }
                ) {
                    PrivacySettingsBody(
                        library = ui.library,
                        onSetProfileLocked = onSetProfileLocked,
                        onSetListVisibleToFriends = onSetListVisibleToFriends,
                        onSetCollectionVisibleToFriends = onSetCollectionVisibleToFriends,
                        onSetAllLibraryVisibleToFriends = onSetAllLibraryVisibleToFriends
                    )
                }

                HorizontalDivider(color = AniColors.BorderSubtle)

                // Profile Picture
                ExpandableSettingsRow(
                    icon = Icons.Default.PhotoLibrary,
                    iconTint = AniColors.AccentHover,
                    title = s.settingsEditAvatar,
                    subtitle = null,
                    expanded = avatarExpanded,
                    onToggle = { avatarExpanded = !avatarExpanded }
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Button(
                            shape = AniButtonShape,
                            onClick = { onPickPhoto(prof.id) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AniColors.Accent,
                                contentColor = AniColors.OnAccent
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.height(34.dp)
                        ) {
                            Icon(Icons.Default.PhotoLibrary, null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(s.uploadPhoto, fontSize = 12.sp)
                        }
                        if (prof.avatar != null) {
                            OutlinedButton(
                                shape = AniButtonShape,
                                onClick = { onSetAvatar(prof.id, null) },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.height(34.dp)
                            ) {
                                Text(s.resetInitials, color = AniColors.TextPrimary, fontSize = 12.sp)
                            }
                        }
                    }
                    Text(
                        s.builtinAvatars,
                        color = AniColors.TextMuted,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.5.sp
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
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
                                    size = 46.dp,
                                    borderColor = if (active) AniColors.Accent else AniColors.BorderSubtle
                                )
                                Text(av.label, color = AniColors.TextSecondary, fontSize = 10.sp)
                            }
                        }
                    }
                }

                HorizontalDivider(color = AniColors.BorderSubtle)

                // Change Password (4-Digit PIN)
                ExpandableSettingsRow(
                    icon = Icons.Default.Lock,
                    iconTint = AniColors.AccentHover,
                    title = s.changePasswordTitle,
                    subtitle = null,
                    expanded = pinExpanded,
                    onToggle = { pinExpanded = !pinExpanded }
                ) {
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
                        shape = AniButtonShape,
                        onClick = {
                            if (newPin != confirmPin) {
                                pinLocalError = s.pinMismatchError
                            } else {
                                pinLocalError = null
                                onChangeOwnPin(currentPin, newPin, confirmPin) {
                                    currentPin = ""
                                    newPin = ""
                                    confirmPin = ""
                                    pinExpanded = false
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
                }
            }

            // 5. Log Out
            OutlinedButton(
                shape = AniButtonShape,
                onClick = onLogout,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.AutoMirrored.Filled.Logout, null, tint = AniColors.ErrorText, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(s.logOut, color = AniColors.ErrorText, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
            }
        }

        Spacer(Modifier.height(LocalFloatingNavBottomPadding.current + 28.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    ui: UiState,
    savedDownloadsCount: Int = 0,
    savedDownloadsBytes: Long = 0L,
    onCheckUpdates: () -> Unit,
    onSaveSettings: (AppSettings) -> Unit,
    onSelectTheme: (AppTheme) -> Unit,
    onToggleLiquidGlass: (Boolean) -> Unit,
    onToggleLauncherIcon: (Boolean) -> Unit = {},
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
    val context = LocalContext.current
    val prof = ui.activeProfile
    val isAdmin = prof?.isAdmin == true
    var draft by remember(ui.settings) { mutableStateOf(ui.settings) }
    var syncInput by remember(ui.syncServerUrl) { mutableStateOf(ui.syncServerUrl) }

    var storageExpanded by remember { mutableStateOf(false) }
    var playbackAdvancedExpanded by remember { mutableStateOf(false) }
    var adminToolsExpanded by remember { mutableStateOf(false) }
    var syncExpanded by remember { mutableStateOf(false) }
    var broadcastExpanded by remember { mutableStateOf(false) }
    var translatorExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .screenCanvasBackground()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Rounded.Settings, null, tint = AniColors.AccentHover, modifier = Modifier.size(22.dp))
                Text(
                    s.settings,
                    color = AniColors.TextPrimary,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 21.sp
                )
            }
            StatusPill("v${BuildConfig.VERSION_NAME}", AniColors.TextSecondary)
        }

        // 1. Appearance & Language
        SettingsGroupLabel(s.settingsAppearanceLanguage)
        SettingsGroupCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Language, null, tint = AniColors.Accent, modifier = Modifier.size(18.dp))
                Text(
                    s.appLanguage,
                    color = AniColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp,
                    modifier = Modifier.weight(1f)
                )
                LangChip("English", ui.settings.language == AppLanguage.English) {
                    val updated = ui.settings.copy(language = AppLanguage.English)
                    draft = updated
                    onSaveSettings(updated)
                }
                LangChip("العربية", ui.settings.language == AppLanguage.Arabic) {
                    val updated = ui.settings.copy(language = AppLanguage.Arabic)
                    draft = updated
                    onSaveSettings(updated)
                }
            }

            HorizontalDivider(color = AniColors.BorderSubtle)

            CompactThemeSwatchRow(
                activeTheme = ui.activeTheme,
                onSelectTheme = onSelectTheme
            )

            HorizontalDivider(color = AniColors.BorderSubtle)

            SettingsSwitchRow(
                title = s.liquidGlassTitle,
                hint = s.liquidGlassHint,
                checked = ui.liquidGlassEnabled,
                onCheckedChange = onToggleLiquidGlass
            )

            HorizontalDivider(color = AniColors.BorderSubtle)

            SettingsSwitchRow(
                title = s.launcherIconFollowsThemeTitle,
                hint = s.launcherIconFollowsThemeHint,
                checked = ui.launcherIconFollowsTheme,
                onCheckedChange = onToggleLauncherIcon
            )
        }

        // 2. Playback
        SettingsGroupLabel(s.settingsPlayback)
        SettingsGroupCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(s.audioMode, color = AniColors.TextSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                LangChip("SUB (Arabic)", draft.mode == WatchMode.Sub) { draft = draft.copy(mode = WatchMode.Sub) }
                LangChip("DUB", draft.mode == WatchMode.Dub) { draft = draft.copy(mode = WatchMode.Dub) }
            }

            Text(s.videoQuality, color = AniColors.TextSecondary, fontSize = 12.5.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("best", "1080p", "720p", "480p", "360p", "worst").forEach { q ->
                    LangChip(q, draft.quality.equals(q, ignoreCase = true)) { draft = draft.copy(quality = q) }
                }
            }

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

            HorizontalDivider(color = AniColors.BorderSubtle)

            ExpandableSettingsRow(
                icon = Icons.Default.Tune,
                iconTint = AniColors.TextSecondary,
                title = s.settingsAdvanced,
                subtitle = draft.miruroBase,
                expanded = playbackAdvancedExpanded,
                onToggle = { playbackAdvancedExpanded = !playbackAdvancedExpanded }
            ) {
                Text(s.miruroBaseUrl, color = AniColors.TextSecondary, fontSize = 12.5.sp)
                OutlinedTextField(
                    value = draft.miruroBase,
                    onValueChange = { draft = draft.copy(miruroBase = it) },
                    singleLine = true,
                    colors = aniTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(s.captionTiming, color = AniColors.TextSecondary, fontSize = 12.5.sp)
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
                HorizontalDivider(color = AniColors.BorderSubtle)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(s.developerDebugMode, color = AniColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(s.developerDebugModeDesc, color = AniColors.TextSecondary, fontSize = 11.5.sp)
                    }
                    Switch(
                        checked = draft.developerDebugMode,
                        onCheckedChange = { draft = draft.copy(developerDebugMode = it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = AniColors.OnAccent,
                            checkedTrackColor = AniColors.Accent
                        )
                    )
                }
            }

            Button(
                shape = AniButtonShape,
                onClick = { onSaveSettings(draft) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = AniColors.Accent,
                    contentColor = AniColors.OnAccent
                ),
                modifier = Modifier.fillMaxWidth()
            ) { Text(s.saveSettings) }
        }

        // 3. Storage & Downloads
        SettingsGroupLabel(s.settingsStorageDownloads)
        SettingsGroupCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Default.Storage, null, tint = AniColors.AccentHover, modifier = Modifier.size(18.dp))
                Text(
                    s.storageUsedLabel,
                    color = AniColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp,
                    modifier = Modifier.weight(1f)
                )
                StatusPill(
                    "${formatBytes(savedDownloadsBytes)} · $savedDownloadsCount ${s.episodesShort}",
                    AniColors.AccentHover
                )
            }

            HorizontalDivider(color = AniColors.BorderSubtle)

            SettingsSwitchRow(
                title = s.autoCleanTitle,
                hint = s.autoCleanDesc,
                checked = ui.settings.autoCleanDownloads,
                onCheckedChange = {
                    val updated = ui.settings.copy(autoCleanDownloads = it)
                    draft = updated
                    onSaveSettings(updated)
                }
            )

            HorizontalDivider(color = AniColors.BorderSubtle)

            SettingsSwitchRow(
                title = s.smartRollingTitle,
                hint = s.smartRollingDesc,
                checked = ui.settings.smartRollingDownloads,
                onCheckedChange = {
                    val updated = ui.settings.copy(smartRollingDownloads = it)
                    draft = updated
                    onSaveSettings(updated)
                }
            )
            if (ui.settings.smartRollingDownloads) {
                SettingsSwitchRow(
                    title = s.smartRollingWifiOnlyTitle,
                    hint = s.smartRollingWifiOnlyDesc,
                    checked = ui.settings.smartRollingWifiOnly,
                    onCheckedChange = {
                        val updated = ui.settings.copy(smartRollingWifiOnly = it)
                        draft = updated
                        onSaveSettings(updated)
                    }
                )
            }

            HorizontalDivider(color = AniColors.BorderSubtle)

            ExpandableSettingsRow(
                icon = Icons.Default.FolderOpen,
                iconTint = if (ui.hasStorageAccess) AniColors.Accent else AniColors.BadgeWarn,
                title = s.downloadDirectory,
                subtitle = ui.downloadsPath,
                expanded = storageExpanded,
                onToggle = { storageExpanded = !storageExpanded },
                badge = if (!ui.hasStorageAccess) {
                    { StatusPill("!", AniColors.BadgeWarn) }
                } else null
            ) {
                var draftPath by remember(ui.downloadsPath) { mutableStateOf(ui.downloadsPath) }
                OutlinedTextField(
                    value = draftPath,
                    onValueChange = { draftPath = it },
                    singleLine = true,
                    colors = aniTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onBrowseDownloadFolder,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        shape = AniButtonShape
                    ) {
                        Text(s.browseFolder, color = AniColors.TextPrimary, fontSize = 12.sp)
                    }
                    Button(
                        shape = AniButtonShape,
                        onClick = { onSaveDownloadDir(draftPath) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AniColors.Accent,
                            contentColor = AniColors.OnAccent
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(s.saveFolder, fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = onResetDownloadFolder,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        shape = AniButtonShape
                    ) {
                        Text(s.resetDefaultFolder, color = AniColors.TextSecondary, fontSize = 12.sp)
                    }
                }
                if (!ui.hasStorageAccess) {
                    Text(s.storagePermissionNeeded, color = AniColors.BadgeWarn, fontSize = 12.sp)
                    Button(
                        shape = AniButtonShape,
                        onClick = onGrantStorageAccess,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AniColors.BadgeWarn,
                            contentColor = Color.Black
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(s.grantStorageAccess, fontWeight = FontWeight.Bold)
                    }
                } else {
                    Text(s.downloadFolderHint, color = AniColors.TextMuted, fontSize = 11.5.sp)
                }
            }
        }

        // 4. Notifications
        SettingsGroupLabel(s.notificationsTitle)
        SettingsGroupCard {
            SettingsSwitchRow(
                title = s.notifyNewEpisodesTitle,
                hint = s.notifyNewEpisodesHint,
                checked = ui.settings.notifyNewEpisodes,
                onCheckedChange = {
                    val updated = ui.settings.copy(notifyNewEpisodes = it)
                    draft = updated
                    onSaveSettings(updated)
                }
            )
            HorizontalDivider(color = AniColors.BorderSubtle)
            SettingsSwitchRow(
                title = s.notifyAppUpdatesTitle,
                hint = s.notifyAppUpdatesHint,
                checked = ui.settings.notifyAppUpdates,
                onCheckedChange = {
                    val updated = ui.settings.copy(notifyAppUpdates = it)
                    draft = updated
                    onSaveSettings(updated)
                }
            )
            HorizontalDivider(color = AniColors.BorderSubtle)
            SettingsSwitchRow(
                title = s.notifySocialTitle,
                hint = s.notifySocialHint,
                checked = ui.settings.notifySocial,
                onCheckedChange = {
                    val updated = ui.settings.copy(notifySocial = it)
                    draft = updated
                    onSaveSettings(updated)
                }
            )
        }

        // 5. Updates & About
        SettingsGroupLabel(s.settingsUpdatesAbout)
        SettingsGroupCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Default.Refresh, null, tint = AniColors.AccentHover, modifier = Modifier.size(18.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        s.checkForUpdates,
                        color = AniColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.5.sp
                    )
                    Text(
                        "v${BuildConfig.VERSION_NAME}",
                        color = AniColors.TextMuted,
                        fontSize = 11.5.sp
                    )
                }
                OutlinedButton(
                    shape = AniButtonShape,
                    onClick = onCheckUpdates,
                    enabled = !ui.updateChecking && !ui.updateDownloading,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.height(34.dp)
                ) {
                    Text(
                        if (ui.updateChecking) s.checkingUpdates else s.checkForUpdates,
                        color = AniColors.TextPrimary,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // 6. Admin Tools (Admin accounts ONLY, collapsed cleanly by default)
        if (isAdmin) {
            var bTitle by remember { mutableStateOf("") }
            var bBody by remember { mutableStateOf("") }
            var bLabel by remember { mutableStateOf("") }
            var bUrl by remember { mutableStateOf("") }

            SettingsGroupLabel(s.settingsAdminTools)
            SettingsGroupCard {
                ExpandableSettingsRow(
                    icon = Icons.Rounded.AdminPanelSettings,
                    iconTint = AniColors.AccentHover,
                    title = s.settingsAdminTools,
                    subtitle = ui.syncServerUrl.ifBlank { DEFAULT_SYNC_SERVER_URL },
                    expanded = adminToolsExpanded,
                    onToggle = { adminToolsExpanded = !adminToolsExpanded }
                ) {
                    HorizontalDivider(color = AniColors.BorderSubtle)
                    ExpandableSettingsRow(
                        icon = Icons.Default.CloudSync,
                        iconTint = AniColors.BadgeArabic,
                        title = s.syncServer,
                        subtitle = ui.syncServerUrl.ifBlank { DEFAULT_SYNC_SERVER_URL },
                        expanded = syncExpanded,
                        onToggle = { syncExpanded = !syncExpanded }
                    ) {
                        Text(s.cloudSyncDesc, color = AniColors.TextSecondary, fontSize = 12.sp, lineHeight = 17.sp)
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
                                shape = AniButtonShape,
                                onClick = { onConnectSync(syncInput) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AniColors.Accent,
                                    contentColor = AniColors.OnAccent
                                ),
                                modifier = Modifier.weight(1f)
                            ) { Text(s.saveAndConnect, fontSize = 12.sp) }
                            OutlinedButton(onClick = onSyncNow, modifier = Modifier.weight(1f), shape = AniButtonShape) {
                                Text(s.syncMyProfileNow, color = AniColors.TextPrimary, fontSize = 12.sp)
                            }
                        }
                        OutlinedButton(onClick = onPushUsers, modifier = Modifier.fillMaxWidth(), shape = AniButtonShape) {
                            Text(s.pushUsersToServer, color = AniColors.TextPrimary, fontSize = 12.sp)
                        }
                        if (ui.lastSyncMessage.isNotBlank()) {
                            Text(ui.lastSyncMessage, color = AniColors.BadgeArabic, fontSize = 12.sp)
                        }
                    }

                    HorizontalDivider(color = AniColors.BorderSubtle)

                    ExpandableSettingsRow(
                        icon = Icons.Rounded.Campaign,
                        iconTint = AniColors.AccentHover,
                        title = s.adminBroadcastsTitle,
                        subtitle = ui.activeBroadcast?.title ?: s.noActiveBroadcast,
                        expanded = broadcastExpanded,
                        onToggle = { broadcastExpanded = !broadcastExpanded },
                        badge = ui.activeBroadcast?.let { activeB ->
                            { StatusPill("#${activeB.id}", AniColors.BadgeArabic) }
                        }
                    ) {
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
                        }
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
                                shape = AniButtonShape,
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
                                    shape = AniButtonShape,
                                    onClick = onClearBroadcast,
                                    enabled = !ui.broadcastBusy,
                                    modifier = Modifier.weight(1f)
                                ) { Text(s.deactivateBroadcast, color = AniColors.ErrorText, fontSize = 12.sp) }
                            }
                        }
                    }

                    HorizontalDivider(color = AniColors.BorderSubtle)

                    ExpandableSettingsRow(
                        icon = Icons.Default.Translate,
                        iconTint = AniColors.AccentHover,
                        title = s.offlineSubTranslator,
                        subtitle = s.arabicSubEngineTitle,
                        expanded = translatorExpanded,
                        onToggle = { translatorExpanded = !translatorExpanded }
                    ) {
                        Text(s.arabicSubEngineDesc, color = AniColors.TextMuted, fontSize = 11.5.sp, lineHeight = 16.sp)
                        Button(
                            shape = AniButtonShape,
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
                }
            }
        }

        Spacer(Modifier.height(LocalFloatingNavBottomPadding.current + 28.dp))
    }
}

@Composable
private fun PrivacySettingsBody(
    library: LibraryState,
    onSetProfileLocked: (Boolean) -> Unit,
    onSetListVisibleToFriends: (String, Boolean) -> Unit,
    onSetCollectionVisibleToFriends: (String, Boolean) -> Unit,
    onSetAllLibraryVisibleToFriends: (Boolean) -> Unit
) {
    val s = LocalStrings.current
    val totalCount = library.statusLists.size + library.collections.size
    val visibleCount = library.statusLists.count { it.visibleToFriends } +
        library.collections.count { it.visibleToFriends }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Master Lock Profile switch (top toggle)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(
                    tier = GlassTier.Elevated,
                    shape = RoundedCornerShape(AniRadii.Tile),
                    accentBorder = if (library.profileLocked) AniColors.ErrorText.copy(alpha = 0.5f) else null,
                    solidFill = AniColors.BgElevated,
                    solidBorder = if (library.profileLocked) AniColors.ErrorText.copy(alpha = 0.45f) else AniColors.BorderSubtle
                )
                .clickable { onSetProfileLocked(!library.profileLocked) }
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = null,
                tint = if (library.profileLocked) AniColors.ErrorText else AniColors.AccentHover,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    s.privacyLockProfileTitle,
                    color = AniColors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.5.sp
                )
                Text(
                    s.privacyLockProfileHint,
                    color = AniColors.TextSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp
                )
            }
            Switch(
                checked = library.profileLocked,
                onCheckedChange = onSetProfileLocked,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = AniColors.OnAccent,
                    checkedTrackColor = AniColors.ErrorText,
                    uncheckedThumbColor = AniColors.TextMuted,
                    uncheckedTrackColor = AniColors.BgSurface
                )
            )
        }

        HorizontalDivider(color = AniColors.BorderSubtle)

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedButton(
                onClick = { onSetAllLibraryVisibleToFriends(true) },
                enabled = visibleCount < totalCount,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                shape = AniButtonShape,
                modifier = Modifier.weight(1f)
            ) {
                Text(s.privacyShowAll, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
                onClick = { onSetAllLibraryVisibleToFriends(false) },
                enabled = visibleCount > 0,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                shape = AniButtonShape,
                modifier = Modifier.weight(1f)
            ) {
                Text(s.privacyHideAll, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        HorizontalDivider(color = AniColors.BorderSubtle)

        Text(
            s.lists.uppercase(),
            color = AniColors.TextMuted,
            fontWeight = FontWeight.Bold,
            fontSize = 11.sp,
            letterSpacing = 0.6.sp
        )

        for (sl in library.statusLists) {
            PrivacyToggleRow(
                label = "${s.localizeListName(sl.id, sl.name)} (${sl.items.size})",
                visible = sl.visibleToFriends,
                onToggle = { onSetListVisibleToFriends(sl.id, it) }
            )
        }

        HorizontalDivider(color = AniColors.BorderSubtle)

        Text(
            s.collections.uppercase(),
            color = AniColors.TextMuted,
            fontWeight = FontWeight.Bold,
            fontSize = 11.sp,
            letterSpacing = 0.6.sp
        )

        if (library.collections.isEmpty()) {
            Text(
                s.friendNoCollections,
                color = AniColors.TextMuted,
                fontSize = 12.sp
            )
        } else {
            for (col in library.collections) {
                PrivacyToggleRow(
                    label = "${s.localizeCollectionName(col.id, col.name)} (${col.items.size})",
                    visible = col.visibleToFriends,
                    onToggle = { onSetCollectionVisibleToFriends(col.id, it) }
                )
            }
        }
    }
}

@Composable
private fun PrivacyToggleRow(
    label: String,
    visible: Boolean,
    onToggle: (Boolean) -> Unit
) {
    val s = LocalStrings.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable { onToggle(!visible) }
            .padding(vertical = 2.dp)
    ) {
        Icon(
            imageVector = if (visible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
            contentDescription = null,
            tint = if (visible) AniColors.AccentHover else AniColors.TextMuted,
            modifier = Modifier.size(18.dp)
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                label,
                color = if (visible) AniColors.TextPrimary else AniColors.TextSecondary,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                if (visible) s.privacyVisible else s.privacyHidden,
                color = if (visible) AniColors.AccentHover else AniColors.TextMuted,
                fontSize = 11.sp
            )
        }
        Switch(
            checked = visible,
            onCheckedChange = onToggle,
            colors = SwitchDefaults.colors(
                checkedThumbColor = AniColors.OnAccent,
                checkedTrackColor = AniColors.Accent,
                uncheckedThumbColor = AniColors.TextMuted,
                uncheckedTrackColor = AniColors.BgElevated
            )
        )
    }
}

@Composable
private fun SettingsGroupLabel(text: String) {
    Text(
        text = text.uppercase(),
        color = AniColors.TextMuted,
        fontWeight = FontWeight.Bold,
        fontSize = 11.5.sp,
        letterSpacing = 0.7.sp,
        modifier = Modifier.padding(start = 4.dp, top = 4.dp)
    )
}

@Composable
private fun SettingsGroupCard(
    content: @Composable ColumnScope.() -> Unit
) {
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
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content
    )
}

@Composable
private fun ExpandableSettingsRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String?,
    expanded: Boolean,
    onToggle: () -> Unit,
    badge: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val chevronAngle by animateFloatAsState(targetValue = if (expanded) 180f else 0f, label = "settingsChevron")
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onToggle)
                .padding(vertical = 4.dp)
        ) {
            Icon(icon, null, tint = iconTint, modifier = Modifier.size(19.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title,
                    color = AniColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        subtitle,
                        color = AniColors.TextMuted,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (badge != null) badge()
            Icon(
                Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = AniColors.TextSecondary,
                modifier = Modifier
                    .size(20.dp)
                    .rotate(chevronAngle)
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content
            )
        }
    }
}

@Composable
private fun ThemeSwatchCircle(
    theme: AppTheme,
    selected: Boolean,
    size: Dp,
    iconSize: Dp,
    contentDescription: String? = null,
    onClick: (() -> Unit)? = null
) {
    val clickMod = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    if (theme.isOledBlack) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFF000000), Color(0xFF151519), Color(0xFF3F3F46))
                    )
                )
                .border(
                    width = if (selected) 2.5.dp else 1.4.dp,
                    color = if (selected) Color.White else Color(0xFFE4E4E7).copy(alpha = 0.65f),
                    shape = CircleShape
                )
                .then(clickMod),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Icon(
                    Icons.Rounded.Check,
                    contentDescription = contentDescription,
                    tint = Color(0xFFF9FAFB),
                    modifier = Modifier.size(iconSize)
                )
            }
        }
    } else {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(theme.primaryAccent)
                .border(
                    width = if (selected) 2.5.dp else 1.dp,
                    color = if (selected) Color.White else Color.White.copy(alpha = 0.22f),
                    shape = CircleShape
                )
                .then(clickMod),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Icon(
                    Icons.Rounded.Check,
                    contentDescription = contentDescription,
                    tint = theme.onAccent,
                    modifier = Modifier.size(iconSize)
                )
            }
        }
    }
}

@Composable
private fun CompactThemeSwatchRow(
    activeTheme: AppTheme,
    onSelectTheme: (AppTheme) -> Unit
) {
    val s = LocalStrings.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Palette, null, tint = AniColors.Accent, modifier = Modifier.size(18.dp))
                Text(
                    s.settingsThemeColor,
                    color = AniColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp
                )
            }
            Text(
                themeDisplayLabel(activeTheme, s),
                color = AniColors.AccentHover,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (theme in AppTheme.entries) {
                val selected = theme == activeTheme
                ThemeSwatchCircle(
                    theme = theme,
                    selected = selected,
                    size = 36.dp,
                    iconSize = 17.dp,
                    contentDescription = themeDisplayLabel(theme, s),
                    onClick = { onSelectTheme(theme) }
                )
            }
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    hint: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp)
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                title,
                color = AniColors.TextPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.5.sp
            )
            Text(
                hint,
                color = AniColors.TextSecondary,
                fontSize = 11.5.sp,
                lineHeight = 15.sp
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = AniColors.OnAccent,
                checkedTrackColor = AniColors.Accent,
                uncheckedThumbColor = AniColors.TextMuted,
                uncheckedTrackColor = AniColors.BgElevated
            )
        )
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
                shape = AniButtonShape,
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
    AppTheme.Obsidian -> s.themeObsidian
    AppTheme.Crimson -> s.themeCrimson
    AppTheme.Cyan -> s.themeCyan
    AppTheme.Purple -> s.themePurple
    AppTheme.Gold -> s.themeGold
    AppTheme.Emerald -> s.themeEmerald
}

@Composable
fun AppearanceThemeCard(
    activeTheme: AppTheme,
    liquidGlassEnabled: Boolean,
    onSelectTheme: (AppTheme) -> Unit,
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
                    ThemeSwatchCircle(
                        theme = theme,
                        selected = selected,
                        size = 30.dp,
                        iconSize = 16.dp
                    )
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
    }
}

@Composable
fun NotificationsSettingsCard(
    settings: AppSettings,
    onToggleNewEpisodes: (Boolean) -> Unit,
    onToggleAppUpdates: (Boolean) -> Unit,
    onToggleSocial: (Boolean) -> Unit = {}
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
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Rounded.NotificationsActive, null, tint = AniColors.Accent, modifier = Modifier.size(18.dp))
            Text(
                s.notificationsTitle,
                color = AniColors.TextPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            )
        }

        NotificationToggleRow(
            title = s.notifyNewEpisodesTitle,
            hint = s.notifyNewEpisodesHint,
            checked = settings.notifyNewEpisodes,
            onCheckedChange = onToggleNewEpisodes
        )

        HorizontalDivider(color = AniColors.BorderSubtle)

        NotificationToggleRow(
            title = s.notifyAppUpdatesTitle,
            hint = s.notifyAppUpdatesHint,
            checked = settings.notifyAppUpdates,
            onCheckedChange = onToggleAppUpdates
        )

        HorizontalDivider(color = AniColors.BorderSubtle)

        NotificationToggleRow(
            title = s.notifySocialTitle,
            hint = s.notifySocialHint,
            checked = settings.notifySocial,
            onCheckedChange = onToggleSocial
        )
    }
}

@Composable
private fun NotificationToggleRow(
    title: String,
    hint: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp)
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                title,
                color = AniColors.TextPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.5.sp
            )
            Text(
                hint,
                color = AniColors.TextSecondary,
                fontSize = 11.5.sp,
                lineHeight = 15.sp
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = AniColors.OnAccent,
                checkedTrackColor = AniColors.Accent,
                uncheckedThumbColor = AniColors.TextMuted,
                uncheckedTrackColor = AniColors.BgElevated
            )
        )
    }
}

@Composable
fun AppearanceThemeDialog(
    activeTheme: AppTheme,
    liquidGlassEnabled: Boolean,
    onSelectTheme: (AppTheme) -> Unit,
    onToggleLiquidGlass: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val s = LocalStrings.current
    val glassOn = LocalLiquidGlassEnabled.current
    LiquidGlassModal(
        onDismissRequest = onDismiss,
        maxWidth = 420.dp
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            EmaBrandLogo(size = 28.dp, theme = activeTheme)
            Text(s.appearanceThemes, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 380.dp)
                .verticalScroll(rememberScrollState()),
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
                        .liquidClickable { onSelectTheme(theme) }
                        .padding(horizontal = 10.dp, vertical = 9.dp)
                ) {
                    ThemeSwatchCircle(
                        theme = theme,
                        selected = selected,
                        size = 24.dp,
                        iconSize = 14.dp
                    )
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
        }
        LiquidGlassButton(
            text = s.close,
            primary = true,
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth()
        )
    }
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
