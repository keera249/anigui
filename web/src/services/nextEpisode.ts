import { ANILIST_GRAPHQL, TMDB_PROXY_BASE, fetchJsonWithProxyFallback } from './media';
import { extractAnilistId } from './sync';
import type { AnimeSearchResult, NextEpisodeInfo, SeriesEpisodeMeta } from '../types/ema';

const CACHE_KEY = 'ema_next_episode_cache_v1';
const CACHE_TTL_SECS = 25 * 60;

interface CacheEntry {
  info: NextEpisodeInfo | null;
  fetched_at_unix: number;
}

export interface DetailsCountdownDisplay {
  primary: string;
  subtext: string | null;
  justAired: boolean;
  tickSeconds: boolean;
  isSeries: boolean;
}

const memCache = new Map<string, CacheEntry>();
let storageLoaded = false;

function nowUnix(): number {
  return Math.floor(Date.now() / 1000);
}

function loadStorageCache(): void {
  if (storageLoaded) return;
  storageLoaded = true;
  try {
    const raw = localStorage.getItem(CACHE_KEY);
    if (!raw) return;
    const obj = JSON.parse(raw) as Record<string, CacheEntry>;
    const now = nowUnix();
    for (const [k, v] of Object.entries(obj)) {
      if (v && typeof v.fetched_at_unix === 'number' && now - v.fetched_at_unix <= CACHE_TTL_SECS * 4) {
        memCache.set(k, v);
      }
    }
  } catch {
    // ignore storage errors
  }
}

function persistStorageCache(): void {
  try {
    const now = nowUnix();
    const out: Record<string, CacheEntry> = {};
    for (const [k, v] of memCache.entries()) {
      if (now - v.fetched_at_unix <= CACHE_TTL_SECS * 4) {
        out[k] = v;
      }
    }
    localStorage.setItem(CACHE_KEY, JSON.stringify(out));
  } catch {
    // ignore storage errors
  }
}

function isFresh(entry: CacheEntry | undefined, now: number): boolean {
  if (!entry) return false;
  if (now - entry.fetched_at_unix >= CACHE_TTL_SECS) return false;
  if (entry.info && !entry.info.date_only && entry.info.airing_at_unix < now - 3600) {
    return false;
  }
  return true;
}

export function isFinishedStatus(raw?: string | null): boolean {
  const norm = (raw || '').trim().toUpperCase();
  return norm === 'FINISHED' || norm === 'CANCELLED' || norm === 'ENDED' || norm === 'CANCELED';
}

function localEpochDayFromYmd(y: number, m: number, d: number): number {
  return Math.floor(Date.UTC(y, m - 1, d) / 86_400_000);
}

function todayLocalEpochDay(nowSec: number): number {
  const dt = new Date(nowSec * 1000);
  return localEpochDayFromYmd(dt.getFullYear(), dt.getMonth() + 1, dt.getDate());
}

function parseYmd(ymd?: string | null): { y: number; m: number; d: number } | null {
  if (!ymd || ymd.length < 10) return null;
  const parts = ymd.slice(0, 10).split('-').map(Number);
  if (parts.length !== 3) return null;
  const [y, m, d] = parts;
  if (!Number.isFinite(y) || !Number.isFinite(m) || !Number.isFinite(d)) return null;
  if (y < 1970 || y > 2100 || m < 1 || m > 12 || d < 1 || d > 31) return null;
  return { y, m, d };
}

function arDays(d: number): string {
  if (d === 1) return 'يوم';
  if (d === 2) return 'يومين';
  if (d >= 3 && d <= 10) return `${d} أيام`;
  return `${d} يوماً`;
}

function formatLocalDate(y: number, m: number, d: number, lang: 'ar' | 'en'): string {
  const arWeekdays = ['الأحد', 'الاثنين', 'الثلاثاء', 'الأربعاء', 'الخميس', 'الجمعة', 'السبت'];
  const arMonths = ['يناير', 'فبراير', 'مارس', 'أبريل', 'مايو', 'يونيو', 'يوليو', 'أغسطس', 'سبتمبر', 'أكتوبر', 'نوفمبر', 'ديسمبر'];
  const enWeekdays = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];
  const enMonths = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
  const dt = new Date(Date.UTC(y, m - 1, d, 12, 0, 0));
  const wi = dt.getUTCDay();
  const mi = Math.max(0, Math.min(11, m - 1));
  return lang === 'ar'
    ? `${arWeekdays[wi]} ${d} ${arMonths[mi]}`
    : `${enWeekdays[wi]}, ${enMonths[mi]} ${d}`;
}

