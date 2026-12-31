// E-MA Free Cloud Sync Server (Cloudflare Workers + D1 / KV)
// Targets live Cloudflare D1 tables (`accounts`, `states`, `friendships`, `recommendations`, `broadcasts`, `watch_invites`)
// via binding `DB`, with seamless fallback to KV (`ANI_SYNC`) for accounts/states.
// Required Worker Secret when bootstrapping a fresh empty database: ADMIN_BOOTSTRAP_PIN (or ADMIN_BOOTSTRAP_PIN_HASH).

function getCorsHeaders(env, request = null) {
  const headers = {
    "Access-Control-Allow-Methods": "GET, POST, OPTIONS, HEAD",
    "Access-Control-Allow-Headers": "*",
    "Access-Control-Expose-Headers": "Content-Length, Content-Range, Accept-Ranges, Content-Type, Content-Disposition",
  };
  const rawOrigin = String(env?.CORS_ORIGIN ?? "").trim();
  if (!rawOrigin || rawOrigin === "*") {
    headers["Access-Control-Allow-Origin"] = "*";
  } else {
    const allowed = rawOrigin
      .split(",")
      .map((s) => s.trim())
      .filter(Boolean);
    const reqOrigin = request?.headers?.get?.("Origin") || "";
    if (reqOrigin && allowed.includes(reqOrigin)) {
      headers["Access-Control-Allow-Origin"] = reqOrigin;
      headers["Vary"] = "Origin";
    } else if (allowed.length > 0) {
      headers["Access-Control-Allow-Origin"] = allowed[0];
    }
  }
  return headers;
}

const DEFAULT_PROXY_UA =
  "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";

function isPrivateOrLoopbackHost(hostname) {
  const h = String(hostname || "").trim().toLowerCase().replace(/^\[|\]$/g, "");
  if (!h) return true;
  if (h === "localhost" || h.endsWith(".localhost") || h === "0.0.0.0" || h === "::1" || h === "::") {
    return true;
  }
  // IPv6 private/link-local/loopback
  if (h.includes(":")) {
    if (
      h.startsWith("fc") ||
      h.startsWith("fd") ||
      h.startsWith("fe80:") ||
      h.startsWith("::ffff:127.") ||
      h.startsWith("::ffff:10.") ||
      h.startsWith("::ffff:192.168.") ||
      h.startsWith("::ffff:169.254.")
    ) {
      return true;
    }
    const mapped172 = h.match(/^::ffff:172\.(\d+)\./);
    if (mapped172) {
      const oct2 = Number(mapped172[1]);
      if (oct2 >= 16 && oct2 <= 31) return true;
    }
  }
  // IPv4 private/loopback/link-local
  const m = h.match(/^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/);
  if (m) {
    const a = Number(m[1]);
    const b = Number(m[2]);
    if (a === 0 || a === 10 || a === 127) return true;
    if (a === 169 && b === 254) return true;
    if (a === 172 && b >= 16 && b <= 31) return true;
    if (a === 192 && b === 168) return true;
  }
  return false;
}

function isAllowedProxyTarget(rawUrl) {
  let parsed;
  try {
    parsed = new URL(String(rawUrl || "").trim());
  } catch {
    return null;
  }
  if (parsed.protocol !== "http:" && parsed.protocol !== "https:") {
    return null;
  }
  if (isPrivateOrLoopbackHost(parsed.hostname)) {
    return null;
  }
  return parsed;
}

function buildProxiedUrl(workerOrigin, absUrl, referer, origin, ua = "", isHls = false) {
  const params = new URLSearchParams();
  params.set("url", absUrl);
  if (referer) params.set("referer", referer);
  if (origin) params.set("origin", origin);
  if (ua) params.set("ua", ua);
  if (isHls) params.set("hls", "1");
  return `${workerOrigin}/api/proxy?${params.toString()}`;
}

function sanitizeDispositionFilename(raw) {
  const cleaned = String(raw || "")
    .replace(/[\r\n\0-\x1F\x7F]+/g, " ")
    .replace(/[\/\\:*?"<>|]+/g, "_")
    .replace(/\s+/g, " ")
    .trim()
    .slice(0, 180) || "ema_download.mp4";
  const ascii = cleaned.replace(/[^\x20-\x7E]/g, "_").replace(/["\\]/g, "_") || "ema_download.mp4";
  const utf8 = encodeURIComponent(cleaned);
  return { ascii, utf8 };
}

function resolveRelativeUrl(rawRef, baseUrl) {
  const trimmed = String(rawRef || "").trim();
  if (!trimmed) return trimmed;
  if (trimmed.startsWith("data:") || trimmed.startsWith("blob:")) return trimmed;
  try {
    return new URL(trimmed, baseUrl).toString();
  } catch {
    return trimmed;
  }
}

function isSubtitleExtUrl(rawUrl) {
  try {
    const p = new URL(rawUrl).pathname.toLowerCase();
    return p.endsWith(".vtt") || p.endsWith(".srt") || p.endsWith(".ass");
  } catch {
    return false;
  }
}

function rewriteM3u8Manifest(manifestText, baseUrl, workerOrigin, referer, origin, ua = "") {
  const lines = String(manifestText || "").split(/\r?\n/);
  let expectVariantPlaylist = false;
  return lines
    .map((rawLine) => {
      const line = rawLine.trim();
      if (!line) return rawLine;
      if (line.startsWith("#")) {
        const upper = line.toUpperCase();
        if (upper.startsWith("#EXT-X-STREAM-INF:")) {
          expectVariantPlaylist = true;
        }
        const tagExpectsHls =
          upper.startsWith("#EXT-X-MEDIA:") ||
          upper.startsWith("#EXT-X-I-FRAME-STREAM-INF:");
        // Rewrite URI="..." and URI='...' attributes inside #EXT-X-MEDIA, #EXT-X-KEY, #EXT-X-MAP, #EXT-X-I-FRAME-STREAM-INF, #EXT-X-SESSION-KEY, etc.
        if (/URI\s*=\s*["']/i.test(line)) {
          return rawLine.replace(/URI\s*=\s*(["'])([^"']+)\1/gi, (_match, quote, rawUri) => {
            const abs = resolveRelativeUrl(rawUri, baseUrl);
            if (!isAllowedProxyTarget(abs)) return `URI=${quote}${rawUri}${quote}`;
            const childIsHls = tagExpectsHls && !isSubtitleExtUrl(abs);
            return `URI=${quote}${buildProxiedUrl(workerOrigin, abs, referer, origin, ua, childIsHls)}${quote}`;
          });
        }
        return rawLine;
      }
      const abs = resolveRelativeUrl(line, baseUrl);
      const isVariant = expectVariantPlaylist;
      expectVariantPlaylist = false;
      if (!isAllowedProxyTarget(abs)) return rawLine;
      return buildProxiedUrl(workerOrigin, abs, referer, origin, ua, isVariant);
    })
    .join("\n");
}

function decodeSubtitleBytes(buf) {
  const bytes = buf instanceof Uint8Array ? buf : new Uint8Array(buf);
  try {
    return new TextDecoder("utf-8", { fatal: true }).decode(bytes);
  } catch {
    try {
      return new TextDecoder("windows-1256").decode(bytes);
    } catch {
      return new TextDecoder("utf-8", { fatal: false }).decode(bytes);
    }
  }
}

function convertAssToVtt(rawText) {
  const cleaned = String(rawText || "").replace(/^\uFEFF/, "").replace(/\r\n/g, "\n").replace(/\r/g, "\n");
  const lines = cleaned.split("\n");
  const formatTime = (t) => {
    const m = String(t || "").trim().match(/^(\d+):(\d{2}):(\d{2})[.,](\d{1,3})$/);
    if (!m) return null;
    const h = m[1].padStart(2, "0");
    const ms = m[4].length === 2 ? `${m[4]}0` : m[4].padEnd(3, "0").slice(0, 3);
    return `${h}:${m[2]}:${m[3]}.${ms}`;
  };
  let out = "WEBVTT\n\n";
  let idx = 1;
  for (const line of lines) {
    if (!line.startsWith("Dialogue:")) continue;
    const rest = line.slice(9).trim();
    const parts = rest.split(",");
    if (parts.length < 10) continue;
    const start = formatTime(parts[1]);
    const end = formatTime(parts[2]);
    if (!start || !end) continue;
    const text = parts
      .slice(9)
      .join(",")
      .replace(/\{[^}]*\}/g, "")
      .replace(/\\N/g, "\n")
      .replace(/\\n/g, "\n")
      .replace(/\\h/g, " ")
      .trim();
    if (!text) continue;
    out += `${idx++}\n${start} --> ${end}\n${text}\n\n`;
  }
  return out;
}

function isZipBuffer(buf) {
  if (!buf || buf.byteLength < 4) return false;
  const b = buf instanceof Uint8Array ? buf : new Uint8Array(buf);
  return b[0] === 0x50 && b[1] === 0x4b && b[2] === 0x03 && b[3] === 0x04;
}

async function extractSubtitleFromZip(arrayBuffer, preferredEp = "") {
  const bytes = new Uint8Array(arrayBuffer);
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);

  // Locate End of Central Directory (0x06054b50)
  let eocdOffset = -1;
  const minOffset = Math.max(0, bytes.length - 65557);
  for (let i = bytes.length - 22; i >= minOffset; i--) {
    if (view.getUint32(i, true) === 0x06054b50) {
      eocdOffset = i;
      break;
    }
  }
  if (eocdOffset < 0) return null;

  const cdCount = view.getUint16(eocdOffset + 10, true);
  const cdOffset = view.getUint32(eocdOffset + 16, true);
  if (cdOffset >= bytes.length) return null;

  const entries = [];
  let cursor = cdOffset;
  const nameDecoder = new TextDecoder("utf-8", { fatal: false });
  for (let i = 0; i < cdCount && cursor + 46 <= bytes.length; i++) {
    if (view.getUint32(cursor, true) !== 0x02014b50) break;
    const method = view.getUint16(cursor + 10, true);
    const compressedSize = view.getUint32(cursor + 20, true);
    const uncompressedSize = view.getUint32(cursor + 24, true);
    const nameLen = view.getUint16(cursor + 28, true);
    const extraLen = view.getUint16(cursor + 30, true);
    const commentLen = view.getUint16(cursor + 32, true);
    const localHeaderOffset = view.getUint32(cursor + 42, true);
    const nameStart = cursor + 46;
    const nameEnd = nameStart + nameLen;
    if (nameEnd > bytes.length) break;
    const name = nameDecoder.decode(bytes.subarray(nameStart, nameEnd));
    cursor = nameEnd + extraLen + commentLen;

    const lower = name.toLowerCase();
    if (lower.startsWith("__macosx/") || name.endsWith("/")) continue;
    if (!/\.(srt|vtt|ass)$/.test(lower)) continue;
    if (method !== 0 && method !== 8) continue;
    entries.push({ name, lower, method, compressedSize, uncompressedSize, localHeaderOffset });
  }
  if (entries.length === 0) return null;

  const epNumMatch = String(preferredEp || "").match(/(\d{1,4})$/);
  const epNum = epNumMatch ? Number(epNumMatch[1]) : null;
  const scoreEntry = (entry) => {
    let score = 0;
    if (entry.lower.endsWith(".srt")) score += 3;
    else if (entry.lower.endsWith(".vtt")) score += 4;
    else if (entry.lower.endsWith(".ass")) score += 2;
    if (epNum !== null && Number.isFinite(epNum)) {
      const epStr = String(epNum);
      const epPad = epStr.padStart(2, "0");
      const reSE = new RegExp(`s\\d{1,2}\\s*e0*${epStr}(?:\\D|$)`, "i");
      const reE = new RegExp(`(?:^|\\D)(?:ep?|episode)\\s*0*${epStr}(?:\\D|$)`, "i");
      const reBare = new RegExp(`(?:^|[\\s._\\-])(?:${epPad}|${epStr})(?:[\\s._\\-]|\\.|$)`, "i");
      if (reSE.test(entry.name)) score += 100;
      else if (reE.test(entry.name)) score += 80;
      else if (reBare.test(entry.name)) score += 40;
    }
    if (/\b(?:ar|ara|arabic)\b/i.test(entry.name)) score += 10;
    return score * 1_000_000 + Math.min(entry.uncompressedSize, 999_999);
  };

  entries.sort((a, b) => scoreEntry(b) - scoreEntry(a));
  const chosen = entries[0];

  const lh = chosen.localHeaderOffset;
  if (lh + 30 > bytes.length || view.getUint32(lh, true) !== 0x04034b50) return null;
  const lhNameLen = view.getUint16(lh + 26, true);
  const lhExtraLen = view.getUint16(lh + 28, true);
  const dataStart = lh + 30 + lhNameLen + lhExtraLen;
  const dataEnd = dataStart + chosen.compressedSize;
  if (dataEnd > bytes.length) return null;

  const slice = bytes.subarray(dataStart, dataEnd);
  let rawOut;
  if (chosen.method === 0) {
    rawOut = slice;
  } else {
    const ds = new DecompressionStream("deflate-raw");
    const resp = new Response(new Response(slice).body.pipeThrough(ds));
    rawOut = new Uint8Array(await resp.arrayBuffer());
  }
  return {
    filename: chosen.name,
    text: decodeSubtitleBytes(rawOut),
    isAss: chosen.lower.endsWith(".ass"),
  };
}

function convertSrtToVtt(rawText) {
  const cleaned = String(rawText || "").replace(/^\uFEFF/, "").replace(/\r\n/g, "\n").replace(/\r/g, "\n");
  if (/^\s*WEBVTT\b/i.test(cleaned)) {
    return cleaned;
  }
  const converted = cleaned.replace(
    /(\d{2}:\d{2}:\d{2}),(\d{3})(\s*-->\s*\d{2}:\d{2}:\d{2}),(\d{3})/g,
    "$1.$2$3.$4",
  );
  return `WEBVTT\n\n${converted.trim()}\n`;
}

async function handleProxyRequest(request, url, env) {
  const cors = getCorsHeaders(env, request);
  const rawTarget = url.searchParams.get("url") || "";
  const targetParsed = isAllowedProxyTarget(rawTarget);
  if (!targetParsed) {
    return new Response(
      JSON.stringify({ error: "Invalid or disallowed proxy target URL." }),
      {
        status: 403,
        headers: {
          "Content-Type": "application/json; charset=utf-8",
          ...cors,
        },
      },
    );
  }

  const rawReferer = String(url.searchParams.get("referer") || "").trim();
  const safeReferer = rawReferer && isAllowedProxyTarget(rawReferer) ? rawReferer : "";
  const rawOrigin = String(url.searchParams.get("origin") || "").trim();
  let safeOrigin = "";
  if (rawOrigin && isAllowedProxyTarget(rawOrigin)) {
    try {
      safeOrigin = new URL(rawOrigin).origin;
    } catch {
      safeOrigin = "";
    }
  } else if (safeReferer) {
    try {
      safeOrigin = new URL(safeReferer).origin;
    } catch {
      safeOrigin = "";
    }
  }
  const customUa = String(url.searchParams.get("ua") || "").trim();
  const forceVtt = url.searchParams.get("vtt") === "1";
  const hlsHint = url.searchParams.get("hls") === "1";
  const isDownload = url.searchParams.get("download") === "1";
  const rawFilename = String(url.searchParams.get("filename") || "").trim();

  const upstreamHeaders = new Headers();
  upstreamHeaders.set("User-Agent", customUa || DEFAULT_PROXY_UA);
  upstreamHeaders.set("Accept", "*/*");
  upstreamHeaders.set("Accept-Language", "en-US,en;q=0.9");
  if (safeReferer) upstreamHeaders.set("Referer", safeReferer);
  if (safeOrigin) upstreamHeaders.set("Origin", safeOrigin);

  const rangeHeader = request.headers.get("Range");
  if (rangeHeader) {
    upstreamHeaders.set("Range", rangeHeader);
  }

  let upstream;
  try {
    upstream = await fetch(targetParsed.toString(), {
      method: request.method === "HEAD" ? "HEAD" : "GET",
      headers: upstreamHeaders,
      redirect: "follow",
    });
  } catch (err) {
    return new Response(
      JSON.stringify({ error: "Upstream fetch failed", detail: String(err?.message || err) }),
      {
        status: 502,
        headers: {
          "Content-Type": "application/json; charset=utf-8",
          ...cors,
        },
      },
    );
  }

  const finalUrl = upstream.url || targetParsed.toString();
  const finalParsed = isAllowedProxyTarget(finalUrl);
  if (!finalParsed) {
    return new Response(
      JSON.stringify({ error: "Upstream redirected to a disallowed host." }),
      {
        status: 403,
        headers: {
          "Content-Type": "application/json; charset=utf-8",
          ...cors,
        },
      },
    );
  }

  const contentType = String(upstream.headers.get("Content-Type") || "").toLowerCase();
  const contentLengthRaw = upstream.headers.get("Content-Length");
  const contentLength = contentLengthRaw ? Number(contentLengthRaw) : 0;
  const pathnameLower = finalParsed.pathname.toLowerCase();
  const targetPathLower = targetParsed.pathname.toLowerCase();
  const searchLower = `${finalParsed.search} ${targetParsed.search}`.toLowerCase();

  const explicitM3u8 =
    !isDownload &&
    request.method !== "HEAD" &&
    (hlsHint ||
      pathnameLower.endsWith(".m3u8") ||
      targetPathLower.endsWith(".m3u8") ||
      pathnameLower.endsWith(".m3u") ||
      targetPathLower.endsWith(".m3u") ||
      pathnameLower.includes("/playlist/") ||
      targetPathLower.includes("/playlist/") ||
      pathnameLower.includes("/hls/") ||
      targetPathLower.includes("/hls/") ||
      pathnameLower.endsWith("/master.txt") ||
      targetPathLower.endsWith("/master.txt") ||
      pathnameLower.endsWith("/index.txt") ||
      targetPathLower.endsWith("/index.txt") ||
      searchLower.includes("m3u8") ||
      contentType.includes("mpegurl") ||
      contentType.includes("x-mpegurl"));

  if (explicitM3u8) {
    const text = await upstream.text();
    if (text.includes("#EXTM3U")) {
      const workerOrigin = url.origin;
      const rewritten = rewriteM3u8Manifest(text, finalUrl, workerOrigin, safeReferer, safeOrigin, customUa);
      return new Response(rewritten, {
        status: upstream.status,
        headers: {
          "Content-Type": "application/vnd.apple.mpegurl; charset=utf-8",
          "Cache-Control": "no-store",
          ...cors,
        },
      });
    }
    return new Response(text, {
      status: upstream.status,
      headers: {
        "Content-Type": upstream.headers.get("Content-Type") || "text/plain; charset=utf-8",
        "Cache-Control": "no-store",
        ...cors,
      },
    });
  }

  const looksLikeSubtitle =
    !isDownload &&
    request.method !== "HEAD" &&
    (forceVtt ||
      pathnameLower.endsWith(".srt") ||
      pathnameLower.endsWith(".vtt") ||
      pathnameLower.endsWith(".ass") ||
      targetPathLower.endsWith(".srt") ||
      targetPathLower.endsWith(".vtt") ||
      targetPathLower.endsWith(".ass"));

  if (looksLikeSubtitle && upstream.ok) {
    const buf = await upstream.arrayBuffer();
    let subText = "";
    let isAss = pathnameLower.endsWith(".ass") || targetPathLower.endsWith(".ass");
    if (isZipBuffer(buf)) {
      const preferredEp = url.searchParams.get("ep") || "";
      const extracted = await extractSubtitleFromZip(buf, preferredEp);
      if (!extracted) {
        return new Response(
          JSON.stringify({ error: "No .srt/.vtt/.ass subtitle found inside ZIP archive." }),
          {
            status: 422,
            headers: {
              "Content-Type": "application/json; charset=utf-8",
              ...cors,
            },
          },
        );
      }
      subText = extracted.text;
      isAss = extracted.isAss;
    } else {
      subText = decodeSubtitleBytes(buf);
    }
    const vttText = isAss ? convertAssToVtt(subText) : convertSrtToVtt(subText);
    return new Response(vttText, {
      status: upstream.status,
      headers: {
        "Content-Type": "text/vtt; charset=utf-8",
        "Cache-Control": "public, max-age=3600",
        ...cors,
      },
    });
  }

  const outHeaders = new Headers();
  for (const h of ["Content-Type", "Content-Length", "Content-Range", "Accept-Ranges", "ETag", "Last-Modified"]) {
    const val = upstream.headers.get(h);
    if (val) outHeaders.set(h, val);
  }
  if (isDownload) {
    const { ascii, utf8 } = sanitizeDispositionFilename(rawFilename);
    outHeaders.set("Content-Disposition", `attachment; filename="${ascii}"; filename*=UTF-8''${utf8}`);
  }
  for (const [k, v] of Object.entries(cors)) {
    outHeaders.set(k, v);
  }

  // Sniff extensionless HLS manifests without buffering binary video streams in Worker memory.
  const isBinaryExt = /\.(ts|m4s|mp4|mkv|webm|m4a|mp3|aac|jpg|jpeg|png|webp|gif|zip|woff2?|ttf|otf|ico)$/.test(pathnameLower);
  const isMediaMime = contentType.startsWith("video/") || contentType.startsWith("audio/") || contentType.startsWith("image/");
  const canSniffM3u8 =
    !isDownload &&
    request.method !== "HEAD" &&
    upstream.ok &&
    upstream.body &&
    !isBinaryExt &&
    !isMediaMime &&
    (!contentLength || contentLength <= 2 * 1024 * 1024);

  if (canSniffM3u8) {
    const reader = upstream.body.getReader();
    const first = await reader.read();
    if (first.done || !first.value) {
      return new Response(null, { status: upstream.status, headers: outHeaders });
    }
    const firstChunk = first.value;
    const headText = new TextDecoder("utf-8", { fatal: false })
      .decode(firstChunk.subarray(0, Math.min(firstChunk.byteLength, 256)))
      .replace(/^\uFEFF/, "")
      .trimStart();

    if (headText.startsWith("#EXTM3U")) {
      const chunks = [firstChunk];
      let totalBytes = firstChunk.byteLength;
      const MAX_MANIFEST_BYTES = 4 * 1024 * 1024;
      while (totalBytes < MAX_MANIFEST_BYTES) {
        const next = await reader.read();
        if (next.done) break;
        if (next.value) {
          chunks.push(next.value);
          totalBytes += next.value.byteLength;
        }
      }
      const merged = new Uint8Array(totalBytes);
      let offset = 0;
      for (const c of chunks) {
        merged.set(c, offset);
        offset += c.byteLength;
      }
      const manifestText = new TextDecoder("utf-8", { fatal: false }).decode(merged);
      const rewritten = rewriteM3u8Manifest(manifestText, finalUrl, url.origin, safeReferer, safeOrigin, customUa);
      return new Response(rewritten, {
        status: upstream.status,
        headers: {
          "Content-Type": "application/vnd.apple.mpegurl; charset=utf-8",
          "Cache-Control": "no-store",
          ...cors,
        },
      });
    }

    const passthrough = new ReadableStream({
      start(controller) {
        controller.enqueue(firstChunk);
      },
      async pull(controller) {
        try {
          const next = await reader.read();
          if (next.done) {
            controller.close();
          } else if (next.value) {
            controller.enqueue(next.value);
          }
        } catch (err) {
          controller.error(err);
        }
      },
      cancel(reason) {
        return reader.cancel(reason);
      },
    });
    return new Response(passthrough, {
      status: upstream.status,
      headers: outHeaders,
    });
  }

  return new Response(request.method === "HEAD" ? null : upstream.body, {
    status: upstream.status,
    headers: outHeaders,
  });
}

async function handleSubdlSearch(request, url, env) {
  const apiKey = String(env?.SUBDL_API_KEY || "").trim();
  if (!apiKey) {
    return jsonResponse({ ok: true, configured: false, subtitles: [] }, 200, env);
  }
  const subdlUrl = new URL("https://api.subdl.com/api/v1/subtitles");
  subdlUrl.searchParams.set("api_key", apiKey);
  for (const key of ["imdb_id", "tmdb_id", "film_name", "type", "season_number", "episode_number", "languages", "subs_per_page"]) {
    const val = url.searchParams.get(key);
    if (val && val.trim()) {
      subdlUrl.searchParams.set(key, key === "languages" ? val.trim().toUpperCase() : val.trim());
    }
  }
  if (!subdlUrl.searchParams.has("languages")) {
    subdlUrl.searchParams.set("languages", "AR");
  }
  try {
    const upstream = await fetch(subdlUrl.toString(), {
      headers: { "User-Agent": DEFAULT_PROXY_UA, Accept: "application/json" },
    });
    const text = await upstream.text();
    return new Response(text, {
      status: upstream.status,
      headers: {
        "Content-Type": "application/json; charset=utf-8",
        "Cache-Control": "public, max-age=1800",
        ...getCorsHeaders(env, request),
      },
    });
  } catch (err) {
    return jsonResponse(
      { ok: false, configured: true, error: String(err?.message || err), subtitles: [] },
      502,
      env,
    );
  }
}

const NORMAL_WRITE_THROTTLE_SECS = 60;
const THIRTY_DAYS_SECS = 30 * 24 * 60 * 60;
const WATCH_INVITE_TTL_SECS = 2 * 60 * 60;
const MAX_WATCH_INVITE_RECEIVERS = 10;
const MAX_RECS_PER_RECEIVER = 50;
const MAX_REC_NOTE_CHARS = 80;
const MAX_FAILED_LOGIN_ATTEMPTS = 5;
const LOGIN_LOCKOUT_SECS = 5 * 60;
const RAW_PIN_HASH_RE = /^[a-f0-9]{64}$/;
const SALTED_PIN_HASH_RE = /^s2\$([a-f0-9]{32})\$([a-f0-9]{64})$/;
const VALID_MEDIA_TYPES = new Set(["anime", "series", "movie"]);
const initializedDbs = new WeakSet();

class BootstrapSecretError extends Error {
  constructor(message) {
    super(message);
    this.name = "BootstrapSecretError";
  }
}

function jsonResponse(data, status = 200, env = null) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      ...getCorsHeaders(env),
    },
  });
}

