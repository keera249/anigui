use crate::i18n::AppLanguage;
use crate::theme::AppTheme;
use serde::{Deserialize, Serialize};
use std::path::PathBuf;

pub const VERSION_NUMBER: &str = env!("CARGO_PKG_VERSION");
pub const DEFAULT_MIRURO_BASE: &str = "https://miruro.cx";
pub const DEFAULT_USER_AGENT: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum WatchMode {
    Sub,
    Dub,
}

impl WatchMode {
    pub fn as_str(&self) -> &'static str {
        match self {
            WatchMode::Sub => "sub",
            WatchMode::Dub => "dub",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum PlayerKind {
    Mpv,
    FlatpakMpv,
    Vlc,
    Syncplay,
    Download,
    Debug,
}

impl PlayerKind {
    pub fn label(&self) -> &'static str {
        match self {
            PlayerKind::Mpv => "mpv",
            PlayerKind::FlatpakMpv => "Flatpak mpv",
            PlayerKind::Vlc => "VLC",
            PlayerKind::Syncplay => "Syncplay",
            PlayerKind::Download => "Download Only",
            PlayerKind::Debug => "Debug Inspector",
        }
    }

    pub fn all() -> &'static [PlayerKind] {
        &[
            PlayerKind::Mpv,
            PlayerKind::FlatpakMpv,
            PlayerKind::Vlc,
            PlayerKind::Syncplay,
            PlayerKind::Download,
            PlayerKind::Debug,
        ]
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default, Serialize, Deserialize)]
pub enum MediaKind {
    #[default]
    Anime,
    Movie,
    Series,
}

impl MediaKind {
    pub fn is_movie(self) -> bool {
        matches!(self, MediaKind::Movie)
    }

    pub fn is_series(self) -> bool {
        matches!(self, MediaKind::Series)
    }

    pub fn is_anime(self) -> bool {
        matches!(self, MediaKind::Anime)
    }

    pub fn is_cinema(self) -> bool {
        !matches!(self, MediaKind::Anime)
    }

    pub fn label(self) -> &'static str {
        match self {
            MediaKind::Anime => "Anime",
            MediaKind::Movie => "Movies",
            MediaKind::Series => "Series",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default)]
pub enum MediaFilter {
    #[default]
    All,
    Anime,
    Movie,
    Series,
}

impl MediaFilter {
    pub fn matches(self, kind: MediaKind) -> bool {
        match self {
            MediaFilter::All => true,
            MediaFilter::Anime => kind == MediaKind::Anime,
            MediaFilter::Movie => kind == MediaKind::Movie,
            MediaFilter::Series => kind == MediaKind::Series,
        }
    }

    pub fn all() -> &'static [MediaFilter] {
        &[
            MediaFilter::All,
            MediaFilter::Anime,
            MediaFilter::Movie,
            MediaFilter::Series,
        ]
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SeriesEpisodeMeta {
    pub season: u32,
    pub episode: u32,
    pub token: String,
    pub title: String,
    #[serde(default)]
    pub overview: Option<String>,
    #[serde(default)]
    pub released: Option<String>,
    #[serde(default)]
    pub thumbnail: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Default, Serialize, Deserialize)]
pub struct AnimeSearchResult {
    /// Canonical identifier: `<anilist_id>:<miruro_id>:<mal_id>` for anime, or `mv_<imdb>` / `tv_<imdb>` for movies/series
    pub anime_id: String,
    pub anilist_id: String,
    pub miruro_id: String,
    pub mal_id: String,
    pub title: String,
    #[serde(default)]
    pub english_title: Option<String>,
    #[serde(default)]
    pub romaji_title: Option<String>,
    #[serde(default)]
    pub format: Option<String>,
    #[serde(default)]
    pub cover_url: Option<String>,
    #[serde(default)]
    pub banner_url: Option<String>,
    #[serde(default, alias = "average_score")]
    pub score: Option<u8>,
    #[serde(default, alias = "episodes_count")]
    pub total_episodes: Option<u32>,
    #[serde(default)]
    pub season_year: Option<u32>,
    #[serde(default)]
    pub genres: Vec<String>,
    #[serde(default)]
    pub description: Option<String>,
    #[serde(default)]
    pub media_kind: MediaKind,
    #[serde(default)]
    pub imdb_id: Option<String>,
    #[serde(default)]
    pub tmdb_id: Option<String>,
}

