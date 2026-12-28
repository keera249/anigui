use crate::history::{state_home_dir, unix_now};
use crate::models::AnimeSearchResult;
use anyhow::Result;
use regex::Regex;
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, HashMap, HashSet};
use std::path::{Path, PathBuf};
use std::sync::OnceLock;
use std::time::UNIX_EPOCH;

pub const AUTO_CLEAN_UNOPENED_SECS: i64 = 86_400;

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct SavedDownload {
    pub anime_id: String,
    pub anilist_id: String,
    pub title: String,
    pub episode: String,
    pub video_path: PathBuf,
    #[serde(default)]
    pub subtitle_path: Option<PathBuf>,
    #[serde(default)]
    pub downloaded_at: u64,
    #[serde(default)]
    pub file_size_bytes: u64,
    #[serde(default)]
    pub season_name: String,
    #[serde(default)]
    pub skip_times: String,
    #[serde(default)]
    pub duration_secs: Option<f64>,
    #[serde(default)]
    pub mal_id: String,
    #[serde(default)]
    pub has_embedded_subtitle: bool,
    #[serde(default)]
    pub progress_percent: f32,
    #[serde(default)]
    pub last_opened_at: i64,
    #[serde(default)]
    pub reached_90_at: Option<i64>,
    #[serde(default)]
    pub pinned: bool,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct EpisodeSidecarMeta {
    #[serde(default)]
    pub anime_id: String,
    #[serde(default)]
    pub anilist_id: String,
    #[serde(default)]
    pub mal_id: String,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub season_name: String,
    #[serde(default)]
    pub episode: String,
    #[serde(default)]
    pub skip_times: String,
    #[serde(default)]
    pub duration_secs: Option<f64>,
    #[serde(default)]
    pub has_embedded_subtitle: bool,
    #[serde(default)]
    pub progress_percent: f32,
    #[serde(default)]
    pub last_opened_at: i64,
    #[serde(default)]
    pub reached_90_at: Option<i64>,
    #[serde(default)]
    pub pinned: bool,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
struct SavedDownloadsManifest {
    version: u32,
    items: Vec<SavedDownload>,
}

pub fn sanitize_path_component(raw: &str) -> String {
    let replaced: String = raw
        .chars()
        .map(|c| {
            if c.is_control() || matches!(c, '<' | '>' | ':' | '"' | '/' | '\\' | '|' | '?' | '*') {
                '_'
            } else {
                c
            }
        })
        .collect();
    let collapsed = replaced.split_whitespace().collect::<Vec<_>>().join(" ");
    let trimmed = collapsed.trim_matches(|c: char| c == ' ' || c == '.');
    if trimmed.is_empty() {
        return "Unknown".to_string();
    }
    let upper = trimmed.to_ascii_uppercase();
    let is_reserved = matches!(
        upper.as_str(),
        "CON"
            | "PRN"
            | "AUX"
            | "NUL"
            | "COM1"
            | "COM2"
            | "COM3"
            | "COM4"
            | "COM5"
            | "COM6"
            | "COM7"
            | "COM8"
            | "COM9"
            | "LPT1"
            | "LPT2"
            | "LPT3"
            | "LPT4"
            | "LPT5"
            | "LPT6"
            | "LPT7"
            | "LPT8"
            | "LPT9"
    );
    if is_reserved {
        format!("{trimmed}_")
    } else {
        trimmed.to_string()
    }
}

pub fn sanitize_filename(raw: &str) -> String {
    sanitize_path_component(raw)
}

pub fn resolve_anime_folder_and_season(anime: &AnimeSearchResult) -> (String, String) {
    static RE_SEASON_NUM: OnceLock<Regex> = OnceLock::new();
    static RE_ORDINAL_SEASON: OnceLock<Regex> = OnceLock::new();
    static RE_FINAL_SEASON: OnceLock<Regex> = OnceLock::new();

    let re_season_num = RE_SEASON_NUM.get_or_init(|| {
        Regex::new(r"(?i)^(.+?)(?:[:\s-]+)(Season\s+\d+(?:\s*Part\s*\d+)?)(?:\s*[:\-]\s*(.+))?$")
            .unwrap()
    });
    let re_ordinal_season = RE_ORDINAL_SEASON.get_or_init(|| {
        Regex::new(r"(?i)^(.+?)\s+(\d+)(?:st|nd|rd|th)\s+Season(?:\s*[:\-]\s*(.+))?$").unwrap()
    });
    let re_final_season = RE_FINAL_SEASON.get_or_init(|| {
        Regex::new(r"(?i)^(.+?)(?:[:\s-]+)(The\s+Final\s+Season(?:\s*Part\s*\d+)?)(?:\s*[:\-]\s*(.+))?$")
            .unwrap()
    });

    let raw_title = anime.title.trim();
    let (base_title, season_raw) = if let Some(cap) = re_season_num.captures(raw_title) {
        let base = cap[1].trim();
        let season = match cap.get(3).map(|m| m.as_str().trim()).filter(|s| !s.is_empty()) {
            Some(sub) => format!("{} - {sub}", cap[2].trim()),
            None => cap[2].trim().to_string(),
        };
        (base.to_string(), season)
    } else if let Some(cap) = re_ordinal_season.captures(raw_title) {
        let base = cap[1].trim();
        let num = &cap[2];
        let season = match cap.get(3).map(|m| m.as_str().trim()).filter(|s| !s.is_empty()) {
            Some(sub) => format!("Season {num} - {sub}"),
            None => format!("Season {num}"),
        };
        (base.to_string(), season)
    } else if let Some(cap) = re_final_season.captures(raw_title) {
        let base = cap[1].trim();
        let season = match cap.get(3).map(|m| m.as_str().trim()).filter(|s| !s.is_empty()) {
            Some(sub) => format!("{} - {sub}", cap[2].trim()),
            None => cap[2].trim().to_string(),
        };
        (base.to_string(), season)
    } else {
        let default_season = match anime.format.as_deref().unwrap_or("") {
            "MOVIE" => "Movies",
            "OVA" => "OVAs",
            "SPECIAL" => "Specials",
            _ => "Season 1",
        };
        (raw_title.to_string(), default_season.to_string())
    };

    (
        sanitize_path_component(&base_title),
        sanitize_path_component(&season_raw),
    )
}

pub fn format_episode_filename_stem(ep_no: &str) -> String {
    let trimmed = ep_no.trim();
    if let Ok(n) = trimmed.parse::<u32>() {
        format!("Episode {n:02}")
    } else if let Some((int_part, frac_part)) = trimmed.split_once('.') {
        if let Ok(n) = int_part.parse::<u32>() {
            return format!("Episode {n:02}.{frac_part}");
        }
        format!("Episode {}", sanitize_path_component(trimmed))
    } else {
        format!("Episode {}", sanitize_path_component(trimmed))
    }
}

pub fn format_media_filename_stem(anime: &AnimeSearchResult, ep_no: &str) -> String {
    if anime.is_movie_display() {
        "Movie".to_string()
    } else {
        format_episode_filename_stem(ep_no)
    }
}

pub fn strip_season_suffix(raw_title: &str) -> String {
    static RE_STRIP: OnceLock<[Regex; 4]> = OnceLock::new();
    let patterns = RE_STRIP.get_or_init(|| {
        [
            Regex::new(r"(?i)(?:[:\s-]+)Season\s+\d+(?:\s+Part\s+\d+)?(?:\s*[:\-].*)?$").unwrap(),
            Regex::new(r"(?i)\s+\d+(?:st|nd|rd|th)\s+Season(?:\s+Part\s+\d+)?(?:\s*[:\-].*)?$").unwrap(),
            Regex::new(r"(?i)\s+s\d+(?:\s+Part\s+\d+)?$").unwrap(),
            Regex::new(r"(?i)(?:[:\s-]+)The\s+Final\s+Season(?:\s+Part\s+\d+)?(?:\s*[:\-].*)?$").unwrap(),
        ]
    });
    let mut s = raw_title.trim().to_string();
    for p in patterns {
        let replaced = p.replace(&s, "").trim_end_matches(|c: char| matches!(c, ':' | '-' | '–' | '—' | ' ')).trim().to_string();
        if !replaced.is_empty() && replaced != s {
            s = replaced;
            break;
        }
    }
    let collapsed = s.split_whitespace().collect::<Vec<_>>().join(" ");
    if collapsed.is_empty() {
        raw_title.trim().to_string()
    } else {
        collapsed
    }
}

/// Resolves `(flat_folder_name, season_label)` directly under `dl_dir`:
/// - Movies: `<SanitizedTitle>` (no `s1`), season = `"Movies"`
/// - Series: `<SanitizedBaseTitle> s<N>`, season = `"Season <N>"`
/// - Anime: `<SanitizedBaseTitle> s<N>` (or `s<N> Part <P>` / `The Final Season`), season = `"Season <N>"`
pub fn resolve_flat_download_folder_and_season(
    anime: &AnimeSearchResult,
    ep_no: &str,
) -> (String, String) {
    if anime.is_movie_display() {
        return (sanitize_path_component(&anime.title), "Movies".to_string());
    }
    if let Some((season, _)) = crate::cinema::parse_season_episode_token(ep_no) {
        let base = sanitize_path_component(&strip_season_suffix(&anime.title));
        return (format!("{base} s{season}"), format!("Season {season}"));
    }

    static RE_SEASON: OnceLock<Regex> = OnceLock::new();
    static RE_ORDINAL: OnceLock<Regex> = OnceLock::new();
    static RE_SHORT_S: OnceLock<Regex> = OnceLock::new();
    static RE_FINAL: OnceLock<Regex> = OnceLock::new();

    let re_season = RE_SEASON.get_or_init(|| {
        Regex::new(r"(?i)^(.+?)(?:[:\s-]+)Season\s+(\d+)(?:\s+Part\s+(\d+))?(?:\s*[:\-].*)?$")
            .unwrap()
    });
    let re_ordinal = RE_ORDINAL.get_or_init(|| {
        Regex::new(
            r"(?i)^(.+?)\s+(\d+)(?:st|nd|rd|th)\s+Season(?:\s+Part\s+(\d+))?(?:\s*[:\-].*)?$",
        )
        .unwrap()
    });
    let re_short_s = RE_SHORT_S.get_or_init(|| {
        Regex::new(r"(?i)^(.+?)\s+s(\d+)(?:\s+Part\s+(\d+))?$").unwrap()
    });
    let re_final = RE_FINAL.get_or_init(|| {
        Regex::new(r"(?i)^(.+?)(?:[:\s-]+)(The\s+Final\s+Season(?:\s+Part\s+\d+)?)(?:\s*[:\-].*)?$")
            .unwrap()
    });

    let title = anime.title.trim();
    if let Some(cap) = re_season.captures(title) {
        let base = sanitize_path_component(cap[1].trim());
        let num = cap[2].trim();
        let part = cap.get(3).map(|m| m.as_str().trim()).filter(|s| !s.is_empty());
        let folder = match part {
            Some(p) => format!("{base} s{num} Part {p}"),
            None => format!("{base} s{num}"),
        };
        let season = match part {
            Some(p) => format!("Season {num} Part {p}"),
            None => format!("Season {num}"),
        };
        return (folder, season);
    }
    if let Some(cap) = re_ordinal.captures(title) {
        let base = sanitize_path_component(cap[1].trim());
        let num = cap[2].trim();
        let part = cap.get(3).map(|m| m.as_str().trim()).filter(|s| !s.is_empty());
        let folder = match part {
            Some(p) => format!("{base} s{num} Part {p}"),
            None => format!("{base} s{num}"),
        };
        let season = match part {
            Some(p) => format!("Season {num} Part {p}"),
            None => format!("Season {num}"),
        };
        return (folder, season);
    }
    if let Some(cap) = re_short_s.captures(title) {
        let base = sanitize_path_component(cap[1].trim());
        let num = cap[2].trim();
        let part = cap.get(3).map(|m| m.as_str().trim()).filter(|s| !s.is_empty());
        let folder = match part {
            Some(p) => format!("{base} s{num} Part {p}"),
            None => format!("{base} s{num}"),
        };
        let season = match part {
            Some(p) => format!("Season {num} Part {p}"),
            None => format!("Season {num}"),
        };
        return (folder, season);
    }
    if let Some(cap) = re_final.captures(title) {
        let base = sanitize_path_component(cap[1].trim());
        let label = sanitize_path_component(cap[2].trim());
        return (format!("{base} {label}"), label);
    }

    (
        format!("{} s1", sanitize_path_component(title)),
        "Season 1".to_string(),
    )
}

pub fn parse_flat_folder_title_and_season(folder_name: &str, is_movie_file: bool) -> (String, String) {
    static RE_FLAT_S: OnceLock<Regex> = OnceLock::new();
    static RE_FLAT_FINAL: OnceLock<Regex> = OnceLock::new();

    let clean = folder_name.trim();
    let re_s = RE_FLAT_S
        .get_or_init(|| Regex::new(r"(?i)^(.+?)\s+s(\d+)(?:\s+(Part\s+\d+))?$").unwrap());
    if let Some(cap) = re_s.captures(clean) {
        let base = cap[1].trim().to_string();
        let num = cap[2].trim();
        let season = match cap.get(3).map(|m| m.as_str().trim()).filter(|s| !s.is_empty()) {
            Some(part) => format!("Season {num} {part}"),
            None => format!("Season {num}"),
        };
        return (base, season);
    }
    let re_final = RE_FLAT_FINAL.get_or_init(|| {
        Regex::new(r"(?i)^(.+?)\s+(The\s+Final\s+Season(?:\s+Part\s+\d+)?)$").unwrap()
    });
    if let Some(cap) = re_final.captures(clean) {
        return (cap[1].trim().to_string(), cap[2].trim().to_string());
    }
    if is_movie_file {
        return (clean.to_string(), "Movies".to_string());
    }
    (clean.to_string(), "Season 1".to_string())
}

pub fn episode_download_dir(dl_dir: &Path, anime: &AnimeSearchResult) -> PathBuf {
    let (flat_folder, _) = resolve_flat_download_folder_and_season(anime, "");
    dl_dir.join(flat_folder)
}

pub fn resolve_anime_folder_and_season_for_ep(
    anime: &AnimeSearchResult,
    ep_no: &str,
) -> (String, String) {
    resolve_flat_download_folder_and_season(anime, ep_no)
}

pub fn episode_download_dir_for_ep(
    dl_dir: &Path,
    anime: &AnimeSearchResult,
    ep_no: &str,
) -> PathBuf {
    let (flat_folder, _) = resolve_flat_download_folder_and_season(anime, ep_no);
    dl_dir.join(flat_folder)
}

pub fn sidecar_meta_path(video_path: &Path) -> PathBuf {
    let stem = video_path
        .file_stem()
        .map(|s| s.to_string_lossy().into_owned())
        .unwrap_or_else(|| "episode".to_string());
    video_path
        .parent()
        .unwrap_or_else(|| Path::new("."))
        .join(format!("{stem}.ani.json"))
}

pub fn write_episode_sidecar(video_path: &Path, meta: &EpisodeSidecarMeta) {
    let path = sidecar_meta_path(video_path);
    if let Ok(json) = serde_json::to_string_pretty(meta) {
        let _ = std::fs::write(path, json);
    }
}

pub fn read_episode_sidecar(video_path: &Path) -> Option<EpisodeSidecarMeta> {
    let raw = std::fs::read_to_string(sidecar_meta_path(video_path)).ok()?;
    serde_json::from_str::<EpisodeSidecarMeta>(&raw).ok()
}

pub fn downloads_manifest_path() -> PathBuf {
    state_home_dir().join("downloads.json")
}

pub fn find_companion_subtitle(video_path: &Path) -> Option<PathBuf> {
    let parent = video_path.parent()?;
    let stem = video_path.file_stem()?.to_string_lossy();
    for ext in ["ass", "srt", "vtt"] {
        let candidate = parent.join(format!("{stem}.{ext}"));
        if candidate.is_file() {
            return Some(candidate);
        }
    }
    None
}

pub fn active_staging_root(dl_dir: &Path) -> PathBuf {
    dl_dir.join(".ani-part")
}

static DOWNLOAD_SESSION_NONCE: OnceLock<u128> = OnceLock::new();

fn session_nonce() -> u128 {
    *DOWNLOAD_SESSION_NONCE.get_or_init(|| {
        std::time::SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap_or_default()
            .as_millis()
    })
}

/// Returns the prefix used by all staging folders created in the current process session.
pub fn current_session_staging_prefix() -> String {
    format!("job_{}_", session_nonce())
}

/// Builds a session-scoped staging folder path so job IDs never collide across app restarts.
pub fn new_job_staging_dir(dl_dir: &Path, id: u64) -> PathBuf {
    active_staging_root(dl_dir).join(format!("job_{}_{id}", session_nonce()))
}

/// Removes leftover `job_*` staging folders from previous sessions while preserving active ones.
pub fn cleanup_orphaned_staging_dirs(dl_dir: &Path, keep_prefix: Option<&str>) {
    let root = active_staging_root(dl_dir);
    let Ok(entries) = std::fs::read_dir(&root) else {
        return;
    };
    for entry in entries.flatten() {
        let path = entry.path();
        if !path.is_dir() {
            continue;
        }
        let name = entry.file_name();
        let name_str = name.to_string_lossy();
        if !name_str.starts_with("job_") {
            continue;
        }
        if let Some(prefix) = keep_prefix
            && name_str.starts_with(prefix)
        {
            continue;
        }
        let _ = std::fs::remove_dir_all(&path);
    }
    let is_empty = std::fs::read_dir(&root)
        .map(|mut rd| rd.next().is_none())
        .unwrap_or(false);
    if is_empty {
        let _ = std::fs::remove_dir(&root);
    }
}

pub fn cleanup_staging_dir(part_dir: &Path) {
    if part_dir.exists() {
        let _ = std::fs::remove_dir_all(part_dir);
    }
    if let Some(parent) = part_dir.parent() {
        if parent.file_name().is_some_and(|n| n == ".ani-part") {
            let is_empty = std::fs::read_dir(parent)
                .map(|mut rd| rd.next().is_none())
                .unwrap_or(false);
            if is_empty {
                let _ = std::fs::remove_dir(parent);
            }
        }
    }
}

pub fn normalize_episode_token(ep: &str) -> String {
    let t = ep.trim();
    if let Ok(n) = t.parse::<u32>() {
        n.to_string()
    } else if let Some((int_part, frac)) = t.split_once('.') {
        if let Ok(n) = int_part.parse::<u32>() {
            format!("{n}.{frac}")
        } else {
            t.to_string()
        }
    } else {
        t.to_string()
    }
}

pub fn parse_downloaded_filename(file_name: &str) -> Option<(String, String)> {
    let lower = file_name.to_ascii_lowercase();
    if lower.contains(".part") || lower.contains(".ytdl") || lower.contains(".tmp") {
        return None;
    }
    let stem = ["mp4", "mkv", "webm", "m4v"]
        .iter()
        .find_map(|ext| lower.strip_suffix(&format!(".{ext}")).map(|s| &file_name[..s.len()]))?;
    let (title_part, ep_part) = stem.rsplit_once(" Episode ")?;
    let title = title_part.trim();
    let episode = normalize_episode_token(ep_part);
    if title.is_empty() || episode.is_empty() {
        return None;
    }
    Some((title.to_string(), episode))
}

fn parse_structured_episode_filename(file_name: &str) -> Option<String> {
    let lower = file_name.to_ascii_lowercase();
    if lower.contains(".part") || lower.contains(".ytdl") || lower.contains(".tmp") {
        return None;
    }
    let stem = ["mp4", "mkv", "webm", "m4v"]
        .iter()
        .find_map(|ext| lower.strip_suffix(&format!(".{ext}")).map(|s| &file_name[..s.len()]))?;
    if stem.eq_ignore_ascii_case("movie") {
        return Some("1".to_string());
    }
    let rest = stem
        .strip_prefix("Episode ")
        .or_else(|| stem.strip_prefix("Episode_"))
        .or_else(|| stem.strip_prefix("episode "))
        .or_else(|| stem.strip_prefix("episode_"))?;
    let ep = normalize_episode_token(rest);
    if ep.is_empty() { None } else { Some(ep) }
}

fn is_video_filename(file_name: &str) -> bool {
    let lower = file_name.to_ascii_lowercase();
    if lower.contains(".part") || lower.contains(".ytdl") || lower.contains(".tmp") {
        return false;
    }
    ["mp4", "mkv", "webm", "m4v"]
        .iter()
        .any(|ext| lower.ends_with(&format!(".{ext}")))
}

fn collect_video_files(dir: &Path, depth: usize, out: &mut Vec<PathBuf>) {
    if depth > 3 {
        return;
    }
    let Ok(entries) = std::fs::read_dir(dir) else {
        return;
    };
    for entry in entries.flatten() {
        let path = entry.path();
        let name = entry.file_name();
        let name_str = name.to_string_lossy();
        if name_str == ".ani-part" || name_str.starts_with('.') {
            continue;
        }
        if path.is_dir() {
            collect_video_files(&path, depth + 1, out);
        } else if path.is_file() && is_video_filename(&name_str) {
            out.push(path);
        }
    }
}

fn file_mtime_unix(path: &Path) -> u64 {
    std::fs::metadata(path)
        .and_then(|m| m.modified())
        .ok()
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
        .map(|d| d.as_secs())
        .unwrap_or(0)
}

fn file_size(path: &Path) -> u64 {
    std::fs::metadata(path).map(|m| m.len()).unwrap_or(0)
}

pub fn save_saved_downloads_at(manifest_path: &Path, items: &[SavedDownload]) -> Result<()> {
    if let Some(parent) = manifest_path.parent() {
        std::fs::create_dir_all(parent)?;
    }
    let payload = SavedDownloadsManifest {
        version: 1,
        items: items.to_vec(),
    };
    let json = serde_json::to_string_pretty(&payload)?;
    std::fs::write(manifest_path, json)?;
    Ok(())
}

pub fn load_and_scan_saved_downloads_at(
    manifest_path: &Path,
    dl_dir: &Path,
    catalog: &BTreeMap<String, AnimeSearchResult>,
) -> Vec<SavedDownload> {
    let loaded: Vec<SavedDownload> = std::fs::read_to_string(manifest_path)
        .ok()
        .and_then(|raw| serde_json::from_str::<SavedDownloadsManifest>(&raw).ok())
        .map(|m| m.items)
        .unwrap_or_default();

    let mut out: Vec<SavedDownload> = Vec::new();
    let mut seen_paths: HashSet<PathBuf> = HashSet::new();

    for mut item in loaded {
        if !item.video_path.is_file() {
            continue;
        }
        if !seen_paths.insert(item.video_path.clone()) {
            continue;
        }
        item.file_size_bytes = file_size(&item.video_path);
        item.subtitle_path = item
            .subtitle_path
            .filter(|p| p.is_file())
            .or_else(|| find_companion_subtitle(&item.video_path));
        if item.downloaded_at == 0 {
            item.downloaded_at = file_mtime_unix(&item.video_path);
        }
        if let Some(sidecar) = read_episode_sidecar(&item.video_path) {
            if item.anime_id.is_empty() && !sidecar.anime_id.is_empty() {
                item.anime_id = sidecar.anime_id;
            }
            if item.anilist_id.is_empty() && !sidecar.anilist_id.is_empty() {
                item.anilist_id = sidecar.anilist_id;
            }
            if item.mal_id.is_empty() && !sidecar.mal_id.is_empty() {
                item.mal_id = sidecar.mal_id;
            }
            if item.season_name.is_empty() && !sidecar.season_name.is_empty() {
                item.season_name = sidecar.season_name;
            }
            if item.skip_times.is_empty() && !sidecar.skip_times.is_empty() {
                item.skip_times = sidecar.skip_times;
            }
            if item.duration_secs.is_none() {
                item.duration_secs = sidecar.duration_secs;
            }
            if sidecar.has_embedded_subtitle {
                item.has_embedded_subtitle = true;
            }
            if sidecar.progress_percent > item.progress_percent {
                item.progress_percent = sidecar.progress_percent;
            }
            if sidecar.last_opened_at > item.last_opened_at {
                item.last_opened_at = sidecar.last_opened_at;
            }
            if item.reached_90_at.is_none() {
                item.reached_90_at = sidecar.reached_90_at;
            }
            if sidecar.pinned {
                item.pinned = true;
            }
        }
        out.push(item);
    }

    let mut discovered_files = Vec::new();
    collect_video_files(dl_dir, 0, &mut discovered_files);
    for path in discovered_files {
        if seen_paths.contains(&path) {
            continue;
        }
        let Some(fname) = path.file_name().and_then(|s| s.to_str()) else {
            continue;
        };

        let sidecar = read_episode_sidecar(&path);
        let rel_components: Vec<String> = path
            .strip_prefix(dl_dir)
            .ok()
            .map(|rel| {
                rel.components()
                    .map(|c| c.as_os_str().to_string_lossy().into_owned())
                    .collect()
            })
            .unwrap_or_default();

        let (raw_title, raw_season, episode) = if let Some(ref sc) = sidecar
            && !sc.title.is_empty()
            && !sc.episode.is_empty()
        {
            (
                sc.title.clone(),
                sc.season_name.clone(),
                normalize_episode_token(&sc.episode),
            )
        } else if let Some((t, ep)) = parse_downloaded_filename(fname) {
            (t, String::new(), ep)
        } else if let Some(ep) = parse_structured_episode_filename(fname)
            && rel_components.len() >= 2
        {
            if rel_components.len() >= 3 {
                // Legacy nested structure: <Title>/<Season>/<File>
                (rel_components[0].clone(), rel_components[1].clone(), ep)
            } else {
                // New flat structure: <Title sN>/<File> or <MovieTitle>/<File>
                let is_movie_file = Path::new(fname)
                    .file_stem()
                    .is_some_and(|s| s.to_string_lossy().eq_ignore_ascii_case("movie"));
                let (t, s) = parse_flat_folder_title_and_season(&rel_components[0], is_movie_file);
                (t, s, ep)
            }
        } else {
            continue;
        };

        let matched_anime = sidecar
            .as_ref()
            .and_then(|sc| {
                (!sc.anilist_id.is_empty())
                    .then(|| catalog.get(&sc.anilist_id))
                    .flatten()
            })
            .or_else(|| {
                let raw_base = strip_season_suffix(&raw_title);
                catalog.values().find(|a| {
                    sanitize_filename(&a.title).eq_ignore_ascii_case(&raw_title)
                        || sanitize_filename(&strip_season_suffix(&a.title))
                            .eq_ignore_ascii_case(&raw_base)
                        || resolve_anime_folder_and_season(a).0.eq_ignore_ascii_case(&raw_title)
                        || a.english_title
                            .as_deref()
                            .is_some_and(|e| {
                                sanitize_filename(e).eq_ignore_ascii_case(&raw_title)
                                    || sanitize_filename(&strip_season_suffix(e))
                                        .eq_ignore_ascii_case(&raw_base)
                            })
                })
            });

        let (anime_id, anilist_id, mal_id, title) = match (&sidecar, matched_anime) {
            (Some(sc), _) if !sc.anilist_id.is_empty() => (
                if !sc.anime_id.is_empty() {
                    sc.anime_id.clone()
                } else {
                    matched_anime.map(|a| a.anime_id.clone()).unwrap_or_default()
                },
                sc.anilist_id.clone(),
                sc.mal_id.clone(),
                if !sc.title.is_empty() {
                    sc.title.clone()
                } else {
                    raw_title
                },
            ),
            (_, Some(a)) => (
                a.anime_id.clone(),
                a.anilist_id.clone(),
                a.mal_id.clone(),
                a.title.clone(),
            ),
            _ => (String::new(), String::new(), String::new(), raw_title),
        };

        seen_paths.insert(path.clone());
        out.push(SavedDownload {
            anime_id,
            anilist_id,
            title,
            episode,
            subtitle_path: find_companion_subtitle(&path),
            downloaded_at: file_mtime_unix(&path),
            file_size_bytes: file_size(&path),
            season_name: raw_season,
            skip_times: sidecar.as_ref().map(|s| s.skip_times.clone()).unwrap_or_default(),
            duration_secs: sidecar.as_ref().and_then(|s| s.duration_secs),
            mal_id,
            has_embedded_subtitle: sidecar.as_ref().is_some_and(|s| s.has_embedded_subtitle),
            progress_percent: sidecar.as_ref().map(|s| s.progress_percent).unwrap_or(0.0),
            last_opened_at: sidecar.as_ref().map(|s| s.last_opened_at).unwrap_or(0),
            reached_90_at: sidecar.as_ref().and_then(|s| s.reached_90_at),
            pinned: sidecar.as_ref().is_some_and(|s| s.pinned),
            video_path: path,
        });
    }

    out.sort_by(|a, b| {
        b.downloaded_at
            .cmp(&a.downloaded_at)
            .then_with(|| a.title.cmp(&b.title))
            .then_with(|| a.episode.cmp(&b.episode))
    });

    let _ = save_saved_downloads_at(manifest_path, &out);
    out
}

pub fn load_and_scan_saved_downloads(
    dl_dir: &Path,
    catalog: &BTreeMap<String, AnimeSearchResult>,
) -> Vec<SavedDownload> {
    load_and_scan_saved_downloads_at(&downloads_manifest_path(), dl_dir, catalog)
}

pub fn upsert_saved_download(items: &mut Vec<SavedDownload>, entry: SavedDownload) {
    let entry_safe_title = sanitize_filename(&entry.title);
    items.retain(|existing| {
        if existing.video_path == entry.video_path {
            return false;
        }
        if existing.episode == entry.episode {
            if !entry.anilist_id.is_empty() && existing.anilist_id == entry.anilist_id {
                return false;
            }
            if sanitize_filename(&existing.title).eq_ignore_ascii_case(&entry_safe_title) {
                return false;
            }
        }
        true
    });
    items.insert(0, entry);
    let _ = save_saved_downloads_at(&downloads_manifest_path(), items);
}

pub fn cleanup_empty_download_parents(dl_dir: &Path, start_dir: Option<&Path>) {
    let root = std::fs::canonicalize(dl_dir).unwrap_or_else(|_| dl_dir.to_path_buf());
    let mut cur = start_dir.map(Path::to_path_buf);
    for _ in 0..2 {
        let Some(dir) = cur else {
            break;
        };
        let Ok(canon) = std::fs::canonicalize(&dir) else {
            break;
        };
        if canon == root || !canon.starts_with(&root) {
            break;
        }
        let is_empty = std::fs::read_dir(&canon)
            .map(|mut rd| rd.next().is_none())
            .unwrap_or(false);
        if !is_empty {
            break;
        }
        let parent = canon.parent().map(Path::to_path_buf);
        let _ = std::fs::remove_dir(&canon);
        cur = parent;
    }
}

fn remove_companion_subtitles_for_video(video_path: &Path) {
    if let Some(sub) = find_companion_subtitle(video_path) {
        if sub.is_file() {
            let _ = std::fs::remove_file(sub);
        }
    }
    if let (Some(parent), Some(stem)) = (
        video_path.parent(),
        video_path.file_stem().and_then(|s| s.to_str()),
    ) {
        for ext in ["vtt", "srt", "ass", "ssa", "sub"] {
            let cand = parent.join(format!("{stem}.{ext}"));
            if cand.is_file() {
                let _ = std::fs::remove_file(cand);
            }
        }
    }
}

pub fn remove_download_folder(
    items: &mut Vec<SavedDownload>,
    dl_dir: &Path,
    folder_dir: Option<&Path>,
    target_paths: &[PathBuf],
) -> Result<()> {
    for video_path in target_paths {
        remove_companion_subtitles_for_video(video_path);
        let sidecar = sidecar_meta_path(video_path);
        if sidecar.is_file() {
            let _ = std::fs::remove_file(sidecar);
        }
        if video_path.is_file() {
            let _ = std::fs::remove_file(video_path);
        }
    }

    let root = std::fs::canonicalize(dl_dir).unwrap_or_else(|_| dl_dir.to_path_buf());
    let mut removed_canon: Option<PathBuf> = None;
    if let Some(fd) = folder_dir {
        if let Ok(canon_fd) = std::fs::canonicalize(fd) {
            if canon_fd != root && canon_fd.starts_with(&root) && canon_fd.is_dir() {
                let parent = canon_fd.parent().map(Path::to_path_buf);
                std::fs::remove_dir_all(&canon_fd)?;
                removed_canon = Some(canon_fd);
                cleanup_empty_download_parents(dl_dir, parent.as_deref());
            }
        }
    }

    let target_set: HashSet<&PathBuf> = target_paths.iter().collect();
    items.retain(|item| {
        if target_set.contains(&item.video_path) {
            return false;
        }
        if let Some(ref removed) = removed_canon {
            if let Ok(canon_item) = std::fs::canonicalize(&item.video_path) {
                if canon_item.starts_with(removed) {
                    return false;
                }
            } else if item.video_path.starts_with(removed) {
                return false;
            }
        }
        true
    });
    save_saved_downloads_at(&downloads_manifest_path(), items)?;
    Ok(())
}

pub fn remove_saved_download(items: &mut Vec<SavedDownload>, video_path: &Path) -> Result<()> {
    remove_companion_subtitles_for_video(video_path);
    let sidecar = sidecar_meta_path(video_path);
    if sidecar.is_file() {
        let _ = std::fs::remove_file(sidecar);
    }
    if video_path.is_file() {
        std::fs::remove_file(video_path)?;
    }
    items.retain(|item| item.video_path != video_path);
    save_saved_downloads_at(&downloads_manifest_path(), items)?;
    Ok(())
}

pub fn dl_watch_progress_path() -> PathBuf {
    let base = std::env::var_os("XDG_CACHE_HOME")
        .map(PathBuf::from)
        .or_else(dirs::cache_dir)
        .unwrap_or_else(std::env::temp_dir);
    base.join("ani-cli").join("dl_watch_progress.tsv")
}

pub fn load_dl_watch_progress() -> HashMap<String, (f32, i64)> {
    let Ok(raw) = std::fs::read_to_string(dl_watch_progress_path()) else {
        return HashMap::new();
    };
    let mut out = HashMap::new();
    for line in raw.lines() {
        let mut parts = line.split('\t');
        let Some(k) = parts.next().map(str::trim).filter(|s| !s.is_empty()) else {
            continue;
        };
        let Some(r) = parts.next().and_then(|s| s.trim().parse::<f32>().ok()) else {
            continue;
        };
        let ts = parts
            .next()
            .and_then(|s| s.trim().parse::<i64>().ok())
            .unwrap_or(0);
        out.insert(k.to_string(), (r.clamp(0.0, 1.0), ts));
    }
    out
}

fn persist_item_sidecar_state(item: &SavedDownload) {
    let mut meta = read_episode_sidecar(&item.video_path).unwrap_or_else(|| EpisodeSidecarMeta {
        anime_id: item.anime_id.clone(),
        anilist_id: item.anilist_id.clone(),
        mal_id: item.mal_id.clone(),
        title: item.title.clone(),
        season_name: item.season_name.clone(),
        episode: item.episode.clone(),
        skip_times: item.skip_times.clone(),
        duration_secs: item.duration_secs,
        has_embedded_subtitle: item.has_embedded_subtitle,
        ..Default::default()
    });
    meta.progress_percent = item.progress_percent;
    meta.last_opened_at = item.last_opened_at;
    meta.reached_90_at = item.reached_90_at;
    meta.pinned = item.pinned;
    write_episode_sidecar(&item.video_path, &meta);
}

pub fn update_progress_state(
    item: &mut SavedDownload,
    progress_fraction: f32,
    now_sec: i64,
) -> bool {
    let clamped = progress_fraction.clamp(0.0, 1.0);
    let next_r90 = if clamped > 0.90 {
        Some(item.reached_90_at.unwrap_or(now_sec))
    } else if clamped < 0.90 {
        None
    } else {
        item.reached_90_at
    };
    let changed = (item.progress_percent - clamped).abs() > 0.0005 || item.reached_90_at != next_r90;
    item.progress_percent = clamped;
    item.reached_90_at = next_r90;
    changed
}

pub fn should_auto_clean(
    item: &SavedDownload,
    auto_clean_enabled: bool,
    is_currently_playing: bool,
    now_sec: i64,
) -> bool {
    if !auto_clean_enabled || is_currently_playing || item.pinned {
        return false;
    }
    if item.progress_percent <= 0.90 {
        return false;
    }
    let Some(r90) = item.reached_90_at else {
        return false;
    };
    let idle_since = r90.max(item.last_opened_at);
    now_sec.saturating_sub(idle_since) >= AUTO_CLEAN_UNOPENED_SECS
}

pub fn mark_download_opened(items: &mut [SavedDownload], video_path: &Path, now_sec: i64) {
    let mut updated = false;
    for item in items.iter_mut() {
        if item.video_path == video_path {
            item.last_opened_at = now_sec;
            persist_item_sidecar_state(item);
            updated = true;
            break;
        }
    }
    if updated {
        let _ = save_saved_downloads_at(&downloads_manifest_path(), items);
    }
}

pub fn mark_download_opened_on_disk(dl_dir: &Path, video_path: &Path) {
    let now = unix_now() as i64;
    let empty_cat = BTreeMap::new();
    let mut items = load_and_scan_saved_downloads_at(&downloads_manifest_path(), dl_dir, &empty_cat);
    mark_download_opened(&mut items, video_path, now);
}

pub fn sync_watch_progress_from_local_state(items: &mut [SavedDownload], now_sec: i64) -> bool {
    let progress_map = load_dl_watch_progress();
    if progress_map.is_empty() {
        return false;
    }
    let mut any_changed = false;
    for item in items.iter_mut() {
        let al = crate::miruro::extract_anilist_id(&item.anime_id).trim();
        let al_fallback = crate::miruro::extract_anilist_id(&item.anilist_id).trim();
        let clean_al = if !al.is_empty() { al } else { al_fallback };
        let candidate_keys = [
            format!("al_{clean_al}_ep_{}", item.episode),
            format!("local_{}_ep_{}", sanitize_filename(&item.title), item.episode),
        ];
        let matched = candidate_keys
            .iter()
            .find_map(|k| progress_map.get(k).copied());
        if let Some((ratio, ts)) = matched {
            let eff_ts = if ts > 0 { ts } else { now_sec };
            let r_changed = update_progress_state(item, ratio, eff_ts);
            let ts_changed = eff_ts > item.last_opened_at;
            if ts_changed {
                item.last_opened_at = eff_ts;
            }
            if r_changed || ts_changed {
                persist_item_sidecar_state(item);
                any_changed = true;
            }
        }
    }
    if any_changed {
        let _ = save_saved_downloads_at(&downloads_manifest_path(), items);
    }
    any_changed
}

pub fn toggle_download_pinned(items: &mut [SavedDownload], video_path: &Path) -> Option<bool> {
    let mut new_state = None;
    for item in items.iter_mut() {
        if item.video_path == video_path {
            item.pinned = !item.pinned;
            new_state = Some(item.pinned);
            persist_item_sidecar_state(item);
            break;
        }
    }
    if new_state.is_some() {
        let _ = save_saved_downloads_at(&downloads_manifest_path(), items);
    }
    new_state
}

fn delete_items_and_cleanup(
    items: &mut Vec<SavedDownload>,
    dl_dir: &Path,
    targets: &[PathBuf],
) -> usize {
    if targets.is_empty() {
        return 0;
    }
    let mut deleted = 0usize;
    let mut parents = Vec::new();
    for vp in targets {
        if let Some(p) = vp.parent() {
            parents.push(p.to_path_buf());
        }
        remove_companion_subtitles_for_video(vp);
        let sidecar = sidecar_meta_path(vp);
        if sidecar.is_file() {
            let _ = std::fs::remove_file(sidecar);
        }
        if !vp.exists() || std::fs::remove_file(vp).is_ok() {
            deleted += 1;
        }
    }
    for parent in parents {
        cleanup_empty_download_parents(dl_dir, Some(&parent));
    }
    let target_set: HashSet<&PathBuf> = targets.iter().collect();
    items.retain(|i| !target_set.contains(&i.video_path));
    let _ = save_saved_downloads_at(&downloads_manifest_path(), items);
    deleted
}

pub fn run_auto_clean(
    items: &mut Vec<SavedDownload>,
    dl_dir: &Path,
    auto_clean_enabled: bool,
    active_playing: Option<(&str, &str)>,
    now_sec: i64,
) -> usize {
    if !auto_clean_enabled {
        return 0;
    }
    let targets: Vec<PathBuf> = items
        .iter()
        .filter(|item| {
            let playing = active_playing.is_some_and(|(aid, ep)| {
                item.episode == ep
                    && (item.anilist_id == aid
                        || crate::miruro::extract_anilist_id(&item.anime_id) == aid)
            });
            should_auto_clean(item, true, playing, now_sec)
        })
        .map(|i| i.video_path.clone())
        .collect();
    delete_items_and_cleanup(items, dl_dir, &targets)
}

pub fn clean_completed_downloads_now(
    items: &mut Vec<SavedDownload>,
    dl_dir: &Path,
    active_playing: Option<(&str, &str)>,
) -> usize {
    let targets: Vec<PathBuf> = items
        .iter()
        .filter(|item| {
            let playing = active_playing.is_some_and(|(aid, ep)| {
                item.episode == ep
                    && (item.anilist_id == aid
                        || crate::miruro::extract_anilist_id(&item.anime_id) == aid)
            });
            !playing && !item.pinned && item.progress_percent > 0.90
        })
        .map(|i| i.video_path.clone())
        .collect();
    delete_items_and_cleanup(items, dl_dir, &targets)
}

#[derive(Debug, Clone, Default)]
pub struct DownloadStorageSummary {
    pub total_bytes: u64,
    pub episode_count: usize,
    pub per_series: Vec<(String, u64)>,
}

pub fn compute_storage_summary(items: &[SavedDownload]) -> DownloadStorageSummary {
    let mut total = 0u64;
    let mut by_title: BTreeMap<String, u64> = BTreeMap::new();
    for item in items {
        total = total.saturating_add(item.file_size_bytes);
        *by_title.entry(item.title.clone()).or_insert(0) += item.file_size_bytes;
    }
    let mut per_series: Vec<(String, u64)> = by_title.into_iter().collect();
    per_series.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
    DownloadStorageSummary {
        total_bytes: total,
        episode_count: items.len(),
        per_series,
    }
}

pub fn find_saved_episode<'a>(
    items: &'a [SavedDownload],
    anilist_id: &str,
    title: &str,
    ep_no: &str,
) -> Option<&'a SavedDownload> {
    let safe_title = sanitize_filename(title);
    let target_ep = normalize_episode_token(ep_no);
    items.iter().find(|item| {
        if normalize_episode_token(&item.episode) != target_ep || !item.video_path.is_file() {
            return false;
        }
        (!anilist_id.is_empty() && item.anilist_id == anilist_id)
            || sanitize_filename(&item.title).eq_ignore_ascii_case(&safe_title)
    })
}

