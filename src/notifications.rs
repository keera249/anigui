use crate::accounts::{
    FriendRequestItem, FriendUser, RecommendationItem, SocialInboxPayload, WatchInviteItem,
    global_ani_dir,
};
use crate::i18n::AppLanguage;
use serde::{Deserialize, Serialize};
use std::collections::{HashMap, HashSet};
use std::path::PathBuf;

const RETENTION_SECS: u64 = 30 * 86_400;

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct NotifiedSocialState {
    #[serde(default)]
    pub seeded: bool,
    #[serde(default)]
    pub friend_request_ids: HashMap<i64, u64>,
    #[serde(default)]
    pub recommendation_ids: HashMap<i64, u64>,
    #[serde(default)]
    pub watch_invite_ids: HashMap<i64, u64>,
    #[serde(default)]
    pub outgoing_request_user_ids: HashMap<String, u64>,
    #[serde(default)]
    pub notified_accepted_friend_ids: HashMap<String, u64>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SocialNotificationEvent {
    FriendRequest(FriendRequestItem),
    FriendAccepted(FriendUser),
    Recommendation(RecommendationItem),
    WatchInvite(WatchInviteItem),
}

fn sanitize_profile_id(id: &str) -> String {
    let cleaned: String = id
        .trim()
        .to_ascii_lowercase()
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() || c == '_' || c == '-' {
                c
            } else {
                '_'
            }
        })
        .collect();
    if cleaned.is_empty() {
        "user".to_string()
    } else {
        cleaned
    }
}

fn notified_social_path(profile_id: &str) -> PathBuf {
    global_ani_dir()
        .join("profiles")
        .join(sanitize_profile_id(profile_id))
        .join("notified-social.json")
}

pub fn load_notified_social(profile_id: &str) -> NotifiedSocialState {
    let path = notified_social_path(profile_id);
    std::fs::read_to_string(&path)
        .ok()
        .and_then(|raw| serde_json::from_str::<NotifiedSocialState>(&raw).ok())
        .unwrap_or_default()
}

pub fn save_notified_social(profile_id: &str, state: &NotifiedSocialState) {
    let path = notified_social_path(profile_id);
    if let Some(parent) = path.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    let Ok(payload) = serde_json::to_string_pretty(state) else {
        return;
    };
    let tmp = path.with_extension(format!("json.tmp.{}", std::process::id()));
    if std::fs::write(&tmp, payload.as_bytes()).is_ok() {
        if std::fs::rename(&tmp, &path).is_err() {
            let _ = std::fs::write(&path, payload.as_bytes());
            let _ = std::fs::remove_file(&tmp);
        }
    }
}

fn normalize_uid(id: &str) -> String {
    id.trim().to_ascii_lowercase()
}

fn prune_i64_map(
    prev: &HashMap<i64, u64>,
    active_ids: &HashSet<i64>,
    now_unix: u64,
) -> HashMap<i64, u64> {
    prev.iter()
        .filter(|(id, ts)| active_ids.contains(id) || now_unix.saturating_sub(**ts) <= RETENTION_SECS)
        .map(|(id, ts)| (*id, *ts))
        .collect()
}

fn prune_string_map(
    prev: &HashMap<String, u64>,
    active_ids: &HashSet<String>,
    now_unix: u64,
) -> HashMap<String, u64> {
    prev.iter()
        .filter(|(id, ts)| active_ids.contains(*id) || now_unix.saturating_sub(**ts) <= RETENTION_SECS)
        .map(|(id, ts)| (id.clone(), *ts))
        .collect()
}

