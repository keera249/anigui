use crate::miruro::extract_anilist_id;
use crate::models::{HistoryEntry, ResumeInfo};
use anyhow::{Result, bail};
use serde::{Deserialize, Serialize};
use std::collections::{HashMap, HashSet};
use std::path::{Path, PathBuf};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

const THIRTY_DAYS_SECS: u64 = 2_592_000;
const AUTO_HIDE_MIN_AGE_SECS: u64 = 15;

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct HiddenCwEntry {
    pub ep_no: String,
    pub history_timestamp: u64,
    #[serde(default)]
    pub hidden_at: u64,
}

impl HiddenCwEntry {
    pub fn effective_hidden_at(&self) -> u64 {
        self.hidden_at.max(self.history_timestamp)
    }
}

pub fn state_home_dir() -> PathBuf {
    crate::accounts::global_state_home_dir()
}

pub fn hist_dir() -> PathBuf {
    if let Some(env_dir) = std::env::var_os("ANI_CLI_HIST_DIR") {
        return PathBuf::from(env_dir);
    }
    if let Some(profile_id) = crate::accounts::active_profile_id() {
        return crate::accounts::profile_root_dir(&profile_id);
    }
    state_home_dir().join("ani-cli")
}

pub fn hist_file_path() -> PathBuf {
    hist_dir().join("ani-hsts")
}

pub fn cw_hidden_file_path() -> PathBuf {
    hist_dir().join("cw-hidden.json")
}

fn cw_hidden_path_for(histfile: &Path) -> PathBuf {
    histfile.with_file_name("cw-hidden.json")
}

pub fn resume_dir() -> PathBuf {
    if let Some(env_dir) = std::env::var_os("ANI_CLI_RESUME_DIR") {
        return PathBuf::from(env_dir);
    }
    if let Some(profile_id) = crate::accounts::active_profile_id() {
        return crate::accounts::profile_root_dir(&profile_id)
            .join("mpv")
            .join("resume");
    }
    state_home_dir().join("mpv").join("resume")
}

pub fn watch_later_dir() -> PathBuf {
    if let Some(profile_id) = crate::accounts::active_profile_id() {
        return crate::accounts::profile_root_dir(&profile_id)
            .join("mpv")
            .join("watch_later");
    }
    state_home_dir().join("mpv").join("watch_later")
}

pub fn parse_resume_saved_at(text: &str) -> u64 {
    for line in text.lines() {
        if let Some(v) = line.strip_prefix("saved_at=") {
            if let Ok(ts) = v.trim().parse::<u64>() {
                return ts;
            }
        }
    }
    0
}

pub fn parse_resume_pos(text: &str) -> f64 {
    for line in text.lines() {
        if let Some(v) = line.strip_prefix("pos=") {
            if let Ok(p) = v.trim().parse::<f64>() {
                return p;
            }
        }
    }
    0.0
}

pub fn parse_resume_trigger(text: &str) -> Option<String> {
    for line in text.lines() {
        if let Some(v) = line.strip_prefix("trigger=") {
            let trimmed = v.trim();
            if !trimmed.is_empty() {
                return Some(trimmed.to_string());
            }
        }
    }
    None
}

pub fn parse_resume_filename_key(filename: &str) -> Option<(String, String)> {
    let stem = filename.strip_suffix(".conf")?;
    let rest = stem.strip_prefix("al_")?;
    let (media_id, ep) = rest.split_once("_ep_")?;
    if media_id.is_empty() || ep.is_empty() {
        return None;
    }
    Some((media_id.to_string(), ep.to_string()))
}

pub fn parse_history_entries_raw(raw: &str) -> Vec<HistoryEntry> {
    let mut entries = Vec::new();
    for line in raw.lines() {
        if line.trim().is_empty() {
            continue;
        }
        let cols: Vec<&str> = line.split('\t').collect();
        if cols.len() < 3 || cols[0].trim().is_empty() {
            continue;
        }
        let ep_no = cols[0].trim().to_string();
        let anilist_id = extract_anilist_id(cols[1].trim()).to_string();
        if anilist_id.is_empty() {
            continue;
        }
        let title = cols[2].trim().to_string();
        let timestamp = cols
            .get(3)
            .and_then(|s| s.trim().parse::<u64>().ok())
            .unwrap_or(0);
        entries.push(HistoryEntry {
            ep_no,
            anilist_id,
            title,
            timestamp,
            resume: None,
        });
    }
    entries
}

pub fn format_history_entries_raw(entries: &[HistoryEntry]) -> String {
    if entries.is_empty() {
        return String::new();
    }
    let mut lines = Vec::with_capacity(entries.len());
    for e in entries {
        let al = extract_anilist_id(&e.anilist_id);
        let clean_title = e.title.replace(['\n', '\r', '\t'], " ");
        lines.push(format!("{}\tal:{al}\t{clean_title}\t{}", e.ep_no, e.timestamp));
    }
    format!("{}\n", lines.join("\n"))
}

