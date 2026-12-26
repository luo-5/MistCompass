// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.config.ConfigManager.CoordSystem
import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.util.CoordinateConverter
import io.github.luo5.mistcompass.util.GpxKmlCodec
import io.github.luo5.mistcompass.util.LatLng
import io.github.luo5.mistcompass.util.PolylineRouteEngine
import java.util.Base64

/** Stateless validation for the local provider. No command may change its authorization. */
object DebugControlDispatcher {
    private const val ROOT_UID = 0
    private const val SHELL_UID = 2000
    private const val MAX_BYTES = 64 * 1024
    private const val MAX_ENCODED = ((MAX_BYTES + 2) / 3) * 4
    private val pointKeys = setOf("lat", "lng", "crs")
    private val decimal = Regex("""[+-]?[0-9]+(?:\.[0-9]+)?""")

    fun checkUid(uid: Int) {
        if (uid != ROOT_UID && uid != SHELL_UID) throw SecurityException()
    }

    fun authorize(uid: Int, consent: Boolean, optIn: Boolean) {
        checkUid(uid)
        if (!consent || !optIn) throw SecurityException()
    }

    internal fun checkEnvelope(method: String, count: Int, arg: String?) {
        require(method.length in 1..13)
        when (method) {
            "set_point" -> require(count in 2..3 && arg == null)
            "set_route_gpx" -> require(count == 0 && arg != null && arg.length in 4..MAX_ENCODED && arg.length % 4 == 0)
            "start", "stop", "get_status" -> require(count == 0 && arg == null)
            else -> throw IllegalArgumentException()
        }
    }

    internal fun pointField(key: String, value: Any?): String {
        require(key.length == 3 && key in pointKeys)
        require(value is String || value is Int || value is Long || value is Float || value is Double)
        return value.toString().also { require(it.length in 1..64) }
    }

    fun prepare(
        method: String, fields: Map<String, String>, arg: String?, config: MockConfig,
        wall: Long, elapsed: Long
    ): MockConfig {
        checkEnvelope(method, fields.size, arg)
        val candidate = when (method) {
            "set_point" -> {
                fields.forEach { (key, value) -> pointField(key, value) }
                setPoint(fields, config)
            }
            "set_route_gpx" -> setRoute(requireNotNull(arg), config, wall, elapsed)
            "start", "stop", "get_status" -> config
            else -> throw IllegalArgumentException()
        }
        val (allowed, _) = RestrictedPackages.filterAllowed(candidate.targetPackages)
        return ConfigManager.normalizeConfig(candidate.copy(targetPackages = allowed))
    }

    private fun coordinate(raw: String?, maximum: Int): Double {
        require(raw != null && raw.length in 1..64 && decimal.matches(raw))
        // Check the decimal bounds before floating-point rounding.
        val value = raw.toBigDecimal()
        require(value.abs() <= maximum.toBigDecimal())
        return value.toDouble()
    }

    private fun MockConfig.resetMotion() = copy(
        fuzzyMode = "", fuzzySalt = 0L,
        joystickSpeed = 0f, joystickBearing = 0f, joystickElapsed = 0L,
        routePaused = false, routeOffsetMs = 0L
    )

    private fun setPoint(fields: Map<String, String>, config: MockConfig): MockConfig {
        val lat = coordinate(fields["lat"], 90)
        val lng = coordinate(fields["lng"], 180)
        val crs = when (fields["crs"]) {
            null, "WGS84" -> CoordSystem.WGS84
            "GCJ02" -> CoordSystem.GCJ02
            else -> throw IllegalArgumentException()
        }
        // The fixed point and the two route inputs share a CRS selector.
        fun routeInput(lat: Double, lng: Double) = if (crs == CoordSystem.WGS84) {
            LatLng(lat, lng)
        } else CoordinateConverter.wgs84ToGcj02(lat, lng)
        val start = routeInput(config.routeStartWgsLat, config.routeStartWgsLng)
        val end = routeInput(config.routeEndWgsLat, config.routeEndWgsLng)
        return config.resetMotion().copy(
            inputLat = lat, inputLng = lng, coordSystem = crs, routeEnabled = false,
            routeStartInputLat = start.lat, routeStartInputLng = start.lng,
            routeEndInputLat = end.lat, routeEndInputLng = end.lng
        )
    }

    private fun setRoute(arg: String, config: MockConfig, wall: Long, elapsed: Long): MockConfig {
        val bytes = Base64.getDecoder().decode(arg)
        require(bytes.size <= MAX_BYTES && Base64.getEncoder().encodeToString(bytes) == arg)
        val points = GpxKmlCodec.parse(bytes, gpxOnly = true)
        val start = points.first()
        val end = points.last()
        return config.resetMotion().copy(
            coordSystem = CoordSystem.WGS84, inputLat = config.wgs84Lat, inputLng = config.wgs84Lng,
            routeStartInputLat = start.lat, routeStartInputLng = start.lng,
            routeEndInputLat = end.lat, routeEndInputLng = end.lng,
            routePath = PolylineRouteEngine.encode(points), routeEnabled = true,
            routeStartTimeMs = wall, routeStartElapsedMs = elapsed
        )
    }
}