pub fn mux_streams_to_single_file(
    video_path: &Path,
    audio_path: Option<&Path>,
    subtitle_path: Option<&Path>,
    output_path: &Path,
) -> Result<()> {
    let ffmpeg = crate::http::which_binary("ffmpeg")
        .ok_or_else(|| anyhow::anyhow!("ffmpeg not found on PATH"))?;
    if let Some(parent) = output_path.parent() {
        std::fs::create_dir_all(parent)?;
    }

    let mut cmd = std::process::Command::new(ffmpeg);
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        cmd.creation_flags(0x0800_0000);
    }

    cmd.arg("-y").arg("-i").arg(video_path);
    let mut next_idx = 1usize;
    let audio_idx = audio_path.filter(|p| p.is_file()).map(|ap| {
        cmd.arg("-i").arg(ap);
        let idx = next_idx;
        next_idx += 1;
        idx
    });
    let sub_input = subtitle_path.filter(|p| p.is_file()).map(|sp| {
        cmd.arg("-i").arg(sp);
        let idx = next_idx;
        (idx, sp)
    });

    cmd.args(["-map", "0:v:0"]);
    if let Some(a_idx) = audio_idx {
        cmd.args(["-map", &format!("{a_idx}:a?")]);
    } else {
        cmd.args(["-map", "0:a?"]);
    }
    if let Some((s_idx, _)) = sub_input {
        cmd.args(["-map", &format!("{s_idx}:0")]);
    }

    cmd.args(["-c:v", "copy", "-c:a", "copy"]);
    if let Some((_, sp)) = sub_input {
        let out_is_mp4 = output_path
            .extension()
            .and_then(|e| e.to_str())
            .is_some_and(|e| e.eq_ignore_ascii_case("mp4") || e.eq_ignore_ascii_case("m4v"));
        let sub_codec = if out_is_mp4 {
            "mov_text"
        } else {
            match sp
                .extension()
                .and_then(|e| e.to_str())
                .map(|s| s.to_ascii_lowercase())
                .as_deref()
            {
                Some("ass" | "ssa") => "ass",
                Some("vtt") => "webvtt",
                _ => "srt",
            }
        };
        cmd.args([
            "-c:s",
            sub_codec,
            "-metadata:s:s:0",
            "language=ara",
            "-metadata:s:s:0",
            "title=Arabic",
            "-disposition:s:0",
            "default",
        ]);
    }

    cmd.arg(output_path)
        .stdin(std::process::Stdio::null())
        .stdout(std::process::Stdio::null())
        .stderr(std::process::Stdio::piped());

    let output = cmd.output()?;
    if !output.status.success() {
        let err = String::from_utf8_lossy(&output.stderr);
        let last = err.lines().last().unwrap_or("ffmpeg mux failed");
        anyhow::bail!("ffmpeg mux failed: {last}");
    }
    let meta = std::fs::metadata(output_path)?;
    if meta.len() == 0 {
        let _ = std::fs::remove_file(output_path);
        anyhow::bail!("ffmpeg produced an empty output file");
    }
    Ok(())
}

