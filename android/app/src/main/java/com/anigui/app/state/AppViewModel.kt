package com.anigui.app.state

import android.app.Application
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil.Coil
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.anigui.app.BuildConfig
import com.anigui.app.data.*
import com.anigui.app.ui.stringsFor
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

data class LoginLoadingState(
    val profile: PublicProfile,
    val statusText: String,
    val ready: Boolean = false
)

data class DownloadQualityModalState(
    val anime: AnimeSearchResult,
    val episodes: List<String>,
    val probing: Boolean = true,
    val candidates: List<StreamCandidate> = emptyList(),
    val estimatedSizes: Map<Int, Long> = emptyMap(),
    val selectedCandidateIndex: Int = 0,
    val selectedQualityPref: String = "best",
    val error: String? = null
)

data class UiState(
    // Auth & Sync
    val syncServerUrl: String = DEFAULT_SYNC_SERVER_URL,
    val cloudConnected: Boolean = false,
    val profiles: List<PublicProfile> = emptyList(),
    val localAccounts: List<AccountProfile> = emptyList(),
    val loginBusy: Boolean = false,
    val loginLoading: LoginLoadingState? = null,
    val activeProfile: PublicProfile? = null,
    val activePinHash: String = "",
    val sessionPersisted: Boolean = false,
    val lastSyncMessage: String = "",
    val isSyncing: Boolean = false,

    // Settings & Navigation
    val settings: AppSettings = AppSettings(),
    val currentTab: NavTab = NavTab.Home,
    val navBackStack: List<NavTab> = emptyList(),
    val detailsReturnTab: NavTab = NavTab.Home,
    val isPlayerFullscreen: Boolean = false,

    // Status / Busy banners
    val busyMessage: String? = null,
    val infoToast: String? = null,
    val errorToast: String? = null,

    // Library & History
    val library: LibraryState = LibraryState(),
    val history: List<WatchHistoryEntry> = emptyList(),
    val cwHidden: Map<String, HiddenCwEntry> = emptyMap(),
    val latestEpisodes: List<LatestEpisodeAlert> = emptyList(),
    val checkingLatest: Boolean = false,
    val removeCwTarget: WatchHistoryEntry? = null,

    // Search & Discover
    val mediaFilter: MediaFilter = MediaFilter.All,
    val discoverKind: MediaKind = MediaKind.Anime,
    val searchQuery: String = "",
    val autocompleteResults: List<AnimeSearchResult> = emptyList(),
    val showAutocomplete: Boolean = false,
    val searchResults: List<AnimeSearchResult> = emptyList(),
    val isSearching: Boolean = false,
    val completedSearchQuery: String = "",
    val completedSearchFilter: MediaFilter = MediaFilter.All,
    val discoveryFeed: DiscoveryFeed = DiscoveryFeed(),
    val discoveryFeeds: Map<MediaKind, DiscoveryFeed> = emptyMap(),
    val expandedDiscovery: DiscoveryCategory? = null,
    val expandedDiscoveryItems: List<AnimeSearchResult> = emptyList(),
    val expandedDiscoveryPage: Int = 1,
    val expandedDiscoveryHasMore: Boolean = false,

    // Details
    val detailsAnime: AnimeSearchResult? = null,
    val detailsEpisodes: List<String> = emptyList(),
    val detailsSeriesEpisodes: List<SeriesEpisodeMeta> = emptyList(),
    val selectedSeriesSeason: Int = 1,
    val detailsLoadingEpisodes: Boolean = false,
    val detailsFranchise: List<FranchiseEntry> = emptyList(),
    val detailsLoadingFranchise: Boolean = false,

    // Playback
    val activeSession: PlaybackSession? = null,
    val miniPlayerActive: Boolean = false,

    // Downloads modal & folder drill-down
    val downloadModal: DownloadQualityModalState? = null,
    val selectedDownloadFolderKey: String? = null,

    // Schedule
    val scheduleQuery: String = "",
    val scheduleResults: List<ScheduleEntry> = emptyList(),
    val scheduleLoading: Boolean = false,

    // Offline Subtitle Translator status
    val translatorBusy: Boolean = false,
    val translatorResultPath: String? = null,

    // In-App Auto-Updater
    val availableUpdate: AppUpdateInfo? = null,
    val updateDismissed: Boolean = false,
    val updateChecking: Boolean = false,
    val updateDownloading: Boolean = false,
    val updateDownloadedBytes: Long = 0L,
    val updateTotalBytes: Long = 0L,
    val updateError: String? = null,
    val pendingInstallApkPath: String? = null,

    // Download Storage Directory (editable by all users)
    val downloadsPath: String = "",
    val hasStorageAccess: Boolean = true,
    val storagePermissionPromptNonce: Int = 0,
    val notificationPermissionPromptNonce: Int = 0,

    // Theme & Dynamic App Icon
    val activeTheme: AppTheme = AppTheme.Crimson,
    val syncAppIcon: Boolean = true,
    val liquidGlassEnabled: Boolean = true,
    val showLaunchIntro: Boolean = true,

    // Friends & Recommendations (No Chat)
    val unreadRecommendationsCount: Int = 0,
    val pendingFriendRequestsCount: Int = 0,
    val socialLoading: Boolean = false,
    val socialActionBusy: Boolean = false,
    val socialLoadedOnce: Boolean = false,
    val recommendations: List<RecommendationItem> = emptyList(),
    val friends: List<FriendUser> = emptyList(),
    val incomingFriendRequests: List<FriendRequestItem> = emptyList(),
    val outgoingFriendRequests: List<FriendRequestItem> = emptyList(),
    val shareTargetAnime: AnimeSearchResult? = null,
    val shareSending: Boolean = false,

    // Admin Broadcasts
    val activeBroadcast: BroadcastMessage? = null,
    val dismissedBroadcastId: Long = 0L,
    val broadcastBusy: Boolean = false
) {
    val visibleContinueWatching: List<WatchHistoryEntry>
        get() = history.filter { entry ->
            val hidden = cwHidden[entry.anilistId]
            val isFinishedMovie = entry.anilistId.startsWith("mv_") && entry.resume == null
            !isFinishedMovie && !(hidden != null && entry.resume == null && entry.timestamp <= hidden.historyTimestamp)
        }
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val aniApp = app as com.anigui.app.AniGuiApp
    val store = aniApp.store
    val themeManager = ThemeManager(app)
    val downloadManager = aniApp.downloadManager

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private data class SyncedPlaybackMark(
        val mediaId: String,
        val episode: String,
        val positionSec: Double,
        val completed: Boolean
    )

    private var autocompleteJob: Job? = null
    private var searchJob: Job? = null
    private var debouncedSyncJob: Job? = null
    private var periodicSyncJob: Job? = null
    private var subtitleBgJob: Job? = null
    private var toastDismissJob: Job? = null
    private var pendingDownloadRequest: Pair<AnimeSearchResult, List<String>>? = null
    @Volatile private var lastSyncedPlayback: SyncedPlaybackMark? = null

    init {
        val settings = store.loadSettings()
        val syncUrl = store.loadSyncServerUrl()
        val localAccounts = store.loadAccounts()
        val savedSession = store.loadSession()
        val dismissedBroadcastId = store.loadDismissedBroadcastId()
        val initialTheme = themeManager.activeTheme.value
        val initialSyncIcon = themeManager.syncAppIcon.value
        val initialLiquidGlass = themeManager.liquidGlassEnabled.value
        themeManager.applyLauncherIcon(if (initialSyncIcon) initialTheme else AppTheme.Crimson)
        if (savedSession != null) {
            // Auto-login immediately from encrypted local session (works 100% offline with zero login screen flash)
            val lib = store.loadLibrary(savedSession.profileId)
            val hist = store.loadHistory(savedSession.profileId)
            val hidden = store.loadCwHidden(savedSession.profileId)
            _ui.update {
                it.copy(
                    settings = settings,
                    activeTheme = initialTheme,
                    syncAppIcon = initialSyncIcon,
                    liquidGlassEnabled = initialLiquidGlass,
                    syncServerUrl = syncUrl,
                    cloudConnected = syncUrl.isNotBlank(),
                    localAccounts = localAccounts,
                    profiles = localAccounts.map { a -> PublicProfile.fromAccount(a) },
                    activeProfile = savedSession.profile,
                    activePinHash = savedSession.pinHash,
                    sessionPersisted = true,
                    currentTab = NavTab.Home,
                    navBackStack = emptyList(),
                    library = lib,
                    history = hist,
                    cwHidden = hidden,
                    dismissedBroadcastId = dismissedBroadcastId
                )
            }
            viewModelScope.launch(Dispatchers.IO) {
                store.pruneOldState(savedSession.profileId)
                runCatching { downloadManager.refreshSavedDownloads(lib.catalog) }
                if (syncUrl.isNotBlank()) {
                    syncNow(silent = true)
                    if (savedSession.profile.isAdmin) {
                        refreshProfilesFromServer()
                    }
                }
                enrichMissingMetadata()
                refreshDiscoveryFeed()
                refreshLatestEpisodes()
                startPeriodicSync()
            }
        } else {
            _ui.update {
                it.copy(
                    settings = settings,
                    activeTheme = initialTheme,
                    syncAppIcon = initialSyncIcon,
                    liquidGlassEnabled = initialLiquidGlass,
                    syncServerUrl = syncUrl,
                    cloudConnected = syncUrl.isNotBlank(),
                    localAccounts = localAccounts,
                    profiles = localAccounts.map { a -> PublicProfile.fromAccount(a) },
                    dismissedBroadcastId = dismissedBroadcastId
                )
            }
        }
        checkForAppUpdates(manual = false)
    }

    // --- In-App Auto-Updater (GitHub Releases) ---
    fun checkForAppUpdates(manual: Boolean = false) {
        if (_ui.value.updateChecking || _ui.value.updateDownloading) return
        _ui.update {
            it.copy(
                updateChecking = true,
                updateDismissed = if (manual) false else it.updateDismissed,
                updateError = if (manual) null else it.updateError
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val info = AppUpdater.checkForUpdate(BuildConfig.VERSION_NAME)
                _ui.update {
                    it.copy(
                        updateChecking = false,
                        availableUpdate = info,
                        updateDismissed = if (info != null) false else it.updateDismissed,
                        updateError = null
                    )
                }
                if (manual && info == null) {
                    showInfo("You are on the latest version (v${BuildConfig.VERSION_NAME})")
                }
            } catch (e: Exception) {
                _ui.update { it.copy(updateChecking = false) }
                if (manual) {
                    showError("Update check failed: ${e.message}")
                }
            }
        }
    }

    fun dismissUpdateBanner() {
        _ui.update { it.copy(updateDismissed = true) }
    }

    fun startAppSelfUpdate() {
        val info = _ui.value.availableUpdate ?: return
        if (_ui.value.updateDownloading) return
        _ui.update {
            it.copy(
                updateDownloading = true,
                updateDownloadedBytes = 0L,
                updateTotalBytes = info.assetSize,
                updateError = null
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val appCtx = getApplication<Application>()
                val apkFile = AppUpdater.downloadApk(appCtx, info) { dl, tot ->
                    _ui.update { it.copy(updateDownloadedBytes = dl, updateTotalBytes = tot) }
                }
                _ui.update {
                    it.copy(
                        updateDownloading = false,
                        updateDownloadedBytes = apkFile.length(),
                        updateTotalBytes = apkFile.length()
                    )
                }
                withContext(Dispatchers.Main) {
                    val launched = AppUpdater.installApk(appCtx, apkFile)
                    if (!launched) {
                        _ui.update { it.copy(pendingInstallApkPath = apkFile.absolutePath) }
                        showInfo(stringsFor(_ui.value.settings.language).allowInstallUnknownApps)
                    }
                }
            } catch (e: Exception) {
                _ui.update {
                    it.copy(
                        updateDownloading = false,
                        updateError = e.message ?: "Update download failed"
                    )
                }
                showError("Update failed: ${e.message}")
            }
        }
    }

    fun resumePendingApkInstall() {
        val path = _ui.value.pendingInstallApkPath ?: return
        val appCtx = getApplication<Application>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !appCtx.packageManager.canRequestPackageInstalls()) {
            return
        }
        val apkFile = File(path)
        _ui.update { it.copy(pendingInstallApkPath = null) }
        if (apkFile.isFile) {
            runCatching { AppUpdater.installApk(appCtx, apkFile) }
        }
    }

    // --- Toast & Busy helpers ---
    fun dismissToast() {
        toastDismissJob?.cancel()
        toastDismissJob = null
        _ui.update { it.copy(infoToast = null, errorToast = null) }
    }

    fun showToastInfo(msg: String) = showInfo(msg)
    fun showToastError(msg: String) = showError(msg)

    private fun scheduleToastAutoDismiss() {
        toastDismissJob?.cancel()
        toastDismissJob = viewModelScope.launch {
            delay(3000L)
            _ui.update { it.copy(infoToast = null, errorToast = null) }
        }
    }

    private fun showInfo(msg: String) {
        _ui.update { it.copy(infoToast = msg, errorToast = null) }
        scheduleToastAutoDismiss()
    }

    private fun showError(msg: String) {
        _ui.update { it.copy(errorToast = msg, infoToast = null) }
        scheduleToastAutoDismiss()
    }

    // --- Theme & Dynamic App Icon ---
    fun selectAppTheme(theme: AppTheme) {
        themeManager.selectTheme(theme)
        _ui.update { it.copy(activeTheme = theme) }
    }

    fun setSyncAppIcon(enabled: Boolean) {
        themeManager.setSyncAppIcon(enabled)
        _ui.update { it.copy(syncAppIcon = enabled) }
    }

    fun setLiquidGlassEnabled(enabled: Boolean) {
        themeManager.setLiquidGlassEnabled(enabled)
        _ui.update { it.copy(liquidGlassEnabled = enabled) }
    }

    fun setDownloadsViewMode(mode: DownloadsViewMode) {
        val cur = _ui.value.settings
        if (cur.downloadsViewMode != mode) {
            saveSettings(cur.copy(downloadsViewMode = mode))
        }
    }

    fun dismissLaunchIntro() {
        _ui.update { it.copy(showLaunchIntro = false) }
    }

    // --- Language & Settings ---
    fun toggleLanguage() {
        val next = if (_ui.value.settings.language == AppLanguage.English) AppLanguage.Arabic else AppLanguage.English
        saveSettings(_ui.value.settings.copy(language = next))
    }

    fun saveSettings(newSettings: AppSettings) {
        val oldDir = _ui.value.settings.customDownloadDir.trim()
        store.saveSettings(newSettings)
        _ui.update { it.copy(settings = newSettings) }
        if (oldDir != newSettings.customDownloadDir.trim()) {
            refreshStorageState()
            downloadManager.refreshSavedDownloads(_ui.value.library.catalog)
        }
    }

    fun refreshStorageState() {
        val dir = store.downloadsDir
        val access = store.hasStorageAccessFor(dir)
        if (access) {
            runCatching { dir.mkdirs() }
        }
        _ui.update { it.copy(downloadsPath = dir.absolutePath, hasStorageAccess = access) }
    }

    /** Called when returning from the system storage permission / SAF folder picker flow. */
    fun onStoragePermissionCompleted() {
        refreshStorageState()
        val pending = pendingDownloadRequest ?: return
        pendingDownloadRequest = null
        if (_ui.value.hasStorageAccess) {
            downloadManager.refreshSavedDownloads(_ui.value.library.catalog)
            openDownloadQualityModal(pending.first, pending.second)
        } else {
            showError(stringsFor(_ui.value.settings.language).storagePermissionNeeded)
        }
    }

    fun setCustomDownloadDir(rawPath: String) {
        val clean = rawPath.trim().trimEnd('/')
        if (clean.isBlank()) {
            resetDownloadDir()
            return
        }
        val nextSettings = _ui.value.settings.copy(customDownloadDir = clean)
        store.saveSettings(nextSettings)
        val dir = store.downloadsDir
        val writable = store.hasStorageAccessFor(dir)
        if (writable) {
            runCatching { dir.mkdirs() }
        }
        _ui.update {
            it.copy(
                settings = nextSettings,
                downloadsPath = dir.absolutePath,
                hasStorageAccess = writable
            )
        }
        downloadManager.refreshSavedDownloads(_ui.value.library.catalog)
        if (writable) {
            showInfo("Download folder set to ${dir.absolutePath}")
        } else {
            showError("Storage permission required for ${dir.absolutePath}")
        }
    }

    fun resetDownloadDir() {
        val nextSettings = _ui.value.settings.copy(customDownloadDir = "")
        store.saveSettings(nextSettings)
        val dir = store.defaultPublicDownloadsDir()
        val writable = store.hasStorageAccessFor(dir)
        if (writable) {
            runCatching { dir.mkdirs() }
        }
        _ui.update {
            it.copy(
                settings = nextSettings,
                downloadsPath = dir.absolutePath,
                hasStorageAccess = writable
            )
        }
        downloadManager.refreshSavedDownloads(_ui.value.library.catalog)
        showInfo("Reset download folder to ${dir.absolutePath}")
    }

    // --- Sync Server & Profiles ---
    fun refreshProfilesFromServer(customUrl: String? = null) {
        if (customUrl != null && _ui.value.activeProfile?.isAdmin != true) {
            showError("Only Admin can edit the sync server.")
            return
        }
        val url = (customUrl ?: _ui.value.syncServerUrl).trim().trimEnd('/')
        if (customUrl != null) {
            store.saveSyncServerUrl(url)
            _ui.update { it.copy(syncServerUrl = url, lastSyncMessage = if (url.isBlank()) "Local profiles only" else "Connecting to $url...") }
        }
        if (url.isBlank()) {
            val local = store.loadAccounts()
            _ui.update { it.copy(cloudConnected = false, localAccounts = local, profiles = local.map { a -> PublicProfile.fromAccount(a) }) }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val remote = SyncBackend.fetchProfiles(url)
                if (remote.isNotEmpty()) {
                    // Merge remote public profiles with local accounts preserving local hashes
                    val localMap = store.loadAccounts().associateBy { normalizeUsername(it.id) }
                    val mergedAccounts = remote.map { pub ->
                        val prev = localMap[normalizeUsername(pub.id)]
                        AccountProfile(
                            id = pub.id,
                            name = pub.name,
                            isAdmin = pub.isAdmin,
                            pinHash = prev?.pinHash?.takeIf { it.isNotBlank() }
                                ?: if (pub.id == ADMIN_USER_ID && pub.usingDefaultPin) hashPin(ADMIN_USER_ID, DEFAULT_ADMIN_PIN) else "",
                            usingDefaultPin = pub.usingDefaultPin,
                            avatar = pub.avatar,
                            updatedAt = pub.updatedAt
                        )
                    }
                    store.saveAccounts(mergedAccounts)
                    _ui.update {
                        it.copy(
                            cloudConnected = true,
                            profiles = remote,
                            localAccounts = mergedAccounts
                        )
                    }
                }
            } catch (e: Exception) {
                val local = store.loadAccounts()
                _ui.update {
                    it.copy(
                        cloudConnected = false,
                        localAccounts = local,
                        profiles = local.map { a -> PublicProfile.fromAccount(a) }
                    )
                }
                if (customUrl != null) showError("Sync server unreachable: ${e.message}")
            }
        }
    }

    fun clearLoginError() {
        _ui.update { it.copy(errorToast = null) }
    }

    fun submitLoginCredentials(username: String, pin: String, rememberMe: Boolean) {
        val normUser = normalizeUsername(username)
        val normPin = normalizePinDigits(pin)
        if (normUser.isBlank() || !isValidPin(normPin)) {
            showError(SyncBackend.GENERIC_LOGIN_ERROR)
            return
        }
        val syncUrl = _ui.value.syncServerUrl
        viewModelScope.launch {
            val startedAt = System.currentTimeMillis()
            _ui.update { it.copy(loginBusy = true, errorToast = null) }

            val result = withContext(Dispatchers.IO) {
                try {
                    if (syncUrl.isNotBlank()) {
                        val remote = SyncBackend.loginWithCredentials(syncUrl, normUser, normPin)
                        val accounts = store.loadAccounts().toMutableList()
                        val idx = accounts.indexOfFirst { normalizeUsername(it.id) == normalizeUsername(remote.profile.id) }
                        val updatedAcc = AccountProfile(
                            id = remote.profile.id,
                            name = remote.profile.name,
                            isAdmin = remote.profile.isAdmin,
                            pinHash = remote.pinHash,
                            usingDefaultPin = remote.profile.usingDefaultPin,
                            avatar = remote.profile.avatar,
                            updatedAt = remote.profile.updatedAt
                        )
                        if (idx >= 0) accounts[idx] = updatedAcc else accounts.add(updatedAcc)
                        store.saveAccounts(accounts)

                        _ui.update {
                            it.copy(
                                loginBusy = false,
                                loginLoading = LoginLoadingState(remote.profile, "Syncing your lists, collections & watch history..."),
                                unreadRecommendationsCount = remote.meta.unreadRecommendationsCount,
                                pendingFriendRequestsCount = remote.meta.pendingFriendRequestsCount,
                                activeBroadcast = remote.meta.activeBroadcast
                            )
                        }
                        SyncBackend.syncProfileBidirectional(store, syncUrl, remote.profile.id, remote.pinHash, remote.state)
                        Result.success(Triple(remote.profile, remote.pinHash, remote.meta))
                    } else {
                        val local = store.loadAccounts().firstOrNull {
                            normalizeUsername(it.id) == normUser || normalizeUsername(it.name) == normUser
                        } ?: throw SyncBackend.AuthFailedException(SyncBackend.GENERIC_LOGIN_ERROR)
                        val pinHash = hashPin(local.id, normPin)
                        if (!local.pinHash.equals(pinHash, ignoreCase = true)) {
                            throw SyncBackend.AuthFailedException(SyncBackend.GENERIC_LOGIN_ERROR)
                        }
                        Result.success(Triple(PublicProfile.fromAccount(local), pinHash, StartupSocialMeta()))
                    }
                } catch (e: SyncBackend.AuthFailedException) {
                    Result.failure(e)
                } catch (e: Exception) {
                    // Offline fallback against cached local account ONLY when server is unreachable/errors
                    val local = store.loadAccounts().firstOrNull {
                        normalizeUsername(it.id) == normUser || normalizeUsername(it.name) == normUser
                    }
                    val pinHash = local?.let { hashPin(it.id, normPin) }
                    if (local != null && pinHash != null && local.pinHash.isNotBlank() && local.pinHash.equals(pinHash, ignoreCase = true)) {
                        Result.success(Triple(PublicProfile.fromAccount(local), pinHash, StartupSocialMeta()))
                    } else {
                        Result.failure(
                            if (e is SyncBackend.NetworkOrServerException) e
                            else SyncBackend.NetworkOrServerException(
                                e.message?.ifBlank { null }
                                    ?: "Could not reach sync server. Check your connection and try again.",
                                e
                            )
                        )
                    }
                }
            }

            result.onFailure { err ->
                val msg = when (err) {
                    is SyncBackend.AuthFailedException -> SyncBackend.GENERIC_LOGIN_ERROR
                    else -> err.message?.ifBlank { null }
                        ?: "Could not reach sync server. Check your connection and try again."
                }
                _ui.update {
                    it.copy(
                        loginBusy = false,
                        loginLoading = null,
                        errorToast = msg
                    )
                }
            }.onSuccess { (loggedIn, verifiedPinHash, meta) ->
                _ui.update {
                    it.copy(
                        loginBusy = false,
                        loginLoading = LoginLoadingState(loggedIn, "Welcome back, ${loggedIn.name}!", ready = true),
                        unreadRecommendationsCount = meta.unreadRecommendationsCount,
                        pendingFriendRequestsCount = meta.pendingFriendRequestsCount,
                        activeBroadcast = meta.activeBroadcast ?: it.activeBroadcast
                    )
                }
                val elapsed = System.currentTimeMillis() - startedAt
                if (elapsed < 650L) delay(650L - elapsed)
                delay(320L)
                enterLoggedInSession(loggedIn, verifiedPinHash, rememberMe)
            }
        }
    }

    private fun enterLoggedInSession(profile: PublicProfile, pinHash: String, persistSession: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            if (persistSession) {
                store.saveSession(SavedSession(profile.id, pinHash, profile))
            } else {
                store.clearSession()
            }
            store.pruneOldState(profile.id)
            val lib = store.loadLibrary(profile.id)
            val hist = store.loadHistory(profile.id)
            val hidden = store.loadCwHidden(profile.id)
            downloadManager.refreshSavedDownloads(lib.catalog)
            _ui.update {
                it.copy(
                    loginBusy = false,
                    loginLoading = null,
                    activeProfile = profile,
                    activePinHash = pinHash,
                    sessionPersisted = persistSession,
                    currentTab = NavTab.Home,
                    navBackStack = emptyList(),
                    library = lib,
                    history = hist,
                    cwHidden = hidden,
                    localAccounts = store.loadAccounts()
                )
            }
            if (profile.isAdmin && _ui.value.syncServerUrl.isNotBlank()) {
                refreshProfilesFromServer()
            }
            enrichMissingMetadata()
            refreshDiscoveryFeed()
            refreshLatestEpisodes()
            startPeriodicSync()
        }
    }

    fun logout(expiredMessage: String? = null) {
        periodicSyncJob?.cancel()
        lastSyncedPlayback = null
        val prof = _ui.value.activeProfile
        val pinHash = _ui.value.activePinHash
        val url = _ui.value.syncServerUrl
        if (expiredMessage == null && prof != null && pinHash.isNotBlank() && url.isNotBlank()) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { SyncBackend.syncProfileBidirectional(store, url, prof.id, pinHash, timeoutSec = 8) }
            }
        }
        store.clearSession()
        _ui.update {
            it.copy(
                activeProfile = null,
                activePinHash = "",
                sessionPersisted = false,
                activeSession = null,
                miniPlayerActive = false,
                isPlayerFullscreen = false,
                loginBusy = false,
                loginLoading = null,
                currentTab = NavTab.Home,
                navBackStack = emptyList(),
                latestEpisodes = emptyList(),
                unreadRecommendationsCount = 0,
                pendingFriendRequestsCount = 0,
                recommendations = emptyList(),
                friends = emptyList(),
                incomingFriendRequests = emptyList(),
                outgoingFriendRequests = emptyList(),
                socialLoadedOnce = false,
                shareTargetAnime = null,
                activeBroadcast = null,
                errorToast = expiredMessage
            )
        }
    }

    private fun startPeriodicSync() {
        periodicSyncJob?.cancel()
        periodicSyncJob = viewModelScope.launch(Dispatchers.IO) {
            while (true) {
                delay(180_000L)
                if (_ui.value.activeSession == null) {
                    syncNow(silent = true, force = false)
                }
            }
        }
    }

    fun scheduleDebouncedSync() {
        debouncedSyncJob?.cancel()
        debouncedSyncJob = viewModelScope.launch(Dispatchers.IO) {
            delay(2000L)
            syncNow(silent = true, force = true)
        }
    }

    fun syncNow(silent: Boolean = false, force: Boolean = true) {
        val prof = _ui.value.activeProfile ?: return
        val pinHash = _ui.value.activePinHash
        val url = _ui.value.syncServerUrl
        if (url.isBlank() || pinHash.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            _ui.update { it.copy(isSyncing = true) }
            try {
                val res = SyncBackend.syncProfileBidirectional(store, url, prof.id, pinHash, force = force)
                val lib = store.loadLibrary(prof.id)
                val hist = store.loadHistory(prof.id)
                val hidden = store.loadCwHidden(prof.id)
                _ui.update {
                    it.copy(
                        isSyncing = false,
                        cloudConnected = true,
                        activeProfile = res.profile ?: it.activeProfile,
                        library = lib,
                        history = hist,
                        cwHidden = hidden,
                        unreadRecommendationsCount = res.meta?.unreadRecommendationsCount ?: it.unreadRecommendationsCount,
                        pendingFriendRequestsCount = res.meta?.pendingFriendRequestsCount ?: it.pendingFriendRequestsCount,
                        activeBroadcast = res.meta?.activeBroadcast ?: it.activeBroadcast,
                        lastSyncMessage = if (res.throttled) "Cloud sync deferred (throttled)" else "Synced (rev ${res.rev})"
                    )
                }
                val updatedProf = res.profile ?: _ui.value.activeProfile
                if (_ui.value.sessionPersisted && updatedProf != null) {
                    store.saveSession(SavedSession(updatedProf.id, pinHash, updatedProf))
                }
                if (!silent) showInfo("Synced with cloud (rev ${res.rev})")
            } catch (e: Exception) {
                val msg = e.message.orEmpty()
                val isAuthRejected = e is SyncBackend.AuthFailedException ||
                    msg.contains("Unauthorized", ignoreCase = true) ||
                    msg.contains("User not found", ignoreCase = true) ||
                    msg.contains("Invalid username or password", ignoreCase = true)
                if (isAuthRejected) {
                    _ui.update { it.copy(isSyncing = false) }
                    logout(expiredMessage = "Your session expired or password was changed. Please sign in again.")
                    return@launch
                }
                _ui.update { it.copy(isSyncing = false, lastSyncMessage = "Sync failed: ${e.message}") }
                if (!silent) showError("Sync failed: ${e.message}")
            }
        }
    }

    private fun shouldSkipPlaybackSync(
        mediaId: String,
        episode: String,
        posSecs: Double,
        completed: Boolean
    ): Boolean {
        val prev = lastSyncedPlayback ?: return false
        if (prev.mediaId != mediaId || prev.episode != episode || prev.completed != completed) {
            return false
        }
        return completed || abs(posSecs - prev.positionSec) < 2.0
    }

    private fun syncPlaybackProgress(
        mediaId: String,
        episode: String,
        posSecs: Double,
        completed: Boolean,
        force: Boolean
    ) {
        if (shouldSkipPlaybackSync(mediaId, episode, posSecs, completed)) return
        val prof = _ui.value.activeProfile ?: return
        val pinHash = _ui.value.activePinHash
        val url = _ui.value.syncServerUrl
        if (url.isBlank() || pinHash.isBlank()) return

        viewModelScope.launch(Dispatchers.IO) {
            withContext(NonCancellable) {
                if (shouldSkipPlaybackSync(mediaId, episode, posSecs, completed)) return@withContext
                _ui.update { it.copy(isSyncing = true) }
                try {
                    val res = SyncBackend.syncProfileBidirectional(
                        store = store,
                        serverUrl = url,
                        profileId = prof.id,
                        pinHash = pinHash,
                        force = force
                    )
                    if (!res.throttled) {
                        lastSyncedPlayback = SyncedPlaybackMark(mediaId, episode, posSecs, completed)
                    }
                    val lib = store.loadLibrary(prof.id)
                    val hist = store.loadHistory(prof.id)
                    val hidden = store.loadCwHidden(prof.id)
                    _ui.update {
                        it.copy(
                            isSyncing = false,
                            cloudConnected = true,
                            activeProfile = res.profile ?: it.activeProfile,
                            library = lib,
                            history = hist,
                            cwHidden = hidden,
                            unreadRecommendationsCount = res.meta?.unreadRecommendationsCount ?: it.unreadRecommendationsCount,
                            pendingFriendRequestsCount = res.meta?.pendingFriendRequestsCount ?: it.pendingFriendRequestsCount,
                            activeBroadcast = res.meta?.activeBroadcast ?: it.activeBroadcast,
                            lastSyncMessage = if (res.throttled) "Cloud sync deferred (throttled)" else "Synced (rev ${res.rev})"
                        )
                    }
                    val updatedProf = res.profile ?: _ui.value.activeProfile
                    if (_ui.value.sessionPersisted && updatedProf != null) {
                        store.saveSession(SavedSession(updatedProf.id, pinHash, updatedProf))
                    }
                } catch (e: Exception) {
                    val msg = e.message.orEmpty()
                    val isAuthRejected = e is SyncBackend.AuthFailedException ||
                        msg.contains("Unauthorized", ignoreCase = true) ||
                        msg.contains("User not found", ignoreCase = true) ||
                        msg.contains("Invalid username or password", ignoreCase = true)
                    if (isAuthRejected) {
                        _ui.update { it.copy(isSyncing = false) }
                        logout(expiredMessage = "Your session expired or password was changed. Please sign in again.")
                        return@withContext
                    }
                    _ui.update { it.copy(isSyncing = false, lastSyncMessage = "Sync failed: ${e.message}") }
                }
            }
        }
    }

    fun onAppBackgrounded() {
        val prof = _ui.value.activeProfile ?: return
        val s = _ui.value.activeSession ?: return
        if (s.anime.anilistId.isBlank()) return
        val savedPos = store.loadResumeFor(prof.id, s.anime.anilistId, s.episode)?.posSecs
        val posSecs = savedPos ?: (s.initialSeekMs.coerceAtLeast(0L) / 1000.0)
        if (posSecs >= 5.0) {
            syncPlaybackProgress(s.anime.anilistId, s.episode, posSecs, completed = false, force = true)
        }
    }

    // --- Navigation ---
    private fun pushTabOntoBackStack(cur: UiState, target: NavTab): List<NavTab> {
        if (target == cur.currentTab) return cur.navBackStack
        val next = if (cur.navBackStack.lastOrNull() == cur.currentTab) {
            cur.navBackStack
        } else {
            cur.navBackStack + cur.currentTab
        }
        return if (next.size > 20) next.takeLast(20) else next
    }

    fun navigate(tab: NavTab) {
        val leavingSearchArea = tab != NavTab.Home && tab != NavTab.Search
        if (leavingSearchArea) {
            autocompleteJob?.cancel()
        }
        _ui.update { cur ->
            cur.copy(
                navBackStack = pushTabOntoBackStack(cur, tab),
                currentTab = tab,
                showAutocomplete = false,
                autocompleteResults = if (leavingSearchArea) emptyList() else cur.autocompleteResults,
                isPlayerFullscreen = if (tab != NavTab.NowPlaying) false else cur.isPlayerFullscreen,
                selectedDownloadFolderKey = if (tab != NavTab.Downloads) null else cur.selectedDownloadFolderKey
            )
        }
        if (tab == NavTab.Search && _ui.value.discoveryFeed.trending.isEmpty() && _ui.value.searchResults.isEmpty()) {
            refreshDiscoveryFeed()
        }
    }

    /**
     * Navigates back exactly one step (dismisses active modals/overlays, exits fullscreen,
     * steps out of expanded discovery or search results, or pops the previous screen).
     * Returns true if handled, or false if already at the root screen.
     */
    fun navigateBackOneStep(): Boolean {
        val cur = _ui.value
        if (cur.activeProfile == null) {
            return false
        }
        if (cur.shareTargetAnime != null) {
            closeShareSheet()
            return true
        }
        if (cur.downloadModal != null) {
            closeDownloadModal()
            return true
        }
        if (cur.removeCwTarget != null) {
            requestRemoveCw(null)
            return true
        }
        if (cur.showAutocomplete) {
            hideAutocomplete()
            return true
        }
        if (cur.currentTab == NavTab.NowPlaying && cur.isPlayerFullscreen) {
            setPlayerFullscreen(false)
            return true
        }
        if (cur.currentTab == NavTab.Downloads && cur.selectedDownloadFolderKey != null) {
            closeDownloadFolder()
            return true
        }
        if (cur.currentTab == NavTab.Search && cur.expandedDiscovery != null) {
            closeExpandedDiscovery()
            return true
        }
        if (cur.currentTab == NavTab.Search && (cur.searchResults.isNotEmpty() || cur.searchQuery.isNotBlank())) {
            searchJob?.cancel()
            _ui.update {
                it.copy(
                    searchResults = emptyList(),
                    searchQuery = "",
                    isSearching = false,
                    completedSearchQuery = ""
                )
            }
            return true
        }
        if (cur.navBackStack.isNotEmpty()) {
            val remaining = cur.navBackStack.toMutableList()
            while (remaining.isNotEmpty()) {
                val prev = remaining.removeAt(remaining.lastIndex)
                if (prev == cur.currentTab) continue
                if (prev == NavTab.Details && cur.detailsAnime == null) continue
                if (prev == NavTab.NowPlaying && (cur.activeSession == null || !cur.miniPlayerActive)) continue
                _ui.update {
                    it.copy(
                        currentTab = prev,
                        navBackStack = remaining,
                        isPlayerFullscreen = false,
                        showAutocomplete = false
                    )
                }
                return true
            }
        }
        if (cur.currentTab != NavTab.Home) {
            _ui.update {
                it.copy(
                    currentTab = NavTab.Home,
                    navBackStack = emptyList(),
                    isPlayerFullscreen = false,
                    showAutocomplete = false
                )
            }
            return true
        }
        return false
    }

    fun openDownloadFolder(key: String) {
        _ui.update { it.copy(selectedDownloadFolderKey = key) }
    }

    fun closeDownloadFolder() {
        _ui.update { it.copy(selectedDownloadFolderKey = null) }
    }

    fun setPlayerFullscreen(fs: Boolean) {
        _ui.update { it.copy(isPlayerFullscreen = fs) }
    }

    fun updateSessionPositionMs(posMs: Long) {
        val safeMs = posMs.coerceAtLeast(0L)
        _ui.update { cur ->
            val s = cur.activeSession ?: return@update cur
            cur.copy(activeSession = s.copy(initialSeekMs = safeMs))
        }
    }

    fun setMiniPlayerActive(active: Boolean) {
        _ui.update { cur ->
            if (cur.activeSession == null && active) cur else cur.copy(miniPlayerActive = active)
        }
    }

    private fun prefetchPosters(items: List<AnimeSearchResult>, maxItems: Int = 24) {
        val appCtx = getApplication<Application>()
        val loader = Coil.imageLoader(appCtx)
        items.asSequence()
            .mapNotNull { it.thumbnailUrl() }
            .distinct()
            .take(maxItems)
            .forEach { url ->
                loader.enqueue(
                    ImageRequest.Builder(appCtx)
                        .data(url)
                        .size(360, 540)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .build()
                )
            }
    }

    // --- Metadata Enrichment & Continue Watching ---
    private fun enrichMissingMetadata() {
        val prof = _ui.value.activeProfile ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val lib = _ui.value.library
            val neededIds = (_ui.value.history.map { it.anilistId } +
                lib.statusLists.flatMap { it.items } +
                lib.collections.flatMap { it.items } +
                downloadManager.savedDownloads.value.mapNotNull {
                    it.anilistId.takeIf { id -> id.isNotBlank() && !id.startsWith("mv_") && !id.startsWith("tv_") }
                })
                .distinct()
                .filter { id -> lib.catalog[id]?.coverUrl.isNullOrBlank() }
            if (neededIds.isEmpty()) return@launch
            val fetched = ExternalApis.fetchAnilistMetadataBatch(neededIds)
            if (fetched.isEmpty()) return@launch
            val updatedCat = lib.catalog.toMutableMap()
            for ((k, v) in fetched) {
                updatedCat[k] = updatedCat[k]?.mergeWith(v) ?: v
            }
            val nextLib = lib.copy(catalog = updatedCat)
            store.saveLibrary(prof.id, nextLib)
            _ui.update { it.copy(library = nextLib) }
            prefetchPosters(updatedCat.values.toList(), maxItems = 36)
            downloadManager.refreshSavedDownloads(updatedCat)
        }
    }

    fun refreshHome() {
        val prof = _ui.value.activeProfile ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val hist = store.loadHistory(prof.id)
            val hidden = store.loadCwHidden(prof.id)
            _ui.update { it.copy(history = hist, cwHidden = hidden) }
            refreshLatestEpisodes()
            syncNow(silent = true)
        }
    }

    fun requestRemoveCw(entry: WatchHistoryEntry?) {
        _ui.update { it.copy(removeCwTarget = entry) }
    }

    fun confirmRemoveCw() {
        val prof = _ui.value.activeProfile ?: return
        val target = _ui.value.removeCwTarget ?: return
        viewModelScope.launch(Dispatchers.IO) {
            store.hideFromContinueWatching(prof.id, target)
            val hist = store.loadHistory(prof.id)
            val hidden = store.loadCwHidden(prof.id)
            _ui.update { it.copy(history = hist, cwHidden = hidden, removeCwTarget = null) }
            scheduleDebouncedSync()
        }
    }

    fun clearAllContinueWatching() {
        val prof = _ui.value.activeProfile ?: return
        viewModelScope.launch(Dispatchers.IO) {
            store.clearAllContinueWatching(prof.id)
            val hist = store.loadHistory(prof.id)
            val hidden = store.loadCwHidden(prof.id)
            _ui.update { it.copy(history = hist, cwHidden = hidden) }
            scheduleDebouncedSync()
        }
    }

    // --- 7-Day Latest Episodes Tracker (Strict User Library + Automatic Sequels) ---
    fun refreshLatestEpisodes() {
        val prof = _ui.value.activeProfile ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val lib = _ui.value.library
            val histMap = _ui.value.history.associateBy { it.anilistId.removePrefix("al:").trim() }
            val seedIds = lib.trackedLatestSeedIds()
            val droppedIds = lib.droppedAnimeIds()
            if (seedIds.isEmpty()) {
                _ui.update { it.copy(latestEpisodes = emptyList(), checkingLatest = false) }
                return@launch
            }
            _ui.update { it.copy(checkingLatest = true) }
            try {
                val now = nowUnix()
                val airing = ExternalApis.fetchLatestAiringWithSequels(seedIds, droppedIds, now)
                val recentIds = airing
                    .filter { (id, ts) -> id !in droppedIds && ts <= now && (now - ts) <= ONE_WEEK_SECS }
                    .keys
                    .toList()
                if (recentIds.isEmpty()) {
                    _ui.update { it.copy(latestEpisodes = emptyList(), checkingLatest = false) }
                    return@launch
                }
                val metaMap = ExternalApis.fetchAnilistMetadataBatch(recentIds.filter {
                    val existing = lib.catalog[it] ?: lib.catalog["al:$it"]
                    existing == null || existing.coverUrl.isNullOrBlank()
                })
                val miruroBase = _ui.value.settings.miruroBase
                val alerts = coroutineScope {
                    recentIds.chunked(4).flatMap { wave ->
                        wave.map { alId ->
                            async(Dispatchers.IO) {
                                var anime = lib.catalog[alId] ?: lib.catalog["al:$alId"] ?: metaMap[alId]
                                    ?: histMap[alId]?.let { AnimeSearchResult("$alId::", alId, title = it.title) }
                                    ?: return@async null
                                metaMap[alId]?.let { anime = anime.mergeWith(it) }
                                if (anime.miruroId.isBlank()) {
                                    val found = runCatching { MiruroClient.search(miruroBase, anime.title, false) }.getOrNull()
                                    val match = found?.firstOrNull { it.anilistId == alId } ?: found?.firstOrNull()
                                    if (match != null) anime = anime.mergeWith(match)
                                }
                                val eps = if (anime.miruroId.isNotBlank()) {
                                    runCatching { MiruroClient.fetchEpisodes(miruroBase, anime.miruroId) }.getOrDefault(emptyList())
                                } else emptyList()
                                val latestEp = eps.lastOrNull() ?: return@async null
                                val watchedEp = histMap[alId]?.epNo
                                val watchedNum = watchedEp?.toDoubleOrNull() ?: 0.0
                                val latestNum = latestEp.toDoubleOrNull() ?: 0.0
                                val hasNew = watchedEp == null || latestNum > watchedNum
                                LatestEpisodeAlert(
                                    anilistId = alId,
                                    anime = anime,
                                    latestEp = latestEp,
                                    totalEpisodes = eps.size,
                                    watchedEp = watchedEp,
                                    hasNew = hasNew,
                                    airedAtUnix = airing[alId] ?: now
                                )
                            }
                        }.awaitAll().filterNotNull()
                    }
                }
                val sorted = alerts.sortedWith(compareByDescending<LatestEpisodeAlert> { it.hasNew }.thenByDescending { it.airedAtUnix })
                _ui.update { it.copy(latestEpisodes = sorted, checkingLatest = false) }
            } catch (_: Exception) {
                _ui.update { it.copy(checkingLatest = false) }
            }
        }
    }

    fun setMediaFilter(filter: MediaFilter) {
        _ui.update { it.copy(mediaFilter = filter) }
        val q = _ui.value.searchQuery.trim()
        if (q.isNotBlank() && _ui.value.currentTab == NavTab.Search) {
            executeSearch(q)
        }
    }

    fun setDiscoverKind(kind: MediaKind) {
        val nextFilter = when (kind) {
            MediaKind.Anime -> MediaFilter.Anime
            MediaKind.Movie -> MediaFilter.Movie
            MediaKind.Series -> MediaFilter.Series
        }
        val cached = _ui.value.discoveryFeeds[kind]
        _ui.update {
            it.copy(
                discoverKind = kind,
                mediaFilter = nextFilter,
                expandedDiscovery = null,
                discoveryFeed = cached ?: DiscoveryFeed()
            )
        }
        if (cached == null || cached.trending.isEmpty()) {
            refreshDiscoveryFeed(kind)
        }
    }

    fun setSelectedSeriesSeason(season: Int) {
        _ui.update { it.copy(selectedSeriesSeason = season) }
    }

    private suspend fun unifiedSearch(
        q: String,
        exactMatch: Boolean,
        filter: MediaFilter,
        limitPerSource: Int? = null
    ): List<AnimeSearchResult> = coroutineScope {
        val wantAnime = filter == MediaFilter.All || filter == MediaFilter.Anime
        val wantCinema = filter == MediaFilter.All || filter == MediaFilter.Movie || filter == MediaFilter.Series
        val miruroBase = _ui.value.settings.miruroBase

        val animeDef: Deferred<List<AnimeSearchResult>>? = if (wantAnime) {
            async {
                runCatching {
                    var list = MiruroClient.search(miruroBase, q, exactMatch)
                    if (limitPerSource != null) list = list.take(limitPerSource)
                    val meta = ExternalApis.fetchAnilistMetadataBatch(list.map { it.anilistId })
                    list.map { item -> meta[item.anilistId]?.let { item.mergeWith(it) } ?: item }
                }.getOrDefault(emptyList())
            }
        } else null

        val cinemaDef: Deferred<List<AnimeSearchResult>>? = if (wantCinema) {
            async {
                val cf = when (filter) {
                    MediaFilter.Movie -> MediaFilter.Movie
                    MediaFilter.Series -> MediaFilter.Series
                    else -> MediaFilter.All
                }
                runCatching {
                    val list = CinemaClient.search(q, cf)
                    if (limitPerSource != null) list.take(limitPerSource) else list
                }.getOrDefault(emptyList())
            }
        } else null

        val aList = animeDef?.await().orEmpty()
        val cList = cinemaDef?.await().orEmpty()
        if (filter == MediaFilter.Anime) return@coroutineScope aList
        if (filter == MediaFilter.Movie || filter == MediaFilter.Series) return@coroutineScope cList

        val out = mutableListOf<AnimeSearchResult>()
        val seenIds = mutableSetOf<String>()
        val seenTitleKeys = mutableSetOf<String>()
        fun normKey(item: AnimeSearchResult): String {
            val base = item.title.lowercase().replace(Regex("[^a-z0-9]"), "")
            val yr = item.seasonYear?.toString().orEmpty()
            return "$base|$yr"
        }
        // Prioritize Anime provider entries over Series/Movie entries when deduplicating
        val animeKeys = aList.map { normKey(it) }.toSet()
        val animeBaseTitles = aList.map { it.title.lowercase().replace(Regex("[^a-z0-9]"), "") }.toSet()
        val filteredCinema = cList.filter { item ->
            if (item.mediaKind == MediaKind.Series) {
                val k = normKey(item)
                val base = item.title.lowercase().replace(Regex("[^a-z0-9]"), "")
                k !in animeKeys && base !in animeBaseTitles
            } else true
        }
        val maxLen = maxOf(aList.size, filteredCinema.size)
        for (i in 0 until maxLen) {
            aList.getOrNull(i)?.let {
                if (seenIds.add(it.anilistId) && seenTitleKeys.add(normKey(it))) out.add(it)
            }
            filteredCinema.getOrNull(i)?.let {
                if (seenIds.add(it.anilistId) && seenTitleKeys.add(normKey(it))) out.add(it)
            }
        }
        out
    }

    // --- Search, Autocomplete & Discovery ---
    fun onSearchQueryChanged(q: String) {
        val trimmed = q.trim()
        autocompleteJob?.cancel()
        searchJob?.cancel()
        if (trimmed.isEmpty()) {
            _ui.update {
                it.copy(
                    searchQuery = q,
                    autocompleteResults = emptyList(),
                    showAutocomplete = false,
                    searchResults = emptyList(),
                    isSearching = false,
                    completedSearchQuery = ""
                )
            }
            if (_ui.value.discoveryFeed.trending.isEmpty()) refreshDiscoveryFeed()
            return
        }
        val onSearchTab = _ui.value.currentTab == NavTab.Search
        _ui.update { it.copy(searchQuery = q, isSearching = onSearchTab) }
        if (onSearchTab) {
            val activeFilter = _ui.value.mediaFilter
            val exact = _ui.value.settings.exactMatch
            searchJob = viewModelScope.launch(Dispatchers.IO) {
                delay(360L)
                try {
                    val res = unifiedSearch(trimmed, exact, activeFilter)
                    prefetchPosters(res, maxItems = 30)
                    _ui.update { cur ->
                        if (cur.searchQuery.trim() == trimmed) {
                            cur.copy(
                                searchResults = res,
                                isSearching = false,
                                completedSearchQuery = trimmed,
                                completedSearchFilter = activeFilter,
                                showAutocomplete = false
                            )
                        } else {
                            cur
                        }
                    }
                } catch (_: Exception) {
                    _ui.update { cur ->
                        if (cur.searchQuery.trim() == trimmed) {
                            cur.copy(
                                searchResults = emptyList(),
                                isSearching = false,
                                completedSearchQuery = trimmed,
                                completedSearchFilter = activeFilter
                            )
                        } else {
                            cur
                        }
                    }
                }
            }
            return
        }
        if (trimmed.length < 2) {
            _ui.update { it.copy(autocompleteResults = emptyList(), showAutocomplete = false, isSearching = false) }
            return
        }
        autocompleteJob = viewModelScope.launch(Dispatchers.IO) {
            delay(320L)
            val res = runCatching {
                unifiedSearch(trimmed, exactMatch = false, filter = _ui.value.mediaFilter, limitPerSource = 5).take(8)
            }.getOrDefault(emptyList())
            prefetchPosters(res, maxItems = 8)
            _ui.update { cur ->
                val allowShow = res.isNotEmpty() && (cur.currentTab == NavTab.Home || cur.currentTab == NavTab.Search)
                cur.copy(
                    autocompleteResults = if (allowShow) res else emptyList(),
                    showAutocomplete = allowShow,
                    isSearching = false
                )
            }
        }
    }

    fun hideAutocomplete() = _ui.update { it.copy(showAutocomplete = false) }

    fun executeSearch(queryOverride: String? = null) {
        val q = (queryOverride ?: _ui.value.searchQuery).trim()
        autocompleteJob?.cancel()
        searchJob?.cancel()
        _ui.update { it.copy(showAutocomplete = false, expandedDiscovery = null) }
        if (q.isBlank()) {
            _ui.update {
                it.copy(
                    searchResults = emptyList(),
                    isSearching = false,
                    completedSearchQuery = "",
                    navBackStack = pushTabOntoBackStack(it, NavTab.Search),
                    currentTab = NavTab.Search
                )
            }
            refreshDiscoveryFeed()
            return
        }
        val activeFilter = _ui.value.mediaFilter
        searchJob = viewModelScope.launch(Dispatchers.IO) {
            _ui.update {
                it.copy(
                    isSearching = true,
                    busyMessage = "Searching \"$q\"...",
                    navBackStack = pushTabOntoBackStack(it, NavTab.Search),
                    currentTab = NavTab.Search
                )
            }
            try {
                val enriched = unifiedSearch(q, _ui.value.settings.exactMatch, activeFilter)
                prefetchPosters(enriched, maxItems = 30)
                _ui.update { cur ->
                    if (cur.searchQuery.trim() == q) {
                        cur.copy(
                            searchResults = enriched,
                            isSearching = false,
                            completedSearchQuery = q,
                            completedSearchFilter = activeFilter,
                            busyMessage = null
                        )
                    } else {
                        cur.copy(busyMessage = null)
                    }
                }
            } catch (e: Exception) {
                _ui.update { cur ->
                    if (cur.searchQuery.trim() == q) {
                        cur.copy(
                            busyMessage = null,
                            isSearching = false,
                            completedSearchQuery = q,
                            completedSearchFilter = activeFilter,
                            searchResults = emptyList()
                        )
                    } else {
                        cur.copy(busyMessage = null)
                    }
                }
                showError(e.message ?: "Search failed")
            }
        }
    }

    fun refreshDiscoveryFeed(kindOverride: MediaKind? = null) {
        val kind = kindOverride ?: _ui.value.discoverKind
        viewModelScope.launch(Dispatchers.IO) {
            _ui.update { it.copy(busyMessage = "Loading Discover...") }
            val feed = runCatching {
                when (kind) {
                    MediaKind.Anime -> ExternalApis.fetchDiscoveryFeed()
                    MediaKind.Movie, MediaKind.Series -> CinemaClient.fetchDiscoveryFeed(kind)
                }
            }.getOrDefault(DiscoveryFeed())
            prefetchPosters(feed.latest + feed.trending + feed.topRated, maxItems = 30)
            _ui.update { cur ->
                val nextFeeds = cur.discoveryFeeds + (kind to feed)
                cur.copy(
                    discoveryFeeds = nextFeeds,
                    discoveryFeed = if (cur.discoverKind == kind) feed else cur.discoveryFeed,
                    busyMessage = null
                )
            }
        }
    }

    fun openDiscoveryCategory(cat: DiscoveryCategory) {
        val kind = _ui.value.discoverKind
        viewModelScope.launch(Dispatchers.IO) {
            _ui.update {
                it.copy(
                    expandedDiscovery = cat,
                    expandedDiscoveryItems = emptyList(),
                    expandedDiscoveryPage = 1,
                    busyMessage = "Loading category..."
                )
            }
            val (items, hasMore) = runCatching {
                when (kind) {
                    MediaKind.Anime -> ExternalApis.fetchDiscoveryCategoryPage(cat, 1, 24)
                    MediaKind.Movie, MediaKind.Series -> CinemaClient.fetchDiscoveryCategoryPage(kind, cat, 1)
                }
            }.getOrDefault(emptyList<AnimeSearchResult>() to false)
            prefetchPosters(items, maxItems = 24)
            _ui.update {
                it.copy(
                    expandedDiscoveryItems = items,
                    expandedDiscoveryPage = 1,
                    expandedDiscoveryHasMore = hasMore,
                    busyMessage = null
                )
            }
        }
    }

    fun loadMoreDiscoveryCategory() {
        val cat = _ui.value.expandedDiscovery ?: return
        val kind = _ui.value.discoverKind
        val nextPage = _ui.value.expandedDiscoveryPage + 1
        viewModelScope.launch(Dispatchers.IO) {
            _ui.update { it.copy(busyMessage = "Loading page $nextPage...") }
            val (items, hasMore) = runCatching {
                when (kind) {
                    MediaKind.Anime -> ExternalApis.fetchDiscoveryCategoryPage(cat, nextPage, 24)
                    MediaKind.Movie, MediaKind.Series -> CinemaClient.fetchDiscoveryCategoryPage(kind, cat, nextPage)
                }
            }.getOrDefault(emptyList<AnimeSearchResult>() to false)
            _ui.update { cur ->
                val seen = cur.expandedDiscoveryItems.map { it.anilistId }.toHashSet()
                val appended = cur.expandedDiscoveryItems + items.filter { seen.add(it.anilistId) }
                cur.copy(
                    expandedDiscoveryItems = appended,
                    expandedDiscoveryPage = nextPage,
                    expandedDiscoveryHasMore = hasMore,
                    busyMessage = null
                )
            }
        }
    }

    fun closeExpandedDiscovery() = _ui.update { it.copy(expandedDiscovery = null) }

    // --- Anime Details & Franchise ---
    fun openAnimeDetails(anime: AnimeSearchResult, returnTab: NavTab = _ui.value.currentTab) {
        val safeReturn = if (returnTab == NavTab.Details || returnTab == NavTab.NowPlaying) _ui.value.detailsReturnTab else returnTab
        val cached = _ui.value.library.catalog[anime.anilistId]
        val initial = if (cached != null) anime.mergeWith(cached) else anime
        val isCinema = initial.isCinema()
        _ui.update {
            it.copy(
                detailsAnime = initial,
                detailsReturnTab = safeReturn,
                detailsEpisodes = if (initial.isMovie()) listOf("1") else emptyList(),
                detailsSeriesEpisodes = emptyList(),
                selectedSeriesSeason = 1,
                detailsLoadingEpisodes = !initial.isMovie() || initial.tmdbId.isNullOrBlank(),
                detailsFranchise = emptyList(),
                detailsLoadingFranchise = !isCinema,
                showAutocomplete = false,
                navBackStack = pushTabOntoBackStack(it, NavTab.Details),
                currentTab = NavTab.Details
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            if (isCinema) {
                val imdb = CinemaClient.extractImdbId(initial)
                val fetched = if (imdb != null) {
                    runCatching { CinemaClient.fetchMeta(imdb, initial.inferredMediaKind()) }.getOrNull()
                } else null
                val enriched = fetched?.first?.let { initial.mergeWith(it).copy(tmdbId = it.tmdbId ?: initial.tmdbId) } ?: initial
                upsertCatalog(enriched)
                val seriesEps = fetched?.second.orEmpty()
                val eps = if (enriched.isMovie()) {
                    listOf("1")
                } else if (seriesEps.isNotEmpty()) {
                    seriesEps.map { it.token }
                } else {
                    downloadManager.savedDownloads.value
                        .filter { it.anilistId == enriched.anilistId || it.title.equals(enriched.title, ignoreCase = true) }
                        .map { it.episode }
                }
                val defaultSeason = seriesEps.firstOrNull()?.season ?: 1
                _ui.update { cur ->
                    if (cur.detailsAnime?.anilistId == initial.anilistId) {
                        cur.copy(
                            detailsAnime = enriched,
                            detailsEpisodes = eps,
                            detailsSeriesEpisodes = seriesEps,
                            selectedSeriesSeason = defaultSeason,
                            detailsLoadingEpisodes = false,
                            detailsLoadingFranchise = false
                        )
                    } else cur
                }
                return@launch
            }

            // 1. Metadata + Miruro ID + Episodes
            launch {
                var enriched = initial
                if (enriched.description.isBlank() || enriched.coverUrl.isNullOrBlank()) {
                    ExternalApis.fetchAnilistMetadataBatch(listOf(enriched.anilistId))[enriched.anilistId]?.let {
                        enriched = enriched.mergeWith(it)
                    }
                }
                if (enriched.miruroId.isBlank()) {
                    val found = runCatching { MiruroClient.search(_ui.value.settings.miruroBase, enriched.title, false) }.getOrNull()
                    val match = found?.firstOrNull { it.anilistId == enriched.anilistId } ?: found?.firstOrNull()
                    if (match != null) enriched = enriched.mergeWith(match)
                }
                upsertCatalog(enriched)
                val eps = if (enriched.miruroId.isNotBlank()) {
                    runCatching { MiruroClient.fetchEpisodes(_ui.value.settings.miruroBase, enriched.miruroId) }.getOrDefault(emptyList())
                } else emptyList()
                _ui.update { cur ->
                    if (cur.detailsAnime?.anilistId == initial.anilistId) {
                        cur.copy(detailsAnime = enriched, detailsEpisodes = eps, detailsLoadingEpisodes = false)
                    } else cur
                }
            }
            // 2. Chronological Franchise
            launch {
                val franchise = runCatching { ExternalApis.fetchFranchise(initial.anilistId) }.getOrDefault(emptyList())
                _ui.update { cur ->
                    if (cur.detailsAnime?.anilistId == initial.anilistId) {
                        cur.copy(detailsFranchise = franchise, detailsLoadingFranchise = false)
                    } else cur
                }
            }
        }
    }

    fun openFranchiseEntry(entry: FranchiseEntry) {
        val anime = AnimeSearchResult(
            animeId = "${entry.anilistId}::",
            anilistId = entry.anilistId,
            title = entry.title,
            englishTitle = entry.englishTitle,
            romajiTitle = entry.romajiTitle,
            format = entry.format,
            coverUrl = entry.coverUrl,
            averageScore = entry.averageScore,
            episodesCount = entry.episodesCount,
            seasonYear = entry.seasonYear
        )
        openAnimeDetails(anime, _ui.value.detailsReturnTab)
    }

    // --- Lists & Collections Mutations ---
    private fun upsertCatalog(anime: AnimeSearchResult) {
        val prof = _ui.value.activeProfile ?: return
        val lib = _ui.value.library
        val merged = lib.catalog[anime.anilistId]?.mergeWith(anime) ?: anime
        val next = lib.copy(catalog = lib.catalog + (anime.anilistId to merged))
        store.saveLibrary(prof.id, next)
        _ui.update { it.copy(library = next) }
    }

    fun setStatusList(anime: AnimeSearchResult, listId: String?) {
        val prof = _ui.value.activeProfile ?: return
        val now = nowUnix()
        val lib = _ui.value.library
        val alId = anime.anilistId
        val nextCatalog = lib.catalog + (alId to (lib.catalog[alId]?.mergeWith(anime) ?: anime))
        val tombs = lib.statusTombstones.toMutableMap()
        val nextLists = lib.statusLists.map { sl ->
            val filtered = sl.items.filterNot { it == alId }
            val iua = sl.itemUpdatedAt.toMutableMap()
            iua.remove(alId)
            if (sl.id == listId) {
                tombs.remove(alId)
                iua[alId] = now
                sl.copy(items = listOf(alId) + filtered, updatedAt = now, itemUpdatedAt = iua)
            } else {
                sl.copy(items = filtered, itemUpdatedAt = iua)
            }
        }
        if (listId == null) tombs[alId] = now
        val next = lib.copy(statusLists = nextLists, catalog = nextCatalog, statusTombstones = tombs)
        store.saveLibrary(prof.id, next)
        _ui.update { it.copy(library = next) }
        scheduleDebouncedSync()
        refreshLatestEpisodes()
    }

    fun createStatusList(name: String) {
        val prof = _ui.value.activeProfile ?: return
        val trimmed = name.trim()
        if (trimmed.isBlank()) return
        val lib = _ui.value.library
        val id = slugify(trimmed, "custom", lib.statusLists.map { it.id }.toSet())
        val next = lib.copy(statusLists = lib.statusLists + StatusList(id, trimmed, isDefault = false, updatedAt = nowUnix()))
        store.saveLibrary(prof.id, next)
        _ui.update { it.copy(library = next) }
        scheduleDebouncedSync()
    }

    fun renameStatusList(listId: String, newName: String) {
        val prof = _ui.value.activeProfile ?: return
        val trimmed = newName.trim()
        if (trimmed.isBlank() || listId in DEFAULT_STATUS_LIST_IDS) return
        val lib = _ui.value.library
        val next = lib.copy(statusLists = lib.statusLists.map {
            if (it.id == listId) it.copy(name = trimmed, updatedAt = nowUnix()) else it
        })
        store.saveLibrary(prof.id, next)
        _ui.update { it.copy(library = next) }
        scheduleDebouncedSync()
    }

    fun deleteStatusList(listId: String) {
        val prof = _ui.value.activeProfile ?: return
        if (listId in DEFAULT_STATUS_LIST_IDS) return
        val now = nowUnix()
        val lib = _ui.value.library
        val target = lib.statusLists.firstOrNull { it.id == listId } ?: return
        val tombs = lib.statusTombstones.toMutableMap()
        target.items.forEach { tombs[it] = now }
        val next = lib.copy(
            statusLists = lib.statusLists.filterNot { it.id == listId },
            statusTombstones = tombs,
            deletedListIds = lib.deletedListIds + (listId to now)
        )
        store.saveLibrary(prof.id, next)
        _ui.update { it.copy(library = next) }
        scheduleDebouncedSync()
        refreshLatestEpisodes()
    }

    fun toggleCollection(anime: AnimeSearchResult, collectionId: String) {
        val prof = _ui.value.activeProfile ?: return
        val now = nowUnix()
        val lib = _ui.value.library
        val alId = anime.anilistId
        val nextCatalog = lib.catalog + (alId to (lib.catalog[alId]?.mergeWith(anime) ?: anime))
        val removals = lib.collectionRemovals.mapValues { it.value.toMutableMap() }.toMutableMap()
        var added = false
        val nextCols = lib.collections.map { col ->
            if (col.id != collectionId) col
            else if (alId in col.items) {
                removals.getOrPut(collectionId) { mutableMapOf() }[alId] = now
                col.copy(
                    items = col.items.filterNot { it == alId },
                    updatedAt = now,
                    itemUpdatedAt = col.itemUpdatedAt - alId
                )
            } else {
                added = true
                removals[collectionId]?.remove(alId)
                col.copy(
                    items = listOf(alId) + col.items,
                    updatedAt = now,
                    itemUpdatedAt = col.itemUpdatedAt + (alId to now)
                )
            }
        }
        val next = lib.copy(collections = nextCols, catalog = nextCatalog, collectionRemovals = removals)
        store.saveLibrary(prof.id, next)
        _ui.update { it.copy(library = next) }
        scheduleDebouncedSync()
        refreshLatestEpisodes()
    }

    fun createCollection(name: String) {
        val prof = _ui.value.activeProfile ?: return
        val trimmed = name.trim()
        if (trimmed.isBlank()) return
        val lib = _ui.value.library
        val id = slugify(trimmed, "col", lib.collections.map { it.id }.toSet())
        val next = lib.copy(collections = lib.collections + AnimeCollection(id, trimmed, updatedAt = nowUnix()))
        store.saveLibrary(prof.id, next)
        _ui.update { it.copy(library = next) }
        scheduleDebouncedSync()
    }

    fun renameCollection(colId: String, newName: String) {
        val prof = _ui.value.activeProfile ?: return
        val trimmed = newName.trim()
        if (trimmed.isBlank()) return
        val lib = _ui.value.library
        val next = lib.copy(collections = lib.collections.map {
            if (it.id == colId) it.copy(name = trimmed, updatedAt = nowUnix()) else it
        })
        store.saveLibrary(prof.id, next)
        _ui.update { it.copy(library = next) }
        scheduleDebouncedSync()
    }

    fun deleteCollection(colId: String) {
        val prof = _ui.value.activeProfile ?: return
        val now = nowUnix()
        val lib = _ui.value.library
        val next = lib.copy(
            collections = lib.collections.filterNot { it.id == colId },
            deletedCollectionIds = lib.deletedCollectionIds + (colId to now)
        )
        store.saveLibrary(prof.id, next)
        _ui.update { it.copy(library = next) }
        scheduleDebouncedSync()
        refreshLatestEpisodes()
    }

    // --- Episode Range Parser (matches history.rs::resolve_episode_selection) ---
    fun resolveEpisodeSelection(spec: String, available: List<String>): List<String> {
        if (available.isEmpty()) return emptyList()
        val out = linkedSetOf<String>()
        for (rawTok in spec.trim().split(Regex("""[\s,]+"""))) {
            val tok = rawTok.trim()
            if (tok.isBlank()) continue
            fun mapSpecial(v: String): String = when (v) {
                "0" -> available.first()
                "-1" -> available.last()
                else -> v
            }
            if (tok == "-1") {
                out.add(available.last())
                continue
            }
            val dashIdx = tok.indexOf('-', startIndex = 1)
            if (dashIdx > 0) {
                val startEp = mapSpecial(tok.substring(0, dashIdx))
                val endEp = mapSpecial(tok.substring(dashIdx + 1))
                val sIdx = available.indexOf(startEp)
                val eIdx = available.indexOf(endEp)
                if (sIdx >= 0 && eIdx >= 0) {
                    val lo = minOf(sIdx, eIdx)
                    val hi = maxOf(sIdx, eIdx)
                    for (i in lo..hi) out.add(available[i])
                }
            } else {
                val ep = mapSpecial(tok)
                if (ep in available) out.add(ep)
            }
        }
        return out.toList()
    }

    private fun placeholderFromId(id: String, title: String): AnimeSearchResult {
        val kind = when {
            id.startsWith("mv_") -> MediaKind.Movie
            id.startsWith("tv_") -> MediaKind.Series
            else -> MediaKind.Anime
        }
        val imdb = id.removePrefix("mv_").removePrefix("tv_").takeIf { it != id && it.startsWith("tt") }
        return AnimeSearchResult(
            animeId = if (kind.isCinema()) id else "$id::",
            anilistId = id,
            title = title,
            format = when (kind) {
                MediaKind.Movie -> "MOVIE"
                MediaKind.Series -> "SERIES"
                MediaKind.Anime -> ""
            },
            mediaKind = kind,
            imdbId = imdb
        )
    }

    // --- Playback (Online + Offline + Fast Subtitle + Background Hot-Attach + AniSkip) ---
    fun playContinueWatching(entry: WatchHistoryEntry) {
        val anime = _ui.value.library.catalog[entry.anilistId]
            ?: placeholderFromId(entry.anilistId, entry.title)
        if (entry.resume != null) {
            playEpisode(anime, entry.epNo)
        } else if (anime.isMovie()) {
            playEpisode(anime, "1", listOf("1"))
        } else {
            // Finished this ep -> open next episode if available
            viewModelScope.launch(Dispatchers.IO) {
                var resolved = anime
                val eps = if (resolved.isSeries()) {
                    val imdb = CinemaClient.extractImdbId(resolved)
                    val meta = if (imdb != null) runCatching { CinemaClient.fetchMeta(imdb, MediaKind.Series) }.getOrNull() else null
                    if (meta != null) resolved = resolved.mergeWith(meta.first)
                    meta?.second?.map { it.token }.orEmpty()
                } else {
                    if (resolved.miruroId.isBlank()) {
                        val found = runCatching { MiruroClient.search(_ui.value.settings.miruroBase, resolved.title, false) }.getOrNull()
                        found?.firstOrNull { it.anilistId == entry.anilistId }?.let { resolved = resolved.mergeWith(it) }
                    }
                    if (resolved.miruroId.isNotBlank()) {
                        runCatching { MiruroClient.fetchEpisodes(_ui.value.settings.miruroBase, resolved.miruroId) }.getOrDefault(emptyList())
                    } else emptyList()
                }
                val idx = eps.indexOf(entry.epNo)
                val nextEp = if (idx >= 0 && idx < eps.lastIndex) eps[idx + 1] else entry.epNo
                playEpisode(resolved, nextEp, eps)
            }
        }
    }

    fun playOfflineDownload(saved: SavedDownload) {
        val prof = _ui.value.activeProfile

        viewModelScope.launch(Dispatchers.IO) {
            var resolvedSaved = saved
            val initialFile = File(resolvedSaved.videoPath)
            if (!initialFile.isFile || !initialFile.canRead()) {
                downloadManager.refreshSavedDownloads(_ui.value.library.catalog)
                val refreshed = downloadManager.findSavedEpisode(saved.anilistId, saved.title, saved.episode)
                if (refreshed == null || !File(refreshed.videoPath).let { it.isFile && it.canRead() }) {
                    showError("Offline file not found on device")
                    return@launch
                }
                resolvedSaved = refreshed
            }

            val anime = _ui.value.library.catalog[resolvedSaved.anilistId]
                ?: placeholderFromId(resolvedSaved.anilistId, resolvedSaved.title).copy(
                    animeId = resolvedSaved.animeId.ifBlank { resolvedSaved.anilistId },
                    malId = resolvedSaved.malId,
                    coverUrl = resolvedSaved.coverUrl
                )
            val resume = prof?.let { store.loadResumeFor(it.id, anime.anilistId, resolvedSaved.episode) }
            val validAudioPath = resolvedSaved.audioPath
                ?.takeIf { it.isNotBlank() && File(it).let { f -> f.isFile && f.length() > 0L } }
                .orEmpty()
            val cand = StreamCandidate(
                quality = "Offline",
                server = "Saved on Device",
                videoUrl = resolvedSaved.videoPath,
                audioUrl = validAudioPath,
                isHls = false,
                skipTimes = resolvedSaved.skipTimes
            )
            val resolvedSub = if (!resolvedSaved.subtitlePath.isNullOrBlank() && File(resolvedSaved.subtitlePath).exists()) {
                ResolvedSubtitle.LocalExternalArabic(resolvedSaved.subtitlePath, "Offline AR")
            } else ResolvedSubtitle.None

            val (effectiveSub, cues) = if (resolvedSub != ResolvedSubtitle.None) {
                resolvedSub to SubtitleEngine.loadCuesForResolved(resolvedSub)
            } else {
                val embeddedCues = MediaMuxerHelper.extractEmbeddedSubtitles(File(resolvedSaved.videoPath))
                if (embeddedCues.isNotEmpty()) {
                    ResolvedSubtitle.LocalExternalArabic(resolvedSaved.videoPath, "Embedded AR") to embeddedCues
                } else {
                    ResolvedSubtitle.None to emptyList()
                }
            }
            val skipSegs = MiruroClient.parseSkipSegments(resolvedSaved.skipTimes)
            if (prof != null && anime.anilistId.isNotBlank()) {
                store.updateHistory(prof.id, anime.anilistId, resolvedSaved.episode, anime.title)
                _ui.update { it.copy(history = store.loadHistory(prof.id)) }
                scheduleDebouncedSync()
            }
            val session = PlaybackSession(
                anime = anime,
                episode = resolvedSaved.episode,
                allEpisodes = listOf(resolvedSaved.episode),
                mode = _ui.value.settings.mode,
                candidates = listOf(cand),
                selectedIndex = 0,
                resolvedSubtitle = effectiveSub,
                subtitleCues = cues,
                skipSegments = skipSegs,
                isOffline = true,
                initialSeekMs = ((resume?.posSecs ?: 0.0) * 1000.0).toLong(),
                subDelayMs = store.loadSavedSubDelayMs(anime.anilistId)
                    ?: if (_ui.value.settings.autoSubSync) 0L else (_ui.value.settings.defaultSubDelaySecs * 1000.0).toLong()
            )
            _ui.update { it.copy(activeSession = session, miniPlayerActive = false, navBackStack = pushTabOntoBackStack(it, NavTab.NowPlaying), currentTab = NavTab.NowPlaying) }
        }
    }

    fun playEpisode(anime: AnimeSearchResult, epNo: String, knownEpisodes: List<String> = emptyList()) {
        // Check offline saved copy first!
        val saved = downloadManager.findSavedEpisode(anime.anilistId, anime.title, epNo)
        if (saved != null) {
            playOfflineDownload(saved)
            return
        }

        subtitleBgJob?.cancel()
        val settings = _ui.value.settings
        val prof = _ui.value.activeProfile

        viewModelScope.launch(Dispatchers.IO) {
            _ui.update {
                it.copy(
                    busyMessage = when {
                        anime.isMovieDisplay() -> "Loading ${anime.title}..."
                        anime.isSeries() -> "Loading ${anime.title} $epNo..."
                        else -> "Loading ${anime.title} Ep $epNo..."
                    }
                )
            }
            try {
                var resolved = anime
                val allEps: List<String>
                val candidates: List<StreamCandidate>
                val skipStr: String

                if (resolved.isCinema()) {
                    var fetchedSeriesEps: List<String> = emptyList()
                    if (resolved.tmdbId.isNullOrBlank()) {
                        val imdb = CinemaClient.extractImdbId(resolved)
                        val meta = if (imdb != null) runCatching { CinemaClient.fetchMeta(imdb, resolved.inferredMediaKind()) }.getOrNull() else null
                        if (meta != null) {
                            resolved = resolved.mergeWith(meta.first)
                            fetchedSeriesEps = meta.second.map { it.token }
                        }
                    }
                    upsertCatalog(resolved)
                    allEps = knownEpisodes.ifEmpty {
                        if (resolved.isMovie()) listOf("1")
                        else _ui.value.detailsEpisodes.takeIf { _ui.value.detailsAnime?.anilistId == resolved.anilistId && it.isNotEmpty() }
                            ?: fetchedSeriesEps.ifEmpty {
                                val imdb = CinemaClient.extractImdbId(resolved)
                                val meta = if (imdb != null) runCatching { CinemaClient.fetchMeta(imdb, MediaKind.Series) }.getOrNull() else null
                                meta?.second?.map { it.token }?.ifEmpty { listOf(epNo) } ?: listOf(epNo)
                            }
                    }
                    candidates = CinemaClient.fetchStreams(resolved, epNo)
                    skipStr = ""
                    if (candidates.isEmpty()) throw IllegalStateException(
                        if (resolved.isMovie()) "No streams found for ${resolved.title}"
                        else "No streams found for ${resolved.title} ($epNo)"
                    )
                } else {
                    if (resolved.miruroId.isBlank()) {
                        val found = MiruroClient.search(settings.miruroBase, resolved.title, false)
                        val match = found.firstOrNull { it.anilistId == resolved.anilistId } ?: found.firstOrNull()
                            ?: throw IllegalStateException("Show not found on Miruro")
                        resolved = resolved.mergeWith(match)
                    }
                    upsertCatalog(resolved)

                    allEps = knownEpisodes.ifEmpty {
                        _ui.value.detailsEpisodes.takeIf { _ui.value.detailsAnime?.anilistId == resolved.anilistId && it.isNotEmpty() }
                            ?: runCatching { MiruroClient.fetchEpisodes(settings.miruroBase, resolved.miruroId) }.getOrDefault(listOf(epNo))
                    }
                    val fetched = MiruroClient.fetchStreams(settings.miruroBase, resolved.miruroId, epNo, settings.mode)
                    candidates = fetched.first
                    skipStr = fetched.second
                    if (candidates.isEmpty()) throw IllegalStateException("No streams found for Episode $epNo")
                }

                val chosenIdx = MiruroClient.selectQualityIndex(candidates, settings.quality)
                val chosen = candidates[chosenIdx]

                // Update watch history immediately
                if (prof != null && resolved.anilistId.isNotBlank()) {
                    store.updateHistory(prof.id, resolved.anilistId, epNo, resolved.title)
                    _ui.update { it.copy(history = store.loadHistory(prof.id), cwHidden = store.loadCwHidden(prof.id)) }
                    scheduleDebouncedSync()
                }

                val resume = prof?.let { store.loadResumeFor(it.id, resolved.anilistId, epNo) }
                val mediaKind = resolved.inferredMediaKind()
                val imdbId = CinemaClient.extractImdbId(resolved)
                val (fastSub, needsBg) = SubtitleEngine.resolveFast(store, resolved.title, epNo, settings.mode, chosen, candidates, settings, mediaKind)
                val initialCues = SubtitleEngine.loadCuesForResolved(fastSub, chosen.referer, chosen.origin)
                val initialSkips = MiruroClient.parseSkipSegments(skipStr)

                val session = PlaybackSession(
                    anime = resolved,
                    episode = epNo,
                    allEpisodes = allEps,
                    mode = settings.mode,
                    candidates = candidates,
                    selectedIndex = chosenIdx,
                    resolvedSubtitle = fastSub,
                    subtitleCues = initialCues,
                    subtitleLoading = needsBg,
                    skipSegments = initialSkips,
                    isOffline = false,
                    initialSeekMs = ((resume?.posSecs ?: 0.0) * 1000.0).toLong(),
                    subDelayMs = store.loadSavedSubDelayMs(resolved.anilistId)
                        ?: if (settings.autoSubSync) 0L else (settings.defaultSubDelaySecs * 1000.0).toLong()
                )
                _ui.update { it.copy(activeSession = session, miniPlayerActive = false, navBackStack = pushTabOntoBackStack(it, NavTab.NowPlaying), currentTab = NavTab.NowPlaying, busyMessage = null) }

                // Background AniSkip v2 enrichment
                if (resolved.malId.isNotBlank()) {
                    launch {
                        val aniSkip = ExternalApis.fetchAniSkipSegments(resolved.malId, epNo)
                        if (aniSkip.isNotEmpty()) {
                            _ui.update { cur ->
                                val s = cur.activeSession ?: return@update cur
                                if (s.anime.anilistId != resolved.anilistId || s.episode != epNo) return@update cur
                                val merged = s.skipSegments.toMutableList()
                                for (seg in aniSkip) {
                                    val existingOp = merged.indexOfFirst { it.kind == "op" }
                                    if (seg.kind == "op" && existingOp >= 0 && (merged[existingOp].endSecs - merged[existingOp].startSecs) < 45.0 && (seg.endSecs - seg.startSecs) in 60.0..135.0) {
                                        merged[existingOp] = seg
                                    } else if (merged.none { it.kind == seg.kind }) {
                                        merged.add(seg)
                                    }
                                }
                                cur.copy(activeSession = s.copy(skipSegments = merged))
                            }
                        }
                    }
                }

                // Background full Arabic subtitle fetch/auto-sync/GTX translation & hot-attach!
                if (needsBg) {
                    subtitleBgJob = launch {
                        val fullSub = SubtitleEngine.resolveFull(
                            store,
                            resolved.title,
                            epNo,
                            settings.mode,
                            chosen,
                            candidates,
                            settings,
                            mediaKind,
                            imdbId,
                            SubtitleEngine.buildTitleAliases(resolved)
                        )
                        val fullCues = SubtitleEngine.loadCuesForResolved(fullSub, chosen.referer, chosen.origin)
                        _ui.update { cur ->
                            val s = cur.activeSession ?: return@update cur
                            if (s.anime.anilistId != resolved.anilistId || s.episode != epNo) return@update cur
                            cur.copy(activeSession = s.copy(resolvedSubtitle = fullSub, subtitleCues = fullCues, subtitleLoading = false))
                        }
                    }
                }
            } catch (e: Exception) {
                _ui.update { it.copy(busyMessage = null) }
                showError(e.message ?: "Playback failed")
            }
        }
    }

    fun selectStreamCandidate(index: Int) {
        val s = _ui.value.activeSession ?: return
        if (index !in s.candidates.indices) return
        val cand = s.candidates[index]
        _ui.update { it.copy(activeSession = s.copy(selectedIndex = index, subtitleLoading = true, subOptions = emptyList())) }
        subtitleBgJob?.cancel()
        subtitleBgJob = viewModelScope.launch(Dispatchers.IO) {
            val fullSub = SubtitleEngine.resolveFull(
                store,
                s.anime.title,
                s.episode,
                s.mode,
                cand,
                s.candidates,
                _ui.value.settings,
                s.anime.inferredMediaKind(),
                CinemaClient.extractImdbId(s.anime),
                SubtitleEngine.buildTitleAliases(s.anime)
            )
            val cues = SubtitleEngine.loadCuesForResolved(fullSub, cand.referer, cand.origin)
            val autoSyncedNewSub = _ui.value.settings.autoSubSync && (
                fullSub is ResolvedSubtitle.LocalAutoTranslatedArabic ||
                    (fullSub is ResolvedSubtitle.LocalExternalArabic &&
                        (fullSub.syncNote.startsWith("Auto-sync") || fullSub.syncNote.startsWith("Synced")))
                )
            if (autoSyncedNewSub) {
                store.saveSubDelayMs(s.anime.anilistId, 0L)
            }
            _ui.update { cur ->
                val active = cur.activeSession ?: return@update cur
                if (active.anime.anilistId != s.anime.anilistId || active.episode != s.episode) return@update cur
                cur.copy(
                    activeSession = active.copy(
                        resolvedSubtitle = fullSub,
                        subtitleCues = cues,
                        subDelayMs = if (autoSyncedNewSub) 0L else active.subDelayMs,
                        subtitleLoading = false
                    )
                )
            }
        }
    }

    fun loadSubtitleOptions(force: Boolean = false) {
        val s = _ui.value.activeSession ?: return
        if (s.isOffline) return
        if (!force && s.subOptions.isNotEmpty()) return
        _ui.update { cur ->
            val active = cur.activeSession ?: return@update cur
            cur.copy(activeSession = active.copy(subOptionsLoading = true))
        }
        viewModelScope.launch(Dispatchers.IO) {
            val opts = runCatching {
                SubtitleEngine.listArabicSubtitleOptions(
                    s.anime.title,
                    s.episode,
                    s.candidates,
                    s.selectedIndex,
                    s.anime.inferredMediaKind(),
                    CinemaClient.extractImdbId(s.anime),
                    SubtitleEngine.buildTitleAliases(s.anime)
                )
            }.getOrDefault(emptyList())
            _ui.update { cur ->
                val active = cur.activeSession ?: return@update cur
                if (active.anime.anilistId != s.anime.anilistId || active.episode != s.episode) return@update cur
                cur.copy(activeSession = active.copy(subOptions = opts, subOptionsLoading = false))
            }
        }
    }

    fun applySubtitleOption(opt: ArabicSubOption) {
        val s = _ui.value.activeSession ?: return
        val cand = s.activeCandidate ?: return
        _ui.update { cur ->
            val active = cur.activeSession ?: return@update cur
            cur.copy(activeSession = active.copy(subtitleLoading = true, subOptionsLoading = true))
        }
        subtitleBgJob?.cancel()
        subtitleBgJob = viewModelScope.launch(Dispatchers.IO) {
            val resolved = runCatching {
                SubtitleEngine.applyArabicSubtitleOption(
                    store,
                    s.anime.title,
                    s.episode,
                    opt,
                    cand,
                    s.candidates,
                    _ui.value.settings,
                    s.anime.inferredMediaKind()
                )
            }.getOrDefault(ResolvedSubtitle.None)
            val cues = SubtitleEngine.loadCuesForResolved(resolved, cand.referer, cand.origin)
            if (resolved != ResolvedSubtitle.None) {
                store.saveSubDelayMs(s.anime.anilistId, 0L)
            }
            _ui.update { cur ->
                val active = cur.activeSession ?: return@update cur
                if (active.anime.anilistId != s.anime.anilistId || active.episode != s.episode) return@update cur
                cur.copy(
                    activeSession = active.copy(
                        resolvedSubtitle = resolved,
                        subtitleCues = cues,
                        subDelayMs = if (resolved != ResolvedSubtitle.None) 0L else active.subDelayMs,
                        subtitleLoading = false,
                        subOptionsLoading = false
                    )
                )
            }
            if (resolved == ResolvedSubtitle.None) {
                showError("Failed loading selected subtitle")
            }
        }
    }

    fun clearAndRefetchSubtitle() {
        val s = _ui.value.activeSession ?: return
        if (s.isOffline) return
        val cand = s.activeCandidate ?: return
        val mediaKind = s.anime.inferredMediaKind()
        _ui.update { cur ->
            val active = cur.activeSession ?: return@update cur
            cur.copy(activeSession = active.copy(subtitleLoading = true, subOptions = emptyList()))
        }
        subtitleBgJob?.cancel()
        subtitleBgJob = viewModelScope.launch(Dispatchers.IO) {
            SubtitleEngine.clearCachedSubtitles(store, s.anime.title, s.episode, mediaKind)
            val fullSub = SubtitleEngine.resolveFull(
                store,
                s.anime.title,
                s.episode,
                s.mode,
                cand,
                s.candidates,
                _ui.value.settings,
                mediaKind,
                CinemaClient.extractImdbId(s.anime),
                SubtitleEngine.buildTitleAliases(s.anime)
            )
            val cues = SubtitleEngine.loadCuesForResolved(fullSub, cand.referer, cand.origin)
            val autoSyncedNewSub = _ui.value.settings.autoSubSync && (
                fullSub is ResolvedSubtitle.LocalAutoTranslatedArabic ||
                    (fullSub is ResolvedSubtitle.LocalExternalArabic &&
                        (fullSub.syncNote.startsWith("Auto-sync") || fullSub.syncNote.startsWith("Synced")))
                )
            if (autoSyncedNewSub) {
                store.saveSubDelayMs(s.anime.anilistId, 0L)
            }
            _ui.update { cur ->
                val active = cur.activeSession ?: return@update cur
                if (active.anime.anilistId != s.anime.anilistId || active.episode != s.episode) return@update cur
                cur.copy(
                    activeSession = active.copy(
                        resolvedSubtitle = fullSub,
                        subtitleCues = cues,
                        subDelayMs = if (autoSyncedNewSub) 0L else active.subDelayMs,
                        subtitleLoading = false
                    )
                )
            }
        }
    }

    fun switchSessionEpisode(delta: Int) {
        val s = _ui.value.activeSession ?: return
        val idx = s.allEpisodes.indexOf(s.episode)
        val target = s.allEpisodes.getOrNull(idx + delta) ?: return
        playEpisode(s.anime, target, s.allEpisodes)
    }

    fun adjustSubDelay(deltaMs: Long) {
        _ui.update { cur ->
            val s = cur.activeSession ?: return@update cur
            val updated = (s.subDelayMs + deltaMs).coerceIn(-180_000L, 180_000L)
            store.saveSubDelayMs(s.anime.anilistId, updated)
            cur.copy(activeSession = s.copy(subDelayMs = updated))
        }
    }

    fun resetSubDelay() {
        _ui.update { cur ->
            val s = cur.activeSession ?: return@update cur
            store.saveSubDelayMs(s.anime.anilistId, 0L)
            cur.copy(activeSession = s.copy(subDelayMs = 0L))
        }
    }

    fun forceAutoTranslateEnglish() {
        val s = _ui.value.activeSession ?: return
        val enUrl = (s.activeCandidate?.subtitle as? RawSubtitleRef.AutoTranslateEnglish)?.url
            ?: s.candidates.firstNotNullOfOrNull { (it.subtitle as? RawSubtitleRef.AutoTranslateEnglish)?.url }
        if (enUrl.isNullOrBlank()) {
            showError("No English reference subtitle found on this stream")
            return
        }
        applySubtitleOption(
            ArabicSubOption(
                provider = "Auto-Translate",
                label = "EN → AR Auto",
                origin = ArabicSubOrigin.StreamAutoTranslateEnglish(enUrl)
            )
        )
    }

    fun toggleCaptions() {
        _ui.update { cur ->
            val s = cur.activeSession ?: return@update cur
            cur.copy(activeSession = s.copy(captionsVisible = !s.captionsVisible))
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        _ui.update { cur ->
            val s = cur.activeSession ?: return@update cur
            cur.copy(activeSession = s.copy(playbackSpeed = speed))
        }
    }

    fun dismissMiniPlayer() {
        _ui.update { it.copy(activeSession = null, miniPlayerActive = false, isPlayerFullscreen = false) }
    }

    fun onSaveResumePosition(
        posSecs: Double,
        durSecs: Double,
        ended: Boolean,
        reason: PlaybackSyncReason = PlaybackSyncReason.LOCAL_ONLY
    ) {
        val prof = _ui.value.activeProfile ?: return
        val s = _ui.value.activeSession ?: return
        if (s.anime.anilistId.isBlank()) return
        val safePosSecs = if (posSecs.isFinite() && posSecs > 0.0) posSecs else 0.0
        val safeDurSecs = if (durSecs.isFinite() && durSecs > 0.0) durSecs else 0.0
        val isCompleted = ended || (safeDurSecs > 0.0 && (safePosSecs / safeDurSecs) >= 0.90)
        val atPlaybackEnd = ended && safeDurSecs > 0.0 && safePosSecs >= (safeDurSecs - 1.0)
        _ui.update { cur ->
            val curSess = cur.activeSession ?: return@update cur
            if (curSess.anime.anilistId == s.anime.anilistId && curSess.episode == s.episode) {
                cur.copy(
                    activeSession = curSess.copy(
                        initialSeekMs = if (atPlaybackEnd) 0L else (safePosSecs * 1000.0).toLong()
                    ),
                    miniPlayerActive = if (atPlaybackEnd) false else cur.miniPlayerActive
                )
            } else cur
        }
        viewModelScope.launch(Dispatchers.IO) {
            withContext(NonCancellable) {
                if (isCompleted) {
                    store.deleteResumeFor(prof.id, s.anime.anilistId, s.episode)
                    // Auto-hide if it was the final episode
                    val isFinal = s.allEpisodes.lastOrNull() == s.episode
                    if (isFinal) {
                        val entry = store.loadHistory(prof.id).firstOrNull { it.anilistId == s.anime.anilistId }
                        if (entry != null) store.hideFromContinueWatching(prof.id, entry)
                    }
                } else if (safeDurSecs > 0.0) {
                    store.saveResumePosition(prof.id, s.anime.anilistId, s.episode, safePosSecs, safeDurSecs)
                }
                _ui.update { it.copy(history = store.loadHistory(prof.id), cwHidden = store.loadCwHidden(prof.id)) }
                when (reason) {
                    PlaybackSyncReason.LOCAL_ONLY -> Unit
                    PlaybackSyncReason.PERIODIC -> syncPlaybackProgress(
                        mediaId = s.anime.anilistId,
                        episode = s.episode,
                        posSecs = safePosSecs,
                        completed = isCompleted,
                        force = false
                    )
                    PlaybackSyncReason.PAUSE,
                    PlaybackSyncReason.LEAVE_OR_BG,
                    PlaybackSyncReason.SEEK_SETTLED,
                    PlaybackSyncReason.COMPLETED -> syncPlaybackProgress(
                        mediaId = s.anime.anilistId,
                        episode = s.episode,
                        posSecs = safePosSecs,
                        completed = isCompleted,
                        force = true
                    )
                }
            }
        }
    }

    // --- Pre-Download Quality & Size Preview Modal ---
    fun openDownloadQualityModal(anime: AnimeSearchResult, episodes: List<String>) {
        if (episodes.isEmpty()) return
        if (!store.hasStorageAccessFor()) {
            pendingDownloadRequest = anime to episodes
            _ui.update {
                it.copy(
                    hasStorageAccess = false,
                    storagePermissionPromptNonce = it.storagePermissionPromptNonce + 1
                )
            }
            showInfo(stringsFor(_ui.value.settings.language).storagePermissionNeeded)
            return
        }
        _ui.update {
            it.copy(
                downloadModal = DownloadQualityModalState(
                    anime = anime,
                    episodes = episodes,
                    probing = true,
                    selectedQualityPref = _ui.value.settings.quality
                )
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                var resolved = anime
                val probeEp = episodes.first()
                val cands = if (resolved.isCinema()) {
                    CinemaClient.fetchStreams(resolved, probeEp)
                } else {
                    if (resolved.miruroId.isBlank()) {
                        val found = MiruroClient.search(_ui.value.settings.miruroBase, resolved.title, false)
                        val match = found.firstOrNull { it.anilistId == resolved.anilistId } ?: found.firstOrNull()
                            ?: throw IllegalStateException("Show not found on Miruro")
                        resolved = resolved.mergeWith(match)
                    }
                    MiruroClient.fetchStreams(_ui.value.settings.miruroBase, resolved.miruroId, probeEp, _ui.value.settings.mode).first
                }
                val defIdx = MiruroClient.selectQualityIndex(cands, _ui.value.settings.quality)
                _ui.update { cur ->
                    val m = cur.downloadModal ?: return@update cur
                    cur.copy(downloadModal = m.copy(anime = resolved, probing = false, candidates = cands, selectedCandidateIndex = defIdx))
                }
                // Asynchronously estimate full episode size per candidate!
                cands.forEachIndexed { idx, cand ->
                    launch {
                        val bytes = runCatching { downloadManager.estimateCandidateTotalBytes(cand) }.getOrDefault(0L)
                        if (bytes > 0L) {
                            _ui.update { cur ->
                                val m = cur.downloadModal ?: return@update cur
                                cur.copy(downloadModal = m.copy(estimatedSizes = m.estimatedSizes + (idx to bytes)))
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                _ui.update { cur ->
                    val m = cur.downloadModal ?: return@update cur
                    cur.copy(downloadModal = m.copy(probing = false, error = e.message ?: "Failed to probe streams"))
                }
            }
        }
    }

    fun selectDownloadCandidate(idx: Int) {
        _ui.update { cur ->
            val m = cur.downloadModal ?: return@update cur
            cur.copy(downloadModal = m.copy(selectedCandidateIndex = idx))
        }
    }

    fun selectDownloadQualityPref(q: String) {
        _ui.update { cur ->
            val m = cur.downloadModal ?: return@update cur
            cur.copy(downloadModal = m.copy(selectedQualityPref = q))
        }
    }

    fun closeDownloadModal() = _ui.update { it.copy(downloadModal = null) }

    fun confirmStartDownloads() {
        val m = _ui.value.downloadModal ?: return
        if (!store.hasStorageAccessFor()) {
            pendingDownloadRequest = m.anime to m.episodes
            _ui.update {
                it.copy(
                    downloadModal = null,
                    hasStorageAccess = false,
                    storagePermissionPromptNonce = it.storagePermissionPromptNonce + 1
                )
            }
            showInfo(stringsFor(_ui.value.settings.language).storagePermissionNeeded)
            return
        }
        val settings = _ui.value.settings
        _ui.update {
            it.copy(
                downloadModal = null,
                notificationPermissionPromptNonce = it.notificationPermissionPromptNonce + 1
            )
        }
        if (m.episodes.size == 1) {
            val cand = m.candidates.getOrNull(m.selectedCandidateIndex)
            val est = m.estimatedSizes[m.selectedCandidateIndex] ?: 0L
            downloadManager.enqueue(m.anime, m.episodes.first(), cand?.quality ?: m.selectedQualityPref, settings, cand, est)
        } else {
            val matchedIdx = MiruroClient.selectQualityIndex(m.candidates, m.selectedQualityPref)
            val firstEpEst = m.estimatedSizes[matchedIdx] ?: 0L
            m.episodes.forEachIndexed { idx, ep ->
                downloadManager.enqueue(
                    m.anime,
                    ep,
                    m.selectedQualityPref,
                    settings,
                    null,
                    if (idx == 0) firstEpEst else 0L
                )
            }
        }
        val queuedMsg = when {
            m.anime.isMovieDisplay(m.episodes.size.takeIf { it > 0 }) -> "Queued ${m.anime.title} for download"
            m.anime.isSeries() && m.episodes.size == 1 -> "Queued ${m.anime.title} ${m.episodes.first()} for download"
            else -> "Queued ${m.episodes.size} episode(s) for download"
        }
        showInfo(queuedMsg)
    }

    fun resumeOrRetryDownload(job: DownloadJob) {
        val anime = _ui.value.library.catalog[job.anilistId]
            ?: placeholderFromId(job.anilistId, job.title).copy(
                animeId = job.animeId.ifBlank { job.anilistId },
                malId = job.malId,
                format = job.format
            )
        downloadManager.resume(job.id, anime, _ui.value.settings)
    }

    // --- Release Countdown / Schedule ---
    fun lookupSchedule(query: String) {
        val q = query.trim()
        _ui.update { it.copy(scheduleQuery = query) }
        if (q.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            _ui.update { it.copy(scheduleLoading = true) }
            try {
                val res = ExternalApis.fetchAnimeSchedule(q)
                _ui.update { it.copy(scheduleResults = res, scheduleLoading = false) }
            } catch (e: Exception) {
                _ui.update { it.copy(scheduleLoading = false) }
                showError(e.message ?: "Schedule lookup failed")
            }
        }
    }

    // --- Profile Avatars & Admin User Management ---
    fun updateAvatarFromUri(targetProfileId: String, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val bytes = getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("Could not read selected photo")
                val encoded = SyncBackend.encodeAvatarImage(bytes)
                setProfileAvatar(targetProfileId, encoded)
            } catch (e: Exception) {
                showError(e.message ?: "Avatar upload failed")
            }
        }
    }

    fun setProfileAvatar(targetProfileId: String, avatarValue: String?) {
        val active = _ui.value.activeProfile ?: return
        val pinHash = _ui.value.activePinHash
        val syncUrl = _ui.value.syncServerUrl

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val accounts = store.loadAccounts().map { acc ->
                    if (acc.id == targetProfileId) acc.copy(avatar = avatarValue, updatedAt = nowUnix()) else acc
                }
                store.saveAccounts(accounts)
                if (syncUrl.isNotBlank()) {
                    if (targetProfileId == active.id) {
                        SyncBackend.updateAvatarRemote(syncUrl, active.id, pinHash, avatarValue)
                    } else if (active.isAdmin) {
                        SyncBackend.pushAdminAccounts(syncUrl, pinHash, accounts, active.id)
                    }
                }
                val updatedPubs = accounts.map { PublicProfile.fromAccount(it) }
                val updatedActive = if (_ui.value.activeProfile?.id == targetProfileId) {
                    _ui.value.activeProfile?.copy(avatar = avatarValue)
                } else _ui.value.activeProfile
                if (_ui.value.sessionPersisted && targetProfileId == active.id && updatedActive != null) {
                    store.saveSession(SavedSession(updatedActive.id, pinHash, updatedActive))
                }
                _ui.update { cur ->
                    cur.copy(
                        localAccounts = accounts,
                        profiles = updatedPubs,
                        activeProfile = if (cur.activeProfile?.id == targetProfileId) {
                            cur.activeProfile.copy(avatar = avatarValue)
                        } else cur.activeProfile
                    )
                }
                showInfo("Profile photo updated")
            } catch (e: Exception) {
                showError(e.message ?: "Failed to update avatar")
            }
        }
    }

    fun adminAddUser(name: String, pin: String, avatar: String?) {
        val active = _ui.value.activeProfile ?: return
        if (!active.isAdmin) return
        val trimmed = name.trim()
        val normPin = normalizePinDigits(pin)
        if (trimmed.isBlank()) {
            showError("Name cannot be empty")
            return
        }
        if (!isValidPin(normPin)) {
            showError("PIN must be 4 digits")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val current = store.loadAccounts().toMutableList()
            val id = uniqueProfileId(trimmed, current.map { it.id }.toSet())
            current.add(
                AccountProfile(
                    id = id,
                    name = trimmed,
                    isAdmin = false,
                    pinHash = hashPin(id, normPin),
                    usingDefaultPin = false,
                    avatar = avatar,
                    updatedAt = nowUnix()
                )
            )
            persistAndPushAdminAccounts(current, "User \"$trimmed\" added")
        }
    }

    fun adminRenameUser(userId: String, newName: String) {
        val active = _ui.value.activeProfile ?: return
        if (!active.isAdmin || newName.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val current = store.loadAccounts().map {
                if (it.id == userId) it.copy(name = newName.trim(), updatedAt = nowUnix()) else it
            }
            persistAndPushAdminAccounts(current, "User renamed")
        }
    }

    fun changeOwnPin(currentPin: String, newPin: String, confirmPin: String, onSuccess: () -> Unit = {}) {
        val active = _ui.value.activeProfile ?: return
        val normCur = normalizePinDigits(currentPin)
        val normNew = normalizePinDigits(newPin)
        val normConf = normalizePinDigits(confirmPin)
        if (!isValidPin(normCur) || !isValidPin(normNew) || !isValidPin(normConf)) {
            showError("Password must be exactly 4 digits")
            return
        }
        if (normNew != normConf) {
            showError("New PIN and confirmation do not match")
            return
        }
        val currentHash = hashPin(active.id, normCur)
        val expectedHash = _ui.value.activePinHash.ifBlank {
            store.loadAccounts().firstOrNull { it.id == active.id }?.pinHash.orEmpty()
        }
        if (expectedHash.isBlank() || !currentHash.equals(expectedHash, ignoreCase = true)) {
            showError("Current 4-digit PIN is incorrect")
            return
        }
        val newHash = hashPin(active.id, normNew)
        val url = _ui.value.syncServerUrl
        viewModelScope.launch(Dispatchers.IO) {
            val updatedAccounts = store.loadAccounts().map { acc ->
                if (acc.id == active.id) acc.copy(pinHash = newHash, usingDefaultPin = false, updatedAt = nowUnix()) else acc
            }
            if (url.isNotBlank()) {
                try {
                    try {
                        SyncBackend.updatePinRemote(url, active.id, currentHash, newHash)
                    } catch (e: SyncBackend.EndpointNotFoundException) {
                        if (active.isAdmin) {
                            SyncBackend.pushAdminAccounts(url, currentHash, updatedAccounts, active.id)
                        } else {
                            throw e
                        }
                    }
                } catch (e: Exception) {
                    showError(e.message ?: "Failed to update password on server")
                    return@launch
                }
            }
            store.saveAccounts(updatedAccounts)
            val updatedProf = _ui.value.activeProfile?.copy(usingDefaultPin = false)
            if (_ui.value.sessionPersisted && updatedProf != null) {
                store.saveSession(SavedSession(updatedProf.id, newHash, updatedProf))
            }
            _ui.update { cur ->
                cur.copy(
                    localAccounts = updatedAccounts,
                    profiles = updatedAccounts.map { PublicProfile.fromAccount(it) },
                    activePinHash = newHash,
                    activeProfile = cur.activeProfile?.copy(usingDefaultPin = false)
                )
            }
            showInfo("Password updated")
            viewModelScope.launch(Dispatchers.Main) { onSuccess() }
        }
    }

    fun adminSetUserPin(userId: String, newPin: String) {
        val active = _ui.value.activeProfile ?: return
        if (!active.isAdmin) return
        val normNew = normalizePinDigits(newPin)
        if (!isValidPin(normNew)) {
            showError("PIN must be 4 digits")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val newHash = hashPin(userId, normNew)
            val current = store.loadAccounts().map {
                if (it.id == userId) it.copy(pinHash = newHash, usingDefaultPin = false, updatedAt = nowUnix()) else it
            }
            // Note: Worker checks currentAdmin.pin_hash against EXISTING admin PIN before saving!
            val oldAdminPinHash = _ui.value.activePinHash
            store.saveAccounts(current)
            val url = _ui.value.syncServerUrl
            if (url.isNotBlank()) {
                try {
                    SyncBackend.pushAdminAccounts(url, oldAdminPinHash, current, active.id)
                } catch (e: Exception) {
                    showError("Saved locally, server sync failed: ${e.message}")
                    return@launch
                }
            }
            if (_ui.value.sessionPersisted && userId == active.id) {
                _ui.value.activeProfile?.copy(usingDefaultPin = false)?.let { updated ->
                    store.saveSession(SavedSession(updated.id, newHash, updated))
                }
            }
            _ui.update { cur ->
                cur.copy(
                    localAccounts = current,
                    profiles = current.map { PublicProfile.fromAccount(it) },
                    activePinHash = if (userId == active.id) newHash else cur.activePinHash,
                    activeProfile = if (userId == active.id) cur.activeProfile?.copy(usingDefaultPin = false) else cur.activeProfile
                )
            }
            showInfo("PIN updated")
        }
    }

    fun adminDeleteUser(userId: String) {
        val active = _ui.value.activeProfile ?: return
        if (!active.isAdmin || userId == ADMIN_USER_ID) return
        viewModelScope.launch(Dispatchers.IO) {
            val current = store.loadAccounts().filterNot { it.id == userId }
            persistAndPushAdminAccounts(current, "User deleted")
        }
    }

    fun adminPushUsersToServer() {
        val active = _ui.value.activeProfile ?: return
        if (!active.isAdmin) return
        viewModelScope.launch(Dispatchers.IO) {
            persistAndPushAdminAccounts(store.loadAccounts(), "Users pushed to cloud server")
        }
    }

    private fun persistAndPushAdminAccounts(accounts: List<AccountProfile>, successMsg: String) {
        store.saveAccounts(accounts)
        val url = _ui.value.syncServerUrl
        val activeIdForAuth = _ui.value.activeProfile?.id ?: ADMIN_USER_ID
        if (url.isNotBlank()) {
            try {
                SyncBackend.pushAdminAccounts(url, _ui.value.activePinHash, accounts, activeIdForAuth)
            } catch (e: Exception) {
                showError("Saved locally, cloud push failed: ${e.message}")
                _ui.update { it.copy(localAccounts = accounts, profiles = accounts.map { a -> PublicProfile.fromAccount(a) }) }
                return
            }
        }
        val activeId = _ui.value.activeProfile?.id
        _ui.update { cur ->
            val pubs = accounts.map { PublicProfile.fromAccount(it) }
            cur.copy(
                localAccounts = accounts,
                profiles = pubs,
                activeProfile = pubs.firstOrNull { it.id == activeId } ?: cur.activeProfile
            )
        }
        showInfo(successMsg)
    }

    // --- Offline Local Subtitle File Translator ---
    fun translateLocalSubtitleUri(uri: Uri, originalName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            _ui.update { it.copy(translatorBusy = true, translatorResultPath = null) }
            try {
                val bytes = getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("Could not open subtitle file")
                val rawText = SubtitleEngine.decodeSubtitleBytes(bytes)
                val ext = originalName.substringAfterLast('.', "").lowercase().takeIf { it in setOf("srt", "vtt", "ass") }
                    ?: SubtitleEngine.detectSubFormat(rawText, originalName)
                val translated = SubtitleEngine.translateSubtitleContent(rawText, ext, "ar")
                val stem = originalName.substringBeforeLast('.').ifBlank { "subtitle" }
                val outDir = File(store.downloadsDir, "Translated-Subtitles").apply { mkdirs() }
                val outFile = File(outDir, "$stem.ar.$ext")
                store.writeAtomic(outFile, translated)
                _ui.update { it.copy(translatorBusy = false, translatorResultPath = outFile.absolutePath) }
                showInfo("Saved Arabic subtitle: ${outFile.name}")
            } catch (e: Exception) {
                _ui.update { it.copy(translatorBusy = false) }
                showError("Translation failed: ${e.message}")
            }
        }
    }

    // --- Friends & Recommendations (No Chat) ---
    fun openFriendsScreen() {
        navigate(NavTab.Friends)
        refreshSocialInbox()
    }

    fun refreshSocialInbox(silent: Boolean = false) {
        val prof = _ui.value.activeProfile ?: return
        val pinHash = _ui.value.activePinHash
        val url = _ui.value.syncServerUrl
        if (url.isBlank() || pinHash.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            _ui.update { it.copy(socialLoading = true) }
            try {
                val inbox = SyncBackend.fetchSocialInbox(url, prof.id, pinHash)
                _ui.update {
                    it.copy(
                        socialLoading = false,
                        socialLoadedOnce = true,
                        recommendations = inbox.recommendations,
                        friends = inbox.friends,
                        incomingFriendRequests = inbox.incomingRequests,
                        outgoingFriendRequests = inbox.outgoingRequests,
                        unreadRecommendationsCount = inbox.unreadRecommendationsCount,
                        pendingFriendRequestsCount = inbox.pendingFriendRequestsCount
                    )
                }
            } catch (e: Exception) {
                _ui.update { it.copy(socialLoading = false) }
                if (!silent) showError(e.message ?: "Failed loading friends & inbox")
            }
        }
    }

    fun sendFriendRequest(username: String, onSuccess: () -> Unit = {}) {
        val prof = _ui.value.activeProfile ?: return
        val pinHash = _ui.value.activePinHash
        val url = _ui.value.syncServerUrl
        val target = username.trim()
        if (target.isBlank() || url.isBlank() || pinHash.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            _ui.update { it.copy(socialActionBusy = true) }
            try {
                val status = SyncBackend.sendFriendRequest(url, prof.id, pinHash, target)
                val msg = when (status) {
                    "already_friends" -> "You are already friends."
                    "already_pending" -> "Friend request is already pending."
                    "accepted" -> "Friend request accepted."
                    else -> "Friend request sent."
                }
                showInfo(msg)
                refreshSocialInbox(silent = true)
                _ui.update { it.copy(socialActionBusy = false) }
                withContext(Dispatchers.Main) { onSuccess() }
            } catch (e: Exception) {
                _ui.update { it.copy(socialActionBusy = false) }
                showError(e.message ?: "Could not send friend request")
            }
        }
    }

    fun respondFriendRequest(friendshipId: Long, accept: Boolean) {
        val prof = _ui.value.activeProfile ?: return
        val pinHash = _ui.value.activePinHash
        val url = _ui.value.syncServerUrl
        if (url.isBlank() || pinHash.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            _ui.update { it.copy(socialActionBusy = true) }
            try {
                SyncBackend.respondFriendRequest(url, prof.id, pinHash, friendshipId, accept)
                showInfo(if (accept) "Friend request accepted." else "Friend request declined.")
                refreshSocialInbox(silent = true)
                _ui.update { it.copy(socialActionBusy = false) }
            } catch (e: Exception) {
                _ui.update { it.copy(socialActionBusy = false) }
                showError(e.message ?: "Failed updating friend request")
            }
        }
    }

    fun removeFriend(friendId: String) {
        val prof = _ui.value.activeProfile ?: return
        val pinHash = _ui.value.activePinHash
        val url = _ui.value.syncServerUrl
        if (url.isBlank() || pinHash.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            _ui.update { it.copy(socialActionBusy = true) }
            try {
                SyncBackend.removeFriend(url, prof.id, pinHash, friendId)
                showInfo("Friend removed.")
                refreshSocialInbox(silent = true)
                _ui.update { it.copy(socialActionBusy = false) }
            } catch (e: Exception) {
                _ui.update { it.copy(socialActionBusy = false) }
                showError(e.message ?: "Failed removing friend")
            }
        }
    }

    fun openShareSheet(anime: AnimeSearchResult) {
        _ui.update { it.copy(shareTargetAnime = anime) }
        if (!_ui.value.socialLoadedOnce) {
            refreshSocialInbox(silent = true)
        }
    }

    fun closeShareSheet() {
        _ui.update { it.copy(shareTargetAnime = null, shareSending = false) }
    }

    fun sendMediaRecommendation(anime: AnimeSearchResult, receiverIds: List<String>, note: String) {
        val prof = _ui.value.activeProfile ?: return
        val pinHash = _ui.value.activePinHash
        val url = _ui.value.syncServerUrl
        if (url.isBlank() || pinHash.isBlank() || receiverIds.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            _ui.update { it.copy(shareSending = true) }
            try {
                val (sent, skipped) = SyncBackend.sendRecommendations(url, prof.id, pinHash, receiverIds, anime, note)
                _ui.update { it.copy(shareSending = false, shareTargetAnime = null) }
                val msg = when {
                    sent > 0 && skipped > 0 -> "Sent to $sent friend(s) ($skipped already recommended)."
                    sent > 0 -> "Recommendation sent to $sent friend(s)."
                    else -> "Already recommended to selected friend(s)."
                }
                showInfo(msg)
            } catch (e: Exception) {
                _ui.update { it.copy(shareSending = false) }
                showError(e.message ?: "Failed sending recommendation")
            }
        }
    }

    fun markRecommendationRead(recId: Long) {
        val prof = _ui.value.activeProfile ?: return
        val pinHash = _ui.value.activePinHash
        val url = _ui.value.syncServerUrl
        val target = _ui.value.recommendations.firstOrNull { it.id == recId } ?: return
        if (target.isRead) return
        _ui.update { cur ->
            val updated = cur.recommendations.map { if (it.id == recId) it.copy(isRead = true) else it }
            cur.copy(recommendations = updated, unreadRecommendationsCount = updated.count { !it.isRead })
        }
        if (url.isBlank() || pinHash.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val unread = SyncBackend.markRecommendationsRead(url, prof.id, pinHash, listOf(recId))
                _ui.update { it.copy(unreadRecommendationsCount = unread) }
            }
        }
    }

    fun markAllRecommendationsRead() {
        val prof = _ui.value.activeProfile ?: return
        val pinHash = _ui.value.activePinHash
        val url = _ui.value.syncServerUrl
        _ui.update { cur ->
            cur.copy(
                recommendations = cur.recommendations.map { it.copy(isRead = true) },
                unreadRecommendationsCount = 0
            )
        }
        if (url.isBlank() || pinHash.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { SyncBackend.markRecommendationsRead(url, prof.id, pinHash, emptyList(), markAll = true) }
        }
    }

    fun deleteRecommendation(recId: Long) {
        val prof = _ui.value.activeProfile ?: return
        val pinHash = _ui.value.activePinHash
        val url = _ui.value.syncServerUrl
        _ui.update { cur ->
            val updated = cur.recommendations.filterNot { it.id == recId }
            cur.copy(recommendations = updated, unreadRecommendationsCount = updated.count { !it.isRead })
        }
        if (url.isBlank() || pinHash.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val unread = SyncBackend.deleteRecommendation(url, prof.id, pinHash, recId)
                _ui.update { it.copy(unreadRecommendationsCount = unread) }
            }
        }
    }

    fun openRecommendationDetails(rec: RecommendationItem) {
        markRecommendationRead(rec.id)
        openAnimeDetails(rec.toAnimeSearchResult(), NavTab.Friends)
    }

    fun addRecommendationToList(rec: RecommendationItem, listId: String) {
        markRecommendationRead(rec.id)
        setStatusList(rec.toAnimeSearchResult(), listId)
        val listName = _ui.value.library.statusLists.firstOrNull { it.id == listId }?.name ?: listId
        showInfo("Added ${rec.title} to $listName")
    }

    // --- Admin Broadcasts ---
    fun dismissActiveBroadcast() {
        val active = _ui.value.activeBroadcast ?: return
        store.saveDismissedBroadcastId(active.id)
        _ui.update { it.copy(dismissedBroadcastId = active.id) }
    }

    fun adminPublishBroadcast(
        title: String,
        body: String,
        actionLabel: String,
        actionUrl: String,
        onSuccess: () -> Unit = {}
    ) {
        val prof = _ui.value.activeProfile ?: return
        if (!prof.isAdmin) return
        val pinHash = _ui.value.activePinHash
        val url = _ui.value.syncServerUrl
        if (url.isBlank() || pinHash.isBlank()) {
            showError("Sync server URL is required.")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _ui.update { it.copy(broadcastBusy = true) }
            try {
                val published = SyncBackend.publishBroadcast(url, prof.id, pinHash, title, body, actionLabel, actionUrl)
                store.saveDismissedBroadcastId(published.id)
                _ui.update {
                    it.copy(
                        broadcastBusy = false,
                        activeBroadcast = published,
                        dismissedBroadcastId = published.id
                    )
                }
                showInfo("Broadcast published to all users.")
                withContext(Dispatchers.Main) { onSuccess() }
            } catch (e: Exception) {
                _ui.update { it.copy(broadcastBusy = false) }
                showError(e.message ?: "Failed publishing broadcast")
            }
        }
    }

    fun adminClearBroadcast() {
        val prof = _ui.value.activeProfile ?: return
        if (!prof.isAdmin) return
        val pinHash = _ui.value.activePinHash
        val url = _ui.value.syncServerUrl
        if (url.isBlank() || pinHash.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            _ui.update { it.copy(broadcastBusy = true) }
            try {
                SyncBackend.clearBroadcast(url, prof.id, pinHash)
                _ui.update { it.copy(broadcastBusy = false, activeBroadcast = null) }
                showInfo("Active broadcast cleared.")
            } catch (e: Exception) {
                _ui.update { it.copy(broadcastBusy = false) }
                showError(e.message ?: "Failed clearing broadcast")
            }
        }
    }
}
