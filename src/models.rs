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

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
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
}

impl FranchiseEntry {
    pub fn to_anime_search_result(&self) -> AnimeSearchResult {
        AnimeSearchResult {
            anime_id: format!("{}::", self.anilist_id),
            anilist_id: self.anilist_id.clone(),
            miruro_id: String::new(),
            mal_id: String::new(),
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
            media_kind: MediaKind::Anime,
            imdb_id: None,
            tmdb_id: None,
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
    #[serde(default = "default_true")]
    pub liquid_glass: bool,
    #[serde(default)]
    pub downloads_view_mode: DownloadsViewMode,
    #[serde(default = "default_true")]
    pub notify_social: bool,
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
            liquid_glass: true,
            downloads_view_mode: DownloadsViewMode::Grid,
            notify_social: true,
        }
    }
}
