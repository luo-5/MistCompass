// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GpxKmlCodecTest {
    private val points = listOf(LatLng(1.0, 2.0), LatLng(-3.0, 4.0))
    private fun parse(xml: String) = GpxKmlCodec.parse(xml.toByteArray())

    @Test fun gpxWaypointsRoutesAndTracksInDocumentOrder() {
        val xml = """
            <gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1">
              <wpt lat="1" lon="2"/>
              <rte><rtept lat="-3" lon="4"><name>Point</name></rtept></rte>
              <trk><trkseg>
                <trkpt lat="NaN" lon="1"/><trkpt lon="0" lat="Infinity"/>
                <trkpt lat="92" lon="1"/><trkpt lat="1" lon="-181"/>
                <trkpt lat="0" lon="0x1p0"/><trkpt lat="1"/>
                <trkpt lat="90" lon="-180"/>
              </trkseg></trk>
            </gpx>
        """.trimIndent()
        assertEquals(points + LatLng(90.0, -180.0), parse("\uFEFF" + xml))
    }

    @Test fun kmlParsesOnlyLineStringsAndReversesAxisOrder() {
        val xml = """
            <k:kml xmlns:k="http://www.opengis.net/kml/2.2">
              <k:Point><k:coordinates>9,8</k:coordinates></k:Point>
              <k:LineString><k:coordinates>2,1,30 999,2 1,NaN 2,Infinity
                <![CDATA[4,-3]]> broken
              </k:coordinates></k:LineString>
            </k:kml>
        """.trimIndent()
        assertEquals(points, parse(xml))
    }

    @Test fun roundTripPreservesSmallValuesWithoutScientificNotation() {
        val route = points + LatLng(0.00000001, -0.00002)
        val gpx = GpxKmlCodec.export(route)
        assertTrue(gpx.contains("""version="1.1""""))
        assertTrue(gpx.contains("""lat="0.00000001""""))
        assertEquals(route, parse(gpx))
        assertEquals(route, parse(GpxKmlCodec.exportKml(route)))
    }

    @Test fun rejectsDoctypeExternalReferencesAndMalformedDocuments() {
        val validBody = "<gpx><wpt lat='1' lon='2'/><wpt lat='3' lon='4'/></gpx>"
        for (bad in listOf(
            "<!DOCTYPE gpx>$validBody",
            "<!DOCTYPE gpx SYSTEM 'urn:denied'>$validBody",
            "<!DOCTYPE gpx [<!ENTITY example SYSTEM 'urn:denied'>]>$validBody",
            "<gpx><trk></gpx>", "<gpx><wpt lat='1' lon='2'/></gpx>",
            "<other><wpt lat='1' lon='2'/><wpt lat='2' lon='3'/></other>",
            "<gpx>" + "<a>".repeat(65) + "</a>".repeat(65) + "</gpx>", ""
        )) assertThrows(IllegalArgumentException::class.java) { parse(bad) }
        assertThrows(IllegalArgumentException::class.java) {
            GpxKmlCodec.parse(validBody.toByteArray(Charsets.UTF_16))
        }
    }

    @Test fun boundedInputAndExport() {
        val route = List(2000) { points.first() }
        assertEquals(route, parse(GpxKmlCodec.export(route)))
        assertThrows(IllegalArgumentException::class.java) {
            GpxKmlCodec.parse(ByteArray(GpxKmlCodec.MAX_BYTES + 1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            parse(GpxKmlCodec.exportRecorded(route + points))
        }
        assertThrows(IllegalArgumentException::class.java) { GpxKmlCodec.export(route + points) }
        assertThrows(IllegalArgumentException::class.java) { GpxKmlCodec.export(points + LatLng(Double.NaN, 3.0)) }
        assertThrows(IllegalArgumentException::class.java) { GpxKmlCodec.exportKml(points + LatLng(1.0, 200.0)) }
        assertThrows(IllegalArgumentException::class.java) {
            GpxKmlCodec.exportRecorded(List(5001) { points.first() })
        }
    }

    @Test fun utf8InvalidBytesAndOversizedFieldsAreRejected() {
        val fixes = """<wpt lat="1" lon="2"/><wpt lat="-3" lon="4"/>"""
        val malformed = "<gpx><name>".toByteArray() + byteArrayOf(0xc3.toByte()) +
            "</name>$fixes</gpx>".toByteArray()
        assertThrows(IllegalArgumentException::class.java) { GpxKmlCodec.parse(malformed) }
        assertEquals(points, parse("<gpx><name>路线</name>$fixes</gpx>"))
        assertThrows(IllegalArgumentException::class.java) {
            parse("<gpx creator='${"x".repeat(4097)}'>$fixes</gpx>")
        }
        assertThrows(IllegalArgumentException::class.java) {
            parse("<gpx>${"<name/>".repeat(32768)}$fixes</gpx>")
        }
        assertThrows(IllegalArgumentException::class.java) {
            parse("<kml><LineString><coordinates>2,1${" ".repeat(524288)}4,-3</coordinates></LineString></kml>")
        }
    }

    @Test fun decimalOverflowIsDiscardedOrRejectedByStrictImport() {
        val gpx = """<gpx><wpt lat="1" lon="2"/><wpt lat="1e999" lon="4"/><wpt lat="-3" lon="4"/></gpx>"""
        assertEquals(points, parse(gpx))
        assertThrows(IllegalArgumentException::class.java) { GpxKmlCodec.parse(gpx.toByteArray(), gpxOnly = true) }
        val kml = "<kml><LineString><coordinates>2,1 1,2,NaN 4,-3,10</coordinates></LineString></kml>"
        assertEquals(points, parse(kml))
    }
}
