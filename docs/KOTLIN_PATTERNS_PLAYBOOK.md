# OverBolt OS™ Kotlin & Compose Engineering Playbook

**Published by Rogue TK Systems™**

Reference guide to the production patterns enforced across `app/src/main/java/com/example/overbolt/`.

---

## 1. Concurrency & Reactive State (`OverBoltViewModel.kt`, `BoltObdBleClient.kt`)
- **Single-Source reactive flows:** Expose read-only `StateFlow` properties from `OverBoltViewModel` (`asStateFlow()` / `stateIn(..., SharingStarted.WhileSubscribed(5000), ...)`), backed by Room DAOs and DataStore `Flow` streams.
- **UI collection:** Always collect flows lifecycle-safely in Composables via `collectAsStateWithLifecycle()`.
- **ELM327 / CAN-Bus serialization:** Protect all AT/Mode-22 request-response sequences with a coroutine `Mutex` in `BoltObdBleClient.kt` so UI triggers (e.g., 96-cell scan) and background polling loops never interleave `ATSH`/`ATCRA` headers.
- **Blocking I/O isolation:** Run file exports (`.xlsx`, PDF, JSON), OkHttp release/APK streams (`GitHubReleaseUpdater.kt`), and Room batch commits inside `Dispatchers.IO` (`withContext(Dispatchers.IO)`).

## 2. Database Integrity & Lossless Migrations (`OverBoltDatabase.kt`)
- **Immutable schema discipline:** `OverBoltDatabase` is currently `version = 3` (`MIGRATION_2_3`). Never enable `fallbackToDestructiveMigration()`. Any future schema extension (such as `MIGRATION_3_4` for Pub 463 debouncing fields) must supply explicit SQL `ALTER TABLE` / `CREATE TABLE` statements and an automated Robolectric migration test.
- **Batch resilience:** Wrap large bulk inserts/imports inside `OverBoltDatabase` transactions and always route user restores through two-step `OverBoltUniversalImportExportEngine.dryRunValidateMasterBundle(...)` before committing to Room.

## 3. Adaptive Material 3 Compose & Accessibility (`ui/screens/`, `ui/theme/`)
- **Navigation adaptation:** Support both compact portrait `NavigationBar` and medium/expanded tablet or foldable `NavigationRail` layouts without hardcoding pixel dimensions.
- **Touch target floor (`48.dp`):** All primary and secondary interactive controls maintain at least `48.dp x 48.dp` hit targets (sizing only inner `Icon` visuals or placing `Modifier.minimumInteractiveComponentSize()` prior to smaller custom sizes and `.clickable`).
- **Automated UI targetability:** Attach unique `snake_case` `Modifier.testTag("...")` identifiers and non-null `contentDescription` labels on interactive buttons, inputs, and cards.

## 4. Hardware Safety, 3-Tier Comments & Privacy Seams
- **Driving interlock:** Gate distracting video surfaces and interactive ledger forms behind `isDrivingLocked` (`speedMph > theaterVideoCutoffSpeedMph.coerceIn(1, 123)`, configured at the bottom of Vault and defaulting to `5 mph`).
- **3-Level Learner Comments:** Annotate Kotlin modules with progressive `[L3 Basic]`, `[L2 Intermediate]`, and `[L1 Advanced]` KDoc guidance without em dashes.
- **Practice Drill firewall:** Keep `Practice Test Drill` strictly isolated from `SocialBroadcastDispatcher` so simulated tests never publish alerts.
- **Pure-FOSS / Modularity seams:** Keep `ReceiptOcrProvider` decoupled from Google ML Kit (`MlKitReceiptAndChargeOcrEngine.kt`) and keep `.xlsx` serialization pure Kotlin ZIP/OpenXML (`OverBoltExporterAndDiagnostics.kt`, zero Apache POI).
