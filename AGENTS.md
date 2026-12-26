# AGENTS.md — MistCompass Engineering & Compliance Guide

This file defines the mandatory architecture, compliance, coding, and verification rules for AI coding agents (including Codex) working on **MistCompass (`io.github.luo5.mistcompass`)**.

---

## 1. Project Overview

- **App Name**: MistCompass（晨雾罗盘）
- **Package / Application ID**: `io.github.luo5.mistcompass`
- **License**: `GPL-3.0-only` | **Copyright**: `Copyright (C) 2026 luo-5`
- **Purpose**: Open-source Android GNSS location debugging and location privacy research tool with a **dual-mode architecture**:
  1. **Standalone Mode (default)**: No LSPosed, no reboot. Uses Android `LocationManager` test providers via `StandaloneLocationService` (Root `appops` helper or Developer Options mock location app).
  2. **LSPosed Enhanced Mode (optional)**: Hooks `system_server` (`LocationHooker`) and `com.android.phone` (`WifiHooker`, `CellHooker`) with per-app targeting, global mode (`appId >= 10000`), hard-coded sensitive app exclusion (`RestrictedPackages`), and cross-process config sync (`XSharedPreferences`).
- **Tech Stack**: Kotlin, Android Views + ViewBinding, Material 3, `compileSdk = 35`, `targetSdk = 35`, `minSdk = 29`, Java/Kotlin 17, HTML5 Canvas map picker (`app/src/main/assets/map_picker.html`), JUnit 4, Node.js test harness (`scripts/test_map_picker.mjs`).

---

## 2. Non-Negotiable Compliance & Product Red Lines

Agents **MUST NOT** violate any of the following rules under any circumstances:

1. **Never weaken or bypass `RestrictedPackages`**:
   - `app/src/main/java/io/github/luo5/mistcompass/config/RestrictedPackages.kt` hard-codes sensitive packages (attendance, government/regulatory, ride-hailing/delivery courier, campus check-in, banking/payment).
   - It **MUST** remain enforced in BOTH the Hook layer (per-app AND global mode) and UI/config layer (`AppPickerDialog`, `ConfigManager.normalizeConfig`, and any new import/profile/ADB feature).
   - **NEVER** add a toggle, hidden flag, whitelist override, or plugin hook to disable or bypass `RestrictedPackages`. Adding verified sensitive packages is allowed.
2. **Neutral, research-oriented copy & naming only**:
   - **NEVER** use adversarial or evasion phrasing (e.g., "防检测", "过风控", "反作弊", "打卡神器", "刷单", "稳定出点", "bypass", "anti-detect", "spoof attendance") in code, comments, UI strings, docs, or commit messages.
   - Keep `stripMockFlags` labeled neutrally ("保持原生 Location 对象标记" / "Preserve native Location object flags") and **default OFF**.
   - **NEVER** add app-specific anti-detection workarounds for commercial apps.
3. **Single first-launch consent dialog ONLY**:
   - `ConsentDialog` is shown **once** on first launch (non-cancelable, 3-second countdown, manual input `"我同意"`).
   - **NEVER** add secondary confirmation dialogs, nagging popups, or persistent warning banners when toggling Global Mode, `stripMockFlags`, Wi-Fi/Cell isolation, or any new feature.
4. **No commercial map ToS violations**:
   - Default map tile source MUST remain **OpenStreetMap** (`tile.openstreetmap.org`, WGS-84) with visible `© OpenStreetMap contributors (ODbL)` attribution and non-spoofed custom User-Agent.
   - **NEVER** hardcode AMap/Baidu/Google/Tencent or other commercial tile URLs or proprietary map SDKs.
   - All user-provided custom HTTPS tile URLs MUST be validated by `MapTileValidator` (blocking non-HTTPS, localhost, private/loopback/link-local IPs, malformed hosts, and SSRF tricks).
5. **Offline-first & zero telemetry**:
   - **NEVER** add analytics, crash reporting SDKs, ads, tracking, or background cloud calls.
   - Any new Android permission (e.g., `SYSTEM_ALERT_WINDOW`, `ACCESS_FINE_LOCATION`) MUST be strictly optional/on-demand, never requested unless the user actively enables the feature, and synchronously disclosed in BOTH `PRIVACY.md` and `app/src/main/assets/legal/PRIVACY.md`.
6. **License, provenance & secrets hygiene**:
   - Every new `.kt` file MUST start with:
     ```kotlin
     // SPDX-License-Identifier: GPL-3.0-only
     // Copyright (C) 2026 luo-5
     ```
   - All new code/assets MUST be original or clearly `GPL-3.0-only`-compatible open-source components, with accurate notices added to BOTH `THIRD_PARTY_NOTICES.md` and `app/src/main/assets/legal/THIRD_PARTY_NOTICES.md`.
   - **NEVER** commit `keystore.properties`, `*.jks`, `local.properties`, real personal coordinates, device serials, private IPs, or personal emails.

---

## 3. Repository Layout & Architecture Boundaries

