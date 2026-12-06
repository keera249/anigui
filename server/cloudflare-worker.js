// Ani-GUI Free Cloud Sync Server (Cloudflare Workers + D1 / KV)
// Targets live Cloudflare D1 tables (`accounts`, `states`) via binding `DB`, with seamless fallback to KV (`ANI_SYNC`).
// Required Worker Secret when bootstrapping a fresh empty database: ADMIN_BOOTSTRAP_PIN (or ADMIN_BOOTSTRAP_PIN_HASH).

const CORS_HEADERS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
  "Access-Control-Allow-Headers": "Content-Type",
};

const NORMAL_WRITE_THROTTLE_SECS = 60;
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

async function sha256Hex(text) {
  const buf = await crypto.subtle.digest(
    "SHA-256",
    new TextEncoder().encode(text),
  );
  return Array.from(new Uint8Array(buf))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

async function ensureD1Tables(db) {
  if (initializedDbs.has(db)) return;
  await db
    .prepare(
      `CREATE TABLE IF NOT EXISTS accounts (
        id TEXT PRIMARY KEY,
        name TEXT NOT NULL,
        is_admin INTEGER NOT NULL DEFAULT 0,
        pin_hash TEXT NOT NULL,
        using_default_pin INTEGER NOT NULL DEFAULT 0,
        avatar TEXT,
        updated_at INTEGER NOT NULL DEFAULT 0
      )`,
    )
    .run();
  await db
    .prepare(
      `CREATE TABLE IF NOT EXISTS states (
        profile_id TEXT PRIMARY KEY,
        data TEXT NOT NULL,
        rev INTEGER NOT NULL DEFAULT 0,
        schema_version INTEGER NOT NULL DEFAULT 2,
        updated_at INTEGER NOT NULL DEFAULT 0
      )`,
    )
    .run();
  initializedDbs.add(db);
}

async function defaultSeedAccounts(env) {
  const adminId = String(env.ADMIN_USER_ID || "keera").trim() || "keera";
  const adminName = String(env.ADMIN_USER_NAME || "Keera").trim() || "Keera";
  const secretHash = String(env.ADMIN_BOOTSTRAP_PIN_HASH || "").trim().toLowerCase();
  const secretPin = String(env.ADMIN_BOOTSTRAP_PIN || "").trim();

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

function toPublicProfile(user) {
  return {
    id: user.id,
    name: user.name,
    is_admin: Boolean(user.is_admin || user.id === "keera"),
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
        accounts: rows.map((r) => ({
          id: String(r.id),
          name: String(r.name || r.id),
          is_admin: Boolean(r.is_admin),
          pin_hash: String(r.pin_hash || ""),
          using_default_pin: Boolean(r.using_default_pin),
          avatar: typeof r.avatar === "string" && r.avatar ? r.avatar : null,
          updated_at: Number(r.updated_at || 0),
        })),
        seeded: false,
      };
    }
    return { accounts: await defaultSeedAccounts(env), seeded: true };
  }

  const stored = await env.ANI_SYNC.get("accounts", "json");
  if (Array.isArray(stored) && stored.length > 0) {
    return { accounts: stored, seeded: false };
  }
  return { accounts: await defaultSeedAccounts(env), seeded: true };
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
        String(u.pin_hash || ""),
        u.using_default_pin ? 1 : 0,
        typeof u.avatar === "string" && u.avatar ? u.avatar : null,
        Number(u.updated_at || 0),
      )
      .run();
  }
}

async function updateAccountAvatar(env, accounts, seeded, id, avatar, nowSec) {
  const user = accounts.find((u) => u.id === id);
  if (!user) return null;
  user.avatar = avatar && avatar.trim() ? avatar : null;
  user.updated_at = nowSec;

  if (env.DB) {
    await ensureD1Tables(env.DB);
    if (seeded) {
      await upsertAccountsD1(env.DB, accounts);
    } else {
      await env.DB.prepare("UPDATE accounts SET avatar = ?, updated_at = ? WHERE id = ?")
        .bind(user.avatar, nowSec, id)
        .run();
    }
  } else {
    await env.ANI_SYNC.put("accounts", JSON.stringify(accounts));
  }
  return user;
}

