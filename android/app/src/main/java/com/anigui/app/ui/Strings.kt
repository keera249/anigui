package com.anigui.app.ui

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import com.anigui.app.data.AppLanguage

@Immutable
interface AppStrings {
    val isArabic: Boolean
    val appName: String
    val whosWatching: String
    val syncServer: String
    val cloudSync: String
    val localProfiles: String
    val refreshUsers: String
    val connect: String
    val close: String
    val admin: String
    val pin4Digit: String
    val enterPinFor: String
    val defaultPinHint: String
    val back: String
    val logIn: String
    val clear: String
    val verifyingPin: String
    val syncingProfile: String
    val welcomeBack: String
    // Navigation
    val home: String
    val search: String
    val navSearch: String
    val details: String
    val lists: String
    val collections: String
    val downloads: String
    val schedule: String
    val usersAdmin: String
    val settings: String
    val profile: String
    val switchUser: String
    val syncNow: String
    val searchPlaceholder: String
    // Home
    val continueWatching: String
    val refresh: String
    val clearHistory: String
    val browseAnime: String
    val emptyCwDesc: String
    val latestEpisodes: String
    val latestEpisodesEmpty: String
    val playNext: String
    val playEp: String
    val resumeEp: String
    val info: String
    val removeFromCwTitle: String
    val removeFromCwBody: String
    val remove: String
    val cancel: String
    val caughtUp: String
    val watched: String
    val epWatchedBadge: String
    val epResumeLabel: String
    val nextUp: String
    val markAsWatched: String
    val markAsUnwatched: String
    val markAllPreviousAsWatched: String
    val latest: String
    val leftMin: String
    // Search & Discover
    val latestReleases: String
    val airingNow: String
    val trendingWorldwide: String
    val globalCharts: String
    val topRated: String
    val allTimeClassics: String
    val showAll: String
    val loadMore: String
    val openDetails: String
    val searchResults: String
    val noResults: String
    val filterBtn: String
    val filtersTitle: String
    val genresLabel: String
    val sortLabel: String
    val sortPopular: String
    val sortTopRated: String
    val sortNewest: String
    val sortRelevance: String
    val releaseYearLabel: String
    val yearAny: String
    val yearBefore2010: String
    val customYearHint: String
    val statusLabel: String
    val statusOngoing: String
    val statusCompleted: String
    val minRatingLabel: String
    val resetFilters: String
    val applyFilters: String
    val clearFiltersSearchTitleOnly: String
    val noResultsFound: String
    val discoverResults: String
    // Details
    val matchScore: String
    val episodes: String
    val episodeShort: String
    val seasonsMovies: String
    val currentlyViewing: String
    val viewing: String
    val readMore: String
    val showLess: String
    val statusList: String
    val batchRange: String
    val downloadSeason: String
    val selectMultiple: String
    val selectAll: String
    val downloadSelected: String
    val filterEpHint: String
    val rangeHint: String
    val playRange: String
    val downloadRange: String
    val offlineReady: String
    val downloading: String
    val play: String
    // Lists & Collections
    val createCustomList: String
    val createCollection: String
    val newNameHint: String
    val create: String
    val rename: String
    val delete: String
    val confirmDelete: String
    val moveTo: String
    val removeFromLists: String
    val emptyList: String
    // Player
    val prevEp: String
    val nextEp: String
    val replay: String
    val download: String
    val skipIntro: String
    val skipRecap: String
    val skipOutro: String
    val liveCaptionSync: String
    val changeSourceQuality: String
    val switchServer: String
    val active: String
    val switchPlay: String
    val streamDebugInspector: String
    val copyReport: String
    val copyStreamUrl: String
    val subNativeAr: String
    val subAutoAr: String
    val noArabicSub: String
    val loadingSubs: String
    val controls: String
    val tryingAltSource: String
    val movieNoWorkingSources: String
    val episodeNoWorkingSources: String
    val retryPlayback: String
    // Downloads
    val activeDownloads: String
    val savedOnDevice: String
    val scanFolder: String
    val dismissFailed: String
    val queued: String
    val merging: String
    val paused: String
    val failed: String
    val pause: String
    val resume: String
    val retry: String
    val selectQualityTitle: String
    val probingStreams: String
    val startDownload: String
    val estimatedSize: String
    val perEpisode: String
    val totalBatch: String
    val noSavedDownloads: String
    // Schedule
    val releaseCountdown: String
    val checkCountdown: String
    val scheduleHint: String
    val nextSub: String
    val nextDub: String
    // Users & Admin
    val myProfile: String
    val uploadPhoto: String
    val resetInitials: String
    val builtinAvatars: String
    val addNewUser: String
    val userNameHint: String
    val addUser: String
    val usersDirectory: String
    val filterUsersHint: String
    val saveName: String
    val newPinHint: String
    val setPin: String
    val photo: String
    val pushUsersToServer: String
    val syncMyProfileNow: String
    val saveAndConnect: String
    val changePasswordTitle: String
    val currentPinHint: String
    val confirmPinHint: String
    val updatePassword: String
    val pinMismatchError: String
    val syncServerUrl: String
    val cloudSyncDesc: String
    // Settings
    val playbackScraperSettings: String
    val appLanguage: String
    val audioMode: String
    val videoQuality: String
    val miruroBaseUrl: String
    val exactTitleMatch: String
    val aniSkipOption: String
    val captionTiming: String
    val automaticRecommended: String
    val manualDefaultOffset: String
    val subtitleFontSize: String
    val saveSettings: String
    val arabicSubEngineTitle: String
    val arabicSubEngineDesc: String
    val offlineSubTranslator: String
    val pickSubtitleFile: String
    val translateToArabic: String
    val dismiss: String
    // Subtitle Settings & MX Player UI
    val subtitleSettings: String
    val subtitlesEnabled: String
    val subtitleBackground: String
    val subtitleBgOpacity: String
    val subtitleTextColor: String
    val subtitleOutline: String
    val subtitleBold: String
    val subtitlePosition: String
    val subtitlePreviewSample: String
    val resetSubtitleDefaults: String
    val changeSubtitle: String
    val refreshSubtitle: String
    val loadingSubOptions: String
    val noSubOptions: String
    val applySub: String
    val useAutoEnAr: String
    val screenLocked: String
    val tapToUnlock: String
    val aspectFit: String
    val aspectZoom: String
    val aspectStretch: String
    val brightness: String
    val volume: String
    val playbackSpeed: String
    val pressBackAgainToExit: String
    // Private Login & Persistent Session
    val signInTitle: String
    val signInSubtitle: String
    val usernameLabel: String
    val usernameHint: String
    val passwordLabel: String
    val passwordHint: String
    val rememberMe: String
    val signIn: String
    val signingIn: String
    val invalidCredentials: String
    val sessionExpired: String
    val logOut: String
    // In-App Auto-Updater
    val updateAvailable: String
    val updateNow: String
    val updateLater: String
    val downloadingUpdate: String
    val installingUpdate: String
    val checkForUpdates: String
    val checkingUpdates: String
    val upToDate: String
    val retryUpdate: String
    val allowInstallUnknownApps: String
    val downloadDirectory: String
    val browseFolder: String
    val resetDefaultFolder: String
    val saveFolder: String
    val downloadFolderHint: String
    val grantStorageAccess: String
    val storagePermissionNeeded: String
    val startingEpisode: String
    val episodeStarted: String
    val selectMode: String
    val deleteSelectedCount: String
    val clearSelection: String
    val deleteFolder: String
    val deleteFolderConfirmTitle: String
    val deleteFolderConfirmBody: String
    val savedFolders: String
    val movieSingular: String
    val episodeSingular: String
    val mediaAll: String
    val mediaAnime: String
    val mediaMovies: String
    val mediaSeries: String
    val playMovie: String
    val resumeMovie: String
    val downloadMovie: String
    val fullMovie: String
    val seasonLabel: String
    // Appearance & Themes
    val appearanceThemes: String
    val chooseThemeDesc: String
    val liquidGlassTitle: String
    val liquidGlassHint: String
    val launcherIconFollowsThemeTitle: String
    val launcherIconFollowsThemeHint: String
    val settingsPrivacy: String
    val privacyFriendsTitle: String
    val privacyFriendsHint: String
    val privacyLockProfileTitle: String
    val privacyLockProfileHint: String
    val privacyProfileLockedBadge: String
    val privacyVisible: String
    val privacyHidden: String
    val privacyShowAll: String
    val privacyHideAll: String
    val themeObsidian: String
    val themeCrimson: String
    val themeCyan: String
    val themePurple: String
    val themeGold: String
    val themeEmerald: String
    val viewGrid: String
    val viewDeck: String
    val viewList: String
    val searching: String
    val searchingHint: String
    val selected: String
    // Friends & Recommendations (No Chat)
    val friendsAndInbox: String
    val inboxTab: String
    val friendsTab: String
    val sentYou: String
    val markAllRead: String
    val emptyInbox: String
    val addToList: String
    val addFriendHint: String
    val sendRequest: String
    val pendingRequests: String
    val outgoingRequests: String
    val acceptedFriends: String
    val accept: String
    val decline: String
    val removeFriend: String
    val removeFriendConfirmTitle: String
    val removeFriendConfirmBody: String
    val noFriendsYet: String
    val viewLibrary: String
    val backToFriends: String
    val loadingFriendLibrary: String
    val friendEmptyList: String
    val friendNoLists: String
    val friendNoCollections: String
    val shareWithFriends: String
    val shareSelectFriends: String
    val shareNoteHint: String
    val sendRecommendation: String
    val noAcceptedFriendsToShare: String
    // Prominent Auto-Update & Broadcasts
    val whatsNew: String
    val announcement: String
    val gotIt: String
    val adminBroadcastsTitle: String
    val adminBroadcastsDesc: String
    val broadcastTitleHint: String
    val broadcastBodyHint: String
    val broadcastActionLabelHint: String
    val broadcastActionUrlHint: String
    val publishBroadcast: String
    val deactivateBroadcast: String
    val activeBroadcastLabel: String
    val noActiveBroadcast: String
    // Watch Party (المشاهدة المشتركة)
    val watchParty: String
    val watchPartyStart: String
    val watchPartyStartAndInvite: String
    val watchPartyCodeAutoHint: String
    val watchPartyOrJoinByCode: String
    val watchPartyLive: String
    val watchPartyRoomCode: String
    val watchPartyCopyCode: String
    val watchPartyCodeCopied: String
    val watchPartyAllowGuestsControl: String
    val watchPartyWaitForMe: String
    val watchPartyHostControlsOnly: String
    val watchPartyInviteFriends: String
    val watchPartySendInvites: String
    val watchPartyMembers: String
    val watchPartyHostBadge: String
    val watchPartyLeaveRoom: String
    val watchPartyEndRoom: String
    val watchPartyInvitesTitle: String
    val watchPartyInvitesYouToWatch: String
    val watchPartyJoinNow: String
    val watchPartyIgnore: String
    val watchPartyJoinByCodeHint: String
    val watchPartyJoinByCodeBtn: String
    val watchPartyNeedOnlineStream: String
    val watchPartyNoFriendsHint: String
    val watchPartyEnded: String
    val watchPartyPingSent: String
    val listWatching: String
    val listCompleted: String
    val listPlanToWatch: String
    val colFavorites: String
    val colBestAnimation: String
    val colPeakAction: String
    // Notifications
    val notificationsTitle: String
    val notifyNewEpisodesTitle: String
    val notifyNewEpisodesHint: String
    val notifyAppUpdatesTitle: String
    val notifyAppUpdatesHint: String
    val notifySocialTitle: String
    val notifySocialHint: String
    val notifNewEpisodeBody: String
    val notifNewEpisodesSummaryTitle: String
    val notifAppUpdateTitle: String
    val notifAppUpdateBodyFallback: String
    val notifChannelNewEpisodesName: String
    val notifChannelNewEpisodesDesc: String
    val notifChannelAppUpdatesName: String
    val notifChannelAppUpdatesDesc: String
    val notifChannelSocialName: String
    val notifChannelSocialDesc: String
    val notifSocialFriendReqTitle: String
    val notifSocialFriendReqBody: String
    val notifSocialFriendAcceptedTitle: String
    val notifSocialFriendAcceptedBody: String
    val notifSocialRecommendTitle: String
    val notifSocialWatchInviteTitle: String
    val notifSocialWatchInviteBody: String
    val notifSocialKindAnime: String
    val notifSocialKindMovie: String
    val notifSocialKindSeries: String
    val socialBannerView: String
    val socialBannerOpen: String
    // Redesigned Settings Groups
    val settingsAccount: String
    val settingsAppearance: String
    val settingsStorageApp: String
    val settingsEditAvatar: String
    val settingsThemeColor: String
    val settingsPlayback: String
    val settingsAdvanced: String
    val settingsAdminTools: String
    // Next Episode Countdown
    val upcomingInYourList: String
    // Watch Stats Card
    val statsTitle: String
    val statsTotalHours: String
    val statsHoursUnit: String
    val statsMediaBreakdown: String
    val statsTotalEpisodes: String
    val statsTopGenres: String
    val statsCompletionRate: String
    val statsCurrentlyWatching: String
    val statsNoData: String
    // Friend Profile
    val friendProfileTitle: String
    val viewProfile: String
    val friendListsSection: String
    val friendCollectionsSection: String
    val tasteMatchTitle: String
    val tasteMatchSharedSuffix: String
    val tasteMatchEmpty: String
    val tasteMatchPreviewToggle: String
    val quickRecommendBtn: String
    val quickRecommendTitle: String
    val quickRecommendEmpty: String
    val backToCollections: String
    val itemsCountLabel: String
    val acceptFriendFirstHint: String
    val friendProfileLockedTitle: String
    val friendProfileLockedSubtitle: String
    // Empty Media Filter Messages
    val emptyFilterAnimeList: String
    val emptyFilterMoviesList: String
    val emptyFilterSeriesList: String
    val emptyFilterAnimeCollection: String
    val emptyFilterMoviesCollection: String
    val emptyFilterSeriesCollection: String
    val emptyFilterCollectionsOverviewAnime: String
    val emptyFilterCollectionsOverviewMovies: String
    val emptyFilterCollectionsOverviewSeries: String
    // Anime Filler Guide & Player Badges
    val fillerBadge: String
    val recapBadge: String
    val canonBadge: String
    val hideFillerLabel: String
    val onlineBadge: String
    val downloadedBadge: String
    // Upgraded Watch Order & Franchise Tree
    val watchOrderTab: String
    val releaseOrderTab: String
    val mainStoryTier: String
    val sideStoriesTier: String
    val watchingNowBadge: String
    val relSideStory: String
    val relSpinOff: String
    val relSummary: String
    val relAlternative: String
    val relCompilation: String
    val relRelated: String
    val fmtOva: String
    val fmtSpecial: String
    val fmtSeries: String
    val formatFilterLabel: String
    val fmtTv: String
    val fmtOna: String
    val fmtExcludeOva: String
    val ovaFilterAll: String
    val ovaFilterMain: String
    val ovaFilterOvas: String
    // Downloads Auto-Clean & Storage Overview
    val autoCleanTitle: String
    val autoCleanDesc: String
    val storageSummaryTitle: String
    val cleanCompletedNow: String
    val autoCleanRemovedToast: String
    val autoCleanNothingToClean: String
    val pinDownloadAction: String
    val pinnedKeepLabel: String
    // Timestamp Bookmarks ("حفظ اللقطات بالثانية")
    val saveMoment: String
    val savedMoments: String
    val savedMomentsEmpty: String
    val momentNoteHint: String
    val editNote: String
    val viewAll: String
    val momentSaved: String
    val momentDeleted: String
    val allTitles: String
    val justNow: String
    val minutesAgo: String
    val hoursAgo: String
    val daysAgo: String
    val saveLabel: String
    val cancelLabel: String
    val developerDebugMode: String
    val developerDebugModeDesc: String
    val subtitlesShort: String
    val sourcesShort: String
    val episodesShort: String
    val moreOptions: String
    val seeAll: String
    val upcomingTitle: String
    val displayAndAudio: String
    val aspectRatioLabel: String
    val audioTrackLabel: String
    val defaultAudioLabel: String
    val pictureInPicture: String
    val settingsAppearanceLanguage: String
    val settingsStorageDownloads: String
    val settingsUpdatesAbout: String
    val accountAndPrivacy: String
    val storageUsedLabel: String
    val nextEpisodeShort: String
    // Night Audio, Clean Frame Capture, Monthly Recap, Smart Rolling Downloads
    val nightAudioMode: String
    val nightAudioModeDesc: String
    val cleanSnapshot: String
    val snapshotSavedToast: String
    val snapshotFailedToast: String
    val shareAction: String
    val monthlyRecapTitle: String
    val monthlyRecapBadge: String
    val monthlyRecapEmpty: String
    val monthlyRecapOpen: String
    val monthlyRecapSaveShare: String
    val monthlyRecapSavedToast: String
    val monthlyRecapFailedToast: String
    val monthlyRecapTopTitles: String
    val monthlyRecapTopGenre: String
    val monthlyRecapStreak: String
    val monthlyRecapDaysUnit: String
    val monthlyRecapCompletedEps: String
    val monthlyRecapCompletedMovies: String
    val monthlyRecapMinutesUnit: String
    val smartRollingTitle: String
    val smartRollingDesc: String
    val smartRollingWifiOnlyTitle: String
    val smartRollingWifiOnlyDesc: String
    val smartRollingBadgeFormat: String
    val smartRollingLowStorage: String

