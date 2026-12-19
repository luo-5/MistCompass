// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import java.util.concurrent.ThreadLocalRandom
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

data class LatLng(
    val lat: Double,
    val lng: Double
)

enum class RouteLoopMode {
    ONCE,
    PING_PONG,
    LOOP
}

data class RoutePoint(
    val lat: Double,
    val lng: Double,
    val bearingDegrees: Float,
    val speedMps: Float,
    val progressFraction: Double,
    val totalDistanceMeters: Double
)

/**
 * 坐标系转换与定位模拟数学工具类。
 * 提供高精度的 GCJ-02（火星坐标）-> WGS-84 迭代反算，以及拟真随机漂移计算。
 */
object CoordinateConverter {

    // Krasovsky 1940 椭球体参数
    private const val A = 6378245.0
    private const val EE = 0.00669342162296594323
    private const val EARTH_RADIUS_METERS = 6371000.0
    private const val METERS_PER_DEGREE_LAT = 111320.0

    private val COORD_NUMBER_REGEX = Regex("""[-+]?(?:\d+(?:\.\d+)?|\.\d+)(?:[eE][-+]?\d+)?""")

    /**
     * 判断坐标是否在中华人民共和国境内粗略边界之外。
     * 境外坐标无需加偏/纠偏，直接原样返回；非有限值一律视作境内边界之外（直接原样返回不加偏）。
     */
    fun outOfChina(lat: Double, lng: Double): Boolean {
        if (!lat.isFinite() || !lng.isFinite()) return true
        if (lng < 72.004 || lng > 137.8347) return true
        if (lat < 0.8293 || lat > 55.8271) return true
        return false
    }

    /**
     * 校验经纬度数值合法性。
     */
    fun isValidCoordinate(lat: Double, lng: Double): Boolean {
        return lat.isFinite() && lng.isFinite() && lat in -90.0..90.0 && lng in -180.0..180.0
    }

    /**
     * WGS-84 转 GCJ-02（正向加偏公式）。
     */
    fun wgs84ToGcj02(wgsLat: Double, wgsLng: Double): LatLng {
        if (outOfChina(wgsLat, wgsLng)) {
            return LatLng(wgsLat, wgsLng)
        }
        val (dLat, dLng) = delta(wgsLat, wgsLng)
        return LatLng(wgsLat + dLat, wgsLng + dLng)
    }

    /**
     * GCJ-02 转 WGS-84（高精度不动点迭代反算）。
     *
     * 默认阈值 1e-9 度（约 0.1 毫米级），通常 4~6 次迭代即可收敛。
     */
    fun gcj02ToWgs84(
        gcjLat: Double,
        gcjLng: Double,
        maxIterations: Int = 20,
        threshold: Double = 1e-9
    ): LatLng {
        if (outOfChina(gcjLat, gcjLng)) {
            return LatLng(gcjLat, gcjLng)
        }
        var wgsLat = gcjLat
        var wgsLng = gcjLng
        for (i in 0 until maxIterations) {
            val projected = wgs84ToGcj02(wgsLat, wgsLng)
            val errLat = projected.lat - gcjLat
            val errLng = projected.lng - gcjLng
            wgsLat -= errLat
            wgsLng -= errLng
            if (abs(errLat) <= threshold && abs(errLng) <= threshold) {
                break
            }
        }
        return LatLng(wgsLat, wgsLng)
    }

    /**
     * 在给定圆形半径内进行均匀极坐标采样，模拟真实 GNSS 静态小幅漂移。
     */
    fun applyRandomJitter(
        lat: Double,
        lng: Double,
        maxRadiusMeters: Double
    ): LatLng {
        if (!maxRadiusMeters.isFinite() || maxRadiusMeters <= 0.0) {
            return LatLng(lat, lng)
        }
        val rng = ThreadLocalRandom.current()
        // 半径开方保证在圆盘面积上均匀分布
        val radius = maxRadiusMeters * sqrt(rng.nextDouble())
        val angle = rng.nextDouble() * 2.0 * PI

        val dLat = (radius * sin(angle)) / METERS_PER_DEGREE_LAT
        val cosLat = cos(Math.toRadians(lat)).coerceAtLeast(1e-6)
        val dLng = (radius * cos(angle)) / (METERS_PER_DEGREE_LAT * cosLat)

        val jitteredLat = (lat + dLat).coerceIn(-90.0, 90.0)
        var jitteredLng = lng + dLng
        if (jitteredLng > 180.0) jitteredLng -= 360.0
        if (jitteredLng < -180.0) jitteredLng += 360.0
        return LatLng(jitteredLat, jitteredLng)
    }

    /**
     * 从文本（如地图拾取器复制的 "39.908823, 116.397470" 或带空格的字符串）中解析经纬度。
     * 约定顺序为「纬度, 经度」。
     */
    fun parseLatLngText(raw: String): LatLng? {
        if (raw.isBlank()) return null
        val matches = COORD_NUMBER_REGEX.findAll(raw.trim()).take(3).toList()
        if (matches.size != 2) return null
        val lat = matches[0].value.toDoubleOrNull() ?: return null
        val lng = matches[1].value.toDoubleOrNull() ?: return null
        return if (isValidCoordinate(lat, lng)) LatLng(lat, lng) else null
    }

