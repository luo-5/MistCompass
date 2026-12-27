// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import io.github.luo5.mistcompass.util.GeoToolbox.Crs
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.pow

class GeoToolboxTest {
    private val origin = LatLng(0.0, 0.0)

    private fun close(expected: LatLng, actual: LatLng, tolerance: Double = 1e-8) {
        assertEquals(expected.lat, actual.lat, tolerance)
        assertEquals(expected.lng, actual.lng, tolerance)
    }

    @Test fun conversionUsesGcjAsIntermediateAndPreservesIdentity() {
        val wgs = LatLng(30.0, 120.0)
        val gcj = GeoToolbox.convert(wgs, Crs.WGS84, Crs.GCJ02)
        val bd = GeoToolbox.convert(wgs, Crs.WGS84, Crs.BD09)
        assertEquals(CoordinateConverter.wgs84ToGcj02(wgs.lat, wgs.lng), gcj)
        assertNotEquals(gcj, wgs)
        close(LatLng(0.006, 0.0065), GeoToolbox.convert(origin, Crs.GCJ02, Crs.BD09))
        close(LatLng(30.006360000, 120.006410000), GeoToolbox.convert(wgs, Crs.GCJ02, Crs.BD09), 1e-6)
        // Standard BD-09 conversion for GCJ-02 (39.908823, 116.397470) using PI * 3000.0 / 180.0
        val bjBd = GeoToolbox.convert(LatLng(39.908823, 116.397470), Crs.GCJ02, Crs.BD09)
        close(LatLng(39.915166242, 116.403842890), bjBd, 1e-7)
        // Poles and antimeridian must remain valid coordinates without crashing
        for (edge in listOf(LatLng(90.0, 0.0), LatLng(-90.0, 0.0), LatLng(0.0, 180.0), LatLng(0.0, -180.0))) {
            val toBd = GeoToolbox.convert(edge, Crs.WGS84, Crs.BD09)
            val fromBd = GeoToolbox.convert(edge, Crs.BD09, Crs.WGS84)
            assertTrue(CoordinateConverter.isValidCoordinate(toBd.lat, toBd.lng))
            assertTrue(CoordinateConverter.isValidCoordinate(fromBd.lat, fromBd.lng))
        }
        val samples = mapOf(Crs.WGS84 to wgs, Crs.GCJ02 to gcj, Crs.BD09 to bd)
        for ((from, input) in samples) for ((to, expected) in samples) {
            close(expected, GeoToolbox.convert(input, from, to))
        }
        val outside = LatLng(-25.0, 120.0)
        assertEquals(outside, GeoToolbox.convert(outside, Crs.WGS84, Crs.GCJ02))
    }

    @Test fun batchKeepsOrderAndRejectsPartialResults() {
        val result = GeoToolbox.batch("0,0\r\n \n30 120\n", Crs.GCJ02, Crs.BD09)
        assertEquals(2, result.size)
        close(LatLng(0.006, 0.0065), result[0])
        close(LatLng(30.006360000, 120.006410000), result[1], 1e-6)
        for (text in listOf("", "\r\n ", "0 0\nbad", "90,181", "120,30", "NaN,1", "0,Infinity")) {
            assertThrows(IllegalArgumentException::class.java) { GeoToolbox.batch(text, Crs.WGS84, Crs.BD09) }
        }
    }

    @Test fun dmsRoundTripsAndCarriesRoundedSeconds() {
        for (point in listOf(origin, LatLng(-10.23, -20.45), LatLng(90.0, 180.0),
            LatLng(-90.0, -180.0), LatLng(1.999999999, 12.3456789))) {
            close(point, GeoToolbox.parse(GeoToolbox.dms(point)), 1.4e-8)
        }
        assertEquals("2°00′00.0000″N 180°00′00.0000″W", GeoToolbox.dms(LatLng(1.999999999, -180.0)))
        assertThrows(IllegalArgumentException::class.java) { GeoToolbox.parse("0°60′0″S 0°0′0″W") }
    }

    @Test fun geohashKnownCellsAndEveryPrecision() {
        val example = LatLng(42.6, -5.6)
        assertEquals("ezs42", GeoToolbox.encode(example, 5))
        close(LatLng(42.60498046875, -5.60302734375), GeoToolbox.decode("EZS42"))
        assertEquals("s000", GeoToolbox.encode(origin, 4))
        for (point in listOf(example, origin, LatLng(90.0, 180.0), LatLng(-90.0, -180.0))) {
            for (digits in 1..12) {
                val hash = GeoToolbox.encode(point, digits)
                val center = GeoToolbox.decode(hash)
                assertEquals(digits, hash.length)
                assertEquals(hash, GeoToolbox.encode(center, digits))
                assertEquals(point.lat, center.lat, 90.0 / 2.0.pow(digits * 5 / 2))
                assertEquals(point.lng, center.lng, 180.0 / 2.0.pow((digits * 5 + 1) / 2))
            }
        }
    }

    @Test fun distancesUseMetersAndBearingsAreClockwiseFromNorth() {
        val east = LatLng(0.0, 1.0)
        assertEquals(111194.93, GeoToolbox.distance(origin, east), 0.01)
        assertEquals(90.0, GeoToolbox.bearing(origin, east), 0.0)
        assertEquals(270.0, GeoToolbox.bearing(east, origin), 0.0)
        assertEquals(0.0, GeoToolbox.bearing(origin, origin), 0.0)
        assertEquals(180.0, GeoToolbox.bearing(origin, LatLng(-1.0, 0.0)), 0.0)
        val west = LatLng(0.0, -179.5)
        assertEquals(111194.93, GeoToolbox.distance(west, LatLng(0.0, 179.5)), 0.01)
        assertEquals(270.0, GeoToolbox.bearing(west, LatLng(0.0, 179.5)), 0.0)
    }

    @Test fun malformedInputIsRejectedAtEveryBoundary() {
        for (value in listOf(Double.NaN, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, 181.0, -181.0)) {
            for (invalid in listOf(LatLng(value, 0.0), LatLng(0.0, value))) {
                assertThrows(IllegalArgumentException::class.java) { GeoToolbox.convert(invalid, Crs.BD09, Crs.BD09) }
                assertThrows(IllegalArgumentException::class.java) { GeoToolbox.encode(invalid, 12) }
                assertThrows(IllegalArgumentException::class.java) { GeoToolbox.dms(invalid) }
                assertThrows(IllegalArgumentException::class.java) { GeoToolbox.distance(origin, invalid) }
                assertThrows(IllegalArgumentException::class.java) { GeoToolbox.bearing(invalid, origin) }
            }
        }
        for (digits in listOf(-1, 0, 13, Int.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) { GeoToolbox.encode(origin, digits) }
        }
        for (hash in listOf("", " ", "123456789bcde", "s0?", "a", "I", "l", "o", "K")) {
            assertThrows(IllegalArgumentException::class.java) { GeoToolbox.decode(hash) }
        }
    }
}