fn non_empty_opt(opt: &Option<String>) -> Option<String> {
    opt.as_ref()
        .map(|s| s.trim())
        .filter(|s| !s.is_empty())
        .map(|s| s.to_string())
}

impl AnimeSearchResult {
    pub fn normalized_for_sync(&self) -> Self {
        let mut out = self.clone();
        out.english_title = non_empty_opt(&out.english_title);
        out.romaji_title = non_empty_opt(&out.romaji_title);
        out.format = non_empty_opt(&out.format);
        out.cover_url = non_empty_opt(&out.cover_url);
        out.banner_url = non_empty_opt(&out.banner_url);
        out.description = non_empty_opt(&out.description);
        out.imdb_id = non_empty_opt(&out.imdb_id);
        out.tmdb_id = non_empty_opt(&out.tmdb_id);
        out
    }

    pub fn inferred_media_kind(&self) -> MediaKind {
        if self.media_kind != MediaKind::Anime {
            return self.media_kind;
        }
        if self.anilist_id.starts_with("mv_") {
            MediaKind::Movie
        } else if self.anilist_id.starts_with("tv_") {
            MediaKind::Series
        } else {
            MediaKind::Anime
        }
    }

    pub fn is_movie(&self) -> bool {
        self.inferred_media_kind() == MediaKind::Movie
    }

    pub fn is_movie_display(&self) -> bool {
        self.is_movie()
            || (self
                .format
                .as_deref()
                .is_some_and(|f| f.eq_ignore_ascii_case("MOVIE"))
                && self.total_episodes.unwrap_or(1) <= 1)
    }

    pub fn is_series(&self) -> bool {
        self.inferred_media_kind() == MediaKind::Series
    }

    pub fn is_cinema(&self) -> bool {
        self.inferred_media_kind().is_cinema()
    }
}

