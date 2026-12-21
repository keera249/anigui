use crate::cinema::{CINEMETA_BASE, TMDB_PROXY_BASE};
use crate::history::state_home_dir;
use crate::http::{http_get_text, http_post_json};
use crate::i18n::{AppLanguage, ltr_iso, ui_text};
use crate::miruro::extract_anilist_id;
use crate::models::{AnimeSearchResult, MediaKind};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::{HashMap, HashSet};
use std::path::PathBuf;
use std::sync::{Mutex, OnceLock};
use std::time::{SystemTime, UNIX_EPOCH};

const ANILIST_GRAPHQL: &str = "https://graphql.anilist.co";
const CACHE_TTL_SECS: u64 = 45 * 60;

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct NextEpisodeInfo {
    pub anilist_id: String,
    pub media_kind: MediaKind,
    pub title: String,
    #[serde(default)]
    pub cover_url: Option<String>,
    #[serde(default)]
    pub episode_number: Option<u32>,
    #[serde(default)]
    pub season_number: Option<u32>,
    pub airing_at_unix: u64,
    #[serde(default)]
    pub air_date_ymd: Option<String>,
    #[serde(default)]
    pub date_only: bool,
    #[serde(default)]
    pub media_status: String,
    #[serde(default)]
    pub fetched_at_unix: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
struct CacheRecord {
    info: Option<NextEpisodeInfo>,
    fetched_at_unix: u64,
}

static MEM_CACHE: OnceLock<Mutex<HashMap<String, CacheRecord>>> = OnceLock::new();
static DISK_LOADED: OnceLock<()> = OnceLock::new();

pub fn now_unix_secs() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0)
}

fn cache_file_path() -> PathBuf {
    state_home_dir().join("next_episode_cache.json")
}

fn mem_cache() -> &'static Mutex<HashMap<String, CacheRecord>> {
    MEM_CACHE.get_or_init(|| Mutex::new(HashMap::new()))
}

fn ensure_disk_loaded() {
    DISK_LOADED.get_or_init(|| {
        let path = cache_file_path();
        if let Ok(raw) = std::fs::read_to_string(&path) {
            if let Ok(map) = serde_json::from_str::<HashMap<String, CacheRecord>>(&raw) {
                if let Ok(mut guard) = mem_cache().lock() {
                    guard.extend(map);
                }
            }
        }
    });
}

fn persist_disk_cache() {
    let now = now_unix_secs();
    let snapshot: HashMap<String, CacheRecord> = {
        let Ok(guard) = mem_cache().lock() else {
            return;
        };
        guard
            .iter()
            .filter(|(_, v)| now.saturating_sub(v.fetched_at_unix) <= CACHE_TTL_SECS * 4)
            .map(|(k, v)| (k.clone(), v.clone()))
            .collect()
    };
    let path = cache_file_path();
    if let Some(parent) = path.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    if let Ok(json) = serde_json::to_string(&snapshot) {
        let tmp = path.with_extension("json.tmp");
        if std::fs::write(&tmp, &json).is_ok() {
            if std::fs::rename(&tmp, &path).is_err() {
                let _ = std::fs::write(&path, &json);
                let _ = std::fs::remove_file(&tmp);
            }
        }
    }
}

fn is_record_fresh(rec: &CacheRecord, now: u64) -> bool {
    if now.saturating_sub(rec.fetched_at_unix) >= CACHE_TTL_SECS {
        return false;
    }
    if let Some(ref info) = rec.info {
        if !info.date_only && info.airing_at_unix < now.saturating_sub(3600) {
            return false;
        }
    }
    true
}

pub fn is_finished_status(raw: &str) -> bool {
    matches!(
        raw.trim().to_ascii_uppercase().as_str(),
        "FINISHED" | "CANCELLED" | "ENDED" | "CANCELED"
    )
}

