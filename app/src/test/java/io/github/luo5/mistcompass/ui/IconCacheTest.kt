// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class IconCacheTest {
    @Test fun readsRefreshRecencyBeforeEntryEviction() {
        val cache = IconCache<Int>(2, 100) { it }
        cache["a"] = 1
        cache["b"] = 2
        assertEquals(1, cache["a"])
        cache["c"] = 3
        assertNull(cache["b"])
        assertEquals(1, cache["a"])
        assertEquals(3, cache["c"])
    }

    @Test fun byteBudgetEvictsEnoughEntriesAndIgnoresOversizedIcons() {
        val cache = IconCache<Int>(10, 10) { it }
        cache["a"] = 2
        cache["b"] = 3
        cache["c"] = 9
        assertNull(cache["a"])
        assertNull(cache["b"])
        cache["large"] = 11
        cache["zero"] = 0
        cache["negative"] = -1
        assertNull(cache["large"])
        assertNull(cache["zero"])
        assertNull(cache["negative"])
        assertEquals(9, cache["c"])
    }

    @Test fun overwriteAndClearReleaseThePreviousAllocation() {
        val cache = IconCache<Int>(4, 10) { it }
        cache["a"] = 10
        cache["a"] = 3
        cache["b"] = 7
        assertEquals(3, cache["a"])
        assertEquals(7, cache["b"])
        cache.clear()
        assertNull(cache["a"])
        assertNull(cache["b"])
        cache["c"] = 10
        assertEquals(10, cache["c"])
    }

    @Test fun invalidCapacityIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { IconCache<Int>(0, 1) { it } }
        assertThrows(IllegalArgumentException::class.java) { IconCache<Int>(1, 0) { it } }
    }
}
