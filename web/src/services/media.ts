import { API_BASE_URL, buildProxyUrl } from '../platform/adapter';
import { GENRE_CATALOG } from '../lib/i18n';
import type {
  AnimeSearchResult,
  DiscoveryCategory,
  DiscoveryFeed,
  FranchiseEntry,
  MediaKind,
  RawSubtitleRef,
  SearchFilters,
  SeriesEpisodeMeta,
  SkipSegment,
  StreamCandidate,
  SubtitleCue,
  SubtitleOption,
  WatchMode,
} from '../types/ema';

export const ANILIST_GRAPHQL = 'https://graphql.anilist.co';
export const CINEMETA_BASE = 'https://v3-cinemeta.strem.io';
const MIRURO_BASE = 'https://miruro.cx';
const VIXSRC_BASE = 'https://vixsrc.to';
const VIDSRC_BUZZ_BASE = 'https://vidsrc.buzz';
const VIDSRC_SU_BASE = 'https://vidsrc.su';
const VIDSRC_XYZ_BASE = 'https://vidsrc.xyz';
export const TMDB_PROXY_BASE = 'https://themoviedb.vidsrc.su/api/tmdb';

const ANILIST_MEDIA_FIELDS = `
  id
  idMal
  title { english romaji }
  coverImage { extraLarge large }
  bannerImage
  averageScore
  format
  episodes
  seasonYear
  genres
  status
  description(asHtml: false)
`;

function stripHtml(raw?: string | null): string | null {
  if (!raw) return null;
  const cleaned = raw
    .replace(/<(?:br|\/?p)\s*\/?>/gi, ' ')
    .replace(/<[^>]*>/g, '')
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"')
    .replace(/&#39;/g, "'")
    .replace(/\s+/g, ' ')
    .trim();
  return cleaned || null;
}

function mapAniListNode(node: Record<string, unknown>): AnimeSearchResult | null {
  const id = Number(node?.id || 0);
  if (!id) return null;
  const idMal = Number(node?.idMal || 0);
  const titleObj = (node?.title || {}) as { english?: string; romaji?: string };
  const coverObj = (node?.coverImage || {}) as { extraLarge?: string; large?: string };
  const english = titleObj.english?.trim() || null;
  const romaji = titleObj.romaji?.trim() || null;
  const malStr = idMal > 0 ? String(idMal) : '';
  return {
    anime_id: `${id}::${malStr}`,
    anilist_id: String(id),
    miruro_id: '',
    mal_id: malStr,
    title: english || romaji || `AniList #${id}`,
    english_title: english,
    romaji_title: romaji,
    format: typeof node.format === 'string' ? node.format : null,
    cover_url: coverObj.extraLarge || coverObj.large || null,
    banner_url: typeof node.bannerImage === 'string' ? node.bannerImage : null,
    score: typeof node.averageScore === 'number' ? Math.min(100, node.averageScore) : null,
    total_episodes: typeof node.episodes === 'number' ? node.episodes : null,
    season_year: typeof node.seasonYear === 'number' ? node.seasonYear : null,
    genres: Array.isArray(node.genres) ? node.genres.map(String) : [],
    description: stripHtml(typeof node.description === 'string' ? node.description : null),
    media_kind: 'Anime',
    media_status: typeof node.status === 'string' ? node.status : null,
    imdb_id: null,
    tmdb_id: null,
  };
}

async function anilistQuery<T>(query: string, variables?: Record<string, unknown>): Promise<T> {
  const res = await fetch(ANILIST_GRAPHQL, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
    body: JSON.stringify({ query, variables: variables || {} }),
  });
  if (!res.ok) throw new Error(`AniList HTTP ${res.status}`);
  return (await res.json()) as T;
}

export async function fetchAnimeDiscoveryFeed(): Promise<DiscoveryFeed> {
  const q = `query {
    latest: Page(page: 1, perPage: 16) {
      media(type: ANIME, status: RELEASING, sort: [UPDATED_AT_DESC, POPULARITY_DESC], isAdult: false) { ${ANILIST_MEDIA_FIELDS} }
    }
    trending: Page(page: 1, perPage: 16) {
      media(type: ANIME, status_not: NOT_YET_RELEASED, sort: [TRENDING_DESC, POPULARITY_DESC], isAdult: false) { ${ANILIST_MEDIA_FIELDS} }
    }
    topRated: Page(page: 1, perPage: 16) {
      media(type: ANIME, status_not: NOT_YET_RELEASED, sort: [SCORE_DESC, POPULARITY_DESC], isAdult: false) { ${ANILIST_MEDIA_FIELDS} }
    }
  }`;
  const resp = await anilistQuery<{
    data?: {
      latest?: { media?: Record<string, unknown>[] };
      trending?: { media?: Record<string, unknown>[] };
      topRated?: { media?: Record<string, unknown>[] };
    };
  }>(q);
  const mapArr = (arr?: Record<string, unknown>[]) => (arr || []).map(mapAniListNode).filter(Boolean) as AnimeSearchResult[];
  return {
    latest_releases: mapArr(resp?.data?.latest?.media),
    trending: mapArr(resp?.data?.trending?.media),
    top_rated: mapArr(resp?.data?.topRated?.media),
  };
}