/// Howard Hinnant civil-from-days / days-from-civil (1970-01-01 = 0).
fn days_from_civil(y: i64, m: i64, d: i64) -> i64 {
    let y = y - if m <= 2 { 1 } else { 0 };
    let era = if y >= 0 { y } else { y - 399 } / 400;
    let yoe = y - era * 400;
    let doy = (153 * (m + if m > 2 { -3 } else { 9 }) + 2) / 5 + d - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146097 + doe - 719468
}

fn civil_from_days(z: i64) -> (i64, u32, u32) {
    let z = z + 719468;
    let era = if z >= 0 { z } else { z - 146096 } / 146097;
    let doe = z - era * 146097;
    let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
    let y = yoe + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = mp + if mp < 10 { 3 } else { -9 };
    (y + if m <= 2 { 1 } else { 0 }, m as u32, d as u32)
}

fn parse_ymd_epoch_day(ymd: &str) -> Option<i64> {
    let mut parts = ymd.trim().split('-');
    let y: i64 = parts.next()?.parse().ok()?;
    let m: i64 = parts.next()?.parse().ok()?;
    let d: i64 = parts.next()?.parse().ok()?;
    if !(1970..=2100).contains(&y) || !(1..=12).contains(&m) || !(1..=31).contains(&d) {
        return None;
    }
    Some(days_from_civil(y, m, d))
}

fn ar_days(d: u64) -> String {
    match d {
        1 => "يوم".to_string(),
        2 => "يومين".to_string(),
        3..=10 => format!("{} أيام", ltr_iso(&d.to_string())),
        _ => format!("{} يوماً", ltr_iso(&d.to_string())),
    }
}

fn ar_hours(h: u64) -> String {
    match h {
        1 => "ساعة".to_string(),
        2 => "ساعتين".to_string(),
        3..=10 => format!("{} ساعات", ltr_iso(&h.to_string())),
        _ => format!("{} ساعة", ltr_iso(&h.to_string())),
    }
}

fn ar_mins(m: u64) -> String {
    match m {
        1 => "دقيقة".to_string(),
        2 => "دقيقتين".to_string(),
        3..=10 => format!("{} دقائق", ltr_iso(&m.to_string())),
        _ => format!("{} دقيقة", ltr_iso(&m.to_string())),
    }
}

pub fn episode_prefix_raw(info: &NextEpisodeInfo, lang: AppLanguage) -> String {
    match (info.media_kind, info.season_number, info.episode_number) {
        (MediaKind::Series, Some(s), Some(e)) => {
            if lang == AppLanguage::Arabic {
                format!(
                    "الموسم {} الحلقة {}",
                    ltr_iso(&s.to_string()),
                    ltr_iso(&e.to_string())
                )
            } else {
                format!("S{s:02}E{e:02}")
            }
        }
        (_, _, Some(e)) => {
            if lang == AppLanguage::Arabic {
                format!("الحلقة {}", ltr_iso(&e.to_string()))
            } else {
                format!("Ep {e}")
            }
        }
        _ => {
            if lang == AppLanguage::Arabic {
                "الحلقة القادمة".to_string()
            } else {
                "Next Ep".to_string()
            }
        }
    }
}