    fun localizeFormatTag(format: String): String = when (format.trim().uppercase()) {
        "TV", "TV_SHORT", "SERIES" -> fmtSeries
        "MOVIE" -> movieSingular
        "OVA", "ONA" -> fmtOva
        "SPECIAL", "TV_SPECIAL" -> fmtSpecial
        else -> format.trim().ifBlank { mediaAnime }
    }

    fun localizeRelationTag(rel: String): String = when (rel.trim().uppercase().replace(' ', '_').replace('-', '_')) {
        "SIDE_STORY" -> relSideStory
        "SPIN_OFF" -> relSpinOff
        "SUMMARY", "RECAP" -> relSummary
        "ALTERNATIVE" -> relAlternative
        "COMPILATION" -> relCompilation
        else -> relRelated
    }

    fun localizeListName(id: String, fallbackName: String): String = when (id) {
        "watching" -> listWatching
        "completed" -> listCompleted
        "plan_to_watch" -> listPlanToWatch
        else -> fallbackName
    }

    fun localizeCollectionName(id: String, fallbackName: String): String = when {
        id == "favorites" && (fallbackName.isBlank() || fallbackName.equals("Favorites", ignoreCase = true) || fallbackName == "favorites") -> colFavorites
        id == "best_animation" && (fallbackName.isBlank() || fallbackName.equals("Best Animation", ignoreCase = true) || fallbackName == "best_animation") -> colBestAnimation
        id == "peak_action" && (fallbackName.isBlank() || fallbackName.equals("Peak Action", ignoreCase = true) || fallbackName == "peak_action") -> colPeakAction
        else -> fallbackName
    }
}

