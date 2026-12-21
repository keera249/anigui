use crate::discovery::{
    ItemFilterMeta, MediaStatusFilter, SearchFilters, SearchSort, YearFilter,
    apply_client_filters_and_sort, cinemeta_genre_for_key, current_utc_ymd, is_unreleased_media,
    matches_item_filters, normalize_media_status, parse_release_date_ymd,
};
use crate::http::{StreamProbeOutcome, http_get_text, http_get_text_with_final_url, probe_stream_url};
use crate::miruro::{encode_query, parse_miruro_m3u8, resolve_m3u8_url, select_quality_index};
use crate::models::{
    AnimeSearchResult, DEFAULT_USER_AGENT, DiscoveryCategory, DiscoveryFeed, MediaFilter, MediaKind,
    RawSubtitleRef, SeriesEpisodeMeta, StreamCandidate,
};
use anyhow::{Result, bail};
use percent_encoding::{NON_ALPHANUMERIC, utf8_percent_encode};
use regex::Regex;
use std::collections::{HashMap, HashSet};
use std::sync::{Mutex, OnceLock};

pub const CINEMETA_BASE: &str = "https://v3-cinemeta.strem.io";
pub const VIXSRC_BASE: &str = "https://vixsrc.to";
pub const VIDSRC_BUZZ_BASE: &str = "https://vidsrc.buzz";
pub const VIDSRC_SU_BASE: &str = "https://vidsrc.su";
pub const VIDSRC_XYZ_BASE: &str = "https://vidsrc.xyz";
pub const TMDB_PROXY_BASE: &str = "https://themoviedb.vidsrc.su/api/tmdb";

static SESSION_DOMAIN_SCORES: OnceLock<Mutex<HashMap<String, i32>>> = OnceLock::new();

fn domain_scores_map() -> &'static Mutex<HashMap<String, i32>> {
    SESSION_DOMAIN_SCORES.get_or_init(|| Mutex::new(HashMap::new()))
}

pub fn format_season_episode_token(season: u32, episode: u32) -> String {
    format!("S{season:02}E{episode:02}")
}

pub fn parse_season_episode_token(ep: &str) -> Option<(u32, u32)> {
    static RE_SE: OnceLock<Regex> = OnceLock::new();
    let re = RE_SE.get_or_init(|| Regex::new(r"(?i)S(\d{1,3})\s*E(\d{1,4})|(\d{1,3})x(\d{1,4})").unwrap());
    let cap = re.captures(ep.trim())?;
    let (s_str, e_str) = if let (Some(s), Some(e)) = (cap.get(1), cap.get(2)) {
        (s.as_str(), e.as_str())
    } else {
        (cap.get(3)?.as_str(), cap.get(4)?.as_str())
    };
    let s = s_str.parse::<u32>().ok()?;
    let e = e_str.parse::<u32>().ok()?;
    Some((s, e))
}

pub fn cinema_canonical_id(imdb_id: &str, kind: MediaKind) -> String {
    let clean = imdb_id.trim();
    match kind {
        MediaKind::Movie => format!("mv_{clean}"),
        MediaKind::Series => format!("tv_{clean}"),
        MediaKind::Anime => clean.to_string(),
    }
}

pub fn extract_imdb_id_from_result(item: &AnimeSearchResult) -> Option<String> {
    if let Some(ref imdb) = item.imdb_id {
        let t = imdb.trim();
        if t.starts_with("tt") {
            return Some(t.to_string());
        }
    }
    for prefix in ["mv_", "tv_"] {
        if let Some(rest) = item.anilist_id.strip_prefix(prefix) {
            if rest.starts_with("tt") {
                return Some(rest.to_string());
            }
        }
    }
    None
}

pub fn extract_tmdb_id_from_result(item: &AnimeSearchResult) -> Option<String> {
    if let Some(ref tmdb) = item.tmdb_id {
        let t = tmdb.trim();
        if !t.is_empty() && t != "null" {
            return Some(t.to_string());
        }
    }
    for prefix in ["mv_tmdb_", "tv_tmdb_"] {
        if let Some(rest) = item.anilist_id.strip_prefix(prefix) {
            let clean = rest.trim();
            if !clean.is_empty() && clean.chars().all(|c| c.is_ascii_digit()) {
                return Some(clean.to_string());
            }
        }
    }
    None
}

pub fn host_of(raw_url: &str) -> String {
    url::Url::parse(raw_url.trim())
        .ok()
        .and_then(|u| u.host_str().map(|h| h.to_ascii_lowercase()))
        .unwrap_or_default()
}

pub fn record_host_success(raw_url: &str) {
    let h = host_of(raw_url);
    if h.is_empty() {
        return;
    }
    if let Ok(mut map) = domain_scores_map().lock() {
        let entry = map.entry(h).or_insert(0);
        *entry = (*entry + 2).min(6);
    }
}

pub fn record_host_failure(raw_url: &str) {
    let h = host_of(raw_url);
    if h.is_empty() {
        return;
    }
    if let Ok(mut map) = domain_scores_map().lock() {
        let entry = map.entry(h).or_insert(0);
        *entry = (*entry - 3).max(-10);
    }
}

pub fn score_for_url(raw_url: &str) -> i32 {
    let h = host_of(raw_url);
    if h.is_empty() {
        return 0;
    }
    domain_scores_map()
        .lock()
        .ok()
        .and_then(|map| map.get(&h).copied())
        .unwrap_or(0)
}

pub fn prioritize_failover_order(candidates: &[StreamCandidate], start_index: usize) -> Vec<usize> {
    if candidates.is_empty() {
        return Vec::new();
    }
    let safe_start = start_index.min(candidates.len() - 1);
    let mut remaining: Vec<usize> = (0..candidates.len()).filter(|&i| i != safe_start).collect();
    remaining.sort_by(|&a, &b| {
        score_for_url(&candidates[b].video_url)
            .cmp(&score_for_url(&candidates[a].video_url))
            .then_with(|| candidates[b].quality_rank().cmp(&candidates[a].quality_rank()))
            .then_with(|| a.cmp(&b))
    });
    let mut seen_keys = HashSet::new();
    seen_keys.insert(format!(
        "{}|{}",
        candidates[safe_start].server.to_ascii_lowercase(),
        host_of(&candidates[safe_start].video_url)
    ));
    let mut first_pass = Vec::new();
    let mut second_pass = Vec::new();
    for idx in remaining {
        let c = &candidates[idx];
        let key = format!("{}|{}", c.server.to_ascii_lowercase(), host_of(&c.video_url));
        if seen_keys.insert(key) {
            first_pass.push(idx);
        } else {
            second_pass.push(idx);
        }
    }
    let mut order = Vec::with_capacity(candidates.len());
    order.push(safe_start);
    order.extend(first_pass);
    order.extend(second_pass);
    order
}

pub fn normalize_stream_url(base_url: &str, raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    if trimmed.starts_with("http://") || trimmed.starts_with("https://") {
        return trimmed.to_string();
    }
    if trimmed.starts_with("//") {
        return format!("https:{trimmed}");
    }
    if let Ok(base) = url::Url::parse(base_url.trim()) {
        if let Ok(joined) = base.join(trimmed) {
            return joined.to_string();
        }
    }
    trimmed.to_string()
}

pub fn extract_origin(raw_url: &str) -> String {
    let Ok(u) = url::Url::parse(raw_url.trim()) else {
        return String::new();
    };
    let Some(host) = u.host_str() else {
        return String::new();
    };
    match u.port() {
        Some(p) => format!("{}://{host}:{p}", u.scheme()),
        None => format!("{}://{host}", u.scheme()),
    }
}

pub fn extract_json_object_after(html: &str, marker: &str) -> Option<serde_json::Value> {
    let idx = html.find(marker)?;
    let rest = &html[idx + marker.len()..];
    let rel_start = rest.find('{')?;
    let slice = &rest[rel_start..];
    let mut depth = 0usize;
    let mut in_string = false;
    let mut escaped = false;
    for (byte_idx, ch) in slice.char_indices() {
        if in_string {
            if escaped {
                escaped = false;
            } else if ch == '\\' {
                escaped = true;
            } else if ch == '"' {
                in_string = false;
            }
            continue;
        }
        match ch {
            '"' => in_string = true,
            '{' => depth += 1,
            '}' => {
                depth = depth.saturating_sub(1);
                if depth == 0 {
                    let raw = &slice[..=byte_idx];
                    return serde_json::from_str::<serde_json::Value>(raw).ok();
                }
            }
            _ => {}
        }
    }
    None
}

