// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FavoriteLocationStoreTest {
    @Test fun oldFavoritesDefaultToUnpinnedAndNoTags() {
        val old = """[{"id":"a","name":"Hill","lat":0,"lng":0,"createdAt":2}]"""
        val item = FavoriteLocationStore.parseJson(old).single()
        assertEquals(false, item.pinned)
        assertEquals(emptyList<String>(), item.tags)
        val changed = item.copy(pinned = true, tags = listOf("Park", "Trail"))
        assertEquals(listOf(changed), FavoriteLocationStore.parseJson(FavoriteLocationStore.encode(listOf(changed))))
    }

    @Test fun pinOrderAndSearchPreserveRelativeOrder() {
        val a = FavoriteLocationStore.FavoriteLocation("a", "Station", 0.0, 1.0, ConfigManager.CoordSystem.WGS84, 1)
        val b = a.copy(id = "b", name = "Museum", pinned = true, tags = listOf("tram station"))
        val c = a.copy(id = "c", name = "Park", pinned = true)
        val items = listOf(a, b, c)
        assertEquals(listOf(b, c, a), FavoriteLocationStore.search(items, ""))
        assertEquals(listOf(b, a), FavoriteLocationStore.search(items, "  STATION  "))
        assertEquals(listOf(b, c, a), FavoriteLocationStore.parseJson(FavoriteLocationStore.encode(items)))
    }

    @Test fun invalidLocationsAndTagNormalization() {
        assertEquals(listOf("Tree", "park"), FavoriteLocationStore.tags("Tree， park, tree ;;"))
        assertEquals(12, FavoriteLocationStore.tags((0..20).joinToString(",")).size)
        assertEquals(32, FavoriteLocationStore.tags("x".repeat(50)).single().length)
        val invalid = """[{"id":"x","lat":91,"lng":1},{"id":"y","lat":"NaN","lng":1}]"""
        assertEquals(0, FavoriteLocationStore.parseJson(invalid).size)
    }


    @Test
    fun validateCoordinate_rejectsNaNAndOutOfBounds() {
        assertEquals(true, io.github.luo5.mistcompass.util.CoordinateConverter.isValidCoordinate(39.908823, 116.397470))
        assertEquals(false, io.github.luo5.mistcompass.util.CoordinateConverter.isValidCoordinate(Double.NaN, 116.397470))
        assertEquals(false, io.github.luo5.mistcompass.util.CoordinateConverter.isValidCoordinate(39.9, Double.POSITIVE_INFINITY))
        val err = try {
            FavoriteLocationStore.add(
                context = java.lang.reflect.Proxy.newProxyInstance(
                    android.content.Context::class.java.classLoader,
                    arrayOf(android.content.Context::class.java)
                ) { _, _, _ -> null } as android.content.Context,
                name = "bad",
                lat = Double.NaN,
                lng = 116.0,
                coordSystem = ConfigManager.CoordSystem.GCJ02
            )
            null
        } catch (e: IllegalArgumentException) {
            e
        }
        assertEquals(true, err != null)
        // Non-crash sanity check for valid proxy returning null not throwing before guard:
        assertNull(try { err?.cause } catch (_: Throwable) { null })
    }
}
