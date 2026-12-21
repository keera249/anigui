use crate::arabic_text::shape_for_egui;
use crate::discovery::{
    ItemFilterMeta, MediaStatusFilter, SearchFilters, SearchSort, YearFilter,
    anilist_genre_for_key, normalize_media_status,
};
use crate::http::{http_get_bytes, http_post_json};
use crate::models::{
    AnimeSearchResult, DiscoveryCategory, DiscoveryFeed, FranchiseEdge, FranchiseEntry,
    FranchiseGraph, MediaKind, WatchOrderNode, WatchOrderResult,
};
use crate::theme;
use egui::{Color32, ColorImage, CornerRadius, Pos2, Rect, RichText, Stroke, TextureHandle, TextureOptions, Vec2};
use regex::Regex;
use std::collections::{HashMap, HashSet};
use std::path::PathBuf;
use std::sync::OnceLock;
use url::Url;

const ANILIST_GRAPHQL: &str = "https://graphql.anilist.co";

pub fn posters_cache_dir() -> PathBuf {
    let base = std::env::var_os("XDG_CACHE_HOME")
        .map(PathBuf::from)
        .or_else(dirs::cache_dir)
        .unwrap_or_else(|| PathBuf::from("/tmp"));
    base.join("ani-cli").join("posters")
}

pub fn safe_anilist_image_url(raw: &str) -> Option<String> {
    let parsed = Url::parse(raw.trim()).ok()?;
    let host = parsed.host_str()?.to_ascii_lowercase();
    if parsed.scheme() == "https" && (host == "anilist.co" || host.ends_with(".anilist.co")) {
        Some(parsed.into())
    } else {
        None
    }
}

pub fn strip_html_description(raw: &str) -> String {
    static RE_BR: OnceLock<Regex> = OnceLock::new();
    static RE_TAGS: OnceLock<Regex> = OnceLock::new();
    let re_br = RE_BR.get_or_init(|| Regex::new(r"(?i)<(?:br|/?p)\s*/?>").unwrap());
    let re_tags = RE_TAGS.get_or_init(|| Regex::new(r"<[^>]*>").unwrap());
    let step = re_br.replace_all(raw, " ");
    let clean = re_tags.replace_all(&step, "");
    clean
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

#[derive(Debug, Clone)]
pub struct AniListMetadata {
    pub anilist_id: String,
    pub mal_id: Option<String>,
    pub english_title: Option<String>,
    pub romaji_title: Option<String>,
    pub format: Option<String>,
    pub cover_url: Option<String>,
    pub banner_url: Option<String>,
    pub score: Option<u8>,
    pub total_episodes: Option<u32>,
    pub season_year: Option<u32>,
    pub genres: Vec<String>,
    pub description: Option<String>,
    pub status: Option<String>,
    pub popularity: Option<u32>,
    pub start_date: Option<(u32, Option<u32>, Option<u32>)>,
}

/// Fetches AniList high-resolution posters & rich metadata in a single batch GraphQL query.
pub fn fetch_anilist_metadata_batch(anilist_ids: &[String]) -> Vec<AniListMetadata> {
    let numeric_ids: Vec<i64> = anilist_ids
        .iter()
        .filter_map(|s| s.trim().parse::<i64>().ok())
        .filter(|&id| id > 0)
        .collect();
    if numeric_ids.is_empty() {
        return Vec::new();
    }

    let mut out = Vec::new();
    for chunk in numeric_ids.chunks(25) {
        let query = "query ($ids: [Int]) {
          Page(page: 1, perPage: 25) {
            media(id_in: $ids, type: ANIME) {
              id
              idMal
              title { english romaji }
              coverImage { extraLarge large }
              bannerImage
              averageScore
              format
              episodes
              seasonYear
              startDate { year month day }
              genres
              status
              popularity
              description(asHtml: false)
            }
          }
        }";
        let payload = serde_json::json!({
            "query": query,
            "variables": { "ids": chunk }
        });
        let Ok(resp) = http_post_json(ANILIST_GRAPHQL, &payload, &[], 12) else {
            continue;
        };
        let Some(media) = resp
            .pointer("/data/Page/media")
            .and_then(|v| v.as_array())
        else {
            continue;
        };
        for item in media {
            if let Some(meta) = parse_anilist_metadata_item(item) {
                out.push(meta);
            }
        }
    }
    out
}

pub fn fetch_mal_id_for_anilist(anilist_id: &str) -> Option<String> {
    let numeric_id = anilist_id.trim().parse::<i64>().ok().filter(|&id| id > 0)?;
    let query = "query ($id: Int) { Media(id: $id, type: ANIME) { idMal } }";
    let payload = serde_json::json!({
        "query": query,
        "variables": { "id": numeric_id }
    });
    let resp = http_post_json(ANILIST_GRAPHQL, &payload, &[], 10).ok()?;
    resp.pointer("/data/Media/idMal")
        .and_then(|v| v.as_i64())
        .filter(|&m| m > 0)
        .map(|m| m.to_string())
}

fn parse_anilist_metadata_item(item: &serde_json::Value) -> Option<AniListMetadata> {
    let id = item.get("id").and_then(|v| v.as_i64())?;
    let mal_id = item
        .get("idMal")
        .and_then(|v| v.as_i64())
        .filter(|&m| m > 0)
        .map(|m| m.to_string());
    let cover_url = item
        .pointer("/coverImage/extraLarge")
        .or_else(|| item.pointer("/coverImage/large"))
        .and_then(|v| v.as_str())
        .and_then(safe_anilist_image_url);
    let banner_url = item
        .get("bannerImage")
        .and_then(|v| v.as_str())
        .and_then(safe_anilist_image_url);
    let english_title = item
        .pointer("/title/english")
        .and_then(|v| v.as_str())
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty());
    let romaji_title = item
        .pointer("/title/romaji")
        .and_then(|v| v.as_str())
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty());
    let format = item
        .get("format")
        .and_then(|v| v.as_str())
        .map(String::from);
    let score = item
        .get("averageScore")
        .and_then(|v| v.as_u64())
        .map(|s| s.min(100) as u8);
    let total_episodes = item
        .get("episodes")
        .and_then(|v| v.as_u64())
        .map(|e| e as u32);
    let season_year = item
        .get("seasonYear")
        .and_then(|v| v.as_u64())
        .map(|y| y as u32)
        .or_else(|| {
            item.pointer("/startDate/year")
                .and_then(|v| v.as_u64())
                .map(|y| y as u32)
        });
    let genres = item
        .get("genres")
        .and_then(|v| v.as_array())
        .map(|arr| {
            arr.iter()
                .filter_map(|g| g.as_str().map(String::from))
                .collect()
        })
        .unwrap_or_default();
    let description = item
        .get("description")
        .and_then(|v| v.as_str())
        .map(strip_html_description)
        .filter(|s| !s.is_empty());
    let status = item
        .get("status")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(String::from);
    let popularity = item
        .get("popularity")
        .and_then(|v| v.as_u64())
        .map(|p| p.min(u32::MAX as u64) as u32);
    let sd_year = item
        .pointer("/startDate/year")
        .and_then(|v| v.as_u64())
        .map(|y| y as u32)
        .filter(|&y| (1900..=2100).contains(&y));
    let sd_month = item
        .pointer("/startDate/month")
        .and_then(|v| v.as_u64())
        .map(|m| m as u32)
        .filter(|&m| (1..=12).contains(&m));
    let sd_day = if sd_month.is_some() {
        item.pointer("/startDate/day")
            .and_then(|v| v.as_u64())
            .map(|d| d as u32)
            .filter(|&d| (1..=31).contains(&d))
    } else {
        None
    };
    let start_date = sd_year.map(|y| (y, sd_month, sd_day));

    Some(AniListMetadata {
        anilist_id: id.to_string(),
        mal_id,
        english_title,
        romaji_title,
        format,
        cover_url,
        banner_url,
        score,
        total_episodes,
        season_year,
        genres,
        description,
        status,
        popularity,
        start_date,
    })
}

pub fn metadata_to_search_result(meta: AniListMetadata) -> AnimeSearchResult {
    let title = meta
        .english_title
        .clone()
        .or_else(|| meta.romaji_title.clone())
        .unwrap_or_else(|| format!("AniList #{}", meta.anilist_id));
    let mal_id = meta.mal_id.unwrap_or_default();
    AnimeSearchResult {
        anime_id: format!("{}::{}", meta.anilist_id, mal_id),
        anilist_id: meta.anilist_id,
        miruro_id: String::new(),
        mal_id,
        title,
        english_title: meta.english_title,
        romaji_title: meta.romaji_title,
        format: meta.format,
        cover_url: meta.cover_url,
        banner_url: meta.banner_url,
        score: meta.score,
        total_episodes: meta.total_episodes,
        season_year: meta.season_year,
        genres: meta.genres,
        description: meta.description,
        media_kind: crate::models::MediaKind::Anime,
        imdb_id: None,
        tmdb_id: None,
    }
}

