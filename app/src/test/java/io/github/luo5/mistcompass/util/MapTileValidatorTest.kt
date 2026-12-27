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
        assertFalse(MapTileValidator.isValidCustomTemplate("https://LOCALHOST./{z}/{x}/{y}.png"))
        assertFalse(MapTileValidator.isValidCustomTemplate("https://127.0.0.1/{z}/{x}/{y}.png"))
        assertFalse(MapTileValidator.isValidCustomTemplate("https://127.0.1.1:443/{z}/{x}/{y}.png"))
        assertFalse(MapTileValidator.isValidCustomTemplate("https://[::1]/{z}/{x}/{y}.png"))
        assertFalse(MapTileValidator.isValidCustomTemplate("https://0.0.0.0/{z}/{x}/{y}.png"))
    }

    @Test
    fun rejectsAllSsrfBypassVectors() {
        val blocked = listOf(
            "https://10.0.0.1/{z}/{x}/{y}.png",
            "https://192.168.1.1/{z}/{x}/{y}.png",
            "https://172.16.0.1/{z}/{x}/{y}.png",
            "https://169.254.169.254/{z}/{x}/{y}.png",
            "https://100.64.0.1/{z}/{x}/{y}.png",
            "https://[fe80::1]/{z}/{x}/{y}.png",
            "https://[fd00::1]/{z}/{x}/{y}.png",
            "https://[::ffff:127.0.0.1]/{z}/{x}/{y}.png",
            "https://[64:ff9b::127.0.0.1]/{z}/{x}/{y}.png",
            "https://[0100::1]/{z}/{x}/{y}.png",
            "https://2130706433/{z}/{x}/{y}.png",
            "https://0x7f000001/{z}/{x}/{y}.png",
            "https://0177.0.0.1/{z}/{x}/{y}.png",
            "https://metadata.google.internal/{z}/{x}/{y}.png",
            "https://printer.local/{z}/{x}/{y}.png",
            "https://user@tile.openstreetmap.org/{z}/{x}/{y}.png",
            "https://tile.openstreetmap.org\\@127.0.0.1/{z}/{x}/{y}.png",
            "https://[fe80::1%25eth0]/{z}/{x}/{y}.png",
            "https://{s}.internal/{z}/{x}/{y}.png",
            "https://[::ffff:0:127.0.0.1]/{z}/{x}/{y}.png",
            "https://[64:ff9b:1::127.0.0.1]/{z}/{x}/{y}.png",
            "https://[fec0::1]/{z}/{x}/{y}.png",
            "https://[2002:7f00:0001::1]/{z}/{x}/{y}.png",
            "https://172.{z}.0.1/{x}/{y}.png",
            "https://{z}.0.0.1/{x}/{y}.png"
        )
        for (tpl in blocked) {
            assertFalse("Should block SSRF template: $tpl", MapTileValidator.isValidCustomTemplate(tpl))
        }
        assertTrue(MapTileValidator.isValidCustomTemplate("https://t{s:numeric}.example.org/{z}/{x}/{y}.png"))
        assertTrue(MapTileValidator.isValidCustomTemplate("https://{S}.example.org/{z}/{x}/{y}.png"))
        val prevLocale = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale("tr", "TR"))
            assertFalse(MapTileValidator.isValidCustomTemplate("https://metadata.google.INTERNAL/{z}/{x}/{y}.png"))
        } finally {
            java.util.Locale.setDefault(prevLocale)
        }
        assertFalse(MapTileValidator.isSafeTileRequestUrl("http://tile.openstreetmap.org/1/2/3.png"))
        assertFalse(MapTileValidator.isSafeTileRequestUrl("https://192.168.1.1/1/2/3.png"))
        assertTrue(MapTileValidator.isSafeTileRequestUrl("https://tile.openstreetmap.org/15/26979/12412.png"))
    }

    @Test fun templatesAndExpandedRequestsHaveSeparateBounds() {
        val template = "https://tiles.example.org/{z}/{x}/{y}.png?style="
        val request = "https://tiles.example.org/15/12345/23456.png?style="
        assertTrue(MapTileValidator.isValidCustomTemplate(template.padEnd(2048, 'a')))
        assertFalse(MapTileValidator.isValidCustomTemplate(template.padEnd(2049, 'a')))
        assertTrue(MapTileValidator.isSafeTileRequestUrl(request.padEnd(4096, 'a')))
        assertFalse(MapTileValidator.isSafeTileRequestUrl(request.padEnd(4097, 'a')))
    }

    @Test fun requireQualifiedHostBoundedLabelsAndValidPorts() {
        fun accepted(host: String) = MapTileValidator.isValidCustomTemplate("https://$host/{z}/{x}/{y}.png")
        assertTrue(accepted("tiles.example.org:443"))
        assertTrue(accepted("a".repeat(63) + ".example.org"))
        assertFalse(accepted("a".repeat(64) + ".example.org"))
        assertFalse(accepted("tiles"))
        assertFalse(accepted("tiles.example.org:"))
        assertFalse(accepted("tiles.example.org:0"))
        assertFalse(accepted("tiles.example.org:65536"))
    }
}