export async function fetchAnimeFiltered(
  query: string,
  filters: SearchFilters,
  page = 1,
  perPage = 24,
): Promise<{ items: AnimeSearchResult[]; hasMore: boolean }> {
  const varDecls = ['$page: Int', '$perPage: Int', '$sort: [MediaSort]'];
  const mediaArgs = ['type: ANIME', 'isAdult: false', 'sort: $sort'];
  const vars: Record<string, unknown> = { page, perPage };

  if (query.trim()) {
    varDecls.push('$search: String');
    mediaArgs.push('search: $search');
    vars.search = query.trim();
    vars.sort = ['SEARCH_MATCH', 'POPULARITY_DESC'];
  } else {
    vars.sort =
      filters.sort === 'top_rated'
        ? ['SCORE_DESC', 'POPULARITY_DESC']
        : filters.sort === 'newest'
          ? ['START_DATE_DESC', 'POPULARITY_DESC']
          : ['POPULARITY_DESC'];
  }

  const anilistGenres = filters.genres
    .map((k): string => GENRE_CATALOG.find((g) => g.key === k)?.anilist || '')
    .filter(Boolean);
  if (anilistGenres.length > 0) {
    varDecls.push('$genres: [String]');
    mediaArgs.push('genre_in: $genres');
    vars.genres = anilistGenres;
  }

  if (filters.status === 'ongoing') {
    varDecls.push('$status: MediaStatus');
    mediaArgs.push('status: $status');
    vars.status = 'RELEASING';
  } else if (filters.status === 'completed') {
    varDecls.push('$status: MediaStatus');
    mediaArgs.push('status: $status');
    vars.status = 'FINISHED';
  } else if (!query.trim()) {
    mediaArgs.push('status_not: NOT_YET_RELEASED');
  }

  if (filters.minRating > 0) {
    varDecls.push('$minScore: Int');
    mediaArgs.push('averageScore_greater: $minScore');
    vars.minScore = Math.max(0, filters.minRating - 1);
  }

  if (filters.animeFormat !== 'any') {
    varDecls.push('$formats: [MediaFormat]');
    mediaArgs.push('format_in: $formats');
    vars.formats = filters.animeFormat === 'TV' ? ['TV', 'TV_SHORT'] : [filters.animeFormat];
  }

  if (filters.year) {
    if (/^\d{4}$/.test(filters.year)) {
      const y = Number(filters.year);
      varDecls.push('$sg: FuzzyDateInt', '$sl: FuzzyDateInt');
      mediaArgs.push('startDate_greater: $sg', 'startDate_lesser: $sl');
      vars.sg = y * 10000;
      vars.sl = (y + 1) * 10000;
    } else if (filters.year.includes('-')) {
      const [a, b] = filters.year.split('-').map(Number);
      if (a && b) {
        varDecls.push('$sg: FuzzyDateInt', '$sl: FuzzyDateInt');
        mediaArgs.push('startDate_greater: $sg', 'startDate_lesser: $sl');
        vars.sg = Math.min(a, b) * 10000;
        vars.sl = (Math.max(a, b) + 1) * 10000;
      }
    } else if (filters.year.startsWith('<')) {
      const c = Number(filters.year.slice(1));
      if (c) {
        varDecls.push('$sl: FuzzyDateInt');
        mediaArgs.push('startDate_lesser: $sl');
        vars.sl = c * 10000;
      }
    }
  }

  const gql = `query (${varDecls.join(', ')}) {
    Page(page: $page, perPage: $perPage) {
      pageInfo { hasNextPage }
      media(${mediaArgs.join(', ')}) { ${ANILIST_MEDIA_FIELDS} }
    }
  }`;
  const resp = await anilistQuery<{
    data?: { Page?: { pageInfo?: { hasNextPage?: boolean }; media?: Record<string, unknown>[] } };
  }>(gql, vars);
  const items = (resp?.data?.Page?.media || []).map(mapAniListNode).filter(Boolean) as AnimeSearchResult[];
  return { items, hasMore: Boolean(resp?.data?.Page?.pageInfo?.hasNextPage) };
}

export async function fetchAnimeFranchise(anilistId: string): Promise<FranchiseEntry[]> {
  const numericId = Number(anilistId);
  if (!Number.isFinite(numericId) || numericId <= 0) return [];
  const q = `query ($id: Int) {
    Media(id: $id, type: ANIME) {
      relations {
        edges {
          relationType
          node {
            id
            type
            title { english romaji }
            format
            seasonYear
            episodes
            averageScore
            coverImage { large }
          }
        }
      }
    }
  }`;
  try {
    const resp = await anilistQuery<{
      data?: { Media?: { relations?: { edges?: Array<{ relationType?: string; node?: Record<string, unknown> }> } } };
    }>(q, { id: numericId });
    const edges = resp?.data?.Media?.relations?.edges || [];
    const allowed = new Set(['PREQUEL', 'SEQUEL', 'PARENT', 'SIDE_STORY', 'SPIN_OFF', 'ALTERNATIVE']);
    const out: FranchiseEntry[] = [];
    for (const e of edges) {
      const rel = String(e.relationType || '');
      if (!allowed.has(rel) || !e.node || e.node.type !== 'ANIME') continue;
      const t = (e.node.title || {}) as { english?: string; romaji?: string };
      const c = (e.node.coverImage || {}) as { large?: string };
      out.push({
        anilist_id: String(e.node.id),
        title: t.english || t.romaji || `AniList #${e.node.id}`,
        relation_type: rel.replace('_', ' '),
        format: typeof e.node.format === 'string' ? e.node.format : null,
        season_year: typeof e.node.seasonYear === 'number' ? e.node.seasonYear : null,
        total_episodes: typeof e.node.episodes === 'number' ? e.node.episodes : null,
        score: typeof e.node.averageScore === 'number' ? e.node.averageScore : null,
        cover_url: c.large || null,
        media_kind: 'Anime',
      });
    }
    return out.slice(0, 12);
  } catch {
    return [];
  }
}

export async function fetchAnimeDetailsById(anilistId: string): Promise<AnimeSearchResult | null> {
  const num = Number(anilistId);
  if (!Number.isFinite(num) || num <= 0) return null;
  try {
    const resp = await anilistQuery<{ data?: { Media?: Record<string, unknown> } }>(
      `query ($id: Int) { Media(id: $id, type: ANIME) { ${ANILIST_MEDIA_FIELDS} } }`,
      { id: num },
    );
    return resp?.data?.Media ? mapAniListNode(resp.data.Media) : null;
  } catch {
    return null;
  }
}

// --- Cinemeta (Movies & Series) ---

function parseScore100(val: unknown): number | null {
  const n = Number(val);
  if (!Number.isFinite(n) || n <= 0) return null;
  return Math.min(100, Math.round(n <= 10 ? n * 10 : n));
}

function parseYear(raw: unknown): number | null {
  if (typeof raw === 'number' && raw >= 1900 && raw <= 2100) return raw;
  const m = String(raw || '').match(/(19\d{2}|20\d{2})/);
  return m ? Number(m[1]) : null;
}

function mapCinemetaItem(m: Record<string, unknown>, fallbackKind: MediaKind): AnimeSearchResult | null {
  const imdb = String(m.imdb_id || m.id || '').trim();
  if (!imdb.startsWith('tt')) return null;
  const kind: MediaKind = m.type === 'movie' ? 'Movie' : m.type === 'series' ? 'Series' : fallbackKind;
  const canonical = `${kind === 'Movie' ? 'mv' : 'tv'}_${imdb}`;
  const title = String(m.name || imdb).trim();
  return {
    anime_id: canonical,
    anilist_id: canonical,
    miruro_id: '',
    mal_id: '',
    title,
    english_title: title,
    romaji_title: null,
    format: kind === 'Movie' ? 'MOVIE' : 'SERIES',
    cover_url: typeof m.poster === 'string' && m.poster.startsWith('http') ? m.poster : null,
    banner_url: typeof m.background === 'string' && m.background.startsWith('http') ? m.background : null,
    score: parseScore100(m.imdbRating),
    total_episodes: kind === 'Movie' ? 1 : null,
    season_year: parseYear(m.year ?? m.releaseInfo),
    genres: Array.isArray(m.genres) ? m.genres.map(String) : [],
    description: typeof m.description === 'string' ? m.description.trim() : null,
    media_kind: kind,
    media_status: typeof m.status === 'string' ? m.status.trim() : null,
    imdb_id: imdb,
    tmdb_id: m.moviedb_id ? String(m.moviedb_id) : null,
  };
}

