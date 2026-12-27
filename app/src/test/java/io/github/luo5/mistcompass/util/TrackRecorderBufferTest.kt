// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import org.junit.Assert.*
import org.junit.Test

class TrackRecorderBufferTest {
    private val buffer = TrackRecorderBuffer()
    private val origin = LatLng(0.0, 0.0)

    @Test fun keepsCumulativeMovementSinceLastAcceptedPoint() {
        assertTrue(buffer.add(origin, 5f))
        assertFalse(buffer.add(origin, 5f))
        assertFalse(buffer.add(LatLng(0.00001, 0.0), 5f))
        assertTrue(buffer.add(LatLng(0.00002, 0.0), 5f))
        val saved = buffer.snapshot()
        assertEquals(2, saved.size)
        buffer.clear()
        assertEquals(0, buffer.size)
        assertEquals(origin, saved.first())
        assertTrue(buffer.add(LatLng(0.0, -179.999999), 5f))
        assertFalse(buffer.add(LatLng(0.0, 179.999999), 5f))
    }

    @Test fun invalidCoordinatesAndPoorOrMissingAccuracyAreIgnored() {
        for (accuracy in listOf(-1f, 0f, 100.01f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertFalse(buffer.add(origin, accuracy))
        }
        for (bad in listOf(LatLng(Double.NaN, 0.0), LatLng(0.0, Double.POSITIVE_INFINITY),
            LatLng(90.1, 0.0), LatLng(0.0, -180.1))) {
            assertFalse(buffer.add(bad, 1f))
            assertTrue(TrackRecorderBuffer.forReplay(listOf(origin, bad)).isEmpty())
        }
        assertEquals(0, buffer.size)
        assertTrue(buffer.add(origin, 100f))
    }

    @Test fun coarseAccuracyNeedsExplicitSelectionAndRemainsBounded() {
        assertFalse(buffer.add(origin, 2000f))
        assertFalse(buffer.add(origin, 3001f, coarse = true))
        assertFalse(buffer.add(origin, Float.NaN, coarse = true))
        assertTrue(buffer.add(origin, 2000f, coarse = true))
    }

    @Test fun fullBufferRetainsTheFirstFixAndExportsEveryPoint() {
        repeat(5000) { assertTrue(buffer.add(LatLng(0.0, it / 1000.0), 3f)) }
        assertFalse(buffer.add(LatLng(0.0, 5.0), 3f))
        assertEquals(5000, buffer.size)
        val recorded = buffer.snapshot()
        assertEquals(origin, recorded.first())
        assertEquals(LatLng(0.0, 4.999), recorded.last())
        assertEquals(5000, TrackRecorderBuffer.export(recorded).lineSequence().count { "<trkpt " in it })
        val replay = TrackRecorderBuffer.forReplay(recorded)
        assertEquals(2000, replay.size)
        assertEquals(recorded.first(), replay.first())
        assertEquals(recorded.last(), replay.last())
        for ((a, b) in replay.zipWithNext()) {
            assertTrue((b.lng - a.lng) in 0.00199..0.00301)
        }
        assertEquals(replay, PolylineRouteEngine.decode(PolylineRouteEngine.encode(replay)))
    }

    @Test fun gpx11PreservesOrderAndDecimalCoordinates() {
        val points = listOf(origin, LatLng(-0.0000001, 2.5), LatLng(0.5, -3.25))
        val xml = TrackRecorderBuffer.export(points)
        assertTrue(xml.contains("""xmlns="http://www.topografix.com/GPX/1/1""""))
        assertTrue(xml.contains("""version="1.1""""))
        assertTrue(xml.contains("""<trkpt lat="-0.0000001" lon="2.5"/>"""))
        assertEquals(points, GpxKmlCodec.parse(xml.toByteArray()))
        assertEquals(points, TrackRecorderBuffer.forReplay(points))
    }

    @Test fun exportAllowsOneFixButReplayNeedsTwo() {
        val single = listOf(origin)
        assertTrue(TrackRecorderBuffer.export(single).contains("<trkpt "))
        assertTrue(TrackRecorderBuffer.forReplay(single).isEmpty())
        for (bad in listOf(emptyList(), List(5001) { origin })) {
            assertTrue(TrackRecorderBuffer.forReplay(bad).isEmpty())
            assertThrows(IllegalArgumentException::class.java) { TrackRecorderBuffer.export(bad) }
        }
    }
}
