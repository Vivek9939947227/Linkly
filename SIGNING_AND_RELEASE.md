# Linkly Code Signing & Release Distribution Guide

Linkly follows platform-standard signing practices for Google Play / sideloaded APKs and Windows SmartScreen reputation. Never attempt to bypass OS security protections (Play Protect, Windows Defender, or SmartScreen).

---

## 1. Android Release Signing (APK & Google Play AAB)

### Step A — Generate a Release Keystore (Keep Offline & Backed Up)
```bash
keytool -genkeypair -v \
  -keystore linkly-release.jks \
  -alias linkly \
  -keyalg RSA -keysize 2048 -validity 10000
```
> **Never commit** `.jks`, `.keystore`, or `keystore.properties` (already excluded in `.gitignore`).

### Step B — Configure Credentials via Properties or Environment Variables
Option 1 — Create `android-app/keystore.properties` locally:
```properties
storeFile=../linkly-release.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=linkly
keyPassword=YOUR_KEY_PASSWORD
```

Option 2 — Set CI secrets (GitHub Actions / local shell):
```bash
export STORE_FILE=/path/to/linkly-release.jks
export STORE_PASSWORD=...
export KEY_ALIAS=linkly
export KEY_PASSWORD=...
```
*(Note: `LINKLY_KEYSTORE_FILE`, `LINKLY_STORE_PASSWORD`, `LINKLY_KEY_ALIAS`, and `LINKLY_KEY_PASSWORD` are also supported. When omitted, `:app` falls back cleanly to debug signing.)*

### Step C — Build R8-Full-Mode Minified, Resource-Shrunk Release Artifacts
```bash
cd android-app
./gradlew :protocol:test
# Play Store Bundle (recommended)
./gradlew :app:bundleRelease
# Direct arm64-v8a Release APK
./gradlew :app:assembleRelease
```

---

## 2. Windows Authenticode Signing & Installer Packaging

### Step A — Publish Self-Contained x64 Executable
```powershell
dotnet test windows-agent\Tests\LinklyAgent.Tests.csproj -c Release
dotnet publish windows-agent\LinklyAgent.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -o dist-windows
```

### Step B — Sign Executable with Authenticode (Recommended for SmartScreen Trust)
Use a trusted OV/EV Code Signing Certificate or Azure Trusted Signing with an RFC 3161 timestamp server:
```powershell
signtool.exe sign /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 /a dist-windows\Linkly-Windows-Agent.exe
```

### Step C — Build the Windows Installer (Inno Setup 6)
1. Install [Inno Setup 6](https://jrsoftware.org/isinfo.php).
2. Compile `windows-agent\installer\Linkly.iss` (creates `dist-installer\Linkly-Windows-Agent-Setup-1.0.0.exe`, installs to `{autopf}\Linkly`, adds Private-network firewall rules for TCP 48200 / UDP 48201, Start Menu shortcuts, and launches non-elevated):
```powershell
iscc.exe windows-agent\installer\Linkly.iss
signtool.exe sign /fd SHA256 /tr http://timestamp.digicert.com /td SHA256 /a dist-installer\Linkly-Windows-Agent-Setup-1.0.0.exe
```
3. Optionally submit the signed installer to the Microsoft Security Intelligence portal to build initial SmartScreen reputation before public release.
