use crate::history::{hist_dir, unix_now};
use crate::miruro::extract_anilist_id;
use crate::models::AnimeSearchResult;
use anyhow::{Context, Result, bail};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, HashMap, HashSet};
use std::path::{Path, PathBuf};

pub const LIST_WATCHING: &str = "watching";
pub const LIST_COMPLETED: &str = "completed";
pub const LIST_PLAN_TO_WATCH: &str = "plan_to_watch";

fn default_visible_to_friends() -> bool {
    true
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct StatusList {
    pub id: String,
    pub name: String,
    pub is_default: bool,
    pub items: Vec<String>,
    #[serde(default)]
    pub updated_at: u64,
    #[serde(default)]
    pub item_updated_at: BTreeMap<String, u64>,
    #[serde(default = "default_visible_to_friends")]
    pub visible_to_friends: bool,
    #[serde(default)]
    pub privacy_updated_at: u64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct AnimeCollection {
    pub id: String,
    pub name: String,
    pub items: Vec<String>,
    #[serde(default)]
    pub updated_at: u64,
    #[serde(default)]
    pub item_updated_at: BTreeMap<String, u64>,
    #[serde(default = "default_visible_to_friends")]
    pub visible_to_friends: bool,
    #[serde(default)]
    pub privacy_updated_at: u64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct LibraryState {
    pub version: u32,
    pub status_lists: Vec<StatusList>,
    pub collections: Vec<AnimeCollection>,
    #[serde(default)]
    pub catalog: BTreeMap<String, AnimeSearchResult>,
    #[serde(default)]
    pub status_tombstones: BTreeMap<String, u64>,
    #[serde(default)]
    pub deleted_list_ids: BTreeMap<String, u64>,
    #[serde(default)]
    pub collection_removals: BTreeMap<String, BTreeMap<String, u64>>,
    #[serde(default)]
    pub deleted_collection_ids: BTreeMap<String, u64>,
    #[serde(default)]
    pub profile_locked: bool,
    #[serde(default)]
    pub profile_locked_updated_at: u64,
}

impl Default for LibraryState {
    fn default() -> Self {
        Self {
            version: 1,
            status_lists: default_status_lists(),
            collections: default_collections(),
            catalog: BTreeMap::new(),
            status_tombstones: BTreeMap::new(),
            deleted_list_ids: BTreeMap::new(),
            collection_removals: BTreeMap::new(),
            deleted_collection_ids: BTreeMap::new(),
            profile_locked: false,
            profile_locked_updated_at: 0,
        }
    }
}

pub fn default_status_lists() -> Vec<StatusList> {
    vec![
        StatusList {
            id: LIST_WATCHING.to_string(),
            name: "Watching (أشاهدها)".to_string(),
            is_default: true,
            items: Vec::new(),
            updated_at: 0,
            item_updated_at: BTreeMap::new(),
            visible_to_friends: true,
            privacy_updated_at: 0,
        },
        StatusList {
            id: LIST_COMPLETED.to_string(),
            name: "Completed (شاهدتها)".to_string(),
            is_default: true,
            items: Vec::new(),
            updated_at: 0,
            item_updated_at: BTreeMap::new(),
            visible_to_friends: true,
            privacy_updated_at: 0,
        },
        StatusList {
            id: LIST_PLAN_TO_WATCH.to_string(),
            name: "Plan to Watch (سأشاهدها)".to_string(),
            is_default: true,
            items: Vec::new(),
            updated_at: 0,
            item_updated_at: BTreeMap::new(),
            visible_to_friends: true,
            privacy_updated_at: 0,
        },
    ]
}

pub fn default_collections() -> Vec<AnimeCollection> {
    vec![
        AnimeCollection {
            id: "favorites".to_string(),
            name: "Favorites".to_string(),
            items: Vec::new(),
            updated_at: 0,
            item_updated_at: BTreeMap::new(),
            visible_to_friends: true,
            privacy_updated_at: 0,
        },
        AnimeCollection {
            id: "best_animation".to_string(),
            name: "Best Animation".to_string(),
            items: Vec::new(),
            updated_at: 0,
            item_updated_at: BTreeMap::new(),
            visible_to_friends: true,
            privacy_updated_at: 0,
        },
        AnimeCollection {
            id: "peak_action".to_string(),
            name: "Peak Action".to_string(),
            items: Vec::new(),
            updated_at: 0,
            item_updated_at: BTreeMap::new(),
            visible_to_friends: true,
            privacy_updated_at: 0,
        },
    ]
}

pub fn library_file_path() -> PathBuf {
    hist_dir().join("library.json")
}

fn slugify_id(prefix: &str, name: &str, existing: &[String]) -> String {
    let base: String = name
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() {
                c.to_ascii_lowercase()
            } else {
                '_'
            }
        })
        .collect();
    let trimmed = base.trim_matches('_');
    let stem = if trimmed.is_empty() {
        prefix.to_string()
    } else {
        format!("{prefix}_{trimmed}")
    };
    if !existing.iter().any(|e| e == &stem) {
        return stem;
    }
    let mut n = 2usize;
    loop {
        let cand = format!("{stem}_{n}");
        if !existing.iter().any(|e| e == &cand) {
            return cand;
        }
        n += 1;
    }
}

impl LibraryState {
    pub fn load() -> Self {
        Self::load_from(&library_file_path())
    }

    pub fn load_from(path: &Path) -> Self {
        let Ok(raw) = std::fs::read_to_string(path) else {
            return Self::default();
        };
        let Ok(mut state) = serde_json::from_str::<LibraryState>(&raw) else {
            return Self::default();
        };
        state.ensure_defaults_and_invariants();
        state
    }

    pub fn save(&self) -> Result<()> {
        self.save_to(&library_file_path())
    }

    pub fn save_to(&self, path: &Path) -> Result<()> {
        if let Some(parent) = path.parent() {
            std::fs::create_dir_all(parent)?;
        }
        let tmp = path.with_extension("json.tmp");
        let body = serde_json::to_string_pretty(self).context("Failed serializing library state")?;
        std::fs::write(&tmp, body)?;
        std::fs::rename(&tmp, path)?;
        Ok(())
    }

    /// Ensures all 3 default status lists exist and no `anilist_id` appears in >1 status list.
    pub fn ensure_defaults_and_invariants(&mut self) {
        for def in default_status_lists() {
            if !self.status_lists.iter().any(|l| l.id == def.id) {
                self.status_lists.push(def);
            }
        }
        self.dedupe_invariants_only();
    }

    /// Deduplicates items within status lists and collections without re-inserting missing default lists.
    pub fn dedupe_invariants_only(&mut self) {
        let mut seen = HashSet::new();
        for list in &mut self.status_lists {
            list.items.retain(|id| seen.insert(id.clone()));
        }
        for col in &mut self.collections {
            let mut col_seen = HashSet::new();
            col.items.retain(|id| col_seen.insert(id.clone()));
        }
    }

    pub fn upsert_anime(&mut self, anime: &AnimeSearchResult) {
        let al = extract_anilist_id(&anime.anime_id).to_string();
        if al.is_empty() {
            return;
        }
        let clean = anime.normalized_for_sync();
        match self.catalog.get_mut(&al) {
            Some(existing) => {
                if !clean.miruro_id.is_empty() {
                    existing.miruro_id = clean.miruro_id.clone();
                    existing.anime_id = clean.anime_id.clone();
                }
                if !clean.mal_id.is_empty() {
                    existing.mal_id = clean.mal_id.clone();
                }
                if !clean.title.trim().is_empty() {
                    existing.title = clean.title.clone();
                }
                if let Some(v) = clean.english_title {
                    existing.english_title = Some(v);
                }
                if let Some(v) = clean.romaji_title {
                    existing.romaji_title = Some(v);
                }
                if let Some(v) = clean.format {
                    existing.format = Some(v);
                }
                if let Some(v) = clean.cover_url {
                    existing.cover_url = Some(v);
                }
                if let Some(v) = clean.banner_url {
                    existing.banner_url = Some(v);
                }
                if clean.score.is_some() {
                    existing.score = clean.score;
                }
                if clean.total_episodes.is_some() {
                    existing.total_episodes = clean.total_episodes;
                }
                if clean.season_year.is_some() {
                    existing.season_year = clean.season_year;
                }
                if !clean.genres.is_empty() {
                    existing.genres = clean.genres.clone();
                }
                if let Some(v) = clean.description {
                    existing.description = Some(v);
                }
                if clean.media_kind != crate::models::MediaKind::Anime {
                    existing.media_kind = clean.media_kind;
                }
                if let Some(v) = clean.imdb_id {
                    existing.imdb_id = Some(v);
                }
                if let Some(v) = clean.tmdb_id {
                    existing.tmdb_id = Some(v);
                }
            }
            None => {
                let mut stored = clean;
                stored.anilist_id = al.clone();
                self.catalog.insert(al, stored);
            }
        }
    }

    pub fn get_anime(&self, anilist_id: &str) -> Option<&AnimeSearchResult> {
        let al = extract_anilist_id(anilist_id);
        self.catalog.get(al)
    }

    pub fn status_list_for(&self, anilist_id: &str) -> Option<&StatusList> {
        let al = extract_anilist_id(anilist_id);
        self.status_lists
            .iter()
            .find(|list| list.items.iter().any(|id| id == al))
    }

    /// Strict Mutual Exclusion: assigns `anilist_id` to `target_list_id` and removes it
    /// from EVERY other status list (default or custom).
    pub fn set_status_list(&mut self, anilist_id: &str, target_list_id: &str) -> Result<()> {
        let al = extract_anilist_id(anilist_id).to_string();
        if al.is_empty() {
            bail!("Invalid anime ID");
        }
        if !self.status_lists.iter().any(|l| l.id == target_list_id) {
            bail!("Status list '{target_list_id}' does not exist");
        }
        let now = unix_now().max(1);
        self.status_tombstones.remove(&al);
        for list in &mut self.status_lists {
            list.items.retain(|id| id != &al);
            list.item_updated_at.remove(&al);
            if list.id == target_list_id {
                list.items.insert(0, al.clone());
                list.item_updated_at.insert(al.clone(), now);
            }
        }
        Ok(())
    }

    pub fn clear_status_list(&mut self, anilist_id: &str) {
        let al = extract_anilist_id(anilist_id).to_string();
        if al.is_empty() {
            return;
        }
        let mut prev_ts = 0u64;
        for list in &mut self.status_lists {
            if let Some(ts) = list.item_updated_at.remove(&al) {
                prev_ts = prev_ts.max(ts);
            }
            prev_ts = prev_ts.max(list.updated_at);
            list.items.retain(|id| id != &al);
        }
        let now = unix_now().max(prev_ts.saturating_add(1)).max(1);
        self.status_tombstones.insert(al, now);
    }

    pub fn create_custom_status_list(&mut self, name: &str) -> Result<String> {
        let clean = name.trim();
        if clean.is_empty() {
            bail!("List name cannot be empty");
        }
        if self
            .status_lists
            .iter()
            .any(|l| l.name.eq_ignore_ascii_case(clean))
        {
            bail!("A status list named '{clean}' already exists");
        }
        let ids: Vec<String> = self.status_lists.iter().map(|l| l.id.clone()).collect();
        let id = slugify_id("custom", clean, &ids);
        let now = unix_now().max(1);
        self.deleted_list_ids.remove(&id);
        self.status_lists.push(StatusList {
            id: id.clone(),
            name: clean.to_string(),
            is_default: false,
            items: Vec::new(),
            updated_at: now,
            item_updated_at: BTreeMap::new(),
            visible_to_friends: true,
            privacy_updated_at: 0,
        });
        Ok(id)
    }

    pub fn rename_custom_status_list(&mut self, list_id: &str, new_name: &str) -> Result<()> {
        let clean = new_name.trim();
        if clean.is_empty() {
            bail!("List name cannot be empty");
        }
        if self
            .status_lists
            .iter()
            .any(|l| l.id != list_id && l.name.eq_ignore_ascii_case(clean))
        {
            bail!("Another status list named '{clean}' already exists");
        }
        let Some(list) = self.status_lists.iter_mut().find(|l| l.id == list_id) else {
            bail!("Status list not found");
        };
        if list.is_default {
            bail!("Default status lists cannot be renamed");
        }
        list.name = clean.to_string();
        list.updated_at = unix_now().max(1);
        Ok(())
    }

    pub fn delete_custom_status_list(&mut self, list_id: &str) -> Result<()> {
        let Some(pos) = self.status_lists.iter().position(|l| l.id == list_id) else {
            bail!("Status list not found");
        };
        if self.status_lists[pos].is_default {
            bail!("Default status lists cannot be deleted");
        }
        let now = unix_now().max(1);
        let removed = self.status_lists.remove(pos);
        for item in removed.items {
            self.status_tombstones.insert(item, now);
        }
        self.deleted_list_ids.insert(list_id.to_string(), now);
        Ok(())
    }

    pub fn is_dropped_status_list(list: &StatusList) -> bool {
        let id_l = list.id.trim().to_ascii_lowercase();
        let name_l = list.name.trim().to_lowercase();
        id_l == "dropped"
            || id_l.contains("dropped")
            || name_l.contains("dropped")
            || name_l.contains("متروك")
            || name_l.contains("محذوف")
    }

    pub fn is_plan_to_watch_status_list(list: &StatusList) -> bool {
        let id_norm = list.id.trim().to_ascii_lowercase();
        let name_norm = list.name.trim().to_lowercase();
        matches!(
            id_norm.as_str(),
            "plan_to_watch"
                | "planning"
                | "ptw"
                | "planned"
                | "plan-to-watch"
                | "plantowatch"
                | "want_to_watch"
                | "want-to-watch"
                | "wanttowatch"
        ) || matches!(
            name_norm.as_str(),
            "plan to watch"
                | "planning"
                | "ptw"
                | "planned"
                | "أنوي مشاهدته"
                | "أنوي مشاهدتها"
                | "سأشاهدها"
                | "سأشاهده"
                | "أريد مشاهدته"
                | "للمشاهدة لاحقاً"
                | "قائمة الانتظار"
        ) || name_norm.contains("plan to watch")
            || name_norm.contains("أنوي مشاهد")
            || name_norm.contains("سأشاهد")
    }

    pub fn is_watching_status_list(list: &StatusList) -> bool {
        let id_norm = list.id.trim().to_ascii_lowercase();
        let name_norm = list.name.trim().to_lowercase();
        id_norm == "watching"
            || name_norm == "watching"
            || name_norm.contains("أشاهدها")
            || name_norm.contains("أشاهده")
            || name_norm.contains("قيد المشاهدة")
    }

    pub fn dropped_anime_ids(&self) -> HashSet<String> {
        let mut out = HashSet::new();
        for list in &self.status_lists {
            if Self::is_dropped_status_list(list) {
                for id in &list.items {
                    let al = extract_anilist_id(id).trim().to_string();
                    if !al.is_empty() {
                        out.insert(al);
                    }
                }
            }
        }
        out
    }

    pub fn plan_to_watch_anime_ids(&self) -> HashSet<String> {
        let mut out = HashSet::new();
        for list in &self.status_lists {
            if Self::is_plan_to_watch_status_list(list) {
                for id in &list.items {
                    let al = extract_anilist_id(id).trim().to_string();
                    if !al.is_empty() {
                        out.insert(al);
                    }
                }
            }
        }
        out
    }

    /// Collects anime IDs to track for personal Latest Episodes strictly from active watching sources
    /// (`Watching` status list + active Continue Watching), explicitly excluding `Plan to Watch`,
    /// `Dropped`, `Completed`, and Movies/Series (`mv_`/`tv_`).
    pub fn tracked_latest_anime_ids_with_cw(&self, active_cw_ids: &[String]) -> Vec<String> {
        let dropped = self.dropped_anime_ids();
        let ptw = self.plan_to_watch_anime_ids();
        let completed: HashSet<String> = self
            .status_lists
            .iter()
            .filter(|l| l.id.trim().eq_ignore_ascii_case("completed"))
            .flat_map(|l| l.items.iter())
            .map(|id| extract_anilist_id(id).trim().to_string())
            .filter(|s| !s.is_empty())
            .collect();
        let mut seen = HashSet::new();
        let mut out = Vec::new();
        let is_eligible = |al: &str| -> bool {
            !al.is_empty()
                && !al.starts_with("mv_")
                && !al.starts_with("tv_")
                && !dropped.contains(al)
                && !ptw.contains(al)
                && !completed.contains(al)
        };
        for list in &self.status_lists {
            if !Self::is_watching_status_list(list) {
                continue;
            }
            for id in &list.items {
                let al = extract_anilist_id(id).trim().to_string();
                if is_eligible(&al) && seen.insert(al.clone()) {
                    out.push(al);
                }
            }
        }
        for raw in active_cw_ids {
            let al = extract_anilist_id(raw).trim().to_string();
            if is_eligible(&al) && seen.insert(al.clone()) {
                out.push(al);
            }
        }
        out
    }

    pub fn tracked_latest_anime_ids(&self) -> Vec<String> {
        self.tracked_latest_anime_ids_with_cw(&[])
    }

    pub fn watching_anime_ids(&self) -> Vec<String> {
        self.status_lists
            .iter()
            .find(|l| l.id == LIST_WATCHING)
            .map(|l| l.items.clone())
            .unwrap_or_default()
    }

    pub fn all_collection_anime_ids(&self) -> Vec<String> {
        let mut seen = HashSet::new();
        let mut out = Vec::new();
        for col in &self.collections {
            for id in &col.items {
                let al = extract_anilist_id(id).to_string();
                if !al.is_empty() && seen.insert(al.clone()) {
                    out.push(al);
                }
            }
        }
        out
    }

    pub fn is_in_collection(&self, anilist_id: &str, collection_id: &str) -> bool {
        let al = extract_anilist_id(anilist_id);
        self.collections
            .iter()
            .find(|c| c.id == collection_id)
            .is_some_and(|c| c.items.iter().any(|id| id == al))
    }

    pub fn collections_for(&self, anilist_id: &str) -> Vec<&AnimeCollection> {
        let al = extract_anilist_id(anilist_id);
        self.collections
            .iter()
            .filter(|c| c.items.iter().any(|id| id == al))
            .collect()
    }

    /// Flexible Collections: duplicates allowed across different Collections, and coexists
    /// independently with any Status List.
    pub fn toggle_collection_item(&mut self, anilist_id: &str, collection_id: &str) -> Result<bool> {
        let al = extract_anilist_id(anilist_id).to_string();
        if al.is_empty() {
            bail!("Invalid anime ID");
        }
        let Some(col) = self.collections.iter_mut().find(|c| c.id == collection_id) else {
            bail!("Collection '{collection_id}' does not exist");
        };
        let now = unix_now().max(1);
        if let Some(pos) = col.items.iter().position(|id| id == &al) {
            col.items.remove(pos);
            let prev_ts = col.item_updated_at.remove(&al).unwrap_or(0);
            let tomb_ts = now.max(prev_ts.saturating_add(1));
            self.collection_removals
                .entry(collection_id.to_string())
                .or_default()
                .insert(al, tomb_ts);
            Ok(false)
        } else {
            col.items.insert(0, al.clone());
            col.item_updated_at.insert(al.clone(), now);
            if let Some(rems) = self.collection_removals.get_mut(collection_id) {
                rems.remove(&al);
            }
            Ok(true)
        }
    }

    pub fn create_collection(&mut self, name: &str) -> Result<String> {
        let clean = name.trim();
        if clean.is_empty() {
            bail!("Collection name cannot be empty");
        }
        if self
            .collections
            .iter()
            .any(|c| c.name.eq_ignore_ascii_case(clean))
        {
            bail!("A collection named '{clean}' already exists");
        }
        let ids: Vec<String> = self.collections.iter().map(|c| c.id.clone()).collect();
        let id = slugify_id("col", clean, &ids);
        let now = unix_now().max(1);
        self.deleted_collection_ids.remove(&id);
        self.collections.push(AnimeCollection {
            id: id.clone(),
            name: clean.to_string(),
            items: Vec::new(),
            updated_at: now,
            item_updated_at: BTreeMap::new(),
            visible_to_friends: true,
            privacy_updated_at: 0,
        });
        Ok(id)
    }

    pub fn rename_collection(&mut self, collection_id: &str, new_name: &str) -> Result<()> {
        let clean = new_name.trim();
        if clean.is_empty() {
            bail!("Collection name cannot be empty");
        }
        if self
            .collections
            .iter()
            .any(|c| c.id != collection_id && c.name.eq_ignore_ascii_case(clean))
        {
            bail!("Another collection named '{clean}' already exists");
        }
        let Some(col) = self.collections.iter_mut().find(|c| c.id == collection_id) else {
            bail!("Collection not found");
        };
        col.name = clean.to_string();
        col.updated_at = unix_now().max(1);
        Ok(())
    }

    pub fn delete_collection(&mut self, collection_id: &str) -> Result<()> {
        let Some(pos) = self.collections.iter().position(|c| c.id == collection_id) else {
            bail!("Collection not found");
        };
        let removed = self.collections.remove(pos);
        let prev_ts = removed
            .updated_at
            .max(removed.item_updated_at.values().copied().max().unwrap_or(0));
        self.collection_removals.remove(collection_id);
        self.deleted_collection_ids.insert(
            collection_id.to_string(),
            unix_now().max(prev_ts.saturating_add(1)).max(1),
        );
        Ok(())
    }

    pub fn set_status_list_visible_to_friends(&mut self, list_id: &str, visible: bool) -> bool {
        let Some(list) = self.status_lists.iter_mut().find(|l| l.id == list_id) else {
            return false;
        };
        if list.visible_to_friends == visible {
            return false;
        }
        list.visible_to_friends = visible;
        list.privacy_updated_at = unix_now().max(list.privacy_updated_at.saturating_add(1)).max(1);
        true
    }

    pub fn set_collection_visible_to_friends(&mut self, col_id: &str, visible: bool) -> bool {
        let Some(col) = self.collections.iter_mut().find(|c| c.id == col_id) else {
            return false;
        };
        if col.visible_to_friends == visible {
            return false;
        }
        col.visible_to_friends = visible;
        col.privacy_updated_at = unix_now().max(col.privacy_updated_at.saturating_add(1)).max(1);
        true
    }

    pub fn set_all_visible_to_friends(&mut self, visible: bool) -> bool {
        let now = unix_now().max(1);
        let mut changed = false;
        for list in &mut self.status_lists {
            if list.visible_to_friends != visible {
                list.visible_to_friends = visible;
                list.privacy_updated_at = now.max(list.privacy_updated_at.saturating_add(1)).max(1);
                changed = true;
            }
        }
        for col in &mut self.collections {
            if col.visible_to_friends != visible {
                col.visible_to_friends = visible;
                col.privacy_updated_at = now.max(col.privacy_updated_at.saturating_add(1)).max(1);
                changed = true;
            }
        }
        changed
    }

    pub fn set_profile_locked(&mut self, locked: bool) -> bool {
        if self.profile_locked == locked {
            return false;
        }
        self.profile_locked = locked;
        self.profile_locked_updated_at = unix_now()
            .max(self.profile_locked_updated_at.saturating_add(1))
            .max(1);
        true
    }

    pub fn has_any_meaningful_data(&self) -> bool {
        self.status_lists
            .iter()
            .any(|l| !l.items.is_empty() || !l.is_default || !l.visible_to_friends || l.privacy_updated_at > 0)
            || self.collections.iter().any(|c| {
                !c.items.is_empty()
                    || !matches!(c.id.as_str(), "favorites" | "best_animation" | "peak_action")
                    || !c.visible_to_friends
                    || c.privacy_updated_at > 0
            })
            || self.profile_locked
            || self.profile_locked_updated_at > 0
            || !self.catalog.is_empty()
            || !self.status_tombstones.is_empty()
            || !self.deleted_list_ids.is_empty()
            || !self.collection_removals.is_empty()
            || !self.deleted_collection_ids.is_empty()
    }
}

/// Bidirectionally merges two `LibraryState` snapshots using per-item timestamps & tombstones,
/// preserving custom lists/collections, catalog metadata, and strict status-list mutual exclusion.
pub fn merge_libraries(local: &LibraryState, remote: &LibraryState) -> LibraryState {
    let mut merged = LibraryState::default();
    merged.version = local.version.max(remote.version).max(1);

    // 1. Union catalog metadata
    for anime in local.catalog.values() {
        merged.upsert_anime(anime);
    }
    for anime in remote.catalog.values() {
        merged.upsert_anime(anime);
    }

    // 2. Merge deletion maps
    for (id, &ts) in local
        .deleted_list_ids
        .iter()
        .chain(remote.deleted_list_ids.iter())
    {
        let entry = merged.deleted_list_ids.entry(id.clone()).or_insert(0);
        *entry = (*entry).max(ts);
    }
    for (id, &ts) in local
        .deleted_collection_ids
        .iter()
        .chain(remote.deleted_collection_ids.iter())
    {
        let entry = merged.deleted_collection_ids.entry(id.clone()).or_insert(0);
        *entry = (*entry).max(ts);
    }
    for (id, &ts) in local
        .status_tombstones
        .iter()
        .chain(remote.status_tombstones.iter())
    {
        let entry = merged.status_tombstones.entry(id.clone()).or_insert(0);
        *entry = (*entry).max(ts);
    }

    // 3. Collect surviving status list definitions
    let mut list_defs: BTreeMap<String, (usize, StatusList)> = BTreeMap::new();
    let mut order_seq = 0usize;
    for src in [&local.status_lists, &remote.status_lists] {
        for l in src {
            let del_ts = merged.deleted_list_ids.get(&l.id).copied().unwrap_or(0);
            let max_item_ts = l.item_updated_at.values().copied().max().unwrap_or(0);
            let alive_ts = l.updated_at.max(max_item_ts);
            if !l.is_default && del_ts > 0 && del_ts >= alive_ts {
                continue;
            }
            match list_defs.get_mut(&l.id) {
                Some((_, existing)) => {
                    if l.updated_at >= existing.updated_at {
                        existing.name = l.name.clone();
                        existing.updated_at = l.updated_at;
                    }
                    if l.privacy_updated_at >= existing.privacy_updated_at {
                        existing.visible_to_friends = l.visible_to_friends;
                        existing.privacy_updated_at = l.privacy_updated_at;
                    }
                }
                None => {
                    list_defs.insert(
                        l.id.clone(),
                        (
                            order_seq,
                            StatusList {
                                id: l.id.clone(),
                                name: l.name.clone(),
                                is_default: l.is_default,
                                items: Vec::new(),
                                updated_at: l.updated_at,
                                item_updated_at: BTreeMap::new(),
                                visible_to_friends: l.visible_to_friends,
                                privacy_updated_at: l.privacy_updated_at,
                            },
                        ),
                    );
                    order_seq += 1;
                }
            }
        }
    }

    // Ensure default lists always exist
    for def in default_status_lists() {
        if !list_defs.contains_key(&def.id) {
            list_defs.insert(def.id.clone(), (order_seq, def));
            order_seq += 1;
        }
    }

    // 4. Resolve winning status list for every anime ID (strict mutual exclusion)
    // Candidate tuple: (item_ts, is_remote, list_id, original_pos)
    let mut best_status: HashMap<String, (u64, bool, String, usize)> = HashMap::new();
    for (is_remote, src) in [(false, &local.status_lists), (true, &remote.status_lists)] {
        for l in src {
            if !list_defs.contains_key(&l.id) {
                continue;
            }
            for (pos, raw_id) in l.items.iter().enumerate() {
                let al = extract_anilist_id(raw_id).to_string();
                if al.is_empty() {
                    continue;
                }
                let ts = l.item_updated_at.get(&al).copied().unwrap_or(0);
                let replace = match best_status.get(&al) {
                    None => true,
                    Some((prev_ts, prev_remote, _, _)) => {
                        ts > *prev_ts || (ts == *prev_ts && is_remote && !*prev_remote)
                    }
                };
                if replace {
                    best_status.insert(al, (ts, is_remote, l.id.clone(), pos));
                }
            }
        }
    }

    let mut items_by_list: HashMap<String, Vec<(u64, usize, String)>> = HashMap::new();
    for (al, (ts, _, list_id, pos)) in best_status {
        let tomb_ts = merged.status_tombstones.get(&al).copied().unwrap_or(0);
        if tomb_ts > 0 && tomb_ts >= ts {
            continue;
        }
        merged.status_tombstones.remove(&al);
        items_by_list
            .entry(list_id)
            .or_default()
            .push((ts, pos, al));
    }

    let mut ordered_lists: Vec<(usize, StatusList)> = list_defs.into_values().collect();
    ordered_lists.sort_by_key(|(ord, _)| *ord);
    merged.status_lists = ordered_lists
        .into_iter()
        .map(|(_, mut l)| {
            if let Some(mut vec_items) = items_by_list.remove(&l.id) {
                vec_items.sort_by(|a, b| b.0.cmp(&a.0).then_with(|| a.1.cmp(&b.1)));
                for (ts, _, al) in vec_items {
                    if !l.items.contains(&al) {
                        l.items.push(al.clone());
                        if ts > 0 {
                            l.item_updated_at.insert(al, ts);
                        }
                    }
                }
            }
            l
        })
        .collect();

    // 5. Merge collection removals & collections
    for src_rem in [&local.collection_removals, &remote.collection_removals] {
        for (cid, map) in src_rem {
            let dest = merged.collection_removals.entry(cid.clone()).or_default();
            for (al, &ts) in map {
                let entry = dest.entry(al.clone()).or_insert(0);
                *entry = (*entry).max(ts);
            }
        }
    }

    let mut col_defs: BTreeMap<String, (usize, AnimeCollection, Vec<(u64, usize, String)>)> =
        BTreeMap::new();
    let mut col_seq = 0usize;
    for src in [&local.collections, &remote.collections] {
        for c in src {
            let del_ts = merged.deleted_collection_ids.get(&c.id).copied().unwrap_or(0);
            let max_item_ts = c.item_updated_at.values().copied().max().unwrap_or(0);
            let alive_ts = c.updated_at.max(max_item_ts);
            if del_ts > 0 && del_ts >= alive_ts {
                continue;
            }
            let entry = col_defs.entry(c.id.clone()).or_insert_with(|| {
                let seq = col_seq;
                col_seq += 1;
                (
                    seq,
                    AnimeCollection {
                        id: c.id.clone(),
                        name: c.name.clone(),
                        items: Vec::new(),
                        updated_at: c.updated_at,
                        item_updated_at: BTreeMap::new(),
                        visible_to_friends: c.visible_to_friends,
                        privacy_updated_at: c.privacy_updated_at,
                    },
                    Vec::new(),
                )
            });
            if c.updated_at >= entry.1.updated_at {
                entry.1.name = c.name.clone();
                entry.1.updated_at = c.updated_at;
            }
            if c.privacy_updated_at >= entry.1.privacy_updated_at {
                entry.1.visible_to_friends = c.visible_to_friends;
                entry.1.privacy_updated_at = c.privacy_updated_at;
            }
            for (pos, raw_id) in c.items.iter().enumerate() {
                let al = extract_anilist_id(raw_id).to_string();
                if al.is_empty() {
                    continue;
                }
                let ts = c.item_updated_at.get(&al).copied().unwrap_or(0);
                entry.2.push((ts, pos, al));
            }
        }
    }

    let mut ordered_cols: Vec<(usize, AnimeCollection)> = col_defs
        .into_iter()
        .map(|(cid, (seq, mut col, candidates))| {
            let mut best_by_id: HashMap<String, (u64, usize)> = HashMap::new();
            for (ts, pos, al) in candidates {
                let entry = best_by_id.entry(al).or_insert((ts, pos));
                if ts > entry.0 {
                    *entry = (ts, pos);
                }
            }
            let mut kept: Vec<(u64, usize, String)> = Vec::new();
            for (al, (ts, pos)) in best_by_id {
                let rem_ts = merged
                    .collection_removals
                    .get(&cid)
                    .and_then(|m| m.get(&al))
                    .copied()
                    .unwrap_or(0);
                if rem_ts > 0 && rem_ts >= ts {
                    continue;
                }
                if let Some(rems) = merged.collection_removals.get_mut(&cid) {
                    rems.remove(&al);
                }
                kept.push((ts, pos, al));
            }
            kept.sort_by(|a, b| b.0.cmp(&a.0).then_with(|| a.1.cmp(&b.1)));
            for (ts, _, al) in kept {
                col.items.push(al.clone());
                if ts > 0 {
                    col.item_updated_at.insert(al, ts);
                }
            }
            (seq, col)
        })
        .collect();
    ordered_cols.sort_by_key(|(seq, _)| *seq);
    merged.collections = ordered_cols.into_iter().map(|(_, c)| c).collect();

    let cutoff = unix_now().saturating_sub(2_592_000);
    merged.status_tombstones.retain(|_, &mut ts| ts >= cutoff);
    merged.deleted_list_ids.retain(|_, &mut ts| ts >= cutoff);
    merged.deleted_collection_ids.retain(|_, &mut ts| ts >= cutoff);
    for map in merged.collection_removals.values_mut() {
        map.retain(|_, &mut ts| ts >= cutoff);
    }
    merged.collection_removals.retain(|_, m| !m.is_empty());

    merged.profile_locked_updated_at = local
        .profile_locked_updated_at
        .max(remote.profile_locked_updated_at);
    merged.profile_locked = if remote.profile_locked_updated_at >= local.profile_locked_updated_at {
        remote.profile_locked
    } else {
        local.profile_locked
    };

    merged.ensure_defaults_and_invariants();
    merged
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn seeds_three_arabic_labeled_default_lists() {
        let lib = LibraryState::default();
        assert_eq!(lib.status_lists.len(), 3);
        assert_eq!(lib.status_lists[0].name, "Watching (أشاهدها)");
        assert_eq!(lib.status_lists[1].name, "Completed (شاهدتها)");
        assert_eq!(lib.status_lists[2].name, "Plan to Watch (سأشاهدها)");
    }

    #[test]
    fn enforces_strict_mutual_exclusion_across_default_and_custom_lists() {
        let mut lib = LibraryState::default();
        let custom_id = lib.create_custom_status_list("Rewatching").unwrap();

        lib.set_status_list("195604", LIST_PLAN_TO_WATCH).unwrap();
        assert_eq!(lib.status_list_for("195604").unwrap().id, LIST_PLAN_TO_WATCH);

        // Moving to Watching removes from Plan to Watch
        lib.set_status_list("195604", LIST_WATCHING).unwrap();
        assert_eq!(lib.status_list_for("195604").unwrap().id, LIST_WATCHING);
        assert!(!lib.status_lists.iter().find(|l| l.id == LIST_PLAN_TO_WATCH).unwrap().items.contains(&"195604".to_string()));

        // Moving to custom list removes from Watching
        lib.set_status_list("195604", &custom_id).unwrap();
        let memberships = lib
            .status_lists
            .iter()
            .filter(|l| l.items.contains(&"195604".to_string()))
            .count();
        assert_eq!(memberships, 1);
        assert_eq!(lib.status_list_for("195604").unwrap().id, custom_id);

        // Renaming and deleting custom list works, while default lists stay protected
        lib.rename_custom_status_list(&custom_id, "On Hold").unwrap();
        assert_eq!(lib.status_list_for("195604").unwrap().name, "On Hold");
        assert!(lib.delete_custom_status_list(LIST_WATCHING).is_err());
        lib.delete_custom_status_list(&custom_id).unwrap();
        assert!(lib.status_list_for("195604").is_none());
    }

    #[test]
    fn collections_allow_duplicates_and_coexist_with_status_lists() {
        let mut lib = LibraryState::default();
        let col_a = lib.create_collection("Peak Sakuga").unwrap();
        let col_b = lib.create_collection("Dark Fantasy").unwrap();

        lib.set_status_list("21", LIST_WATCHING).unwrap();
        assert!(lib.toggle_collection_item("21", &col_a).unwrap());
        assert!(lib.toggle_collection_item("21", &col_b).unwrap());

        // Exists in multiple collections AND still in Watching status list
        assert!(lib.is_in_collection("21", &col_a));
        assert!(lib.is_in_collection("21", &col_b));
        assert_eq!(lib.status_list_for("21").unwrap().id, LIST_WATCHING);

        // Removing from col_a leaves col_b and Watching untouched
        assert!(!lib.toggle_collection_item("21", &col_a).unwrap());
        assert!(!lib.is_in_collection("21", &col_a));
        assert!(lib.is_in_collection("21", &col_b));
        assert_eq!(lib.status_list_for("21").unwrap().id, LIST_WATCHING);
    }

    #[test]
    fn persists_library_json_round_trip() {
        let tmp = std::env::temp_dir().join(format!("e_ma_lib_test_{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&tmp);
        let path = tmp.join("library.json");

        let mut lib = LibraryState::default();
        lib.upsert_anime(&AnimeSearchResult {
            anime_id: "21:one-piece-100:21".to_string(),
            anilist_id: "21".to_string(),
            miruro_id: "one-piece-100".to_string(),
            mal_id: "21".to_string(),
            title: "One Piece".to_string(),
            english_title: Some("One Piece".to_string()),
            romaji_title: Some("One Piece".to_string()),
            format: Some("TV".to_string()),
            cover_url: Some("https://s4.anilist.co/file/anilistcdn/media/anime/cover/large/bx21.jpg".to_string()),
            banner_url: None,
            score: Some(88),
            total_episodes: None,
            season_year: Some(1999),
            genres: vec!["Action".to_string()],
            description: Some("Pirates".to_string()),
            media_kind: crate::models::MediaKind::Anime,
            imdb_id: None,
            tmdb_id: None,
        });
        lib.set_status_list("21", LIST_WATCHING).unwrap();
        let col_id = lib.create_collection("Long Running").unwrap();
        lib.toggle_collection_item("21", &col_id).unwrap();
        lib.save_to(&path).unwrap();

        let reloaded = LibraryState::load_from(&path);
        assert_eq!(reloaded.status_list_for("21").unwrap().id, LIST_WATCHING);
        assert!(reloaded.is_in_collection("21", &col_id));
        assert_eq!(
            reloaded.get_anime("21").unwrap().cover_url.as_deref(),
            Some("https://s4.anilist.co/file/anilistcdn/media/anime/cover/large/bx21.jpg")
        );

        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn merges_libraries_preserving_custom_lists_collections_and_tombstones() {
        let mut local = LibraryState::default();
        let custom_l = local.create_custom_status_list("Rewatching").unwrap();
        local.set_status_list("100", LIST_WATCHING).unwrap();
        local.set_status_list("200", &custom_l).unwrap();
        local.toggle_collection_item("100", "favorites").unwrap();

        let mut remote = LibraryState::default();
        // Remote has an older legacy item (ts=0) and a newer status change for 100
        remote.status_lists[1].items.push("300".to_string()); // Completed (legacy ts=0)
        remote.status_lists[1].items.push("100".to_string());
        remote.status_lists[1]
            .item_updated_at
            .insert("100".to_string(), unix_now() + 50);
        let col_remote = remote.create_collection("Peak Sakuga").unwrap();
        remote.toggle_collection_item("300", &col_remote).unwrap();

        let merged = merge_libraries(&local, &remote);
        assert_eq!(merged.status_list_for("100").unwrap().id, LIST_COMPLETED);
        assert_eq!(merged.status_list_for("200").unwrap().id, custom_l);
        assert_eq!(merged.status_list_for("300").unwrap().id, LIST_COMPLETED);
        assert!(merged.is_in_collection("100", "favorites"));
        assert!(merged.is_in_collection("300", &col_remote));

        // Removing 300 locally creates a tombstone that overrides legacy ts=0
        let mut local_removed = merged.clone();
        local_removed.clear_status_list("300");
        let after_rm = merge_libraries(&local_removed, &remote);
        assert!(after_rm.status_list_for("300").is_none());
    }

    #[test]
    fn deleted_default_collection_stays_deleted_across_merge() {
        let mut local = LibraryState::default();
        assert!(local.collections.iter().any(|c| c.id == "favorites"));
        local.delete_collection("favorites").unwrap();
        assert!(!local.collections.iter().any(|c| c.id == "favorites"));

        let remote = LibraryState::default();
        let merged = merge_libraries(&local, &remote);
        assert!(
            !merged.collections.iter().any(|c| c.id == "favorites"),
            "Deleted default collection must stay deleted after merge"
        );
    }

    #[test]
    fn android_catalog_schema_and_blank_strings_do_not_overwrite_desktop_metadata() {
        let android_json = serde_json::json!({
            "anime_id": "167152::",
            "anilist_id": "167152",
            "miruro_id": "",
            "mal_id": "",
            "title": "Solo Leveling",
            "english_title": "",
            "romaji_title": "",
            "format": "",
            "cover_url": null,
            "medium_cover_url": "https://example.com/med.jpg",
            "banner_url": null,
            "average_score": 87,
            "episodes_count": 12,
            "season_year": 2024,
            "genres": ["Action"],
            "description": "",
            "media_kind": "Anime",
            "imdb_id": null,
            "tmdb_id": null
        });
        let parsed: AnimeSearchResult = serde_json::from_value(android_json).unwrap();
        assert_eq!(parsed.score, Some(87));
        assert_eq!(parsed.total_episodes, Some(12));

        let mut desktop = LibraryState::default();
        desktop.upsert_anime(&AnimeSearchResult {
            anime_id: "167152:solo:52299".to_string(),
            anilist_id: "167152".to_string(),
            miruro_id: "solo".to_string(),
            mal_id: "52299".to_string(),
            title: "Solo Leveling".to_string(),
            english_title: Some("Solo Leveling".to_string()),
            romaji_title: Some("Ore dake Level Up na Ken".to_string()),
            format: Some("TV".to_string()),
            cover_url: Some("https://example.com/large.jpg".to_string()),
            banner_url: None,
            score: Some(87),
            total_episodes: Some(12),
            season_year: Some(2024),
            genres: vec!["Action".to_string()],
            description: Some("Hunters vs monsters".to_string()),
            media_kind: crate::models::MediaKind::Anime,
            imdb_id: None,
            tmdb_id: None,
        });
        desktop.upsert_anime(&parsed);
        let kept = desktop.get_anime("167152").unwrap();
        assert_eq!(kept.english_title.as_deref(), Some("Solo Leveling"));
        assert_eq!(kept.romaji_title.as_deref(), Some("Ore dake Level Up na Ken"));
        assert_eq!(kept.format.as_deref(), Some("TV"));
        assert_eq!(kept.description.as_deref(), Some("Hunters vs monsters"));
    }

    #[test]
    fn privacy_defaults_true_and_merges_independently_from_renames() {
        let legacy_raw = r#"{
            "version": 1,
            "status_lists": [{"id": "watching", "name": "Watching", "is_default": true, "items": []}],
            "collections": [{"id": "favorites", "name": "Favorites", "items": []}],
            "catalog": {}
        }"#;
        let legacy: LibraryState = serde_json::from_str(legacy_raw).unwrap();
        assert!(legacy.status_lists[0].visible_to_friends);
        assert_eq!(legacy.status_lists[0].privacy_updated_at, 0);
        assert!(legacy.collections[0].visible_to_friends);
        assert_eq!(legacy.collections[0].privacy_updated_at, 0);

        let mut local = LibraryState::default();
        let custom_id = local.create_custom_status_list("Rewatching").unwrap();
        // Local renames collection at newer updated_at, while remote hides it with newer privacy_updated_at
        local.rename_collection("favorites", "Top Favorites").unwrap();
        assert!(local.set_status_list_visible_to_friends(&custom_id, false));
        assert!(local.has_any_meaningful_data());

        let mut remote = LibraryState::default();
        remote.status_lists.push(StatusList {
            id: custom_id.clone(),
            name: "Rewatching".to_string(),
            is_default: false,
            items: Vec::new(),
            updated_at: 1,
            item_updated_at: BTreeMap::new(),
            visible_to_friends: true,
            privacy_updated_at: 1,
        });
        remote.collections[0].visible_to_friends = false;
        remote.collections[0].privacy_updated_at = unix_now() + 500;
        remote.collections[0].updated_at = 1;

        let mut merged = merge_libraries(&local, &remote);
        let merged_custom = merged.status_lists.iter().find(|l| l.id == custom_id).unwrap();
        assert!(!merged_custom.visible_to_friends);

        let merged_fav = merged.collections.iter().find(|c| c.id == "favorites").unwrap();
        assert_eq!(merged_fav.name, "Top Favorites");
        assert!(!merged_fav.visible_to_friends);

        assert!(merged.set_all_visible_to_friends(false));
        assert!(merged.status_lists.iter().all(|l| !l.visible_to_friends));
        assert!(merged.collections.iter().all(|c| !c.visible_to_friends));
    }

    #[test]
    fn profile_locked_defaults_false_and_merges_lww() {
        let mut local = LibraryState::default();
        assert!(!local.profile_locked);
        assert!(local.set_profile_locked(true));
        assert!(local.has_any_meaningful_data());
        local.profile_locked_updated_at = 100;

        let mut remote = LibraryState::default();
        remote.profile_locked = false;
        remote.profile_locked_updated_at = 200;

        let merged = merge_libraries(&local, &remote);
        assert!(!merged.profile_locked);
        assert_eq!(merged.profile_locked_updated_at, 200);
    }
}
