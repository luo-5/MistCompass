// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapTileValidatorTest {

    @Test
    fun acceptsValidExternalHttpsTemplates() {
        assertTrue(MapTileValidator.isValidCustomTemplate("https://tile.openstreetmap.org/{z}/{x}/{y}.png"))
        assertTrue(MapTileValidator.isValidCustomTemplate("https://tiles-{s}.example.com/v1/{z}/{x}/{y}.png?token=abc"))
        assertTrue(MapTileValidator.isValidCustomTemplate("  HTTPS://maps.example.org/{z}/{x}/{y}.webp  "))
    }

    @Test
    fun rejectsNonHttpsOrMalformedUrls() {
        assertFalse(MapTileValidator.isValidCustomTemplate(null))
        assertFalse(MapTileValidator.isValidCustomTemplate(""))
        assertFalse(MapTileValidator.isValidCustomTemplate("   "))
        assertFalse(MapTileValidator.isValidCustomTemplate("http://tile.openstreetmap.org/{z}/{x}/{y}.png"))
        assertFalse(MapTileValidator.isValidCustomTemplate("file:///android_asset/{z}/{x}/{y}.png"))
        assertFalse(MapTileValidator.isValidCustomTemplate("javascript:alert('{z}/{x}/{y}')"))
        assertFalse(MapTileValidator.isValidCustomTemplate("https://example.com/{z}/{x}/{y} .png"))
    }

    @Test
    fun rejectsMissingPlaceholders() {
        assertFalse(MapTileValidator.isValidCustomTemplate("https://example.com/{x}/{y}.png"))
        assertFalse(MapTileValidator.isValidCustomTemplate("https://example.com/{z}/{y}.png"))
        assertFalse(MapTileValidator.isValidCustomTemplate("https://example.com/{z}/{x}.png"))
    }

    @Test
    fun rejectsLoopbackAndLocalHosts() {
        assertFalse(MapTileValidator.isValidCustomTemplate("https://localhost/{z}/{x}/{y}.png"))
        assertFalse(MapTileValidator.isValidCustomTemplate("https://localhost:8443/{z}/{x}/{y}.png"))
        assertFalse(MapTileValidator.isValidCustomTemplate("https://127.0.0.1/{z}/{x}/{y}.png"))
        assertFalse(MapTileValidator.isValidCustomTemplate("https://127.0.1.1:443/{z}/{x}/{y}.png"))
        assertFalse(MapTileValidator.isValidCustomTemplate("https://[::1]/{z}/{x}/{y}.png"))
        assertFalse(MapTileValidator.isValidCustomTemplate("https://0.0.0.0/{z}/{x}/{y}.png"))
    }
}
