# OverBolt OS™ Dual-Axis Security Threat Model

**Published by Rogue TK Systems™**
Scope: Android App (`com.aistudio.overboltos.vkbxqm`), LILYGO T-SIM7670G-S3 Bridge (`firmware/OverBolt_ESP32S3_SentryBridge.ino`), and Amazfit Balance 2 Watch Loopback Bridge (`OverBoltWatchBridgeServer.kt`).

---

## Axis 1: Adversarial Threats

### 1.1 Unauthorized Hardware Triggering on Local LAN / Loopback
- **Threat:** A rogue app on the phone or an untrusted device on a shared Wi-Fi hotspot attempts to invoke `/api/remote-start`, `/api/loaner-unlock`, `/api/blizzard-cycle`, `/api/iiwey-wake`, or `/api/watch/traffic-stop`.
- **Controls:**
  - Watch bridge binds exclusively to `127.0.0.1` loopback (`OverBoltWatchBridgeServer.kt`) and validates `X-OverBolt-Watch-Token`.
  - ESP32-S3 HTTP endpoints validate constant-time `X-OverBolt-Token` before touching any GPIO optocoupler channel (`firmware/OverBolt_ESP32S3_SentryBridge.ino`), and `fobHardLockout` physically suppresses unlock requests while Sentry Mode is armed.
  - Application-layer network gate (`OverBoltNetworkSecurity` in `WeatherFrostAndExternalApisClient.kt`) rejects plain `http://` on any non-RFC1918 public host, while `network_security_config.xml` explicitly pins `cleartextTrafficPermitted="false"` on all 14 public internet domains.

### 1.2 Malicious or Tampered OTA APK Substitution / Downgrade
- **Threat:** An attacker MITMs an update download or substitutes a differently signed or downgraded APK into the GitHub Releases updater.
- **Controls (`GitHubReleaseUpdater.kt`):**
  - Strictly requires `https://` for both GitHub REST API metadata fetches and binary APK asset downloads (`downloadApkToCache`).
  - Rejects files under 100 KB or without valid APK ZIP-container headers (`PK`).
  - Validates exact `packageName == context.packageName`, monotonic `versionCode` non-downgrade, and matching SHA-256 signing certificates (`checkApkUpdateCompatibility`) before passing a scoped `FileProvider` URI to Android's package installer (`REQUEST_INSTALL_PACKAGES`).

### 1.3 Data Tampering or Injection on JSON Backup Restore
- **Threat:** Corrupted or maliciously edited `.overbolt.json` backup files overwrite valid Room SQLite history or introduce inconsistent financial/custody rows.
- **Controls (`OverBoltUniversalImportExportEngine.kt`):**
  - Two-step **Dry-Run Validation + Atomic Commit**: parses and counts every table (`trips`, `chargeSessions`, `shiftAudits`, `custodyDays`, `vehicleBaseline`) and computes/verifies the whole-payload SHA-256 signature (`VERIFIED` / `UNSIGNED_LEGACY` / `HASH_MISMATCH`) before mutating `overbolt_os.db`.

### 1.4 Client Secret & PII Leakage
- **Threat:** Hardcoded keys, personal emails, VINs, keystores, or user tokens leak into APK resources, git commits, or diagnostic logs.
- **Controls:**
  - Secrets CI gate in `.github/workflows/android-build.yml` and `android-release.yml` fails builds on `.env`, `secrets.h`, `*.keystore`/`*.jks`/`*.b64`, personal emails, VIN patterns (`1G1F...`), or exported JSON/XLSX/media files.
  - Signing keys inject exclusively from GitHub Actions Encrypted Secrets (`OVERBOLT_KEYSTORE_*`) into runner temp storage and are deleted immediately after `assembleRelease`.
  - `OverBoltDebugLogger` (`OverBolt_Debug_Log.txt`) is restricted to diagnostic telemetry/UI traces with zero credentials.

---

## Axis 2: Honest Human Mistake Cascades

### 2.1 Accidental Activation of Practice Traffic Stop Drill Live Broadcasts
- **Risk:** User tests Traffic Stop Shield indoors and accidentally posts an emergency alert across configured Bluesky/Threads/Telegram/Discord/webhook channels.
- **Control:** `Practice Test Drill` enforces a hard compile/runtime firewall strictly suppressing `SocialBroadcastDispatcher` dispatch calls while clearly marking the session as a non-broadcast drill.

### 2.2 Driver Distraction During Vehicle Motion
- **Risk:** User or passenger leaves Car Theater video or interactive phone forms open while driving.
- **Control:** Live OBD-II (`010D`) + GPS speed interlock at `> 5 mph` clears the Android Auto video surface (`AUDIO ONLY - VEHICLE MOVING`) and sets `isDrivingLocked` across distracting ledger inputs.

### 2.3 Key-Fob Battery Drain, Stuck Relay, or 12V AGM Deep Discharge
- **Risk:** Left-on ESP32 optocoupler channel drains the Bolt EV 12V AGM battery or drains/burns the spare fob in the console.
- **Control:** Channel 1 (`GPIO 15`) defaults to `LOW` (`0.0V` idle hard lockout) with a `10 kOhm` pull-down and compile-time `static_assert` enforcing `triggerBoltRemoteClimateStart()` (`4,300 ms`) `< FOB_MAX_POWER_MS` (`4,500 ms`). OBD polling (`BoltObdBleClient.kt`) suspends active CAN frames below `12.85V` (passive `ATRV`) and triggers 12V rescue below `11.85V`.

### 2.4 Cross-Keystore In-Place Upgrade Failure Causing Data Loss
- **Risk:** A user on an older ephemeral-debug-signed APK attempts to install a release-signed APK, causing Android `INSTALL_FAILED_UPDATE_INCOMPATIBLE` or prompting them to uninstall without backing up Room SQLite.
- **Control:** Pre-launch signature mismatch detection in `GitHubReleaseUpdater.checkApkUpdateCompatibility` catches the certificate difference BEFORE uninstalling and surfaces an immediate **Export Full Vault Backup (.json)** button in `VaultAndImporterScreen.kt`.
