import type {
  WatchPartyMedia,
  WatchPartyMember,
  WatchPartyPing,
  WatchPartyPlaybackState,
  WatchPartyRoomSnapshot,
} from '../types/ema';

export const FIREBASE_API_KEY = 'AIzaSyDz4rgzkgarJ1xCse7B7vSRaa-DV8JfQao';
export const FIREBASE_DATABASE_URL = 'https://ema-party-867cb-default-rtdb.europe-west1.firebasedatabase.app';
export const DRIFT_TOLERANCE_SECS = 2.0;
export const WAIT_FOR_ME_MESSAGE = 'انتظروني';

const AUTH_CACHE_KEY = 'ema_firebase_anon_auth_v1';
const ROOM_ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';

interface FirebaseAuthSession {
  uid: string;
  id_token: string;
  refresh_token: string;
  expires_at_sec: number;
}

let serverClockOffsetMs = 0;

export function nowServerMs(): number {
  return Date.now() + serverClockOffsetMs;
}

function calibrateFromDateHeader(header: string | null, midMs: number): void {
  if (!header) return;
  const parsed = Date.parse(header);
  if (Number.isFinite(parsed) && parsed > 1_500_000_000_000) {
    serverClockOffsetMs = parsed - midMs;
  }
}

function calibrateFromServerTs(ts: number, midMs: number): void {
  if (Number.isFinite(ts) && ts > 1_500_000_000_000) {
    serverClockOffsetMs = ts - midMs;
  }
}

export function generateRoomCode(): string {
  const arr = new Uint8Array(6);
  crypto.getRandomValues(arr);
  return Array.from(arr, (b) => ROOM_ALPHABET[b % ROOM_ALPHABET.length]).join('');
}

