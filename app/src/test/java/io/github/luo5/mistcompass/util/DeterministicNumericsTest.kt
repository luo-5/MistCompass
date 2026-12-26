// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import io.github.luo5.mistcompass.util.GeoToolbox.Crs
import io.github.luo5.mistcompass.util.JoystickKinematics.Gear
import kotlin.math.PI
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class DeterministicNumericsTest {
    private val edges = listOf(
        LatLng(0.0, -0.0), LatLng(90.0, 180.0), LatLng(-90.0, -180.0),
        LatLng(89.99999999, -179.99999999), LatLng(-89.99999999, 179.99999999),
        LatLng(-0.00000001, -0.00000001), LatLng(-12.99999999, 0.99999999)
    )

    @Test fun everyNmeaSentenceHasAnIndependentAsciiChecksumAtCoordinateBoundaries() {
        val random = Random(431)
        val checksum = Regex("[0-9A-F]{2}")
        val kinds = setOf("GPGGA", "GPRMC", "GPGSA", "GPGSV")
        val points = edges + List(64) { LatLng(random.nextDouble(-90.0, 90.0), random.nextDouble(-180.0, 180.0)) }
        for (point in points) {
            val sample = MockLocationFactory.Sample(
                point.lat, point.lng, random.nextDouble(-500.0, 10_000.0), 4f,
                random.nextFloat() * 100f, random.nextFloat() * 360f, false, random.nextInt(4, 33)
            )
            val lines = NmeaGenerator.generate(sample, random.nextLong(-86_400_000L, 4_000_000_000_000L)).sentences
            assertEquals(kinds, lines.map { it.substring(1, 6) }.toSet())
            for (line in lines) {
                assertTrue(line.startsWith('$') && line.length + 2 <= 82)
                val body = line.substring(1).substringBefore('*')
                val check = line.substringAfter('*')
                assertTrue(body.all { it.code in 32..126 } && checksum.matches(check))
                val bytes = body.toByteArray(Charsets.US_ASCII)
                assertEquals(bytes.fold(0) { sum, byte -> sum xor byte.toInt() }, check.toInt(16))
                val fields = body.split(',')
                val start = when (fields[0]) {
                    "GPGGA" -> 2
                    "GPRMC" -> 3
                    else -> continue
                }
                fun value(index: Int, width: Int): Double {
                    val number = fields[index]
                    assertEquals(width + 7, number.length)
                    val minutes = number.drop(width).toDouble()
                    assertTrue(minutes >= 0.0 && minutes < 60.0)
                    val sign = if (fields[index + 1] in setOf("S", "W")) -1 else 1
                    return sign * (number.take(width).toInt() + minutes / 60.0)
                }
                assertEquals(if (point.lat < 0) "S" else "N", fields[start + 1])
                assertEquals(if (point.lng < 0) "W" else "E", fields[start + 3])
                assertEquals(point.lat, value(start, 2), 0.00005 / 60 + 1e-12)
                assertEquals(point.lng, value(start + 2, 3), 0.00005 / 60 + 1e-12)
            }
        }
    }

    @Test fun coordinateSystemsRoundTripWithinTheSharedDomain() {
        val random = Random(332)
        repeat(512) { i ->
            val wgs = if (i % 2 == 0) {
                LatLng(random.nextDouble(2.0, 55.0), random.nextDouble(73.0, 137.0))
            } else {
                LatLng(random.nextDouble(-89.0, -1.0), random.nextDouble(-179.0, 179.0))
            }
            for (from in Crs.entries) {
                val start = GeoToolbox.convert(wgs, Crs.WGS84, from)
                for (to in Crs.entries) {
                    val projected = GeoToolbox.convert(start, from, to)
                    val result = GeoToolbox.convert(projected, to, from)
                    assertEquals(start.lat, result.lat, 1e-8)
                    assertEquals(start.lng, result.lng, 1e-8)
                }
            }
        }
    }

    @Test fun extremeCoordinatesHaveBoundedDmsAndGeohashQuantization() {
        for (point in edges) {
            val dms = GeoToolbox.parse(GeoToolbox.dms(point))
            assertEquals(point.lat, dms.lat, 1.4e-8)
            assertEquals(point.lng, dms.lng, 1.4e-8)
            for (precision in 1..12) {
                val hash = GeoToolbox.encode(point, precision)
                val center = GeoToolbox.decode(hash)
                assertEquals(hash, GeoToolbox.encode(center, precision))
                assertEquals(point.lat, center.lat, 90.0 / (1L shl (precision * 5 / 2)))
                assertEquals(point.lng, center.lng, 180.0 / (1L shl ((precision * 5 + 1) / 2)))
            }
        }
        assertEquals(PI * 6_371_000, GeoToolbox.distance(LatLng(90.0, 0.0), LatLng(-90.0, 180.0)), 0.01)
        assertEquals(0.0, GeoToolbox.distance(LatLng(0.0, -180.0), LatLng(0.0, 180.0)), 1e-6)
    }

    @Test fun sixHoursOfSteppingRemainBoundedAndBadVectorsCannotAccumulateDrift() {
        val start = LatLng(0.0, 179.99)
        var point = start
        val gear = Gear.DRIVE
        repeat(6 * 3600) { i ->
            if (i % 60 == 0) {
                for (bad in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
                    for (step in listOf(JoystickKinematics.step(point, bad, 1.0, gear, Long.MAX_VALUE),
                        JoystickKinematics.step(point, 1.0, bad, gear, 1000))) {
                        assertEquals(point, step.point)
                        assertEquals(0f, step.speed, 0f)
                        assertTrue(step.bearing.isFinite())
                    }
                }
            }
            val next = JoystickKinematics.step(point, 1.0, 0.0, gear, 1000)
            point = next.point
            assertTrue(CoordinateConverter.isValidCoordinate(point.lat, point.lng))
            assertEquals(90f, next.bearing, 0f)
        }
        assertTrue(point.lng < 0)
        assertEquals(gear.metersPerSecond.toDouble() * 6 * 3600, GeoToolbox.distance(start, point), 0.01)
    }
}
