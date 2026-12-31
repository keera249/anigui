package com.anigui.app.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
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
import com.anigui.app.state.SocialBannerAlert
import com.anigui.app.state.UiState

@Composable
fun EmaRoot(
    vm: AppViewModel,
    onPickAvatarPhoto: (String) -> Unit,
    onPickSubtitleFile: () -> Unit,
    onPickDownloadFolder: () -> Unit,
    onRequestStorageAccess: () -> Unit,
    onRequestNotificationPermission: () -> Unit = {},
    isInPipMode: Boolean = false,
    onEnterPip: (() -> Unit)? = null
) {
    val ui by vm.ui.collectAsState()
    val activeJobs by vm.downloadManager.activeJobs.collectAsState()
    val savedDownloads by vm.downloadManager.savedDownloads.collectAsState()
    val rollingBuffers by vm.downloadManager.rollingBuffers.collectAsState()

    val strings = remember(ui.settings.language) { stringsFor(ui.settings.language) }
    val layoutDir = if (ui.settings.language == AppLanguage.Arabic) LayoutDirection.Rtl else LayoutDirection.Ltr
    val activity = LocalContext.current as? Activity
    var lastRootBackPressMs by remember { mutableLongStateOf(0L) }

    EmaTheme(
        appTheme = ui.activeTheme,
        liquidGlassEnabled = ui.liquidGlassEnabled
    ) {
        val navBarInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val hasMiniPlayer = ui.activeSession != null && ui.miniPlayerActive && ui.currentTab != NavTab.NowPlaying
        val hasToast = !(ui.errorToast ?: ui.infoToast).isNullOrBlank()
        val floatingBottomPad = navBarInset + 104.dp +
            (if (hasMiniPlayer) 68.dp else 0.dp) +
            (if (hasToast) 48.dp else 0.dp)
        val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        CompositionLocalProvider(
            LocalStrings provides strings,
            LocalLayoutDirection provides layoutDir,
            LocalFloatingNavBottomPadding provides floatingBottomPad,
            LocalScrollPositionStore provides vm.scrollPositionStore
        ) {
            var introRevealProgress by remember { mutableFloatStateOf(if (ui.showLaunchIntro) 0f else 1f) }
            val postLoginReveal = remember { Animatable(1f) }
            var previousProfileId by remember { mutableStateOf(ui.activeProfile?.id) }
            LaunchedEffect(ui.activeProfile?.id) {
                val currentId = ui.activeProfile?.id
                if (previousProfileId == null && currentId != null) {
                    postLoginReveal.snapTo(0f)
                    postLoginReveal.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing)
                    )
                } else if (currentId == null) {
                    postLoginReveal.snapTo(1f)
                }
                previousProfileId = currentId
            }
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val launchScale = if (ui.showLaunchIntro) 0.975f + 0.025f * introRevealProgress else 1f
                            val loginProgress = if (ui.activeProfile != null) postLoginReveal.value else 1f
                            val loginScale = 0.965f + 0.035f * easeOutCubic(loginProgress)
                            scaleX = launchScale * loginScale
                            scaleY = launchScale * loginScale
                            alpha = if (ui.activeProfile != null) 0.15f + 0.85f * loginProgress else 1f
                        }
                ) {
            if (ui.activeProfile == null) {
                LiquidGlassBackdrop(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .navigationBarsPadding()
                            .imePadding()
                    ) {
                        LoginGateScreen(
                            ui = ui,
                            onToggleLanguage = { vm.toggleLanguage() },
                            onClearError = { vm.clearLoginError() },
                            onSubmitCredentials = { u, p, rem -> vm.submitLoginCredentials(u, p, rem) }
                        )
                    }
                }
            } else {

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

            val inFullscreenPlayer = ui.currentTab == NavTab.NowPlaying &&
                ui.activeSession != null &&
                (ui.isPlayerFullscreen || isInPipMode)
            var moreMenuOpen by remember { mutableStateOf(false) }
            BackHandler(enabled = moreMenuOpen) {
                moreMenuOpen = false
            }
            val activeDlCount = activeJobs.count {
                it.status == DownloadStatus.Downloading ||
                    it.status == DownloadStatus.Queued ||
                    it.status == DownloadStatus.Muxing
            }
            val isAdmin = ui.activeProfile?.isAdmin == true

            val glassOn = LocalLiquidGlassEnabled.current
            LiquidGlassBackdrop(modifier = Modifier.fillMaxSize()) {
            Scaffold(
                containerColor = if (glassOn) Color.Transparent else AniColors.BgCanvas,
                topBar = {
                    if (!inFullscreenPlayer) {
                        Box(modifier = Modifier.fillMaxWidth()) {
                            if (glassOn) {
                                FrostedChromeBackdrop(
                                    shape = RectangleShape,
                                    modifier = Modifier.matchParentSize()
                                )
                            }
                            val topBarGlassFill = if (LocalAppTheme.current.isOledBlack) Color(0xB80A0A0D) else Color(0x9E0F1420)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(if (glassOn) topBarGlassFill else AniColors.BgSurface)
                                    .statusBarsPadding()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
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
                                        val searchPillShape = RoundedCornerShape(AniRadii.Card)
                                        Row(
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 42.dp)
                                                .liquidGlassSurface(
                                                    tier = GlassTier.Chip,
                                                    shape = searchPillShape,
                                                    solidFill = AniColors.ExtremeBg,
                                                    solidBorder = AniColors.BorderStrong
                                                )
                                                .padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier.weight(1f),
                                                contentAlignment = Alignment.CenterStart
                                            ) {
                                                if (ui.searchQuery.isEmpty()) {
                                                    Text(
                                                        strings.searchPlaceholder,
                                                        color = AniColors.TextMuted,
                                                        fontSize = 13.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                BasicTextField(
                                                    value = ui.searchQuery,
                                                    onValueChange = { vm.onSearchQueryChanged(it) },
                                                    singleLine = true,
                                                    textStyle = TextStyle(
                                                        color = AniColors.TextPrimary,
                                                        fontSize = 13.5.sp
                                                    ),
                                                    cursorBrush = SolidColor(AniColors.Accent),
                                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                                    keyboardActions = KeyboardActions(
                                                        onSearch = {
                                                            focusManager.clearFocus(force = true)
                                                            vm.executeSearch()
                                                        }
                                                    ),
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                            }
                                            if (ui.searchQuery.isNotEmpty()) {
                                                IconButton(onClick = { vm.onSearchQueryChanged("") }, modifier = Modifier.size(28.dp)) {
                                                    Icon(Icons.Rounded.Close, null, tint = AniColors.TextSecondary, modifier = Modifier.size(16.dp))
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

                                    // Friends & Inbox Icon + Unread Badge Dot
                                    if (ui.syncServerUrl.isNotBlank()) {
                                        val socialBadgeCount = ui.unreadRecommendationsCount + ui.pendingFriendRequestsCount + ui.pendingWatchInvitesCount
                                        Box(contentAlignment = Alignment.TopEnd) {
                                            IconButton(
                                                onClick = {
                                                    focusManager.clearFocus(force = true)
                                                    vm.openFriendsScreen()
                                                },
                                                modifier = Modifier.size(34.dp)
                                            ) {
                                                Icon(
                                                    Icons.Rounded.Inbox,
                                                    contentDescription = strings.friendsAndInbox,
                                                    tint = if (ui.currentTab == NavTab.Friends) AniColors.AccentHover else AniColors.TextPrimary,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                            if (socialBadgeCount > 0) {
                                                Box(
                                                    modifier = Modifier
                                                        .padding(top = 5.dp, end = 5.dp)
                                                        .size(9.dp)
                                                        .clip(CircleShape)
                                                        .background(AniColors.Accent)
                                                        .border(1.2.dp, AniColors.BgSurface, CircleShape)
                                                )
                                            }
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
                                                vm.navigate(NavTab.Profile)
                                            }
                                        )
                                    }

                                    // Overflow / More Drawer Trigger
                                    IconButton(
                                        onClick = { moreMenuOpen = !moreMenuOpen },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(Icons.Rounded.Menu, null, tint = AniColors.TextPrimary)
                                    }
                                }

                            // Autocomplete Dropdown (only rendered on Search / Home tabs)
                            if (showSearchHeader && ui.showAutocomplete && ui.autocompleteResults.isNotEmpty()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                        .liquidGlassSurface(
                                            tier = GlassTier.Modal,
                                            shape = RoundedCornerShape(AniRadii.Card),
                                            solidFill = AniColors.BgElevated,
                                            solidBorder = AniColors.BorderStrong
                                        )
                                        .padding(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    ui.autocompleteResults.forEach { item ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(8.dp))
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
                                                val metaPrefix = listOfNotNull(
                                                    item.format.takeIf { it.isNotBlank() },
                                                    item.seasonYear?.toString()
                                                ).joinToString(" · ")
                                                if (metaPrefix.isNotBlank() || item.averageScore != null) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                    ) {
                                                        if (metaPrefix.isNotBlank()) {
                                                            Text(metaPrefix, color = AniColors.TextSecondary, fontSize = 11.sp)
                                                        }
                                                        if (metaPrefix.isNotBlank() && item.averageScore != null) {
                                                            Text("·", color = AniColors.TextSecondary, fontSize = 11.sp)
                                                        }
                                                        item.averageScore?.let { score ->
                                                            Icon(
                                                                Icons.Rounded.Star,
                                                                contentDescription = null,
                                                                tint = AniColors.BadgeWarn,
                                                                modifier = Modifier.size(11.dp)
                                                            )
                                                            Text("$score%", color = AniColors.TextSecondary, fontSize = 11.sp)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            HorizontalDivider(
                                thickness = 0.8.dp,
                                color = if (glassOn) Color.White.copy(alpha = 0.12f) else AniColors.BorderSubtle
                            )
                        }
                        }
                    }
                }
            ) { padding ->
                Box(
                    modifier = if (inFullscreenPlayer) {
                        Modifier.fillMaxSize()
                    } else {
                        Modifier
                            .fillMaxSize()
                            .padding(top = padding.calculateTopPadding())
                            .imePadding()
                    }
                ) {
                    val motionEnabled = LocalLiquidGlassMotionEnabled.current
                    if (ui.currentTab == NavTab.NowPlaying) {
                        val sess = ui.activeSession
                        if (sess != null) {
                            NowPlayingScreen(
                                session = sess,
                                settings = ui.settings,
                                isFullscreen = ui.isPlayerFullscreen || isInPipMode,
                                isInPipMode = isInPipMode,
                                onEnterPip = onEnterPip,
                                onUpdateSettings = { vm.saveSettings(it) },
                                onToggleFullscreen = { vm.setPlayerFullscreen(!ui.isPlayerFullscreen) },
                                onBack = {
                                    vm.navigateBackOneStep()
                                },
                                onPrevEpisode = { vm.switchSessionEpisode(-1) },
                                onNextEpisode = { vm.switchSessionEpisode(1) },
                                onSelectEpisode = { ep -> vm.selectSessionEpisode(ep) },
                                onSelectCandidate = { vm.selectStreamCandidate(it) },
                                onRetryPlayback = { vm.retryActiveSessionPlayback() },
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
                                onForceAutoTranslate = { vm.forceAutoTranslateEnglish() },
                                onToggleHideFiller = { vm.toggleHideFiller(sess.anime.anilistId) },
                                watchPartyRoom = ui.watchPartyRoom,
                                isWatchPartyHost = ui.isWatchPartyHost,
                                canControlWatchParty = ui.canControlWatchParty,
                                watchPartyBusy = ui.watchPartyBusy,
                                watchPartySendingInvites = ui.watchPartySendingInvites,
                                watchPartyToast = ui.watchPartyToast,
                                friends = ui.friends,
                                onSendWatchPartyInvites = { ids, onDone ->
                                    vm.sendWatchPartyInvites(ids, onDone)
                                },
                                onToggleAllowGuestsControl = { allow ->
                                    vm.toggleWatchPartyGuestsControl(allow)
                                },
                                onSendWaitPing = { vm.sendWatchPartyWaitPing() },
                                onLeaveWatchParty = { vm.leaveWatchParty() },
                                onLocalWatchPartyStateChanged = { playing, posSec ->
                                    vm.onLocalWatchPartyPlaybackChange(playing, posSec)
                                },
                                onOpenFriends = {
                                    vm.setPlayerFullscreen(false)
                                    vm.openFriendsScreen()
                                },
                                onRefreshFriends = {
                                    vm.refreshSocialInbox(silent = true)
                                },
                                onSaveBookmark = { tsSec, note, thumbTempId ->
                                    vm.saveTimestampBookmark(sess.anime, sess.episode, tsSec, note, thumbTempId)
                                }
                            )
                        } else {
                            vm.navigate(NavTab.Home)
                        }
                    } else {
                    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                    val density = LocalDensity.current
                    val exitSlidePx = with(density) { 24.dp.roundToPx() }
                    val enterSlidePx = with(density) { 28.dp.roundToPx() }
                    AnimatedContent(
                        targetState = ui.currentTab,
                        transitionSpec = {
                            liquidGlassDirectionalScreenTransition(
                                motionEnabled = motionEnabled,
                                direction = screenTransitionDirection(initialState, targetState),
                                isRtl = isRtl,
                                exitSlidePx = exitSlidePx,
                                enterSlidePx = enterSlidePx
                            )
                        },
                        label = "global_screen_transition"
                    ) { activeTab ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clipToBounds()
                            .background(if (transition.isRunning) AniColors.BgCanvas else Color.Transparent)
                    ) {
                    when (activeTab) {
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
                            onPlayLatest = { vm.playEpisode(it.anime, it.latestEp) },
                            onSeeAllUpcoming = { vm.openUpcomingScreen() }
                        )
                        NavTab.Search -> SearchDiscoverScreen(
                            ui = ui,
                            onSelectMediaFilter = { vm.setMediaFilter(it) },
                            onUpdateFilters = { transform -> vm.updateSearchFilters(350L, transform) },
                            onClearFiltersSearchTitleOnly = { vm.clearFiltersSearchTitleOnly() },
                            onResetAllFilters = { vm.resetAllSearchFilters() },
                            onLoadMoreFiltered = { vm.loadMoreFilteredDiscover() },
                            onBackFromGenre = { vm.navigateBackOneStep() },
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
                            onResolveRange = { spec, avail -> vm.resolveEpisodeSelection(spec, avail) },
                            onShareMedia = { vm.openShareSheet(it) },
                            onStartWatchParty = { a, ep -> vm.openWatchPartyLaunchSheet(a, ep, ui.detailsEpisodes) },
                            onClickGenre = { kind, genre -> vm.openGenreDiscover(kind, genre) },
                            onToggleHideFiller = { vm.toggleHideFiller(it) },
                            onSetEpisodesWatched = { a, eps, watched -> vm.setEpisodesWatched(a, eps, watched) },
                            onMarkAllPreviousWatched = { a, ep, list -> vm.markAllPreviousWatched(a, ep, list) }
                        )
                        NavTab.Friends -> FriendsScreen(
                            ui = ui,
                            onRefresh = { vm.refreshSocialInbox() },
                            onMarkAllRead = { vm.markAllRecommendationsRead() },
                            onOpenDetails = { vm.openRecommendationDetails(it) },
                            onAddToList = { rec, lid -> vm.addRecommendationToList(rec, lid) },
                            onDeleteRecommendation = { vm.deleteRecommendation(it) },
                            onSendFriendRequest = { u, done -> vm.sendFriendRequest(u, done) },
                            onRespondRequest = { fid, acc -> vm.respondFriendRequest(fid, acc) },
                            onRemoveFriend = { vm.removeFriend(it) },
                            onJoinWatchInvite = { vm.joinWatchPartyFromInvite(it) },
                            onDismissWatchInvite = { vm.dismissWatchPartyInvite(it.id, it.roomId) },
                            onJoinWatchCode = { vm.joinWatchPartyByCode(it) },
                            onSelectSubTab = { vm.setFriendsSubTab(it) },
                            onOpenFriendLibrary = { vm.openFriendLibrary(it) },
                            onCloseFriendLibrary = { vm.closeFriendLibrary() },
                            onRefreshFriendLibrary = { vm.refreshViewingFriendLibrary() },
                            onSelectFriendLibraryMode = { vm.setFriendLibraryMode(it) },
                            onSelectFriendLibraryList = { vm.setFriendLibrarySelectedList(it) },
                            onSelectFriendLibraryCollection = { vm.setFriendLibrarySelectedCollection(it) },
                            onSelectFriendCollectionDetail = { vm.setFriendCollectionDetail(it) },
                            onOpenFriendAnimeDetails = { vm.openAnimeDetails(it, NavTab.Friends) },
                            onMoveFriendAnimeToMyList = { a, lid -> vm.setStatusList(a, lid) },
                            onSendQuickRecommend = { friend, anime, note ->
                                vm.sendMediaRecommendation(anime, listOf(friend.id), note)
                            },
                            onShowToast = { vm.showToastInfo(it) }
                        )
                        NavTab.Lists -> ListsScreen(
                            ui = ui,
                            onSelectList = { vm.setSelectedStatusList(it) },
                            onCreateList = { vm.createStatusList(it) },
                            onRenameList = { id, n -> vm.renameStatusList(id, n) },
                            onDeleteList = { vm.deleteStatusList(it) },
                            onMoveAnime = { a, lid -> vm.setStatusList(a, lid) },
                            onOpenDetails = { vm.openAnimeDetails(it, NavTab.Lists) },
                            onOpenUpcoming = { vm.openUpcomingScreen() }
                        )
                        NavTab.Collections -> CollectionsScreen(
                            ui = ui,
                            onSelectCollection = { vm.setSelectedCollection(it) },
                            onCreateCollection = { vm.createCollection(it) },
                            onRenameCollection = { id, n -> vm.renameCollection(id, n) },
                            onDeleteCollection = { vm.deleteCollection(it) },
                            onRemoveFromCollection = { a, cid -> vm.toggleCollection(a, cid) },
                            onOpenDetails = { vm.openAnimeDetails(it, NavTab.Collections) }
                        )
                        NavTab.Downloads -> DownloadsScreen(
                            activeJobs = activeJobs,
                            savedDownloads = savedDownloads,
                            downloadsRootPath = ui.downloadsPath,
                            catalog = ui.library.catalog,
                            selectedFolderKey = ui.selectedDownloadFolderKey,
                            viewMode = ui.settings.downloadsViewMode,
                            onSelectViewMode = { vm.setDownloadsViewMode(it) },
                            onOpenFolder = { vm.openDownloadFolder(it) },
                            onCloseFolder = { vm.closeDownloadFolder() },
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
                            onDeleteSavedBatch = { vm.downloadManager.deleteSavedDownloads(it) },
                            onDeleteFolder = { folderPath, items ->
                                vm.downloadManager.deleteDownloadFolder(folderPath, items)
                            },
                            autoCleanEnabled = ui.settings.autoCleanDownloads,
                            onToggleAutoClean = { enabled ->
                                vm.saveSettings(ui.settings.copy(autoCleanDownloads = enabled))
                            },
                            smartRollingEnabled = ui.settings.smartRollingDownloads,
                            smartRollingWifiOnly = ui.settings.smartRollingWifiOnly,
                            rollingBuffers = rollingBuffers,
                            onToggleSmartRolling = { enabled ->
                                vm.saveSettings(ui.settings.copy(smartRollingDownloads = enabled))
                            },
                            onToggleSmartRollingWifiOnly = { wifiOnly ->
                                vm.saveSettings(ui.settings.copy(smartRollingWifiOnly = wifiOnly))
                            },
                            onCleanCompletedNow = { vm.cleanCompletedDownloadsNow() },
                            onTogglePinned = { vm.toggleDownloadPinned(it) }
                        )
                        NavTab.Schedule -> ScheduleScreen(
                            ui = ui,
                            onSearchSchedule = { vm.lookupSchedule(it) }
                        )
                        NavTab.Upcoming -> UpcomingFullScreen(
                            ui = ui,
                            onBack = { vm.navigateBackOneStep() },
                            onOpenDetails = { vm.openAnimeDetails(it, NavTab.Upcoming) }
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
                            onDeleteUser = { vm.adminDeleteUser(it) },
                            onOpenDetails = { vm.openAnimeDetails(it, activeTab) },
                            onPlayBookmark = { vm.playBookmark(it) },
                            onUpdateBookmarkNote = { id, note -> vm.updateTimestampBookmarkNote(id, note) },
                            onDeleteBookmark = { vm.deleteTimestampBookmark(it) }
                        )
                        NavTab.Profile -> ProfileScreen(
                            ui = ui,
                            onPickPhoto = onPickAvatarPhoto,
                            onSetAvatar = { id, av -> vm.setProfileAvatar(id, av) },
                            onChangeOwnPin = { cur, next, conf, onDone -> vm.changeOwnPin(cur, next, conf, onDone) },
                            onSetListVisibleToFriends = { id, vis -> vm.setListVisibleToFriends(id, vis) },
                            onSetCollectionVisibleToFriends = { id, vis -> vm.setCollectionVisibleToFriends(id, vis) },
                            onSetAllLibraryVisibleToFriends = { vis -> vm.setAllLibraryVisibleToFriends(vis) },
                            onSetProfileLocked = { locked -> vm.setProfileLocked(locked) },
                            onOpenDetails = { vm.openAnimeDetails(it, activeTab) },
                            onPlayBookmark = { vm.playBookmark(it) },
                            onUpdateBookmarkNote = { id, note -> vm.updateTimestampBookmarkNote(id, note) },
                            onDeleteBookmark = { vm.deleteTimestampBookmark(it) },
                            onOpenSettings = { vm.navigate(NavTab.Settings) },
                            onLogout = { vm.logout() }
                        )
                        NavTab.Settings -> SettingsScreen(
                            ui = ui,
                            savedDownloadsCount = savedDownloads.size,
                            savedDownloadsBytes = savedDownloads.sumOf { it.fileSizeBytes },
                            onCheckUpdates = { vm.checkForAppUpdates(manual = true) },
                            onSaveSettings = { vm.saveSettings(it) },
                            onSelectTheme = { vm.selectAppTheme(it) },
                            onToggleLiquidGlass = { vm.setLiquidGlassEnabled(it) },
                            onToggleLauncherIcon = { vm.setLauncherIconFollowsTheme(it) },
                            onSaveDownloadDir = { vm.setCustomDownloadDir(it) },
                            onBrowseDownloadFolder = onPickDownloadFolder,
                            onResetDownloadFolder = { vm.resetDownloadDir() },
                            onGrantStorageAccess = onRequestStorageAccess,
                            onConnectSync = { vm.refreshProfilesFromServer(it) },
                            onSyncNow = { vm.syncNow(false) },
                            onPushUsers = { vm.adminPushUsersToServer() },
                            onPickSubtitleToTranslate = onPickSubtitleFile,
                            onPublishBroadcast = { title, body, label, url, done ->
                                vm.adminPublishBroadcast(title, body, label, url, done)
                            },
                            onClearBroadcast = { vm.adminClearBroadcast() }
                        )
                        NavTab.NowPlaying -> Unit
                    }
                    }
                    }
                    }

                    // Subtle In-App Watch Party Invite Banner (auto-dismiss after 3s, swipe-to-dismiss)
                    val bannerInvite = ui.watchPartyBannerInvite
                    val showWatchInviteBanner = !inFullscreenPlayer && bannerInvite != null && ui.watchPartyRoom?.roomId != bannerInvite.roomId
                    AutoDismissTopBanner(
                        bannerKey = bannerInvite?.id ?: -1L,
                        visible = showWatchInviteBanner,
                        onDismiss = { vm.dismissWatchPartyBanner() },
                        modifier = Modifier.align(Alignment.TopCenter)
                    ) {
                        if (bannerInvite != null) {
                            val bannerShape = RoundedCornerShape(AniRadii.Card)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                                    .liquidGlassSurface(
                                        tier = GlassTier.Modal,
                                        shape = bannerShape,
                                        accentBorder = AniColors.Accent.copy(alpha = 0.75f),
                                        solidFill = Color(0xF2121724),
                                        solidBorder = AniColors.Accent
                                    )
                                    .clickable { vm.joinWatchPartyFromInvite(bannerInvite) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    AvatarCircle(
                                        avatar = bannerInvite.senderAvatar,
                                        name = bannerInvite.senderName,
                                        isAdmin = false,
                                        size = 30.dp
                                    )
                                    Text(
                                        text = "«${bannerInvite.senderName} ${strings.watchPartyInvitesYouToWatch} ${bannerInvite.title}»",
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = { vm.dismissWatchPartyBanner() },
                                        modifier = Modifier.size(24.dp)
                                    ) {
                                        Icon(Icons.Rounded.Close, null, tint = AniColors.TextSecondary, modifier = Modifier.size(16.dp))
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        shape = AniButtonShape,
                                        onClick = { vm.joinWatchPartyFromInvite(bannerInvite) },
                                        enabled = !ui.watchPartyBusy,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = AniColors.Accent,
                                            contentColor = AniColors.OnAccent
                                        ),
                                        modifier = Modifier.weight(1f).height(34.dp)
                                    ) {
                                        Text(strings.watchPartyJoinNow, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        shape = AniButtonShape,
                                        onClick = { vm.dismissWatchPartyInvite(bannerInvite.id, bannerInvite.roomId) },
                                        modifier = Modifier.weight(0.75f).height(34.dp)
                                    ) {
                                        Text(strings.watchPartyIgnore, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }

                    // In-App Social Notification Banner (Friend Request / Accepted / Recommendation — auto-dismiss after 3s, swipe-to-dismiss)
                    val socialBanner = ui.socialNotificationBanner
                    val showSocialBanner = !inFullscreenPlayer && !showWatchInviteBanner && socialBanner != null
                    val socialBannerKey = when (socialBanner) {
                        is SocialBannerAlert.FriendRequest -> "fr:${socialBanner.request.friendshipId}"
                        is SocialBannerAlert.FriendAccepted -> "fa:${socialBanner.friend.id}"
                        is SocialBannerAlert.Recommendation -> "rec:${socialBanner.recommendation.id}"
                        null -> "none"
                    }
                    AutoDismissTopBanner(
                        bannerKey = socialBannerKey,
                        visible = showSocialBanner,
                        onDismiss = { vm.dismissSocialNotificationBanner() },
                        modifier = Modifier.align(Alignment.TopCenter)
                    ) {
                        if (socialBanner != null) {
                            val socialShape = RoundedCornerShape(AniRadii.Card)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                                    .liquidGlassSurface(
                                        tier = GlassTier.Modal,
                                        shape = socialShape,
                                        accentBorder = AniColors.Accent.copy(alpha = 0.75f),
                                        solidFill = Color(0xF2121724),
                                        solidBorder = AniColors.Accent
                                    )
                                    .clickable {
                                        when (socialBanner) {
                                            is SocialBannerAlert.FriendRequest -> vm.openFriendsSubTabFromBanner(1)
                                            is SocialBannerAlert.FriendAccepted -> vm.openFriendsSubTabFromBanner(1)
                                            is SocialBannerAlert.Recommendation -> vm.openRecommendationFromBanner(socialBanner.recommendation)
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                when (socialBanner) {
                                    is SocialBannerAlert.FriendRequest -> {
                                        val req = socialBanner.request
                                        val sender = req.name.ifBlank { req.userId }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            AvatarCircle(
                                                avatar = req.avatar,
                                                name = sender,
                                                isAdmin = false,
                                                size = 30.dp
                                            )
                                            Text(
                                                text = String.format(
                                                    if (strings.isArabic) java.util.Locale("ar") else java.util.Locale.US,
                                                    strings.notifSocialFriendReqBody,
                                                    sender
                                                ),
                                                color = Color.White,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            IconButton(
                                                onClick = { vm.dismissSocialNotificationBanner() },
                                                modifier = Modifier.size(24.dp)
                                            ) {
                                                Icon(Icons.Rounded.Close, null, tint = AniColors.TextSecondary, modifier = Modifier.size(16.dp))
                                            }
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Button(
                                                shape = AniButtonShape,
                                                onClick = { vm.acceptFriendRequestFromBanner(req) },
                                                enabled = !ui.socialActionBusy,
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = AniColors.Accent,
                                                    contentColor = AniColors.OnAccent
                                                ),
                                                modifier = Modifier.weight(1f).height(34.dp)
                                            ) {
                                                Text(strings.accept, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
                                            }
                                            OutlinedButton(
                                                shape = AniButtonShape,
                                                onClick = { vm.openFriendsSubTabFromBanner(1) },
                                                modifier = Modifier.weight(0.75f).height(34.dp)
                                            ) {
                                                Text(strings.socialBannerView, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                            }
                                        }
                                    }
                                    is SocialBannerAlert.FriendAccepted -> {
                                        val friend = socialBanner.friend
                                        val name = friend.name.ifBlank { friend.id }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            AvatarCircle(
                                                avatar = friend.avatar,
                                                name = name,
                                                isAdmin = false,
                                                size = 30.dp
                                            )
                                            Text(
                                                text = String.format(
                                                    if (strings.isArabic) java.util.Locale("ar") else java.util.Locale.US,
                                                    strings.notifSocialFriendAcceptedBody,
                                                    name
                                                ),
                                                color = Color.White,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            IconButton(
                                                onClick = { vm.dismissSocialNotificationBanner() },
                                                modifier = Modifier.size(24.dp)
                                            ) {
                                                Icon(Icons.Rounded.Close, null, tint = AniColors.TextSecondary, modifier = Modifier.size(16.dp))
                                            }
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Button(
                                                shape = AniButtonShape,
                                                onClick = { vm.openFriendsSubTabFromBanner(1) },
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = AniColors.Accent,
                                                    contentColor = AniColors.OnAccent
                                                ),
                                                modifier = Modifier.weight(1f).height(34.dp)
                                            ) {
                                                Text(strings.socialBannerView, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
                                            }
                                            OutlinedButton(
                                                shape = AniButtonShape,
                                                onClick = { vm.dismissSocialNotificationBanner() },
                                                modifier = Modifier.weight(0.75f).height(34.dp)
                                            ) {
                                                Text(strings.watchPartyIgnore, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                            }
                                        }
                                    }
                                    is SocialBannerAlert.Recommendation -> {
                                        val rec = socialBanner.recommendation
                                        val sender = rec.senderName.ifBlank { rec.senderId }
                                        val kindLabel = when {
                                            rec.mediaType.equals("movie", ignoreCase = true) || rec.mediaId.startsWith("mv_") -> strings.notifSocialKindMovie
                                            rec.mediaType.equals("series", ignoreCase = true) || rec.mediaId.startsWith("tv_") -> strings.notifSocialKindSeries
                                            else -> strings.notifSocialKindAnime
                                        }
                                        val loc = if (strings.isArabic) java.util.Locale("ar") else java.util.Locale.US
                                        val headline = String.format(loc, strings.notifSocialRecommendTitle, sender, kindLabel)
                                        val detailLine = if (rec.note.isNotBlank()) "${rec.title} — ${rec.note.trim()}" else rec.title
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            AvatarCircle(
                                                avatar = rec.senderAvatar,
                                                name = sender,
                                                isAdmin = false,
                                                size = 30.dp
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = headline,
                                                    color = Color.White,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 13.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = detailLine,
                                                    color = AniColors.TextSecondary,
                                                    fontSize = 12.sp,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            IconButton(
                                                onClick = { vm.dismissSocialNotificationBanner() },
                                                modifier = Modifier.size(24.dp)
                                            ) {
                                                Icon(Icons.Rounded.Close, null, tint = AniColors.TextSecondary, modifier = Modifier.size(16.dp))
                                            }
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Button(
                                                shape = AniButtonShape,
                                                onClick = { vm.openRecommendationFromBanner(rec) },
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = AniColors.Accent,
                                                    contentColor = AniColors.OnAccent
                                                ),
                                                modifier = Modifier.weight(1f).height(34.dp)
                                            ) {
                                                Text(strings.socialBannerOpen, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
                                            }
                                            OutlinedButton(
                                                shape = AniButtonShape,
                                                onClick = { vm.openFriendsSubTabFromBanner(0) },
                                                modifier = Modifier.weight(0.75f).height(34.dp)
                                            ) {
                                                Text(strings.inboxTab, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (!inFullscreenPlayer && !imeVisible) {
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
                                val toastShape = RoundedCornerShape(AniRadii.Card)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp)
                                        .liquidGlassSurface(
                                            tier = GlassTier.Modal,
                                            shape = toastShape,
                                            accentBorder = if (isErr) AniColors.Accent else null,
                                            solidFill = if (isErr) AniColors.AccentSubtle else Color(0xEB181A20),
                                            solidBorder = if (isErr) AniColors.Accent else AniColors.BorderSubtle
                                        )
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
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
                                    if (isErr && ui.canRetryPlayback) {
                                        Text(
                                            strings.retryPlayback,
                                            color = AniColors.OnAccent,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 11.sp,
                                            modifier = Modifier
                                                .padding(start = 8.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(AniColors.Accent)
                                                .clickable { vm.retryLastPlayback() }
                                                .padding(horizontal = 9.dp, vertical = 4.dp)
                                        )
                                    }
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
                                val miniShape = RoundedCornerShape(AniRadii.Modal)
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp)
                                        .shadow(12.dp, miniShape)
                                ) {
                                    if (glassOn) {
                                        FrostedChromeBackdrop(
                                            shape = miniShape,
                                            modifier = Modifier.matchParentSize()
                                        )
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .liquidGlassSurface(
                                                tier = GlassTier.Chrome,
                                                shape = miniShape,
                                                accentBorder = AniColors.Accent.copy(alpha = 0.55f),
                                                solidFill = Color(0xEB181A20),
                                                solidBorder = AniColors.Accent.copy(alpha = 0.55f)
                                            )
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
                                            Text(miniEpLabel, color = AniColors.AccentHover, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                                            Icon(Icons.Rounded.Close, null, tint = AniColors.TextSecondary)
                                        }
                                    }
                                }
                            }

                            // Floating Pill-Shaped Bottom Navigation Dock (hidden on Watch screen so nothing is overlapped)
                            if (ui.currentTab != NavTab.NowPlaying) {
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
            }
            BurgerMenuOverlay(
                visible = moreMenuOpen,
                currentTab = ui.currentTab,
                glassOn = glassOn,
                layoutDir = layoutDir,
                strings = strings,
                profileName = ui.activeProfile?.name ?: "",
                isAdmin = isAdmin,
                socialBadgeCount = ui.unreadRecommendationsCount + ui.pendingFriendRequestsCount + ui.pendingWatchInvitesCount,
                showFriendsEntry = ui.syncServerUrl.isNotBlank(),
                onDismiss = { moreMenuOpen = false },
                onNavigateProfile = { moreMenuOpen = false; vm.navigate(NavTab.Profile) },
                onNavigateFriends = { moreMenuOpen = false; vm.openFriendsScreen() },
                onNavigateUsers = { moreMenuOpen = false; vm.navigate(NavTab.Users) },
                onNavigateSettings = { moreMenuOpen = false; vm.navigate(NavTab.Settings) },
                onToggleLanguage = { moreMenuOpen = false; vm.toggleLanguage() },
                onLogout = { moreMenuOpen = false; vm.logout() }
            )
            }

            // Quick Share Recommendation Bottom Sheet
            ShareRecommendationBottomSheet(
                anime = ui.shareTargetAnime,
                friends = ui.friends,
                sending = ui.shareSending,
                onDismiss = { vm.closeShareSheet() },
                onOpenFriends = {
                    vm.closeShareSheet()
                    vm.openFriendsScreen()
                },
                onSend = { anime, receiverIds, note ->
                    vm.sendMediaRecommendation(anime, receiverIds, note)
                }
            )

            // Watch Party Pre-Launch Friend-Picker / Room Code Bottom Sheet
            WatchPartyLaunchBottomSheet(
                target = ui.watchPartyLaunchTarget,
                friends = ui.friends,
                busy = ui.watchPartyBusy,
                onDismiss = { vm.closeWatchPartyLaunchSheet() },
                onOpenFriends = {
                    vm.closeWatchPartyLaunchSheet()
                    vm.openFriendsScreen()
                },
                onConfirmLaunch = { receiverIds ->
                    vm.confirmLaunchWatchParty(receiverIds)
                },
                onJoinByCode = { code ->
                    vm.joinWatchPartyByCode(code)
                }
            )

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
            if (!ui.showLaunchIntro) {
                val updateInfo = ui.availableUpdate
                val showUpdateModal = updateInfo != null && (!ui.updateDismissed || ui.updateDownloading)
                val broadcast = ui.activeBroadcast
                val showBroadcastModal = !showUpdateModal &&
                    ui.activeProfile != null &&
                    broadcast != null &&
                    broadcast.id > ui.dismissedBroadcastId

                if (showUpdateModal && updateInfo != null) {
                    AppUpdateModalDialog(
                        info = updateInfo,
                        ui = ui,
                        onUpdateNow = { vm.startAppSelfUpdate() },
                        onDismiss = { vm.dismissUpdateBanner() }
                    )
                } else if (showBroadcastModal && broadcast != null) {
                    BroadcastModalDialog(
                        broadcast = broadcast,
                        onDismiss = { vm.dismissActiveBroadcast() }
                    )
                }
            }
            if (ui.showLaunchIntro) {
                AppLaunchIntroOverlay(
                    theme = ui.activeTheme,
                    glassOn = ui.liquidGlassEnabled,
                    isArabic = ui.settings.language == AppLanguage.Arabic,
                    onRevealProgress = { introRevealProgress = it },
                    onFinished = {
                        introRevealProgress = 1f
                        vm.dismissLaunchIntro()
                    }
                )
            }
            }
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
            FloatingNavItem(NavTab.Search, strings.navSearch, Icons.Default.Explore),
            FloatingNavItem(NavTab.Lists, strings.lists, Icons.AutoMirrored.Filled.List),
            FloatingNavItem(NavTab.Collections, strings.collections, Icons.Rounded.Bookmark),
            FloatingNavItem(NavTab.Downloads, strings.downloads, Icons.Default.Download, activeDlCount)
        )
    }

    val rawIndex = navItems.indexOfFirst { it.tab == currentTab }
    var lastSelectedIndex by remember { mutableIntStateOf(0) }
    if (rawIndex >= 0) {
        lastSelectedIndex = rawIndex
    }
    val hasActiveTab = rawIndex >= 0

    val dockShape = RoundedCornerShape(AniRadii.NavDock)
    val capsuleShape = RoundedCornerShape(AniRadii.Card)
    val glassOn = LocalLiquidGlassEnabled.current

    val indicatorAlpha by animateFloatAsState(
        targetValue = if (hasActiveTab) 1f else 0f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "navIndicatorAlpha"
    )
    val indicatorTint by animateColorAsState(
        targetValue = if (glassOn) AniColors.Accent.copy(alpha = 0.24f) else AniColors.AccentSoftTint,
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "navIndicatorTint"
    )
    val indicatorBorder by animateColorAsState(
        targetValue = AniColors.Accent.copy(alpha = if (glassOn) 0.55f else 0.40f),
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "navIndicatorBorder"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
            .shadow(
                elevation = 12.dp,
                shape = dockShape,
                ambientColor = Color.Black.copy(alpha = 0.45f),
                spotColor = Color.Black.copy(alpha = 0.60f)
            )
    ) {
        if (glassOn) {
            FrostedChromeBackdrop(
                shape = dockShape,
                modifier = Modifier.matchParentSize()
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(
                    tier = GlassTier.Chrome,
                    shape = dockShape,
                    solidFill = Color(0xEB181A20),
                    solidBorder = Color.White.copy(alpha = 0.12f)
                )
                .padding(horizontal = 6.dp, vertical = 6.dp)
        ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
        ) {
            val tabWidth = maxWidth / navItems.size
            val indicatorOffsetX by animateDpAsState(
                targetValue = tabWidth * lastSelectedIndex,
                animationSpec = spring(
                    dampingRatio = 0.68f,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "navIndicatorOffsetX"
            )

            // Smooth spring-morphing liquid capsule indicator
            if (indicatorAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .offset(x = indicatorOffsetX)
                        .width(tabWidth)
                        .fillMaxHeight()
                        .padding(horizontal = 2.dp, vertical = 1.dp)
                        .graphicsLayer { alpha = indicatorAlpha }
                        .clip(capsuleShape)
                        .background(
                            if (glassOn) {
                                Brush.verticalGradient(
                                    listOf(
                                        AniColors.AccentHover.copy(alpha = 0.26f),
                                        indicatorTint
                                    )
                                )
                            } else {
                                Brush.verticalGradient(listOf(indicatorTint, indicatorTint))
                            }
                        )
                        .border(
                            width = 0.85.dp,
                            color = indicatorBorder,
                            shape = capsuleShape
                        )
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
                        Box(
                            contentAlignment = Alignment.TopEnd,
                            modifier = Modifier.padding(top = 3.dp, end = 4.dp, start = 4.dp)
                        ) {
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
                                        .offset(x = 6.dp, y = (-2).dp)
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
                        Spacer(Modifier.height(1.dp))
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
}

@Composable
private fun BurgerMenuOverlay(
    visible: Boolean,
    currentTab: NavTab,
    glassOn: Boolean,
    layoutDir: LayoutDirection,
    strings: AppStrings,
    profileName: String,
    isAdmin: Boolean,
    socialBadgeCount: Int,
    showFriendsEntry: Boolean,
    onDismiss: () -> Unit,
    onNavigateProfile: () -> Unit,
    onNavigateFriends: () -> Unit,
    onNavigateUsers: () -> Unit,
    onNavigateSettings: () -> Unit,
    onToggleLanguage: () -> Unit,
    onLogout: () -> Unit
) {
    val theme = LocalAppTheme.current
    val menuShape = RoundedCornerShape(AniRadii.Modal)
    val dividerCol = if (glassOn) Color.White.copy(alpha = 0.14f) else AniColors.BorderSubtle

    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(durationMillis = 220, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(durationMillis = 180, easing = FastOutSlowInEasing))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = if (glassOn) 0.56f else 0.46f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss
                    )
            )
        }

        val edgeSign = if (layoutDir == LayoutDirection.Rtl) -1 else 1
        val originX = if (layoutDir == LayoutDirection.Rtl) 0f else 1f
        AnimatedVisibility(
            visible = visible,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 56.dp, start = 14.dp, end = 14.dp),
            enter = slideInHorizontally(
                animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
                initialOffsetX = { w -> edgeSign * (w / 5).coerceAtLeast(32) }
            ) + scaleIn(
                initialScale = 0.93f,
                transformOrigin = TransformOrigin(originX, 0f),
                animationSpec = spring(
                    dampingRatio = 0.85f,
                    stiffness = Spring.StiffnessMediumLow
                )
            ) + fadeIn(tween(durationMillis = 220)),
            exit = slideOutHorizontally(
                animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                targetOffsetX = { w -> edgeSign * (w / 6).coerceAtLeast(24) }
            ) + scaleOut(
                targetScale = 0.94f,
                transformOrigin = TransformOrigin(originX, 0f),
                animationSpec = tween(durationMillis = 190, easing = FastOutSlowInEasing)
            ) + fadeOut(tween(durationMillis = 170))
        ) {
            Box(
                modifier = Modifier
                    .width(276.dp)
                    .shadow(
                        elevation = if (glassOn) 20.dp else 12.dp,
                        shape = menuShape,
                        ambientColor = theme.primaryAccent.copy(alpha = if (glassOn) 0.25f else 0.1f),
                        spotColor = Color.Black.copy(alpha = 0.65f)
                    )
            ) {
                if (glassOn) {
                    FrostedChromeBackdrop(
                        shape = menuShape,
                        modifier = Modifier.matchParentSize()
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                        .liquidGlassSurface(
                            tier = GlassTier.Modal,
                            shape = menuShape,
                            accentBorder = if (glassOn) theme.primaryAccent.copy(alpha = 0.44f) else null,
                            solidFill = AniColors.BgSurface,
                            solidBorder = AniColors.BorderStrong
                        )
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        EmaBrandLogo(size = 28.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                strings.appName,
                                color = AniColors.TextPrimary,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 15.sp
                            )
                            if (profileName.isNotBlank()) {
                                Text(
                                    profileName,
                                    color = AniColors.TextSecondary,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = strings.dismiss, tint = AniColors.TextSecondary, modifier = Modifier.size(18.dp))
                        }
                    }
                    HorizontalDivider(color = dividerCol)
                    Spacer(Modifier.height(2.dp))
                    BurgerMenuItemRow(
                        icon = Icons.Rounded.Person,
                        label = strings.profile,
                        iconTint = AniColors.AccentHover,
                        selected = currentTab == NavTab.Profile,
                        onClick = onNavigateProfile
                    )
                    if (showFriendsEntry) {
                        BurgerMenuItemRow(
                            icon = Icons.Rounded.Inbox,
                            label = strings.friendsAndInbox,
                            iconTint = AniColors.AccentHover,
                            selected = currentTab == NavTab.Friends,
                            badgeCount = socialBadgeCount,
                            onClick = onNavigateFriends
                        )
                    }
                    if (isAdmin) {
                        BurgerMenuItemRow(
                            icon = Icons.Rounded.Group,
                            label = strings.usersAdmin,
                            iconTint = AniColors.AccentHover,
                            selected = currentTab == NavTab.Users,
                            onClick = onNavigateUsers
                        )
                    }
                    BurgerMenuItemRow(
                        icon = Icons.Rounded.Settings,
                        label = strings.settings,
                        iconTint = AniColors.Accent,
                        selected = currentTab == NavTab.Settings,
                        onClick = onNavigateSettings
                    )
                    BurgerMenuItemRow(
                        icon = Icons.Rounded.Language,
                        label = if (strings.isArabic) "English" else "العربية",
                        iconTint = AniColors.TextSecondary,
                        selected = false,
                        onClick = onToggleLanguage
                    )
                    Spacer(Modifier.height(2.dp))
                    HorizontalDivider(color = dividerCol)
                    Spacer(Modifier.height(2.dp))
                    BurgerMenuItemRow(
                        icon = Icons.AutoMirrored.Rounded.Logout,
                        label = strings.switchUser,
                        iconTint = AniColors.ErrorText,
                        labelColor = AniColors.ErrorText,
                        selected = false,
                        onClick = onLogout
                    )
                }
            }
        }
    }
}

@Composable
private fun BurgerMenuItemRow(
    icon: ImageVector,
    label: String,
    iconTint: Color,
    labelColor: Color = AniColors.TextPrimary,
    selected: Boolean,
    badgeCount: Int = 0,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(AniRadii.Tile))
            .background(
                if (selected) AniColors.Accent.copy(alpha = 0.18f) else Color.Transparent
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(20.dp))
        Text(
            text = label,
            color = if (selected) AniColors.AccentHover else labelColor,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            fontSize = 14.sp,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (badgeCount > 0) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(AniColors.Accent)
                    .padding(horizontal = 6.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (badgeCount > 99) "99+" else badgeCount.toString(),
                    color = AniColors.OnAccent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
        } else if (selected) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(AniColors.Accent)
            )
        }
    }
}

@Composable
private fun AutoDismissTopBanner(
    bannerKey: Any,
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    var dragX by remember(bannerKey) { mutableFloatStateOf(0f) }
    var dragY by remember(bannerKey) { mutableFloatStateOf(0f) }
    var isDragging by remember(bannerKey) { mutableStateOf(false) }
    val density = LocalDensity.current
    val dismissUpPx = with(density) { 36.dp.toPx() }
    val dismissSidePx = with(density) { 56.dp.toPx() }

    LaunchedEffect(bannerKey, visible, isDragging) {
        if (visible && !isDragging) {
            delay(3_000L)
            onDismiss()
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(animationSpec = tween(220)) { -it } + fadeIn(tween(220)),
        exit = slideOutVertically(animationSpec = tween(220)) { -it } + fadeOut(tween(220)),
        modifier = modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(dragX.roundToInt(), dragY.roundToInt()) }
                .pointerInput(bannerKey) {
                    detectDragGestures(
                        onDragStart = { isDragging = true },
                        onDragCancel = {
                            isDragging = false
                            dragX = 0f
                            dragY = 0f
                        },
                        onDragEnd = {
                            val shouldDismiss = dragY < -dismissUpPx || abs(dragX) > dismissSidePx
                            isDragging = false
                            if (shouldDismiss) {
                                onDismiss()
                            }
                            dragX = 0f
                            dragY = 0f
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            dragX += dragAmount.x
                            dragY = (dragY + dragAmount.y).coerceAtMost(0f)
                        }
                    )
                }
        ) {
            content()
        }
    }
}
