import { API_BASE_URL, buildProxyUrl } from '../platform/adapter';
import { isLikelyHlsUrl, resolveStreamsForEpisode } from './media';
import type { AnimeSearchResult, StreamCandidate, WatchMode } from '../types/ema';

export interface WebDownloadProgress {
  phase: 'resolving' | 'downloading' | 'merging' | 'done' | 'error';
  percent: number;
  completedSegments: number;
  totalSegments: number;
  downloadedBytes: number;
  iosLargeFileNotice?: boolean;
  error?: string;
}

interface ParsedHlsSegment {
  index: number;
  url: string;
  keyUrl: string | null;
  ivHex: string | null;
  byteRangeHeader: string | null;
}

interface ParsedHlsPlaylist {
  segments: ParsedHlsSegment[];
  initMapUrl: string | null;
  initByteRangeHeader: string | null;
}

export function sanitizeDownloadStem(raw: string): string {
  const clean = String(raw || '')
    .replace(/[\\/:*?"<>|]+/g, '_')
    .replace(/\s+/g, '_')
    .replace(/_+/g, '_')
    .replace(/^[._]+|[._]+$/g, '')
    .slice(0, 120);
  return clean || 'E-MA_Video';
}

export function buildDownloadStem(media: AnimeSearchResult, epNo: string): string {
  const titlePart = sanitizeDownloadStem(media.english_title || media.title);
  if (media.media_kind === 'Movie') {
    return titlePart;
  }
  const epClean = sanitizeDownloadStem(epNo);
  if (/^S\d+E\d+/i.test(epClean)) {
    return `${titlePart}_${epClean}`;
  }
  return `${titlePart}_Ep${epClean}`;
}

function isAlreadyProxied(url: string): boolean {
  const trimmed = String(url || '').trim();
  return (
    trimmed.startsWith(`${API_BASE_URL}/api/proxy`) ||
    trimmed.includes('/api/proxy?url=')
  );
}

function toProxiedMediaUrl(
  targetUrl: string,
  candidate: StreamCandidate,
  opts?: { hls?: boolean; download?: boolean; filename?: string },
): string {
  if (isAlreadyProxied(targetUrl) && !opts?.download) {
    return targetUrl;
  }
  return buildProxyUrl(targetUrl, {
    referer: candidate.referer,
    origin: candidate.origin,
    ua: candidate.user_agent,
    hls: opts?.hls,
    download: opts?.download,
    filename: opts?.filename,
  });
}

function resolvePlaylistRef(rawRef: string, baseUrl: string): string {
  const trimmed = String(rawRef || '').trim();
  if (!trimmed) return trimmed;
  if (trimmed.startsWith('http://') || trimmed.startsWith('https://')) return trimmed;
  try {
    return new URL(trimmed, baseUrl).toString();
  } catch {
    return trimmed;
  }
}

export function triggerBrowserFileDownload(url: string, filename: string): void {
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  a.rel = 'noopener';
  a.style.display = 'none';
  document.body.appendChild(a);
  a.click();
  window.setTimeout(() => {
    a.remove();
  }, 1500);
}

function extractAttr(line: string, key: string): string | null {
  const m = line.match(new RegExp(`${key}=(?:"([^"]*)"|'([^']*)'|([^,\\s]*))`, 'i'));
  return m ? (m[1] ?? m[2] ?? m[3] ?? null) : null;
}

function pickBestVariantFromMaster(manifestText: string, masterUrl: string): string | null {
  const lines = manifestText.split(/\r?\n/).map((l) => l.trim());
  let bestBw = -1;
  let bestUrl: string | null = null;
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i];
    if (!line.toUpperCase().startsWith('#EXT-X-STREAM-INF:')) continue;
    const bw = Number(line.match(/BANDWIDTH=(\d+)/i)?.[1] || 0);
    for (let j = i + 1; j < lines.length; j++) {
      const next = lines[j];
      if (!next || next.startsWith('#')) continue;
      if (bw >= bestBw) {
        bestBw = bw;
        bestUrl = resolvePlaylistRef(next, masterUrl);
      }
      break;
    }
  }
  return bestUrl;
}