object EnglishStrings : AppStrings {
    override val isArabic = false
    override val appName = "E-MA"
    override val whosWatching = "Who's watching?"
    override val syncServer = "Sync Server"
    override val cloudSync = "Cloud Sync"
    override val localProfiles = "Local Profiles"
    override val refreshUsers = "Refresh Users"
    override val connect = "Connect"
    override val close = "Close"
    override val admin = "Admin"
    override val pin4Digit = "4-digit PIN"
    override val enterPinFor = "Enter 4-digit PIN for"
    override val defaultPinHint = "Default Keera PIN: 0000"
    override val back = "Back"
    override val logIn = "Log In"
    override val clear = "Clr"
    override val verifyingPin = "Verifying 4-digit PIN..."
    override val syncingProfile = "Syncing your lists, collections & watch history..."
    override val welcomeBack = "Welcome back,"
    override val home = "Home"
    override val search = "Search"
    override val navSearch = "Discover"
    override val details = "Details"
    override val lists = "Lists"
    override val collections = "Collections"
    override val downloads = "Downloads"
    override val schedule = "Schedule"
    override val usersAdmin = "Users & Admin"
    override val settings = "Settings"
    override val profile = "Profile"
    override val switchUser = "Log Out"
    override val syncNow = "Sync"
    override val searchPlaceholder = "Search anime, movies, or series..."
    override val continueWatching = "Continue Watching"
    override val refresh = "Refresh"
    override val clearHistory = "Clear History"
    override val browseAnime = "Browse Anime"
    override val emptyCwDesc = "Watch an episode and your exact progress will appear here, synced across all your devices."
    override val latestEpisodes = "Latest Episodes"
    override val latestEpisodesEmpty = "No new episodes for your lists yet."
    override val playNext = "Play Next"
    override val playEp = "Play Ep"
    override val resumeEp = "Resume Ep"
    override val info = "Info"
    override val removeFromCwTitle = "Remove from Continue Watching?"
    override val removeFromCwBody = "This clears your resume position for this show while keeping Latest Episodes tracking active."
    override val remove = "Remove"
    override val cancel = "Cancel"
    override val caughtUp = "Caught up"
    override val watched = "Watched"
    override val epWatchedBadge = "✓ Watched"
    override val epResumeLabel = "Resume"
    override val nextUp = "Next Up"
    override val markAsWatched = "Mark as Watched"
    override val markAsUnwatched = "Mark as Unwatched"
    override val markAllPreviousAsWatched = "Mark All Previous as Watched"
    override val latest = "Latest"
    override val leftMin = "m left"
    override val latestReleases = "Latest Releases"
    override val airingNow = "AIRING NOW"
    override val trendingWorldwide = "Trending Worldwide"
    override val globalCharts = "GLOBAL CHARTS"
    override val topRated = "Top Rated"
    override val allTimeClassics = "ALL-TIME CLASSICS"
    override val showAll = "Show All"
    override val loadMore = "Load More"
    override val openDetails = "Open Details"
    override val searchResults = "Search Results"
    override val noResults = "No matching titles found."
    override val filterBtn = "Filter"
    override val filtersTitle = "Search Filters"
    override val genresLabel = "Genres"
    override val sortLabel = "Sort by"
    override val sortPopular = "Most Popular"
    override val sortTopRated = "Top Rated"
    override val sortNewest = "Newest"
    override val sortRelevance = "Relevance"
    override val releaseYearLabel = "Release Year"
    override val yearAny = "All"
    override val yearBefore2010 = "Before 2010"
    override val customYearHint = "Custom year (e.g. 2018)"
    override val statusLabel = "Status"
    override val statusOngoing = "Ongoing"
    override val statusCompleted = "Completed"
    override val minRatingLabel = "Minimum Rating"
    override val resetFilters = "Reset All"
    override val applyFilters = "Apply"
    override val clearFiltersSearchTitleOnly = "Clear filters & search by title only"
    override val noResultsFound = "No results found"
    override val discoverResults = "Filtered Discover"
    override val matchScore = "% Match"
    override val episodes = "Episodes"
    override val episodeShort = "Ep"
    override val seasonsMovies = "Seasons & Movies"
    override val currentlyViewing = "Currently viewing"
    override val viewing = "Viewing"
    override val readMore = "Read more"
    override val showLess = "Show less"
    override val statusList = "Status List"
    override val batchRange = "Batch / Range"
    override val downloadSeason = "Download Season"
    override val selectMultiple = "Select Multiple"
    override val selectAll = "Select All"
    override val downloadSelected = "Download Selected"
    override val filterEpHint = "Filter ep #..."
    override val rangeHint = "e.g. 1-5 or -1"
    override val playRange = "Play Range"
    override val downloadRange = "Download Range"
    override val offlineReady = "Offline Ready"
    override val downloading = "Downloading"
    override val play = "Play"
    override val createCustomList = "Create Custom List"
    override val createCollection = "Create Collection"
    override val newNameHint = "New name..."
    override val create = "Create"
    override val rename = "Rename"
    override val delete = "Delete"
    override val confirmDelete = "Confirm Delete"
    override val moveTo = "Move to..."
    override val removeFromLists = "Remove from Lists"
    override val emptyList = "No anime in this list yet."
    override val prevEp = "Prev Ep"
    override val nextEp = "Next Ep"
    override val replay = "Replay"
    override val download = "Download"
    override val skipIntro = "Skip Intro"
    override val skipRecap = "Skip Recap"
    override val skipOutro = "Skip Outro"
    override val liveCaptionSync = "Live Caption Sync"
    override val changeSourceQuality = "Change Source / Quality"
    override val switchServer = "Switch Server"
    override val active = "Active"
    override val switchPlay = "Switch & Play"
    override val streamDebugInspector = "Stream Debug Inspector"
    override val copyReport = "Copy Report"
    override val copyStreamUrl = "Copy Stream URL"
    override val subNativeAr = "AR Native"
    override val subAutoAr = "EN → AR Auto"
    override val noArabicSub = "No Arabic Sub"
    override val loadingSubs = "Loading AR Subs..."
    override val controls = "Controls"
    override val tryingAltSource = "Trying alternative source..."
    override val movieNoWorkingSources = "No working playback sources are available for this movie right now. Please try again later."
    override val episodeNoWorkingSources = "No working playback sources are available right now. Please try again later."
    override val retryPlayback = "Retry"
    override val activeDownloads = "Active Downloads"
    override val savedOnDevice = "Saved on Device"
    override val scanFolder = "Scan Folder"
    override val dismissFailed = "Dismiss Failed"
    override val queued = "Queued"
    override val merging = "Merging..."
    override val paused = "Paused"
    override val failed = "Paused / Failed (Tap to Retry)"
    override val pause = "Pause"
    override val resume = "Resume"
    override val retry = "Retry"
    override val selectQualityTitle = "Select Download Quality"
    override val probingStreams = "Probing streams & estimating full episode sizes..."
    override val startDownload = "Start Download"
    override val estimatedSize = "Estimated full size"
    override val perEpisode = "per episode"
    override val totalBatch = "total"
    override val noSavedDownloads = "No episodes saved on this device yet."
    override val releaseCountdown = "Release Countdown"
    override val checkCountdown = "Check Countdown"
    override val scheduleHint = "Search anime release schedule..."
    override val nextSub = "Next Sub"
    override val nextDub = "Next Dub"
    override val myProfile = "My Profile"
    override val uploadPhoto = "Upload Photo"
    override val resetInitials = "Reset to Initials"
    override val builtinAvatars = "Built-in Profile Photos"
    override val addNewUser = "Add New User"
    override val userNameHint = "User name"
    override val addUser = "Add User"
    override val usersDirectory = "Users Directory"
    override val filterUsersHint = "Filter users..."
    override val saveName = "Save Name"
    override val newPinHint = "New 4-digit PIN"
    override val setPin = "Set PIN"
    override val photo = "Photo"
    override val pushUsersToServer = "Push Users to Server"
    override val syncMyProfileNow = "Sync My Profile Now"
    override val saveAndConnect = "Save & Connect"
    override val changePasswordTitle = "Change Password (4-Digit PIN)"
    override val currentPinHint = "Current 4-digit PIN"
    override val confirmPinHint = "Confirm new PIN"
    override val updatePassword = "Update Password"
    override val pinMismatchError = "New PIN and confirmation do not match"
    override val syncServerUrl = "Sync Server URL"
    override val cloudSyncDesc = "Sync is automatic across devices. Only the admin can edit the sync server URL."
    override val playbackScraperSettings = "Playback & Scraper Settings"
    override val appLanguage = "App Language"
    override val audioMode = "Audio Mode"
    override val videoQuality = "Video Quality"
    override val miruroBaseUrl = "Miruro Base URL"
    override val exactTitleMatch = "Exact title match"
    override val aniSkipOption = "Ani-Skip (intro / outro skip buttons)"
    override val captionTiming = "Caption Timing"
    override val automaticRecommended = "Automatic (Recommended)"
    override val manualDefaultOffset = "Manual Default Offset"
    override val subtitleFontSize = "Arabic Subtitle Font Size"
    override val saveSettings = "Save Settings"
    override val arabicSubEngineTitle = "Built-in Arabic Subtitle Engine (ANI-SUB-AR)"
    override val arabicSubEngineDesc = "Pre-configured priority chain: Native Stream Arabic → SubDL → SubSource → Automatic Google GTX Arabic Translation with Cue-Grid Auto-Sync & RTL shaping."
    override val offlineSubTranslator = "Offline Tool — Translate Local Subtitle File"
    override val pickSubtitleFile = "Pick .srt / .vtt / .ass File"
    override val translateToArabic = "Translate File to Arabic"
    override val dismiss = "Dismiss"
    override val subtitleSettings = "Subtitle Settings"
    override val subtitlesEnabled = "Show Subtitles"
    override val subtitleBackground = "Subtitle Background Box"
    override val subtitleBgOpacity = "Background Opacity"
    override val subtitleTextColor = "Text Color"
    override val subtitleOutline = "Black Text Outline"
    override val subtitleBold = "Bold Text"
    override val subtitlePosition = "Bottom Position"
    override val subtitlePreviewSample = "مرحباً بك في E-MA — معاينة الترجمة"
    override val resetSubtitleDefaults = "Reset Defaults"
    override val changeSubtitle = "Change Arabic Subtitle"
    override val refreshSubtitle = "Re-fetch Subtitle"
    override val loadingSubOptions = "Searching Arabic subtitles..."
    override val noSubOptions = "No Arabic subtitles found for this title."
    override val applySub = "Apply"
    override val useAutoEnAr = "EN → AR Auto"
    override val screenLocked = "Screen Locked"
    override val tapToUnlock = "Tap lock icon to unlock"
    override val aspectFit = "Fit"
    override val aspectZoom = "Crop / Zoom"
    override val aspectStretch = "Stretch"
    override val brightness = "Brightness"
    override val volume = "Volume"
    override val playbackSpeed = "Playback Speed"
    override val pressBackAgainToExit = "Press back again to exit"
    override val signInTitle = "Sign In to E-MA"
    override val signInSubtitle = "Enter your username and 4-digit password to load your lists, collections, and watch progress."
    override val usernameLabel = "Username"
    override val usernameHint = "Enter your username"
    override val passwordLabel = "Password"
    override val passwordHint = "4-digit password"
    override val rememberMe = "Keep me logged in"
    override val signIn = "Sign In"
    override val signingIn = "Signing in..."
    override val invalidCredentials = "Invalid username or password."
    override val sessionExpired = "Your session expired or password was changed. Please sign in again."
    override val logOut = "Log Out"
    override val updateAvailable = "Update Available"
    override val updateNow = "Update Now"
    override val updateLater = "Later"
    override val downloadingUpdate = "Downloading update..."
    override val installingUpdate = "Opening installer..."
    override val checkForUpdates = "Check for Updates"
    override val checkingUpdates = "Checking..."
    override val upToDate = "You are on the latest version."
    override val retryUpdate = "Retry"
    override val allowInstallUnknownApps = "Allow 'Install unknown apps' for E-MA, then return to complete the update."
    override val downloadDirectory = "Download Folder"
    override val browseFolder = "Browse"
    override val resetDefaultFolder = "Default (Downloads/E-MA)"
    override val saveFolder = "Save Path"
    override val downloadFolderHint = "Anyone can edit where episodes are saved. Default creates an E-MA folder inside Downloads."
    override val grantStorageAccess = "Grant Folder Access"
    override val storagePermissionNeeded = "Allow file storage access so E-MA can save episodes to the Downloads or custom folder."
    override val startingEpisode = "Starting Ep"
    override val episodeStarted = "Episode Started"
    override val selectMode = "Select"
    override val deleteSelectedCount = "Delete Selected"
    override val clearSelection = "Clear"
    override val deleteFolder = "Delete Folder"
    override val deleteFolderConfirmTitle = "Delete Folder?"
    override val deleteFolderConfirmBody = "This will permanently delete the folder and all downloaded files inside it from disk."
    override val savedFolders = "Saved Folders"
    override val movieSingular = "Movie"
    override val episodeSingular = "Episode"
    override val mediaAll = "All"
    override val mediaAnime = "Anime"
    override val mediaMovies = "Movies"
    override val mediaSeries = "Series"
    override val playMovie = "Play Movie"
    override val resumeMovie = "Resume Movie"
    override val downloadMovie = "Download Movie"
    override val fullMovie = "Full Movie"
    override val seasonLabel = "Season"
    override val appearanceThemes = "Appearance & Themes"
    override val chooseThemeDesc = "Choose your accent color & dynamic E-MA logo."
    override val liquidGlassTitle = "Liquid Glass Effects"
    override val liquidGlassHint = "Translucent layered glass surfaces tinted by your active color theme."
    override val launcherIconFollowsThemeTitle = "Match App Icon to Theme"
    override val launcherIconFollowsThemeHint = "Note: your launcher may remove the home screen shortcut when switching icons; it remains in your app drawer."
    override val settingsPrivacy = "Privacy"
    override val privacyFriendsTitle = "Friend Library Visibility"
    override val privacyFriendsHint = "Choose which lists and collections appear to your friends."
    override val privacyLockProfileTitle = "Lock Profile (Hide from Friends)"
    override val privacyLockProfileHint = "When enabled, even accepted friends cannot view your stats, lists, or collections."
    override val privacyProfileLockedBadge = "Profile Locked"
    override val privacyVisible = "Visible"
    override val privacyHidden = "Private"
    override val privacyShowAll = "Show All"
    override val privacyHideAll = "Hide All"
    override val themeObsidian = "Obsidian Black"
    override val themeCrimson = "Crimson"
    override val themeCyan = "Cyan"
    override val themePurple = "Phantom Purple"
    override val themeGold = "Cinema Gold"
    override val themeEmerald = "Emerald"
    override val viewGrid = "Grid"
    override val viewDeck = "Deck"
    override val viewList = "List"
    override val searching = "Searching..."
    override val searchingHint = "Finding matching anime, movies & series..."
    override val selected = "Selected"
    override val friendsAndInbox = "Friends & Inbox"
    override val inboxTab = "Inbox"
    override val friendsTab = "Friends"
    override val sentYou = "sent you"
    override val markAllRead = "Mark all read"
    override val emptyInbox = "No recommendations yet. Add friends to share anime, series, and movies."
    override val addToList = "Add to List"
    override val addFriendHint = "Enter friend username..."
    override val sendRequest = "Send Request"
    override val pendingRequests = "Pending Requests"
    override val outgoingRequests = "Sent Requests"
    override val acceptedFriends = "Friends"
    override val accept = "Accept"
    override val decline = "Decline"
    override val removeFriend = "Remove"
    override val removeFriendConfirmTitle = "Remove Friend?"
    override val removeFriendConfirmBody = "They will no longer be able to send you recommendations."
    override val noFriendsYet = "No friends added yet."
    override val viewLibrary = "Lists & Collections"
    override val backToFriends = "Back to Friends"
    override val loadingFriendLibrary = "Loading friend's lists & collections..."
    override val friendEmptyList = "This list is empty."
    override val friendNoLists = "No lists shared with friends."
    override val friendNoCollections = "No collections yet."
    override val shareWithFriends = "Recommend to Friends"
    override val shareSelectFriends = "Select one or more friends"
    override val shareNoteHint = "Optional note (max 80 chars)..."
    override val sendRecommendation = "Send"
    override val noAcceptedFriendsToShare = "Add friends in Friends & Inbox first to share recommendations."
    override val whatsNew = "What's New"
    override val announcement = "Announcement"
    override val gotIt = "Got It"
    override val adminBroadcastsTitle = "Admin Broadcasts"
    override val adminBroadcastsDesc = "Publish a global popup announcement shown once per user on app launch."
    override val broadcastTitleHint = "Announcement title..."
    override val broadcastBodyHint = "Message body..."
    override val broadcastActionLabelHint = "Optional button label (e.g. Open Link)"
    override val broadcastActionUrlHint = "Optional action URL (https://...)"
    override val publishBroadcast = "Publish Broadcast"
    override val deactivateBroadcast = "Deactivate Current"
    override val activeBroadcastLabel = "Active Broadcast"
    override val noActiveBroadcast = "No active broadcast right now."
    override val watchParty = "مشاهدة مشتركة"
    override val watchPartyStart = "Start Watch Party"
    override val watchPartyStartAndInvite = "Start & Send Invites"
    override val watchPartyCodeAutoHint = "A shareable room code will be generated automatically when playback starts."
    override val watchPartyOrJoinByCode = "Or join a room by code"
    override val watchPartyLive = "Watch Party Live"
    override val watchPartyRoomCode = "Room Code"
    override val watchPartyCopyCode = "Copy Code"
    override val watchPartyCodeCopied = "Room code copied"
    override val watchPartyAllowGuestsControl = "السماح للأصدقاء بالتحكم"
    override val watchPartyWaitForMe = "انتظروني"
    override val watchPartyHostControlsOnly = "Synced to host playback"
    override val watchPartyInviteFriends = "Invite Friends (up to 10)"
    override val watchPartySendInvites = "Send Invite"
    override val watchPartyMembers = "Connected"
    override val watchPartyHostBadge = "Host"
    override val watchPartyLeaveRoom = "Leave Room"
    override val watchPartyEndRoom = "End Watch Party"
    override val watchPartyInvitesTitle = "Watch Party Invites"
    override val watchPartyInvitesYouToWatch = "يدعوك لمشاهدة"
    override val watchPartyJoinNow = "انضمام الآن"
    override val watchPartyIgnore = "تجاهل"
    override val watchPartyJoinByCodeHint = "Enter room code (e.g. A7K9P2)"
    override val watchPartyJoinByCodeBtn = "Join"
    override val watchPartyNeedOnlineStream = "Watch Party requires an online stream."
    override val watchPartyNoFriendsHint = "Add accepted friends first, or share the room code above."
    override val watchPartyEnded = "Watch Party ended."
    override val watchPartyPingSent = "Sent «انتظروني» alert to host."
    override val listWatching = "Watching"
    override val listCompleted = "Completed"
    override val listPlanToWatch = "Plan to Watch"
    override val colFavorites = "Favorites"
    override val colBestAnimation = "Best Animation"
    override val colPeakAction = "Peak Action"
    override val notificationsTitle = "Notifications"
    override val notifyNewEpisodesTitle = "New Episode Alerts"
    override val notifyNewEpisodesHint = "Notify when a new episode appears in your personal Latest Episodes"
    override val notifyAppUpdatesTitle = "App Update Alerts"
    override val notifyAppUpdatesHint = "Notify when a new version of E-MA is released"
    override val notifySocialTitle = "Friends & Social Alerts"
    override val notifySocialHint = "Notify for friend requests, recommendations, and Watch Party invites"
    override val notifNewEpisodeBody = "Episode %s is now available"
    override val notifNewEpisodesSummaryTitle = "%d new episodes available"
    override val notifAppUpdateTitle = "E-MA Update Available (v%s)"
    override val notifAppUpdateBodyFallback = "Tap to download and install the latest version."
    override val notifChannelNewEpisodesName = "New Episodes"
    override val notifChannelNewEpisodesDesc = "Alerts for new episodes in your personal Latest Episodes list"
    override val notifChannelAppUpdatesName = "App Updates"
    override val notifChannelAppUpdatesDesc = "Alerts when a new E-MA APK release is available"
    override val notifChannelSocialName = "Friends & Social"
    override val notifChannelSocialDesc = "Friend requests, recommendations, and Watch Party invites"
    override val notifSocialFriendReqTitle = "New Friend Request"
    override val notifSocialFriendReqBody = "%s sent you a friend request"
    override val notifSocialFriendAcceptedTitle = "Friend Request Accepted"
    override val notifSocialFriendAcceptedBody = "%s accepted your friend request"
    override val notifSocialRecommendTitle = "%1\$s recommended %2\$s"
    override val notifSocialWatchInviteTitle = "Watch Party Invite"
    override val notifSocialWatchInviteBody = "%1\$s invited you to watch %2\$s"
    override val notifSocialKindAnime = "an anime"
    override val notifSocialKindMovie = "a movie"
    override val notifSocialKindSeries = "a series"
    override val socialBannerView = "View"
    override val socialBannerOpen = "Open"
    override val settingsAccount = "Account"
    override val settingsAppearance = "Appearance"
    override val settingsStorageApp = "Storage & Updates"
    override val settingsEditAvatar = "Profile Picture"
    override val settingsThemeColor = "Theme"
    override val settingsPlayback = "Playback"
    override val settingsAdvanced = "Advanced"
    override val settingsAdminTools = "Admin Tools"
    override val upcomingInYourList = "Upcoming in Your List"
    override val statsTitle = "Watch Stats"
    override val statsTotalHours = "Total Watch Hours"
    override val statsHoursUnit = "hrs"
    override val statsMediaBreakdown = "Titles Tracked"
    override val statsTotalEpisodes = "Episodes Watched"
    override val statsTopGenres = "Top 3 Genres"
    override val statsCompletionRate = "Completion Rate"
    override val statsCurrentlyWatching = "Currently Watching"
    override val statsNoData = "Start watching or adding titles to see your stats."
    override val friendProfileTitle = "Friend Profile"
    override val viewProfile = "Profile"
    override val friendListsSection = "Lists"
    override val friendCollectionsSection = "Collections"
    override val tasteMatchTitle = "Taste Match"
    override val tasteMatchSharedSuffix = "shared titles"
    override val tasteMatchEmpty = "No shared titles yet"
    override val tasteMatchPreviewToggle = "Shared Titles"
    override val quickRecommendBtn = "Recommend"
    override val quickRecommendTitle = "Send Recommendation"
    override val quickRecommendEmpty = "Add titles to your library or history first to recommend."
    override val backToCollections = "All Collections"
    override val itemsCountLabel = "titles"
    override val acceptFriendFirstHint = "Accept friend request first to view profile."
    override val friendProfileLockedTitle = "This profile is locked"
    override val friendProfileLockedSubtitle = "This profile is private — stats, lists, and collections are hidden."
    override val emptyFilterAnimeList = "No anime in this list."
    override val emptyFilterMoviesList = "No movies in this list."
    override val emptyFilterSeriesList = "No series in this list."
    override val emptyFilterAnimeCollection = "No anime in this collection."
    override val emptyFilterMoviesCollection = "No movies in this collection."
    override val emptyFilterSeriesCollection = "No series in this collection."
    override val emptyFilterCollectionsOverviewAnime = "No collections contain anime."
    override val emptyFilterCollectionsOverviewMovies = "No collections contain movies."
    override val emptyFilterCollectionsOverviewSeries = "No collections contain series."
    override val fillerBadge = "Filler"
    override val recapBadge = "Recap"
    override val canonBadge = "Canon"
    override val hideFillerLabel = "Hide Filler"
    override val onlineBadge = "ONLINE"
    override val downloadedBadge = "DOWNLOADED"
    override val watchOrderTab = "Watch Order"
    override val releaseOrderTab = "Release Order"
    override val mainStoryTier = "Main Story"
    override val sideStoriesTier = "Side Stories & Recaps"
    override val watchingNowBadge = "Watching Now"
    override val relSideStory = "Side Story"
    override val relSpinOff = "Spin-Off"
    override val relSummary = "Summary"
    override val relAlternative = "Alternative"
    override val relCompilation = "Compilation"
    override val relRelated = "Related"
    override val fmtOva = "OVA"
    override val fmtSpecial = "Special"
    override val fmtSeries = "Series"
    override val formatFilterLabel = "Format / OVAs"
    override val fmtTv = "TV Series"
    override val fmtOna = "ONA"
    override val fmtExcludeOva = "Hide OVAs"
    override val ovaFilterAll = "All"
    override val ovaFilterMain = "Main Story"
    override val ovaFilterOvas = "OVAs & Specials"
    override val autoCleanTitle = "Auto-Clean Downloads"
    override val autoCleanDesc = "Automatically delete downloaded episodes once watched past 90% and unopened for 24 hours."
    override val storageSummaryTitle = "Offline Storage"
    override val cleanCompletedNow = "Clean Watched Now"
    override val autoCleanRemovedToast = "Cleaned %d watched downloads"
    override val autoCleanNothingToClean = "No completed unpinned downloads to clean"
    override val pinDownloadAction = "Pin / Keep"
    override val pinnedKeepLabel = "Pinned"
    override val saveMoment = "Save Moment"
    override val savedMoments = "Saved Moments"
    override val savedMomentsEmpty = "Tap the bookmark icon while watching to save your favorite moments."
    override val momentNoteHint = "Optional note (e.g. Battle starts...)"
    override val editNote = "Edit Note"
    override val viewAll = "View All"
    override val momentSaved = "Moment saved"
    override val momentDeleted = "Moment deleted"
    override val allTitles = "All"
    override val justNow = "Just now"
    override val minutesAgo = "%dm ago"
    override val hoursAgo = "%dh ago"
    override val daysAgo = "%dd ago"
    override val saveLabel = "Save"
    override val cancelLabel = "Cancel"
    override val developerDebugMode = "Developer / Debug Mode"
    override val developerDebugModeDesc = "Show Stream Debug Inspector on the Watch screen"
    override val subtitlesShort = "Subtitles"
    override val sourcesShort = "Sources"
    override val episodesShort = "Episodes"
    override val moreOptions = "More"
    override val seeAll = "See All"
    override val upcomingTitle = "Upcoming"
    override val displayAndAudio = "Display & Audio"
    override val aspectRatioLabel = "Aspect Ratio"
    override val audioTrackLabel = "Audio Track"
    override val defaultAudioLabel = "Default"
    override val pictureInPicture = "Picture-in-Picture"
    override val settingsAppearanceLanguage = "Appearance & Language"
    override val settingsStorageDownloads = "Storage & Downloads"
    override val settingsUpdatesAbout = "Updates & About"
    override val accountAndPrivacy = "Account & Privacy"
    override val storageUsedLabel = "Storage Used"
    override val nextEpisodeShort = "Next"
    override val nightAudioMode = "Night Audio Mode"
    override val nightAudioModeDesc = "Boost dialogue clarity & soften loud peaks"
    override val cleanSnapshot = "Clean Snapshot"
    override val snapshotSavedToast = "Snapshot saved to Pictures/E-MA"
    override val snapshotFailedToast = "Could not capture frame"
    override val shareAction = "Share"
    override val monthlyRecapTitle = "Monthly Recap"
    override val monthlyRecapBadge = "E-MA Wrapped"
    override val monthlyRecapEmpty = "No watch activity recorded for this month yet."
    override val monthlyRecapOpen = "View Recap"
    override val monthlyRecapSaveShare = "Save / Share Card"
    override val monthlyRecapSavedToast = "Recap card saved to Pictures/E-MA"
    override val monthlyRecapFailedToast = "Failed to export recap card"
    override val monthlyRecapTopTitles = "Top 3 Most-Watched"
    override val monthlyRecapTopGenre = "Favorite Genre"
    override val monthlyRecapStreak = "Longest Streak"
    override val monthlyRecapDaysUnit = "days"
    override val monthlyRecapCompletedEps = "Completed Eps"
    override val monthlyRecapCompletedMovies = "Movies"
    override val monthlyRecapMinutesUnit = "m"
    override val smartRollingTitle = "Smart Rolling Downloads"
    override val smartRollingDesc = "Replace watched episodes (90% + 24h) with the next unwatched ones without exceeding your per-show count"
    override val smartRollingWifiOnlyTitle = "Wi-Fi Only"
    override val smartRollingWifiOnlyDesc = "Only auto-download next episodes while connected to Wi-Fi"
    override val smartRollingBadgeFormat = "Smart Rolling: %d eps"
    override val smartRollingLowStorage = "Skipped auto-download: free storage below 500 MB"
}

