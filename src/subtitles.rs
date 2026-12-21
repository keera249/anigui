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

fn env_or_compile_secret(name: &str, compile_val: Option<&str>) -> String {
    if let Ok(v) = std::env::var(name) {
        let trimmed = v.trim();
        if !trimmed.is_empty() {
            return trimmed.to_string();
        }
    }
    compile_val
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or("")
        .to_string()
}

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
            subdl_api_key: env_or_compile_secret("SUBDL_API_KEY", option_env!("SUBDL_API_KEY")),
            subsource_api_key: env_or_compile_secret(
                "SUBSOURCE_API_KEY",
                option_env!("SUBSOURCE_API_KEY"),
            ),
            opensubtitles_api_key: env_or_compile_secret(
                "OPENSUBTITLES_API_KEY",
                option_env!("OPENSUBTITLES_API_KEY"),
            ),
            opensubtitles_username: env_or_compile_secret(
                "OPENSUBTITLES_USERNAME",
                option_env!("OPENSUBTITLES_USERNAME"),
            ),
            opensubtitles_password: env_or_compile_secret(
                "OPENSUBTITLES_PASSWORD",
                option_env!("OPENSUBTITLES_PASSWORD"),
            ),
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
            let needs_sync = find_reference_subtitle_source(candidate, candidates).is_some()
                || can_audio_sync_candidate(candidate);
            if needs_sync {
                return (ResolvedSubtitle::None, true);
            }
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
        let needs_sync = find_reference_subtitle_source(candidate, candidates).is_some()
            || can_audio_sync_candidate(candidate);
        if needs_sync {
            return (ResolvedSubtitle::None, true);
        }
        return (
            ResolvedSubtitle::LocalExternalArabic {
                path: ext_path,
                provider,
                sync_note: None,
            },
            false,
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

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ParsedMediaTitle {
    pub base_title: String,
    pub season_number: Option<u32>,
    pub part_number: Option<u32>,
    pub is_final_season: bool,
    pub season_part_context: Option<String>,
}

struct ResolvedTitleMeta {
    clean_title: String,
    season: Option<u32>,
    part_number: Option<u32>,
    is_final_season: bool,
    season_part_context: Option<String>,
    ep_int: Option<u32>,
}

fn resolve_title_meta(anime_title: &str, ep_no: &str, media_kind: MediaKind) -> ResolvedTitleMeta {
    let parsed = parse_title_season_part(anime_title);
    let is_movie = media_kind == MediaKind::Movie;
    let (season, part_number, is_final_season, ep_int) = if is_movie {
        (None, None, false, None)
    } else if let Some((s, e)) = crate::cinema::parse_season_episode_token(ep_no) {
        (Some(s), None, false, Some(e))
    } else {
        (
            parsed.season_number,
            parsed.part_number,
            parsed.is_final_season,
            parse_episode_int(ep_no),
        )
    };
    ResolvedTitleMeta {
        clean_title: parsed.base_title,
        season,
        part_number,
        is_final_season,
        season_part_context: parsed.season_part_context,
        ep_int,
    }
}

fn external_sub_hash(anime_title: &str, ep_no: &str, media_kind: MediaKind) -> String {
    let meta = resolve_title_meta(anime_title, ep_no, media_kind);
    let season_str = match media_kind {
        MediaKind::Movie => "Movie".to_string(),
        MediaKind::Series | MediaKind::Anime => meta
            .season
            .map(|s| s.to_string())
            .unwrap_or_else(|| "None".to_string()),
    };
    let part_tag = if media_kind == MediaKind::Movie {
        "None".to_string()
    } else {
        match (meta.is_final_season, meta.part_number) {
            (true, Some(p)) => format!("FP{p}"),
            (true, None) => "F".to_string(),
            (false, Some(p)) => format!("P{p}"),
            (false, None) => "None".to_string(),
        }
    };
    let key = if part_tag == "None" {
        format!("{}|{}|{}", meta.clean_title, season_str, ep_no)
    } else {
        format!("{}|{}|{}|{}", meta.clean_title, season_str, part_tag, ep_no)
    };
    sha256_hex(key.as_bytes())[..24].to_string()
}

fn external_sub_stem(anime_title: &str, ep_no: &str, media_kind: MediaKind) -> String {
    format!("ext3_{}", external_sub_hash(anime_title, ep_no, media_kind))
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

fn sync_cache_key_for(
    chosen: &StreamCandidate,
    candidates: &[StreamCandidate],
) -> Option<String> {
    if let Some((ref_url, _, _)) = find_reference_subtitle_source(chosen, candidates) {
        return Some(sha256_hex(ref_url.as_bytes())[..12].to_string());
    }
    let aud_url = audio_sync_source_url(chosen);
    if can_audio_sync_candidate(chosen) && !aud_url.is_empty() {
        return Some(format!("aud_{}", &sha256_hex(aud_url.as_bytes())[..8]));
    }
    None
}

fn sync_stem_and_paths(
    ext_path: &Path,
    ref_hash: &str,
    cache_dir: &Path,
) -> (String, PathBuf, PathBuf) {
    let ext = ext_path
        .extension()
        .and_then(|e| e.to_str())
        .unwrap_or("srt");
    let raw_stem = ext_path
        .file_stem()
        .and_then(|s| s.to_str())
        .unwrap_or("ext_sub");
    let sync_stem = format!("{raw_stem}_sync3_{ref_hash}");
    let sync_path = cache_dir.join(format!("{sync_stem}.{ext}"));
    let meta_path = cache_dir.join(format!("{sync_stem}.syncmeta"));
    (sync_stem, sync_path, meta_path)
}

fn cached_synced_external(
    ext_path: &Path,
    chosen: &StreamCandidate,
    candidates: &[StreamCandidate],
    cache_dir: &Path,
) -> Option<(PathBuf, Option<String>)> {
    let ref_hash = sync_cache_key_for(chosen, candidates)?;
    let (_, sync_path, meta_path) = sync_stem_and_paths(ext_path, &ref_hash, cache_dir);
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
pub fn collect_title_aliases(anime: &AnimeSearchResult) -> Vec<String> {
    let mut out: Vec<String> = Vec::new();
    let mut seen: std::collections::HashSet<String> = std::collections::HashSet::new();
    for raw in [
        Some(anime.title.as_str()),
        anime.english_title.as_deref(),
        anime.romaji_title.as_deref(),
    ]
    .into_iter()
    .flatten()
    {
        let (clean, _) = parse_title_season(raw);
        let trimmed = clean.trim();
        if !trimmed.is_empty() && seen.insert(trimmed.to_ascii_lowercase()) {
            out.push(trimmed.to_string());
        }
    }
    out
}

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
        &[],
        ep_no,
        MediaKind::Anime,
        None,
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
    let tmdb = anime.tmdb_id.as_deref().filter(|s| !s.trim().is_empty());
    let aliases = collect_title_aliases(anime);
    resolve_subtitle_inner(
        &anime.title,
        &aliases,
        ep_no,
        anime.inferred_media_kind(),
        imdb.as_deref(),
        tmdb,
        mode,
        chosen_idx,
        candidates,
        settings,
    )
}

fn find_english_sub_source<'a>(
    chosen: &'a StreamCandidate,
    candidates: &'a [StreamCandidate],
) -> Option<(&'a str, &'a str, &'a str)> {
    if let RawSubtitleRef::AutoTranslateEnglish(ref u) = chosen.subtitle {
        return Some((u.as_str(), chosen.referer.as_str(), chosen.origin.as_str()));
    }
    for c in candidates {
        if let RawSubtitleRef::AutoTranslateEnglish(ref u) = c.subtitle {
            return Some((u.as_str(), c.referer.as_str(), c.origin.as_str()));
        }
    }
    None
}

fn format_sync_note(plan: &SyncPlan, prefix: &str) -> String {
    match plan {
        SyncPlan::Affine { scale, offset_ms } => {
            let secs = *offset_ms as f64 / 1000.0;
            if (*scale - 1.0).abs() >= 0.0005 {
                format!("{prefix} {secs:+.2}s, {scale:.4}x")
            } else {
                format!("{prefix} {secs:+.2}s")
            }
        }
        SyncPlan::Split {
            early_offset_ms,
            late_offset_ms,
            ..
        } => {
            let e_secs = *early_offset_ms as f64 / 1000.0;
            let l_secs = *late_offset_ms as f64 / 1000.0;
            format!("{prefix} {e_secs:+.2}s / {l_secs:+.2}s")
        }
        SyncPlan::Piecewise(segs) => {
            let first = segs.first().map(|s| s.1 as f64 / 1000.0).unwrap_or(0.0);
            format!("{prefix} ({} segments, {first:+.2}s)", segs.len())
        }
    }
}

fn apply_and_cache_sync_with_assessment(
    raw_path: &Path,
    ext: &str,
    ext_text: &str,
    ref_hash: &str,
    assessment: SyncAssessment,
    cache_dir: &Path,
) -> (PathBuf, Option<String>) {
    let (sync_stem, sync_path, meta_path) = sync_stem_and_paths(raw_path, ref_hash, cache_dir);
    let _ = sync_path;
    if let Some(plan) = assessment.plan {
        let note = format_sync_note(&plan, "Auto-synced");
        let shifted = apply_sync_plan_to_content(ext_text, ext, plan);
        if let Ok(saved) = save_subtitle_atomic(cache_dir, &sync_stem, ext, &shifted) {
            let _ = std::fs::write(&meta_path, &note);
            return (saved, Some(note));
        }
        return (raw_path.to_path_buf(), None);
    }
    if assessment.verified_match {
        let note = "Synced (0.00s)".to_string();
        if let Ok(saved) = save_subtitle_atomic(cache_dir, &sync_stem, ext, ext_text) {
            let _ = std::fs::write(&meta_path, &note);
            return (saved, Some(note));
        }
    }
    (raw_path.to_path_buf(), None)
}

#[allow(clippy::too_many_arguments)]
fn fetch_verified_external_sub_ar(
    anime_title: &str,
    title_aliases: &[String],
    ep_no: &str,
    media_kind: MediaKind,
    imdb_id: Option<&str>,
    tmdb_id: Option<&str>,
    ref_cues: &[SubCue],
    ref_hash: &str,
    cache_dir: &Path,
    keys: &SubtitleProviderKeys,
) -> Option<(PathBuf, String, Option<String>, bool)> {
    if !keys.has_any() || ref_cues.len() < 8 {
        return None;
    }
    let meta = resolve_title_meta(anime_title, ep_no, media_kind);
    let is_movie = media_kind == MediaKind::Movie;
    let stem = external_sub_stem(anime_title, ep_no, media_kind);

    struct DownloadedCandidate {
        ext: String,
        text: String,
        provider: &'static str,
        assessment: SyncAssessment,
    }

    let mut best: Option<DownloadedCandidate> = None;
    let score_key = |a: &SyncAssessment| -> (bool, i32, i32) {
        (
            a.verified_match,
            (a.hit_rate * 100.0).round() as i32,
            (a.snr * 100.0).round() as i32,
        )
    };
    let mut consider = |ext: String, text: String, provider: &'static str| -> bool {
        let ext_cues = extract_cues_ms(&text);
        let assessment = assess_sync(&ext_cues, ref_cues).unwrap_or_default();
        let is_strong =
            assessment.verified_match && assessment.hit_rate >= 0.34 && assessment.snr >= 1.70;
        let replace = match &best {
            None => true,
            Some(prev) => score_key(&assessment) > score_key(&prev.assessment),
        };
        if replace {
            best = Some(DownloadedCandidate {
                ext,
                text,
                provider,
                assessment,
            });
        }
        is_strong
    };

    let mut strong_found = false;
    if !keys.subdl_api_key.is_empty() {
        let entries = query_subdl_ranked(
            &meta.clean_title,
            title_aliases,
            meta.season,
            meta.part_number,
            meta.is_final_season,
            meta.season_part_context.as_deref(),
            meta.ep_int,
            is_movie,
            imdb_id,
            tmdb_id,
            &keys.subdl_api_key,
        );
        for (_, dl_url) in entries.into_iter().take(4) {
            if let Ok(raw) = http_get_bytes(&dl_url, &[], 12) {
                for (ext, text) in extract_sub_payload_candidates_for_season_part(
                    &raw,
                    meta.season,
                    meta.part_number,
                    meta.ep_int,
                    3,
                ) {
                    if consider(ext, text, "SubDL") {
                        strong_found = true;
                        break;
                    }
                }
                if strong_found {
                    break;
                }
            }
        }
    }

    if !strong_found && !keys.subsource_api_key.is_empty() {
        let hdrs = [
            ("X-API-Key", keys.subsource_api_key.as_str()),
            ("Accept", "application/json"),
        ];
        if let Ok(entries) = query_subsource_ranked(
            &meta.clean_title,
            title_aliases,
            meta.season,
            meta.part_number,
            meta.is_final_season,
            meta.ep_int,
            is_movie,
            imdb_id,
            &keys.subsource_api_key,
        ) {
            for (_, dl_url) in entries.into_iter().take(3) {
                if let Ok(raw) = http_get_bytes(&dl_url, &hdrs, 12) {
                    for (ext, text) in extract_sub_payload_candidates_for_season_part(
                        &raw,
                        meta.season,
                        meta.part_number,
                        meta.ep_int,
                        3,
                    ) {
                        if consider(ext, text, "SubSource") {
                            strong_found = true;
                            break;
                        }
                    }
                    if strong_found {
                        break;
                    }
                }
            }
        }
    }

    if !strong_found && !keys.opensubtitles_api_key.is_empty() {
        if let Ok(Some((ext, text))) = fetch_opensubtitles(
            &meta.clean_title,
            title_aliases,
            meta.season,
            meta.part_number,
            meta.is_final_season,
            meta.ep_int,
            is_movie,
            imdb_id,
            keys,
        ) {
            let _ = consider(ext, text, "OpenSubtitles");
        }
    }

    let picked = best?;
    let verified = picked.assessment.verified_match;
    let saved_raw = save_subtitle_atomic(cache_dir, &stem, &picked.ext, &picked.text).ok()?;
    let (final_path, note) = if verified {
        apply_and_cache_sync_with_assessment(
            &saved_raw,
            &picked.ext,
            &picked.text,
            ref_hash,
            picked.assessment,
            cache_dir,
        )
    } else {
        (saved_raw, None)
    };
    Some((final_path, picked.provider.to_string(), note, verified))
}