const ANILIST_DISCOVERY_MEDIA_FIELDS: &str = "id
          idMal
          title { english romaji }
          coverImage { extraLarge large }
          bannerImage
          averageScore
          format
          episodes
          seasonYear
          startDate { year month day }
          genres
          status
          popularity
          description(asHtml: false)";

pub fn parse_discovery_category_page_response(
    resp: &serde_json::Value,
    page_ptr: &str,
) -> (Vec<AnimeSearchResult>, bool) {
    let media_ptr = format!("{page_ptr}/media");
    let has_next_ptr = format!("{page_ptr}/pageInfo/hasNextPage");
    let today = crate::discovery::current_utc_ymd();
    let items = resp
        .pointer(&media_ptr)
        .and_then(|v| v.as_array())
        .map(|arr| {
            arr.iter()
                .filter_map(parse_anilist_metadata_item)
                .filter(|meta| {
                    !crate::discovery::is_unreleased_media(
                        meta.status.as_deref(),
                        meta.start_date,
                        meta.season_year,
                        meta.score.is_some(),
                        today,
                    )
                })
                .map(metadata_to_search_result)
                .collect()
        })
        .unwrap_or_default();
    let has_next_page = resp
        .pointer(&has_next_ptr)
        .and_then(|v| v.as_bool())
        .unwrap_or(false);
    (items, has_next_page)
}

pub fn parse_discovery_feed_response(resp: &serde_json::Value) -> DiscoveryFeed {
    DiscoveryFeed {
        latest_releases: parse_discovery_category_page_response(resp, "/data/latest").0,
        trending: parse_discovery_category_page_response(resp, "/data/trending").0,
        top_rated: parse_discovery_category_page_response(resp, "/data/topRated").0,
    }
}

/// Fetches Latest Releases, Trending Worldwide, and Top Rated anime in a single batched AniList query.
pub fn fetch_anilist_discovery_feed() -> Result<DiscoveryFeed, String> {
    let query = format!(
        "query {{
      latest: Page(page: 1, perPage: 16) {{
        media(type: ANIME, status: RELEASING, sort: [UPDATED_AT_DESC, POPULARITY_DESC], isAdult: false) {{
          {ANILIST_DISCOVERY_MEDIA_FIELDS}
        }}
      }}
      trending: Page(page: 1, perPage: 16) {{
        media(type: ANIME, status_not: NOT_YET_RELEASED, sort: [TRENDING_DESC, POPULARITY_DESC], isAdult: false) {{
          {ANILIST_DISCOVERY_MEDIA_FIELDS}
        }}
      }}
      topRated: Page(page: 1, perPage: 16) {{
        media(type: ANIME, status_not: NOT_YET_RELEASED, sort: [SCORE_DESC, POPULARITY_DESC], isAdult: false) {{
          {ANILIST_DISCOVERY_MEDIA_FIELDS}
        }}
      }}
    }}"
    );
    let payload = serde_json::json!({ "query": query });
    let resp = http_post_json(ANILIST_GRAPHQL, &payload, &[], 15).map_err(|e| e.to_string())?;
    let feed = parse_discovery_feed_response(&resp);
    if feed.latest_releases.is_empty() && feed.trending.is_empty() && feed.top_rated.is_empty() {
        return Err("AniList discovery returned no entries.".to_string());
    }
    Ok(feed)
}

/// Fetches a full paginated slice for one discovery category ("Show All" & "Load More").
pub fn fetch_anilist_discovery_category_page(
    category: DiscoveryCategory,
    page: u32,
    per_page: u32,
) -> Result<(Vec<AnimeSearchResult>, bool), String> {
    let media_args = match category {
        DiscoveryCategory::LatestReleases => {
            "type: ANIME, status: RELEASING, sort: [UPDATED_AT_DESC, POPULARITY_DESC], isAdult: false"
        }
        DiscoveryCategory::Trending => {
            "type: ANIME, status_not: NOT_YET_RELEASED, sort: [TRENDING_DESC, POPULARITY_DESC], isAdult: false"
        }
        DiscoveryCategory::TopRated => {
            "type: ANIME, status_not: NOT_YET_RELEASED, sort: [SCORE_DESC, POPULARITY_DESC], isAdult: false"
        }
    };
    let query = format!(
        "query ($page: Int, $perPage: Int) {{
      Page(page: $page, perPage: $perPage) {{
        pageInfo {{ hasNextPage }}
        media({media_args}) {{
          {ANILIST_DISCOVERY_MEDIA_FIELDS}
        }}
      }}
    }}"
    );
    let payload = serde_json::json!({
        "query": query,
        "variables": { "page": page.max(1), "perPage": per_page.clamp(1, 50) }
    });
    let resp = http_post_json(ANILIST_GRAPHQL, &payload, &[], 15).map_err(|e| e.to_string())?;
    Ok(parse_discovery_category_page_response(&resp, "/data/Page"))
}

pub fn fetch_anilist_filtered_discover(
    filters: &SearchFilters,
    page: u32,
    per_page: u32,
) -> Result<(Vec<AnimeSearchResult>, HashMap<String, ItemFilterMeta>, bool), String> {
    let mut anilist_genres: Vec<&'static str> = Vec::new();
    for key in &filters.genres {
        if key == "animation" {
            continue;
        }
        if let Some(ag) = anilist_genre_for_key(key) {
            if !anilist_genres.contains(&ag) {
                anilist_genres.push(ag);
            }
        } else {
            return Ok((Vec::new(), HashMap::new(), false));
        }
    }

    let mut var_decls = vec![
        "$page: Int".to_string(),
        "$perPage: Int".to_string(),
        "$sort: [MediaSort]".to_string(),
    ];
    let mut media_args = vec![
        "type: ANIME".to_string(),
        "isAdult: false".to_string(),
        "sort: $sort".to_string(),
    ];
    let sort_arr: Vec<&str> = match filters.effective_sort(false) {
        SearchSort::TopRated => vec!["SCORE_DESC", "POPULARITY_DESC"],
        SearchSort::Newest => vec!["START_DATE_DESC", "POPULARITY_DESC"],
        SearchSort::MostPopular | SearchSort::Relevance => vec!["POPULARITY_DESC"],
    };

    let mut vars = serde_json::Map::new();
    vars.insert("page".to_string(), serde_json::json!(page.max(1)));
    vars.insert("perPage".to_string(), serde_json::json!(per_page.clamp(1, 50)));
    vars.insert("sort".to_string(), serde_json::json!(sort_arr));

    if !anilist_genres.is_empty() {
        var_decls.push("$genres: [String]".to_string());
        media_args.push("genre_in: $genres".to_string());
        vars.insert("genres".to_string(), serde_json::json!(anilist_genres));
    }

    if filters.supports_status() {
        match filters.status {
            MediaStatusFilter::Ongoing => {
                var_decls.push("$status: MediaStatus".to_string());
                media_args.push("status: $status".to_string());
                vars.insert("status".to_string(), serde_json::json!("RELEASING"));
            }
            MediaStatusFilter::Completed => {
                var_decls.push("$status: MediaStatus".to_string());
                media_args.push("status: $status".to_string());
                vars.insert("status".to_string(), serde_json::json!("FINISHED"));
            }
            MediaStatusFilter::Any => {
                media_args.push("status_not: NOT_YET_RELEASED".to_string());
            }
        }
    } else {
        media_args.push("status_not: NOT_YET_RELEASED".to_string());
    }

    if let Some(min_greater) = filters.min_rating.anilist_greater_threshold() {
        var_decls.push("$minScore: Int".to_string());
        media_args.push("averageScore_greater: $minScore".to_string());
        vars.insert("minScore".to_string(), serde_json::json!(min_greater));
    }

    if filters.supports_anime_format() {
        match filters.anime_format {
            crate::discovery::AnimeFormatFilter::Tv => {
                var_decls.push("$formats: [MediaFormat]".to_string());
                media_args.push("format_in: $formats".to_string());
                vars.insert("formats".to_string(), serde_json::json!(["TV", "TV_SHORT"]));
            }
            crate::discovery::AnimeFormatFilter::Ova => {
                var_decls.push("$formats: [MediaFormat]".to_string());
                media_args.push("format_in: $formats".to_string());
                vars.insert("formats".to_string(), serde_json::json!(["OVA"]));
            }
            crate::discovery::AnimeFormatFilter::Ona => {
                var_decls.push("$formats: [MediaFormat]".to_string());
                media_args.push("format_in: $formats".to_string());
                vars.insert("formats".to_string(), serde_json::json!(["ONA"]));
            }
            crate::discovery::AnimeFormatFilter::Special => {
                var_decls.push("$formats: [MediaFormat]".to_string());
                media_args.push("format_in: $formats".to_string());
                vars.insert("formats".to_string(), serde_json::json!(["SPECIAL"]));
            }
            crate::discovery::AnimeFormatFilter::ExcludeOva => {
                var_decls.push("$excludeFormats: [MediaFormat]".to_string());
                media_args.push("format_not_in: $excludeFormats".to_string());
                vars.insert(
                    "excludeFormats".to_string(),
                    serde_json::json!(["OVA", "ONA", "SPECIAL", "MUSIC"]),
                );
            }
            crate::discovery::AnimeFormatFilter::Any => {}
        }
    }

    match filters.year {
        YearFilter::Any => {}
        YearFilter::Exact(y) => {
            var_decls.push("$startGreater: FuzzyDateInt".to_string());
            var_decls.push("$startLesser: FuzzyDateInt".to_string());
            media_args.push("startDate_greater: $startGreater".to_string());
            media_args.push("startDate_lesser: $startLesser".to_string());
            vars.insert("startGreater".to_string(), serde_json::json!(y * 10000));
            vars.insert("startLesser".to_string(), serde_json::json!((y + 1) * 10000));
        }
        YearFilter::Range(start_y, end_y) => {
            let (lo, hi) = if start_y <= end_y {
                (start_y, end_y)
            } else {
                (end_y, start_y)
            };
            var_decls.push("$startGreater: FuzzyDateInt".to_string());
            var_decls.push("$startLesser: FuzzyDateInt".to_string());
            media_args.push("startDate_greater: $startGreater".to_string());
            media_args.push("startDate_lesser: $startLesser".to_string());
            vars.insert("startGreater".to_string(), serde_json::json!(lo * 10000));
            vars.insert("startLesser".to_string(), serde_json::json!((hi + 1) * 10000));
        }
        YearFilter::Before(cutoff) => {
            var_decls.push("$startLesser: FuzzyDateInt".to_string());
            media_args.push("startDate_lesser: $startLesser".to_string());
            vars.insert("startLesser".to_string(), serde_json::json!(cutoff * 10000));
        }
    }

    let query = format!(
        "query ({}) {{
      Page(page: $page, perPage: $perPage) {{
        pageInfo {{ hasNextPage }}
        media({}) {{
          {ANILIST_DISCOVERY_MEDIA_FIELDS}
        }}
      }}
    }}",
        var_decls.join(", "),
        media_args.join(", "),
    );
    let payload = serde_json::json!({
        "query": query,
        "variables": serde_json::Value::Object(vars)
    });
    let resp = http_post_json(ANILIST_GRAPHQL, &payload, &[], 15).map_err(|e| e.to_string())?;
    let media_arr = resp
        .pointer("/data/Page/media")
        .and_then(|v| v.as_array())
        .cloned()
        .unwrap_or_default();
    let has_next = resp
        .pointer("/data/Page/pageInfo/hasNextPage")
        .and_then(|v| v.as_bool())
        .unwrap_or(false);

    let mut items = Vec::new();
    let mut meta_map = HashMap::new();
    let today = crate::discovery::current_utc_ymd();
    for m in &media_arr {
        if let Some(meta) = parse_anilist_metadata_item(m) {
            if crate::discovery::is_unreleased_media(
                meta.status.as_deref(),
                meta.start_date,
                meta.season_year,
                meta.score.is_some(),
                today,
            ) {
                continue;
            }
            let filter_meta = ItemFilterMeta {
                status: normalize_media_status(meta.status.as_deref()),
                popularity: meta.popularity,
                unreleased: false,
            };
            let item = metadata_to_search_result(meta);
            meta_map.insert(item.anilist_id.clone(), filter_meta);
            items.push(item);
        }
    }
    Ok((items, meta_map, has_next))
}

