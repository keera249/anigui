use crate::http::{http_get_bytes, http_post_form, http_post_json};
use crate::models::{
    AnimeSearchResult, AppSettings, MediaKind, RawSubtitleRef, ResolvedSubtitle, StreamCandidate,
    WatchMode,
};
use anyhow::{Context, Result, bail};
use percent_encoding::{NON_ALPHANUMERIC, utf8_percent_encode};
use regex::Regex;
use ring::digest::{SHA256, digest};
use std::collections::HashMap;
use std::io::{Cursor, Read};
use std::path::{Path, PathBuf};
use std::sync::OnceLock;
use std::thread;
use std::time::Duration;

const RLM: char = '\u{200F}';
const MAX_BATCH_CHARS: usize = 1600;
const MAX_BATCH_ITEMS: usize = 25;
const MAX_WORKERS: usize = 4;
const USER_AGENT_AR: &str = "ani-cli-ar v1.0";

const BUILTIN_SUBDL_API_KEY: &str = "subdl_T5gcPjortmlJdbbLm8qgey5eU4Ahs4PYIvJAmem7uf8";
const BUILTIN_SUBSOURCE_API_KEY: &str =
    "sk_6ea68dedb55e5da74e421a2c200cf26660585cc2750d87f2843fd7eaa46d0e8d";
const BUILTIN_OPENSUBTITLES_API_KEY: &str = "";
const BUILTIN_OPENSUBTITLES_USERNAME: &str = "";
const BUILTIN_OPENSUBTITLES_PASSWORD: &str = "";

pub fn sha256_hex(data: &[u8]) -> String {
    let d = digest(&SHA256, data);
    let mut s = String::with_capacity(64);
    for b in d.as_ref() {
        use std::fmt::Write;
        let _ = write!(&mut s, "{b:02x}");
    }
    s
}

pub fn subtitles_cache_dir() -> PathBuf {
    let base = std::env::var_os("XDG_CACHE_HOME")
        .map(PathBuf::from)
        .or_else(dirs::cache_dir)
        .unwrap_or_else(std::env::temp_dir);
    base.join("ani-cli").join("subs-ar")
}

#[derive(Debug, Clone, Default)]
pub struct SubtitleProviderKeys {
    pub subdl_api_key: String,
    pub subsource_api_key: String,
    pub opensubtitles_api_key: String,
    pub opensubtitles_username: String,
    pub opensubtitles_password: String,
}

impl SubtitleProviderKeys {
    pub fn builtin() -> Self {
        Self {
            subdl_api_key: BUILTIN_SUBDL_API_KEY.to_string(),
            subsource_api_key: BUILTIN_SUBSOURCE_API_KEY.to_string(),
            opensubtitles_api_key: BUILTIN_OPENSUBTITLES_API_KEY.to_string(),
            opensubtitles_username: BUILTIN_OPENSUBTITLES_USERNAME.to_string(),
            opensubtitles_password: BUILTIN_OPENSUBTITLES_PASSWORD.to_string(),
        }
    }

    pub fn load_merged(_settings: &AppSettings) -> Self {
        Self::builtin()
    }

    pub fn has_any(&self) -> bool {
        !self.subdl_api_key.is_empty()
            || !self.subsource_api_key.is_empty()
            || !self.opensubtitles_api_key.is_empty()
    }
}

pub fn resolve_cached_or_native_subtitle_fast(
    anime_title: &str,
    ep_no: &str,
    mode: WatchMode,
    chosen_idx: usize,
    candidates: &[StreamCandidate],
    settings: &AppSettings,
) -> (ResolvedSubtitle, bool) {
    resolve_cached_or_native_subtitle_fast_inner(
        anime_title,
        ep_no,
        MediaKind::Anime,
        mode,
        chosen_idx,
        candidates,
        settings,
    )
}

pub fn resolve_media_cached_or_native_subtitle_fast(
    anime: &AnimeSearchResult,
    ep_no: &str,
    mode: WatchMode,
    chosen_idx: usize,
    candidates: &[StreamCandidate],
    settings: &AppSettings,
) -> (ResolvedSubtitle, bool) {
    resolve_cached_or_native_subtitle_fast_inner(
        &anime.title,
        ep_no,
        anime.inferred_media_kind(),
        mode,
        chosen_idx,
        candidates,
        settings,
    )
}

fn resolve_cached_or_native_subtitle_fast_inner(
    anime_title: &str,
    ep_no: &str,
    media_kind: MediaKind,
    mode: WatchMode,
    chosen_idx: usize,
    candidates: &[StreamCandidate],
    settings: &AppSettings,
) -> (ResolvedSubtitle, bool) {
    let Some(candidate) = candidates.get(chosen_idx) else {
        return (ResolvedSubtitle::None, false);
    };
    if mode == WatchMode::Dub {
        if let RawSubtitleRef::NativeArabic(ref url) = candidate.subtitle {
            let cache_dir = subtitles_cache_dir();
            if let Some(path) = cached_native_sub_path(url, &cache_dir) {
                return (
                    ResolvedSubtitle::LocalExternalArabic {
                        path,
                        provider: "Stream AR".to_string(),
                        sync_note: None,
                    },
                    false,
                );
            }
            return (ResolvedSubtitle::None, true);
        }
        return (ResolvedSubtitle::None, false);
    }

    let cache_dir = subtitles_cache_dir();
    if let RawSubtitleRef::NativeArabic(ref url) = candidate.subtitle {
        if let Some(path) = cached_native_sub_path(url, &cache_dir) {
            if !settings.auto_sub_sync {
                return (
                    ResolvedSubtitle::LocalExternalArabic {
                        path,
                        provider: "Stream AR".to_string(),
                        sync_note: Some(format!("Manual ({:+.2}s)", settings.default_sub_delay_secs)),
                    },
                    false,
                );
            }
            if let Some((sync_path, note)) =
                cached_synced_external(&path, candidate, candidates, &cache_dir)
            {
                return (
                    ResolvedSubtitle::LocalExternalArabic {
                        path: sync_path,
                        provider: "Stream AR".to_string(),
                        sync_note: note,
                    },
                    false,
                );
            }
            let needs_sync = find_reference_subtitle_source(candidate, candidates).is_some();
            return (
                ResolvedSubtitle::LocalExternalArabic {
                    path,
                    provider: "Stream AR".to_string(),
                    sync_note: None,
                },
                needs_sync,
            );
        }
        return (ResolvedSubtitle::None, true);
    }
    let keys = SubtitleProviderKeys::load_merged(settings);

    if let Some((ext_path, provider)) =
        cached_external_sub_path(anime_title, ep_no, media_kind, &cache_dir)
    {
        if !settings.auto_sub_sync {
            return (
                ResolvedSubtitle::LocalExternalArabic {
                    path: ext_path,
                    provider,
                    sync_note: Some(format!("Manual ({:+.2}s)", settings.default_sub_delay_secs)),
                },
                false,
            );
        }
        if let Some((sync_path, note)) =
            cached_synced_external(&ext_path, candidate, candidates, &cache_dir)
        {
            return (
                ResolvedSubtitle::LocalExternalArabic {
                    path: sync_path,
                    provider,
                    sync_note: note,
                },
                false,
            );
        }
        let needs_sync = find_reference_subtitle_source(candidate, candidates).is_some();
        return (
            ResolvedSubtitle::LocalExternalArabic {
                path: ext_path,
                provider,
                sync_note: None,
            },
            needs_sync,
        );
    }

    let has_ext_providers = keys.has_any();
    if let RawSubtitleRef::AutoTranslateEnglish(ref en_url) = candidate.subtitle {
        if let Some(trans_path) = cached_translated_sub_path(en_url, &cache_dir) {
            return (
                ResolvedSubtitle::LocalTranslatedArabic {
                    path: trans_path,
                    cached: true,
                },
                has_ext_providers,
            );
        }
        return (ResolvedSubtitle::None, true);
    }

    (ResolvedSubtitle::None, has_ext_providers)
}

fn external_sub_stem(anime_title: &str, ep_no: &str, media_kind: MediaKind) -> String {
    let (clean_title, title_season) = parse_title_season(anime_title);
    let season_str = match media_kind {
        MediaKind::Movie => "Movie".to_string(),
        MediaKind::Series => {
            let s = crate::cinema::parse_season_episode_token(ep_no)
                .map(|(s, _)| s)
                .or(title_season);
            s.map(|n| n.to_string()).unwrap_or_else(|| "None".to_string())
        }
        MediaKind::Anime => title_season
            .map(|s| s.to_string())
            .unwrap_or_else(|| "None".to_string()),
    };
    format!(
        "ext_{}",
        &sha256_hex(format!("{clean_title}|{season_str}|{ep_no}").as_bytes())[..24]
    )
}

fn cached_external_sub_path(
    anime_title: &str,
    ep_no: &str,
    media_kind: MediaKind,
    cache_dir: &Path,
) -> Option<(PathBuf, String)> {
    let stem = external_sub_stem(anime_title, ep_no, media_kind);
    for ext in ["ass", "srt", "vtt"] {
        let cached = cache_dir.join(format!("{stem}.{ext}"));
        if cached.is_file() && cached.metadata().map(|m| m.len() > 0).unwrap_or(false) {
            return Some((cached, "Cache".to_string()));
        }
    }
    None
}

fn native_sub_stem(sub_url: &str) -> String {
    format!("native_{}", &sha256_hex(sub_url.as_bytes())[..24])
}

fn cached_native_sub_path(sub_url: &str, cache_dir: &Path) -> Option<PathBuf> {
    let stem = native_sub_stem(sub_url);
    for ext in ["ass", "srt", "vtt"] {
        let cached = cache_dir.join(format!("{stem}.{ext}"));
        if cached.is_file() && cached.metadata().map(|m| m.len() > 20).unwrap_or(false) {
            return Some(cached);
        }
    }
    None
}

fn detect_sub_ext(text: &str, url: &str) -> &'static str {
    if text.contains("[Events]") && text.contains("Dialogue:") {
        "ass"
    } else if text.trim_start().starts_with("WEBVTT") || url.to_ascii_lowercase().contains(".vtt") {
        "vtt"
    } else if url.to_ascii_lowercase().contains(".ass") {
        "ass"
    } else {
        "srt"
    }
}

fn fetch_and_cache_native_sub(
    sub_url: &str,
    referer: &str,
    origin: &str,
    cache_dir: &Path,
) -> Option<PathBuf> {
    if let Some(cached) = cached_native_sub_path(sub_url, cache_dir) {
        return Some(cached);
    }
    let text = fetch_subtitle_text_with_hls(sub_url, referer, origin, 12).ok()?;
    let is_valid = (text.contains("[Events]") && text.contains("Dialogue:")) || text.contains("-->");
    if !is_valid || text.trim().len() < 20 {
        return None;
    }
    let ext = detect_sub_ext(&text, sub_url);
    let stem = native_sub_stem(sub_url);
    save_subtitle_atomic(cache_dir, &stem, ext, &text).ok()
}

fn cached_translated_sub_path(sub_url: &str, cache_dir: &Path) -> Option<PathBuf> {
    let hash = sha256_hex(sub_url.as_bytes());
    for ext in ["ass", "srt", "vtt"] {
        let out_path = cache_dir.join(format!("{hash}.{ext}"));
        if out_path.is_file() && out_path.metadata().map(|m| m.len() > 0).unwrap_or(false) {
            return Some(out_path);
        }
    }
    None
}

fn cached_synced_external(
    ext_path: &Path,
    chosen: &StreamCandidate,
    candidates: &[StreamCandidate],
    cache_dir: &Path,
) -> Option<(PathBuf, Option<String>)> {
    let (ref_url, _, _) = find_reference_subtitle_source(chosen, candidates)?;
    let ext = ext_path
        .extension()
        .and_then(|e| e.to_str())
        .unwrap_or("srt");
    let raw_stem = ext_path
        .file_stem()
        .and_then(|s| s.to_str())
        .unwrap_or("ext_sub");
    let ref_hash = &sha256_hex(ref_url.as_bytes())[..12];
    let sync_stem = format!("{raw_stem}_sync2_{ref_hash}");
    let sync_path = cache_dir.join(format!("{sync_stem}.{ext}"));
    let meta_path = cache_dir.join(format!("{sync_stem}.syncmeta"));
    if sync_path.is_file() && sync_path.metadata().map(|m| m.len() > 0).unwrap_or(false) {
        let note = std::fs::read_to_string(&meta_path)
            .ok()
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty())
            .or_else(|| Some("Auto-synced".to_string()));
        return Some((sync_path, note));
    }
    None
}

/// Resolves subtitles for an episode following the exact priority chain of edited `ani-cli`,
/// and automatically time-syncs external Arabic subtitles against the stream's own reference
/// subtitle track when timing differs.
pub fn resolve_episode_subtitle_with_candidates(
    anime_title: &str,
    ep_no: &str,
    mode: WatchMode,
    chosen_idx: usize,
    candidates: &[StreamCandidate],
    settings: &AppSettings,
) -> ResolvedSubtitle {
    resolve_subtitle_inner(
        anime_title,
        ep_no,
        MediaKind::Anime,
        None,
        mode,
        chosen_idx,
        candidates,
        settings,
    )
}

pub fn resolve_media_subtitle_with_candidates(
    anime: &AnimeSearchResult,
    ep_no: &str,
    mode: WatchMode,
    chosen_idx: usize,
    candidates: &[StreamCandidate],
    settings: &AppSettings,
) -> ResolvedSubtitle {
    let imdb = crate::cinema::extract_imdb_id_from_result(anime);
    resolve_subtitle_inner(
        &anime.title,
        ep_no,
        anime.inferred_media_kind(),
        imdb.as_deref(),
        mode,
        chosen_idx,
        candidates,
        settings,
    )
}

