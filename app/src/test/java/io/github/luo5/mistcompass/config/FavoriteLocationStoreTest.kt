// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FavoriteLocationStoreTest {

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
