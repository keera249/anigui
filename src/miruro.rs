use crate::http::http_get_text;
use crate::models::{
    AnimeSearchResult, NextEpisodeCountdown, RawSubtitleRef, StreamCandidate, WatchMode,
};
use anyhow::{Result, bail};
use percent_encoding::{NON_ALPHANUMERIC, utf8_percent_encode};
use regex::Regex;
use std::cmp::Ordering;
use std::collections::{HashMap, HashSet};
use std::sync::OnceLock;
use url::Url;

pub fn encode_query(q: &str) -> String {
    utf8_percent_encode(q.trim(), NON_ALPHANUMERIC).to_string()
}

pub fn normalize_exact_title(s: &str) -> String {
    s.to_lowercase()
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

/// Filters parsed search results by exact normalized English, Romaji, or primary title.
pub fn filter_exact_matches(
    mut results: Vec<AnimeSearchResult>,
    query: &str,
) -> Vec<AnimeSearchResult> {
    let target = normalize_exact_title(query);
    results.retain(|item| {
        normalize_exact_title(&item.title) == target
            || item
                .english_title
                .as_deref()
                .is_some_and(|e| normalize_exact_title(e) == target)
            || item
                .romaji_title
                .as_deref()
                .is_some_and(|r| normalize_exact_title(r) == target)
    });
    results
}

/// Replicates `miruro_search` + `exact_match` filter from edited `ani-cli`.
pub fn miruro_search(
    query: &str,
    exact_match: bool,
    miruro_base: &str,
) -> Result<Vec<AnimeSearchResult>> {
    let clean_q = query.trim().replace('+', " ");
    if clean_q.is_empty() {
        bail!("Search query cannot be empty");
    }
    let url = format!(
        "{}/search?q={}",
        miruro_base.trim_end_matches('/'),
        encode_query(&clean_q)
    );
    let page = http_get_text(&url, &[], 12)?;
    let mut results = parse_miruro_search_html(&page);

    if exact_match {
        results = filter_exact_matches(results, &clean_q);
        if results.is_empty() {
            bail!("No exact match found for '{clean_q}'!");
        }
    }

    Ok(results)
}

pub fn parse_miruro_search_html(page: &str) -> Vec<AnimeSearchResult> {
    static RE_ID: OnceLock<Regex> = OnceLock::new();
    static RE_EXT: OnceLock<Regex> = OnceLock::new();
    static RE_TITLE: OnceLock<Regex> = OnceLock::new();
    static RE_MAL: OnceLock<Regex> = OnceLock::new();
    static RE_AL: OnceLock<Regex> = OnceLock::new();
    static RE_ENG: OnceLock<Regex> = OnceLock::new();
    static RE_ROM: OnceLock<Regex> = OnceLock::new();
    static RE_FMT: OnceLock<Regex> = OnceLock::new();
    static RE_STATUS: OnceLock<Regex> = OnceLock::new();

    let re_id = RE_ID.get_or_init(|| Regex::new(r#"^\{?id:"([^"]+)""#).unwrap());
    let re_ext = RE_EXT.get_or_init(|| Regex::new(r#"external_ids:\{(.*?)\},title:"#).unwrap());
    let re_title = RE_TITLE.get_or_init(|| Regex::new(r#"title:\{(.*?)\},format:"#).unwrap());
    let re_mal = RE_MAL.get_or_init(|| Regex::new(r#"mal:\["([^"]+)"\]"#).unwrap());
    let re_al = RE_AL.get_or_init(|| Regex::new(r#"anilist:\["([^"]+)"\]"#).unwrap());
    let re_eng = RE_ENG.get_or_init(|| Regex::new(r#"english:"((?:\\.|[^"\\])+)""#).unwrap());
    let re_rom = RE_ROM.get_or_init(|| Regex::new(r#"romaji:"((?:\\.|[^"\\])*)""#).unwrap());
    let re_fmt = RE_FMT.get_or_init(|| Regex::new(r#"format:"?([A-Za-z0-9_]+)"?"#).unwrap());
    let re_status = RE_STATUS.get_or_init(|| Regex::new(r#"status:"?([A-Za-z0-9_ ]+)"?"#).unwrap());
    let today = crate::discovery::current_utc_ymd();

    let mut out = Vec::new();
    for line in page.lines() {
        let Some(items_pos) = line.find("items:[") else {
            continue;
        };
        let after_items = &line[items_pos + "items:[".len()..];
        let slice = if let Some(end_pos) = after_items.find("],entityItems:") {
            &after_items[..end_pos]
        } else {
            after_items
        };

        for raw_chunk in slice.split("},{id:\"") {
            let chunk = if raw_chunk.starts_with("{id:\"") || raw_chunk.starts_with("id:\"") {
                if raw_chunk.starts_with("id:\"") {
                    format!("{{{raw_chunk}")
                } else {
                    raw_chunk.to_string()
                }
            } else {
                format!("{{id:\"{raw_chunk}")
            };

            let Some(miruro_id) = re_id
                .captures(&chunk)
                .and_then(|c| c.get(1))
                .map(|m| m.as_str().to_string())
            else {
                continue;
            };
            let Some(ext_block) = re_ext
                .captures(&chunk)
                .and_then(|c| c.get(1))
                .map(|m| m.as_str())
            else {
                continue;
            };
            let Some(title_block) = re_title
                .captures(&chunk)
                .and_then(|c| c.get(1))
                .map(|m| m.as_str())
            else {
                continue;
            };

            let Some(anilist_id) = re_al
                .captures(ext_block)
                .and_then(|c| c.get(1))
                .map(|m| m.as_str().to_string())
            else {
                continue;
            };
            let mal_id = re_mal
                .captures(ext_block)
                .and_then(|c| c.get(1))
                .map(|m| m.as_str().to_string())
                .unwrap_or_default();

            let english_title = re_eng
                .captures(title_block)
                .and_then(|c| c.get(1))
                .map(|m| unescape_js_str(m.as_str()))
                .filter(|s| !s.trim().is_empty());
            let romaji_title = re_rom
                .captures(title_block)
                .and_then(|c| c.get(1))
                .map(|m| unescape_js_str(m.as_str()))
                .filter(|s| !s.trim().is_empty());

            let title = english_title
                .clone()
                .or_else(|| romaji_title.clone())
                .unwrap_or_else(|| miruro_id.clone());

            let format = re_fmt
                .captures(&chunk)
                .and_then(|c| c.get(1))
                .map(|m| m.as_str().to_string())
                .filter(|f| f != "null");
            let status = re_status
                .captures(&chunk)
                .and_then(|c| c.get(1))
                .map(|m| m.as_str().trim().to_string())
                .filter(|s| !s.eq_ignore_ascii_case("null") && !s.is_empty());
            if crate::discovery::is_unreleased_media_lenient(status.as_deref(), None, None, false, today) {
                continue;
            }

            let anime_id = format!("{anilist_id}:{miruro_id}:{mal_id}");
            out.push(AnimeSearchResult {
                anime_id,
                anilist_id,
                miruro_id,
                mal_id,
                title,
                english_title,
                romaji_title,
                format,
                cover_url: None,
                banner_url: None,
                score: None,
                total_episodes: None,
                season_year: None,
                genres: Vec::new(),
                description: None,
                media_kind: crate::models::MediaKind::Anime,
                imdb_id: None,
                tmdb_id: None,
            });
        }
    }
    out
}

fn unescape_js_str(s: &str) -> String {
    s.replace("\\\"", "\"")
        .replace("\\'", "'")
        .replace("\\\\", "\\")
}

pub fn extract_miruro_show_id(anime_id: &str) -> &str {
    let rest = anime_id
        .split_once(':')
        .map(|(_, r)| r)
        .unwrap_or(anime_id);
    rest.split(':').next().unwrap_or(rest)
}

pub fn extract_anilist_id(anime_id: &str) -> &str {
    let stripped = anime_id.strip_prefix("al:").unwrap_or(anime_id);
    stripped.split(':').next().unwrap_or(stripped)
}

pub fn extract_mal_id(anime_id: &str) -> &str {
    anime_id.rsplit(':').next().unwrap_or("")
}

/// Replicates `miruro_episodes` from edited `ani-cli`.
pub fn miruro_episodes(anime_id: &str, miruro_base: &str) -> Result<Vec<String>> {
    let show_id = extract_miruro_show_id(anime_id);
    let url = format!(
        "{}/watch/{show_id}/x?ep=1",
        miruro_base.trim_end_matches('/')
    );
    let page = http_get_text(&url, &[], 12)?;
    let eps = parse_miruro_episodes_html(&page);
    if eps.is_empty() {
        bail!("No episodes found for show '{show_id}'");
    }
    Ok(eps)
}

pub fn parse_miruro_episodes_html(page: &str) -> Vec<String> {
    static RE_EP: OnceLock<Regex> = OnceLock::new();
    let re = RE_EP
        .get_or_init(|| Regex::new(r"(?:[,{;]number:|[.]number=)([0-9]+(?:[.][0-9]+)?)").unwrap());

    let mut seen = HashSet::new();
    let mut parsed: Vec<(f64, String)> = Vec::new();
    for cap in re.captures_iter(page) {
        let ep_str = cap[1].to_string();
        if let Ok(num) = ep_str.parse::<f64>() {
            let key = format!("{num:.6}");
            if seen.insert(key) {
                parsed.push((num, ep_str));
            }
        }
    }
    parsed.sort_by(|a, b| a.0.partial_cmp(&b.0).unwrap_or(Ordering::Equal));
    parsed.into_iter().map(|(_, s)| s).collect()
}

/// Resolves relative/root-relative/protocol-relative URLs inside an HLS `.m3u8` playlist.
pub fn resolve_m3u8_url(raw_ref: &str, playlist_url: &str) -> String {
    let trimmed = raw_ref.trim();
    if trimmed.starts_with("http://") || trimmed.starts_with("https://") {
        return trimmed.to_string();
    }
    if trimmed.starts_with("//") {
        return format!("https:{trimmed}");
    }
    if let Ok(base) = Url::parse(playlist_url) {
        if let Ok(joined) = base.join(trimmed) {
            return joined.to_string();
        }
    }
    let no_query = playlist_url.split('?').next().unwrap_or(playlist_url);
    if trimmed.starts_with('/') {
        let origin = playlist_url
            .split('/')
            .take(3)
            .collect::<Vec<_>>()
            .join("/");
        format!("{origin}{trimmed}")
    } else if let Some((dir, _)) = no_query.rsplit_once('/') {
        format!("{dir}/{trimmed}")
    } else {
        trimmed.to_string()
    }
}

/// Replicates `miruro_m3u8`: returns `(audio_url, Vec<(quality_label, stream_url)>)`.
pub fn parse_miruro_m3u8(playlist: &str, playlist_url: &str) -> Option<(String, Vec<(String, String)>)> {
    if !playlist.contains("#EXTM3U") {
        return None;
    }
    static RE_URI: OnceLock<Regex> = OnceLock::new();
    static RE_RES: OnceLock<Regex> = OnceLock::new();
    let re_uri = RE_URI.get_or_init(|| Regex::new(r#"URI="([^"]*)""#).unwrap());
    let re_res = RE_RES.get_or_init(|| Regex::new(r"RESOLUTION=\d+x(\d+)").unwrap());

    let lines: Vec<&str> = playlist.lines().map(|l| l.trim_end_matches('\r')).collect();

    let audio_line = lines
        .iter()
        .copied()
        .find(|l| l.starts_with("#EXT-X-MEDIA:") && l.contains("TYPE=AUDIO") && l.contains("DEFAULT=YES"))
        .or_else(|| {
            lines
                .iter()
                .copied()
                .find(|l| l.starts_with("#EXT-X-MEDIA:") && l.contains("TYPE=AUDIO"))
        });

    let audio_url = audio_line
        .and_then(|l| re_uri.captures(l))
        .and_then(|c| c.get(1))
        .map(|m| m.as_str())
        .filter(|u| !u.is_empty())
        .map(|u| resolve_m3u8_url(u, playlist_url))
        .unwrap_or_default();

    let mut variants: Vec<(u32, usize, String, String)> = Vec::new();
    let mut idx = 0;
    while idx < lines.len() {
        let line = lines[idx];
        if line.starts_with("#EXT-X-STREAM-INF:") {
            let quality = re_res
                .captures(line)
                .and_then(|c| c.get(1))
                .map(|m| format!("{}p", m.as_str()))
                .unwrap_or_else(|| "default".to_string());
            let rank = quality.trim_end_matches('p').parse::<u32>().unwrap_or(0);
            if let Some(&next_line) = lines.get(idx + 1) {
                let trimmed_next = next_line.trim();
                if !trimmed_next.is_empty() && !trimmed_next.starts_with('#') {
                    let abs_url = resolve_m3u8_url(trimmed_next, playlist_url);
                    variants.push((rank, idx, quality, abs_url));
                    idx += 2;
                    continue;
                }
            }
        }
        idx += 1;
    }

    variants.sort_by(|a, b| b.0.cmp(&a.0).then_with(|| a.1.cmp(&b.1)));
    let out: Vec<(String, String)> = if variants.is_empty() {
        vec![("default".to_string(), playlist_url.to_string())]
    } else {
        variants
            .into_iter()
            .map(|(_, _, q, u)| (q, u))
            .collect()
    };

    Some((audio_url, out))
}

fn pick_subtitle_from_entries<'a, I>(entries: I, is_arabic: bool) -> Option<String>
where
    I: Iterator<Item = &'a str>,
{
    static RE_AR: OnceLock<Regex> = OnceLock::new();
    static RE_EN: OnceLock<Regex> = OnceLock::new();
    static RE_FORCED_SIGNS: OnceLock<Regex> = OnceLock::new();
    static RE_DEFAULT: OnceLock<Regex> = OnceLock::new();
    static RE_FILE: OnceLock<Regex> = OnceLock::new();

    let re_ar = RE_AR.get_or_init(|| {
        Regex::new(r#"language:"[Aa][Rr](?:-[^"]+|a|abic)?"|label:"[Aa]rabic|label:"[^"]*العربية"#)
            .unwrap()
    });
    let re_en = RE_EN.get_or_init(|| {
        Regex::new(r#"language:"en(?:-[^"]+|g)?"|language:"[Ee]nglish"|label:"[Ee]nglish"#).unwrap()
    });
    let re_forced_signs = RE_FORCED_SIGNS
        .get_or_init(|| Regex::new(r#"(?i)label:"[^"]*(?:forced|signs)"#).unwrap());
    let re_default = RE_DEFAULT.get_or_init(|| Regex::new(r"[,{]default:true[,}]").unwrap());
    let re_file = RE_FILE.get_or_init(|| Regex::new(r#"file:"([^"]*)""#).unwrap());

    let matcher = if is_arabic { re_ar } else { re_en };
    let mut chosen: Option<String> = None;

    for entry in entries {
        if !matcher.is_match(entry) || re_forced_signs.is_match(entry) {
            continue;
        }
        let Some(file_url) = re_file
            .captures(entry)
            .and_then(|c| c.get(1))
            .map(|m| unescape_js_str(&m.as_str().replace("\\/", "/")))
            .filter(|s| !s.is_empty())
        else {
            continue;
        };

        if chosen.is_none() || re_default.is_match(entry) {
            chosen = Some(file_url);
        }
    }

    chosen
}

fn extract_inline_subtitles_slice(prov_chunk: &str) -> &str {
    if let Some(start) = prov_chunk.find("subtitles:[") {
        let rest = &prov_chunk[start + "subtitles:[".len()..];
        let mut in_str = false;
        let mut escaped = false;
        let mut depth = 1usize;
        for (idx, ch) in rest.char_indices() {
            if escaped {
                escaped = false;
                continue;
            }
            if ch == '\\' && in_str {
                escaped = true;
                continue;
            }
            if ch == '"' {
                in_str = !in_str;
                continue;
            }
            if in_str {
                continue;
            }
            if ch == '[' {
                depth += 1;
            } else if ch == ']' {
                depth -= 1;
                if depth == 0 {
                    return &rest[..idx];
                }
            }
        }
    }
    prov_chunk
}

fn extract_provider_subtitle(prov_chunk: &str, hoisted: &str) -> RawSubtitleRef {
    static RE_SPLIT_OBJ: OnceLock<Regex> = OnceLock::new();
    static RE_SUB_VAR: OnceLock<Regex> = OnceLock::new();
    let re_split = RE_SPLIT_OBJ.get_or_init(|| Regex::new(r"\}\s*,\s*\{").unwrap());
    let re_sub_var = RE_SUB_VAR
        .get_or_init(|| Regex::new(r"subtitles:([a-zA-Z_$][a-zA-Z0-9_$]*)[,}]").unwrap());

    let inline_src = extract_inline_subtitles_slice(prov_chunk);
    let inline_objs: Vec<String> = re_split
        .split(inline_src)
        .map(|part| format!("{{{}}}", part.trim_matches(|c| c == '{' || c == '}')))
        .collect();

    let hoisted_objs: Vec<String> = if let Some(var_name) = re_sub_var
        .captures(prov_chunk)
        .and_then(|c| c.get(1))
        .map(|m| m.as_str())
    {
        let pat_idx = format!(r"{}\[\d+\]=(\{{[^}}]*\}})", regex::escape(var_name));
        let mut objs: Vec<String> = Regex::new(&pat_idx)
            .ok()
            .map(|re| {
                re.captures_iter(hoisted)
                    .filter_map(|c| c.get(1).map(|m| m.as_str().to_string()))
                    .collect()
            })
            .unwrap_or_default();
        if objs.is_empty() {
            let pat_arr = format!(r"{}=\[([^\]]*)\]", regex::escape(var_name));
            if let Ok(re_arr) = Regex::new(&pat_arr) {
                if let Some(arr_inner) = re_arr
                    .captures(hoisted)
                    .and_then(|c| c.get(1))
                    .map(|m| m.as_str())
                {
                    objs = re_split
                        .split(arr_inner)
                        .map(|part| format!("{{{}}}", part.trim_matches(|c| c == '{' || c == '}')))
                        .collect();
                }
            }
        }
        objs
    } else {
        Vec::new()
    };

    // 1. Native Arabic (inline, then hoisted)
    if let Some(ar) = pick_subtitle_from_entries(inline_objs.iter().map(String::as_str), true)
        .or_else(|| pick_subtitle_from_entries(hoisted_objs.iter().map(String::as_str), true))
    {
        return RawSubtitleRef::NativeArabic(ar);
    }

    // 2. English fallback marked as AutoTranslateEnglish (inline, then hoisted)
    if let Some(en) = pick_subtitle_from_entries(inline_objs.iter().map(String::as_str), false)
        .or_else(|| pick_subtitle_from_entries(hoisted_objs.iter().map(String::as_str), false))
    {
        return RawSubtitleRef::AutoTranslateEnglish(en);
    }

    RawSubtitleRef::None
}

/// Extracts `intro:start-end,outro:start-end,...` skip segments from a Miruro episode page.
pub fn parse_miruro_skip_times_html(page: &str) -> String {
    static RE_SKIP: OnceLock<Regex> = OnceLock::new();
    let re = RE_SKIP.get_or_init(|| {
        Regex::new(r#"\{kind:"(intro|outro|op|ed|recap)",start:([0-9]+(?:\.[0-9]+)?),end:([0-9]+(?:\.[0-9]+)?)\}"#).unwrap()
    });
    let mut seen = HashSet::new();
    let mut parts = Vec::new();
    for cap in re.captures_iter(page) {
        let item = format!("{}:{}-{}", &cap[1], &cap[2], &cap[3]);
        if seen.insert(item.clone()) {
            parts.push(item);
        }
    }
    parts.join(",")
}

/// Replicates `miruro_media` from edited `ani-cli`.
pub fn miruro_media(
    anime_id: &str,
    ep_no: &str,
    mode: WatchMode,
    miruro_base: &str,
) -> Result<Vec<StreamCandidate>> {
    let show_id = extract_miruro_show_id(anime_id);
    let url = format!(
        "{}/watch/{show_id}/x?ep={ep_no}",
        miruro_base.trim_end_matches('/')
    );
    let page = http_get_text(&url, &[], 12)?;
    let targets = collect_hls_playlist_targets(&page, mode);
    let mut playlist_cache: HashMap<String, String> = HashMap::new();
    if !targets.is_empty() {
        let fetched = std::thread::scope(|s| {
            let handles: Vec<_> = targets
                .iter()
                .map(|(hls_url, origin, referer)| {
                    s.spawn(move || {
                        let mut hdrs = Vec::new();
                        if !origin.is_empty() {
                            hdrs.push(("Origin", origin.as_str()));
                        }
                        if !referer.is_empty() {
                            hdrs.push(("Referer", referer.as_str()));
                        }
                        (hls_url.clone(), http_get_text(hls_url, &hdrs, 8).ok())
                    })
                })
                .collect();
            handles
                .into_iter()
                .filter_map(|h| h.join().ok())
                .filter_map(|(u, body)| body.map(|b| (u, b)))
                .collect::<Vec<_>>()
        });
        for (u, body) in fetched {
            playlist_cache.insert(u, body);
        }
    }
    parse_miruro_media_page(&page, mode, |hls_url, _, _| {
        playlist_cache.get(hls_url).cloned()
    })
}

fn collect_hls_playlist_targets(page: &str, mode: WatchMode) -> Vec<(String, String, String)> {
    let re_refr = Regex::new(r#"Referer:"([^"]*)""#).unwrap();
    let re_origin = Regex::new(r#"Origin:"([^"]*)""#).unwrap();
    let re_origin_from_refr = Regex::new(r"^(https?://[^/]+)").unwrap();
    let re_streams = Regex::new(r"streams:\[([^\]]*)\]").unwrap();
    let re_url = Regex::new(r#"url:"([^"]+)""#).unwrap();
    let re_fmt = Regex::new(r#"format:"([^"]+)""#).unwrap();

    let mut track_chunks = Vec::new();
    for line in page.lines() {
        let Some((_, after_tracks)) = line.split_once("tracks:[") else {
            continue;
        };
        let tracks_body = after_tracks
            .split_once("],config:")
            .map(|(b, _)| b)
            .unwrap_or(after_tracks);
        for part in tracks_body.split("{track:\"") {
            if !part.is_empty() {
                track_chunks.push(format!("{{track:\"{part}"));
            }
        }
    }

    let wanted_kinds: &[&str] = match mode {
        WatchMode::Sub => &["ssub", "sub"],
        WatchMode::Dub => &["dub"],
    };

    let mut targets = Vec::new();
    let mut seen_urls = HashSet::new();
    for &kind in wanted_kinds {
        let needle = format!("{{track:\"{kind}\"");
        let Some(track_block) = track_chunks.iter().find(|c| c.starts_with(&needle)) else {
            continue;
        };
        for prov_part in track_block.split("{provider:\"").skip(1) {
            let prov_chunk = format!("{{provider:\"{prov_part}");
            for srv_part in prov_chunk.split("{server:\"").skip(1) {
                let srv_chunk = format!("{{server:\"{srv_part}");
                let referer = re_refr
                    .captures(&srv_chunk)
                    .and_then(|c| c.get(1))
                    .map(|m| m.as_str().to_string())
                    .unwrap_or_default();
                let mut origin = re_origin
                    .captures(&srv_chunk)
                    .and_then(|c| c.get(1))
                    .map(|m| m.as_str().to_string())
                    .unwrap_or_default();
                if origin.is_empty() && !referer.is_empty() {
                    origin = re_origin_from_refr
                        .captures(&referer)
                        .and_then(|c| c.get(1))
                        .map(|m| m.as_str().to_string())
                        .unwrap_or_default();
                }
                let Some(streams_inner) = re_streams
                    .captures(&srv_chunk)
                    .and_then(|c| c.get(1))
                    .map(|m| m.as_str())
                else {
                    continue;
                };
                for raw_stream in streams_inner.split("},{url:\"") {
                    let stream_obj = if raw_stream.starts_with("{url:\"") {
                        raw_stream.to_string()
                    } else if raw_stream.starts_with("url:\"") {
                        format!("{{{raw_stream}")
                    } else {
                        format!("{{url:\"{raw_stream}")
                    };
                    let is_hls_fmt = re_fmt
                        .captures(&stream_obj)
                        .and_then(|c| c.get(1))
                        .is_some_and(|m| m.as_str().contains("hls"));
                    if !is_hls_fmt {
                        continue;
                    }
                    if let Some(u) = re_url
                        .captures(&stream_obj)
                        .and_then(|c| c.get(1))
                        .map(|m| m.as_str().to_string())
                        .filter(|s| !s.is_empty())
                    {
                        if seen_urls.insert(u.clone()) {
                            targets.push((u, origin.clone(), referer.clone()));
                        }
                    }
                }
            }
        }
        if !targets.is_empty() {
            break;
        }
    }
    targets
}

pub fn parse_miruro_media_page<F>(
    page: &str,
    mode: WatchMode,
    mut fetch_playlist: F,
) -> Result<Vec<StreamCandidate>>
where
    F: FnMut(&str, &str, &str) -> Option<String>,
{
    static RE_REFR: OnceLock<Regex> = OnceLock::new();
    static RE_ORIGIN: OnceLock<Regex> = OnceLock::new();
    static RE_ORIGIN_FROM_REFR: OnceLock<Regex> = OnceLock::new();
    static RE_STREAMS: OnceLock<Regex> = OnceLock::new();
    static RE_URL: OnceLock<Regex> = OnceLock::new();
    static RE_FMT: OnceLock<Regex> = OnceLock::new();
    static RE_QUAL: OnceLock<Regex> = OnceLock::new();

    let re_refr = RE_REFR.get_or_init(|| Regex::new(r#"Referer:"([^"]*)""#).unwrap());
    let re_origin = RE_ORIGIN.get_or_init(|| Regex::new(r#"Origin:"([^"]*)""#).unwrap());
    let re_origin_from_refr =
        RE_ORIGIN_FROM_REFR.get_or_init(|| Regex::new(r"^(https?://[^/]+)").unwrap());
    let re_streams = RE_STREAMS.get_or_init(|| Regex::new(r"streams:\[([^\]]*)\]").unwrap());
    let re_url = RE_URL.get_or_init(|| Regex::new(r#"url:"([^"]+)""#).unwrap());
    let re_fmt = RE_FMT.get_or_init(|| Regex::new(r#"format:"([^"]+)""#).unwrap());
    let re_qual = RE_QUAL.get_or_init(|| Regex::new(r#"quality:"([^"]+)""#).unwrap());

    let hoisted = page
        .lines()
        .find_map(|l| l.split_once("tracks:[").map(|(before, _)| before))
        .unwrap_or("");
    let skip_times = parse_miruro_skip_times_html(page);

    let mut track_chunks = Vec::new();
    for line in page.lines() {
        let Some((_, after_tracks)) = line.split_once("tracks:[") else {
            continue;
        };
        let tracks_body = after_tracks
            .split_once("],config:")
            .map(|(b, _)| b)
            .unwrap_or(after_tracks);
        for part in tracks_body.split("{track:\"") {
            if !part.is_empty() {
                track_chunks.push(format!("{{track:\"{part}"));
            }
        }
    }

    let wanted_kinds: &[&str] = match mode {
        WatchMode::Sub => &["ssub", "sub"],
        WatchMode::Dub => &["dub"],
    };

    for &kind in wanted_kinds {
        let needle = format!("{{track:\"{kind}\"");
        let Some(track_block) = track_chunks.iter().find(|c| c.starts_with(&needle)) else {
            continue;
        };

        let mut candidates: Vec<(usize, StreamCandidate)> = Vec::new();
        for prov_part in track_block.split("{provider:\"").skip(1) {
            let prov_chunk = format!("{{provider:\"{prov_part}");
            let sub_ref = extract_provider_subtitle(&prov_chunk, hoisted);

            for srv_part in prov_chunk.split("{server:\"").skip(1) {
                let server_name = srv_part.split('"').next().unwrap_or("").trim();
                if server_name.is_empty() {
                    continue;
                }
                let srv_chunk = format!("{{server:\"{srv_part}");
                let referer = re_refr
                    .captures(&srv_chunk)
                    .and_then(|c| c.get(1))
                    .map(|m| m.as_str().to_string())
                    .unwrap_or_default();
                let mut origin = re_origin
                    .captures(&srv_chunk)
                    .and_then(|c| c.get(1))
                    .map(|m| m.as_str().to_string())
                    .unwrap_or_default();
                if origin.is_empty() && !referer.is_empty() {
                    origin = re_origin_from_refr
                        .captures(&referer)
                        .and_then(|c| c.get(1))
                        .map(|m| m.as_str().to_string())
                        .unwrap_or_default();
                }

                let Some(streams_inner) = re_streams
                    .captures(&srv_chunk)
                    .and_then(|c| c.get(1))
                    .map(|m| m.as_str())
                else {
                    continue;
                };

                for raw_stream in streams_inner.split("},{url:\"") {
                    let stream_obj = if raw_stream.starts_with("{url:\"") {
                        raw_stream.to_string()
                    } else if raw_stream.starts_with("url:\"") {
                        format!("{{{raw_stream}")
                    } else {
                        format!("{{url:\"{raw_stream}")
                    };

                    let Some(stream_url) = re_url
                        .captures(&stream_obj)
                        .and_then(|c| c.get(1))
                        .map(|m| m.as_str().to_string())
                        .filter(|s| !s.is_empty())
                    else {
                        continue;
                    };

                    let is_hls_fmt = re_fmt
                        .captures(&stream_obj)
                        .and_then(|c| c.get(1))
                        .is_some_and(|m| m.as_str().contains("hls"));

                    if is_hls_fmt {
                        let Some(playlist_text) = fetch_playlist(&stream_url, &origin, &referer)
                        else {
                            continue;
                        };
                        let Some((audio_url, variants)) =
                            parse_miruro_m3u8(&playlist_text, &stream_url)
                        else {
                            continue;
                        };
                        for (quality, v_url) in variants {
                            let ord = candidates.len();
                            candidates.push((
                                ord,
                                StreamCandidate {
                                    quality,
                                    server: server_name.to_string(),
                                    video_url: v_url,
                                    referer: referer.clone(),
                                    origin: origin.clone(),
                                    is_hls: true,
                                    audio_url: audio_url.clone(),
                                    subtitle: sub_ref.clone(),
                                    skip_times: skip_times.clone(),
                                    user_agent: String::new(),
                                },
                            ));
                        }
                    } else {
                        let quality = re_qual
                            .captures(&stream_obj)
                            .and_then(|c| c.get(1))
                            .map(|m| m.as_str().to_string())
                            .filter(|q| !q.is_empty())
                            .unwrap_or_else(|| "default".to_string());
                        let ord = candidates.len();
                        candidates.push((
                            ord,
                            StreamCandidate {
                                quality,
                                server: server_name.to_string(),
                                video_url: stream_url,
                                referer: referer.clone(),
                                origin: origin.clone(),
                                is_hls: false,
                                audio_url: String::new(),
                                subtitle: sub_ref.clone(),
                                skip_times: skip_times.clone(),
                                user_agent: String::new(),
                            },
                        ));
                    }
                }
            }
        }

        if !candidates.is_empty() {
            candidates.sort_by(|a, b| {
                b.1.quality_rank()
                    .cmp(&a.1.quality_rank())
                    .then_with(|| a.0.cmp(&b.0))
            });
            return Ok(candidates.into_iter().map(|(_, c)| c).collect());
        }
    }

    bail!("No sources found for {}!", mode.as_str())
}

/// Replicates `select_quality` from edited `ani-cli` (lines 319–338), including
/// automatic promotion to a candidate with Native Arabic subtitles when the primary
/// candidate only has `None` or `AutoTranslateEnglish`.
pub fn select_quality_index(candidates: &[StreamCandidate], quality_pref: &str) -> Option<usize> {
    if candidates.is_empty() {
        return None;
    }

    let pref = quality_pref.trim();
    let mut chosen_idx = match pref {
        "" | "best" => 0,
        "worst" => candidates
            .iter()
            .enumerate()
            .rev()
            .find(|(_, c)| c.quality_rank() >= 100)
            .map(|(i, _)| i)
            .unwrap_or(candidates.len() - 1),
        other => candidates
            .iter()
            .position(|c| {
                let label = format!("{} {}", c.quality, c.server);
                label.contains(other) || c.quality == other
            })
            .unwrap_or(0),
    };

    let target_q = candidates[chosen_idx].quality.clone();
    if !candidates[chosen_idx].subtitle.is_native_arabic() {
        // Prefer another server at the same quality with Native Arabic subtitles,
        // or else any server with Native Arabic subtitles (lines 329-335 of edited ani-cli).
        if let Some(native_same_q) = candidates
            .iter()
            .position(|c| c.quality == target_q && c.subtitle.is_native_arabic())
        {
            chosen_idx = native_same_q;
        } else if let Some(native_any_q) = candidates
            .iter()
            .position(|c| c.subtitle.is_native_arabic())
        {
            chosen_idx = native_any_q;
        } else if matches!(candidates[chosen_idx].subtitle, RawSubtitleRef::None) {
            if let Some(en_same_q) = candidates.iter().position(|c| {
                c.quality == target_q
                    && matches!(c.subtitle, RawSubtitleRef::AutoTranslateEnglish(_))
            }) {
                chosen_idx = en_same_q;
            } else if let Some(en_any_q) = candidates
                .iter()
                .position(|c| matches!(c.subtitle, RawSubtitleRef::AutoTranslateEnglish(_)))
            {
                chosen_idx = en_any_q;
            }
        }
    }

    Some(chosen_idx)
}

pub fn available_quality_labels(candidates: &[StreamCandidate]) -> Vec<String> {
    let mut labels: Vec<String> = Vec::new();
    for c in candidates {
        let q = c.quality.trim();
        if !q.is_empty() && !labels.iter().any(|existing| existing.eq_ignore_ascii_case(q)) {
            labels.push(q.to_string());
        }
    }
    labels
}

/// Selects the exact requested quality if present, otherwise falls back to the closest
/// numeric resolution available (promoting Native Arabic subtitles at the chosen resolution).
pub fn select_closest_quality_index(
    candidates: &[StreamCandidate],
    quality_pref: &str,
) -> Option<usize> {
    if candidates.is_empty() {
        return None;
    }
    let pref = quality_pref.trim();
    if pref.is_empty() || pref.eq_ignore_ascii_case("best") || pref.eq_ignore_ascii_case("worst") {
        return select_quality_index(candidates, pref);
    }

    let exact_pos = candidates.iter().position(|c| {
        let label = format!("{} {}", c.quality, c.server);
        c.quality.eq_ignore_ascii_case(pref) || label.contains(pref)
    });
    if let Some(pos) = exact_pos {
        return select_quality_index(candidates, &candidates[pos].quality);
    }

    let target_num = pref
        .trim_end_matches(|c: char| !c.is_ascii_digit())
        .parse::<u32>()
        .ok()
        .filter(|&n| n > 0);
    if let Some(target) = target_num {
        if let Some((_, best_cand)) = candidates
            .iter()
            .enumerate()
            .filter(|(_, c)| c.quality_rank() > 0)
            .min_by_key(|(idx, c)| {
                (
                    c.quality_rank().abs_diff(target),
                    std::cmp::Reverse(c.quality_rank()),
                    *idx,
                )
            })
        {
            return select_quality_index(candidates, &best_cand.quality);
        }
    }

    select_quality_index(candidates, "best")
}

/// Replicates `time_until_next_ep` against `https://animeschedule.net`.
pub fn fetch_next_episode_countdown(query: &str) -> Result<Vec<NextEpisodeCountdown>> {
    static RE_SUB_EP: OnceLock<Regex> = OnceLock::new();
    static RE_DUB_EP: OnceLock<Regex> = OnceLock::new();
    static RE_SUB_CD: OnceLock<Regex> = OnceLock::new();
    static RE_DUB_CD: OnceLock<Regex> = OnceLock::new();

    let re_sub_ep = RE_SUB_EP.get_or_init(|| {
        Regex::new(
            r#"release-time-type-subs"[^>]*><span class="release-time-episode-number">Episode ([0-9]+)</span>"#,
        )
        .unwrap()
    });
    let re_dub_ep = RE_DUB_EP.get_or_init(|| {
        Regex::new(
            r#"release-time-type-dub"[^>]*><span class="release-time-episode-number">Episode ([0-9]+)</span>"#,
        )
        .unwrap()
    });
    let re_sub_cd = RE_SUB_CD.get_or_init(|| {
        Regex::new(r#"class="countdown-time" datetime="([^"]*)""#).unwrap()
    });
    let re_dub_cd = RE_DUB_CD.get_or_init(|| {
        Regex::new(r#"class="countdown-time countdown-time-dub" datetime="([^"]*)""#).unwrap()
    });

    let base = "https://animeschedule.net";
    let api_url = format!("{base}/api/v3/anime?q={}", encode_query(query));
    let raw = http_get_text(&api_url, &[], 12)?;
    let json: serde_json::Value = serde_json::from_str(&raw)?;
    let anime_arr = json
        .get("anime")
        .and_then(|v| v.as_array())
        .or_else(|| json.as_array())
        .cloned()
        .unwrap_or_default();

    let mut out = Vec::new();
    for entry in anime_arr.iter().take(8) {
        let route = entry
            .get("route")
            .and_then(|v| v.as_str())
            .unwrap_or_default();
        let names = entry.get("names");
        let english_title = names
            .and_then(|n| n.get("english"))
            .and_then(|v| v.as_str())
            .filter(|s| !s.is_empty())
            .or_else(|| entry.get("title").and_then(|v| v.as_str()))
            .unwrap_or("N/A")
            .to_string();
        let romaji_title = names
            .and_then(|n| n.get("romaji"))
            .and_then(|v| v.as_str())
            .filter(|s| !s.is_empty())
            .unwrap_or("N/A")
            .to_string();
        let status = entry
            .get("status")
            .and_then(|v| v.as_str())
            .filter(|s| !s.is_empty())
            .unwrap_or("Unknown")
            .to_string();

        let mut next_sub_ep = None;
        let mut next_sub_countdown = None;
        let mut next_dub_ep = None;
        let mut next_dub_countdown = None;

        if status != "Finished" && !route.is_empty() {
            if let Ok(page) = http_get_text(&format!("{base}/anime/{route}"), &[], 10) {
                next_sub_ep = re_sub_ep
                    .captures(&page)
                    .and_then(|c| c.get(1))
                    .map(|m| m.as_str().to_string());
                next_dub_ep = re_dub_ep
                    .captures(&page)
                    .and_then(|c| c.get(1))
                    .map(|m| m.as_str().to_string());
                next_sub_countdown = re_sub_cd
                    .captures(&page)
                    .and_then(|c| c.get(1))
                    .map(|m| m.as_str().to_string());
                next_dub_countdown = re_dub_cd
                    .captures(&page)
                    .and_then(|c| c.get(1))
                    .map(|m| m.as_str().to_string());
            }
        }

        out.push(NextEpisodeCountdown {
            english_title,
            romaji_title,
            status,
            next_sub_ep,
            next_sub_countdown,
            next_dub_ep,
            next_dub_countdown,
        });
    }

    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_miruro_search_payload_and_exact_filter() {
        let sample = r#"const data = {items:[{id:"one-piece-100",external_ids:{mal:["21"],anilist:["21"]},title:{english:"One Piece",romaji:"One Piece"},format:"TV"},{id:"one-piece-film-red",external_ids:{mal:["50410"],anilist:["141902"]},title:{english:"One Piece Film: Red",romaji:"One Piece Film: Red"},format:"MOVIE"}],entityItems:[]};"#;
        let items = parse_miruro_search_html(sample);
        assert_eq!(items.len(), 2);
        assert_eq!(items[0].anime_id, "21:one-piece-100:21");
        assert_eq!(items[0].title, "One Piece");
        assert_eq!(items[1].anime_id, "141902:one-piece-film-red:50410");
        assert_eq!(extract_miruro_show_id(&items[0].anime_id), "one-piece-100");
        assert_eq!(extract_anilist_id(&items[0].anime_id), "21");
        assert_eq!(extract_mal_id(&items[0].anime_id), "21");

        let exact = filter_exact_matches(items, "  one   piece ");
        assert_eq!(exact.len(), 1);
        assert_eq!(exact[0].miruro_id, "one-piece-100");

        let with_unreleased = r#"const data = {items:[{id:"upcoming-anime",external_ids:{mal:["99"],anilist:["999001"]},title:{english:"Upcoming Anime",romaji:"Upcoming Anime"},format:"TV",status:"NOT_YET_RELEASED"},{id:"released-anime",external_ids:{mal:["100"],anilist:["999002"]},title:{english:"Released Anime",romaji:"Released Anime"},format:"TV",status:"RELEASING"}],entityItems:[]};"#;
        let filtered = parse_miruro_search_html(with_unreleased);
        assert_eq!(filtered.len(), 1);
        assert_eq!(filtered[0].anilist_id, "999002");
    }

    #[test]
    fn parses_episodes_sorted_numerically() {
        let html = r#"episodes:[{number:10},{number:2},{number:1},{number:2.5}];x.number=10"#;
        let eps = parse_miruro_episodes_html(html);
        assert_eq!(eps, vec!["1", "2", "2.5", "10"]);
    }

    #[test]
    fn parses_m3u8_master_and_audio_tracks() {
        let m3u8 = "#EXTM3U\n\
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"audio\",NAME=\"Japanese\",DEFAULT=YES,URI=\"audio/jp.m3u8\"\n\
#EXT-X-STREAM-INF:BANDWIDTH=1500000,RESOLUTION=1280x720\n\
720/index.m3u8\n\
#EXT-X-STREAM-INF:BANDWIDTH=3500000,RESOLUTION=1920x1080\n\
/hls/1080/index.m3u8\n";
        let (audio, variants) =
            parse_miruro_m3u8(m3u8, "https://cdn.example.com/streams/master.m3u8?token=abc")
                .unwrap();
        assert_eq!(audio, "https://cdn.example.com/streams/audio/jp.m3u8");
        assert_eq!(variants.len(), 2);
        assert_eq!(
            variants[0],
            (
                "1080p".to_string(),
                "https://cdn.example.com/hls/1080/index.m3u8".to_string()
            )
        );
        assert_eq!(
            variants[1],
            (
                "720p".to_string(),
                "https://cdn.example.com/streams/720/index.m3u8".to_string()
            )
        );
    }

    #[test]
    fn prefers_native_arabic_subtitles_in_quality_selection() {
        let page = r#"subA[0]={file:"https://subs.example.com/en.vtt",language:"en",default:true};subB[0]={file:"https://subs.example.com/ar.vtt",label:"Arabic - العربية",default:true};const x={skipTimes:[{kind:"intro",start:85,end:175},{kind:"outro",start:1320,end:1410}],tracks:[{track:"sub",providers:[{provider:"kiwi",subtitles:subA,servers:[{server:"hd-1",Referer:"https://megacloud.tv/e/1",streams:[{url:"https://cdn1.example.com/1080.mp4",format:"mp4",quality:"1080p"}]}]},{provider:"zoro",subtitles:subB,servers:[{server:"hd-2",Referer:"https://vidcloud.tv/e/2",streams:[{url:"https://cdn2.example.com/1080.mp4",format:"mp4",quality:"1080p"}]}]}]}],config:{}};"#;
        let cands = parse_miruro_media_page(page, WatchMode::Sub, |_, _, _| None).unwrap();
        assert_eq!(cands.len(), 2);
        assert_eq!(cands[0].skip_times, "intro:85-175,outro:1320-1410");
        assert!(matches!(
            cands[0].subtitle,
            RawSubtitleRef::AutoTranslateEnglish(_)
        ));
        assert!(matches!(cands[1].subtitle, RawSubtitleRef::NativeArabic(_)));

        // Even though hd-1 is index 0, select_quality_index promotes hd-2 because it has Native Arabic!
        let idx = select_quality_index(&cands, "best").unwrap();
        assert_eq!(idx, 1);
        assert_eq!(cands[idx].server, "hd-2");
    }

    #[test]
    fn skips_forced_and_signs_subtitles_and_supports_array_hoisted_vars() {
        let page = r#"sub$1=[{file:"https://subs.example.com/en-signs.vtt",label:"English (Signs)",language:"en",default:true},{file:"https://subs.example.com/en-full.vtt",label:"English",language:"en"}];const x={tracks:[{track:"sub",providers:[{provider:"kiwi",subtitles:sub$1,servers:[{server:"hd-1",Referer:"https://megacloud.tv/e/1",streams:[{url:"https://cdn1.example.com/1080.mp4",format:"mp4",quality:"1080p"}]}]},{provider:"zoro",subtitles:[{file:"https://subs.example.com/ar-forced.vtt",label:"Arabic Forced",language:"ar",default:true}],servers:[{server:"hd-2",Referer:"https://vidcloud.tv/e/2",streams:[{url:"https://cdn2.example.com/1080.mp4",format:"mp4",quality:"1080p"}]}]}]}],config:{}};"#;
        let cands = parse_miruro_media_page(page, WatchMode::Sub, |_, _, _| None).unwrap();
        assert_eq!(cands.len(), 2);
        assert_eq!(
            cands[0].subtitle,
            RawSubtitleRef::AutoTranslateEnglish("https://subs.example.com/en-full.vtt".to_string())
        );
        assert_eq!(cands[1].subtitle, RawSubtitleRef::None);
    }

    #[test]
    fn selects_closest_quality_when_exact_resolution_is_missing() {
        let mk = |q: &str, srv: &str, sub: RawSubtitleRef| StreamCandidate {
            quality: q.to_string(),
            server: srv.to_string(),
            video_url: format!("https://cdn.example.com/{q}_{srv}.mp4"),
            referer: String::new(),
            origin: String::new(),
            is_hls: false,
            audio_url: String::new(),
            subtitle: sub,
            skip_times: String::new(),
            user_agent: String::new(),
        };
        let cands = vec![
            mk("720p", "hd-1", RawSubtitleRef::None),
            mk("720p", "hd-2", RawSubtitleRef::NativeArabic("https://sub.ar/720.vtt".into())),
            mk("480p", "hd-1", RawSubtitleRef::None),
        ];
        // Requesting 1080p falls back to closest (720p) and promotes Native Arabic server hd-2
        let idx = select_closest_quality_index(&cands, "1080p").unwrap();
        assert_eq!(cands[idx].quality, "720p");
        assert_eq!(cands[idx].server, "hd-2");
        assert_eq!(available_quality_labels(&cands), vec!["720p", "480p"]);
    }
}