pub fn extract_direct_media_from_html(html: &str, page_url: &str) -> Vec<(String, bool)> {
    static RE_DIRECT: OnceLock<Regex> = OnceLock::new();
    static RE_KEY_URL: OnceLock<Regex> = OnceLock::new();
    let re_direct = RE_DIRECT.get_or_init(|| {
        Regex::new(r#"(?i)["']((?:https?:)?//[^"'\s<>\\]+\.(?:m3u8|mp4)(?:\?[^"'\s<>\\]*)?)["']"#).unwrap()
    });
    let re_key = RE_KEY_URL.get_or_init(|| {
        Regex::new(r#"(?i)(?:file|source|src|url)\s*[:=]\s*["']([^"'\s<>]+\.(?:m3u8|mp4)(?:\?[^"'\s<>]*)?)["']"#).unwrap()
    });

    let mut seen = HashSet::new();
    let mut out = Vec::new();
    for re in [re_direct, re_key] {
        for cap in re.captures_iter(html) {
            let raw = cap.get(1).map(|m| m.as_str()).unwrap_or("");
            let unescaped = raw.replace("\\/", "/");
            let u = normalize_stream_url(page_url, &unescaped);
            if u.starts_with("http") && seen.insert(u.clone()) {
                let is_hls = u.to_ascii_lowercase().contains(".m3u8");
                out.push((u, is_hls));
            }
        }
    }
    out
}

pub fn probe_cinema_candidate(candidate: &StreamCandidate, timeout_secs: u64) -> StreamProbeOutcome {
    let mut headers: Vec<(&str, &str)> = Vec::new();
    if !candidate.referer.is_empty() {
        headers.push(("Referer", &candidate.referer));
    }
    if !candidate.origin.is_empty() {
        headers.push(("Origin", &candidate.origin));
    }
    let video_outcome = probe_stream_url(&candidate.video_url, &headers, candidate.is_hls, timeout_secs);
    if matches!(video_outcome, StreamProbeOutcome::Failed) {
        return StreamProbeOutcome::Failed;
    }
    if !candidate.audio_url.trim().is_empty() {
        let audio_outcome = probe_stream_url(&candidate.audio_url, &headers, candidate.is_hls, timeout_secs);
        if matches!(audio_outcome, StreamProbeOutcome::Failed) {
            return StreamProbeOutcome::Failed;
        }
    }
    video_outcome
}

#[derive(Debug, Clone)]
pub struct ResolvedCinemaIds {
    pub imdb_id: Option<String>,
    pub tmdb_id: Option<String>,
}

pub fn resolve_cinema_ids(item: &AnimeSearchResult) -> ResolvedCinemaIds {
    let kind = item.inferred_media_kind();
    let mut imdb = extract_imdb_id_from_result(item);
    let mut tmdb = extract_tmdb_id_from_result(item);

    if tmdb.is_some() && imdb.is_none() {
        if let Some(ref tid) = tmdb {
            let path = match kind {
                MediaKind::Movie => "movie",
                MediaKind::Series | MediaKind::Anime => "tv",
            };
            if let Ok(detail_text) = http_get_text(
                &format!("{TMDB_PROXY_BASE}/{path}/{tid}?append_to_response=external_ids"),
                &[],
                7,
            ) {
                if let Ok(json) = serde_json::from_str::<serde_json::Value>(&detail_text) {
                    let ext_imdb = json
                        .pointer("/external_ids/imdb_id")
                        .and_then(|v| v.as_str())
                        .or_else(|| json.get("imdb_id").and_then(|v| v.as_str()))
                        .map(str::trim)
                        .filter(|s| s.starts_with("tt"))
                        .map(str::to_string);
                    imdb = ext_imdb;
                }
            }
            if imdb.is_none() {
                imdb = resolve_imdb_id_via_tmdb(tid, kind);
            }
        }
    }

    if tmdb.is_none() && imdb.is_some() {
        if let Some(ref iid) = imdb {
            tmdb = resolve_tmdb_id_via_imdb(iid, kind);
            if tmdb.is_none() {
                if let Ok((meta_item, _)) = cinemeta_fetch_meta(iid, kind) {
                    tmdb = meta_item.tmdb_id;
                }
            }
        }
    }

    if imdb.is_none() && tmdb.is_none() && !item.title.trim().is_empty() {
        if let Ok((matches, _)) = cinemeta_search_type_with_meta(&item.title, kind) {
            let target = item.title.trim().to_ascii_lowercase();
            let best = matches
                .iter()
                .find(|c| {
                    c.title.trim().to_ascii_lowercase() == target
                        && (item.season_year.is_none()
                            || c.season_year.is_none()
                            || c.season_year == item.season_year)
                })
                .or_else(|| {
                    matches
                        .iter()
                        .find(|c| item.season_year.is_some() && c.season_year == item.season_year)
                })
                .or_else(|| matches.first());
            if let Some(b) = best {
                imdb = extract_imdb_id_from_result(b);
                tmdb = extract_tmdb_id_from_result(b);
                if tmdb.is_none() {
                    if let Some(ref iid) = imdb {
                        tmdb = resolve_tmdb_id_via_imdb(iid, kind);
                    }
                }
            }
        }
    }

    ResolvedCinemaIds {
        imdb_id: imdb,
        tmdb_id: tmdb,
    }
}

pub fn safe_cinema_image_url(raw: &str) -> Option<String> {
    let parsed = url::Url::parse(raw.trim()).ok()?;
    let host = parsed.host_str()?.to_ascii_lowercase();
    let allowed = host == "anilist.co"
        || host.ends_with(".anilist.co")
        || host == "images.metahub.space"
        || host == "live.metahub.space"
        || host == "images.strem.io"
        || host == "image.tmdb.org"
        || host == "m.media-amazon.com";
    if parsed.scheme() == "https" && allowed {
        Some(parsed.into())
    } else {
        None
    }
}

fn parse_year_from_release_info(raw: Option<&str>) -> Option<u32> {
    let txt = raw?;
    txt.chars()
        .collect::<Vec<_>>()
        .windows(4)
        .find_map(|w| {
            let s: String = w.iter().collect();
            s.parse::<u32>().ok().filter(|&y| (1900..=2100).contains(&y))
        })
}

fn parse_score_0_100(val: Option<&serde_json::Value>) -> Option<u8> {
    let v = val?;
    let f = if let Some(num) = v.as_f64() {
        num
    } else if let Some(s) = v.as_str() {
        s.trim().parse::<f64>().ok()?
    } else {
        return None;
    };
    if f <= 0.0 {
        return None;
    }
    let scaled = if f <= 10.0 { f * 10.0 } else { f };
    Some(scaled.round().clamp(1.0, 100.0) as u8)
}

pub fn parse_cinemeta_meta_item(
    m: &serde_json::Value,
    default_kind: MediaKind,
) -> Option<AnimeSearchResult> {
    let imdb_id = m
        .get("imdb_id")
        .or_else(|| m.get("id"))
        .and_then(|v| v.as_str())
        .map(str::trim)
        .filter(|s| !s.is_empty() && s.starts_with("tt"))?
        .to_string();

    let kind = match m.get("type").and_then(|v| v.as_str()) {
        Some("movie") => MediaKind::Movie,
        Some("series") => MediaKind::Series,
        _ => default_kind,
    };

    let title = m
        .get("name")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or(&imdb_id)
        .to_string();

    let tmdb_id = m.get("moviedb_id").and_then(|v| {
        if let Some(n) = v.as_u64() {
            Some(n.to_string())
        } else {
            v.as_str().map(str::trim).filter(|s| !s.is_empty()).map(str::to_string)
        }
    });

    let cover_url = m
        .get("poster")
        .and_then(|v| v.as_str())
        .and_then(safe_cinema_image_url);
    let banner_url = m
        .get("background")
        .and_then(|v| v.as_str())
        .and_then(safe_cinema_image_url);

    let season_year = m
        .get("year")
        .and_then(|v| {
            v.as_u64()
                .map(|y| y as u32)
                .or_else(|| parse_year_from_release_info(v.as_str()))
        })
        .or_else(|| parse_year_from_release_info(m.get("releaseInfo").and_then(|v| v.as_str())));

    let score = parse_score_0_100(m.get("imdbRating"));
    let genres = m
        .get("genres")
        .and_then(|v| v.as_array())
        .map(|arr| {
            arr.iter()
                .filter_map(|g| g.as_str().map(str::trim).filter(|s| !s.is_empty()).map(str::to_string))
                .collect()
        })
        .unwrap_or_default();
    let description = m
        .get("description")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string);

    let canonical = cinema_canonical_id(&imdb_id, kind);
    let format = Some(match kind {
        MediaKind::Movie => "MOVIE".to_string(),
        MediaKind::Series => "SERIES".to_string(),
        MediaKind::Anime => "TV".to_string(),
    });

    Some(AnimeSearchResult {
        anime_id: canonical.clone(),
        anilist_id: canonical,
        miruro_id: String::new(),
        mal_id: String::new(),
        title: title.clone(),
        english_title: Some(title),
        romaji_title: None,
        format,
        cover_url,
        banner_url,
        score,
        total_episodes: if kind == MediaKind::Movie { Some(1) } else { None },
        season_year,
        genres,
        description,
        media_kind: kind,
        imdb_id: Some(imdb_id),
        tmdb_id,
    })
}

fn cinemeta_type_str(kind: MediaKind) -> &'static str {
    match kind {
        MediaKind::Movie => "movie",
        MediaKind::Series | MediaKind::Anime => "series",
    }
}

fn cinemeta_catalog_id(cat: DiscoveryCategory) -> &'static str {
    match cat {
        DiscoveryCategory::LatestReleases => "year",
        DiscoveryCategory::Trending => "top",
        DiscoveryCategory::TopRated => "imdbRating",
    }
}

pub fn is_cinemeta_item_unreleased(m: &serde_json::Value, item: &AnimeSearchResult) -> bool {
    let raw_status = m.get("status").and_then(|v| v.as_str());
    let release_date = m
        .get("released")
        .and_then(|v| v.as_str())
        .and_then(parse_release_date_ymd);
    is_unreleased_media(
        raw_status,
        release_date,
        item.season_year,
        item.score.is_some(),
        current_utc_ymd(),
    )
}

