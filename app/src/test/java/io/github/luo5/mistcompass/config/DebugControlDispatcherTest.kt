// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.config.ConfigManager.CoordSystem
import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.util.CoordinateConverter
import io.github.luo5.mistcompass.util.GpxKmlCodec
import io.github.luo5.mistcompass.util.LatLng
import io.github.luo5.mistcompass.util.PolylineRouteEngine
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class DebugControlDispatcherTest {
    private val point = mapOf("lat" to "30.5", "lng" to "120.25")
    private val path = listOf(LatLng(30.0, 120.0), LatLng(31.0, 119.0), LatLng(32.0, 118.0))
    private val gpx = GpxKmlCodec.export(path)
    private val config = MockConfig(
        workMode = ConfigManager.WorkMode.LSPOSED, enabled = true, globalMode = true,
        fuzzyMode = "CIRCLE_ANCHOR", fuzzySalt = 42L, routePaused = true, routeOffsetMs = 1000,
        joystickSpeed = 2f, joystickBearing = 60f, joystickElapsed = 42L
    )

    private fun encode(xml: String): String = Base64.getEncoder().encodeToString(xml.toByteArray())

    private fun prepare(
        method: String, fields: Map<String, String> = emptyMap(), arg: String? = null, cfg: MockConfig = config
    ) = DebugControlDispatcher.prepare(method, fields, arg, cfg, 10000L, 5000L)

    @Test fun rejectOversizedNamesNonScalarFieldsAndExtremeEnvelopes() {
        val huge = "0".repeat(100000)
        for (method in listOf("set_point\u0000", huge, "set_route_gpx\n")) {
            assertThrows(IllegalArgumentException::class.java) { prepare(method) }
        }
        for (key in listOf("lat ", "Lng", huge, "\u0000")) {
            assertThrows(IllegalArgumentException::class.java) { prepare("set_point", point + (key to "1")) }
        }
        for (bad in listOf(null, true, listOf("1"), byteArrayOf(1), 1.toBigDecimal(), huge)) {
            assertThrows(IllegalArgumentException::class.java) { DebugControlDispatcher.pointField("lat", bad) }
        }
        for (count in listOf(-1, 0, 1, 4, Int.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) { DebugControlDispatcher.checkEnvelope("set_point", count, null) }
        }
        assertThrows(IllegalArgumentException::class.java) { prepare("set_route_gpx", arg = huge) }
        assertThrows(IllegalArgumentException::class.java) { prepare("set_point", point + ("crs" to huge)) }
        assertEquals("2.5", DebugControlDispatcher.pointField("lng", 2.5))
    }

    @Test fun exactCallerAndBothLocalChoicesAreRequired() {
        for (uid in listOf(-1, 0, 1, 1000, 2000, 2001, 9999, 10000, 100000, 102000, 110000, Int.MAX_VALUE)) {
            val permitted = uid == 0 || uid == 2000
            if (permitted) DebugControlDispatcher.checkUid(uid)
            else assertThrows(SecurityException::class.java) { DebugControlDispatcher.checkUid(uid) }
            for (consent in listOf(false, true)) for (optIn in listOf(false, true)) {
                if (permitted && consent && optIn) DebugControlDispatcher.authorize(uid, consent, optIn)
                else assertThrows(SecurityException::class.java) {
                    DebugControlDispatcher.authorize(uid, consent, optIn)
                }
            }
        }
    }

    @Test fun onlyDocumentedMethodsAndExactParameterSetsAreAccepted() {
        for (method in listOf("start", "stop", "get_status")) {
            assertEquals(ConfigManager.normalizeConfig(config), prepare(method))
            assertThrows(IllegalArgumentException::class.java) { prepare(method, arg = "") }
            assertThrows(IllegalArgumentException::class.java) { prepare(method, point) }
        }
        for (unknown in listOf("", "START", "set_point ", "set_targets", "set_enabled", "set_policies")) {
            assertThrows(IllegalArgumentException::class.java) { prepare(unknown) }
        }
        assertThrows(IllegalArgumentException::class.java) { prepare("set_point", point, "") }
        assertThrows(IllegalArgumentException::class.java) { prepare("set_route_gpx") }
        assertThrows(IllegalArgumentException::class.java) { prepare("set_route_gpx", point, encode(gpx)) }
        assertThrows(IllegalArgumentException::class.java) { prepare("set_point", point + ("globalMode" to "true")) }
    }

    @Test fun invalidDecimalCoordinatesOrUnknownCrsCannotBeNormalizedIntoValidDefaults() {
        for (raw in listOf("", " 0", "0 ", "1.", "1e2", "0x1p0", "2f", "NaN", "-Infinity", "1\n", "0".repeat(65))) {
            for (key in point.keys) {
                assertThrows(IllegalArgumentException::class.java) { prepare("set_point", point + (key to raw)) }
            }
        }
        for (bad in listOf(point - "lat", point - "lng", point + ("lat" to "-90.0000000000000001"),
            point + ("lng" to "180.1"), point + ("crs" to "BD09"), point + ("crs" to ""))) {
            assertThrows(IllegalArgumentException::class.java) { prepare("set_point", bad) }
        }
        val edge = prepare("set_point", mapOf("lat" to "-90", "lng" to "+180", "crs" to "WGS84"))
        assertEquals(-90.0, edge.wgs84Lat, 0.0)
        assertEquals(180.0, edge.wgs84Lng, 0.0)
    }

    @Test fun motionChangesRespectEnabledAndResetTransientState() {
        for (enabled in listOf(true, false)) {
            val current = config.copy(enabled = enabled)
            val fixed = prepare("set_point", point, cfg = current)
            assertEquals(CoordSystem.WGS84, fixed.coordSystem)
            assertEquals(30.5, fixed.wgs84Lat, 0.0)
            assertEquals(120.25, fixed.wgs84Lng, 0.0)
            assertFalse(fixed.routeEnabled)
            val gcj = prepare("set_point", point + ("crs" to "GCJ02"), cfg = current)
            assertEquals(CoordSystem.GCJ02, gcj.coordSystem)
            val converted = CoordinateConverter.gcj02ToWgs84(30.5, 120.25)
            assertEquals(converted, LatLng(gcj.wgs84Lat, gcj.wgs84Lng))
            val route = prepare("set_route_gpx", arg = encode(gpx), cfg = current)
            assertEquals(path, PolylineRouteEngine.decode(route.routePath))
            assertEquals(CoordSystem.WGS84, route.coordSystem)
            assertTrue(route.isRouteReady())
            assertEquals(10000L, route.routeStartTimeMs)
            assertEquals(5000L, route.routeStartElapsedMs)
            assertEquals(path.first(), LatLng(route.routeStartInputLat, route.routeStartInputLng))
            assertEquals(path.last(), LatLng(route.routeEndWgsLat, route.routeEndWgsLng))
            for (updated in listOf(fixed, gcj, route)) {
                assertEquals(enabled, updated.enabled)
                assertFalse(updated.routePaused)
                assertEquals(0L, updated.routeOffsetMs)
                assertEquals("", updated.fuzzyMode)
                assertEquals(0f, updated.joystickSpeed, 0f)
                assertEquals(0f, updated.joystickBearing, 0f)
                assertEquals(0L, updated.joystickElapsed)
            }
        }
    }

    @Test fun strictBase64OnlyAcceptsBoundedGpx() {
        val full = gpx.padEnd(65536)
        assertTrue(prepare("set_route_gpx", arg = encode(full)).isRouteReady())
        val points = "<wpt lat='1' lon='2'/>"
        val max = "<gpx>" + points.repeat(2000) + "</gpx>"
        assertEquals(2000, PolylineRouteEngine.decode(prepare("set_route_gpx", arg = encode(max)).routePath).size)
        val invalid = listOf(
            "", "!!!!", gpx, encode(gpx) + "\r\n", encode(full).trimEnd('='), encode(full + " "),
            encode(GpxKmlCodec.exportKml(path)), encode("<gpx>$points</gpx>"),
            encode("<gpx>" + points.repeat(2001) + "</gpx>"),
            encode("<gpx>$points<wpt lat='91' lon='3'/>$points</gpx>"),
            encode("<!DOCTYPE gpx><gpx>$points$points</gpx>")
        )
        for (value in invalid) {
            assertThrows(IllegalArgumentException::class.java) { prepare("set_route_gpx", arg = value) }
        }
    }

    @Test fun everyMethodNormalizesAndFiltersAllTwentyRestrictedPackages() {
        assertEquals(20, RestrictedPackages.ALL.size)
        val allowed = "org.example.test"
        val unsafe = config.copy(
            targetPackages = RestrictedPackages.ALL + allowed, pushIntervalMs = 0,
            appPolicies = RestrictedPackages.ALL.joinToString("\n") { "$it|FIXED_POINT|0.0|0.0|1000" }
        )
        for (global in listOf(true, false)) {
            val cfg = unsafe.copy(globalMode = global)
            for (result in listOf(
                prepare("set_point", point, cfg = cfg), prepare("set_route_gpx", arg = encode(gpx), cfg = cfg),
                prepare("start", cfg = cfg), prepare("stop", cfg = cfg), prepare("get_status", cfg = cfg)
            )) {
                assertEquals(setOf(allowed), result.targetPackages)
                assertEquals("", result.appPolicies)
                assertEquals(500L, result.pushIntervalMs)
                for (pkg in RestrictedPackages.ALL) {
                    assertNull(AppPolicyResolver.effective(result, pkg, 10000, setOf(pkg)))
                }
            }
        }
    }
}