pub fn unix_now() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or(Duration::ZERO)
        .as_secs()
}

pub fn read_resume_info_in(rdir: &Path, anilist_id: &str, ep_no: &str) -> Option<ResumeInfo> {
    let al = extract_anilist_id(anilist_id);
    let path = rdir.join(format!("al_{al}_ep_{ep_no}.conf"));
    let text = std::fs::read_to_string(path).ok()?;
    let mut pos_secs = 0.0;
    let mut duration_secs = 0.0;
    let mut saved_at = 0u64;
    let mut pos_str = String::new();

    for line in text.lines() {
        if let Some(v) = line.strip_prefix("pos=") {
            pos_secs = v.trim().parse::<f64>().unwrap_or(0.0);
        } else if let Some(v) = line.strip_prefix("duration=") {
            duration_secs = v.trim().parse::<f64>().unwrap_or(0.0);
        } else if let Some(v) = line.strip_prefix("saved_at=") {
            saved_at = v.trim().parse::<u64>().unwrap_or(0);
        } else if let Some(v) = line.strip_prefix("pos_str=") {
            pos_str = v.trim().to_string();
        }
    }

    if pos_str.is_empty() {
        return None;
    }

    let safe_pos = if pos_secs.is_finite() && pos_secs > 0.0 {
        pos_secs
    } else {
        0.0
    };
    let clean_pos_str = sanitize_resume_pos_str(&pos_str, safe_pos);

    Some(ResumeInfo {
        pos_secs: safe_pos,
        duration_secs: if duration_secs.is_finite() && duration_secs > 0.0 {
            duration_secs
        } else {
            0.0
        },
        saved_at,
        pos_str: clean_pos_str,
    })
}

fn sanitize_resume_pos_str(raw: &str, pos_secs: f64) -> String {
    let trimmed = raw.trim();
    let valid_parts: Vec<&str> = trimmed.split(':').collect();
    let is_valid = (valid_parts.len() == 2 || valid_parts.len() == 3)
        && !valid_parts[0].is_empty()
        && valid_parts[0].bytes().all(|b| b.is_ascii_digit())
        && valid_parts[1..]
            .iter()
            .all(|p| p.len() == 2 && p.bytes().all(|b| b.is_ascii_digit()));
    if is_valid {
        return trimmed.to_string();
    }
    if pos_secs.is_finite() && pos_secs > 0.0 {
        let total = pos_secs.floor() as u64;
        let h = total / 3600;
        let m = (total % 3600) / 60;
        let s = total % 60;
        if h > 0 {
            format!("{h}:{m:02}:{s:02}")
        } else {
            format!("{m:02}:{s:02}")
        }
    } else {
        String::new()
    }
}

/// Replicates `prune_old_state` from edited `ani-cli` (lines 424–458).
pub fn prune_old_state() -> Result<()> {
    prune_old_state_at(&hist_file_path(), &resume_dir(), &watch_later_dir())
}