function parseMediaPlaylist(manifestText: string, baseUrl: string): ParsedHlsPlaylist {
  const lines = manifestText.split(/\r?\n/);
  let seqStart = 0;
  let curKeyUrl: string | null = null;
  let curIvHex: string | null = null;
  let initMapUrl: string | null = null;
  let initByteRangeHeader: string | null = null;
  let nextImplicitOffset = 0;
  let pendingRangeHeader: string | null = null;
  const segments: ParsedHlsSegment[] = [];

  const parseByteRange = (spec: string): string | null => {
    const clean = spec.trim();
    const [lenStr, offStr] = clean.split('@');
    const len = Number(lenStr);
    if (!Number.isFinite(len) || len <= 0) return null;
    const offset = offStr !== undefined && offStr !== '' ? Number(offStr) : nextImplicitOffset;
    if (!Number.isFinite(offset) || offset < 0) return null;
    nextImplicitOffset = offset + len;
    return `bytes=${offset}-${offset + len - 1}`;
  };

  for (const rawLine of lines) {
    const line = rawLine.trim();
    if (!line) continue;
    const upper = line.toUpperCase();
    if (upper.startsWith('#EXT-X-MEDIA-SEQUENCE:')) {
      const n = Number(line.slice(line.indexOf(':') + 1).trim());
      if (Number.isFinite(n) && n >= 0) seqStart = Math.floor(n);
    } else if (upper.startsWith('#EXT-X-MAP:') && !initMapUrl) {
      const uri = extractAttr(line, 'URI');
      if (uri) initMapUrl = resolvePlaylistRef(uri, baseUrl);
      const br = extractAttr(line, 'BYTERANGE');
      if (br) initByteRangeHeader = parseByteRange(br);
    } else if (upper.startsWith('#EXT-X-BYTERANGE:')) {
      pendingRangeHeader = parseByteRange(line.slice(line.indexOf(':') + 1));
    } else if (upper.startsWith('#EXT-X-KEY:')) {
      const method = (extractAttr(line, 'METHOD') || '').toUpperCase();
      if (method === 'NONE') {
        curKeyUrl = null;
        curIvHex = null;
      } else if (method === 'AES-128') {
        const uri = extractAttr(line, 'URI');
        curKeyUrl = uri ? resolvePlaylistRef(uri, baseUrl) : null;
        const ivMatch = line.match(/IV=0x([0-9a-fA-F]+)/i);
        curIvHex = ivMatch ? ivMatch[1] : null;
      } else if (method) {
        throw new Error(`Unsupported HLS encryption: ${method}`);
      }
    } else if (!line.startsWith('#')) {
      segments.push({
        index: seqStart + segments.length,
        url: resolvePlaylistRef(line, baseUrl),
        keyUrl: curKeyUrl,
        ivHex: curIvHex,
        byteRangeHeader: pendingRangeHeader,
      });
      pendingRangeHeader = null;
    }
  }

  return { segments, initMapUrl, initByteRangeHeader };
}

function buildIv(ivHex: string | null, seqIndex: number): Uint8Array<ArrayBuffer> {
  const buf = new ArrayBuffer(16);
  const iv = new Uint8Array(buf);
  if (ivHex) {
    const padded = ivHex.padStart(32, '0').slice(-32);
    for (let i = 0; i < 16; i++) {
      iv[i] = parseInt(padded.slice(i * 2, i * 2 + 2), 16);
    }
  } else {
    let v = seqIndex;
    for (let i = 15; i >= 8 && v > 0; i--) {
      iv[i] = v & 0xff;
      v = Math.floor(v / 256);
    }
  }
  return iv;
}

async function fetchWithRetry(
  url: string,
  signal: AbortSignal,
  headers?: Record<string, string>,
  maxAttempts = 5,
): Promise<Response> {
  let lastErr: unknown = new Error('Network request failed');
  for (let attempt = 1; attempt <= maxAttempts; attempt++) {
    if (signal.aborted) {
      throw new DOMException('Download cancelled', 'AbortError');
    }
    try {
      const res = await fetch(url, { signal, headers });
      if (res.ok) return res;
      if (res.status === 404 || res.status === 410) {
        throw new Error(`HTTP ${res.status}`);
      }
      lastErr = new Error(`HTTP ${res.status}`);
    } catch (err) {
      if (signal.aborted || (err instanceof DOMException && err.name === 'AbortError')) {
        throw err;
      }
      lastErr = err;
    }
    if (attempt < maxAttempts) {
      const waitMs = Math.min(1000 * 2 ** (attempt - 1), 8000);
      await new Promise<void>((resolve, reject) => {
        const timer = window.setTimeout(resolve, waitMs);
        signal.addEventListener(
          'abort',
          () => {
            window.clearTimeout(timer);
            reject(new DOMException('Download cancelled', 'AbortError'));
          },
          { once: true },
        );
      });
    }
  }
  throw lastErr;
}