```text
app/src/main/java/io/github/luo5/mistcompass/
├── config/      # ConfigManager (AppConfigStore + HookConfigStore), FavoriteLocationStore, RestrictedPackages
├── hook/        # Xposed hooks running in system_server / com.android.phone (SystemLocationHook, LocationHooker, WifiHooker, CellHooker, PackageUidResolver)
├── service/     # StandaloneLocationService (App process foreground service)
├── ui/          # Activities, BottomSheets, ConsentDialog, StatusCompanion
└── util/        # Pure-JVM helpers (CoordinateConverter, MockLocationFactory, MapTileValidator, SafeReflection, RootShellHelper)
app/src/main/assets/
├── map_picker.html   # Standalone HTML5 Canvas tile picker (tested via scripts/test_map_picker.mjs)
└── legal/            # In-app offline copies of LICENSE.txt, DISCLAIMER.md, PRIVACY.md, TERMS_OF_USE.md, THIRD_PARTY_NOTICES.md
docs/
├── design/           # STYLE_GUIDE.md, ART_TODO.md
└── compliance/       # COMPLIANCE_REVIEW.md, PROVENANCE_AUDIT.md
scripts/
└── test_map_picker.mjs
```

### Critical Architectural Rules
- **Process boundary**: App-process classes (`ui/`, `service/`, `FavoriteLocationStore`, `RootShellHelper`) MUST NOT load or depend on `de.robv.android.xposed.*` (except `ConfigManager.HookConfigStore`, which is only called inside hook processes).
- **Hook safety (`system_server` / `com.android.phone`)**:
  - Wrap all reflection/hook entry points in `SafeReflection.safeRun`; never let an unhandled exception escape into `system_server`.
  - Always construct fresh `Location` / `LocationResult` objects rather than mutating shared system instances.
  - Keep `PackageUidResolver` fail-closed (unknown UID/package must NOT silently bypass `RestrictedPackages` or target checks).
  - Keep hook logs throttled and redacted by default (`verboseLocationLogs = false`: coarse 2-decimal coords and `<pkg>` placeholder).
- **Pure-JVM logic first**: Put math, parsers (GPX/KML/JSON/clipboard/NMEA), route interpolation, privacy offset/quantization, profile validation, and diagnostics evaluation into pure Kotlin classes under `util/` or `config/` with minimal Android framework coupling so they can be exhaustively unit-tested on headless CI servers.
- **Config safety & sanitization**:
  - Any new `MockConfig` field MUST have a backward-compatible default and finite/range clamping inside `ConfigManager.normalizeConfig()`.
  - Preserve `sanitizeDisabledWorldConfig()`: when switching to Standalone mode or disabling simulation, the world-readable LSPosed config file MUST be scrubbed to minimal disabled state.
- **Legal assets parity**: Whenever editing root `DISCLAIMER.md`, `PRIVACY.md`, `TERMS_OF_USE.md`, `THIRD_PARTY_NOTICES.md`, or `LICENSE`, copy the exact content into `app/src/main/assets/legal/` (`LICENSE` -> `LICENSE.txt`).
- **UI & Visual design**: Follow `docs/design/STYLE_GUIDE.md` (Mist Teal `#0F766E` / `#14B8A6`, pale mint `#F0FDFA`, amber accent `#F59E0B`, clean translucent cards, `>= 48dp` interactive targets, safe-area window insets, `prefers-reduced-motion` support in HTML). Avoid hardcoding user-facing strings in Kotlin layouts/code; put them in `res/values/strings.xml` (and `res/values-en/strings.xml` when present).

---

## 4. Mandatory Verification Commands

Before committing or opening a PR, run all checks from the repository root:

```bash
# 1. JVM unit tests (must pass 100%)
./gradlew testDebugUnitTest --no-daemon

# 2. Debug APK build (must compile with zero errors)
./gradlew assembleDebug --no-daemon

# 3. Map picker HTML/JS regression checks
node scripts/test_map_picker.mjs

# 4. Legal assets parity check (all diffs must be empty)
diff -u DISCLAIMER.md app/src/main/assets/legal/DISCLAIMER.md
diff -u PRIVACY.md app/src/main/assets/legal/PRIVACY.md
diff -u TERMS_OF_USE.md app/src/main/assets/legal/TERMS_OF_USE.md
diff -u THIRD_PARTY_NOTICES.md app/src/main/assets/legal/THIRD_PARTY_NOTICES.md
diff -u LICENSE app/src/main/assets/legal/LICENSE.txt
```

*(On Windows PowerShell, use `.\gradlew.bat` and compare SHA-256 hashes.)*

---

## 5. Git Workflow & Reporting Expectations

- Work on dedicated feature/fix branches (`feat/<short-name>`, `fix/<short-name>`); do not push directly to `main` unless explicitly instructed.
- Keep PRs focused (one cohesive feature per PR) with clear unit tests covering normal paths, malformed inputs, `NaN`/`Infinity`, and `RestrictedPackages` enforcement.
- Do **NOT** bump `versionCode` / `versionName` or create Git release tags unless explicitly requested.
- In every PR/summary, explicitly separate:
  1. **Verified in headless CI/JVM/Node** (exact commands & test counts);
  2. **Requires real rooted + LSPosed Android device testing** (e.g., `TileService`, `SYSTEM_ALERT_WINDOW` overlay, foreground service lifecycle, `system_server` hooks, Android 10–15 ROM differences).
