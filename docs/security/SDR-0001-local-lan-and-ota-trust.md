# SDR-0001: Private LAN Transport Policy & Direct In-App GitHub Releases OTA Verification

- **Status:** Accepted (`CHANNEL_DIRECT`)
- **Date:** 2026-12-27
- **Owners:** Rogue TK Systems™

## 1. Risk
1. **LAN Cleartext vs Public HTTPS:** OverBolt OS communicates with local-only in-car hardware over IPv4 LAN/loopback (`192.168.1.254` IIWEY N5 Novatek HTTP server, `192.168.1.180` ESP32-S3 HTTP bridge, `127.0.0.1:8765` Amazfit Watch loopback bridge), where self-signed/TLS-less embedded servers are standard, while simultaneously fetching public internet feeds (GitHub Releases, Open-Meteo, IRS rates, ABRP, social webhooks). Setting `cleartextTrafficPermitted="false"` globally at `<base-config>` would break all local hardware bridges.
2. **In-App APK Self-Updater (`REQUEST_INSTALL_PACKAGES`):** OverBolt OS explicitly targets non-Play-Store direct distribution (`CHANNEL_DIRECT`). Without cryptographic and metadata pre-checks, downloading and invoking the Android installer on a remote `.apk` asset risks installing corrupted payloads, downgraded versions, or incompatible signing certificates that strand user data.

## 2. Implementation
1. **Split Network Security (`app/src/main/res/xml/network_security_config.xml` + `OverBoltNetworkSecurity`):**
   - Explicitly pins `cleartextTrafficPermitted="false"` on all 14 public internet domains (`github.com`, `githubusercontent.com`, `open-meteo.com`, `iternio.com`, `irs.gov`, social APIs).
   - Leaves `<base-config cleartextTrafficPermitted="true" />` only so private LAN hardware (`192.168.x.x`, `10.x.x.x`, `172.16.x.x`, `.local`, `127.0.0.1`) functions out of the box, enforced at runtime by `OverBoltNetworkSecurity.requireHttpsForPublicInternet(...)` rejecting plain `http://` for any non-LAN host.
2. **Direct In-App OTA Pipeline (`AndroidManifest.xml`, `file_paths.xml`, `GitHubReleaseUpdater.kt`):**
   - Declares `<uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />` and `<cache-path name="apk_updates" path="updates/" />` under scoped `FileProvider`.
   - `downloadApkToCache` requires `https://`, streams to temp `.part` file, verifies minimum size (`>= 100 KB`) and ZIP/APK header (`PK`), and stages cleanly in cache.
   - `checkApkUpdateCompatibility` verifies matching `packageName`, non-downgrade `versionCode`, and SHA-256 signing certificate intersection via `PackageManager.GET_SIGNING_CERTIFICATES` before invoking Android's system package installer (`launchSystemApkInstaller`).

## 3. Rejected Simpler Alternatives
- **Browser-Only `Intent.ACTION_VIEW` Handoff:** Rejected by user directive because OverBolt OS will never be published on Google Play and must update directly in-app in one flow.
- **Blindly Disabling All Cleartext Globally:** Rejected because Novatek/IIWEY firmware, ESP32-S3 AsyncWebServer bridges, and `127.0.0.1` loopback watch listeners rely on local HTTP.

## 4. Trade-Offs
- This configuration is strictly incompatible with Google Play Store (`CHANNEL_STORE_MANAGED`) due to `REQUEST_INSTALL_PACKAGES`; if a Play build is ever desired in the future, compile-time manifest/source isolation would be required to strip `REQUEST_INSTALL_PACKAGES` and `launchSystemApkInstaller`.
- Users switching from an ephemeral-debug-signed APK to a permanently signed Release APK must still export a Vault JSON backup once (`Export Full Vault Backup (.json)`) before reinstalling, which the pre-install compatibility check guides clearly.

## 5. Automated Verification
- `ExampleRobolectricTest`:
  - `network security rejects public http URLs while permitting local LAN bridges and valid manifest permissions` asserts `requireHttpsForPublicInternet` rejects `http://example.com/...`, permits `192.168.1.180` / `127.0.0.1` / `.local`, verifies `isSelfApkInstallDeclared(context) == true`, and ensures zero broad-storage/spyware permissions are present.
  - `GitHubReleaseUpdater picks highest versionCode release over stale index-0 prerelease and flags older remotes` and `GitHubReleaseUpdater normalizes Overbolt-OS and migrates legacy repository slug` verify release selection and `RogueTKSystems/Overbolt-OS` slug normalization (including migrating legacy owner/repo preferences).