pub fn prune_old_state_at(histfile: &Path, rdir: &Path, watch_later: &Path) -> Result<()> {
    if let Some(parent) = histfile.parent() {
        std::fs::create_dir_all(parent)?;
    }
    std::fs::create_dir_all(rdir)?;

    let now_sys = SystemTime::now();
    let thirty_days = Duration::from_secs(THIRTY_DAYS_SECS);

    for dir in [rdir, watch_later] {
        if let Ok(entries) = std::fs::read_dir(dir) {
            for entry in entries.flatten() {
                if let Ok(meta) = entry.metadata() {
                    if meta.is_file() {
                        if let Ok(modified) = meta.modified() {
                            if now_sys.duration_since(modified).unwrap_or_default() > thirty_days {
                                let _ = std::fs::remove_file(entry.path());
                            }
                        }
                    }
                }
            }
        }
    }

    if !histfile.exists() {
        return Ok(());
    }

    let hidden_path = cw_hidden_path_for(histfile);

    if let Ok(meta) = histfile.metadata() {
        if meta.len() == 0 {
            if hidden_path.exists() {
                let cutoff = unix_now().saturating_sub(THIRTY_DAYS_SECS);
                let mut hidden = load_cw_hidden_from(&hidden_path);
                let before = hidden.len();
                hidden.retain(|_, entry| entry.effective_hidden_at() >= cutoff);
                if hidden.len() != before {
                    let _ = save_cw_hidden_to(&hidden_path, &hidden);
                }
            }
            return Ok(());
        }
        if let Ok(modified) = meta.modified() {
            if now_sys.duration_since(modified).unwrap_or_default() > thirty_days {
                std::fs::write(histfile, "")?;
                if hidden_path.exists() {
                    let _ = save_cw_hidden_to(&hidden_path, &HashMap::new());
                }
                return Ok(());
            }
        }
    }

    let now = unix_now();
    let cutoff = now.saturating_sub(THIRTY_DAYS_SECS);
    let raw = std::fs::read_to_string(histfile).unwrap_or_default();
    let mut changed = false;
    let mut kept_lines = Vec::new();
    let mut kept_ids = HashSet::new();

    for line in raw.lines() {
        if line.trim().is_empty() {
            continue;
        }
        let cols: Vec<&str> = line.split('\t').collect();
        if cols.len() < 3 || cols[0].trim().is_empty() {
            continue;
        }
        let ep = cols[0].trim();
        let al_clean = extract_anilist_id(cols[1].trim());
        let title = cols[2].trim();
        let ts_raw = cols.get(3).copied().unwrap_or("").trim();

        let ts = match ts_raw.parse::<u64>() {
            Ok(val) if !ts_raw.is_empty() => {
                if val < cutoff {
                    remove_resume_files_for_anime(rdir, al_clean);
                    changed = true;
                    continue;
                }
                val
            }
            _ => {
                changed = true;
                now
            }
        };

        let normalized = format!("{ep}\tal:{al_clean}\t{title}\t{ts}");
        if normalized != line {
            changed = true;
        }
        kept_ids.insert(al_clean.to_string());
        kept_lines.push(normalized);
    }

    if changed {
        let prune_tmp = histfile.with_extension("prune");
        let body = if kept_lines.is_empty() {
            String::new()
        } else {
            format!("{}\n", kept_lines.join("\n"))
        };
        std::fs::write(&prune_tmp, body)?;
        std::fs::rename(&prune_tmp, histfile)?;
    }

    if hidden_path.exists() {
        let mut hidden = load_cw_hidden_from(&hidden_path);
        let before = hidden.len();
        hidden.retain(|id, entry| kept_ids.contains(id) || entry.effective_hidden_at() >= cutoff);
        if hidden.len() != before {
            let _ = save_cw_hidden_to(&hidden_path, &hidden);
        }
    }

    Ok(())
}

pub fn resume_filenames_for_anime(rdir: &Path, al_clean: &str) -> Vec<String> {
    let prefix = format!("al_{al_clean}_ep_");
    let mut out = Vec::new();
    if let Ok(entries) = std::fs::read_dir(rdir) {
        for entry in entries.flatten() {
            if let Some(name) = entry.file_name().to_str() {
                if name.starts_with(&prefix) && name.ends_with(".conf") {
                    out.push(name.to_string());
                }
            }
        }
    }
    out
}

pub fn latest_resume_saved_at_for_anime(rdir: &Path, al_clean: &str) -> u64 {
    let prefix = format!("al_{al_clean}_ep_");
    let mut max_ts = 0u64;
    if let Ok(entries) = std::fs::read_dir(rdir) {
        for entry in entries.flatten() {
            let path = entry.path();
            if let Some(name) = entry.file_name().to_str() {
                if name.starts_with(&prefix) && name.ends_with(".conf") {
                    let parsed = std::fs::read_to_string(&path)
                        .ok()
                        .map(|t| parse_resume_saved_at(&t))
                        .unwrap_or(0);
                    let mtime = entry
                        .metadata()
                        .and_then(|m| m.modified())
                        .ok()
                        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
                        .map(|d| d.as_secs())
                        .unwrap_or(0);
                    max_ts = max_ts.max(parsed).max(mtime);
                }
            }
        }
    }
    max_ts
}

pub fn remove_resume_file_for_episode(anilist_id: &str, ep_no: &str) -> Option<String> {
    remove_resume_file_for_episode_in(&resume_dir(), anilist_id, ep_no)
}

pub fn remove_resume_file_for_episode_in(rdir: &Path, anilist_id: &str, ep_no: &str) -> Option<String> {
    let al = extract_anilist_id(anilist_id);
    if al.is_empty() || ep_no.trim().is_empty() {
        return None;
    }
    let fname = format!("al_{al}_ep_{}.conf", ep_no.trim());
    let path = rdir.join(&fname);
    if path.is_file() {
        let _ = std::fs::remove_file(&path);
        return Some(fname);
    }
    None
}

pub fn load_all_resumes_by_anime() -> HashMap<String, HashMap<String, ResumeInfo>> {
    load_all_resumes_by_anime_in(&resume_dir())
}

pub fn load_all_resumes_by_anime_in(rdir: &Path) -> HashMap<String, HashMap<String, ResumeInfo>> {
    let mut out: HashMap<String, HashMap<String, ResumeInfo>> = HashMap::new();
    let Ok(entries) = std::fs::read_dir(rdir) else {
        return out;
    };
    for entry in entries.flatten() {
        let Some(name) = entry.file_name().to_str().map(str::to_string) else {
            continue;
        };
        let Some((media_id, ep_no)) = parse_resume_filename_key(&name) else {
            continue;
        };
        let clean_al = extract_anilist_id(&media_id).to_string();
        if clean_al.is_empty() || ep_no.trim().is_empty() {
            continue;
        }
        if let Some(info) = read_resume_info_in(rdir, &clean_al, &ep_no) {
            out.entry(clean_al).or_default().insert(ep_no, info);
        }
    }
    out
}

