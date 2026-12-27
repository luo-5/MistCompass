// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class CoordinateConverterTest {

    @Test
    fun gcj02ToWgs84_roundTripAccuracyInChinaCities() {
        val testPoints = listOf(
            LatLng(39.904211, 116.407394), // 北京
            LatLng(31.230416, 121.473701), // 上海
            LatLng(22.543099, 114.057868), // 深圳
            LatLng(30.572816, 104.066801)  // 成都
        )

        for (wgs in testPoints) {
            val gcj = CoordinateConverter.wgs84ToGcj02(wgs.lat, wgs.lng)
            // 中国境内加偏后应当产生明显偏移
            assertTrue(abs(gcj.lat - wgs.lat) > 1e-4 || abs(gcj.lng - wgs.lng) > 1e-4)

            val restored = CoordinateConverter.gcj02ToWgs84(gcj.lat, gcj.lng)
            assertEquals("lat error too large for $wgs", wgs.lat, restored.lat, 1e-7)
            assertEquals("lng error too large for $wgs", wgs.lng, restored.lng, 1e-7)
        }
    }

    @Test
    fun outOfChinaCoordinates_remainUnchanged() {
        val foreignPoints = listOf(
            LatLng(35.676192, 139.650311), // 东京
            LatLng(37.774929, -122.419416) // 旧金山
        )

        for (pt in foreignPoints) {
            assertTrue(CoordinateConverter.outOfChina(pt.lat, pt.lng))
            val toGcj = CoordinateConverter.wgs84ToGcj02(pt.lat, pt.lng)
            val toWgs = CoordinateConverter.gcj02ToWgs84(pt.lat, pt.lng)
            assertEquals(pt.lat, toGcj.lat, 0.0)
            assertEquals(pt.lng, toGcj.lng, 0.0)
            assertEquals(pt.lat, toWgs.lat, 0.0)
            assertEquals(pt.lng, toWgs.lng, 0.0)
        }
    }

    @Test
    fun applyRandomJitter_staysWithinMaxRadius() {
        val centerLat = 39.908823
        val centerLng = 116.397470
        val maxRadius = 10.0

        repeat(200) {
            val jittered = CoordinateConverter.applyRandomJitter(centerLat, centerLng, maxRadius)
            val distance = haversineMeters(centerLat, centerLng, jittered.lat, jittered.lng)
            assertTrue(
                "Jitter distance $distance m exceeded maxRadius $maxRadius m",
                distance <= maxRadius * 1.02 + 0.01
            )
        }

        val zeroJitter = CoordinateConverter.applyRandomJitter(centerLat, centerLng, 0.0)
        assertEquals(centerLat, zeroJitter.lat, 0.0)
        assertEquals(centerLng, zeroJitter.lng, 0.0)

        // Extreme polar jitter (up to max 200m config bound) must always wrap longitude into [-180, 180].
        repeat(200) {
            val polar = CoordinateConverter.applyRandomJitter(90.0, 100.0, 200.0)
            assertTrue("Invalid polar jittered coord: $polar", CoordinateConverter.isValidCoordinate(polar.lat, polar.lng))
        }
    }

    @Test
    fun parseLatLngText_handlesValidAndInvalidInputs() {
        val commaParsed = CoordinateConverter.parseLatLngText("39.908823, 116.397470")
        assertNotNull(commaParsed)
        assertEquals(39.908823, commaParsed!!.lat, 1e-9)
        assertEquals(116.397470, commaParsed.lng, 1e-9)

        val spaceParsed = CoordinateConverter.parseLatLngText("  -33.868820   151.209296 ")
        assertNotNull(spaceParsed)
        assertEquals(-33.868820, spaceParsed!!.lat, 1e-9)
        assertEquals(151.209296, spaceParsed.lng, 1e-9)

        assertNull(CoordinateConverter.parseLatLngText(""))
        assertNull(CoordinateConverter.parseLatLngText("invalid text"))
        assertNull(CoordinateConverter.parseLatLngText("95.0, 116.0"))
        assertNull(CoordinateConverter.parseLatLngText("39.9, 185.0"))
        assertNull(CoordinateConverter.parseLatLngText("39.9, 116.3, 50.0"))
        assertNull(CoordinateConverter.parseLatLngText("1.5e-4"))
        val sciParsed = CoordinateConverter.parseLatLngText("1.5e1, 1.16e2")
        assertNotNull(sciParsed)
        assertEquals(15.0, sciParsed!!.lat, 1e-9)
        assertEquals(116.0, sciParsed.lng, 1e-9)
    }

    @Test
    fun outOfChinaAndRouteInterpolation_handleNaNAndAntimeridian() {
        assertTrue(CoordinateConverter.outOfChina(Double.NaN, 116.0))
        assertTrue(CoordinateConverter.outOfChina(39.9, Double.POSITIVE_INFINITY))
        val nanGcj = CoordinateConverter.gcj02ToWgs84(Double.NaN, 116.0)
        assertTrue(nanGcj.lat.isNaN())

        val dist = CoordinateConverter.haversineDistanceMeters(0.0, 179.0, 0.0, -179.0)
        val mid = CoordinateConverter.interpolateRoutePosition(
            0.0, 179.0, 0.0, -179.0,
            speedMps = 100.0f,
            elapsedSeconds = (dist / 100.0) * 0.5,
            loopMode = RouteLoopMode.ONCE
        )
        assertEquals(180.0, abs(mid.lng), 1e-3)
    }

    @Test
    fun haversineAndBearing_computeExpectedValues() {
        val originLat = 31.240000
        val originLng = 121.500000

        // 正北约 1 度纬度 ~ 111.19 km
        val distNorth = CoordinateConverter.haversineDistanceMeters(0.0, 0.0, 1.0, 0.0)
        assertEquals(111194.9, distNorth, 50.0)

        val northBearing = CoordinateConverter.initialBearingDegrees(originLat, originLng, originLat + 0.01, originLng)
        val eastBearing = CoordinateConverter.initialBearingDegrees(originLat, originLng, originLat, originLng + 0.01)
        val southBearing = CoordinateConverter.initialBearingDegrees(originLat, originLng, originLat - 0.01, originLng)
        val westBearing = CoordinateConverter.initialBearingDegrees(originLat, originLng, originLat, originLng - 0.01)

        assertEquals(0.0f, northBearing, 0.5f)
        assertEquals(90.0f, eastBearing, 0.5f)
        assertEquals(180.0f, southBearing, 0.5f)
        assertEquals(270.0f, westBearing, 0.5f)
    }

    @Test
    fun interpolateRoutePosition_handlesOnceLoopAndPingPong() {
        val startLat = 31.240000
        val startLng = 121.500000
        val endLat = 31.240000
        val endLng = 121.505000
        val totalDist = CoordinateConverter.haversineDistanceMeters(startLat, startLng, endLat, endLng)
        val speedMps = 10.0f
        val halfDurationSec = (totalDist / speedMps) * 0.5
        val oneLegSec = totalDist / speedMps

        // ONCE 模式：50% 中点
        val onceMid = CoordinateConverter.interpolateRoutePosition(
            startLat, startLng, endLat, endLng,
            speedMps, halfDurationSec, RouteLoopMode.ONCE
        )
        assertEquals(0.5, onceMid.progressFraction, 1e-4)
        assertEquals((startLng + endLng) * 0.5, onceMid.lng, 1e-7)
        assertEquals(speedMps, onceMid.speedMps, 1e-4f)
        assertEquals(90.0f, onceMid.bearingDegrees, 1.0f)

        // ONCE 模式：超过终点应停在终点，速度归 0
        val onceEnd = CoordinateConverter.interpolateRoutePosition(
            startLat, startLng, endLat, endLng,
            speedMps, oneLegSec * 1.5, RouteLoopMode.ONCE
        )
        assertEquals(1.0, onceEnd.progressFraction, 1e-9)
        assertEquals(endLat, onceEnd.lat, 1e-9)
        assertEquals(endLng, onceEnd.lng, 1e-9)
        assertEquals(0.0f, onceEnd.speedMps, 1e-6f)

        // PING_PONG 模式：第 2 趟（1.25 趟）应折返，进度为 0.75，航向角朝西（~270°）
        val pingPongReturn = CoordinateConverter.interpolateRoutePosition(
            startLat, startLng, endLat, endLng,
            speedMps, oneLegSec * 1.25, RouteLoopMode.PING_PONG
        )
        assertEquals(0.75, pingPongReturn.progressFraction, 1e-4)
        assertEquals(startLng + (endLng - startLng) * 0.75, pingPongReturn.lng, 1e-7)
        assertEquals(speedMps, pingPongReturn.speedMps, 1e-4f)
        assertEquals(270.0f, pingPongReturn.bearingDegrees, 1.0f)

        // LOOP 模式：1.25 趟应回到 0.25 位置，航向角仍朝东（~90°）
        val loopSecondPass = CoordinateConverter.interpolateRoutePosition(
            startLat, startLng, endLat, endLng,
            speedMps, oneLegSec * 1.25, RouteLoopMode.LOOP
        )
        assertEquals(0.25, loopSecondPass.progressFraction, 1e-4)
        assertEquals(startLng + (endLng - startLng) * 0.25, loopSecondPass.lng, 1e-7)
        assertEquals(speedMps, loopSecondPass.speedMps, 1e-4f)
        assertEquals(90.0f, loopSecondPass.bearingDegrees, 1.0f)
    }

    @Test
    fun isValidCoordinate_andDegenerateRouteCases() {
        assertTrue(CoordinateConverter.isValidCoordinate(0.0, 0.0))
        assertTrue(CoordinateConverter.isValidCoordinate(-90.0, 180.0))
        assertFalse(CoordinateConverter.isValidCoordinate(90.0001, 0.0))
        assertFalse(CoordinateConverter.isValidCoordinate(0.0, -180.0001))
        assertFalse(CoordinateConverter.isValidCoordinate(Double.NaN, 120.0))
        assertFalse(CoordinateConverter.isValidCoordinate(30.0, Double.POSITIVE_INFINITY))

        // 起点等于终点时速度应为 0 且不产生 NaN
        val samePoint = CoordinateConverter.interpolateRoutePosition(
            31.24, 121.50, 31.24, 121.50, 5.0f, 10.0, RouteLoopMode.PING_PONG
        )
        assertEquals(31.24, samePoint.lat, 1e-9)
        assertEquals(121.50, samePoint.lng, 1e-9)
        assertEquals(0.0f, samePoint.speedMps, 1e-6f)

        // 负数耗时安全夹紧到起点
        val negativeElapsed = CoordinateConverter.interpolateRoutePosition(
            31.24, 121.50, 31.25, 121.50, 5.0f, -15.0, RouteLoopMode.ONCE
        )
        assertEquals(31.24, negativeElapsed.lat, 1e-9)
        assertEquals(121.50, negativeElapsed.lng, 1e-9)
        assertEquals(0.0, negativeElapsed.progressFraction, 1e-9)
    }

    private fun haversineMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val earthRadius = 6371000.0
        val dLat = (lat2 - lat1) * PI / 180.0
        val dLng = (lng2 - lng1) * PI / 180.0
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(lat1 * PI / 180.0) * cos(lat2 * PI / 180.0) *
            sin(dLng / 2) * sin(dLng / 2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return earthRadius * c
    }
}