    /**
     * 计算两点之间的球面距离（米）。
     */
    fun haversineDistanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dPhi = Math.toRadians(lat2 - lat1)
        val dLambda = Math.toRadians(lng2 - lng1)
        val sinDPhi = sin(dPhi / 2.0)
        val sinDLambda = sin(dLambda / 2.0)
        val a = sinDPhi * sinDPhi + cos(phi1) * cos(phi2) * sinDLambda * sinDLambda
        val c = 2.0 * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
        return EARTH_RADIUS_METERS * c
    }

    /**
     * 计算从起点指向终点的初始方位角，归一化到 [0.0, 360.0) 度（0=正北，90=正东）。
     */
    fun initialBearingDegrees(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Float {
        if (abs(lat2 - lat1) < 1e-12 && abs(lng2 - lng1) < 1e-12) {
            return 0.0f
        }
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dLambda = Math.toRadians(lng2 - lng1)
        val y = sin(dLambda) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLambda)
        val rawDeg = Math.toDegrees(atan2(y, x))
        val normalized = ((rawDeg % 360.0) + 360.0) % 360.0
        return normalized.toFloat().let { if (it >= 360.0f) 0.0f else it }
    }

    /**
     * 基于流逝时间无状态插值计算当前轨迹点坐标、航向角与速度。
     */
    fun interpolateRoutePosition(
        startLat: Double,
        startLng: Double,
        endLat: Double,
        endLng: Double,
        speedMps: Float,
        elapsedSeconds: Double,
        loopMode: RouteLoopMode
    ): RoutePoint {
        val totalDist = haversineDistanceMeters(startLat, startLng, endLat, endLng)
        val forwardBearing = initialBearingDegrees(startLat, startLng, endLat, endLng)

        if (!totalDist.isFinite() || totalDist < 0.05 ||
            !speedMps.isFinite() || speedMps <= 0f ||
            !elapsedSeconds.isFinite() || elapsedSeconds <= 0.0
        ) {
            return RoutePoint(
                lat = startLat,
                lng = startLng,
                bearingDegrees = forwardBearing,
                speedMps = 0f,
                progressFraction = 0.0,
                totalDistanceMeters = if (totalDist.isFinite()) totalDist.coerceAtLeast(0.0) else 0.0
            )
        }

        val travelDist = elapsedSeconds * speedMps.toDouble()
        val rawRatio = travelDist / totalDist

        val frac: Double
        val activeSpeed: Float
        val bearing: Float

        when (loopMode) {
            RouteLoopMode.ONCE -> {
                frac = rawRatio.coerceIn(0.0, 1.0)
                activeSpeed = if (rawRatio >= 1.0) 0.0f else speedMps
                bearing = forwardBearing
            }
            RouteLoopMode.LOOP -> {
                frac = rawRatio - floor(rawRatio)
                activeSpeed = speedMps
                bearing = forwardBearing
            }
            RouteLoopMode.PING_PONG -> {
                val legIndex = floor(rawRatio).toLong()
                val legFrac = rawRatio - floor(rawRatio)
                val isForward = (legIndex % 2L == 0L)
                frac = if (isForward) legFrac else (1.0 - legFrac)
                bearing = if (isForward) {
                    forwardBearing
                } else {
                    initialBearingDegrees(endLat, endLng, startLat, startLng)
                }
                activeSpeed = speedMps
            }
        }

        val lat = startLat + (endLat - startLat) * frac
        val deltaLng = ((endLng - startLng + 540.0) % 360.0 + 360.0) % 360.0 - 180.0
        var lng = startLng + deltaLng * frac
        lng = ((lng + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
        return RoutePoint(
            lat = lat,
            lng = lng,
            bearingDegrees = bearing,
            speedMps = activeSpeed,
            progressFraction = frac,
            totalDistanceMeters = totalDist
        )
    }

    private fun delta(lat: Double, lng: Double): Pair<Double, Double> {
        var dLat = transformLat(lng - 105.0, lat - 35.0)
        var dLng = transformLng(lng - 105.0, lat - 35.0)
        val radLat = lat / 180.0 * PI
        var magic = sin(radLat)
        magic = 1.0 - EE * magic * magic
        val sqrtMagic = sqrt(magic)
        dLat = (dLat * 180.0) / ((A * (1.0 - EE)) / (magic * sqrtMagic) * PI)
        dLng = (dLng * 180.0) / (A / sqrtMagic * cos(radLat) * PI)
        return dLat to dLng
    }

    private fun transformLat(x: Double, y: Double): Double {
        var ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0
        ret += (160.0 * sin(y / 12.0 * PI) + 320.0 * sin(y * PI / 30.0)) * 2.0 / 3.0
        return ret
    }

    private fun transformLng(x: Double, y: Double): Double {
        var ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
        ret += (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
        return ret
    }
}