fn remove_resume_files_for_anime(rdir: &Path, al_clean: &str) {
    let prefix = format!("al_{al_clean}_ep_");
    if let Ok(entries) = std::fs::read_dir(rdir) {
        for entry in entries.flatten() {
            if let Some(name) = entry.file_name().to_str() {
                if name.starts_with(&prefix) && name.ends_with(".conf") {
                    let _ = std::fs::remove_file(entry.path());
                }
            }
        }
    }
}

/// Loads watch history in reverse chronological order (most recent first, matching
/// edited `ani-cli` line 772 `awk '{a[NR]=$0} END{for(i=NR;i>=1;i--) print a[i]}'`).
pub fn load_history() -> Vec<HistoryEntry> {
    load_history_from(&hist_file_path(), &resume_dir())
}

pub fn load_history_from(histfile: &Path, rdir: &Path) -> Vec<HistoryEntry> {
    let Ok(raw) = std::fs::read_to_string(histfile) else {
        return Vec::new();
    };

    let mut entries = Vec::new();
    for line in raw.lines().rev() {
        if line.trim().is_empty() {
            continue;
        }
        let cols: Vec<&str> = line.split('\t').collect();
        if cols.len() < 3 || cols[0].trim().is_empty() {
            continue;
        }
        let ep_no = cols[0].trim().to_string();
        let anilist_id = extract_anilist_id(cols[1].trim()).to_string();
        let title = cols[2].trim().to_string();
        let timestamp = cols
            .get(3)
            .and_then(|s| s.trim().parse::<u64>().ok())
            .unwrap_or(0);
        let resume = read_resume_info_in(rdir, &anilist_id, &ep_no);

        entries.push(HistoryEntry {
            ep_no,
            anilist_id,
            title,
            timestamp,
            resume,
        });
    }
    entries
}

/// Replicates `update_history` from edited `ani-cli` (lines 481–494).
pub fn update_history(anime_id: &str, ep_no: &str, anime_title: &str) -> Result<()> {
    update_history_at(&hist_file_path(), anime_id, ep_no, anime_title)
}

pub fn update_history_at(
    histfile: &Path,
    anime_id: &str,
    ep_no: &str,
    anime_title: &str,
) -> Result<()> {
    let _guard = crate::accounts::profile_disk_lock()
        .lock()
        .unwrap_or_else(|e| e.into_inner());
    if let Some(parent) = histfile.parent() {
        std::fs::create_dir_all(parent)?;
    }
    let al = extract_anilist_id(anime_id);
    let hidden_path = cw_hidden_path_for(histfile);
    let prev_hidden_ts = if hidden_path.exists() {
        load_cw_hidden_from(&hidden_path)
            .get(al)
            .map(HiddenCwEntry::effective_hidden_at)
            .unwrap_or(0)
    } else {
        0
    };
    let now = unix_now().max(prev_hidden_ts.saturating_add(1));
    let clean_title = anime_title.replace(['\n', '\r', '\t'], " ");

    let existing = std::fs::read_to_string(histfile).unwrap_or_default();
    let mut out_lines = Vec::new();
    for line in existing.lines() {
        if line.trim().is_empty() {
            continue;
        }
        let cols: Vec<&str> = line.split('\t').collect();
        if cols.len() < 3 || cols[0].trim().is_empty() {
            continue;
        }
        let e = cols[0].trim();
        let i = extract_anilist_id(cols[1].trim());
        if i == al {
            continue;
        }
        let t = cols[2].trim();
        let ts = cols
            .get(3)
            .map(|s| s.trim())
            .filter(|s| !s.is_empty())
            .map(String::from)
            .unwrap_or_else(|| now.to_string());
        out_lines.push(format!("{e}\tal:{i}\t{t}\t{ts}"));
    }
    out_lines.push(format!("{ep_no}\tal:{al}\t{clean_title}\t{now}"));

    let tmp = histfile.with_extension("new");
    std::fs::write(&tmp, format!("{}\n", out_lines.join("\n")))?;
    std::fs::rename(&tmp, histfile)?;

    // Playing any episode makes the anime active in Continue Watching again.
    if hidden_path.exists() {
        let mut hidden = load_cw_hidden_from(&hidden_path);
        if hidden.remove(al).is_some() {
            let _ = save_cw_hidden_to(&hidden_path, &hidden);
        }
    }
    if let Some(root) = histfile.parent() {
        crate::accounts::clear_cw_deletion_tombstone_in_locked(root, al, now);
    }
    Ok(())
}

