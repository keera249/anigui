use crate::accounts::FriendHistoryItem;
use crate::cinema::parse_season_episode_token;
use crate::discovery::{find_genre_def, normalize_genre_key};
use crate::history::HiddenCwEntry;
use crate::library::LibraryState;
use crate::miruro::extract_anilist_id;
use crate::models::{AnimeSearchResult, HistoryEntry, MediaKind};
use std::collections::{BTreeMap, BTreeSet, HashMap, HashSet};

#[derive(Debug, Clone, PartialEq)]
pub struct GenreStat {
    pub key: String,
    pub label_ar: String,
    pub label_en: String,
    pub count: usize,
    pub percent: u32,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ViewerBadge {
    pub label_ar: &'static str,
    pub label_en: &'static str,
}

#[derive(Debug, Clone)]
pub struct WatchStats {
    pub total_hours: f64,
    pub total_episodes_watched: usize,
    pub anime_count: usize,
    pub series_count: usize,
    pub movies_count: usize,
    pub top_genres: Vec<GenreStat>,
    pub completion_rate_percent: u32,
    pub badge: ViewerBadge,
    pub currently_watching: Vec<AnimeSearchResult>,
}

impl WatchStats {
    pub fn is_empty(&self) -> bool {
        self.anime_count == 0
            && self.series_count == 0
            && self.movies_count == 0
            && self.total_episodes_watched == 0
            && self.total_hours < 0.05
            && self.currently_watching.is_empty()
    }
}

#[derive(Debug, Clone)]
pub struct TasteMatchResult {
    pub percent: u32,
    pub shared_titles: Vec<AnimeSearchResult>,
}

fn clean_id(raw: &str) -> String {
    extract_anilist_id(raw).trim().to_string()
}

fn infer_kind(id: &str, cat: Option<&AnimeSearchResult>) -> MediaKind {
    if id.starts_with("mv_") {
        MediaKind::Movie
    } else if id.starts_with("tv_") {
        MediaKind::Series
    } else {
        cat.map(|a| a.inferred_media_kind())
            .unwrap_or(MediaKind::Anime)
    }
}

fn parse_ep_ordinal(ep_no: &str) -> Option<usize> {
    let trimmed = ep_no.trim();
    if let Ok(n) = trimmed.parse::<usize>() {
        if n > 0 {
            return Some(n);
        }
    }
    if let Ok(f) = trimmed.parse::<f64>() {
        if f > 0.0 {
            return Some((f as usize).max(1));
        }
    }
    if let Some((s, e)) = parse_season_episode_token(trimmed) {
        return Some((s.saturating_sub(1) as usize) * 100 + e as usize);
    }
    None
}

pub fn compute_watch_stats_for_friend(
    library: &LibraryState,
    friend_history: &[FriendHistoryItem],
) -> WatchStats {
    let adapted: Vec<HistoryEntry> = friend_history
        .iter()
        .map(|h| HistoryEntry {
            ep_no: h.ep.clone(),
            anilist_id: clean_id(&h.id),
            title: h.title.clone(),
            timestamp: h.ts,
            resume: None,
        })
        .collect();
    let empty_hidden = HashMap::new();
    compute_watch_stats(library, &adapted, &empty_hidden)
}

fn is_plan_to_watch_list(list: &crate::library::StatusList) -> bool {
    LibraryState::is_plan_to_watch_status_list(list)
}

pub fn compute_watch_stats(
    library: &LibraryState,
    history: &[HistoryEntry],
    cw_hidden: &HashMap<String, HiddenCwEntry>,
) -> WatchStats {
    let mut catalog_map: HashMap<String, &AnimeSearchResult> = HashMap::new();
    for (k, v) in &library.catalog {
        catalog_map.insert(clean_id(k), v);
    }

    let mut plan_to_watch_ids: HashSet<String> = HashSet::new();
    let mut non_ptw_status_ids: BTreeSet<String> = BTreeSet::new();
    for sl in &library.status_lists {
        let is_ptw = is_plan_to_watch_list(sl);
        for raw in &sl.items {
            let cid = clean_id(raw);
            if !cid.is_empty() {
                if is_ptw {
                    plan_to_watch_ids.insert(cid);
                } else {
                    non_ptw_status_ids.insert(cid);
                }
            }
        }
    }
    non_ptw_status_ids.retain(|id| !plan_to_watch_ids.contains(id));

    let completed_ids: HashSet<String> = library
        .status_lists
        .iter()
        .find(|l| l.id.trim().eq_ignore_ascii_case("completed"))
        .map(|l| {
            l.items
                .iter()
                .map(|s| clean_id(s))
                .filter(|s| !s.is_empty() && !plan_to_watch_ids.contains(s))
                .collect()
        })
        .unwrap_or_default();

    let mut history_by_id: BTreeMap<String, Vec<&HistoryEntry>> = BTreeMap::new();
    for h in history {
        let cid = clean_id(&h.anilist_id);
        if !cid.is_empty() && !plan_to_watch_ids.contains(&cid) {
            history_by_id.entry(cid).or_default().push(h);
        }
    }

    let mut candidate_ids: BTreeSet<String> = BTreeSet::new();
    for id in &non_ptw_status_ids {
        if !plan_to_watch_ids.contains(id) {
            candidate_ids.insert(id.clone());
        }
    }
    for id in history_by_id.keys() {
        if !plan_to_watch_ids.contains(id) {
            candidate_ids.insert(id.clone());
        }
    }

    let mut anime_count = 0usize;
    let mut series_count = 0usize;
    let mut movies_count = 0usize;
    let mut total_minutes = 0.0f64;
    let mut total_episodes_watched = 0usize;
    let mut genre_counts: HashMap<String, usize> = HashMap::new();
    let mut total_genre_mentions = 0usize;

    for cid in &candidate_ids {
        let cat = catalog_map.get(cid).copied();
        let kind = infer_kind(cid, cat);
        let entries = history_by_id.get(cid).map(Vec::as_slice).unwrap_or(&[]);
        let is_completed = completed_ids.contains(cid);

        let mut item_minutes = 0.0f64;
        let mut item_watched_eps = 0usize;

        if kind == MediaKind::Movie {
            let active_resume = entries.iter().find_map(|e| e.resume.as_ref());
            let default_min = 110.0;
            if is_completed {
                let dur_min = active_resume
                    .and_then(|r| (r.duration_secs > 600.0).then_some(r.duration_secs / 60.0))
                    .unwrap_or(default_min);
                item_minutes = dur_min;
                item_watched_eps = 1;
            } else if !entries.is_empty() {
                if let Some(res) = active_resume {
                    if res.progress_fraction() >= 0.50 {
                        let dur_min = (res.duration_secs > 600.0)
                            .then_some(res.duration_secs / 60.0)
                            .unwrap_or(default_min);
                        item_minutes = dur_min;
                        item_watched_eps = 1;
                    } else if res.pos_secs > 0.0 {
                        item_minutes = (res.pos_secs / 60.0).max(0.0);
                    }
                } else {
                    item_minutes = default_min;
                    item_watched_eps = 1;
                }
            }
        } else {
            let default_ep_min = if kind == MediaKind::Series { 45.0 } else { 24.0 };
            let distinct_eps: HashSet<&str> = entries
                .iter()
                .map(|e| e.ep_no.trim())
                .filter(|s| !s.is_empty())
                .collect();
            let max_ord = if kind == MediaKind::Anime {
                entries
                    .iter()
                    .filter_map(|e| parse_ep_ordinal(&e.ep_no))
                    .max()
                    .unwrap_or(0)
            } else {
                0
            };
            let hist_eps = distinct_eps.len().max(max_ord);
            let cat_total = cat
                .and_then(|a| a.total_episodes)
                .map(|n| n as usize)
                .unwrap_or(0);
            let watched_eps = if is_completed {
                cat_total.max(hist_eps).max(1)
            } else {
                hist_eps
            };

            if watched_eps > 0 {
                let latest_resume = entries.iter().find_map(|e| e.resume.as_ref());
                if !is_completed {
                    if let Some(res) = latest_resume.filter(|r| r.pos_secs >= 0.0) {
                        let ep_min = (res.duration_secs > 300.0)
                            .then_some(res.duration_secs / 60.0)
                            .unwrap_or(default_ep_min);
                        let full_eps = watched_eps.saturating_sub(1);
                        item_minutes = full_eps as f64 * ep_min + (res.pos_secs / 60.0);
                        item_watched_eps = if res.progress_fraction() >= 0.85 {
                            watched_eps
                        } else {
                            full_eps
                        };
                    } else {
                        item_minutes = watched_eps as f64 * default_ep_min;
                        item_watched_eps = watched_eps;
                    }
                } else {
                    item_minutes = watched_eps as f64 * default_ep_min;
                    item_watched_eps = watched_eps;
                }
            }
        }

        if !is_completed && item_watched_eps == 0 && item_minutes <= 0.0 {
            continue;
        }

        total_minutes += item_minutes;
        total_episodes_watched += item_watched_eps;

        match kind {
            MediaKind::Anime => anime_count += 1,
            MediaKind::Series => series_count += 1,
            MediaKind::Movie => movies_count += 1,
        }

        if let Some(a) = cat {
            let mut seen_for_title = HashSet::new();
            for g in &a.genres {
                let key = normalize_genre_key(g);
                if !key.is_empty() && seen_for_title.insert(key.clone()) {
                    *genre_counts.entry(key).or_insert(0) += 1;
                    total_genre_mentions += 1;
                }
            }
        }
    }

    let mut sorted_genres: Vec<(String, usize)> = genre_counts.into_iter().collect();
    sorted_genres.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
    let top_genres: Vec<GenreStat> = sorted_genres
        .into_iter()
        .take(3)
        .map(|(key, count)| {
            let def = find_genre_def(&key);
            let percent = if total_genre_mentions > 0 {
                ((count as f64 * 100.0) / total_genre_mentions as f64)
                    .round()
                    .clamp(1.0, 100.0) as u32
            } else {
                0
            };
            GenreStat {
                label_ar: def.map(|d| d.label_ar).unwrap_or(&key).to_string(),
                label_en: def.map(|d| d.label_en).unwrap_or(&key).to_string(),
                key,
                count,
                percent,
            }
        })
        .collect();

    let completion_rate_percent = if !non_ptw_status_ids.is_empty() {
        let completed_in_lists = non_ptw_status_ids
            .iter()
            .filter(|id| completed_ids.contains(*id))
            .count();
        ((completed_in_lists as f64 * 100.0) / non_ptw_status_ids.len() as f64)
            .round()
            .clamp(0.0, 100.0) as u32
    } else {
        0
    };

    let badge = derive_viewer_badge(
        anime_count,
        series_count,
        movies_count,
        top_genres.first().map(|g| g.key.as_str()),
    );

    let mut preview_ids: Vec<String> = Vec::new();
    let mut preview_seen: HashSet<String> = HashSet::new();
    if let Some(watching_list) = library.status_lists.iter().find(|l| l.id == "watching") {
        for raw in &watching_list.items {
            if preview_ids.len() >= 3 {
                break;
            }
            let cid = clean_id(raw);
            if !cid.is_empty()
                && !plan_to_watch_ids.contains(&cid)
                && preview_seen.insert(cid.clone())
            {
                preview_ids.push(cid);
            }
        }
    }
    if preview_ids.len() < 3 {
        for h in history {
            if preview_ids.len() >= 3 {
                break;
            }
            let cid = clean_id(&h.anilist_id);
            if cid.is_empty() || completed_ids.contains(&cid) || plan_to_watch_ids.contains(&cid) {
                continue;
            }
            if let Some(hidden) = cw_hidden.get(&cid) {
                let cut = hidden.effective_hidden_at();
                let ts = h.resume.as_ref().map(|r| r.saved_at).unwrap_or(h.timestamp);
                if ts <= cut {
                    continue;
                }
            }
            if preview_seen.insert(cid.clone()) {
                preview_ids.push(cid);
            }
        }
    }

    let currently_watching: Vec<AnimeSearchResult> = preview_ids
        .into_iter()
        .map(|cid| {
            if let Some(a) = catalog_map.get(&cid) {
                (*a).clone()
            } else {
                let title = history_by_id
                    .get(&cid)
                    .and_then(|list| list.first())
                    .map(|h| h.title.trim())
                    .filter(|t| !t.is_empty())
                    .unwrap_or(&cid)
                    .to_string();
                let kind = infer_kind(&cid, None);
                let imdb = cid
                    .strip_prefix("mv_")
                    .or_else(|| cid.strip_prefix("tv_"))
                    .filter(|s| s.starts_with("tt"))
                    .map(str::to_string);
                AnimeSearchResult {
                    anime_id: if kind.is_cinema() {
                        cid.clone()
                    } else {
                        format!("{cid}::")
                    },
                    anilist_id: cid,
                    miruro_id: String::new(),
                    mal_id: String::new(),
                    title,
                    english_title: None,
                    romaji_title: None,
                    format: match kind {
                        MediaKind::Movie => Some("MOVIE".into()),
                        MediaKind::Series => Some("SERIES".into()),
                        MediaKind::Anime => None,
                    },
                    cover_url: None,
                    banner_url: None,
                    score: None,
                    total_episodes: None,
                    season_year: None,
                    genres: Vec::new(),
                    description: None,
                    media_kind: kind,
                    imdb_id: imdb,
                    tmdb_id: None,
                }
            }
        })
        .collect();

    WatchStats {
        total_hours: total_minutes / 60.0,
        total_episodes_watched,
        anime_count,
        series_count,
        movies_count,
        top_genres,
        completion_rate_percent,
        badge,
        currently_watching,
    }
}

fn derive_viewer_badge(
    anime_count: usize,
    series_count: usize,
    movies_count: usize,
    top_genre_key: Option<&str>,
) -> ViewerBadge {
    if movies_count > anime_count && movies_count > series_count && movies_count >= 2 {
        return ViewerBadge {
            label_ar: "عاشق السينما",
            label_en: "Cinema Buff",
        };
    }
    if series_count > anime_count && series_count > movies_count && series_count >= 2 {
        return ViewerBadge {
            label_ar: "مدمن مسلسلات",
            label_en: "Series Binger",
        };
    }
    match top_genre_key {
        Some("mystery" | "psychological") => ViewerBadge {
            label_ar: "عاشق الغموض",
            label_en: "Mystery Sleuth",
        },
        Some("action") => ViewerBadge {
            label_ar: "بطل الأكشن",
            label_en: "Action Seeker",
        },
        Some("fantasy" | "supernatural") => ViewerBadge {
            label_ar: "رحالة الخيال",
            label_en: "Fantasy Explorer",
        },
        Some("romance") => ViewerBadge {
            label_ar: "قلب رومانسي",
            label_en: "Romance Fan",
        },
        Some("comedy" | "slice_of_life") => ViewerBadge {
            label_ar: "روح مرحة",
            label_en: "Comedy Lover",
        },
        Some("scifi" | "mecha") => ViewerBadge {
            label_ar: "مستكشف الخيال العلمي",
            label_en: "Sci-Fi Voyager",
        },
        Some("thriller" | "horror") => ViewerBadge {
            label_ar: "عاشق التشويق",
            label_en: "Thrill Chaser",
        },
        Some("drama") => ViewerBadge {
            label_ar: "متذوق الدراما",
            label_en: "Drama Connoisseur",
        },
        _ if anime_count >= series_count && anime_count >= movies_count && anime_count > 0 => {
            ViewerBadge {
                label_ar: "خبير الأنمي",
                label_en: "Anime Connoisseur",
            }
        }
        _ => ViewerBadge {
            label_ar: "مشاهد شغوف",
            label_en: "Avid Viewer",
        },
    }
}

pub fn compute_taste_match(
    my_library: &LibraryState,
    my_history: &[HistoryEntry],
    friend_library: &LibraryState,
    friend_history: &[FriendHistoryItem],
) -> TasteMatchResult {
    let my_catalog: HashMap<String, &AnimeSearchResult> = my_library
        .catalog
        .iter()
        .map(|(k, v)| (clean_id(k), v))
        .collect();
    let friend_catalog: HashMap<String, &AnimeSearchResult> = friend_library
        .catalog
        .iter()
        .map(|(k, v)| (clean_id(k), v))
        .collect();

    let mut my_ids: BTreeSet<String> = BTreeSet::new();
    for l in &my_library.status_lists {
        for raw in &l.items {
            let cid = clean_id(raw);
            if !cid.is_empty() {
                my_ids.insert(cid);
            }
        }
    }
    for c in &my_library.collections {
        for raw in &c.items {
            let cid = clean_id(raw);
            if !cid.is_empty() {
                my_ids.insert(cid);
            }
        }
    }
    for h in my_history {
        let cid = clean_id(&h.anilist_id);
        if !cid.is_empty() {
            my_ids.insert(cid);
        }
    }

    let mut friend_ids: BTreeSet<String> = BTreeSet::new();
    for l in &friend_library.status_lists {
        for raw in &l.items {
            let cid = clean_id(raw);
            if !cid.is_empty() {
                friend_ids.insert(cid);
            }
        }
    }
    for c in &friend_library.collections {
        for raw in &c.items {
            let cid = clean_id(raw);
            if !cid.is_empty() {
                friend_ids.insert(cid);
            }
        }
    }
    for h in friend_history {
        let cid = clean_id(&h.id);
        if !cid.is_empty() {
            friend_ids.insert(cid);
        }
    }

    if my_ids.is_empty() || friend_ids.is_empty() {
        return TasteMatchResult {
            percent: 0,
            shared_titles: Vec::new(),
        };
    }

    let shared_ids: Vec<String> = my_ids.intersection(&friend_ids).cloned().collect();
    let union_size = my_ids.union(&friend_ids).count();
    let title_jaccard = if union_size > 0 {
        shared_ids.len() as f64 / union_size as f64
    } else {
        0.0
    };
    let min_size = my_ids.len().min(friend_ids.len());
    let title_overlap = if min_size > 0 {
        shared_ids.len() as f64 / min_size as f64
    } else {
        0.0
    };
    let title_score = 0.65 * title_overlap + 0.35 * title_jaccard;

    let my_genres = genre_vector(&my_ids, &my_catalog);
    let friend_genres = genre_vector(&friend_ids, &friend_catalog);
    let genre_cos = cosine_similarity(&my_genres, &friend_genres);

    let blended = if !my_genres.is_empty() && !friend_genres.is_empty() {
        0.55 * title_score + 0.45 * genre_cos
    } else {
        title_score
    };
    let percent = (blended * 100.0).round().clamp(0.0, 100.0) as u32;

    let shared_titles = shared_ids
        .into_iter()
        .filter_map(|cid| {
            friend_catalog
                .get(&cid)
                .or_else(|| my_catalog.get(&cid))
                .map(|a| (*a).clone())
                .or_else(|| {
                    let title = friend_history
                        .iter()
                        .find(|h| clean_id(&h.id) == cid)
                        .map(|h| h.title.as_str())
                        .or_else(|| {
                            my_history
                                .iter()
                                .find(|h| clean_id(&h.anilist_id) == cid)
                                .map(|h| h.title.as_str())
                        })?
                        .to_string();
                    let kind = infer_kind(&cid, None);
                    Some(AnimeSearchResult {
                        anime_id: if kind.is_cinema() {
                            cid.clone()
                        } else {
                            format!("{cid}::")
                        },
                        anilist_id: cid,
                        miruro_id: String::new(),
                        mal_id: String::new(),
                        title,
                        english_title: None,
                        romaji_title: None,
                        format: None,
                        cover_url: None,
                        banner_url: None,
                        score: None,
                        total_episodes: None,
                        season_year: None,
                        genres: Vec::new(),
                        description: None,
                        media_kind: kind,
                        imdb_id: None,
                        tmdb_id: None,
                    })
                })
        })
        .collect();

    TasteMatchResult {
        percent,
        shared_titles,
    }
}

fn genre_vector(
    ids: &BTreeSet<String>,
    catalog: &HashMap<String, &AnimeSearchResult>,
) -> HashMap<String, f64> {
    let mut counts: HashMap<String, f64> = HashMap::new();
    for id in ids {
        let Some(cat) = catalog.get(id) else {
            continue;
        };
        let mut seen = HashSet::new();
        for g in &cat.genres {
            let key = normalize_genre_key(g);
            if !key.is_empty() && seen.insert(key.clone()) {
                *counts.entry(key).or_insert(0.0) += 1.0;
            }
        }
    }
    counts
}

fn cosine_similarity(a: &HashMap<String, f64>, b: &HashMap<String, f64>) -> f64 {
    if a.is_empty() || b.is_empty() {
        return 0.0;
    }
    let mut dot = 0.0;
    let mut norm_a = 0.0;
    let mut norm_b = 0.0;
    for (k, &va) in a {
        norm_a += va * va;
        if let Some(&vb) = b.get(k) {
            dot += va * vb;
        }
    }
    for &vb in b.values() {
        norm_b += vb * vb;
    }
    let denom = norm_a.sqrt() * norm_b.sqrt();
    if denom > 0.0 {
        (dot / denom).clamp(0.0, 1.0)
    } else {
        0.0
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub struct RecapMonthKey {
    pub year: i32,
    pub month: u32,
}

impl Ord for RecapMonthKey {
    fn cmp(&self, other: &Self) -> std::cmp::Ordering {
        // Descending (newest month first)
        other
            .year
            .cmp(&self.year)
            .then_with(|| other.month.cmp(&self.month))
    }
}

impl PartialOrd for RecapMonthKey {
    fn partial_cmp(&self, other: &Self) -> Option<std::cmp::Ordering> {
        Some(self.cmp(other))
    }
}

impl RecapMonthKey {
    pub fn format_label(&self, is_arabic: bool) -> String {
        const AR_MONTHS: [&str; 12] = [
            "يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو",
            "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر",
        ];
        const EN_MONTHS: [&str; 12] = [
            "January", "February", "March", "April", "May", "June",
            "July", "August", "September", "October", "November", "December",
        ];
        let idx = self.month.saturating_sub(1).min(11) as usize;
        let name = if is_arabic { AR_MONTHS[idx] } else { EN_MONTHS[idx] };
        format!("{name} {}", self.year)
    }
}

#[derive(Debug, Clone)]
pub struct RecapTopTitle {
    pub anilist_id: String,
    pub title: String,
    pub cover_url: Option<String>,
    pub media_kind: MediaKind,
    pub episodes_count: usize,
    pub minutes_watched: u32,
}

#[derive(Debug, Clone)]
pub struct MonthlyRecapStats {
    pub month_key: RecapMonthKey,
    pub total_minutes: u32,
    pub completed_episodes: usize,
    pub completed_movies: usize,
    pub top_titles: Vec<RecapTopTitle>,
    pub top_genre: Option<GenreStat>,
    pub longest_streak_days: usize,
    pub active_days: usize,
}

impl MonthlyRecapStats {
    pub fn total_hours_part(&self) -> u32 {
        self.total_minutes / 60
    }
    pub fn remaining_minutes_part(&self) -> u32 {
        self.total_minutes % 60
    }
    pub fn is_empty(&self) -> bool {
        self.total_minutes == 0
            && self.completed_episodes == 0
            && self.completed_movies == 0
            && self.top_titles.is_empty()
    }
}

/// Howard Hinnant's civil-from-days conversion (epoch seconds -> (year, month 1..12, day 1..31, day_index)).
fn epoch_sec_to_ymd(epoch_sec: u64) -> (i32, u32, u32, i64) {
    let days = (epoch_sec / 86_400) as i64;
    let z = days + 719_468;
    let era = if z >= 0 { z } else { z - 146_096 } / 146_097;
    let doe = (z - era * 146_097) as u64;
    let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146_096) / 365;
    let y = yoe as i64 + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    let year = (y + if m <= 2 { 1 } else { 0 }) as i32;
    (year, m as u32, d as u32, days)
}

fn entry_effective_epoch(entry: &HistoryEntry) -> u64 {
    if let Some(ref res) = entry.resume {
        if res.saved_at > 0 {
            return res.saved_at;
        }
    }
    entry.timestamp
}

pub fn available_recap_months(history: &[HistoryEntry], now_epoch_sec: u64) -> Vec<RecapMonthKey> {
    let mut set: BTreeSet<RecapMonthKey> = BTreeSet::new();
    let (ny, nm, _, _) = epoch_sec_to_ymd(now_epoch_sec);
    set.insert(RecapMonthKey { year: ny, month: nm });
    for entry in history {
        let ts = entry_effective_epoch(entry);
        if ts == 0 {
            continue;
        }
        let (y, m, _, _) = epoch_sec_to_ymd(ts);
        set.insert(RecapMonthKey { year: y, month: m });
    }
    set.into_iter().collect()
}

pub fn compute_monthly_recap(
    library: &LibraryState,
    history: &[HistoryEntry],
    target: RecapMonthKey,
) -> MonthlyRecapStats {
    let catalog_map: HashMap<String, &AnimeSearchResult> = library
        .catalog
        .iter()
        .map(|(k, v)| (clean_id(k), v))
        .collect();

    struct EpAccum {
        cid: String,
        title: String,
        kind: MediaKind,
        minutes: f64,
        completed: bool,
    }

    let mut dedup: BTreeMap<(String, String), EpAccum> = BTreeMap::new();
    let mut active_day_indices: BTreeSet<i64> = BTreeSet::new();

    for entry in history {
        let ts = entry_effective_epoch(entry);
        if ts == 0 {
            continue;
        }
        let (y, m, _, day_idx) = epoch_sec_to_ymd(ts);
        if y != target.year || m != target.month {
            continue;
        }
        let cid = clean_id(&entry.anilist_id);
        if cid.is_empty() {
            continue;
        }
        active_day_indices.insert(day_idx);
        let ep_key = {
            let trimmed = entry.ep_no.trim();
            if trimmed.is_empty() {
                "1".to_string()
            } else {
                trimmed.to_string()
            }
        };
        let cat = catalog_map.get(&cid).copied();
        let kind = infer_kind(&cid, cat);
        let default_min = match kind {
            MediaKind::Movie => 110.0,
            MediaKind::Series => 45.0,
            MediaKind::Anime => 24.0,
        };
        let (mins, completed) = if let Some(ref res) = entry.resume {
            if res.pos_secs > 0.0 || res.duration_secs > 0.0 {
                let frac = res.progress_fraction();
                let dur_min = if res.duration_secs > 180.0 {
                    res.duration_secs / 60.0
                } else {
                    default_min
                };
                let is_done = frac >= 0.85;
                let w_min = if is_done {
                    dur_min
                } else {
                    (res.pos_secs / 60.0).max(1.0)
                };
                (w_min, is_done)
            } else {
                (default_min, true)
            }
        } else {
            (default_min, true)
        };
        let title = cat
            .map(|a| a.title.clone())
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| {
                if entry.title.is_empty() {
                    cid.clone()
                } else {
                    entry.title.clone()
                }
            });
        let k = (cid.clone(), ep_key);
        match dedup.get_mut(&k) {
            Some(prev) => {
                if mins > prev.minutes {
                    prev.minutes = mins;
                }
                if completed {
                    prev.completed = true;
                }
            }
            None => {
                dedup.insert(
                    k,
                    EpAccum {
                        cid,
                        title,
                        kind,
                        minutes: mins,
                        completed,
                    },
                );
            }
        }
    }

    let mut total_minutes = 0.0f64;
    let mut completed_episodes = 0usize;
    let mut completed_movies = 0usize;
    struct TitleAgg {
        title: String,
        cover_url: Option<String>,
        kind: MediaKind,
        eps: usize,
        mins: f64,
    }
    let mut by_title: HashMap<String, TitleAgg> = HashMap::new();
    let mut genre_weights: HashMap<String, f64> = HashMap::new();
    let mut total_genre_weight = 0.0f64;

    for acc in dedup.values() {
        total_minutes += acc.minutes;
        if acc.completed {
            if acc.kind == MediaKind::Movie {
                completed_movies += 1;
            } else {
                completed_episodes += 1;
            }
        }
        let cat = catalog_map.get(&acc.cid).copied();
        let entry = by_title.entry(acc.cid.clone()).or_insert_with(|| TitleAgg {
            title: acc.title.clone(),
            cover_url: cat.and_then(|c| c.cover_url.clone()),
            kind: acc.kind,
            eps: 0,
            mins: 0.0,
        });
        entry.eps += 1;
        entry.mins += acc.minutes;

        if let Some(c) = cat {
            let mut seen = HashSet::new();
            for g in &c.genres {
                let gk = normalize_genre_key(g);
                if !gk.is_empty() && seen.insert(gk.clone()) {
                    *genre_weights.entry(gk).or_insert(0.0) += acc.minutes;
                    total_genre_weight += acc.minutes;
                }
            }
        }
    }

    let mut titles_vec: Vec<(String, TitleAgg)> = by_title.into_iter().collect();
    titles_vec.sort_by(|a, b| {
        b.1.mins
            .partial_cmp(&a.1.mins)
            .unwrap_or(std::cmp::Ordering::Equal)
            .then_with(|| b.1.eps.cmp(&a.1.eps))
            .then_with(|| a.1.title.to_lowercase().cmp(&b.1.title.to_lowercase()))
    });
    let top_titles: Vec<RecapTopTitle> = titles_vec
        .into_iter()
        .take(3)
        .map(|(cid, agg)| RecapTopTitle {
            anilist_id: cid,
            title: agg.title,
            cover_url: agg.cover_url,
            media_kind: agg.kind,
            episodes_count: agg.eps,
            minutes_watched: agg.mins.round().max(1.0) as u32,
        })
        .collect();

    let mut genres_vec: Vec<(String, f64)> = genre_weights.into_iter().collect();
    genres_vec.sort_by(|a, b| {
        b.1.partial_cmp(&a.1)
            .unwrap_or(std::cmp::Ordering::Equal)
            .then_with(|| a.0.cmp(&b.0))
    });
    let top_genre = genres_vec.into_iter().next().map(|(gk, w)| {
        let def = find_genre_def(&gk);
        let percent = if total_genre_weight > 0.0 {
            ((w * 100.0) / total_genre_weight).round().clamp(1.0, 100.0) as u32
        } else {
            0
        };
        GenreStat {
            label_ar: def.map(|d| d.label_ar).unwrap_or(&gk).to_string(),
            label_en: def.map(|d| d.label_en).unwrap_or(&gk).to_string(),
            key: gk,
            count: w.round().max(1.0) as usize,
            percent,
        }
    });

    let mut longest_streak = 0usize;
    let mut cur_streak = 0usize;
    let mut prev_day: Option<i64> = None;
    for d in &active_day_indices {
        cur_streak = if prev_day == Some(d - 1) {
            cur_streak + 1
        } else {
            1
        };
        if cur_streak > longest_streak {
            longest_streak = cur_streak;
        }
        prev_day = Some(*d);
    }

    MonthlyRecapStats {
        month_key: target,
        total_minutes: total_minutes.round().max(0.0) as u32,
        completed_episodes,
        completed_movies,
        top_titles,
        top_genre,
        longest_streak_days: longest_streak,
        active_days: active_day_indices.len(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::models::ResumeInfo;

    fn sample_anime(id: &str, title: &str, kind: MediaKind, eps: Option<u32>, genres: &[&str]) -> AnimeSearchResult {
        AnimeSearchResult {
            anime_id: if kind.is_cinema() { id.into() } else { format!("{id}::") },
            anilist_id: id.into(),
            miruro_id: String::new(),
            mal_id: String::new(),
            title: title.into(),
            english_title: None,
            romaji_title: None,
            format: None,
            cover_url: None,
            banner_url: None,
            score: None,
            total_episodes: eps,
            season_year: None,
            genres: genres.iter().map(|s| s.to_string()).collect(),
            description: None,
            media_kind: kind,
            imdb_id: None,
            tmdb_id: None,
        }
    }

    #[test]
    fn computes_stats_and_taste_match() {
        let mut lib = LibraryState::default();
        lib.catalog.insert("1".into(), sample_anime("1", "Action A", MediaKind::Anime, Some(24), &["Action", "Mystery"]));
        lib.catalog.insert("2".into(), sample_anime("2", "Mystery B", MediaKind::Anime, Some(12), &["Mystery", "Drama"]));
        lib.catalog.insert("mv_tt1".into(), sample_anime("mv_tt1", "Movie C", MediaKind::Movie, Some(1), &["Mystery"]));
        lib.set_status_list("1", "watching").unwrap();
        lib.set_status_list("2", "completed").unwrap();
        lib.set_status_list("mv_tt1", "completed").unwrap();

        let history = vec![HistoryEntry {
            ep_no: "5".into(),
            anilist_id: "1".into(),
            title: "Action A".into(),
            timestamp: 2000,
            resume: Some(ResumeInfo {
                pos_secs: 720.0,
                duration_secs: 1440.0,
                saved_at: 2000,
                pos_str: "12:00".into(),
            }),
        }];

        let stats = compute_watch_stats(&lib, &history, &HashMap::new());
        assert_eq!(stats.anime_count, 2);
        assert_eq!(stats.movies_count, 1);
        assert_eq!(stats.total_episodes_watched, 17);
        assert_eq!(stats.completion_rate_percent, 67);
        assert_eq!(stats.top_genres[0].key, "mystery");
        assert_eq!(stats.badge.label_ar, "عاشق الغموض");
        assert_eq!(stats.currently_watching.len(), 1);

        let friend_hist = vec![FriendHistoryItem {
            id: "2".into(),
            ep: "12".into(),
            title: "Mystery B".into(),
            ts: 1000,
        }];
        let tm = compute_taste_match(&lib, &history, &lib, &friend_hist);
        assert_eq!(tm.percent, 100);
        assert_eq!(tm.shared_titles.len(), 3);
    }

    #[test]
    fn excludes_plan_to_watch_from_own_and_friend_stats() {
        let mut lib = LibraryState::default();
        lib.catalog.insert(
            "10".into(),
            sample_anime("10", "PTW Anime", MediaKind::Anime, Some(24), &["Action"]),
        );
        lib.catalog.insert(
            "mv_tt99".into(),
            sample_anime("mv_tt99", "PTW Movie", MediaKind::Movie, Some(1), &["Drama"]),
        );
        lib.catalog.insert(
            "tv_tt88".into(),
            sample_anime("tv_tt88", "PTW Series", MediaKind::Series, Some(10), &["Drama"]),
        );
        lib.set_status_list("10", "plan_to_watch").unwrap();
        lib.status_lists.push(crate::library::StatusList {
            id: "PLANNING".into(),
            name: "أنوي مشاهدته".into(),
            is_default: false,
            items: vec!["mv_tt99".into()],
            updated_at: 0,
            item_updated_at: BTreeMap::new(),
            visible_to_friends: true,
            privacy_updated_at: 0,
        });
        lib.status_lists.push(crate::library::StatusList {
            id: "PTW".into(),
            name: "PTW".into(),
            is_default: false,
            items: vec!["tv_tt88".into()],
            updated_at: 0,
            item_updated_at: BTreeMap::new(),
            visible_to_friends: true,
            privacy_updated_at: 0,
        });

        let own = compute_watch_stats(&lib, &[], &HashMap::new());
        assert!(own.is_empty());
        assert_eq!(own.total_hours, 0.0);
        assert_eq!(own.anime_count, 0);
        assert_eq!(own.series_count, 0);
        assert_eq!(own.movies_count, 0);
        assert_eq!(own.total_episodes_watched, 0);
        assert_eq!(own.completion_rate_percent, 0);

        let friend = compute_watch_stats_for_friend(&lib, &[]);
        assert!(friend.is_empty());
        assert_eq!(friend.total_hours, 0.0);
        assert_eq!(friend.anime_count, 0);
        assert_eq!(friend.total_episodes_watched, 0);
        assert_eq!(friend.completion_rate_percent, 0);
    }

    #[test]
    fn adding_500_ep_anime_and_movie_to_ptw_adds_zero_hours_even_with_stray_history() {
        let mut base = LibraryState::default();
        base.catalog.insert(
            "1".into(),
            sample_anime("1", "Completed 12", MediaKind::Anime, Some(12), &["Action"]),
        );
        base.set_status_list("1", "completed").unwrap();
        let base_own = compute_watch_stats(&base, &[], &HashMap::new());
        let base_friend = compute_watch_stats_for_friend(&base, &[]);

        let mut with_ptw = base.clone();
        with_ptw.catalog.insert(
            "500".into(),
            sample_anime("500", "500 Ep Show", MediaKind::Anime, Some(500), &["Action"]),
        );
        with_ptw.catalog.insert(
            "mv_tt999".into(),
            sample_anime("mv_tt999", "PTW Movie", MediaKind::Movie, Some(1), &["Drama"]),
        );
        with_ptw.set_status_list("500", "plan_to_watch").unwrap();
        with_ptw.status_lists.push(crate::library::StatusList {
            id: "planned".into(),
            name: "أنوي مشاهدته".into(),
            is_default: false,
            items: vec!["mv_tt999".into()],
            updated_at: 0,
            item_updated_at: BTreeMap::new(),
            visible_to_friends: true,
            privacy_updated_at: 0,
        });
        let stray_hist = vec![
            HistoryEntry {
                ep_no: "10".into(),
                anilist_id: "500".into(),
                title: "500 Ep Show".into(),
                timestamp: 5000,
                resume: Some(ResumeInfo {
                    pos_secs: 600.0,
                    duration_secs: 1440.0,
                    saved_at: 5000,
                    pos_str: "10:00".into(),
                }),
            },
            HistoryEntry {
                ep_no: "1".into(),
                anilist_id: "mv_tt999".into(),
                title: "PTW Movie".into(),
                timestamp: 5001,
                resume: None,
            },
        ];
        let own_after = compute_watch_stats(&with_ptw, &stray_hist, &HashMap::new());
        assert!((own_after.total_hours - base_own.total_hours).abs() < 1e-6);
        assert_eq!(own_after.total_episodes_watched, base_own.total_episodes_watched);
        assert_eq!(own_after.anime_count, base_own.anime_count);
        assert_eq!(own_after.movies_count, base_own.movies_count);

        let friend_hist = vec![
            FriendHistoryItem {
                id: "500::slug".into(),
                ep: "10".into(),
                title: "500 Ep Show".into(),
                ts: 5000,
            },
            FriendHistoryItem {
                id: "mv_tt999".into(),
                ep: "1".into(),
                title: "PTW Movie".into(),
                ts: 5001,
            },
        ];
        let friend_after = compute_watch_stats_for_friend(&with_ptw, &friend_hist);
        assert!((friend_after.total_hours - base_friend.total_hours).abs() < 1e-6);
        assert_eq!(friend_after.total_episodes_watched, base_friend.total_episodes_watched);
        assert_eq!(friend_after.anime_count, base_friend.anime_count);
        assert_eq!(friend_after.movies_count, base_friend.movies_count);
    }

    #[test]
    fn monthly_recap_computes_time_top_titles_genre_and_streak() {
        let mut lib = LibraryState::default();
        lib.catalog.insert(
            "100".into(),
            AnimeSearchResult {
                anime_id: "100::".into(),
                anilist_id: "100".into(),
                title: "Frieren".into(),
                genres: vec!["Fantasy".into(), "Adventure".into()],
                ..Default::default()
            },
        );
        lib.catalog.insert(
            "200".into(),
            AnimeSearchResult {
                anime_id: "200::".into(),
                anilist_id: "200".into(),
                title: "Dandadan".into(),
                genres: vec!["Action".into(), "Fantasy".into()],
                ..Default::default()
            },
        );
        lib.catalog.insert(
            "mv_tt1234".into(),
            AnimeSearchResult {
                anime_id: "mv_tt1234".into(),
                anilist_id: "mv_tt1234".into(),
                title: "Your Name".into(),
                format: Some("MOVIE".into()),
                media_kind: MediaKind::Movie,
                genres: vec!["Drama".into(), "Fantasy".into()],
                ..Default::default()
            },
        );

        // Dec 2026 days: 1, 2, 3, 4 (streak = 4) and 10 (isolated).
        // 2026-12-01 00:00:00 UTC = 1796083200
        let dec1 = 1_796_083_200_u64 + 43_200;
        let nov20 = dec1 - 11 * 86_400;
        let history = vec![
            HistoryEntry {
                ep_no: "1".into(),
                anilist_id: "100".into(),
                title: "Frieren".into(),
                timestamp: dec1,
                resume: None,
            },
            HistoryEntry {
                ep_no: "2".into(),
                anilist_id: "100".into(),
                title: "Frieren".into(),
                timestamp: dec1 + 86_400,
                resume: None,
            },
            HistoryEntry {
                ep_no: "3".into(),
                anilist_id: "100".into(),
                title: "Frieren".into(),
                timestamp: dec1 + 2 * 86_400,
                resume: None,
            },
            HistoryEntry {
                ep_no: "4".into(),
                anilist_id: "200".into(),
                title: "Dandadan".into(),
                timestamp: dec1 + 3 * 86_400,
                resume: None,
            },
            HistoryEntry {
                ep_no: "1".into(),
                anilist_id: "mv_tt1234".into(),
                title: "Your Name".into(),
                timestamp: dec1 + 9 * 86_400,
                resume: None,
            },
            // Previous month entry must be excluded from Dec recap
            HistoryEntry {
                ep_no: "1".into(),
                anilist_id: "200".into(),
                title: "Dandadan".into(),
                timestamp: nov20,
                resume: None,
            },
        ];

        let months = available_recap_months(&history, dec1 + 20 * 86_400);
        assert_eq!(
            months,
            vec![
                RecapMonthKey { year: 2026, month: 12 },
                RecapMonthKey { year: 2026, month: 11 },
            ]
        );

        let dec = compute_monthly_recap(&lib, &history, RecapMonthKey { year: 2026, month: 12 });
        assert!(!dec.is_empty());
        assert_eq!(dec.completed_episodes, 4);
        assert_eq!(dec.completed_movies, 1);
        assert_eq!(dec.longest_streak_days, 4);
        assert_eq!(dec.active_days, 5);
        assert_eq!(dec.top_titles.len(), 3);
        assert_eq!(dec.top_titles[0].title, "Your Name");
        assert_eq!(dec.top_titles[1].title, "Frieren");
        assert_eq!(dec.top_titles[2].title, "Dandadan");
        assert_eq!(dec.top_genre.as_ref().map(|g| g.key.as_str()), Some("fantasy"));

        let oct = compute_monthly_recap(&lib, &history, RecapMonthKey { year: 2026, month: 10 });
        assert!(oct.is_empty());
    }
}