function normalizeDigits(raw) {
  const s = String(raw ?? "").trim();
  let out = "";
  for (const ch of s) {
    const code = ch.codePointAt(0);
    if (code >= 0x0660 && code <= 0x0669) {
      out += String.fromCharCode(48 + (code - 0x0660));
    } else if (code >= 0x06f0 && code <= 0x06f9) {
      out += String.fromCharCode(48 + (code - 0x06f0));
    } else if (code >= 0xff10 && code <= 0xff19) {
      out += String.fromCharCode(48 + (code - 0xff10));
    } else {
      out += ch;
    }
  }
  return out;
}

function normalizeUsername(raw) {
  return String(raw ?? "").trim().toLowerCase();
}

function normalizeHash(raw) {
  return String(raw ?? "").trim().toLowerCase();
}

function constantTimeEqual(a, b) {
  const sa = String(a ?? "");
  const sb = String(b ?? "");
  if (sa.length === 0 || sa.length !== sb.length) return false;
  let diff = 0;
  for (let i = 0; i < sa.length; i++) {
    diff |= sa.charCodeAt(i) ^ sb.charCodeAt(i);
  }
  return diff === 0;
}

function getEnvAdminUsernames(env) {
  const raw = String(env?.ADMIN_USERNAMES ?? "").trim();
  if (!raw) return null;
  const set = new Set(
    raw
      .split(",")
      .map((s) => normalizeUsername(s))
      .filter(Boolean),
  );
  return set.size > 0 ? set : null;
}

function isAdminUser(user, env) {
  if (!user) return false;
  const uid = normalizeUsername(user.id);
  if (!uid) return false;
  const defaultAdminId = normalizeUsername(env?.ADMIN_USER_ID || "keera") || "keera";
  if (uid === "keera" || uid === defaultAdminId) return true;
  const envAdmins = getEnvAdminUsernames(env);
  if (envAdmins && envAdmins.has(uid)) return true;
  return false;
}