fn is_franchise_relation_type(rel: &str) -> bool {
    matches!(
        rel,
        "PREQUEL"
            | "SEQUEL"
            | "PARENT"
            | "SIDE_STORY"
            | "SUMMARY"
            | "SPIN_OFF"
            | "ALTERNATIVE"
            | "COMPILATION"
    )
}

fn relation_display_label(rel: &str) -> String {
    match rel {
        "CURRENT" => "Current".to_string(),
        "PREQUEL" => "Prequel".to_string(),
        "SEQUEL" => "Sequel".to_string(),
        "PARENT" => "Main Story".to_string(),
        "SIDE_STORY" => "Side Story".to_string(),
        "SUMMARY" => "Summary".to_string(),
        "SPIN_OFF" => "Spin-Off".to_string(),
        "ALTERNATIVE" => "Alternative".to_string(),
        "COMPILATION" => "Compilation".to_string(),
        _ => "Related".to_string(),
    }
}

pub fn parse_franchise_node(
    node: &serde_json::Value,
    relation_type: &str,
) -> Option<FranchiseEntry> {
    if let Some(t) = node.get("type").and_then(|v| v.as_str()) {
        if t != "ANIME" {
            return None;
        }
    }
    let meta = parse_anilist_metadata_item(node)?;
    let sy = node
        .pointer("/startDate/year")
        .and_then(|v| v.as_u64())
        .map(|y| y as u32)
        .or(meta.season_year);
    let sm = node
        .pointer("/startDate/month")
        .and_then(|v| v.as_u64())
        .map(|m| m as u32);
    let sd = node
        .pointer("/startDate/day")
        .and_then(|v| v.as_u64())
        .map(|d| d as u32);
    let title = meta
        .english_title
        .clone()
        .or_else(|| meta.romaji_title.clone())
        .unwrap_or_else(|| format!("AniList #{}", meta.anilist_id));

    Some(FranchiseEntry {
        anilist_id: meta.anilist_id,
        title,
        english_title: meta.english_title,
        romaji_title: meta.romaji_title,
        format: meta.format,
        relation_type: relation_display_label(relation_type),
        season_year: sy,
        start_date: (sy, sm, sd),
        total_episodes: meta.total_episodes,
        score: meta.score,
        cover_url: meta.cover_url,
        genres: meta.genres,
        description: meta.description,
        mal_id: meta.mal_id.unwrap_or_default(),
        media_kind: MediaKind::Anime,
        imdb_id: None,
        tmdb_id: None,
    })
}

pub fn sort_franchise_chronologically(entries: &mut [FranchiseEntry]) {
    let format_rank = |fmt: Option<&str>| -> u8 {
        match fmt.unwrap_or("") {
            "TV" => 0,
            "TV_SHORT" => 1,
            "MOVIE" => 2,
            "OVA" => 3,
            "ONA" => 4,
            "SPECIAL" => 5,
            _ => 6,
        }
    };
    entries.sort_by_key(|e| {
        let (y, m, d) = e.start_date;
        let id_num = e.anilist_id.parse::<u64>().unwrap_or(u64::MAX);
        (
            y.is_none(),
            y.unwrap_or(9999),
            m.unwrap_or(13),
            d.unwrap_or(32),
            format_rank(e.format.as_deref()),
            id_num,
        )
    });
}

fn watch_order_recap_regex() -> &'static Regex {
    static RE: OnceLock<Regex> = OnceLock::new();
    RE.get_or_init(|| {
        Regex::new(r"(?i)\b(recaps?|summar(y|ies)|digest|compilation|soushuuhen|soshuhen|omnibus)\b")
            .expect("valid recap regex")
    })
}

fn watch_order_format_rank(fmt: Option<&str>) -> u8 {
    match fmt.unwrap_or("").to_ascii_uppercase().as_str() {
        "TV" => 0,
        "TV_SHORT" => 1,
        "MOVIE" => 2,
        "OVA" => 3,
        "ONA" => 4,
        "SPECIAL" => 5,
        _ => 6,
    }
}

fn watch_order_chrono_key(e: &FranchiseEntry) -> (bool, u32, u32, u32, u8, u64, &str) {
    let (y, m, d) = e.start_date;
    let id_num = e.anilist_id.parse::<u64>().unwrap_or(u64::MAX);
    (
        y.is_none(),
        y.unwrap_or(9999),
        m.filter(|&mm| (1..=12).contains(&mm)).unwrap_or(99),
        d.filter(|&dd| (1..=31).contains(&dd)).unwrap_or(99),
        watch_order_format_rank(e.format.as_deref()),
        id_num,
        e.anilist_id.as_str(),
    )
}

pub fn is_heuristic_side_entry(e: &FranchiseEntry) -> bool {
    if let Some(ref fmt) = e.format {
        let up = fmt.trim().to_ascii_uppercase();
        if matches!(up.as_str(), "OVA" | "ONA" | "SPECIAL" | "TV_SPECIAL" | "MUSIC" | "RECAP") {
            return true;
        }
    }
    let rel_up = e.relation_type.trim().to_ascii_uppercase().replace([' ', '-'], "_");
    if matches!(
        rel_up.as_str(),
        "SUMMARY" | "SIDE_STORY" | "SPIN_OFF" | "ALTERNATIVE" | "OTHER" | "COMPILATION" | "RECAP"
    ) {
        return true;
    }
    let re = watch_order_recap_regex();
    re.is_match(&e.title)
        || e.english_title.as_deref().is_some_and(|t| re.is_match(t))
        || e.romaji_title.as_deref().is_some_and(|t| re.is_match(t))
}

