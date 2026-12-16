# Linkly — Living Project Notes (Phase 5B: Complete Liquid Glass UI/UX)

## Export Bundle Contents (`linkly-phase5-bundle.zip` — 65 files total)
1. **`windows-agent/` (20 files, .NET 8 / C# 12)**:
   - **Liquid Glass Desktop Controls (`GlassControls.cs`, `MainDashboardForm.cs`, `PairingForm.cs`, `TrayApplicationContext.cs`)**: Deep obsidian-midnight aurora backdrop (`LinklyTheme.PaintAuroraBackdrop`), Windows 11 DWM Mica / Acrylic / Mica Alt selector (`WindowGlassHelper.ApplyBackdrop`) with Win10 crisp fallback, 3-layer specular `GlassCard` with `AccentGlow`, `LiquidPillBadge`, `LiquidProgressBar`, circular icon-orb `GlassNavItem`, capsule `GlassActionButton`, and strict C# WinForms font compatibility (`FontStyle.Regular` / `FontStyle.Bold`, `LinklyTheme.GlassBorderHover`).
   - **7-Section Navigation Sidebar**: `Device Connection`, `Keyboard & Mouse`, `File Sharing`, `Remote Control` (honest "Coming in Phase 6" preview — zero fake buttons), `Second Screen` (honest "Coming in Phase 6 · Requires Windows IDD Driver" preview), `Camera & Microphone`, and `Settings`.
   - **Clean Main View + Advanced Diagnostics Modal**: Raw adapter IPs, TCP/UDP port numbers, TLS SHA-256 fingerprint pin, pairing URI, and Live Packet Log are hidden from `Device Connection` and tucked neatly inside **Settings → Advanced Diagnostics**.
   - **Worldwide Relay Client + DPAPI (`RemoteRelayClient.cs`)**: Outbound `wss://` relay client with ECDH P-256 + AES-128-GCM, DPAPI token persistence, two-arg `TryGetProperty("deviceName", out var devNameEl)`, and strictly zero `Span<>`/`ref` inside `async` methods.
2. **`android-app/` (37 files, `versionName = "1.0.0-phase5"`)**:
   - **Liquid Glass UI (`LinklyTheme.kt`, `GlassCapabilities.kt`, `LatencyHudOverlay.kt`, `LinklyHomeScreen.kt`, `PairingSheet.kt`, `TrackpadScreen.kt`, `KeyboardScreen.kt`, `InputWorkspaceScreen.kt`, `FileShareScreen.kt`)**: `AuroraBackdrop` obsidian-aurora canvas, 3-layer specular `GlassCard` with top-left refraction sheen, capsule pills, circular icon orbs, smooth animated transitions, and `>= 48.dp` touch targets. Zero blur/glass cards on `PenTabletScreen.kt`, `ImmersiveModeAndSwitcher.kt`, and `WebcamScreen.kt`.
   - **Prominent Gboard CTA (`KeyboardScreen.kt`)**: Full-width capsule **Show Keyboard (Gboard)** CTA alongside confirmed `TEXT_ACK` auto-clear and live Gboard diff streaming.
   - **Smart Auto-Failover & Worldwide Relay (`LinklyTransportManager.kt`, `RemoteRelayTransport.kt`)**: Automatic **USB → Wi-Fi → Worldwide Remote** switching with persistent foreground service and `ProtocolCodecTest.kt` (`utf8Text = "Hi 🚀"`).
3. **`relay-server/` (5 files — Node.js + `ws`)**:
   - Zero-knowledge E2E binary relay (`server.js`, `package.json`, `render.yaml`, `Dockerfile`, `DEPLOY.md`) with 8-char single-use pairing codes and 5 attempts/min rate limit.
4. **CI & Local Build Automation (3 files)**:
   - `.github/workflows/build.yml`: `actions/setup-java@v5` (JDK 17, Temurin), preinstalled `$ANDROID_HOME` SDK license acceptance (no `setup-android@v3`), `gradle/actions/setup-gradle@v4`, `:protocol:test :app:assembleDebug`, and .NET 8 xUnit publish of `Linkly-Windows-Agent.exe` and `Linkly-Agent-Sim.exe`.
   - `build-local.bat`: Local .NET 8 test + publish script.