pub fn cinemeta_discovery_category_page(
    kind: MediaKind,
    category: DiscoveryCategory,
    page: usize,
) -> Result<Vec<AnimeSearchResult>> {
    let type_str = cinemeta_type_str(kind);
    let cat_id = cinemeta_catalog_id(category);
    let skip = page.saturating_sub(1) * 50;
    let url = if skip == 0 {
        format!("{CINEMETA_BASE}/catalog/{type_str}/{cat_id}.json")
    } else {
        format!("{CINEMETA_BASE}/catalog/{type_str}/{cat_id}/skip={skip}.json")
    };
    let text = http_get_text(&url, &[], 12)?;
    let json: serde_json::Value = serde_json::from_str(&text)?;
    let metas = json
        .get("metas")
        .and_then(|v| v.as_array())
        .cloned()
        .unwrap_or_default();
    let mut out = Vec::new();
    let mut seen = HashSet::new();
    for m in &metas {
        if let Some(item) = parse_cinemeta_meta_item(m, kind) {
            if is_cinemeta_item_unreleased(m, &item) {
                continue;
            }
            if seen.insert(item.anilist_id.clone()) {
                out.push(item);
            }
        }
    }
    Ok(out)
}

pub fn cinemeta_discovery_feed(kind: MediaKind) -> Result<DiscoveryFeed> {
    let (latest_res, trending_res, top_res) = std::thread::scope(|s| {
        let h1 = s.spawn(|| cinemeta_discovery_category_page(kind, DiscoveryCategory::LatestReleases, 1));
        let h2 = s.spawn(|| cinemeta_discovery_category_page(kind, DiscoveryCategory::Trending, 1));
        let h3 = s.spawn(|| cinemeta_discovery_category_page(kind, DiscoveryCategory::TopRated, 1));
        (
            h1.join().unwrap_or_else(|_| Ok(Vec::new())),
            h2.join().unwrap_or_else(|_| Ok(Vec::new())),
            h3.join().unwrap_or_else(|_| Ok(Vec::new())),
        )
    });

    let latest_releases = latest_res.unwrap_or_default();
    let trending = trending_res.unwrap_or_default();
    let top_rated = top_res.unwrap_or_default();
    if latest_releases.is_empty() && trending.is_empty() && top_rated.is_empty() {
        bail!("Could not load {} catalog from Cinemeta", kind.label());
    }
    Ok(DiscoveryFeed {
        latest_releases,
        trending,
        top_rated,
    })
}

pub fn infer_cinemeta_status(m: &serde_json::Value, kind: MediaKind) -> Option<MediaStatusFilter> {
    if kind != MediaKind::Series {
        return None;
    }
    if let Some(raw_status) = m.get("status").and_then(|v| v.as_str()) {
        if let Some(st) = normalize_media_status(Some(raw_status)) {
            return Some(st);
        }
    }
    let rel = m
        .get("releaseInfo")
        .and_then(|v| v.as_str())
        .or_else(|| m.get("year").and_then(|v| v.as_str()))
        .map(str::trim)
        .unwrap_or("");
    if rel.is_empty() {
        return None;
    }
    if rel.ends_with('-') || rel.ends_with('–') || rel.ends_with("Present") {
        return Some(MediaStatusFilter::Ongoing);
    }
    let years: Vec<u32> = rel
        .split(|c: char| !c.is_ascii_digit())
        .filter(|tok| tok.len() == 4)
        .filter_map(|tok| tok.parse::<u32>().ok())
        .filter(|&y| (1900..=2100).contains(&y))
        .collect();
    if years.len() >= 2 {
        return Some(MediaStatusFilter::Completed);
    }
    if let Some(&single_y) = years.first() {
        if single_y < 2026 {
            return Some(MediaStatusFilter::Completed);
        }
    }
    None
}

pub fn cinemeta_filtered_discover_url(
    kind: MediaKind,
    filters: &SearchFilters,
    skip: usize,
) -> String {
    let type_str = cinemeta_type_str(kind);
    let primary_genre = filters
        .genres
        .first()
        .and_then(|k| cinemeta_genre_for_key(k));
    let sort = filters.effective_sort(false);

    let (cat_id, genre_param): (&str, Option<String>) = match (filters.year, primary_genre, sort) {
        (YearFilter::Exact(y), None, _) => ("year", Some(y.to_string())),
        (_, Some(g), SearchSort::TopRated) => ("imdbRating", Some(g.to_string())),
        (_, None, SearchSort::TopRated) => ("imdbRating", None),
        (YearFilter::Any, None, SearchSort::Newest) => ("year", None),
        (_, Some(g), _) => ("top", Some(g.to_string())),
        (_, None, _) => ("top", None),
    };

    let mut params = Vec::new();
    if let Some(gp) = genre_param {
        params.push(format!("genre={}", encode_query(&gp).replace("%2D", "-")));
    }
    if skip > 0 {
        params.push(format!("skip={skip}"));
    }

    if params.is_empty() {
        format!("{CINEMETA_BASE}/catalog/{type_str}/{cat_id}.json")
    } else {
        format!("{CINEMETA_BASE}/catalog/{type_str}/{cat_id}/{}.json", params.join("&"))
    }
}

pub fn cinemeta_filtered_discover(
    kind: MediaKind,
    filters: &SearchFilters,
    start_skip: usize,
) -> Result<(Vec<AnimeSearchResult>, HashMap<String, ItemFilterMeta>, usize, bool)> {
    if kind == MediaKind::Anime {
        return Ok((Vec::new(), HashMap::new(), start_skip, false));
    }
    if kind == MediaKind::Movie && filters.status != MediaStatusFilter::Any {
        return Ok((Vec::new(), HashMap::new(), start_skip, false));
    }
    let mut mapped_genres = Vec::new();
    for g in &filters.genres {
        if let Some(cg) = cinemeta_genre_for_key(g) {
            mapped_genres.push(cg);
        } else {
            return Ok((Vec::new(), HashMap::new(), start_skip, false));
        }
    }

    let mut collected = Vec::new();
    let mut meta_map: HashMap<String, ItemFilterMeta> = HashMap::new();
    let mut seen = HashSet::new();
    let mut cur_skip = start_skip;
    let mut has_more = false;

    for _ in 0..3 {
        let url = cinemeta_filtered_discover_url(kind, filters, cur_skip);
        let text = http_get_text(&url, &[], 12)?;
        let json: serde_json::Value = serde_json::from_str(&text)?;
        let metas = json
            .get("metas")
            .and_then(|v| v.as_array())
            .cloned()
            .unwrap_or_default();
        let raw_len = metas.len();
        cur_skip += 50;

        for (idx, m) in metas.iter().enumerate() {
            if let Some(item) = parse_cinemeta_meta_item(m, kind) {
                if is_cinemeta_item_unreleased(m, &item) {
                    continue;
                }
                let status = infer_cinemeta_status(m, item.inferred_media_kind());
                let pop = if matches!(filters.effective_sort(false), SearchSort::MostPopular) {
                    Some((1_000_000usize.saturating_sub(start_skip + idx)) as u32)
                } else {
                    None
                };
                let item_meta = ItemFilterMeta {
                    status,
                    popularity: pop,
                    unreleased: false,
                };
                if matches_item_filters(&item, Some(&item_meta), filters)
                    && seen.insert(item.anilist_id.clone())
                {
                    meta_map.insert(item.anilist_id.clone(), item_meta);
                    collected.push(item);
                }
            }
        }

        has_more = raw_len >= 20;
        if !has_more || collected.len() >= 20 {
            break;
        }
    }

    let sorted = apply_client_filters_and_sort(&collected, &meta_map, filters, false);
    Ok((sorted, meta_map, cur_skip, has_more))
}

fn cinemeta_search_type_with_meta(
    query: &str,
    kind: MediaKind,
) -> Result<(Vec<AnimeSearchResult>, HashMap<String, ItemFilterMeta>)> {
    let type_str = cinemeta_type_str(kind);
    let url = format!(
        "{CINEMETA_BASE}/catalog/{type_str}/top/search={}.json",
        encode_query(query)
    );
    let text = http_get_text(&url, &[], 12)?;
    let json: serde_json::Value = serde_json::from_str(&text)?;
    let metas = json
        .get("metas")
        .and_then(|v| v.as_array())
        .cloned()
        .unwrap_or_default();
    let mut out = Vec::new();
    let mut meta_map = HashMap::new();
    for m in &metas {
        if let Some(item) = parse_cinemeta_meta_item(m, kind) {
            if is_cinemeta_item_unreleased(m, &item) {
                continue;
            }
            let status = infer_cinemeta_status(m, item.inferred_media_kind());
            meta_map.insert(
                item.anilist_id.clone(),
                ItemFilterMeta {
                    status,
                    popularity: None,
                    unreleased: false,
                },
            );
            out.push(item);
        }
    }
    Ok((out, meta_map))
}

