# Privacy Policy - OverBolt OS™

**Effective Date:** December 26, 2026

**OverBolt OS** is an open-source (Apache 2.0), local-first Android application for Chevrolet Bolt EV and universal vehicle telemetry, trip efficiency & IRS mileage auditing, battery health diagnostics, dashcam & Sentry monitoring, and in-car passenger tools.

## 1. Data Stored Locally on Your Device

All driving, charging, battery health, odometer, FLSA/custody audit, Sentry, and configuration records are stored **exclusively on your Android device** inside a private Room SQLite database (`overbolt_os.db`) and Jetpack DataStore preferences:

- Trip efficiency logs, GPS distance context, and business/commute/personal/medical/charity classifications.
- Charging session history, utility Time-of-Use (TOU) rates, and FIFO energy pool calculations.
- 96-cell BECM battery health snapshots, 12V resting alerts, and diagnostic trouble code (DTC) logs.
- Optional dashcam metadata, Sentry motion/shock/tow events, Traffic Stop Shield recordings, FLSA shift audits, and custody timestamps.
- Optional user-entered settings (ABRP user token, local ESP32-S3 IP/token, local IIWEY N5 dashcam IP, WebDAV/NAS backup endpoint, Watch loopback token, or optional social relay credentials).

**OverBolt OS operates zero developer-run servers, collects zero analytics, includes zero advertising SDKs, and never sells or shares your personal data.** Local databases and preferences are excluded from Google Cloud Auto-Backup (`backup_rules.xml` / `data_extraction_rules.xml`).

## 2. Optional External Network Connections

OverBolt OS only transmits data off your device when you explicitly configure or trigger an integration:

- **Open-Meteo Weather API (`https://api.open-meteo.com`):** When you refresh the Windshield Frost Predictor, your chosen latitude/longitude is sent over HTTPS to retrieve local temperature, humidity, dew point, cloud cover, and wind speed.
- **IRS Standard Mileage Rates (`https://www.irs.gov`) or Custom HTTPS JSON Feed:** When you tap **Sync IRS Rates**, OverBolt OS fetches public annual IRS business, medical, and charity mileage rates.
- **A Better Routeplanner (`https://api.iternio.com`):** Only if you manually enter your personal ABRP Generic OBD Token and enable telemetry push, live EV telemetry (SoC, power, speed, pack temperature, charging state) is sent to your ABRP account over HTTPS.
- **GitHub Releases (`https://api.github.com` / `https://github.com`):** When you tap **Check GitHub for Updates**, OverBolt OS queries public GitHub Release metadata for newer builds.
- **Optional User-Configured WebDAV / Custom Backup Endpoints:** Only when you trigger a manual network backup; public internet endpoints require HTTPS.
- **Optional User-Configured Social Broadcast Webhooks (Traffic Stop Shield):** Disabled by default and strictly suppressed during **Practice Test Drills**. Only fires to platforms/webhooks you explicitly enable and configure (e.g., Bluesky, Threads, Facebook, X, Reddit, Instagram, Telegram, Discord, or custom HTTPS webhook).
- **Local Hardware Bridges (LAN / Loopback Only):** Requests to your local IIWEY N5 dashcam (`192.168.1.254`), ESP32-S3 Sentry Bridge (`192.168.1.180`), or Amazfit Balance 2 Watch Loopback (`127.0.0.1:8765`) stay strictly on your local loopback or private Wi-Fi network.
- **Car Display Theater (`WebView`):** Loading third-party websites connects directly from your device to those third-party services under their respective privacy policies.

## 3. Android Permissions Explained

- **Bluetooth (`BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`):** Used solely to connect to your OBD2 adapter (e.g., Vgate iCar Pro 2S), trusted vehicle/family beacons, and optional BLE Guardian Tags (`neverForLocation` flag applied on Android 12+).
- **Location (`ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`):** Foreground location only (no `ACCESS_BACKGROUND_LOCATION`) for live trip distance, frost coordinates, charger directory matching, geofence trip/audit prompts, and Traffic Stop GPS stamping.
- **Camera (`CAMERA`):** Runtime-gated for local Adaptive Sentry motion detection and Biometric Traffic Stop Shield recording.
- **Microphone (`RECORD_AUDIO`):** Runtime-gated for Biometric Traffic Stop Shield audio and opt-in Sentry Live Listen.
- **Biometrics (`USE_BIOMETRIC`):** Hardware fingerprint/face prompt used locally on-device to prevent unauthorized dismissal of an active Traffic Stop Shield session.
- **Notifications & Foreground Services (`POST_NOTIFICATIONS`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `FOREGROUND_SERVICE_LOCATION`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`):** Keeps OBD2 polling, Amazfit Watch loopback sync, background trip logging, and parked Android Auto Dash Mirroring reliable while displaying persistent system notifications.
- **Zero Broad Storage Permissions:** OverBolt OS does **not** request `READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE`, `READ_MEDIA_IMAGES`, or `READ_MEDIA_VIDEO`. Receipt OCR screenshots and local videos are selected using Android's zero-permission **Photo Picker** and **Storage Access Framework (SAF)**, giving the app access only to the exact files you choose.

## 4. Data Export & Deletion

- You can export your full database at any time from the **Vault** tab as a **6-tab `.xlsx` workbook** (`Trips`, `Charging`, `BatteryHealth`, `OdometerVault`, `FLSA ShiftAudit`, `CustodyEvidence`), an MRE 902(14) SHA-256 Certified Evidence PDF, or a Two-Step Dry-Run `.overbolt.json` backup via Android's Storage Access Framework.
- You can permanently delete all locally stored data at any time by clearing the app's storage in Android Settings or uninstalling OverBolt OS.

## 5. Contact

Questions, security reports, or privacy inquiries can be submitted via the OverBolt OS™ GitHub repository (`RogueTKSystems/Overbolt-OS`) or emailed to **Rogue TK Systems™** at `support@roguetksystems.com`.
