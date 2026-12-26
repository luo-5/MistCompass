// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import io.github.luo5.mistcompass.config.ConfigManager.CoordSystem
import io.github.luo5.mistcompass.config.FavoriteLocationStore.FavoriteLocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutHelperTest {
    private fun item(id: String) = FavoriteLocation(id, " Site $id ", 1.0, 2.0, CoordSystem.WGS84, 0L)

    @Test fun firstThreeValidEntriesKeepStoreOrderAndStableIds() {
        val items = listOf("c", "a", "a", "d", "b").map(::item)
        val entries = ShortcutHelper.entries(items)
        assertEquals(listOf("c", "a", "d"), entries.map { it.id })
        assertEquals(listOf("Site c", "Site a", "Site d"), entries.map { it.label })
        assertEquals(listOf("a", "d", "b"), ShortcutHelper.entries(items.drop(1)).map { it.id })
        assertTrue(ShortcutHelper.entries(emptyList()).isEmpty())
    }

    @Test fun invalidFavoritesDoNotConsumeSlots() {
        val items = listOf(
            item(" "), item("bad").copy(name = ""),
            item("x").copy(lat = Double.NaN), item("y").copy(lng = Double.POSITIVE_INFINITY),
            item("z").copy(lat = 91.0), item("w").copy(lng = -181.0), item("valid")
        )
        assertEquals(listOf(ShortcutHelper.Entry("valid", "Site valid")), ShortcutHelper.entries(items))
    }
}
