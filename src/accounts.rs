use crate::history::{
    HiddenCwEntry, format_history_entries_raw, parse_history_entries_raw, parse_resume_pos,
    parse_resume_saved_at,
};
use crate::library::{LibraryState, merge_libraries};
use crate::models::HistoryEntry;
use anyhow::{Context, Result, anyhow, bail};
use ring::aead::{self, Aad, LessSafeKey, Nonce, UnboundKey};
use ring::digest;
use ring::rand::{SecureRandom, SystemRandom};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, BTreeSet, HashMap, HashSet};
use std::path::{Path, PathBuf};
use std::sync::{OnceLock, RwLock};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

pub const ADMIN_USER_ID: &str = "keera";
pub const ADMIN_USER_NAME: &str = "Keera";
pub const DEFAULT_ADMIN_PIN: &str = "0000";
pub const DEFAULT_SYNC_SERVER_URL: &str = "https://ani-gui-sync.anisuda.workers.dev";

static ACTIVE_PROFILE_ID: OnceLock<RwLock<Option<String>>> = OnceLock::new();

fn active_profile_lock() -> &'static RwLock<Option<String>> {
    ACTIVE_PROFILE_ID.get_or_init(|| RwLock::new(None))
}

/// Sets the currently logged-in profile ID (`None` returns paths to global defaults).
pub fn set_active_profile_id(id: Option<String>) {
    if let Ok(mut guard) = active_profile_lock().write() {
        *guard = id;
    }
}

/// Returns the currently logged-in profile ID, if any.
pub fn active_profile_id() -> Option<String> {
    active_profile_lock()
        .read()
        .ok()
        .and_then(|guard| guard.clone())
}

/// Base XDG state directory ignoring active profile routing.
pub fn global_state_home_dir() -> PathBuf {
    std::env::var_os("XDG_STATE_HOME")
        .map(PathBuf::from)
        .or_else(dirs::state_dir)
        .or_else(|| {
            #[cfg(windows)]
            {
                dirs::data_local_dir()
            }
            #[cfg(not(windows))]
            {
                dirs::home_dir().map(|h| h.join(".local/state"))
            }
        })
        .unwrap_or_else(|| PathBuf::from("."))
}

pub fn global_ani_dir() -> PathBuf {
    global_state_home_dir().join("ani-cli")
}

pub fn accounts_file_path() -> PathBuf {
    global_ani_dir().join("accounts.json")
}

pub fn sync_config_path() -> PathBuf {
    global_ani_dir().join("sync-config.json")
}

pub fn session_file_path() -> PathBuf {
    global_ani_dir().join("session.dat")
}

pub const GENERIC_LOGIN_ERROR: &str = "Invalid username or password.";

pub fn profile_root_dir(profile_id: &str) -> PathBuf {
    global_ani_dir().join("profiles").join(profile_id)
}

pub fn profile_sync_meta_path(profile_id: &str) -> PathBuf {
    profile_root_dir(profile_id).join("sync-meta.json")
}

fn unix_now() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or(Duration::ZERO)
        .as_secs()
}

/// Normalizes Arabic-Indic (`٠-٩`), Eastern Arabic/Persian (`۰-۹`), and fullwidth (`０-９`)
/// numerals into ASCII `'0'..'9'`, trimming surrounding whitespace.
pub fn normalize_pin_digits(raw: &str) -> String {
    raw.trim()
        .chars()
        .map(|c| match c {
            '\u{0660}'..='\u{0669}' => char::from(b'0' + (c as u32 - 0x0660) as u8),
            '\u{06F0}'..='\u{06F9}' => char::from(b'0' + (c as u32 - 0x06F0) as u8),
            '\u{FF10}'..='\u{FF19}' => char::from(b'0' + (c as u32 - 0xFF10) as u8),
            _ => c,
        })
        .collect()
}

/// Normalizes a username consistently via `trim()` + lowercase.
pub fn normalize_username(raw: &str) -> String {
    raw.trim().to_lowercase()
}

/// Validates that a PIN is exactly 4 digits (`0000`-`9999`) after numeral normalization.
pub fn is_valid_pin(pin: &str) -> bool {
    let norm = normalize_pin_digits(pin);
    norm.len() == 4 && norm.bytes().all(|b| b.is_ascii_digit())
}