fn is_recap_or_alt_relation(rel: &str) -> bool {
    matches!(
        rel.trim().to_ascii_uppercase().replace([' ', '-'], "_").as_str(),
        "SUMMARY" | "ALTERNATIVE" | "COMPILATION" | "RECAP"
    )
}

pub fn build_watch_order(graph: &FranchiseGraph, current_id: &str) -> WatchOrderResult {
    let mut unique: HashMap<String, FranchiseEntry> = HashMap::new();
    for e in &graph.entries {
        unique.entry(e.anilist_id.clone()).or_insert_with(|| e.clone());
    }
    if unique.is_empty() {
        return WatchOrderResult::default();
    }

    let mut release_order: Vec<FranchiseEntry> = unique.values().cloned().collect();
    release_order.sort_by(|a, b| watch_order_chrono_key(a).cmp(&watch_order_chrono_key(b)));

    let mut seq_out: HashMap<String, HashSet<String>> = HashMap::new();
    let mut seq_undirected: HashMap<String, HashSet<String>> = HashMap::new();
    let mut parents_of: HashMap<String, Vec<String>> = HashMap::new();
    let mut incoming_side_rel: HashMap<String, String> = HashMap::new();

    for edge in &graph.edges {
        if !unique.contains_key(&edge.from_id)
            || !unique.contains_key(&edge.to_id)
            || edge.from_id == edge.to_id
        {
            continue;
        }
        let rel = edge.relation_type.trim().to_ascii_uppercase();
        match rel.as_str() {
            "SEQUEL" => {
                seq_out
                    .entry(edge.from_id.clone())
                    .or_default()
                    .insert(edge.to_id.clone());
                seq_undirected
                    .entry(edge.from_id.clone())
                    .or_default()
                    .insert(edge.to_id.clone());
                seq_undirected
                    .entry(edge.to_id.clone())
                    .or_default()
                    .insert(edge.from_id.clone());
            }
            "PREQUEL" => {
                seq_out
                    .entry(edge.to_id.clone())
                    .or_default()
                    .insert(edge.from_id.clone());
                seq_undirected
                    .entry(edge.from_id.clone())
                    .or_default()
                    .insert(edge.to_id.clone());
                seq_undirected
                    .entry(edge.to_id.clone())
                    .or_default()
                    .insert(edge.from_id.clone());
            }
            "PARENT" => {
                parents_of
                    .entry(edge.from_id.clone())
                    .or_default()
                    .push(edge.to_id.clone());
            }
            "SIDE_STORY" | "SPIN_OFF" | "SUMMARY" | "ALTERNATIVE" | "COMPILATION" => {
                incoming_side_rel
                    .entry(edge.to_id.clone())
                    .or_insert_with(|| rel.clone());
            }
            _ => {}
        }
    }

    let mut main_id_set: HashSet<String> = HashSet::new();
    if !seq_undirected.is_empty() && unique.contains_key(current_id) {
        let mut anchor = current_id.to_string();
        let mut hops = 0;
        while !seq_undirected.contains_key(&anchor) && hops < 5 {
            let Some(p) = parents_of.get(&anchor).and_then(|v| v.first()).cloned() else {
                break;
            };
            anchor = p;
            hops += 1;
        }
        let mut queue = std::collections::VecDeque::new();
        queue.push_back(anchor.clone());
        main_id_set.insert(anchor);
        let re = watch_order_recap_regex();
        while let Some(u) = queue.pop_front() {
            if let Some(nbrs) = seq_undirected.get(&u) {
                for v in nbrs {
                    let Some(ve) = unique.get(v) else { continue };
                    let recap_match = re.is_match(&ve.title)
                        || ve.english_title.as_deref().is_some_and(|t| re.is_match(t))
                        || ve.romaji_title.as_deref().is_some_and(|t| re.is_match(t));
                    let is_side_fmt = matches!(
                        crate::discovery::normalize_anime_format(ve.format.as_deref()).as_str(),
                        "OVA" | "ONA" | "SPECIAL" | "MUSIC" | "RECAP"
                    );
                    if !is_recap_or_alt_relation(&ve.relation_type)
                        && !is_side_fmt
                        && !recap_match
                        && main_id_set.insert(v.clone())
                    {
                        queue.push_back(v.clone());
                    }
                }
            }
        }
    }

    let main_ordered_ids: Vec<String> = if main_id_set.len() > 1 {
        let mut in_deg: HashMap<String, usize> =
            main_id_set.iter().map(|id| (id.clone(), 0)).collect();
        for u in &main_id_set {
            if let Some(outs) = seq_out.get(u) {
                for v in outs {
                    if main_id_set.contains(v) {
                        *in_deg.entry(v.clone()).or_insert(0) += 1;
                    }
                }
            }
        }
        let mut ready: Vec<String> = in_deg
            .iter()
            .filter(|(_, d)| **d == 0)
            .map(|(k, _)| k.clone())
            .collect();
        let mut res = Vec::new();
        let mut done = HashSet::new();
        while !ready.is_empty() {
            ready.sort_by(|a, b| {
                watch_order_chrono_key(&unique[a]).cmp(&watch_order_chrono_key(&unique[b]))
            });
            let u = ready.remove(0);
            if !done.insert(u.clone()) {
                continue;
            }
            res.push(u.clone());
            if let Some(outs) = seq_out.get(&u) {
                for v in outs {
                    if main_id_set.contains(v) && !done.contains(v) {
                        let d = in_deg.entry(v.clone()).or_insert(0);
                        *d = d.saturating_sub(1);
                        if *d == 0 {
                            ready.push(v.clone());
                        }
                    }
                }
            }
        }
        if res.len() < main_id_set.len() {
            let mut rem: Vec<String> = main_id_set
                .iter()
                .filter(|id| !done.contains(*id))
                .cloned()
                .collect();
            rem.sort_by(|a, b| {
                watch_order_chrono_key(&unique[a]).cmp(&watch_order_chrono_key(&unique[b]))
            });
            res.extend(rem);
        }
        res
    } else {
        let mains: Vec<String> = release_order
            .iter()
            .filter(|e| !is_heuristic_side_entry(e))
            .map(|e| e.anilist_id.clone())
            .collect();
        if mains.is_empty() {
            release_order.iter().map(|e| e.anilist_id.clone()).collect()
        } else {
            mains
        }
    };

    let main_lookup: HashSet<&str> = main_ordered_ids.iter().map(String::as_str).collect();
    let main_story = main_ordered_ids
        .iter()
        .enumerate()
        .filter_map(|(i, id)| {
            unique.get(id).map(|e| WatchOrderNode {
                entry: e.clone(),
                order_number: i + 1,
                relation_tag: String::new(),
            })
        })
        .collect();
    let side_stories = release_order
        .iter()
        .filter(|e| !main_lookup.contains(e.anilist_id.as_str()))
        .map(|e| {
            let rel = incoming_side_rel
                .get(&e.anilist_id)
                .filter(|s| !s.is_empty())
                .cloned()
                .unwrap_or_else(|| {
                    if !e.relation_type.is_empty() {
                        e.relation_type.clone()
                    } else {
                        e.format.clone().unwrap_or_default()
                    }
                });
            WatchOrderNode {
                entry: e.clone(),
                order_number: 0,
                relation_tag: rel,
            }
        })
        .collect();

    WatchOrderResult {
        main_story,
        side_stories,
        release_order,
    }
}

