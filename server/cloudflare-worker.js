// Ani-GUI Free Cloud Sync Server (Cloudflare Workers + D1 / KV)
// Targets live Cloudflare D1 tables (`accounts`, `states`, `friendships`, `recommendations`, `broadcasts`)
// via binding `DB`, with seamless fallback to KV (`ANI_SYNC`) for accounts/states.
// Required Worker Secret when bootstrapping a fresh empty database: ADMIN_BOOTSTRAP_PIN (or ADMIN_BOOTSTRAP_PIN_HASH).

const CORS_HEADERS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
  "Access-Control-Allow-Headers": "Content-Type",
};

const NORMAL_WRITE_THROTTLE_SECS = 60;
const THIRTY_DAYS_SECS = 30 * 24 * 60 * 60;
const MAX_RECS_PER_RECEIVER = 50;
const MAX_REC_NOTE_CHARS = 80;
const VALID_MEDIA_TYPES = new Set(["anime", "series", "movie"]);
const initializedDbs = new WeakSet();

class BootstrapSecretError extends Error {
  constructor(message) {
    super(message);
    this.name = "BootstrapSecretError";
  }
}

function jsonResponse(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      ...CORS_HEADERS,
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
  if (Boolean(user.is_admin)) return true;
  const uid = normalizeUsername(user.id);
  const uname = normalizeUsername(user.name);
  const envAdmins = getEnvAdminUsernames(env);
  if (envAdmins) {
    return envAdmins.has(uid) || envAdmins.has(uname);
  }
  const defaultAdminId = normalizeUsername(env?.ADMIN_USER_ID || "keera") || "keera";
  return uid === defaultAdminId || uid === "keera";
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

async function verifyPinAgainstUser(user, pin) {
  const storedHash = normalizeHash(user.pin_hash);
  if (!storedHash) return false;
  const candidates = [
    await sha256Hex(`ani-gui-pin-v1:${user.id}:${pin}`),
  ];
  const normId = normalizeUsername(user.id);
  if (normId && normId !== user.id) {
    candidates.push(await sha256Hex(`ani-gui-pin-v1:${normId}:${pin}`));
  }
  const trimmedId = String(user.id || "").trim();
  if (trimmedId && trimmedId !== user.id && trimmedId !== normId) {
    candidates.push(await sha256Hex(`ani-gui-pin-v1:${trimmedId}:${pin}`));
  }
  return candidates.some((c) => constantTimeEqual(normalizeHash(c), storedHash));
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
  ]);
  initializedDbs.add(db);
}