async function updateAccountPin(env, accounts, seeded, id, newPinHash, nowSec) {
  const user = accounts.find((u) => u.id === id);
  if (!user) return null;
  user.pin_hash = newPinHash.toLowerCase();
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
        .bind(user.pin_hash, nowSec, id)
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
          schema_version: 2,
        });
      }

      if (request.method === "GET" && path === "/profiles") {
        const { accounts } = await loadAccounts(env);
        return jsonResponse({
          profiles: accounts.map(toPublicProfile),
        });
      }

      if (request.method === "POST" && path === "/login") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body" }, 400);
        }
        const { accounts } = await loadAccounts(env);
        const id = String(body?.id || "").trim();
        const pinHash = String(body?.pin_hash || "").trim();
        const username = String(body?.username || "").trim();
        const pin = String(body?.pin || "").trim();

        let user = null;
        let valid = false;

        if (username && pin) {
          const needle = username.toLowerCase();
          user = accounts.find(
            (u) =>
              String(u.id || "").toLowerCase() === needle ||
              String(u.name || "").trim().toLowerCase() === needle,
          );
          if (user) {
            const computed = await sha256Hex(`ani-gui-pin-v1:${user.id}:${pin}`);
            valid = computed === user.pin_hash;
          }
        } else if (id && pinHash) {
          user = accounts.find((u) => u.id === id);
          valid = Boolean(user && user.pin_hash === pinHash);
        }

        if (!user || !valid) {
          return jsonResponse({ error: "Invalid username or password." }, 401);
        }
        const row = await loadStateRow(env, user.id);
        return jsonResponse({
          ok: true,
          profile: toPublicProfile(user),
          state: row ? row.state : null,
        });
      }

      if (request.method === "POST" && path === "/state/get") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body" }, 400);
        }
        const id = String(body?.id || "");
        const pinHash = String(body?.pin_hash || "");
        const { accounts } = await loadAccounts(env);
        const user = accounts.find((u) => u.id === id);
        if (!user) {
          return jsonResponse({ error: "User not found" }, 404);
        }
        if (!pinHash || user.pin_hash !== pinHash) {
          return jsonResponse({ error: "Unauthorized" }, 401);
        }
        const row = await loadStateRow(env, id);
        return jsonResponse({
          ok: true,
          profile: toPublicProfile(user),
          state: row ? row.state : null,
        });
      }

      if (request.method === "POST" && path === "/state/put") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body" }, 400);
        }
        const id = String(body?.id || "");
        const pinHash = String(body?.pin_hash || "");
        const state = body?.state;
        const force = body?.force === true;
        const hasBaseRev = body?.base_rev !== undefined && body?.base_rev !== null;
        const baseRev = hasBaseRev ? Number(body.base_rev) : null;
        const { accounts } = await loadAccounts(env);
        const user = accounts.find((u) => u.id === id);
        if (!user) {
          return jsonResponse({ error: "User not found" }, 404);
        }
        if (!pinHash || user.pin_hash !== pinHash) {
          return jsonResponse({ error: "Unauthorized" }, 401);
        }
        if (!state || typeof state !== "object") {
          return jsonResponse({ error: "Missing state payload" }, 400);
        }

        const existingRow = await loadStateRow(env, id);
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
        state.profile_id = id;
        state.schema_version = schemaVersion;
        state.rev = newRev;
        state.updated_at = updatedAt;

        await saveStateRow(env, id, state, newRev, schemaVersion, nowSec);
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
          return jsonResponse({ error: "Invalid JSON body" }, 400);
        }
        const id = String(body?.id || "");
        const pinHash = String(body?.pin_hash || "");
        const avatar = body?.avatar == null ? null : String(body.avatar);
        if (avatar !== null && avatar.length > 160000) {
          return jsonResponse({ error: "Profile photo is too large" }, 400);
        }
        const { accounts, seeded } = await loadAccounts(env);
        const user = accounts.find((u) => u.id === id);
        if (!user) {
          return jsonResponse({ error: "User not found" }, 404);
        }
        if (!pinHash || user.pin_hash !== pinHash) {
          return jsonResponse({ error: "Unauthorized" }, 401);
        }
        const updated = await updateAccountAvatar(
          env,
          accounts,
          seeded,
          id,
          avatar,
          Math.floor(Date.now() / 1000),
        );
        return jsonResponse({ ok: true, profile: toPublicProfile(updated) });
      }

      if (request.method === "POST" && path === "/profile/pin") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body" }, 400);
        }
        const id = String(body?.id || "");
        const pinHash = String(body?.pin_hash || "");
        const newPinHash = String(body?.new_pin_hash || "");
        if (!/^[a-f0-9]{64}$/i.test(newPinHash)) {
          return jsonResponse({ error: "Invalid new PIN hash" }, 400);
        }
        const { accounts, seeded } = await loadAccounts(env);
        const user = accounts.find((u) => u.id === id);
        if (!user) {
          return jsonResponse({ error: "User not found" }, 404);
        }
        if (!pinHash || user.pin_hash !== pinHash) {
          return jsonResponse({ error: "Current PIN verification failed" }, 401);
        }
        const updated = await updateAccountPin(
          env,
          accounts,
          seeded,
          id,
          newPinHash,
          Math.floor(Date.now() / 1000),
        );
        return jsonResponse({ ok: true, profile: toPublicProfile(updated) });
      }

      if (request.method === "POST" && path === "/admin/accounts") {
        let body;
        try {
          body = await request.json();
        } catch {
          return jsonResponse({ error: "Invalid JSON body" }, 400);
        }
        const adminPinHash = String(body?.admin_pin_hash || "");
        const incoming = body?.accounts;
        if (!Array.isArray(incoming) || incoming.length === 0) {
          return jsonResponse({ error: "Accounts list cannot be empty" }, 400);
        }

        const { accounts: current } = await loadAccounts(env);
        const adminId = String(env.ADMIN_USER_ID || "keera").trim() || "keera";
        const currentAdmin = current.find((u) => u.id === adminId || u.id === "keera");
        if (!currentAdmin || currentAdmin.pin_hash !== adminPinHash) {
          return jsonResponse({ error: "Admin PIN verification failed" }, 403);
        }

        const sanitized = incoming
          .filter((u) => u && typeof u.id === "string" && u.id.trim() !== "")
          .map((u) => ({
            id: String(u.id),
            name: String(u.name || u.id),
            is_admin: u.id === adminId || u.id === "keera" || Boolean(u.is_admin),
            pin_hash: String(u.pin_hash || ""),
            using_default_pin: Boolean(u.using_default_pin),
            avatar: typeof u.avatar === "string" && u.avatar ? u.avatar : null,
            updated_at: Number(u.updated_at || Math.floor(Date.now() / 1000)),
          }));

        if (!sanitized.some((u) => u.id === adminId || u.id === "keera")) {
          return jsonResponse({ error: `Admin account '${adminId}' is required` }, 400);
        }

        await replaceAllAccounts(env, current, sanitized);
        return jsonResponse({ ok: true, count: sanitized.length });
      }

      return jsonResponse({ error: "Not found" }, 404);
    } catch (err) {
      if (err instanceof BootstrapSecretError) {
        return jsonResponse({ error: err.message }, 500);
      }
      return jsonResponse({ error: "Internal server error" }, 500);
    }
  },
};
