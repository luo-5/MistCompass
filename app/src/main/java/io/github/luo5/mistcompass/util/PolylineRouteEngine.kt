// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import kotlin.math.min

/** Immutable WGS-84 route with a cumulative distance index for random access. */
class PolylineRouteEngine(points: List<LatLng>) {
    private val vertices = points.also { require(valid(it)) }.toList()
    private val cumulative = DoubleArray(vertices.size)

    init {
        for (i in 1..vertices.lastIndex) {
            val a = vertices[i - 1]
            val b = vertices[i]
            cumulative[i] = cumulative[i - 1] +
                CoordinateConverter.haversineDistanceMeters(a.lat, a.lng, b.lat, b.lng)
        }
    }

    val pointCount: Int get() = vertices.size
    val distanceMeters: Double get() = cumulative.last()

    fun durationSeconds(speed: Float): Double =
        if (speed.isFinite() && speed > 0) distanceMeters / speed else 0.0

    private fun position(meters: Double): LatLng {
        if (meters <= 0) return vertices.first()
        if (meters >= distanceMeters) return vertices.last()
        val index = cumulative.binarySearch(meters)
        if (index >= 0) return vertices[index]
        val next = -index - 1
        val prev = next - 1
        val fraction = (meters - cumulative[prev]) / (cumulative[next] - cumulative[prev])
        val a = vertices[prev]
        val b = vertices[next]
        val delta = (b.lng - a.lng + 540.0) % 360.0 - 180.0
        return LatLng(
            a.lat + (b.lat - a.lat) * fraction,
            (a.lng + delta * fraction + 540.0) % 360.0 - 180.0
        )
    }

    fun sample(speed: Float, seconds: Double, mode: RouteLoopMode): RoutePoint {
        val start = vertices.first()
        val end = vertices.last()
        val elapsed = seconds.takeIf { it.isFinite() && it > 0 && (it * speed).isFinite() } ?: 0.0
        if (vertices.size == 2) {
            return CoordinateConverter.interpolateRoutePosition(
                start.lat, start.lng, end.lat, end.lng, speed, elapsed, mode
            )
        }

        val duration = durationSeconds(speed)
        if (distanceMeters < 0.05 || duration <= 0 || !(elapsed / duration).isFinite()) {
            return RoutePoint(start.lat, start.lng, 0f, 0f, 0.0, distanceMeters)
        }
        val legs = elapsed / duration
        val reverse = mode == RouteLoopMode.PING_PONG && legs % 2 >= 1.0
        val progress = when (mode) {
            RouteLoopMode.ONCE -> legs.coerceAtMost(1.0)
            RouteLoopMode.LOOP -> legs % 1
            RouteLoopMode.PING_PONG -> if (reverse) 2.0 - legs % 2 else legs % 2
        }
        val meters = progress * distanceMeters
        val point = position(meters)
        // The chord over a short distance window turns smoothly even across north.
        val radius = min(2.0, distanceMeters / 8)
        val direction = if (reverse) -radius else radius
        val from = position(meters - direction)
        val to = position(meters + direction)
        val bearing = CoordinateConverter.initialBearingDegrees(from.lat, from.lng, to.lat, to.lng)
        val stopped = elapsed == 0.0 || (mode == RouteLoopMode.ONCE && legs >= 1)
        return RoutePoint(point.lat, point.lng, bearing, if (stopped) 0f else speed, progress, distanceMeters)
    }

    companion object {
        const val MAX_POINTS = 2000

        private fun valid(points: List<LatLng>) = points.size in 2..MAX_POINTS &&
            points.all { CoordinateConverter.isValidCoordinate(it.lat, it.lng) }

        fun encode(points: List<LatLng>): String =
            if (valid(points)) points.joinToString("\n") { "${it.lat},${it.lng}" } else ""

        fun decode(text: String): List<LatLng> {
            if (text.length > MAX_POINTS * 64 || text.isBlank()) return emptyList()
            val points = ArrayList<LatLng>()
            for (line in text.trim().lineSequence()) {
                if (points.size == MAX_POINTS || line.length > 64) return emptyList()
                val separator = line.indexOf(',')
                if (separator < 1) return emptyList()
                val lat = line.substring(0, separator).toDoubleOrNull() ?: return emptyList()
                val lng = line.substring(separator + 1).toDoubleOrNull() ?: return emptyList()
                if (!CoordinateConverter.isValidCoordinate(lat, lng)) return emptyList()
                points.add(LatLng(lat, lng))
            }
            return if (points.size >= 2) points else emptyList()
        }
    }
}