export async function fetchJsonWithProxyFallback<T>(url: string, referer?: string, origin?: string): Promise<T> {
  try {
    const res = await fetch(url);
    if (res.ok) return (await res.json()) as T;
  } catch {
    // Fallback through Cloudflare Worker proxy if CORS-blocked
  }
  const text = await proxyText(url, referer, origin);
  return JSON.parse(text) as T;
}

export async function fetchCinemaCategory(kind: 'Movie' | 'Series', category: DiscoveryCategory, skip = 0): Promise<AnimeSearchResult[]> {
  const typeStr = kind === 'Movie' ? 'movie' : 'series';
  const catId = category === 'latest' ? 'year' : category === 'top' ? 'imdbRating' : 'top';
  const url =
    skip > 0
      ? `${CINEMETA_BASE}/catalog/${typeStr}/${catId}/skip=${skip}.json`
      : `${CINEMETA_BASE}/catalog/${typeStr}/${catId}.json`;
  const data = await fetchJsonWithProxyFallback<{ metas?: Record<string, unknown>[] }>(url).catch(() => ({ metas: [] }));
  return (data.metas || []).map((m) => mapCinemetaItem(m, kind)).filter(Boolean) as AnimeSearchResult[];
}

export async function fetchCinemaFiltered(
  kind: 'Movie' | 'Series',
  query: string,
  filters: SearchFilters,
  skip = 0,
): Promise<{ items: AnimeSearchResult[]; hasMore: boolean }> {
  const typeStr = kind === 'Movie' ? 'movie' : 'series';
  let url = '';
  if (query.trim()) {
    url = `${CINEMETA_BASE}/catalog/${typeStr}/top/search=${encodeURIComponent(query.trim())}.json`;
  } else {
    const genre = filters.genres
      .map((k) => GENRE_CATALOG.find((g) => g.key === k)?.cinemeta)
      .find(Boolean);
    const cat = filters.sort === 'top_rated' ? 'imdbRating' : filters.sort === 'newest' ? 'year' : 'top';
    const params: string[] = [];
    if (genre) params.push(`genre=${encodeURIComponent(genre)}`);
    if (skip > 0) params.push(`skip=${skip}`);
    url = params.length > 0 ? `${CINEMETA_BASE}/catalog/${typeStr}/${cat}/${params.join('&')}.json` : `${CINEMETA_BASE}/catalog/${typeStr}/${cat}.json`;
  }
  const data = await fetchJsonWithProxyFallback<{ metas?: Record<string, unknown>[] }>(url).catch(() => null);
  if (!data) return { items: [], hasMore: false };
  let items = (data.metas || []).map((m) => mapCinemetaItem(m, kind)).filter(Boolean) as AnimeSearchResult[];
  if (filters.minRating > 0) {
    items = items.filter((i) => (i.score || 0) >= filters.minRating);
  }
  if (filters.year && /^\d{4}$/.test(filters.year)) {
    const y = Number(filters.year);
    items = items.filter((i) => !i.season_year || i.season_year === y);
  }
  return { items, hasMore: !query.trim() && (data.metas?.length || 0) >= 20 };
}

export async function fetchCinemaMeta(
  imdbId: string,
  kind: 'Movie' | 'Series',
): Promise<{ item: AnimeSearchResult | null; episodes: SeriesEpisodeMeta[] }> {
  const typeStr = kind === 'Movie' ? 'movie' : 'series';
  const data = await fetchJsonWithProxyFallback<{ meta?: Record<string, unknown> }>(
    `${CINEMETA_BASE}/meta/${typeStr}/${encodeURIComponent(imdbId)}.json`,
  ).catch(() => null);
  if (!data?.meta) return { item: null, episodes: [] };
  const item = mapCinemetaItem(data.meta, kind);
  const episodes: SeriesEpisodeMeta[] = [];
  if (kind === 'Series' && Array.isArray(data.meta.videos)) {
    const seen = new Set<string>();
    for (const raw of data.meta.videos as Record<string, unknown>[]) {
      const season = Number(raw.season || 0);
      const episode = Number(raw.episode ?? raw.number ?? 0);
      if (season <= 0 || episode <= 0) continue;
      const token = `S${String(season).padStart(2, '0')}E${String(episode).padStart(2, '0')}`;
      if (seen.has(token)) continue;
      seen.add(token);
      episodes.push({
        season,
        episode,
        token,
        title: String(raw.name || raw.title || `Episode ${episode}`).trim(),
        overview: typeof raw.overview === 'string' ? raw.overview.trim() : null,
        released: typeof raw.released === 'string' ? raw.released.slice(0, 10) : null,
        thumbnail: typeof raw.thumbnail === 'string' && raw.thumbnail.startsWith('http') ? raw.thumbnail : null,
      });
    }
    episodes.sort((a, b) => a.season - b.season || a.episode - b.episode);
  }
  if (item && episodes.length > 0) item.total_episodes = episodes.length;
  return { item, episodes };
}

// --- Proxy Fetching ---

async function proxyText(targetUrl: string, referer?: string, origin?: string, hls = false): Promise<string> {
  const res = await fetch(buildProxyUrl(targetUrl, { referer, origin, hls }));
  if (!res.ok) throw new Error(`Proxy HTTP ${res.status}`);
  return res.text();
}

// --- Miruro (Anime Episodes & Streams) ---

function normTitle(s: string): string {
  return s.toLowerCase().replace(/\s+/g, ' ').trim();
}