fn resolve_subtitle_inner(
    anime_title: &str,
    ep_no: &str,
    media_kind: MediaKind,
    imdb_id: Option<&str>,
    mode: WatchMode,
    chosen_idx: usize,
    candidates: &[StreamCandidate],
    settings: &AppSettings,
) -> ResolvedSubtitle {
    let Some(candidate) = candidates.get(chosen_idx) else {
        return ResolvedSubtitle::None;
    };
    let cache_dir = subtitles_cache_dir();
    if mode == WatchMode::Dub {
        if let RawSubtitleRef::NativeArabic(ref url) = candidate.subtitle {
            if let Some(path) = fetch_and_cache_native_sub(
                url,
                &candidate.referer,
                &candidate.origin,
                &cache_dir,
            ) {
                return ResolvedSubtitle::LocalExternalArabic {
                    path,
                    provider: "Stream AR".to_string(),
                    sync_note: None,
                };
            }
        }
        return ResolvedSubtitle::None;
    }

    if let RawSubtitleRef::NativeArabic(ref url) = candidate.subtitle {
        if let Some(path) = fetch_and_cache_native_sub(
            url,
            &candidate.referer,
            &candidate.origin,
            &cache_dir,
        ) {
            let (final_path, sync_note) = if settings.auto_sub_sync {
                maybe_auto_sync_external(&path, candidate, candidates, &cache_dir)
            } else {
                (
                    path,
                    Some(format!("Manual ({:+.2}s)", settings.default_sub_delay_secs)),
                )
            };
            return ResolvedSubtitle::LocalExternalArabic {
                path: final_path,
                provider: "Stream AR".to_string(),
                sync_note,
            };
        }
    }

    let keys = SubtitleProviderKeys::load_merged(settings);
    if let Ok(Some((path, provider))) =
        fetch_external_sub_ar_for_media(anime_title, ep_no, media_kind, imdb_id, &cache_dir, &keys)
    {
        let (final_path, sync_note) = if settings.auto_sub_sync {
            maybe_auto_sync_external(&path, candidate, candidates, &cache_dir)
        } else {
            (
                path,
                Some(format!("Manual ({:+.2}s)", settings.default_sub_delay_secs)),
            )
        };
        return ResolvedSubtitle::LocalExternalArabic {
            path: final_path,
            provider,
            sync_note,
        };
    }

    if let RawSubtitleRef::AutoTranslateEnglish(ref en_url) = candidate.subtitle {
        if let Ok((path, cached)) = translate_sub_url_to_ar(
            en_url,
            &candidate.referer,
            &candidate.origin,
            &cache_dir,
        ) {
            return ResolvedSubtitle::LocalTranslatedArabic { path, cached };
        }
    }

    ResolvedSubtitle::None
}

fn find_reference_subtitle_source<'a>(
    chosen: &'a StreamCandidate,
    candidates: &'a [StreamCandidate],
) -> Option<(&'a str, &'a str, &'a str)> {
    let self_native = match &chosen.subtitle {
        RawSubtitleRef::NativeArabic(u) => Some(u.as_str()),
        _ => None,
    };
    if let RawSubtitleRef::AutoTranslateEnglish(ref u) = chosen.subtitle {
        return Some((u.as_str(), chosen.referer.as_str(), chosen.origin.as_str()));
    }
    for c in candidates {
        if let RawSubtitleRef::AutoTranslateEnglish(ref u) = c.subtitle {
            return Some((u.as_str(), c.referer.as_str(), c.origin.as_str()));
        }
    }
    for c in candidates {
        if let RawSubtitleRef::NativeArabic(ref u) = c.subtitle {
            if self_native != Some(u.as_str()) {
                return Some((u.as_str(), c.referer.as_str(), c.origin.as_str()));
            }
        }
    }
    None
}

fn maybe_auto_sync_external(
    ext_path: &Path,
    chosen: &StreamCandidate,
    candidates: &[StreamCandidate],
    cache_dir: &Path,
) -> (PathBuf, Option<String>) {
    let Some((ref_url, referer, origin)) = find_reference_subtitle_source(chosen, candidates) else {
        return (ext_path.to_path_buf(), None);
    };

    let ext = ext_path
        .extension()
        .and_then(|e| e.to_str())
        .unwrap_or("srt");
    let raw_stem = ext_path
        .file_stem()
        .and_then(|s| s.to_str())
        .unwrap_or("ext_sub");
    let ref_hash = &sha256_hex(ref_url.as_bytes())[..12];
    let sync_stem = format!("{raw_stem}_sync2_{ref_hash}");
    let sync_path = cache_dir.join(format!("{sync_stem}.{ext}"));
    let meta_path = cache_dir.join(format!("{sync_stem}.syncmeta"));

    if sync_path.is_file() && sync_path.metadata().map(|m| m.len() > 0).unwrap_or(false) {
        let note = std::fs::read_to_string(&meta_path)
            .ok()
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty())
            .or_else(|| Some("Auto-synced".to_string()));
        return (sync_path, note);
    }

    let Ok(ext_bytes) = std::fs::read(ext_path) else {
        return (ext_path.to_path_buf(), None);
    };
    let ext_text = decode_subtitle_bytes(&ext_bytes);

    let Ok(ref_text) = fetch_subtitle_text_with_hls(ref_url, referer, origin, 12) else {
        return (ext_path.to_path_buf(), None);
    };

    match auto_sync_subtitle_content(&ext_text, ext, &ref_text) {
        Some((synced_text, note)) => {
            if let Ok(saved) = save_subtitle_atomic(cache_dir, &sync_stem, ext, &synced_text) {
                let _ = std::fs::write(&meta_path, &note);
                return (saved, Some(note));
            }
            (ext_path.to_path_buf(), None)
        }
        None => (ext_path.to_path_buf(), None),
    }
}

fn fetch_subtitle_text_with_hls(
    sub_url: &str,
    referer: &str,
    origin: &str,
    timeout_secs: u64,
) -> Result<String> {
    let mut hdrs = Vec::new();
    if !referer.is_empty() {
        hdrs.push(("Referer", referer));
    }
    if !origin.is_empty() {
        hdrs.push(("Origin", origin));
    }
    let raw = http_get_bytes(sub_url, &hdrs, timeout_secs)?;
    let text = decode_subtitle_bytes(&raw);
    if !text.trim_start().starts_with("#EXTM3U") {
        return Ok(text);
    }

    let mut combined = String::from("WEBVTT\n\n");
    let mut fetched_any = false;
    for line in text.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() || trimmed.starts_with('#') {
            continue;
        }
        let seg_url = crate::miruro::resolve_m3u8_url(trimmed, sub_url);
        if let Ok(seg_bytes) = http_get_bytes(&seg_url, &hdrs, timeout_secs) {
            let seg_text = decode_subtitle_bytes(&seg_bytes);
            let normalized = seg_text.replace("\r\n", "\n").replace('\r', "\n");
            let body = if let Some(rest) = normalized.strip_prefix("WEBVTT") {
                rest.trim_start_matches(|c| c != '\n')
                    .trim_start_matches('\n')
            } else {
                normalized.as_str()
            };
            if !body.trim().is_empty() {
                if fetched_any {
                    combined.push_str("\n\n");
                }
                combined.push_str(body.trim());
                fetched_any = true;
            }
        }
    }
    if fetched_any {
        combined.push('\n');
        Ok(combined)
    } else {
        Ok(text)
    }
}

pub fn parse_title_season(title: &str) -> (String, Option<u32>) {
    static RE_EPS: OnceLock<Regex> = OnceLock::new();
    static RE_S1: OnceLock<Regex> = OnceLock::new();
    static RE_S2: OnceLock<Regex> = OnceLock::new();
    static RE_S3: OnceLock<Regex> = OnceLock::new();

    let re_eps = RE_EPS.get_or_init(|| Regex::new(r"(?i)\s*\(\d+\s*episodes?\)\s*$").unwrap());
    let re_s1 = RE_S1.get_or_init(|| Regex::new(r"(?i)\bSeason\s+(\d+)\b").unwrap());
    let re_s2 =
        RE_S2.get_or_init(|| Regex::new(r"(?i)\b(\d+)(?:st|nd|rd|th)\s+Season\b").unwrap());
    let re_s3 = RE_S3.get_or_init(|| Regex::new(r"(?i)\bS(\d{1,2})\b").unwrap());

    let mut clean = re_eps.replace(title, "").trim().to_string();
    let mut season = None;

    for re in [re_s1, re_s2, re_s3] {
        if let Some(m) = re.captures(&clean) {
            if let Ok(num) = m[1].parse::<u32>() {
                season = Some(num);
                let full = m.get(0).unwrap();
                let combined = format!("{}{}", &clean[..full.start()], &clean[full.end()..]);
                clean = combined
                    .trim_matches(|c: char| c.is_whitespace() || c == ':' || c == '-')
                    .to_string();
                break;
            }
        }
    }

    clean = clean.split_whitespace().collect::<Vec<_>>().join(" ");
    (clean, season)
}

pub fn parse_episode_int(ep_no: &str) -> Option<u32> {
    if let Some((_, e)) = crate::cinema::parse_season_episode_token(ep_no) {
        return Some(e);
    }
    static RE_EP_INT: OnceLock<Regex> = OnceLock::new();
    let re = RE_EP_INT.get_or_init(|| Regex::new(r"^\s*(\d+)").unwrap());
    re.captures(ep_no)?.get(1)?.as_str().parse::<u32>().ok()
}

fn strip_season_and_tech_tokens(base: &str) -> String {
    static RE_NOISE: OnceLock<Regex> = OnceLock::new();
    let re_noise = RE_NOISE.get_or_init(|| {
        Regex::new(r"(?i)\b(?:season[\s._-]*\d+|\d+(?:st|nd|rd|th)[\s._-]+season|s\d{1,2}(?:[^e0-9]|$)|2160p|1080p|720p|480p|360p|x26[45]|h\.?26[45]|(?:19|20)\d{2})\b")
            .unwrap()
    });
    re_noise.replace_all(base, " ").into_owned()
}

pub fn filename_matches_episode(name: &str, ep_int: Option<u32>) -> bool {
    let Some(ep) = ep_int else {
        return true;
    };
    let base = Path::new(name)
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or(name);
    let cleaned = strip_season_and_tech_tokens(base);
    let patterns = [
        format!(r"(?i)(?:^|[^a-zA-Z0-9])(?:e|ep|episode)[\s._-]*0*{ep}(?:[^0-9]|$)"),
        format!(r"(?i)s\d{{1,2}}e0*{ep}(?:[^0-9]|$)"),
        format!(r"(?i)\b\d{{1,2}}x0*{ep}(?:[^0-9]|$)"),
        format!(r"(?i)(?:^|[\s._\-\[\(])0*{ep}(?:v\d)?(?:[\s._\]\)\-]|$)"),
    ];
    patterns
        .iter()
        .any(|p| Regex::new(p).is_ok_and(|re| re.is_match(&cleaned)))
}

fn filename_explicit_episode_match(name: &str, ep_int: Option<u32>) -> bool {
    let Some(ep) = ep_int else {
        return false;
    };
    let base = Path::new(name)
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or(name);
    let cleaned = strip_season_and_tech_tokens(base);
    let patterns = [
        format!(r"(?i)(?:^|[^a-zA-Z0-9])(?:e|ep|episode)[\s._-]*0*{ep}(?:[^0-9]|$)"),
        format!(r"(?i)s\d{{1,2}}\s*e0*{ep}(?:[^0-9]|$)"),
        format!(r"(?i)\b\d{{1,2}}x0*{ep}(?:[^0-9]|$)"),
    ];
    patterns
        .iter()
        .any(|p| Regex::new(p).is_ok_and(|re| re.is_match(&cleaned)))
}

pub fn filename_explicitly_other_episode(name: &str, ep_int: Option<u32>) -> bool {
    let Some(ep) = ep_int else {
        return false;
    };
    let base = Path::new(name)
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or(name);
    let cleaned = strip_season_and_tech_tokens(base);
    static RE_EXPLICIT_EP: OnceLock<Regex> = OnceLock::new();
    let re = RE_EXPLICIT_EP.get_or_init(|| {
        Regex::new(r"(?i)(?:s\d{1,2}e|\b\d{1,2}x|(?:^|[^a-zA-Z0-9])(?:ep?|episode)[\s._-]*)(\d{1,4})(?:[^0-9]|$)").unwrap()
    });
    let mut found_eps: Vec<u32> = Vec::new();
    for cap in re.captures_iter(&cleaned) {
        if let Some(num) = cap.get(1).and_then(|m| m.as_str().parse::<u32>().ok()) {
            found_eps.push(num);
        }
    }
    !found_eps.is_empty() && !found_eps.contains(&ep)
}

/// Decodes UTF-8 BOM, UTF-16 LE/BE BOM, UTF-8, or legacy Windows-1256 (`cp1256`) Arabic subtitle bytes,
/// and repairs double-encoded UTF-8-of-Latin1-of-CP1256 mojibake (e.g. VidSrcBuzz subtitles).
pub fn decode_subtitle_bytes(raw: &[u8]) -> String {
    let decoded = if let Some(rest) = raw.strip_prefix(&[0xEF, 0xBB, 0xBF]) {
        if let Ok(utf8) = std::str::from_utf8(rest) {
            utf8.to_string()
        } else {
            decode_cp1256(rest)
        }
    } else if let Some(rest) = raw.strip_prefix(&[0xFF, 0xFE]) {
        let units: Vec<u16> = rest
            .chunks_exact(2)
            .map(|c| u16::from_le_bytes([c[0], c[1]]))
            .collect();
        String::from_utf16_lossy(&units)
    } else if let Some(rest) = raw.strip_prefix(&[0xFE, 0xFF]) {
        let units: Vec<u16> = rest
            .chunks_exact(2)
            .map(|c| u16::from_be_bytes([c[0], c[1]]))
            .collect();
        String::from_utf16_lossy(&units)
    } else if let Ok(utf8) = std::str::from_utf8(raw) {
        utf8.to_string()
    } else {
        decode_cp1256(raw)
    };
    repair_cp1256_mojibake_if_needed(&decoded)
}

fn repair_cp1256_mojibake_if_needed(text: &str) -> String {
    let has_arabic = text.chars().any(|c| ('\u{0600}'..='\u{06FF}').contains(&c));
    if has_arabic {
        return text.to_string();
    }
    let mut non_ascii = 0usize;
    let mut latin1_high = 0usize;
    for c in text.chars() {
        let cp = c as u32;
        if cp >= 0x80 {
            non_ascii += 1;
            if cp <= 0xFF {
                latin1_high += 1;
            }
        }
    }
    if latin1_high < 4 || latin1_high * 10 < non_ascii * 9 {
        return text.to_string();
    }
    let mut raw_bytes = Vec::with_capacity(text.len());
    for c in text.chars() {
        let cp = c as u32;
        if cp <= 0xFF {
            raw_bytes.push(cp as u8);
        } else {
            return text.to_string();
        }
    }
    let candidate = decode_cp1256(&raw_bytes);
    let arabic_count = candidate
        .chars()
        .filter(|&c| ('\u{0600}'..='\u{06FF}').contains(&c))
        .count();
    if arabic_count >= 4 {
        candidate
    } else {
        text.to_string()
    }
}

