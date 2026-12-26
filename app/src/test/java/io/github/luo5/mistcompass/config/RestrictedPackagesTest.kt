// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.ui.RestrictedPackagesFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
            assertTrue(entry.packageName.isNotBlank())
            assertTrue(RestrictedPackagesFormatter.categoryLabelRes(entry.category) != 0)
            assertNotNull("Missing label mapping for ${entry.packageName}", RestrictedPackagesFormatter.appLabelRes(entry.packageName))
        }

        for (folder in listOf("values", "values-en")) {
            val labels = loadStrings(folder)
            val readable = RestrictedPackagesFormatter.formatReadableList { id -> labels.getValue(id) }
            assertTrue(readable.contains(if (folder == "values") "20 个敏感应用包名" else "20 apps"))
            for (entry in entries) {
                assertTrue(readable.contains(labels.getValue(RestrictedPackagesFormatter.categoryLabelRes(entry.category))))
                assertTrue(readable.contains(labels.getValue(RestrictedPackagesFormatter.appLabelRes(entry.packageName)!!)))
                assertTrue(readable.contains(entry.packageName))
            }
        }
    }

    @Test
    fun translationsPreserveKeysArgumentsAndConsentPhrase() {
        val zh = loadStrings("values")
        val en = loadStrings("values-en")
        assertEquals(zh.keys, en.keys)
        val args = Regex("""%[0-9]+[$][.0-9]*[sdf]""")
        for ((key, original) in zh) {
            val translated = en.getValue(key)
            assertTrue(translated.isNotBlank())
            assertEquals(args.findAll(original).map { it.value }.sorted().toList(),
                args.findAll(translated).map { it.value }.sorted().toList())
        }
        val phrase = io.github.luo5.mistcompass.R.string.consent_phrase
        assertEquals("我同意", zh.getValue(phrase))
        assertEquals(zh.getValue(phrase), en.getValue(phrase))
    }

    private fun loadStrings(folder: String): Map<Int, String> {
        val xml = java.io.File("src/main/res/$folder/strings.xml")
        val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml)
        val nodes = doc.getElementsByTagName("string")
        return (0 until nodes.length).associate {
            val node = nodes.item(it)
            val key = node.attributes.getNamedItem("name").nodeValue
            io.github.luo5.mistcompass.R.string::class.java.getField(key).getInt(null) to node.textContent
        }
    }
}