pub fn format_banner_raw(info: &NextEpisodeInfo, now_unix: u64, lang: AppLanguage) -> Option<String> {
    if info.media_kind == MediaKind::Movie || is_finished_status(&info.media_status) {
        return None;
    }
    let prefix = episode_prefix_raw(info, lang);
    if info.date_only {
        let target_day = parse_ymd_epoch_day(info.air_date_ymd.as_deref()?)?;
        let today = (now_unix / 86_400) as i64;
        let diff_days = target_day - today;
        if diff_days < 0 {
            return None;
        }
        let d = diff_days as u64;
        return Some(if lang == AppLanguage::Arabic {
            match d {
                0 => format!("{prefix} تُعرض اليوم"),
                1 => format!("{prefix} غداً"),
                _ => format!("{prefix} بعد {}", ar_days(d)),
            }
        } else {
            match d {
                0 => format!("{prefix} airs today"),
                1 => format!("{prefix} tomorrow"),
                _ => format!("{prefix} in {d} days"),
            }
        });
    }

    let diff = info.airing_at_unix as i64 - now_unix as i64;
    if diff <= 0 {
        return if diff > -6 * 3600 {
            Some(if lang == AppLanguage::Arabic {
                format!("{prefix} تُعرض اليوم")
            } else {
                format!("{prefix} airs today")
            })
        } else {
            None
        };
    }

    let total_mins = (diff as u64 / 60).max(1);
    let days = total_mins / (24 * 60);
    let hours = (total_mins % (24 * 60)) / 60;
    let mins = total_mins % 60;
    let same_day = (info.airing_at_unix / 86_400) == (now_unix / 86_400);

    Some(if lang == AppLanguage::Arabic {
        if days > 0 && hours > 0 {
            format!("{prefix} بعد {} و{}", ar_days(days), ar_hours(hours))
        } else if days > 0 {
            format!("{prefix} بعد {}", ar_days(days))
        } else if hours > 0 && same_day {
            if hours <= 2 && mins > 0 {
                format!("{prefix} اليوم بعد {} و{}", ar_hours(hours), ar_mins(mins))
            } else {
                format!("{prefix} اليوم بعد {}", ar_hours(hours))
            }
        } else if hours > 0 {
            if hours <= 2 && mins > 0 {
                format!("{prefix} بعد {} و{}", ar_hours(hours), ar_mins(mins))
            } else {
                format!("{prefix} بعد {}", ar_hours(hours))
            }
        } else {
            format!("{prefix} بعد {}", ar_mins(mins))
        }
    } else if days > 0 && hours > 0 {
        format!("{prefix} in {days}d {hours}h")
    } else if days > 0 {
        format!("{prefix} in {days}d")
    } else if hours > 0 && mins > 0 {
        format!("{prefix} in {hours}h {mins}m")
    } else if hours > 0 {
        format!("{prefix} in {hours}h")
    } else {
        format!("{prefix} in {mins}m")
    })
}

pub fn format_banner(info: &NextEpisodeInfo, now_unix: u64, lang: AppLanguage) -> Option<String> {
    format_banner_raw(info, now_unix, lang).map(|raw| ui_text(lang, &raw))
}

pub fn format_compact_badge_raw(
    info: &NextEpisodeInfo,
    now_unix: u64,
    lang: AppLanguage,
) -> Option<String> {
    if info.media_kind == MediaKind::Movie || is_finished_status(&info.media_status) {
        return None;
    }
    if info.date_only {
        let target_day = parse_ymd_epoch_day(info.air_date_ymd.as_deref()?)?;
        let today = (now_unix / 86_400) as i64;
        let diff_days = target_day - today;
        if diff_days < 0 {
            return None;
        }
        let d = diff_days as u64;
        return Some(if lang == AppLanguage::Arabic {
            match d {
                0 => "اليوم".to_string(),
                1 => "غداً".to_string(),
                _ => format!("بعد {}", ar_days(d)),
            }
        } else {
            match d {
                0 => "Today".to_string(),
                1 => "Tomorrow".to_string(),
                _ => format!("{d}d"),
            }
        });
    }

    let diff = info.airing_at_unix as i64 - now_unix as i64;
    if diff <= 0 {
        return if diff > -6 * 3600 {
            Some(if lang == AppLanguage::Arabic {
                "اليوم".to_string()
            } else {
                "Today".to_string()
            })
        } else {
            None
        };
    }

    let total_mins = (diff as u64 / 60).max(1);
    let days = total_mins / (24 * 60);
    let hours = (total_mins % (24 * 60)) / 60;
    let mins = total_mins % 60;
    Some(if lang == AppLanguage::Arabic {
        if days > 0 {
            format!("بعد {}", ar_days(days))
        } else if hours > 0 {
            format!("بعد {}", ar_hours(hours))
        } else {
            format!("بعد {}", ar_mins(mins))
        }
    } else if days > 0 {
        format!("{days}d {hours}h")
    } else if hours > 0 {
        format!("{hours}h {mins}m")
    } else {
        format!("{mins}m")
    })
}