fn decode_cp1256(bytes: &[u8]) -> String {
    // Exact 128-entry Windows-1256 upper half (0x80..=0xFF, 8 rows x 16 cols)
    const CP1256_HIGH: [char; 128] = [
        // 0x80..=0x8F
        '\u{20AC}', '\u{067E}', '\u{201A}', '\u{0192}', '\u{201E}', '\u{2026}', '\u{2020}', '\u{2021}',
        '\u{02C6}', '\u{2030}', '\u{0679}', '\u{2039}', '\u{0152}', '\u{0686}', '\u{0698}', '\u{0688}',
        // 0x90..=0x9F
        '\u{06AF}', '\u{2018}', '\u{2019}', '\u{201C}', '\u{201D}', '\u{2022}', '\u{2013}', '\u{2014}',
        '\u{06A9}', '\u{2122}', '\u{0691}', '\u{203A}', '\u{0153}', '\u{200C}', '\u{200D}', '\u{06BA}',
        // 0xA0..=0xAF
        '\u{00A0}', '\u{060C}', '\u{00A2}', '\u{00A3}', '\u{00A4}', '\u{00A5}', '\u{00A6}', '\u{00A7}',
        '\u{00A8}', '\u{00A9}', '\u{06BE}', '\u{00AB}', '\u{00AC}', '\u{00AD}', '\u{00AE}', '\u{00AF}',
        // 0xB0..=0xBF
        '\u{00B0}', '\u{00B1}', '\u{00B2}', '\u{00B3}', '\u{00B4}', '\u{00B5}', '\u{00B6}', '\u{00B7}',
        '\u{00B8}', '\u{00B9}', '\u{061B}', '\u{00BB}', '\u{00BC}', '\u{00BD}', '\u{00BE}', '\u{061F}',
        // 0xC0..=0xCF
        '\u{06C1}', '\u{0621}', '\u{0622}', '\u{0623}', '\u{0624}', '\u{0625}', '\u{0626}', '\u{0627}',
        '\u{0628}', '\u{0629}', '\u{062A}', '\u{062B}', '\u{062C}', '\u{062D}', '\u{062E}', '\u{062F}',
        // 0xD0..=0xDF
        '\u{0630}', '\u{0631}', '\u{0632}', '\u{0633}', '\u{0634}', '\u{0635}', '\u{0636}', '\u{00D7}',
        '\u{0637}', '\u{0638}', '\u{0639}', '\u{063A}', '\u{0640}', '\u{0641}', '\u{0642}', '\u{0643}',
        // 0xE0..=0xEF
        '\u{00E0}', '\u{0644}', '\u{00E2}', '\u{0645}', '\u{0646}', '\u{0647}', '\u{0648}', '\u{00E7}',
        '\u{00E8}', '\u{00E9}', '\u{00EA}', '\u{00EB}', '\u{0649}', '\u{064A}', '\u{00EE}', '\u{00EF}',
        // 0xF0..=0xFF
        '\u{064B}', '\u{064C}', '\u{064D}', '\u{064E}', '\u{00F4}', '\u{064F}', '\u{0650}', '\u{00F7}',
        '\u{0651}', '\u{00F9}', '\u{0652}', '\u{00FB}', '\u{00FC}', '\u{200E}', '\u{200F}', '\u{06D2}',
    ];
    let mut out = String::with_capacity(bytes.len() * 2);
    for &b in bytes {
        if b < 0x80 {
            out.push(b as char);
        } else {
            let idx = (b - 0x80) as usize;
            out.push(*CP1256_HIGH.get(idx).unwrap_or(&'\u{FFFD}'));
        }
    }
    out
}

fn extract_explicit_season_from_name(name: &str) -> Option<u32> {
    let base = Path::new(name)
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or(name);
    static RE_SEASON: OnceLock<Regex> = OnceLock::new();
    let re = RE_SEASON.get_or_init(|| {
        Regex::new(r"(?i)(?:S(\d{1,2})\s*E\d{1,4}|\b(\d{1,2})x\d{1,4}\b|\bSeason[\s._-]*(\d{1,2})\b)")
            .unwrap()
    });
    let cap = re.captures(base)?;
    cap.get(1)
        .or_else(|| cap.get(2))
        .or_else(|| cap.get(3))
        .and_then(|m| m.as_str().parse::<u32>().ok())
}

fn filename_matches_season(name: &str, season: Option<u32>) -> bool {
    let Some(s) = season else {
        return false;
    };
    extract_explicit_season_from_name(name) == Some(s)
}

fn filename_explicitly_other_season(name: &str, season: Option<u32>) -> bool {
    let Some(s) = season else {
        return false;
    };
    matches!(extract_explicit_season_from_name(name), Some(found) if found != s)
}

pub fn extract_sub_payload(raw: &[u8], ep_int: Option<u32>) -> Option<(String, String)> {
    extract_sub_payload_for_season(raw, None, ep_int)
}

pub fn extract_sub_payload_for_season(
    raw: &[u8],
    season: Option<u32>,
    ep_int: Option<u32>,
) -> Option<(String, String)> {
    let ext_rank = |ext: &str| -> u8 {
        match ext {
            ".ass" => 3,
            ".srt" => 2,
            ".vtt" => 1,
            _ => 0,
        }
    };

    if raw.starts_with(b"PK") {
        let mut archive = zip::ZipArchive::new(Cursor::new(raw)).ok()?;
        let mut candidates: Vec<(usize, String, String)> = Vec::new();
        for idx in 0..archive.len() {
            if let Ok(file) = archive.by_index(idx) {
                if file.is_dir() {
                    continue;
                }
                let fname = file.name().to_string();
                let ext = Path::new(&fname)
                    .extension()
                    .and_then(|e| e.to_str())
                    .map(|e| format!(".{}", e.to_ascii_lowercase()))
                    .unwrap_or_default();
                if ext_rank(&ext) > 0 {
                    candidates.push((idx, fname, ext));
                }
            }
        }
        if candidates.is_empty() {
            return None;
        }
        let chosen = if candidates.len() == 1 {
            let only = candidates.remove(0);
            if filename_explicitly_other_episode(&only.1, ep_int)
                || filename_explicitly_other_season(&only.1, season)
            {
                return None;
            }
            only
        } else {
            let mut matched: Vec<_> = candidates
                .into_iter()
                .filter(|(_, fname, _)| {
                    filename_matches_episode(fname, ep_int)
                        && !filename_explicitly_other_season(fname, season)
                })
                .collect();
            if matched.is_empty() {
                return None;
            }
            matched.sort_by(|a, b| {
                filename_matches_season(&b.1, season)
                    .cmp(&filename_matches_season(&a.1, season))
                    .then_with(|| {
                        filename_explicit_episode_match(&b.1, ep_int)
                            .cmp(&filename_explicit_episode_match(&a.1, ep_int))
                    })
                    .then_with(|| ext_rank(&b.2).cmp(&ext_rank(&a.2)))
            });
            matched.remove(0)
        };
        let mut zf = archive.by_index(chosen.0).ok()?;
        let mut bytes = Vec::new();
        zf.read_to_end(&mut bytes).ok()?;
        let text = decode_subtitle_bytes(&bytes);
        return Some((chosen.2.trim_start_matches('.').to_string(), text));
    }

    let text = decode_subtitle_bytes(raw);
    if text.trim().is_empty() {
        return None;
    }
    if text.contains("[Events]") && text.contains("Dialogue:") {
        return Some(("ass".to_string(), text));
    }
    if text.trim_start().starts_with("WEBVTT") {
        return Some(("vtt".to_string(), text));
    }
    if text.contains("-->") {
        return Some(("srt".to_string(), text));
    }
    None
}

fn save_subtitle_atomic(out_dir: &Path, stem: &str, ext: &str, text: &str) -> Result<PathBuf> {
    std::fs::create_dir_all(out_dir)?;
    let out_path = out_dir.join(format!("{stem}.{ext}"));
    let tmp_path = out_dir.join(format!("{stem}.{ext}.tmp"));
    std::fs::write(&tmp_path, text.as_bytes())?;
    std::fs::rename(&tmp_path, &out_path)?;
    Ok(out_path)
}

fn url_enc(s: &str) -> String {
    utf8_percent_encode(s, NON_ALPHANUMERIC).to_string()
}

pub fn fetch_external_sub_ar(
    anime_title: &str,
    ep_no: &str,
    cache_dir: &Path,
    keys: &SubtitleProviderKeys,
) -> Result<Option<(PathBuf, String)>> {
    fetch_external_sub_ar_for_media(
        anime_title,
        ep_no,
        MediaKind::Anime,
        None,
        cache_dir,
        keys,
    )
}

pub fn fetch_external_sub_ar_for_media(
    anime_title: &str,
    ep_no: &str,
    media_kind: MediaKind,
    imdb_id: Option<&str>,
    cache_dir: &Path,
    keys: &SubtitleProviderKeys,
) -> Result<Option<(PathBuf, String)>> {
    let (clean_title, title_season) = parse_title_season(anime_title);
    let is_movie = media_kind == MediaKind::Movie;
    let (season, ep_int) = if is_movie {
        (None, None)
    } else if let Some((s, e)) = crate::cinema::parse_season_episode_token(ep_no) {
        (Some(s), Some(e))
    } else {
        (title_season, parse_episode_int(ep_no))
    };
    let stem = external_sub_stem(anime_title, ep_no, media_kind);

    for ext in ["ass", "srt", "vtt"] {
        let cached = cache_dir.join(format!("{stem}.{ext}"));
        if cached.is_file() && cached.metadata().map(|m| m.len() > 0).unwrap_or(false) {
            return Ok(Some((cached, "Cache".to_string())));
        }
    }

    if !keys.has_any() {
        return Ok(None);
    }

    if !keys.subdl_api_key.is_empty() {
        if let Ok(Some((ext, text))) =
            fetch_subdl(&clean_title, season, ep_int, is_movie, imdb_id, &keys.subdl_api_key)
        {
            let saved = save_subtitle_atomic(cache_dir, &stem, &ext, &text)?;
            return Ok(Some((saved, "SubDL".to_string())));
        }
    }

    if !keys.subsource_api_key.is_empty() {
        if let Ok(Some((ext, text))) = fetch_subsource(
            &clean_title,
            season,
            ep_int,
            is_movie,
            imdb_id,
            &keys.subsource_api_key,
        ) {
            let saved = save_subtitle_atomic(cache_dir, &stem, &ext, &text)?;
            return Ok(Some((saved, "SubSource".to_string())));
        }
    }

    if !keys.opensubtitles_api_key.is_empty() {
        if let Ok(Some((ext, text))) =
            fetch_opensubtitles(&clean_title, season, ep_int, is_movie, imdb_id, keys)
        {
            let saved = save_subtitle_atomic(cache_dir, &stem, &ext, &text)?;
            return Ok(Some((saved, "OpenSubtitles".to_string())));
        }
    }

    Ok(None)
}

fn subdl_entry_matches_episode(entry: &serde_json::Value, ep_int: Option<u32>) -> (bool, bool) {
    let Some(ep) = ep_int else {
        return (true, false);
    };
    let ep_i64 = ep as i64;
    let ep_from = entry.get("episode_from").and_then(|v| v.as_i64());
    let ep_to = entry.get("episode_to").and_then(|v| v.as_i64());
    let ep_single = entry.get("episode").and_then(|v| v.as_i64());
    if let (Some(f), Some(t)) = (ep_from, ep_to) {
        if ep_i64 < f || ep_i64 > t {
            return (false, false);
        }
        return (true, f == ep_i64 && t == ep_i64);
    }
    if let Some(s) = ep_single {
        if s != ep_i64 {
            return (false, false);
        }
        return (true, true);
    }
    let rel = entry
        .get("release_name")
        .or_else(|| entry.get("name"))
        .and_then(|v| v.as_str())
        .unwrap_or("");
    if filename_explicitly_other_episode(rel, ep_int) {
        return (false, false);
    }
    (true, filename_matches_episode(rel, ep_int))
}

fn subdl_entry_title_score(entry: &serde_json::Value, title: &str) -> i32 {
    let rel = entry
        .get("release_name")
        .or_else(|| entry.get("name"))
        .and_then(|v| v.as_str())
        .unwrap_or("")
        .to_ascii_lowercase();
    if rel.is_empty() || title.trim().is_empty() {
        return 0;
    }
    let norm_rel: String = rel
        .chars()
        .map(|c| if c.is_ascii_alphanumeric() { c } else { ' ' })
        .collect();
    let all_words: Vec<String> = title
        .to_ascii_lowercase()
        .chars()
        .map(|c| if c.is_ascii_alphanumeric() { c } else { ' ' })
        .collect::<String>()
        .split_whitespace()
        .map(str::to_string)
        .collect();
    let mut words: Vec<String> = all_words
        .iter()
        .filter(|w| w.len() >= 3)
        .cloned()
        .collect();
    if words.is_empty() {
        words = all_words;
    }
    if words.is_empty() {
        return 0;
    }
    let hits = words
        .iter()
        .filter(|w| norm_rel.split_whitespace().any(|rw| rw == w.as_str()))
        .count();
    if hits == words.len() {
        2
    } else if hits > 0 {
        1
    } else {
        0
    }
}

fn subdl_entry_season_rank(entry: &serde_json::Value, season: Option<u32>) -> i32 {
    let Some(want) = season else {
        return 0;
    };
    let es = entry.get("season").and_then(|v| v.as_u64()).map(|n| n as u32);
    match es {
        Some(s) if s == want => 2,
        Some(0) | None => 1,
        Some(_) => -1,
    }
}

fn query_subdl_ranked(
    title: &str,
    season: Option<u32>,
    ep_int: Option<u32>,
    is_movie: bool,
    imdb_id: Option<&str>,
    api_key: &str,
) -> Vec<(String, String)> {
    let build_url = |with_season: bool, include_tv: bool, use_imdb: bool| -> String {
        let mut q = if use_imdb && imdb_id.is_some_and(|s| !s.is_empty()) {
            format!(
                "https://api.subdl.com/api/v1/subtitles?api_key={}&imdb_id={}&languages=AR&subs_per_page=20",
                url_enc(api_key),
                url_enc(imdb_id.unwrap_or_default())
            )
        } else {
            format!(
                "https://api.subdl.com/api/v1/subtitles?api_key={}&film_name={}&languages=AR&subs_per_page=20",
                url_enc(api_key),
                url_enc(title)
            )
        };
        if is_movie {
            q.push_str("&type=movie");
        } else if include_tv {
            q.push_str("&type=tv");
        }
        if !is_movie && with_season {
            if let Some(s) = season {
                q.push_str(&format!("&season_number={s}"));
            }
        }
        if !is_movie {
            if let Some(ep) = ep_int {
                q.push_str(&format!("&episode_number={ep}"));
            }
        }
        q
    };

    let query_subs = |url: String| -> Vec<serde_json::Value> {
        let Ok(bytes) = http_get_bytes(&url, &[], 12) else {
            return Vec::new();
        };
        serde_json::from_slice::<serde_json::Value>(&bytes)
            .ok()
            .and_then(|v| v.get("subtitles").and_then(|a| a.as_array()).cloned())
            .unwrap_or_default()
    };

    let use_imdb = imdb_id.is_some_and(|s| !s.is_empty());
    let mut subs = query_subs(build_url(!is_movie, !is_movie, use_imdb));
    if subs.is_empty() && use_imdb {
        subs = query_subs(build_url(!is_movie, !is_movie, false));
    }
    if subs.is_empty() && !is_movie && season.is_some() {
        subs = query_subs(build_url(false, true, false));
    }
    if subs.is_empty() && !is_movie && season.is_none() {
        subs = query_subs(build_url(false, false, false));
    }

    subs.retain(|e| {
        subdl_entry_matches_episode(e, ep_int).0 && subdl_entry_season_rank(e, season) >= 0
    });
    subs.sort_by_key(|e| {
        std::cmp::Reverse((
            subdl_entry_title_score(e, title),
            subdl_entry_season_rank(e, season),
            subdl_entry_matches_episode(e, ep_int).1,
        ))
    });

    subs.into_iter()
        .filter_map(|entry| {
            let rel = entry.get("url").and_then(|v| v.as_str()).filter(|s| !s.is_empty())?;
            let dl_url = if rel.starts_with("http") {
                rel.to_string()
            } else if rel.starts_with('/') {
                format!("https://dl.subdl.com{rel}")
            } else {
                format!("https://dl.subdl.com/{rel}")
            };
            let label = entry
                .get("release_name")
                .or_else(|| entry.get("name"))
                .and_then(|v| v.as_str())
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .unwrap_or("Arabic Subtitle")
                .to_string();
            Some((label, dl_url))
        })
        .collect()
}

