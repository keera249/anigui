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

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SearchFilters {
    pub media_type: MediaFilter,
    pub genres: Vec<String>,
    pub sort: SearchSort,
    pub year: YearFilter,
    pub status: MediaStatusFilter,
    pub min_rating: MinRatingFilter,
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
        }
    }

    pub fn supports_status(&self) -> bool {
        matches!(self.media_type, MediaFilter::Anime | MediaFilter::Series)
    }

    pub fn set_media_type(&mut self, mf: MediaFilter) {
        self.media_type = mf;
        if !self.supports_status() {
            self.status = MediaStatusFilter::Any;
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
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct DiscoverCursor {
    pub anime_page: u32,
    pub movie_skip: usize,
    pub series_skip: usize,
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
            },
        );
        meta.insert(
            "2".to_string(),
            ItemFilterMeta {
                status: Some(MediaStatusFilter::Completed),
                popularity: Some(9000),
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
}