/// Evaluates social inbox items against persisted state.
/// On first run (`!prev.seeded`), records existing items silently without returning events
/// so old friend requests, recommendations, or invites do not spam the user.
pub fn evaluate_social_inbox(
    prev: &NotifiedSocialState,
    payload: &SocialInboxPayload,
    active_room_id: Option<&str>,
    now_unix: u64,
) -> (NotifiedSocialState, Vec<SocialNotificationEvent>) {
    let valid_incoming: Vec<&FriendRequestItem> = payload
        .incoming_requests
        .iter()
        .filter(|r| r.friendship_id > 0)
        .collect();
    let valid_recs: Vec<&RecommendationItem> = payload
        .recommendations
        .iter()
        .filter(|r| r.id > 0)
        .collect();
    let active_invites: Vec<&WatchInviteItem> = payload
        .watch_invites
        .iter()
        .filter(|w| w.id > 0 && (w.expires_at == 0 || w.expires_at > now_unix))
        .collect();

    let active_req_ids: HashSet<i64> = valid_incoming.iter().map(|r| r.friendship_id).collect();
    let active_rec_ids: HashSet<i64> = valid_recs.iter().map(|r| r.id).collect();
    let active_inv_ids: HashSet<i64> = active_invites.iter().map(|w| w.id).collect();
    let active_friend_ids: HashSet<String> = payload
        .friends
        .iter()
        .map(|f| normalize_uid(&f.id))
        .filter(|id| !id.is_empty())
        .collect();

    let mut next_outgoing: HashMap<String, u64> = HashMap::new();
    for req in &payload.outgoing_requests {
        let uid = normalize_uid(&req.user_id);
        if !uid.is_empty() {
            let ts = prev
                .outgoing_request_user_ids
                .get(&uid)
                .copied()
                .unwrap_or(if req.created_at > 0 { req.created_at } else { now_unix });
            next_outgoing.insert(uid, ts);
        }
    }

    if !prev.seeded {
        let mut seeded_reqs = prune_i64_map(&prev.friend_request_ids, &active_req_ids, now_unix);
        for req in valid_incoming {
            seeded_reqs.entry(req.friendship_id).or_insert(if req.created_at > 0 {
                req.created_at
            } else {
                now_unix
            });
        }
        let mut seeded_recs = prune_i64_map(&prev.recommendation_ids, &active_rec_ids, now_unix);
        for rec in valid_recs {
            seeded_recs.entry(rec.id).or_insert(if rec.created_at > 0 {
                rec.created_at
            } else {
                now_unix
            });
        }
        let mut seeded_invs = prune_i64_map(&prev.watch_invite_ids, &active_inv_ids, now_unix);
        for inv in active_invites {
            seeded_invs.entry(inv.id).or_insert(if inv.created_at > 0 {
                inv.created_at
            } else {
                now_unix
            });
        }
        let seeded_accepted =
            prune_string_map(&prev.notified_accepted_friend_ids, &active_friend_ids, now_unix);
        return (
            NotifiedSocialState {
                seeded: true,
                friend_request_ids: seeded_reqs,
                recommendation_ids: seeded_recs,
                watch_invite_ids: seeded_invs,
                outgoing_request_user_ids: next_outgoing,
                notified_accepted_friend_ids: seeded_accepted,
            },
            Vec::new(),
        );
    }

    let mut events = Vec::new();

    let mut next_req_ids = prune_i64_map(&prev.friend_request_ids, &active_req_ids, now_unix);
    for req in valid_incoming {
        if !prev.friend_request_ids.contains_key(&req.friendship_id) {
            events.push(SocialNotificationEvent::FriendRequest((*req).clone()));
        }
        next_req_ids.entry(req.friendship_id).or_insert(now_unix);
    }

    let mut next_accepted =
        prune_string_map(&prev.notified_accepted_friend_ids, &active_friend_ids, now_unix);
    let mut seen_accepted_this_pass = HashSet::new();
    for friend in &payload.friends {
        let uid = normalize_uid(&friend.id);
        if uid.is_empty() {
            continue;
        }
        if prev.outgoing_request_user_ids.contains_key(&uid)
            && !prev.notified_accepted_friend_ids.contains_key(&uid)
            && seen_accepted_this_pass.insert(uid.clone())
        {
            events.push(SocialNotificationEvent::FriendAccepted(friend.clone()));
            next_accepted.insert(uid, now_unix);
        }
    }

    let mut next_rec_ids = prune_i64_map(&prev.recommendation_ids, &active_rec_ids, now_unix);
    for rec in valid_recs {
        if !rec.is_read && !prev.recommendation_ids.contains_key(&rec.id) {
            events.push(SocialNotificationEvent::Recommendation((*rec).clone()));
        }
        next_rec_ids.entry(rec.id).or_insert(now_unix);
    }

    let mut next_inv_ids = prune_i64_map(&prev.watch_invite_ids, &active_inv_ids, now_unix);
    for inv in active_invites {
        let same_room = active_room_id.is_some_and(|r| !r.is_empty() && r == inv.room_id);
        if !same_room && !prev.watch_invite_ids.contains_key(&inv.id) {
            events.push(SocialNotificationEvent::WatchInvite((*inv).clone()));
        }
        next_inv_ids.entry(inv.id).or_insert(now_unix);
    }

    (
        NotifiedSocialState {
            seeded: true,
            friend_request_ids: next_req_ids,
            recommendation_ids: next_rec_ids,
            watch_invite_ids: next_inv_ids,
            outgoing_request_user_ids: next_outgoing,
            notified_accepted_friend_ids: next_accepted,
        },
        events,
    )
}