pub fn cinemeta_search_with_meta(
    query: &str,
    filter: MediaFilter,
) -> Result<(Vec<AnimeSearchResult>, HashMap<String, ItemFilterMeta>)> {
    let clean = query.trim();
    if clean.is_empty() {
        bail!("Search query cannot be empty");
    }
    let want_movie = matches!(filter, MediaFilter::All | MediaFilter::Movie);
    let want_series = matches!(filter, MediaFilter::All | MediaFilter::Series);

    let (movies, series) = std::thread::scope(|s| {
        let hm = want_movie.then(|| s.spawn(|| cinemeta_search_type_with_meta(clean, MediaKind::Movie)));
        let hs = want_series.then(|| s.spawn(|| cinemeta_search_type_with_meta(clean, MediaKind::Series)));
        let m_res = hm
            .map(|h| h.join().unwrap_or_else(|_| Ok((Vec::new(), HashMap::new()))))
            .unwrap_or_else(|| Ok((Vec::new(), HashMap::new())));
        let s_res = hs
            .map(|h| h.join().unwrap_or_else(|_| Ok((Vec::new(), HashMap::new()))))
            .unwrap_or_else(|| Ok((Vec::new(), HashMap::new())));
        (m_res, s_res)
    });

    let mut out = Vec::new();
    let mut meta_map = HashMap::new();
    let mut seen = HashSet::new();
    let (m_list, m_meta) = movies.unwrap_or_default();
    let (s_list, s_meta) = series.unwrap_or_default();
    meta_map.extend(m_meta);
    meta_map.extend(s_meta);

    let max_len = m_list.len().max(s_list.len());
    for i in 0..max_len {
        if let Some(m) = m_list.get(i) {
            if seen.insert(m.anilist_id.clone()) {
                out.push(m.clone());
            }
        }
        if let Some(sr) = s_list.get(i) {
            if seen.insert(sr.anilist_id.clone()) {
                out.push(sr.clone());
            }
        }
    }
    Ok((out, meta_map))
}

pub fn cinemeta_search(query: &str, filter: MediaFilter) -> Result<Vec<AnimeSearchResult>> {
    cinemeta_search_with_meta(query, filter).map(|(items, _)| items)
}

fn resolve_tmdb_id_via_imdb(imdb_id: &str, kind: MediaKind) -> Option<String> {
    let url = format!("{TMDB_PROXY_BASE}/find/{imdb_id}?external_source=imdb_id");
    let text = http_get_text(&url, &[], 8).ok()?;
    let json: serde_json::Value = serde_json::from_str(&text).ok()?;
    let key = match kind {
        MediaKind::Movie => "movie_results",
        MediaKind::Series | MediaKind::Anime => "tv_results",
    };
    json.get(key)
        .and_then(|v| v.as_array())
        .and_then(|arr| arr.first())
        .and_then(|obj| obj.get("id"))
        .and_then(|id| id.as_u64())
        .map(|n| n.to_string())
}

pub fn resolve_imdb_id_via_tmdb(tmdb_id: &str, kind: MediaKind) -> Option<String> {
    let path = match kind {
        MediaKind::Movie => "movie",
        MediaKind::Series | MediaKind::Anime => "tv",
    };
    let url = format!("{TMDB_PROXY_BASE}/{path}/{tmdb_id}/external_ids");
    let text = http_get_text(&url, &[], 8).ok()?;
    let json: serde_json::Value = serde_json::from_str(&text).ok()?;
    json.get("imdb_id")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .filter(|s| s.starts_with("tt"))
        .map(str::to_string)
}

pub fn fetch_tmdb_movie_franchise(item: &AnimeSearchResult) -> Option<crate::models::FranchiseGraph> {
    if item.inferred_media_kind() != MediaKind::Movie {
        return Some(crate::models::FranchiseGraph::default());
    }
    let imdb = extract_imdb_id_from_result(item);
    let tmdb = item
        .tmdb_id
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .or_else(|| imdb.as_deref().and_then(|i| resolve_tmdb_id_via_imdb(i, MediaKind::Movie)))?;

    let movie_text = http_get_text(&format!("{TMDB_PROXY_BASE}/movie/{tmdb}"), &[], 8).ok()?;
    let movie_json: serde_json::Value = serde_json::from_str(&movie_text).ok()?;
    let col_id = movie_json
        .pointer("/belongs_to_collection/id")
        .and_then(|v| v.as_u64())
        .filter(|&n| n > 0)?;

    let col_text = http_get_text(&format!("{TMDB_PROXY_BASE}/collection/{col_id}"), &[], 8).ok()?;
    let col_json: serde_json::Value = serde_json::from_str(&col_text).ok()?;
    let parts = col_json.get("parts").and_then(|v| v.as_array())?;

    let mut raw: Vec<crate::models::FranchiseEntry> = Vec::new();
    for p in parts {
        let Some(pid) = p.get("id").and_then(|v| v.as_u64()).filter(|&n| n > 0) else {
            continue;
        };
        let title = p
            .get("title")
            .or_else(|| p.get("original_title"))
            .and_then(|v| v.as_str())
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(str::to_string);
        let Some(title) = title else { continue };
        let rel = p.get("release_date").and_then(|v| v.as_str()).unwrap_or("");
        let mut date_parts = rel.split('-');
        let y = date_parts.next().and_then(|s| s.parse::<u32>().ok());
        let m = date_parts.next().and_then(|s| s.parse::<u32>().ok());
        let d = date_parts.next().and_then(|s| s.parse::<u32>().ok());
        let cover_url = p
            .get("poster_path")
            .and_then(|v| v.as_str())
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .and_then(|path| safe_cinema_image_url(&format!("https://image.tmdb.org/t/p/w500{path}")));
        let score = p
            .get("vote_average")
            .and_then(|v| v.as_f64())
            .filter(|&v| v > 0.0)
            .map(|v| (v * 10.0).round().clamp(1.0, 100.0) as u8);
        let is_self = pid.to_string() == tmdb;
        let anilist_id = if is_self {
            item.anilist_id.clone()
        } else {
            format!("mv_tmdb_{pid}")
        };
        raw.push(crate::models::FranchiseEntry {
            anilist_id,
            title: title.clone(),
            english_title: Some(title),
            romaji_title: None,
            format: Some("MOVIE".to_string()),
            relation_type: if is_self { "Current" } else { "Sequel" }.to_string(),
            season_year: y,
            start_date: (y, m, d),
            total_episodes: Some(1),
            score,
            cover_url,
            genres: Vec::new(),
            description: None,
            mal_id: String::new(),
            media_kind: MediaKind::Movie,
            imdb_id: if is_self { imdb.clone() } else { None },
            tmdb_id: Some(pid.to_string()),
        });
    }
    raw.sort_by_key(|e| (e.season_year.is_none(), e.season_year.unwrap_or(9999), e.start_date.1.unwrap_or(99), e.start_date.2.unwrap_or(99), e.anilist_id.clone()));
    if raw.len() <= 1 {
        return Some(crate::models::FranchiseGraph::default());
    }
    let mut edges = Vec::new();
    for w in raw.windows(2) {
        edges.push(crate::models::FranchiseEdge {
            from_id: w[0].anilist_id.clone(),
            to_id: w[1].anilist_id.clone(),
            relation_type: "SEQUEL".to_string(),
        });
    }
    Some(crate::models::FranchiseGraph {
        entries: raw,
        edges,
    })
}

pub fn parse_cinemeta_meta_response(
    text: &str,
    fallback_kind: MediaKind,
) -> Result<(AnimeSearchResult, Vec<SeriesEpisodeMeta>)> {
    let json: serde_json::Value = serde_json::from_str(text)?;
    let Some(meta) = json.get("meta") else {
        bail!("Missing 'meta' object in Cinemeta response");
    };
    let mut item = parse_cinemeta_meta_item(meta, fallback_kind)
        .ok_or_else(|| anyhow::anyhow!("Invalid Cinemeta metadata entry"))?;

    let mut episodes: Vec<SeriesEpisodeMeta> = Vec::new();
    if item.is_series() {
        if let Some(videos) = meta.get("videos").and_then(|v| v.as_array()) {
            for v in videos {
                let season = v.get("season").and_then(|n| n.as_u64()).unwrap_or(0) as u32;
                let episode = v
                    .get("episode")
                    .or_else(|| v.get("number"))
                    .and_then(|n| n.as_u64())
                    .unwrap_or(0) as u32;
                if season == 0 || episode == 0 {
                    continue;
                }
                let token = format_season_episode_token(season, episode);
                let title = v
                    .get("name")
                    .or_else(|| v.get("title"))
                    .and_then(|s| s.as_str())
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .map(str::to_string)
                    .unwrap_or_else(|| format!("Episode {episode}"));
                let overview = v
                    .get("overview")
                    .and_then(|s| s.as_str())
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .map(str::to_string);
                let released = v
                    .get("released")
                    .and_then(|s| s.as_str())
                    .map(|s| s.chars().take(10).collect::<String>())
                    .filter(|s| !s.is_empty());
                let thumbnail = v
                    .get("thumbnail")
                    .and_then(|s| s.as_str())
                    .and_then(safe_cinema_image_url);
                episodes.push(SeriesEpisodeMeta {
                    season,
                    episode,
                    token,
                    title,
                    overview,
                    released,
                    thumbnail,
                });
            }
        }
        episodes.sort_by_key(|e| (e.season, e.episode));
        episodes.dedup_by(|a, b| a.token == b.token);
        if !episodes.is_empty() {
            item.total_episodes = Some(episodes.len() as u32);
        }
    }

    Ok((item, episodes))
}

pub fn cinemeta_fetch_meta(
    imdb_id: &str,
    kind: MediaKind,
) -> Result<(AnimeSearchResult, Vec<SeriesEpisodeMeta>)> {
    let type_str = cinemeta_type_str(kind);
    let url = format!("{CINEMETA_BASE}/meta/{type_str}/{imdb_id}.json");
    let text = http_get_text(&url, &[], 12)?;
    let (mut item, episodes) = parse_cinemeta_meta_response(&text, kind)?;
    if item.tmdb_id.is_none() {
        item.tmdb_id = resolve_tmdb_id_via_imdb(imdb_id, item.inferred_media_kind());
    }
    Ok((item, episodes))
}

