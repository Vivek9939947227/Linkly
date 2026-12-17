# Linkly — Phone-to-Windows Companion Suite

Linkly turns your Android device into an encrypted wireless/USB companion for your Windows 10/11 PC using an authentic **Windows 11 Fluent Design System** (system-adaptive Light & Dark).

---

## A. Implemented & Verified Features
- **Transport & Permanent Connection**:
  - **USB (`adb reverse tcp:48200`)**, **Home Wi-Fi (TLS 1.2+ SHA-256 pinned + UDP AES-128-GCM)**, and **Worldwide Remote (`wss://` E2E ECDH P-256 relay)**.
  - Physical LAN adapter filtering (automatically skips WSL, Hyper-V, VMware, VirtualBox, Docker, VPN/Loopback interfaces).
  - Android Foreground Service (`dataSync`), 3s `PING` (with live phone battery & charging telemetry) / 10s timeout watchdog, exponential backoff (500ms -> 5s), and `NetworkCallback` recovery.
- **Smart Ecosystem Extras (Phase 7B)**:
  - **Live Phone Battery & Quick Controls**: Windows header shows live Android battery %, charging status, and quick media/volume/Lock PC controls (`SYSTEM_ACTION = 0x12`).
  - **Open Link on PC**: Android share sheet (`ACTION_SEND` `text/plain`) + in-app Send Link dialog opens validated `http://`/`https://` links in the Windows default browser (`OPEN_URL = 0x11`).
  - **Universal Clipboard Sync (PC -> Phone)**: One-click **Send PC Clipboard** and optional Auto-sync streams copied Windows text straight to the Android clipboard (`CLIPBOARD_TEXT = 0x13`).
- **Input & Creative Modes**:
  - **Pen Tablet**: Windows Ink (`CreateSyntheticPointerDevice(PT_PEN)`) with One Euro 2D smoothing, pressure curve mapping, barrel/eraser inversion, Mouse Fallback, and zero-blur surface rendering.
  - **Keyboard**: 4-slide rotatable Keyboard Dashboard with live Gboard streaming, modifiers/HID keys, clipboard screenshot paste (`CLIPBOARD_IMAGE = 16`), and confirmed `TEXT_ACK` delivery auto-clear.
  - **Multi-Touch Trackpad**: Inertia scrolling, two-finger pinch-zoom, and 5-button mouse support.
- **Media & Bidirectional File Share**:
  - **File Share**: 64 KB chunk streaming (Phone <-> PC), SHA-256 checksum verification, Pause/Resume/Cancel controls, and Overwrite/Auto-Rename/Skip conflict prompts.
  - **Virtual Webcam**: Zero-blur Camera2 YUV->JPEG streaming to Windows with bounded UI frame queue (drops stale frames if >2 queued so input never stalls) and horizontal mirror toggle.
- **Performance, Zero-Leak Hardening & Packaging (Phase 7C)**:
  - **Windows GDI+ & Memory Safety**: Cached `LinklyTheme.FontCache`, `using`-guarded `Graphics`/`Pen`/`Brush`/`GraphicsPath`/`Bitmap`/`Stream` lifetimes, explicit disposal of QR bitmaps/HICONs/timers/off-form diagnostics controls, and bounded webcam UI frame queue.
  - **Android Lifecycle & R8 Optimization**: Clean Camera2 `Surface.release()` + `ON_STOP`/`ON_START` lifecycle + daemon socket threads + `unregisterNetworkCallback()`, `android.enableR8.fullMode=true`, `isShrinkResources = true`, `arm64-v8a` ABI split, and `keystore.properties` / env var release signing with debug fallback.
  - **Installer Packaging**: Complete Inno Setup 6 script (`windows-agent/installer/Linkly.iss`) installing to `{autopf}\Linkly` with Private-network firewall rules and non-elevated post-install launch.

---

## B. Optional External Components
1. **Worldwide Relay Server (`relay-server/`)**: Deploy for free to Render.com or Railway (`relay-server/DEPLOY.md`) and paste your `wss://...` URL into Linkly **Settings** for off-LAN pairing.
2. **OBS Virtual Camera (for Zoom/Teams/Meet)**: Open **Virtual Webcam Preview** on Windows and capture the window inside **OBS Studio -> Start Virtual Camera**.
3. **Future Roadmap Drivers (Not Bundled)**:
   - *Remote Control* and *Second Screen* cards are marked honestly as previews; extending desktops requires a signed **Windows Indirect Display Driver (IDD)** and mic routing requires a virtual audio cable such as **VB-Cable**.

---

## C. Release Build & QA Checklist
1. **Run Protocol, Agent & Release Builds**:
   - Android: `cd android-app && ./gradlew :protocol:test :app:assembleDebug :app:assembleRelease`
   - Windows: `cd windows-agent && dotnet test Tests/LinklyAgent.Tests.csproj -c Release`
2. **Build Signed Releases**: Follow [SIGNING_AND_RELEASE.md](./SIGNING_AND_RELEASE.md) (`./gradlew :app:bundleRelease` + `windows-agent/installer/Linkly.iss`).
3. **Pre-Release QA Verification**:
   - [ ] Pair via Wi-Fi QR, USB `adb reverse`, and 8-char Worldwide Relay code.
   - [ ] Confirm Gboard typing clears only after `TEXT_ACK`, and toggle **Pen Mode** in Windows Ink.
   - [ ] Transfer a >10 MB file both ways and verify SHA-256 check, Pause/Resume, and Overwrite dialog.
   - [ ] Verify Live Phone Battery %, Quick Controls (Media/Volume/Lock PC), Open Link on PC, and Send PC Clipboard.
   - [ ] Open Webcam for 5+ minutes and confirm smooth FPS without GDI/memory growth or input lag.
   - [ ] Background app / switch network and verify clean auto-reconnect without duplicate sockets.
