# Distribution Guide: GitHub Releases (Direct APK) & F-Droid FOSS Build

OverBolt OS is a direct-distribution (`CHANNEL_DIRECT`) Android project built for **GitHub Releases** with optional **F-Droid / Pure-FOSS** compatibility. It is **not** distributed on Google Play Store.

---

## 1. GitHub Releases (Automatic via GitHub Actions)

- **Continuous Builds:** Every push or pull request to `main`/`master` runs `.github/workflows/android-build.yml`, executes unit/Robolectric tests, checks secret hygiene, and uploads Debug and Release APK artifacts.
- **Direct In-App OTA Self-Updater:** OverBolt OS declares `REQUEST_INSTALL_PACKAGES` and `FileProvider` (`cacheDir/updates/`) so users can tap **Vault -> Check GitHub for Updates -> Install Update** directly inside the app with SHA-256 signing-certificate verification and zero browser hops.
- **Tagged Releases:** Push a semantic version tag to automatically create a GitHub Release with attached APKs and Amazfit Balance 2 watch bundles:
  ```bash
  git tag v2.2.0
  git push origin v2.2.0
  ```

---

## 2. Release Signing in GitHub Actions Secrets

1. Generate an upload keystore locally (keep this file **offline** and **never** commit it):
   ```bash
   keytool -genkey -v -keystore my-upload-key.jks \
     -keyalg RSA -keysize 2048 -validity 10000 -alias upload
   ```
2. Base64-encode the keystore:
   ```bash
   base64 -w 0 my-upload-key.jks
   ```
3. In GitHub -> **Settings -> Secrets and variables -> Actions**, add:
   - `OVERBOLT_KEYSTORE_B64`: The Base64 string from step 2.
   - `OVERBOLT_KEYSTORE_PASSWORD`: Your keystore password.
   - `OVERBOLT_KEY_ALIAS`: Your key alias (e.g., `upload`).
   - `OVERBOLT_KEY_PASSWORD`: Your key password.

---

## 3. Permissions & Storage Hygiene (`CHANNEL_DIRECT`)

- **Zero Broad Storage Permissions:** No `READ_EXTERNAL_STORAGE`, `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, or `MANAGE_EXTERNAL_STORAGE`. Receipt OCR and exports use Android Photo Picker & Storage Access Framework (SAF).
- **Zero Accessibility / Overlay Permissions:** No `SYSTEM_ALERT_WINDOW` or `BIND_ACCESSIBILITY_SERVICE`.
- **Direct In-App OTA Updates:** Declares `REQUEST_INSTALL_PACKAGES` exclusively for **Vault -> Check GitHub for Updates -> Install Update**, verifying HTTPS transport, package ID, monotonic `versionCode`, and SHA-256 signing key match before invoking Android's system package installer.
- **`FOREGROUND_SERVICE_CONNECTED_DEVICE`:** Used strictly for active BLE/SPP OBD2 telemetry polling with an ongoing notification.

---

## 4. F-Droid Readiness & Pure-FOSS Build Path

F-Droid requires 100% Free and Open-Source Software (FOSS) with zero closed-source Google binary blobs.

### Already F-Droid Ready in OverBolt OS
- **Open-Source License:** Apache License 2.0 (`LICENSE`).
- **Fastlane Metadata:** Standard `fastlane/metadata/android/en-US/` directory included.
- **Reproducible APK Signing Block:** `dependenciesInfo { includeInApk = false }` is already configured in `app/build.gradle.kts`.
- **Unused Proprietary Location SDK Removed:** `play-services-location` is commented out in active dependencies.

### Single Remaining Proprietary Dependency (Receipt OCR Seam)
The default build uses Google ML Kit (`com.google.mlkit:text-recognition`) inside `MlKitReceiptAndChargeOcrEngine.kt` for offline receipt screenshot scanning.

To build a **100% pure-FOSS F-Droid APK**:
1. Swap the single binding in `OverBoltViewModel.kt` from `MlKitReceiptAndChargeOcrEngine(application)` to `ManualFallbackReceiptOcrProvider()` (or a FOSS Tesseract4Android implementation of `ReceiptOcrProvider`).
2. Comment out `implementation(libs.mlkit.text.recognition)` and `alias(libs.plugins.google.services)` in `app/build.gradle.kts` (and `MlKitReceiptAndChargeOcrEngine`'s ML Kit imports).
3. Build with `./gradlew :app:assembleRelease` so the resulting APK has zero proprietary Google binaries and passes `fdroid scanner`.
