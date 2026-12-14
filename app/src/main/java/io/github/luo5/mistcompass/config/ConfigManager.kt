// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import io.github.luo5.mistcompass.util.CoordinateConverter
import io.github.luo5.mistcompass.util.LatLng
import io.github.luo5.mistcompass.util.RouteLoopMode
import io.github.luo5.mistcompass.util.SafeReflection
import de.robv.android.xposed.XSharedPreferences
import java.io.File

/**
 * 跨进程配置管理模块。
 * - AppConfigStore 供应用层 UI 写入（使用 LSPosed 支持的 MODE_WORLD_READABLE）
 * - HookConfigStore 供 system_server / com.android.phone 读取（通过 XSharedPreferences 节流热重载）
 */
object ConfigManager {

    const val MODULE_PACKAGE_NAME = "io.github.luo5.mistcompass"
    const val PREFS_NAME = "mistcompass_location_config"

    // 默认坐标：北京天安门（GCJ-02）
    const val DEFAULT_INPUT_LAT = 39.908823
    const val DEFAULT_INPUT_LNG = 116.397470

    // 默认轨迹起终点：上海东方明珠 -> 陆家嘴中心绿地（GCJ-02）
    const val DEFAULT_ROUTE_START_LAT = 31.239663
    const val DEFAULT_ROUTE_START_LNG = 121.499763
    const val DEFAULT_ROUTE_END_LAT = 31.236305
    const val DEFAULT_ROUTE_END_LNG = 121.503856

    private const val KEY_WORK_MODE = "work_mode"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_GLOBAL_MODE = "global_mode"
    private const val KEY_TARGET_PACKAGES = "target_packages"
    private const val KEY_INPUT_LAT = "input_lat"
    private const val KEY_INPUT_LNG = "input_lng"
    private const val KEY_COORD_SYSTEM = "coord_system"
    private const val KEY_WGS84_LAT = "wgs84_lat"
    private const val KEY_WGS84_LNG = "wgs84_lng"
    private const val KEY_ACCURACY_MIN = "accuracy_min"
    private const val KEY_ACCURACY_MAX = "accuracy_max"
    private const val KEY_JITTER_METERS = "jitter_meters"
    private const val KEY_ALTITUDE_METERS = "altitude_meters"
    private const val KEY_BLOCK_WIFI_SCAN = "block_wifi_scan"
    private const val KEY_BLOCK_CELL_INFO = "block_cell_info"
    private const val KEY_STRIP_MOCK_FLAGS = "strip_mock_flags"
    private const val KEY_ROUTE_ENABLED = "route_enabled"
    private const val KEY_ROUTE_START_INPUT_LAT = "route_start_input_lat"
    private const val KEY_ROUTE_START_INPUT_LNG = "route_start_input_lng"
    private const val KEY_ROUTE_END_INPUT_LAT = "route_end_input_lat"
    private const val KEY_ROUTE_END_INPUT_LNG = "route_end_input_lng"
    private const val KEY_ROUTE_START_WGS_LAT = "route_start_wgs_lat"
    private const val KEY_ROUTE_START_WGS_LNG = "route_start_wgs_lng"
    private const val KEY_ROUTE_END_WGS_LAT = "route_end_wgs_lat"
    private const val KEY_ROUTE_END_WGS_LNG = "route_end_wgs_lng"
    private const val KEY_ROUTE_SPEED_MPS = "route_speed_mps"
    private const val KEY_ROUTE_LOOP_MODE = "route_loop_mode"
    private const val KEY_ROUTE_START_TIME_MS = "route_start_time_ms"
    private const val KEY_UPDATED_AT = "updated_at"

    private const val PRIVATE_PREFS_NAME = "mistcompass_standalone_config"

    enum class WorkMode {
        STANDALONE,
        LSPOSED
    }

    enum class CoordSystem {
        GCJ02,
        WGS84
    }

