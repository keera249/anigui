import React, { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react';
import { getTranslations, type AppLang, type Translations } from '../lib/i18n';
import { applyThemeToDom, type ThemeId } from '../lib/theme';
import {
  buildEmptyBundle,
  defaultLibraryState,
  extractAnilistId,
  extractCanonicalWatchedFromState,
  fetchCloudState,
  fetchSocialInbox,
  formatHistoryRaw,
  formatPosStr,
  formatResumeConf,
  loadLocalCache,
  loadStoredSession,
  loginWithPin,
  mergeWatchedEpisodes,
  normalizeLibraryState,
  parseHiddenCw,
  parseHistoryRaw,
  pushCloudState,
  resumeFilename,
  saveLocalCache,
  saveStoredSession,
  watchedEpisodeKey,
} from '../services/sync';
import type {
  AnimeSearchResult,
  BroadcastEntry,
  CanonicalWatchedEpisodeEntry,
  FriendRequestEntry,
  HiddenCwEntry,
  HistoryEntry,
  LibraryState,
  PlayerTarget,
  ProfileSyncBundle,
  RecommendationEntry,
  SessionCredentials,
  SocialInbox,
  StreamCandidate,
  WatchInviteEntry,
  WatchMode,
} from '../types/ema';
import { runWebMediaDownload } from '../services/webDownload';

export interface ToastItem {
  id: number;
  message: string;
  tone?: 'default' | 'success' | 'error';
}

export interface TopNotificationItem {
  id: string;
  kind: 'friend_request' | 'recommendation' | 'watch_invite';
  title: string;
  body: string;
  avatar?: string | null;
  friendRequest?: FriendRequestEntry;
  recommendation?: RecommendationEntry;
  watchInvite?: WatchInviteEntry;
}

export interface WebDownloadTask {
  id: string;
  mediaId: string;
  title: string;
  epNo: string;
  phase: 'resolving' | 'downloading' | 'merging' | 'done' | 'error';
  percent: number;
  completedSegments: number;
  totalSegments: number;
  downloadedBytes: number;
  iosLargeFileNotice?: boolean;
  error?: string;
}

interface AppContextValue {
  lang: AppLang;
  setLang: (l: AppLang) => void;
  t: Translations;
  theme: ThemeId;
  setTheme: (th: ThemeId) => void;
  session: SessionCredentials | null;
  setSession: (s: SessionCredentials | null) => void;
  login: (username: string, pin: string) => Promise<{ ok: boolean; error?: string }>;
  logout: () => void;
  syncStatus: 'idle' | 'syncing' | 'synced' | 'error';
  syncNow: (force?: boolean) => Promise<void>;
  library: LibraryState;
  history: HistoryEntry[];
  cwHidden: Record<string, HiddenCwEntry>;
  watchedEpisodes: Record<string, CanonicalWatchedEpisodeEntry>;
  broadcast: BroadcastEntry | null;
  dismissBroadcast: () => void;
  socialInbox: SocialInbox | null;
  refreshSocialInbox: () => Promise<void>;
  selectedMedia: AnimeSearchResult | null;
  openDetails: (m: AnimeSearchResult | null) => void;
  playerTarget: PlayerTarget | null;
  openPlayer: (target: PlayerTarget | null) => void;
  isEpisodeWatched: (mediaId: string, epNo: string) => boolean;
  setEpisodeWatched: (media: AnimeSearchResult, epNo: string, watched: boolean, epList?: string[], autoCascadePrev?: boolean) => void;
  recordPlaybackProgress: (media: AnimeSearchResult, epNo: string, posSecs: number, durationSecs: number, epList?: string[]) => void;
  hideContinueWatching: (mediaId: string, epNo: string, historyTs: number) => void;
  setStatusList: (media: AnimeSearchResult, targetListId: string | null) => void;
  toggleCollectionItem: (media: AnimeSearchResult, collectionId: string) => void;
  createStatusList: (name: string) => void;
  createCollection: (name: string) => void;
  toggleProfileLock: () => void;
  toasts: ToastItem[];
  showToast: (message: string, tone?: ToastItem['tone']) => void;
  dismissToast: (id: number) => void;
  topNotifications: TopNotificationItem[];
  dismissTopNotification: (id: string) => void;
  webDownloads: WebDownloadTask[];
  startWebDownload: (media: AnimeSearchResult, epNo: string, mode?: WatchMode, explicitCandidate?: StreamCandidate) => void;
  cancelWebDownload: (id: string) => void;
  dismissWebDownload: (id: string) => void;
  defaultMode: WatchMode;
  setDefaultMode: (m: WatchMode) => void;
}

const LANG_KEY = 'ema_lang_v1';
const THEME_KEY = 'ema_theme_v1';
const MODE_KEY = 'ema_watch_mode_v1';
const DISMISSED_BROADCAST_KEY = 'ema_dismissed_broadcast_v1';

const AppContext = createContext<AppContextValue | null>(null);

export const useApp = (): AppContextValue => {
  const ctx = useContext(AppContext);
  if (!ctx) throw new Error('useApp must be used inside AppProvider');
  return ctx;
};

export const AppProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [lang, setLangState] = useState<AppLang>(() => {
    const saved = localStorage.getItem(LANG_KEY);
    return saved === 'en' ? 'en' : 'ar';
  });
  const [theme, setThemeState] = useState<ThemeId>(() => {
    const saved = localStorage.getItem(THEME_KEY) as ThemeId | null;
    return saved && ['obsidian', 'crimson', 'cyan', 'purple', 'gold', 'emerald'].includes(saved) ? saved : 'obsidian';
  });
  const [defaultMode, setDefaultModeState] = useState<WatchMode>(() => {
    return localStorage.getItem(MODE_KEY) === 'dub' ? 'dub' : 'sub';
  });

  const [session, setSessionState] = useState<SessionCredentials | null>(() => loadStoredSession());
  const [syncStatus, setSyncStatus] = useState<'idle' | 'syncing' | 'synced' | 'error'>('idle');
  const [bundle, setBundle] = useState<ProfileSyncBundle>(() => {
    const s = loadStoredSession();
    if (s) {
      const cached = loadLocalCache(s.id);
      if (cached) return cached;
      return buildEmptyBundle(s.id);
    }
    const guest = loadLocalCache('__guest__');
    return guest || buildEmptyBundle('__guest__');
  });

  const [broadcast, setBroadcast] = useState<BroadcastEntry | null>(null);
  const [socialInbox, setSocialInbox] = useState<SocialInbox | null>(null);
  const [selectedMedia, setSelectedMedia] = useState<AnimeSearchResult | null>(null);
  const [playerTarget, setPlayerTarget] = useState<PlayerTarget | null>(null);
  const [toasts, setToasts] = useState<ToastItem[]>([]);
  const [topNotifications, setTopNotifications] = useState<TopNotificationItem[]>([]);
  const [webDownloads, setWebDownloads] = useState<WebDownloadTask[]>([]);
  const downloadControllersRef = useRef<Map<string, AbortController>>(new Map());
  const toastSeq = useRef(1);
  const pushTimer = useRef<number | null>(null);
  const bundleRef = useRef<ProfileSyncBundle>(bundle);
  bundleRef.current = bundle;

  const setLang = useCallback((l: AppLang) => {
    setLangState(l);
    localStorage.setItem(LANG_KEY, l);
  }, []);

  const setTheme = useCallback((th: ThemeId) => {
    setThemeState(th);
    localStorage.setItem(THEME_KEY, th);
    applyThemeToDom(th);
  }, []);

  const setDefaultMode = useCallback((m: WatchMode) => {
    setDefaultModeState(m);
    localStorage.setItem(MODE_KEY, m);
  }, []);

  useEffect(() => {
    document.documentElement.lang = lang;
    document.documentElement.dir = lang === 'ar' ? 'rtl' : 'ltr';
  }, [lang]);

  useEffect(() => {
    applyThemeToDom(theme);
  }, [theme]);

  const showToast = useCallback((message: string, tone: ToastItem['tone'] = 'default') => {
    const id = toastSeq.current++;
    setToasts((prev) => [...prev.slice(-3), { id, message, tone }]);
  }, []);

  const dismissToast = useCallback((id: number) => {
    setToasts((prev) => prev.filter((x) => x.id !== id));
  }, []);

  const dismissTopNotification = useCallback((id: string) => {
    setTopNotifications((prev) => prev.filter((n) => n.id !== id));
  }, []);

  const startWebDownload = useCallback(
    (media: AnimeSearchResult, epNo: string, mode?: WatchMode, explicitCandidate?: StreamCandidate) => {
      const mediaKey = extractAnilistId(media.anilist_id || media.anime_id);
      const taskId = `${mediaKey}:${epNo}`;
      const existingActive = downloadControllersRef.current.has(taskId);
      if (existingActive) {
        showToast(lang === 'ar' ? 'التحميل قيد التنفيذ بالفعل' : 'Already downloading', 'default');
        return;
      }

      const controller = new AbortController();
      downloadControllersRef.current.set(taskId, controller);
      const displayTitle = media.media_kind === 'Movie' ? media.title : `${media.title} — ${epNo}`;
      setWebDownloads((prev) => [
        {
          id: taskId,
          mediaId: mediaKey,
          title: displayTitle,
          epNo,
          phase: 'resolving',
          percent: 0,
          completedSegments: 0,
          totalSegments: 0,
          downloadedBytes: 0,
        },
        ...prev.filter((x) => x.id !== taskId),
      ]);

      void runWebMediaDownload({
        media,
        epNo,
        mode: mode || defaultMode,
        explicitCandidate,
        signal: controller.signal,
        onProgress: (p) => {
          setWebDownloads((prev) =>
            prev.map((task) => (task.id === taskId ? { ...task, ...p } : task)),
          );
        },
      })
        .then(() => {
          downloadControllersRef.current.delete(taskId);
          showToast(lang === 'ar' ? 'اكتمل التحميل!' : 'Download ready!', 'success');
        })
        .catch((err) => {
          downloadControllersRef.current.delete(taskId);
          if (controller.signal.aborted || (err instanceof DOMException && err.name === 'AbortError')) {
            setWebDownloads((prev) => prev.filter((x) => x.id !== taskId));
            return;
          }
          const msg = err instanceof Error ? err.message : String(err);
          setWebDownloads((prev) =>
            prev.map((task) =>
              task.id === taskId ? { ...task, phase: 'error', error: msg } : task,
            ),
          );
          showToast(msg, 'error');
        });
    },
    [defaultMode, lang, showToast],
  );

  const cancelWebDownload = useCallback((id: string) => {
    const ctrl = downloadControllersRef.current.get(id);
    if (ctrl) {
      ctrl.abort();
      downloadControllersRef.current.delete(id);
    }
    setWebDownloads((prev) => prev.filter((x) => x.id !== id));
  }, []);

  const dismissWebDownload = useCallback((id: string) => {
    setWebDownloads((prev) => prev.filter((x) => x.id !== id));
  }, []);

  const library = useMemo(() => {
    try {
      return bundle.library_json ? normalizeLibraryState(JSON.parse(bundle.library_json)) : defaultLibraryState();
    } catch {
      return defaultLibraryState();
    }
  }, [bundle.library_json]);

  const history = useMemo(() => parseHistoryRaw(bundle.ani_hsts, bundle.resume_files || {}), [bundle.ani_hsts, bundle.resume_files]);
  const cwHidden = useMemo(() => parseHiddenCw(bundle.cw_hidden_json), [bundle.cw_hidden_json]);
  const watchedEpisodes = useMemo(() => extractCanonicalWatchedFromState(bundle), [bundle]);

  const setSession = useCallback((s: SessionCredentials | null) => {
    setSessionState(s);
    saveStoredSession(s);
  }, []);

  const applyServerState = useCallback((profileId: string, serverState: ProfileSyncBundle | null | undefined) => {
    if (!serverState) {
      const empty = buildEmptyBundle(profileId);
      setBundle(empty);
      saveLocalCache(profileId, empty);
      return;
    }
    const mergedWatched = extractCanonicalWatchedFromState(serverState);
    const next: ProfileSyncBundle = {
      ...buildEmptyBundle(profileId),
      ...serverState,
      profile_id: profileId,
      watchedEpisodes: mergedWatched,
      resume_files: serverState.resume_files || {},
      resume_tombstones: serverState.resume_tombstones || {},
      deleted_continue_watching: serverState.deleted_continue_watching || {},
      history_tombstones: serverState.history_tombstones || {},
      bookmark_tombstones: serverState.bookmark_tombstones || {},
      watched_episode_tombstones: serverState.watched_episode_tombstones || {},
    };
    setBundle(next);
    saveLocalCache(profileId, next);
  }, []);

  const refreshSocialInbox = useCallback(async () => {
    if (!session) {
      setSocialInbox(null);
      return;
    }
    const inbox = await fetchSocialInbox(session);
    if (!inbox) return;
    setSocialInbox(inbox);

    const seenKey = `ema_seen_social_v1_${session.id.toLowerCase()}`;
    let seen: { seeded: boolean; reqs: number[]; recs: number[]; invs: number[] } = {
      seeded: false,
      reqs: [],
      recs: [],
      invs: [],
    };
    try {
      const raw = localStorage.getItem(seenKey);
      if (raw) {
        const parsed = JSON.parse(raw) as Partial<typeof seen>;
        seen = {
          seeded: Boolean(parsed.seeded),
          reqs: Array.isArray(parsed.reqs) ? parsed.reqs : [],
          recs: Array.isArray(parsed.recs) ? parsed.recs : [],
          invs: Array.isArray(parsed.invs) ? parsed.invs : [],
        };
      }
    } catch {
      // ignore corrupted seen cache
    }

    const reqIds = inbox.incoming_requests.map((r) => r.friendship_id);
    const recIds = inbox.recommendations.filter((r) => !r.is_read).map((r) => r.id);
    const nowSec = Math.floor(Date.now() / 1000);
    const activeInvites = inbox.watch_invites.filter((w) => !w.expires_at || w.expires_at > nowSec);
    const invIds = activeInvites.map((w) => w.id);

    if (!seen.seeded) {
      try {
        localStorage.setItem(
          seenKey,
          JSON.stringify({ seeded: true, reqs: reqIds, recs: recIds, invs: invIds }),
        );
      } catch {
        // ignore storage quota
      }
      return;
    }

    const seenReq = new Set(seen.reqs);
    const seenRec = new Set(seen.recs);
    const seenInv = new Set(seen.invs);
    const newlyArrived: TopNotificationItem[] = [];

    for (const inv of activeInvites) {
      if (!seenInv.has(inv.id)) {
        newlyArrived.push({
          id: `inv-${inv.id}`,
          kind: 'watch_invite',
          title: lang === 'ar' ? 'دعوة مشاهدة مشتركة' : 'Watch Party Invite',
          body: `${inv.sender_name || inv.sender_id} • ${inv.title}`,
          avatar: inv.sender_avatar,
          watchInvite: inv,
        });
      }
    }
    for (const req of inbox.incoming_requests) {
      if (!seenReq.has(req.friendship_id)) {
        newlyArrived.push({
          id: `req-${req.friendship_id}`,
          kind: 'friend_request',
          title: lang === 'ar' ? 'طلب صداقة جديد' : 'New Friend Request',
          body: `${req.name || req.user_id}`,
          avatar: req.avatar,
          friendRequest: req,
        });
      }
    }
    for (const rec of inbox.recommendations) {
      if (!rec.is_read && !seenRec.has(rec.id)) {
        newlyArrived.push({
          id: `rec-${rec.id}`,
          kind: 'recommendation',
          title: lang === 'ar' ? `اقترح لك ${rec.sender_name || rec.sender_id}` : `${rec.sender_name || rec.sender_id} recommended`,
          body: rec.note ? `${rec.title} — ${rec.note}` : rec.title,
          avatar: rec.sender_avatar,
          recommendation: rec,
        });
      }
    }

    if (newlyArrived.length > 0) {
      setTopNotifications((prev) => {
        const existingIds = new Set(prev.map((x) => x.id));
        const filtered = newlyArrived.filter((x) => !existingIds.has(x.id));
        return filtered.length > 0 ? [...prev, ...filtered] : prev;
      });
    }

    try {
      localStorage.setItem(
        seenKey,
        JSON.stringify({
          seeded: true,
          reqs: Array.from(new Set([...seen.reqs, ...reqIds])).slice(-200),
          recs: Array.from(new Set([...seen.recs, ...recIds])).slice(-200),
          invs: Array.from(new Set([...seen.invs, ...invIds])).slice(-200),
        }),
      );
    } catch {
      // ignore
    }
  }, [session, lang]);

  useEffect(() => {
    if (!session) return;
    const interval = window.setInterval(() => {
      if (document.visibilityState === 'visible') {
        void refreshSocialInbox();
      }
    }, 45_000);
    return () => window.clearInterval(interval);
  }, [session, refreshSocialInbox]);

  const syncNow = useCallback(
    async (force = false) => {
      if (!session) return;
      setSyncStatus('syncing');
      try {
        const res = await pushCloudState(session, bundleRef.current, {
          force,
          baseRev: force ? null : bundleRef.current.rev || null,
        });
        if (res.conflict && res.serverState) {
          // Merge watched episodes LWW and retry once
          const serverWatched = extractCanonicalWatchedFromState(res.serverState);
          const localWatched = extractCanonicalWatchedFromState(bundleRef.current);
          const mergedWatched = mergeWatchedEpisodes(serverWatched, localWatched);
          const mergedBundle: ProfileSyncBundle = {
            ...res.serverState,
            ...bundleRef.current,
            rev: res.rev ?? res.serverState.rev,
            watchedEpisodes: mergedWatched,
          };
          const retry = await pushCloudState(session, mergedBundle, { force: true });
          if (retry.ok) {
            const finalized = { ...mergedBundle, rev: retry.rev ?? mergedBundle.rev };
            setBundle(finalized);
            saveLocalCache(session.id, finalized);
            setSyncStatus('synced');
            return;
          }
        }
        if (res.ok) {
          if (typeof res.rev === 'number') {
            const updated = { ...bundleRef.current, rev: res.rev };
            setBundle(updated);
            saveLocalCache(session.id, updated);
          }
          setSyncStatus('synced');
        } else {
          setSyncStatus('error');
        }
      } catch {
        setSyncStatus('error');
      }
    },
    [session],
  );

  const schedulePush = useCallback(
    (force = false) => {
      if (!session) return;
      if (pushTimer.current) window.clearTimeout(pushTimer.current);
      pushTimer.current = window.setTimeout(() => {
        void syncNow(force);
      }, force ? 400 : 2500);
    },
    [session, syncNow],
  );

  const mutateBundle = useCallback(
    (fn: (prev: ProfileSyncBundle) => ProfileSyncBundle, forcePush = false) => {
      setBundle((prev) => {
        const next = fn(prev);
        next.updated_at = Math.floor(Date.now() / 1000);
        const key = session?.id || '__guest__';
        saveLocalCache(key, next);
        return next;
      });
      if (session) schedulePush(forcePush);
    },
    [session, schedulePush],
  );

  // Pull cloud state on session init
  useEffect(() => {
    if (!session) return;
    let active = true;
    setSyncStatus('syncing');
    fetchCloudState(session)
      .then((res) => {
        if (!active) return;
        if (res.ok) {
          if (res.profile) {
            setSession({ ...res.profile, pin_hash: session.pin_hash });
          }
          applyServerState(session.id, res.state);
          if (res.active_broadcast) {
            const dismissed = Number(localStorage.getItem(DISMISSED_BROADCAST_KEY) || 0);
            if (res.active_broadcast.id !== dismissed) setBroadcast(res.active_broadcast);
          }
          setSyncStatus('synced');
          void refreshSocialInbox();
        } else if (res.status === 401 || res.status === 404) {
          setSession(null);
          setSocialInbox(null);
          setSyncStatus('idle');
          const guest = loadLocalCache('__guest__') || buildEmptyBundle('__guest__');
          setBundle(guest);
        } else {
          setSyncStatus('error');
        }
      })
      .catch(() => {
        if (active) setSyncStatus('error');
      });
    return () => {
      active = false;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [session?.id]);

  const login = useCallback(
    async (username: string, pin: string) => {
      const res = await loginWithPin(username, pin);
      if (!res.ok || !res.session) {
        return { ok: false, error: res.error || 'Login failed.' };
      }
      setSessionState(res.session);
      applyServerState(res.session.id, res.state);
      if (res.active_broadcast) {
        const dismissed = Number(localStorage.getItem(DISMISSED_BROADCAST_KEY) || 0);
        if (res.active_broadcast.id !== dismissed) setBroadcast(res.active_broadcast);
      }
      setSyncStatus('synced');
      fetchSocialInbox(res.session).then((inbox) => {
        if (inbox) setSocialInbox(inbox);
      });
      return { ok: true };
    },
    [applyServerState],
  );

  const logout = useCallback(() => {
    setSession(null);
    setSocialInbox(null);
    setTopNotifications([]);
    setSyncStatus('idle');
    const guest = loadLocalCache('__guest__') || buildEmptyBundle('__guest__');
    setBundle(guest);
  }, [setSession]);

  const dismissBroadcast = useCallback(() => {
    if (broadcast) {
      localStorage.setItem(DISMISSED_BROADCAST_KEY, String(broadcast.id));
    }
    setBroadcast(null);
  }, [broadcast]);

  const isEpisodeWatched = useCallback(
    (mediaId: string, epNo: string) => {
      const k = watchedEpisodeKey(mediaId, epNo);
      if (!k) return false;
      const entry = watchedEpisodes[k];
      if (entry !== undefined) return Boolean(entry.watched);
      const cid = extractAnilistId(mediaId);
      return history.some((h) => extractAnilistId(h.anilist_id) === cid && h.ep_no === epNo && (h.resume?.duration_secs ? h.resume.pos_secs / h.resume.duration_secs >= 0.88 : false));
    },
    [watchedEpisodes, history],
  );

  const setEpisodeWatched = useCallback(
    (media: AnimeSearchResult, epNo: string, watched: boolean, epList?: string[], autoCascadePrev = false) => {
      const now = Math.floor(Date.now() / 1000);
      const cid = extractAnilistId(media.anilist_id || media.anime_id);
      mutateBundle((prev) => {
        const currentWatched = extractCanonicalWatchedFromState(prev);
        const key = watchedEpisodeKey(cid, epNo);
        if (key) {
          currentWatched[key] = { watched, updatedAt: now };
        }
        if (watched && autoCascadePrev && epList && epList.length > 0) {
          const idx = epList.indexOf(epNo);
          if (idx > 0) {
            for (let i = 0; i < idx; i++) {
              const pk = watchedEpisodeKey(cid, epList[i]);
              if (pk && !currentWatched[pk]?.watched) {
                currentWatched[pk] = { watched: true, updatedAt: now, auto_cascaded: true };
              }
            }
          }
        }
        const activeLegacy: Record<string, { completed_at: number; auto_cascaded: boolean }> = {};
        const tombs: Record<string, number> = { ...(prev.watched_episode_tombstones || {}) };
        for (const [k, v] of Object.entries(currentWatched)) {
          if (v.watched) {
            activeLegacy[k] = { completed_at: v.updatedAt, auto_cascaded: Boolean(v.auto_cascaded) };
            delete tombs[k];
          } else if (v.updatedAt > 0) {
            tombs[k] = v.updatedAt;
          }
        }

        // Upsert metadata in catalog
        const lib = prev.library_json ? normalizeLibraryState(JSON.parse(prev.library_json)) : defaultLibraryState();
        lib.catalog[cid] = { ...lib.catalog[cid], ...media, anilist_id: cid };

        return {
          ...prev,
          library_json: JSON.stringify(lib),
          watchedEpisodes: currentWatched,
          watched_episodes_json: JSON.stringify(activeLegacy),
          watched_episode_tombstones: tombs,
        };
      }, true);
    },
    [mutateBundle],
  );

  const recordPlaybackProgress = useCallback(
    (media: AnimeSearchResult, epNo: string, posSecs: number, durationSecs: number, epList?: string[]) => {
      if (!Number.isFinite(posSecs) || posSecs < 2) return;
      const now = Math.floor(Date.now() / 1000);
      const cid = extractAnilistId(media.anilist_id || media.anime_id);
      const isCompleted = durationSecs > 20 && posSecs / durationSecs >= 0.9;

      mutateBundle((prev) => {
        const resumeFiles = { ...(prev.resume_files || {}) };
        const rfKey = resumeFilename(cid, epNo);
        resumeFiles[rfKey] = formatResumeConf({
          pos_secs: posSecs,
          duration_secs: durationSecs,
          saved_at: now,
          pos_str: formatPosStr(posSecs),
        });

        const existingHist = parseHistoryRaw(prev.ani_hsts, resumeFiles);
        const filtered = existingHist.filter((h) => !(extractAnilistId(h.anilist_id) === cid && h.ep_no === epNo));
        filtered.unshift({ ep_no: epNo, anilist_id: cid, title: media.title, timestamp: now });

        const lib = prev.library_json ? normalizeLibraryState(JSON.parse(prev.library_json)) : defaultLibraryState();
        lib.catalog[cid] = { ...lib.catalog[cid], ...media, anilist_id: cid };

        const hidden = parseHiddenCw(prev.cw_hidden_json);
        if (hidden[cid]) delete hidden[cid];

        const nextWatched = extractCanonicalWatchedFromState(prev);
        let nextTombs = { ...(prev.watched_episode_tombstones || {}) };
        if (isCompleted) {
          const wk = watchedEpisodeKey(cid, epNo);
          if (wk && !nextWatched[wk]?.watched) {
            nextWatched[wk] = { watched: true, updatedAt: now };
            delete nextTombs[wk];
          }
          if (epList && epList.length > 0) {
            const idx = epList.indexOf(epNo);
            if (idx > 0) {
              for (let i = 0; i < idx; i++) {
                const pk = watchedEpisodeKey(cid, epList[i]);
                if (pk && !nextWatched[pk]?.watched) {
                  nextWatched[pk] = { watched: true, updatedAt: now, auto_cascaded: true };
                  delete nextTombs[pk];
                }
              }
            }
          }
        }

        const activeLegacy: Record<string, { completed_at: number; auto_cascaded: boolean }> = {};
        for (const [k, v] of Object.entries(nextWatched)) {
          if (v.watched) activeLegacy[k] = { completed_at: v.updatedAt, auto_cascaded: Boolean(v.auto_cascaded) };
        }

        return {
          ...prev,
          library_json: JSON.stringify(lib),
          ani_hsts: formatHistoryRaw(filtered.slice(0, 1500)),
          resume_files: resumeFiles,
          cw_hidden_json: JSON.stringify(hidden),
          watchedEpisodes: nextWatched,
          watched_episodes_json: JSON.stringify(activeLegacy),
          watched_episode_tombstones: nextTombs,
        };
      }, isCompleted);
    },
    [mutateBundle],
  );

  const hideContinueWatching = useCallback(
    (mediaId: string, epNo: string, historyTs: number) => {
      const now = Math.floor(Date.now() / 1000);
      const cid = extractAnilistId(mediaId);
      mutateBundle((prev) => {
        const hidden = parseHiddenCw(prev.cw_hidden_json);
        hidden[cid] = { ep_no: epNo, history_timestamp: historyTs, hidden_at: now };
        const deleted = { ...(prev.deleted_continue_watching || {}), [cid]: now };
        return {
          ...prev,
          cw_hidden_json: JSON.stringify(hidden),
          deleted_continue_watching: deleted,
        };
      }, true);
    },
    [mutateBundle],
  );

  const setStatusList = useCallback(
    (media: AnimeSearchResult, targetListId: string | null) => {
      const now = Math.floor(Date.now() / 1000);
      const cid = extractAnilistId(media.anilist_id || media.anime_id);
      mutateBundle((prev) => {
        const lib = prev.library_json ? normalizeLibraryState(JSON.parse(prev.library_json)) : defaultLibraryState();
        lib.catalog[cid] = { ...lib.catalog[cid], ...media, anilist_id: cid };
        for (const l of lib.status_lists) {
          l.items = l.items.filter((i) => extractAnilistId(i) !== cid);
          if (l.item_updated_at) delete l.item_updated_at[cid];
          if (targetListId && l.id === targetListId) {
            l.items.unshift(cid);
            l.item_updated_at = { ...(l.item_updated_at || {}), [cid]: now };
          }
        }
        if (targetListId) {
          delete lib.status_tombstones[cid];
        } else {
          lib.status_tombstones[cid] = now;
        }
        return { ...prev, library_json: JSON.stringify(lib) };
      }, true);
    },
    [mutateBundle],
  );

  const toggleCollectionItem = useCallback(
    (media: AnimeSearchResult, collectionId: string) => {
      const now = Math.floor(Date.now() / 1000);
      const cid = extractAnilistId(media.anilist_id || media.anime_id);
      mutateBundle((prev) => {
        const lib = prev.library_json ? normalizeLibraryState(JSON.parse(prev.library_json)) : defaultLibraryState();
        lib.catalog[cid] = { ...lib.catalog[cid], ...media, anilist_id: cid };
        const col = lib.collections.find((c) => c.id === collectionId);
        if (col) {
          if (col.items.includes(cid)) {
            col.items = col.items.filter((i) => i !== cid);
            lib.collection_removals[collectionId] = { ...(lib.collection_removals[collectionId] || {}), [cid]: now };
          } else {
            col.items.unshift(cid);
            if (lib.collection_removals[collectionId]) delete lib.collection_removals[collectionId][cid];
          }
        }
        return { ...prev, library_json: JSON.stringify(lib) };
      }, true);
    },
    [mutateBundle],
  );

  const createStatusList = useCallback(
    (name: string) => {
      const clean = name.trim();
      if (!clean) return;
      const slug = `list_${clean.toLowerCase().replace(/[^a-z0-9]+/g, '_').replace(/^_|_$/g, '') || Date.now()}`;
      mutateBundle((prev) => {
        const lib = prev.library_json ? normalizeLibraryState(JSON.parse(prev.library_json)) : defaultLibraryState();
        if (!lib.status_lists.some((l) => l.id === slug)) {
          lib.status_lists.push({ id: slug, name: clean, is_default: false, items: [], updated_at: Math.floor(Date.now() / 1000), visible_to_friends: true });
        }
        return { ...prev, library_json: JSON.stringify(lib) };
      }, true);
    },
    [mutateBundle],
  );

  const createCollection = useCallback(
    (name: string) => {
      const clean = name.trim();
      if (!clean) return;
      const slug = `col_${clean.toLowerCase().replace(/[^a-z0-9]+/g, '_').replace(/^_|_$/g, '') || Date.now()}`;
      mutateBundle((prev) => {
        const lib = prev.library_json ? normalizeLibraryState(JSON.parse(prev.library_json)) : defaultLibraryState();
        if (!lib.collections.some((c) => c.id === slug)) {
          lib.collections.push({ id: slug, name: clean, items: [], updated_at: Math.floor(Date.now() / 1000), visible_to_friends: true });
        }
        return { ...prev, library_json: JSON.stringify(lib) };
      }, true);
    },
    [mutateBundle],
  );

  const toggleProfileLock = useCallback(() => {
    const now = Math.floor(Date.now() / 1000);
    mutateBundle((prev) => {
      const lib = prev.library_json ? normalizeLibraryState(JSON.parse(prev.library_json)) : defaultLibraryState();
      lib.profile_locked = !lib.profile_locked;
      lib.profile_locked_updated_at = now;
      return { ...prev, library_json: JSON.stringify(lib) };
    }, true);
  }, [mutateBundle]);

  const value = useMemo<AppContextValue>(
    () => ({
      lang,
      setLang,
      t: getTranslations(lang),
      theme,
      setTheme,
      session,
      setSession,
      login,
      logout,
      syncStatus,
      syncNow,
      library,
      history,
      cwHidden,
      watchedEpisodes,
      broadcast,
      dismissBroadcast,
      socialInbox,
      refreshSocialInbox,
      selectedMedia,
      openDetails: setSelectedMedia,
      playerTarget,
      openPlayer: setPlayerTarget,
      isEpisodeWatched,
      setEpisodeWatched,
      recordPlaybackProgress,
      hideContinueWatching,
      setStatusList,
      toggleCollectionItem,
      createStatusList,
      createCollection,
      toggleProfileLock,
      toasts,
      showToast,
      dismissToast,
      topNotifications,
      dismissTopNotification,
      webDownloads,
      startWebDownload,
      cancelWebDownload,
      dismissWebDownload,
      defaultMode,
      setDefaultMode,
    }),
    [
      lang,
      setLang,
      theme,
      setTheme,
      session,
      setSession,
      login,
      logout,
      syncStatus,
      syncNow,
      library,
      history,
      cwHidden,
      watchedEpisodes,
      broadcast,
      dismissBroadcast,
      socialInbox,
      refreshSocialInbox,
      selectedMedia,
      playerTarget,
      isEpisodeWatched,
      setEpisodeWatched,
      recordPlaybackProgress,
      hideContinueWatching,
      setStatusList,
      toggleCollectionItem,
      createStatusList,
      createCollection,
      toggleProfileLock,
      toasts,
      showToast,
      dismissToast,
      topNotifications,
      dismissTopNotification,
      webDownloads,
      startWebDownload,
      cancelWebDownload,
      dismissWebDownload,
      defaultMode,
      setDefaultMode,
    ],
  );

  return <AppContext.Provider value={value}>{children}</AppContext.Provider>;
};