function unescapeJs(s: string): string {
  return s
    .replace(/\\"/g, '"')
    .replace(/\\'/g, "'")
    .replace(/\\\\/g, '\\')
    .replace(/\\u002F/gi, '/')
    .replace(/\\u0026/gi, '&')
    .replace(/\\\//g, '/');
}

function resolveUrl(ref: string, base: string): string {
  try {
    return new URL(ref, base).toString();
  } catch {
    return ref;
  }
}

export function isLikelyHlsUrl(url: string): boolean {
  const lower = String(url || '').trim().toLowerCase();
  if (!lower) return false;
  const path = lower.split('?')[0].split('#')[0];
  return (
    lower.includes('.m3u8') ||
    path.includes('/playlist/') ||
    path.includes('/hls/') ||
    path.endsWith('/master.txt') ||
    path.endsWith('/index.txt') ||
    lower.includes('format=m3u8') ||
    lower.includes('type=m3u8')
  );
}

function extractBracketContent(s: string, openIdx: number): string | null {
  if (openIdx < 0 || openIdx >= s.length || s[openIdx] !== '[') return null;
  let depth = 0;
  let inStr = false;
  let esc = false;
  for (let i = openIdx; i < s.length; i++) {
    const c = s[i];
    if (esc) {
      esc = false;
      continue;
    }
    if (c === '\\' && inStr) {
      esc = true;
      continue;
    }
    if (c === '"') {
      inStr = !inStr;
      continue;
    }
    if (!inStr) {
      if (c === '[') depth++;
      else if (c === ']') {
        depth--;
        if (depth === 0) return s.slice(openIdx + 1, i);
      }
    }
  }
  return null;
}

function extractDirectMediaFromHtml(html: string, pageUrl: string): Array<{ url: string; isHls: boolean }> {
  const out: Array<{ url: string; isHls: boolean }> = [];
  const seen = new Set<string>();
  const patterns = [
    /["']((?:https?:)?\/\/[^"'\s<>\\]+\.(?:m3u8|mp4)(?:\?[^"'\s<>\\]*)?)["']/gi,
    /(?:file|source|src|url)\s*[:=]\s*["']([^"'\s<>]+\.(?:m3u8|mp4)(?:\?[^"'\s<>]*)?)["']/gi,
  ];
  for (const re of patterns) {
    let m: RegExpExecArray | null;
    while ((m = re.exec(html)) !== null) {
      const u = resolveUrl(unescapeJs(m[1]), pageUrl);
      if (u.startsWith('http') && !seen.has(u)) {
        seen.add(u);
        out.push({ url: u, isHls: isLikelyHlsUrl(u) });
      }
    }
  }
  return out;
}

function parseM3u8SubtitleRef(m3u8: string, baseUrl: string): RawSubtitleRef {
  let arUrl = '';
  let enUrl = '';
  for (const rawLine of m3u8.split(/\r?\n/)) {
    const line = rawLine.trim();
    if (!line.startsWith('#EXT-X-MEDIA:') || !line.toUpperCase().includes('TYPE=SUBTITLES')) continue;
    const uri = line.match(/URI=["']([^"']+)["']/i)?.[1];
    if (!uri) continue;
    const lang = (line.match(/LANGUAGE=["']([^"']+)["']/i)?.[1] || '').toLowerCase();
    const name = (line.match(/NAME=["']([^"']+)["']/i)?.[1] || '').toLowerCase();
    if (name.includes('forced') || lang.startsWith('forced-')) continue;
    const abs = resolveUrl(uri, baseUrl);
    if ((lang === 'ar' || lang === 'ara' || name.includes('arabic') || name.includes('العربية')) && !arUrl) {
      arUrl = abs;
    } else if ((lang === 'en' || lang === 'eng' || name.includes('english')) && !enUrl) {
      enUrl = abs;
    }
  }
  if (arUrl) return { type: 'native_ar', url: arUrl };
  if (enUrl) return { type: 'en', url: enUrl };
  return { type: 'none' };
}

export async function resolveMiruroShowId(media: AnimeSearchResult): Promise<string> {
  if (media.miruro_id?.trim()) return media.miruro_id.trim();
  const parts = String(media.anime_id || '').split(':');
  if (parts.length >= 2 && parts[1].trim() && !media.anime_id.includes('::')) {
    return parts[1].trim();
  }
  const queries = Array.from(
    new Set(
      [media.english_title, media.romaji_title, media.title]
        .map((q) => (q || '').trim())
        .filter(Boolean),
    ),
  );
  if (queries.length === 0) throw new Error('Missing anime title');

  const targetAl = media.anilist_id.trim();
  for (const q of queries) {
    try {
      const html = await proxyText(`${MIRURO_BASE}/search?q=${encodeURIComponent(q)}`);
      const candidates: Array<{ miruroId: string; alId: string; title: string }> = [];
      for (const line of html.split('\n')) {
        const pos = line.indexOf('items:[');
        if (pos < 0) continue;
        const after = line.slice(pos + 7);
        const slice = after.split('],entityItems:')[0] || after;
        for (const part of slice.split('},{id:"')) {
          const chunk = part.startsWith('{id:"') ? part : part.startsWith('id:"') ? `{${part}` : `{id:"${part}`;
          const idMatch = chunk.match(/^\{?id:"([^"]+)"/);
          const alMatch = chunk.match(/anilist:\["([^"]+)"\]/);
          const engMatch = chunk.match(/english:"((?:\\.|[^"\\])*)"/);
          const romMatch = chunk.match(/romaji:"((?:\\.|[^"\\])*)"/);
          if (idMatch && alMatch) {
            candidates.push({
              miruroId: idMatch[1],
              alId: alMatch[1],
              title: unescapeJs(engMatch?.[1] || romMatch?.[1] || ''),
            });
          }
        }
      }
      const byId = candidates.find((c) => c.alId === targetAl);
      if (byId) return byId.miruroId;
      const byExact = candidates.find((c) => normTitle(c.title) === normTitle(q));
      if (byExact) return byExact.miruroId;
      if (candidates[0]) return candidates[0].miruroId;
    } catch {
      // Try alternate title
    }
  }
  throw new Error('Could not match anime on streaming source.');
}

export async function fetchMiruroEpisodes(miruroId: string): Promise<string[]> {
  const html = await proxyText(`${MIRURO_BASE}/watch/${encodeURIComponent(miruroId)}/x?ep=1`);
  const re = /(?:[,{;]number:|[.]number=)([0-9]+(?:[.][0-9]+)?)/g;
  const seen = new Set<string>();
  const parsed: Array<{ num: number; label: string }> = [];
  let m: RegExpExecArray | null;
  while ((m = re.exec(html)) !== null) {
    const n = Number(m[1]);
    if (!Number.isFinite(n)) continue;
    const k = n.toFixed(6);
    if (!seen.has(k)) {
      seen.add(k);
      parsed.push({ num: n, label: m[1] });
    }
  }
  parsed.sort((a, b) => a.num - b.num);
  return parsed.map((p) => p.label);
}

function parseMiruroSkipTimes(page: string): string {
  const re = /\{kind:"(intro|outro|op|ed|recap)",start:([0-9]+(?:\.[0-9]+)?),end:([0-9]+(?:\.[0-9]+)?)\}/g;
  const parts: string[] = [];
  const seen = new Set<string>();
  let m: RegExpExecArray | null;
  while ((m = re.exec(page)) !== null) {
    const item = `${m[1]}:${m[2]}-${m[3]}`;
    if (!seen.has(item)) {
      seen.add(item);
      parts.push(item);
    }
  }
  return parts.join(',');
}

export function parseSkipSegments(raw: string): SkipSegment[] {
  if (!raw) return [];
  const out: SkipSegment[] = [];
  for (const part of raw.split(',')) {
    const m = part.trim().match(/^([a-z]+):([0-9.]+)-([0-9.]+)$/i);
    if (!m) continue;
    const start = Number(m[2]);
    const end = Number(m[3]);
    if (Number.isFinite(start) && Number.isFinite(end) && end > start) {
      out.push({ kind: m[1].toLowerCase(), start, end });
    }
  }
  return out;
}

function pickSubFromObjs(objs: string[], isArabic: boolean): string | null {
  const matcher = isArabic
    ? /language:"[Aa][Rr](?:-[^"]+|a|abic)?"|label:"[Aa]rabic|label:"[^"]*العربية/
    : /language:"en(?:-[^"]+|g)?"|language:"[Ee]nglish"|label:"[Ee]nglish/;
  const forcedRe = /label:"[^"]*(?:forced|signs)/i;
  let chosen: string | null = null;
  for (const entry of objs) {
    if (!matcher.test(entry) || forcedRe.test(entry)) continue;
    const f = entry.match(/file:"([^"]*)"/);
    if (!f?.[1]) continue;
    const url = unescapeJs(f[1]);
    if (!chosen || /[,{]default:true[,}]/.test(entry)) {
      chosen = url;
    }
  }
  return chosen;
}