    data class MockConfig(
        val workMode: WorkMode = WorkMode.STANDALONE,
        val enabled: Boolean = false,
        val globalMode: Boolean = false,
        val targetPackages: Set<String> = emptySet(),
        val inputLat: Double = DEFAULT_INPUT_LAT,
        val inputLng: Double = DEFAULT_INPUT_LNG,
        val coordSystem: CoordSystem = CoordSystem.GCJ02,
        val wgs84Lat: Double = CoordinateConverter.gcj02ToWgs84(DEFAULT_INPUT_LAT, DEFAULT_INPUT_LNG).lat,
        val wgs84Lng: Double = CoordinateConverter.gcj02ToWgs84(DEFAULT_INPUT_LAT, DEFAULT_INPUT_LNG).lng,
        val accuracyMinMeters: Float = 5.0f,
        val accuracyMaxMeters: Float = 15.0f,
        val jitterMeters: Double = 2.5,
        val altitudeMeters: Double = 45.0,
        val blockWifiScan: Boolean = true,
        val blockCellInfo: Boolean = true,
        val stripMockFlags: Boolean = false,
        val routeEnabled: Boolean = false,
        val routeStartInputLat: Double = DEFAULT_ROUTE_START_LAT,
        val routeStartInputLng: Double = DEFAULT_ROUTE_START_LNG,
        val routeEndInputLat: Double = DEFAULT_ROUTE_END_LAT,
        val routeEndInputLng: Double = DEFAULT_ROUTE_END_LNG,
        val routeStartWgsLat: Double = CoordinateConverter.gcj02ToWgs84(DEFAULT_ROUTE_START_LAT, DEFAULT_ROUTE_START_LNG).lat,
        val routeStartWgsLng: Double = CoordinateConverter.gcj02ToWgs84(DEFAULT_ROUTE_START_LAT, DEFAULT_ROUTE_START_LNG).lng,
        val routeEndWgsLat: Double = CoordinateConverter.gcj02ToWgs84(DEFAULT_ROUTE_END_LAT, DEFAULT_ROUTE_END_LNG).lat,
        val routeEndWgsLng: Double = CoordinateConverter.gcj02ToWgs84(DEFAULT_ROUTE_END_LAT, DEFAULT_ROUTE_END_LNG).lng,
        val routeSpeedMps: Float = 1.4f,
        val routeLoopMode: RouteLoopMode = RouteLoopMode.PING_PONG,
        val routeStartTimeMs: Long = 0L,
        val updatedAt: Long = 0L
    ) {
        fun isCoordinateReady(): Boolean {
            return CoordinateConverter.isValidCoordinate(wgs84Lat, wgs84Lng)
        }

        fun isRouteReady(): Boolean {
            return routeEnabled &&
                routeStartTimeMs > 0L &&
                CoordinateConverter.isValidCoordinate(routeStartWgsLat, routeStartWgsLng) &&
                CoordinateConverter.isValidCoordinate(routeEndWgsLat, routeEndWgsLng)
        }
    }

    fun parseTargetPackages(raw: String): Set<String> {
        return raw.split(',', ';', '\n', '\r', ' ', '\t')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
    }

