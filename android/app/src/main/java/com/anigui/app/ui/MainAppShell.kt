package com.anigui.app.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anigui.app.BuildConfig
import com.anigui.app.data.AnimeSearchResult
import com.anigui.app.data.AppLanguage
import com.anigui.app.data.DownloadStatus
import com.anigui.app.data.NavTab
import com.anigui.app.player.NowPlayingScreen
import com.anigui.app.state.AppViewModel
import com.anigui.app.state.UiState

@Composable
fun AniGuiRoot(
    vm: AppViewModel,
    onPickAvatarPhoto: (String) -> Unit,
    onPickSubtitleFile: () -> Unit,
    onPickDownloadFolder: () -> Unit,
    onRequestStorageAccess: () -> Unit,
    onRequestNotificationPermission: () -> Unit = {}
) {
    val ui by vm.ui.collectAsState()
    val activeJobs by vm.downloadManager.activeJobs.collectAsState()
    val savedDownloads by vm.downloadManager.savedDownloads.collectAsState()

    val strings = remember(ui.settings.language) { stringsFor(ui.settings.language) }
    val layoutDir = if (ui.settings.language == AppLanguage.Arabic) LayoutDirection.Rtl else LayoutDirection.Ltr
    val activity = LocalContext.current as? Activity
    var lastRootBackPressMs by remember { mutableLongStateOf(0L) }

    AniGuiTheme(appTheme = ui.activeTheme) {
        val navBarInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val hasMiniPlayer = ui.activeSession != null && ui.miniPlayerActive && ui.currentTab != NavTab.NowPlaying
        val floatingBottomPad = navBarInset + 104.dp + if (hasMiniPlayer) 56.dp else 0.dp
        CompositionLocalProvider(
            LocalStrings provides strings,
            LocalLayoutDirection provides layoutDir,
            LocalFloatingNavBottomPadding provides floatingBottomPad
        ) {
            if (ui.activeProfile == null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(AniColors.BgCanvas)
                        .statusBarsPadding()
                        .navigationBarsPadding()
                ) {
                    UpdateNotificationBanner(
                        ui = ui,
                        onUpdateNow = { vm.startAppSelfUpdate() },
                        onDismiss = { vm.dismissUpdateBanner() }
                    )
                    Box(modifier = Modifier.weight(1f)) {
                        LoginGateScreen(
                            ui = ui,
                            onToggleLanguage = { vm.toggleLanguage() },
                            onClearError = { vm.clearLoginError() },
                            onSubmitCredentials = { u, p, rem -> vm.submitLoginCredentials(u, p, rem) }
                        )
                    }
                }
                return@CompositionLocalProvider
            }

            val focusManager = LocalFocusManager.current
            LaunchedEffect(ui.storagePermissionPromptNonce) {
                if (ui.storagePermissionPromptNonce > 0) {
                    onRequestStorageAccess()
                }
            }
            LaunchedEffect(ui.notificationPermissionPromptNonce) {
                if (ui.notificationPermissionPromptNonce > 0) {
                    onRequestNotificationPermission()
                }
            }
            val showSearchHeader = ui.currentTab == NavTab.Home || ui.currentTab == NavTab.Search
            LaunchedEffect(ui.currentTab) {
                if (!showSearchHeader) {
                    focusManager.clearFocus(force = true)
                    vm.hideAutocomplete()
                }
            }

            // System Back Button: navigate back one step instead of quitting immediately
            BackHandler(enabled = true) {
                if (!vm.navigateBackOneStep()) {
                    val now = System.currentTimeMillis()
                    if (now - lastRootBackPressMs < 2000L) {
                        activity?.finish()
                    } else {
                        lastRootBackPressMs = now
                        vm.showToastInfo(strings.pressBackAgainToExit)
                    }
                }
            }

            val inFullscreenPlayer = ui.currentTab == NavTab.NowPlaying && ui.activeSession != null && ui.isPlayerFullscreen
            var moreMenuOpen by remember { mutableStateOf(false) }
            var showThemeDialog by remember { mutableStateOf(false) }
            val activeDlCount = activeJobs.count {
                it.status == DownloadStatus.Downloading ||
                    it.status == DownloadStatus.Queued ||
                    it.status == DownloadStatus.Muxing
            }
            val isAdmin = ui.activeProfile?.isAdmin == true

            if (showThemeDialog) {
                AppearanceThemeDialog(
                    activeTheme = ui.activeTheme,
                    syncAppIcon = ui.syncAppIcon,
                    onSelectTheme = { vm.selectAppTheme(it) },
                    onToggleSyncAppIcon = { vm.setSyncAppIcon(it) },
                    onDismiss = { showThemeDialog = false }
                )
            }

            Scaffold(
                containerColor = AniColors.BgCanvas,
                topBar = {
                    if (!inFullscreenPlayer) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(AniColors.BgSurface)
                                .statusBarsPadding()
                                .border(1.dp, AniColors.BorderSubtle)
                        ) {
                            UpdateNotificationBanner(
                                ui = ui,
                                onUpdateNow = { vm.startAppSelfUpdate() },
                                onDismiss = { vm.dismissUpdateBanner() }
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                EmaBrandLogo(
                                    size = 28.dp,
                                    modifier = Modifier.clickable {
                                        focusManager.clearFocus(force = true)
                                        vm.navigate(NavTab.Home)
                                    }
                                )
                                if (showSearchHeader) {
                                    OutlinedTextField(
                                        value = ui.searchQuery,
                                        onValueChange = { vm.onSearchQueryChanged(it) },
                                        placeholder = { Text(strings.searchPlaceholder, color = AniColors.TextMuted, fontSize = 12.5.sp) },
                                        singleLine = true,
                                        trailingIcon = {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                if (ui.searchQuery.isNotEmpty()) {
                                                    IconButton(onClick = { vm.onSearchQueryChanged("") }, modifier = Modifier.size(30.dp)) {
                                                        Icon(Icons.Default.Close, null, tint = AniColors.TextSecondary, modifier = Modifier.size(16.dp))
                                                    }
                                                }
                                                IconButton(
                                                    onClick = {
                                                        focusManager.clearFocus(force = true)
                                                        vm.executeSearch()
                                                    },
                                                    modifier = Modifier.size(32.dp)
                                                ) {
                                                    Icon(Icons.Default.Search, null, tint = AniColors.AccentHover, modifier = Modifier.size(19.dp))
                                                }
                                            }
                                        },
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                        keyboardActions = KeyboardActions(
                                            onSearch = {
                                                focusManager.clearFocus(force = true)
                                                vm.executeSearch()
                                            }
                                        ),
                                        colors = aniTextFieldColors(),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(50.dp)
                                    )
                                } else {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            strings.appName,
                                            color = AniColors.TextPrimary,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 17.sp,
                                            letterSpacing = 0.5.sp
                                        )
                                    }
                                }

                                if (ui.isSyncing || ui.busyMessage != null) {
                                    CircularProgressIndicator(color = AniColors.Accent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                                } else if (ui.syncServerUrl.isNotBlank()) {
                                    IconButton(onClick = { vm.syncNow(false) }, modifier = Modifier.size(34.dp)) {
                                        Icon(Icons.Default.CloudSync, strings.syncNow, tint = AniColors.BadgeArabic, modifier = Modifier.size(20.dp))
                                    }
                                }

                                // Profile Pill
                                ui.activeProfile?.let { prof ->
                                    AvatarCircle(
                                        avatar = prof.avatar,
                                        name = prof.name,
                                        isAdmin = prof.isAdmin,
                                        size = 32.dp,
                                        modifier = Modifier.clickable {
                                            focusManager.clearFocus(force = true)
                                            vm.navigate(if (prof.isAdmin) NavTab.Users else NavTab.Settings)
                                        }
                                    )
                                }

                                // Overflow / More Drawer Menu (Collections, Schedule, Users/Admin, Settings, Language, Switch User)
                                Box {
                                    IconButton(onClick = { moreMenuOpen = true }, modifier = Modifier.size(34.dp)) {
                                        Icon(Icons.Default.Menu, null, tint = AniColors.TextPrimary)
                                    }
                                    DropdownMenu(
                                        expanded = moreMenuOpen,
                                        onDismissRequest = { moreMenuOpen = false },
                                        modifier = Modifier.background(AniColors.BgElevated)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            EmaBrandLogo(size = 24.dp)
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    strings.appName,
                                                    color = AniColors.TextPrimary,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    fontSize = 14.sp
                                                )
                                                Text(
                                                    ui.activeProfile?.name ?: "",
                                                    color = AniColors.TextSecondary,
                                                    fontSize = 11.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .size(10.dp)
                                                    .clip(CircleShape)
                                                    .background(AniColors.Accent)
                                            )
                                        }
                                        HorizontalDivider(color = AniColors.BorderSubtle)
                                        DropdownMenuItem(
                                            text = { Text(strings.appearanceThemes, color = AniColors.TextPrimary) },
                                            leadingIcon = { Icon(Icons.Default.Palette, null, tint = AniColors.AccentHover) },
                                            trailingIcon = {
                                                Box(
                                                    modifier = Modifier
                                                        .size(14.dp)
                                                        .clip(CircleShape)
                                                        .background(ui.activeTheme.primaryAccent)
                                                        .border(1.dp, Color.White.copy(alpha = 0.5f), CircleShape)
                                                )
                                            },
                                            onClick = { moreMenuOpen = false; showThemeDialog = true }
                                        )
                                        DropdownMenuItem(
                                            text = { Text(strings.collections, color = AniColors.TextPrimary) },
                                            leadingIcon = { Icon(Icons.Default.Bookmark, null, tint = AniColors.BadgeArabic) },
                                            onClick = { moreMenuOpen = false; vm.navigate(NavTab.Collections) }
                                        )
                                        DropdownMenuItem(
                                            text = { Text(strings.schedule, color = AniColors.TextPrimary) },
                                            leadingIcon = { Icon(Icons.Default.Schedule, null, tint = AniColors.BadgeWarn) },
                                            onClick = { moreMenuOpen = false; vm.navigate(NavTab.Schedule) }
                                        )
                                        if (isAdmin) {
                                            DropdownMenuItem(
                                                text = { Text(strings.usersAdmin, color = AniColors.TextPrimary) },
                                                leadingIcon = { Icon(Icons.Default.Group, null, tint = AniColors.AccentHover) },
                                                onClick = { moreMenuOpen = false; vm.navigate(NavTab.Users) }
                                            )
                                            DropdownMenuItem(
                                                text = { Text(strings.settings, color = AniColors.TextPrimary) },
                                                leadingIcon = { Icon(Icons.Default.Settings, null, tint = AniColors.TextSecondary) },
                                                onClick = { moreMenuOpen = false; vm.navigate(NavTab.Settings) }
                                            )
                                        } else {
                                            DropdownMenuItem(
                                                text = { Text(strings.profile, color = AniColors.TextPrimary) },
                                                leadingIcon = { Icon(Icons.Default.Person, null, tint = AniColors.TextSecondary) },
                                                onClick = { moreMenuOpen = false; vm.navigate(NavTab.Settings) }
                                            )
                                        }
                                        DropdownMenuItem(
                                            text = { Text(if (strings.isArabic) "English" else "العربية", color = AniColors.TextPrimary) },
                                            leadingIcon = { Icon(Icons.Default.Language, null, tint = AniColors.TextSecondary) },
                                            onClick = { moreMenuOpen = false; vm.toggleLanguage() }
                                        )
                                        DropdownMenuItem(
                                            text = { Text(strings.switchUser, color = AniColors.ErrorText) },
                                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.Logout, null, tint = AniColors.ErrorText) },
                                            onClick = { moreMenuOpen = false; vm.logout() }
                                        )
                                    }
                                }
                            }

                            // Autocomplete Dropdown (only rendered on Search / Home tabs)
                            if (showSearchHeader && ui.showAutocomplete && ui.autocompleteResults.isNotEmpty()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(AniColors.BgElevated)
                                        .border(1.dp, AniColors.BorderStrong)
                                        .padding(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    ui.autocompleteResults.forEach { item ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(6.dp))
                                                .clickable {
                                                    focusManager.clearFocus(force = true)
                                                    vm.openAnimeDetails(item, ui.currentTab)
                                                }
                                                .padding(6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            PosterCard(
                                                coverUrl = item.thumbnailUrl(),
                                                title = item.title,
                                                compact = true,
                                                modifier = Modifier.width(34.dp)
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(item.title, color = AniColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                val meta = listOfNotNull(
                                                    item.format.takeIf { it.isNotBlank() },
                                                    item.seasonYear?.toString(),
                                                    item.averageScore?.let { "★ $it%" }
                                                ).joinToString(" · ")
                                                if (meta.isNotBlank()) Text(meta, color = AniColors.TextSecondary, fontSize = 11.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            ) { padding ->
                val searchGridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
                LaunchedEffect(ui.searchQuery, ui.mediaFilter) {
                    searchGridState.scrollToItem(0)
                }
                Box(
                    modifier = if (inFullscreenPlayer) {
                        Modifier.fillMaxSize()
                    } else {
                        Modifier
                            .fillMaxSize()
                            .padding(top = padding.calculateTopPadding())
                    }
                ) {
                    when (ui.currentTab) {
                        NavTab.Home -> HomeScreen(
                            ui = ui,
                            onSelectMediaFilter = { vm.setMediaFilter(it) },
                            onRefresh = { vm.refreshHome() },
                            onClearHistory = { vm.clearAllContinueWatching() },
                            onBrowseAnime = { vm.navigate(NavTab.Search) },
                            onPlayContinue = { vm.playContinueWatching(it) },
                            onOpenDetails = { vm.openAnimeDetails(it, NavTab.Home) },
                            onRequestRemoveCw = { vm.requestRemoveCw(it) },
                            onConfirmRemoveCw = { vm.confirmRemoveCw() },
                            onDismissRemoveCw = { vm.requestRemoveCw(null) },
                            onPlayLatest = { vm.playEpisode(it.anime, it.latestEp) }
                        )
                        NavTab.Search -> SearchDiscoverScreen(
                            ui = ui,
                            searchGridState = searchGridState,
                            onSelectDiscoverKind = { vm.setDiscoverKind(it) },
                            onSelectMediaFilter = { vm.setMediaFilter(it) },
                            onRefreshDiscover = { vm.refreshDiscoveryFeed() },
                            onOpenCategory = { vm.openDiscoveryCategory(it) },
                            onCloseCategory = { vm.closeExpandedDiscovery() },
                            onLoadMoreCategory = { vm.loadMoreDiscoveryCategory() },
                            onOpenDetails = { vm.openAnimeDetails(it, NavTab.Search) }
                        )
                        NavTab.Details -> DetailsScreen(
                            ui = ui,
                            activeJobs = activeJobs,
                            savedDownloads = savedDownloads,
                            onBack = { vm.navigateBackOneStep() },
                            onSelectFranchise = { vm.openFranchiseEntry(it) },
                            onSelectSeriesSeason = { vm.setSelectedSeriesSeason(it) },
                            onPlayEpisode = { a, ep -> vm.playEpisode(a, ep, ui.detailsEpisodes) },
                            onDownloadEpisodes = { a, eps -> vm.openDownloadQualityModal(a, eps) },
                            onSetStatusList = { a, lid -> vm.setStatusList(a, lid) },
                            onToggleCollection = { a, cid -> vm.toggleCollection(a, cid) },
                            onResolveRange = { spec, avail -> vm.resolveEpisodeSelection(spec, avail) }
                        )
                        NavTab.Lists -> ListsScreen(
                            ui = ui,
                            onCreateList = { vm.createStatusList(it) },
                            onRenameList = { id, n -> vm.renameStatusList(id, n) },
                            onDeleteList = { vm.deleteStatusList(it) },
                            onMoveAnime = { a, lid -> vm.setStatusList(a, lid) },
                            onOpenDetails = { vm.openAnimeDetails(it, NavTab.Lists) }
                        )
                        NavTab.Collections -> CollectionsScreen(
                            ui = ui,
                            onCreateCollection = { vm.createCollection(it) },
                            onRenameCollection = { id, n -> vm.renameCollection(id, n) },
                            onDeleteCollection = { vm.deleteCollection(it) },
                            onRemoveFromCollection = { a, cid -> vm.toggleCollection(a, cid) },
                            onOpenDetails = { vm.openAnimeDetails(it, NavTab.Collections) }
                        )
                        NavTab.Downloads -> DownloadsScreen(
                            activeJobs = activeJobs,
                            savedDownloads = savedDownloads,
                            onScanFolder = { vm.downloadManager.refreshSavedDownloads(ui.library.catalog) },
                            onDismissFailed = { vm.downloadManager.dismissFailed() },
                            onPause = { vm.downloadManager.pause(it) },
                            onResume = { vm.resumeOrRetryDownload(it) },
                            onCancel = { vm.downloadManager.cancel(it) },
                            onPlayOffline = { vm.playOfflineDownload(it) },
                            onOpenDetails = { saved ->
                                val kind = when {
                                    saved.anilistId.startsWith("mv_") || saved.seasonName.equals("Movies", ignoreCase = true) -> com.anigui.app.data.MediaKind.Movie
                                    saved.anilistId.startsWith("tv_") -> com.anigui.app.data.MediaKind.Series
                                    else -> com.anigui.app.data.MediaKind.Anime
                                }
                                val imdb = saved.anilistId.removePrefix("mv_").removePrefix("tv_")
                                    .takeIf { it != saved.anilistId && it.startsWith("tt") }
                                val cat = ui.library.catalog[saved.anilistId]
                                    ?: AnimeSearchResult(
                                        animeId = saved.animeId.ifBlank { "${saved.anilistId}::${saved.malId}" },
                                        anilistId = saved.anilistId,
                                        malId = saved.malId,
                                        title = saved.title,
                                        format = when (kind) {
                                            com.anigui.app.data.MediaKind.Movie -> "MOVIE"
                                            com.anigui.app.data.MediaKind.Series -> "SERIES"
                                            else -> ""
                                        },
                                        coverUrl = saved.coverUrl,
                                        mediaKind = kind,
                                        imdbId = imdb
                                    )
                                vm.openAnimeDetails(cat, NavTab.Downloads)
                            },
                            onDeleteSaved = { vm.downloadManager.deleteSavedDownload(it) },
                            onDeleteSavedBatch = { vm.downloadManager.deleteSavedDownloads(it) }
                        )
                        NavTab.Schedule -> ScheduleScreen(
                            ui = ui,
                            onSearchSchedule = { vm.lookupSchedule(it) }
                        )
                        NavTab.Users -> UsersAdminScreen(
                            ui = ui,
                            onPickPhoto = onPickAvatarPhoto,
                            onSetAvatar = { id, av -> vm.setProfileAvatar(id, av) },
                            onSetLanguage = { vm.saveSettings(ui.settings.copy(language = it)) },
                            onChangeOwnPin = { cur, next, conf, onDone -> vm.changeOwnPin(cur, next, conf, onDone) },
                            onSaveDownloadDir = { vm.setCustomDownloadDir(it) },
                            onBrowseDownloadFolder = onPickDownloadFolder,
                            onResetDownloadFolder = { vm.resetDownloadDir() },
                            onGrantStorageAccess = onRequestStorageAccess,
                            onCheckUpdates = { vm.checkForAppUpdates(manual = true) },
                            onLogout = { vm.logout() },
                            onAddUser = { n, p, av -> vm.adminAddUser(n, p, av) },
                            onRenameUser = { id, n -> vm.adminRenameUser(id, n) },
                            onSetUserPin = { id, p -> vm.adminSetUserPin(id, p) },
                            onDeleteUser = { vm.adminDeleteUser(it) }
                        )
                        NavTab.Settings -> SettingsScreen(
                            ui = ui,
                            onPickPhoto = onPickAvatarPhoto,
                            onSetAvatar = { id, av -> vm.setProfileAvatar(id, av) },
                            onChangeOwnPin = { cur, next, conf, onDone -> vm.changeOwnPin(cur, next, conf, onDone) },
                            onCheckUpdates = { vm.checkForAppUpdates(manual = true) },
                            onLogout = { vm.logout() },
                            onSaveSettings = { vm.saveSettings(it) },
                            onSelectTheme = { vm.selectAppTheme(it) },
                            onToggleSyncAppIcon = { vm.setSyncAppIcon(it) },
                            onSaveDownloadDir = { vm.setCustomDownloadDir(it) },
                            onBrowseDownloadFolder = onPickDownloadFolder,
                            onResetDownloadFolder = { vm.resetDownloadDir() },
                            onGrantStorageAccess = onRequestStorageAccess,
                            onConnectSync = { vm.refreshProfilesFromServer(it) },
                            onSyncNow = { vm.syncNow(false) },
                            onPushUsers = { vm.adminPushUsersToServer() },
                            onPickSubtitleToTranslate = onPickSubtitleFile
                        )
                        NavTab.NowPlaying -> {
                            val sess = ui.activeSession
                            if (sess != null) {
                                NowPlayingScreen(
                                    session = sess,
                                    settings = ui.settings,
                                    isFullscreen = ui.isPlayerFullscreen,
                                    onUpdateSettings = { vm.saveSettings(it) },
                                    onToggleFullscreen = { vm.setPlayerFullscreen(!ui.isPlayerFullscreen) },
                                    onBack = {
                                        if (ui.isPlayerFullscreen) {
                                            vm.setPlayerFullscreen(false)
                                        } else {
                                            vm.navigateBackOneStep()
                                        }
                                    },
                                    onPrevEpisode = { vm.switchSessionEpisode(-1) },
                                    onNextEpisode = { vm.switchSessionEpisode(1) },
                                    onSelectCandidate = { vm.selectStreamCandidate(it) },
                                    onAdjustSubDelay = { vm.adjustSubDelay(it) },
                                    onResetSubDelay = { vm.resetSubDelay() },
                                    onToggleCaptions = { vm.toggleCaptions() },
                                    onSetSpeed = { vm.setPlaybackSpeed(it) },
                                    onSaveResume = { p, d, end, reason -> vm.onSaveResumePosition(p, d, end, reason) },
                                    onPlaybackStateActive = { active -> vm.setMiniPlayerActive(active) },
                                    onUpdatePositionMs = { posMs -> vm.updateSessionPositionMs(posMs) },
                                    onOpenDetails = {
                                        vm.setPlayerFullscreen(false)
                                        vm.openAnimeDetails(sess.anime, NavTab.Home)
                                    },
                                    onDownloadCurrent = { vm.openDownloadQualityModal(sess.anime, listOf(sess.episode)) },
                                    onLoadSubOptions = { force -> vm.loadSubtitleOptions(force) },
                                    onApplySubOption = { opt -> vm.applySubtitleOption(opt) },
                                    onRefetchSub = { vm.clearAndRefetchSubtitle() },
                                    onForceAutoTranslate = { vm.forceAutoTranslateEnglish() }
                                )
                            } else {
                                vm.navigate(NavTab.Home)
                            }
                        }
                    }

                    if (!inFullscreenPlayer) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .navigationBarsPadding(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // Status / Error Toast Banner (auto-dismissed after 3s)
                            val toastText = ui.errorToast ?: ui.infoToast
                            if (!toastText.isNullOrBlank()) {
                                val isErr = ui.errorToast != null
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (isErr) AniColors.AccentSubtle else Color(0xEB181A20))
                                        .border(1.dp, if (isErr) AniColors.Accent else AniColors.BorderSubtle, RoundedCornerShape(14.dp))
                                        .padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        toastText,
                                        color = if (isErr) AniColors.ErrorText else AniColors.BadgeArabic,
                                        fontSize = 12.sp,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        strings.dismiss,
                                        color = AniColors.TextPrimary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.5.sp,
                                        modifier = Modifier
                                            .clickable { vm.dismissToast() }
                                            .padding(start = 10.dp)
                                    )
                                }
                            }

                            // Mini-Player Bar floating neatly above the pill navigation dock
                            if (ui.activeSession != null && ui.miniPlayerActive && ui.currentTab != NavTab.NowPlaying) {
                                val sess = ui.activeSession!!
                                val miniShape = RoundedCornerShape(18.dp)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp)
                                        .shadow(10.dp, miniShape)
                                        .clip(miniShape)
                                        .background(Color(0xEB181A20))
                                        .border(1.dp, AniColors.Accent.copy(alpha = 0.55f), miniShape)
                                        .clickable { vm.navigate(NavTab.NowPlaying) }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    PosterCard(
                                        coverUrl = sess.anime.thumbnailUrl(),
                                        title = sess.anime.title,
                                        compact = true,
                                        modifier = Modifier.width(30.dp)
                                    )
                                    val isMovieMini = sess.anime.isMovieDisplay(sess.allEpisodes.size.takeIf { it > 0 })
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(sess.anime.title, color = AniColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        val miniEpLabel = when {
                                            isMovieMini -> strings.fullMovie
                                            sess.anime.isSeries() -> sess.episode
                                            else -> "${strings.episodeShort} ${sess.episode}"
                                        }
                                        Text(miniEpLabel, color = AniColors.AccentHover, fontSize = 11.sp)
                                    }
                                    if (!isMovieMini) {
                                        IconButton(onClick = { vm.switchSessionEpisode(-1) }, modifier = Modifier.size(32.dp)) {
                                            Icon(Icons.Default.SkipPrevious, null, tint = AniColors.TextPrimary)
                                        }
                                        IconButton(onClick = { vm.switchSessionEpisode(1) }, modifier = Modifier.size(32.dp)) {
                                            Icon(Icons.Default.SkipNext, null, tint = AniColors.TextPrimary)
                                        }
                                    }
                                    IconButton(onClick = { vm.dismissMiniPlayer() }, modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Default.Close, null, tint = AniColors.TextSecondary)
                                    }
                                }
                            }

                            // Floating Pill-Shaped Bottom Navigation Dock (Home, Search, Lists, Collections, Downloads)
                            FloatingPillNavBar(
                                currentTab = ui.currentTab,
                                strings = strings,
                                activeDlCount = activeDlCount,
                                onSelectTab = { tab ->
                                    focusManager.clearFocus(force = true)
                                    vm.navigate(tab)
                                }
                            )
                        }
                    }
                }
            }

            // Pre-Download Quality & Size Preview Modal
            ui.downloadModal?.let { modal ->
                DownloadQualityModal(
                    state = modal,
                    onSelectCandidate = { vm.selectDownloadCandidate(it) },
                    onSelectQualityPref = { vm.selectDownloadQualityPref(it) },
                    onDismiss = { vm.closeDownloadModal() },
                    onConfirm = { vm.confirmStartDownloads() }
                )
            }
        }
    }
}