/// Fetches related seasons, movies, OVAs, specials, AND directed relation edges for Watch Order.
pub fn fetch_anilist_franchise_graph(anilist_id: &str) -> Option<FranchiseGraph> {
    let Ok(numeric_id) = anilist_id.trim().parse::<i64>() else {
        return Some(FranchiseGraph::default());
    };
    if numeric_id <= 0 {
        return Some(FranchiseGraph::default());
    }

    let query_root = "query ($id: Int) {
      Media(id: $id, type: ANIME) {
        id
        idMal
        type
        title { english romaji }
        coverImage { extraLarge large }
        averageScore
        format
        episodes
        seasonYear
        startDate { year month day }
        genres
        description(asHtml: false)
        relations {
          edges {
            relationType
            node {
              id
              idMal
              type
              title { english romaji }
              coverImage { extraLarge large }
              averageScore
              format
              episodes
              seasonYear
              startDate { year month day }
              genres
              description(asHtml: false)
            }
          }
        }
      }
    }";
    let resp = http_post_json(
        ANILIST_GRAPHQL,
        &serde_json::json!({ "query": query_root, "variables": { "id": numeric_id } }),
        &[],
        12,
    )
    .ok()?;

    let root = resp.pointer("/data/Media")?;
    if root.is_null() {
        return None;
    }

    let mut map: HashMap<String, FranchiseEntry> = HashMap::new();
    let mut edges_out: Vec<FranchiseEdge> = Vec::new();
    let mut edge_dedup: HashSet<(String, String, String)> = HashSet::new();
    let mut visited: HashSet<i64> = HashSet::new();
    visited.insert(numeric_id);

    if let Some(root_entry) = parse_franchise_node(root, "CURRENT") {
        map.insert(root_entry.anilist_id.clone(), root_entry);
    }

    let mut frontier: Vec<i64> = Vec::new();
    let collect_edges = |from_id: &str,
                             edges: &[serde_json::Value],
                             map: &mut HashMap<String, FranchiseEntry>,
                             edges_out: &mut Vec<FranchiseEdge>,
                             edge_dedup: &mut HashSet<(String, String, String)>,
                             visited: &mut HashSet<i64>,
                             next_frontier: &mut Vec<i64>| {
        for edge in edges {
            let rel = edge
                .get("relationType")
                .and_then(|v| v.as_str())
                .unwrap_or("");
            if !is_franchise_relation_type(rel) {
                continue;
            }
            if let Some(node) = edge.get("node") {
                if let Some(entry) = parse_franchise_node(node, rel) {
                    if !from_id.is_empty()
                        && edge_dedup.insert((
                            from_id.to_string(),
                            entry.anilist_id.clone(),
                            rel.to_string(),
                        ))
                    {
                        edges_out.push(FranchiseEdge {
                            from_id: from_id.to_string(),
                            to_id: entry.anilist_id.clone(),
                            relation_type: rel.to_string(),
                        });
                    }
                    if matches!(rel, "PREQUEL" | "SEQUEL" | "PARENT") {
                        if let Ok(nid) = entry.anilist_id.parse::<i64>() {
                            if visited.insert(nid) && !next_frontier.contains(&nid) {
                                next_frontier.push(nid);
                            }
                        }
                    }
                    map.entry(entry.anilist_id.clone()).or_insert(entry);
                }
            }
        }
    };

    if let Some(edges) = root.pointer("/relations/edges").and_then(|v| v.as_array()) {
        collect_edges(
            &numeric_id.to_string(),
            edges,
            &mut map,
            &mut edges_out,
            &mut edge_dedup,
            &mut visited,
            &mut frontier,
        );
    }

    let query_hop = "query ($ids: [Int]) {
      Page(page: 1, perPage: 25) {
        media(id_in: $ids, type: ANIME) {
          id
          relations {
            edges {
              relationType
              node {
                id
                idMal
                type
                title { english romaji }
                coverImage { extraLarge large }
                averageScore
                format
                episodes
                seasonYear
                startDate { year month day }
                genres
                description(asHtml: false)
              }
            }
          }
        }
      }
    }";

    for _ in 0..6 {
        if frontier.is_empty() || map.len() >= 60 {
            break;
        }
        let batch: Vec<i64> = frontier.drain(..frontier.len().min(25)).collect();
        let Ok(hop_resp) = http_post_json(
            ANILIST_GRAPHQL,
            &serde_json::json!({ "query": query_hop, "variables": { "ids": batch } }),
            &[],
            12,
        ) else {
            break;
        };
        if let Some(media) = hop_resp
            .pointer("/data/Page/media")
            .and_then(|v| v.as_array())
        {
            for m in media {
                let from_id = m
                    .get("id")
                    .and_then(|v| v.as_i64())
                    .map(|n| n.to_string())
                    .unwrap_or_default();
                if let Some(edges) = m.pointer("/relations/edges").and_then(|v| v.as_array()) {
                    collect_edges(
                        &from_id,
                        edges,
                        &mut map,
                        &mut edges_out,
                        &mut edge_dedup,
                        &mut visited,
                        &mut frontier,
                    );
                }
            }
        }
    }

    let mut out: Vec<FranchiseEntry> = map.into_values().collect();
    sort_franchise_chronologically(&mut out);
    Some(FranchiseGraph {
        entries: out,
        edges: edges_out,
    })
}

pub fn fetch_anilist_franchise(anilist_id: &str) -> Option<Vec<FranchiseEntry>> {
    fetch_anilist_franchise_graph(anilist_id).map(|g| g.entries)
}

pub fn merge_metadata_into_anime(anime: &mut AnimeSearchResult, meta: &AniListMetadata) {
    if anime.mal_id.trim().is_empty() {
        if let Some(ref mal) = meta.mal_id {
            anime.mal_id = mal.clone();
        }
    }
    if anime.english_title.is_none() {
        anime.english_title = meta.english_title.clone();
    }
    if anime.romaji_title.is_none() {
        anime.romaji_title = meta.romaji_title.clone();
    }
    if anime.format.is_none() {
        anime.format = meta.format.clone();
    }
    if meta.cover_url.is_some() {
        anime.cover_url = meta.cover_url.clone();
    }
    if meta.banner_url.is_some() {
        anime.banner_url = meta.banner_url.clone();
    }
    if meta.score.is_some() {
        anime.score = meta.score;
    }
    if meta.total_episodes.is_some() {
        anime.total_episodes = meta.total_episodes;
    }
    if meta.season_year.is_some() {
        anime.season_year = meta.season_year;
    }
    if !meta.genres.is_empty() {
        anime.genres = meta.genres.clone();
    }
    if meta.description.is_some() {
        anime.description = meta.description.clone();
    }
}

pub const ONE_WEEK_SECS: u64 = 7 * 86_400;

/// Returns true iff `aired_at` is known and within `[now_unix - 7 days, now_unix]`.
pub fn is_within_one_week(aired_at: Option<u64>, now_unix: u64) -> bool {
    let Some(ts) = aired_at else {
        return false;
    };
    ts <= now_unix && now_unix - ts <= ONE_WEEK_SECS
}

/// Formats a relative release age label like `"Just aired"`, `"5h ago"`, or `"2d ago"`.
pub fn format_release_age(aired_at: u64, now_unix: u64) -> String {
    let diff = now_unix.saturating_sub(aired_at);
    if diff < 3_600 {
        "Just aired".to_string()
    } else if diff < 86_400 {
        format!("{}h ago", diff / 3_600)
    } else {
        format!("{}d ago", diff / 86_400)
    }
}

fn ymd_to_unix_end_of_day(year: i64, month: i64, day: i64) -> Option<u64> {
    if !(1970..=2200).contains(&year) || !(1..=12).contains(&month) || !(1..=31).contains(&day) {
        return None;
    }
    let y = if month <= 2 { year - 1 } else { year };
    let era = y.div_euclid(400);
    let yoe = y.rem_euclid(400);
    let m = month + if month > 2 { -3 } else { 9 };
    let doy = (153 * m + 2) / 5 + day - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    let days = era * 146_097 + doe - 719_468;
    if days < 0 {
        return None;
    }
    Some((days as u64) * 86_400 + 86_399)
}

fn parse_latest_aired_from_media(
    item: &serde_json::Value,
    now_unix: u64,
) -> (Option<u64>, Option<i64>) {
    let mut latest_ts: Option<u64> = None;
    if let Some(nodes) = item
        .pointer("/airingSchedule/nodes")
        .and_then(|v| v.as_array())
    {
        for n in nodes {
            if let Some(at) = n.get("airingAt").and_then(|v| v.as_u64()) {
                if at <= now_unix {
                    latest_ts = Some(latest_ts.map_or(at, |prev| prev.max(at)));
                }
            }
        }
    }
    let last_page = item
        .pointer("/airingSchedule/pageInfo/lastPage")
        .and_then(|v| v.as_i64())
        .filter(|&p| p > 1);
    if latest_ts.is_some() && last_page.is_none() {
        return (latest_ts, None);
    }
    if last_page.is_some() {
        return (latest_ts, last_page);
    }

    let status = item.get("status").and_then(|v| v.as_str()).unwrap_or("");
    if matches!(status, "FINISHED" | "CANCELLED") {
        if let (Some(y), Some(m), Some(d)) = (
            item.pointer("/endDate/year").and_then(|v| v.as_i64()),
            item.pointer("/endDate/month").and_then(|v| v.as_i64()),
            item.pointer("/endDate/day").and_then(|v| v.as_i64()),
        ) {
            return (ymd_to_unix_end_of_day(y, m, d), None);
        }
    }
    (None, None)
}

