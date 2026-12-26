// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import io.github.luo5.mistcompass.util.CoordinateConverter
import io.github.luo5.mistcompass.util.PolylineRouteEngine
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
    const val ACTION_CHECK = "$MODULE_PACKAGE_NAME.action.CHECK_STATUS"
    const val PROBE_ACTIVE = 1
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
    private const val KEY_INTERVAL = "push_interval_ms"
    private const val KEY_ALTITUDE_METERS = "altitude_meters"
    private const val KEY_BLOCK_WIFI_SCAN = "block_wifi_scan"
    private const val KEY_BLOCK_CELL_INFO = "block_cell_info"
    private const val KEY_STRIP_MOCK_FLAGS = "strip_mock_flags"
    private const val KEY_STOP_MINUTES = "stop_minutes"
    private const val KEY_STOP_AT_WALL = "stop_at_wall"
    private const val KEY_STOP_AT_ELAPSED = "stop_at_elapsed"
    private const val KEY_STOP_AFTER_ROUTE = "stop_after_route"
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
    private const val KEY_ROUTE_START_ELAPSED_MS = "route_start_elapsed_ms"
    private const val KEY_UPDATED_AT = "updated_at"
    private const val KEY_CONFIG_VERSION = "config_version"
    private const val MAX_TARGET_PACKAGES = 200
    private val PACKAGE_NAME_REGEX = Regex("""^[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+$""")

    private const val PRIVATE_PREFS_NAME = "mistcompass_standalone_config"

    enum class WorkMode {
        STANDALONE,
        LSPOSED
    }

    enum class CoordSystem {
        GCJ02,
        WGS84
    }

    fun cleanRadius(value: Long) = when (value) {
        500L, 1000L, 3000L, 5000L -> value
        else -> 1000L
    }

    private fun cleanMode(mode: String, work: WorkMode) =
        if (work == WorkMode.LSPOSED && mode in setOf("CIRCLE_ANCHOR", "GRID_QUANTIZE")) mode else ""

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
        val pushIntervalMs: Long = 1000L,
        val blockWifiScan: Boolean = true,
        val blockCellInfo: Boolean = true,
        val stripMockFlags: Boolean = false,
        val stopMinutes: Long = 0L,
        val stopAtWall: Long = 0L,
        val stopAtElapsed: Long = 0L,
        val stopAfterRoute: Boolean = false,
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
        val routeStartElapsedMs: Long = 0L,
        val routePath: String = "",
        val routePaused: Boolean = false,
        val routeRate: Float = 1f,
        val routeOffsetMs: Long = 0L,
        val fuzzyMode: String = "",
        val fuzzyRadius: Long = 1000L,
        val fuzzySalt: Long = 0L,
        val appPolicies: String = "",
        val joystickSpeed: Float = 0f,
        val joystickBearing: Float = 0f,
        val joystickElapsed: Long = 0L,
        val updatedAt: Long = 0L,
        val configVersion: Long = 0L
    ) {
        val policies by lazy { AppPolicyResolver.decode(appPolicies) }
        fun usesRoute() = routeEnabled || (workMode == WorkMode.LSPOSED &&
            policies.values.any { it.kind == AppPolicyResolver.Kind.ROUTE })

        val routeEngine by lazy {
            PolylineRouteEngine(PolylineRouteEngine.decode(routePath).ifEmpty {
                listOf(LatLng(routeStartWgsLat, routeStartWgsLng), LatLng(routeEndWgsLat, routeEndWgsLng))
            })
        }

        fun isCoordinateReady(): Boolean {
            return CoordinateConverter.isValidCoordinate(wgs84Lat, wgs84Lng)
        }

        fun isRouteReady(): Boolean {
            return routeEnabled && hasValidRoute()
        }

        fun hasValidRoute(): Boolean {
            return routeStartTimeMs > 0L &&
                CoordinateConverter.isValidCoordinate(routeStartWgsLat, routeStartWgsLng) &&
                CoordinateConverter.isValidCoordinate(routeEndWgsLat, routeEndWgsLng)
        }
    }

    fun parseTargetPackages(raw: String): Set<String> {
        return raw.split(',', ';', '\n', '\r', ' ', '\t')
            .map { it.trim() }
            .filter { it.isNotEmpty() && PACKAGE_NAME_REGEX.matches(it) }
            .distinct()
            .take(MAX_TARGET_PACKAGES)
            .toSet()
    }

    private fun safeFiniteDouble(value: Double, fallback: Double): Double =
        if (value.isFinite()) value else fallback

    private fun safeFiniteFloat(value: Float, fallback: Float): Float =
        if (value.isFinite()) value else fallback

    fun normalizeConfig(config: MockConfig): MockConfig {
        val accMin = safeFiniteFloat(config.accuracyMinMeters, 5.0f).coerceIn(1.0f, 500.0f)
        val accMax = safeFiniteFloat(config.accuracyMaxMeters, 15.0f).coerceIn(accMin, 500.0f)
        val jitter = safeFiniteDouble(config.jitterMeters, 2.5).coerceIn(0.0, 200.0)
        val altitude = safeFiniteDouble(config.altitudeMeters, 45.0).coerceIn(-500.0, 10000.0)
        val routeSpeed = safeFiniteFloat(config.routeSpeedMps, 1.4f).coerceIn(0.2f, 100.0f)

        val rawInputLat = safeFiniteDouble(config.inputLat, DEFAULT_INPUT_LAT)
        val rawInputLng = safeFiniteDouble(config.inputLng, DEFAULT_INPUT_LNG)
        val validMain = CoordinateConverter.isValidCoordinate(rawInputLat, rawInputLng)
        val inputLat = if (validMain) rawInputLat else DEFAULT_INPUT_LAT
        val inputLng = if (validMain) rawInputLng else DEFAULT_INPUT_LNG

        val rawStartLat = safeFiniteDouble(config.routeStartInputLat, DEFAULT_ROUTE_START_LAT)
        val rawStartLng = safeFiniteDouble(config.routeStartInputLng, DEFAULT_ROUTE_START_LNG)
        val validStart = CoordinateConverter.isValidCoordinate(rawStartLat, rawStartLng)
        val startLat = if (validStart) rawStartLat else DEFAULT_ROUTE_START_LAT
        val startLng = if (validStart) rawStartLng else DEFAULT_ROUTE_START_LNG

        val rawEndLat = safeFiniteDouble(config.routeEndInputLat, DEFAULT_ROUTE_END_LAT)
        val rawEndLng = safeFiniteDouble(config.routeEndInputLng, DEFAULT_ROUTE_END_LNG)
        val validEnd = CoordinateConverter.isValidCoordinate(rawEndLat, rawEndLng)
        val endLat = if (validEnd) rawEndLat else DEFAULT_ROUTE_END_LAT
        val endLng = if (validEnd) rawEndLng else DEFAULT_ROUTE_END_LNG

        val wgs = if (config.coordSystem == CoordSystem.GCJ02) {
            CoordinateConverter.gcj02ToWgs84(inputLat, inputLng)
        } else {
            LatLng(inputLat, inputLng)
        }
        val routeStartWgs = if (config.coordSystem == CoordSystem.GCJ02) {
            CoordinateConverter.gcj02ToWgs84(startLat, startLng)
        } else {
            LatLng(startLat, startLng)
        }
        val routeEndWgs = if (config.coordSystem == CoordSystem.GCJ02) {
            CoordinateConverter.gcj02ToWgs84(endLat, endLng)
        } else {
            LatLng(endLat, endLng)
        }
        val (allowedPackages, _) = RestrictedPackages.filterAllowed(
            config.targetPackages
                .map { it.trim() }
                .filter { PACKAGE_NAME_REGEX.matches(it) }
                .take(MAX_TARGET_PACKAGES)
                .toSet()
        )
        return config.copy(
            stopMinutes = config.stopMinutes.coerceIn(0L, AutoStop.MAX_MINUTES),
            stopAtElapsed = if (config.enabled && config.stopMinutes > 0) config.stopAtElapsed.coerceAtLeast(0) else 0,
            stopAtWall = if (config.enabled && config.stopMinutes > 0) config.stopAtWall.coerceAtLeast(0) else 0,
            routePath = Playback.clean(config.routePath),
            routePaused = config.routePaused,
            routeRate = Playback.rate(config.routeRate),
            routeOffsetMs = config.routeOffsetMs.coerceIn(0L, Playback.MAX_OFFSET),
            routeEnabled = config.routeEnabled && cleanMode(config.fuzzyMode, config.workMode).isEmpty(),
            fuzzyMode = cleanMode(config.fuzzyMode, config.workMode),
            fuzzyRadius = cleanRadius(config.fuzzyRadius),
            fuzzySalt = config.fuzzySalt.coerceAtLeast(0L),
            appPolicies = AppPolicyResolver.encode(AppPolicyResolver.decode(config.appPolicies)),
            joystickSpeed = config.joystickSpeed.takeIf { it.isFinite() && it in 0f..100f } ?: 0f,
            joystickBearing = config.joystickBearing.takeIf { it.isFinite() && it >= 0f && it < 360f } ?: 0f,
            joystickElapsed = config.joystickElapsed.coerceAtLeast(0L),
            targetPackages = allowedPackages,
            inputLat = inputLat,
            inputLng = inputLng,
            wgs84Lat = wgs.lat,
            wgs84Lng = wgs.lng,
            accuracyMinMeters = accMin,
            accuracyMaxMeters = accMax,
            jitterMeters = jitter,
            altitudeMeters = altitude,
            pushIntervalMs = config.pushIntervalMs.coerceIn(500L, 5000L),
            routeStartInputLat = startLat,
            routeStartInputLng = startLng,
            routeEndInputLat = endLat,
            routeEndInputLng = endLng,
            routeStartWgsLat = routeStartWgs.lat,
            routeStartWgsLng = routeStartWgs.lng,
            routeEndWgsLat = routeEndWgs.lat,
            routeEndWgsLng = routeEndWgs.lng,
            routeSpeedMps = routeSpeed,
            routeStartTimeMs = config.routeStartTimeMs.coerceAtLeast(0L),
            routeStartElapsedMs = config.routeStartElapsedMs.coerceAtLeast(0L)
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

        fun privateVersion(context: Context): Long = safeGetLong(
            context.getSharedPreferences(PRIVATE_PREFS_NAME, Context.MODE_PRIVATE), KEY_CONFIG_VERSION, 0L
        )

        fun loadPrivate(context: Context): MockConfig {
            val privatePrefs = context.getSharedPreferences(PRIVATE_PREFS_NAME, Context.MODE_PRIVATE)
            return readFromSharedPreferences(privatePrefs)
        }

        fun load(context: Context): MockConfig {
            val privatePrefs = context.getSharedPreferences(PRIVATE_PREFS_NAME, Context.MODE_PRIVATE)
            val privateCfg = readFromSharedPreferences(privatePrefs)
            val worldPrefs = getWorldReadablePrefs(context)
            if (worldPrefs != null) {
                val worldCfg = readFromSharedPreferences(worldPrefs)
                val preferWorld = if (worldCfg.configVersion != privateCfg.configVersion) {
                    worldCfg.configVersion > privateCfg.configVersion
                } else {
                    worldCfg.updatedAt > privateCfg.updatedAt
                }
                if (preferWorld && worldCfg.workMode == WorkMode.LSPOSED) {
                    return worldCfg
                }
            }
            return privateCfg
        }

        @Synchronized
        fun save(context: Context, rawConfig: MockConfig): Boolean {
            if (rawConfig.enabled && RecordingGuard.active) return false
            val privatePrefs = context.getSharedPreferences(PRIVATE_PREFS_NAME, Context.MODE_PRIVATE)
            val worldPrefs = getWorldReadablePrefs(context)
            val prevVersion = maxOf(
                safeGetLong(privatePrefs, KEY_CONFIG_VERSION, 0L),
                if (worldPrefs != null) safeGetLong(worldPrefs, KEY_CONFIG_VERSION, 0L) else 0L
            )
            // A session owns its salt. Never restore it from a document or draft.
            val previous = loadPrivate(context)
            val sessionSalt = when {
                !rawConfig.enabled || rawConfig.workMode != WorkMode.LSPOSED -> 0L
                previous.enabled && previous.fuzzySalt > 0L &&
                    !AutoStop.expired(previous, System.currentTimeMillis(), SystemClock.elapsedRealtime()) -> previous.fuzzySalt
                else -> kotlin.random.Random.nextLong(1L, Long.MAX_VALUE)
            }
            val normalized = normalizeConfig(rawConfig).copy(
                fuzzySalt = sessionSalt,
                updatedAt = System.currentTimeMillis(),
                configVersion = prevVersion + 1L
            )

            // LSPosed mode: validate & commit worldPrefs FIRST so a failed save never mutates privatePrefs.
            if (normalized.workMode == WorkMode.LSPOSED) {
                if (worldPrefs == null) {
                    return false
                }
                val payload = if (normalized.enabled) {
                    normalized
                } else {
                    redactedDisabledConfig(normalized.updatedAt, normalized.configVersion)
                }
                val worldOk = writeToSharedPreferences(worldPrefs, payload)
                if (!worldOk) {
                    return false
                }
                return writeToSharedPreferences(privatePrefs, normalized)
            }

            // Standalone mode: write full config only to privatePrefs; redact worldPrefs to minimal disabled marker.
            val privateOk = writeToSharedPreferences(privatePrefs, normalized)
            if (privateOk && worldPrefs != null) {
                writeToSharedPreferences(
                    worldPrefs,
                    redactedDisabledConfig(normalized.updatedAt, normalized.configVersion)
                )
            }
            return privateOk
        }

        @Synchronized
        fun expire(context: Context, expected: MockConfig): Boolean {
            val current = load(context)
            if (current.configVersion != expected.configVersion ||
                !AutoStop.expired(current, System.currentTimeMillis(), SystemClock.elapsedRealtime())
            ) return false
            return save(context, current.copy(enabled = false))
        }

        private fun redactedDisabledConfig(updatedAt: Long, version: Long): MockConfig {
            return MockConfig(
                workMode = WorkMode.STANDALONE,
                enabled = false,
                globalMode = false,
                targetPackages = emptySet(),
                inputLat = 0.0,
                inputLng = 0.0,
                wgs84Lat = 0.0,
                wgs84Lng = 0.0,
                routeEnabled = false,
                routeStartInputLat = 0.0,
                routeStartInputLng = 0.0,
                routeEndInputLat = 0.0,
                routeEndInputLng = 0.0,
                routeStartWgsLat = 0.0,
                routeStartWgsLng = 0.0,
                routeEndWgsLat = 0.0,
                routeEndWgsLng = 0.0,
                routeStartTimeMs = 0L,
                routeStartElapsedMs = 0L,
                updatedAt = updatedAt,
                configVersion = version
            )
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
                .putLong(KEY_INTERVAL, normalized.pushIntervalMs)
                .putString(KEY_ALTITUDE_METERS, normalized.altitudeMeters.toString())
                .putBoolean(KEY_BLOCK_WIFI_SCAN, normalized.blockWifiScan)
                .putBoolean(KEY_BLOCK_CELL_INFO, normalized.blockCellInfo)
                .putBoolean(KEY_STRIP_MOCK_FLAGS, normalized.stripMockFlags)
                .putLong(KEY_STOP_MINUTES, normalized.stopMinutes)
                .putLong(KEY_STOP_AT_WALL, normalized.stopAtWall)
                .putLong(KEY_STOP_AT_ELAPSED, normalized.stopAtElapsed)
                .putBoolean(KEY_STOP_AFTER_ROUTE, normalized.stopAfterRoute)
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
                .putLong(KEY_ROUTE_START_ELAPSED_MS, normalized.routeStartElapsedMs)
                .putString("route_path", normalized.routePath)
                .putBoolean("route_paused", normalized.routePaused)
                .putFloat("route_rate", normalized.routeRate)
                .putLong("route_offset_ms", normalized.routeOffsetMs)
                .putString("fuzzy_mode", normalized.fuzzyMode)
                .putLong("fuzzy_radius", normalized.fuzzyRadius)
                .putLong("fuzzy_salt", normalized.fuzzySalt)
                .putString("app_policies", normalized.appPolicies)
                .putFloat("joystick_speed", normalized.joystickSpeed)
                .putFloat("joystick_bearing", normalized.joystickBearing)
                .putLong("joystick_elapsed", normalized.joystickElapsed)
                .putLong(KEY_UPDATED_AT, normalized.updatedAt)
                .putLong(KEY_CONFIG_VERSION, normalized.configVersion)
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

        fun readableVersion(): Long? {
            val prefs = XSharedPreferences(MODULE_PACKAGE_NAME, PREFS_NAME)
            return safeGetLong(prefs, KEY_CONFIG_VERSION, 0L).takeIf { it > 0L }
        }

        fun getConfig(): MockConfig {
            val now = SystemClock.elapsedRealtime()
            val prefs = ensurePrefs(now) ?: return effectiveConfig()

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
            return effectiveConfig()
        }

        // Check on every hook call, even between disk reloads. Latch expiry for this version.
        private fun effectiveConfig(): MockConfig {
            val current = cachedConfig
            if (!AutoStop.expired(current, System.currentTimeMillis(), SystemClock.elapsedRealtime())) return current
            val disabled = current.copy(enabled = false)
            synchronized(this) {
                if (cachedConfig === current) cachedConfig = disabled
            }
            return disabled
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
                    if (!readable) {
                        if (!loggedMissingPrefs) {
                            loggedMissingPrefs = true
                            SafeReflection.logWarn(
                                "XSharedPreferences cannot read file yet; ensure xposedsharedprefs=true and save settings in app."
                            )
                        }
                        return null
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

    private fun safeGetString(prefs: SharedPreferences, key: String, defaultValue: String? = null): String? =
        try {
            prefs.getString(key, defaultValue)
        } catch (_: ClassCastException) {
            defaultValue
        }

    private fun safeGetBoolean(prefs: SharedPreferences, key: String, defaultValue: Boolean): Boolean =
        try {
            prefs.getBoolean(key, defaultValue)
        } catch (_: ClassCastException) {
            defaultValue
        }

    private fun safeGetFloat(prefs: SharedPreferences, key: String, defaultValue: Float): Float =
        try {
            val v = prefs.getFloat(key, defaultValue)
            if (v.isFinite()) v else defaultValue
        } catch (_: ClassCastException) {
            defaultValue
        }

    private fun safeGetLong(prefs: SharedPreferences, key: String, defaultValue: Long): Long =
        try {
            prefs.getLong(key, defaultValue)
        } catch (_: ClassCastException) {
            defaultValue
        }

    private fun safeDoubleFromString(prefs: SharedPreferences, key: String, defaultValue: Double): Double {
        val parsed = safeGetString(prefs, key, null)?.toDoubleOrNull()
        return if (parsed != null && parsed.isFinite()) parsed else defaultValue
    }

    internal fun readFromSharedPreferences(prefs: SharedPreferences): MockConfig {
        val workMode = try {
            WorkMode.valueOf(safeGetString(prefs, KEY_WORK_MODE, WorkMode.STANDALONE.name) ?: WorkMode.STANDALONE.name)
        } catch (_: Throwable) {
            WorkMode.STANDALONE
        }
        val enabled = safeGetBoolean(prefs, KEY_ENABLED, false)
        val globalMode = safeGetBoolean(prefs, KEY_GLOBAL_MODE, false)
        val rawPkgs = safeGetString(prefs, KEY_TARGET_PACKAGES, "").orEmpty()
        val (targetPackages, _) = RestrictedPackages.filterAllowed(parseTargetPackages(rawPkgs))

        val coordSystem = try {
            CoordSystem.valueOf(safeGetString(prefs, KEY_COORD_SYSTEM, CoordSystem.GCJ02.name) ?: CoordSystem.GCJ02.name)
        } catch (_: Throwable) {
            CoordSystem.GCJ02
        }

        val rawInputLat = safeDoubleFromString(prefs, KEY_INPUT_LAT, DEFAULT_INPUT_LAT)
        val rawInputLng = safeDoubleFromString(prefs, KEY_INPUT_LNG, DEFAULT_INPUT_LNG)
        val validInput = CoordinateConverter.isValidCoordinate(rawInputLat, rawInputLng)
        val inputLat = if (validInput) rawInputLat else DEFAULT_INPUT_LAT
        val inputLng = if (validInput) rawInputLng else DEFAULT_INPUT_LNG

        val defaultWgs = if (coordSystem == CoordSystem.GCJ02) {
            CoordinateConverter.gcj02ToWgs84(inputLat, inputLng)
        } else {
            LatLng(inputLat, inputLng)
        }

        val rawWgsLat = safeDoubleFromString(prefs, KEY_WGS84_LAT, defaultWgs.lat)
        val rawWgsLng = safeDoubleFromString(prefs, KEY_WGS84_LNG, defaultWgs.lng)
        val validWgs = CoordinateConverter.isValidCoordinate(rawWgsLat, rawWgsLng)
        val wgs84Lat = if (validWgs) rawWgsLat else defaultWgs.lat
        val wgs84Lng = if (validWgs) rawWgsLng else defaultWgs.lng

        val accMin = safeGetFloat(prefs, KEY_ACCURACY_MIN, 5.0f).coerceIn(1.0f, 500.0f)
        val accMax = safeGetFloat(prefs, KEY_ACCURACY_MAX, 15.0f).coerceIn(accMin, 500.0f)
        val jitter = safeDoubleFromString(prefs, KEY_JITTER_METERS, 2.5).coerceIn(0.0, 200.0)
        val altitude = safeDoubleFromString(prefs, KEY_ALTITUDE_METERS, 45.0).coerceIn(-500.0, 10000.0)

        val routeEnabled = safeGetBoolean(prefs, KEY_ROUTE_ENABLED, false)
        val rawStartLat = safeDoubleFromString(prefs, KEY_ROUTE_START_INPUT_LAT, DEFAULT_ROUTE_START_LAT)
        val rawStartLng = safeDoubleFromString(prefs, KEY_ROUTE_START_INPUT_LNG, DEFAULT_ROUTE_START_LNG)
        val validStart = CoordinateConverter.isValidCoordinate(rawStartLat, rawStartLng)
        val routeStartInputLat = if (validStart) rawStartLat else DEFAULT_ROUTE_START_LAT
        val routeStartInputLng = if (validStart) rawStartLng else DEFAULT_ROUTE_START_LNG

        val rawEndLat = safeDoubleFromString(prefs, KEY_ROUTE_END_INPUT_LAT, DEFAULT_ROUTE_END_LAT)
        val rawEndLng = safeDoubleFromString(prefs, KEY_ROUTE_END_INPUT_LNG, DEFAULT_ROUTE_END_LNG)
        val validEnd = CoordinateConverter.isValidCoordinate(rawEndLat, rawEndLng)
        val routeEndInputLat = if (validEnd) rawEndLat else DEFAULT_ROUTE_END_LAT
        val routeEndInputLng = if (validEnd) rawEndLng else DEFAULT_ROUTE_END_LNG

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

        val rawStartWgsLat = safeDoubleFromString(prefs, KEY_ROUTE_START_WGS_LAT, defaultRouteStartWgs.lat)
        val rawStartWgsLng = safeDoubleFromString(prefs, KEY_ROUTE_START_WGS_LNG, defaultRouteStartWgs.lng)
        val validStartWgs = CoordinateConverter.isValidCoordinate(rawStartWgsLat, rawStartWgsLng)
        val routeStartWgsLat = if (validStartWgs) rawStartWgsLat else defaultRouteStartWgs.lat
        val routeStartWgsLng = if (validStartWgs) rawStartWgsLng else defaultRouteStartWgs.lng

        val rawEndWgsLat = safeDoubleFromString(prefs, KEY_ROUTE_END_WGS_LAT, defaultRouteEndWgs.lat)
        val rawEndWgsLng = safeDoubleFromString(prefs, KEY_ROUTE_END_WGS_LNG, defaultRouteEndWgs.lng)
        val validEndWgs = CoordinateConverter.isValidCoordinate(rawEndWgsLat, rawEndWgsLng)
        val routeEndWgsLat = if (validEndWgs) rawEndWgsLat else defaultRouteEndWgs.lat
        val routeEndWgsLng = if (validEndWgs) rawEndWgsLng else defaultRouteEndWgs.lng

        val routeSpeedMps = safeGetFloat(prefs, KEY_ROUTE_SPEED_MPS, 1.4f).coerceIn(0.2f, 100.0f)
        val routeLoopMode = try {
            RouteLoopMode.valueOf(
                safeGetString(prefs, KEY_ROUTE_LOOP_MODE, RouteLoopMode.PING_PONG.name)
                    ?: RouteLoopMode.PING_PONG.name
            )
        } catch (_: Throwable) {
            RouteLoopMode.PING_PONG
        }
        val routeStartTimeMs = safeGetLong(prefs, KEY_ROUTE_START_TIME_MS, 0L).coerceAtLeast(0L)
        val routeStartElapsedMs = safeGetLong(prefs, KEY_ROUTE_START_ELAPSED_MS, 0L).coerceAtLeast(0L)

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
            pushIntervalMs = safeGetLong(prefs, KEY_INTERVAL, 1000L).coerceIn(500L, 5000L),
            blockWifiScan = safeGetBoolean(prefs, KEY_BLOCK_WIFI_SCAN, true),
            blockCellInfo = safeGetBoolean(prefs, KEY_BLOCK_CELL_INFO, true),
            stripMockFlags = safeGetBoolean(prefs, KEY_STRIP_MOCK_FLAGS, false),
            stopMinutes = safeGetLong(prefs, KEY_STOP_MINUTES, 0L),
            stopAtWall = safeGetLong(prefs, KEY_STOP_AT_WALL, 0L).coerceAtLeast(0L),
            stopAtElapsed = safeGetLong(prefs, KEY_STOP_AT_ELAPSED, 0L).coerceAtLeast(0L),
            stopAfterRoute = safeGetBoolean(prefs, KEY_STOP_AFTER_ROUTE, false),
            routeEnabled = routeEnabled && cleanMode(safeGetString(prefs, "fuzzy_mode").orEmpty(), workMode).isEmpty(),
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
            routeStartElapsedMs = routeStartElapsedMs,
            routePath = Playback.clean(safeGetString(prefs, "route_path", "").orEmpty()),
            routePaused = safeGetBoolean(prefs, "route_paused", false),
            routeRate = Playback.rate(safeGetFloat(prefs, "route_rate", 1f)),
            routeOffsetMs = safeGetLong(prefs, "route_offset_ms", 0L).coerceIn(0L, Playback.MAX_OFFSET),
            fuzzyMode = cleanMode(safeGetString(prefs, "fuzzy_mode", "").orEmpty(), workMode),
            fuzzyRadius = cleanRadius(safeGetLong(prefs, "fuzzy_radius", 1000L)),
            fuzzySalt = safeGetLong(prefs, "fuzzy_salt", 0L).coerceAtLeast(0L),
            appPolicies = AppPolicyResolver.encode(AppPolicyResolver.decode(safeGetString(prefs, "app_policies", "").orEmpty())),
            joystickSpeed = safeGetFloat(prefs, "joystick_speed", 0f).takeIf { it.isFinite() && it in 0f..100f } ?: 0f,
            joystickBearing = safeGetFloat(prefs, "joystick_bearing", 0f).takeIf { it.isFinite() && it >= 0f && it < 360f } ?: 0f,
            joystickElapsed = safeGetLong(prefs, "joystick_elapsed", 0L).coerceAtLeast(0L),
            updatedAt = safeGetLong(prefs, KEY_UPDATED_AT, 0L),
            configVersion = safeGetLong(prefs, KEY_CONFIG_VERSION, 0L)
        )
    }
}
