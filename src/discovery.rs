use crate::i18n::AppLanguage;
use crate::models::{AnimeSearchResult, MediaFilter, MediaKind};
use std::collections::{HashMap, HashSet};

#[derive(Debug, Clone, Copy)]
pub struct GenreDef {
    pub key: &'static str,
    pub label_ar: &'static str,
    pub label_en: &'static str,
    pub anilist_genre: Option<&'static str>,
    pub cinemeta_genre: Option<&'static str>,
    pub tmdb_ids: &'static [u32],
    pub aliases: &'static [&'static str],
}

pub const GENRE_CATALOG: &[GenreDef] = &[
    // Shared genres across Anime & Movies/Series
    GenreDef {
        key: "action",
        label_ar: "أكشن",
        label_en: "Action",
        anilist_genre: Some("Action"),
        cinemeta_genre: Some("Action"),
        tmdb_ids: &[28, 10759],
        aliases: &["action & adventure", "اكشن", "حركة"],
    },
    GenreDef {
        key: "adventure",
        label_ar: "مغامرة",
        label_en: "Adventure",
        anilist_genre: Some("Adventure"),
        cinemeta_genre: Some("Adventure"),
        tmdb_ids: &[12, 10759],
        aliases: &["مغامرات"],
    },
    GenreDef {
        key: "comedy",
        label_ar: "كوميديا",
        label_en: "Comedy",
        anilist_genre: Some("Comedy"),
        cinemeta_genre: Some("Comedy"),
        tmdb_ids: &[35],
        aliases: &["كوميدي"],
    },
    GenreDef {
        key: "drama",
        label_ar: "دراما",
        label_en: "Drama",
        anilist_genre: Some("Drama"),
        cinemeta_genre: Some("Drama"),
        tmdb_ids: &[18],
        aliases: &[],
    },
    GenreDef {
        key: "fantasy",
        label_ar: "فانتازيا",
        label_en: "Fantasy",
        anilist_genre: Some("Fantasy"),
        cinemeta_genre: Some("Fantasy"),
        tmdb_ids: &[14, 10765],
        aliases: &["خيال", "فانتسي"],
    },
    GenreDef {
        key: "scifi",
        label_ar: "خيال علمي",
        label_en: "Sci-Fi",
        anilist_genre: Some("Sci-Fi"),
        cinemeta_genre: Some("Sci-Fi"),
        tmdb_ids: &[878, 10765],
        aliases: &[
            "science fiction",
            "sci fi",
            "sci-fi & fantasy",
            "scifi",
        ],
    },
    GenreDef {
        key: "romance",
        label_ar: "رومانسي",
        label_en: "Romance",
        anilist_genre: Some("Romance"),
        cinemeta_genre: Some("Romance"),
        tmdb_ids: &[10749],
        aliases: &["رومانسية", "حب"],
    },
    GenreDef {
        key: "mystery",
        label_ar: "غموض",
        label_en: "Mystery",
        anilist_genre: Some("Mystery"),
        cinemeta_genre: Some("Mystery"),
        tmdb_ids: &[9648],
        aliases: &[],
    },
    GenreDef {
        key: "thriller",
        label_ar: "إثارة",
        label_en: "Thriller",
        anilist_genre: Some("Thriller"),
        cinemeta_genre: Some("Thriller"),
        tmdb_ids: &[53],
        aliases: &["اثارة", "تشويق"],
    },
    GenreDef {
        key: "horror",
        label_ar: "رعب",
        label_en: "Horror",
        anilist_genre: Some("Horror"),
        cinemeta_genre: Some("Horror"),
        tmdb_ids: &[27],
        aliases: &[],
    },
    GenreDef {
        key: "sports",
        label_ar: "رياضة",
        label_en: "Sports",
        anilist_genre: Some("Sports"),
        cinemeta_genre: Some("Sport"),
        tmdb_ids: &[],
        aliases: &["sport", "رياضي"],
    },
    GenreDef {
        key: "music",
        label_ar: "موسيقى",
        label_en: "Music",
        anilist_genre: Some("Music"),
        cinemeta_genre: Some("Music"),
        tmdb_ids: &[10402],
        aliases: &["musical", "موسيقي"],
    },
    // Anime-specific genres
    GenreDef {
        key: "supernatural",
        label_ar: "خارق للطبيعة",
        label_en: "Supernatural",
        anilist_genre: Some("Supernatural"),
        cinemeta_genre: None,
        tmdb_ids: &[],
        aliases: &["قوى خارقة"],
    },
    GenreDef {
        key: "psychological",
        label_ar: "نفسي",
        label_en: "Psychological",
        anilist_genre: Some("Psychological"),
        cinemeta_genre: None,
        tmdb_ids: &[],
        aliases: &[],
    },
    GenreDef {
        key: "slice_of_life",
        label_ar: "شريحة من الحياة",
        label_en: "Slice of Life",
        anilist_genre: Some("Slice of Life"),
        cinemeta_genre: None,
        tmdb_ids: &[],
        aliases: &["slice-of-life", "حياة يومية"],
    },
    GenreDef {
        key: "mecha",
        label_ar: "ميكا",
        label_en: "Mecha",
        anilist_genre: Some("Mecha"),
        cinemeta_genre: None,
        tmdb_ids: &[],
        aliases: &["آلات"],
    },
    GenreDef {
        key: "mahou_shoujo",
        label_ar: "فتيات سحريات",
        label_en: "Mahou Shoujo",
        anilist_genre: Some("Mahou Shoujo"),
        cinemeta_genre: None,
        tmdb_ids: &[],
        aliases: &["magical girl", "mahou-shoujo"],
    },
    GenreDef {
        key: "ecchi",
        label_ar: "إيتشي",
        label_en: "Ecchi",
        anilist_genre: Some("Ecchi"),
        cinemeta_genre: None,
        tmdb_ids: &[],
        aliases: &["ايتشي"],
    },
    // Cinema-specific genres
    GenreDef {
        key: "crime",
        label_ar: "جريمة",
        label_en: "Crime",
        anilist_genre: None,
        cinemeta_genre: Some("Crime"),
        tmdb_ids: &[80],
        aliases: &[],
    },
    GenreDef {
        key: "animation",
        label_ar: "رسوم متحركة",
        label_en: "Animation",
        anilist_genre: None,
        cinemeta_genre: Some("Animation"),
        tmdb_ids: &[16],
        aliases: &["انيميشن", "أنيميشن", "كرتون"],
    },
    GenreDef {
        key: "family",
        label_ar: "عائلي",
        label_en: "Family",
        anilist_genre: None,
        cinemeta_genre: Some("Family"),
        tmdb_ids: &[10751],
        aliases: &[],
    },
    GenreDef {
        key: "history",
        label_ar: "تاريخي",
        label_en: "History",
        anilist_genre: None,
        cinemeta_genre: Some("History"),
        tmdb_ids: &[36],
        aliases: &["historical"],
    },
    GenreDef {
        key: "war",
        label_ar: "حرب",
        label_en: "War",
        anilist_genre: None,
        cinemeta_genre: Some("War"),
        tmdb_ids: &[10752, 10768],
        aliases: &["war & politics", "حربي"],
    },
    GenreDef {
        key: "documentary",
        label_ar: "وثائقي",
        label_en: "Documentary",
        anilist_genre: None,
        cinemeta_genre: Some("Documentary"),
        tmdb_ids: &[99],
        aliases: &[],
    },
    GenreDef {
        key: "biography",
        label_ar: "سيرة ذاتية",
        label_en: "Biography",
        anilist_genre: None,
        cinemeta_genre: Some("Biography"),
        tmdb_ids: &[],
        aliases: &[],
    },
    GenreDef {
        key: "western",
        label_ar: "غربي",
        label_en: "Western",
        anilist_genre: None,
        cinemeta_genre: Some("Western"),
        tmdb_ids: &[37],
        aliases: &[],
    },
];

