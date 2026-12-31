use crate::accounts::{
    ADMIN_USER_ID, AccountProfile, AccountsStore, BroadcastMessage, FriendHistoryItem,
    FriendLibraryPayload, FriendRequestItem, FriendUser, LoginError, PROFILE_SYNC_SCHEMA_V2, ProfileSyncBundle,
    ProfileSyncSnapshot, PublicProfile, RecommendationItem, SavedSession, SocialInboxPayload, StartupSocialMeta,
    SyncConfig, SyncOutcome, WatchInviteItem, apply_merged_bundle, bookmark_thumb_path,
    bump_local_mutation_gen, bundles_semantically_equal, clear_broadcast, collect_local_bundle,
    delete_recommendation, dismiss_watch_party_invite, encode_custom_avatar_from_bytes,
    encode_custom_avatar_from_path, fetch_admin_profiles, fetch_friend_library, fetch_social_inbox,
    hash_pin, is_valid_pin, load_bookmark_tombstones, load_bookmarks, load_dismissed_broadcast_id,
    load_watched_episode_tombstones, load_watched_episodes,
    mark_recommendations_read, merge_bundles, migrate_legacy_keera_state_if_needed, normalize_pin_digits,
    normalize_username, pick_avatar_image_file, pick_download_directory, profile_disk_lock, profile_root_dir,
    publish_broadcast, push_admin_accounts_as, push_user_avatar, push_user_pin,
    record_resume_file_tombstone_in_locked,
    remote_login_with_credentials, remove_friend, respond_friend_request, save_bookmark_tombstones,
    save_bookmarks, save_dismissed_broadcast_id, save_watched_episode_tombstones, save_watched_episodes, send_friend_request, send_recommendations,
    send_watch_party_invites, set_active_profile_id, should_skip_playback_sync,
    sync_profile_bidirectional, sync_profile_bidirectional_ex, test_sync_server,
    touch_profile_local_update, touch_profile_local_update_locked,
};
use crate::arabic_text::{install_fonts, shape_for_egui};
use crate::cinema::{
    cinemeta_discovery_category_page, cinemeta_discovery_feed, cinemeta_fetch_meta,
    cinemeta_filtered_discover, cinemeta_search_with_meta, extract_imdb_id_from_result,
    fetch_cinema_streams, prioritize_failover_order, probe_cinema_candidate, record_host_failure,
    record_host_success,
};
use crate::discovery::{
    DiscoverCursor, ItemFilterMeta, SearchFilters, SearchSort, apply_client_filters_and_sort,
    normalize_media_status,
};
use crate::downloads::{
    SavedDownload, cleanup_empty_download_parents, cleanup_orphaned_staging_dirs,
    cleanup_staging_dir, current_session_staging_prefix, find_saved_episode, format_file_size,
    load_and_scan_saved_downloads, new_job_staging_dir, remove_download_folder,
    remove_saved_download, sanitize_filename, upsert_saved_download,
};
use crate::history::{
    HiddenCwEntry, hide_all_cw_entries, hide_cw_entry, hist_file_path, is_entry_hidden_from_cw,
    load_all_resumes_by_anime, load_cw_hidden, load_history, next_episode_after,
    parse_resume_filename_key, parse_resume_pos, parse_resume_saved_at, parse_resume_trigger,
    prev_episode_before, read_resume_info_in, remove_resume_file_for_episode,
    resolve_episode_selection, resume_dir, should_auto_hide_finished_entry, state_home_dir,
    unix_now,
};
use crate::i18n::{AppLanguage, icon_label, ltr_iso, t, t_raw, ui_text};
use crate::library::{LIST_WATCHING, LibraryState};
use crate::miruro::{
    available_quality_labels, extract_anilist_id, extract_mal_id, fetch_next_episode_countdown,
    miruro_episodes, miruro_media, miruro_search, select_closest_quality_index,
    select_quality_index,
};
use crate::notifications::{self, SocialNotificationEvent};
use crate::models::{
    AnimeSearchResult, AppSettings, DiscoveryCategory, DiscoveryFeed, DownloadsViewMode,
    FranchiseEntry, FranchiseGraph, HistoryEntry, LatestEpisodeAlert, MediaFilter, MediaKind,
    NextEpisodeCountdown, PlaybackSession, PlayerKind, ResolvedSubtitle, ResumeInfo,
    SeriesEpisodeMeta, StreamCandidate, TimestampBookmark, WatchMode, WatchedEpisodeEntry,
    default_download_dir, legacy_plain_download_dir, normalize_watched_media_id,
    preceding_episodes_in_season, watched_episode_key,
};
use crate::player::{
    DownloadArtifact, DownloadControl, DownloadFailure, DownloadStopReason, attach_mpv_subtitle,
    attach_mpv_subtitle_ex, build_local_playback_candidate_and_sub,
    download_episode_with_progress, effective_offline_player, estimate_candidate_total_bytes,
    is_mpv_ipc_alive, launch_playback, launch_playback_with_start, send_mpv_sub_delay_delta,
    send_mpv_sub_delay_reset,
};
use crate::posters::{
    AniListMetadata, PosterCache, decode_poster_color_image, draw_poster_2_3,
    fetch_anilist_discovery_category_page, fetch_anilist_discovery_feed,
    fetch_anilist_filtered_discover, fetch_anilist_franchise_graph,
    fetch_anilist_latest_airing_with_sequels, fetch_anilist_metadata_batch, is_within_one_week,
    load_or_fetch_poster_bytes, merge_metadata_into_anime, metadata_to_search_result,
};
use crate::subtitles::{
    ArabicSubOption, ArabicSubOrigin, apply_arabic_subtitle_option, clear_media_subtitle_cache,
    list_media_arabic_subtitles, load_saved_sub_delay_ms,
    resolve_media_cached_or_native_subtitle_fast, resolve_media_subtitle_with_candidates,
    save_sub_delay_ms, shift_subtitle_file, translate_subtitle_file,
};
use crate::theme;
use crate::updater::{
    UpdateInfo, UpdateProgress, check_for_update, download_and_install_update,
    parse_changelog_lines,
};
use crate::views;
use crate::watch_party::{
    DesktopWatchPartyEngine, WatchPartyEvent, WatchPartyMedia, WatchPartyRoomSnapshot,
    create_watch_party_room, join_watch_party_room, match_candidate_index, now_server_ms,
    parse_episode_number, parse_watch_mode_from_source, send_room_wait_ping,
    write_room_allow_guests_control,
};
use crossbeam_channel::{Receiver, Sender, unbounded};
use egui::{Color32, ColorImage, CornerRadius, Margin, Pos2, RichText, Sense, Stroke, Vec2};
use egui_phosphor::regular as icons;
use std::collections::{HashMap, HashSet, VecDeque};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Condvar, Mutex, OnceLock};
use std::thread;
use std::time::{Duration, Instant, SystemTime};

fn download_slot_semaphore() -> &'static Arc<(Mutex<usize>, Condvar)> {
    static SEM: OnceLock<Arc<(Mutex<usize>, Condvar)>> = OnceLock::new();
    SEM.get_or_init(|| Arc::new((Mutex::new(0), Condvar::new())))
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum NavTab {
    Home,
    Search,
    Details,
    Lists,
    Collections,
    Friends,
    NowPlaying,
    Downloads,
    Schedule,
    Upcoming,
    Users,
    Profile,
    Settings,
}

#[derive(Clone)]
pub struct DownloadItem {
    pub id: u64,
    pub anime: AnimeSearchResult,
    pub title: String,
    pub episode: String,
    pub quality: String,
    pub chosen_candidate: Option<StreamCandidate>,
    pub control: Arc<DownloadControl>,
    pub status: DownloadStatus,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum DownloadStatus {
    Queued,
    Downloading,
    Paused,
    Failed(String),
}

#[derive(Debug, Clone)]
pub struct DownloadQualityPrompt {
    pub anime: AnimeSearchResult,
    pub episodes: Vec<String>,
    pub probing: bool,
    pub probe_error: Option<String>,
    pub probe_candidates: Vec<StreamCandidate>,
    pub probe_sizes: Vec<Option<u64>>,
    pub probe_sizes_pending: usize,
    pub available_qualities: Vec<String>,
    pub selected_quality: String,
    pub selected_candidate_idx: Option<usize>,
}

enum WorkerEvent {
    SearchResults {
        query: String,
        media_filter: MediaFilter,
        seq: u64,
        results: Result<(Vec<AnimeSearchResult>, HashMap<String, ItemFilterMeta>), String>,
    },
    DiscoverFilteredResults {
        seq: u64,
        append: bool,
        batch_done: bool,
        results: Result<(Vec<AnimeSearchResult>, HashMap<String, ItemFilterMeta>, DiscoverCursor, bool), String>,
    },
    AutocompleteResults {
        query: String,
        results: Vec<AnimeSearchResult>,
    },
    EpisodesLoaded {
        anime: AnimeSearchResult,
        episodes: Result<Vec<String>, String>,
        series_meta: Vec<SeriesEpisodeMeta>,
        open_details: bool,
    },
    PlaybackStatusUpdate {
        message: String,
    },
    PlaybackPrepared {
        seq: u64,
        result: Result<(PlaybackSession, bool), String>,
    },
    LateSubtitleAttached {
        anime_id: String,
        episode: String,
        subtitle: ResolvedSubtitle,
    },
    ArabicSubOptionsLoaded {
        anime_id: String,
        episode: String,
        options: Vec<ArabicSubOption>,
    },
    SubtitleSwitched {
        anime_id: String,
        episode: String,
        result: Result<ResolvedSubtitle, String>,
    },
    RangeCompleted {
        summary: Result<String, String>,
    },
    DownloadQualitiesProbed {
        anime_id: String,
        first_episode: String,
        result: Result<Vec<StreamCandidate>, String>,
    },
    DownloadCandidateSizeProbed {
        anime_id: String,
        first_episode: String,
        candidate_idx: usize,
        size_bytes: Option<u64>,
    },
    DownloadStarted {
        id: u64,
        gen_id: u64,
    },
    DownloadCandidateSelected {
        id: u64,
        gen_id: u64,
        candidate: StreamCandidate,
    },
    DownloadFinished {
        id: u64,
        gen_id: u64,
        result: Result<DownloadArtifact, DownloadFailure>,
    },
    OfflinePlaySaved {
        saved: SavedDownload,
        anime: AnimeSearchResult,
        episodes: Vec<String>,
    },
    CountdownLoaded {
        results: Result<Vec<NextEpisodeCountdown>, String>,
    },
    FillerMapLoaded {
        anilist_id: String,
        map: crate::filler::AnimeFillerMap,
    },
    SubFileTranslated {
        result: Result<PathBuf, String>,
    },
    DownloadFolderPicked {
        result: Result<Option<PathBuf>, String>,
    },
    MetadataBatchLoaded {
        items: Vec<AniListMetadata>,
    },
    PosterDecoded {
        anilist_id: String,
        image: Option<ColorImage>,
    },
    WatchingAlertsLoaded {
        alerts: Vec<LatestEpisodeAlert>,
    },
    DiscoveryLoaded {
        kind: MediaKind,
        feed: Result<DiscoveryFeed, String>,
    },
    DiscoveryCategoryPageLoaded {
        kind: MediaKind,
        category: DiscoveryCategory,
        page: u32,
        batch_done: bool,
        result: Result<(Vec<AnimeSearchResult>, bool), String>,
    },
    FranchiseLoaded {
        root_anilist_id: String,
        graph: Option<FranchiseGraph>,
    },
    HistoryEpisodesChecked {
        anilist_id: String,
        anime: Option<AnimeSearchResult>,
        episodes: Result<Vec<String>, String>,
    },
    RemoteProfilesFetched {
        result: Result<Vec<PublicProfile>, String>,
    },
    LoginCompleted {
        username: String,
        pin: String,
        remember_me: bool,
        result: std::result::Result<
            (PublicProfile, String, Option<ProfileSyncBundle>, StartupSocialMeta),
            LoginError,
        >,
    },
    ProfileSynced {
        profile_id: String,
        result: Result<SyncOutcome, String>,
    },
    AdminAccountsPushed {
        new_admin_pin_hash: Option<String>,
        result: Result<Vec<PublicProfile>, String>,
    },
    SyncUrlTested {
        url: String,
        result: Result<(), String>,
    },
    UserAvatarPushed {
        profile_id: String,
        result: Result<PublicProfile, String>,
    },
    UserPinPushed {
        profile_id: String,
        new_pin_hash: String,
        result: Result<PublicProfile, String>,
    },
    UpdateCheckFinished {
        manual: bool,
        result: Result<Option<UpdateInfo>, String>,
    },
    UpdateInstallFinished {
        result: Result<(), String>,
    },
    SocialInboxLoaded {
        silent: bool,
        result: Result<SocialInboxPayload, String>,
    },
    FriendRequestSent {
        target: String,
        result: Result<String, String>,
    },
    FriendRequestResponded {
        accept: bool,
        result: Result<(), String>,
    },
    FriendRemoved {
        friend_id: String,
        result: Result<(), String>,
    },
    FriendLibraryLoaded {
        friend_id: String,
        result: Result<FriendLibraryPayload, String>,
    },
    RecommendationsSent {
        result: Result<(usize, usize), String>,
    },
    RecommendationsMarkedRead {
        ids: Vec<i64>,
        mark_all: bool,
        result: Result<usize, String>,
    },
    RecommendationDeleted {
        rec_id: i64,
        result: Result<usize, String>,
    },
    BroadcastPublished {
        result: Result<BroadcastMessage, String>,
    },
    BroadcastCleared {
        result: Result<(), String>,
    },
    WatchPartyRoomCreated {
        result: Result<(String, WatchPartyRoomSnapshot), String>,
        launch_target: Option<WatchPartyLaunchTarget>,
        invites_sent: Option<Result<usize, String>>,
    },
    WatchPartyRoomJoined {
        result: Result<(String, WatchPartyRoomSnapshot), String>,
    },
    WatchPartyInvitesSent {
        result: Result<usize, String>,
    },
    WatchPartyInviteDismissed {
        result: Result<usize, String>,
    },
    WatchPartyPlaybackPrepared {
        result: Result<PlaybackSession, String>,
        sync_resolved_source: bool,
    },
    WatchPartyControlToggled {
        allow: bool,
        result: Result<(), String>,
    },
    WatchPartyPingSent {
        result: Result<(), String>,
    },
    UpcomingCountdownsLoaded(HashMap<String, crate::next_episode::NextEpisodeInfo>),
    DetailsNextEpisodeLoaded {
        anilist_id: String,
        info: Option<crate::next_episode::NextEpisodeInfo>,
    },
}

#[derive(Debug, Clone)]
pub struct WatchPartyLaunchTarget {
    pub anime: AnimeSearchResult,
    pub episode: String,
    pub episodes: Vec<String>,
}

#[derive(Debug, Clone)]
pub struct DesktopSearchSnapshot {
    pub query: String,
    pub filters: SearchFilters,
    pub custom_year_input: String,
    pub opened_from_details: bool,
}

#[derive(Debug, Clone)]
pub enum DesktopNavEntry {
    Tab(NavTab),
    Details(AnimeSearchResult),
    Search(DesktopSearchSnapshot),
}

pub struct StartupOptions {
    pub initial_query: Option<String>,
    pub initial_episode: Option<String>,
    pub open_continue_tab: bool,
    pub select_nth: Option<usize>,
}

const STATUS_BANNER_AUTO_DISMISS: Duration = Duration::from_secs(3);
const TOP_NOTIFICATION_AUTO_DISMISS: Duration = Duration::from_secs(3);
const TOP_NOTIFICATION_FADE_OUT: Duration = Duration::from_millis(220);

#[derive(Debug, Clone)]
pub struct TopBannerTimer {
    pub key: String,
    pub elapsed: Duration,
    pub last_tick: Instant,
    pub hovered: bool,
    pub exiting_since: Option<Instant>,
}

impl TopBannerTimer {
    fn new(key: String, now: Instant) -> Self {
        Self {
            key,
            elapsed: Duration::ZERO,
            last_tick: now,
            hovered: false,
            exiting_since: None,
        }
    }

    /// Advances the timer, returns `(alpha, should_dismiss, next_repaint_delay)`.
    fn step(&mut self, now: Instant) -> (f32, bool, Option<Duration>) {
        let dt = now.saturating_duration_since(self.last_tick);
        self.last_tick = now;

        if let Some(exit_start) = self.exiting_since {
            let exit_elapsed = now.saturating_duration_since(exit_start);
            if exit_elapsed >= TOP_NOTIFICATION_FADE_OUT {
                return (0.0, true, None);
            }
            let frac = 1.0 - (exit_elapsed.as_secs_f32() / TOP_NOTIFICATION_FADE_OUT.as_secs_f32());
            return (frac.clamp(0.0, 1.0), false, Some(Duration::from_millis(16)));
        }

        if !self.hovered {
            self.elapsed = self.elapsed.saturating_add(dt);
        }
        if self.elapsed >= TOP_NOTIFICATION_AUTO_DISMISS {
            self.exiting_since = Some(now);
            return (1.0, false, Some(Duration::from_millis(16)));
        }
        let repaint = if self.hovered {
            None
        } else {
            Some(TOP_NOTIFICATION_AUTO_DISMISS.saturating_sub(self.elapsed) + Duration::from_millis(16))
        };
        (1.0, false, repaint)
    }
}

fn dir_has_partial_download(part_dir: &Path) -> bool {
    let Ok(entries) = std::fs::read_dir(part_dir) else {
        return false;
    };
    for entry in entries.flatten() {
        let p = entry.path();
        if p.is_file()
            && p.file_name().is_some_and(|n| n.to_string_lossy().ends_with(".part"))
            && p.metadata().is_ok_and(|m| m.len() > 0)
        {
            return true;
        }
        if p.is_dir() && p.file_name().is_some_and(|n| n == "hls_segs") {
            if let Ok(segs) = std::fs::read_dir(&p) {
                for s in segs.flatten() {
                    let sp = s.path();
                    if sp.is_file()
                        && sp
                            .file_name()
                            .is_some_and(|n| n.to_string_lossy().ends_with(".ts"))
                        && sp.metadata().is_ok_and(|m| m.len() > 0)
                    {
                        return true;
                    }
                }
            }
        }
    }
    false
}

#[derive(Debug, Clone)]
pub struct BookmarkModalState {
    pub editing_id: Option<String>,
    pub anime_id: String,
    pub al_id: String,
    pub media_type: String,
    pub title: String,
    pub episode: String,
    pub timestamp_sec: u64,
    pub poster_url: Option<String>,
    pub thumb_path: Option<PathBuf>,
    pub note_input: String,
}

pub struct EmaApp {
    pub tab: NavTab,
    pub last_rendered_tab: NavTab,
    pub tab_transition_start: Option<Instant>,
    pub settings: AppSettings,
    pub library: LibraryState,
    pub posters: PosterCache,

    tx: Sender<WorkerEvent>,
    rx: Receiver<WorkerEvent>,
    pub busy_message: Option<String>,
    pub status_banner: Option<(String, bool, Instant)>,
    pub last_playback_attempt: Option<(AnimeSearchResult, String, Vec<String>, Option<f64>)>,
    pub last_failed_playback: Option<(AnimeSearchResult, String, Vec<String>, Option<f64>)>,
    metadata_requested_ids: HashSet<String>,

    // Home / History / Watching Feed
    pub history: Vec<HistoryEntry>,
    pub cw_hidden: HashMap<String, HiddenCwEntry>,
    pub episode_lists_cache: HashMap<String, Vec<String>>,
    history_ep_check_inflight: HashSet<String>,
    history_ep_checked_failed: HashSet<String>,
    last_history_poll: Instant,
    last_history_sig: (Option<SystemTime>, Option<SystemTime>),
    was_window_focused: bool,
    pub watching_alerts: Vec<LatestEpisodeAlert>,
    pub watching_feed_loading: bool,
    pub pending_remove_history: Option<(String, String)>,
    pub recently_deleted_cw: HashMap<String, u64>,

    // Search & Autocomplete & Discovery
    pub media_filter: MediaFilter,
    pub discover_kind: MediaKind,
    pub search_query: String,
    pub search_input_error: bool,
    pub search_results: Vec<AnimeSearchResult>,
    pub raw_search_results: Vec<AnimeSearchResult>,
    pub search_item_meta: HashMap<String, ItemFilterMeta>,
    pub search_filters: SearchFilters,
    pub search_filter_modal_open: bool,
    pub custom_year_input: String,
    pub search_has_more: bool,
    pub search_loading_more: bool,
    pub search_discover_cursor: DiscoverCursor,
    pub search_opened_from_details: bool,
    pub pending_filter_debounce: Option<Instant>,
    pub search_completed_media_filter: MediaFilter,
    pub nav_stack: Vec<DesktopNavEntry>,
    pub autocomplete_open: bool,
    pub autocomplete_results: Vec<AnimeSearchResult>,
    pub autocomplete_selected_idx: Option<usize>,
    pub last_autocomplete_edit: Option<(String, Instant)>,
    last_autocomplete_sent: String,
    pub search_in_flight: bool,
    pub search_completed_query: String,
    pub search_req_seq: u64,
    search_box_rect: Option<egui::Rect>,
    pub discovery_feeds: HashMap<MediaKind, DiscoveryFeed>,
    pub discovery_loading_kinds: HashSet<MediaKind>,
    pub discovery_errors: HashMap<MediaKind, String>,
    pub discovery_expanded_category: Option<DiscoveryCategory>,
    pub discovery_category_pages: HashMap<(MediaKind, DiscoveryCategory), u32>,
    pub discovery_category_has_more: HashMap<(MediaKind, DiscoveryCategory), bool>,
    pub discovery_category_loading: Option<(MediaKind, DiscoveryCategory)>,
    pub discovery_category_error: Option<String>,

    // Details & Episodes & Franchise
    pub selected_anime: Option<AnimeSearchResult>,
    pub episodes: Vec<String>,
    pub series_episodes_cache: HashMap<String, Vec<SeriesEpisodeMeta>>,
    pub selected_series_season: u32,
    pub episode_filter: String,
    pub range_spec: String,
    pending_auto_episode: Option<String>,
    pending_select_nth: Option<usize>,
    pub franchise_cache: HashMap<String, FranchiseGraph>,
    pub franchise_loading_id: Option<String>,
    pub next_episode_map: HashMap<String, crate::next_episode::NextEpisodeInfo>,
    pub details_next_episode: Option<crate::next_episode::NextEpisodeInfo>,
    pub filler_cache: HashMap<String, crate::filler::AnimeFillerMap>,
    pub hide_filler_ids: HashSet<String>,

    // Lists & Collections UI inputs
    pub selected_status_list_id: String,
    pub new_list_name: String,
    pub rename_list_input: String,
    pub selected_collection_id: String,
    pub new_collection_name: String,
    pub rename_collection_input: String,
    pub lists_media_filter: MediaFilter,
    pub collections_media_filter: MediaFilter,
    pub friend_lists_media_filter: MediaFilter,
    pub friend_collections_media_filter: MediaFilter,

    // Now Playing / Downloads / Countdown / Manual Sub
    pub active_session: Option<PlaybackSession>,
    playback_request_seq: u64,
    pub episode_transition_banner: Option<(String, Instant, bool)>,
    pub show_sources_drawer: bool,
    pub show_sub_picker: bool,
    pub sub_picker_loading: bool,
    pub sub_picker_options: Vec<ArabicSubOption>,
    pub sub_picker_key: Option<(String, String)>,
    pub show_debug_inspector: bool,
    pub downloads: Vec<DownloadItem>,
    pub saved_downloads: Vec<SavedDownload>,
    pub next_download_id: u64,
    pub downloads_select_mode: bool,
    pub selected_saved_downloads: HashSet<PathBuf>,
    pub selected_download_folder: Option<String>,
    pub pending_delete_download_folder: Option<(String, Option<PathBuf>, Vec<PathBuf>, u64)>,
    pub download_prompt: Option<DownloadQualityPrompt>,
    pub last_auto_clean_check: Instant,
    pub rolling_buffers: std::collections::BTreeMap<String, crate::downloads::RollingShowBuffer>,
    pub recap_modal_open: bool,
    pub recap_selected_month: Option<crate::stats::RecapMonthKey>,
    pub recap_pending_capture_rect: Option<egui::Rect>,
    pub recap_last_saved_path: Option<PathBuf>,
    pub countdown_query: String,
    pub countdowns: Vec<NextEpisodeCountdown>,
    pub bookmarks: Vec<TimestampBookmark>,
    pub bookmark_filter_media: Option<String>,
    pub bookmarks_show_all: bool,
    pub bookmark_modal: Option<BookmarkModalState>,
    pub bookmark_thumb_textures: HashMap<String, egui::TextureHandle>,
    pub last_bookmark_poll: Instant,
    pub watched_episodes: std::collections::BTreeMap<String, WatchedEpisodeEntry>,
    pub episode_resumes: HashMap<String, HashMap<String, ResumeInfo>>,
    pub last_watched_event_poll: Instant,
    pub manual_sub_in: String,
    pub manual_sub_out: String,

    // Multi-User Profiles, 4-Digit PIN Login & Cloud Sync
    pub accounts: AccountsStore,
    pub sync_config: SyncConfig,
    pub logged_in_user: Option<AccountProfile>,
    pub logged_in_pin_hash: Option<String>,
    pub session_persisted: bool,
    pub login_username_input: String,
    pub login_password_input: String,
    pub login_show_password: bool,
    pub login_remember_me: bool,
    pub login_error: Option<String>,
    pub login_focus_username: bool,
    pub login_loading_profile: Option<AccountProfile>,
    pub login_loading_started_at: Option<Instant>,
    pub login_loading_ready_at: Option<Instant>,
    pub pending_login_success: Option<(AccountProfile, String, bool, bool)>,
    pub profile_current_pin_input: String,
    pub profile_new_pin_input: String,
    pub profile_confirm_pin_input: String,
    pub profile_pin_error: Option<String>,
    pub sync_url_input: String,
    pub sync_in_flight: bool,
    pub account_sync_in_flight: bool,
    pub sync_pending_again: bool,
    pub sync_pending_force: bool,
    pub pending_offline_sync: bool,
    pub last_cloud_sync_at: Option<Instant>,
    pub pending_sync_debounce_at: Option<Instant>,
    pub last_sync_status: Option<String>,
    pub last_synced_playback: Option<(String, String, f64, bool)>,
    pub pending_playback_sync_mark: Option<(String, String, f64, bool)>,
    pub last_resume_files_snapshot: HashMap<String, (f64, u64, String)>,
    pub last_hist_file_mtime: Option<SystemTime>,
    pub last_periodic_playback_sync_at: Option<Instant>,
    pub admin_new_user_name: String,
    pub admin_new_user_pin: String,
    pub admin_new_user_avatar: Option<String>,
    pub admin_edit_names: HashMap<String, String>,
    pub admin_edit_pins: HashMap<String, String>,
    pub admin_avatar_target_id: Option<String>,
    pub admin_confirm_delete_id: Option<String>,
    pub admin_search_filter: String,
    pub avatar_textures: HashMap<String, egui::TextureHandle>,
    pub available_update: Option<UpdateInfo>,
    pub update_dismissed: bool,
    pub update_checking: bool,
    pub update_installing: bool,
    pub update_progress: Option<Arc<UpdateProgress>>,
    pub update_error: Option<String>,
    pub burger_menu_open: bool,
    pub burger_menu_anim: f32,
    pub login_entered_at: Option<Instant>,
    pub post_login_reveal_at: Option<Instant>,
    pub startup_intro_started_at: Option<Instant>,
    pub friends_subtab: usize,
    pub friends: Vec<FriendUser>,
    pub incoming_friend_requests: Vec<FriendRequestItem>,
    pub outgoing_friend_requests: Vec<FriendRequestItem>,
    pub recommendations: Vec<RecommendationItem>,
    pub watch_invites: Vec<WatchInviteItem>,
    pub unread_recommendations_count: usize,
    pub pending_friend_requests_count: usize,
    pub pending_watch_invites_count: usize,
    pub social_loading: bool,
    pub social_action_busy: bool,
    pub add_friend_input: String,
    pub confirm_remove_friend_id: Option<String>,
    pub viewing_friend: Option<FriendUser>,
    pub viewing_friend_library: Option<LibraryState>,
    pub viewing_friend_history: Vec<FriendHistoryItem>,
    pub viewing_friend_locked: bool,
    pub friend_library_loading: bool,
    pub friend_library_error: Option<String>,
    pub friend_library_mode: usize,
    pub friend_selected_list_id: String,
    pub friend_selected_collection_id: String,
    pub friend_selected_collection_detail: Option<String>,
    pub friend_shared_expanded: bool,
    pub quick_recommend_friend: Option<FriendUser>,
    pub quick_recommend_filter: String,
    pub quick_recommend_note: String,
    pub rec_add_list_open_id: Option<i64>,
    pub share_modal_anime: Option<AnimeSearchResult>,
    pub share_selected_friend_ids: HashSet<String>,
    pub share_note_input: String,
    pub share_sending: bool,
    // Watch Party (Firebase RTDB + D1 Invites)
    pub watch_party_engine: DesktopWatchPartyEngine,
    watch_party_rx: Receiver<WatchPartyEvent>,
    pub watch_party_room: Option<WatchPartyRoomSnapshot>,
    pub watch_party_my_uid: String,
    pub watch_party_modal_open: bool,
    pub watch_party_launch_target: Option<WatchPartyLaunchTarget>,
    pub watch_party_busy: bool,
    pub watch_party_selected_friend_ids: HashSet<String>,
    pub watch_party_sending_invites: bool,
    pub watch_party_join_code_input: String,
    pub watch_party_banner_invite: Option<WatchInviteItem>,
    pub social_notification_banner: Option<SocialNotificationEvent>,
    watch_party_banner_timer: Option<TopBannerTimer>,
    social_banner_timer: Option<TopBannerTimer>,
    social_notification_queue: VecDeque<SocialNotificationEvent>,
    seen_watch_invite_ids: HashSet<i64>,
    last_social_poll_at: Option<Instant>,
    watch_party_modal_was_open: bool,
    watch_party_restore_mpv_fullscreen: bool,
    pub active_broadcast: Option<BroadcastMessage>,
    pub dismissed_broadcast_id: i64,
    pub admin_broadcast_title: String,
    pub admin_broadcast_body: String,
    pub admin_broadcast_action_label: String,
    pub admin_broadcast_action_url: String,
    pub admin_broadcast_busy: bool,
    pending_startup_query: Option<String>,
    egui_ctx_cache: egui::Context,
}

impl EmaApp {
    pub fn new(
        cc: &eframe::CreationContext<'_>,
        mut settings: AppSettings,
        startup: StartupOptions,
    ) -> Self {
        install_fonts(&cc.egui_ctx);
        apply_saved_gui_settings(&mut settings);
        theme::set_active_theme(settings.theme);
        theme::set_liquid_glass(settings.liquid_glass);
        theme::apply_cinematic_theme(&cc.egui_ctx);
        set_active_profile_id(None);

        let accounts = AccountsStore::load();
        let _ = accounts.save();
        let sync_config = SyncConfig::load();
        let sync_url_input = sync_config.server_url.clone();

        let history = Vec::new();
        let cw_hidden = HashMap::new();
        let last_history_sig = (None, None);
        let library = LibraryState::default();
        let _ = std::fs::create_dir_all(&settings.download_dir);
        {
            let dl_root = PathBuf::from(&settings.download_dir);
            let keep_prefix = current_session_staging_prefix();
            thread::spawn(move || {
                cleanup_orphaned_staging_dirs(&dl_root, Some(&keep_prefix));
            });
        }
        let saved_downloads =
            load_and_scan_saved_downloads(Path::new(&settings.download_dir), &library.catalog);
        let default_list_id = library
            .status_lists
            .first()
            .map(|l| l.id.clone())
            .unwrap_or_else(|| LIST_WATCHING.to_string());
        let default_col_id = library
            .collections
            .first()
            .map(|c| c.id.clone())
            .unwrap_or_default();
        let (tx, rx) = unbounded();
        let (wp_tx, wp_rx) = unbounded();
        let watch_party_engine = DesktopWatchPartyEngine::new(wp_tx, cc.egui_ctx.clone());

        let default_tab = if startup.initial_query.is_some() {
            NavTab::Search
        } else {
            let _ = startup.open_continue_tab;
            NavTab::Home
        };

        let mut app = Self {
            tab: default_tab,
            last_rendered_tab: default_tab,
            tab_transition_start: None,
            settings,
            library,
            posters: PosterCache::default(),
            tx,
            rx,
            busy_message: None,
            status_banner: None,
            last_playback_attempt: None,
            last_failed_playback: None,
            metadata_requested_ids: HashSet::new(),
            history,
            cw_hidden,
            episode_lists_cache: HashMap::new(),
            history_ep_check_inflight: HashSet::new(),
            history_ep_checked_failed: HashSet::new(),
            last_history_poll: Instant::now(),
            last_history_sig,
            was_window_focused: true,
            watching_alerts: Vec::new(),
            watching_feed_loading: false,
            pending_remove_history: None,
            recently_deleted_cw: HashMap::new(),
            media_filter: MediaFilter::All,
            discover_kind: MediaKind::Anime,
            search_query: startup.initial_query.clone().unwrap_or_default(),
            search_input_error: false,
            search_results: Vec::new(),
            raw_search_results: Vec::new(),
            search_item_meta: HashMap::new(),
            search_filters: SearchFilters::default(),
            search_filter_modal_open: false,
            custom_year_input: String::new(),
            search_has_more: false,
            search_loading_more: false,
            search_discover_cursor: DiscoverCursor::default(),
            search_opened_from_details: false,
            pending_filter_debounce: None,
            search_completed_media_filter: MediaFilter::All,
            nav_stack: Vec::new(),
            autocomplete_open: false,
            autocomplete_results: Vec::new(),
            autocomplete_selected_idx: None,
            last_autocomplete_edit: None,
            last_autocomplete_sent: String::new(),
            search_in_flight: false,
            search_completed_query: String::new(),
            search_req_seq: 0,
            search_box_rect: None,
            discovery_feeds: HashMap::new(),
            discovery_loading_kinds: HashSet::new(),
            discovery_errors: HashMap::new(),
            discovery_expanded_category: None,
            discovery_category_pages: HashMap::new(),
            discovery_category_has_more: HashMap::new(),
            discovery_category_loading: None,
            discovery_category_error: None,
            selected_anime: None,
            episodes: Vec::new(),
            series_episodes_cache: HashMap::new(),
            selected_series_season: 1,
            episode_filter: String::new(),
            range_spec: startup.initial_episode.clone().unwrap_or_default(),
            pending_auto_episode: startup.initial_episode,
            pending_select_nth: startup.select_nth,
            franchise_cache: HashMap::new(),
            franchise_loading_id: None,
            selected_status_list_id: default_list_id,
            new_list_name: String::new(),
            rename_list_input: String::new(),
            selected_collection_id: default_col_id,
            new_collection_name: String::new(),
            rename_collection_input: String::new(),
            lists_media_filter: MediaFilter::All,
            collections_media_filter: MediaFilter::All,
            friend_lists_media_filter: MediaFilter::All,
            friend_collections_media_filter: MediaFilter::All,
            active_session: None,
            playback_request_seq: 0,
            episode_transition_banner: None,
            show_sources_drawer: false,
            show_sub_picker: false,
            sub_picker_loading: false,
            sub_picker_options: Vec::new(),
            sub_picker_key: None,
            show_debug_inspector: false,
            downloads: Vec::new(),
            saved_downloads,
            next_download_id: 1,
            downloads_select_mode: false,
            selected_saved_downloads: HashSet::new(),
            selected_download_folder: None,
            pending_delete_download_folder: None,
            download_prompt: None,
            last_auto_clean_check: Instant::now(),
            rolling_buffers: crate::downloads::load_rolling_buffers(),
            recap_modal_open: false,
            recap_selected_month: None,
            recap_pending_capture_rect: None,
            recap_last_saved_path: None,
            countdown_query: String::new(),
            countdowns: Vec::new(),
            next_episode_map: HashMap::new(),
            details_next_episode: None,
            filler_cache: HashMap::new(),
            hide_filler_ids: crate::filler::load_hide_filler_ids(),
            bookmarks: Vec::new(),
            bookmark_filter_media: None,
            bookmarks_show_all: false,
            bookmark_modal: None,
            bookmark_thumb_textures: HashMap::new(),
            last_bookmark_poll: Instant::now(),
            watched_episodes: std::collections::BTreeMap::new(),
            episode_resumes: HashMap::new(),
            last_watched_event_poll: Instant::now(),
            manual_sub_in: String::new(),
            manual_sub_out: String::new(),
            accounts,
            sync_config,
            logged_in_user: None,
            logged_in_pin_hash: None,
            session_persisted: false,
            login_username_input: String::new(),
            login_password_input: String::new(),
            login_show_password: false,
            login_remember_me: true,
            login_error: None,
            login_focus_username: true,
            login_loading_profile: None,
            login_loading_started_at: None,
            login_loading_ready_at: None,
            pending_login_success: None,
            profile_current_pin_input: String::new(),
            profile_new_pin_input: String::new(),
            profile_confirm_pin_input: String::new(),
            profile_pin_error: None,
            sync_url_input,
            sync_in_flight: false,
            account_sync_in_flight: false,
            sync_pending_again: false,
            sync_pending_force: false,
            pending_offline_sync: false,
            last_cloud_sync_at: None,
            pending_sync_debounce_at: None,
            last_sync_status: None,
            last_synced_playback: None,
            pending_playback_sync_mark: None,
            last_resume_files_snapshot: HashMap::new(),
            last_hist_file_mtime: None,
            last_periodic_playback_sync_at: None,
            admin_new_user_name: String::new(),
            admin_new_user_pin: String::new(),
            admin_new_user_avatar: None,
            admin_edit_names: HashMap::new(),
            admin_edit_pins: HashMap::new(),
            admin_avatar_target_id: None,
            admin_confirm_delete_id: None,
            admin_search_filter: String::new(),
            avatar_textures: HashMap::new(),
            available_update: None,
            update_dismissed: false,
            update_checking: false,
            update_installing: false,
            update_progress: None,
            update_error: None,
            burger_menu_open: false,
            burger_menu_anim: 0.0,
            login_entered_at: Some(Instant::now()),
            post_login_reveal_at: None,
            startup_intro_started_at: Some(Instant::now()),
            friends_subtab: 0,
            friends: Vec::new(),
            incoming_friend_requests: Vec::new(),
            outgoing_friend_requests: Vec::new(),
            recommendations: Vec::new(),
            watch_invites: Vec::new(),
            unread_recommendations_count: 0,
            pending_friend_requests_count: 0,
            pending_watch_invites_count: 0,
            social_loading: false,
            social_action_busy: false,
            add_friend_input: String::new(),
            confirm_remove_friend_id: None,
            viewing_friend: None,
            viewing_friend_library: None,
            viewing_friend_history: Vec::new(),
            viewing_friend_locked: false,
            friend_library_loading: false,
            friend_library_error: None,
            friend_library_mode: 0,
            friend_selected_list_id: String::new(),
            friend_selected_collection_id: String::new(),
            friend_selected_collection_detail: None,
            friend_shared_expanded: false,
            quick_recommend_friend: None,
            quick_recommend_filter: String::new(),
            quick_recommend_note: String::new(),
            rec_add_list_open_id: None,
            share_modal_anime: None,
            share_selected_friend_ids: HashSet::new(),
            share_note_input: String::new(),
            share_sending: false,
            watch_party_engine,
            watch_party_rx: wp_rx,
            watch_party_room: None,
            watch_party_my_uid: String::new(),
            watch_party_modal_open: false,
            watch_party_launch_target: None,
            watch_party_busy: false,
            watch_party_selected_friend_ids: HashSet::new(),
            watch_party_sending_invites: false,
            watch_party_join_code_input: String::new(),
            watch_party_banner_invite: None,
            social_notification_banner: None,
            watch_party_banner_timer: None,
            social_banner_timer: None,
            social_notification_queue: VecDeque::new(),
            seen_watch_invite_ids: HashSet::new(),
            last_social_poll_at: None,
            watch_party_modal_was_open: false,
            watch_party_restore_mpv_fullscreen: false,
            active_broadcast: None,
            dismissed_broadcast_id: load_dismissed_broadcast_id(),
            admin_broadcast_title: String::new(),
            admin_broadcast_body: String::new(),
            admin_broadcast_action_label: String::new(),
            admin_broadcast_action_url: String::new(),
            admin_broadcast_busy: false,
            pending_startup_query: startup.initial_query,
            egui_ctx_cache: cc.egui_ctx.clone(),
        };

        app.try_restore_saved_session(cc.egui_ctx.clone());
        app.run_downloads_auto_clean_pass();
        app.check_for_updates_async(false, cc.egui_ctx.clone());

        app
    }

    pub fn check_for_updates_async(&mut self, manual: bool, ctx: egui::Context) {
        if self.update_checking || self.update_installing {
            return;
        }
        self.update_checking = true;
        if manual {
            self.update_dismissed = false;
            self.update_error = None;
        }
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = check_for_update().map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::UpdateCheckFinished {
                manual,
                result: res,
            });
            ctx.request_repaint();
        });
    }

    pub fn start_self_update_action(&mut self, ctx: egui::Context) {
        let Some(info) = self.available_update.clone() else {
            return;
        };
        if self.update_installing {
            return;
        }
        let progress = Arc::new(UpdateProgress::default());
        self.update_installing = true;
        self.update_error = None;
        self.update_progress = Some(progress.clone());
        let tx = self.tx.clone();
        let ctx_p = ctx.clone();
        thread::spawn(move || {
            let res = download_and_install_update(&info, progress).map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::UpdateInstallFinished { result: res });
            ctx_p.request_repaint();
        });
    }

    pub fn try_restore_saved_session(&mut self, ctx: egui::Context) -> bool {
        let Some(saved) = SavedSession::load() else {
            return false;
        };
        self.accounts
            .cache_verified_pin_hash(&saved.profile, &saved.pin_hash);
        let account = self
            .accounts
            .find(&saved.profile_id)
            .cloned()
            .unwrap_or(AccountProfile {
                id: saved.profile.id.clone(),
                name: saved.profile.name.clone(),
                is_admin: saved.profile.is_admin || saved.profile.id == ADMIN_USER_ID,
                pin_hash: saved.pin_hash.clone(),
                using_default_pin: saved.profile.using_default_pin,
                avatar: saved.profile.avatar.clone(),
                updated_at: saved.profile.updated_at,
            });
        let is_admin = account.is_admin;
        self.finish_login(account, saved.pin_hash, true, ctx.clone());
        if self.sync_config.normalized_url().is_some() {
            self.sync_active_profile_now(ctx.clone());
            if is_admin {
                self.refresh_remote_profiles_async(ctx);
            }
        }
        true
    }

    fn next_playback_seq(&mut self) -> u64 {
        self.playback_request_seq = self.playback_request_seq.wrapping_add(1);
        self.playback_request_seq
    }

    pub fn replay_active_session(&mut self, session: &PlaybackSession, ctx: egui::Context) {
        if session.needs_re_resolve || session.candidates.is_empty() {
            self.trigger_play_episode(
                session.anime.clone(),
                session.episode.clone(),
                session.episodes.clone(),
                false,
                ctx,
            );
            return;
        }
        let cand = &session.candidates[session.selected_index.min(session.candidates.len() - 1)];
        let mut replay_settings = self.settings.clone();
        if cand.server == "Saved on Device" {
            replay_settings.player = effective_offline_player(replay_settings.player);
        }
        if let Err(e) = launch_playback(
            &session.anime,
            &session.episode,
            &session.episodes,
            cand,
            &session.resolved_subtitle,
            &replay_settings,
            false,
        ) {
            self.set_status(format!("Replay failed: {e}"), true);
        }
    }

    fn apply_in_player_episode_switch(&mut self, new_ep: String) {
        let clean_ep = new_ep.trim().to_string();
        if clean_ep.is_empty() {
            return;
        }
        let (changed, next_media) = {
            let Some(ref mut sess) = self.active_session else {
                return;
            };
            if sess.episode == clean_ep {
                return;
            }
            sess.episode = clean_ep.clone();
            sess.needs_re_resolve = true;
            (true, WatchPartyMedia::from_playback_session(sess))
        };
        if changed {
            self.next_playback_seq();
            self.episode_transition_banner = Some((clean_ep, Instant::now(), true));
            self.watch_party_engine
                .notify_local_media_switched(next_media);
            self.refresh_history();
        }
    }

    fn persist_active_session_if_remembered(&self) {
        if !self.session_persisted {
            return;
        }
        if let (Some(user), Some(pin_hash)) = (&self.logged_in_user, &self.logged_in_pin_hash) {
            let _ = SavedSession::new(PublicProfile::from(user), pin_hash.clone()).save();
        }
    }

    pub fn set_status(&mut self, msg: impl Into<String>, is_error: bool) {
        self.status_banner = Some((msg.into(), is_error, Instant::now()));
        self.egui_ctx_cache.request_repaint();
    }

    fn expire_status_banner_at(&mut self, now: Instant) -> Option<Duration> {
        let (_, _, shown_at) = self.status_banner.as_ref()?;
        let elapsed = now.saturating_duration_since(*shown_at);
        if elapsed >= STATUS_BANNER_AUTO_DISMISS {
            self.status_banner = None;
            None
        } else {
            Some(STATUS_BANNER_AUTO_DISMISS.saturating_sub(elapsed))
        }
    }

    fn expire_status_banner_if_needed(&mut self) -> Option<Duration> {
        self.expire_status_banner_at(Instant::now())
    }

    pub fn lang(&self) -> AppLanguage {
        self.settings.language
    }

    pub fn is_rtl(&self) -> bool {
        self.settings.language.is_rtl()
    }

    pub fn tr(&self, key: &str) -> String {
        t(self.settings.language, key)
    }

    pub fn txt(&self, text: &str) -> String {
        ui_text(self.settings.language, text)
    }

    pub fn toggle_language(&mut self) {
        self.settings.language = self.settings.language.toggle();
        let _ = save_gui_settings_file(&self.settings);
    }

    pub fn is_admin_logged_in(&self) -> bool {
        self.logged_in_user.as_ref().is_some_and(|u| u.is_admin)
    }

    pub fn is_any_sync_busy(&self) -> bool {
        self.sync_in_flight || self.account_sync_in_flight
    }

    pub fn save_library_and_sync(&mut self) {
        {
            let _guard = profile_disk_lock().lock().unwrap_or_else(|e| e.into_inner());
            bump_local_mutation_gen();
            let _ = self.library.save();
            if let Some(ref user) = self.logged_in_user {
                touch_profile_local_update_locked(&user.id);
            }
        }
        self.pending_sync_debounce_at = None;
        if self.sync_config.normalized_url().is_none() || self.logged_in_pin_hash.is_none() {
            return;
        }
        let ctx = self.egui_ctx_cache.clone();
        self.sync_active_profile_now(ctx);
    }

    pub fn mark_profile_dirty_and_sync(&mut self) {
        bump_local_mutation_gen();
        let Some(user) = self.logged_in_user.clone() else {
            return;
        };
        touch_profile_local_update(&user.id);
        self.pending_sync_debounce_at = None;
        if self.sync_config.normalized_url().is_none() || self.logged_in_pin_hash.is_none() {
            return;
        }
        let ctx = self.egui_ctx_cache.clone();
        self.sync_active_profile_now(ctx);
    }

    pub fn sync_active_profile_now(&mut self, ctx: egui::Context) {
        self.sync_active_profile_with_force(ctx, true, None);
    }

    pub fn schedule_debounced_sync(&mut self, ctx: &egui::Context) {
        self.pending_sync_debounce_at = Some(Instant::now());
        ctx.request_repaint_after(Duration::from_millis(1250));
    }

    pub fn sync_active_profile_with_force(
        &mut self,
        ctx: egui::Context,
        force: bool,
        playback_mark: Option<(String, String, f64, bool)>,
    ) {
        if let Some((ref media_id, ref ep, pos, completed)) = playback_mark {
            if should_skip_playback_sync(
                self.last_synced_playback.as_ref(),
                media_id,
                ep,
                pos,
                completed,
            ) {
                return;
            }
        }
        let Some(user) = self.logged_in_user.clone() else {
            return;
        };
        let Some(base_url) = self.sync_config.normalized_url() else {
            if playback_mark.is_none() {
                self.set_status("No Sync Server URL configured.", true);
            }
            return;
        };
        let Some(pin_hash) = self.logged_in_pin_hash.clone() else {
            return;
        };
        if self.sync_in_flight {
            self.sync_pending_again = true;
            self.sync_pending_force |= force;
            if let Some(mark) = playback_mark {
                self.pending_playback_sync_mark = Some(mark);
            }
            return;
        }
        self.sync_in_flight = true;
        self.sync_pending_again = false;
        self.sync_pending_force = false;
        self.pending_playback_sync_mark = playback_mark;
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = sync_profile_bidirectional_ex(&base_url, &user.id, &pin_hash, 12, force)
                .map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::ProfileSynced {
                profile_id: user.id,
                result: res,
            });
            ctx.request_repaint();
        });
    }

    pub fn refresh_remote_profiles_async(&mut self, ctx: egui::Context) {
        let Some(base_url) = self.sync_config.normalized_url() else {
            return;
        };
        let (Some(user), Some(pin_hash)) = (
            self.logged_in_user.clone(),
            self.logged_in_pin_hash.clone(),
        ) else {
            return;
        };
        if !user.is_admin {
            return;
        }
        self.account_sync_in_flight = true;
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res =
                fetch_admin_profiles(&base_url, &user.id, &pin_hash).map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::RemoteProfilesFetched { result: res });
            ctx.request_repaint();
        });
    }

    pub fn save_sync_url_and_refresh(&mut self, ctx: egui::Context) {
        if !self.is_admin_logged_in() {
            self.set_status("Only Keera (Admin) can edit the sync server.", true);
            return;
        }
        let candidate = self.sync_url_input.trim().trim_end_matches('/').to_string();
        if !candidate.is_empty() && !candidate.to_ascii_lowercase().starts_with("https://") {
            self.set_status("Sync server URL must start with https://", true);
            return;
        }
        if candidate.is_empty() {
            self.sync_config.server_url.clear();
            self.sync_url_input.clear();
            if let Err(e) = self.sync_config.save() {
                self.set_status(format!("Failed saving sync URL: {e}"), true);
                return;
            }
            self.last_sync_status = Some("Sync disabled (Local profiles only).".to_string());
            self.set_status("Cleared Sync Server URL (local mode).", false);
            return;
        }
        self.account_sync_in_flight = true;
        self.last_sync_status = Some(format!("Connecting to {candidate}..."));
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = test_sync_server(&candidate).map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::SyncUrlTested {
                url: candidate,
                result: res,
            });
            ctx.request_repaint();
        });
    }

    pub fn attempt_login_credentials(&mut self, ctx: egui::Context) {
        let lang = self.lang();
        let username = normalize_username(&self.login_username_input);
        let pin = normalize_pin_digits(self.login_password_input.trim());
        let remember_me = self.login_remember_me;

        if username.is_empty() || !is_valid_pin(&pin) {
            self.login_error = Some(t_raw(lang, "accounts.invalid_credentials").to_string());
            self.login_password_input.clear();
            return;
        }

        if let Some(base_url) = self.sync_config.normalized_url() {
            self.account_sync_in_flight = true;
            self.login_error = None;
            let tx = self.tx.clone();
            let u = username.clone();
            let p = pin.clone();
            thread::spawn(move || {
                let res = remote_login_with_credentials(&base_url, &u, &p);
                let _ = tx.send(WorkerEvent::LoginCompleted {
                    username: u,
                    pin: p,
                    remember_me,
                    result: res,
                });
                ctx.request_repaint();
            });
            return;
        }

        if let Some(profile) = self.accounts.find_by_username(&username).cloned() {
            if self.accounts.verify_pin(&profile.id, &pin) {
                let pin_hash = hash_pin(&profile.id, &pin);
                self.login_error = None;
                self.login_loading_profile = Some(profile.clone());
                self.login_loading_started_at = Some(Instant::now());
                self.login_loading_ready_at = Some(Instant::now());
                self.pending_login_success = Some((profile, pin_hash, false, remember_me));
                ctx.request_repaint();
                return;
            }
        }
        self.login_error = Some(t_raw(lang, "accounts.invalid_credentials").to_string());
        self.login_password_input.clear();
    }

    fn finish_login(
        &mut self,
        profile: AccountProfile,
        pin_hash: String,
        persist_session: bool,
        ctx: egui::Context,
    ) {
        set_active_profile_id(Some(profile.id.clone()));
        if profile.id == ADMIN_USER_ID {
            migrate_legacy_keera_state_if_needed();
        }
        let _ = crate::history::prune_old_state();
        if persist_session {
            let _ = SavedSession::new(PublicProfile::from(&profile), pin_hash.clone()).save();
            self.session_persisted = true;
        } else {
            SavedSession::clear();
            self.session_persisted = false;
        }
        self.logged_in_user = Some(profile.clone());
        self.logged_in_pin_hash = Some(pin_hash);
        self.last_cloud_sync_at = Some(Instant::now());
        self.pending_sync_debounce_at = None;
        self.sync_pending_again = false;
        self.sync_pending_force = false;
        self.pending_offline_sync = false;
        self.last_synced_playback = None;
        self.pending_playback_sync_mark = None;
        self.last_periodic_playback_sync_at = None;
        self.login_username_input.clear();
        self.login_password_input.clear();
        self.login_show_password = false;
        self.login_error = None;
        self.login_entered_at = None;
        self.post_login_reveal_at = Some(Instant::now());
        self.burger_menu_open = false;
        self.burger_menu_anim = 0.0;
        self.profile_current_pin_input.clear();
        self.profile_new_pin_input.clear();
        self.profile_confirm_pin_input.clear();
        self.profile_pin_error = None;
        self.reload_active_profile_state(&ctx);

        if let Some(q) = self.pending_startup_query.take() {
            if !q.trim().is_empty() {
                self.search_query = q;
                self.trigger_search(ctx);
            }
        }
    }

    fn reload_active_profile_state(&mut self, ctx: &egui::Context) {
        self.library = LibraryState::load();
        self.history = load_history();
        self.cw_hidden = load_cw_hidden();
        self.bookmarks = self
            .logged_in_user
            .as_ref()
            .map(|u| load_bookmarks(&u.id))
            .unwrap_or_default();
        self.watched_episodes = self
            .logged_in_user
            .as_ref()
            .map(|u| load_watched_episodes(&u.id))
            .unwrap_or_default();
        self.episode_resumes = load_all_resumes_by_anime();
        self.bookmark_filter_media = None;
        self.bookmarks_show_all = false;
        self.bookmark_modal = None;
        self.bookmark_thumb_textures.clear();
        self.last_history_sig = history_fs_signature();
        self.last_resume_files_snapshot = snapshot_resume_files();
        self.last_hist_file_mtime = hist_file_mtime();
        self.watching_alerts.clear();
        self.active_session = None;
        self.selected_anime = None;
        self.episodes.clear();
        self.selected_status_list_id = self
            .library
            .status_lists
            .first()
            .map(|l| l.id.clone())
            .unwrap_or_else(|| LIST_WATCHING.to_string());
        self.selected_collection_id = self
            .library
            .collections
            .first()
            .map(|c| c.id.clone())
            .unwrap_or_default();
        self.admin_edit_names.clear();
        self.admin_edit_pins.clear();
        self.nav_stack.clear();
        self.search_filters = SearchFilters::default();
        self.media_filter = MediaFilter::All;
        self.raw_search_results.clear();
        self.search_item_meta.clear();
        self.search_results.clear();
        self.search_filter_modal_open = false;
        self.custom_year_input.clear();
        self.search_has_more = false;
        self.search_loading_more = false;
        self.search_discover_cursor = DiscoverCursor::default();
        self.search_opened_from_details = false;
        self.pending_filter_debounce = None;
        self.tab = NavTab::Home;

        self.request_missing_posters(ctx);
        self.check_missing_history_episodes(ctx.clone());
        if self.tracked_latest_anime_count() > 0 {
            self.refresh_watching_latest_episodes(ctx.clone());
        }
    }

    pub fn switch_user_logout(&mut self, ctx: egui::Context) {
        self.switch_user_logout_inner(ctx, false);
    }

    fn switch_user_logout_inner(&mut self, _ctx: egui::Context, skip_final_sync: bool) {
        if !skip_final_sync {
            if let (Some(user), Some(pin_hash), Some(base_url)) = (
                self.logged_in_user.clone(),
                self.logged_in_pin_hash.clone(),
                self.sync_config.normalized_url(),
            ) {
                thread::spawn(move || {
                    let _ = sync_profile_bidirectional(&base_url, &user.id, &pin_hash, 6);
                });
            }
        }
        SavedSession::clear();
        self.session_persisted = false;
        set_active_profile_id(None);
        self.logged_in_user = None;
        self.logged_in_pin_hash = None;
        self.active_session = None;
        self.sync_pending_again = false;
        self.sync_pending_force = false;
        self.last_synced_playback = None;
        self.pending_playback_sync_mark = None;
        self.last_resume_files_snapshot.clear();
        self.next_episode_map.clear();
        self.details_next_episode = None;
        self.last_hist_file_mtime = None;
        self.last_periodic_playback_sync_at = None;
        self.selected_anime = None;
        self.episodes.clear();
        self.watching_alerts.clear();
        self.history.clear();
        self.cw_hidden.clear();
        self.bookmarks.clear();
        self.watched_episodes.clear();
        self.episode_resumes.clear();
        self.bookmark_filter_media = None;
        self.bookmarks_show_all = false;
        self.bookmark_modal = None;
        self.bookmark_thumb_textures.clear();
        self.recently_deleted_cw.clear();
        self.library = LibraryState::default();
        self.login_username_input.clear();
        self.login_password_input.clear();
        self.login_show_password = false;
        self.login_error = None;
        self.login_focus_username = true;
        self.login_loading_profile = None;
        self.login_loading_started_at = None;
        self.login_loading_ready_at = None;
        self.pending_login_success = None;
        self.login_entered_at = Some(Instant::now());
        self.post_login_reveal_at = None;
        self.burger_menu_open = false;
        self.burger_menu_anim = 0.0;
        self.profile_current_pin_input.clear();
        self.profile_new_pin_input.clear();
        self.profile_confirm_pin_input.clear();
        self.profile_pin_error = None;
        self.friends_subtab = 0;
        self.friends.clear();
        self.incoming_friend_requests.clear();
        self.outgoing_friend_requests.clear();
        self.recommendations.clear();
        self.watch_invites.clear();
        self.unread_recommendations_count = 0;
        self.pending_friend_requests_count = 0;
        self.pending_watch_invites_count = 0;
        self.social_loading = false;
        self.social_action_busy = false;
        self.add_friend_input.clear();
        self.confirm_remove_friend_id = None;
        self.viewing_friend = None;
        self.viewing_friend_library = None;
        self.viewing_friend_locked = false;
        self.friend_lists_media_filter = MediaFilter::All;
        self.friend_collections_media_filter = MediaFilter::All;
        self.friend_library_loading = false;
        self.friend_library_error = None;
        self.friend_library_mode = 0;
        self.friend_selected_list_id.clear();
        self.friend_selected_collection_id.clear();
        self.rec_add_list_open_id = None;
        self.share_modal_anime = None;
        self.share_selected_friend_ids.clear();
        self.share_note_input.clear();
        self.share_sending = false;
        self.watch_party_engine.detach_and_leave_room(false);
        self.watch_party_engine.clear_active_player();
        self.watch_party_room = None;
        self.watch_party_my_uid.clear();
        self.watch_party_modal_open = false;
        self.watch_party_launch_target = None;
        self.watch_party_busy = false;
        self.watch_party_selected_friend_ids.clear();
        self.watch_party_sending_invites = false;
        self.watch_party_join_code_input.clear();
        self.watch_party_banner_invite = None;
        self.social_notification_banner = None;
        self.watch_party_banner_timer = None;
        self.social_banner_timer = None;
        self.social_notification_queue.clear();
        self.seen_watch_invite_ids.clear();
        self.active_broadcast = None;
        self.admin_broadcast_title.clear();
        self.admin_broadcast_body.clear();
        self.admin_broadcast_action_label.clear();
        self.admin_broadcast_action_url.clear();
        self.admin_broadcast_busy = false;
        self.tab = NavTab::Home;
    }

    pub fn push_admin_accounts_to_server(
        &mut self,
        ctx: egui::Context,
        new_admin_pin_hash: Option<String>,
        delete_ids: Vec<String>,
    ) {
        let Some(base_url) = self.sync_config.normalized_url() else {
            return;
        };
        let Some(auth_hash) = self.logged_in_pin_hash.clone() else {
            return;
        };
        let admin_id = self
            .logged_in_user
            .as_ref()
            .map(|u| u.id.clone())
            .unwrap_or_else(|| ADMIN_USER_ID.to_string());
        self.account_sync_in_flight = true;
        let accounts_list = self.accounts.profiles.clone();
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = push_admin_accounts_as(
                &base_url,
                &admin_id,
                &auth_hash,
                &accounts_list,
                &delete_ids,
            )
            .map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::AdminAccountsPushed {
                new_admin_pin_hash,
                result: res,
            });
            ctx.request_repaint();
        });
    }

    pub fn apply_startup_social_meta(&mut self, meta: StartupSocialMeta) {
        let prev_invites_count = self.pending_watch_invites_count;
        let prev_fr_count = self.pending_friend_requests_count;
        let prev_rec_count = self.unread_recommendations_count;
        self.unread_recommendations_count = meta.unread_recommendations_count;
        self.pending_friend_requests_count = meta.pending_friend_requests_count;
        self.pending_watch_invites_count = meta.pending_watch_invites_count;
        self.active_broadcast = meta.active_broadcast;
        if (meta.pending_watch_invites_count > 0
            && (self.watch_invites.is_empty()
                || meta.pending_watch_invites_count != prev_invites_count))
            || meta.pending_friend_requests_count > prev_fr_count
            || meta.unread_recommendations_count > prev_rec_count
        {
            self.refresh_social_inbox_silent_async(self.egui_ctx_cache.clone());
        } else if meta.pending_watch_invites_count == 0 {
            self.watch_invites.clear();
            self.watch_party_banner_invite = None;
        }
    }

    pub fn advance_social_notification_banner(&mut self) {
        self.social_notification_banner = self.social_notification_queue.pop_front();
    }

    pub fn refresh_social_inbox_async(&mut self, ctx: egui::Context) {
        self.refresh_social_inbox_inner(ctx, false);
    }

    pub fn refresh_social_inbox_silent_async(&mut self, ctx: egui::Context) {
        self.refresh_social_inbox_inner(ctx, true);
    }

    fn refresh_social_inbox_inner(&mut self, ctx: egui::Context, silent: bool) {
        let (Some(base_url), Some(user), Some(pin_hash)) = (
            self.sync_config.normalized_url(),
            self.logged_in_user.clone(),
            self.logged_in_pin_hash.clone(),
        ) else {
            return;
        };
        if self.social_loading {
            return;
        }
        self.social_loading = true;
        self.last_social_poll_at = Some(Instant::now());
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = fetch_social_inbox(&base_url, &user.id, &pin_hash).map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::SocialInboxLoaded { silent, result: res });
            ctx.request_repaint();
        });
    }

    fn maybe_poll_social_inbox(&mut self, ctx: &egui::Context) {
        if self.logged_in_user.is_none() || self.sync_config.normalized_url().is_none() {
            return;
        }
        let due = self
            .last_social_poll_at
            .is_none_or(|t| t.elapsed() >= Duration::from_secs(25));
        if due {
            self.refresh_social_inbox_silent_async(ctx.clone());
        }
        ctx.request_repaint_after(Duration::from_secs(25));
    }

    pub fn send_friend_request_action(&mut self, target: String, ctx: egui::Context) {
        let target = normalize_username(&target);
        if target.is_empty() || self.social_action_busy {
            return;
        }
        let (Some(base_url), Some(user), Some(pin_hash)) = (
            self.sync_config.normalized_url(),
            self.logged_in_user.clone(),
            self.logged_in_pin_hash.clone(),
        ) else {
            return;
        };
        self.social_action_busy = true;
        let tx = self.tx.clone();
        let t_clone = target.clone();
        thread::spawn(move || {
            let res = send_friend_request(&base_url, &user.id, &pin_hash, &t_clone)
                .map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::FriendRequestSent {
                target: t_clone,
                result: res,
            });
            ctx.request_repaint();
        });
    }

    pub fn respond_friend_request_action(
        &mut self,
        friendship_id: i64,
        accept: bool,
        ctx: egui::Context,
    ) {
        if self.social_action_busy {
            return;
        }
        let (Some(base_url), Some(user), Some(pin_hash)) = (
            self.sync_config.normalized_url(),
            self.logged_in_user.clone(),
            self.logged_in_pin_hash.clone(),
        ) else {
            return;
        };
        self.social_action_busy = true;
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = respond_friend_request(&base_url, &user.id, &pin_hash, friendship_id, accept)
                .map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::FriendRequestResponded {
                accept,
                result: res,
            });
            ctx.request_repaint();
        });
    }

    pub fn remove_friend_action(&mut self, friend_id: String, ctx: egui::Context) {
        if self.social_action_busy {
            return;
        }
        let (Some(base_url), Some(user), Some(pin_hash)) = (
            self.sync_config.normalized_url(),
            self.logged_in_user.clone(),
            self.logged_in_pin_hash.clone(),
        ) else {
            return;
        };
        self.social_action_busy = true;
        let tx = self.tx.clone();
        let fid = friend_id.clone();
        thread::spawn(move || {
            let res = remove_friend(&base_url, &user.id, &pin_hash, &fid).map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::FriendRemoved {
                friend_id: fid,
                result: res,
            });
            ctx.request_repaint();
        });
    }

    pub fn open_friend_library_action(&mut self, friend: FriendUser, ctx: egui::Context) {
        self.viewing_friend = Some(friend);
        self.viewing_friend_library = None;
        self.viewing_friend_history.clear();
        self.viewing_friend_locked = false;
        self.friend_lists_media_filter = MediaFilter::All;
        self.friend_collections_media_filter = MediaFilter::All;
        self.friend_library_error = None;
        self.friend_library_mode = 0;
        self.friend_selected_list_id.clear();
        self.friend_selected_collection_id.clear();
        self.friend_selected_collection_detail = None;
        self.friend_shared_expanded = false;
        self.refresh_viewing_friend_library_action(ctx);
    }

    pub fn refresh_viewing_friend_library_action(&mut self, ctx: egui::Context) {
        let (Some(friend), Some(base_url), Some(user), Some(pin_hash)) = (
            self.viewing_friend.clone(),
            self.sync_config.normalized_url(),
            self.logged_in_user.clone(),
            self.logged_in_pin_hash.clone(),
        ) else {
            return;
        };
        self.friend_library_loading = true;
        self.friend_library_error = None;
        let tx = self.tx.clone();
        let fid = friend.id.clone();
        thread::spawn(move || {
            let res =
                fetch_friend_library(&base_url, &user.id, &pin_hash, &fid).map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::FriendLibraryLoaded {
                friend_id: fid,
                result: res,
            });
            ctx.request_repaint();
        });
    }

    pub fn close_friend_library_action(&mut self) {
        self.viewing_friend = None;
        self.viewing_friend_library = None;
        self.viewing_friend_history.clear();
        self.viewing_friend_locked = false;
        self.friend_lists_media_filter = MediaFilter::All;
        self.friend_collections_media_filter = MediaFilter::All;
        self.friend_selected_collection_detail = None;
        self.friend_shared_expanded = false;
        self.friend_library_loading = false;
        self.friend_library_error = None;
    }

    pub fn send_quick_recommendation_action(
        &mut self,
        friend_id: String,
        anime: AnimeSearchResult,
        note: String,
        ctx: egui::Context,
    ) {
        if self.share_sending {
            return;
        }
        let (Some(base_url), Some(user), Some(pin_hash)) = (
            self.sync_config.normalized_url(),
            self.logged_in_user.clone(),
            self.logged_in_pin_hash.clone(),
        ) else {
            return;
        };
        let clean_note: String = note
            .replace(['\r', '\n'], " ")
            .trim()
            .chars()
            .take(80)
            .collect();
        self.share_sending = true;
        self.quick_recommend_friend = None;
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = send_recommendations(
                &base_url,
                &user.id,
                &pin_hash,
                &[friend_id],
                &anime,
                &clean_note,
            )
            .map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::RecommendationsSent { result: res });
            ctx.request_repaint();
        });
    }

    pub fn resolve_friend_anime(&self, anilist_id: &str) -> AnimeSearchResult {
        if let Some(found) = self
            .viewing_friend_library
            .as_ref()
            .and_then(|lib| lib.get_anime(anilist_id))
        {
            return found.clone();
        }
        self.resolve_or_placeholder_anime(anilist_id)
    }

    pub fn open_share_modal(&mut self, anime: AnimeSearchResult, ctx: egui::Context) {
        self.share_modal_anime = Some(anime);
        self.share_selected_friend_ids.clear();
        self.share_note_input.clear();
        self.refresh_social_inbox_async(ctx);
    }

    pub fn send_media_recommendation_action(&mut self, ctx: egui::Context) {
        if self.share_sending || self.share_selected_friend_ids.is_empty() {
            return;
        }
        let (Some(anime), Some(base_url), Some(user), Some(pin_hash)) = (
            self.share_modal_anime.clone(),
            self.sync_config.normalized_url(),
            self.logged_in_user.clone(),
            self.logged_in_pin_hash.clone(),
        ) else {
            return;
        };
        let receivers: Vec<String> = self.share_selected_friend_ids.iter().cloned().collect();
        let note = self
            .share_note_input
            .replace(['\r', '\n'], " ")
            .trim()
            .chars()
            .take(80)
            .collect::<String>();
        self.share_sending = true;
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = send_recommendations(&base_url, &user.id, &pin_hash, &receivers, &anime, &note)
                .map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::RecommendationsSent { result: res });
            ctx.request_repaint();
        });
    }

    pub fn mark_all_recommendations_read_action(&mut self, ctx: egui::Context) {
        let (Some(base_url), Some(user), Some(pin_hash)) = (
            self.sync_config.normalized_url(),
            self.logged_in_user.clone(),
            self.logged_in_pin_hash.clone(),
        ) else {
            return;
        };
        for r in &mut self.recommendations {
            r.is_read = true;
        }
        self.unread_recommendations_count = 0;
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = mark_recommendations_read(&base_url, &user.id, &pin_hash, &[], true)
                .map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::RecommendationsMarkedRead {
                ids: Vec::new(),
                mark_all: true,
                result: res,
            });
            ctx.request_repaint();
        });
    }

    pub fn mark_single_recommendation_read_async(&mut self, rec_id: i64, ctx: egui::Context) {
        let mut changed = false;
        for r in &mut self.recommendations {
            if r.id == rec_id && !r.is_read {
                r.is_read = true;
                changed = true;
            }
        }
        if !changed {
            return;
        }
        self.unread_recommendations_count = self.recommendations.iter().filter(|r| !r.is_read).count();
        let (Some(base_url), Some(user), Some(pin_hash)) = (
            self.sync_config.normalized_url(),
            self.logged_in_user.clone(),
            self.logged_in_pin_hash.clone(),
        ) else {
            return;
        };
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = mark_recommendations_read(&base_url, &user.id, &pin_hash, &[rec_id], false)
                .map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::RecommendationsMarkedRead {
                ids: vec![rec_id],
                mark_all: false,
                result: res,
            });
            ctx.request_repaint();
        });
    }

    pub fn delete_recommendation_action(&mut self, rec_id: i64, ctx: egui::Context) {
        self.recommendations.retain(|r| r.id != rec_id);
        self.unread_recommendations_count = self.recommendations.iter().filter(|r| !r.is_read).count();
        let (Some(base_url), Some(user), Some(pin_hash)) = (
            self.sync_config.normalized_url(),
            self.logged_in_user.clone(),
            self.logged_in_pin_hash.clone(),
        ) else {
            return;
        };
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = delete_recommendation(&base_url, &user.id, &pin_hash, rec_id)
                .map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::RecommendationDeleted { rec_id, result: res });
            ctx.request_repaint();
        });
    }

    pub fn open_recommendation_details_action(
        &mut self,
        rec: &RecommendationItem,
        ctx: egui::Context,
    ) {
        self.mark_single_recommendation_read_async(rec.id, ctx.clone());
        let anime = rec.to_anime_search_result();
        self.open_anime_details(anime, None, ctx);
    }

    pub fn add_recommendation_to_list_action(
        &mut self,
        rec: &RecommendationItem,
        list_id: &str,
        ctx: egui::Context,
    ) {
        let anime = rec.to_anime_search_result();
        self.library.upsert_anime(&anime);
        let _ = self.library.set_status_list(&anime.anilist_id, list_id);
        self.save_library_and_sync();
        self.mark_single_recommendation_read_async(rec.id, ctx);
        let lang = self.lang();
        self.set_status(t_raw(lang, "friends.added_to_list").to_string(), false);
    }

    // --- Watch Party (المشاهدة المشتركة) ---

    pub fn is_watch_party_host(&self) -> bool {
        self.watch_party_room
            .as_ref()
            .is_some_and(|r| !self.watch_party_my_uid.is_empty() && r.host_uid == self.watch_party_my_uid)
    }

    pub fn open_watch_party_launch_modal(
        &mut self,
        anime: AnimeSearchResult,
        episode: String,
        episodes: Vec<String>,
        ctx: egui::Context,
    ) {
        if self.logged_in_user.is_none() {
            self.set_status("Sign in first to start a Watch Party.", true);
            return;
        }
        let ep_clean = if episode.trim().is_empty() {
            "1".to_string()
        } else {
            episode.trim().to_string()
        };
        self.watch_party_launch_target = Some(WatchPartyLaunchTarget {
            anime,
            episode: ep_clean,
            episodes,
        });
        self.watch_party_modal_open = true;
        self.watch_party_selected_friend_ids.clear();
        self.refresh_social_inbox_async(ctx);
    }

    pub fn open_active_watch_party_modal(&mut self, ctx: egui::Context) {
        if self.watch_party_room.is_some() {
            self.watch_party_launch_target = None;
            self.watch_party_modal_open = true;
            self.watch_party_selected_friend_ids.clear();
            self.refresh_social_inbox_async(ctx);
        }
    }

    pub fn confirm_launch_watch_party_action(&mut self, ctx: egui::Context) {
        if self.watch_party_busy {
            return;
        }
        let Some(target) = self.watch_party_launch_target.take() else {
            return;
        };
        let Some(user) = self.logged_in_user.clone() else {
            self.set_status("Sign in first to start a Watch Party.", true);
            return;
        };
        let receivers: Vec<String> = self
            .watch_party_selected_friend_ids
            .iter()
            .take(10)
            .cloned()
            .collect();
        let sync_url = self.sync_config.normalized_url();
        let pin_hash = self.logged_in_pin_hash.clone();

        if self.watch_party_room.is_some() {
            self.watch_party_engine.detach_and_leave_room(false);
            self.watch_party_room = None;
        }

        let initial_media = build_watch_party_media_for_target(&target.anime, &target.episode);
        self.watch_party_modal_open = false;
        self.watch_party_selected_friend_ids.clear();
        self.watch_party_busy = true;
        self.busy_message = Some(t_raw(self.lang(), "wp.creating").to_string());
        self.set_status(t_raw(self.lang(), "wp.creating").to_string(), false);

        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = create_watch_party_room(
                &user.id,
                &user.name,
                user.avatar.as_deref(),
                &initial_media,
                true,
                0.0,
            )
            .map(|(auth, snap)| (auth.uid, snap))
            .map_err(|e| e.to_string());

            let invites_sent = match (&res, sync_url, pin_hash) {
                (Ok((_, snap)), Some(base_url), Some(hash)) if !receivers.is_empty() => Some(
                    send_watch_party_invites(
                        &base_url,
                        &user.id,
                        &hash,
                        &snap.room_id,
                        &receivers,
                        &snap.media,
                    )
                    .map_err(|e| e.to_string()),
                ),
                _ => None,
            };

            let _ = tx.send(WorkerEvent::WatchPartyRoomCreated {
                result: res,
                launch_target: Some(target),
                invites_sent,
            });
            ctx.request_repaint();
        });
    }

    pub fn join_watch_party_from_invite_action(
        &mut self,
        invite: &WatchInviteItem,
        ctx: egui::Context,
    ) {
        let room_id = invite.room_id.clone();
        let invite_id = invite.id;
        self.dismiss_watch_party_invite_action(Some(invite_id), Some(room_id.clone()), ctx.clone());
        self.join_watch_party_by_code_action(room_id, ctx);
    }

    pub fn join_watch_party_by_code_action(&mut self, room_code: String, ctx: egui::Context) {
        let clean = room_code.trim().to_string();
        if clean.is_empty() || self.watch_party_busy {
            return;
        }
        let Some(user) = self.logged_in_user.clone() else {
            self.set_status("Sign in first to join a Watch Party.", true);
            return;
        };
        // Leave any previous room first
        if self.watch_party_room.is_some() {
            self.watch_party_engine.detach_and_leave_room(false);
            self.watch_party_room = None;
        }
        self.watch_party_busy = true;
        self.busy_message = Some(t_raw(self.lang(), "wp.joining").to_string());
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = join_watch_party_room(&clean, &user.id, &user.name, user.avatar.as_deref())
                .map(|(auth, snap)| (auth.uid, snap))
                .map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::WatchPartyRoomJoined { result: res });
            ctx.request_repaint();
        });
    }

    pub fn dismiss_watch_party_invite_action(
        &mut self,
        invite_id: Option<i64>,
        room_id: Option<String>,
        ctx: egui::Context,
    ) {
        self.watch_invites.retain(|w| {
            let match_id = invite_id.is_some_and(|iid| w.id == iid);
            let match_room = room_id.as_deref().is_some_and(|rid| w.room_id == rid);
            !(match_id || match_room)
        });
        if let Some(ref b) = self.watch_party_banner_invite {
            let match_id = invite_id.is_some_and(|iid| b.id == iid);
            let match_room = room_id.as_deref().is_some_and(|rid| b.room_id == rid);
            if match_id || match_room {
                self.watch_party_banner_invite = self.watch_invites.first().cloned();
            }
        }
        self.pending_watch_invites_count = self.watch_invites.len();

        let (Some(base_url), Some(user), Some(pin_hash)) = (
            self.sync_config.normalized_url(),
            self.logged_in_user.clone(),
            self.logged_in_pin_hash.clone(),
        ) else {
            return;
        };
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = dismiss_watch_party_invite(
                &base_url,
                &user.id,
                &pin_hash,
                invite_id,
                room_id.as_deref(),
                false,
            )
            .map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::WatchPartyInviteDismissed { result: res });
            ctx.request_repaint();
        });
    }

    pub fn send_watch_party_invites_action(&mut self, ctx: egui::Context) {
        if self.watch_party_sending_invites || self.watch_party_selected_friend_ids.is_empty() {
            return;
        }
        let (Some(room), Some(base_url), Some(user), Some(pin_hash)) = (
            self.watch_party_room.clone(),
            self.sync_config.normalized_url(),
            self.logged_in_user.clone(),
            self.logged_in_pin_hash.clone(),
        ) else {
            return;
        };
        let receivers: Vec<String> = self
            .watch_party_selected_friend_ids
            .iter()
            .take(10)
            .cloned()
            .collect();
        self.watch_party_sending_invites = true;
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = send_watch_party_invites(
                &base_url,
                &user.id,
                &pin_hash,
                &room.room_id,
                &receivers,
                &room.media,
            )
            .map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::WatchPartyInvitesSent { result: res });
            ctx.request_repaint();
        });
    }

    pub fn toggle_watch_party_guests_control_action(&mut self, ctx: egui::Context) {
        if !self.is_watch_party_host() {
            return;
        }
        let Some(ref mut room) = self.watch_party_room else {
            return;
        };
        let next_allow = !room.allow_guests_control;
        room.allow_guests_control = next_allow;
        let room_id = room.room_id.clone();
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = write_room_allow_guests_control(&room_id, next_allow).map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::WatchPartyControlToggled {
                allow: next_allow,
                result: res,
            });
            ctx.request_repaint();
        });
    }

    pub fn send_watch_party_wait_ping_action(&mut self, ctx: egui::Context) {
        let (Some(room), Some(user)) = (self.watch_party_room.clone(), self.logged_in_user.clone()) else {
            return;
        };
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = send_room_wait_ping(&room.room_id, &user.name).map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::WatchPartyPingSent { result: res });
            ctx.request_repaint();
        });
    }

    pub fn leave_watch_party_action(&mut self) {
        let is_host = self.is_watch_party_host();
        let cleanup_room_id = if is_host {
            self.watch_party_room.as_ref().map(|r| r.room_id.clone())
        } else {
            None
        };
        if let (Some(rid), Some(base_url), Some(user), Some(pin_hash)) = (
            cleanup_room_id,
            self.sync_config.normalized_url(),
            self.logged_in_user.clone(),
            self.logged_in_pin_hash.clone(),
        ) {
            let tx = self.tx.clone();
            let ctx = self.egui_ctx_cache.clone();
            thread::spawn(move || {
                let res = dismiss_watch_party_invite(
                    &base_url,
                    &user.id,
                    &pin_hash,
                    None,
                    Some(&rid),
                    true,
                )
                .map_err(|e| e.to_string());
                let _ = tx.send(WorkerEvent::WatchPartyInviteDismissed { result: res });
                ctx.request_repaint();
            });
        }
        self.watch_party_engine.detach_and_leave_room(false);
        self.watch_party_room = None;
        self.watch_party_modal_open = false;
        self.watch_party_selected_friend_ids.clear();
        self.watch_party_sending_invites = false;
        let msg = if self.lang().is_rtl() {
            "تمت مغادرة غرفة المشاهدة المشتركة."
        } else {
            "Left Watch Party room."
        };
        self.set_status(msg.to_string(), false);
    }

    fn launch_watch_party_media_async(
        &mut self,
        media: WatchPartyMedia,
        launch_target: Option<WatchPartyLaunchTarget>,
        initial_sync_state: (bool, f64),
        sync_resolved_source: bool,
        ctx: egui::Context,
    ) {
        let settings = self.settings.clone();
        let tx = self.tx.clone();
        self.busy_message = Some(format!("Opening {}...", media.title));
        thread::spawn(move || {
            let res = prepare_and_launch_watch_party_media(
                &media,
                launch_target.as_ref(),
                &settings,
                initial_sync_state,
                Some((&tx, &ctx)),
            );
            let _ = tx.send(WorkerEvent::WatchPartyPlaybackPrepared {
                result: res,
                sync_resolved_source,
            });
            ctx.request_repaint();
        });
    }

    pub fn dismiss_active_broadcast_action(&mut self) {
        if let Some(ref b) = self.active_broadcast {
            self.dismissed_broadcast_id = b.id;
            save_dismissed_broadcast_id(b.id);
        }
    }

    pub fn admin_publish_broadcast_action(&mut self, ctx: egui::Context) {
        if !self.is_admin_logged_in() || self.admin_broadcast_busy {
            return;
        }
        let title = self.admin_broadcast_title.trim().to_string();
        let body = self.admin_broadcast_body.trim().to_string();
        if title.is_empty() || body.is_empty() {
            return;
        }
        let (Some(base_url), Some(user), Some(pin_hash)) = (
            self.sync_config.normalized_url(),
            self.logged_in_user.clone(),
            self.logged_in_pin_hash.clone(),
        ) else {
            return;
        };
        let label = self.admin_broadcast_action_label.trim().to_string();
        let url = self.admin_broadcast_action_url.trim().to_string();
        self.admin_broadcast_busy = true;
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = publish_broadcast(
                &base_url,
                &user.id,
                &pin_hash,
                &title,
                &body,
                label.as_str(),
                url.as_str(),
            )
            .map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::BroadcastPublished { result: res });
            ctx.request_repaint();
        });
    }

    pub fn admin_clear_broadcast_action(&mut self, ctx: egui::Context) {
        if !self.is_admin_logged_in() || self.admin_broadcast_busy {
            return;
        }
        let (Some(base_url), Some(user), Some(pin_hash)) = (
            self.sync_config.normalized_url(),
            self.logged_in_user.clone(),
            self.logged_in_pin_hash.clone(),
        ) else {
            return;
        };
        self.admin_broadcast_busy = true;
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = clear_broadcast(&base_url, &user.id, &pin_hash).map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::BroadcastCleared { result: res });
            ctx.request_repaint();
        });
    }

    pub fn admin_add_user_action(&mut self, name: &str, pin: &str, ctx: egui::Context) {
        if !self.is_admin_logged_in() {
            self.set_status("Only Keera can add users.", true);
            return;
        }
        match self.accounts.add_user(name, pin) {
            Ok(created) => {
                if let Some(av) = self.admin_new_user_avatar.take() {
                    let _ = self.accounts.set_avatar(&created.id, Some(av));
                }
                if let Err(e) = self.accounts.save() {
                    self.set_status(format!("Failed saving accounts: {e}"), true);
                    return;
                }
                self.admin_new_user_name.clear();
                self.admin_new_user_pin.clear();
                self.set_status(format!("Added user '{}'", created.name), false);
                self.push_admin_accounts_to_server(ctx, None, Vec::new());
            }
            Err(e) => self.set_status(e.to_string(), true),
        }
    }

    pub fn set_profile_avatar_action(
        &mut self,
        target_id: &str,
        avatar: Option<String>,
        ctx: egui::Context,
    ) {
        let Some(active) = self.logged_in_user.clone() else {
            return;
        };
        if active.id != target_id && !active.is_admin {
            self.set_status("Only Keera can edit another user's photo.", true);
            return;
        }
        if let Err(e) = self.accounts.set_avatar(target_id, avatar.clone()) {
            self.set_status(e.to_string(), true);
            return;
        }
        if let Err(e) = self.accounts.save() {
            self.set_status(format!("Failed saving avatar locally: {e}"), true);
            return;
        }
        if let Some(ref mut cur) = self.logged_in_user {
            if cur.id == target_id {
                cur.avatar = avatar.clone();
            }
        }
        self.set_status("Updated profile photo.", false);

        let Some(base_url) = self.sync_config.normalized_url() else {
            return;
        };
        if active.id == target_id {
            if let Some(pin_hash) = self.logged_in_pin_hash.clone() {
                self.account_sync_in_flight = true;
                let pid = target_id.to_string();
                let tx = self.tx.clone();
                thread::spawn(move || {
                    let res = push_user_avatar(&base_url, &pid, &pin_hash, avatar.as_deref())
                        .map_err(|e| e.to_string());
                    let _ = tx.send(WorkerEvent::UserAvatarPushed {
                        profile_id: pid,
                        result: res,
                    });
                    ctx.request_repaint();
                });
            }
        } else if active.is_admin {
            self.push_admin_accounts_to_server(ctx, None, Vec::new());
        }
    }

    pub fn upload_profile_avatar_action(&mut self, target_id: &str, ctx: egui::Context) {
        match pick_avatar_image_file() {
            Ok(Some(path)) => match encode_custom_avatar_from_path(&path) {
                Ok(encoded) => self.set_profile_avatar_action(target_id, Some(encoded), ctx),
                Err(e) => self.set_status(format!("Could not load photo: {e}"), true),
            },
            Ok(None) => {}
            Err(e) => self.set_status(e.to_string(), true),
        }
    }

    pub fn handle_dropped_avatar_files(&mut self, ctx: &egui::Context) {
        if !matches!(self.tab, NavTab::Users | NavTab::Profile | NavTab::Settings) {
            return;
        }
        let dropped = ctx.input(|i| i.raw.dropped_files.clone());
        let Some(file) = dropped.into_iter().next() else {
            return;
        };
        let target_id = self
            .admin_avatar_target_id
            .clone()
            .or_else(|| self.logged_in_user.as_ref().map(|u| u.id.clone()));
        let Some(target_id) = target_id else {
            return;
        };
        let encoded = if let Ok(bytes) = file.bytes() {
            encode_custom_avatar_from_bytes(&bytes)
        } else {
            encode_custom_avatar_from_path(file.path())
        };
        match encoded {
            Ok(av) => self.set_profile_avatar_action(&target_id, Some(av), ctx.clone()),
            Err(e) => self.set_status(format!("Could not use dropped image: {e}"), true),
        }
    }

    pub fn admin_rename_user_action(&mut self, id: &str, new_name: &str, ctx: egui::Context) {
        if !self.is_admin_logged_in() {
            self.set_status("Only Keera can rename users.", true);
            return;
        }
        match self.accounts.rename_user(id, new_name) {
            Ok(()) => {
                let _ = self.accounts.save();
                if let Some(ref mut cur) = self.logged_in_user {
                    if cur.id == id {
                        cur.name = new_name.trim().to_string();
                    }
                }
                self.set_status(format!("Renamed user to '{}'", new_name.trim()), false);
                self.push_admin_accounts_to_server(ctx, None, Vec::new());
            }
            Err(e) => self.set_status(e.to_string(), true),
        }
    }

    pub fn change_own_pin_action(&mut self, ctx: egui::Context) {
        let Some(active) = self.logged_in_user.clone() else {
            return;
        };
        let lang = self.lang();
        let current_pin = normalize_pin_digits(self.profile_current_pin_input.trim());
        let new_pin = normalize_pin_digits(self.profile_new_pin_input.trim());
        let confirm_pin = normalize_pin_digits(self.profile_confirm_pin_input.trim());

        if !is_valid_pin(&current_pin) || !is_valid_pin(&new_pin) || !is_valid_pin(&confirm_pin) {
            self.profile_pin_error = Some(t_raw(lang, "accounts.pin_invalid").to_string());
            return;
        }
        if new_pin != confirm_pin {
            self.profile_pin_error = Some(t_raw(lang, "accounts.pin_mismatch").to_string());
            return;
        }

        let current_pin_hash = hash_pin(&active.id, &current_pin);
        let expected_hash = self
            .logged_in_pin_hash
            .as_deref()
            .filter(|h| !h.is_empty())
            .or_else(|| {
                self.accounts
                    .find(&active.id)
                    .map(|p| p.pin_hash.as_str())
                    .filter(|h| !h.is_empty())
            });
        if expected_hash != Some(current_pin_hash.as_str()) {
            self.profile_pin_error = Some(t_raw(lang, "accounts.pin_wrong_current").to_string());
            return;
        }

        let new_pin_hash = hash_pin(&active.id, &new_pin);
        self.profile_pin_error = None;

        if let Some(base_url) = self.sync_config.normalized_url() {
            self.account_sync_in_flight = true;
            let pid = active.id.clone();
            let is_admin = active.is_admin;
            let mut admin_fallback_accounts = if is_admin {
                let mut cloned = self.accounts.clone();
                let _ = cloned.change_pin(&pid, &new_pin);
                Some(cloned.profiles)
            } else {
                None
            };
            let tx = self.tx.clone();
            thread::spawn(move || {
                let res = match push_user_pin(&base_url, &pid, &current_pin_hash, &new_pin_hash) {
                    Ok(updated) => Ok(updated),
                    Err(e) => {
                        let msg = e.to_string();
                        if msg.contains("HTTP 404") || msg.contains("Not found") {
                            if let Some(accs) = admin_fallback_accounts.take() {
                                match push_admin_accounts_as(
                                    &base_url,
                                    &pid,
                                    &current_pin_hash,
                                    &accs,
                                    &[],
                                ) {
                                    Ok(_) => accs
                                        .iter()
                                        .find(|u| u.id == pid)
                                        .map(PublicProfile::from)
                                        .ok_or_else(|| "Updated profile missing".to_string()),
                                    Err(err) => Err(err.to_string()),
                                }
                            } else {
                                Err("Sync server needs to be updated with /profile/pin (redeploy server/cloudflare-worker.js).".to_string())
                            }
                        } else {
                            Err(msg)
                        }
                    }
                };
                let _ = tx.send(WorkerEvent::UserPinPushed {
                    profile_id: pid,
                    new_pin_hash,
                    result: res,
                });
                ctx.request_repaint();
            });
            return;
        }

        match self.accounts.change_pin(&active.id, &new_pin) {
            Ok(()) => {
                if let Err(e) = self.accounts.save() {
                    self.profile_pin_error = Some(format!("Failed saving password locally: {e}"));
                    return;
                }
                self.logged_in_pin_hash = Some(new_pin_hash.clone());
                if let Some(ref mut cur) = self.logged_in_user {
                    cur.pin_hash = new_pin_hash;
                    cur.using_default_pin = false;
                    cur.updated_at = unix_now();
                }
                self.persist_active_session_if_remembered();
                self.profile_current_pin_input.clear();
                self.profile_new_pin_input.clear();
                self.profile_confirm_pin_input.clear();
                self.profile_pin_error = None;
                self.set_status(t_raw(lang, "accounts.pin_updated").to_string(), false);
            }
            Err(e) => {
                self.profile_pin_error = Some(e.to_string());
            }
        }
    }

    pub fn admin_change_pin_action(&mut self, id: &str, new_pin: &str, ctx: egui::Context) {
        if !self.is_admin_logged_in() {
            self.set_status("Only Keera can change user PINs.", true);
            return;
        }
        let is_self = self.logged_in_user.as_ref().is_some_and(|u| u.id == id);
        match self.accounts.change_pin(id, new_pin) {
            Ok(()) => {
                let _ = self.accounts.save();
                let new_hash = self.accounts.find(id).map(|u| u.pin_hash.clone());
                if is_self {
                    if let Some(ref mut cur) = self.logged_in_user {
                        cur.using_default_pin = false;
                        if let Some(ref h) = new_hash {
                            cur.pin_hash = h.clone();
                        }
                    }
                    // Update local hash immediately if offline; server push uses current logged_in_pin_hash first!
                    if self.sync_config.normalized_url().is_none() {
                        self.logged_in_pin_hash = new_hash.clone();
                    }
                }
                self.admin_edit_pins.insert(id.to_string(), String::new());
                let uname = self
                    .accounts
                    .find(id)
                    .map(|u| u.name.clone())
                    .unwrap_or_else(|| id.to_string());
                self.set_status(format!("Updated 4-digit PIN for '{uname}'"), false);
                self.push_admin_accounts_to_server(
                    ctx,
                    if is_self { new_hash } else { None },
                    Vec::new(),
                );
            }
            Err(e) => self.set_status(e.to_string(), true),
        }
    }

    pub fn admin_delete_user_action(&mut self, id: &str, ctx: egui::Context) {
        if !self.is_admin_logged_in() {
            self.set_status("Only Keera can delete users.", true);
            return;
        }
        match self.accounts.delete_user(id) {
            Ok(()) => {
                let _ = self.accounts.save();
                self.admin_edit_names.remove(id);
                self.admin_edit_pins.remove(id);
                self.set_status(format!("Deleted user '{id}'"), false);
                self.push_admin_accounts_to_server(ctx, None, vec![id.to_string()]);
            }
            Err(e) => self.set_status(e.to_string(), true),
        }
    }

    pub fn continue_watching_entries(&self) -> Vec<HistoryEntry> {
        self.history
            .iter()
            .filter(|entry| {
                !is_entry_hidden_from_cw(entry, &self.cw_hidden)
                    && !(entry.anilist_id.starts_with("mv_") && entry.resume.is_none())
            })
            .cloned()
            .collect()
    }

    fn is_entry_currently_playing(&self, entry: &HistoryEntry) -> bool {
        if self.settings.player == PlayerKind::Mpv && is_mpv_ipc_alive(&entry.anilist_id) {
            return true;
        }
        self.active_session.as_ref().is_some_and(|s| {
            s.anime.anilist_id == entry.anilist_id
                && s.episode == entry.ep_no
                && unix_now().saturating_sub(entry.timestamp) < 15
        })
    }

    pub fn reconcile_continue_watching(&mut self) {
        let now = unix_now();
        let mut to_hide: Vec<(String, String, u64)> = Vec::new();
        for entry in &self.history {
            if is_entry_hidden_from_cw(entry, &self.cw_hidden) {
                continue;
            }
            let playing = self.is_entry_currently_playing(entry);
            if entry.anilist_id.starts_with("mv_") {
                let movie_eps = ["1".to_string()];
                if should_auto_hide_finished_entry(entry, &movie_eps, now, playing) {
                    to_hide.push((
                        entry.anilist_id.clone(),
                        entry.ep_no.clone(),
                        entry.timestamp,
                    ));
                }
                continue;
            }
            if let Some(eps) = self.episode_lists_cache.get(&entry.anilist_id) {
                if should_auto_hide_finished_entry(entry, eps, now, playing) {
                    to_hide.push((
                        entry.anilist_id.clone(),
                        entry.ep_no.clone(),
                        entry.timestamp,
                    ));
                }
            }
        }
        for (al_id, ep_no, ts) in to_hide {
            if hide_cw_entry(&al_id, &ep_no, ts, false).is_ok() {
                let eff = unix_now().max(ts).max(1);
                self.cw_hidden.insert(
                    al_id,
                    HiddenCwEntry {
                        ep_no,
                        history_timestamp: eff,
                        hidden_at: eff,
                    },
                );
            }
        }
    }

    pub fn check_missing_history_episodes(&mut self, ctx: egui::Context) {
        let mut missing: Vec<(String, AnimeSearchResult)> = Vec::new();
        for entry in &self.history {
            if is_entry_hidden_from_cw(entry, &self.cw_hidden) || entry.resume.is_some() {
                continue;
            }
            let al = extract_anilist_id(&entry.anilist_id).to_string();
            if al.is_empty()
                || self.episode_lists_cache.contains_key(&al)
                || self.history_ep_check_inflight.contains(&al)
                || self.history_ep_checked_failed.contains(&al)
            {
                continue;
            }
            self.history_ep_check_inflight.insert(al.clone());
            let mut anime = self.resolve_or_placeholder_anime(&al);
            if anime.title.starts_with("AniList #") && !entry.title.is_empty() {
                anime.title = entry.title.clone();
            }
            missing.push((al, anime));
        }
        if missing.is_empty() {
            return;
        }
        let base = self.settings.miruro_base.clone();
        let tx = self.tx.clone();
        thread::spawn(move || {
            for (al, mut anime) in missing {
                if anime.is_movie() {
                    let _ = tx.send(WorkerEvent::HistoryEpisodesChecked {
                        anilist_id: al,
                        anime: None,
                        episodes: Ok(vec!["1".to_string()]),
                    });
                    ctx.request_repaint();
                    continue;
                }
                if anime.is_series() {
                    let (resolved_anime, episodes) = if let Some(imdb) = extract_imdb_id_from_result(&anime) {
                        match cinemeta_fetch_meta(&imdb, MediaKind::Series) {
                            Ok((meta_item, seps)) => {
                                let tokens: Vec<String> = seps.into_iter().map(|e| e.token).collect();
                                (Some(meta_item), Ok(tokens))
                            }
                            Err(e) => (None, Err(e.to_string())),
                        }
                    } else {
                        (None, Err("Missing IMDb ID".to_string()))
                    };
                    let _ = tx.send(WorkerEvent::HistoryEpisodesChecked {
                        anilist_id: al,
                        anime: resolved_anime,
                        episodes,
                    });
                    ctx.request_repaint();
                    continue;
                }
                let mut resolved_anime = None;
                if anime.miruro_id.is_empty() {
                    if let Ok(list) = miruro_search(&anime.title, false, &base) {
                        if let Some(m) = list
                            .iter()
                            .find(|a| extract_anilist_id(&a.anime_id) == al)
                            .cloned()
                            .or_else(|| list.into_iter().next())
                        {
                            anime = m;
                            resolved_anime = Some(anime.clone());
                        }
                    }
                }
                let episodes = if anime.miruro_id.is_empty() {
                    Err("Could not resolve anime on Miruro".to_string())
                } else {
                    miruro_episodes(&anime.anime_id, &base).map_err(|e| e.to_string())
                };
                let _ = tx.send(WorkerEvent::HistoryEpisodesChecked {
                    anilist_id: al,
                    anime: resolved_anime,
                    episodes,
                });
                ctx.request_repaint();
            }
        });
    }

    fn purge_stale_deleted_cw_resume_files(&mut self) {
        let now = unix_now();
        self.recently_deleted_cw
            .retain(|_, &mut ts| now.saturating_sub(ts) <= 300);
        if self.recently_deleted_cw.is_empty() && self.cw_hidden.is_empty() {
            return;
        }
        let rdir = resume_dir();
        let Ok(entries) = std::fs::read_dir(&rdir) else {
            return;
        };
        for entry in entries.flatten() {
            let path = entry.path();
            if !path.is_file() {
                continue;
            }
            let Some(fname) = path.file_name().and_then(|n| n.to_str()) else {
                continue;
            };
            if !fname.ends_with(".conf") {
                continue;
            }
            let Some((al_id, _)) = parse_resume_filename_key(fname) else {
                continue;
            };
            let recent_del = self.recently_deleted_cw.get(&al_id).copied().unwrap_or(0);
            let hidden_del = self
                .cw_hidden
                .get(&al_id)
                .map(HiddenCwEntry::effective_hidden_at)
                .unwrap_or(0);
            let cutoff = if recent_del > 0 {
                recent_del.saturating_add(2)
            } else {
                hidden_del
            };
            if cutoff == 0 {
                continue;
            }
            let saved_at = std::fs::read_to_string(&path)
                .ok()
                .map(|t| parse_resume_saved_at(&t))
                .unwrap_or(0);
            if saved_at <= cutoff {
                let _ = std::fs::remove_file(&path);
            }
        }
    }

    pub fn refresh_history(&mut self) {
        self.cw_hidden = load_cw_hidden();
        self.purge_stale_deleted_cw_resume_files();
        self.history = load_history();
        self.episode_resumes = load_all_resumes_by_anime();
        self.last_history_sig = history_fs_signature();
        self.last_resume_files_snapshot = snapshot_resume_files();
        self.last_hist_file_mtime = hist_file_mtime();
        for alert in &mut self.watching_alerts {
            alert.watched_ep = self
                .history
                .iter()
                .find(|h| h.anilist_id == alert.anilist_id)
                .map(|h| h.ep_no.clone());
        }
        self.reconcile_continue_watching();
    }

    fn poll_history_changes(&mut self, ctx: &egui::Context) {
        let focused_now = ctx.input(|i| i.focused);
        let gained_focus = focused_now && !self.was_window_focused;
        let lost_focus = !focused_now && self.was_window_focused;
        self.was_window_focused = focused_now;

        if self.active_session.is_some() {
            ctx.request_repaint_after(Duration::from_secs(2));
        }

        if lost_focus
            && self.logged_in_user.is_some()
            && self.sync_config.normalized_url().is_some()
        {
            if self.pending_sync_debounce_at.take().is_some() {
                let mark = self.pending_playback_sync_mark.take();
                self.sync_active_profile_with_force(ctx.clone(), true, mark);
            } else if let Some(ref session) = self.active_session {
                let al = extract_anilist_id(&session.anime.anilist_id).to_string();
                let fname = format!("al_{al}_ep_{}.conf", session.episode);
                let mark = snapshot_resume_files()
                    .get(&fname)
                    .map(|(pos, _, _)| (al.clone(), session.episode.clone(), *pos, false));
                if let Some(m) = mark {
                    self.sync_active_profile_with_force(ctx.clone(), true, Some(m));
                }
            }
        }

        if let Some(debounce_at) = self.pending_sync_debounce_at {
            let debounce_dur = Duration::from_millis(1200);
            let elapsed = debounce_at.elapsed();
            if elapsed >= debounce_dur && self.logged_in_user.is_some() {
                self.pending_sync_debounce_at = None;
                if self.sync_config.normalized_url().is_some() {
                    let mark = self.pending_playback_sync_mark.take();
                    self.sync_active_profile_with_force(ctx.clone(), true, mark);
                }
            } else if self.logged_in_user.is_some() {
                ctx.request_repaint_after(
                    debounce_dur.saturating_sub(elapsed) + Duration::from_millis(50),
                );
            }
        }

        if gained_focus || self.last_auto_clean_check.elapsed() >= Duration::from_secs(1800) {
            self.run_downloads_auto_clean_pass_with_ctx(Some(ctx.clone()));
        }
        self.poll_night_audio_state();
        self.poll_bookmark_triggers(ctx);
        self.poll_watched_episode_events(ctx);

        if !gained_focus && self.last_history_poll.elapsed() < Duration::from_secs(2) {
            return;
        }
        self.last_history_poll = Instant::now();

        let sig = history_fs_signature();
        let has_pending_finished_check = self.history.iter().any(|e| {
            !is_entry_hidden_from_cw(e, &self.cw_hidden)
                && e.resume.is_none()
                && self.episode_lists_cache.contains_key(&e.anilist_id)
        });
        if sig != self.last_history_sig || gained_focus {
            let changed = sig != self.last_history_sig;
            let mut immediate_force_mark: Option<(String, String, f64, bool)> = None;
            let mut periodic_mark: Option<(String, String, f64, bool)> = None;
            let mut hist_changed = false;

            if changed {
                let new_snap = snapshot_resume_files();
                let new_hist_mtime = hist_file_mtime();
                hist_changed = new_hist_mtime != self.last_hist_file_mtime;

                for (fname, _) in &self.last_resume_files_snapshot {
                    if !new_snap.contains_key(fname) {
                        if let Some((media_id, ep)) = parse_resume_filename_key(fname) {
                            immediate_force_mark = Some((media_id, ep, 0.0, true));
                        }
                    }
                }
                for (fname, (pos, saved_at, trigger)) in &new_snap {
                    let prev = self.last_resume_files_snapshot.get(fname);
                    let file_changed = prev
                        .map(|(p_pos, p_ts, p_trig)| {
                            (*pos - *p_pos).abs() >= 0.5 || saved_at != p_ts || trigger != p_trig
                        })
                        .unwrap_or(true);
                    if file_changed {
                        if let Some((media_id, ep)) = parse_resume_filename_key(fname) {
                            if matches!(trigger.as_str(), "pause" | "seek" | "exit") {
                                immediate_force_mark = Some((media_id, ep, *pos, false));
                            } else {
                                periodic_mark = Some((media_id, ep, *pos, false));
                            }
                        }
                    }
                }
            }

            self.refresh_history();
            if hist_changed {
                if let (Some(sess), Some(latest)) = (self.active_session.as_ref(), self.history.first()) {
                    let same_media = (!sess.anime.anilist_id.is_empty()
                        && !latest.anilist_id.is_empty()
                        && extract_anilist_id(&sess.anime.anilist_id)
                            == extract_anilist_id(&latest.anilist_id))
                        || (!sess.anime.title.is_empty()
                            && sess.anime.title.eq_ignore_ascii_case(&latest.title));
                    if same_media && !latest.ep_no.trim().is_empty() && latest.ep_no != sess.episode {
                        self.apply_in_player_episode_switch(latest.ep_no.clone());
                    }
                }
            }
            self.check_missing_history_episodes(ctx.clone());
            if changed {
                if let Some(ref user) = self.logged_in_user {
                    touch_profile_local_update(&user.id);
                }
                if self.logged_in_user.is_some() && self.sync_config.normalized_url().is_some() {
                    if gained_focus {
                        self.pending_sync_debounce_at = None;
                        self.sync_active_profile_with_force(ctx.clone(), true, immediate_force_mark);
                    } else if let Some(mark) = immediate_force_mark {
                        self.pending_sync_debounce_at = None;
                        self.sync_active_profile_with_force(ctx.clone(), true, Some(mark));
                    } else if hist_changed {
                        self.pending_sync_debounce_at = Some(Instant::now());
                    } else if let Some(pmark) = periodic_mark {
                        if self
                            .last_periodic_playback_sync_at
                            .is_none_or(|t| t.elapsed() >= Duration::from_secs(180))
                        {
                            self.last_periodic_playback_sync_at = Some(Instant::now());
                            self.sync_active_profile_with_force(ctx.clone(), false, Some(pmark));
                        }
                    }
                }
            } else if gained_focus
                && self.logged_in_user.is_some()
                && self.sync_config.normalized_url().is_some()
                && self
                    .last_cloud_sync_at
                    .is_none_or(|t| t.elapsed() >= Duration::from_secs(5))
            {
                let force_retry = self.pending_offline_sync;
                self.sync_active_profile_with_force(ctx.clone(), force_retry, None);
            }
        } else if has_pending_finished_check {
            self.reconcile_continue_watching();
        } else if self.logged_in_user.is_some()
            && self.sync_config.normalized_url().is_some()
            && ((self.pending_offline_sync
                && !self.sync_in_flight
                && self
                    .last_cloud_sync_at
                    .is_none_or(|t| t.elapsed() >= Duration::from_secs(20)))
                || self
                    .last_cloud_sync_at
                    .is_none_or(|t| t.elapsed() >= Duration::from_secs(180)))
        {
            let force_retry = self.pending_offline_sync;
            self.sync_active_profile_with_force(ctx.clone(), force_retry, None);
        }
    }

    pub fn prune_untracked_alerts(&mut self) {
        let tracked: HashSet<String> = self.tracked_latest_anime_ids().into_iter().collect();
        let dropped = self.library.dropped_anime_ids();
        self.watching_alerts.retain(|a| {
            !dropped.contains(&a.anilist_id)
                && (tracked.contains(&a.anilist_id)
                    || a.source_anilist_id
                        .as_ref()
                        .is_some_and(|src| tracked.contains(src)))
        });
    }

    pub fn clear_history_action(&mut self) {
        let now = unix_now().max(1);
        for e in &self.history {
            let al = extract_anilist_id(&e.anilist_id).to_string();
            if !al.is_empty() {
                self.recently_deleted_cw.insert(al, now.max(e.timestamp));
            }
        }
        self.last_synced_playback = None;
        self.pending_playback_sync_mark = None;
        match hide_all_cw_entries(&self.history) {
            Ok(()) => {
                self.refresh_history();
                self.mark_profile_dirty_and_sync();
                self.set_status(
                    "Cleared Continue Watching (Latest Episodes tracking preserved).",
                    false,
                );
            }
            Err(e) => self.set_status(format!("Failed clearing Continue Watching: {e}"), true),
        }
    }

    pub fn remove_history_item(&mut self, anilist_id: &str, title: &str, _ctx: &egui::Context) {
        let al = extract_anilist_id(anilist_id).to_string();
        let (ep_no, ts) = self
            .history
            .iter()
            .find(|h| h.anilist_id == al)
            .map(|h| (h.ep_no.clone(), h.timestamp))
            .unwrap_or_else(|| (String::new(), unix_now()));
        let del_ts = unix_now().max(ts).max(1);
        if !al.is_empty() {
            self.recently_deleted_cw.insert(al.clone(), del_ts);
        }
        if self
            .last_synced_playback
            .as_ref()
            .is_some_and(|(mid, _, _, _)| extract_anilist_id(mid) == al)
        {
            self.last_synced_playback = None;
        }
        if self
            .pending_playback_sync_mark
            .as_ref()
            .is_some_and(|(mid, _, _, _)| extract_anilist_id(mid) == al)
        {
            self.pending_playback_sync_mark = None;
        }
        match hide_cw_entry(&al, &ep_no, ts, true) {
            Ok(()) => {
                self.refresh_history();
                self.mark_profile_dirty_and_sync();
                self.set_status(
                    format!(
                        "Removed '{title}' from Continue Watching (Latest Episodes tracking kept)."
                    ),
                    false,
                );
            }
            Err(e) => self.set_status(format!("Failed removing '{title}': {e}"), true),
        }
    }

    pub fn adjust_active_subtitle_delay(&mut self, delta_secs: f64) {
        let Some(ref mut session) = self.active_session else {
            return;
        };
        if let Ok(new_delay) = send_mpv_sub_delay_delta(&session.anime.anilist_id, delta_secs) {
            session.manual_sub_shift_ms = (new_delay * 1000.0).round() as i64;
            save_sub_delay_ms(&session.anime.anilist_id, session.manual_sub_shift_ms);
            self.set_status(
                format!("Adjusted live mpv subtitle delay to {new_delay:+.2}s"),
                false,
            );
            return;
        }
        if let Some(sub_path) = session
            .resolved_subtitle
            .as_player_arg()
            .filter(|s| !s.starts_with("http"))
        {
            let delta_ms = (delta_secs * 1000.0).round() as i64;
            match shift_subtitle_file(std::path::Path::new(&sub_path), delta_ms) {
                Ok(()) => {
                    session.manual_sub_shift_ms += delta_ms;
                    save_sub_delay_ms(&session.anime.anilist_id, session.manual_sub_shift_ms);
                    let total_secs = session.manual_sub_shift_ms as f64 / 1000.0;
                    self.set_status(
                        format!(
                            "Shifted subtitle file by {delta_secs:+.2}s (total manual shift {total_secs:+.2}s; click Replay to apply)"
                        ),
                        false,
                    );
                }
                Err(e) => self.set_status(format!("Subtitle shift failed: {e}"), true),
            }
        } else {
            self.set_status(
                "Use z / x inside mpv to adjust remote subtitle timing live.",
                false,
            );
        }
    }

    pub fn reset_active_subtitle_delay(&mut self) {
        let Some(ref mut session) = self.active_session else {
            return;
        };
        if let Ok(new_delay) = send_mpv_sub_delay_reset(&session.anime.anilist_id) {
            session.manual_sub_shift_ms = (new_delay * 1000.0).round() as i64;
            save_sub_delay_ms(&session.anime.anilist_id, session.manual_sub_shift_ms);
            self.set_status(
                format!("Reset live mpv subtitle delay to {new_delay:+.2}s"),
                false,
            );
            return;
        }
        if session.manual_sub_shift_ms != 0 {
            if let Some(sub_path) = session
                .resolved_subtitle
                .as_player_arg()
                .filter(|s| !s.starts_with("http"))
            {
                let revert_ms = -session.manual_sub_shift_ms;
                match shift_subtitle_file(std::path::Path::new(&sub_path), revert_ms) {
                    Ok(()) => {
                        session.manual_sub_shift_ms = 0;
                        save_sub_delay_ms(&session.anime.anilist_id, 0);
                        self.set_status(
                            "Reset manual subtitle file shift back to 0.00s (click Replay to apply)",
                            false,
                        );
                    }
                    Err(e) => self.set_status(format!("Subtitle reset failed: {e}"), true),
                }
                return;
            }
        }
        save_sub_delay_ms(&session.anime.anilist_id, 0);
        self.set_status("Subtitle delay is already at 0.00s.", false);
    }

    pub fn force_auto_translate_active_subtitle(&mut self, ctx: egui::Context) {
        let Some(ref session) = self.active_session else {
            return;
        };
        let en_url = session
            .candidates
            .get(session.selected_index)
            .and_then(|c| match &c.subtitle {
                crate::models::RawSubtitleRef::AutoTranslateEnglish(u) => Some(u.clone()),
                _ => None,
            })
            .or_else(|| {
                session.candidates.iter().find_map(|c| match &c.subtitle {
                    crate::models::RawSubtitleRef::AutoTranslateEnglish(u) => Some(u.clone()),
                    _ => None,
                })
            });
        let Some(url) = en_url else {
            self.set_status("No English reference subtitle found on this stream.", true);
            return;
        };
        let opt = ArabicSubOption {
            provider: "Auto-Translate".to_string(),
            label: "EN -> AR Auto".to_string(),
            origin: ArabicSubOrigin::StreamAutoTranslateEnglish { url },
        };
        self.apply_active_subtitle_option(opt, ctx);
    }

    pub fn load_active_subtitle_options(&mut self, force: bool, ctx: egui::Context) {
        let Some(ref session) = self.active_session else {
            return;
        };
        let key = (session.anime.anime_id.clone(), session.episode.clone());
        if !force
            && self.sub_picker_key.as_ref() == Some(&key)
            && !self.sub_picker_options.is_empty()
        {
            return;
        }
        self.sub_picker_key = Some(key);
        self.sub_picker_loading = true;
        self.sub_picker_options.clear();

        let anime = session.anime.clone();
        let ep = session.episode.clone();
        let cands = session.candidates.clone();
        let idx = session.selected_index;
        let settings = self.settings.clone();
        let tx = self.tx.clone();
        thread::spawn(move || {
            let options = list_media_arabic_subtitles(&anime, &ep, &cands, idx, &settings);
            let _ = tx.send(WorkerEvent::ArabicSubOptionsLoaded {
                anime_id: anime.anime_id,
                episode: ep,
                options,
            });
            ctx.request_repaint();
        });
    }

    pub fn apply_active_subtitle_option(&mut self, opt: ArabicSubOption, ctx: egui::Context) {
        let Some(ref session) = self.active_session else {
            return;
        };
        let anime = session.anime.clone();
        let ep = session.episode.clone();
        let cands = session.candidates.clone();
        let idx = session.selected_index;
        let settings = self.settings.clone();
        self.sub_picker_loading = true;
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = apply_arabic_subtitle_option(&anime, &ep, &opt, idx, &cands, &settings)
                .map_err(|e| e.to_string());
            if let Ok(ref sub) = res {
                save_sub_delay_ms(&anime.anilist_id, 0);
                if let Some(sub_arg) = sub.as_player_arg() {
                    let _ = attach_mpv_subtitle_ex(&anime.anilist_id, &sub_arg, true);
                }
            }
            let _ = tx.send(WorkerEvent::SubtitleSwitched {
                anime_id: anime.anime_id,
                episode: ep,
                result: res,
            });
            ctx.request_repaint();
        });
    }

    pub fn clear_and_refetch_active_subtitle(&mut self, ctx: egui::Context) {
        let Some(ref session) = self.active_session else {
            return;
        };
        let anime = session.anime.clone();
        let ep = session.episode.clone();
        let mode = session.mode;
        let idx = session.selected_index;
        let cands = session.candidates.clone();
        let settings = self.settings.clone();
        self.sub_picker_loading = true;
        self.sub_picker_options.clear();
        self.sub_picker_key = None;
        let tx = self.tx.clone();
        thread::spawn(move || {
            clear_media_subtitle_cache(&anime, &ep);
            let sub =
                resolve_media_subtitle_with_candidates(&anime, &ep, mode, idx, &cands, &settings);
            save_sub_delay_ms(&anime.anilist_id, 0);
            if let Some(sub_arg) = sub.as_player_arg() {
                let _ = attach_mpv_subtitle_ex(&anime.anilist_id, &sub_arg, true);
            }
            let _ = tx.send(WorkerEvent::SubtitleSwitched {
                anime_id: anime.anime_id,
                episode: ep,
                result: Ok(sub),
            });
            ctx.request_repaint();
        });
    }

    pub fn resolve_or_placeholder_anime(&self, anilist_id: &str) -> AnimeSearchResult {
        let al = extract_anilist_id(anilist_id);
        if let Some(found) = self.library.get_anime(al) {
            return found.clone();
        }
        let media_kind = if al.starts_with("mv_") {
            MediaKind::Movie
        } else if al.starts_with("tv_") {
            MediaKind::Series
        } else {
            MediaKind::Anime
        };
        let imdb_id = al
            .strip_prefix("mv_")
            .or_else(|| al.strip_prefix("tv_"))
            .filter(|s| s.starts_with("tt"))
            .map(str::to_string);
        let hist_title = self
            .history
            .iter()
            .find(|h| h.anilist_id == al)
            .map(|h| h.title.clone())
            .unwrap_or_else(|| format!("AniList #{al}"));
        AnimeSearchResult {
            anime_id: if media_kind.is_cinema() {
                al.to_string()
            } else {
                format!("{al}::")
            },
            anilist_id: al.to_string(),
            miruro_id: String::new(),
            mal_id: String::new(),
            title: hist_title,
            english_title: None,
            romaji_title: None,
            format: match media_kind {
                MediaKind::Movie => Some("MOVIE".to_string()),
                MediaKind::Series => Some("SERIES".to_string()),
                MediaKind::Anime => None,
            },
            cover_url: None,
            banner_url: None,
            score: None,
            total_episodes: if media_kind == MediaKind::Movie {
                Some(1)
            } else {
                None
            },
            season_year: None,
            genres: Vec::new(),
            description: None,
            media_kind,
            imdb_id,
            tmdb_id: None,
        }
    }

    pub fn request_missing_posters(&mut self, ctx: &egui::Context) {
        let mut need_meta: Vec<String> = Vec::new();
        let mut need_image: Vec<(String, Option<String>)> = Vec::new();

        let mut candidate_ids: Vec<String> = Vec::new();
        for h in &self.history {
            candidate_ids.push(h.anilist_id.clone());
        }
        for s in &self.search_results {
            candidate_ids.push(s.anilist_id.clone());
        }
        for a in &self.autocomplete_results {
            candidate_ids.push(a.anilist_id.clone());
        }
        for list in &self.library.status_lists {
            candidate_ids.extend(list.items.iter().cloned());
        }
        for col in &self.library.collections {
            candidate_ids.extend(col.items.iter().cloned());
        }
        for dl in &self.saved_downloads {
            if !dl.anilist_id.is_empty() {
                candidate_ids.push(dl.anilist_id.clone());
            }
        }
        for alert in &self.watching_alerts {
            if !alert.anilist_id.is_empty() {
                candidate_ids.push(alert.anilist_id.clone());
            }
        }
        for info in self.next_episode_map.values() {
            if !info.anilist_id.is_empty() {
                candidate_ids.push(info.anilist_id.clone());
            }
        }
        for rec in &self.recommendations {
            if !rec.media_id.is_empty() {
                candidate_ids.push(rec.to_anime_search_result().anilist_id);
            }
        }
        if let Some(ref friend_lib) = self.viewing_friend_library {
            for list in &friend_lib.status_lists {
                candidate_ids.extend(list.items.iter().cloned());
            }
            for col in &friend_lib.collections {
                candidate_ids.extend(col.items.iter().cloned());
            }
        }
        for fh in &self.viewing_friend_history {
            if !fh.id.is_empty() {
                candidate_ids.push(fh.id.clone());
            }
        }
        if let Some(ref sel) = self.selected_anime {
            candidate_ids.push(sel.anilist_id.clone());
        }

        let mut seen = HashSet::new();
        for raw_id in candidate_ids {
            let id = extract_anilist_id(&raw_id).to_string();
            if id.is_empty() || !seen.insert(id.clone()) {
                continue;
            }
            if self.posters.try_load_from_disk(ctx, &id) {
                if self
                    .library
                    .get_anime(&id)
                    .is_none_or(|a| a.cover_url.is_none())
                    && self.metadata_requested_ids.insert(id.clone())
                {
                    need_meta.push(id);
                }
                continue;
            }
            let cover = self
                .library
                .get_anime(&id)
                .and_then(|a| a.cover_url.clone())
                .or_else(|| {
                    self.search_results
                        .iter()
                        .find(|a| a.anilist_id == id)
                        .and_then(|a| a.cover_url.clone())
                })
                .or_else(|| {
                    self.recommendations
                        .iter()
                        .find(|r| r.to_anime_search_result().anilist_id == id)
                        .and_then(|r| r.poster_url.clone())
                })
                .or_else(|| {
                    self.viewing_friend_library
                        .as_ref()
                        .and_then(|lib| lib.get_anime(&id))
                        .and_then(|a| a.cover_url.clone())
                })
                .or_else(|| {
                    self.next_episode_map
                        .get(&id)
                        .and_then(|n| n.cover_url.clone())
                });
            if cover.is_some() {
                if !self.posters.inflight.contains(&id) && !self.posters.failed.contains(&id) {
                    self.posters.inflight.insert(id.clone());
                    need_image.push((id, cover));
                }
            } else if self.metadata_requested_ids.insert(id.clone()) {
                need_meta.push(id);
            }
        }

        if !need_meta.is_empty() {
            let tx = self.tx.clone();
            let ctx_c = ctx.clone();
            thread::spawn(move || {
                let items = fetch_anilist_metadata_batch(&need_meta);
                let _ = tx.send(WorkerEvent::MetadataBatchLoaded { items });
                ctx_c.request_repaint();
            });
        }

        if !need_image.is_empty() {
            let tx = self.tx.clone();
            let ctx_c = ctx.clone();
            thread::spawn(move || {
                for (id, url) in need_image {
                    let img = load_or_fetch_poster_bytes(&id, url.as_deref())
                        .and_then(|b| decode_poster_color_image(&b));
                    let _ = tx.send(WorkerEvent::PosterDecoded {
                        anilist_id: id,
                        image: img,
                    });
                    ctx_c.request_repaint();
                }
            });
        }
    }

    fn push_nav_entry(&mut self, entry: DesktopNavEntry) {
        self.nav_stack.push(entry);
        if self.nav_stack.len() > 20 {
            let excess = self.nav_stack.len() - 20;
            self.nav_stack.drain(..excess);
        }
    }

    pub fn navigate_back(&mut self, ctx: egui::Context) -> bool {
        let Some(entry) = self.nav_stack.pop() else {
            return false;
        };
        match entry {
            DesktopNavEntry::Tab(t) => {
                self.search_opened_from_details = false;
                self.tab = t;
                true
            }
            DesktopNavEntry::Details(anime) => {
                self.search_opened_from_details = false;
                let cached_eps = self.episode_lists_cache.get(&anime.anilist_id).cloned();
                self.selected_anime = Some(anime.clone());
                self.tab = NavTab::Details;
                self.request_missing_posters(&ctx);
                if let Some(eps) = cached_eps {
                    self.episodes = eps;
                } else {
                    self.trigger_load_episodes(anime, ctx);
                }
                true
            }
            DesktopNavEntry::Search(snap) => {
                self.search_query = snap.query;
                self.search_filters = snap.filters;
                self.media_filter = self.search_filters.media_type;
                if let MediaFilter::Anime = self.media_filter {
                    self.discover_kind = MediaKind::Anime;
                } else if let MediaFilter::Movie = self.media_filter {
                    self.discover_kind = MediaKind::Movie;
                } else if let MediaFilter::Series = self.media_filter {
                    self.discover_kind = MediaKind::Series;
                }
                self.custom_year_input = snap.custom_year_input;
                self.search_opened_from_details = snap.opened_from_details;
                self.discovery_expanded_category = None;
                self.tab = NavTab::Search;
                self.run_search_or_discover_now(ctx, false);
                true
            }
        }
    }

    pub fn open_genre_discover(&mut self, kind: MediaKind, raw_genre: &str, ctx: egui::Context) {
        if let Some(cur) = self.selected_anime.clone() {
            self.push_nav_entry(DesktopNavEntry::Details(cur));
        } else {
            self.push_nav_entry(DesktopNavEntry::Tab(self.tab));
        }
        self.search_query.clear();
        self.search_input_error = false;
        self.autocomplete_open = false;
        self.autocomplete_selected_idx = None;
        self.autocomplete_results.clear();
        self.last_autocomplete_edit = None;
        self.last_autocomplete_sent.clear();
        self.pending_filter_debounce = None;
        self.discovery_expanded_category = None;
        self.custom_year_input.clear();
        self.search_filter_modal_open = false;

        self.search_filters = SearchFilters::for_genre(kind, raw_genre);
        self.media_filter = self.search_filters.media_type;
        self.discover_kind = kind;
        self.search_opened_from_details = true;
        self.tab = NavTab::Search;
        self.run_search_or_discover_now(ctx, false);
    }

    pub fn schedule_search_or_filter_refresh(&mut self, ctx: egui::Context) {
        self.pending_filter_debounce = Some(Instant::now());
        ctx.request_repaint_after(Duration::from_millis(50));
    }

    pub fn reapply_client_filters(&mut self) {
        let has_query = !self.search_query.trim().is_empty();
        self.search_results = apply_client_filters_and_sort(
            &self.raw_search_results,
            &self.search_item_meta,
            &self.search_filters,
            has_query,
        );
    }

    pub fn clear_filters_search_title_only(&mut self, ctx: egui::Context) {
        let has_query = !self.search_query.trim().is_empty();
        self.search_filters.clear_narrowing_filters(has_query);
        self.custom_year_input.clear();
        self.search_filter_modal_open = false;
        self.pending_filter_debounce = None;
        self.run_search_or_discover_now(ctx, false);
    }

    pub fn reset_all_search_filters(&mut self, ctx: egui::Context) {
        let has_query = !self.search_query.trim().is_empty();
        self.search_filters.reset_all(has_query);
        self.media_filter = self.search_filters.media_type;
        self.custom_year_input.clear();
        self.search_filter_modal_open = false;
        self.pending_filter_debounce = None;
        self.run_search_or_discover_now(ctx, false);
    }

    pub fn run_search_or_discover_now(&mut self, ctx: egui::Context, show_busy: bool) {
        self.pending_filter_debounce = None;
        let q = self.search_query.trim().to_string();
        if q.is_empty() {
            if self.search_filters.sort == SearchSort::Relevance {
                self.search_filters.sort = SearchSort::MostPopular;
            }
            if self.search_filters.has_active_discover_mode() {
                self.spawn_filtered_discover_request(false, ctx);
            } else {
                self.search_in_flight = false;
                self.search_loading_more = false;
                self.search_has_more = false;
                self.search_results.clear();
                self.raw_search_results.clear();
                self.search_completed_query.clear();
                self.ensure_discovery_loaded(ctx, false);
            }
            return;
        }

        if !show_busy
            && self.search_completed_query == q
            && self.search_completed_media_filter == self.search_filters.media_type
            && !self.raw_search_results.is_empty()
        {
            self.search_in_flight = false;
            self.search_has_more = false;
            self.reapply_client_filters();
            return;
        }

        self.spawn_search_request(q, show_busy, ctx);
    }

    pub fn load_more_filtered_discover(&mut self, ctx: egui::Context) {
        if self.search_loading_more || self.search_in_flight || !self.search_has_more {
            return;
        }
        if !self.search_query.trim().is_empty() {
            return;
        }
        self.spawn_filtered_discover_request(true, ctx);
    }

    fn spawn_filtered_discover_request(&mut self, append: bool, ctx: egui::Context) {
        self.search_req_seq = self.search_req_seq.wrapping_add(1);
        let seq = self.search_req_seq;
        if append {
            self.search_loading_more = true;
        } else {
            self.search_in_flight = true;
            self.search_loading_more = false;
            self.search_has_more = false;
            self.search_discover_cursor = DiscoverCursor::default();
            self.search_completed_query.clear();
        }
        let filters = self.search_filters.clone();
        let mut cursor = self.search_discover_cursor;
        let existing_ids: HashSet<String> = if append {
            self.raw_search_results
                .iter()
                .map(|i| i.anilist_id.clone())
                .collect()
        } else {
            HashSet::new()
        };
        let tx = self.tx.clone();
        thread::spawn(move || {
            if !append {
                let res = discover_filtered_unified(&filters, cursor);
                let _ = tx.send(WorkerEvent::DiscoverFilteredResults {
                    seq,
                    append: false,
                    batch_done: true,
                    results: res,
                });
                ctx.request_repaint();
                return;
            }

            let includes_anime =
                matches!(filters.media_type, MediaFilter::All | MediaFilter::Anime);
            let max_sub_batches = if includes_anime { 2usize } else { 5usize };
            let mut seen = existing_ids;
            let mut added_total = 0usize;

            for sub_idx in 0..max_sub_batches {
                if sub_idx > 0 {
                    thread::sleep(Duration::from_millis(720));
                }
                match discover_filtered_unified(&filters, cursor) {
                    Ok((items, meta, next_cursor, has_more)) => {
                        cursor = next_cursor;
                        let mut newly_added = 0usize;
                        for item in &items {
                            if seen.insert(item.anilist_id.clone()) {
                                newly_added += 1;
                            }
                        }
                        added_total += newly_added;
                        let is_last =
                            !has_more || added_total >= 100 || sub_idx + 1 >= max_sub_batches;
                        let _ = tx.send(WorkerEvent::DiscoverFilteredResults {
                            seq,
                            append: true,
                            batch_done: is_last,
                            results: Ok((items, meta, next_cursor, has_more)),
                        });
                        ctx.request_repaint();
                        if is_last {
                            break;
                        }
                    }
                    Err(err) => {
                        let _ = tx.send(WorkerEvent::DiscoverFilteredResults {
                            seq,
                            append: true,
                            batch_done: true,
                            results: Err(err),
                        });
                        ctx.request_repaint();
                        break;
                    }
                }
            }
        });
    }

    pub fn trigger_search(&mut self, ctx: egui::Context) {
        self.autocomplete_open = false;
        self.autocomplete_selected_idx = None;
        self.last_autocomplete_edit = None;
        self.pending_filter_debounce = None;
        let q = self.search_query.trim().to_string();
        if q.is_empty() {
            if self.search_filters.has_active_discover_mode() {
                self.search_input_error = false;
                self.tab = NavTab::Search;
                self.run_search_or_discover_now(ctx, false);
                return;
            }
            self.search_input_error = true;
            self.search_in_flight = false;
            self.search_completed_query.clear();
            self.set_status("Enter a title to search.", true);
            return;
        }
        self.search_input_error = false;
        self.tab = NavTab::Search;
        self.spawn_search_request(q, true, ctx);
    }

    fn spawn_search_request(&mut self, q: String, show_busy: bool, ctx: egui::Context) {
        self.search_req_seq = self.search_req_seq.wrapping_add(1);
        let seq = self.search_req_seq;
        self.search_in_flight = true;
        self.search_has_more = false;
        self.search_loading_more = false;
        if self.search_completed_query != q {
            self.search_completed_query.clear();
        }
        if show_busy {
            self.busy_message = Some(format!("Searching for '{q}'..."));
        }
        let exact = self.settings.exact_match;
        let base = self.settings.miruro_base.clone();
        let filter = self.search_filters.media_type;
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = unified_search(&q, exact, &base, filter);
            let _ = tx.send(WorkerEvent::SearchResults {
                query: q,
                media_filter: filter,
                seq,
                results: res,
            });
            ctx.request_repaint();
        });
    }

    fn maybe_run_autocomplete(&mut self, ctx: &egui::Context) {
        if let Some(edited_at) = self.pending_filter_debounce {
            if edited_at.elapsed() >= Duration::from_millis(350) {
                self.pending_filter_debounce = None;
                self.run_search_or_discover_now(ctx.clone(), false);
            } else {
                ctx.request_repaint_after(Duration::from_millis(50));
            }
        }
        let Some((ref q, edited_at)) = self.last_autocomplete_edit.clone() else {
            return;
        };
        let trimmed = q.trim().to_string();
        if self.tab == NavTab::Search {
            if trimmed.is_empty() {
                self.search_in_flight = false;
                self.search_completed_query.clear();
                self.last_autocomplete_edit = None;
                return;
            }
            if edited_at.elapsed() < Duration::from_millis(350) {
                ctx.request_repaint_after(Duration::from_millis(50));
                return;
            }
            self.last_autocomplete_edit = None;
            if self.search_completed_query != trimmed || !self.search_in_flight {
                self.spawn_search_request(trimmed, false, ctx.clone());
            }
            return;
        }
        if trimmed.chars().count() < 2 {
            self.autocomplete_open = false;
            self.autocomplete_selected_idx = None;
            self.autocomplete_results.clear();
            return;
        }
        if edited_at.elapsed() < Duration::from_millis(320) || trimmed == self.last_autocomplete_sent
        {
            return;
        }
        self.last_autocomplete_sent = trimmed.clone();
        let base = self.settings.miruro_base.clone();
        let filter = self.search_filters.media_type;
        let tx = self.tx.clone();
        let ctx_c = ctx.clone();
        thread::spawn(move || {
            if let Ok((mut list, _)) = unified_search(&trimmed, false, &base, filter) {
                list.truncate(8);
                let _ = tx.send(WorkerEvent::AutocompleteResults {
                    query: trimmed,
                    results: list,
                });
                ctx_c.request_repaint();
            }
        });
    }

    pub fn open_anime_details(
        &mut self,
        mut anime: AnimeSearchResult,
        preloaded_episodes: Option<Vec<String>>,
        ctx: egui::Context,
    ) {
        if self.tab == NavTab::Search {
            self.push_nav_entry(DesktopNavEntry::Search(DesktopSearchSnapshot {
                query: self.search_query.clone(),
                filters: self.search_filters.clone(),
                custom_year_input: self.custom_year_input.clone(),
                opened_from_details: self.search_opened_from_details,
            }));
        } else if self.tab != NavTab::Details && self.tab != NavTab::NowPlaying {
            self.push_nav_entry(DesktopNavEntry::Tab(self.tab));
        }
        self.search_filter_modal_open = false;
        self.autocomplete_open = false;
        self.autocomplete_selected_idx = None;
        if let Some(cached) = self.library.get_anime(&anime.anilist_id) {
            if anime.cover_url.is_none() {
                anime.cover_url = cached.cover_url.clone();
            }
            if anime.description.is_none() {
                anime.description = cached.description.clone();
            }
            if anime.score.is_none() {
                anime.score = cached.score;
            }
            if anime.genres.is_empty() {
                anime.genres = cached.genres.clone();
            }
            if anime.season_year.is_none() {
                anime.season_year = cached.season_year;
            }
            if anime.total_episodes.is_none() {
                anime.total_episodes = cached.total_episodes;
            }
            if anime.imdb_id.is_none() {
                anime.imdb_id = cached.imdb_id.clone();
            }
            if anime.tmdb_id.is_none() {
                anime.tmdb_id = cached.tmdb_id.clone();
            }
            if anime.media_kind == MediaKind::Anime && cached.media_kind != MediaKind::Anime {
                anime.media_kind = cached.media_kind;
            }
            if anime.miruro_id.is_empty() && !cached.miruro_id.is_empty() {
                anime.miruro_id = cached.miruro_id.clone();
                anime.anime_id = cached.anime_id.clone();
            }
        }
        self.library.upsert_anime(&anime);
        let _ = self.library.save();
        let clear_al = extract_anilist_id(&anime.anilist_id).to_string();
        if !clear_al.is_empty() {
            self.recently_deleted_cw.remove(&clear_al);
        }
        self.request_missing_posters(&ctx);

        self.selected_anime = Some(anime.clone());
        self.tab = NavTab::Details;
        self.request_missing_posters(&ctx);
        if anime.is_movie_display() {
            self.details_next_episode = None;
        } else {
            let clean_next_id = extract_anilist_id(&anime.anilist_id).trim().to_string();
            self.details_next_episode = self
                .next_episode_map
                .get(&clean_next_id)
                .cloned()
                .or_else(|| crate::next_episode::get_cached_if_fresh(&clean_next_id));
            self.fetch_details_next_episode(anime.clone(), ctx.clone());
        }
        if !anime.is_cinema() {
            self.ensure_franchise_loaded(&anime.anilist_id, ctx.clone());
            self.ensure_filler_loaded(&anime, ctx.clone());
        } else if anime.is_movie_display() {
            self.ensure_movie_franchise_loaded(&anime, ctx.clone());
        }

        if let Some(eps) = preloaded_episodes {
            self.episodes = eps;
        } else {
            self.trigger_load_episodes(anime, ctx);
        }
    }

    pub fn ensure_discovery_kind_loaded(
        &mut self,
        kind: MediaKind,
        ctx: egui::Context,
        force: bool,
    ) {
        if !force
            && (self.discovery_feeds.contains_key(&kind)
                || self.discovery_loading_kinds.contains(&kind))
        {
            return;
        }
        if force {
            self.discovery_category_pages.retain(|(k, _), _| *k != kind);
            self.discovery_category_has_more
                .retain(|(k, _), _| *k != kind);
            self.discovery_category_error = None;
        }
        self.discovery_loading_kinds.insert(kind);
        self.discovery_errors.remove(&kind);
        let tx = self.tx.clone();
        thread::spawn(move || {
            let feed = match kind {
                MediaKind::Anime => fetch_anilist_discovery_feed(),
                MediaKind::Movie | MediaKind::Series => {
                    cinemeta_discovery_feed(kind).map_err(|e| e.to_string())
                }
            };
            let _ = tx.send(WorkerEvent::DiscoveryLoaded { kind, feed });
            ctx.request_repaint();
        });
    }

    pub fn ensure_discovery_loaded(&mut self, ctx: egui::Context, force: bool) {
        match self.search_filters.media_type {
            MediaFilter::All => {
                for k in [MediaKind::Anime, MediaKind::Movie, MediaKind::Series] {
                    self.ensure_discovery_kind_loaded(k, ctx.clone(), force);
                }
            }
            MediaFilter::Anime => self.ensure_discovery_kind_loaded(MediaKind::Anime, ctx, force),
            MediaFilter::Movie => self.ensure_discovery_kind_loaded(MediaKind::Movie, ctx, force),
            MediaFilter::Series => self.ensure_discovery_kind_loaded(MediaKind::Series, ctx, force),
        }
    }

    pub fn open_discovery_category(&mut self, category: DiscoveryCategory, ctx: egui::Context) {
        let kind = self.discover_kind;
        self.discovery_expanded_category = Some(category);
        self.discovery_category_error = None;
        if self
            .discovery_category_pages
            .get(&(kind, category))
            .copied()
            .unwrap_or(0)
            == 0
        {
            self.load_more_discovery_category(category, ctx);
        }
    }

    pub fn refresh_discovery_category(&mut self, category: DiscoveryCategory, ctx: egui::Context) {
        let kind = self.discover_kind;
        self.discovery_category_pages.remove(&(kind, category));
        self.discovery_category_has_more.remove(&(kind, category));
        self.discovery_category_error = None;
        if let Some(feed) = self.discovery_feeds.get_mut(&kind) {
            feed.items_mut(category).clear();
        }
        self.load_more_discovery_category(category, ctx);
    }

    pub fn load_more_discovery_category(
        &mut self,
        category: DiscoveryCategory,
        ctx: egui::Context,
    ) {
        if self.discovery_category_loading.is_some() {
            return;
        }
        let kind = self.discover_kind;
        let next_page = self
            .discovery_category_pages
            .get(&(kind, category))
            .copied()
            .unwrap_or(0)
            + 1;
        let existing_ids: HashSet<String> = self
            .discovery_feeds
            .get(&kind)
            .map(|feed| {
                feed.items(category)
                    .iter()
                    .map(|i| i.anilist_id.clone())
                    .collect()
            })
            .unwrap_or_default();
        self.discovery_category_loading = Some((kind, category));
        self.discovery_category_error = None;
        let tx = self.tx.clone();
        thread::spawn(move || {
            let is_initial = next_page == 1;
            let max_pages = if is_initial {
                1usize
            } else if kind == MediaKind::Anime {
                2usize
            } else {
                5usize
            };
            let pace_ms = if kind == MediaKind::Anime { 720u64 } else { 680u64 };
            let mut cur_page = next_page;
            let mut seen = existing_ids;
            let mut added_total = 0usize;

            for sub_idx in 0..max_pages {
                if sub_idx > 0 {
                    thread::sleep(Duration::from_millis(pace_ms));
                }
                let result = match kind {
                    MediaKind::Anime => {
                        fetch_anilist_discovery_category_page(category, cur_page, 50)
                    }
                    MediaKind::Movie | MediaKind::Series => {
                        cinemeta_discovery_category_page(kind, category, cur_page as usize)
                            .map(|items| {
                                let has_more = items.len() >= 20;
                                (items, has_more)
                            })
                            .map_err(|e| e.to_string())
                    }
                };
                match result {
                    Ok((items, has_more)) => {
                        let mut newly_added = 0usize;
                        for item in &items {
                            if seen.insert(item.anilist_id.clone()) {
                                newly_added += 1;
                            }
                        }
                        added_total += newly_added;
                        let is_last =
                            !has_more || added_total >= 100 || sub_idx + 1 >= max_pages;
                        let _ = tx.send(WorkerEvent::DiscoveryCategoryPageLoaded {
                            kind,
                            category,
                            page: cur_page,
                            batch_done: is_last,
                            result: Ok((items, has_more)),
                        });
                        ctx.request_repaint();
                        if is_last {
                            break;
                        }
                        cur_page += 1;
                    }
                    Err(err) => {
                        let _ = tx.send(WorkerEvent::DiscoveryCategoryPageLoaded {
                            kind,
                            category,
                            page: cur_page.saturating_sub(1),
                            batch_done: true,
                            result: Err(err),
                        });
                        ctx.request_repaint();
                        break;
                    }
                }
            }
        });
    }

    fn ingest_discovery_items<'a>(
        &mut self,
        ctx: &egui::Context,
        items: impl IntoIterator<Item = &'a AnimeSearchResult>,
    ) {
        let mut images_to_fetch: Vec<(String, Option<String>)> = Vec::new();
        let mut seen = HashSet::new();
        for item in items {
            self.library.upsert_anime(item);
            if seen.insert(item.anilist_id.clone())
                && !self.posters.try_load_from_disk(ctx, &item.anilist_id)
                && item.cover_url.is_some()
                && !self.posters.inflight.contains(&item.anilist_id)
            {
                self.posters.inflight.insert(item.anilist_id.clone());
                images_to_fetch.push((item.anilist_id.clone(), item.cover_url.clone()));
            }
        }
        let _ = self.library.save();
        if !images_to_fetch.is_empty() {
            let tx = self.tx.clone();
            let ctx_c = ctx.clone();
            thread::spawn(move || {
                for (id, url) in images_to_fetch {
                    let img = load_or_fetch_poster_bytes(&id, url.as_deref())
                        .and_then(|b| decode_poster_color_image(&b));
                    let _ = tx.send(WorkerEvent::PosterDecoded {
                        anilist_id: id,
                        image: img,
                    });
                    ctx_c.request_repaint();
                }
            });
        }
    }

    pub fn ensure_filler_loaded(&mut self, anime: &AnimeSearchResult, ctx: egui::Context) {
        if anime.is_cinema() {
            return;
        }
        let al = extract_anilist_id(&anime.anilist_id).trim().to_string();
        if al.is_empty() || self.filler_cache.contains_key(&al) {
            return;
        }
        let mal_hint = if !anime.mal_id.trim().is_empty() {
            Some(anime.mal_id.trim().to_string())
        } else {
            let m = crate::miruro::extract_mal_id(&anime.anime_id).trim();
            (!m.is_empty()).then(|| m.to_string())
        };
        if let Some(cached) = crate::filler::cached_filler_map(&al, mal_hint.as_deref()) {
            if cached.is_fresh(crate::history::unix_now() as i64) {
                self.filler_cache.insert(al, cached);
                return;
            }
        }
        let is_airing = self.next_episode_map.contains_key(&al);
        let title_hints: Vec<String> = [
            Some(anime.title.clone()),
            anime.english_title.clone(),
            anime.romaji_title.clone(),
        ]
        .into_iter()
        .flatten()
        .filter(|s| !s.trim().is_empty())
        .collect();
        let tx = self.tx.clone();
        thread::spawn(move || {
            let refs: Vec<&str> = title_hints.iter().map(String::as_str).collect();
            if let Some(map) = crate::filler::fetch_or_load_filler_map_with_title(
                &al,
                mal_hint.as_deref(),
                is_airing,
                &refs,
            ) {
                let _ = tx.send(WorkerEvent::FillerMapLoaded {
                    anilist_id: al,
                    map,
                });
                ctx.request_repaint();
            }
        });
    }

    pub fn toggle_hide_filler(&mut self, anilist_id: &str) {
        let al = extract_anilist_id(anilist_id).trim().to_string();
        if al.is_empty() {
            return;
        }
        if !self.hide_filler_ids.remove(&al) {
            self.hide_filler_ids.insert(al);
        }
        crate::filler::save_hide_filler_ids(&self.hide_filler_ids);
    }

    pub fn ensure_franchise_loaded(&mut self, anilist_id: &str, ctx: egui::Context) {
        let al = extract_anilist_id(anilist_id).trim().to_string();
        if al.is_empty()
            || self.franchise_cache.contains_key(&al)
            || self.franchise_loading_id.as_deref() == Some(al.as_str())
        {
            return;
        }
        self.franchise_loading_id = Some(al.clone());
        let tx = self.tx.clone();
        thread::spawn(move || {
            let graph = fetch_anilist_franchise_graph(&al);
            let _ = tx.send(WorkerEvent::FranchiseLoaded {
                root_anilist_id: al,
                graph,
            });
            ctx.request_repaint();
        });
    }

    pub fn ensure_movie_franchise_loaded(&mut self, anime: &AnimeSearchResult, ctx: egui::Context) {
        if !anime.is_cinema() || !anime.is_movie_display() {
            return;
        }
        let key = anime.anilist_id.trim().to_string();
        if key.is_empty()
            || self.franchise_cache.contains_key(&key)
            || self.franchise_loading_id.as_deref() == Some(key.as_str())
        {
            return;
        }
        self.franchise_loading_id = Some(key.clone());
        let item = anime.clone();
        let tx = self.tx.clone();
        thread::spawn(move || {
            let graph = crate::cinema::fetch_tmdb_movie_franchise(&item);
            let _ = tx.send(WorkerEvent::FranchiseLoaded {
                root_anilist_id: key,
                graph,
            });
            ctx.request_repaint();
        });
    }

    pub fn open_details_by_history(&mut self, entry: HistoryEntry, ctx: egui::Context) {
        let mut anime = self.resolve_or_placeholder_anime(&entry.anilist_id);
        if anime.title.starts_with("AniList #") {
            anime.title = entry.title.clone();
        }
        if anime.miruro_id.is_empty() {
            self.open_anime_details(anime, None, ctx);
        } else {
            self.open_anime_details(anime, None, ctx);
        }
    }

    fn local_saved_for_anime(&self, anilist_id: &str, title: &str) -> Vec<SavedDownload> {
        let safe_title = sanitize_filename(title);
        self.saved_downloads
            .iter()
            .filter(|d| {
                d.video_path.is_file()
                    && !self.is_episode_actively_downloading(&d.anilist_id, &d.title, &d.episode)
                    && ((!anilist_id.is_empty() && d.anilist_id == anilist_id)
                        || sanitize_filename(&d.title).eq_ignore_ascii_case(&safe_title))
            })
            .cloned()
            .collect()
    }

    fn sorted_local_episodes(saved_items: &[SavedDownload]) -> Vec<String> {
        let mut eps: Vec<String> = saved_items.iter().map(|d| d.episode.clone()).collect();
        eps.sort_by(|a, b| {
            a.parse::<f32>()
                .unwrap_or(0.0)
                .partial_cmp(&b.parse::<f32>().unwrap_or(0.0))
                .unwrap_or(std::cmp::Ordering::Equal)
                .then_with(|| a.cmp(b))
        });
        eps.dedup();
        eps
    }

    pub fn trigger_load_episodes(&mut self, anime: AnimeSearchResult, ctx: egui::Context) {
        self.selected_anime = Some(anime.clone());
        self.episodes.clear();
        let kind = anime.inferred_media_kind();
        if kind == MediaKind::Movie {
            let has_tmdb = anime.tmdb_id.as_ref().is_some_and(|s| !s.is_empty());
            if has_tmdb {
                self.episodes = vec!["1".to_string()];
                self.episode_lists_cache
                    .insert(anime.anilist_id.clone(), self.episodes.clone());
                return;
            }
        }
        self.busy_message = Some(format!("Loading {}...", anime.title));
        let local_saved = self.local_saved_for_anime(&anime.anilist_id, &anime.title);
        let local_eps = Self::sorted_local_episodes(&local_saved);
        let base = self.settings.miruro_base.clone();
        let tx = self.tx.clone();
        thread::spawn(move || {
            if kind.is_cinema() {
                let mut resolved = anime.clone();
                let mut series_meta = Vec::new();
                let imdb_resolved = extract_imdb_id_from_result(&anime).or_else(|| {
                    anime
                        .tmdb_id
                        .as_deref()
                        .and_then(|tid| crate::cinema::resolve_imdb_id_via_tmdb(tid, kind))
                });
                if let Some(imdb) = imdb_resolved {
                    if let Ok((mut meta_item, seps)) = cinemeta_fetch_meta(&imdb, kind) {
                        if meta_item.cover_url.is_none() {
                            meta_item.cover_url = resolved.cover_url.clone();
                        }
                        if meta_item.description.is_none() {
                            meta_item.description = resolved.description.clone();
                        }
                        resolved = meta_item;
                        series_meta = seps;
                    }
                }
                let final_res = if kind == MediaKind::Movie {
                    Ok(vec!["1".to_string()])
                } else if !series_meta.is_empty() {
                    Ok(series_meta.iter().map(|e| e.token.clone()).collect())
                } else if !local_eps.is_empty() {
                    Ok(local_eps)
                } else {
                    Err(format!("Could not load episodes for '{}'", resolved.title))
                };
                let _ = tx.send(WorkerEvent::EpisodesLoaded {
                    anime: resolved,
                    episodes: final_res,
                    series_meta,
                    open_details: true,
                });
                ctx.request_repaint();
                return;
            }

            let (resolved, res) = if anime.miruro_id.is_empty() {
                match resolve_miruro_anime_by_anilist_id(&anime, &base) {
                    Ok(resolved) => {
                        let r = miruro_episodes(&resolved.anime_id, &base).map_err(|e| e.to_string());
                        (resolved, r)
                    }
                    Err(err) => (anime, Err(err)),
                }
            } else {
                let r = miruro_episodes(&anime.anime_id, &base).map_err(|e| e.to_string());
                (anime, r)
            };
            let final_res = match res {
                Ok(eps) => Ok(eps),
                Err(_) if !local_eps.is_empty() => Ok(local_eps),
                Err(err) => Err(err),
            };
            let _ = tx.send(WorkerEvent::EpisodesLoaded {
                anime: resolved,
                episodes: final_res,
                series_meta: Vec::new(),
                open_details: true,
            });
            ctx.request_repaint();
        });
    }

    pub fn trigger_history_action(
        &mut self,
        entry: HistoryEntry,
        resume_same_ep: bool,
        browse_only: bool,
        ctx: egui::Context,
    ) {
        let local_saved = self.local_saved_for_anime(&entry.anilist_id, &entry.title);
        let local_eps = Self::sorted_local_episodes(&local_saved);
        let cached_eps = self.episode_lists_cache.get(&entry.anilist_id).cloned();
        if !browse_only && self.tab == NavTab::Home {
            self.selected_anime = None;
        }

        // Fast-path: if resuming the exact episode and it is already saved locally, play immediately
        // (works identically online and offline without blocking on Miruro network calls).
        if !browse_only && resume_same_ep {
            if let Some(saved) =
                find_saved_episode(&local_saved, &entry.anilist_id, &entry.title, &entry.ep_no)
                    .cloned()
            {
                let anime_meta = self.library.get_anime(&entry.anilist_id).cloned();
                let eps_opt = cached_eps.or_else(|| (!local_eps.is_empty()).then_some(local_eps));
                self.play_saved_download(saved, anime_meta, eps_opt, &ctx);
                return;
            }
        }

        self.busy_message = Some(format!("Resolving '{}'...", entry.title));
        let lib_anime = self.library.get_anime(&entry.anilist_id).cloned();
        let placeholder = self.resolve_or_placeholder_anime(&entry.anilist_id);
        let fallback_anime = lib_anime.clone().unwrap_or(placeholder);
        let playback_seq = if browse_only {
            0
        } else {
            self.last_playback_attempt = Some((
                fallback_anime.clone(),
                entry.ep_no.clone(),
                cached_eps.unwrap_or_default(),
                None,
            ));
            self.last_failed_playback = None;
            self.next_playback_seq()
        };
        let cached_anime = lib_anime.filter(|a| !a.miruro_id.is_empty() || a.is_cinema());
        let settings = self.settings.clone();
        let tx = self.tx.clone();
        thread::spawn(move || {
            let (matched, online_eps, series_meta) = if fallback_anime.is_movie() {
                let mut m = cached_anime.unwrap_or_else(|| fallback_anime.clone());
                if m.tmdb_id.is_none() {
                    if let Some(imdb) = extract_imdb_id_from_result(&m) {
                        if let Ok((meta_item, _)) = cinemeta_fetch_meta(&imdb, MediaKind::Movie) {
                            m = meta_item;
                        }
                    }
                }
                (Some(m), Some(vec!["1".to_string()]), Vec::new())
            } else if fallback_anime.is_series() {
                let m = cached_anime.unwrap_or_else(|| fallback_anime.clone());
                let mut meta_out = m.clone();
                let mut eps_opt = None;
                let mut seps_vec = Vec::new();
                if let Some(imdb) = extract_imdb_id_from_result(&m) {
                    if let Ok((meta_item, seps)) = cinemeta_fetch_meta(&imdb, MediaKind::Series) {
                        meta_out = meta_item;
                        if !seps.is_empty() {
                            eps_opt = Some(seps.iter().map(|e| e.token.clone()).collect());
                        }
                        seps_vec = seps;
                    }
                }
                (Some(meta_out), eps_opt, seps_vec)
            } else {
                let matched = match cached_anime {
                    Some(a) => Some(a),
                    None => miruro_search(&entry.title, false, &settings.miruro_base)
                        .ok()
                        .and_then(|search| {
                            search
                                .iter()
                                .find(|a| extract_anilist_id(&a.anime_id) == entry.anilist_id)
                                .cloned()
                                .or_else(|| search.into_iter().next())
                        }),
                };
                let online_eps = matched
                    .as_ref()
                    .and_then(|a| miruro_episodes(&a.anime_id, &settings.miruro_base).ok());
                (matched, online_eps, Vec::new())
            };
            let anime = matched.unwrap_or(fallback_anime);

            if browse_only {
                let eps_res = match online_eps {
                    Some(eps) => Ok(eps),
                    None if !local_eps.is_empty() => Ok(local_eps),
                    None => Err(format!("Offline: could not fetch episodes for '{}'", entry.title)),
                };
                let _ = tx.send(WorkerEvent::EpisodesLoaded {
                    anime,
                    episodes: eps_res,
                    series_meta,
                    open_details: true,
                });
                ctx.request_repaint();
                return;
            }

            let eps_for_nav = online_eps.clone().unwrap_or_else(|| local_eps.clone());
            let target_ep = if resume_same_ep || anime.is_movie() {
                entry.ep_no.clone()
            } else {
                match next_episode_after(&eps_for_nav, &entry.ep_no) {
                    Some(next_ep) => next_ep,
                    None => {
                        let _ = tx.send(WorkerEvent::EpisodesLoaded {
                            anime,
                            episodes: if eps_for_nav.is_empty() {
                                Err(format!(
                                    "Offline: no next downloaded episode after Ep {} for '{}'",
                                    entry.ep_no, entry.title
                                ))
                            } else {
                                Ok(eps_for_nav)
                            },
                            series_meta,
                            open_details: true,
                        });
                        ctx.request_repaint();
                        return;
                    }
                }
            };

            if let Some(saved) =
                find_saved_episode(&local_saved, &entry.anilist_id, &entry.title, &target_ep)
                    .cloned()
            {
                let _ = tx.send(WorkerEvent::OfflinePlaySaved {
                    saved,
                    anime,
                    episodes: eps_for_nav,
                });
                ctx.request_repaint();
                return;
            }

            if (!anime.is_cinema() && anime.miruro_id.is_empty()) || online_eps.is_none() {
                let offline_msg = if anime.is_movie_display() {
                    format!("Offline: {} is not downloaded yet.", entry.title)
                } else if anime.is_series() {
                    format!("Offline: {} {} is not downloaded yet.", entry.title, target_ep)
                } else {
                    format!("Offline: {} Episode {} is not downloaded yet.", entry.title, target_ep)
                };
                let _ = tx.send(WorkerEvent::PlaybackPrepared {
                    seq: playback_seq,
                    result: Err(offline_msg),
                });
                ctx.request_repaint();
                return;
            }

            let res = prepare_and_launch_single(
                &anime,
                &target_ep,
                eps_for_nav,
                &settings,
                false,
                Some((&tx, &ctx)),
            );
            let _ = tx.send(WorkerEvent::PlaybackPrepared {
                seq: playback_seq,
                result: res,
            });
            ctx.request_repaint();
        });
    }

    pub fn trigger_play_episode(
        &mut self,
        anime: AnimeSearchResult,
        ep_no: String,
        episodes: Vec<String>,
        download_only: bool,
        ctx: egui::Context,
    ) {
        self.trigger_play_episode_with_start(anime, ep_no, episodes, download_only, None, ctx);
    }

    pub fn trigger_play_episode_with_start(
        &mut self,
        anime: AnimeSearchResult,
        ep_no: String,
        episodes: Vec<String>,
        download_only: bool,
        start_pos_secs: Option<f64>,
        ctx: egui::Context,
    ) {
        self.library.upsert_anime(&anime);
        let _ = self.library.save();
        let clear_al = extract_anilist_id(&anime.anilist_id).to_string();
        if !clear_al.is_empty() {
            self.recently_deleted_cw.remove(&clear_al);
        }
        self.request_missing_posters(&ctx);
        if download_only || self.settings.player == PlayerKind::Download {
            self.open_download_quality_prompt(anime, vec![ep_no], ctx);
            return;
        }
        self.last_playback_attempt = Some((anime.clone(), ep_no.clone(), episodes.clone(), start_pos_secs));
        self.last_failed_playback = None;

        let is_switching_episode = self.active_session.as_ref().is_some_and(|cur| {
            cur.episode != ep_no
                && ((!cur.anime.anilist_id.is_empty() && cur.anime.anilist_id == anime.anilist_id)
                    || cur.anime.title.eq_ignore_ascii_case(&anime.title))
        });
        if is_switching_episode {
            self.episode_transition_banner = Some((ep_no.clone(), Instant::now(), false));
        }

        if let Some(saved) = self
            .saved_episode_for(&anime.anilist_id, &anime.title, &ep_no)
            .cloned()
        {
            self.play_saved_download_with_start(saved, Some(anime), Some(episodes), start_pos_secs, &ctx);
            return;
        }

        self.busy_message = Some(if anime.is_movie_display() {
            format!("Opening {}...", anime.title)
        } else if anime.is_series() {
            format!("Opening {} {}...", anime.title, ep_no)
        } else {
            format!("Opening {} Ep {}...", anime.title, ep_no)
        });
        let settings = self.settings.clone();
        let tx = self.tx.clone();
        let playback_seq = self.next_playback_seq();
        thread::spawn(move || {
            let res = prepare_and_launch_single_with_start(
                &anime,
                &ep_no,
                episodes,
                &settings,
                false,
                Some((&tx, &ctx)),
                start_pos_secs.map(|p| (true, p)),
            );
            let _ = tx.send(WorkerEvent::PlaybackPrepared {
                seq: playback_seq,
                result: res,
            });
            ctx.request_repaint();
        });
    }

    pub fn is_episode_actively_downloading(
        &self,
        anilist_id: &str,
        title: &str,
        ep_no: &str,
    ) -> bool {
        downloads_contain_active_episode(&self.downloads, anilist_id, title, ep_no)
    }

    pub fn refresh_saved_downloads(&mut self) {
        let mut scanned = load_and_scan_saved_downloads(
            Path::new(&self.settings.download_dir),
            &self.library.catalog,
        );
        scanned.retain(|s| !self.is_episode_actively_downloading(&s.anilist_id, &s.title, &s.episode));
        self.saved_downloads = scanned;
    }

    pub fn saved_episode_for(
        &self,
        anilist_id: &str,
        title: &str,
        ep_no: &str,
    ) -> Option<&SavedDownload> {
        if self.is_episode_actively_downloading(anilist_id, title, ep_no) {
            return None;
        }
        find_saved_episode(&self.saved_downloads, anilist_id, title, ep_no)
    }

    pub fn play_saved_download(
        &mut self,
        saved: SavedDownload,
        anime_override: Option<AnimeSearchResult>,
        episodes_override: Option<Vec<String>>,
        ctx: &egui::Context,
    ) {
        self.play_saved_download_with_start(saved, anime_override, episodes_override, None, ctx);
    }

    pub fn play_saved_download_with_start(
        &mut self,
        saved: SavedDownload,
        anime_override: Option<AnimeSearchResult>,
        episodes_override: Option<Vec<String>>,
        start_pos_secs: Option<f64>,
        ctx: &egui::Context,
    ) {
        if !saved.video_path.is_file() {
            self.set_status(
                format!("Saved file no longer exists: {}", saved.video_path.display()),
                true,
            );
            self.refresh_saved_downloads();
            return;
        }
        crate::downloads::mark_download_opened(
            &mut self.saved_downloads,
            &saved.video_path,
            crate::history::unix_now() as i64,
        );

        let anime = anime_override
            .or_else(|| {
                if !saved.anilist_id.is_empty() {
                    self.library.get_anime(&saved.anilist_id).cloned()
                } else {
                    None
                }
            })
            .unwrap_or_else(|| AnimeSearchResult {
                anime_id: saved.anime_id.clone(),
                anilist_id: saved.anilist_id.clone(),
                miruro_id: String::new(),
                mal_id: saved.mal_id.clone(),
                title: saved.title.clone(),
                english_title: Some(saved.title.clone()),
                romaji_title: None,
                format: None,
                cover_url: None,
                banner_url: None,
                score: None,
                total_episodes: None,
                season_year: None,
                genres: Vec::new(),
                description: None,
                media_kind: if saved.anilist_id.starts_with("mv_")
                    || saved.season_name.eq_ignore_ascii_case("Movies")
                {
                    MediaKind::Movie
                } else if saved.anilist_id.starts_with("tv_") {
                    MediaKind::Series
                } else {
                    MediaKind::Anime
                },
                imdb_id: saved
                    .anilist_id
                    .strip_prefix("mv_")
                    .or_else(|| saved.anilist_id.strip_prefix("tv_"))
                    .filter(|s| s.starts_with("tt"))
                    .map(str::to_string),
                tmdb_id: None,
            });

        let has_full_episodes = episodes_override.is_some();
        let episodes = episodes_override.unwrap_or_else(|| {
            let local_saved = self.local_saved_for_anime(&saved.anilist_id, &saved.title);
            let mut eps = Self::sorted_local_episodes(&local_saved);
            if !eps.contains(&saved.episode) {
                eps.push(saved.episode.clone());
                eps.sort_by(|a, b| {
                    a.parse::<f32>()
                        .unwrap_or(0.0)
                        .partial_cmp(&b.parse::<f32>().unwrap_or(0.0))
                        .unwrap_or(std::cmp::Ordering::Equal)
                        .then_with(|| a.cmp(b))
                });
                eps.dedup();
            }
            eps
        });

        let (cand, resolved_sub) = build_local_playback_candidate_and_sub(&saved);
        let mut play_settings = self.settings.clone();
        play_settings.player = effective_offline_player(play_settings.player);

        match launch_playback_with_start(
            &anime,
            &saved.episode,
            &episodes,
            &cand,
            &resolved_sub,
            &play_settings,
            false,
            start_pos_secs.map(|p| (true, p)),
        ) {
            Ok(_) => {
                if has_full_episodes && !anime.anilist_id.is_empty() {
                    self.episode_lists_cache
                        .insert(anime.anilist_id.clone(), episodes.clone());
                }
                self.refresh_history();
                self.mark_profile_dirty_and_sync();
                let switched_ep = self.episode_transition_banner.is_some()
                    || self.active_session.as_ref().is_some_and(|cur| {
                        cur.episode != saved.episode
                            && ((!cur.anime.anilist_id.is_empty()
                                && cur.anime.anilist_id == anime.anilist_id)
                                || cur.anime.title.eq_ignore_ascii_case(&anime.title))
                    });
                let _ = self.next_playback_seq();
                self.active_session = Some(PlaybackSession {
                    anime: anime.clone(),
                    episode: saved.episode.clone(),
                    episodes,
                    mode: self.settings.mode,
                    candidates: vec![cand],
                    selected_index: 0,
                    resolved_subtitle: resolved_sub,
                    manual_sub_shift_ms: load_saved_sub_delay_ms(&anime.anilist_id).unwrap_or_else(
                        || {
                            if self.settings.auto_sub_sync {
                                0
                            } else {
                                (self.settings.default_sub_delay_secs * 1000.0).round() as i64
                            }
                        },
                    ),
                    needs_re_resolve: false,
                });
                let is_saved_movie = saved.anilist_id.starts_with("mv_")
                    || saved.season_name.eq_ignore_ascii_case("Movies")
                    || (!saved.anilist_id.is_empty()
                        && self
                            .library
                            .get_anime(&saved.anilist_id)
                            .is_some_and(|a| a.is_movie_display()));
                if switched_ep && !is_saved_movie {
                    self.episode_transition_banner =
                        Some((saved.episode.clone(), Instant::now(), true));
                }
                self.show_debug_inspector = false;
                self.show_sources_drawer = false;
                self.watch_party_engine
                    .set_active_player_anilist_id(&anime.anilist_id);
                self.tab = NavTab::NowPlaying;
                self.request_missing_posters(ctx);
                let played_msg = if is_saved_movie {
                    format!("Playing saved movie: {}", saved.title)
                } else if saved.anilist_id.starts_with("tv_") {
                    format!("Playing saved: {} — {}", saved.title, saved.episode)
                } else {
                    format!("Playing saved episode: {} — Ep {}", saved.title, saved.episode)
                };
                self.set_status(played_msg, false);
            }
            Err(e) => {
                self.set_status(format!("Could not play saved episode: {e}"), true);
            }
        }
    }

    pub fn delete_saved_download(&mut self, video_path: &Path) {
        self.selected_saved_downloads.remove(video_path);
        let parent = video_path.parent().map(Path::to_path_buf);
        let dl_dir = PathBuf::from(&self.settings.download_dir);
        let affected_key = self
            .saved_downloads
            .iter()
            .find(|s| s.video_path == video_path)
            .map(|s| crate::downloads::rolling_show_key(&s.anilist_id, &s.title));
        match remove_saved_download(&mut self.saved_downloads, video_path) {
            Ok(()) => {
                if let Some(key) = affected_key {
                    let mut set = HashSet::new();
                    set.insert(key);
                    let active_jobs: Vec<(String, String, String)> = self
                        .downloads
                        .iter()
                        .filter(|d| !matches!(d.status, DownloadStatus::Failed(_)))
                        .map(|d| (d.anime.anilist_id.clone(), d.title.clone(), d.episode.clone()))
                        .collect();
                    crate::downloads::reconcile_manual_deletion_for_rolling(
                        &mut self.rolling_buffers,
                        &set,
                        &self.saved_downloads,
                        &active_jobs,
                        crate::history::unix_now() as i64,
                    );
                    crate::downloads::save_rolling_buffers(&self.rolling_buffers);
                }
                cleanup_empty_download_parents(&dl_dir, parent.as_deref());
                self.set_status(
                    format!("Deleted saved file: {}", video_path.display()),
                    false,
                );
            }
            Err(e) => self.set_status(format!("Failed deleting file: {e}"), true),
        }
    }

    pub fn active_playing_id_and_ep(&self) -> Option<(String, String)> {
        let sess = self.active_session.as_ref()?;
        let al = extract_anilist_id(&sess.anime.anilist_id);
        if !al.is_empty() && is_mpv_ipc_alive(&sess.anime.anilist_id) {
            Some((al.to_string(), sess.episode.clone()))
        } else {
            None
        }
    }

    pub fn poll_night_audio_state(&mut self) {
        let p = crate::player::night_audio_state_file_path();
        if !p.is_file() {
            return;
        }
        if let Ok(raw) = std::fs::read_to_string(&p) {
            let _ = std::fs::remove_file(&p);
            let next = raw.trim() == "1";
            if self.settings.night_audio_mode != next {
                self.settings.night_audio_mode = next;
                self.save_settings_action();
            }
        }
    }

    pub fn run_downloads_auto_clean_pass(&mut self) {
        self.run_downloads_auto_clean_pass_with_ctx(None);
    }

    pub fn run_downloads_auto_clean_pass_with_ctx(&mut self, ctx_opt: Option<egui::Context>) {
        self.last_auto_clean_check = Instant::now();
        let now = crate::history::unix_now() as i64;
        crate::downloads::sync_watch_progress_from_local_state(&mut self.saved_downloads, now);
        if !self.settings.auto_clean_downloads && !self.settings.smart_rolling_downloads {
            return;
        }
        let dl_dir = PathBuf::from(&self.settings.download_dir);
        if self.settings.smart_rolling_downloads {
            crate::downloads::seed_rolling_buffers_from_saved(
                &mut self.rolling_buffers,
                &self.saved_downloads,
                &self.library.catalog,
                &self.settings.quality,
                now,
            );
            for (k, buf) in self.rolling_buffers.iter_mut() {
                if buf.known_episodes.is_empty() {
                    if let Some(cached) = self.episode_lists_cache.get(k) {
                        if !cached.is_empty() {
                            buf.known_episodes = cached.clone();
                        }
                    }
                }
            }
        }
        let active = self.active_playing_id_and_ep();
        let active_ref = active.as_ref().map(|(a, e)| (a.as_str(), e.as_str()));
        let active_jobs: Vec<(String, String, String)> = self
            .downloads
            .iter()
            .filter(|d| !matches!(d.status, DownloadStatus::Failed(_)))
            .map(|d| (d.anime.anilist_id.clone(), d.title.clone(), d.episode.clone()))
            .collect();
        let free_bytes = crate::downloads::available_disk_bytes(&dl_dir);
        let plan = crate::downloads::plan_smart_rolling_cycle(
            &mut self.rolling_buffers,
            &self.saved_downloads,
            &active_jobs,
            &self.history,
            self.settings.auto_clean_downloads,
            self.settings.smart_rolling_downloads,
            free_bytes,
            active_ref,
            now,
        );
        if !plan.to_delete.is_empty() {
            for vp in &plan.to_delete {
                let parent = vp.parent().map(Path::to_path_buf);
                if remove_saved_download(&mut self.saved_downloads, vp).is_ok() {
                    cleanup_empty_download_parents(&dl_dir, parent.as_deref());
                }
            }
        }
        crate::downloads::save_rolling_buffers(&self.rolling_buffers);
        if self.settings.smart_rolling_downloads {
            if let Some(ctx) = ctx_opt {
                for req in plan.to_enqueue {
                    for ep in req.episodes_to_queue {
                        self.enqueue_download_item_with_size(
                            req.anime.clone(),
                            ep,
                            req.quality_pref.clone(),
                            None,
                            None,
                            ctx.clone(),
                        );
                    }
                }
            }
        }
    }

    pub fn toggle_download_pinned(&mut self, video_path: &Path) {
        crate::downloads::toggle_download_pinned(&mut self.saved_downloads, video_path);
    }

    pub fn clean_completed_downloads_now(&mut self) {
        let now = crate::history::unix_now() as i64;
        crate::downloads::sync_watch_progress_from_local_state(&mut self.saved_downloads, now);
        let dl_dir = PathBuf::from(&self.settings.download_dir);
        let active = self.active_playing_id_and_ep();
        let active_ref = active.as_ref().map(|(a, e)| (a.as_str(), e.as_str()));
        let count = crate::downloads::clean_completed_downloads_now(
            &mut self.saved_downloads,
            &dl_dir,
            active_ref,
        );
        if count > 0 {
            let msg = if self.is_rtl() {
                ui_text(
                    self.lang(),
                    &format!("تم تنظيف {} حلقات مكتملة", ltr_iso(&count.to_string())),
                )
            } else {
                format!("Cleaned {count} watched downloads")
            };
            self.set_status(msg, false);
        } else {
            self.set_status(t(self.lang(), "dl.cleaned_none"), false);
        }
    }

    pub fn delete_saved_downloads_batch(&mut self, video_paths: &[PathBuf]) {
        if video_paths.is_empty() {
            return;
        }
        let dl_dir = PathBuf::from(&self.settings.download_dir);
        let mut deleted = 0usize;
        let mut first_err: Option<String> = None;
        let mut affected_keys: HashSet<String> = HashSet::new();
        for path in video_paths {
            if let Some(s) = self.saved_downloads.iter().find(|i| &i.video_path == path) {
                affected_keys.insert(crate::downloads::rolling_show_key(&s.anilist_id, &s.title));
            }
            self.selected_saved_downloads.remove(path);
            let parent = path.parent().map(Path::to_path_buf);
            match remove_saved_download(&mut self.saved_downloads, path) {
                Ok(()) => {
                    deleted += 1;
                    cleanup_empty_download_parents(&dl_dir, parent.as_deref());
                }
                Err(e) if first_err.is_none() => first_err = Some(e.to_string()),
                Err(_) => {}
            }
        }
        if !affected_keys.is_empty() {
            let active_jobs: Vec<(String, String, String)> = self
                .downloads
                .iter()
                .filter(|d| !matches!(d.status, DownloadStatus::Failed(_)))
                .map(|d| (d.anime.anilist_id.clone(), d.title.clone(), d.episode.clone()))
                .collect();
            crate::downloads::reconcile_manual_deletion_for_rolling(
                &mut self.rolling_buffers,
                &affected_keys,
                &self.saved_downloads,
                &active_jobs,
                crate::history::unix_now() as i64,
            );
            crate::downloads::save_rolling_buffers(&self.rolling_buffers);
        }
        self.downloads_select_mode = false;
        self.selected_saved_downloads.clear();
        if let Some(err) = first_err {
            self.set_status(
                format!("Deleted {deleted} episode(s), error on remaining: {err}"),
                true,
            );
        } else {
            self.set_status(format!("Deleted {deleted} saved episode(s)."), false);
        }
    }

    pub fn delete_download_folder(&mut self, folder_dir: Option<&Path>, video_paths: &[PathBuf]) {
        let dl_dir = PathBuf::from(&self.settings.download_dir);
        let mut affected_keys: HashSet<String> = HashSet::new();
        for p in video_paths {
            if let Some(s) = self.saved_downloads.iter().find(|i| &i.video_path == p) {
                affected_keys.insert(crate::downloads::rolling_show_key(&s.anilist_id, &s.title));
            }
            self.selected_saved_downloads.remove(p);
        }
        match remove_download_folder(&mut self.saved_downloads, &dl_dir, folder_dir, video_paths) {
            Ok(()) => {
                if !affected_keys.is_empty() {
                    let active_jobs: Vec<(String, String, String)> = self
                        .downloads
                        .iter()
                        .filter(|d| !matches!(d.status, DownloadStatus::Failed(_)))
                        .map(|d| (d.anime.anilist_id.clone(), d.title.clone(), d.episode.clone()))
                        .collect();
                    crate::downloads::reconcile_manual_deletion_for_rolling(
                        &mut self.rolling_buffers,
                        &affected_keys,
                        &self.saved_downloads,
                        &active_jobs,
                        crate::history::unix_now() as i64,
                    );
                    crate::downloads::save_rolling_buffers(&self.rolling_buffers);
                }
                self.downloads_select_mode = false;
                self.selected_saved_downloads.clear();
                self.selected_download_folder = None;
                self.set_status("Deleted download folder.", false);
            }
            Err(e) => self.set_status(format!("Failed deleting folder: {e}"), true),
        }
    }

    pub fn open_saved_download_details(&mut self, saved: &SavedDownload, ctx: egui::Context) {
        if !saved.anilist_id.is_empty() {
            if let Some(meta) = self.library.get_anime(&saved.anilist_id).cloned() {
                self.open_anime_details(meta, None, ctx);
                return;
            }
        }
        let local_saved = self.local_saved_for_anime(&saved.anilist_id, &saved.title);
        let local_eps = Self::sorted_local_episodes(&local_saved);
        if !saved.anilist_id.is_empty() || !local_eps.is_empty() {
            let fallback = AnimeSearchResult {
                anime_id: saved.anime_id.clone(),
                anilist_id: saved.anilist_id.clone(),
                miruro_id: String::new(),
                mal_id: saved.mal_id.clone(),
                title: saved.title.clone(),
                english_title: Some(saved.title.clone()),
                romaji_title: None,
                format: None,
                cover_url: None,
                banner_url: None,
                score: None,
                total_episodes: None,
                season_year: None,
                genres: Vec::new(),
                description: None,
                media_kind: if saved.anilist_id.starts_with("mv_")
                    || saved.season_name.eq_ignore_ascii_case("Movies")
                {
                    MediaKind::Movie
                } else if saved.anilist_id.starts_with("tv_") {
                    MediaKind::Series
                } else {
                    MediaKind::Anime
                },
                imdb_id: saved
                    .anilist_id
                    .strip_prefix("mv_")
                    .or_else(|| saved.anilist_id.strip_prefix("tv_"))
                    .filter(|s| s.starts_with("tt"))
                    .map(str::to_string),
                tmdb_id: None,
            };
            let preloaded = (!local_eps.is_empty() && saved.anilist_id.is_empty()).then_some(local_eps);
            self.open_anime_details(fallback, preloaded, ctx);
            return;
        }
        self.search_query = saved.title.clone();
        self.trigger_search(ctx);
    }

    pub fn trigger_play_range(&mut self, download_only: bool, ctx: egui::Context) {
        let Some(anime) = self.selected_anime.clone() else {
            return;
        };
        let ep_list = self.episodes.clone();
        let selected_eps = match resolve_episode_selection(&self.range_spec, &ep_list) {
            Ok(list) => list,
            Err(e) => {
                self.set_status(e.to_string(), true);
                return;
            }
        };

        if selected_eps.len() == 1 {
            self.trigger_play_episode(
                anime,
                selected_eps[0].clone(),
                ep_list,
                download_only,
                ctx,
            );
            return;
        }

        if download_only {
            self.open_download_quality_prompt(anime, selected_eps, ctx);
            return;
        }

        self.busy_message = Some(format!(
            "Playing episode range ({} episodes) sequentially...",
            selected_eps.len()
        ));
        let settings = self.settings.clone();
        let tx = self.tx.clone();
        thread::spawn(move || {
            for ep in &selected_eps {
                if let Err(e) =
                    prepare_and_launch_single(&anime, ep, ep_list.clone(), &settings, true, None)
                {
                    let _ = tx.send(WorkerEvent::RangeCompleted { summary: Err(e) });
                    ctx.request_repaint();
                    return;
                }
            }
            let _ = tx.send(WorkerEvent::RangeCompleted {
                summary: Ok(format!(
                    "Finished range ({} episodes) of {}",
                    selected_eps.len(),
                    anime.title
                )),
            });
            ctx.request_repaint();
        });
    }

    pub fn open_download_quality_prompt(
        &mut self,
        anime: AnimeSearchResult,
        episodes: Vec<String>,
        ctx: egui::Context,
    ) {
        if episodes.is_empty() {
            self.set_status("No episodes selected to download.", true);
            return;
        }
        let first_ep = episodes[0].clone();
        let default_q = if self.settings.quality.trim().is_empty() {
            "best".to_string()
        } else {
            self.settings.quality.clone()
        };
        let fallback_qualities = vec![
            "best".to_string(),
            "1080p".to_string(),
            "720p".to_string(),
            "480p".to_string(),
            "360p".to_string(),
            "worst".to_string(),
        ];
        self.download_prompt = Some(DownloadQualityPrompt {
            anime: anime.clone(),
            episodes,
            probing: true,
            probe_error: None,
            probe_candidates: Vec::new(),
            probe_sizes: Vec::new(),
            probe_sizes_pending: 0,
            available_qualities: fallback_qualities,
            selected_quality: default_q,
            selected_candidate_idx: None,
        });

        let miruro_base = self.settings.miruro_base.clone();
        let mode = self.settings.mode;
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = fetch_media_streams(&anime, &first_ep, mode, &miruro_base);
            let _ = tx.send(WorkerEvent::DownloadQualitiesProbed {
                anime_id: anime.anime_id,
                first_episode: first_ep,
                result: res,
            });
            ctx.request_repaint();
        });
    }

    pub fn enqueue_download_batch_with_quality(
        &mut self,
        anime: AnimeSearchResult,
        episodes: Vec<String>,
        quality_pref: String,
        pre_probed_single: Option<(Vec<StreamCandidate>, Vec<Option<u64>>, Option<usize>)>,
        ctx: egui::Context,
    ) {
        if episodes.is_empty() {
            self.set_status("No episodes selected to download.", true);
            return;
        }
        let count = episodes.len();
        let known_eps = self
            .episode_lists_cache
            .get(&anime.anilist_id)
            .cloned()
            .filter(|v| !v.is_empty())
            .or_else(|| {
                self.selected_anime
                    .as_ref()
                    .filter(|a| a.anilist_id == anime.anilist_id && !self.episodes.is_empty())
                    .map(|_| self.episodes.clone())
            })
            .unwrap_or_default();
        let active_jobs: Vec<(String, String, String)> = self
            .downloads
            .iter()
            .filter(|d| !matches!(d.status, DownloadStatus::Failed(_)))
            .map(|d| (d.anime.anilist_id.clone(), d.title.clone(), d.episode.clone()))
            .collect();
        crate::downloads::record_manual_download_for_rolling(
            &mut self.rolling_buffers,
            &anime,
            &episodes,
            &quality_pref,
            &known_eps,
            &self.saved_downloads,
            &active_jobs,
            crate::history::unix_now() as i64,
        );
        crate::downloads::save_rolling_buffers(&self.rolling_buffers);
        for (idx, ep) in episodes.into_iter().enumerate() {
            let (chosen_cand, pre_size) = if idx == 0 {
                if let Some((ref cands, ref sizes, cand_idx)) = pre_probed_single {
                    let chosen_i = cand_idx
                        .filter(|&ci| ci < cands.len())
                        .or_else(|| select_closest_quality_index(cands, &quality_pref));
                    let cand = chosen_i.and_then(|ci| cands.get(ci).cloned());
                    let sz = chosen_i.and_then(|ci| sizes.get(ci).copied().flatten());
                    (cand, sz)
                } else {
                    (None, None)
                }
            } else {
                (None, None)
            };
            self.enqueue_download_item_with_size(
                anime.clone(),
                ep,
                quality_pref.clone(),
                chosen_cand,
                pre_size,
                ctx.clone(),
            );
        }
        if count > 1 {
            let msg = if self.is_rtl() {
                format!(
                    "تمت إضافة {} حلقات من {} إلى قائمة التنزيلات بجودة {}",
                    ltr_iso(&count.to_string()),
                    ltr_iso(&anime.title),
                    ltr_iso(&quality_pref)
                )
            } else {
                format!(
                    "Queued {count} episodes of {} ({quality_pref}) for download.",
                    anime.title
                )
            };
            self.set_status(msg, false);
        }
        self.tab = NavTab::Downloads;
    }

    pub fn enqueue_download_with_choice(
        &mut self,
        anime: AnimeSearchResult,
        ep_no: String,
        quality_pref: String,
        chosen_candidate: Option<StreamCandidate>,
        ctx: egui::Context,
    ) {
        let known_eps = self
            .episode_lists_cache
            .get(&anime.anilist_id)
            .cloned()
            .filter(|v| !v.is_empty())
            .or_else(|| {
                self.selected_anime
                    .as_ref()
                    .filter(|a| a.anilist_id == anime.anilist_id && !self.episodes.is_empty())
                    .map(|_| self.episodes.clone())
            })
            .unwrap_or_default();
        let active_jobs: Vec<(String, String, String)> = self
            .downloads
            .iter()
            .filter(|d| !matches!(d.status, DownloadStatus::Failed(_)))
            .map(|d| (d.anime.anilist_id.clone(), d.title.clone(), d.episode.clone()))
            .collect();
        crate::downloads::record_manual_download_for_rolling(
            &mut self.rolling_buffers,
            &anime,
            std::slice::from_ref(&ep_no),
            &quality_pref,
            &known_eps,
            &self.saved_downloads,
            &active_jobs,
            crate::history::unix_now() as i64,
        );
        crate::downloads::save_rolling_buffers(&self.rolling_buffers);
        self.enqueue_download_item_with_size(anime, ep_no, quality_pref, chosen_candidate, None, ctx);
    }

    fn enqueue_download_item_with_size(
        &mut self,
        anime: AnimeSearchResult,
        ep_no: String,
        quality_pref: String,
        chosen_candidate: Option<StreamCandidate>,
        pre_estimated_total: Option<u64>,
        ctx: egui::Context,
    ) {
        self.library.upsert_anime(&anime);
        let _ = self.library.save();
        let clear_al = extract_anilist_id(&anime.anilist_id).to_string();
        if !clear_al.is_empty() {
            self.recently_deleted_cw.remove(&clear_al);
        }
        self.request_missing_posters(&ctx);

        // Remove any previous Failed item for the exact same anime+episode so queue stays tidy,
        // and skip enqueueing if it is already Queued or Downloading.
        let safe_t = sanitize_filename(&anime.title);
        let same_ep = |d: &DownloadItem| {
            d.episode == ep_no
                && ((!anime.anilist_id.is_empty() && d.anime.anilist_id == anime.anilist_id)
                    || sanitize_filename(&d.title).eq_ignore_ascii_case(&safe_t))
        };
        if self.downloads.iter().any(|d| {
            same_ep(d) && matches!(d.status, DownloadStatus::Queued | DownloadStatus::Downloading)
        }) {
            let msg = if anime.is_movie_display() {
                if self.is_rtl() {
                    format!("{} قيد التنزيل بالفعل.", ltr_iso(&anime.title))
                } else {
                    format!("{} is already downloading.", anime.title)
                }
            } else if anime.is_series() {
                if self.is_rtl() {
                    format!("{} {} قيد التنزيل بالفعل.", ltr_iso(&anime.title), ltr_iso(&ep_no))
                } else {
                    format!("{} {} is already downloading.", anime.title, ep_no)
                }
            } else if self.is_rtl() {
                format!(
                    "{} الحلقة {} قيد التنزيل بالفعل.",
                    ltr_iso(&anime.title),
                    ltr_iso(&ep_no)
                )
            } else {
                format!("{} Episode {} is already downloading.", anime.title, ep_no)
            };
            self.set_status(msg, false);
            return;
        }
        if let Some(paused_id) = self
            .downloads
            .iter()
            .find(|d| same_ep(d) && matches!(d.status, DownloadStatus::Paused))
            .map(|d| d.id)
        {
            self.resume_download(paused_id, ctx);
            return;
        }
        if let Some(failed_id) = self
            .downloads
            .iter()
            .find(|d| same_ep(d) && matches!(d.status, DownloadStatus::Failed(_)))
            .map(|d| d.id)
        {
            self.resume_download(failed_id, ctx);
            return;
        }

        let id = self.next_download_id;
        self.next_download_id += 1;
        let dl_dir = PathBuf::from(&self.settings.download_dir);
        let part_dir = new_job_staging_dir(&dl_dir, id);
        let control = DownloadControl::new(part_dir);
        let gen_id = control.begin_generation();
        if let Some(est) = pre_estimated_total {
            control.set_total_if_missing(est);
        }

        let display_q = chosen_candidate
            .as_ref()
            .map(|c| c.quality.clone())
            .unwrap_or_else(|| quality_pref.clone());

        let item = DownloadItem {
            id,
            anime: anime.clone(),
            title: anime.title.clone(),
            episode: ep_no.clone(),
            quality: display_q.clone(),
            chosen_candidate,
            control,
            status: DownloadStatus::Queued,
        };
        self.downloads.push(item.clone());
        // Strict Active vs Saved separation: remove from saved_downloads while active
        self.saved_downloads.retain(|s| {
            !(s.episode == ep_no
                && ((!anime.anilist_id.is_empty() && s.anilist_id == anime.anilist_id)
                    || sanitize_filename(&s.title).eq_ignore_ascii_case(&safe_t)))
        });
        let status_msg = if anime.is_movie_display() {
            if self.is_rtl() {
                format!(
                    "تمت إضافة {} ({}) إلى التنزيلات",
                    ltr_iso(&anime.title),
                    ltr_iso(&display_q)
                )
            } else {
                format!("Queued {} ({})...", anime.title, display_q)
            }
        } else if anime.is_series() {
            if self.is_rtl() {
                format!(
                    "تمت إضافة {} {} ({}) إلى التنزيلات",
                    ltr_iso(&anime.title),
                    ltr_iso(&ep_no),
                    ltr_iso(&display_q)
                )
            } else {
                format!("Queued {} {} ({})...", anime.title, ep_no, display_q)
            }
        } else if self.is_rtl() {
            format!(
                "تمت إضافة {} الحلقة {} ({}) إلى التنزيلات",
                ltr_iso(&anime.title),
                ltr_iso(&ep_no),
                ltr_iso(&display_q)
            )
        } else {
            format!("Queued {} Episode {} ({})...", anime.title, ep_no, display_q)
        };
        self.set_status(status_msg, false);
        self.spawn_download_worker(item, quality_pref, gen_id, ctx);
    }

    fn spawn_download_worker(
        &self,
        item: DownloadItem,
        quality_pref: String,
        gen_id: u64,
        ctx: egui::Context,
    ) {
        let settings = self.settings.clone();
        let tx = self.tx.clone();
        let sem = Arc::clone(download_slot_semaphore());
        thread::spawn(move || {
            struct DownloadSlotGuard(Arc<(Mutex<usize>, Condvar)>);
            impl Drop for DownloadSlotGuard {
                fn drop(&mut self) {
                    let (lock, cvar) = &*self.0;
                    if let Ok(mut active) = lock.lock() {
                        *active = active.saturating_sub(1);
                    }
                    cvar.notify_one();
                }
            }

            let _worker_guard = item.control.acquire_worker_guard();
            if item.control.is_stale_generation(gen_id) {
                return;
            }
            let _slot_guard = {
                let (lock, cvar) = &*sem;
                let mut active = lock.lock().unwrap();
                while *active >= 3 && !item.control.should_stop_for_generation(gen_id) {
                    active = cvar.wait_timeout(active, Duration::from_millis(250)).unwrap().0;
                }
                if item.control.is_stale_generation(gen_id) {
                    return;
                }
                if item.control.is_cancelled() {
                    cleanup_staging_dir(&item.control.part_dir);
                    let _ = tx.send(WorkerEvent::DownloadFinished {
                        id: item.id,
                        gen_id,
                        result: Err(DownloadFailure::Stopped(DownloadStopReason::Cancelled)),
                    });
                    ctx.request_repaint();
                    return;
                }
                if item.control.is_paused() {
                    let _ = tx.send(WorkerEvent::DownloadFinished {
                        id: item.id,
                        gen_id,
                        result: Err(DownloadFailure::Stopped(DownloadStopReason::Paused)),
                    });
                    ctx.request_repaint();
                    return;
                }
                *active += 1;
                DownloadSlotGuard(Arc::clone(&sem))
            };

            let _ = tx.send(WorkerEvent::DownloadStarted { id: item.id, gen_id });
            ctx.request_repaint();

            let outcome = (|| -> Result<DownloadArtifact, DownloadFailure> {
                let try_candidate_list = |cands: &[StreamCandidate], indices: &[usize], reset_before_first: bool| -> std::result::Result<DownloadArtifact, DownloadFailure> {
                    let mut last_err = DownloadFailure::Error("No valid stream found".to_string());
                    for (attempt_idx, &idx) in indices.iter().enumerate() {
                        if item.control.is_cancelled() {
                            cleanup_staging_dir(&item.control.part_dir);
                            return Err(DownloadFailure::Stopped(DownloadStopReason::Cancelled));
                        }
                        if item.control.is_paused() || item.control.is_stale_generation(gen_id) {
                            return Err(DownloadFailure::Stopped(DownloadStopReason::Paused));
                        }
                        if reset_before_first || attempt_idx > 0 {
                            if dir_has_partial_download(&item.control.part_dir) {
                                // Never wipe partial progress on transient network drops; surface as Paused/Failed for resume.
                                return Err(last_err);
                            }
                            // Clear empty staging before trying another server
                            cleanup_staging_dir(&item.control.part_dir);
                            item.control.reset_progress();
                        }
                        let cand = &cands[idx];
                        let _ = tx.send(WorkerEvent::DownloadCandidateSelected {
                            id: item.id,
                            gen_id,
                            candidate: cand.clone(),
                        });
                        let sub = resolve_media_subtitle_with_candidates(
                            &item.anime,
                            &item.episode,
                            settings.mode,
                            idx,
                            cands,
                            &settings,
                        );
                        match download_episode_with_progress(
                            &item.anime,
                            &item.episode,
                            cand,
                            &sub,
                            &settings,
                            &item.control,
                        ) {
                            Ok(art) => return Ok(art),
                            Err(DownloadFailure::Stopped(reason)) => {
                                return Err(DownloadFailure::Stopped(reason));
                            }
                            Err(e @ DownloadFailure::Error(_)) => {
                                last_err = e;
                            }
                        }
                    }
                    Err(last_err)
                };

                let mut failed_candidate: Option<StreamCandidate> = None;
                let mut first_err: Option<DownloadFailure> = None;
                if let Some(ref pre) = item.chosen_candidate {
                    let single = std::slice::from_ref(pre);
                    match try_candidate_list(single, &[0], false) {
                        Ok(art) => return Ok(art),
                        Err(DownloadFailure::Stopped(reason)) => {
                            return Err(DownloadFailure::Stopped(reason));
                        }
                        Err(e @ DownloadFailure::Error(_)) => {
                            failed_candidate = Some(pre.clone());
                            first_err = Some(e);
                        }
                    }
                }

                if item.control.is_stale_generation(gen_id) {
                    return Err(DownloadFailure::Stopped(DownloadStopReason::Paused));
                }

                let list = match fetch_media_streams(
                    &item.anime,
                    &item.episode,
                    settings.mode,
                    &settings.miruro_base,
                ) {
                    Ok(l) => l,
                    Err(e) => {
                        return Err(first_err.unwrap_or_else(|| DownloadFailure::Error(e)));
                    }
                };

                let had_partial = dir_has_partial_download(&item.control.part_dir);
                let mut seen_urls: HashSet<String> = HashSet::new();
                if let Some(ref bad) = failed_candidate {
                    seen_urls.insert(bad.video_url.clone());
                }
                let mut ordered_indices: Vec<usize> = Vec::new();
                let mut preserve_first_staging = false;
                if let Some(ref prev) = failed_candidate {
                    if let Some(refresh_i) = list.iter().position(|c| {
                        c.server.eq_ignore_ascii_case(&prev.server)
                            && c.quality.eq_ignore_ascii_case(&prev.quality)
                            && seen_urls.insert(c.video_url.clone())
                    }) {
                        ordered_indices.push(refresh_i);
                        preserve_first_staging = true;
                    }
                }
                if !had_partial {
                    if let Some(pref_i) = select_closest_quality_index(&list, &quality_pref)
                        && seen_urls.insert(list[pref_i].video_url.clone())
                    {
                        ordered_indices.push(pref_i);
                    }
                    for (i, c) in list.iter().enumerate() {
                        if seen_urls.insert(c.video_url.clone()) {
                            ordered_indices.push(i);
                        }
                    }
                }
                if ordered_indices.is_empty() {
                    return Err(first_err.unwrap_or_else(|| {
                        DownloadFailure::Error("No valid stream found".to_string())
                    }));
                }
                let reset_before_first = failed_candidate.is_some() && !preserve_first_staging && !had_partial;
                try_candidate_list(&list, &ordered_indices, reset_before_first)
            })();

            drop(_slot_guard);
            if !item.control.is_stale_generation(gen_id) {
                let _ = tx.send(WorkerEvent::DownloadFinished {
                    id: item.id,
                    gen_id,
                    result: outcome,
                });
                ctx.request_repaint();
            }
        });
    }

    pub fn pause_download(&mut self, id: u64) {
        if let Some(item) = self.downloads.iter_mut().find(|d| d.id == id) {
            item.control.request_pause_async();
            item.status = DownloadStatus::Paused;
            download_slot_semaphore().1.notify_all();
        }
    }

    pub fn resume_download(&mut self, id: u64, ctx: egui::Context) {
        if let Some(item) = self.downloads.iter_mut().find(|d| d.id == id) {
            let gen_id = item.control.begin_generation();
            item.status = DownloadStatus::Queued;
            let q = item.quality.clone();
            let cloned = item.clone();
            self.spawn_download_worker(cloned, q, gen_id, ctx);
        }
    }

    pub fn cancel_download(&mut self, id: u64) {
        if let Some(pos) = self.downloads.iter().position(|d| d.id == id) {
            let item = self.downloads.remove(pos);
            item.control.request_cancel_async();
            download_slot_semaphore().1.notify_all();
            self.refresh_saved_downloads();
        }
    }

    pub fn dismiss_failed_downloads(&mut self) {
        for d in &self.downloads {
            if matches!(d.status, DownloadStatus::Failed(_)) {
                cleanup_staging_dir(&d.control.part_dir);
            }
        }
        self.downloads
            .retain(|d| !matches!(d.status, DownloadStatus::Failed(_)));
    }

    pub fn switch_candidate(&mut self, new_idx: usize, relaunch: bool) {
        self.show_sub_picker = false;
        self.sub_picker_options.clear();
        self.sub_picker_key = None;
        self.sub_picker_loading = false;
        let saved_shift = self
            .active_session
            .as_ref()
            .and_then(|s| load_saved_sub_delay_ms(&s.anime.anilist_id));
        let manual_shift = saved_shift.unwrap_or_else(|| {
            if self.settings.auto_sub_sync {
                0
            } else {
                (self.settings.default_sub_delay_secs * 1000.0).round() as i64
            }
        });
        let (anime, ep_no, episodes, cand, resolved_sub) = {
            let Some(ref mut session) = self.active_session else {
                return;
            };
            if new_idx >= session.candidates.len() {
                return;
            }
            session.selected_index = new_idx;
            session.manual_sub_shift_ms = manual_shift;
            let cand = session.candidates[new_idx].clone();
            session.resolved_subtitle = resolve_media_subtitle_with_candidates(
                &session.anime,
                &session.episode,
                session.mode,
                new_idx,
                &session.candidates,
                &self.settings,
            );
            (
                session.anime.clone(),
                session.episode.clone(),
                session.episodes.clone(),
                cand,
                session.resolved_subtitle.clone(),
            )
        };

        if relaunch {
            if let Err(e) = launch_playback(
                &anime,
                &ep_no,
                &episodes,
                &cand,
                &resolved_sub,
                &self.settings,
                false,
            ) {
                self.set_status(format!("Player error: {e}"), true);
            } else {
                self.refresh_history();
                self.watch_party_engine
                    .set_active_player_anilist_id(&anime.anilist_id);
                if let Some(ref active_s) = self.active_session {
                    self.watch_party_engine
                        .notify_local_media_switched(WatchPartyMedia::from_playback_session(active_s));
                }
                let switched_msg = if anime.is_movie_display() {
                    format!("Switched to {} ({})", cand.server, cand.quality)
                } else if anime.is_series() {
                    format!("Switched to {} ({}) — playing {}", cand.server, cand.quality, ep_no)
                } else {
                    format!(
                        "Switched to {} ({}) — playing Episode {}",
                        cand.server, cand.quality, ep_no
                    )
                };
                self.set_status(switched_msg, false);
            }
        }
    }

    pub fn assign_anime_status(
        &mut self,
        anime: &AnimeSearchResult,
        list_id: &str,
        ctx: &egui::Context,
    ) {
        self.library.upsert_anime(anime);
        match self.library.set_status_list(&anime.anilist_id, list_id) {
            Ok(()) => {
                self.save_library_and_sync();
                let list_name = self
                    .library
                    .status_list_for(&anime.anilist_id)
                    .map(|l| l.name.clone())
                    .unwrap_or_default();
                self.set_status(
                    format!("Moved '{}' to {} (exclusive)", anime.title, list_name),
                    false,
                );
                let is_dropped_target = self
                    .library
                    .status_lists
                    .iter()
                    .any(|l| l.id == list_id && crate::library::LibraryState::is_dropped_status_list(l));
                if is_dropped_target {
                    self.prune_untracked_alerts();
                } else {
                    self.refresh_watching_latest_episodes(ctx.clone());
                }
            }
            Err(e) => self.set_status(e.to_string(), true),
        }
    }

    pub fn clear_anime_status(&mut self, anime: &AnimeSearchResult) {
        self.library.clear_status_list(&anime.anilist_id);
        self.save_library_and_sync();
        self.prune_untracked_alerts();
        self.set_status(
            format!("Removed '{}' from Status Lists", anime.title),
            false,
        );
    }

    pub fn create_custom_status_list(&mut self, name: &str) -> bool {
        match self.library.create_custom_status_list(name) {
            Ok(id) => {
                self.save_library_and_sync();
                self.selected_status_list_id = id;
                self.rename_list_input = name.trim().to_string();
                self.set_status(format!("Created status list '{}'", name.trim()), false);
                true
            }
            Err(e) => {
                self.set_status(e.to_string(), true);
                false
            }
        }
    }

    pub fn rename_custom_status_list(&mut self, list_id: &str, new_name: &str) {
        match self.library.rename_custom_status_list(list_id, new_name) {
            Ok(()) => {
                self.save_library_and_sync();
                self.set_status(format!("Renamed list to '{}'", new_name.trim()), false);
            }
            Err(e) => self.set_status(e.to_string(), true),
        }
    }

    pub fn delete_custom_status_list(&mut self, list_id: &str) {
        match self.library.delete_custom_status_list(list_id) {
            Ok(()) => {
                self.save_library_and_sync();
                self.selected_status_list_id = LIST_WATCHING.to_string();
                self.prune_untracked_alerts();
                self.set_status("Deleted custom status list.", false);
            }
            Err(e) => self.set_status(e.to_string(), true),
        }
    }

    pub fn toggle_anime_collection(
        &mut self,
        anime: &AnimeSearchResult,
        col_id: &str,
        ctx: &egui::Context,
    ) {
        self.library.upsert_anime(anime);
        match self
            .library
            .toggle_collection_item(&anime.anilist_id, col_id)
        {
            Ok(added) => {
                self.save_library_and_sync();
                let cname = self
                    .library
                    .collections
                    .iter()
                    .find(|c| c.id == col_id)
                    .map(|c| c.name.clone())
                    .unwrap_or_default();
                let verb = if added { "Added to" } else { "Removed from" };
                if added {
                    self.refresh_watching_latest_episodes(ctx.clone());
                } else {
                    self.prune_untracked_alerts();
                }
                self.set_status(format!("{verb} collection '{cname}'"), false);
            }
            Err(e) => self.set_status(e.to_string(), true),
        }
    }

    pub fn create_collection(&mut self, name: &str) -> bool {
        match self.library.create_collection(name) {
            Ok(id) => {
                self.save_library_and_sync();
                self.selected_collection_id = id;
                self.rename_collection_input = name.trim().to_string();
                self.set_status(format!("Created collection '{}'", name.trim()), false);
                true
            }
            Err(e) => {
                self.set_status(e.to_string(), true);
                false
            }
        }
    }

    pub fn rename_collection(&mut self, col_id: &str, new_name: &str) {
        match self.library.rename_collection(col_id, new_name) {
            Ok(()) => {
                self.save_library_and_sync();
                self.set_status(
                    format!("Renamed collection to '{}'", new_name.trim()),
                    false,
                );
            }
            Err(e) => self.set_status(e.to_string(), true),
        }
    }

    pub fn delete_collection(&mut self, col_id: &str) {
        match self.library.delete_collection(col_id) {
            Ok(()) => {
                self.save_library_and_sync();
                self.selected_collection_id = self
                    .library
                    .collections
                    .first()
                    .map(|c| c.id.clone())
                    .unwrap_or_default();
                self.prune_untracked_alerts();
                self.set_status("Deleted collection.", false);
            }
            Err(e) => self.set_status(e.to_string(), true),
        }
    }

    pub fn set_status_list_visible_to_friends(&mut self, list_id: &str, visible: bool) {
        if self.library.set_status_list_visible_to_friends(list_id, visible) {
            self.save_library_and_sync();
        }
    }

    pub fn set_collection_visible_to_friends(&mut self, col_id: &str, visible: bool) {
        if self.library.set_collection_visible_to_friends(col_id, visible) {
            self.save_library_and_sync();
        }
    }

    pub fn set_all_library_visible_to_friends(&mut self, visible: bool) {
        if self.library.set_all_visible_to_friends(visible) {
            self.save_library_and_sync();
        }
    }

    pub fn set_profile_locked(&mut self, locked: bool) {
        if self.library.set_profile_locked(locked) {
            self.save_library_and_sync();
        }
    }

    /// Collects anime IDs to track for personal Latest Episodes strictly from `Watching`
    /// and active Continue Watching entries (never `Plan to Watch` or `Dropped`).
    pub fn tracked_latest_anime_ids(&self) -> Vec<String> {
        let active_cw_ids: Vec<String> = self
            .history
            .iter()
            .filter(|e| !is_entry_hidden_from_cw(e, &self.cw_hidden))
            .map(|e| e.anilist_id.clone())
            .collect();
        self.library.tracked_latest_anime_ids_with_cw(&active_cw_ids)
    }

    pub fn tracked_latest_anime_count(&self) -> usize {
        self.tracked_latest_anime_ids().len()
    }

    pub fn refresh_upcoming_countdowns(&mut self, force_refresh: bool, ctx: egui::Context) {
        if self.logged_in_user.is_none() {
            return;
        }
        let completed_ids: HashSet<String> = self
            .library
            .status_lists
            .iter()
            .find(|l| l.id == "completed")
            .map(|l| l.items.iter().map(|s| extract_anilist_id(s).to_string()).collect())
            .unwrap_or_default();
        let dropped_ids: HashSet<String> = self
            .library
            .dropped_anime_ids()
            .into_iter()
            .map(|s| extract_anilist_id(&s).to_string())
            .collect();

        let mut watchlist_ids = Vec::new();
        let mut seen = HashSet::new();
        for list_id in ["watching", "plan_to_watch"] {
            if let Some(list) = self.library.status_lists.iter().find(|l| l.id == list_id) {
                for raw in &list.items {
                    let cid = extract_anilist_id(raw).trim().to_string();
                    if !cid.is_empty()
                        && !completed_ids.contains(&cid)
                        && !dropped_ids.contains(&cid)
                        && seen.insert(cid.clone())
                    {
                        watchlist_ids.push(cid);
                    }
                }
            }
        }
        for h in &self.history {
            let cid = extract_anilist_id(&h.anilist_id).trim().to_string();
            if !cid.is_empty()
                && !completed_ids.contains(&cid)
                && !dropped_ids.contains(&cid)
                && seen.insert(cid.clone())
            {
                watchlist_ids.push(cid);
            }
        }

        let candidates: Vec<AnimeSearchResult> = watchlist_ids
            .into_iter()
            .filter_map(|id| {
                let item = self.resolve_or_placeholder_anime(&id);
                if item.is_movie_display() {
                    None
                } else {
                    Some(item)
                }
            })
            .collect();
        if candidates.is_empty() {
            self.next_episode_map.clear();
            return;
        }

        let tx = self.tx.clone();
        thread::spawn(move || {
            let fetched = crate::next_episode::fetch_for_items(&candidates, force_refresh);
            let _ = tx.send(WorkerEvent::UpcomingCountdownsLoaded(fetched));
            ctx.request_repaint();
        });
    }

    pub fn fetch_details_next_episode(&self, anime: AnimeSearchResult, ctx: egui::Context) {
        if anime.is_movie_display() {
            return;
        }
        let target_id = extract_anilist_id(&anime.anilist_id).trim().to_string();
        let tx = self.tx.clone();
        thread::spawn(move || {
            let info = crate::next_episode::fetch_for_single(&anime, false);
            let _ = tx.send(WorkerEvent::DetailsNextEpisodeLoaded {
                anilist_id: target_id,
                info,
            });
            ctx.request_repaint();
        });
    }

    pub fn refresh_watching_latest_episodes(&mut self, ctx: egui::Context) {
        let tracked_ids = self.tracked_latest_anime_ids();
        if tracked_ids.is_empty() {
            self.watching_alerts.clear();
            self.watching_feed_loading = false;
            return;
        }
        self.watching_feed_loading = true;
        let mut excluded_ids = self.library.dropped_anime_ids();
        excluded_ids.extend(self.library.plan_to_watch_anime_ids());
        let catalog_snapshot = self.library.catalog.clone();
        let history_map: HashMap<String, String> = self
            .history
            .iter()
            .map(|h| (extract_anilist_id(&h.anilist_id).to_string(), h.ep_no.clone()))
            .collect();
        let base = self.settings.miruro_base.clone();
        let tx = self.tx.clone();
        thread::spawn(move || {
            let now_unix = std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap_or(Duration::ZERO)
                .as_secs();
            let airing_res =
                fetch_anilist_latest_airing_with_sequels(&tracked_ids, &excluded_ids, now_unix);
            let mut recent_entries: Vec<(String, u64, Option<String>)> = airing_res
                .airing_times
                .iter()
                .filter_map(|(id, &ts)| {
                    if !excluded_ids.contains(id) && is_within_one_week(Some(ts), now_unix) {
                        let root = airing_res.sequel_roots.get(id).cloned();
                        Some((id.clone(), ts, root))
                    } else {
                        None
                    }
                })
                .collect();
            recent_entries.sort_by_key(|(_, ts, _)| std::cmp::Reverse(*ts));

            let missing_meta_ids: Vec<String> = recent_entries
                .iter()
                .map(|(id, _, _)| id.clone())
                .filter(|id| {
                    catalog_snapshot
                        .get(id)
                        .is_none_or(|a| a.cover_url.is_none())
                })
                .collect();
            let fetched_meta: HashMap<String, AniListMetadata> = if missing_meta_ids.is_empty() {
                HashMap::new()
            } else {
                fetch_anilist_metadata_batch(&missing_meta_ids)
                    .into_iter()
                    .map(|m| (m.anilist_id.clone(), m))
                    .collect()
            };

            let recent_items: Vec<(
                usize,
                AnimeSearchResult,
                Option<String>,
                Option<u64>,
                Option<String>,
            )> = recent_entries
                .into_iter()
                .enumerate()
                .filter_map(|(idx, (al_id, ts, source_id))| {
                    let mut anime_opt = catalog_snapshot.get(&al_id).cloned();
                    if let Some(meta) = fetched_meta.get(&al_id).cloned() {
                        anime_opt = Some(match anime_opt {
                            Some(mut existing) => {
                                merge_metadata_into_anime(&mut existing, &meta);
                                existing
                            }
                            None => metadata_to_search_result(meta),
                        });
                    }
                    let anime = anime_opt?;
                    let watched_ep = history_map.get(&al_id).cloned();
                    Some((idx, anime, watched_ep, Some(ts), source_id))
                })
                .collect();

            let queue = std::sync::Mutex::new(recent_items.into_iter());
            let alerts_mtx = std::sync::Mutex::new(Vec::<(usize, LatestEpisodeAlert)>::new());
            let worker_count = 4usize;
            thread::scope(|s| {
                for _ in 0..worker_count {
                    s.spawn(|| loop {
                        let next = queue.lock().ok().and_then(|mut g| g.next());
                        let Some((idx, mut anime, watched_ep, aired_at, source_anilist_id)) = next
                        else {
                            break;
                        };
                        if anime.miruro_id.is_empty() {
                            for q in miruro_search_query_variants(&anime) {
                                if let Ok(list) = miruro_search(&q, false, &base) {
                                    if let Some(m) = list
                                        .iter()
                                        .find(|a| extract_anilist_id(&a.anime_id) == anime.anilist_id)
                                        .cloned()
                                        .or_else(|| list.into_iter().next())
                                    {
                                        anime = merge_resolved_miruro_anime(m, &anime);
                                        break;
                                    }
                                }
                            }
                        }
                        if anime.miruro_id.is_empty() {
                            continue;
                        }
                        if let Ok(eps) = miruro_episodes(&anime.anime_id, &base) {
                            if let Some(latest_ep) = eps.last().cloned() {
                                if let Ok(mut guard) = alerts_mtx.lock() {
                                    guard.push((
                                        idx,
                                        LatestEpisodeAlert {
                                            anilist_id: anime.anilist_id.clone(),
                                            title: anime.title.clone(),
                                            latest_ep,
                                            watched_ep,
                                            total_count: eps.len(),
                                            episodes: eps,
                                            aired_at,
                                            source_anilist_id,
                                            anime,
                                        },
                                    ));
                                }
                            }
                        }
                    });
                }
            });

            let mut indexed = alerts_mtx.into_inner().unwrap_or_default();
            indexed.sort_by_key(|(idx, a)| {
                let is_new = match a.watched_ep.as_deref() {
                    None => true,
                    Some(w) => a
                        .episodes
                        .iter()
                        .position(|e| e == w)
                        .is_none_or(|pos| pos + 1 < a.episodes.len()),
                };
                (
                    std::cmp::Reverse(is_new),
                    std::cmp::Reverse(a.aired_at.unwrap_or(0)),
                    *idx,
                )
            });
            let alerts: Vec<LatestEpisodeAlert> = indexed.into_iter().map(|(_, a)| a).collect();
            let _ = tx.send(WorkerEvent::WatchingAlertsLoaded { alerts });
            ctx.request_repaint();
        });
    }

    pub fn trigger_countdown_lookup(&mut self, ctx: egui::Context) {
        let q = self.countdown_query.trim().to_string();
        if q.is_empty() {
            return;
        }
        self.busy_message = Some(format!("Checking AnimeSchedule for '{q}'..."));
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = fetch_next_episode_countdown(&q).map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::CountdownLoaded { results: res });
            ctx.request_repaint();
        });
    }

    pub fn select_theme_action(&mut self, chosen: crate::theme::AppTheme, ctx: &egui::Context) {
        self.settings.theme = chosen;
        self.settings.theme_default_migrated_obsidian = true;
        theme::set_active_theme(chosen);
        theme::apply_cinematic_theme(ctx);
        if let Ok(icon) = eframe::icon_data::from_png_bytes(chosen.logo_png_bytes()) {
            ctx.send_viewport_cmd(egui::ViewportCommand::Icon(Some(Arc::new(icon))));
        }
        let _ = save_gui_settings_file(&self.settings);
        crate::app_icon::sync_external_app_icon_async(chosen);
        ctx.request_repaint();
    }

    pub fn set_liquid_glass_action(&mut self, enabled: bool, ctx: &egui::Context) {
        self.settings.liquid_glass = enabled;
        theme::set_liquid_glass(enabled);
        theme::apply_cinematic_theme(ctx);
        let _ = save_gui_settings_file(&self.settings);
        ctx.request_repaint();
    }

    pub fn set_downloads_view_mode(&mut self, mode: DownloadsViewMode) {
        if self.settings.downloads_view_mode != mode {
            self.settings.downloads_view_mode = mode;
            let _ = save_gui_settings_file(&self.settings);
        }
    }

    pub fn save_settings_action(&mut self) {
        let trimmed = self.settings.download_dir.trim().to_string();
        if trimmed.is_empty() {
            self.settings.download_dir = default_download_dir();
            self.settings.download_dir_customized = false;
        } else {
            self.settings.download_dir = trimmed;
            self.settings.download_dir_customized =
                self.settings.download_dir != default_download_dir();
        }
        if let Err(e) = std::fs::create_dir_all(&self.settings.download_dir) {
            self.set_status(
                format!("Could not create download folder '{}': {e}", self.settings.download_dir),
                true,
            );
            return;
        }
        self.refresh_saved_downloads();
        match save_gui_settings_file(&self.settings) {
            Ok(p) => self.set_status(format!("Saved settings to {}", p.display()), false),
            Err(e) => self.set_status(format!("Save failed: {e}"), true),
        }
    }

    pub fn apply_download_dir(&mut self, path: &str, customized: bool) {
        let trimmed = path.trim();
        let target = if trimmed.is_empty() {
            default_download_dir()
        } else {
            trimmed.to_string()
        };
        if let Err(e) = std::fs::create_dir_all(&target) {
            self.set_status(
                format!("Could not create download folder '{target}': {e}"),
                true,
            );
            return;
        }
        self.settings.download_dir = target.clone();
        self.settings.download_dir_customized = customized;
        self.refresh_saved_downloads();
        match save_gui_settings_file(&self.settings) {
            Ok(_) => self.set_status(format!("Download folder set to {target}"), false),
            Err(e) => self.set_status(format!("Save failed: {e}"), true),
        }
    }

    pub fn browse_download_folder_action(&self, ctx: egui::Context) {
        let init_path = PathBuf::from(self.settings.download_dir.trim());
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = pick_download_directory(Some(&init_path)).map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::DownloadFolderPicked { result: res });
            ctx.request_repaint();
        });
    }

    #[cfg(not(windows))]
    pub fn install_desktop_action(&mut self) {
        match install_desktop_entry() {
            Ok(p) => self.set_status(format!("Installed desktop entry at {}", p.display()), false),
            Err(e) => self.set_status(format!("Could not install .desktop launcher: {e}"), true),
        }
    }

    pub fn translate_local_sub_action(
        &mut self,
        in_p: PathBuf,
        out_p: PathBuf,
        ctx: egui::Context,
    ) {
        if !in_p.is_file() {
            self.set_status(
                format!("Input subtitle file does not exist: {}", in_p.display()),
                true,
            );
            return;
        }
        self.busy_message = Some(format!("Translating {} to Arabic...", in_p.display()));
        let tx = self.tx.clone();
        thread::spawn(move || {
            let res = translate_subtitle_file(&in_p, &out_p, "ar")
                .map(|()| out_p)
                .map_err(|e| e.to_string());
            let _ = tx.send(WorkerEvent::SubFileTranslated { result: res });
            ctx.request_repaint();
        });
    }

    fn poll_worker_events(&mut self, ctx: &egui::Context) {
        while let Ok(ev) = self.rx.try_recv() {
            match ev {
                WorkerEvent::SearchResults {
                    query,
                    media_filter,
                    seq,
                    results,
                } => {
                    if seq != self.search_req_seq {
                        continue;
                    }
                    self.search_in_flight = false;
                    self.search_loading_more = false;
                    self.search_has_more = false;
                    self.busy_message = None;
                    self.search_completed_query = query.trim().to_string();
                    self.search_completed_media_filter = media_filter;
                    match results {
                        Ok((list, meta)) => {
                            self.search_item_meta.extend(meta);
                            if list.is_empty() {
                                self.raw_search_results.clear();
                                self.search_results.clear();
                            } else {
                                for item in &list {
                                    self.library.upsert_anime(item);
                                }
                                let _ = self.library.save();
                                self.raw_search_results = list;
                                self.reapply_client_filters();
                                self.set_status(
                                    format!("Found {} results for '{query}'", self.search_results.len()),
                                    false,
                                );
                                self.request_missing_posters(ctx);

                                if self.pending_select_nth.is_some()
                                    || self.pending_auto_episode.is_some()
                                {
                                    let auto_idx = self
                                        .pending_select_nth
                                        .take()
                                        .and_then(|n| n.checked_sub(1))
                                        .unwrap_or(0);
                                    if let Some(chosen) = self.search_results.get(auto_idx).cloned()
                                    {
                                        self.trigger_load_episodes(chosen, ctx.clone());
                                    }
                                }
                            }
                        }
                        Err(err) => {
                            self.raw_search_results.clear();
                            self.search_results.clear();
                            self.set_status(err, true);
                        }
                    }
                }
                WorkerEvent::DiscoverFilteredResults {
                    seq,
                    append,
                    batch_done,
                    results,
                } => {
                    if seq != self.search_req_seq {
                        continue;
                    }
                    if batch_done {
                        self.search_in_flight = false;
                        self.search_loading_more = false;
                        self.busy_message = None;
                    }
                    match results {
                        Ok((items, meta, next_cursor, has_more)) => {
                            self.search_item_meta.extend(meta);
                            self.search_discover_cursor = next_cursor;
                            self.search_has_more = has_more;
                            for item in &items {
                                self.library.upsert_anime(item);
                            }
                            let _ = self.library.save();
                            if append {
                                let mut seen: HashSet<String> = self
                                    .raw_search_results
                                    .iter()
                                    .map(|i| i.anilist_id.clone())
                                    .collect();
                                for item in items {
                                    if seen.insert(item.anilist_id.clone()) {
                                        self.raw_search_results.push(item);
                                    }
                                }
                            } else {
                                self.raw_search_results = items;
                            }
                            self.reapply_client_filters();
                            self.request_missing_posters(ctx);
                        }
                        Err(err) => {
                            if !append {
                                self.raw_search_results.clear();
                                self.search_results.clear();
                                self.search_has_more = false;
                            } else {
                                // Keep Load More visible & already-appended items intact on transient/429 error
                                self.search_has_more = true;
                            }
                            self.set_status(err, true);
                        }
                    }
                }
                WorkerEvent::LateSubtitleAttached {
                    anime_id,
                    episode,
                    subtitle,
                } => {
                    if let Some(ref mut session) = self.active_session {
                        if session.anime.anime_id == anime_id && session.episode == episode {
                            session.resolved_subtitle = subtitle;
                        }
                    }
                }
                WorkerEvent::ArabicSubOptionsLoaded {
                    anime_id,
                    episode,
                    options,
                } => {
                    if let Some(ref session) = self.active_session {
                        if session.anime.anime_id == anime_id && session.episode == episode {
                            self.sub_picker_loading = false;
                            self.sub_picker_options = options;
                        }
                    }
                }
                WorkerEvent::SubtitleSwitched {
                    anime_id,
                    episode,
                    result,
                } => {
                    self.sub_picker_loading = false;
                    match result {
                        Ok(subtitle) => {
                            let summary = subtitle.summary();
                            if let Some(ref mut session) = self.active_session {
                                if session.anime.anime_id == anime_id && session.episode == episode
                                {
                                    session.resolved_subtitle = subtitle;
                                    session.manual_sub_shift_ms = 0;
                                    save_sub_delay_ms(&session.anime.anilist_id, 0);
                                }
                            }
                            self.set_status(format!("Subtitle updated: {summary}"), false);
                        }
                        Err(err) => self.set_status(format!("Subtitle switch failed: {err}"), true),
                    }
                }
                WorkerEvent::AutocompleteResults { query, results } => {
                    if self.search_query.trim() == query && !results.is_empty() {
                        for item in &results {
                            self.library.upsert_anime(item);
                        }
                        self.autocomplete_results = results;
                        self.autocomplete_selected_idx = None;
                        self.autocomplete_open = self.tab != NavTab::Search;
                        self.request_missing_posters(ctx);
                    }
                }
                WorkerEvent::EpisodesLoaded {
                    anime,
                    episodes,
                    series_meta,
                    open_details,
                } => {
                    self.busy_message = None;
                    self.library.upsert_anime(&anime);
                    let _ = self.library.save();
                    if !series_meta.is_empty() {
                        if let Some(first_season) = series_meta.first().map(|m| m.season) {
                            self.selected_series_season = first_season;
                        }
                        self.series_episodes_cache
                            .insert(anime.anilist_id.clone(), series_meta);
                    }
                    match episodes {
                        Ok(eps) => {
                            self.episode_lists_cache
                                .insert(anime.anilist_id.clone(), eps.clone());
                            self.reconcile_continue_watching();
                            self.selected_anime = Some(anime.clone());
                            self.episodes = eps.clone();
                            if !anime.is_cinema() {
                                self.ensure_franchise_loaded(&anime.anilist_id, ctx.clone());
                            }
                            if open_details {
                                self.tab = NavTab::Details;
                            }
                            if let Some(spec) = self.pending_auto_episode.take() {
                                self.range_spec = spec;
                                self.trigger_play_range(
                                    self.settings.player == PlayerKind::Download,
                                    ctx.clone(),
                                );
                            } else {
                                let msg = if anime.is_movie() {
                                    format!("Ready to play {}", anime.title)
                                } else {
                                    format!("Loaded {} episodes for {}", eps.len(), anime.title)
                                };
                                self.set_status(msg, false);
                            }
                            self.request_missing_posters(ctx);
                        }
                        Err(err) => {
                            self.last_failed_playback = self.last_playback_attempt.take();
                            self.set_status(err, true);
                        }
                    }
                }
                WorkerEvent::PlaybackStatusUpdate { message } => {
                    self.busy_message = Some(message);
                }
                WorkerEvent::PlaybackPrepared { seq, result } => {
                    if seq != self.playback_request_seq {
                        continue;
                    }
                    self.busy_message = None;
                    self.show_sub_picker = false;
                    self.sub_picker_options.clear();
                    self.sub_picker_key = None;
                    self.sub_picker_loading = false;
                    match result {
                        Ok((session, debug_only)) => {
                            self.last_failed_playback = None;
                            self.last_playback_attempt = None;
                            self.episode_lists_cache
                                .insert(session.anime.anilist_id.clone(), session.episodes.clone());
                            self.refresh_history();
                            if !debug_only {
                                self.refresh_watching_latest_episodes(ctx.clone());
                            }
                            let msg = if debug_only {
                                if session.anime.is_movie_display() {
                                    format!(
                                        "Fetched {} stream links for {}",
                                        session.candidates.len(),
                                        session.anime.title
                                    )
                                } else if session.anime.is_series() {
                                    format!(
                                        "Fetched {} stream links for {} {}",
                                        session.candidates.len(),
                                        session.anime.title,
                                        session.episode
                                    )
                                } else {
                                    format!(
                                        "Fetched {} stream links for {} Ep {}",
                                        session.candidates.len(),
                                        session.anime.title,
                                        session.episode
                                    )
                                }
                            } else if session.anime.is_movie_display() {
                                format!("Playing {}", session.anime.title)
                            } else if session.anime.is_series() {
                                format!("Playing {} — {}", session.anime.title, session.episode)
                            } else {
                                format!(
                                    "Playing {} — Episode {}",
                                    session.anime.title, session.episode
                                )
                            };
                            let switched_ep = !debug_only
                                && (self.episode_transition_banner.is_some()
                                    || self.active_session.as_ref().is_some_and(|cur| {
                                        cur.episode != session.episode
                                            && ((!cur.anime.anilist_id.is_empty()
                                                && cur.anime.anilist_id == session.anime.anilist_id)
                                                || cur.anime.title.eq_ignore_ascii_case(&session.anime.title))
                                    }));
                            self.show_debug_inspector = debug_only;
                            self.show_sources_drawer = debug_only;
                            if switched_ep {
                                self.episode_transition_banner =
                                    Some((session.episode.clone(), Instant::now(), true));
                            }
                            if !debug_only {
                                self.watch_party_engine
                                    .set_active_player_anilist_id(&session.anime.anilist_id);
                                self.watch_party_engine.notify_local_media_switched(
                                    WatchPartyMedia::from_playback_session(&session),
                                );
                            }
                            self.active_session = Some(session);
                            self.tab = NavTab::NowPlaying;
                            self.set_status(msg, false);
                        }
                        Err(err) => {
                            self.last_failed_playback = self.last_playback_attempt.take();
                            self.set_status(err, true);
                        }
                    }
                }
                WorkerEvent::RangeCompleted { summary } => {
                    self.busy_message = None;
                    self.refresh_history();
                    match summary {
                        Ok(msg) => self.set_status(msg, false),
                        Err(err) => {
                            self.last_failed_playback = self.last_playback_attempt.take();
                            self.set_status(err, true);
                        }
                    }
                }
                WorkerEvent::DownloadQualitiesProbed {
                    anime_id,
                    first_episode,
                    result,
                } => {
                    if let Some(ref mut prompt) = self.download_prompt {
                        if prompt.anime.anime_id == anime_id
                            && prompt.episodes.first().is_some_and(|e| e == &first_episode)
                        {
                            prompt.probing = false;
                            match result {
                                Ok(cands) => {
                                    let detected = available_quality_labels(&cands);
                                    let mut merged = Vec::new();
                                    merged.push("best".to_string());
                                    for q in &detected {
                                        if !merged.iter().any(|x| x.eq_ignore_ascii_case(q)) {
                                            merged.push(q.clone());
                                        }
                                    }
                                    for std_q in ["1080p", "720p", "480p", "360p", "worst"] {
                                        if !merged.iter().any(|x| x.eq_ignore_ascii_case(std_q)) {
                                            merged.push(std_q.to_string());
                                        }
                                    }
                                    prompt.available_qualities = merged;
                                    let def_idx = select_closest_quality_index(
                                        &cands,
                                        &prompt.selected_quality,
                                    );
                                    prompt.selected_candidate_idx = def_idx;
                                    if prompt.episodes.len() == 1 {
                                        if let Some(ci) = def_idx {
                                            prompt.selected_quality = cands[ci].quality.clone();
                                        }
                                    } else if let Some(first_q) = detected.first() {
                                        if !detected
                                            .iter()
                                            .any(|q| q.eq_ignore_ascii_case(&prompt.selected_quality))
                                            && !prompt.selected_quality.eq_ignore_ascii_case("best")
                                            && !prompt.selected_quality.eq_ignore_ascii_case("worst")
                                        {
                                            prompt.selected_quality = first_q.clone();
                                        }
                                    }
                                    let probed_len = cands.len();
                                    prompt.probe_candidates = cands.clone();
                                    prompt.probe_sizes = vec![None; probed_len];
                                    prompt.probe_sizes_pending = probed_len;
                                    prompt.probe_error = None;
                                    for (cand_idx, cand) in cands.into_iter().enumerate() {
                                        let tx = self.tx.clone();
                                        let ctx_c = ctx.clone();
                                        let aid = anime_id.clone();
                                        let fep = first_episode.clone();
                                        thread::spawn(move || {
                                            let size_bytes = estimate_candidate_total_bytes(&cand);
                                            let _ = tx.send(WorkerEvent::DownloadCandidateSizeProbed {
                                                anime_id: aid,
                                                first_episode: fep,
                                                candidate_idx: cand_idx,
                                                size_bytes,
                                            });
                                            ctx_c.request_repaint();
                                        });
                                    }
                                }
                                Err(err) => {
                                    prompt.probe_error = Some(err);
                                }
                            }
                        }
                    }
                }
                WorkerEvent::DownloadCandidateSizeProbed {
                    anime_id,
                    first_episode,
                    candidate_idx,
                    size_bytes,
                } => {
                    if let Some(ref mut prompt) = self.download_prompt {
                        if prompt.anime.anime_id == anime_id
                            && prompt.episodes.first().is_some_and(|e| e == &first_episode)
                            && candidate_idx < prompt.probe_sizes.len()
                        {
                            prompt.probe_sizes[candidate_idx] = size_bytes;
                            prompt.probe_sizes_pending =
                                prompt.probe_sizes_pending.saturating_sub(1);
                        }
                    }
                }
                WorkerEvent::DownloadStarted { id, gen_id } => {
                    if let Some(item) = self.downloads.iter_mut().find(|d| d.id == id) {
                        if item.control.current_generation() == gen_id
                            && !item.control.is_cancelled()
                            && !item.control.is_paused()
                        {
                            item.status = DownloadStatus::Downloading;
                        }
                    }
                }
                WorkerEvent::DownloadCandidateSelected {
                    id,
                    gen_id,
                    candidate,
                } => {
                    if let Some(item) = self.downloads.iter_mut().find(|d| d.id == id) {
                        if item.control.current_generation() == gen_id {
                            item.quality = candidate.quality.clone();
                            item.chosen_candidate = Some(candidate);
                        }
                    }
                }
                WorkerEvent::DownloadFinished { id, gen_id, result } => {
                    let mut banner = None;
                    let mut saved_entry = None;
                    let mut remove_idx = None;
                    if let Some(pos) = self.downloads.iter().position(|d| d.id == id) {
                        if self.downloads[pos].control.current_generation() != gen_id {
                            continue;
                        }
                        match result {
                            Ok(artifact) => {
                                let item = &self.downloads[pos];
                                let size_bytes = std::fs::metadata(&artifact.video_path)
                                    .map(|m| m.len())
                                    .unwrap_or(0);
                                let now_secs = std::time::SystemTime::now()
                                    .duration_since(std::time::UNIX_EPOCH)
                                    .unwrap_or_default()
                                    .as_secs();
                                saved_entry = Some(SavedDownload {
                                    anime_id: item.anime.anime_id.clone(),
                                    anilist_id: item.anime.anilist_id.clone(),
                                    title: item.anime.title.clone(),
                                    episode: item.episode.clone(),
                                    video_path: artifact.video_path.clone(),
                                    subtitle_path: artifact.subtitle_path,
                                    downloaded_at: now_secs,
                                    file_size_bytes: size_bytes,
                                    season_name: artifact.season_name,
                                    skip_times: artifact.skip_times,
                                    duration_secs: artifact.duration_secs,
                                    mal_id: extract_mal_id(&item.anime.anime_id).to_string(),
                                    has_embedded_subtitle: artifact.has_embedded_subtitle,
                                    progress_percent: 0.0,
                                    last_opened_at: now_secs as i64,
                                    reached_90_at: None,
                                    pinned: false,
                                });
                                banner = Some((
                                    if item.anime.is_movie_display() {
                                        if self.is_rtl() {
                                            format!("اكتمل تنزيل {}", ltr_iso(&item.title))
                                        } else {
                                            format!(
                                                "Downloaded {} -> {}",
                                                item.title,
                                                artifact.video_path.display()
                                            )
                                        }
                                    } else if item.anime.is_series() {
                                        if self.is_rtl() {
                                            format!(
                                                "اكتمل تنزيل {} {}",
                                                ltr_iso(&item.title),
                                                ltr_iso(&item.episode)
                                            )
                                        } else {
                                            format!(
                                                "Downloaded {} {} -> {}",
                                                item.title,
                                                item.episode,
                                                artifact.video_path.display()
                                            )
                                        }
                                    } else if self.is_rtl() {
                                        format!(
                                            "اكتمل تنزيل {} الحلقة {}",
                                            ltr_iso(&item.title),
                                            ltr_iso(&item.episode)
                                        )
                                    } else {
                                        format!(
                                            "Downloaded {} Ep {} -> {}",
                                            item.title,
                                            item.episode,
                                            artifact.video_path.display()
                                        )
                                    },
                                    false,
                                ));
                                remove_idx = Some(pos);
                            }
                            Err(DownloadFailure::Stopped(DownloadStopReason::Cancelled)) => {
                                remove_idx = Some(pos);
                            }
                            Err(DownloadFailure::Stopped(DownloadStopReason::Paused)) => {
                                self.downloads[pos].status = DownloadStatus::Paused;
                            }
                            Err(DownloadFailure::Error(err)) => {
                                let title = self.downloads[pos].title.clone();
                                let ep = self.downloads[pos].episode.clone();
                                let is_mv = self.downloads[pos].anime.is_movie_display();
                                let is_tv = self.downloads[pos].anime.is_series();
                                let fail_msg = if is_mv {
                                    format!("Download failed for {title}: {err}")
                                } else if is_tv {
                                    format!("Download failed for {title} {ep}: {err}")
                                } else {
                                    format!("Download failed for {title} Ep {ep}: {err}")
                                };
                                banner = Some((fail_msg, true));
                                self.downloads[pos].status = DownloadStatus::Failed(err);
                            }
                        }
                    }
                    if let Some(pos) = remove_idx {
                        self.downloads.remove(pos);
                    }
                    if let Some(entry) = saved_entry {
                        upsert_saved_download(&mut self.saved_downloads, entry);
                        self.request_missing_posters(ctx);
                    }
                    if let Some((msg, is_err)) = banner {
                        self.set_status(msg, is_err);
                    }
                    self.refresh_history();
                }
                WorkerEvent::OfflinePlaySaved {
                    saved,
                    anime,
                    episodes,
                } => {
                    self.busy_message = None;
                    let eps_opt = (!episodes.is_empty()).then_some(episodes);
                    self.play_saved_download(saved, Some(anime), eps_opt, ctx);
                }
                WorkerEvent::CountdownLoaded { results } => {
                    self.busy_message = None;
                    match results {
                        Ok(items) => {
                            if items.is_empty() {
                                self.set_status("No schedule entries found.", true);
                            } else {
                                self.set_status(
                                    format!("Loaded {} schedule entries", items.len()),
                                    false,
                                );
                            }
                            self.countdowns = items;
                        }
                        Err(err) => self.set_status(format!("Schedule error: {err}"), true),
                    }
                }
                WorkerEvent::FillerMapLoaded { anilist_id, map } => {
                    self.filler_cache.insert(anilist_id, map);
                }
                WorkerEvent::SubFileTranslated { result } => {
                    self.busy_message = None;
                    match result {
                        Ok(out_path) => self.set_status(
                            format!("Translated Arabic subtitle saved to {}", out_path.display()),
                            false,
                        ),
                        Err(err) => {
                            self.set_status(format!("Subtitle translation failed: {err}"), true)
                        }
                    }
                }
                WorkerEvent::DownloadFolderPicked { result } => match result {
                    Ok(Some(chosen)) => {
                        let s = chosen.to_string_lossy().into_owned();
                        self.apply_download_dir(&s, s != default_download_dir());
                    }
                    Ok(None) => {}
                    Err(err) => self.set_status(err, true),
                }
                WorkerEvent::MetadataBatchLoaded { items } => {
                    let mut new_images: Vec<(String, Option<String>)> = Vec::new();
                    for meta in items {
                        if let Some(existing) = self.library.catalog.get_mut(&meta.anilist_id) {
                            merge_metadata_into_anime(existing, &meta);
                        } else {
                            let title = meta
                                .english_title
                                .clone()
                                .or_else(|| meta.romaji_title.clone())
                                .unwrap_or_else(|| format!("AniList #{}", meta.anilist_id));
                            let mut entry = AnimeSearchResult {
                                anime_id: format!("{}::{}", meta.anilist_id, meta.mal_id.as_deref().unwrap_or("")),
                                anilist_id: meta.anilist_id.clone(),
                                miruro_id: String::new(),
                                mal_id: meta.mal_id.clone().unwrap_or_default(),
                                title,
                                english_title: meta.english_title.clone(),
                                romaji_title: meta.romaji_title.clone(),
                                format: meta.format.clone(),
                                cover_url: None,
                                banner_url: None,
                                score: None,
                                total_episodes: None,
                                season_year: None,
                                genres: Vec::new(),
                                description: None,
                                media_kind: MediaKind::Anime,
                                imdb_id: None,
                                tmdb_id: None,
                            };
                            merge_metadata_into_anime(&mut entry, &meta);
                            self.library.upsert_anime(&entry);
                        }

                        for item in &mut self.search_results {
                            if item.anilist_id == meta.anilist_id {
                                merge_metadata_into_anime(item, &meta);
                            }
                        }
                        for item in &mut self.autocomplete_results {
                            if item.anilist_id == meta.anilist_id {
                                merge_metadata_into_anime(item, &meta);
                            }
                        }
                        if let Some(ref mut sel) = self.selected_anime {
                            if sel.anilist_id == meta.anilist_id {
                                merge_metadata_into_anime(sel, &meta);
                            }
                        }
                        if meta.cover_url.is_some()
                            && !self.posters.textures.contains_key(&meta.anilist_id)
                            && !self.posters.inflight.contains(&meta.anilist_id)
                        {
                            self.posters.inflight.insert(meta.anilist_id.clone());
                            new_images.push((meta.anilist_id.clone(), meta.cover_url.clone()));
                        }
                    }
                    let _ = self.library.save();

                    if !new_images.is_empty() {
                        let tx = self.tx.clone();
                        let ctx_c = ctx.clone();
                        thread::spawn(move || {
                            for (id, url) in new_images {
                                let img = load_or_fetch_poster_bytes(&id, url.as_deref())
                                    .and_then(|b| decode_poster_color_image(&b));
                                let _ = tx.send(WorkerEvent::PosterDecoded {
                                    anilist_id: id,
                                    image: img,
                                });
                                ctx_c.request_repaint();
                            }
                        });
                    }
                }
                WorkerEvent::PosterDecoded { anilist_id, image } => {
                    if let Some(cimg) = image {
                        self.posters.insert_image(ctx, &anilist_id, cimg);
                    } else {
                        self.posters.mark_failed(&anilist_id);
                    }
                }
                WorkerEvent::WatchingAlertsLoaded { alerts } => {
                    self.watching_feed_loading = false;
                    for a in &alerts {
                        self.library.upsert_anime(&a.anime);
                        self.episode_lists_cache
                            .insert(a.anilist_id.clone(), a.episodes.clone());
                    }
                    let _ = self.library.save();
                    self.watching_alerts = alerts;
                    self.reconcile_continue_watching();
                    self.request_missing_posters(ctx);
                }
                WorkerEvent::DiscoveryLoaded { kind, feed } => {
                    self.discovery_loading_kinds.remove(&kind);
                    match feed {
                        Ok(f) => {
                            let all_items: Vec<AnimeSearchResult> = f
                                .latest_releases
                                .iter()
                                .chain(f.trending.iter())
                                .chain(f.top_rated.iter())
                                .cloned()
                                .collect();
                            self.ingest_discovery_items(ctx, all_items.iter());
                            self.discovery_feeds.insert(kind, f);
                            self.discovery_errors.remove(&kind);
                        }
                        Err(err) => {
                            self.discovery_errors.insert(kind, err);
                        }
                    }
                }
                WorkerEvent::DiscoveryCategoryPageLoaded {
                    kind,
                    category,
                    page,
                    batch_done,
                    result,
                } => {
                    if batch_done && self.discovery_category_loading == Some((kind, category)) {
                        self.discovery_category_loading = None;
                    }
                    match result {
                        Ok((items, has_more)) => {
                            self.ingest_discovery_items(ctx, items.iter());
                            let feed = self.discovery_feeds.entry(kind).or_default();
                            let dest = feed.items_mut(category);
                            let mut seen_ids: HashSet<String> =
                                dest.iter().map(|i| i.anilist_id.clone()).collect();
                            for item in items {
                                if seen_ids.insert(item.anilist_id.clone()) {
                                    dest.push(item);
                                }
                            }
                            self.discovery_category_pages.insert((kind, category), page);
                            self.discovery_category_has_more
                                .insert((kind, category), has_more);
                            self.discovery_category_error = None;
                        }
                        Err(err) => {
                            if self
                                .discovery_feeds
                                .get(&kind)
                                .is_some_and(|f| !f.items(category).is_empty())
                            {
                                self.discovery_category_has_more
                                    .insert((kind, category), true);
                            }
                            self.discovery_category_error = Some(err);
                        }
                    }
                }
                WorkerEvent::FranchiseLoaded {
                    root_anilist_id,
                    graph,
                } => {
                    if self.franchise_loading_id.as_deref() == Some(root_anilist_id.as_str()) {
                        self.franchise_loading_id = None;
                    }
                    if let Some(graph) = graph {
                        let mut images_to_fetch: Vec<(String, Option<String>)> = Vec::new();
                        for fe in &graph.entries {
                            let as_res = fe.to_anime_search_result();
                            self.library.upsert_anime(&as_res);
                            if !self.posters.try_load_from_disk(ctx, &fe.anilist_id)
                                && fe.cover_url.is_some()
                                && !self.posters.inflight.contains(&fe.anilist_id)
                            {
                                self.posters.inflight.insert(fe.anilist_id.clone());
                                images_to_fetch.push((fe.anilist_id.clone(), fe.cover_url.clone()));
                            }
                            self.franchise_cache
                                .insert(fe.anilist_id.clone(), graph.clone());
                        }
                        self.franchise_cache.insert(root_anilist_id, graph);
                        let _ = self.library.save();
                        if !images_to_fetch.is_empty() {
                            let tx = self.tx.clone();
                            let ctx_c = ctx.clone();
                            thread::spawn(move || {
                                for (id, url) in images_to_fetch {
                                    let img = load_or_fetch_poster_bytes(&id, url.as_deref())
                                        .and_then(|b| decode_poster_color_image(&b));
                                    let _ = tx.send(WorkerEvent::PosterDecoded {
                                        anilist_id: id,
                                        image: img,
                                    });
                                    ctx_c.request_repaint();
                                }
                            });
                        }
                    }
                }
                WorkerEvent::HistoryEpisodesChecked {
                    anilist_id,
                    anime,
                    episodes,
                } => {
                    self.history_ep_check_inflight.remove(&anilist_id);
                    if let Some(a) = anime {
                        self.library.upsert_anime(&a);
                        let _ = self.library.save();
                    }
                    match episodes {
                        Ok(eps) => {
                            self.episode_lists_cache.insert(anilist_id, eps);
                            self.reconcile_continue_watching();
                        }
                        Err(_) => {
                            self.history_ep_checked_failed.insert(anilist_id);
                        }
                    }
                }
                WorkerEvent::RemoteProfilesFetched { result } => {
                    self.account_sync_in_flight = false;
                    match result {
                        Ok(remote_list) => {
                            self.accounts.merge_public_profiles(&remote_list);
                            let _ = self.accounts.save();
                            self.last_sync_status = Some(format!(
                                "Loaded {} user profile(s) from sync server.",
                                self.accounts.profiles.len()
                            ));
                        }
                        Err(err) => {
                            self.last_sync_status = Some(format!("Profile refresh failed: {err}"));
                        }
                    }
                }
                WorkerEvent::LoginCompleted {
                    username,
                    pin,
                    remember_me,
                    result,
                } => {
                    self.account_sync_in_flight = false;
                    let lang = self.lang();
                    match result {
                        Ok((public_profile, pin_hash, remote_bundle, meta)) => {
                            let profile_id = public_profile.id.clone();
                            self.accounts
                                .cache_verified_pin_hash(&public_profile, &pin_hash);
                            let _ = self.accounts.save();
                            self.apply_startup_social_meta(meta);

                            if profile_id == ADMIN_USER_ID {
                                migrate_legacy_keera_state_if_needed();
                            }
                            let local_bundle = collect_local_bundle(&profile_id);
                            let mut should_push_local = false;
                            if let Some(remote) = remote_bundle {
                                let merged = merge_bundles(&local_bundle, &remote);
                                let _ = apply_merged_bundle(&profile_id, &merged, remote.rev);
                                should_push_local = !bundles_semantically_equal(&merged, &remote)
                                    || remote.schema_version < PROFILE_SYNC_SCHEMA_V2;
                                self.last_sync_status =
                                    Some("Synced lists & watch progress from server.".to_string());
                            } else if local_bundle.has_any_data() {
                                should_push_local = true;
                            }

                            let account = self
                                .accounts
                                .find(&profile_id)
                                .cloned()
                                .unwrap_or(AccountProfile {
                                    id: public_profile.id.clone(),
                                    name: public_profile.name.clone(),
                                    is_admin: public_profile.is_admin,
                                    pin_hash: pin_hash.clone(),
                                    using_default_pin: public_profile.using_default_pin,
                                    avatar: public_profile.avatar.clone(),
                                    updated_at: public_profile.updated_at,
                                });
                            self.login_loading_profile = Some(account.clone());
                            if self.login_loading_started_at.is_none() {
                                self.login_loading_started_at = Some(Instant::now());
                            }
                            self.login_loading_ready_at = Some(Instant::now());
                            self.pending_login_success =
                                Some((account, pin_hash, should_push_local, remember_me));
                        }
                        Err(LoginError::InvalidCredentials) => {
                            self.login_loading_profile = None;
                            self.login_loading_started_at = None;
                            self.login_loading_ready_at = None;
                            self.pending_login_success = None;
                            self.login_error =
                                Some(t_raw(lang, "accounts.invalid_credentials").to_string());
                            self.login_password_input.clear();
                        }
                        Err(LoginError::NetworkOrServer(err)) => {
                            let norm_pin = normalize_pin_digits(&pin);
                            if let Some(account) =
                                self.accounts.find_by_username(&username).cloned()
                            {
                                let candidate_hash = hash_pin(&account.id, &norm_pin);
                                if !account.pin_hash.is_empty()
                                    && account.pin_hash.eq_ignore_ascii_case(&candidate_hash)
                                {
                                    self.login_loading_profile = Some(account.clone());
                                    if self.login_loading_started_at.is_none() {
                                        self.login_loading_started_at = Some(Instant::now());
                                    }
                                    self.login_loading_ready_at = Some(Instant::now());
                                    self.pending_login_success = Some((
                                        account,
                                        candidate_hash,
                                        false,
                                        remember_me,
                                    ));
                                    self.set_status(
                                        format!(
                                            "Logged in offline (sync server unreachable: {err})"
                                        ),
                                        true,
                                    );
                                    continue;
                                }
                            }
                            self.login_loading_profile = None;
                            self.login_loading_started_at = None;
                            self.login_loading_ready_at = None;
                            self.pending_login_success = None;
                            self.login_error = Some(err);
                        }
                    }
                }
                WorkerEvent::ProfileSynced { profile_id, result } => {
                    self.sync_in_flight = false;
                    self.last_cloud_sync_at = Some(Instant::now());
                    let is_active = self
                        .logged_in_user
                        .as_ref()
                        .is_some_and(|u| u.id == profile_id);
                    match result {
                        Ok(outcome) => {
                            if is_active {
                                self.pending_offline_sync = false;
                                if let Some(ref prof) = outcome.profile {
                                    if let Some(ref mut cur) = self.logged_in_user {
                                        cur.is_admin = prof.is_admin || cur.id == ADMIN_USER_ID;
                                        cur.name = prof.name.clone();
                                        cur.avatar = prof.avatar.clone();
                                    }
                                    if let Some(pin_hash) = self.logged_in_pin_hash.clone() {
                                        self.accounts.cache_verified_pin_hash(prof, &pin_hash);
                                        let _ = self.accounts.save();
                                    }
                                }
                                if let Some(meta) = outcome.meta.clone() {
                                    self.apply_startup_social_meta(meta);
                                }
                            }
                            if !outcome.throttled {
                                if let Some(mark) = self.pending_playback_sync_mark.take() {
                                    if is_active {
                                        self.last_synced_playback = Some(mark);
                                    }
                                }
                            } else {
                                self.pending_playback_sync_mark = None;
                            }
                            if is_active && outcome.pulled_changes {
                                self.library = LibraryState::load();
                                self.bookmarks = load_bookmarks(&profile_id);
                                self.watched_episodes = load_watched_episodes(&profile_id);
                                self.bookmark_thumb_textures.clear();
                                self.refresh_history();
                                self.check_missing_history_episodes(ctx.clone());
                                self.request_missing_posters(&ctx);
                                ctx.request_repaint();
                            } else if is_active && outcome.pushed {
                                self.watched_episodes = load_watched_episodes(&profile_id);
                                self.episode_resumes = load_all_resumes_by_anime();
                                ctx.request_repaint();
                            }
                            self.last_sync_status = Some(if outcome.throttled {
                                "Cloud sync deferred (throttled).".to_string()
                            } else if outcome.pulled_changes && outcome.pushed {
                                "Merged local & cloud progress.".to_string()
                            } else if outcome.pulled_changes {
                                "Updated from cloud progress.".to_string()
                            } else if outcome.pushed {
                                "Synced lists, collections & watch history to cloud.".to_string()
                            } else {
                                "Cloud sync up to date.".to_string()
                            });
                            if is_active && self.sync_pending_again {
                                let next_force = self.sync_pending_force;
                                let next_mark = self.pending_playback_sync_mark.take();
                                self.sync_pending_again = false;
                                self.sync_pending_force = false;
                                self.sync_active_profile_with_force(ctx.clone(), next_force, next_mark);
                            }
                        }
                        Err(err) => {
                            let is_auth_rejected = err.contains("Unauthorized")
                                || err.contains("User not found")
                                || err.contains("Invalid username or password");
                            if is_active && is_auth_rejected {
                                let lang = self.lang();
                                self.switch_user_logout_inner(ctx.clone(), true);
                                self.login_error =
                                    Some(t_raw(lang, "accounts.session_expired").to_string());
                                continue;
                            }
                            if is_active && self.sync_config.normalized_url().is_some() {
                                self.pending_offline_sync = true;
                            }
                            self.sync_pending_again = false;
                            self.sync_pending_force = false;
                            self.pending_playback_sync_mark = None;
                            self.last_sync_status = Some(format!("Cloud sync queued (offline): {err}"));
                        }
                    }
                }
                WorkerEvent::AdminAccountsPushed {
                    new_admin_pin_hash,
                    result,
                } => {
                    self.account_sync_in_flight = false;
                    match result {
                        Ok(remote_profiles) => {
                            if let Some(new_hash) = new_admin_pin_hash {
                                self.logged_in_pin_hash = Some(new_hash);
                            }
                            if !remote_profiles.is_empty() {
                                self.accounts.merge_public_profiles(&remote_profiles);
                                let _ = self.accounts.save();
                            }
                            self.persist_active_session_if_remembered();
                            self.last_sync_status =
                                Some("Updated user accounts on sync server.".to_string());
                        }
                        Err(err) => {
                            self.set_status(format!("Saved locally, but server sync failed: {err}"), true);
                            self.last_sync_status = Some(format!("Admin sync error: {err}"));
                        }
                    }
                }
                WorkerEvent::SyncUrlTested { url, result } => {
                    self.account_sync_in_flight = false;
                    match result {
                        Ok(()) => {
                            self.sync_config.server_url = url.clone();
                            self.sync_url_input = url.clone();
                            if let Err(e) = self.sync_config.save() {
                                self.last_sync_status = Some(format!("Failed saving sync URL: {e}"));
                                self.set_status(format!("Failed saving sync URL: {e}"), true);
                                continue;
                            }
                            self.last_sync_status = Some(format!("Connected to {url}"));
                            self.set_status(format!("Connected to sync server {url}"), false);
                            self.refresh_remote_profiles_async(ctx.clone());
                            self.sync_active_profile_now(ctx.clone());
                        }
                        Err(err) => {
                            self.last_sync_status = Some(format!("Connection failed: {err}"));
                            self.set_status(format!("Sync server error: {err}"), true);
                        }
                    }
                }
                WorkerEvent::UserAvatarPushed { profile_id, result } => {
                    self.account_sync_in_flight = false;
                    match result {
                        Ok(updated) => {
                            if let Some(pin_hash) = self.logged_in_pin_hash.clone() {
                                self.accounts.cache_verified_pin_hash(&updated, &pin_hash);
                                let _ = self.accounts.save();
                            }
                            if let Some(ref mut cur) = self.logged_in_user {
                                if cur.id == profile_id {
                                    cur.avatar = updated.avatar;
                                    cur.updated_at = updated.updated_at;
                                }
                            }
                            self.persist_active_session_if_remembered();
                            self.last_sync_status =
                                Some("Synced profile photo to cloud.".to_string());
                        }
                        Err(err) => {
                            self.set_status(
                                format!("Saved photo locally, but server sync failed: {err}"),
                                true,
                            );
                        }
                    }
                }
                WorkerEvent::UserPinPushed {
                    profile_id,
                    new_pin_hash,
                    result,
                } => {
                    self.account_sync_in_flight = false;
                    let lang = self.lang();
                    match result {
                        Ok(updated) => {
                            self.accounts
                                .cache_verified_pin_hash(&updated, &new_pin_hash);
                            let _ = self.accounts.save();
                            if let Some(ref mut cur) = self.logged_in_user {
                                if cur.id == profile_id {
                                    cur.pin_hash = new_pin_hash.clone();
                                    cur.using_default_pin = false;
                                    cur.updated_at = updated.updated_at;
                                    self.logged_in_pin_hash = Some(new_pin_hash);
                                }
                            }
                            self.persist_active_session_if_remembered();
                            self.profile_current_pin_input.clear();
                            self.profile_new_pin_input.clear();
                            self.profile_confirm_pin_input.clear();
                            self.profile_pin_error = None;
                            self.last_sync_status =
                                Some("Synced updated password to cloud.".to_string());
                            self.set_status(t_raw(lang, "accounts.pin_updated").to_string(), false);
                        }
                        Err(err) => {
                            self.profile_pin_error = Some(err.clone());
                            self.set_status(format!("Failed updating password: {err}"), true);
                        }
                    }
                }
                WorkerEvent::UpdateCheckFinished { manual, result } => {
                    self.update_checking = false;
                    let lang = self.lang();
                    match result {
                        Ok(Some(info)) => {
                            self.available_update = Some(info);
                            self.update_dismissed = false;
                            self.update_error = None;
                        }
                        Ok(None) => {
                            if manual {
                                self.set_status(
                                    format!(
                                        "{} (v{})",
                                        t_raw(lang, "update.up_to_date"),
                                        crate::models::VERSION_NUMBER
                                    ),
                                    false,
                                );
                            }
                        }
                        Err(err) => {
                            if manual {
                                self.set_status(format!("Update check failed: {err}"), true);
                            }
                        }
                    }
                }
                WorkerEvent::UpdateInstallFinished { result } => {
                    match result {
                        Ok(()) => {
                            std::process::exit(0);
                        }
                        Err(err) => {
                            self.update_installing = false;
                            self.update_progress = None;
                            self.update_error = Some(err.clone());
                            self.set_status(format!("Update failed: {err}"), true);
                        }
                    }
                }
                WorkerEvent::SocialInboxLoaded { silent, result } => {
                    self.social_loading = false;
                    match result {
                        Ok(payload) => {
                            let now_sec = unix_now();
                            let active_room_id = self
                                .watch_party_room
                                .as_ref()
                                .map(|r| r.room_id.as_str());
                            if let Some(ref user) = self.logged_in_user {
                                let prev_state = notifications::load_notified_social(&user.id);
                                let (next_state, events) = notifications::evaluate_social_inbox(
                                    &prev_state,
                                    &payload,
                                    active_room_id,
                                    now_sec,
                                );
                                notifications::save_notified_social(&user.id, &next_state);
                                if self.settings.notify_social && !events.is_empty() {
                                    let lang = self.lang();
                                    for ev in events {
                                        let (title, body) =
                                            notifications::format_social_notification(lang, &ev);
                                        notifications::send_desktop_os_notification(title, body);
                                        match ev {
                                            SocialNotificationEvent::WatchInvite(_) => {
                                                // Watch Party invites are surfaced by watch_party_invite_banner.
                                            }
                                            other => {
                                                let already_queued = self
                                                    .social_notification_banner
                                                    .as_ref()
                                                    .is_some_and(|b| b == &other)
                                                    || self
                                                        .social_notification_queue
                                                        .contains(&other);
                                                if !already_queued {
                                                    if self.social_notification_banner.is_none() {
                                                        self.social_notification_banner =
                                                            Some(other);
                                                    } else {
                                                        self.social_notification_queue
                                                            .push_back(other);
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            let active_invites: Vec<WatchInviteItem> = payload
                                .watch_invites
                                .into_iter()
                                .filter(|w| w.expires_at == 0 || w.expires_at > now_sec)
                                .collect();
                            for inv in &active_invites {
                                if self.seen_watch_invite_ids.insert(inv.id)
                                    && active_room_id != Some(inv.room_id.as_str())
                                {
                                    self.watch_party_banner_invite = Some(inv.clone());
                                }
                            }
                            if let Some(ref cur_b) = self.watch_party_banner_invite {
                                if !active_invites.iter().any(|w| w.id == cur_b.id) {
                                    self.watch_party_banner_invite = None;
                                }
                            }
                            self.friends = payload.friends;
                            self.incoming_friend_requests = payload.incoming_requests;
                            self.outgoing_friend_requests = payload.outgoing_requests;
                            self.recommendations = payload.recommendations;
                            self.watch_invites = active_invites;
                            self.unread_recommendations_count =
                                payload.unread_recommendations_count;
                            self.pending_friend_requests_count =
                                payload.pending_friend_requests_count;
                            self.pending_watch_invites_count = self.watch_invites.len();
                            self.request_missing_posters(ctx);
                        }
                        Err(err) => {
                            if !silent {
                                self.set_status(format!("Failed loading inbox: {err}"), true);
                            }
                        }
                    }
                }
                WorkerEvent::FriendRequestSent { target: _, result } => {
                    self.social_action_busy = false;
                    let lang = self.lang();
                    match result {
                        Ok(status) => {
                            self.add_friend_input.clear();
                            let msg = if status == "accepted" {
                                t_raw(lang, "friends.accept")
                            } else {
                                t_raw(lang, "friends.request_sent")
                            };
                            self.set_status(msg.to_string(), false);
                            self.refresh_social_inbox_async(ctx.clone());
                        }
                        Err(err) => {
                            self.set_status(err, true);
                        }
                    }
                }
                WorkerEvent::FriendRequestResponded { accept: _, result } => {
                    self.social_action_busy = false;
                    match result {
                        Ok(()) => {
                            self.refresh_social_inbox_async(ctx.clone());
                        }
                        Err(err) => {
                            self.set_status(err, true);
                        }
                    }
                }
                WorkerEvent::FriendRemoved { friend_id, result } => {
                    self.social_action_busy = false;
                    match result {
                        Ok(()) => {
                            self.friends.retain(|f| f.id != friend_id);
                            if self
                                .viewing_friend
                                .as_ref()
                                .is_some_and(|f| f.id == friend_id)
                            {
                                self.close_friend_library_action();
                            }
                            self.set_status(t_raw(self.lang(), "friends.removed").to_string(), false);
                        }
                        Err(err) => {
                            self.set_status(err, true);
                        }
                    }
                }
                WorkerEvent::FriendLibraryLoaded { friend_id, result } => {
                    if self
                        .viewing_friend
                        .as_ref()
                        .is_none_or(|f| !f.id.eq_ignore_ascii_case(&friend_id))
                    {
                        continue;
                    }
                    self.friend_library_loading = false;
                    match result {
                        Ok(payload) => {
                            self.viewing_friend = Some(payload.friend);
                            let keep_list = payload
                                .library
                                .status_lists
                                .iter()
                                .any(|l| l.id == self.friend_selected_list_id);
                            if !keep_list {
                                self.friend_selected_list_id = payload
                                    .library
                                    .status_lists
                                    .iter()
                                    .find(|l| !l.items.is_empty())
                                    .or_else(|| payload.library.status_lists.first())
                                    .map(|l| l.id.clone())
                                    .unwrap_or_default();
                            }
                            let keep_col = payload
                                .library
                                .collections
                                .iter()
                                .any(|c| c.id == self.friend_selected_collection_id);
                            if !keep_col {
                                self.friend_selected_collection_id = payload
                                    .library
                                    .collections
                                    .iter()
                                    .find(|c| !c.items.is_empty())
                                    .or_else(|| payload.library.collections.first())
                                    .map(|c| c.id.clone())
                                    .unwrap_or_default();
                            }
                            self.viewing_friend_library = Some(payload.library);
                            self.viewing_friend_history = payload.history;
                            self.viewing_friend_locked = payload.locked;
                            self.friend_library_error = None;
                            self.request_missing_posters(ctx);
                        }
                        Err(err) => {
                            self.friend_library_error = Some(err);
                        }
                    }
                }
                WorkerEvent::RecommendationsSent { result } => {
                    self.share_sending = false;
                    let lang = self.lang();
                    match result {
                        Ok((_sent, _dups)) => {
                            self.share_modal_anime = None;
                            self.share_selected_friend_ids.clear();
                            self.share_note_input.clear();
                            self.set_status(t_raw(lang, "share.sent_success").to_string(), false);
                        }
                        Err(err) => {
                            self.set_status(err, true);
                        }
                    }
                }
                WorkerEvent::RecommendationsMarkedRead {
                    ids: _,
                    mark_all: _,
                    result,
                } => {
                    if let Ok(unread) = result {
                        self.unread_recommendations_count = unread;
                    }
                }
                WorkerEvent::RecommendationDeleted { rec_id: _, result } => {
                    if let Ok(unread) = result {
                        self.unread_recommendations_count = unread;
                    }
                }
                WorkerEvent::BroadcastPublished { result } => {
                    self.admin_broadcast_busy = false;
                    let lang = self.lang();
                    match result {
                        Ok(b) => {
                            self.active_broadcast = Some(b);
                            self.admin_broadcast_title.clear();
                            self.admin_broadcast_body.clear();
                            self.admin_broadcast_action_label.clear();
                            self.admin_broadcast_action_url.clear();
                            self.set_status(t_raw(lang, "admin.broadcast_published").to_string(), false);
                        }
                        Err(err) => {
                            self.set_status(err, true);
                        }
                    }
                }
                WorkerEvent::BroadcastCleared { result } => {
                    self.admin_broadcast_busy = false;
                    let lang = self.lang();
                    match result {
                        Ok(()) => {
                            self.active_broadcast = None;
                            self.set_status(t_raw(lang, "admin.broadcast_cleared").to_string(), false);
                        }
                        Err(err) => {
                            self.set_status(err, true);
                        }
                    }
                }
                WorkerEvent::WatchPartyRoomCreated {
                    result,
                    launch_target,
                    invites_sent,
                } => {
                    self.watch_party_busy = false;
                    match result {
                        Ok((my_uid, snap)) => {
                            let code = snap.room_id.clone();
                            let media = snap.media.clone();
                            self.watch_party_my_uid = my_uid.clone();
                            self.watch_party_room = Some(snap.clone());
                            self.watch_party_banner_invite = None;
                            self.watch_party_engine.attach_room(my_uid, snap);
                            self.watch_party_engine
                                .show_mpv_toast(format!("تم إنشاء الغرفة: {code}"));

                            match invites_sent {
                                Some(Ok(sent_count)) => {
                                    let msg = if self.lang().is_rtl() {
                                        format!("الغرفة {code} جاهزة · تم إرسال {sent_count} دعوة")
                                    } else {
                                        format!(
                                            "Watch Party ready · Room {code} ({sent_count} invite(s) sent)"
                                        )
                                    };
                                    self.set_status(msg, false);
                                }
                                Some(Err(err)) => {
                                    self.set_status(
                                        format!("Room {code} ready, invite error: {err}"),
                                        true,
                                    );
                                }
                                None => {
                                    self.set_status(format!("Watch Party ready · Room {code}"), false);
                                }
                            }

                            if let Some(target) = launch_target {
                                self.launch_watch_party_media_async(
                                    media,
                                    Some(target),
                                    (true, 0.0),
                                    true,
                                    ctx.clone(),
                                );
                            } else {
                                self.busy_message = None;
                            }
                        }
                        Err(err) => {
                            self.busy_message = None;
                            self.watch_party_modal_open = false;
                            self.set_status(format!("Watch Party error: {err}"), true);
                        }
                    }
                }
                WorkerEvent::WatchPartyRoomJoined { result } => {
                    self.watch_party_busy = false;
                    self.busy_message = None;
                    match result {
                        Ok((my_uid, snap)) => {
                            let target_sec = snap.state.live_target_position_sec(now_server_ms());
                            let start_playing = snap.state.is_playing;
                            let media = snap.media.clone();
                            let code = snap.room_id.clone();
                            self.watch_party_my_uid = my_uid.clone();
                            self.watch_party_room = Some(snap.clone());
                            self.watch_party_join_code_input.clear();
                            self.watch_party_banner_invite = None;
                            self.watch_party_engine.attach_room(my_uid, snap);
                            self.launch_watch_party_media_async(
                                media,
                                None,
                                (start_playing, target_sec),
                                false,
                                ctx.clone(),
                            );
                            self.set_status(format!("Joined Watch Party · Room {code}"), false);
                        }
                        Err(err) => {
                            self.set_status(format!("Could not join Watch Party: {err}"), true);
                        }
                    }
                }
                WorkerEvent::WatchPartyInvitesSent { result } => {
                    self.watch_party_sending_invites = false;
                    match result {
                        Ok(sent_count) => {
                            self.watch_party_selected_friend_ids.clear();
                            let msg = if self.lang().is_rtl() {
                                format!("تم إرسال دعوة المشاهدة المشتركة إلى {sent_count} صديق")
                            } else {
                                format!("Watch Party invite sent to {sent_count} friend(s).")
                            };
                            self.watch_party_engine.show_mpv_toast(msg.clone());
                            self.set_status(msg, false);
                        }
                        Err(err) => {
                            self.set_status(format!("Failed sending Watch Party invite: {err}"), true);
                        }
                    }
                }
                WorkerEvent::WatchPartyInviteDismissed { result } => {
                    if let Ok(remaining) = result {
                        self.pending_watch_invites_count = remaining;
                    }
                }
                WorkerEvent::WatchPartyPlaybackPrepared {
                    result,
                    sync_resolved_source,
                } => {
                    self.busy_message = None;
                    match result {
                        Ok(session) => {
                            let clear_al = extract_anilist_id(&session.anime.anilist_id).to_string();
                            if !clear_al.is_empty() {
                                self.recently_deleted_cw.remove(&clear_al);
                            }
                            self.library.upsert_anime(&session.anime);
                            let _ = self.library.save();
                            self.episode_lists_cache
                                .insert(session.anime.anilist_id.clone(), session.episodes.clone());
                            self.watch_party_engine
                                .set_active_player_anilist_id(&session.anime.anilist_id);
                            self.active_session = Some(session.clone());
                            self.tab = NavTab::NowPlaying;
                            if sync_resolved_source {
                                let resolved_media =
                                    WatchPartyMedia::from_playback_session(&session);
                                if let Some(ref mut room) = self.watch_party_room {
                                    room.media = resolved_media.clone();
                                    let room_code = room.room_id.clone();
                                    self.watch_party_engine
                                        .show_mpv_toast(format!("تم إنشاء الغرفة: {room_code}"));
                                }
                                self.watch_party_engine
                                    .notify_local_media_switched(resolved_media);
                            }
                            self.refresh_history();
                            self.request_missing_posters(ctx);
                        }
                        Err(err) => {
                            if sync_resolved_source {
                                self.leave_watch_party_action();
                            }
                            self.set_status(format!("Watch Party stream error: {err}"), true);
                        }
                    }
                }
                WorkerEvent::WatchPartyControlToggled { allow, result } => match result {
                    Ok(()) => {
                        let msg = if allow {
                            "تم تفعيل السماح للأصدقاء بالتحكم"
                        } else {
                            "التحكم محصور بالمضيف فقط"
                        };
                        self.watch_party_engine.show_mpv_toast(msg);
                    }
                    Err(err) => {
                        if let Some(ref mut room) = self.watch_party_room {
                            room.allow_guests_control = !allow;
                        }
                        self.set_status(format!("Failed updating control permission: {err}"), true);
                    }
                },
                WorkerEvent::WatchPartyPingSent { result } => match result {
                    Ok(()) => {
                        self.set_status(t_raw(self.lang(), "wp.wait_sent").to_string(), false);
                    }
                    Err(err) => {
                        self.set_status(format!("Failed sending alert: {err}"), true);
                    }
                },
                WorkerEvent::UpcomingCountdownsLoaded(map) => {
                    if let Some(ref sel) = self.selected_anime {
                        let clean = extract_anilist_id(&sel.anilist_id).trim().to_string();
                        if let Some(info) = map.get(&clean) {
                            self.details_next_episode = Some(info.clone());
                        }
                    }
                    self.next_episode_map = map;
                    self.request_missing_posters(ctx);
                }
                WorkerEvent::DetailsNextEpisodeLoaded { anilist_id, info } => {
                    if let Some(ref sel) = self.selected_anime {
                        if extract_anilist_id(&sel.anilist_id).trim() == anilist_id {
                            self.details_next_episode = info;
                        }
                    }
                }
            }
        }

        // Drain real-time Watch Party SSE & mpv IPC events
        let mut wp_events = Vec::new();
        while let Ok(ev) = self.watch_party_rx.try_recv() {
            wp_events.push(ev);
        }
        for ev in wp_events {
            match ev {
                WatchPartyEvent::RoomUpdated(snap) => {
                    self.watch_party_room = Some(snap);
                }
                WatchPartyEvent::RoomClosed => {
                    self.watch_party_room = None;
                    self.watch_party_modal_open = false;
                    self.watch_party_engine
                        .show_mpv_toast("أنهى المضيف جلسة المشاهدة المشتركة");
                    self.set_status(t_raw(self.lang(), "wp.ended").to_string(), false);
                }
                WatchPartyEvent::RemoteMediaChanged(media) => {
                    let same_local = self.active_session.as_ref().is_some_and(|s| {
                        let local_m = WatchPartyMedia::from_playback_session(s);
                        local_m.media_id == media.media_id
                            && local_m.episode_label == media.episode_label
                            && (media.source_id.is_empty() || local_m.source_id == media.source_id)
                    });
                    if !same_local {
                        let sync_state = self
                            .watch_party_room
                            .as_ref()
                            .map(|r| {
                                (
                                    r.state.is_playing,
                                    r.state.live_target_position_sec(now_server_ms()),
                                )
                            })
                            .unwrap_or((true, 0.0));
                        self.launch_watch_party_media_async(
                            media,
                            None,
                            sync_state,
                            false,
                            ctx.clone(),
                        );
                    }
                }
                WatchPartyEvent::GuestWaitPing {
                    sender_name,
                    message,
                } => {
                    self.set_status(format!("✋ {sender_name}: {message}"), false);
                }
                WatchPartyEvent::MpvStartPartyRequested => {
                    ctx.send_viewport_cmd(egui::ViewportCommand::Focus);
                    if self.watch_party_room.is_some() {
                        self.open_active_watch_party_modal(ctx.clone());
                    } else if let Some(sess) = self.active_session.clone() {
                        self.open_watch_party_launch_modal(
                            sess.anime,
                            sess.episode,
                            sess.episodes,
                            ctx.clone(),
                        );
                    }
                }
                WatchPartyEvent::MpvOpenInviteModalRequested => {
                    ctx.send_viewport_cmd(egui::ViewportCommand::Focus);
                    self.watch_party_launch_target = None;
                    self.watch_party_modal_open = true;
                    self.refresh_social_inbox_async(ctx.clone());
                }
                WatchPartyEvent::MpvCopyRoomCodeRequested(code) => {
                    ctx.copy_text(code);
                    self.set_status(t_raw(self.lang(), "wp.code_copied").to_string(), false);
                }
                WatchPartyEvent::MpvLeavePartyRequested => {
                    self.leave_watch_party_action();
                }
                WatchPartyEvent::MpvToggleGuestsControlRequested => {
                    self.toggle_watch_party_guests_control_action(ctx.clone());
                }
                WatchPartyEvent::MpvGuestPingRequested => {
                    self.send_watch_party_wait_ping_action(ctx.clone());
                }
                WatchPartyEvent::MpvEpisodeSwitched(new_ep) => {
                    self.apply_in_player_episode_switch(new_ep);
                }
                WatchPartyEvent::SyncError(err) => {
                    self.set_status(format!("Watch Party sync: {err}"), true);
                }
            }
        }
    }

    fn render_autocomplete_dropdown(&mut self, ctx: &egui::Context) {
        if !self.autocomplete_open || self.autocomplete_results.is_empty() {
            return;
        }
        let Some(anchor) = self.search_box_rect else {
            return;
        };

        if ctx.input(|i| i.key_pressed(egui::Key::Escape)) {
            self.autocomplete_open = false;
            self.autocomplete_selected_idx = None;
            return;
        }

        let lang = self.lang();
        let rtl = self.is_rtl();
        let items = self.autocomplete_results.clone();
        let item_count = items.len();
        let selected_idx = self.autocomplete_selected_idx;
        let query_trimmed = self.search_query.trim().to_string();

        let screen_rect = ctx.input(|i| i.content_rect());
        let max_avail_w = (screen_rect.right() - anchor.left() - 12.0).max(240.0);
        let drop_w = anchor.width().max(340.0).min(max_avail_w);
        let drop_x = anchor.left().min((screen_rect.right() - drop_w - 8.0).max(8.0));
        let drop_pos = Pos2::new(drop_x, anchor.bottom() + 6.0);

        let mut clicked_item: Option<AnimeSearchResult> = None;
        let mut trigger_see_all = false;

        let area_resp = egui::Area::new(egui::Id::new("search_autocomplete_dropdown"))
            .order(egui::Order::Foreground)
            .fixed_pos(drop_pos)
            .show(ctx, |ui| {
                let frame_resp = theme::modal_frame()
                    .inner_margin(Margin::same(6))
                    .show(ui, |ui| {
                        ui.set_width(drop_w);
                        ui.horizontal(|ui| {
                            ui.add_space(4.0);
                            ui.label(
                                RichText::new(t(lang, "top.search_suggestions").to_uppercase())
                                    .size(10.5)
                                    .strong()
                                    .color(theme::TEXT_MUTED),
                            );
                            ui.with_layout(
                                egui::Layout::right_to_left(egui::Align::Center),
                                |ui| {
                                    theme::pill_badge(
                                        ui,
                                        &item_count.to_string(),
                                        theme::TEXT_SECONDARY,
                                        theme::BG_ELEVATED,
                                    );
                                },
                            );
                        });
                        ui.add_space(4.0);

                        for (idx, item) in items.into_iter().enumerate() {
                            let is_selected = selected_idx == Some(idx);
                            let hover_id = ui.make_persistent_id(("ac_row_hover", idx, &item.anilist_id));
                            let was_hovered = ui
                                .ctx()
                                .data(|d| d.get_temp::<bool>(hover_id))
                                .unwrap_or(false);

                            let row_fill = if is_selected {
                                theme::accent_soft_tint()
                            } else if was_hovered {
                                theme::glass_elevated_fill()
                            } else {
                                Color32::TRANSPARENT
                            };
                            let row_stroke = if is_selected {
                                Stroke::new(1.0, theme::accent())
                            } else if was_hovered {
                                Stroke::new(1.0, theme::glass_border_subtle())
                            } else {
                                Stroke::NONE
                            };

                            let row_frame_resp = egui::Frame::NONE
                                .fill(row_fill)
                                .stroke(row_stroke)
                                .corner_radius(CornerRadius::same(theme::RADIUS_SM))
                                .inner_margin(Margin::symmetric(8, 6))
                                .show(ui, |ui| {
                                    ui.set_width((drop_w - 16.0).max(180.0));
                                    ui.horizontal(|ui| {
                                        let _ = draw_poster_2_3(
                                            ui,
                                            &self.posters.textures,
                                            &item.anilist_id,
                                            &item.title,
                                            32.0,
                                            None,
                                            Sense::hover(),
                                        );
                                        ui.add_space(8.0);
                                        ui.vertical(|ui| {
                                            ui.add(
                                                egui::Label::new(
                                                    RichText::new(shape_for_egui(&item.title))
                                                        .size(13.0)
                                                        .strong()
                                                        .color(theme::TEXT_PRIMARY),
                                                )
                                                .truncate(),
                                            );
                                            let kind_lbl = match item.inferred_media_kind() {
                                                MediaKind::Anime => t_raw(lang, "media.anime"),
                                                MediaKind::Movie => t_raw(lang, "media.movies"),
                                                MediaKind::Series => t_raw(lang, "media.series"),
                                            };
                                            let mut sub = vec![kind_lbl.to_string()];
                                            if let Some(ref fmt) = item.format {
                                                if fmt.to_lowercase() != kind_lbl.to_lowercase() {
                                                    sub.push(fmt.clone());
                                                }
                                            }
                                            if let Some(yr) = item.season_year {
                                                sub.push(yr.to_string());
                                            }
                                            if let Some(sc) = item.score {
                                                sub.push(format!("{} {sc}%", icons::STAR));
                                            }
                                            ui.label(
                                                RichText::new(ui_text(lang, &sub.join(" · ")))
                                                    .size(11.0)
                                                    .color(theme::TEXT_SECONDARY),
                                            );
                                        });
                                    });
                                });

                            let row_resp = row_frame_resp.response.interact(Sense::click());
                            ui.ctx().data_mut(|d| d.insert_temp(hover_id, row_resp.hovered()));
                            if row_resp.hovered() {
                                ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
                            }
                            if row_resp.clicked() {
                                clicked_item = Some(item);
                            }
                            ui.add_space(2.0);
                        }

                        if !query_trimmed.is_empty() {
                            ui.add_space(2.0);
                            ui.separator();
                            ui.add_space(2.0);

                            let footer_hover_id = ui.make_persistent_id("ac_see_all_hover");
                            let footer_hovered = ui
                                .ctx()
                                .data(|d| d.get_temp::<bool>(footer_hover_id))
                                .unwrap_or(false);
                            let footer_fill = if footer_hovered {
                                theme::accent_soft_tint()
                            } else {
                                Color32::TRANSPARENT
                            };
                            let footer_stroke = if footer_hovered {
                                Stroke::new(1.0, theme::accent())
                            } else {
                                Stroke::NONE
                            };
                            let see_all_lbl = if rtl {
                                ui_text(
                                    lang,
                                    &format!(
                                        "{} \"{}\" {}",
                                        t_raw(lang, "top.search_see_all"),
                                        ltr_iso(&query_trimmed),
                                        icons::MAGNIFYING_GLASS
                                    ),
                                )
                            } else {
                                format!(
                                    "{}  {} \"{}\"",
                                    icons::MAGNIFYING_GLASS,
                                    t_raw(lang, "top.search_see_all"),
                                    query_trimmed
                                )
                            };
                            let footer_resp = egui::Frame::NONE
                                .fill(footer_fill)
                                .stroke(footer_stroke)
                                .corner_radius(CornerRadius::same(theme::RADIUS_SM))
                                .inner_margin(Margin::symmetric(8, 6))
                                .show(ui, |ui| {
                                    ui.set_width((drop_w - 16.0).max(180.0));
                                    ui.label(
                                        RichText::new(see_all_lbl)
                                            .size(12.0)
                                            .strong()
                                            .color(theme::accent_hover()),
                                    );
                                })
                                .response
                                .interact(Sense::click());
                            ui.ctx().data_mut(|d| d.insert_temp(footer_hover_id, footer_resp.hovered()));
                            if footer_resp.hovered() {
                                ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
                            }
                            if footer_resp.clicked() {
                                trigger_see_all = true;
                            }
                        }
                    });
                crate::liquid_glass::paint_liquid_glass_panel(
                    ui.painter(),
                    ctx,
                    frame_resp.response.rect,
                    theme::RADIUS_LG as f32,
                    crate::liquid_glass::LiquidGlassTier::OpticalFloating,
                    false,
                );
            });

        if let Some(item) = clicked_item {
            self.open_anime_details(item, None, ctx.clone());
            return;
        }
        if trigger_see_all {
            self.trigger_search(ctx.clone());
            return;
        }

        if ctx.input(|i| i.pointer.any_click()) {
            if let Some(pos) = ctx.input(|i| i.pointer.interact_pos()) {
                if !area_resp.response.rect.contains(pos) && !anchor.contains(pos) {
                    self.autocomplete_open = false;
                    self.autocomplete_selected_idx = None;
                }
            }
        }
    }
}

impl EmaApp {
    fn open_external_url(url: &str) {
        let trimmed = url.trim();
        if !(trimmed.starts_with("https://") || trimmed.starts_with("http://")) {
            return;
        }
        #[cfg(target_os = "linux")]
        {
            let _ = std::process::Command::new("xdg-open").arg(trimmed).spawn();
        }
        #[cfg(target_os = "windows")]
        {
            let _ = std::process::Command::new("cmd")
                .args(["/C", "start", "", trimmed])
                .spawn();
        }
        #[cfg(target_os = "macos")]
        {
            let _ = std::process::Command::new("open").arg(trimmed).spawn();
        }
    }

    fn render_prominent_startup_modals(&mut self, ctx: &egui::Context) {
        if self.startup_intro_started_at.is_some() {
            return;
        }
        let lang = self.lang();
        let glass_on = theme::is_liquid_glass();
        let screen_rect = ctx.input(|i| i.content_rect());
        let modal_w = 480.0_f32.min((screen_rect.width() - 32.0).max(280.0));

        // Priority 1: Prominent Auto-Update Modal (in-memory session dismissal on Later)
        if let Some(info) = self.available_update.clone() {
            if !self.update_dismissed || self.update_installing {
                if self.update_installing {
                    ctx.request_repaint_after(Duration::from_millis(120));
                }
                let mut do_update = false;
                let mut do_dismiss = false;

                if !info.is_mandatory && !self.update_installing && ctx.input(|i| i.key_pressed(egui::Key::Escape)) {
                    do_dismiss = true;
                }

                egui::Area::new(egui::Id::new("prominent_update_scrim"))
                    .order(egui::Order::Foreground)
                    .fixed_pos(screen_rect.min)
                    .show(ctx, |ui| {
                        let (rect, resp) = ui.allocate_exact_size(screen_rect.size(), Sense::click());
                        ui.painter().rect_filled(
                            rect,
                            CornerRadius::ZERO,
                            Color32::from_rgba_unmultiplied(6, 8, 14, if glass_on { 175 } else { 155 }),
                        );
                        if !info.is_mandatory && !self.update_installing && resp.clicked() {
                            do_dismiss = true;
                        }
                    });

                egui::Area::new(egui::Id::new("prominent_update_modal"))
                    .order(egui::Order::Tooltip)
                    .anchor(egui::Align2::CENTER_CENTER, Vec2::ZERO)
                    .show(ctx, |ui| {
                        let frame_resp = theme::modal_frame()
                            .fill(if glass_on {
                                let ac = theme::accent();
                                Color32::from_rgba_unmultiplied(
                                    ((15.0 * 0.88) + (ac.r() as f32 * 0.12)).round() as u8,
                                    ((19.0 * 0.88) + (ac.g() as f32 * 0.12)).round() as u8,
                                    ((31.0 * 0.88) + (ac.b() as f32 * 0.12)).round() as u8,
                                    238,
                                )
                            } else {
                                theme::BG_ELEVATED
                            })
                            .stroke(Stroke::new(
                                1.25,
                                if glass_on {
                                    theme::accent_hover()
                                } else {
                                    theme::BORDER_STRONG
                                },
                            ))
                            .inner_margin(Margin::same(20))
                            .show(ui, |ui| {
                                ui.set_width(modal_w);

                                ui.horizontal(|ui| {
                                    ui.label(
                                        RichText::new(icons::DOWNLOAD_SIMPLE)
                                            .size(22.0)
                                            .color(theme::accent_hover()),
                                    );
                                    ui.add_space(6.0);
                                    ui.vertical(|ui| {
                                        ui.label(
                                            RichText::new(t(lang, "update.available"))
                                                .size(18.0)
                                                .strong()
                                                .color(theme::TEXT_PRIMARY),
                                        );
                                        ui.horizontal(|ui| {
                                            theme::pill_badge(
                                                ui,
                                                &format!("v{} -> v{}", crate::models::VERSION_NUMBER, info.version),
                                                theme::on_accent(),
                                                theme::accent(),
                                            );
                                            if info.asset_size > 0 {
                                                ui.label(
                                                    RichText::new(format_file_size(info.asset_size))
                                                        .size(11.5)
                                                        .color(theme::TEXT_SECONDARY),
                                                );
                                            }
                                        });
                                    });
                                });

                                ui.add_space(12.0);
                                ui.label(
                                    RichText::new(t(lang, "update.whats_new"))
                                        .size(13.0)
                                        .strong()
                                        .color(theme::accent_hover()),
                                );
                                ui.add_space(6.0);

                                let changelog_lines = parse_changelog_lines(&info.notes);
                                theme::surface_card()
                                    .inner_margin(Margin::same(12))
                                    .show(ui, |ui| {
                                        ui.set_width((modal_w - 24.0).max(200.0));
                                        egui::ScrollArea::vertical()
                                            .id_salt("update_changelog_scroll")
                                            .max_height(210.0)
                                            .show(ui, |ui| {
                                                if changelog_lines.is_empty() {
                                                    ui.label(
                                                        RichText::new(t(lang, "update.no_notes"))
                                                            .size(12.5)
                                                            .color(theme::TEXT_MUTED),
                                                    );
                                                } else {
                                                    for (is_bullet, line) in changelog_lines {
                                                        if is_bullet {
                                                            ui.horizontal_top(|ui| {
                                                                ui.label(
                                                                    RichText::new(icons::CHECK)
                                                                        .size(12.5)
                                                                        .color(theme::accent_hover()),
                                                                );
                                                                ui.label(
                                                                    RichText::new(shape_for_egui(&line))
                                                                        .size(12.5)
                                                                        .color(theme::TEXT_SECONDARY),
                                                                );
                                                            });
                                                        } else {
                                                            ui.label(
                                                                RichText::new(shape_for_egui(&line))
                                                                    .size(13.0)
                                                                    .strong()
                                                                    .color(theme::TEXT_PRIMARY),
                                                            );
                                                        }
                                                        ui.add_space(4.0);
                                                    }
                                                }
                                            });
                                    });

                                if let Some(ref err) = self.update_error {
                                    ui.add_space(8.0);
                                    ui.label(
                                        RichText::new(shape_for_egui(err))
                                            .size(12.0)
                                            .color(Color32::from_rgb(252, 165, 165)),
                                    );
                                }

                                ui.add_space(14.0);
                                if self.update_installing {
                                    let (dl, tot) = self
                                        .update_progress
                                        .as_ref()
                                        .map(|p| p.snapshot())
                                        .unwrap_or((0, info.asset_size));
                                    let frac = self
                                        .update_progress
                                        .as_ref()
                                        .map(|p| p.fraction())
                                        .unwrap_or(0.0);
                                    let status_txt = if tot > 0 && dl >= tot {
                                        t(lang, "update.installing")
                                    } else if tot > 0 {
                                        format!(
                                            "{} {}% ({} / {})",
                                            t(lang, "update.downloading"),
                                            (frac * 100.0).round() as u32,
                                            format_file_size(dl),
                                            format_file_size(tot)
                                        )
                                    } else {
                                        t(lang, "update.downloading")
                                    };
                                    ui.horizontal(|ui| {
                                        ui.spinner();
                                        ui.label(
                                            RichText::new(status_txt)
                                                .size(12.5)
                                                .strong()
                                                .color(theme::TEXT_PRIMARY),
                                        );
                                    });
                                    ui.add_space(6.0);
                                    ui.add(
                                        egui::ProgressBar::new(frac)
                                            .fill(theme::accent_hover())
                                            .desired_height(7.0),
                                    );
                                } else {
                                    ui.horizontal(|ui| {
                                        let btn_key = if self.update_error.is_some() {
                                            "update.retry_btn"
                                        } else {
                                            "update.now_btn"
                                        };
                                        let update_w = if info.is_mandatory {
                                            modal_w
                                        } else {
                                            (modal_w - 10.0) * 0.62
                                        };
                                        if ui
                                            .add(
                                                theme::primary_button(icon_label(
                                                    lang,
                                                    icons::DOWNLOAD_SIMPLE,
                                                    t_raw(lang, btn_key),
                                                ))
                                                .min_size(Vec2::new(update_w, 38.0)),
                                            )
                                            .clicked()
                                        {
                                            do_update = true;
                                        }
                                        if !info.is_mandatory {
                                            let later_w = (modal_w - 10.0) * 0.38;
                                            if ui
                                                .add(
                                                    theme::secondary_button(t(lang, "update.later_btn"))
                                                        .min_size(Vec2::new(later_w, 38.0)),
                                                )
                                                .clicked()
                                            {
                                                do_dismiss = true;
                                            }
                                        }
                                    });
                                }
                            });
                        if glass_on {
                            theme::paint_glass_sheen(ui.painter(), frame_resp.response.rect, theme::RADIUS_LG as f32, true);
                        }
                    });

                if do_update {
                    self.start_self_update_action(ctx.clone());
                } else if do_dismiss {
                    // Session-only dismissal: NOT saved to disk so next launch re-shows it.
                    self.update_dismissed = true;
                }
                return;
            }
        }

        // Priority 2: Active Admin Broadcast Modal (non-overlapping with Update popup)
        if let Some(b) = self.active_broadcast.clone() {
            if b.id > 0 && b.id != self.dismissed_broadcast_id {
                let mut do_dismiss = ctx.input(|i| i.key_pressed(egui::Key::Escape));

                egui::Area::new(egui::Id::new("prominent_broadcast_scrim"))
                    .order(egui::Order::Foreground)
                    .fixed_pos(screen_rect.min)
                    .show(ctx, |ui| {
                        let (rect, resp) = ui.allocate_exact_size(screen_rect.size(), Sense::click());
                        ui.painter().rect_filled(
                            rect,
                            CornerRadius::ZERO,
                            Color32::from_rgba_unmultiplied(6, 8, 14, if glass_on { 170 } else { 150 }),
                        );
                        if resp.clicked() {
                            do_dismiss = true;
                        }
                    });

                egui::Area::new(egui::Id::new("prominent_broadcast_modal"))
                    .order(egui::Order::Tooltip)
                    .anchor(egui::Align2::CENTER_CENTER, Vec2::ZERO)
                    .show(ctx, |ui| {
                        let frame_resp = theme::modal_frame()
                            .fill(if glass_on {
                                let ac = theme::accent();
                                Color32::from_rgba_unmultiplied(
                                    ((15.0 * 0.88) + (ac.r() as f32 * 0.12)).round() as u8,
                                    ((19.0 * 0.88) + (ac.g() as f32 * 0.12)).round() as u8,
                                    ((31.0 * 0.88) + (ac.b() as f32 * 0.12)).round() as u8,
                                    238,
                                )
                            } else {
                                theme::BG_ELEVATED
                            })
                            .stroke(Stroke::new(
                                1.25,
                                if glass_on {
                                    theme::accent_hover()
                                } else {
                                    theme::BORDER_STRONG
                                },
                            ))
                            .inner_margin(Margin::same(20))
                            .show(ui, |ui| {
                                ui.set_width(modal_w);

                                ui.horizontal(|ui| {
                                    ui.label(
                                        RichText::new(icons::MEGAPHONE)
                                            .size(22.0)
                                            .color(theme::accent_hover()),
                                    );
                                    ui.add_space(6.0);
                                    ui.vertical(|ui| {
                                        ui.label(
                                            RichText::new(t(lang, "broadcast.badge"))
                                                .size(11.5)
                                                .strong()
                                                .color(theme::accent_hover()),
                                        );
                                        ui.label(
                                            RichText::new(shape_for_egui(&b.title))
                                                .size(17.5)
                                                .strong()
                                                .color(theme::TEXT_PRIMARY),
                                        );
                                    });
                                });

                                ui.add_space(12.0);
                                theme::surface_card()
                                    .inner_margin(Margin::same(14))
                                    .show(ui, |ui| {
                                        ui.set_width((modal_w - 28.0).max(200.0));
                                        egui::ScrollArea::vertical()
                                            .id_salt("broadcast_body_scroll")
                                            .max_height(210.0)
                                            .show(ui, |ui| {
                                                ui.label(
                                                    RichText::new(shape_for_egui(&b.body))
                                                        .size(13.5)
                                                        .color(theme::TEXT_SECONDARY),
                                                );
                                            });
                                    });

                                ui.add_space(14.0);
                                ui.horizontal(|ui| {
                                    if let Some(ref action_url) = b.action_url {
                                        if !action_url.trim().is_empty() {
                                            let action_lbl = b
                                                .action_label
                                                .as_deref()
                                                .filter(|s| !s.trim().is_empty())
                                                .unwrap_or_else(|| t_raw(lang, "broadcast.open_link"));
                                            let half_w = (modal_w - 10.0) * 0.5;
                                            if ui
                                                .add(
                                                    theme::secondary_button(icon_label(
                                                        lang,
                                                        icons::ARROW_RIGHT,
                                                        action_lbl,
                                                    ))
                                                    .min_size(Vec2::new(half_w, 38.0)),
                                                )
                                                .clicked()
                                            {
                                                Self::open_external_url(action_url);
                                                do_dismiss = true;
                                            }
                                            if ui
                                                .add(
                                                    theme::primary_button(t(lang, "broadcast.got_it"))
                                                        .min_size(Vec2::new(half_w, 38.0)),
                                                )
                                                .clicked()
                                            {
                                                do_dismiss = true;
                                            }
                                            return;
                                        }
                                    }
                                    if ui
                                        .add(
                                            theme::primary_button(t(lang, "broadcast.got_it"))
                                                .min_size(Vec2::new(modal_w, 38.0)),
                                        )
                                        .clicked()
                                    {
                                        do_dismiss = true;
                                    }
                                });
                            });
                        if glass_on {
                            theme::paint_glass_sheen(ui.painter(), frame_resp.response.rect, theme::RADIUS_LG as f32, true);
                        }
                    });

                if do_dismiss {
                    self.dismiss_active_broadcast_action();
                }
            }
        }
    }

    pub(crate) fn render_app_frame(&mut self, root_ui: &mut egui::Ui) {
        let ctx = root_ui.ctx().clone();
        crate::scroll_physics::begin_frame_wheel_momentum(&ctx, self.tab as u64);
        self.render_app_content(root_ui);
        self.render_post_login_reveal(&ctx);
        self.render_startup_intro(&ctx);

        if self.watch_party_modal_open && !self.watch_party_modal_was_open {
            self.watch_party_restore_mpv_fullscreen =
                self.watch_party_engine.prepare_mpv_for_invite_modal();
            ctx.send_viewport_cmd(egui::ViewportCommand::WindowLevel(
                egui::WindowLevel::AlwaysOnTop,
            ));
            ctx.send_viewport_cmd(egui::ViewportCommand::Focus);
        } else if !self.watch_party_modal_open && self.watch_party_modal_was_open {
            ctx.send_viewport_cmd(egui::ViewportCommand::WindowLevel(
                egui::WindowLevel::Normal,
            ));
            if self.watch_party_restore_mpv_fullscreen {
                self.watch_party_restore_mpv_fullscreen = false;
                self.watch_party_engine.restore_mpv_fullscreen();
            }
        }
        self.watch_party_modal_was_open = self.watch_party_modal_open;

        // Render Watch Party & Invite Friend-Picker at the absolute topmost layer above every view/drawer.
        views::friends::render_watch_party_modal(self, &ctx);

        // Monthly Watch Recap (E-MA Wrapped) Modal
        views::stats::render_monthly_recap_modal(self, &ctx);

        // Intercept egui Screenshot event to export the cropped Monthly Recap PNG card
        if let Some(target_rect) = self.recap_pending_capture_rect {
            let captured = ctx.input(|i| {
                i.events.iter().find_map(|ev| {
                    if let egui::Event::Screenshot { image, .. } = ev {
                        Some(image.clone())
                    } else {
                        None
                    }
                })
            });
            if let Some(img) = captured {
                self.recap_pending_capture_rect = None;
                let ppp = ctx.pixels_per_point().max(1.0);
                let iw = img.width() as i32;
                let ih = img.height() as i32;
                let x1 = ((target_rect.min.x * ppp).floor() as i32).clamp(0, iw);
                let y1 = ((target_rect.min.y * ppp).floor() as i32).clamp(0, ih);
                let x2 = ((target_rect.max.x * ppp).ceil() as i32).clamp(x1, iw);
                let y2 = ((target_rect.max.y * ppp).ceil() as i32).clamp(y1, ih);
                let cw = (x2 - x1).max(1) as u32;
                let ch = (y2 - y1).max(1) as u32;
                let mut rgba = image::RgbaImage::new(cw, ch);
                for yy in 0..ch {
                    for xx in 0..cw {
                        let px = img.pixels[(y1 as usize + yy as usize) * img.width() + (x1 as usize + xx as usize)];
                        rgba.put_pixel(xx, yy, image::Rgba([px.r(), px.g(), px.b(), px.a()]));
                    }
                }
                let out_dir = dirs::picture_dir()
                    .or_else(dirs::home_dir)
                    .unwrap_or_else(|| PathBuf::from("."))
                    .join("E-MA");
                let _ = std::fs::create_dir_all(&out_dir);
                let key = self.recap_selected_month.unwrap_or(crate::stats::RecapMonthKey {
                    year: 2026,
                    month: 1,
                });
                let out_path = out_dir.join(format!("EMA_Wrapped_{}_{:02}.png", key.year, key.month));
                if rgba.save(&out_path).is_ok() {
                    #[cfg(unix)]
                    {
                        let p_str = out_path.to_string_lossy().to_string();
                        std::thread::spawn(move || {
                            let _ = std::process::Command::new("sh")
                                .args([
                                    "-c",
                                    "if command -v wl-copy >/dev/null 2>&1 && [ -n \"$WAYLAND_DISPLAY\" ]; then wl-copy --type image/png < \"$1\"; elif command -v xclip >/dev/null 2>&1; then xclip -selection clipboard -t image/png -i \"$1\"; fi",
                                    "_",
                                    &p_str,
                                ])
                                .status();
                        });
                    }
                    self.recap_last_saved_path = Some(out_path);
                    self.set_status(t(self.lang(), "recap.saved_toast"), false);
                }
            }
        }
        crate::scroll_physics::end_frame_wheel_momentum(&ctx);
    }

    fn render_post_login_reveal(&mut self, ctx: &egui::Context) {
        let Some(started) = self.post_login_reveal_at else {
            return;
        };
        let t = (started.elapsed().as_secs_f32() / 0.35).clamp(0.0, 1.0);
        if t >= 1.0 {
            self.post_login_reveal_at = None;
            return;
        }
        let fade = 1.0 - theme::ease_out_cubic(t);
        let screen_rect = ctx.input(|i| i.content_rect());
        let bg = theme::canvas_bg();
        egui::Area::new(egui::Id::new("post_login_reveal_overlay"))
            .order(egui::Order::Tooltip)
            .interactable(false)
            .fixed_pos(screen_rect.min)
            .show(ctx, |ui| {
                ui.painter().rect_filled(
                    screen_rect,
                    CornerRadius::ZERO,
                    Color32::from_rgba_unmultiplied(
                        bg.r(),
                        bg.g(),
                        bg.b(),
                        (210.0 * fade).round() as u8,
                    ),
                );
            });
        ctx.request_repaint();
    }

    fn render_startup_intro(&mut self, ctx: &egui::Context) {
        let Some(started) = self.startup_intro_started_at else {
            return;
        };
        if !theme::render_launch_intro_overlay(
            ctx,
            self.settings.theme,
            self.lang(),
            crate::models::VERSION_NUMBER,
            started.elapsed().as_secs_f32(),
        ) {
            self.startup_intro_started_at = None;
        }
    }

    fn render_app_content(&mut self, root_ui: &mut egui::Ui) {
        let ctx = root_ui.ctx().clone();
        self.egui_ctx_cache = ctx.clone();
        self.poll_worker_events(&ctx);

        if self.logged_in_user.is_none() {
            if let Some(loading_profile) = self.login_loading_profile.clone() {
                let total_elapsed = self
                    .login_loading_started_at
                    .map(|t| t.elapsed().as_secs_f32())
                    .unwrap_or(0.0);
                let ready_elapsed = self
                    .login_loading_ready_at
                    .map(|t| t.elapsed().as_secs_f32())
                    .unwrap_or(0.0);
                if self.pending_login_success.is_some()
                    && total_elapsed >= 0.75
                    && ready_elapsed >= 0.45
                {
                    if let Some((account, pin_hash, should_push_local, remember_me)) =
                        self.pending_login_success.take()
                    {
                        let is_admin = account.is_admin;
                        self.login_loading_profile = None;
                        self.login_loading_started_at = None;
                        self.login_loading_ready_at = None;
                        self.finish_login(account, pin_hash, remember_me, ctx.clone());
                        if should_push_local {
                            self.sync_active_profile_now(ctx.clone());
                        }
                        if is_admin && self.sync_config.normalized_url().is_some() {
                            self.refresh_remote_profiles_async(ctx.clone());
                        }
                    }
                } else {
                    views::accounts::render_login_loading_screen(
                        self,
                        root_ui,
                        &ctx,
                        &loading_profile,
                    );
                    return;
                }
            } else {
                views::accounts::render_login_screen(self, root_ui, &ctx);
                self.render_prominent_startup_modals(&ctx);
                return;
            }
        }

        self.poll_history_changes(&ctx);
        self.maybe_poll_social_inbox(&ctx);
        self.maybe_run_autocomplete(&ctx);
        self.handle_dropped_avatar_files(&ctx);

        if self
            .downloads
            .iter()
            .any(|d| matches!(d.status, DownloadStatus::Downloading | DownloadStatus::Queued))
        {
            ctx.request_repaint_after(Duration::from_millis(160));
        } else if self.tab == NavTab::Details {
            if let Some(ref info) = self.details_next_episode {
                let diff = info.airing_at_unix as i64 - crate::next_episode::now_unix_secs() as i64;
                if !info.date_only && diff > 0 && diff <= 3600 {
                    ctx.request_repaint_after(Duration::from_secs(1));
                } else {
                    ctx.request_repaint_after(Duration::from_secs(30));
                }
            }
        } else if matches!(self.tab, NavTab::Home | NavTab::Lists) && !self.next_episode_map.is_empty() {
            ctx.request_repaint_after(Duration::from_secs(60));
        }

        let viewport_w = root_ui.available_width();
        let compact_rail = viewport_w < 840.0;
        let lang = self.lang();
        let rtl = self.is_rtl();

        // Paint continuous Liquid Glass ambient backdrop behind all panels when enabled
        if theme::is_liquid_glass() {
            let full_rect = root_ui.max_rect();
            theme::draw_ambient_backdrop(root_ui.painter(), full_rect);
        }

        let search_input_id = egui::Id::new("top_search_text_edit");
        let can_shortcut_focus_search = self.logged_in_user.is_some()
            && !self.burger_menu_open
            && !self.watch_party_modal_open
            && self.pending_remove_history.is_none()
            && self.download_prompt.is_none()
            && self.pending_delete_download_folder.is_none()
            && self.share_modal_anime.is_none();
        if can_shortcut_focus_search {
            let wants_kb = ctx.egui_wants_keyboard_input();
            let focus_pressed = ctx.input(|i| {
                (i.modifiers.command && i.key_pressed(egui::Key::K))
                    || (!wants_kb && i.key_pressed(egui::Key::Slash))
            });
            if focus_pressed {
                ctx.memory_mut(|m| m.request_focus(search_input_id));
            }
        }

        // Top Bar (mirrors cleanly in RTL mode)
        egui::Panel::top("top_header")
            .frame(theme::chrome_bar_frame())
            .show(root_ui, |ui| {
                ui.set_max_width(ui.available_width());
                let draw_brand_and_search = |ui: &mut egui::Ui, app: &mut EmaApp| {
                    theme::draw_ema_brand_logo(ui, app.settings.theme, 26.0);
                    ui.label(
                        RichText::new("E-MA")
                            .size(17.5)
                            .strong()
                            .color(theme::TEXT_PRIMARY),
                    );
                    ui.add_space(6.0);

                    let search_bar_w = if viewport_w >= 860.0 {
                        (viewport_w * 0.34).clamp(240.0, 440.0)
                    } else {
                        (viewport_w - 130.0).clamp(210.0, 440.0)
                    };
                    let is_focused = ctx.memory(|m| m.has_focus(search_input_id));
                    let bar_hover_id = egui::Id::new("top_search_bar_hovered");
                    let was_hovered = ctx
                        .data(|d| d.get_temp::<bool>(bar_hover_id))
                        .unwrap_or(false);
                    let bar_fill = if theme::is_liquid_glass() {
                        if is_focused {
                            Color32::from_rgba_unmultiplied(16, 22, 36, 232)
                        } else if was_hovered {
                            Color32::from_rgba_unmultiplied(14, 19, 32, 215)
                        } else {
                            Color32::from_rgba_unmultiplied(10, 14, 24, 195)
                        }
                    } else if is_focused {
                        theme::BG_ELEVATED
                    } else if was_hovered {
                        Color32::from_rgb(20, 23, 33)
                    } else {
                        Color32::from_rgb(13, 15, 22)
                    };
                    let bar_stroke = if app.search_input_error {
                        Stroke::new(1.5, Color32::from_rgb(239, 68, 68))
                    } else if is_focused {
                        Stroke::new(1.5, theme::accent())
                    } else if was_hovered {
                        Stroke::new(1.0, theme::glass_border_strong())
                    } else {
                        Stroke::new(1.0, theme::glass_border_subtle())
                    };
                    let bar_frame = egui::Frame::NONE
                        .fill(bar_fill)
                        .stroke(bar_stroke)
                        .corner_radius(CornerRadius::same(theme::RADIUS_MD))
                        .inner_margin(Margin::symmetric(8, 4));

                    let search_hint = app.tr("top.search_hint");
                    let bar_frame_resp = bar_frame.show(ui, |ui| {
                        let inner_w = (search_bar_w - 16.0).max(160.0);
                        ui.set_width(inner_w);
                        ui.horizontal(|ui| {
                            ui.spacing_mut().item_spacing = Vec2::new(6.0, 0.0);
                            if app.search_in_flight {
                                ui.add_sized([18.0, 26.0], egui::Spinner::new().size(14.0));
                            } else {
                                let icon_col = if is_focused {
                                    theme::accent_hover()
                                } else {
                                    theme::TEXT_MUTED
                                };
                                let icon_resp = ui.add_sized(
                                    [18.0, 26.0],
                                    egui::Label::new(
                                        RichText::new(icons::MAGNIFYING_GLASS)
                                            .size(14.5)
                                            .color(icon_col),
                                    )
                                    .sense(Sense::click()),
                                );
                                if icon_resp.clicked() {
                                    ctx.memory_mut(|m| m.request_focus(search_input_id));
                                }
                            }

                            let show_text_submit = search_bar_w >= 310.0;
                            let submit_w = if show_text_submit { 58.0 } else { 28.0 };
                            let has_query = !app.search_query.is_empty();
                            let show_shortcut_badge =
                                !has_query && !is_focused && search_bar_w >= 290.0;
                            let trailing_w = if has_query {
                                28.0
                            } else if show_shortcut_badge {
                                52.0
                            } else {
                                0.0
                            };
                            let input_w = (inner_w - 24.0 - submit_w - 6.0 - trailing_w).max(90.0);

                            let resp = ui.add_sized(
                                [input_w, 26.0],
                                egui::TextEdit::singleline(&mut app.search_query)
                                    .id(search_input_id)
                                    .frame(egui::Frame::NONE)
                                    .margin(Margin::symmetric(2, 4))
                                    .hint_text(RichText::new(search_hint).color(theme::TEXT_MUTED)),
                            );
                            if resp.changed() {
                                app.search_input_error = false;
                                app.autocomplete_selected_idx = None;
                                if app.search_query.trim().is_empty() {
                                    app.search_completed_query.clear();
                                    app.last_autocomplete_edit = None;
                                    app.autocomplete_open = false;
                                    app.autocomplete_results.clear();
                                    app.last_autocomplete_sent.clear();
                                    if app.search_filters.sort == SearchSort::Relevance {
                                        app.search_filters.sort = SearchSort::MostPopular;
                                    }
                                    if app.search_filters.has_active_discover_mode() {
                                        app.run_search_or_discover_now(ctx.clone(), false);
                                    } else {
                                        app.search_results.clear();
                                        app.raw_search_results.clear();
                                        app.search_in_flight = false;
                                        app.search_has_more = false;
                                        app.ensure_discovery_loaded(ctx.clone(), false);
                                    }
                                } else {
                                    if !app.search_filters.has_active_discover_mode()
                                        && app.search_filters.sort == SearchSort::MostPopular
                                    {
                                        app.search_filters.sort = SearchSort::Relevance;
                                    }
                                    app.last_autocomplete_edit =
                                        Some((app.search_query.clone(), Instant::now()));
                                    ctx.request_repaint_after(Duration::from_millis(50));
                                }
                            }

                            if resp.has_focus() {
                                if app.autocomplete_open && !app.autocomplete_results.is_empty() {
                                    let len = app.autocomplete_results.len();
                                    if ui.input(|i| i.key_pressed(egui::Key::ArrowDown)) {
                                        app.autocomplete_selected_idx = Some(
                                            app.autocomplete_selected_idx
                                                .map_or(0, |idx| (idx + 1) % len),
                                        );
                                    } else if ui.input(|i| i.key_pressed(egui::Key::ArrowUp)) {
                                        app.autocomplete_selected_idx =
                                            Some(match app.autocomplete_selected_idx {
                                                None | Some(0) => len - 1,
                                                Some(idx) => idx - 1,
                                            });
                                    }
                                }
                                if ui.input(|i| i.key_pressed(egui::Key::Escape)) {
                                    if app.autocomplete_open {
                                        app.autocomplete_open = false;
                                        app.autocomplete_selected_idx = None;
                                    } else {
                                        resp.surrender_focus();
                                    }
                                }
                            }

                            if resp.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter)) {
                                let picked = if app.autocomplete_open {
                                    app.autocomplete_selected_idx
                                        .and_then(|idx| app.autocomplete_results.get(idx).cloned())
                                } else {
                                    None
                                };
                                if let Some(item) = picked {
                                    app.open_anime_details(item, None, ctx.clone());
                                } else {
                                    app.trigger_search(ctx.clone());
                                }
                            }

                            if has_query {
                                let clear_btn = egui::Button::new(
                                    RichText::new(icons::X)
                                        .size(12.5)
                                        .color(theme::TEXT_SECONDARY),
                                )
                                .fill(Color32::TRANSPARENT)
                                .stroke(Stroke::NONE)
                                .corner_radius(CornerRadius::same(theme::RADIUS_XS))
                                .min_size(Vec2::new(22.0, 22.0));
                                if ui
                                    .add(clear_btn)
                                    .on_hover_text(app.tr("top.search_clear"))
                                    .clicked()
                                {
                                    app.search_query.clear();
                                    app.search_input_error = false;
                                    app.search_completed_query.clear();
                                    app.last_autocomplete_edit = None;
                                    app.autocomplete_open = false;
                                    app.autocomplete_selected_idx = None;
                                    app.autocomplete_results.clear();
                                    app.last_autocomplete_sent.clear();
                                    if app.search_filters.sort == SearchSort::Relevance {
                                        app.search_filters.sort = SearchSort::MostPopular;
                                    }
                                    if app.search_filters.has_active_discover_mode() {
                                        app.run_search_or_discover_now(ctx.clone(), false);
                                    } else {
                                        app.search_results.clear();
                                        app.raw_search_results.clear();
                                        app.search_in_flight = false;
                                        app.search_has_more = false;
                                        app.ensure_discovery_loaded(ctx.clone(), false);
                                    }
                                    ctx.memory_mut(|m| m.request_focus(search_input_id));
                                }
                            } else if show_shortcut_badge {
                                egui::Frame::NONE
                                    .fill(theme::BG_ELEVATED)
                                    .stroke(Stroke::new(1.0, theme::glass_border_subtle()))
                                    .corner_radius(CornerRadius::same(theme::RADIUS_XS))
                                    .inner_margin(Margin::symmetric(5, 2))
                                    .show(ui, |ui| {
                                        ui.label(
                                            RichText::new("Ctrl K")
                                                .size(10.0)
                                                .color(theme::TEXT_MUTED),
                                        );
                                    });
                            }

                            let submit_lbl = if show_text_submit {
                                t(lang, "top.search")
                            } else if rtl {
                                icons::ARROW_LEFT.to_string()
                            } else {
                                icons::ARROW_RIGHT.to_string()
                            };
                            let submit_btn = egui::Button::new(
                                RichText::new(submit_lbl)
                                    .size(12.0)
                                    .strong()
                                    .color(theme::on_accent()),
                            )
                            .fill(theme::accent())
                            .stroke(Stroke::new(1.0, theme::accent_hover()))
                            .corner_radius(CornerRadius::same(theme::RADIUS_SM))
                            .min_size(Vec2::new(submit_w, 26.0));
                            if ui.add(submit_btn).clicked() {
                                app.trigger_search(ctx.clone());
                            }
                        });
                    });
                    ctx.data_mut(|d| {
                        d.insert_temp(bar_hover_id, bar_frame_resp.response.hovered());
                    });
                    app.search_box_rect = Some(bar_frame_resp.response.rect);

                    if let Some(ref msg) = app.busy_message {
                        ui.separator();
                        ui.spinner();
                        ui.label(
                            RichText::new(app.txt(msg))
                                .size(12.0)
                                .color(theme::TEXT_SECONDARY),
                        );
                    }
                };

                let draw_user_controls = |ui: &mut egui::Ui, app: &mut EmaApp| {
                    let btn_t = theme::ease_out_cubic(app.burger_menu_anim.clamp(0.0, 1.0));
                    let menu_icon = if app.burger_menu_open {
                        icons::X
                    } else {
                        icons::LIST
                    };
                    let menu_btn = egui::Button::new(
                        RichText::new(menu_icon).size(15.5).color(views::deck::lerp_color(
                            theme::TEXT_PRIMARY,
                            theme::on_accent(),
                            btn_t,
                        )),
                    )
                    .fill(views::deck::lerp_color(
                        theme::BG_ELEVATED,
                        theme::accent(),
                        btn_t,
                    ))
                    .stroke(Stroke::new(
                        1.0,
                        views::deck::lerp_color(
                            theme::BORDER_SUBTLE,
                            theme::accent_hover(),
                            btn_t,
                        ),
                    ))
                    .corner_radius(CornerRadius::same(theme::RADIUS_SM))
                    .min_size(Vec2::new(32.0, 28.0));
                    if ui
                        .add(menu_btn)
                        .on_hover_text(t(lang, "nav.settings"))
                        .clicked()
                    {
                        app.burger_menu_open = !app.burger_menu_open;
                        ui.ctx().request_repaint();
                    }

                    let lang_btn_label = if rtl { "EN" } else { "عربي" };
                    if ui
                        .add(theme::secondary_button(ui_text(lang, lang_btn_label)))
                        .on_hover_text(app.tr("common.language"))
                        .clicked()
                    {
                        app.toggle_language();
                    }

                    if let Some(active_user) = app.logged_in_user.clone() {
                        if ui
                            .add(theme::secondary_button(icon_label(
                                lang,
                                icons::SIGN_OUT,
                                t_raw(lang, "top.switch_user"),
                            )))
                            .clicked()
                        {
                            app.switch_user_logout(ctx.clone());
                        }
                        if app.sync_config.normalized_url().is_some() {
                            let badge_count = app.unread_recommendations_count
                                + app.pending_friend_requests_count
                                + app.pending_watch_invites_count;
                            let friends_active = app.tab == NavTab::Friends;
                            let inbox_btn = egui::Button::new(
                                RichText::new(icons::TRAY)
                                    .size(15.5)
                                    .color(if friends_active {
                                        theme::on_accent()
                                    } else {
                                        theme::TEXT_PRIMARY
                                    }),
                            )
                            .fill(if friends_active {
                                theme::accent()
                            } else {
                                theme::BG_ELEVATED
                            })
                            .stroke(Stroke::new(
                                1.0,
                                if friends_active {
                                    theme::accent_hover()
                                } else {
                                    theme::BORDER_SUBTLE
                                },
                            ))
                            .corner_radius(CornerRadius::same(theme::RADIUS_SM))
                            .min_size(Vec2::new(32.0, 28.0));
                            let inbox_resp = ui
                                .add(inbox_btn)
                                .on_hover_text(t(lang, "nav.friends"));
                            if badge_count > 0 {
                                let dot_pos = inbox_resp.rect.right_top() + Vec2::new(-5.0, 5.0);
                                ui.painter().circle_filled(dot_pos, 4.0, theme::accent());
                                ui.painter().circle_stroke(
                                    dot_pos,
                                    4.0,
                                    Stroke::new(1.0, theme::BG_ELEVATED),
                                );
                            }
                            if inbox_resp.clicked() {
                                app.tab = NavTab::Friends;
                                app.refresh_social_inbox_async(ctx.clone());
                            }
                            if ui
                                .add(theme::secondary_button(if app.is_any_sync_busy() {
                                    icon_label(lang, icons::ARROWS_CLOCKWISE, t_raw(lang, "top.syncing"))
                                } else {
                                    icon_label(lang, icons::ARROWS_CLOCKWISE, t_raw(lang, "top.sync"))
                                }))
                                .clicked()
                            {
                                app.sync_active_profile_now(ctx.clone());
                            }
                        }
                        let profile_btn_resp = ui
                            .horizontal(|ui| {
                                views::accounts::draw_profile_avatar(
                                    ui,
                                    &mut app.avatar_textures,
                                    &active_user,
                                    26.0,
                                );
                                let badge_label = if active_user.is_admin {
                                    format!("{} {}", icons::CROWN, app.txt(&active_user.name))
                                } else {
                                    app.txt(&active_user.name)
                                };
                                theme::pill_badge(
                                    ui,
                                    &badge_label,
                                    if active_user.is_admin {
                                        theme::accent_hover()
                                    } else {
                                        theme::TEXT_PRIMARY
                                    },
                                    theme::BG_ELEVATED,
                                );
                            })
                            .response
                            .interact(Sense::click());
                        if profile_btn_resp.hovered() {
                            ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
                        }
                        if profile_btn_resp.clicked() {
                            app.tab = NavTab::Profile;
                        }
                    }
                };

                if viewport_w < 860.0 {
                    if rtl {
                        ui.horizontal_wrapped(|ui| {
                            draw_user_controls(ui, self);
                        });
                        ui.add_space(6.0);
                        ui.horizontal_wrapped(|ui| {
                            draw_brand_and_search(ui, self);
                        });
                    } else {
                        ui.horizontal_wrapped(|ui| {
                            draw_brand_and_search(ui, self);
                        });
                        ui.add_space(6.0);
                        ui.horizontal_wrapped(|ui| {
                            draw_user_controls(ui, self);
                        });
                    }
                } else if rtl {
                    ui.horizontal(|ui| {
                        draw_user_controls(ui, self);
                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                            ui.horizontal(|ui| draw_brand_and_search(ui, self));
                        });
                    });
                } else {
                    ui.horizontal(|ui| {
                        draw_brand_and_search(ui, self);
                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                            ui.horizontal(|ui| draw_user_controls(ui, self));
                        });
                    });
                }
            });

        // Subtle In-App Watch Party Invite Banner (auto-dismiss after 3s, pauses on hover)
        if let Some(banner_inv) = self.watch_party_banner_invite.clone() {
            let already_in_room = self
                .watch_party_room
                .as_ref()
                .is_some_and(|r| r.room_id == banner_inv.room_id);
            let expired = banner_inv.expires_at > 0 && banner_inv.expires_at <= unix_now();
            if already_in_room || expired {
                self.watch_party_banner_invite = None;
                self.watch_party_banner_timer = None;
            } else {
                let now = Instant::now();
                let key = format!("wp:{}", banner_inv.id);
                let timer = self
                    .watch_party_banner_timer
                    .get_or_insert_with(|| TopBannerTimer::new(key.clone(), now));
                if timer.key != key {
                    *timer = TopBannerTimer::new(key, now);
                }
                let (alpha, should_dismiss, repaint_after) = timer.step(now);
                if should_dismiss {
                    // Only hide the top banner; keep the invite in Friends -> Watch Invites!
                    self.watch_party_banner_invite = None;
                    self.watch_party_banner_timer = None;
                } else {
                    if let Some(delay) = repaint_after {
                        ctx.request_repaint_after(delay);
                    }
                    let base_fill = if theme::is_liquid_glass() {
                        theme::glass_elevated_fill()
                    } else {
                        theme::BG_ELEVATED
                    };
                    let banner_fill = base_fill.linear_multiply(alpha);
                    let border_col = theme::accent().linear_multiply(alpha);
                    let text_col = theme::TEXT_PRIMARY.linear_multiply(alpha);
                    let slide_top = if alpha < 1.0 {
                        (4.0 - (1.0 - alpha) * 14.0).round() as i8
                    } else {
                        4
                    };
                    let panel_resp = egui::Panel::top("watch_party_invite_banner")
                        .frame(
                            egui::Frame::NONE
                                .fill(banner_fill)
                                .corner_radius(CornerRadius::same(theme::RADIUS_MD))
                                .outer_margin(Margin { left: 10, right: 10, top: slide_top, bottom: 4 })
                                .inner_margin(Margin::symmetric(14, 8))
                                .stroke(Stroke::new(1.0, border_col)),
                        )
                        .show(root_ui, |ui| {
                            let invite_text = if rtl {
                                ui_text(
                                    lang,
                                    &format!(
                                        "«{} يدعوك لمشاهدة {}»",
                                        banner_inv.sender_name, banner_inv.title
                                    ),
                                )
                            } else {
                                format!(
                                    "«{} {} {}»",
                                    banner_inv.sender_name,
                                    t_raw(lang, "wp.invites_you"),
                                    banner_inv.title
                                )
                            };
                            ui.horizontal_wrapped(|ui| {
                                ui.label(
                                    RichText::new(format!("{}  {invite_text}", icons::TELEVISION))
                                        .size(13.0)
                                        .strong()
                                        .color(text_col),
                                );
                                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                    if ui
                                        .add(theme::secondary_button(icons::X.to_string()))
                                        .clicked()
                                    {
                                        self.watch_party_banner_invite = None;
                                        self.watch_party_banner_timer = None;
                                    }
                                    if ui
                                        .add(theme::secondary_button(t(lang, "wp.ignore")))
                                        .clicked()
                                    {
                                        self.watch_party_banner_timer = None;
                                        self.dismiss_watch_party_invite_action(
                                            Some(banner_inv.id),
                                            Some(banner_inv.room_id.clone()),
                                            ctx.clone(),
                                        );
                                    }
                                    if ui
                                        .add_enabled(
                                            !self.watch_party_busy,
                                            theme::primary_button(icon_label(
                                                lang,
                                                icons::PLAY,
                                                t_raw(lang, "wp.join_now"),
                                            )),
                                        )
                                        .clicked()
                                    {
                                        self.watch_party_banner_timer = None;
                                        self.join_watch_party_from_invite_action(
                                            &banner_inv,
                                            ctx.clone(),
                                        );
                                    }
                                });
                            });
                        });
                    if let Some(ref mut t) = self.watch_party_banner_timer {
                        t.hovered = ctx
                            .pointer_hover_pos()
                            .is_some_and(|p| panel_resp.response.rect.contains(p));
                    }
                }
            }
        } else {
            self.watch_party_banner_timer = None;
        }

        // In-App Social Notification Banner (Friend Requests / Accepted / Recommendations — auto-dismiss after 3s, pauses on hover)
        if self.watch_party_banner_invite.is_none() {
            if let Some(social_ev) = self.social_notification_banner.clone() {
                let now = Instant::now();
                let key = match &social_ev {
                    SocialNotificationEvent::FriendRequest(r) => format!("fr:{}", r.friendship_id),
                    SocialNotificationEvent::FriendAccepted(f) => format!("fa:{}", f.id),
                    SocialNotificationEvent::Recommendation(r) => format!("rec:{}", r.id),
                    SocialNotificationEvent::WatchInvite(w) => format!("wi:{}", w.id),
                };
                let timer = self
                    .social_banner_timer
                    .get_or_insert_with(|| TopBannerTimer::new(key.clone(), now));
                if timer.key != key {
                    *timer = TopBannerTimer::new(key, now);
                }
                let (alpha, should_dismiss, repaint_after) = timer.step(now);
                if should_dismiss {
                    // Only hide the banner; notification stays accessible in Friends/Inbox!
                    self.advance_social_notification_banner();
                    self.social_banner_timer = None;
                } else {
                    if let Some(delay) = repaint_after {
                        ctx.request_repaint_after(delay);
                    }
                    let base_fill = if theme::is_liquid_glass() {
                        theme::glass_elevated_fill()
                    } else {
                        theme::BG_ELEVATED
                    };
                    let banner_fill = base_fill.linear_multiply(alpha);
                    let border_col = theme::accent().linear_multiply(alpha);
                    let text_col = theme::TEXT_PRIMARY.linear_multiply(alpha);
                    let slide_top = if alpha < 1.0 {
                        (4.0 - (1.0 - alpha) * 14.0).round() as i8
                    } else {
                        4
                    };
                    let panel_resp = egui::Panel::top("social_notification_banner")
                        .frame(
                            egui::Frame::NONE
                                .fill(banner_fill)
                                .corner_radius(CornerRadius::same(theme::RADIUS_MD))
                                .outer_margin(Margin { left: 10, right: 10, top: slide_top, bottom: 4 })
                                .inner_margin(Margin::symmetric(14, 8))
                                .stroke(Stroke::new(1.0, border_col)),
                        )
                        .show(root_ui, |ui| {
                            let (title_text, body_text) =
                                notifications::format_social_notification(lang, &social_ev);
                            let icon_glyph = match social_ev {
                                SocialNotificationEvent::FriendRequest(_) => icons::USER_PLUS,
                                SocialNotificationEvent::FriendAccepted(_) => icons::USERS_THREE,
                                SocialNotificationEvent::Recommendation(_) => icons::PAPER_PLANE_TILT,
                                SocialNotificationEvent::WatchInvite(_) => icons::TELEVISION,
                            };
                            let shaped_msg = if body_text.is_empty() {
                                ui_text(lang, &title_text)
                            } else if matches!(social_ev, SocialNotificationEvent::Recommendation(_)) {
                                ui_text(lang, &format!("{title_text}: {body_text}"))
                            } else {
                                ui_text(lang, &body_text)
                            };
                            ui.horizontal_wrapped(|ui| {
                                ui.label(
                                    RichText::new(format!("{icon_glyph}  {shaped_msg}"))
                                        .size(13.0)
                                        .strong()
                                        .color(text_col),
                                );
                                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                    if ui
                                        .add(theme::secondary_button(t(lang, "notif.dismiss")))
                                        .clicked()
                                    {
                                        self.social_banner_timer = None;
                                        self.advance_social_notification_banner();
                                    }
                                    match social_ev {
                                        SocialNotificationEvent::FriendRequest(ref req) => {
                                            if ui
                                                .add(theme::secondary_button(t(lang, "notif.view")))
                                                .clicked()
                                            {
                                                self.social_banner_timer = None;
                                                self.advance_social_notification_banner();
                                                self.friends_subtab = 1;
                                                self.tab = NavTab::Friends;
                                                self.refresh_social_inbox_async(ctx.clone());
                                            }
                                            if ui
                                                .add_enabled(
                                                    !self.social_action_busy,
                                                    theme::primary_button(icon_label(
                                                        lang,
                                                        icons::CHECK,
                                                        t_raw(lang, "friends.accept"),
                                                    )),
                                                )
                                                .clicked()
                                            {
                                                self.social_banner_timer = None;
                                                self.advance_social_notification_banner();
                                                self.respond_friend_request_action(
                                                    req.friendship_id,
                                                    true,
                                                    ctx.clone(),
                                                );
                                            }
                                        }
                                        SocialNotificationEvent::FriendAccepted(_) => {
                                            if ui
                                                .add(theme::primary_button(t(lang, "notif.view")))
                                                .clicked()
                                            {
                                                self.social_banner_timer = None;
                                                self.advance_social_notification_banner();
                                                self.friends_subtab = 1;
                                                self.tab = NavTab::Friends;
                                                self.refresh_social_inbox_async(ctx.clone());
                                            }
                                        }
                                        SocialNotificationEvent::Recommendation(ref rec) => {
                                            if ui
                                                .add(theme::secondary_button(t(lang, "notif.inbox")))
                                                .clicked()
                                            {
                                                self.social_banner_timer = None;
                                                self.advance_social_notification_banner();
                                                self.friends_subtab = 0;
                                                self.tab = NavTab::Friends;
                                                self.refresh_social_inbox_async(ctx.clone());
                                            }
                                            if ui
                                                .add(theme::primary_button(t(lang, "notif.open")))
                                                .clicked()
                                            {
                                                self.social_banner_timer = None;
                                                self.advance_social_notification_banner();
                                                self.open_recommendation_details_action(
                                                    rec,
                                                    ctx.clone(),
                                                );
                                            }
                                        }
                                        SocialNotificationEvent::WatchInvite(_) => {}
                                    }
                                });
                            });
                        });
                    if let Some(ref mut t) = self.social_banner_timer {
                        t.hovered = ctx
                            .pointer_hover_pos()
                            .is_some_and(|p| panel_resp.response.rect.contains(p));
                    }
                }
            } else {
                self.social_banner_timer = None;
            }
        }

        // Bottom Status Banner (auto-dismiss after 3 seconds)
        if let Some(remaining) = self.expire_status_banner_if_needed() {
            ctx.request_repaint_after(remaining + Duration::from_millis(16));
        }
        if let Some((ref text, is_err, _)) = self.status_banner.clone() {
            let status_fill = if is_err {
                theme::accent_subtle()
            } else if theme::is_liquid_glass() {
                theme::glass_card_fill()
            } else {
                theme::BG_SURFACE
            };
            egui::Panel::bottom("status_footer")
                .frame(
                    egui::Frame::NONE
                        .fill(status_fill)
                        .corner_radius(CornerRadius {
                            nw: theme::RADIUS_MD,
                            ne: theme::RADIUS_MD,
                            sw: 0,
                            se: 0,
                        })
                        .inner_margin(Margin::symmetric(14, 7))
                        .stroke(Stroke::new(
                            1.0,
                            if is_err {
                                theme::accent()
                            } else {
                                theme::glass_border_subtle()
                            },
                        )),
                )
                .show(root_ui, |ui| {
                    let icon = if is_err {
                        icons::WARNING_CIRCLE
                    } else {
                        icons::CHECK_CIRCLE
                    };
                    let msg_txt = RichText::new(format!("{icon} {}", self.txt(text))).color(
                        if is_err {
                            Color32::from_rgb(254, 202, 202)
                        } else {
                            theme::TEXT_PRIMARY
                        },
                    );
                    if rtl {
                        ui.horizontal(|ui| {
                            if ui.small_button(self.tr("common.dismiss")).clicked() {
                                self.status_banner = None;
                                self.last_failed_playback = None;
                            }
                            if is_err {
                                if let Some((retry_anime, retry_ep, retry_eps, retry_start)) =
                                    self.last_failed_playback.clone()
                                {
                                    if ui
                                        .add(theme::primary_button(self.tr("common.retry")))
                                        .clicked()
                                    {
                                        self.status_banner = None;
                                        self.trigger_play_episode_with_start(
                                            retry_anime,
                                            retry_ep,
                                            retry_eps,
                                            false,
                                            retry_start,
                                            ctx.clone(),
                                        );
                                    }
                                }
                            }
                            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                ui.label(msg_txt);
                            });
                        });
                    } else {
                        ui.horizontal(|ui| {
                            ui.label(msg_txt);
                            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                if ui.small_button(self.tr("common.dismiss")).clicked() {
                                    self.status_banner = None;
                                    self.last_failed_playback = None;
                                }
                                if is_err {
                                    if let Some((retry_anime, retry_ep, retry_eps, retry_start)) =
                                        self.last_failed_playback.clone()
                                    {
                                        if ui
                                            .add(theme::primary_button(self.tr("common.retry")))
                                            .clicked()
                                        {
                                            self.status_banner = None;
                                            self.trigger_play_episode_with_start(
                                                retry_anime,
                                                retry_ep,
                                                retry_eps,
                                                false,
                                                retry_start,
                                                ctx.clone(),
                                            );
                                        }
                                    }
                                }
                            });
                        });
                    }
                });
        }

        // Compact bottom mini-player strip when a session is active outside Now Playing
        if self.tab != NavTab::NowPlaying {
            self.render_mini_player_bar(root_ui, &ctx);
        }

        // Navigation Rail (Left in LTR, Right in RTL Arabic mode) — Softly Rounded Capsule
        let glass_on = theme::is_liquid_glass();
        let rail_w = if compact_rail { 68.0 } else { 196.0 };
        let outer_rail_frame = egui::Frame::NONE
            .fill(Color32::TRANSPARENT)
            .inner_margin(Margin::symmetric(8, 10));
        let rail_panel = if rtl {
            egui::Panel::right("nav_rail")
        } else {
            egui::Panel::left("nav_rail")
        };
        rail_panel
            .resizable(false)
            .exact_size(rail_w)
            .frame(outer_rail_frame)
            .show(root_ui, |ui| {
                let mut draw_nav_items = |ui: &mut egui::Ui| {
                ui.spacing_mut().item_spacing = Vec2::new(4.0, 6.0);

                let running_dl = self
                    .downloads
                    .iter()
                    .filter(|d| {
                        matches!(
                            d.status,
                            DownloadStatus::Queued | DownloadStatus::Downloading | DownloadStatus::Paused
                        )
                    })
                    .count();
                let saved_dl = self.saved_downloads.len();
                let dl_base = t_raw(lang, "nav.downloads");
                let dl_label = match (running_dl, saved_dl) {
                    (0, 0) => ui_text(lang, dl_base),
                    (0, s) => ui_text(lang, &format!("{dl_base} ({s})")),
                    (r, 0) => ui_text(lang, &format!("{dl_base} ({r}{})", icons::ARROW_DOWN)),
                    (r, s) => ui_text(lang, &format!("{dl_base} ({r}{} · {s})", icons::ARROW_DOWN)),
                };

                let mut nav_items = vec![
                    (NavTab::Home, icons::HOUSE, self.tr("nav.home")),
                    (NavTab::Search, icons::COMPASS, self.tr("nav.search")),
                    (NavTab::Details, icons::FILM_SLATE, self.tr("nav.details")),
                    (NavTab::Lists, icons::LIST_BULLETS, self.tr("nav.lists")),
                    (
                        NavTab::Collections,
                        icons::BOOKMARK_SIMPLE,
                        self.tr("nav.collections"),
                    ),
                    (NavTab::Downloads, icons::DOWNLOAD_SIMPLE, dl_label),
                ];
                if self.is_admin_logged_in() {
                    nav_items.push((NavTab::Users, icons::USERS_THREE, self.tr("nav.users")));
                }
                nav_items.push((NavTab::Settings, icons::GEAR, self.tr("nav.settings")));

                let nav_corner = theme::RADIUS_SM;
                let btn_w = if compact_rail { 36.0 } else { 162.0 };
                let row_h = 36.0_f32;

                // Pass 1: Allocate all interactive rows to collect exact target rects
                let mut rows = Vec::with_capacity(nav_items.len());
                for (t_tab, icon, text) in nav_items {
                    let (rect, resp) = ui.allocate_exact_size(Vec2::new(btn_w, row_h), Sense::click());
                    rows.push((t_tab, icon, text, rect, resp));
                }

                let active_row = rows.iter().find(|(t_tab, ..)| *t_tab == self.tab);
                let active_item_rect = active_row.map(|(_, _, _, r, _)| *r);
                let active_pressed = active_row.is_some_and(|(_, _, _, _, r)| r.is_pointer_button_down_on());

                // Pass 2: Paint animated hover fills, borders, and leading accent pips
                let painter = ui.painter();
                for &(t_tab, _, _, rect, ref resp) in &rows {
                    let selected = self.tab == t_tab;
                    let hover_t = ctx.animate_bool_with_time(
                        ui.make_persistent_id(("nav_hover_t", t_tab)),
                        resp.hovered() && !selected,
                        0.14,
                    );
                    if hover_t > 0.01 {
                        let hover_fill = if glass_on {
                            Color32::from_rgba_unmultiplied(
                                255,
                                255,
                                255,
                                (18.0 * hover_t).round() as u8,
                            )
                        } else {
                            views::deck::lerp_color(theme::BG_SURFACE, theme::BG_HOVER, hover_t)
                        };
                        let b = theme::glass_border_subtle();
                        let hover_stroke = Color32::from_rgba_unmultiplied(
                            b.r(),
                            b.g(),
                            b.b(),
                            ((b.a() as f32) * hover_t).round() as u8,
                        );
                        painter.rect_filled(rect, CornerRadius::same(nav_corner), hover_fill);
                        painter.rect_stroke(
                            rect,
                            CornerRadius::same(nav_corner),
                            Stroke::new(1.0, hover_stroke),
                            egui::StrokeKind::Inside,
                        );

                        let pip_h = 14.0 * hover_t;
                        let pip_x = if rtl {
                            rect.right() - 6.5
                        } else {
                            rect.left() + 4.0
                        };
                        let pip_rect = egui::Rect::from_min_size(
                            Pos2::new(pip_x, rect.center().y - pip_h * 0.5),
                            Vec2::new(2.5, pip_h),
                        );
                        let ac = theme::accent();
                        painter.rect_filled(
                            pip_rect,
                            CornerRadius::same(2),
                            Color32::from_rgba_unmultiplied(
                                ac.r(),
                                ac.g(),
                                ac.b(),
                                (215.0 * hover_t).round() as u8,
                            ),
                        );
                    }
                }

                // Pass 3: Smooth sliding active indicator pill
                let ind_alpha = ctx.animate_bool_with_time(
                    egui::Id::new("nav_rail_ind_alpha"),
                    active_item_rect.is_some(),
                    0.18,
                );
                let ind_y_id = egui::Id::new("nav_rail_ind_y");
                let ind_x_id = egui::Id::new("nav_rail_ind_x");
                let ind_w_id = egui::Id::new("nav_rail_ind_w");
                let mut cur_y_opt = ctx.data(|d| d.get_temp::<f32>(ind_y_id));
                let mut diff_abs = 0.0_f32;
                if let Some(target_rect) = active_item_rect {
                    let target_y = target_rect.top();
                    let cur_y = cur_y_opt.unwrap_or(target_y);
                    let diff = target_y - cur_y;
                    diff_abs = diff.abs();
                    let next_y = if diff_abs > 0.35 {
                        let dt = ctx.input(|i| i.stable_dt).clamp(0.001, 0.05);
                        let factor = 1.0 - (-18.0_f32 * dt).exp();
                        ctx.request_repaint();
                        cur_y + diff * factor
                    } else {
                        target_y
                    };
                    cur_y_opt = Some(next_y);
                    ctx.data_mut(|d| {
                        d.insert_temp(ind_y_id, next_y);
                        d.insert_temp(ind_x_id, target_rect.left());
                        d.insert_temp(ind_w_id, target_rect.width());
                    });
                }
                let pill_x_opt = active_item_rect
                    .map(|r| r.left())
                    .or_else(|| ctx.data(|d| d.get_temp::<f32>(ind_x_id)));
                let pill_w_opt = active_item_rect
                    .map(|r| r.width())
                    .or_else(|| ctx.data(|d| d.get_temp::<f32>(ind_w_id)));

                if ind_alpha > 0.01 {
                    if let (Some(cur_y), Some(pill_x), Some(pill_w)) =
                        (cur_y_opt, pill_x_opt, pill_w_opt)
                    {
                        let stretch = (diff_abs * 0.06).min(4.5);
                        let press_inset = if active_pressed { 1.0_f32 } else { 0.0 };
                        let pill_rect = egui::Rect::from_min_size(
                            Pos2::new(pill_x + press_inset, cur_y - stretch * 0.5 + press_inset),
                            Vec2::new(
                                (pill_w - press_inset * 2.0).max(8.0),
                                (row_h + stretch - press_inset * 2.0).max(8.0),
                            ),
                        );
                        let ac = theme::accent();
                        let ac_hover = theme::accent_hover();
                        painter.rect_filled(
                            pill_rect.expand(2.0),
                            CornerRadius::same(nav_corner + 2),
                            Color32::from_rgba_unmultiplied(
                                ac.r(),
                                ac.g(),
                                ac.b(),
                                (34.0 * ind_alpha).round() as u8,
                            ),
                        );
                        painter.rect_filled(
                            pill_rect,
                            CornerRadius::same(nav_corner),
                            Color32::from_rgba_unmultiplied(
                                ac.r(),
                                ac.g(),
                                ac.b(),
                                ((ac.a() as f32) * ind_alpha).round() as u8,
                            ),
                        );
                        painter.rect_stroke(
                            pill_rect,
                            CornerRadius::same(nav_corner),
                            Stroke::new(
                                1.0,
                                Color32::from_rgba_unmultiplied(
                                    ac_hover.r(),
                                    ac_hover.g(),
                                    ac_hover.b(),
                                    ((ac_hover.a() as f32) * ind_alpha).round() as u8,
                                ),
                            ),
                            egui::StrokeKind::Inside,
                        );
                        if glass_on {
                            crate::liquid_glass::paint_liquid_glass_panel(
                                painter,
                                &ctx,
                                pill_rect,
                                nav_corner as f32,
                                crate::liquid_glass::LiquidGlassTier::OpticalFloating,
                                true,
                            );
                        }
                    }
                }

                // Pass 4: Paint icons, labels, tooltips & handle clicks on top
                let mut clicked_tab: Option<NavTab> = None;
                for (t_tab, icon, text, rect, resp) in rows {
                    let selected = self.tab == t_tab;
                    let hover_t = ctx.animate_bool_with_time(
                        ui.make_persistent_id(("nav_hover_t", t_tab)),
                        resp.hovered() && !selected,
                        0.14,
                    );
                    let sel_t = ctx.animate_bool_with_time(
                        ui.make_persistent_id(("nav_sel_t", t_tab)),
                        selected,
                        0.16,
                    );
                    let idle_to_hover = views::deck::lerp_color(
                        theme::TEXT_SECONDARY,
                        theme::TEXT_PRIMARY,
                        hover_t,
                    );
                    let fg = views::deck::lerp_color(idle_to_hover, theme::on_accent(), sel_t);
                    let nudge = if compact_rail {
                        0.0
                    } else if rtl {
                        -2.5 * hover_t
                    } else {
                        2.5 * hover_t
                    };

                    let row_painter = ui.painter_at(rect);
                    if compact_rail {
                        row_painter.text(
                            rect.center(),
                            egui::Align2::CENTER_CENTER,
                            icon,
                            egui::FontId::proportional(16.0),
                            fg,
                        );
                        resp.clone().on_hover_text(text);
                    } else if rtl {
                        row_painter.text(
                            Pos2::new(rect.right() - 14.0 + nudge, rect.center().y),
                            egui::Align2::RIGHT_CENTER,
                            icon,
                            egui::FontId::proportional(15.0),
                            fg,
                        );
                        row_painter.text(
                            Pos2::new(rect.right() - 36.0 + nudge, rect.center().y),
                            egui::Align2::RIGHT_CENTER,
                            text,
                            egui::FontId::proportional(13.5),
                            fg,
                        );
                    } else {
                        row_painter.text(
                            Pos2::new(rect.left() + 14.0 + nudge, rect.center().y),
                            egui::Align2::LEFT_CENTER,
                            icon,
                            egui::FontId::proportional(15.0),
                            fg,
                        );
                        row_painter.text(
                            Pos2::new(rect.left() + 36.0 + nudge, rect.center().y),
                            egui::Align2::LEFT_CENTER,
                            text,
                            egui::FontId::proportional(13.5),
                            fg,
                        );
                    }

                    if resp.hovered() {
                        ctx.set_cursor_icon(egui::CursorIcon::PointingHand);
                    }
                    if resp.clicked() {
                        clicked_tab = Some(t_tab);
                    }
                }

                if let Some(t_tab) = clicked_tab {
                    self.search_filter_modal_open = false;
                    self.search_opened_from_details = false;
                    if t_tab == NavTab::Home {
                        self.refresh_history();
                        self.check_missing_history_episodes(ctx.clone());
                    }
                    if t_tab == NavTab::Search {
                        if self.search_query.trim().is_empty()
                            && !self.search_filters.has_active_discover_mode()
                        {
                            self.ensure_discovery_loaded(ctx.clone(), false);
                        }
                    }
                    if t_tab == NavTab::Downloads {
                        self.refresh_saved_downloads();
                    }
                    self.tab = t_tab;
                    self.request_missing_posters(&ctx);
                }
                };
                let cap_resp = theme::floating_nav_capsule_frame().show(ui, |ui| {
                    draw_nav_items(ui);
                });
                if glass_on {
                    crate::liquid_glass::paint_liquid_glass_panel(
                        ui.painter(),
                        &ctx,
                        cap_resp.response.rect,
                        theme::RADIUS_LG as f32,
                        crate::liquid_glass::LiquidGlassTier::OpticalFloating,
                        false,
                    );
                }
            });

        // Main Central Panel (with unified smooth transition across all pages/tabs)
        if self.tab != self.last_rendered_tab {
            self.last_rendered_tab = self.tab;
            self.tab_transition_start = Some(Instant::now());
        }
        let tab_alpha = if let Some(started) = self.tab_transition_start {
            let elapsed = started.elapsed().as_secs_f32();
            if elapsed < 0.16 {
                let p = (elapsed / 0.16).clamp(0.0, 1.0);
                let eased = 1.0 - (1.0 - p).powi(2);
                ctx.request_repaint();
                0.28 + 0.72 * eased
            } else {
                self.tab_transition_start = None;
                1.0
            }
        } else {
            1.0
        };
        let central_margin = if viewport_w < 640.0 {
            Margin::symmetric(10, 10)
        } else {
            Margin::symmetric(18, 16)
        };
        egui::CentralPanel::default()
            .frame(
                egui::Frame::NONE
                    .fill(if glass_on { Color32::TRANSPARENT } else { theme::canvas_bg() })
                    .inner_margin(central_margin),
            )
            .show(root_ui, |ui| {
                if tab_alpha < 0.999 {
                    ui.multiply_opacity(tab_alpha);
                }
                match self.tab {
                    NavTab::Home => views::home::render(self, ui, &ctx),
                    NavTab::Search => views::search::render(self, ui, &ctx),
                    NavTab::Details => views::details::render(self, ui, &ctx),
                    NavTab::Lists => views::lists::render(self, ui, &ctx),
                    NavTab::Collections => views::collections::render(self, ui, &ctx),
                    NavTab::Friends => views::friends::render(self, ui, &ctx),
                    NavTab::NowPlaying => views::utility::render_now_playing(self, ui, &ctx),
                    NavTab::Downloads => views::utility::render_downloads(self, ui, &ctx),
                    NavTab::Schedule => views::utility::render_schedule(self, ui, &ctx),
                    NavTab::Upcoming => views::home::render_upcoming_full(self, ui, &ctx),
                    NavTab::Users => views::accounts::render_admin_users_view(self, ui, &ctx),
                    NavTab::Profile => views::utility::render_profile(self, ui, &ctx),
                    NavTab::Settings => views::utility::render_settings(self, ui, &ctx),
                }
            });

        // Autocomplete Dropdown Overlay
        self.render_autocomplete_dropdown(&ctx);

        // Confirmation Modal for removing an anime from Continue Watching
        self.render_remove_history_modal(&ctx);

        // Quick-Save / Edit Timestamp Bookmark Modal
        self.render_bookmark_modal(&ctx);

        // Download Quality Selection Modal (Single & Batch)
        self.render_download_quality_modal(&ctx);

        // Quick Share Recommendation Modal
        views::friends::render_share_modal(self, &ctx);
        views::friends::render_quick_recommend_modal(self, &ctx);

        // Animated Burger Menu Drawer Overlay
        self.render_burger_menu_overlay(&ctx);

        // Prominent Launch Modals (GitHub Update & Admin Broadcast)
        self.render_prominent_startup_modals(&ctx);
    }
}

impl eframe::App for EmaApp {
    fn clear_color(&self, _visuals: &egui::Visuals) -> [f32; 4] {
        let c = theme::canvas_bg();
        egui::Rgba::from(c).to_array()
    }

    fn ui(&mut self, root_ui: &mut egui::Ui, _frame: &mut eframe::Frame) {
        self.render_app_frame(root_ui);
    }

    fn on_exit(&mut self, _gl: Option<&eframe::glow::Context>) {
        self.watch_party_engine.detach_and_leave_room(true);
        if let (Some(user), Some(pin_hash), Some(base_url)) = (
            self.logged_in_user.as_ref(),
            self.logged_in_pin_hash.as_ref(),
            self.sync_config.normalized_url(),
        ) {
            let _ = sync_profile_bidirectional(&base_url, &user.id, pin_hash, 4);
        }
    }
}

impl EmaApp {
    fn render_mini_player_bar(&mut self, root_ui: &mut egui::Ui, ctx: &egui::Context) {
        let lang = self.lang();
        let Some(session) = self.active_session.clone() else {
            return;
        };
        let prev_ep = prev_episode_before(&session.episodes, &session.episode);
        let next_ep = next_episode_after(&session.episodes, &session.episode);

        let top_round = CornerRadius {
            nw: theme::RADIUS_MD,
            ne: theme::RADIUS_MD,
            sw: 0,
            se: 0,
        };
        let mini_frame = if theme::is_liquid_glass() {
            egui::Frame::NONE
                .fill(theme::glass_elevated_fill())
                .corner_radius(top_round)
                .inner_margin(Margin::symmetric(14, 8))
                .stroke(Stroke::new(1.0, theme::glass_border_strong()))
        } else {
            egui::Frame::NONE
                .fill(theme::BG_ELEVATED)
                .corner_radius(top_round)
                .inner_margin(Margin::symmetric(14, 8))
                .stroke(Stroke::new(1.0, theme::BORDER_STRONG))
        };
        egui::Panel::bottom("mini_player_bar")
            .frame(mini_frame)
            .show(root_ui, |ui| {
                let bar_w = ui.available_width();
                let stacked = bar_w < 620.0;
                let draw_title = |ui: &mut egui::Ui, app: &mut EmaApp, max_w: f32| {
                    ui.horizontal(|ui| {
                        if bar_w >= 540.0 {
                            let _ = draw_poster_2_3(
                                ui,
                                &app.posters.textures,
                                &session.anime.anilist_id,
                                &session.anime.title,
                                24.0,
                                None,
                                Sense::hover(),
                            );
                            ui.add_space(6.0);
                        }
                        let title_resp = ui
                            .vertical(|ui| {
                                ui.set_max_width(max_w);
                                ui.add(
                                    egui::Label::new(
                                        RichText::new(shape_for_egui(&session.anime.title))
                                            .size(13.0)
                                            .strong()
                                            .color(theme::TEXT_PRIMARY),
                                    )
                                    .truncate(),
                                );
                                let ep_label = if session.anime.is_movie_display() {
                                    t(lang, "details.full_movie")
                                } else if session.anime.is_series() {
                                    session.episode.clone()
                                } else if lang == crate::i18n::AppLanguage::Arabic {
                                    ui_text(lang, &format!("الحلقة {}", ltr_iso(&session.episode)))
                                } else {
                                    format!("Episode {}", session.episode)
                                };
                                ui.label(
                                    RichText::new(ep_label)
                                        .size(11.5)
                                        .color(theme::accent_hover()),
                                );
                            })
                            .response
                            .interact(Sense::click());
                        let bar_lang = app.lang();
                        views::utility::render_episode_transition_pill(
                            ui,
                            ctx,
                            &mut app.episode_transition_banner,
                            bar_lang,
                        );
                        if title_resp.hovered() {
                            ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
                        }
                        if title_resp.clicked() {
                            app.tab = NavTab::NowPlaying;
                        }
                    });
                };

                let draw_controls = |ui: &mut egui::Ui, app: &mut EmaApp| {
                    if ui
                        .add(theme::secondary_button(icons::X.to_string()))
                        .on_hover_text(t(lang, "common.dismiss"))
                        .clicked()
                    {
                        app.active_session = None;
                    }
                    if ui
                        .add(theme::secondary_button(icon_label(
                            lang,
                            icons::SLIDERS,
                            if lang == crate::i18n::AppLanguage::Arabic {
                                "التحكم"
                            } else {
                                "Controls"
                            },
                        )))
                        .clicked()
                    {
                        app.tab = NavTab::NowPlaying;
                    }
                    if let Some(ref next) = next_ep {
                        let next_lbl = if session.anime.is_series() {
                            format!("{} {next}", icons::SKIP_FORWARD)
                        } else {
                            format!("{} Ep {next}", icons::SKIP_FORWARD)
                        };
                        if ui.add(theme::primary_button(next_lbl)).clicked() {
                            app.trigger_play_episode(
                                session.anime.clone(),
                                next.clone(),
                                session.episodes.clone(),
                                false,
                                ctx.clone(),
                            );
                        }
                    }
                    if ui
                        .add(theme::secondary_button(icons::ARROW_COUNTER_CLOCKWISE.to_string()))
                        .on_hover_text(t(lang, "np.replay"))
                        .clicked()
                    {
                        app.replay_active_session(&session, ctx.clone());
                    }
                    if let Some(ref prev) = prev_ep {
                        let prev_tip = if session.anime.is_series() {
                            format!("Previous ({prev})")
                        } else {
                            format!("Previous (Ep {prev})")
                        };
                        if ui
                            .add(theme::secondary_button(icons::SKIP_BACK.to_string()))
                            .on_hover_text(prev_tip)
                            .clicked()
                        {
                            app.trigger_play_episode(
                                session.anime.clone(),
                                prev.clone(),
                                session.episodes.clone(),
                                false,
                                ctx.clone(),
                            );
                        }
                    }
                };

                if stacked {
                    draw_title(ui, self, (bar_w - 24.0).max(120.0));
                    ui.add_space(4.0);
                    ui.horizontal_wrapped(|ui| draw_controls(ui, self));
                } else {
                    ui.horizontal(|ui| {
                        draw_title(ui, self, (bar_w - 290.0).max(90.0));
                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                            draw_controls(ui, self);
                        });
                    });
                }
            });
    }

    fn poll_bookmark_triggers(&mut self, ctx: &egui::Context) {
        if self.last_bookmark_poll.elapsed() < Duration::from_millis(400) {
            return;
        }
        self.last_bookmark_poll = Instant::now();
        let Some(user) = self.logged_in_user.clone() else {
            return;
        };
        let cache_dir = std::env::var_os("XDG_CACHE_HOME")
            .map(PathBuf::from)
            .or_else(dirs::cache_dir)
            .unwrap_or_else(std::env::temp_dir)
            .join("ani-cli");
        let Ok(entries) = std::fs::read_dir(&cache_dir) else {
            return;
        };
        #[derive(serde::Deserialize)]
        struct TriggerPayload {
            #[serde(default)]
            action: String,
            #[serde(default)]
            anime_id: String,
            #[serde(default)]
            al_id: String,
            #[serde(default)]
            ep_no: String,
            #[serde(default)]
            title: String,
            #[serde(default)]
            timestamp_sec: u64,
            #[serde(default)]
            thumb_path: String,
        }
        for entry in entries.flatten() {
            let p = entry.path();
            let Some(name) = p.file_name().and_then(|n| n.to_str()) else {
                continue;
            };
            if !name.starts_with("bookmark_trigger_") || !name.ends_with(".json") {
                continue;
            }
            let raw = std::fs::read_to_string(&p).ok();
            let _ = std::fs::remove_file(&p);
            let Some(raw_str) = raw else {
                continue;
            };
            let Ok(trig) = serde_json::from_str::<TriggerPayload>(&raw_str) else {
                continue;
            };
            let clean_al = if !trig.al_id.trim().is_empty() {
                trig.al_id.trim().to_string()
            } else {
                extract_anilist_id(&trig.anime_id).to_string()
            };
            let anime_ref = self.library.catalog.get(&clean_al).or_else(|| {
                self.active_session
                    .as_ref()
                    .filter(|s| s.anime.title.eq_ignore_ascii_case(&trig.title))
                    .map(|s| &s.anime)
            });
            let media_type = anime_ref
                .map(|a| {
                    if a.is_movie() {
                        "movie"
                    } else if a.is_series() {
                        "series"
                    } else {
                        "anime"
                    }
                    .to_string()
                })
                .unwrap_or_else(|| {
                    if clean_al.starts_with("mv_") {
                        "movie".to_string()
                    } else if clean_al.starts_with("tv_") {
                        "series".to_string()
                    } else {
                        "anime".to_string()
                    }
                });
            let poster_url = anime_ref.and_then(|a| a.cover_url.clone());
            let thumb_path = (!trig.thumb_path.trim().is_empty()).then(|| PathBuf::from(&trig.thumb_path));
            let title = if trig.title.trim().is_empty() {
                anime_ref.map(|a| a.title.clone()).unwrap_or_else(|| clean_al.clone())
            } else {
                trig.title.clone()
            };
            if trig.action == "note" {
                self.bookmark_modal = Some(BookmarkModalState {
                    editing_id: None,
                    anime_id: trig.anime_id,
                    al_id: clean_al,
                    media_type,
                    title,
                    episode: trig.ep_no,
                    timestamp_sec: trig.timestamp_sec,
                    poster_url,
                    thumb_path,
                    note_input: String::new(),
                });
                ctx.request_repaint();
            } else {
                self.save_timestamp_bookmark_for(
                    &user.id,
                    &clean_al,
                    &media_type,
                    &title,
                    &trig.ep_no,
                    trig.timestamp_sec,
                    poster_url,
                    "",
                    thumb_path.as_deref(),
                );
                ctx.request_repaint();
            }
        }
    }

    pub fn open_bookmark_modal_for_active_session(&mut self) {
        let Some(ref session) = self.active_session else {
            return;
        };
        let al_id = extract_anilist_id(&session.anime.anilist_id).to_string();
        let ts_sec = read_resume_info_in(&resume_dir(), &session.anime.anilist_id, &session.episode)
            .map(|r| r.pos_secs.max(0.0) as u64)
            .unwrap_or(0);
        let media_type = if session.anime.is_movie() {
            "movie"
        } else if session.anime.is_series() {
            "series"
        } else {
            "anime"
        }
        .to_string();
        self.bookmark_modal = Some(BookmarkModalState {
            editing_id: None,
            anime_id: session.anime.anime_id.clone(),
            al_id,
            media_type,
            title: session.anime.title.clone(),
            episode: session.episode.clone(),
            timestamp_sec: ts_sec,
            poster_url: session.anime.cover_url.clone(),
            thumb_path: None,
            note_input: String::new(),
        });
    }

    pub fn open_edit_bookmark_modal(&mut self, bm: TimestampBookmark) {
        self.bookmark_modal = Some(BookmarkModalState {
            editing_id: Some(bm.id),
            anime_id: bm.anime_id,
            al_id: bm.media_id,
            media_type: bm.media_type,
            title: bm.title,
            episode: bm.episode_number,
            timestamp_sec: bm.timestamp_sec,
            poster_url: bm.poster_url,
            thumb_path: None,
            note_input: bm.note,
        });
    }

    fn save_timestamp_bookmark_for(
        &mut self,
        user_id: &str,
        al_id: &str,
        media_type: &str,
        title: &str,
        ep_no: &str,
        timestamp_sec: u64,
        poster_url: Option<String>,
        note: &str,
        pending_thumb: Option<&Path>,
    ) {
        let now = unix_now().max(1);
        let nonce = SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.as_millis() % 10_000)
            .unwrap_or(0);
        let id = format!("bm_{now}_{nonce}");
        let media_id = if al_id.starts_with("al:") || al_id.starts_with("mv_") || al_id.starts_with("tv_") {
            al_id.to_string()
        } else if !al_id.is_empty() {
            format!("al:{al_id}")
        } else {
            title.to_string()
        };
        let ep_label = if media_type == "movie" {
            t_raw(self.lang(), "details.full_movie").to_string()
        } else if media_type == "series" {
            ep_no.to_string()
        } else {
            format!("الحلقة {ep_no}")
        };
        if let Some(src) = pending_thumb {
            if src.is_file() {
                let dst = bookmark_thumb_path(&id);
                if let Some(parent) = dst.parent() {
                    let _ = std::fs::create_dir_all(parent);
                }
                if let Ok(img) = image::open(src) {
                    let resized = img.resize(320, 180, image::imageops::FilterType::Triangle);
                    let _ = resized.to_rgb8().save_with_format(&dst, image::ImageFormat::Jpeg);
                }
                let _ = std::fs::remove_file(src);
            }
        }
        let bm = TimestampBookmark {
            id: id.clone(),
            media_id,
            anime_id: al_id.trim_start_matches("al:").to_string(),
            media_type: media_type.to_string(),
            title: title.to_string(),
            episode_label: ep_label,
            episode_number: ep_no.to_string(),
            timestamp_sec,
            poster_url,
            note: note.trim().to_string(),
            created_at: now,
            updated_at: now,
        };
        if let Ok(_guard) = profile_disk_lock().lock() {
            let mut list = load_bookmarks(user_id);
            list.retain(|x| x.id != bm.id);
            list.insert(0, bm);
            let _ = save_bookmarks(user_id, &list);
            self.bookmarks = list;
        }
        bump_local_mutation_gen();
        self.mark_profile_dirty_and_sync();
        self.set_status(t_raw(self.lang(), "bm.saved_toast").to_string(), false);
    }

    pub fn update_bookmark_note(&mut self, id: &str, new_note: &str) {
        let Some(user_id) = self.logged_in_user.as_ref().map(|u| u.id.clone()) else {
            return;
        };
        let now = unix_now().max(1);
        if let Ok(_guard) = profile_disk_lock().lock() {
            let mut list = load_bookmarks(&user_id);
            for item in &mut list {
                if item.id == id {
                    item.note = new_note.trim().to_string();
                    item.updated_at = now.max(item.updated_at + 1);
                }
            }
            let _ = save_bookmarks(&user_id, &list);
            self.bookmarks = list;
        }
        bump_local_mutation_gen();
        self.mark_profile_dirty_and_sync();
    }

    pub fn delete_bookmark(&mut self, id: &str) {
        let Some(user_id) = self.logged_in_user.as_ref().map(|u| u.id.clone()) else {
            return;
        };
        let now = unix_now().max(1);
        if let Ok(_guard) = profile_disk_lock().lock() {
            let mut list = load_bookmarks(&user_id);
            let prev_ts = list
                .iter()
                .find(|x| x.id == id)
                .map(|x| x.updated_at)
                .unwrap_or(0);
            let del_ts = now.max(prev_ts + 1);
            list.retain(|x| x.id != id);
            let _ = save_bookmarks(&user_id, &list);
            self.bookmarks = list;

            let mut tombs = load_bookmark_tombstones(&user_id);
            let slot = tombs.entry(id.to_string()).or_insert(0);
            *slot = (*slot).max(del_ts);
            let _ = save_bookmark_tombstones(&user_id, &tombs);

            let snap_path = profile_root_dir(&user_id).join("sync-snapshot.json");
            let mut snap = ProfileSyncSnapshot::load_from(&snap_path);
            let sslot = snap.bookmark_tombstones.entry(id.to_string()).or_insert(0);
            *sslot = (*sslot).max(del_ts);
            let _ = snap.save_to(&snap_path);
        }
        let _ = std::fs::remove_file(bookmark_thumb_path(id));
        self.bookmark_thumb_textures.remove(id);
        bump_local_mutation_gen();
        self.mark_profile_dirty_and_sync();
        self.set_status(t_raw(self.lang(), "bm.deleted_toast").to_string(), false);
    }

    pub fn is_episode_watched(&self, anilist_id: &str, ep: &str) -> bool {
        let key = watched_episode_key(anilist_id, ep);
        !key.is_empty()
            && self
                .watched_episodes
                .get(&key)
                .is_some_and(|e| e.watched)
    }

    pub fn watched_episodes_set_for(&self, anilist_id: &str) -> HashSet<String> {
        let clean = normalize_watched_media_id(anilist_id);
        if clean.is_empty() {
            return HashSet::new();
        }
        let prefix = format!("{clean}::");
        self.watched_episodes
            .iter()
            .filter(|(_, entry)| entry.watched)
            .filter_map(|(k, _)| k.strip_prefix(&prefix).map(str::to_string))
            .collect()
    }

    pub fn resume_map_for(&self, anilist_id: &str) -> HashMap<String, ResumeInfo> {
        let clean = normalize_watched_media_id(anilist_id);
        let mut out = self
            .episode_resumes
            .get(&clean)
            .cloned()
            .unwrap_or_default();
        if let Some(h) = self
            .history
            .iter()
            .find(|h| normalize_watched_media_id(&h.anilist_id) == clean)
        {
            if let Some(ref r) = h.resume {
                out.entry(h.ep_no.clone()).or_insert_with(|| r.clone());
            }
        }
        out
    }

    fn known_episodes_for_media(&self, clean_al: &str) -> Vec<String> {
        if let Some(ref sel) = self.selected_anime {
            if normalize_watched_media_id(&sel.anilist_id) == clean_al && !self.episodes.is_empty() {
                return self.episodes.clone();
            }
        }
        if let Some(ref sess) = self.active_session {
            if normalize_watched_media_id(&sess.anime.anilist_id) == clean_al
                && !sess.episodes.is_empty()
            {
                return sess.episodes.clone();
            }
        }
        self.episode_lists_cache
            .iter()
            .find(|(k, _)| normalize_watched_media_id(k) == clean_al)
            .map(|(_, v)| v.clone())
            .unwrap_or_default()
    }

    pub fn mark_episode_watched_with_cascade(
        &mut self,
        anilist_id: &str,
        ep: &str,
        season_eps: &[String],
        ctx: &egui::Context,
    ) {
        let Some(user_id) = self.logged_in_user.as_ref().map(|u| u.id.clone()) else {
            return;
        };
        let clean_al = normalize_watched_media_id(anilist_id);
        let clean_ep = ep.trim();
        if clean_al.is_empty() || clean_ep.is_empty() {
            return;
        }
        let target_key = watched_episode_key(&clean_al, clean_ep);
        let prev_eps = preceding_episodes_in_season(season_eps, clean_ep);
        let now = unix_now().max(1);
        let mut changed = false;

        if let Ok(_guard) = profile_disk_lock().lock() {
            let root = profile_root_dir(&user_id);
            let mut map = load_watched_episodes(&user_id);
            let mut tombs = load_watched_episode_tombstones(&user_id);

            let prev_tomb = tombs.remove(&target_key).unwrap_or(0);
            let prev_ts = map.get(&target_key).map(|e| e.completed_at).unwrap_or(0);
            let was_cascaded = map.get(&target_key).is_some_and(|e| e.auto_cascaded);
            if prev_ts == 0 || was_cascaded || prev_tomb > 0 {
                let ts = now.max(prev_tomb.saturating_add(1)).max(prev_ts);
                map.insert(
                    target_key.clone(),
                    WatchedEpisodeEntry {
                        watched: true,
                        completed_at: ts,
                        auto_cascaded: false,
                    },
                );
                changed = true;
            }
            if let Some(fname) = remove_resume_file_for_episode(&clean_al, clean_ep) {
                record_resume_file_tombstone_in_locked(&root, &fname, now);
                changed = true;
            }

            // Cascade earlier episodes WITHOUT touching ani-hsts or Watch Stats!
            for prev_ep in prev_eps {
                let pk = watched_episode_key(&clean_al, &prev_ep);
                if pk.is_empty() || map.get(&pk).is_some_and(|e| e.watched) {
                    continue;
                }
                let ptomb = tombs.remove(&pk).unwrap_or(0);
                let ts = now.max(ptomb.saturating_add(1));
                map.insert(
                    pk,
                    WatchedEpisodeEntry {
                        watched: true,
                        completed_at: ts,
                        auto_cascaded: true,
                    },
                );
                if let Some(fname) = remove_resume_file_for_episode(&clean_al, &prev_ep) {
                    record_resume_file_tombstone_in_locked(&root, &fname, now);
                }
                changed = true;
            }

            if changed {
                let _ = save_watched_episodes(&user_id, &map);
                let _ = save_watched_episode_tombstones(&user_id, &tombs);
                let snap_path = root.join("sync-snapshot.json");
                let mut snap = ProfileSyncSnapshot::load_from(&snap_path);
                snap.watched_episode_tombstones = tombs;
                let _ = snap.save_to(&snap_path);
                self.watched_episodes = map;
                self.episode_resumes = load_all_resumes_by_anime();
                touch_profile_local_update_locked(&user_id);
            }
        }

        if changed {
            bump_local_mutation_gen();
            self.schedule_debounced_sync(ctx);
        }
    }

    pub fn set_episodes_watched_manual(
        &mut self,
        anilist_id: &str,
        eps: &[String],
        watched: bool,
        ctx: &egui::Context,
    ) {
        let Some(user_id) = self.logged_in_user.as_ref().map(|u| u.id.clone()) else {
            return;
        };
        let clean_al = normalize_watched_media_id(anilist_id);
        if clean_al.is_empty() || eps.is_empty() {
            return;
        }
        let now = unix_now().max(1);
        let mut changed = false;

        if let Ok(_guard) = profile_disk_lock().lock() {
            let root = profile_root_dir(&user_id);
            let mut map = load_watched_episodes(&user_id);
            let mut tombs = load_watched_episode_tombstones(&user_id);

            for ep in eps {
                let clean_ep = ep.trim();
                let key = watched_episode_key(&clean_al, clean_ep);
                if key.is_empty() {
                    continue;
                }
                if watched {
                    let prev_tomb = tombs.remove(&key).unwrap_or(0);
                    let prev_ts = map.get(&key).map(|e| e.completed_at).unwrap_or(0);
                    let ts = now.max(prev_tomb.saturating_add(1)).max(prev_ts);
                    map.insert(
                        key,
                        WatchedEpisodeEntry {
                            watched: true,
                            completed_at: ts,
                            auto_cascaded: false,
                        },
                    );
                    if let Some(fname) = remove_resume_file_for_episode(&clean_al, clean_ep) {
                        record_resume_file_tombstone_in_locked(&root, &fname, ts);
                    }
                    changed = true;
                } else {
                    let prev_ts = map.remove(&key).map(|e| e.completed_at).unwrap_or(0);
                    let prev_tomb = tombs.get(&key).copied().unwrap_or(0);
                    let del_ts = now
                        .max(prev_ts.saturating_add(1))
                        .max(prev_tomb.saturating_add(1));
                    tombs.insert(key, del_ts);
                    changed = true;
                }
            }

            if changed {
                let _ = save_watched_episodes(&user_id, &map);
                let _ = save_watched_episode_tombstones(&user_id, &tombs);
                let snap_path = root.join("sync-snapshot.json");
                let mut snap = ProfileSyncSnapshot::load_from(&snap_path);
                snap.watched_episode_tombstones = tombs;
                let _ = snap.save_to(&snap_path);
                self.watched_episodes = map;
                self.episode_resumes = load_all_resumes_by_anime();
                touch_profile_local_update_locked(&user_id);
            }
        }

        if changed {
            bump_local_mutation_gen();
            self.schedule_debounced_sync(ctx);
        }
    }

    pub fn mark_all_previous_watched(
        &mut self,
        anilist_id: &str,
        target_ep: &str,
        season_eps: &[String],
        ctx: &egui::Context,
    ) {
        let prev_eps = preceding_episodes_in_season(season_eps, target_ep);
        if prev_eps.is_empty() {
            return;
        }
        let unwatched_prev: Vec<String> = prev_eps
            .into_iter()
            .filter(|ep| !self.is_episode_watched(anilist_id, ep))
            .collect();
        if unwatched_prev.is_empty() {
            return;
        }
        self.set_episodes_watched_manual(anilist_id, &unwatched_prev, true, ctx);
    }

    fn poll_watched_episode_events(&mut self, ctx: &egui::Context) {
        if self.last_watched_event_poll.elapsed() < Duration::from_millis(500) {
            return;
        }
        self.last_watched_event_poll = Instant::now();
        if self.logged_in_user.is_none() {
            return;
        }
        let base_dir = std::env::var_os("XDG_CACHE_HOME")
            .map(PathBuf::from)
            .or_else(dirs::cache_dir)
            .unwrap_or_else(std::env::temp_dir)
            .join("ani-cli");
        let events_path = base_dir.join("ep_watched_events.tsv");
        if !events_path.is_file() {
            return;
        }
        let processing_path = base_dir.join("ep_watched_events.processing");
        if std::fs::rename(&events_path, &processing_path).is_err() {
            return;
        }
        let raw = std::fs::read_to_string(&processing_path).unwrap_or_default();
        let _ = std::fs::remove_file(&processing_path);
        for line in raw.lines() {
            let trimmed = line.trim();
            if trimmed.is_empty() {
                continue;
            }
            let key_part = trimmed.split('\t').next().unwrap_or("").trim();
            if key_part.is_empty() {
                continue;
            }
            if let Some((media_id, ep_no)) = parse_resume_filename_key(&format!("{key_part}.conf")) {
                let clean_al = normalize_watched_media_id(&media_id);
                if clean_al.is_empty() || ep_no.trim().is_empty() {
                    continue;
                }
                let season_eps = self.known_episodes_for_media(&clean_al);
                self.mark_episode_watched_with_cascade(&clean_al, &ep_no, &season_eps, ctx);
            }
        }
    }

    pub fn play_bookmark(&mut self, bm: TimestampBookmark, ctx: egui::Context) {
        let lookup_id = if !bm.anime_id.is_empty() {
            bm.anime_id.clone()
        } else {
            bm.media_id.trim_start_matches("al:").to_string()
        };
        let kind = match bm.media_type.as_str() {
            "movie" => MediaKind::Movie,
            "series" | "tv_series" => MediaKind::Series,
            _ => MediaKind::Anime,
        };
        let anime = self
            .library
            .catalog
            .get(&lookup_id)
            .or_else(|| self.library.catalog.get(&bm.media_id))
            .cloned()
            .unwrap_or_else(|| AnimeSearchResult {
                anime_id: if kind.is_cinema() {
                    lookup_id.clone()
                } else {
                    format!("{lookup_id}::")
                },
                anilist_id: lookup_id.clone(),
                miruro_id: String::new(),
                mal_id: String::new(),
                title: bm.title.clone(),
                english_title: None,
                romaji_title: None,
                format: None,
                cover_url: bm.poster_url.clone(),
                banner_url: None,
                score: None,
                total_episodes: None,
                season_year: None,
                genres: Vec::new(),
                description: None,
                media_kind: kind,
                imdb_id: lookup_id
                    .strip_prefix("mv_")
                    .or_else(|| lookup_id.strip_prefix("tv_"))
                    .filter(|s| s.starts_with("tt"))
                    .map(str::to_string),
                tmdb_id: None,
            });
        let ep = if !bm.episode_number.is_empty() {
            bm.episode_number.clone()
        } else if !bm.episode_label.is_empty() {
            bm.episode_label.clone()
        } else {
            "1".to_string()
        };
        let eps = self
            .episode_lists_cache
            .get(&anime.anilist_id)
            .cloned()
            .unwrap_or_else(|| vec![ep.clone()]);
        self.trigger_play_episode_with_start(
            anime,
            ep,
            eps,
            false,
            Some(bm.timestamp_sec as f64),
            ctx,
        );
    }

    fn render_bookmark_modal(&mut self, ctx: &egui::Context) {
        let Some(mut modal) = self.bookmark_modal.clone() else {
            return;
        };
        let lang = self.lang();
        if ctx.input(|i| i.key_pressed(egui::Key::Escape)) {
            if let Some(ref tp) = modal.thumb_path {
                let _ = std::fs::remove_file(tp);
            }
            self.bookmark_modal = None;
            return;
        }
        let screen_rect = ctx.input(|i| i.content_rect());
        egui::Area::new(egui::Id::new("bookmark_modal_backdrop"))
            .order(egui::Order::Foreground)
            .fixed_pos(screen_rect.min)
            .show(ctx, |ui| {
                let (rect, resp) = ui.allocate_exact_size(screen_rect.size(), Sense::click());
                ui.painter().rect_filled(
                    rect,
                    CornerRadius::ZERO,
                    Color32::from_rgba_unmultiplied(6, 8, 12, 185),
                );
                if resp.clicked() {
                    if let Some(ref tp) = modal.thumb_path {
                        let _ = std::fs::remove_file(tp);
                    }
                    self.bookmark_modal = None;
                }
            });
        if self.bookmark_modal.is_none() {
            return;
        }

        let modal_w = (screen_rect.width() - 32.0).clamp(280.0, 420.0);
        let max_body_h = (screen_rect.height() * 0.68).max(160.0);
        let mut do_save = false;
        let mut do_cancel = false;
        let ts_m = modal.timestamp_sec / 60;
        let ts_s = modal.timestamp_sec % 60;
        let ts_h = ts_m / 60;
        let ts_str = if ts_h > 0 {
            format!("{ts_h}:{:02}:{ts_s:02}", ts_m % 60)
        } else {
            format!("{:02}:{ts_s:02}", ts_m)
        };

        egui::Window::new("Bookmark Moment")
            .id(egui::Id::new("bookmark_quick_save_window"))
            .order(egui::Order::Tooltip)
            .collapsible(false)
            .resizable(false)
            .title_bar(false)
            .anchor(egui::Align2::CENTER_CENTER, Vec2::ZERO)
            .min_width(modal_w)
            .max_width(modal_w)
            .frame(theme::modal_frame())
            .show(ctx, |ui| {
                ui.set_width((modal_w - 36.0).max(220.0));
                ui.horizontal(|ui| {
                    let hdr = if modal.editing_id.is_some() {
                        t(lang, "bm.edit_note")
                    } else {
                        t(lang, "bm.save_moment")
                    };
                    ui.label(
                        RichText::new(hdr)
                            .size(16.0)
                            .strong()
                            .color(theme::TEXT_PRIMARY),
                    );
                    theme::pill_badge(ui, &ts_str, theme::on_accent(), theme::accent());
                    ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                        if ui.add(theme::secondary_button(icons::X.to_string())).clicked() {
                            do_cancel = true;
                        }
                    });
                });
                ui.add_space(6.0);
                ui.separator();
                ui.add_space(6.0);
                egui::ScrollArea::vertical()
                    .id_salt("bookmark_modal_scroll")
                    .max_height(max_body_h)
                    .show(ui, |ui| {
                        ui.label(
                            RichText::new(format!("{} · {}", shape_for_egui(&modal.title), shape_for_egui(&modal.episode)))
                                .size(12.5)
                                .color(theme::TEXT_SECONDARY),
                        );
                        ui.add_space(6.0);
                        ui.add(
                            egui::TextEdit::multiline(&mut modal.note_input)
                                .desired_rows(2)
                                .desired_width(f32::INFINITY)
                                .hint_text(t(lang, "bm.note_hint")),
                        );
                        ui.add_space(10.0);
                        ui.horizontal(|ui| {
                            if ui
                                .add(theme::secondary_button(t(lang, "bm.cancel")).min_size(Vec2::new(90.0, 32.0)))
                                .clicked()
                            {
                                do_cancel = true;
                            }
                            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                if ui
                                    .add(theme::primary_button(t(lang, "bm.save")).min_size(Vec2::new(110.0, 32.0)))
                                    .clicked()
                                {
                                    do_save = true;
                                }
                            });
                        });
                    });
                theme::paint_glass_modal_rim(
                    ui.painter(),
                    ui.min_rect().expand(16.0),
                    theme::RADIUS_LG as f32,
                );
            });

        if do_cancel {
            if let Some(ref tp) = modal.thumb_path {
                let _ = std::fs::remove_file(tp);
            }
            self.bookmark_modal = None;
        } else if do_save {
            if let Some(edit_id) = modal.editing_id {
                self.update_bookmark_note(&edit_id, &modal.note_input);
            } else if let Some(user_id) = self.logged_in_user.as_ref().map(|u| u.id.clone()) {
                let clean_al = modal.al_id.trim_start_matches("al:").to_string();
                self.save_timestamp_bookmark_for(
                    &user_id,
                    &clean_al,
                    &modal.media_type,
                    &modal.title,
                    &modal.episode,
                    modal.timestamp_sec,
                    modal.poster_url,
                    &modal.note_input,
                    modal.thumb_path.as_deref(),
                );
            }
            self.bookmark_modal = None;
        } else {
            self.bookmark_modal = Some(modal);
        }
    }

    fn render_remove_history_modal(&mut self, ctx: &egui::Context) {
        let Some((al_id, title)) = self.pending_remove_history.clone() else {
            return;
        };
        if ctx.input(|i| i.key_pressed(egui::Key::Escape)) {
            self.pending_remove_history = None;
            return;
        }

        let screen_rect = ctx.input(|i| i.content_rect());
        egui::Area::new(egui::Id::new("remove_history_backdrop"))
            .order(egui::Order::Foreground)
            .fixed_pos(screen_rect.min)
            .show(ctx, |ui| {
                let (rect, resp) = ui.allocate_exact_size(screen_rect.size(), Sense::click());
                ui.painter().rect_filled(
                    rect,
                    CornerRadius::ZERO,
                    Color32::from_rgba_unmultiplied(6, 8, 12, 185),
                );
                if resp.clicked() {
                    self.pending_remove_history = None;
                }
            });

        let modal_w = (screen_rect.width() - 32.0).clamp(260.0, 400.0);
        let modal_resp = egui::Window::new("Confirm Removal")
            .id(egui::Id::new("remove_history_confirm_window"))
            .order(egui::Order::Tooltip)
            .collapsible(false)
            .resizable(false)
            .title_bar(false)
            .anchor(egui::Align2::CENTER_CENTER, Vec2::ZERO)
            .min_width(modal_w)
            .max_width(modal_w)
            .frame(theme::modal_frame())
            .show(ctx, |ui| {
                ui.set_width((modal_w - 36.0).max(220.0));
                let rem_title = if self.is_rtl() {
                    self.txt("إزالة من متابعة المشاهدة؟")
                } else {
                    "Remove from Continue Watching?".to_string()
                };
                let rem_body = if self.is_rtl() {
                    self.txt(&format!(
                        "هل تريد إزالة {} وحذف موضع التوقف المحفوظ؟ سيستمر تتبع الحلقات الجديدة.",
                        ltr_iso(&title)
                    ))
                } else {
                    format!(
                        "Remove \"{}\" from Continue Watching and clear its saved resume position? Latest Episodes news for this anime will stay tracked.",
                        shape_for_egui(&title)
                    )
                };
                ui.label(
                    RichText::new(rem_title)
                        .size(16.5)
                        .strong()
                        .color(theme::TEXT_PRIMARY),
                );
                ui.add_space(6.0);
                ui.label(
                    RichText::new(rem_body)
                        .size(13.0)
                        .color(theme::TEXT_SECONDARY),
                );
                ui.add_space(16.0);
                ui.horizontal(|ui| {
                    ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                        if ui
                            .add(theme::primary_button(icon_label(
                                self.lang(),
                                icons::TRASH,
                                t_raw(self.lang(), "common.remove"),
                            )))
                            .clicked()
                        {
                            self.pending_remove_history = None;
                            self.remove_history_item(&al_id, &title, ctx);
                        }
                        if ui.add(theme::secondary_button(self.tr("common.cancel"))).clicked() {
                            self.pending_remove_history = None;
                        }
                    });
                });
            });
        if let Some(resp) = modal_resp {
            crate::liquid_glass::paint_liquid_glass_panel(
                &ctx.layer_painter(resp.response.layer_id),
                ctx,
                resp.response.rect,
                theme::RADIUS_LG as f32,
                crate::liquid_glass::LiquidGlassTier::OpticalFloating,
                false,
            );
        }
    }

    fn render_download_quality_modal(&mut self, ctx: &egui::Context) {
        let Some(mut prompt) = self.download_prompt.take() else {
            return;
        };
        if ctx.input(|i| i.key_pressed(egui::Key::Escape)) {
            return;
        }

        let screen_rect = ctx.input(|i| i.content_rect());
        let mut close_modal = false;
        let mut start_download = false;

        egui::Area::new(egui::Id::new("dl_quality_backdrop"))
            .order(egui::Order::Foreground)
            .fixed_pos(screen_rect.min)
            .show(ctx, |ui| {
                let (rect, resp) = ui.allocate_exact_size(screen_rect.size(), Sense::click());
                ui.painter().rect_filled(
                    rect,
                    CornerRadius::ZERO,
                    Color32::from_rgba_unmultiplied(6, 8, 12, 185),
                );
                if resp.clicked() {
                    close_modal = true;
                }
            });

        let is_batch = prompt.episodes.len() > 1;
        let lang = self.lang();
        let rtl = self.is_rtl();
        let modal_w = (screen_rect.width() - 32.0).clamp(300.0, 500.0);
        let max_body_h = (screen_rect.height() * 0.68).max(180.0);

        let dl_modal_resp = egui::Window::new("Download Quality")
            .id(egui::Id::new("dl_quality_modal_window"))
            .order(egui::Order::Tooltip)
            .collapsible(false)
            .resizable(false)
            .title_bar(false)
            .anchor(egui::Align2::CENTER_CENTER, Vec2::ZERO)
            .min_width(modal_w)
            .max_width(modal_w)
            .frame(theme::modal_frame())
            .show(ctx, |ui| {
                let title_key = if is_batch {
                    "dl.modal_batch_title"
                } else {
                    "dl.modal_single_title"
                };
                ui.horizontal(|ui| {
                    ui.label(
                        RichText::new(t(lang, title_key))
                            .size(17.0)
                            .strong()
                            .color(theme::TEXT_PRIMARY),
                    );
                    ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                        if ui.add(theme::secondary_button(icons::X.to_string())).clicked() {
                            close_modal = true;
                        }
                    });
                });
                ui.add_space(6.0);
                ui.separator();
                ui.add_space(6.0);
                egui::ScrollArea::vertical()
                    .id_salt("dl_modal_body_scroll")
                    .max_height(max_body_h)
                    .show(ui, |ui| {
                let subtitle = if is_batch {
                    if rtl {
                        ui_text(
                            lang,
                            &format!(
                                "{} · {} حلقات",
                                ltr_iso(&prompt.anime.title),
                                ltr_iso(&prompt.episodes.len().to_string())
                            ),
                        )
                    } else {
                        format!(
                            "{} · {} episodes",
                            prompt.anime.title,
                            prompt.episodes.len()
                        )
                    }
                } else if prompt.anime.is_movie_display() {
                    ui_text(
                        lang,
                        &format!(
                            "{} · {}",
                            ltr_iso(&prompt.anime.title),
                            t_raw(lang, "details.full_movie")
                        ),
                    )
                } else {
                    let ep = &prompt.episodes[0];
                    if prompt.anime.is_series() {
                        ui_text(lang, &format!("{} · {}", ltr_iso(&prompt.anime.title), ltr_iso(ep)))
                    } else if rtl {
                        ui_text(
                            lang,
                            &format!("{} · الحلقة {}", ltr_iso(&prompt.anime.title), ltr_iso(ep)),
                        )
                    } else {
                        format!("{} · Episode {ep}", prompt.anime.title)
                    }
                };
                ui.label(
                    RichText::new(subtitle)
                        .size(13.0)
                        .color(theme::TEXT_SECONDARY),
                );
                ui.add_space(10.0);

                if prompt.probing {
                    ui.horizontal(|ui| {
                        ui.spinner();
                        ui.label(
                            RichText::new(t(lang, "dl.modal_probing"))
                                .size(12.5)
                                .color(theme::TEXT_SECONDARY),
                        );
                    });
                    ui.add_space(8.0);
                } else if let Some(ref err) = prompt.probe_error {
                    ui.label(
                        RichText::new(ui_text(lang, err))
                            .size(12.0)
                            .color(theme::BADGE_WARN),
                    );
                    ui.add_space(6.0);
                }

                ui.label(
                    RichText::new(t(lang, "dl.modal_quality_label"))
                        .size(12.5)
                        .strong()
                        .color(theme::TEXT_PRIMARY),
                );
                ui.add_space(6.0);

                if !is_batch && !prompt.probe_candidates.is_empty() {
                    egui::ScrollArea::vertical()
                        .id_salt("dl_single_cand_scroll")
                        .max_height(220.0)
                        .show(ui, |ui| {
                            for (idx, cand) in prompt.probe_candidates.iter().enumerate() {
                                let selected = prompt.selected_candidate_idx == Some(idx);
                                let size_suffix = match prompt.probe_sizes.get(idx).copied().flatten() {
                                    Some(bytes) => format!(" · ~{}", format_file_size(bytes)),
                                    None if prompt.probe_sizes_pending > 0 => " · ...".to_string(),
                                    None => String::new(),
                                };
                                let lbl = format!(
                                    "{} · {} · {}{}{}",
                                    cand.quality,
                                    cand.server,
                                    cand.subtitle.badge_label(),
                                    if cand.is_hls { " · HLS" } else { " · MP4" },
                                    size_suffix
                                );
                                let btn = if selected {
                                    theme::primary_button(lbl)
                                        .truncate()
                                        .min_size(Vec2::new(modal_w - 36.0, 32.0))
                                } else {
                                    theme::secondary_button(lbl)
                                        .truncate()
                                        .min_size(Vec2::new(modal_w - 36.0, 32.0))
                                };
                                if ui.add(btn).clicked() {
                                    prompt.selected_candidate_idx = Some(idx);
                                    prompt.selected_quality = cand.quality.clone();
                                }
                                ui.add_space(4.0);
                            }
                        });
                } else {
                    ui.horizontal_wrapped(|ui| {
                        ui.spacing_mut().item_spacing = Vec2::new(8.0, 8.0);
                        for q in &prompt.available_qualities {
                            let selected = prompt.selected_quality.eq_ignore_ascii_case(q);
                            let base_label = if q == "best" {
                                t_raw(lang, "dl.modal_fallback_best").to_string()
                            } else if q == "worst" {
                                t_raw(lang, "dl.modal_fallback_worst").to_string()
                            } else {
                                q.clone()
                            };
                            let matched_size = select_closest_quality_index(&prompt.probe_candidates, q)
                                .and_then(|ci| prompt.probe_sizes.get(ci).copied().flatten());
                            let raw_label = match matched_size {
                                Some(bytes) => {
                                    format!("{base_label} · ~{}", ltr_iso(&format_file_size(bytes)))
                                }
                                None => base_label,
                            };
                            let btn = if selected {
                                theme::primary_button(ui_text(lang, &raw_label))
                                    .min_size(Vec2::new(84.0, 32.0))
                            } else {
                                theme::secondary_button(ui_text(lang, &raw_label))
                                    .min_size(Vec2::new(84.0, 32.0))
                            };
                            if ui.add(btn).clicked() {
                                prompt.selected_quality = q.clone();
                                prompt.selected_candidate_idx = None;
                            }
                        }
                    });
                }

                // Full episode size preview before starting download
                let selected_size_opt = if !is_batch {
                    prompt
                        .selected_candidate_idx
                        .and_then(|ci| prompt.probe_sizes.get(ci).copied().flatten())
                        .or_else(|| {
                            select_closest_quality_index(
                                &prompt.probe_candidates,
                                &prompt.selected_quality,
                            )
                            .and_then(|ci| prompt.probe_sizes.get(ci).copied().flatten())
                        })
                } else {
                    select_closest_quality_index(&prompt.probe_candidates, &prompt.selected_quality)
                        .and_then(|ci| prompt.probe_sizes.get(ci).copied().flatten())
                };
                if !prompt.probing && !prompt.probe_candidates.is_empty() {
                    ui.add_space(8.0);
                    ui.horizontal(|ui| {
                        if let Some(per_ep_bytes) = selected_size_opt {
                            let summary = if is_batch {
                                let est_total = per_ep_bytes.saturating_mul(prompt.episodes.len() as u64);
                                format!(
                                    "{} ~{} {} · ~{} {}",
                                    t_raw(lang, "dl.modal_estimated_size"),
                                    ltr_iso(&format_file_size(per_ep_bytes)),
                                    t_raw(lang, "dl.modal_per_ep"),
                                    ltr_iso(&format_file_size(est_total)),
                                    t_raw(lang, "dl.modal_total_batch"),
                                )
                            } else {
                                format!(
                                    "{} ~{}",
                                    t_raw(lang, "dl.modal_estimated_size"),
                                    ltr_iso(&format_file_size(per_ep_bytes)),
                                )
                            };
                            ui.label(
                                RichText::new(ui_text(lang, &summary))
                                    .size(12.5)
                                    .strong()
                                    .color(theme::BADGE_ARABIC),
                            );
                        } else if prompt.probe_sizes_pending > 0 {
                            ui.spinner();
                            let probing_txt = if prompt.anime.is_movie_display() {
                                if rtl {
                                    ui_text(lang, "جاري حساب حجم الفيلم...")
                                } else {
                                    "Checking full movie sizes...".to_string()
                                }
                            } else {
                                t(lang, "dl.modal_size_probing")
                            };
                            ui.label(
                                RichText::new(probing_txt)
                                    .size(12.0)
                                    .color(theme::TEXT_SECONDARY),
                            );
                        } else {
                            ui.label(
                                RichText::new(format!(
                                    "{} {}",
                                    t_raw(lang, "dl.modal_estimated_size"),
                                    t_raw(lang, "dl.modal_size_unknown")
                                ))
                                .size(12.0)
                                .color(theme::TEXT_MUTED),
                            );
                        }
                    });
                }

                if is_batch {
                    ui.add_space(8.0);
                    ui.label(
                        RichText::new(t(lang, "dl.modal_batch_hint"))
                            .size(11.5)
                            .color(theme::TEXT_MUTED),
                    );
                }

                ui.add_space(14.0);
                ui.horizontal(|ui| {
                    ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                        let start_txt = if is_batch {
                            if rtl {
                                ui_text(
                                    lang,
                                    &format!(
                                        "{} ({})",
                                        t_raw(lang, "dl.modal_start"),
                                        ltr_iso(&prompt.episodes.len().to_string())
                                    ),
                                )
                            } else {
                                format!("{} ({})", t_raw(lang, "dl.modal_start"), prompt.episodes.len())
                            }
                        } else {
                            t(lang, "dl.modal_start")
                        };
                        if ui
                            .add(theme::primary_button(format!(
                                "{} {start_txt}",
                                icons::DOWNLOAD_SIMPLE
                            )))
                            .clicked()
                        {
                            start_download = true;
                        }
                        if ui.add(theme::secondary_button(t(lang, "common.cancel"))).clicked() {
                            close_modal = true;
                        }
                    });
                });
                    });
            });
        if let Some(resp) = dl_modal_resp {
            crate::liquid_glass::paint_liquid_glass_panel(
                &ctx.layer_painter(resp.response.layer_id),
                ctx,
                resp.response.rect,
                theme::RADIUS_LG as f32,
                crate::liquid_glass::LiquidGlassTier::OpticalFloating,
                false,
            );
        }

        if start_download {
            let pre_probed = if !is_batch && !prompt.probe_candidates.is_empty() {
                Some((
                    prompt.probe_candidates,
                    prompt.probe_sizes,
                    prompt.selected_candidate_idx,
                ))
            } else {
                None
            };
            self.enqueue_download_batch_with_quality(
                prompt.anime,
                prompt.episodes,
                prompt.selected_quality,
                pre_probed,
                ctx.clone(),
            );
        } else if !close_modal {
            self.download_prompt = Some(prompt);
        }
    }

    fn render_burger_menu_overlay(&mut self, ctx: &egui::Context) {
        if self.burger_menu_open && ctx.input(|i| i.key_pressed(egui::Key::Escape)) {
            self.burger_menu_open = false;
            ctx.request_repaint();
        }

        const OPEN_DUR: f32 = 0.28;
        const CLOSE_DUR: f32 = 0.20;
        let target = if self.burger_menu_open { 1.0 } else { 0.0 };
        let dt = ctx.input(|i| i.stable_dt).clamp(0.001, 0.05);
        if self.burger_menu_open {
            self.burger_menu_anim = (self.burger_menu_anim + dt / OPEN_DUR).min(1.0);
        } else {
            self.burger_menu_anim = (self.burger_menu_anim - dt / CLOSE_DUR).max(0.0);
        }
        if (target - self.burger_menu_anim).abs() > 0.001 {
            ctx.request_repaint();
        } else {
            self.burger_menu_anim = target;
        }

        let t_anim = self.burger_menu_anim.clamp(0.0, 1.0);
        if t_anim <= 0.004 {
            return;
        }

        let screen_rect = ctx.input(|i| i.content_rect());
        let lang = self.lang();
        let rtl = self.is_rtl();
        let glass_on = theme::is_liquid_glass();
        let (pos_eased, fade_eased) = if self.burger_menu_open {
            let pos = (0.72 * theme::ease_out_cubic(t_anim) + 0.28 * theme::ease_out_back(t_anim))
                .clamp(0.0, 1.03);
            let fade = theme::ease_out_cubic((t_anim * 1.35).min(1.0));
            (pos, fade)
        } else {
            (
                theme::ease_in_out_cubic(t_anim),
                theme::ease_out_cubic(t_anim),
            )
        };

        let mut close_menu = false;
        egui::Area::new(egui::Id::new("burger_menu_scrim"))
            .order(egui::Order::Foreground)
            .fixed_pos(screen_rect.min)
            .show(ctx, |ui| {
                let (rect, resp) = ui.allocate_exact_size(screen_rect.size(), Sense::click());
                ui.painter().rect_filled(
                    rect,
                    CornerRadius::ZERO,
                    Color32::from_rgba_unmultiplied(6, 8, 14, (140.0 * fade_eased).round() as u8),
                );
                if resp.clicked() {
                    close_menu = true;
                }
            });

        let drawer_w = 276.0_f32.min((screen_rect.width() - 24.0).max(200.0));
        let slide_offset = (1.0 - pos_eased) * (drawer_w * 0.55);
        let y_offset = (1.0 - pos_eased) * -12.0;
        let top_y = screen_rect.top() + 56.0 + y_offset;
        let anchor_x = if rtl {
            screen_rect.left() + 14.0 - slide_offset
        } else {
            screen_rect.right() - drawer_w - 14.0 + slide_offset
        };

        let mut nav_target: Option<NavTab> = None;
        let mut do_toggle_lang = false;
        let mut do_sync = false;
        let mut do_logout = false;

        let drawer_resp = egui::Area::new(egui::Id::new("burger_menu_drawer"))
            .order(egui::Order::Tooltip)
            .fixed_pos(egui::pos2(anchor_x, top_y))
            .show(ctx, |ui| {
                ui.multiply_opacity(fade_eased.clamp(0.0, 1.0));
                let drawer_fill = if glass_on {
                    let ac = theme::accent();
                    Color32::from_rgba_unmultiplied(
                        ((15.0 * 0.88) + (ac.r() as f32 * 0.12)).round() as u8,
                        ((19.0 * 0.88) + (ac.g() as f32 * 0.12)).round() as u8,
                        ((31.0 * 0.88) + (ac.b() as f32 * 0.12)).round() as u8,
                        228,
                    )
                } else {
                    theme::BG_ELEVATED
                };
                let drawer_stroke = if glass_on {
                    Stroke::new(1.2, theme::glass_border_strong())
                } else {
                    Stroke::new(1.0, theme::BORDER_STRONG)
                };
                let _frame_out = theme::modal_frame()
                    .fill(drawer_fill)
                    .stroke(drawer_stroke)
                    .inner_margin(Margin::same(14))
                    .show(ui, |ui| {
                        ui.set_width((drawer_w - 28.0).max(170.0));

                        theme::header_row_dir(
                            ui,
                            rtl,
                            |ui| {
                                ui.horizontal(|ui| {
                                    theme::draw_ema_brand_logo(ui, self.settings.theme, 26.0);
                                    ui.add_space(6.0);
                                    ui.vertical(|ui| {
                                        ui.label(
                                            RichText::new("E-MA")
                                                .size(14.5)
                                                .strong()
                                                .color(theme::TEXT_PRIMARY),
                                        );
                                        if let Some(ref prof) = self.logged_in_user {
                                            ui.label(
                                                RichText::new(shape_for_egui(&prof.name))
                                                    .size(11.5)
                                                    .color(theme::TEXT_SECONDARY),
                                            );
                                        }
                                    });
                                });
                            },
                            |ui| {
                                if ui
                                    .add(theme::secondary_button(icons::X.to_string()))
                                    .clicked()
                                {
                                    close_menu = true;
                                }
                            },
                        );

                        ui.add_space(8.0);
                        ui.separator();
                        ui.add_space(8.0);

                        let mut items: Vec<(Option<NavTab>, &str, String, usize)> = vec![
                            (
                                Some(NavTab::Profile),
                                icons::USER_CIRCLE,
                                self.tr("nav.profile"),
                                0,
                            ),
                            (
                                Some(NavTab::Collections),
                                icons::BOOKMARK_SIMPLE,
                                self.tr("nav.collections"),
                                0,
                            ),
                            (
                                Some(NavTab::Downloads),
                                icons::DOWNLOAD_SIMPLE,
                                self.tr("nav.downloads"),
                                0,
                            ),
                        ];
                        if self.sync_config.normalized_url().is_some() {
                            items.push((
                                Some(NavTab::Friends),
                                icons::TRAY,
                                self.tr("nav.friends"),
                                self.unread_recommendations_count
                                    + self.pending_friend_requests_count
                                    + self.pending_watch_invites_count,
                            ));
                        }
                        if self.is_admin_logged_in() {
                            items.push((
                                Some(NavTab::Users),
                                icons::USERS_THREE,
                                self.tr("nav.users"),
                                0,
                            ));
                        }
                        // Themes & Appearance lives inside Settings (Profile renamed to Settings)
                        items.push((
                            Some(NavTab::Settings),
                            icons::GEAR,
                            self.tr("nav.settings"),
                            0,
                        ));

                        let cascade_for = |idx: usize| -> f32 {
                            if !self.burger_menu_open {
                                return fade_eased;
                            }
                            let delay = (idx as f32 * 0.05).min(0.30);
                            let local = ((t_anim - delay) / (1.0 - delay).max(0.20)).clamp(0.0, 1.0);
                            theme::ease_out_cubic(local)
                        };

                        let mut row_idx = 0usize;
                        for (tab_opt, icon, lbl, badge) in items {
                            let is_active = tab_opt.is_some_and(|tb| tb == self.tab);
                            let full_lbl = if badge > 0 {
                                format!("{lbl} ({badge})")
                            } else {
                                lbl
                            };
                            let btn_lbl = icon_label(lang, icon, &full_lbl);
                            let resp = draw_burger_menu_row(
                                ui,
                                "nav_row",
                                row_idx,
                                btn_lbl,
                                if is_active {
                                    theme::on_accent()
                                } else {
                                    theme::TEXT_PRIMARY
                                },
                                theme::accent(),
                                is_active,
                                glass_on,
                                rtl,
                                34.0,
                                13.5,
                                true,
                                cascade_for(row_idx),
                            );
                            row_idx += 1;
                            if resp.clicked() {
                                nav_target = tab_opt;
                                close_menu = true;
                            }
                        }

                        ui.add_space(6.0);
                        ui.separator();
                        ui.add_space(6.0);

                        let lang_lbl = if rtl {
                            "English".to_string()
                        } else {
                            ui_text(AppLanguage::Arabic, "العربية")
                        };
                        let lang_resp = draw_burger_menu_row(
                            ui,
                            "lang_row",
                            row_idx,
                            format!("{}  {lang_lbl}", icons::TRANSLATE),
                            theme::TEXT_PRIMARY,
                            theme::accent(),
                            false,
                            glass_on,
                            rtl,
                            32.0,
                            13.0,
                            false,
                            cascade_for(row_idx),
                        );
                        row_idx += 1;
                        if lang_resp.clicked() {
                            do_toggle_lang = true;
                            close_menu = true;
                        }

                        if self.sync_config.normalized_url().is_some() {
                            let sync_lbl = if self.is_any_sync_busy() {
                                icon_label(lang, icons::ARROWS_CLOCKWISE, t_raw(lang, "top.syncing"))
                            } else {
                                icon_label(lang, icons::ARROWS_CLOCKWISE, t_raw(lang, "top.sync"))
                            };
                            let sync_resp = draw_burger_menu_row(
                                ui,
                                "sync_row",
                                row_idx,
                                sync_lbl,
                                theme::BADGE_ARABIC,
                                theme::BADGE_ARABIC,
                                false,
                                glass_on,
                                rtl,
                                32.0,
                                13.0,
                                false,
                                cascade_for(row_idx),
                            );
                            row_idx += 1;
                            if sync_resp.clicked() {
                                do_sync = true;
                                close_menu = true;
                            }
                        }

                        let logout_tint = Color32::from_rgb(252, 165, 165);
                        let logout_resp = draw_burger_menu_row(
                            ui,
                            "logout_row",
                            row_idx,
                            icon_label(
                                lang,
                                icons::SIGN_OUT,
                                t_raw(lang, "top.switch_user"),
                            ),
                            logout_tint,
                            logout_tint,
                            false,
                            glass_on,
                            rtl,
                            32.0,
                            13.0,
                            false,
                            cascade_for(row_idx),
                        );
                        if logout_resp.clicked() {
                            do_logout = true;
                            close_menu = true;
                        }
                    });
            });
        if glass_on {
            let layer_painter = ctx.layer_painter(drawer_resp.response.layer_id);
            let ac = theme::accent();
            theme::draw_radial_glow(
                &layer_painter.with_clip_rect(drawer_resp.response.rect),
                drawer_resp.response.rect.left_top() + Vec2::new(drawer_w * 0.25, 40.0),
                drawer_w * 0.9,
                ac,
                (26.0 * fade_eased).round() as u8,
            );
            theme::paint_glass_sheen_alpha(
                &layer_painter,
                drawer_resp.response.rect,
                theme::RADIUS_LG as f32,
                true,
                fade_eased,
            );
        }

        if let Some(tb) = nav_target {
            if tb == NavTab::Downloads {
                self.refresh_saved_downloads();
            } else if tb == NavTab::Friends {
                self.refresh_social_inbox_async(ctx.clone());
            }
            self.tab = tb;
            self.request_missing_posters(ctx);
        }
        if do_toggle_lang {
            self.toggle_language();
        }
        if do_sync {
            self.sync_active_profile_now(ctx.clone());
        }
        if do_logout {
            self.switch_user_logout(ctx.clone());
        }
        if close_menu {
            self.burger_menu_open = false;
            ctx.request_repaint();
        }
    }
}

#[allow(clippy::too_many_arguments)]
fn draw_burger_menu_row(
    ui: &mut egui::Ui,
    id_salt: &str,
    row_idx: usize,
    label: String,
    text_color: Color32,
    accent_tint: Color32,
    is_active: bool,
    glass_on: bool,
    rtl: bool,
    row_height: f32,
    font_size: f32,
    bold: bool,
    cascade_eased: f32,
) -> egui::Response {
    let row_w = ui.available_width();
    let (base_rect, resp) = ui.allocate_exact_size(Vec2::new(row_w, row_height), Sense::click());
    if resp.hovered() {
        ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
    }

    let c_t = cascade_eased.clamp(0.0, 1.0);
    if c_t <= 0.01 {
        return resp;
    }

    let hover_t = ui.ctx().animate_bool_with_time(
        ui.make_persistent_id(("burger_row_hover", id_salt, row_idx)),
        resp.hovered(),
        0.14,
    );
    let press_t = if resp.is_pointer_button_down_on() { 0.14 } else { 0.0 };

    let slide_x = (1.0 - c_t) * if rtl { -14.0 } else { 14.0 };
    let rect = base_rect.translate(Vec2::new(slide_x, 0.0));
    let radius = CornerRadius::same(theme::RADIUS_SM);
    let painter = ui.painter();

    let scale_alpha = |col: Color32, extra: f32| -> Color32 {
        Color32::from_rgba_unmultiplied(
            col.r(),
            col.g(),
            col.b(),
            ((col.a() as f32) * c_t * extra.clamp(0.0, 1.0)).round() as u8,
        )
    };

    let fill = if is_active {
        let active_col = views::deck::lerp_color(
            theme::accent(),
            theme::accent_hover(),
            (hover_t * 0.45 + press_t).min(1.0),
        );
        scale_alpha(active_col, 1.0)
    } else {
        let idle_fill = if glass_on {
            Color32::from_rgba_unmultiplied(255, 255, 255, 10)
        } else {
            Color32::TRANSPARENT
        };
        let hover_alpha = ((46.0 + press_t * 90.0) * hover_t.max(press_t)).round() as u8;
        let hover_fill = Color32::from_rgba_unmultiplied(
            accent_tint.r(),
            accent_tint.g(),
            accent_tint.b(),
            hover_alpha,
        );
        scale_alpha(views::deck::lerp_color(idle_fill, hover_fill, hover_t.max(press_t)), 1.0)
    };
    if fill.a() > 0 {
        painter.rect_filled(rect, radius, fill);
    }

    let stroke_col = if is_active {
        scale_alpha(theme::accent_hover(), 1.0)
    } else {
        Color32::from_rgba_unmultiplied(
            accent_tint.r(),
            accent_tint.g(),
            accent_tint.b(),
            ((140.0 * hover_t) * c_t).round() as u8,
        )
    };
    if stroke_col.a() > 0 {
        painter.rect_stroke(
            rect,
            radius,
            Stroke::new(1.0, stroke_col),
            egui::StrokeKind::Inside,
        );
    }

    let pip_strength = if is_active { 1.0 } else { hover_t };
    if pip_strength > 0.02 {
        let pip_h = row_height * 0.52 * pip_strength;
        let pip_x = if rtl {
            rect.right() - 6.5
        } else {
            rect.left() + 3.5
        };
        let pip_rect = egui::Rect::from_min_size(
            Pos2::new(pip_x, rect.center().y - pip_h * 0.5),
            Vec2::new(3.0, pip_h),
        );
        let pip_col = if is_active {
            theme::on_accent()
        } else {
            accent_tint
        };
        painter.rect_filled(
            pip_rect,
            CornerRadius::same(2),
            Color32::from_rgba_unmultiplied(
                pip_col.r(),
                pip_col.g(),
                pip_col.b(),
                ((225.0 * pip_strength) * c_t).round() as u8,
            ),
        );
    }

    let fg_base = if is_active {
        text_color
    } else {
        views::deck::lerp_color(text_color, Color32::WHITE, hover_t * 0.35)
    };
    let fg = scale_alpha(fg_base, 1.0);
    let mut rich = RichText::new(label).size(font_size).color(fg);
    if bold {
        rich = rich.strong();
    }
    let avail_text_w = (rect.width() - 28.0).max(40.0);
    let galley = egui::WidgetText::from(rich).into_galley(
        ui,
        Some(egui::TextWrapMode::Truncate),
        avail_text_w,
        egui::FontSelection::Default,
    );
    let nudge = 3.5 * hover_t;
    let text_x = if rtl {
        rect.right() - 14.0 - galley.size().x - nudge
    } else {
        rect.left() + 14.0 + nudge
    };
    let text_y = rect.center().y - galley.size().y * 0.5;
    painter.galley(Pos2::new(text_x, text_y), galley, fg);

    resp
}

fn unified_search(
    query: &str,
    exact_match: bool,
    miruro_base: &str,
    filter: MediaFilter,
) -> Result<(Vec<AnimeSearchResult>, HashMap<String, ItemFilterMeta>), String> {
    let want_anime = matches!(filter, MediaFilter::All | MediaFilter::Anime);
    let want_cinema = matches!(filter, MediaFilter::All | MediaFilter::Movie | MediaFilter::Series);

    let (anime_res, cinema_res) = std::thread::scope(|s| {
        let ha = want_anime.then(|| {
            s.spawn(|| -> anyhow::Result<(Vec<AnimeSearchResult>, HashMap<String, ItemFilterMeta>)> {
                let mut list = miruro_search(query, exact_match, miruro_base)?;
                let ids: Vec<String> = list.iter().map(|a| a.anilist_id.clone()).collect();
                let meta_list = fetch_anilist_metadata_batch(&ids);
                let by_id: HashMap<String, AniListMetadata> = meta_list
                    .into_iter()
                    .map(|m| (m.anilist_id.clone(), m))
                    .collect();
                let mut meta_map = HashMap::new();
                let today = crate::discovery::current_utc_ymd();
                list.retain_mut(|item| {
                    if let Some(meta) = by_id.get(&item.anilist_id) {
                        merge_metadata_into_anime(item, meta);
                        if crate::discovery::is_unreleased_media(
                            meta.status.as_deref(),
                            meta.start_date,
                            item.season_year,
                            item.score.is_some(),
                            today,
                        ) {
                            return false;
                        }
                        meta_map.insert(
                            item.anilist_id.clone(),
                            ItemFilterMeta {
                                status: normalize_media_status(meta.status.as_deref()),
                                popularity: meta.popularity,
                                unreleased: false,
                            },
                        );
                        true
                    } else {
                        !crate::discovery::is_unreleased_media_lenient(
                            None,
                            None,
                            item.season_year,
                            item.score.is_some(),
                            today,
                        )
                    }
                });
                Ok((list, meta_map))
            })
        });
        let hc = want_cinema.then(|| {
            let c_filter = match filter {
                MediaFilter::Movie => MediaFilter::Movie,
                MediaFilter::Series => MediaFilter::Series,
                _ => MediaFilter::All,
            };
            s.spawn(move || cinemeta_search_with_meta(query, c_filter))
        });
        let a = ha.map(|h| {
            h.join()
                .unwrap_or_else(|_| Ok((Vec::new(), HashMap::new())))
        });
        let c = hc.map(|h| {
            h.join()
                .unwrap_or_else(|_| Ok((Vec::new(), HashMap::new())))
        });
        (a, c)
    });

    let mut out = Vec::new();
    let mut meta_map = HashMap::new();
    let mut seen = HashSet::new();
    let ((a_list, a_meta), a_err) = match anime_res {
        Some(Ok(v)) => (v, None),
        Some(Err(e)) => ((Vec::new(), HashMap::new()), Some(e.to_string())),
        None => ((Vec::new(), HashMap::new()), None),
    };
    let ((c_list, c_meta), c_err) = match cinema_res {
        Some(Ok(v)) => (v, None),
        Some(Err(e)) => ((Vec::new(), HashMap::new()), Some(e.to_string())),
        None => ((Vec::new(), HashMap::new()), None),
    };
    meta_map.extend(a_meta);
    meta_map.extend(c_meta);

    if filter == MediaFilter::Anime {
        if let Some(e) = a_err {
            if a_list.is_empty() {
                return Err(e);
            }
        }
        return Ok((a_list, meta_map));
    }
    if matches!(filter, MediaFilter::Movie | MediaFilter::Series) {
        if let Some(e) = c_err {
            if c_list.is_empty() {
                return Err(e);
            }
        }
        return Ok((c_list, meta_map));
    }

    // Interleave anime and cinema results when All is active
    let max_len = a_list.len().max(c_list.len());
    for i in 0..max_len {
        if let Some(item) = c_list.get(i) {
            if seen.insert(item.anilist_id.clone()) {
                out.push(item.clone());
            }
        }
        if let Some(item) = a_list.get(i) {
            if seen.insert(item.anilist_id.clone()) {
                out.push(item.clone());
            }
        }
    }
    Ok((out, meta_map))
}

fn discover_filtered_unified(
    filters: &SearchFilters,
    cursor: DiscoverCursor,
) -> Result<(Vec<AnimeSearchResult>, HashMap<String, ItemFilterMeta>, DiscoverCursor, bool), String> {
    let anime_only_fmt = matches!(
        filters.anime_format,
        crate::discovery::AnimeFormatFilter::Tv
            | crate::discovery::AnimeFormatFilter::Ova
            | crate::discovery::AnimeFormatFilter::Ona
            | crate::discovery::AnimeFormatFilter::Special
    );
    let want_anime = matches!(filters.media_type, MediaFilter::All | MediaFilter::Anime);
    let want_movie = !anime_only_fmt && matches!(filters.media_type, MediaFilter::All | MediaFilter::Movie);
    let want_series = !anime_only_fmt && matches!(filters.media_type, MediaFilter::All | MediaFilter::Series);

    let (anime_res, movie_res, series_res) = std::thread::scope(|s| {
        let ha = want_anime.then(|| {
            s.spawn(|| fetch_anilist_filtered_discover(filters, cursor.anime_page + 1, 50))
        });
        let hm = want_movie.then(|| {
            s.spawn(|| {
                cinemeta_filtered_discover(MediaKind::Movie, filters, cursor.movie_skip)
                    .map_err(|e| e.to_string())
            })
        });
        let hs = want_series.then(|| {
            s.spawn(|| {
                cinemeta_filtered_discover(MediaKind::Series, filters, cursor.series_skip)
                    .map_err(|e| e.to_string())
            })
        });
        let a = ha.map(|h| {
            h.join()
                .unwrap_or_else(|_| Err("Anime discover worker panicked".to_string()))
        });
        let m = hm.map(|h| {
            h.join()
                .unwrap_or_else(|_| Err("Movie discover worker panicked".to_string()))
        });
        let sr = hs.map(|h| {
            h.join()
                .unwrap_or_else(|_| Err("Series discover worker panicked".to_string()))
        });
        (a, m, sr)
    });

    let mut next_cursor = cursor;
    let mut meta_map = HashMap::new();
    let mut any_has_more = false;
    let mut first_err: Option<String> = None;

    let mut a_items = Vec::new();
    if let Some(res) = anime_res {
        match res {
            Ok((items, meta, has_more)) => {
                next_cursor.anime_page += 1;
                any_has_more |= has_more;
                meta_map.extend(meta);
                a_items = items;
            }
            Err(e) => {
                any_has_more = true;
                first_err = Some(e);
            }
        }
    }

    let mut m_items = Vec::new();
    if let Some(res) = movie_res {
        match res {
            Ok((items, meta, next_skip, has_more)) => {
                next_cursor.movie_skip = next_skip;
                any_has_more |= has_more;
                meta_map.extend(meta);
                m_items = items;
            }
            Err(e) => {
                any_has_more = true;
                if first_err.is_none() {
                    first_err = Some(e);
                }
            }
        }
    }

    let mut s_items = Vec::new();
    if let Some(res) = series_res {
        match res {
            Ok((items, meta, next_skip, has_more)) => {
                next_cursor.series_skip = next_skip;
                any_has_more |= has_more;
                meta_map.extend(meta);
                s_items = items;
            }
            Err(e) => {
                any_has_more = true;
                if first_err.is_none() {
                    first_err = Some(e);
                }
            }
        }
    }

    let mut combined = Vec::new();
    let mut seen = HashSet::new();
    let max_len = a_items.len().max(m_items.len()).max(s_items.len());
    for i in 0..max_len {
        for list in [&a_items, &m_items, &s_items] {
            if let Some(item) = list.get(i) {
                if seen.insert(item.anilist_id.clone()) {
                    combined.push(item.clone());
                }
            }
        }
    }

    if combined.is_empty() {
        if let Some(err) = first_err {
            return Err(err);
        }
    }

    if matches!(filters.effective_sort(false), SearchSort::TopRated | SearchSort::Newest) {
        combined = apply_client_filters_and_sort(&combined, &meta_map, filters, false);
    }

    Ok((combined, meta_map, next_cursor, any_has_more))
}

fn fetch_media_streams(
    anime: &AnimeSearchResult,
    ep_no: &str,
    mode: WatchMode,
    miruro_base: &str,
) -> Result<Vec<StreamCandidate>, String> {
    if anime.is_cinema() {
        fetch_cinema_streams(anime, ep_no).map_err(|e| e.to_string())
    } else {
        miruro_media(&anime.anime_id, ep_no, mode, miruro_base).map_err(|e| e.to_string())
    }
}

fn prepare_and_launch_single(
    anime: &AnimeSearchResult,
    ep_no: &str,
    episodes: Vec<String>,
    settings: &AppSettings,
    wait_for_exit: bool,
    async_sub_hook: Option<(&Sender<WorkerEvent>, &egui::Context)>,
) -> Result<(PlaybackSession, bool), String> {
    prepare_and_launch_single_with_start(anime, ep_no, episodes, settings, wait_for_exit, async_sub_hook, None)
}

fn prepare_and_launch_single_with_start(
    anime: &AnimeSearchResult,
    ep_no: &str,
    episodes: Vec<String>,
    settings: &AppSettings,
    wait_for_exit: bool,
    async_sub_hook: Option<(&Sender<WorkerEvent>, &egui::Context)>,
    initial_sync_state: Option<(bool, f64)>,
) -> Result<(PlaybackSession, bool), String> {
    let unavailable_msg = || {
        let key = if anime.is_movie_display() {
            "playback.movie_no_sources"
        } else {
            "playback.ep_no_sources"
        };
        t_raw(settings.language, key).to_string()
    };

    let mut candidates = match fetch_media_streams(anime, ep_no, settings.mode, &settings.miruro_base) {
        Ok(c) if !c.is_empty() => c,
        Ok(_) => return Err(unavailable_msg()),
        Err(err) => {
            if anime.is_cinema() {
                return Err(unavailable_msg());
            }
            return Err(err);
        }
    };

    let initial_index = select_quality_index(&candidates, &settings.quality)
        .ok_or_else(unavailable_msg)?;

    let debug_only = settings.player == PlayerKind::Debug;
    let can_hot_attach_sub =
        async_sub_hook.is_some() && !wait_for_exit && settings.player == PlayerKind::Mpv;

    let failover_order = if anime.is_cinema() && !debug_only && candidates.len() > 1 {
        prioritize_failover_order(&candidates, initial_index)
    } else if anime.is_cinema() && !debug_only {
        vec![initial_index]
    } else {
        vec![initial_index]
    };

    let mut chosen_index: Option<usize> = None;
    let mut chosen_sub = ResolvedSubtitle::None;
    let mut chosen_needs_async_sub = false;
    let mut last_launch_err: Option<String> = None;

    for (step, &cand_idx) in failover_order.iter().take(8).enumerate() {
        if anime.is_cinema() && !debug_only {
            if step > 0 {
                if let Some((tx, ctx)) = async_sub_hook {
                    let _ = tx.send(WorkerEvent::PlaybackStatusUpdate {
                        message: t_raw(settings.language, "playback.trying_alt_source").to_string(),
                    });
                    ctx.request_repaint();
                }
            }
            match probe_cinema_candidate(&candidates[cand_idx], 7) {
                crate::http::StreamProbeOutcome::Failed => {
                    record_host_failure(&candidates[cand_idx].video_url);
                    continue;
                }
                crate::http::StreamProbeOutcome::ValidHls => {
                    candidates[cand_idx].is_hls = true;
                }
                crate::http::StreamProbeOutcome::ValidProgressive => {
                    candidates[cand_idx].is_hls = false;
                }
            }
        }

        let (resolved_subtitle, needs_async_sub) = if can_hot_attach_sub {
            resolve_media_cached_or_native_subtitle_fast(
                anime,
                ep_no,
                settings.mode,
                cand_idx,
                &candidates,
                settings,
            )
        } else {
            (
                resolve_media_subtitle_with_candidates(
                    anime,
                    ep_no,
                    settings.mode,
                    cand_idx,
                    &candidates,
                    settings,
                ),
                false,
            )
        };

        match launch_playback_with_start(
            anime,
            ep_no,
            &episodes,
            &candidates[cand_idx],
            &resolved_subtitle,
            settings,
            wait_for_exit,
            initial_sync_state,
        ) {
            Ok(_) => {
                if anime.is_cinema() {
                    record_host_success(&candidates[cand_idx].video_url);
                }
                chosen_index = Some(cand_idx);
                chosen_sub = resolved_subtitle;
                chosen_needs_async_sub = needs_async_sub;
                break;
            }
            Err(e) => {
                if anime.is_cinema() {
                    record_host_failure(&candidates[cand_idx].video_url);
                }
                last_launch_err = Some(e.to_string());
                if !anime.is_cinema() {
                    return Err(e.to_string());
                }
            }
        }
    }

    let selected_index = match chosen_index {
        Some(idx) => idx,
        None => {
            if anime.is_cinema() {
                return Err(unavailable_msg());
            }
            return Err(last_launch_err.unwrap_or_else(unavailable_msg));
        }
    };
    let resolved_subtitle = chosen_sub;
    let needs_async_sub = chosen_needs_async_sub;

    if needs_async_sub {
        if let Some((tx, ctx)) = async_sub_hook {
            let tx_c = tx.clone();
            let ctx_c = ctx.clone();
            let anime_c = anime.clone();
            let ep_c = ep_no.to_string();
            let cands_c = candidates.clone();
            let settings_c = settings.clone();
            thread::spawn(move || {
                let full_sub = resolve_media_subtitle_with_candidates(
                    &anime_c,
                    &ep_c,
                    settings_c.mode,
                    selected_index,
                    &cands_c,
                    &settings_c,
                );
                if let Some(sub_arg) = full_sub.as_player_arg() {
                    if attach_mpv_subtitle(&anime_c.anilist_id, &sub_arg).is_ok() {
                        let _ = tx_c.send(WorkerEvent::LateSubtitleAttached {
                            anime_id: anime_c.anime_id,
                            episode: ep_c,
                            subtitle: full_sub,
                        });
                        ctx_c.request_repaint();
                    }
                }
            });
        }
    }

    Ok((
        PlaybackSession {
            anime: anime.clone(),
            episode: ep_no.to_string(),
            episodes,
            mode: settings.mode,
            candidates,
            selected_index,
            resolved_subtitle,
            manual_sub_shift_ms: load_saved_sub_delay_ms(&anime.anilist_id).unwrap_or_else(|| {
                if settings.auto_sub_sync {
                    0
                } else {
                    (settings.default_sub_delay_secs * 1000.0).round() as i64
                }
            }),
            needs_re_resolve: false,
        },
        debug_only,
    ))
}

fn build_watch_party_media_for_target(
    anime: &AnimeSearchResult,
    ep_no: &str,
) -> WatchPartyMedia {
    let media_type = if anime.is_movie() {
        "movie"
    } else if anime.is_series() {
        "series"
    } else {
        "anime"
    };
    let media_id = if anime.is_cinema() {
        if !anime.anilist_id.trim().is_empty() {
            anime.anilist_id.trim().to_string()
        } else {
            anime.anime_id.trim().to_string()
        }
    } else if !anime.miruro_id.trim().is_empty() && anime.anime_id.contains(':') {
        anime.anime_id.trim().to_string()
    } else if !anime.anilist_id.trim().is_empty() {
        anime.anilist_id.trim().to_string()
    } else {
        anime.anime_id.trim().to_string()
    };
    let ep_label = if ep_no.trim().is_empty() {
        "1".to_string()
    } else {
        ep_no.trim().to_string()
    };
    WatchPartyMedia {
        media_id,
        media_type: media_type.to_string(),
        title: anime.title.clone(),
        episode_label: ep_label.clone(),
        episode_number: parse_episode_number(&ep_label),
        source_id: String::new(),
        poster_url: anime.cover_url.clone().unwrap_or_default(),
    }
}

fn prepare_and_launch_watch_party_media(
    media: &WatchPartyMedia,
    launch_target: Option<&WatchPartyLaunchTarget>,
    settings: &AppSettings,
    initial_sync_state: (bool, f64),
    async_sub_hook: Option<(&Sender<WorkerEvent>, &egui::Context)>,
) -> Result<PlaybackSession, String> {
    let mut anime = launch_target
        .map(|t| t.anime.clone())
        .unwrap_or_else(|| media.to_anime_search_result());
    let ep_no = launch_target
        .map(|t| t.episode.trim().to_string())
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| {
            if media.episode_label.trim().is_empty() {
                media.episode_number.max(1).to_string()
            } else {
                media.episode_label.trim().to_string()
            }
        });

    let mut episodes = launch_target
        .map(|t| t.episodes.clone())
        .unwrap_or_default();
    if anime.is_cinema() {
        if anime.tmdb_id.is_none() || episodes.is_empty() {
            if let Some(imdb) = extract_imdb_id_from_result(&anime) {
                if let Ok((meta, series_eps)) =
                    cinemeta_fetch_meta(&imdb, anime.inferred_media_kind())
                {
                    anime.tmdb_id = anime.tmdb_id.or(meta.tmdb_id);
                    if anime.cover_url.is_none() {
                        anime.cover_url = meta.cover_url;
                    }
                    if episodes.is_empty() {
                        episodes = series_eps.into_iter().map(|e| e.token).collect();
                    }
                }
            }
        }
        if episodes.is_empty() {
            episodes.push(ep_no.clone());
        }
    } else {
        if anime.miruro_id.trim().is_empty() {
            let found = miruro_search(&anime.title, false, &settings.miruro_base)
                .map_err(|e| e.to_string())?;
            let matched = found
                .iter()
                .find(|x| !anime.anilist_id.is_empty() && x.anilist_id == anime.anilist_id)
                .or_else(|| found.first())
                .cloned()
                .ok_or_else(|| format!("Show '{}' not found on Miruro", anime.title))?;
            anime.anime_id = matched.anime_id;
            anime.miruro_id = matched.miruro_id;
            if anime.mal_id.is_empty() {
                anime.mal_id = matched.mal_id;
            }
            if anime.cover_url.is_none() {
                anime.cover_url = matched.cover_url;
            }
        }
        if episodes.is_empty() {
            if let Ok(eps) = miruro_episodes(&anime.anime_id, &settings.miruro_base) {
                episodes = eps;
            }
        }
        if episodes.is_empty() {
            episodes.push(ep_no.clone());
        }
    }

    let mode = parse_watch_mode_from_source(Some(&media.source_id), settings.mode);
    let candidates = fetch_media_streams(&anime, &ep_no, mode, &settings.miruro_base)?;
    if candidates.is_empty() {
        return Err("No valid streams available for this Watch Party episode.".to_string());
    }
    let selected_index = match_candidate_index(
        &candidates,
        Some(&media.source_id),
        &settings.quality,
    );
    let chosen = &candidates[selected_index];

    let mut play_settings = settings.clone();
    play_settings.mode = mode;
    if matches!(play_settings.player, PlayerKind::Download | PlayerKind::Debug) {
        play_settings.player = PlayerKind::Mpv;
    }

    let can_hot_attach_sub =
        async_sub_hook.is_some() && play_settings.player == PlayerKind::Mpv;
    let (resolved_subtitle, needs_async_sub) = if can_hot_attach_sub {
        resolve_media_cached_or_native_subtitle_fast(
            &anime,
            &ep_no,
            mode,
            selected_index,
            &candidates,
            &play_settings,
        )
    } else {
        (
            resolve_media_subtitle_with_candidates(
                &anime,
                &ep_no,
                mode,
                selected_index,
                &candidates,
                &play_settings,
            ),
            false,
        )
    };

    launch_playback_with_start(
        &anime,
        &ep_no,
        &episodes,
        chosen,
        &resolved_subtitle,
        &play_settings,
        false,
        Some(initial_sync_state),
    )
    .map_err(|e| e.to_string())?;

    if needs_async_sub {
        if let Some((tx, ctx)) = async_sub_hook {
            let tx_c = tx.clone();
            let ctx_c = ctx.clone();
            let anime_c = anime.clone();
            let ep_c = ep_no.clone();
            let cands_c = candidates.clone();
            let settings_c = play_settings.clone();
            thread::spawn(move || {
                let full_sub = resolve_media_subtitle_with_candidates(
                    &anime_c,
                    &ep_c,
                    settings_c.mode,
                    selected_index,
                    &cands_c,
                    &settings_c,
                );
                if let Some(sub_arg) = full_sub.as_player_arg() {
                    if attach_mpv_subtitle(&anime_c.anilist_id, &sub_arg).is_ok() {
                        let _ = tx_c.send(WorkerEvent::LateSubtitleAttached {
                            anime_id: anime_c.anime_id,
                            episode: ep_c,
                            subtitle: full_sub,
                        });
                        ctx_c.request_repaint();
                    }
                }
            });
        }
    }

    Ok(PlaybackSession {
        anime: anime.clone(),
        episode: ep_no,
        episodes,
        mode,
        candidates,
        selected_index,
        resolved_subtitle,
        manual_sub_shift_ms: load_saved_sub_delay_ms(&anime.anilist_id).unwrap_or_else(|| {
            if play_settings.auto_sub_sync {
                0
            } else {
                (play_settings.default_sub_delay_secs * 1000.0).round() as i64
            }
        }),
        needs_re_resolve: false,
    })
}

fn gui_settings_path() -> PathBuf {
    state_home_dir().join("ani-cli").join("gui-settings.json")
}

pub fn apply_saved_gui_settings(settings: &mut AppSettings) {
    if let Some(saved) = load_gui_settings_file() {
        settings.miruro_base = saved.miruro_base;
        if std::env::var("ANI_CLI_DOWNLOAD_DIR").is_err() {
            let saved_dir = saved.download_dir.trim();
            let is_legacy_default = !saved.download_dir_customized
                && (saved_dir.is_empty()
                    || legacy_plain_download_dir()
                        .is_some_and(|legacy| legacy == saved_dir));
            if is_legacy_default {
                settings.download_dir = default_download_dir();
                settings.download_dir_customized = false;
            } else {
                settings.download_dir = saved.download_dir;
                settings.download_dir_customized = saved.download_dir_customized;
            }
        }
        settings.tmp_dir = saved.tmp_dir;
        settings.auto_sub_sync = saved.auto_sub_sync;
        settings.default_sub_delay_secs = saved.default_sub_delay_secs;
        settings.language = saved.language;
        if !saved.theme_default_migrated_obsidian {
            // One-time migration: legacy default (Crimson) moves cleanly to Obsidian Black;
            // explicit non-default themes (Cyan, Purple, Gold, Emerald) are preserved.
            settings.theme = if saved.theme == crate::theme::AppTheme::Crimson {
                crate::theme::AppTheme::Obsidian
            } else {
                saved.theme
            };
            settings.theme_default_migrated_obsidian = true;
            let _ = save_gui_settings_file(settings);
        } else {
            settings.theme = saved.theme;
            settings.theme_default_migrated_obsidian = true;
        }
        settings.liquid_glass = saved.liquid_glass;
        if std::env::var("ANI_CLI_QUALITY").is_err() {
            settings.quality = saved.quality;
        }
        if std::env::var("ANI_CLI_MODE").is_err() {
            settings.mode = saved.mode;
        }
        if std::env::var("ANI_CLI_SKIP_INTRO").is_err() {
            settings.skip_intro = saved.skip_intro;
        }
        if std::env::var("ANI_CLI_EXACT").is_err() {
            settings.exact_match = saved.exact_match;
        }
        if std::env::var("ANI_CLI_PLAYER").is_err() {
            settings.player = saved.player;
        }
        if std::env::var("ANI_CLI_PLAYER_FLAGS").is_err() {
            settings.player_extra_flags = saved.player_extra_flags;
        }
        if std::env::var("ANI_CLI_LOG").is_err() {
            settings.log_episode = saved.log_episode;
        }
        if std::env::var("ANI_CLI_NO_DETACH").is_err() {
            settings.no_detach = saved.no_detach;
        }
    }
}

fn load_gui_settings_file() -> Option<AppSettings> {
    let raw = std::fs::read_to_string(gui_settings_path()).ok()?;
    serde_json::from_str(&raw).ok()
}

fn save_gui_settings_file(settings: &AppSettings) -> anyhow::Result<PathBuf> {
    let p = gui_settings_path();
    if let Some(parent) = p.parent() {
        std::fs::create_dir_all(parent)?;
    }
    std::fs::write(&p, serde_json::to_string_pretty(settings)?)?;
    Ok(p)
}

#[cfg(not(windows))]
fn install_desktop_entry() -> anyhow::Result<PathBuf> {
    let exe = std::env::current_exe()?;
    let apps_dir = dirs::data_dir()
        .unwrap_or_else(|| PathBuf::from("~/.local/share"))
        .join("applications");
    std::fs::create_dir_all(&apps_dir)?;
    let target = apps_dir.join("e-ma.desktop");
    let content = format!(
        "[Desktop Entry]\n\
Type=Application\n\
Name=E-MA\n\
GenericName=Anime Streamer & Downloader\n\
Comment=E-MA — Native Desktop Anime, Movies & Series Streamer & Downloader\n\
Exec=\"{}\"\n\
Icon=multimedia-video-player\n\
Terminal=false\n\
Categories=AudioVideo;Video;Player;Network;\n\
Keywords=anime;e-ma;mpv;arabic;subtitles;streaming;\n\
StartupWMClass=e-ma\n",
        exe.display()
    );
    std::fs::write(&target, content)?;
    let _ = std::fs::remove_file(apps_dir.join("ani-gui.desktop"));
    Ok(target)
}

fn hist_file_mtime() -> Option<SystemTime> {
    std::fs::metadata(hist_file_path())
        .and_then(|m| m.modified())
        .ok()
}

fn snapshot_resume_files() -> HashMap<String, (f64, u64, String)> {
    let mut out = HashMap::new();
    let rdir = resume_dir();
    let Ok(entries) = std::fs::read_dir(&rdir) else {
        return out;
    };
    for entry in entries.flatten() {
        let path = entry.path();
        if !path.is_file() {
            continue;
        }
        let Some(fname) = path.file_name().and_then(|n| n.to_str()) else {
            continue;
        };
        if !fname.ends_with(".conf") {
            continue;
        }
        if let Ok(text) = std::fs::read_to_string(&path) {
            let pos = parse_resume_pos(&text);
            let saved_at = parse_resume_saved_at(&text);
            let trigger = parse_resume_trigger(&text).unwrap_or_else(|| "periodic".to_string());
            out.insert(fname.to_string(), (pos, saved_at, trigger));
        }
    }
    out
}

fn history_fs_signature() -> (Option<SystemTime>, Option<SystemTime>) {
    let hist_mtime = std::fs::metadata(hist_file_path())
        .and_then(|m| m.modified())
        .ok();
    let rdir = resume_dir();
    let mut res_mtime = std::fs::metadata(&rdir).and_then(|m| m.modified()).ok();
    if let Ok(entries) = std::fs::read_dir(&rdir) {
        for entry in entries.flatten() {
            if let Ok(mtime) = entry.metadata().and_then(|m| m.modified()) {
                res_mtime = Some(match res_mtime {
                    Some(prev) => prev.max(mtime),
                    None => mtime,
                });
            }
        }
    }
    (hist_mtime, res_mtime)
}

fn miruro_search_query_variants(anime: &AnimeSearchResult) -> Vec<String> {
    let mut queries: Vec<String> = Vec::new();
    let mut push_q = |q: &str| {
        let t = q.trim();
        if !t.is_empty() && !queries.iter().any(|existing| existing.eq_ignore_ascii_case(t)) {
            queries.push(t.to_string());
        }
    };

    push_q(&anime.title);
    if let Some(ref eng) = anime.english_title {
        push_q(eng);
    }
    if let Some(ref rom) = anime.romaji_title {
        push_q(rom);
    }
    let raw_titles = [
        Some(anime.title.as_str()),
        anime.english_title.as_deref(),
        anime.romaji_title.as_deref(),
    ];
    for t in raw_titles.into_iter().flatten() {
        for sep in [": ", " - "] {
            if let Some((prefix, _)) = t.split_once(sep) {
                if prefix.trim().chars().count() >= 4 {
                    push_q(prefix);
                }
            }
        }
    }
    queries
}

fn merge_resolved_miruro_anime(
    mut matched: AnimeSearchResult,
    source: &AnimeSearchResult,
) -> AnimeSearchResult {
    if matched.cover_url.is_none() {
        matched.cover_url = source.cover_url.clone();
    }
    if matched.banner_url.is_none() {
        matched.banner_url = source.banner_url.clone();
    }
    if matched.description.is_none() {
        matched.description = source.description.clone();
    }
    if matched.score.is_none() {
        matched.score = source.score;
    }
    if matched.genres.is_empty() {
        matched.genres = source.genres.clone();
    }
    if matched.season_year.is_none() {
        matched.season_year = source.season_year;
    }
    if matched.total_episodes.is_none() {
        matched.total_episodes = source.total_episodes;
    }
    if matched.format.is_none() {
        matched.format = source.format.clone();
    }
    if matched.english_title.is_none() {
        matched.english_title = source.english_title.clone();
    }
    if matched.romaji_title.is_none() {
        matched.romaji_title = source.romaji_title.clone();
    }
    matched
}

fn resolve_miruro_anime_by_anilist_id(
    anime: &AnimeSearchResult,
    base: &str,
) -> Result<AnimeSearchResult, String> {
    let target_al = extract_anilist_id(&anime.anilist_id);
    let queries = miruro_search_query_variants(anime);
    let mut last_err: Option<String> = None;

    for q in &queries {
        match miruro_search(q, false, base) {
            Ok(list) => {
                if !target_al.is_empty() {
                    if let Some(found) = list
                        .into_iter()
                        .find(|a| extract_anilist_id(&a.anime_id) == target_al)
                    {
                        return Ok(merge_resolved_miruro_anime(found, anime));
                    }
                } else if let Some(first) = list.into_iter().next() {
                    return Ok(merge_resolved_miruro_anime(first, anime));
                }
            }
            Err(e) => {
                last_err = Some(e.to_string());
            }
        }
    }

    if let Some(err) = last_err {
        Err(format!("Failed searching Miruro for '{}': {err}", anime.title))
    } else {
        Err(format!(
            "Could not find '{}' on Miruro (it may not be released or indexed yet).",
            anime.title
        ))
    }
}

fn downloads_contain_active_episode(
    downloads: &[DownloadItem],
    anilist_id: &str,
    title: &str,
    ep_no: &str,
) -> bool {
    let safe_title = sanitize_filename(title);
    downloads.iter().any(|d| {
        matches!(
            d.status,
            DownloadStatus::Queued | DownloadStatus::Downloading | DownloadStatus::Paused
        ) && d.episode == ep_no
            && ((!anilist_id.is_empty() && d.anime.anilist_id == anilist_id)
                || sanitize_filename(&d.title).eq_ignore_ascii_case(&safe_title))
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tracks_watching_and_active_cw_while_excluding_ptw_dropped_and_completed() {
        use crate::library::{LIST_COMPLETED, LIST_PLAN_TO_WATCH};
        let mut lib = LibraryState::default();
        let on_hold = lib.create_custom_status_list("On Hold").unwrap();
        let dropped = lib.create_custom_status_list("Dropped").unwrap();

        lib.set_status_list("101", LIST_WATCHING).unwrap();
        lib.set_status_list("202", LIST_COMPLETED).unwrap();
        lib.set_status_list("303", LIST_PLAN_TO_WATCH).unwrap();
        lib.set_status_list("404", &on_hold).unwrap();
        lib.set_status_list("505", &dropped).unwrap();
        lib.toggle_collection_item("606", "favorites").unwrap();
        lib.toggle_collection_item("303", "favorites").unwrap();
        // Dropped suppresses even if also in a collection
        lib.toggle_collection_item("505", "favorites").unwrap();
        // Movie/Series IDs are excluded from anime sequel tracking
        lib.set_status_list("mv_tt12345", LIST_WATCHING).unwrap();

        let tracked = lib.tracked_latest_anime_ids_with_cw(&[
            "707".to_string(),
            "303".to_string(),
            "505".to_string(),
            "mv_tt12345".to_string(),
        ]);
        assert!(tracked.contains(&"101".to_string()));
        assert!(tracked.contains(&"707".to_string()));
        assert!(!tracked.contains(&"202".to_string()));
        assert!(!tracked.contains(&"303".to_string()));
        assert!(!tracked.contains(&"404".to_string()));
        assert!(!tracked.contains(&"505".to_string()));
        assert!(!tracked.contains(&"606".to_string()));
        assert!(!tracked.contains(&"mv_tt12345".to_string()));
    }

    #[test]
    fn generates_deduplicated_miruro_search_variants_for_franchise_entries() {
        let anime = AnimeSearchResult {
            anime_id: "176496::".to_string(),
            anilist_id: "176496".to_string(),
            miruro_id: String::new(),
            mal_id: String::new(),
            title: "Solo Leveling Season 2: Arise from the Shadow".to_string(),
            english_title: Some("Solo Leveling Season 2: Arise from the Shadow".to_string()),
            romaji_title: Some("Ore dake Level Up na Ken: Arise from the Shadow".to_string()),
            format: Some("TV".to_string()),
            cover_url: Some("https://s4.anilist.co/file/cover.jpg".to_string()),
            banner_url: None,
            score: Some(87),
            total_episodes: Some(13),
            season_year: Some(2025),
            genres: vec!["Action".to_string()],
            description: Some("Desc".to_string()),
            media_kind: MediaKind::Anime,
            imdb_id: None,
            tmdb_id: None,
        };
        let variants = miruro_search_query_variants(&anime);
        assert_eq!(
            variants,
            vec![
                "Solo Leveling Season 2: Arise from the Shadow",
                "Ore dake Level Up na Ken: Arise from the Shadow",
                "Solo Leveling Season 2",
                "Ore dake Level Up na Ken",
            ]
        );
    }

    #[test]
    fn active_queued_and_paused_downloads_stay_excluded_from_saved_view() {
        let anime = AnimeSearchResult {
            anime_id: "101:101:101".to_string(),
            anilist_id: "101".to_string(),
            miruro_id: "101".to_string(),
            mal_id: "101".to_string(),
            title: "Solo Leveling".to_string(),
            english_title: None,
            romaji_title: None,
            format: None,
            cover_url: None,
            banner_url: None,
            score: None,
            total_episodes: None,
            season_year: None,
            genres: Vec::new(),
            description: None,
            media_kind: MediaKind::Anime,
            imdb_id: None,
            tmdb_id: None,
        };
        let active = vec![
            DownloadItem {
                id: 1,
                anime: anime.clone(),
                title: anime.title.clone(),
                episode: "3".to_string(),
                quality: "1080p".to_string(),
                chosen_candidate: None,
                control: DownloadControl::new(PathBuf::from("/tmp/part1")),
                status: DownloadStatus::Downloading,
            },
            DownloadItem {
                id: 2,
                anime: anime.clone(),
                title: anime.title.clone(),
                episode: "4".to_string(),
                quality: "720p".to_string(),
                chosen_candidate: None,
                control: DownloadControl::new(PathBuf::from("/tmp/part2")),
                status: DownloadStatus::Paused,
            },
            DownloadItem {
                id: 3,
                anime,
                title: "Solo Leveling".to_string(),
                episode: "5".to_string(),
                quality: "720p".to_string(),
                chosen_candidate: None,
                control: DownloadControl::new(PathBuf::from("/tmp/part3")),
                status: DownloadStatus::Queued,
            },
        ];
        let mut saved = vec![
            SavedDownload {
                anime_id: "101".to_string(),
                anilist_id: "101".to_string(),
                title: "Solo Leveling".to_string(),
                episode: "3".to_string(),
                video_path: PathBuf::from("/tmp/ep3.mp4"),
                subtitle_path: None,
                downloaded_at: 0,
                file_size_bytes: 100,
                season_name: "Season 1".to_string(),
                skip_times: String::new(),
                duration_secs: None,
                mal_id: String::new(),
                has_embedded_subtitle: false,
                ..Default::default()
            },
            SavedDownload {
                anime_id: "101".to_string(),
                anilist_id: "101".to_string(),
                title: "Solo Leveling".to_string(),
                episode: "2".to_string(),
                video_path: PathBuf::from("/tmp/ep2.mp4"),
                subtitle_path: None,
                downloaded_at: 0,
                file_size_bytes: 200,
                season_name: "Season 1".to_string(),
                skip_times: String::new(),
                duration_secs: None,
                mal_id: String::new(),
                has_embedded_subtitle: false,
                ..Default::default()
            },
        ];
        saved.retain(|s| {
            !downloads_contain_active_episode(&active, &s.anilist_id, &s.title, &s.episode)
        });
        assert_eq!(saved.len(), 1);
        assert_eq!(saved[0].episode, "2");
        assert!(downloads_contain_active_episode(&active, "101", "Solo Leveling", "4"));
        assert!(downloads_contain_active_episode(&active, "101", "Solo Leveling", "5"));
    }

    #[test]
    fn header_rows_and_panels_have_no_vertical_gap() {
        let ctx = egui::Context::default();
        theme::apply_cinematic_theme(&ctx);
        let raw_input = egui::RawInput {
            screen_rect: Some(egui::Rect::from_min_size(
                egui::Pos2::ZERO,
                egui::Vec2::new(1280.0, 800.0),
            )),
            ..Default::default()
        };

        let mut panel_top_y = 0.0_f32;
        let mut header_h_ltr = 0.0_f32;
        let mut header_h_rtl = 0.0_f32;
        let mut first_label_y = 0.0_f32;

        for _ in 0..2 {
            let mut out = ctx.run_ui(raw_input.clone(), |root_ui| {
                egui::Panel::top("test_top_header")
                    .frame(
                        egui::Frame::NONE
                            .fill(theme::BG_SURFACE)
                            .inner_margin(Margin::symmetric(14, 10)),
                    )
                    .show(root_ui, |ui| {
                        ui.horizontal_wrapped(|ui| {
                            ui.label("E-MA");
                            ui.add_sized([220.0, 28.0], egui::TextEdit::singleline(&mut String::new()));
                            let _ = ui.button("Search");
                            ui.with_layout(
                                egui::Layout::right_to_left(egui::Align::Center),
                                |ui| {
                                    let _ = ui.button("EN");
                                    let _ = ui.button("Switch");
                                },
                            );
                        });
                    });
                egui::Panel::left("test_rail")
                    .resizable(false)
                    .exact_size(182.0)
                    .show(root_ui, |ui| {
                        let _ = ui.button("Home");
                    });
                egui::CentralPanel::default()
                    .frame(
                        egui::Frame::NONE
                            .fill(theme::BG_CANVAS)
                            .inner_margin(Margin::symmetric(18, 16)),
                    )
                    .show(root_ui, |ui| {
                        panel_top_y = ui.cursor().top();
                        let r1 = ui.scope(|ui| {
                            theme::header_row_dir(
                                ui,
                                false,
                                |ui| theme::section_title_dir(ui, false, "DISCOVER", "Browse"),
                                |ui| {
                                    let _ = ui.button("Refresh");
                                },
                            );
                        });
                        header_h_ltr = r1.response.rect.height();
                        let lbl = ui.label("After header");
                        first_label_y = lbl.rect.top();

                        let r2 = ui.scope(|ui| {
                            theme::header_row_dir(
                                ui,
                                true,
                                |ui| theme::section_title_dir(ui, true, "اكتشف", "تصفح"),
                                |ui| {
                                    let _ = ui.button("تحديث");
                                },
                            );
                        });
                        header_h_rtl = r2.response.rect.height();
                    });
            });
            out.textures_delta.clear();
        }
        eprintln!("panel_top_y={panel_top_y}, header_h_ltr={header_h_ltr}, header_h_rtl={header_h_rtl}, first_label_y={first_label_y}");

        assert!(
            panel_top_y < 80.0,
            "CentralPanel top should start right below top bar, got {panel_top_y}"
        );
        assert!(
            header_h_ltr < 80.0,
            "LTR header_row_dir should be compact, got {header_h_ltr}"
        );
        assert!(
            header_h_rtl < 80.0,
            "RTL header_row_dir should be compact, got {header_h_rtl}"
        );
        assert!(
            first_label_y - panel_top_y < 90.0,
            "Content after header should sit near top, gap was {}",
            first_label_y - panel_top_y
        );
    }

    fn build_test_app(ctx: &egui::Context) -> (EmaApp, AnimeSearchResult) {
        let anime = AnimeSearchResult {
            anime_id: "151807:solo:52299".to_string(),
            anilist_id: "151807".to_string(),
            miruro_id: "solo".to_string(),
            mal_id: "52299".to_string(),
            title: "Solo Leveling".to_string(),
            english_title: Some("Solo Leveling".to_string()),
            romaji_title: Some("Ore dake Level Up na Ken".to_string()),
            format: Some("TV".to_string()),
            cover_url: None,
            banner_url: None,
            score: Some(88),
            total_episodes: Some(12),
            season_year: Some(2024),
            genres: vec!["Action".to_string(), "Fantasy".to_string()],
            description: Some("Test anime description for UI verification.".to_string()),
            media_kind: MediaKind::Anime,
            imdb_id: None,
            tmdb_id: None,
        };

        let (tx, rx) = unbounded();
        let mut library = LibraryState::default();
        library.upsert_anime(&anime);
        let _ = library.set_status_list(&anime.anilist_id, LIST_WATCHING);

        let dl_ctl = DownloadControl::new(PathBuf::from("/tmp/ani_ui_test_part"));
        dl_ctl.set_progress(45_000_000, Some(180_000_000), 3_500_000.0);
        let active_dl = DownloadItem {
            id: 1,
            anime: anime.clone(),
            title: anime.title.clone(),
            episode: "2".to_string(),
            quality: "1080p".to_string(),
            chosen_candidate: None,
            control: dl_ctl,
            status: DownloadStatus::Downloading,
        };
        let saved_dl = SavedDownload {
            anime_id: anime.anime_id.clone(),
            anilist_id: anime.anilist_id.clone(),
            title: anime.title.clone(),
            episode: "1".to_string(),
            video_path: PathBuf::from("/tmp/Episode 01.mp4"),
            subtitle_path: None,
            downloaded_at: 1_700_000_000,
            file_size_bytes: 180_000_000,
            season_name: "Season 1".to_string(),
            skip_times: "op:85.0-175.0,ed:1300.0-1390.0".to_string(),
            duration_secs: Some(1420.0),
            mal_id: "52299".to_string(),
            has_embedded_subtitle: false,
            ..Default::default()
        };

        let app = EmaApp {
            tab: NavTab::Home,
            last_rendered_tab: NavTab::Home,
            tab_transition_start: None,
            settings: AppSettings::default(),
            library,
            posters: PosterCache::default(),
            tx,
            rx,
            busy_message: None,
            status_banner: Some(("Ready".to_string(), false, Instant::now())),
            last_playback_attempt: None,
            last_failed_playback: None,
            metadata_requested_ids: HashSet::new(),
            history: vec![HistoryEntry {
                ep_no: "1".to_string(),
                anilist_id: anime.anilist_id.clone(),
                title: anime.title.clone(),
                timestamp: 1_700_000_000,
                resume: Some(crate::models::ResumeInfo {
                    pos_secs: 320.0,
                    duration_secs: 1420.0,
                    saved_at: 1_700_000_000,
                    pos_str: "05:20".to_string(),
                }),
            }],
            cw_hidden: HashMap::new(),
            episode_lists_cache: HashMap::new(),
            history_ep_check_inflight: HashSet::new(),
            history_ep_checked_failed: HashSet::new(),
            last_history_poll: Instant::now(),
            last_history_sig: (None, None),
            was_window_focused: true,
            watching_alerts: Vec::new(),
            watching_feed_loading: false,
            pending_remove_history: None,
            recently_deleted_cw: HashMap::new(),
            media_filter: MediaFilter::All,
            discover_kind: MediaKind::Anime,
            search_query: String::new(),
            search_input_error: false,
            search_results: Vec::new(),
            raw_search_results: Vec::new(),
            search_item_meta: HashMap::new(),
            search_filters: SearchFilters::default(),
            search_filter_modal_open: false,
            custom_year_input: String::new(),
            search_has_more: false,
            search_loading_more: false,
            search_discover_cursor: DiscoverCursor::default(),
            search_opened_from_details: false,
            pending_filter_debounce: None,
            search_completed_media_filter: MediaFilter::All,
            nav_stack: Vec::new(),
            autocomplete_open: false,
            autocomplete_results: Vec::new(),
            autocomplete_selected_idx: None,
            last_autocomplete_edit: None,
            last_autocomplete_sent: String::new(),
            search_in_flight: false,
            search_completed_query: String::new(),
            search_req_seq: 0,
            search_box_rect: None,
            discovery_feeds: HashMap::from([(
                MediaKind::Anime,
                DiscoveryFeed {
                    latest_releases: vec![anime.clone()],
                    trending: vec![anime.clone()],
                    top_rated: vec![anime.clone()],
                },
            )]),
            discovery_loading_kinds: HashSet::new(),
            discovery_errors: HashMap::new(),
            discovery_expanded_category: None,
            discovery_category_pages: HashMap::new(),
            discovery_category_has_more: HashMap::new(),
            discovery_category_loading: None,
            discovery_category_error: None,
            selected_anime: Some(anime.clone()),
            episodes: vec!["1".to_string(), "2".to_string()],
            series_episodes_cache: HashMap::new(),
            selected_series_season: 1,
            episode_filter: String::new(),
            range_spec: String::new(),
            pending_auto_episode: None,
            pending_select_nth: None,
            franchise_cache: HashMap::from([(
                anime.anilist_id.clone(),
                FranchiseGraph {
                    entries: vec![FranchiseEntry {
                        anilist_id: anime.anilist_id.clone(),
                        title: anime.title.clone(),
                        english_title: anime.english_title.clone(),
                        romaji_title: anime.romaji_title.clone(),
                        format: anime.format.clone(),
                        relation_type: "Current".to_string(),
                        season_year: anime.season_year,
                        start_date: (Some(2024), Some(1), Some(7)),
                        total_episodes: Some(12),
                        score: Some(88),
                        cover_url: None,
                        genres: vec!["Action".to_string()],
                        description: None,
                        mal_id: anime.mal_id.clone(),
                        media_kind: MediaKind::Anime,
                        imdb_id: None,
                        tmdb_id: None,
                    }],
                    edges: Vec::new(),
                },
            )]),
            franchise_loading_id: None,
            selected_status_list_id: LIST_WATCHING.to_string(),
            new_list_name: String::new(),
            rename_list_input: String::new(),
            selected_collection_id: "favorites".to_string(),
            new_collection_name: String::new(),
            rename_collection_input: String::new(),
            lists_media_filter: MediaFilter::All,
            collections_media_filter: MediaFilter::All,
            friend_lists_media_filter: MediaFilter::All,
            friend_collections_media_filter: MediaFilter::All,
            active_session: Some(PlaybackSession {
                anime: anime.clone(),
                episode: "1".to_string(),
                episodes: vec!["1".to_string(), "2".to_string()],
                mode: crate::models::WatchMode::Sub,
                candidates: vec![StreamCandidate {
                    quality: "Offline".to_string(),
                    server: "Saved on Device".to_string(),
                    video_url: "/tmp/Episode 01.mp4".to_string(),
                    referer: String::new(),
                    origin: String::new(),
                    is_hls: false,
                    audio_url: String::new(),
                    subtitle: crate::models::RawSubtitleRef::None,
                    skip_times: "op:85.0-175.0,ed:1300.0-1390.0".to_string(),
                    user_agent: String::new(),
                }],
                selected_index: 0,
                resolved_subtitle: ResolvedSubtitle::None,
                manual_sub_shift_ms: 0,
                needs_re_resolve: false,
            }),
            playback_request_seq: 0,
            show_sources_drawer: false,
            show_sub_picker: false,
            sub_picker_loading: false,
            sub_picker_options: Vec::new(),
            sub_picker_key: None,
            episode_transition_banner: None,
            show_debug_inspector: false,
            downloads: vec![active_dl],
            saved_downloads: vec![saved_dl],
            next_download_id: 2,
            downloads_select_mode: false,
            selected_saved_downloads: HashSet::new(),
            selected_download_folder: None,
            pending_delete_download_folder: None,
            download_prompt: None,
            last_auto_clean_check: Instant::now(),
            rolling_buffers: std::collections::BTreeMap::new(),
            recap_modal_open: false,
            recap_selected_month: None,
            recap_pending_capture_rect: None,
            recap_last_saved_path: None,
            countdown_query: String::new(),
            countdowns: Vec::new(),
            next_episode_map: HashMap::new(),
            details_next_episode: None,
            filler_cache: HashMap::new(),
            hide_filler_ids: HashSet::new(),
            bookmarks: Vec::new(),
            bookmark_filter_media: None,
            bookmarks_show_all: false,
            bookmark_modal: None,
            bookmark_thumb_textures: HashMap::new(),
            last_bookmark_poll: Instant::now(),
            watched_episodes: std::collections::BTreeMap::new(),
            episode_resumes: HashMap::new(),
            last_watched_event_poll: Instant::now(),
            manual_sub_in: String::new(),
            manual_sub_out: String::new(),
            accounts: AccountsStore::default(),
            sync_config: SyncConfig {
                server_url: String::new(),
            },
            logged_in_user: Some(AccountProfile {
                id: "keera".to_string(),
                name: "Keera".to_string(),
                pin_hash: "0000".to_string(),
                is_admin: true,
                using_default_pin: true,
                avatar: None,
                updated_at: 0,
            }),
            logged_in_pin_hash: Some("0000".to_string()),
            session_persisted: false,
            login_username_input: String::new(),
            login_password_input: String::new(),
            login_show_password: false,
            login_remember_me: true,
            login_error: None,
            login_focus_username: false,
            login_loading_profile: None,
            login_loading_started_at: None,
            login_loading_ready_at: None,
            pending_login_success: None,
            profile_current_pin_input: String::new(),
            profile_new_pin_input: String::new(),
            profile_confirm_pin_input: String::new(),
            profile_pin_error: None,
            sync_url_input: String::new(),
            sync_in_flight: false,
            account_sync_in_flight: false,
            sync_pending_again: false,
            sync_pending_force: false,
            pending_offline_sync: false,
            last_cloud_sync_at: None,
            pending_sync_debounce_at: None,
            last_sync_status: None,
            last_synced_playback: None,
            pending_playback_sync_mark: None,
            last_resume_files_snapshot: HashMap::new(),
            last_hist_file_mtime: None,
            last_periodic_playback_sync_at: None,
            admin_new_user_name: String::new(),
            admin_new_user_pin: String::new(),
            admin_new_user_avatar: None,
            admin_edit_names: HashMap::new(),
            admin_edit_pins: HashMap::new(),
            admin_avatar_target_id: None,
            admin_confirm_delete_id: None,
            admin_search_filter: String::new(),
            avatar_textures: HashMap::new(),
            available_update: None,
            update_dismissed: false,
            update_checking: false,
            update_installing: false,
            update_progress: None,
            update_error: None,
            burger_menu_open: false,
            burger_menu_anim: 0.0,
            login_entered_at: None,
            post_login_reveal_at: None,
            startup_intro_started_at: None,
            friends_subtab: 0,
            friends: Vec::new(),
            incoming_friend_requests: Vec::new(),
            outgoing_friend_requests: Vec::new(),
            recommendations: Vec::new(),
            watch_invites: Vec::new(),
            unread_recommendations_count: 0,
            pending_friend_requests_count: 0,
            pending_watch_invites_count: 0,
            social_loading: false,
            social_action_busy: false,
            add_friend_input: String::new(),
            confirm_remove_friend_id: None,
            viewing_friend: None,
            viewing_friend_library: None,
            viewing_friend_history: Vec::new(),
            viewing_friend_locked: false,
            friend_library_loading: false,
            friend_library_error: None,
            friend_library_mode: 0,
            friend_selected_list_id: String::new(),
            friend_selected_collection_id: String::new(),
            friend_selected_collection_detail: None,
            friend_shared_expanded: false,
            quick_recommend_friend: None,
            quick_recommend_filter: String::new(),
            quick_recommend_note: String::new(),
            rec_add_list_open_id: None,
            share_modal_anime: None,
            share_selected_friend_ids: HashSet::new(),
            share_note_input: String::new(),
            share_sending: false,
            watch_party_engine: {
                let (wp_tx, _) = unbounded();
                DesktopWatchPartyEngine::new(wp_tx, ctx.clone())
            },
            watch_party_rx: unbounded().1,
            watch_party_room: None,
            watch_party_my_uid: String::new(),
            watch_party_modal_open: false,
            watch_party_launch_target: None,
            watch_party_busy: false,
            watch_party_selected_friend_ids: HashSet::new(),
            watch_party_sending_invites: false,
            watch_party_join_code_input: String::new(),
            watch_party_banner_invite: None,
            social_notification_banner: None,
            watch_party_banner_timer: None,
            social_banner_timer: None,
            social_notification_queue: VecDeque::new(),
            seen_watch_invite_ids: HashSet::new(),
            last_social_poll_at: None,
            watch_party_modal_was_open: false,
            watch_party_restore_mpv_fullscreen: false,
            active_broadcast: None,
            dismissed_broadcast_id: 0,
            admin_broadcast_title: String::new(),
            admin_broadcast_body: String::new(),
            admin_broadcast_action_label: String::new(),
            admin_broadcast_action_url: String::new(),
            admin_broadcast_busy: false,
            pending_startup_query: None,
            egui_ctx_cache: ctx.clone(),
        };
        (app, anime)
    }

    #[test]
    fn renders_all_pages_in_ltr_and_rtl_without_top_gaps_or_panics() {
        let tmp = std::env::temp_dir().join(format!("e_ma_ui_ux_test_{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&tmp);
        std::fs::create_dir_all(&tmp).unwrap();
        let prev_data = std::env::var_os("XDG_DATA_HOME");
        let prev_cfg = std::env::var_os("XDG_CONFIG_HOME");
        let prev_cache = std::env::var_os("XDG_CACHE_HOME");
        let prev_state = std::env::var_os("XDG_STATE_HOME");
        unsafe {
            std::env::set_var("XDG_DATA_HOME", &tmp);
            std::env::set_var("XDG_CONFIG_HOME", &tmp);
            std::env::set_var("XDG_CACHE_HOME", &tmp);
            std::env::set_var("XDG_STATE_HOME", &tmp);
        }

        let ctx = egui::Context::default();
        install_fonts(&ctx);
        theme::apply_cinematic_theme(&ctx);

        let (mut app, anime) = build_test_app(&ctx);

        let tabs = [
            NavTab::Home,
            NavTab::Search,
            NavTab::Details,
            NavTab::Lists,
            NavTab::Collections,
            NavTab::Friends,
            NavTab::Downloads,
            NavTab::Upcoming,
            NavTab::NowPlaying,
            NavTab::Users,
            NavTab::Profile,
            NavTab::Settings,
        ];

        for lang in [AppLanguage::English, AppLanguage::Arabic] {
            app.settings.language = lang;
            for (w, h) in [(1280.0_f32, 800.0_f32), (540.0_f32, 680.0_f32)] {
                let raw_input = egui::RawInput {
                    screen_rect: Some(egui::Rect::from_min_size(
                        egui::Pos2::ZERO,
                        egui::Vec2::new(w, h),
                    )),
                    ..Default::default()
                };
                for tab in tabs {
                    app.tab = tab;
                    let mut top_shape_y = f32::INFINITY;
                    let mut out = ctx.run_ui(raw_input.clone(), |root_ui| {
                        app.render_app_frame(root_ui);
                    });
                    out.textures_delta.clear();
                    for clipped in &out.shapes {
                        let b = clipped.shape.visual_bounding_rect();
                        // Look at content shapes inside CentralPanel (below top_header ~55px and inside rail margins)
                        if b.top() > 55.0
                            && b.bottom() < h - 100.0
                            && b.left() > 60.0
                            && b.right() < w - 60.0
                            && b.height() > 2.0
                        {
                            top_shape_y = top_shape_y.min(b.top());
                        }
                    }
                    assert!(
                        top_shape_y < 180.0,
                        "Expected top content near header for tab={tab:?} lang={lang:?} size=({w}x{h}), got top_shape_y={top_shape_y}"
                    );
                }
            }

            // Also render the Download Quality modal (single & batch) showing pre-download episode sizes
            for eps in [vec!["1".to_string()], vec!["1".to_string(), "2".to_string(), "3".to_string()]] {
                app.download_prompt = Some(DownloadQualityPrompt {
                    anime: app.selected_anime.clone().unwrap(),
                    episodes: eps,
                    probing: false,
                    probe_error: None,
                    probe_candidates: vec![StreamCandidate {
                        quality: "1080p".to_string(),
                        server: "krussdomi".to_string(),
                        video_url: "https://example.com/v.m3u8".to_string(),
                        referer: String::new(),
                        origin: String::new(),
                        is_hls: true,
                        audio_url: String::new(),
                        subtitle: crate::models::RawSubtitleRef::None,
                        skip_times: String::new(),
                        user_agent: String::new(),
                    }],
                    probe_sizes: vec![Some(256_901_120)],
                    probe_sizes_pending: 0,
                    available_qualities: vec!["best".to_string(), "1080p".to_string(), "720p".to_string()],
                    selected_quality: "1080p".to_string(),
                    selected_candidate_idx: Some(0),
                });
                let modal_input = egui::RawInput {
                    screen_rect: Some(egui::Rect::from_min_size(
                        egui::Pos2::ZERO,
                        egui::Vec2::new(1280.0, 800.0),
                    )),
                    ..Default::default()
                };
                let mut modal_out = ctx.run_ui(modal_input, |root_ui| {
                    app.render_app_frame(root_ui);
                });
                modal_out.textures_delta.clear();
                app.download_prompt = None;
            }
        }

        // Verify non-admin user cannot change sync server URL and can update their own 4-digit PIN locally
        let regular = app.accounts.add_user("Sami", "1234").unwrap();
        let regular_hash = hash_pin(&regular.id, "1234");
        app.sync_config.server_url.clear();
        app.logged_in_user = Some(regular.clone());
        app.logged_in_pin_hash = Some(regular_hash.clone());
        app.sync_url_input = "https://evil.example.com".to_string();
        app.save_sync_url_and_refresh(ctx.clone());
        assert!(app.sync_config.server_url.is_empty());

        // Wrong current PIN rejected
        app.profile_current_pin_input = "9999".to_string();
        app.profile_new_pin_input = "5678".to_string();
        app.profile_confirm_pin_input = "5678".to_string();
        app.change_own_pin_action(ctx.clone());
        assert!(app.profile_pin_error.is_some());
        assert!(app.accounts.verify_pin(&regular.id, "1234"));

        // Valid current PIN + matching new PIN succeeds
        app.profile_current_pin_input = "1234".to_string();
        app.profile_new_pin_input = "5678".to_string();
        app.profile_confirm_pin_input = "5678".to_string();
        app.change_own_pin_action(ctx.clone());
        assert!(app.profile_pin_error.is_none());
        assert!(app.accounts.verify_pin(&regular.id, "5678"));
        assert_eq!(app.logged_in_pin_hash.as_deref(), Some(hash_pin(&regular.id, "5678").as_str()));

        // Verify private login, generic errors, encrypted auto-login persistence & explicit logout
        app.switch_user_logout(ctx.clone());
        assert!(app.logged_in_user.is_none());
        assert!(SavedSession::load().is_none());

        // Unknown username vs wrong password must yield the exact same generic error
        app.login_username_input = "nonexistent_user".to_string();
        app.login_password_input = "5678".to_string();
        app.attempt_login_credentials(ctx.clone());
        let err_unknown = app.login_error.clone().expect("unknown user error");

        app.login_username_input = "Sami".to_string();
        app.login_password_input = "0000".to_string();
        app.attempt_login_credentials(ctx.clone());
        let err_wrong_pw = app.login_error.clone().expect("wrong password error");
        assert_eq!(err_unknown, err_wrong_pw);
        assert!(app.logged_in_user.is_none());

        // Valid login with Remember Me persists encrypted session
        app.login_username_input = "sami".to_string();
        app.login_password_input = "5678".to_string();
        app.login_remember_me = true;
        app.attempt_login_credentials(ctx.clone());
        let (acc, ph, _, rem) = app.pending_login_success.take().expect("login ready");
        app.login_loading_profile = None;
        app.finish_login(acc, ph, rem, ctx.clone());
        assert_eq!(app.logged_in_user.as_ref().unwrap().id, regular.id);
        assert!(SavedSession::load().is_some());

        // Simulated restart (offline) auto-logs directly back in without credentials
        app.logged_in_user = None;
        app.logged_in_pin_hash = None;
        assert!(app.try_restore_saved_session(ctx.clone()));
        assert_eq!(app.logged_in_user.as_ref().unwrap().id, regular.id);

        // Explicit logout clears persisted session and returns to empty login screen
        app.switch_user_logout(ctx.clone());
        assert!(app.logged_in_user.is_none());
        assert!(SavedSession::load().is_none());
        assert!(app.login_username_input.is_empty());
        assert!(app.login_password_input.is_empty());

        // Render private login screen cleanly in EN & AR
        for lang in [AppLanguage::English, AppLanguage::Arabic] {
            app.settings.language = lang;
            let login_input = egui::RawInput {
                screen_rect: Some(egui::Rect::from_min_size(
                    egui::Pos2::ZERO,
                    egui::Vec2::new(1280.0, 800.0),
                )),
                ..Default::default()
            };
            let mut out = ctx.run_ui(login_input, |root_ui| {
                app.render_app_frame(root_ui);
            });
            out.textures_delta.clear();
        }

        // Verify episode tiles rendered in a horizontal row never stack/overlap
        let ep_row_input = egui::RawInput {
            screen_rect: Some(egui::Rect::from_min_size(
                egui::Pos2::ZERO,
                egui::Vec2::new(1000.0, 400.0),
            )),
            ..Default::default()
        };
        let eps = vec!["1".to_string(), "2".to_string(), "3".to_string(), "4".to_string()];
        let mut ep_rects = Vec::new();
        let mut selected_set = HashSet::new();
        let mut ep_out = ctx.run_ui(ep_row_input, |root_ui| {
            egui::CentralPanel::default().show(root_ui, |ui| {
                ui.horizontal(|ui| {
                    ui.spacing_mut().item_spacing = Vec2::new(10.0, 10.0);
                    for (idx, ep) in eps.iter().enumerate() {
                        let r = views::details::render_episode_tile(
                            &mut app,
                            ui,
                            &ctx,
                            &anime,
                            &eps,
                            ep,
                            idx,
                            None,
                            None,
                            140.0,
                            false,
                            &mut selected_set,
                        );
                        ep_rects.push(r);
                    }
                });
            });
        });
        ep_out.textures_delta.clear();
        assert_eq!(ep_rects.len(), 4);
        for pair in ep_rects.windows(2) {
            assert!(
                pair[1].left() >= pair[0].right() + 9.0,
                "Episode tiles stacked/overlapped: {:?} vs {:?}",
                pair[0],
                pair[1]
            );
        }

        unsafe {
            match prev_data {
                Some(v) => std::env::set_var("XDG_DATA_HOME", v),
                None => std::env::remove_var("XDG_DATA_HOME"),
            }
            match prev_cfg {
                Some(v) => std::env::set_var("XDG_CONFIG_HOME", v),
                None => std::env::remove_var("XDG_CONFIG_HOME"),
            }
            match prev_cache {
                Some(v) => std::env::set_var("XDG_CACHE_HOME", v),
                None => std::env::remove_var("XDG_CACHE_HOME"),
            }
            match prev_state {
                Some(v) => std::env::set_var("XDG_STATE_HOME", v),
                None => std::env::remove_var("XDG_STATE_HOME"),
            }
        }
        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn default_download_dir_uses_e_ma_subfolder_and_allows_non_admin_custom_path() {
        let def = PathBuf::from(default_download_dir());
        assert_eq!(def.file_name().and_then(|s| s.to_str()), Some("E-MA"));
        if let Some(legacy) = legacy_plain_download_dir() {
            assert_eq!(def, PathBuf::from(legacy).join("E-MA"));
        }

        let tmp = std::env::temp_dir().join(format!("e_ma_dl_dir_test_{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&tmp);
        std::fs::create_dir_all(&tmp).unwrap();

        let custom_dir = tmp.join("CustomAnime");
        let mut settings = AppSettings::default();
        settings.download_dir = custom_dir.to_string_lossy().into_owned();
        settings.download_dir_customized = true;
        let encoded = serde_json::to_string(&settings).unwrap();
        let decoded: AppSettings = serde_json::from_str(&encoded).unwrap();
        assert_eq!(decoded.download_dir, custom_dir.to_string_lossy());
        assert!(decoded.download_dir_customized);

        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn batch_delete_saved_downloads_removes_selected_files_and_keeps_others() {
        let tmp = std::env::temp_dir().join(format!("e_ma_batch_del_{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&tmp);
        std::fs::create_dir_all(&tmp).unwrap();

        let mk_saved = |ep: &str| {
            let vp = tmp.join(format!("Episode {ep}.mp4"));
            let sp = tmp.join(format!("Episode {ep}.srt"));
            std::fs::write(&vp, b"video").unwrap();
            std::fs::write(&sp, b"1\n00:00:01,000 --> 00:00:02,000\ns\n").unwrap();
            SavedDownload {
                anime_id: "al::1".to_string(),
                anilist_id: "1".to_string(),
                title: "Test Show".to_string(),
                episode: ep.to_string(),
                video_path: vp,
                subtitle_path: Some(sp),
                downloaded_at: 1_700_000_000,
                file_size_bytes: 5,
                season_name: "Season 1".to_string(),
                skip_times: String::new(),
                duration_secs: None,
                mal_id: String::new(),
                has_embedded_subtitle: false,
                ..Default::default()
            }
        };

        let mut list = vec![mk_saved("01"), mk_saved("02"), mk_saved("03")];
        remove_saved_download(&mut list, &tmp.join("Episode 01.mp4")).unwrap();
        remove_saved_download(&mut list, &tmp.join("Episode 03.mp4")).unwrap();
        assert_eq!(list.len(), 1);
        assert_eq!(list[0].episode, "02");
        assert!(!tmp.join("Episode 01.mp4").exists());
        assert!(tmp.join("Episode 02.mp4").exists());
        assert!(!tmp.join("Episode 03.mp4").exists());

        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn startup_intro_renders_and_completes_cleanly() {
        let ctx = egui::Context::default();
        install_fonts(&ctx);
        let prev_theme = theme::active_theme();
        let prev_glass = theme::is_liquid_glass();

        let raw_input = egui::RawInput {
            screen_rect: Some(egui::Rect::from_min_size(
                egui::Pos2::ZERO,
                egui::Vec2::new(960.0, 640.0),
            )),
            ..Default::default()
        };

        for (glass, lang) in [
            (true, AppLanguage::English),
            (false, AppLanguage::Arabic),
        ] {
            theme::set_liquid_glass(glass);
            for theme_opt in [
                theme::AppTheme::Obsidian,
                theme::AppTheme::Crimson,
                theme::AppTheme::Cyan,
            ] {
                theme::set_active_theme(theme_opt);
                for (elapsed, expected_active) in [
                    (0.0_f32, true),
                    (0.45_f32, true),
                    (1.05_f32, true),
                    (1.40_f32, false),
                ] {
                    let mut active = false;
                    let mut out = ctx.run_ui(raw_input.clone(), |_root_ui| {
                        active = theme::render_launch_intro_overlay(
                            &ctx,
                            theme_opt,
                            lang,
                            crate::models::VERSION_NUMBER,
                            elapsed,
                        );
                    });
                    out.textures_delta.clear();
                    assert_eq!(
                        active, expected_active,
                        "intro state mismatch for glass={glass} lang={lang:?} theme={theme_opt:?} elapsed={elapsed}"
                    );
                }
            }
        }

        theme::set_active_theme(prev_theme);
        theme::set_liquid_glass(prev_glass);
    }

    #[test]
    fn status_banner_auto_dismisses_after_three_seconds() {
        let ctx = egui::Context::default();
        let (mut app, _) = build_test_app(&ctx);

        let t0 = Instant::now();
        app.status_banner = Some(("Loaded 9 episodes".to_string(), false, t0));
        assert_eq!(
            app.expire_status_banner_at(t0 + Duration::from_secs(2)),
            Some(Duration::from_secs(1))
        );
        assert!(app.status_banner.is_some());

        assert_eq!(
            app.expire_status_banner_at(t0 + Duration::from_secs(3)),
            None
        );
        assert!(app.status_banner.is_none());

        app.set_status("Saved successfully", false);
        let (msg, is_err, shown_at) = app.status_banner.as_ref().expect("status set").clone();
        assert_eq!(msg, "Saved successfully");
        assert!(!is_err);
        assert_eq!(
            app.expire_status_banner_at(shown_at + Duration::from_secs(2)),
            Some(Duration::from_secs(1))
        );
        assert!(app.status_banner.is_some());
        assert_eq!(
            app.expire_status_banner_at(shown_at + Duration::from_secs(3)),
            None
        );
        assert!(app.status_banner.is_none());
    }

    #[test]
    fn in_player_episode_switch_updates_now_playing_session_and_marks_re_resolve() {
        let ctx = egui::Context::default();
        let (mut app, _) = build_test_app(&ctx);

        let initial = app.active_session.as_ref().expect("initial session");
        assert_eq!(initial.episode, "1");
        assert!(!initial.needs_re_resolve);

        let seq_before = app.playback_request_seq;
        app.apply_in_player_episode_switch("2".to_string());
        let after_ep2 = app.active_session.as_ref().expect("session after ep 2");
        assert_eq!(after_ep2.episode, "2");
        assert!(after_ep2.needs_re_resolve);
        assert!(app.playback_request_seq > seq_before);

        app.apply_in_player_episode_switch("3".to_string());
        let after_ep3 = app.active_session.as_ref().expect("session after ep 3");
        assert_eq!(after_ep3.episode, "3");
        assert!(after_ep3.needs_re_resolve);
        assert_eq!(
            app.episode_transition_banner.as_ref().map(|(ep, _, _)| ep.as_str()),
            Some("3")
        );
    }
}
