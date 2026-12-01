use crate::history::state_home_dir;
use crate::models::AnimeSearchResult;
use anyhow::Result;
use serde::{Deserialize, Serialize};
use std::collections::{HashMap, HashSet};
use std::path::{Path, PathBuf};
use std::time::UNIX_EPOCH;

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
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
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
struct SavedDownloadsManifest {
    version: u32,
    items: Vec<SavedDownload>,
}

pub fn sanitize_filename(raw: &str) -> String {
    raw.chars()
        .map(|c| {
            if matches!(c, '<' | '>' | ':' | '"' | '/' | '\\' | '|' | '?' | '*') {
                '_'
            } else {
                c
            }
        })
        .collect()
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
    let episode = ep_part.trim();
    if title.is_empty() || episode.is_empty() {
        return None;
    }
    Some((title.to_string(), episode.to_string()))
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
    catalog: &HashMap<String, AnimeSearchResult>,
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
        out.push(item);
    }

    if let Ok(entries) = std::fs::read_dir(dl_dir) {
        for entry in entries.flatten() {
            let path = entry.path();
            if !path.is_file() || seen_paths.contains(&path) {
                continue;
            }
            let Some(fname) = path.file_name().and_then(|s| s.to_str()) else {
                continue;
            };
            let Some((raw_title, episode)) = parse_downloaded_filename(fname) else {
                continue;
            };

            let matched_anime = catalog.values().find(|a| {
                sanitize_filename(&a.title).eq_ignore_ascii_case(&raw_title)
                    || a.english_title
                        .as_deref()
                        .is_some_and(|e| sanitize_filename(e).eq_ignore_ascii_case(&raw_title))
            });

            let (anime_id, anilist_id, title) = match matched_anime {
                Some(a) => (a.anime_id.clone(), a.anilist_id.clone(), a.title.clone()),
                None => (String::new(), String::new(), raw_title),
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
                video_path: path,
            });
        }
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
    catalog: &HashMap<String, AnimeSearchResult>,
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

pub fn remove_saved_download(items: &mut Vec<SavedDownload>, video_path: &Path) -> Result<()> {
    if let Some(sub) = find_companion_subtitle(video_path) {
        if sub.is_file() {
            let _ = std::fs::remove_file(sub);
        }
    }
    if video_path.is_file() {
        std::fs::remove_file(video_path)?;
    }
    items.retain(|item| item.video_path != video_path);
    save_saved_downloads_at(&downloads_manifest_path(), items)?;
    Ok(())
}

pub fn find_saved_episode<'a>(
    items: &'a [SavedDownload],
    anilist_id: &str,
    title: &str,
    ep_no: &str,
) -> Option<&'a SavedDownload> {
    let safe_title = sanitize_filename(title);
    items.iter().find(|item| {
        if item.episode != ep_no || !item.video_path.is_file() {
            return false;
        }
        (!anilist_id.is_empty() && item.anilist_id == anilist_id)
            || sanitize_filename(&item.title).eq_ignore_ascii_case(&safe_title)
    })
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
        let tmp = std::env::temp_dir().join(format!("ani_gui_dl_test_{nanos}"));
        let dl_dir = tmp.join("downloads");
        std::fs::create_dir_all(&dl_dir).unwrap();
        let manifest = tmp.join("downloads.json");

        let video = dl_dir.join("Solo Leveling Episode 3.mp4");
        let sub = dl_dir.join("Solo Leveling Episode 3.ass");
        std::fs::write(&video, b"fake mp4 payload").unwrap();
        std::fs::write(&sub, b"[Events]\nDialogue: test").unwrap();

        let mut catalog = HashMap::new();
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
}