pub fn normalize_genre_key(raw: &str) -> String {
    let trimmed = raw.trim().trim_start_matches('#').trim();
    if trimmed.is_empty() {
        return String::new();
    }
    if let Ok(num) = trimmed.parse::<u32>() {
        if let Some(def) = GENRE_CATALOG.iter().find(|g| g.tmdb_ids.contains(&num)) {
            return def.key.to_string();
        }
    }
    let low = trimmed.to_lowercase();
    let compact: String = low
        .chars()
        .map(|c| match c {
            '_' | '-' => ' ',
            _ => c,
        })
        .collect::<String>()
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ");

    for def in GENRE_CATALOG {
        if def.key == low || def.key.replace('_', " ") == compact {
            return def.key.to_string();
        }
        if def.label_en.eq_ignore_ascii_case(&low)
            || def.label_en.to_lowercase() == compact
            || def.label_ar == trimmed
        {
            return def.key.to_string();
        }
        if let Some(al) = def.anilist_genre {
            if al.eq_ignore_ascii_case(&low) || al.to_lowercase() == compact {
                return def.key.to_string();
            }
        }
        if let Some(cm) = def.cinemeta_genre {
            if cm.eq_ignore_ascii_case(&low) || cm.to_lowercase() == compact {
                return def.key.to_string();
            }
        }
        if def
            .aliases
            .iter()
            .any(|a| *a == low || *a == compact || *a == trimmed)
        {
            return def.key.to_string();
        }
    }

    compact.replace(' ', "_")
}