pub fn format_compact_badge(
    info: &NextEpisodeInfo,
    now_unix: u64,
    lang: AppLanguage,
) -> Option<String> {
    format_compact_badge_raw(info, now_unix, lang).map(|raw| ui_text(lang, &raw))
}

pub fn get_cached_if_fresh(anilist_id: &str) -> Option<NextEpisodeInfo> {
    ensure_disk_loaded();
    let clean = extract_anilist_id(anilist_id);
    let now = now_unix_secs();
    let guard = mem_cache().lock().ok()?;
    let rec = guard.get(clean)?;
    if is_record_fresh(rec, now) {
        rec.info.clone()
    } else {
        None
    }
}

pub fn fetch_for_items(
    items: &[AnimeSearchResult],
    force_refresh: bool,
) -> HashMap<String, NextEpisodeInfo> {
    ensure_disk_loaded();
    let now = now_unix_secs();
    let mut out = HashMap::new();
    let mut anime_to_fetch: Vec<String> = Vec::new();
    let mut series_to_fetch: Vec<AnimeSearchResult> = Vec::new();
    let mut seen_anime = HashSet::new();
    let mut seen_series = HashSet::new();

    {
        let guard = mem_cache().lock().ok();
        for item in items {
            let clean = extract_anilist_id(&item.anilist_id).trim().to_string();
            if clean.is_empty() || item.is_movie_display() {
                continue;
            }
            if !force_refresh {
                if let Some(ref g) = guard {
                    if let Some(rec) = g.get(&clean) {
                        if is_record_fresh(rec, now) {
                            if let Some(ref info) = rec.info {
                                out.insert(clean.clone(), info.clone());
                            }
                            continue;
                        }
                    }
                }
            }
            if item.is_series() || clean.starts_with("tv_") {
                if seen_series.insert(clean) {
                    series_to_fetch.push(item.clone());
                }
            } else if clean.parse::<i64>().is_ok() && seen_anime.insert(clean.clone()) {
                anime_to_fetch.push(clean);
            }
        }
    }

    let mut fetched_any = false;
    if !anime_to_fetch.is_empty() {
        fetched_any = true;
        let anime_map = fetch_anilist_batch(&anime_to_fetch, now);
        if let Ok(mut guard) = mem_cache().lock() {
            for id in &anime_to_fetch {
                let info = anime_map.get(id).cloned().flatten();
                guard.insert(
                    id.clone(),
                    CacheRecord {
                        info: info.clone(),
                        fetched_at_unix: now,
                    },
                );
                if let Some(valid) = info {
                    out.insert(id.clone(), valid);
                }
            }
        }
    }

    if !series_to_fetch.is_empty() {
        fetched_any = true;
        let capped: Vec<AnimeSearchResult> = series_to_fetch.into_iter().take(20).collect();
        let handles: Vec<_> = capped
            .into_iter()
            .map(|s_item| {
                std::thread::spawn(move || {
                    let clean = extract_anilist_id(&s_item.anilist_id).trim().to_string();
                    let info = fetch_series_next_episode(&s_item, now);
                    (clean, info)
                })
            })
            .collect();
        for h in handles {
            if let Ok((clean, info)) = h.join() {
                if let Ok(mut guard) = mem_cache().lock() {
                    guard.insert(
                        clean.clone(),
                        CacheRecord {
                            info: info.clone(),
                            fetched_at_unix: now,
                        },
                    );
                }
                if let Some(valid) = info {
                    out.insert(clean, valid);
                }
            }
        }
    }

    if fetched_any {
        persist_disk_cache();
    }
    out
}

pub fn fetch_for_single(item: &AnimeSearchResult, force_refresh: bool) -> Option<NextEpisodeInfo> {
    if item.is_movie_display() {
        return None;
    }
    let clean = extract_anilist_id(&item.anilist_id).trim().to_string();
    let map = fetch_for_items(std::slice::from_ref(item), force_refresh);
    map.get(&clean).cloned()
}