@Composable
private fun UpdateNotificationBanner(
    ui: UiState,
    onUpdateNow: () -> Unit,
    onDismiss: () -> Unit
) {
    val info = ui.availableUpdate ?: return
    if (ui.updateDismissed && !ui.updateDownloading) return
    val s = LocalStrings.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF142234))
            .border(1.dp, AniColors.AccentHover)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Download, null, tint = AniColors.AccentHover, modifier = Modifier.size(18.dp))
                Column {
                    Text(
                        "${s.updateAvailable} · v${info.version}",
                        color = Color(0xFFE0F2FE),
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val sizePart = if (info.assetSize > 0L) " · ${formatUpdateBytes(info.assetSize)}" else ""
                    Text(
                        "v${BuildConfig.VERSION_NAME} → v${info.version}$sizePart",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp
                    )
                }
            }

            if (!ui.updateDownloading) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = onUpdateNow,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AniColors.Accent,
                            contentColor = AniColors.OnAccent
                        ),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Text(
                            if (ui.updateError != null) s.retryUpdate else s.updateNow,
                            color = AniColors.OnAccent,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.5.sp
                        )
                    }
                    OutlinedButton(
                        onClick = onDismiss,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Text(s.updateLater, color = Color(0xFFCBD5E1), fontSize = 11.sp)
                    }
                }
            }
        }

        if (ui.updateDownloading) {
            val tot = ui.updateTotalBytes.coerceAtLeast(info.assetSize)
            val frac = if (tot > 0L) (ui.updateDownloadedBytes.toFloat() / tot.toFloat()).coerceIn(0f, 1f) else 0f
            LinearProgressIndicator(
                progress = { frac },
                color = AniColors.AccentHover,
                trackColor = Color(0xFF1E293B),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
            )
            val statusTxt = if (tot > 0L) {
                "${s.downloadingUpdate} ${(frac * 100).toInt()}% (${formatUpdateBytes(ui.updateDownloadedBytes)} / ${formatUpdateBytes(tot)})"
            } else {
                s.downloadingUpdate
            }
            Text(statusTxt, color = AniColors.AccentHover, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        } else if (!ui.updateError.isNullOrBlank()) {
            Text(ui.updateError, color = AniColors.ErrorText, fontSize = 11.sp, maxLines = 2)
        }
    }
}

