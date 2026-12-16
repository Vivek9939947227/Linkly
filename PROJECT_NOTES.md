# Linkly — Living Project Notes (Phase 4: Worldwide Remote Connection)

## Export Bundle Contents (`linkly-phase4-bundle.zip` — 64 files total)
1. **`relay-server/` (5 files — Node.js + `ws`, Zero Heavy Frameworks)**:
   - **`server.js`**: Lightweight WebSocket signaling & zero-knowledge E2E binary relay (`maxPayload: 256 KB`, 25s ping/pong heartbeat, `GET /health`). Issues single-use **8-character pairing codes** (5-minute TTL, rate-limited to **5 attempts/min/IP**), enforces explicit PC **Approve/Deny** before minting SHA-256 hashed per-device tokens, and supports instant device revocation.
   - **`package.json`, `render.yaml`, `Dockerfile`, `DEPLOY.md`**: 3-step deployment blueprints for Render.com, Railway, or Docker.
2. **`android-app/` (37 files, `versionName = "1.0.0-phase4"`)**:
   - **Worldwide Relay Transport (`RemoteRelayTransport.kt`)**: OkHttp 4.12 WebSocket client performing ephemeral ECDH P-256 (`secp256r1`) key agreement + SHA-256 key derivation (`aesKey16`) pinned to Windows cert fingerprint, sending zero-knowledge AES-128-GCM binary frames.
   - **Dual QR + Code Pairing (`PairingSheet.kt`, `BinaryCodec.kt`)**: Google Code Scanner & manual field parse both `linkly://pair?...` and `linkly://remote?...`. Dedicated **Enter Pairing Code** workflow honestly warns & links to Settings when `Relay URL` is unconfigured.
   - **Smart Auto-Failover & Live Status (`LinklyTransportManager.kt`, `LinklyConnectionService.kt`, `LinklyHomeScreen.kt`)**: Automatically tries **1. USB (`127.0.0.1:48200`) → 2. Direct Local Wi-Fi → 3. Worldwide Relay (`WSS`)** with `ConnectivityManager.NetworkCallback` over Wi-Fi & Cellular and live status labels (`Connected · USB`, `Connected · Wi-Fi`, `Connected · Remote`, `Reconnecting...`).
   - **Settings Relay URL (`LinklyHomeScreen.kt`)**: Configurable `wss://...` Relay Server URL persisted in SharedPreferences.
   - **Protocol Unit Tests (`ProtocolCodecTest.kt`)**: Keeps `utf8Text = "Hi 🚀"` and adds pure-JVM tests for `RemotePairingParser` (`wss://` check, `linkly://remote` parsing, expiry, failover priority).
3. **`windows-agent/` (19 files, .NET 8 / C# 12)**:
   - **Worldwide Relay Client + DPAPI (`RemoteRelayClient.cs`, `LinklyAgent.csproj`)**: Connects outbound to configured `wss://` relay, derives matching ECDH P-256 AES-128-GCM key, encrypts trusted tokens & `hostToken` using Windows **DPAPI** (`%LOCALAPPDATA%\Linkly\remote-state.dpapi`), and revokes device tokens cleanly. Strictly zero `Span<>`/`ref` inside `async` methods.
   - **Dashboard Worldwide Tab (`MainDashboardForm.cs`, `TrayApplicationContext.cs`)**: Toggle between `LAN / USB QR` and `Worldwide Remote`, configure `wss://` Relay URL, view temporary 8-char code + countdown + `linkly://remote` QR, handle incoming **Approve / Deny** pairing popups, and **Revoke** trusted devices.
   - **Shared Decrypted Packet Dispatch (`TlsPairingServer.cs`, `WireCodec.cs`, `WireCodecTests.cs`)**: LAN TLS, USB ADB, and Worldwide Relay share the same confirmed `TEXT_ACK`, Pen, Mouse, Key, File Share, and Webcam handlers.
4. **CI & Local Build Automation (3 files)**:
   - `.github/workflows/build.yml`: Uses `actions/setup-java@v5` (JDK 17, Temurin), accepts preinstalled `$ANDROID_HOME` SDK licenses directly (no `setup-android@v3`), uses `gradle/actions/setup-gradle@v4`, runs Gradle `:protocol:test :app:assembleDebug` and .NET 8 xUnit tests, and uploads `Linkly-Android.apk`, `Linkly-Windows-Agent.exe`, and `Linkly-Agent-Sim.exe`.
   - `build-local.bat`: Runs xUnit tests and builds both Windows executables locally.

## How to Test Phase 4 on Real Devices
1. **Deploy Relay Server**: Push `relay-server/` to Render.com or Railway following `relay-server/DEPLOY.md`, verify `https://<your-app>/health` returns `{ "ok": true }`, and note your `wss://<your-app>` URL.
2. **Pair Worldwide**: On Windows Agent **Worldwide Remote** tab, paste `wss://<your-app>` and click **Connect**. On Android **Settings**, save the same `wss://` URL, open **Pair PC**, scan the Remote QR or enter the **8-char code**, and tap **Approve** on the Windows prompt.
3. **Verify E2E & Failover**: Disable Wi-Fi on Android (mobile data only) — Linkly auto-fails over to **`Connected · Remote`** without exposing keys to the relay; plug USB or rejoin home Wi-Fi to fall back to **`Connected · USB`** / **`Connected · Wi-Fi`**.