pub fn load_cw_hidden() -> HashMap<String, HiddenCwEntry> {
    load_cw_hidden_from(&cw_hidden_file_path())
}

pub fn load_cw_hidden_from(path: &Path) -> HashMap<String, HiddenCwEntry> {
    let Ok(raw) = std::fs::read_to_string(path) else {
        return HashMap::new();
    };
    serde_json::from_str::<HashMap<String, HiddenCwEntry>>(&raw).unwrap_or_default()
}

pub fn save_cw_hidden_to(path: &Path, map: &HashMap<String, HiddenCwEntry>) -> Result<()> {
    if let Some(parent) = path.parent() {
        std::fs::create_dir_all(parent)?;
    }
    let tmp = path.with_extension("json.tmp");
    let sorted: std::collections::BTreeMap<&String, &HiddenCwEntry> = map.iter().collect();
    let body = serde_json::to_string_pretty(&sorted)?;
    std::fs::write(&tmp, body)?;
    std::fs::rename(&tmp, path)?;
    Ok(())
}

/// Hides an anime from the frontend Continue Watching row while keeping `ani-hsts`
/// intact for backend Latest Episodes tracking.
pub fn hide_cw_entry(
    anilist_id: &str,
    ep_no: &str,
    history_timestamp: u64,
    clear_resume: bool,
) -> Result<()> {
    hide_cw_entry_at(
        &cw_hidden_file_path(),
        &resume_dir(),
        anilist_id,
        ep_no,
        history_timestamp,
        clear_resume,
    )
}

pub fn hide_cw_entry_at(
    hidden_path: &Path,
    rdir: &Path,
    anilist_id: &str,
    ep_no: &str,
    history_timestamp: u64,
    clear_resume: bool,
) -> Result<()> {
    let al = extract_anilist_id(anilist_id).to_string();
    if !al.is_empty() {
        let _guard = crate::accounts::profile_disk_lock()
            .lock()
            .unwrap_or_else(|e| e.into_inner());
        let max_resume_ts = latest_resume_saved_at_for_anime(rdir, &al);
        let deleted_at = unix_now().max(history_timestamp).max(max_resume_ts).max(1);
        let deleted_confs = if clear_resume {
            resume_filenames_for_anime(rdir, &al)
        } else {
            Vec::new()
        };
        let mut hidden = load_cw_hidden_from(hidden_path);
        let prev_eff = hidden
            .get(&al)
            .map(HiddenCwEntry::effective_hidden_at)
            .unwrap_or(0);
        let eff_ts = deleted_at.max(prev_eff);
        hidden.insert(
            al.clone(),
            HiddenCwEntry {
                ep_no: ep_no.to_string(),
                history_timestamp: eff_ts,
                hidden_at: eff_ts,
            },
        );
        save_cw_hidden_to(hidden_path, &hidden)?;
        if clear_resume {
            remove_resume_files_for_anime(rdir, &al);
        }
        if let Some(root) = hidden_path.parent() {
            crate::accounts::record_cw_deletion_tombstones_in_locked(
                root,
                &al,
                &deleted_confs,
                eff_ts,
            );
        }
    }
    Ok(())
}

/// Hides all current entries from the frontend Continue Watching row and clears their
/// saved `mpv` resume files while preserving `ani-hsts` for Latest Episodes news.
pub fn hide_all_cw_entries(entries: &[HistoryEntry]) -> Result<()> {
    hide_all_cw_entries_at(&cw_hidden_file_path(), &resume_dir(), entries)
}

pub fn hide_all_cw_entries_at(
    hidden_path: &Path,
    rdir: &Path,
    entries: &[HistoryEntry],
) -> Result<()> {
    let _guard = crate::accounts::profile_disk_lock()
        .lock()
        .unwrap_or_else(|e| e.into_inner());
    let mut hidden = load_cw_hidden_from(hidden_path);
    let now = unix_now().max(1);
    let mut tombstone_batch: Vec<(String, Vec<String>, u64)> = Vec::new();
    for entry in entries {
        let al = extract_anilist_id(&entry.anilist_id).to_string();
        if !al.is_empty() {
            let max_resume_ts = latest_resume_saved_at_for_anime(rdir, &al);
            let prev_eff = hidden
                .get(&al)
                .map(HiddenCwEntry::effective_hidden_at)
                .unwrap_or(0);
            let eff_ts = now.max(entry.timestamp).max(max_resume_ts).max(prev_eff);
            let deleted_confs = resume_filenames_for_anime(rdir, &al);
            hidden.insert(
                al.clone(),
                HiddenCwEntry {
                    ep_no: entry.ep_no.clone(),
                    history_timestamp: eff_ts,
                    hidden_at: eff_ts,
                },
            );
            remove_resume_files_for_anime(rdir, &al);
            tombstone_batch.push((al, deleted_confs, eff_ts));
        }
    }
    save_cw_hidden_to(hidden_path, &hidden)?;
    if let Some(root) = hidden_path.parent() {
        for (al, confs, ts) in tombstone_batch {
            crate::accounts::record_cw_deletion_tombstones_in_locked(root, &al, &confs, ts);
        }
    }
    Ok(())
}