async function sha256Hex(text) {
  const buf = await crypto.subtle.digest(
    "SHA-256",
    new TextEncoder().encode(text),
  );
  return Array.from(new Uint8Array(buf))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

function isRawClientPinHash(raw) {
  return RAW_PIN_HASH_RE.test(normalizeHash(raw));
}

function isSaltedPinHash(raw) {
  return SALTED_PIN_HASH_RE.test(normalizeHash(raw));
}

function randomHex(byteCount = 16) {
  const bytes = new Uint8Array(byteCount);
  crypto.getRandomValues(bytes);
  return Array.from(bytes)
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

async function hashClientPinForStorage(clientHash) {
  const norm = normalizeHash(clientHash);
  if (!RAW_PIN_HASH_RE.test(norm)) {
    throw new Error("Invalid client PIN hash format");
  }
  const salt = randomHex(16);
  const digest = await sha256Hex(`ani-gui-s2:${salt}:${norm}`);
  return `s2$${salt}$${digest}`;
}

async function verifyClientHashAgainstStored(storedRaw, candidateHashRaw) {
  const stored = normalizeHash(storedRaw);
  const candidate = normalizeHash(candidateHashRaw);
  if (!stored || !candidate) {
    return { valid: false, needsUpgrade: false, matchedClientHash: null };
  }
  const saltedMatch = stored.match(SALTED_PIN_HASH_RE);
  if (saltedMatch) {
    if (!RAW_PIN_HASH_RE.test(candidate)) {
      return { valid: false, needsUpgrade: false, matchedClientHash: null };
    }
    const [, salt, digest] = saltedMatch;
    const expected = await sha256Hex(`ani-gui-s2:${salt}:${candidate}`);
    const valid = constantTimeEqual(expected, digest);
    return {
      valid,
      needsUpgrade: false,
      matchedClientHash: valid ? candidate : null,
    };
  }
  if (RAW_PIN_HASH_RE.test(stored) && RAW_PIN_HASH_RE.test(candidate)) {
    const valid = constantTimeEqual(stored, candidate);
    return {
      valid,
      needsUpgrade: valid,
      matchedClientHash: valid ? candidate : null,
    };
  }
  return { valid: false, needsUpgrade: false, matchedClientHash: null };
}

async function verifyPinAgainstUser(user, rawPin) {
  const storedHash = normalizeHash(user?.pin_hash);
  if (!storedHash) {
    return { valid: false, needsUpgrade: false, matchedClientHash: null };
  }
  const pin = normalizeDigits(rawPin);
  if (!/^[0-9]{4}$/.test(pin)) {
    return { valid: false, needsUpgrade: false, matchedClientHash: null };
  }
  const uidVariants = Array.from(
    new Set([
      String(user.id ?? ""),
      normalizeUsername(user.id),
      String(user.id ?? "").trim(),
    ].filter(Boolean)),
  );
  for (const uid of uidVariants) {
    const clientHash = await sha256Hex(`ani-gui-pin-v1:${uid}:${pin}`);
    const check = await verifyClientHashAgainstStored(storedHash, clientHash);
    if (check.valid) {
      return check;
    }
  }
  return { valid: false, needsUpgrade: false, matchedClientHash: null };
}

async function ensureD1Tables(db) {
  if (initializedDbs.has(db)) return;
  await db.batch([
    db.prepare(
      `CREATE TABLE IF NOT EXISTS accounts (
        id TEXT PRIMARY KEY,
        name TEXT NOT NULL,
        is_admin INTEGER NOT NULL DEFAULT 0,
        pin_hash TEXT NOT NULL,
        using_default_pin INTEGER NOT NULL DEFAULT 0,
        avatar TEXT,
        updated_at INTEGER NOT NULL DEFAULT 0,
        token_version INTEGER NOT NULL DEFAULT 1
      )`,
    ),
    db.prepare(
      `CREATE TABLE IF NOT EXISTS login_attempts (
        account_key TEXT PRIMARY KEY,
        failed_count INTEGER NOT NULL DEFAULT 0,
        locked_until INTEGER NOT NULL DEFAULT 0,
        updated_at INTEGER NOT NULL DEFAULT 0
      )`,
    ),
    db.prepare(
      `CREATE TABLE IF NOT EXISTS states (
        profile_id TEXT PRIMARY KEY,
        data TEXT NOT NULL,
        rev INTEGER NOT NULL DEFAULT 0,
        schema_version INTEGER NOT NULL DEFAULT 2,
        updated_at INTEGER NOT NULL DEFAULT 0
      )`,
    ),
    db.prepare(
      `CREATE TABLE IF NOT EXISTS friendships (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        requester_id TEXT NOT NULL,
        addressee_id TEXT NOT NULL,
        status TEXT NOT NULL CHECK(status IN ('pending', 'accepted')),
        created_at INTEGER NOT NULL,
        updated_at INTEGER NOT NULL,
        UNIQUE(requester_id, addressee_id)
      )`,
    ),
    db.prepare(
      `CREATE INDEX IF NOT EXISTS idx_friendships_addressee_status
       ON friendships (addressee_id, status)`,
    ),
    db.prepare(
      `CREATE INDEX IF NOT EXISTS idx_friendships_requester_status
       ON friendships (requester_id, status)`,
    ),
    db.prepare(
      `CREATE TABLE IF NOT EXISTS recommendations (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        sender_id TEXT NOT NULL,
        receiver_id TEXT NOT NULL,
        media_id TEXT NOT NULL,
        media_type TEXT NOT NULL CHECK(media_type IN ('anime', 'series', 'movie')),
        title TEXT NOT NULL,
        poster_url TEXT,
        note TEXT,
        is_read INTEGER NOT NULL DEFAULT 0,
        created_at INTEGER NOT NULL,
        UNIQUE(sender_id, receiver_id, media_id, media_type)
      )`,
    ),
    db.prepare(
      `CREATE INDEX IF NOT EXISTS idx_recommendations_receiver_read_created
       ON recommendations (receiver_id, is_read, created_at DESC)`,
    ),
    db.prepare(
      `CREATE TABLE IF NOT EXISTS broadcasts (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        title TEXT NOT NULL,
        body TEXT NOT NULL,
        action_label TEXT,
        action_url TEXT,
        is_active INTEGER NOT NULL DEFAULT 1,
        created_at INTEGER NOT NULL
      )`,
    ),
    db.prepare(
      `CREATE INDEX IF NOT EXISTS idx_broadcasts_active_created
       ON broadcasts (is_active, created_at DESC)`,
    ),
    db.prepare(
      `CREATE TABLE IF NOT EXISTS watch_invites (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        room_id TEXT NOT NULL,
        sender_id TEXT NOT NULL,
        receiver_id TEXT NOT NULL,
        media_id TEXT NOT NULL,
        media_type TEXT NOT NULL CHECK(media_type IN ('anime', 'series', 'movie')),
        title TEXT NOT NULL,
        episode_label TEXT,
        episode_number INTEGER,
        source_id TEXT,
        poster_url TEXT,
        created_at INTEGER NOT NULL,
        expires_at INTEGER NOT NULL,
        UNIQUE(room_id, receiver_id)
      )`,
    ),
    db.prepare(
      `CREATE INDEX IF NOT EXISTS idx_watch_invites_receiver_expires
       ON watch_invites (receiver_id, expires_at DESC)`,
    ),
    db.prepare(
      `CREATE TABLE IF NOT EXISTS server_meta (
        key TEXT PRIMARY KEY,
        value TEXT NOT NULL
      )`,
    ),
  ]);
  try {
    await db
      .prepare("ALTER TABLE accounts ADD COLUMN token_version INTEGER NOT NULL DEFAULT 1")
      .run();
  } catch {
    // Column already exists on upgraded databases.
  }
  initializedDbs.add(db);
}

function tooManyAttemptsResponse(retryAfterSec, env = null) {
  return jsonResponse(
    {
      error: "Too many failed attempts. Please try again in 5 minutes.",
      code: "TOO_MANY_ATTEMPTS",
      retry_after_sec: Math.max(1, Number(retryAfterSec || LOGIN_LOCKOUT_SECS)),
    },
    429,
    env,
  );
}

function authErrorResponse(auth, env = null) {
  if (auth.errorStatus === 429) {
    return tooManyAttemptsResponse(auth.retryAfterSec, env);
  }
  return jsonResponse(
    { error: auth.errorMessage, code: auth.errorCode },
    auth.errorStatus,
    env,
  );
}

async function getAccountsRev(env) {
  if (env.DB) {
    await ensureD1Tables(env.DB);
    const row = await env.DB.prepare(
      "SELECT value FROM server_meta WHERE key = 'accounts_rev' LIMIT 1",
    ).first();
    const parsed = Number(row?.value ?? 1);
    return Number.isFinite(parsed) && parsed >= 1 ? Math.trunc(parsed) : 1;
  }
  const raw = await env.ANI_SYNC.get("accounts_rev");
  const parsed = Number(raw ?? 1);
  return Number.isFinite(parsed) && parsed >= 1 ? Math.trunc(parsed) : 1;
}

async function bumpAccountsRev(env) {
  const next = (await getAccountsRev(env)) + 1;
  if (env.DB) {
    await ensureD1Tables(env.DB);
    await env.DB.prepare(
      `INSERT INTO server_meta (key, value)
       VALUES ('accounts_rev', ?)
       ON CONFLICT(key) DO UPDATE SET value = excluded.value`,
    )
      .bind(String(next))
      .run();
  } else {
    await env.ANI_SYNC.put("accounts_rev", String(next));
  }
  return next;
}

async function getLoginAttemptRecord(env, accountKey) {
  const key = normalizeUsername(accountKey);
  if (!key) return null;
  if (env.DB) {
    await ensureD1Tables(env.DB);
    const row = await env.DB.prepare(
      `SELECT account_key, failed_count, locked_until, updated_at
       FROM login_attempts
       WHERE account_key = ?
       LIMIT 1`,
    )
      .bind(key)
      .first();
    if (!row) return null;
    return {
      account_key: String(row.account_key),
      failed_count: Number(row.failed_count || 0),
      locked_until: Number(row.locked_until || 0),
      updated_at: Number(row.updated_at || 0),
    };
  }
  const stored = await env.ANI_SYNC.get(`login_attempts:${key}`, "json");
  if (!stored || typeof stored !== "object") return null;
  return {
    account_key: key,
    failed_count: Number(stored.failed_count || 0),
    locked_until: Number(stored.locked_until || 0),
    updated_at: Number(stored.updated_at || 0),
  };
}

async function recordFailedLoginAttempt(env, accountKey, existingRecord, nowSec) {
  const key = normalizeUsername(accountKey);
  if (!key) {
    return { failedCount: 0, lockedUntil: 0, locked: false };
  }
  const prevExpired =
    existingRecord && existingRecord.locked_until > 0 && existingRecord.locked_until <= nowSec;
  const prevCount = existingRecord && !prevExpired ? Number(existingRecord.failed_count || 0) : 0;
  const nextCount = prevCount + 1;
  const lockedUntil = nextCount >= MAX_FAILED_LOGIN_ATTEMPTS ? nowSec + LOGIN_LOCKOUT_SECS : 0;

  if (env.DB) {
    await ensureD1Tables(env.DB);
    await env.DB.prepare(
      `INSERT INTO login_attempts (account_key, failed_count, locked_until, updated_at)
       VALUES (?, ?, ?, ?)
       ON CONFLICT(account_key) DO UPDATE SET
         failed_count = excluded.failed_count,
         locked_until = excluded.locked_until,
         updated_at = excluded.updated_at`,
    )
      .bind(key, nextCount, lockedUntil, nowSec)
      .run();
  } else {
    await env.ANI_SYNC.put(
      `login_attempts:${key}`,
      JSON.stringify({
        account_key: key,
        failed_count: nextCount,
        locked_until: lockedUntil,
        updated_at: nowSec,
      }),
    );
  }
  return {
    failedCount: nextCount,
    lockedUntil,
    locked: lockedUntil > nowSec,
  };
}

async function clearLoginAttempts(env, accountKey) {
  const key = normalizeUsername(accountKey);
  if (!key) return;
  if (env.DB) {
    await ensureD1Tables(env.DB);
    await env.DB.prepare("DELETE FROM login_attempts WHERE account_key = ?")
      .bind(key)
      .run();
  } else {
    await env.ANI_SYNC.delete(`login_attempts:${key}`);
  }
}

async function defaultSeedAccounts(env) {
  const adminId = normalizeUsername(env.ADMIN_USER_ID || "keera") || "keera";
  const adminName = String(env.ADMIN_USER_NAME || "Keera").trim() || "Keera";
  const secretHash = normalizeHash(env.ADMIN_BOOTSTRAP_PIN_HASH || "");
  const secretPin = normalizeDigits(env.ADMIN_BOOTSTRAP_PIN || "");

  let pinHash = "";
  if (isSaltedPinHash(secretHash)) {
    pinHash = secretHash;
  } else if (isRawClientPinHash(secretHash)) {
    pinHash = await hashClientPinForStorage(secretHash);
  } else if (secretPin.length >= 4) {
    const clientHash = await sha256Hex(`ani-gui-pin-v1:${adminId}:${secretPin}`);
    pinHash = await hashClientPinForStorage(clientHash);
  } else {
    throw new BootstrapSecretError(
      "Server not bootstrapped: set ADMIN_BOOTSTRAP_PIN (or ADMIN_BOOTSTRAP_PIN_HASH) as a Cloudflare Worker Secret.",
    );
  }

  return [
    {
      id: adminId,
      name: adminName,
      is_admin: true,
      pin_hash: pinHash,
      using_default_pin: false,
      avatar: null,
      updated_at: Math.floor(Date.now() / 1000),
      token_version: 1,
    },
  ];
}

function mapAccountRow(r) {
  return {
    id: String(r.id),
    name: String(r.name || r.id),
    is_admin: Boolean(r.is_admin),
    pin_hash: normalizeHash(r.pin_hash || ""),
    using_default_pin: Boolean(r.using_default_pin),
    avatar: typeof r.avatar === "string" && r.avatar ? r.avatar : null,
    updated_at: Number(r.updated_at || 0),
    token_version: Number(r.token_version || 1),
  };
}

function toPublicProfile(user, env) {
  return {
    id: user.id,
    name: user.name,
    is_admin: isAdminUser(user, env),
    using_default_pin: Boolean(user.using_default_pin),
    avatar: typeof user.avatar === "string" && user.avatar ? user.avatar : null,
    updated_at: Number(user.updated_at || 0),
  };
}

async function persistSeedAccounts(env, accounts) {
  if (env.DB) {
    await ensureD1Tables(env.DB);
    for (const u of accounts) {
      await env.DB.prepare(
        `INSERT OR IGNORE INTO accounts (id, name, is_admin, pin_hash, using_default_pin, avatar, updated_at, token_version)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
      )
        .bind(
          String(u.id),
          String(u.name || u.id),
          u.is_admin ? 1 : 0,
          normalizeHash(u.pin_hash || ""),
          u.using_default_pin ? 1 : 0,
          typeof u.avatar === "string" && u.avatar ? u.avatar : null,
          Number(u.updated_at || 0),
          Number(u.token_version || 1),
        )
        .run();
    }
    const res = await env.DB.prepare(
      "SELECT id, name, is_admin, pin_hash, using_default_pin, avatar, updated_at, token_version FROM accounts",
    ).all();
    const rows = Array.isArray(res?.results) ? res.results : [];
    if (rows.length > 0) {
      return rows.map(mapAccountRow);
    }
    return accounts;
  }

  await env.ANI_SYNC.put("accounts", JSON.stringify(accounts));
  return accounts;
}

async function loadAccounts(env) {
  if (env.DB) {
    await ensureD1Tables(env.DB);
    const res = await env.DB.prepare(
      "SELECT id, name, is_admin, pin_hash, using_default_pin, avatar, updated_at, token_version FROM accounts",
    ).all();
    const rows = Array.isArray(res?.results) ? res.results : [];
    if (rows.length > 0) {
      return {
        accounts: rows.map(mapAccountRow),
        seeded: false,
      };
    }
    const seededAccounts = await defaultSeedAccounts(env);
    const persisted = await persistSeedAccounts(env, seededAccounts);
    return { accounts: persisted, seeded: false };
  }

  const stored = await env.ANI_SYNC.get("accounts", "json");
  if (Array.isArray(stored) && stored.length > 0) {
    return {
      accounts: stored.map(mapAccountRow),
      seeded: false,
    };
  }
  const seededAccounts = await defaultSeedAccounts(env);
  const persisted = await persistSeedAccounts(env, seededAccounts);
  return { accounts: persisted, seeded: false };
}

async function findAccountByUsername(env, rawUsername) {
  const needle = normalizeUsername(rawUsername);
  if (!needle) return null;
  if (env.DB) {
    await ensureD1Tables(env.DB);
    const row = await env.DB.prepare(
      `SELECT id, name, is_admin, pin_hash, using_default_pin, avatar, updated_at, token_version
       FROM accounts
       WHERE LOWER(TRIM(id)) = ? OR LOWER(TRIM(name)) = ?
       LIMIT 1`,
    )
      .bind(needle, needle)
      .first();
    if (row) return mapAccountRow(row);
    // Ensure bootstrap admin exists if accounts table was empty
    const { accounts } = await loadAccounts(env);
    return (
      accounts.find(
        (u) =>
          normalizeUsername(u.id) === needle ||
          normalizeUsername(u.name) === needle,
      ) || null
    );
  }

  const { accounts } = await loadAccounts(env);
  return (
    accounts.find(
      (u) =>
        normalizeUsername(u.id) === needle ||
        normalizeUsername(u.name) === needle,
    ) || null
  );
}

function extractTimestampMap(obj) {
  if (!obj || typeof obj !== "object" || Array.isArray(obj)) return {};
  const out = {};
  for (const [k, v] of Object.entries(obj)) {
    const num = Number(v || 0);
    if (Number.isFinite(num) && num > 0) {
      out[String(k)] = num;
    }
  }
  return out;
}

function extractCwHiddenTimestamps(raw) {
  let parsed = raw;
  if (typeof raw === "string") {
    const trimmed = raw.trim();
    if (!trimmed) return {};
    try {
      parsed = JSON.parse(trimmed);
    } catch {
      return {};
    }
  }
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) return {};
  const out = {};
  for (const [k, entry] of Object.entries(parsed)) {
    if (!entry || typeof entry !== "object") continue;
    const hiddenAt = Number(entry.hidden_at || 0);
    const histTs = Number(entry.history_timestamp || 0);
    const effective = Math.max(
      Number.isFinite(hiddenAt) ? hiddenAt : 0,
      Number.isFinite(histTs) ? histTs : 0,
    );
    if (effective > 0) {
      out[String(k)] = effective;
    }
  }
  return out;
}

function extractLibraryTombstones(rawLibraryJson) {
  let parsed = rawLibraryJson;
  if (typeof rawLibraryJson === "string") {
    const trimmed = rawLibraryJson.trim();
    if (!trimmed) return {};
    try {
      parsed = JSON.parse(trimmed);
    } catch {
      return {};
    }
  }
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) return {};
  const out = {};
  for (const [k, v] of Object.entries(extractTimestampMap(parsed.status_tombstones))) {
    out[`st:${k}`] = v;
  }
  for (const [k, v] of Object.entries(extractTimestampMap(parsed.deleted_list_ids))) {
    out[`dl:${k}`] = v;
  }
  for (const [k, v] of Object.entries(extractTimestampMap(parsed.deleted_collection_ids))) {
    out[`dc:${k}`] = v;
  }
  if (
    parsed.collection_removals &&
    typeof parsed.collection_removals === "object" &&
    !Array.isArray(parsed.collection_removals)
  ) {
    for (const [cid, inner] of Object.entries(parsed.collection_removals)) {
      for (const [al, v] of Object.entries(extractTimestampMap(inner))) {
        out[`cr:${cid}:${al}`] = v;
      }
    }
  }
  if (Array.isArray(parsed.status_lists)) {
    for (const rawList of parsed.status_lists) {
      if (!rawList || typeof rawList !== "object" || Array.isArray(rawList)) continue;
      const id = String(rawList.id ?? "").trim();
      const ts = Number(rawList.privacy_updated_at || 0);
      if (id && Number.isFinite(ts) && ts > 0) {
        out[`pv:l:${id}`] = ts;
      }
    }
  }
  if (Array.isArray(parsed.collections)) {
    for (const rawCol of parsed.collections) {
      if (!rawCol || typeof rawCol !== "object" || Array.isArray(rawCol)) continue;
      const id = String(rawCol.id ?? "").trim();
      const ts = Number(rawCol.privacy_updated_at || 0);
      if (id && Number.isFinite(ts) && ts > 0) {
        out[`pv:c:${id}`] = ts;
      }
    }
  }
  const lockTs = Number(parsed.profile_locked_updated_at || 0);
  if (Number.isFinite(lockTs) && lockTs > 0) {
    out["pv:profile_locked"] = lockTs;
  }
  return out;
}

const SEASON_EP_TOKEN_RE = /^(?:s(\d{1,3})\s*e(\d{1,4})|(\d{1,3})x(\d{1,4}))$/i;

function normalizeWatchedMediaId(raw) {
  const trimmed = String(raw ?? "").trim();
  const noPrefix = trimmed.replace(/^al:/, "");
  return noPrefix.split("::")[0].split(":")[0].trim();
}

function normalizeWatchedEpisodeToken(raw) {
  const ascii = normalizeDigits(raw).trim();
  if (!ascii) return "";
  const m = ascii.match(SEASON_EP_TOKEN_RE);
  if (m) {
    const s = Number(m[1] ?? m[3]);
    const e = Number(m[2] ?? m[4]);
    if (Number.isFinite(s) && Number.isFinite(e)) {
      return `S${String(s).padStart(2, "0")}E${String(e).padStart(2, "0")}`;
    }
  }
  return ascii;
}

function normalizeWatchedEpisodeKey(raw) {
  const s = String(raw ?? "");
  const idx = s.indexOf("::");
  if (idx <= 0) return "";
  const cleanId = normalizeWatchedMediaId(s.slice(0, idx));
  const cleanEp = normalizeWatchedEpisodeToken(s.slice(idx + 2));
  if (!cleanId || !cleanEp) return "";
  return `${cleanId}::${cleanEp}`;
}

function shouldPreferWatchedEntry(candidate, current) {
  if (!current) return true;
  if (candidate.updatedAt > current.updatedAt) return true;
  if (candidate.updatedAt < current.updatedAt) return false;
  // Tie on updatedAt: watched: false wins to prevent same-second resurrection
  if (!candidate.watched && current.watched) return true;
  if (candidate.watched && !current.watched) return false;
  // Both watched with equal updatedAt: explicit (non-auto_cascaded) wins
  if (candidate.watched && current.watched) {
    if (!candidate.auto_cascaded && current.auto_cascaded) return true;
  }
  return false;
}

function parseWatchedEntryObj(rawEntry) {
  if (!rawEntry || typeof rawEntry !== "object" || Array.isArray(rawEntry)) return null;
  const watched = typeof rawEntry.watched === "boolean" ? rawEntry.watched : true;
  const tsCandidate =
    rawEntry.updatedAt ??
    rawEntry.updated_at ??
    rawEntry.completed_at ??
    rawEntry.watched_at ??
    0;
  const parsedTs = Number(tsCandidate);
  const updatedAt = Number.isFinite(parsedTs) && parsedTs > 0 ? Math.floor(parsedTs) : 0;
  const autoCascaded = watched && Boolean(rawEntry.auto_cascaded);
  const out = { watched, updatedAt };
  if (autoCascaded) {
    out.auto_cascaded = true;
  }
  return out;
}

function extractCanonicalWatchedEpisodes(state) {
  const out = {};
  if (!state || typeof state !== "object" || Array.isArray(state)) return out;

  const consider = (rawKey, entry) => {
    if (!entry) return;
    const nk = normalizeWatchedEpisodeKey(rawKey);
    if (!nk) return;
    if (shouldPreferWatchedEntry(entry, out[nk])) {
      out[nk] = entry;
    }
  };

  // 1. Legacy watched_episodes_json (string or object)
  let legacyJson = state.watched_episodes_json;
  if (typeof legacyJson === "string") {
    const trimmed = legacyJson.trim();
    if (trimmed) {
      try {
        legacyJson = JSON.parse(trimmed);
      } catch {
        legacyJson = null;
      }
    } else {
      legacyJson = null;
    }
  }
  if (legacyJson && typeof legacyJson === "object" && !Array.isArray(legacyJson)) {
    for (const [k, v] of Object.entries(legacyJson)) {
      consider(k, parseWatchedEntryObj(v));
    }
  }

  // 2. Legacy watched_episode_tombstones
  const legacyTombs = extractTimestampMap(state.watched_episode_tombstones);
  for (const [k, ts] of Object.entries(legacyTombs)) {
    consider(k, { watched: false, updatedAt: Math.floor(ts) });
  }

  // 3. Canonical watchedEpisodes / watched_episodes
  for (const field of [state.watched_episodes, state.watchedEpisodes]) {
    if (field && typeof field === "object" && !Array.isArray(field)) {
      for (const [k, v] of Object.entries(field)) {
        consider(k, parseWatchedEntryObj(v));
      }
    }
  }

  return out;
}

function mergeCanonicalWatchedEpisodes(existingMap, incomingMap) {
  const merged = {};
  for (const [k, v] of Object.entries(existingMap || {})) {
    const nk = normalizeWatchedEpisodeKey(k);
    if (!nk) continue;
    if (shouldPreferWatchedEntry(v, merged[nk])) {
      merged[nk] = v;
    }
  }
  for (const [k, v] of Object.entries(incomingMap || {})) {
    const nk = normalizeWatchedEpisodeKey(k);
    if (!nk) continue;
    if (shouldPreferWatchedEntry(v, merged[nk])) {
      merged[nk] = v;
    }
  }
  return merged;
}

function hasAnyWatchedField(state) {
  if (!state || typeof state !== "object") return false;
  return (
    state.watchedEpisodes !== undefined ||
    state.watched_episodes !== undefined ||
    state.watched_episodes_json !== undefined ||
    state.watched_episode_tombstones !== undefined
  );
}

function applyCanonicalWatchedToState(targetState, mergedMap, hadAnyField) {
  if (!targetState || typeof targetState !== "object") return targetState;
  const keys = Object.keys(mergedMap || {}).sort();
  if (keys.length > 0) {
    const canonicalObj = {};
    const activeLegacy = {};
    const tombstones = {};
    for (const k of keys) {
      const entry = mergedMap[k];
      const canonicalEntry = {
        watched: Boolean(entry.watched),
        updatedAt: Number(entry.updatedAt || 0),
      };
      if (canonicalEntry.watched && entry.auto_cascaded) {
        canonicalEntry.auto_cascaded = true;
      }
      canonicalObj[k] = canonicalEntry;
      if (canonicalEntry.watched) {
        activeLegacy[k] = {
          completed_at: canonicalEntry.updatedAt,
          auto_cascaded: Boolean(canonicalEntry.auto_cascaded),
        };
      } else if (canonicalEntry.updatedAt > 0) {
        tombstones[k] = canonicalEntry.updatedAt;
      }
    }
    targetState.watchedEpisodes = canonicalObj;
    targetState.watched_episodes_json = JSON.stringify(activeLegacy);
    targetState.watched_episode_tombstones = tombstones;
  } else if (hadAnyField) {
    targetState.watchedEpisodes = {};
    targetState.watched_episodes_json = null;
    targetState.watched_episode_tombstones = {};
  }
  return targetState;
}

function extractWatchedUnwatchTimestamps(state) {
  const canonical = extractCanonicalWatchedEpisodes(state);
  const out = {};
  for (const [k, entry] of Object.entries(canonical)) {
    if (!entry.watched && entry.updatedAt > 0) {
      out[k] = entry.updatedAt;
    }
  }
  return out;
}

function enrichStateForResponse(state) {
  if (!state || typeof state !== "object") return state;
  if (!hasAnyWatchedField(state)) return state;
  const copy = { ...state };
  const canonical = extractCanonicalWatchedEpisodes(state);
  return applyCanonicalWatchedToState(copy, canonical, true);
}

function isPlanToWatchStatusList(rawList) {
  if (!rawList || typeof rawList !== "object" || Array.isArray(rawList)) return false;
  const idNorm = String(rawList.id ?? "").trim().toLowerCase();
  const nameNorm = String(rawList.name ?? "").trim().toLowerCase();
  return (
    [
      "plan_to_watch",
      "planning",
      "ptw",
      "planned",
      "plan-to-watch",
      "plantowatch",
      "want_to_watch",
      "want-to-watch",
      "wanttowatch",
    ].includes(idNorm) ||
    [
      "plan to watch",
      "planning",
      "ptw",
      "planned",
      "أنوي مشاهدته",
      "أنوي مشاهدتها",
      "سأشاهدها",
      "سأشاهده",
      "أريد مشاهدته",
      "للمشاهدة لاحقاً",
      "قائمة الانتظار",
    ].includes(nameNorm) ||
    nameNorm.includes("plan to watch") ||
    nameNorm.includes("أنوي مشاهد") ||
    nameNorm.includes("سأشاهد")
  );
}

function isProfileLockedFromState(state) {
  if (!state || typeof state !== "object") return false;
  if (state.profile_locked === true) return true;
  let parsed = state.library_json;
  if (typeof parsed === "string") {
    const trimmed = parsed.trim();
    if (!trimmed) return false;
    try {
      parsed = JSON.parse(trimmed);
    } catch {
      return false;
    }
  }
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) return false;
  return Boolean(parsed.profile_locked === true || parsed.privacy?.profileLocked === true);
}

function addNormalizedIdVariants(targetSet, rawId) {
  const s = String(rawId ?? "").trim();
  if (!s) return;
  targetSet.add(s);
  const stripped = s.replace(/^al:/, "").trim();
  if (stripped) {
    targetSet.add(stripped);
    const base = stripped.split("::")[0].trim();
    if (base) targetSet.add(base);
  }
}

function extractExcludedFriendHistoryIds(rawLibraryJson) {
  let parsed = rawLibraryJson;
  if (typeof rawLibraryJson === "string") {
    const trimmed = rawLibraryJson.trim();
    if (!trimmed) return new Set();
    try {
      parsed = JSON.parse(trimmed);
    } catch {
      return new Set();
    }
  }
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) return new Set();

  const ptwIds = new Set();
  const hiddenIds = new Set();
  const visibleNonPtwIds = new Set();

  if (Array.isArray(parsed.status_lists)) {
    for (const rawList of parsed.status_lists) {
      if (!rawList || typeof rawList !== "object" || Array.isArray(rawList)) continue;
      if (!Array.isArray(rawList.items)) continue;
      const isPtw = isPlanToWatchStatusList(rawList);
      const isHidden = rawList.visible_to_friends === false;
      for (const rawItem of rawList.items) {
        if (isPtw) {
          addNormalizedIdVariants(ptwIds, rawItem);
        } else if (isHidden) {
          addNormalizedIdVariants(hiddenIds, rawItem);
        } else {
          addNormalizedIdVariants(visibleNonPtwIds, rawItem);
        }
      }
    }
  }

  if (Array.isArray(parsed.collections)) {
    for (const rawCol of parsed.collections) {
      if (!rawCol || typeof rawCol !== "object" || Array.isArray(rawCol)) continue;
      if (rawCol.visible_to_friends !== false || !Array.isArray(rawCol.items)) continue;
      for (const rawItem of rawCol.items) {
        addNormalizedIdVariants(hiddenIds, rawItem);
      }
    }
  }

  const out = new Set(ptwIds);
  for (const id of hiddenIds) {
    if (!visibleNonPtwIds.has(id)) {
      out.add(id);
    }
  }
  return out;
}

function sanitizeFriendLibrary(rawLibraryJson, historyEntries = []) {
  let parsed = rawLibraryJson;
  if (typeof rawLibraryJson === "string") {
    const trimmed = rawLibraryJson.trim();
    if (!trimmed) {
      parsed = {};
    } else {
      try {
        parsed = JSON.parse(trimmed);
      } catch {
        parsed = {};
      }
    }
  }
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
    parsed = {};
  }

  const defaultLists = [
    { id: "watching", name: "Watching", is_default: true },
    { id: "completed", name: "Completed", is_default: true },
    { id: "plan_to_watch", name: "Plan to Watch", is_default: true },
  ];
  const defaultIds = new Set(defaultLists.map((d) => d.id));

  const statusLists = [];
  const seenListIds = new Set();
  const hiddenListIds = new Set();
  const privateCandidateIds = new Set();
  if (Array.isArray(parsed.status_lists)) {
    for (const rawList of parsed.status_lists) {
      if (!rawList || typeof rawList !== "object" || Array.isArray(rawList)) continue;
      const id = String(rawList.id ?? "").trim();
      if (!id || seenListIds.has(id) || hiddenListIds.has(id)) continue;
      if (rawList.visible_to_friends === false) {
        hiddenListIds.add(id);
        if (Array.isArray(rawList.items)) {
          for (const rawItem of rawList.items) {
            const itemId = String(rawItem ?? "").trim();
            if (itemId) {
              privateCandidateIds.add(itemId);
              const stripped = itemId.replace(/^al:/, "").trim();
              if (stripped) privateCandidateIds.add(stripped);
            }
          }
        }
        continue;
      }
      seenListIds.add(id);
      const name = String(rawList.name ?? "").trim() || id;
      const isDefault = Boolean(rawList.is_default) || defaultIds.has(id);
      const itemSet = new Set();
      const items = [];
      if (Array.isArray(rawList.items)) {
        for (const rawItem of rawList.items) {
          const itemId = String(rawItem ?? "").trim();
          if (itemId && !itemSet.has(itemId)) {
            itemSet.add(itemId);
            items.push(itemId);
          }
        }
      }
      statusLists.push({
        id,
        name,
        is_default: isDefault,
        items,
      });
    }
  }
  for (const def of defaultLists) {
    if (!seenListIds.has(def.id) && !hiddenListIds.has(def.id)) {
      seenListIds.add(def.id);
      statusLists.push({
        id: def.id,
        name: def.name,
        is_default: true,
        items: [],
      });
    }
  }

  const collections = [];
  const seenColIds = new Set();
  if (Array.isArray(parsed.collections)) {
    for (const rawCol of parsed.collections) {
      if (!rawCol || typeof rawCol !== "object" || Array.isArray(rawCol)) continue;
      const id = String(rawCol.id ?? "").trim();
      if (!id || seenColIds.has(id)) continue;
      if (rawCol.visible_to_friends === false) {
        if (Array.isArray(rawCol.items)) {
          for (const rawItem of rawCol.items) {
            const itemId = String(rawItem ?? "").trim();
            if (itemId) {
              privateCandidateIds.add(itemId);
              const stripped = itemId.replace(/^al:/, "").trim();
              if (stripped) privateCandidateIds.add(stripped);
            }
          }
        }
        continue;
      }
      seenColIds.add(id);
      const name = String(rawCol.name ?? "").trim() || id;
      const itemSet = new Set();
      const items = [];
      if (Array.isArray(rawCol.items)) {
        for (const rawItem of rawCol.items) {
          const itemId = String(rawItem ?? "").trim();
          if (itemId && !itemSet.has(itemId)) {
            itemSet.add(itemId);
            items.push(itemId);
          }
        }
      }
      collections.push({
        id,
        name,
        items,
      });
    }
  }

  const visibleIds = new Set();
  for (const list of statusLists) {
    for (const itemId of list.items) {
      visibleIds.add(itemId);
      const stripped = itemId.replace(/^al:/, "").trim();
      if (stripped) visibleIds.add(stripped);
    }
  }
  for (const col of collections) {
    for (const itemId of col.items) {
      visibleIds.add(itemId);
      const stripped = itemId.replace(/^al:/, "").trim();
      if (stripped) visibleIds.add(stripped);
    }
  }

  const referencedIds = new Set(visibleIds);
  if (Array.isArray(historyEntries)) {
    for (const h of historyEntries) {
      const hid = String(h?.id ?? "").trim();
      const stripped = hid.replace(/^al:/, "").trim();
      if (!hid || (privateCandidateIds.has(hid) && !visibleIds.has(hid)) || (stripped && privateCandidateIds.has(stripped) && !visibleIds.has(stripped))) {
        continue;
      }
      referencedIds.add(hid);
      if (stripped) referencedIds.add(stripped);
    }
  }

  const catalog = {};
  if (parsed.catalog && typeof parsed.catalog === "object" && !Array.isArray(parsed.catalog)) {
    for (const [key, entry] of Object.entries(parsed.catalog)) {
      const rawKey = String(key ?? "").trim();
      const strippedKey = rawKey.replace(/^al:/, "").trim();
      if (!rawKey || (!referencedIds.has(rawKey) && !referencedIds.has(strippedKey))) {
        continue;
      }
      if (entry && typeof entry === "object" && !Array.isArray(entry)) {
        catalog[rawKey] = entry;
      }
    }
  }

  return {
    version: 1,
    status_lists: statusLists,
    collections,
    catalog,
  };
}

function sanitizeFriendHistory(rawHsts, excludedIds = null) {
  // Read-only, minimal watch history for friend stats: [{id, ep, title, ts}] (deduped, capped).
  if (typeof rawHsts !== "string" || !rawHsts.trim()) return [];
  const out = [];
  const seen = new Set();
  const lines = rawHsts.split(/\r?\n/);
  for (let i = lines.length - 1; i >= 0 && out.length < 4000; i--) {
    const line = lines[i];
    if (!line || !line.trim()) continue;
    const parts = line.split("\t");
    if (parts.length < 3) continue;
    const ep = String(parts[0] ?? "").trim().slice(0, 32);
    const id = String(parts[1] ?? "").trim().replace(/^al:/, "").slice(0, 64);
    if (!ep || !id) continue;
    const baseId = id.split("::")[0].trim();
    if (excludedIds && (excludedIds.has(id) || (baseId && excludedIds.has(baseId)))) {
      continue;
    }
    const key = `${id}\u0000${ep}`;
    if (seen.has(key)) continue;
    seen.add(key);
    const ts = Number(String(parts[3] ?? "").trim());
    out.push({
      id,
      ep,
      title: String(parts[2] ?? "").trim().slice(0, 200),
      ts: Number.isFinite(ts) && ts > 0 ? Math.floor(ts) : 0,
    });
  }
  return out;
}

function hasNewerTombstoneEntry(existingMap, incomingMap) {
  for (const [key, ts] of Object.entries(incomingMap)) {
    const prev = Number(existingMap[key] || 0);
    if (ts > prev) return true;
  }
  return false;
}

function hasNewerTombstones(existingState, incomingState) {
  if (!incomingState || typeof incomingState !== "object") return false;
  if (!existingState || typeof existingState !== "object") {
    return (
      Object.keys(extractTimestampMap(incomingState.deleted_continue_watching)).length > 0 ||
      Object.keys(extractTimestampMap(incomingState.history_tombstones)).length > 0 ||
      Object.keys(extractTimestampMap(incomingState.resume_tombstones)).length > 0 ||
      Object.keys(extractTimestampMap(incomingState.bookmark_tombstones)).length > 0 ||
      Object.keys(extractCwHiddenTimestamps(incomingState.cw_hidden_json)).length > 0 ||
      Object.keys(extractLibraryTombstones(incomingState.library_json)).length > 0 ||
      Object.keys(extractWatchedUnwatchTimestamps(incomingState)).length > 0
    );
  }
  return (
    hasNewerTombstoneEntry(
      extractTimestampMap(existingState.deleted_continue_watching),
      extractTimestampMap(incomingState.deleted_continue_watching),
    ) ||
    hasNewerTombstoneEntry(
      extractTimestampMap(existingState.history_tombstones),
      extractTimestampMap(incomingState.history_tombstones),
    ) ||
    hasNewerTombstoneEntry(
      extractTimestampMap(existingState.resume_tombstones),
      extractTimestampMap(incomingState.resume_tombstones),
    ) ||
    hasNewerTombstoneEntry(
      extractTimestampMap(existingState.bookmark_tombstones),
      extractTimestampMap(incomingState.bookmark_tombstones),
    ) ||
    hasNewerTombstoneEntry(
      extractCwHiddenTimestamps(existingState.cw_hidden_json),
      extractCwHiddenTimestamps(incomingState.cw_hidden_json),
    ) ||
    hasNewerTombstoneEntry(
      extractLibraryTombstones(existingState.library_json),
      extractLibraryTombstones(incomingState.library_json),
    ) ||
    hasNewerTombstoneEntry(
      extractWatchedUnwatchTimestamps(existingState),
      extractWatchedUnwatchTimestamps(incomingState),
    )
  );
}

async function findAccountById(env, rawId) {
  const needle = normalizeUsername(rawId);
  if (!needle) return null;
  if (env.DB) {
    await ensureD1Tables(env.DB);
    const row = await env.DB.prepare(
      `SELECT id, name, is_admin, pin_hash, using_default_pin, avatar, updated_at, token_version
       FROM accounts
       WHERE LOWER(TRIM(id)) = ?
       LIMIT 1`,
    )
      .bind(needle)
      .first();
    if (row) return mapAccountRow(row);
    const { accounts } = await loadAccounts(env);
    return accounts.find((u) => normalizeUsername(u.id) === needle) || null;
  }
  const { accounts } = await loadAccounts(env);
  return accounts.find((u) => normalizeUsername(u.id) === needle) || null;
}

async function authenticateUser(env, rawId, rawPinHash) {
  const idNorm = normalizeUsername(rawId);
  const hashNorm = normalizeHash(rawPinHash);
  if (!idNorm || !hashNorm) {
    return {
      user: null,
      needsUpgrade: false,
      matchedClientHash: null,
      errorStatus: 401,
      errorCode: "INVALID_CREDENTIALS",
      errorMessage: "Unauthorized",
      retryAfterSec: 0,
    };
  }
  const nowSec = Math.floor(Date.now() / 1000);
  const attemptRecord = await getLoginAttemptRecord(env, idNorm);
  if (attemptRecord && attemptRecord.locked_until > nowSec) {
    return {
      user: null,
      needsUpgrade: false,
      matchedClientHash: null,
      errorStatus: 429,
      errorCode: "TOO_MANY_ATTEMPTS",
      errorMessage: "Too many failed attempts. Please try again in 5 minutes.",
      retryAfterSec: attemptRecord.locked_until - nowSec,
    };
  }
  const user = await findAccountById(env, idNorm);
  if (!user) {
    const failed = await recordFailedLoginAttempt(env, idNorm, attemptRecord, nowSec);
    if (failed.locked) {
      return {
        user: null,
        needsUpgrade: false,
        matchedClientHash: null,
        errorStatus: 429,
        errorCode: "TOO_MANY_ATTEMPTS",
        errorMessage: "Too many failed attempts. Please try again in 5 minutes.",
        retryAfterSec: failed.lockedUntil - nowSec,
      };
    }
    return {
      user: null,
      needsUpgrade: false,
      matchedClientHash: null,
      errorStatus: 404,
      errorCode: "USER_NOT_FOUND",
      errorMessage: "User not found",
      retryAfterSec: 0,
    };
  }
  const check = await verifyClientHashAgainstStored(user.pin_hash, hashNorm);
  if (!check.valid) {
    const failed = await recordFailedLoginAttempt(env, idNorm, attemptRecord, nowSec);
    if (failed.locked) {
      return {
        user: null,
        needsUpgrade: false,
        matchedClientHash: null,
        errorStatus: 429,
        errorCode: "TOO_MANY_ATTEMPTS",
        errorMessage: "Too many failed attempts. Please try again in 5 minutes.",
        retryAfterSec: failed.lockedUntil - nowSec,
      };
    }
    return {
      user: null,
      needsUpgrade: false,
      matchedClientHash: null,
      errorStatus: 401,
      errorCode: "INVALID_CREDENTIALS",
      errorMessage: "Unauthorized",
      retryAfterSec: 0,
    };
  }
  if (attemptRecord !== null) {
    await clearLoginAttempts(env, idNorm);
  }
  if (check.needsUpgrade && check.matchedClientHash) {
    await upgradeLegacyPinHash(env, user, check.matchedClientHash);
  }
  return {
    user,
    needsUpgrade: false,
    matchedClientHash: check.matchedClientHash,
    errorStatus: 200,
    errorCode: null,
    errorMessage: null,
    retryAfterSec: 0,
  };
}

async function upgradeLegacyPinHash(env, user, clientHash) {
  if (!user || !isRawClientPinHash(clientHash)) return;
  const salted = await hashClientPinForStorage(clientHash);
  if (env.DB) {
    await ensureD1Tables(env.DB);
    const res = await env.DB.prepare("UPDATE accounts SET pin_hash = ? WHERE id = ?")
      .bind(salted, user.id)
      .run();
    if (Number(res?.meta?.changes || 0) !== 1) {
      throw new Error(`Expected single-row PIN upgrade for '${user.id}'`);
    }
  } else {
    const { accounts } = await loadAccounts(env);
    const needle = normalizeUsername(user.id);
    const target = accounts.find((u) => normalizeUsername(u.id) === needle);
    if (target) {
      target.pin_hash = salted;
      await env.ANI_SYNC.put("accounts", JSON.stringify(accounts));
    }
  }
  user.pin_hash = salted;
}

async function insertAccountRowD1(db, u) {
  const res = await db
    .prepare(
      `INSERT INTO accounts (id, name, is_admin, pin_hash, using_default_pin, avatar, updated_at, token_version)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
    )
    .bind(
      String(u.id),
      String(u.name || u.id),
      u.is_admin ? 1 : 0,
      normalizeHash(u.pin_hash || ""),
      u.using_default_pin ? 1 : 0,
      typeof u.avatar === "string" && u.avatar ? u.avatar : null,
      Number(u.updated_at || 0),
      Number(u.token_version || 1),
    )
    .run();
  if (Number(res?.meta?.changes || 0) !== 1) {
    throw new Error(`Expected single-row insert for account '${u.id}'`);
  }
}

async function updateAccountAvatar(env, accounts, seeded, id, avatar, nowSec) {
  const needle = normalizeUsername(id);
  const user = accounts.find((u) => normalizeUsername(u.id) === needle);
  if (!user) return null;
  const nextAvatar = avatar && avatar.trim() ? avatar : null;

  if (env.DB) {
    await ensureD1Tables(env.DB);
    if (seeded) {
      for (const acc of accounts) {
        await insertAccountRowD1(env.DB, acc);
      }
    }
    const res = await env.DB.prepare("UPDATE accounts SET avatar = ?, updated_at = ? WHERE id = ?")
      .bind(nextAvatar, nowSec, user.id)
      .run();
    if (Number(res?.meta?.changes || 0) !== 1) {
      throw new Error(`Expected single-row avatar update for '${user.id}'`);
    }
    user.avatar = nextAvatar;
    user.updated_at = nowSec;
  } else {
    user.avatar = nextAvatar;
    user.updated_at = nowSec;
    await env.ANI_SYNC.put("accounts", JSON.stringify(accounts));
  }
  return user;
}

async function updateAccountPin(env, accounts, seeded, id, newClientPinHash, nowSec) {
  const needle = normalizeUsername(id);
  const user = accounts.find((u) => normalizeUsername(u.id) === needle);
  if (!user) return null;
  const saltedPinHash = await hashClientPinForStorage(newClientPinHash);

  if (env.DB) {
    await ensureD1Tables(env.DB);
    if (seeded) {
      for (const acc of accounts) {
        await insertAccountRowD1(env.DB, acc);
      }
    }
    const res = await env.DB.prepare(
      `UPDATE accounts
       SET pin_hash = ?,
           using_default_pin = 0,
           updated_at = ?,
           token_version = COALESCE(token_version, 1) + 1
       WHERE id = ?`,
    )
      .bind(saltedPinHash, nowSec, user.id)
      .run();
    if (Number(res?.meta?.changes || 0) !== 1) {
      throw new Error(`Expected single-row PIN update for '${user.id}'`);
    }
    user.pin_hash = saltedPinHash;
    user.using_default_pin = false;
    user.updated_at = nowSec;
    user.token_version = Number(user.token_version || 1) + 1;
  } else {
    user.pin_hash = saltedPinHash;
    user.using_default_pin = false;
    user.updated_at = nowSec;
    user.token_version = Number(user.token_version || 1) + 1;
    await env.ANI_SYNC.put("accounts", JSON.stringify(accounts));
  }
  return user;
}

async function applyAdminAccountChanges(env, currentAccounts, seeded, plan) {
  const nextIds = new Set(plan.map((item) => item.account.id));
  if (env.DB) {
    await ensureD1Tables(env.DB);
    if (seeded) {
      for (const item of plan) {
        await insertAccountRowD1(env.DB, item.account);
      }
      return;
    }
    for (const oldUser of currentAccounts) {
      if (!nextIds.has(oldUser.id)) {
        const oldNorm = normalizeUsername(oldUser.id);
        await env.DB.prepare("DELETE FROM states WHERE profile_id = ?")
          .bind(oldUser.id)
          .run();
        await env.DB.prepare("DELETE FROM login_attempts WHERE account_key = ?")
          .bind(oldNorm)
          .run();
        await env.DB.prepare(
          "DELETE FROM friendships WHERE LOWER(TRIM(requester_id)) = ? OR LOWER(TRIM(addressee_id)) = ?",
        )
          .bind(oldNorm, oldNorm)
          .run();
        await env.DB.prepare(
          "DELETE FROM recommendations WHERE LOWER(TRIM(sender_id)) = ? OR LOWER(TRIM(receiver_id)) = ?",
        )
          .bind(oldNorm, oldNorm)
          .run();
        await env.DB.prepare(
          "DELETE FROM watch_invites WHERE LOWER(TRIM(sender_id)) = ? OR LOWER(TRIM(receiver_id)) = ?",
        )
          .bind(oldNorm, oldNorm)
          .run();
        const delRes = await env.DB.prepare("DELETE FROM accounts WHERE id = ?")
          .bind(oldUser.id)
          .run();
        if (Number(delRes?.meta?.changes || 0) !== 1) {
          throw new Error(`Expected single-row delete for account '${oldUser.id}'`);
        }
      }
    }
    for (const item of plan) {
      const u = item.account;
      if (item.op === "noop") continue;
      if (item.op === "insert") {
        await insertAccountRowD1(env.DB, u);
      } else if (item.op === "update_meta") {
        const res = await env.DB.prepare(
          `UPDATE accounts
           SET name = ?, is_admin = ?, avatar = ?, updated_at = ?
           WHERE id = ?`,
        )
          .bind(
            String(u.name || u.id),
            u.is_admin ? 1 : 0,
            typeof u.avatar === "string" && u.avatar ? u.avatar : null,
            Number(u.updated_at || 0),
            String(u.id),
          )
          .run();
        if (Number(res?.meta?.changes || 0) !== 1) {
          throw new Error(`Expected single-row metadata update for account '${u.id}'`);
        }
      } else if (item.op === "update_pin") {
        const res = await env.DB.prepare(
          `UPDATE accounts
           SET name = ?,
               is_admin = ?,
               pin_hash = ?,
               using_default_pin = ?,
               avatar = ?,
               updated_at = ?,
               token_version = COALESCE(token_version, 1) + 1
           WHERE id = ?`,
        )
          .bind(
            String(u.name || u.id),
            u.is_admin ? 1 : 0,
            normalizeHash(u.pin_hash || ""),
            u.using_default_pin ? 1 : 0,
            typeof u.avatar === "string" && u.avatar ? u.avatar : null,
            Number(u.updated_at || 0),
            String(u.id),
          )
          .run();
        if (Number(res?.meta?.changes || 0) !== 1) {
          throw new Error(`Expected single-row PIN update for account '${u.id}'`);
        }
        await clearLoginAttempts(env, normalizeUsername(u.id));
      }
    }
    return;
  }

  for (const oldUser of currentAccounts) {
    if (!nextIds.has(oldUser.id)) {
      await env.ANI_SYNC.delete(`state:${oldUser.id}`);
      await clearLoginAttempts(env, normalizeUsername(oldUser.id));
    }
  }
  for (const item of plan) {
    if (item.op === "update_pin") {
      await clearLoginAttempts(env, normalizeUsername(item.account.id));
    }
  }
  await env.ANI_SYNC.put(
    "accounts",
    JSON.stringify(plan.map((item) => item.account)),
  );
}

async function loadStateRow(env, profileId) {
  if (env.DB) {
    await ensureD1Tables(env.DB);
    const row = await env.DB.prepare(
      "SELECT data, rev, schema_version, updated_at FROM states WHERE profile_id = ?",
    )
      .bind(profileId)
      .first();
    if (!row || typeof row.data !== "string") return null;
    let state = null;
    try {
      state = JSON.parse(row.data);
    } catch {
      return null;
    }
    if (!state || typeof state !== "object") return null;
    const rev = Number(row.rev ?? state.rev ?? 0);
    const schemaVersion = Number(row.schema_version ?? state.schema_version ?? 2);
    state.rev = rev;
    state.schema_version = schemaVersion;
    return {
      state,
      rev,
      updatedAt: Number(row.updated_at || state.updated_at || 0),
    };
  }

  const state = await env.ANI_SYNC.get(`state:${profileId}`, "json");
  if (!state || typeof state !== "object") return null;
  state.rev = Number(state.rev || 0);
  state.schema_version = Number(state.schema_version || 1);
  return {
    state,
    rev: state.rev,
    updatedAt: Number(state.server_written_at || state.updated_at || 0),
  };
}

async function saveStateRow(env, profileId, state, newRev, schemaVersion, serverNowSec) {
  state.server_written_at = serverNowSec;
  const serialized = JSON.stringify(state);
  if (env.DB) {
    await ensureD1Tables(env.DB);
    await env.DB.prepare(
      `INSERT INTO states (profile_id, data, rev, schema_version, updated_at)
       VALUES (?, ?, ?, ?, ?)
       ON CONFLICT(profile_id) DO UPDATE SET
         data = excluded.data,
         rev = excluded.rev,
         schema_version = excluded.schema_version,
         updated_at = excluded.updated_at`,
    )
      .bind(profileId, serialized, newRev, schemaVersion, serverNowSec)
      .run();
    return;
  }
  await env.ANI_SYNC.put(`state:${profileId}`, serialized);
}

function mapBroadcastRow(row) {
  if (!row) return null;
  return {
    id: Number(row.id),
    title: String(row.title || ""),
    body: String(row.body || ""),
    action_label: typeof row.action_label === "string" && row.action_label ? row.action_label : null,
    action_url: typeof row.action_url === "string" && row.action_url ? row.action_url : null,
    created_at: Number(row.created_at || 0),
  };
}

async function loadStartupMeta(env, userId) {
  if (!env.DB) {
    return {
      unread_recommendations_count: 0,
      pending_friend_requests_count: 0,
      pending_watch_invites_count: 0,
      active_broadcast: null,
    };
  }
  await ensureD1Tables(env.DB);
  const uid = normalizeUsername(userId);
  const nowSec = Math.floor(Date.now() / 1000);
  const results = await env.DB.batch([
    env.DB.prepare(
      "SELECT COUNT(*) AS cnt FROM recommendations WHERE LOWER(TRIM(receiver_id)) = ? AND is_read = 0",
    ).bind(uid),
    env.DB.prepare(
      "SELECT COUNT(*) AS cnt FROM friendships WHERE LOWER(TRIM(addressee_id)) = ? AND status = 'pending'",
    ).bind(uid),
    env.DB.prepare(
      `SELECT id, title, body, action_label, action_url, created_at
       FROM broadcasts
       WHERE is_active = 1
       ORDER BY created_at DESC, id DESC
       LIMIT 1`,
    ),
    env.DB.prepare(
      "SELECT COUNT(*) AS cnt FROM watch_invites WHERE LOWER(TRIM(receiver_id)) = ? AND expires_at > ?",
    ).bind(uid, nowSec),
  ]);

  const unreadCount = Number(results[0]?.results?.[0]?.cnt || 0);
  const pendingCount = Number(results[1]?.results?.[0]?.cnt || 0);
  const broadcastRow = results[2]?.results?.[0] || null;
  const watchInvitesCount = Number(results[3]?.results?.[0]?.cnt || 0);
  return {
    unread_recommendations_count: unreadCount,
    pending_friend_requests_count: pendingCount,
    pending_watch_invites_count: watchInvitesCount,
    active_broadcast: mapBroadcastRow(broadcastRow),
  };
}

function truncateChars(str, maxChars) {
  const arr = Array.from(String(str || ""));
  return arr.length <= maxChars ? arr.join("") : arr.slice(0, maxChars).join("");
}

function isValidHttpUrl(raw) {
  const s = String(raw || "").trim();
  if (!s || s.length > 512) return false;
  return /^https?:\/\/.+/i.test(s);
}

export default {
  async fetch(request, env) {
    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: getCorsHeaders(env, request) });
    }

    const url = new URL(request.url);
    const path = url.pathname.replace(/\/+$/, "") || "/";

    if ((request.method === "GET" || request.method === "HEAD") && path === "/api/proxy") {
      return handleProxyRequest(request, url, env);
    }

    if (request.method === "GET" && path === "/api/subtitles/subdl") {
      return handleSubdlSearch(request, url, env);
    }

    if (!env.DB && !env.ANI_SYNC) {
      return jsonResponse(
        { error: "Missing storage binding (DB for D1 or ANI_SYNC for KV) in Cloudflare Worker settings." },
        500,
        env,
      );
    }

    try {
      if (request.method === "GET" && path === "/health") {
        return jsonResponse(
          {
            ok: true,
            service: "ani-gui-sync",
            storage: env.DB ? "D1-optimized" : "kv",
            throttle_sec: NORMAL_WRITE_THROTTLE_SECS,
            schema_version: 2,
          },
          200,
          env,
        );
      }

      if (request.method === "GET" && path === "/profiles") {
        const allowPublic =
          String(env?.ALLOW_PUBLIC_PROFILES || "").trim().toLowerCase() === "true";
        if (!allowPublic) {
          return jsonResponse(
            {
              error: "Admin authentication required. Use POST /admin/profiles.",
              code: "FORBIDDEN",
            },
            403,
            env,
          );
        }
        const { accounts } = await loadAccounts(env);
        return jsonResponse(
          {
            profiles: accounts.map((u) => toPublicProfile(u, env)),
          },
          200,
          env,
        );
      }

      if (request.method === "POST" && path === "/admin/profiles") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400, env);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return authErrorResponse(auth, env);
        }
        if (!isAdminUser(auth.user, env)) {
          return jsonResponse({ error: "Admin privileges required.", code: "FORBIDDEN" }, 403, env);
        }
        const { accounts } = await loadAccounts(env);
        const accountsRev = await getAccountsRev(env);
        return jsonResponse(
          {
            ok: true,
            profiles: accounts.map((u) => toPublicProfile(u, env)),
            accounts_rev: accountsRev,
          },
          200,
          env,
        );
      }

      if (request.method === "POST" && path === "/login") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400, env);
        }
        const id = normalizeUsername(body?.id);
        const pinHash = normalizeHash(body?.pin_hash);
        const username = normalizeUsername(body?.username);
        const pin = normalizeDigits(body?.pin);
        const nowSec = Math.floor(Date.now() / 1000);

        let user = null;
        if (username) {
          user = await findAccountByUsername(env, username);
        } else if (id) {
          user = await findAccountById(env, id);
        }

        const accountKey = user ? normalizeUsername(user.id) : (username || id);
        const attemptRecord = accountKey ? await getLoginAttemptRecord(env, accountKey) : null;
        if (attemptRecord && attemptRecord.locked_until > nowSec) {
          return tooManyAttemptsResponse(attemptRecord.locked_until - nowSec, env);
        }

        let check = { valid: false, needsUpgrade: false, matchedClientHash: null };
        if (username && pin) {
          if (/^[0-9]{4}$/.test(pin) && user) {
            check = await verifyPinAgainstUser(user, pin);
          }
        } else if (id && pinHash) {
          if (user) {
            check = await verifyClientHashAgainstStored(user.pin_hash, pinHash);
          }
        }

        if (!user || !check.valid) {
          if (accountKey) {
            const failed = await recordFailedLoginAttempt(env, accountKey, attemptRecord, nowSec);
            if (failed.locked) {
              return tooManyAttemptsResponse(failed.lockedUntil - nowSec, env);
            }
          }
          return jsonResponse(
            { error: "Invalid username or password.", code: "INVALID_CREDENTIALS" },
            401,
            env,
          );
        }

        if (attemptRecord !== null) {
          await clearLoginAttempts(env, accountKey);
        }
        if (check.needsUpgrade && check.matchedClientHash) {
          await upgradeLegacyPinHash(env, user, check.matchedClientHash);
        }

        const row = await loadStateRow(env, user.id);
        const meta = await loadStartupMeta(env, user.id);
        return jsonResponse(
          {
            ok: true,
            profile: toPublicProfile(user, env),
            state: row ? enrichStateForResponse(row.state) : null,
            ...meta,
          },
          200,
          env,
        );
      }

      if (request.method === "POST" && path === "/state/get") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400, env);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return authErrorResponse(auth, env);
        }
        const row = await loadStateRow(env, auth.user.id);
        const meta = await loadStartupMeta(env, auth.user.id);
        return jsonResponse(
          {
            ok: true,
            profile: toPublicProfile(auth.user, env),
            state: row ? enrichStateForResponse(row.state) : null,
            ...meta,
          },
          200,
          env,
        );
      }

      if (request.method === "POST" && path === "/state/put") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400, env);
        }
        const state = body?.state;
        const force = body?.force === true;
        const hasBaseRev = body?.base_rev !== undefined && body?.base_rev !== null;
        const baseRev = hasBaseRev ? Number(body.base_rev) : null;
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return authErrorResponse(auth, env);
        }
        if (!state || typeof state !== "object") {
          return jsonResponse({ error: "Missing state payload", code: "BAD_REQUEST" }, 400, env);
        }

        const user = auth.user;
        const existingRow = await loadStateRow(env, user.id);
        const existing = existingRow?.state || null;
        const existingRev = existingRow ? existingRow.rev : 0;
        if (hasBaseRev && baseRev !== existingRev) {
          return jsonResponse(
            {
              error: "Sync conflict",
              conflict: true,
              current_rev: existingRev,
              state: enrichStateForResponse(existing),
            },
            409,
            env,
          );
        }

        const nowSec = Math.floor(Date.now() / 1000);
        const lastWriteSec = Number(
          existing?.server_written_at || existingRow?.updatedAt || existing?.updated_at || 0,
        );
        const elapsedSec = nowSec - lastWriteSec;
        const effectiveForce = force || hasNewerTombstones(existing, state);
        if (
          !effectiveForce &&
          existing &&
          lastWriteSec > 0 &&
          elapsedSec >= 0 &&
          elapsedSec < NORMAL_WRITE_THROTTLE_SECS
        ) {
          return jsonResponse(
            {
              ok: true,
              throttled: true,
              rev: existingRev,
              updated_at: Number(existing.updated_at || lastWriteSec),
              retry_after_sec: Math.max(1, NORMAL_WRITE_THROTTLE_SECS - elapsedSec),
            },
            200,
            env,
          );
        }

        const existingWatched = extractCanonicalWatchedEpisodes(existing);
        const incomingWatched = extractCanonicalWatchedEpisodes(state);
        const mergedWatched = mergeCanonicalWatchedEpisodes(existingWatched, incomingWatched);
        const hadWatched = hasAnyWatchedField(existing) || hasAnyWatchedField(state);
        applyCanonicalWatchedToState(state, mergedWatched, hadWatched);

        const newRev = existingRev + 1;
        const updatedAt = Number(state.updated_at || nowSec);
        const schemaVersion = Number(state.schema_version || 2);
        state.profile_id = user.id;
        state.schema_version = schemaVersion;
        state.rev = newRev;
        state.updated_at = updatedAt;

        await saveStateRow(env, user.id, state, newRev, schemaVersion, nowSec);
        return jsonResponse(
          {
            ok: true,
            throttled: false,
            rev: newRev,
            updated_at: updatedAt,
          },
          200,
          env,
        );
      }

      if (request.method === "POST" && path === "/profile/avatar") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400, env);
        }
        const avatar = body?.avatar == null ? null : String(body.avatar);
        if (avatar !== null && avatar.length > 160000) {
          return jsonResponse({ error: "Profile photo is too large" }, 400, env);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return authErrorResponse(auth, env);
        }
        const { accounts, seeded } = await loadAccounts(env);
        const updated = await updateAccountAvatar(
          env,
          accounts,
          seeded,
          auth.user.id,
          avatar,
          Math.floor(Date.now() / 1000),
        );
        return jsonResponse({ ok: true, profile: toPublicProfile(updated, env) }, 200, env);
      }

      if (request.method === "POST" && path === "/profile/pin") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400, env);
        }
        const currentPinHash = normalizeHash(body?.pin_hash);
        const newPinHash = normalizeHash(body?.new_pin_hash);
        if (!isRawClientPinHash(newPinHash)) {
          return jsonResponse({ error: "Invalid new PIN hash", code: "BAD_REQUEST" }, 400, env);
        }

        const nowSec = Math.floor(Date.now() / 1000);
        const auth = await authenticateUser(env, body?.id, currentPinHash);
        if (!auth.user) {
          if (auth.errorStatus === 401) {
            return jsonResponse(
              { error: "Current PIN verification failed", code: auth.errorCode },
              401,
              env,
            );
          }
          return authErrorResponse(auth, env);
        }

        const { accounts, seeded } = await loadAccounts(env);
        const updated = await updateAccountPin(
          env,
          accounts,
          seeded,
          auth.user.id,
          newPinHash,
          nowSec,
        );
        return jsonResponse({ ok: true, profile: toPublicProfile(updated, env) }, 200, env);
      }

      if (request.method === "POST" && path === "/admin/accounts") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400, env);
        }
        const adminIdInput = normalizeUsername(body?.id);
        const adminPinHash = normalizeHash(body?.pin_hash || body?.admin_pin_hash);
        const incoming = body?.accounts;
        if (!Array.isArray(incoming) || incoming.length === 0) {
          return jsonResponse({ error: "Accounts list cannot be empty" }, 400, env);
        }

        const adminId = normalizeUsername(env.ADMIN_USER_ID || "keera") || "keera";
        const throttleKey = adminIdInput || adminId;
        const nowSec = Math.floor(Date.now() / 1000);
        const attemptRecord = throttleKey ? await getLoginAttemptRecord(env, throttleKey) : null;
        if (attemptRecord && attemptRecord.locked_until > nowSec) {
          return tooManyAttemptsResponse(attemptRecord.locked_until - nowSec, env);
        }

        const { accounts: current, seeded } = await loadAccounts(env);
        let authorizedAdmin = null;
        let adminCheck = null;
        if (adminIdInput && adminPinHash) {
          const candidate = current.find((u) => normalizeUsername(u.id) === adminIdInput);
          if (candidate && isAdminUser(candidate, env)) {
            const check = await verifyClientHashAgainstStored(candidate.pin_hash, adminPinHash);
            if (check.valid) {
              authorizedAdmin = candidate;
              adminCheck = check;
            }
          }
        } else if (adminPinHash) {
          for (const candidate of current) {
            if (!isAdminUser(candidate, env)) continue;
            const check = await verifyClientHashAgainstStored(candidate.pin_hash, adminPinHash);
            if (check.valid) {
              authorizedAdmin = candidate;
              adminCheck = check;
              break;
            }
          }
        }
        if (!authorizedAdmin) {
          if (throttleKey) {
            const failed = await recordFailedLoginAttempt(env, throttleKey, attemptRecord, nowSec);
            if (failed.locked) {
              return tooManyAttemptsResponse(failed.lockedUntil - nowSec, env);
            }
          }
          return jsonResponse({ error: "Admin PIN verification failed", code: "FORBIDDEN" }, 403, env);
        }
        if (attemptRecord !== null) {
          await clearLoginAttempts(env, throttleKey);
        }
        if (adminCheck?.needsUpgrade && adminCheck?.matchedClientHash) {
          await upgradeLegacyPinHash(env, authorizedAdmin, adminCheck.matchedClientHash);
        }

        const hasExpectedRev = body?.expected_rev !== undefined && body?.expected_rev !== null;
        const currentAccountsRev = await getAccountsRev(env);
        if (hasExpectedRev && Number(body.expected_rev) !== currentAccountsRev) {
          return jsonResponse(
            {
              error: "Accounts changed on server. Refresh and try again.",
              code: "CONFLICT",
              current_rev: currentAccountsRev,
            },
            409,
            env,
          );
        }

        const explicitDeleteSet = new Set(
          (Array.isArray(body?.delete_ids) ? body.delete_ids : [])
            .map((x) => normalizeUsername(x))
            .filter((nid) => nid && nid !== adminId && nid !== "keera"),
        );
        const allowImplicitDelete = body?.allow_delete === true && hasExpectedRev;

        const existingMap = new Map(current.map((u) => [normalizeUsername(u.id), u]));
        const seenIds = new Set();
        const plan = [];
        for (const u of incoming) {
          if (!u || typeof u.id !== "string" || !u.id.trim()) continue;
          const normId = normalizeUsername(u.id);
          if (!normId || seenIds.has(normId) || explicitDeleteSet.has(normId)) continue;
          seenIds.add(normId);

          const existing = existingMap.get(normId) || null;
          const finalId = existing ? existing.id : normId;
          const displayName = String(u.name || u.id).trim() || finalId;
          const computedIsAdmin = isAdminUser({ id: finalId }, env);
          const avatar = typeof u.avatar === "string" && u.avatar ? u.avatar : null;
          const incomingPinHash = normalizeHash(u.pin_hash || "");

          if (existing) {
            let pinChanged = false;
            let nextPinHash = existing.pin_hash;
            let nextUsingDefaultPin = existing.using_default_pin;
            let nextTokenVersion = Number(existing.token_version || 1);

            if (!incomingPinHash) {
              pinChanged = false;
            } else if (isRawClientPinHash(incomingPinHash)) {
              const check = await verifyClientHashAgainstStored(existing.pin_hash, incomingPinHash);
              if (check.valid) {
                pinChanged = false;
              } else {
                pinChanged = true;
                nextPinHash = await hashClientPinForStorage(incomingPinHash);
                nextUsingDefaultPin = Boolean(u.using_default_pin);
                nextTokenVersion += 1;
              }
            } else if (constantTimeEqual(existing.pin_hash, incomingPinHash)) {
              pinChanged = false;
            } else {
              return jsonResponse(
                { error: `Invalid PIN hash format for account '${finalId}'`, code: "BAD_REQUEST" },
                400,
                env,
              );
            }

            const metadataChanged =
              displayName !== existing.name ||
              computedIsAdmin !== Boolean(existing.is_admin) ||
              avatar !== existing.avatar;
            const op = pinChanged ? "update_pin" : metadataChanged ? "update_meta" : "noop";
            const nextUpdatedAt = op === "noop" ? existing.updated_at : Number(u.updated_at || nowSec);

            plan.push({
              op,
              account: {
                id: finalId,
                name: displayName,
                is_admin: computedIsAdmin,
                pin_hash: nextPinHash,
                using_default_pin: nextUsingDefaultPin,
                avatar,
                updated_at: nextUpdatedAt,
                token_version: nextTokenVersion,
              },
            });
          } else {
            if (!isRawClientPinHash(incomingPinHash)) {
              return jsonResponse(
                { error: `New account '${finalId}' requires a valid PIN hash`, code: "BAD_REQUEST" },
                400,
                env,
              );
            }
            const saltedNewPin = await hashClientPinForStorage(incomingPinHash);
            plan.push({
              op: "insert",
              account: {
                id: finalId,
                name: displayName,
                is_admin: computedIsAdmin,
                pin_hash: saltedNewPin,
                using_default_pin: Boolean(u.using_default_pin),
                avatar,
                updated_at: Number(u.updated_at || nowSec),
                token_version: 1,
              },
            });
          }
        }

        // Preserve any existing server accounts not explicitly listed for deletion.
        for (const oldUser of current) {
          const oldNorm = normalizeUsername(oldUser.id);
          if (seenIds.has(oldNorm)) continue;
          const shouldDelete =
            explicitDeleteSet.has(oldNorm) ||
            (allowImplicitDelete && oldNorm !== adminId && oldNorm !== "keera");
          if (!shouldDelete) {
            seenIds.add(oldNorm);
            plan.push({
              op: "noop",
              account: oldUser,
            });
          }
        }

        if (!plan.some((item) => {
          const nid = normalizeUsername(item.account.id);
          return nid === adminId || nid === "keera";
        })) {
          return jsonResponse({ error: `Admin account '${adminId}' is required` }, 400, env);
        }

        await applyAdminAccountChanges(env, current, seeded, plan);
        const nextRev = await bumpAccountsRev(env);
        return jsonResponse(
          {
            ok: true,
            count: plan.length,
            accounts_rev: nextRev,
            profiles: plan.map((item) => toPublicProfile(item.account, env)),
          },
          200,
          env,
        );
      }

      // --- Friends & Recommendations (Privacy-First, No Chat) ---

      if (request.method === "POST" && path === "/social/inbox") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400, env);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return authErrorResponse(auth, env);
        }
        if (!env.DB) {
          return jsonResponse({ error: "Friends & Recommendations require D1 storage." }, 501, env);
        }
        await ensureD1Tables(env.DB);
        const me = normalizeUsername(auth.user.id);
        const nowSec = Math.floor(Date.now() / 1000);

        const [recsRes, friendsRes, incRes, outRes, invitesRes] = await env.DB.batch([
          env.DB.prepare(
            `SELECT r.id, r.sender_id, r.media_id, r.media_type, r.title, r.poster_url, r.note, r.is_read, r.created_at,
                    a.name AS sender_name, a.avatar AS sender_avatar
             FROM recommendations r
             LEFT JOIN accounts a ON LOWER(TRIM(a.id)) = LOWER(TRIM(r.sender_id))
             WHERE LOWER(TRIM(r.receiver_id)) = ?
             ORDER BY r.created_at DESC, r.id DESC
             LIMIT ?`,
          ).bind(me, MAX_RECS_PER_RECEIVER),
          env.DB.prepare(
            `SELECT f.id AS friendship_id,
                    CASE WHEN LOWER(TRIM(f.requester_id)) = ? THEN LOWER(TRIM(f.addressee_id)) ELSE LOWER(TRIM(f.requester_id)) END AS peer_id,
                    a.name AS peer_name,
                    a.avatar AS peer_avatar
             FROM friendships f
             LEFT JOIN accounts a ON LOWER(TRIM(a.id)) = (
               CASE WHEN LOWER(TRIM(f.requester_id)) = ? THEN LOWER(TRIM(f.addressee_id)) ELSE LOWER(TRIM(f.requester_id)) END
             )
             WHERE (LOWER(TRIM(f.requester_id)) = ? OR LOWER(TRIM(f.addressee_id)) = ?)
               AND f.status = 'accepted'
             ORDER BY COALESCE(a.name, peer_id) COLLATE NOCASE ASC`,
          ).bind(me, me, me, me),
          env.DB.prepare(
            `SELECT f.id AS friendship_id, LOWER(TRIM(f.requester_id)) AS user_id, f.created_at,
                    a.name AS name, a.avatar AS avatar
             FROM friendships f
             LEFT JOIN accounts a ON LOWER(TRIM(a.id)) = LOWER(TRIM(f.requester_id))
             WHERE LOWER(TRIM(f.addressee_id)) = ? AND f.status = 'pending'
             ORDER BY f.created_at DESC, f.id DESC`,
          ).bind(me),
          env.DB.prepare(
            `SELECT f.id AS friendship_id, LOWER(TRIM(f.addressee_id)) AS user_id, f.created_at,
                    a.name AS name, a.avatar AS avatar
             FROM friendships f
             LEFT JOIN accounts a ON LOWER(TRIM(a.id)) = LOWER(TRIM(f.addressee_id))
             WHERE LOWER(TRIM(f.requester_id)) = ? AND f.status = 'pending'
             ORDER BY f.created_at DESC, f.id DESC`,
          ).bind(me),
          env.DB.prepare(
            `SELECT w.id, w.room_id, w.sender_id, w.media_id, w.media_type, w.title,
                    w.episode_label, w.episode_number, w.source_id, w.poster_url,
                    w.created_at, w.expires_at,
                    a.name AS sender_name, a.avatar AS sender_avatar
             FROM watch_invites w
             LEFT JOIN accounts a ON LOWER(TRIM(a.id)) = LOWER(TRIM(w.sender_id))
             WHERE LOWER(TRIM(w.receiver_id)) = ? AND w.expires_at > ?
             ORDER BY w.created_at DESC, w.id DESC
             LIMIT 25`,
          ).bind(me, nowSec),
        ]);

        const recommendations = (recsRes?.results || []).map((r) => ({
          id: Number(r.id),
          sender_id: String(r.sender_id),
          sender_name: String(r.sender_name || r.sender_id),
          sender_avatar: typeof r.sender_avatar === "string" && r.sender_avatar ? r.sender_avatar : null,
          media_id: String(r.media_id),
          media_type: String(r.media_type),
          title: String(r.title),
          poster_url: typeof r.poster_url === "string" && r.poster_url ? r.poster_url : null,
          note: typeof r.note === "string" ? r.note : "",
          is_read: Boolean(r.is_read),
          created_at: Number(r.created_at || 0),
        }));
        const watchInvites = (invitesRes?.results || []).map((w) => ({
          id: Number(w.id),
          room_id: String(w.room_id),
          sender_id: String(w.sender_id),
          sender_name: String(w.sender_name || w.sender_id),
          sender_avatar: typeof w.sender_avatar === "string" && w.sender_avatar ? w.sender_avatar : null,
          media_id: String(w.media_id),
          media_type: String(w.media_type),
          title: String(w.title),
          episode_label: typeof w.episode_label === "string" && w.episode_label ? w.episode_label : null,
          episode_number:
            w.episode_number !== null && w.episode_number !== undefined && Number.isFinite(Number(w.episode_number))
              ? Math.trunc(Number(w.episode_number))
              : null,
          source_id: typeof w.source_id === "string" && w.source_id ? w.source_id : null,
          poster_url: typeof w.poster_url === "string" && w.poster_url ? w.poster_url : null,
          created_at: Number(w.created_at || 0),
          expires_at: Number(w.expires_at || 0),
        }));
        const friends = (friendsRes?.results || []).map((f) => ({
          id: String(f.peer_id),
          name: String(f.peer_name || f.peer_id),
          avatar: typeof f.peer_avatar === "string" && f.peer_avatar ? f.peer_avatar : null,
        }));
        const incomingRequests = (incRes?.results || []).map((r) => ({
          friendship_id: Number(r.friendship_id),
          user_id: String(r.user_id),
          name: String(r.name || r.user_id),
          avatar: typeof r.avatar === "string" && r.avatar ? r.avatar : null,
          created_at: Number(r.created_at || 0),
        }));
        const outgoingRequests = (outRes?.results || []).map((r) => ({
          friendship_id: Number(r.friendship_id),
          user_id: String(r.user_id),
          name: String(r.name || r.user_id),
          avatar: typeof r.avatar === "string" && r.avatar ? r.avatar : null,
          created_at: Number(r.created_at || 0),
        }));

        return jsonResponse({
          ok: true,
          recommendations,
          watch_invites: watchInvites,
          friends,
          incoming_requests: incomingRequests,
          outgoing_requests: outgoingRequests,
          unread_recommendations_count: recommendations.filter((r) => !r.is_read).length,
          pending_friend_requests_count: incomingRequests.length,
          pending_watch_invites_count: watchInvites.length,
        }, 200, env);
      }

      if (request.method === "POST" && path === "/friends/request") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400, env);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return authErrorResponse(auth, env);
        }
        if (!env.DB) {
          return jsonResponse({ error: "Friends require D1 storage." }, 501, env);
        }
        await ensureD1Tables(env.DB);
        const targetInput = normalizeUsername(body?.target_username);
        if (!targetInput) {
          return jsonResponse({ error: "Username is required." }, 400, env);
        }
        const target = await findAccountByUsername(env, targetInput);
        if (!target) {
          return jsonResponse({ error: "User not found." }, 404, env);
        }
        const me = normalizeUsername(auth.user.id);
        const them = normalizeUsername(target.id);
        if (me === them) {
          return jsonResponse({ error: "You cannot add yourself as a friend." }, 400, env);
        }

        const existing = await env.DB.prepare(
          `SELECT id, requester_id, addressee_id, status
           FROM friendships
           WHERE (LOWER(TRIM(requester_id)) = ? AND LOWER(TRIM(addressee_id)) = ?)
              OR (LOWER(TRIM(requester_id)) = ? AND LOWER(TRIM(addressee_id)) = ?)
           LIMIT 1`,
        )
          .bind(me, them, them, me)
          .first();

        const nowSec = Math.floor(Date.now() / 1000);
        if (existing) {
          if (existing.status === "accepted") {
            return jsonResponse({ ok: true, status: "already_friends" }, 200, env);
          }
          if (normalizeUsername(existing.requester_id) === them) {
            // Mutual request: auto-accept immediately
            await env.DB.prepare(
              "UPDATE friendships SET status = 'accepted', updated_at = ? WHERE id = ?",
            )
              .bind(nowSec, existing.id)
              .run();
            return jsonResponse({ ok: true, status: "accepted" }, 200, env);
          }
          return jsonResponse({ ok: true, status: "already_pending" }, 200, env);
        }

        await env.DB.prepare(
          `INSERT INTO friendships (requester_id, addressee_id, status, created_at, updated_at)
           VALUES (?, ?, 'pending', ?, ?)`,
        )
          .bind(me, them, nowSec, nowSec)
          .run();
        return jsonResponse({ ok: true, status: "pending" }, 200, env);
      }

      if (request.method === "POST" && path === "/friends/respond") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400, env);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return authErrorResponse(auth, env);
        }
        if (!env.DB) {
          return jsonResponse({ error: "Friends require D1 storage." }, 501, env);
        }
        await ensureD1Tables(env.DB);
        const friendshipId = Number(body?.friendship_id || 0);
        const action = String(body?.action || "").trim().toLowerCase();
        if (!Number.isInteger(friendshipId) || friendshipId <= 0 || !["accept", "reject"].includes(action)) {
          return jsonResponse({ error: "Invalid friend request action." }, 400, env);
        }
        const me = normalizeUsername(auth.user.id);
        const row = await env.DB.prepare(
          "SELECT id, status FROM friendships WHERE id = ? AND LOWER(TRIM(addressee_id)) = ? LIMIT 1",
        )
          .bind(friendshipId, me)
          .first();
        if (!row) {
          return jsonResponse({ error: "Friend request not found." }, 404, env);
        }
        if (action === "accept") {
          const nowSec = Math.floor(Date.now() / 1000);
          await env.DB.prepare("UPDATE friendships SET status = 'accepted', updated_at = ? WHERE id = ?")
            .bind(nowSec, friendshipId)
            .run();
        } else {
          await env.DB.prepare("DELETE FROM friendships WHERE id = ?")
            .bind(friendshipId)
            .run();
        }
        return jsonResponse({ ok: true, action }, 200, env);
      }

      if (request.method === "POST" && path === "/friends/remove") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400, env);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return authErrorResponse(auth, env);
        }
        if (!env.DB) {
          return jsonResponse({ error: "Friends require D1 storage." }, 501, env);
        }
        await ensureD1Tables(env.DB);
        const friendId = normalizeUsername(body?.friend_id);
        if (!friendId) {
          return jsonResponse({ error: "Missing friend_id." }, 400, env);
        }
        const me = normalizeUsername(auth.user.id);
        await env.DB.prepare(
          `DELETE FROM friendships
           WHERE (LOWER(TRIM(requester_id)) = ? AND LOWER(TRIM(addressee_id)) = ?)
              OR (LOWER(TRIM(requester_id)) = ? AND LOWER(TRIM(addressee_id)) = ?)`,
        )
          .bind(me, friendId, friendId, me)
          .run();
        return jsonResponse({ ok: true }, 200, env);
      }

      if (request.method === "POST" && path === "/friends/library") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400, env);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return authErrorResponse(auth, env);
        }
        if (!env.DB) {
          return jsonResponse({ error: "Friends require D1 storage." }, 501, env);
        }
        await ensureD1Tables(env.DB);
        const friendId = normalizeUsername(body?.friend_id);
        if (!friendId) {
          return jsonResponse({ error: "Missing friend_id." }, 400, env);
        }
        const me = normalizeUsername(auth.user.id);
        const accepted = await env.DB.prepare(
          `SELECT 1 AS ok
           FROM friendships
           WHERE ((LOWER(TRIM(requester_id)) = ? AND LOWER(TRIM(addressee_id)) = ?)
               OR (LOWER(TRIM(requester_id)) = ? AND LOWER(TRIM(addressee_id)) = ?))
             AND status = 'accepted'
           LIMIT 1`,
        )
          .bind(me, friendId, friendId, me)
          .first();
        if (!accepted) {
          return jsonResponse(
            {
              error: "You can only view lists and collections of accepted friends.",
              code: "FORBIDDEN",
            },
            403,
            env,
          );
        }
        const friendAccount = await findAccountById(env, friendId);
        if (!friendAccount) {
          return jsonResponse({ error: "User not found." }, 404, env);
        }
        let row = await loadStateRow(env, friendAccount.id);
        if (!row && friendAccount.id !== friendId) {
          row = await loadStateRow(env, friendId);
        }
        const displayName = String(friendAccount.name || friendAccount.id);
        const avatarUrl =
          typeof friendAccount.avatar === "string" && friendAccount.avatar
            ? friendAccount.avatar
            : null;
        if (isProfileLockedFromState(row?.state)) {
          return jsonResponse(
            {
              ok: true,
              locked: true,
              profile: {
                id: friendId,
                username: friendId,
                display_name: displayName,
                avatar_url: avatarUrl,
              },
              friend: {
                id: friendId,
                name: displayName,
                avatar: avatarUrl,
              },
            },
            200,
            env,
          );
        }
        const excludedHistoryIds = extractExcludedFriendHistoryIds(row?.state?.library_json);
        const friendHistory = sanitizeFriendHistory(row?.state?.ani_hsts, excludedHistoryIds);
        return jsonResponse(
          {
            ok: true,
            locked: false,
            friend: {
              id: friendId,
              name: displayName,
              avatar: avatarUrl,
            },
            updated_at: Number(row?.updatedAt || 0),
            library: sanitizeFriendLibrary(row?.state?.library_json, friendHistory),
            history: friendHistory,
          },
          200,
          env,
        );
      }

      if (request.method === "POST" && path === "/recommendations/send") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400, env);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return authErrorResponse(auth, env);
        }
        if (!env.DB) {
          return jsonResponse({ error: "Recommendations require D1 storage." }, 501, env);
        }
        await ensureD1Tables(env.DB);

        const rawReceivers = Array.isArray(body?.receiver_ids) ? body.receiver_ids : [];
        const receiverIds = Array.from(
          new Set(rawReceivers.map(normalizeUsername).filter(Boolean)),
        ).slice(0, 25);
        if (receiverIds.length === 0) {
          return jsonResponse({ error: "Select at least one friend." }, 400, env);
        }

        const mediaId = String(body?.media_id || "").trim().slice(0, 128);
        const mediaType = String(body?.media_type || "").trim().toLowerCase();
        const title = truncateChars(String(body?.title || "").replace(/[\r\n]+/g, " ").trim(), 180);
        const rawPoster = body?.poster_url == null ? "" : String(body.poster_url).trim();
        const posterUrl = isValidHttpUrl(rawPoster) ? rawPoster : null;
        const cleanNote = truncateChars(
          String(body?.note || "").replace(/[\r\n]+/g, " ").trim(),
          MAX_REC_NOTE_CHARS,
        );

        if (!mediaId || !title || !VALID_MEDIA_TYPES.has(mediaType)) {
          return jsonResponse({ error: "Invalid media metadata for recommendation." }, 400, env);
        }

        const me = normalizeUsername(auth.user.id);
        const acceptedRows = await env.DB.prepare(
          `SELECT CASE WHEN LOWER(TRIM(requester_id)) = ? THEN LOWER(TRIM(addressee_id)) ELSE LOWER(TRIM(requester_id)) END AS peer_id
           FROM friendships
           WHERE (LOWER(TRIM(requester_id)) = ? OR LOWER(TRIM(addressee_id)) = ?)
             AND status = 'accepted'`,
        )
          .bind(me, me, me)
          .all();
        const acceptedSet = new Set(
          (acceptedRows?.results || []).map((r) => normalizeUsername(r.peer_id)),
        );
        const allowedReceivers = receiverIds.filter((rid) => rid !== me && acceptedSet.has(rid));
        if (allowedReceivers.length === 0) {
          return jsonResponse(
            { error: "You can only send recommendations to accepted friends.", code: "FORBIDDEN" },
            403,
            env,
          );
        }

        const nowSec = Math.floor(Date.now() / 1000);
        const pruneBefore = nowSec - THIRTY_DAYS_SECS;
        let sentCount = 0;
        let skippedCount = 0;

        for (const receiverId of allowedReceivers) {
          const ins = await env.DB.prepare(
            `INSERT OR IGNORE INTO recommendations
               (sender_id, receiver_id, media_id, media_type, title, poster_url, note, is_read, created_at)
             VALUES (?, ?, ?, ?, ?, ?, ?, 0, ?)`,
          )
            .bind(me, receiverId, mediaId, mediaType, title, posterUrl, cleanNote || null, nowSec)
            .run();
          if (Number(ins?.meta?.changes || 0) > 0) {
            sentCount += 1;
          } else {
            skippedCount += 1;
          }
          // Prune read recommendations older than 30 days and cap at latest 50 per receiver
          await env.DB.batch([
            env.DB.prepare(
              "DELETE FROM recommendations WHERE LOWER(TRIM(receiver_id)) = ? AND is_read = 1 AND created_at < ?",
            ).bind(receiverId, pruneBefore),
            env.DB.prepare(
              `DELETE FROM recommendations
               WHERE LOWER(TRIM(receiver_id)) = ?
                 AND id NOT IN (
                   SELECT id FROM recommendations
                   WHERE LOWER(TRIM(receiver_id)) = ?
                   ORDER BY created_at DESC, id DESC
                   LIMIT ?
                 )`,
            ).bind(receiverId, receiverId, MAX_RECS_PER_RECEIVER),
          ]);
        }

        return jsonResponse({
          ok: true,
          sent_count: sentCount,
          skipped_count: skippedCount,
        }, 200, env);
      }

      if (request.method === "POST" && path === "/recommendations/read") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400, env);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return authErrorResponse(auth, env);
        }
        if (!env.DB) {
          return jsonResponse({ error: "Recommendations require D1 storage." }, 501, env);
        }
        await ensureD1Tables(env.DB);
        const me = normalizeUsername(auth.user.id);
        const markAll = body?.mark_all === true;
        const ids = Array.isArray(body?.recommendation_ids)
          ? body.recommendation_ids.map((n) => Number(n)).filter((n) => Number.isInteger(n) && n > 0).slice(0, 50)
          : [];

        if (markAll) {
          await env.DB.prepare(
            "UPDATE recommendations SET is_read = 1 WHERE LOWER(TRIM(receiver_id)) = ? AND is_read = 0",
          )
            .bind(me)
            .run();
        } else if (ids.length > 0) {
          const placeholders = ids.map(() => "?").join(",");
          await env.DB.prepare(
            `UPDATE recommendations SET is_read = 1 WHERE LOWER(TRIM(receiver_id)) = ? AND id IN (${placeholders})`,
          )
            .bind(me, ...ids)
            .run();
        }
        const row = await env.DB.prepare(
          "SELECT COUNT(*) AS cnt FROM recommendations WHERE LOWER(TRIM(receiver_id)) = ? AND is_read = 0",
        )
          .bind(me)
          .first();
        return jsonResponse({
          ok: true,
          unread_recommendations_count: Number(row?.cnt || 0),
        }, 200, env);
      }

      if (request.method === "POST" && path === "/recommendations/delete") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400, env);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return authErrorResponse(auth, env);
        }
        if (!env.DB) {
          return jsonResponse({ error: "Recommendations require D1 storage." }, 501, env);
        }
        await ensureD1Tables(env.DB);
        const me = normalizeUsername(auth.user.id);
        const recId = Number(body?.recommendation_id || 0);
        if (!Number.isInteger(recId) || recId <= 0) {
          return jsonResponse({ error: "Invalid recommendation_id." }, 400, env);
        }
        await env.DB.prepare(
          "DELETE FROM recommendations WHERE id = ? AND LOWER(TRIM(receiver_id)) = ?",
        )
          .bind(recId, me)
          .run();
        const row = await env.DB.prepare(
          "SELECT COUNT(*) AS cnt FROM recommendations WHERE LOWER(TRIM(receiver_id)) = ? AND is_read = 0",
        )
          .bind(me)
          .first();
        return jsonResponse({
          ok: true,
          unread_recommendations_count: Number(row?.cnt || 0),
        }, 200, env);
      }

      // --- Watch Party Friend Invitations (2-Hour Ephemeral D1 Layer) ---

      if (request.method === "POST" && path === "/watchparty/invite") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400, env);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return authErrorResponse(auth, env);
        }
        if (!env.DB) {
          return jsonResponse({ error: "Watch Party invitations require D1 storage." }, 501, env);
        }
        await ensureD1Tables(env.DB);

        const roomId = String(body?.room_id || "").trim();
        if (!/^[A-Za-z0-9_-]{4,64}$/.test(roomId)) {
          return jsonResponse({ error: "Invalid room_id." }, 400, env);
        }

        const rawReceivers = Array.isArray(body?.receiver_ids) ? body.receiver_ids : [];
        const receiverIds = Array.from(
          new Set(rawReceivers.map(normalizeUsername).filter(Boolean)),
        ).slice(0, MAX_WATCH_INVITE_RECEIVERS);
        if (receiverIds.length === 0) {
          return jsonResponse({ error: "Select at least one friend." }, 400, env);
        }

        const mediaId = String(body?.media_id || "").trim().slice(0, 128);
        const mediaType = String(body?.media_type || "").trim().toLowerCase();
        const title = truncateChars(String(body?.title || "").replace(/[\r\n]+/g, " ").trim(), 180);
        const episodeLabel =
          body?.episode_label == null
            ? null
            : truncateChars(String(body.episode_label).replace(/[\r\n]+/g, " ").trim(), 64) || null;
        let episodeNumber = null;
        if (
          body?.episode_number !== null &&
          body?.episode_number !== undefined &&
          body?.episode_number !== ""
        ) {
          const parsedEp = Number(body.episode_number);
          if (Number.isFinite(parsedEp)) {
            episodeNumber = Math.trunc(parsedEp);
          }
        }
        const sourceId =
          body?.source_id == null
            ? null
            : truncateChars(String(body.source_id).replace(/[\r\n]+/g, " ").trim(), 160) || null;
        const rawPoster = body?.poster_url == null ? "" : String(body.poster_url).trim();
        const posterUrl = isValidHttpUrl(rawPoster) ? rawPoster : null;

        if (!mediaId || !title || !VALID_MEDIA_TYPES.has(mediaType)) {
          return jsonResponse({ error: "Invalid media metadata for Watch Party invitation." }, 400, env);
        }

        const me = normalizeUsername(auth.user.id);
        const acceptedRows = await env.DB.prepare(
          `SELECT CASE WHEN LOWER(TRIM(requester_id)) = ? THEN LOWER(TRIM(addressee_id)) ELSE LOWER(TRIM(requester_id)) END AS peer_id
           FROM friendships
           WHERE (LOWER(TRIM(requester_id)) = ? OR LOWER(TRIM(addressee_id)) = ?)
             AND status = 'accepted'`,
        )
          .bind(me, me, me)
          .all();
        const acceptedSet = new Set(
          (acceptedRows?.results || []).map((r) => normalizeUsername(r.peer_id)),
        );
        const allowedReceivers = receiverIds.filter((rid) => rid !== me && acceptedSet.has(rid));
        if (allowedReceivers.length === 0) {
          return jsonResponse(
            { error: "You can only invite accepted friends to a Watch Party.", code: "FORBIDDEN" },
            403,
            env,
          );
        }

        const nowSec = Math.floor(Date.now() / 1000);
        const expiresAt = nowSec + WATCH_INVITE_TTL_SECS;
        const stmts = [
          env.DB.prepare("DELETE FROM watch_invites WHERE expires_at <= ?").bind(nowSec),
        ];
        for (const receiverId of allowedReceivers) {
          stmts.push(
            env.DB.prepare(
              `INSERT INTO watch_invites
                 (room_id, sender_id, receiver_id, media_id, media_type, title, episode_label, episode_number, source_id, poster_url, created_at, expires_at)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
               ON CONFLICT(room_id, receiver_id) DO UPDATE SET
                 sender_id = excluded.sender_id,
                 media_id = excluded.media_id,
                 media_type = excluded.media_type,
                 title = excluded.title,
                 episode_label = excluded.episode_label,
                 episode_number = excluded.episode_number,
                 source_id = excluded.source_id,
                 poster_url = excluded.poster_url,
                 created_at = excluded.created_at,
                 expires_at = excluded.expires_at`,
            ).bind(
              roomId,
              me,
              receiverId,
              mediaId,
              mediaType,
              title,
              episodeLabel,
              episodeNumber,
              sourceId,
              posterUrl,
              nowSec,
              expiresAt,
            ),
          );
        }
        await env.DB.batch(stmts);

        return jsonResponse({
          ok: true,
          room_id: roomId,
          sent_count: allowedReceivers.length,
          expires_at: expiresAt,
        }, 200, env);
      }

      if (request.method === "POST" && path === "/watchparty/dismiss") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400, env);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return authErrorResponse(auth, env);
        }
        if (!env.DB) {
          return jsonResponse({ error: "Watch Party invitations require D1 storage." }, 501, env);
        }
        await ensureD1Tables(env.DB);
        const me = normalizeUsername(auth.user.id);
        const nowSec = Math.floor(Date.now() / 1000);
        const inviteId = Number(body?.invite_id ?? body?.id_invite ?? 0);
        const roomId = String(body?.room_id || "").trim();
        const cleanupRoom = body?.cleanup_room === true;

        if (Number.isInteger(inviteId) && inviteId > 0) {
          await env.DB.batch([
            env.DB.prepare(
              "DELETE FROM watch_invites WHERE id = ? AND LOWER(TRIM(receiver_id)) = ?",
            ).bind(inviteId, me),
            env.DB.prepare(
              "DELETE FROM watch_invites WHERE LOWER(TRIM(receiver_id)) = ? AND expires_at <= ?",
            ).bind(me, nowSec),
          ]);
        } else if (roomId) {
          const statements = [
            env.DB.prepare(
              "DELETE FROM watch_invites WHERE room_id = ? AND LOWER(TRIM(receiver_id)) = ?",
            ).bind(roomId, me),
            env.DB.prepare(
              "DELETE FROM watch_invites WHERE LOWER(TRIM(receiver_id)) = ? AND expires_at <= ?",
            ).bind(me, nowSec),
          ];
          if (cleanupRoom) {
            statements.unshift(
              env.DB.prepare(
                "DELETE FROM watch_invites WHERE room_id = ? AND LOWER(TRIM(sender_id)) = ?",
              ).bind(roomId, me),
            );
          }
          await env.DB.batch(statements);
        } else {
          return jsonResponse({ error: "Invalid invite_id or room_id." }, 400, env);
        }

        const row = await env.DB.prepare(
          "SELECT COUNT(*) AS cnt FROM watch_invites WHERE LOWER(TRIM(receiver_id)) = ? AND expires_at > ?",
        )
          .bind(me, nowSec)
          .first();
        return jsonResponse({
          ok: true,
          pending_watch_invites_count: Number(row?.cnt || 0),
        }, 200, env);
      }

      // --- Admin Broadcasts (Server-Side Admin Authorization) ---

      if (request.method === "POST" && path === "/admin/broadcast/publish") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400, env);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return authErrorResponse(auth, env);
        }
        if (!isAdminUser(auth.user, env)) {
          return jsonResponse({ error: "Admin privileges required.", code: "FORBIDDEN" }, 403, env);
        }
        if (!env.DB) {
          return jsonResponse({ error: "Broadcasts require D1 storage." }, 501, env);
        }
        await ensureD1Tables(env.DB);

        const title = truncateChars(String(body?.title || "").replace(/[\r\n]+/g, " ").trim(), 120);
        const msgBody = truncateChars(String(body?.body || "").trim(), 2000);
        const actionLabel = truncateChars(
          String(body?.action_label || "").replace(/[\r\n]+/g, " ").trim(),
          40,
        );
        const rawActionUrl = String(body?.action_url || "").trim();
        if (!title || !msgBody) {
          return jsonResponse({ error: "Broadcast title and message body are required." }, 400, env);
        }
        if (rawActionUrl && !isValidHttpUrl(rawActionUrl)) {
          return jsonResponse({ error: "Action URL must start with http:// or https://." }, 400, env);
        }
        const finalLabel = rawActionUrl ? (actionLabel || "Open Link") : null;
        const finalUrl = rawActionUrl || null;
        const nowSec = Math.floor(Date.now() / 1000);

        await env.DB.prepare("UPDATE broadcasts SET is_active = 0 WHERE is_active = 1").run();
        const ins = await env.DB.prepare(
          `INSERT INTO broadcasts (title, body, action_label, action_url, is_active, created_at)
           VALUES (?, ?, ?, ?, 1, ?)`,
        )
          .bind(title, msgBody, finalLabel, finalUrl, nowSec)
          .run();
        const insertedRow = await env.DB.prepare(
          "SELECT id, title, body, action_label, action_url, created_at FROM broadcasts WHERE id = ?",
        )
          .bind(Number(ins?.meta?.last_row_id || 0))
          .first();

        return jsonResponse({
          ok: true,
          broadcast: mapBroadcastRow(insertedRow) || {
            id: Number(ins?.meta?.last_row_id || nowSec),
            title,
            body: msgBody,
            action_label: finalLabel,
            action_url: finalUrl,
            created_at: nowSec,
          },
        }, 200, env);
      }

      if (request.method === "POST" && path === "/admin/broadcast/clear") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400, env);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return authErrorResponse(auth, env);
        }
        if (!isAdminUser(auth.user, env)) {
          return jsonResponse({ error: "Admin privileges required.", code: "FORBIDDEN" }, 403, env);
        }
        if (!env.DB) {
          return jsonResponse({ error: "Broadcasts require D1 storage." }, 501, env);
        }
        await ensureD1Tables(env.DB);
        await env.DB.prepare("UPDATE broadcasts SET is_active = 0 WHERE is_active = 1").run();
        return jsonResponse({ ok: true }, 200, env);
      }

      return jsonResponse({ error: "Not found" }, 404, env);
    } catch (err) {
      if (err instanceof BootstrapSecretError) {
        return jsonResponse({ error: err.message, code: "BOOTSTRAP_ERROR" }, 500, env);
      }
      return jsonResponse({ error: "Internal server error", code: "SERVER_ERROR" }, 500, env);
    }
  },
};