pub fn resolve_media_kind_for_filter(raw_id: &str, item: Option<&AnimeSearchResult>) -> MediaKind {
    let clean = raw_id
        .trim()
        .strip_prefix("al:")
        .unwrap_or(raw_id.trim())
        .split("::")
        .next()
        .unwrap_or("")
        .trim()
        .to_ascii_lowercase();
    if clean.starts_with("mv_") {
        return MediaKind::Movie;
    }
    if clean.starts_with("tv_") {
        return MediaKind::Series;
    }
    if let Some(a) = item {
        if a.media_kind != MediaKind::Anime {
            return a.media_kind;
        }
        let fmt = a.format.as_deref().unwrap_or("").trim().to_ascii_uppercase();
        if fmt == "SERIES" {
            return MediaKind::Series;
        }
        let is_non_anime = a.imdb_id.as_deref().is_some_and(|s| !s.trim().is_empty())
            || (!clean.is_empty()
                && !clean.bytes().all(|b| b.is_ascii_digit())
                && a.miruro_id.trim().is_empty()
                && a.mal_id.trim().is_empty());
        if is_non_anime {
            if fmt == "MOVIE" {
                return MediaKind::Movie;
            }
            if fmt == "TV" || fmt == "SERIES" {
                return MediaKind::Series;
            }
        }
    }
    MediaKind::Anime
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct LatestEpisodeAlert {
    pub anilist_id: String,
    pub title: String,
    pub latest_ep: String,
    pub watched_ep: Option<String>,
    pub total_count: usize,
    pub episodes: Vec<String>,
    #[serde(default)]
    pub aired_at: Option<u64>,
    #[serde(default)]
    pub source_anilist_id: Option<String>,
    pub anime: AnimeSearchResult,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub enum RawSubtitleRef {
    None,
    NativeArabic(String),
    AutoTranslateEnglish(String),
}

impl RawSubtitleRef {
    pub fn badge_label(&self) -> &'static str {
        match self {
            RawSubtitleRef::NativeArabic(_) => "AR Native",
            RawSubtitleRef::AutoTranslateEnglish(_) => "EN -> AR Auto",
            RawSubtitleRef::None => "No Stream Sub",
        }
    }

    pub fn is_native_arabic(&self) -> bool {
        matches!(self, RawSubtitleRef::NativeArabic(_))
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct StreamCandidate {
    pub quality: String,
    pub server: String,
    pub video_url: String,
    pub referer: String,
    pub origin: String,
    pub is_hls: bool,
    pub audio_url: String,
    pub subtitle: RawSubtitleRef,
    #[serde(default)]
    pub skip_times: String,
    #[serde(default)]
    pub user_agent: String,
}

impl StreamCandidate {
    pub fn quality_rank(&self) -> u32 {
        self.quality
            .trim_end_matches('p')
            .parse::<u32>()
            .unwrap_or(0)
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ResolvedSubtitle {
    None,
    RemoteNativeArabic(String),
    LocalExternalArabic {
        path: PathBuf,
        provider: String,
        sync_note: Option<String>,
    },
    LocalTranslatedArabic { path: PathBuf, cached: bool },
}

impl ResolvedSubtitle {
    pub fn as_player_arg(&self) -> Option<String> {
        match self {
            ResolvedSubtitle::None => None,
            ResolvedSubtitle::RemoteNativeArabic(url) => Some(url.clone()),
            ResolvedSubtitle::LocalExternalArabic { path, .. } => {
                Some(path.to_string_lossy().into_owned())
            }
            ResolvedSubtitle::LocalTranslatedArabic { path, .. } => {
                Some(path.to_string_lossy().into_owned())
            }
        }
    }

    pub fn summary(&self) -> String {
        match self {
            ResolvedSubtitle::None => "None (no Arabic subtitles found)".to_string(),
            ResolvedSubtitle::RemoteNativeArabic(url) => format!("Native Arabic stream subtitle ({url})"),
            ResolvedSubtitle::LocalExternalArabic {
                path,
                provider,
                sync_note,
            } => {
                if let Some(note) = sync_note {
                    format!(
                        "Human Arabic subtitle via {provider} [{note}] ({})",
                        path.display()
                    )
                } else {
                    format!("Human Arabic subtitle via {provider} ({})", path.display())
                }
            }
            ResolvedSubtitle::LocalTranslatedArabic { path, cached } => {
                if *cached {
                    format!("Cached auto-translated Arabic subtitle ({})", path.display())
                } else {
                    format!("Auto-translated Arabic subtitle ({})", path.display())
                }
            }
        }
    }
}

#[derive(Debug, Clone)]
pub struct PlaybackSession {
    pub anime: AnimeSearchResult,
    pub episode: String,
    pub episodes: Vec<String>,
    pub mode: WatchMode,
    pub candidates: Vec<StreamCandidate>,
    pub selected_index: usize,
    pub resolved_subtitle: ResolvedSubtitle,
    pub manual_sub_shift_ms: i64,
    pub needs_re_resolve: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ResumeInfo {
    pub pos_secs: f64,
    pub duration_secs: f64,
    pub saved_at: u64,
    pub pos_str: String,
}

impl ResumeInfo {
    pub fn progress_fraction(&self) -> f32 {
        if self.duration_secs > 0.0 {
            (self.pos_secs / self.duration_secs).clamp(0.0, 1.0) as f32
        } else {
            0.0
        }
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct HistoryEntry {
    pub ep_no: String,
    pub anilist_id: String,
    pub title: String,
    pub timestamp: u64,
    pub resume: Option<ResumeInfo>,
}

impl HistoryEntry {
    pub fn is_resume(&self) -> bool {
        self.resume.is_some()
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct NextEpisodeCountdown {
    pub english_title: String,
    pub romaji_title: String,
    pub status: String,
    pub next_sub_ep: Option<String>,
    pub next_sub_countdown: Option<String>,
    pub next_dub_ep: Option<String>,
    pub next_dub_countdown: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct FranchiseEntry {
    pub anilist_id: String,
    pub title: String,
    pub english_title: Option<String>,
    pub romaji_title: Option<String>,
    pub format: Option<String>,
    pub relation_type: String,
    pub season_year: Option<u32>,
    pub start_date: (Option<u32>, Option<u32>, Option<u32>),
    pub total_episodes: Option<u32>,
    pub score: Option<u8>,
    pub cover_url: Option<String>,
    pub genres: Vec<String>,
    pub description: Option<String>,
    #[serde(default)]
    pub mal_id: String,
    #[serde(default)]
    pub media_kind: MediaKind,
    #[serde(default)]
    pub imdb_id: Option<String>,
    #[serde(default)]
    pub tmdb_id: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct FranchiseEdge {
    pub from_id: String,
    pub to_id: String,
    pub relation_type: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct FranchiseGraph {
    #[serde(default)]
    pub entries: Vec<FranchiseEntry>,
    #[serde(default)]
    pub edges: Vec<FranchiseEdge>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum WatchOrderMode {
    #[default]
    WatchOrder,
    ReleaseOrder,
}

#[derive(Debug, Clone)]
pub struct WatchOrderNode {
    pub entry: FranchiseEntry,
    pub order_number: usize,
    pub relation_tag: String,
}

#[derive(Debug, Clone, Default)]
pub struct WatchOrderResult {
    pub main_story: Vec<WatchOrderNode>,
    pub side_stories: Vec<WatchOrderNode>,
    pub release_order: Vec<FranchiseEntry>,
}

impl FranchiseEntry {
    pub fn is_movie_display(&self) -> bool {
        self.media_kind == MediaKind::Movie
            || (self.format.as_deref() == Some("MOVIE") && self.total_episodes.unwrap_or(1) <= 1)
    }

    pub fn to_anime_search_result(&self) -> AnimeSearchResult {
        let is_movie = self.media_kind == MediaKind::Movie || self.anilist_id.starts_with("mv_");
        let id_norm = if is_movie {
            self.imdb_id
                .as_deref()
                .filter(|s| !s.is_empty())
                .map(|i| format!("mv_{i}"))
                .unwrap_or_else(|| self.anilist_id.clone())
        } else {
            self.anilist_id.clone()
        };
        AnimeSearchResult {
            anime_id: if is_movie {
                id_norm.clone()
            } else {
                format!("{}::{}", self.anilist_id, self.mal_id)
            },
            anilist_id: id_norm,
            miruro_id: String::new(),
            mal_id: self.mal_id.clone(),
            title: self.title.clone(),
            english_title: self.english_title.clone(),
            romaji_title: self.romaji_title.clone(),
            format: self.format.clone(),
            cover_url: self.cover_url.clone(),
            banner_url: None,
            score: self.score,
            total_episodes: self.total_episodes,
            season_year: self.season_year,
            genres: self.genres.clone(),
            description: self.description.clone(),
            media_kind: self.media_kind,
            imdb_id: self.imdb_id.clone(),
            tmdb_id: self.tmdb_id.clone(),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum DiscoveryCategory {
    LatestReleases,
    Trending,
    TopRated,
}

#[derive(Debug, Clone, Default)]
pub struct DiscoveryFeed {
    pub latest_releases: Vec<AnimeSearchResult>,
    pub trending: Vec<AnimeSearchResult>,
    pub top_rated: Vec<AnimeSearchResult>,
}

impl DiscoveryFeed {
    pub fn items(&self, category: DiscoveryCategory) -> &[AnimeSearchResult] {
        match category {
            DiscoveryCategory::LatestReleases => &self.latest_releases,
            DiscoveryCategory::Trending => &self.trending,
            DiscoveryCategory::TopRated => &self.top_rated,
        }
    }

    pub fn items_mut(&mut self, category: DiscoveryCategory) -> &mut Vec<AnimeSearchResult> {
        match category {
            DiscoveryCategory::LatestReleases => &mut self.latest_releases,
            DiscoveryCategory::Trending => &mut self.trending,
            DiscoveryCategory::TopRated => &mut self.top_rated,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum DownloadsViewMode {
    #[default]
    Grid,
    Deck,
    List,
}

fn default_true() -> bool {
    true
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AppSettings {
    pub miruro_base: String,
    pub mode: WatchMode,
    pub quality: String,
    pub exact_match: bool,
    pub skip_intro: bool,
    pub no_detach: bool,
    pub exit_after_play: bool,
    pub log_episode: bool,
    pub player: PlayerKind,
    pub player_extra_flags: String,
    pub download_dir: String,
    #[serde(default)]
    pub download_dir_customized: bool,
    pub tmp_dir: String,
    #[serde(default = "default_true")]
    pub auto_sub_sync: bool,
    #[serde(default)]
    pub default_sub_delay_secs: f32,
    #[serde(default)]
    pub language: AppLanguage,
    #[serde(default)]
    pub theme: AppTheme,
    #[serde(default)]
    pub theme_default_migrated_obsidian: bool,
    #[serde(default = "default_true")]
    pub liquid_glass: bool,
    #[serde(default)]
    pub downloads_view_mode: DownloadsViewMode,
    #[serde(default = "default_true")]
    pub notify_social: bool,
    #[serde(default = "default_true")]
    pub auto_clean_downloads: bool,
    #[serde(default)]
    pub smart_rolling_downloads: bool,
    #[serde(default = "default_true")]
    pub smart_rolling_wifi_only: bool,
    #[serde(default)]
    pub night_audio_mode: bool,
    #[serde(default)]
    pub developer_debug_mode: bool,
}

pub fn legacy_plain_download_dir() -> Option<String> {
    dirs::download_dir()
        .or_else(|| dirs::home_dir().map(|h| h.join("Downloads")).filter(|p| p.is_dir()))
        .map(|p| p.to_string_lossy().into_owned())
}

pub fn default_download_dir() -> String {
    std::env::var("ANI_CLI_DOWNLOAD_DIR").unwrap_or_else(|_| {
        dirs::download_dir()
            .or_else(|| dirs::home_dir().map(|h| h.join("Downloads")))
            .or_else(dirs::home_dir)
            .unwrap_or_else(|| std::path::PathBuf::from("."))
            .join("E-MA")
            .to_string_lossy()
            .into_owned()
    })
}

impl Default for AppSettings {
    fn default() -> Self {
        let mode = match std::env::var("ANI_CLI_MODE").as_deref() {
            Ok("dub") => WatchMode::Dub,
            _ => WatchMode::Sub,
        };
        let download_dir = default_download_dir();
        let tmp_dir = std::env::var("ANI_CLI_TMP_DIR")
            .unwrap_or_else(|_| std::env::temp_dir().to_string_lossy().into_owned());
        let log_episode = std::env::var("ANI_CLI_LOG")
            .map(|v| v != "0")
            .unwrap_or(true);
        let quality = std::env::var("ANI_CLI_QUALITY").unwrap_or_else(|_| "best".to_string());
        let exact_match = std::env::var("ANI_CLI_EXACT")
            .map(|v| v == "1")
            .unwrap_or(false);
        let skip_intro = std::env::var("ANI_CLI_SKIP_INTRO")
            .map(|v| v == "1")
            .unwrap_or(false);
        let no_detach = std::env::var("ANI_CLI_NO_DETACH")
            .map(|v| v == "1")
            .unwrap_or(false);
        let exit_after_play = std::env::var("ANI_CLI_EXIT_AFTER_PLAY")
            .map(|v| v == "1")
            .unwrap_or(false);
        let player_extra_flags = std::env::var("ANI_CLI_PLAYER_FLAGS").unwrap_or_default();
        let player = match std::env::var("ANI_CLI_PLAYER").as_deref() {
            Ok("debug") => PlayerKind::Debug,
            Ok("download") => PlayerKind::Download,
            Ok(s) if s.contains("vlc") => PlayerKind::Vlc,
            Ok(s) if s.contains("syncplay") => PlayerKind::Syncplay,
            Ok(s) if s.contains("flatpak") => PlayerKind::FlatpakMpv,
            _ => PlayerKind::Mpv,
        };

        Self {
            miruro_base: DEFAULT_MIRURO_BASE.to_string(),
            mode,
            quality,
            exact_match,
            skip_intro,
            no_detach,
            exit_after_play,
            log_episode,
            player,
            player_extra_flags,
            download_dir,
            download_dir_customized: false,
            tmp_dir,
            auto_sub_sync: true,
            default_sub_delay_secs: 0.0,
            language: AppLanguage::English,
            theme: AppTheme::default(),
            theme_default_migrated_obsidian: true,
            liquid_glass: true,
            downloads_view_mode: DownloadsViewMode::Grid,
            notify_social: true,
            auto_clean_downloads: true,
            smart_rolling_downloads: false,
            smart_rolling_wifi_only: true,
            night_audio_mode: false,
            developer_debug_mode: false,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct TimestampBookmark {
    pub id: String,
    pub media_id: String,
    #[serde(default)]
    pub anime_id: String,
    #[serde(default = "default_bookmark_media_type")]
    pub media_type: String,
    pub title: String,
    #[serde(default)]
    pub episode_label: String,
    #[serde(default)]
    pub episode_number: String,
    #[serde(default)]
    pub timestamp_sec: u64,
    #[serde(default)]
    pub poster_url: Option<String>,
    #[serde(default)]
    pub note: String,
    #[serde(default)]
    pub created_at: u64,
    #[serde(default)]
    pub updated_at: u64,
}

fn default_bookmark_media_type() -> String {
    "anime".to_string()
}

fn default_watched_true() -> bool {
    true
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct WatchedEpisodeEntry {
    #[serde(default = "default_watched_true")]
    pub watched: bool,
    #[serde(
        default,
        alias = "updatedAt",
        alias = "updated_at",
        alias = "watched_at"
    )]
    pub completed_at: u64,
    #[serde(default)]
    pub auto_cascaded: bool,
}

impl Default for WatchedEpisodeEntry {
    fn default() -> Self {
        Self {
            watched: true,
            completed_at: 0,
            auto_cascaded: false,
        }
    }
}

pub fn normalize_watched_media_id(raw: &str) -> String {
    let trimmed = raw.trim();
    let no_prefix = trimmed.strip_prefix("al:").unwrap_or(trimmed);
    no_prefix
        .split("::")
        .next()
        .unwrap_or("")
        .split(':')
        .next()
        .unwrap_or("")
        .trim()
        .to_string()
}

pub fn normalize_watched_episode_token(ep_no: &str) -> String {
    let ascii: String = ep_no
        .trim()
        .chars()
        .map(|c| match c {
            '\u{0660}'..='\u{0669}' => char::from(b'0' + (c as u32 - 0x0660) as u8),
            '\u{06F0}'..='\u{06F9}' => char::from(b'0' + (c as u32 - 0x06F0) as u8),
            '\u{FF10}'..='\u{FF19}' => char::from(b'0' + (c as u32 - 0xFF10) as u8),
            _ => c,
        })
        .collect();
    let clean = ascii.trim();
    if clean.is_empty() {
        return String::new();
    }
    if let Some((s, e)) = crate::cinema::parse_season_episode_token(clean) {
        return format!("S{s:02}E{e:02}");
    }
    clean.to_string()
}

pub fn watched_episode_key(media_id: &str, ep_no: &str) -> String {
    let clean_id = normalize_watched_media_id(media_id);
    let clean_ep = normalize_watched_episode_token(ep_no);
    if clean_id.is_empty() || clean_ep.is_empty() {
        return String::new();
    }
    format!("{clean_id}::{clean_ep}")
}

/// Returns all episodes in the same season strictly preceding `target_ep`.
/// Never includes `target_ep` itself or any episode after it.
pub fn preceding_episodes_in_season(season_eps: &[String], target_ep: &str) -> Vec<String> {
    let target = target_ep.trim();
    if target.is_empty() {
        return Vec::new();
    }
    if let Some((target_season, target_num)) = crate::cinema::parse_season_episode_token(target) {
        if !season_eps.is_empty() {
            let mut out = Vec::new();
            for ep in season_eps {
                let tok = ep.trim();
                if tok == target {
                    continue;
                }
                if let Some((s, e)) = crate::cinema::parse_season_episode_token(tok) {
                    if s == target_season && e < target_num {
                        out.push(tok.to_string());
                    }
                }
            }
            return out;
        }
        if target_num > 1 {
            return (1..target_num)
                .map(|n| format!("S{target_season:02}E{n:02}"))
                .collect();
        }
        return Vec::new();
    }

    if !season_eps.is_empty() {
        if let Ok(target_num) = target.parse::<f64>() {
            return season_eps
                .iter()
                .filter_map(|ep| {
                    let tok = ep.trim();
                    if tok == target {
                        return None;
                    }
                    let n = tok.parse::<f64>().ok()?;
                    (n < target_num).then(|| tok.to_string())
                })
                .collect();
        }
        if let Some(idx) = season_eps.iter().position(|e| e.trim() == target) {
            return season_eps[..idx]
                .iter()
                .map(|e| e.trim().to_string())
                .filter(|e| !e.is_empty())
                .collect();
        }
        return Vec::new();
    }

    if let Ok(n) = target.parse::<u32>() {
        if n > 1 {
            return (1..n).map(|i| i.to_string()).collect();
        }
    }
    Vec::new()
}

/// Computes the "Next Up" episode: the first unwatched, non-in-progress episode
/// strictly after the latest watched or in-progress episode in `season_eps`.
pub fn compute_next_up_episode(
    season_eps: &[String],
    watched_eps: &std::collections::HashSet<String>,
    in_progress_eps: &std::collections::HashSet<String>,
) -> Option<String> {
    let last_active_idx = season_eps
        .iter()
        .rposition(|ep| {
            let tok = ep.trim();
            watched_eps.contains(tok) || in_progress_eps.contains(tok)
        })?;
    season_eps[last_active_idx + 1..]
        .iter()
        .find(|ep| {
            let tok = ep.trim();
            !watched_eps.contains(tok) && !in_progress_eps.contains(tok)
        })
        .map(|ep| ep.trim().to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn test_item(id: &str, fmt: Option<&str>, kind: MediaKind, imdb: Option<&str>) -> AnimeSearchResult {
        AnimeSearchResult {
            anime_id: if kind.is_cinema() { id.into() } else { format!("{id}::") },
            anilist_id: id.into(),
            miruro_id: String::new(),
            mal_id: String::new(),
            title: "Test".into(),
            english_title: None,
            romaji_title: None,
            format: fmt.map(str::to_string),
            cover_url: None,
            banner_url: None,
            score: None,
            total_episodes: None,
            season_year: None,
            genres: Vec::new(),
            description: None,
            media_kind: kind,
            imdb_id: imdb.map(str::to_string),
            tmdb_id: None,
        }
    }

    #[test]
    fn resolve_media_kind_for_filter_normalizes_anime_ova_ona_movies_and_series() {
        let tv_anime = test_item("21", Some("TV"), MediaKind::Anime, None);
        assert_eq!(resolve_media_kind_for_filter("21", Some(&tv_anime)), MediaKind::Anime);

        let ova_anime = test_item("99", Some("OVA"), MediaKind::Anime, None);
        assert_eq!(resolve_media_kind_for_filter("al:99", Some(&ova_anime)), MediaKind::Anime);

        let ona_anime = test_item("100", Some("ONA"), MediaKind::Anime, None);
        assert_eq!(resolve_media_kind_for_filter("al:100", Some(&ona_anime)), MediaKind::Anime);

        assert_eq!(resolve_media_kind_for_filter("mv_tt1234", None), MediaKind::Movie);
        assert_eq!(resolve_media_kind_for_filter("tv_tt5678", None), MediaKind::Series);

        let imdb_series = test_item("999", Some("SERIES"), MediaKind::Anime, Some("tt999"));
        assert_eq!(resolve_media_kind_for_filter("999", Some(&imdb_series)), MediaKind::Series);
    }

    #[test]
    fn preceding_episodes_and_next_up_handle_anime_and_series_seasons() {
        let anime_eps: Vec<String> = (1..=13).map(|n| n.to_string()).collect();
        assert_eq!(
            preceding_episodes_in_season(&anime_eps, "5"),
            vec!["1", "2", "3", "4"]
        );
        assert!(preceding_episodes_in_season(&anime_eps, "1").is_empty());

        let watched: std::collections::HashSet<String> =
            ["1", "2", "3", "4", "5"].into_iter().map(str::to_string).collect();
        let in_prog = std::collections::HashSet::new();
        assert_eq!(
            compute_next_up_episode(&anime_eps, &watched, &in_prog).as_deref(),
            Some("6")
        );

        let empty_watched = std::collections::HashSet::new();
        assert_eq!(compute_next_up_episode(&anime_eps, &empty_watched, &in_prog), None);

        // Series scoped strictly to the same season
        let series_eps: Vec<String> = vec![
            "S01E01", "S01E02", "S02E01", "S02E02", "S02E03", "S02E04",
        ]
        .into_iter()
        .map(str::to_string)
        .collect();
        assert_eq!(
            preceding_episodes_in_season(&series_eps, "S02E03"),
            vec!["S02E01", "S02E02"]
        );
        assert_eq!(
            watched_episode_key("al:tv_tt0944947::", "S02E03"),
            "tv_tt0944947::S02E03"
        );
    }

    #[test]
    fn all_themes_define_unique_episode_watched_tokens_and_obsidian_is_emerald() {
        use crate::theme::AppTheme;
        assert_eq!(
            AppTheme::Obsidian.ep_watched_accent(),
            egui::Color32::from_rgb(16, 185, 129)
        );
        let accents: std::collections::HashSet<egui::Color32> = AppTheme::ALL
            .iter()
            .map(|t| t.ep_watched_accent())
            .collect();
        assert_eq!(accents.len(), AppTheme::ALL.len());
    }
}
