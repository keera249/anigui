import { API_BASE_URL } from '../platform/adapter';
import type {
  AnimeCollection,
  AnimeSearchResult,
  BroadcastEntry,
  CanonicalWatchedEpisodeEntry,
  FriendHistoryItem,
  HiddenCwEntry,
  HistoryEntry,
  LibraryState,
  ProfileSyncBundle,
  PublicProfile,
  ResumeInfo,
  SessionCredentials,
  SocialInbox,
  StatusList,
} from '../types/ema';

const SESSION_KEY = 'ema_session_v1';
const LOCAL_CACHE_KEY = 'ema_local_state_v1';

export function extractAnilistId(raw: string): string {
  const s = String(raw || '').trim().replace(/^al:/, '');
  return s.split('::')[0].split(':')[0].trim();
}

export function normalizeWatchedEpisodeToken(raw: string): string {
  const ascii = normalizePinDigits(raw).trim();
  if (!ascii) return '';
  const m = ascii.match(/^(?:s(\d{1,3})\s*e(\d{1,4})|(\d{1,3})x(\d{1,4}))$/i);
  if (m) {
    const s = Number(m[1] ?? m[3]);
    const e = Number(m[2] ?? m[4]);
    if (Number.isFinite(s) && Number.isFinite(e)) {
      return `S${String(s).padStart(2, '0')}E${String(e).padStart(2, '0')}`;
    }
  }
  return ascii;
}

export function watchedEpisodeKey(mediaId: string, epNo: string): string {
  const cid = extractAnilistId(mediaId);
  const cep = normalizeWatchedEpisodeToken(epNo);
  if (!cid || !cep) return '';
  return `${cid}::${cep}`;
}

export function normalizePinDigits(raw: string): string {
  let out = '';
  for (const ch of String(raw ?? '').trim()) {
    const code = ch.codePointAt(0) ?? 0;
    if (code >= 0x0660 && code <= 0x0669) out += String.fromCharCode(48 + (code - 0x0660));
    else if (code >= 0x06f0 && code <= 0x06f9) out += String.fromCharCode(48 + (code - 0x06f0));
    else if (code >= 0xff10 && code <= 0xff19) out += String.fromCharCode(48 + (code - 0xff10));
    else out += ch;
  }
  return out;
}

export function isValidPin(pin: string): boolean {
  return /^[0-9]{4}$/.test(normalizePinDigits(pin));
}

export async function hashPin(profileId: string, pin: string): Promise<string> {
  const normId = String(profileId || '').trim().toLowerCase();
  const normPin = normalizePinDigits(pin);
  const payload = `ani-gui-pin-v1:${normId}:${normPin}`;
  const data = new TextEncoder().encode(payload);
  const buf = await crypto.subtle.digest('SHA-256', data);
  return Array.from(new Uint8Array(buf))
    .map((b) => b.toString(16).padStart(2, '0'))
    .join('');
}