private data class FloatingNavItem(
    val tab: NavTab,
    val label: String,
    val icon: ImageVector,
    val badgeCount: Int = 0
)

@Composable
private fun FloatingPillNavBar(
    currentTab: NavTab,
    strings: AppStrings,
    activeDlCount: Int,
    onSelectTab: (NavTab) -> Unit
) {
    val navItems = remember(strings, activeDlCount) {
        listOf(
            FloatingNavItem(NavTab.Home, strings.home, Icons.Default.Home),
            FloatingNavItem(NavTab.Search, strings.search, Icons.Default.Explore),
            FloatingNavItem(NavTab.Lists, strings.lists, Icons.AutoMirrored.Filled.List),
            FloatingNavItem(NavTab.Collections, strings.collections, Icons.Default.Bookmark),
            FloatingNavItem(NavTab.Downloads, strings.downloads, Icons.Default.Download, activeDlCount)
        )
    }

    val rawIndex = navItems.indexOfFirst { it.tab == currentTab }
    var lastSelectedIndex by remember { mutableIntStateOf(0) }
    if (rawIndex >= 0) {
        lastSelectedIndex = rawIndex
    }
    val hasActiveTab = rawIndex >= 0

    val dockShape = RoundedCornerShape(30.dp)
    val capsuleShape = RoundedCornerShape(24.dp)

    val indicatorAlpha by animateFloatAsState(
        targetValue = if (hasActiveTab) 1f else 0f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "navIndicatorAlpha"
    )
    val indicatorTint by animateColorAsState(
        targetValue = AniColors.AccentSoftTint,
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "navIndicatorTint"
    )
    val indicatorBorder by animateColorAsState(
        targetValue = AniColors.Accent.copy(alpha = 0.40f),
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "navIndicatorBorder"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
            .shadow(
                elevation = 18.dp,
                shape = dockShape,
                ambientColor = Color.Black.copy(alpha = 0.55f),
                spotColor = Color.Black.copy(alpha = 0.75f)
            )
            .clip(dockShape)
            .background(Color(0xEB181A20))
            .border(1.dp, Color.White.copy(alpha = 0.12f), dockShape)
            .padding(horizontal = 6.dp, vertical = 6.dp)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
        ) {
            val tabWidth = maxWidth / navItems.size
            val indicatorOffsetX by animateDpAsState(
                targetValue = tabWidth * lastSelectedIndex,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "navIndicatorOffsetX"
            )

            // Smooth gliding capsule indicator
            if (indicatorAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .offset(x = indicatorOffsetX)
                        .width(tabWidth)
                        .fillMaxHeight()
                        .padding(horizontal = 2.dp, vertical = 1.dp)
                        .graphicsLayer { alpha = indicatorAlpha }
                        .clip(capsuleShape)
                        .background(indicatorTint)
                        .border(1.dp, indicatorBorder, capsuleShape)
                )
            }

            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (item in navItems) {
                    val selected = currentTab == item.tab
                    val iconScale by animateFloatAsState(
                        targetValue = if (selected) 1.12f else 1.0f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        ),
                        label = "navIconScale_${item.tab.name}"
                    )
                    val itemColor by animateColorAsState(
                        targetValue = if (selected) AniColors.AccentHover else AniColors.TextSecondary,
                        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
                        label = "navItemColor_${item.tab.name}"
                    )

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(capsuleShape)
                            .clickable(
                                interactionSource = remember(item.tab) { MutableInteractionSource() },
                                indication = null
                            ) { onSelectTab(item.tab) }
                            .padding(horizontal = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(contentAlignment = Alignment.TopEnd) {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = item.label,
                                tint = itemColor,
                                modifier = Modifier
                                    .size(21.dp)
                                    .graphicsLayer {
                                        scaleX = iconScale
                                        scaleY = iconScale
                                    }
                            )
                            if (item.badgeCount > 0) {
                                Box(
                                    modifier = Modifier
                                        .offset(x = 6.dp, y = (-3).dp)
                                        .clip(CircleShape)
                                        .background(AniColors.Accent)
                                        .padding(horizontal = 4.dp, vertical = 0.5.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (item.badgeCount > 9) "9+" else item.badgeCount.toString(),
                                        color = AniColors.OnAccent,
                                        fontSize = 8.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = item.label,
                            color = itemColor,
                            fontSize = 10.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

private fun formatUpdateBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return if (mb >= 1024.0) "%.2f GB".format(java.util.Locale.US, mb / 1024.0)
    else "%.1f MB".format(java.util.Locale.US, mb)
}