/// Fetches the most recent aired episode Unix timestamp for each AniList ID.
pub fn fetch_anilist_latest_airing_times(
    anilist_ids: &[String],
    now_unix: u64,
) -> HashMap<String, u64> {
    let numeric_ids: Vec<i64> = anilist_ids
        .iter()
        .filter_map(|s| s.trim().parse::<i64>().ok())
        .filter(|&id| id > 0)
        .collect();
    let mut out = HashMap::new();
    if numeric_ids.is_empty() {
        return out;
    }

    let mut need_last_page: Vec<(i64, i64)> = Vec::new();
    for chunk in numeric_ids.chunks(25) {
        let query = "query ($ids: [Int]) {
          Page(page: 1, perPage: 25) {
            media(id_in: $ids, type: ANIME) {
              id
              status
              endDate { year month day }
              airingSchedule(notYetAired: false, page: 1, perPage: 50) {
                pageInfo { lastPage }
                nodes { episode airingAt }
              }
            }
          }
        }";
        let payload = serde_json::json!({
            "query": query,
            "variables": { "ids": chunk }
        });
        let Ok(resp) = http_post_json(ANILIST_GRAPHQL, &payload, &[], 12) else {
            continue;
        };
        let Some(media) = resp
            .pointer("/data/Page/media")
            .and_then(|v| v.as_array())
        else {
            continue;
        };
        for item in media {
            let Some(id) = item.get("id").and_then(|v| v.as_i64()) else {
                continue;
            };
            let (ts, last_page) = parse_latest_aired_from_media(item, now_unix);
            if let Some(lp) = last_page {
                need_last_page.push((id, lp));
            } else if let Some(t) = ts {
                out.insert(id.to_string(), t);
            }
        }
    }

    for (id, lp) in need_last_page {
        let query = "query ($id: Int, $page: Int) {
          Media(id: $id, type: ANIME) {
            id
            airingSchedule(notYetAired: false, page: $page, perPage: 50) {
              nodes { episode airingAt }
            }
          }
        }";
        let payload = serde_json::json!({
            "query": query,
            "variables": { "id": id, "page": lp }
        });
        if let Ok(resp) = http_post_json(ANILIST_GRAPHQL, &payload, &[], 10) {
            if let Some(nodes) = resp
                .pointer("/data/Media/airingSchedule/nodes")
                .and_then(|v| v.as_array())
            {
                let mut latest = None;
                for n in nodes {
                    if let Some(at) = n.get("airingAt").and_then(|v| v.as_u64()) {
                        if at <= now_unix {
                            latest = Some(latest.map_or(at, |prev: u64| prev.max(at)));
                        }
                    }
                }
                if let Some(t) = latest {
                    out.insert(id.to_string(), t);
                }
            }
        }
    }

    out
}

#[derive(Debug, Clone, Default)]
pub struct AiringWithSequelsResult {
    pub airing_times: HashMap<String, u64>,
    pub sequel_roots: HashMap<String, String>,
}

/// Fetches the most recent aired episode Unix timestamp for each seed AniList ID and
/// automatically follows AniList `SEQUEL` relations (including chained sequels) via batched BFS.
/// Explicitly skips any IDs present in `dropped_ids`.
pub fn fetch_anilist_latest_airing_with_sequels(
    seed_ids: &[String],
    dropped_ids: &HashSet<String>,
    now_unix: u64,
) -> AiringWithSequelsResult {
    let mut result = AiringWithSequelsResult::default();
    let seeds: Vec<i64> = seed_ids
        .iter()
        .map(|s| s.trim())
        .filter(|s| !dropped_ids.contains(*s))
        .filter_map(|s| s.parse::<i64>().ok())
        .filter(|&id| id > 0)
        .collect();
    if seeds.is_empty() {
        return result;
    }

    let mut visited: HashSet<i64> = HashSet::new();
    // (anilist_id, root_seed_id)
    let mut frontier: Vec<(i64, String)> = seeds
        .into_iter()
        .map(|id| (id, id.to_string()))
        .collect();
    let mut need_last_page: Vec<(i64, i64)> = Vec::new();

    for _hop in 0..6 {
        let mut batch: Vec<(i64, String)> = Vec::new();
        for (id, root_id) in frontier {
            let id_str = id.to_string();
            if dropped_ids.contains(&id_str) || !visited.insert(id) {
                continue;
            }
            batch.push((id, root_id));
            if visited.len() >= 300 {
                break;
            }
        }
        if batch.is_empty() {
            break;
        }

        let root_lookup: HashMap<i64, String> = batch.iter().cloned().collect();
        let batch_ids: Vec<i64> = batch.iter().map(|(id, _)| *id).collect();
        let mut next_frontier: Vec<(i64, String)> = Vec::new();

        for chunk in batch_ids.chunks(25) {
            let query = "query ($ids: [Int]) {
              Page(page: 1, perPage: 25) {
                media(id_in: $ids, type: ANIME) {
                  id
                  status
                  isAdult
                  endDate { year month day }
                  airingSchedule(notYetAired: false, page: 1, perPage: 50) {
                    pageInfo { lastPage }
                    nodes { episode airingAt }
                  }
                  relations {
                    edges {
                      relationType
                      node {
                        id
                        type
                        isAdult
                      }
                    }
                  }
                }
              }
            }";
            let payload = serde_json::json!({
                "query": query,
                "variables": { "ids": chunk }
            });
            let Ok(resp) = http_post_json(ANILIST_GRAPHQL, &payload, &[], 12) else {
                continue;
            };
            let Some(media) = resp
                .pointer("/data/Page/media")
                .and_then(|v| v.as_array())
            else {
                continue;
            };
            for item in media {
                let Some(id) = item.get("id").and_then(|v| v.as_i64()) else {
                    continue;
                };
                let id_str = id.to_string();
                if dropped_ids.contains(&id_str) {
                    continue;
                }
                let root_id = root_lookup
                    .get(&id)
                    .cloned()
                    .unwrap_or_else(|| id_str.clone());
                if id_str != root_id {
                    result.sequel_roots.entry(id_str.clone()).or_insert_with(|| root_id.clone());
                }

                let is_adult = item.get("isAdult").and_then(|v| v.as_bool()).unwrap_or(false);
                if !is_adult {
                    let (ts, last_page) = parse_latest_aired_from_media(item, now_unix);
                    if let Some(lp) = last_page {
                        need_last_page.push((id, lp));
                    } else if let Some(t) = ts {
                        result.airing_times.insert(id_str, t);
                    }
                }

                if let Some(edges) = item
                    .pointer("/relations/edges")
                    .and_then(|v| v.as_array())
                {
                    for edge in edges {
                        let rel = edge.get("relationType").and_then(|v| v.as_str()).unwrap_or("");
                        if rel != "SEQUEL" {
                            continue;
                        }
                        let Some(node) = edge.get("node") else {
                            continue;
                        };
                        let n_type = node.get("type").and_then(|v| v.as_str()).unwrap_or("");
                        let n_adult = node.get("isAdult").and_then(|v| v.as_bool()).unwrap_or(false);
                        let Some(nid) = node.get("id").and_then(|v| v.as_i64()) else {
                            continue;
                        };
                        if n_type == "ANIME"
                            && !n_adult
                            && nid > 0
                            && !dropped_ids.contains(&nid.to_string())
                            && !visited.contains(&nid)
                        {
                            next_frontier.push((nid, root_id.clone()));
                        }
                    }
                }
            }
        }
        frontier = next_frontier;
        if frontier.is_empty() || visited.len() >= 300 {
            break;
        }
    }

    for (id, lp) in need_last_page {
        let query = "query ($id: Int, $page: Int) {
          Media(id: $id, type: ANIME) {
            id
            airingSchedule(notYetAired: false, page: $page, perPage: 50) {
              nodes { episode airingAt }
            }
          }
        }";
        let payload = serde_json::json!({
            "query": query,
            "variables": { "id": id, "page": lp }
        });
        if let Ok(resp) = http_post_json(ANILIST_GRAPHQL, &payload, &[], 10) {
            if let Some(nodes) = resp
                .pointer("/data/Media/airingSchedule/nodes")
                .and_then(|v| v.as_array())
            {
                let mut latest = None;
                for n in nodes {
                    if let Some(at) = n.get("airingAt").and_then(|v| v.as_u64()) {
                        if at <= now_unix {
                            latest = Some(latest.map_or(at, |prev: u64| prev.max(at)));
                        }
                    }
                }
                if let Some(t) = latest {
                    result.airing_times.insert(id.to_string(), t);
                }
            }
        }
    }

    result
}