/// Returns plain (unshaped) UTF-8 title & body strings for OS notifications or raw templates.
pub fn format_social_notification(
    lang: AppLanguage,
    event: &SocialNotificationEvent,
) -> (String, String) {
    let is_ar = lang == AppLanguage::Arabic;
    match event {
        SocialNotificationEvent::FriendRequest(req) => {
            let sender = if req.name.trim().is_empty() {
                req.user_id.trim()
            } else {
                req.name.trim()
            };
            if is_ar {
                (
                    "طلب صداقة جديد".to_string(),
                    format!("أرسل لك {sender} طلب صداقة"),
                )
            } else {
                (
                    "New Friend Request".to_string(),
                    format!("{sender} sent you a friend request"),
                )
            }
        }
        SocialNotificationEvent::FriendAccepted(friend) => {
            let name = if friend.name.trim().is_empty() {
                friend.id.trim()
            } else {
                friend.name.trim()
            };
            if is_ar {
                (
                    "تم قبول طلب الصداقة".to_string(),
                    format!("قبل {name} طلب الصداقة الخاص بك"),
                )
            } else {
                (
                    "Friend Request Accepted".to_string(),
                    format!("{name} accepted your friend request"),
                )
            }
        }
        SocialNotificationEvent::Recommendation(rec) => {
            let sender = if rec.sender_name.trim().is_empty() {
                rec.sender_id.trim()
            } else {
                rec.sender_name.trim()
            };
            let kind_label = if rec.media_type.eq_ignore_ascii_case("movie")
                || rec.media_id.starts_with("mv_")
            {
                if is_ar { "فيلماً" } else { "a movie" }
            } else if rec.media_type.eq_ignore_ascii_case("series")
                || rec.media_id.starts_with("tv_")
            {
                if is_ar { "مسلسلاً" } else { "a series" }
            } else if is_ar {
                "أنمي"
            } else {
                "an anime"
            };
            let title = if is_ar {
                format!("اقترح لك {sender} {kind_label}")
            } else {
                format!("{sender} recommended {kind_label}")
            };
            let clean_note = rec.note.trim();
            let body = if clean_note.is_empty() {
                rec.title.clone()
            } else {
                format!("{} — {clean_note}", rec.title)
            };
            (title, body)
        }
        SocialNotificationEvent::WatchInvite(inv) => {
            let sender = if inv.sender_name.trim().is_empty() {
                inv.sender_id.trim()
            } else {
                inv.sender_name.trim()
            };
            let ep_suffix = inv
                .episode_label
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(|ep| format!(" ({ep})"))
                .unwrap_or_default();
            if is_ar {
                (
                    "دعوة مشاهدة مشتركة".to_string(),
                    format!("يدعوك {sender} لمشاهدة {}{ep_suffix}", inv.title),
                )
            } else {
                (
                    "Watch Party Invite".to_string(),
                    format!("{sender} invited you to watch {}{ep_suffix}", inv.title),
                )
            }
        }
    }
}