fn fetch_subdl(
    title: &str,
    season: Option<u32>,
    ep_int: Option<u32>,
    is_movie: bool,
    imdb_id: Option<&str>,
    api_key: &str,
) -> Result<Option<(String, String)>> {
    let entries = query_subdl_ranked(title, season, ep_int, is_movie, imdb_id, api_key);
    for (_, dl_url) in entries.into_iter().take(5) {
        if let Ok(raw) = http_get_bytes(&dl_url, &[], 12) {
            if let Some(extracted) = extract_sub_payload_for_season(&raw, season, ep_int) {
                return Ok(Some(extracted));
            }
        }
    }
    Ok(None)
}

fn query_subsource_ranked(
    title: &str,
    season: Option<u32>,
    ep_int: Option<u32>,
    is_movie: bool,
    imdb_id: Option<&str>,
    api_key: &str,
) -> Result<Vec<(String, String)>> {
    let hdrs = [("X-API-Key", api_key), ("Accept", "application/json")];
    let search_url = format!(
        "https://api.subsource.net/api/v1/movies/search?searchType=text&q={}",
        url_enc(title)
    );
    let search_data: serde_json::Value =
        serde_json::from_slice(&http_get_bytes(&search_url, &hdrs, 12)?)?;
    let movies = search_data
        .get("data")
        .or_else(|| search_data.get("results"))
        .and_then(|v| v.as_array())
        .cloned()
        .unwrap_or_default();
    if movies.is_empty() {
        return Ok(Vec::new());
    }

    let norm_target = title
        .to_ascii_lowercase()
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ");
    let mut ranked_movies: Vec<(i32, String)> = Vec::new();
    for m in &movies {
        let id = m
            .get("movieId")
            .or_else(|| m.get("id"))
            .map(|v| v.to_string().trim_matches('"').to_string());
        let Some(id_str) = id.filter(|s| !s.is_empty() && s != "null") else {
            continue;
        };
        let m_title = m
            .get("title")
            .or_else(|| m.get("name"))
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_ascii_lowercase()
            .split_whitespace()
            .collect::<Vec<_>>()
            .join(" ");
        let m_type = m
            .get("type")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_ascii_lowercase();
        let mut score = 0i32;
        if let Some(want_imdb) = imdb_id.filter(|s| !s.is_empty()) {
            let m_imdb = m
                .get("imdbId")
                .or_else(|| m.get("imdb_id"))
                .and_then(|v| v.as_str())
                .unwrap_or("");
            if m_imdb.eq_ignore_ascii_case(want_imdb) {
                score += 15;
            }
        }
        if m_title == norm_target {
            score += 10;
        } else if m_title.contains(&norm_target) || norm_target.contains(&m_title) {
            score += 4;
        }
        if is_movie && m_type == "movie" {
            score += 5;
        } else if !is_movie && matches!(m_type.as_str(), "tvseries" | "tv" | "series" | "anime") {
            score += 5;
            if let Some(want_s) = season {
                if let Some(ms) = m.get("season").and_then(|v| v.as_u64()).map(|n| n as u32) {
                    if ms == want_s {
                        score += 12;
                    } else if ms > 0 {
                        score -= 10;
                    }
                }
            }
        }
        ranked_movies.push((score, id_str));
    }
    ranked_movies.sort_by(|a, b| b.0.cmp(&a.0));
    if ranked_movies.is_empty() {
        return Ok(Vec::new());
    }

    let query_sub_list = |url: String| -> Vec<serde_json::Value> {
        let Ok(bytes) = http_get_bytes(&url, &hdrs, 12) else {
            return Vec::new();
        };
        serde_json::from_slice::<serde_json::Value>(&bytes)
            .ok()
            .and_then(|v| {
                v.get("data")
                    .or_else(|| v.get("subtitles"))
                    .and_then(|a| a.as_array())
                    .cloned()
            })
            .unwrap_or_default()
    };

    let entry_rel = |s: &serde_json::Value| -> String {
        let from_arr = s
            .get("releaseInfo")
            .and_then(|v| v.as_array())
            .and_then(|a| a.first())
            .and_then(|v| v.as_str());
        s.get("releaseName")
            .and_then(|v| v.as_str())
            .or(from_arr)
            .or_else(|| s.get("releaseInfo").and_then(|v| v.as_str()))
            .or_else(|| s.get("title").and_then(|v| v.as_str()))
            .unwrap_or("")
            .to_string()
    };

    for (_, mid) in ranked_movies.into_iter().take(3) {
        let build_subs_url = |with_season: bool| -> String {
            let mut u = format!(
                "https://api.subsource.net/api/v1/subtitles?movieId={}&language=arabic",
                url_enc(&mid)
            );
            if !is_movie && with_season {
                if let Some(s) = season {
                    u.push_str(&format!("&season={s}"));
                }
            }
            u
        };

        let mut subs = query_sub_list(build_subs_url(true));
        if subs.is_empty() && !is_movie && season.is_some() {
            subs = query_sub_list(build_subs_url(false));
        }

        if ep_int.is_some() {
            subs.retain(|s| {
                let rel = entry_rel(s);
                let lower = rel.to_ascii_lowercase();
                let looks_like_pack = lower.contains("complete")
                    || lower.contains("batch")
                    || lower.contains("season");
                looks_like_pack
                    || (!filename_explicitly_other_episode(&rel, ep_int)
                        && !filename_explicitly_other_season(&rel, season))
            });
            subs.sort_by_key(|s| {
                let rel = entry_rel(s);
                std::cmp::Reverse((
                    filename_matches_season(&rel, season),
                    filename_explicit_episode_match(&rel, ep_int),
                    filename_matches_episode(&rel, ep_int),
                ))
            });
        }

        let mapped: Vec<(String, String)> = subs
            .into_iter()
            .filter_map(|entry| {
                let sid = entry
                    .get("subtitleId")
                    .or_else(|| entry.get("id"))
                    .map(|v| v.to_string().trim_matches('"').to_string())
                    .filter(|s| !s.is_empty() && s != "null")?;
                let label = entry_rel(&entry);
                let clean_lbl = if label.trim().is_empty() {
                    format!("SubSource #{sid}")
                } else {
                    label
                };
                Some((
                    clean_lbl,
                    format!("https://api.subsource.net/api/v1/subtitles/{sid}/download"),
                ))
            })
            .collect();
        if !mapped.is_empty() {
            return Ok(mapped);
        }
    }
    Ok(Vec::new())
}

fn fetch_subsource(
    title: &str,
    season: Option<u32>,
    ep_int: Option<u32>,
    is_movie: bool,
    imdb_id: Option<&str>,
    api_key: &str,
) -> Result<Option<(String, String)>> {
    let hdrs = [("X-API-Key", api_key), ("Accept", "application/json")];
    let entries = query_subsource_ranked(title, season, ep_int, is_movie, imdb_id, api_key)?;
    for (_, dl_url) in entries.into_iter().take(5) {
        if let Ok(raw) = http_get_bytes(&dl_url, &hdrs, 12) {
            if let Some(extracted) = extract_sub_payload_for_season(&raw, season, ep_int) {
                return Ok(Some(extracted));
            }
        }
    }
    Ok(None)
}