pub fn load_or_fetch_poster_bytes(anilist_id: &str, url: Option<&str>) -> Option<Vec<u8>> {
    let clean_id: String = anilist_id
        .chars()
        .filter(|c| c.is_ascii_alphanumeric() || *c == '_' || *c == '-')
        .collect();
    if clean_id.is_empty() {
        return None;
    }
    let dir = posters_cache_dir();
    let cache_path = dir.join(format!("{clean_id}.img"));
    if let Ok(bytes) = std::fs::read(&cache_path) {
        if !bytes.is_empty() {
            return Some(bytes);
        }
    }

    let safe_url = url.and_then(crate::cinema::safe_cinema_image_url)?;
    let bytes = http_get_bytes(&safe_url, &[], 12).ok()?;
    if bytes.is_empty() {
        return None;
    }
    let _ = std::fs::create_dir_all(&dir);
    let tmp = dir.join(format!("{clean_id}.img.tmp"));
    if std::fs::write(&tmp, &bytes).is_ok() {
        let _ = std::fs::rename(&tmp, &cache_path);
    }
    Some(bytes)
}

pub fn decode_poster_color_image(bytes: &[u8]) -> Option<ColorImage> {
    let img = image::load_from_memory(bytes).ok()?;
    let rgba = img.to_rgba8();
    let size = [rgba.width() as usize, rgba.height() as usize];
    Some(ColorImage::from_rgba_unmultiplied(size, rgba.as_raw()))
}

/// Computes normalized UV coordinates for `object-fit: cover` inside a target rectangle
/// (e.g. strict 2:3 poster aspect ratio), preventing stretching or distortion.
pub fn cover_crop_uv(image_size: [usize; 2], target_size: Vec2) -> Rect {
    let iw = image_size[0].max(1) as f32;
    let ih = image_size[1].max(1) as f32;
    let tw = target_size.x.max(1.0);
    let th = target_size.y.max(1.0);

    let img_aspect = iw / ih;
    let dst_aspect = tw / th;

    if (img_aspect - dst_aspect).abs() < 0.001 {
        return Rect::from_min_max(Pos2::ZERO, Pos2::new(1.0, 1.0));
    }
    if img_aspect > dst_aspect {
        // Source is wider than 2:3 -> crop horizontally
        let visible_w = dst_aspect / img_aspect;
        let pad_x = (1.0 - visible_w) * 0.5;
        Rect::from_min_max(Pos2::new(pad_x, 0.0), Pos2::new(1.0 - pad_x, 1.0))
    } else {
        // Source is taller than 2:3 -> crop vertically
        let visible_h = img_aspect / dst_aspect;
        let pad_y = (1.0 - visible_h) * 0.5;
        Rect::from_min_max(Pos2::new(0.0, pad_y), Pos2::new(1.0, 1.0 - pad_y))
    }
}

#[derive(Default)]
pub struct PosterCache {
    pub textures: HashMap<String, TextureHandle>,
    pub inflight: HashSet<String>,
    pub failed: HashSet<String>,
}

impl PosterCache {
    pub fn try_load_from_disk(&mut self, ctx: &egui::Context, anilist_id: &str) -> bool {
        if self.textures.contains_key(anilist_id) {
            return true;
        }
        let clean_id: String = anilist_id
            .chars()
            .filter(|c| c.is_ascii_alphanumeric() || *c == '_' || *c == '-')
            .collect();
        if clean_id.is_empty() {
            return false;
        }
        let cache_path = posters_cache_dir().join(format!("{clean_id}.img"));
        let Ok(bytes) = std::fs::read(&cache_path) else {
            return false;
        };
        let Some(cimg) = decode_poster_color_image(&bytes) else {
            return false;
        };
        let handle = ctx.load_texture(
            format!("poster_{clean_id}"),
            cimg,
            TextureOptions::LINEAR,
        );
        self.textures.insert(anilist_id.to_string(), handle);
        true
    }

    pub fn insert_image(&mut self, ctx: &egui::Context, anilist_id: &str, image: ColorImage) {
        self.inflight.remove(anilist_id);
        self.failed.remove(anilist_id);
        let handle = ctx.load_texture(
            format!("poster_{anilist_id}"),
            image,
            TextureOptions::LINEAR,
        );
        self.textures.insert(anilist_id.to_string(), handle);
    }

    pub fn mark_failed(&mut self, anilist_id: &str) {
        self.inflight.remove(anilist_id);
        self.failed.insert(anilist_id.to_string());
    }
}

/// Renders a crisp `2:3` poster card artwork (`object-cover` cropped) with fallback
/// placeholder, subtle 1px border, and optional top-right badge. Returns the allocated `Response`.
pub fn draw_poster_2_3_in_rect(
    painter: &egui::Painter,
    textures: &HashMap<String, TextureHandle>,
    anilist_id: &str,
    title: &str,
    rect: Rect,
    top_right_badge: Option<&str>,
    hovered: bool,
    interactive: bool,
) {
    let width = rect.width().max(1.0);
    let height = rect.height().max(1.0);
    let size = rect.size();
    let radius = CornerRadius::same(theme::RADIUS_MD);

    if let Some(tex) = textures.get(anilist_id) {
        let uv = cover_crop_uv(tex.size(), size);
        theme::draw_rounded_image(painter, tex.id(), rect, uv, radius);
    } else {
        // Fallback placeholder with strict 2:3 framing
        painter.rect_filled(rect, radius, theme::glass_elevated_fill());
        // Subtle top accent bar on fallback
        let bar_rect = Rect::from_min_size(rect.min, Vec2::new(rect.width(), 3.0));
        painter.rect_filled(
            bar_rect,
            CornerRadius {
                nw: theme::RADIUS_MD,
                ne: theme::RADIUS_MD,
                sw: 0,
                se: 0,
            },
            theme::accent(),
        );

        let initials: String = title
            .split_whitespace()
            .filter_map(|w| w.chars().next())
            .take(3)
            .collect::<String>()
            .to_uppercase();
        if !initials.is_empty() && width >= 60.0 {
            painter.text(
                Pos2::new(rect.center().x, rect.center().y - (height * 0.08)),
                egui::Align2::CENTER_CENTER,
                initials,
                egui::FontId::proportional((width * 0.20).clamp(12.0, 26.0)),
                theme::TEXT_MUTED,
            );
        }
        if width >= 88.0 {
            let clipped: String = title.chars().take(28).collect();
            painter.text(
                Pos2::new(rect.center().x, rect.bottom() - 20.0),
                egui::Align2::CENTER_CENTER,
                shape_for_egui(&clipped),
                egui::FontId::proportional(11.0),
                theme::TEXT_SECONDARY,
            );
        }
    }

    if let Some(badge) = top_right_badge {
        if width >= 72.0 && !badge.is_empty() {
            let galley = painter.layout_no_wrap(
                badge.to_string(),
                egui::FontId::proportional(10.5),
                Color32::WHITE,
            );
            let pad = Vec2::new(6.0, 2.5);
            let badge_size = galley.size() + pad * 2.0;
            let badge_rect = Rect::from_min_size(
                Pos2::new(rect.right() - badge_size.x - 6.0, rect.top() + 6.0),
                badge_size,
            );
            painter.rect_filled(
                badge_rect,
                CornerRadius::same(theme::RADIUS_XS),
                Color32::from_rgba_unmultiplied(11, 13, 18, 220),
            );
            painter.rect_stroke(
                badge_rect,
                CornerRadius::same(theme::RADIUS_XS),
                Stroke::new(1.0, theme::BORDER_SUBTLE),
                egui::StrokeKind::Inside,
            );
            painter.galley(badge_rect.min + pad, galley, Color32::WHITE);
        }
    }

    let border_stroke = if hovered && interactive {
        Stroke::new(1.5, theme::accent())
    } else {
        Stroke::new(1.0, theme::glass_border_subtle())
    };
    painter.rect_stroke(rect, radius, border_stroke, egui::StrokeKind::Inside);
}