/// Dispatches an OS desktop notification on a detached background thread so UI never stalls.
pub fn send_desktop_os_notification(title: String, body: String) {
    if cfg!(test) {
        return;
    }
    let _ = std::thread::Builder::new()
        .name("ema-os-notify".to_string())
        .spawn(move || {
            #[cfg(target_os = "linux")]
            {
                use std::process::{Command, Stdio};
                let _ = Command::new("notify-send")
                    .args(["--app-name=E-MA", "--urgency=normal", "--", &title, &body])
                    .stdin(Stdio::null())
                    .stdout(Stdio::null())
                    .stderr(Stdio::null())
                    .status();
            }
            #[cfg(target_os = "macos")]
            {
                use std::process::{Command, Stdio};
                let esc = |s: &str| s.replace('\\', "\\\\").replace('"', "\\\"");
                let script = format!(
                    "display notification \"{}\" with title \"E-MA\" subtitle \"{}\"",
                    esc(&body),
                    esc(&title)
                );
                let _ = Command::new("osascript")
                    .args(["-e", &script])
                    .stdin(Stdio::null())
                    .stdout(Stdio::null())
                    .stderr(Stdio::null())
                    .status();
            }
            #[cfg(not(any(target_os = "linux", target_os = "macos")))]
            {
                let _ = (&title, &body);
            }
        });
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn first_run_seeds_silently_without_emitting_events() {
        let now = 1_700_000_100;
        let payload = SocialInboxPayload {
            incoming_requests: vec![FriendRequestItem {
                friendship_id: 11,
                user_id: "alice".to_string(),
                name: "Alice".to_string(),
                avatar: None,
                created_at: now - 60,
            }],
            outgoing_requests: vec![FriendRequestItem {
                friendship_id: 12,
                user_id: "Bob".to_string(),
                name: "Bob".to_string(),
                avatar: None,
                created_at: now - 30,
            }],
            recommendations: vec![RecommendationItem {
                id: 21,
                sender_id: "charlie".to_string(),
                sender_name: "Charlie".to_string(),
                sender_avatar: None,
                media_id: "100".to_string(),
                media_type: "anime".to_string(),
                title: "Frieren".to_string(),
                poster_url: None,
                note: String::new(),
                is_read: false,
                created_at: now - 20,
            }],
            watch_invites: vec![WatchInviteItem {
                id: 31,
                room_id: "room1".to_string(),
                sender_id: "charlie".to_string(),
                sender_name: "Charlie".to_string(),
                sender_avatar: None,
                media_id: "100".to_string(),
                media_type: "anime".to_string(),
                title: "Frieren".to_string(),
                episode_label: Some("EP 1".to_string()),
                episode_number: Some(1),
                source_id: None,
                poster_url: None,
                created_at: now - 10,
                expires_at: now + 600,
            }],
            ..Default::default()
        };

        let (state, events) = evaluate_social_inbox(&NotifiedSocialState::default(), &payload, None, now);
        assert!(events.is_empty());
        assert!(state.seeded);
        assert!(state.friend_request_ids.contains_key(&11));
        assert!(state.recommendation_ids.contains_key(&21));
        assert!(state.watch_invite_ids.contains_key(&31));
        assert!(state.outgoing_request_user_ids.contains_key("bob"));
    }

    #[test]
    fn notifies_new_requests_acceptances_recommendations_and_watch_invites_once() {
        let now = 1_700_001_000;
        let initial = SocialInboxPayload {
            outgoing_requests: vec![FriendRequestItem {
                friendship_id: 10,
                user_id: "Bob".to_string(),
                name: "Bob".to_string(),
                avatar: None,
                created_at: now - 120,
            }],
            ..Default::default()
        };
        let (seeded, _) =
            evaluate_social_inbox(&NotifiedSocialState::default(), &initial, None, now - 60);

        let updated = SocialInboxPayload {
            friends: vec![FriendUser {
                id: "bob".to_string(),
                name: "Bob".to_string(),
                avatar: None,
            }],
            incoming_requests: vec![FriendRequestItem {
                friendship_id: 51,
                user_id: "alice".to_string(),
                name: "Alice".to_string(),
                avatar: None,
                created_at: now,
            }],
            recommendations: vec![RecommendationItem {
                id: 61,
                sender_id: "bob".to_string(),
                sender_name: "Bob".to_string(),
                sender_avatar: None,
                media_id: "200".to_string(),
                media_type: "anime".to_string(),
                title: "Dandadan".to_string(),
                poster_url: None,
                note: "Peak!".to_string(),
                is_read: false,
                created_at: now,
            }],
            watch_invites: vec![WatchInviteItem {
                id: 71,
                room_id: "room_xyz".to_string(),
                sender_id: "bob".to_string(),
                sender_name: "Bob".to_string(),
                sender_avatar: None,
                media_id: "200".to_string(),
                media_type: "anime".to_string(),
                title: "Dandadan".to_string(),
                episode_label: Some("EP 4".to_string()),
                episode_number: Some(4),
                source_id: None,
                poster_url: None,
                created_at: now,
                expires_at: now + 300,
            }],
            ..Default::default()
        };

        let (next_state, events) = evaluate_social_inbox(&seeded, &updated, None, now);
        assert_eq!(events.len(), 4);
        assert!(events.iter().any(|e| matches!(e, SocialNotificationEvent::FriendRequest(r) if r.friendship_id == 51)));
        assert!(events.iter().any(|e| matches!(e, SocialNotificationEvent::FriendAccepted(f) if f.id == "bob")));
        assert!(events.iter().any(|e| matches!(e, SocialNotificationEvent::Recommendation(r) if r.id == 61)));
        assert!(events.iter().any(|e| matches!(e, SocialNotificationEvent::WatchInvite(w) if w.id == 71)));

        let (_, repeat_events) = evaluate_social_inbox(&next_state, &updated, None, now + 15);
        assert!(repeat_events.is_empty());
    }

    #[test]
    fn skips_read_recommendations_expired_invites_and_active_room_invites() {
        let now = 1_700_002_000;
        let seeded = NotifiedSocialState {
            seeded: true,
            ..Default::default()
        };
        let payload = SocialInboxPayload {
            recommendations: vec![
                RecommendationItem {
                    id: 81,
                    sender_id: "a".to_string(),
                    sender_name: "A".to_string(),
                    sender_avatar: None,
                    media_id: "1".to_string(),
                    media_type: "anime".to_string(),
                    title: "Read One".to_string(),
                    poster_url: None,
                    note: String::new(),
                    is_read: true,
                    created_at: now,
                },
                RecommendationItem {
                    id: 82,
                    sender_id: "a".to_string(),
                    sender_name: "A".to_string(),
                    sender_avatar: None,
                    media_id: "mv_tt1".to_string(),
                    media_type: "movie".to_string(),
                    title: "Unread Movie".to_string(),
                    poster_url: None,
                    note: String::new(),
                    is_read: false,
                    created_at: now,
                },
            ],
            watch_invites: vec![
                WatchInviteItem {
                    id: 91,
                    room_id: "room_active".to_string(),
                    sender_id: "a".to_string(),
                    sender_name: "A".to_string(),
                    sender_avatar: None,
                    media_id: "1".to_string(),
                    media_type: "anime".to_string(),
                    title: "Active".to_string(),
                    episode_label: None,
                    episode_number: None,
                    source_id: None,
                    poster_url: None,
                    created_at: now,
                    expires_at: now + 300,
                },
                WatchInviteItem {
                    id: 92,
                    room_id: "room_expired".to_string(),
                    sender_id: "a".to_string(),
                    sender_name: "A".to_string(),
                    sender_avatar: None,
                    media_id: "2".to_string(),
                    media_type: "anime".to_string(),
                    title: "Expired".to_string(),
                    episode_label: None,
                    episode_number: None,
                    source_id: None,
                    poster_url: None,
                    created_at: now - 100,
                    expires_at: now - 5,
                },
                WatchInviteItem {
                    id: 93,
                    room_id: "room_other".to_string(),
                    sender_id: "a".to_string(),
                    sender_name: "A".to_string(),
                    sender_avatar: None,
                    media_id: "tv_tt2".to_string(),
                    media_type: "series".to_string(),
                    title: "Fresh Invite".to_string(),
                    episode_label: None,
                    episode_number: None,
                    source_id: None,
                    poster_url: None,
                    created_at: now,
                    expires_at: now + 300,
                },
            ],
            ..Default::default()
        };

        let (state, events) = evaluate_social_inbox(&seeded, &payload, Some("room_active"), now);
        assert_eq!(events.len(), 2);
        assert!(events.iter().any(|e| matches!(e, SocialNotificationEvent::Recommendation(r) if r.id == 82)));
        assert!(events.iter().any(|e| matches!(e, SocialNotificationEvent::WatchInvite(w) if w.id == 93)));
        assert!(!state.watch_invite_ids.contains_key(&92));
    }

    #[test]
    fn format_produces_localized_bilingual_strings_and_json_roundtrips() {
        let state = NotifiedSocialState {
            seeded: true,
            friend_request_ids: HashMap::from([(1, 100)]),
            recommendation_ids: HashMap::from([(2, 200)]),
            watch_invite_ids: HashMap::from([(3, 300)]),
            outgoing_request_user_ids: HashMap::from([("alice".to_string(), 400)]),
            notified_accepted_friend_ids: HashMap::from([("bob".to_string(), 500)]),
        };
        let raw = serde_json::to_string(&state).expect("serialize");
        let parsed: NotifiedSocialState = serde_json::from_str(&raw).expect("deserialize");
        assert_eq!(state, parsed);

        let ev = SocialNotificationEvent::Recommendation(RecommendationItem {
            id: 7,
            sender_id: "khalid".to_string(),
            sender_name: "Khalid".to_string(),
            sender_avatar: None,
            media_id: "1".to_string(),
            media_type: "anime".to_string(),
            title: "Monster".to_string(),
            poster_url: None,
            note: "Must watch".to_string(),
            is_read: false,
            created_at: 100,
        });
        let (en_t, en_b) = format_social_notification(AppLanguage::English, &ev);
        assert!(en_t.contains("Khalid"));
        assert!(en_b.contains("Monster"));
        assert!(en_b.contains("Must watch"));

        let (ar_t, ar_b) = format_social_notification(AppLanguage::Arabic, &ev);
        assert!(ar_t.contains("اقترح"));
        assert!(ar_b.contains("Monster"));
    }
}
