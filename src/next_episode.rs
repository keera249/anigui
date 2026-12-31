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
const CACHE_TTL_SECS: u64 = 25 * 60;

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
    #[serde(default)]
    pub episode_name: Option<String>,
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

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DetailsCountdownDisplay {
    pub primary: String,
    pub subtext: Option<String>,
    pub just_aired: bool,
    pub tick_seconds: bool,
    pub is_series: bool,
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

fn parse_ymd_parts(ymd: &str) -> Option<(i64, u32, u32)> {
    let mut parts = ymd.trim().split('-');
    let y: i64 = parts.next()?.parse().ok()?;
    let m: u32 = parts.next()?.parse().ok()?;
    let d: u32 = parts.next()?.parse().ok()?;
    if !(1970..=2100).contains(&y) || !(1..=12).contains(&m) || !(1..=31).contains(&d) {
        return None;
    }
    Some((y, m, d))
}

fn parse_ymd_epoch_day(ymd: &str) -> Option<i64> {
    let (y, m, d) = parse_ymd_parts(ymd)?;
    Some(days_from_civil(y, m as i64, d as i64))
}

/// Returns `(year, month 1..=12, day 1..=31, wday 0=Sun..=6=Sat, hour 0..=23, min 0..=59)` in local timezone.
fn local_datetime_parts(unix_secs: u64) -> (i64, u32, u32, u32, u32, u32) {
    let t = unix_secs as i64;
    #[cfg(unix)]
    {
        #[repr(C)]
        struct CTm {
            tm_sec: i32,
            tm_min: i32,
            tm_hour: i32,
            tm_mday: i32,
            tm_mon: i32,
            tm_year: i32,
            tm_wday: i32,
            tm_yday: i32,
            tm_isdst: i32,
            tm_gmtoff: isize,
            tm_zone: *const i8,
        }
        unsafe extern "C" {
            fn localtime_r(timep: *const i64, result: *mut CTm) -> *mut CTm;
        }
        let mut out = CTm {
            tm_sec: 0,
            tm_min: 0,
            tm_hour: 0,
            tm_mday: 0,
            tm_mon: 0,
            tm_year: 0,
            tm_wday: 0,
            tm_yday: 0,
            tm_isdst: 0,
            tm_gmtoff: 0,
            tm_zone: std::ptr::null(),
        };
        let ptr = unsafe { localtime_r(&t, &mut out) };
        if !ptr.is_null() {
            return (
                out.tm_year as i64 + 1900,
                (out.tm_mon.clamp(0, 11) + 1) as u32,
                out.tm_mday.clamp(1, 31) as u32,
                out.tm_wday.clamp(0, 6) as u32,
                out.tm_hour.clamp(0, 23) as u32,
                out.tm_min.clamp(0, 59) as u32,
            );
        }
    }
    #[cfg(windows)]
    {
        #[repr(C)]
        struct CTm {
            tm_sec: i32,
            tm_min: i32,
            tm_hour: i32,
            tm_mday: i32,
            tm_mon: i32,
            tm_year: i32,
            tm_wday: i32,
            tm_yday: i32,
            tm_isdst: i32,
        }
        unsafe extern "C" {
            fn _localtime64(timer: *const i64) -> *mut CTm;
        }
        static LOCK: OnceLock<Mutex<()>> = OnceLock::new();
        let _guard = LOCK.get_or_init(|| Mutex::new(())).lock().ok();
        let ptr = unsafe { _localtime64(&t) };
        if !ptr.is_null() {
            let out = unsafe { &*ptr };
            return (
                out.tm_year as i64 + 1900,
                (out.tm_mon.clamp(0, 11) + 1) as u32,
                out.tm_mday.clamp(1, 31) as u32,
                out.tm_wday.clamp(0, 6) as u32,
                out.tm_hour.clamp(0, 23) as u32,
                out.tm_min.clamp(0, 59) as u32,
            );
        }
    }
    let day = (t.div_euclid(86_400)) as i64;
    let sod = t.rem_euclid(86_400) as u32;
    let (y, m, d) = civil_from_days(day);
    let wday = (day + 4).rem_euclid(7) as u32;
    (y, m, d, wday, sod / 3600, (sod % 3600) / 60)
}

fn today_local_epoch_day(now_unix: u64) -> i64 {
    let (y, m, d, _, _, _) = local_datetime_parts(now_unix);
    days_from_civil(y, m as i64, d as i64)
}

fn format_local_date(day: u32, month: u32, wday: u32, lang: AppLanguage) -> String {
    const AR_WEEKDAYS: [&str; 7] = [
        "الأحد",
        "الاثنين",
        "الثلاثاء",
        "الأربعاء",
        "الخميس",
        "الجمعة",
        "السبت",
    ];
    const AR_MONTHS: [&str; 12] = [
        "يناير",
        "فبراير",
        "مارس",
        "أبريل",
        "مايو",
        "يونيو",
        "يوليو",
        "أغسطس",
        "سبتمبر",
        "أكتوبر",
        "نوفمبر",
        "ديسمبر",
    ];
    const EN_WEEKDAYS: [&str; 7] = ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"];
    const EN_MONTHS: [&str; 12] = [
        "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec",
    ];
    let wi = (wday as usize).min(6);
    let mi = (month.saturating_sub(1) as usize).min(11);
    if lang == AppLanguage::Arabic {
        format!("{} {} {}", AR_WEEKDAYS[wi], ltr_iso(&day.to_string()), AR_MONTHS[mi])
    } else {
        format!("{}, {} {}", EN_WEEKDAYS[wi], EN_MONTHS[mi], day)
    }
}

fn format_local_datetime(unix_secs: u64, lang: AppLanguage) -> String {
    let (_, m, d, wday, hour24, min) = local_datetime_parts(unix_secs);
    let date_part = format_local_date(d, m, wday, lang);
    let (h12, is_pm) = match hour24 {
        0 => (12, false),
        1..=11 => (hour24, false),
        12 => (12, true),
        _ => (hour24 - 12, true),
    };
    if lang == AppLanguage::Arabic {
        let meridiem = if is_pm { "م" } else { "ص" };
        format!("{date_part} • {} {meridiem}", ltr_iso(&format!("{h12}:{min:02}")))
    } else {
        let meridiem = if is_pm { "PM" } else { "AM" };
        format!("{date_part} • {h12}:{min:02} {meridiem}")
    }
}

pub fn format_details_countdown_raw(
    info: &NextEpisodeInfo,
    now_unix: u64,
    lang: AppLanguage,
) -> Option<DetailsCountdownDisplay> {
    if info.media_kind == MediaKind::Movie || is_finished_status(&info.media_status) {
        return None;
    }

    if info.date_only {
        let (y, m, d) = parse_ymd_parts(info.air_date_ymd.as_deref()?)?;
        let target_day = days_from_civil(y, m as i64, d as i64);
        let diff_days = target_day - today_local_epoch_day(now_unix);
        if diff_days < 0 {
            return None;
        }
        let prefix = match (info.season_number, info.episode_number) {
            (Some(s), Some(e)) => {
                if lang == AppLanguage::Arabic {
                    format!(
                        "الموسم {} الحلقة {}",
                        ltr_iso(&s.to_string()),
                        ltr_iso(&e.to_string())
                    )
                } else {
                    format!("S{s} Ep {e}")
                }
            }
            (_, Some(e)) => {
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
        };
        let wday = (target_day + 4).rem_euclid(7) as u32;
        let date_str = format_local_date(d, m, wday, lang);
        let primary = if lang == AppLanguage::Arabic {
            match diff_days {
                0 => format!("{prefix} • تُعرض اليوم ({date_str})"),
                1 => format!("{prefix} • غداً ({date_str})"),
                n => format!("{prefix} • باقي {} ({date_str})", ar_days(n as u64)),
            }
        } else {
            match diff_days {
                0 => format!("{prefix} • Airs Today ({date_str})"),
                1 => format!("{prefix} • Tomorrow ({date_str})"),
                n => format!("{prefix} • Airs in {n} days ({date_str})"),
            }
        };
        return Some(DetailsCountdownDisplay {
            primary,
            subtext: info.episode_name.clone().filter(|s| !s.trim().is_empty()),
            just_aired: false,
            tick_seconds: false,
            is_series: true,
        });
    }

    if info.airing_at_unix == 0 {
        return None;
    }
    let prefix = match info.episode_number {
        Some(e) if lang == AppLanguage::Arabic => format!("الحلقة {}", ltr_iso(&e.to_string())),
        Some(e) => format!("Ep {e}"),
        None if lang == AppLanguage::Arabic => "الحلقة القادمة".to_string(),
        None => "Next Ep".to_string(),
    };
    let subtext = Some(format_local_datetime(info.airing_at_unix, lang));
    let diff = info.airing_at_unix as i64 - now_unix as i64;
    if diff <= 0 {
        return if diff > -6 * 3600 {
            let primary = if lang == AppLanguage::Arabic {
                format!("{prefix} • صدرت للتو")
            } else {
                format!("{prefix} • Just Aired")
            };
            Some(DetailsCountdownDisplay {
                primary,
                subtext,
                just_aired: true,
                tick_seconds: false,
                is_series: false,
            })
        } else {
            None
        };
    }

    let rem = diff as u64;
    let days = rem / 86_400;
    let hours = (rem % 86_400) / 3600;
    let mins = (rem % 3600) / 60;
    let secs = rem % 60;
    let tick_seconds = rem <= 3600;
    let primary = if lang == AppLanguage::Arabic {
        if days > 0 {
            format!(
                "{prefix} بتنزل بعد: {} يوم • {} س • {} د",
                ltr_iso(&days.to_string()),
                ltr_iso(&hours.to_string()),
                ltr_iso(&mins.to_string())
            )
        } else if hours > 0 {
            format!(
                "{prefix} بتنزل بعد: {} س • {} د",
                ltr_iso(&hours.to_string()),
                ltr_iso(&mins.to_string())
            )
        } else if mins > 0 {
            format!(
                "{prefix} بتنزل بعد: {} د • {} ث",
                ltr_iso(&mins.to_string()),
                ltr_iso(&secs.to_string())
            )
        } else {
            format!("{prefix} بتنزل بعد: {} ث", ltr_iso(&secs.to_string()))
        }
    } else if days > 0 {
        format!("{prefix} airs in: {days}d {hours}h {mins}m")
    } else if hours > 0 {
        format!("{prefix} airs in: {hours}h {mins}m")
    } else if mins > 0 {
        format!("{prefix} airs in: {mins}m {secs}s")
    } else {
        format!("{prefix} airs in: {secs}s")
    };

    Some(DetailsCountdownDisplay {
        primary,
        subtext,
        just_aired: false,
        tick_seconds,
        is_series: false,
    })
}

pub fn format_details_countdown(
    info: &NextEpisodeInfo,
    now_unix: u64,
    lang: AppLanguage,
) -> Option<DetailsCountdownDisplay> {
    let raw = format_details_countdown_raw(info, now_unix, lang)?;
    Some(DetailsCountdownDisplay {
        primary: ui_text(lang, &raw.primary),
        subtext: raw.subtext.map(|s| ui_text(lang, &s)),
        just_aired: raw.just_aired,
        tick_seconds: raw.tick_seconds,
        is_series: raw.is_series,
    })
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
    ensure_disk_loaded();
    let now = now_unix_secs();
    let clean = extract_anilist_id(&item.anilist_id).trim().to_string();
    let map = fetch_for_items(std::slice::from_ref(item), force_refresh);
    if let Some(found) = map.get(&clean) {
        return Some(found.clone());
    }
    if item.is_series() || clean.starts_with("tv_") || clean.parse::<i64>().is_ok() {
        return None;
    }
    if !force_refresh {
        if let Ok(guard) = mem_cache().lock() {
            if let Some(rec) = guard.get(&clean) {
                if is_record_fresh(rec, now) {
                    return rec.info.clone();
                }
            }
        }
    }
    let fallback = fetch_anilist_fallback_single(item, &clean, now);
    if let Ok(mut guard) = mem_cache().lock() {
        guard.insert(
            clean,
            CacheRecord {
                info: fallback.clone(),
                fetched_at_unix: now,
            },
        );
    }
    persist_disk_cache();
    fallback
}

fn clean_episode_name(raw: Option<&str>, ep_num: Option<u32>) -> Option<String> {
    let trimmed = raw?.trim();
    if trimmed.is_empty() {
        return None;
    }
    if let Some(n) = ep_num {
        if trimmed.eq_ignore_ascii_case(&format!("Episode {n}"))
            || trimmed.eq_ignore_ascii_case(&format!("TBA"))
        {
            return None;
        }
    }
    Some(trimmed.to_string())
}

fn parse_anilist_media_node(
    m: &Value,
    cache_key: Option<&str>,
    now: u64,
) -> Option<(String, Option<NextEpisodeInfo>)> {
    let id = m.get("id").and_then(|v| v.as_i64())?;
    let id_str = cache_key.map(str::to_string).unwrap_or_else(|| id.to_string());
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
        return Some((id_str, None));
    }
    let airing_at = m
        .pointer("/nextAiringEpisode/airingAt")
        .and_then(|v| v.as_u64())
        .unwrap_or(0);
    if airing_at <= now.saturating_sub(1800) {
        return Some((id_str, None));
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
        .unwrap_or_else(|| format!("Anime #{id}"));
    let cover = m
        .pointer("/coverImage/extraLarge")
        .or_else(|| m.pointer("/coverImage/large"))
        .or_else(|| m.pointer("/coverImage/medium"))
        .and_then(|v| v.as_str())
        .and_then(crate::posters::safe_anilist_image_url);

    Some((
        id_str.clone(),
        Some(NextEpisodeInfo {
            anilist_id: id_str,
            media_kind: MediaKind::Anime,
            title,
            cover_url: cover,
            episode_number: ep,
            season_number: None,
            episode_name: None,
            airing_at_unix: airing_at,
            air_date_ymd: None,
            date_only: false,
            media_status: status,
            fetched_at_unix: now,
        }),
    ))
}

fn fetch_anilist_fallback_single(
    item: &AnimeSearchResult,
    cache_key: &str,
    now: u64,
) -> Option<NextEpisodeInfo> {
    let mal_str = item
        .mal_id
        .trim()
        .is_empty()
        .then(|| crate::miruro::extract_mal_id(&item.anime_id))
        .unwrap_or_else(|| item.mal_id.trim());
    if let Ok(mal_id) = mal_str.parse::<i64>() {
        if mal_id > 0 {
            let query = "query ($mal: Int) {
              Media(idMal: $mal, type: ANIME) {
                id
                status
                format
                title { english romaji }
                coverImage { extraLarge large medium }
                nextAiringEpisode { airingAt episode }
              }
            }";
            let payload = serde_json::json!({ "query": query, "variables": { "mal": mal_id } });
            if let Ok(resp) = http_post_json(ANILIST_GRAPHQL, &payload, &[], 10) {
                if let Some(m) = resp.pointer("/data/Media") {
                    if let Some((_, info)) = parse_anilist_media_node(m, Some(cache_key), now) {
                        return info;
                    }
                }
            }
        }
    }

    let search_title = item.title.trim();
    if search_title.is_empty() {
        return None;
    }
    let query = "query ($search: String) {
      Page(page: 1, perPage: 5) {
        media(search: $search, type: ANIME) {
          id
          status
          format
          seasonYear
          title { english romaji }
          coverImage { extraLarge large medium }
          nextAiringEpisode { airingAt episode }
        }
      }
    }";
    let payload = serde_json::json!({ "query": query, "variables": { "search": search_title } });
    let resp = http_post_json(ANILIST_GRAPHQL, &payload, &[], 10).ok()?;
    let media = resp.pointer("/data/Page/media")?.as_array()?;
    let chosen = if let Some(year) = item.season_year {
        media
            .iter()
            .find(|m| m.get("seasonYear").and_then(|v| v.as_u64()) == Some(year as u64))
            .or_else(|| media.first())?
    } else {
        media.first()?
    };
    parse_anilist_media_node(chosen, Some(cache_key), now)?.1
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
            if let Some((id_str, parsed)) = parse_anilist_media_node(m, None, now) {
                out.insert(id_str, parsed);
            }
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
                                    let ep_name = clean_episode_name(
                                        next_obj.get("name").and_then(|v| v.as_str()),
                                        ep_num,
                                    );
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
                                        episode_name: ep_name,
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
        episode_name: None,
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
            episode_name: None,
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
            episode_name: None,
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
            episode_name: None,
            airing_at_unix: now + 3600,
            air_date_ymd: None,
            date_only: false,
            media_status: "FINISHED".into(),
            fetched_at_unix: now,
        };
        assert!(format_banner_raw(&finished, now, AppLanguage::English).is_none());
        assert!(format_details_countdown_raw(&movie, now, AppLanguage::English).is_none());
        assert!(format_details_countdown_raw(&finished, now, AppLanguage::Arabic).is_none());
    }

    #[test]
    fn details_countdown_formats_anime_and_series() {
        let now = 1_767_225_600u64; // 2026-01-01 00:00:00 UTC
        let anime = NextEpisodeInfo {
            anilist_id: "100".into(),
            media_kind: MediaKind::Anime,
            title: "Test Anime".into(),
            cover_url: None,
            episode_number: Some(14),
            season_number: None,
            episode_name: None,
            airing_at_unix: now + (2 * 86_400) + (5 * 3600) + (18 * 60),
            air_date_ymd: None,
            date_only: false,
            media_status: "RELEASING".into(),
            fetched_at_unix: now,
        };
        let en = format_details_countdown_raw(&anime, now, AppLanguage::English).unwrap();
        assert_eq!(en.primary, "Ep 14 airs in: 2d 5h 18m");
        assert!(!en.tick_seconds);
        assert!(en.subtext.is_some());

        let ar = format_details_countdown_raw(&anime, now, AppLanguage::Arabic).unwrap();
        assert!(ar.primary.contains("بتنزل بعد:"));
        assert!(ar.primary.contains("يوم"));

        let final_hour = NextEpisodeInfo {
            airing_at_unix: now + 185,
            ..anime.clone()
        };
        let fh = format_details_countdown_raw(&final_hour, now, AppLanguage::English).unwrap();
        assert_eq!(fh.primary, "Ep 14 airs in: 3m 5s");
        assert!(fh.tick_seconds);

        let aired = NextEpisodeInfo {
            airing_at_unix: now - 10,
            ..anime
        };
        let ja_en = format_details_countdown_raw(&aired, now, AppLanguage::English).unwrap();
        assert!(ja_en.just_aired);
        assert!(ja_en.primary.contains("Just Aired"));
        let ja_ar = format_details_countdown_raw(&aired, now, AppLanguage::Arabic).unwrap();
        assert!(ja_ar.primary.contains("صدرت للتو"));

        let (ty, tm, td, _, _, _) = local_datetime_parts(now);
        let today_day = days_from_civil(ty, tm as i64, td as i64);
        let (p3y, p3m, p3d) = civil_from_days(today_day + 3);
        let series = NextEpisodeInfo {
            anilist_id: "tv_tt999".into(),
            media_kind: MediaKind::Series,
            title: "Test Series".into(),
            cover_url: None,
            episode_number: Some(6),
            season_number: Some(2),
            episode_name: Some("Storm".into()),
            airing_at_unix: now + 3 * 86_400,
            air_date_ymd: Some(format!("{p3y:04}-{p3m:02}-{p3d:02}")),
            date_only: true,
            media_status: "Returning Series".into(),
            fetched_at_unix: now,
        };
        let s_en = format_details_countdown_raw(&series, now, AppLanguage::English).unwrap();
        assert!(s_en.primary.starts_with("S2 Ep 6 • Airs in 3 days"));
        assert_eq!(s_en.subtext.as_deref(), Some("Storm"));
        assert!(s_en.is_series);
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