function formatLocalDateTime(unixSec: number, lang: 'ar' | 'en'): string {
  const dt = new Date(unixSec * 1000);
  const datePart = formatLocalDate(dt.getFullYear(), dt.getMonth() + 1, dt.getDate(), lang);
  const h24 = dt.getHours();
  const min = String(dt.getMinutes()).padStart(2, '0');
  const h12 = h24 === 0 ? 12 : h24 > 12 ? h24 - 12 : h24;
  const isPm = h24 >= 12;
  if (lang === 'ar') {
    return `${datePart} • ${h12}:${min} ${isPm ? 'م' : 'ص'}`;
  }
  return `${datePart} • ${h12}:${min} ${isPm ? 'PM' : 'AM'}`;
}

function cleanEpisodeName(raw?: string | null, epNum?: number | null): string | null {
  const trimmed = (raw || '').trim();
  if (!trimmed) return null;
  if (epNum && (trimmed.toLowerCase() === `episode ${epNum}` || trimmed.toUpperCase() === 'TBA')) {
    return null;
  }
  return trimmed;
}

export function formatDetailsCountdown(
  info: NextEpisodeInfo,
  nowSec: number,
  lang: 'ar' | 'en',
): DetailsCountdownDisplay | null {
  if (info.media_kind === 'Movie' || isFinishedStatus(info.media_status)) return null;

  if (info.date_only) {
    const ymd = parseYmd(info.air_date_ymd);
    if (!ymd) return null;
    const diffDays = localEpochDayFromYmd(ymd.y, ymd.m, ymd.d) - todayLocalEpochDay(nowSec);
    if (!Number.isFinite(diffDays) || diffDays < 0) return null;

    const ep = info.episode_number;
    const s = info.season_number;
    const prefix =
      s && ep
        ? lang === 'ar'
          ? `الموسم ${s} الحلقة ${ep}`
          : `S${s} Ep ${ep}`
        : ep
          ? lang === 'ar'
            ? `الحلقة ${ep}`
            : `Ep ${ep}`
          : lang === 'ar'
            ? 'الحلقة القادمة'
            : 'Next Ep';

    const dateStr = formatLocalDate(ymd.y, ymd.m, ymd.d, lang);
    const primary =
      lang === 'ar'
        ? diffDays === 0
          ? `${prefix} • تُعرض اليوم (${dateStr})`
          : diffDays === 1
            ? `${prefix} • غداً (${dateStr})`
            : `${prefix} • باقي ${arDays(diffDays)} (${dateStr})`
        : diffDays === 0
          ? `${prefix} • Airs Today (${dateStr})`
          : diffDays === 1
            ? `${prefix} • Tomorrow (${dateStr})`
            : `${prefix} • Airs in ${diffDays} days (${dateStr})`;

    return {
      primary,
      subtext: info.episode_name?.trim() || null,
      justAired: false,
      tickSeconds: false,
      isSeries: true,
    };
  }

  if (!Number.isFinite(info.airing_at_unix) || info.airing_at_unix <= 0) return null;
  const ep = info.episode_number;
  const prefix = ep
    ? lang === 'ar'
      ? `الحلقة ${ep}`
      : `Ep ${ep}`
    : lang === 'ar'
      ? 'الحلقة القادمة'
      : 'Next Ep';
  const subtext = formatLocalDateTime(info.airing_at_unix, lang);
  const diff = Math.floor(info.airing_at_unix - nowSec);
  if (!Number.isFinite(diff)) return null;
  if (diff <= 0) {
    if (diff > -6 * 3600) {
      return {
        primary: lang === 'ar' ? `${prefix} • صدرت للتو` : `${prefix} • Just Aired`,
        subtext,
        justAired: true,
        tickSeconds: false,
        isSeries: false,
      };
    }
    return null;
  }

  const days = Math.floor(diff / 86_400);
  const hours = Math.floor((diff % 86_400) / 3600);
  const mins = Math.floor((diff % 3600) / 60);
  const secs = diff % 60;
  const tickSeconds = diff <= 3600;

  let primary: string;
  if (lang === 'ar') {
    if (days > 0) primary = `${prefix} بتنزل بعد: ${days} يوم • ${hours} س • ${mins} د`;
    else if (hours > 0) primary = `${prefix} بتنزل بعد: ${hours} س • ${mins} د`;
    else if (mins > 0) primary = `${prefix} بتنزل بعد: ${mins} د • ${secs} ث`;
    else primary = `${prefix} بتنزل بعد: ${secs} ث`;
  } else {
    if (days > 0) primary = `${prefix} airs in: ${days}d ${hours}h ${mins}m`;
    else if (hours > 0) primary = `${prefix} airs in: ${hours}h ${mins}m`;
    else if (mins > 0) primary = `${prefix} airs in: ${mins}m ${secs}s`;
    else primary = `${prefix} airs in: ${secs}s`;
  }

  return {
    primary,
    subtext,
    justAired: false,
    tickSeconds,
    isSeries: false,
  };
}