fn fetch_anilist_batch(ids: &[String], now: u64) -> HashMap<String, Option<NextEpisodeInfo>> {
    let numeric: Vec<i64> = ids
        .iter()
        .filter_map(|s| s.trim().parse::<i64>().ok())
        .filter(|&n| n > 0)
        .collect();
    let mut out = HashMap::new();
    if numeric.is_empty() {
        return out;
    }

    let query = "query ($ids: [Int]) {
      Page(page: 1, perPage: 50) {
        media(id_in: $ids, type: ANIME) {
          id
          status
          format
          title { english romaji }
          coverImage { extraLarge large medium }
          nextAiringEpisode { airingAt episode }
        }
      }
    }";

    for chunk in numeric.chunks(50) {
        let payload = serde_json::json!({
            "query": query,
            "variables": { "ids": chunk }
        });
        let Ok(resp) = http_post_json(ANILIST_GRAPHQL, &payload, &[], 10) else {
            continue;
        };
        let Some(media) = resp.pointer("/data/Page/media").and_then(|v| v.as_array()) else {
            continue;
        };
        for m in media {
            let Some(id) = m.get("id").and_then(|v| v.as_i64()) else {
                continue;
            };
            let id_str = id.to_string();
            let status = m
                .get("status")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .trim()
                .to_string();
            let format = m
                .get("format")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .trim();
            if format.eq_ignore_ascii_case("MOVIE") || is_finished_status(&status) {
                out.insert(id_str, None);
                continue;
            }
            let airing_at = m
                .pointer("/nextAiringEpisode/airingAt")
                .and_then(|v| v.as_u64())
                .unwrap_or(0);
            if airing_at <= now.saturating_sub(1800) {
                out.insert(id_str, None);
                continue;
            }
            let ep = m
                .pointer("/nextAiringEpisode/episode")
                .and_then(|v| v.as_u64())
                .and_then(|n| u32::try_from(n).ok())
                .filter(|&n| n > 0);
            let title = m
                .pointer("/title/english")
                .and_then(|v| v.as_str())
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .or_else(|| {
                    m.pointer("/title/romaji")
                        .and_then(|v| v.as_str())
                        .map(str::trim)
                        .filter(|s| !s.is_empty())
                })
                .map(str::to_string)
                .unwrap_or_else(|| format!("Anime #{id_str}"));
            let cover = m
                .pointer("/coverImage/extraLarge")
                .or_else(|| m.pointer("/coverImage/large"))
                .or_else(|| m.pointer("/coverImage/medium"))
                .and_then(|v| v.as_str())
                .and_then(crate::posters::safe_anilist_image_url);

            out.insert(
                id_str.clone(),
                Some(NextEpisodeInfo {
                    anilist_id: id_str,
                    media_kind: MediaKind::Anime,
                    title,
                    cover_url: cover,
                    episode_number: ep,
                    season_number: None,
                    airing_at_unix: airing_at,
                    air_date_ymd: None,
                    date_only: false,
                    media_status: status,
                    fetched_at_unix: now,
                }),
            );
        }
    }
    out
}