function loadAuthCache(): FirebaseAuthSession | null {
  try {
    const raw = localStorage.getItem(AUTH_CACHE_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as FirebaseAuthSession;
    return parsed?.uid && parsed?.refresh_token ? parsed : null;
  } catch {
    return null;
  }
}

function saveAuthCache(s: FirebaseAuthSession): void {
  try {
    localStorage.setItem(AUTH_CACHE_KEY, JSON.stringify(s));
  } catch {
    // ignore
  }
}

export async function ensureFirebaseAuth(forceRefresh = false): Promise<FirebaseAuthSession> {
  const nowSec = Math.floor(Date.now() / 1000);
  const cached = loadAuthCache();
  if (cached) {
    if (!forceRefresh && cached.id_token && cached.expires_at_sec > nowSec + 300) {
      return cached;
    }
    try {
      const res = await fetch(`https://securetoken.googleapis.com/v1/token?key=${FIREBASE_API_KEY}`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
        body: `grant_type=refresh_token&refresh_token=${encodeURIComponent(cached.refresh_token)}`,
      });
      if (res.ok) {
        const d = (await res.json()) as { user_id?: string; id_token?: string; refresh_token?: string; expires_in?: string };
        const refreshed: FirebaseAuthSession = {
          uid: d.user_id || cached.uid,
          id_token: d.id_token || '',
          refresh_token: d.refresh_token || cached.refresh_token,
          expires_at_sec: nowSec + (Number(d.expires_in) || 3600),
        };
        saveAuthCache(refreshed);
        return refreshed;
      }
    } catch {
      // fall through to signUp
    }
  }
  const t0 = Date.now();
  const res = await fetch(`https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=${FIREBASE_API_KEY}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ returnSecureToken: true }),
  });
  const t1 = Date.now();
  calibrateFromDateHeader(res.headers.get('Date'), (t0 + t1) / 2);
  if (!res.ok) throw new Error(`Firebase Auth HTTP ${res.status}`);
  const d = (await res.json()) as { localId: string; idToken: string; refreshToken: string; expiresIn: string };
  const fresh: FirebaseAuthSession = {
    uid: d.localId,
    id_token: d.idToken,
    refresh_token: d.refreshToken,
    expires_at_sec: nowSec + (Number(d.expiresIn) || 3600),
  };
  saveAuthCache(fresh);
  return fresh;
}

function rtdbUrl(path: string, idToken: string): string {
  const clean = path.replace(/^\/+|\/+$/g, '');
  return `${FIREBASE_DATABASE_URL}/${clean}.json?auth=${encodeURIComponent(idToken)}`;
}

async function rtdbRequest(method: string, path: string, body?: unknown): Promise<{ auth: FirebaseAuthSession; data: unknown; midMs: number }> {
  let auth = await ensureFirebaseAuth(false);
  for (let attempt = 0; attempt < 2; attempt++) {
    const t0 = Date.now();
    const res = await fetch(rtdbUrl(path, auth.id_token), {
      method,
      headers: {
        Accept: 'application/json',
        ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
      },
      body: body !== undefined ? JSON.stringify(body) : undefined,
    });
    const t1 = Date.now();
    const midMs = (t0 + t1) / 2;
    if (res.status === 401 && attempt === 0) {
      auth = await ensureFirebaseAuth(true);
      continue;
    }
    calibrateFromDateHeader(res.headers.get('Date'), midMs);
    if (!res.ok) throw new Error(`Firebase RTDB ${method} HTTP ${res.status}`);
    const text = await res.text();
    const data = text.trim() ? JSON.parse(text) : null;
    return { auth, data, midMs };
  }
  throw new Error('Firebase retry exhausted');
}

function parseSnapshot(roomId: string, raw: unknown): WatchPartyRoomSnapshot | null {
  if (!raw || typeof raw !== 'object') return null;
  const obj = raw as Record<string, unknown>;
  const hostUid = String(obj.host_uid || '').trim();
  if (!hostUid || !obj.media || typeof obj.media !== 'object') return null;
  const media = obj.media as WatchPartyMedia;
  const stateRaw = (obj.state || {}) as Partial<WatchPartyPlaybackState>;
  const state: WatchPartyPlaybackState = {
    is_playing: Boolean(stateRaw.is_playing),
    position_sec: Number.isFinite(Number(stateRaw.position_sec)) ? Math.max(0, Number(stateRaw.position_sec)) : 0,
    updated_at: Number(stateRaw.updated_at || 0),
  };
  const members: WatchPartyMember[] = [];
  if (obj.members && typeof obj.members === 'object') {
    for (const [uid, mv] of Object.entries(obj.members as Record<string, Record<string, unknown>>)) {
      if (!mv) continue;
      members.push({
        uid,
        user_id: String(mv.user_id || ''),
        name: String(mv.name || mv.user_id || 'Guest'),
        avatar: typeof mv.avatar === 'string' && mv.avatar ? mv.avatar : null,
        joined_at: Number(mv.joined_at || 0),
      });
    }
  }
  members.sort((a, b) => (b.uid === hostUid ? 1 : 0) - (a.uid === hostUid ? 1 : 0) || a.joined_at - b.joined_at);

  const pings: Record<string, WatchPartyPing> = {};
  if (obj.pings && typeof obj.pings === 'object') {
    for (const [uid, pv] of Object.entries(obj.pings as Record<string, Record<string, unknown>>)) {
      if (!pv) continue;
      pings[uid] = {
        uid,
        name: String(pv.name || 'Friend'),
        message: String(pv.message || WAIT_FOR_ME_MESSAGE),
        ts: Number(pv.ts || 0),
      };
    }
  }
  return {
    room_id: roomId,
    host_uid: hostUid,
    host_name: String(obj.host_name || 'Host'),
    allow_guests_control: Boolean(obj.allow_guests_control),
    media,
    state,
    members,
    pings,
  };
}

export function liveTargetPositionSec(state: WatchPartyPlaybackState): number {
  if (!state.is_playing || !state.updated_at) return Math.max(0, state.position_sec);
  const elapsed = Math.max(0, nowServerMs() - state.updated_at) / 1000;
  return Math.max(0, state.position_sec + elapsed);
}

export async function createWatchPartyRoom(
  userId: string,
  displayName: string,
  avatar: string | null,
  media: WatchPartyMedia,
  isPlaying: boolean,
  positionSec: number,
): Promise<{ uid: string; snapshot: WatchPartyRoomSnapshot }> {
  const roomId = generateRoomCode();
  const auth = await ensureFirebaseAuth(false);
  const safeAvatar = avatar && avatar.length <= 256 ? avatar : '';
  const payload = {
    host_uid: auth.uid,
    host_name: displayName || userId,
    allow_guests_control: false,
    media,
    state: {
      is_playing: isPlaying,
      position_sec: Math.round(Math.max(0, positionSec) * 100) / 100,
      updated_at: { '.sv': 'timestamp' },
    },
    members: {
      [auth.uid]: {
        user_id: userId,
        name: displayName || userId,
        avatar: safeAvatar,
        joined_at: { '.sv': 'timestamp' },
      },
    },
  };
  const { data, midMs } = await rtdbRequest('PUT', `rooms/${roomId}`, payload);
  const snap = parseSnapshot(roomId, data);
  if (!snap) throw new Error('Invalid room snapshot after creation');
  calibrateFromServerTs(snap.state.updated_at, midMs);
  return { uid: auth.uid, snapshot: snap };
}

export async function joinWatchPartyRoom(
  roomIdRaw: string,
  userId: string,
  displayName: string,
  avatar: string | null,
): Promise<{ uid: string; snapshot: WatchPartyRoomSnapshot }> {
  const roomId = roomIdRaw.trim().toUpperCase();
  if (!roomId || roomId.includes('/') || roomId.includes('.')) throw new Error('Invalid room code.');
  const { auth, data } = await rtdbRequest('GET', `rooms/${roomId}`);
  if (!data || typeof data !== 'object') throw new Error('Watch Party room is no longer active.');
  const safeAvatar = avatar && avatar.length <= 256 ? avatar : '';
  const { data: memberData, midMs } = await rtdbRequest('PUT', `rooms/${roomId}/members/${auth.uid}`, {
    user_id: userId,
    name: displayName || userId,
    avatar: safeAvatar,
    joined_at: { '.sv': 'timestamp' },
  });
  if (memberData && typeof memberData === 'object') {
    calibrateFromServerTs(Number((memberData as Record<string, unknown>).joined_at || 0), midMs);
  }
  const merged = { ...(data as Record<string, unknown>) };
  merged.members = {
    ...((merged.members as Record<string, unknown>) || {}),
    [auth.uid]: memberData,
  };
  const snap = parseSnapshot(roomId, merged);
  if (!snap) throw new Error('Invalid Watch Party room.');
  return { uid: auth.uid, snapshot: snap };
}

export async function writeRoomPlaybackState(roomId: string, isPlaying: boolean, positionSec: number): Promise<void> {
  const { data, midMs } = await rtdbRequest('PUT', `rooms/${roomId}/state`, {
    is_playing: isPlaying,
    position_sec: Math.round(Math.max(0, positionSec) * 100) / 100,
    updated_at: { '.sv': 'timestamp' },
  });
  if (data && typeof data === 'object') {
    calibrateFromServerTs(Number((data as Record<string, unknown>).updated_at || 0), midMs);
  }
}

export async function writeRoomAllowGuestsControl(roomId: string, allow: boolean): Promise<void> {
  await rtdbRequest('PUT', `rooms/${roomId}/allow_guests_control`, allow);
}

export async function sendRoomWaitPing(roomId: string, senderName: string): Promise<void> {
  const auth = await ensureFirebaseAuth(false);
  await rtdbRequest('PUT', `rooms/${roomId}/pings/${auth.uid}`, {
    name: senderName || 'Guest',
    message: WAIT_FOR_ME_MESSAGE,
    ts: { '.sv': 'timestamp' },
  });
}

export async function leaveOrCleanupRoom(roomId: string, myUid: string, isHost: boolean): Promise<void> {
  if (isHost) {
    await rtdbRequest('DELETE', `rooms/${roomId}`);
  } else if (myUid) {
    await rtdbRequest('DELETE', `rooms/${roomId}/members/${myUid}`);
  }
}

function applyPut(root: Record<string, unknown>, path: string, data: unknown): void {
  const segs = path.replace(/^\/+|\/+$/g, '').split('/').filter(Boolean);
  if (segs.length === 0) {
    for (const k of Object.keys(root)) delete root[k];
    if (data && typeof data === 'object') Object.assign(root, data);
    return;
  }
  let cur: Record<string, unknown> = root;
  for (let i = 0; i < segs.length - 1; i++) {
    const k = segs[i];
    if (!cur[k] || typeof cur[k] !== 'object') cur[k] = {};
    cur = cur[k] as Record<string, unknown>;
  }
  const leaf = segs[segs.length - 1];
  if (data === null || data === undefined) delete cur[leaf];
  else cur[leaf] = data;
}

function applyPatch(root: Record<string, unknown>, path: string, data: unknown): void {
  if (!data || typeof data !== 'object') return;
  const segs = path.replace(/^\/+|\/+$/g, '').split('/').filter(Boolean);
  let cur: Record<string, unknown> = root;
  for (const s of segs) {
    if (!cur[s] || typeof cur[s] !== 'object') cur[s] = {};
    cur = cur[s] as Record<string, unknown>;
  }
  for (const [k, v] of Object.entries(data as Record<string, unknown>)) {
    if (v === null || v === undefined) delete cur[k];
    else cur[k] = v;
  }
}

export function subscribeWatchPartyRoom(
  roomId: string,
  onUpdate: (snap: WatchPartyRoomSnapshot) => void,
  onClosed: () => void,
): () => void {
  let closed = false;
  let es: EventSource | null = null;
  let tree: Record<string, unknown> = {};

  ensureFirebaseAuth(false)
    .then((auth) => {
      if (closed) return;
      es = new EventSource(rtdbUrl(`rooms/${roomId}`, auth.id_token));
      es.addEventListener('put', (ev: MessageEvent) => {
        try {
          const payload = JSON.parse(ev.data) as { path: string; data: unknown };
          if (payload.path === '/' && payload.data === null) {
            onClosed();
            return;
          }
          applyPut(tree, payload.path, payload.data);
          const snap = parseSnapshot(roomId, tree);
          if (snap) onUpdate(snap);
        } catch {
          // ignore malformed event
        }
      });
      es.addEventListener('patch', (ev: MessageEvent) => {
        try {
          const payload = JSON.parse(ev.data) as { path: string; data: unknown };
          applyPatch(tree, payload.path, payload.data);
          const snap = parseSnapshot(roomId, tree);
          if (snap) onUpdate(snap);
        } catch {
          // ignore
        }
      });
    })
    .catch(() => undefined);

  return () => {
    closed = true;
    es?.close();
  };
}
