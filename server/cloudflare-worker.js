// Ani-GUI Free Cloud Sync Server (Cloudflare Workers + KV)
// Deploy 100% in the Cloudflare Dashboard GUI (free tier, no credit card, never sleeps).
// Required KV Namespace Binding name: ANI_SYNC

const CORS_HEADERS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
  "Access-Control-Allow-Headers": "Content-Type",
};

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

async function defaultSeedAccounts() {
  const defaultHash = await sha256Hex("ani-gui-pin-v1:keera:0000");
  return [
    {
      id: "keera",
      name: "Keera",
      is_admin: true,
      pin_hash: defaultHash,
      using_default_pin: true,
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
  const stored = await env.ANI_SYNC.get("accounts", "json");
  if (Array.isArray(stored) && stored.length > 0) {
    return stored;
  }
  return defaultSeedAccounts();
}

export default {
  async fetch(request, env) {
    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: CORS_HEADERS });
    }

    if (!env.ANI_SYNC) {
      return jsonResponse(
        { error: "Missing KV binding ANI_SYNC in Cloudflare Worker settings." },
        500,
      );
    }

    const url = new URL(request.url);
    const path = url.pathname.replace(/\/+$/, "") || "/";

    if (request.method === "GET" && path === "/health") {
      return jsonResponse({ ok: true, service: "ani-gui-sync", schema_version: 2 });
    }

    if (request.method === "GET" && path === "/profiles") {
      const accounts = await loadAccounts(env);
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
      const accounts = await loadAccounts(env);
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
      const state = await env.ANI_SYNC.get(`state:${user.id}`, "json");
      if (state && typeof state === "object") {
        state.rev = Number(state.rev || 0);
        state.schema_version = Number(state.schema_version || 1);
      }
      return jsonResponse({
        ok: true,
        profile: toPublicProfile(user),
        state: state || null,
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
      const accounts = await loadAccounts(env);
      const user = accounts.find((u) => u.id === id);
      if (!user) {
        return jsonResponse({ error: "User not found" }, 404);
      }
      if (!pinHash || user.pin_hash !== pinHash) {
        return jsonResponse({ error: "Unauthorized" }, 401);
      }
      const state = await env.ANI_SYNC.get(`state:${id}`, "json");
      if (state && typeof state === "object") {
        state.rev = Number(state.rev || 0);
        state.schema_version = Number(state.schema_version || 1);
      }
      return jsonResponse({
        ok: true,
        profile: toPublicProfile(user),
        state: state || null,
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
      const hasBaseRev = body?.base_rev !== undefined && body?.base_rev !== null;
      const baseRev = hasBaseRev ? Number(body.base_rev) : null;
      const accounts = await loadAccounts(env);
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
      const existing = await env.ANI_SYNC.get(`state:${id}`, "json");
      const existingRev = Number(existing?.rev || 0);
      if (hasBaseRev && baseRev !== existingRev) {
        if (existing && typeof existing === "object") {
          existing.rev = existingRev;
          existing.schema_version = Number(existing.schema_version || 1);
        }
        return jsonResponse(
          {
            error: "Sync conflict",
            conflict: true,
            current_rev: existingRev,
            state: existing || null,
          },
          409,
        );
      }
      const newRev = existingRev + 1;
      const updatedAt = Number(state.updated_at || Math.floor(Date.now() / 1000));
      state.profile_id = id;
      state.schema_version = Number(state.schema_version || 2);
      state.rev = newRev;
      state.updated_at = updatedAt;
      await env.ANI_SYNC.put(`state:${id}`, JSON.stringify(state));
      return jsonResponse({ ok: true, rev: newRev, updated_at: updatedAt });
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
      const accounts = await loadAccounts(env);
      const user = accounts.find((u) => u.id === id);
      if (!user) {
        return jsonResponse({ error: "User not found" }, 404);
      }
      if (!pinHash || user.pin_hash !== pinHash) {
        return jsonResponse({ error: "Unauthorized" }, 401);
      }
      user.avatar = avatar && avatar.trim() ? avatar : null;
      user.updated_at = Math.floor(Date.now() / 1000);
      await env.ANI_SYNC.put("accounts", JSON.stringify(accounts));
      return jsonResponse({ ok: true, profile: toPublicProfile(user) });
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
      const accounts = await loadAccounts(env);
      const user = accounts.find((u) => u.id === id);
      if (!user) {
        return jsonResponse({ error: "User not found" }, 404);
      }
      if (!pinHash || user.pin_hash !== pinHash) {
        return jsonResponse({ error: "Current PIN verification failed" }, 401);
      }
      user.pin_hash = newPinHash.toLowerCase();
      user.using_default_pin = false;
      user.updated_at = Math.floor(Date.now() / 1000);
      await env.ANI_SYNC.put("accounts", JSON.stringify(accounts));
      return jsonResponse({ ok: true, profile: toPublicProfile(user) });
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

      const current = await loadAccounts(env);
      const currentAdmin = current.find((u) => u.id === "keera");
      if (!currentAdmin || currentAdmin.pin_hash !== adminPinHash) {
        return jsonResponse({ error: "Admin PIN verification failed" }, 403);
      }

      const sanitized = incoming
        .filter((u) => u && typeof u.id === "string" && u.id.trim() !== "")
        .map((u) => ({
          id: String(u.id),
          name: String(u.name || u.id),
          is_admin: u.id === "keera" || Boolean(u.is_admin),
          pin_hash: String(u.pin_hash || ""),
          using_default_pin: Boolean(u.using_default_pin),
          avatar: typeof u.avatar === "string" && u.avatar ? u.avatar : null,
          updated_at: Number(u.updated_at || Math.floor(Date.now() / 1000)),
        }));

      if (!sanitized.some((u) => u.id === "keera")) {
        return jsonResponse({ error: "Admin account 'keera' is required" }, 400);
      }

      const nextIds = new Set(sanitized.map((u) => u.id));
      for (const oldUser of current) {
        if (!nextIds.has(oldUser.id)) {
          await env.ANI_SYNC.delete(`state:${oldUser.id}`);
        }
      }

      await env.ANI_SYNC.put("accounts", JSON.stringify(sanitized));
      return jsonResponse({ ok: true, count: sanitized.length });
    }

    return jsonResponse({ error: "Not found" }, 404);
  },
};