fn fetch_series_next_episode(item: &AnimeSearchResult, now: u64) -> Option<NextEpisodeInfo> {
    let clean_id = extract_anilist_id(&item.anilist_id).trim().to_string();
    let imdb = item
        .imdb_id
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .or_else(|| {
            let stripped = clean_id.trim_start_matches("mv_").trim_start_matches("tv_");
            stripped.starts_with("tt").then(|| stripped.to_string())
        });

    let mut tmdb_id = item
        .tmdb_id
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string);

    if tmdb_id.is_none() {
        if let Some(ref imdb_str) = imdb {
            let find_url = format!("{TMDB_PROXY_BASE}/find/{imdb_str}?external_source=imdb_id");
            if let Ok(text) = http_get_text(&find_url, &[], 8) {
                if let Ok(val) = serde_json::from_str::<Value>(&text) {
                    if let Some(id_val) = val
                        .pointer("/tv_results/0/id")
                        .and_then(|v| v.as_u64())
                        .filter(|&n| n > 0)
                    {
                        tmdb_id = Some(id_val.to_string());
                    }
                }
            }
        }
    }

    if let Some(ref tid) = tmdb_id {
        let tv_url = format!("{TMDB_PROXY_BASE}/tv/{tid}");
        if let Ok(text) = http_get_text(&tv_url, &[], 8) {
            if let Ok(tv_json) = serde_json::from_str::<Value>(&text) {
                let status = tv_json
                    .get("status")
                    .and_then(|v| v.as_str())
                    .unwrap_or("")
                    .trim()
                    .to_string();
                if is_finished_status(&status) {
                    return None;
                }
                if let Some(next_obj) = tv_json.get("next_episode_to_air").filter(|v| v.is_object()) {
                    if let Some(air_date) = next_obj.get("air_date").and_then(|v| v.as_str()) {
                        let ymd = air_date.trim();
                        if ymd.len() >= 10 {
                            let ymd = &ymd[..10];
                            if let Some(day) = parse_ymd_epoch_day(ymd) {
                                let airing_at = ((day + 1) * 86_400 - 1).max(0) as u64;
                                if airing_at >= now.saturating_sub(86_400) {
                                    let ep_num = next_obj
                                        .get("episode_number")
                                        .and_then(|v| v.as_u64())
                                        .and_then(|n| u32::try_from(n).ok())
                                        .filter(|&n| n > 0);
                                    let season_num = next_obj
                                        .get("season_number")
                                        .and_then(|v| v.as_u64())
                                        .and_then(|n| u32::try_from(n).ok())
                                        .filter(|&n| n > 0);
                                    let poster_path = tv_json
                                        .get("poster_path")
                                        .and_then(|v| v.as_str())
                                        .map(str::trim)
                                        .filter(|s| !s.is_empty());
                                    let cover = item.cover_url.clone().or_else(|| {
                                        poster_path.map(|p| format!("https://image.tmdb.org/t/p/w500{p}"))
                                    });
                                    let title = if item.title.trim().is_empty() {
                                        tv_json
                                            .get("name")
                                            .and_then(|v| v.as_str())
                                            .unwrap_or(&clean_id)
                                            .to_string()
                                    } else {
                                        item.title.clone()
                                    };
                                    return Some(NextEpisodeInfo {
                                        anilist_id: clean_id,
                                        media_kind: MediaKind::Series,
                                        title,
                                        cover_url: cover,
                                        episode_number: ep_num,
                                        season_number: season_num,
                                        airing_at_unix: airing_at,
                                        air_date_ymd: Some(ymd.to_string()),
                                        date_only: true,
                                        media_status: status,
                                        fetched_at_unix: now,
                                    });
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if let Some(ref imdb_str) = imdb {
        return fetch_series_next_from_cinemeta(&clean_id, item, imdb_str, now);
    }
    None
}

fn fetch_series_next_from_cinemeta(
    clean_id: &str,
    item: &AnimeSearchResult,
    imdb: &str,
    now: u64,
) -> Option<NextEpisodeInfo> {
    let url = format!("{CINEMETA_BASE}/meta/series/{imdb}.json");
    let text = http_get_text(&url, &[], 8).ok()?;
    let json: Value = serde_json::from_str(&text).ok()?;
    let meta = json.get("meta")?;
    let status = meta
        .get("status")
        .and_then(|v| v.as_str())
        .unwrap_or("")
        .trim()
        .to_string();
    if is_finished_status(&status) {
        return None;
    }
    let videos = meta.get("videos")?.as_array()?;
    let (ty, tm, td) = civil_from_days((now / 86_400) as i64);
    let today_str = format!("{ty:04}-{tm:02}-{td:02}");

    let mut best: Option<(String, u32, u32)> = None;
    for v in videos {
        let Some(rel) = v.get("released").and_then(|r| r.as_str()).map(str::trim) else {
            continue;
        };
        if rel.len() < 10 {
            continue;
        }
        let ymd = &rel[..10];
        if ymd < today_str.as_str() {
            continue;
        }
        let Some(season) = v
            .get("season")
            .and_then(|n| n.as_u64())
            .and_then(|n| u32::try_from(n).ok())
            .filter(|&n| n > 0)
        else {
            continue;
        };
        let Some(ep) = v
            .get("episode")
            .or_else(|| v.get("number"))
            .and_then(|n| n.as_u64())
            .and_then(|n| u32::try_from(n).ok())
            .filter(|&n| n > 0)
        else {
            continue;
        };
        if best.as_ref().is_none_or(|b| ymd < b.0.as_str()) {
            best = Some((ymd.to_string(), season, ep));
        }
    }

    let (ymd, season, ep) = best?;
    let day = parse_ymd_epoch_day(&ymd)?;
    let airing_at = ((day + 1) * 86_400 - 1).max(0) as u64;
    let title = if item.title.trim().is_empty() {
        meta.get("name")
            .and_then(|v| v.as_str())
            .unwrap_or(clean_id)
            .to_string()
    } else {
        item.title.clone()
    };
    let cover = item
        .cover_url
        .clone()
        .or_else(|| meta.get("poster").and_then(|v| v.as_str()).map(str::to_string));
    Some(NextEpisodeInfo {
        anilist_id: clean_id.to_string(),
        media_kind: MediaKind::Series,
        title,
        cover_url: cover,
        episode_number: Some(ep),
        season_number: Some(season),
        airing_at_unix: airing_at,
        air_date_ymd: Some(ymd),
        date_only: true,
        media_status: status,
        fetched_at_unix: now,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn arabic_countdown_formats_days_and_hours() {
        let now = 1_700_000_000u64;
        let info = NextEpisodeInfo {
            anilist_id: "21".into(),
            media_kind: MediaKind::Anime,
            title: "One Piece".into(),
            cover_url: None,
            episode_number: Some(8),
            season_number: None,
            airing_at_unix: now + (2 * 86_400) + (4 * 3600) + 30,
            air_date_ymd: None,
            date_only: false,
            media_status: "RELEASING".into(),
            fetched_at_unix: now,
        };
        let raw = format_banner_raw(&info, now, AppLanguage::Arabic).unwrap();
        assert!(raw.contains("الحلقة"));
        assert!(raw.contains("يومين"));
        assert!(raw.contains("ساعات"));
        let compact = format_compact_badge_raw(&info, now, AppLanguage::Arabic).unwrap();
        assert_eq!(compact, "بعد يومين");
    }

    #[test]
    fn finished_and_movie_hide_countdown() {
        let now = 1_700_000_000u64;
        let movie = NextEpisodeInfo {
            anilist_id: "mv_tt123".into(),
            media_kind: MediaKind::Movie,
            title: "Movie".into(),
            cover_url: None,
            episode_number: Some(1),
            season_number: None,
            airing_at_unix: now + 3600,
            air_date_ymd: None,
            date_only: false,
            media_status: "RELEASING".into(),
            fetched_at_unix: now,
        };
        assert!(format_banner_raw(&movie, now, AppLanguage::Arabic).is_none());

        let finished = NextEpisodeInfo {
            anilist_id: "1".into(),
            media_kind: MediaKind::Anime,
            title: "Done".into(),
            cover_url: None,
            episode_number: Some(12),
            season_number: None,
            airing_at_unix: now + 3600,
            air_date_ymd: None,
            date_only: false,
            media_status: "FINISHED".into(),
            fetched_at_unix: now,
        };
        assert!(format_banner_raw(&finished, now, AppLanguage::English).is_none());
    }

    #[test]
    fn cache_ttl_checks_expiry() {
        let now = 1_700_000_000u64;
        let fresh = CacheRecord {
            info: None,
            fetched_at_unix: now - 600,
        };
        assert!(is_record_fresh(&fresh, now));

        let stale = CacheRecord {
            info: None,
            fetched_at_unix: now - CACHE_TTL_SECS - 1,
        };
        assert!(!is_record_fresh(&stale, now));
    }
}
