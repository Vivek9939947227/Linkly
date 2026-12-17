# Linkly — Living Project Notes (Phase 7C: Final Performance, R8 & Release Packaging)

## Export Bundle Contents (`linkly-release-bundle.zip` — 70 files total)
1. **`windows-agent/` (21 files, .NET 8 / C# 12)**:
   - **Windows 11 Fluent Design System (`GlassControls.cs`, `MainDashboardForm.cs`, `PairingForm.cs`)**: System-adaptive `LinklyThemeMode { System, Light, Dark }` reading Windows `AppsUseLightTheme`, clean `#F3F3F3` / `#202020` Mica canvas, elevated `#FFFFFF` / `#2B2B2B` hairline cards, crisp `210px` left navigation rail with vector `GraphicsPath` icons + `3px` accent pill, and zero developer jargon on main screens.
   - **Smart Ecosystem Extras (`WireCodec.cs`, `TlsPairingServer.cs`, `InputDispatcher.cs`, `MainDashboardForm.cs`)**:
     - `MessageType.OpenUrl = 17` with strict `http://` / `https://` validation launching in the default browser.
     - `MessageType.SystemAction = 18` supporting Media Play/Pause/Next/Prev, Volume Up/Down/Mute, and `LockWorkStation()`.
     - `MessageType.ClipboardText = 19` powering **Send PC Clipboard** + optional 900ms Auto-sync to Android.
     - 6-byte `PING` battery telemetry showing `Phone · <pct>% · Connected` / `Charging` in the Windows header.
   - **Clipboard Image & Screenshot Paste (`WireCodec.cs`, `InputDispatcher.cs`, `TlsPairingServer.cs`)**: `MessageType.ClipboardImage = 16` (`44_000`B chunk size), multi-chunk reassembly by `imageId`, dedicated `ApartmentState.STA` WinForms `Clipboard.SetImage(bmp)`, and reliable `SendVirtualKey(0x0D)` for newlines.
   - **Zero-Leak GDI+ & Resource Audit**: Cached `ConcurrentDictionary` UI/Mono GDI `Font` pool, `using`-guarded `Pen`/`SolidBrush`/`GraphicsPath`/`Bitmap`/`Stream` lifetimes, exception-safe `Bitmap` swap in `WebcamReceiverForm`, explicit disposal of QR bitmaps, HICONs, timers, off-form diagnostics controls (`_ipCombo`, `_diagUriLabel`, `_diagPacketsLabel`, `_logList`), `FileTransferManager`, and `RemoteRelayClient` pending approvals.
   - **Installer Packaging (`windows-agent/installer/Linkly.iss`)**: Inno Setup 6 script installing into `{autopf}\Linkly` with Private-network firewall rules (TCP 48200 / UDP 48201), clean uninstall, and non-elevated launch (`runasoriginaluser`).
2. **`android-app/` (38 files, `versionCode = 8`, `versionName = "1.0.0"`)**:
   - **Windows 11 Fluent Mobile Companion (`LinklyTheme.kt`, `GlassCapabilities.kt`, `LinklyHomeScreen.kt`, `PairingSheet.kt`, `MainActivity.kt`)**: `LinklyThemeMode { SYSTEM, LIGHT, DARK }` following OS theme by default, crisp `12.dp` `1.dp`-bordered cards, `#0067C0` / `#60CDFF` accents, **Quick Controls** card (Prev, Play, Next, Vol-, Vol+, Lock PC, Send Link to PC), and Android `ACTION_SEND` (`text/plain`) share-sheet receiver.
   - **4-Slide Rotatable Keyboard Dashboard (`KeyboardScreen.kt`, `ImmersiveModeAndSwitcher.kt`, `InputWorkspaceScreen.kt`, `TrackpadScreen.kt`, `PenTabletScreen.kt`)**: Zero visible text box; hidden 1dp `BasicTextField` Gboard IME bridge; Top Mouse Pad with corner live **Pen Tab** toggle; `SCREEN_ORIENTATION_FULL_SENSOR` with 1-tap `Auto -> Port -> Land` lock pill.
   - **Smart Ecosystem & Lifecycle Audit (`BinaryCodec.kt`, `LinklyTransportManager.kt`, `WebcamScreen.kt`, `LinklyConnectionService.kt`)**: Clean Camera2 `Surface.release()` + `ON_STOP`/`ON_START`/`onDisconnected` cleanup, daemon TCP/UDP socket loops, `unregisterNetworkCallback()`, and clean `Bitmap.recycle()` on clipboard image transfers.
   - **R8 Full Mode, Resource Shrinking, ABI Split & Signing (`gradle.properties`, `app/build.gradle.kts`, `app/proguard-rules.pro`)**: `android.enableR8.fullMode=true`, `isMinifyEnabled = true`, `isShrinkResources = true`, `arm64-v8a` ABI split, and `keystore.properties` / env var release signing with debug fallback.
3. **`relay-server/` (5 files — Node.js + `ws`)**:
   - Zero-knowledge E2E binary relay (`server.js`, `package.json`, `render.yaml`, `Dockerfile`, `DEPLOY.md`) with 8-char single-use pairing codes and 5 attempts/min rate limit.
4. **CI, Signing & Documentation (6 files)**:
   - `.github/workflows/build.yml` (running `:protocol:test`, `:app:assembleDebug`, `:app:assembleRelease`, `dotnet test`, and publishing Windows EXEs + Debug & Release APKs), `build-local.bat`, `.gitignore`, `SIGNING_AND_RELEASE.md`, `README.md`, and `PROJECT_NOTES.md`.