    fun normalizeConfig(config: MockConfig): MockConfig {
        val accMin = config.accuracyMinMeters.coerceIn(1.0f, 500.0f)
        val accMax = config.accuracyMaxMeters.coerceIn(accMin, 500.0f)
        val jitter = config.jitterMeters.coerceIn(0.0, 200.0)
        val routeSpeed = config.routeSpeedMps.coerceIn(0.2f, 100.0f)
        val wgs = if (config.coordSystem == CoordSystem.GCJ02) {
            CoordinateConverter.gcj02ToWgs84(config.inputLat, config.inputLng)
        } else {
            LatLng(config.inputLat, config.inputLng)
        }
        val routeStartWgs = if (config.coordSystem == CoordSystem.GCJ02) {
            CoordinateConverter.gcj02ToWgs84(config.routeStartInputLat, config.routeStartInputLng)
        } else {
            LatLng(config.routeStartInputLat, config.routeStartInputLng)
        }
        val routeEndWgs = if (config.coordSystem == CoordSystem.GCJ02) {
            CoordinateConverter.gcj02ToWgs84(config.routeEndInputLat, config.routeEndInputLng)
        } else {
            LatLng(config.routeEndInputLat, config.routeEndInputLng)
        }
        val (allowedPackages, _) = RestrictedPackages.filterAllowed(config.targetPackages)
        return config.copy(
            targetPackages = allowedPackages,
            wgs84Lat = wgs.lat,
            wgs84Lng = wgs.lng,
            accuracyMinMeters = accMin,
            accuracyMaxMeters = accMax,
            jitterMeters = jitter,
            routeStartWgsLat = routeStartWgs.lat,
            routeStartWgsLng = routeStartWgs.lng,
            routeEndWgsLat = routeEndWgs.lat,
            routeEndWgsLng = routeEndWgs.lng,
            routeSpeedMps = routeSpeed
        )
    }

    /**
     * 仅在模块 App 进程调用，禁止依赖任何 Xposed API 类。
     */
    object AppConfigStore {

        @Suppress("DEPRECATION", "WorldReadableFiles")
        fun getWorldReadablePrefs(context: Context): SharedPreferences? {
            return try {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_WORLD_READABLE)
            } catch (_: SecurityException) {
                null
            } catch (_: Throwable) {
                null
            }
        }

        fun isWorldReadableAvailable(context: Context): Boolean {
            return getWorldReadablePrefs(context) != null
        }

        fun load(context: Context): MockConfig {
            val privatePrefs = context.getSharedPreferences(PRIVATE_PREFS_NAME, Context.MODE_PRIVATE)
            val privateCfg = readFromSharedPreferences(privatePrefs)
            val worldPrefs = getWorldReadablePrefs(context)
            if (worldPrefs != null) {
                val worldCfg = readFromSharedPreferences(worldPrefs)
                if (worldCfg.updatedAt > privateCfg.updatedAt) {
                    return worldCfg
                }
            }
            return privateCfg
        }

        fun save(context: Context, rawConfig: MockConfig): Boolean {
            val normalized = normalizeConfig(rawConfig).copy(updatedAt = System.currentTimeMillis())
            val privatePrefs = context.getSharedPreferences(PRIVATE_PREFS_NAME, Context.MODE_PRIVATE)
            val privateOk = writeToSharedPreferences(privatePrefs, normalized)

            val worldPrefs = getWorldReadablePrefs(context)
            val worldOk = if (worldPrefs != null) {
                val ok = writeToSharedPreferences(worldPrefs, normalized)
                if (ok) {
                    try {
                        val prefsDir = File(context.dataDir, "shared_prefs")
                        val prefsFile = File(prefsDir, "$PREFS_NAME.xml")
                        if (prefsFile.exists()) {
                            prefsFile.setReadable(true, false)
                        }
                    } catch (_: Throwable) {
                    }
                }
                ok
            } else {
                false
            }

            return if (normalized.workMode == WorkMode.LSPOSED) {
                worldOk
            } else {
                privateOk
            }
        }

