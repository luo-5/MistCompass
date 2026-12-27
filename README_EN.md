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
3. **Coordinate Conversion, Polyline Routes & Track Recording**
   - Supports approximate **WGS-84** / **GCJ-02** / offline **BD-09** conversion, Geohash, DMS, Haversine distance & bearing in an offline Geo Toolbox (public mathematical approximations for research only; not survey-grade).
   - Supports map polyline drawing, bounded **GPX / KML** import/export via Android SAF (zero storage permissions, XXE-safe), pause/resume/seek/speed multiplier, ping-pong / once / loop modes, and an opt-in **Real Track Recorder** (interlocked against active simulation).
4. **Privacy Fuzzy Offset, Per-App Policies & Fine-Tuning**
   - Optional session-stable **Fuzzy Privacy Offset** (circular anchor / grid quantization, 500m–5km) and **Per-App Location Policies** (fixed point / fuzzy / route / passthrough) in LSPosed mode, always superseded by the 20 hardcoded restricted packages.
   - Optional Wi-Fi scan and cell info isolation (requires scoping `com.android.phone`), configurable accuracy, jitter, altitude, push interval (500–5000ms), safety auto-stop timers, and native `Location` flag preservation (disabled by default).
5. **Interactive Map Picker, Floating Joystick & Quick Controls**
   - Pure HTML5 Canvas tile picker defaulting to **OpenStreetMap (WGS-84)** with ODbL attribution, offline city search, multiple named custom HTTPS tile templates (DNS & redirect SSRF-checked), multi-format clipboard parsing (decimal / DMS / `geo:` / OSM), tagged/pinned favorites, 15 private recent locations, and JSON profile backup/restore.
   - Optional on-demand **Floating Joystick**, Quick Settings Tile, notification pause/stop controls, and dynamic favorite launcher shortcuts.
6. **Bilingual UI, Dark Theme, Diagnostics & Zero Telemetry**
   - Full Simplified Chinese & English localization (in-app switch), Mist Teal dark mode, **Status Diagnostics** with per-app scope explanation, synthetic NMEA 0183 & satellite sky view preview, allowlisted redacted diagnostics export, and an opt-in local ADB `ContentProvider` control interface. Zero backend servers or telemetry (see [`PRIVACY.md`](./PRIVACY.md)).

---

## Operating Modes & Requirements

1. **Standalone Mode (Default · No LSPosed, No Reboot, Android 10–15):**
   - **Rooted devices:** Automatically grants `android:mock_location` via `appops` on first activation and starts the foreground service immediately.
   - **Non-rooted devices:** Select **MistCompass** under Android **Developer Options → Select mock location app**.
2. **LSPosed Enhanced Mode (Optional):**
   - For rooted devices with **LSPosed** installed.
   - Enable the module in LSPosed Manager, check **System Framework (`android`)** (and optionally `com.android.phone`), and reboot once to unlock per-app scoping, the 20-package exclusion list, and Wi-Fi/cell privacy isolation.

---

### Local ADB Debug Control (Optional · Developers Only)

For owned or authorized test devices only. After completing first-launch consent, enable **Developer ADB Debug Control** in **About**. This toggle is **off by default**, stored privately, and cannot be enabled via commands or profile imports.

`DebugControlProvider` only accepts local **Shell (`UID 2000`)** and **Root (`UID 0`)** callers, and verifies caller UID, consent status, and the private opt-in switch before running any command. All writes pass through `ConfigManager.normalizeConfig()` and `RestrictedPackages` filtering. Note: on Android 12+, starting **Standalone Mode** from background via ADB may be restricted by Android's background FGS policy (`error=foreground_or_permission_required`); bring MistCompass to the foreground first or use LSPosed Enhanced Mode.

```sh
uri=content://io.github.luo5.mistcompass.debugcontrol
adb shell content call --uri "$uri" --method get_status
adb shell content call --uri "$uri" --method set_point --extra lat:s:31.2304 --extra lng:s:121.4737 --extra crs:s:WGS84
adb shell content call --uri "$uri" --method start
adb shell content call --uri "$uri" --method stop

# Single-line standard Base64 UTF-8 GPX (<= 64 KiB decoded, 2-2000 points)
track=$(base64 < test.gpx | tr -d '\r\n')
adb shell content call --uri "$uri" --method set_route_gpx --arg "$track"
```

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