async function downloadHlsInBrowser(
  candidate: StreamCandidate,
  filenameStem: string,
  isMovie: boolean,
  signal: AbortSignal,
  onProgress: (p: WebDownloadProgress) => void,
): Promise<void> {
  const masterProxyUrl = toProxiedMediaUrl(candidate.video_url, candidate, { hls: true });
  const masterResp = await fetchWithRetry(masterProxyUrl, signal, undefined, 3);
  let playlistText = await masterResp.text();
  let playlistBase = masterProxyUrl;

  if (!playlistText.includes('#EXTM3U')) {
    throw new Error('Invalid HLS playlist');
  }

  for (let depth = 0; depth < 2 && /#EXT-X-STREAM-INF:/i.test(playlistText); depth++) {
    const variantUrl = pickBestVariantFromMaster(playlistText, playlistBase);
    if (!variantUrl) throw new Error('No playable HLS variant found');
    const nextUrl = toProxiedMediaUrl(variantUrl, candidate, { hls: true });
    const varResp = await fetchWithRetry(nextUrl, signal, undefined, 3);
    playlistText = await varResp.text();
    playlistBase = nextUrl;
  }

  const parsed = parseMediaPlaylist(playlistText, playlistBase);
  if (parsed.segments.length === 0) {
    throw new Error('No segments found in HLS playlist');
  }

  const totalSegments = parsed.segments.length;
  const iosNotice = isMovie || totalSegments > 120;
  let downloadedBytes = 0;
  let completedSegments = 0;

  onProgress({
    phase: 'downloading',
    percent: 0,
    completedSegments: 0,
    totalSegments,
    downloadedBytes: 0,
    iosLargeFileNotice: iosNotice,
  });

  const chunks: Uint8Array<ArrayBuffer>[] = new Array(totalSegments);
  const keyCache = new Map<string, Promise<CryptoKey>>();

  const getAesKey = (keyUrl: string): Promise<CryptoKey> => {
    let cached = keyCache.get(keyUrl);
    if (!cached) {
      cached = (async () => {
        const resp = await fetchWithRetry(toProxiedMediaUrl(keyUrl, candidate), signal, undefined, 4);
        const keyBytes = await resp.arrayBuffer();
        return crypto.subtle.importKey('raw', keyBytes, { name: 'AES-CBC' }, false, ['decrypt']);
      })();
      keyCache.set(keyUrl, cached);
    }
    return cached;
  };

  let initChunk: Uint8Array<ArrayBuffer> | null = null;
  if (parsed.initMapUrl) {
    const initHeaders = parsed.initByteRangeHeader ? { Range: parsed.initByteRangeHeader } : undefined;
    const initResp = await fetchWithRetry(toProxiedMediaUrl(parsed.initMapUrl, candidate), signal, initHeaders, 5);
    const buf = await initResp.arrayBuffer();
    initChunk = new Uint8Array(buf);
    downloadedBytes += initChunk.byteLength;
  }

  let nextIdx = 0;
  const concurrency = Math.min(4, totalSegments);
  let fatalError: unknown = null;

  const worker = async () => {
    while (true) {
      if (signal.aborted || fatalError) return;
      const i = nextIdx++;
      if (i >= totalSegments) return;
      const seg = parsed.segments[i];
      try {
        const segHeaders = seg.byteRangeHeader ? { Range: seg.byteRangeHeader } : undefined;
        const resp = await fetchWithRetry(toProxiedMediaUrl(seg.url, candidate), signal, segHeaders, 5);
        let segBuf = await resp.arrayBuffer();
        if (seg.keyUrl) {
          const key = await getAesKey(seg.keyUrl);
          const iv = buildIv(seg.ivHex, seg.index);
          segBuf = await crypto.subtle.decrypt({ name: 'AES-CBC', iv }, key, segBuf);
        }
        const bytes = new Uint8Array(segBuf);
        if (bytes.byteLength === 0) throw new Error(`Empty segment ${seg.index}`);
        chunks[i] = bytes;
        downloadedBytes += bytes.byteLength;
        completedSegments += 1;
        const pct = Math.min(99, Math.round((completedSegments / totalSegments) * 100));
        onProgress({
          phase: 'downloading',
          percent: pct,
          completedSegments,
          totalSegments,
          downloadedBytes,
          iosLargeFileNotice: iosNotice,
        });
      } catch (err) {
        fatalError = err;
        return;
      }
    }
  };

  await Promise.all(Array.from({ length: concurrency }, () => worker()));
  if (signal.aborted) {
    throw new DOMException('Download cancelled', 'AbortError');
  }
  if (fatalError) {
    throw fatalError;
  }

  onProgress({
    phase: 'merging',
    percent: 99,
    completedSegments: totalSegments,
    totalSegments,
    downloadedBytes,
    iosLargeFileNotice: iosNotice,
  });

  const parts: BlobPart[] = [];
  if (initChunk) parts.push(initChunk);
  for (const c of chunks) {
    if (c) parts.push(c);
  }
  const hasInit = Boolean(initChunk);
  const blob = new Blob(parts, { type: hasInit ? 'video/mp4' : 'video/mp2t' });
  const blobUrl = URL.createObjectURL(blob);
  const filename = `${filenameStem}.${hasInit ? 'mp4' : 'ts'}`;
  triggerBrowserFileDownload(blobUrl, filename);
  window.setTimeout(() => URL.revokeObjectURL(blobUrl), 60_000);

  onProgress({
    phase: 'done',
    percent: 100,
    completedSegments: totalSegments,
    totalSegments,
    downloadedBytes,
    iosLargeFileNotice: iosNotice,
  });
}