function parseAniListNode(
  node: Record<string, unknown> | undefined | null,
  cacheKey: string,
  now: number,
): NextEpisodeInfo | null {
  if (!node) return null;
  const status = typeof node.status === 'string' ? node.status.trim() : '';
  const format = typeof node.format === 'string' ? node.format.trim() : '';
  if (format.toUpperCase() === 'MOVIE' || isFinishedStatus(status)) return null;
  const next = node.nextAiringEpisode as { airingAt?: number; episode?: number } | null | undefined;
  const airingAt = Number(next?.airingAt || 0);
  const ep = Number(next?.episode || 0);
  if (!Number.isFinite(airingAt) || airingAt <= now - 1800) return null;
  return {
    anilist_id: cacheKey,
    media_kind: 'Anime',
    episode_number: Number.isFinite(ep) && ep > 0 ? ep : null,
    season_number: null,
    episode_name: null,
    airing_at_unix: Math.floor(airingAt),
    air_date_ymd: null,
    date_only: false,
    media_status: status,
    fetched_at_unix: now,
  };
}

async function postAniList(query: string, variables: Record<string, unknown>): Promise<Record<string, unknown> | null> {
  try {
    const res = await fetch(ANILIST_GRAPHQL, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
      body: JSON.stringify({ query, variables }),
    });
    if (!res.ok) return null;
    return (await res.json()) as Record<string, unknown>;
  } catch {
    return null;
  }
}

async function fetchAnimeNextEpisode(media: AnimeSearchResult, cacheKey: string, now: number): Promise<NextEpisodeInfo | null> {
  const numericId = Number(cacheKey);
  if (Number.isInteger(numericId) && numericId > 0) {
    const q = `query ($id: Int) {
      Media(id: $id, type: ANIME) {
        id status format
        nextAiringEpisode { airingAt timeUntilAiring episode }
      }
    }`;
    const resp = await postAniList(q, { id: numericId });
    const node = (resp?.data as { Media?: Record<string, unknown> } | undefined)?.Media;
    if (node) return parseAniListNode(node, cacheKey, now);
  }

  const malId = Number(media.mal_id || 0);
  if (Number.isInteger(malId) && malId > 0) {
    const q = `query ($mal: Int) {
      Media(idMal: $mal, type: ANIME) {
        id status format
        nextAiringEpisode { airingAt timeUntilAiring episode }
      }
    }`;
    const resp = await postAniList(q, { mal: malId });
    const node = (resp?.data as { Media?: Record<string, unknown> } | undefined)?.Media;
    if (node) return parseAniListNode(node, cacheKey, now);
  }

  const searchTitle = media.title.trim();
  if (!searchTitle) return null;
  const q = `query ($search: String) {
    Page(page: 1, perPage: 5) {
      media(search: $search, type: ANIME) {
        id status format seasonYear
        nextAiringEpisode { airingAt timeUntilAiring episode }
      }
    }
  }`;
  const resp = await postAniList(q, { search: searchTitle });
  const list = (resp?.data as { Page?: { media?: Record<string, unknown>[] } } | undefined)?.Page?.media || [];
  if (list.length === 0) return null;
  const chosen = media.season_year
    ? list.find((m) => Number(m.seasonYear || 0) === media.season_year) || list[0]
    : list[0];
  return parseAniListNode(chosen, cacheKey, now);
}

