# Linkly — Living Project Notes (Phase 5: Premium Unified Glassmorphism UI)

## Export Bundle Contents (`linkly-phase5-bundle.zip` — 65 files total)
1. **`windows-agent/` (20 files, .NET 8 / C# 12)**:
   - **Mica/Glassmorphism Dashboard (`GlassControls.cs`, `MainDashboardForm.cs`, `TrayApplicationContext.cs`)**: Windows 11 DWM Mica backdrop (`DwmSetWindowAttribute`) with crisp Win10 dark fallback, custom rounded double-buffered cards, `Segoe UI Variable` typography, and smooth hover/selection transitions.
   - **7-Section Navigation Sidebar**: `Device Connection`, `Keyboard & Mouse`, `File Sharing`, `Remote Control` (honest "Coming in Phase 6" preview — zero fake buttons), `Second Screen` (honest "Coming in Phase 6 · Requires Windows IDD Driver" preview), `Camera & Microphone`, and `Settings`.
   - **Clean Main View + Advanced Diagnostics Modal**: Raw adapter IPs, TCP/UDP port numbers, TLS SHA-256 fingerprint pin, pairing URI, and Live Packet Log are hidden from `Device Connection` and tucked neatly inside **Settings → Advanced Diagnostics**.
   - **Worldwide Relay Client + DPAPI (`RemoteRelayClient.cs`)**: Outbound `wss://` relay client with ECDH P-256 + AES-128-GCM, DPAPI token persistence, two-arg `TryGetProperty("deviceName", out var devNameEl)`, and strictly zero `Span<>`/`ref` inside `async` methods.
2. **`android-app/` (37 files, `versionName = "1.0.0-phase5"`)**:
   - **Calm Dark Glassmorphism UI (`LinklyHomeScreen.kt`, `PairingSheet.kt`, `KeyboardScreen.kt`, `InputWorkspaceScreen.kt`, `FileShareScreen.kt`)**: Adaptive `GridCells.Adaptive` phone/tablet home layout, smooth animated state transitions (`AnimatedContent` / `animateColorAsState`), consistent loading/empty/error states, and `>= 48.dp` touch targets.
   - **Prominent Gboard CTA (`KeyboardScreen.kt`)**: Full-width primary **Show Keyboard (Gboard)** CTA button alongside confirmed `TEXT_ACK` auto-clear and live Gboard diff streaming.
   - **Smart Auto-Failover & Worldwide Relay (`LinklyTransportManager.kt`, `RemoteRelayTransport.kt`)**: Automatic **USB → Wi-Fi → Worldwide Remote** switching with persistent foreground service and `ProtocolCodecTest.kt` (`utf8Text = "Hi 🚀"`).
3. **`relay-server/` (5 files — Node.js + `ws`)**:
   - Zero-knowledge E2E binary relay (`server.js`, `package.json`, `render.yaml`, `Dockerfile`, `DEPLOY.md`) with 8-char single-use pairing codes and 5 attempts/min rate limit.
4. **CI & Local Build Automation (3 files)**:
   - `.github/workflows/build.yml`: `actions/setup-java@v5` (JDK 17, Temurin), preinstalled `$ANDROID_HOME` SDK license acceptance (no `setup-android@v3`), `gradle/actions/setup-gradle@v4`, `:protocol:test :app:assembleDebug`, and .NET 8 xUnit publish of `Linkly-Windows-Agent.exe` and `Linkly-Agent-Sim.exe`.
   - `build-local.bat`: Local .NET 8 test + publish script.