fn fetch_opensubtitles(
    title: &str,
    season: Option<u32>,
    ep_int: Option<u32>,
    is_movie: bool,
    imdb_id: Option<&str>,
    keys: &SubtitleProviderKeys,
) -> Result<Option<(String, String)>> {
    let hdrs = [
        ("Api-Key", keys.opensubtitles_api_key.as_str()),
        ("User-Agent", USER_AGENT_AR),
        ("Accept", "application/json"),
    ];
    let imdb_digits = imdb_id
        .map(|s| s.trim().trim_start_matches("tt"))
        .filter(|s| !s.is_empty() && s.chars().all(|c| c.is_ascii_digit()));
    let build_url = |with_season: bool, use_imdb: bool| -> String {
        let mut u = if use_imdb && imdb_digits.is_some() {
            format!(
                "https://api.opensubtitles.com/api/v1/subtitles?imdb_id={}&languages=ar",
                imdb_digits.unwrap_or_default()
            )
        } else {
            format!(
                "https://api.opensubtitles.com/api/v1/subtitles?query={}&languages=ar",
                url_enc(title)
            )
        };
        if is_movie {
            u.push_str("&type=movie");
        } else {
            if with_season {
                if let Some(s) = season {
                    u.push_str(&format!("&season_number={s}"));
                }
            }
            if let Some(ep) = ep_int {
                u.push_str(&format!("&episode_number={ep}"));
            }
        }
        u
    };

    let query_os = |url: String| -> Vec<serde_json::Value> {
        let Ok(bytes) = http_get_bytes(&url, &hdrs, 12) else {
            return Vec::new();
        };
        serde_json::from_slice::<serde_json::Value>(&bytes)
            .ok()
            .and_then(|v| v.get("data").and_then(|a| a.as_array()).cloned())
            .unwrap_or_default()
    };

    let mut results = query_os(build_url(!is_movie, imdb_digits.is_some()));
    if results.is_empty() && imdb_digits.is_some() {
        results = query_os(build_url(!is_movie, false));
    }
    if results.is_empty() && !is_movie && season.is_some() {
        results = query_os(build_url(false, false));
    }

    if let Some(ep) = ep_int {
        results.retain(|item| {
            let attrs = item.get("attributes");
            let feat_ep = attrs
                .and_then(|a| a.get("feature_details"))
                .and_then(|f| f.get("episode_number"))
                .and_then(|v| v.as_u64());
            if let Some(fe) = feat_ep {
                return fe == ep as u64;
            }
            let rel = attrs
                .and_then(|a| a.get("release"))
                .and_then(|v| v.as_str())
                .unwrap_or("");
            !filename_explicitly_other_episode(rel, ep_int)
        });
        results.sort_by_key(|item| {
            let attrs = item.get("attributes");
            let ep_exact = attrs
                .and_then(|a| a.get("feature_details"))
                .and_then(|f| f.get("episode_number"))
                .and_then(|v| v.as_u64())
                == Some(ep as u64);
            let season_exact = season.is_some_and(|s| {
                attrs
                    .and_then(|a| a.get("feature_details"))
                    .and_then(|f| f.get("season_number"))
                    .and_then(|v| v.as_u64())
                    == Some(s as u64)
            });
            std::cmp::Reverse((ep_exact, season_exact))
        });
    }

    let file_ids: Vec<i64> = results
        .iter()
        .filter_map(|item| {
            item.get("attributes")?
                .get("files")?
                .as_array()?
                .first()?
                .get("file_id")?
                .as_i64()
        })
        .take(5)
        .collect();
    if file_ids.is_empty() {
        return Ok(None);
    }

    let mut auth_bearer = String::new();
    if !keys.opensubtitles_username.is_empty() && !keys.opensubtitles_password.is_empty() {
        let login_payload = serde_json::json!({
            "username": keys.opensubtitles_username,
            "password": keys.opensubtitles_password,
        });
        if let Ok(res) = http_post_json(
            "https://api.opensubtitles.com/api/v1/login",
            &login_payload,
            &hdrs,
            12,
        ) {
            if let Some(tok) = res.get("token").and_then(|v| v.as_str()) {
                auth_bearer = format!("Bearer {tok}");
            }
        }
    }

    let mut dl_hdrs = hdrs.to_vec();
    if !auth_bearer.is_empty() {
        dl_hdrs.push(("Authorization", auth_bearer.as_str()));
    }
    for fid in file_ids {
        let Ok(dl_res) = http_post_json(
            "https://api.opensubtitles.com/api/v1/download",
            &serde_json::json!({ "file_id": fid }),
            &dl_hdrs,
            12,
        ) else {
            continue;
        };
        let Some(link) = dl_res.get("link").and_then(|v| v.as_str()) else {
            continue;
        };
        if let Ok(raw) = http_get_bytes(link, &[], 12) {
            if let Some(extracted) = extract_sub_payload_for_season(&raw, season, ep_int) {
                return Ok(Some(extracted));
            }
        }
    }
    Ok(None)
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ArabicSubOrigin {
    StreamNativeArabic { url: String },
    Subdl { dl_url: String },
    Subsource { dl_url: String },
    StreamAutoTranslateEnglish { url: String },
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ArabicSubOption {
    pub provider: String,
    pub label: String,
    pub origin: ArabicSubOrigin,
}

pub fn list_media_arabic_subtitles(
    anime: &AnimeSearchResult,
    ep_no: &str,
    candidates: &[StreamCandidate],
    chosen_idx: usize,
    settings: &AppSettings,
) -> Vec<ArabicSubOption> {
    let mut out = Vec::new();
    let mut seen_urls = std::collections::HashSet::new();
    if let Some(c) = candidates.get(chosen_idx) {
        if let RawSubtitleRef::NativeArabic(ref u) = c.subtitle {
            if seen_urls.insert(u.clone()) {
                out.push(ArabicSubOption {
                    provider: "Stream AR".to_string(),
                    label: format!("{} · {}", c.server, c.quality),
                    origin: ArabicSubOrigin::StreamNativeArabic { url: u.clone() },
                });
            }
        }
    }
    for c in candidates {
        if let RawSubtitleRef::NativeArabic(ref u) = c.subtitle {
            if seen_urls.insert(u.clone()) {
                out.push(ArabicSubOption {
                    provider: "Stream AR".to_string(),
                    label: format!("{} · {}", c.server, c.quality),
                    origin: ArabicSubOrigin::StreamNativeArabic { url: u.clone() },
                });
            }
        }
    }

    let media_kind = anime.inferred_media_kind();
    let imdb_id = crate::cinema::extract_imdb_id_from_result(anime);
    let (clean_title, title_season) = parse_title_season(&anime.title);
    let is_movie = media_kind == MediaKind::Movie;
    let (season, ep_int) = if is_movie {
        (None, None)
    } else if let Some((s, e)) = crate::cinema::parse_season_episode_token(ep_no) {
        (Some(s), Some(e))
    } else {
        (title_season, parse_episode_int(ep_no))
    };
    let keys = SubtitleProviderKeys::load_merged(settings);

    let (subdl_res, subsource_res) = std::thread::scope(|scope| {
        let h_dl = (!keys.subdl_api_key.is_empty()).then(|| {
            scope.spawn(|| {
                query_subdl_ranked(
                    &clean_title,
                    season,
                    ep_int,
                    is_movie,
                    imdb_id.as_deref(),
                    &keys.subdl_api_key,
                )
            })
        });
        let h_ss = (!keys.subsource_api_key.is_empty()).then(|| {
            scope.spawn(|| {
                query_subsource_ranked(
                    &clean_title,
                    season,
                    ep_int,
                    is_movie,
                    imdb_id.as_deref(),
                    &keys.subsource_api_key,
                )
                .unwrap_or_default()
            })
        });
        (
            h_dl.map(|h| h.join().unwrap_or_default()).unwrap_or_default(),
            h_ss.map(|h| h.join().unwrap_or_default()).unwrap_or_default(),
        )
    });

    for (label, dl_url) in subdl_res.into_iter().take(10) {
        out.push(ArabicSubOption {
            provider: "SubDL".to_string(),
            label,
            origin: ArabicSubOrigin::Subdl { dl_url },
        });
    }
    for (label, dl_url) in subsource_res.into_iter().take(10) {
        out.push(ArabicSubOption {
            provider: "SubSource".to_string(),
            label,
            origin: ArabicSubOrigin::Subsource { dl_url },
        });
    }

    if let Some(c) = candidates.get(chosen_idx) {
        if let RawSubtitleRef::AutoTranslateEnglish(ref u) = c.subtitle {
            if seen_urls.insert(u.clone()) {
                out.push(ArabicSubOption {
                    provider: "Auto-Translate".to_string(),
                    label: format!("EN -> AR ({} · {})", c.server, c.quality),
                    origin: ArabicSubOrigin::StreamAutoTranslateEnglish { url: u.clone() },
                });
            }
        }
    }
    for c in candidates {
        if let RawSubtitleRef::AutoTranslateEnglish(ref u) = c.subtitle {
            if seen_urls.insert(u.clone()) {
                out.push(ArabicSubOption {
                    provider: "Auto-Translate".to_string(),
                    label: format!("EN -> AR ({} · {})", c.server, c.quality),
                    origin: ArabicSubOrigin::StreamAutoTranslateEnglish { url: u.clone() },
                });
            }
        }
    }
    out
}

pub fn clear_media_subtitle_cache(anime: &AnimeSearchResult, ep_no: &str) {
    let cache_dir = subtitles_cache_dir();
    let stem = external_sub_stem(&anime.title, ep_no, anime.inferred_media_kind());
    if let Ok(entries) = std::fs::read_dir(&cache_dir) {
        for entry in entries.flatten() {
            let fname = entry.file_name().to_string_lossy().into_owned();
            if fname.starts_with(&stem) {
                let _ = std::fs::remove_file(entry.path());
            }
        }
    }
}

pub fn apply_arabic_subtitle_option(
    anime: &AnimeSearchResult,
    ep_no: &str,
    option: &ArabicSubOption,
    chosen_idx: usize,
    candidates: &[StreamCandidate],
    settings: &AppSettings,
) -> Result<ResolvedSubtitle> {
    let Some(candidate) = candidates.get(chosen_idx) else {
        bail!("Active stream candidate missing");
    };
    let cache_dir = subtitles_cache_dir();
    let media_kind = anime.inferred_media_kind();
    let (clean_title, title_season) = parse_title_season(&anime.title);
    let is_movie = media_kind == MediaKind::Movie;
    let (season, ep_int) = if is_movie {
        (None, None)
    } else if let Some((s, e)) = crate::cinema::parse_season_episode_token(ep_no) {
        (Some(s), Some(e))
    } else {
        (title_season, parse_episode_int(ep_no))
    };
    let stem = external_sub_stem(&anime.title, ep_no, media_kind);
    let keys = SubtitleProviderKeys::load_merged(settings);

    match &option.origin {
        ArabicSubOrigin::StreamNativeArabic { url } => {
            let path = fetch_and_cache_native_sub(url, &candidate.referer, &candidate.origin, &cache_dir)
                .ok_or_else(|| anyhow::anyhow!("Failed downloading native Arabic subtitle"))?;
            let (final_path, sync_note) = if settings.auto_sub_sync {
                maybe_auto_sync_external(&path, candidate, candidates, &cache_dir)
            } else {
                (path, Some(format!("Manual ({:+.2}s)", settings.default_sub_delay_secs)))
            };
            Ok(ResolvedSubtitle::LocalExternalArabic {
                path: final_path,
                provider: "Stream AR".to_string(),
                sync_note,
            })
        }
        ArabicSubOrigin::Subdl { dl_url } => {
            let raw = http_get_bytes(dl_url, &[], 15)?;
            let (ext, text) = extract_sub_payload_for_season(&raw, season, ep_int)
                .ok_or_else(|| anyhow::anyhow!("No matching subtitle inside SubDL archive"))?;
            clear_media_subtitle_cache(anime, ep_no);
            let saved = save_subtitle_atomic(&cache_dir, &stem, &ext, &text)?;
            let (final_path, sync_note) = if settings.auto_sub_sync {
                maybe_auto_sync_external(&saved, candidate, candidates, &cache_dir)
            } else {
                (saved, Some(format!("Manual ({:+.2}s)", settings.default_sub_delay_secs)))
            };
            Ok(ResolvedSubtitle::LocalExternalArabic {
                path: final_path,
                provider: "SubDL".to_string(),
                sync_note,
            })
        }
        ArabicSubOrigin::Subsource { dl_url } => {
            let hdrs = [
                ("X-API-Key", keys.subsource_api_key.as_str()),
                ("Accept", "application/json"),
            ];
            let raw = http_get_bytes(dl_url, &hdrs, 15)?;
            let (ext, text) = extract_sub_payload_for_season(&raw, season, ep_int)
                .ok_or_else(|| anyhow::anyhow!("No matching subtitle inside SubSource archive"))?;
            let _ = clean_title;
            clear_media_subtitle_cache(anime, ep_no);
            let saved = save_subtitle_atomic(&cache_dir, &stem, &ext, &text)?;
            let (final_path, sync_note) = if settings.auto_sub_sync {
                maybe_auto_sync_external(&saved, candidate, candidates, &cache_dir)
            } else {
                (saved, Some(format!("Manual ({:+.2}s)", settings.default_sub_delay_secs)))
            };
            Ok(ResolvedSubtitle::LocalExternalArabic {
                path: final_path,
                provider: "SubSource".to_string(),
                sync_note,
            })
        }
        ArabicSubOrigin::StreamAutoTranslateEnglish { url } => {
            let (path, cached) =
                translate_sub_url_to_ar(url, &candidate.referer, &candidate.origin, &cache_dir)?;
            Ok(ResolvedSubtitle::LocalTranslatedArabic { path, cached })
        }
    }
}

/// Replicates `translate_sub_ar` from edited `ani-cli` + `ani-sub-ar`:
/// returns `(output_path, was_cached)`.
pub fn translate_sub_url_to_ar(
    sub_url: &str,
    referer: &str,
    origin: &str,
    cache_dir: &Path,
) -> Result<(PathBuf, bool)> {
    std::fs::create_dir_all(cache_dir)?;
    let hash = sha256_hex(sub_url.as_bytes());
    for ext in ["ass", "srt", "vtt"] {
        let out_path = cache_dir.join(format!("{hash}.{ext}"));
        if out_path.is_file() && out_path.metadata().map(|m| m.len() > 0).unwrap_or(false) {
            return Ok((out_path, true));
        }
    }

    let src_text = fetch_subtitle_text_with_hls(sub_url, referer, origin, 15)?;
    if src_text.trim().is_empty() {
        bail!("Downloaded subtitle source is empty");
    }

    let is_ass = src_text.contains("[Events]") && src_text.contains("Dialogue:");
    let is_vtt = src_text.trim_start().starts_with("WEBVTT");
    let has_cues = is_ass || src_text.contains("-->");
    if !has_cues {
        bail!("Downloaded subtitle source is not a valid ASS/SRT/VTT file");
    }

    let lower = sub_url.to_ascii_lowercase();
    let ext = if is_ass {
        "ass"
    } else if is_vtt {
        "vtt"
    } else if lower.contains(".ass") {
        "ass"
    } else if lower.contains(".srt") {
        "srt"
    } else if lower.contains(".vtt") {
        "vtt"
    } else {
        "srt"
    };

    let translated = translate_subtitle_content(&src_text, "ar")?;
    let saved = save_subtitle_atomic(cache_dir, &hash, ext, &translated)?;
    Ok((saved, false))
}

pub fn translate_subtitle_file(in_path: &Path, out_path: &Path, target_lang: &str) -> Result<()> {
    let bytes = std::fs::read(in_path)
        .with_context(|| format!("Failed reading {}", in_path.display()))?;
    let content = decode_subtitle_bytes(&bytes);
    if content.trim().is_empty() {
        bail!("Subtitle file is empty");
    }
    let result = translate_subtitle_content(&content, target_lang)?;
    if let Some(parent) = out_path.parent() {
        if !parent.as_os_str().is_empty() {
            std::fs::create_dir_all(parent)?;
        }
    }
    let tmp = out_path.with_extension("tmp");
    std::fs::write(&tmp, result.as_bytes())?;
    std::fs::rename(&tmp, out_path)?;
    Ok(())
}

fn validate_translation_output(source: &str, translated: &str, target_lang: &str) -> Result<()> {
    if !target_lang.eq_ignore_ascii_case("ar") {
        return Ok(());
    }
    let has_arabic = translated
        .chars()
        .any(|c| ('\u{0600}'..='\u{06FF}').contains(&c));
    if has_arabic {
        return Ok(());
    }
    let latin_letters = source.chars().filter(|c| c.is_ascii_alphabetic()).count();
    if latin_letters >= 40 {
        bail!("Translation service returned no Arabic text (possibly rate-limited or offline)");
    }
    Ok(())
}

pub fn translate_subtitle_content(content: &str, target_lang: &str) -> Result<String> {
    let is_ass = content.contains("[Events]") && content.contains("Dialogue:");
    let out = if is_ass {
        translate_ass(content, target_lang)?
    } else {
        translate_vtt_or_srt(content, target_lang)?
    };
    validate_translation_output(content, &out, target_lang)?;
    Ok(out)
}

fn google_gtx_translate(text: &str, target: &str) -> Result<String> {
    let url = format!(
        "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl={}&dt=t",
        url_enc(target)
    );
    let body = format!("q={}", url_enc(text));
    let raw = http_post_form(&url, &body, 12)?;
    let parsed: serde_json::Value = serde_json::from_str(&raw)?;
    let arr = parsed
        .get(0)
        .and_then(|v| v.as_array())
        .ok_or_else(|| anyhow::anyhow!("Unexpected Google GTX response shape"))?;

    let mut out = String::new();
    for part in arr {
        if let Some(seg) = part.get(0).and_then(|v| v.as_str()) {
            out.push_str(seg);
        }
    }
    Ok(out)
}

fn translate_raw_retry(text: &str, target: &str) -> Result<String> {
    let mut last_err = None;
    for attempt in 0..4u32 {
        match google_gtx_translate(text, target) {
            Ok(res) => return Ok(res),
            Err(e) => {
                last_err = Some(e);
                thread::sleep(Duration::from_millis(500 * (1u64 << attempt)));
            }
        }
    }
    Err(last_err.unwrap_or_else(|| anyhow::anyhow!("Translation request failed")))
}

fn translate_batch(items: &[String], target: &str) -> Result<Vec<String>> {
    if items.is_empty() {
        return Ok(Vec::new());
    }
    if items.len() == 1 {
        let cleaned = items[0].trim();
        if cleaned.is_empty() {
            return Ok(vec![String::new()]);
        }
        let translated = translate_raw_retry(cleaned, target)
            .map(|s| s.trim().to_string())
            .unwrap_or_else(|_| cleaned.to_string());
        return Ok(vec![if translated.is_empty() {
            cleaned.to_string()
        } else {
            translated
        }]);
    }

    let joined = items
        .iter()
        .map(|s| s.replace('\n', " ").trim().to_string())
        .collect::<Vec<_>>()
        .join("\n");
    if let Ok(translated) = translate_raw_retry(&joined, target) {
        let parts: Vec<String> = translated.split('\n').map(|p| p.trim().to_string()).collect();
        if parts.len() == items.len() {
            return Ok(parts);
        }
    }

    let mid = items.len() / 2;
    let mut left = translate_batch(&items[..mid], target)?;
    let right = translate_batch(&items[mid..], target)?;
    left.extend(right);
    Ok(left)
}

pub fn translate_list(texts: &[String], target: &str) -> Result<Vec<String>> {
    let mut unique: Vec<String> = Vec::new();
    let mut index_map: HashMap<String, usize> = HashMap::new();
    let mut slots: Vec<Option<usize>> = Vec::with_capacity(texts.len());

    for t in texts {
        let key = t.trim().to_string();
        if key.is_empty() {
            slots.push(None);
            continue;
        }
        let idx = *index_map.entry(key.clone()).or_insert_with(|| {
            let i = unique.len();
            unique.push(key);
            i
        });
        slots.push(Some(idx));
    }

    if unique.is_empty() {
        return Ok(vec![String::new(); texts.len()]);
    }

    let mut batches: Vec<Vec<String>> = Vec::new();
    let mut cur: Vec<String> = Vec::new();
    let mut cur_chars = 0usize;
    for s in unique {
        if !cur.is_empty()
            && (cur.len() >= MAX_BATCH_ITEMS || cur_chars + s.len() + 1 > MAX_BATCH_CHARS)
        {
            batches.push(std::mem::take(&mut cur));
            cur_chars = 0;
        }
        cur_chars += s.len() + 1;
        cur.push(s);
    }
    if !cur.is_empty() {
        batches.push(cur);
    }

    let mut translated_unique: Vec<String> = Vec::new();
    for wave in batches.chunks(MAX_WORKERS) {
        let handles: Vec<_> = wave
            .iter()
            .map(|batch| {
                let b = batch.clone();
                let tgt = target.to_string();
                thread::spawn(move || translate_batch(&b, &tgt))
            })
            .collect();
        for h in handles {
            let res = h
                .join()
                .map_err(|_| anyhow::anyhow!("Translation worker thread panicked"))??;
            translated_unique.extend(res);
        }
    }

    Ok(slots
        .into_iter()
        .map(|slot| slot.map(|i| translated_unique[i].clone()).unwrap_or_default())
        .collect())
}

fn add_rlm(line: &str) -> String {
    if line.is_empty() || line.starts_with(RLM) {
        line.to_string()
    } else {
        format!("{RLM}{line}")
    }
}

fn decode_basic_html_entities(s: &str) -> String {
    if !s.contains('&') {
        return s.to_string();
    }
    s.replace("&amp;", "&")
        .replace("&apos;", "'")
        .replace("&#39;", "'")
        .replace("&#x27;", "'")
        .replace("&quot;", "\"")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&nbsp;", " ")
        .replace("&lrm;", "")
        .replace("&rlm;", "")
}

fn unwrap_vtt(text: &str) -> (String, String, String) {
    static RE_TAG: OnceLock<Regex> = OnceLock::new();
    static RE_WRAP: OnceLock<Regex> = OnceLock::new();
    static RE_BR: OnceLock<Regex> = OnceLock::new();
    let re_br = RE_BR.get_or_init(|| Regex::new(r"(?i)<br\s*/?>").unwrap());
    let re_tag = RE_TAG.get_or_init(|| {
        Regex::new(
            r"(?i)</?(?:i|b|u|font(?:\s+[^>]*)?|c(?:\.[^>]*)?|v(?:\s+[^>]*)?|lang(?:\s+[^>]*)?|ruby|rt)>|<\d{1,2}:\d{2}(?::\d{2})?[.,]\d{1,3}>",
        )
        .unwrap()
    });
    let re_wrap = RE_WRAP.get_or_init(|| {
        Regex::new(r"(?is)^((?:\{\\[^}]+\}|<[ibu]>)+)(.*?)((?:</[ibu]>)+)?$").unwrap()
    });

    let with_spaces = re_br.replace_all(text, " ");
    if let Some(m) = re_wrap.captures(&with_spaces) {
        let prefix = m.get(1).map(|x| x.as_str()).unwrap_or("").to_string();
        let inner = m.get(2).map(|x| x.as_str()).unwrap_or("");
        let suffix = m.get(3).map(|x| x.as_str()).unwrap_or("").to_string();
        let plain = decode_basic_html_entities(re_tag.replace_all(inner, "").trim());
        return (prefix, plain, suffix);
    }
    (
        String::new(),
        decode_basic_html_entities(re_tag.replace_all(&with_spaces, "").trim()),
        String::new(),
    )
}

fn is_cue_timing_line(ln: &str) -> bool {
    let Some((lhs, rhs)) = ln.split_once("-->") else {
        return false;
    };
    parse_timestamp_ms(lhs).is_some() && parse_timestamp_ms(rhs).is_some()
}

pub fn translate_vtt_or_srt(content: &str, target: &str) -> Result<String> {
    static RE_BLOCKS: OnceLock<Regex> = OnceLock::new();
    let re_blocks = RE_BLOCKS.get_or_init(|| Regex::new(r"\n(?:[ \t]*\n)+").unwrap());

    let normalized = content.replace("\r\n", "\n").replace('\r', "\n");
    enum BlockKind {
        Raw(String),
        Cue {
            header: Vec<String>,
            specs: Vec<(String, usize, String, String)>,
        },
    }

    let mut parsed = Vec::new();
    let mut all_texts = Vec::new();

    for block in re_blocks.split(&normalized) {
        let lines: Vec<&str> = block.split('\n').collect();
        let Some(ts_idx) = lines.iter().position(|ln| is_cue_timing_line(ln)) else {
            parsed.push(BlockKind::Raw(block.to_string()));
            continue;
        };
        if ts_idx + 1 >= lines.len() {
            parsed.push(BlockKind::Raw(block.to_string()));
            continue;
        }
        let header: Vec<String> = lines[..=ts_idx].iter().map(|s| (*s).to_string()).collect();
        let body_lines: Vec<&str> = lines[ts_idx + 1..]
            .iter()
            .copied()
            .filter(|ln| !ln.trim().is_empty())
            .collect();
        if body_lines.is_empty() {
            parsed.push(BlockKind::Raw(block.to_string()));
            continue;
        }

        let raw_segments: Vec<String> = if body_lines.len() > 1
            && body_lines.iter().any(|ln| {
                let t = ln.trim_start();
                t.starts_with('-') || t.starts_with('–') || t.starts_with('—')
            }) {
            body_lines.iter().map(|s| (*s).to_string()).collect()
        } else {
            vec![
                body_lines
                    .iter()
                    .map(|ln| ln.trim())
                    .collect::<Vec<_>>()
                    .join(" "),
            ]
        };

        let mut specs = Vec::new();
        for seg in raw_segments {
            let (prefix, plain, suffix) = unwrap_vtt(&seg);
            specs.push((prefix, all_texts.len(), suffix, plain.clone()));
            all_texts.push(plain);
        }
        parsed.push(BlockKind::Cue { header, specs });
    }

    let translated = translate_list(&all_texts, target)?;
    let mut out_blocks = Vec::with_capacity(parsed.len());
    for item in parsed {
        match item {
            BlockKind::Raw(raw) => out_blocks.push(raw),
            BlockKind::Cue { mut header, specs } => {
                for (prefix, tidx, suffix, orig_plain) in specs {
                    let ar = &translated[tidx];
                    if !ar.is_empty() {
                        header.push(format!("{prefix}{}{suffix}", add_rlm(ar)));
                    } else if !orig_plain.is_empty() {
                        header.push(format!("{prefix}{orig_plain}{suffix}"));
                    }
                }
                out_blocks.push(header.join("\n"));
            }
        }
    }

    Ok(format!("{}\n", out_blocks.join("\n\n")))
}

fn has_ass_drawing_command(raw_text: &str) -> bool {
    static RE_DRAW: OnceLock<Regex> = OnceLock::new();
    let re_draw = RE_DRAW.get_or_init(|| Regex::new(r"\{[^}]*\\p[1-9]").unwrap());
    re_draw.is_match(raw_text)
}

pub fn translate_ass(content: &str, target: &str) -> Result<String> {
    static RE_LEAD_ASS: OnceLock<Regex> = OnceLock::new();
    static RE_ASS_TAG: OnceLock<Regex> = OnceLock::new();
    let re_lead = RE_LEAD_ASS.get_or_init(|| Regex::new(r"^((?:\{[^}]*\})+)(.*)$").unwrap());
    let re_ass_tag = RE_ASS_TAG.get_or_init(|| Regex::new(r"\{[^}]*\}").unwrap());

    let normalized = content.replace("\r\n", "\n").replace('\r', "\n");
    let mut lines: Vec<String> = normalized.split('\n').map(String::from).collect();
    let mut dialogue_meta: Vec<(usize, String, String, Vec<usize>)> = Vec::new();
    let mut plain_texts: Vec<String> = Vec::new();

    for (idx, ln) in lines.iter().enumerate() {
        if !ln.starts_with("Dialogue:") {
            continue;
        }
        let parts: Vec<&str> = ln.splitn(10, ',').collect();
        if parts.len() < 10 {
            continue;
        }
        let effect = parts[8].trim();
        if effect.eq_ignore_ascii_case("fx") || effect.eq_ignore_ascii_case("karaoke") {
            continue;
        }
        let head = parts[..9].join(",");
        let raw_text = parts[9];
        if has_ass_drawing_command(raw_text) {
            continue;
        }
        let (lead_tags, body) = if let Some(m) = re_lead.captures(raw_text) {
            (
                m.get(1).map(|x| x.as_str()).unwrap_or("").to_string(),
                m.get(2).map(|x| x.as_str()).unwrap_or(""),
            )
        } else {
            (String::new(), raw_text)
        };
        let stripped = re_ass_tag
            .replace_all(body, "")
            .replace("\\h", " ");
        let raw_segs: Vec<&str> = stripped.split("\\N").collect();
        let has_speaker_dash = raw_segs.len() > 1
            && raw_segs.iter().any(|seg| {
                let t = seg.trim_start();
                t.starts_with('-') || t.starts_with('–') || t.starts_with('—')
            });
        let segs: Vec<String> = if has_speaker_dash {
            raw_segs
                .into_iter()
                .map(|s| s.replace("\\n", " ").trim().to_string())
                .filter(|s| !s.is_empty())
                .collect()
        } else {
            let joined = stripped
                .replace("\\N", " ")
                .replace("\\n", " ")
                .trim()
                .to_string();
            if joined.is_empty() {
                Vec::new()
            } else {
                vec![joined]
            }
        };
        if segs.is_empty() {
            continue;
        }
        let mut indices = Vec::with_capacity(segs.len());
        for seg in segs {
            indices.push(plain_texts.len());
            plain_texts.push(seg);
        }
        dialogue_meta.push((idx, head, lead_tags, indices));
    }

    let translated = translate_list(&plain_texts, target)?;
    for (idx, head, lead_tags, indices) in dialogue_meta {
        let joined = indices
            .into_iter()
            .filter_map(|i| translated.get(i))
            .map(|s| s.trim())
            .filter(|s| !s.is_empty())
            .map(add_rlm)
            .collect::<Vec<_>>()
            .join("\\N");
        if !joined.is_empty() {
            lines[idx] = format!("{head},{lead_tags}{joined}");
        }
    }

    Ok(format!("{}\n", lines.join("\n")))
}

// ---------------------------------------------------------------------------
// Automatic Subtitle Sync & Timestamp Shifting
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
struct SubCue {
    start_ms: i64,
    end_ms: i64,
}

fn parse_timestamp_ms(raw: &str) -> Option<i64> {
    let s = raw.trim().split_whitespace().next()?;
    let parts: Vec<&str> = s.split(':').collect();
    let (h, m, sec_part) = match parts.len() {
        3 => (
            parts[0].parse::<i64>().ok()?,
            parts[1].parse::<i64>().ok()?,
            parts[2],
        ),
        2 => (0, parts[0].parse::<i64>().ok()?, parts[1]),
        _ => return None,
    };
    let (sec_str, frac_str) = sec_part
        .split_once('.')
        .or_else(|| sec_part.split_once(','))
        .unwrap_or((sec_part, "0"));
    let sec = sec_str.parse::<i64>().ok()?;
    let frac_digits: String = frac_str.chars().take_while(|c| c.is_ascii_digit()).collect();
    let ms = match frac_digits.len() {
        0 => 0,
        1 => frac_digits.parse::<i64>().ok()? * 100,
        2 => frac_digits.parse::<i64>().ok()? * 10,
        _ => frac_digits[..3].parse::<i64>().ok()?,
    };
    Some(((h * 3600 + m * 60 + sec) * 1000) + ms)
}

fn format_srt_vtt_ms(ms: i64, comma: bool) -> String {
    let clamped = ms.max(0);
    let total_secs = clamped / 1000;
    let rem_ms = clamped % 1000;
    let h = total_secs / 3600;
    let m = (total_secs % 3600) / 60;
    let s = total_secs % 60;
    let sep = if comma { ',' } else { '.' };
    format!("{h:02}:{m:02}:{s:02}{sep}{rem_ms:03}")
}

fn format_ass_ms(ms: i64) -> String {
    let clamped = ms.max(0);
    let total_cs = (clamped + 5) / 10;
    let cs = total_cs % 100;
    let total_secs = total_cs / 100;
    let h = total_secs / 3600;
    let m = (total_secs % 3600) / 60;
    let s = total_secs % 60;
    format!("{h}:{m:02}:{s:02}.{cs:02}")
}

fn is_non_dialogue_ass_style(style: &str, effect: &str, text: &str) -> bool {
    let st = style.trim().to_ascii_lowercase();
    let eff = effect.trim().to_ascii_lowercase();
    let non_dlg_style = st == "op"
        || st == "ed"
        || st == "os"
        || st == "ts"
        || st.starts_with("op")
        || st.starts_with("ed")
        || st.contains("opening")
        || st.contains("ending")
        || st.contains("sign")
        || st.contains("title")
        || st.contains("credit")
        || st.contains("kara")
        || st.contains("logo")
        || st.contains("fx")
        || st.contains("song")
        || st.contains("lyric")
        || st.contains("romaji")
        || st.contains("kanji")
        || st.contains("staff")
        || st.contains("note")
        || st.contains("eyecatch")
        || st.contains("preview")
        || st.contains("caption")
        || st.contains("insert");
    let non_dlg_eff = eff == "fx" || eff == "karaoke";
    non_dlg_style
        || non_dlg_eff
        || text.contains("\\pos(")
        || text.contains("\\move(")
        || has_ass_drawing_command(text)
}

fn ass_has_visible_text(raw_text: &str) -> bool {
    static RE_ASS_TAG_SYNC: OnceLock<Regex> = OnceLock::new();
    let re = RE_ASS_TAG_SYNC.get_or_init(|| Regex::new(r"\{[^}]*\}").unwrap());
    let cleaned = re
        .replace_all(raw_text, "")
        .replace("\\N", " ")
        .replace("\\n", " ")
        .replace("\\h", " ");
    !cleaned.trim().is_empty()
}

fn dedupe_cues_for_sync(mut cues: Vec<SubCue>) -> Vec<SubCue> {
    if cues.len() <= 1 {
        return cues;
    }
    cues.sort_by(|a, b| a.start_ms.cmp(&b.start_ms).then_with(|| a.end_ms.cmp(&b.end_ms)));
    let mut out: Vec<SubCue> = Vec::with_capacity(cues.len());
    for c in cues {
        if let Some(last) = out.last_mut() {
            if (c.start_ms - last.start_ms).abs() <= 120 {
                if c.end_ms > last.end_ms {
                    last.end_ms = c.end_ms;
                }
                continue;
            }
        }
        out.push(c);
    }
    out
}

fn extract_cues_ms(content: &str) -> Vec<SubCue> {
    let normalized = content.replace("\r\n", "\n").replace('\r', "\n");
    if normalized.contains("[Events]") && normalized.contains("Dialogue:") {
        let mut all_cues = Vec::new();
        let mut filtered_cues = Vec::new();
        for ln in normalized.lines() {
            if !ln.starts_with("Dialogue:") {
                continue;
            }
            let parts: Vec<&str> = ln.splitn(10, ',').collect();
            if parts.len() < 10 {
                continue;
            }
            if !ass_has_visible_text(parts[9]) {
                continue;
            }
            let (Some(s), Some(e)) = (parse_timestamp_ms(parts[1]), parse_timestamp_ms(parts[2]))
            else {
                continue;
            };
            if e <= s || (e - s) > 20_000 {
                continue;
            }
            let cue = SubCue {
                start_ms: s,
                end_ms: e,
            };
            all_cues.push(cue);
            if !is_non_dialogue_ass_style(parts[3], parts[8], parts[9]) {
                filtered_cues.push(cue);
            }
        }
        let chosen = if filtered_cues.len() >= 6 {
            filtered_cues
        } else {
            all_cues
        };
        return dedupe_cues_for_sync(chosen);
    }

    let mut cues = Vec::new();
    for ln in normalized.lines() {
        let Some((lhs, rhs)) = ln.split_once("-->") else {
            continue;
        };
        let (Some(s), Some(e)) = (parse_timestamp_ms(lhs), parse_timestamp_ms(rhs)) else {
            continue;
        };
        if e > s && (e - s) <= 20_000 {
            cues.push(SubCue {
                start_ms: s,
                end_ms: e,
            });
        }
    }
    dedupe_cues_for_sync(cues)
}

struct RefGrids {
    onset: Vec<f32>,
    body: Vec<f32>,
}

fn build_ref_grids(cues: &[SubCue], bin_ms: i64) -> RefGrids {
    let max_end = cues.iter().map(|c| c.end_ms).max().unwrap_or(0);
    let len = ((max_end / bin_ms) + 256).max(512) as usize;
    let mut onset = vec![0.0_f32; len];
    let mut body = vec![0.0_f32; len];
    for c in cues {
        let s_bin = (c.start_ms / bin_ms).max(0) as usize;
        let e_bin = (c.end_ms / bin_ms).max(s_bin as i64) as usize;
        for b in s_bin..=e_bin.min(len - 1) {
            body[b] = 1.0;
        }
        // Sharp onset kernel within ±250ms (5 bins of 50ms)
        let o_lo = s_bin.saturating_sub(5);
        let o_hi = (s_bin + 5).min(len - 1);
        for b in o_lo..=o_hi {
            let dist = s_bin.abs_diff(b) as f32;
            let w = (3.0 - dist * 0.5).max(0.0);
            onset[b] = onset[b].max(w);
        }
    }
    RefGrids { onset, body }
}

fn score_cues_against_grids(
    cues: &[SubCue],
    grids: &RefGrids,
    bin_ms: i64,
    scale: f64,
    offset_ms: i64,
) -> f32 {
    let mut total = 0.0_f32;
    let n = grids.onset.len() as i64;
    for c in cues {
        let s = (c.start_ms as f64 * scale).round() as i64 + offset_ms;
        let e = (c.end_ms as f64 * scale).round() as i64 + offset_ms;
        let sb = s / bin_ms;
        if sb >= 0 && sb < n {
            total += grids.onset[sb as usize];
        }
        let dur = (e - s).max(100);
        let mut body_hits = 0.0_f32;
        for frac in [1, 2, 3] {
            let pt = s + (dur * frac) / 4;
            let pb = pt / bin_ms;
            if pb >= 0 && pb < n {
                body_hits += grids.body[pb as usize];
            }
        }
        total += (body_hits / 3.0) * 0.45;
    }
    total
}

fn best_offset_in_range(
    cues: &[SubCue],
    grids: &RefGrids,
    bin_ms: i64,
    min_ms: i64,
    max_ms: i64,
) -> (i64, f32) {
    let mut coarse: Vec<(i64, f32)> = Vec::new();
    let mut off = min_ms;
    while off <= max_ms {
        let sc = score_cues_against_grids(cues, grids, bin_ms, 1.0, off);
        coarse.push((off, sc));
        off += 100;
    }
    coarse.sort_by(|a, b| b.1.partial_cmp(&a.1).unwrap_or(std::cmp::Ordering::Equal));

    // Non-maximum suppression so we refine distinct peaks rather than adjacent bins of one plateau
    let mut distinct_peaks: Vec<i64> = Vec::new();
    for &(cand_off, _) in &coarse {
        if distinct_peaks.iter().all(|p| (p - cand_off).abs() >= 800) {
            distinct_peaks.push(cand_off);
            if distinct_peaks.len() >= 6 {
                break;
            }
        }
    }

    let mut best_off = 0_i64;
    let mut best_score = -1.0_f32;
    let fine_step = (bin_ms / 2).max(25);
    for peak in distinct_peaks {
        let lo = (peak - 250).max(min_ms);
        let hi = (peak + 250).min(max_ms);
        let mut cur = lo;
        while cur <= hi {
            let sc = score_cues_against_grids(cues, grids, bin_ms, 1.0, cur);
            if sc > best_score {
                best_score = sc;
                best_off = cur;
            }
            cur += fine_step;
        }
    }
    (best_off, best_score)
}

#[derive(Debug, Clone, Copy, PartialEq)]
enum SyncPlan {
    Affine {
        scale: f64,
        offset_ms: i64,
    },
    Split {
        split_ms: i64,
        early_offset_ms: i64,
        late_offset_ms: i64,
    },
}

fn find_intro_gap_split(ext_cues: &[SubCue]) -> Option<(usize, i64)> {
    if ext_cues.len() < 16 {
        return None;
    }
    let mut best: Option<(i64, usize, i64)> = None;
    for idx in 1..ext_cues.len() {
        let prev_end = ext_cues[idx - 1].end_ms;
        let next_start = ext_cues[idx].start_ms;
        let gap = next_start - prev_end;
        if gap >= 40_000 && idx >= 5 && (ext_cues.len() - idx) >= 8 {
            let mid_ms = prev_end + gap / 2;
            if best.is_none_or(|(bg, _, _)| gap > bg) {
                best = Some((gap, idx, mid_ms));
            }
        }
    }
    best.map(|(_, idx, mid_ms)| (idx, mid_ms))
}

fn estimate_sync_plan(ext_cues: &[SubCue], ref_cues: &[SubCue]) -> Option<SyncPlan> {
    if ext_cues.len() < 8 || ref_cues.len() < 8 {
        return None;
    }
    const BIN_MS: i64 = 50;
    const SEARCH_RANGE_MS: i64 = 180_000;
    let grids = build_ref_grids(ref_cues, BIN_MS);
    let zero_score = score_cues_against_grids(ext_cues, &grids, BIN_MS, 1.0, 0);

    let (const_off, const_score) =
        best_offset_in_range(ext_cues, &grids, BIN_MS, -SEARCH_RANGE_MS, SEARCH_RANGE_MS);

    let mut best_plan = SyncPlan::Affine {
        scale: 1.0,
        offset_ms: const_off,
    };
    let mut best_score = const_score;
    let mut significant_change = const_off.abs() >= 250;

    // Check for post-intro / eyecatch step jump (e.g. cold open synced, post-OP shifted)
    if let Some((split_idx, split_ms)) = find_intro_gap_split(ext_cues) {
        let early = &ext_cues[..split_idx];
        let late = &ext_cues[split_idx..];
        let (d_early, s_early) =
            best_offset_in_range(early, &grids, BIN_MS, -SEARCH_RANGE_MS, SEARCH_RANGE_MS);
        let (d_late, s_late) =
            best_offset_in_range(late, &grids, BIN_MS, -SEARCH_RANGE_MS, SEARCH_RANGE_MS);
        let split_score = s_early + s_late;
        if (d_late - d_early).abs() >= 600 && split_score > best_score * 1.05 {
            best_score = split_score;
            best_plan = SyncPlan::Split {
                split_ms,
                early_offset_ms: d_early,
                late_offset_ms: d_late,
            };
            significant_change = d_early.abs() >= 250 || d_late.abs() >= 250;
        }
    }

    // Check for linear FPS/clock drift across early vs late halves of the episode
    if ext_cues.len() >= 20 {
        let mid_idx = ext_cues.len() / 2;
        let early = &ext_cues[..mid_idx];
        let late = &ext_cues[mid_idx..];
        let (d1, _) =
            best_offset_in_range(early, &grids, BIN_MS, -SEARCH_RANGE_MS, SEARCH_RANGE_MS);
        let (d2, _) = best_offset_in_range(
            late,
            &grids,
            BIN_MS,
            (d1 - 25_000).max(-SEARCH_RANGE_MS),
            (d1 + 25_000).min(SEARCH_RANGE_MS),
        );
        if (d2 - d1).abs() >= 600 {
            let t1 = early[early.len() / 2].start_ms as f64;
            let t2 = late[late.len() / 2].start_ms as f64;
            if t2 - t1 >= 120_000.0 {
                let scale = (1.0 + (d2 - d1) as f64 / (t2 - t1)).clamp(0.94, 1.06);
                let offset_ms = (d1 as f64 - (scale - 1.0) * t1).round() as i64;
                let drift_score =
                    score_cues_against_grids(ext_cues, &grids, BIN_MS, scale, offset_ms);
                if drift_score > best_score * 1.05 {
                    best_score = drift_score;
                    best_plan = SyncPlan::Affine { scale, offset_ms };
                    let max_t = ext_cues.last().map(|c| c.end_ms).unwrap_or(0) as f64;
                    let drift_span_ms = ((scale - 1.0) * max_t).abs();
                    significant_change = offset_ms.abs() >= 250 || drift_span_ms >= 400.0;
                }
            }
        }
    }

    let min_meaningful_score = (ext_cues.len().min(ref_cues.len()) as f32 * 0.55).max(8.0);
    if significant_change
        && best_score >= min_meaningful_score
        && best_score >= zero_score * 1.12
    {
        Some(best_plan)
    } else {
        None
    }
}

fn transform_cue_range(s: i64, e: i64, scale: f64, offset_ms: i64) -> (i64, i64) {
    let raw_ns = (s as f64 * scale).round() as i64 + offset_ms;
    let raw_ne = (e as f64 * scale).round() as i64 + offset_ms;
    let ns = raw_ns.max(0);
    let mut ne = raw_ne.max(0);
    if e > s && ne <= ns {
        if raw_ne <= 0 {
            ne = ns;
        } else {
            ne = ns + (e - s).max(100);
        }
    }
    (ns, ne)
}

fn apply_sync_plan_to_content(content: &str, ext: &str, plan: SyncPlan) -> String {
    let (scale, offset_for): (f64, Box<dyn Fn(i64) -> i64>) = match plan {
        SyncPlan::Affine { scale, offset_ms } => (scale, Box::new(move |_| offset_ms)),
        SyncPlan::Split {
            split_ms,
            early_offset_ms,
            late_offset_ms,
        } => (
            1.0,
            Box::new(move |start_ms| {
                if start_ms < split_ms {
                    early_offset_ms
                } else {
                    late_offset_ms
                }
            }),
        ),
    };

    let normalized = content.replace("\r\n", "\n").replace('\r', "\n");
    if ext.eq_ignore_ascii_case("ass")
        || (normalized.contains("[Events]") && normalized.contains("Dialogue:"))
    {
        let mut out_lines = Vec::new();
        for ln in normalized.lines() {
            if ln.starts_with("Dialogue:") {
                let mut parts: Vec<String> =
                    ln.splitn(10, ',').map(|s| s.to_string()).collect();
                if parts.len() >= 10 {
                    if let (Some(s), Some(e)) =
                        (parse_timestamp_ms(&parts[1]), parse_timestamp_ms(&parts[2]))
                    {
                        let off = offset_for(s);
                        let (ns, ne) = transform_cue_range(s, e, scale, off);
                        parts[1] = format_ass_ms(ns);
                        parts[2] = format_ass_ms(ne);
                        out_lines.push(parts.join(","));
                        continue;
                    }
                }
            }
            out_lines.push(ln.to_string());
        }
        return format!("{}\n", out_lines.join("\n"));
    }

    let is_srt = ext.eq_ignore_ascii_case("srt")
        || (!normalized.trim_start().starts_with("WEBVTT") && normalized.contains(','));
    let mut out_lines = Vec::new();
    for ln in normalized.lines() {
        if let Some((lhs, rhs)) = ln.split_once("-->") {
            if let (Some(s), Some(e)) = (parse_timestamp_ms(lhs), parse_timestamp_ms(rhs)) {
                let off = offset_for(s);
                let (ns, ne) = transform_cue_range(s, e, scale, off);
                let rhs_parts: Vec<&str> = rhs.trim().split_whitespace().collect();
                let trailing = if rhs_parts.len() > 1 {
                    format!(" {}", rhs_parts[1..].join(" "))
                } else {
                    String::new()
                };
                out_lines.push(format!(
                    "{} --> {}{}",
                    format_srt_vtt_ms(ns, is_srt),
                    format_srt_vtt_ms(ne, is_srt),
                    trailing
                ));
                continue;
            }
        }
        out_lines.push(ln.to_string());
    }
    format!("{}\n", out_lines.join("\n"))
}

pub fn shift_subtitle_content(content: &str, ext: &str, scale: f64, offset_ms: i64) -> String {
    apply_sync_plan_to_content(content, ext, SyncPlan::Affine { scale, offset_ms })
}

pub fn auto_sync_subtitle_content(
    ext_content: &str,
    ext: &str,
    ref_content: &str,
) -> Option<(String, String)> {
    let ext_cues = extract_cues_ms(ext_content);
    let ref_cues = extract_cues_ms(ref_content);
    let plan = estimate_sync_plan(&ext_cues, &ref_cues)?;
    let shifted = apply_sync_plan_to_content(ext_content, ext, plan);
    let note = match plan {
        SyncPlan::Affine { scale, offset_ms } => {
            let secs = offset_ms as f64 / 1000.0;
            if (scale - 1.0).abs() >= 0.0005 {
                format!("Auto-synced {secs:+.2}s, {scale:.4}x")
            } else {
                format!("Auto-synced {secs:+.2}s")
            }
        }
        SyncPlan::Split {
            early_offset_ms,
            late_offset_ms,
            ..
        } => {
            let e_secs = early_offset_ms as f64 / 1000.0;
            let l_secs = late_offset_ms as f64 / 1000.0;
            format!("Auto-synced {e_secs:+.2}s / {l_secs:+.2}s")
        }
    };
    Some((shifted, note))
}

pub fn shift_subtitle_file(path: &Path, delta_ms: i64) -> Result<()> {
    let bytes = std::fs::read(path)
        .with_context(|| format!("Failed reading subtitle {}", path.display()))?;
    let text = decode_subtitle_bytes(&bytes);
    let ext = path
        .extension()
        .and_then(|e| e.to_str())
        .unwrap_or("srt");
    let shifted = shift_subtitle_content(&text, ext, 1.0, delta_ms);
    let tmp = path.with_extension(format!("{ext}.tmp"));
    std::fs::write(&tmp, shifted.as_bytes())?;
    std::fs::rename(&tmp, path)?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn builtin_subtitle_keys_always_available_and_user_overrides_ignored() {
        let prev = std::env::var_os("SUBDL_API_KEY");
        unsafe { std::env::set_var("SUBDL_API_KEY", "user_override_key") };
        let loaded = SubtitleProviderKeys::load_merged(&AppSettings::default());
        match prev {
            Some(v) => unsafe { std::env::set_var("SUBDL_API_KEY", v) },
            None => unsafe { std::env::remove_var("SUBDL_API_KEY") },
        }
        assert!(loaded.has_any());
        assert_eq!(loaded.subdl_api_key, BUILTIN_SUBDL_API_KEY);
        assert_eq!(loaded.subsource_api_key, BUILTIN_SUBSOURCE_API_KEY);
    }

    #[test]
    fn parses_title_and_season_matching_ani_sub_ar() {
        assert_eq!(
            parse_title_season("Black Clover Season 2 (51 episodes)"),
            ("Black Clover".to_string(), Some(2))
        );
        assert_eq!(
            parse_title_season("Attack on Titan 3rd Season"),
            ("Attack on Titan".to_string(), Some(3))
        );
        assert_eq!(
            parse_title_season("Jujutsu Kaisen S02"),
            ("Jujutsu Kaisen".to_string(), Some(2))
        );
    }

    #[test]
    fn matches_episode_filenames_accurately() {
        assert!(filename_matches_episode("[Sub] Overgeared - 09 [1080p].ass", Some(9)));
        assert!(filename_matches_episode("Show.S02E09.Arabic.srt", Some(9)));
        assert!(filename_matches_episode("08.ass", Some(8)));
        assert!(!filename_matches_episode("Show.S02E19.Arabic.srt", Some(9)));
        assert!(!filename_matches_episode("Show Season 2 - 08.ass", Some(2)));
        assert!(filename_explicitly_other_episode("Black.Clover.S02E09.ass", Some(8)));
        assert!(!filename_explicitly_other_episode("Arabic.ass", Some(8)));
    }

    #[test]
    fn rejects_single_file_zip_with_wrong_episode_name() {
        use std::io::Write;
        let mut buf = Vec::new();
        {
            let mut zw = zip::ZipWriter::new(std::io::Cursor::new(&mut buf));
            let opts = zip::write::SimpleFileOptions::default();
            zw.start_file("Show.S02E09.Arabic.ass", opts).unwrap();
            zw.write_all(b"[Script Info]\n[Events]\nDialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,Test\n")
                .unwrap();
            zw.finish().unwrap();
        }
        assert!(extract_sub_payload(&buf, Some(8)).is_none());
        assert!(extract_sub_payload(&buf, Some(9)).is_some());
    }

    #[test]
    fn decodes_cp1256_arabic_and_detects_subtitle_formats() {
        // UTF-8 BOM stripping
        assert_eq!(decode_subtitle_bytes(b"\xEF\xBB\xBFhello"), "hello");
        // UTF-16 LE BOM
        let utf16 = [0xFFu8, 0xFE, b'h', 0, b'i', 0];
        assert_eq!(decode_subtitle_bytes(&utf16), "hi");
        // Windows-1256 Arabic word "مرحبا" (0xE3 0xD1 0xCD 0xC8 0xC7)
        let cp1256 = [0xE3u8, 0xD1, 0xCD, 0xC8, 0xC7];
        assert_eq!(decode_subtitle_bytes(&cp1256), "مرحبا");

        let srt = b"1\n00:00:01,000 --> 00:00:03,000\nLine one\n";
        assert_eq!(
            extract_sub_payload(srt, Some(1)).map(|(ext, _)| ext),
            Some("srt".to_string())
        );

        let vtt = b"WEBVTT\n\n00:00:01.000 --> 00:00:03.000\nLine one\n";
        assert_eq!(
            extract_sub_payload(vtt, Some(1)).map(|(ext, _)| ext),
            Some("vtt".to_string())
        );
    }

    #[test]
    fn unwraps_vtt_tags_entities_and_recognizes_timing_lines() {
        assert_eq!(
            unwrap_vtt(r##"<i><font color="#fff">Don&apos;t go<br/>now</font></i>"##),
            ("<i>".to_string(), "Don't go now".to_string(), "</i>".to_string())
        );
        assert!(is_cue_timing_line("00:01:02.500 --> 00:01:05.000 align:start"));
        assert!(!is_cue_timing_line("NOTE A --> B in comment"));
        assert!(!has_ass_drawing_command("{\\blur2}Hello"));
        assert!(has_ass_drawing_command("{\\an7\\p1}m 0 0 l 10 10{\\p0}"));
    }

    #[test]
    fn auto_syncs_early_late_and_already_synced_subtitles() {
        let mut ref_srt = String::new();
        let mut late_srt = String::new();
        let mut early_ass = String::from("[Script Info]\nTitle: Test\n\n[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n");
        let base_times_ms = [
            10_000_i64, 14_200, 19_500, 26_100, 33_400, 41_800, 48_000, 56_700, 64_300, 75_100,
            84_600, 95_200, 108_000, 121_400, 134_900, 149_000,
        ];
        for (idx, &t) in base_times_ms.iter().enumerate() {
            let n = idx + 1;
            let end = t + 2_200;
            ref_srt.push_str(&format!(
                "{n}\n{} --> {}\nRef line {n}\n\n",
                format_srt_vtt_ms(t, true),
                format_srt_vtt_ms(end, true)
            ));
            // External SRT is 4.5s late
            late_srt.push_str(&format!(
                "{n}\n{} --> {}\nمرحبا سطر {n}\n\n",
                format_srt_vtt_ms(t + 4_500, true),
                format_srt_vtt_ms(end + 4_500, true)
            ));
            // External ASS is 3.2s early
            early_ass.push_str(&format!(
                "Dialogue: 0,{},{},Default,,0,0,0,,سطر {n}\n",
                format_ass_ms(t - 3_200),
                format_ass_ms(end - 3_200),
            ));
        }

        // 1. Late SRT should shift by ~ -4.5s
        let (synced_late, note_late) =
            auto_sync_subtitle_content(&late_srt, "srt", &ref_srt).expect("should detect +4.5s");
        assert!(note_late.contains("-4.50s") || note_late.contains("-4.4"), "{note_late}");
        let synced_cues = extract_cues_ms(&synced_late);
        assert!((synced_cues[0].start_ms - 10_000).abs() <= 100);

        // 2. Early ASS should shift by ~ +3.2s
        let (synced_early, note_early) =
            auto_sync_subtitle_content(&early_ass, "ass", &ref_srt).expect("should detect -3.2s");
        assert!(note_early.contains("+3.20s") || note_early.contains("+3.1"), "{note_early}");
        let ass_cues = extract_cues_ms(&synced_early);
        assert!((ass_cues[0].start_ms - 10_000).abs() <= 100);

        // 3. Already-synced track must NOT be shifted
        assert!(auto_sync_subtitle_content(&ref_srt, "srt", &ref_srt).is_none());
    }

    #[test]
    fn auto_syncs_dense_slightly_early_and_post_intro_shifted_subtitles() {
        // Dense back-to-back dialogue where external subs arrive 1.1s early
        let mut dense_ref = String::new();
        let mut dense_early = String::new();
        for i in 0..24 {
            let n = i + 1;
            let s = 15_000 + i * 2_800;
            let e = s + 2_300;
            dense_ref.push_str(&format!(
                "{n}\n{} --> {}\nLine {n}\n\n",
                format_srt_vtt_ms(s, true),
                format_srt_vtt_ms(e, true)
            ));
            dense_early.push_str(&format!(
                "{n}\n{} --> {}\nسطر {n}\n\n",
                format_srt_vtt_ms(s - 1_100, true),
                format_srt_vtt_ms(e - 1_100, true)
            ));
        }
        let (synced_dense, note_dense) =
            auto_sync_subtitle_content(&dense_early, "srt", &dense_ref)
                .expect("should detect 1.1s early on dense dialogue");
        assert!(note_dense.contains("+1.10s") || note_dense.contains("+1.0"), "{note_dense}");
        let dense_cues = extract_cues_ms(&synced_dense);
        assert!((dense_cues[0].start_ms - 15_000).abs() <= 100);

        // Post-intro step shift: cold open synced, post-OP (after 90s gap) is 5.0s early
        let mut op_ref = String::new();
        let mut op_ext = String::new();
        let cold_starts = [10_000_i64, 13_400, 17_900, 21_200, 26_700, 31_500];
        for (i, &s) in cold_starts.iter().enumerate() {
            let n = i + 1;
            let e = s + 2_200;
            op_ref.push_str(&format!(
                "{n}\n{} --> {}\nCold {n}\n\n",
                format_srt_vtt_ms(s, true),
                format_srt_vtt_ms(e, true)
            ));
            op_ext.push_str(&format!(
                "{n}\n{} --> {}\nبرد {n}\n\n",
                format_srt_vtt_ms(s, true),
                format_srt_vtt_ms(e, true)
            ));
        }
        let main_starts = [
            130_000_i64, 133_800, 139_100, 144_700, 151_300, 156_000, 162_400, 168_900,
            174_200, 181_600, 187_300, 194_800, 201_100, 209_500,
        ];
        for (i, &s) in main_starts.iter().enumerate() {
            let n = 7 + i;
            let e = s + 2_400;
            op_ref.push_str(&format!(
                "{n}\n{} --> {}\nMain {n}\n\n",
                format_srt_vtt_ms(s, true),
                format_srt_vtt_ms(e, true)
            ));
            op_ext.push_str(&format!(
                "{n}\n{} --> {}\nرئيسي {n}\n\n",
                format_srt_vtt_ms(s - 5_000, true),
                format_srt_vtt_ms(e - 5_000, true)
            ));
        }
        let (synced_op, note_op) = auto_sync_subtitle_content(&op_ext, "srt", &op_ref)
            .expect("should detect post-intro step shift");
        assert!(note_op.contains("+0.00s") && note_op.contains("+5.00s"), "{note_op}");
        let op_cues = extract_cues_ms(&synced_op);
        assert!((op_cues[0].start_ms - 10_000).abs() <= 100);
        assert!((op_cues[6].start_ms - 130_000).abs() <= 100);
    }

    #[test]
    fn repairs_cp1256_mojibake_and_picks_matching_season_in_multi_season_zip() {
        use std::io::Write;
        // Double-encoded UTF-8 of Latin-1 of Windows-1256 ("ترجمة عربية")
        let mojibake = "WEBVTT\n\n1\n00:00:01.000 --> 00:00:03.000\n\u{00CA}\u{00D1}\u{00CC}\u{00E3}\u{00C9} \u{00DA}\u{00D1}\u{00C8}\u{00ED}\u{00C9}\n";
        let repaired = decode_subtitle_bytes(mojibake.as_bytes());
        assert!(repaired.contains("ترجمة عربية"), "got: {repaired}");

        // Multi-season ZIP: S02E01 listed before S01E01
        let mut buf = Vec::new();
        {
            let mut zw = zip::ZipWriter::new(std::io::Cursor::new(&mut buf));
            let opts = zip::write::SimpleFileOptions::default();
            zw.start_file("Breaking.Bad.S02E01.srt", opts).unwrap();
            zw.write_all("1\n00:00:01,000 --> 00:00:02,000\nSeason 2\n".as_bytes())
                .unwrap();
            zw.start_file("Breaking.Bad.S01E01.srt", opts).unwrap();
            zw.write_all("1\n00:00:01,000 --> 00:00:02,000\nSeason 1\n".as_bytes())
                .unwrap();
            zw.finish().unwrap();
        }
        let (ext, text) =
            extract_sub_payload_for_season(&buf, Some(1), Some(1)).expect("should pick S01E01");
        assert_eq!(ext, "srt");
        assert!(text.contains("Season 1"), "got: {text}");

        // Single-file wrong-season ZIP must be rejected
        let mut wrong_buf = Vec::new();
        {
            let mut zw = zip::ZipWriter::new(std::io::Cursor::new(&mut wrong_buf));
            let opts = zip::write::SimpleFileOptions::default();
            zw.start_file("Breaking.Bad.S03E01.srt", opts).unwrap();
            zw.write_all("1\n00:00:01,000 --> 00:00:02,000\nSeason 3\n".as_bytes())
                .unwrap();
            zw.finish().unwrap();
        }
        assert!(extract_sub_payload_for_season(&wrong_buf, Some(1), Some(1)).is_none());

        // SubDL title ranking prefers matching show title over mislinked entry
        let wrong_show = serde_json::json!({
            "release_name": "Marvels.Agents.of.S.H.I.E.L.D.S01",
            "season": 1
        });
        let right_show = serde_json::json!({
            "release_name": "Stranger Things Season 1 Complete",
            "season": 1
        });
        assert!(
            subdl_entry_title_score(&right_show, "Stranger Things")
                > subdl_entry_title_score(&wrong_show, "Stranger Things")
        );

        // Short movie titles (< 3 chars) still score properly
        let short_entry = serde_json::json!({
            "release_name": "It.2017.1080p.BluRay.Arabic",
        });
        assert_eq!(subdl_entry_title_score(&short_entry, "It"), 2);

        // Self-sync guard: NativeArabic chosen must never use itself as sync reference
        let native_cand = StreamCandidate {
            quality: "1080p".into(),
            server: "S1".into(),
            video_url: "https://example.com/v.m3u8".into(),
            referer: String::new(),
            origin: String::new(),
            is_hls: true,
            audio_url: String::new(),
            subtitle: RawSubtitleRef::NativeArabic("https://example.com/ar.vtt".into()),
            skip_times: String::new(),
        };
        assert!(find_reference_subtitle_source(&native_cand, std::slice::from_ref(&native_cand)).is_none());

        // Validation rejects untranslated English output for Arabic target
        let long_en = "Hello everyone, welcome back to the show today and let us begin.";
        assert!(validate_translation_output(long_en, long_en, "ar").is_err());
        assert!(validate_translation_output(long_en, "مرحباً بالجميع", "ar").is_ok());

        // Explicit episode match beats bare title number in multi-file ZIP
        let mut num_title_zip = Vec::new();
        {
            let mut zw = zip::ZipWriter::new(std::io::Cursor::new(&mut num_title_zip));
            let opts = zip::write::SimpleFileOptions::default();
            zw.start_file("86.E05.Arabic.srt", opts).unwrap();
            zw.write_all(b"1\n00:00:01,000 --> 00:00:02,000\nEp5\n")
                .unwrap();
            zw.start_file("86.E86.Arabic.srt", opts).unwrap();
            zw.write_all(b"1\n00:00:01,000 --> 00:00:02,000\nEp86\n")
                .unwrap();
            zw.finish().unwrap();
        }
        let (_, picked) = extract_sub_payload_for_season(&num_title_zip, None, Some(86)).unwrap();
        assert!(picked.contains("Ep86"), "got: {picked}");
    }
}