pub fn is_entry_hidden_from_cw(
    entry: &HistoryEntry,
    hidden: &HashMap<String, HiddenCwEntry>,
) -> bool {
    let al = extract_anilist_id(&entry.anilist_id);
    let Some(h) = hidden.get(al) else {
        return false;
    };
    let cut = h.effective_hidden_at();
    if let Some(ref resume) = entry.resume {
        return resume.saved_at <= cut;
    }
    entry.timestamp <= cut
}

pub fn should_auto_hide_finished_entry(
    entry: &HistoryEntry,
    episodes: &[String],
    now_unix: u64,
    is_playing: bool,
) -> bool {
    if entry.resume.is_some() || is_playing || episodes.is_empty() {
        return false;
    }
    if now_unix.saturating_sub(entry.timestamp) < AUTO_HIDE_MIN_AGE_SECS {
        return false;
    }
    episodes.iter().any(|e| e == &entry.ep_no)
        && next_episode_after(episodes, &entry.ep_no).is_none()
}

/// Removes a single anime entry from `ani-hsts` and deletes its `mpv` resume state files.
#[allow(dead_code)]
pub fn remove_history_entry(anilist_id: &str) -> Result<()> {
    remove_history_entry_at(&hist_file_path(), &resume_dir(), anilist_id)
}

#[allow(dead_code)]
pub fn remove_history_entry_at(histfile: &Path, rdir: &Path, anilist_id: &str) -> Result<()> {
    let al = extract_anilist_id(anilist_id);
    if histfile.exists() {
        let existing = std::fs::read_to_string(histfile).unwrap_or_default();
        let kept: Vec<&str> = existing
            .lines()
            .filter(|line| {
                if line.trim().is_empty() {
                    return false;
                }
                let cols: Vec<&str> = line.split('\t').collect();
                if cols.len() < 3 {
                    return true;
                }
                extract_anilist_id(cols[1].trim()) != al
            })
            .collect();
        let tmp = histfile.with_extension("rm");
        let body = if kept.is_empty() {
            String::new()
        } else {
            format!("{}\n", kept.join("\n"))
        };
        std::fs::write(&tmp, body)?;
        std::fs::rename(&tmp, histfile)?;
    }
    remove_resume_files_for_anime(rdir, al);
    Ok(())
}

/// Replicates `-D / --delete` from edited `ani-cli` (lines 697–700).
pub fn clear_all_history() -> Result<()> {
    let _guard = crate::accounts::profile_disk_lock()
        .lock()
        .unwrap_or_else(|e| e.into_inner());
    let hf = hist_file_path();
    let existing_entries = parse_history_entries_raw(&std::fs::read_to_string(&hf).unwrap_or_default());
    let mut al_ids: Vec<String> = Vec::new();
    let mut max_ts = unix_now().max(1);
    for e in existing_entries {
        max_ts = max_ts.max(e.timestamp);
        if !e.anilist_id.is_empty() {
            al_ids.push(e.anilist_id);
        }
    }
    if let Some(parent) = hf.parent() {
        std::fs::create_dir_all(parent)?;
    }
    std::fs::write(&hf, "")?;
    let hidden_path = cw_hidden_file_path();
    if hidden_path.exists() {
        let _ = std::fs::remove_file(&hidden_path);
    }
    let rdir = resume_dir();
    let mut conf_names = Vec::new();
    if let Ok(entries) = std::fs::read_dir(&rdir) {
        for entry in entries.flatten() {
            if entry
                .path()
                .extension()
                .is_some_and(|ext| ext == "conf")
            {
                if let Some(name) = entry.file_name().to_str() {
                    conf_names.push(name.to_string());
                }
                if let Ok(text) = std::fs::read_to_string(entry.path()) {
                    max_ts = max_ts.max(parse_resume_saved_at(&text));
                }
                let _ = std::fs::remove_file(entry.path());
            }
        }
    }
    if let Some(root) = hf.parent() {
        crate::accounts::record_history_clear_tombstones_in_locked(
            root,
            &al_ids,
            &conf_names,
            max_ts,
        );
    }
    Ok(())
}

pub fn next_episode_after(ep_list: &[String], current_ep: &str) -> Option<String> {
    let pos = ep_list.iter().position(|e| e == current_ep)?;
    ep_list.get(pos + 1).cloned()
}

pub fn prev_episode_before(ep_list: &[String], current_ep: &str) -> Option<String> {
    let pos = ep_list.iter().position(|e| e == current_ep)?;
    if pos == 0 {
        None
    } else {
        ep_list.get(pos - 1).cloned()
    }
}