        private fun writeToSharedPreferences(prefs: SharedPreferences, normalized: MockConfig): Boolean {
            return prefs.edit()
                .putString(KEY_WORK_MODE, normalized.workMode.name)
                .putBoolean(KEY_ENABLED, normalized.enabled)
                .putBoolean(KEY_GLOBAL_MODE, normalized.globalMode)
                .putString(KEY_TARGET_PACKAGES, normalized.targetPackages.joinToString("\n"))
                .putString(KEY_INPUT_LAT, normalized.inputLat.toString())
                .putString(KEY_INPUT_LNG, normalized.inputLng.toString())
                .putString(KEY_COORD_SYSTEM, normalized.coordSystem.name)
                .putString(KEY_WGS84_LAT, normalized.wgs84Lat.toString())
                .putString(KEY_WGS84_LNG, normalized.wgs84Lng.toString())
                .putFloat(KEY_ACCURACY_MIN, normalized.accuracyMinMeters)
                .putFloat(KEY_ACCURACY_MAX, normalized.accuracyMaxMeters)
                .putString(KEY_JITTER_METERS, normalized.jitterMeters.toString())
                .putString(KEY_ALTITUDE_METERS, normalized.altitudeMeters.toString())
                .putBoolean(KEY_BLOCK_WIFI_SCAN, normalized.blockWifiScan)
                .putBoolean(KEY_BLOCK_CELL_INFO, normalized.blockCellInfo)
                .putBoolean(KEY_STRIP_MOCK_FLAGS, normalized.stripMockFlags)
                .putBoolean(KEY_ROUTE_ENABLED, normalized.routeEnabled)
                .putString(KEY_ROUTE_START_INPUT_LAT, normalized.routeStartInputLat.toString())
                .putString(KEY_ROUTE_START_INPUT_LNG, normalized.routeStartInputLng.toString())
                .putString(KEY_ROUTE_END_INPUT_LAT, normalized.routeEndInputLat.toString())
                .putString(KEY_ROUTE_END_INPUT_LNG, normalized.routeEndInputLng.toString())
                .putString(KEY_ROUTE_START_WGS_LAT, normalized.routeStartWgsLat.toString())
                .putString(KEY_ROUTE_START_WGS_LNG, normalized.routeStartWgsLng.toString())
                .putString(KEY_ROUTE_END_WGS_LAT, normalized.routeEndWgsLat.toString())
                .putString(KEY_ROUTE_END_WGS_LNG, normalized.routeEndWgsLng.toString())
                .putFloat(KEY_ROUTE_SPEED_MPS, normalized.routeSpeedMps)
                .putString(KEY_ROUTE_LOOP_MODE, normalized.routeLoopMode.name)
                .putLong(KEY_ROUTE_START_TIME_MS, normalized.routeStartTimeMs)
                .putLong(KEY_UPDATED_AT, normalized.updatedAt)
                .commit()
        }
    }

    /**
     * 仅在 Hook 目标进程（system_server / com.android.phone）中使用。
     * 带 1000ms 节流刷新，避免高频位置回调导致磁盘 I/O 压力。
     */
    object HookConfigStore {

        private const val RELOAD_INTERVAL_MS = 1000L
        private const val RETRY_INIT_INTERVAL_MS = 5000L

        @Volatile
        private var xPrefs: XSharedPreferences? = null

        @Volatile
        private var cachedConfig: MockConfig = MockConfig()

        @Volatile
        private var lastCheckElapsedMs: Long = 0L

        @Volatile
        private var lastInitAttemptMs: Long = 0L

        @Volatile
        private var loggedMissingPrefs: Boolean = false

        fun getConfig(): MockConfig {
            val now = SystemClock.elapsedRealtime()
            val prefs = ensurePrefs(now) ?: return cachedConfig

            if (now - lastCheckElapsedMs >= RELOAD_INTERVAL_MS) {
                synchronized(this) {
                    val nowLocked = SystemClock.elapsedRealtime()
                    if (nowLocked - lastCheckElapsedMs >= RELOAD_INTERVAL_MS) {
                        lastCheckElapsedMs = nowLocked
                        try {
                            if (prefs.hasFileChanged()) {
                                prefs.reload()
                                cachedConfig = readFromSharedPreferences(prefs)
                            }
                        } catch (t: Throwable) {
                            SafeReflection.logError("HookConfigStore reload failed", t)
                        }
                    }
                }
            }
            return cachedConfig
        }

        private fun ensurePrefs(now: Long): XSharedPreferences? {
            xPrefs?.let { return it }
            if (now - lastInitAttemptMs < RETRY_INIT_INTERVAL_MS) {
                return null
            }
            synchronized(this) {
                xPrefs?.let { return it }
                val nowLocked = SystemClock.elapsedRealtime()
                if (nowLocked - lastInitAttemptMs < RETRY_INIT_INTERVAL_MS) {
                    return null
                }
                lastInitAttemptMs = nowLocked
                return try {
                    val prefs = XSharedPreferences(MODULE_PACKAGE_NAME, PREFS_NAME)
                    val readable = try {
                        prefs.file.canRead()
                    } catch (_: Throwable) {
                        true
                    }
                    if (!readable && !loggedMissingPrefs) {
                        loggedMissingPrefs = true
                        SafeReflection.logWarn(
                            "XSharedPreferences cannot read file yet; ensure xposedsharedprefs=true and save settings in app."
                        )
                    }
                    prefs.reload()
                    cachedConfig = readFromSharedPreferences(prefs)
                    lastCheckElapsedMs = nowLocked
                    xPrefs = prefs
                    prefs
                } catch (t: Throwable) {
                    SafeReflection.logError("Failed to initialize XSharedPreferences", t)
                    null
                }
            }
        }
    }

    private fun readFromSharedPreferences(prefs: SharedPreferences): MockConfig {
        val workMode = try {
            WorkMode.valueOf(prefs.getString(KEY_WORK_MODE, WorkMode.STANDALONE.name) ?: WorkMode.STANDALONE.name)
        } catch (_: Throwable) {
            WorkMode.STANDALONE
        }
        val enabled = prefs.getBoolean(KEY_ENABLED, false)
        val globalMode = prefs.getBoolean(KEY_GLOBAL_MODE, false)
        val rawPkgs = prefs.getString(KEY_TARGET_PACKAGES, "").orEmpty()
        val (targetPackages, _) = RestrictedPackages.filterAllowed(parseTargetPackages(rawPkgs))

        val coordSystem = try {
            CoordSystem.valueOf(prefs.getString(KEY_COORD_SYSTEM, CoordSystem.GCJ02.name) ?: CoordSystem.GCJ02.name)
        } catch (_: Throwable) {
            CoordSystem.GCJ02
        }

        val inputLat = prefs.getString(KEY_INPUT_LAT, null)?.toDoubleOrNull() ?: DEFAULT_INPUT_LAT
        val inputLng = prefs.getString(KEY_INPUT_LNG, null)?.toDoubleOrNull() ?: DEFAULT_INPUT_LNG

        val defaultWgs = if (coordSystem == CoordSystem.GCJ02) {
            CoordinateConverter.gcj02ToWgs84(inputLat, inputLng)
        } else {
            io.github.luo5.mistcompass.util.LatLng(inputLat, inputLng)
        }

        val wgs84Lat = prefs.getString(KEY_WGS84_LAT, null)?.toDoubleOrNull() ?: defaultWgs.lat
        val wgs84Lng = prefs.getString(KEY_WGS84_LNG, null)?.toDoubleOrNull() ?: defaultWgs.lng

        val accMin = prefs.getFloat(KEY_ACCURACY_MIN, 5.0f).coerceIn(1.0f, 500.0f)
        val accMax = prefs.getFloat(KEY_ACCURACY_MAX, 15.0f).coerceIn(accMin, 500.0f)
        val jitter = (prefs.getString(KEY_JITTER_METERS, null)?.toDoubleOrNull() ?: 2.5)
            .coerceIn(0.0, 200.0)
        val altitude = prefs.getString(KEY_ALTITUDE_METERS, null)?.toDoubleOrNull() ?: 45.0

        val routeEnabled = prefs.getBoolean(KEY_ROUTE_ENABLED, false)
        val routeStartInputLat = prefs.getString(KEY_ROUTE_START_INPUT_LAT, null)?.toDoubleOrNull()
            ?: DEFAULT_ROUTE_START_LAT
        val routeStartInputLng = prefs.getString(KEY_ROUTE_START_INPUT_LNG, null)?.toDoubleOrNull()
            ?: DEFAULT_ROUTE_START_LNG
        val routeEndInputLat = prefs.getString(KEY_ROUTE_END_INPUT_LAT, null)?.toDoubleOrNull()
            ?: DEFAULT_ROUTE_END_LAT
        val routeEndInputLng = prefs.getString(KEY_ROUTE_END_INPUT_LNG, null)?.toDoubleOrNull()
            ?: DEFAULT_ROUTE_END_LNG

        val defaultRouteStartWgs = if (coordSystem == CoordSystem.GCJ02) {
            CoordinateConverter.gcj02ToWgs84(routeStartInputLat, routeStartInputLng)
        } else {
            LatLng(routeStartInputLat, routeStartInputLng)
        }
        val defaultRouteEndWgs = if (coordSystem == CoordSystem.GCJ02) {
            CoordinateConverter.gcj02ToWgs84(routeEndInputLat, routeEndInputLng)
        } else {
            LatLng(routeEndInputLat, routeEndInputLng)
        }

        val routeStartWgsLat = prefs.getString(KEY_ROUTE_START_WGS_LAT, null)?.toDoubleOrNull()
            ?: defaultRouteStartWgs.lat
        val routeStartWgsLng = prefs.getString(KEY_ROUTE_START_WGS_LNG, null)?.toDoubleOrNull()
            ?: defaultRouteStartWgs.lng
        val routeEndWgsLat = prefs.getString(KEY_ROUTE_END_WGS_LAT, null)?.toDoubleOrNull()
            ?: defaultRouteEndWgs.lat
        val routeEndWgsLng = prefs.getString(KEY_ROUTE_END_WGS_LNG, null)?.toDoubleOrNull()
            ?: defaultRouteEndWgs.lng

        val routeSpeedMps = prefs.getFloat(KEY_ROUTE_SPEED_MPS, 1.4f).coerceIn(0.2f, 100.0f)
        val routeLoopMode = try {
            RouteLoopMode.valueOf(
                prefs.getString(KEY_ROUTE_LOOP_MODE, RouteLoopMode.PING_PONG.name)
                    ?: RouteLoopMode.PING_PONG.name
            )
        } catch (_: Throwable) {
            RouteLoopMode.PING_PONG
        }
        val routeStartTimeMs = prefs.getLong(KEY_ROUTE_START_TIME_MS, 0L)

        return MockConfig(
            workMode = workMode,
            enabled = enabled,
            globalMode = globalMode,
            targetPackages = targetPackages,
            inputLat = inputLat,
            inputLng = inputLng,
            coordSystem = coordSystem,
            wgs84Lat = wgs84Lat,
            wgs84Lng = wgs84Lng,
            accuracyMinMeters = accMin,
            accuracyMaxMeters = accMax,
            jitterMeters = jitter,
            altitudeMeters = altitude,
            blockWifiScan = prefs.getBoolean(KEY_BLOCK_WIFI_SCAN, true),
            blockCellInfo = prefs.getBoolean(KEY_BLOCK_CELL_INFO, true),
            stripMockFlags = prefs.getBoolean(KEY_STRIP_MOCK_FLAGS, false),
            routeEnabled = routeEnabled,
            routeStartInputLat = routeStartInputLat,
            routeStartInputLng = routeStartInputLng,
            routeEndInputLat = routeEndInputLat,
            routeEndInputLng = routeEndInputLng,
            routeStartWgsLat = routeStartWgsLat,
            routeStartWgsLng = routeStartWgsLng,
            routeEndWgsLat = routeEndWgsLat,
            routeEndWgsLng = routeEndWgsLng,
            routeSpeedMps = routeSpeedMps,
            routeLoopMode = routeLoopMode,
            routeStartTimeMs = routeStartTimeMs,
            updatedAt = prefs.getLong(KEY_UPDATED_AT, 0L)
        )
    }
}
