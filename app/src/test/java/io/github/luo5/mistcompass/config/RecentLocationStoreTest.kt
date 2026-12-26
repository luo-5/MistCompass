// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.util.LatLng
import org.junit.Assert.*
import org.junit.Test

class RecentLocationStoreTest {
    @Test fun deduplicateAndKeepMostRecentFifteen() {
        val raw = (1..20).joinToString("\n") { "$it,2" }
        val points = RecentLocationStore.clean(raw, LatLng(10.0, 2.0))
        assertEquals(15, points.size)
        assertEquals(15, points.distinct().size)
        assertEquals(LatLng(10.0, 2.0), points.first())
        assertEquals(LatLng(15.0, 2.0), points.last())
        assertEquals(LatLng(14.0, 2.0), RecentLocationStore.clean(raw, LatLng(0.0, 0.0)).last())
    }

    @Test fun sanitizeCorruptRowsAndNonFiniteValues() {
        val raw = "bad\n1\n1,2,3\n91,1\n2,-181\nNaN,2\n1,Infinity\n-90,180\n-90.0,180.0"
        assertEquals(listOf(LatLng(-90.0, 180.0)), RecentLocationStore.clean(raw, LatLng(Double.NaN, 0.0)))
        assertTrue(RecentLocationStore.clean("").isEmpty())
    }
}
