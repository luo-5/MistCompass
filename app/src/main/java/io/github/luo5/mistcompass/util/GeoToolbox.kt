// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToLong
import kotlin.math.sin

/** Offline approximations for research. Distances use the same sphere as the route player. */
object GeoToolbox {
    enum class Crs { WGS84, GCJ02, BD09 }

    private const val PHASE = PI * 3000.0 / 180.0
    private const val ALPHABET = "0123456789bcdefghjkmnpqrstuvwxyz"

    private fun LatLng.checked(): LatLng {
        require(CoordinateConverter.isValidCoordinate(lat, lng))
        return this
    }

    private fun normalize(lat: Double, lng: Double): LatLng {
        val safeLat = lat.coerceIn(-90.0, 90.0)
        val safeLng = ((lng + 540.0) % 360.0 + 360.0) % 360.0 - 180.0
        return LatLng(safeLat, safeLng)
    }

    private fun bdFromGcj(point: LatLng): LatLng {
        val radius = hypot(point.lng, point.lat) + 0.00002 * sin(PHASE * point.lat)
        val angle = atan2(point.lat, point.lng) + 0.000003 * cos(PHASE * point.lng)
        return normalize(0.006 + radius * sin(angle), 0.0065 + radius * cos(angle))
    }

    private fun gcjFromBd(point: LatLng): LatLng {
        var estimate = normalize(point.lat - 0.006, point.lng - 0.0065)
        // Refine against the forward transform to reduce residual error in repeated conversions.
        repeat(8) {
            val projected = bdFromGcj(estimate)
            val dy = point.lat - projected.lat
            val dx = point.lng - projected.lng
            if (abs(dx) + abs(dy) < 1e-11) return estimate
            estimate = normalize(estimate.lat + dy, estimate.lng + dx)
        }
        return estimate
    }

    fun convert(point: LatLng, from: Crs, to: Crs): LatLng {
        point.checked()
        if (from == to) return point
        val gcj = when (from) {
            Crs.WGS84 -> CoordinateConverter.wgs84ToGcj02(point.lat, point.lng)
            Crs.GCJ02 -> point
            Crs.BD09 -> gcjFromBd(point)
        }.checked()
        return when (to) {
            Crs.WGS84 -> CoordinateConverter.gcj02ToWgs84(gcj.lat, gcj.lng)
            Crs.GCJ02 -> gcj
            Crs.BD09 -> bdFromGcj(gcj)
        }.checked()
    }

    fun batch(text: String, from: Crs, to: Crs): List<LatLng> =
        text.lineSequence().filter { it.isNotBlank() }
            .map { convert(parse(it), from, to) }.toList().also { require(it.isNotEmpty()) }

    fun parse(text: String): LatLng = requireNotNull(CoordinateConverter.parseLatLngText(text))

    fun dms(point: LatLng): String {
        point.checked()
        fun angle(value: Double, positive: Char, negative: Char): String {
            // Round once before splitting, so 59.99999 seconds carries into the next minute.
            val ticks = (abs(value) * 36_000_000).roundToLong()
            return String.format(
                Locale.ROOT, "%d°%02d′%02d.%04d″%c",
                ticks / 36_000_000, ticks / 600_000 % 60, ticks / 10_000 % 60,
                ticks % 10_000, if (value < 0) negative else positive
            )
        }
        return angle(point.lat, 'N', 'S') + " " + angle(point.lng, 'E', 'W')
    }

    private class Interval(limit: Double) {
        private var min = -limit
        private var max = limit
        val center get() = (min + max) / 2.0

        fun split(upper: Boolean) {
            if (upper) min = center else max = center
        }
    }

    fun encode(point: LatLng, precision: Int): String {
        point.checked()
        require(precision in 1..12)
        val longitude = Interval(180.0)
        val latitude = Interval(90.0)
        return buildString(precision) {
            var digit = 0
            repeat(precision * 5) { bit ->
                val even = bit % 2 == 0
                val interval = if (even) longitude else latitude
                val upper = (if (even) point.lng else point.lat) >= interval.center
                interval.split(upper)
                digit = 2 * digit + if (upper) 1 else 0
                if (bit % 5 == 4) {
                    append(ALPHABET[digit])
                    digit = 0
                }
            }
        }
    }

    /** The center of the specified Geohash cell, with longitude as the first bit. */
    fun decode(hash: String): LatLng {
        require(hash.length in 1..12)
        val longitude = Interval(180.0)
        val latitude = Interval(90.0)
        var even = true
        for (char in hash) {
            require(char.code < 128)
            val digit = ALPHABET.indexOf(char.lowercaseChar())
            require(digit >= 0)
            for (bit in 4 downTo 0) {
                val interval = if (even) longitude else latitude
                interval.split((digit and (1 shl bit)) != 0)
                even = !even
            }
        }
        return LatLng(latitude.center, longitude.center)
    }

    fun distance(a: LatLng, b: LatLng): Double {
        a.checked()
        b.checked()
        return CoordinateConverter.haversineDistanceMeters(a.lat, a.lng, b.lat, b.lng)
    }

    fun bearing(a: LatLng, b: LatLng): Double {
        a.checked()
        b.checked()
        return CoordinateConverter.initialBearingDegrees(a.lat, a.lng, b.lat, b.lng).toDouble()
    }
}
