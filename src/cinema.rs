use crate::discovery::{
    ItemFilterMeta, MediaStatusFilter, SearchFilters, SearchSort, YearFilter,
    apply_client_filters_and_sort, cinemeta_genre_for_key, matches_item_filters,
    normalize_media_status,
};
use crate::http::http_get_text;
use crate::miruro::{encode_query, parse_miruro_m3u8, resolve_m3u8_url, select_quality_index};
use crate::models::{
    AnimeSearchResult, DiscoveryCategory, DiscoveryFeed, MediaFilter, MediaKind, RawSubtitleRef,
    SeriesEpisodeMeta, StreamCandidate,
};
use anyhow::{Result, bail};
use percent_encoding::{NON_ALPHANUMERIC, utf8_percent_encode};
use regex::Regex;
use std::collections::{HashMap, HashSet};
use std::sync::OnceLock;

pub const CINEMETA_BASE: &str = "https://v3-cinemeta.strem.io";
pub const VIXSRC_BASE: &str = "https://vixsrc.to";
pub const VIDSRC_BUZZ_BASE: &str = "https://vidsrc.buzz";
pub const TMDB_PROXY_BASE: &str = "https://themoviedb.vidsrc.su/api/tmdb";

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
        if !t.is_empty() {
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
                let status = infer_cinemeta_status(m, item.inferred_media_kind());
                let pop = if matches!(filters.effective_sort(false), SearchSort::MostPopular) {
                    Some((1_000_000usize.saturating_sub(start_skip + idx)) as u32)
                } else {
                    None
                };
                let item_meta = ItemFilterMeta {
                    status,
                    popularity: pop,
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
            let status = infer_cinemeta_status(m, item.inferred_media_kind());
            meta_map.insert(
                item.anilist_id.clone(),
                ItemFilterMeta {
                    status,
                    popularity: None,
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
    static RE_URL: OnceLock<Regex> = OnceLock::new();
    static RE_TOK: OnceLock<Regex> = OnceLock::new();
    static RE_EXP: OnceLock<Regex> = OnceLock::new();
    let re_url = RE_URL.get_or_init(|| Regex::new(r#"url:\s*'([^']+)'"#).unwrap());
    let re_tok = RE_TOK.get_or_init(|| Regex::new(r#"'token':\s*'([^']+)'"#).unwrap());
    let re_exp = RE_EXP.get_or_init(|| Regex::new(r#"'expires':\s*'([^']+)'"#).unwrap());

    let base_url = re_url.captures(embed_html)?.get(1)?.as_str();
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

    let Ok(api_text) = http_get_text(&api_url, &[("Referer", &referer_page)], 10) else {
        return Vec::new();
    };
    let Ok(api_json) = serde_json::from_str::<serde_json::Value>(&api_text) else {
        return Vec::new();
    };
    let Some(raw_src) = api_json.get("src").and_then(|v| v.as_str()).filter(|s| !s.is_empty()) else {
        return Vec::new();
    };
    let embed_url = if raw_src.starts_with("http") {
        raw_src.to_string()
    } else {
        format!("{VIXSRC_BASE}{raw_src}")
    };

    let Ok(embed_html) = http_get_text(&embed_url, &[("Referer", &referer_page)], 10) else {
        return Vec::new();
    };
    let Some(pl_url) = parse_vixsrc_playlist_url(&embed_html) else {
        return Vec::new();
    };
    let Ok(m3u8) = http_get_text(
        &pl_url,
        &[("Referer", &embed_url), ("Origin", VIXSRC_BASE)],
        10,
    ) else {
        return Vec::new();
    };

    let sub_ref = parse_m3u8_subtitle_ref(&m3u8, &pl_url);
    let Some((audio_url, variants)) = parse_miruro_m3u8(&m3u8, &pl_url) else {
        return Vec::new();
    };

    variants
        .into_iter()
        .map(|(quality, video_url)| StreamCandidate {
            quality,
            server: "VixSrc".to_string(),
            video_url,
            referer: embed_url.clone(),
            origin: VIXSRC_BASE.to_string(),
            is_hls: true,
            audio_url: audio_url.clone(),
            subtitle: sub_ref.clone(),
            skip_times: String::new(),
        })
        .collect()
}

fn url_encode_component(s: &str) -> String {
    utf8_percent_encode(s, NON_ALPHANUMERIC).to_string()
}

pub fn parse_vidsrc_buzz_q(html: &str) -> Option<serde_json::Value> {
    let marker = "var Q = ";
    let idx = html.find(marker)?;
    let rest = &html[idx + marker.len()..];
    let end = rest.find(";\n").or_else(|| rest.find(";\r\n")).or_else(|| rest.find(';'))?;
    serde_json::from_str::<serde_json::Value>(rest[..end].trim()).ok()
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
    let Ok(html) = http_get_text(&embed_url, &[("Referer", "https://www.2embed.cc/")], 10) else {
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
                    if !lang.is_empty() && !lang.eq_ignore_ascii_case("english") {
                        return None;
                    }
                    let sref = srv.get("ref").and_then(|v| v.as_str())?.trim().to_string();
                    Some((name, sref))
                })
                .take(4)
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
            let Ok(txt) = http_get_text(&subs_url, &[("Referer", &embed_url)], 8) else {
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
                let direct_u = entry.get("url").and_then(|v| v.as_str()).filter(|s| !s.is_empty());
                let sref = entry.get("ref").and_then(|v| v.as_str()).filter(|s| !s.is_empty());
                let resolved = if let Some(u) = direct_u {
                    u.to_string()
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
                    let raw_u = json.get("url").and_then(|v| v.as_str()).filter(|s| !s.is_empty())?;
                    let full_u = if raw_u.starts_with("http") {
                        raw_u.to_string()
                    } else {
                        format!("{VIDSRC_BUZZ_BASE}{raw_u}")
                    };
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
        if let Ok(m3u8) = http_get_text(
            &stream_url,
            &[("Referer", &embed_url), ("Origin", VIDSRC_BUZZ_BASE)],
            7,
        ) {
            if m3u8.contains("#EXTM3U") {
                if let Some((audio_url, variants)) = parse_miruro_m3u8(&m3u8, &stream_url) {
                    let m3u8_sub = parse_m3u8_subtitle_ref(&m3u8, &stream_url);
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
                        });
                    }
                    continue;
                }
            }
        }
        out.push(StreamCandidate {
            quality: "Auto".to_string(),
            server: srv_name,
            video_url: stream_url,
            referer: embed_url.clone(),
            origin: VIDSRC_BUZZ_BASE.to_string(),
            is_hls: true,
            audio_url: String::new(),
            subtitle: sub_ref.clone(),
            skip_times: String::new(),
        });
    }
    out
}

pub fn fetch_cinema_streams(item: &AnimeSearchResult, ep_no: &str) -> Result<Vec<StreamCandidate>> {
    let kind = item.inferred_media_kind();
    let imdb_opt = extract_imdb_id_from_result(item);
    let mut tmdb_opt = item.tmdb_id.clone().filter(|s| !s.trim().is_empty());

    if tmdb_opt.is_none() {
        if let Some(ref imdb) = imdb_opt {
            if let Ok((meta_item, _)) = cinemeta_fetch_meta(imdb, kind) {
                tmdb_opt = meta_item.tmdb_id;
            }
        }
    }

    let (season, episode) = if kind == MediaKind::Series {
        parse_season_episode_token(ep_no).or_else(|| {
            ep_no.trim().parse::<u32>().ok().map(|e| (1, e))
        }).unwrap_or((1, 1))
    } else {
        (0, 0)
    };
    let s_opt = (kind == MediaKind::Series).then_some(season);
    let e_opt = (kind == MediaKind::Series).then_some(episode);

    let buzz_id = tmdb_opt
        .as_deref()
        .or(imdb_opt.as_deref())
        .ok_or_else(|| anyhow::anyhow!("Missing IMDb/TMDB identifier for '{}'", item.title))?
        .to_string();

    let (mut vix_cands, buzz_cands) = std::thread::scope(|scope| {
        let h_vix = tmdb_opt.as_deref().map(|tid| {
            scope.spawn(move || fetch_vixsrc_streams(tid, kind, s_opt, e_opt))
        });
        let imdb_ref = imdb_opt.as_deref();
        let buzz_ref = buzz_id.as_str();
        let h_buzz = scope.spawn(move || fetch_vidsrc_buzz_streams(buzz_ref, imdb_ref, kind, s_opt, e_opt));
        let vix = h_vix
            .map(|h| h.join().unwrap_or_default())
            .unwrap_or_default();
        let buzz = h_buzz.join().unwrap_or_default();
        (vix, buzz)
    });

    vix_cands.extend(buzz_cands);
    if vix_cands.is_empty() {
        bail!("No playable streams found for '{}' ({ep_no}).", item.title);
    }

    // Sort highest resolution first while keeping provider diversity
    vix_cands.sort_by(|a, b| {
        let ar = a.quality_rank();
        let br = b.quality_rank();
        br.cmp(&ar)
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
}
