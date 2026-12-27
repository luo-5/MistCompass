// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class PrivacyOffsetEngineTest {
    private val modes = listOf("CIRCLE_ANCHOR", "GRID_QUANTIZE")
    private val radii = listOf(500L, 1000L, 3000L, 5000L)

    @Test fun saltKeepsOffsetsStableAcrossCallbacks() {
        for (mode in modes) {
            fun sample(seed: Long) = PrivacyOffsetEngine.offset(13.0, -23.0, mode, 500L, seed)
            val initial = sample(33L)
            assertNotNull(initial)
            assertEquals(initial, sample(33L))
            assertNotEquals(initial, sample(34L))
        }
    }

    @Test fun boundariesAndRandomPointsStayInRadiusAndQuantizingTwiceIsStable() {
        val random = Random(301)
        val points = mutableListOf(
            LatLng(90.0, 0.0), LatLng(-90.0, -180.0), LatLng(89.999999, -179.99999),
            LatLng(-89.999999, 179.99999), LatLng(0.0, 180.0), LatLng(0.0, -180.0)
        )
        repeat(256) { points.add(LatLng(random.nextDouble(-90.0, 90.0), random.nextDouble(-180.0, 180.0))) }
        for (mode in modes) for (radius in radii) for (point in points) {
            val seed = random.nextLong()
            val result = PrivacyOffsetEngine.offset(point.lat, point.lng, mode, radius, seed)!!
            assertTrue(CoordinateConverter.isValidCoordinate(result.lat, result.lng))
            val distance = CoordinateConverter.haversineDistanceMeters(point.lat, point.lng, result.lat, result.lng)
            assertTrue(distance <= radius)
            if (mode == "GRID_QUANTIZE") {
                assertEquals(result, PrivacyOffsetEngine.offset(result.lat, result.lng, mode, radius, seed))
            }
        }
    }

    @Test fun bothRepresentationsOfDateLineAgree() {
        for (mode in modes) {
            val west = PrivacyOffsetEngine.offset(0.0, -180.0, mode, 3000L, Long.MIN_VALUE)!!
            val east = PrivacyOffsetEngine.offset(0.0, 180.0, mode, 3000L, Long.MIN_VALUE)!!
            assertEquals(west.lat, east.lat, 1e-10)
            assertEquals(west.lng, east.lng, 1e-10)
        }
    }

    @Test fun rejectsInvalidInput() {
        assertNull(PrivacyOffsetEngine.offset(0.0, 0.0, "other", 500L, 99L))
        for (mode in modes) {
            for (invalid in listOf(Double.NaN, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, 181.0)) {
                assertNull(PrivacyOffsetEngine.offset(invalid, 0.0, mode, 500L, 0L))
                assertNull(PrivacyOffsetEngine.offset(0.0, invalid, mode, 500L, 0L))
            }
            for (radius in listOf(-1L, 0L, 499L, 501L, 5001L, Long.MAX_VALUE)) {
                assertNull(PrivacyOffsetEngine.offset(0.0, 0.0, mode, radius, 0L))
            }
        }
    }

    @Test fun largeDeterministicSampleStaysBoundedIncludingNearPolesAndAntimeridian() {
        val rng = Random(0x4D4350)
        for (radius in radii) {
            var squaredRatio = 0.0
            repeat(5000) { index ->
                val lat = when (index % 4) {
                    0 -> 90.0 - rng.nextDouble(0.01)
                    1 -> -90.0 + rng.nextDouble(0.01)
                    else -> rng.nextDouble(-90.0, 90.0)
                }
                val lng = when (index % 3) {
                    0 -> 180.0 - rng.nextDouble(0.01)
                    1 -> -180.0 + rng.nextDouble(0.01)
                    else -> rng.nextDouble(-180.0, 180.0)
                }
                val salt = rng.nextLong()
                for (mode in modes) {
                    val point = requireNotNull(PrivacyOffsetEngine.offset(lat, lng, mode, radius, salt))
                    assertTrue(CoordinateConverter.isValidCoordinate(point.lat, point.lng))
                    val meters = CoordinateConverter.haversineDistanceMeters(lat, lng, point.lat, point.lng)
                    assertTrue(meters in 0.0..radius.toDouble())
                    if (mode == "GRID_QUANTIZE") {
                        assertEquals(point, PrivacyOffsetEngine.offset(point.lat, point.lng, mode, radius, salt))
                    } else {
                        val ratio = meters / radius
                        squaredRatio += ratio * ratio
                    }
                }
            }
            // For a uniform disk, (distance / radius)^2 is uniformly distributed.
            assertEquals(0.5, squaredRatio / 5000.0, 0.025)
        }
    }
}