/// Replicates `play()` episode / range specification (`5`, `-1`, `0`, `5-8`, `0-3`, `5 6`).
pub fn resolve_episode_selection(spec: &str, ep_list: &[String]) -> Result<Vec<String>> {
    if ep_list.is_empty() {
        bail!("Episode list is empty");
    }
    let trimmed = spec.trim();
    if trimmed.is_empty() {
        bail!("No episode specified");
    }
    if trimmed == "-1" {
        return Ok(vec![ep_list.last().unwrap().clone()]);
    }
    if trimmed == "0" {
        return Ok(vec![ep_list.first().unwrap().clone()]);
    }

    if let Some((raw_start, raw_end)) = trimmed.split_once('-') {
        if !raw_start.trim().is_empty() && !raw_end.trim().is_empty() {
            let s_tok = raw_start.trim();
            let e_tok = raw_end.trim();
            let start_ep = if s_tok == "0" {
                ep_list.first().unwrap().as_str()
            } else {
                s_tok
            };
            let end_ep = if e_tok == "-1" {
                ep_list.last().unwrap().as_str()
            } else {
                e_tok
            };
            let Some(s_idx) = ep_list.iter().position(|e| e == start_ep) else {
                bail!("Invalid range: start episode '{start_ep}' not found!");
            };
            let Some(e_idx) = ep_list.iter().position(|e| e == end_ep) else {
                bail!("Invalid range: episode '{end_ep}' not found!");
            };
            if s_idx > e_idx {
                bail!("Invalid range: '{start_ep}' comes after '{end_ep}'!");
            }
            return Ok(ep_list[s_idx..=e_idx].to_vec());
        }
    }

    let tokens: Vec<&str> = trimmed
        .split(|c: char| c.is_whitespace() || c == ',')
        .filter(|t| !t.is_empty())
        .collect();
    if tokens.len() > 1 {
        let mut selected = Vec::new();
        for tok in tokens {
            if !ep_list.iter().any(|e| e == tok) {
                bail!("Invalid episode '{tok}'!");
            }
            selected.push(tok.to_string());
        }
        return Ok(selected);
    }

    if ep_list.iter().any(|e| e == trimmed) {
        Ok(vec![trimmed.to_string()])
    } else {
        bail!("Invalid episode '{trimmed}'!")
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn resolves_episode_ranges_and_special_tokens() {
        let eps = vec![
            "1".to_string(),
            "2".to_string(),
            "3".to_string(),
            "4".to_string(),
        ];
        assert_eq!(resolve_episode_selection("-1", &eps).unwrap(), vec!["4"]);
        assert_eq!(
            resolve_episode_selection("2-4", &eps).unwrap(),
            vec!["2", "3", "4"]
        );
        assert_eq!(
            resolve_episode_selection("0--1", &eps).unwrap(),
            vec!["1", "2", "3", "4"]
        );
        assert_eq!(
            resolve_episode_selection("1 3", &eps).unwrap(),
            vec!["1", "3"]
        );
    }

    #[test]
    fn updates_and_loads_history_reverse_chronological() {
        let tmp = std::env::temp_dir().join(format!("e_ma_hist_test_{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&tmp);
        std::fs::create_dir_all(&tmp).unwrap();
        let hf = tmp.join("ani-hsts");
        let rdir = tmp.join("resume");
        std::fs::create_dir_all(&rdir).unwrap();

        update_history_at(&hf, "195604:black-clover:123", "9", "Black Clover Season 2").unwrap();
        std::fs::write(
            rdir.join("al_195604_ep_9.conf"),
            "pos=696.49\nduration=1429.94\nsaved_at=1795799431\npos_str=11:36\n",
        )
        .unwrap();
        update_history_at(&hf, "167152:sentenced:456", "2", "Sentenced to Be a Hero").unwrap();

        let loaded = load_history_from(&hf, &rdir);
        assert_eq!(loaded.len(), 2);
        assert_eq!(loaded[0].title, "Sentenced to Be a Hero");
        assert!(!loaded[0].is_resume());
        assert_eq!(loaded[1].title, "Black Clover Season 2");
        assert!(loaded[1].is_resume());
        assert_eq!(loaded[1].resume.as_ref().unwrap().pos_str, "11:36");

        remove_history_entry_at(&hf, &rdir, "195604").unwrap();
        let after_rm = load_history_from(&hf, &rdir);
        assert_eq!(after_rm.len(), 1);
        assert_eq!(after_rm[0].anilist_id, "167152");
        assert!(!rdir.join("al_195604_ep_9.conf").exists());

        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn auto_hides_only_when_finished_and_no_next_episode() {
        let eps: Vec<String> = (1..=8).map(|n| n.to_string()).collect();
        let now = 1_800_000_000u64;

        let mid_last_ep = HistoryEntry {
            ep_no: "8".to_string(),
            anilist_id: "195571".to_string(),
            title: "The Vermilion Mask".to_string(),
            timestamp: now - 600,
            resume: Some(ResumeInfo {
                pos_secs: 300.0,
                duration_secs: 1420.0,
                saved_at: now - 10,
                pos_str: "05:00".to_string(),
            }),
        };
        assert!(!should_auto_hide_finished_entry(&mid_last_ep, &eps, now, false));

        let finished_with_next = HistoryEntry {
            ep_no: "7".to_string(),
            anilist_id: "195571".to_string(),
            title: "The Vermilion Mask".to_string(),
            timestamp: now - 600,
            resume: None,
        };
        assert!(!should_auto_hide_finished_entry(
            &finished_with_next,
            &eps,
            now,
            false
        ));

        let just_started_last_ep = HistoryEntry {
            ep_no: "8".to_string(),
            anilist_id: "195571".to_string(),
            title: "The Vermilion Mask".to_string(),
            timestamp: now - 5,
            resume: None,
        };
        assert!(!should_auto_hide_finished_entry(
            &just_started_last_ep,
            &eps,
            now,
            false
        ));

        let finished_last_ep = HistoryEntry {
            ep_no: "8".to_string(),
            anilist_id: "195571".to_string(),
            title: "The Vermilion Mask".to_string(),
            timestamp: now - 60,
            resume: None,
        };
        assert!(!should_auto_hide_finished_entry(
            &finished_last_ep,
            &eps,
            now,
            true
        ));
        assert!(should_auto_hide_finished_entry(
            &finished_last_ep,
            &eps,
            now,
            false
        ));
    }

    #[test]
    fn hide_cw_preserves_backend_history_and_unhides_on_new_play() {
        let tmp = std::env::temp_dir().join(format!("e_ma_cwhide_test_{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&tmp);
        std::fs::create_dir_all(&tmp).unwrap();
        let hf = tmp.join("ani-hsts");
        let hidden_path = tmp.join("cw-hidden.json");
        let rdir = tmp.join("resume");
        std::fs::create_dir_all(&rdir).unwrap();

        update_history_at(&hf, "195571:vermilion:1", "8", "The Vermilion Mask").unwrap();
        std::fs::write(
            rdir.join("al_195571_ep_8.conf"),
            "pos=400.0\nduration=1400.0\nsaved_at=1795964889\npos_str=06:40\n",
        )
        .unwrap();

        let loaded = load_history_from(&hf, &rdir);
        assert_eq!(loaded.len(), 1);
        let entry = &loaded[0];

        hide_cw_entry_at(&hidden_path, &rdir, "195571", &entry.ep_no, entry.timestamp, true)
            .unwrap();
        assert!(!rdir.join("al_195571_ep_8.conf").exists());

        // Backend history still keeps the anime and watched episode for Latest Episodes.
        let backend_after = load_history_from(&hf, &rdir);
        assert_eq!(backend_after.len(), 1);
        assert_eq!(backend_after[0].anilist_id, "195571");
        assert_eq!(backend_after[0].ep_no, "8");

        // Frontend Continue Watching hides it.
        let hidden_map = load_cw_hidden_from(&hidden_path);
        assert!(is_entry_hidden_from_cw(&backend_after[0], &hidden_map));

        // Playing a new episode unhides it in Continue Watching.
        update_history_at(&hf, "195571:vermilion:1", "9", "The Vermilion Mask").unwrap();
        let backend_ep9 = load_history_from(&hf, &rdir);
        let hidden_map_after = load_cw_hidden_from(&hidden_path);
        assert!(!is_entry_hidden_from_cw(&backend_ep9[0], &hidden_map_after));

        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn sanitize_malformed_resume_pos_str_strips_broken_placeholders() {
        assert_eq!(sanitize_resume_pos_str("--:-5-", 0.0), "");
        assert_eq!(sanitize_resume_pos_str("--:-5-", 125.0), "02:05");
        assert_eq!(sanitize_resume_pos_str("11:36", 696.0), "11:36");
        assert_eq!(sanitize_resume_pos_str("1:02:03", 3723.0), "1:02:03");
    }

    #[test]
    fn parses_resume_trigger_and_filename_key() {
        let body = "pos=124.50\nduration=1420.00\nsaved_at=1700000000\npos_str=02:04\ntrigger=pause\n";
        assert_eq!(parse_resume_trigger(body).as_deref(), Some("pause"));
        assert_eq!(parse_resume_trigger("pos=10.0\n"), None);
        assert_eq!(
            parse_resume_filename_key("al_167152_ep_9.conf"),
            Some(("167152".to_string(), "9".to_string()))
        );
        assert_eq!(
            parse_resume_filename_key("al_tv_tt12345_ep_S01E02.conf"),
            Some(("tv_tt12345".to_string(), "S01E02".to_string()))
        );
        assert_eq!(parse_resume_filename_key("other.txt"), None);
    }
}