fn parse_m3u8_subtitle_ref(playlist: &str, playlist_url: &str) -> RawSubtitleRef {
    static RE_URI: OnceLock<Regex> = OnceLock::new();
    static RE_LANG: OnceLock<Regex> = OnceLock::new();
    static RE_NAME: OnceLock<Regex> = OnceLock::new();
    let re_uri = RE_URI.get_or_init(|| Regex::new(r#"URI="([^"]*)""#).unwrap());
    let re_lang = RE_LANG.get_or_init(|| Regex::new(r#"LANGUAGE="([^"]*)""#).unwrap());
    let re_name = RE_NAME.get_or_init(|| Regex::new(r#"NAME="([^"]*)""#).unwrap());

    let mut ar_uri: Option<String> = None;
    let mut en_clean_uri: Option<String> = None;
    let mut en_cc_uri: Option<String> = None;

    for raw_line in playlist.lines() {
        let line = raw_line.trim();
        if !line.starts_with("#EXT-X-MEDIA:") || !line.contains("TYPE=SUBTITLES") {
            continue;
        }
        if line.contains("FORCED=YES") {
            continue;
        }
        let Some(uri) = re_uri.captures(line).and_then(|c| c.get(1)).map(|m| m.as_str()) else {
            continue;
        };
        if uri.is_empty() {
            continue;
        }
        let lang = re_lang
            .captures(line)
            .and_then(|c| c.get(1))
            .map(|m| m.as_str().to_ascii_lowercase())
            .unwrap_or_default();
        let name = re_name
            .captures(line)
            .and_then(|c| c.get(1))
            .map(|m| m.as_str().to_ascii_lowercase())
            .unwrap_or_default();
        if name.contains("forced") || lang.starts_with("forced-") {
            continue;
        }
        let abs = resolve_m3u8_url(uri, playlist_url);
        if (lang == "ar" || lang == "ara" || name.contains("arabic") || name.contains("العربية"))
            && ar_uri.is_none()
        {
            ar_uri = Some(abs);
        } else if lang == "en" || lang == "eng" || name.contains("english") {
            let is_cc = name.contains("[cc]")
                || name.contains("(cc)")
                || name.contains("sdh")
                || name.contains("closed caption")
                || name.contains("hearing impaired");
            if is_cc {
                if en_cc_uri.is_none() {
                    en_cc_uri = Some(abs);
                }
            } else if en_clean_uri.is_none() {
                en_clean_uri = Some(abs);
            }
        }
    }

    if let Some(u) = ar_uri {
        RawSubtitleRef::NativeArabic(u)
    } else if let Some(u) = en_clean_uri.or(en_cc_uri) {
        RawSubtitleRef::AutoTranslateEnglish(u)
    } else {
        RawSubtitleRef::None
    }
}

pub fn parse_vixsrc_playlist_url(embed_html: &str) -> Option<String> {
    parse_vixsrc_playlist_url_with_base(embed_html, VIXSRC_BASE)
}

pub fn parse_vixsrc_playlist_url_with_base(embed_html: &str, base_page_url: &str) -> Option<String> {
    static RE_URL: OnceLock<Regex> = OnceLock::new();
    static RE_TOK: OnceLock<Regex> = OnceLock::new();
    static RE_EXP: OnceLock<Regex> = OnceLock::new();
    let re_url = RE_URL.get_or_init(|| Regex::new(r#"url\s*:\s*['"]([^'"]+)['"]"#).unwrap());
    let re_tok = RE_TOK.get_or_init(|| Regex::new(r#"['"]token['"]\s*:\s*['"]([^'"]+)['"]"#).unwrap());
    let re_exp = RE_EXP.get_or_init(|| Regex::new(r#"['"]expires['"]\s*:\s*['"]([^'"]+)['"]"#).unwrap());

    let raw_url = re_url.captures(embed_html)?.get(1)?.as_str();
    let base_url = normalize_stream_url(base_page_url, raw_url);
    let token = re_tok.captures(embed_html)?.get(1)?.as_str();
    let expires = re_exp.captures(embed_html)?.get(1)?.as_str();
    let sep = if base_url.contains('?') { '&' } else { '?' };
    Some(format!("{base_url}{sep}token={token}&expires={expires}&lang=en"))
}

fn fetch_vixsrc_streams(
    tmdb_id: &str,
    kind: MediaKind,
    season: Option<u32>,
    episode: Option<u32>,
) -> Vec<StreamCandidate> {
    let (api_url, referer_page) = match kind {
        MediaKind::Movie => (
            format!("{VIXSRC_BASE}/api/movie/{tmdb_id}"),
            format!("{VIXSRC_BASE}/movie/{tmdb_id}"),
        ),
        MediaKind::Series | MediaKind::Anime => {
            let s = season.unwrap_or(1);
            let e = episode.unwrap_or(1);
            (
                format!("{VIXSRC_BASE}/api/tv/{tmdb_id}/{s}/{e}"),
                format!("{VIXSRC_BASE}/tv/{tmdb_id}/{s}/{e}"),
            )
        }
    };

    let Ok(api_text) = http_get_text(&api_url, &[("Referer", &referer_page)], 8) else {
        return Vec::new();
    };
    let Ok(api_json) = serde_json::from_str::<serde_json::Value>(&api_text) else {
        return Vec::new();
    };
    let Some(raw_src) = api_json.get("src").and_then(|v| v.as_str()).map(str::trim).filter(|s| !s.is_empty()) else {
        return Vec::new();
    };
    let embed_url = normalize_stream_url(VIXSRC_BASE, raw_src);
    if !embed_url.starts_with("http") {
        return Vec::new();
    }

    let Ok(embed_html) = http_get_text(&embed_url, &[("Referer", &referer_page)], 8) else {
        return Vec::new();
    };
    let Some(pl_url) = parse_vixsrc_playlist_url_with_base(&embed_html, &embed_url) else {
        return Vec::new();
    };
    let embed_origin = {
        let o = extract_origin(&embed_url);
        if o.is_empty() { VIXSRC_BASE.to_string() } else { o }
    };
    let Ok((final_url, m3u8)) = http_get_text_with_final_url(
        &pl_url,
        &[("Referer", &embed_url), ("Origin", &embed_origin)],
        8,
    ) else {
        return Vec::new();
    };
    if !m3u8.contains("#EXTM3U") {
        return Vec::new();
    }

    let sub_ref = parse_m3u8_subtitle_ref(&m3u8, &final_url);
    let variants = parse_miruro_m3u8(&m3u8, &final_url);
    let mut out: Vec<StreamCandidate> = Vec::new();
    if let Some((audio_url, list)) = variants {
        for (quality, video_url) in list {
            out.push(StreamCandidate {
                quality,
                server: "VixSrc".to_string(),
                video_url,
                referer: embed_url.clone(),
                origin: embed_origin.clone(),
                is_hls: true,
                audio_url: audio_url.clone(),
                subtitle: sub_ref.clone(),
                skip_times: String::new(),
                user_agent: DEFAULT_USER_AGENT.to_string(),
            });
        }
    }
    if !out.iter().any(|c| c.video_url == final_url) {
        out.push(StreamCandidate {
            quality: "Auto".to_string(),
            server: "VixSrc HLS".to_string(),
            video_url: final_url,
            referer: embed_url,
            origin: embed_origin,
            is_hls: true,
            audio_url: String::new(),
            subtitle: sub_ref,
            skip_times: String::new(),
            user_agent: DEFAULT_USER_AGENT.to_string(),
        });
    }
    out
}

fn url_encode_component(s: &str) -> String {
    utf8_percent_encode(s, NON_ALPHANUMERIC).to_string()
}

pub fn parse_vidsrc_buzz_q(html: &str) -> Option<serde_json::Value> {
    extract_json_object_after(html, "var Q =")
        .or_else(|| extract_json_object_after(html, "var Q="))
}

fn is_acceptable_server_lang(lang: &str) -> bool {
    let l = lang.trim().to_ascii_lowercase();
    l.is_empty()
        || l == "english"
        || l == "en"
        || l == "eng"
        || l == "multi"
        || l == "original"
        || l == "auto"
        || l == "default"
        || l == "sub"
}

fn vidsrc_buzz_subs_type<'a>(q: &'a serde_json::Value, kind: MediaKind) -> &'a str {
    q.get("type")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| if kind == MediaKind::Movie { "movie" } else { "tv" })
}

fn fetch_vidsrc_buzz_streams(
    id_for_embed: &str,
    imdb_id: Option<&str>,
    kind: MediaKind,
    season: Option<u32>,
    episode: Option<u32>,
) -> Vec<StreamCandidate> {
    let embed_url = match kind {
        MediaKind::Movie => format!("{VIDSRC_BUZZ_BASE}/embed/movie/{id_for_embed}"),
        MediaKind::Series | MediaKind::Anime => {
            let s = season.unwrap_or(1);
            let e = episode.unwrap_or(1);
            format!("{VIDSRC_BUZZ_BASE}/embed/tv/{id_for_embed}/{s}/{e}")
        }
    };
    let Ok(html) = http_get_text(&embed_url, &[("Referer", "https://www.2embed.cc/")], 8) else {
        return Vec::new();
    };
    let Some(q) = parse_vidsrc_buzz_q(&html) else {
        return Vec::new();
    };
    let Some(token) = q.get("t").and_then(|v| v.as_str()).filter(|s| !s.is_empty()) else {
        return Vec::new();
    };
    let q_id = q
        .get("id")
        .and_then(|v| v.as_str())
        .or(imdb_id)
        .unwrap_or(id_for_embed);
    let type_str = vidsrc_buzz_subs_type(&q, kind);
    let s_num = season.unwrap_or(0);
    let e_num = episode.unwrap_or(0);

    let servers: Vec<(String, String)> = q
        .pointer("/ssr/servers")
        .and_then(|v| v.as_array())
        .map(|arr| {
            arr.iter()
                .filter_map(|srv| {
                    let name = srv.get("name").and_then(|v| v.as_str())?.trim().to_string();
                    let lang = srv.get("lang").and_then(|v| v.as_str()).unwrap_or("");
                    if !is_acceptable_server_lang(lang) {
                        return None;
                    }
                    let sref = srv.get("ref").and_then(|v| v.as_str())?.trim().to_string();
                    if name.is_empty() || sref.is_empty() {
                        return None;
                    }
                    Some((name, sref))
                })
                .take(8)
                .collect()
        })
        .unwrap_or_default();

    if servers.is_empty() {
        return Vec::new();
    }

    let token_enc = url_encode_component(token);
    let (sub_ref, server_results) = std::thread::scope(|scope| {
        let sub_handle = scope.spawn(|| -> RawSubtitleRef {
            let subs_url = format!(
                "{VIDSRC_BUZZ_BASE}/pl/api.php?a=subs&type={type_str}&id={}&s={s_num}&e={e_num}&t={token_enc}",
                url_encode_component(q_id)
            );
            let Ok(txt) = http_get_text(&subs_url, &[("Referer", &embed_url)], 7) else {
                return RawSubtitleRef::None;
            };
            let Ok(json) = serde_json::from_str::<serde_json::Value>(&txt) else {
                return RawSubtitleRef::None;
            };
            let Some(arr) = json.get("subs").and_then(|v| v.as_array()) else {
                return RawSubtitleRef::None;
            };
            let mut ar_url = None;
            let mut en_clean_url = None;
            let mut en_cc_url = None;
            for entry in arr {
                let label = entry.get("label").and_then(|v| v.as_str()).unwrap_or("").to_ascii_lowercase();
                let lang = entry.get("lang").and_then(|v| v.as_str()).unwrap_or("").to_ascii_lowercase();
                let cc = entry.get("cc").and_then(|v| v.as_str()).unwrap_or("").to_ascii_lowercase();
                let direct_u = entry
                    .get("url")
                    .and_then(|v| v.as_str())
                    .filter(|s| !s.is_empty())
                    .map(|u| normalize_stream_url(VIDSRC_BUZZ_BASE, u));
                let sref = entry.get("ref").and_then(|v| v.as_str()).filter(|s| !s.is_empty());
                let resolved = if let Some(u) = direct_u {
                    u
                } else if let Some(r) = sref {
                    format!("{VIDSRC_BUZZ_BASE}/pl/api.php?a=sub&ref={}", url_encode_component(r))
                } else {
                    continue;
                };
                if (lang == "ar" || lang == "arabic" || label.contains("arabic") || cc == "ar" || cc == "sa")
                    && ar_url.is_none()
                {
                    ar_url = Some(resolved);
                } else if lang == "en" || lang == "english" || label.contains("english") || cc == "us" || cc == "gb" {
                    let is_cc = label.contains("[cc]")
                        || label.contains("(cc)")
                        || label.contains("sdh")
                        || label.contains("hearing impaired")
                        || label.contains("closed caption");
                    if is_cc {
                        if en_cc_url.is_none() {
                            en_cc_url = Some(resolved);
                        }
                    } else if en_clean_url.is_none() {
                        en_clean_url = Some(resolved);
                    }
                }
            }
            if let Some(u) = ar_url {
                RawSubtitleRef::NativeArabic(u)
            } else if let Some(u) = en_clean_url.or(en_cc_url) {
                RawSubtitleRef::AutoTranslateEnglish(u)
            } else {
                RawSubtitleRef::None
            }
        });

        let handles: Vec<_> = servers
            .iter()
            .map(|(name, sref)| {
                let name = name.clone();
                let sref_enc = url_encode_component(sref);
                let token_enc_c = token_enc.clone();
                let embed_c = embed_url.clone();
                scope.spawn(move || -> Option<(String, String)> {
                    let play_url =
                        format!("{VIDSRC_BUZZ_BASE}/pl/api.php?a=play&ref={sref_enc}&t={token_enc_c}");
                    let txt = http_get_text(&play_url, &[("Referer", &embed_c)], 7).ok()?;
                    let json: serde_json::Value = serde_json::from_str(&txt).ok()?;
                    let raw_u = json.get("url").and_then(|v| v.as_str()).map(str::trim).filter(|s| !s.is_empty())?;
                    let full_u = normalize_stream_url(VIDSRC_BUZZ_BASE, raw_u);
                    if !full_u.starts_with("http") {
                        return None;
                    }
                    Some((name, full_u))
                })
            })
            .collect();

        let sub = sub_handle.join().unwrap_or(RawSubtitleRef::None);
        let res: Vec<(String, String)> = handles
            .into_iter()
            .filter_map(|h| h.join().ok().flatten())
            .collect();
        (sub, res)
    });

    let mut out = Vec::new();
    for (srv_name, stream_url) in server_results {
        let lower_url = stream_url.to_ascii_lowercase();
        if lower_url.contains(".mp4") || lower_url.contains(".mkv") || lower_url.contains(".webm") {
            let cand = StreamCandidate {
                quality: "Auto".to_string(),
                server: srv_name,
                video_url: stream_url,
                referer: embed_url.clone(),
                origin: VIDSRC_BUZZ_BASE.to_string(),
                is_hls: false,
                audio_url: String::new(),
                subtitle: sub_ref.clone(),
                skip_times: String::new(),
                user_agent: DEFAULT_USER_AGENT.to_string(),
            };
            if matches!(probe_cinema_candidate(&cand, 5), StreamProbeOutcome::ValidProgressive) {
                out.push(cand);
            }
            continue;
        }

        let Ok((final_url, body)) = http_get_text_with_final_url(
            &stream_url,
            &[("Referer", &embed_url), ("Origin", VIDSRC_BUZZ_BASE)],
            7,
        ) else {
            continue;
        };

        if body.contains("#EXTM3U") {
            if let Some((audio_url, variants)) = parse_miruro_m3u8(&body, &final_url) {
                let m3u8_sub = parse_m3u8_subtitle_ref(&body, &final_url);
                let chosen_sub = if matches!(m3u8_sub, RawSubtitleRef::NativeArabic(_)) {
                    m3u8_sub
                } else if !matches!(sub_ref, RawSubtitleRef::None) {
                    sub_ref.clone()
                } else {
                    m3u8_sub
                };
                for (quality, vurl) in variants {
                    out.push(StreamCandidate {
                        quality,
                        server: srv_name.clone(),
                        video_url: vurl,
                        referer: embed_url.clone(),
                        origin: VIDSRC_BUZZ_BASE.to_string(),
                        is_hls: true,
                        audio_url: audio_url.clone(),
                        subtitle: chosen_sub.clone(),
                        skip_times: String::new(),
                        user_agent: DEFAULT_USER_AGENT.to_string(),
                    });
                }
            }
        } else {
            let extracted = extract_direct_media_from_html(&body, &final_url);
            let page_origin = {
                let o = extract_origin(&final_url);
                if o.is_empty() { VIDSRC_BUZZ_BASE.to_string() } else { o }
            };
            for (media_url, is_hls) in extracted {
                if is_hls {
                    if let Ok((sub_final, sub_body)) = http_get_text_with_final_url(
                        &media_url,
                        &[("Referer", &final_url), ("Origin", &page_origin)],
                        6,
                    ) {
                        if sub_body.contains("#EXTM3U") {
                            if let Some((audio_url, variants)) = parse_miruro_m3u8(&sub_body, &sub_final) {
                                let m3u8_sub = parse_m3u8_subtitle_ref(&sub_body, &sub_final);
                                let chosen_sub = if matches!(m3u8_sub, RawSubtitleRef::NativeArabic(_)) {
                                    m3u8_sub
                                } else if !matches!(sub_ref, RawSubtitleRef::None) {
                                    sub_ref.clone()
                                } else {
                                    m3u8_sub
                                };
                                for (quality, vurl) in variants {
                                    out.push(StreamCandidate {
                                        quality,
                                        server: srv_name.clone(),
                                        video_url: vurl,
                                        referer: final_url.clone(),
                                        origin: page_origin.clone(),
                                        is_hls: true,
                                        audio_url: audio_url.clone(),
                                        subtitle: chosen_sub.clone(),
                                        skip_times: String::new(),
                                        user_agent: DEFAULT_USER_AGENT.to_string(),
                                    });
                                }
                            }
                        }
                    }
                } else {
                    let cand = StreamCandidate {
                        quality: "Auto".to_string(),
                        server: srv_name.clone(),
                        video_url: media_url,
                        referer: final_url.clone(),
                        origin: page_origin.clone(),
                        is_hls: false,
                        audio_url: String::new(),
                        subtitle: sub_ref.clone(),
                        skip_times: String::new(),
                        user_agent: DEFAULT_USER_AGENT.to_string(),
                    };
                    if matches!(probe_cinema_candidate(&cand, 5), StreamProbeOutcome::ValidProgressive) {
                        out.push(cand);
                    }
                }
            }
        }
    }
    out
}

fn fetch_vidsrc_su_streams(
    tmdb_id: &str,
    kind: MediaKind,
    season: Option<u32>,
    episode: Option<u32>,
) -> Vec<StreamCandidate> {
    static RE_SRV_URL: OnceLock<Regex> = OnceLock::new();
    let re_srv = RE_SRV_URL.get_or_init(|| {
        Regex::new(r#"(?i)(?:label|name)\s*:\s*["']([^"']+)["'][^}]{0,200}?url\s*:\s*["']([^"']+)["']"#).unwrap()
    });
    let embed_url = match kind {
        MediaKind::Movie => format!("{VIDSRC_SU_BASE}/embed/movie/{tmdb_id}"),
        MediaKind::Series | MediaKind::Anime => {
            let s = season.unwrap_or(1);
            let e = episode.unwrap_or(1);
            format!("{VIDSRC_SU_BASE}/embed/tv/{tmdb_id}/{s}/{e}")
        }
    };
    let Ok((final_embed, html)) = http_get_text_with_final_url(&embed_url, &[("Referer", VIDSRC_SU_BASE)], 7) else {
        return Vec::new();
    };
    let embed_origin = {
        let o = extract_origin(&final_embed);
        if o.is_empty() { VIDSRC_SU_BASE.to_string() } else { o }
    };
    let mut seen_urls = HashSet::new();
    let mut targets: Vec<(String, String)> = Vec::new();
    for cap in re_srv.captures_iter(&html) {
        let srv = cap.get(1).map(|m| m.as_str().trim()).filter(|s| !s.is_empty()).unwrap_or("VidSrc.su").to_string();
        let raw_u = cap.get(2).map(|m| m.as_str()).unwrap_or("").replace("\\/", "/");
        let u = normalize_stream_url(&final_embed, &raw_u);
        if u.starts_with("http") && seen_urls.insert(u.clone()) {
            targets.push((u, srv));
        }
    }
    for (u, is_hls) in extract_direct_media_from_html(&html, &final_embed) {
        if is_hls && seen_urls.insert(u.clone()) {
            targets.push((u, "VidSrc.su".to_string()));
        }
    }
    let mut out = Vec::new();
    for (pl_url, srv_name) in targets.into_iter().take(6) {
        let Ok((final_pl, body)) = http_get_text_with_final_url(
            &pl_url,
            &[("Referer", &final_embed), ("Origin", &embed_origin)],
            6,
        ) else {
            continue;
        };
        if !body.contains("#EXTM3U") {
            continue;
        }
        let sub_ref = parse_m3u8_subtitle_ref(&body, &final_pl);
        if let Some((audio_url, variants)) = parse_miruro_m3u8(&body, &final_pl) {
            for (quality, vurl) in variants {
                out.push(StreamCandidate {
                    quality,
                    server: srv_name.clone(),
                    video_url: vurl,
                    referer: final_embed.clone(),
                    origin: embed_origin.clone(),
                    is_hls: true,
                    audio_url: audio_url.clone(),
                    subtitle: sub_ref.clone(),
                    skip_times: String::new(),
                    user_agent: DEFAULT_USER_AGENT.to_string(),
                });
            }
        }
    }
    out
}

fn fetch_vidsrc_xyz_streams(
    imdb_id: Option<&str>,
    tmdb_id: Option<&str>,
    kind: MediaKind,
    season: Option<u32>,
    episode: Option<u32>,
) -> Vec<StreamCandidate> {
    static RE_IFRAME: OnceLock<Regex> = OnceLock::new();
    let re_iframe = RE_IFRAME.get_or_init(|| {
        Regex::new(r#"(?i)<iframe[^>]+src=["']([^"']+)["']"#).unwrap()
    });
    let Some(lookup_id) = imdb_id.or(tmdb_id) else {
        return Vec::new();
    };
    let embed_url = match kind {
        MediaKind::Movie => format!("{VIDSRC_XYZ_BASE}/embed/movie/{lookup_id}"),
        MediaKind::Series | MediaKind::Anime => {
            let s = season.unwrap_or(1);
            let e = episode.unwrap_or(1);
            format!("{VIDSRC_XYZ_BASE}/embed/tv/{lookup_id}/{s}-{e}")
        }
    };
    let Ok((page1_url, html1)) = http_get_text_with_final_url(&embed_url, &[("Referer", VIDSRC_XYZ_BASE)], 7) else {
        return Vec::new();
    };

    let mut out = Vec::new();
    let collect_from_page = |html: &str, page_url: &str, referer_url: &str, out: &mut Vec<StreamCandidate>| {
        let page_origin = {
            let o = extract_origin(referer_url);
            if o.is_empty() { VIDSRC_XYZ_BASE.to_string() } else { o }
        };
        for (media_url, is_hls) in extract_direct_media_from_html(html, page_url) {
            if is_hls {
                if let Ok((pl_final, pl_body)) = http_get_text_with_final_url(
                    &media_url,
                    &[("Referer", page_url), ("Origin", &page_origin)],
                    6,
                ) {
                    if pl_body.contains("#EXTM3U") {
                        let sub_ref = parse_m3u8_subtitle_ref(&pl_body, &pl_final);
                        if let Some((audio_url, variants)) = parse_miruro_m3u8(&pl_body, &pl_final) {
                            for (quality, vurl) in variants {
                                out.push(StreamCandidate {
                                    quality,
                                    server: "VidSrc.xyz".to_string(),
                                    video_url: vurl,
                                    referer: page_url.to_string(),
                                    origin: page_origin.clone(),
                                    is_hls: true,
                                    audio_url: audio_url.clone(),
                                    subtitle: sub_ref.clone(),
                                    skip_times: String::new(),
                                    user_agent: DEFAULT_USER_AGENT.to_string(),
                                });
                            }
                        }
                    }
                }
            } else {
                let cand = StreamCandidate {
                    quality: "Auto".to_string(),
                    server: "VidSrc.xyz".to_string(),
                    video_url: media_url,
                    referer: page_url.to_string(),
                    origin: page_origin.clone(),
                    is_hls: false,
                    audio_url: String::new(),
                    subtitle: RawSubtitleRef::None,
                    skip_times: String::new(),
                    user_agent: DEFAULT_USER_AGENT.to_string(),
                };
                if matches!(probe_cinema_candidate(&cand, 5), StreamProbeOutcome::ValidProgressive) {
                    out.push(cand);
                }
            }
        }
    };

    collect_from_page(&html1, &page1_url, &embed_url, &mut out);
    if !out.is_empty() {
        return out;
    }

    let mut seen_iframes = HashSet::new();
    let iframe_urls: Vec<String> = re_iframe
        .captures_iter(&html1)
        .filter_map(|c| c.get(1).map(|m| normalize_stream_url(&page1_url, m.as_str())))
        .filter(|u| u.starts_with("http") && seen_iframes.insert(u.clone()))
        .take(3)
        .collect();
    for if_url in iframe_urls {
        let Ok((page2_url, html2)) = http_get_text_with_final_url(&if_url, &[("Referer", &page1_url)], 6) else {
            continue;
        };
        collect_from_page(&html2, &page2_url, &page1_url, &mut out);
        if !out.is_empty() {
            break;
        }
        if let Some(nested) = re_iframe
            .captures(&html2)
            .and_then(|c| c.get(1))
            .map(|m| normalize_stream_url(&page2_url, m.as_str()))
            .filter(|u| u.starts_with("http"))
        {
            if let Ok((page3_url, html3)) = http_get_text_with_final_url(&nested, &[("Referer", &page2_url)], 6) {
                collect_from_page(&html3, &page3_url, &page2_url, &mut out);
                if !out.is_empty() {
                    break;
                }
            }
        }
    }
    out
}

pub fn fetch_cinema_streams(item: &AnimeSearchResult, ep_no: &str) -> Result<Vec<StreamCandidate>> {
    let kind = item.inferred_media_kind();
    let ids = resolve_cinema_ids(item);
    let imdb_opt = ids.imdb_id;
    let tmdb_opt = ids.tmdb_id;

    let (season, episode) = if kind == MediaKind::Series {
        parse_season_episode_token(ep_no).or_else(|| {
            ep_no.trim().parse::<u32>().ok().map(|e| (1, e))
        }).unwrap_or((1, 1))
    } else {
        (0, 0)
    };
    let s_opt = (kind == MediaKind::Series).then_some(season);
    let e_opt = (kind == MediaKind::Series).then_some(episode);

    let primary_buzz_id = imdb_opt
        .as_deref()
        .or(tmdb_opt.as_deref())
        .ok_or_else(|| anyhow::anyhow!("Missing IMDb/TMDB identifier for '{}'", item.title))?
        .to_string();
    let alt_buzz_id = if imdb_opt.is_some() && tmdb_opt.is_some() && imdb_opt != tmdb_opt {
        tmdb_opt.clone()
    } else {
        None
    };

    let (mut vix_cands, buzz_cands) = std::thread::scope(|scope| {
        let h_vix = tmdb_opt.as_deref().map(|tid| {
            scope.spawn(move || fetch_vixsrc_streams(tid, kind, s_opt, e_opt))
        });
        let imdb_ref = imdb_opt.as_deref();
        let buzz_ref = primary_buzz_id.as_str();
        let alt_buzz_ref = alt_buzz_id.as_deref();
        let h_buzz = scope.spawn(move || {
            let primary = fetch_vidsrc_buzz_streams(buzz_ref, imdb_ref, kind, s_opt, e_opt);
            if primary.is_empty() {
                if let Some(alt) = alt_buzz_ref {
                    return fetch_vidsrc_buzz_streams(alt, imdb_ref, kind, s_opt, e_opt);
                }
            }
            primary
        });

        let vix = h_vix.map(|h| h.join().unwrap_or_default()).unwrap_or_default();
        let buzz = h_buzz.join().unwrap_or_default();
        (vix, buzz)
    });

    vix_cands.extend(buzz_cands);
    if vix_cands.is_empty() {
        bail!("No playable streams found for '{}' ({ep_no}).", item.title);
    }

    // Sort highest resolution first, then session host health, then Arabic subs
    vix_cands.sort_by(|a, b| {
        let ar = a.quality_rank();
        let br = b.quality_rank();
        br.cmp(&ar)
            .then_with(|| score_for_url(&b.video_url).cmp(&score_for_url(&a.video_url)))
            .then_with(|| b.subtitle.is_native_arabic().cmp(&a.subtitle.is_native_arabic()))
    });

    // Dedup exact same video URL
    let mut seen = HashSet::new();
    vix_cands.retain(|c| seen.insert(c.video_url.clone()));

    let _ = select_quality_index(&vix_cands, "best");
    Ok(vix_cands)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_season_episode_tokens() {
        assert_eq!(parse_season_episode_token("S01E05"), Some((1, 5)));
        assert_eq!(parse_season_episode_token("s12e104"), Some((12, 104)));
        assert_eq!(parse_season_episode_token("2x09"), Some((2, 9)));
        assert_eq!(parse_season_episode_token("1"), None);
        assert_eq!(format_season_episode_token(1, 5), "S01E05");
    }

    #[test]
    fn parses_cinemeta_movie_and_series_meta() {
        let movie_json = r#"{
            "meta": {
                "id": "tt0133093",
                "imdb_id": "tt0133093",
                "moviedb_id": 603,
                "type": "movie",
                "name": "The Matrix",
                "year": "1999",
                "imdbRating": "8.7",
                "genres": ["Action", "Sci-Fi"],
                "poster": "https://images.metahub.space/poster/small/tt0133093/img",
                "background": "https://images.metahub.space/background/medium/tt0133093/img",
                "description": "A computer hacker learns about reality."
            }
        }"#;
        let (m, eps) = parse_cinemeta_meta_response(movie_json, MediaKind::Movie).unwrap();
        assert_eq!(m.anilist_id, "mv_tt0133093");
        assert_eq!(m.tmdb_id.as_deref(), Some("603"));
        assert_eq!(m.imdb_id.as_deref(), Some("tt0133093"));
        assert_eq!(m.score, Some(87));
        assert_eq!(m.season_year, Some(1999));
        assert!(m.is_movie());
        assert!(eps.is_empty());

        let series_json = r#"{
            "meta": {
                "id": "tt0903747",
                "type": "series",
                "name": "Breaking Bad",
                "moviedb_id": 1396,
                "videos": [
                    {"season": 0, "episode": 1, "title": "Special"},
                    {"season": 2, "episode": 1, "name": "Seven Thirty-Seven"},
                    {"season": 1, "episode": 2, "name": "Cat's in the Bag..."},
                    {"season": 1, "episode": 1, "name": "Pilot"}
                ]
            }
        }"#;
        let (s, seps) = parse_cinemeta_meta_response(series_json, MediaKind::Series).unwrap();
        assert_eq!(s.anilist_id, "tv_tt0903747");
        assert!(s.is_series());
        assert_eq!(seps.len(), 3);
        assert_eq!(seps[0].token, "S01E01");
        assert_eq!(seps[1].token, "S01E02");
        assert_eq!(seps[2].token, "S02E01");
    }

    #[test]
    fn parses_vixsrc_and_vidsrc_buzz_snippets() {
        let embed = r#"
        window.masterPlaylist = {
            params: {
                'token': 'abc123',
                'expires': '1800000000',
                'asn': '',
            },
            url: 'https://vixsrc.to/playlist/214325',
        }
        "#;
        assert_eq!(
            parse_vixsrc_playlist_url(embed).as_deref(),
            Some("https://vixsrc.to/playlist/214325?token=abc123&expires=1800000000&lang=en")
        );

        let buzz_html = r#"<script>var Q = {"type":"movie","id":"tt0133093","t":"tok123"};
</script>"#;
        let q = parse_vidsrc_buzz_q(buzz_html).unwrap();
        assert_eq!(q.get("t").and_then(|v| v.as_str()), Some("tok123"));
        assert_eq!(vidsrc_buzz_subs_type(&q, MediaKind::Movie), "movie");

        let buzz_tv_no_type = serde_json::json!({"id":"tt0903747","t":"tok456"});
        assert_eq!(vidsrc_buzz_subs_type(&buzz_tv_no_type, MediaKind::Series), "tv");
    }

    #[test]
    fn infers_cinemeta_series_status_and_builds_filter_urls() {
        let ongoing = serde_json::json!({"type": "series", "releaseInfo": "2022-"});
        assert_eq!(
            infer_cinemeta_status(&ongoing, MediaKind::Series),
            Some(MediaStatusFilter::Ongoing)
        );
        let ended = serde_json::json!({"type": "series", "releaseInfo": "2008-2013"});
        assert_eq!(
            infer_cinemeta_status(&ended, MediaKind::Series),
            Some(MediaStatusFilter::Completed)
        );
        let movie = serde_json::json!({"type": "movie", "releaseInfo": "2024"});
        assert_eq!(infer_cinemeta_status(&movie, MediaKind::Movie), None);

        let mut f = SearchFilters::default();
        f.set_media_type(MediaFilter::Movie);
        f.toggle_genre("Sci-Fi");
        f.sort = SearchSort::TopRated;
        assert_eq!(
            cinemeta_filtered_discover_url(MediaKind::Movie, &f, 50),
            "https://v3-cinemeta.strem.io/catalog/movie/imdbRating/genre=Sci-Fi&skip=50.json"
        );

        let mut f_year = SearchFilters::default();
        f_year.set_media_type(MediaFilter::Series);
        f_year.year = YearFilter::Exact(2025);
        assert_eq!(
            cinemeta_filtered_discover_url(MediaKind::Series, &f_year, 0),
            "https://v3-cinemeta.strem.io/catalog/series/year/genre=2025.json"
        );
    }

    #[test]
    fn normalizes_stream_urls_parses_balanced_q_double_quotes_and_prioritizes_failover() {
        assert_eq!(
            normalize_stream_url("https://vixsrc.to/embed/1", "//cdn.example.com/p.m3u8"),
            "https://cdn.example.com/p.m3u8"
        );
        assert_eq!(
            normalize_stream_url("https://vixsrc.to/embed/1", "/playlist/123"),
            "https://vixsrc.to/playlist/123"
        );

        let double_quoted_embed = r#"window.masterPlaylist = { params: { "token": "tok2", "expires": "1900000000" }, url: "//cdn.vixsrc.to/playlist/99" };"#;
        assert_eq!(
            parse_vixsrc_playlist_url_with_base(double_quoted_embed, "https://vixsrc.to/embed/99").as_deref(),
            Some("https://cdn.vixsrc.to/playlist/99?token=tok2&expires=1900000000&lang=en")
        );

        let buzz_semicolon_in_str = r#"<script>var Q = {"type":"movie","id":"tt0133093","title":"A;B","t":"tok;xyz"}; var Z = 1;</script>"#;
        let q = parse_vidsrc_buzz_q(buzz_semicolon_in_str).expect("balanced Q parse");
        assert_eq!(q.get("t").and_then(|v| v.as_str()), Some("tok;xyz"));

        let html = r#"<script>player.setup({file: "https:\/\/cdn.example.net\/stream\/master.m3u8?k=1"});</script>"#;
        let extracted = extract_direct_media_from_html(html, "https://embed.example.com/e/1");
        assert_eq!(
            extracted,
            vec![("https://cdn.example.net/stream/master.m3u8?k=1".to_string(), true)]
        );

        let mk = |q: &str, srv: &str, url: &str| StreamCandidate {
            quality: q.to_string(),
            server: srv.to_string(),
            video_url: url.to_string(),
            referer: String::new(),
            origin: String::new(),
            is_hls: true,
            audio_url: String::new(),
            subtitle: RawSubtitleRef::None,
            skip_times: String::new(),
            user_agent: String::new(),
        };
        let cands = vec![
            mk("1080p", "VixSrc", "https://bad.invalid/1080.m3u8"),
            mk("720p", "VixSrc", "https://bad.invalid/720.m3u8"),
            mk("1080p", "VidSrc.su", "https://good.invalid/1080.m3u8"),
        ];
        record_host_failure("https://bad.invalid/1080.m3u8");
        record_host_success("https://good.invalid/1080.m3u8");
        let order = prioritize_failover_order(&cands, 0);
        assert_eq!(order, vec![0, 2, 1]);
    }
}
