// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

object JoystickKinematics {
    private const val EARTH_RADIUS_METERS = 6_371_000.0
    private const val MAX_STEP_MS = 5_000L

    enum class Gear(val metersPerSecond: Float) {
        WALK(1.4f), JOG(3f), BIKE(5.5f), DRIVE(13.89f)
    }

    /** Speed in m/s, bearing clockwise in degrees from true north. */
    data class Step(val point: LatLng, val speed: Float, val bearing: Float)

    /** Screen coordinates: right is east, down is south. */
    fun step(point: LatLng, dx: Double, dy: Double, gear: Gear, dtMs: Long): Step {
        if (!CoordinateConverter.isValidCoordinate(point.lat, point.lng)) {
            return Step(LatLng(0.0, 0.0), 0f, 0f)
        }
        val magnitude = hypot(dx, dy)
        if (!magnitude.isFinite() || magnitude.toFloat() == 0f || dtMs <= 0L) {
            return Step(point, 0f, 0f)
        }

        val speed = gear.metersPerSecond * magnitude.coerceAtMost(1.0).toFloat()
        // Bound a delayed callback so a suspended overlay cannot accumulate a long jump.
        val seconds = dtMs.coerceAtMost(MAX_STEP_MS) / 1000.0
        val arc = speed * seconds / EARTH_RADIUS_METERS
        val phi = Math.toRadians(point.lat)
        // Step on the unit sphere in an east/north/radial frame, including at either pole.
        val tangent = sin(arc)
        val east = dx / magnitude * tangent
        val north = -dy / magnitude * tangent
        val radial = cos(arc)
        val x = radial * cos(phi) - north * sin(phi)
        val z = radial * sin(phi) + north * cos(phi)
        val lat = Math.toDegrees(atan2(z, hypot(x, east)))
        val lng = (point.lng + Math.toDegrees(atan2(east, x)) + 540.0) % 360.0 - 180.0
        val heading = (Math.toDegrees(atan2(dx, -dy)) + 360.0) % 360.0
        return Step(LatLng(lat, lng), speed, heading.toFloat() % 360f)
    }
}
