# Deploying Linkly Relay Server (Free Tier — Render.com or Railway)

Linkly's Worldwide Remote Connection uses an authenticated, zero-knowledge relay:
- **Short-lived pairing codes** (8 characters, 5-minute TTL, single-use, 5 attempts/min/IP rate limit).
- **Explicit PC Approve / Deny** prompt before issuing a persistent `deviceToken`.
- **End-to-End Encrypted** (`ECDH P-256` + `AES-128-GCM`): the relay forwards raw binary frames without ever holding your session keys.

---

## Option A — Render.com (3 Steps, Free)

1. **Push `relay-server/` to GitHub** (already included when you export the Linkly bundle).
2. **Create a Web Service on [render.com](https://render.com)**:
   - Connect your GitHub repository.
   - Set **Root Directory** to `relay-server`.
   - Runtime: **Node** · Build Command: `npm install` · Start Command: `npm start`.
   - Health Check Path: `/health`.
   - Select the **Free** plan and click **Create Web Service**.
3. **Copy your Relay URL**:
   - Once Render shows `Live`, take your URL (e.g. `https://linkly-relay-xxxx.onrender.com`) and replace `https://` with `wss://` -> `wss://linkly-relay-xxxx.onrender.com`.
   - Paste it into **Linkly Windows Dashboard → Worldwide Remote → Relay URL** and **Linkly Android → Settings → Relay URL**.

*(Note: Render Free tier sleeps after 15 minutes of inactivity; the first connection after sleep takes ~20–30 seconds to wake up.)*

---

## Option B — Railway.app (Docker or Node)

1. Push your repository to GitHub and open **[railway.app](https://railway.app)** → **New Project → Deploy from GitHub repo**.
2. Set the service **Root Directory** to `relay-server` (Railway detects `Dockerfile` or `package.json` automatically and exposes `PORT`).
3. Generate a public domain in **Settings → Networking**, then enter `wss://<your-domain>.up.railway.app` into Linkly Windows & Android.

---

## Local Verification

```bash
cd relay-server
npm install
npm start
# In another terminal:
curl http://localhost:8080/health
```
