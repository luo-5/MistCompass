// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.config.ConfigManager.CoordSystem
import io.github.luo5.mistcompass.config.TileSourceStore.Source
import org.junit.Assert.*
import org.junit.Test

class TileSourceStoreTest {
    private var raw: String? = null
    private val store = TileSourceStore({ raw }, { raw = it })
    private val template = "https://tiles.example.org/{z}/{x}/{y}.png"
    private val first = Source("one", template, CoordSystem.GCJ02)

    @Test fun keepsEachCrsAndNeverReplacesOsm() {
        assertNull(store.selected())
        assertTrue(store.save(first))
        assertTrue(store.save(first.copy(name = "two", crs = CoordSystem.WGS84)))
        assertTrue(store.select("one"))
        assertEquals(first, store.selected())
        assertFalse(store.save(first.copy(name = "OpenStreetMap")))
        assertFalse(store.select("missing"))
        store.delete("one")
        assertNull(store.selected())
        assertEquals(CoordSystem.WGS84, store.list().single().crs)
        assertTrue(store.select(null))
    }

    @Test fun enforcesLimitsAndRevalidatesOnRead() {
        repeat(12) { assertTrue(store.save(first.copy(name = "test$it"))) }
        assertFalse(store.save(first))
        assertTrue(store.save(first.copy(name = "test2")))
        assertFalse(store.save(first.copy(name = "x".repeat(49))))
        raw = raw!!.replace("tiles.example.org", "localhost")
        assertTrue(store.list().isEmpty())
        assertNull(store.selected())
        raw = "broken"
        assertTrue(store.list().isEmpty())
    }

    @Test fun rejectsLocalAndUnsafeSources() {
        for (base in listOf("http://example.org", "https://localhost", "https://127.0.0.1",
                "https://169.254.169.254", "https://10.0.0.1", "file://example.org", "https://a@tiles.example.org")) {
            assertFalse(store.save(first.copy(url = "$base/{z}/{x}/{y}")))
        }
        assertNull(store.selected())
    }
}
