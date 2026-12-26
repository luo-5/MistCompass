// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import java.util.concurrent.ThreadLocalRandom

/**
 * Pure-JVM sample generator shared by LocationHooker and StandaloneLocationService
 * so coordinate, route, altitude, accuracy, and mock-flag policy stay consistent.
 */
object MockLocationFactory {

    data class Sample(
        val latitude: Double,
        val longitude: Double,
        val altitudeMeters: Double,
        val accuracyMeters: Float,
        val speedMps: Float,
        val bearingDegrees: Float,
        val preserveMockFlag: Boolean,
        val satellites: Int?
    ) {
        val verticalAccuracyMeters get() = (accuracyMeters * 1.2f).coerceAtLeast(3f)
        val speedAccuracyMps get() = if (speedMps > 0f) 0.5f else 0.1f
        val bearingAccuracyDegrees get() = if (speedMps > 0f) 8f else 15f
    }

    fun computeSample(
        provider: String,
        config: MockConfig,
        elapsedRouteSeconds: Double,
        rng: ThreadLocalRandom = ThreadLocalRandom.current()
    ): Sample {
        val lat: Double
        val lng: Double
        val speed: Float
        val bearing: Float
        if (config.isRouteReady()) {
            val pt = CoordinateConverter.interpolateRoutePosition(
                config.routeStartWgsLat,
                config.routeStartWgsLng,
                config.routeEndWgsLat,
                config.routeEndWgsLng,
                config.routeSpeedMps,
                elapsedRouteSeconds.coerceAtLeast(0.0),
                config.routeLoopMode
            )
            val jittered = CoordinateConverter.applyRandomJitter(
                pt.lat,
                pt.lng,
                config.jitterMeters.coerceAtMost(1.2)
            )
            lat = jittered.lat
            lng = jittered.lng
            speed = if (pt.speedMps > 0f) pt.speedMps * (0.95f + rng.nextFloat() * 0.10f) else 0.0f
            bearing = pt.bearingDegrees
        } else {
            val jittered = CoordinateConverter.applyRandomJitter(
                config.wgs84Lat,
                config.wgs84Lng,
                config.jitterMeters
            )
            lat = jittered.lat
            lng = jittered.lng
            speed = 0.0f
            bearing = 0.0f
        }

        val accMin = config.accuracyMinMeters.takeIf { it.isFinite() }?.coerceIn(1.0f, 500.0f) ?: 5.0f
        val accMax = config.accuracyMaxMeters.takeIf { it.isFinite() }?.coerceIn(accMin, 500.0f) ?: accMin
        val accuracy = if (accMax > accMin) accMin + rng.nextFloat() * (accMax - accMin) else accMin
        val baseAlt = config.altitudeMeters.takeIf { it.isFinite() } ?: 45.0
        val altitude = (baseAlt + (rng.nextDouble() - 0.5) * 0.6).coerceIn(-500.0, 10000.0)
        val sats = if (provider == "gps") rng.nextInt(9, 16) else null

        return Sample(
            latitude = lat,
            longitude = lng,
            altitudeMeters = altitude,
            accuracyMeters = accuracy,
            speedMps = speed,
            bearingDegrees = bearing,
            preserveMockFlag = !config.stripMockFlags,
            satellites = sats
        )
    }

    fun computeElapsedRouteSeconds(
        config: MockConfig,
        nowWallMs: Long,
        nowElapsedMs: Long
    ): Double {
        return if (config.routeStartElapsedMs > 0L && nowElapsedMs >= config.routeStartElapsedMs) {
            (nowElapsedMs - config.routeStartElapsedMs) / 1000.0
        } else {
            (nowWallMs - config.routeStartTimeMs).coerceAtLeast(0L) / 1000.0
        }
    }

    fun coarseCoordText(lat: Double, lng: Double): String {
        return String.format(java.util.Locale.US, "(%.2f, %.2f)", lat, lng)
    }
}
