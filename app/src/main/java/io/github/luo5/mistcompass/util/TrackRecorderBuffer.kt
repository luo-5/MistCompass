// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

/** In-memory WGS-84 fixes shared by the recording service and the export UI. */
class TrackRecorderBuffer {
    private val points = ArrayList<LatLng>()

    @get:Synchronized
    val size: Int get() = points.size

    @JvmOverloads
    @Synchronized
    fun add(point: LatLng, accuracy: Float, coarse: Boolean = false): Boolean {
        if (points.size >= MAX_POINTS || !CoordinateConverter.isValidCoordinate(point.lat, point.lng)) return false
        val maxAccuracy = if (coarse) MAX_COARSE_ACCURACY_METERS else MAX_ACCURACY_METERS
        if (!accuracy.isFinite() || accuracy <= 0f || accuracy > maxAccuracy) return false
        // Compare to the last accepted fix so small movements can accumulate.
        points.lastOrNull()?.let { previous ->
            val meters = CoordinateConverter.haversineDistanceMeters(previous.lat, previous.lng, point.lat, point.lng)
            if (meters < MIN_DISTANCE_METERS) return false
        }
        return points.add(point)
    }

    @Synchronized
    fun snapshot(): List<LatLng> = points.toList()

    @Synchronized
    fun clear() = points.clear()

    companion object {
        const val MAX_POINTS = 5000
        private const val MIN_DISTANCE_METERS = 2.0
        private const val MAX_ACCURACY_METERS = 100f
        private const val MAX_COARSE_ACCURACY_METERS = 3000f

        fun export(points: List<LatLng>): String = GpxKmlCodec.exportRecorded(points)

        /** Sample by fix index, preserving both endpoints without changing the original GPX. */
        fun forReplay(points: List<LatLng>): List<LatLng> {
            if (points.size !in 2..MAX_POINTS) return emptyList()
            if (points.any { !CoordinateConverter.isValidCoordinate(it.lat, it.lng) }) return emptyList()
            val limit = PolylineRouteEngine.MAX_POINTS
            if (points.size <= limit) return points.toList()
            val intervals = limit - 1
            return List(limit) { i -> points[(i * points.lastIndex + intervals / 2) / intervals] }
        }
    }
}