export async function runWebMediaDownload(params: {
  media: AnimeSearchResult;
  epNo: string;
  mode: WatchMode;
  explicitCandidate?: StreamCandidate;
  signal: AbortSignal;
  onProgress: (p: WebDownloadProgress) => void;
}): Promise<void> {
  const { media, epNo, mode, explicitCandidate, signal, onProgress } = params;
  const stem = buildDownloadStem(media, epNo);
  const isMovie = media.media_kind === 'Movie';

  onProgress({
    phase: 'resolving',
    percent: 0,
    completedSegments: 0,
    totalSegments: 0,
    downloadedBytes: 0,
  });

  let candidates: StreamCandidate[] = [];
  if (explicitCandidate) {
    candidates = [explicitCandidate];
  } else {
    candidates = await resolveStreamsForEpisode(media, epNo, mode);
  }

  if (candidates.length === 0) {
    throw new Error('No downloadable stream found for this episode.');
  }

  let lastErr: unknown = new Error('Download failed');
  for (const cand of candidates) {
    if (signal.aborted) {
      throw new DOMException('Download cancelled', 'AbortError');
    }
    const isHls = cand.is_hls || isLikelyHlsUrl(cand.video_url);
    if (!isHls) {
      const extMatch = cand.video_url.split('?')[0].match(/\.(mp4|mkv|webm)$/i);
      const ext = extMatch ? extMatch[1].toLowerCase() : 'mp4';
      const filename = `${stem}.${ext}`;
      const downloadUrl = toProxiedMediaUrl(cand.video_url, cand, {
        download: true,
        filename,
      });
      triggerBrowserFileDownload(downloadUrl, filename);
      onProgress({
        phase: 'done',
        percent: 100,
        completedSegments: 1,
        totalSegments: 1,
        downloadedBytes: 0,
      });
      return;
    }

    try {
      await downloadHlsInBrowser(cand, stem, isMovie, signal, onProgress);
      return;
    } catch (err) {
      if (signal.aborted || (err instanceof DOMException && err.name === 'AbortError')) {
        throw err;
      }
      lastErr = err;
    }
  }

  throw lastErr;
}