#[allow(clippy::too_many_arguments)]
fn resolve_subtitle_inner(
    anime_title: &str,
    title_aliases: &[String],
    ep_no: &str,
    media_kind: MediaKind,
    imdb_id: Option<&str>,
    tmdb_id: Option<&str>,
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
    let sub_ref = find_reference_subtitle_source(candidate, candidates);
    let ref_cues_and_hash = if settings.auto_sub_sync {
        sub_ref.and_then(|(ref_url, ref_ref, ref_orig)| {
            let text = fetch_subtitle_text_with_hls(ref_url, ref_ref, ref_orig, 12).ok()?;
            let cues = extract_cues_ms(&text);
            if cues.len() >= 8 {
                let hash = sha256_hex(ref_url.as_bytes())[..12].to_string();
                Some((cues, hash))
            } else {
                None
            }
        })
    } else {
        None
    };

    let mut external_api_queried = false;
    if let Some((ref ref_cues, ref ref_hash)) = ref_cues_and_hash {
        let mut unverified_fallback: Option<(PathBuf, String)> = None;
        if let Some((cached_path, cached_provider)) =
            cached_external_sub_path(anime_title, ep_no, media_kind, &cache_dir)
        {
            if let Some((sync_path, note)) =
                cached_synced_external(&cached_path, candidate, candidates, &cache_dir)
            {
                return ResolvedSubtitle::LocalExternalArabic {
                    path: sync_path,
                    provider: cached_provider,
                    sync_note: note,
                };
            }
            if let Ok(bytes) = std::fs::read(&cached_path) {
                let cached_text = decode_subtitle_bytes(&bytes);
                let ext = cached_path
                    .extension()
                    .and_then(|e| e.to_str())
                    .unwrap_or("srt");
                let ext_cues = extract_cues_ms(&cached_text);
                if let Some(assessment) = assess_sync(&ext_cues, ref_cues) {
                    if assessment.verified_match {
                        let (final_path, note) = apply_and_cache_sync_with_assessment(
                            &cached_path,
                            ext,
                            &cached_text,
                            ref_hash,
                            assessment,
                            &cache_dir,
                        );
                        return ResolvedSubtitle::LocalExternalArabic {
                            path: final_path,
                            provider: cached_provider,
                            sync_note: note,
                        };
                    }
                }
            }
            unverified_fallback = Some((cached_path, cached_provider));
        } else {
            external_api_queried = true;
            if let Some((path, provider, note, verified)) = fetch_verified_external_sub_ar(
                anime_title,
                title_aliases,
                ep_no,
                media_kind,
                imdb_id,
                tmdb_id,
                ref_cues,
                ref_hash,
                &cache_dir,
                &keys,
            ) {
                if verified {
                    return ResolvedSubtitle::LocalExternalArabic {
                        path,
                        provider,
                        sync_note: note,
                    };
                }
                unverified_fallback = Some((path, provider));
            }
        }

        // No external Arabic subtitle matched this video cut: auto-translate stream's 100%-synced English track!
        if let Some((en_url, en_ref, en_orig)) = find_english_sub_source(candidate, candidates) {
            if let Ok((path, cached)) =
                translate_sub_url_to_ar(en_url, en_ref, en_orig, &cache_dir)
            {
                return ResolvedSubtitle::LocalTranslatedArabic { path, cached };
            }
        }

        if let Some((path, provider)) = unverified_fallback {
            return ResolvedSubtitle::LocalExternalArabic {
                path,
                provider,
                sync_note: None,
            };
        }
    }

    if !external_api_queried {
        if let Ok(Some((path, provider))) = fetch_external_sub_ar_for_media_with_aliases(
            anime_title,
            title_aliases,
            ep_no,
            media_kind,
            imdb_id,
            tmdb_id,
            &cache_dir,
            &keys,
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
                provider,
                sync_note,
            };
        }
    }

    if let Some((en_url, en_ref, en_orig)) = find_english_sub_source(candidate, candidates) {
        if let Ok((path, cached)) = translate_sub_url_to_ar(en_url, en_ref, en_orig, &cache_dir) {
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

fn audio_sync_source_url(chosen: &StreamCandidate) -> &str {
    let aud = chosen.audio_url.trim();
    if !aud.is_empty() {
        aud
    } else {
        chosen.video_url.trim()
    }
}

fn can_audio_sync_candidate(chosen: &StreamCandidate) -> bool {
    !audio_sync_source_url(chosen).is_empty() && crate::http::which_binary("ffmpeg").is_some()
}

fn extract_audio_speech_cues(chosen: &StreamCandidate) -> Option<Vec<SubCue>> {
    use std::io::Read;
    use std::process::{Command, Stdio};
    let ffmpeg = crate::http::which_binary("ffmpeg")?;
    let url = audio_sync_source_url(chosen);
    if url.is_empty() {
        return None;
    }

    let mut cmd = Command::new(ffmpeg);
    cmd.arg("-hide_banner")
        .arg("-loglevel")
        .arg("error");
    if url.starts_with("http://") || url.starts_with("https://") {
        let mut hdrs = format!("User-Agent: {}\r\n", crate::models::DEFAULT_USER_AGENT);
        if !chosen.referer.is_empty() {
            hdrs.push_str(&format!("Referer: {}\r\n", chosen.referer));
        }
        if !chosen.origin.is_empty() {
            hdrs.push_str(&format!("Origin: {}\r\n", chosen.origin));
        }
        cmd.arg("-headers").arg(hdrs);
    }
    // Sample first 10 minutes at 2 kHz mono s16le for fast voice-activity detection
    cmd.args([
        "-t", "600",
        "-i", url,
        "-vn", "-sn", "-dn",
        "-ac", "1",
        "-ar", "2000",
        "-f", "s16le",
        "pipe:1",
    ])
    .stdout(Stdio::piped())
    .stderr(Stdio::null());

    let mut child = cmd.spawn().ok()?;
    let mut stdout = child.stdout.take()?;
    let reader_handle = thread::spawn(move || {
        let mut buf = Vec::with_capacity(2_400_000);
        let _ = stdout.by_ref().take(2_500_000).read_to_end(&mut buf);
        buf
    });

    let deadline = std::time::Instant::now() + Duration::from_secs(12);
    loop {
        match child.try_wait() {
            Ok(Some(_)) => break,
            Ok(None) if std::time::Instant::now() < deadline => {
                thread::sleep(Duration::from_millis(80));
            }
            _ => {
                let _ = child.kill();
                let _ = child.wait();
                break;
            }
        }
    }

    let pcm = reader_handle.join().ok()?;
    pcm_bytes_to_speech_cues(&pcm, 2000)
}

fn pcm_bytes_to_speech_cues(pcm: &[u8], sample_rate_hz: usize) -> Option<Vec<SubCue>> {
    let samples_per_bin = (sample_rate_hz / 20).max(1); // 50ms bins
    let bytes_per_bin = samples_per_bin * 2;
    if pcm.len() < bytes_per_bin * 40 {
        return None;
    }

    let mut energies: Vec<f64> = Vec::with_capacity(pcm.len() / bytes_per_bin);
    for chunk in pcm.chunks_exact(bytes_per_bin) {
        let mut sum_sq = 0.0_f64;
        for pair in chunk.chunks_exact(2) {
            let s = i16::from_le_bytes([pair[0], pair[1]]) as f64 / 32768.0;
            sum_sq += s * s;
        }
        energies.push((sum_sq / samples_per_bin as f64).sqrt());
    }
    if energies.len() < 40 {
        return None;
    }

    let mut sorted = energies.clone();
    sorted.sort_by(|a, b| a.partial_cmp(b).unwrap_or(std::cmp::Ordering::Equal));
    let noise_floor = sorted[sorted.len() / 5];
    let p75 = sorted[(sorted.len() * 3) / 4];
    if p75 <= noise_floor * 1.4 || p75 < 0.002 {
        return None;
    }
    let thresh = noise_floor + (p75 - noise_floor) * 0.45;

    let mut active: Vec<bool> = energies.iter().map(|&e| e >= thresh).collect();
    // Bridge brief speech pauses <= 200ms (4 bins)
    let mut i = 0;
    while i < active.len() {
        if active[i] {
            let mut gap_end = i + 1;
            while gap_end < active.len() && !active[gap_end] && (gap_end - i) <= 4 {
                gap_end += 1;
            }
            if gap_end < active.len() && active[gap_end] {
                for b in &mut active[i..gap_end] {
                    *b = true;
                }
            }
        }
        i += 1;
    }

    let mut cues = Vec::new();
    let mut start_bin: Option<usize> = None;
    for (idx, &on) in active.iter().enumerate() {
        match (start_bin, on) {
            (None, true) => start_bin = Some(idx),
            (Some(sb), false) => {
                let dur_bins = idx - sb;
                if dur_bins >= 4 && dur_bins <= 360 {
                    cues.push(SubCue {
                        start_ms: sb as i64 * 50,
                        end_ms: idx as i64 * 50,
                    });
                }
                start_bin = None;
            }
            _ => {}
        }
    }
    if let Some(sb) = start_bin {
        let dur_bins = active.len() - sb;
        if dur_bins >= 4 && dur_bins <= 360 {
            cues.push(SubCue {
                start_ms: sb as i64 * 50,
                end_ms: active.len() as i64 * 50,
            });
        }
    }
    if cues.len() >= 8 { Some(cues) } else { None }
}

fn maybe_auto_sync_external(
    ext_path: &Path,
    chosen: &StreamCandidate,
    candidates: &[StreamCandidate],
    cache_dir: &Path,
) -> (PathBuf, Option<String>) {
    let sub_ref = find_reference_subtitle_source(chosen, candidates);
    let Some(ref_hash) = sync_cache_key_for(chosen, candidates) else {
        return (ext_path.to_path_buf(), None);
    };

    let (_, sync_path, meta_path) = sync_stem_and_paths(ext_path, &ref_hash, cache_dir);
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
    let ext = ext_path
        .extension()
        .and_then(|e| e.to_str())
        .unwrap_or("srt");

    if let Some((ref_url, referer, origin)) = sub_ref {
        let Ok(ref_text) = fetch_subtitle_text_with_hls(ref_url, referer, origin, 12) else {
            return (ext_path.to_path_buf(), None);
        };
        let ext_cues = extract_cues_ms(&ext_text);
        let ref_cues = extract_cues_ms(&ref_text);
        let Some(assessment) = assess_sync(&ext_cues, &ref_cues) else {
            return (ext_path.to_path_buf(), None);
        };
        if assessment.verified_match {
            return apply_and_cache_sync_with_assessment(
                ext_path,
                ext,
                &ext_text,
                &ref_hash,
                assessment,
                cache_dir,
            );
        }
        return (ext_path.to_path_buf(), None);
    }

    let Some(speech_cues) = extract_audio_speech_cues(chosen) else {
        return (ext_path.to_path_buf(), None);
    };
    let max_speech_ms = speech_cues.last().map(|c| c.end_ms).unwrap_or(0);
    let ext_cues: Vec<SubCue> = extract_cues_ms(&ext_text)
        .into_iter()
        .filter(|c| c.start_ms <= max_speech_ms + 30_000)
        .collect();
    let Some(assessment) = assess_sync(&ext_cues, &speech_cues) else {
        return (ext_path.to_path_buf(), None);
    };
    if let Some(plan) = assessment.plan {
        let note = format_sync_note(&plan, "Audio-synced");
        let shifted = apply_sync_plan_to_content(&ext_text, ext, plan);
        let (sync_stem, _, meta_path) = sync_stem_and_paths(ext_path, &ref_hash, cache_dir);
        if let Ok(saved) = save_subtitle_atomic(cache_dir, &sync_stem, ext, &shifted) {
            let _ = std::fs::write(&meta_path, &note);
            return (saved, Some(note));
        }
    }
    (ext_path.to_path_buf(), None)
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

pub fn parse_title_season_part(title: &str) -> ParsedMediaTitle {
    static RE_EPS: OnceLock<Regex> = OnceLock::new();
    static RE_FINAL: OnceLock<Regex> = OnceLock::new();
    static RE_CHAPS: OnceLock<Regex> = OnceLock::new();
    static RE_S1: OnceLock<Regex> = OnceLock::new();
    static RE_S2: OnceLock<Regex> = OnceLock::new();
    static RE_S3: OnceLock<Regex> = OnceLock::new();
    static RE_P1: OnceLock<Regex> = OnceLock::new();
    static RE_P2: OnceLock<Regex> = OnceLock::new();

    let re_eps = RE_EPS.get_or_init(|| Regex::new(r"(?i)\s*\(\d+\s*episodes?\)\s*$").unwrap());
    let re_final = RE_FINAL.get_or_init(|| Regex::new(r"(?i)\b(?:The\s+)?Final\s+Season\b").unwrap());
    let re_chaps = RE_CHAPS.get_or_init(|| Regex::new(r"(?i)\bThe\s+Final\s+Chapters?\b").unwrap());
    let re_s1 = RE_S1.get_or_init(|| Regex::new(r"(?i)\bSeason\s+(\d+)\b").unwrap());
    let re_s2 =
        RE_S2.get_or_init(|| Regex::new(r"(?i)\b(\d+)(?:st|nd|rd|th)\s+Season\b").unwrap());
    let re_s3 = RE_S3.get_or_init(|| Regex::new(r"(?i)\bS(\d{1,2})\b").unwrap());
    let re_p1 = RE_P1
        .get_or_init(|| Regex::new(r"(?i)\b(?:Part|Pt\.?|Cour)\s*(\d+|III|II|IV|I)\b").unwrap());
    let re_p2 =
        RE_P2.get_or_init(|| Regex::new(r"(?i)\b(\d+)(?:st|nd|rd|th)\s+(?:Part|Cour)\b").unwrap());

    let mut clean = re_eps.replace(title, "").trim().to_string();
    let mut season = None;
    let mut part = None;
    let mut is_final_season = false;
    let mut ctx_tokens: Vec<String> = Vec::new();

    let trim_clean = |s: &str| -> String {
        s.trim_matches(|c: char| {
            c.is_whitespace() || c == ':' || c == '-' || c == '–' || c == '—'
        })
        .to_string()
    };

    if let Some(m) = re_final.find(&clean) {
        is_final_season = true;
        ctx_tokens.push(m.as_str().trim().to_string());
        clean = trim_clean(&format!("{}{}", &clean[..m.start()], &clean[m.end()..]));
    }
    if let Some(m) = re_chaps.find(&clean) {
        is_final_season = true;
        ctx_tokens.push(m.as_str().trim().to_string());
        clean = trim_clean(&format!("{}{}", &clean[..m.start()], &clean[m.end()..]));
    }

    for re in [re_s1, re_s2, re_s3] {
        if let Some(m) = re.captures(&clean) {
            if let Ok(num) = m[1].parse::<u32>() {
                season = Some(num);
                let full = m.get(0).unwrap();
                ctx_tokens.push(full.as_str().trim().to_string());
                clean = trim_clean(&format!("{}{}", &clean[..full.start()], &clean[full.end()..]));
                break;
            }
        }
    }

    if let Some(m) = re_p1.captures(&clean) {
        if let Some(p) = roman_part_to_u32(&m[1]) {
            part = Some(p);
            let full = m.get(0).unwrap();
            ctx_tokens.push(full.as_str().trim().to_string());
            clean = trim_clean(&format!("{}{}", &clean[..full.start()], &clean[full.end()..]));
        }
    } else if let Some(m) = re_p2.captures(&clean) {
        if let Ok(p) = m[1].parse::<u32>() {
            part = Some(p);
            let full = m.get(0).unwrap();
            ctx_tokens.push(full.as_str().trim().to_string());
            clean = trim_clean(&format!("{}{}", &clean[..full.start()], &clean[full.end()..]));
        }
    }

    clean = clean.split_whitespace().collect::<Vec<_>>().join(" ");
    let season_part_context = (!ctx_tokens.is_empty()).then(|| ctx_tokens.join(" "));
    ParsedMediaTitle {
        base_title: clean,
        season_number: season,
        part_number: part,
        is_final_season,
        season_part_context,
    }
}

pub fn parse_title_season(title: &str) -> (String, Option<u32>) {
    let p = parse_title_season_part(title);
    (p.base_title, p.season_number)
}

fn roman_part_to_u32(raw: &str) -> Option<u32> {
    match raw.trim().to_ascii_uppercase().as_str() {
        "I" | "1" => Some(1),
        "II" | "2" => Some(2),
        "III" | "3" => Some(3),
        "IV" | "4" => Some(4),
        other => other.parse::<u32>().ok(),
    }
}

pub fn extract_explicit_part(text: &str) -> Option<u32> {
    if text.trim().is_empty() {
        return None;
    }
    static RE_P1: OnceLock<Regex> = OnceLock::new();
    static RE_P2: OnceLock<Regex> = OnceLock::new();
    static RE_P3: OnceLock<Regex> = OnceLock::new();
    let re1 = RE_P1.get_or_init(|| {
        Regex::new(r"(?i)\b(?:Part|Pt\.?|Cour)[\s._-]*(\d{1,2}|III|II|IV|I)\b").unwrap()
    });
    if let Some(cap) = re1.captures(text) {
        if let Some(p) = cap.get(1).and_then(|m| roman_part_to_u32(m.as_str())) {
            return Some(p);
        }
    }
    let re2 = RE_P2
        .get_or_init(|| Regex::new(r"(?i)\b(\d{1,2})(?:st|nd|rd|th)[\s._-]+(?:Part|Cour)\b").unwrap());
    if let Some(cap) = re2.captures(text) {
        if let Ok(p) = cap[1].parse::<u32>() {
            return Some(p);
        }
    }
    let re3 = RE_P3.get_or_init(|| {
        Regex::new(r"(?i)(?:^|[\s._\-\[\(/])P(\d{1,2})(?:$|[\s._\-\]\)/])").unwrap()
    });
    if let Some(cap) = re3.captures(text) {
        if let Ok(p) = cap[1].parse::<u32>() {
            if (1..=4).contains(&p) {
                return Some(p);
            }
        }
    }
    None
}

fn is_final_season_text(text: &str) -> bool {
    static RE_FS: OnceLock<Regex> = OnceLock::new();
    let re = RE_FS.get_or_init(|| {
        Regex::new(
            r"(?i)\b(?:Final[\s._-]+Season|The[\s._-]+Final[\s._-]+Chapters?|Kanketsu[\s._-]*hen)\b",
        )
        .unwrap()
    });
    re.is_match(text)
}

fn is_complete_season_pack(text: &str, ep_from: Option<i64>, ep_to: Option<i64>) -> bool {
    let lower = text.to_ascii_lowercase();
    if lower.contains("complete")
        || lower.contains("batch")
        || lower.contains("full season")
        || lower.contains("season pack")
    {
        return true;
    }
    if let (Some(f), Some(t)) = (ep_from, ep_to) {
        if t >= f {
            if (t - f) >= 12 {
                return true;
            }
            if f <= 2 && t >= 18 {
                return true;
            }
        }
    }
    false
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
        Regex::new(r"(?i)\b(?:season[\s._-]*\d+|\d+(?:st|nd|rd|th)[\s._-]+season|(?:part|pt|cour|p)[\s._-]*(?:\d+|III|II|IV|I)|(?:1st|2nd|3rd|4th)[\s._-]+(?:part|cour)|s\d{1,2}(?:[^e0-9]|$)|2160p|1080p|720p|480p|360p|x26[45]|h\.?26[45]|(?:19|20)\d{2})\b")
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

fn extract_explicit_season_from_release(name: &str) -> Option<u32> {
    if name.trim().is_empty() {
        return None;
    }
    static RE_RES: OnceLock<Regex> = OnceLock::new();
    static RE_SEASON: OnceLock<Regex> = OnceLock::new();
    let re_res = RE_RES.get_or_init(|| {
        Regex::new(r"(?i)\b(?:480p|720p|1080p|2160p|x26[45])\b").unwrap()
    });
    let cleaned = re_res.replace_all(name, " ");
    let re = RE_SEASON.get_or_init(|| {
        Regex::new(
            r"(?i)(?:S(\d{1,2})\s*E\d{1,4}|\b(\d{1,2})x\d{1,4}\b|\bSeason[\s._-]*(\d{1,2})\b|\b(\d{1,2})(?:st|nd|rd|th)[\s._-]+Season\b|\bS(\d{1,2})\b)",
        )
        .unwrap()
    });
    let cap = re.captures(&cleaned)?;
    (1..=5)
        .find_map(|i| cap.get(i))
        .and_then(|m| m.as_str().parse::<u32>().ok())
}

fn extract_explicit_season_from_name(name: &str) -> Option<u32> {
    let base = Path::new(name)
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or(name);
    extract_explicit_season_from_release(base).or_else(|| extract_explicit_season_from_release(name))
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
    extract_sub_payload_for_season_part(raw, None, None, ep_int)
}

pub fn extract_sub_payload_for_season(
    raw: &[u8],
    season: Option<u32>,
    ep_int: Option<u32>,
) -> Option<(String, String)> {
    extract_sub_payload_for_season_part(raw, season, None, ep_int)
}

pub fn extract_sub_payload_for_season_part(
    raw: &[u8],
    season: Option<u32>,
    part_number: Option<u32>,
    ep_int: Option<u32>,
) -> Option<(String, String)> {
    extract_sub_payload_candidates_for_season_part(raw, season, part_number, ep_int, 1)
        .into_iter()
        .next()
}

fn extract_all_ep_ints_from_filename(name: &str) -> Vec<u32> {
    let base = Path::new(name)
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or(name);
    let cleaned = strip_season_and_tech_tokens(base);
    static RE_NUMS: OnceLock<Vec<Regex>> = OnceLock::new();
    let res = RE_NUMS.get_or_init(|| {
        vec![
            Regex::new(r"(?i)s\d{1,2}\s*e(\d{1,4})(?:[^0-9]|$)").unwrap(),
            Regex::new(r"(?i)\b\d{1,2}x(\d{1,4})(?:[^0-9]|$)").unwrap(),
            Regex::new(r"(?i)(?:^|[^a-zA-Z0-9])(?:ep?|episode)[\s._-]*(\d{1,4})(?:[^0-9]|$)").unwrap(),
            Regex::new(r"(?:^|[\s._\-\[\(])(\d{1,4})(?:v\d)?(?:[\s._\]\)\-]|$)").unwrap(),
        ]
    });
    let mut out = Vec::new();
    for re in res {
        for cap in re.captures_iter(&cleaned) {
            if let Some(n) = cap.get(1).and_then(|m| m.as_str().parse::<u32>().ok()) {
                if (1..=400).contains(&n) {
                    out.push(n);
                }
            }
        }
    }
    out
}

fn resolve_zip_candidate_targets(names: &[&str], ep: u32, part_number: Option<u32>) -> Vec<u32> {
    let mut out = vec![ep];
    let Some(part) = part_number.filter(|&p| p >= 2) else {
        return out;
    };
    let mut all_eps: Vec<u32> = names
        .iter()
        .flat_map(|n| extract_all_ep_ints_from_filename(n))
        .collect();
    all_eps.sort_unstable();
    all_eps.dedup();
    if let (Some(&min_ep), Some(&max_ep)) = (all_eps.first(), all_eps.last()) {
        if min_ep > 1 {
            let mapped = min_ep + ep - 1;
            if mapped <= max_ep && mapped != ep {
                out.push(mapped);
            }
        } else if part == 2 && (20..=30).contains(&max_ep) && max_ep >= ep + 10 {
            let mapped = (max_ep / 2) + ep;
            if mapped <= max_ep && mapped != ep {
                let has_explicit_part_ep = names.iter().any(|n| {
                    extract_explicit_part(n) == Some(part) && filename_matches_episode(n, Some(ep))
                });
                if !has_explicit_part_ep {
                    return vec![mapped, ep];
                }
                out.push(mapped);
            }
        }
    }
    out
}

pub fn extract_sub_payload_candidates_for_season_part(
    raw: &[u8],
    season: Option<u32>,
    part_number: Option<u32>,
    ep_int: Option<u32>,
    limit: usize,
) -> Vec<(String, String)> {
    let ext_rank = |ext: &str| -> u8 {
        match ext {
            ".ass" => 3,
            ".srt" => 2,
            ".vtt" => 1,
            _ => 0,
        }
    };

    if raw.starts_with(b"PK") {
        let Ok(mut archive) = zip::ZipArchive::new(Cursor::new(raw)) else {
            return Vec::new();
        };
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
            return Vec::new();
        }
        let part_allowed = |fname: &str| -> bool {
            let Some(p) = part_number else {
                return true;
            };
            match extract_explicit_part(fname) {
                Some(found) => found == p,
                None => true,
            }
        };
        let part_score = |fname: &str| -> i32 {
            let Some(p) = part_number else {
                return 0;
            };
            match extract_explicit_part(fname) {
                Some(found) if found == p => 2,
                Some(_) => -1,
                None => 0,
            }
        };

        let chosen_list: Vec<(usize, String, String)> = if let Some(ep) = ep_int {
            if candidates.len() == 1 {
                let only = candidates.remove(0);
                if filename_explicitly_other_episode(&only.1, Some(ep))
                    || filename_explicitly_other_season(&only.1, season)
                    || !part_allowed(&only.1)
                {
                    Vec::new()
                } else {
                    vec![only]
                }
            } else {
                let names_ref: Vec<&str> = candidates.iter().map(|c| c.1.as_str()).collect();
                let targets = resolve_zip_candidate_targets(&names_ref, ep, part_number);
                let mut found_hits: Vec<(usize, String, String)> = Vec::new();
                for target_ep in targets {
                    let mut hits: Vec<_> = candidates
                        .iter()
                        .filter(|(_, fname, _)| {
                            filename_matches_episode(fname, Some(target_ep))
                                && !filename_explicitly_other_season(fname, season)
                                && part_allowed(fname)
                        })
                        .cloned()
                        .collect();
                    if !hits.is_empty() {
                        hits.sort_by(|a, b| {
                            (target_ep == ep)
                                .cmp(&(target_ep == ep))
                                .then_with(|| part_score(&b.1).cmp(&part_score(&a.1)))
                                .then_with(|| {
                                    filename_matches_season(&b.1, season)
                                        .cmp(&filename_matches_season(&a.1, season))
                                })
                                .then_with(|| {
                                    filename_explicit_episode_match(&b.1, Some(target_ep))
                                        .cmp(&filename_explicit_episode_match(&a.1, Some(target_ep)))
                                })
                                .then_with(|| ext_rank(&b.2).cmp(&ext_rank(&a.2)))
                        });
                        found_hits = hits;
                        break;
                    }
                }
                found_hits
            }
        } else {
            let mut matched: Vec<_> = candidates
                .into_iter()
                .filter(|(_, fname, _)| !filename_explicitly_other_season(fname, season) && part_allowed(fname))
                .collect();
            matched.sort_by(|a, b| {
                filename_matches_season(&b.1, season)
                    .cmp(&filename_matches_season(&a.1, season))
                    .then_with(|| part_score(&b.1).cmp(&part_score(&a.1)))
                    .then_with(|| ext_rank(&b.2).cmp(&ext_rank(&a.2)))
            });
            matched
        };

        let mut out = Vec::new();
        for chosen in chosen_list.into_iter().take(limit.max(1)) {
            if let Ok(mut zf) = archive.by_index(chosen.0) {
                let mut bytes = Vec::new();
                if zf.read_to_end(&mut bytes).is_ok() {
                    let text = decode_subtitle_bytes(&bytes);
                    out.push((chosen.2.trim_start_matches('.').to_string(), text));
                }
            }
        }
        return out;
    }

    let text = decode_subtitle_bytes(raw);
    if text.trim().is_empty() {
        return Vec::new();
    }
    if text.contains("[Events]") && text.contains("Dialogue:") {
        return vec![("ass".to_string(), text)];
    }
    if text.trim_start().starts_with("WEBVTT") {
        return vec![("vtt".to_string(), text)];
    }
    if text.contains("-->") {
        return vec![("srt".to_string(), text)];
    }
    Vec::new()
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
    fetch_external_sub_ar_for_media_with_aliases(
        anime_title,
        &[],
        ep_no,
        media_kind,
        imdb_id,
        None,
        cache_dir,
        keys,
    )
}

#[allow(clippy::too_many_arguments)]
fn fetch_external_sub_ar_for_media_with_aliases(
    anime_title: &str,
    title_aliases: &[String],
    ep_no: &str,
    media_kind: MediaKind,
    imdb_id: Option<&str>,
    tmdb_id: Option<&str>,
    cache_dir: &Path,
    keys: &SubtitleProviderKeys,
) -> Result<Option<(PathBuf, String)>> {
    let meta = resolve_title_meta(anime_title, ep_no, media_kind);
    let is_movie = media_kind == MediaKind::Movie;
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
        if let Ok(Some((ext, text))) = fetch_subdl(
            &meta.clean_title,
            title_aliases,
            meta.season,
            meta.part_number,
            meta.is_final_season,
            meta.season_part_context.as_deref(),
            meta.ep_int,
            is_movie,
            imdb_id,
            tmdb_id,
            &keys.subdl_api_key,
        ) {
            let saved = save_subtitle_atomic(cache_dir, &stem, &ext, &text)?;
            return Ok(Some((saved, "SubDL".to_string())));
        }
    }

    if !keys.subsource_api_key.is_empty() {
        if let Ok(Some((ext, text))) = fetch_subsource(
            &meta.clean_title,
            title_aliases,
            meta.season,
            meta.part_number,
            meta.is_final_season,
            meta.ep_int,
            is_movie,
            imdb_id,
            &keys.subsource_api_key,
        ) {
            let saved = save_subtitle_atomic(cache_dir, &stem, &ext, &text)?;
            return Ok(Some((saved, "SubSource".to_string())));
        }
    }

    if !keys.opensubtitles_api_key.is_empty() {
        if let Ok(Some((ext, text))) = fetch_opensubtitles(
            &meta.clean_title,
            title_aliases,
            meta.season,
            meta.part_number,
            meta.is_final_season,
            meta.ep_int,
            is_movie,
            imdb_id,
            keys,
        ) {
            let saved = save_subtitle_atomic(cache_dir, &stem, &ext, &text)?;
            return Ok(Some((saved, "OpenSubtitles".to_string())));
        }
    }

    Ok(None)
}

fn subdl_entry_matches_episode(
    entry: &serde_json::Value,
    ep_int: Option<u32>,
    part_number: Option<u32>,
) -> (bool, bool) {
    let Some(ep) = ep_int else {
        return (true, false);
    };
    let ep_i64 = ep as i64;
    let ep_from = entry
        .get("episode_from")
        .and_then(|v| v.as_i64())
        .filter(|&v| v > 0);
    let ep_to = entry
        .get("episode_to")
        .and_then(|v| v.as_i64())
        .filter(|&v| v > 0);
    let ep_single = entry
        .get("episode")
        .and_then(|v| v.as_i64())
        .filter(|&v| v > 0);
    let rel = subdl_entry_release_text(entry);
    if let (Some(f), Some(t)) = (ep_from, ep_to) {
        if t >= f {
            if ep_i64 >= f && ep_i64 <= t && !filename_explicitly_other_episode(&rel, ep_int) {
                return (true, f == ep_i64 && t == ep_i64);
            }
            if part_number.is_some_and(|p| p >= 2) {
                if f > 1 && (f + ep_i64 - 1) >= f && (f + ep_i64 - 1) <= t {
                    return (true, false);
                }
                if f == 1 && t >= 20 && ep_i64 <= 15 {
                    return (true, false);
                }
            }
            return (false, false);
        }
    }
    if let Some(s) = ep_single {
        if s != ep_i64 {
            return (false, false);
        }
        return (true, true);
    }
    if filename_explicitly_other_episode(&rel, ep_int) {
        return (false, false);
    }
    (true, filename_matches_episode(&rel, ep_int))
}

fn streaming_release_score(rel: &str) -> i32 {
    let lower = rel.to_ascii_lowercase();
    if lower.is_empty() {
        return 0;
    }
    if lower.contains("cam")
        || lower.contains("hdcam")
        || lower.contains("hdts")
        || lower.contains("telesync")
        || lower.contains("workprint")
        || Regex::new(r"(?i)\b(?:ts|scr|screener)\b")
            .is_ok_and(|re| re.is_match(&lower))
    {
        return -6;
    }
    if lower.contains("web-dl")
        || lower.contains("webdl")
        || lower.contains("webrip")
        || lower.contains("web.dl")
        || lower.contains("nf.")
        || lower.contains(".nf.")
        || lower.contains("netflix")
        || lower.contains("amzn")
        || lower.contains("amazon")
        || lower.contains("dsnp")
        || lower.contains("atvp")
        || lower.contains("hmax")
        || lower.contains("pcok")
        || lower.contains("hulu")
        || lower.contains("subsplease")
        || lower.contains("erai-raws")
        || Regex::new(r"(?i)\bweb\b").is_ok_and(|re| re.is_match(&lower))
    {
        return 3;
    }
    if lower.contains("hdtv") || lower.contains("pdtv") || lower.contains("dvdrip") || lower.contains("tvrip") {
        return -2;
    }
    0
}

fn subdl_entry_release_text(entry: &serde_json::Value) -> String {
    entry
        .get("release_name")
        .or_else(|| entry.get("name"))
        .and_then(|v| v.as_str())
        .unwrap_or("")
        .to_string()
}

fn title_match_score_text(haystack: &str, title: &str) -> i32 {
    let hay = haystack.to_ascii_lowercase();
    if hay.is_empty() || title.trim().is_empty() {
        return 0;
    }
    let norm_hay: String = hay
        .chars()
        .map(|c| if c.is_ascii_alphanumeric() { c } else { ' ' })
        .collect();
    let hay_words: Vec<&str> = norm_hay.split_whitespace().collect();
    let all_words: Vec<String> = title
        .to_ascii_lowercase()
        .chars()
        .map(|c| if c.is_ascii_alphanumeric() { c } else { ' ' })
        .collect::<String>()
        .split_whitespace()
        .map(str::to_string)
        .collect();
    let mut words: Vec<String> = all_words.iter().filter(|w| w.len() >= 3).cloned().collect();
    if words.is_empty() {
        words = all_words;
    }
    if words.is_empty() {
        return 0;
    }
    let hits = words
        .iter()
        .filter(|w| hay_words.iter().any(|rw| *rw == w.as_str()))
        .count();
    if hits == words.len() {
        2
    } else if hits > 0 && (words.len() <= 2 || hits * 2 >= words.len()) {
        1
    } else {
        0
    }
}

fn subdl_entry_title_score(entry: &serde_json::Value, title: &str) -> i32 {
    let rel = subdl_entry_release_text(entry);
    title_match_score_text(&rel, title)
}

fn subdl_entry_title_score_with_aliases(
    entry: &serde_json::Value,
    show_name: &str,
    aliases: &[String],
) -> i32 {
    let rel = subdl_entry_release_text(entry);
    let combined = if show_name.is_empty() {
        rel
    } else {
        format!("{rel} {show_name}")
    };
    aliases
        .iter()
        .map(|a| title_match_score_text(&combined, a))
        .max()
        .unwrap_or(0)
}

fn subdl_entry_season_part_rank_strict(
    entry: &serde_json::Value,
    show_name: &str,
    season: Option<u32>,
    part_number: Option<u32>,
    is_final_season: bool,
    ep_int: Option<u32>,
    is_movie: bool,
) -> i32 {
    let rel = subdl_entry_release_text(entry);
    let combined = format!("{rel} {show_name}");
    let json_s = entry
        .get("season")
        .and_then(|v| v.as_u64())
        .map(|n| n as u32)
        .filter(|&n| n > 0);
    let text_s = extract_explicit_season_from_release(&rel)
        .or_else(|| extract_explicit_season_from_release(show_name))
        .filter(|&n| n > 0);

    let season_score = if let Some(want) = season {
        if let Some(s) = json_s {
            if s != want {
                return -1;
            }
        }
        if let Some(ns) = text_s {
            if ns != want {
                return -1;
            }
        }
        if json_s == Some(want) || text_s == Some(want) {
            30
        } else if want == 1 {
            10
        } else {
            0
        }
    } else if is_final_season {
        if json_s == Some(1) || text_s == Some(1) {
            return -1;
        }
        if is_final_season_text(&combined) {
            30
        } else if json_s.or(text_s).is_some_and(|s| s > 1) {
            20
        } else {
            0
        }
    } else {
        if !is_movie && ep_int.is_some_and(|e| e <= 26) {
            if json_s.is_some_and(|s| s > 1) || text_s.is_some_and(|s| s > 1) {
                return -1;
            }
        }
        0
    };

    let mut part_score = 0i32;
    if let Some(want_part) = part_number {
        let entry_part = extract_explicit_part(&rel).or_else(|| extract_explicit_part(show_name));
        if let Some(found_p) = entry_part {
            if found_p != want_part {
                return -1;
            }
        }
        let ep_from = entry.get("episode_from").and_then(|v| v.as_i64()).filter(|&v| v > 0);
        let ep_to = entry.get("episode_to").and_then(|v| v.as_i64()).filter(|&v| v > 0);
        let full_pack = is_complete_season_pack(&combined, ep_from, ep_to);
        part_score = if entry_part == Some(want_part) {
            30
        } else if full_pack {
            10
        } else if want_part == 1 {
            15
        } else {
            0
        };
    }

    season_score + part_score
}

#[allow(dead_code)]
fn subdl_entry_season_rank_strict(
    entry: &serde_json::Value,
    season: Option<u32>,
    ep_int: Option<u32>,
    is_movie: bool,
) -> i32 {
    subdl_entry_season_part_rank_strict(entry, "", season, None, false, ep_int, is_movie)
}

#[allow(dead_code)]
fn subdl_entry_season_rank(entry: &serde_json::Value, season: Option<u32>) -> i32 {
    subdl_entry_season_part_rank_strict(entry, "", season, None, false, None, false)
}

fn json_number_as_i64_scaled(val: Option<&serde_json::Value>, scale: f64) -> i64 {
    let Some(v) = val else {
        return 0;
    };
    if let Some(f) = v.as_f64() {
        (f * scale).round() as i64
    } else if let Some(s) = v.as_str() {
        s.trim()
            .parse::<f64>()
            .map(|f| (f * scale).round() as i64)
            .unwrap_or(0)
    } else {
        0
    }
}

fn subdl_popularity_key(entry: &serde_json::Value) -> (i64, i64, i64, bool) {
    let rating_x100 = json_number_as_i64_scaled(entry.get("rating").or_else(|| entry.get("score")), 100.0);
    let votes = json_number_as_i64_scaled(
        entry
            .get("votes")
            .or_else(|| entry.get("upvotes"))
            .or_else(|| entry.get("positive_votes"))
            .or_else(|| entry.get("likes")),
        1.0,
    );
    let downloads = json_number_as_i64_scaled(
        entry.get("downloads").or_else(|| entry.get("download_count")),
        1.0,
    );
    let non_hi = !entry.get("hi").and_then(|v| v.as_bool()).unwrap_or(false);
    (rating_x100, votes, downloads, non_hi)
}

fn subsource_popularity_key(entry: &serde_json::Value) -> (i64, i64, i64) {
    let (rating_net, good_votes) = match entry.get("rating") {
        Some(serde_json::Value::Object(map)) => {
            let g = json_number_as_i64_scaled(map.get("good").or_else(|| map.get("up")), 1.0);
            let b = json_number_as_i64_scaled(map.get("bad").or_else(|| map.get("down")), 1.0);
            (g - b, g)
        }
        other => (json_number_as_i64_scaled(other, 100.0), 0),
    };
    let downloads = json_number_as_i64_scaled(
        entry.get("downloads").or_else(|| entry.get("downloadCount")),
        1.0,
    );
    (rating_net, good_votes, downloads)
}

#[allow(clippy::too_many_arguments)]
fn query_subdl_ranked(
    title: &str,
    title_aliases: &[String],
    season: Option<u32>,
    part_number: Option<u32>,
    is_final_season: bool,
    season_part_context: Option<&str>,
    ep_int: Option<u32>,
    is_movie: bool,
    imdb_id: Option<&str>,
    tmdb_id: Option<&str>,
    api_key: &str,
) -> Vec<(String, String)> {
    let mut all_aliases: Vec<String> = Vec::new();
    let mut seen_a: std::collections::HashSet<String> = std::collections::HashSet::new();
    for cand in std::iter::once(title.to_string()).chain(title_aliases.iter().cloned()) {
        let clean = parse_title_season_part(&cand).base_title;
        let t = clean.trim();
        if !t.is_empty() && seen_a.insert(t.to_ascii_lowercase()) {
            all_aliases.push(t.to_string());
        }
    }
    if all_aliases.is_empty() && !title.trim().is_empty() {
        all_aliases.push(title.trim().to_string());
    }

    let tmdb_clean = tmdb_id.map(str::trim).filter(|s| !s.is_empty());

    let build_url = |q_name: &str,
                     with_season: bool,
                     include_tv: bool,
                     use_imdb: bool,
                     use_tmdb: bool,
                     with_ep: bool|
     -> String {
        let mut q = if use_imdb && imdb_id.is_some_and(|s| !s.is_empty()) {
            format!(
                "https://api.subdl.com/api/v1/subtitles?api_key={}&imdb_id={}&languages=AR&subs_per_page=30",
                url_enc(api_key),
                url_enc(imdb_id.unwrap_or_default())
            )
        } else if use_tmdb && tmdb_clean.is_some() {
            format!(
                "https://api.subdl.com/api/v1/subtitles?api_key={}&tmdb_id={}&languages=AR&subs_per_page=30",
                url_enc(api_key),
                url_enc(tmdb_clean.unwrap_or_default())
            )
        } else {
            format!(
                "https://api.subdl.com/api/v1/subtitles?api_key={}&film_name={}&languages=AR&subs_per_page=30",
                url_enc(api_key),
                url_enc(q_name)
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
        if !is_movie && with_ep {
            if let Some(ep) = ep_int {
                q.push_str(&format!("&episode_number={ep}"));
            }
        }
        q
    };

    let query_subs_and_results = |url: String| -> (Vec<serde_json::Value>, HashMap<i64, (String, String)>) {
        let Ok(bytes) = http_get_bytes(&url, &[], 12) else {
            return (Vec::new(), HashMap::new());
        };
        let Ok(v) = serde_json::from_slice::<serde_json::Value>(&bytes) else {
            return (Vec::new(), HashMap::new());
        };
        let subs = v
            .get("subtitles")
            .and_then(|a| a.as_array())
            .cloned()
            .unwrap_or_default();
        let mut res_map = HashMap::new();
        if let Some(res_arr) = v.get("results").and_then(|a| a.as_array()) {
            for r in res_arr {
                if let Some(sd_id) = r.get("sd_id").and_then(|x| x.as_i64()) {
                    let name = r.get("name").and_then(|x| x.as_str()).unwrap_or("").to_string();
                    let r_imdb = r.get("imdb_id").and_then(|x| x.as_str()).unwrap_or("").to_string();
                    res_map.insert(sd_id, (name, r_imdb));
                }
            }
        }
        (subs, res_map)
    };

    let use_imdb = imdb_id.is_some_and(|s| !s.is_empty());
    let use_tmdb = !use_imdb && tmdb_clean.is_some();
    let primary_q = all_aliases.first().map(String::as_str).unwrap_or(title);

    let filter_and_rank = |subs: Vec<serde_json::Value>, res_map: &HashMap<i64, (String, String)>| -> Vec<serde_json::Value> {
        let mut filtered: Vec<serde_json::Value> = subs
            .into_iter()
            .filter(|e| {
                if !subdl_entry_matches_episode(e, ep_int, part_number).0 {
                    return false;
                }
                let sd_id = e.get("sd_id").and_then(|x| x.as_i64());
                let (show_name, show_imdb) = sd_id
                    .and_then(|id| res_map.get(&id))
                    .map(|(n, im)| (n.as_str(), im.as_str()))
                    .unwrap_or(("", ""));
                if subdl_entry_season_part_rank_strict(
                    e,
                    show_name,
                    season,
                    part_number,
                    is_final_season,
                    ep_int,
                    is_movie,
                ) < 0
                {
                    return false;
                }
                let imdb_matched = imdb_id.is_some_and(|w| !w.is_empty() && show_imdb.eq_ignore_ascii_case(w));
                imdb_matched || subdl_entry_title_score_with_aliases(e, show_name, &all_aliases) > 0
            })
            .collect();

        filtered.sort_by_key(|e| {
            let rel = subdl_entry_release_text(e);
            let sd_id = e.get("sd_id").and_then(|x| x.as_i64());
            let show_name = sd_id
                .and_then(|id| res_map.get(&id))
                .map(|(n, _)| n.as_str())
                .unwrap_or("");
            let t_score = subdl_entry_title_score_with_aliases(e, show_name, &all_aliases);
            let s_rank = subdl_entry_season_part_rank_strict(
                e,
                show_name,
                season,
                part_number,
                is_final_season,
                ep_int,
                is_movie,
            );
            let ep_exact = subdl_entry_matches_episode(e, ep_int, part_number).1;
            let pop = subdl_popularity_key(e);
            let rel_score = streaming_release_score(&rel);
            std::cmp::Reverse((t_score, s_rank, ep_exact, pop, rel_score))
        });
        filtered
    };

    let mut merged_subs: Vec<serde_json::Value> = Vec::new();
    let mut merged_map: HashMap<i64, (String, String)> = HashMap::new();
    let mut seen_urls: std::collections::HashSet<String> = std::collections::HashSet::new();
    fn absorb_subdl(
        merged_subs: &mut Vec<serde_json::Value>,
        merged_map: &mut HashMap<i64, (String, String)>,
        seen_urls: &mut std::collections::HashSet<String>,
        pair: (Vec<serde_json::Value>, HashMap<i64, (String, String)>),
    ) {
        for (k, v) in pair.1 {
            merged_map.entry(k).or_insert(v);
        }
        for s in pair.0 {
            let key = s.get("url").and_then(|v| v.as_str()).unwrap_or("").to_string();
            if !key.is_empty() && seen_urls.insert(key) {
                merged_subs.push(s);
            }
        }
    }

    absorb_subdl(
        &mut merged_subs,
        &mut merged_map,
        &mut seen_urls,
        query_subs_and_results(build_url(primary_q, !is_movie, !is_movie, use_imdb, use_tmdb, true)),
    );
    if merged_subs.is_empty() && (use_imdb || use_tmdb) {
        absorb_subdl(
            &mut merged_subs,
            &mut merged_map,
            &mut seen_urls,
            query_subs_and_results(build_url(primary_q, !is_movie, !is_movie, false, false, true)),
        );
    }
    if !is_movie && (part_number.is_some_and(|p| p >= 2) || is_final_season) {
        absorb_subdl(
            &mut merged_subs,
            &mut merged_map,
            &mut seen_urls,
            query_subs_and_results(build_url(primary_q, season.is_some(), true, use_imdb, use_tmdb, false)),
        );
        if is_final_season && season.is_none() {
            let ctx_q = format!("{primary_q} {}", season_part_context.unwrap_or("Final Season"));
            absorb_subdl(
                &mut merged_subs,
                &mut merged_map,
                &mut seen_urls,
                query_subs_and_results(build_url(ctx_q.trim(), false, true, false, false, false)),
            );
        }
    }

    let mut ranked = filter_and_rank(merged_subs.clone(), &merged_map);
    if ranked.is_empty() && !is_movie && season.is_some() {
        absorb_subdl(
            &mut merged_subs,
            &mut merged_map,
            &mut seen_urls,
            query_subs_and_results(build_url(primary_q, false, true, false, false, true)),
        );
        ranked = filter_and_rank(merged_subs.clone(), &merged_map);
    }
    if ranked.is_empty() && !is_movie && season.is_none() {
        absorb_subdl(
            &mut merged_subs,
            &mut merged_map,
            &mut seen_urls,
            query_subs_and_results(build_url(primary_q, false, false, false, false, true)),
        );
        ranked = filter_and_rank(merged_subs.clone(), &merged_map);
    }
    if ranked.is_empty() {
        if let Some(alt_q) = all_aliases.get(1) {
            absorb_subdl(
                &mut merged_subs,
                &mut merged_map,
                &mut seen_urls,
                query_subs_and_results(build_url(alt_q, !is_movie, !is_movie, false, false, part_number.is_none_or(|p| p < 2))),
            );
            ranked = filter_and_rank(merged_subs, &merged_map);
        }
    }

    ranked
        .into_iter()
        .filter_map(|entry| {
            let rel = entry.get("url").and_then(|v| v.as_str()).filter(|s| !s.is_empty())?;
            let dl_url = if rel.starts_with("http") {
                rel.to_string()
            } else if rel.starts_with('/') {
                format!("https://dl.subdl.com{rel}")
            } else {
                format!("https://dl.subdl.com/{rel}")
            };
            let mut label = entry
                .get("release_name")
                .or_else(|| entry.get("name"))
                .and_then(|v| v.as_str())
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .unwrap_or("Arabic Subtitle")
                .to_string();
            if part_number.is_some() {
                let sd_id = entry.get("sd_id").and_then(|x| x.as_i64());
                let show_name = sd_id.and_then(|id| merged_map.get(&id)).map(|(n, _)| n.as_str()).unwrap_or("");
                let rel_text = format!("{} {} {show_name}", entry.get("release_name").and_then(|v| v.as_str()).unwrap_or(""), entry.get("name").and_then(|v| v.as_str()).unwrap_or(""));
                let ep_from = entry.get("episode_from").and_then(|v| v.as_i64()).filter(|&v| v > 0);
                let ep_to = entry.get("episode_to").and_then(|v| v.as_i64()).filter(|&v| v > 0);
                if extract_explicit_part(&rel_text).is_none()
                    && is_complete_season_pack(&rel_text, ep_from, ep_to)
                    && !label.to_ascii_lowercase().contains("pack")
                {
                    label.push_str(" · Full Season Pack");
                }
            }
            Some((label, dl_url))
        })
        .collect()
}

#[allow(clippy::too_many_arguments)]
fn fetch_subdl(
    title: &str,
    title_aliases: &[String],
    season: Option<u32>,
    part_number: Option<u32>,
    is_final_season: bool,
    season_part_context: Option<&str>,
    ep_int: Option<u32>,
    is_movie: bool,
    imdb_id: Option<&str>,
    tmdb_id: Option<&str>,
    api_key: &str,
) -> Result<Option<(String, String)>> {
    let entries = query_subdl_ranked(
        title,
        title_aliases,
        season,
        part_number,
        is_final_season,
        season_part_context,
        ep_int,
        is_movie,
        imdb_id,
        tmdb_id,
        api_key,
    );
    for (_, dl_url) in entries.into_iter().take(5) {
        if let Ok(raw) = http_get_bytes(&dl_url, &[], 12) {
            if let Some(extracted) =
                extract_sub_payload_for_season_part(&raw, season, part_number, ep_int)
            {
                return Ok(Some(extracted));
            }
        }
    }
    Ok(None)
}

#[allow(clippy::too_many_arguments)]
fn query_subsource_ranked(
    title: &str,
    title_aliases: &[String],
    season: Option<u32>,
    part_number: Option<u32>,
    is_final_season: bool,
    ep_int: Option<u32>,
    is_movie: bool,
    imdb_id: Option<&str>,
    api_key: &str,
) -> Result<Vec<(String, String)>> {
    let hdrs = [("X-API-Key", api_key), ("Accept", "application/json")];
    let mut all_aliases: Vec<String> = Vec::new();
    let mut seen_a: std::collections::HashSet<String> = std::collections::HashSet::new();
    for cand in std::iter::once(title.to_string()).chain(title_aliases.iter().cloned()) {
        let clean = parse_title_season_part(&cand).base_title;
        let t = clean.trim();
        if !t.is_empty() && seen_a.insert(t.to_ascii_lowercase()) {
            all_aliases.push(t.to_string());
        }
    }
    if all_aliases.is_empty() && !title.trim().is_empty() {
        all_aliases.push(title.trim().to_string());
    }

    let query_movies = |q_name: &str| -> Result<Vec<serde_json::Value>> {
        let search_url = format!(
            "https://api.subsource.net/api/v1/movies/search?searchType=text&q={}",
            url_enc(q_name)
        );
        let search_data: serde_json::Value =
            serde_json::from_slice(&http_get_bytes(&search_url, &hdrs, 12)?)?;
        Ok(search_data
            .get("data")
            .or_else(|| search_data.get("results"))
            .or_else(|| search_data.get("found"))
            .and_then(|v| v.as_array())
            .cloned()
            .unwrap_or_default())
    };

    let fold_alnum = |s: &str| -> String {
        s.chars()
            .filter(|c| c.is_ascii_alphanumeric())
            .map(|c| c.to_ascii_lowercase())
            .collect()
    };

    let rank_movies = |movies: &[serde_json::Value]| -> Vec<(i32, String)> {
        let mut ranked_movies: Vec<(i32, String)> = Vec::new();
        for m in movies {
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
                .unwrap_or("");
            let m_title_norm = fold_alnum(m_title);
            let m_type = m
                .get("type")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_ascii_lowercase();
            let mut score = 0i32;
            let mut imdb_matched = false;
            if let Some(want_imdb) = imdb_id.filter(|s| !s.is_empty()) {
                let m_imdb = m
                    .get("imdbId")
                    .or_else(|| m.get("imdb_id"))
                    .and_then(|v| v.as_str())
                    .unwrap_or("");
                if m_imdb.eq_ignore_ascii_case(want_imdb) {
                    score += 15;
                    imdb_matched = true;
                }
            }
            let best_alias_score = all_aliases
                .iter()
                .map(|alias| {
                    let norm_target = fold_alnum(alias);
                    if !m_title_norm.is_empty() && !norm_target.is_empty() && m_title_norm == norm_target {
                        10
                    } else if !m_title_norm.is_empty()
                        && !norm_target.is_empty()
                        && (m_title_norm.contains(&norm_target) || norm_target.contains(&m_title_norm))
                    {
                        5
                    } else {
                        title_match_score_text(m_title, alias) * 2
                    }
                })
                .max()
                .unwrap_or(0);
            if !imdb_matched && best_alias_score == 0 {
                continue;
            }
            score += best_alias_score;

            if is_movie && m_type == "movie" {
                score += 5;
            } else if !is_movie && matches!(m_type.as_str(), "tvseries" | "tv" | "series" | "anime") {
                score += 5;
                let ms = m.get("season").and_then(|v| v.as_u64()).map(|n| n as u32).filter(|&n| n > 0);
                let ts = extract_explicit_season_from_release(m_title);
                if let Some(want_s) = season {
                    if let Some(eff) = ms.or(ts) {
                        if eff == want_s {
                            score += 12;
                        } else {
                            continue;
                        }
                    }
                } else if is_final_season {
                    if ms == Some(1) || ts == Some(1) {
                        continue;
                    }
                    if is_final_season_text(m_title) {
                        score += 12;
                    }
                }
                if let Some(want_p) = part_number {
                    if let Some(mp) = extract_explicit_part(m_title) {
                        if mp != want_p {
                            continue;
                        }
                        score += 10;
                    }
                }
            }
            ranked_movies.push((score, id_str));
        }
        ranked_movies.sort_by(|a, b| b.0.cmp(&a.0));
        ranked_movies
    };

    let query_sub_list = |url: String| -> Vec<serde_json::Value> {
        let Ok(bytes) = http_get_bytes(&url, &hdrs, 12) else {
            return Vec::new();
        };
        serde_json::from_slice::<serde_json::Value>(&bytes)
            .ok()
            .and_then(|v| {
                v.get("data")
                    .or_else(|| v.get("subtitles"))
                    .or_else(|| v.get("subs"))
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

    let subsource_rank = |rn: &str| -> i32 {
        let text_s = extract_explicit_season_from_release(rn);
        let mut score = 0i32;
        if let Some(want_s) = season {
            if let Some(ts) = text_s {
                if ts != want_s {
                    return -1;
                }
                score += 20;
            } else if want_s == 1 {
                score += 8;
            }
        } else if is_final_season {
            if text_s == Some(1) {
                return -1;
            }
            if is_final_season_text(rn) {
                score += 20;
            } else if text_s.is_some_and(|s| s > 1) {
                score += 12;
            }
        } else if !is_movie && ep_int.is_some_and(|e| e <= 26) && text_s.is_some_and(|s| s > 1) {
            return -1;
        }
        if let Some(want_p) = part_number {
            let entry_p = extract_explicit_part(rn);
            if let Some(ep_p) = entry_p {
                if ep_p != want_p {
                    return -1;
                }
                score += 25;
            } else if is_complete_season_pack(rn, None, None) {
                score += 8;
            } else if want_p == 1 {
                score += 12;
            }
        }
        score
    };

    let search_for_movies = |ranked_movies: Vec<(i32, String)>| -> Vec<(String, String)> {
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

            subs.retain(|s| {
                let rel = format!(
                    "{} {}",
                    entry_rel(s),
                    s.get("commentary").and_then(|v| v.as_str()).unwrap_or("")
                );
                if subsource_rank(&rel) < 0 {
                    return false;
                }
                if ep_int.is_none() {
                    return true;
                }
                let looks_like_pack = is_complete_season_pack(&rel, None, None)
                    || part_number.is_some_and(|p| p >= 2);
                looks_like_pack || !filename_explicitly_other_episode(&rel, ep_int)
            });

            subs.sort_by_key(|s| {
                let rel = entry_rel(s);
                let sp = subsource_rank(&rel);
                std::cmp::Reverse((
                    sp,
                    ep_int.is_some() && filename_explicit_episode_match(&rel, ep_int),
                    ep_int.is_some() && filename_matches_episode(&rel, ep_int),
                    subsource_popularity_key(s),
                    streaming_release_score(&rel),
                ))
            });

            let mapped: Vec<(String, String)> = subs
                .into_iter()
                .filter_map(|entry| {
                    let sid = entry
                        .get("subtitleId")
                        .or_else(|| entry.get("id"))
                        .map(|v| v.to_string().trim_matches('"').to_string())
                        .filter(|s| !s.is_empty() && s != "null")?;
                    let label = entry_rel(&entry);
                    let mut clean_lbl = if label.trim().is_empty() {
                        format!("SubSource #{sid}")
                    } else {
                        label.clone()
                    };
                    if part_number.is_some()
                        && extract_explicit_part(&label).is_none()
                        && is_complete_season_pack(&label, None, None)
                        && !clean_lbl.to_ascii_lowercase().contains("pack")
                    {
                        clean_lbl.push_str(" · Full Season Pack");
                    }
                    Some((
                        clean_lbl,
                        format!("https://api.subsource.net/api/v1/subtitles/{sid}/download"),
                    ))
                })
                .collect();
            if !mapped.is_empty() {
                return mapped;
            }
        }
        Vec::new()
    };

    let primary_q = all_aliases.first().map(String::as_str).unwrap_or(title);
    let movies = query_movies(primary_q).unwrap_or_default();
    let ranked = rank_movies(&movies);
    let mapped = search_for_movies(ranked);
    if !mapped.is_empty() {
        return Ok(mapped);
    }

    if let Some(alt_q) = all_aliases.get(1) {
        if let Ok(alt_movies) = query_movies(alt_q) {
            let alt_ranked = rank_movies(&alt_movies);
            let alt_mapped = search_for_movies(alt_ranked);
            if !alt_mapped.is_empty() {
                return Ok(alt_mapped);
            }
        }
    }
    Ok(Vec::new())
}

#[allow(clippy::too_many_arguments)]
fn fetch_subsource(
    title: &str,
    title_aliases: &[String],
    season: Option<u32>,
    part_number: Option<u32>,
    is_final_season: bool,
    ep_int: Option<u32>,
    is_movie: bool,
    imdb_id: Option<&str>,
    api_key: &str,
) -> Result<Option<(String, String)>> {
    let hdrs = [("X-API-Key", api_key), ("Accept", "application/json")];
    let entries = query_subsource_ranked(
        title,
        title_aliases,
        season,
        part_number,
        is_final_season,
        ep_int,
        is_movie,
        imdb_id,
        api_key,
    )?;
    for (_, dl_url) in entries.into_iter().take(5) {
        if let Ok(raw) = http_get_bytes(&dl_url, &hdrs, 12) {
            if let Some(extracted) =
                extract_sub_payload_for_season_part(&raw, season, part_number, ep_int)
            {
                return Ok(Some(extracted));
            }
        }
    }
    Ok(None)
}

#[allow(clippy::too_many_arguments)]
fn fetch_opensubtitles(
    title: &str,
    title_aliases: &[String],
    season: Option<u32>,
    part_number: Option<u32>,
    is_final_season: bool,
    ep_int: Option<u32>,
    is_movie: bool,
    imdb_id: Option<&str>,
    keys: &SubtitleProviderKeys,
) -> Result<Option<(String, String)>> {
    let mut all_aliases: Vec<String> = Vec::new();
    let mut seen_a: std::collections::HashSet<String> = std::collections::HashSet::new();
    for cand in std::iter::once(title.to_string()).chain(title_aliases.iter().cloned()) {
        let clean = parse_title_season_part(&cand).base_title;
        let t = clean.trim();
        if !t.is_empty() && seen_a.insert(t.to_ascii_lowercase()) {
            all_aliases.push(t.to_string());
        }
    }
    if all_aliases.is_empty() && !title.trim().is_empty() {
        all_aliases.push(title.trim().to_string());
    }

    let hdrs = [
        ("Api-Key", keys.opensubtitles_api_key.as_str()),
        ("User-Agent", USER_AGENT_AR),
        ("Accept", "application/json"),
    ];
    let imdb_digits = imdb_id
        .map(|s| s.trim().trim_start_matches("tt"))
        .filter(|s| !s.is_empty() && s.chars().all(|c| c.is_ascii_digit()));
    let build_url = |q_name: &str, with_season: bool, use_imdb: bool| -> String {
        let mut u = if use_imdb && imdb_digits.is_some() {
            format!(
                "https://api.opensubtitles.com/api/v1/subtitles?imdb_id={}&languages=ar",
                imdb_digits.unwrap_or_default()
            )
        } else {
            format!(
                "https://api.opensubtitles.com/api/v1/subtitles?query={}&languages=ar",
                url_enc(q_name)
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

    let primary_q = all_aliases.first().map(String::as_str).unwrap_or(title);
    let mut results = query_os(build_url(primary_q, !is_movie, imdb_digits.is_some()));
    if results.is_empty() && imdb_digits.is_some() {
        results = query_os(build_url(primary_q, !is_movie, false));
    }
    if results.is_empty() && !is_movie && season.is_some() {
        results = query_os(build_url(primary_q, false, false));
    }

    let filter_os = |items: Vec<serde_json::Value>| -> Vec<serde_json::Value> {
        let mut out: Vec<serde_json::Value> = items
            .into_iter()
            .filter(|item| {
                let attrs = item.get("attributes");
                let rel = attrs
                    .and_then(|a| a.get("release"))
                    .and_then(|v| v.as_str())
                    .unwrap_or("");
                let feat = attrs.and_then(|a| a.get("feature_details"));
                let feat_title = feat
                    .and_then(|f| f.get("title").or_else(|| f.get("movie_name")))
                    .and_then(|v| v.as_str())
                    .unwrap_or("");
                let combined = format!("{rel} {feat_title}");
                if imdb_digits.is_none() {
                    let t_score = all_aliases
                        .iter()
                        .map(|a| title_match_score_text(&combined, a))
                        .max()
                        .unwrap_or(0);
                    if t_score == 0 {
                        return false;
                    }
                }
                let feat_s = feat
                    .and_then(|f| f.get("season_number"))
                    .and_then(|v| v.as_u64())
                    .map(|n| n as u32)
                    .filter(|&n| n > 0);
                let text_s = extract_explicit_season_from_release(&combined);
                if let Some(want_s) = season {
                    if let Some(fs) = feat_s {
                        if fs != want_s {
                            return false;
                        }
                    }
                    if let Some(ts) = text_s {
                        if ts != want_s {
                            return false;
                        }
                    }
                } else if is_final_season {
                    if feat_s == Some(1) || text_s == Some(1) {
                        return false;
                    }
                } else if !is_movie && ep_int.is_some_and(|e| e <= 26) {
                    if feat_s.or(text_s).is_some_and(|s| s > 1) {
                        return false;
                    }
                }
                if let Some(want_p) = part_number {
                    if let Some(ep_p) = extract_explicit_part(&combined) {
                        if ep_p != want_p {
                            return false;
                        }
                    }
                }
                if let Some(ep) = ep_int {
                    let feat_ep = feat
                        .and_then(|f| f.get("episode_number"))
                        .and_then(|v| v.as_u64());
                    if let Some(fe) = feat_ep {
                        if fe != ep as u64 {
                            return false;
                        }
                    } else if filename_explicitly_other_episode(rel, ep_int) {
                        return false;
                    }
                }
                true
            })
            .collect();

        out.sort_by_key(|item| {
            let attrs = item.get("attributes");
            let feat = attrs.and_then(|a| a.get("feature_details"));
            let rel = attrs
                .and_then(|a| a.get("release"))
                .and_then(|v| v.as_str())
                .unwrap_or("");
            let feat_title = feat
                .and_then(|f| f.get("title").or_else(|| f.get("movie_name")))
                .and_then(|v| v.as_str())
                .unwrap_or("");
            let combined = format!("{rel} {feat_title}");
            let t_score = all_aliases
                .iter()
                .map(|a| title_match_score_text(&combined, a))
                .max()
                .unwrap_or(0);
            let season_exact = season.is_some_and(|s| {
                feat.and_then(|f| f.get("season_number"))
                    .and_then(|v| v.as_u64())
                    == Some(s as u64)
                    || extract_explicit_season_from_release(&combined) == Some(s)
            }) || (is_final_season && is_final_season_text(&combined));
            let part_exact = part_number.is_some_and(|p| extract_explicit_part(&combined) == Some(p));
            let ep_exact = ep_int.is_some_and(|ep| {
                feat.and_then(|f| f.get("episode_number"))
                    .and_then(|v| v.as_u64())
                    == Some(ep as u64)
                    || filename_explicit_episode_match(rel, Some(ep))
            });
            let from_trusted = attrs
                .and_then(|a| a.get("from_trusted"))
                .and_then(|v| v.as_bool())
                .unwrap_or(false);
            let rating_x100 = json_number_as_i64_scaled(attrs.and_then(|a| a.get("ratings")), 100.0);
            let votes = json_number_as_i64_scaled(attrs.and_then(|a| a.get("votes")), 1.0);
            let downloads = json_number_as_i64_scaled(attrs.and_then(|a| a.get("download_count")), 1.0);
            std::cmp::Reverse((
                t_score,
                season_exact,
                part_exact,
                ep_exact,
                from_trusted,
                rating_x100,
                votes,
                downloads,
                streaming_release_score(rel),
            ))
        });
        out
    };

    results = filter_os(results);
    if results.is_empty() {
        if let Some(alt_q) = all_aliases.get(1) {
            results = filter_os(query_os(build_url(alt_q, !is_movie, false)));
        }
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
            if let Some(extracted) =
                extract_sub_payload_for_season_part(&raw, season, part_number, ep_int)
            {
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
    let tmdb_id = anime.tmdb_id.as_deref().filter(|s| !s.trim().is_empty());
    let meta = resolve_title_meta(&anime.title, ep_no, media_kind);
    let is_movie = media_kind == MediaKind::Movie;
    let keys = SubtitleProviderKeys::load_merged(settings);
    let aliases = collect_title_aliases(anime);

    let (subdl_res, subsource_res) = std::thread::scope(|scope| {
        let h_dl = (!keys.subdl_api_key.is_empty()).then(|| {
            scope.spawn(|| {
                query_subdl_ranked(
                    &meta.clean_title,
                    &aliases,
                    meta.season,
                    meta.part_number,
                    meta.is_final_season,
                    meta.season_part_context.as_deref(),
                    meta.ep_int,
                    is_movie,
                    imdb_id.as_deref(),
                    tmdb_id,
                    &keys.subdl_api_key,
                )
            })
        });
        let h_ss = (!keys.subsource_api_key.is_empty()).then(|| {
            scope.spawn(|| {
                query_subsource_ranked(
                    &meta.clean_title,
                    &aliases,
                    meta.season,
                    meta.part_number,
                    meta.is_final_season,
                    meta.ep_int,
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
    let hash = external_sub_hash(&anime.title, ep_no, anime.inferred_media_kind());
    let new_prefix = format!("ext3_{hash}");
    let legacy_prefix = format!("ext_{hash}");
    if let Ok(entries) = std::fs::read_dir(&cache_dir) {
        for entry in entries.flatten() {
            let fname = entry.file_name().to_string_lossy().into_owned();
            if fname.starts_with(&new_prefix) || fname.starts_with(&legacy_prefix) {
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
    let meta = resolve_title_meta(&anime.title, ep_no, media_kind);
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
            let (ext, text) = extract_sub_payload_for_season_part(
                &raw,
                meta.season,
                meta.part_number,
                meta.ep_int,
            )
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
            if keys.subsource_api_key.is_empty() {
                bail!("SubSource API key is not configured");
            }
            let hdrs = [
                ("X-API-Key", keys.subsource_api_key.as_str()),
                ("Accept", "application/json"),
            ];
            let raw = http_get_bytes(dl_url, &hdrs, 15)?;
            let (ext, text) = extract_sub_payload_for_season_part(
                &raw,
                meta.season,
                meta.part_number,
                meta.ep_int,
            )
            .ok_or_else(|| anyhow::anyhow!("No matching subtitle inside SubSource archive"))?;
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
            let (en_ref, en_orig) = candidates
                .iter()
                .find(|c| matches!(&c.subtitle, RawSubtitleRef::AutoTranslateEnglish(u) if u == url))
                .map(|c| (c.referer.as_str(), c.origin.as_str()))
                .unwrap_or((candidate.referer.as_str(), candidate.origin.as_str()));
            let (path, cached) = translate_sub_url_to_ar(url, en_ref, en_orig, &cache_dir)?;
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

fn is_sdh_only_cue_text(body: &str) -> bool {
    static RE_TAGS: OnceLock<Regex> = OnceLock::new();
    static RE_BRACKETS: OnceLock<Regex> = OnceLock::new();
    let re_tags = RE_TAGS.get_or_init(|| Regex::new(r"<[^>]+>|\{[^}]*\}").unwrap());
    let re_brackets = RE_BRACKETS
        .get_or_init(|| Regex::new(r"\[[^\]]*\]|\([^)]*\)|♪[^♪]*♪|♪").unwrap());

    let no_tags = re_tags.replace_all(body, "");
    let no_sdh = re_brackets.replace_all(&no_tags, "");
    let has_speech_char = no_sdh.chars().any(|c| {
        !c.is_whitespace() && !matches!(c, '-' | ':' | '.' | ',' | '!' | '?' | '"' | '\'' | '~' | '*' | '#' | '_')
    });
    !has_speech_char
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
            if (e - s) >= 180 && !is_non_dialogue_ass_style(parts[3], parts[8], parts[9]) {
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

    let lines: Vec<&str> = normalized.lines().collect();
    let mut all_cues = Vec::new();
    let mut filtered_cues = Vec::new();
    let mut idx = 0usize;
    while idx < lines.len() {
        let Some((lhs, rhs)) = lines[idx].split_once("-->") else {
            idx += 1;
            continue;
        };
        let (Some(s), Some(e)) = (parse_timestamp_ms(lhs), parse_timestamp_ms(rhs)) else {
            idx += 1;
            continue;
        };
        idx += 1;
        let mut body = String::new();
        while idx < lines.len() {
            let ln = lines[idx].trim();
            if ln.is_empty() || is_cue_timing_line(lines[idx]) {
                break;
            }
            if !body.is_empty() {
                body.push(' ');
            }
            body.push_str(ln);
            idx += 1;
        }
        if e > s && (e - s) <= 20_000 {
            let cue = SubCue {
                start_ms: s,
                end_ms: e,
            };
            all_cues.push(cue);
            if (e - s) >= 180 && !is_sdh_only_cue_text(&body) {
                filtered_cues.push(cue);
            }
        }
    }
    let chosen = if filtered_cues.len() >= 8 {
        filtered_cues
    } else {
        all_cues
    };
    dedupe_cues_for_sync(chosen)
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
        // Tight onset kernel within ±150ms (3 bins of 50ms) so 0.4s-0.7s offsets score clearly above 0
        let o_lo = s_bin.saturating_sub(3);
        let o_hi = (s_bin + 3).min(len - 1);
        for b in o_lo..=o_hi {
            let dist = s_bin.abs_diff(b) as f32;
            let w = (4.0 - dist * 1.0).max(0.0);
            onset[b] = onset[b].max(w);
        }
    }
    RefGrids { onset, body }
}

fn score_cues_with_hits(
    cues: &[SubCue],
    grids: &RefGrids,
    bin_ms: i64,
    scale: f64,
    offset_ms: i64,
) -> (f32, usize) {
    let mut total = 0.0_f32;
    let mut onset_hits = 0usize;
    let n = grids.onset.len() as i64;
    for c in cues {
        let s = (c.start_ms as f64 * scale).round() as i64 + offset_ms;
        let e = (c.end_ms as f64 * scale).round() as i64 + offset_ms;
        let sb = s / bin_ms;
        if sb >= 0 && sb < n {
            let ov = grids.onset[sb as usize];
            if ov > 0.0 {
                onset_hits += 1;
                total += ov;
            }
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
    (total, onset_hits)
}

fn bg_floor(median_bg: f32, cue_count: usize) -> f32 {
    median_bg.max(cue_count as f32 * 0.25)
}

fn best_offset_in_range(
    cues: &[SubCue],
    grids: &RefGrids,
    bin_ms: i64,
    min_ms: i64,
    max_ms: i64,
) -> (i64, f32, usize, f32) {
    let mut coarse: Vec<(i64, f32, usize)> = Vec::new();
    let mut non_zero: Vec<f32> = Vec::new();
    let mut off = min_ms;
    while off <= max_ms {
        let (sc, hits) = score_cues_with_hits(cues, grids, bin_ms, 1.0, off);
        coarse.push((off, sc, hits));
        if sc > 0.0 {
            non_zero.push(sc);
        }
        off += 100;
    }
    let median_bg = if non_zero.len() >= 8 {
        non_zero.sort_by(|a, b| a.partial_cmp(b).unwrap_or(std::cmp::Ordering::Equal));
        non_zero[non_zero.len() / 2]
    } else {
        0.0
    };
    coarse.sort_by(|a, b| b.1.partial_cmp(&a.1).unwrap_or(std::cmp::Ordering::Equal));

    // Non-maximum suppression so we refine distinct peaks rather than adjacent bins of one plateau
    let mut distinct_peaks: Vec<i64> = Vec::new();
    for &(cand_off, _, _) in &coarse {
        if distinct_peaks.iter().all(|p| (p - cand_off).abs() >= 800) {
            distinct_peaks.push(cand_off);
            if distinct_peaks.len() >= 6 {
                break;
            }
        }
    }

    let mut best_off = 0_i64;
    let mut best_score = -1.0_f32;
    let mut best_hits = 0usize;
    let fine_step = (bin_ms / 2).max(25);
    for peak in distinct_peaks {
        let lo = (peak - 250).max(min_ms);
        let hi = (peak + 250).min(max_ms);
        let mut cur = lo;
        while cur <= hi {
            let (sc, hits) = score_cues_with_hits(cues, grids, bin_ms, 1.0, cur);
            if sc > best_score {
                best_score = sc;
                best_off = cur;
                best_hits = hits;
            }
            cur += fine_step;
        }
    }
    (best_off, best_score, best_hits, median_bg)
}

#[derive(Debug, Clone, PartialEq)]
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
    Piecewise(Vec<(i64, i64)>),
}

#[derive(Debug, Clone, Default)]
struct SyncAssessment {
    plan: Option<SyncPlan>,
    hit_rate: f32,
    snr: f32,
    verified_match: bool,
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

fn build_piecewise_chunks(ext_cues: &[SubCue]) -> Vec<(usize, usize, i64)> {
    // Cover the full episode or 2h+ movie with dynamic spacing and up to 20 chunks
    let n = ext_cues.len();
    if n < 24 {
        return Vec::new();
    }
    let total_span = ext_cues.last().map(|c| c.end_ms).unwrap_or(0)
        - ext_cues.first().map(|c| c.start_ms).unwrap_or(0);
    let target_span = (total_span / 16).max(210_000);
    let min_gap_span = (total_span / 20).max(60_000);

    let mut cuts = vec![0usize];
    let mut last_cut = 0usize;
    for idx in 1..n {
        let cues_since = idx - last_cut;
        let span_since = ext_cues[idx].start_ms - ext_cues[last_cut].start_ms;
        let gap = ext_cues[idx].start_ms - ext_cues[idx - 1].end_ms;
        let remaining = n - idx;
        if remaining < 10 {
            break;
        }
        if (gap >= 40_000 && cues_since >= 8)
            || (gap >= 12_000 && cues_since >= 8 && span_since >= min_gap_span)
            || (span_since >= target_span && cues_since >= 12)
        {
            cuts.push(idx);
            last_cut = idx;
            if cuts.len() >= 20 {
                break;
            }
        }
    }
    if cuts.len() < 2 {
        return Vec::new();
    }
    let mut out = Vec::with_capacity(cuts.len());
    for i in 0..cuts.len() {
        let start = cuts[i];
        let end = if i + 1 < cuts.len() { cuts[i + 1] } else { n };
        let boundary_ms = if i == 0 {
            0
        } else {
            let prev_end = ext_cues[start - 1].end_ms;
            let next_start = ext_cues[start].start_ms;
            prev_end + (next_start - prev_end) / 2
        };
        out.push((start, end, boundary_ms));
    }
    out
}

fn assess_sync(ext_cues: &[SubCue], ref_cues: &[SubCue]) -> Option<SyncAssessment> {
    if ext_cues.len() < 8 || ref_cues.len() < 8 {
        return None;
    }
    const BIN_MS: i64 = 50;
    const SEARCH_RANGE_MS: i64 = 180_000;
    let grids = build_ref_grids(ref_cues, BIN_MS);
    let (zero_score, zero_hits) = score_cues_with_hits(ext_cues, &grids, BIN_MS, 1.0, 0);

    let (const_off, const_score, const_hits, med_bg) =
        best_offset_in_range(ext_cues, &grids, BIN_MS, -SEARCH_RANGE_MS, SEARCH_RANGE_MS);

    let ext_len_f = ext_cues.len() as f32;
    let const_bg = bg_floor(med_bg, ext_cues.len());
    let mut best_plan = SyncPlan::Affine {
        scale: 1.0,
        offset_ms: const_off,
    };
    let mut best_score = const_score;
    let mut best_hits = const_hits;
    let mut best_snr = const_score / const_bg;
    let mut max_offset_abs = const_off.abs();
    let mut significant_change =
        const_off.abs() >= 250 || (const_off.abs() >= 200 && const_score >= zero_score * 1.15);

    // 1. Check standard cinema/TV FPS ratios (e.g., 25fps PAL <-> 23.976fps NTSC) on longer spans
    let span_ms = ext_cues.last().map(|c| c.end_ms).unwrap_or(0)
        - ext_cues.first().map(|c| c.start_ms).unwrap_or(0);
    if ext_cues.len() >= 20 && span_ms >= 600_000 {
        let fps_ratios = [
            25.0_f64 / 23.976,
            23.976 / 25.0,
            24.0 / 23.976,
            23.976 / 24.0,
            25.0 / 24.0,
            24.0 / 25.0,
        ];
        for scale in fps_ratios {
            let scaled_cues: Vec<SubCue> = ext_cues
                .iter()
                .map(|c| SubCue {
                    start_ms: (c.start_ms as f64 * scale).round() as i64,
                    end_ms: (c.end_ms as f64 * scale).round() as i64,
                })
                .collect();
            let (off, sc, hits, sc_bg) = best_offset_in_range(
                &scaled_cues,
                &grids,
                BIN_MS,
                -SEARCH_RANGE_MS,
                SEARCH_RANGE_MS,
            );
            let sc_snr = sc / bg_floor(sc_bg, ext_cues.len());
            let sc_hit_rate = hits as f32 / ext_len_f;
            if sc > best_score * 1.06 && sc_hit_rate >= 0.28 && sc_snr >= 1.60 {
                best_score = sc;
                best_hits = hits;
                best_snr = sc_snr;
                best_plan = SyncPlan::Affine {
                    scale,
                    offset_ms: off,
                };
                let max_t = ext_cues.last().map(|c| c.end_ms).unwrap_or(0) as f64;
                let drift_span = ((scale - 1.0) * max_t).abs();
                significant_change = off.abs() >= 250 || drift_span >= 400.0;
                max_offset_abs = max_offset_abs.max(off.abs()).max(drift_span.round() as i64);
            }
        }
    }

    // 2. Check for post-intro / eyecatch step jump (require BOTH halves to independently verify)
    if let Some((split_idx, split_ms)) = find_intro_gap_split(ext_cues) {
        let early = &ext_cues[..split_idx];
        let late = &ext_cues[split_idx..];
        let (d_early, s_early, h_early, bg_e) =
            best_offset_in_range(early, &grids, BIN_MS, -SEARCH_RANGE_MS, SEARCH_RANGE_MS);
        let (d_late, s_late, h_late, bg_l) =
            best_offset_in_range(late, &grids, BIN_MS, -SEARCH_RANGE_MS, SEARCH_RANGE_MS);
        let e_ok = (s_early / bg_floor(bg_e, early.len())) >= 1.35
            && (h_early as f32 / early.len() as f32) >= 0.22;
        let l_ok = (s_late / bg_floor(bg_l, late.len())) >= 1.35
            && (h_late as f32 / late.len() as f32) >= 0.22;
        let split_score = s_early + s_late;
        if e_ok && l_ok && (d_late - d_early).abs() >= 600 && split_score > best_score * 1.04 {
            best_score = split_score;
            best_hits = h_early + h_late;
            best_snr = (split_score / const_bg).max(1.45);
            best_plan = SyncPlan::Split {
                split_ms,
                early_offset_ms: d_early,
                late_offset_ms: d_late,
            };
            significant_change = d_early.abs() >= 250 || d_late.abs() >= 250;
            max_offset_abs = max_offset_abs.max(d_early.abs()).max(d_late.abs());
        }
    }

    // 3. Check for linear FPS/clock drift across early vs late halves
    if ext_cues.len() >= 20 {
        let mid_idx = ext_cues.len() / 2;
        let early = &ext_cues[..mid_idx];
        let late = &ext_cues[mid_idx..];
        let (d1, _, _, _) =
            best_offset_in_range(early, &grids, BIN_MS, -SEARCH_RANGE_MS, SEARCH_RANGE_MS);
        let (d2, _, _, _) = best_offset_in_range(
            late,
            &grids,
            BIN_MS,
            (d1 - 35_000).max(-SEARCH_RANGE_MS),
            (d1 + 35_000).min(SEARCH_RANGE_MS),
        );
        if (d2 - d1).abs() >= 600 {
            let t1 = early[early.len() / 2].start_ms as f64;
            let t2 = late[late.len() / 2].start_ms as f64;
            if t2 - t1 >= 120_000.0 {
                let scale = (1.0 + (d2 - d1) as f64 / (t2 - t1)).clamp(0.94, 1.06);
                let offset_ms = (d1 as f64 - (scale - 1.0) * t1).round() as i64;
                let (drift_score, drift_hits) =
                    score_cues_with_hits(ext_cues, &grids, BIN_MS, scale, offset_ms);
                let drift_snr = drift_score / const_bg;
                let drift_hit_rate = drift_hits as f32 / ext_len_f;
                if drift_score > best_score * 1.06 && drift_hit_rate >= 0.28 && drift_snr >= 1.60
                {
                    best_score = drift_score;
                    best_hits = drift_hits;
                    best_snr = drift_snr;
                    best_plan = SyncPlan::Affine { scale, offset_ms };
                    let max_t = ext_cues.last().map(|c| c.end_ms).unwrap_or(0) as f64;
                    let drift_span_ms = ((scale - 1.0) * max_t).abs();
                    significant_change = offset_ms.abs() >= 250 || drift_span_ms >= 400.0;
                    max_offset_abs = max_offset_abs
                        .max(offset_ms.abs())
                        .max(drift_span_ms.round() as i64);
                }
            }
        }
    }

    // 4. Piecewise multi-segment sync for multi-commercial / multi-cut episodes & movies
    let chunks = build_piecewise_chunks(ext_cues);
    if chunks.len() >= 3 {
        let mut segs: Vec<(i64, i64)> = Vec::with_capacity(chunks.len());
        let mut pw_score = 0.0_f32;
        let mut pw_hits = 0usize;
        let mut verified_chunks = 0usize;
        let mut anchor = const_off;
        for &(start, end, boundary_ms) in &chunks {
            let slice = &ext_cues[start..end];
            let lo = (anchor - 35_000).max(-SEARCH_RANGE_MS);
            let hi = (anchor + 35_000).min(SEARCH_RANGE_MS);
            let (mut seg_off, mut seg_sc, mut seg_hits, seg_bg) =
                best_offset_in_range(slice, &grids, BIN_MS, lo, hi);
            let min_seg = slice.len() as f32 * 0.45;
            if seg_sc < min_seg {
                let (full_off, full_sc, full_hits, _) =
                    best_offset_in_range(slice, &grids, BIN_MS, -SEARCH_RANGE_MS, SEARCH_RANGE_MS);
                if full_sc > seg_sc * 1.15 {
                    seg_off = full_off;
                    seg_sc = full_sc;
                    seg_hits = full_hits;
                }
            }
            let chunk_snr = seg_sc / bg_floor(seg_bg, slice.len());
            let chunk_hr = seg_hits as f32 / slice.len() as f32;
            if chunk_snr >= 1.30 && chunk_hr >= 0.20 {
                verified_chunks += 1;
                pw_score += seg_sc;
                pw_hits += seg_hits;
                anchor = seg_off;
                segs.push((boundary_ms, seg_off));
            } else {
                let (fb_sc, fb_hits) = score_cues_with_hits(slice, &grids, BIN_MS, 1.0, anchor);
                pw_score += fb_sc;
                pw_hits += fb_hits;
                segs.push((boundary_ms, anchor));
            }
        }
        let min_off = segs.iter().map(|s| s.1).min().unwrap_or(0);
        let max_off = segs.iter().map(|s| s.1).max().unwrap_or(0);
        if verified_chunks * 5 >= chunks.len() * 3
            && (max_off - min_off) >= 500
            && pw_score > best_score * 1.04
        {
            best_score = pw_score;
            best_hits = pw_hits;
            best_snr = (pw_score / const_bg).max(1.45);
            significant_change = segs.iter().any(|s| s.1.abs() >= 250);
            max_offset_abs = max_offset_abs.max(segs.iter().map(|s| s.1.abs()).max().unwrap_or(0));
            best_plan = SyncPlan::Piecewise(segs);
        }
    }

    let ref_span = ref_cues.last().map(|c| c.end_ms).unwrap_or(0)
        - ref_cues.first().map(|c| c.start_ms).unwrap_or(0);
    let plan_scale = match best_plan {
        SyncPlan::Affine { scale, .. } => scale,
        _ => 1.0,
    };
    let synced_ext_span = ((span_ms as f64) * plan_scale).round() as i64;
    let span_ok = if ref_span >= 600_000 && synced_ext_span > 0 {
        let ratio = synced_ext_span as f64 / ref_span as f64;
        (0.65..=1.45).contains(&ratio)
    } else {
        true
    };

    let best_hit_rate = best_hits as f32 / ext_len_f;
    let zero_hit_rate = zero_hits as f32 / ext_len_f;
    let zero_snr = zero_score / const_bg;
    let verified_match = span_ok
        && ((best_hit_rate >= 0.24 && best_snr >= 1.45)
            || (zero_hit_rate >= 0.24 && zero_snr >= 1.45));

    let improve_ratio = if max_offset_abs >= 300 {
        1.04
    } else if max_offset_abs >= 250 {
        1.08
    } else {
        1.15
    };
    let should_apply =
        verified_match && significant_change && best_score >= zero_score * improve_ratio;

    let (reported_hr, reported_snr) = if best_score >= zero_score {
        (best_hit_rate, best_snr)
    } else {
        (zero_hit_rate, zero_snr)
    };

    Some(SyncAssessment {
        plan: should_apply.then_some(best_plan),
        hit_rate: reported_hr,
        snr: reported_snr,
        verified_match,
    })
}

fn estimate_sync_plan(ext_cues: &[SubCue], ref_cues: &[SubCue]) -> Option<SyncPlan> {
    assess_sync(ext_cues, ref_cues).and_then(|a| a.plan)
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
        SyncPlan::Piecewise(segs) => (
            1.0,
            Box::new(move |start_ms| {
                let mut picked = segs.first().map(|s| s.1).unwrap_or(0);
                for &(b_ms, off) in &segs {
                    if start_ms >= b_ms {
                        picked = off;
                    } else {
                        break;
                    }
                }
                picked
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
    let note = format_sync_note(&plan, "Auto-synced");
    let shifted = apply_sync_plan_to_content(ext_content, ext, plan);
    Some((shifted, note))
}

fn sub_delays_path() -> PathBuf {
    crate::history::state_home_dir()
        .join("ani-cli")
        .join("sub-delays.json")
}

pub fn load_saved_sub_delay_ms_at(path: &Path, media_id: &str) -> Option<i64> {
    let key = media_id.trim();
    if key.is_empty() {
        return None;
    }
    let text = std::fs::read_to_string(path).ok()?;
    let map: HashMap<String, i64> = serde_json::from_str(&text).ok()?;
    map.get(key).copied().filter(|&v| v != 0)
}

pub fn save_sub_delay_ms_at(path: &Path, media_id: &str, delay_ms: i64) -> Result<()> {
    let key = media_id.trim();
    if key.is_empty() {
        return Ok(());
    }
    let mut map: HashMap<String, i64> = std::fs::read_to_string(path)
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default();
    if delay_ms == 0 {
        map.remove(key);
    } else {
        map.insert(key.to_string(), delay_ms);
    }
    if let Some(parent) = path.parent() {
        if !parent.as_os_str().is_empty() {
            std::fs::create_dir_all(parent)?;
        }
    }
    let tmp = path.with_extension("json.tmp");
    std::fs::write(&tmp, serde_json::to_string_pretty(&map)?)?;
    std::fs::rename(&tmp, path)?;
    Ok(())
}

pub fn load_saved_sub_delay_ms(media_id: &str) -> Option<i64> {
    load_saved_sub_delay_ms_at(&sub_delays_path(), media_id)
}

pub fn save_sub_delay_ms(media_id: &str, delay_ms: i64) {
    let _ = save_sub_delay_ms_at(&sub_delays_path(), media_id, delay_ms);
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
    fn subtitle_keys_load_from_build_or_env_without_hardcoded_secrets() {
        let prev = std::env::var_os("SUBDL_API_KEY");
        let prev_ss = std::env::var_os("SUBSOURCE_API_KEY");
        unsafe {
            std::env::set_var("SUBDL_API_KEY", "test_env_subdl_key");
            std::env::set_var("SUBSOURCE_API_KEY", "test_env_subsource_key");
        }
        let loaded = SubtitleProviderKeys::load_merged(&AppSettings::default());
        match prev {
            Some(v) => unsafe { std::env::set_var("SUBDL_API_KEY", v) },
            None => unsafe { std::env::remove_var("SUBDL_API_KEY") },
        }
        match prev_ss {
            Some(v) => unsafe { std::env::set_var("SUBSOURCE_API_KEY", v) },
            None => unsafe { std::env::remove_var("SUBSOURCE_API_KEY") },
        }
        assert!(loaded.has_any());
        assert_eq!(loaded.subdl_api_key, "test_env_subdl_key");
        assert_eq!(loaded.subsource_api_key, "test_env_subsource_key");
    }

    #[test]
    fn builtin_keys_are_trimmed_and_consistent_with_has_any() {
        let keys = SubtitleProviderKeys::builtin();
        assert_eq!(keys.subdl_api_key, keys.subdl_api_key.trim());
        assert_eq!(keys.subsource_api_key, keys.subsource_api_key.trim());
        assert_eq!(
            keys.opensubtitles_api_key,
            keys.opensubtitles_api_key.trim()
        );
        let expected_any = !keys.subdl_api_key.is_empty()
            || !keys.subsource_api_key.is_empty()
            || !keys.opensubtitles_api_key.is_empty();
        assert_eq!(keys.has_any(), expected_any);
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
            user_agent: String::new(),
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

    #[test]
    fn scores_streaming_releases_and_syncs_small_fps_and_piecewise_shifts() {
        assert!(streaming_release_score("Show.S01E01.1080p.NF.WEB-DL.x264") > streaming_release_score("Show.S01E01.720p.BluRay"));
        assert!(streaming_release_score("Show.S01E01.720p.HDTV") < 0);
        assert!(streaming_release_score("Movie.2026.HDCAM") < streaming_release_score("Movie.2026.HDTV"));

        // 1. Small 0.45s offset must be detected (previously rejected by 1.12x threshold)
        let mut ref_small = String::new();
        let mut ext_small = String::new();
        for i in 0..18 {
            let n = i + 1;
            let s = 10_000_i64 + i * 5_000;
            let e = s + 2_000;
            ref_small.push_str(&format!("{n}\n{} --> {}\nRef {n}\n\n", format_srt_vtt_ms(s, true), format_srt_vtt_ms(e, true)));
            ext_small.push_str(&format!("{n}\n{} --> {}\nعربي {n}\n\n", format_srt_vtt_ms(s + 450, true), format_srt_vtt_ms(e + 450, true)));
        }
        let (synced_small, note_small) = auto_sync_subtitle_content(&ext_small, "srt", &ref_small)
            .expect("0.45s offset should be auto-synced");
        assert!(note_small.contains("-0.45") || note_small.contains("-0.4"), "{note_small}");
        let small_cues = extract_cues_ms(&synced_small);
        assert!((small_cues[0].start_ms - 10_000).abs() <= 75);

        // 2. Standard 25fps -> 23.976fps movie drift over 70 minutes
        let ratio = 25.0_f64 / 23.976;
        let mut ref_fps = String::new();
        let mut ext_fps = String::new();
        for i in 0..30 {
            let n = i + 1;
            let s_ref = 60_000_i64 + i * 140_000;
            let e_ref = s_ref + 2_200;
            let s_ext = (s_ref as f64 / ratio).round() as i64;
            let e_ext = (e_ref as f64 / ratio).round() as i64;
            ref_fps.push_str(&format!("{n}\n{} --> {}\nRef {n}\n\n", format_srt_vtt_ms(s_ref, true), format_srt_vtt_ms(e_ref, true)));
            ext_fps.push_str(&format!("{n}\n{} --> {}\nعربي {n}\n\n", format_srt_vtt_ms(s_ext, true), format_srt_vtt_ms(e_ext, true)));
        }
        let (synced_fps, note_fps) = auto_sync_subtitle_content(&ext_fps, "srt", &ref_fps)
            .expect("25fps/23.976fps drift should be detected");
        assert!(note_fps.contains("1.0427") || note_fps.contains("1.042"), "{note_fps}");
        let fps_cues = extract_cues_ms(&synced_fps);
        let last_ref = 60_000_i64 + 29 * 140_000;
        assert!((fps_cues.last().unwrap().start_ms - last_ref).abs() <= 120);

        // 3. Multi-break piecewise shifts across 3 acts separated by >15s gaps
        let mut ref_pw = String::new();
        let mut ext_pw = String::new();
        let act_offsets = [0_i64, -3_000, 4_500];
        let mut idx = 1;
        for (act, &shift) in act_offsets.iter().enumerate() {
            let base = 15_000_i64 + (act as i64) * 120_000;
            for j in 0..10 {
                let s = base + j * 4_500;
                let e = s + 2_000;
                ref_pw.push_str(&format!("{idx}\n{} --> {}\nAct {act} {j}\n\n", format_srt_vtt_ms(s, true), format_srt_vtt_ms(e, true)));
                ext_pw.push_str(&format!("{idx}\n{} --> {}\nفصل {act} {j}\n\n", format_srt_vtt_ms(s - shift, true), format_srt_vtt_ms(e - shift, true)));
                idx += 1;
            }
        }
        let (synced_pw, note_pw) = auto_sync_subtitle_content(&ext_pw, "srt", &ref_pw)
            .expect("multi-break piecewise shifts should be detected");
        assert!(note_pw.contains("segments"), "{note_pw}");
        let pw_cues = extract_cues_ms(&synced_pw);
        assert!((pw_cues[10].start_ms - (15_000 + 120_000)).abs() <= 100);
        assert!((pw_cues[20].start_ms - (15_000 + 240_000)).abs() <= 100);

        // 4. Audio PCM VAD speech cue extraction
        let sr = 2000usize;
        let total_bins = 240usize; // 12 seconds
        let mut pcm = Vec::with_capacity(total_bins * 100 * 2);
        for b in 0..total_bins {
            let is_speech = (20..40).contains(&b) || (60..85).contains(&b) || (100..120).contains(&b) || (140..160).contains(&b)
                || (170..185).contains(&b) || (192..205).contains(&b) || (212..222).contains(&b) || (228..238).contains(&b);
            let amp: i16 = if is_speech { 8000 } else { 40 };
            for sample_idx in 0..100 {
                let val = if sample_idx % 2 == 0 { amp } else { -amp };
                pcm.extend_from_slice(&val.to_le_bytes());
            }
        }
        let speech_cues = pcm_bytes_to_speech_cues(&pcm, sr).expect("should detect speech bursts");
        assert_eq!(speech_cues.len(), 8);
        assert!((speech_cues[0].start_ms - 1000).abs() <= 50);

        // 5. Per-title sub delay persistence round-trip
        let tmp_delay = std::env::temp_dir().join(format!("ani_sub_delay_test_{}.json", std::process::id()));
        let _ = std::fs::remove_file(&tmp_delay);
        save_sub_delay_ms_at(&tmp_delay, "tv_tt0903747", -750).unwrap();
        assert_eq!(load_saved_sub_delay_ms_at(&tmp_delay, "tv_tt0903747"), Some(-750));
        save_sub_delay_ms_at(&tmp_delay, "tv_tt0903747", 0).unwrap();
        assert_eq!(load_saved_sub_delay_ms_at(&tmp_delay, "tv_tt0903747"), None);
        let _ = std::fs::remove_file(&tmp_delay);
    }

    #[test]
    fn filters_sdh_rejects_mismatched_cut_and_uses_audio_url_for_vad() {
        // 1. SDH-only filtering strips music/SFX brackets while keeping real dialogue
        let mut sdh_vtt = String::from("WEBVTT\n\n");
        let mut dialogue_ext = String::new();
        for i in 0..16 {
            let n = i + 1;
            let s = 12_000_i64 + i * 6_000;
            sdh_vtt.push_str(&format!(
                "{} --> {}\n[DRUM SOLO BEGINS]\n\n",
                format_srt_vtt_ms(s - 1_500, false),
                format_srt_vtt_ms(s - 300, false),
            ));
            sdh_vtt.push_str(&format!(
                "{} --> {}\n♪ Metro booming ♪\n\n",
                format_srt_vtt_ms(s + 2_500, false),
                format_srt_vtt_ms(s + 4_000, false),
            ));
            sdh_vtt.push_str(&format!(
                "{} --> {}\nGWEN [VOICE-OVER]: Line {n}\n\n",
                format_srt_vtt_ms(s, false),
                format_srt_vtt_ms(s + 2_100, false),
            ));
            dialogue_ext.push_str(&format!(
                "{n}\n{} --> {}\nحوار {n}\n\n",
                format_srt_vtt_ms(s + 220, true),
                format_srt_vtt_ms(s + 2_320, true),
            ));
        }
        let filtered = extract_cues_ms(&sdh_vtt);
        assert_eq!(filtered.len(), 16, "SDH/music cues should be excluded");
        let assessment_sdh = assess_sync(&extract_cues_ms(&dialogue_ext), &filtered).unwrap();
        assert!(assessment_sdh.verified_match);
        assert!(assessment_sdh.hit_rate >= 0.85, "hit_rate={}", assessment_sdh.hit_rate);
        assert!(assessment_sdh.plan.is_some(), "should detect 220ms crisp shift");

        // 2. Unrelated / wrong-cut / noisy CAM timing must NOT pass verification or emit fake split/scale
        let mut ref_movie = String::new();
        let mut bad_cam = String::new();
        for i in 0..160 {
            let s_ref = 10_000_i64 + (i * 42_317) + ((i * 997) % 1_700);
            ref_movie.push_str(&format!(
                "{}\n{} --> {}\nReal line {}\n\n",
                i + 1,
                format_srt_vtt_ms(s_ref, true),
                format_srt_vtt_ms(s_ref + 1_900, true),
                i + 1
            ));
            // Wrong cut / CAM with unrelated scene cadence and different spacing
            let s_cam = 5_000_i64 + (i * 53_173) + ((i * 613) % 2_300);
            bad_cam.push_str(&format!(
                "{}\n{} --> {}\nكاميرا {}\n\n",
                i + 1,
                format_srt_vtt_ms(s_cam, true),
                format_srt_vtt_ms(s_cam + 2_100, true),
                i + 1
            ));
        }
        let bad_assessment =
            assess_sync(&extract_cues_ms(&bad_cam), &extract_cues_ms(&ref_movie)).unwrap();
        assert!(
            !bad_assessment.verified_match,
            "mismatched cut should be rejected, got hr={}, snr={}",
            bad_assessment.hit_rate,
            bad_assessment.snr
        );
        assert!(auto_sync_subtitle_content(&bad_cam, "srt", &ref_movie).is_none());

        // 3. Full 2-hour movie piecewise sync: late act at ~110 minutes still synced cleanly
        let mut ref_2h = String::new();
        let mut ext_2h = String::new();
        let mut idx = 1;
        for act in 0..5 {
            let base = 30_000_i64 + act * 1_650_000; // extends past 110 minutes
            let shift = match act {
                0 => 0_i64,
                1 => 2_500,
                2 => -4_000,
                3 => 3_500,
                _ => -6_000,
            };
            for j in 0..14 {
                let s = base + j * 4_300;
                let e = s + 2_000;
                ref_2h.push_str(&format!(
                    "{idx}\n{} --> {}\nRef {idx}\n\n",
                    format_srt_vtt_ms(s, true),
                    format_srt_vtt_ms(e, true)
                ));
                ext_2h.push_str(&format!(
                    "{idx}\n{} --> {}\nعربي {idx}\n\n",
                    format_srt_vtt_ms(s - shift, true),
                    format_srt_vtt_ms(e - shift, true)
                ));
                idx += 1;
            }
        }
        let (synced_2h, _) = auto_sync_subtitle_content(&ext_2h, "srt", &ref_2h)
            .expect("2h piecewise shifts beyond 90m should be synced");
        let cues_2h = extract_cues_ms(&synced_2h);
        let expected_last_start = 30_000_i64 + 4 * 1_650_000 + 13 * 4_300;
        assert!(
            (cues_2h.last().unwrap().start_ms - expected_last_start).abs() <= 100,
            "late movie act at 110m should be aligned: got {}, expected {}",
            cues_2h.last().unwrap().start_ms,
            expected_last_start
        );

        // 4. Separate audio_url takes precedence over video-only HLS URL for ffmpeg VAD sync
        let split_hls = StreamCandidate {
            quality: "720p".into(),
            server: "VixSrc".into(),
            video_url: "https://vixsrc.to/playlist/123?type=video".into(),
            referer: String::new(),
            origin: String::new(),
            is_hls: true,
            audio_url: "https://vixsrc.to/playlist/123?type=audio".into(),
            subtitle: RawSubtitleRef::None,
            skip_times: String::new(),
            user_agent: String::new(),
        };
        assert_eq!(
            audio_sync_source_url(&split_hls),
            "https://vixsrc.to/playlist/123?type=audio"
        );
    }

    #[test]
    fn enforces_strict_title_alias_season_episode_filtering_and_rating_priority() {
        let anime = AnimeSearchResult {
            anime_id: "16498:aot:16498".to_string(),
            anilist_id: "16498".to_string(),
            miruro_id: "aot".to_string(),
            mal_id: "16498".to_string(),
            title: "Attack on Titan Season 2".to_string(),
            english_title: Some("Attack on Titan 2nd Season".to_string()),
            romaji_title: Some("Shingeki no Kyojin Season 2".to_string()),
            format: Some("TV".to_string()),
            cover_url: None,
            banner_url: None,
            score: Some(85),
            total_episodes: Some(12),
            season_year: Some(2017),
            genres: vec![],
            description: None,
            media_kind: MediaKind::Anime,
            imdb_id: None,
            tmdb_id: None,
        };
        let aliases = collect_title_aliases(&anime);
        assert_eq!(aliases, vec!["Attack on Titan".to_string(), "Shingeki no Kyojin".to_string()]);

        // English/Romaji alias matching & rejection of unrelated shows
        let romaji_entry = serde_json::json!({
            "release_name": "Shingeki.no.Kyojin.S02E05.1080p.WEB-DL",
            "season": 2,
            "episode": 5
        });
        let unrelated_entry = serde_json::json!({
            "release_name": "Totally.Different.Anime.S02E05.1080p",
            "season": 2,
            "episode": 5
        });
        assert!(subdl_entry_title_score_with_aliases(&romaji_entry, "", &aliases) > 0);
        assert_eq!(subdl_entry_title_score_with_aliases(&unrelated_entry, "", &aliases), 0);

        // Season extraction & strict season rejection (JSON field AND release filename)
        assert_eq!(extract_explicit_season_from_name("Show.S02.1080p.WEB"), Some(2));
        assert_eq!(extract_explicit_season_from_name("Show.3rd.Season.Complete"), Some(3));
        assert_eq!(extract_explicit_season_from_name("Show.S03E01.srt"), Some(3));
        assert!(
            subdl_entry_season_rank_strict(&romaji_entry, Some(2), Some(5), false) > 0
        );
        let wrong_season_filename = serde_json::json!({
            "release_name": "Shingeki.no.Kyojin.S03E05.1080p",
            "season": 0,
            "episode": 5
        });
        assert_eq!(
            subdl_entry_season_rank_strict(&wrong_season_filename, Some(2), Some(5), false),
            -1
        );
        // Unseasoned title with Ep 1..26 must reject Season 2+ entries
        assert_eq!(
            subdl_entry_season_rank_strict(&romaji_entry, None, Some(5), false),
            -1
        );

        // Episode matching treats episode_from=0, episode_to=0 as unspecified and rejects other episodes
        let zero_range_ep = serde_json::json!({
            "release_name": "Attack.on.Titan.S02E05.WEB-DL",
            "episode_from": 0,
            "episode_to": 0
        });
        assert_eq!(subdl_entry_matches_episode(&zero_range_ep, Some(5), None), (true, true));
        assert_eq!(subdl_entry_matches_episode(&zero_range_ep, Some(6), None), (false, false));

        // Rating, positive votes & download count priority
        let high_rated = serde_json::json!({
            "rating": 9.4,
            "votes": 25,
            "downloads": 1200,
            "hi": false
        });
        let low_rated = serde_json::json!({
            "rating": 6.0,
            "votes": 3,
            "downloads": 5000,
            "hi": false
        });
        assert!(subdl_popularity_key(&high_rated) > subdl_popularity_key(&low_rated));

        let ss_high = serde_json::json!({
            "rating": { "good": 18, "bad": 1 },
            "downloads": 900
        });
        let ss_low = serde_json::json!({
            "rating": { "good": 4, "bad": 3 },
            "downloads": 2500
        });
        assert!(subsource_popularity_key(&ss_high) > subsource_popularity_key(&ss_low));
    }

    #[test]
    fn parses_final_season_part_cour_and_filters_subdl_part_packs() {
        let p1 = parse_title_season_part("Attack on Titan Final Season Part 2");
        assert_eq!(p1.base_title, "Attack on Titan");
        assert_eq!(p1.season_number, None);
        assert_eq!(p1.part_number, Some(2));
        assert!(p1.is_final_season);

        let p2 = parse_title_season_part("Jujutsu Kaisen Season 2 2nd Cour");
        assert_eq!(p2.base_title, "Jujutsu Kaisen");
        assert_eq!(p2.season_number, Some(2));
        assert_eq!(p2.part_number, Some(2));
        assert!(!p2.is_final_season);

        let s2_p1 = serde_json::json!({
            "release_name": "Spy.x.Family.S02.Part.1.1080p",
            "season": 2,
            "episode_from": 1,
            "episode_to": 12
        });
        let s2_p2 = serde_json::json!({
            "release_name": "Spy.x.Family.S02.Part.2.1080p",
            "season": 2,
            "episode_from": 1,
            "episode_to": 12
        });
        let s2_full = serde_json::json!({
            "release_name": "Spy.x.Family.S02.Complete.1080p",
            "season": 2,
            "episode_from": 1,
            "episode_to": 24
        });
        assert_eq!(
            subdl_entry_season_part_rank_strict(&s2_p1, "Spy x Family", Some(2), Some(2), false, Some(1), false),
            -1
        );
        assert!(
            subdl_entry_season_part_rank_strict(&s2_p2, "Spy x Family", Some(2), Some(2), false, Some(1), false)
                > subdl_entry_season_part_rank_strict(&s2_full, "Spy x Family", Some(2), Some(2), false, Some(1), false)
        );
        // Final season ep 1 must allow Season 4 and reject Season 1
        let aot_s4 = serde_json::json!({
            "release_name": "Attack.on.Titan.Final.Season.Part.2.Ep01",
            "season": 4
        });
        let aot_s1 = serde_json::json!({
            "release_name": "Attack.on.Titan.S01E01",
            "season": 1
        });
        assert!(
            subdl_entry_season_part_rank_strict(&aot_s4, "Attack on Titan", None, Some(2), true, Some(1), false) >= 0
        );
        assert_eq!(
            subdl_entry_season_part_rank_strict(&aot_s1, "Attack on Titan", None, Some(2), true, Some(1), false),
            -1
        );

        // Part 2 continuous ZIP numbering (13..24) maps local ep 1 -> 13
        let mut buf = Vec::new();
        {
            let mut zw = zip::ZipWriter::new(std::io::Cursor::new(&mut buf));
            let opts = zip::write::SimpleFileOptions::default();
            for ep in 13..=24 {
                zw.start_file(format!("Anime.S02E{ep}.srt"), opts).unwrap();
                let srt = format!("1\n00:00:01,000 --> 00:00:03,000\nEpisode {ep} Arabic\n\n");
                std::io::Write::write_all(&mut zw, srt.as_bytes()).unwrap();
            }
            zw.finish().unwrap();
        }
        let picked = extract_sub_payload_for_season_part(&buf, Some(2), Some(2), Some(1)).unwrap();
        assert_eq!(picked.0, "srt");
        assert!(picked.1.contains("Episode 13 Arabic"));
    }
}
