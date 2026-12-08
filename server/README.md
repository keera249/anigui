# Ani-GUI Free Multi-User Cloud Sync Setup (Cloudflare Workers + D1)

Host your multi-user accounts, 4-digit PIN authentication, lists, collections, watch history, `mpv`/ExoPlayer resume timestamps, friends/recommendations, and Watch Party invitations **for free** on **Cloudflare Workers + D1** (with optional KV fallback).

## Step 1: Create the Cloudflare D1 Database
1. Sign up / log in to [Cloudflare Dashboard](https://dash.cloudflare.com/) (free account).
2. In the left sidebar, go to **Storage & Databases → D1 SQL Database**.
3. Click **Create**, name it `ani-gui-sync`, and note its Database ID.
4. Run the SQL migrations (via `wrangler` or the D1 Console):
   ```bash
   wrangler d1 execute ani-gui-sync --remote --file=migrations/001_friends_recs_broadcasts.sql
   wrangler d1 execute ani-gui-sync --remote --file=migrations/002_watch_invites.sql
   ```
   *(The Worker also auto-creates core tables via `ensureD1Tables`, and migrations add the social and Watch Party invite tables.)*

## Step 2: Configure Secrets & Deploy the Worker
1. Set the bootstrap admin PIN as a **Worker Secret** before first deploy on a fresh database:
   ```bash
   wrangler secret put ADMIN_BOOTSTRAP_PIN
   ```
   *(Alternatively set `ADMIN_BOOTSTRAP_PIN_HASH` with a 64-char SHA-256 or `s2$...` salted hash.)*
2. Update `database_id` in [`wrangler.toml`](./wrangler.toml) (or bind `DB` in the Cloudflare Dashboard under **Settings → Bindings → D1 database** with variable name `DB`).
3. Deploy [`cloudflare-worker.js`](./cloudflare-worker.js):
   ```bash
   wrangler deploy
   ```
   - Optional Worker variables:
     - `ADMIN_USERNAMES`: comma-separated admin usernames (defaults to `keera`).
     - `CORS_ORIGIN`: specific origin if a browser client needs `Access-Control-Allow-Origin` (native desktop/Android clients do not need CORS).
     - `ALLOW_PUBLIC_PROFILES`: set to `"true"` only if legacy clients require unauthenticated `GET /profiles`; by default profile listing requires admin auth via `POST /admin/profiles`.
   - Optional legacy fallback: bind a KV namespace named `ANI_SYNC` if running without D1 (core profile sync works on KV; Friends, Recommendations, Watch Party invites, and Admin Broadcasts require D1).

Your server URL will look like:
`https://ani-gui-sync.<your-subdomain>.workers.dev`

## Step 3: Connect Ani-GUI (from Any Device)
1. Launch `ani-gui` (Desktop or Android).
2. Sign in privately with username **`keera`** and the bootstrap 4-digit PIN you configured in `ADMIN_BOOTSTRAP_PIN`.
3. Open **Settings** (admin-only) to configure or update your Cloud Sync Server URL and click **Save & Connect**.
4. Open **Users & Admin** in the navigation menu:
   - Update your 4-digit PIN anytime from **My Profile** (any user can also change their own 4-digit PIN there).
   - Add users (names + 4-digit PINs), rename users, set avatars, or reset anyone's PIN.
5. On any other device running `ani-gui`, configure the same Worker URL once in Admin **Settings** — users sign in directly with username + 4-digit PIN, and lists, collections, watch history, and resume timestamps stay synced across devices.