async function defaultSeedAccounts(env) {
  const adminId = normalizeUsername(env.ADMIN_USER_ID || "keera") || "keera";
  const adminName = String(env.ADMIN_USER_NAME || "Keera").trim() || "Keera";
  const secretHash = normalizeHash(env.ADMIN_BOOTSTRAP_PIN_HASH || "");
  const secretPin = normalizeDigits(env.ADMIN_BOOTSTRAP_PIN || "");

  let pinHash = "";
  if (/^[a-f0-9]{64}$/.test(secretHash)) {
    pinHash = secretHash;
  } else if (secretPin.length >= 4) {
    pinHash = await sha256Hex(`ani-gui-pin-v1:${adminId}:${secretPin}`);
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

async function loadAccounts(env) {
  if (env.DB) {
    await ensureD1Tables(env.DB);
    const res = await env.DB.prepare(
      "SELECT id, name, is_admin, pin_hash, using_default_pin, avatar, updated_at FROM accounts",
    ).all();
    const rows = Array.isArray(res?.results) ? res.results : [];
    if (rows.length > 0) {
      return {
        accounts: rows.map(mapAccountRow),
        seeded: false,
      };
    }
    return { accounts: await defaultSeedAccounts(env), seeded: true };
  }

  const stored = await env.ANI_SYNC.get("accounts", "json");
  if (Array.isArray(stored) && stored.length > 0) {
    return {
      accounts: stored.map(mapAccountRow),
      seeded: false,
    };
  }
  return { accounts: await defaultSeedAccounts(env), seeded: true };
}

async function findAccountByUsername(env, rawUsername) {
  const needle = normalizeUsername(rawUsername);
  if (!needle) return null;
  if (env.DB) {
    await ensureD1Tables(env.DB);
    const row = await env.DB.prepare(
      `SELECT id, name, is_admin, pin_hash, using_default_pin, avatar, updated_at
       FROM accounts
       WHERE LOWER(TRIM(id)) = ? OR LOWER(TRIM(name)) = ?
       LIMIT 1`,
    )
      .bind(needle, needle)
      .first();
    if (row) return mapAccountRow(row);
    // Fallback if accounts table is empty and needs bootstrap seed
    const { accounts, seeded } = await loadAccounts(env);
    if (seeded) {
      return (
        accounts.find(
          (u) =>
            normalizeUsername(u.id) === needle ||
            normalizeUsername(u.name) === needle,
        ) || null
      );
    }
    return null;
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

async function findAccountById(env, rawId) {
  const needle = normalizeUsername(rawId);
  if (!needle) return null;
  if (env.DB) {
    await ensureD1Tables(env.DB);
    const row = await env.DB.prepare(
      `SELECT id, name, is_admin, pin_hash, using_default_pin, avatar, updated_at
       FROM accounts
       WHERE LOWER(TRIM(id)) = ?
       LIMIT 1`,
    )
      .bind(needle)
      .first();
    if (row) return mapAccountRow(row);
    const { accounts, seeded } = await loadAccounts(env);
    if (seeded) {
      return accounts.find((u) => normalizeUsername(u.id) === needle) || null;
    }
    return null;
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
      errorStatus: 401,
      errorCode: "INVALID_CREDENTIALS",
      errorMessage: "Unauthorized",
    };
  }
  const user = await findAccountById(env, idNorm);
  if (!user) {
    return {
      user: null,
      errorStatus: 404,
      errorCode: "USER_NOT_FOUND",
      errorMessage: "User not found",
    };
  }
  if (!constantTimeEqual(normalizeHash(user.pin_hash), hashNorm)) {
    return {
      user: null,
      errorStatus: 401,
      errorCode: "INVALID_CREDENTIALS",
      errorMessage: "Unauthorized",
    };
  }
  return { user, errorStatus: 200, errorCode: null, errorMessage: null };
}

async function upsertAccountsD1(db, accounts) {
  for (const u of accounts) {
    await db
      .prepare(
        `INSERT INTO accounts (id, name, is_admin, pin_hash, using_default_pin, avatar, updated_at)
         VALUES (?, ?, ?, ?, ?, ?, ?)
         ON CONFLICT(id) DO UPDATE SET
           name = excluded.name,
           is_admin = excluded.is_admin,
           pin_hash = excluded.pin_hash,
           using_default_pin = excluded.using_default_pin,
           avatar = excluded.avatar,
           updated_at = excluded.updated_at`,
      )
      .bind(
        String(u.id),
        String(u.name || u.id),
        u.is_admin ? 1 : 0,
        normalizeHash(u.pin_hash || ""),
        u.using_default_pin ? 1 : 0,
        typeof u.avatar === "string" && u.avatar ? u.avatar : null,
        Number(u.updated_at || 0),
      )
      .run();
  }
}

async function updateAccountAvatar(env, accounts, seeded, id, avatar, nowSec) {
  const needle = normalizeUsername(id);
  const user = accounts.find((u) => normalizeUsername(u.id) === needle);
  if (!user) return null;
  user.avatar = avatar && avatar.trim() ? avatar : null;
  user.updated_at = nowSec;

  if (env.DB) {
    await ensureD1Tables(env.DB);
    if (seeded) {
      await upsertAccountsD1(env.DB, accounts);
    } else {
      await env.DB.prepare("UPDATE accounts SET avatar = ?, updated_at = ? WHERE id = ?")
        .bind(user.avatar, nowSec, user.id)
        .run();
    }
  } else {
    await env.ANI_SYNC.put("accounts", JSON.stringify(accounts));
  }
  return user;
}

async function updateAccountPin(env, accounts, seeded, id, newPinHash, nowSec) {
  const needle = normalizeUsername(id);
  const user = accounts.find((u) => normalizeUsername(u.id) === needle);
  if (!user) return null;
  user.pin_hash = normalizeHash(newPinHash);
  user.using_default_pin = false;
  user.updated_at = nowSec;

  if (env.DB) {
    await ensureD1Tables(env.DB);
    if (seeded) {
      await upsertAccountsD1(env.DB, accounts);
    } else {
      await env.DB.prepare(
        "UPDATE accounts SET pin_hash = ?, using_default_pin = 0, updated_at = ? WHERE id = ?",
      )
        .bind(user.pin_hash, nowSec, user.id)
        .run();
    }
  } else {
    await env.ANI_SYNC.put("accounts", JSON.stringify(accounts));
  }
  return user;
}

async function replaceAllAccounts(env, currentAccounts, sanitizedAccounts) {
  const nextIds = new Set(sanitizedAccounts.map((u) => u.id));
  if (env.DB) {
    await ensureD1Tables(env.DB);
    for (const oldUser of currentAccounts) {
      if (!nextIds.has(oldUser.id)) {
        await env.DB.prepare("DELETE FROM states WHERE profile_id = ?")
          .bind(oldUser.id)
          .run();
        await env.DB.prepare("DELETE FROM accounts WHERE id = ?")
          .bind(oldUser.id)
          .run();
      }
    }
    await upsertAccountsD1(env.DB, sanitizedAccounts);
    return;
  }

  for (const oldUser of currentAccounts) {
    if (!nextIds.has(oldUser.id)) {
      await env.ANI_SYNC.delete(`state:${oldUser.id}`);
    }
  }
  await env.ANI_SYNC.put("accounts", JSON.stringify(sanitizedAccounts));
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
      active_broadcast: null,
    };
  }
  await ensureD1Tables(env.DB);
  const uid = normalizeUsername(userId);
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
  ]);

  const unreadCount = Number(results[0]?.results?.[0]?.cnt || 0);
  const pendingCount = Number(results[1]?.results?.[0]?.cnt || 0);
  const broadcastRow = results[2]?.results?.[0] || null;
  return {
    unread_recommendations_count: unreadCount,
    pending_friend_requests_count: pendingCount,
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
      return new Response(null, { status: 204, headers: CORS_HEADERS });
    }

    if (!env.DB && !env.ANI_SYNC) {
      return jsonResponse(
        { error: "Missing storage binding (DB for D1 or ANI_SYNC for KV) in Cloudflare Worker settings." },
        500,
      );
    }

    const url = new URL(request.url);
    const path = url.pathname.replace(/\/+$/, "") || "/";

    try {
      if (request.method === "GET" && path === "/health") {
        return jsonResponse({
          ok: true,
          service: "ani-gui-sync",
          storage: env.DB ? "D1-optimized" : "kv",
          throttle_sec: NORMAL_WRITE_THROTTLE_SECS,
          schema_version: 3,
        });
      }

      if (request.method === "GET" && path === "/profiles") {
        const { accounts } = await loadAccounts(env);
        return jsonResponse({
          profiles: accounts.map((u) => toPublicProfile(u, env)),
        });
      }

      if (request.method === "POST" && path === "/login") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400);
        }
        const id = normalizeUsername(body?.id);
        const pinHash = normalizeHash(body?.pin_hash);
        const username = normalizeUsername(body?.username);
        const pin = normalizeDigits(body?.pin);

        let user = null;
        let valid = false;

        if (username && pin) {
          if (!/^[0-9]{4}$/.test(pin)) {
            return jsonResponse(
              { error: "Invalid username or password.", code: "INVALID_CREDENTIALS" },
              401,
            );
          }
          user = await findAccountByUsername(env, username);
          if (user) {
            valid = await verifyPinAgainstUser(user, pin);
          }
        } else if (id && pinHash) {
          user = await findAccountById(env, id);
          valid = Boolean(user && constantTimeEqual(normalizeHash(user.pin_hash), pinHash));
        }

        if (!user || !valid) {
          return jsonResponse(
            { error: "Invalid username or password.", code: "INVALID_CREDENTIALS" },
            401,
          );
        }
        const row = await loadStateRow(env, user.id);
        const meta = await loadStartupMeta(env, user.id);
        return jsonResponse({
          ok: true,
          profile: toPublicProfile(user, env),
          state: row ? row.state : null,
          ...meta,
        });
      }

      if (request.method === "POST" && path === "/state/get") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return jsonResponse({ error: auth.errorMessage, code: auth.errorCode }, auth.errorStatus);
        }
        const row = await loadStateRow(env, auth.user.id);
        const meta = await loadStartupMeta(env, auth.user.id);
        return jsonResponse({
          ok: true,
          profile: toPublicProfile(auth.user, env),
          state: row ? row.state : null,
          ...meta,
        });
      }

      if (request.method === "POST" && path === "/state/put") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400);
        }
        const state = body?.state;
        const force = body?.force === true;
        const hasBaseRev = body?.base_rev !== undefined && body?.base_rev !== null;
        const baseRev = hasBaseRev ? Number(body.base_rev) : null;
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return jsonResponse({ error: auth.errorMessage, code: auth.errorCode }, auth.errorStatus);
        }
        if (!state || typeof state !== "object") {
          return jsonResponse({ error: "Missing state payload", code: "BAD_REQUEST" }, 400);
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
              state: existing,
            },
            409,
          );
        }

        const nowSec = Math.floor(Date.now() / 1000);
        const lastWriteSec = Number(
          existing?.server_written_at || existingRow?.updatedAt || existing?.updated_at || 0,
        );
        const elapsedSec = nowSec - lastWriteSec;
        if (
          !force &&
          existing &&
          lastWriteSec > 0 &&
          elapsedSec >= 0 &&
          elapsedSec < NORMAL_WRITE_THROTTLE_SECS
        ) {
          return jsonResponse({
            ok: true,
            throttled: true,
            rev: existingRev,
            updated_at: Number(existing.updated_at || lastWriteSec),
            retry_after_sec: Math.max(1, NORMAL_WRITE_THROTTLE_SECS - elapsedSec),
          });
        }

        const newRev = existingRev + 1;
        const updatedAt = Number(state.updated_at || nowSec);
        const schemaVersion = Number(state.schema_version || 2);
        state.profile_id = user.id;
        state.schema_version = schemaVersion;
        state.rev = newRev;
        state.updated_at = updatedAt;

        await saveStateRow(env, user.id, state, newRev, schemaVersion, nowSec);
        return jsonResponse({
          ok: true,
          throttled: false,
          rev: newRev,
          updated_at: updatedAt,
        });
      }

      if (request.method === "POST" && path === "/profile/avatar") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400);
        }
        const avatar = body?.avatar == null ? null : String(body.avatar);
        if (avatar !== null && avatar.length > 160000) {
          return jsonResponse({ error: "Profile photo is too large" }, 400);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return jsonResponse({ error: auth.errorMessage, code: auth.errorCode }, auth.errorStatus);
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
        return jsonResponse({ ok: true, profile: toPublicProfile(updated, env) });
      }

      if (request.method === "POST" && path === "/profile/pin") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400);
        }
        const newPinHash = normalizeHash(body?.new_pin_hash);
        if (!/^[a-f0-9]{64}$/.test(newPinHash)) {
          return jsonResponse({ error: "Invalid new PIN hash" }, 400);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          const msg = auth.errorStatus === 401 ? "Current PIN verification failed" : auth.errorMessage;
          return jsonResponse({ error: msg, code: auth.errorCode }, auth.errorStatus);
        }
        const { accounts, seeded } = await loadAccounts(env);
        const updated = await updateAccountPin(
          env,
          accounts,
          seeded,
          auth.user.id,
          newPinHash,
          Math.floor(Date.now() / 1000),
        );
        return jsonResponse({ ok: true, profile: toPublicProfile(updated, env) });
      }

      if (request.method === "POST" && path === "/admin/accounts") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400);
        }
        const adminIdInput = normalizeUsername(body?.id);
        const adminPinHash = normalizeHash(body?.pin_hash || body?.admin_pin_hash);
        const incoming = body?.accounts;
        if (!Array.isArray(incoming) || incoming.length === 0) {
          return jsonResponse({ error: "Accounts list cannot be empty" }, 400);
        }

        const { accounts: current } = await loadAccounts(env);
        const adminId = normalizeUsername(env.ADMIN_USER_ID || "keera") || "keera";
        let authorizedAdmin = null;
        if (adminIdInput && adminPinHash) {
          const candidate = current.find((u) => normalizeUsername(u.id) === adminIdInput);
          if (
            candidate &&
            isAdminUser(candidate, env) &&
            constantTimeEqual(normalizeHash(candidate.pin_hash), adminPinHash)
          ) {
            authorizedAdmin = candidate;
          }
        } else if (adminPinHash) {
          authorizedAdmin = current.find(
            (u) =>
              isAdminUser(u, env) &&
              constantTimeEqual(normalizeHash(u.pin_hash), adminPinHash),
          );
        }
        if (!authorizedAdmin) {
          return jsonResponse({ error: "Admin PIN verification failed", code: "FORBIDDEN" }, 403);
        }

        const existingIdMap = new Map(current.map((u) => [normalizeUsername(u.id), u.id]));
        const seenIds = new Set();
        const sanitized = [];
        for (const u of incoming) {
          if (!u || typeof u.id !== "string" || !u.id.trim()) continue;
          const normId = normalizeUsername(u.id);
          if (!normId || seenIds.has(normId)) continue;
          seenIds.add(normId);
          const finalId = existingIdMap.get(normId) || normId;
          const displayName = String(u.name || u.id).trim() || finalId;
          sanitized.push({
            id: finalId,
            name: displayName,
            is_admin:
              normId === adminId ||
              normId === "keera" ||
              Boolean(u.is_admin) ||
              isAdminUser({ id: finalId, name: displayName, is_admin: u.is_admin }, env),
            pin_hash: normalizeHash(u.pin_hash || ""),
            using_default_pin: Boolean(u.using_default_pin),
            avatar: typeof u.avatar === "string" && u.avatar ? u.avatar : null,
            updated_at: Number(u.updated_at || Math.floor(Date.now() / 1000)),
          });
        }

        if (!sanitized.some((u) => normalizeUsername(u.id) === adminId || normalizeUsername(u.id) === "keera")) {
          return jsonResponse({ error: `Admin account '${adminId}' is required` }, 400);
        }

        await replaceAllAccounts(env, current, sanitized);
        return jsonResponse({ ok: true, count: sanitized.length });
      }

      // --- Friends & Recommendations (Privacy-First, No Chat) ---

      if (request.method === "POST" && path === "/social/inbox") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return jsonResponse({ error: auth.errorMessage, code: auth.errorCode }, auth.errorStatus);
        }
        if (!env.DB) {
          return jsonResponse({ error: "Friends & Recommendations require D1 storage." }, 501);
        }
        await ensureD1Tables(env.DB);
        const me = normalizeUsername(auth.user.id);

        const [recsRes, friendsRes, incRes, outRes] = await env.DB.batch([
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
          friends,
          incoming_requests: incomingRequests,
          outgoing_requests: outgoingRequests,
          unread_recommendations_count: recommendations.filter((r) => !r.is_read).length,
          pending_friend_requests_count: incomingRequests.length,
        });
      }

      if (request.method === "POST" && path === "/friends/request") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return jsonResponse({ error: auth.errorMessage, code: auth.errorCode }, auth.errorStatus);
        }
        if (!env.DB) {
          return jsonResponse({ error: "Friends require D1 storage." }, 501);
        }
        await ensureD1Tables(env.DB);
        const targetInput = normalizeUsername(body?.target_username);
        if (!targetInput) {
          return jsonResponse({ error: "Username is required." }, 400);
        }
        const target = await findAccountByUsername(env, targetInput);
        if (!target) {
          return jsonResponse({ error: "User not found." }, 404);
        }
        const me = normalizeUsername(auth.user.id);
        const them = normalizeUsername(target.id);
        if (me === them) {
          return jsonResponse({ error: "You cannot add yourself as a friend." }, 400);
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
            return jsonResponse({ ok: true, status: "already_friends" });
          }
          if (normalizeUsername(existing.requester_id) === them) {
            // Mutual request: auto-accept immediately
            await env.DB.prepare(
              "UPDATE friendships SET status = 'accepted', updated_at = ? WHERE id = ?",
            )
              .bind(nowSec, existing.id)
              .run();
            return jsonResponse({ ok: true, status: "accepted" });
          }
          return jsonResponse({ ok: true, status: "already_pending" });
        }

        await env.DB.prepare(
          `INSERT INTO friendships (requester_id, addressee_id, status, created_at, updated_at)
           VALUES (?, ?, 'pending', ?, ?)`,
        )
          .bind(me, them, nowSec, nowSec)
          .run();
        return jsonResponse({ ok: true, status: "pending" });
      }

      if (request.method === "POST" && path === "/friends/respond") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return jsonResponse({ error: auth.errorMessage, code: auth.errorCode }, auth.errorStatus);
        }
        if (!env.DB) {
          return jsonResponse({ error: "Friends require D1 storage." }, 501);
        }
        await ensureD1Tables(env.DB);
        const friendshipId = Number(body?.friendship_id || 0);
        const action = String(body?.action || "").trim().toLowerCase();
        if (!Number.isInteger(friendshipId) || friendshipId <= 0 || !["accept", "reject"].includes(action)) {
          return jsonResponse({ error: "Invalid friend request action." }, 400);
        }
        const me = normalizeUsername(auth.user.id);
        const row = await env.DB.prepare(
          "SELECT id, status FROM friendships WHERE id = ? AND LOWER(TRIM(addressee_id)) = ? LIMIT 1",
        )
          .bind(friendshipId, me)
          .first();
        if (!row) {
          return jsonResponse({ error: "Friend request not found." }, 404);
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
        return jsonResponse({ ok: true, action });
      }

      if (request.method === "POST" && path === "/friends/remove") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return jsonResponse({ error: auth.errorMessage, code: auth.errorCode }, auth.errorStatus);
        }
        if (!env.DB) {
          return jsonResponse({ error: "Friends require D1 storage." }, 501);
        }
        await ensureD1Tables(env.DB);
        const friendId = normalizeUsername(body?.friend_id);
        if (!friendId) {
          return jsonResponse({ error: "Missing friend_id." }, 400);
        }
        const me = normalizeUsername(auth.user.id);
        await env.DB.prepare(
          `DELETE FROM friendships
           WHERE (LOWER(TRIM(requester_id)) = ? AND LOWER(TRIM(addressee_id)) = ?)
              OR (LOWER(TRIM(requester_id)) = ? AND LOWER(TRIM(addressee_id)) = ?)`,
        )
          .bind(me, friendId, friendId, me)
          .run();
        return jsonResponse({ ok: true });
      }

      if (request.method === "POST" && path === "/recommendations/send") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return jsonResponse({ error: auth.errorMessage, code: auth.errorCode }, auth.errorStatus);
        }
        if (!env.DB) {
          return jsonResponse({ error: "Recommendations require D1 storage." }, 501);
        }
        await ensureD1Tables(env.DB);

        const rawReceivers = Array.isArray(body?.receiver_ids) ? body.receiver_ids : [];
        const receiverIds = Array.from(
          new Set(rawReceivers.map(normalizeUsername).filter(Boolean)),
        ).slice(0, 25);
        if (receiverIds.length === 0) {
          return jsonResponse({ error: "Select at least one friend." }, 400);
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
          return jsonResponse({ error: "Invalid media metadata for recommendation." }, 400);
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
              "DELETE FROM recommendations WHERE receiver_id = ? AND is_read = 1 AND created_at < ?",
            ).bind(receiverId, pruneBefore),
            env.DB.prepare(
              `DELETE FROM recommendations
               WHERE receiver_id = ?
                 AND id NOT IN (
                   SELECT id FROM recommendations
                   WHERE receiver_id = ?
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
        });
      }

      if (request.method === "POST" && path === "/recommendations/read") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return jsonResponse({ error: auth.errorMessage, code: auth.errorCode }, auth.errorStatus);
        }
        if (!env.DB) {
          return jsonResponse({ error: "Recommendations require D1 storage." }, 501);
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
        });
      }

      if (request.method === "POST" && path === "/recommendations/delete") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return jsonResponse({ error: auth.errorMessage, code: auth.errorCode }, auth.errorStatus);
        }
        if (!env.DB) {
          return jsonResponse({ error: "Recommendations require D1 storage." }, 501);
        }
        await ensureD1Tables(env.DB);
        const me = normalizeUsername(auth.user.id);
        const recId = Number(body?.recommendation_id || 0);
        if (!Number.isInteger(recId) || recId <= 0) {
          return jsonResponse({ error: "Invalid recommendation_id." }, 400);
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
        });
      }

      // --- Admin Broadcasts (Server-Side Admin Authorization) ---

      if (request.method === "POST" && path === "/admin/broadcast/publish") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return jsonResponse({ error: auth.errorMessage, code: auth.errorCode }, auth.errorStatus);
        }
        if (!isAdminUser(auth.user, env)) {
          return jsonResponse({ error: "Admin privileges required.", code: "FORBIDDEN" }, 403);
        }
        if (!env.DB) {
          return jsonResponse({ error: "Broadcasts require D1 storage." }, 501);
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
          return jsonResponse({ error: "Broadcast title and message body are required." }, 400);
        }
        if (rawActionUrl && !isValidHttpUrl(rawActionUrl)) {
          return jsonResponse({ error: "Action URL must start with http:// or https://." }, 400);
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
        });
      }

      if (request.method === "POST" && path === "/admin/broadcast/clear") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body", code: "BAD_REQUEST" }, 400);
        }
        const auth = await authenticateUser(env, body?.id, body?.pin_hash);
        if (!auth.user) {
          return jsonResponse({ error: auth.errorMessage, code: auth.errorCode }, auth.errorStatus);
        }
        if (!isAdminUser(auth.user, env)) {
          return jsonResponse({ error: "Admin privileges required.", code: "FORBIDDEN" }, 403);
        }
        if (!env.DB) {
          return jsonResponse({ error: "Broadcasts require D1 storage." }, 501);
        }
        await ensureD1Tables(env.DB);
        await env.DB.prepare("UPDATE broadcasts SET is_active = 0 WHERE is_active = 1").run();
        return jsonResponse({ ok: true });
      }

      return jsonResponse({ error: "Not found" }, 404);
    } catch (err) {
      if (err instanceof BootstrapSecretError) {
        return jsonResponse({ error: err.message, code: "BOOTSTRAP_ERROR" }, 500);
      }
      return jsonResponse({ error: "Internal server error", code: "SERVER_ERROR" }, 500);
    }
  },
};
