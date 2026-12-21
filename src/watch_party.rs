use crate::accounts::global_ani_dir;
use crate::miruro::{extract_anilist_id, extract_mal_id, select_quality_index};
use crate::models::{
    AnimeSearchResult, MediaKind, PlaybackSession, StreamCandidate, WatchMode,
};
use crate::player::mpv_ipc_socket_for_anilist_id;
use anyhow::{Context, Result, anyhow, bail};
use crossbeam_channel::{Receiver, Sender, unbounded};
use ring::rand::{SecureRandom, SystemRandom};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use std::collections::HashMap;
use std::io::{BufRead, BufReader, Write};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicI64, AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::thread;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

pub const FIREBASE_API_KEY: &str = "AIzaSyDz4rgzkgarJ1xCse7B7vSRaa-DV8JfQao";
pub const FIREBASE_DATABASE_URL: &str =
    "https://ema-party-867cb-default-rtdb.europe-west1.firebasedatabase.app";
pub const DRIFT_TOLERANCE_SECS: f64 = 2.0;
pub const WAIT_FOR_ME_MESSAGE: &str = "انتظروني";

const ROOM_CODE_ALPHABET: &[u8] = b"ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

static SERVER_CLOCK_OFFSET_MS: AtomicI64 = AtomicI64::new(0);
static SERVER_CLOCK_SV_CALIBRATED: AtomicBool = AtomicBool::new(false);
static AUTH_CACHE_LOCK: OnceLock<Mutex<Option<FirebaseAuthSession>>> = OnceLock::new();

fn auth_cache() -> &'static Mutex<Option<FirebaseAuthSession>> {
    AUTH_CACHE_LOCK.get_or_init(|| Mutex::new(None))
}

pub fn local_now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or(Duration::ZERO)
        .as_millis() as i64
}

pub fn local_now_sec() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or(Duration::ZERO)
        .as_secs()
}

pub fn now_server_ms() -> i64 {
    local_now_ms().saturating_add(SERVER_CLOCK_OFFSET_MS.load(Ordering::Relaxed))
}

#[allow(dead_code)]
pub fn server_clock_offset_ms() -> i64 {
    SERVER_CLOCK_OFFSET_MS.load(Ordering::Relaxed)
}

fn calibrate_from_server_timestamp(server_ts_ms: i64, rtt_midpoint_local_ms: i64) {
    if server_ts_ms > 1_500_000_000_000 {
        let offset = server_ts_ms.saturating_sub(rtt_midpoint_local_ms);
        SERVER_CLOCK_OFFSET_MS.store(offset, Ordering::Relaxed);
        SERVER_CLOCK_SV_CALIBRATED.store(true, Ordering::Relaxed);
    }
}

fn calibrate_from_http_date_header(date_hdr: Option<&str>, rtt_midpoint_local_ms: i64) {
    if SERVER_CLOCK_SV_CALIBRATED.load(Ordering::Relaxed) {
        return;
    }
    if let Some(raw) = date_hdr {
        if let Some(server_ms) = parse_http_date_to_epoch_ms(raw) {
            let offset = server_ms.saturating_sub(rtt_midpoint_local_ms);
            SERVER_CLOCK_OFFSET_MS.store(offset, Ordering::Relaxed);
        }
    }
}

/// Parses standard IMF-fixdate / RFC 1123 HTTP `Date` header (e.g. `Mon, 07 Dec 2026 06:16:00 GMT`)
/// into Unix epoch milliseconds without external date crates.
pub fn parse_http_date_to_epoch_ms(raw: &str) -> Option<i64> {
    let trimmed = raw.trim();
    let after_comma = trimmed
        .split_once(',')
        .map(|(_, rest)| rest.trim())
        .unwrap_or(trimmed);
    let parts: Vec<&str> = after_comma.split_whitespace().collect();
    if parts.len() < 4 {
        return None;
    }
    let day: i64 = parts[0].parse().ok()?;
    let month: i64 = match parts[1].to_ascii_lowercase().as_str() {
        "jan" => 1,
        "feb" => 2,
        "mar" => 3,
        "apr" => 4,
        "may" => 5,
        "jun" => 6,
        "jul" => 7,
        "aug" => 8,
        "sep" => 9,
        "oct" => 10,
        "nov" => 11,
        "dec" => 12,
        _ => return None,
    };
    let year: i64 = parts[2].parse().ok()?;
    let hms: Vec<&str> = parts[3].split(':').collect();
    if hms.len() != 3 {
        return None;
    }
    let hour: i64 = hms[0].parse().ok()?;
    let min: i64 = hms[1].parse().ok()?;
    let sec: i64 = hms[2].parse().ok()?;
    if !(1..=31).contains(&day)
        || !(1970..=9999).contains(&year)
        || !(0..=23).contains(&hour)
        || !(0..=59).contains(&min)
        || !(0..=60).contains(&sec)
    {
        return None;
    }
    // Howard Hinnant civil-from-days inverse (days_from_civil)
    let y = year - i64::from(month <= 2);
    let era = if y >= 0 { y } else { y - 399 } / 400;
    let yoe = y - era * 400;
    let m_adj = if month > 2 { month - 3 } else { month + 9 };
    let doy = (153 * m_adj + 2) / 5 + day - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    let days = era * 146_097 + doe - 719_468;
    let total_secs = days * 86_400 + hour * 3_600 + min * 60 + sec.min(59);
    Some(total_secs * 1_000)
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct FirebaseAuthSession {
    pub uid: String,
    pub id_token: String,
    pub refresh_token: String,
    pub expires_at_sec: u64,
}

fn firebase_auth_file_path() -> PathBuf {
    global_ani_dir().join("firebase-anon-auth.json")
}

fn load_cached_firebase_auth() -> Option<FirebaseAuthSession> {
    if let Ok(guard) = auth_cache().lock() {
        if let Some(ref s) = *guard {
            return Some(s.clone());
        }
    }
    let path = firebase_auth_file_path();
    let raw = std::fs::read_to_string(path).ok()?;
    let parsed: FirebaseAuthSession = serde_json::from_str(&raw).ok()?;
    if parsed.uid.trim().is_empty() || parsed.refresh_token.trim().is_empty() {
        return None;
    }
    if let Ok(mut guard) = auth_cache().lock() {
        *guard = Some(parsed.clone());
    }
    Some(parsed)
}

fn save_cached_firebase_auth(session: &FirebaseAuthSession) {
    if let Ok(mut guard) = auth_cache().lock() {
        *guard = Some(session.clone());
    }
    let path = firebase_auth_file_path();
    if let Some(parent) = path.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    if let Ok(text) = serde_json::to_string_pretty(session) {
        let tmp = path.with_extension("json.tmp");
        if std::fs::write(&tmp, text).is_ok() {
            let _ = std::fs::rename(&tmp, &path);
        }
    }
}

fn firebase_http_agent(read_timeout_secs: u64) -> ureq::Agent {
    ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(8))
        .timeout_read(Duration::from_secs(read_timeout_secs))
        .user_agent("e-ma-watchparty/2.0")
        .build()
}

pub fn ensure_firebase_auth(force_refresh: bool) -> Result<FirebaseAuthSession> {
    let now = local_now_sec();
    if let Some(cached) = load_cached_firebase_auth() {
        if !force_refresh
            && !cached.id_token.trim().is_empty()
            && cached.expires_at_sec > now.saturating_add(300)
        {
            return Ok(cached);
        }
        if !cached.refresh_token.trim().is_empty() {
            if let Ok(refreshed) = refresh_firebase_token(&cached.refresh_token) {
                save_cached_firebase_auth(&refreshed);
                return Ok(refreshed);
            }
        }
    }
    let fresh = sign_up_firebase_anonymous()?;
    save_cached_firebase_auth(&fresh);
    Ok(fresh)
}