pub fn draw_poster_2_3(
    ui: &mut egui::Ui,
    textures: &HashMap<String, TextureHandle>,
    anilist_id: &str,
    title: &str,
    width: f32,
    top_right_badge: Option<&str>,
    sense: egui::Sense,
) -> egui::Response {
    let height = (width * 1.5).round();
    let size = Vec2::new(width, height);
    let (rect, response) = ui.allocate_exact_size(size, sense);
    let painter = ui.painter_at(rect);
    draw_poster_2_3_in_rect(
        &painter,
        textures,
        anilist_id,
        title,
        rect,
        top_right_badge,
        response.hovered(),
        sense.interactive(),
    );

    if response.hovered() && sense.interactive() {
        ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
    }

    let _ = RichText::new("");
    response
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn computes_object_cover_uv_crop_without_distortion() {
        // Exact 2:3 image -> full UV
        let exact = cover_crop_uv([400, 600], Vec2::new(120.0, 180.0));
        assert!((exact.min.x - 0.0).abs() < 0.01);
        assert!((exact.max.x - 1.0).abs() < 0.01);
        assert!((exact.min.y - 0.0).abs() < 0.01);
        assert!((exact.max.y - 1.0).abs() < 0.01);

        // Wide 1:1 square image in 2:3 box -> crops left/right symmetrically
        let wide = cover_crop_uv([600, 600], Vec2::new(120.0, 180.0));
        assert!(wide.min.x > 0.15 && wide.max.x < 0.85);
        assert!((wide.min.y - 0.0).abs() < 0.001);
        assert!((wide.max.y - 1.0).abs() < 0.001);
    }

    #[test]
    fn allows_only_https_anilist_poster_urls() {
        assert!(safe_anilist_image_url("https://s4.anilist.co/file/cover.jpg").is_some());
        assert!(safe_anilist_image_url("http://s4.anilist.co/file/cover.jpg").is_none());
        assert!(safe_anilist_image_url("https://evil.example/cover.jpg").is_none());
    }

    #[test]
    fn filters_latest_episodes_to_at_most_one_week_old() {
        let now = 1_795_800_000_u64;
        assert!(is_within_one_week(Some(now - 3_600), now));
        assert!(is_within_one_week(Some(now - ONE_WEEK_SECS), now));
        assert!(!is_within_one_week(Some(now - ONE_WEEK_SECS - 1), now));
        assert!(!is_within_one_week(None, now));

        let finished_old = serde_json::json!({
            "status": "FINISHED",
            "endDate": { "year": 2023, "month": 10, "day": 1 },
            "airingSchedule": { "pageInfo": { "lastPage": 1 }, "nodes": [] }
        });
        let (ts_old, lp_old) = parse_latest_aired_from_media(&finished_old, now);
        assert!(lp_old.is_none());
        assert!(!is_within_one_week(ts_old, now));

        let recent_show = serde_json::json!({
            "status": "RELEASING",
            "endDate": { "year": null, "month": null, "day": null },
            "airingSchedule": {
                "pageInfo": { "lastPage": 1 },
                "nodes": [
                    { "episode": 1, "airingAt": now - 10 * 86_400 },
                    { "episode": 2, "airingAt": now - 2 * 86_400 }
                ]
            }
        });
        let (ts_recent, lp_recent) = parse_latest_aired_from_media(&recent_show, now);
        assert!(lp_recent.is_none());
        assert_eq!(ts_recent, Some(now - 2 * 86_400));
        assert!(is_within_one_week(ts_recent, now));
    }

    #[test]
    fn sorts_franchise_entries_chronologically_with_movies_between_seasons() {
        let mut entries = vec![
            parse_franchise_node(
                &serde_json::json!({
                    "id": 300,
                    "type": "ANIME",
                    "format": "TV",
                    "title": { "english": "Show Season 3" },
                    "episodes": 12,
                    "seasonYear": 2024,
                    "startDate": { "year": 2024, "month": 1, "day": 10 }
                }),
                "SEQUEL",
            )
            .unwrap(),
            parse_franchise_node(
                &serde_json::json!({
                    "id": 250,
                    "type": "ANIME",
                    "format": "MOVIE",
                    "title": { "english": "Show Movie" },
                    "episodes": 1,
                    "seasonYear": 2022,
                    "startDate": { "year": 2022, "month": 11, "day": 5 }
                }),
                "SIDE_STORY",
            )
            .unwrap(),
            parse_franchise_node(
                &serde_json::json!({
                    "id": 100,
                    "type": "ANIME",
                    "format": "TV",
                    "title": { "english": "Show Season 1" },
                    "episodes": 24,
                    "seasonYear": 2020,
                    "startDate": { "year": 2020, "month": 4, "day": 1 }
                }),
                "PREQUEL",
            )
            .unwrap(),
            parse_franchise_node(
                &serde_json::json!({
                    "id": 200,
                    "type": "ANIME",
                    "format": "TV",
                    "title": { "english": "Show Season 2" },
                    "episodes": 12,
                    "seasonYear": 2022,
                    "startDate": { "year": 2022, "month": 4, "day": 3 }
                }),
                "CURRENT",
            )
            .unwrap(),
            // Non-anime node (e.g., MANGA) must be ignored
        ];
        assert!(
            parse_franchise_node(
                &serde_json::json!({
                    "id": 999,
                    "type": "MANGA",
                    "title": { "english": "Original Manga" }
                }),
                "ADAPTATION"
            )
            .is_none()
        );

        sort_franchise_chronologically(&mut entries);
        let ordered_titles: Vec<&str> = entries.iter().map(|e| e.title.as_str()).collect();
        assert_eq!(
            ordered_titles,
            vec![
                "Show Season 1",
                "Show Season 2",
                "Show Movie",
                "Show Season 3",
            ]
        );
    }

    #[test]
    fn parses_discovery_feed_three_sections() {
        let payload = serde_json::json!({
            "data": {
                "latest": { "media": [{ "id": 1, "title": { "english": "Airing Show" }, "format": "TV", "averageScore": 82, "episodes": 12, "seasonYear": 2026 }] },
                "trending": { "media": [{ "id": 2, "title": { "romaji": "Trending Show" }, "format": "TV", "averageScore": 88, "episodes": 24, "seasonYear": 2026 }] },
                "topRated": { "media": [{ "id": 3, "title": { "english": "Classic Movie" }, "format": "MOVIE", "averageScore": 92, "episodes": 1, "seasonYear": 2016 }] }
            }
        });
        let feed = parse_discovery_feed_response(&payload);
        assert_eq!(feed.latest_releases.len(), 1);
        assert_eq!(feed.latest_releases[0].title, "Airing Show");
        assert_eq!(feed.trending.len(), 1);
        assert_eq!(feed.trending[0].title, "Trending Show");
        assert_eq!(feed.top_rated.len(), 1);
        assert_eq!(feed.top_rated[0].format.as_deref(), Some("MOVIE"));
    }

    #[test]
    fn parses_discovery_category_page_with_pagination() {
        let payload = serde_json::json!({
            "data": {
                "Page": {
                    "pageInfo": { "hasNextPage": true },
                    "media": [
                        { "id": 10, "title": { "english": "Show 10" }, "format": "TV", "averageScore": 85 },
                        { "id": 20, "title": { "romaji": "Show 20" }, "format": "OVA", "episodes": 4, "status": "FINISHED" }
                    ]
                }
            }
        });
        let (items, has_next) = parse_discovery_category_page_response(&payload, "/data/Page");
        assert!(has_next);
        assert_eq!(items.len(), 2);
        assert_eq!(items[0].title, "Show 10");
        assert_eq!(items[1].anilist_id, "20");
    }

    #[test]
    fn build_watch_order_integrates_canon_movies_and_separates_side_stories() {
        let mk = |id: &str, title: &str, fmt: &str, y: u32, m: u32, rel: &str| FranchiseEntry {
            anilist_id: id.to_string(),
            title: title.to_string(),
            english_title: Some(title.to_string()),
            romaji_title: None,
            format: Some(fmt.to_string()),
            relation_type: rel.to_string(),
            season_year: Some(y),
            start_date: (Some(y), Some(m), Some(1)),
            total_episodes: Some(12),
            score: Some(85),
            cover_url: None,
            genres: Vec::new(),
            description: None,
            mal_id: String::new(),
            media_kind: MediaKind::Anime,
            imdb_id: None,
            tmdb_id: None,
        };
        let graph = FranchiseGraph {
            entries: vec![
                mk("101", "Season 1", "TV", 2019, 4, "Current"),
                mk("102", "Canon Movie", "MOVIE", 2020, 10, "Sequel"),
                mk("103", "Season 2", "TV", 2021, 12, "Sequel"),
                mk("201", "Side OVA", "OVA", 2020, 6, "Side Story"),
                mk("202", "Recap Film", "MOVIE", 2020, 8, "Summary"),
            ],
            edges: vec![
                FranchiseEdge { from_id: "101".into(), to_id: "102".into(), relation_type: "SEQUEL".into() },
                FranchiseEdge { from_id: "102".into(), to_id: "103".into(), relation_type: "SEQUEL".into() },
                FranchiseEdge { from_id: "101".into(), to_id: "201".into(), relation_type: "SIDE_STORY".into() },
                FranchiseEdge { from_id: "201".into(), to_id: "101".into(), relation_type: "PARENT".into() },
                FranchiseEdge { from_id: "101".into(), to_id: "202".into(), relation_type: "SUMMARY".into() },
            ],
        };
        let res = build_watch_order(&graph, "201");
        let main_ids: Vec<&str> = res.main_story.iter().map(|n| n.entry.anilist_id.as_str()).collect();
        let side_ids: Vec<&str> = res.side_stories.iter().map(|n| n.entry.anilist_id.as_str()).collect();
        let rel_ids: Vec<&str> = res.release_order.iter().map(|e| e.anilist_id.as_str()).collect();
        assert_eq!(main_ids, vec!["101", "102", "103"]);
        assert_eq!(side_ids, vec!["201", "202"]);
        assert_eq!(rel_ids, vec!["101", "201", "202", "102", "103"]);
    }
}