export function loadStoredSession(): SessionCredentials | null {
  try {
    const raw = localStorage.getItem(SESSION_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as SessionCredentials;
    if (!parsed?.id || !parsed?.pin_hash) return null;
    return parsed;
  } catch {
    return null;
  }
}

export function saveStoredSession(session: SessionCredentials | null): void {
  try {
    if (!session) localStorage.removeItem(SESSION_KEY);
    else localStorage.setItem(SESSION_KEY, JSON.stringify(session));
  } catch {
    // Ignore storage quota issues
  }
}

export function defaultLibraryState(): LibraryState {
  return {
    version: 1,
    status_lists: [
      { id: 'watching', name: 'Watching (أشاهدها)', is_default: true, items: [], visible_to_friends: true },
      { id: 'completed', name: 'Completed (شاهدتها)', is_default: true, items: [], visible_to_friends: true },
      { id: 'plan_to_watch', name: 'Plan to Watch (سأشاهدها)', is_default: true, items: [], visible_to_friends: true },
    ],
    collections: [
      { id: 'favorites', name: 'Favorites', items: [], visible_to_friends: true },
      { id: 'best_animation', name: 'Best Animation', items: [], visible_to_friends: true },
      { id: 'peak_action', name: 'Peak Action', items: [], visible_to_friends: true },
    ],
    catalog: {},
    status_tombstones: {},
    deleted_list_ids: {},
    collection_removals: {},
    deleted_collection_ids: {},
    profile_locked: false,
    profile_locked_updated_at: 0,
  };
}

export function normalizeLibraryState(raw: unknown): LibraryState {
  const base = defaultLibraryState();
  if (!raw || typeof raw !== 'object') return base;
  const obj = raw as Partial<LibraryState>;
  const lists: StatusList[] = Array.isArray(obj.status_lists) && obj.status_lists.length > 0
    ? obj.status_lists.map((l) => ({
        id: String(l.id),
        name: String(l.name || l.id),
        is_default: Boolean(l.is_default || ['watching', 'completed', 'plan_to_watch'].includes(String(l.id))),
        items: Array.isArray(l.items) ? Array.from(new Set(l.items.map((x) => extractAnilistId(String(x))).filter(Boolean))) : [],
        updated_at: Number(l.updated_at || 0),
        item_updated_at: l.item_updated_at && typeof l.item_updated_at === 'object' ? { ...l.item_updated_at } : {},
        visible_to_friends: l.visible_to_friends !== false,
        privacy_updated_at: Number(l.privacy_updated_at || 0),
      }))
    : base.status_lists;

  for (const def of base.status_lists) {
    if (!lists.some((l) => l.id === def.id)) {
      lists.push(def);
    }
  }

  const collections: AnimeCollection[] = Array.isArray(obj.collections)
    ? obj.collections.map((c) => ({
        id: String(c.id),
        name: String(c.name || c.id),
        items: Array.isArray(c.items) ? Array.from(new Set(c.items.map((x) => extractAnilistId(String(x))).filter(Boolean))) : [],
        updated_at: Number(c.updated_at || 0),
        item_updated_at: c.item_updated_at && typeof c.item_updated_at === 'object' ? { ...c.item_updated_at } : {},
        visible_to_friends: c.visible_to_friends !== false,
        privacy_updated_at: Number(c.privacy_updated_at || 0),
      }))
    : base.collections;

  return {
    version: Number(obj.version || 1),
    status_lists: lists,
    collections,
    catalog: obj.catalog && typeof obj.catalog === 'object' ? { ...(obj.catalog as Record<string, AnimeSearchResult>) } : {},
    status_tombstones: obj.status_tombstones && typeof obj.status_tombstones === 'object' ? { ...obj.status_tombstones } : {},
    deleted_list_ids: obj.deleted_list_ids && typeof obj.deleted_list_ids === 'object' ? { ...obj.deleted_list_ids } : {},
    collection_removals: obj.collection_removals && typeof obj.collection_removals === 'object' ? { ...obj.collection_removals } : {},
    deleted_collection_ids: obj.deleted_collection_ids && typeof obj.deleted_collection_ids === 'object' ? { ...obj.deleted_collection_ids } : {},
    profile_locked: Boolean(obj.profile_locked),
    profile_locked_updated_at: Number(obj.profile_locked_updated_at || 0),
  };
}

export function formatPosStr(posSecs: number): string {
  const safe = Number.isFinite(posSecs) && posSecs > 0 ? Math.floor(posSecs) : 0;
  const h = Math.floor(safe / 3600);
  const m = Math.floor((safe % 3600) / 60);
  const s = safe % 60;
  const pad = (n: number) => String(n).padStart(2, '0');
  return h > 0 ? `${h}:${pad(m)}:${pad(s)}` : `${pad(m)}:${pad(s)}`;
}

export function parseResumeConf(text: string): ResumeInfo | null {
  let pos = 0;
  let duration = 0;
  let savedAt = 0;
  let posStr = '';
  for (const line of String(text || '').split(/\r?\n/)) {
    if (line.startsWith('pos=')) pos = Number(line.slice(4).trim()) || 0;
    else if (line.startsWith('duration=')) duration = Number(line.slice(9).trim()) || 0;
    else if (line.startsWith('saved_at=')) savedAt = Number(line.slice(9).trim()) || 0;
    else if (line.startsWith('pos_str=')) posStr = line.slice(8).trim();
  }
  if (!Number.isFinite(pos) || pos <= 0) return null;
  return {
    pos_secs: pos,
    duration_secs: Number.isFinite(duration) && duration > 0 ? duration : 0,
    saved_at: savedAt,
    pos_str: posStr || formatPosStr(pos),
  };
}

export function formatResumeConf(info: ResumeInfo): string {
  const safePos = Math.max(0, info.pos_secs);
  const safeDur = Math.max(0, info.duration_secs);
  const savedAt = Math.floor(info.saved_at || Date.now() / 1000);
  const posStr = info.pos_str || formatPosStr(safePos);
  return `pos=${safePos.toFixed(2)}\nduration=${safeDur.toFixed(2)}\nsaved_at=${savedAt}\npos_str=${posStr}\n`;
}

export function resumeFilename(mediaId: string, epNo: string): string {
  return `al_${extractAnilistId(mediaId)}_ep_${epNo.trim()}.conf`;
}

export function parseHistoryRaw(raw: string | null | undefined, resumeFiles: Record<string, string>): HistoryEntry[] {
  if (!raw || !raw.trim()) return [];
  const entries: HistoryEntry[] = [];
  for (const line of raw.split(/\r?\n/)) {
    if (!line.trim()) continue;
    const parts = line.split('\t');
    if (parts.length < 3) continue;
    const ep_no = parts[0].trim();
    const anilist_id = extractAnilistId(parts[1]);
    if (!ep_no || !anilist_id) continue;
    const title = parts[2].trim();
    const timestamp = Number(parts[3]?.trim() || 0) || 0;
    const rKey = resumeFilename(anilist_id, ep_no);
    const resume = resumeFiles[rKey] ? parseResumeConf(resumeFiles[rKey]) : null;
    entries.push({ ep_no, anilist_id, title, timestamp, resume });
  }
  entries.sort((a, b) => b.timestamp - a.timestamp);
  return entries;
}

export function formatHistoryRaw(entries: HistoryEntry[]): string {
  if (entries.length === 0) return '';
  return (
    entries
      .map((e) => {
        const cleanTitle = e.title.replace(/[\r\n\t]+/g, ' ').trim();
        return `${e.ep_no}\tal:${extractAnilistId(e.anilist_id)}\t${cleanTitle}\t${Math.floor(e.timestamp || 0)}`;
      })
      .join('\n') + '\n'
  );
}

export function shouldPreferWatchedEntry(
  candidate: CanonicalWatchedEpisodeEntry,
  current?: CanonicalWatchedEpisodeEntry,
): boolean {
  if (!current) return true;
  if (candidate.updatedAt > current.updatedAt) return true;
  if (candidate.updatedAt < current.updatedAt) return false;
  if (!candidate.watched && current.watched) return true;
  if (candidate.watched && !current.watched) return false;
  if (candidate.watched && current.watched && !candidate.auto_cascaded && current.auto_cascaded) return true;
  return false;
}

export function mergeWatchedEpisodes(
  a: Record<string, CanonicalWatchedEpisodeEntry>,
  b: Record<string, CanonicalWatchedEpisodeEntry>,
): Record<string, CanonicalWatchedEpisodeEntry> {
  const out: Record<string, CanonicalWatchedEpisodeEntry> = {};
  for (const src of [a || {}, b || {}]) {
    for (const [rawKey, entry] of Object.entries(src)) {
      if (!entry || typeof entry !== 'object') continue;
      const idx = rawKey.indexOf('::');
      if (idx <= 0) continue;
      const nk = watchedEpisodeKey(rawKey.slice(0, idx), rawKey.slice(idx + 2));
      if (!nk) continue;
      const normalized: CanonicalWatchedEpisodeEntry = {
        watched: Boolean(entry.watched),
        updatedAt: Math.floor(Number(entry.updatedAt || 0)),
        ...(entry.watched && entry.auto_cascaded ? { auto_cascaded: true } : {}),
      };
      if (shouldPreferWatchedEntry(normalized, out[nk])) {
        out[nk] = normalized;
      }
    }
  }
  return out;
}

export function extractCanonicalWatchedFromState(state: Partial<ProfileSyncBundle> | null | undefined): Record<string, CanonicalWatchedEpisodeEntry> {
  let out: Record<string, CanonicalWatchedEpisodeEntry> = {};
  if (!state) return out;
  if (state.watched_episodes_json) {
    try {
      const parsed = JSON.parse(state.watched_episodes_json) as Record<string, { completed_at?: number; auto_cascaded?: boolean }>;
      const legacy: Record<string, CanonicalWatchedEpisodeEntry> = {};
      for (const [k, v] of Object.entries(parsed || {})) {
        legacy[k] = {
          watched: true,
          updatedAt: Math.floor(Number(v?.completed_at || 0)),
          ...(v?.auto_cascaded ? { auto_cascaded: true } : {}),
        };
      }
      out = mergeWatchedEpisodes(out, legacy);
    } catch {
      // ignore invalid legacy JSON
    }
  }
  if (state.watched_episode_tombstones) {
    const tombs: Record<string, CanonicalWatchedEpisodeEntry> = {};
    for (const [k, ts] of Object.entries(state.watched_episode_tombstones)) {
      const n = Math.floor(Number(ts || 0));
      if (n > 0) tombs[k] = { watched: false, updatedAt: n };
    }
    out = mergeWatchedEpisodes(out, tombs);
  }
  if (state.watchedEpisodes) {
    out = mergeWatchedEpisodes(out, state.watchedEpisodes);
  }
  return out;
}

export function buildEmptyBundle(profileId: string): ProfileSyncBundle {
  return {
    profile_id: profileId,
    schema_version: 2,
    rev: 0,
    updated_at: 0,
    library_json: JSON.stringify(defaultLibraryState()),
    ani_hsts: '',
    cw_hidden_json: '{}',
    resume_files: {},
    resume_tombstones: {},
    deleted_continue_watching: {},
    history_tombstones: {},
    bookmarks_json: null,
    bookmark_tombstones: {},
    watchedEpisodes: {},
    watched_episodes_json: null,
    watched_episode_tombstones: {},
  };
}

export function parseHiddenCw(raw: string | null | undefined): Record<string, HiddenCwEntry> {
  if (!raw || !raw.trim()) return {};
  try {
    const parsed = JSON.parse(raw);
    return parsed && typeof parsed === 'object' ? (parsed as Record<string, HiddenCwEntry>) : {};
  } catch {
    return {};
  }
}

export function saveLocalCache(profileId: string, bundle: ProfileSyncBundle): void {
  try {
    localStorage.setItem(`${LOCAL_CACHE_KEY}:${profileId}`, JSON.stringify(bundle));
  } catch {
    // ignore storage quota
  }
}

export function loadLocalCache(profileId: string): ProfileSyncBundle | null {
  try {
    const raw = localStorage.getItem(`${LOCAL_CACHE_KEY}:${profileId}`);
    if (!raw) return null;
    return JSON.parse(raw) as ProfileSyncBundle;
  } catch {
    return null;
  }
}

async function postJson<T = Record<string, unknown>>(path: string, body: unknown): Promise<{ status: number; data: T }> {
  const res = await fetch(`${API_BASE_URL}${path}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
  let data: T;
  try {
    data = (await res.json()) as T;
  } catch {
    data = {} as T;
  }
  return { status: res.status, data };
}

export interface LoginResult {
  ok: boolean;
  error?: string;
  code?: string;
  session?: SessionCredentials;
  state?: ProfileSyncBundle | null;
  active_broadcast?: BroadcastEntry | null;
  unread_recommendations_count?: number;
  pending_friend_requests_count?: number;
  pending_watch_invites_count?: number;
}

export async function loginWithPin(username: string, pin: string): Promise<LoginResult> {
  const cleanUser = String(username || '').trim().toLowerCase();
  const cleanPin = normalizePinDigits(pin);
  if (!cleanUser || !isValidPin(cleanPin)) {
    return { ok: false, error: 'Invalid username or 4-digit PIN.' };
  }
  const { status, data } = await postJson<{
    ok?: boolean;
    error?: string;
    code?: string;
    profile?: PublicProfile;
    state?: ProfileSyncBundle | null;
    active_broadcast?: BroadcastEntry | null;
    unread_recommendations_count?: number;
    pending_friend_requests_count?: number;
    pending_watch_invites_count?: number;
  }>('/login', { username: cleanUser, pin: cleanPin });

  if (status !== 200 || !data?.ok || !data?.profile) {
    return {
      ok: false,
      error: data?.error || (status === 429 ? 'Too many attempts. Try again in 5 minutes.' : 'Invalid username or password.'),
      code: data?.code,
    };
  }

  const pinHash = await hashPin(data.profile.id, cleanPin);
  const session: SessionCredentials = {
    ...data.profile,
    pin_hash: pinHash,
  };
  saveStoredSession(session);
  return {
    ok: true,
    session,
    state: data.state ?? null,
    active_broadcast: data.active_broadcast ?? null,
    unread_recommendations_count: data.unread_recommendations_count ?? 0,
    pending_friend_requests_count: data.pending_friend_requests_count ?? 0,
    pending_watch_invites_count: data.pending_watch_invites_count ?? 0,
  };
}

export async function fetchCloudState(session: SessionCredentials): Promise<{
  ok: boolean;
  status: number;
  error?: string;
  profile?: PublicProfile;
  state?: ProfileSyncBundle | null;
  active_broadcast?: BroadcastEntry | null;
  unread_recommendations_count?: number;
  pending_friend_requests_count?: number;
  pending_watch_invites_count?: number;
}> {
  const { status, data } = await postJson<{
    ok?: boolean;
    error?: string;
    profile?: PublicProfile;
    state?: ProfileSyncBundle | null;
    active_broadcast?: BroadcastEntry | null;
    unread_recommendations_count?: number;
    pending_friend_requests_count?: number;
    pending_watch_invites_count?: number;
  }>('/state/get', { id: session.id, pin_hash: session.pin_hash });
  return {
    ok: status === 200 && Boolean(data?.ok),
    status,
    error: data?.error,
    profile: data?.profile,
    state: data?.state ?? null,
    active_broadcast: data?.active_broadcast ?? null,
    unread_recommendations_count: data?.unread_recommendations_count ?? 0,
    pending_friend_requests_count: data?.pending_friend_requests_count ?? 0,
    pending_watch_invites_count: data?.pending_watch_invites_count ?? 0,
  };
}

export async function pushCloudState(
  session: SessionCredentials,
  bundle: ProfileSyncBundle,
  opts?: { force?: boolean; baseRev?: number | null },
): Promise<{
  ok: boolean;
  conflict?: boolean;
  throttled?: boolean;
  rev?: number;
  serverState?: ProfileSyncBundle | null;
  error?: string;
}> {
  const payload: Record<string, unknown> = {
    id: session.id,
    pin_hash: session.pin_hash,
    force: opts?.force === true,
    state: bundle,
  };
  if (typeof opts?.baseRev === 'number') {
    payload.base_rev = opts.baseRev;
  }
  const { status, data } = await postJson<{
    ok?: boolean;
    conflict?: boolean;
    throttled?: boolean;
    rev?: number;
    current_rev?: number;
    state?: ProfileSyncBundle | null;
    error?: string;
  }>('/state/put', payload);

  if (status === 409 || data?.conflict) {
    return {
      ok: false,
      conflict: true,
      rev: data?.current_rev,
      serverState: data?.state ?? null,
      error: data?.error || 'Sync conflict',
    };
  }
  return {
    ok: status === 200 && Boolean(data?.ok),
    throttled: Boolean(data?.throttled),
    rev: data?.rev,
    error: data?.error,
  };
}

export async function updateProfileAvatar(session: SessionCredentials, avatar: string | null): Promise<PublicProfile | null> {
  const { status, data } = await postJson<{ ok?: boolean; profile?: PublicProfile }>('/profile/avatar', {
    id: session.id,
    pin_hash: session.pin_hash,
    avatar,
  });
  return status === 200 && data?.ok && data.profile ? data.profile : null;
}

export async function updateProfilePin(
  session: SessionCredentials,
  currentPin: string,
  newPin: string,
): Promise<{ ok: boolean; error?: string; newPinHash?: string; profile?: PublicProfile }> {
  const currHash = await hashPin(session.id, currentPin);
  const nextHash = await hashPin(session.id, newPin);
  const { status, data } = await postJson<{ ok?: boolean; error?: string; profile?: PublicProfile }>('/profile/pin', {
    id: session.id,
    pin_hash: currHash,
    new_pin_hash: nextHash,
  });
  if (status === 200 && data?.ok && data.profile) {
    return { ok: true, newPinHash: nextHash, profile: data.profile };
  }
  return { ok: false, error: data?.error || 'Failed to update PIN.' };
}

export async function fetchSocialInbox(session: SessionCredentials): Promise<SocialInbox | null> {
  const { status, data } = await postJson<{ ok?: boolean } & Partial<SocialInbox>>('/social/inbox', {
    id: session.id,
    pin_hash: session.pin_hash,
  });
  if (status !== 200 || !data?.ok) return null;
  return {
    recommendations: data.recommendations || [],
    watch_invites: data.watch_invites || [],
    friends: data.friends || [],
    incoming_requests: data.incoming_requests || [],
    outgoing_requests: data.outgoing_requests || [],
    unread_recommendations_count: data.unread_recommendations_count || 0,
    pending_friend_requests_count: data.pending_friend_requests_count || 0,
    pending_watch_invites_count: data.pending_watch_invites_count || 0,
  };
}

export async function sendFriendRequest(session: SessionCredentials, targetUsername: string): Promise<{ ok: boolean; status?: string; error?: string }> {
  const { status, data } = await postJson<{ ok?: boolean; status?: string; error?: string }>('/friends/request', {
    id: session.id,
    pin_hash: session.pin_hash,
    target_username: targetUsername.trim().toLowerCase(),
  });
  return { ok: status === 200 && Boolean(data?.ok), status: data?.status, error: data?.error };
}

export async function respondFriendRequest(session: SessionCredentials, friendshipId: number, action: 'accept' | 'reject'): Promise<boolean> {
  const { status, data } = await postJson<{ ok?: boolean }>('/friends/respond', {
    id: session.id,
    pin_hash: session.pin_hash,
    friendship_id: friendshipId,
    action,
  });
  return status === 200 && Boolean(data?.ok);
}

export async function removeFriend(session: SessionCredentials, friendId: string): Promise<boolean> {
  const { status, data } = await postJson<{ ok?: boolean }>('/friends/remove', {
    id: session.id,
    pin_hash: session.pin_hash,
    friend_id: friendId,
  });
  return status === 200 && Boolean(data?.ok);
}

export async function fetchFriendLibrary(session: SessionCredentials, friendId: string): Promise<{
  ok: boolean;
  locked?: boolean;
  error?: string;
  library?: LibraryState;
  history?: FriendHistoryItem[];
  friend?: { id: string; name: string; avatar: string | null };
}> {
  const { status, data } = await postJson<{
    ok?: boolean;
    locked?: boolean;
    error?: string;
    library?: LibraryState;
    history?: FriendHistoryItem[];
    friend?: { id: string; name: string; avatar: string | null };
  }>('/friends/library', {
    id: session.id,
    pin_hash: session.pin_hash,
    friend_id: friendId,
  });
  if (status !== 200 || !data?.ok) return { ok: false, error: data?.error || 'Could not load friend library.' };
  return {
    ok: true,
    locked: Boolean(data.locked),
    library: data.library ? normalizeLibraryState(data.library) : undefined,
    history: data.history || [],
    friend: data.friend,
  };
}

export async function sendRecommendation(
  session: SessionCredentials,
  payload: {
    receiver_ids: string[];
    media_id: string;
    media_type: 'anime' | 'series' | 'movie';
    title: string;
    poster_url?: string | null;
    note?: string;
  },
): Promise<{ ok: boolean; sent_count?: number; error?: string }> {
  const { status, data } = await postJson<{ ok?: boolean; sent_count?: number; error?: string }>('/recommendations/send', {
    id: session.id,
    pin_hash: session.pin_hash,
    ...payload,
  });
  return { ok: status === 200 && Boolean(data?.ok), sent_count: data?.sent_count, error: data?.error };
}

export async function markRecommendationsRead(session: SessionCredentials, ids: number[], markAll = false): Promise<boolean> {
  const { status, data } = await postJson<{ ok?: boolean }>('/recommendations/read', {
    id: session.id,
    pin_hash: session.pin_hash,
    recommendation_ids: ids,
    mark_all: markAll,
  });
  return status === 200 && Boolean(data?.ok);
}

export async function deleteRecommendation(session: SessionCredentials, recId: number): Promise<boolean> {
  const { status, data } = await postJson<{ ok?: boolean }>('/recommendations/delete', {
    id: session.id,
    pin_hash: session.pin_hash,
    recommendation_id: recId,
  });
  return status === 200 && Boolean(data?.ok);
}

export async function sendWatchPartyInvite(
  session: SessionCredentials,
  payload: {
    room_id: string;
    receiver_ids: string[];
    media_id: string;
    media_type: 'anime' | 'series' | 'movie';
    title: string;
    episode_label?: string;
    episode_number?: number;
    source_id?: string;
    poster_url?: string;
  },
): Promise<{ ok: boolean; sent_count?: number; error?: string }> {
  const { status, data } = await postJson<{ ok?: boolean; sent_count?: number; error?: string }>('/watchparty/invite', {
    id: session.id,
    pin_hash: session.pin_hash,
    ...payload,
  });
  return { ok: status === 200 && Boolean(data?.ok), sent_count: data?.sent_count, error: data?.error };
}

export async function dismissWatchPartyInvite(session: SessionCredentials, inviteId?: number, roomId?: string, cleanupRoom = false): Promise<boolean> {
  const { status, data } = await postJson<{ ok?: boolean }>('/watchparty/dismiss', {
    id: session.id,
    pin_hash: session.pin_hash,
    invite_id: inviteId,
    room_id: roomId,
    cleanup_room: cleanupRoom,
  });
  return status === 200 && Boolean(data?.ok);
}