pub fn find_genre_def(key_or_raw: &str) -> Option<&'static GenreDef> {
    let norm = normalize_genre_key(key_or_raw);
    GENRE_CATALOG.iter().find(|g| g.key == norm)
}

pub fn genre_label_raw(lang: AppLanguage, key_or_raw: &str) -> String {
    if let Some(def) = find_genre_def(key_or_raw) {
        match lang {
            AppLanguage::Arabic => def.label_ar.to_string(),
            AppLanguage::English => def.label_en.to_string(),
        }
    } else {
        key_or_raw.trim().to_string()
    }
}

pub fn genres_for_media_filter(filter: MediaFilter) -> Vec<&'static GenreDef> {
    GENRE_CATALOG
        .iter()
        .filter(|g| match filter {
            MediaFilter::All => true,
            MediaFilter::Anime => g.anilist_genre.is_some(),
            MediaFilter::Movie | MediaFilter::Series => g.cinemeta_genre.is_some(),
        })
        .collect()
}

pub fn anilist_genre_for_key(key: &str) -> Option<&'static str> {
    find_genre_def(key).and_then(|g| g.anilist_genre)
}

pub fn cinemeta_genre_for_key(key: &str) -> Option<&'static str> {
    find_genre_def(key).and_then(|g| g.cinemeta_genre)
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default)]
pub enum SearchSort {
    #[default]
    MostPopular,
    TopRated,
    Newest,
    Relevance,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default)]
pub enum YearFilter {
    #[default]
    Any,
    Exact(u32),
    Range(u32, u32),
    Before(u32),
}

impl YearFilter {
    pub fn matches(self, year: Option<u32>) -> bool {
        match self {
            YearFilter::Any => true,
            YearFilter::Exact(target) => year == Some(target),
            YearFilter::Range(start, end) => year.is_some_and(|y| y >= start && y <= end),
            YearFilter::Before(cutoff) => year.is_some_and(|y| y < cutoff),
        }
    }

    pub fn display_token(self, lang: AppLanguage) -> Option<String> {
        match self {
            YearFilter::Any => None,
            YearFilter::Exact(y) => Some(y.to_string()),
            YearFilter::Range(a, b) => Some(format!("{a}–{b}")),
            YearFilter::Before(y) => Some(match lang {
                AppLanguage::Arabic => format!("قبل {y}"),
                AppLanguage::English => format!("Before {y}"),
            }),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default)]
pub enum MediaStatusFilter {
    #[default]
    Any,
    Ongoing,
    Completed,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default)]
pub enum MinRatingFilter {
    #[default]
    Any,
    SevenPlus,
    EightPlus,
}

impl MinRatingFilter {
    pub fn threshold_score_100(self) -> Option<u8> {
        match self {
            MinRatingFilter::Any => None,
            MinRatingFilter::SevenPlus => Some(70),
            MinRatingFilter::EightPlus => Some(80),
        }
    }

    pub fn anilist_greater_threshold(self) -> Option<u8> {
        match self {
            MinRatingFilter::Any => None,
            MinRatingFilter::SevenPlus => Some(69),
            MinRatingFilter::EightPlus => Some(79),
        }
    }

    pub fn chip_label(self) -> &'static str {
        match self {
            MinRatingFilter::Any => "All",
            MinRatingFilter::SevenPlus => "+7",
            MinRatingFilter::EightPlus => "+8",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default)]
pub enum AnimeFormatFilter {
    #[default]
    Any,
    Tv,
    Ova,
    Ona,
    Special,
    ExcludeOva,
}