fn sign_up_firebase_anonymous() -> Result<FirebaseAuthSession> {
    let url = format!(
        "https://identitytoolkit.googleapis.com/v1/accounts:signUp?key={}",
        FIREBASE_API_KEY.trim()
    );
    let agent = firebase_http_agent(12);
    let t0 = local_now_ms();
    let resp = agent
        .post(&url)
        .set("Content-Type", "application/json")
        .send_string(r#"{"returnSecureToken":true}"#)
        .map_err(|e| match e {
            ureq::Error::Status(code, r) => {
                let body = r.into_string().unwrap_or_default();
                anyhow!("Firebase Anonymous Auth failed (HTTP {code}): {body}")
            }
            other => anyhow!("Could not reach Firebase Auth ({other})"),
        })?;
    let t1 = local_now_ms();
    calibrate_from_http_date_header(resp.header("Date"), (t0 + t1) / 2);
    let text = resp.into_string()?;
    let v: Value = serde_json::from_str(&text).context("Invalid Firebase Auth JSON")?;
    let uid = v
        .get("localId")
        .and_then(|x| x.as_str())
        .unwrap_or("")
        .trim()
        .to_string();
    let id_token = v
        .get("idToken")
        .and_then(|x| x.as_str())
        .unwrap_or("")
        .trim()
        .to_string();
    let refresh_token = v
        .get("refreshToken")
        .and_then(|x| x.as_str())
        .unwrap_or("")
        .trim()
        .to_string();
    let expires_in: u64 = v
        .get("expiresIn")
        .and_then(|x| {
            x.as_str()
                .and_then(|s| s.parse::<u64>().ok())
                .or_else(|| x.as_u64())
        })
        .unwrap_or(3600);
    if uid.is_empty() || id_token.is_empty() {
        bail!("Firebase Auth response missing uid or idToken");
    }
    Ok(FirebaseAuthSession {
        uid,
        id_token,
        refresh_token,
        expires_at_sec: local_now_sec().saturating_add(expires_in),
    })
}

fn refresh_firebase_token(refresh_token: &str) -> Result<FirebaseAuthSession> {
    let url = format!(
        "https://securetoken.googleapis.com/v1/token?key={}",
        FIREBASE_API_KEY.trim()
    );
    let encoded_tok: String = percent_encoding::utf8_percent_encode(
        refresh_token.trim(),
        percent_encoding::NON_ALPHANUMERIC,
    )
    .to_string();
    let form_body = format!("grant_type=refresh_token&refresh_token={encoded_tok}");
    let agent = firebase_http_agent(12);
    let t0 = local_now_ms();
    let resp = agent
        .post(&url)
        .set("Content-Type", "application/x-www-form-urlencoded")
        .send_string(&form_body)
        .map_err(|e| match e {
            ureq::Error::Status(code, r) => {
                let body = r.into_string().unwrap_or_default();
                anyhow!("Firebase token refresh failed (HTTP {code}): {body}")
            }
            other => anyhow!("Could not reach Firebase token server ({other})"),
        })?;
    let t1 = local_now_ms();
    calibrate_from_http_date_header(resp.header("Date"), (t0 + t1) / 2);
    let text = resp.into_string()?;
    let v: Value = serde_json::from_str(&text).context("Invalid Firebase refresh JSON")?;
    let uid = v
        .get("user_id")
        .or_else(|| v.get("localId"))
        .and_then(|x| x.as_str())
        .unwrap_or("")
        .trim()
        .to_string();
    let id_token = v
        .get("id_token")
        .or_else(|| v.get("idToken"))
        .and_then(|x| x.as_str())
        .unwrap_or("")
        .trim()
        .to_string();
    let next_refresh = v
        .get("refresh_token")
        .or_else(|| v.get("refreshToken"))
        .and_then(|x| x.as_str())
        .unwrap_or(refresh_token)
        .trim()
        .to_string();
    let expires_in: u64 = v
        .get("expires_in")
        .or_else(|| v.get("expiresIn"))
        .and_then(|x| {
            x.as_str()
                .and_then(|s| s.parse::<u64>().ok())
                .or_else(|| x.as_u64())
        })
        .unwrap_or(3600);
    if uid.is_empty() || id_token.is_empty() {
        bail!("Firebase token refresh response missing user_id or id_token");
    }
    Ok(FirebaseAuthSession {
        uid,
        id_token,
        refresh_token: next_refresh,
        expires_at_sec: local_now_sec().saturating_add(expires_in),
    })
}

pub fn generate_room_code() -> String {
    let mut bytes = [0u8; 8];
    if SystemRandom::new().fill(&mut bytes).is_err() {
        let fallback = local_now_ms() as u64;
        for (i, b) in bytes.iter_mut().enumerate() {
            *b = ((fallback >> (i * 5)) & 0xFF) as u8;
        }
    }
    bytes
        .iter()
        .map(|b| ROOM_CODE_ALPHABET[(*b as usize) % ROOM_CODE_ALPHABET.len()] as char)
        .collect()
}

pub fn sanitize_avatar_for_rtdb(avatar: Option<&str>) -> String {
    let raw = avatar.unwrap_or("").trim();
    if raw.is_empty() || raw.len() > 256 {
        String::new()
    } else {
        raw.to_string()
    }
}

pub fn encode_source_id(mode: WatchMode, candidate: &StreamCandidate) -> String {
    format!(
        "{}|{}|{}",
        mode.as_str(),
        candidate.server.trim(),
        candidate.quality.trim()
    )
}

pub fn parse_watch_mode_from_source(source_id: Option<&str>, fallback: WatchMode) -> WatchMode {
    let Some(raw) = source_id.map(str::trim).filter(|s| !s.is_empty()) else {
        return fallback;
    };
    let first = raw.split('|').next().unwrap_or("").trim();
    if first.eq_ignore_ascii_case("dub") {
        WatchMode::Dub
    } else if first.eq_ignore_ascii_case("sub") {
        WatchMode::Sub
    } else {
        fallback
    }
}

pub fn match_candidate_index(
    candidates: &[StreamCandidate],
    source_id: Option<&str>,
    fallback_quality: &str,
) -> usize {
    if candidates.is_empty() {
        return 0;
    }
    if let Some(raw) = source_id.map(str::trim).filter(|s| !s.is_empty()) {
        let parts: Vec<&str> = raw.split('|').collect();
        let (want_server, want_quality) = match parts.as_slice() {
            [_, srv, qual, ..] => (srv.trim(), qual.trim()),
            [srv, qual] => (srv.trim(), qual.trim()),
            [srv] => (srv.trim(), ""),
            _ => ("", ""),
        };
        if !want_server.is_empty() && !want_quality.is_empty() {
            if let Some(idx) = candidates.iter().position(|c| {
                c.server.trim().eq_ignore_ascii_case(want_server)
                    && c.quality.trim().eq_ignore_ascii_case(want_quality)
            }) {
                return idx;
            }
        }
        if !want_server.is_empty() {
            if let Some(idx) = candidates
                .iter()
                .position(|c| c.server.trim().eq_ignore_ascii_case(want_server))
            {
                return idx;
            }
        }
        if !want_quality.is_empty() {
            return select_quality_index(candidates, want_quality).unwrap_or(0);
        }
    }
    select_quality_index(candidates, fallback_quality).unwrap_or(0)
}

pub fn parse_episode_number(ep_label: &str) -> i32 {
    let trimmed = ep_label.trim();
    if let Some(e_pos) = trimmed.to_ascii_uppercase().rfind('E') {
        let after_e: String = trimmed[e_pos + 1..]
            .chars()
            .take_while(|c| c.is_ascii_digit())
            .collect();
        if let Ok(n) = after_e.parse::<i32>() {
            if n > 0 {
                return n;
            }
        }
    }
    let digits: String = trimmed
        .chars()
        .skip_while(|c| !c.is_ascii_digit())
        .take_while(|c| c.is_ascii_digit())
        .collect();
    digits.parse::<i32>().ok().filter(|&n| n > 0).unwrap_or(1)
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct WatchPartyMedia {
    pub media_id: String,
    pub media_type: String,
    pub title: String,
    pub episode_label: String,
    pub episode_number: i32,
    pub source_id: String,
    pub poster_url: String,
}

impl WatchPartyMedia {
    pub fn from_playback_session(session: &PlaybackSession) -> Self {
        let media_type = if session.anime.is_movie() {
            "movie"
        } else if session.anime.is_series() {
            "series"
        } else {
            "anime"
        };
        let media_id = if session.anime.is_cinema() {
            if !session.anime.anilist_id.trim().is_empty() {
                session.anime.anilist_id.trim().to_string()
            } else {
                session.anime.anime_id.trim().to_string()
            }
        } else if !session.anime.miruro_id.trim().is_empty()
            && session.anime.anime_id.contains(':')
        {
            session.anime.anime_id.trim().to_string()
        } else if !session.anime.anilist_id.trim().is_empty() {
            session.anime.anilist_id.trim().to_string()
        } else {
            session.anime.anime_id.trim().to_string()
        };
        let cand = session
            .candidates
            .get(session.selected_index)
            .or_else(|| session.candidates.first());
        let source_id = cand
            .map(|c| encode_source_id(session.mode, c))
            .unwrap_or_else(|| format!("{}||best", session.mode.as_str()));
        let ep_label = if session.episode.trim().is_empty() {
            "1".to_string()
        } else {
            session.episode.trim().to_string()
        };
        let ep_num = parse_episode_number(&ep_label);
        Self {
            media_id,
            media_type: media_type.to_string(),
            title: session.anime.title.clone(),
            episode_label: ep_label,
            episode_number: ep_num,
            source_id,
            poster_url: session.anime.cover_url.clone().unwrap_or_default(),
        }
    }

    pub fn to_anime_search_result(&self) -> AnimeSearchResult {
        let clean = self.media_id.trim_start_matches("al:").trim();
        let kind = if self.media_type.eq_ignore_ascii_case("movie") || clean.starts_with("mv_") {
            MediaKind::Movie
        } else if self.media_type.eq_ignore_ascii_case("series") || clean.starts_with("tv_") {
            MediaKind::Series
        } else {
            MediaKind::Anime
        };
        if kind.is_cinema() {
            let clean_al = clean.split(':').next().unwrap_or(clean).to_string();
            let imdb_id = clean_al
                .strip_prefix("mv_")
                .or_else(|| clean_al.strip_prefix("tv_"))
                .filter(|s| s.starts_with("tt"))
                .map(str::to_string);
            AnimeSearchResult {
                anime_id: clean_al.clone(),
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
                cover_url: (!self.poster_url.trim().is_empty()).then(|| self.poster_url.clone()),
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
        } else {
            let parts: Vec<&str> = clean.split(':').collect();
            let anilist_id = extract_anilist_id(clean).to_string();
            let miruro_id = parts.get(1).copied().unwrap_or("").trim().to_string();
            let mal_id = if parts.len() >= 3 {
                extract_mal_id(clean).to_string()
            } else {
                String::new()
            };
            let anime_id = if clean.contains(':') {
                clean.to_string()
            } else {
                format!("{anilist_id}::")
            };
            AnimeSearchResult {
                anime_id,
                anilist_id,
                miruro_id,
                mal_id,
                title: self.title.clone(),
                english_title: None,
                romaji_title: None,
                format: None,
                cover_url: (!self.poster_url.trim().is_empty()).then(|| self.poster_url.clone()),
                banner_url: None,
                score: None,
                total_episodes: None,
                season_year: None,
                genres: Vec::new(),
                description: None,
                media_kind: MediaKind::Anime,
                imdb_id: None,
                tmdb_id: None,
            }
        }
    }

    pub fn to_rtdb_json(&self) -> Value {
        json!({
            "media_id": self.media_id,
            "media_type": self.media_type,
            "title": self.title,
            "episode_label": self.episode_label,
            "episode_number": self.episode_number,
            "source_id": self.source_id,
            "poster_url": self.poster_url,
        })
    }

    pub fn from_rtdb_json(v: &Value) -> Option<Self> {
        let obj = v.as_object()?;
        let media_id = obj.get("media_id")?.as_str()?.trim().to_string();
        let media_type = obj
            .get("media_type")
            .and_then(|x| x.as_str())
            .unwrap_or("anime")
            .trim()
            .to_ascii_lowercase();
        let title = obj.get("title")?.as_str()?.trim().to_string();
        if media_id.is_empty() || title.is_empty() {
            return None;
        }
        let ep_num = obj
            .get("episode_number")
            .and_then(|x| x.as_i64())
            .map(|n| n as i32)
            .unwrap_or(1);
        let episode_label = obj
            .get("episode_label")
            .and_then(|x| x.as_str())
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(str::to_string)
            .unwrap_or_else(|| ep_num.to_string());
        let source_id = obj
            .get("source_id")
            .and_then(|x| x.as_str())
            .unwrap_or("")
            .trim()
            .to_string();
        let poster_url = obj
            .get("poster_url")
            .and_then(|x| x.as_str())
            .unwrap_or("")
            .trim()
            .to_string();
        Some(Self {
            media_id,
            media_type,
            title,
            episode_label,
            episode_number: ep_num,
            source_id,
            poster_url,
        })
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct WatchPartyPlaybackState {
    pub is_playing: bool,
    pub position_sec: f64,
    pub updated_at: i64,
}

impl WatchPartyPlaybackState {
    pub fn live_target_position_sec(&self, now_srv_ms: i64) -> f64 {
        let base = if self.position_sec.is_finite() && self.position_sec >= 0.0 {
            self.position_sec
        } else {
            0.0
        };
        if self.is_playing && self.updated_at > 0 {
            let elapsed_ms = (now_srv_ms - self.updated_at).max(0);
            (base + (elapsed_ms as f64 / 1000.0)).max(0.0)
        } else {
            base
        }
    }

    pub fn from_rtdb_json(v: &Value) -> Self {
        let is_playing = v
            .get("is_playing")
            .and_then(|x| x.as_bool())
            .unwrap_or(false);
        let position_sec = v
            .get("position_sec")
            .and_then(|x| x.as_f64())
            .filter(|x| x.is_finite() && *x >= 0.0)
            .unwrap_or(0.0);
        let updated_at = v
            .get("updated_at")
            .and_then(|x| x.as_i64().or_else(|| x.as_f64().map(|f| f as i64)))
            .unwrap_or(0);
        Self {
            is_playing,
            position_sec,
            updated_at,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct WatchPartyMember {
    pub uid: String,
    pub user_id: String,
    pub name: String,
    pub avatar: Option<String>,
    pub joined_at: i64,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct WatchPartyPing {
    pub uid: String,
    pub name: String,
    pub message: String,
    pub ts: i64,
}

#[derive(Debug, Clone)]
pub struct WatchPartyRoomSnapshot {
    pub room_id: String,
    pub host_uid: String,
    pub host_name: String,
    pub allow_guests_control: bool,
    pub media: WatchPartyMedia,
    pub state: WatchPartyPlaybackState,
    pub members: Vec<WatchPartyMember>,
    pub pings: HashMap<String, WatchPartyPing>,
}

impl WatchPartyRoomSnapshot {
    pub fn from_rtdb_json(room_id: &str, v: &Value) -> Option<Self> {
        let obj = v.as_object()?;
        let host_uid = obj.get("host_uid")?.as_str()?.trim().to_string();
        if host_uid.is_empty() {
            return None;
        }
        let host_name = obj
            .get("host_name")
            .and_then(|x| x.as_str())
            .unwrap_or("Host")
            .trim()
            .to_string();
        let allow_guests_control = obj
            .get("allow_guests_control")
            .and_then(|x| x.as_bool())
            .unwrap_or(false);
        let media = WatchPartyMedia::from_rtdb_json(obj.get("media")?)?;
        let state = obj
            .get("state")
            .map(WatchPartyPlaybackState::from_rtdb_json)
            .unwrap_or(WatchPartyPlaybackState {
                is_playing: false,
                position_sec: 0.0,
                updated_at: 0,
            });

        let mut members = Vec::new();
        if let Some(m_obj) = obj.get("members").and_then(|x| x.as_object()) {
            for (uid, mv) in m_obj {
                if mv.is_null() {
                    continue;
                }
                let user_id = mv
                    .get("user_id")
                    .and_then(|x| x.as_str())
                    .unwrap_or("")
                    .trim()
                    .to_string();
                let name = mv
                    .get("name")
                    .and_then(|x| x.as_str())
                    .unwrap_or(&user_id)
                    .trim()
                    .to_string();
                let avatar = mv
                    .get("avatar")
                    .and_then(|x| x.as_str())
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .map(str::to_string);
                let joined_at = mv
                    .get("joined_at")
                    .and_then(|x| x.as_i64().or_else(|| x.as_f64().map(|f| f as i64)))
                    .unwrap_or(0);
                members.push(WatchPartyMember {
                    uid: uid.clone(),
                    user_id,
                    name: if name.is_empty() {
                        "Guest".to_string()
                    } else {
                        name
                    },
                    avatar,
                    joined_at,
                });
            }
        }
        members.sort_by(|a, b| {
            let a_host = a.uid == host_uid;
            let b_host = b.uid == host_uid;
            b_host
                .cmp(&a_host)
                .then_with(|| a.joined_at.cmp(&b.joined_at))
                .then_with(|| a.name.cmp(&b.name))
        });

        let mut pings = HashMap::new();
        if let Some(p_obj) = obj.get("pings").and_then(|x| x.as_object()) {
            for (uid, pv) in p_obj {
                if pv.is_null() {
                    continue;
                }
                let name = pv
                    .get("name")
                    .and_then(|x| x.as_str())
                    .unwrap_or("Friend")
                    .trim()
                    .to_string();
                let message = pv
                    .get("message")
                    .and_then(|x| x.as_str())
                    .unwrap_or(WAIT_FOR_ME_MESSAGE)
                    .trim()
                    .to_string();
                let ts = pv
                    .get("ts")
                    .and_then(|x| x.as_i64().or_else(|| x.as_f64().map(|f| f as i64)))
                    .unwrap_or(0);
                pings.insert(
                    uid.clone(),
                    WatchPartyPing {
                        uid: uid.clone(),
                        name,
                        message,
                        ts,
                    },
                );
            }
        }

        Some(Self {
            room_id: room_id.to_string(),
            host_uid,
            host_name,
            allow_guests_control,
            media,
            state,
            members,
            pings,
        })
    }
}

fn rtdb_url(path: &str, id_token: &str) -> String {
    let base = FIREBASE_DATABASE_URL.trim().trim_end_matches('/');
    let clean_path = path.trim_matches('/');
    let encoded_auth: String = percent_encoding::utf8_percent_encode(
        id_token.trim(),
        percent_encoding::NON_ALPHANUMERIC,
    )
    .to_string();
    format!("{base}/{clean_path}.json?auth={encoded_auth}")
}

fn rtdb_request_with_auth<F>(method: &str, mut build: F) -> Result<(FirebaseAuthSession, Value, i64)>
where
    F: FnMut(&FirebaseAuthSession) -> (String, Option<Value>),
{
    let mut auth = ensure_firebase_auth(false)?;
    let mut last_path = String::new();
    for attempt in 0..2 {
        let (path, body) = build(&auth);
        last_path = path.clone();
        let url = rtdb_url(&path, &auth.id_token);
        let agent = firebase_http_agent(12);
        let req = match method {
            "GET" => agent.get(&url).set("Accept", "application/json"),
            "PUT" => agent
                .put(&url)
                .set("Content-Type", "application/json")
                .set("Accept", "application/json"),
            "PATCH" => agent
                .request("PATCH", &url)
                .set("Content-Type", "application/json")
                .set("Accept", "application/json"),
            "DELETE" => agent.delete(&url).set("Accept", "application/json"),
            other => bail!("Unsupported RTDB method {other}"),
        };
        let t0 = local_now_ms();
        let res = if let Some(payload) = body {
            req.send_string(&payload.to_string())
        } else {
            req.call()
        };
        let t1 = local_now_ms();
        let mid = (t0 + t1) / 2;

        match res {
            Ok(resp) => {
                calibrate_from_http_date_header(resp.header("Date"), mid);
                let text = resp.into_string().unwrap_or_else(|_| "null".to_string());
                let parsed: Value = if text.trim().is_empty() {
                    Value::Null
                } else {
                    serde_json::from_str(&text)
                        .with_context(|| format!("Invalid RTDB JSON for {path}"))?
                };
                return Ok((auth, parsed, mid));
            }
            Err(ureq::Error::Status(401, _)) if attempt == 0 => {
                auth = ensure_firebase_auth(true)?;
                continue;
            }
            Err(ureq::Error::Status(code, resp)) => {
                let err_body = resp.into_string().unwrap_or_default();
                bail!("Firebase RTDB {method} /{path} failed (HTTP {code}): {err_body}");
            }
            Err(other) => {
                bail!("Could not reach Firebase Realtime Database ({other})");
            }
        }
    }
    bail!("Firebase authentication retry exhausted for /{last_path}")
}

fn rtdb_request(method: &str, path: &str, body: Option<&Value>) -> Result<(Value, i64)> {
    let owned_path = path.to_string();
    let owned_body = body.cloned();
    let (_, parsed, mid) =
        rtdb_request_with_auth(method, |_| (owned_path.clone(), owned_body.clone()))?;
    Ok((parsed, mid))
}

pub fn create_watch_party_room(
    user_id: &str,
    display_name: &str,
    avatar: Option<&str>,
    media: &WatchPartyMedia,
    is_playing: bool,
    position_sec: f64,
) -> Result<(FirebaseAuthSession, WatchPartyRoomSnapshot)> {
    let room_id = generate_room_code();
    let safe_pos = if position_sec.is_finite() && position_sec >= 0.0 {
        (position_sec * 100.0).round() / 100.0
    } else {
        0.0
    };
    let clean_name = if display_name.trim().is_empty() {
        user_id.trim()
    } else {
        display_name.trim()
    };
    let clean_avatar = sanitize_avatar_for_rtdb(avatar);
    let uid_trim = user_id.trim();
    let (auth, resolved, mid) = rtdb_request_with_auth("PUT", |cur_auth| {
        let payload = json!({
            "host_uid": cur_auth.uid,
            "host_name": clean_name,
            "allow_guests_control": false,
            "media": media.to_rtdb_json(),
            "state": {
                "is_playing": is_playing,
                "position_sec": safe_pos,
                "updated_at": { ".sv": "timestamp" }
            },
            "members": {
                (cur_auth.uid.clone()): {
                    "user_id": uid_trim,
                    "name": clean_name,
                    "avatar": clean_avatar,
                    "joined_at": { ".sv": "timestamp" }
                }
            }
        });
        (format!("rooms/{room_id}"), Some(payload))
    })?;
    if let Some(sv_ts) = resolved
        .get("state")
        .and_then(|s| s.get("updated_at"))
        .and_then(|t| t.as_i64())
    {
        calibrate_from_server_timestamp(sv_ts, mid);
    }
    let snapshot = WatchPartyRoomSnapshot::from_rtdb_json(&room_id, &resolved)
        .ok_or_else(|| anyhow!("Malformed room snapshot returned after room creation"))?;
    Ok((auth, snapshot))
}

pub fn join_watch_party_room(
    room_id_raw: &str,
    user_id: &str,
    display_name: &str,
    avatar: Option<&str>,
) -> Result<(FirebaseAuthSession, WatchPartyRoomSnapshot)> {
    let room_id = room_id_raw.trim();
    if room_id.is_empty() || room_id.contains('/') || room_id.contains('.') {
        bail!("Invalid Watch Party room code.");
    }
    let (_, room_val, _) = rtdb_request_with_auth("GET", |_| (format!("rooms/{room_id}"), None))?;
    if room_val.is_null() {
        // Also try uppercase if user typed lowercase room code manually
        let upper = room_id.to_ascii_uppercase();
        if upper != room_id {
            let (_, upper_val, _) =
                rtdb_request_with_auth("GET", |_| (format!("rooms/{upper}"), None))?;
            if !upper_val.is_null() {
                return join_watch_party_room_with_val(&upper, upper_val, user_id, display_name, avatar);
            }
        }
        bail!("Watch Party room is no longer active.");
    }
    join_watch_party_room_with_val(room_id, room_val, user_id, display_name, avatar)
}

fn join_watch_party_room_with_val(
    room_id: &str,
    mut room_val: Value,
    user_id: &str,
    display_name: &str,
    avatar: Option<&str>,
) -> Result<(FirebaseAuthSession, WatchPartyRoomSnapshot)> {
    let clean_name = if display_name.trim().is_empty() {
        user_id.trim()
    } else {
        display_name.trim()
    };
    let clean_avatar = sanitize_avatar_for_rtdb(avatar);
    let member_payload = json!({
        "user_id": user_id.trim(),
        "name": clean_name,
        "avatar": clean_avatar,
        "joined_at": { ".sv": "timestamp" }
    });
    let (auth, resolved_member, mid) = rtdb_request_with_auth("PUT", |cur_auth| {
        (
            format!("rooms/{room_id}/members/{}", cur_auth.uid),
            Some(member_payload.clone()),
        )
    })?;
    if let Some(sv_ts) = resolved_member.get("joined_at").and_then(|t| t.as_i64()) {
        calibrate_from_server_timestamp(sv_ts, mid);
    }
    apply_sse_put(
        &mut room_val,
        &format!("/members/{}", auth.uid),
        resolved_member,
    );
    let snapshot = WatchPartyRoomSnapshot::from_rtdb_json(room_id, &room_val)
        .ok_or_else(|| anyhow!("Watch Party room has invalid schema"))?;
    Ok((auth, snapshot))
}

pub fn write_room_playback_state(
    room_id: &str,
    is_playing: bool,
    position_sec: f64,
) -> Result<WatchPartyPlaybackState> {
    let safe_pos = if position_sec.is_finite() && position_sec >= 0.0 {
        (position_sec * 100.0).round() / 100.0
    } else {
        0.0
    };
    let payload = json!({
        "is_playing": is_playing,
        "position_sec": safe_pos,
        "updated_at": { ".sv": "timestamp" }
    });
    let (resolved, mid) = rtdb_request("PUT", &format!("rooms/{room_id}/state"), Some(&payload))?;
    let st = WatchPartyPlaybackState::from_rtdb_json(&resolved);
    if st.updated_at > 0 {
        calibrate_from_server_timestamp(st.updated_at, mid);
    }
    Ok(st)
}

pub fn write_room_media_and_reset_state(room_id: &str, media: &WatchPartyMedia) -> Result<()> {
    let _ = rtdb_request(
        "PUT",
        &format!("rooms/{room_id}/media"),
        Some(&media.to_rtdb_json()),
    )?;
    let _ = write_room_playback_state(room_id, true, 0.0)?;
    Ok(())
}

pub fn write_room_allow_guests_control(room_id: &str, allow: bool) -> Result<()> {
    let _ = rtdb_request(
        "PUT",
        &format!("rooms/{room_id}/allow_guests_control"),
        Some(&Value::Bool(allow)),
    )?;
    Ok(())
}

pub fn send_room_wait_ping(room_id: &str, sender_name: &str) -> Result<()> {
    let clean_name = if sender_name.trim().is_empty() {
        "Guest"
    } else {
        sender_name.trim()
    };
    let payload = json!({
        "name": clean_name,
        "message": WAIT_FOR_ME_MESSAGE,
        "ts": { ".sv": "timestamp" }
    });
    let (_, resolved, mid) = rtdb_request_with_auth("PUT", |cur_auth| {
        (
            format!("rooms/{room_id}/pings/{}", cur_auth.uid),
            Some(payload.clone()),
        )
    })?;
    if let Some(ts) = resolved.get("ts").and_then(|t| t.as_i64()) {
        calibrate_from_server_timestamp(ts, mid);
    }
    Ok(())
}

pub fn leave_or_cleanup_watch_party_room(room_id: &str, my_uid: &str, is_host: bool) -> Result<()> {
    if is_host {
        let _ = rtdb_request("DELETE", &format!("rooms/{room_id}"), None)?;
    } else if !my_uid.trim().is_empty() {
        let _ = rtdb_request(
            "DELETE",
            &format!("rooms/{room_id}/members/{}", my_uid.trim()),
            None,
        )?;
    }
    Ok(())
}

// ---------------------------------------------------------------------------
// Firebase Realtime Database SSE Tree Patch Engine
// ---------------------------------------------------------------------------

pub fn apply_sse_put(root: &mut Value, path: &str, data: Value) {
    let trimmed = path.trim_matches('/');
    if trimmed.is_empty() {
        *root = data;
        return;
    }
    let segments: Vec<&str> = trimmed.split('/').filter(|s| !s.is_empty()).collect();
    if segments.is_empty() {
        *root = data;
        return;
    }
    if !root.is_object() {
        if data.is_null() {
            return;
        }
        *root = Value::Object(serde_json::Map::new());
    }
    let mut cur = root;
    for seg in &segments[..segments.len() - 1] {
        if !cur.is_object() {
            *cur = Value::Object(serde_json::Map::new());
        }
        let map = cur.as_object_mut().unwrap();
        cur = map
            .entry((*seg).to_string())
            .or_insert_with(|| Value::Object(serde_json::Map::new()));
    }
    if !cur.is_object() {
        *cur = Value::Object(serde_json::Map::new());
    }
    let leaf = segments[segments.len() - 1];
    let map = cur.as_object_mut().unwrap();
    if data.is_null() {
        map.remove(leaf);
    } else {
        map.insert(leaf.to_string(), data);
    }
}

pub fn apply_sse_patch(root: &mut Value, path: &str, patch_data: Value) {
    let Some(patch_obj) = patch_data.as_object() else {
        return;
    };
    let trimmed = path.trim_matches('/');
    if !root.is_object() {
        *root = Value::Object(serde_json::Map::new());
    }
    let mut cur = root;
    if !trimmed.is_empty() {
        for seg in trimmed.split('/').filter(|s| !s.is_empty()) {
            if !cur.is_object() {
                *cur = Value::Object(serde_json::Map::new());
            }
            let map = cur.as_object_mut().unwrap();
            cur = map
                .entry(seg.to_string())
                .or_insert_with(|| Value::Object(serde_json::Map::new()));
        }
    }
    if !cur.is_object() {
        *cur = Value::Object(serde_json::Map::new());
    }
    let target_map = cur.as_object_mut().unwrap();
    for (k, v) in patch_obj {
        if v.is_null() {
            target_map.remove(k);
        } else {
            target_map.insert(k.clone(), v.clone());
        }
    }
}

// ---------------------------------------------------------------------------
// Desktop mpv IPC Bridge + Watch Party Smooth Sync Engine
// ---------------------------------------------------------------------------

#[derive(Debug, Clone)]
pub enum WatchPartyEvent {
    RoomUpdated(WatchPartyRoomSnapshot),
    RoomClosed,
    RemoteMediaChanged(WatchPartyMedia),
    GuestWaitPing { sender_name: String, message: String },
    MpvStartPartyRequested,
    MpvOpenInviteModalRequested,
    MpvCopyRoomCodeRequested(String),
    MpvLeavePartyRequested,
    MpvToggleGuestsControlRequested,
    MpvGuestPingRequested,
    MpvEpisodeSwitched(String),
    SyncError(String),
}

#[derive(Debug, Clone)]
struct LiveMpvTelemetry {
    anilist_id: String,
    position_sec: f64,
    is_paused: bool,
    paused_for_cache: bool,
    connected: bool,
}

impl Default for LiveMpvTelemetry {
    fn default() -> Self {
        Self {
            anilist_id: String::new(),
            position_sec: 0.0,
            is_paused: false,
            paused_for_cache: false,
            connected: false,
        }
    }
}

enum MpvCommand {
    SyncToRoom,
    ShowToast(String),
    PushOsdRoomState,
    SetFullscreen(bool),
    Shutdown,
}

pub struct DesktopWatchPartyEngine {
    stop_mpv: Arc<AtomicBool>,
    telemetry: Arc<Mutex<LiveMpvTelemetry>>,
    reconnect_seq: Arc<AtomicU64>,
    mpv_fullscreen: Arc<AtomicBool>,
    mpv_cmd_tx: Sender<MpvCommand>,
    active_room: Arc<Mutex<Option<ActiveRoomContext>>>,
    event_tx: Sender<WatchPartyEvent>,
    egui_ctx: egui::Context,
}

struct ActiveRoomContext {
    my_uid: String,
    snapshot: WatchPartyRoomSnapshot,
    stop_sse: Arc<AtomicBool>,
    state_write_seq: Arc<AtomicU64>,
}

impl DesktopWatchPartyEngine {
    pub fn new(event_tx: Sender<WatchPartyEvent>, egui_ctx: egui::Context) -> Self {
        let stop_mpv = Arc::new(AtomicBool::new(false));
        let telemetry = Arc::new(Mutex::new(LiveMpvTelemetry::default()));
        let reconnect_seq = Arc::new(AtomicU64::new(0));
        let mpv_fullscreen = Arc::new(AtomicBool::new(false));
        let active_room: Arc<Mutex<Option<ActiveRoomContext>>> = Arc::new(Mutex::new(None));
        let (mpv_cmd_tx, mpv_cmd_rx) = unbounded();

        let engine = Self {
            stop_mpv: Arc::clone(&stop_mpv),
            telemetry: Arc::clone(&telemetry),
            reconnect_seq: Arc::clone(&reconnect_seq),
            mpv_fullscreen: Arc::clone(&mpv_fullscreen),
            mpv_cmd_tx: mpv_cmd_tx.clone(),
            active_room: Arc::clone(&active_room),
            event_tx: event_tx.clone(),
            egui_ctx: egui_ctx.clone(),
        };

        thread::spawn(move || {
            run_mpv_ipc_sync_loop(
                stop_mpv,
                telemetry,
                reconnect_seq,
                mpv_fullscreen,
                active_room,
                mpv_cmd_rx,
                event_tx,
                egui_ctx,
            );
        });

        engine
    }

    pub fn set_active_player_anilist_id(&self, anilist_id: &str) {
        let clean = extract_anilist_id(anilist_id);
        let target = if clean.is_empty() { "local" } else { clean };
        if let Ok(mut g) = self.telemetry.lock() {
            g.anilist_id = target.to_string();
            g.connected = false;
        }
        self.reconnect_seq.fetch_add(1, Ordering::SeqCst);
        let _ = self.mpv_cmd_tx.send(MpvCommand::PushOsdRoomState);
    }

    pub fn clear_active_player(&self) {
        if let Ok(mut g) = self.telemetry.lock() {
            g.anilist_id.clear();
            g.connected = false;
        }
        self.mpv_fullscreen.store(false, Ordering::SeqCst);
    }

    pub fn prepare_mpv_for_invite_modal(&self) -> bool {
        let was_connected = self.telemetry.lock().ok().is_some_and(|g| g.connected);
        let was_fs = was_connected && self.mpv_fullscreen.load(Ordering::SeqCst);
        if was_fs {
            let _ = self.mpv_cmd_tx.send(MpvCommand::SetFullscreen(false));
        }
        was_fs
    }

    pub fn restore_mpv_fullscreen(&self) {
        if self.telemetry.lock().ok().is_some_and(|g| g.connected) {
            let _ = self.mpv_cmd_tx.send(MpvCommand::SetFullscreen(true));
        }
    }

    pub fn current_player_state(&self) -> (bool, f64) {
        if let Ok(g) = self.telemetry.lock() {
            if g.connected {
                return (!g.is_paused, g.position_sec.max(0.0));
            }
        }
        (true, 0.0)
    }

    #[allow(dead_code)]
    pub fn active_snapshot(&self) -> Option<(String, WatchPartyRoomSnapshot)> {
        self.active_room
            .lock()
            .ok()
            .and_then(|g| g.as_ref().map(|c| (c.my_uid.clone(), c.snapshot.clone())))
    }

    pub fn attach_room(&self, my_uid: String, initial_snapshot: WatchPartyRoomSnapshot) {
        // Stop any existing SSE stream first
        if let Ok(mut guard) = self.active_room.lock() {
            if let Some(prev) = guard.take() {
                prev.stop_sse.store(true, Ordering::SeqCst);
            }
            let stop_sse = Arc::new(AtomicBool::new(false));
            let room_id = initial_snapshot.room_id.clone();
            *guard = Some(ActiveRoomContext {
                my_uid: my_uid.clone(),
                snapshot: initial_snapshot.clone(),
                stop_sse: Arc::clone(&stop_sse),
                state_write_seq: Arc::new(AtomicU64::new(0)),
            });

            let active_room_ref = Arc::clone(&self.active_room);
            let mpv_tx = self.mpv_cmd_tx.clone();
            let ev_tx = self.event_tx.clone();
            let ctx = self.egui_ctx.clone();
            thread::spawn(move || {
                run_firebase_sse_loop(
                    room_id,
                    my_uid,
                    initial_snapshot,
                    stop_sse,
                    active_room_ref,
                    mpv_tx,
                    ev_tx,
                    ctx,
                );
            });
        }
        let _ = self.mpv_cmd_tx.send(MpvCommand::PushOsdRoomState);
        let _ = self.mpv_cmd_tx.send(MpvCommand::SyncToRoom);
    }

    pub fn detach_and_leave_room(&self, block_on_network: bool) {
        let prev_opt = self.active_room.lock().ok().and_then(|mut g| g.take());
        let _ = self.mpv_cmd_tx.send(MpvCommand::PushOsdRoomState);
        if let Some(prev) = prev_opt {
            prev.stop_sse.store(true, Ordering::SeqCst);
            let room_id = prev.snapshot.room_id.clone();
            let my_uid = prev.my_uid.clone();
            let is_host = prev.snapshot.host_uid == my_uid;
            if block_on_network {
                let _ = leave_or_cleanup_watch_party_room(&room_id, &my_uid, is_host);
            } else {
                thread::spawn(move || {
                    let _ = leave_or_cleanup_watch_party_room(&room_id, &my_uid, is_host);
                });
            }
        }
    }

    pub fn show_mpv_toast(&self, text: impl Into<String>) {
        let _ = self.mpv_cmd_tx.send(MpvCommand::ShowToast(text.into()));
    }

    pub fn notify_local_media_switched(&self, media: WatchPartyMedia) {
        let room_info = self.active_room.lock().ok().and_then(|mut g| {
            let ctx = g.as_mut()?;
            // Deployed Firebase RTDB rules allow only host_uid to write /rooms/<id>/media.
            let is_host = ctx.snapshot.host_uid == ctx.my_uid;
            if !is_host || ctx.snapshot.media == media {
                return None;
            }
            ctx.snapshot.media = media.clone();
            ctx.snapshot.state = WatchPartyPlaybackState {
                is_playing: true,
                position_sec: 0.0,
                updated_at: now_server_ms(),
            };
            Some(ctx.snapshot.room_id.clone())
        });
        if let Some(room_id) = room_info {
            let ev_tx = self.event_tx.clone();
            let ctx = self.egui_ctx.clone();
            thread::spawn(move || {
                if let Err(e) = write_room_media_and_reset_state(&room_id, &media) {
                    let _ = ev_tx.send(WatchPartyEvent::SyncError(e.to_string()));
                    ctx.request_repaint();
                }
            });
        }
    }
}

impl Drop for DesktopWatchPartyEngine {
    fn drop(&mut self) {
        self.stop_mpv.store(true, Ordering::SeqCst);
        let _ = self.mpv_cmd_tx.send(MpvCommand::Shutdown);
    }
}

#[allow(clippy::too_many_arguments)]
fn run_firebase_sse_loop(
    room_id: String,
    my_uid: String,
    initial_snapshot: WatchPartyRoomSnapshot,
    stop_sse: Arc<AtomicBool>,
    active_room: Arc<Mutex<Option<ActiveRoomContext>>>,
    mpv_tx: Sender<MpvCommand>,
    event_tx: Sender<WatchPartyEvent>,
    egui_ctx: egui::Context,
) {
    let mut seen_pings: HashMap<String, i64> = initial_snapshot
        .pings
        .iter()
        .map(|(uid, p)| (uid.clone(), p.ts))
        .collect();
    let mut last_media = initial_snapshot.media.clone();
    let mut tree = Value::Null;
    let mut force_refresh = false;
    let mut last_err_emit: Option<Instant> = None;

    while !stop_sse.load(Ordering::SeqCst) {
        let auth = match ensure_firebase_auth(force_refresh) {
            Ok(a) => {
                force_refresh = false;
                a
            }
            Err(e) => {
                if last_err_emit.is_none_or(|t| t.elapsed() >= Duration::from_secs(10)) {
                    last_err_emit = Some(Instant::now());
                    let _ = event_tx.send(WatchPartyEvent::SyncError(e.to_string()));
                    egui_ctx.request_repaint();
                }
                thread::sleep(Duration::from_secs(3));
                continue;
            }
        };

        let url = rtdb_url(&format!("rooms/{room_id}"), &auth.id_token);
        // Firebase sends keep-alive every 30s; 65s read timeout detects dead TCP cleanly.
        let agent = firebase_http_agent(65);
        let t0 = local_now_ms();
        let resp = agent
            .get(&url)
            .set("Accept", "text/event-stream")
            .set("Cache-Control", "no-cache")
            .call();
        let t1 = local_now_ms();

        let resp = match resp {
            Ok(r) => {
                calibrate_from_http_date_header(r.header("Date"), (t0 + t1) / 2);
                last_err_emit = None;
                r
            }
            Err(ureq::Error::Status(401, _)) => {
                force_refresh = true;
                continue;
            }
            Err(ureq::Error::Status(code, resp)) => {
                if stop_sse.load(Ordering::SeqCst) {
                    break;
                }
                let body = resp.into_string().unwrap_or_default();
                if last_err_emit.is_none_or(|t| t.elapsed() >= Duration::from_secs(10)) {
                    last_err_emit = Some(Instant::now());
                    let _ = event_tx.send(WatchPartyEvent::SyncError(format!(
                        "Watch Party stream HTTP {code}: {body}"
                    )));
                    egui_ctx.request_repaint();
                }
                thread::sleep(Duration::from_millis(2000));
                continue;
            }
            Err(e) => {
                if stop_sse.load(Ordering::SeqCst) {
                    break;
                }
                if last_err_emit.is_none_or(|t| t.elapsed() >= Duration::from_secs(10)) {
                    last_err_emit = Some(Instant::now());
                    let _ = event_tx.send(WatchPartyEvent::SyncError(format!(
                        "Watch Party stream disconnected: {e}"
                    )));
                    egui_ctx.request_repaint();
                }
                thread::sleep(Duration::from_millis(1500));
                continue;
            }
        };

        let mut reader = BufReader::new(resp.into_reader());
        let mut current_event = String::new();
        let mut current_data = String::new();
        let mut line = String::new();

        while !stop_sse.load(Ordering::SeqCst) {
            line.clear();
            let n = match reader.read_line(&mut line) {
                Ok(n) => n,
                Err(_) => break,
            };
            if n == 0 {
                break;
            }
            let trimmed_end = line.trim_end_matches(['\r', '\n']);
            if trimmed_end.is_empty() {
                if !current_event.is_empty() {
                    let ev_name = current_event.trim();
                    if ev_name == "auth_revoked" || ev_name == "cancel" {
                        force_refresh = true;
                        break;
                    }
                    if (ev_name == "put" || ev_name == "patch") && !current_data.trim().is_empty() {
                        if let Ok(ev_json) = serde_json::from_str::<Value>(&current_data) {
                            let path = ev_json.get("path").and_then(|p| p.as_str()).unwrap_or("/");
                            let data = ev_json.get("data").cloned().unwrap_or(Value::Null);
                            if ev_name == "put" {
                                apply_sse_put(&mut tree, path, data);
                            } else {
                                apply_sse_patch(&mut tree, path, data);
                            }

                            if tree.is_null()
                                || tree.as_object().is_some_and(|o| {
                                    o.is_empty() || !o.contains_key("host_uid")
                                })
                            {
                                // Room was closed by the host
                                if !stop_sse.load(Ordering::SeqCst) {
                                    stop_sse.store(true, Ordering::SeqCst);
                                    if let Ok(mut g) = active_room.lock() {
                                        if g.as_ref().is_some_and(|c| c.snapshot.room_id == room_id)
                                        {
                                            *g = None;
                                        }
                                    }
                                    let _ = mpv_tx.send(MpvCommand::PushOsdRoomState);
                                    let _ = event_tx.send(WatchPartyEvent::RoomClosed);
                                    egui_ctx.request_repaint();
                                }
                                return;
                            }

                            if let Some(snap) =
                                WatchPartyRoomSnapshot::from_rtdb_json(&room_id, &tree)
                            {
                                let is_host = snap.host_uid == my_uid;
                                // Detect new "انتظروني" pings for the host
                                for (p_uid, ping) in &snap.pings {
                                    let prev_ts = seen_pings.get(p_uid).copied().unwrap_or(0);
                                    if ping.ts > prev_ts {
                                        seen_pings.insert(p_uid.clone(), ping.ts);
                                        if p_uid != &my_uid
                                            && is_host
                                            && (now_server_ms() - ping.ts).abs() < 30_000
                                        {
                                            let toast =
                                                format!("{}: {} ✋", ping.name, ping.message);
                                            let _ = mpv_tx.send(MpvCommand::ShowToast(toast));
                                            let _ = event_tx.send(WatchPartyEvent::GuestWaitPing {
                                                sender_name: ping.name.clone(),
                                                message: ping.message.clone(),
                                            });
                                        }
                                    }
                                }

                                let media_changed = snap.media != last_media;
                                if media_changed {
                                    last_media = snap.media.clone();
                                }

                                if let Ok(mut g) = active_room.lock() {
                                    if let Some(ref mut ctx) = *g {
                                        if ctx.snapshot.room_id == room_id {
                                            ctx.snapshot = snap.clone();
                                        }
                                    }
                                }

                                let _ = mpv_tx.send(MpvCommand::PushOsdRoomState);
                                let _ = mpv_tx.send(MpvCommand::SyncToRoom);
                                if media_changed {
                                    let _ = event_tx
                                        .send(WatchPartyEvent::RemoteMediaChanged(snap.media.clone()));
                                }
                                let _ = event_tx.send(WatchPartyEvent::RoomUpdated(snap));
                                egui_ctx.request_repaint();
                            }
                        }
                    }
                }
                current_event.clear();
                current_data.clear();
                continue;
            }
            if let Some(rest) = trimmed_end.strip_prefix("event:") {
                current_event = rest.trim().to_string();
            } else if let Some(rest) = trimmed_end.strip_prefix("data:") {
                if !current_data.is_empty() {
                    current_data.push('\n');
                }
                current_data.push_str(rest.trim());
            }
        }

        if !stop_sse.load(Ordering::SeqCst) {
            thread::sleep(Duration::from_millis(800));
        }
    }
}

fn push_state_write_async(
    room_id: String,
    is_playing: bool,
    position_sec: f64,
    seq_counter: Arc<AtomicU64>,
    active_room: Arc<Mutex<Option<ActiveRoomContext>>>,
    event_tx: Sender<WatchPartyEvent>,
    egui_ctx: egui::Context,
) {
    let my_seq = seq_counter.fetch_add(1, Ordering::SeqCst) + 1;
    // Optimistically update local room snapshot so immediate comparisons don't re-fire
    if let Ok(mut g) = active_room.lock() {
        if let Some(ref mut ctx) = *g {
            if ctx.snapshot.room_id == room_id {
                ctx.snapshot.state = WatchPartyPlaybackState {
                    is_playing,
                    position_sec,
                    updated_at: now_server_ms(),
                };
            }
        }
    }
    thread::spawn(move || {
        if seq_counter.load(Ordering::SeqCst) != my_seq {
            return;
        }
        match write_room_playback_state(&room_id, is_playing, position_sec) {
            Ok(resolved) => {
                if seq_counter.load(Ordering::SeqCst) == my_seq {
                    if let Ok(mut g) = active_room.lock() {
                        if let Some(ref mut ctx) = *g {
                            if ctx.snapshot.room_id == room_id {
                                ctx.snapshot.state = resolved;
                            }
                        }
                    }
                }
            }
            Err(err) => {
                if seq_counter.load(Ordering::SeqCst) == my_seq {
                    let _ = event_tx.send(WatchPartyEvent::SyncError(err.to_string()));
                    egui_ctx.request_repaint();
                }
            }
        }
    });
}

fn run_mpv_ipc_sync_loop(
    stop_mpv: Arc<AtomicBool>,
    telemetry: Arc<Mutex<LiveMpvTelemetry>>,
    reconnect_seq: Arc<AtomicU64>,
    mpv_fullscreen: Arc<AtomicBool>,
    active_room: Arc<Mutex<Option<ActiveRoomContext>>>,
    mpv_cmd_rx: Receiver<MpvCommand>,
    event_tx: Sender<WatchPartyEvent>,
    egui_ctx: egui::Context,
) {
    let mut last_wp_cmd_token = String::new();

    while !stop_mpv.load(Ordering::SeqCst) {
        let want_al_id = telemetry
            .lock()
            .ok()
            .map(|g| g.anilist_id.clone())
            .unwrap_or_default();

        if want_al_id.is_empty() {
            while let Ok(cmd) = mpv_cmd_rx.try_recv() {
                if matches!(cmd, MpvCommand::Shutdown) {
                    return;
                }
            }
            thread::sleep(Duration::from_millis(250));
            continue;
        }

        let current_al_id = want_al_id;
        let conn_reconnect_seq = reconnect_seq.load(Ordering::SeqCst);
        let sock_path = mpv_ipc_socket_for_anilist_id(&current_al_id);

        #[cfg(unix)]
        let conn = std::os::unix::net::UnixStream::connect(&sock_path).ok();
        #[cfg(windows)]
        let conn = std::fs::OpenOptions::new()
            .read(true)
            .write(true)
            .open(&sock_path)
            .ok();

        let Some(mut writer_stream) = conn else {
            thread::sleep(Duration::from_millis(300));
            continue;
        };

        #[cfg(unix)]
        let reader_stream = match writer_stream.try_clone() {
            Ok(s) => {
                let _ = s.set_read_timeout(Some(Duration::from_millis(250)));
                let _ = writer_stream.set_write_timeout(Some(Duration::from_millis(400)));
                s
            }
            Err(_) => {
                thread::sleep(Duration::from_millis(300));
                continue;
            }
        };
        #[cfg(windows)]
        let reader_stream = match std::fs::OpenOptions::new()
            .read(true)
            .write(true)
            .open(&sock_path)
        {
            Ok(s) => s,
            Err(_) => {
                thread::sleep(Duration::from_millis(300));
                continue;
            }
        };

        if let Ok(mut g) = telemetry.lock() {
            g.connected = true;
        }

        // Subscribe to mpv properties
        for (obs_id, prop) in [
            (1, "pause"),
            (2, "time-pos"),
            (3, "paused-for-cache"),
            (4, "seeking"),
            (5, "script-opts"),
            (6, "fullscreen"),
        ] {
            let cmd = json!({ "command": ["observe_property", obs_id, prop] });
            let _ = writeln!(writer_stream, "{cmd}");
        }
        let _ = writer_stream.flush();

        // Push initial OSD state
        last_wp_cmd_token.clear();
        send_osd_state_to_mpv(&mut writer_stream, &active_room);

        let mut reader = BufReader::new(reader_stream);
        let mut line = String::new();

        // Feedback-loop suppression & local tracking state
        let mut suppress_until: Option<Instant> = None;
        let mut last_applied_remote_playing: Option<(bool, Instant)> = None;
        let mut last_applied_remote_seek: Option<(f64, Instant)> = None;
        let mut has_time_pos = false;
        let mut prev_pos_sec: f64 = 0.0;
        let mut prev_pos_at = Instant::now();
        let mut local_is_paused = false;
        let mut local_paused_for_cache = false;
        let mut local_is_seeking = false;
        let mut last_periodic_drift_check = Instant::now();
        let mut pending_seek_write: Option<(f64, Instant)> = None;

        while !stop_mpv.load(Ordering::SeqCst) {
            let latest_want = telemetry
                .lock()
                .ok()
                .map(|g| g.anilist_id.clone())
                .unwrap_or_default();
            if latest_want != current_al_id || reconnect_seq.load(Ordering::SeqCst) != conn_reconnect_seq {
                break;
            }

            // Drain commands from SSE / UI
            let mut need_sync = false;
            while let Ok(cmd) = mpv_cmd_rx.try_recv() {
                match cmd {
                    MpvCommand::Shutdown => return,
                    MpvCommand::SyncToRoom => need_sync = true,
                    MpvCommand::PushOsdRoomState => {
                        send_osd_state_to_mpv(&mut writer_stream, &active_room);
                    }
                    MpvCommand::SetFullscreen(fs) => {
                        let c = json!({ "command": ["set_property", "fullscreen", fs] });
                        let _ = writeln!(writer_stream, "{c}");
                        let _ = writer_stream.flush();
                        mpv_fullscreen.store(fs, Ordering::SeqCst);
                    }
                    MpvCommand::ShowToast(msg) => {
                        let c = json!({
                            "command": ["script-message-to", "ani_controls", "wp-toast", msg]
                        });
                        let _ = writeln!(writer_stream, "{c}");
                        let _ = writer_stream.flush();
                    }
                }
            }

            if need_sync && has_time_pos {
                apply_room_state_to_mpv(
                    &mut writer_stream,
                    &active_room,
                    local_is_paused,
                    prev_pos_sec,
                    local_paused_for_cache,
                    &mut suppress_until,
                    &mut last_applied_remote_playing,
                    &mut last_applied_remote_seek,
                );
            }

            // Flush debounced local user seek write once seeking settles
            if let Some((seek_pos, queued_at)) = pending_seek_write {
                if !local_is_seeking && queued_at.elapsed() >= Duration::from_millis(220) {
                    pending_seek_write = None;
                    maybe_write_local_state_to_firebase(
                        &active_room,
                        !local_is_paused,
                        seek_pos,
                        local_paused_for_cache,
                        suppress_until,
                        last_applied_remote_playing,
                        last_applied_remote_seek,
                        &event_tx,
                        &egui_ctx,
                    );
                }
            }

            // Periodic 1.2s drift check (keeps guests locked to host & snaps back if drifted > 2.0s)
            if has_time_pos && last_periodic_drift_check.elapsed() >= Duration::from_millis(1200) {
                last_periodic_drift_check = Instant::now();
                if let Some((can_ctrl, room_playing, target_sec)) =
                    snapshot_control_and_target(&active_room)
                {
                    if !can_ctrl {
                        // Guests in host-only mode stay strictly synced to host
                        apply_room_state_to_mpv(
                            &mut writer_stream,
                            &active_room,
                            local_is_paused,
                            prev_pos_sec,
                            local_paused_for_cache,
                            &mut suppress_until,
                            &mut last_applied_remote_playing,
                            &mut last_applied_remote_seek,
                        );
                    } else if !local_paused_for_cache
                        && !local_is_seeking
                        && (!local_is_paused == room_playing)
                        && (prev_pos_sec - target_sec).abs() > DRIFT_TOLERANCE_SECS + 1.0
                        && suppress_until.is_none_or(|u| Instant::now() > u)
                    {
                        // Even with control, if no local seek is pending and remote drifted far ahead
                        let _ = target_sec;
                    }
                }
            }

            line.clear();
            match reader.read_line(&mut line) {
                Ok(0) => {
                    // mpv closed
                    if let Ok(mut g) = telemetry.lock() {
                        g.connected = false;
                    }
                    break;
                }
                Ok(_) => {
                    let Ok(ev) = serde_json::from_str::<Value>(&line) else {
                        continue;
                    };
                    let event_type = ev.get("event").and_then(|e| e.as_str()).unwrap_or("");
                    if event_type == "property-change" {
                        let prop_name = ev.get("name").and_then(|n| n.as_str()).unwrap_or("");
                        match prop_name {
                            "pause" => {
                                if let Some(paused) = ev.get("data").and_then(|d| d.as_bool()) {
                                    local_is_paused = paused;
                                    if let Ok(mut g) = telemetry.lock() {
                                        g.is_paused = paused;
                                    }
                                    let local_playing = !paused;
                                    let is_suppressed = suppress_until
                                        .is_some_and(|u| Instant::now() <= u)
                                        || last_applied_remote_playing.is_some_and(|(rp, ts)| {
                                            rp == local_playing
                                                && ts.elapsed() < Duration::from_millis(1200)
                                        });
                                    if !is_suppressed && !local_paused_for_cache {
                                        if let Some((can_ctrl, _, _)) =
                                            snapshot_control_and_target(&active_room)
                                        {
                                            if can_ctrl {
                                                maybe_write_local_state_to_firebase(
                                                    &active_room,
                                                    local_playing,
                                                    prev_pos_sec,
                                                    local_paused_for_cache,
                                                    suppress_until,
                                                    last_applied_remote_playing,
                                                    last_applied_remote_seek,
                                                    &event_tx,
                                                    &egui_ctx,
                                                );
                                            } else {
                                                // Revert unauthorized guest pause/play smoothly
                                                apply_room_state_to_mpv(
                                                    &mut writer_stream,
                                                    &active_room,
                                                    local_is_paused,
                                                    prev_pos_sec,
                                                    local_paused_for_cache,
                                                    &mut suppress_until,
                                                    &mut last_applied_remote_playing,
                                                    &mut last_applied_remote_seek,
                                                );
                                            }
                                        }
                                    }
                                }
                            }
                            "time-pos" => {
                                if let Some(pos) = ev.get("data").and_then(|d| d.as_f64()) {
                                    if pos.is_finite() && pos >= 0.0 {
                                        let now = Instant::now();
                                        if !has_time_pos {
                                            has_time_pos = true;
                                            prev_pos_sec = pos;
                                            prev_pos_at = now;
                                            if let Ok(mut g) = telemetry.lock() {
                                                g.position_sec = pos;
                                            }
                                            apply_room_state_to_mpv(
                                                &mut writer_stream,
                                                &active_room,
                                                local_is_paused,
                                                prev_pos_sec,
                                                local_paused_for_cache,
                                                &mut suppress_until,
                                                &mut last_applied_remote_playing,
                                                &mut last_applied_remote_seek,
                                            );
                                            continue;
                                        }
                                        let elapsed =
                                            now.duration_since(prev_pos_at).as_secs_f64();
                                        let expected_advance = if local_is_paused {
                                            0.0
                                        } else {
                                            elapsed * 2.2 + 0.8
                                        };
                                        let jump = (pos - prev_pos_sec).abs();
                                        prev_pos_sec = pos;
                                        prev_pos_at = now;
                                        if let Ok(mut g) = telemetry.lock() {
                                            g.position_sec = pos;
                                        }

                                        // Detect user-initiated seek jump (> 2.2s unexpected jump)
                                        if jump > expected_advance.max(2.2) {
                                            let is_suppressed = suppress_until
                                                .is_some_and(|u| now <= u)
                                                || last_applied_remote_seek.is_some_and(
                                                    |(target, ts)| {
                                                        (pos - target).abs() <= 2.6
                                                            && ts.elapsed()
                                                                < Duration::from_millis(2500)
                                                    },
                                                );
                                            if !is_suppressed && !local_paused_for_cache {
                                                if let Some((can_ctrl, _, _)) =
                                                    snapshot_control_and_target(&active_room)
                                                {
                                                    if can_ctrl {
                                                        pending_seek_write = Some((pos, now));
                                                    } else {
                                                        apply_room_state_to_mpv(
                                                            &mut writer_stream,
                                                            &active_room,
                                                            local_is_paused,
                                                            prev_pos_sec,
                                                            local_paused_for_cache,
                                                            &mut suppress_until,
                                                            &mut last_applied_remote_playing,
                                                            &mut last_applied_remote_seek,
                                                        );
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            "paused-for-cache" => {
                                if let Some(buffering) = ev.get("data").and_then(|d| d.as_bool()) {
                                    let was_buffering = local_paused_for_cache;
                                    local_paused_for_cache = buffering;
                                    if let Ok(mut g) = telemetry.lock() {
                                        g.paused_for_cache = buffering;
                                    }
                                    // When local buffering ends, snap back to current live target position!
                                    if was_buffering && !buffering {
                                        apply_room_state_to_mpv(
                                            &mut writer_stream,
                                            &active_room,
                                            local_is_paused,
                                            prev_pos_sec,
                                            false,
                                            &mut suppress_until,
                                            &mut last_applied_remote_playing,
                                            &mut last_applied_remote_seek,
                                        );
                                    }
                                }
                            }
                            "seeking" => {
                                if let Some(sk) = ev.get("data").and_then(|d| d.as_bool()) {
                                    local_is_seeking = sk;
                                }
                            }
                            "script-opts" => {
                                if let Some(cmd_raw) = ev
                                    .get("data")
                                    .and_then(|d| d.get("ani_wp_cmd"))
                                    .and_then(|x| x.as_str())
                                {
                                    let token = cmd_raw.trim();
                                    if !token.is_empty() && token != last_wp_cmd_token {
                                        last_wp_cmd_token = token.to_string();
                                        let action = token
                                            .split_once(':')
                                            .map(|(_, act)| act.trim())
                                            .unwrap_or(token);
                                        handle_mpv_osd_wp_action(
                                            action,
                                            &active_room,
                                            &event_tx,
                                            &egui_ctx,
                                        );
                                    }
                                }
                            }
                            "fullscreen" => {
                                if let Some(fs) = ev.get("data").and_then(|d| d.as_bool()) {
                                    mpv_fullscreen.store(fs, Ordering::SeqCst);
                                }
                            }
                            _ => {}
                        }
                    } else if event_type == "file-loaded" {
                        send_osd_state_to_mpv(&mut writer_stream, &active_room);
                    }
                }
                Err(e)
                    if e.kind() == std::io::ErrorKind::WouldBlock
                        || e.kind() == std::io::ErrorKind::TimedOut =>
                {
                    continue;
                }
                Err(_) => {
                    if let Ok(mut g) = telemetry.lock() {
                        g.connected = false;
                    }
                    break;
                }
            }
        }
        thread::sleep(Duration::from_millis(200));
    }
}

fn handle_mpv_osd_wp_action(
    action: &str,
    active_room: &Arc<Mutex<Option<ActiveRoomContext>>>,
    event_tx: &Sender<WatchPartyEvent>,
    egui_ctx: &egui::Context,
) {
    match action {
        "start" => {
            let has_room = active_room.lock().ok().is_some_and(|g| g.is_some());
            if has_room {
                let _ = event_tx.send(WatchPartyEvent::MpvOpenInviteModalRequested);
            } else {
                let _ = event_tx.send(WatchPartyEvent::MpvStartPartyRequested);
            }
            egui_ctx.request_repaint();
        }
        "invite" => {
            let _ = event_tx.send(WatchPartyEvent::MpvOpenInviteModalRequested);
            egui_ctx.request_repaint();
        }
        "copy_code" => {
            if let Some(code) = active_room
                .lock()
                .ok()
                .and_then(|g| g.as_ref().map(|c| c.snapshot.room_id.clone()))
            {
                let _ = event_tx.send(WatchPartyEvent::MpvCopyRoomCodeRequested(code));
                egui_ctx.request_repaint();
            }
        }
        "toggle_control" => {
            let _ = event_tx.send(WatchPartyEvent::MpvToggleGuestsControlRequested);
            egui_ctx.request_repaint();
        }
        "ping" => {
            let _ = event_tx.send(WatchPartyEvent::MpvGuestPingRequested);
            egui_ctx.request_repaint();
        }
        "leave" => {
            let _ = event_tx.send(WatchPartyEvent::MpvLeavePartyRequested);
            egui_ctx.request_repaint();
        }
        other => {
            if let Some(ep_no) = other.strip_prefix("ep_switched:") {
                let clean = ep_no.trim();
                if !clean.is_empty() {
                    let _ = event_tx
                        .send(WatchPartyEvent::MpvEpisodeSwitched(clean.to_string()));
                    egui_ctx.request_repaint();
                }
            }
        }
    }
}

fn snapshot_control_and_target(
    active_room: &Arc<Mutex<Option<ActiveRoomContext>>>,
) -> Option<(bool, bool, f64)> {
    let g = active_room.lock().ok()?;
    let ctx = g.as_ref()?;
    let can_ctrl = ctx.snapshot.host_uid == ctx.my_uid || ctx.snapshot.allow_guests_control;
    let target = ctx.snapshot.state.live_target_position_sec(now_server_ms());
    Some((can_ctrl, ctx.snapshot.state.is_playing, target))
}

#[allow(clippy::too_many_arguments)]
fn apply_room_state_to_mpv<W: Write>(
    writer: &mut W,
    active_room: &Arc<Mutex<Option<ActiveRoomContext>>>,
    local_is_paused: bool,
    local_pos_sec: f64,
    local_paused_for_cache: bool,
    suppress_until: &mut Option<Instant>,
    last_applied_remote_playing: &mut Option<(bool, Instant)>,
    last_applied_remote_seek: &mut Option<(f64, Instant)>,
) {
    if local_paused_for_cache {
        return;
    }
    let Some((_, want_playing, target_sec)) = snapshot_control_and_target(active_room) else {
        return;
    };
    let now = Instant::now();
    let want_paused = !want_playing;
    let mut sent_any = false;

    if local_is_paused != want_paused {
        *suppress_until = Some(now + Duration::from_millis(950));
        *last_applied_remote_playing = Some((want_playing, now));
        let cmd = json!({ "command": ["set_property", "pause", want_paused] });
        let _ = writeln!(writer, "{cmd}");
        sent_any = true;
    }

    if (local_pos_sec - target_sec).abs() > DRIFT_TOLERANCE_SECS {
        *suppress_until = Some(now + Duration::from_millis(1200));
        *last_applied_remote_seek = Some((target_sec, now));
        let cmd = json!({
            "command": ["no-osd", "seek", format!("{target_sec:.2}"), "absolute+exact"]
        });
        let _ = writeln!(writer, "{cmd}");
        sent_any = true;
    }

    if sent_any {
        let _ = writer.flush();
    }
}

#[allow(clippy::too_many_arguments)]
fn maybe_write_local_state_to_firebase(
    active_room: &Arc<Mutex<Option<ActiveRoomContext>>>,
    local_is_playing: bool,
    local_pos_sec: f64,
    local_paused_for_cache: bool,
    suppress_until: Option<Instant>,
    last_applied_remote_playing: Option<(bool, Instant)>,
    last_applied_remote_seek: Option<(f64, Instant)>,
    event_tx: &Sender<WatchPartyEvent>,
    egui_ctx: &egui::Context,
) {
    if local_paused_for_cache {
        return;
    }
    if suppress_until.is_some_and(|u| Instant::now() <= u) {
        return;
    }
    let write_req = active_room.lock().ok().and_then(|g| {
        let ctx = g.as_ref()?;
        let can_ctrl = ctx.snapshot.host_uid == ctx.my_uid || ctx.snapshot.allow_guests_control;
        if !can_ctrl {
            return None;
        }
        let remote_target = ctx.snapshot.state.live_target_position_sec(now_server_ms());
        let same_play = ctx.snapshot.state.is_playing == local_is_playing;
        let within_tolerance = (local_pos_sec - remote_target).abs() <= DRIFT_TOLERANCE_SECS;
        // Semantic echo guard: never re-write if already matching room state within 2s tolerance
        if same_play && within_tolerance {
            return None;
        }
        if same_play {
            if let Some((applied_pos, ts)) = last_applied_remote_seek {
                if (local_pos_sec - applied_pos).abs() <= 2.6
                    && ts.elapsed() < Duration::from_millis(2500)
                {
                    return None;
                }
            }
        } else if let Some((applied_play, ts)) = last_applied_remote_playing {
            if applied_play == local_is_playing && ts.elapsed() < Duration::from_millis(1200) {
                return None;
            }
        }
        Some((
            ctx.snapshot.room_id.clone(),
            Arc::clone(&ctx.state_write_seq),
        ))
    });

    if let Some((room_id, seq)) = write_req {
        push_state_write_async(
            room_id,
            local_is_playing,
            local_pos_sec,
            seq,
            Arc::clone(active_room),
            event_tx.clone(),
            egui_ctx.clone(),
        );
    }
}

fn send_osd_state_to_mpv<W: Write>(
    writer: &mut W,
    active_room: &Arc<Mutex<Option<ActiveRoomContext>>>,
) {
    let payload = if let Some(ctx_data) = active_room.lock().ok().and_then(|g| {
        g.as_ref().map(|c| {
            json!({
                "active": true,
                "room_id": c.snapshot.room_id,
                "is_host": c.snapshot.host_uid == c.my_uid,
                "host_name": c.snapshot.host_name,
                "allow_guests_control": c.snapshot.allow_guests_control,
                "member_count": c.snapshot.members.len().max(1),
            })
        })
    }) {
        ctx_data
    } else {
        json!({ "active": false })
    };
    let cmd = json!({
        "command": ["script-message-to", "ani_controls", "wp-update", payload.to_string()]
    });
    let _ = writeln!(writer, "{cmd}");
    let _ = writer.flush();
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_rfc1123_http_date_accurately() {
        // Thu, 01 Jan 1970 00:00:00 GMT == 0
        assert_eq!(
            parse_http_date_to_epoch_ms("Thu, 01 Jan 1970 00:00:00 GMT"),
            Some(0)
        );
        // Mon, 07 Dec 2026 06:16:00 GMT
        let ms = parse_http_date_to_epoch_ms("Mon, 07 Dec 2026 06:16:00 GMT").unwrap();
        assert_eq!(ms, 1_796_624_160_000);
    }

    #[test]
    fn sse_put_and_patch_maintain_room_snapshot_and_deletions() {
        let mut root = Value::Null;
        apply_sse_put(
            &mut root,
            "/",
            json!({
                "host_uid": "uid_host",
                "host_name": "Keera",
                "allow_guests_control": false,
                "media": {
                    "media_id": "21:1089:21",
                    "media_type": "anime",
                    "title": "One Piece",
                    "episode_label": "1015",
                    "episode_number": 1015,
                    "source_id": "sub|Kiwi|1080p",
                    "poster_url": "https://example.com/poster.jpg"
                },
                "state": {
                    "is_playing": true,
                    "position_sec": 120.5,
                    "updated_at": 1_700_000_000_000_i64
                },
                "members": {
                    "uid_host": {
                        "user_id": "keera",
                        "name": "Keera",
                        "avatar": "crimson_blade",
                        "joined_at": 1_700_000_000_000_i64
                    }
                }
            }),
        );

        // Add guest member via nested put
        apply_sse_put(
            &mut root,
            "/members/uid_guest",
            json!({
                "user_id": "omar",
                "name": "Omar",
                "avatar": "",
                "joined_at": 1_700_000_005_000_i64
            }),
        );

        // Patch state
        apply_sse_patch(
            &mut root,
            "/state",
            json!({
                "is_playing": false,
                "position_sec": 145.0
            }),
        );

        let snap = WatchPartyRoomSnapshot::from_rtdb_json("ROOM1234", &root).unwrap();
        assert_eq!(snap.members.len(), 2);
        assert!(!snap.state.is_playing);
        assert!((snap.state.position_sec - 145.0).abs() < 0.01);

        // Remove guest member via null put
        apply_sse_put(&mut root, "/members/uid_guest", Value::Null);
        let snap2 = WatchPartyRoomSnapshot::from_rtdb_json("ROOM1234", &root).unwrap();
        assert_eq!(snap2.members.len(), 1);
        assert_eq!(snap2.members[0].uid, "uid_host");
    }

    #[test]
    fn live_target_position_advances_only_when_playing() {
        let playing = WatchPartyPlaybackState {
            is_playing: true,
            position_sec: 50.0,
            updated_at: 1_000_000,
        };
        assert!((playing.live_target_position_sec(1_004_500) - 54.5).abs() < 0.001);

        let paused = WatchPartyPlaybackState {
            is_playing: false,
            position_sec: 50.0,
            updated_at: 1_000_000,
        };
        assert!((paused.live_target_position_sec(1_050_000) - 50.0).abs() < 0.001);
    }

    #[test]
    fn matches_exact_server_and_quality_from_source_id() {
        let cands = vec![
            StreamCandidate {
                quality: "1080p".to_string(),
                server: "HD-1".to_string(),
                video_url: "https://a".to_string(),
                referer: String::new(),
                origin: String::new(),
                is_hls: true,
                audio_url: String::new(),
                subtitle: crate::models::RawSubtitleRef::None,
                skip_times: String::new(),
                user_agent: String::new(),
            },
            StreamCandidate {
                quality: "720p".to_string(),
                server: "Kiwi".to_string(),
                video_url: "https://b".to_string(),
                referer: String::new(),
                origin: String::new(),
                is_hls: true,
                audio_url: String::new(),
                subtitle: crate::models::RawSubtitleRef::None,
                skip_times: String::new(),
                user_agent: String::new(),
            },
        ];
        assert_eq!(
            match_candidate_index(&cands, Some("sub|Kiwi|720p"), "best"),
            1
        );
        assert_eq!(
            match_candidate_index(&cands, Some("dub|Kiwi|1080p"), "best"),
            1
        );
        assert_eq!(
            parse_watch_mode_from_source(Some("dub|Kiwi|1080p"), WatchMode::Sub),
            WatchMode::Dub
        );
    }
}
