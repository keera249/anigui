package com.anigui.app.state

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil.Coil
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.anigui.app.BuildConfig
import com.anigui.app.data.*
import com.anigui.app.ui.ScrollPositionStore
import com.anigui.app.ui.stringsFor
import com.anigui.app.widget.WidgetSnapshotManager
import kotlinx.coroutines.CancellationException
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

private const val TOAST_AUTO_DISMISS_MS = 3_000L

data class LoginLoadingState(
    val profile: PublicProfile,
    val statusText: String,
    val ready: Boolean = false
)

sealed interface SocialBannerAlert {
    data class FriendRequest(val request: FriendRequestItem) : SocialBannerAlert
    data class FriendAccepted(val friend: FriendUser) : SocialBannerAlert
    data class Recommendation(val recommendation: RecommendationItem) : SocialBannerAlert
}

private data class PendingSocialNotification(
    val action: String,
    val mediaId: String = "",
    val mediaType: String = "",
    val title: String = "",
    val posterUrl: String? = null,
    val recId: Long = 0L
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

data class WatchPartyLaunchTarget(
    val anime: AnimeSearchResult,
    val episode: String,
    val knownEpisodes: List<String> = emptyList()
)

sealed class NavBackEntry {
    data class Tab(val tab: NavTab) : NavBackEntry()
    data class Details(
        val anime: AnimeSearchResult,
        val episodes: List<String>,
        val seriesEpisodes: List<SeriesEpisodeMeta>,
        val selectedSeason: Int,
        val franchise: List<FranchiseEntry>,
        val franchiseEdges: List<FranchiseEdge> = emptyList(),
        val scrollSessionId: Long = 1L
    ) : NavBackEntry()
    data class Search(
        val query: String,
        val filters: SearchFilters,
        val results: List<AnimeSearchResult>,
        val rawResults: List<AnimeSearchResult>,
        val hasMore: Boolean,
        val cursor: DiscoverCursor,
        val openedFromDetails: Boolean,
        val discoverKind: MediaKind = MediaKind.Anime,
        val completedSearchQuery: String = "",
        val completedSearchFilter: MediaFilter = MediaFilter.All,
        val searchScrollSessionId: Long = 1L,
        val expandedDiscovery: DiscoveryCategory? = null,
        val expandedDiscoveryKind: MediaKind = MediaKind.Anime,
        val expandedDiscoveryItems: List<AnimeSearchResult> = emptyList(),
        val expandedDiscoveryPage: Int = 1,
        val expandedDiscoveryHasMore: Boolean = false,
        val expandedDiscoverySessionId: Long = 1L
    ) : NavBackEntry()
    data class Lists(val selectedListId: String) : NavBackEntry()
    data class Collections(val selectedCollectionId: String) : NavBackEntry()
    data class Friends(
        val subTab: Int,
        val viewingFriend: FriendUser?,
        val viewingFriendLibrary: LibraryState?,
        val friendLibraryMode: Int,
        val friendLibrarySelectedListId: String,
        val friendLibrarySelectedColId: String,
        val friendLibrarySessionId: Long,
        val viewingFriendHistory: List<FriendHistoryItem> = emptyList(),
        val viewingFriendUpdatedAt: Long = 0L,
        val friendLibrarySelectedDetailColId: String? = null,
        val viewingFriendLocked: Boolean = false
    ) : NavBackEntry()
}

private data class DiscoverBatchResult(
    val items: List<AnimeSearchResult>,
    val nextCursor: DiscoverCursor,
    val hasMore: Boolean,
    val hadError: Boolean = false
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
    val navBackStack: List<NavBackEntry> = emptyList(),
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
    val bookmarks: List<TimestampBookmark> = emptyList(),
    val watchedEpisodes: Map<String, WatchedEpisodeEntry> = emptyMap(),
    val episodeResumes: Map<String, Map<String, ResumeInfo>> = emptyMap(),
    val bookmarkThumbVersion: Long = 0L,
    val latestEpisodes: List<LatestEpisodeAlert> = emptyList(),
    val checkingLatest: Boolean = false,
    val nextEpisodeMap: Map<String, NextEpisodeInfo> = emptyMap(),
    val removeCwTarget: WatchHistoryEntry? = null,

    // Search & Discover
    val mediaFilter: MediaFilter = MediaFilter.All,
    val discoverKind: MediaKind = MediaKind.Anime,
    val searchQuery: String = "",
    val autocompleteResults: List<AnimeSearchResult> = emptyList(),
    val showAutocomplete: Boolean = false,
    val searchResults: List<AnimeSearchResult> = emptyList(),
    val rawSearchResults: List<AnimeSearchResult> = emptyList(),
    val searchFilters: SearchFilters = SearchFilters(),
    val searchDiscoverHasMore: Boolean = false,
    val searchDiscoverLoadingMore: Boolean = false,
    val searchDiscoverCursor: DiscoverCursor = DiscoverCursor(),
    val searchOpenedFromDetails: Boolean = false,
    val isSearching: Boolean = false,
    val completedSearchQuery: String = "",
    val completedSearchFilter: MediaFilter = MediaFilter.All,
    val searchScrollSessionId: Long = 1L,
    val discoveryFeed: DiscoveryFeed = DiscoveryFeed(),
    val discoveryFeeds: Map<MediaKind, DiscoveryFeed> = emptyMap(),
    val expandedDiscovery: DiscoveryCategory? = null,
    val expandedDiscoveryKind: MediaKind = MediaKind.Anime,
    val expandedDiscoveryItems: List<AnimeSearchResult> = emptyList(),
    val expandedDiscoveryPage: Int = 1,
    val expandedDiscoveryHasMore: Boolean = false,
    val expandedDiscoveryLoading: Boolean = false,
    val expandedDiscoveryLoadingMore: Boolean = false,
    val expandedDiscoveryError: Boolean = false,
    val expandedDiscoveryLoadMoreError: Boolean = false,
    val expandedDiscoverySessionId: Long = 1L,

    // Details
    val detailsAnime: AnimeSearchResult? = null,
    val detailsEpisodes: List<String> = emptyList(),
    val detailsSeriesEpisodes: List<SeriesEpisodeMeta> = emptyList(),
    val selectedSeriesSeason: Int = 1,
    val detailsLoadingEpisodes: Boolean = false,
    val detailsFranchise: List<FranchiseEntry> = emptyList(),
    val detailsFranchiseEdges: List<FranchiseEdge> = emptyList(),
    val detailsLoadingFranchise: Boolean = false,
    val detailsNextEpisode: NextEpisodeInfo? = null,
    val detailsFillerMap: AnimeFillerMap? = null,
    val hideFillerAnimeIds: Set<String> = emptySet(),
    val detailsScrollSessionId: Long = 1L,

    // Lists & Collections sub-selection
    val selectedStatusListId: String = "watching",
    val selectedCollectionId: String = "",

    // Playback
    val activeSession: PlaybackSession? = null,
    val miniPlayerActive: Boolean = false,
    val canRetryPlayback: Boolean = false,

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

    // Theme & Appearance
    val activeTheme: AppTheme = AppTheme.Obsidian,
    val liquidGlassEnabled: Boolean = true,
    val launcherIconFollowsTheme: Boolean = true,
    val showLaunchIntro: Boolean = true,

    // Friends & Recommendations (No Chat)
    val unreadRecommendationsCount: Int = 0,
    val pendingFriendRequestsCount: Int = 0,
    val pendingWatchInvitesCount: Int = 0,
    val socialLoading: Boolean = false,
    val socialActionBusy: Boolean = false,
    val socialLoadedOnce: Boolean = false,
    val recommendations: List<RecommendationItem> = emptyList(),
    val watchInvites: List<WatchInviteItem> = emptyList(),
    val friends: List<FriendUser> = emptyList(),
    val incomingFriendRequests: List<FriendRequestItem> = emptyList(),
    val outgoingFriendRequests: List<FriendRequestItem> = emptyList(),
    val friendsSubTab: Int = 0,
    val viewingFriend: FriendUser? = null,
    val viewingFriendLibrary: LibraryState? = null,
    val viewingFriendHistory: List<FriendHistoryItem> = emptyList(),
    val viewingFriendUpdatedAt: Long = 0L,
    val viewingFriendLocked: Boolean = false,
    val friendLibraryLoading: Boolean = false,
    val friendLibraryError: String? = null,
    val friendLibraryMode: Int = 0,
    val friendLibrarySelectedListId: String = "",
    val friendLibrarySelectedColId: String = "",
    val friendLibrarySelectedDetailColId: String? = null,
    val friendLibrarySessionId: Long = 1L,
    val shareTargetAnime: AnimeSearchResult? = null,
    val shareSending: Boolean = false,
    val socialNotificationBanner: SocialBannerAlert? = null,

    // Watch Party (المشاهدة المشتركة)
    val watchPartyLaunchTarget: WatchPartyLaunchTarget? = null,
    val watchPartyBannerInvite: WatchInviteItem? = null,
    val watchPartyRoom: WatchPartyRoomSnapshot? = null,
    val watchPartyMyUid: String = "",
    val watchPartyBusy: Boolean = false,
    val watchPartySendingInvites: Boolean = false,
    val watchPartyToast: String? = null,

    // Admin Broadcasts
    val activeBroadcast: BroadcastMessage? = null,
    val dismissedBroadcastId: Long = 0L,
    val broadcastBusy: Boolean = false
) {
    val isWatchPartyHost: Boolean
        get() = watchPartyRoom != null && watchPartyMyUid.isNotBlank() && watchPartyRoom.hostUid == watchPartyMyUid

    val canControlWatchParty: Boolean
        get() = watchPartyRoom?.canControl(watchPartyMyUid) ?: true

    val visibleContinueWatching: List<WatchHistoryEntry>
        get() = history.filter { entry ->
            val hidden = cwHidden[entry.anilistId]
            val isFinishedMovie = entry.anilistId.startsWith("mv_") && entry.resume == null
            val isHidden = if (hidden == null) {
                false
            } else {
                val cut = hidden.effectiveHiddenAt()
                if (entry.resume != null) entry.resume.savedAt <= cut else entry.timestamp <= cut
            }
            !isFinishedMovie && !isHidden
        }
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val emaApp = app as com.anigui.app.EmaApp
    val store = emaApp.store
    val themeManager = ThemeManager(app)
    val downloadManager = emaApp.downloadManager

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()
    val scrollPositionStore = ScrollPositionStore()
    private val scrollSessionSeq = AtomicLong(1L)
    private fun nextScrollSessionId(): Long = scrollSessionSeq.incrementAndGet()

    private data class SyncedPlaybackMark(
        val mediaId: String,
        val episode: String,
        val positionSec: Double,
        val completed: Boolean
    )

    private data class WidgetResumeTarget(
        val anilistId: String,
        val animeId: String,
        val epNo: String,
        val title: String,
        val mediaKindWire: String,
        val coverUrl: String?,
        val hasResume: Boolean
    )

    private data class WidgetDetailsTarget(
        val anilistId: String,
        val animeId: String,
        val title: String,
        val mediaKindWire: String,
        val coverUrl: String?
    )

    private data class FailedPlaybackTarget(
        val anime: AnimeSearchResult,
        val epNo: String,
        val knownEpisodes: List<String>,
        val overrideStartMs: Long?
    )

    private var autocompleteJob: Job? = null
    private var searchJob: Job? = null
    private var expandedDiscoveryJob: Job? = null
    private var friendLibraryJob: Job? = null
    private var debouncedSyncJob: Job? = null
    private var periodicSyncJob: Job? = null
    private var invitePollJob: Job? = null
    private val syncMutex = Mutex()
    private val localMutationGen = AtomicLong(1L)
    private val syncPendingAgain = AtomicBoolean(false)
    private val syncPendingForce = AtomicBoolean(false)
    private val deletedCwSessionGuard = ConcurrentHashMap<String, Long>()
    private var subtitleBgJob: Job? = null
    private val toastDismissJob = AtomicReference<Job?>(null)
    private val toastSequence = AtomicLong(0L)
    private var watchPartyStreamJob: Job? = null
    private var watchPartyWriteJob: Job? = null
    private var watchPartyToastJob: Job? = null
    private val watchPartyWriteSeq = java.util.concurrent.atomic.AtomicLong(0L)
    private val seenWatchInviteIds = mutableSetOf<Long>()
    private val seenPingTimestamps = mutableMapOf<String, Long>()
    @Volatile private var lastSyncedRemoteMediaKey: String = ""
    @Volatile private var watchPartyStreamInitialized: Boolean = false
    private var pendingDownloadRequest: Pair<AnimeSearchResult, List<String>>? = null
    private var pendingEpisodeNotification: Triple<String, String, String>? = null
    private var pendingSocialNotification: PendingSocialNotification? = null
    private var pendingWidgetResume: WidgetResumeTarget? = null
    private var pendingWidgetDetails: WidgetDetailsTarget? = null
    private var lastFailedPlayback: FailedPlaybackTarget? = null
    private val socialBannerQueue = ArrayDeque<SocialBannerAlert>()
    private val socialBannerLock = Any()
    @Volatile private var lastSyncedPlayback: SyncedPlaybackMark? = null
    @Volatile private var lastResumeSyncAtMs: Long = 0L

    init {
        val settings = store.loadSettings()
        val syncUrl = store.loadSyncServerUrl()
        val localAccounts = store.loadAccounts()
        val savedSession = store.loadSession()
        val dismissedBroadcastId = store.loadDismissedBroadcastId()
        val initialTheme = themeManager.activeTheme.value
        val initialIconFollows = themeManager.launcherIconFollowsTheme.value
        val initialLiquidGlass = themeManager.liquidGlassEnabled.value
        val hideFillerIds = store.loadHideFillerIds()
        if (savedSession != null) {
            // Auto-login immediately from encrypted local session (works 100% offline with zero login screen flash)
            val lib = store.loadLibrary(savedSession.profileId)
            val hist = store.loadHistory(savedSession.profileId)
            val hidden = store.loadCwHidden(savedSession.profileId)
            val bms = store.loadBookmarks(savedSession.profileId)
            val watchedEps = store.loadWatchedEpisodes(savedSession.profileId)
            val epResumes = store.loadAllResumesByAnime(savedSession.profileId)
            _ui.update {
                it.copy(
                    settings = settings,
                    activeTheme = initialTheme,
                    liquidGlassEnabled = initialLiquidGlass,
                    launcherIconFollowsTheme = initialIconFollows,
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
                    bookmarks = bms,
                    watchedEpisodes = watchedEps,
                    episodeResumes = epResumes,
                    hideFillerAnimeIds = hideFillerIds,
                    dismissedBroadcastId = dismissedBroadcastId,
                    notificationPermissionPromptNonce = if (settings.notifyNewEpisodes || settings.notifyAppUpdates || settings.notifySocial) {
                        it.notificationPermissionPromptNonce + 1
                    } else {
                        it.notificationPermissionPromptNonce
                    }
                )
            }
            syncContinueWatchingWidget()
            viewModelScope.launch(Dispatchers.IO) {
                store.pruneOldState(savedSession.profileId)
                runCatching {
                    downloadManager.refreshSavedDownloads(lib.catalog)
                    downloadManager.runUnifiedAutoCleanAndRolling(
                        settings = _ui.value.settings,
                        watchedHistory = _ui.value.history,
                        catalog = lib.catalog,
                        activePlayingKey = null
                    )
                }
                if (syncUrl.isNotBlank()) {
                    lastResumeSyncAtMs = System.currentTimeMillis()
                    syncNow(silent = true)
                    if (savedSession.profile.isAdmin) {
                        refreshProfilesFromServer()
                    }
                    refreshSocialInbox(silent = true)
                }
                enrichMissingMetadata()
                refreshDiscoveryFeed()
                refreshLatestEpisodes()
                startPeriodicSync()
                startWatchInvitePolling()
            }
        } else {
            _ui.update {
                it.copy(
                    settings = settings,
                    activeTheme = initialTheme,
                    liquidGlassEnabled = initialLiquidGlass,
                    launcherIconFollowsTheme = initialIconFollows,
                    syncServerUrl = syncUrl,
                    cloudConnected = syncUrl.isNotBlank(),
                    localAccounts = localAccounts,
                    profiles = localAccounts.map { a -> PublicProfile.fromAccount(a) },
                    dismissedBroadcastId = dismissedBroadcastId
                )
            }
            syncContinueWatchingWidget()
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
                val now = nowUnix()
                val prevUpdateState = store.loadUpdateNotificationState()
                if (info != null) {
                    val settings = _ui.value.settings
                    if (settings.notifyAppUpdates && EpisodeNotificationTracker.shouldNotifyUpdate(
                            remoteVersion = info.version,
                            currentInstalledVersion = BuildConfig.VERSION_NAME,
                            lastNotifiedVersion = prevUpdateState.lastNotifiedVersion
                        )
                    ) {
                        val posted = AppNotificationHelper.notifyAppUpdate(getApplication(), info, settings.language)
                        store.saveUpdateNotificationState(
                            UpdateNotificationState(
                                lastNotifiedVersion = if (posted) info.version else prevUpdateState.lastNotifiedVersion,
                                lastCheckedAt = now
                            )
                        )
                    } else {
                        store.saveUpdateNotificationState(prevUpdateState.copy(lastCheckedAt = now))
                    }
                } else {
                    store.saveUpdateNotificationState(prevUpdateState.copy(lastCheckedAt = now))
                }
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
        AppNotificationHelper.cancelAppUpdateNotification(getApplication())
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
        toastSequence.incrementAndGet()
        toastDismissJob.getAndSet(null)?.cancel()
        _ui.update { it.copy(infoToast = null, errorToast = null, canRetryPlayback = false) }
    }

    fun showToastInfo(msg: String) = showInfo(msg)
    fun showToastError(msg: String) = showError(msg)

    private fun scheduleToastAutoDismiss(seq: Long) {
        val job = viewModelScope.launch {
            delay(TOAST_AUTO_DISMISS_MS)
            if (toastSequence.get() == seq) {
                _ui.update { it.copy(infoToast = null, errorToast = null, canRetryPlayback = false) }
            }
        }
        toastDismissJob.getAndSet(job)?.cancel()
    }

    private fun showInfo(msg: String) {
        val seq = toastSequence.incrementAndGet()
        _ui.update { it.copy(infoToast = msg, errorToast = null, canRetryPlayback = false) }
        scheduleToastAutoDismiss(seq)
    }

    private fun showError(msg: String, allowRetry: Boolean = false) {
        val seq = toastSequence.incrementAndGet()
        _ui.update { it.copy(errorToast = msg, infoToast = null, canRetryPlayback = allowRetry) }
        scheduleToastAutoDismiss(seq)
    }

    // --- Theme & Appearance ---
    fun selectAppTheme(theme: AppTheme) {
        themeManager.selectTheme(theme)
        _ui.update { it.copy(activeTheme = theme) }
        syncContinueWatchingWidget()
    }

    fun setLauncherIconFollowsTheme(enabled: Boolean) {
        themeManager.setLauncherIconFollowsTheme(enabled)
        _ui.update { it.copy(launcherIconFollowsTheme = enabled) }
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
        val oldSettings = _ui.value.settings
        val oldDir = oldSettings.customDownloadDir.trim()
        store.saveSettings(newSettings)
        val shouldPromptPerm = (!oldSettings.notifyNewEpisodes && newSettings.notifyNewEpisodes) ||
            (!oldSettings.notifyAppUpdates && newSettings.notifyAppUpdates) ||
            (!oldSettings.notifySocial && newSettings.notifySocial)
        _ui.update {
            it.copy(
                settings = newSettings,
                notificationPermissionPromptNonce = if (shouldPromptPerm) {
                    it.notificationPermissionPromptNonce + 1
                } else {
                    it.notificationPermissionPromptNonce
                }
            )
        }
        if (oldSettings.language != newSettings.language) {
            AppNotificationHelper.ensureChannels(getApplication(), newSettings.language)
            syncContinueWatchingWidget()
        }
        BackgroundCheckScheduler.syncSchedule(getApplication(), newSettings)
        DownloadAutoCleanScheduler.sync(getApplication(), newSettings.autoCleanDownloads || newSettings.smartRollingDownloads)
        if (!oldSettings.smartRollingDownloads && newSettings.smartRollingDownloads) {
            downloadManager.seedRollingBuffersIfNeeded(_ui.value.library.catalog, newSettings.quality)
        }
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
            if (url.isNotBlank() && !url.startsWith("https://", ignoreCase = true)) {
                showError("Sync server URL must start with https://")
                return
            }
            if (url.isBlank()) {
                store.saveSyncServerUrl("")
                val local = store.loadAccounts()
                _ui.update {
                    it.copy(
                        syncServerUrl = "",
                        cloudConnected = false,
                        lastSyncMessage = "Local profiles only",
                        localAccounts = local,
                        profiles = local.map { a -> PublicProfile.fromAccount(a) }
                    )
                }
                return
            }
            _ui.update { it.copy(lastSyncMessage = "Connecting to $url...") }
        } else if (url.isBlank()) {
            val local = store.loadAccounts()
            _ui.update { it.copy(cloudConnected = false, localAccounts = local, profiles = local.map { a -> PublicProfile.fromAccount(a) }) }
            return
        }
        val activeProf = _ui.value.activeProfile ?: return
        val pinHash = _ui.value.activePinHash
        if (!activeProf.isAdmin || pinHash.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (customUrl != null) {
                    if (!SyncBackend.checkHealth(url)) {
                        throw IOException("Sync server health check failed")
                    }
                    store.saveSyncServerUrl(url)
                    _ui.update { it.copy(syncServerUrl = url, cloudConnected = true) }
                }
                val remote = SyncBackend.fetchAdminProfiles(url, activeProf.id, pinHash)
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
                            localAccounts = mergedAccounts,
                            lastSyncMessage = if (customUrl != null) "Connected to $url (${remote.size} profiles)" else it.lastSyncMessage
                        )
                    }
                } else if (customUrl != null) {
                    _ui.update { it.copy(cloudConnected = true, lastSyncMessage = "Connected to $url") }
                }
                if (customUrl != null) {
                    syncNow(silent = true, force = true)
                }
            } catch (e: Exception) {
                val local = store.loadAccounts()
                _ui.update {
                    it.copy(
                        cloudConnected = if (customUrl != null) it.syncServerUrl.isNotBlank() && it.cloudConnected else false,
                        localAccounts = local,
                        profiles = local.map { a -> PublicProfile.fromAccount(a) },
                        lastSyncMessage = if (customUrl != null) "Connection failed: ${e.message}" else it.lastSyncMessage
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
                                pendingWatchInvitesCount = remote.meta.pendingWatchInvitesCount,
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
                        pendingWatchInvitesCount = meta.pendingWatchInvitesCount,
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
            val bms = store.loadBookmarks(profile.id)
            val watchedEps = store.loadWatchedEpisodes(profile.id)
            val epResumes = store.loadAllResumesByAnime(profile.id)
            downloadManager.refreshSavedDownloads(lib.catalog)
            downloadManager.runUnifiedAutoCleanAndRolling(
                settings = _ui.value.settings,
                watchedHistory = _ui.value.history,
                catalog = lib.catalog,
                activePlayingKey = null
            )
            toastSequence.incrementAndGet()
            toastDismissJob.getAndSet(null)?.cancel()
            _ui.update {
                it.copy(
                    loginBusy = false,
                    loginLoading = null,
                    infoToast = null,
                    errorToast = null,
                    activeProfile = profile,
                    activePinHash = pinHash,
                    sessionPersisted = persistSession,
                    currentTab = NavTab.Home,
                    navBackStack = emptyList(),
                    library = lib,
                    history = hist,
                    cwHidden = hidden,
                    bookmarks = bms,
                    watchedEpisodes = watchedEps,
                    episodeResumes = epResumes,
                    localAccounts = store.loadAccounts(),
                    notificationPermissionPromptNonce = if (it.settings.notifyNewEpisodes || it.settings.notifyAppUpdates || it.settings.notifySocial) {
                        it.notificationPermissionPromptNonce + 1
                    } else {
                        it.notificationPermissionPromptNonce
                    }
                )
            }
            BackgroundCheckScheduler.syncSchedule(getApplication(), _ui.value.settings)
            pendingEpisodeNotification?.let { (alId, epNo, title) ->
                pendingEpisodeNotification = null
                handleEpisodeNotificationTap(alId, epNo, title)
            }
            pendingSocialNotification?.let { pending ->
                pendingSocialNotification = null
                handleSocialNotificationTap(
                    action = pending.action,
                    mediaId = pending.mediaId,
                    mediaType = pending.mediaType,
                    title = pending.title,
                    posterUrl = pending.posterUrl,
                    recId = pending.recId
                )
            }
            pendingWidgetResume?.let { pending ->
                pendingWidgetResume = null
                handleWidgetResumeTap(
                    anilistId = pending.anilistId,
                    animeId = pending.animeId,
                    epNo = pending.epNo,
                    title = pending.title,
                    mediaKindWire = pending.mediaKindWire,
                    coverUrl = pending.coverUrl,
                    hasResume = pending.hasResume
                )
            }
            pendingWidgetDetails?.let { pending ->
                pendingWidgetDetails = null
                handleWidgetOpenDetailsTap(
                    anilistId = pending.anilistId,
                    animeId = pending.animeId,
                    title = pending.title,
                    mediaKindWire = pending.mediaKindWire,
                    coverUrl = pending.coverUrl
                )
            }
            if (profile.isAdmin && _ui.value.syncServerUrl.isNotBlank()) {
                refreshProfilesFromServer()
            }
            if (_ui.value.syncServerUrl.isNotBlank()) {
                refreshSocialInbox(silent = true)
            }
            enrichMissingMetadata()
            refreshDiscoveryFeed()
            refreshLatestEpisodes()
            syncContinueWatchingWidget()
            startPeriodicSync()
            startWatchInvitePolling()
        }
    }

    fun logout(expiredMessage: String? = null) {
        leaveWatchParty(silent = true)
        seenWatchInviteIds.clear()
        synchronized(socialBannerLock) { socialBannerQueue.clear() }
        deletedCwSessionGuard.clear()
        periodicSyncJob?.cancel()
        debouncedSyncJob?.cancel()
        invitePollJob?.cancel()
        expandedDiscoveryJob?.cancel()
        friendLibraryJob?.cancel()
        scrollPositionStore.clear()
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
                searchQuery = "",
                searchResults = emptyList(),
                rawSearchResults = emptyList(),
                searchFilters = SearchFilters(),
                mediaFilter = MediaFilter.All,
                searchDiscoverHasMore = false,
                searchDiscoverLoadingMore = false,
                searchDiscoverCursor = DiscoverCursor(),
                searchOpenedFromDetails = false,
                latestEpisodes = emptyList(),
                nextEpisodeMap = emptyMap(),
                detailsNextEpisode = null,
                bookmarks = emptyList(),
                watchedEpisodes = emptyMap(),
                episodeResumes = emptyMap(),
                unreadRecommendationsCount = 0,
                pendingFriendRequestsCount = 0,
                pendingWatchInvitesCount = 0,
                recommendations = emptyList(),
                watchInvites = emptyList(),
                watchPartyLaunchTarget = null,
                watchPartyBannerInvite = null,
                watchPartyRoom = null,
                watchPartyMyUid = "",
                watchPartyBusy = false,
                watchPartySendingInvites = false,
                watchPartyToast = null,
                friends = emptyList(),
                incomingFriendRequests = emptyList(),
                outgoingFriendRequests = emptyList(),
                friendsSubTab = 0,
                viewingFriend = null,
                viewingFriendLibrary = null,
                viewingFriendHistory = emptyList(),
                viewingFriendUpdatedAt = 0L,
                viewingFriendLocked = false,
                friendLibraryLoading = false,
                friendLibraryError = null,
                friendLibraryMode = 0,
                friendLibrarySelectedListId = "",
                friendLibrarySelectedColId = "",
                friendLibrarySelectedDetailColId = null,
                socialLoadedOnce = false,
                shareTargetAnime = null,
                socialNotificationBanner = null,
                activeBroadcast = null,
                errorToast = expiredMessage
            )
        }
        syncContinueWatchingWidget()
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

    private fun startWatchInvitePolling() {
        invitePollJob?.cancel()
        invitePollJob = viewModelScope.launch(Dispatchers.IO) {
            while (true) {
                delay(25_000L)
                val st = _ui.value
                if (st.activeProfile != null &&
                    st.syncServerUrl.isNotBlank() &&
                    st.activePinHash.isNotBlank()
                ) {
                    refreshSocialInbox(silent = true)
                }
            }
        }
    }

    fun scheduleDebouncedSync(delayMs: Long = 1200L) {
        debouncedSyncJob?.cancel()
        debouncedSyncJob = viewModelScope.launch(Dispatchers.IO) {
            delay(delayMs)
            syncNow(silent = true, force = true)
        }
    }

    fun syncNow(silent: Boolean = false, force: Boolean = true) {
        val prof = _ui.value.activeProfile ?: return
        val pinHash = _ui.value.activePinHash
        val url = _ui.value.syncServerUrl
        if (url.isBlank() || pinHash.isBlank()) return
        if (!syncMutex.tryLock()) {
            syncPendingAgain.set(true)
            if (force) syncPendingForce.set(true)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            var curForce = force
            var curSilent = silent
            try {
                while (true) {
                    syncPendingAgain.set(false)
                    syncPendingForce.set(false)
                    val curProf = _ui.value.activeProfile ?: break
                    val curPin = _ui.value.activePinHash
                    val curUrl = _ui.value.syncServerUrl
                    if (curProf.id != prof.id || curUrl.isBlank() || curPin.isBlank()) break
                    _ui.update { it.copy(isSyncing = true) }
                    try {
                        val res = SyncBackend.syncProfileBidirectional(
                            store = store,
                            serverUrl = curUrl,
                            profileId = curProf.id,
                            pinHash = curPin,
                            force = curForce,
                            getMutationGen = { localMutationGen.get() }
                        )
                        val lib = store.loadLibrary(curProf.id)
                        val hist = store.loadHistory(curProf.id)
                        val hidden = store.loadCwHidden(curProf.id)
                        val bms = store.loadBookmarks(curProf.id)
                        val watchedEps = store.loadWatchedEpisodes(curProf.id)
                        val epResumes = store.loadAllResumesByAnime(curProf.id)
                        val prevInviteCount = _ui.value.pendingWatchInvitesCount
                        val prevFriendReqCount = _ui.value.pendingFriendRequestsCount
                        val prevUnreadRecCount = _ui.value.unreadRecommendationsCount
                        val nextInviteCount = res.meta?.pendingWatchInvitesCount ?: prevInviteCount
                        val nextFriendReqCount = res.meta?.pendingFriendRequestsCount ?: prevFriendReqCount
                        val nextUnreadRecCount = res.meta?.unreadRecommendationsCount ?: prevUnreadRecCount
                        _ui.update {
                            it.copy(
                                isSyncing = false,
                                cloudConnected = true,
                                activeProfile = res.profile ?: it.activeProfile,
                                library = lib,
                                history = hist,
                                cwHidden = hidden,
                                bookmarks = bms,
                                watchedEpisodes = watchedEps,
                                episodeResumes = epResumes,
                                unreadRecommendationsCount = nextUnreadRecCount,
                                pendingFriendRequestsCount = nextFriendReqCount,
                                pendingWatchInvitesCount = nextInviteCount,
                                activeBroadcast = res.meta?.activeBroadcast ?: it.activeBroadcast,
                                lastSyncMessage = if (res.throttled) "Cloud sync deferred (throttled)" else "Synced (rev ${res.rev})"
                            )
                        }
                        if ((nextInviteCount > 0 && (nextInviteCount != prevInviteCount || _ui.value.watchInvites.isEmpty())) ||
                            nextFriendReqCount > prevFriendReqCount ||
                            nextUnreadRecCount > prevUnreadRecCount
                        ) {
                            refreshSocialInbox(silent = true)
                        } else if (nextInviteCount == 0 && prevInviteCount > 0) {
                            _ui.update { it.copy(watchInvites = emptyList(), watchPartyBannerInvite = null) }
                        }
                        val updatedProf = res.profile ?: _ui.value.activeProfile
                        if (_ui.value.sessionPersisted && updatedProf != null) {
                            store.saveSession(SavedSession(updatedProf.id, curPin, updatedProf))
                        }
                        syncContinueWatchingWidget()
                        if (!curSilent) showInfo("Synced with cloud (rev ${res.rev})")
                    } catch (e: Exception) {
                        val msg = e.message.orEmpty()
                        val isAuthRejected = e is SyncBackend.AuthFailedException ||
                            msg.contains("Unauthorized", ignoreCase = true) ||
                            msg.contains("User not found", ignoreCase = true) ||
                            msg.contains("Invalid username or password", ignoreCase = true)
                        if (isAuthRejected) {
                            _ui.update { it.copy(isSyncing = false) }
                            logout(expiredMessage = "Your session expired or password was changed. Please sign in again.")
                            break
                        }
                        _ui.update { it.copy(isSyncing = false, lastSyncMessage = "Sync failed: ${e.message}") }
                        if (!curSilent) showError("Sync failed: ${e.message}")
                    }
                    if (!syncPendingAgain.getAndSet(false)) break
                    curForce = syncPendingForce.getAndSet(false)
                    curSilent = true
                }
            } finally {
                syncMutex.unlock()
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
                syncMutex.withLock {
                    if (shouldSkipPlaybackSync(mediaId, episode, posSecs, completed)) return@withLock
                    _ui.update { it.copy(isSyncing = true) }
                    try {
                        val res = SyncBackend.syncProfileBidirectional(
                            store = store,
                            serverUrl = url,
                            profileId = prof.id,
                            pinHash = pinHash,
                            force = force,
                            getMutationGen = { localMutationGen.get() }
                        )
                        if (!res.throttled) {
                            lastSyncedPlayback = SyncedPlaybackMark(mediaId, episode, posSecs, completed)
                        }
                        val lib = store.loadLibrary(prof.id)
                        val hist = store.loadHistory(prof.id)
                        val hidden = store.loadCwHidden(prof.id)
                        val bms = store.loadBookmarks(prof.id)
                        val watchedEps = store.loadWatchedEpisodes(prof.id)
                        val epResumes = store.loadAllResumesByAnime(prof.id)
                        val prevInviteCount = _ui.value.pendingWatchInvitesCount
                        val prevFriendReqCount = _ui.value.pendingFriendRequestsCount
                        val prevUnreadRecCount = _ui.value.unreadRecommendationsCount
                        val nextInviteCount = res.meta?.pendingWatchInvitesCount ?: prevInviteCount
                        val nextFriendReqCount = res.meta?.pendingFriendRequestsCount ?: prevFriendReqCount
                        val nextUnreadRecCount = res.meta?.unreadRecommendationsCount ?: prevUnreadRecCount
                        _ui.update {
                            it.copy(
                                isSyncing = false,
                                cloudConnected = true,
                                activeProfile = res.profile ?: it.activeProfile,
                                library = lib,
                                history = hist,
                                cwHidden = hidden,
                                bookmarks = bms,
                                watchedEpisodes = watchedEps,
                                episodeResumes = epResumes,
                                unreadRecommendationsCount = nextUnreadRecCount,
                                pendingFriendRequestsCount = nextFriendReqCount,
                                pendingWatchInvitesCount = nextInviteCount,
                                activeBroadcast = res.meta?.activeBroadcast ?: it.activeBroadcast,
                                lastSyncMessage = if (res.throttled) "Cloud sync deferred (throttled)" else "Synced (rev ${res.rev})"
                            )
                        }
                        if ((nextInviteCount > 0 && (nextInviteCount != prevInviteCount || _ui.value.watchInvites.isEmpty())) ||
                            nextFriendReqCount > prevFriendReqCount ||
                            nextUnreadRecCount > prevUnreadRecCount
                        ) {
                            refreshSocialInbox(silent = true)
                        } else if (nextInviteCount == 0 && prevInviteCount > 0) {
                            _ui.update { it.copy(watchInvites = emptyList(), watchPartyBannerInvite = null) }
                        }
                        val updatedProf = res.profile ?: _ui.value.activeProfile
                        if (_ui.value.sessionPersisted && updatedProf != null) {
                            store.saveSession(SavedSession(updatedProf.id, pinHash, updatedProf))
                        }
                        syncContinueWatchingWidget()
                    } catch (e: Exception) {
                        val msg = e.message.orEmpty()
                        val isAuthRejected = e is SyncBackend.AuthFailedException ||
                            msg.contains("Unauthorized", ignoreCase = true) ||
                            msg.contains("User not found", ignoreCase = true) ||
                            msg.contains("Invalid username or password", ignoreCase = true)
                        if (isAuthRejected) {
                            _ui.update { it.copy(isSyncing = false) }
                            logout(expiredMessage = "Your session expired or password was changed. Please sign in again.")
                            return@withLock
                        }
                        _ui.update { it.copy(isSyncing = false, lastSyncMessage = "Sync failed: ${e.message}") }
                    }
                }
                if (syncPendingAgain.getAndSet(false)) {
                    syncNow(silent = true, force = syncPendingForce.getAndSet(false))
                }
            }
        }
    }

    fun onAppResumed() {
        if (_ui.value.activeProfile == null || _ui.value.syncServerUrl.isBlank()) return
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastResumeSyncAtMs >= 5_000L) {
            lastResumeSyncAtMs = nowMs
            syncNow(silent = true, force = false)
        }
    }

    fun onAppBackgrounded() {
        if (debouncedSyncJob?.isActive == true && _ui.value.activeProfile != null && _ui.value.syncServerUrl.isNotBlank()) {
            debouncedSyncJob?.cancel()
            debouncedSyncJob = null
            syncNow(silent = true, force = true)
        }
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
    private fun captureCurrentBackEntry(cur: UiState): NavBackEntry? = when (cur.currentTab) {
        NavTab.Details -> cur.detailsAnime?.let {
            NavBackEntry.Details(
                anime = it,
                episodes = cur.detailsEpisodes,
                seriesEpisodes = cur.detailsSeriesEpisodes,
                selectedSeason = cur.selectedSeriesSeason,
                franchise = cur.detailsFranchise,
                franchiseEdges = cur.detailsFranchiseEdges,
                scrollSessionId = cur.detailsScrollSessionId
            )
        }
        NavTab.Search -> NavBackEntry.Search(
            query = cur.searchQuery,
            filters = cur.searchFilters,
            results = cur.searchResults,
            rawResults = cur.rawSearchResults,
            hasMore = cur.searchDiscoverHasMore,
            cursor = cur.searchDiscoverCursor,
            openedFromDetails = cur.searchOpenedFromDetails,
            discoverKind = cur.discoverKind,
            completedSearchQuery = cur.completedSearchQuery,
            completedSearchFilter = cur.completedSearchFilter,
            searchScrollSessionId = cur.searchScrollSessionId,
            expandedDiscovery = cur.expandedDiscovery,
            expandedDiscoveryKind = cur.expandedDiscoveryKind,
            expandedDiscoveryItems = cur.expandedDiscoveryItems,
            expandedDiscoveryPage = cur.expandedDiscoveryPage,
            expandedDiscoveryHasMore = cur.expandedDiscoveryHasMore,
            expandedDiscoverySessionId = cur.expandedDiscoverySessionId
        )
        NavTab.Lists -> NavBackEntry.Lists(selectedListId = cur.selectedStatusListId)
        NavTab.Collections -> NavBackEntry.Collections(selectedCollectionId = cur.selectedCollectionId)
        NavTab.Friends -> NavBackEntry.Friends(
            subTab = cur.friendsSubTab,
            viewingFriend = cur.viewingFriend,
            viewingFriendLibrary = cur.viewingFriendLibrary,
            friendLibraryMode = cur.friendLibraryMode,
            friendLibrarySelectedListId = cur.friendLibrarySelectedListId,
            friendLibrarySelectedColId = cur.friendLibrarySelectedColId,
            friendLibrarySessionId = cur.friendLibrarySessionId,
            viewingFriendHistory = cur.viewingFriendHistory,
            viewingFriendUpdatedAt = cur.viewingFriendUpdatedAt,
            friendLibrarySelectedDetailColId = cur.friendLibrarySelectedDetailColId,
            viewingFriendLocked = cur.viewingFriendLocked
        )
        else -> NavBackEntry.Tab(cur.currentTab)
    }

    private fun pushTabOntoBackStack(
        cur: UiState,
        target: NavTab,
        allowSameTabDetails: Boolean = false
    ): List<NavBackEntry> {
        if (target == cur.currentTab && !(allowSameTabDetails && target == NavTab.Details)) {
            return cur.navBackStack
        }
        val entry = captureCurrentBackEntry(cur) ?: return cur.navBackStack
        val last = cur.navBackStack.lastOrNull()
        val sameTab = when {
            last is NavBackEntry.Tab && entry is NavBackEntry.Tab -> last.tab == entry.tab
            last is NavBackEntry.Search && entry is NavBackEntry.Search ->
                last.query == entry.query &&
                    last.filters == entry.filters &&
                    last.expandedDiscovery == entry.expandedDiscovery
            last is NavBackEntry.Details && entry is NavBackEntry.Details ->
                last.anime.anilistId == entry.anime.anilistId
            last is NavBackEntry.Lists && entry is NavBackEntry.Lists ->
                last.selectedListId == entry.selectedListId
            last is NavBackEntry.Collections && entry is NavBackEntry.Collections ->
                last.selectedCollectionId == entry.selectedCollectionId
            last is NavBackEntry.Friends && entry is NavBackEntry.Friends ->
                last.subTab == entry.subTab && last.viewingFriend?.id == entry.viewingFriend?.id
            else -> false
        }
        val next = if (sameTab) cur.navBackStack else cur.navBackStack + entry
        return if (next.size > 20) next.takeLast(20) else next
    }

    fun openUpcomingScreen() {
        navigate(NavTab.Upcoming)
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
                searchOpenedFromDetails = if (tab == NavTab.Search) false else cur.searchOpenedFromDetails,
                showAutocomplete = false,
                autocompleteResults = if (leavingSearchArea) emptyList() else cur.autocompleteResults,
                isPlayerFullscreen = if (tab != NavTab.NowPlaying) false else if (cur.currentTab != NavTab.NowPlaying) true else cur.isPlayerFullscreen,
                selectedDownloadFolderKey = if (tab != NavTab.Downloads) null else cur.selectedDownloadFolderKey
            )
        }
        if (tab == NavTab.Search) {
            val cur = _ui.value
            if (cur.searchQuery.isBlank() && !cur.searchFilters.hasActiveDiscoverMode()) {
                if (cur.mediaFilter == MediaFilter.All) {
                    ensureAllDiscoveryFeedsLoaded()
                } else if (cur.discoveryFeed.trending.isEmpty()) {
                    refreshDiscoveryFeed()
                }
            }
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
        if (cur.currentTab == NavTab.Downloads && cur.selectedDownloadFolderKey != null) {
            closeDownloadFolder()
            return true
        }
        if (cur.currentTab == NavTab.Friends && cur.viewingFriend != null) {
            closeFriendLibrary()
            return true
        }
        if (cur.currentTab == NavTab.Search && cur.expandedDiscovery != null) {
            closeExpandedDiscovery()
            return true
        }
        if (cur.currentTab == NavTab.Search && !cur.searchOpenedFromDetails &&
            (cur.searchResults.isNotEmpty() || cur.searchQuery.isNotBlank() || cur.searchFilters.hasActiveDiscoverMode())
        ) {
            searchJob?.cancel()
            val resetSession = nextScrollSessionId()
            _ui.update {
                it.copy(
                    searchResults = emptyList(),
                    rawSearchResults = emptyList(),
                    searchQuery = "",
                    searchFilters = SearchFilters(),
                    mediaFilter = MediaFilter.All,
                    searchDiscoverHasMore = false,
                    searchDiscoverLoadingMore = false,
                    searchDiscoverCursor = DiscoverCursor(),
                    isSearching = false,
                    completedSearchQuery = "",
                    searchScrollSessionId = resetSession
                )
            }
            ensureAllDiscoveryFeedsLoaded()
            return true
        }
        if (cur.navBackStack.isNotEmpty()) {
            val remaining = cur.navBackStack.toMutableList()
            while (remaining.isNotEmpty()) {
                when (val prev = remaining.removeAt(remaining.lastIndex)) {
                    is NavBackEntry.Tab -> {
                        if (prev.tab == cur.currentTab) continue
                        if (prev.tab == NavTab.Details && cur.detailsAnime == null) continue
                        if (prev.tab == NavTab.NowPlaying && (cur.activeSession == null || !cur.miniPlayerActive)) continue
                        _ui.update {
                            it.copy(
                                currentTab = prev.tab,
                                navBackStack = remaining,
                                searchOpenedFromDetails = false,
                                isPlayerFullscreen = false,
                                showAutocomplete = false
                            )
                        }
                        return true
                    }
                    is NavBackEntry.Details -> {
                        _ui.update {
                            it.copy(
                                currentTab = NavTab.Details,
                                navBackStack = remaining,
                                detailsAnime = prev.anime,
                                detailsEpisodes = prev.episodes,
                                detailsSeriesEpisodes = prev.seriesEpisodes,
                                selectedSeriesSeason = prev.selectedSeason,
                                detailsFranchise = prev.franchise,
                                detailsFranchiseEdges = prev.franchiseEdges,
                                detailsLoadingEpisodes = false,
                                detailsLoadingFranchise = false,
                                detailsScrollSessionId = prev.scrollSessionId,
                                searchOpenedFromDetails = false,
                                isPlayerFullscreen = false,
                                showAutocomplete = false
                            )
                        }
                        return true
                    }
                    is NavBackEntry.Search -> {
                        searchJob?.cancel()
                        expandedDiscoveryJob?.cancel()
                        _ui.update {
                            it.copy(
                                currentTab = NavTab.Search,
                                navBackStack = remaining,
                                searchQuery = prev.query,
                                searchFilters = prev.filters,
                                mediaFilter = prev.filters.mediaType,
                                discoverKind = prev.discoverKind,
                                searchResults = prev.results,
                                rawSearchResults = prev.rawResults,
                                searchDiscoverHasMore = prev.hasMore,
                                searchDiscoverCursor = prev.cursor,
                                searchOpenedFromDetails = prev.openedFromDetails,
                                completedSearchQuery = prev.completedSearchQuery,
                                completedSearchFilter = prev.completedSearchFilter,
                                searchScrollSessionId = prev.searchScrollSessionId,
                                expandedDiscovery = prev.expandedDiscovery,
                                expandedDiscoveryKind = prev.expandedDiscoveryKind,
                                expandedDiscoveryItems = prev.expandedDiscoveryItems,
                                expandedDiscoveryPage = prev.expandedDiscoveryPage,
                                expandedDiscoveryHasMore = prev.expandedDiscoveryHasMore,
                                expandedDiscoveryLoading = prev.expandedDiscoveryItems.isEmpty() && prev.expandedDiscovery != null,
                                expandedDiscoveryLoadingMore = false,
                                expandedDiscoveryError = false,
                                expandedDiscoveryLoadMoreError = false,
                                expandedDiscoverySessionId = prev.expandedDiscoverySessionId,
                                isPlayerFullscreen = false,
                                showAutocomplete = false
                            )
                        }
                        return true
                    }
                    is NavBackEntry.Lists -> {
                        _ui.update {
                            it.copy(
                                currentTab = NavTab.Lists,
                                navBackStack = remaining,
                                selectedStatusListId = prev.selectedListId,
                                searchOpenedFromDetails = false,
                                isPlayerFullscreen = false,
                                showAutocomplete = false
                            )
                        }
                        return true
                    }
                    is NavBackEntry.Collections -> {
                        _ui.update {
                            it.copy(
                                currentTab = NavTab.Collections,
                                navBackStack = remaining,
                                selectedCollectionId = prev.selectedCollectionId,
                                searchOpenedFromDetails = false,
                                isPlayerFullscreen = false,
                                showAutocomplete = false
                            )
                        }
                        return true
                    }
                    is NavBackEntry.Friends -> {
                        friendLibraryJob?.cancel()
                        _ui.update {
                            it.copy(
                                currentTab = NavTab.Friends,
                                navBackStack = remaining,
                                friendsSubTab = prev.subTab,
                                viewingFriend = prev.viewingFriend,
                                viewingFriendLibrary = prev.viewingFriendLibrary,
                                viewingFriendHistory = prev.viewingFriendHistory,
                                viewingFriendUpdatedAt = prev.viewingFriendUpdatedAt,
                                viewingFriendLocked = prev.viewingFriendLocked,
                                friendLibraryMode = prev.friendLibraryMode,
                                friendLibrarySelectedListId = prev.friendLibrarySelectedListId,
                                friendLibrarySelectedColId = prev.friendLibrarySelectedColId,
                                friendLibrarySelectedDetailColId = prev.friendLibrarySelectedDetailColId,
                                friendLibrarySessionId = prev.friendLibrarySessionId,
                                friendLibraryLoading = false,
                                friendLibraryError = null,
                                searchOpenedFromDetails = false,
                                isPlayerFullscreen = false,
                                showAutocomplete = false
                            )
                        }
                        return true
                    }
                }
            }
        }
        if (cur.currentTab != NavTab.Home) {
            _ui.update {
                it.copy(
                    currentTab = NavTab.Home,
                    navBackStack = emptyList(),
                    searchOpenedFromDetails = false,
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
        val cleanAl = target.anilistId.removePrefix("al:").trim()
        debouncedSyncJob?.cancel()
        localMutationGen.incrementAndGet()
        if (cleanAl.isNotBlank()) {
            deletedCwSessionGuard[cleanAl] = nowUnix()
            if (lastSyncedPlayback?.mediaId?.removePrefix("al:")?.trim() == cleanAl) {
                lastSyncedPlayback = null
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            store.hideFromContinueWatching(prof.id, target)
            val hist = store.loadHistory(prof.id)
            val hidden = store.loadCwHidden(prof.id)
            _ui.update { it.copy(history = hist, cwHidden = hidden, removeCwTarget = null) }
            syncContinueWatchingWidget()
            syncNow(silent = true, force = true)
        }
    }

    fun clearAllContinueWatching() {
        val prof = _ui.value.activeProfile ?: return
        debouncedSyncJob?.cancel()
        localMutationGen.incrementAndGet()
        val now = nowUnix()
        _ui.value.history.forEach { e ->
            val cleanAl = e.anilistId.removePrefix("al:").trim()
            if (cleanAl.isNotBlank()) deletedCwSessionGuard[cleanAl] = now
        }
        lastSyncedPlayback = null
        viewModelScope.launch(Dispatchers.IO) {
            store.clearAllContinueWatching(prof.id)
            val hist = store.loadHistory(prof.id)
            val hidden = store.loadCwHidden(prof.id)
            _ui.update { it.copy(history = hist, cwHidden = hidden) }
            syncContinueWatchingWidget()
            syncNow(silent = true, force = true)
        }
    }

    private fun syncContinueWatchingWidget() {
        val st = _ui.value
        val activeProf = st.activeProfile
        viewModelScope.launch(Dispatchers.IO) {
            WidgetSnapshotManager.updateFromAppStateAndRefresh(
                context = getApplication(),
                signedIn = activeProf != null,
                theme = st.activeTheme,
                language = st.settings.language,
                history = st.history,
                cwHidden = st.cwHidden,
                library = st.library,
                nextEpisodeMap = st.nextEpisodeMap
            )
        }
    }

    fun refreshUpcomingCountdowns(forceRefresh: Boolean = false) {
        if (_ui.value.activeProfile == null) return
        viewModelScope.launch(Dispatchers.IO) {
            val cur = _ui.value
            val lib = cur.library
            val completedIds = lib.statusLists.firstOrNull { it.id == "completed" }?.items?.toSet().orEmpty()
            val droppedIds = lib.statusLists.filter { it.isDroppedList() }.flatMap { it.items }.toSet()
            val watchlistIds = buildList {
                lib.statusLists.firstOrNull { it.id == "watching" }?.items?.let { addAll(it) }
                lib.statusLists.firstOrNull { it.id == "plan_to_watch" }?.items?.let { addAll(it) }
                cur.visibleContinueWatching.forEach { add(it.anilistId) }
            }.map { it.removePrefix("al:").trim() }
                .filter { it.isNotBlank() && it !in completedIds && it !in droppedIds }
                .distinct()

            val candidates = watchlistIds.mapNotNull { id ->
                val cat = lib.catalog[id] ?: lib.catalog["al:$id"]
                    ?: cur.history.firstOrNull { it.anilistId == id }?.let { placeholderFromId(id, it.title) }
                    ?: return@mapNotNull null
                if (cat.isMovieDisplay()) null else cat
            }
            if (candidates.isEmpty()) {
                _ui.update { it.copy(nextEpisodeMap = emptyMap()) }
                return@launch
            }
            val fetched = runCatching {
                NextEpisodeRepository.fetchForItems(getApplication(), candidates, forceRefresh = forceRefresh)
            }.getOrDefault(emptyMap())
            _ui.update { state ->
                val activeDetailsId = state.detailsAnime?.anilistId?.removePrefix("al:")?.trim()
                val updatedDetailsNext = if (activeDetailsId != null && fetched.containsKey(activeDetailsId)) {
                    fetched[activeDetailsId]
                } else {
                    state.detailsNextEpisode
                }
                state.copy(
                    nextEpisodeMap = fetched,
                    detailsNextEpisode = updatedDetailsNext
                )
            }
            syncContinueWatchingWidget()
        }
    }

    // --- 7-Day Latest Episodes Tracker (Active Watching + CW, Strictly Excludes PTW & Dropped) ---
    fun refreshLatestEpisodes() {
        val prof = _ui.value.activeProfile ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val cur = _ui.value
            val lib = cur.library
            val activeCwIds = cur.visibleContinueWatching.map { it.anilistId }
            val seedIds = lib.trackedLatestSeedIds(activeCwIds)
            if (seedIds.isEmpty()) {
                _ui.update { it.copy(latestEpisodes = emptyList(), checkingLatest = false) }
                return@launch
            }
            _ui.update { it.copy(checkingLatest = true) }
            try {
                val now = nowUnix()
                val sorted = LatestEpisodesChecker.fetchAlerts(
                    library = lib,
                    history = cur.history,
                    miruroBase = cur.settings.miruroBase,
                    nowUnix = now,
                    cwHidden = cur.cwHidden
                )
                _ui.update { it.copy(latestEpisodes = sorted, checkingLatest = false) }
                val prevState = store.loadNotifiedEpisodes(prof.id)
                val eval = EpisodeNotificationTracker.evaluateEpisodes(prevState, sorted, now)
                store.saveNotifiedEpisodes(prof.id, eval.nextState)
                val settings = _ui.value.settings
                if (settings.notifyNewEpisodes && eval.toNotify.isNotEmpty()) {
                    AppNotificationHelper.notifyNewEpisodes(getApplication(), eval.toNotify, settings.language)
                }
            } catch (_: Exception) {
                _ui.update { it.copy(checkingLatest = false) }
            }
        }
    }

    fun handleEpisodeNotificationTap(anilistId: String, epNo: String, title: String) {
        val cleanId = anilistId.removePrefix("al:").trim()
        if (cleanId.isBlank()) return
        if (_ui.value.activeProfile == null) {
            pendingEpisodeNotification = Triple(cleanId, epNo, title)
            return
        }
        val anime = _ui.value.latestEpisodes.firstOrNull { it.anilistId == cleanId }?.anime
            ?: _ui.value.library.catalog[cleanId]
            ?: _ui.value.library.catalog["al:$cleanId"]
            ?: AnimeSearchResult(
                animeId = "$cleanId::",
                anilistId = cleanId,
                title = title.ifBlank { "Anime #$cleanId" }
            )
        openAnimeDetails(anime, NavTab.Home)
    }

    fun handleWidgetOpenHomeTap() {
        if (_ui.value.activeProfile == null) return
        _ui.update { cur ->
            if (cur.currentTab == NavTab.NowPlaying && cur.activeSession != null) {
                cur.copy(currentTab = NavTab.Home, miniPlayerActive = true, isPlayerFullscreen = false)
            } else {
                cur.copy(currentTab = NavTab.Home, navBackStack = emptyList(), isPlayerFullscreen = false)
            }
        }
    }

    fun handleWidgetOpenDetailsTap(
        anilistId: String,
        animeId: String,
        title: String,
        mediaKindWire: String,
        coverUrl: String?
    ) {
        val cleanId = anilistId.removePrefix("al:").trim()
        if (cleanId.isBlank()) return
        if (_ui.value.activeProfile == null) {
            pendingWidgetDetails = WidgetDetailsTarget(cleanId, animeId, title, mediaKindWire, coverUrl)
            return
        }
        val lib = _ui.value.library
        val kind = MediaKind.fromWire(mediaKindWire).let { k ->
            if (k != MediaKind.Anime) k
            else if (cleanId.startsWith("mv_")) MediaKind.Movie
            else if (cleanId.startsWith("tv_")) MediaKind.Series
            else MediaKind.Anime
        }
        val anime = lib.catalog[cleanId]
            ?: lib.catalog["al:$cleanId"]
            ?: placeholderFromId(cleanId, title).copy(
                animeId = animeId.ifBlank { if (kind.isCinema()) cleanId else "$cleanId::" },
                coverUrl = coverUrl,
                mediaKind = kind
            )
        openAnimeDetails(anime, NavTab.Home)
    }

    fun handleWidgetResumeTap(
        anilistId: String,
        animeId: String,
        epNo: String,
        title: String,
        mediaKindWire: String,
        coverUrl: String?,
        hasResume: Boolean
    ) {
        val cleanId = anilistId.removePrefix("al:").trim()
        if (cleanId.isBlank() || epNo.isBlank()) return
        if (_ui.value.activeProfile == null) {
            pendingWidgetResume = WidgetResumeTarget(cleanId, animeId, epNo, title, mediaKindWire, coverUrl, hasResume)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val lib = _ui.value.library
            if (downloadManager.findSavedEpisode(cleanId, title, epNo) == null) {
                runCatching { downloadManager.refreshSavedDownloads(lib.catalog) }
            }
            val saved = downloadManager.findSavedEpisode(cleanId, title, epNo)
            if (saved != null) {
                playOfflineDownload(saved)
                return@launch
            }
            if (!isNetworkAvailable()) {
                val isArabic = _ui.value.settings.language == AppLanguage.Arabic
                showToastError(
                    if (isArabic) "لا يوجد اتصال بالإنترنت ولم يتم تنزيل هذه الحلقة."
                    else "No internet connection and this episode is not downloaded."
                )
                return@launch
            }
            val kind = MediaKind.fromWire(mediaKindWire).let { k ->
                if (k != MediaKind.Anime) k
                else if (cleanId.startsWith("mv_")) MediaKind.Movie
                else if (cleanId.startsWith("tv_")) MediaKind.Series
                else MediaKind.Anime
            }
            val baseAnime = lib.catalog[cleanId]
                ?: lib.catalog["al:$cleanId"]
                ?: placeholderFromId(cleanId, title).copy(
                    animeId = animeId.ifBlank { if (kind.isCinema()) cleanId else "$cleanId::" },
                    coverUrl = coverUrl,
                    mediaKind = kind
                )
            val resume = _ui.value.activeProfile?.let { store.loadResumeFor(it.id, cleanId, epNo) }
            if (hasResume || resume != null || baseAnime.isMovie()) {
                playEpisode(baseAnime, epNo)
            } else {
                playContinueWatching(
                    WatchHistoryEntry(
                        epNo = epNo,
                        anilistId = cleanId,
                        title = baseAnime.title,
                        timestamp = nowUnix(),
                        resume = null
                    )
                )
            }
        }
    }

    fun handleAppUpdateNotificationTap() {
        if (_ui.value.availableUpdate != null) {
            _ui.update { it.copy(updateDismissed = false) }
        } else {
            checkForAppUpdates(manual = true)
        }
    }

    private fun ensureAllDiscoveryFeedsLoaded() {
        val feeds = _ui.value.discoveryFeeds
        for (k in MediaKind.entries) {
            if (feeds[k] == null || feeds[k]?.trending.isNullOrEmpty()) {
                refreshDiscoveryFeed(k)
            }
        }
    }

    private suspend fun discoverFilteredUnified(
        filters: SearchFilters,
        cursor: DiscoverCursor
    ): DiscoverBatchResult = coroutineScope {
        val animeOnlyFmt = filters.animeFormat in setOf(
            AnimeFormatFilter.Tv,
            AnimeFormatFilter.Ova,
            AnimeFormatFilter.Ona,
            AnimeFormatFilter.Special
        )
        val wantAnime = filters.mediaType == MediaFilter.All || filters.mediaType == MediaFilter.Anime
        val wantMovie = !animeOnlyFmt && (filters.mediaType == MediaFilter.All || filters.mediaType == MediaFilter.Movie)
        val wantSeries = !animeOnlyFmt && (filters.mediaType == MediaFilter.All || filters.mediaType == MediaFilter.Series)

        val aDef = if (wantAnime) {
            async { runCatching { ExternalApis.fetchFilteredDiscover(filters, cursor.animePage + 1, 50) } }
        } else null
        val mDef = if (wantMovie) {
            async { runCatching { CinemaClient.fetchFilteredDiscover(MediaKind.Movie, filters, cursor.movieSkip) } }
        } else null
        val sDef = if (wantSeries) {
            async { runCatching { CinemaClient.fetchFilteredDiscover(MediaKind.Series, filters, cursor.seriesSkip) } }
        } else null

        val aAttempt = aDef?.await()
        val mAttempt = mDef?.await()
        val sAttempt = sDef?.await()

        val aRes = aAttempt?.getOrNull()
        val mRes = mAttempt?.getOrNull()
        val sRes = sAttempt?.getOrNull()

        val aFailed = aAttempt?.isFailure == true
        val mFailed = mAttempt?.isFailure == true
        val sFailed = sAttempt?.isFailure == true
        val anyFailed = aFailed || mFailed || sFailed

        val nextCursor = DiscoverCursor(
            animePage = if (aRes != null) cursor.animePage + 1 else cursor.animePage,
            movieSkip = mRes?.second ?: cursor.movieSkip,
            seriesSkip = sRes?.second ?: cursor.seriesSkip
        )
        val hasMore = (aRes?.second == true) || (mRes?.third == true) || (sRes?.third == true) || anyFailed

        val aList = aRes?.first.orEmpty()
        val mList = mRes?.first.orEmpty()
        val sList = sRes?.first.orEmpty()
        val combined = mutableListOf<AnimeSearchResult>()
        val seen = mutableSetOf<String>()
        val maxLen = maxOf(aList.size, mList.size, sList.size)
        for (i in 0 until maxLen) {
            aList.getOrNull(i)?.let { if (seen.add(it.anilistId)) combined.add(it) }
            mList.getOrNull(i)?.let { if (seen.add(it.anilistId)) combined.add(it) }
            sList.getOrNull(i)?.let { if (seen.add(it.anilistId)) combined.add(it) }
        }

        val finalItems = if (filters.effectiveSort(hasQuery = false) in listOf(SearchSort.TopRated, SearchSort.Newest)) {
            SearchFilterEngine.applyClientFiltersAndSort(combined, filters, hasQuery = false)
        } else {
            combined
        }
        DiscoverBatchResult(finalItems, nextCursor, hasMore, hadError = anyFailed)
    }

    fun updateSearchFilters(
        debounceMs: Long = 350L,
        transform: (SearchFilters) -> SearchFilters
    ) {
        val prev = _ui.value
        val nextFilters = transform(prev.searchFilters)
        val nextDiscoverKind = when (nextFilters.mediaType) {
            MediaFilter.Anime -> MediaKind.Anime
            MediaFilter.Movie -> MediaKind.Movie
            MediaFilter.Series -> MediaKind.Series
            MediaFilter.All -> prev.discoverKind
        }
        val query = prev.searchQuery.trim()
        val effectiveFilters = if (query.isEmpty() && nextFilters.sort == SearchSort.Relevance) {
            nextFilters.copy(sort = SearchSort.MostPopular)
        } else {
            nextFilters
        }

        _ui.update {
            it.copy(
                searchFilters = effectiveFilters,
                mediaFilter = effectiveFilters.mediaType,
                discoverKind = nextDiscoverKind,
                expandedDiscovery = null
            )
        }

        if (prev.currentTab != NavTab.Search) {
            if (query.isBlank() && !effectiveFilters.hasActiveDiscoverMode()) {
                if (effectiveFilters.mediaType == MediaFilter.All) ensureAllDiscoveryFeedsLoaded()
                else refreshDiscoveryFeed(nextDiscoverKind)
            }
            return
        }

        searchJob?.cancel()
        if (query.isEmpty() && !effectiveFilters.hasActiveDiscoverMode()) {
            val nextSession = nextScrollSessionId()
            _ui.update {
                it.copy(
                    searchResults = emptyList(),
                    rawSearchResults = emptyList(),
                    searchDiscoverHasMore = false,
                    searchDiscoverLoadingMore = false,
                    searchDiscoverCursor = DiscoverCursor(),
                    isSearching = false,
                    completedSearchQuery = "",
                    searchScrollSessionId = nextSession
                )
            }
            if (effectiveFilters.mediaType == MediaFilter.All) {
                ensureAllDiscoveryFeedsLoaded()
            } else {
                val cached = _ui.value.discoveryFeeds[nextDiscoverKind]
                if (cached == null || cached.trending.isEmpty()) refreshDiscoveryFeed(nextDiscoverKind)
                else _ui.update { it.copy(discoveryFeed = cached) }
            }
            return
        }

        // Fast client-side re-filter when query & mediaType match cached raw results
        if (query.isNotEmpty() &&
            prev.completedSearchQuery == query &&
            prev.completedSearchFilter == effectiveFilters.mediaType &&
            prev.rawSearchResults.isNotEmpty()
        ) {
            val filtered = SearchFilterEngine.applyClientFiltersAndSort(prev.rawSearchResults, effectiveFilters, hasQuery = true)
            _ui.update {
                it.copy(
                    searchResults = filtered,
                    isSearching = false,
                    searchDiscoverHasMore = false
                )
            }
            return
        }

        _ui.update { it.copy(isSearching = true, searchDiscoverHasMore = false, searchDiscoverLoadingMore = false) }
        searchJob = viewModelScope.launch(Dispatchers.IO) {
            if (debounceMs > 0L) delay(debounceMs)
            if (query.isEmpty()) {
                val batch = runCatching {
                    discoverFilteredUnified(effectiveFilters, DiscoverCursor())
                }.getOrElse { DiscoverBatchResult(emptyList(), DiscoverCursor(), false) }
                prefetchPosters(batch.items, maxItems = 30)
                _ui.update { cur ->
                    if (cur.searchQuery.trim().isEmpty() && cur.searchFilters == effectiveFilters) {
                        cur.copy(
                            rawSearchResults = batch.items,
                            searchResults = batch.items,
                            searchDiscoverCursor = batch.nextCursor,
                            searchDiscoverHasMore = batch.hasMore,
                            isSearching = false,
                            completedSearchQuery = ""
                        )
                    } else cur
                }
            } else {
                val raw = runCatching {
                    unifiedSearch(query, _ui.value.settings.exactMatch, effectiveFilters.mediaType)
                }.getOrDefault(emptyList())
                val filtered = SearchFilterEngine.applyClientFiltersAndSort(raw, effectiveFilters, hasQuery = true)
                prefetchPosters(filtered, maxItems = 30)
                _ui.update { cur ->
                    if (cur.searchQuery.trim() == query && cur.searchFilters == effectiveFilters) {
                        cur.copy(
                            rawSearchResults = raw,
                            searchResults = filtered,
                            isSearching = false,
                            completedSearchQuery = query,
                            completedSearchFilter = effectiveFilters.mediaType,
                            searchDiscoverHasMore = false
                        )
                    } else cur
                }
            }
        }
    }

    fun clearFiltersSearchTitleOnly() {
        updateSearchFilters(debounceMs = 0L) { cur ->
            val hasQ = _ui.value.searchQuery.trim().isNotEmpty()
            cur.clearNarrowingFilters(hasQ)
        }
    }

    fun resetAllSearchFilters() {
        updateSearchFilters(debounceMs = 0L) { cur ->
            val hasQ = _ui.value.searchQuery.trim().isNotEmpty()
            cur.resetAll(hasQ)
        }
    }

    fun loadMoreFilteredDiscover() {
        val cur = _ui.value
        if (cur.searchQuery.isNotBlank() || !cur.searchDiscoverHasMore || cur.searchDiscoverLoadingMore || cur.isSearching) {
            return
        }
        val filters = cur.searchFilters
        var cursor = cur.searchDiscoverCursor
        _ui.update { it.copy(searchDiscoverLoadingMore = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val includesAnime = filters.mediaType == MediaFilter.All || filters.mediaType == MediaFilter.Anime
            val maxSubBatches = if (includesAnime) 2 else 5
            var addedThisClick = 0
            var hasMore = true

            try {
                for (subIdx in 0 until maxSubBatches) {
                    if (subIdx > 0) delay(720L)
                    val curState = _ui.value
                    if (curState.searchFilters != filters || curState.searchQuery.isNotBlank()) {
                        break
                    }
                    val batch = discoverFilteredUnified(filters, cursor)
                    cursor = batch.nextCursor
                    hasMore = batch.hasMore

                    var newlyAddedCount = 0
                    val newItems = mutableListOf<AnimeSearchResult>()
                    _ui.update { st ->
                        if (st.searchFilters == filters && st.searchQuery.isBlank()) {
                            val seen = st.rawSearchResults.map { it.anilistId }.toHashSet()
                            val uniqueBatch = batch.items.filter { seen.add(it.anilistId) }
                            newlyAddedCount = uniqueBatch.size
                            newItems.addAll(uniqueBatch)
                            val mergedRaw = st.rawSearchResults + uniqueBatch
                            val sorted = if (filters.effectiveSort(hasQuery = false) in listOf(SearchSort.TopRated, SearchSort.Newest)) {
                                SearchFilterEngine.applyClientFiltersAndSort(mergedRaw, filters, hasQuery = false)
                            } else mergedRaw
                            st.copy(
                                rawSearchResults = mergedRaw,
                                searchResults = sorted,
                                searchDiscoverCursor = cursor,
                                searchDiscoverHasMore = hasMore,
                                searchDiscoverLoadingMore = true
                            )
                        } else {
                            st
                        }
                    }
                    if (newItems.isNotEmpty()) {
                        prefetchPosters(newItems, maxItems = 30)
                    }
                    addedThisClick += newlyAddedCount
                    if (batch.hadError || !hasMore || addedThisClick >= 100) {
                        break
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                hasMore = true
            } finally {
                _ui.update { st ->
                    if (st.searchFilters == filters && st.searchQuery.isBlank()) {
                        st.copy(
                            searchDiscoverHasMore = hasMore,
                            searchDiscoverLoadingMore = false
                        )
                    } else {
                        st.copy(searchDiscoverLoadingMore = false)
                    }
                }
            }
        }
    }

    fun openGenreDiscover(kind: MediaKind, rawGenre: String) {
        autocompleteJob?.cancel()
        searchJob?.cancel()
        val targetFilters = SearchFilters.forGenre(kind, rawGenre)
        val nextSession = nextScrollSessionId()
        _ui.update { cur ->
            cur.copy(
                navBackStack = pushTabOntoBackStack(cur, NavTab.Search),
                currentTab = NavTab.Search,
                searchQuery = "",
                autocompleteResults = emptyList(),
                showAutocomplete = false,
                expandedDiscovery = null,
                searchFilters = targetFilters,
                mediaFilter = targetFilters.mediaType,
                discoverKind = kind,
                searchOpenedFromDetails = true,
                rawSearchResults = emptyList(),
                searchResults = emptyList(),
                searchDiscoverCursor = DiscoverCursor(),
                searchDiscoverHasMore = false,
                searchDiscoverLoadingMore = false,
                completedSearchQuery = "",
                searchScrollSessionId = nextSession,
                isSearching = true
            )
        }
        searchJob = viewModelScope.launch(Dispatchers.IO) {
            val batch = runCatching {
                discoverFilteredUnified(targetFilters, DiscoverCursor())
            }.getOrElse { DiscoverBatchResult(emptyList(), DiscoverCursor(), false) }
            prefetchPosters(batch.items, maxItems = 30)
            _ui.update { cur ->
                if (cur.searchFilters == targetFilters && cur.searchQuery.isBlank()) {
                    cur.copy(
                        rawSearchResults = batch.items,
                        searchResults = batch.items,
                        searchDiscoverCursor = batch.nextCursor,
                        searchDiscoverHasMore = batch.hasMore,
                        isSearching = false
                    )
                } else cur
            }
        }
    }

    fun setMediaFilter(filter: MediaFilter) {
        updateSearchFilters(debounceMs = 350L) { it.withMediaType(filter) }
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
                searchFilters = it.searchFilters.withMediaType(nextFilter),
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
            val curFilters = _ui.value.searchFilters
            val nextFilters = if (curFilters.sort == SearchSort.Relevance) {
                curFilters.copy(sort = SearchSort.MostPopular)
            } else curFilters
            val nextSession = nextScrollSessionId()
            _ui.update {
                it.copy(
                    searchQuery = q,
                    searchFilters = nextFilters,
                    autocompleteResults = emptyList(),
                    showAutocomplete = false,
                    searchResults = emptyList(),
                    rawSearchResults = emptyList(),
                    searchDiscoverHasMore = false,
                    searchDiscoverLoadingMore = false,
                    isSearching = nextFilters.hasActiveDiscoverMode() && it.currentTab == NavTab.Search,
                    completedSearchQuery = "",
                    searchScrollSessionId = nextSession
                )
            }
            if (_ui.value.currentTab == NavTab.Search && nextFilters.hasActiveDiscoverMode()) {
                updateSearchFilters(debounceMs = 0L) { nextFilters }
            } else {
                if (_ui.value.mediaFilter == MediaFilter.All) ensureAllDiscoveryFeedsLoaded()
                else if (_ui.value.discoveryFeed.trending.isEmpty()) refreshDiscoveryFeed()
            }
            return
        }
        val curFilters = _ui.value.searchFilters
        val nextFilters = if (!curFilters.hasActiveDiscoverMode() && curFilters.sort == SearchSort.MostPopular) {
            curFilters.copy(sort = SearchSort.Relevance)
        } else curFilters
        val onSearchTab = _ui.value.currentTab == NavTab.Search
        _ui.update { it.copy(searchQuery = q, searchFilters = nextFilters, isSearching = onSearchTab) }
        if (onSearchTab) {
            val exact = _ui.value.settings.exactMatch
            searchJob = viewModelScope.launch(Dispatchers.IO) {
                delay(350L)
                try {
                    val res = unifiedSearch(trimmed, exact, nextFilters.mediaType)
                    val filtered = SearchFilterEngine.applyClientFiltersAndSort(res, nextFilters, hasQuery = true)
                    prefetchPosters(filtered, maxItems = 30)
                    _ui.update { cur ->
                        if (cur.searchQuery.trim() == trimmed) {
                            cur.copy(
                                rawSearchResults = res,
                                searchResults = filtered,
                                isSearching = false,
                                completedSearchQuery = trimmed,
                                completedSearchFilter = nextFilters.mediaType,
                                searchDiscoverHasMore = false,
                                showAutocomplete = false,
                                searchScrollSessionId = if (cur.completedSearchQuery != trimmed) nextScrollSessionId() else cur.searchScrollSessionId
                            )
                        } else {
                            cur
                        }
                    }
                } catch (_: Exception) {
                    _ui.update { cur ->
                        if (cur.searchQuery.trim() == trimmed) {
                            cur.copy(
                                rawSearchResults = emptyList(),
                                searchResults = emptyList(),
                                isSearching = false,
                                completedSearchQuery = trimmed,
                                completedSearchFilter = nextFilters.mediaType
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
                unifiedSearch(trimmed, exactMatch = false, filter = _ui.value.searchFilters.mediaType, limitPerSource = 5).take(8)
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
            val curFilters = _ui.value.searchFilters
            val nextFilters = if (curFilters.sort == SearchSort.Relevance) {
                curFilters.copy(sort = SearchSort.MostPopular)
            } else curFilters
            val nextSession = nextScrollSessionId()
            _ui.update {
                it.copy(
                    searchFilters = nextFilters,
                    searchResults = emptyList(),
                    rawSearchResults = emptyList(),
                    isSearching = nextFilters.hasActiveDiscoverMode(),
                    completedSearchQuery = "",
                    searchScrollSessionId = nextSession,
                    navBackStack = pushTabOntoBackStack(it, NavTab.Search),
                    currentTab = NavTab.Search
                )
            }
            if (nextFilters.hasActiveDiscoverMode()) {
                updateSearchFilters(debounceMs = 0L) { nextFilters }
            } else {
                ensureAllDiscoveryFeedsLoaded()
            }
            return
        }
        val activeFilters = _ui.value.searchFilters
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
                val raw = unifiedSearch(q, _ui.value.settings.exactMatch, activeFilters.mediaType)
                val filtered = SearchFilterEngine.applyClientFiltersAndSort(raw, activeFilters, hasQuery = true)
                prefetchPosters(filtered, maxItems = 30)
                _ui.update { cur ->
                    if (cur.searchQuery.trim() == q) {
                        cur.copy(
                            rawSearchResults = raw,
                            searchResults = filtered,
                            isSearching = false,
                            completedSearchQuery = q,
                            completedSearchFilter = activeFilters.mediaType,
                            searchDiscoverHasMore = false,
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
                            completedSearchFilter = activeFilters.mediaType,
                            rawSearchResults = emptyList(),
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

    private suspend fun fetchCategoryPageWithHops(
        kind: MediaKind,
        cat: DiscoveryCategory,
        startPage: Int
    ): Triple<List<AnimeSearchResult>, Int, Boolean> {
        var page = startPage
        var hops = 0
        while (true) {
            val (items, hasMore) = when (kind) {
                MediaKind.Anime -> ExternalApis.fetchDiscoveryCategoryPage(cat, page, 50)
                MediaKind.Movie, MediaKind.Series -> CinemaClient.fetchDiscoveryCategoryPage(kind, cat, page)
            }
            if (items.isNotEmpty() || !hasMore || hops >= 2) {
                return Triple(items, page, hasMore && items.isNotEmpty())
            }
            hops += 1
            page += 1
            delay(300L)
        }
    }

    fun openDiscoveryCategory(cat: DiscoveryCategory) {
        expandedDiscoveryJob?.cancel()
        val kind = when (_ui.value.searchFilters.mediaType) {
            MediaFilter.Anime -> MediaKind.Anime
            MediaFilter.Movie -> MediaKind.Movie
            MediaFilter.Series -> MediaKind.Series
            MediaFilter.All -> _ui.value.discoverKind
        }
        val sessionId = nextScrollSessionId()
        _ui.update {
            it.copy(
                expandedDiscovery = cat,
                expandedDiscoveryKind = kind,
                expandedDiscoveryItems = emptyList(),
                expandedDiscoveryPage = 1,
                expandedDiscoveryHasMore = false,
                expandedDiscoveryLoading = true,
                expandedDiscoveryLoadingMore = false,
                expandedDiscoveryError = false,
                expandedDiscoveryLoadMoreError = false,
                expandedDiscoverySessionId = sessionId
            )
        }
        expandedDiscoveryJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val (items, resolvedPage, hasMore) = fetchCategoryPageWithHops(kind, cat, 1)
                prefetchPosters(items, maxItems = 24)
                _ui.update { cur ->
                    if (cur.expandedDiscoverySessionId != sessionId) cur
                    else cur.copy(
                        expandedDiscoveryItems = items,
                        expandedDiscoveryPage = resolvedPage,
                        expandedDiscoveryHasMore = hasMore,
                        expandedDiscoveryLoading = false,
                        expandedDiscoveryError = items.isEmpty()
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _ui.update { cur ->
                    if (cur.expandedDiscoverySessionId != sessionId) cur
                    else cur.copy(
                        expandedDiscoveryLoading = false,
                        expandedDiscoveryError = cur.expandedDiscoveryItems.isEmpty()
                    )
                }
            }
        }
    }

    fun loadMoreDiscoveryCategory() {
        val cur = _ui.value
        val cat = cur.expandedDiscovery ?: return
        if (cur.expandedDiscoveryLoading || cur.expandedDiscoveryLoadingMore) return
        val kind = cur.expandedDiscoveryKind
        val sessionId = cur.expandedDiscoverySessionId
        var nextPage = cur.expandedDiscoveryPage + 1
        _ui.update {
            it.copy(
                expandedDiscoveryLoadingMore = true,
                expandedDiscoveryLoadMoreError = false
            )
        }
        expandedDiscoveryJob = viewModelScope.launch(Dispatchers.IO) {
            val maxSubPages = if (kind == MediaKind.Anime) 2 else 5
            val paceMs = if (kind == MediaKind.Anime) 720L else 680L
            var addedThisClick = 0
            var hasMore = true
            var hitTransientError = false

            try {
                for (subIdx in 0 until maxSubPages) {
                    if (subIdx > 0) delay(paceMs)
                    if (_ui.value.expandedDiscoverySessionId != sessionId) break
                    val (items, resolvedPage, pageHasMore) = fetchCategoryPageWithHops(kind, cat, nextPage)
                    hasMore = pageHasMore
                    nextPage = resolvedPage + 1
                    val newlyAppended = mutableListOf<AnimeSearchResult>()
                    _ui.update { state ->
                        if (state.expandedDiscoverySessionId != sessionId) state
                        else {
                            val seen = state.expandedDiscoveryItems.map { it.anilistId }.toHashSet()
                            val uniqueNew = items.filter { seen.add(it.anilistId) }
                            newlyAppended.addAll(uniqueNew)
                            val appended = state.expandedDiscoveryItems + uniqueNew
                            state.copy(
                                expandedDiscoveryItems = appended,
                                expandedDiscoveryPage = resolvedPage,
                                expandedDiscoveryHasMore = hasMore,
                                expandedDiscoveryLoadingMore = true,
                                expandedDiscoveryLoadMoreError = false
                            )
                        }
                    }
                    if (newlyAppended.isNotEmpty()) {
                        prefetchPosters(newlyAppended, maxItems = 24)
                    }
                    addedThisClick += newlyAppended.size
                    if (!hasMore || addedThisClick >= 100) break
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                hitTransientError = true
                hasMore = true
            } finally {
                _ui.update { state ->
                    if (state.expandedDiscoverySessionId != sessionId) state
                    else state.copy(
                        expandedDiscoveryHasMore = if (hitTransientError) true else hasMore,
                        expandedDiscoveryLoadingMore = false,
                        expandedDiscoveryLoadMoreError = hitTransientError && addedThisClick == 0
                    )
                }
            }
        }
    }

    fun closeExpandedDiscovery() {
        expandedDiscoveryJob?.cancel()
        _ui.update {
            it.copy(
                expandedDiscovery = null,
                expandedDiscoveryLoading = false,
                expandedDiscoveryLoadingMore = false,
                expandedDiscoveryError = false,
                expandedDiscoveryLoadMoreError = false
            )
        }
    }

    // --- Anime Details & Franchise ---
    fun openAnimeDetails(anime: AnimeSearchResult, returnTab: NavTab = _ui.value.currentTab) {
        val safeReturn = if (returnTab == NavTab.Details || returnTab == NavTab.NowPlaying) _ui.value.detailsReturnTab else returnTab
        val cached = _ui.value.library.catalog[anime.anilistId]
        val initial = if (cached != null) anime.mergeWith(cached) else anime
        val isCinema = initial.isCinema()
        val detailsSessionId = nextScrollSessionId()
        val cachedNextEp = if (initial.isMovieDisplay() || NextEpisodeCountdownFormatter.isFinishedStatus(initial.mediaStatus)) {
            null
        } else {
            NextEpisodeRepository.getCachedIfFresh(getApplication(), initial.anilistId)
                ?: _ui.value.nextEpisodeMap[initial.anilistId.removePrefix("al:").trim()]
        }
        val cachedFiller = if (!isCinema) {
            FillerGuideRepository.getCachedByAnilistIfFresh(
                getApplication(),
                initial.anilistId,
                initial.malId,
                initial.animeId
            )
        } else null
        _ui.update { cur ->
            val allowSameTabDetails = cur.currentTab == NavTab.Details &&
                cur.detailsAnime != null &&
                cur.detailsAnime.anilistId != initial.anilistId
            cur.copy(
                detailsAnime = initial,
                detailsReturnTab = safeReturn,
                detailsEpisodes = if (initial.isMovie()) listOf("1") else emptyList(),
                detailsSeriesEpisodes = emptyList(),
                selectedSeriesSeason = 1,
                detailsLoadingEpisodes = !initial.isMovie() || initial.tmdbId.isNullOrBlank(),
                detailsFranchise = emptyList(),
                detailsFranchiseEdges = emptyList(),
                detailsLoadingFranchise = !isCinema || initial.isMovie(),
                detailsNextEpisode = cachedNextEp,
                detailsFillerMap = cachedFiller,
                detailsScrollSessionId = detailsSessionId,
                showAutocomplete = false,
                navBackStack = pushTabOntoBackStack(cur, NavTab.Details, allowSameTabDetails = allowSameTabDetails),
                currentTab = NavTab.Details
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            if (isCinema) {
                var imdb = CinemaClient.extractImdbId(initial)
                if (imdb == null && !initial.tmdbId.isNullOrBlank()) {
                    imdb = runCatching {
                        CinemaClient.resolveImdbViaTmdb(initial.tmdbId!!, initial.inferredMediaKind())
                    }.getOrNull()
                }
                val withImdb = if (imdb != null && initial.imdbId.isNullOrBlank()) {
                    val normId = if (initial.isMovie()) "mv_$imdb" else "tv_$imdb"
                    initial.copy(
                        animeId = normId,
                        anilistId = if (initial.anilistId.startsWith("mv_tmdb_")) normId else initial.anilistId,
                        imdbId = imdb
                    )
                } else initial
                val fetched = if (imdb != null) {
                    runCatching { CinemaClient.fetchMeta(imdb, withImdb.inferredMediaKind()) }.getOrNull()
                } else null
                val enriched = fetched?.first?.let { withImdb.mergeWith(it).copy(tmdbId = it.tmdbId ?: withImdb.tmdbId) } ?: withImdb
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
                    if (cur.detailsAnime?.anilistId == initial.anilistId || cur.detailsAnime?.anilistId == enriched.anilistId) {
                        cur.copy(
                            detailsAnime = enriched,
                            detailsEpisodes = eps,
                            detailsSeriesEpisodes = seriesEps,
                            selectedSeriesSeason = defaultSeason,
                            detailsLoadingEpisodes = false,
                            detailsLoadingFranchise = enriched.isMovie()
                        )
                    } else cur
                }
                if (enriched.isMovie()) {
                    val movieGraph = runCatching { CinemaClient.fetchMovieCollectionFranchise(enriched) }
                        .getOrDefault(FranchiseGraph())
                    _ui.update { cur ->
                        if (cur.detailsAnime?.anilistId == initial.anilistId || cur.detailsAnime?.anilistId == enriched.anilistId) {
                            cur.copy(
                                detailsFranchise = movieGraph.entries,
                                detailsFranchiseEdges = movieGraph.edges,
                                detailsLoadingFranchise = false
                            )
                        } else cur
                    }
                }
                if (!enriched.isMovieDisplay()) {
                    val nextEp = runCatching { NextEpisodeRepository.fetchForSingle(getApplication(), enriched) }.getOrNull()
                    _ui.update { cur ->
                        if (cur.detailsAnime?.anilistId == initial.anilistId || cur.detailsAnime?.anilistId == enriched.anilistId) {
                            val cleanId = enriched.anilistId.removePrefix("al:").trim()
                            val nextMap = if (nextEp != null) cur.nextEpisodeMap + (cleanId to nextEp) else cur.nextEpisodeMap
                            cur.copy(detailsNextEpisode = nextEp, nextEpisodeMap = nextMap)
                        } else cur
                    }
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
            // 2. Watch Order & Franchise Graph
            launch {
                val graph = runCatching { ExternalApis.fetchFranchiseGraph(initial.anilistId) }
                    .getOrDefault(FranchiseGraph())
                _ui.update { cur ->
                    if (cur.detailsAnime?.anilistId == initial.anilistId) {
                        cur.copy(
                            detailsFranchise = graph.entries,
                            detailsFranchiseEdges = graph.edges,
                            detailsLoadingFranchise = false
                        )
                    } else cur
                }
            }
            // 3. Next Episode Countdown (AniList)
            if (!initial.isMovieDisplay()) {
                launch {
                    val nextEp = runCatching { NextEpisodeRepository.fetchForSingle(getApplication(), initial) }.getOrNull()
                    _ui.update { cur ->
                        if (cur.detailsAnime?.anilistId == initial.anilistId) {
                            val cleanId = initial.anilistId.removePrefix("al:").trim()
                            val nextMap = if (nextEp != null) cur.nextEpisodeMap + (cleanId to nextEp) else cur.nextEpisodeMap
                            cur.copy(detailsNextEpisode = nextEp, nextEpisodeMap = nextMap)
                        } else cur
                    }
                }
            }
            // 4. Anime Filler / Canon Guide (Jikan v4)
            if (!initial.isMovieDisplay()) {
                launch {
                    val curAnime = _ui.value.detailsAnime?.takeIf { it.anilistId == initial.anilistId }
                    val malId = FillerGuideRepository.resolveMalId(
                        context = getApplication(),
                        anilistId = initial.anilistId,
                        animeId = curAnime?.animeId ?: initial.animeId,
                        malIdHint = (curAnime?.malId ?: initial.malId).ifBlank { null },
                        initial.title,
                        initial.englishTitle,
                        initial.romajiTitle
                    ).orEmpty()
                    if (malId.isBlank()) return@launch
                    if (curAnime != null && curAnime.malId.isBlank()) {
                        val updated = curAnime.copy(malId = malId)
                        upsertCatalog(updated)
                        _ui.update { cur ->
                            if (cur.detailsAnime?.anilistId == initial.anilistId) cur.copy(detailsAnime = updated) else cur
                        }
                    }
                    val statusUpper = (curAnime?.mediaStatus ?: initial.mediaStatus).uppercase()
                    val isAiring = statusUpper == "RELEASING" || statusUpper == "NOT_YET_RELEASED"
                    val fillerMap = runCatching {
                        FillerGuideRepository.fetchForAnime(getApplication(), malId, isAiring, initial.anilistId)
                    }.getOrNull() ?: return@launch
                    _ui.update { cur ->
                        val nextSession = cur.activeSession?.takeIf {
                            it.anime.anilistId == initial.anilistId && it.fillerKinds.isEmpty()
                        }?.copy(fillerKinds = fillerMap.episodes)
                        cur.copy(
                            detailsFillerMap = if (cur.detailsAnime?.anilistId == initial.anilistId) fillerMap else cur.detailsFillerMap,
                            activeSession = nextSession ?: cur.activeSession
                        )
                    }
                }
            }
        }
    }

    fun toggleHideFiller(anilistId: String) {
        val cleanId = anilistId.removePrefix("al:").trim()
        if (cleanId.isBlank()) return
        val nextSet = _ui.value.hideFillerAnimeIds.toMutableSet().apply {
            if (!add(cleanId)) remove(cleanId)
        }
        store.saveHideFillerIds(nextSet)
        val hideNow = cleanId in nextSet
        _ui.update { cur ->
            val nextSess = cur.activeSession?.takeIf {
                it.anime.anilistId.removePrefix("al:").trim() == cleanId
            }?.copy(hideFiller = hideNow)
            cur.copy(
                hideFillerAnimeIds = nextSet,
                activeSession = nextSess ?: cur.activeSession
            )
        }
    }

    fun openFranchiseEntry(entry: FranchiseEntry) {
        val isMovie = entry.mediaKind == MediaKind.Movie || entry.anilistId.startsWith("mv_")
        val idNorm = if (isMovie && !entry.imdbId.isNullOrBlank()) {
            "mv_${entry.imdbId}"
        } else {
            entry.anilistId
        }
        val anime = AnimeSearchResult(
            animeId = if (isMovie) idNorm else "${entry.anilistId}::${entry.malId}",
            anilistId = idNorm,
            malId = entry.malId,
            title = entry.title,
            englishTitle = entry.englishTitle,
            romajiTitle = entry.romajiTitle,
            format = entry.format,
            coverUrl = entry.coverUrl,
            averageScore = entry.averageScore,
            episodesCount = entry.episodesCount,
            seasonYear = entry.seasonYear,
            mediaKind = entry.mediaKind,
            imdbId = entry.imdbId,
            tmdbId = entry.tmdbId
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
        val lib = _ui.value.library
        val alId = anime.anilistId
        var prevTs = 0L
        val tombs = lib.statusTombstones.toMutableMap()
        val now = nowUnix()
        val nextCatalog = lib.catalog + (alId to (lib.catalog[alId]?.mergeWith(anime) ?: anime))
        val nextLists = lib.statusLists.map { sl ->
            val prevItemTs = sl.itemUpdatedAt[alId] ?: 0L
            if (alId in sl.items) {
                prevTs = maxOf(prevTs, prevItemTs, sl.updatedAt)
            }
            val filtered = sl.items.filterNot { it == alId }
            val iua = sl.itemUpdatedAt.toMutableMap()
            iua.remove(alId)
            if (sl.id == listId) {
                tombs.remove(alId)
                iua[alId] = now
                sl.copy(items = listOf(alId) + filtered, itemUpdatedAt = iua)
            } else {
                sl.copy(items = filtered, itemUpdatedAt = iua)
            }
        }
        if (listId == null) tombs[alId] = maxOf(now, prevTs + 1L, 1L)
        val next = lib.copy(statusLists = nextLists, catalog = nextCatalog, statusTombstones = tombs)
        localMutationGen.incrementAndGet()
        synchronized(SyncBackend.diskLock) {
            store.saveLibrary(prof.id, next)
        }
        _ui.update { it.copy(library = next) }
        if (listId == null) {
            debouncedSyncJob?.cancel()
            syncNow(silent = true, force = true)
        } else {
            scheduleDebouncedSync()
        }
        refreshLatestEpisodes()
        syncContinueWatchingWidget()
    }

    fun createStatusList(name: String) {
        val prof = _ui.value.activeProfile ?: return
        val trimmed = name.trim()
        if (trimmed.isBlank()) return
        val lib = _ui.value.library
        val id = slugify(trimmed, "custom", lib.statusLists.map { it.id }.toSet())
        val next = lib.copy(statusLists = lib.statusLists + StatusList(id, trimmed, isDefault = false, updatedAt = nowUnix()))
        localMutationGen.incrementAndGet()
        synchronized(SyncBackend.diskLock) {
            store.saveLibrary(prof.id, next)
        }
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
        localMutationGen.incrementAndGet()
        synchronized(SyncBackend.diskLock) {
            store.saveLibrary(prof.id, next)
        }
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
        target.items.forEach { id ->
            val prevTs = target.itemUpdatedAt[id] ?: target.updatedAt
            tombs[id] = maxOf(now, prevTs + 1L, 1L)
        }
        val next = lib.copy(
            statusLists = lib.statusLists.filterNot { it.id == listId },
            statusTombstones = tombs,
            deletedListIds = lib.deletedListIds + (listId to maxOf(now, target.updatedAt + 1L, 1L))
        )
        localMutationGen.incrementAndGet()
        synchronized(SyncBackend.diskLock) {
            store.saveLibrary(prof.id, next)
        }
        _ui.update { it.copy(library = next) }
        debouncedSyncJob?.cancel()
        syncNow(silent = true, force = true)
        refreshLatestEpisodes()
        syncContinueWatchingWidget()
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
                val prevTs = col.itemUpdatedAt[alId] ?: col.updatedAt
                removals.getOrPut(collectionId) { mutableMapOf() }[alId] = maxOf(now, prevTs + 1L, 1L)
                col.copy(
                    items = col.items.filterNot { it == alId },
                    itemUpdatedAt = col.itemUpdatedAt - alId
                )
            } else {
                added = true
                removals[collectionId]?.remove(alId)
                col.copy(
                    items = listOf(alId) + col.items,
                    itemUpdatedAt = col.itemUpdatedAt + (alId to now)
                )
            }
        }
        val next = lib.copy(collections = nextCols, catalog = nextCatalog, collectionRemovals = removals)
        localMutationGen.incrementAndGet()
        synchronized(SyncBackend.diskLock) {
            store.saveLibrary(prof.id, next)
        }
        _ui.update { it.copy(library = next) }
        if (!added) {
            debouncedSyncJob?.cancel()
            syncNow(silent = true, force = true)
        } else {
            scheduleDebouncedSync()
        }
        refreshLatestEpisodes()
        syncContinueWatchingWidget()
    }

    fun createCollection(name: String) {
        val prof = _ui.value.activeProfile ?: return
        val trimmed = name.trim()
        if (trimmed.isBlank()) return
        val lib = _ui.value.library
        val id = slugify(trimmed, "col", lib.collections.map { it.id }.toSet())
        val next = lib.copy(collections = lib.collections + AnimeCollection(id, trimmed, updatedAt = nowUnix()))
        localMutationGen.incrementAndGet()
        synchronized(SyncBackend.diskLock) {
            store.saveLibrary(prof.id, next)
        }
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
        localMutationGen.incrementAndGet()
        synchronized(SyncBackend.diskLock) {
            store.saveLibrary(prof.id, next)
        }
        _ui.update { it.copy(library = next) }
        scheduleDebouncedSync()
    }

    fun deleteCollection(colId: String) {
        val prof = _ui.value.activeProfile ?: return
        val now = nowUnix()
        val lib = _ui.value.library
        val target = lib.collections.firstOrNull { it.id == colId }
        val maxAlive = maxOf(
            target?.updatedAt ?: 0L,
            target?.itemUpdatedAt?.values?.maxOrNull() ?: 0L
        )
        val next = lib.copy(
            collections = lib.collections.filterNot { it.id == colId },
            deletedCollectionIds = lib.deletedCollectionIds + (colId to maxOf(now, maxAlive + 1L, 1L))
        )
        localMutationGen.incrementAndGet()
        synchronized(SyncBackend.diskLock) {
            store.saveLibrary(prof.id, next)
        }
        _ui.update { it.copy(library = next) }
        debouncedSyncJob?.cancel()
        syncNow(silent = true, force = true)
        refreshLatestEpisodes()
        syncContinueWatchingWidget()
    }

    private inline fun updateLibraryPrivacy(transform: (LibraryState, Long) -> LibraryState?) {
        val prof = _ui.value.activeProfile ?: return
        val next = transform(_ui.value.library, nowUnix()) ?: return
        localMutationGen.incrementAndGet()
        synchronized(SyncBackend.diskLock) {
            store.saveLibrary(prof.id, next)
        }
        _ui.update { it.copy(library = next) }
        debouncedSyncJob?.cancel()
        syncNow(silent = true, force = true)
    }

    fun setListVisibleToFriends(listId: String, visible: Boolean) {
        updateLibraryPrivacy { lib, now ->
            var changed = false
            val nextLists = lib.statusLists.map { sl ->
                if (sl.id == listId && sl.visibleToFriends != visible) {
                    changed = true
                    sl.copy(
                        visibleToFriends = visible,
                        privacyUpdatedAt = maxOf(now, sl.privacyUpdatedAt + 1L, 1L)
                    )
                } else sl
            }
            if (changed) lib.copy(statusLists = nextLists) else null
        }
    }

    fun setCollectionVisibleToFriends(colId: String, visible: Boolean) {
        updateLibraryPrivacy { lib, now ->
            var changed = false
            val nextCols = lib.collections.map { col ->
                if (col.id == colId && col.visibleToFriends != visible) {
                    changed = true
                    col.copy(
                        visibleToFriends = visible,
                        privacyUpdatedAt = maxOf(now, col.privacyUpdatedAt + 1L, 1L)
                    )
                } else col
            }
            if (changed) lib.copy(collections = nextCols) else null
        }
    }

    fun setAllLibraryVisibleToFriends(visible: Boolean) {
        updateLibraryPrivacy { lib, now ->
            var changed = false
            val nextLists = lib.statusLists.map { sl ->
                if (sl.visibleToFriends != visible) {
                    changed = true
                    sl.copy(
                        visibleToFriends = visible,
                        privacyUpdatedAt = maxOf(now, sl.privacyUpdatedAt + 1L, 1L)
                    )
                } else sl
            }
            val nextCols = lib.collections.map { col ->
                if (col.visibleToFriends != visible) {
                    changed = true
                    col.copy(
                        visibleToFriends = visible,
                        privacyUpdatedAt = maxOf(now, col.privacyUpdatedAt + 1L, 1L)
                    )
                } else col
            }
            if (changed) lib.copy(statusLists = nextLists, collections = nextCols) else null
        }
    }

    fun setProfileLocked(locked: Boolean) {
        updateLibraryPrivacy { lib, now ->
            if (lib.profileLocked == locked) null
            else lib.copy(
                profileLocked = locked,
                profileLockedUpdatedAt = maxOf(now, lib.profileLockedUpdatedAt + 1L, 1L)
            )
        }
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

    fun playBookmark(bookmark: TimestampBookmark) {
        val lookupId = bookmark.animeId.ifBlank { bookmark.mediaId.removePrefix("al:").trim() }
        val baseAnime = _ui.value.library.catalog[lookupId]
            ?: _ui.value.library.catalog[bookmark.mediaId]
            ?: placeholderFromId(lookupId.ifBlank { bookmark.mediaId }, bookmark.title).copy(
                coverUrl = bookmark.posterUrl ?: placeholderFromId(lookupId, bookmark.title).coverUrl,
                format = when (bookmark.mediaType.lowercase()) {
                    "movie" -> "MOVIE"
                    "series", "tv_series" -> "SERIES"
                    else -> "TV"
                }
            )
        val ep = bookmark.episodeNumber.ifBlank { bookmark.episodeLabel }.ifBlank { "1" }
        playEpisode(baseAnime, ep, overrideStartMs = bookmark.timestampSec.coerceAtLeast(0L) * 1000L)
    }

    fun saveTimestampBookmark(
        anime: AnimeSearchResult,
        episode: String,
        timestampSec: Long,
        note: String,
        thumbTempId: String? = null
    ) {
        val prof = _ui.value.activeProfile ?: return
        val s = stringsFor(_ui.value.settings.language)
        viewModelScope.launch(Dispatchers.IO) {
            val cleanAl = anime.anilistId.removePrefix("al:").trim()
            val mediaId = if (cleanAl.isNotBlank()) "al:$cleanAl" else anime.animeId.ifBlank { anime.title }
            val mediaKind = anime.inferredMediaKind()
            val mediaType = when (mediaKind) {
                MediaKind.Movie -> "movie"
                MediaKind.Series -> "series"
                MediaKind.Anime -> "anime"
            }
            val epLabel = when (mediaKind) {
                MediaKind.Movie -> s.fullMovie
                MediaKind.Series -> episode
                MediaKind.Anime -> "${s.episodeShort} $episode"
            }
            val now = nowUnix().coerceAtLeast(1L)
            val id = "bm_${System.currentTimeMillis()}_${(1000..9999).random()}"
            if (!thumbTempId.isNullOrBlank()) {
                val srcThumb = store.bookmarkThumbFile(thumbTempId)
                val dstThumb = store.bookmarkThumbFile(id)
                if (srcThumb.exists() && srcThumb.length() > 0L) {
                    runCatching { srcThumb.renameTo(dstThumb) }
                }
            }
            val bm = TimestampBookmark(
                id = id,
                mediaId = mediaId,
                animeId = cleanAl,
                mediaType = mediaType,
                title = anime.title,
                episodeLabel = epLabel,
                episodeNumber = episode,
                timestampSec = timestampSec.coerceAtLeast(0L),
                posterUrl = anime.thumbnailUrl(),
                note = note.trim(),
                createdAt = now,
                updatedAt = now
            )
            synchronized(SyncBackend.diskLock) {
                val current = store.loadBookmarks(prof.id).filterNot { it.id == id }
                val updated = listOf(bm) + current
                store.saveBookmarks(prof.id, updated)
            }
            localMutationGen.incrementAndGet()
            val loaded = store.loadBookmarks(prof.id)
            _ui.update { it.copy(bookmarks = loaded, bookmarkThumbVersion = it.bookmarkThumbVersion + 1L) }
            scheduleDebouncedSync()
            showInfo(s.momentSaved)
        }
    }

    fun updateTimestampBookmarkNote(bookmarkId: String, newNote: String) {
        val prof = _ui.value.activeProfile ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val now = nowUnix().coerceAtLeast(1L)
            synchronized(SyncBackend.diskLock) {
                val updated = store.loadBookmarks(prof.id).map { bm ->
                    if (bm.id == bookmarkId) {
                        bm.copy(note = newNote.trim(), updatedAt = maxOf(now, bm.updatedAt + 1L))
                    } else bm
                }
                store.saveBookmarks(prof.id, updated)
            }
            localMutationGen.incrementAndGet()
            val loaded = store.loadBookmarks(prof.id)
            _ui.update { it.copy(bookmarks = loaded) }
            scheduleDebouncedSync()
        }
    }

    fun deleteTimestampBookmark(bookmarkId: String) {
        val prof = _ui.value.activeProfile ?: return
        val s = stringsFor(_ui.value.settings.language)
        viewModelScope.launch(Dispatchers.IO) {
            val now = nowUnix().coerceAtLeast(1L)
            synchronized(SyncBackend.diskLock) {
                val existing = store.loadBookmarks(prof.id)
                val target = existing.firstOrNull { it.id == bookmarkId }
                val delTs = maxOf(now, (target?.updatedAt ?: 0L) + 1L)
                store.saveBookmarks(prof.id, existing.filterNot { it.id == bookmarkId })
                val tombs = store.loadBookmarkTombstones(prof.id).toMutableMap()
                tombs[bookmarkId] = maxOf(tombs[bookmarkId] ?: 0L, delTs)
                store.saveBookmarkTombstones(prof.id, tombs)
                val snap = store.loadSyncSnapshot(prof.id)
                val snapTombs = snap.bookmarkTombstones.toMutableMap()
                snapTombs[bookmarkId] = maxOf(snapTombs[bookmarkId] ?: 0L, delTs)
                store.saveSyncSnapshot(prof.id, snap.copy(bookmarkTombstones = snapTombs))
            }
            runCatching { store.bookmarkThumbFile(bookmarkId).delete() }
            localMutationGen.incrementAndGet()
            val loaded = store.loadBookmarks(prof.id)
            _ui.update { it.copy(bookmarks = loaded, bookmarkThumbVersion = it.bookmarkThumbVersion + 1L) }
            scheduleDebouncedSync()
            showInfo(s.momentDeleted)
        }
    }

    private fun isNetworkAvailable(): Boolean = runCatching {
        val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return@runCatching false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)

    /** Episodes of this title whose local file still exists. */
    private fun downloadedEpisodesFor(anilistId: String, title: String): Set<String> =
        downloadManager.savedDownloads.value
            .filter { saved ->
                File(saved.videoPath).exists() && (
                    (anilistId.isNotBlank() && saved.anilistId == anilistId) ||
                        saved.title.equals(title, ignoreCase = true)
                    )
            }
            .map { it.episode }
            .toSet()

    private fun sortedEpisodeTokens(tokens: Collection<String>): List<String> =
        tokens.distinct().sortedWith(compareBy({ it.toDoubleOrNull() ?: Double.MAX_VALUE }, { it }))

    private fun markSessionOfflineFallbackBlocked() {
        _ui.update { cur ->
            val s = cur.activeSession ?: return@update cur
            cur.copy(activeSession = s.copy(pauseNonce = s.pauseNonce + 1), busyMessage = null)
        }
        val msg = if (_ui.value.settings.language == AppLanguage.Arabic) {
            "الحلقة التالية غير منزّلة، يرجى الاتصال بالإنترنت لتشغيلها أونلاين"
        } else {
            "Next episode is not downloaded. Please connect to the internet to stream online."
        }
        showError(msg)
    }

    fun playOfflineDownload(saved: SavedDownload, overrideStartMs: Long? = null) {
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
            downloadManager.markDownloadOpened(resolvedSaved.videoPath)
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
                deletedCwSessionGuard.remove(anime.anilistId.removePrefix("al:").trim())
                localMutationGen.incrementAndGet()
                store.updateHistory(prof.id, anime.anilistId, resolvedSaved.episode, anime.title)
                _ui.update { it.copy(history = store.loadHistory(prof.id), cwHidden = store.loadCwHidden(prof.id)) }
                syncContinueWatchingWidget()
                scheduleDebouncedSync()
            }
            val downloadedSet = downloadedEpisodesFor(anime.anilistId, anime.title) + resolvedSaved.episode
            val contextEpisodes = if (anime.isMovie()) {
                listOf(resolvedSaved.episode)
            } else {
                val prevSessionEps = _ui.value.activeSession
                    ?.takeIf { it.anime.anilistId == anime.anilistId }?.allEpisodes.orEmpty()
                val detailsEps = _ui.value.detailsEpisodes
                    .takeIf { _ui.value.detailsAnime?.anilistId == anime.anilistId && it.isNotEmpty() }
                    .orEmpty()
                val base = prevSessionEps.ifEmpty { detailsEps }
                if (base.isNotEmpty()) base + downloadedSet.filter { it !in base } else sortedEpisodeTokens(downloadedSet)
            }
            val cleanAl = anime.anilistId.removePrefix("al:").trim()
            val cachedFiller = _ui.value.detailsFillerMap?.takeIf {
                _ui.value.detailsAnime?.anilistId == anime.anilistId
            } ?: if (!anime.isCinema()) {
                FillerGuideRepository.getCachedByAnilistIfFresh(
                    getApplication(),
                    anime.anilistId,
                    anime.malId,
                    anime.animeId
                )
            } else null
            val hideFiller = cleanAl in _ui.value.hideFillerAnimeIds
            val session = PlaybackSession(
                anime = anime,
                episode = resolvedSaved.episode,
                allEpisodes = contextEpisodes,
                downloadedEpisodes = downloadedSet,
                fillerKinds = cachedFiller?.episodes.orEmpty(),
                hideFiller = hideFiller,
                mode = _ui.value.settings.mode,
                candidates = listOf(cand),
                selectedIndex = 0,
                resolvedSubtitle = effectiveSub,
                subtitleCues = cues,
                skipSegments = skipSegs,
                isOffline = true,
                initialSeekMs = overrideStartMs?.coerceAtLeast(0L) ?: ((resume?.posSecs ?: 0.0) * 1000.0).toLong(),
                subDelayMs = store.loadSavedSubDelayMs(anime.anilistId)
                    ?: if (_ui.value.settings.autoSubSync) 0L else (_ui.value.settings.defaultSubDelaySecs * 1000.0).toLong()
            )
            _ui.update { it.copy(activeSession = session, miniPlayerActive = false, isPlayerFullscreen = true, navBackStack = pushTabOntoBackStack(it, NavTab.NowPlaying), currentTab = NavTab.NowPlaying) }

            if (!anime.isCinema() && cachedFiller == null && isNetworkAvailable()) {
                launch {
                    val malId = FillerGuideRepository.resolveMalId(
                        context = getApplication(),
                        anilistId = anime.anilistId,
                        animeId = anime.animeId,
                        malIdHint = anime.malId.ifBlank { null },
                        anime.title,
                        anime.englishTitle,
                        anime.romajiTitle
                    ).orEmpty()
                    if (malId.isBlank()) return@launch
                    val isAiring = anime.mediaStatus.uppercase() in setOf("RELEASING", "NOT_YET_RELEASED")
                    val fetched = runCatching {
                        FillerGuideRepository.fetchForAnime(getApplication(), malId, isAiring, anime.anilistId)
                    }.getOrNull() ?: return@launch
                    _ui.update { cur ->
                        val s = cur.activeSession ?: return@update cur
                        if (s.anime.anilistId != anime.anilistId) return@update cur
                        cur.copy(
                            activeSession = s.copy(fillerKinds = fetched.episodes),
                            detailsFillerMap = if (cur.detailsAnime?.anilistId == anime.anilistId) fetched else cur.detailsFillerMap
                        )
                    }
                }
            }

            // Enrich with the full online episode list (when reachable) so Prev/Next/episode list span every episode.
            if (!anime.isMovie() && isNetworkAvailable()) {
                launch {
                    val fullEps = runCatching { fetchFullEpisodeTokens(anime) }.getOrDefault(emptyList())
                    if (fullEps.isEmpty()) return@launch
                    _ui.update { cur ->
                        val s = cur.activeSession ?: return@update cur
                        if (s.anime.anilistId != anime.anilistId) return@update cur
                        cur.copy(activeSession = s.copy(
                            allEpisodes = fullEps + s.downloadedEpisodes.filter { it !in fullEps }
                        ))
                    }
                }
            }
        }
    }

    private suspend fun fetchFullEpisodeTokens(anime: AnimeSearchResult): List<String> {
        if (anime.isSeries()) {
            val imdb = CinemaClient.extractImdbId(anime) ?: return emptyList()
            return CinemaClient.fetchMeta(imdb, MediaKind.Series)?.second.orEmpty().map { it.token }
        }
        if (anime.isCinema()) return emptyList()
        var miruroId = anime.miruroId
        if (miruroId.isBlank()) {
            val found = MiruroClient.search(_ui.value.settings.miruroBase, anime.title, false)
            miruroId = (found.firstOrNull { it.anilistId == anime.anilistId } ?: return emptyList()).miruroId
        }
        if (miruroId.isBlank()) return emptyList()
        return MiruroClient.fetchEpisodes(_ui.value.settings.miruroBase, miruroId)
    }

    fun playEpisode(
        anime: AnimeSearchResult,
        epNo: String,
        knownEpisodes: List<String> = emptyList(),
        overrideStartMs: Long? = null,
        preferWebViewFallback: Boolean = false
    ) {
        // Check offline saved copy first!
        val saved = downloadManager.findSavedEpisode(anime.anilistId, anime.title, epNo)
        if (saved != null) {
            playOfflineDownload(saved, overrideStartMs = overrideStartMs)
            return
        }

        if (!isNetworkAvailable()) {
            markSessionOfflineFallbackBlocked()
            return
        }

        subtitleBgJob?.cancel()
        val settings = _ui.value.settings
        val prof = _ui.value.activeProfile
        val str = stringsFor(settings.language)
        lastFailedPlayback = null

        viewModelScope.launch(Dispatchers.IO) {
            _ui.update {
                it.copy(
                    canRetryPlayback = false,
                    errorToast = null,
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
                var candidates: List<StreamCandidate>
                val skipStr: String

                if (resolved.isCinema()) {
                    var fetchedSeriesEps: List<String> = emptyList()
                    if (resolved.tmdbId.isNullOrBlank() || CinemaClient.extractImdbId(resolved).isNullOrBlank()) {
                        val imdb = CinemaClient.extractImdbId(resolved)
                        val meta = if (imdb != null) runCatching { CinemaClient.fetchMeta(imdb, resolved.inferredMediaKind()) }.getOrNull() else null
                        if (meta != null) {
                            resolved = resolved.mergeWith(meta.first)
                            fetchedSeriesEps = meta.second.map { it.token }
                        }
                        if (resolved.tmdbId.isNullOrBlank() || CinemaClient.extractImdbId(resolved).isNullOrBlank()) {
                            val extIds = runCatching { CinemaClient.resolveCinemaIds(resolved) }.getOrNull()
                            if (extIds != null) {
                                resolved = resolved.copy(
                                    imdbId = resolved.imdbId ?: extIds.imdbId,
                                    tmdbId = resolved.tmdbId ?: extIds.tmdbId
                                )
                            }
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
                    var fetchedCandidates = CinemaClient.fetchStreams(resolved, epNo)
                    if (fetchedCandidates.isEmpty() || preferWebViewFallback) {
                        _ui.update { it.copy(busyMessage = str.tryingAltSource) }
                        val sniffed = runCatching {
                            WebViewStreamSniffer.sniffCinemaStreams(getApplication(), resolved, epNo)
                        }.getOrDefault(emptyList())
                        fetchedCandidates = if (preferWebViewFallback && sniffed.isNotEmpty()) {
                            (sniffed + fetchedCandidates).distinctBy { it.videoUrl }
                        } else if (fetchedCandidates.isEmpty()) {
                            sniffed
                        } else {
                            fetchedCandidates
                        }
                    }
                    candidates = fetchedCandidates
                    skipStr = ""
                    if (candidates.isEmpty()) throw IllegalStateException(
                        if (resolved.isMovieDisplay()) str.movieNoWorkingSources else str.episodeNoWorkingSources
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
                    if (candidates.isEmpty()) throw IllegalStateException(str.episodeNoWorkingSources)
                }

                val mutableCandidates = candidates.toMutableList()
                val initialIdx = MiruroClient.selectQualityIndex(mutableCandidates, settings.quality)
                val chosenIdx = if (resolved.isCinema() && mutableCandidates.isNotEmpty()) {
                    val order = CinemaClient.prioritizeFailoverOrder(mutableCandidates, initialIdx)
                    var workingIdx: Int? = null
                    for ((step, idx) in order.take(6).withIndex()) {
                        if (step > 0) {
                            _ui.update { it.copy(busyMessage = str.tryingAltSource) }
                        }
                        val cand = mutableCandidates[idx]
                        when (CinemaClient.probeStreamCandidateDetailed(cand, timeoutSec = 6)) {
                            StreamProbeResult.ValidHls -> {
                                mutableCandidates[idx] = cand.copy(isHls = true)
                                CinemaClient.recordHostSuccess(cand.videoUrl)
                                workingIdx = idx
                                break
                            }
                            StreamProbeResult.ValidProgressive -> {
                                mutableCandidates[idx] = cand.copy(isHls = false)
                                CinemaClient.recordHostSuccess(cand.videoUrl)
                                workingIdx = idx
                                break
                            }
                            StreamProbeResult.Failed -> {
                                // Leave candidate available so ExoPlayer can still attempt playback
                            }
                        }
                    }
                    workingIdx ?: initialIdx
                } else {
                    initialIdx
                }
                candidates = mutableCandidates
                val chosen = candidates[chosenIdx]

                // Update watch history immediately
                if (prof != null && resolved.anilistId.isNotBlank()) {
                    deletedCwSessionGuard.remove(resolved.anilistId.removePrefix("al:").trim())
                    localMutationGen.incrementAndGet()
                    store.updateHistory(prof.id, resolved.anilistId, epNo, resolved.title)
                    _ui.update { it.copy(history = store.loadHistory(prof.id), cwHidden = store.loadCwHidden(prof.id)) }
                    syncContinueWatchingWidget()
                    scheduleDebouncedSync()
                }

                val resume = prof?.let { store.loadResumeFor(it.id, resolved.anilistId, epNo) }
                val mediaKind = resolved.inferredMediaKind()
                val imdbId = CinemaClient.extractImdbId(resolved)
                val (fastSub, needsBg) = SubtitleEngine.resolveFast(store, resolved.title, epNo, settings.mode, chosen, candidates, settings, mediaKind)
                val initialCues = SubtitleEngine.loadCuesForResolved(fastSub, chosen.referer, chosen.origin)
                val initialSkips = MiruroClient.parseSkipSegments(skipStr)

                val cleanAl = resolved.anilistId.removePrefix("al:").trim()
                val cachedFiller = _ui.value.detailsFillerMap?.takeIf {
                    _ui.value.detailsAnime?.anilistId == resolved.anilistId
                } ?: if (!resolved.isCinema()) {
                    FillerGuideRepository.getCachedByAnilistIfFresh(
                        getApplication(),
                        resolved.anilistId,
                        resolved.malId,
                        resolved.animeId
                    )
                } else null
                val hideFiller = cleanAl in _ui.value.hideFillerAnimeIds
                val session = PlaybackSession(
                    anime = resolved,
                    episode = epNo,
                    allEpisodes = allEps,
                    downloadedEpisodes = downloadedEpisodesFor(resolved.anilistId, resolved.title),
                    fillerKinds = cachedFiller?.episodes.orEmpty(),
                    hideFiller = hideFiller,
                    mode = settings.mode,
                    candidates = candidates,
                    selectedIndex = chosenIdx,
                    resolvedSubtitle = fastSub,
                    subtitleCues = initialCues,
                    subtitleLoading = needsBg,
                    skipSegments = initialSkips,
                    isOffline = false,
                    initialSeekMs = overrideStartMs?.coerceAtLeast(0L) ?: ((resume?.posSecs ?: 0.0) * 1000.0).toLong(),
                    subDelayMs = store.loadSavedSubDelayMs(resolved.anilistId)
                        ?: if (settings.autoSubSync) 0L else (settings.defaultSubDelaySecs * 1000.0).toLong()
                )
                _ui.update { it.copy(activeSession = session, miniPlayerActive = false, isPlayerFullscreen = true, navBackStack = pushTabOntoBackStack(it, NavTab.NowPlaying), currentTab = NavTab.NowPlaying, busyMessage = null) }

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
                if (!resolved.isCinema() && cachedFiller == null) {
                    launch {
                        val malId = FillerGuideRepository.resolveMalId(
                            context = getApplication(),
                            anilistId = resolved.anilistId,
                            animeId = resolved.animeId,
                            malIdHint = resolved.malId.ifBlank { null },
                            resolved.title,
                            resolved.englishTitle,
                            resolved.romajiTitle
                        ).orEmpty()
                        if (malId.isBlank()) return@launch
                        val isAiring = resolved.mediaStatus.uppercase() in setOf("RELEASING", "NOT_YET_RELEASED")
                        val fetched = runCatching {
                            FillerGuideRepository.fetchForAnime(getApplication(), malId, isAiring, resolved.anilistId)
                        }.getOrNull() ?: return@launch
                        _ui.update { cur ->
                            val s = cur.activeSession ?: return@update cur
                            if (s.anime.anilistId != resolved.anilistId) return@update cur
                            cur.copy(activeSession = s.copy(fillerKinds = fetched.episodes))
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
                            SubtitleEngine.buildTitleAliases(resolved),
                            resolved.tmdbId?.takeIf { it.isNotBlank() }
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
                lastFailedPlayback = FailedPlaybackTarget(anime, epNo, knownEpisodes, overrideStartMs)
                _ui.update { it.copy(busyMessage = null) }
                val fallbackMsg = if (anime.isMovieDisplay()) str.movieNoWorkingSources else str.episodeNoWorkingSources
                showError(e.message?.takeIf { it.isNotBlank() } ?: fallbackMsg, allowRetry = true)
            }
        }
    }

    fun retryLastPlayback() {
        val target = lastFailedPlayback ?: return
        dismissToast()
        playEpisode(
            anime = target.anime,
            epNo = target.epNo,
            knownEpisodes = target.knownEpisodes,
            overrideStartMs = target.overrideStartMs
        )
    }

    fun retryActiveSessionPlayback() {
        val s = _ui.value.activeSession ?: return
        val resumeMs = _ui.value.activeSession?.initialSeekMs?.takeIf { it > 0L }
        playEpisode(
            anime = s.anime,
            epNo = s.episode,
            knownEpisodes = s.allEpisodes,
            overrideStartMs = resumeMs,
            preferWebViewFallback = s.anime.isCinema()
        )
    }

    fun selectStreamCandidate(index: Int) {
        val s = _ui.value.activeSession ?: return
        if (index !in s.candidates.indices) return
        val cand = s.candidates[index]
        _ui.update { it.copy(activeSession = s.copy(selectedIndex = index, subtitleLoading = true, subOptions = emptyList())) }
        val room = _ui.value.watchPartyRoom
        val isHost = room != null && room.hostUid == _ui.value.watchPartyMyUid
        if (room != null && isHost) {
            val updatedMedia = buildWatchPartyMedia(s.copy(selectedIndex = index))
            lastSyncedRemoteMediaKey = watchPartyMediaKey(updatedMedia)
            val curPosSec = if (s.initialSeekMs > 0L) {
                s.initialSeekMs / 1000.0
            } else {
                room.state.liveTargetPositionSec(WatchPartyClient.nowServerMs())
            }
            _ui.update { cur ->
                val curRoom = cur.watchPartyRoom ?: return@update cur
                if (curRoom.roomId != room.roomId) return@update cur
                cur.copy(
                    watchPartyRoom = curRoom.copy(
                        media = updatedMedia,
                        state = WatchPartyPlaybackState(
                            isPlaying = curRoom.state.isPlaying,
                            positionSec = curPosSec,
                            updatedAtMs = WatchPartyClient.nowServerMs()
                        )
                    )
                )
            }
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    WatchPartyClient.writeMediaAndResetState(
                        store = store,
                        roomId = room.roomId,
                        media = updatedMedia,
                        isPlaying = room.state.isPlaying,
                        positionSec = curPosSec
                    )
                } catch (e: Exception) {
                    showWatchPartyToast("Watch Party sync error: ${e.message ?: "source update failed"}")
                }
            }
        }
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
                SubtitleEngine.buildTitleAliases(s.anime),
                s.anime.tmdbId?.takeIf { it.isNotBlank() }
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
                    SubtitleEngine.buildTitleAliases(s.anime),
                    s.anime.tmdbId?.takeIf { it.isNotBlank() }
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
                SubtitleEngine.buildTitleAliases(s.anime),
                s.anime.tmdbId?.takeIf { it.isNotBlank() }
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

    fun selectSessionEpisode(target: String) {
        val s = _ui.value.activeSession ?: return
        val room = _ui.value.watchPartyRoom
        if (room != null) {
            val idx = s.allEpisodes.indexOf(s.episode)
            val tIdx = s.allEpisodes.indexOf(target)
            if (idx >= 0 && tIdx >= 0 && tIdx != idx) switchSessionEpisode(tIdx - idx)
            return
        }
        playEpisode(s.anime, target, s.allEpisodes)
    }

    fun switchSessionEpisode(delta: Int) {
        val s = _ui.value.activeSession ?: return
        val room = _ui.value.watchPartyRoom
        val isHost = room != null && room.hostUid == _ui.value.watchPartyMyUid
        if (room != null && !isHost) {
            val strings = stringsFor(_ui.value.settings.language)
            showWatchPartyToast(strings.watchPartyHostControlsOnly)
            return
        }
        val idx = s.allEpisodes.indexOf(s.episode)
        if (idx < 0) return
        val hasFiller = s.hideFiller && s.fillerKinds.values.any {
            it == EpisodeFillerKind.Filler || it == EpisodeFillerKind.Recap
        }
        var candidateIdx = idx + delta
        if (hasFiller && delta != 0) {
            val step = if (delta > 0) 1 else -1
            while (candidateIdx in s.allEpisodes.indices) {
                val epNum = AnimeFillerMap.parseEpInt(s.allEpisodes[candidateIdx])
                val kind = epNum?.let { s.fillerKinds[it] }
                if (kind == EpisodeFillerKind.Filler || kind == EpisodeFillerKind.Recap) {
                    candidateIdx += step
                } else {
                    break
                }
            }
        }
        val target = s.allEpisodes.getOrNull(candidateIdx) ?: return
        if (room != null) {
            val nextMedia = WatchPartyMedia(
                mediaId = s.anime.anilistId.ifBlank { s.anime.animeId },
                mediaType = WatchPartyClient.mediaTypeFor(s.anime.inferredMediaKind()),
                title = s.anime.title,
                episodeLabel = target,
                episodeNumber = WatchPartyClient.parseEpisodeNumber(target) ?: 1,
                sourceId = s.activeCandidate?.let {
                    WatchPartyClient.encodeSourceId(s.mode, it.server, it.quality)
                }.orEmpty(),
                posterUrl = s.anime.thumbnailUrl().orEmpty()
            )
            lastSyncedRemoteMediaKey = watchPartyMediaKey(nextMedia)
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    WatchPartyClient.writeMediaAndResetState(
                        store = store,
                        roomId = room.roomId,
                        media = nextMedia,
                        isPlaying = true,
                        positionSec = 0.0
                    )
                } catch (e: Exception) {
                    showWatchPartyToast("Watch Party sync error: ${e.message ?: "episode update failed"}")
                }
            }
            playWatchPartyMedia(nextMedia, startPlaying = true, startPosSec = 0.0, knownEpisodes = s.allEpisodes)
        } else {
            playEpisode(s.anime, target, s.allEpisodes)
        }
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
        leaveWatchParty(silent = true)
        _ui.update { it.copy(activeSession = null, miniPlayerActive = false, isPlayerFullscreen = false) }
        syncContinueWatchingWidget()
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
        val cleanAl = s.anime.anilistId.removePrefix("al:").trim()
        if (deletedCwSessionGuard.containsKey(cleanAl)) return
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
                if (deletedCwSessionGuard.containsKey(cleanAl)) return@withContext
                localMutationGen.incrementAndGet()
                if (isCompleted) {
                    store.deleteResumeFor(prof.id, s.anime.anilistId, s.episode)
                    val scopeEps = if (s.allEpisodes.isNotEmpty()) s.allEpisodes else _ui.value.detailsEpisodes
                    store.markEpisodeWatchedWithCascade(
                        profileId = prof.id,
                        mediaId = s.anime.anilistId,
                        epNo = s.episode,
                        seasonEpisodes = scopeEps
                    )
                    // Auto-hide if it was the final episode
                    val isFinal = s.allEpisodes.lastOrNull() == s.episode
                    if (isFinal) {
                        val entry = store.loadHistory(prof.id).firstOrNull { it.anilistId == s.anime.anilistId }
                        if (entry != null) store.hideFromContinueWatching(prof.id, entry)
                    }
                } else if (safeDurSecs > 0.0) {
                    store.saveResumePosition(prof.id, s.anime.anilistId, s.episode, safePosSecs, safeDurSecs)
                }
                if (ended || (safeDurSecs > 0.0 && safePosSecs > 0.0)) {
                    val frac = if (ended) 1.0f else (safePosSecs / safeDurSecs).toFloat().coerceIn(0f, 1f)
                    downloadManager.updateDownloadProgress(
                        anilistId = s.anime.anilistId,
                        title = s.anime.title,
                        epNo = s.episode,
                        progressFraction = frac
                    )
                }
                _ui.update {
                    it.copy(
                        history = store.loadHistory(prof.id),
                        cwHidden = store.loadCwHidden(prof.id),
                        watchedEpisodes = store.loadWatchedEpisodes(prof.id),
                        episodeResumes = store.loadAllResumesByAnime(prof.id)
                    )
                }
                syncContinueWatchingWidget()
                when (reason) {
                    PlaybackSyncReason.LOCAL_ONLY -> if (isCompleted) scheduleDebouncedSync()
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

    fun toggleDownloadPinned(item: SavedDownload) {
        viewModelScope.launch(Dispatchers.IO) {
            downloadManager.toggleDownloadPinned(item)
        }
    }

    fun setEpisodesWatched(anime: AnimeSearchResult, episodes: List<String>, watched: Boolean) {
        val prof = _ui.value.activeProfile ?: return
        if (episodes.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val changed = store.setEpisodesWatchedManual(
                profileId = prof.id,
                mediaId = anime.anilistId,
                episodes = episodes,
                watched = watched
            )
            if (changed) {
                localMutationGen.incrementAndGet()
                _ui.update {
                    it.copy(
                        watchedEpisodes = store.loadWatchedEpisodes(prof.id),
                        episodeResumes = store.loadAllResumesByAnime(prof.id),
                        history = store.loadHistory(prof.id)
                    )
                }
                scheduleDebouncedSync()
            }
        }
    }

    fun markAllPreviousWatched(anime: AnimeSearchResult, targetEp: String, seasonEpisodes: List<String>) {
        val prof = _ui.value.activeProfile ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val changed = store.markAllPreviousWatched(
                profileId = prof.id,
                mediaId = anime.anilistId,
                targetEp = targetEp,
                seasonEpisodes = seasonEpisodes
            )
            if (changed) {
                localMutationGen.incrementAndGet()
                _ui.update {
                    it.copy(
                        watchedEpisodes = store.loadWatchedEpisodes(prof.id),
                        episodeResumes = store.loadAllResumesByAnime(prof.id),
                        history = store.loadHistory(prof.id)
                    )
                }
                scheduleDebouncedSync()
            }
        }
    }

    fun cleanCompletedDownloadsNow() {
        val active = _ui.value.activeSession?.let { it.anime.anilistId to it.episode }
        viewModelScope.launch(Dispatchers.IO) {
            val count = downloadManager.cleanCompletedDownloadsNow(activePlayingKey = active)
            val s = stringsFor(_ui.value.settings.language)
            if (count > 0) {
                showInfo(s.autoCleanRemovedToast.replace("%d", count.toString()))
            } else {
                showInfo(s.autoCleanNothingToClean)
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
        val knownEps = _ui.value.detailsEpisodes.takeIf {
            _ui.value.detailsAnime?.anilistId == m.anime.anilistId && it.isNotEmpty()
        } ?: _ui.value.activeSession?.takeIf {
            it.anime.anilistId == m.anime.anilistId
        }?.allEpisodes.orEmpty()
        if (m.episodes.size == 1) {
            val cand = m.candidates.getOrNull(m.selectedCandidateIndex)
            val est = m.estimatedSizes[m.selectedCandidateIndex] ?: 0L
            downloadManager.enqueue(
                m.anime,
                m.episodes.first(),
                cand?.quality ?: m.selectedQualityPref,
                settings,
                cand,
                est,
                knownEpisodes = knownEps
            )
        } else {
            val matchedIdx = MiruroClient.selectQualityIndex(m.candidates, m.selectedQualityPref)
            val firstEpEst = m.estimatedSizes[matchedIdx] ?: 0L
            downloadManager.recordManualBatchForRolling(
                anime = m.anime,
                episodes = m.episodes,
                qualityPref = m.selectedQualityPref,
                knownEpisodes = knownEps
            )
            m.episodes.forEachIndexed { idx, ep ->
                downloadManager.enqueue(
                    m.anime,
                    ep,
                    m.selectedQualityPref,
                    settings,
                    null,
                    if (idx == 0) firstEpEst else 0L,
                    knownEpisodes = knownEps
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
            var finalAccounts = current
            if (url.isNotBlank()) {
                try {
                    val returned = SyncBackend.pushAdminAccounts(url, oldAdminPinHash, current, active.id)
                    if (returned.isNotEmpty()) {
                        val localMap = current.associateBy { normalizeUsername(it.id) }
                        finalAccounts = returned.map { pub ->
                            val prev = localMap[normalizeUsername(pub.id)]
                            AccountProfile(
                                id = pub.id,
                                name = pub.name,
                                isAdmin = pub.isAdmin,
                                pinHash = prev?.pinHash?.takeIf { it.isNotBlank() } ?: "",
                                usingDefaultPin = pub.usingDefaultPin,
                                avatar = pub.avatar,
                                updatedAt = pub.updatedAt
                            )
                        }
                        store.saveAccounts(finalAccounts)
                    }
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
                    localAccounts = finalAccounts,
                    profiles = finalAccounts.map { PublicProfile.fromAccount(it) },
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
            persistAndPushAdminAccounts(current, "User deleted", deleteIds = listOf(userId))
        }
    }

    fun adminPushUsersToServer() {
        val active = _ui.value.activeProfile ?: return
        if (!active.isAdmin) return
        viewModelScope.launch(Dispatchers.IO) {
            persistAndPushAdminAccounts(store.loadAccounts(), "Users pushed to cloud server")
        }
    }

    private fun persistAndPushAdminAccounts(
        accounts: List<AccountProfile>,
        successMsg: String,
        deleteIds: List<String> = emptyList()
    ) {
        store.saveAccounts(accounts)
        val url = _ui.value.syncServerUrl
        val activeIdForAuth = _ui.value.activeProfile?.id ?: ADMIN_USER_ID
        var finalAccounts = accounts
        if (url.isNotBlank()) {
            try {
                val returned = SyncBackend.pushAdminAccounts(
                    url,
                    _ui.value.activePinHash,
                    accounts,
                    activeIdForAuth,
                    deleteIds
                )
                if (returned.isNotEmpty()) {
                    val localMap = accounts.associateBy { normalizeUsername(it.id) }
                    finalAccounts = returned.map { pub ->
                        val prev = localMap[normalizeUsername(pub.id)]
                        AccountProfile(
                            id = pub.id,
                            name = pub.name,
                            isAdmin = pub.isAdmin,
                            pinHash = prev?.pinHash?.takeIf { it.isNotBlank() } ?: "",
                            usingDefaultPin = pub.usingDefaultPin,
                            avatar = pub.avatar,
                            updatedAt = pub.updatedAt
                        )
                    }
                    store.saveAccounts(finalAccounts)
                }
            } catch (e: Exception) {
                showError("Saved locally, cloud push failed: ${e.message}")
                _ui.update { it.copy(localAccounts = accounts, profiles = accounts.map { a -> PublicProfile.fromAccount(a) }) }
                return
            }
        }
        val activeId = _ui.value.activeProfile?.id
        _ui.update { cur ->
            val pubs = finalAccounts.map { PublicProfile.fromAccount(it) }
            cur.copy(
                localAccounts = finalAccounts,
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
                val rawInbox = SyncBackend.fetchSocialInbox(url, prof.id, pinHash)
                val now = nowUnix()
                val activeInvites = rawInbox.watchInvites.filter { it.expiresAt == 0L || it.expiresAt > now }
                val inbox = rawInbox.copy(
                    watchInvites = activeInvites,
                    pendingWatchInvitesCount = activeInvites.size
                )
                val activeRoomId = _ui.value.watchPartyRoom?.roomId
                val newInviteForBanner = activeInvites.firstOrNull { inv ->
                    inv.id !in seenWatchInviteIds && inv.roomId != activeRoomId
                }
                activeInvites.forEach { seenWatchInviteIds.add(it.id) }

                val eval = synchronized(SocialNotificationTracker.LOCK) {
                    val prev = store.loadNotifiedSocial(prof.id)
                    val e = SocialNotificationTracker.evaluate(
                        previous = prev,
                        inbox = inbox,
                        activeRoomId = activeRoomId,
                        nowUnix = now
                    )
                    store.saveNotifiedSocial(prof.id, e.nextState)
                    e
                }
                val curSettings = _ui.value.settings
                var promotedBanner: SocialBannerAlert? = null
                if (curSettings.notifySocial && eval.hasAnyNotifications) {
                    AppNotificationHelper.notifySocialEvents(
                        getApplication(),
                        eval,
                        curSettings.language
                    )
                    synchronized(socialBannerLock) {
                        eval.newFriendRequests.forEach { req ->
                            val duplicate = socialBannerQueue.any {
                                it is SocialBannerAlert.FriendRequest && it.request.friendshipId == req.friendshipId
                            }
                            if (!duplicate) socialBannerQueue.addLast(SocialBannerAlert.FriendRequest(req))
                        }
                        eval.acceptedFriends.forEach { friend ->
                            val duplicate = socialBannerQueue.any {
                                it is SocialBannerAlert.FriendAccepted && it.friend.id.equals(friend.id, ignoreCase = true)
                            }
                            if (!duplicate) socialBannerQueue.addLast(SocialBannerAlert.FriendAccepted(friend))
                        }
                        eval.newRecommendations.forEach { rec ->
                            val duplicate = socialBannerQueue.any {
                                it is SocialBannerAlert.Recommendation && it.recommendation.id == rec.id
                            }
                            if (!duplicate) socialBannerQueue.addLast(SocialBannerAlert.Recommendation(rec))
                        }
                        if (_ui.value.socialNotificationBanner == null && socialBannerQueue.isNotEmpty()) {
                            promotedBanner = socialBannerQueue.removeFirst()
                        }
                    }
                }

                _ui.update { cur ->
                    val existingBannerStillValid = cur.watchPartyBannerInvite?.let { b ->
                        activeInvites.any { it.id == b.id && it.roomId != activeRoomId }
                    } == true
                    cur.copy(
                        socialLoading = false,
                        socialLoadedOnce = true,
                        recommendations = inbox.recommendations,
                        watchInvites = activeInvites,
                        friends = inbox.friends,
                        incomingFriendRequests = inbox.incomingRequests,
                        outgoingFriendRequests = inbox.outgoingRequests,
                        unreadRecommendationsCount = inbox.unreadRecommendationsCount,
                        pendingFriendRequestsCount = inbox.pendingFriendRequestsCount,
                        pendingWatchInvitesCount = activeInvites.size,
                        watchPartyBannerInvite = newInviteForBanner ?: if (existingBannerStillValid) cur.watchPartyBannerInvite else null,
                        socialNotificationBanner = cur.socialNotificationBanner ?: promotedBanner
                    )
                }
            } catch (e: Exception) {
                _ui.update { it.copy(socialLoading = false) }
                if (!silent) showError(e.message ?: "Failed loading friends & inbox")
            }
        }
    }

    private fun popNextSocialBannerLocked(): SocialBannerAlert? = synchronized(socialBannerLock) {
        if (socialBannerQueue.isEmpty()) null else socialBannerQueue.removeFirst()
    }

    fun dismissSocialNotificationBanner() {
        val next = popNextSocialBannerLocked()
        _ui.update { it.copy(socialNotificationBanner = next) }
    }

    fun acceptFriendRequestFromBanner(req: FriendRequestItem) {
        dismissSocialNotificationBanner()
        respondFriendRequest(req.friendshipId, accept = true)
    }

    fun openRecommendationFromBanner(rec: RecommendationItem) {
        dismissSocialNotificationBanner()
        if (rec.id > 0L) markRecommendationRead(rec.id)
        openAnimeDetails(rec.toAnimeSearchResult(), NavTab.Friends)
    }

    fun openFriendsSubTabFromBanner(subTab: Int) {
        dismissSocialNotificationBanner()
        setFriendsSubTab(subTab)
        navigate(NavTab.Friends)
        refreshSocialInbox(silent = true)
    }

    fun handleSocialNotificationTap(
        action: String,
        mediaId: String = "",
        mediaType: String = "",
        title: String = "",
        posterUrl: String? = null,
        recId: Long = 0L
    ) {
        if (_ui.value.activeProfile == null) {
            pendingSocialNotification = PendingSocialNotification(
                action = action,
                mediaId = mediaId,
                mediaType = mediaType,
                title = title,
                posterUrl = posterUrl,
                recId = recId
            )
            return
        }
        when (action) {
            AppNotificationHelper.ACTION_OPEN_FRIENDS_REQUESTS -> {
                setFriendsSubTab(1)
                navigate(NavTab.Friends)
                refreshSocialInbox(silent = true)
            }
            AppNotificationHelper.ACTION_OPEN_RECOMMENDATION -> {
                if (recId > 0L) markRecommendationRead(recId)
                if (mediaId.isNotBlank()) {
                    val rec = _ui.value.recommendations.firstOrNull { it.id == recId }
                        ?: RecommendationItem(
                            id = recId,
                            senderId = "",
                            senderName = "",
                            mediaId = mediaId,
                            mediaType = mediaType.ifBlank { "anime" },
                            title = title.ifBlank { mediaId },
                            posterUrl = posterUrl
                        )
                    openAnimeDetails(rec.toAnimeSearchResult(), NavTab.Friends)
                } else {
                    setFriendsSubTab(0)
                    navigate(NavTab.Friends)
                    refreshSocialInbox(silent = true)
                }
            }
            else -> {
                setFriendsSubTab(0)
                navigate(NavTab.Friends)
                refreshSocialInbox(silent = true)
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
                if (_ui.value.viewingFriend?.id.equals(friendId, ignoreCase = true)) {
                    closeFriendLibrary()
                }
                refreshSocialInbox(silent = true)
                _ui.update { it.copy(socialActionBusy = false) }
            } catch (e: Exception) {
                _ui.update { it.copy(socialActionBusy = false) }
                showError(e.message ?: "Failed removing friend")
            }
        }
    }

    fun setSelectedStatusList(id: String) {
        _ui.update { it.copy(selectedStatusListId = id) }
    }

    fun setSelectedCollection(id: String) {
        _ui.update { it.copy(selectedCollectionId = id) }
    }

    fun setFriendsSubTab(tab: Int) {
        _ui.update { it.copy(friendsSubTab = tab.coerceIn(0, 1)) }
    }

    fun setFriendLibraryMode(mode: Int) {
        _ui.update { it.copy(friendLibraryMode = mode.coerceIn(0, 1), friendLibrarySelectedDetailColId = null) }
    }

    fun setFriendLibrarySelectedList(id: String) {
        _ui.update { it.copy(friendLibrarySelectedListId = id) }
    }

    fun setFriendLibrarySelectedCollection(id: String) {
        _ui.update { it.copy(friendLibrarySelectedColId = id) }
    }

    fun setFriendCollectionDetail(id: String?) {
        _ui.update { cur ->
            cur.copy(
                friendLibrarySelectedDetailColId = id,
                friendLibrarySelectedColId = id ?: cur.friendLibrarySelectedColId
            )
        }
    }

    fun openFriendLibrary(friend: FriendUser) {
        if (friend.id.isBlank()) {
            showError("Invalid friend account.")
            return
        }
        friendLibraryJob?.cancel()
        val sessionId = nextScrollSessionId()
        _ui.update {
            it.copy(
                friendsSubTab = 1,
                viewingFriend = friend,
                viewingFriendLibrary = null,
                viewingFriendHistory = emptyList(),
                viewingFriendUpdatedAt = 0L,
                viewingFriendLocked = false,
                friendLibraryLoading = true,
                friendLibraryError = null,
                friendLibraryMode = 0,
                friendLibrarySelectedListId = "",
                friendLibrarySelectedColId = "",
                friendLibrarySelectedDetailColId = null,
                friendLibrarySessionId = sessionId
            )
        }
        refreshViewingFriendLibrary()
    }

    fun refreshViewingFriendLibrary() {
        val prof = _ui.value.activeProfile
        val pinHash = _ui.value.activePinHash
        val url = _ui.value.syncServerUrl
        val targetFriend = _ui.value.viewingFriend ?: return
        if (prof == null || url.isBlank() || pinHash.isBlank()) {
            _ui.update {
                it.copy(
                    friendLibraryLoading = false,
                    friendLibraryError = "Unable to load friend's library: sync server unavailable."
                )
            }
            return
        }
        friendLibraryJob?.cancel()
        friendLibraryJob = viewModelScope.launch(Dispatchers.IO) {
            _ui.update { it.copy(friendLibraryLoading = true, friendLibraryError = null) }
            try {
                val payload = SyncBackend.fetchFriendLibrary(url, prof.id, pinHash, targetFriend.id)
                val resolvedFriend = FriendUser(
                    id = payload.friend.id.ifBlank { targetFriend.id },
                    name = payload.friend.name.ifBlank { targetFriend.name.ifBlank { targetFriend.id } },
                    avatar = payload.friend.avatar ?: targetFriend.avatar
                )
                _ui.update { cur ->
                    if (!cur.viewingFriend?.id.equals(targetFriend.id, ignoreCase = true)) {
                        cur
                    } else {
                        val lib = payload.library
                        val nextListId = cur.friendLibrarySelectedListId
                            .takeIf { id -> lib.statusLists.any { it.id == id } }
                            ?: lib.statusLists.firstOrNull { it.items.isNotEmpty() }?.id
                            ?: lib.statusLists.firstOrNull()?.id.orEmpty()
                        val nextColId = cur.friendLibrarySelectedColId
                            .takeIf { id -> lib.collections.any { it.id == id } }
                            ?: lib.collections.firstOrNull { it.items.isNotEmpty() }?.id
                            ?: lib.collections.firstOrNull()?.id.orEmpty()
                        cur.copy(
                            viewingFriend = resolvedFriend,
                            viewingFriendLibrary = lib,
                            viewingFriendHistory = payload.history,
                            viewingFriendUpdatedAt = payload.updatedAt,
                            viewingFriendLocked = payload.locked,
                            friendLibraryLoading = false,
                            friendLibraryError = null,
                            friendLibrarySelectedListId = nextListId,
                            friendLibrarySelectedColId = nextColId
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { cur ->
                    if (!cur.viewingFriend?.id.equals(targetFriend.id, ignoreCase = true)) {
                        cur
                    } else {
                        cur.copy(
                            friendLibraryLoading = false,
                            friendLibraryError = e.message ?: "Failed loading friend's lists & collections"
                        )
                    }
                }
            }
        }
    }

    fun closeFriendLibrary() {
        friendLibraryJob?.cancel()
        _ui.update {
            it.copy(
                viewingFriend = null,
                viewingFriendLibrary = null,
                viewingFriendHistory = emptyList(),
                viewingFriendUpdatedAt = 0L,
                viewingFriendLocked = false,
                friendLibrarySelectedDetailColId = null,
                friendLibraryLoading = false,
                friendLibraryError = null,
                friendLibrarySelectedColId = ""
            )
        }
    }

    fun openShareSheet(anime: AnimeSearchResult) {
        _ui.update { it.copy(shareTargetAnime = anime) }
        refreshSocialInbox(silent = true)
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
        val rawName = _ui.value.library.statusLists.firstOrNull { it.id == listId }?.name ?: listId
        val listName = stringsFor(_ui.value.settings.language).localizeListName(listId, rawName)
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

    // --- Watch Party (المشاهدة المشتركة) ---

    private fun buildWatchPartyMedia(
        anime: AnimeSearchResult,
        episode: String,
        mode: WatchMode,
        candidate: StreamCandidate? = null
    ): WatchPartyMedia {
        val epLabel = episode.trim().ifBlank { "1" }
        return WatchPartyMedia(
            mediaId = anime.anilistId.ifBlank { anime.animeId },
            mediaType = WatchPartyClient.mediaTypeFor(anime.inferredMediaKind()),
            title = anime.title,
            episodeLabel = epLabel,
            episodeNumber = WatchPartyClient.parseEpisodeNumber(epLabel) ?: 1,
            sourceId = if (candidate != null) WatchPartyClient.encodeSourceId(mode, candidate.server, candidate.quality) else "",
            posterUrl = anime.thumbnailUrl().orEmpty()
        )
    }

    private fun buildWatchPartyMedia(session: PlaybackSession): WatchPartyMedia =
        buildWatchPartyMedia(session.anime, session.episode, session.mode, session.activeCandidate)

    private fun watchPartyMediaKey(media: WatchPartyMedia): String =
        "${media.mediaId.trim()}|${media.mediaType.trim().lowercase()}|${media.episodeLabel.trim()}|${media.sourceId.trim().lowercase()}"

    fun showWatchPartyToast(msg: String) {
        watchPartyToastJob?.cancel()
        _ui.update { it.copy(watchPartyToast = msg) }
        watchPartyToastJob = viewModelScope.launch {
            delay(4_000L)
            _ui.update { cur -> if (cur.watchPartyToast == msg) cur.copy(watchPartyToast = null) else cur }
        }
    }

    fun dismissWatchPartyBanner() {
        _ui.update { it.copy(watchPartyBannerInvite = null) }
    }

    fun openWatchPartyLaunchSheet(
        anime: AnimeSearchResult,
        episode: String,
        knownEpisodes: List<String> = emptyList()
    ) {
        if (_ui.value.activeProfile == null) {
            showError("Sign in first to start a Watch Party.")
            return
        }
        val epClean = episode.trim().ifBlank { "1" }
        _ui.update {
            it.copy(
                watchPartyLaunchTarget = WatchPartyLaunchTarget(
                    anime = anime,
                    episode = epClean,
                    knownEpisodes = knownEpisodes
                )
            )
        }
        refreshSocialInbox(silent = true)
    }

    fun closeWatchPartyLaunchSheet() {
        _ui.update { it.copy(watchPartyLaunchTarget = null) }
    }

    fun confirmLaunchWatchParty(receiverIds: List<String>) {
        val target = _ui.value.watchPartyLaunchTarget ?: return
        val prof = _ui.value.activeProfile ?: return
        if (_ui.value.watchPartyBusy) return

        val settings = _ui.value.settings
        val url = _ui.value.syncServerUrl
        val pinHash = _ui.value.activePinHash
        val inviteTargets = receiverIds.distinct().take(MAX_WATCH_PARTY_INVITE_RECEIVERS)
        val initialMedia = buildWatchPartyMedia(target.anime, target.episode, settings.mode, candidate = null)

        _ui.update {
            it.copy(
                watchPartyLaunchTarget = null,
                watchPartyBusy = true,
                busyMessage = "Creating Watch Party..."
            )
        }

        viewModelScope.launch(Dispatchers.IO) {
            // Leave any prior room cleanly before creating a new one
            val prevRoom = _ui.value.watchPartyRoom
            val prevUid = _ui.value.watchPartyMyUid
            if (prevRoom != null) {
                watchPartyStreamJob?.cancel()
                watchPartyWriteJob?.cancel()
                WatchPartyClient.leaveOrCleanupRoom(store, prevRoom.roomId, prevUid, prevRoom.hostUid == prevUid)
            }

            try {
                val (auth, snap) = WatchPartyClient.createRoom(store, prof, initialMedia, isPlaying = true, positionSec = 0.0)
                seenPingTimestamps.clear()
                watchPartyStreamInitialized = false
                lastSyncedRemoteMediaKey = watchPartyMediaKey(snap.media)
                _ui.update {
                    it.copy(
                        watchPartyBusy = false,
                        watchPartyRoom = snap,
                        watchPartyMyUid = auth.uid,
                        watchPartyBannerInvite = null
                    )
                }
                startWatchPartyStream(snap.roomId, auth.uid)

                if (inviteTargets.isNotEmpty() && url.isNotBlank() && pinHash.isNotBlank()) {
                    launch {
                        try {
                            val (sent, _) = SyncBackend.sendWatchPartyInvites(
                                serverUrl = url,
                                id = prof.id,
                                pinHash = pinHash,
                                roomId = snap.roomId,
                                receiverIds = inviteTargets,
                                media = snap.media
                            )
                            if (sent > 0) {
                                showWatchPartyToast("Room ${snap.roomId} · Invite sent to $sent friend(s).")
                            } else {
                                showWatchPartyToast("Room ${snap.roomId} ready (no new invites sent).")
                            }
                        } catch (e: Exception) {
                            showError("Room ${snap.roomId} created, invite failed: ${e.message ?: "unknown error"}")
                        }
                    }
                } else {
                    showWatchPartyToast("Watch Party Room: ${snap.roomId}")
                }

                playWatchPartyMedia(
                    media = snap.media,
                    startPlaying = true,
                    startPosSec = 0.0,
                    knownEpisodes = target.knownEpisodes,
                    overrideAnime = target.anime,
                    isHostInitialLaunch = true
                )
            } catch (e: Exception) {
                _ui.update { it.copy(watchPartyBusy = false, busyMessage = null) }
                showError(e.message ?: "Failed to create Watch Party room")
            }
        }
    }

    fun joinWatchPartyFromInvite(invite: WatchInviteItem) {
        dismissWatchPartyInvite(invite.id, invite.roomId, silent = true)
        joinWatchPartyByCode(invite.roomId)
    }

    fun joinWatchPartyByCode(rawCode: String) {
        val prof = _ui.value.activeProfile ?: return
        val cleanCode = WatchPartyClient.sanitizeRoomId(rawCode)
        if (cleanCode.isBlank()) {
            showError("Enter a valid Watch Party room code.")
            return
        }
        if (_ui.value.watchPartyBusy) return
        viewModelScope.launch(Dispatchers.IO) {
            // Leave any prior room cleanly before joining another
            val prevRoom = _ui.value.watchPartyRoom
            val prevUid = _ui.value.watchPartyMyUid
            if (prevRoom != null && prevRoom.roomId != cleanCode) {
                watchPartyStreamJob?.cancel()
                watchPartyWriteJob?.cancel()
                WatchPartyClient.leaveOrCleanupRoom(store, prevRoom.roomId, prevUid, prevRoom.hostUid == prevUid)
            }
            _ui.update { it.copy(watchPartyBusy = true, busyMessage = "Joining Watch Party $cleanCode...") }
            try {
                val (auth, snap) = WatchPartyClient.joinRoom(store, cleanCode, prof)
                seenPingTimestamps.clear()
                snap.pings.forEach { (uid, ping) -> seenPingTimestamps[uid] = ping.tsMs }
                watchPartyStreamInitialized = true
                lastSyncedRemoteMediaKey = watchPartyMediaKey(snap.media)
                _ui.update {
                    it.copy(
                        watchPartyBusy = false,
                        watchPartyRoom = snap,
                        watchPartyMyUid = auth.uid,
                        watchPartyBannerInvite = null
                    )
                }
                startWatchPartyStream(snap.roomId, auth.uid)
                val targetPosSec = snap.state.liveTargetPositionSec(WatchPartyClient.nowServerMs())
                playWatchPartyMedia(snap.media, startPlaying = snap.state.isPlaying, startPosSec = targetPosSec)
            } catch (e: Exception) {
                _ui.update { it.copy(watchPartyBusy = false, busyMessage = null) }
                showError(e.message ?: "Could not join Watch Party")
            }
        }
    }

    fun dismissWatchPartyInvite(inviteId: Long?, roomId: String? = null, silent: Boolean = false) {
        val prof = _ui.value.activeProfile ?: return
        val pinHash = _ui.value.activePinHash
        val url = _ui.value.syncServerUrl
        _ui.update { cur ->
            val filtered = cur.watchInvites.filterNot {
                (inviteId != null && it.id == inviteId) || (!roomId.isNullOrBlank() && it.roomId == roomId)
            }
            val nextBanner = cur.watchPartyBannerInvite?.takeIf { b ->
                !((inviteId != null && b.id == inviteId) || (!roomId.isNullOrBlank() && b.roomId == roomId))
            }
            cur.copy(
                watchInvites = filtered,
                pendingWatchInvitesCount = filtered.size,
                watchPartyBannerInvite = nextBanner
            )
        }
        if (url.isBlank() || pinHash.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val remaining = SyncBackend.dismissWatchPartyInvite(url, prof.id, pinHash, inviteId, roomId)
                _ui.update { it.copy(pendingWatchInvitesCount = remaining) }
            } catch (e: Exception) {
                if (!silent) showError(e.message ?: "Failed dismissing invite")
            }
        }
    }

    fun sendWatchPartyInvites(receiverIds: List<String>, onDone: () -> Unit = {}) {
        val prof = _ui.value.activeProfile ?: return
        val pinHash = _ui.value.activePinHash
        val url = _ui.value.syncServerUrl
        val room = _ui.value.watchPartyRoom ?: return
        val targets = receiverIds.distinct().take(MAX_WATCH_PARTY_INVITE_RECEIVERS)
        if (url.isBlank() || pinHash.isBlank() || targets.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            _ui.update { it.copy(watchPartySendingInvites = true) }
            try {
                val (sent, _) = SyncBackend.sendWatchPartyInvites(
                    serverUrl = url,
                    id = prof.id,
                    pinHash = pinHash,
                    roomId = room.roomId,
                    receiverIds = targets,
                    media = room.media
                )
                _ui.update { it.copy(watchPartySendingInvites = false) }
                showWatchPartyToast(if (sent > 0) "Invite sent to $sent friend(s)." else "No invites sent.")
                withContext(Dispatchers.Main) { onDone() }
            } catch (e: Exception) {
                _ui.update { it.copy(watchPartySendingInvites = false) }
                showError(e.message ?: "Failed sending Watch Party invites")
            }
        }
    }

    fun toggleWatchPartyGuestsControl(allow: Boolean) {
        val room = _ui.value.watchPartyRoom ?: return
        if (!_ui.value.isWatchPartyHost) return
        _ui.update { cur ->
            cur.copy(watchPartyRoom = cur.watchPartyRoom?.copy(allowGuestsControl = allow))
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                WatchPartyClient.setAllowGuestsControl(store, room.roomId, allow)
            } catch (e: Exception) {
                _ui.update { cur ->
                    cur.copy(watchPartyRoom = cur.watchPartyRoom?.copy(allowGuestsControl = !allow))
                }
                showError(e.message ?: "Failed updating room permissions")
            }
        }
    }

    fun sendWatchPartyWaitPing() {
        val room = _ui.value.watchPartyRoom ?: return
        val prof = _ui.value.activeProfile ?: return
        val strings = stringsFor(_ui.value.settings.language)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                WatchPartyClient.sendWaitPing(store, room.roomId, prof.name)
                showWatchPartyToast(strings.watchPartyPingSent)
            } catch (e: Exception) {
                showError(e.message ?: "Failed sending ping")
            }
        }
    }

    fun onLocalWatchPartyPlaybackChange(isPlaying: Boolean, positionSec: Double) {
        val room = _ui.value.watchPartyRoom ?: return
        if (!_ui.value.canControlWatchParty) return
        val safePos = if (positionSec.isFinite() && positionSec >= 0.0) positionSec else 0.0
        val roomId = room.roomId
        val mySeq = watchPartyWriteSeq.incrementAndGet()
        _ui.update { cur ->
            val curRoom = cur.watchPartyRoom ?: return@update cur
            if (curRoom.roomId != roomId) return@update cur
            cur.copy(
                watchPartyRoom = curRoom.copy(
                    state = WatchPartyPlaybackState(
                        isPlaying = isPlaying,
                        positionSec = safePos,
                        updatedAtMs = WatchPartyClient.nowServerMs()
                    )
                )
            )
        }
        watchPartyWriteJob?.cancel()
        watchPartyWriteJob = viewModelScope.launch(Dispatchers.IO) {
            if (watchPartyWriteSeq.get() != mySeq) return@launch
            try {
                WatchPartyClient.writePlaybackState(store, roomId, isPlaying, safePos)
            } catch (e: Exception) {
                if (watchPartyWriteSeq.get() == mySeq) {
                    showWatchPartyToast("Watch Party sync error: ${e.message ?: "playback sync failed"}")
                }
            }
        }
    }

    fun leaveWatchParty(silent: Boolean = false) {
        val room = _ui.value.watchPartyRoom ?: return
        val myUid = _ui.value.watchPartyMyUid
        val isHost = room.hostUid == myUid
        val prof = _ui.value.activeProfile
        val pinHash = _ui.value.activePinHash
        val url = _ui.value.syncServerUrl
        watchPartyStreamJob?.cancel()
        watchPartyStreamJob = null
        watchPartyWriteJob?.cancel()
        watchPartyWriteJob = null
        seenPingTimestamps.clear()
        lastSyncedRemoteMediaKey = ""
        watchPartyStreamInitialized = false
        _ui.update {
            it.copy(
                watchPartyRoom = null,
                watchPartyMyUid = "",
                watchPartyBusy = false,
                watchPartySendingInvites = false
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            withContext(NonCancellable) {
                WatchPartyClient.leaveOrCleanupRoom(store, room.roomId, myUid, isHost)
                if (isHost && prof != null && url.isNotBlank() && pinHash.isNotBlank()) {
                    runCatching {
                        SyncBackend.dismissWatchPartyInvite(
                            serverUrl = url,
                            id = prof.id,
                            pinHash = pinHash,
                            roomId = room.roomId,
                            cleanupRoom = true
                        )
                    }
                }
            }
        }
        if (!silent) {
            showInfo(stringsFor(_ui.value.settings.language).watchPartyEnded)
        }
    }

    private fun startWatchPartyStream(roomId: String, myUid: String) {
        watchPartyStreamJob?.cancel()
        var lastStreamErrAt = 0L
        watchPartyStreamJob = viewModelScope.launch(Dispatchers.IO) {
            WatchPartyClient.streamRoomBlocking(
                store = store,
                roomId = roomId,
                shouldStop = { !coroutineContext[Job]!!.isActive || _ui.value.watchPartyRoom?.roomId != roomId },
                onSnapshot = { snap ->
                    if (snap == null) {
                        if (_ui.value.watchPartyRoom?.roomId == roomId) {
                            watchPartyStreamJob?.cancel()
                            lastSyncedRemoteMediaKey = ""
                            seenPingTimestamps.clear()
                            _ui.update {
                                it.copy(
                                    watchPartyRoom = null,
                                    watchPartyMyUid = "",
                                    watchPartyBusy = false
                                )
                            }
                            showWatchPartyToast(stringsFor(_ui.value.settings.language).watchPartyEnded)
                        }
                        return@streamRoomBlocking
                    }

                    // Surface guest "انتظروني" pings to the host (ignore stale historical pings on first attach)
                    if (!watchPartyStreamInitialized) {
                        watchPartyStreamInitialized = true
                        val nowSrv = WatchPartyClient.nowServerMs()
                        snap.pings.forEach { (uid, ping) ->
                            if (ping.tsMs < nowSrv - 10_000L) {
                                seenPingTimestamps[uid] = ping.tsMs
                            }
                        }
                    }
                    if (snap.hostUid == myUid) {
                        val nowSrv = WatchPartyClient.nowServerMs()
                        for ((uid, ping) in snap.pings) {
                            if (uid == myUid) continue
                            val prevTs = seenPingTimestamps[uid] ?: 0L
                            if (ping.tsMs > prevTs && ping.tsMs >= nowSrv - 90_000L) {
                                seenPingTimestamps[uid] = ping.tsMs
                                showWatchPartyToast("«${ping.name}»: ${ping.message}")
                            }
                        }
                    }

                    _ui.update { cur ->
                        if (cur.watchPartyRoom?.roomId == roomId) cur.copy(watchPartyRoom = snap) else cur
                    }

                    // If host/controller changed episode or source, load the exact matching stream
                    val newKey = watchPartyMediaKey(snap.media)
                    val mediaPrefix = "${snap.media.mediaId.trim()}|${snap.media.mediaType.trim().lowercase()}|${snap.media.episodeLabel.trim()}|"
                    val isStaleHostBlankSource = snap.hostUid == myUid &&
                        snap.media.sourceId.isBlank() &&
                        lastSyncedRemoteMediaKey.startsWith(mediaPrefix)
                    if (snap.media.mediaId.isNotBlank() && newKey != lastSyncedRemoteMediaKey && !isStaleHostBlankSource) {
                        lastSyncedRemoteMediaKey = newKey
                        val livePos = snap.state.liveTargetPositionSec(WatchPartyClient.nowServerMs())
                        playWatchPartyMedia(snap.media, startPlaying = snap.state.isPlaying, startPosSec = livePos)
                    }
                },
                onStreamError = { err ->
                    val nowMs = System.currentTimeMillis()
                    if (nowMs - lastStreamErrAt >= 10_000L && _ui.value.watchPartyRoom?.roomId == roomId) {
                        lastStreamErrAt = nowMs
                        showWatchPartyToast("Watch Party stream: $err")
                    }
                }
            )
        }
    }

    private fun playWatchPartyMedia(
        media: WatchPartyMedia,
        startPlaying: Boolean,
        startPosSec: Double,
        knownEpisodes: List<String> = emptyList(),
        overrideAnime: AnimeSearchResult? = null,
        isHostInitialLaunch: Boolean = false
    ) {
        subtitleBgJob?.cancel()
        val settings = _ui.value.settings
        val prof = _ui.value.activeProfile
        val epNo = media.episodeLabel.ifBlank { (media.episodeNumber ?: 1).toString() }
        val resolvedMode = WatchPartyClient.parseWatchModeFromSource(media.sourceId, settings.mode)

        viewModelScope.launch(Dispatchers.IO) {
            val parsedAnime = media.toAnimeSearchResult()
            val baseAnime = overrideAnime
                ?: _ui.value.library.catalog[parsedAnime.anilistId]?.mergeWith(parsedAnime)
                ?: _ui.value.library.catalog[media.mediaId]?.mergeWith(parsedAnime)
                ?: parsedAnime
            _ui.update {
                it.copy(
                    busyMessage = when {
                        baseAnime.isMovieDisplay() -> "Syncing ${baseAnime.title}..."
                        baseAnime.isSeries() -> "Syncing ${baseAnime.title} $epNo..."
                        else -> "Syncing ${baseAnime.title} Ep $epNo..."
                    }
                )
            }
            try {
                var resolved = baseAnime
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
                        else fetchedSeriesEps.ifEmpty { listOf(epNo) }
                    }
                    candidates = CinemaClient.fetchStreams(resolved, epNo)
                    skipStr = ""
                    if (candidates.isEmpty()) throw IllegalStateException("No streams found for ${resolved.title}")
                } else {
                    if (resolved.miruroId.isBlank()) {
                        val found = MiruroClient.search(settings.miruroBase, resolved.title, false)
                        val match = found.firstOrNull { it.anilistId == resolved.anilistId } ?: found.firstOrNull()
                            ?: throw IllegalStateException("Show not found on Miruro")
                        resolved = resolved.mergeWith(match)
                    }
                    upsertCatalog(resolved)
                    allEps = knownEpisodes.ifEmpty {
                        runCatching { MiruroClient.fetchEpisodes(settings.miruroBase, resolved.miruroId) }.getOrDefault(listOf(epNo))
                    }
                    val fetched = MiruroClient.fetchStreams(settings.miruroBase, resolved.miruroId, epNo, resolvedMode)
                    candidates = fetched.first
                    skipStr = fetched.second
                    if (candidates.isEmpty()) throw IllegalStateException("No streams found for Episode $epNo")
                }

                val chosenIdx = WatchPartyClient.matchCandidateIndex(candidates, media.sourceId, settings.quality)
                val chosen = candidates[chosenIdx]

                if (prof != null && resolved.anilistId.isNotBlank()) {
                    deletedCwSessionGuard.remove(resolved.anilistId.removePrefix("al:").trim())
                    localMutationGen.incrementAndGet()
                    store.updateHistory(prof.id, resolved.anilistId, epNo, resolved.title)
                    _ui.update { it.copy(history = store.loadHistory(prof.id), cwHidden = store.loadCwHidden(prof.id)) }
                }

                if (isHostInitialLaunch) {
                    val activeRoom = _ui.value.watchPartyRoom
                    if (activeRoom != null && activeRoom.hostUid == _ui.value.watchPartyMyUid) {
                        val resolvedMedia = buildWatchPartyMedia(resolved, epNo, resolvedMode, chosen)
                        lastSyncedRemoteMediaKey = watchPartyMediaKey(resolvedMedia)
                        _ui.update { cur ->
                            val curRoom = cur.watchPartyRoom ?: return@update cur
                            if (curRoom.roomId != activeRoom.roomId) return@update cur
                            cur.copy(
                                watchPartyRoom = curRoom.copy(
                                    media = resolvedMedia,
                                    state = WatchPartyPlaybackState(
                                        isPlaying = true,
                                        positionSec = 0.0,
                                        updatedAtMs = WatchPartyClient.nowServerMs()
                                    )
                                )
                            )
                        }
                        try {
                            WatchPartyClient.writeMediaAndResetState(
                                store = store,
                                roomId = activeRoom.roomId,
                                media = resolvedMedia,
                                isPlaying = true,
                                positionSec = 0.0
                            )
                        } catch (e: Exception) {
                            showWatchPartyToast("Watch Party sync error: ${e.message ?: "media init failed"}")
                        }
                    }
                }

                // Recompute live target position right before launching ExoPlayer so stream fetch latency is compensated!
                val latestRoom = _ui.value.watchPartyRoom
                val finalPlaying = if (isHostInitialLaunch) true else (latestRoom?.state?.isPlaying ?: startPlaying)
                val finalSeekSec = if (isHostInitialLaunch) 0.0 else (latestRoom?.state?.liveTargetPositionSec(WatchPartyClient.nowServerMs()) ?: startPosSec)

                val mediaKind = resolved.inferredMediaKind()
                val imdbId = CinemaClient.extractImdbId(resolved)
                val (fastSub, needsBg) = SubtitleEngine.resolveFast(store, resolved.title, epNo, resolvedMode, chosen, candidates, settings, mediaKind)
                val initialCues = SubtitleEngine.loadCuesForResolved(fastSub, chosen.referer, chosen.origin)
                val initialSkips = MiruroClient.parseSkipSegments(skipStr)

                val session = PlaybackSession(
                    anime = resolved,
                    episode = epNo,
                    allEpisodes = allEps,
                    mode = resolvedMode,
                    candidates = candidates,
                    selectedIndex = chosenIdx,
                    resolvedSubtitle = fastSub,
                    subtitleCues = initialCues,
                    subtitleLoading = needsBg,
                    skipSegments = initialSkips,
                    isOffline = false,
                    initialSeekMs = (finalSeekSec.coerceAtLeast(0.0) * 1000.0).toLong(),
                    initialPlayWhenReady = finalPlaying,
                    subDelayMs = store.loadSavedSubDelayMs(resolved.anilistId)
                        ?: if (settings.autoSubSync) 0L else (settings.defaultSubDelaySecs * 1000.0).toLong()
                )
                _ui.update {
                    it.copy(
                        activeSession = session,
                        miniPlayerActive = false,
                        isPlayerFullscreen = true,
                        navBackStack = pushTabOntoBackStack(it, NavTab.NowPlaying),
                        currentTab = NavTab.NowPlaying,
                        busyMessage = null
                    )
                }

                if (needsBg) {
                    subtitleBgJob = launch {
                        val fullSub = SubtitleEngine.resolveFull(
                            store,
                            resolved.title,
                            epNo,
                            resolvedMode,
                            chosen,
                            candidates,
                            settings,
                            mediaKind,
                            imdbId,
                            SubtitleEngine.buildTitleAliases(resolved),
                            resolved.tmdbId?.takeIf { it.isNotBlank() }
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
                if (isHostInitialLaunch) {
                    leaveWatchParty(silent = true)
                }
                _ui.update { it.copy(busyMessage = null) }
                showError(e.message ?: "Failed syncing Watch Party stream")
            }
        }
    }

    override fun onCleared() {
        val room = _ui.value.watchPartyRoom
        val myUid = _ui.value.watchPartyMyUid
        watchPartyStreamJob?.cancel()
        watchPartyWriteJob?.cancel()
        if (room != null && myUid.isNotBlank()) {
            val isHost = room.hostUid == myUid
            Thread {
                WatchPartyClient.leaveOrCleanupRoom(store, room.roomId, myUid, isHost)
            }.start()
        }
        super.onCleared()
    }
}
