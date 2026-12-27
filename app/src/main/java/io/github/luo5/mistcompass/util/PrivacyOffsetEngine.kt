// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** WGS-84 session offsets. Reusing the session seed keeps the anchor stable across callbacks. */
object PrivacyOffsetEngine {
    private const val EARTH_METERS = 6_371_000.0
    private const val CIRCUMFERENCE = 2 * PI * EARTH_METERS
    private val radii = setOf(500L, 1000L, 3000L, 5000L)

    fun offset(lat: Double, lng: Double, mode: String, radius: Long, salt: Long): LatLng? {
        if (!CoordinateConverter.isValidCoordinate(lat, lng) || radius !in radii) return null
        val random = Random(salt)
        return when (mode) {
            "CIRCLE_ANCHOR" -> circle(lat, lng, radius, random)
            "GRID_QUANTIZE" -> grid(lat, lng, radius, random.nextDouble())
            else -> null
        }
    }

    private fun circle(lat: Double, lng: Double, radius: Long, random: Random): LatLng {
        val bearing = random.nextDouble() * 2 * PI
        val arc = sqrt(random.nextDouble()) * radius / EARTH_METERS
        val phi = Math.toRadians(lat)
        // Rotate on the unit sphere in a local frame with the origin meridian at lng.
        // atan2 remains defined for eastward and westward steps from either pole.
        val forward = cos(arc)
        val north = sin(arc) * cos(bearing)
        val east = sin(arc) * sin(bearing)
        val x = forward * cos(phi) - north * sin(phi)
        val z = forward * sin(phi) + north * cos(phi)
        val newLat = Math.toDegrees(atan2(z, hypot(x, east)))
        val newLng = lng + Math.toDegrees(atan2(east, x))
        return LatLng(newLat, (newLng + 540.0) % 360.0 - 180.0)
    }

    private fun grid(lat: Double, lng: Double, radius: Long, phase: Double): LatLng {
        // Each leg to the center costs at most radius/2: first follow a meridian,
        // then the parallel through the row center. Great-circle distance is no larger.
        val rows = ceil(CIRCUMFERENCE / (2 * radius)).toInt()
        val row = floor((lat + 90.0) / 180.0 * rows).toInt().coerceIn(0, rows - 1)
        val centerLat = (row + 0.5) * 180.0 / rows - 90.0
        val length = CIRCUMFERENCE * cos(Math.toRadians(centerLat))
        val columns = ceil(length / radius).toInt().coerceAtLeast(1)
        val column = floor((lng + 180.0) / 360.0 * columns - phase).toInt()
        val wrapped = (column + columns) % columns
        val centerLng = (wrapped + phase + 0.5) * 360.0 / columns
        return LatLng(centerLat, centerLng % 360.0 - 180.0)
    }
}