function extractProviderSubtitle(provChunk: string, hoisted: string): RawSubtitleRef {
  let inlineSrc = provChunk;
  const start = provChunk.indexOf('subtitles:[');
  if (start >= 0) {
    const rest = provChunk.slice(start + 11);
    const end = rest.indexOf(']');
    inlineSrc = end >= 0 ? rest.slice(0, end) : rest;
  }
  const inlineObjs = inlineSrc.split(/\}\s*,\s*\{/).map((p) => `{${p.replace(/^\{+|\}+$/g, '')}}`);
  const hoistedObjs: string[] = [];
  const varMatch = provChunk.match(/subtitles:([a-zA-Z_$][a-zA-Z0-9_$]*)[,}]/);
  if (varMatch && hoisted) {
    const v = varMatch[1].replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    const reIdx = new RegExp(`${v}\\[\\d+\\]=(\\{[^}]*\\})`, 'g');
    let m: RegExpExecArray | null;
    while ((m = reIdx.exec(hoisted)) !== null) hoistedObjs.push(m[1]);
    if (hoistedObjs.length === 0) {
      const arrM = hoisted.match(new RegExp(`${v}=\\[([^\\]]*)\\]`));
      if (arrM?.[1]) {
        for (const p of arrM[1].split(/\}\s*,\s*\{/)) {
          hoistedObjs.push(`{${p.replace(/^\{+|\}+$/g, '')}}`);
        }
      }
    }
  }
  const ar = pickSubFromObjs(inlineObjs, true) || pickSubFromObjs(hoistedObjs, true);
  if (ar) return { type: 'native_ar', url: ar };
  const en = pickSubFromObjs(inlineObjs, false) || pickSubFromObjs(hoistedObjs, false);
  if (en) return { type: 'en', url: en };
  return { type: 'none' };
}

function qualityRank(q: string): number {
  const m = String(q || '').match(/(\d{3,4})/);
  return m ? Number(m[1]) : 0;
}

export async function fetchMiruroStreams(miruroId: string, epNo: string, mode: WatchMode): Promise<StreamCandidate[]> {
  const page = await proxyText(`${MIRURO_BASE}/watch/${encodeURIComponent(miruroId)}/x?ep=${encodeURIComponent(epNo)}`);
  const skipTimes = parseMiruroSkipTimes(page);
  const hoisted = page.split('\n').find((l) => l.includes('tracks:['))?.split('tracks:[')[0] || '';
  const trackChunks: string[] = [];
  for (const line of page.split('\n')) {
    const idx = line.indexOf('tracks:[');
    if (idx < 0) continue;
    const body = line.slice(idx + 8).split('],config:')[0] || line.slice(idx + 8);
    for (const part of body.split('{track:"')) {
      if (part) trackChunks.push(`{track:"${part}`);
    }
  }

  const wanted = mode === 'dub' ? ['dub'] : ['ssub', 'sub'];
  for (const kind of wanted) {
    const track = trackChunks.find((c) => c.startsWith(`{track:"${kind}"`));
    if (!track) continue;
    const candidates: StreamCandidate[] = [];
    for (const provPart of track.split('{provider:"').slice(1)) {
      const providerName = provPart.split('"')[0]?.trim() || '';
      const provChunk = `{provider:"${provPart}`;
      const subRef = extractProviderSubtitle(provChunk, hoisted);
      for (const srvPart of provChunk.split('{server:"').slice(1)) {
        const srvName = srvPart.split('"')[0]?.trim() || '';
        const displayServer =
          providerName && srvName && srvName.toLowerCase() !== providerName.toLowerCase()
            ? `${providerName} / ${srvName}`
            : srvName || providerName || 'Miruro';
        if (!displayServer) continue;
        const srvChunk = `{server:"${srvPart}`;
        const refererRaw = srvChunk.match(/Referer:"([^"]*)"/)?.[1] || '';
        const referer = refererRaw ? unescapeJs(refererRaw) : '';
        const originRaw = srvChunk.match(/Origin:"([^"]*)"/)?.[1] || '';
        let origin = originRaw ? unescapeJs(originRaw) : '';
        if (!origin && referer) {
          origin = referer.match(/^(https?:\/\/[^/]+)/)?.[1] || '';
        }
        const streamsIdx = srvChunk.indexOf('streams:[');
        if (streamsIdx < 0) continue;
        const streamsInner = extractBracketContent(srvChunk, streamsIdx + 8);
        if (!streamsInner) continue;
        for (const rawStream of streamsInner.split('},{url:"')) {
          const obj = rawStream.startsWith('{url:"')
            ? rawStream
            : rawStream.startsWith('url:"')
              ? `{${rawStream}`
              : `{url:"${rawStream}`;
          const rawStreamUrl = obj.match(/(?:^|[,{])url:"([^"]+)"/)?.[1];
          if (!rawStreamUrl) continue;
          const streamUrl = unescapeJs(rawStreamUrl).trim();
          if (!streamUrl.startsWith('http')) continue;
          const fmt = (obj.match(/format:"([^"]+)"/)?.[1] || '').toLowerCase();
          const qual = obj.match(/quality:"([^"]+)"/)?.[1] || 'Auto';
          const isHls = fmt.includes('hls') || isLikelyHlsUrl(streamUrl);
          candidates.push({
            quality: isHls && qual === 'Auto' ? 'Auto HLS' : qual,
            server: displayServer,
            video_url: streamUrl,
            referer,
            origin,
            is_hls: isHls,
            audio_url: '',
            subtitle: subRef,
            skip_times: skipTimes,
            user_agent: '',
          });
        }
      }
    }
    if (candidates.length > 0) {
      candidates.sort((a, b) => {
        const subBoost = (s: StreamCandidate) => (s.subtitle.type === 'native_ar' ? 2 : s.subtitle.type === 'en' ? 1 : 0);
        return subBoost(b) - subBoost(a) || qualityRank(b.quality) - qualityRank(a.quality);
      });
      return candidates;
    }
  }
  return [];
}