async function fetchSeriesNextEpisode(
  media: AnimeSearchResult,
  cacheKey: string,
  now: number,
  seriesMeta?: SeriesEpisodeMeta[],
): Promise<NextEpisodeInfo | null> {
  const imdb = media.imdb_id?.trim() || (cacheKey.replace(/^(tv|mv)_/, '').startsWith('tt') ? cacheKey.replace(/^(tv|mv)_/, '') : '');
  let tmdbId = media.tmdb_id?.trim() || '';

  if (!tmdbId && imdb) {
    const findData = await fetchJsonWithProxyFallback<{ tv_results?: Array<{ id?: number }> }>(
      `${TMDB_PROXY_BASE}/find/${encodeURIComponent(imdb)}?external_source=imdb_id`,
    ).catch(() => null);
    const idVal = findData?.tv_results?.[0]?.id;
    if (idVal && idVal > 0) tmdbId = String(idVal);
  }

  if (tmdbId) {
    const tvJson = await fetchJsonWithProxyFallback<Record<string, unknown>>(
      `${TMDB_PROXY_BASE}/tv/${encodeURIComponent(tmdbId)}`,
    ).catch(() => null);
    if (tvJson) {
      const status = typeof tvJson.status === 'string' ? tvJson.status.trim() : '';
      if (isFinishedStatus(status)) return null;
      const nextObj = tvJson.next_episode_to_air as Record<string, unknown> | null | undefined;
      if (nextObj && typeof nextObj === 'object') {
        const ymdRaw = typeof nextObj.air_date === 'string' ? nextObj.air_date.trim() : '';
        const ymdParsed = parseYmd(ymdRaw);
        if (ymdParsed) {
          const ymd = ymdRaw.slice(0, 10);
          const diffDays = localEpochDayFromYmd(ymdParsed.y, ymdParsed.m, ymdParsed.d) - todayLocalEpochDay(now);
          if (diffDays >= 0) {
            const epNum = Number(nextObj.episode_number || 0) || null;
            const seasonNum = Number(nextObj.season_number || 0) || null;
            const epName = cleanEpisodeName(typeof nextObj.name === 'string' ? nextObj.name : null, epNum);
            const endOfDay = Math.floor(new Date(ymdParsed.y, ymdParsed.m - 1, ymdParsed.d, 23, 59, 59).getTime() / 1000);
            return {
              anilist_id: cacheKey,
              media_kind: 'Series',
              episode_number: epNum,
              season_number: seasonNum,
              episode_name: epName,
              airing_at_unix: endOfDay,
              air_date_ymd: ymd,
              date_only: true,
              media_status: status,
              fetched_at_unix: now,
            };
          }
        }
      }
    }
  }

  // Fallback to Cinemeta seriesMeta episodes if already loaded
  if (seriesMeta && seriesMeta.length > 0 && !isFinishedStatus(media.media_status)) {
    const today = todayLocalEpochDay(now);
    let best: { ymd: string; season: number; episode: number; title: string | null; y: number; m: number; d: number } | null = null;
    for (const ep of seriesMeta) {
      const p = parseYmd(ep.released);
      if (!p) continue;
      if (localEpochDayFromYmd(p.y, p.m, p.d) < today) continue;
      const ymd = ep.released!.slice(0, 10);
      if (!best || ymd < best.ymd) {
        best = {
          ymd,
          season: ep.season,
          episode: ep.episode,
          title: cleanEpisodeName(ep.title, ep.episode),
          ...p,
        };
      }
    }
    if (best) {
      const endOfDay = Math.floor(new Date(best.y, best.m - 1, best.d, 23, 59, 59).getTime() / 1000);
      return {
        anilist_id: cacheKey,
        media_kind: 'Series',
        episode_number: best.episode,
        season_number: best.season,
        episode_name: best.title,
        airing_at_unix: endOfDay,
        air_date_ymd: best.ymd,
        date_only: true,
        media_status: media.media_status || '',
        fetched_at_unix: now,
      };
    }
  }

  return null;
}

export async function fetchNextEpisodeInfo(
  media: AnimeSearchResult,
  seriesMeta?: SeriesEpisodeMeta[],
): Promise<NextEpisodeInfo | null> {
  if (media.media_kind === 'Movie' || isFinishedStatus(media.media_status)) return null;
  loadStorageCache();
  const cacheKey = extractAnilistId(media.anilist_id || media.anime_id).trim();
  if (!cacheKey) return null;
  const now = nowUnix();
  const cached = memCache.get(cacheKey);
  if (isFresh(cached, now)) {
    return cached!.info;
  }

  const info =
    media.media_kind === 'Series'
      ? await fetchSeriesNextEpisode(media, cacheKey, now, seriesMeta)
      : await fetchAnimeNextEpisode(media, cacheKey, now);

  memCache.set(cacheKey, { info, fetched_at_unix: now });
  persistStorageCache();
  return info;
}