pub fn format_file_size(bytes: u64) -> String {
    const KB: f64 = 1024.0;
    const MB: f64 = 1024.0 * 1024.0;
    const GB: f64 = 1024.0 * 1024.0 * 1024.0;
    let b = bytes as f64;
    if b >= GB {
        format!("{:.2} GB", b / GB)
    } else if b >= MB {
        format!("{:.1} MB", b / MB)
    } else if b >= KB {
        format!("{:.0} KB", b / KB)
    } else {
        format!("{bytes} B")
    }
}

pub fn open_folder_in_file_manager(dir: &Path) -> Result<()> {
    std::fs::create_dir_all(dir)?;
    #[cfg(windows)]
    let mut cmd = {
        let mut c = std::process::Command::new("explorer");
        c.arg(dir);
        c
    };
    #[cfg(target_os = "macos")]
    let mut cmd = {
        let mut c = std::process::Command::new("open");
        c.arg(dir);
        c
    };
    #[cfg(all(unix, not(target_os = "macos")))]
    let mut cmd = {
        let mut c = std::process::Command::new("xdg-open");
        c.arg(dir);
        c
    };
    cmd.stdin(std::process::Stdio::null())
        .stdout(std::process::Stdio::null())
        .stderr(std::process::Stdio::null())
        .spawn()?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::{SystemTime, UNIX_EPOCH};

    #[test]
    fn scans_saved_episodes_and_companion_subtitles_from_download_dir() {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let tmp = std::env::temp_dir().join(format!("e_ma_dl_test_{nanos}"));
        let dl_dir = tmp.join("downloads");
        std::fs::create_dir_all(&dl_dir).unwrap();
        let manifest = tmp.join("downloads.json");

        let video = dl_dir.join("Solo Leveling Episode 3.mp4");
        let sub = dl_dir.join("Solo Leveling Episode 3.ass");
        std::fs::write(&video, b"fake mp4 payload").unwrap();
        std::fs::write(&sub, b"[Events]\nDialogue: test").unwrap();

        let mut catalog = BTreeMap::new();
        catalog.insert(
            "151807".to_string(),
            AnimeSearchResult {
                anime_id: "151807:solo:1".to_string(),
                anilist_id: "151807".to_string(),
                miruro_id: "solo".to_string(),
                mal_id: "1".to_string(),
                title: "Solo Leveling".to_string(),
                english_title: Some("Solo Leveling".to_string()),
                romaji_title: None,
                format: Some("TV".to_string()),
                cover_url: None,
                banner_url: None,
                score: Some(88),
                total_episodes: Some(12),
                season_year: Some(2024),
                genres: vec![],
                description: None,
                media_kind: crate::models::MediaKind::Anime,
                imdb_id: None,
                tmdb_id: None,
            },
        );

        let items = load_and_scan_saved_downloads_at(&manifest, &dl_dir, &catalog);
        assert_eq!(items.len(), 1);
        assert_eq!(items[0].anilist_id, "151807");
        assert_eq!(items[0].episode, "3");
        assert_eq!(items[0].subtitle_path.as_ref(), Some(&sub));
        assert!(find_saved_episode(&items, "151807", "Solo Leveling", "3").is_some());
        assert!(find_saved_episode(&items, "", "Solo Leveling", "3").is_some());

        // Reloading after deletion prunes missing files cleanly
        let _ = std::fs::remove_file(&video);
        let items_after = load_and_scan_saved_downloads_at(&manifest, &dl_dir, &catalog);
        assert!(items_after.is_empty());

        // Partial/staged files inside .ani-part or *.mp4.part must never appear in Saved
        let part_dir = active_staging_root(&dl_dir).join("job_1");
        std::fs::create_dir_all(&part_dir).unwrap();
        std::fs::write(part_dir.join("Solo Leveling Episode 4.mp4"), b"staged").unwrap();
        std::fs::write(dl_dir.join("Solo Leveling Episode 5.mp4.part"), b"partial").unwrap();
        let items_with_parts = load_and_scan_saved_downloads_at(&manifest, &dl_dir, &catalog);
        assert!(items_with_parts.is_empty());

        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn organizes_anime_season_episode_folders_and_scans_nested_sidecar_metadata() {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let tmp = std::env::temp_dir().join(format!("e_ma_nested_dl_test_{nanos}"));
        let dl_dir = tmp.join("downloads");
        let manifest = tmp.join("downloads.json");

        assert_eq!(sanitize_path_component("Re:Zero / Part? 1..."), "Re_Zero _ Part_ 1");
        assert_eq!(sanitize_path_component("CON"), "CON_");
        assert_eq!(format_episode_filename_stem("1"), "Episode 01");
        assert_eq!(format_episode_filename_stem("12"), "Episode 12");
        assert_eq!(format_episode_filename_stem("12.5"), "Episode 12.5");

        let aot_s2 = AnimeSearchResult {
            anime_id: "20958:aot2:25777".to_string(),
            anilist_id: "20958".to_string(),
            miruro_id: "aot2".to_string(),
            mal_id: "25777".to_string(),
            title: "Attack on Titan Season 2".to_string(),
            english_title: Some("Attack on Titan Season 2".to_string()),
            romaji_title: None,
            format: Some("TV".to_string()),
            cover_url: None,
            banner_url: None,
            score: Some(86),
            total_episodes: Some(12),
            season_year: Some(2017),
            genres: vec![],
            description: None,
            media_kind: crate::models::MediaKind::Anime,
            imdb_id: None,
            tmdb_id: None,
        };
        let ep_dir = episode_download_dir(&dl_dir, &aot_s2);
        assert_eq!(ep_dir, dl_dir.join("Attack on Titan s2"));
        std::fs::create_dir_all(&ep_dir).unwrap();

        let video = ep_dir.join(format!("{}.mp4", format_episode_filename_stem("1")));
        let sub = ep_dir.join(format!("{}.ass", format_episode_filename_stem("1")));
        std::fs::write(&video, b"mp4 data").unwrap();
        std::fs::write(&sub, b"[Events]\nDialogue: line").unwrap();
        write_episode_sidecar(
            &video,
            &EpisodeSidecarMeta {
                anime_id: aot_s2.anime_id.clone(),
                anilist_id: aot_s2.anilist_id.clone(),
                mal_id: aot_s2.mal_id.clone(),
                title: aot_s2.title.clone(),
                season_name: "Season 2".to_string(),
                episode: "1".to_string(),
                skip_times: "op:90.0-180.0,ed:1320.0-1410.0".to_string(),
                duration_secs: Some(1440.0),
                has_embedded_subtitle: false,
                ..Default::default()
            },
        );

        let catalog = BTreeMap::new();
        let items = load_and_scan_saved_downloads_at(&manifest, &dl_dir, &catalog);
        assert_eq!(items.len(), 1);
        assert_eq!(items[0].anilist_id, "20958");
        assert_eq!(items[0].season_name, "Season 2");
        assert_eq!(items[0].episode, "1");
        assert_eq!(items[0].skip_times, "op:90.0-180.0,ed:1320.0-1410.0");
        assert_eq!(items[0].duration_secs, Some(1440.0));
        assert_eq!(items[0].subtitle_path.as_ref(), Some(&sub));
        assert!(find_saved_episode(&items, "20958", "Attack on Titan Season 2", "01").is_some());

        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn resolves_flat_folders_scans_both_flat_and_legacy_nested_without_sidecar_and_deletes_folder_safely() {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let tmp = std::env::temp_dir().join(format!("e_ma_flat_legacy_test_{nanos}"));
        let dl_dir = tmp.join("downloads");
        let manifest = tmp.join("downloads.json");
        std::fs::create_dir_all(&dl_dir).unwrap();

        let make_anime = |id: &str, title: &str, fmt: &str, kind: crate::models::MediaKind| AnimeSearchResult {
            anime_id: format!("{id}::"),
            anilist_id: id.to_string(),
            miruro_id: String::new(),
            mal_id: String::new(),
            title: title.to_string(),
            english_title: Some(title.to_string()),
            romaji_title: None,
            format: Some(fmt.to_string()),
            cover_url: None,
            banner_url: None,
            score: None,
            total_episodes: None,
            season_year: None,
            genres: vec![],
            description: None,
            media_kind: kind,
            imdb_id: None,
            tmdb_id: None,
        };

        let aot_s1 = make_anime("16498", "Attack on Titan", "TV", crate::models::MediaKind::Anime);
        let movie = make_anime("mv_tt0245429", "Spirited Away", "MOVIE", crate::models::MediaKind::Movie);
        let series = make_anime("tv_tt0903747", "Breaking Bad", "SERIES", crate::models::MediaKind::Series);

        assert_eq!(episode_download_dir(&dl_dir, &aot_s1), dl_dir.join("Attack on Titan s1"));
        assert_eq!(episode_download_dir(&dl_dir, &movie), dl_dir.join("Spirited Away"));
        assert_eq!(episode_download_dir_for_ep(&dl_dir, &series, "S02E05"), dl_dir.join("Breaking Bad s2"));

        // Create flat anime, flat movie, and legacy nested season without sidecar files
        let flat_anime_dir = dl_dir.join("Attack on Titan s1");
        let flat_movie_dir = dl_dir.join("Spirited Away");
        let legacy_nested_dir = dl_dir.join("Death Note").join("Season 1");
        std::fs::create_dir_all(&flat_anime_dir).unwrap();
        std::fs::create_dir_all(&flat_movie_dir).unwrap();
        std::fs::create_dir_all(&legacy_nested_dir).unwrap();

        let ep1_flat = flat_anime_dir.join("Episode 01.mp4");
        let mv_flat = flat_movie_dir.join("Movie.mp4");
        let dn_legacy = legacy_nested_dir.join("Episode 02.mp4");
        std::fs::write(&ep1_flat, b"v1").unwrap();
        std::fs::write(&mv_flat, b"v2").unwrap();
        std::fs::write(&dn_legacy, b"v3").unwrap();

        let mut catalog = BTreeMap::new();
        catalog.insert("16498".to_string(), aot_s1);

        let mut scanned = load_and_scan_saved_downloads_at(&manifest, &dl_dir, &catalog);
        assert_eq!(scanned.len(), 3);

        let found_aot = scanned.iter().find(|s| s.video_path == ep1_flat).unwrap();
        assert_eq!(found_aot.title, "Attack on Titan");
        assert_eq!(found_aot.season_name, "Season 1");
        assert_eq!(found_aot.episode, "1");
        assert_eq!(found_aot.anilist_id, "16498");

        let found_mv = scanned.iter().find(|s| s.video_path == mv_flat).unwrap();
        assert_eq!(found_mv.title, "Spirited Away");
        assert_eq!(found_mv.season_name, "Movies");

        let found_dn = scanned.iter().find(|s| s.video_path == dn_legacy).unwrap();
        assert_eq!(found_dn.title, "Death Note");
        assert_eq!(found_dn.season_name, "Season 1");
        assert_eq!(found_dn.episode, "2");

        // Deleting flat_anime_dir removes it safely while keeping dl_dir & other folders intact
        remove_download_folder(&mut scanned, &dl_dir, Some(&flat_anime_dir), &[ep1_flat.clone()]).unwrap();
        assert!(!flat_anime_dir.exists());
        assert!(dl_dir.exists());
        assert!(mv_flat.is_file());
        assert!(dn_legacy.is_file());

        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn muxes_video_audio_and_arabic_subtitle_into_single_mkv_and_cleans_temp_files() {
        let Some(ffmpeg) = crate::http::which_binary("ffmpeg") else {
            return;
        };
        let Some(ffprobe) = crate::http::which_binary("ffprobe") else {
            return;
        };
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let tmp = std::env::temp_dir().join(format!("e_ma_mux_test_{nanos}"));
        std::fs::create_dir_all(&tmp).unwrap();

        let raw_v = tmp.join("raw_video.mp4");
        let raw_a = tmp.join("raw_audio.m4a");
        let raw_s = tmp.join("sub_ar.srt");
        let out_mkv = tmp.join("Episode 01.mkv");

        let v_ok = std::process::Command::new(&ffmpeg)
            .args([
                "-y", "-f", "lavfi", "-i", "color=c=black:s=160x90:d=1:r=10",
                "-c:v", "libx264", "-pix_fmt", "yuv420p",
            ])
            .arg(&raw_v)
            .status()
            .unwrap()
            .success();
        let a_ok = std::process::Command::new(&ffmpeg)
            .args(["-y", "-f", "lavfi", "-i", "anullsrc=r=44100:cl=mono:d=1", "-c:a", "aac"])
            .arg(&raw_a)
            .status()
            .unwrap()
            .success();
        if !v_ok || !a_ok {
            let _ = std::fs::remove_dir_all(&tmp);
            return;
        }
        std::fs::write(&raw_s, "1\n00:00:00,000 --> 00:00:00,800\nمرحبا بكم\n").unwrap();

        mux_streams_to_single_file(&raw_v, Some(&raw_a), Some(&raw_s), &out_mkv)
            .expect("mux_streams_to_single_file should succeed");
        assert!(out_mkv.is_file());
        assert!(std::fs::metadata(&out_mkv).unwrap().len() > 0);

        let probe = std::process::Command::new(&ffprobe)
            .args(["-v", "error", "-show_entries", "stream=codec_type", "-of", "csv=p=0"])
            .arg(&out_mkv)
            .output()
            .unwrap();
        assert!(probe.status.success());
        let streams = String::from_utf8_lossy(&probe.stdout);
        assert!(streams.contains("video"));
        assert!(streams.contains("audio"));
        assert!(streams.contains("subtitle"));

        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn cleans_orphaned_staging_dirs_while_keeping_current_session() {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let tmp = std::env::temp_dir().join(format!("e_ma_orphan_stage_{nanos}"));
        let dl_dir = tmp.join("downloads");
        let root = active_staging_root(&dl_dir);
        let stale1 = root.join("job_1");
        let stale2 = root.join("job_999_2");
        let current = new_job_staging_dir(&dl_dir, 1);
        std::fs::create_dir_all(&stale1).unwrap();
        std::fs::create_dir_all(&stale2).unwrap();
        std::fs::create_dir_all(&current).unwrap();
        std::fs::write(stale1.join("old.part"), b"old").unwrap();
        std::fs::write(current.join("live.part"), b"live").unwrap();

        let prefix = current_session_staging_prefix();
        cleanup_orphaned_staging_dirs(&dl_dir, Some(&prefix));

        assert!(!stale1.exists());
        assert!(!stale2.exists());
        assert!(current.exists());
        assert!(current.join("live.part").is_file());

        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn auto_clean_enforces_strict_90_percent_24h_pin_playing_and_rewatch_reset() {
        let base = 1_700_000_000_i64;
        let mut item = SavedDownload {
            anime_id: "21::".into(),
            anilist_id: "21".into(),
            title: "One Piece".into(),
            episode: "5".into(),
            video_path: PathBuf::from("/tmp/ep5.mp4"),
            last_opened_at: base,
            ..Default::default()
        };

        // Exactly 90.0% must NOT set reached_90_at or auto-clean
        update_progress_state(&mut item, 0.90, base);
        assert_eq!(item.reached_90_at, None);
        assert!(!should_auto_clean(&item, true, false, base + 100_000));

        // 90.1% triggers reached_90_at; 23h59m59s keeps; 24h00m00s deletes
        update_progress_state(&mut item, 0.901, base);
        assert_eq!(item.reached_90_at, Some(base));
        assert!(!should_auto_clean(&item, true, false, base + 86_399));
        assert!(should_auto_clean(&item, true, false, base + 86_400));

        // Pinned / playing / disabled all block
        let mut pinned_item = item.clone();
        pinned_item.pinned = true;
        assert!(!should_auto_clean(&pinned_item, true, false, base + 120_000));
        assert!(!should_auto_clean(&item, true, true, base + 120_000));
        assert!(!should_auto_clean(&item, false, false, base + 120_000));

        // Rewatching from <90% resets reached_90_at
        item.last_opened_at = base + 90_000;
        update_progress_state(&mut item, 0.40, base + 90_000);
        assert_eq!(item.reached_90_at, None);
        assert!(!should_auto_clean(&item, true, false, base + 250_000));
    }

    #[test]
    fn smart_rolling_respects_exact_5_episode_cap_and_manual_clear() {
        let base = 1_700_000_000_i64;
        let show = AnimeSearchResult {
            anime_id: "555::".into(),
            anilist_id: "555".into(),
            title: "Show 555".into(),
            ..Default::default()
        };
        let known: Vec<String> = (1..=12).map(|n| n.to_string()).collect();
        let saved: Vec<SavedDownload> = (1..=5)
            .map(|n| SavedDownload {
                anime_id: "555::".into(),
                anilist_id: "555".into(),
                title: "Show 555".into(),
                season_name: "Season 1".into(),
                episode: n.to_string(),
                video_path: PathBuf::from(format!("/dl/ep_{n}.mp4")),
                progress_percent: if n <= 2 { 0.95 } else { 0.0 },
                reached_90_at: if n <= 2 { Some(base) } else { None },
                last_opened_at: base,
                ..Default::default()
            })
            .collect();

        let mut bufs = BTreeMap::new();
        record_manual_download_for_rolling(
            &mut bufs,
            &show,
            &(1..=5).map(|n| n.to_string()).collect::<Vec<_>>(),
            "1080p",
            &known,
            &saved,
            &[],
            base,
        );
        assert_eq!(bufs.get("555").map(|b| b.target_buffer_size), Some(5));

        let plan_early = plan_smart_rolling_cycle(
            &mut bufs,
            &saved,
            &[],
            &[],
            true,
            true,
            2 * 1024 * 1024 * 1024,
            None,
            base + 86_399,
        );
        assert!(plan_early.to_delete.is_empty());
        assert!(plan_early.to_enqueue.is_empty());

        let plan_ready = plan_smart_rolling_cycle(
            &mut bufs,
            &saved,
            &[],
            &[],
            true,
            true,
            2 * 1024 * 1024 * 1024,
            None,
            base + 86_400,
        );
        assert_eq!(plan_ready.to_delete.len(), 2);
        assert_eq!(plan_ready.to_enqueue.len(), 1);
        assert_eq!(plan_ready.to_enqueue[0].episodes_to_queue, vec!["6", "7"]);

        // Manual delete all clears buffer
        let mut affected = HashSet::new();
        affected.insert("555".to_string());
        reconcile_manual_deletion_for_rolling(&mut bufs, &affected, &[], &[], base + 90_000);
        assert!(bufs.is_empty());
    }
}

pub const MIN_FREE_STORAGE_BYTES: u64 = 500 * 1024 * 1024;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct RollingShowBuffer {
    pub show_key: String,
    pub anime: AnimeSearchResult,
    pub target_buffer_size: usize,
    pub quality_pref: String,
    #[serde(default)]
    pub known_episodes: Vec<String>,
    #[serde(default)]
    pub pending_replenish: bool,
    #[serde(default)]
    pub updated_at: i64,
}

#[derive(Debug, Clone)]
pub struct RollingReplenishRequest {
    pub show_key: String,
    pub anime: AnimeSearchResult,
    pub episodes_to_queue: Vec<String>,
    pub quality_pref: String,
}

#[derive(Debug, Clone, Default)]
pub struct RollingCyclePlan {
    pub to_delete: Vec<PathBuf>,
    pub to_enqueue: Vec<RollingReplenishRequest>,
    pub skipped_low_storage: bool,
}

pub fn rolling_show_key(anilist_id: &str, title: &str) -> String {
    let clean = crate::miruro::extract_anilist_id(anilist_id).trim();
    if !clean.is_empty() {
        clean.to_string()
    } else {
        format!("title:{}", title.trim().to_lowercase())
    }
}

pub fn rolling_buffers_path() -> PathBuf {
    state_home_dir().join("rolling-buffers.json")
}

pub fn load_rolling_buffers() -> BTreeMap<String, RollingShowBuffer> {
    let path = rolling_buffers_path();
    let Ok(raw) = std::fs::read_to_string(path) else {
        return BTreeMap::new();
    };
    serde_json::from_str::<Vec<RollingShowBuffer>>(&raw)
        .unwrap_or_default()
        .into_iter()
        .filter(|b| !b.show_key.trim().is_empty() && b.target_buffer_size > 0)
        .map(|b| (b.show_key.clone(), b))
        .collect()
}

pub fn save_rolling_buffers(buffers: &BTreeMap<String, RollingShowBuffer>) {
    let path = rolling_buffers_path();
    if let Some(parent) = path.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    let list: Vec<&RollingShowBuffer> = buffers.values().collect();
    if let Ok(json) = serde_json::to_string_pretty(&list) {
        let tmp = path.with_extension("json.tmp");
        if std::fs::write(&tmp, json).is_ok() {
            let _ = std::fs::rename(&tmp, &path);
        }
    }
}

fn rolling_ep_sort_key(ep: &str) -> f64 {
    if let Some((s, e)) = crate::cinema::parse_season_episode_token(ep) {
        return s as f64 * 100_000.0 + e as f64;
    }
    ep.trim().parse::<f64>().unwrap_or(f64::MAX)
}

pub fn record_manual_download_for_rolling(
    buffers: &mut BTreeMap<String, RollingShowBuffer>,
    anime: &AnimeSearchResult,
    queued_episodes: &[String],
    quality_pref: &str,
    known_episodes: &[String],
    existing_saved: &[SavedDownload],
    active_jobs: &[(String, String, String)], // (anilist_id, title, ep)
    now_sec: i64,
) {
    if anime.is_movie_display() || queued_episodes.is_empty() {
        return;
    }
    let key = rolling_show_key(&anime.anilist_id, &anime.title);
    let mut occupied: HashSet<String> = HashSet::new();
    for s in existing_saved {
        if rolling_show_key(&s.anilist_id, &s.title) == key {
            occupied.insert(s.episode.trim().to_string());
        }
    }
    for (al, t, ep) in active_jobs {
        if rolling_show_key(al, t) == key {
            occupied.insert(ep.trim().to_string());
        }
    }
    for ep in queued_episodes {
        let tr = ep.trim();
        if !tr.is_empty() {
            occupied.insert(tr.to_string());
        }
    }
    let prev = buffers.get(&key).cloned();
    let new_target = prev
        .as_ref()
        .map(|b| b.target_buffer_size)
        .unwrap_or(0)
        .max(occupied.len())
        .max(1);
    let merged_known = if !known_episodes.is_empty() {
        known_episodes.to_vec()
    } else {
        prev.as_ref()
            .map(|b| b.known_episodes.clone())
            .unwrap_or_default()
    };
    buffers.insert(
        key.clone(),
        RollingShowBuffer {
            show_key: key,
            anime: anime.clone(),
            target_buffer_size: new_target,
            quality_pref: if quality_pref.trim().is_empty() {
                prev.as_ref()
                    .map(|b| b.quality_pref.clone())
                    .unwrap_or_else(|| "best".to_string())
            } else {
                quality_pref.to_string()
            },
            known_episodes: merged_known,
            pending_replenish: prev.as_ref().map(|b| b.pending_replenish).unwrap_or(false),
            updated_at: now_sec,
        },
    );
}

pub fn seed_rolling_buffers_from_saved(
    buffers: &mut BTreeMap<String, RollingShowBuffer>,
    saved: &[SavedDownload],
    catalog: &BTreeMap<String, AnimeSearchResult>,
    default_quality: &str,
    now_sec: i64,
) {
    let mut grouped: BTreeMap<String, Vec<&SavedDownload>> = BTreeMap::new();
    for item in saved {
        grouped
            .entry(rolling_show_key(&item.anilist_id, &item.title))
            .or_default()
            .push(item);
    }
    for (key, items) in grouped {
        if buffers.contains_key(&key) || items.is_empty() {
            continue;
        }
        let first = items[0];
        let cat = catalog
            .get(&first.anilist_id)
            .or_else(|| catalog.get(&format!("al:{}", first.anilist_id)));
        let is_movie = first.anilist_id.starts_with("mv_")
            || first.season_name.eq_ignore_ascii_case("Movies")
            || cat.is_some_and(|c| c.is_movie_display());
        if is_movie {
            continue;
        }
        let eps: HashSet<&str> = items.iter().map(|i| i.episode.trim()).filter(|s| !s.is_empty()).collect();
        if eps.is_empty() {
            continue;
        }
        let anime = cat.cloned().unwrap_or_else(|| AnimeSearchResult {
            anime_id: if first.anime_id.is_empty() {
                first.anilist_id.clone()
            } else {
                first.anime_id.clone()
            },
            anilist_id: first.anilist_id.clone(),
            title: first.title.clone(),
            ..Default::default()
        });
        buffers.insert(
            key.clone(),
            RollingShowBuffer {
                show_key: key,
                anime,
                target_buffer_size: eps.len(),
                quality_pref: default_quality.to_string(),
                known_episodes: Vec::new(),
                pending_replenish: false,
                updated_at: now_sec,
            },
        );
    }
}

pub fn reconcile_manual_deletion_for_rolling(
    buffers: &mut BTreeMap<String, RollingShowBuffer>,
    affected_keys: &HashSet<String>,
    remaining_saved: &[SavedDownload],
    active_jobs: &[(String, String, String)],
    now_sec: i64,
) {
    for key in affected_keys {
        let Some(buf) = buffers.get_mut(key) else {
            continue;
        };
        let mut occupied: HashSet<String> = HashSet::new();
        for s in remaining_saved {
            if &rolling_show_key(&s.anilist_id, &s.title) == key {
                occupied.insert(s.episode.trim().to_string());
            }
        }
        for (al, t, ep) in active_jobs {
            if &rolling_show_key(al, t) == key {
                occupied.insert(ep.trim().to_string());
            }
        }
        if occupied.is_empty() {
            buffers.remove(key);
        } else {
            buf.target_buffer_size = buf.target_buffer_size.min(occupied.len());
            buf.pending_replenish = false;
            buf.updated_at = now_sec;
        }
    }
}

pub fn plan_smart_rolling_cycle(
    buffers: &mut BTreeMap<String, RollingShowBuffer>,
    saved: &[SavedDownload],
    active_jobs: &[(String, String, String)],
    history: &[crate::models::HistoryEntry],
    auto_clean_enabled: bool,
    smart_rolling_enabled: bool,
    free_disk_bytes: u64,
    active_playing: Option<(&str, &str)>,
    now_sec: i64,
) -> RollingCyclePlan {
    let mut plan = RollingCyclePlan::default();
    if !auto_clean_enabled && !smart_rolling_enabled {
        return plan;
    }

    let mut deleted_paths: HashSet<PathBuf> = HashSet::new();
    let mut deleted_eps_by_show: HashMap<String, HashSet<String>> = HashMap::new();

    for item in saved {
        let key = rolling_show_key(&item.anilist_id, &item.title);
        let eligible = auto_clean_enabled || (smart_rolling_enabled && buffers.contains_key(&key));
        if !eligible {
            continue;
        }
        let playing = active_playing.is_some_and(|(aid, ep)| {
            item.episode == ep
                && (item.anilist_id == aid
                    || crate::miruro::extract_anilist_id(&item.anime_id) == aid)
        });
        if should_auto_clean(item, true, playing, now_sec) {
            plan.to_delete.push(item.video_path.clone());
            deleted_paths.insert(item.video_path.clone());
            deleted_eps_by_show
                .entry(key)
                .or_default()
                .insert(item.episode.trim().to_string());
        }
    }

    if !smart_rolling_enabled {
        return plan;
    }

    let mut watched_by_show: HashMap<String, HashSet<String>> = HashMap::new();
    for h in history {
        let done = h
            .resume
            .as_ref()
            .map(|r| r.progress_fraction() >= 0.90)
            .unwrap_or(true);
        if done {
            watched_by_show
                .entry(rolling_show_key(&h.anilist_id, &h.title))
                .or_default()
                .insert(h.ep_no.trim().to_string());
        }
    }
    for s in saved {
        if s.progress_percent >= 0.90 {
            watched_by_show
                .entry(rolling_show_key(&s.anilist_id, &s.title))
                .or_default()
                .insert(s.episode.trim().to_string());
        }
    }

    for (key, buf) in buffers.iter_mut() {
        let del_eps = deleted_eps_by_show.get(key);
        if del_eps.is_none_or(|s| s.is_empty()) && !buf.pending_replenish {
            continue;
        }
        if free_disk_bytes < MIN_FREE_STORAGE_BYTES {
            plan.skipped_low_storage = true;
            buf.pending_replenish = true;
            buf.updated_at = now_sec;
            continue;
        }

        let mut rem_eps: HashSet<String> = HashSet::new();
        for s in saved {
            if !deleted_paths.contains(&s.video_path) && &rolling_show_key(&s.anilist_id, &s.title) == key {
                rem_eps.insert(s.episode.trim().to_string());
            }
        }
        let mut active_eps: HashSet<String> = HashSet::new();
        for (al, t, ep) in active_jobs {
            if &rolling_show_key(al, t) == key {
                active_eps.insert(ep.trim().to_string());
            }
        }
        let mut occupied: HashSet<&str> = HashSet::new();
        for e in &rem_eps {
            occupied.insert(e.as_str());
        }
        for e in &active_eps {
            occupied.insert(e.as_str());
        }
        let need = buf.target_buffer_size.saturating_sub(occupied.len());
        if need == 0 {
            buf.pending_replenish = false;
            buf.updated_at = now_sec;
            continue;
        }
        if buf.known_episodes.is_empty() {
            buf.pending_replenish = true;
            buf.updated_at = now_sec;
            continue;
        }

        let mut ref_eps: HashSet<String> = HashSet::new();
        ref_eps.extend(rem_eps.iter().cloned());
        ref_eps.extend(active_eps.iter().cloned());
        if let Some(d) = del_eps {
            ref_eps.extend(d.iter().cloned());
        }
        let highest_idx = buf
            .known_episodes
            .iter()
            .enumerate()
            .filter(|(_, e)| ref_eps.contains(e.trim()))
            .map(|(i, _)| i)
            .max();
        let highest_key = ref_eps
            .iter()
            .map(|e| rolling_ep_sort_key(e))
            .filter(|v| *v < f64::MAX)
            .fold(-1.0f64, f64::max);

        let watched = watched_by_show.get(key);
        let candidates: Vec<String> = if let Some(hi) = highest_idx {
            buf.known_episodes.iter().skip(hi + 1).cloned().collect()
        } else {
            buf.known_episodes
                .iter()
                .filter(|e| rolling_ep_sort_key(e) > highest_key)
                .cloned()
                .collect()
        };
        let next_eps: Vec<String> = candidates
            .into_iter()
            .map(|e| e.trim().to_string())
            .filter(|e| {
                !e.is_empty()
                    && !ref_eps.contains(e)
                    && !watched.is_some_and(|w| w.contains(e))
            })
            .take(need)
            .collect();
        if !next_eps.is_empty() {
            plan.to_enqueue.push(RollingReplenishRequest {
                show_key: key.clone(),
                anime: buf.anime.clone(),
                episodes_to_queue: next_eps,
                quality_pref: buf.quality_pref.clone(),
            });
        }
        buf.pending_replenish = false;
        buf.updated_at = now_sec;
    }

    plan
}

pub fn available_disk_bytes(dir: &Path) -> u64 {
    #[cfg(unix)]
    {
        let _ = std::fs::create_dir_all(dir);
        if let Ok(out) = std::process::Command::new("df")
            .arg("-Pk")
            .arg(dir)
            .output()
        {
            if out.status.success() {
                let text = String::from_utf8_lossy(&out.stdout);
                if let Some(line) = text.lines().nth(1) {
                    let cols: Vec<&str> = line.split_whitespace().collect();
                    if let Some(avail_kb) = cols.get(3).and_then(|s| s.parse::<u64>().ok()) {
                        return avail_kb.saturating_mul(1024);
                    }
                }
            }
        }
    }
    u64::MAX
}
