// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import io.github.luo5.mistcompass.config.ConfigManager
import org.junit.Assert.*
import org.junit.Test

class CoordinateTextParserTest {
    private fun parse(s: String) = CoordinateTextParser.parse(s)

    @Test fun decimalBoundariesAndSeparators() {
        for (s in listOf(" -90，+180 ", "-9e1 1.8E2", "-90;\n180", "-90,180")) {
            assertEquals(LatLng(-90.0, 180.0), parse(s)?.point)
        }
        assertEquals(LatLng(0.5, -0.75), parse(".5 -.75")?.point)
    }

    @Test fun reversedOnlyWhenUnambiguous() {
        assertTrue(parse("-180,90")!!.reversed)
        assertEquals(LatLng(90.0, -180.0), parse("-180,90")?.point)
        assertFalse(parse("89,45")!!.reversed)
        assertNull(parse("181,20"))
        assertNull(parse("91,91"))
    }

    @Test fun degreesMinutesSeconds() {
        val p = parse("39°54'31\"N 116°23'50\"E")!!.point
        assertEquals(39.9086111, p.lat, 1e-6)
        assertEquals(116.3972222, p.lng, 1e-6)
        assertEquals(LatLng(-1.5, -2.0), parse("2°0′0″w, 1°30′0.0″s")?.point)
    }

    @Test fun geoUriWithOptions() {
        assertEquals(LatLng(1.0, -2.25), parse("geo:1,-2.25,3;u=4?z=7")?.point)
        assertEquals(LatLng(39.9, 116.3), parse("geo:39.9,116.3;crs=wgs84;u=10")?.point)
        assertEquals(LatLng(39.908823, 116.397470), parse("geo:0,0?q=39.908823,116.397470(Tiananmen)")?.point)
        assertNull(parse("geo:0,0?q=Beijing"))
        assertTrue(parse("GEO:0,0")!!.wgs84)
    }

    @Test fun osmPrefersMarkerOverCenter() {
        val url = "https://www.openstreetmap.org/"
        assertEquals(LatLng(1.0, -2.0), parse(url + "#map=12/1/-2")?.point)
        assertEquals(LatLng(39.9, 116.3), parse(url + "#layers=N&map=16/39.9/116.3")?.point)
        val marker = parse(url + "?mlon=4&mlat=3#map=10/1/2")!!
        assertEquals(LatLng(3.0, 4.0), marker.point)
        assertTrue(marker.wgs84)
    }

    @Test fun malformedRejected() {
        for (s in listOf("", "1,,2", "1,2,3", "1.2.3 4", "1.-2", "NaN 1", "Infinity 2",
            "1e309 1", "90.1 180", "1 -181", "text 1 2", "0".repeat(5000) + ",2",
            "0°60'0\"N 1°0'0\"E", "1°0'60\"S 0°0'0\"E", "1°0'0\"N 2°0'0\"S",
            "90°0'1\"N 1°0'0\"E", "geo:180,1", "geo:NaN,1", "geo:1,2,1e999",
            "https://openstreetmap.org.evil.invalid/#map=1/2/3", "https://osm.org/#map=3/4",
            "https://osm.org/?mlat=2#map=1/2/3", "https://osm.org/?mlat=1&mlat=2&mlon=3",
            "https://osm.org/#map=12/0/181", "https://osm.org/?mlat=0&mlon=Infinity"
        )) assertNull(s, parse(s))
    }

    @Test fun intervalDefaultsAndClamp() {
        val cfg = ConfigManager.MockConfig()
        assertEquals(1000L, cfg.pushIntervalMs)
        for (v in listOf(Long.MIN_VALUE, 499L, 500L, 1250L, 5000L, Long.MAX_VALUE)) {
            assertEquals(v.coerceIn(500L, 5000L), ConfigManager.normalizeConfig(cfg.copy(pushIntervalMs = v)).pushIntervalMs)
        }
    }

    @Test fun finiteMetadataAndAltitude() {
        for (alt in listOf(-500.0, 10000.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            val sample = MockLocationFactory.computeSample("gps", ConfigManager.MockConfig(altitudeMeters = alt), 0.0)
            assertTrue(sample.altitudeMeters in -500.0..10000.0)
            assertTrue(sample.verticalAccuracyMeters >= 3f)
            assertTrue(sample.speedAccuracyMps > 0f)
            assertTrue(sample.bearingAccuracyDegrees in 0f..180f)
        }
    }

    @Test fun boundedCoordinateAndWhitespaceFields() {
        val expected = LatLng(1.0, 2.0)
        assertEquals(expected, parse("1" + " ".repeat(4094) + "2")?.point)
        assertNull(parse("1" + " ".repeat(4095) + "2"))
        assertNull(parse("1" + "0".repeat(100) + "e-100,2"))
        assertNull(parse("geo:1,2;u=" + "1".repeat(128)))
        assertEquals(expected, parse("""1°0'0"N${" ".repeat(3000)}2°0'0"E""")?.point)
        assertNull(parse("""1°0'0"N${" ".repeat(3000)}2°0'0"Q"""))
    }

    @Test fun markerQueriesRejectInvalidEncodingAndExcessiveParameters() {
        val base = "https://osm.org/?mlat=1&mlon=2"
        assertEquals(LatLng(1.0, 2.0), parse(base + "&label=home")?.point)
        assertNull(parse(base + "&label=%C3"))
        assertNull(parse(base + "&a=1".repeat(63)))
        assertNull(parse("geo:1,2?label=\u0000"))
        assertNull(parse("https://osm.org/#map=12/1e3000/2"))
    }
}