/// Hashes a 4-digit PIN bound to a stable profile ID using SHA-256.
pub fn hash_pin(profile_id: &str, pin: &str) -> String {
    let norm_pin = normalize_pin_digits(pin);
    let payload = format!("ani-gui-pin-v1:{profile_id}:{norm_pin}");
    let sum = digest::digest(&digest::SHA256, payload.as_bytes());
    let mut hex = String::with_capacity(sum.as_ref().len() * 2);
    for b in sum.as_ref() {
        use std::fmt::Write;
        let _ = write!(hex, "{b:02x}");
    }
    hex
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct AccountProfile {
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub is_admin: bool,
    #[serde(default)]
    pub pin_hash: String,
    #[serde(default)]
    pub using_default_pin: bool,
    #[serde(default)]
    pub avatar: Option<String>,
    #[serde(default)]
    pub updated_at: u64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PublicProfile {
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub is_admin: bool,
    #[serde(default)]
    pub using_default_pin: bool,
    #[serde(default)]
    pub avatar: Option<String>,
    #[serde(default)]
    pub updated_at: u64,
}

impl From<&AccountProfile> for PublicProfile {
    fn from(p: &AccountProfile) -> Self {
        Self {
            id: p.id.clone(),
            name: p.name.clone(),
            is_admin: p.is_admin,
            using_default_pin: p.using_default_pin,
            avatar: p.avatar.clone(),
            updated_at: p.updated_at,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AccountsStore {
    pub version: u32,
    pub profiles: Vec<AccountProfile>,
}

impl Default for AccountsStore {
    fn default() -> Self {
        let mut store = Self {
            version: 1,
            profiles: Vec::new(),
        };
        store.ensure_admin_keera();
        store
    }
}

impl AccountsStore {
    pub fn load() -> Self {
        Self::load_from(&accounts_file_path())
    }

    pub fn load_from(path: &Path) -> Self {
        let mut store = std::fs::read_to_string(path)
            .ok()
            .and_then(|raw| serde_json::from_str::<AccountsStore>(&raw).ok())
            .unwrap_or_default();
        store.ensure_admin_keera();
        store
    }

    pub fn save(&self) -> Result<()> {
        self.save_to(&accounts_file_path())
    }

    pub fn save_to(&self, path: &Path) -> Result<()> {
        if let Some(parent) = path.parent() {
            std::fs::create_dir_all(parent)?;
        }
        let tmp = path.with_extension("json.tmp");
        let body = serde_json::to_string_pretty(self).context("Failed serializing accounts")?;
        std::fs::write(&tmp, body)?;
        std::fs::rename(&tmp, path)?;
        Ok(())
    }

    /// Ensures the primary admin account `Keera` always exists and sits first.
    pub fn ensure_admin_keera(&mut self) {
        if let Some(pos) = self.profiles.iter().position(|p| p.id == ADMIN_USER_ID) {
            self.profiles[pos].is_admin = true;
            if self.profiles[pos].name.trim().is_empty() {
                self.profiles[pos].name = ADMIN_USER_NAME.to_string();
            }
            if self.profiles[pos].pin_hash.is_empty() {
                self.profiles[pos].pin_hash = hash_pin(ADMIN_USER_ID, DEFAULT_ADMIN_PIN);
                self.profiles[pos].using_default_pin = true;
            }
            if pos != 0 {
                let admin = self.profiles.remove(pos);
                self.profiles.insert(0, admin);
            }
        } else {
            self.profiles.insert(
                0,
                AccountProfile {
                    id: ADMIN_USER_ID.to_string(),
                    name: ADMIN_USER_NAME.to_string(),
                    is_admin: true,
                    pin_hash: hash_pin(ADMIN_USER_ID, DEFAULT_ADMIN_PIN),
                    using_default_pin: true,
                    avatar: None,
                    updated_at: unix_now(),
                },
            );
        }
    }

    pub fn find(&self, id: &str) -> Option<&AccountProfile> {
        self.profiles.iter().find(|p| p.id == id)
    }

    pub fn find_by_username(&self, username: &str) -> Option<&AccountProfile> {
        let needle = normalize_username(username);
        if needle.is_empty() {
            return None;
        }
        self.profiles.iter().find(|p| {
            normalize_username(&p.id) == needle || normalize_username(&p.name) == needle
        })
    }

    pub fn verify_pin(&self, id: &str, pin: &str) -> bool {
        let norm_pin = normalize_pin_digits(pin);
        if !is_valid_pin(&norm_pin) {
            return false;
        }
        self.find(id)
            .map(|p| p.pin_hash.eq_ignore_ascii_case(&hash_pin(id, &norm_pin)))
            .unwrap_or(false)
    }

    pub fn add_user(&mut self, name: &str, pin: &str) -> Result<AccountProfile> {
        let trimmed = name.trim();
        let norm_pin = normalize_pin_digits(pin);
        if trimmed.is_empty() {
            bail!("User name cannot be empty.");
        }
        if !is_valid_pin(&norm_pin) {
            bail!("Password must be exactly 4 digits (e.g. 1234).");
        }
        if self
            .profiles
            .iter()
            .any(|p| p.name.trim().eq_ignore_ascii_case(trimmed))
        {
            bail!("A user named '{trimmed}' already exists.");
        }

        let existing: HashSet<&str> = self.profiles.iter().map(|p| p.id.as_str()).collect();
        let id = unique_profile_id(trimmed, &existing);
        let profile = AccountProfile {
            pin_hash: hash_pin(&id, &norm_pin),
            id,
            name: trimmed.to_string(),
            is_admin: false,
            using_default_pin: false,
            avatar: None,
            updated_at: unix_now(),
        };
        self.profiles.push(profile.clone());
        Ok(profile)
    }

    pub fn rename_user(&mut self, id: &str, new_name: &str) -> Result<()> {
        let trimmed = new_name.trim();
        if trimmed.is_empty() {
            bail!("User name cannot be empty.");
        }
        if self
            .profiles
            .iter()
            .any(|p| p.id != id && p.name.eq_ignore_ascii_case(trimmed))
        {
            bail!("Another user is already named '{trimmed}'.");
        }
        let target = self
            .profiles
            .iter_mut()
            .find(|p| p.id == id)
            .with_context(|| format!("User '{id}' not found"))?;
        target.name = trimmed.to_string();
        target.updated_at = unix_now();
        Ok(())
    }

    pub fn change_pin(&mut self, id: &str, new_pin: &str) -> Result<()> {
        let norm_pin = normalize_pin_digits(new_pin);
        if !is_valid_pin(&norm_pin) {
            bail!("Password must be exactly 4 digits (e.g. 1234).");
        }
        let target = self
            .profiles
            .iter_mut()
            .find(|p| p.id == id)
            .with_context(|| format!("User '{id}' not found"))?;
        target.pin_hash = hash_pin(&target.id, &norm_pin);
        target.using_default_pin = false;
        target.updated_at = unix_now();
        Ok(())
    }

    pub fn delete_user(&mut self, id: &str) -> Result<()> {
        if id == ADMIN_USER_ID {
            bail!("Cannot delete the main admin account (Keera).");
        }
        let before = self.profiles.len();
        self.profiles.retain(|p| p.id != id);
        if self.profiles.len() == before {
            bail!("User '{id}' not found.");
        }
        Ok(())
    }

    pub fn set_avatar(&mut self, id: &str, avatar: Option<String>) -> Result<()> {
        let target = self
            .profiles
            .iter_mut()
            .find(|p| p.id == id)
            .with_context(|| format!("User '{id}' not found"))?;
        target.avatar = avatar.filter(|a| !a.trim().is_empty());
        target.updated_at = unix_now();
        Ok(())
    }

    /// Updates local profile list from the server's public profile directory
    /// while preserving any cached local `pin_hash` values if the remote profile isn't newer.
    pub fn merge_public_profiles(&mut self, remote: &[PublicProfile]) {
        if remote.is_empty() {
            return;
        }
        let prev_map: BTreeMap<String, AccountProfile> = self
            .profiles
            .iter()
            .cloned()
            .map(|p| (p.id.clone(), p))
            .collect();

        let mut merged = Vec::with_capacity(remote.len());
        for rp in remote {
            let cached = prev_map.get(&rp.id);
            let keep_cached_hash = cached
                .filter(|c| !c.pin_hash.is_empty())
                .map(|c| c.pin_hash.clone())
                .unwrap_or_default();
            merged.push(AccountProfile {
                id: rp.id.clone(),
                name: rp.name.clone(),
                is_admin: rp.is_admin || rp.id == ADMIN_USER_ID,
                pin_hash: keep_cached_hash,
                using_default_pin: rp.using_default_pin,
                avatar: rp.avatar.clone(),
                updated_at: rp.updated_at,
            });
        }
        self.profiles = merged;
        self.ensure_admin_keera();
    }

    /// Caches a verified `pin_hash` locally after a successful server login.
    pub fn cache_verified_pin_hash(&mut self, profile: &PublicProfile, pin_hash: &str) {
        if let Some(existing) = self.profiles.iter_mut().find(|p| p.id == profile.id) {
            existing.name = profile.name.clone();
            existing.is_admin = profile.is_admin || existing.id == ADMIN_USER_ID;
            existing.pin_hash = pin_hash.to_string();
            existing.using_default_pin = profile.using_default_pin;
            existing.avatar = profile.avatar.clone();
            existing.updated_at = profile.updated_at;
        } else {
            self.profiles.push(AccountProfile {
                id: profile.id.clone(),
                name: profile.name.clone(),
                is_admin: profile.is_admin || profile.id == ADMIN_USER_ID,
                pin_hash: pin_hash.to_string(),
                using_default_pin: profile.using_default_pin,
                avatar: profile.avatar.clone(),
                updated_at: profile.updated_at,
            });
        }
        self.ensure_admin_keera();
    }
}

fn unique_profile_id(name: &str, existing: &HashSet<&str>) -> String {
    let raw: String = name
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() {
                c.to_ascii_lowercase()
            } else {
                '_'
            }
        })
        .collect();
    let trimmed = raw.trim_matches('_');
    let stem = if trimmed.is_empty() {
        "user".to_string()
    } else {
        trimmed.to_string()
    };
    if !existing.contains(stem.as_str()) {
        return stem;
    }
    let mut idx = 2usize;
    loop {
        let cand = format!("{stem}_{idx}");
        if !existing.contains(cand.as_str()) {
            return cand;
        }
        idx += 1;
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SyncConfig {
    #[serde(default)]
    pub server_url: String,
}

impl Default for SyncConfig {
    fn default() -> Self {
        Self {
            server_url: DEFAULT_SYNC_SERVER_URL.to_string(),
        }
    }
}

impl SyncConfig {
    pub fn load() -> Self {
        Self::load_from(&sync_config_path())
    }

    pub fn load_from(path: &Path) -> Self {
        std::fs::read_to_string(path)
            .ok()
            .and_then(|raw| serde_json::from_str::<SyncConfig>(&raw).ok())
            .unwrap_or_default()
    }

    pub fn save(&self) -> Result<()> {
        self.save_to(&sync_config_path())
    }

    pub fn save_to(&self, path: &Path) -> Result<()> {
        if let Some(parent) = path.parent() {
            std::fs::create_dir_all(parent)?;
        }
        let tmp = path.with_extension("json.tmp");
        let body = serde_json::to_string_pretty(self)?;
        std::fs::write(&tmp, body)?;
        std::fs::rename(&tmp, path)?;
        Ok(())
    }

    pub fn normalized_url(&self) -> Option<String> {
        let trimmed = self.server_url.trim().trim_end_matches('/');
        if trimmed.is_empty() {
            None
        } else if !trimmed.to_ascii_lowercase().starts_with("https://") {
            None
        } else {
            Some(trimmed.to_string())
        }
    }
}

const SESSION_MAGIC: &[u8; 5] = b"AGSS1";

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SavedSession {
    pub version: u32,
    pub profile_id: String,
    pub pin_hash: String,
    pub profile: PublicProfile,
    pub saved_at: u64,
}

fn derive_session_key_bytes(scope_path: &Path) -> [u8; 32] {
    let user_part = std::env::var("USER")
        .or_else(|_| std::env::var("USERNAME"))
        .unwrap_or_else(|_| "ani-gui-user".to_string());
    let material = format!(
        "ani-gui-session-key-v1:{}:{}",
        scope_path.to_string_lossy(),
        user_part
    );
    let sum = digest::digest(&digest::SHA256, material.as_bytes());
    let mut key = [0u8; 32];
    key.copy_from_slice(sum.as_ref());
    key
}

impl SavedSession {
    pub fn new(profile: PublicProfile, pin_hash: String) -> Self {
        Self {
            version: 1,
            profile_id: profile.id.clone(),
            pin_hash,
            profile,
            saved_at: unix_now(),
        }
    }

    pub fn load() -> Option<Self> {
        Self::load_from(&session_file_path())
    }

    pub fn load_from(path: &Path) -> Option<Self> {
        let raw = std::fs::read(path).ok()?;
        if raw.len() <= SESSION_MAGIC.len() + 12 || &raw[..SESSION_MAGIC.len()] != SESSION_MAGIC {
            return None;
        }
        let nonce_bytes: [u8; 12] = raw[SESSION_MAGIC.len()..SESSION_MAGIC.len() + 12]
            .try_into()
            .ok()?;
        let mut in_out = raw[SESSION_MAGIC.len() + 12..].to_vec();
        let key_bytes = derive_session_key_bytes(path);
        let unbound = UnboundKey::new(&aead::AES_256_GCM, &key_bytes).ok()?;
        let key = LessSafeKey::new(unbound);
        let plaintext = key
            .open_in_place(Nonce::assume_unique_for_key(nonce_bytes), Aad::empty(), &mut in_out)
            .ok()?;
        let session: SavedSession = serde_json::from_slice(plaintext).ok()?;
        if session.profile_id.trim().is_empty() || session.pin_hash.trim().is_empty() {
            return None;
        }
        Some(session)
    }

    pub fn save(&self) -> Result<()> {
        self.save_to(&session_file_path())
    }

    pub fn save_to(&self, path: &Path) -> Result<()> {
        if let Some(parent) = path.parent() {
            std::fs::create_dir_all(parent)?;
        }
        let mut plaintext = serde_json::to_vec(self).context("Failed serializing session")?;
        let mut nonce_bytes = [0u8; 12];
        SystemRandom::new()
            .fill(&mut nonce_bytes)
            .map_err(|_| anyhow!("Failed generating random nonce"))?;
        let key_bytes = derive_session_key_bytes(path);
        let unbound = UnboundKey::new(&aead::AES_256_GCM, &key_bytes)
            .map_err(|_| anyhow!("Failed initializing session cipher"))?;
        let key = LessSafeKey::new(unbound);
        key.seal_in_place_append_tag(
            Nonce::assume_unique_for_key(nonce_bytes),
            Aad::empty(),
            &mut plaintext,
        )
        .map_err(|_| anyhow!("Failed encrypting session"))?;

        let mut blob = Vec::with_capacity(SESSION_MAGIC.len() + 12 + plaintext.len());
        blob.extend_from_slice(SESSION_MAGIC);
        blob.extend_from_slice(&nonce_bytes);
        blob.extend_from_slice(&plaintext);

        let tmp = path.with_extension("dat.tmp");
        std::fs::write(&tmp, &blob)?;
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let _ = std::fs::set_permissions(&tmp, std::fs::Permissions::from_mode(0o600));
        }
        std::fs::rename(&tmp, path)?;
        Ok(())
    }

    pub fn clear() {
        Self::clear_at(&session_file_path());
    }

    pub fn clear_at(path: &Path) {
        if path.exists() {
            let _ = std::fs::remove_file(path);
        }
    }
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct ProfileSyncMeta {
    #[serde(default)]
    pub local_updated_at: u64,
    #[serde(default)]
    pub last_synced_remote_at: u64,
}

impl ProfileSyncMeta {
    pub fn load_for(profile_id: &str) -> Self {
        Self::load_from(&profile_sync_meta_path(profile_id))
    }

    pub fn load_from(path: &Path) -> Self {
        std::fs::read_to_string(path)
            .ok()
            .and_then(|raw| serde_json::from_str(&raw).ok())
            .unwrap_or_default()
    }

    pub fn save_for(&self, profile_id: &str) -> Result<()> {
        self.save_to(&profile_sync_meta_path(profile_id))
    }

    pub fn save_to(&self, path: &Path) -> Result<()> {
        if let Some(parent) = path.parent() {
            std::fs::create_dir_all(parent)?;
        }
        let tmp = path.with_extension("json.tmp");
        std::fs::write(&tmp, serde_json::to_string_pretty(self)?)?;
        std::fs::rename(&tmp, path)?;
        Ok(())
    }
}

pub fn touch_profile_local_update(profile_id: &str) -> u64 {
    let now = unix_now();
    let mut meta = ProfileSyncMeta::load_for(profile_id);
    meta.local_updated_at = now.max(meta.local_updated_at);
    let _ = meta.save_for(profile_id);
    now
}

pub const PROFILE_SYNC_SCHEMA_V2: u32 = 2;

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct ProfileSyncBundle {
    pub profile_id: String,
    #[serde(default)]
    pub schema_version: u32,
    #[serde(default)]
    pub rev: u64,
    #[serde(default)]
    pub updated_at: u64,
    #[serde(default)]
    pub library_json: Option<String>,
    #[serde(default)]
    pub ani_hsts: Option<String>,
    #[serde(default)]
    pub cw_hidden_json: Option<String>,
    #[serde(default)]
    pub resume_files: BTreeMap<String, String>,
    #[serde(default)]
    pub resume_tombstones: BTreeMap<String, u64>,
}

impl ProfileSyncBundle {
    pub fn has_any_data(&self) -> bool {
        let has_hsts = self
            .ani_hsts
            .as_deref()
            .is_some_and(|s| !parse_history_entries_raw(s).is_empty());
        let has_hidden = self
            .cw_hidden_json
            .as_deref()
            .and_then(|s| serde_json::from_str::<HashMap<String, HiddenCwEntry>>(s).ok())
            .is_some_and(|m| !m.is_empty());
        let has_lib = self
            .library_json
            .as_deref()
            .and_then(|s| serde_json::from_str::<LibraryState>(s).ok())
            .is_some_and(|l| l.has_any_meaningful_data());
        has_hsts
            || has_hidden
            || has_lib
            || !self.resume_files.is_empty()
            || !self.resume_tombstones.is_empty()
    }
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct ProfileSyncSnapshot {
    #[serde(default)]
    pub rev: u64,
    #[serde(default)]
    pub known_resume_files: BTreeMap<String, u64>,
    #[serde(default)]
    pub resume_tombstones: BTreeMap<String, u64>,
}

impl ProfileSyncSnapshot {
    pub fn load_from(path: &Path) -> Self {
        std::fs::read_to_string(path)
            .ok()
            .and_then(|raw| serde_json::from_str(&raw).ok())
            .unwrap_or_default()
    }

    pub fn save_to(&self, path: &Path) -> Result<()> {
        if let Some(parent) = path.parent() {
            std::fs::create_dir_all(parent)?;
        }
        let tmp = path.with_extension("json.tmp");
        std::fs::write(&tmp, serde_json::to_string_pretty(self)?)?;
        std::fs::rename(&tmp, path)?;
        Ok(())
    }
}

fn file_mtime_unix(path: &Path) -> u64 {
    std::fs::metadata(path)
        .and_then(|m| m.modified())
        .ok()
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
        .map(|d| d.as_secs())
        .unwrap_or(0)
}

fn effective_resume_saved_at(path: Option<&Path>, body: &str) -> u64 {
    let parsed = parse_resume_saved_at(body);
    if parsed > 0 {
        return parsed;
    }
    path.map(file_mtime_unix).unwrap_or(0)
}

pub fn collect_local_bundle(profile_id: &str) -> ProfileSyncBundle {
    collect_local_bundle_from(&profile_root_dir(profile_id), profile_id)
}

pub fn collect_local_bundle_from(root: &Path, profile_id: &str) -> ProfileSyncBundle {
    let meta = ProfileSyncMeta::load_from(&root.join("sync-meta.json"));
    let snapshot = ProfileSyncSnapshot::load_from(&root.join("sync-snapshot.json"));
    let library_json = std::fs::read_to_string(root.join("library.json"))
        .ok()
        .filter(|s| !s.trim().is_empty());
    let ani_hsts = std::fs::read_to_string(root.join("ani-hsts"))
        .ok()
        .filter(|s| !s.trim().is_empty());
    let cw_hidden_json = std::fs::read_to_string(root.join("cw-hidden.json"))
        .ok()
        .filter(|s| !s.trim().is_empty());

    let mut resume_files = BTreeMap::new();
    let mut current_resume_ts = BTreeMap::new();
    let rdir = root.join("mpv").join("resume");
    if let Ok(entries) = std::fs::read_dir(&rdir) {
        for entry in entries.flatten() {
            let path = entry.path();
            if path.is_file() {
                if let Some(name) = path.file_name().and_then(|n| n.to_str()) {
                    if name.ends_with(".conf") {
                        if let Ok(body) = std::fs::read_to_string(&path) {
                            let ts = effective_resume_saved_at(Some(&path), &body);
                            current_resume_ts.insert(name.to_string(), ts);
                            resume_files.insert(name.to_string(), body);
                        }
                    }
                }
            }
        }
    }

    let now = unix_now().max(1);
    let mut resume_tombstones = snapshot.resume_tombstones.clone();
    for (known_name, &known_ts) in &snapshot.known_resume_files {
        if !resume_files.contains_key(known_name) {
            let del_ts = now.max(known_ts.saturating_add(1));
            let entry = resume_tombstones.entry(known_name.clone()).or_insert(0);
            *entry = (*entry).max(del_ts);
        }
    }
    for (name, &ts) in &current_resume_ts {
        if let Some(&tomb_ts) = resume_tombstones.get(name) {
            if ts > tomb_ts {
                resume_tombstones.remove(name);
            }
        }
    }

    let mut bundle = ProfileSyncBundle {
        profile_id: profile_id.to_string(),
        schema_version: PROFILE_SYNC_SCHEMA_V2,
        rev: snapshot.rev,
        updated_at: 0,
        library_json,
        ani_hsts,
        cw_hidden_json,
        resume_files,
        resume_tombstones,
    };

    bundle.updated_at = if meta.local_updated_at > 0 {
        meta.local_updated_at
    } else if bundle.has_any_data() {
        now
    } else {
        0
    };

    bundle
}

pub fn apply_merged_bundle(
    profile_id: &str,
    bundle: &ProfileSyncBundle,
    synced_rev: u64,
) -> Result<()> {
    apply_merged_bundle_to(&profile_root_dir(profile_id), bundle, synced_rev)
}

pub fn apply_merged_bundle_to(
    root: &Path,
    bundle: &ProfileSyncBundle,
    synced_rev: u64,
) -> Result<()> {
    std::fs::create_dir_all(root)?;
    write_optional_file(&root.join("library.json"), bundle.library_json.as_deref())?;
    write_optional_file(&root.join("ani-hsts"), bundle.ani_hsts.as_deref())?;
    write_optional_file(&root.join("cw-hidden.json"), bundle.cw_hidden_json.as_deref())?;

    let rdir = root.join("mpv").join("resume");
    std::fs::create_dir_all(&rdir)?;
    if let Ok(existing) = std::fs::read_dir(&rdir) {
        for entry in existing.flatten() {
            let path = entry.path();
            if path.is_file() {
                if let Some(name) = path.file_name().and_then(|n| n.to_str()) {
                    if name.ends_with(".conf") && !bundle.resume_files.contains_key(name) {
                        let _ = std::fs::remove_file(&path);
                    }
                }
            }
        }
    }
    let mut known_resume_files = BTreeMap::new();
    for (name, body) in &bundle.resume_files {
        if !name.contains('/') && !name.contains('\\') && name.ends_with(".conf") {
            let dest = rdir.join(name);
            write_atomic_text(&dest, body)?;
            let ts = effective_resume_saved_at(Some(&dest), body);
            known_resume_files.insert(name.clone(), ts);
        }
    }

    let snapshot = ProfileSyncSnapshot {
        rev: synced_rev,
        known_resume_files,
        resume_tombstones: bundle.resume_tombstones.clone(),
    };
    snapshot.save_to(&root.join("sync-snapshot.json"))?;

    let meta = ProfileSyncMeta {
        local_updated_at: bundle.updated_at,
        last_synced_remote_at: bundle.updated_at,
    };
    meta.save_to(&root.join("sync-meta.json"))?;
    Ok(())
}

/// Bidirectionally merges local and remote `ProfileSyncBundle`s per record:
/// - `library_json`: per-list & per-item timestamp merge with tombstones and strict status mutual exclusion.
/// - `ani_hsts`: per-anime newest timestamp wins.
/// - `cw_hidden_json`: per-anime newest `history_timestamp` wins.
/// - `resume_files` + `resume_tombstones`: per-episode newest `saved_at` / deletion timestamp wins.
/// - Empty or legacy v1 bundles never erase existing records on the other side.
pub fn merge_bundles(local: &ProfileSyncBundle, remote: &ProfileSyncBundle) -> ProfileSyncBundle {
    let profile_id = if !local.profile_id.is_empty() {
        local.profile_id.clone()
    } else {
        remote.profile_id.clone()
    };

    // 1. Merge LibraryState
    let local_lib: LibraryState = local
        .library_json
        .as_deref()
        .and_then(|s| serde_json::from_str(s).ok())
        .unwrap_or_default();
    let remote_lib: LibraryState = remote
        .library_json
        .as_deref()
        .and_then(|s| serde_json::from_str(s).ok())
        .unwrap_or_default();
    let merged_lib = merge_libraries(&local_lib, &remote_lib);
    let library_json = if merged_lib.has_any_meaningful_data() {
        serde_json::to_string_pretty(&merged_lib).ok()
    } else {
        None
    };

    // 2. Merge ani-hsts per anilist_id (highest timestamp wins)
    let mut hist_map: BTreeMap<String, HistoryEntry> = BTreeMap::new();
    for (is_remote, raw_opt) in [(false, &local.ani_hsts), (true, &remote.ani_hsts)] {
        if let Some(raw) = raw_opt {
            for entry in parse_history_entries_raw(raw) {
                match hist_map.get_mut(&entry.anilist_id) {
                    Some(existing) => {
                        let take_new = entry.timestamp > existing.timestamp
                            || (entry.timestamp == existing.timestamp
                                && (is_remote
                                    || entry.ep_no.parse::<f64>().unwrap_or(0.0)
                                        > existing.ep_no.parse::<f64>().unwrap_or(0.0)));
                        if take_new {
                            *existing = entry;
                        }
                    }
                    None => {
                        hist_map.insert(entry.anilist_id.clone(), entry);
                    }
                }
            }
        }
    }
    let mut hist_entries: Vec<HistoryEntry> = hist_map.into_values().collect();
    hist_entries.sort_by(|a, b| {
        a.timestamp
            .cmp(&b.timestamp)
            .then_with(|| a.anilist_id.cmp(&b.anilist_id))
    });
    let ani_hsts = if hist_entries.is_empty() {
        None
    } else {
        Some(format_history_entries_raw(&hist_entries))
    };

    // 3. Merge cw-hidden.json per anilist_id (highest history_timestamp wins)
    let mut hidden_map: HashMap<String, HiddenCwEntry> = HashMap::new();
    for raw_opt in [&local.cw_hidden_json, &remote.cw_hidden_json] {
        if let Some(raw) = raw_opt {
            if let Ok(parsed) = serde_json::from_str::<HashMap<String, HiddenCwEntry>>(raw) {
                for (al, entry) in parsed {
                    match hidden_map.get_mut(&al) {
                        Some(existing) => {
                            if entry.history_timestamp > existing.history_timestamp {
                                *existing = entry;
                            }
                        }
                        None => {
                            hidden_map.insert(al, entry);
                        }
                    }
                }
            }
        }
    }
    let cw_hidden_json = if hidden_map.is_empty() {
        None
    } else {
        serde_json::to_string_pretty(&hidden_map).ok()
    };

    // 4. Merge resume_files + resume_tombstones per .conf key
    let mut all_resume_keys: BTreeSet<String> = BTreeSet::new();
    all_resume_keys.extend(local.resume_files.keys().cloned());
    all_resume_keys.extend(remote.resume_files.keys().cloned());
    all_resume_keys.extend(local.resume_tombstones.keys().cloned());
    all_resume_keys.extend(remote.resume_tombstones.keys().cloned());

    let mut merged_resume_files = BTreeMap::new();
    let mut merged_resume_tombstones = BTreeMap::new();
    for key in all_resume_keys {
        let local_file = local.resume_files.get(&key);
        let remote_file = remote.resume_files.get(&key);
        let best_file: Option<(u64, &String)> = match (local_file, remote_file) {
            (Some(lf), Some(rf)) => {
                let lts = parse_resume_saved_at(lf);
                let rts = parse_resume_saved_at(rf);
                if rts > lts {
                    Some((rts, rf))
                } else if lts > rts {
                    Some((lts, lf))
                } else if parse_resume_pos(rf) >= parse_resume_pos(lf) {
                    Some((rts, rf))
                } else {
                    Some((lts, lf))
                }
            }
            (Some(lf), None) => Some((parse_resume_saved_at(lf), lf)),
            (None, Some(rf)) => Some((parse_resume_saved_at(rf), rf)),
            (None, None) => None,
        };

        let tomb_ts = local
            .resume_tombstones
            .get(&key)
            .copied()
            .unwrap_or(0)
            .max(remote.resume_tombstones.get(&key).copied().unwrap_or(0));

        match best_file {
            Some((file_ts, body)) if tomb_ts <= file_ts => {
                merged_resume_files.insert(key, body.clone());
            }
            _ => {
                if tomb_ts > 0 {
                    merged_resume_tombstones.insert(key, tomb_ts);
                }
            }
        }
    }

    ProfileSyncBundle {
        profile_id,
        schema_version: PROFILE_SYNC_SCHEMA_V2,
        rev: remote.rev.max(local.rev),
        updated_at: local.updated_at.max(remote.updated_at),
        library_json,
        ani_hsts,
        cw_hidden_json,
        resume_files: merged_resume_files,
        resume_tombstones: merged_resume_tombstones,
    }
}

pub fn bundles_semantically_equal(a: &ProfileSyncBundle, b: &ProfileSyncBundle) -> bool {
    a.library_json == b.library_json
        && a.ani_hsts == b.ani_hsts
        && a.cw_hidden_json == b.cw_hidden_json
        && a.resume_files == b.resume_files
        && a.resume_tombstones == b.resume_tombstones
}

fn write_optional_file(path: &Path, content: Option<&str>) -> Result<()> {
    match content {
        Some(text) => write_atomic_text(path, text),
        None => {
            if path.is_file() {
                let _ = std::fs::remove_file(path);
            }
            Ok(())
        }
    }
}

fn write_atomic_text(path: &Path, text: &str) -> Result<()> {
    if let Some(parent) = path.parent() {
        std::fs::create_dir_all(parent)?;
    }
    let tmp = path.with_extension("sync.tmp");
    std::fs::write(&tmp, text)?;
    std::fs::rename(&tmp, path)?;
    Ok(())
}

/// Non-destructively copies legacy single-user state into `Keera`'s profile folder
/// and recovers any stray global `mpv/resume/*.conf` files that are newer and not tombstoned.
pub fn migrate_legacy_keera_state_if_needed() {
    let global_ani = global_ani_dir();
    let legacy_resume = global_state_home_dir().join("mpv").join("resume");
    let keera_root = profile_root_dir(ADMIN_USER_ID);
    let _ = std::fs::create_dir_all(&keera_root);

    let mut copied_any = false;
    for filename in ["library.json", "ani-hsts", "cw-hidden.json"] {
        let src = global_ani.join(filename);
        let dst = keera_root.join(filename);
        if !src.is_file() || dst.is_file() {
            continue;
        }
        let Ok(raw) = std::fs::read_to_string(&src) else {
            continue;
        };
        let meaningful = match filename {
            "library.json" => serde_json::from_str::<LibraryState>(&raw)
                .map(|l| l.has_any_meaningful_data())
                .unwrap_or(false),
            "ani-hsts" => !parse_history_entries_raw(&raw).is_empty(),
            "cw-hidden.json" => serde_json::from_str::<HashMap<String, HiddenCwEntry>>(&raw)
                .map(|m| !m.is_empty())
                .unwrap_or(false),
            _ => false,
        };
        if meaningful && std::fs::copy(&src, &dst).is_ok() {
            copied_any = true;
        }
    }

    let snapshot = ProfileSyncSnapshot::load_from(&keera_root.join("sync-snapshot.json"));
    let keera_resume = keera_root.join("mpv").join("resume");
    if legacy_resume.is_dir() && std::fs::create_dir_all(&keera_resume).is_ok() {
        if let Ok(entries) = std::fs::read_dir(&legacy_resume) {
            for entry in entries.flatten() {
                let src = entry.path();
                if !src.is_file() {
                    continue;
                }
                let Some(name) = src.file_name().and_then(|n| n.to_str()) else {
                    continue;
                };
                if !name.ends_with(".conf") {
                    continue;
                }
                let Ok(src_body) = std::fs::read_to_string(&src) else {
                    continue;
                };
                let src_ts = effective_resume_saved_at(Some(&src), &src_body);
                if snapshot
                    .resume_tombstones
                    .get(name)
                    .is_some_and(|&tomb_ts| tomb_ts >= src_ts)
                {
                    continue;
                }
                let dst = keera_resume.join(name);
                let should_copy = if dst.is_file() {
                    let dst_body = std::fs::read_to_string(&dst).unwrap_or_default();
                    let dst_ts = effective_resume_saved_at(Some(&dst), &dst_body);
                    src_ts > dst_ts
                } else {
                    true
                };
                if should_copy && write_atomic_text(&dst, &src_body).is_ok() {
                    copied_any = true;
                }
            }
        }
    }

    if copied_any {
        let meta_path = profile_sync_meta_path(ADMIN_USER_ID);
        if !meta_path.is_file() {
            let meta = ProfileSyncMeta {
                local_updated_at: unix_now(),
                last_synced_remote_at: 0,
            };
            let _ = meta.save_to(&meta_path);
        }
    }
}

fn sync_agent_with_timeout(connect_secs: u64, read_secs: u64) -> ureq::Agent {
    ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(connect_secs))
        .timeout_read(Duration::from_secs(read_secs))
        .user_agent("ani-gui-sync/1.0")
        .build()
}

fn sync_agent() -> ureq::Agent {
    sync_agent_with_timeout(8, 12)
}

fn parse_sync_error(resp: ureq::Response, fallback_prefix: &str) -> anyhow::Error {
    let code = resp.status();
    let body = resp.into_string().unwrap_or_default();
    if let Ok(v) = serde_json::from_str::<serde_json::Value>(&body) {
        if let Some(msg) = v.get("error").and_then(|e| e.as_str()) {
            return anyhow!("{msg}");
        }
    }
    if body.trim().is_empty() {
        anyhow!("{fallback_prefix} (HTTP {code})")
    } else {
        anyhow!("{fallback_prefix} (HTTP {code}): {}", body.trim())
    }
}

fn get_json(url: &str) -> Result<serde_json::Value> {
    let resp = sync_agent()
        .get(url)
        .set("Accept", "application/json")
        .call()
        .map_err(|e| match e {
            ureq::Error::Status(_, resp) => parse_sync_error(resp, "Server error"),
            other => anyhow!("Could not reach sync server ({other})"),
        })?;
    let text = resp.into_string()?;
    serde_json::from_str(&text).with_context(|| format!("Invalid JSON from {url}"))
}

fn post_json_with_agent(
    agent: &ureq::Agent,
    url: &str,
    payload: &serde_json::Value,
) -> Result<serde_json::Value> {
    let resp = agent
        .post(url)
        .set("Content-Type", "application/json")
        .set("Accept", "application/json")
        .send_string(&payload.to_string())
        .map_err(|e| match e {
            ureq::Error::Status(_, resp) => parse_sync_error(resp, "Server error"),
            other => anyhow!("Could not reach sync server ({other})"),
        })?;
    let text = resp.into_string()?;
    serde_json::from_str(&text).with_context(|| format!("Invalid JSON from {url}"))
}

fn post_json(url: &str, payload: &serde_json::Value) -> Result<serde_json::Value> {
    post_json_with_agent(&sync_agent(), url, payload)
}

pub fn test_sync_server(base_url: &str) -> Result<()> {
    let url = format!("{}/health", base_url.trim_end_matches('/'));
    let v = get_json(&url)?;
    if v.get("ok").and_then(|b| b.as_bool()) == Some(true) {
        Ok(())
    } else {
        bail!("Unexpected response from sync server health endpoint")
    }
}

pub fn fetch_remote_profiles(base_url: &str) -> Result<Vec<PublicProfile>> {
    let url = format!("{}/profiles", base_url.trim_end_matches('/'));
    let v = get_json(&url)?;
    let list = v
        .get("profiles")
        .cloned()
        .unwrap_or_else(|| serde_json::Value::Array(Vec::new()));
    let profiles: Vec<PublicProfile> =
        serde_json::from_value(list).context("Malformed profiles response from sync server")?;
    Ok(profiles)
}

fn post_json_classified(url: &str, payload: &serde_json::Value) -> std::result::Result<serde_json::Value, LoginError> {
    let resp = sync_agent()
        .post(url)
        .set("Content-Type", "application/json")
        .set("Accept", "application/json")
        .send_string(&payload.to_string());
    match resp {
        Ok(r) => {
            let text = r
                .into_string()
                .map_err(|e| LoginError::NetworkOrServer(format!("Could not read server response ({e})")))?;
            serde_json::from_str(&text)
                .map_err(|e| LoginError::NetworkOrServer(format!("Malformed response from sync server ({e})")))
        }
        Err(ureq::Error::Status(code, r)) => {
            let body = r.into_string().unwrap_or_default();
            let parsed = serde_json::from_str::<serde_json::Value>(&body).ok();
            let err_code = parsed
                .as_ref()
                .and_then(|v| v.get("code"))
                .and_then(|c| c.as_str())
                .unwrap_or("");
            let err_msg = parsed
                .as_ref()
                .and_then(|v| v.get("error"))
                .and_then(|e| e.as_str())
                .unwrap_or("");
            if (code == 401 || code == 403)
                && (err_code.eq_ignore_ascii_case("INVALID_CREDENTIALS")
                    || err_msg.to_ascii_lowercase().contains("invalid username or password")
                    || err_msg.to_ascii_lowercase().contains("unauthorized")
                    || err_msg.to_ascii_lowercase().contains("pin verification failed"))
            {
                return Err(LoginError::InvalidCredentials);
            }
            if code == 404 && err_code.eq_ignore_ascii_case("USER_NOT_FOUND") {
                return Err(LoginError::InvalidCredentials);
            }
            if code == 404 && err_msg.eq_ignore_ascii_case("User not found") {
                return Err(LoginError::NetworkOrServer("LEGACY_USER_NOT_FOUND".to_string()));
            }
            let detail = if !err_msg.is_empty() {
                err_msg.to_string()
            } else if !body.trim().is_empty() {
                body.trim().to_string()
            } else {
                format!("Sync server error (HTTP {code})")
            };
            Err(LoginError::NetworkOrServer(detail))
        }
        Err(other) => Err(LoginError::NetworkOrServer(format!(
            "Could not reach sync server ({other})"
        ))),
    }
}

pub fn remote_login_and_fetch_state(
    base_url: &str,
    id: &str,
    pin_hash: &str,
) -> Result<(PublicProfile, Option<ProfileSyncBundle>)> {
    let (profile, bundle, _) = remote_login_and_fetch_state_ex(base_url, id, pin_hash)?;
    Ok((profile, bundle))
}

pub fn remote_login_and_fetch_state_ex(
    base_url: &str,
    id: &str,
    pin_hash: &str,
) -> Result<(PublicProfile, Option<ProfileSyncBundle>, StartupSocialMeta)> {
    let url = format!("{}/login", base_url.trim_end_matches('/'));
    let payload = serde_json::json!({
        "id": normalize_username(id),
        "pin_hash": pin_hash.trim().to_ascii_lowercase(),
    });
    let v = post_json(&url, &payload)?;
    let profile: PublicProfile = serde_json::from_value(
        v.get("profile")
            .cloned()
            .context("Missing profile in login response")?,
    )?;
    let bundle: Option<ProfileSyncBundle> = match v.get("state") {
        Some(s) if !s.is_null() => Some(serde_json::from_value(s.clone())?),
        _ => None,
    };
    let meta = StartupSocialMeta::from_value(&v);
    Ok((profile, bundle, meta))
}

/// Authenticates privately using username (display name or ID) + 4-digit PIN without exposing
/// any list of accounts in the UI. Falls back gracefully if the remote Worker has not yet been
/// updated with `{ username, pin }` support, and separates invalid credentials from network/server errors.
pub fn remote_login_with_credentials(
    base_url: &str,
    username: &str,
    pin: &str,
) -> std::result::Result<(PublicProfile, String, Option<ProfileSyncBundle>, StartupSocialMeta), LoginError> {
    let norm_user = normalize_username(username);
    let norm_pin = normalize_pin_digits(pin);
    if norm_user.is_empty() || !is_valid_pin(&norm_pin) {
        return Err(LoginError::InvalidCredentials);
    }
    let url = format!("{}/login", base_url.trim_end_matches('/'));
    let payload = serde_json::json!({
        "username": norm_user,
        "pin": norm_pin,
    });
    match post_json_classified(&url, &payload) {
        Ok(v) => {
            let profile: PublicProfile = v
                .get("profile")
                .cloned()
                .ok_or_else(|| LoginError::NetworkOrServer("Missing profile in login response".to_string()))
                .and_then(|pv| {
                    serde_json::from_value(pv)
                        .map_err(|e| LoginError::NetworkOrServer(format!("Malformed profile JSON: {e}")))
                })?;
            let bundle: Option<ProfileSyncBundle> = match v.get("state") {
                Some(s) if !s.is_null() => Some(
                    serde_json::from_value(s.clone())
                        .map_err(|e| LoginError::NetworkOrServer(format!("Malformed state JSON: {e}")))?,
                ),
                _ => None,
            };
            let meta = StartupSocialMeta::from_value(&v);
            let pin_hash = hash_pin(&profile.id, &norm_pin);
            Ok((profile, pin_hash, bundle, meta))
        }
        Err(LoginError::InvalidCredentials) => Err(LoginError::InvalidCredentials),
        Err(LoginError::NetworkOrServer(msg)) if msg == "LEGACY_USER_NOT_FOUND" => {
            let profiles = fetch_remote_profiles(base_url)
                .map_err(|e| LoginError::NetworkOrServer(e.to_string()))?;
            let matched = profiles.into_iter().find(|p| {
                normalize_username(&p.id) == norm_user || normalize_username(&p.name) == norm_user
            });
            let Some(prof) = matched else {
                return Err(LoginError::InvalidCredentials);
            };
            let pin_hash = hash_pin(&prof.id, &norm_pin);
            let payload_legacy = serde_json::json!({
                "id": prof.id,
                "pin_hash": pin_hash,
            });
            let v = post_json_classified(&url, &payload_legacy)?;
            let profile: PublicProfile = v
                .get("profile")
                .cloned()
                .ok_or_else(|| LoginError::NetworkOrServer("Missing profile in login response".to_string()))
                .and_then(|pv| {
                    serde_json::from_value(pv)
                        .map_err(|e| LoginError::NetworkOrServer(format!("Malformed profile JSON: {e}")))
                })?;
            let bundle: Option<ProfileSyncBundle> = match v.get("state") {
                Some(s) if !s.is_null() => Some(
                    serde_json::from_value(s.clone())
                        .map_err(|e| LoginError::NetworkOrServer(format!("Malformed state JSON: {e}")))?,
                ),
                _ => None,
            };
            let meta = StartupSocialMeta::from_value(&v);
            Ok((profile, pin_hash, bundle, meta))
        }
        Err(e) => Err(e),
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct FriendUser {
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub avatar: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct FriendRequestItem {
    pub friendship_id: i64,
    pub user_id: String,
    pub name: String,
    #[serde(default)]
    pub avatar: Option<String>,
    #[serde(default)]
    pub created_at: u64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RecommendationItem {
    pub id: i64,
    pub sender_id: String,
    pub sender_name: String,
    #[serde(default)]
    pub sender_avatar: Option<String>,
    pub media_id: String,
    pub media_type: String,
    pub title: String,
    #[serde(default)]
    pub poster_url: Option<String>,
    #[serde(default)]
    pub note: String,
    #[serde(default)]
    pub is_read: bool,
    #[serde(default)]
    pub created_at: u64,
}

impl RecommendationItem {
    pub fn to_anime_search_result(&self) -> crate::models::AnimeSearchResult {
        use crate::models::{AnimeSearchResult, MediaKind};
        let clean_al = self.media_id.trim_start_matches("al:").trim().to_string();
        let kind = if self.media_type.eq_ignore_ascii_case("movie") || clean_al.starts_with("mv_") {
            MediaKind::Movie
        } else if self.media_type.eq_ignore_ascii_case("series") || clean_al.starts_with("tv_") {
            MediaKind::Series
        } else {
            MediaKind::Anime
        };
        let imdb_id = clean_al
            .strip_prefix("mv_")
            .or_else(|| clean_al.strip_prefix("tv_"))
            .filter(|s| s.starts_with("tt"))
            .map(|s| s.to_string());
        AnimeSearchResult {
            anime_id: if kind.is_cinema() {
                clean_al.clone()
            } else {
                format!("{clean_al}::")
            },
            anilist_id: clean_al,
            miruro_id: String::new(),
            mal_id: String::new(),
            title: self.title.clone(),
            english_title: None,
            romaji_title: None,
            format: match kind {
                MediaKind::Movie => Some("MOVIE".to_string()),
                MediaKind::Series => Some("SERIES".to_string()),
                MediaKind::Anime => None,
            },
            cover_url: self.poster_url.clone(),
            banner_url: None,
            score: None,
            total_episodes: None,
            season_year: None,
            genres: Vec::new(),
            description: None,
            media_kind: kind,
            imdb_id,
            tmdb_id: None,
        }
    }
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct SocialInboxPayload {
    #[serde(default)]
    pub recommendations: Vec<RecommendationItem>,
    #[serde(default)]
    pub friends: Vec<FriendUser>,
    #[serde(default)]
    pub incoming_requests: Vec<FriendRequestItem>,
    #[serde(default)]
    pub outgoing_requests: Vec<FriendRequestItem>,
    #[serde(default)]
    pub unread_recommendations_count: usize,
    #[serde(default)]
    pub pending_friend_requests_count: usize,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct BroadcastMessage {
    pub id: i64,
    pub title: String,
    pub body: String,
    #[serde(default)]
    pub action_label: Option<String>,
    #[serde(default)]
    pub action_url: Option<String>,
    #[serde(default)]
    pub created_at: u64,
}

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct StartupSocialMeta {
    pub unread_recommendations_count: usize,
    pub pending_friend_requests_count: usize,
    pub active_broadcast: Option<BroadcastMessage>,
}

impl StartupSocialMeta {
    pub fn from_value(v: &serde_json::Value) -> Self {
        let unread = v
            .get("unread_recommendations_count")
            .and_then(|n| n.as_u64())
            .unwrap_or(0) as usize;
        let pending = v
            .get("pending_friend_requests_count")
            .and_then(|n| n.as_u64())
            .unwrap_or(0) as usize;
        let active_broadcast = v
            .get("active_broadcast")
            .filter(|b| !b.is_null())
            .and_then(|b| serde_json::from_value::<BroadcastMessage>(b.clone()).ok())
            .filter(|b| b.id > 0 && !b.title.trim().is_empty());
        Self {
            unread_recommendations_count: unread,
            pending_friend_requests_count: pending,
            active_broadcast,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum LoginError {
    InvalidCredentials,
    NetworkOrServer(String),
}

impl std::fmt::Display for LoginError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            LoginError::InvalidCredentials => f.write_str(GENERIC_LOGIN_ERROR),
            LoginError::NetworkOrServer(msg) => f.write_str(msg),
        }
    }
}

fn dismissed_broadcast_path() -> PathBuf {
    global_ani_dir().join("dismissed-broadcast.json")
}

pub fn load_dismissed_broadcast_id() -> i64 {
    std::fs::read_to_string(dismissed_broadcast_path())
        .ok()
        .and_then(|raw| serde_json::from_str::<serde_json::Value>(&raw).ok())
        .and_then(|v| v.get("dismissed_id").and_then(|n| n.as_i64()))
        .unwrap_or(0)
}

pub fn save_dismissed_broadcast_id(id: i64) {
    if id <= 0 {
        return;
    }
    let path = dismissed_broadcast_path();
    let payload = serde_json::json!({ "dismissed_id": id }).to_string();
    let _ = write_atomic_text(&path, &payload);
}

#[derive(Debug, Clone)]
pub enum PushStateOutcome {
    Pushed {
        rev: u64,
        updated_at: u64,
        throttled: bool,
    },
    Conflict {
        remote_state: Option<ProfileSyncBundle>,
    },
}

#[derive(Debug, Clone)]
pub struct SyncOutcome {
    pub pulled_changes: bool,
    pub pushed: bool,
    pub throttled: bool,
    pub profile: Option<PublicProfile>,
    pub meta: Option<StartupSocialMeta>,
}

pub fn should_skip_playback_sync(
    last: Option<&(String, String, f64, bool)>,
    media_id: &str,
    episode: &str,
    pos_secs: f64,
    completed: bool,
) -> bool {
    let Some((prev_id, prev_ep, prev_pos, prev_completed)) = last else {
        return false;
    };
    if prev_id != media_id || prev_ep != episode || *prev_completed != completed {
        return false;
    }
    completed || (pos_secs - *prev_pos).abs() < 2.0
}

pub fn fetch_remote_state_with_timeout(
    base_url: &str,
    id: &str,
    pin_hash: &str,
    timeout_secs: u64,
) -> Result<(Option<PublicProfile>, Option<ProfileSyncBundle>, StartupSocialMeta)> {
    let url = format!("{}/state/get", base_url.trim_end_matches('/'));
    let payload = serde_json::json!({
        "id": normalize_username(id),
        "pin_hash": pin_hash.trim().to_ascii_lowercase(),
    });
    let agent = sync_agent_with_timeout(timeout_secs.min(8), timeout_secs);
    let v = post_json_with_agent(&agent, &url, &payload)?;
    let profile: Option<PublicProfile> = v
        .get("profile")
        .filter(|p| !p.is_null())
        .and_then(|p| serde_json::from_value(p.clone()).ok());
    let bundle: Option<ProfileSyncBundle> = match v.get("state") {
        Some(s) if !s.is_null() => Some(serde_json::from_value(s.clone())?),
        _ => None,
    };
    let meta = StartupSocialMeta::from_value(&v);
    Ok((profile, bundle, meta))
}

pub fn push_remote_state_v2(
    base_url: &str,
    id: &str,
    pin_hash: &str,
    bundle: &ProfileSyncBundle,
    base_rev: Option<u64>,
    timeout_secs: u64,
    force: bool,
) -> Result<PushStateOutcome> {
    let url = format!("{}/state/put", base_url.trim_end_matches('/'));
    let mut payload = serde_json::json!({
        "id": id,
        "pin_hash": pin_hash,
        "state": bundle,
        "force": force,
    });
    if let Some(r) = base_rev {
        payload["base_rev"] = serde_json::json!(r);
    }
    let agent = sync_agent_with_timeout(timeout_secs.min(8), timeout_secs);
    match agent
        .post(&url)
        .set("Content-Type", "application/json")
        .set("Accept", "application/json")
        .send_string(&payload.to_string())
    {
        Ok(resp) => {
            let text = resp.into_string()?;
            let v: serde_json::Value = serde_json::from_str(&text)
                .with_context(|| format!("Invalid JSON from {url}"))?;
            let throttled = v
                .get("throttled")
                .and_then(|t| t.as_bool())
                .unwrap_or(false);
            let default_rev = if throttled {
                base_rev.unwrap_or(bundle.rev)
            } else {
                bundle.rev + 1
            };
            let rev = v.get("rev").and_then(|r| r.as_u64()).unwrap_or(default_rev);
            let updated_at = v
                .get("updated_at")
                .and_then(|u| u.as_u64())
                .unwrap_or(bundle.updated_at);
            Ok(PushStateOutcome::Pushed {
                rev,
                updated_at,
                throttled,
            })
        }
        Err(ureq::Error::Status(409, resp)) => {
            let body = resp.into_string().unwrap_or_default();
            let remote_state = serde_json::from_str::<serde_json::Value>(&body)
                .ok()
                .and_then(|v| v.get("state").cloned())
                .filter(|s| !s.is_null())
                .and_then(|s| serde_json::from_value::<ProfileSyncBundle>(s).ok());
            Ok(PushStateOutcome::Conflict { remote_state })
        }
        Err(ureq::Error::Status(_, resp)) => Err(parse_sync_error(resp, "Server error")),
        Err(other) => Err(anyhow!("Could not reach sync server ({other})")),
    }
}

pub fn sync_profile_bidirectional(
    base_url: &str,
    profile_id: &str,
    pin_hash: &str,
    timeout_secs: u64,
) -> Result<SyncOutcome> {
    sync_profile_bidirectional_ex(base_url, profile_id, pin_hash, timeout_secs, true)
}

pub fn sync_profile_bidirectional_ex(
    base_url: &str,
    profile_id: &str,
    pin_hash: &str,
    timeout_secs: u64,
    force: bool,
) -> Result<SyncOutcome> {
    if profile_id == ADMIN_USER_ID {
        migrate_legacy_keera_state_if_needed();
    }
    let (remote_profile, mut remote_opt, remote_meta) =
        match fetch_remote_state_with_timeout(base_url, profile_id, pin_hash, timeout_secs) {
            Ok((p, b, m)) => (p, b, Some(m)),
            Err(e) => {
                // Backwards compatibility if remote Worker hasn't been updated with /state/get yet
                let msg = e.to_string();
                if msg.contains("HTTP 404") || msg.contains("Not found") {
                    let (p, b, m) = remote_login_and_fetch_state_ex(base_url, profile_id, pin_hash)?;
                    (Some(p), b, Some(m))
                } else {
                    return Err(e);
                }
            }
        };

    for _attempt in 0..3 {
        let local = collect_local_bundle(profile_id);
        match remote_opt {
            Some(ref remote) => {
                let mut merged = merge_bundles(&local, remote);
                let pulled_changes = !bundles_semantically_equal(&local, &merged);
                if pulled_changes {
                    apply_merged_bundle(profile_id, &merged, remote.rev)?;
                } else {
                    let mut snap = ProfileSyncSnapshot::load_from(
                        &profile_root_dir(profile_id).join("sync-snapshot.json"),
                    );
                    if snap.rev != remote.rev {
                        snap.rev = remote.rev;
                        let _ = snap.save_to(
                            &profile_root_dir(profile_id).join("sync-snapshot.json"),
                        );
                    }
                }

                let needs_push = !bundles_semantically_equal(&merged, remote)
                    || remote.schema_version < PROFILE_SYNC_SCHEMA_V2;
                if !needs_push {
                    return Ok(SyncOutcome {
                        pulled_changes,
                        pushed: false,
                        throttled: false,
                        profile: remote_profile.clone(),
                        meta: remote_meta.clone(),
                    });
                }

                merged.updated_at = unix_now().max(merged.updated_at);
                match push_remote_state_v2(
                    base_url,
                    profile_id,
                    pin_hash,
                    &merged,
                    Some(remote.rev),
                    timeout_secs,
                    force,
                )? {
                    PushStateOutcome::Pushed {
                        rev,
                        updated_at,
                        throttled,
                    } => {
                        merged.updated_at = updated_at;
                        apply_merged_bundle(profile_id, &merged, rev)?;
                        return Ok(SyncOutcome {
                            pulled_changes,
                            pushed: !throttled,
                            throttled,
                            profile: remote_profile.clone(),
                            meta: remote_meta.clone(),
                        });
                    }
                    PushStateOutcome::Conflict { remote_state } => {
                        remote_opt = match remote_state {
                            Some(s) => Some(s),
                            None => fetch_remote_state_with_timeout(
                                base_url,
                                profile_id,
                                pin_hash,
                                timeout_secs,
                            )?
                            .1,
                        };
                        continue;
                    }
                }
            }
            None => {
                if !local.has_any_data() {
                    return Ok(SyncOutcome {
                        pulled_changes: false,
                        pushed: false,
                        throttled: false,
                        profile: remote_profile.clone(),
                        meta: remote_meta.clone(),
                    });
                }
                let mut payload = local.clone();
                payload.schema_version = PROFILE_SYNC_SCHEMA_V2;
                payload.updated_at = unix_now().max(payload.updated_at);
                match push_remote_state_v2(
                    base_url,
                    profile_id,
                    pin_hash,
                    &payload,
                    Some(0),
                    timeout_secs,
                    force,
                )? {
                    PushStateOutcome::Pushed {
                        rev,
                        updated_at,
                        throttled,
                    } => {
                        payload.updated_at = updated_at;
                        apply_merged_bundle(profile_id, &payload, rev)?;
                        return Ok(SyncOutcome {
                            pulled_changes: false,
                            pushed: !throttled,
                            throttled,
                            profile: remote_profile.clone(),
                            meta: remote_meta.clone(),
                        });
                    }
                    PushStateOutcome::Conflict { remote_state } => {
                        remote_opt = match remote_state {
                            Some(s) => Some(s),
                            None => fetch_remote_state_with_timeout(
                                base_url,
                                profile_id,
                                pin_hash,
                                timeout_secs,
                            )?
                            .1,
                        };
                        continue;
                    }
                }
            }
        }
    }

    bail!("Cloud sync conflict persisted after retries")
}

pub fn push_admin_accounts(
    base_url: &str,
    admin_pin_hash: &str,
    accounts: &[AccountProfile],
) -> Result<()> {
    push_admin_accounts_as(base_url, ADMIN_USER_ID, admin_pin_hash, accounts)
}

pub fn push_admin_accounts_as(
    base_url: &str,
    admin_id: &str,
    admin_pin_hash: &str,
    accounts: &[AccountProfile],
) -> Result<()> {
    let url = format!("{}/admin/accounts", base_url.trim_end_matches('/'));
    let norm_hash = admin_pin_hash.trim().to_ascii_lowercase();
    let payload = serde_json::json!({
        "id": normalize_username(admin_id),
        "pin_hash": norm_hash,
        "admin_pin_hash": norm_hash,
        "accounts": accounts,
    });
    let v = post_json(&url, &payload)?;
    if v.get("ok").and_then(|b| b.as_bool()) == Some(true) {
        Ok(())
    } else {
        bail!("Failed updating accounts on sync server")
    }
}

pub fn fetch_social_inbox(
    base_url: &str,
    id: &str,
    pin_hash: &str,
) -> Result<SocialInboxPayload> {
    let url = format!("{}/social/inbox", base_url.trim_end_matches('/'));
    let payload = serde_json::json!({
        "id": normalize_username(id),
        "pin_hash": pin_hash.trim().to_ascii_lowercase(),
    });
    let v = post_json(&url, &payload)?;
    let inbox: SocialInboxPayload =
        serde_json::from_value(v).context("Malformed social inbox response")?;
    Ok(inbox)
}

pub fn send_friend_request(
    base_url: &str,
    id: &str,
    pin_hash: &str,
    target_username: &str,
) -> Result<String> {
    let url = format!("{}/friends/request", base_url.trim_end_matches('/'));
    let payload = serde_json::json!({
        "id": normalize_username(id),
        "pin_hash": pin_hash.trim().to_ascii_lowercase(),
        "target_username": target_username.trim(),
    });
    let v = post_json(&url, &payload)?;
    Ok(v.get("status")
        .and_then(|s| s.as_str())
        .unwrap_or("pending")
        .to_string())
}

pub fn respond_friend_request(
    base_url: &str,
    id: &str,
    pin_hash: &str,
    friendship_id: i64,
    accept: bool,
) -> Result<()> {
    let url = format!("{}/friends/respond", base_url.trim_end_matches('/'));
    let payload = serde_json::json!({
        "id": normalize_username(id),
        "pin_hash": pin_hash.trim().to_ascii_lowercase(),
        "friendship_id": friendship_id,
        "action": if accept { "accept" } else { "reject" },
    });
    let _ = post_json(&url, &payload)?;
    Ok(())
}

pub fn remove_friend(
    base_url: &str,
    id: &str,
    pin_hash: &str,
    friend_id: &str,
) -> Result<()> {
    let url = format!("{}/friends/remove", base_url.trim_end_matches('/'));
    let payload = serde_json::json!({
        "id": normalize_username(id),
        "pin_hash": pin_hash.trim().to_ascii_lowercase(),
        "friend_id": normalize_username(friend_id),
    });
    let _ = post_json(&url, &payload)?;
    Ok(())
}

pub fn send_recommendations(
    base_url: &str,
    id: &str,
    pin_hash: &str,
    receiver_ids: &[String],
    anime: &crate::models::AnimeSearchResult,
    note: &str,
) -> Result<(usize, usize)> {
    let url = format!("{}/recommendations/send", base_url.trim_end_matches('/'));
    let media_type = if anime.is_movie() {
        "movie"
    } else if anime.is_series() {
        "series"
    } else {
        "anime"
    };
    let clean_note: String = note
        .replace(['\r', '\n'], " ")
        .trim()
        .chars()
        .take(80)
        .collect();
    let media_id = if anime.anilist_id.trim().is_empty() {
        anime.anime_id.trim()
    } else {
        anime.anilist_id.trim()
    };
    let normalized_receivers: Vec<String> = receiver_ids
        .iter()
        .map(|s| normalize_username(s))
        .filter(|s| !s.is_empty())
        .collect();
    let payload = serde_json::json!({
        "id": normalize_username(id),
        "pin_hash": pin_hash.trim().to_ascii_lowercase(),
        "receiver_ids": normalized_receivers,
        "media_id": media_id,
        "media_type": media_type,
        "title": anime.title,
        "poster_url": anime.cover_url,
        "note": clean_note,
    });
    let v = post_json(&url, &payload)?;
    let sent = v.get("sent_count").and_then(|n| n.as_u64()).unwrap_or(0) as usize;
    let skipped = v.get("skipped_count").and_then(|n| n.as_u64()).unwrap_or(0) as usize;
    Ok((sent, skipped))
}

pub fn mark_recommendations_read(
    base_url: &str,
    id: &str,
    pin_hash: &str,
    ids: &[i64],
    mark_all: bool,
) -> Result<usize> {
    let url = format!("{}/recommendations/read", base_url.trim_end_matches('/'));
    let payload = serde_json::json!({
        "id": normalize_username(id),
        "pin_hash": pin_hash.trim().to_ascii_lowercase(),
        "recommendation_ids": ids,
        "mark_all": mark_all,
    });
    let v = post_json(&url, &payload)?;
    Ok(v.get("unread_recommendations_count")
        .and_then(|n| n.as_u64())
        .unwrap_or(0) as usize)
}

pub fn delete_recommendation(
    base_url: &str,
    id: &str,
    pin_hash: &str,
    rec_id: i64,
) -> Result<usize> {
    let url = format!("{}/recommendations/delete", base_url.trim_end_matches('/'));
    let payload = serde_json::json!({
        "id": normalize_username(id),
        "pin_hash": pin_hash.trim().to_ascii_lowercase(),
        "recommendation_id": rec_id,
    });
    let v = post_json(&url, &payload)?;
    Ok(v.get("unread_recommendations_count")
        .and_then(|n| n.as_u64())
        .unwrap_or(0) as usize)
}

pub fn publish_broadcast(
    base_url: &str,
    id: &str,
    pin_hash: &str,
    title: &str,
    body: &str,
    action_label: &str,
    action_url: &str,
) -> Result<BroadcastMessage> {
    let url = format!("{}/admin/broadcast/publish", base_url.trim_end_matches('/'));
    let payload = serde_json::json!({
        "id": normalize_username(id),
        "pin_hash": pin_hash.trim().to_ascii_lowercase(),
        "title": title.trim(),
        "body": body.trim(),
        "action_label": action_label.trim(),
        "action_url": action_url.trim(),
    });
    let v = post_json(&url, &payload)?;
    let b: BroadcastMessage = serde_json::from_value(
        v.get("broadcast")
            .cloned()
            .context("Missing broadcast in response")?,
    )?;
    Ok(b)
}

pub fn clear_broadcast(base_url: &str, id: &str, pin_hash: &str) -> Result<()> {
    let url = format!("{}/admin/broadcast/clear", base_url.trim_end_matches('/'));
    let payload = serde_json::json!({
        "id": normalize_username(id),
        "pin_hash": pin_hash.trim().to_ascii_lowercase(),
    });
    let _ = post_json(&url, &payload)?;
    Ok(())
}

pub fn push_user_avatar(
    base_url: &str,
    id: &str,
    pin_hash: &str,
    avatar: Option<&str>,
) -> Result<PublicProfile> {
    let url = format!("{}/profile/avatar", base_url.trim_end_matches('/'));
    let payload = serde_json::json!({
        "id": id,
        "pin_hash": pin_hash,
        "avatar": avatar,
    });
    let v = post_json(&url, &payload)?;
    let profile: PublicProfile = serde_json::from_value(
        v.get("profile")
            .cloned()
            .context("Missing profile in avatar response")?,
    )?;
    Ok(profile)
}

pub fn push_user_pin(
    base_url: &str,
    id: &str,
    current_pin_hash: &str,
    new_pin_hash: &str,
) -> Result<PublicProfile> {
    let url = format!("{}/profile/pin", base_url.trim_end_matches('/'));
    let payload = serde_json::json!({
        "id": id,
        "pin_hash": current_pin_hash,
        "new_pin_hash": new_pin_hash,
    });
    let v = post_json(&url, &payload)?;
    let profile: PublicProfile = serde_json::from_value(
        v.get("profile")
            .cloned()
            .context("Missing profile in PIN update response")?,
    )?;
    Ok(profile)
}

pub struct BuiltinAvatar {
    pub id: &'static str,
    pub label: &'static str,
    pub bytes: &'static [u8],
}

pub const BUILTIN_AVATARS: &[BuiltinAvatar] = &[
    BuiltinAvatar {
        id: "crimson_blade",
        label: "Crimson Blade",
        bytes: include_bytes!("../assets/avatars/crimson_blade.jpg"),
    },
    BuiltinAvatar {
        id: "cyber_runner",
        label: "Cyber Runner",
        bytes: include_bytes!("../assets/avatars/cyber_runner.jpg"),
    },
    BuiltinAvatar {
        id: "kitsune_mask",
        label: "Kitsune",
        bytes: include_bytes!("../assets/avatars/kitsune_mask.jpg"),
    },
    BuiltinAvatar {
        id: "cozy_neko",
        label: "Cozy Neko",
        bytes: include_bytes!("../assets/avatars/cozy_neko.jpg"),
    },
    BuiltinAvatar {
        id: "moonlight_mage",
        label: "Moon Mage",
        bytes: include_bytes!("../assets/avatars/moonlight_mage.jpg"),
    },
    BuiltinAvatar {
        id: "storm_ronin",
        label: "Storm Ronin",
        bytes: include_bytes!("../assets/avatars/storm_ronin.jpg"),
    },
    BuiltinAvatar {
        id: "shadow_shinobi",
        label: "Shinobi",
        bytes: include_bytes!("../assets/avatars/shadow_shinobi.jpg"),
    },
    BuiltinAvatar {
        id: "starlight_rose",
        label: "Starlight",
        bytes: include_bytes!("../assets/avatars/starlight_rose.jpg"),
    },
];

pub fn preset_avatar_value(preset_id: &str) -> String {
    format!("preset:{preset_id}")
}

/// Decodes raw image bytes from a stored `preset:<id>` or `custom:<base64>` avatar string.
pub fn decode_avatar_image_bytes(avatar: &str) -> Option<Vec<u8>> {
    if let Some(preset_id) = avatar.strip_prefix("preset:") {
        return BUILTIN_AVATARS
            .iter()
            .find(|a| a.id == preset_id)
            .map(|a| a.bytes.to_vec());
    }
    if let Some(b64) = avatar.strip_prefix("custom:") {
        return base64_decode(b64);
    }
    None
}

/// Loads an uploaded image file, center-crops it square, resizes to 160x160 JPEG, and encodes it.
pub fn encode_custom_avatar_from_path(path: &Path) -> Result<String> {
    let bytes = std::fs::read(path)
        .with_context(|| format!("Could not read image file {}", path.display()))?;
    encode_custom_avatar_from_bytes(&bytes)
}

/// Decodes raw image bytes, center-crops square, resizes to 160x160 JPEG, and encodes as `custom:<base64>`.
pub fn encode_custom_avatar_from_bytes(raw_bytes: &[u8]) -> Result<String> {
    let img = image::load_from_memory(raw_bytes)
        .context("Unsupported or invalid image file (use PNG, JPG, or WebP)")?;
    let (w, h) = (img.width(), img.height());
    if w == 0 || h == 0 {
        bail!("Image has zero dimensions");
    }
    let side = w.min(h);
    let x = (w - side) / 2;
    let y = (h - side) / 2;
    let cropped = img.crop_imm(x, y, side, side);
    let resized = cropped.resize_exact(160, 160, image::imageops::FilterType::Lanczos3);
    let rgb = resized.to_rgb8();

    let mut out = Vec::new();
    let mut enc = image::codecs::jpeg::JpegEncoder::new_with_quality(&mut out, 82);
    enc.encode(
        rgb.as_raw(),
        rgb.width(),
        rgb.height(),
        image::ExtendedColorType::Rgb8,
    )
    .context("Failed encoding profile photo")?;

    let b64 = base64_encode(&out);
    if b64.len() > 150_000 {
        bail!("Encoded profile photo is too large");
    }
    Ok(format!("custom:{b64}"))
}

/// Opens the desktop native file picker to select an avatar image.
pub fn pick_avatar_image_file() -> Result<Option<PathBuf>> {
    use std::process::Command;

    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x08000000;
        let ps = r#"Add-Type -AssemblyName System.Windows.Forms; $d = New-Object System.Windows.Forms.OpenFileDialog; $d.Title = 'Choose Profile Photo'; $d.Filter = 'Image Files|*.png;*.jpg;*.jpeg;*.webp;*.bmp'; if ($d.ShowDialog() -eq 'OK') { [Console]::Out.Write($d.FileName) }"#;
        let out = Command::new("powershell")
            .args(["-NoProfile", "-STA", "-Command", ps])
            .creation_flags(CREATE_NO_WINDOW)
            .output()
            .context("Failed launching Windows file picker")?;
        if out.status.success() {
            let p = String::from_utf8_lossy(&out.stdout).trim().to_string();
            return Ok((!p.is_empty()).then(|| PathBuf::from(p)));
        }
        return Ok(None);
    }

    #[cfg(not(windows))]
    {
        if crate::http::which_binary("zenity").is_some() {
            let out = Command::new("zenity")
                .args([
                    "--file-selection",
                    "--title=Choose Profile Photo",
                    "--file-filter=Image files (PNG, JPG, WebP) | *.png *.jpg *.jpeg *.webp *.PNG *.JPG *.JPEG *.WEBP",
                ])
                .output()
                .context("Failed launching zenity file picker")?;
            if out.status.success() {
                let p = String::from_utf8_lossy(&out.stdout).trim().to_string();
                return Ok((!p.is_empty()).then(|| PathBuf::from(p)));
            }
            return Ok(None);
        }
        if crate::http::which_binary("kdialog").is_some() {
            let out = Command::new("kdialog")
                .args([
                    "--getopenfilename",
                    ".",
                    "*.png *.jpg *.jpeg *.webp|Image Files",
                ])
                .output()
                .context("Failed launching kdialog file picker")?;
            if out.status.success() {
                let p = String::from_utf8_lossy(&out.stdout).trim().to_string();
                return Ok((!p.is_empty()).then(|| PathBuf::from(p)));
            }
            return Ok(None);
        }
        if crate::http::which_binary("yad").is_some() {
            let out = Command::new("yad")
                .args(["--file", "--title=Choose Profile Photo"])
                .output()
                .context("Failed launching yad file picker")?;
            if out.status.success() {
                let p = String::from_utf8_lossy(&out.stdout).trim().to_string();
                return Ok((!p.is_empty()).then(|| PathBuf::from(p)));
            }
            return Ok(None);
        }
        bail!("No native file picker (zenity/kdialog/yad) found — drag & drop an image onto this window instead.")
    }
}

/// Opens the desktop native folder picker to choose a downloads directory.
pub fn pick_download_directory(initial_dir: Option<&Path>) -> Result<Option<PathBuf>> {
    use std::process::Command;

    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x08000000;
        let init_esc = initial_dir
            .filter(|p| p.exists())
            .map(|p| p.to_string_lossy().replace('\'', "''"))
            .unwrap_or_default();
        let set_sel = if init_esc.is_empty() {
            String::new()
        } else {
            format!("$d.SelectedPath = '{init_esc}'; ")
        };
        let ps = format!(
            "Add-Type -AssemblyName System.Windows.Forms; $d = New-Object System.Windows.Forms.FolderBrowserDialog; $d.Description = 'Choose Download Folder'; $d.ShowNewFolderButton = $true; {set_sel}if ($d.ShowDialog() -eq 'OK') {{ [Console]::Out.Write($d.SelectedPath) }}"
        );
        let out = Command::new("powershell")
            .args(["-NoProfile", "-STA", "-Command", &ps])
            .creation_flags(CREATE_NO_WINDOW)
            .output()
            .context("Failed launching Windows folder picker")?;
        if out.status.success() {
            let p = String::from_utf8_lossy(&out.stdout).trim().to_string();
            return Ok((!p.is_empty()).then(|| PathBuf::from(p)));
        }
        return Ok(None);
    }

    #[cfg(not(windows))]
    {
        let start_arg = initial_dir
            .filter(|p| p.exists())
            .map(|p| p.to_string_lossy().into_owned())
            .unwrap_or_else(|| ".".to_string());
        if crate::http::which_binary("zenity").is_some() {
            let mut cmd = Command::new("zenity");
            cmd.args([
                "--file-selection",
                "--directory",
                "--title=Choose Download Folder",
            ]);
            if initial_dir.is_some_and(|p| p.exists()) {
                cmd.arg(format!("--filename={}/", start_arg.trim_end_matches('/')));
            }
            let out = cmd.output().context("Failed launching zenity folder picker")?;
            if out.status.success() {
                let p = String::from_utf8_lossy(&out.stdout).trim().to_string();
                return Ok((!p.is_empty()).then(|| PathBuf::from(p)));
            }
            return Ok(None);
        }
        if crate::http::which_binary("kdialog").is_some() {
            let out = Command::new("kdialog")
                .args(["--getexistingdirectory", &start_arg])
                .output()
                .context("Failed launching kdialog folder picker")?;
            if out.status.success() {
                let p = String::from_utf8_lossy(&out.stdout).trim().to_string();
                return Ok((!p.is_empty()).then(|| PathBuf::from(p)));
            }
            return Ok(None);
        }
        if crate::http::which_binary("yad").is_some() {
            let out = Command::new("yad")
                .args(["--file", "--directory", "--title=Choose Download Folder"])
                .output()
                .context("Failed launching yad folder picker")?;
            if out.status.success() {
                let p = String::from_utf8_lossy(&out.stdout).trim().to_string();
                return Ok((!p.is_empty()).then(|| PathBuf::from(p)));
            }
            return Ok(None);
        }
        bail!("No native folder picker (zenity/kdialog/yad) found — type or paste the folder path manually.")
    }
}

fn base64_encode(input: &[u8]) -> String {
    const TABLE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity(input.len().div_ceil(3) * 4);
    for chunk in input.chunks(3) {
        let b0 = chunk[0] as u32;
        let b1 = if chunk.len() > 1 { chunk[1] as u32 } else { 0 };
        let b2 = if chunk.len() > 2 { chunk[2] as u32 } else { 0 };
        let n = (b0 << 16) | (b1 << 8) | b2;
        out.push(TABLE[((n >> 18) & 0x3F) as usize] as char);
        out.push(TABLE[((n >> 12) & 0x3F) as usize] as char);
        out.push(if chunk.len() > 1 {
            TABLE[((n >> 6) & 0x3F) as usize] as char
        } else {
            '='
        });
        out.push(if chunk.len() > 2 {
            TABLE[(n & 0x3F) as usize] as char
        } else {
            '='
        });
    }
    out
}

fn base64_decode(input: &str) -> Option<Vec<u8>> {
    let clean: Vec<u8> = input
        .bytes()
        .filter(|b| !b.is_ascii_whitespace())
        .collect();
    if clean.len() % 4 != 0 {
        return None;
    }
    let val = |b: u8| -> Option<u32> {
        match b {
            b'A'..=b'Z' => Some((b - b'A') as u32),
            b'a'..=b'z' => Some((b - b'a' + 26) as u32),
            b'0'..=b'9' => Some((b - b'0' + 52) as u32),
            b'+' => Some(62),
            b'/' => Some(63),
            _ => None,
        }
    };
    let mut out = Vec::with_capacity((clean.len() / 4) * 3);
    for chunk in clean.chunks_exact(4) {
        let a = val(chunk[0])?;
        let b = val(chunk[1])?;
        let c = if chunk[2] == b'=' { 0 } else { val(chunk[2])? };
        let d = if chunk[3] == b'=' { 0 } else { val(chunk[3])? };
        let n = (a << 18) | (b << 12) | (c << 6) | d;
        out.push(((n >> 16) & 0xFF) as u8);
        if chunk[2] != b'=' {
            out.push(((n >> 8) & 0xFF) as u8);
        }
        if chunk[3] != b'=' {
            out.push((n & 0xFF) as u8);
        }
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn temp_dir(label: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!(
            "ani_gui_accounts_test_{label}_{}",
            unix_now()
        ));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn seeds_keera_admin_and_verifies_four_digit_pins() {
        let store = AccountsStore::default();
        assert_eq!(store.profiles.len(), 1);
        assert_eq!(store.profiles[0].id, "keera");
        assert_eq!(store.profiles[0].name, "Keera");
        assert!(store.profiles[0].is_admin);
        assert!(store.verify_pin("keera", "0000"));
        assert!(!store.verify_pin("keera", "1234"));
        assert!(!store.verify_pin("keera", "123"));
        assert!(!store.verify_pin("keera", "abcd"));
    }

    #[test]
    fn admin_can_add_rename_change_pin_and_delete_users() {
        let mut store = AccountsStore::default();
        let ali = store.add_user("Ali", "2580").unwrap();
        assert!(!ali.is_admin);
        assert!(store.verify_pin(&ali.id, "2580"));

        store.rename_user(&ali.id, "Ali HD").unwrap();
        assert_eq!(store.find(&ali.id).unwrap().name, "Ali HD");
        // Stable profile ID keeps PIN working after rename
        assert!(store.verify_pin(&ali.id, "2580"));

        store.change_pin(&ali.id, "9911").unwrap();
        assert!(!store.verify_pin(&ali.id, "2580"));
        assert!(store.verify_pin(&ali.id, "9911"));

        store.change_pin("keera", "4321").unwrap();
        assert!(store.verify_pin("keera", "4321"));
        assert!(!store.find("keera").unwrap().using_default_pin);

        assert!(store.delete_user("keera").is_err());
        store.delete_user(&ali.id).unwrap();
        assert!(store.find(&ali.id).is_none());
    }

    #[test]
    fn profile_bundle_round_trip_preserves_library_history_and_resume() {
        let root = temp_dir("bundle");
        let mut resume_files = BTreeMap::new();
        resume_files.insert("al_101_ep_4.conf".to_string(), "pos=320.5\n".to_string());
        let bundle = ProfileSyncBundle {
            profile_id: "ali".to_string(),
            schema_version: PROFILE_SYNC_SCHEMA_V2,
            rev: 1,
            updated_at: 1_700_000_000,
            library_json: Some("{\"version\":1}".to_string()),
            ani_hsts: Some("4\t101:test:1\tTest Show\t1700000000\n".to_string()),
            cw_hidden_json: Some("{}".to_string()),
            resume_files,
            resume_tombstones: BTreeMap::new(),
        };

        apply_merged_bundle_to(&root, &bundle, bundle.rev).unwrap();
        let collected = collect_local_bundle_from(&root, "ali");
        assert_eq!(collected.library_json, bundle.library_json);
        assert_eq!(collected.ani_hsts, bundle.ani_hsts);
        assert_eq!(collected.cw_hidden_json, bundle.cw_hidden_json);
        assert_eq!(collected.resume_files, bundle.resume_files);

        let _ = std::fs::remove_dir_all(&root);
    }

    #[test]
    fn empty_windows_local_state_never_wipes_remote_linux_state() {
        let empty_windows = ProfileSyncBundle {
            profile_id: "keera".to_string(),
            schema_version: PROFILE_SYNC_SCHEMA_V2,
            rev: 0,
            updated_at: 1_900_000_000, // Even with a newer local timestamp!
            library_json: Some(serde_json::to_string(&LibraryState::default()).unwrap()),
            ani_hsts: Some(String::new()),
            cw_hidden_json: Some("{}".to_string()),
            resume_files: BTreeMap::new(),
            resume_tombstones: BTreeMap::new(),
        };
        assert!(!empty_windows.has_any_data());

        let mut linux_lib = LibraryState::default();
        linux_lib.set_status_list("167152", crate::library::LIST_WATCHING).unwrap();
        linux_lib.toggle_collection_item("167152", "favorites").unwrap();
        let mut linux_resumes = BTreeMap::new();
        linux_resumes.insert(
            "al_167152_ep_9.conf".to_string(),
            "pos=410.00\nduration=1420.00\nsaved_at=1796000000\npos_str=06:50\n".to_string(),
        );
        let remote_linux = ProfileSyncBundle {
            profile_id: "keera".to_string(),
            schema_version: 0, // Even v1 remote!
            rev: 0,
            updated_at: 1_796_000_000,
            library_json: Some(serde_json::to_string(&linux_lib).unwrap()),
            ani_hsts: Some("9\tal:167152\tSentenced to Be a Hero\t1796000000\n".to_string()),
            cw_hidden_json: None,
            resume_files: linux_resumes,
            resume_tombstones: BTreeMap::new(),
        };

        let merged = merge_bundles(&empty_windows, &remote_linux);
        assert!(merged.ani_hsts.as_deref().unwrap().contains("167152"));
        assert!(merged.resume_files.contains_key("al_167152_ep_9.conf"));
        let merged_lib: LibraryState =
            serde_json::from_str(merged.library_json.as_deref().unwrap()).unwrap();
        assert_eq!(
            merged_lib.status_list_for("167152").unwrap().id,
            crate::library::LIST_WATCHING
        );
        assert!(merged_lib.is_in_collection("167152", "favorites"));
    }

    #[test]
    fn merges_per_episode_resume_and_propagates_finished_tombstones() {
        let root = temp_dir("tombstones");
        let mut initial_resumes = BTreeMap::new();
        initial_resumes.insert(
            "al_21_ep_5.conf".to_string(),
            "pos=200.0\nduration=1400.0\nsaved_at=1700000100\npos_str=03:20\n".to_string(),
        );
        initial_resumes.insert(
            "al_99_ep_1.conf".to_string(),
            "pos=100.0\nduration=1400.0\nsaved_at=1700000100\npos_str=01:40\n".to_string(),
        );
        let initial = ProfileSyncBundle {
            profile_id: "keera".to_string(),
            schema_version: PROFILE_SYNC_SCHEMA_V2,
            rev: 1,
            updated_at: 1_700_000_100,
            library_json: None,
            ani_hsts: None,
            cw_hidden_json: None,
            resume_files: initial_resumes,
            resume_tombstones: BTreeMap::new(),
        };
        apply_merged_bundle_to(&root, &initial, 1).unwrap();

        // Simulate mpv finishing Ep 5 locally and deleting al_21_ep_5.conf
        std::fs::remove_file(root.join("mpv/resume/al_21_ep_5.conf")).unwrap();
        let local_after_finish = collect_local_bundle_from(&root, "keera");
        assert!(local_after_finish
            .resume_tombstones
            .contains_key("al_21_ep_5.conf"));

        // Remote still has old al_21_ep_5.conf AND a newer timestamp on al_99_ep_1.conf
        let mut remote_resumes = BTreeMap::new();
        remote_resumes.insert(
            "al_21_ep_5.conf".to_string(),
            "pos=200.0\nduration=1400.0\nsaved_at=1700000100\npos_str=03:20\n".to_string(),
        );
        remote_resumes.insert(
            "al_99_ep_1.conf".to_string(),
            "pos=750.0\nduration=1400.0\nsaved_at=1700000900\npos_str=12:30\n".to_string(),
        );
        let remote = ProfileSyncBundle {
            profile_id: "keera".to_string(),
            schema_version: PROFILE_SYNC_SCHEMA_V2,
            rev: 2,
            updated_at: 1_700_000_900,
            library_json: None,
            ani_hsts: None,
            cw_hidden_json: None,
            resume_files: remote_resumes,
            resume_tombstones: BTreeMap::new(),
        };

        let merged = merge_bundles(&local_after_finish, &remote);
        assert!(!merged.resume_files.contains_key("al_21_ep_5.conf"));
        assert!(merged.resume_tombstones.contains_key("al_21_ep_5.conf"));
        assert!(merged
            .resume_files
            .get("al_99_ep_1.conf")
            .unwrap()
            .contains("pos=750.0"));

        let _ = std::fs::remove_dir_all(&root);
    }

    #[test]
    fn encodes_custom_avatar_and_decodes_builtin_presets() {
        for preset in BUILTIN_AVATARS {
            let val = preset_avatar_value(preset.id);
            let bytes = decode_avatar_image_bytes(&val).expect("preset bytes");
            assert!(!bytes.is_empty());
        }
        let sample = BUILTIN_AVATARS[0].bytes;
        let custom = encode_custom_avatar_from_bytes(sample).unwrap();
        assert!(custom.starts_with("custom:"));
        let decoded = decode_avatar_image_bytes(&custom).unwrap();
        let img = image::load_from_memory(&decoded).unwrap();
        assert_eq!(img.width(), 160);
        assert_eq!(img.height(), 160);
    }

    #[test]
    fn saved_session_encrypts_at_rest_and_round_trips() {
        let dir = temp_dir("session");
        let path = dir.join("session.dat");
        let pub_prof = PublicProfile {
            id: "sami".to_string(),
            name: "Sami".to_string(),
            is_admin: false,
            using_default_pin: false,
            avatar: Some("preset:crimson_blade".to_string()),
            updated_at: 1_700_000_000,
        };
        let pin_hash = hash_pin("sami", "4829");
        let session = SavedSession::new(pub_prof.clone(), pin_hash.clone());
        session.save_to(&path).unwrap();

        // Raw file must be encrypted (must not contain plaintext profile_id or pin_hash)
        let raw_bytes = std::fs::read(&path).unwrap();
        let raw_lossy = String::from_utf8_lossy(&raw_bytes);
        assert!(!raw_lossy.contains(&pin_hash));
        assert!(!raw_lossy.contains("crimson_blade"));

        // Decryption returns exact session
        let loaded = SavedSession::load_from(&path).expect("decrypt session");
        assert_eq!(loaded.profile_id, "sami");
        assert_eq!(loaded.pin_hash, pin_hash);
        assert_eq!(loaded.profile, pub_prof);

        // Tampering fails authentication cleanly
        let mut tampered = raw_bytes.clone();
        let last = tampered.len() - 1;
        tampered[last] ^= 0xFF;
        std::fs::write(&path, &tampered).unwrap();
        assert!(SavedSession::load_from(&path).is_none());

        // Clear removes file
        SavedSession::clear_at(&path);
        assert!(!path.exists());
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn finds_account_by_id_or_display_name_case_insensitively() {
        let mut store = AccountsStore::default();
        let ali = store.add_user("Ali HD", "2580").unwrap();
        assert_eq!(store.find_by_username("keera").unwrap().id, "keera");
        assert_eq!(store.find_by_username("KEERA").unwrap().id, "keera");
        assert_eq!(store.find_by_username("ali hd").unwrap().id, ali.id);
        assert_eq!(store.find_by_username(&ali.id).unwrap().id, ali.id);
        assert!(store.find_by_username("unknown_user").is_none());
        assert!(store.find_by_username("   ").is_none());
    }

    #[test]
    fn sync_config_rejects_cleartext_http_urls() {
        let http_cfg = SyncConfig {
            server_url: "http://example.com/".to_string(),
        };
        assert_eq!(http_cfg.normalized_url(), None);

        let https_cfg = SyncConfig {
            server_url: "https://ani-gui-sync.example.workers.dev/".to_string(),
        };
        assert_eq!(
            https_cfg.normalized_url().as_deref(),
            Some("https://ani-gui-sync.example.workers.dev")
        );
    }

    #[test]
    fn deduplicates_playback_sync_within_two_seconds() {
        let prev = ("167152".to_string(), "9".to_string(), 120.0, false);
        assert!(should_skip_playback_sync(Some(&prev), "167152", "9", 121.5, false));
        assert!(!should_skip_playback_sync(Some(&prev), "167152", "9", 122.1, false));
        assert!(!should_skip_playback_sync(Some(&prev), "167152", "10", 120.0, false));
        assert!(!should_skip_playback_sync(Some(&prev), "999", "9", 120.0, false));
        assert!(!should_skip_playback_sync(Some(&prev), "167152", "9", 120.5, true));
        let completed_prev = ("167152".to_string(), "9".to_string(), 1300.0, true);
        assert!(should_skip_playback_sync(
            Some(&completed_prev),
            "167152",
            "9",
            1310.0,
            true
        ));
        assert!(!should_skip_playback_sync(None, "167152", "9", 120.0, false));
    }

    #[test]
    fn normalizes_arabic_indic_and_persian_digits_in_pins_and_usernames() {
        assert_eq!(normalize_pin_digits(" ٠١٢٣ "), "0123");
        assert_eq!(normalize_pin_digits("۰۴۸۹"), "0489");
        assert!(is_valid_pin("١٢٣٤"));
        assert!(is_valid_pin("۹۸۷۶"));
        assert_eq!(hash_pin("keera", "١٢٣٤"), hash_pin("keera", "1234"));
        assert_eq!(normalize_username("  KeErA  "), "keera");

        let store = AccountsStore::default();
        assert!(store.verify_pin("keera", "٠٠٠٠"));
        assert!(store.verify_pin("keera", "۰۰۰۰"));
        assert_eq!(store.find_by_username("  KEERA ").unwrap().id, "keera");
    }

    #[test]
    fn merge_public_profiles_preserves_cached_pin_hash_across_updates() {
        let mut store = AccountsStore::default();
        let ali = store.add_user("Ali", "2580").unwrap();
        let pub_newer = PublicProfile {
            id: ali.id.clone(),
            name: "Ali Updated".to_string(),
            is_admin: false,
            using_default_pin: false,
            avatar: Some("preset:kitsune_mask".to_string()),
            updated_at: ali.updated_at + 1000,
        };
        store.merge_public_profiles(&[pub_newer]);
        assert!(store.verify_pin(&ali.id, "2580"));
    }
}
