# MistCompass (晨雾罗盘)

> An open-source Android GNSS location debugging and location-privacy research tool built with **Kotlin + Android + LSPosed API** (**Dual-Mode Architecture: Standalone Mode by default without LSPosed/reboot + optional LSPosed Enhanced Mode**).
>
> **License:** `GPL-3.0-only` | **Version:** `v0.0.2` | **Repository:** <https://github.com/luo-5/MistCompass>  
> **中文文档：** [README.md](./README.md)

---

## ⚠️ Important Disclaimer & Prohibited Uses

Please read [`DISCLAIMER.md`](./DISCLAIMER.md) and [`TERMS_OF_USE.md`](./TERMS_OF_USE.md) carefully before downloading, building, or using this software.

1. **Intended Purpose Only:** Strictly for personal technical research, authorized app location debugging/testing, and lawful location-privacy exploration.
2. **Strictly Prohibited:** Attendance/check-in/campus-run fraud, ride-hailing/food-delivery order fraud, interfering with health codes or electronic/judicial supervision, bypassing drone geofences, telecom fraud, gambling, money laundering, game cheating, stalking, or circumventing third-party security/risk controls.
3. **Built-in Anti-Abuse Restriction List:** 20 sensitive applications (work/campus attendance, government/anti-fraud/traffic supervision, ride-hailing/delivery rider apps, major banking/payment apps) are hardcoded in [`RestrictedPackages.kt`](./app/src/main/java/io/github/luo5/mistcompass/config/RestrictedPackages.kt) (also viewable offline inside the **About** screen) and are strictly bypassed in both the LSPosed hook core (including Global Mode) and the UI app picker.
4. **Safety Notice:** Never enable location simulation while driving, hiking, sailing, or in emergency situations.

---

## Key Features

1. **Dual-Mode Location Engine (Standalone Default + Optional LSPosed Enhanced)**
   - **Standalone Mode (Default, No LSPosed / No Reboot):** Dispatches static coordinates and live routes through Android's standard `LocationManager` TestProvider API via a foreground service (`StandaloneLocationService`), supporting one-tap Root `appops` grant or non-rooted Developer Options mock location selection.
   - **LSPosed Enhanced Mode (Optional):** Intercepts `LocationProviderManager` / `LocationManagerService` in `system_server` for per-app UID/package dispatch or Global Mode (automatically excluding core system UIDs `< 10000`, the module itself, and the 20 hardcoded restricted packages).
2. **Active Delivery Without GNSS Fix**
   - Monitors location listener lifecycles and periodically delivers configured test coordinates when hardware GNSS signals are unavailable.
3. **Coordinate Conversion & Dynamic Route Simulation**
   - Supports approximate **WGS-84** ↔ **GCJ-02** conversion (public mathematical approximation for research/debugging only; not survey-grade).
   - Supports linear start-to-end route interpolation with real-time speed/bearing calculation and ping-pong / once / loop modes.
4. **Location Privacy Isolation & Fine-Tuning**
   - Optional Wi-Fi scan and cell info isolation for selected target apps in LSPosed Enhanced Mode (requires scoping `com.android.phone`).
   - Configurable accuracy range, random jitter radius, and optional preservation of native `Location` object flags (disabled by default).
5. **Interactive Map Picker & Local Favorites**
   - Pure HTML5 Canvas tile picker defaulting to **OpenStreetMap (WGS-84)** with visible ODbL attribution, automatic retry, optional user-configured HTTPS tile templates, coordinate jump, clipboard parsing, and local favorites.
6. **Offline Legal Docs & Zero Telemetry**
   - No backend servers, analytics, crash reporting, or ad SDKs; all configurations and legal texts stay completely local (see [`PRIVACY.md`](./PRIVACY.md)).

---

## Operating Modes & Requirements

1. **Standalone Mode (Default · No LSPosed, No Reboot, Android 10–15):**
   - **Rooted devices:** Automatically grants `android:mock_location` via `appops` on first activation and starts the foreground service immediately.
   - **Non-rooted devices:** Select **MistCompass** under Android **Developer Options → Select mock location app**.
2. **LSPosed Enhanced Mode (Optional):**
   - For rooted devices with **LSPosed** installed.
   - Enable the module in LSPosed Manager, check **System Framework (`android`)** (and optionally `com.android.phone`), and reboot once to unlock per-app scoping, the 20-package exclusion list, and Wi-Fi/cell privacy isolation.

---

## Local Build

```powershell
# 1. Configure local.properties pointing to your Android SDK
# sdk.dir=C\:\\Users\\<User>\\android-dev\\android-sdk

# 2. Run unit tests and assemble Debug APK (>= 2 GB free RAM recommended)
# Windows:
.\gradlew.bat testDebugUnitTest assembleDebug
# Linux / macOS:
./gradlew testDebugUnitTest assembleDebug

# 3. Verify map picker JS logic
node scripts/test_map_picker.mjs
```

Release signing can be injected via a root-level `keystore.properties` (gitignored) or environment variables `MISTCOMPASS_STORE_FILE`, `MISTCOMPASS_STORE_PASSWORD`, `MISTCOMPASS_KEY_ALIAS`, and `MISTCOMPASS_KEY_PASSWORD`.

---

## Screenshots

| First-Launch Consent | Location (Dual-Mode) | Route Simulation | Apps & Privacy |
| :---: | :---: | :---: | :---: |
| ![Consent](docs/images/test_consent_countdown.png) | ![Location](docs/images/ui_tab_location.png) | ![Route](docs/images/ui_tab_route.png) | ![Apps](docs/images/ui_tab_apps.png) |

| Map Picker (OSM) | App Picker | About & Licenses |
| :---: | :---: | :---: |
| ![Map Picker](docs/images/ui_map_picker.png) | ![App Picker](docs/images/ui_app_picker.png) | ![About](docs/images/ui_about.png) |

---

## License & Notices

- Source code is licensed under **GNU General Public License v3.0 only ([`GPL-3.0-only`](./LICENSE))**.
- Third-party components, map attributions, and AI-assisted artwork disclosures are listed in [`THIRD_PARTY_NOTICES.md`](./THIRD_PARTY_NOTICES.md).
- Report security issues privately via [`SECURITY.md`](./SECURITY.md); read [`CONTRIBUTING.md`](./CONTRIBUTING.md) before opening a PR.
