// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestrictedPackagesTest {

    @Test
    fun isRestricted_matchesKnownSensitivePackagesAndTrimsWhitespace() {
        assertTrue(RestrictedPackages.isRestricted("com.alibaba.android.rimet"))
        assertTrue(RestrictedPackages.isRestricted(" com.tencent.wework "))
        assertTrue(RestrictedPackages.isRestricted("com.sdu.didi.psnger"))
        assertTrue(RestrictedPackages.isRestricted("com.eg.android.AlipayGphone"))
        assertTrue(RestrictedPackages.isRestricted("com.lptiyu.tanke"))

        assertFalse(RestrictedPackages.isRestricted(null))
        assertFalse(RestrictedPackages.isRestricted(""))
        assertFalse(RestrictedPackages.isRestricted("   "))
        assertFalse(RestrictedPackages.isRestricted("com.example.debugapp"))
    }

    @Test
    fun filterAllowed_splitsAllowedAndBlockedCorrectly() {
        val input = setOf(
            "com.example.maptest",
            "com.alibaba.android.rimet",
            "com.hicorenational.antifraud",
            "org.example.gnss"
        )
        val (allowed, blocked) = RestrictedPackages.filterAllowed(input)

        assertEquals(setOf("com.example.maptest", "org.example.gnss"), allowed)
        assertEquals(setOf("com.alibaba.android.rimet", "com.hicorenational.antifraud"), blocked)
        assertTrue(RestrictedPackages.isAnyRestricted(input))
        assertFalse(RestrictedPackages.isAnyRestricted(allowed))
    }

    @Test
    fun displayEntries_matchAllSetAndFormatCleanly() {
        val entries = RestrictedPackages.DISPLAY_ENTRIES
        assertEquals(20, RestrictedPackages.ALL.size)
        assertEquals(RestrictedPackages.ALL.size, entries.size)
        assertEquals(RestrictedPackages.ALL, entries.map { it.packageName }.toSet())
        for (entry in entries) {
            assertTrue(entry.category.isNotBlank())
            assertTrue(entry.displayName.isNotBlank())
            assertTrue(entry.packageName.isNotBlank())
        }

        val readable = RestrictedPackages.formatReadableList()
        assertTrue(readable.contains("20 个敏感应用包名"))
        for (pkg in RestrictedPackages.ALL) {
            assertTrue("Missing package $pkg in readable list", readable.contains(pkg))
        }
    }
}