pub fn normalize_anime_format(raw: Option<&str>) -> String {
    let clean: String = raw
        .unwrap_or("")
        .trim()
        .to_ascii_uppercase()
        .replace('-', "_")
        .split_whitespace()
        .collect::<Vec<_>>()
        .join("_");
    match clean.as_str() {
        "TV" | "TV_SHORT" => "TV".to_string(),
        "OVA" => "OVA".to_string(),
        "ONA" => "ONA".to_string(),
        "SPECIAL" | "TV_SPECIAL" | "SPECIALS" => "SPECIAL".to_string(),
        "MOVIE" => "MOVIE".to_string(),
        "MUSIC" => "MUSIC".to_string(),
        "RECAP" => "RECAP".to_string(),
        _ => clean,
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SearchFilters {
    pub media_type: MediaFilter,
    pub genres: Vec<String>,
    pub sort: SearchSort,
    pub year: YearFilter,
    pub status: MediaStatusFilter,
    pub min_rating: MinRatingFilter,
    pub anime_format: AnimeFormatFilter,
}

impl Default for SearchFilters {
    fn default() -> Self {
        Self {
            media_type: MediaFilter::All,
            genres: Vec::new(),
            sort: SearchSort::MostPopular,
            year: YearFilter::Any,
            status: MediaStatusFilter::Any,
            min_rating: MinRatingFilter::Any,
            anime_format: AnimeFormatFilter::Any,
        }
    }
}

impl SearchFilters {
    pub fn for_genre(kind: MediaKind, raw_genre: &str) -> Self {
        let norm = normalize_genre_key(raw_genre);
        let media_type = match kind {
            MediaKind::Anime => MediaFilter::Anime,
            MediaKind::Movie => MediaFilter::Movie,
            MediaKind::Series => MediaFilter::Series,
        };
        Self {
            media_type,
            genres: if norm.is_empty() {
                Vec::new()
            } else {
                vec![norm]
            },
            sort: SearchSort::MostPopular,
            year: YearFilter::Any,
            status: MediaStatusFilter::Any,
            min_rating: MinRatingFilter::Any,
            anime_format: AnimeFormatFilter::Any,
        }
    }

    pub fn supports_status(&self) -> bool {
        matches!(self.media_type, MediaFilter::Anime | MediaFilter::Series)
    }

    pub fn supports_anime_format(&self) -> bool {
        matches!(self.media_type, MediaFilter::All | MediaFilter::Anime)
    }

    pub fn set_media_type(&mut self, mf: MediaFilter) {
        self.media_type = mf;
        if !self.supports_status() {
            self.status = MediaStatusFilter::Any;
        }
        if !self.supports_anime_format() {
            self.anime_format = AnimeFormatFilter::Any;
        }
    }

    pub fn toggle_genre(&mut self, key: &str) {
        let norm = normalize_genre_key(key);
        if norm.is_empty() {
            return;
        }
        if let Some(pos) = self.genres.iter().position(|g| g == &norm) {
            self.genres.remove(pos);
        } else {
            self.genres.push(norm);
        }
    }

    pub fn remove_genre(&mut self, key: &str) {
        let norm = normalize_genre_key(key);
        self.genres.retain(|g| g != &norm && g != key);
    }

    pub fn active_filter_count(&self) -> usize {
        let mut count = self.genres.len();
        if self.year != YearFilter::Any {
            count += 1;
        }
        if self.supports_status() && self.status != MediaStatusFilter::Any {
            count += 1;
        }
        if self.min_rating != MinRatingFilter::Any {
            count += 1;
        }
        if self.supports_anime_format() && self.anime_format != AnimeFormatFilter::Any {
            count += 1;
        }
        count
    }

    pub fn has_narrowing_filters(&self) -> bool {
        self.active_filter_count() > 0
    }

    pub fn has_active_discover_mode(&self) -> bool {
        self.has_narrowing_filters() || self.sort != SearchSort::MostPopular
    }

    pub fn effective_sort(&self, has_query: bool) -> SearchSort {
        if !has_query && self.sort == SearchSort::Relevance {
            SearchSort::MostPopular
        } else {
            self.sort
        }
    }

    pub fn clear_narrowing_filters(&mut self, has_query: bool) {
        self.genres.clear();
        self.year = YearFilter::Any;
        self.status = MediaStatusFilter::Any;
        self.min_rating = MinRatingFilter::Any;
        self.anime_format = AnimeFormatFilter::Any;
        self.sort = if has_query {
            SearchSort::Relevance
        } else {
            SearchSort::MostPopular
        };
    }

    pub fn reset_all(&mut self, has_query: bool) {
        self.media_type = MediaFilter::All;
        self.clear_narrowing_filters(has_query);
    }
}

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct ItemFilterMeta {
    pub status: Option<MediaStatusFilter>,
    pub popularity: Option<u32>,
    pub unreleased: bool,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct DiscoverCursor {
    pub anime_page: u32,
    pub movie_skip: usize,
    pub series_skip: usize,
}

pub fn current_utc_ymd() -> (u32, u32, u32) {
    let secs = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0);
    // Howard Hinnant civil_from_days algorithm (UTC)
    let z = secs.div_euclid(86_400) + 719_468;
    let era = if z >= 0 { z } else { z - 146_096 } / 146_097;
    let doe = (z - era * 146_097) as u32;
    let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146_096) / 365;
    let y = (yoe as i64) + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    let yr = y + if m <= 2 { 1 } else { 0 };
    (yr.clamp(1970, 2100) as u32, m, d)
}

pub fn parse_release_date_ymd(raw: &str) -> Option<(u32, Option<u32>, Option<u32>)> {
    let trimmed = raw.trim();
    if trimmed.len() < 4 {
        return None;
    }
    let y = trimmed.get(0..4)?.parse::<u32>().ok().filter(|&y| (1900..=2100).contains(&y))?;
    let bytes = trimmed.as_bytes();
    if bytes.get(4) != Some(&b'-') {
        return Some((y, None, None));
    }
    let rest = &trimmed[5..];
    let mut parts = rest.split(|c: char| !c.is_ascii_digit());
    let mo = parts
        .next()
        .and_then(|s| s.parse::<u32>().ok())
        .filter(|&m| (1..=12).contains(&m));
    let d = if mo.is_some() {
        parts
            .next()
            .and_then(|s| s.parse::<u32>().ok())
            .filter(|&day| (1..=31).contains(&day))
    } else {
        None
    };
    Some((y, mo, d))
}

fn is_date_in_future(parsed: (u32, Option<u32>, Option<u32>), today: (u32, u32, u32)) -> bool {
    let (y, m, d) = parsed;
    let (ty, tm, td) = today;
    if y != ty {
        return y > ty;
    }
    let Some(mo) = m else {
        return false;
    };
    if mo != tm {
        return mo > tm;
    }
    let Some(day) = d else {
        return false;
    };
    day > td
}

fn is_date_on_or_before_today(parsed: (u32, Option<u32>, Option<u32>), today: (u32, u32, u32)) -> bool {
    let (y, m, d) = parsed;
    let (ty, tm, td) = today;
    let (Some(mo), Some(day)) = (m, d) else {
        return false;
    };
    (y < ty) || (y == ty && (mo < tm || (mo == tm && day <= td)))
}

pub fn is_unreleased_media(
    raw_status: Option<&str>,
    release_date: Option<(u32, Option<u32>, Option<u32>)>,
    season_year: Option<u32>,
    has_rating: bool,
    today: (u32, u32, u32),
) -> bool {
    is_unreleased_media_with(raw_status, release_date, season_year, has_rating, today, true)
}

/// Same as `is_unreleased_media` but never treats "no information at all" as unreleased
/// (used for sources that do not expose dates, e.g. Miruro search chunks).
pub fn is_unreleased_media_lenient(
    raw_status: Option<&str>,
    release_date: Option<(u32, Option<u32>, Option<u32>)>,
    season_year: Option<u32>,
    has_rating: bool,
    today: (u32, u32, u32),
) -> bool {
    is_unreleased_media_with(raw_status, release_date, season_year, has_rating, today, false)
}

fn is_unreleased_media_with(
    raw_status: Option<&str>,
    release_date: Option<(u32, Option<u32>, Option<u32>)>,
    season_year: Option<u32>,
    has_rating: bool,
    today: (u32, u32, u32),
    strict_missing: bool,
) -> bool {
    let norm = raw_status
        .map(|s| s.trim().to_ascii_uppercase())
        .unwrap_or_default();

    if matches!(
        norm.as_str(),
        "NOT_YET_RELEASED"
            | "NOT YET RELEASED"
            | "UNRELEASED"
            | "UPCOMING"
            | "PLANNED"
            | "POST PRODUCTION"
            | "POST_PRODUCTION"
            | "PRE_PRODUCTION"
            | "PRE-PRODUCTION"
            | "RUMORED"
            | "ANNOUNCED"
            | "TENTATIVE"
            | "TBA"
    ) {
        return true;
    }

    if matches!(
        norm.as_str(),
        "RELEASING" | "FINISHED" | "COMPLETED" | "AIRING" | "RELEASED"
    ) {
        return false;
    }

    if matches!(norm.as_str(), "ENDED" | "RETURNING SERIES" | "CONTINUING") {
        let has_full_future = release_date
            .is_some_and(|pd| pd.2.is_some() && is_date_in_future(pd, today));
        return has_full_future && !has_rating;
    }

    if matches!(norm.as_str(), "IN PRODUCTION" | "IN_PRODUCTION") {
        if release_date.is_some_and(|pd| pd.2.is_some() && is_date_in_future(pd, today)) {
            return true;
        }
        let has_past_full = release_date.is_some_and(|pd| is_date_on_or_before_today(pd, today));
        return !has_past_full && season_year.is_none_or(|y| y >= today.0) && !has_rating;
    }

    if let Some(pd) = release_date {
        return is_date_in_future(pd, today);
    }
    if let Some(y) = season_year {
        return y > today.0;
    }
    // No date, no year, no confirming status: cannot prove it is released.
    strict_missing && !has_rating
}

pub fn normalize_media_status(raw: Option<&str>) -> Option<MediaStatusFilter> {
    let s = raw?.trim().to_ascii_uppercase();
    if s.is_empty() {
        return None;
    }
    if matches!(
        s.as_str(),
        "RELEASING" | "ONGOING" | "CONTINUING" | "RETURNING SERIES" | "IN PRODUCTION" | "AIRING"
    ) {
        Some(MediaStatusFilter::Ongoing)
    } else if matches!(
        s.as_str(),
        "FINISHED" | "COMPLETED" | "ENDED" | "CANCELED" | "CANCELLED"
    ) {
        Some(MediaStatusFilter::Completed)
    } else {
        None
    }
}

pub fn matches_item_filters(
    item: &AnimeSearchResult,
    meta: Option<&ItemFilterMeta>,
    filters: &SearchFilters,
) -> bool {
    if meta.is_some_and(|m| m.unreleased) {
        return false;
    }
    if item.season_year.is_some_and(|y| y > current_utc_ymd().0) {
        return false;
    }
    if !filters.media_type.matches(item.inferred_media_kind()) {
        return false;
    }

    if !filters.genres.is_empty() {
        let item_genres: HashSet<String> = item
            .genres
            .iter()
            .map(|g| normalize_genre_key(g))
            .filter(|k| !k.is_empty())
            .collect();
        let is_anime = item.inferred_media_kind() == MediaKind::Anime;
        for req in &filters.genres {
            if req == "animation" && is_anime {
                continue;
            }
            if !item_genres.contains(req) {
                return false;
            }
        }
    }

    if !filters.year.matches(item.season_year) {
        return false;
    }

    if let Some(min_score) = filters.min_rating.threshold_score_100() {
        if item.score.is_none_or(|s| s < min_score) {
            return false;
        }
    }

    if filters.supports_status() && filters.status != MediaStatusFilter::Any {
        let status = meta.and_then(|m| m.status);
        if status != Some(filters.status) {
            return false;
        }
    }

    if filters.supports_anime_format() && filters.anime_format != AnimeFormatFilter::Any {
        let is_anime = item.inferred_media_kind() == MediaKind::Anime;
        let norm_fmt = normalize_anime_format(item.format.as_deref());
        match filters.anime_format {
            AnimeFormatFilter::Tv => {
                if !is_anime || norm_fmt != "TV" {
                    return false;
                }
            }
            AnimeFormatFilter::Ova => {
                if !is_anime || norm_fmt != "OVA" {
                    return false;
                }
            }
            AnimeFormatFilter::Ona => {
                if !is_anime || norm_fmt != "ONA" {
                    return false;
                }
            }
            AnimeFormatFilter::Special => {
                if !is_anime || norm_fmt != "SPECIAL" {
                    return false;
                }
            }
            AnimeFormatFilter::ExcludeOva => {
                if is_anime
                    && matches!(
                        norm_fmt.as_str(),
                        "OVA" | "ONA" | "SPECIAL" | "MUSIC" | "RECAP"
                    )
                {
                    return false;
                }
            }
            AnimeFormatFilter::Any => {}
        }
    }

    true
}

pub fn apply_client_filters_and_sort(
    items: &[AnimeSearchResult],
    meta_map: &HashMap<String, ItemFilterMeta>,
    filters: &SearchFilters,
    has_query: bool,
) -> Vec<AnimeSearchResult> {
    let mut indexed: Vec<(usize, AnimeSearchResult)> = items
        .iter()
        .enumerate()
        .filter(|(_, item)| matches_item_filters(item, meta_map.get(&item.anilist_id), filters))
        .map(|(idx, item)| (idx, item.clone()))
        .collect();

    match filters.effective_sort(has_query) {
        SearchSort::Relevance => {
            // Preserve upstream text-search relevance order
        }
        SearchSort::MostPopular => {
            indexed.sort_by(|(idx_a, a), (idx_b, b)| {
                let pop_a = meta_map.get(&a.anilist_id).and_then(|m| m.popularity);
                let pop_b = meta_map.get(&b.anilist_id).and_then(|m| m.popularity);
                match (pop_a, pop_b) {
                    (Some(pa), Some(pb)) => pb.cmp(&pa).then_with(|| idx_a.cmp(idx_b)),
                    (Some(_), None) => std::cmp::Ordering::Less,
                    (None, Some(_)) => std::cmp::Ordering::Greater,
                    (None, None) => idx_a.cmp(idx_b),
                }
            });
        }
        SearchSort::TopRated => {
            indexed.sort_by(|(idx_a, a), (idx_b, b)| {
                b.score
                    .unwrap_or(0)
                    .cmp(&a.score.unwrap_or(0))
                    .then_with(|| idx_a.cmp(idx_b))
            });
        }
        SearchSort::Newest => {
            indexed.sort_by(|(idx_a, a), (idx_b, b)| {
                b.season_year
                    .unwrap_or(0)
                    .cmp(&a.season_year.unwrap_or(0))
                    .then_with(|| idx_a.cmp(idx_b))
            });
        }
    }

    indexed.into_iter().map(|(_, item)| item).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn mk_item(
        id: &str,
        title: &str,
        kind: MediaKind,
        genres: &[&str],
        year: Option<u32>,
        score: Option<u8>,
    ) -> AnimeSearchResult {
        AnimeSearchResult {
            anime_id: id.to_string(),
            anilist_id: id.to_string(),
            miruro_id: String::new(),
            mal_id: String::new(),
            title: title.to_string(),
            english_title: Some(title.to_string()),
            romaji_title: None,
            format: None,
            cover_url: None,
            banner_url: None,
            score,
            total_episodes: None,
            season_year: year,
            genres: genres.iter().map(|s| s.to_string()).collect(),
            description: None,
            media_kind: kind,
            imdb_id: None,
            tmdb_id: None,
        }
    }

    #[test]
    fn normalizes_arabic_english_tmdb_and_unknown_genres_safely() {
        assert_eq!(normalize_genre_key("أكشن"), "action");
        assert_eq!(normalize_genre_key("Action"), "action");
        assert_eq!(normalize_genre_key("Science Fiction"), "scifi");
        assert_eq!(normalize_genre_key("Sci-Fi"), "scifi");
        assert_eq!(normalize_genre_key("878"), "scifi");
        assert_eq!(normalize_genre_key("28"), "action");
        assert_eq!(normalize_genre_key("Sport"), "sports");
        assert_eq!(normalize_genre_key("Slice of Life"), "slice_of_life");
        assert_eq!(normalize_genre_key("شريحة من الحياة"), "slice_of_life");
        // Unknown genre must not crash and returns clean slug
        assert_eq!(normalize_genre_key("  Avant Garde  "), "avant_garde");
        assert_eq!(normalize_genre_key(""), "");
    }

    #[test]
    fn maps_provider_genres_and_clears_status_on_movies() {
        assert_eq!(anilist_genre_for_key("sports"), Some("Sports"));
        assert_eq!(cinemeta_genre_for_key("sports"), Some("Sport"));
        assert_eq!(anilist_genre_for_key("crime"), None);
        assert_eq!(cinemeta_genre_for_key("mecha"), None);

        let mut f = SearchFilters {
            media_type: MediaFilter::Series,
            status: MediaStatusFilter::Ongoing,
            ..Default::default()
        };
        assert!(f.supports_status());
        f.set_media_type(MediaFilter::Movie);
        assert!(!f.supports_status());
        assert_eq!(f.status, MediaStatusFilter::Any);

        f.set_media_type(MediaFilter::Anime);
        assert!(f.supports_status());
        f.status = MediaStatusFilter::Completed;
        f.set_media_type(MediaFilter::All);
        assert!(!f.supports_status());
        assert_eq!(f.status, MediaStatusFilter::Any);
    }

    #[test]
    fn filters_multi_genre_year_rating_status_and_sorts_cleanly() {
        let a1 = mk_item("1", "Action Ongoing", MediaKind::Anime, &["Action", "Drama"], Some(2025), Some(84));
        let a2 = mk_item("2", "Classic Completed", MediaKind::Anime, &["Action", "Drama"], Some(2008), Some(91));
        let m1 = mk_item("mv_tt1", "Sci-Fi Movie", MediaKind::Movie, &["Action", "Sci-Fi"], Some(2022), Some(76));
        let items = vec![a1.clone(), a2.clone(), m1.clone()];

        let mut meta = HashMap::new();
        meta.insert(
            "1".to_string(),
            ItemFilterMeta {
                status: Some(MediaStatusFilter::Ongoing),
                popularity: Some(5000),
                unreleased: false,
            },
        );
        meta.insert(
            "2".to_string(),
            ItemFilterMeta {
                status: Some(MediaStatusFilter::Completed),
                popularity: Some(9000),
                unreleased: false,
            },
        );

        let mut filters = SearchFilters::default();
        filters.set_media_type(MediaFilter::Anime);
        filters.toggle_genre("أكشن");
        filters.toggle_genre("Drama");
        filters.min_rating = MinRatingFilter::EightPlus;
        filters.status = MediaStatusFilter::Ongoing;

        let res = apply_client_filters_and_sort(&items, &meta, &filters, false);
        assert_eq!(res.len(), 1);
        assert_eq!(res[0].anilist_id, "1");

        // Year Before(2010) + TopRated
        filters.status = MediaStatusFilter::Any;
        filters.year = YearFilter::Before(2010);
        let old = apply_client_filters_and_sort(&items, &meta, &filters, false);
        assert_eq!(old.len(), 1);
        assert_eq!(old[0].anilist_id, "2");

        // All types, +7, Newest sort
        let mut f_all = SearchFilters {
            media_type: MediaFilter::All,
            sort: SearchSort::Newest,
            min_rating: MinRatingFilter::SevenPlus,
            ..Default::default()
        };
        f_all.toggle_genre("action");
        let sorted_newest = apply_client_filters_and_sort(&items, &meta, &f_all, true);
        let ids: Vec<&str> = sorted_newest.iter().map(|i| i.anilist_id.as_str()).collect();
        assert_eq!(ids, vec!["1", "mv_tt1", "2"]);
    }

    #[test]
    fn detects_and_filters_unreleased_media_accurately() {
        let today = (2026, 12, 9);
        assert!(is_unreleased_media(Some("NOT_YET_RELEASED"), Some((2026, Some(1), Some(1))), Some(2026), true, today));
        assert!(is_unreleased_media(Some("Planned"), None, Some(2026), false, today));
        assert!(is_unreleased_media(Some("In Production"), None, Some(2026), false, today));
        assert!(!is_unreleased_media(Some("In Production"), Some((2024, Some(5), Some(1))), Some(2024), true, today));
        assert!(!is_unreleased_media(Some("RELEASING"), Some((2026, Some(12), Some(10))), Some(2026), false, today));
        assert!(!is_unreleased_media(Some("Canceled"), Some((2002, Some(9), Some(20))), Some(2002), true, today));
        assert!(is_unreleased_media(None, parse_release_date_ymd("2026-12-10T00:00:00.000Z"), Some(2026), false, today));
        assert!(!is_unreleased_media(None, parse_release_date_ymd("2026-12-09T00:00:00.000Z"), Some(2026), false, today));
        assert!(is_unreleased_media(None, None, Some(2027), false, today));
        assert!(is_unreleased_media(None, None, None, false, today));
        assert!(!is_unreleased_media(None, None, None, true, today));
        assert!(is_unreleased_media(Some("TBA"), None, None, false, today));
        assert!(!is_unreleased_media_lenient(None, None, None, false, today));

        let future_item = mk_item("99", "Future Show", MediaKind::Anime, &["Action"], Some(2026), None);
        let past_item = mk_item("100", "Past Show", MediaKind::Anime, &["Action"], Some(2025), Some(80));
        let mut meta = HashMap::new();
        meta.insert(
            "99".to_string(),
            ItemFilterMeta {
                unreleased: true,
                ..Default::default()
            },
        );
        let res = apply_client_filters_and_sort(&[future_item, past_item], &meta, &SearchFilters::default(), true);
        assert_eq!(res.len(), 1);
        assert_eq!(res[0].anilist_id, "100");
    }

    #[test]
    fn ova_and_anime_format_filter_normalizes_case_and_excludes_ovas() {
        let mut tv = mk_item("10", "TV Show", MediaKind::Anime, &["Action"], Some(2024), Some(80));
        tv.format = Some("TV".to_string());
        let mut ova = mk_item("11", "Side Ova", MediaKind::Anime, &["Action"], Some(2024), Some(80));
        ova.format = Some("Ova".to_string());
        let mut spec = mk_item("12", "TV Special", MediaKind::Anime, &["Action"], Some(2024), Some(80));
        spec.format = Some("tv_special".to_string());
        let mut movie = mk_item("mv_tt1", "Cinema Movie", MediaKind::Movie, &["Action"], Some(2024), Some(80));
        movie.format = Some("MOVIE".to_string());
        let items = vec![tv, ova, spec, movie];
        let meta = HashMap::new();

        let f_ova = SearchFilters {
            anime_format: AnimeFormatFilter::Ova,
            ..Default::default()
        };
        assert_eq!(
            apply_client_filters_and_sort(&items, &meta, &f_ova, false)
                .into_iter()
                .map(|i| i.anilist_id)
                .collect::<Vec<_>>(),
            vec!["11"]
        );

        let f_spec = SearchFilters {
            anime_format: AnimeFormatFilter::Special,
            ..Default::default()
        };
        assert_eq!(
            apply_client_filters_and_sort(&items, &meta, &f_spec, false)
                .into_iter()
                .map(|i| i.anilist_id)
                .collect::<Vec<_>>(),
            vec!["12"]
        );

        let f_no_ova = SearchFilters {
            anime_format: AnimeFormatFilter::ExcludeOva,
            ..Default::default()
        };
        assert_eq!(
            apply_client_filters_and_sort(&items, &meta, &f_no_ova, false)
                .into_iter()
                .map(|i| i.anilist_id)
                .collect::<Vec<_>>(),
            vec!["10", "mv_tt1"]
        );
    }
}