// --- Cinema Streams (VixSrc + VidSrc.buzz + VidSrc.su via Proxy) ---

async function resolveTmdbId(media: AnimeSearchResult): Promise<string | null> {
  if (media.tmdb_id && /^\d+$/.test(media.tmdb_id)) return media.tmdb_id;
  if (!media.imdb_id) return null;
  try {
    const text = await proxyText(`${TMDB_PROXY_BASE}/find/${encodeURIComponent(media.imdb_id)}?external_source=imdb_id`);
    const json = JSON.parse(text) as { movie_results?: Array<{ id?: number }>; tv_results?: Array<{ id?: number }> };
    const id = media.media_kind === 'Movie' ? json.movie_results?.[0]?.id : json.tv_results?.[0]?.id;
    return id ? String(id) : null;
  } catch {
    return null;
  }
}

async function fetchVixsrcStreams(tmdbId: string, kind: MediaKind, season?: number, ep?: number): Promise<StreamCandidate[]> {
  try {
    const isMovie = kind === 'Movie';
    const apiUrl = isMovie ? `${VIXSRC_BASE}/api/movie/${tmdbId}` : `${VIXSRC_BASE}/api/tv/${tmdbId}/${season || 1}/${ep || 1}`;
    const refPage = isMovie ? `${VIXSRC_BASE}/movie/${tmdbId}` : `${VIXSRC_BASE}/tv/${tmdbId}/${season || 1}/${ep || 1}`;
    const apiJson = JSON.parse(await proxyText(apiUrl, refPage, VIXSRC_BASE)) as { src?: string };
    if (!apiJson.src) return [];
    const embedUrl = resolveUrl(apiJson.src, VIXSRC_BASE);
    const embedHtml = await proxyText(embedUrl, refPage, VIXSRC_BASE);
    const rawUrl = embedHtml.match(/url\s*:\s*['"]([^'"]+)['"]/)?.[1];
    const token = embedHtml.match(/['"]token['"]\s*:\s*['"]([^'"]+)['"]/)?.[1];
    const expires = embedHtml.match(/['"]expires['"]\s*:\s*['"]([^'"]+)['"]/)?.[1];
    if (!rawUrl || !token || !expires) return [];
    const basePl = resolveUrl(rawUrl, embedUrl);
    const plUrl = `${basePl}${basePl.includes('?') ? '&' : '?'}token=${token}&expires=${expires}&lang=en`;
    const origin = new URL(embedUrl).origin;
    const m3u8Text = await proxyText(plUrl, embedUrl, origin, true);
    if (!m3u8Text.includes('#EXTM3U')) return [];
    const subRef = parseM3u8SubtitleRef(m3u8Text, plUrl);
    return [
      {
        quality: 'Auto HLS',
        server: 'VixSrc',
        video_url: plUrl,
        referer: embedUrl,
        origin,
        is_hls: true,
        audio_url: '',
        subtitle: subRef,
        skip_times: '',
        user_agent: '',
      },
    ];
  } catch {
    return [];
  }
}

async function fetchVidsrcBuzzStreams(idForEmbed: string, imdbId: string | null, kind: MediaKind, season?: number, ep?: number): Promise<StreamCandidate[]> {
  try {
    const isMovie = kind === 'Movie';
    const embedUrl = isMovie
      ? `${VIDSRC_BUZZ_BASE}/embed/movie/${idForEmbed}`
      : `${VIDSRC_BUZZ_BASE}/embed/tv/${idForEmbed}/${season || 1}/${ep || 1}`;
    const html = await proxyText(embedUrl, 'https://www.2embed.cc/', 'https://www.2embed.cc');
    const qMatch = html.match(/var Q\s*=\s*(\{[\s\S]*?\});/);
    if (!qMatch) return [];
    let q: { t?: string; id?: string; type?: string; ssr?: { servers?: Array<{ name?: string; ref?: string; lang?: string }> } };
    try {
      q = JSON.parse(qMatch[1]);
    } catch {
      return [];
    }
    if (!q.t || !q.ssr?.servers?.length) return [];
    const s = season || 0;
    const e = ep || 0;
    const typeStr = q.type || (isMovie ? 'movie' : 'tv');
    let subRef: RawSubtitleRef = { type: 'none' };
    try {
      const subJson = JSON.parse(
        await proxyText(
          `${VIDSRC_BUZZ_BASE}/pl/api.php?a=subs&type=${typeStr}&id=${encodeURIComponent(q.id || imdbId || idForEmbed)}&s=${s}&e=${e}&t=${encodeURIComponent(q.t)}`,
          embedUrl,
          VIDSRC_BUZZ_BASE,
        ),
      ) as { subs?: Array<{ label?: string; lang?: string; cc?: string; url?: string; ref?: string }> };
      for (const entry of subJson.subs || []) {
        const lang = (entry.lang || '').toLowerCase();
        const label = (entry.label || '').toLowerCase();
        const resolved = entry.url
          ? resolveUrl(entry.url, VIDSRC_BUZZ_BASE)
          : entry.ref
            ? `${VIDSRC_BUZZ_BASE}/pl/api.php?a=sub&ref=${encodeURIComponent(entry.ref)}`
            : '';
        if (!resolved) continue;
        if (lang === 'ar' || label.includes('arabic')) {
          subRef = { type: 'native_ar', url: resolved };
          break;
        }
        if ((lang === 'en' || label.includes('english')) && subRef.type === 'none') {
          subRef = { type: 'en', url: resolved };
        }
      }
    } catch {
      // optional subtitles
    }
    const out: StreamCandidate[] = [];
    const seen = new Set<string>();
    const serverTasks = q.ssr.servers.slice(0, 6).map(async (srv) => {
      if (!srv.ref || !srv.name) return;
      try {
        const playJson = JSON.parse(
          await proxyText(
            `${VIDSRC_BUZZ_BASE}/pl/api.php?a=play&ref=${encodeURIComponent(srv.ref)}&t=${encodeURIComponent(q.t!)}`,
            embedUrl,
            VIDSRC_BUZZ_BASE,
          ),
        ) as { url?: string };
        if (!playJson.url) return;
        const fullUrl = resolveUrl(playJson.url, VIDSRC_BUZZ_BASE);
        if (!fullUrl.startsWith('http')) return;
        const lower = fullUrl.toLowerCase();
        if (lower.includes('.mp4') || lower.includes('.mkv') || lower.includes('.webm')) {
          if (!seen.has(fullUrl)) {
            seen.add(fullUrl);
            out.push({
              quality: 'Auto MP4',
              server: srv.name,
              video_url: fullUrl,
              referer: embedUrl,
              origin: VIDSRC_BUZZ_BASE,
              is_hls: false,
              audio_url: '',
              subtitle: subRef,
              skip_times: '',
              user_agent: '',
            });
          }
          return;
        }
        const body = await proxyText(fullUrl, embedUrl, VIDSRC_BUZZ_BASE, isLikelyHlsUrl(fullUrl));
        if (body.includes('#EXTM3U')) {
          const m3u8Sub = parseM3u8SubtitleRef(body, fullUrl);
          const chosenSub = m3u8Sub.type === 'native_ar' ? m3u8Sub : subRef.type !== 'none' ? subRef : m3u8Sub;
          if (!seen.has(fullUrl)) {
            seen.add(fullUrl);
            out.push({
              quality: 'Auto HLS',
              server: srv.name,
              video_url: fullUrl,
              referer: embedUrl,
              origin: VIDSRC_BUZZ_BASE,
              is_hls: true,
              audio_url: '',
              subtitle: chosenSub,
              skip_times: '',
              user_agent: '',
            });
          }
        } else {
          const extracted = extractDirectMediaFromHtml(body, fullUrl);
          const pageOrigin = new URL(fullUrl).origin;
          for (const item of extracted) {
            if (seen.has(item.url)) continue;
            seen.add(item.url);
            out.push({
              quality: item.isHls ? 'Auto HLS' : 'Auto MP4',
              server: srv.name,
              video_url: item.url,
              referer: fullUrl,
              origin: pageOrigin,
              is_hls: item.isHls,
              audio_url: '',
              subtitle: subRef,
              skip_times: '',
              user_agent: '',
            });
          }
        }
      } catch {
        // skip failing server
      }
    });
    await Promise.allSettled(serverTasks);
    return out;
  } catch {
    return [];
  }
}

async function fetchVidsrcSuStreams(tmdbId: string, kind: MediaKind, season?: number, ep?: number): Promise<StreamCandidate[]> {
  try {
    const isMovie = kind === 'Movie';
    const embedUrl = isMovie
      ? `${VIDSRC_SU_BASE}/embed/movie/${tmdbId}`
      : `${VIDSRC_SU_BASE}/embed/tv/${tmdbId}/${season || 1}/${ep || 1}`;
    const html = await proxyText(embedUrl, VIDSRC_SU_BASE, VIDSRC_SU_BASE);
    const re = /(?:label|name)\s*:\s*["']([^"']+)["'][^}]{0,200}?url\s*:\s*["']([^"']+)["']/gi;
    const rawTargets: Array<{ url: string; server: string }> = [];
    const seen = new Set<string>();
    let m: RegExpExecArray | null;
    while ((m = re.exec(html)) !== null && rawTargets.length < 5) {
      const url = resolveUrl(unescapeJs(m[2]), embedUrl);
      if (url.startsWith('http') && !seen.has(url)) {
        seen.add(url);
        rawTargets.push({ url, server: m[1].trim() || 'VidSrc.su' });
      }
    }
    for (const item of extractDirectMediaFromHtml(html, embedUrl)) {
      if (item.isHls && !seen.has(item.url) && rawTargets.length < 6) {
        seen.add(item.url);
        rawTargets.push({ url: item.url, server: 'VidSrc.su' });
      }
    }
    const out: StreamCandidate[] = [];
    for (const t of rawTargets) {
      try {
        const body = await proxyText(t.url, embedUrl, VIDSRC_SU_BASE, true);
        if (!body.includes('#EXTM3U')) continue;
        const subRef = parseM3u8SubtitleRef(body, t.url);
        out.push({
          quality: 'Auto HLS',
          server: t.server,
          video_url: t.url,
          referer: embedUrl,
          origin: VIDSRC_SU_BASE,
          is_hls: true,
          audio_url: '',
          subtitle: subRef,
          skip_times: '',
          user_agent: '',
        });
      } catch {
        // skip dead source
      }
    }
    return out;
  } catch {
    return [];
  }
}

async function fetchVidsrcXyzStreams(
  imdbId: string | null,
  tmdbId: string | null,
  kind: MediaKind,
  season?: number,
  ep?: number,
): Promise<StreamCandidate[]> {
  try {
    const lookupId = imdbId || tmdbId;
    if (!lookupId) return [];
    const isMovie = kind === 'Movie';
    const embedUrl = isMovie
      ? `${VIDSRC_XYZ_BASE}/embed/movie/${lookupId}`
      : `${VIDSRC_XYZ_BASE}/embed/tv/${lookupId}/${season || 1}-${ep || 1}`;
    const html1 = await proxyText(embedUrl, VIDSRC_XYZ_BASE, VIDSRC_XYZ_BASE);
    const out: StreamCandidate[] = [];
    const seen = new Set<string>();
    const collect = async (html: string, pageUrl: string, refOrigin: string) => {
      for (const item of extractDirectMediaFromHtml(html, pageUrl)) {
        if (seen.has(item.url)) continue;
        seen.add(item.url);
        if (item.isHls) {
          const body = await proxyText(item.url, pageUrl, refOrigin, true).catch(() => '');
          if (!body.includes('#EXTM3U')) continue;
          out.push({
            quality: 'Auto HLS',
            server: 'VidSrc.xyz',
            video_url: item.url,
            referer: pageUrl,
            origin: refOrigin,
            is_hls: true,
            audio_url: '',
            subtitle: parseM3u8SubtitleRef(body, item.url),
            skip_times: '',
            user_agent: '',
          });
        } else {
          out.push({
            quality: 'Auto MP4',
            server: 'VidSrc.xyz',
            video_url: item.url,
            referer: pageUrl,
            origin: refOrigin,
            is_hls: false,
            audio_url: '',
            subtitle: { type: 'none' },
            skip_times: '',
            user_agent: '',
          });
        }
      }
    };
    await collect(html1, embedUrl, VIDSRC_XYZ_BASE);
    if (out.length > 0) return out;
    const iframeMatch = html1.match(/<iframe[^>]+src=["']([^"']+)["']/i);
    if (iframeMatch?.[1]) {
      const iframeUrl = resolveUrl(iframeMatch[1], embedUrl);
      if (iframeUrl.startsWith('http')) {
        const html2 = await proxyText(iframeUrl, embedUrl, VIDSRC_XYZ_BASE).catch(() => '');
        if (html2) {
          const orig2 = new URL(iframeUrl).origin;
          await collect(html2, iframeUrl, orig2);
        }
      }
    }
    return out;
  } catch {
    return [];
  }
}

export async function resolveStreamsForEpisode(
  media: AnimeSearchResult,
  epNo: string,
  mode: WatchMode,
): Promise<StreamCandidate[]> {
  if (media.media_kind === 'Anime') {
    const miruroId = await resolveMiruroShowId(media);
    return fetchMiruroStreams(miruroId, epNo, mode);
  }
  const seMatch = epNo.match(/S(\d+)\s*E(\d+)/i);
  const season = seMatch ? Number(seMatch[1]) : 1;
  const episode = seMatch ? Number(seMatch[2]) : Number(epNo) || 1;
  const tmdbId = await resolveTmdbId(media);
  const imdbId = media.imdb_id || null;
  const tasks: Promise<StreamCandidate[]>[] = [];
  if (tmdbId) {
    tasks.push(fetchVixsrcStreams(tmdbId, media.media_kind, season, episode));
    tasks.push(fetchVidsrcSuStreams(tmdbId, media.media_kind, season, episode));
  }
  if (imdbId || tmdbId) {
    tasks.push(
      fetchVidsrcBuzzStreams(imdbId || tmdbId!, imdbId, media.media_kind, season, episode).then(async (res) => {
        if (res.length === 0 && imdbId && tmdbId && imdbId !== tmdbId) {
          return fetchVidsrcBuzzStreams(tmdbId, imdbId, media.media_kind, season, episode);
        }
        return res;
      }),
    );
    tasks.push(fetchVidsrcXyzStreams(imdbId, tmdbId, media.media_kind, season, episode));
  }
  const results = await Promise.allSettled(tasks);
  const all: StreamCandidate[] = [];
  const seen = new Set<string>();
  for (const r of results) {
    if (r.status === 'fulfilled') {
      for (const c of r.value) {
        if (!seen.has(c.video_url)) {
          seen.add(c.video_url);
          all.push(c);
        }
      }
    }
  }
  return all;
}

// --- AniSkip v2 Fallback ---

export async function fetchAniSkipSegments(malId: string, epNo: string): Promise<SkipSegment[]> {
  const mal = Number(malId);
  const ep = Number(epNo);
  if (!Number.isFinite(mal) || mal <= 0 || !Number.isFinite(ep) || ep <= 0) return [];
  try {
    const data = await fetchJsonWithProxyFallback<{
      found?: boolean;
      results?: Array<{ skipType?: string; interval?: { startTime?: number; endTime?: number } }>;
    }>(`https://api.aniskip.com/v2/skip-times/${mal}/${Math.floor(ep)}?types=op&types=ed`);
    if (!data.found || !Array.isArray(data.results)) return [];
    return data.results
      .map((r) => ({
        kind: r.skipType === 'ed' ? 'outro' : 'intro',
        start: Number(r.interval?.startTime || 0),
        end: Number(r.interval?.endTime || 0),
      }))
      .filter((s) => s.end > s.start);
  } catch {
    return [];
  }
}

// --- Subtitles (Stream + SubDL Proxy + WebVTT Parser) ---

export async function fetchSubdlOptions(media: AnimeSearchResult, epNo: string): Promise<SubtitleOption[]> {
  try {
    const params = new URLSearchParams({ languages: 'AR', subs_per_page: '10' });
    if (media.imdb_id) params.set('imdb_id', media.imdb_id);
    if (media.tmdb_id) params.set('tmdb_id', media.tmdb_id);
    if (!media.imdb_id && !media.tmdb_id) params.set('film_name', media.english_title || media.title);
    if (media.media_kind === 'Movie') {
      params.set('type', 'movie');
    } else {
      params.set('type', 'tv');
      const seMatch = epNo.match(/S(\d+)\s*E(\d+)/i);
      if (seMatch) {
        params.set('season_number', String(Number(seMatch[1])));
        params.set('episode_number', String(Number(seMatch[2])));
      } else {
        params.set('season_number', '1');
        params.set('episode_number', String(Number(epNo) || 1));
      }
    }
    const res = await fetch(`${API_BASE_URL}/api/subtitles/subdl?${params.toString()}`);
    if (!res.ok) return [];
    const data = (await res.json()) as {
      configured?: boolean;
      subtitles?: Array<{ release_name?: string; name?: string; url?: string; lang?: string }>;
    };
    if (data.configured === false || !Array.isArray(data.subtitles)) return [];
    return data.subtitles
      .filter((s) => s.url)
      .slice(0, 8)
      .map((s, idx) => ({
        id: `subdl-${idx}`,
        label: s.release_name || s.name || `Arabic SubDL #${idx + 1}`,
        lang: 'ar',
        url: s.url!.startsWith('http') ? s.url! : `https://dl.subdl.com${s.url}`,
        source: 'subdl',
        ep: epNo,
      }));
  } catch {
    return [];
  }
}

export async function loadSubtitleCues(option: SubtitleOption): Promise<SubtitleCue[]> {
  const res = await fetch(
    buildProxyUrl(option.url, { referer: option.referer, origin: option.origin, vtt: true, ep: option.ep }),
  );
  if (!res.ok) return [];
  const text = await res.text();
  return parseVttCues(text);
}

function parseTimestamp(raw: string): number {
  const clean = raw.trim().replace(',', '.');
  const parts = clean.split(':').map(Number);
  if (parts.length === 3) return parts[0] * 3600 + parts[1] * 60 + parts[2];
  if (parts.length === 2) return parts[0] * 60 + parts[1];
  return 0;
}

export function parseVttCues(rawText: string): SubtitleCue[] {
  const text = rawText.replace(/^\uFEFF/, '').replace(/\r\n/g, '\n').replace(/\r/g, '\n');
  const blocks = text.split(/\n{2,}/);
  const cues: SubtitleCue[] = [];
  for (const block of blocks) {
    const lines = block.trim().split('\n');
    if (lines.length === 0) continue;
    const timingIdx = lines.findIndex((l) => l.includes('-->'));
    if (timingIdx < 0) continue;
    const [startRaw, restRaw] = lines[timingIdx].split('-->');
    const endRaw = (restRaw || '').trim().split(/\s+/)[0];
    const start = parseTimestamp(startRaw);
    const end = parseTimestamp(endRaw);
    const cueText = lines
      .slice(timingIdx + 1)
      .join('\n')
      .replace(/<[^>]*>/g, '')
      .trim();
    if (cueText && end > start) {
      cues.push({ start, end, text: cueText });
    }
  }
  return cues;
}
