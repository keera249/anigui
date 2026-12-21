use crate::history::{state_home_dir, unix_now};
use crate::http::shared_download_agent;
use serde::{Deserialize, Serialize};
use std::collections::{HashMap, HashSet};
use std::path::PathBuf;
use std::time::Duration;

const FILLER_TTL_FINISHED_SECS: i64 = 7 * 86_400; // 7 days
const FILLER_TTL_AIRING_SECS: i64 = 12 * 3_600; // 12 hours
const MAX_JIKAN_PAGES: u32 = 25;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum EpisodeFillerKind {
    Canon,
    Filler,
    Recap,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AnimeFillerMap {
    pub mal_id: String,
    #[serde(default)]
    pub is_airing: bool,
    pub fetched_at_unix: i64,
    #[serde(default)]
    pub episodes: HashMap<i32, EpisodeFillerKind>,
}

impl AnimeFillerMap {
    pub fn has_filler_or_recap(&self) -> bool {
        self.episodes
            .values()
            .any(|k| !matches!(k, EpisodeFillerKind::Canon))
    }

    pub fn filler_or_recap_count(&self) -> usize {
        self.episodes
            .values()
            .filter(|k| !matches!(k, EpisodeFillerKind::Canon))
            .count()
    }

    pub fn kind_for(&self, ep: i32) -> EpisodeFillerKind {
        self.episodes
            .get(&ep)
            .copied()
            .unwrap_or(EpisodeFillerKind::Canon)
    }

    pub fn is_filler_or_recap(&self, ep: i32) -> bool {
        matches!(
            self.episodes.get(&ep),
            Some(EpisodeFillerKind::Filler | EpisodeFillerKind::Recap)
        )
    }

    pub fn is_fresh(&self, current_unix: i64) -> bool {
        let ttl = if self.is_airing {
            FILLER_TTL_AIRING_SECS
        } else {
            FILLER_TTL_FINISHED_SECS
        };
        current_unix.saturating_sub(self.fetched_at_unix) < ttl
    }
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
struct FillerCacheDisk {
    #[serde(default)]
    by_mal: HashMap<String, AnimeFillerMap>,
    #[serde(default)]
    al_to_mal: HashMap<String, String>,
}

pub fn parse_episode_int(ep_token: &str) -> Option<i32> {
    let t = ep_token.trim();
    if t.is_empty() {
        return None;
    }
    if let Ok(v) = t.parse::<i32>() {
        return (v > 0).then_some(v);
    }
    if let Ok(f) = t.parse::<f64>() {
        if f > 0.0 && f.fract() == 0.0 && f <= i32::MAX as f64 {
            return Some(f as i32);
        }
    }
    let lower = t.to_ascii_lowercase();
    let stripped = lower
        .strip_prefix("episode")
        .or_else(|| lower.strip_prefix("ep."))
        .or_else(|| lower.strip_prefix("ep"))
        .map(str::trim);
    if let Some(rest) = stripped {
        if let Ok(v) = rest.parse::<i32>() {
            return (v > 0).then_some(v);
        }
    }
    None
}

fn filler_cache_path() -> PathBuf {
    state_home_dir().join("filler_guide_cache.json")
}

fn hide_filler_path() -> PathBuf {
    state_home_dir().join("hide_filler.json")
}

fn load_filler_cache_disk() -> FillerCacheDisk {
    let Ok(raw) = std::fs::read_to_string(filler_cache_path()) else {
        return FillerCacheDisk::default();
    };
    serde_json::from_str(&raw).unwrap_or_default()
}

fn save_filler_cache_disk(cache: &FillerCacheDisk) {
    let path = filler_cache_path();
    if let Some(parent) = path.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    if let Ok(json) = serde_json::to_string_pretty(cache) {
        let tmp = path.with_extension("json.tmp");
        if std::fs::write(&tmp, json).is_ok() {
            let _ = std::fs::rename(&tmp, &path);
        }
    }
}

pub fn load_hide_filler_ids() -> HashSet<String> {
    let Ok(raw) = std::fs::read_to_string(hide_filler_path()) else {
        return HashSet::new();
    };
    serde_json::from_str(&raw).unwrap_or_default()
}

pub fn save_hide_filler_ids(ids: &HashSet<String>) {
    let path = hide_filler_path();
    if let Some(parent) = path.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    if let Ok(json) = serde_json::to_string_pretty(ids) {
        let tmp = path.with_extension("json.tmp");
        if std::fs::write(&tmp, json).is_ok() {
            let _ = std::fs::rename(&tmp, &path);
        }
    }
}

pub fn cached_filler_map(anilist_id: &str, mal_id: Option<&str>) -> Option<AnimeFillerMap> {
    let disk = load_filler_cache_disk();
    let resolved_mal = mal_id
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(String::from)
        .or_else(|| {
            let al = crate::miruro::extract_anilist_id(anilist_id).trim();
            disk.al_to_mal.get(al).cloned()
        })?;
    disk.by_mal.get(&resolved_mal).cloned()
}

/// Returns `(filler_or_recap_episode_numbers, skip_filler_enabled)` strictly from local cache + toggle state.
pub fn session_filler_flags(anilist_id: &str, mal_id: Option<&str>) -> (Vec<i32>, bool) {
    let clean_al = crate::miruro::extract_anilist_id(anilist_id).trim().to_string();
    let skip_enabled = !clean_al.is_empty() && load_hide_filler_ids().contains(&clean_al);
    let Some(map) = cached_filler_map(&clean_al, mal_id) else {
        return (Vec::new(), skip_enabled);
    };
    let mut eps: Vec<i32> = map
        .episodes
        .iter()
        .filter(|(_, k)| !matches!(k, EpisodeFillerKind::Canon))
        .map(|(&ep, _)| ep)
        .collect();
    eps.sort_unstable();
    (eps, skip_enabled)
}

pub fn parse_jikan_episodes_page(
    json: &serde_json::Value,
    out: &mut HashMap<i32, EpisodeFillerKind>,
) -> bool {
    if let Some(arr) = json.get("data").and_then(|v| v.as_array()) {
        for item in arr {
            let ep_num = item
                .get("mal_id")
                .and_then(|v| v.as_i64())
                .and_then(|n| i32::try_from(n).ok())
                .filter(|&n| n > 0);
            let Some(ep) = ep_num else {
                continue;
            };
            let is_recap = item.get("recap").and_then(|v| v.as_bool()).unwrap_or(false);
            let is_filler = item.get("filler").and_then(|v| v.as_bool()).unwrap_or(false);
            let kind = if is_recap {
                EpisodeFillerKind::Recap
            } else if is_filler {
                EpisodeFillerKind::Filler
            } else {
                EpisodeFillerKind::Canon
            };
            out.insert(ep, kind);
        }
    }
    json.pointer("/pagination/has_next_page")
        .and_then(|v| v.as_bool())
        .unwrap_or(false)
}

fn fetch_jikan_page(mal_id: &str, page: u32) -> Option<serde_json::Value> {
    let url = format!("https://api.jikan.moe/v4/anime/{mal_id}/episodes?page={page}");
    let agent = shared_download_agent();
    let backoffs_ms = [1000_u64, 2000, 3500];
    for attempt in 0..4 {
        match agent.get(&url).timeout(Duration::from_secs(12)).call() {
            Ok(resp) => {
                if let Ok(json) = resp.into_json::<serde_json::Value>() {
                    return Some(json);
                }
            }
            Err(ureq::Error::Status(429, _)) | Err(ureq::Error::Status(503, _)) => {}
            Err(_) => {
                if attempt >= 2 {
                    return None;
                }
            }
        }
        if attempt < backoffs_ms.len() {
            std::thread::sleep(Duration::from_millis(backoffs_ms[attempt]));
        }
    }
    None
}

fn normalize_title_for_jikan_match(s: &str) -> String {
    s.chars()
        .filter(|c| c.is_ascii_alphanumeric())
        .map(|c| c.to_ascii_lowercase())
        .collect()
}

fn search_jikan_mal_id_by_title(title_hints: &[&str]) -> Option<String> {
    let agent = shared_download_agent();
    for raw in title_hints {
        let q = raw.trim();
        if q.is_empty() {
            continue;
        }
        let enc: String = url::form_urlencoded::byte_serialize(q.as_bytes()).collect();
        let url = format!("https://api.jikan.moe/v4/anime?q={enc}&limit=5");
        let Ok(resp) = agent.get(&url).timeout(Duration::from_secs(10)).call() else {
            continue;
        };
        let Ok(json) = resp.into_json::<serde_json::Value>() else {
            continue;
        };
        let Some(arr) = json.get("data").and_then(|v| v.as_array()) else {
            continue;
        };
        let target = normalize_title_for_jikan_match(q);
        let mut fallback: Option<String> = None;
        for item in arr {
            let Some(id) = item.get("mal_id").and_then(|v| v.as_i64()).filter(|&n| n > 0) else {
                continue;
            };
            let t_type = item
                .get("type")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .trim()
                .to_ascii_uppercase();
            if matches!(t_type.as_str(), "MUSIC" | "CM" | "PV") {
                continue;
            }
            let matches_exact = [
                item.get("title").and_then(|v| v.as_str()),
                item.get("title_english").and_then(|v| v.as_str()),
            ]
            .into_iter()
            .flatten()
            .any(|t| normalize_title_for_jikan_match(t) == target);
            if matches_exact {
                return Some(id.to_string());
            }
            if fallback.is_none() && matches!(t_type.as_str(), "TV" | "ONA" | "OVA" | "MOVIE") {
                fallback = Some(id.to_string());
            }
        }
        if fallback.is_some() {
            return fallback;
        }
        std::thread::sleep(Duration::from_millis(350));
    }
    None
}

/// Loads filler/recap map for `(anilist_id, mal_id)` from disk cache or Jikan API v4.
/// Returns `None` silently if `mal_id` is absent or Jikan fails.
pub fn fetch_or_load_filler_map(
    anilist_id: &str,
    mal_id_opt: Option<&str>,
    is_airing: bool,
) -> Option<AnimeFillerMap> {
    fetch_or_load_filler_map_with_title(anilist_id, mal_id_opt, is_airing, &[])
}

pub fn fetch_or_load_filler_map_with_title(
    anilist_id: &str,
    mal_id_opt: Option<&str>,
    is_airing: bool,
    title_hints: &[&str],
) -> Option<AnimeFillerMap> {
    let clean_al = crate::miruro::extract_anilist_id(anilist_id)
        .trim()
        .to_string();
    let now = unix_now() as i64;

    let mut disk = load_filler_cache_disk();
    let mut mal_id = mal_id_opt
        .map(str::trim)
        .filter(|s| !s.is_empty() && s.chars().all(|c| c.is_ascii_digit()))
        .map(String::from)
        .or_else(|| disk.al_to_mal.get(&clean_al).cloned())
        .or_else(|| {
            if !clean_al.is_empty() {
                crate::posters::fetch_mal_id_for_anilist(&clean_al).or_else(|| {
                    std::thread::sleep(Duration::from_millis(550));
                    crate::posters::fetch_mal_id_for_anilist(&clean_al)
                })
            } else {
                None
            }
        })
        .or_else(|| search_jikan_mal_id_by_title(title_hints))?;

    mal_id = mal_id.trim().to_string();
    if mal_id.is_empty() {
        return None;
    }

    if let Some(cached) = disk.by_mal.get(&mal_id) {
        if cached.is_fresh(now) {
            if !clean_al.is_empty() && disk.al_to_mal.get(&clean_al) != Some(&mal_id) {
                disk.al_to_mal.insert(clean_al, mal_id);
                save_filler_cache_disk(&disk);
            }
            return Some(cached.clone());
        }
    }

    let mut episodes: HashMap<i32, EpisodeFillerKind> = HashMap::new();
    let mut page = 1_u32;
    let mut fetch_ok = false;
    let mut completed_all_pages = false;
    while page <= MAX_JIKAN_PAGES {
        if page > 1 {
            std::thread::sleep(Duration::from_millis(420));
        }
        let Some(json) = fetch_jikan_page(&mal_id, page) else {
            break;
        };
        fetch_ok = true;
        let has_next = parse_jikan_episodes_page(&json, &mut episodes);
        if !has_next {
            completed_all_pages = true;
            break;
        }
        page += 1;
    }

    if !fetch_ok {
        return disk.by_mal.get(&mal_id).cloned();
    }

    let map = AnimeFillerMap {
        mal_id: mal_id.clone(),
        is_airing,
        fetched_at_unix: now,
        episodes,
    };
    if completed_all_pages || page > MAX_JIKAN_PAGES {
        disk.by_mal.insert(mal_id.clone(), map.clone());
        if !clean_al.is_empty() {
            disk.al_to_mal.insert(clean_al, mal_id);
        }
        save_filler_cache_disk(&disk);
    }
    Some(map)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_jikan_episodes_canon_filler_and_recap() {
        let page1 = serde_json::json!({
            "pagination": { "has_next_page": true },
            "data": [
                { "mal_id": 1, "filler": false, "recap": false },
                { "mal_id": 2, "filler": true, "recap": false },
                { "mal_id": 3, "filler": false, "recap": true }
            ]
        });
        let page2 = serde_json::json!({
            "pagination": { "has_next_page": false },
            "data": [
                { "mal_id": 4, "filler": true, "recap": true },
                { "mal_id": 5, "filler": false, "recap": false }
            ]
        });

        let mut eps = HashMap::new();
        assert!(parse_jikan_episodes_page(&page1, &mut eps));
        assert!(!parse_jikan_episodes_page(&page2, &mut eps));

        let map = AnimeFillerMap {
            mal_id: "21".to_string(),
            is_airing: false,
            fetched_at_unix: 1_700_000_000,
            episodes: eps,
        };
        assert_eq!(map.kind_for(1), EpisodeFillerKind::Canon);
        assert_eq!(map.kind_for(2), EpisodeFillerKind::Filler);
        assert_eq!(map.kind_for(3), EpisodeFillerKind::Recap);
        assert_eq!(map.kind_for(4), EpisodeFillerKind::Recap);
        assert_eq!(map.kind_for(99), EpisodeFillerKind::Canon);
        assert!(map.has_filler_or_recap());
        assert_eq!(map.filler_or_recap_count(), 3);
        assert!(map.is_filler_or_recap(2));
        assert!(map.is_filler_or_recap(3));
        assert!(!map.is_filler_or_recap(1));
    }

    #[test]
    fn ttl_respects_airing_vs_finished_windows() {
        let base = 1_700_000_000_i64;
        let finished = AnimeFillerMap {
            mal_id: "1".to_string(),
            is_airing: false,
            fetched_at_unix: base,
            episodes: HashMap::new(),
        };
        assert!(finished.is_fresh(base + 3 * 86_400));
        assert!(!finished.is_fresh(base + 8 * 86_400));

        let airing = AnimeFillerMap {
            mal_id: "2".to_string(),
            is_airing: true,
            fetched_at_unix: base,
            episodes: HashMap::new(),
        };
        assert!(airing.is_fresh(base + 6 * 3_600));
        assert!(!airing.is_fresh(base + 13 * 3_600));
    }

    #[test]
    fn parse_episode_int_supports_padded_decimals_and_ep_prefixes() {
        assert_eq!(parse_episode_int("1"), Some(1));
        assert_eq!(parse_episode_int("02"), Some(2));
        assert_eq!(parse_episode_int("12.0"), Some(12));
        assert_eq!(parse_episode_int("Ep 24"), Some(24));
        assert_eq!(parse_episode_int("Episode 105"), Some(105));
        assert_eq!(parse_episode_int("12.5"), None);
        assert_eq!(parse_episode_int("S01E05"), None);
        assert_eq!(parse_episode_int("0"), None);
    }
}