object ArabicStrings : AppStrings {
    override val isArabic = true
    override val appName = "E-MA"
    override val whosWatching = "من يشاهد الآن؟"
    override val syncServer = "خادم المزامنة"
    override val cloudSync = "مزامنة سحابية"
    override val localProfiles = "ملفات محلية"
    override val refreshUsers = "تحديث المستخدمين"
    override val connect = "اتصال"
    override val close = "إغلاق"
    override val admin = "مشرف"
    override val pin4Digit = "رمز PIN من 4 أرقام"
    override val enterPinFor = "أدخل رمز PIN المكون من 4 أرقام لـ"
    override val defaultPinHint = "الرمز الافتراضي لـ Keera هو: 0000"
    override val back = "رجوع"
    override val logIn = "تسجيل الدخول"
    override val clear = "مسح"
    override val verifyingPin = "جارٍ التحقق من الرمز..."
    override val syncingProfile = "جارٍ مزامنة قوائمك ومجموعاتك وسجل المشاهدة..."
    override val welcomeBack = "مرحباً بعودتك،"
    override val home = "الرئيسية"
    override val search = "البحث والاستكشاف"
    override val navSearch = "البحث"
    override val details = "التفاصيل"
    override val lists = "قوائمي"
    override val collections = "المجموعات"
    override val downloads = "التنزيلات"
    override val schedule = "الجدول"
    override val usersAdmin = "المستخدمون والإدارة"
    override val settings = "الإعدادات"
    override val profile = "الملف الشخصي"
    override val switchUser = "تسجيل الخروج"
    override val syncNow = "مزامنة"
    override val searchPlaceholder = "ابحث عن أنمي، أفلام، أو مسلسلات..."
    override val continueWatching = "متابعة المشاهدة"
    override val refresh = "تحديث"
    override val clearHistory = "مسح السجل"
    override val browseAnime = "تصفح الأنمي"
    override val emptyCwDesc = "شاهد أي حلقة وسيظهر تقدمك الدقيق هنا مع المزامنة التلقائية عبر جميع أجهزتك."
    override val latestEpisodes = "أحدث الحلقات"
    override val latestEpisodesEmpty = "لا توجد حلقات جديدة لقوائمك بعد."
    override val playNext = "الحلقة التالية"
    override val playEp = "تشغيل حلقة"
    override val resumeEp = "استئناف حلقة"
    override val info = "التفاصيل"
    override val removeFromCwTitle = "إزالة من متابعة المشاهدة؟"
    override val removeFromCwBody = "سيتم مسح موضع الاستئناف لهذا الأنمي مع إبقاء تتبع أحدث الحلقات مفعلاً."
    override val remove = "إزالة"
    override val cancel = "إلغاء"
    override val caughtUp = "مكتمل حتى الآن"
    override val watched = "شاهدت"
    override val epWatchedBadge = "✓ تمت المشاهدة"
    override val epResumeLabel = "استكمال"
    override val nextUp = "التالي"
    override val markAsWatched = "تحديد كتمت المشاهدة"
    override val markAsUnwatched = "تحديد كغير مشاهدة"
    override val markAllPreviousAsWatched = "تحديد جميع السابق كتمت المشاهدة"
    override val latest = "الأحدث"
    override val leftMin = "د متبقية"
    override val latestReleases = "أحدث الإصدارات"
    override val airingNow = "يُعرض الآن"
    override val trendingWorldwide = "الرائج عالمياً"
    override val globalCharts = "الأكثر تداولاً"
    override val topRated = "الأعلى تقييماً"
    override val allTimeClassics = "أفضل الأعمال"
    override val showAll = "عرض الكل"
    override val loadMore = "تحميل المزيد"
    override val openDetails = "فتح التفاصيل"
    override val searchResults = "نتائج البحث"
    override val noResults = "لم يتم العثور على نتائج."
    override val filterBtn = "فلتر"
    override val filtersTitle = "فلاتر البحث والاستكشاف"
    override val genresLabel = "التصنيفات"
    override val sortLabel = "الترتيب"
    override val sortPopular = "الأكثر شعبية"
    override val sortTopRated = "الأعلى تقييماً"
    override val sortNewest = "الأحدث"
    override val sortRelevance = "الأقرب للاسم"
    override val releaseYearLabel = "سنة الإصدار"
    override val yearAny = "الكل"
    override val yearBefore2010 = "قبل 2010"
    override val customYearHint = "سنة مخصصة (مثل 2018)"
    override val statusLabel = "الحالة"
    override val statusOngoing = "مستمر"
    override val statusCompleted = "مكتمل"
    override val minRatingLabel = "التقييم"
    override val resetFilters = "إعادة ضبط"
    override val applyFilters = "تطبيق"
    override val clearFiltersSearchTitleOnly = "مسح الفلاتر والبحث بالاسم فقط"
    override val noResultsFound = "لا توجد نتائج"
    override val discoverResults = "نتائج الاستكشاف"
    override val matchScore = "% تقييم"
    override val episodes = "الحلقات"
    override val episodeShort = "حلقة"
    override val seasonsMovies = "المواسم والأفلام"
    override val currentlyViewing = "المعروض حالياً"
    override val viewing = "معروض"
    override val readMore = "قراءة المزيد"
    override val showLess = "عرض أقل"
    override val statusList = "قائمة الحالة"
    override val batchRange = "نطاق حلقات"
    override val downloadSeason = "تنزيل الموسم"
    override val selectMultiple = "تحديد متعدد"
    override val selectAll = "تحديد الكل"
    override val downloadSelected = "تنزيل المحدد"
    override val filterEpHint = "تصفية رقم الحلقة..."
    override val rangeHint = "مثال: 1-5 أو -1"
    override val playRange = "تشغيل النطاق"
    override val downloadRange = "تنزيل النطاق"
    override val offlineReady = "جاهز بدون إنترنت"
    override val downloading = "جارٍ التنزيل"
    override val play = "تشغيل"
    override val createCustomList = "إنشاء قائمة جديدة"
    override val createCollection = "إنشاء مجموعة جديدة"
    override val newNameHint = "الاسم الجديد..."
    override val create = "إنشاء"
    override val rename = "إعادة تسمية"
    override val delete = "حذف"
    override val confirmDelete = "تأكيد الحذف"
    override val moveTo = "نقل إلى..."
    override val removeFromLists = "إزالة من القوائم"
    override val emptyList = "لا توجد أنميات في هذه القائمة بعد."
    override val prevEp = "السابقة"
    override val nextEp = "التالية"
    override val replay = "إعادة"
    override val download = "تنزيل"
    override val skipIntro = "تخطي المقدمة"
    override val skipRecap = "تخطي الملخص"
    override val skipOutro = "تخطي النهاية"
    override val liveCaptionSync = "مزامنة الترجمة المباشرة"
    override val changeSourceQuality = "تغيير السيرفر / الجودة"
    override val switchServer = "تغيير السيرفر"
    override val active = "نشط"
    override val switchPlay = "تبديل وتشغيل"
    override val streamDebugInspector = "فاحص البث (Debug)"
    override val copyReport = "نسخ التقرير"
    override val copyStreamUrl = "نسخ رابط البث"
    override val subNativeAr = "ترجمة عربية أصلية"
    override val subAutoAr = "ترجمة تلقائية للعربية"
    override val noArabicSub = "لا توجد ترجمة عربية"
    override val loadingSubs = "جارٍ جلب الترجمة..."
    override val controls = "التحكم"
    override val tryingAltSource = "جاري تجربة مصدر بديل..."
    override val movieNoWorkingSources = "لا تتوفر مصادر تشغيل عاملة لهذا الفيلم حالياً، جرّب لاحقاً"
    override val episodeNoWorkingSources = "لا تتوفر مصادر تشغيل عاملة لهذه الحلقة حالياً، جرّب لاحقاً"
    override val retryPlayback = "إعادة المحاولة"
    override val activeDownloads = "التنزيلات النشطة"
    override val savedOnDevice = "المحفوظة على الجهاز"
    override val scanFolder = "فحص المجلد"
    override val dismissFailed = "إزالة الفاشلة"
    override val queued = "في الانتظار"
    override val merging = "جاري الدمج..."
    override val paused = "متوقف مؤقتاً"
    override val failed = "متوقف / فشل (اضغط لإعادة المحاولة)"
    override val pause = "إيقاف مؤقت"
    override val resume = "استئناف"
    override val retry = "إعادة المحاولة"
    override val selectQualityTitle = "اختر جودة التنزيل"
    override val probingStreams = "جارٍ فحص السيرفرات وحساب حجم الحلقة الكامل..."
    override val startDownload = "بدء التنزيل"
    override val estimatedSize = "الحجم الكامل التقريبي"
    override val perEpisode = "لكل حلقة"
    override val totalBatch = "الإجمالي"
    override val noSavedDownloads = "لا توجد حلقات محفوظة على الجهاز بعد."
    override val releaseCountdown = "مواعيد صدور الحلقات"
    override val checkCountdown = "فحص الموعد"
    override val scheduleHint = "ابحث عن موعد صدور أنمي..."
    override val nextSub = "الحلقة القادمة (مترجم)"
    override val nextDub = "الحلقة القادمة (مدبلج)"
    override val myProfile = "ملفي الشخصي"
    override val uploadPhoto = "رفع صورة من الجهاز"
    override val resetInitials = "استعادة الأحرف"
    override val builtinAvatars = "صور الملف الشخصي المدمجة"
    override val addNewUser = "إضافة مستخدم جديد"
    override val userNameHint = "اسم المستخدم"
    override val addUser = "إضافة مستخدم"
    override val usersDirectory = "دليل المستخدمين"
    override val filterUsersHint = "تصفية المستخدمين..."
    override val saveName = "حفظ الاسم"
    override val newPinHint = "رمز PIN جديد (4 أرقام)"
    override val setPin = "تعيين PIN"
    override val photo = "صورة"
    override val pushUsersToServer = "رفع المستخدمين للخادم"
    override val syncMyProfileNow = "مزامنة ملفي الآن"
    override val saveAndConnect = "حفظ واتصال"
    override val changePasswordTitle = "تغيير كلمة المرور (رمز PIN من 4 أرقام)"
    override val currentPinHint = "رمز PIN الحالي (4 أرقام)"
    override val confirmPinHint = "تأكيد رمز PIN الجديد"
    override val updatePassword = "تحديث كلمة المرور"
    override val pinMismatchError = "الرمز الجديد وتأكيده غير متطابقين"
    override val syncServerUrl = "رابط خادم المزامنة"
    override val cloudSyncDesc = "المزامنة تلقائية عبر الأجهزة. المشرف فقط يمكنه تعديل رابط خادم المزامنة."
    override val playbackScraperSettings = "إعدادات التشغيل والمصدر"
    override val appLanguage = "لغة التطبيق"
    override val audioMode = "وضع الصوت"
    override val videoQuality = "جودة الفيديو"
    override val miruroBaseUrl = "رابط خادم Miruro"
    override val exactTitleMatch = "مطابقة تامة للاسم"
    override val aniSkipOption = "تخطي المقدمة والنهاية (Ani-Skip)"
    override val captionTiming = "توقيت الترجمة"
    override val automaticRecommended = "تلقائي (موصى به)"
    override val manualDefaultOffset = "تأخير يدوي افتراضي"
    override val subtitleFontSize = "حجم خط الترجمة العربية"
    override val saveSettings = "حفظ الإعدادات"
    override val arabicSubEngineTitle = "محرك الترجمة العربية المدمج (ANI-SUB-AR)"
    override val arabicSubEngineDesc = "سلسلة أولوية جاهزة تلقائياً: ترجمة عربية أصلية ← SubDL ← SubSource ← ترجمة Google GTX التلقائية مع مزامنة التوقيت التلقائية ودعم RTL."
    override val offlineSubTranslator = "أداة أوفلاين — ترجمة ملف ترجمة محلي"
    override val pickSubtitleFile = "اختر ملف .srt / .vtt / .ass"
    override val translateToArabic = "ترجمة الملف إلى العربية"
    override val dismiss = "إغلاق"
    override val subtitleSettings = "إعدادات الترجمة"
    override val subtitlesEnabled = "إظهار الترجمة"
    override val subtitleBackground = "خلفية للترجمة"
    override val subtitleBgOpacity = "شفافية الخلفية"
    override val subtitleTextColor = "لون النص"
    override val subtitleOutline = "تحديد أسود للنص"
    override val subtitleBold = "خط عريض"
    override val subtitlePosition = "موضع الترجمة السفلي"
    override val subtitlePreviewSample = "مرحباً بك في E-MA — معاينة الترجمة"
    override val resetSubtitleDefaults = "استعادة الافتراضي"
    override val changeSubtitle = "تغيير الترجمة العربية"
    override val refreshSubtitle = "تحديث الترجمة"
    override val loadingSubOptions = "جارٍ البحث عن ترجمات عربية..."
    override val noSubOptions = "لم يتم العثور على ترجمات عربية لهذا العمل."
    override val applySub = "تطبيق"
    override val useAutoEnAr = "ترجمة تلقائية (EN→AR)"
    override val screenLocked = "الشاشة مقفلة"
    override val tapToUnlock = "اضغط على أيقونة القفل للفتح"
    override val aspectFit = "ملائمة"
    override val aspectZoom = "ملء / تكبير"
    override val aspectStretch = "تمديد"
    override val brightness = "السطوع"
    override val volume = "الصوت"
    override val playbackSpeed = "سرعة التشغيل"
    override val pressBackAgainToExit = "اضغط رجوع مرة أخرى للخروج"
    override val signInTitle = "تسجيل الدخول إلى E-MA"
    override val signInSubtitle = "أدخل اسم المستخدم وكلمة المرور المكونة من 4 أرقام للوصول إلى قوائمك ومجموعاتك وسجل المشاهدة."
    override val usernameLabel = "اسم المستخدم"
    override val usernameHint = "أدخل اسم المستخدم"
    override val passwordLabel = "كلمة المرور"
    override val passwordHint = "كلمة المرور (4 أرقام)"
    override val rememberMe = "البقاء قيد تسجيل الدخول"
    override val signIn = "تسجيل الدخول"
    override val signingIn = "جارٍ تسجيل الدخول..."
    override val invalidCredentials = "اسم المستخدم أو كلمة المرور غير صحيحة."
    override val sessionExpired = "انتهت صلاحية الجلسة أو تم تغيير كلمة المرور. يرجى تسجيل الدخول مجدداً."
    override val logOut = "تسجيل الخروج"
    override val updateAvailable = "يتوفر تحديث جديد"
    override val updateNow = "تحديث الآن"
    override val updateLater = "لاحقاً"
    override val downloadingUpdate = "جارٍ تنزيل التحديث..."
    override val installingUpdate = "جارٍ فتح المثبت..."
    override val checkForUpdates = "التحقق من التحديثات"
    override val checkingUpdates = "جارٍ الفحص..."
    override val upToDate = "أنت تستخدم أحدث إصدار."
    override val retryUpdate = "إعادة المحاولة"
    override val allowInstallUnknownApps = "فعّل خيار 'التثبيت من هذا المصدر' لـ E-MA ثم ارجع لإكمال التحديث."
    override val downloadDirectory = "مجلد التنزيلات"
    override val browseFolder = "تصفح"
    override val resetDefaultFolder = "الافتراضي (Downloads/E-MA)"
    override val saveFolder = "حفظ المسار"
    override val downloadFolderHint = "يمكن لأي مستخدم تعديل مسار حفظ الحلقات. الافتراضي ينشئ مجلد E-MA داخل مجلد التنزيلات."
    override val grantStorageAccess = "منح صلاحية التخزين"
    override val storagePermissionNeeded = "امنح صلاحية الوصول للملفات ليتمكن E-MA من الحفظ في مجلد التنزيلات أو المجلد المختار."
    override val startingEpisode = "جارٍ تشغيل الحلقة"
    override val episodeStarted = "بدأت الحلقة"
    override val selectMode = "تحديد"
    override val deleteSelectedCount = "حذف المحدد"
    override val clearSelection = "إلغاء التحديد"
    override val deleteFolder = "حذف المجلد"
    override val deleteFolderConfirmTitle = "حذف المجلد؟"
    override val deleteFolderConfirmBody = "سيتم حذف المجلد وجميع الملفات التي بداخله نهائياً من الجهاز."
    override val savedFolders = "المجلدات المحفوظة"
    override val movieSingular = "فيلم"
    override val episodeSingular = "حلقة"
    override val mediaAll = "الكل"
    override val mediaAnime = "أنمي"
    override val mediaMovies = "أفلام"
    override val mediaSeries = "مسلسلات"
    override val playMovie = "تشغيل الفيلم"
    override val resumeMovie = "استكمال الفيلم"
    override val downloadMovie = "تنزيل الفيلم"
    override val fullMovie = "الفيلم الكامل"
    override val seasonLabel = "الموسم"
    override val appearanceThemes = "المظهر والثيمات"
    override val chooseThemeDesc = "اختر لون التطبيق وشعار E-MA الديناميكي."
    override val liquidGlassTitle = "تأثيرات الزجاج السائل (Liquid Glass)"
    override val liquidGlassHint = "أسطح زجاجية شفافة متعددة الطبقات تتلون تلقائياً حسب الثيم المختار."
    override val launcherIconFollowsThemeTitle = "تغيير أيقونة التطبيق مع الثيم"
    override val launcherIconFollowsThemeHint = "تنبيه: قد يقوم نظام جهازك بإزالة اختصار التطبيق من الشاشة الرئيسية عند تغيير الأيقونة، وسيبقى موجوداً في قائمة التطبيقات."
    override val settingsPrivacy = "الخصوصية"
    override val privacyFriendsTitle = "ظهور المكتبة للأصدقاء"
    override val privacyFriendsHint = "اختر القوائم والمجموعات التي تظهر لأصدقائك."
    override val privacyLockProfileTitle = "قفل البروفايل (إخفاء عن الأصدقاء)"
    override val privacyLockProfileHint = "عند تفعيل هذا الخيار، لن يتمكن حتى أصدقاؤك من رؤية إحصائياتك أو قوائمك أو كوليكشناتك."
    override val privacyProfileLockedBadge = "البروفايل مقفل"
    override val privacyVisible = "ظاهرة"
    override val privacyHidden = "خاصة"
    override val privacyShowAll = "إظهار الكل"
    override val privacyHideAll = "إخفاء الكل"
    override val themeObsidian = "أسود حالك"
    override val themeCrimson = "أحمر قرمزي"
    override val themeCyan = "سماوي"
    override val themePurple = "بنفسجي"
    override val themeGold = "ذهبي"
    override val themeEmerald = "زمردي"
    override val viewGrid = "شبكة"
    override val viewDeck = "بطاقات"
    override val viewList = "قائمة"
    override val searching = "جاري البحث..."
    override val searchingHint = "جارٍ البحث عن الأنمي والأفلام والمسلسلات..."
    override val selected = "محدد"
    override val friendsAndInbox = "الأصدقاء والوارد"
    override val inboxTab = "الوارد"
    override val friendsTab = "الأصدقاء"
    override val sentYou = "أرسل لك"
    override val markAllRead = "تحديد الكل كمقروء"
    override val emptyInbox = "لا توجد ترشيحات بعد. أضف أصدقاء لمشاركة الأنمي والمسلسلات والأفلام."
    override val addToList = "أضف إلى قائمة"
    override val addFriendHint = "أدخل اسم مستخدم الصديق..."
    override val sendRequest = "إرسال طلب"
    override val pendingRequests = "طلبات الصداقة الواردة"
    override val outgoingRequests = "الطلبات المرسلة"
    override val acceptedFriends = "الأصدقاء"
    override val accept = "قبول"
    override val decline = "رفض"
    override val removeFriend = "إزالة"
    override val removeFriendConfirmTitle = "إزالة الصديق؟"
    override val removeFriendConfirmBody = "لن يتمكن من إرسال ترشيحات جديدة لك بعد الآن."
    override val noFriendsYet = "لا يوجد أصدقاء بعد."
    override val viewLibrary = "القوائم والمجموعات"
    override val backToFriends = "العودة للأصدقاء"
    override val loadingFriendLibrary = "جاري تحميل قوائم ومجموعات الصديق..."
    override val friendEmptyList = "هذه القائمة فارغة."
    override val friendNoLists = "لا توجد قوائم مشاركة مع الأصدقاء."
    override val friendNoCollections = "لا توجد مجموعات بعد."
    override val shareWithFriends = "ترشيح للأصدقاء"
    override val shareSelectFriends = "اختر صديقاً أو أكثر"
    override val shareNoteHint = "ملاحظة اختيارية (بحد أقصى 80 حرفاً)..."
    override val sendRecommendation = "إرسال"
    override val noAcceptedFriendsToShare = "أضف أصدقاء من قسم الأصدقاء والوارد أولاً لمشاركة الترشيحات."
    override val whatsNew = "ما الجديد"
    override val announcement = "إعلان"
    override val gotIt = "حسناً"
    override val adminBroadcastsTitle = "إعلانات المشرف"
    override val adminBroadcastsDesc = "نشر إعلان عام يظهر كنافذة منبثقة مرة واحدة لكل مستخدم عند فتح التطبيق."
    override val broadcastTitleHint = "عنوان الإعلان..."
    override val broadcastBodyHint = "نص الرسالة..."
    override val broadcastActionLabelHint = "نص الزر الاختياري (مثال: فتح الرابط)"
    override val broadcastActionUrlHint = "رابط الزر الاختياري (https://...)"
    override val publishBroadcast = "نشر الإعلان"
    override val deactivateBroadcast = "إيقاف الإعلان الحالي"
    override val activeBroadcastLabel = "الإعلان النشط"
    override val noActiveBroadcast = "لا يوجد إعلان نشط حالياً."
    override val watchParty = "مشاهدة مشتركة"
    override val watchPartyStart = "بدء مشاهدة مشتركة"
    override val watchPartyStartAndInvite = "ابدأ وأرسل الدعوات"
    override val watchPartyCodeAutoHint = "سيتم إنشاء رمز غرفة قابل للمشاركة تلقائياً عند بدء التشغيل."
    override val watchPartyOrJoinByCode = "أو الانضمام لغرفة بالرمز"
    override val watchPartyLive = "مشاهدة مشتركة نشطة"
    override val watchPartyRoomCode = "رمز الغرفة"
    override val watchPartyCopyCode = "نسخ الرمز"
    override val watchPartyCodeCopied = "تم نسخ رمز الغرفة"
    override val watchPartyAllowGuestsControl = "السماح للأصدقاء بالتحكم"
    override val watchPartyWaitForMe = "انتظروني"
    override val watchPartyHostControlsOnly = "متزامن مع تحكم المضيف"
    override val watchPartyInviteFriends = "دعوة الأصدقاء (حتى 10)"
    override val watchPartySendInvites = "إرسال الدعوة"
    override val watchPartyMembers = "المتصلون"
    override val watchPartyHostBadge = "المضيف"
    override val watchPartyLeaveRoom = "مغادرة الغرفة"
    override val watchPartyEndRoom = "إنهاء الغرفة"
    override val watchPartyInvitesTitle = "دعوات المشاهدة المشتركة"
    override val watchPartyInvitesYouToWatch = "يدعوك لمشاهدة"
    override val watchPartyJoinNow = "انضمام الآن"
    override val watchPartyIgnore = "تجاهل"
    override val watchPartyJoinByCodeHint = "أدخل رمز الغرفة (مثال: A7K9P2)"
    override val watchPartyJoinByCodeBtn = "انضمام"
    override val watchPartyNeedOnlineStream = "المشاهدة المشتركة تتطلب بثاً عبر الإنترنت."
    override val watchPartyNoFriendsHint = "أضف أصدقاء أولاً، أو شارك رمز الغرفة أعلاه."
    override val watchPartyEnded = "انتهت جلسة المشاهدة المشتركة."
    override val watchPartyPingSent = "تم إرسال تنبيه «انتظروني» للمضيف."
    override val listWatching = "أشاهدها"
    override val listCompleted = "شاهدتها"
    override val listPlanToWatch = "سأشاهدها"
    override val colFavorites = "المفضلة"
    override val colBestAnimation = "أفضل أنيميشن"
    override val colPeakAction = "أقوى أكشن"
    override val notificationsTitle = "الإشعارات"
    override val notifyNewEpisodesTitle = "تنبيهات الحلقات الجديدة"
    override val notifyNewEpisodesHint = "إرسال إشعار عند توفر حلقة جديدة في أحدث حلقاتك الخاصة"
    override val notifyAppUpdatesTitle = "تنبيهات تحديث التطبيق"
    override val notifyAppUpdatesHint = "إرسال إشعار عند توفر إصدار جديد من E-MA"
    override val notifySocialTitle = "تنبيهات الأصدقاء والنشاط الاجتماعي"
    override val notifySocialHint = "إرسال إشعار عند وصول طلب صداقة أو اقتراح أو دعوة مشاهدة مشتركة"
    override val notifNewEpisodeBody = "الحلقة %s متوفرة الآن"
    override val notifNewEpisodesSummaryTitle = "%d حلقات جديدة متوفرة"
    override val notifAppUpdateTitle = "تحديث جديد لـ E-MA (v%s)"
    override val notifAppUpdateBodyFallback = "اضغط لتنزيل وتثبيت أحدث إصدار."
    override val notifChannelNewEpisodesName = "الحلقات الجديدة"
    override val notifChannelNewEpisodesDesc = "تنبيهات الحلقات الجديدة في قائمة أحدث حلقاتك"
    override val notifChannelAppUpdatesName = "تحديثات التطبيق"
    override val notifChannelAppUpdatesDesc = "تنبيهات توفر إصدار جديد لتطبيق E-MA"
    override val notifChannelSocialName = "الأصدقاء والنشاط الاجتماعي"
    override val notifChannelSocialDesc = "طلبات الصداقة، الاقتراحات، ودعوات المشاهدة المشتركة"
    override val notifSocialFriendReqTitle = "طلب صداقة جديد"
    override val notifSocialFriendReqBody = "أرسل لك %s طلب صداقة"
    override val notifSocialFriendAcceptedTitle = "تم قبول طلب الصداقة"
    override val notifSocialFriendAcceptedBody = "قبل %s طلب الصداقة الخاص بك"
    override val notifSocialRecommendTitle = "اقترح لك %1\$s %2\$s"
    override val notifSocialWatchInviteTitle = "دعوة مشاهدة مشتركة"
    override val notifSocialWatchInviteBody = "يدعوك %1\$s لمشاهدة %2\$s"
    override val notifSocialKindAnime = "أنمي"
    override val notifSocialKindMovie = "فيلماً"
    override val notifSocialKindSeries = "مسلسلاً"
    override val socialBannerView = "عرض"
    override val socialBannerOpen = "فتح"
    override val settingsAccount = "الحساب"
    override val settingsAppearance = "المظهر"
    override val settingsStorageApp = "التخزين والتحديثات"
    override val settingsEditAvatar = "صورة الملف الشخصي"
    override val settingsThemeColor = "السمة"
    override val settingsPlayback = "التشغيل"
    override val settingsAdvanced = "إعدادات متقدمة"
    override val settingsAdminTools = "أدوات المشرف"
    override val upcomingInYourList = "قريباً في قائمتك"
    override val statsTitle = "إحصائيات المشاهدة"
    override val statsTotalHours = "إجمالي ساعات المشاهدة"
    override val statsHoursUnit = "ساعة"
    override val statsMediaBreakdown = "عدد الأعمال"
    override val statsTotalEpisodes = "إجمالي الحلقات المشاهدة"
    override val statsTopGenres = "أكثر 3 تصنيفات متابعة"
    override val statsCompletionRate = "نسبة الإكمال"
    override val statsCurrentlyWatching = "يشاهد حالياً"
    override val statsNoData = "ابدأ المشاهدة أو أضف أعمالاً لقوائمك لعرض الإحصائيات."
    override val friendProfileTitle = "بروفايل الصديق"
    override val viewProfile = "البروفايل"
    override val friendListsSection = "قوائمه"
    override val friendCollectionsSection = "الكوليكشنات"
    override val tasteMatchTitle = "تطابق الذوق"
    override val tasteMatchSharedSuffix = "عمل مشترك"
    override val tasteMatchEmpty = "لا توجد أعمال مشتركة بعد"
    override val tasteMatchPreviewToggle = "الأعمال المشتركة"
    override val quickRecommendBtn = "إرسال توصية"
    override val quickRecommendTitle = "إرسال توصية"
    override val quickRecommendEmpty = "أضف أعمالاً إلى مكتبتك أو سجل المشاهدة أولاً لإرسال توصية."
    override val backToCollections = "كل الكوليكشنات"
    override val itemsCountLabel = "عمل"
    override val acceptFriendFirstHint = "اقبل طلب الصداقة أولاً لعرض الملف الشخصي."
    override val friendProfileLockedTitle = "هذا البروفايل مقفل"
    override val friendProfileLockedSubtitle = "هذا الملف الشخصي خاص ولا يمكن عرض إحصائياته أو قوائمه أو كوليكشناته."
    override val emptyFilterAnimeList = "لا يوجد أنمي في هذه القائمة."
    override val emptyFilterMoviesList = "لا توجد أفلام في هذه القائمة."
    override val emptyFilterSeriesList = "لا توجد مسلسلات في هذه القائمة."
    override val emptyFilterAnimeCollection = "لا يوجد أنمي في هذا الكوليكشن."
    override val emptyFilterMoviesCollection = "لا توجد أفلام في هذا الكوليكشن."
    override val emptyFilterSeriesCollection = "لا توجد مسلسلات في هذا الكوليكشن."
    override val emptyFilterCollectionsOverviewAnime = "لا توجد كوليكشنات تحتوي على أنمي."
    override val emptyFilterCollectionsOverviewMovies = "لا توجد كوليكشنات تحتوي على أفلام."
    override val emptyFilterCollectionsOverviewSeries = "لا توجد كوليكشنات تحتوي على مسلسلات."
    override val fillerBadge = "فلر"
    override val recapBadge = "ملخص"
    override val canonBadge = "مانجا"
    override val hideFillerLabel = "إخفاء الفلر"
    override val onlineBadge = "أونلاين"
    override val downloadedBadge = "محمّلة"
    override val watchOrderTab = "ترتيب المشاهدة"
    override val releaseOrderTab = "ترتيب الإصدار"
    override val mainStoryTier = "القصة الرئيسية"
    override val sideStoriesTier = "أعمال فرعية وملخصات"
    override val watchingNowBadge = "تشاهده الآن"
    override val relSideStory = "قصة جانبية"
    override val relSpinOff = "عمل فرعي"
    override val relSummary = "ملخص"
    override val relAlternative = "عالم بديل"
    override val relCompilation = "تجميعي"
    override val relRelated = "مرتبط"
    override val fmtOva = "OVA"
    override val fmtSpecial = "خاصة"
    override val fmtSeries = "مسلسل"
    override val formatFilterLabel = "النوع / الأوفات"
    override val fmtTv = "حلقات TV"
    override val fmtOna = "ONA"
    override val fmtExcludeOva = "إخفاء الأوفات"
    override val ovaFilterAll = "الكل"
    override val ovaFilterMain = "القصة الرئيسية"
    override val ovaFilterOvas = "الأوفات والخاص"
    override val autoCleanTitle = "التنظيف التلقائي للتنزيلات"
    override val autoCleanDesc = "حذف الحلقات المنزّلة تلقائياً عند تجاوز 90% من مشاهدتها ومرور 24 ساعة دون فتحها مجدداً."
    override val storageSummaryTitle = "ملخص التخزين"
    override val cleanCompletedNow = "تنظيف الحلقات المكتملة الآن"
    override val autoCleanRemovedToast = "تم تنظيف %d حلقة مكتملة"
    override val autoCleanNothingToClean = "لا توجد حلقات مكتملة غير مثبّتة للتنظيف"
    override val pinDownloadAction = "تثبيت / منع الحذف التلقائي"
    override val pinnedKeepLabel = "مثبّت"
    override val saveMoment = "حفظ اللقطة"
    override val savedMoments = "لقطاتي المفضلة"
    override val savedMomentsEmpty = "اضغط على أيقونة الحفظ أثناء المشاهدة لحفظ لقطاتك المفضلة بالثانية."
    override val momentNoteHint = "ملاحظة اختيارية (مثال: بداية القتال...)"
    override val editNote = "تعديل الملاحظة"
    override val viewAll = "عرض الكل"
    override val momentSaved = "تم حفظ اللقطة"
    override val momentDeleted = "تم حذف اللقطة"
    override val allTitles = "الكل"
    override val justNow = "الآن"
    override val minutesAgo = "منذ %d دقيقة"
    override val hoursAgo = "منذ %d ساعة"
    override val daysAgo = "منذ %d يوم"
    override val saveLabel = "حفظ"
    override val cancelLabel = "إلغاء"
    override val developerDebugMode = "وضع المطور / التصحيح"
    override val developerDebugModeDesc = "إظهار فاحص تصحيح البث في شاشة المشاهدة"
    override val subtitlesShort = "الترجمة"
    override val sourcesShort = "المصادر"
    override val episodesShort = "الحلقات"
    override val moreOptions = "المزيد"
    override val seeAll = "عرض الكل"
    override val upcomingTitle = "قريباً"
    override val displayAndAudio = "العرض والصوت"
    override val aspectRatioLabel = "نسبة العرض"
    override val audioTrackLabel = "المسار الصوتي"
    override val defaultAudioLabel = "افتراضي"
    override val pictureInPicture = "صورة داخل صورة"
    override val settingsAppearanceLanguage = "المظهر واللغة"
    override val settingsStorageDownloads = "التنزيلات والتخزين"
    override val settingsUpdatesAbout = "التحديثات"
    override val accountAndPrivacy = "الحساب والخصوصية"
    override val storageUsedLabel = "المساحة المستخدمة"
    override val nextEpisodeShort = "التالي"
    override val nightAudioMode = "وضع الصوت الليلي"
    override val nightAudioModeDesc = "تعزيز وضوح الحوار وخفض الأصوات العالية المفاجئة"
    override val cleanSnapshot = "لقطة شاشة نظيفة"
    override val snapshotSavedToast = "تم حفظ اللقطة في Pictures/E-MA"
    override val snapshotFailedToast = "تعذر التقاط اللقطة"
    override val shareAction = "مشاركة"
    override val monthlyRecapTitle = "ملخص الشهر"
    override val monthlyRecapBadge = "E-MA Wrapped"
    override val monthlyRecapEmpty = "لا يوجد نشاط مشاهدة مسجل لهذا الشهر بعد."
    override val monthlyRecapOpen = "عرض الملخص"
    override val monthlyRecapSaveShare = "حفظ / مشاركة البطاقة"
    override val monthlyRecapSavedToast = "تم حفظ بطاقة الملخص في Pictures/E-MA"
    override val monthlyRecapFailedToast = "تعذر حفظ بطاقة الملخص"
    override val monthlyRecapTopTitles = "أكثر 3 أعمال مشاهدة"
    override val monthlyRecapTopGenre = "التصنيف المفضل"
    override val monthlyRecapStreak = "أطول سلسلة أيام"
    override val monthlyRecapDaysUnit = "يوم"
    override val monthlyRecapCompletedEps = "حلقات مكتملة"
    override val monthlyRecapCompletedMovies = "أفلام"
    override val monthlyRecapMinutesUnit = "د"
    override val smartRollingTitle = "التنزيل الذكي للحلقة الجاية"
    override val smartRollingDesc = "استبدال الحلقات المشاهدة (90%+ وبعد 24 ساعة) بالحلقات التالية دون تجاوز عدد حلقات كل عمل"
    override val smartRollingWifiOnlyTitle = "عبر Wi-Fi فقط"
    override val smartRollingWifiOnlyDesc = "تنزيل الحلقات التالية تلقائياً عند الاتصال بشبكة Wi-Fi فقط"
    override val smartRollingBadgeFormat = "تحديث ذكي: %d حلقات"
    override val smartRollingLowStorage = "تم تأجيل التنزيل الذكي: المساحة الحرة أقل من 500 MB"
}

fun stringsFor(lang: AppLanguage): AppStrings =
    if (lang == AppLanguage.Arabic) ArabicStrings else EnglishStrings

val LocalStrings = compositionLocalOf<AppStrings> { EnglishStrings }
