# Ani-GUI Free Multi-User Cloud Sync Setup (100% Web GUI)

Host your 10-user profile directory, 4-digit PIN logins, lists, collections, watch history, and `mpv` resume progress **for free** on **Cloudflare Workers + KV** (no credit card required, never sleeps).

## Step 1: Create the Free KV Storage (in Cloudflare GUI)
1. Sign up / log in to [Cloudflare Dashboard](https://dash.cloudflare.com/) (free account).
2. In the left sidebar, go to **Storage & Databases → KV**.
3. Click **Create a namespace**, name it `ANI_SYNC`, and click **Add**.

## Step 2: Publish the Worker (in Cloudflare GUI)
1. In the left sidebar, go to **Compute (Workers) → Workers & Pages**.
2. Click **Create → Start with Hello World!**, give it a name like `ani-gui-sync`, and click **Deploy**.
3. Click **Edit code**, replace all code with the contents of [`cloudflare-worker.js`](./cloudflare-worker.js), and click **Deploy**.
4. Go back to your Worker's **Settings → Bindings → Add → KV namespace**:
   - **Variable name:** `ANI_SYNC`
   - **KV namespace:** select the `ANI_SYNC` namespace you created
   - Click **Save**.

Your free server URL will look like:
`https://ani-gui-sync.<your-subdomain>.workers.dev`

## Step 3: Connect Ani-GUI (from Any Laptop)
1. Launch `ani-gui`.
2. On the **"Who's watching?"** screen, click **Sync Server** (top right), paste your Worker URL, and click **Connect**.
3. Click **Keera** (`Admin`) and log in with the default 4-digit PIN **`0000`**.
4. Open **Users & Admin** in the left sidebar:
   - Change **Keera**'s 4-digit PIN right away.
   - Add your other users (names + 4-digit PINs).
   - Rename users or reset anyone's PIN anytime.
5. On any other laptop running `ani-gui`, paste the same Worker URL once — all users appear automatically on the **"Who's watching?"** screen, and lists, collections, watch history, and resume timestamps stay synced across devices!
